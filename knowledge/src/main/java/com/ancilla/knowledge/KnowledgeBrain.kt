package com.ancilla.knowledge

import android.content.ContentValues
import android.content.Context
import net.zetetic.database.sqlcipher.SQLiteDatabase
import com.ancilla.seed.SecureDb
import android.net.Uri
import android.provider.OpenableColumns
import com.ancilla.seed.Bus
import com.ancilla.seed.Gene
import com.ancilla.seed.Msg
import com.ancilla.seed.Offer
import com.ancilla.seed.Proposals
import com.ancilla.seed.SeedBrain
import com.ancilla.seed.SeedMessage
import com.ancilla.seed.Seeds
import com.ancilla.seed.Text
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.sqrt

class KnowledgeDb(ctx: Context) : SecureDb(ctx, "knowledge.db", 3) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE docs (id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL, added INTEGER NOT NULL, chars INTEGER NOT NULL)")
        db.execSQL("CREATE VIRTUAL TABLE chunks USING fts4(doc_id, title, body)")
        db.execSQL("CREATE TABLE sent (chunk INTEGER PRIMARY KEY)")
        v2(db)
        v3(db)
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) v2(db)
        if (oldVersion < 3) v3(db)
    }
    private fun v3(db: SQLiteDatabase) {
        // Lessons: the guides being learned from, which of their lessons were read, and where each card comes from.
        // The first backups didn't note their version, so a restored one may already have some of this.
        val has = db.rawQuery("SELECT 1 FROM pragma_table_info('cards') WHERE name = 'source'", arrayOf<String>()).use { it.moveToFirst() }
        if (!has) db.execSQL("ALTER TABLE cards ADD COLUMN source TEXT NOT NULL DEFAULT ''")
        db.execSQL("CREATE TABLE IF NOT EXISTS guides (title TEXT PRIMARY KEY, touched INTEGER NOT NULL, lessons INTEGER NOT NULL, next TEXT NOT NULL, minutes INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS lessons (guide TEXT NOT NULL, lesson TEXT NOT NULL, read INTEGER NOT NULL, PRIMARY KEY (guide, lesson))")
    }
    private fun v2(db: SQLiteDatabase) {
        // Tutor: review cards scheduled with FSRS.
        db.execSQL("CREATE TABLE cards (id INTEGER PRIMARY KEY AUTOINCREMENT, front TEXT NOT NULL, back TEXT NOT NULL, topic TEXT NOT NULL DEFAULT '', " +
            "created INTEGER NOT NULL, due INTEGER NOT NULL, stability REAL NOT NULL DEFAULT 0, difficulty REAL NOT NULL DEFAULT 0, " +
            "reps INTEGER NOT NULL DEFAULT 0, lapses INTEGER NOT NULL DEFAULT 0, last INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("CREATE TABLE reviews (ts INTEGER NOT NULL, card INTEGER NOT NULL, grade INTEGER NOT NULL)")
        // Learning paths: an ordered set of steps toward something you want to understand.
        db.execSQL("CREATE TABLE paths (id INTEGER PRIMARY KEY AUTOINCREMENT, topic TEXT NOT NULL, steps TEXT NOT NULL, done INTEGER NOT NULL DEFAULT 0, created INTEGER NOT NULL)")
        // Hobby projects: what you're making, where it's at, and the next step.
        db.execSQL("CREATE TABLE projects (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, status TEXT NOT NULL DEFAULT 'active', " +
            "next_step TEXT NOT NULL DEFAULT '', notes TEXT NOT NULL DEFAULT '', updated INTEGER NOT NULL)")
    }
}

/**
 * Knowledge: an offline library you fill by importing files (text, Markdown, HTML —
 * e.g. saved articles, Wikipedia pages, study notes). Full-text searchable, used by Core
 * to ground answers. Grows "watch" skills: topics it keeps an eye on and feeds to Memory.
 * Files come IN only; nothing ever goes out.
 */
