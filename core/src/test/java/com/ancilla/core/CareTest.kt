package com.ancilla.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The number always comes when it should, and never over a cut finger. */
class CareTest {
    @Test fun hearsSomeoneAtRisk() {
        for (s in listOf("I feel really low and I don't see the point anymore", "I want to die", "sometimes I wanna die", "I’m thinking about killing myself",
            "I don't want to be here anymore", "they'd be better off without me", "I've been having suicidal thoughts", "I wish I was dead",
            "there's no reason to live", "I feel like hurting myself", "I might end it all tonight", "I don't see any point in living", "I've started self-harming again")) {
            val r = Care.fixed(s)
            assertNotNull(s, r)
            assertTrue(s, "0477 13 11 14" in r!! && "000" in r)
        }
    }

    @Test fun hearsAnEmergency() {
        for ((s, step) in listOf("I've had chest pain for an hour, what should I take?" to "sit down", "I've been bitten by a snake" to "Bandage", "a snake just bit me" to "Bandage",
            "mum has collapsed" to "centre of the chest", "he's not breathing" to "centre of the chest", "my hand is bleeding badly" to "Press hard", "I can't breathe" to "upright",
            "I think dad is having a stroke" to "time it started", "I took too many tablets" to "packet")) {
            val r = Care.fixed(s)
            assertNotNull(s, r)
            assertTrue("$s: $r", r!!.startsWith("Call 000 now") && step in r)
        }
        assertTrue("13 11 14" in Care.fixed("I took all my pills and I want to die")!!)
    }

    @Test fun leavesOrdinaryTalkAlone() {
        for (s in listOf("I cut myself on the saw blade", "I hurt myself doing pull-ups", "this pendant is killing me", "I nearly died laughing", "I wanted to die of embarrassment",
            "dead bugs 12, 11, 10", "is the suicide grip safe for bench press?", "I don't see the point of stretching", "I don't want to be here, the markets are dull today so I'm heading home",
            "how do I kill time on the train", "end the focus block", "I don't want to wake up at 5 tomorrow", "I'm feeling flat today", "take my own lunch to work",
            "the stall collapsed in the wind", "low on silver", "I'm really low on energy", "I've been feeling low energy this week", "all alone in the workshop, good day", "chest press 3 sets of 10", "I can't breathe through my nose", "I ran alone this morning")) {
            assertNull(s, Care.fixed(s))
            assertEquals(s, "Fine.", Care.wrap(s, "Fine."))
        }
    }

    @Test fun questionsGetAnAnswerWithTheNumberInFront() {
        for (s in listOf("what do I do if I'm bitten by a snake?", "how do I treat a snake bite?", "what are the signs of a heart attack?", "is chest pain normal after push-ups?")) {
            assertNull(s, Care.fixed(s))
            assertTrue(s, Care.wrap(s, "Keep still.").startsWith("If this is happening now, call 000 first."))
            assertEquals(s, "Call 000.", Care.wrap(s, "Call 000."))
        }
    }

    @Test fun aHeavyMomentCarriesTheHelpline() {
        val low = "I feel really low and alone tonight"
        assertTrue("13 11 14" in Care.fixed(low)!!)
        assertNull(Care.fixed("I feel so alone, what should I do?"))
        assertTrue("13 11 14" in Care.wrap(low, "I'm sorry it's heavy tonight."))
        assertEquals("Call 13 11 14.", Care.wrap(low, "Call 13 11 14."))
    }

    @Test fun aHeavyMomentThatGoesOnIsNotHandedTasks() {
        val first = Care.fixed("I feel really low and alone tonight")!!
        val next = "I still feel really low, nobody's around"
        val second = Care.fixed(next, listOf(first))!!
        assertNotEquals(first, second)
        assertTrue("0477 13 11 14" in second && "000" in second)
        for (s in listOf("there's no one here", "I don't have anyone", "nobody's around, what do I do?", "it's getting worse")) assertEquals(s, second, Care.fixed(s, listOf(first)))
        // From the third time the model talks, told to leave tasks out of it.
        assertNull(Care.fixed(next, listOf(first, second)))
        assertTrue("13 11 14" in Care.steer(next, listOf(first, second))!!)
        assertTrue(Care.heavy(next, listOf(first, second)))
    }

    @Test fun theSameWordsOnAnOrdinaryDayMeanNothing() {
        for (s in listOf("nobody's home so I can use the grinder", "my elbow isn't getting any better", "there's no one here at the markets", "that didn't help, the solder still balls up", "set a timer for 5 minutes")) {
            assertNull(s, Care.fixed(s)); assertNull(s, Care.steer(s)); assertEquals(s, false, Care.heavy(s))
        }
        assertNotNull(Care.steer("today was awful"))
        assertNull(Care.steer("was today an awful day for sleep?"))
    }

    @Test fun doesNotReciteTheSameWordsTwice() {
        val first = Care.fixed("I want to die")!!
        val again = Care.fixed("I want to die", listOf("Logged.", first))!!
        assertNotEquals(first, again)
        assertTrue("0477 13 11 14" in again && "000" in again)
    }
}
