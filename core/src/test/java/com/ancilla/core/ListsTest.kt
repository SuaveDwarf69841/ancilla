package com.ancilla.core

import com.ancilla.core.Lists.Entry
import org.junit.Assert.assertEquals
import org.junit.Test

class ListsTest {
    @Test fun names() {
        assertEquals("workshop", Lists.name("the workshop list"))
        assertEquals("shopping", Lists.name(""))
        assertEquals(listOf("sandpaper", "600 grit", "flux"), Lists.split("sandpaper, 600 grit and flux."))
    }

    @Test fun addSkipsWhatsAlreadyThereAndBringsBackTicked() {
        val cur = listOf(Entry("milk", false), Entry("bread", true))
        val (next, fresh) = Lists.add(cur, listOf("Milk", "bread", "eggs"))
        assertEquals(listOf("bread", "eggs"), fresh)
        assertEquals(listOf(Entry("milk", false), Entry("bread", false), Entry("eggs", false)), next)
    }

    @Test fun tickPrefersExactThenShortest() {
        val cur = listOf(Entry("milk", false), Entry("almond milk", false))
        val (next, hit) = Lists.tick(cur, "the milk")
        assertEquals("milk", hit)
        assertEquals(listOf(Entry("almond milk", false), Entry("milk", true)), next)
        assertEquals(null, Lists.tick(cur, "eggs").second)
    }
}
