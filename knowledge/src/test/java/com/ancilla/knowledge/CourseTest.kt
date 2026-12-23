package com.ancilla.knowledge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CourseTest {
    private val assets = File("src/main/assets")
    private val decks = mapOf(
        "Bush first aid" to "Bush first aid", "Calisthenics" to "Calisthenics", "Cutting cabochons" to "Cabochons",
        "KJV verses for strength and work" to "KJV verses", "Rocks and gems (WA)" to "Rocks and gems", "Sleep" to "Sleep",
        "Small business in Australia" to "Small business", "Workshop and silversmithing" to "Silversmithing",
    )
    private fun text(guide: String) = File(assets, "packs/$guide.txt").readText()
    private fun course(guide: String) = CourseText.cut(guide, text(guide))
    private fun deck(name: String) = File(assets, "decks/$name.tsv").useLines { Packs.parse(it) }
    private fun flat(s: String) = s.replace(Regex("\\s+"), " ")

    // ---- the starter guides and their questions

    @Test fun everyGuideHasADeckAndEveryDeckAGuide() {
        assertEquals(File(assets, "packs").list()!!.map { it.removeSuffix(".txt") }.toSet(), decks.keys)
        assertEquals(File(assets, "decks").list()!!.map { it.removeSuffix(".tsv") }.toSet(), decks.values.toSet())
        for ((g, d) in decks) assertEquals(g, Packs.guideOf(d))
    }

    @Test fun lessonsAreTheGuidesOwnWordsAndLoseNone() {
        for (g in decks.keys) {
            val whole = flat(text(g)); val c = course(g)
            for (l in c.lessons) {
                for (p in l.text.split("\n\n")) assertTrue("$g, ${l.title}: not in the guide: $p", flat(p) in whole)
                assertTrue("$g, ${l.title} has ${l.words} words", l.words in 15..200)
            }
            assertEquals("$g: titles repeat", c.lessons.size, c.lessons.map { it.title }.toSet().size)
            val kept = c.intro.length + c.lessons.sumOf { l -> l.text.length + if (l.heads.size == 1) l.heads[0].length + 2 else 0 }
            assertTrue("$g lost text: $kept of ${whole.length}", kept > whole.length * 0.93)
        }
    }

    @Test fun everyLessonAsksSomethingAndEveryQuestionHasItsLesson() {
        for ((g, d) in decks) {
            val c = course(g); val all = deck(d)
            assertEquals("$d repeats a question", all.size, all.map { it.front }.toSet().size)
            val by = c.lessons.associateWith { Courses.written(all, c, it) }
            for ((l, asks) in by) assertTrue("$g, ${l.title} asks nothing", asks.isNotEmpty())
            assertEquals("$d: questions without exactly one lesson", all.map { it.front }.sorted(), by.values.flatten().map { it.front }.sorted())
        }
    }

    @Test fun everyAnswerIsBackedByItsOwnLesson() {
        for ((g, d) in decks) {
            val c = course(g)
            for (l in c.lessons) for (a in Courses.written(deck(d), c, l)) {
                val from = l.title + " " + l.text + " " + if (a.section.isBlank()) c.intro else ""
                assertTrue("$d: number not in the guide: $a", Words.numbers(from).containsAll(Words.numbers(a.back)))
                assertTrue("$d: not backed (${Words.share(a.back, from)}): $a", (Words.share(a.back, from) ?: 1.0) >= 0.6)
            }
        }
    }

    // ---- other people's files

    @Test fun markdownHeadingsMakeLessons() {
        val body = "Opal is a form of silica with water in it, and its play of colour comes from tiny spheres stacked in rows. ".repeat(3)
        val c = CourseText.cut("Opal", "# Opal\n\nA short note.\n\n## What it is\n$body\n\n## How to cut it\n\n$body\n\n## References\n\nSomeone, 1999, a very long title of a book that nobody reads any more.")
        assertEquals(listOf("What it is", "How to cut it"), c.lessons.map { it.title })
        assertEquals("A short note.", c.intro)
    }

    @Test fun marksAreLeftOutOfWhatYouRead() {
        val c = CourseText.cut("Notes", "# Notes\n\n## Tools\n\n**Files** come in *several* cuts, see [the chart](http://x.y/z) and `2/0` blades.\n\n- A flat file\n- A round file\n\n" +
            "| Grit | Use |\n|---|---|\n| 400 | Shaping |\n\n## Safety\n\nWear glasses whenever you cut, and keep the bench clear of anything you don't need for the job in hand.")
        assertEquals(listOf("Tools, safety"), c.lessons.map { it.title })
        assertEquals("Tools. Files come in several cuts, see the chart and 2/0 blades.\n\n• A flat file\n• A round file\n\n• Grit: Use\n\n• 400: Shaping",
            c.lessons[0].text.substringBefore("\n\nSafety."))
    }

    @Test fun sharedLessonsHaveReadableTitles() {
        assertEquals("If you can't sleep, naps, training and sleep", course("Sleep").lessons.first { "Naps" in it.heads }.title)
        assertEquals("Deload, skills to aim for later", course("Calisthenics").lessons.last().title)
        // Names keep their capital: two capitals in a row, or a capital in the middle of a sentence.
        val c = CourseText.cut("Places", "# Places\n\n## Where to look\n\nCreek beds after rain are good for agate, and so are old mullock heaps.\n\n## Coober Pedy\n\nOpal country, eight hours north of Adelaide.\n\n## Perth to Broome\n\nThree days from Perth by road.")
        assertEquals("Where to look, Coober Pedy, Perth to Broome", c.lessons.single().title)
    }

    @Test fun plainTextIsCutIntoShortReads() {
        val s = "The river rises in the hills and runs west for about ninety kilometres before it meets the sea. "
        val c = CourseText.cut("River", List(8) { s.repeat(5) }.joinToString("\n\n"))
        assertTrue(c.lessons.size in 3..6)
        for (l in c.lessons) assertTrue("${l.words}", l.words in 45..230)
        assertEquals(c.lessons.size, c.lessons.map { it.title }.toSet().size)
        assertTrue(c.lessons[0].title.startsWith("The river rises"))
    }

    @Test fun aLongPartIsCutWithoutLosingWords() {
        val s = (1..40).joinToString(" ") { "Sentence number $it says something plain about the way a stone is ground and polished." }
        val c = CourseText.cut("Long", "## Grinding\n\n$s\n\n## Polishing\n\n$s")
        assertTrue(c.lessons.size >= 6)
        assertEquals("Grinding, part 1", c.lessons[0].title)
        assertEquals(flat("$s $s"), flat(c.lessons.joinToString(" ") { it.text }))
    }

    @Test fun nothingToReadMakesNoLessons() {
        assertTrue(CourseText.cut("Empty", "").lessons.isEmpty())
        assertTrue(CourseText.cut("Only a title", "Only a title").lessons.size <= 1)
    }

    @Test fun sentencesSurviveShortForms() {
        assertEquals(2, Words.sentences("Use a fine grit, e.g. 3000 or higher. Then polish it.").size)
        assertEquals(2, Words.sentences("Sterling is 92.5% silver. It is stamped 925.").size)
    }

    // ---- questions from a file

    private val feldspar = Lesson("Feldspar", "Feldspar is the most common mineral in the crust. It makes up about 60% of it. " +
        "Moonstone is a feldspar with a floating glow called adularescence. Labradorite was first described in Canada in 1770. " +
        "The stone splits cleanly along two planes at nearly right angles, so cutters treat it gently.", listOf("Feldspar"))

    @Test fun gapsAreCutFromTheTextItself() {
        val g = Gaps.make(feldspar)
        assertTrue("$g", g.size >= 3)
        val whole = flat(feldspar.text)
        for (a in g) {
            assertEquals(1, Regex(Gaps.BLANK).findAll(a.front).count())
            assertTrue("$a", a.front.removePrefix("Fill the gap: ").replace(Gaps.BLANK, a.back) in whole)
            assertFalse("gives itself away: $a", a.front.contains(a.back, ignoreCase = true))
        }
        assertTrue("$g", g.any { it.back == "adularescence" })
        assertTrue("$g", g.any { it.back == "Feldspar" })
        assertFalse("starts with a word that points elsewhere: $g", g.any { it.front.startsWith("Fill the gap: It ") })
    }

    @Test fun theModelsQuestionIsKeptOnlyWhenTheSentenceBacksIt() {
        val gap = Ask("Fill the gap: Moonstone is a feldspar with a floating glow called ____.", "adularescence")
        assertTrue(Gaps.fits("What is the floating glow of moonstone called?", gap))
        assertFalse("gives the answer", Gaps.fits("Is adularescence the glow of moonstone?", gap))
        assertFalse("brings in something new", Gaps.fits("Which Sri Lankan gem was prized by ancient Roman emperors?", gap))
        assertFalse("turned round", Gaps.fits("Which glow is moonstone not called?", gap))
        assertFalse("new number", Gaps.fits("What was the floating glow of moonstone called in 1890?", gap))
        assertFalse("not a question", Gaps.fits("The glow of moonstone, a feldspar.", gap))
    }

    // ---- finding the right guide

    @Test fun aTopicFindsItsGuideAndLesson() {
        val all = decks.keys.map(::course)
        fun best(t: String) = all.map { it to Finder.fit(t, it) }.filter { it.second >= 1.0 }.maxByOrNull { it.second }?.first
        assertEquals("Rocks and gems (WA)", best("rocks")?.guide)
        assertEquals("Cutting cabochons", best("setting a cabochon")?.guide)
        assertTrue("Setting" in Finder.lesson("setting a cabochon", best("setting a cabochon")!!)!!.heads)
        assertEquals("Workshop and silversmithing", best("soldering silver")?.guide)
        assertEquals("Soldering", Finder.lesson("soldering silver", best("soldering silver")!!)?.title)
        assertEquals("Bush first aid", best("snakebite")?.guide)
        assertEquals("Sleep", best("sleep")?.guide)
        assertNull(best("Spanish verbs")); assertNull(best("python")); assertNull(best("photography"))
        assertNull("the whole guide, no single lesson", Finder.lesson("rocks and gems", best("rocks")!!))
    }

    @Test fun aCardFindsItsSentence() {
        val c = course("Bush first aid")
        val burns = c.lessons.first { "Burns" in it.heads }
        assertTrue(Finder.passage("How long to cool a burn under running water?", "20 minutes", burns.text).startsWith("Cool the burn under cool running water for 20 minutes"))
        for ((g, d) in decks) for (a in deck(d)) if (a.section.isNotBlank()) {
            val l = course(g).lessons.first { a.section in it.heads }
            assertTrue(Finder.passage(a.front, a.back, l.text).let { it.isNotBlank() && it in l.text.replace("\n\n", " ") || it in l.text })
        }
        assertNotNull(c.intro.ifBlank { null })
    }

    @Test fun teachBackNamesWhatWasMissed() {
        val t = Points.compare("Quartz has a hardness of seven on the scale. Feldspar splits along flat cleavage planes. Magnetite pulls a strong magnet.",
            "quartz is hardness seven, and feldspar splits on flat planes")
        assertEquals(2, t.covered.size)
        assertEquals(listOf("Magnetite pulls a strong magnet."), t.missed)
    }
}
