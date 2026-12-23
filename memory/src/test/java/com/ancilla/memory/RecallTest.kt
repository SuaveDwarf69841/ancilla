package com.ancilla.memory

import com.ancilla.seed.Text
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

/** Fixed checks for how Memory reads questions and finds words. They run on every build. */
class RecallTest {
    // A Wednesday.
    private val now = LocalDateTime.of(2026, 12, 23, 9, 0)

    private fun span(q: String) = Recall.read(q, now).span?.let { it.from.toLocalDate().toString() to it.to.toLocalDate().toString() }

    // ---- reading the question

    @Test fun smallTalkIsNotASearch() {
        for (s in listOf("Thanks!", "Hey Leaf", "Good morning Leaf!", "ok cool, thanks", "How's it going?", "How are you?", "Yes please", "that's great"))
            assertTrue(s, Recall.read(s, now, before = "I cut the jasper").empty)
    }

    @Test fun fillerIsLeftOut() {
        assertEquals(listOf("sister"), Recall.read("What do you remember about my sister, Leaf?", now).terms)
        assertEquals(listOf("reminder"), Recall.read("reminder", now).terms)
    }

    @Test fun tellingIsNotAsking() {
        val a = Recall.read("I went detecting yesterday", now)
        assertFalse(a.question)
        assertNull(a.span)
        assertTrue(Recall.read("What did I find at the creek", now).question)
    }

    @Test fun followUpsUseTheLastThingSaid() {
        assertEquals(listOf("felt", "wheel"), Recall.read("And when was that?", now, before = "What did I say about the felt wheel?").terms)
        assertEquals(listOf("sapphire"), Recall.read("What about sapphire?", now, before = "Tell me about jasper").terms)
    }

    // ---- dates

    @Test fun daysPeopleAskAbout() {
        assertEquals("2026-12-22" to "2026-12-23", span("What did I do yesterday?"))
        assertEquals("2026-12-23" to "2026-12-24", span("What have I logged today?"))
        assertEquals("2026-12-14" to "2026-12-21", span("what happened last week"))
        assertEquals("2026-12-21" to "2026-12-24", span("How did I sleep this week?"))
        assertEquals("2026-12-22" to "2026-12-23", span("What did I do on Tuesday?"))
        assertEquals("2026-12-16" to "2026-12-17", span("What did I do on Wednesday?"))
        assertEquals("2026-12-19" to "2026-12-21", span("What was I doing on the weekend?"))
        assertEquals("2026-11-01" to "2026-12-01", span("What did I find in November?"))
        assertEquals("2025-12-01" to "2026-01-01", span("What did I do last December?"))
        assertEquals("2026-12-12" to "2026-12-13", span("What did I write on the 12th of December?"))
        assertEquals("2025-12-25" to "2025-12-26", span("What did I do on December 25?"))
        assertEquals("2026-12-20" to "2026-12-21", span("What did I do three days ago?"))
        assertEquals("2026-12-09" to "2026-12-24", span("How have I been feeling lately? What was wrong?"))
        assertEquals("2026-12-22" to "2026-12-23", span("yesterday"))
    }

    @Test fun datesThatDontLookBackStayWords() {
        assertNull(span("Remind me to call the bank on Monday"))
        assertNull(span("What should I train today?"))
        assertNull(span("What did I do on 45 March?"))
        assertTrue("monday" in Recall.read("Remind me to call the bank on Monday", now).terms)
    }

    @Test fun whenDidILast() {
        val a = Recall.read("When did I last go detecting?", now)
        assertTrue(a.newest)
        assertEquals(listOf("detecting"), a.terms)
        assertNull(a.span)
    }

    // ---- words

    @Test fun formsOfAWordMeet() {
        for (group in listOf("run runs running ran runner", "gem gems", "swim swam swimming", "study studies studied studying", "stone stones",
            "carve carving carved", "make made making", "sleep slept sleeping", "polish polishes polished polishing", "detector detecting detect",
            "knife knives", "buy bought buying", "allergy allergies", "plan planned planning", "cut cutting cuts", "travel travelling traveled"))
            assertEquals(group, 1, group.split(' ').map(Recall::root).distinct().size)
        for ((a, b) in listOf("ring" to "rung", "earring" to "ear", "speed" to "spend", "silver" to "slip", "number" to "nut", "bus" to "buy", "string" to "strip"))
            assertTrue("$a $b", Recall.root(a) != Recall.root(b))
    }

    private fun finds(term: String, vararg stored: String) = Recall.match(term, Recall.group(stored.toList())).keys

    @Test fun otherWordsForTheSameThing() {
        assertEquals(setOf("mother"), finds("mum", "mother", "monday"))
        assertEquals(setOf("training"), finds("workout", "training", "trailer"))
        assertEquals(setOf("silversmithing"), finds("silver", "silversmithing", "sliver"))
    }

    @Test fun slipsAreForgivenOnlyWhenNothingElseFits() {
        assertEquals(setOf("calisthenics"), finds("calisthetics", "calisthenics", "cabinets"))
        assertEquals(setOf("jasper"), finds("jaspre", "jasper", "japan"))
        assertEquals(setOf("stone"), finds("stone", "stone", "store"))
        assertEquals(emptySet<String>(), finds("gym", "gum"))
    }

    // ---- which memory comes first

    private data class Mem(val id: Long, val text: String, val kind: String = "note")

    private fun ask(q: String, vararg mems: Mem): List<Long> {
        val rows = mems.flatMap { m -> Text.terms(m.text).distinct().map { Recall.Row(it, m.id, 0, m.kind, m.text) } }
        val stored = Recall.group(rows.map { it.word }.distinct())
        val terms = Recall.read(q, now).terms
        return Recall.score(terms, terms.map { Recall.match(it, stored) }, rows, mems.size.toLong()).entries.sortedByDescending { it.value }.map { it.key }
    }

    @Test fun rareWordsCountForMore() {
        val out = ask("What did I note about polishing prase?", Mem(1, "Polishing jasper on felt"), Mem(2, "Polishing wheel ordered"),
            Mem(3, "Polishing compound is low"), Mem(4, "Prase came up well with tin oxide"))
        assertEquals(4L, out.first())
    }

    @Test fun anEarlierQuestionRanksBelowWhatWasTold() {
        val out = ask("What size is my wedding ring?", Mem(1, "They said: What size is my wedding ring?\nLeaf: I don't know yet.", "chat"), Mem(2, "Wedding ring is size V"))
        assertEquals(listOf(2L, 1L), out)
        assertFalse(Recall.onlyAsked("chat", "They said: I'm allergic to penicillin\nLeaf: Noted. Anything else?"))
    }

    @Test fun nothingComesUpForSomethingNeverMentioned() {
        assertTrue(ask("What did I say about sourdough?", Mem(1, "Jasper blank has a crack"), Mem(2, "Slept badly after coffee")).isEmpty())
    }

    @Test fun curlyApostrophesDontMakeWords() {
        assertEquals(emptyList<String>(), Text.terms("don’t didn’t what’s"))
    }
}