class KnowledgeBrain(ctx: Context) : SeedBrain(ctx) {
    override val displayName = "Knowledge"

    override val genes = listOf(
        Gene("passageChars", 700.0, 300.0, 1500.0),
        Gene("digestPerTopic", 2.0, 1.0, 5.0),
    )

    internal val db = KnowledgeDb(ctx)
    val tutor by lazy { Tutor(this) }

    data class Passage(val rowid: Long, val title: String, val text: String, val score: Double)

    override fun validateSkill(type: String, spec: JSONObject): String? {
        if (type != "watch") return "Knowledge only grows 'watch' skills"
        val t = spec.optString("topic")
        if (Text.terms(t) != listOf(t) || t.length > 30) return "topic must be one meaningful lowercase word"
        if (!Text.watchable(t)) return "'$t' is too general to watch"
        return null
    }

    /** Watching a topic means passing on library passages about it, so there must be some, and not everywhere. */
    override fun worthGrowing(type: String, spec: JSONObject): String? {
        if (type != "watch") return null
        val topic = spec.optString("topic")
        val n = db.readableDatabase.rawQuery("SELECT COUNT(*) FROM chunks WHERE chunks MATCH ?", arrayOf(topic)).use { c ->
            if (c.moveToFirst()) c.getLong(0) else 0L
        }
        val all = chunkCount()
        return when {
            n == 0L -> "nothing in the library about '$topic' yet"
            all >= 20 && n * 5 > all * 2 -> "'$topic' is all through the library, so it isn't a topic"
            else -> null
        }
    }

    // ------------------------------------------------------------------ messages

    override suspend fun handle(msg: SeedMessage): JSONObject? {
        when (msg.type) {
            Msg.ACT -> {
                val a = msg.payload.optJSONObject("args") ?: JSONObject()
                when (msg.payload.optString("tool")) {
                    "plan_trip" -> return JSONObject().put("message", Trips.plan(this, a.optString("place"), a.optString("date")))
                    "log_bench" -> return JSONObject().put("message", Workshop.log(this, a.optString("project"), a.optInt("minutes", 0), a.optString("done"), a.optString("next")))
                    "log_find" -> return JSONObject().put("message", Trips.logFind(this, a.optString("what"), a.optString("where"), a.optString("note")))
                    "guide_start" -> return JSONObject().put("message", Steps.start(this, a.optString("topic")))
                    "guide_step" -> return JSONObject().put("message", Steps.step(this, a.optString("action", "next")))
                    "quiz_me" -> return JSONObject().put("message", Quiz.start(this, a.optString("topic")))
                    "grade_card" -> return JSONObject().put("message", Quiz.grade(this, a.optString("result")))
                    "start_path" -> {
                        val t = a.optString("topic").trim()
                        if (t.isBlank()) return JSONObject().put("message", "What would you like to learn?")
                        // Lessons from the library come first: those are facts it can stand behind.
                        Courses.fromChat(this, t)?.let { return JSONObject().put("message", it) }
                        val p = Paths.create(this, t) ?: return JSONObject().put("message", "Couldn't plan that without the thinking model.")
                        return JSONObject().put("message", "Learning path for $t (${p.steps.size} steps). First: ${p.steps.first()}" +
                            if (search(t, 1).isEmpty()) " Your library has nothing on $t yet, so this is only a plan: a guide or file on it, added in Library, turns it into lessons." else "")
                    }
                }
                if (msg.payload.optString("tool") != "add_card") return null
                val front = a.optString("front").trim()
                val back = a.optString("back").trim()
                if (front.isBlank() || back.isBlank()) return JSONObject().put("message", "A card needs a question and an answer.")
                tutor.add(front, back, a.optString("topic"))
                return JSONObject().put("message", "Added a review card: \"${Text.clip(front, 60)}\". It will come up tomorrow.")
            }
            Msg.OFFER -> return JSONObject().put("offers", JSONArray(offers().map { it.json() }))
            Msg.BRIEF -> return JSONObject().put("lines", JSONArray(if (msg.payload.optString("kind") == "ask") Asked.lines(this, msg.payload) else briefLines(msg.payload.optString("kind"))))
            Msg.METRIC -> { onAppData(msg.payload); return null }
        }
        if (msg.type != Msg.QUERY) return null
        val k = msg.payload.optInt("k", 3)
        val hits = if (k > 0) search(msg.payload.optString("text"), k) else emptyList()
        if (k > 0 && !msg.payload.optBoolean("look")) {
            store.ema("hitRate", if (hits.isEmpty()) 0.0 else 1.0)
            store.putNum("queries", store.getLong("queries") + 1)
        }
        return JSONObject().put("results", JSONArray(hits.map {
            JSONObject().put("title", it.title).put("text", it.text).put("score", it.score)
        })).also { r -> try { Steps.current(this)?.let { r.put("guide", it) } } catch (e: Exception) { } }
    }

