package com.ancilla.seed

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLockTest {
    @Test fun `a fresh start is never open`() {
        assertFalse(AppLock.stillOpen(opened = false, showing = false, leftAt = 0, now = 5))
        assertFalse(AppLock.stillOpen(opened = false, showing = true, leftAt = 0, now = 5))
    }

    @Test fun `stays open while it is on the screen, however long`() =
        assertTrue(AppLock.stillOpen(opened = true, showing = true, leftAt = 0, now = 9_000_000))

    @Test fun `a short trip away doesn't lock it, a longer one does`() {
        assertTrue(AppLock.stillOpen(opened = true, showing = false, leftAt = 100_000, now = 100_000 + 59_000))
        assertFalse(AppLock.stillOpen(opened = true, showing = false, leftAt = 100_000, now = 100_000 + 60_000))
    }
}
