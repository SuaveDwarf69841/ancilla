package com.ancilla.body

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OpenSessionTest {
    @Test fun allDone() = assertNull(Program.openLine(emptyList(), 4))
    @Test fun noneDone() = assertEquals("Today's session is still open. Even one set of each keeps the habit going.", Program.openLine(listOf("push", "pull", "legs", "core"), 4))
    @Test fun one() = assertEquals("Still to do from today's session: core.", Program.openLine(listOf("core"), 4))
    @Test fun two() = assertEquals("Still to do from today's session: pull and core.", Program.openLine(listOf("pull", "core"), 4))
    @Test fun three() = assertEquals("Still to do from today's session: push, pull and core.", Program.openLine(listOf("push", "pull", "core"), 4))
}
