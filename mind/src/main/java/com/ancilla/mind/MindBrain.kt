package com.ancilla.mind

import android.content.ContentValues
import android.content.Context
import net.zetetic.database.sqlcipher.SQLiteDatabase
import com.ancilla.seed.SecureDb
import com.ancilla.seed.Bus
import com.ancilla.seed.Gene
import com.ancilla.seed.Metrics
import com.ancilla.seed.Msg
import com.ancilla.seed.Policy
import com.ancilla.seed.Proposals
import com.ancilla.seed.SeedBrain
import com.ancilla.seed.SeedMessage
import com.ancilla.seed.SeedRuntime
import com.ancilla.seed.Seeds
import com.ancilla.seed.SkillDef
import com.ancilla.seed.Text
import com.ancilla.seed.Topics
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs

class MindDb(ctx: Context) : SecureDb(ctx, "mind.db", 2) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE notes (id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER NOT NULL, date TEXT NOT NULL, text TEXT NOT NULL)")
        db.execSQL("CREATE TABLE mood (date TEXT PRIMARY KEY, score INTEGER NOT NULL, word TEXT, ts INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE metrics (date TEXT NOT NULL, key TEXT NOT NULL, value REAL NOT NULL, PRIMARY KEY (date, key))")
        db.execSQL("CREATE TABLE places (ts INTEGER NOT NULL, date TEXT NOT NULL, hour INTEGER NOT NULL, cell TEXT NOT NULL)")
        db.execSQL("CREATE INDEX idx_places_date ON places(date)")
        db.execSQL("CREATE TABLE insights (id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER NOT NULL, rule TEXT NOT NULL, text TEXT NOT NULL)")
        v2(db)
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) v2(db)
    }
    private fun v2(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE focus (id INTEGER PRIMARY KEY, start INTEGER NOT NULL, minutes INTEGER NOT NULL, topic TEXT NOT NULL DEFAULT '', " +
            "done INTEGER NOT NULL DEFAULT 0, actual INTEGER NOT NULL DEFAULT 0)")
    }
}

/**
 * Mind: your curiosities, moods and habits. It keeps a daily timeline of metrics
 * (its own, plus Body's) and runs "rules" — skills that look for relationships,
 * like "does more sleep go with a better mood for you?". New rules can be grown
 * by Mind itself or proposed by its siblings; rules that never find anything fade away.
 */
class MindBrain(ctx: Context) : SeedBrain(ctx) {
    override val displayName = "Mind"

    override val genes = listOf(
        Gene("minR", 0.4, 0.25, 0.8),         // how strong a relationship must be to mention it
        Gene("windowDays", 30.0, 14.0, 90.0), // how far back to look for relationships
        Gene("scrollMinutes", 25.0, 15.0, 60.0), // unbroken social scrolling before a gentle interruption
    )

    internal val db = MindDb(ctx)
    private val zone: ZoneId get() = ZoneId.systemDefault()

