package com.ancilla.knowledge

import org.json.JSONArray
import org.json.JSONObject

/**
 * Review cards in conversation: "quiz me on rocks" asks a due card, Leaf judges the answer
 * and grades it, then asks the next one. The same spaced-repetition schedule as the Learn screen.
 * A round is at most ten questions. What was missed is asked once more before the round ends.
 */
object Quiz {
    /** One round. [asked] is every card so far, [again] the missed ones still to come back, [right] how many were known first time. */
    data class Round(val topic: String, val asked: List<Long> = emptyList(), val again: List<Long> = emptyList(), val right: Int = 0) {
        /** What the answer to [id] does to the round. A second miss is left for another day. */
        fun after(id: Long, known: Boolean): Round = when {
            id in again -> copy(again = again - id)
            known -> copy(asked = asked + id, right = right + 1)
            else -> copy(asked = asked + id, again = again + id)
        }
    }

    private fun round(kb: KnowledgeBrain): Round = try {
        val o = JSONObject(kb.store.get("quiz:round") ?: "{}")
        fun ids(k: String) = o.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.getLong(it) } }.orEmpty()
        Round(o.optString("topic"), ids("asked"), ids("again"), o.optInt("right"))
    } catch (e: Exception) { Round("") }

    private fun save(kb: KnowledgeBrain, r: Round) = kb.store.put("quiz:round",
        JSONObject().put("topic", r.topic).put("asked", JSONArray(r.asked)).put("again", JSONArray(r.again)).put("right", r.right).toString())

    fun pending(kb: KnowledgeBrain): Tutor.Card? {
        val id = kb.store.getLong("quiz:card", -1)
        if (id < 0) return null
        // A question left unanswered for more than two hours is dropped.
        if (System.currentTimeMillis() - kb.store.getLong("quiz:at") > 2 * 3_600_000L) { kb.store.put("quiz:card", "-1"); return null }
        return kb.tutor.get(id)
    }

    /** Whether a card is about what they said: "rocks", "first aid", "silver". */
    fun about(topic: String, c: Tutor.Card): Boolean {
        val t = Words.roots(topic).distinct()
        if (t.isEmpty()) return true
        val has = Words.roots(c.topic + " " + c.source + " " + c.front)
        return t.all { w -> has.any { Words.alike(it, w) } }
    }

    /** What's due, missed ones first. With nothing due, the ones most in need: missed lately, then the next to come up. */
    private fun next(kb: KnowledgeBrain, r: Round, first: Boolean): Tutor.Card? {
        if (r.asked.size < Tutor.SITTING) {
            fun fits(c: Tutor.Card) = c.id !in r.asked && about(r.topic, c)
            kb.tutor.sitting(500).firstOrNull(::fits)?.let { return it }
            if (first || r.asked.size < 3) Learned.tricky(kb.tutor.facts()).map { it.card }.firstOrNull(::fits)?.let { return it }
            if (first) kb.tutor.all(5000).filter(::fits).minByOrNull { it.due }?.let { return it }
        }
        return r.again.firstOrNull()?.let { kb.tutor.get(it) }
    }

    private fun ask(kb: KnowledgeBrain, c: Tutor.Card): String {
        kb.store.put("quiz:card", c.id.toString()); kb.store.putNum("quiz:at", System.currentTimeMillis())
        return "Question: ${c.front}"
    }

    fun start(kb: KnowledgeBrain, topic: String): String {
        val r = Round(topic.trim())
        val c = next(kb, r, first = true)
        if (c == null) {
            if (topic.isBlank()) return "There are no cards yet. Pick a guide in Learn: each short lesson brings its own questions."
            val f = Courses.find(kb, topic) ?: return "No cards on '$topic' yet."
            return "No cards on '$topic' yet, but the guide \"${f.course.guide}\" covers it. Its short lessons are in Learn, and each one brings its questions."
        }
        save(kb, r)
        return ask(kb, c)
    }

    /** result: right, close or wrong. */
    fun grade(kb: KnowledgeBrain, result: String): String {
        val c = pending(kb) ?: return "No question is waiting. Say \"quiz me\" to start."
        val g = when (result.lowercase().trim()) { "right", "correct", "good" -> 3; "easy" -> 4; "close", "hard", "partly" -> 2; else -> 1 }
        val days = kb.tutor.grade(c, g)
        val before = round(kb)
        val r = before.after(c.id, g > 1)
        save(kb, r)
        kb.store.put("quiz:card", "-1")
        val said = if (g > 1) "Next time in $days day${if (days == 1L) "" else "s"}." else {
            val from = Courses.behind(kb, c)?.let { (guide, _, words) -> " Their guide \"$guide\" says: \"$words\"" }.orEmpty()
            "The answer: ${c.back}.".replace("..", ".") + from + if (c.id in r.again) " It comes back before the end." else " It comes back soon."
        }
        val more = next(kb, r, first = false) ?: return "$said That's the round: ${r.right} of ${r.asked.size} right first time."
        return "$said Next: ${ask(kb, more)}"
    }
}
