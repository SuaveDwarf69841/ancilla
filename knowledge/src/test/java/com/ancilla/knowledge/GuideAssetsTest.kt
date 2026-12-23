package com.ancilla.knowledge

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class GuideAssetsTest {
    @Test fun everyGuideHasSensibleSteps() {
        val dir = listOf(File("src/main/assets/steps"), File("knowledge/src/main/assets/steps")).first { it.isDirectory }
        val files = dir.listFiles { f -> f.name.endsWith(".txt") }!!
        assertTrue(files.size >= 3)
        for (f in files) {
            val steps = f.readLines().map { it.trim() }.filter { it.isNotBlank() }
            assertTrue("${f.name} has ${steps.size} steps", steps.size in 5..20)
            assertTrue("${f.name} has a very long step", steps.all { it.length <= 260 })
        }
    }
}
