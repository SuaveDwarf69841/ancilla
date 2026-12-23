package com.ancilla.core

import com.ancilla.core.Links.Act
import com.ancilla.core.Links.Contract
import com.ancilla.core.Links.Door
import com.ancilla.core.Links.Offer
import com.ancilla.core.Links.State
import com.ancilla.core.Links.Step
import com.ancilla.seed.About
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class LinksTest {
    private val day = 86_400_000L
    private val now = 1_800_000_000_000L
    private val kinds = setOf("sleep", "water")
    private val one = Contract("1.0", listOf(Offer("sleep_h", "sleep", "last night's sleep")), emptyList())

    private fun state(door: Door = Door.OPEN, connected: Boolean = true, asking: Boolean = false, off: Boolean = false, mayRead: Boolean = true, kinds: Int = 3, newsAt: Long = now) =
        Links.state(door, connected, asking, off, mayRead, kinds, newsAt, now)

    @Test fun `each way a link can stand is told apart`() {
        assertEquals(State.CONNECTED, state())
        assertEquals(State.CONNECTED, state(newsAt = 0)) // an older link doesn't say how old its news is
        assertEquals(State.OLD, state(newsAt = now - 4 * day))
        assertEquals(State.EMPTY, state(kinds = 0))
        assertEquals(State.READ_OFF, state(mayRead = false))
        assertEquals(State.SILENT, state(connected = false))
        assertEquals(State.ASKING, state(connected = false, asking = true))
        assertEquals(State.OFF, state(connected = false, off = true))
        assertEquals(State.NO_DOOR, state(Door.NO_DOOR, connected = false))
        assertEquals(State.STRANGER, state(Door.STRANGER)) // even when the real app was connected before
        for (s in State.values()) assertTrue(Links.words("Daily Log", s, "Body", "4 days ago").first.isNotBlank())
        assertTrue(State.values().filter { !Links.works(it) }.all { Links.words("Daily Log", it, "Body", "").second.isNotBlank() })
    }

    @Test fun `known kinds join by themselves, new kinds and actions ask, the old link keeps working`() {
        assertEquals(Step.HOLD, Links.change(null, one, kinds, false).step)
        assertEquals(Step.SAME, Links.change(one, one, kinds, false).step)
        val more = one.copy(version = "1.1", offers = one.offers + Offer("glasses", "water", "water today"))
        assertEquals(Step.JOIN to listOf("glasses"), Links.change(one, more, kinds, false).let { it.step to it.added })
        assertEquals(listOf("glasses"), Links.change(more, one, kinds, false).gone)
        assertEquals(Step.ASK, Links.change(one, one.copy(offers = one.offers + Offer("photo", "photos", "your photos")), kinds, false).step)
        val acts = Links.change(one, one.copy(actions = listOf(Act("add_find", "add a find"))), kinds, false)
        assertEquals(Step.ASK, acts.step)
        assertTrue(acts.why.contains("add a find"))
    }

    @Test fun `a new key or a new major version stops everything`() {
        assertEquals(Step.HOLD, Links.change(one, one, kinds, newKey = true).step)
        assertEquals(Step.HOLD, Links.change(one, one.copy(version = "2.0"), kinds, false).step)
    }

    @Test fun `the same request is recognised however it is worded`() {
        assertEquals(one.print, one.copy(version = "1.7", offers = listOf(Offer("sleep_h", "sleep", "other words"))).print)
        assertFalse(one.print == one.copy(actions = listOf(Act("add_note", ""))).print)
    }

    @Test fun `figures belong to the day they date from`() {
        val perth = ZoneId.of("Australia/Perth")
        assertNull(Links.day(0, perth))
        val lateEvening = LocalDateTime.of(2026, 12, 22, 23, 30).atZone(perth).toInstant().toEpochMilli()
        assertEquals(LocalDate.of(2026, 12, 22), Links.day(lateEvening, perth))
        assertEquals(now - day, Links.newsAt(now - day, changed = true, first = false, before = 5, now = now))
        assertEquals(now, Links.newsAt(0, changed = true, first = false, before = 5, now = now))
        assertEquals(5, Links.newsAt(0, changed = false, first = false, before = 5, now = now))
        assertEquals(0, Links.newsAt(0, changed = true, first = true, before = 0, now = now)) // could be from any day
        assertEquals(now, Links.newsAt(now + 30 * day, changed = true, first = false, before = 5, now = now)) // a clock gone wrong
    }

    @Test fun `a trip reads well and goes away once it's over`() {
        val t = "Coolgardie, leaving 2026-12-27T06:00, back 2026-12-28T17:00"
        assertEquals("Coolgardie, leaving Sun 27 Dec 06:00, back Mon 28 Dec 17:00", Links.trip(t, LocalDateTime.of(2026, 12, 23, 9, 0)))
        assertNull(Links.trip(t, LocalDateTime.of(2026, 12, 28, 18, 0)))
        assertEquals("Lake Dundas, leaving Sun 27 Dec 06:00", Links.trip("Lake Dundas, leaving 2026-12-27T06:00", LocalDateTime.of(2026, 12, 27, 20, 0)))
        assertEquals("Coolgardie", Links.trip("Coolgardie", LocalDateTime.of(2026, 12, 23, 9, 0)))
    }

    @Test fun `a customer comes up only when the question names them`() {
        assertFalse(Links.names("Which job is overdue?", "Jo Smith"))
        assertTrue(Links.names("What did jo buy last?", "Jo Smith"))
        assertTrue(Links.names("When is Sarah's birthday?", "Sarah Lee"))
        assertFalse(Links.names("Will it rain on the trip?", "Will Brown"))
        assertFalse(Links.names("How hard is ruby?", "Ruby Chan"))
        assertTrue(Links.names("What did Ruby order?", "Ruby Chan"))
        assertTrue(Links.names("what did ruby chan order", "Ruby Chan"))
        assertFalse(Links.names("I like quartz. Ruby is harder though", "Ruby Chan"))
        assertFalse(Links.names("", "Sam"))
    }

    @Test fun `a question brings in the apps it touches`() {
        assertEquals(setOf(About.BUSINESS), About.of("Which invoices are overdue on my jobs?"))
        assertEquals(setOf(About.SLEEP), About.of("How much sleep debt do I have?"))
        assertEquals(emptySet<String>(), About.of("What is the hardness of topaz?"))
    }

    @Test fun `what an app shared carries its day`() {
        val today = LocalDate.of(2026, 12, 23)
        val dl = JSONObject("""{"today":"1,820 kcal, 96 g protein","workouts_today":1,"habits_pct":60}""")
        assertEquals(listOf("Daily Log today: 1,820 kcal, 96 g protein."), Links.dailyLog(dl, setOf(About.FOOD), today, today))
        assertEquals(listOf("Workouts in Daily Log on Monday: 1.", "Habits done in Daily Log on Monday: 60%."), Links.dailyLog(dl, setOf(About.TRAINING, About.HABITS), today.minusDays(2), today))
        assertEquals(emptyList<String>(), Links.dailyLog(dl, setOf(About.BUSINESS), today, today))
        assertEquals(listOf("Sleep debt, from Nightwise yesterday: 3.5 h."), Links.nightwise(JSONObject("""{"sleep_debt":"3.5 h"}"""), setOf(About.SLEEP), today.minusDays(1), today))
        val rg = JSONObject("""{"finds_total":12,"next_trip":"Spargoville 2026-12-20T07:00 to 2026-12-20T15:00","recent_finds":[{"name":"agate","where":"Middle Ridge","date":"2026-12-13"}]}""")
        assertEquals("a trip that's over isn't the next one", listOf("Finds logged in Rock & Gem Guide: 12.", "Latest finds in Rock & Gem Guide: agate, Middle Ridge, 13 Dec 2026."), Links.rockGem(rg, setOf(About.TRIPS), today.atTime(9, 0)))
        assertEquals("on a day Leaf can't tell", Links.on(null, today))
    }

    @Test fun `you see everything that would be sent`() {
        assertEquals("Add 2 glasses of water to Daily Log?", Links.ask("Daily Log", "log_water", "add water", mapOf("glasses" to "2")))
        assertEquals("Add 1 glass of water to Daily Log?", Links.ask("Daily Log", "log_water", "add water", mapOf("glasses" to "1.0")))
        assertEquals("Add water in Daily Log: glasses 2, mood low?", Links.ask("Daily Log", "log_water", "add water", mapOf("glasses" to "2", "mood" to "low")))
        assertEquals("Add agate to your finds in Rock & Gem Guide, found at Middle Ridge on 23 Dec, with the note \"banded\"?",
            Links.ask("Rock & Gem Guide", "add_find", "add a find", mapOf("name" to "agate", "date" to "2026-12-23", "where" to "Middle Ridge", "note" to "banded")))
        assertEquals("Log a bodyweight exercise in Daily Log: exercise split squats, reps 12,11?",
            Links.ask("Daily Log", "log_workout", "log a bodyweight exercise", mapOf("exercise" to "split squats", "reps" to "12,11")))
    }

    @Test fun `the BAS reads as one thing, and nothing else is folded away`() {
        val bas = listOf("bas_quarter", "bas_due", "bas_sales", "bas_gst_sales", "bas_gst_purchases", "bas_gst_owed").map { Links.Offer(it, "money", "about $it") }
        val jobs = Links.Offer("jobs_open", "job", "open jobs"); val people = Links.Offer("people", "note", "contacts"); val odd = Links.Offer("bas_abn", "money", "your ABN")
        val said = Links.brief(listOf(jobs) + bas + odd + people)
        assertEquals(4, said.size); assertEquals("open jobs", said[0]); assertTrue(said[1].startsWith("your next BAS (")); assertEquals(listOf("your ABN", "contacts"), said.drop(2))
        assertEquals("only some of them are named one by one", 3, Links.brief(bas.take(2) + jobs).size)
    }

    @Test fun `figures read the way you would write them`() {
        assertEquals("$4,826.00", Links.dollars(4826.0)); assertEquals("-$199.73", Links.dollars(-199.73)); assertEquals("$0.00", Links.dollars(-0.001))
        assertEquals("28 Feb 2027", Links.day("2027-02-28")); assertEquals("22:15", Links.day("22:15")); assertEquals("Agate mine", Links.day("Agate mine"))
    }

    @Test fun `the action the model meant`() {
        val can = listOf("log_water", "add_note")
        assertEquals("log_water", Links.action("Log water", can))
        assertEquals("add_note", Links.action("add_note(text)", can))
        assertNull(Links.action("delete_day", can))
    }
}