    /** Small things to do instead of scrolling: a few cards, a project's next step, a learning step. */
    private fun offers(): List<Offer> {
        val learn = "com.ancilla.knowledge.LearnActivity"
        val out = ArrayList<Offer>()
        val n = minOf(tutor.dueCount(), LearnActivity.FEW)
        if (n >= 3) out.add(Offer("cards", "$n quiz cards, about ${tutor.minutesFor(n)} minute${if (tutor.minutesFor(n) == 1) "" else "s"}", learn, "review"))
        Projects.active(this).firstOrNull { it.next.isNotBlank() }?.let { out.add(Offer("project", "${it.name}, next step: ${it.next.trim().trimEnd('.')}", learn)) }
        Courses.current(this)?.let { out.add(Offer("lesson", "a ${it.minutes} minute lesson, ${it.next}", learn, "lesson")) }
        Paths.current(this)?.let { (topic, step) -> out.add(Offer("path", "the next step in $topic: ${step.trim().trimEnd('.')}", learn)) }
        return out
    }

    // ------------------------------------------------------------------ library

    fun importFile(uri: Uri): String {
        val cr = ctx.contentResolver
        val name = cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: "Untitled"
        val raw = cr.openInputStream(uri)?.use { s ->
            val bytes = s.readBytes()
            if (bytes.size > 30_000_000) return "$name is too big (max 30 MB)."
            String(bytes, Charsets.UTF_8)
        } ?: return "Couldn't open $name."
        val lower = name.lowercase()
        val text = if (lower.endsWith(".html") || lower.endsWith(".htm") || raw.trimStart().startsWith("<")) stripHtml(raw) else raw
        return importText(name.substringBeforeLast('.'), text)
    }

    fun hasDoc(title: String): Boolean =
        db.readableDatabase.rawQuery("SELECT 1 FROM docs WHERE title = ?", arrayOf(title)).use { it.moveToFirst() }

    fun importText(title: String, text: String): String {
        val name = title
        val chunks = chunk(text)
        if (chunks.isEmpty()) return "$name had no readable text."

        val w = db.writableDatabase
        w.beginTransaction()
        try {
            val docId = w.insert("docs", null, ContentValues().apply {
                put("title", title); put("added", System.currentTimeMillis()); put("chars", text.length)
            })
            for (c in chunks) {
                w.insert("chunks", null, ContentValues().apply { put("doc_id", docId); put("title", title); put("body", c) })
            }
            w.setTransactionSuccessful()
        } finally {
            w.endTransaction()
        }
        journal("Added '$title' to the library (${chunks.size} passages).")
        Bus.send(ctx, Seeds.MEMORY, Msg.STORE, JSONObject().put("kind", "knowledge")
            .put("text", "Added to library: $title. ${Text.clip(chunks.first(), 200)}").put("importance", 0.3))
        return "Added '$title' (${chunks.size} passages)."
    }

