package com.ancilla.body

import android.content.ContentValues
import android.content.Context
import net.zetetic.database.sqlcipher.SQLiteDatabase
import com.ancilla.seed.SecureDb
import androidx.health.connect.client.HealthConnectClient
import com.ancilla.seed.Bus
import com.ancilla.seed.Gene
import com.ancilla.seed.Metrics
import com.ancilla.seed.Msg
import com.ancilla.seed.Proposals
import com.ancilla.seed.SeedBrain
import com.ancilla.seed.Seeds
import com.ancilla.seed.SkillDef
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.sqrt

class BodyDb(ctx: Context) : SecureDb(ctx, "body.db", 2) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE days (date TEXT NOT NULL, key TEXT NOT NULL, value REAL NOT NULL, PRIMARY KEY (date, key))")
        v2(db)
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) v2(db)
    }
    private fun v2(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE log (ts INTEGER NOT NULL, date TEXT NOT NULL, kind TEXT NOT NULL, amount REAL NOT NULL, note TEXT NOT NULL DEFAULT '')")
    }
}

/**
 * Body: sleep, steps, heart rate, food and exercise, read from Health Connect.
 * Shares daily metrics with Mind, daily summaries with Memory, and tells Core
 * when something is unusual for *you* (alert skills).
 */
class BodyBrain(ctx: Context) : SeedBrain(ctx) {
    override val displayName = "Body"

    override val genes = listOf(
        Gene("lookbackDays", 7.0, 3.0, 30.0),
        Gene("alertK", 1.5, 1.0, 3.0), // how many standard deviations from your normal counts as unusual
        Gene("windDownMin", 45.0, 20.0, 90.0), // how long before bed the wind-down nudge comes
        Gene("waterGlasses", 8.0, 4.0, 14.0), // glasses a day on rest days; training days add two
    )

    private val db = BodyDb(ctx)
    val coach by lazy { Coach(this) }
    internal fun dbw() = db.writableDatabase
    internal fun dbr() = db.readableDatabase

    fun historyOf(key: String, from: LocalDate, to: LocalDate) = history(key, from, to)

    /** Your sleep need: what you set, else 7.5 h. */
    fun windDownMinutesNow(): Int = g("windDownMin").toInt()
    fun sleepNeed(): Double = store.getDouble("sleepNeed", 7.5)

    fun recentWorkoutMinutes(days: Int): Int {
        val today = LocalDate.now()
        var m = 0.0
        for (i in 0 until days) {
            val d = today.minusDays(i.toLong())
            m += maxOf(day(d.toString())["exercise_min"] ?: 0.0, Logs.total(this, "workout", d))
        }
        return m.toInt()
    }

    fun playbookLine(topic: String): String? =
        com.ancilla.seed.Playbook.lines(this).firstOrNull { it.lowercase().startsWith("$topic:") }
            ?.substringAfter(':')?.trim()?.takeIf { it.isNotBlank() }

    override fun starterPlaybook() = listOf(
        "hard: A good day to push: intervals, a heavy lift, or a long session.",
        "normal: A normal session. Train as planned and keep an eye on how it feels.",
        "easy: Keep it easy today: a walk, mobility, or light technique work.",
        "rest: Rest day. Sleep and food will do more for you than training today.",
        "winddown: Bed at {bed}. Time to start winding down: screens dimmer, lights lower.",
        "After a night under 6 hours, never suggest a hard session.",
        "Compare with their own normal, never with population averages.",
    )

