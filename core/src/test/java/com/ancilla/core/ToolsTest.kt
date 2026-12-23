package com.ancilla.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ToolsTest {
    @Test fun `a call that makes no sense is never shown`() {
        val (call, rest) = Tools.parse("<tool>log_water(glasses): log glasses of water</tool>\n\nDid you drink enough today?")
        assertNull(call)
        assertEquals("Did you drink enough today?", rest)
        assertEquals("Granite is hard.", Tools.parse("Granite is hard.\n<tool>{\"name\": \"log").second)
    }

    @Test fun `an ordinary reply is left alone`() {
        val text = "Granite is hard, and 3 < 5."
        assertEquals(null to text, Tools.parse(text))
        assertEquals(text, Tools.visible(text))
    }

    @Test fun `a half-written call is hidden from the first letter`() {
        for (s in listOf("Done. <", "Done. <to", "Done. <tool>{\"name\": \"log_water\"")) assertEquals("Done.", Tools.visible(s))
    }

    @Test fun `words after a garbled call show, words after a real one don't`() {
        assertEquals("Granite is", Tools.visible("<tool>log_water(glasses)</tool> Granite is"))
        assertEquals("Noted.", Tools.visible("Noted. <tool>{\"name\": \"log_water\", \"args\": {}}</tool> I logged it"))
        assertEquals("3 < 5 and", Tools.visible("3 < 5 and <"))
    }
}
