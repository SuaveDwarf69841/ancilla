package com.ancilla.knowledge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LessonWeekTest {
    @Test fun none() = assertNull(Courses.weekLine(0, 0))
    @Test fun lapsed() = assertEquals("No short lessons this week (you read 3 the week before).", Courses.weekLine(0, 3))
    @Test fun first() = assertEquals("Short lessons this week: 4.", Courses.weekLine(4, 0))
    @Test fun up() = assertEquals("Short lessons this week: 6, up from 2.", Courses.weekLine(6, 2))
    @Test fun down() = assertEquals("Short lessons this week: 1, down from 5.", Courses.weekLine(1, 5))
}
