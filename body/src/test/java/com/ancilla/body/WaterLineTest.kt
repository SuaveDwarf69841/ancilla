package com.ancilla.body

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WaterLineTest {
    @Test fun none() = assertNull(Fuel.waterLine(0.0, 8.0))
    @Test fun behind() = assertEquals("Water: 5 of 8 glasses.", Fuel.waterLine(5.0, 8.0))
    @Test fun met() = assertEquals("Water: 9 glasses, target met.", Fuel.waterLine(9.0, 8.0))
}