    override suspend fun handle(msg: com.ancilla.seed.SeedMessage): JSONObject? {
        val p = msg.payload
        return when (msg.type) {
            Msg.ACT -> {
                val a = p.optJSONObject("args") ?: JSONObject()
                when (p.optString("tool")) {
                    "log_water" -> {
                        val g = a.optDouble("glasses", 1.0).takeIf { !it.isNaN() && it > 0 && it <= 20 } ?: 1.0
                        Logs.add(this, "water", g, "")
                        val t = Logs.total(this, "water", LocalDate.now())
                        JSONObject().put("message", "Logged ${fmtNum(g)} glass${if (g == 1.0) "" else "es"} of water (${fmtNum(t)} today).")
                    }
                    "log_workout" -> {
                        val m = a.optDouble("minutes", 0.0).takeIf { !it.isNaN() && it > 0 && it <= 600 }
                            ?: return JSONObject().put("message", "How many minutes was it?")
                        val kind = a.optString("kind").ifBlank { "workout" }
                        Logs.add(this, "workout", m, (kind + " " + a.optString("note")).trim())
                        Bus.send(ctx, Seeds.MEMORY, Msg.STORE, JSONObject().put("kind", "body")
                            .put("text", "Workout: ${fmtNum(m)} min $kind. ${a.optString("note")}".trim()).put("importance", 0.3))
                        JSONObject().put("message", "Logged ${fmtNum(m)} minutes of $kind.")
                    }
                    "log_sets" -> {
                        val reps = Regex("\\d+").findAll(a.optString("reps")).map { it.value.toInt() }.toList()
                        val doing = Program.doing(this, a.optString("move")) // before logging, which can move them up a rung
                        JSONObject().put("message", Program.log(this, a.optString("move"), reps)).put("exercise", doing ?: "")
                    }
                    "set_level" -> JSONObject().put("message", Program.setLevel(this, a.optString("move"), a.optString("exercise")))
                    else -> null
                }
            }
            Msg.BRIEF -> JSONObject().put("lines", JSONArray(if (p.optString("kind") == "ask") Asked.lines(this, p) else briefLines(p.optString("kind"))))
            Msg.OFFER -> coach.offers()
            Msg.METRIC -> { onAppData(p); null }
            else -> null
        }
    }

    private fun fmtNum(d: Double) = if (d == d.toLong().toDouble()) d.toLong().toString() else String.format(java.util.Locale.ROOT, "%.1f", d)

    private fun briefLines(kind: String): List<String> {
        val out = ArrayList<String>()
        val today = LocalDate.now()
        when (kind) {
            "morning" -> {
                day(today.toString())["sleep_h"]?.let { out.add("Slept ${Metrics.fmt("sleep_h", it)}.") }
                coach.readiness()?.let { out.add("Readiness ${it.score}/100 (${it.why}). ${it.plan}") }
                out.add(Program.today(this) ?: Mobility.line())
                WindDown.caffeineLine(this)?.let { out.add(it) }
            }
            "evening" -> {
                Steps.eveningLine(day(today.toString())["steps"], Steps.target(this))?.let { out.add(it) }
                val w = Logs.total(this, "water", today)
                Fuel.waterLine(w, g("waterGlasses"))?.let { out.add(it) }
                out.add("Bed tonight: ${coach.bedtime()} (wind-down ${coach.windDownMinutes()} min before).")
                WindDown.eveningLine(this)?.let { out.add(it) }
                Program.eveningLine(this)?.let { out.add(it) }
                SleepDebt.line((0..2).mapNotNull { day(today.minusDays(it.toLong()).toString())["sleep_h"] },
                    SleepDebt.need((3..30).mapNotNull { day(today.minusDays(it.toLong()).toString())["sleep_h"] }))?.let { out.add(it) }
            }
            "review" -> {
                val nights = (0..6).mapNotNull { day(today.minusDays(it.toLong()).toString())["sleep_h"] }
                if (nights.isNotEmpty()) out.add(String.format(java.util.Locale.ROOT, "Sleep this week: %.1f h average over %d nights.", nights.average(), nights.size))
                out.add("Training this week: ${recentWorkoutMinutes(7)} minutes.")
                Steps.weekLine((1..7).mapNotNull { day(today.minusDays(it.toLong()).toString())["steps"] }, Steps.target(this))?.let { out.add(it) }
                Steps.bestDayLine((1..7).mapNotNull { i -> val d = today.minusDays(i.toLong()); day(d.toString())["steps"]?.let { d to it } }.toMap())?.let { out.add(it) }
                out.addAll(Program.weekLines(this))
                WindDown.reviewLine(this)?.let { out.add(it) }
                Fuel.weekLine(this)?.let { out.add(it) }
                Heart.weekLine((0..6).mapNotNull { day(today.minusDays(it.toLong()).toString())["rhr"] },
                    (7..27).mapNotNull { day(today.minusDays(it.toLong()).toString())["rhr"] })?.let { out.add(it) }
            }
        }
        return out
    }

