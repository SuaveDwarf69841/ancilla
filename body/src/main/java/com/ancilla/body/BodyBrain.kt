package com.ancilla.body

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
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

class BodyDb(ctx: Context) : SQLiteOpenHelper(ctx, "body.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE days (date TEXT NOT NULL, key TEXT NOT NULL, value REAL NOT NULL, PRIMARY KEY (date, key))")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}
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
    )

    private val db = BodyDb(ctx)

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
        for ((k, v) in m) {
            val cv = ContentValues().apply { put("date", date); put("key", k); put("value", v) }
            w.insertWithOnConflict("days", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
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

    /** Pull the last few days from Health Connect. Works in the background only if allowed. */
    suspend fun sync(): String {
        if (!Health.available(ctx)) return state("Health Connect isn't available on this phone.")
        val client = HealthConnectClient.getOrCreate(ctx)
        val granted = client.permissionController.getGrantedPermissions()
        if (granted.intersect(Health.READ).isEmpty()) return state("No health permissions yet. Tap Start to grant them.")

        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val days = JSONArray()
        try {
            for (i in 0 until g("lookbackDays").toInt()) {
                val d = today.minusDays(i.toLong())
                val m = Health.readDay(client, granted, d, zone)
                save(d.toString(), m)
                days.put(JSONObject().put("date", d.toString()).put("metrics", JSONObject(day(d.toString()))))
            }
        } catch (e: SecurityException) {
            return state("Background reading isn't allowed, so Body syncs whenever you open it. (Allow 'access data in background' in Health Connect to fix.)")
        }
        store.putNum("lastSync", System.currentTimeMillis())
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
        store.put("hcState", s)
        return s
    }

    // ------------------------------------------------------------------ ticking

    override suspend fun tick() {
        sync()
        evaluateAlerts()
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
                val text = "Your ${Metrics.label(metric)} was ${Metrics.fmt(metric, v)} — unusually $dir for you " +
                    "(your normal is about ${Metrics.fmt(metric, mean)})."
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
        if (st != null && st != "ok") sb.append(if (sb.isEmpty()) st else "\n($st)")
        return sb.toString().ifBlank { "No health data yet." }
    }

    override fun detail(): JSONObject = JSONObject()
        .put("today", JSONObject(day(LocalDate.now().toString())))
        .put("lastSync", store.getLong("lastSync"))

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
        if (store.getLong("lastSync") > 0 && fitness() < 0.5 && g("lookbackDays") < 14) {
            genome.nudge("lookbackDays", 7.0)?.let {
                out.add(Proposals.param(Seeds.BODY, "lookbackDays", it, "Health data is arriving late or patchy; look further back when syncing."))
            }
        }
        return out
    }
}
