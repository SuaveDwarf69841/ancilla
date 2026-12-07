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
import com.ancilla.seed.Proposals
import com.ancilla.seed.SeedBrain
import com.ancilla.seed.SeedMessage
import com.ancilla.seed.Seeds
import com.ancilla.seed.Text
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.sqrt

class KnowledgeDb(ctx: Context) : SecureDb(ctx, "knowledge.db", 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE docs (id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL, added INTEGER NOT NULL, chars INTEGER NOT NULL)")
        db.execSQL("CREATE VIRTUAL TABLE chunks USING fts4(doc_id, title, body)")
        db.execSQL("CREATE TABLE sent (chunk INTEGER PRIMARY KEY)")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}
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

    private val db = KnowledgeDb(ctx)

    data class Passage(val rowid: Long, val title: String, val text: String, val score: Double)

    override fun validateSkill(type: String, spec: JSONObject): String? {
        if (type != "watch") return "Knowledge only grows 'watch' skills"
        val t = spec.optString("topic")
        if (Text.terms(t) != listOf(t) || t.length > 30) return "topic must be one meaningful lowercase word"
        return null
    }

    // ------------------------------------------------------------------ messages

    override suspend fun handle(msg: SeedMessage): JSONObject? {
        if (msg.type != Msg.QUERY) return null
        val hits = search(msg.payload.optString("text"), msg.payload.optInt("k", 3))
        store.ema("hitRate", if (hits.isEmpty()) 0.0 else 1.0)
        store.putNum("queries", store.getLong("queries") + 1)
        return JSONObject().put("results", JSONArray(hits.map {
            JSONObject().put("title", it.title).put("text", it.text).put("score", it.score)
        }))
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
        val title = name.substringBeforeLast('.')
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
}
