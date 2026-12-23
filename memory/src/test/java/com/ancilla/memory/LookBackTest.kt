package com.ancilla.memory

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class LookBackTest {
    @Test fun order() {
        val l = MemoryBrain.lookBack(LocalDate.of(2026, 12, 23))
        assertEquals(listOf("A year ago today", "Six months ago today", "A month ago today"), l.map { it.first })
        assertEquals(listOf(LocalDate.of(2025, 12, 23), LocalDate.of(2026, 6, 23), LocalDate.of(2026, 11, 23)), l.map { it.second })
    }
}

class LookBackShortMonthTest {
    @org.junit.Test fun noRepeatAtMonthEnd() {
        val labels = MemoryBrain.lookBack(java.time.LocalDate.of(2027, 3, 30)).map { it.first }
        org.junit.Assert.assertEquals(listOf("A year ago today", "Six months ago today"), labels) // Feb has no 30th
    }
}
