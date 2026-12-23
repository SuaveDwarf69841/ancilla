package com.ancilla.memory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TopicsTest {
    private val terms = listOf("jasper crack edge", "banded jasper creek", "polishing jasper oxide", "coffee sleep badly", "coffee lunch sleep", "penicillin").map { it.split(" ") }

    @Test fun namesEachGroupByWhatItShares() {
        val t = Topics.of(terms, listOf(Triple(0, 1, .5f), Triple(1, 2, .5f), Triple(0, 2, .4f), Triple(3, 4, .9f)))
        assertEquals(2, t.size)
        assertEquals("jasper", t[0].name); assertEquals(setOf(0, 1, 2), t[0].members.toSet())
        assertTrue(t[1].name in setOf("coffee", "sleep"))
    }

    @Test fun aMemoryOnItsOwnHasNoTopic() = assertEquals(emptyList<Topics.Topic>(), Topics.of(terms, emptyList()))

    @Test fun aGroupWithNothingInCommonStaysUnnamed() = assertEquals(emptyList<Topics.Topic>(), Topics.of(terms, listOf(Triple(0, 5, 1f))))
}
