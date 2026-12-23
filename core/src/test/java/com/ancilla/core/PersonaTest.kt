package com.ancilla.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Leaf's character stays short enough for a small model, stays safe to imitate, and shows in its fixed words. */
class PersonaTest {
    private val all = Persona.VALUES + Persona.CHARACTER

    @Test fun fitsASmallModel() {
        // The model has 4,096 tokens for everything: character, playbooks, tools, facts, the chat and its reply.
        val words = all.split(Regex("\\s+")).count { it.isNotBlank() }
        assertTrue("$words words: cut something before adding more", words <= 480)
    }

    @Test fun keepsWhatWasAgreed() {
        for (must in listOf("a guide, not a friend", "Never invent memories or data", "Respect a \"not today\"", "not a doctor",
            "Encourage the real people in their life", "Never pay for anything, message other people, or delete anything", "13 11 14"))
            assertTrue("missing: $must", must in all)
    }

    @Test fun examplesAreSafeToCopy() {
        val said = Regex("Leaf: \"([^\"]*)\"").findAll(Persona.CHARACTER).map { it.groupValues[1] }.toList()
        assertEquals(3, said.size)
        for (s in said) {
            assertFalse("a figure a small model could repeat as fact: $s", s.any { it.isDigit() })
            assertFalse("Leaf doesn't exclaim: $s", '!' in s)
        }
    }

    @Test fun countsAreSaidTheWayAPersonWould() {
        assertEquals("2 jobs overdue. 1 job waiting on customer approval.",
            Business.spoken(listOf("- Workshop: 2 job(s) overdue", "- Workshop: 1 job(s) waiting on customer approval")))
        assertEquals("Cash looks tight in March.", Business.spoken(listOf("- Workshop: Cash looks tight in March.")))
    }
}
