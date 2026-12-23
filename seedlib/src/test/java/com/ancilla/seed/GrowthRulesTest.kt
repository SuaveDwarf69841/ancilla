package com.ancilla.seed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Fixed checks for the rules that keep Leaf's self-changes sensible. They run on every build,
 * using real lines from the council log of 20–22 December 2026.
 */
class GrowthRulesTest {
    @Test fun stripsNumbering() {
        assertEquals("When they seem stuck, offer one small next step instead of a plan.",
            Playbook.clean("15. When they seem stuck, offer one small next step instead of a plan."))
        assertEquals("Acknowledge the journal entries without judgment before offering the next nudge.",
            Playbook.clean("Acknowledge the journal entries without judgment before offering the next nudge. (16)"))
    }

    @Test fun rejectsLinesThatArentGuidance() {
        assertTrue(Playbook.unsuitable("When a memory is created, assign it a unique, immutable ID."))
        assertTrue(Playbook.unsuitable("When a memory is updated, keep the new version as the primary and archive the previous version."))
        assertTrue(Playbook.unsuitable("When a memory is recalled, also recall the associated context tag."))
        assertTrue(Playbook.unsuitable("When a journal entry repeats a technical error, suggest reviewing the relevant documentation or asking a senior colleague."))
        assertTrue(Playbook.unsuitable("Review the new skills (watch:set, watch:app, watch:access) using the rule."))
        assertFalse(Playbook.unsuitable("Always prioritize sleep quality and consistency over training volume."))
        assertFalse(Playbook.unsuitable("If you have logged zero sleep, default to 'easy' or 'rest' regardless of the plan."))
    }

    @Test fun spotsRepeats() {
        assertTrue(Playbook.similar(
            "17. When a new skill is identified, ask how it connects to their current projects or tools.",
            "18. When a new skill is identified, ask how it connects to their current projects or tools."))
        assertFalse(Playbook.similar(
            "If you are consistently hitting 'hard' days without feeling recovered, consider adding a scheduled 'rest' day.",
            "If you have logged zero sleep, default to 'easy' or 'rest' regardless of the plan."))
    }

    @Test fun tidyKeepsFirstOfEachAndDropsJunk() {
        val out = Lessons.sweep(Seeds.CORE, listOf(
            "Lead with the answer, then one line of reasoning.",
            "15. When they seem stuck, offer one small next step instead of a plan.",
            "When they seem stuck, offer one small next step instead of a plan.",
            "When a memory is created, assign a unique ID to it.",
        ), listOf("Lead with the answer, then one line of reasoning."))
        assertEquals(listOf("Lead with the answer, then one line of reasoning.",
            "When they seem stuck, offer one small next step instead of a plan."), out)
        assertEquals(null, Playbook.check(out))
    }

    @Test fun watchTopicsMustBeSpecific() {
        for (w in listOf("reminder", "leaf", "data", "set", "app", "access")) assertFalse(w, Text.watchable(w))
        for (w in listOf("garnet", "silversmithing", "calisthenics", "sourdough")) assertTrue(w, Text.watchable(w))
    }

    @Test fun stemsMeetEachOther() {
        assertEquals("runn", Text.stem("running"))
        assertEquals("pullup", Text.stem("pullups"))
        assertEquals("prospect", Text.stem("prospecting"))
        assertEquals("study", Text.stem("studies"))
    }
}
