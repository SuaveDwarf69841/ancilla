package com.ancilla.body

import com.ancilla.seed.Bus
import com.ancilla.seed.Msg
import com.ancilla.seed.Seeds
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * An afternoon check-in on training days: water and protein, against your own pattern.
 * It says something only when you're clearly behind, once a day, as an ordinary nudge
 * (so it counts toward the daily limit and respects quiet hours).
 * Water comes from what you log in Leaf or Daily Log; protein from food logged in Samsung Health.
 */
object Fuel {
    const val FROM_HOUR = 14
    const val TO_HOUR = 18

    data class Check(val water: Double?, val waterTarget: Double, val protein: Double?, val proteinUsual: Double?, val hour: Int)

    fun trainedToday(b: BodyBrain): Boolean =
        LocalDate.now() in Program.trainingDays(b) || b.recentWorkoutMinutes(1) > 0

    /** Water you'd expect by now: the day's target spread from 7am to 9pm. */
    fun waterPace(target: Double, hour: Int): Double = target * ((hour - 7).coerceIn(0, 14) / 14.0)

    /** The nudge text, or null when you're on track or there's too little to go on. */
    fun message(c: Check): String? {
        val pace = waterPace(c.waterTarget, c.hour)
        val lowWater = c.water != null && c.water < pace - 2
        val usual = c.proteinUsual
        val lowProtein = c.protein != null && usual != null && usual >= 40 && c.protein < usual * 0.45
        val parts = ArrayList<String>()
        if (lowWater) parts.add("water is at ${fmt(c.water)} glass${if (c.water == 1.0) "" else "es"} (about ${Math.round(pace)} by now keeps you on track)")
        if (lowProtein) parts.add("protein is ${c.protein.toInt()} g so far, against about ${usual.toInt()} g on your usual training days")
        if (parts.isEmpty()) return null
        val tip = when {
            lowWater && lowProtein -> "A glass of water and a protein-rich snack would help recovery."
            lowProtein -> "A protein-rich snack would help recovery."
            else -> "A glass or two now will help recovery."
        }
        return "Training day: " + parts.joinToString(", and ") + ". " + tip
    }

    private fun fmt(d: Double) = if (d == d.toLong().toDouble()) d.toLong().toString() else String.format(java.util.Locale.ROOT, "%.1f", d)

    fun check(b: BodyBrain, now: LocalDateTime = LocalDateTime.now()): Check {
        val today = now.toLocalDate()
        val logged = Logs.total(b, "water", today)
        val daily = b.day(today.toString())["dl_water_glasses"] ?: 0.0
        val water = maxOf(logged, daily).takeIf { it > 0 || b.store.get("fuel:waterSeen") == "1" }
        if (water != null && water > 0) b.store.put("fuel:waterSeen", "1")
        val days = Program.trainingDays(b).toSet()
        val usual = (1..28).map { today.minusDays(it.toLong()) }
            .filter { it in days || (b.day(it.toString())["exercise_min"] ?: 0.0) > 0 }
            .mapNotNull { b.day(it.toString())["protein_g"] }
            .sorted().let { if (it.size >= 5) it[it.size / 2] else null }
        return Check(water, b.g("waterGlasses") + 2, b.day(today.toString())["protein_g"], usual, now.hour)
    }

    /** Sunday's look at the week: water against the target, protein on training days against rest days. */
    /** Evening: "Water: 5 of 8 glasses." or "Water: 9 glasses, target met." Nothing when none were logged. */
    fun waterLine(glasses: Double, target: Double): String? {
        if (glasses <= 0) return null
        val n = fmt(glasses); val t = fmt(target)
        return if (target > 0 && glasses >= target) "Water: $n glasses, target met." else if (target > 0) "Water: $n of $t glasses." else "Water: $n glasses."
    }

    fun weekLine(water: List<Double>, target: Double, proteinTrain: List<Double>, proteinRest: List<Double>): String? {
        val parts = ArrayList<String>()
        if (water.size >= 3) {
            val avg = water.average()
            val hit = water.count { it >= target }
            parts.add("water averaged ${fmt(Math.round(avg * 2) / 2.0)} glasses a day" + if (target > 0) " (target met on $hit of ${water.size} days)" else "")
        }
        if (proteinTrain.size >= 2 && proteinRest.size >= 2) {
            val t = proteinTrain.average().toInt(); val r = proteinRest.average().toInt()
            parts.add("protein was about $t g on training days and $r g on rest days")
        } else if (proteinTrain.size + proteinRest.size >= 3) {
            parts.add("protein averaged about ${(proteinTrain + proteinRest).average().toInt()} g a day")
        }
        if (parts.isEmpty()) return null
        return "Food this week: " + parts.joinToString("; ") + "."
    }

    fun weekLine(b: BodyBrain, today: LocalDate = LocalDate.now()): String? {
        val days = (1..7).map { today.minusDays(it.toLong()) }
        val trained = Program.trainingDays(b).toSet()
        val water = days.mapNotNull { d -> maxOf(Logs.total(b, "water", d), b.day(d.toString())["dl_water_glasses"] ?: 0.0).takeIf { it > 0 } }
        fun isTraining(d: LocalDate) = d in trained || (b.day(d.toString())["exercise_min"] ?: 0.0) > 0
        val pT = days.filter { isTraining(it) }.mapNotNull { b.day(it.toString())["protein_g"] ?.takeIf { it > 0 } }
        val pR = days.filter { !isTraining(it) }.mapNotNull { b.day(it.toString())["protein_g"] ?.takeIf { it > 0 } }
        return weekLine(water, b.g("waterGlasses"), pT, pR)
    }

    /** From Body's tick: once a day, mid-afternoon, on a training day, before the wind-down. */
    fun tick(b: BodyBrain) {
        val now = LocalDateTime.now()
        if (now.hour !in FROM_HOUR until TO_HOUR) return
        val key = "fuel:${now.toLocalDate()}"
        if (b.store.get(key) != null || b.store.get("fuel:on") == "0" || !trainedToday(b)) return
        b.store.put(key, "1")
        val text = message(check(b, now)) ?: return
        Bus.send(b.ctx, Seeds.CORE, Msg.INSIGHT, JSONObject().put("text", text).put("kind", "fuel"))
        b.journal("Fuel check-in: $text")
    }
}
