package com.ancilla.knowledge

import org.junit.Assert.assertEquals
import org.junit.Test

class StepsTest {
    private val s = listOf("one", "two", "three")

    @Test fun stepping() {
        assertEquals(1 to "Step 2 of 3: two", Steps.move(s, 0, "next"))
        assertEquals(0 to "Step 1 of 3: one", Steps.move(s, 0, "back"))
        assertEquals(2 to "Step 3 of 3: three", Steps.move(s, 2, "repeat"))
        assertEquals(3 to "That's the last step. Nicely done.", Steps.move(s, 2, "next"))
    }

    @Test fun matching() {
        val names = listOf("Cutting a cabochon", "Soldering a bezel")
        assertEquals("Cutting a cabochon", Steps.match(names, "walk me through cutting cabochons"))
        assertEquals(null, Steps.match(names, "baking bread"))
    }
}

class StepsBriefTest {
    private val names = listOf("Cutting a cabochon", "Setting a cabochon", "Soldering a bezel")
    @Test fun briefLine() {
        org.junit.Assert.assertEquals("There's a step-by-step guide for that: say \"walk me through soldering a bezel\".",
            Steps.briefLine(names, "Opal pendant", "solder the bezel", null))
        org.junit.Assert.assertNull(Steps.briefLine(names, "Opal pendant", "solder the bezel", "Step 2 of 9: Flux"))
        org.junit.Assert.assertNull(Steps.briefLine(names, "Garden bed", "buy timber", null))
    }
}
