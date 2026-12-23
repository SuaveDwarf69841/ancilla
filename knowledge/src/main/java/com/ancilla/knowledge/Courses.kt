package com.ancilla.knowledge

import android.content.ContentValues
import net.zetetic.database.sqlcipher.SQLiteDatabase
import org.json.JSONObject

/** Where a card comes from: a guide in the library and the heading it sits under. */
data class Source(val guide: String, val head: String) {
    override fun toString() = "$guide\n$head"
    companion object {
        fun of(s: String): Source? = if (s.isBlank()) null else Source(s.substringBefore('\n'), s.substringAfter('\n', ""))
    }
}

/**
 * Guides you're learning from, one short lesson at a time. A lesson is the guide's own words from your
 * library (or a starter guide inside the app); reading one brings its questions into your cards.
 */
object Courses {
    data class Following(val guide: String, val lessons: Int, val read: Int, val next: String, val minutes: Int)

    /** A guide in the library, cut into lessons. A starter guide can be looked at before it's added. */
    fun course(kb: KnowledgeBrain, guide: String): Course? {
        val db = kb.db.readableDatabase
        val id = db.rawQuery("SELECT id FROM docs WHERE title = ? ORDER BY id DESC LIMIT 1", arrayOf(guide)).use { c -> if (c.moveToFirst()) c.getLong(0) else null }
        // The first part of a very long file is plenty of lessons.
        val text = if (id == null) Packs.text(kb.ctx, guide)
            else db.rawQuery("SELECT body FROM chunks WHERE CAST(doc_id AS INTEGER) = $id ORDER BY rowid LIMIT 1500", arrayOf<String>()).use { c ->
                val sb = StringBuilder(); while (c.moveToNext()) sb.append(c.getString(0)).append("\n\n"); sb.toString()
            }
        return text?.let { CourseText.cut(guide, it) }?.takeIf { it.lessons.isNotEmpty() }
    }

    /** Guides on the go, the last one touched first. */
    fun following(kb: KnowledgeBrain): List<Following> = kb.db.readableDatabase.rawQuery(
        "SELECT g.title, g.lessons, g.next, g.minutes, (SELECT COUNT(*) FROM lessons l WHERE l.guide = g.title) FROM guides g ORDER BY g.touched DESC", arrayOf<String>()).use { c ->
        val out = ArrayList<Following>()
        while (c.moveToNext()) out.add(Following(c.getString(0), c.getInt(1), minOf(c.getInt(4), c.getInt(1)), c.getString(2), c.getInt(3)))
        out
    }

    /** The guide whose next lesson comes up: the last one touched that isn't finished. */
    fun current(kb: KnowledgeBrain): Following? = following(kb).firstOrNull { it.next.isNotEmpty() }

    fun read(kb: KnowledgeBrain, guide: String): Set<String> =
        kb.db.readableDatabase.rawQuery("SELECT lesson FROM lessons WHERE guide = ?", arrayOf(guide)).use { c ->
            val out = HashSet<String>(); while (c.moveToNext()) out.add(c.getString(0)); out
        }

    fun next(kb: KnowledgeBrain, c: Course): Lesson? = read(kb, c.guide).let { done -> c.lessons.firstOrNull { it.title !in done } }

    /** Start (or pick back up) a guide. A starter guide is added to the library first, so its lessons come from there. */
    fun follow(kb: KnowledgeBrain, guide: String): Course? {
        if (!kb.hasDoc(guide) && guide in Packs.packs(kb.ctx)) Packs.addPack(kb.ctx, kb, guide)
        val c = course(kb, guide) ?: return null
        if (following(kb).none { it.guide == guide }) kb.journal("Started lessons from '$guide' (${c.lessons.size} short lessons).")
        save(kb, c)
        return c
    }

    /** Off the list of guides on the go. What was read and every card stay. */
    fun putAway(kb: KnowledgeBrain, guide: String) { kb.db.writableDatabase.delete("guides", "title = ?", arrayOf(guide)) }

