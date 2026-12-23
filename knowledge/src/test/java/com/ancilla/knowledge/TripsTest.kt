package com.ancilla.knowledge

import org.junit.Assert.assertTrue
import org.junit.Test

class TripsTest {
    @Test fun followUpFitsTheDay() {
        assertTrue(Trips.followUp("Coolgardie", 0).startsWith("Back from Coolgardie? Tell me anything you found"))
        assertTrue(Trips.followUp("Coolgardie", 1).contains("One find logged today"))
        assertTrue(Trips.followUp("Coolgardie", 3).contains("3 finds logged today"))
    }
}

class TripsMonthTest {
    @Test fun monthLine() {
        org.junit.Assert.assertEquals(null, Trips.monthLine(0, emptyList(), 5))
        org.junit.Assert.assertEquals("Finds in the last 30 days: 4 over 2 trips (Coolgardie, Kalgoorlie). 12 logged in all.",
            Trips.monthLine(4, listOf("Coolgardie", "Kalgoorlie"), 12))
        org.junit.Assert.assertEquals("Finds in the last 30 days: 1.", Trips.monthLine(1, emptyList(), 1))
    }
}

class TripsNoFindsTest {
    @org.junit.Test fun tripWithoutFinds() = org.junit.Assert.assertEquals(
        "1 trip in the last 30 days (Kalbarri), no finds logged.", Trips.monthLine(0, listOf("Kalbarri"), 12))
}
