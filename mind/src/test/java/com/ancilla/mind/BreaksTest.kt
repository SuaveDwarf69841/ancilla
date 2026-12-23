package com.ancilla.mind

import android.content.pm.ApplicationInfo
import com.ancilla.mind.Habits.Step
import com.ancilla.seed.Offer
import com.ancilla.seed.Offers.PLAIN
import com.ancilla.seed.Offers.Past
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BreaksTest {
    private val min = 60_000L
    private val hour = 60 * min
    private val day = 24 * hour
    private val today = 100 * day
    private val now = today + 15 * hour
    private fun offer(kind: String) = Offer(kind, "x", "y")

    @Test fun shortHopsDontBreakAScrollButRealGapsDo() {
        val t = 1_000 * min
        assertEquals(30, Habits.unbroken(listOf(Step(t, true)), t + 30 * min))
        // Screen off for a minute, or a quick look at another app, still counts as one stretch.
        assertEquals(30, Habits.unbroken(listOf(Step(t, true), Step(t + 10 * min, false), Step(t + 11 * min, true)), t + 30 * min))
        assertEquals(15, Habits.unbroken(listOf(Step(t, true), Step(t + 10 * min, false), Step(t + 15 * min, true)), t + 30 * min))
        assertEquals(0, Habits.unbroken(listOf(Step(t, true), Step(t + 10 * min, false)), t + 11 * min)) // not scrolling now
        assertEquals(0, Habits.unbroken(emptyList(), t))
    }

    @Test fun messagingIsntScrolling() {
        val social = ApplicationInfo.CATEGORY_SOCIAL
        assertTrue(ScrollApps.usually("com.instagram.android", ApplicationInfo.CATEGORY_UNDEFINED))
        assertTrue(ScrollApps.usually("com.example.feed", social))
        assertFalse(ScrollApps.usually("com.whatsapp", social))
        assertFalse(ScrollApps.usually("com.facebook.orca", social))
        assertFalse(ScrollApps.usually("com.google.android.youtube", ApplicationInfo.CATEGORY_VIDEO))
    }

    @Test fun keepsToTheDailyCapAndSpacing() {
        assertTrue(Breaks.room(emptyList(), 2, now, today))
        assertFalse(Breaks.room(listOf(Past(now - hour, PLAIN, false)), 2, now, today)) // two hours after the first
        assertTrue(Breaks.room(listOf(Past(now - 3 * hour, PLAIN, false)), 2, now, today))
        assertFalse(Breaks.room(listOf(Past(now - 9 * hour, "cards", true), Past(now - 5 * hour, "habit", true)), 2, now, today))
        assertTrue(Breaks.room(listOf(Past(now - 9 * hour, "cards", true), Past(now - 5 * hour, "habit", true)), 3, now, today))
    }

    @Test fun backsOffWhenIgnored() {
        fun ignored(n: Int, last: Long) = (n downTo 1).map { Past(last - (it - 1) * day, "cards", false) }
        assertTrue(Breaks.room(ignored(1, now - day), 2, now, today))
        assertFalse(Breaks.room(ignored(2, now - day), 2, now, today))
        assertTrue(Breaks.room(ignored(2, now - 2 * day), 2, now, today))
        assertFalse(Breaks.room(ignored(4, now - 6 * day), 2, now, today))
        assertTrue(Breaks.room(ignored(4, now - 7 * day), 2, now, today))
        // Taking one up clears it, and breaks with nothing to take up never count as ignored.
        assertEquals(0, Breaks.restDays(ignored(4, now) + Past(now, "habit", true)))
        assertEquals(0, Breaks.restDays((1..5).map { Past(now, PLAIN, false) }))
    }

    @Test fun variesAndLeansToWhatYouTakeUp() {
        val all = listOf(offer("cards"), offer("project"), offer("habit"))
        assertNull(Breaks.pick(emptyList(), emptyList()))
        assertEquals("cards", Breaks.pick(all, emptyList())!!.kind)
        assertEquals("project", Breaks.pick(all, listOf(Past(1, "cards", true)))!!.kind)
        assertEquals("habit", Breaks.pick(all, listOf(Past(1, "habit", true), Past(2, "project", false), Past(3, "cards", true)))!!.kind)
        assertEquals("cards", Breaks.pick(all.take(1), listOf(Past(1, "cards", false)))!!.kind) // the only one there is
    }

    @Test fun saysItPlainly() {
        assertEquals("About 30 minutes. If you'd like a change: 5 quiz cards, about 2 minutes. Tap to start.",
            Breaks.words("About {min} minutes.", 30, Offer("cards", "5 quiz cards, about 2 minutes", "y")))
        assertEquals("About 30 minutes.", Breaks.words("About {min} minutes.", 30, null))
    }
}
