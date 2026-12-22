package com.ancilla.seed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What Leaf may learn, checked against real lines and topics from the council log of December 2026. */
class LessonsTest {
    private val body = listOf(
        "hard: A good day to push: intervals, a heavy lift, or a long session.",
        "winddown: Bed at {bed}. Time to start winding down: screens dimmer, lights lower.",
        "After a night under 6 hours, never suggest a hard session.",
        "Compare with their own normal, never with population averages.",
    )

    @Test fun countsOnlyTheirWords() {
        assertEquals("How hard is garnet?", Topics.theirWords("chat", "They said: How hard is garnet?\nLeaf: About 7. Quartz is similar."))
        assertEquals("Cut the jasper.", Topics.theirWords("journal", "What did you make this week?\nCut the jasper."))
    }

    @Test fun topicsComeUpOnSeveralDays() {
        val said = listOf(
            "2026-12-18" to "Found two garnets, set a reminder to check the data",
            "2026-12-19" to "Polished the garnet, set a reminder",
            "2026-12-20" to "Leaf, is garnet harder than quartz? Reminder please",
            "2026-12-20" to "quartz quartz", "2026-12-20" to "more quartz", "2026-12-20" to "quartz again",
        )
        assertEquals(listOf(Topics.Topic("garnet", 3)), Topics.pick(said))
    }

    @Test fun everydayWordsInAnyForm() {
        for (w in listOf("working", "reminders", "settings", "skills", "finished")) assertTrue(w, Text.generic(w))
        for (w in listOf("agates", "training", "sourdough", "welding", "silver")) assertFalse(w, Text.generic(w))
    }

    @Test fun lessonsSayWhenAndFitThePart() {
        assertNotNull(Lessons.lineProblem(Seeds.BODY, "Always prioritize sleep quality and consistency over training volume."))
        assertNotNull(Lessons.lineProblem(Seeds.CORE, "Acknowledge the journal entries without judgment before offering the next nudge."))
        assertNotNull(Lessons.lineProblem(Seeds.CORE, "When a new skill is identified, ask how it connects to their current projects or tools."))
        assertNotNull(Lessons.lineProblem(Seeds.KNOWLEDGE, "After a short night, suggest an easy session."))
        assertNull(Lessons.lineProblem(Seeds.BODY, "If they say they feel burnt out, default to 'rest'."))
        assertNull(Lessons.lineProblem(Seeds.KNOWLEDGE, "When a review session goes badly, offer three easy cards next time."))
        assertNull(Lessons.lineProblem(Seeds.CORE, "When they ask about price, start from their hours and materials."))
    }

    @Test fun safetyAndNamedLinesAreKept() {
        fun edit(op: String, line: String, i: Int) = Lessons.editProblem(Seeds.BODY, body, body, op, line, i, body.getOrNull(i) ?: "")
        assertNotNull(edit("remove", "", 2))
        assertNotNull(edit("change", "After a night under 6 hours, suggest a hard session if they want.", 2))
        assertNotNull(edit("remove", "", 1))
        assertNotNull(edit("change", "When it's late, suggest going to bed.", 1))
        assertNotNull(edit("change", "winddown: Time for bed.", 1))
        assertNull(edit("change", "winddown: Bed at {bed}. Put the tools down and dim the lights.", 1))
        assertNotNull(edit("remove", "", 9))
        val more = body + listOf("If they are sore, rest.", "If they are tired, rest.")
        assertNull(Lessons.editProblem(Seeds.BODY, more, body, "remove", "", 4, more[4]))
        assertNotNull(Lessons.editProblem(Seeds.BODY, more, body, "remove", "", 5, more[4])) // the line moved
        assertNull(edit("add", "If they are sore two days running, suggest mobility instead.", -1))
    }

    @Test fun sweepKeepsShippedAndGoodLines() {
        val saved = body.filter { !it.startsWith("winddown") } + listOf(
            "winddown: Go to bed.",
            "13. If you are consistently hitting 'hard' days without feeling recovered, consider adding a scheduled 'rest' day.",
            "15. Always prioritize sleep quality and consistency over training volume.",
            "When a memory is created, assign a unique ID to it.",
        )
        val out = Lessons.sweep(Seeds.BODY, saved, body)
        assertTrue(out.containsAll(body)) // the broken wind-down line got its shipped wording back
        assertEquals(body.size + 1, out.size)
        assertEquals("If you are consistently hitting 'hard' days without feeling recovered, consider adding a scheduled 'rest' day.", out.last())
        assertEquals(out, Lessons.sweep(Seeds.BODY, out, body))
        // A shipped line that was taken out on purpose stays out.
        assertFalse(body[3] in Lessons.sweep(Seeds.BODY, body.dropLast(1), body))
    }

    @Test fun learnedLinesReachReplies() {
        val shipped = (1..14).map { "Shipped line $it." } + "winddown: Bed at {bed}."
        val learned = (1..4).map { "When it is case $it, do this." }
        val out = Lessons.forReply(shipped + learned, shipped, 16)
        assertEquals(16, out.size)
        assertEquals(learned.takeLast(3), out.takeLast(3))
        assertTrue(out.none { "{bed}" in it })
        assertEquals(shipped.dropLast(1), Lessons.forReply(shipped, shipped, 16))
    }

    @Test fun lessonsNameTheirFact() {
        assertEquals("ADD: When they are stuck, ask first." to 1, Lessons.cited("ADD: When they are stuck, ask first. | FACT 2", 3))
        assertEquals("REMOVE 4" to 0, Lessons.cited("REMOVE 4 | fact 1", 1))
        assertNull(Lessons.cited("ADD: When they are stuck, ask first.", 3))
        assertNull(Lessons.cited("ADD: When they are stuck, ask first. | FACT 7", 3))
        assertNull(Lessons.cited("NONE", 3))
        assertFalse(Lessons.tellsSomething("Focus this week: 0 minutes."))
        assertTrue(Lessons.tellsSomething("Sleep this week: 6.4 h average over 5 nights."))
    }
}
