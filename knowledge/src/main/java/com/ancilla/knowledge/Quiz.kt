package com.ancilla.knowledge

/**
 * Review cards in conversation: "quiz me on rocks" asks a due card, Leaf judges the answer
 * and grades it, then asks the next one. The same spaced-repetition schedule as the Learn screen.
 */
object Quiz {
    fun pending(kb: KnowledgeBrain): Tutor.Card? {
        val id = kb.store.getLong("quiz:card", -1)
        if (id < 0) return null
        // A question left unanswered for more than two hours is dropped.
        if (System.currentTimeMillis() - kb.store.getLong("quiz:at") > 2 * 3_600_000L) { kb.store.put("quiz:card", "-1"); return null }
        return kb.tutor.all(5000).firstOrNull { it.id == id }
    }

    private fun next(kb: KnowledgeBrain, topic: String): Tutor.Card? {
        val t = topic.trim().lowercase()
        fun fits(c: Tutor.Card) = t.isBlank() || c.topic.lowercase().contains(t) || c.front.lowercase().contains(t)
        val skip = kb.store.getLong("quiz:card", -1)
        return kb.tutor.due(200).firstOrNull { fits(it) && it.id != skip }
            ?: kb.tutor.all(5000).filter { fits(it) && it.id != skip }.minByOrNull { it.due }
    }

    fun start(kb: KnowledgeBrain, topic: String): String {
        val c = next(kb, topic) ?: return if (topic.isBlank()) "There are no cards yet. Add a starter deck in Learn." else "No cards on '$topic' yet."
        kb.store.put("quiz:card", c.id.toString()); kb.store.putNum("quiz:at", System.currentTimeMillis())
        kb.store.put("quiz:topic", topic)
        return "Question: ${c.front}"
    }

    /** result: right, close or wrong. */
    fun grade(kb: KnowledgeBrain, result: String): String {
        val c = pending(kb) ?: return "No question is waiting. Say \"quiz me\" to start."
        val g = when (result.lowercase().trim()) { "right", "correct", "good" -> 3; "easy" -> 4; "close", "hard", "partly" -> 2; else -> 1 }
        val days = kb.tutor.grade(c, g)
        kb.store.put("quiz:card", "-1")
        val when_ = if (g == 1) "It comes back in a few minutes." else "Next time in $days day${if (days == 1L) "" else "s"}."
        val more = next(kb, kb.store.get("quiz:topic") ?: "")
        return if (g == 1) "The answer: ${c.back}. $when_" + (more?.let { " Next: ${start(kb, kb.store.get("quiz:topic") ?: "")}" } ?: "")
        else "$when_" + (more?.let { " Next: ${start(kb, kb.store.get("quiz:topic") ?: "")}" } ?: " That's all due for now.")
    }
}
