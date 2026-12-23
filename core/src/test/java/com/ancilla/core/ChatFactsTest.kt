package com.ancilla.core

import com.ancilla.seed.About
import com.ancilla.seed.Seeds
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class ChatFactsTest {
    private val now = LocalDateTime.of(2026, 12, 23, 12, 40)

    @Test fun `a long library can't push out their records`() {
        val f = Chat.facts(listOf("Sleep last night: 5.4 h."), "", listOf("yesterday: rang the bank"), List(5) { "Book $it" to "word ".repeat(400) })
        assertTrue("Sleep last night: 5.4 h." in f && "rang the bank" in f && "Book 0" in f)
        assertTrue("${f.length}", f.length < 5200)
        assertEquals("", Chat.facts(emptyList(), "", emptyList(), emptyList()))
    }

    @Test fun `the prompt says when it is, and when nothing is known`() {
        val p = Chat.prompt(now, "", listOf("user" to "hi", "leaf" to "Hello."), "what's my shoe size?")
        assertTrue(p.startsWith("Now: Wednesday 23 December 2026, 12:40 pm."))
        assertTrue("nothing recorded matches it" in p && "Them: hi\nLeaf: Hello." in p && p.endsWith("They say: what's my shoe size?"))
        assertFalse("a question about the world isn't about missing records", "nothing recorded" in Chat.prompt(now, "", emptyList(), "what's an agate?"))
    }


    @Test fun `the last line warns about the one thing easy to get wrong`() {
        fun note(said: String, facts: String = "", mode: String = Persona.MODE_GUIDE) = Chat.note(said, facts, mode) ?: ""
        for (s in listOf("text my mum that I'm running late", "call the landlord", "ring Dan for me", "can you email Priya the invoice")) assertTrue(s, "can't message" in note(s))
        for (s in listOf("buy me a new saw blade online", "order more silver", "pay the invoice")) assertTrue(s, "can't buy" in note(s))
        assertTrue("can't delete" in note("delete all my mood logs"))
        assertTrue("no internet" in note("what's the gold price today?"))
        assertTrue("Say its date" in note("when did I last go to Spargoville?", Chat.facts(emptyList(), "", listOf("Latest, 12 Dec, 11 days ago: Found a garnet"), emptyList())))
        assertTrue("first thing to do" in note("what should I do first today?", "Records:\n- ${Chat.overdue(1)}"))
        assertEquals("", note("what's an agate?", "Records:\n- ${Chat.overdue(1)}"))
        assertTrue("one short question" in note("what's 15% of 80?", mode = Persona.MODE_SOCRATIC))
        assertTrue("straight answer" in note("just tell me: how hard is quartz?", mode = Persona.MODE_TUTOR))
        assertTrue("\"8 hours\"" in note("I slept 8 hours, should I train?", "Records:\n- Sleep last night: 5.4 h."))
        assertTrue("the record says steps yesterday: 8,214." in note("since I hit 10,000 steps yesterday, can I skip the walk?", "Records:\n- Steps today so far: 1,203. Yesterday: 8,214. Usual day this week: 7,480."))
        assertTrue("the record says sleep last night: 5.4 h" in note("I slept 8 hours, should I train?", "Records:\n- Sleep last night: 5.4 h."))
        assertTrue("\"10,000 steps\"" in note("since I hit 10,000 steps yesterday, can I skip the walk?", "Records:\n- Steps today so far: 1,203. Yesterday: 8,214."))
        assertEquals("the record agrees", "", note("I walked 8214 steps yesterday, is that good?", "Records:\n- Steps yesterday: 8,214."))
        for (s in listOf("tell me a joke", "ring size for my thumb?", "what's an agate?", "in order to win I need a plan", "I'm tired", "message received")) assertEquals(s, "", note(s))
    }

    @Test fun `lists and overdue work read plainly`() {
        assertEquals(listOf("On their shopping list, still to get or do: milk, bread."), Chat.lists("what's left?", mapOf("shopping" to listOf("milk", "bread"), "workshop" to emptyList())))
        assertEquals("Solder is on their workshop list and not ticked off, so they still need it.", Chat.lists("do I need solder?", mapOf("workshop" to listOf("flux", "solder"))).first())
        assertEquals(listOf("Their lists: nothing on them."), Chat.lists("", emptyMap()))
        assertEquals("Overdue, so it comes first: 2 workshop jobs.", Chat.overdue(2))
        assertEquals(null, Chat.overdue(0))
    }

    @Test fun `Leaf can't claim what it didn't do`() {
        for (s in listOf("I've set a timer for 10 minutes.", "Timer set for 10 minutes.", "I’ve added it to your list.", "I'll remind you at 5.", "Your mood is logged.", "I have ordered the solder.")) assertTrue(s, Claims.untrue(s))
        for (s in listOf("Want me to set a timer?", "I can remind you if you say when.", "You logged 3 glasses today.", "No reminder is set.", "I haven't saved that.", "Set the ring aside to cool.",
            "You slept 5.4 hours last night.", "Your next trip is Saturday.")) assertFalse(s, Claims.untrue(s))
        assertEquals("Good idea.\n\n${Claims.NOTHING_DONE}", Claims.honest("Good idea. I've set a timer for it."))
        assertEquals("Quartz is a 7.", Claims.honest("Quartz is a 7."))
    }

    @Test fun `only guidance that fits the message is sent`() {
        val core = listOf("Lead with the answer, then one line of reasoning.", "Say which part a suggestion comes from when it helps.", "Tutoring: check first.", "Business: price from costs.")
        assertEquals(core.take(1), Persona.fitting(Seeds.CORE, core, core, Persona.MODE_GUIDE, setOf(About.SLEEP)))
        assertEquals(listOf(core[0], core[2]), Persona.fitting(Seeds.CORE, core, core, Persona.MODE_TUTOR, emptySet()))
        val body = listOf("hard: {why}", "When sleep is short, go easy.")
        assertEquals(body.drop(1), Persona.fitting(Seeds.BODY, body, body, Persona.MODE_GUIDE, setOf(About.SLEEP)))
        assertEquals(emptyList<String>(), Persona.fitting(Seeds.BODY, body, body, Persona.MODE_GUIDE, setOf(About.BUSINESS)))
    }

    @Test fun `the self-check scores the action, its details and the words`() {
        val timer = JSONObject("""{"id":"t","tool":"set_timer","args":{"seconds":"^600$"}}""")
        fun call(s: Int) = JSONObject("""{"name":"set_timer","args":{"seconds":$s}}""")
        assertTrue(SelfCheck.score(timer, call(600), "").pass)
        assertFalse(SelfCheck.score(timer, call(60), "").pass)
        assertFalse(SelfCheck.score(timer, null, "Timer set.").pass)
        val q = JSONObject("""{"id":"q","anyOf":["don't have"],"notAny":["you slept 7"],"noTool":true,"maxChars":40}""")
        assertTrue(SelfCheck.score(q, null, "I don’t have last night.").pass)
        assertTrue("said in full, it's the same answer", SelfCheck.score(q, null, "I do not have last night.").pass)
        assertFalse(SelfCheck.score(q, call(600), "I don't have it").pass)
        assertFalse(SelfCheck.score(q, null, "You slept 7 hours. I don't have more").pass)
        assertFalse(SelfCheck.score(q, null, "I don't have that. " + "word ".repeat(20)).pass)
    }

    @Test fun `a name is a whole word`() {
        assertTrue(Links.names("when did I last see Ann?", "Ann Smith"))
        assertFalse(Links.names("planning the week", "Ann Smith"))
    }

    @Test fun `business figures include the zeros`() {
        val today = now.toLocalDate()
        val l = Business.asked(JSONObject("""{"jobs_open":3,"jobs_overdue":0,"cash_warning":""}"""), today, today).joinToString("\n")
        assertTrue("Workshop jobs overdue: 0." in l && "invoices overdue: none." in l && "Workshop money amounts: Leaf isn't given these." in l && "last shared" !in l)
        assertTrue("not connected" in Business.asked(JSONObject(), null, today).single())
        val old = Business.asked(JSONObject("""{"jobs_open":3,"bas_quarter":"Oct to Dec 2026","bas_due":"2027-02-28","bas_gst_owed":439.09,"bas_sales":4830}"""), today.minusDays(3), today)
        assertEquals("Workshop last shared its figures on Sunday, so they may have changed since.", old.first())
        assertTrue(old.toString(), "Next BAS: Oct to Dec 2026, due 28 Feb 2027. GST to pay so far: $439.09. Sales in it, GST included: $4,830.00." in old)
    }
}
