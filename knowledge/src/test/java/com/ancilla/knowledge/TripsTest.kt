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
