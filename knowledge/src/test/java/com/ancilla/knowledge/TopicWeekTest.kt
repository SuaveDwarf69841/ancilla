package com.ancilla.knowledge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TopicWeekTest {
    @Test fun tooFew() = assertNull(Tutor.topicLine(mapOf("rocks" to (4 to 4))))
    @Test fun oneTopic() = assertEquals("Most practised: rocks (25 reviews, 88% remembered).", Tutor.topicLine(mapOf("rocks" to (25 to 22))))
    @Test fun hardest() = assertEquals("Most practised: rocks (25 reviews, 88% remembered). Hardest: first aid, 60% remembered.",
        Tutor.topicLine(mapOf("rocks" to (25 to 22), "first aid" to (10 to 6), "knots" to (3 to 0))))
    @Test fun closeIsNotHardest() = assertEquals("Most practised: rocks (25 reviews, 88% remembered).",
        Tutor.topicLine(mapOf("rocks" to (25 to 22), "first aid" to (10 to 8))))
}