    companion object {
        /** "Focus this week: 180 minutes, up from 120." */
        fun focusWeekLine(thisWeek: Int, lastWeek: Int): String = "Focus this week: $thisWeek minutes" + when {
            lastWeek == 0 || thisWeek == 0 -> "."
            thisWeek >= lastWeek * 1.15 -> ", up from $lastWeek."
            thisWeek <= lastWeek * 0.85 -> ", down from $lastWeek."
            else -> ", about the same as last week."
        }
        /** "Mood this week: 3.6 out of 5 over 5 days, up from 3.1." Needs 3 logged days. */
        fun moodWeekLine(thisWeek: List<Double>, lastWeek: List<Double>): String? {
            if (thisWeek.size < 3) return null
            val now = thisWeek.average()
            val f = { d: Double -> String.format(java.util.Locale.ROOT, "%.1f", d) }
            val head = "Mood this week: ${f(now)} out of 5 over ${thisWeek.size} days"
            if (lastWeek.size < 3) return "$head."
            val was = lastWeek.average()
            return head + when {
                now - was >= 0.3 -> ", up from ${f(was)}."
                was - now >= 0.3 -> ", down from ${f(was)}."
                else -> ", about the same as last week."
            }
        }
        /** "Screen time this week: 2 h 10 min a day, down from 2 h 45 min." Needs 3 days. */
        fun screenWeekLine(thisWeek: List<Double>, lastWeek: List<Double>): String? {
            if (thisWeek.size < 3) return null
            val hm = { m: Double -> hm(Math.round(m).toInt()) }
            val now = thisWeek.average()
            val head = "Screen time this week: ${hm(now)} a day"
            if (lastWeek.size < 3) return "$head."
            val was = lastWeek.average()
            return head + when {
                now <= was * 0.9 -> ", down from ${hm(was)}."
                now >= was * 1.1 -> ", up from ${hm(was)}."
                else -> ", about the same as last week."
            }
        }
        /** "Your mood tends to be best on Saturdays and lowest on Mondays." Needs 20 logged days, 2 of each weekday, and a 0.5 gap. */
        fun moodWeekdayLine(days: Map<LocalDate, Double>): String? {
            if (days.size < 20) return null
            val by = days.entries.groupBy { it.key.dayOfWeek }.mapValues { e -> e.value.map { it.value } }
            if (by.size < 7 || by.values.any { it.size < 2 }) return null
            val avg = by.mapValues { it.value.average() }
            val hi = avg.maxByOrNull { it.value }!!; val lo = avg.minByOrNull { it.value }!!
            if (hi.value - lo.value < 0.5) return null
            val name = { d: java.time.DayOfWeek -> d.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.ENGLISH) + "s" }
            return "Over the last two months your mood tends to be best on ${name(hi.key)} and lowest on ${name(lo.key)}."
        }
        /** "Focused for 95 minutes today, your most this week." Nothing on a day without focus. */
        fun focusTodayLine(today: Int, lastSix: List<Int>): String? {
            if (today <= 0) return null
            val best = lastSix.count { it > 0 } >= 2 && today > (lastSix.maxOrNull() ?: 0)
            return "Focused for ${hm(today)} today" + if (best) ", your most this week." else "."
        }
        /** "1 minute", "45 minutes", "1 h", "2 h 10 min". */
        fun hm(t: Int): String = when {
            t < 60 -> if (t == 1) "1 minute" else "$t minutes"
            t % 60 == 0 -> "${t / 60} h"
            else -> "${t / 60} h ${t % 60} min"
        }
        const val MIN_PAIRS = 7 // locked: never claim a pattern from less than a week of data
        val BODY_METRICS = setOf("sleep_h", "steps", "hr_avg", "rhr", "kcal", "protein_g", "exercise_min")
        private val KEY = Regex("^[a-z_]{2,30}$")
    }

    private fun rule(a: String, b: String = "mood", lag: Int = 0) =
        SkillDef("rule:$b~$a:$lag", "rule", JSONObject().put("a", a).put("b", b).put("lag", lag))

    override fun builtinSkills() = listOf(
        rule("sleep_h"), rule("steps"), rule("away_hours"), rule("social_min"), rule("screen_min"),
    )

    override fun validateSkill(type: String, spec: JSONObject): String? {
        if (type != "rule") return "Mind only grows 'rule' skills"
        val a = spec.optString("a")
        val b = spec.optString("b")
        if (!KEY.matches(a) || !KEY.matches(b) || a == b) return "rule needs two different metric names"
        if (spec.optInt("lag", -1) !in 0..2) return "lag must be 0, 1 or 2 days"
        return null
    }

    // ------------------------------------------------------------------ messages

    override suspend fun handle(msg: SeedMessage): JSONObject? {
        when (msg.type) {
            Msg.ACT -> return act(msg.payload.optString("tool"), msg.payload.optJSONObject("args") ?: JSONObject())
            Msg.BRIEF -> return JSONObject().put("lines", JSONArray(if (msg.payload.optString("kind") == "ask") Asked.lines(this, msg.payload) else briefLines(msg.payload.optString("kind"))))
        }
        if (msg.type != Msg.METRIC) return null
        if (msg.payload.has("app")) { onAppData(msg.payload); return SeedRuntime.ok() }
        val days = msg.payload.optJSONArray("days") ?: return null
        db.together {
            for (i in 0 until days.length()) {
                val d = days.optJSONObject(i) ?: continue
                val date = d.optString("date")
                val m = d.optJSONObject("metrics") ?: continue
                for (k in m.keys()) if (KEY.matches(k)) putMetric(date, k, m.optDouble(k))
            }
        }
        return SeedRuntime.ok()
    }

    // ------------------------------------------------------------------ records

    fun putMetric(date: String, key: String, value: Double) {
        if (value.isNaN()) return
        val cv = ContentValues().apply { put("date", date); put("key", key); put("value", value) }
        db.writableDatabase.insertWithOnConflict("metrics", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun metric(key: String, date: LocalDate): Double? =
        db.readableDatabase.rawQuery("SELECT value FROM metrics WHERE key = ? AND date = ?", arrayOf(key, date.toString())).use { c ->
            if (c.moveToFirst()) c.getDouble(0) else null
        }

    fun logMood(score: Int, word: String) {
        val today = LocalDate.now(zone).toString()
        val cv = ContentValues().apply {
            put("date", today); put("score", score.coerceIn(1, 5)); put("word", word.take(60)); put("ts", System.currentTimeMillis())
        }
        db.writableDatabase.insertWithOnConflict("mood", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        putMetric(today, "mood", score.toDouble())
        val text = "Mood $score/5" + if (word.isNotBlank()) ": $word" else ""
        Bus.send(ctx, Seeds.MEMORY, Msg.STORE, JSONObject().put("kind", "mood").put("text", text).put("importance", 0.3))
    }

    fun addNote(text: String) {
        val now = System.currentTimeMillis()
        val cv = ContentValues().apply { put("ts", now); put("date", LocalDate.now(zone).toString()); put("text", text) }
        db.writableDatabase.insert("notes", null, cv)
        val important = text.trim().lowercase().let { it.startsWith("remember") || it.contains("important") }
        Bus.send(
            ctx, Seeds.MEMORY, Msg.STORE,
            JSONObject().put("kind", "note").put("text", text).put("importance", if (important) 0.9 else 0.5)
        )
    }

    fun todayMood(): Pair<Int, String>? =
        db.readableDatabase.rawQuery("SELECT score, word FROM mood WHERE date = ?", arrayOf(LocalDate.now(zone).toString())).use { c ->
            if (c.moveToFirst()) c.getInt(0) to (c.getString(1) ?: "") else null
        }

    /** "4/5 (calm)", or null if no mood was logged that day. */
    fun moodOn(date: LocalDate): String? =
        db.readableDatabase.rawQuery("SELECT score, word FROM mood WHERE date = ?", arrayOf(date.toString())).use { c ->
            if (c.moveToFirst()) "${c.getInt(0)}/5" + (c.getString(1)?.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: "") else null
        }

    fun recentInsights(n: Int): List<Pair<Long, String>> =
        db.readableDatabase.rawQuery("SELECT ts, text FROM insights ORDER BY id DESC LIMIT ?", arrayOf(n.toString())).use { c ->
            val out = ArrayList<Pair<Long, String>>()
            while (c.moveToNext()) out.add(c.getLong(0) to c.getString(1))
            out
        }

    // ------------------------------------------------------------------ ticking

    override suspend fun tick() {
        val now = System.currentTimeMillis()
        val nowDate = LocalDate.now(zone)
        val place = if (Policy.allowed(ctx, Seeds.MIND, Policy.LOCATION)) Senses.currentCell(ctx) else null
        place?.let { cell ->
            val hour = java.time.LocalTime.now(zone).hour
            val cv = ContentValues().apply { put("ts", now); put("date", nowDate.toString()); put("hour", hour); put("cell", cell) }
            db.writableDatabase.insert("places", null, cv)
        }
        db.together { derive(nowDate) }
        // Yesterday is finished, so it only needs one last look.
        val yesterday = nowDate.minusDays(1)
        if (store.get("derived") != yesterday.toString()) {
            db.together { derive(yesterday) }
            store.put("derived", yesterday.toString())
        }
        db.writableDatabase.delete("places", "ts < ?", arrayOf((now - 120L * 86_400_000L).toString()))

        try { Breaks.check(this) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { journal("Scroll break problem: ${e.message}") }

        if (store.get("rulesDate") != nowDate.toString()) {
            store.put("rulesDate", nowDate.toString())
            evaluateRules(nowDate)
        }
    }

    private fun homeCell(): String? {
        val since = LocalDate.now(zone).minusDays(14).toString()
        val q = "SELECT cell, COUNT(*) c FROM places WHERE date >= ? AND hour <= 5 GROUP BY cell ORDER BY c DESC LIMIT 1"
        db.readableDatabase.rawQuery(q, arrayOf(since)).use { c -> if (c.moveToFirst()) return c.getString(0) }
        val q2 = "SELECT cell, COUNT(*) c FROM places WHERE date >= ? GROUP BY cell ORDER BY c DESC LIMIT 1"
        return db.readableDatabase.rawQuery(q2, arrayOf(since)).use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }

    /** Turn raw samples into daily metrics. away_hours is approximate (one sample ≈ one tick). */
    private fun derive(date: LocalDate) {
        val d = date.toString()
        val cells = db.readableDatabase.rawQuery("SELECT cell FROM places WHERE date = ?", arrayOf(d)).use { c ->
            val out = ArrayList<String>()
            while (c.moveToNext()) out.add(c.getString(0))
            out
        }
        if (cells.isNotEmpty()) {
            putMetric(d, "places", cells.distinct().size.toDouble())
            homeCell()?.let { home ->
                putMetric(d, "away_hours", cells.count { it != home } * SeedRuntime.TICK_MINUTES / 60.0)
            }
        }
        if (Policy.allowed(ctx, Seeds.MIND, Policy.USAGE)) Senses.usage(ctx, date)?.let { (screen, social) ->
            putMetric(d, "screen_min", screen)
            putMetric(d, "social_min", social)
        }
        val notes = db.readableDatabase.rawQuery("SELECT COUNT(*) FROM notes WHERE date = ?", arrayOf(d)).use { c ->
            if (c.moveToFirst()) c.getInt(0) else 0
        }
        putMetric(d, "notes", notes.toDouble())
    }

    private fun evaluateRules(today: LocalDate) {
        val minR = g("minR")
        val window = g("windowDays").toInt()
        for (s in skills.list("rule")) {
            val a = s.spec.optString("a")
            val b = s.spec.optString("b")
            val lag = s.spec.optInt("lag", 0)
            val xs = ArrayList<Double>()
            val ys = ArrayList<Double>()
            for (i in 1..window) {
                val d = today.minusDays(i.toLong())
                val vb = metric(b, d) ?: continue
                val va = metric(a, d.minusDays(lag.toLong())) ?: continue
                xs.add(va); ys.add(vb)
            }
            if (xs.size < MIN_PAIRS) continue
            val r = Text.pearson(xs, ys)
            val useful = abs(r) >= minR
            skills.recordUse(s.id, useful)
            store.putNum("r:${s.id}", r)
            if (!useful) continue

            val lastSaid = store.getLong("said:${s.id}")
            if (System.currentTimeMillis() - lastSaid < 7L * 86_400_000L) continue
            store.putNum("said:${s.id}", System.currentTimeMillis())

            val when_ = if (lag == 0) "on days with more ${Metrics.label(a)}" else "the day after more ${Metrics.label(a)}"
            val text = "Over the last ${xs.size} days, $when_, your ${Metrics.label(b)} tended to be " +
                (if (r > 0) "higher" else "lower") + ". A pattern, not proof."
            db.writableDatabase.insert("insights", null, ContentValues().apply {
                put("ts", System.currentTimeMillis()); put("rule", s.id); put("text", text)
            })
            journal(String.format("Noticed: %s (correlation %.2f)", text, r))
            Bus.send(ctx, Seeds.CORE, Msg.INSIGHT, JSONObject().put("text", "I noticed something. $text").put("key", s.id))
            Bus.send(ctx, Seeds.MEMORY, Msg.STORE, JSONObject().put("kind", "insight").put("text", text).put("importance", 0.6))
        }
    }

    // ------------------------------------------------------------------ self-knowledge

    override fun fitness(): Double {
        val tried = skills.list("rule").filter { it.uses >= 7 }
        if (tried.isEmpty()) return 0.5
        return tried.count { it.useful > 0 }.toDouble() / tried.size
    }

    override fun detail(): JSONObject = JSONObject()
        .put("wake", store.get("wake") ?: "")
        .put("focusToday", Focus.minutesOn(ctx, LocalDate.now(zone)))
        .put("focusEnd", Focus.active(ctx)?.optLong("end") ?: 0L)
        .put("mood", todayMood()?.first ?: 0)
        .put("habits", JSONArray(Routines.list(this).map { JSONObject().put("name", it.name).put("perWeek", it.perWeek).put("week", JSONArray(it.week)) }))

    override suspend fun overnight() {
        Habits.learnWakeTime(ctx)?.let {
            val t = String.format("%02d:%02d", it.hour, it.minute)
            if (store.get("wake") != t) journal("Your mornings usually start around $t.")
            store.put("wake", t)
        }
    }

    private fun act(tool: String, a: JSONObject): JSONObject? = when (tool) {
        "log_mood" -> {
            val score = a.optInt("score", 0)
            if (score !in 1..5) JSONObject().put("message", "Mood needs a score from 1 to 5.")
            else { logMood(score, a.optString("word")); JSONObject().put("message", "Logged mood $score/5.") }
        }
        "start_focus" -> JSONObject().put("message", Focus.start(ctx, a.optInt("minutes", 25), a.optString("topic")))
        "add_habit" -> JSONObject().put("message", Routines.add(this, a.optString("name"), a.optInt("per_week", 7)))
        "habit_done" -> JSONObject().put("message", Routines.done(this, a.optString("name")))
        "drop_habit" -> JSONObject().put("message", Routines.drop(this, a.optString("name")))
        else -> null
    }

    private fun briefLines(kind: String): List<String> {
        val out = ArrayList<String>()
        val today = LocalDate.now(zone)
        when (kind) {
            "morning" -> {
                metric("mood", today.minusDays(1))?.let { out.add("Yesterday's mood: ${it.toInt()}/5.") }
                metric("screen_min", today.minusDays(1))?.let { out.add("Screen time yesterday: ${Metrics.fmt("screen_min", it)}.") }
                Routines.morningLine(this)?.let { out.add(it) }
            }
            "evening" -> {
                val f = Focus.minutesOn(ctx, today)
                focusTodayLine(f, (1..6).map { Focus.minutesOn(ctx, today.minusDays(it.toLong())) })?.let { out.add(it) }
                Senses.usage(ctx, today)?.let { (screen, social) ->
                    out.add("Screen ${screen.toInt()} min today, ${social.toInt()} of it social.")
                }
                if (todayMood() == null) out.add("No mood logged today.")
                Routines.eveningLine(this)?.let { out.add(it) }
                Routines.streakLine(this)?.let { out.add(it) }
            }
            "review" -> {
                var f = 0
                for (i in 0..6) f += Focus.minutesOn(ctx, today.minusDays(i.toLong()))
                var prev = 0
                for (i in 7..13) prev += Focus.minutesOn(ctx, today.minusDays(i.toLong()))
                out.add(focusWeekLine(f, prev))
                moodWeekLine((0..6).mapNotNull { metric("mood", today.minusDays(it.toLong())) },
                    (7..13).mapNotNull { metric("mood", today.minusDays(it.toLong())) })?.let { out.add(it) }
                if (today.dayOfMonth <= 7) moodWeekdayLine((0..59).mapNotNull { i -> val d = today.minusDays(i.toLong()); metric("mood", d)?.let { d to it } }.toMap())?.let { out.add(it) }
                screenWeekLine((1..7).mapNotNull { metric("screen_min", today.minusDays(it.toLong())) },
                    (8..14).mapNotNull { metric("screen_min", today.minusDays(it.toLong())) })?.let { out.add(it) }
                recentInsights(1).firstOrNull()?.let { out.add("Pattern: ${it.second}") }
                out.addAll(Routines.weekLines(this))
                Breaks.weekLine(this)?.let { out.add(it) }
            }
        }
        return out
    }

    /** Numbers your apps share (Daily Log's mood, habits, journal counts) join Mind's timeline. */
    private fun onAppData(p: JSONObject) {
        val app = p.optString("app")
        if (p.optBoolean("forget")) {
            db.writableDatabase.delete("metrics", "substr(key, 1, ?) = ?", arrayOf((app.length + 1).toString(), "${app}_"))
            return
        }
        val data = p.optJSONObject("data") ?: return
        val today = p.optString("day").takeIf { it.isNotBlank() } ?: return // the day the figures date from
        for (k in data.keys()) {
            val v = data.opt(k)
            if (v is Number) {
                val key = "${app}_$k".lowercase().replace(Regex("[^a-z_]"), "_").take(30)
                if (KEY.matches(key)) putMetric(today, key, v.toDouble())
            }
        }
    }

    fun playbookLine(topic: String): String? =
        com.ancilla.seed.Playbook.lines(this)
            .firstOrNull { it.lowercase().startsWith("$topic:") }?.substringAfter(':')?.trim()?.takeIf { it.isNotBlank() }

    override fun starterPlaybook() = listOf(
        "interrupt: You've been scrolling for about {min} minutes. Still choosing this, or drifting?",
        "Point at patterns, never diagnose. Say 'tends to', not 'causes'.",
        "Back off when a nudge is ignored twice in a row.",
        "Suggest a focus block when they say they're stuck or putting something off.",
        "Notice good days as well as bad ones.",
    )

    override fun summary(): String {
        val sb = StringBuilder()
        todayMood()?.let { (s, w) -> sb.append("Mood today: $s/5").append(if (w.isNotBlank()) " ($w)" else "").append(". ") }
        val y = LocalDate.now(zone).minusDays(1)
        val parts = listOf("places", "away_hours", "screen_min", "social_min")
            .mapNotNull { k -> metric(k, y)?.let { "${Metrics.label(k)} ${Metrics.fmt(k, it)}" } }
        if (parts.isNotEmpty()) sb.append("Yesterday: ").append(parts.joinToString(", ")).append(". ")
        recentInsights(1).firstOrNull()?.let { sb.append("Latest pattern: ").append(it.second).append(" ") }
        Routines.summary(this)?.let { sb.append(it) }
        return sb.toString().trim().ifBlank { "Nothing observed yet." }
    }

    // ------------------------------------------------------------------ growth

    override suspend fun reflect(): List<JSONObject> {
        val out = mutableListOf<JSONObject>()

        // 1. Strong mood relationships → Body grows an alert for that metric.
        for (s in skills.list("rule")) {
            val a = s.spec.optString("a")
            if (s.spec.optString("b") != "mood" || a !in BODY_METRICS) continue
            val r = store.getDouble("r:${s.id}", 0.0)
            if (abs(r) < g("minR")) continue
            val dir = if (r > 0) "low" else "high"
            proposeOnce(
                "alert:$a:$dir",
                Proposals.skill(
                    Seeds.BODY,
                    SkillDef("alert:$a:$dir", "alert", JSONObject().put("metric", a).put("direction", dir)),
                    "Your ${Metrics.label(a)} seems linked to your mood, so an unusually $dir value is worth flagging."
                ),
                out
            )
        }

        // 2. Any metric without a rule yet → Mind grows a rule for it.
        val withRule = skills.list("rule", activeOnly = false).map { it.spec.optString("a") }.toSet()
        val keys = db.readableDatabase.rawQuery("SELECT DISTINCT key FROM metrics", arrayOf<String>()).use { c ->
            val o = ArrayList<String>()
            while (c.moveToNext()) o.add(c.getString(0))
            o
        }
        for (k in keys) {
            if (k == "mood" || k in withRule) continue
            proposeOnce("rule:mood~$k", Proposals.skill(Seeds.MIND, rule(k), "New data stream '${Metrics.label(k)}' — see if it relates to your mood."), out)
        }

        // 3. Curiosities you keep writing about → Knowledge watches them.
        val since = System.currentTimeMillis() - 14L * 86_400_000L
        val recentNotes = db.readableDatabase.rawQuery("SELECT date, text FROM notes WHERE ts > ?", arrayOf(since.toString())).use { c ->
            val o = ArrayList<Pair<String, String>>()
            while (c.moveToNext()) o.add(c.getString(0) to c.getString(1))
            o
        }
        for (t in Topics.pick(recentNotes).take(2)) {
            proposeOnce(
                "watch:${t.word}",
                Proposals.skill(Seeds.KNOWLEDGE, SkillDef("watch:${t.word}", "watch", JSONObject().put("topic", t.word)),
                    "You wrote about '${t.word}' on ${t.days} different days in the last two weeks."),
                out
            )
        }

        // 4. Things you asked to remember → Memory guards those words forever.
        for ((_, n) in recentNotes) {
            val low = n.trim().lowercase()
            if (!(low.startsWith("remember") || low.contains("important"))) continue
            for (term in Text.terms(n).filter { Text.watchable(it) }.take(2)) {
                proposeOnce(
                    "guard:$term",
                    Proposals.skill(Seeds.MEMORY, SkillDef("guard:$term", "guard", JSONObject().put("word", term)),
                        "You marked a note about '$term' as important."),
                    out
                )
            }
        }

        // 5. Tune itself: if many rules have been tried and none found anything, listen more closely.
        val tried = skills.list("rule").filter { it.uses >= 14 }
        if (tried.size >= 4 && tried.none { it.useful > 0 }) {
            genome.nudge("minR", -0.05)?.let {
                out.add(Proposals.param(Seeds.MIND, "minR", it, "No patterns found in ${tried.size} rules; look for subtler ones."))
            }
        }
        return out
    }
}
