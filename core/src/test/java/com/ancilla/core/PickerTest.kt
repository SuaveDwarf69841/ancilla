package com.ancilla.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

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
        assertNull(vet("log_find {\"what\": \"ring\", \"note\": \"sold\"}", "I sold my first ring today!"))
        assertNotNull(vet("log_find {\"what\": \"chrysoprase\"}", "picked up a nice bit of chrysoprase near Kalgoorlie"))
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

    @Test fun `a guide moves on at a word`() {
        for (s in listOf("next", "Next.", "ok, next step", "done, what's next", "I'm done", "finished that", "what's next?", "keep going")) assertEquals(s, "next", Picker.guideWord(s))
        for (s in listOf("back", "go back one", "previous step")) assertEquals(s, "back", Picker.guideWord(s))
        for (s in listOf("repeat", "say that again", "repeat that please", "what was that?", "again")) assertEquals(s, "repeat", Picker.guideWord(s))
        for (s in listOf("what's next week look like", "my back hurts", "how fine is that wheel?", "I'm done with today", "remind me again tomorrow", "next Friday is the market")) assertNull(s, Picker.guideWord(s))
        assertNull(vet("guide_step {\"action\": \"next\"}", "next"))
        assertTrue(Picker.tools(Tools.ALL, Picker.Around()).none { it.name == "guide_step" || it.name == "grade_card" })
        assertTrue(Picker.worthAsking("how about you walk me through cutting a cabochon", false))
    }

    @Test fun `a question isn't an instruction`() {
        assertFalse(Picker.worthAsking("just tell me: what is the hardness of quartz on the Mohs scale?", false))
        assertTrue(Picker.worthAsking("remind me what to buy at 5", false))
        assertNull(vet("quiz_me {\"topic\": \"rocks\"}", "give me the hardness of quartz"))
        for (s in listOf("quiz me on rocks", "test me on my cards", "another one", "ask me something about gems")) assertNotNull(s, vet("quiz_me {\"topic\": \"\"}", s))
    }

    @Test fun `a step the model took for a habit or a list item is still that step`() {
        val on = Picker.Around(habits = listOf("stretch"), lists = mapOf("shopping" to listOf("milk")), steps = listOf("Sort the rough into cut and keep", "Photograph every finished piece"))
        fun got(line: String, said: String) = vet(line, said, on)?.optString("name")
        assertEquals("step_done", got("habit_done {\"name\": \"sorting the rough\"}", "done with sorting the rough"))
        assertEquals("step_done", got("list_tick {\"list\": \"photos\", \"item\": \"every finished piece\"}", "tick off the photos"))
        assertEquals("move_step", got("drop_habit {\"name\": \"Photograph every finished piece\"}", "the photos can wait"))
        assertEquals("habit_done", got("step_done {\"step\": \"stretch\"}", "did my stretches"))
        assertEquals("list_tick", got("step_done {\"step\": \"milk\"}", "got the milk"))
        assertEquals("drop_habit", got("drop_habit {\"name\": \"stretch\"}", "stop tracking my stretching"))
        assertNull(got("set_reminder {\"at\": \"today\", \"text\": \"call the dentist\"}", "I can't face the dentist call today"))
        assertEquals("set_reminder", got("set_reminder {\"at\": \"16:00\", \"text\": \"call the bank\"}", "at 4"))
    }

    @Test fun `names come from their words, not the examples`() {
        val on = Picker.Around(projects = listOf("Opal pendant", "Garnet ring"))
        val said = "spent an hour on the opal pendant, soldered the bail"
        assertEquals("Opal pendant", args("log_bench {\"project\": \"toy boat\", \"minutes\": 60}", said, on).getString("project"))
        assertEquals("opal pendant", args("log_bench {\"project\": \"opal pendant\", \"minutes\": 60}", said, on).getString("project"))
        assertFalse("so Leaf asks which", args("log_bench {\"project\": \"toy boat\", \"minutes\": 60}", "an hour at the bench", on).has("project"))
        assertEquals("open a market stall", args("add_goal {\"title\": \"open a stall\", \"level\": \"year\"}", "new goal for this year: open a market stall").getString("title"))
        assertEquals("save five thousand dollars", args("add_goal {\"title\": \"save five thousand dollars\"}", "new goal for this year: save five thousand dollars").getString("title"))
        assertEquals("post the parcel", args("set_reminder {\"at\": \"15:00\", \"label\": \"post the parcel\"}", "don't let me forget to post the parcel at 3").getString("text"))
    }

    @Test fun `a note keeps what they said`() {
        assertEquals("ring size is R", args("remember {\"text\": \"ring size is R\"}", "remember my ring size is R").getString("text").removePrefix("my "))
        assertEquals("the gate code is 4471", args("remember {\"text\": \"gate code\"}", "remember that the gate code is 4471").getString("text"))
        assertEquals("Mum's birthday is 4 August", args("remember {\"text\": \"Birthday is 4 July\"}", "don't forget Mum's birthday is 4 August.").getString("text"))
    }

    @Test fun `a step is one they have, on the day they said`() {
        val day = LocalDate.of(2026, 12, 23)
        val steps = Picker.Around(steps = listOf("Ring the dentist", "Photograph every finished piece", "Sort the rough into cut and keep"))
        fun step(line: String, said: String) = Picker.parse(line)?.let { Picker.vet(it, said, steps, day) }?.getJSONObject("args")
        assertEquals("Ring the dentist", step("step_done {\"step\": \"dentist\"}", "rang the dentist")!!.getString("step"))
        assertNull(step("step_done {\"step\": \"ring the dentist\"}", "I haven't rung the dentist"))
        assertNull(step("step_done {\"step\": \"ring the dentist\"}", "sold a brooch to Dana's sister"))
        assertNull(step("step_done {\"step\": \"ring the dentist\"}", "sold my first ring today!"))
        assertNull(step("step_done {\"step\": \"ring the dentist\"}", "did I ring the dentist?"))
        assertEquals("asked by name, Leaf says it can't find it", "wash the car", step("step_done {\"step\": \"wash the car\"}", "tick off washing the car")!!.getString("step"))
        fun to(said: String, guess: String = "tomorrow") = step("move_step {\"step\": \"photograph every finished piece\", \"to\": \"$guess\"}", said)!!.getString("to")
        assertEquals("2026-12-25", to("move the photos to Friday"))
        assertEquals("2026-12-28", to("shift the photos from Friday to Monday"))
        assertEquals("2026-12-24", to("not today for the photos, tomorrow instead"))
        assertEquals("later", to("the photos can wait"))
        assertEquals("later", to("not today for the photos"))
        assertEquals("week", to("leave the photos till next week"))
        assertNull(step("move_step {\"step\": \"ring the dentist\", \"to\": \"tomorrow\"}", "I can't face the dentist call today"))
        assertEquals("2026-12-23", to("bring the photos forward to today"))
        assertEquals("no day said, so Leaf asks", "", to("move the photos step"))
        for (s in listOf("2026-12-25", "later", "week", "weekend")) assertTrue(s, StepPlan.dayFrom(s, day).second)
    }

    @Test fun `another app is only written to when it's named and takes that`() {
        val note = "app_write {\"app\": \"Daily Log\", \"action\": \"add_note\", \"details\": {\"text\": \"knee is sore\"}}"
        assertNotNull(vet(note, "add a note in daily log that my knee is sore"))
        assertNull(vet(note, "my knee is sore"))
        for (s in listOf("put it in Daily Log", "add to dailylog: slept badly")) assertTrue(s, Links.named(s, "Daily Log"))
        assertTrue(Links.named("add it to Rock & Gem", "Rock & Gem Guide") && Links.named("save the find in rock and gem", "Rock & Gem Guide"))
        assertFalse(Links.named("add solder to my workshop list", "Workshop"))
        assertTrue(Tools.offered(Tools.ALL, "").none { it.name == "app_write" })
        assertTrue(Picker.system(Tools.offered(Tools.ALL, "Daily Log: add_note (add a note)")).contains("only when they name the app. Only these: Daily Log: add_note (add a note)"))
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
