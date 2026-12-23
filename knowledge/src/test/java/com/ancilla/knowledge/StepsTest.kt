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

class StepsStemTest {
    private val names = listOf("Cutting a cabochon", "Setting a cabochon", "Soldering a bezel")
    @Test fun stems() {
        org.junit.Assert.assertEquals("solder", Steps.stem("soldering"))
        org.junit.Assert.assertEquals("solder", Steps.stem("solders"))
        org.junit.Assert.assertEquals("cut", Steps.stem("cutting"))
        org.junit.Assert.assertEquals("set", Steps.stem("setting"))
        org.junit.Assert.assertEquals("bezel", Steps.stem("bezels"))
    }
    @Test fun verbForms() {
        org.junit.Assert.assertEquals("Soldering a bezel", Steps.match(names, "how do I solder"))
        org.junit.Assert.assertEquals("Cutting a cabochon", Steps.match(names, "walk me through how to cut a cab"))
    }
}

class StepsBriefOneWordTest {
    private val names = listOf("Cutting a cabochon", "Setting a cabochon", "Soldering a bezel")
    @Test fun oneSharedWordIsNotEnough() =
        org.junit.Assert.assertNull(Steps.briefLine(names, "Home office", "set up the desk", null))
}
