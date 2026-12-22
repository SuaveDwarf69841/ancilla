package com.ancilla.body

import com.ancilla.body.Fuel.Check
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FuelTest {
    @Test fun behindOnBoth() {
        assertEquals(
            "Training day: water is at 2 glasses (about 6 by now keeps you on track), and protein is 30 g so far, " +
                "against about 110 g on your usual training days. A glass of water and a protein-rich snack would help recovery.",
            Fuel.message(Check(2.0, 10.0, 30.0, 110.0, 15)))
    }

    @Test fun waterOnly() {
        assertEquals("Training day: water is at 1 glass (about 6 by now keeps you on track). A glass or two now will help recovery.",
            Fuel.message(Check(1.0, 10.0, null, null, 15)))
    }

    @Test fun quietWhenOnTrackOrUnknown() {
        assertNull(Fuel.message(Check(5.0, 10.0, 80.0, 110.0, 15)))
        assertNull(Fuel.message(Check(null, 10.0, null, null, 15)))
        assertNull(Fuel.message(Check(null, 10.0, 10.0, 30.0, 15))) // too little protein history to judge
    }
}
