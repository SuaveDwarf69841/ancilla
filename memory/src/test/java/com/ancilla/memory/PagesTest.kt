package com.ancilla.memory

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class PagesTest {
    @Test fun theQuestionStandsApartFromTheWords() {
        assertEquals(Pages.Page("What went well today?", "The dop held.\nTwice."), Pages.read(Pages.write("What went well today?", "The dop held.\nTwice. ")))
        assertEquals(Pages.Page("", "Just thinking."), Pages.read(Pages.write("", "Just thinking.")))
        assertEquals("one line, with no question", Pages.Page("", "Slept in."), Pages.read("Slept in."))
        assertEquals("their own first line is theirs", Pages.Page("", "Long day.\nGood one."), Pages.read("Long day.\nGood one."))
    }

    @Test fun aShortMonthHasNoSameDay() {
        assertEquals(listOf(LocalDate.of(2025, 12, 23), LocalDate.of(2026, 11, 23)), Pages.before(LocalDate.of(2026, 12, 23)).map { it.second })
        assertEquals(listOf(LocalDate.of(2026, 3, 31)), Pages.before(LocalDate.of(2027, 3, 31)).map { it.second })
    }
}
