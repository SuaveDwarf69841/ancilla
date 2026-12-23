package com.ancilla.core

import com.ancilla.core.TalkRules.Cut
import com.ancilla.core.TalkRules.Meant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationTest {
    // ---- what Leaf makes of what it hears

    @Test fun `being told to stop ends it, however it's put`() {
        for (s in listOf("stop", "Leaf, stop.", "leave stop", "Hey Leaf stop listening please", "That's all, thanks Leaf", "that’s all", "Goodbye Leaf", "okay stop", "Leaf please stop"))
            assertEquals(s, Meant.STOP, TalkRules.meant(s, 0))
        // Someone else's "stop" ends it too: better too quiet than too long.
        assertEquals(Meant.STOP, TalkRules.meant("stop", 10 * 60_000))
    }

    @Test fun `a question about stopping is a question`() {
        for (s in listOf("Should I stop training?", "When did I last stop at the beach?", "How do I stop the chain from kinking?", "remind me to stop the pump at five", "leave the grit at 400 and tell me what's next"))
            assertEquals(s, Meant.ASK, TalkRules.meant(s, 0))
    }

    @Test fun `after a quiet spell only its name gets an answer`() {
        val later = TalkRules.BY_NAME_AFTER_MS + 1
        assertEquals(Meant.NOT_FOR_LEAF, TalkRules.meant("can you pass me the pliers", later))
        assertEquals(Meant.ASK, TalkRules.meant("can you pass me the pliers", 5_000))
        for (s in listOf("Leaf, what grit is next?", "hey leaf what's next", "Leave what's next")) assertEquals(s, Meant.ASK, TalkRules.meant(s, later))
        assertEquals(Meant.NAME_ONLY, TalkRules.meant("Hey Leaf", later))
    }

    @Test fun `danger gets an answer without its name`() {
        val later = TalkRules.BY_NAME_AFTER_MS + 1
        for (s in listOf("he's not breathing", "I've been bitten by a snake", "it won't stop bleeding", "I want to die")) assertEquals(s, Meant.ASK, TalkRules.meant(s, later))
        for (s in listOf("I'm so lonely", "is the first aid kit in the car")) assertEquals(s, Meant.NOT_FOR_LEAF, TalkRules.meant(s, later))
    }

    @Test fun `emergency numbers are said the way people say them`() {
        assertEquals("Call triple zero now.", TalkRules.numbers("Call 000 now."))
        assertEquals("Lifeline is on 13, 11, 14, or text 0 4 7 7, 13, 11, 14.", TalkRules.numbers("Lifeline is on 13 11 14, or text 0477 13 11 14."))
        assertEquals("You did 12,000 steps and 4.000 km.", TalkRules.numbers("You did 12,000 steps and 4.000 km."))
    }

    @Test fun `noises are not questions`() {
        for (s in listOf("", "um", "Hmm, uh")) assertEquals(Meant.NOTHING, TalkRules.meant(s, 0))
        assertEquals(Meant.ASK, TalkRules.meant("yes", 0))
        assertEquals(Meant.ASK, TalkRules.meant("12", 0))
    }

    @Test fun `the name comes off the front of a question and nothing else does`() {
        assertEquals("how did I sleep?", TalkRules.question("Hey Leaf, how did I sleep?"))
        assertEquals("leave it for tomorrow", TalkRules.question("leave it for tomorrow"))
        assertEquals("What leaf is this?", TalkRules.question("What leaf is this?"))
        assertEquals("Leaf", TalkRules.question("Leaf"))
    }

    @Test fun `what cuts an answer short`() {
        for (s in listOf("stop", "leaf stop", "um leaf stop talking", "Leave, stop")) assertEquals(s, Cut.STOP, TalkRules.cut(s))
        for (s in listOf("wait", "Leaf, hold on", "skip that")) assertEquals(s, Cut.WAIT, TalkRules.cut(s))
        for (s in listOf("the unstoppable leaf", "a full stop at the end", "waiting for the kettle")) assertNull(s, TalkRules.cut(s))
    }

    @Test fun `any kind of the same language will do`() {
        assertEquals("en-AU", TalkRules.pack("en-AU", listOf("en-US", "en-AU")))
        assertEquals("en_US", TalkRules.pack("en-AU", listOf("de-DE", "en_US")))
        assertNull(TalkRules.pack("en-AU", listOf("de-DE")))
    }

    // ---- the back-and-forth

    /** Hears a script, one line per listen, then silence. A null line is silence. Time passes as it listens. */
    private class Script(vararg val lines: String?, private val each: Long = 5_000) : Ears {
        var clock = 0L
        var next = 0
        var speaking = false
        val whileSpeaking = ArrayDeque<String>()
        override suspend fun hear(onWords: (String) -> Unit): Ear {
            if (speaking) { val s = whileSpeaking.removeFirstOrNull() ?: awaitCancellation(); onWords(s); return Ear.Words(s) }
            val s = lines.getOrNull(next++)
            if (s != null) onWords(s.substringBefore(' '))
            clock += each
            return if (s == null) Ear.Quiet else Ear.Words(s)
        }
    }

    private class Buds(private val slow: Boolean = false) : Mouth {
        val said = ArrayList<String>()
        val cutShort = ArrayList<String>()
        val chimes = ArrayList<Boolean>()
        override suspend fun say(text: String) {
            said.add(text)
            try { if (slow) awaitCancellation() } catch (e: CancellationException) { cutShort.add(text); throw e }
        }
        override suspend fun chime(yourTurn: Boolean) { chimes.add(yourTurn) }
    }

    private fun talk(ears: Script, buds: Mouth, asked: MutableList<String> = ArrayList(), limit: Long = 60_000, steps: MutableList<Conversation.Step> = ArrayList(), guiding: () -> Boolean = { false },
                     blocked: () -> String? = { null }, waiting: () -> String? = { null }) =
        Conversation(ears, buds, limit, { q -> asked.add(q); "About $q" }, { steps.add(it); ears.speaking = it is Conversation.Step.Speaking }, blocked, waiting, guiding) { ears.clock }

    @Test fun `it listens, answers and listens again until told to stop`() = runBlocking {
        val ears = Script("What grit is next?", "And after that?", "Leaf, stop")
        val buds = Buds(); val asked = ArrayList<String>()
        assertEquals(Conversation.STOPPED, talk(ears, buds, asked).run())
        assertEquals(listOf("What grit is next?", "And after that?"), asked)
        assertEquals(listOf("About What grit is next?", "About And after that?"), buds.said)
        assertEquals(listOf(true, false, true, false, true), buds.chimes)
        assertEquals(3, ears.next)
    }

    @Test fun `leaf stop in the middle of an answer ends everything`() = runBlocking {
        val ears = Script("Tell me about granite").apply { whileSpeaking.add("Leaf stop") }
        val buds = Buds(slow = true)
        withTimeout(5_000) { assertEquals(Conversation.STOPPED, talk(ears, buds).run()) }
        assertEquals(listOf("About Tell me about granite"), buds.cutShort)
        assertEquals(1, ears.next)
    }

    @Test fun `leaf wait cuts the answer short and listens again`() = runBlocking {
        val ears = Script("Tell me about granite", "stop").apply { whileSpeaking.add("Leaf, wait") }
        val buds = Buds(slow = true)
        withTimeout(5_000) { assertEquals(Conversation.STOPPED, talk(ears, buds).run()) }
        assertEquals(1, buds.cutShort.size)
        assertEquals(2, ears.next)
    }

    @Test fun `it stops listening after a long quiet, and other people's talk doesn't keep it going`() = runBlocking {
        // Seven silences of five seconds, then other people talking and nobody saying "Leaf".
        val ears = Script("What's next?", *arrayOfNulls<String>(7), *Array<String?>(40) { "pass me the pliers mate" })
        val buds = Buds(); val asked = ArrayList<String>()
        val why = talk(ears, buds, asked, limit = 100_000).run()
        assertTrue(why, why.contains("quiet"))
        assertEquals(listOf("What's next?"), asked)
        assertEquals("I'll stop listening now.", buds.said.last())
    }

    @Test fun `while following a guide it waits longer, and next needs no name`() = runBlocking {
        // Five minutes of grinding between steps.
        val ears = Script("Leaf, walk me through cutting a cabochon", *arrayOfNulls<String>(5), "pass me the pliers mate", "next", "stop", each = 60_000)
        val asked = ArrayList<String>()
        assertEquals(Conversation.STOPPED, talk(ears, Buds(), asked, limit = 120_000, guiding = { asked.isNotEmpty() }).run())
        assertEquals(listOf("walk me through cutting a cabochon", "next"), asked)
        val forgotten = talk(Script("Leaf, walk me through it", *arrayOfNulls<String>(60), each = 60_000), Buds(), limit = 120_000, guiding = { true }).run()
        assertTrue(forgotten, forgotten.contains("quiet"))
    }

    @Test fun `next, back and repeat move through a guide only when that is all you said`() {
        for ((s, want) in listOf("Next" to "next", "Leaf, next step please" to "next", "ok done" to "next", "go back" to "back", "Leaf, say that again" to "repeat",
            "what's next on my list" to null, "is the next step hard" to null, "back in a minute" to null, "stop" to null)) assertEquals(s, want, TalkRules.step(s))
    }

    @Test fun `quiet after chatter without the name goes unanswered`() = runBlocking {
        val ears = Script(null, "the cricket is on", "Leaf, how long was that?", "stop", each = 31_000)
        val asked = ArrayList<String>(); val steps = ArrayList<Conversation.Step>()
        talk(ears, Buds(), asked, limit = 200_000, steps = steps).run()
        assertEquals(listOf("how long was that?"), asked)
        assertTrue(Conversation.Step.Listening(byName = true) in steps)
    }

    @Test fun `it gives up when listening keeps failing, and at once when it can't work`() = runBlocking {
        var tries = 0
        fun broken(lasting: Boolean) = object : Ears { override suspend fun hear(onWords: (String) -> Unit): Ear { tries++; return Ear.Broken("no", lasting) } }
        assertEquals("no", Conversation(broken(true), Buds(), 60_000, { "" }, {}) { 0L }.run())
        assertEquals(1, tries)
        tries = 0
        assertEquals("no", Conversation(broken(false), Buds(), 60_000, { "" }, {}) { 0L }.run())
        assertEquals(5, tries)
    }

    @Test fun `pausing Leaf ends it before it listens again`() = runBlocking {
        val ears = Script("What's next?", "never heard")
        var paused = false
        val c = Conversation(ears, Buds(), 60_000, { paused = true; "Sand it." }, { ears.speaking = it is Conversation.Step.Speaking }, { if (paused) "Leaf is paused." else null }) { ears.clock }
        assertEquals("Leaf is paused.", c.run())
        assertEquals(1, ears.next)
    }

    @Test fun `a reminder waits for its turn`() = runBlocking {
        val due = ArrayDeque(listOf("Check the glue."))
        val ears = Script("What's next?", "stop"); val buds = Buds()
        talk(ears, buds, waiting = { if (ears.next == 1) due.removeFirstOrNull() else null }).run()
        assertEquals(listOf("About What's next?", "Check the glue."), buds.said)
    }

    @Test fun `stopping it from outside lets go of the microphone and the voice`() = runBlocking {
        var open = 0
        val ears = object : Ears { override suspend fun hear(onWords: (String) -> Unit): Ear { open++; try { awaitCancellation() } finally { open-- } } }
        val c = Conversation(ears, Buds(), 60_000, { "" }, {}) { 0L }
        val job = launch { c.run() }
        delay(50); assertEquals(1, open)
        withTimeout(1_000) { job.cancelAndJoin() }
        assertEquals(0, open)
    }

    @Test fun `without a microphone it still says what it has to`() = runBlocking {
        val buds = Buds()
        assertNull(Conversation.sayUnlessCut(null, buds, "Good morning."))
        assertEquals(listOf("Good morning."), buds.said)
        assertFalse(buds.cutShort.isNotEmpty())
    }
}
