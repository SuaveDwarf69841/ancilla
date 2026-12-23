package com.ancilla.body

import android.content.ContentValues
import com.ancilla.seed.Bus
import com.ancilla.seed.Dnd
import com.ancilla.seed.Msg
import com.ancilla.seed.Offer
import com.ancilla.seed.Policy
import com.ancilla.seed.Seeds
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import kotlin.math.roundToInt

/**
 * Body's coaching: how ready you are today (from last night's sleep and resting heart rate
 * against your own normal), what kind of session fits, and a wind-down nudge before bed.
 */
class Coach(private val b: BodyBrain) {
    data class Readiness(val score: Int, val why: String, val plan: String)

    fun readiness(): Readiness? {
        val today = LocalDate.now()
        val sleep = b.day(today.toString())["sleep_h"]
        val rhr = b.day(today.toString())["rhr"] ?: b.day(today.minusDays(1).toString())["rhr"]
        if (sleep == null && rhr == null) return null
        val sleepHist = b.historyOf("sleep_h", today.minusDays(28), today.minusDays(1))
        val rhrHist = b.historyOf("rhr", today.minusDays(28), today.minusDays(2))
        var score = 70.0
        val why = ArrayList<String>()
        if (sleep != null) {
            val need = b.sleepNeed()
            val debt = (need - sleep).coerceAtLeast(0.0)
            score -= debt * 12
            if (sleep >= need) score += 10
            why.add(String.format(java.util.Locale.ROOT, "%.1f h sleep vs your %.1f h need", sleep, need))
            if (sleepHist.size >= 5) {
                val mean = sleepHist.average()
                if (sleep < mean - 1) { score -= 5; why.add("well under your usual") }
            }
        }
        if (rhr != null && rhrHist.size >= 7) {
            val mean = rhrHist.average()
            val d = rhr - mean
            score -= (d * 4).coerceIn(-8.0, 25.0)
            if (d >= 3) why.add("resting heart rate ${d.roundToInt()} above your normal")
            else if (d <= -2) why.add("resting heart rate below your normal")
        }
        val load = b.recentWorkoutMinutes(2)
        if (load > 120) { score -= 8; why.add("$load min of training in the last two days") }
        val s = score.roundToInt().coerceIn(0, 100)
        val plan = when {
            s >= 80 -> b.playbookLine("hard") ?: "A good day to push: intervals, a heavy lift, or a long session."
            s >= 60 -> b.playbookLine("normal") ?: "A normal session. Train as planned and keep an eye on how it feels."
            s >= 40 -> b.playbookLine("easy") ?: "Keep it easy: a walk, mobility, or light technique work."
            else -> b.playbookLine("rest") ?: "Rest day. Sleep and food will do more for you than training today."
        }
        return Readiness(s, why.joinToString("; "), plan)
    }

    /** Tonight's target bedtime: Nightwise's plan when it shares one, else what you set, else 22:30. */
    fun bedtime(): LocalTime {
        val fromApp = b.store.get("app:bedtime")
        val set = b.store.get("bedtime")
        val s = (if (b.store.get("app:bedtimeDate") == LocalDate.now().toString()) fromApp else null) ?: set ?: "22:30"
        return try { LocalTime.parse(s) } catch (e: Exception) { LocalTime.of(22, 30) }
    }

    fun windDownMinutes(): Int = b.g("windDownMin").toInt()

    /** Every tick: start winding down before bed, and undo Leaf's own Do Not Disturb in the morning. */
    fun tick() {
        val ctx = b.ctx
        val zone = ZoneId.systemDefault()
        val now = ZonedDateTime.now(zone)
        if (now.hour in 5..11) Dnd.off(ctx, "winddown")
        if (b.store.get("winddown:on") == "0") return
        val bed = bedtime()
        var bedAt = now.with(bed)
        if (bedAt.isBefore(now.minusHours(3))) bedAt = bedAt.plusDays(1)
        val minsToBed = ChronoUnit.MINUTES.between(now, bedAt)
        val window = windDownMinutes()
        val key = "winddown:" + bedAt.toLocalDate()
        if (minsToBed in 0..window.toLong() && b.store.get(key) == null) {
            b.store.put(key, "1")
            val line = b.playbookLine("winddown") ?: "Bed at {bed}. Time to start winding down: screens dimmer, lights lower."
            WindDown.recordNudge(b, bedAt, window)
            val hint = WindDown.nudgeHint(b, bed)
            Bus.send(ctx, Seeds.CORE, Msg.INSIGHT, JSONObject()
                .put("text", line.replace("{bed}", bed.toString()) + (hint?.let { " $it" } ?: "")).put("kind", "winddown").put("urgent", true))
            if (b.store.get("winddown:dnd") == "1") Dnd.on(ctx, "winddown")
        }
    }

    private fun minutesToBed(now: ZonedDateTime): Long {
        var bedAt = now.with(bedtime())
        if (bedAt.isBefore(now.minusHours(3))) bedAt = bedAt.plusDays(1)
        return ChronoUnit.MINUTES.between(now, bedAt)
    }

    /**
     * One bit of today's training, for a scroll break. None on a rest day, once anything is logged,
     * or within two hours of bed. "hush" means winding down has begun, so nobody else should speak up.
     */
    fun offers(): JSONObject {
        val toBed = minutesToBed(ZonedDateTime.now(ZoneId.systemDefault()))
        val out = JSONObject().put("hush", b.store.get("winddown:on") != "0" && toBed <= windDownMinutes())
        val items = if (toBed < 120) null else Program.session(b)?.items
        if (items.isNullOrEmpty() || items.any { it.done != null }) return out
        val i = items[LocalDate.now().dayOfYear % items.size]
        return out.put("offers", JSONArray().put(Offer("training", "${i.sets} sets of ${i.rung.name}, about ${i.sets * 5 / 2 + 1} minutes",
            "com.ancilla.body.TrainingActivity").json()))
    }

    /** Points toward Rest when last night met your need and bedtime was near your plan. */
    fun awardRest() {
        val today = LocalDate.now().toString()
        if (b.store.get("restAwarded") == today) return
        val sleep = b.day(today)["sleep_h"] ?: return
        b.store.put("restAwarded", today)
        val need = b.sleepNeed()
        if (sleep < need - 0.25) return
        Bus.send(b.ctx, Seeds.CORE, Msg.AWARD, JSONObject().put("stat", "rest")
            .put("base", (0.4 + (sleep - need).coerceIn(0.0, 1.0) * 0.3)).put("why", String.format(java.util.Locale.ROOT, "%.1f h of sleep", sleep)))
    }
}

/** Water and workouts you log by voice or text ("log 2 glasses", "did 40 minutes of rowing"). */
object Logs {
    fun add(b: BodyBrain, kind: String, amount: Double, note: String) {
        val now = System.currentTimeMillis()
        b.dbw().insert("log", null, ContentValues().apply {
            put("ts", now); put("date", LocalDate.now().toString()); put("kind", kind); put("amount", amount); put("note", note.take(120))
        })
    }

    fun total(b: BodyBrain, kind: String, date: LocalDate): Double =
        b.dbr().rawQuery("SELECT COALESCE(SUM(amount), 0) FROM log WHERE kind = ? AND date = ?", arrayOf(kind, date.toString())).use { c ->
            if (c.moveToFirst()) c.getDouble(0) else 0.0
        }

    @Suppress("unused") fun allowedHealth(b: BodyBrain) = Policy.allowed(b.ctx, Seeds.BODY, Policy.HEALTH)
}
