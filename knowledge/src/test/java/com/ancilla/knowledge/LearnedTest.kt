package com.ancilla.knowledge

import com.ancilla.knowledge.Learned.Answer
import com.ancilla.knowledge.Learned.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LearnedTest {
    private val day = 86_400_000L
    private fun said(vararg a: Pair<Double, Int>) = a.map { (d, g) -> Answer((d * day).toLong() + 1, g) }
    private fun card(id: Long, back: String = "x$id", topic: String = "rocks", front: String = "q$id") = Tutor.Card(id, front, back, topic, 0, 0.0, 0.0, 0, 0, 0)

    @Test fun knownRightAwayIsNotLearned() {
        assertEquals(State.NEW, Learned.state(emptyList()))
        assertEquals(State.GROWING, Learned.state(said(0.0 to 4)))
        assertEquals(State.GROWING, Learned.state(said(0.0 to 3, 1.0 to 3, 4.0 to 3)))
    }

    @Test fun knownAfterAWeekAwayIsLearned() {
        assertEquals(State.LEARNED, Learned.state(said(0.0 to 3, 1.0 to 3, 8.0 to 3)))
        assertEquals("a few hours early still counts", State.LEARNED, Learned.state(said(0.0 to 3, 6.6 to 2)))
        assertEquals("it stays learned after an early look", State.LEARNED, Learned.state(said(0.0 to 3, 8.0 to 3, 9.0 to 3)))
    }

    @Test fun aMissUndoesItUntilALaterDay() {
        assertEquals(State.SHAKY, Learned.state(said(0.0 to 3, 8.0 to 3, 30.0 to 1)))
        assertEquals("right a few minutes later proves little", State.SHAKY, Learned.state(said(0.0 to 3, 30.0 to 1, 30.01 to 3)))
        assertEquals(State.GROWING, Learned.state(said(0.0 to 3, 30.0 to 1, 30.01 to 3, 31.0 to 3)))
        assertEquals(State.LEARNED, Learned.state(said(0.0 to 3, 30.0 to 1, 31.0 to 3, 38.0 to 3)))
        assertEquals("a miss after a long gap isn't learning", State.SHAKY, Learned.state(said(0.0 to 3, 20.0 to 1)))
    }

    @Test fun practiceStartsWithTheMostMissed() {
        val facts = Learned.facts(listOf(card(1), card(2), card(3)), mapOf(1L to said(0.0 to 1), 2L to said(0.0 to 1, 0.1 to 1), 3L to said(0.0 to 3)))
        assertEquals(listOf(2L, 1L), Learned.tricky(facts).map { it.card.id })
        val t = Learned.topics(facts).single()
        assertEquals(0, t.learned); assertEquals(2, t.shaky)
    }

    @Test fun choicesAreOtherAnswersOfTheSameKind() {
        val all = listOf(card(1, "20 minutes"), card(2, "7 to 9 hours"), card(3, "Red-brown"), card(4, "5 years"), card(5, "20 Minutes."), card(6, "10%", "tax"))
        val c = Learned.choices(all[0], all)
        assertEquals(setOf("7 to 9 hours", "5 years"), c.toSet())
        assertTrue("too few to choose from", Learned.choices(all[5], all).isEmpty())
    }

    @Test fun typedAnswers() {
        fun ok(answer: String, vararg said: String) = said.forEach { assertEquals("$answer <- $it", 2, Learned.near(answer, it)) }
        fun no(answer: String, vararg said: String) = said.forEach { assertEquals("$answer <- $it", 0, Learned.near(answer, it)) }
        ok("7", "7", "seven", "it's 7"); no("7", "6", "17", "")
        ok("20 minutes", "20", "twenty minutes".replace("twenty", "20"), "20 min"); no("20 minutes", "10 minutes", "minutes")
        ok("Red-brown", "red brown", "Red-brown"); no("Red-brown", "black")
        ok("About 2.5", "2.5"); no("About 2.5", "3.5")
        ok("Igneous, sedimentary, metamorphic", "sedimentary, igneous and metamorphic")
        assertEquals(1, Learned.near("Igneous, sedimentary, metamorphic", "igneous and sedimentary"))
        assertEquals(1, Learned.near("7 to 9 hours", "7 hours"))
        assertEquals(1, Learned.near("No, that needs a mining title.", "no"))
        no("No, that needs a mining title.", "yes")
        ok("Conchoidal (curved, shell-like)", "conchoidal")
    }

    @Test fun quizRounds() {
        var r = Quiz.Round("rocks")
        r = r.after(1, known = true).after(2, known = false).after(3, known = false)
        assertEquals(listOf(1L, 2L, 3L), r.asked); assertEquals(listOf(2L, 3L), r.again); assertEquals(1, r.right)
        r = r.after(2, known = true).after(3, known = false)
        assertTrue("a second miss waits for another day", r.again.isEmpty())
        assertEquals("only first answers count", 1, r.right)
    }

    @Test fun quizTopics() {
        val c = card(1, "7", "Rocks and gems", "Hardness of quartz?").copy(source = "Rocks and gems (WA)\nIdentifying minerals in the field")
        for (t in listOf("", "rocks", "gem", "minerals", "quartz")) assertTrue(t, Quiz.about(t, c))
        assertFalse(Quiz.about("sleep", c)); assertFalse(Quiz.about("rock climbing", c))
        assertTrue(Quiz.about("silver", card(2, topic = "Silversmithing")))
    }

    @Test fun forgettingIsRemembered() {
        // A card known for months, missed, then known a minute later must not jump back to months.
        val now = 1000 * day
        val old = card(1).copy(stability = 120.0, difficulty = 5.0, reps = 6, last = now - 120 * day, due = now)
        val miss = Marking.plan(old, 1, shown = false, now = now)
        assertTrue(miss.counts); assertEquals(0L, miss.days)
        val after = old.copy(stability = miss.state.stability, difficulty = miss.state.difficulty, reps = 7, last = now, due = miss.due)
        val again = Marking.plan(after, 3, shown = false, now = now + 60_000)
        assertTrue("${again.days}", again.days in 1..14)
        assertTrue("known without a miss it goes further", Marking.plan(old, 3, false, now).days > 120)
    }

    @Test fun anAnswerJustShownProvesNothingYet() {
        val now = 1000 * day
        val new = Marking.plan(card(1), 4, shown = true, now = now)
        assertTrue(new.counts); assertEquals("asked again tomorrow", 1L, new.days)
        val overdue = card(2).copy(stability = 8.0, difficulty = 5.0, reps = 3, last = now - 9 * day, due = now - day)
        val seen = Marking.plan(overdue, 3, shown = true, now = now)
        assertFalse(seen.counts); assertEquals(now + day, seen.due)
        val waiting = overdue.copy(due = now + 5 * day)
        assertEquals("it keeps its day", waiting.due, Marking.plan(waiting, 3, shown = true, now = now).due)
        assertEquals("not again in ten minutes", now + day, Marking.plan(overdue.copy(due = now + 600_000), 3, shown = true, now = now).due)
        assertTrue("a miss always counts", Marking.plan(overdue, 1, shown = true, now = now).counts)
    }
}
