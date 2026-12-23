package com.ancilla.knowledge

import com.ancilla.seed.Text
import java.time.LocalDate

/**
 * One fact a day for the morning briefing, from your own library. It leans toward what you've been
 * studying (the decks you reviewed this week) and never repeats a passage until the library runs out.
 */
object DailyFact {
    private const val MAX_CHARS = 240
    private val SKIP = Regex("(?i)not a substitute|general information|this pack|this guide|in this (section|pack)")

    /** The first sentence or two of a passage, as long as it reads as a fact on its own. */
    fun extract(body: String): String? {
        val sentences = body.replace(Regex("\\s+"), " ").trim()
            .split(Regex("(?<=[.!?])\\s+(?=[A-Z0-9\"'])"))
            .map { it.trim() }
            .filter { it.length in 25..MAX_CHARS && !SKIP.containsMatchIn(it) && it.last() in ".!?" }
        val first = sentences.firstOrNull() ?: return null
        val second = sentences.getOrNull(1)
        return if (second != null && first.length + second.length + 1 <= MAX_CHARS && first.length < 90) "$first $second" else first
    }

    /** Titles worth leaning toward: library documents that share a word with a deck you reviewed lately. */
    fun preferred(titles: List<String>, recentTopics: List<String>): List<String> {
        val words = recentTopics.flatMap { Text.terms(it) }.toSet()
        if (words.isEmpty()) return emptyList()
        return titles.filter { t -> Text.terms(t).any { it in words } }
    }

    fun today(kb: KnowledgeBrain): Pair<String, String>? {
        val date = LocalDate.now().toString()
        if (kb.store.get("fact:date") == date) {
            val t = kb.store.get("fact:title") ?: return null
            return t to (kb.store.get("fact:text") ?: return null)
        }
        val shown = (kb.store.get("fact:shown") ?: "").split(",").mapNotNull { it.toLongOrNull() }.toSet()
        val db = kb.db.readableDatabase
        val titles = db.rawQuery("SELECT DISTINCT title FROM chunks", arrayOf<String>()).use { c ->
            val out = ArrayList<String>(); while (c.moveToNext()) out.add(c.getString(0)); out
        }
        if (titles.isEmpty()) return null
        val since = System.currentTimeMillis() - 7L * 86_400_000L
        val topics = db.rawQuery("SELECT DISTINCT c.topic FROM reviews r JOIN cards c ON c.id = r.card WHERE r.ts >= ? AND c.topic != ''",
            arrayOf(since.toString())).use { c -> val out = ArrayList<String>(); while (c.moveToNext()) out.add(c.getString(0)); out }
        val order = (preferred(titles, topics).shuffled() + titles.shuffled()).distinct()
        for (title in order) {
            val picked = db.rawQuery("SELECT rowid, body FROM chunks WHERE title = ? ORDER BY random() LIMIT 30", arrayOf(title)).use { c ->
                var found: Pair<Long, String>? = null
                while (found == null && c.moveToNext()) {
                    val id = c.getLong(0)
                    if (id in shown) continue
                    extract(c.getString(1))?.let { found = id to it }
                }
                found
            } ?: continue
            kb.store.put("fact:date", date)
            kb.store.put("fact:title", title)
            kb.store.put("fact:text", picked.second)
            kb.store.put("fact:shown", (shown + picked.first).toList().takeLast(500).joinToString(","))
            return title to picked.second
        }
        // Everything has been shown: start again.
        if (shown.isNotEmpty()) { kb.store.put("fact:shown", ""); return today(kb) }
        return null
    }

    fun briefLine(kb: KnowledgeBrain): String? = today(kb)?.let { (title, text) -> "Today's fact ($title): $text" }
}
