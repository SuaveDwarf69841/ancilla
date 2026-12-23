package com.ancilla.knowledge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DailyFactTest {
    @Test fun skipsDisclaimersAndKeepsAFact() {
        val body = "This is general information, not a substitute for a first aid course. " +
            "Australian guidance for snakebite is pressure immobilisation. Keep the person still and calm."
        assertEquals("Australian guidance for snakebite is pressure immobilisation. Keep the person still and calm.", DailyFact.extract(body))
        assertNull(DailyFact.extract("Short. Too short."))
    }

    @Test fun leansTowardWhatYouStudy() {
        val titles = listOf("Bush first aid", "Cutting cabochons", "Sleep")
        assertEquals(listOf("Cutting cabochons"), DailyFact.preferred(titles, listOf("Cabochons")))
        assertEquals(emptyList<String>(), DailyFact.preferred(titles, emptyList()))
    }
}