    /**
     * Nightwise shares last night and tonight's plan; Daily Log shares water and workouts. Apps only share while
     * they're open, so the figures count for the day they date from, which isn't always today.
     */
    private fun onAppData(p: JSONObject) {
        if (p.optBoolean("forget")) {
            if (p.optString("app") == "nightwise") for (k in listOf("app:bedtime", "app:bedtimeDate")) store.delete(k)
            if (p.optString("app") == "dailylog") db.writableDatabase.delete("days", "substr(key, 1, 3) = 'dl_'", arrayOf<String>())
            return
        }
        val data = p.optJSONObject("data") ?: return
        val today = p.optString("day").takeIf { it.isNotBlank() } ?: return
        when (p.optString("app")) {
            "nightwise" -> {
                data.optString("tonight_bedtime").takeIf { Regex("^\\d{1,2}:\\d{2}$").matches(it) }?.let {
                    store.put("app:bedtime", it.padStart(5, '0')); store.put("app:bedtimeDate", today)
                }
                data.optDouble("sleep_need_h").takeIf { !it.isNaN() && it in 5.0..11.0 }?.let { store.putNum("sleepNeed", it) }
                data.optDouble("last_sleep_h").takeIf { !it.isNaN() && it in 0.0..16.0 }?.let {
                    val woke = data.optString("last_sleep_day").takeIf { d -> Regex("\\d{4}-\\d\\d-\\d\\d").matches(d) } ?: today
                    if (day(woke)["sleep_h"] == null) save(woke, mapOf("sleep_h" to it))
                }
            }
            "dailylog" -> {
                for (k in listOf("water_glasses", "workouts_today", "weight_kg")) {
                    data.optDouble(k).takeIf { !it.isNaN() }?.let { save(today, mapOf("dl_$k" to it)) }
                }
            }
        }
    }

    companion object {
        val METRICS = listOf("sleep_h", "steps", "hr_avg", "rhr", "kcal", "protein_g", "exercise_min")
    }

    override fun builtinSkills() = listOf(
        SkillDef("alert:sleep_h:low", "alert", JSONObject().put("metric", "sleep_h").put("direction", "low")),
    )

    override fun validateSkill(type: String, spec: JSONObject): String? {
        if (type != "alert") return "Body only grows 'alert' skills"
        if (spec.optString("metric") !in METRICS) return "unknown body metric"
        if (spec.optString("direction") !in setOf("low", "high")) return "direction must be low or high"
        return null
    }

    // ------------------------------------------------------------------ data

