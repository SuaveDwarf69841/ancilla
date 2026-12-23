package com.ancilla.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PickerTest {
    private fun vet(line: String, said: String, around: Picker.Around = Picker.Around()) = Picker.parse(line)?.let { Picker.vet(it, said, around) }
    private fun args(line: String, said: String, around: Picker.Around = Picker.Around()) = vet(line, said, around)!!.getJSONObject("args")

    @Test fun `reads one line`() {
        assertEquals("log_water", Picker.parse("log_water {\"glasses\": 2}")?.optString("name"))
        assertEquals("quiz_me", Picker.parse("-> quiz_me")?.optString("name"))
        assertEquals("a broken list of args still names the action", "remember", Picker.parse("remember {\"text\": \"it")?.optString("name"))
        for (s in listOf("none", "None.", "", "I think you should rest.", "search {\"q\": \"opal\"}", "pay {}")) assertNull(s, Picker.parse(s))
    }

    @Test fun `every example reads back as its own action`() {
        for (t in Tools.ALL) assertEquals(t.name, Picker.parse("${t.name} ${t.example.substringBefore(" or {")}")?.optString("name"))
        assertTrue(Tools.ALL.all { t -> try { JSONObject(t.example.substringBefore(" or {")); true } catch (e: Exception) { false } })
    }

    @Test fun `a passing remark is never logged`() {
        assertNull(vet("log_mood {\"score\": 2, \"word\": \"tired\"}", "I'm so tired"))
        assertNull(vet("habit_done {\"name\": \"stretch\"}", "did I do my stretching today?"))
        assertNull(vet("log_workout {\"kind\": \"rowing\", \"minutes\": 0}", "I skipped training again"))
        assertNull(vet("add_habit {\"name\": \"rowing\"}", "I've been thinking about rowing"))
        assertNull(vet("log_water {\"glasses\": 0}", "I haven’t had any water today"))
        assertNull(vet("remember {\"text\": \"likes tea\"}", "I like tea"))
        assertNull(vet("grade_card {\"result\": \"right\"}", "that's right"))
        assertNull(vet("log_bench {\"project\": \"ring\", \"minutes\": 0, \"done\": \"sold\"}", "I sold my first ring today!"))
        assertNull(vet("add_todo {\"text\": \"celebrate selling first ring\"}", "I sold my first ring today!"))
        assertNotNull(vet("add_todo {\"text\": \"polish the ring\"}", "I need to get the ring polished today"))
        assertNotNull(vet("log_bench {\"project\": \"ring\", \"minutes\": 60}", "an hour on the ring, soldered the band"))
    }

    @Test fun `amounts come from their words`() {
        assertEquals(5400, args("set_timer {\"minutes\": 30}", "timer for an hour and a half").getInt("seconds"))
        assertFalse("no length said, so Leaf will ask", args("set_timer {\"minutes\": 10}", "set a timer").has("seconds"))
        assertFalse(args("log_workout {\"kind\": \"rowing\", \"minutes\": 30}", "I went rowing").has("minutes"))
        assertEquals(2.0, args("log_water {\"glasses\": 3}", "drank two glasses").getDouble("glasses"), 0.0)
        assertEquals(20, args("set_reminder {\"at\": \"12:20\", \"text\": \"oven\"}", "remind me in 20 minutes about the oven").getInt("minutes"))
        assertFalse(args("set_reminder {\"minutes\": 260, \"text\": \"bank\"}", "remind me at 5 to call the bank").has("minutes"))
        assertFalse(args("log_sets {\"move\": \"push\", \"reps\": \"10,9,8\"}", "did my push-ups").has("reps"))
        assertEquals("starting with \"had\" doesn't make it a question", 2.0, args("log_water {\"glasses\": 2}", "had two glasses of water").getDouble("glasses"), 0.0)
    }

    @Test fun `a note keeps what they said`() {
        assertEquals("ring size is R", args("remember {\"text\": \"ring size is R\"}", "remember my ring size is R").getString("text").removePrefix("my "))
        assertEquals("the gate code is 4471", args("remember {\"text\": \"gate code\"}", "remember that the gate code is 4471").getString("text"))
        assertEquals("Mum's birthday is 4 August", args("remember {\"text\": \"Birthday is 4 July\"}", "don't forget Mum's birthday is 4 August.").getString("text"))
    }

    @Test fun `only what's on a list is ticked off it`() {
        val lists = Picker.Around(lists = mapOf("shopping" to listOf("milk"), "workshop" to listOf("600 grit sandpaper")))
        assertEquals("the right list, whatever the model guessed", "workshop", args("list_tick {\"list\": \"shopping\", \"item\": \"sandpaper\"}", "got the sandpaper", lists).getString("list"))
        assertNull(vet("list_tick {\"list\": \"shopping\", \"item\": \"job\"}", "got the job!", lists))
        assertNull(vet("list_tick {\"list\": \"shopping\", \"item\": \"milk\"}", "forgot the milk", lists))
        assertNotNull(vet("list_add {\"list\": \"shopping\", \"items\": \"bread\"}", "we need bread", lists))
    }

    @Test fun `plain questions go straight to an answer`() {
        for (q in listOf("how did I sleep last night?", "what's an agate?", "So what did I do on Monday?", "why is quartz purple")) assertFalse(q, Picker.worthAsking(q, false))
        for (q in listOf("set a timer for 5 minutes", "can you remind me at 5 to call Jo", "had two glasses of water", "what's on the shopping list?", "I'm tired", "did my stretches")) assertTrue(q, Picker.worthAsking(q, false))
        assertTrue("it may be the answer to a study question", Picker.worthAsking("is it 7?", true))
    }

    @Test fun `an instruction on its own needs no more words`() {
        fun only(said: String, line: String) = Picker.onlyThat(said, Picker.parse(line)!!)
        assertTrue(only("set a timer for 5 minutes", "set_timer {}"))
        assertTrue(only("can you add milk to the shopping list?", "list_add {}"))
        assertFalse(only("log two glasses. How much is that today?", "log_water {}"))
        assertFalse("a hard day gets more than a receipt", only("mood is a 1", "log_mood {\"score\": 1}"))
    }

    @Test fun `the model sees what the choice depends on`() {
        val p = Picker.prompt("yes", Picker.Around(listOf("stretch"), listOf("Opal pendant"), mapOf("shopping" to listOf("milk")), "Hardness of quartz?" to "7", "quiz me" to "Hardness of quartz?"))
        for (s in listOf("Their habits: stretch", "Their workshop projects: Opal pendant", "Their lists: shopping: milk", "Hardness of quartz?", "\"yes\" ->")) assertTrue(s, s in p)
        assertEquals("\"hello\" ->", Picker.prompt("hello", Picker.Around()))
    }
}
