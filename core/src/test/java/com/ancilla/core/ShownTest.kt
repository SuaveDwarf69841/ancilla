package com.ancilla.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShownTest {
    @Test fun factsAreWordedForThePerson() {
        val s = Shown.facts(Chat.facts(
            listOf("What's next for their goal \"Fix their gate\": Buy hinges.", "Their lists: nothing on them.", "Sam, someone they keep in touch with: last marked in touch today. Note: ask about their job"),
            "", listOf("(They asked about May. Only use a memory whose date fits.)", "today: Early market means bed by ten"), listOf("Pricing" to "x".repeat(500))))
        assertTrue(s, "- What's next for your goal \"Fix their gate\": Buy hinges." in s)
        assertTrue(s, "- Your lists: nothing on them." in s)
        assertTrue(s, "someone you keep in touch with" in s && "ask about their job" in s)
        assertTrue(s, "**From your memories**\n\n- Today: Early market" in s)
        assertFalse(s, "use only what fits" in s || "Only use a memory" in s || "Records:" in s)
        assertTrue(s, s.lines().all { it.length < 300 })
    }

    @Test fun nothingStaysNothing() = assertEquals("", Shown.facts(""))
}