    private fun save(kb: KnowledgeBrain, c: Course) {
        val n = next(kb, c)
        kb.db.writableDatabase.insertWithOnConflict("guides", null, ContentValues().apply {
            put("title", c.guide); put("touched", System.currentTimeMillis()); put("lessons", c.lessons.size)
            put("next", n?.title.orEmpty()); put("minutes", n?.minutes ?: 0)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    /** The lesson has been read: note it, and bring its questions into the cards. Returns those cards. */
    fun finish(kb: KnowledgeBrain, c: Course, l: Lesson, asks: List<Ask> = asks(kb, c, l)): List<Tutor.Card> {
        val topic = Packs.asks(kb.ctx, c.guide)?.first ?: c.guide
        val have = kb.tutor.all(5000).associateBy { it.front }
        val out = ArrayList<Tutor.Card>()
        kb.db.together {
            kb.db.writableDatabase.insertWithOnConflict("lessons", null, ContentValues().apply {
                put("guide", c.guide); put("lesson", l.title); put("read", System.currentTimeMillis())
            }, SQLiteDatabase.CONFLICT_REPLACE)
            for (a in asks) {
                val from = Source(c.guide, a.section.ifBlank { l.heads[0] }).toString()
                val old = have[a.front]
                if (old != null && old.source.isBlank()) kb.tutor.setSource(old.id, from)
                kb.tutor.get(old?.id ?: kb.tutor.add(a.front, a.back, topic, from))?.let(out::add)
            }
            save(kb, c)
        }
        return out
    }

    /**
     * What a lesson asks: the questions written for a starter guide, or gaps cut from your own file's sentences.
     * [think] lets the thinking model reword those gaps, which takes a while.
     */
    fun asks(kb: KnowledgeBrain, c: Course, l: Lesson, think: Boolean = false): List<Ask> =
        written(Packs.asks(kb.ctx, c.guide)?.second.orEmpty(), c, l)
            .ifEmpty { if (think) kb.tutor.questions(l) else Gaps.make(l).map { it.copy(section = l.heads[0]) } }

    /** The written questions that belong to [l]. When one heading runs over two lessons, each question goes where its answer is. */
    fun written(all: List<Ask>, c: Course, l: Lesson): List<Ask> = all.filter { a ->
        if (a.section.isBlank()) return@filter l == c.lessons.first()
        val at = c.lessons.filter { a.section in it.heads }
        l in at && (at.size == 1 || at.maxByOrNull { Words.share(a.back, it.text) ?: 0.0 } == l)
    }

    /** Lessons read since [ts]. */
    /** Sunday: "Short lessons this week: 6, up from 2." Null when none either week. */
    fun weekLine(thisWeek: Int, lastWeek: Int): String? = when {
        thisWeek == 0 && lastWeek == 0 -> null
        thisWeek == 0 -> "No short lessons this week (you read $lastWeek the week before)."
        lastWeek == 0 || thisWeek == lastWeek -> "Short lessons this week: $thisWeek."
        else -> "Short lessons this week: $thisWeek, ${if (thisWeek > lastWeek) "up" else "down"} from $lastWeek."
    }

    fun readSince(kb: KnowledgeBrain, ts: Long): Int = kb.db.readableDatabase.rawQuery("SELECT COUNT(*) FROM lessons WHERE read >= ?", arrayOf(ts.toString()))
        .use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }

    // ------------------------------------------------------------------ where things are

    /** The guide's own words behind a card: the guide, the lesson and the sentence. Null when it wasn't made from one. */
    fun behind(kb: KnowledgeBrain, card: Tutor.Card): Triple<String, Lesson, String>? {
        val s = Source.of(card.source) ?: return null
        val c = course(kb, s.guide) ?: return null
        val at = c.lessons.filter { s.head in it.heads || s.head == it.title }.ifEmpty { if (s.head.isBlank()) c.lessons.take(1) else return null }
        val l = at.maxByOrNull { Words.share(card.back, it.text) ?: 0.0 } ?: return null
        val text = if (s.head.isBlank()) c.intro.ifBlank { l.text } else l.text
        return Triple(s.guide, l, Finder.passage(card.front, card.back, text))
    }

    data class Found(val course: Course, val lesson: Lesson?)

    /** The guide that teaches [topic], from the library or the starter guides, and the lesson about it if it's narrower. */
    fun find(kb: KnowledgeBrain, topic: String): Found? {
        if (Words.roots(topic).isEmpty()) return null
        val names = LinkedHashSet<String>()
        for (d in kb.recentDocs(200)) if (Words.roots(d).any { a -> Words.roots(topic).any { Words.alike(a, it) } }) names.add(d)
        kb.search(topic, 10).forEach { names.add(it.title) }
        val starters = Packs.packs(kb.ctx)
        val best = (names.take(8) + starters).distinct().mapNotNull { course(kb, it) }.map { it to Finder.fit(topic, it) }
            .filter { it.second >= 1.0 }.maxByOrNull { it.second }?.first ?: return null
        return Found(best, Finder.lesson(topic, best))
    }

    /** "Teach me about rocks" in chat: starts the guide and says which lesson is ready. The reading itself is in Learn, word for word. */
    fun fromChat(kb: KnowledgeBrain, topic: String): String? {
        val f = find(kb, topic) ?: return null
        val c = follow(kb, f.course.guide) ?: return null
        val done = read(kb, c.guide)
        val l = f.lesson?.takeIf { it.title !in done } ?: next(kb, c)
            ?: return "You've read all ${c.lessons.size} lessons of \"${c.guide}\" from your library. Say \"quiz me\" to see what stuck."
        if (l.title != next(kb, c)?.title) kb.db.writableDatabase.update("guides", ContentValues().apply { put("next", l.title); put("minutes", l.minutes) }, "title = ?", arrayOf(c.guide))
        return "\"${c.guide}\" in your library covers this in ${c.lessons.size} short lessons" + (if (done.isEmpty()) "" else ", ${done.size} read so far") +
            ". The lesson \"${l.title}\" (about ${l.minutes} min) is ready at the top of Learn, and its questions come after it."
    }

    /** For Core's screens: the lesson that's up next. */
    fun nextJson(kb: KnowledgeBrain): JSONObject? = current(kb)?.let { JSONObject().put("title", it.next).put("guide", it.guide).put("minutes", it.minutes) }
}