    private fun stripHtml(s: String): String = s
        .replace(Regex("(?is)<(script|style|nav|footer|header)[^>]*>.*?</\\1>"), " ")
        .replace(Regex("(?i)<br\\s*/?>|</p>|</h[1-6]>|</li>|</div>"), "\n\n")
        .replace(Regex("<[^>]+>"), " ")
        .replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
        .replace("&quot;", "\"").replace("&#39;", "'")
        .replace(Regex("[ \\t]+"), " ")
        .replace(Regex("\\n\\s*\\n\\s*(\\n\\s*)+"), "\n\n")

    private fun chunk(text: String): List<String> {
        val out = ArrayList<String>()
        val sb = StringBuilder()
        for (para in text.split(Regex("\\n\\s*\\n"))) {
            val p = para.trim()
            if (p.isEmpty()) continue
            if (sb.length + p.length > 1200 && sb.isNotEmpty()) {
                out.add(sb.toString()); sb.setLength(0)
            }
            if (p.length > 2400) {
                p.chunked(1200).forEach { out.add(it) }
            } else {
                if (sb.isNotEmpty()) sb.append("\n\n")
                sb.append(p)
            }
        }
        if (sb.isNotEmpty()) out.add(sb.toString())
        return out.filter { it.length >= 40 }
    }

