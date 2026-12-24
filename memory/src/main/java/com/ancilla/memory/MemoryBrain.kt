package com.ancilla.memory

import android.content.ComponentCallbacks2
import android.content.ContentValues
import android.content.Context
import android.content.res.Configuration
import net.zetetic.database.sqlcipher.SQLiteDatabase
import com.ancilla.seed.Ai
import com.ancilla.seed.Gene
import com.ancilla.seed.Msg
import com.ancilla.seed.Proposals
import com.ancilla.seed.SeedBrain
import com.ancilla.seed.SeedMessage
import com.ancilla.seed.SeedRuntime
import com.ancilla.seed.Seeds
import com.ancilla.seed.SkillDef
import com.ancilla.seed.Text
import com.ancilla.seed.Topics
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDateTime
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Memory: a web of linked memories, like an Obsidian vault that maintains itself.
 *
 *  - New memories link to existing ones that share meaningful words, and (with the meaning
 *    model loaded) to ones that mean the same thing in different words.
 *  - A question lights up the memories it touches; activation spreads along links
 *    for two hops and fades with distance (spreading activation).
 *  - Memories retrieved together get a stronger link ("fire together, wire together").
 *  - Unused links slowly fade. Unused memories cool from hot → warm → compressed,
 *    and the more often a memory is used, the longer it stays uncompressed.
 *  - Compression is lossless underneath: the original goes to an archive and comes
 *    back the moment the memory is needed again.
 *  - Important memories (health-critical words, or anything marked important) are
 *    never compressed.
 */
class MemoryBrain(ctx: Context) : SeedBrain(ctx) {
    override val displayName = "Memory"

    override val genes = listOf(
        Gene("linkThreshold", 0.2, 0.05, 0.6),
        Gene("spreadDecay", 0.5, 0.1, 0.9),
        Gene("hebbRate", 0.05, 0.01, 0.2),
        Gene("edgeDecayPerDay", 0.02, 0.0, 0.1),
        Gene("warmDays", 7.0, 1.0, 60.0),
        Gene("coldDays", 30.0, 7.0, 365.0),
        Gene("protectImportance", 0.8, 0.6, 0.95),
        Gene("meaningThreshold", 0.6, 0.35, 0.85), // how alike two memories must be to link by meaning
        Gene("meaningWeight", 0.8, 0.2, 1.5),      // how much meaning counts against shared words in recall
    )

    private val db = MemoryDb(ctx)

    data class Hit(val id: Long, val kind: String, val text: String, val created: Long, val score: Double, val tier: Int) {
        fun toJson(): JSONObject = JSONObject()
            .put("id", id).put("kind", kind).put("text", text)
            .put("created", created).put("score", score).put("tier", tier)
    }

    // ------------------------------------------------------------------ messages

    override suspend fun handle(msg: SeedMessage): JSONObject? {
        val p = msg.payload
        return when (msg.type) {
            Msg.STORE -> {
                val id = remember(
                    kind = p.optString("kind", "note"),
                    text = p.optString("text"),
                    importance = p.optDouble("importance", 0.3),
                    source = Seeds.name(msg.from),
                )
                SeedRuntime.ok().put("id", id)
            }
            Msg.QUERY -> {
                val ask = Recall.read(p.optString("text"), LocalDateTime.now(), p.optString("before"))
                val hits = search(ask, p.optInt("k", 6), dryRun = p.optBoolean("look"), counts = ask.question)
                JSONObject().put("results", JSONArray(hits.map { it.toJson().put("onlyAsked", Recall.onlyAsked(it.kind, it.text)) })).put("newestFirst", ask.newest)
                    .put("askedAbout", ask.span?.label ?: "")
            }
            Msg.ACT -> if (p.optString("tool") == "remember") {
                val t = p.optJSONObject("args")?.optString("text")?.trim().orEmpty()
                if (t.isBlank()) JSONObject().put("message", "What should I remember?")
                else { remember("note", t, 0.8, "You"); JSONObject().put("message", "Saved to memory: ${Text.clip(t, 120).trimEnd('.')}.") }
            } else null
            Msg.BRIEF -> JSONObject().put("lines", JSONArray(briefLines(p.optString("kind"))))
            else -> null
        }
    }

    // ------------------------------------------------------------------ remembering

    private fun guardWords(): Set<String> =
        GUARDS + skills.list("guard").map { it.spec.optString("word") }.filter { it.isNotBlank() }

