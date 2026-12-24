package com.seedling.leaf

import android.app.Activity
import android.content.ContentValues
import android.os.Bundle
import android.util.Log
import com.ancilla.body.BodyBrain
import com.ancilla.core.CoreBrain
import com.ancilla.core.Stats
import com.ancilla.knowledge.Courses
import com.ancilla.knowledge.KnowledgeBrain
import com.ancilla.knowledge.KnowledgeDb
import com.ancilla.knowledge.Packs
import com.ancilla.knowledge.Projects
import com.ancilla.memory.MemoryBrain
import com.ancilla.mind.Breaks
import com.ancilla.memory.MemoryDb
import com.ancilla.mind.MindBrain
import com.ancilla.mind.MindDb
import com.ancilla.mind.ScrollApps
import com.ancilla.seed.LeafDb
import com.ancilla.seed.Offers
import com.ancilla.seed.Policy
import com.ancilla.seed.SeedRuntime
import com.ancilla.seed.Seeds
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/** Debug builds only: made-up sample data for checking and photographing the screens. */
class DemoActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // "scroll" pretends they've been scrolling for half an hour, to check the scroll break.
        if (intent.getBooleanExtra("scroll", false)) { Thread { scrollBreak(); runOnUiThread { finish() } }.start(); return }
        // "scrolledAt" reads the phone's real usage as it stood at that moment, with Android's Settings counted as scrolling.
        intent.getLongExtra("scrolledAt", 0).takeIf { it > 0 }?.let { at ->
            Thread {
                val m = SeedRuntime.brain(this, Seeds.MIND) as MindBrain
                ScrollApps.choose(m, "com.android.settings", true)
                Log.i("LeafDemo", "scrolled for ${com.ancilla.mind.Habits.scrollMinutes(m, at)} min, listed: ${ScrollApps.list(m)}")
                runOnUiThread { finish() }
            }.start()
            return
        }
        // "away" pretends the last training was that many days ago. 0 puts the real days back.
        intent.getIntExtra("away", -1).takeIf { it >= 0 }?.let { n -> away(n); finish(); return }
        // "slept" changes last night's hours, to see a rest day.
        intent.getFloatExtra("slept", 0f).takeIf { it > 0 }?.let { h ->
            BodyBrain::class.java.getDeclaredMethod("save", String::class.java, Map::class.java).apply { isAccessible = true }
                .invoke(SeedRuntime.brain(this, Seeds.BODY), LocalDate.now().toString(), mapOf("sleep_h" to h.toDouble()))
            finish(); return
        }
        Thread {
            // "fresh" wakes the parts and adds nothing, like someone's first day.
            for (step in if (intent.getBooleanExtra("fresh", false)) listOf(::core) else listOf(::core, ::body, ::mind, ::knowledge, ::memory, ::beats)) {
                try { step() } catch (e: Throwable) { Log.e("LeafDemo", "seeding ${step.name} failed", e) }
            }
            Log.i("LeafDemo", "seeded")
            runOnUiThread { finish() }
        }.start()
    }

    private fun away(days: Int) {
        val s = SeedRuntime.brain(this, Seeds.BODY).store
        for (k in listOf("prog:days", "prog:done", "prog:done:push")) {
            if (s.get("demo:$k") == null) s.put("demo:$k", s.get(k) ?: "")
            s.put(k, if (days == 0) s.get("demo:$k") ?: "" else if (k == "prog:days") (0..3).joinToString(",") { LocalDate.now().minusDays(days + it * 2L).toString() } else "")
        }
        Log.i("LeafDemo", "away for $days days")
    }

    private fun scrollBreak() {
        Policy.setQuiet(this, 0, 0)
        SeedRuntime.brain(this, Seeds.BODY).store.put("winddown:on", "0")
        val m = SeedRuntime.brain(this, Seeds.MIND) as MindBrain
        Breaks.setOffering(m, true)
        val shown = runBlocking { Breaks.offer(m, 30) }
        Log.i("LeafDemo", "scroll break shown: $shown, record: ${Offers.past(this)}")
    }

    private fun <T> field(o: Any, name: String): T {
        val f = o.javaClass.getDeclaredField(name)
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        return f.get(o) as T
    }

    private fun core() {
        val c = SeedRuntime.brain(this, Seeds.CORE) as CoreBrain
        for (id in Seeds.ALL) SeedRuntime.brain(this, id).let { it.ensureBuiltins(); it.store.putNum("started", System.currentTimeMillis() - 14 * DAY) }
        c.store.put("setup:hidden", if (intent.getBooleanExtra("fresh", false)) "0" else "1")
        if (intent.getBooleanExtra("fresh", false)) return
        val year = c.db.addGoal(null, "year", "Cut and set my first faceted stone")
        val month = c.db.addGoal(year, "month", "Finish three practice cabochons")
        c.db.addGoal(month, "week", "Dop and preform the jasper blank", minutes = 40)
        c.db.addGoal(month, "day", "Sort the rough into cut and keep", com.ancilla.core.Goals.today(), 10)
        c.db.addGoal(null, "day", "Stretch for ten minutes", com.ancilla.core.Goals.today())
        c.db.addGoal(year, "month", "Facet one quartz at the club")
        // One that keeps moving on, and three weeks of steps finished in the late afternoon, never on a Sunday.
        val market = c.db.addGoal(null, "year", "Sell at three new markets")
        c.db.placeStep(c.db.addGoal(market, "week", "Photograph every finished piece"), null, 3)
        for (i in 1L..24L) LocalDate.now().minusDays(i).takeIf { it.dayOfWeek != java.time.DayOfWeek.SUNDAY && i % 2 == 0L }?.let { d ->
            val at = d.atTime(16, 30 + (i % 25).toInt()).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
            val id = c.db.addGoal(month, "week", listOf("Trim a practice stone", "Set up the polishing wheel", "Mark out two cabochons")[(i / 2 % 3).toInt()])
            c.db.writableDatabase.execSQL("UPDATE goals SET status = 'done', created = ?, done_at = ? WHERE id = ?", arrayOf<Any>(at - DAY, at, id))
        }
        c.db.lastTouched(c.db.addPerson("Sam", 14, "ask about the new job"), System.currentTimeMillis() - 16 * DAY)
        c.db.lastTouched(c.db.addPerson("Riley", 30, ""), System.currentTimeMillis() - 12 * DAY)
        c.db.addReview("decision", com.ancilla.core.Decision(0, 0, "Trim saw now, or keep using the club's until winter?", chose = "Buy the trim saw", choseAt = System.currentTimeMillis() - 20 * DAY).toText())
        // Older talks, so there is something to scroll back to.
        for (i in 1..30) {
            val at = System.currentTimeMillis() - (40 - i) * DAY
            for ((role, said) in listOf("user" to "Older question $i", "leaf" to "Older answer $i"))
                c.db.writableDatabase.execSQL("INSERT INTO chat (ts, role, text) VALUES (?, ?, ?)", arrayOf<Any>(at, role, said))
        }
        c.db.add("chat", "user", "How did I sleep this week?")
        c.db.add("chat", "leaf", "About **6.9 hours** a night, roughly half an hour under your need.\n\n- Tuesday was the short one at 5.6 h\n- Your two best nights both followed an early wind-down\n\nWant the wind-down nudge fifteen minutes earlier?")
        c.db.add("chat", "user", "Yes. And what should I train today?")
        c.db.add("chat", "leaf", "Done. For today, a normal session: you're rested enough, and your resting heart rate is where it usually sits. Pull-ups and rows would balance Monday's push work.")
        c.db.addReview("morning", "Good morning. You slept 7.2 hours, close to your need, so train as planned. Six cards are waiting, mostly rocks and gems. The one step on your ladder for today is sorting the rough.")
        c.store.put("journal:question", "What did you make or fix with your hands this week?")
        LeafDb.get(this).writableDatabase.insert("actions", null, ContentValues().apply {
            put("ts", System.currentTimeMillis()); put("part", Seeds.CORE); put("tool", "set_alarm")
            put("args", JSONObject().put("hour", 6).put("minute", 30).put("label", "Early market").toString())
            put("summary", "set alarm hour: 6, minute: 30, label: Early market"); put("status", "waiting")
        })
        c.journal("Applied Body → Body: windDownMin → 60 — On short nights you've been falling asleep late. (on trial for 3 days)")
        c.journal("Kept Body: windDownMin → 60 — score 0.71 → 0.80, from your feedback")
        c.journal("Kept Knowledge: new skill watch:garnet — score 0.50 → 0.50")
        c.journal("Rolled back Memory: spreadDecay → 0.6 — score fell 0.62 → 0.55")
        c.journal("Declined Mind → Knowledge: new skill watch:bench (council voted 2 of 5)")
        com.ancilla.core.Lists.addItems(c.store, "workshop", "600 grit paper, flux and a new felt wheel")
        com.ancilla.core.Lists.tickItem(c.store, "workshop", "flux")
        com.ancilla.core.Lists.addItems(c.store, "shopping", "oats, eggs, coffee")
        c.store.put("trial:${Seeds.CORE}", JSONObject().put("desc", "add playbook line \"Lead with the answer.\"").put("start", System.currentTimeMillis()).toString())
        for (good in listOf(true, true, false)) com.ancilla.seed.Feedback.record(this, Seeds.BODY, "nudge", "demo", good)
        for ((k, n) in listOf("rest" to 40, "focus" to 26, "fieldcraft" to 12, "craft" to 55, "trade" to 8)) repeat(n) { Stats.award(this, k, 1.2, listOf("a steady session", "a checked result", "a finished step")[it % 3]) }
    }

    private fun body() {
        val b = SeedRuntime.brain(this, Seeds.BODY) as BodyBrain
        val save = BodyBrain::class.java.getDeclaredMethod("save", String::class.java, Map::class.java).apply { isAccessible = true }
        val sleep = listOf(7.2, 7.6, 6.4, 5.6, 7.1, 6.8, 7.9, 7.0, 6.6, 7.4, 6.9, 7.3, 6.1, 7.5)
        for (i in 0..13) save.invoke(b, LocalDate.now().minusDays(i.toLong()).toString(), mapOf(
            "sleep_h" to sleep[i], "steps" to (if (i == 0) 6240.0 else 7000.0 + (i * 733) % 5200), "rhr" to 56.0 + (i * 3) % 5,
            "hr_avg" to 72.0 + i % 4, "exercise_min" to listOf(35.0, 0.0, 50.0, 20.0)[i % 4], "kcal" to 2100.0 + i * 20, "protein_g" to 118.0 + i))
        b.store.put("hcState", "ok"); b.store.put("bedtime", "22:15"); b.store.putNum("lastSync", System.currentTimeMillis() - 600_000)
        com.ancilla.body.Logs.add(b, "water", 5.0, "")
        for ((move, lv) in mapOf("push" to 3L, "pull" to 5L, "legs" to 2L, "core" to 1L)) b.store.putNum("prog:$move", lv)
        com.ancilla.body.Program.log(b, "push", listOf(12, 11, 10))
    }

    private fun mind() {
        val m = SeedRuntime.brain(this, Seeds.MIND) as MindBrain
        val moods = listOf(4, 4, 3, 2, 4, 5, 4, 3, 4, 3, 4, 5, 3, 4)
        for (i in 1..40) if (i < 14 || i % 6 != 0) m.putMetric(LocalDate.now().minusDays(i.toLong()).toString(), "mood", moods[i % 14].toDouble())
        m.logMood(4, "steady")
        m.store.put("wake", "06:20")
        fun days(vararg back: Long) = JSONArray(back.map { LocalDate.now().minusDays(it).toString() })
        m.store.put("routines", JSONArray()
            .put(JSONObject().put("name", "stretch").put("perWeek", 5).put("since", LocalDate.now().minusDays(50).toString()).put("done", days(0, 1, 3, 4, 7, 8, 10, 11, 14, 15, 17, 18, 21, 24, 25, 28, 31, 32, 35, 38, 42, 45)))
            .put(JSONObject().put("name", "read 20 minutes").put("perWeek", 3).put("since", LocalDate.now().minusDays(30).toString()).put("done", days(2, 5, 9, 12, 16, 19, 23, 26)))
            .put(JSONObject().put("name", "tidy the bench").put("perWeek", 1).put("since", LocalDate.now().minusDays(9).toString()).put("done", days(6))).toString())
        val db: MindDb = field(m, "db")
        for (t in listOf("On days after 7+ hours of sleep, your mood tends to be about a point higher.", "More steps tends to go with a better mood for you.")) {
            db.writableDatabase.insert("insights", null, ContentValues().apply { put("ts", System.currentTimeMillis() - DAY); put("rule", "demo"); put("text", t) })
        }
        val now = System.currentTimeMillis()
        for ((back, min) in listOf(1 to 50, 2 to 25, 4 to 90, 5 to 25, 9 to 50, 11 to 25)) db.writableDatabase.insert("focus", null, ContentValues().apply {
            put("id", now - back * DAY); put("start", now - back * DAY); put("minutes", min); put("topic", "faceting angles"); put("done", 1); put("actual", min)
        })
        db.writableDatabase.insert("focus", null, ContentValues().apply { put("id", now - 1); put("start", now - 60_000); put("minutes", 25); put("topic", "faceting angles"); put("done", 1); put("actual", 25) })
    }

    private fun knowledge() {
        val k = SeedRuntime.brain(this, Seeds.KNOWLEDGE) as KnowledgeBrain
        Packs.packs(this).forEach { Packs.addPack(this, k, it) }
        Packs.decks(this).take(3).forEach { Packs.addDeck(this, k, it) }
        val db: KnowledgeDb = field(k, "db")
        // Four weeks of answers: some facts still known after a week or more, some missed lately, some never asked.
        val now = System.currentTimeMillis()
        fun said(id: Long, vararg daysAgoAndGrade: Pair<Int, Int>) = daysAgoAndGrade.forEach { (d, g) ->
            db.writableDatabase.insert("reviews", null, ContentValues().apply { put("ts", now - d * DAY - 3_600_000L); put("card", id); put("grade", g) })
        }
        for (c in k.tutor.all(500)) when (c.id % 5) {
            0L -> said(c.id, 26 to 3, 23 to 3, 12 to 3)
            1L -> said(c.id, 20 to 3, 17 to 2, 4 to 4)
            2L -> said(c.id, 9 to 3, 6 to 3)
            3L -> if (c.id % 2 == 0L) said(c.id, 9 to 1, 5 to 3, 2 to 1) else said(c.id, 8 to 3, 1 to 1)
        }
        db.writableDatabase.execSQL("UPDATE cards SET reps = 3, stability = 12, difficulty = 5, last = $now - 4 * $DAY, due = $now + 9 * $DAY WHERE id % 5 != 4")
        db.writableDatabase.execSQL("UPDATE cards SET due = 0 WHERE id % 9 = 0")
        for (g in listOf("Sleep", "Rocks and gems (WA)")) Courses.follow(k, g)?.let { c -> c.lessons.take(2).forEach { Courses.finish(k, c, it) } }
        // The course and its cards on the phone's own word rules, which differ a little from the build machine's.
        for (g in Packs.packs(this)) Courses.course(k, g)!!.let { c ->
            val n = c.lessons.sumOf { Courses.asks(k, c, it).size }; val gaps = c.lessons.sumOf { com.ancilla.knowledge.Gaps.make(it).size }
            Log.i("LeafDemo", "lessons in $g: ${c.lessons.size}, $n questions, $gaps gaps")
        }
        for (t in listOf("rocks", "setting a cabochon", "snakebite", "Spanish verbs")) Log.i("LeafDemo", "teach me $t: ${Courses.find(k, t)?.let { it.course.guide + " / " + it.lesson?.title }}")
        db.writableDatabase.insert("paths", null, ContentValues().apply {
            put("topic", "Faceting basics"); put("done", 2); put("created", System.currentTimeMillis())
            put("steps", JSONArray(listOf("Learn the parts of a cut stone", "Choose a forgiving first material", "Set the angles for quartz", "Cut a practice pavilion", "Polish and check meets")).toString())
        })
        Projects.add(k, "Jasper pendant", "Sand the back flat")
        k.store.put("bench", JSONArray(listOf(5 to 45, 3 to 90, 2 to 30, 0 to 40).map { (ago, min) ->
            JSONObject().put("p", "Jasper pendant").put("min", min).put("done", "sanding").put("day", LocalDate.now().minusDays(ago.toLong()).toString())
        }).toString())
    }

    private fun memory() {
        val m = SeedRuntime.brain(this, Seeds.MEMORY) as MemoryBrain
        for (t in listOf(
            "Jasper blank from the creek trip has a crack near the edge, cut around it",
            "Creek trip: found banded jasper and one piece of prase near the bend",
            "Polishing jasper: cerium oxide on felt worked better than tin oxide",
            "Remember: allergic to penicillin", "Felt wheel needs replacing before the next polishing session",
            "Pull-ups feel stronger after two rest days", "Slept badly after coffee at 4 pm",
            "Coffee after lunch keeps me up, stop by noon", "Rest days help more than extra sets for pull-ups",
            "Sam starts a new job in January", "Market stall idea: small jasper pendants under forty dollars",
            "Pendant bails: silver tube works best for small stones", "Silver tube order arrives Thursday",
            "Prase and jasper both show conchoidal fracture", "Early market means bed by ten the night before",
        )) m.remember("note", t, if (t.startsWith("Remember")) 0.9 else 0.5, "You")
        for ((kind, t) in listOf("insight" to "Sleep runs shorter on days with coffee after lunch", "body" to "Slept 7.2 hours, resting heart rate 52",
            "find" to "Banded jasper confirmed at the creek bend", "knowledge" to "Jasper is a fine-grained quartz, hardness 6.5 to 7")) m.remember(kind, t, 0.5, "Leaf")
        for ((ago, t) in listOf(3L to "What did you learn today, even something small?\nThat a dull blade wanders. Changed it and the next slab came off flat.",
            8L to "Journal\nQuiet day. Walked down to the river before breakfast and watched the pelicans."))
            m.remember("journal", t, 0.6, "You", System.currentTimeMillis() - ago * DAY)
        m.remember("journal", "Who made your day better, and did they know?\nRiley, who drove across town with a spare belt.", 0.6, "You",
            LocalDate.now().minusMonths(1).atTime(20, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli())
        m.query("jasper polishing", 5); m.query("sleep and coffee", 5)

        // Searches against the real database: by day, newest first, other word forms, a long memory's last words, nothing to find.
        val db: MemoryDb = field(m, "db")
        val long = m.remember("note", (1..60).joinToString(" ") { "filler" + ('a' + it / 26) + ('a' + it % 26) } + " tourmaline", 0.2, "You")
        val old = m.remember("find", "Found a nugget while detecting near Coolgardie", 0.4, "You")
        db.writableDatabase.execSQL("UPDATE nodes SET created = created - ${DAY} WHERE id = $old")
        fun check(q: String, want: Long?) = m.query(q, 5, dryRun = true).map { it.id }.let { got ->
            if (got.firstOrNull() == want) Log.i("LeafDemo", "search ok: $q") else Log.e("LeafDemo", "SEARCH WRONG: $q gave $got, wanted $want")
        }
        check("What did I do yesterday?", old); check("When did I last go prospecting?", old); check("any nuggets?", old)
        check("tourmaline", long); check("What did I say about sourdough?", null)
        m.forget(long); m.forget(old)
    }

    private fun beats() {
        val c = SeedRuntime.brain(this, Seeds.CORE) as CoreBrain
        for (id in Seeds.ALL) if (id != Seeds.CORE) {
            val b = SeedRuntime.brain(this, id)
            b.store.putNum("lastTick", System.currentTimeMillis() - 5 * 60_000)
            c.store.put("hb:$id", SeedRuntime.statusPayload(b).put("receivedAt", System.currentTimeMillis()).toString())
        }
        c.store.putNum("lastTick", System.currentTimeMillis() - 5 * 60_000)
    }

    private companion object { const val DAY = 86_400_000L }
}
