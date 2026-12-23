package com.ancilla.body

import com.ancilla.body.WindDown.Night
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

class WindDownTest {
    private val d = LocalDate.of(2026, 12, 23)
    private val bed = 270 // 22:30

    private fun night(i: Int, h: Double, late: Int) = Night(d.minusDays(i.toLong()), h, bed + late, bed, 45)

    @Test fun timesCrossMidnight() {
        assertEquals(270, WindDown.minsAfterSix(LocalTime.of(22, 30)))
        assertEquals(390, WindDown.minsAfterSix(LocalTime.of(0, 30)))
        assertEquals("00:30", WindDown.clock(390))
    }

    @Test fun shortNightsThatStartLateBringTheNudgeEarlier() {
        val ns = listOf(night(1, 8.0, 5), night(2, 7.8, 10), night(3, 8.1, 0),
            night(4, 6.0, 60), night(5, 5.9, 45), night(6, 6.2, 50), night(7, 6.4, 40))
        val p = WindDown.pattern(ns, 7.5)
        assertEquals(3, p.good)
        assertEquals(275, p.goodOnset)
        assertEquals(5, p.goodLate)
        assertEquals(47, p.poorLate)
        assertEquals(65, WindDown.suggestLead(ns, 7.5, 45))
        assertTrue(WindDown.reviewLine(p)!!.startsWith("Wind-down: on short nights you fell asleep about 45 min"))
        assertEquals("Your good nights lately started with sleep by about 22:35.", WindDown.hint(p, bed))
    }

    @Test fun noChangeWithoutAClearPattern() {
        val ns = listOf(night(1, 8.0, 30), night(2, 6.0, 35), night(3, 6.1, 30), night(4, 6.2, 40), night(5, 6.0, 30))
        assertNull(WindDown.suggestLead(ns, 7.5, 45)) // good nights start just as late
        assertNull(WindDown.suggestLead(ns.take(3), 7.5, 45)) // too few short nights
        assertNull(WindDown.suggestLead(listOf(night(1, 6.0, 60), night(2, 6.0, 60), night(3, 6.0, 60), night(4, 6.0, 60)), 7.5, 90)) // at the cap
        assertNull(WindDown.hint(WindDown.pattern(ns, 7.5), bed)) // one good night isn't enough to quote
    }
}

class SleepConsistencyTest {
    @Test fun steadyAndWobblyWeeks() {
        assertEquals(null, WindDown.consistencyLine(listOf(270, 280)))
        assertEquals("You fell asleep around 22:40 most nights this week, within about 10 min. That steadiness helps.",
            WindDown.consistencyLine(listOf(270, 280, 280, 290, 300)))
        assertTrue(WindDown.consistencyLine(listOf(200, 280, 330, 390, 250))!!.endsWith("tends to help."))
    }
}

class CaffeineTest {
    @Test fun cutoff() {
        assertEquals(LocalTime.of(14, 30), WindDown.caffeineCutoff(LocalTime.of(22, 30), null))
        assertEquals(LocalTime.of(13, 30), WindDown.caffeineCutoff(LocalTime.of(22, 30), 45))
    }
}