    /** [at] is when it happened, for a journal page written later. */
    fun remember(kind: String, text: String, importance: Double, source: String, at: Long = System.currentTimeMillis()): Long {
        val clean = text.trim().take(if (kind == Pages.KIND) Pages.MAX else 4000)
        if (clean.isEmpty()) return -1
        val toks = Text.terms(clean).distinct().take(MAX_WORDS)
        var imp = if (importance.isNaN()) 0.3 else importance.coerceIn(0.0, 1.0)
        val guards = guardWords()
        if (toks.any { it in guards }) {
            imp = 1.0
            for (s in skills.list("guard")) if (s.spec.optString("word") in toks) skills.recordUse(s.id, true)
        }
        val now = System.currentTimeMillis()
        val w = db.writableDatabase
        var id = -1L
        w.beginTransaction()
        try {
            val cv = ContentValues().apply {
                put("kind", kind.take(30)); put("text", clean); put("source", source)
                put("created", at); put("last_access", now); put("importance", imp); put("nterms", toks.size)
            }
            id = w.insert("nodes", null, cv)
            for (t in toks) w.execSQL("INSERT INTO terms(term, node) VALUES (?, ?)", arrayOf<Any>(t, id))
            if (toks.isNotEmpty()) link(w, id, toks.take(40), now)
            w.setTransactionSuccessful()
        } finally {
            w.endTransaction()
        }
        linkByMeaning(id, clean.take(4000))
        return id
    }

    // ------------------------------------------------------------------ meaning

    /** Meaning vectors kept in memory between questions, because reading them all back is slow. Dropped when Leaf is off screen. */
    private var vecCache: List<Pair<Long, FloatArray>>? = null
    private val vecLock = Any()

    private fun dropVectors() = synchronized(vecLock) { vecCache = null }