    private fun save(date: String, m: Map<String, Double>) {
        val w = db.writableDatabase
        db.together {
            for ((k, v) in m) {
                val cv = ContentValues().apply { put("date", date); put("key", k); put("value", v) }
                w.insertWithOnConflict("days", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            }
        }
    }

    fun day(date: String): Map<String, Double> =
        db.readableDatabase.rawQuery("SELECT key, value FROM days WHERE date = ?", arrayOf(date)).use { c ->
            val out = LinkedHashMap<String, Double>()
            while (c.moveToNext()) out[c.getString(0)] = c.getDouble(1)
            out
        }

    private fun history(key: String, from: LocalDate, to: LocalDate): List<Double> =
        db.readableDatabase.rawQuery(
            "SELECT value FROM days WHERE key = ? AND date >= ? AND date <= ?",
            arrayOf(key, from.toString(), to.toString())
        ).use { c ->
            val out = ArrayList<Double>()
            while (c.moveToNext()) out.add(c.getDouble(0))
            out
        }

    /** Pull the last few days from Health Connect. Works in the background only if allowed. [everything] re-reads older days too. */
    suspend fun sync(everything: Boolean = false): String {
        if (!Health.available(ctx)) return state("Health Connect isn't available on this phone.")
        val client = HealthConnectClient.getOrCreate(ctx)
        val granted = client.permissionController.getGrantedPermissions()
        if (granted.intersect(Health.READ).isEmpty()) return state("No health permissions yet. Tap Start to grant them.")

        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val days = JSONArray()
        // Today and yesterday every time. Data for older days rarely arrives late, so those are re-read every six hours.
        val now = System.currentTimeMillis()
        val full = everything || now - store.getLong("lastFullSync") > 6 * 60 * 60 * 1000L
        val lookback = g("lookbackDays").toInt()
        try {
            for (i in 0 until if (full) lookback else minOf(2, lookback)) {
                val d = today.minusDays(i.toLong())
                val m = Health.readDay(client, granted, d, zone)
                m[Health.SLEEP_ON]?.toLong()?.toString()?.let { if (store.get("sleepOn:$d") != it) store.put("sleepOn:$d", it) }
                save(d.toString(), m - Health.SLEEP_ON)
                days.put(JSONObject().put("date", d.toString()).put("metrics", JSONObject(day(d.toString()))))
            }
        } catch (e: SecurityException) {
            return state("Background reading isn't allowed, so Body syncs whenever you open it. (Allow 'access data in background' in Health Connect to fix.)")
        }
        store.putNum("lastSync", now)
        if (full) store.putNum("lastFullSync", now)
        Bus.send(ctx, Seeds.MIND, Msg.METRIC, JSONObject().put("days", days))

        val yesterday = today.minusDays(1).toString()
        if (store.get("summarized:$yesterday") == null) {
            val m = day(yesterday)
            if (m.isNotEmpty()) {
                val text = "Body on $yesterday: " + m.entries.joinToString(", ") { (k, v) -> "${Metrics.label(k)} ${Metrics.fmt(k, v)}" }
                Bus.send(ctx, Seeds.MEMORY, Msg.STORE, JSONObject().put("kind", "body").put("text", text).put("importance", 0.3))
                store.put("summarized:$yesterday", "1")
            }
        }
        return state("ok")
    }

    private fun state(s: String): String {
        if (store.get("hcState") != s) store.put("hcState", s)
        return s
    }

    // ------------------------------------------------------------------ ticking

    override suspend fun tick() {
        if (com.ancilla.seed.Policy.allowed(ctx, Seeds.BODY, com.ancilla.seed.Policy.HEALTH)) {
            sync()
            com.ancilla.seed.Seen.log(ctx, Seeds.BODY, "Health Connect", "read sleep, steps and heart rate")
        }
        evaluateAlerts()
        coach.awardRest()
        coach.tick()
        try { Fuel.tick(this) } catch (e: Exception) { if (e is kotlinx.coroutines.CancellationException) throw e; journal("Fuel check-in problem: ${e.message}") }
    }

    private fun evaluateAlerts() {
        val today = LocalDate.now()
        if (store.get("alertsDate") == today.toString()) return
        val k = g("alertK")
        var evaluated = false
        for (s in skills.list("alert")) {
            val metric = s.spec.optString("metric")
            val dir = s.spec.optString("direction")
            // last night's sleep is complete this morning; everything else uses yesterday
            val dayOf = if (metric == "sleep_h") today else today.minusDays(1)
            val v = day(dayOf.toString())[metric] ?: continue
            val hist = history(metric, dayOf.minusDays(28), dayOf.minusDays(1))
            if (hist.size < 7) continue
            evaluated = true
            val mean = hist.average()
            val sd = sqrt(hist.sumOf { (it - mean) * (it - mean) } / hist.size)
            if (sd <= 0.0) continue
            val fired = if (dir == "low") v < mean - k * sd else v > mean + k * sd
            skills.recordUse(s.id, fired)
            if (fired) {
                val text = "Your ${Metrics.label(metric)} was ${Metrics.fmt(metric, v)}, which is $dir for you. " +
                    "Your normal is about ${Metrics.fmt(metric, mean)}."
                Bus.send(ctx, Seeds.CORE, Msg.INSIGHT, JSONObject().put("text", text).put("key", s.id))
                journal("Alert: $text")
            }
        }
        if (evaluated) store.put("alertsDate", today.toString())
    }

    // ------------------------------------------------------------------ self-knowledge

    override fun fitness(): Double {
        val today = LocalDate.now()
        var complete = 0
        for (i in 1..7) {
            val m = day(today.minusDays(i.toLong()).toString())
            if (m.containsKey("steps") || m.containsKey("sleep_h")) complete++
        }
        return complete / 7.0
    }

    override fun summary(): String {
        val st = store.get("hcState")
        val today = LocalDate.now()
        val night = day(today.toString())["sleep_h"]
        val y = day(today.minusDays(1).toString())
        val sb = StringBuilder()
        if (night != null) sb.append("Last night: ${Metrics.fmt("sleep_h", night)} sleep. ")
        if (y.isNotEmpty()) {
            sb.append("Yesterday: ")
            sb.append(y.filterKeys { it != "sleep_h" }.entries.joinToString(", ") { (k, v) -> "${Metrics.label(k)} ${Metrics.fmt(k, v)}" })
            sb.append(".")
        }
        sb.append(" ").append(Program.summary(this)).append(" ").append(Program.today(this) ?: Mobility.line())
        if (st != null && st != "ok") sb.append(if (sb.isEmpty()) st else "\n($st)")
        return sb.toString().ifBlank { "No health data yet." }
    }

    override fun detail(): JSONObject = JSONObject()
        .put("today", JSONObject(day(LocalDate.now().toString())))
        .put("bedtime", coach.bedtime().toString())
        .put("lastSync", store.getLong("lastSync"))
        .put("need", sleepNeed())
        .put("water", Logs.total(this, "water", LocalDate.now()))
        .put("training", Program.session(this)?.items?.filter { it.done == null }?.joinToString(", ") { it.rung.name } ?: "")
        .put("nights", JSONArray((6 downTo 0).map { day(LocalDate.now().minusDays(it.toLong()).toString())["sleep_h"] ?: JSONObject.NULL }))
        .put("readiness", coach.readiness()?.let { JSONObject().put("score", it.score).put("why", it.why).put("plan", it.plan) } ?: JSONObject.NULL)

    // ------------------------------------------------------------------ growth

    override suspend fun reflect(): List<JSONObject> {
        val out = mutableListOf<JSONObject>()
        val today = LocalDate.now()
        for (m in METRICS) {
            if (m == "sleep_h" || m == "steps") continue // Mind already watches these from birth
            if (history(m, today.minusDays(30), today.minusDays(1)).size < 7) continue
            proposeOnce(
                "rule:mood~$m",
                Proposals.skill(
                    Seeds.MIND,
                    SkillDef("rule:mood~$m:0", "rule", JSONObject().put("a", m).put("b", "mood").put("lag", 0)),
                    "I have a week of ${Metrics.label(m)} data — check whether it relates to your mood."
                ),
                out
            )
        }
        WindDown.proposal(this)?.let { proposeOnce("winddown:lead", it, out, cooldownDays = 10) }
        if (store.getLong("lastSync") > 0 && fitness() < 0.5 && g("lookbackDays") < 14) {
            genome.nudge("lookbackDays", 7.0)?.let {
                out.add(Proposals.param(Seeds.BODY, "lookbackDays", it, "Health data is arriving late or patchy; look further back when syncing."))
            }
        }
        return out
    }
}