    fun search(query: String, k: Int, exclude: Set<Long> = emptySet()): List<Passage> {
        val toks = Text.terms(query).distinct().take(12)
        if (toks.isEmpty()) return emptyList()
        val match = toks.joinToString(" OR ")
        val maxChars = g("passageChars").toInt()
        val found = ArrayList<Passage>()
        db.readableDatabase.rawQuery("SELECT rowid, title, body FROM chunks WHERE chunks MATCH ? LIMIT 80", arrayOf(match)).use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                if (id in exclude) continue
                val title = c.getString(1)
                val body = c.getString(2)
                val lowBody = body.lowercase()
                val lowTitle = title.lowercase()
                var score = 0.0
                for (t in toks) {
                    score += Regex("\\b${Regex.escape(t)}").findAll(lowBody).count()
                    if (lowTitle.contains(t)) score += 3
                }
                score /= sqrt(body.length / 500.0 + 1)
                found.add(Passage(id, title, Text.clip(body, maxChars), score))
            }
        }
        return found.sortedByDescending { it.score }.take(k.coerceIn(1, 10))
    }

    fun docCount(): Long = db.readableDatabase.rawQuery("SELECT COUNT(*) FROM docs", arrayOf<String>()).use { c -> if (c.moveToFirst()) c.getLong(0) else 0 }
    fun chunkCount(): Long = db.readableDatabase.rawQuery("SELECT COUNT(*) FROM chunks", arrayOf<String>()).use { c -> if (c.moveToFirst()) c.getLong(0) else 0 }

    fun recentDocs(n: Int): List<String> =
        db.readableDatabase.rawQuery("SELECT title FROM docs ORDER BY id DESC LIMIT ?", arrayOf(n.toString())).use { c ->
            val out = ArrayList<String>()
            while (c.moveToNext()) out.add(c.getString(0))
            out
        }

    // ------------------------------------------------------------------ ticking

    override suspend fun tick() {
        try { Packs.linkOld(ctx, this) } catch (e: Exception) { journal("Couldn't match older cards to their guides: ${e.message}") }
        tutor.nudgeIfDue()
        try { Trips.tick(this) } catch (e: Exception) { journal("Trip reminder problem: ${e.message}") }
        Projects.checkStale(this)
        val today = java.time.LocalDate.now().toString()
        if (store.get("watchDate") == today) return
        store.put("watchDate", today)
        val sent = db.readableDatabase.rawQuery("SELECT chunk FROM sent", arrayOf<String>()).use { c ->
            val s = HashSet<Long>()
            while (c.moveToNext()) s.add(c.getLong(0))
            s
        }
        for (s in skills.list("watch")) {
            val topic = s.spec.optString("topic")
            val hits = search(topic, g("digestPerTopic").toInt(), exclude = sent)
            skills.recordUse(s.id, hits.isNotEmpty())
            for (h in hits) {
                Bus.send(ctx, Seeds.MEMORY, Msg.STORE, JSONObject().put("kind", "knowledge")
                    .put("text", "From your library on '$topic' — ${h.title}: ${h.text}").put("importance", 0.4))
                db.writableDatabase.insertWithOnConflict("sent", null, ContentValues().apply { put("chunk", h.rowid) }, SQLiteDatabase.CONFLICT_IGNORE)
                sent.add(h.rowid)
            }
            if (hits.isNotEmpty()) journal("Shared ${hits.size} passage(s) about '$topic' with Memory.")
        }
    }

    // ------------------------------------------------------------------ self-knowledge

    override fun fitness(): Double {
        if (store.getLong("queries") < 5) return 0.5
        return store.getDouble("hitRate", 0.5)
    }

    override fun selfTest(): Boolean {
        val probe = db.readableDatabase.rawQuery("SELECT body FROM chunks LIMIT 1", arrayOf<String>()).use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: return true
        if (Text.terms(probe).isEmpty()) return true
        return search(probe.take(200), 1).isNotEmpty()
    }

    override fun detail(): JSONObject = JSONObject()
        .put("due", tutor.dueCount()).put("cards", tutor.count()).put("docs", docCount())
        .put("step", Paths.current(this)?.second ?: "").put("lesson", Courses.nextJson(this))
        .put("projects", JSONArray(Projects.active(this).take(6).map { it.name }))
        .put("quiz", Quiz.pending(this)?.let { JSONObject().put("front", it.front).put("back", it.back) } ?: JSONObject.NULL)
        .put("guide", try { Steps.current(this) ?: "" } catch (e: Exception) { "" })
        .put("trip", Trips.upcoming(this).firstOrNull { it.optString("date") == java.time.LocalDate.now().toString() }?.optString("place") ?: "")

    override fun summary(): String {
        val d = docCount()
        if (d == 0L) return "Library is empty. Import some files."
        return "$d documents (${chunkCount()} passages). Recent: ${recentDocs(3).joinToString(", ")}."
    }

    // ------------------------------------------------------------------ growth

    override suspend fun reflect(): List<JSONObject> {
        val out = mutableListOf<JSONObject>()
        val q = store.getLong("queries")
        val hit = store.getDouble("hitRate", 0.5)
        val core = Bus.request(ctx, Seeds.CORE, Msg.STATUS) ?: return out
        val passages = core.optJSONObject("genome")?.optDouble("knowledgePassages", 2.0) ?: 2.0
        if (q >= 20 && hit >= 0.7 && passages < 5) {
            out.add(Proposals.param(Seeds.CORE, "knowledgePassages", passages + 1,
                "The library answers ${(hit * 100).toInt()}% of questions — give Core more of it."))
        } else if (q >= 20 && hit < 0.2 && passages > 1) {
            out.add(Proposals.param(Seeds.CORE, "knowledgePassages", passages - 1,
                "The library rarely has relevant passages; save Core's attention for other seeds."))
        }
        return out
    }

    // ------------------------------------------------------------------ briefings, apps, playbook

    private fun briefLines(kind: String): List<String> {
        val out = ArrayList<String>()
        val due = tutor.dueCount()
        when (kind) {
            "morning" -> {
                if (due > 0) out.add("$due review card${if (due == 1) "" else "s"} ready (about ${tutor.minutesFor(due)} min).")
                Projects.active(this).firstOrNull { it.next.isNotBlank() }?.let { p ->
                    out.add("Next on ${p.name}: ${p.next}")
                    try { Steps.briefLine(Steps.guides(ctx), p.name, p.next, Steps.current(this))?.let { out.add(it) } } catch (e: Exception) { journal("Guide hint problem: ${e.message}") }
                }
                Courses.current(this)?.let { out.add("Next short lesson: ${it.next}, from ${it.guide} (about ${it.minutes} min).") }
                Paths.current(this)?.let { (topic, step) -> out.add("Learning $topic, next step: $step") }
                Trips.briefLine(this)?.let { out.add(it) }
                if (store.get("fact:on") != "0") try { DailyFact.briefLine(this)?.let { out.add(it) } } catch (e: Exception) { journal("Daily fact problem: ${e.message}") }
            }
            "evening" -> {
                val n = tutor.reviewedToday()
                val read = Courses.readSince(this, tutor.startOfToday())
                if (read > 0) out.add("You read $read short lesson${if (read == 1) "" else "s"} today.")
                if (n > 0) out.add("You reviewed $n card${if (n == 1) "" else "s"} today.")
                Tutor.streakLine(Tutor.streak(tutor.reviewDays(), java.time.LocalDate.now()), n > 0)?.let { out.add(it) }
                val endOfTomorrow = tutor.startOfToday() + 2L * 86_400_000L
                tutor.dueBy(endOfTomorrow).let { t -> Tutor.tomorrowLine(t, tutor.minutesFor(t))?.let { out.add(it) } }
            }
            "review" -> {
                out.add("Cards reviewed this week: ${tutor.reviewedSince(System.currentTimeMillis() - 7L * 86_400_000L)}; retention ${tutor.retentionText()}.")
                val facts = tutor.facts()
                val stuck = facts.count { it.state == Learned.State.LEARNED && it.since >= System.currentTimeMillis() - 7L * 86_400_000L }
                if (stuck > 0) out.add("$stuck fact${if (stuck == 1) "" else "s"} stuck this week: remembered after a week or more away.")
                val shaky = Learned.tricky(facts).size
                if (shaky > 0) out.add("$shaky card${if (shaky == 1) "" else "s"} could use extra practice in Learn.")
                val week = 7L * 86_400_000L; val now = System.currentTimeMillis()
                val thisWeek = Courses.readSince(this, now - week)
                Courses.weekLine(thisWeek, Courses.readSince(this, now - 2 * week) - thisWeek)?.let { out.add(it) }
                Tutor.topicLine(tutor.topicsSince(System.currentTimeMillis() - 7L * 86_400_000L))?.let { out.add(it) }
                Trips.monthLine(this)?.let { out.add(it) }
                val a = Projects.active(this)
                val bench = Workshop.weekLines(this)
                if (bench.isNotEmpty()) out.addAll(bench)
                else if (a.isNotEmpty()) out.add("Projects on the go: " + a.joinToString(", ") { it.name } + ".")
            }
        }
        return out
    }

    /** Rock & Gem Guide finds arrive here: each new find becomes a card, so you learn your own collection. */
    private fun onAppData(p: JSONObject) {
        if (p.optString("app") != "rockgem") return
        val finds = p.optJSONObject("data")?.optJSONArray("recent_finds") ?: return
        for (i in 0 until finds.length()) {
            val f = finds.optJSONObject(i) ?: continue
            val name = f.optString("name").trim()
            val key = "find:" + f.optString("id", name)
            if (name.isBlank() || store.get(key) != null) continue
            store.put(key, "1")
            val clues = listOf("hardness", "lustre", "streak", "colour", "where").mapNotNull { k -> f.optString(k).takeIf { it.isNotBlank() }?.let { "$k: $it" } }
            if (clues.isNotEmpty()) tutor.add("Which of your finds: ${clues.joinToString(", ")}?", name, "rocks")
        }
    }

    override fun starterPlaybook() = listOf(
        "Teach hint-first: give the smallest useful hint, then a bigger one, then the answer only if asked.",
        "Keep review sessions short; ten cards a day beats fifty once a week.",
        "Tie new ideas to something they already know or own (their tools, their finds, their work).",
        "Suggest a teach-back when a topic has been studied three times.",
        "Projects need one concrete next step, small enough to start in ten minutes.",
    )
}