    init {
        ctx.registerComponentCallbacks(object : ComponentCallbacks2 {
            override fun onTrimMemory(level: Int) { if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) dropVectors() }
            override fun onConfigurationChanged(newConfig: Configuration) {}
            @Deprecated("Deprecated in Java") override fun onLowMemory() = dropVectors()
        })
    }

    private fun vectors(r: SQLiteDatabase, limit: Int = 4000): List<Pair<Long, FloatArray>> = synchronized(vecLock) {
        vecCache ?: r.rawQuery("SELECT node, v FROM vecs ORDER BY node DESC LIMIT ?", arrayOf(limit.toString())).use { c ->
            val out = ArrayList<Pair<Long, FloatArray>>()
            while (c.moveToNext()) out.add(c.getLong(0) to Ai.fromBytes(c.getBlob(1)))
            out
        }.also { vecCache = it }
    }

    /** Give a memory its meaning vector and link it to the memories closest in meaning. */
    fun linkByMeaning(id: Long, text: String): Boolean {
        if (id < 0 || !Ai.canEmbed(ctx)) return false
        val v = Ai.embed(ctx, text) ?: return false
        val w = db.writableDatabase
        val near = vectors(w).filter { it.first != id }
            .map { it.first to Ai.cosine(v, it.second) }
            .filter { it.second >= g("meaningThreshold") }
            .sortedByDescending { it.second }.take(8)
        val now = System.currentTimeMillis()
        w.beginTransaction()
        try {
            w.insertWithOnConflict("vecs", null, ContentValues().apply { put("node", id); put("v", Ai.toBytes(v)) }, SQLiteDatabase.CONFLICT_REPLACE)
            for ((other, sim) in near) strengthen(w, id, other, sim, now, additive = false)
            w.setTransactionSuccessful()
        } finally {
            w.endTransaction()
        }
        synchronized(vecLock) { vecCache = vecCache?.takeIf { it.size < 4000 }?.let { old -> listOf(id to v) + old.filter { it.first != id } } }
        return true
    }

    /** Overnight: give older memories their meaning vectors, a batch at a time. */
    fun backfillMeaning(max: Int): Int {
        if (!Ai.canEmbed(ctx)) return 0
        val todo = db.readableDatabase.rawQuery(
            "SELECT n.id, COALESCE(a.text, n.text) FROM nodes n LEFT JOIN archive a ON a.node = n.id " +
                "WHERE n.id NOT IN (SELECT node FROM vecs) ORDER BY n.id DESC LIMIT ?",
            arrayOf(max.toString())
        ).use { c ->
            val out = ArrayList<Pair<Long, String>>()
            while (c.moveToNext()) out.add(c.getLong(0) to c.getString(1))
            out
        }
        var done = 0
        for ((id, text) in todo) if (linkByMeaning(id, text)) done++
        return done
    }

    fun meaningCount(): Long = count("SELECT COUNT(*) FROM vecs")

    private fun placeholders(n: Int) = List(n) { "?" }.joinToString(",")

    private fun link(w: SQLiteDatabase, id: Long, toks: List<String>, now: Long) {
        val threshold = g("linkThreshold")
        val sql = "SELECT t.node, COUNT(*) AS c, n.nterms FROM terms t JOIN nodes n ON n.id = t.node " +
            "WHERE t.term IN (${placeholders(toks.size)}) AND t.node != ? " +
            "GROUP BY t.node ORDER BY c DESC LIMIT 30"
        val args = (toks + id.toString()).toTypedArray()
        val candidates = ArrayList<Pair<Long, Double>>()
        w.rawQuery(sql, args).use { c ->
            while (c.moveToNext()) {
                val shared = c.getInt(1)
                val otherTerms = max(1, c.getInt(2))
                candidates.add(c.getLong(0) to shared / sqrt(toks.size.toDouble() * otherTerms))
            }
        }
        for ((other, weight) in candidates) if (weight >= threshold) strengthen(w, id, other, weight, now, additive = false)
    }

    private fun strengthen(w: SQLiteDatabase, x: Long, y: Long, amount: Double, now: Long, additive: Boolean) {
        if (x == y) return
        val a = min(x, y)
        val b = max(x, y)
        w.execSQL("INSERT OR IGNORE INTO edges(a, b, w, last) VALUES (?, ?, 0, ?)", arrayOf<Any>(a, b, now))
        if (additive) {
            w.execSQL("UPDATE edges SET w = MIN(1.0, w + ?), last = ? WHERE a = ? AND b = ?", arrayOf<Any>(amount, now, a, b))
        } else {
            w.execSQL("UPDATE edges SET w = MAX(w, ?), last = ? WHERE a = ? AND b = ?", arrayOf<Any>(min(1.0, amount), now, a, b))
        }
    }

    // ------------------------------------------------------------------ recalling

    /** Search for some words. dryRun = look without learning from it. */
    fun query(text: String, k: Int, dryRun: Boolean = false): List<Hit> =
        search(typed(text), k, dryRun)

    /** Words typed into the search box are always looked for, even ones that would be small talk in a chat. */
    private fun typed(text: String): Recall.Ask = Recall.read(text, LocalDateTime.now())
        .let { if (it.empty) it.copy(terms = Text.terms(text).distinct().take(20)) else it }

    /**
     * Find where the question lands in the web (its words, its meaning, its days), then let
     * activation spread along the links. [counts] is false when it wasn't really a question,
     * so finding nothing says nothing about how well Memory works.
     */
    private fun search(ask: Recall.Ask, k: Int, dryRun: Boolean = false, counts: Boolean = true): List<Hit> {
        if (ask.empty && !ask.question) return emptyList()
        val r = db.writableDatabase
        val limit = k.coerceIn(1, 30)
        val act = HashMap<Long, Double>()
        val rows = HashMap<Long, Recall.Row>()
        val aside = setAside(r)
        if (ask.terms.isNotEmpty()) {
            val stored = Recall.group(words(r))
            val matches = ask.terms.map { Recall.match(it, stored) }
            val found = rows(r, matches.flatMap { it.keys }.distinct())
            for (row in found) rows[row.node] = row
            Recall.score(ask.terms, matches, found, count("SELECT COUNT(*) FROM nodes"))
                .entries.sortedByDescending { it.value }.take(60).forEach { act[it.key] = it.value }
        }
        // Memories that mean the same thing light up too, even with no words in common.
        if (ask.span == null || ask.terms.isNotEmpty()) meaning(r, ask.meaning, aside).forEach { (node, v) -> act[node] = (act[node] ?: 0.0) + v }

        val top: List<Pair<Long, Double>> = when {
            ask.span != null -> inSpan(r, ask.span, act, limit)
            ask.newest -> {
                // The newest of the good matches. Asking the same thing before isn't the last time it happened.
                val told = act.filterKeys { id -> rows[id]?.let { Recall.onlyAsked(it.kind, it.text) } != true }.ifEmpty { act }
                val best = told.values.maxOrNull() ?: 0.0
                val good = told.filterValues { it >= best * 0.4 }
                val dates = created(r, good.keys)
                good.entries.sortedByDescending { dates[it.key] ?: 0L }.take(limit).map { it.key to it.value }
            }
            else -> spread(r, act).filterKeys { it !in aside }.entries.sortedByDescending { it.value }.take(limit).map { it.key to it.value }
        }
        val hits = top.mapNotNull { (id, score) -> load(r, id, score) }
        if (!dryRun) {
            touch(hits)
            if (counts && !ask.empty) recordQuery(hits.isNotEmpty(), ask.terms)
        }
        return hits
    }

    /** Every different word in memory. */
    private fun words(r: SQLiteDatabase): List<String> = r.rawQuery("SELECT DISTINCT term FROM terms", arrayOf<String>()).use { c ->
        val out = ArrayList<String>()
        while (c.moveToNext()) out.add(c.getString(0))
        out
    }

    private fun rows(r: SQLiteDatabase, words: List<String>): List<Recall.Row> {
        val out = ArrayList<Recall.Row>()
        for (part in words.chunked(400)) r.rawQuery(
            "SELECT t.term, t.node, n.tier, n.kind, CASE WHEN n.kind = 'chat' THEN substr(n.text, 1, 400) ELSE '' END " +
                "FROM terms t JOIN nodes n ON n.id = t.node WHERE t.term IN (${placeholders(part.size)}) AND n.kind != '$SET_ASIDE'", part.toTypedArray()
        ).use { c -> while (c.moveToNext()) out.add(Recall.Row(c.getString(0), c.getLong(1), c.getInt(2), c.getString(3), c.getString(4))) }
        return out
    }

    private fun meaning(r: SQLiteDatabase, text: String, aside: Set<Long>): List<Pair<Long, Double>> {
        if (!Ai.canEmbed(ctx)) return emptyList()
        val qv = Ai.embed(ctx, text) ?: return emptyList()
        val weight = g("meaningWeight")
        return vectors(r).filter { it.first !in aside }.map { it.first to Ai.cosine(qv, it.second) }
            .filter { it.second > 0.3 }
            .sortedByDescending { it.second }.take(20)
            .map { (node, sim) -> node to sim * weight }
    }

    private fun created(r: SQLiteDatabase, ids: Collection<Long>): Map<Long, Long> {
        val out = HashMap<Long, Long>()
        if (ids.isNotEmpty()) r.rawQuery("SELECT id, created FROM nodes WHERE id IN (${ids.joinToString(",")})", arrayOf<String>())
            .use { c -> while (c.moveToNext()) out[c.getLong(0)] = c.getLong(1) }
        return out
    }

    /** Matches from those days first, then other matches, then whatever else was kept on those days. */
    private fun inSpan(r: SQLiteDatabase, span: Recall.Span, act: Map<Long, Double>, limit: Int): List<Pair<Long, Double>> {
        val zone = java.time.ZoneId.systemDefault()
        val from = span.from.atZone(zone).toInstant().toEpochMilli()
        val to = span.to.atZone(zone).toInstant().toEpochMilli()
        val dates = created(r, act.keys)
        val (inside, outside) = act.entries.sortedByDescending { it.value }.map { it.key to it.value }
            .partition { (dates[it.first] ?: 0L) in from until to }
        if (inside.isNotEmpty()) return (inside.map { it.first to it.second + 1 } + outside).take(limit)
        val kept = ids(r, "SELECT id FROM nodes WHERE created >= ? AND created < ? AND kind != '$SET_ASIDE' ORDER BY kind = 'chat', importance DESC, created DESC LIMIT ?",
            from.toString(), to.toString(), limit.toString())
        return (outside.take(limit / 2) + kept.filter { it !in act }.map { it to 0.1 }).take(limit)
    }

    /** Spreading activation: each memory passes some of its light along its links, for two hops. */
    private fun spread(r: SQLiteDatabase, start: Map<Long, Double>): Map<Long, Double> {
        val act = HashMap(start)
        val decay = g("spreadDecay")
        var frontier: Map<Long, Double> = HashMap(act)
        repeat(2) {
            val next = HashMap<Long, Double>()
            for ((node, a) in frontier) {
                for ((nb, w) in neighbors(r, node)) {
                    val v = a * w * decay
                    if (v > 0.01) next[nb] = (next[nb] ?: 0.0) + v
                }
            }
            for ((n, v) in next) act[n] = (act[n] ?: 0.0) + v
            frontier = next.entries.sortedByDescending { it.value }.take(40).associate { it.key to it.value }
        }
        return act
   }

    private fun setAside(r: SQLiteDatabase): Set<Long> = ids(r, "SELECT id FROM nodes WHERE kind = '$SET_ASIDE'").toSet()

    /**
     * Library passages copied in for a topic too general to watch ("set", "data") crowd out real
     * memories. They stay stored, and the library still has them, but recall skips them.
     */
    private fun setAsideGeneralTopics(w: SQLiteDatabase) {
        val found = w.rawQuery("SELECT id, text FROM nodes WHERE kind = 'knowledge' AND text LIKE 'From your library on ''%'", arrayOf<String>()).use { c ->
            val out = ArrayList<Long>()
            while (c.moveToNext()) {
                val topic = c.getString(1).substringAfter('\'').substringBefore('\'')
                if (Text.generic(topic)) out.add(c.getLong(0))
            }
            out
        }
        for (id in found) w.execSQL("UPDATE nodes SET kind = '$SET_ASIDE' WHERE id = ?", arrayOf<Any>(id))
        if (found.isNotEmpty()) journal("Set aside ${found.size} library passages saved under everyday words, so your own memories come up first.")
    }

    private fun neighbors(r: SQLiteDatabase, node: Long): List<Pair<Long, Double>> =
        r.rawQuery(
            "SELECT b, w FROM edges WHERE a = ? UNION ALL SELECT a, w FROM edges WHERE b = ? ORDER BY 2 DESC LIMIT 15",
            arrayOf(node.toString(), node.toString())
        ).use { c ->
            val out = ArrayList<Pair<Long, Double>>()
            while (c.moveToNext()) out.add(c.getLong(0) to c.getDouble(1))
            out
        }

    private fun load(r: SQLiteDatabase, id: Long, score: Double): Hit? =
        r.rawQuery(
            "SELECT n.kind, COALESCE(a.text, n.text), n.created, n.tier FROM nodes n " +
                "LEFT JOIN archive a ON a.node = n.id WHERE n.id = ?",
            arrayOf(id.toString())
        ).use { c ->
            if (c.moveToFirst()) Hit(id, c.getString(0), c.getString(1), c.getLong(2), score, c.getInt(3)) else null
        }

    /** Using memories warms them back up, rehydrates compressed ones, and wires them together. */
    private fun touch(hits: List<Hit>) {
        if (hits.isEmpty()) return
        val now = System.currentTimeMillis()
        val w = db.writableDatabase
        w.beginTransaction()
        try {
            for (h in hits) {
                if (h.tier == 2) rehydrate(w, h.id)
                w.execSQL("UPDATE nodes SET uses = uses + 1, last_access = ?, tier = 0 WHERE id = ?", arrayOf<Any>(now, h.id))
            }
            val rate = g("hebbRate")
            val core = hits.take(5)
            for (i in core.indices) for (j in i + 1 until core.size) {
                strengthen(w, core[i].id, core[j].id, rate, now, additive = true)
            }
            w.setTransactionSuccessful()
        } finally {
            w.endTransaction()
        }
    }

    private fun rehydrate(w: SQLiteDatabase, id: Long) {
        w.execSQL(
            "UPDATE nodes SET text = COALESCE((SELECT text FROM archive WHERE node = ?), text), tier = 0 WHERE id = ?",
            arrayOf<Any>(id, id)
        )
        w.execSQL("DELETE FROM archive WHERE node = ?", arrayOf<Any>(id))
    }

    /**
     * How often a question finds something. Kept under new names because the old figure also
     * counted small talk and requests as searches. The first few weigh evenly, then newer ones count more.
     */
    private fun recordQuery(hit: Boolean, terms: List<String>) {
        val n = store.getLong("lookups") + 1
        store.putNum("lookups", n)
        store.ema("foundRate", if (hit) 1.0 else 0.0, max(0.05, 1.0 / n))
        if (!hit && terms.isNotEmpty()) {
            val what = terms.take(4).joinToString(" ")
            store.put("missed", (listOf(what) + missed().filter { it != what }).take(5).joinToString("\n"))
        }
    }

    /** The latest things asked about that Memory knew nothing of. */
    private fun missed(): List<String> = store.get("missed").orEmpty().split('\n').filter { it.isNotBlank() }

    // ------------------------------------------------------------------ upkeep

    override suspend fun tick() {
        val now = System.currentTimeMillis()
        if (store.getLong("allWords") == 0L) { indexLongMemories(); store.putNum("allWords", 1) }
        if (now - store.getLong("lastMaintain") > 6 * 60 * 60 * 1000L) maintain(now)
    }

    /** Once, after updating: long memories used to be findable only by their first 40 words. Adds the rest. */
    private fun indexLongMemories() {
        val w = db.writableDatabase
        val long = w.rawQuery(
            "SELECT n.id, COALESCE(a.text, n.text) FROM nodes n LEFT JOIN archive a ON a.node = n.id WHERE n.nterms >= 40", arrayOf<String>()
        ).use { c ->
            val out = ArrayList<Pair<Long, String>>()
            while (c.moveToNext()) out.add(c.getLong(0) to c.getString(1))
            out
        }
        w.beginTransaction()
        try {
            for ((id, text) in long) {
                val toks = Text.terms(text).distinct().take(MAX_WORDS)
                for (t in toks.drop(40)) w.execSQL(
                    "INSERT INTO terms(term, node) SELECT ?, ? WHERE NOT EXISTS (SELECT 1 FROM terms WHERE node = ? AND term = ?)", arrayOf<Any>(t, id, id, t))
                w.execSQL("UPDATE nodes SET nterms = ? WHERE id = ?", arrayOf<Any>(toks.size, id))
            }
            w.setTransactionSuccessful()
        } finally {
            w.endTransaction()
        }
    }

    /** While the phone charges at night: tidy the web and catch up on meaning links. */
    override suspend fun overnight() {
        maintain(System.currentTimeMillis())
        var n = 0
        try {
            // Small batches, so it can stop when Android asks. What's linked stays linked.
            repeat(20) {
                currentCoroutineContext().ensureActive()
                val linked = backfillMeaning(20)
                n += linked
                if (linked == 0) return
            }
        } finally {
            dropVectors()
            if (n > 0) journal("Linked $n older memories by meaning overnight.")
        }
    }

    /** Remove one memory completely (you asked to forget it). */
    fun forget(id: Long) {
        val w = db.writableDatabase
        for (t in listOf("terms" to "node", "archive" to "node", "vecs" to "node")) w.delete(t.first, "${t.second} = ?", arrayOf(id.toString()))
        w.delete("edges", "a = ? OR b = ?", arrayOf(id.toString(), id.toString()))
        w.delete("nodes", "id = ?", arrayOf(id.toString()))
        dropVectors()
    }

    /** Every journal page in full, newest first. Compressed ones keep their words in the archive. */
    fun pages(): List<Hit> = db.readableDatabase.rawQuery(
        "SELECT n.id, n.kind, COALESCE(a.text, n.text), n.created, n.tier FROM nodes n LEFT JOIN archive a ON a.node = n.id WHERE n.kind = ? ORDER BY n.created DESC, n.id DESC", arrayOf(Pages.KIND)
    ).use { c ->
        val out = ArrayList<Hit>()
        while (c.moveToNext()) out.add(Hit(c.getLong(0), c.getString(1), c.getString(2), c.getLong(3), 0.0, c.getInt(4)))
        out
    }

    /** Changes the words of a memory. It keeps its date and its links, and is found by its new words only. */
    fun rewrite(id: Long, text: String) {
        val clean = text.trim().take(Pages.MAX)
        if (clean.isEmpty()) return
        val toks = Text.terms(clean).distinct().take(MAX_WORDS)
        val now = System.currentTimeMillis()
        val w = db.writableDatabase
        w.beginTransaction()
        try {
            for (t in listOf("terms", "archive", "vecs")) w.delete(t, "node = ?", arrayOf(id.toString()))
            w.update("nodes", ContentValues().apply { put("text", clean); put("nterms", toks.size); put("tier", 0); put("last_access", now) }, "id = ?", arrayOf(id.toString()))
            for (t in toks) w.execSQL("INSERT INTO terms(term, node) VALUES (?, ?)", arrayOf<Any>(t, id))
            if (toks.isNotEmpty()) link(w, id, toks.take(40), now)
            w.setTransactionSuccessful()
        } finally {
            w.endTransaction()
        }
        dropVectors()
        linkByMeaning(id, clean.take(4000))
    }

    fun one(id: Long): Hit? = load(db.readableDatabase, id, 0.0)

    fun recent(n: Int): List<Hit> = db.readableDatabase.rawQuery(
        "SELECT id, kind, text, created, tier FROM nodes WHERE kind != '$SET_ASIDE' ORDER BY id DESC LIMIT ?", arrayOf(n.toString())
    ).use { c ->
        val out = ArrayList<Hit>()
        while (c.moveToNext()) out.add(Hit(c.getLong(0), c.getString(1), c.getString(2), c.getLong(3), 0.0, c.getInt(4)))
        out
    }

    /** The memories most strongly linked to this one. */
    fun linked(id: Long, n: Int): List<Hit> = db.readableDatabase.rawQuery(
        "SELECT n.id, n.kind, n.text, n.created, n.tier FROM edges e JOIN nodes n ON n.id = CASE WHEN e.a = $id THEN e.b ELSE e.a END " +
            "WHERE (e.a = $id OR e.b = $id) AND n.kind != '$SET_ASIDE' ORDER BY e.w DESC LIMIT $n", arrayOf<String>()
    ).use { c ->
        val out = ArrayList<Hit>()
        while (c.moveToNext()) out.add(Hit(c.getLong(0), c.getString(1), c.getString(2), c.getLong(3), 0.0, c.getInt(4)))
        out
    }

    /** The newest memories and the strongest links between them, for drawing the web. */
    fun web(n: Int): Pair<List<Hit>, List<Triple<Long, Long, Double>>> {
        val nodes = recent(n)
        if (nodes.isEmpty()) return nodes to emptyList()
        val ids = nodes.joinToString(",") { it.id.toString() }
        val links = db.readableDatabase.rawQuery(
            "SELECT a, b, w FROM edges WHERE a IN ($ids) AND b IN ($ids) ORDER BY w DESC LIMIT ${n * 3}", arrayOf<String>()
        ).use { c ->
            val out = ArrayList<Triple<Long, Long, Double>>()
            while (c.moveToNext()) out.add(Triple(c.getLong(0), c.getLong(1), c.getDouble(2)))
            out
        }
        return nodes to links
    }

    private fun maintain(now: Long) {
        val last = store.getLong("lastMaintain", now).let { if (it == 0L) now else it }
        store.putNum("lastMaintain", now)
        val days = (now - last).toDouble() / DAY
        val protect = g("protectImportance")
        val warmDays = g("warmDays")
        val coldDays = g("coldDays")
        var compressed = 0
        val w = db.writableDatabase
        w.beginTransaction()
        try {
            if (days > 0) {
                val factor = (1 - g("edgeDecayPerDay")).pow(days)
                w.execSQL("UPDATE edges SET w = w * ?", arrayOf<Any>(factor))
                w.execSQL("DELETE FROM edges WHERE w < 0.02")
            }
            // Protected memories always stay fully available.
            val protectedCold = ids(w, "SELECT id FROM nodes WHERE importance >= ? AND tier > 0", protect.toString())
            for (id in protectedCold) rehydrate(w, id)

            // Everything else cools with age; frequent use slows the cooling.
            data class Row(val id: Long, val last: Long, val uses: Int, val tier: Int, val text: String)
            val rows = ArrayList<Row>()
            w.rawQuery(
                "SELECT id, last_access, uses, tier, text FROM nodes WHERE importance < ? AND tier < 2 LIMIT 5000",
                arrayOf(protect.toString())
            ).use { c -> while (c.moveToNext()) rows.add(Row(c.getLong(0), c.getLong(1), c.getInt(2), c.getInt(3), c.getString(4))) }
            for (row in rows) {
                val age = (now - row.last).toDouble() / DAY
                val effectiveAge = age / (1 + ln(1.0 + row.uses))
                if (effectiveAge > coldDays) {
                    val s = summarize(row.text)
                    w.execSQL("INSERT OR REPLACE INTO archive(node, text) VALUES (?, ?)", arrayOf<Any>(row.id, row.text))
                    w.execSQL("UPDATE nodes SET text = ?, summary = ?, tier = 2 WHERE id = ?", arrayOf<Any>(s, s, row.id))
                    compressed++
                } else if (effectiveAge > warmDays && row.tier == 0) {
                    w.execSQL("UPDATE nodes SET tier = 1 WHERE id = ?", arrayOf<Any>(row.id))
                }
            }
            w.setTransactionSuccessful()
        } finally {
            w.endTransaction()
        }
        setAsideGeneralTopics(w)
        if (compressed > 0) journal("Compressed $compressed unused memories (originals kept in the archive).")
    }

    private fun ids(w: SQLiteDatabase, sql: String, vararg args: String): List<Long> =
        w.rawQuery(sql, arrayOf(*args)).use { c ->
            val out = ArrayList<Long>()
            while (c.moveToNext()) out.add(c.getLong(0))
            out
        }

    fun summarize(text: String): String {
        val first = text.trim().split(Regex("(?<=[.!?])\\s+")).firstOrNull() ?: text
        val keys = Text.terms(text).groupingBy { it }.eachCount().entries
            .sortedByDescending { it.value }.take(5).joinToString(", ") { it.key }
        return Text.clip(first, 140) + if (keys.isNotEmpty()) "  [$keys]" else ""
    }

    // ------------------------------------------------------------------ self-knowledge

    private fun count(sql: String, vararg args: String): Long =
        db.readableDatabase.rawQuery(sql, arrayOf(*args)).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }

    fun tierCounts(): Triple<Long, Long, Long> = Triple(
        count("SELECT COUNT(*) FROM nodes WHERE tier = 0"),
        count("SELECT COUNT(*) FROM nodes WHERE tier = 1"),
        count("SELECT COUNT(*) FROM nodes WHERE tier = 2"),
    )

    override fun fitness(): Double {
        val q = store.getLong("lookups")
        val hit = if (q < 5) 0.5 else store.getDouble("foundRate", 0.5)
        val hot = tierCounts().first
        val pressure = min(1.0, hot / 5000.0)
        return 0.8 * hit + 0.2 * (1 - pressure)
    }

    /** Locked self-test: genes make sense together, and recall still works. */
    override fun selfTest(): Boolean {
        if (genome.values().values.any { it.isNaN() }) return false
        if (g("coldDays") <= g("warmDays")) return false
        val probe = db.readableDatabase.rawQuery(
            "SELECT text FROM nodes WHERE tier = 0 AND kind != '$SET_ASIDE' ORDER BY id DESC LIMIT 1", arrayOf<String>()
        ).use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: return true
        if (typed(probe).terms.isEmpty()) return true
        return query(probe, 5, dryRun = true).isNotEmpty()
    }

    override fun validateSkill(type: String, spec: JSONObject): String? {
        if (type != "guard") return "Memory only grows 'guard' skills"
        val word = spec.optString("word")
        if (Text.terms(word) != listOf(word) || word.length > 30) return "guard word must be one meaningful lowercase word"
        if (Text.generic(word)) return "'$word' is too general to guard"
        return null
    }

    /** One year ago today, and the most important thing from last week, for the briefings. */
    private fun briefLines(kind: String): List<String> {
        val out = ArrayList<String>()
        val zone = java.time.ZoneId.systemDefault()
        when (kind) {
            "morning" -> {
                val today = java.time.LocalDate.now(zone)
                for ((label, d) in lookBack(today)) {
                    val from = d.atStartOfDay(zone).toInstant().toEpochMilli()
                    val to = d.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
                    val text = db.readableDatabase.rawQuery(
                        "SELECT text FROM nodes WHERE created >= ? AND created < ? AND kind IN ('note','journal','insight') ORDER BY importance DESC LIMIT 1",
                        arrayOf(from.toString(), to.toString())
                    ).use { c -> if (c.moveToFirst()) c.getString(0) else null }
                    if (text != null) { out.add("$label: " + com.ancilla.seed.Text.clip(text, 160)); break }
                }
            }
            "review" -> {
                val since = System.currentTimeMillis() - 7L * 86_400_000L
                db.readableDatabase.rawQuery(
                    "SELECT text FROM nodes WHERE created >= ? AND kind NOT IN ('knowledge', 'review', '$SET_ASIDE') ORDER BY importance DESC, created DESC LIMIT 2", arrayOf(since.toString())
                ).use { c -> while (c.moveToNext()) out.add("Kept this week: " + com.ancilla.seed.Text.clip(c.getString(0), 160)) }
            }
        }
        return out
    }

    override fun starterPlaybook() = listOf(
        "Anything they say to remember is kept forever and never faded.",
        "Prefer what they said themselves over what was inferred.",
        "When two memories disagree, keep both and note the newer one.",
        "Other people's details stay in the people list, never in memories.",
    )

    override fun summary(): String {
        val (hot, warm, cold) = tierCounts()
        val edges = count("SELECT COUNT(*) FROM edges")
        val total = hot + warm + cold
        if (total == 0L) return "No memories yet."
        val meaning = if (Ai.canEmbed(ctx)) ", ${meaningCount()} linked by meaning" else ""
        return "$total memories ($hot hot · $warm warm · $cold compressed), $edges links$meaning."
    }

    override fun detail(): JSONObject {
        val (hot, warm, cold) = tierCounts()
        return JSONObject().put("hot", hot).put("warm", warm).put("cold", cold)
            .put("edges", count("SELECT COUNT(*) FROM edges"))
            .put("queries", store.getLong("lookups"))
            .put("hitRate", store.getDouble("foundRate", 0.0))
            .put("missed", missed().joinToString("; "))
    }

    // ------------------------------------------------------------------ growth

    override suspend fun reflect(): List<JSONObject> {
        val out = mutableListOf<JSONObject>()
        if (tierCounts().first > 3000) {
            genome.nudge("coldDays", -5.0)?.let {
                out.add(Proposals.param(Seeds.MEMORY, "coldDays", it, "Over 3,000 memories are fully active; compress sooner."))
            }
        }

        // Capability growth for a sibling: topics you keep coming back to → Knowledge watches them.
        val zone = java.time.ZoneId.systemDefault()
        val said = db.readableDatabase.rawQuery(
            "SELECT created, kind, text FROM nodes WHERE created > ? AND kind IN ('note', 'chat', 'journal') ORDER BY id DESC LIMIT 1000",
            arrayOf((System.currentTimeMillis() - 14 * DAY).toString())
        ).use { c ->
            val rows = ArrayList<Pair<String, String>>()
            while (c.moveToNext()) {
                val day = java.time.Instant.ofEpochMilli(c.getLong(0)).atZone(zone).toLocalDate().toString()
                rows.add(day to Topics.theirWords(c.getString(1), c.getString(2)))
            }
            rows
        }
        for (t in Topics.pick(said).take(2)) {
            proposeOnce(
                "watch:${t.word}",
                Proposals.skill(
                    Seeds.KNOWLEDGE,
                    SkillDef("watch:${t.word}", "watch", JSONObject().put("topic", t.word)),
                    "You brought up '${t.word}' on ${t.days} different days in the last two weeks."
                ),
                out
            )
        }
        return out
    }

    companion object {
        /** Days the morning looks back to, in order, stopping at the first that has a note: a year, six months, a month. */
        fun lookBack(today: java.time.LocalDate): List<Pair<String, java.time.LocalDate>> = listOf(
            "A year ago today" to today.minusYears(1),
            "Six months ago today" to today.minusMonths(6),
            "A month ago today" to today.minusMonths(1),
        ).filter { it.second.dayOfMonth == today.dayOfMonth } // Mar 29-31 have no "a month ago"; don't show Feb 28's note four days running

        const val DAY = 86_400_000L
        /** Kept, but left out of recall. */
        private const val SET_ASIDE = "set-aside"

        /** How many different words of one memory can be searched for. */
        private const val MAX_WORDS = 400
        /** Locked: memories containing these words are never compressed. */
        val GUARDS = setOf(
            "allergy", "allergic", "allergies", "anaphylaxis", "medication", "medications", "medicine",
            "prescription", "prescribed", "dose", "dosage", "diagnosis", "diagnosed", "emergency",
            "epipen", "asthma", "seizure", "seizures", "diabetes", "insulin", "surgery",
        )
    }
}
