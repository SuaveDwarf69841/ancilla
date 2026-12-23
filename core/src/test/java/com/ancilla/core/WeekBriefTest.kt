package com.ancilla.core

import com.ancilla.core.WeekBrief.Change
import com.ancilla.core.WeekBrief.Outcome
import com.ancilla.core.WeekBrief.Votes
import com.ancilla.core.WeekBrief.Week
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** The shareable week: right outcome for each journal line, and nothing private in it. */
class WeekBriefTest {
    private fun week(changes: List<Change> = emptyList(), started: Int = 0, votes: List<Votes> = emptyList()) = Week(
        LocalDate.of(2026, 12, 17), LocalDate.of(2026, 12, 23), 165, started, 0, changes, votes, null, null, 0)

    @Test fun readsTheGovernorsLines() {
        assertEquals(Change("Memory", "how alike memories must be to link: 0.17", Outcome.HELPED, "score 0.50 → 0.58, from your votes"),
            WeekBrief.result("Kept Memory: linkThreshold → 0.17 — score 0.50 → 0.58, from your feedback"))
        assertEquals(Outcome.KEPT, WeekBrief.result("Kept Body: add playbook line \"x\" — score 0.50 → 0.52")!!.outcome)
        assertEquals("score stayed at 0.50", WeekBrief.result("Rolled back Body: windDownMin → 60.0 — no clear improvement (0.50 → 0.50)")!!.note)
        assertEquals(Change("Memory", "how far one memory leads to others: 0.6", Outcome.UNDONE, "score 0.62 → 0.55"),
            WeekBrief.result("Rolled back Memory: spreadDecay → 0.6 — score fell 0,62 → 0,55")) // a phone that writes decimals with commas
        assertNull(WeekBrief.result("Applied Memory → Memory: linkThreshold → 0.17 — a reason (on trial for 3 days)"))
        assertNull(WeekBrief.result("Alert: Kept Memory: something"))
    }

    @Test fun readsLinesFromTheDecemberLog() {
        assertEquals(Outcome.HELPED, WeekBrief.result("Kept Core: add playbook line \"Acknowledge the journal entries without judgment before offering the next nudge. (16)\" — fitness 0.40 → 1.00")!!.outcome)
        assertEquals(Change("Knowledge", "a new topic to watch", Outcome.KEPT, "score stayed at 0.00"),
            WeekBrief.result("Kept Knowledge: new skill watch:reminder — fitness 0.00 → 0.00"))
    }

    @Test fun nothingPrivateGetsThrough() {
        val private = "divorce"
        val lines = listOf("new skill watch:$private", "new skill guard:$private", "new skill $private:x", "new skill alert:$private:low", "new skill rule:mood~$private:0",
            "add playbook line \"Ask about the $private — gently → 5\"", "change playbook line 3 to \"$private\"", "remove playbook line 2",
            "$private → 5", "linkThreshold → $private", "linkThreshold → 0.2, $private → 1", private, "")
        val changes = lines.flatMap { d -> listOf("Kept", "Rolled back").map { WeekBrief.result("$it Core: $d — score 0.10 → 0.90 $private")!! } }
        val out = WeekBrief.text(week(changes, started = 9))
        assertFalse(out, private in out.lowercase())
        for (d in lines) assertFalse(d, private in WeekBrief.plain(d))
    }

    @Test fun writesAShortReport() {
        val guidance = Change("Core", "a new line of guidance", Outcome.TESTING)
        val w = week(listOf(Change("Body", "minutes of wind-down before bed: 60", Outcome.HELPED, "score 0.71 → 0.80"), guidance, guidance), 3,
            listOf(Votes("Core", 5, 4), Votes("Body", 3, 2))).copy(declined = 5, check = 14 to 16, checkBefore = 12 to 16, problems = 2)
        assertEquals("""
            Leaf's week, 17 Dec to 23 Dec 2026 (version 165)
            Changes: 3 started, 1 kept, 0 undone, 2 still being tested. The council turned down 5.

            Helped, so it stayed:
            • Body: minutes of wind-down before bed: 60 (score 0.71 → 0.80)

            Still being tested:
            • Core: a new line of guidance, 2 times

            Your votes: 6 of 8 helpful (Core 4 of 5, Body 2 of 3).
            Self-check: 14 of 16 passed, 12 of 16 the time before.
            Background problems: 2.
        """.trimIndent(), WeekBrief.text(w))
    }

    @Test fun staysShortAndKnowsAQuietWeek() {
        val many = (1..30).map { Change("Memory", "days a memory stays fresh: $it", Outcome.UNDONE) }
        val out = WeekBrief.text(week(many, 30))
        assertTrue(out, "• and 24 more" in out && out.lines().size < 15)
        assertTrue(week().quiet)
        assertEquals("Leaf's week, 17 Dec to 23 Dec 2026 (version 165)\nLeaf changed nothing about itself this week.\n\nYour votes: none this week.", WeekBrief.text(week()))
    }

    @Test fun countsProblemsOnly() {
        assertEquals(2, WeekBrief.problems(listOf("Tick problem: JobCancellationException: Job was cancelled", "Daily jobs problem: x", "Noticed: a problem: big", "Alert: no")))
    }
}
