package com.ancilla.body

import com.ancilla.seed.Proposals
import com.ancilla.seed.Seeds
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import kotlin.math.roundToInt

/**
 * Learns the wind-down from your own nights. Each nudge records the planned bedtime and how early it came;
 * Health Connect says when you actually fell asleep and how long you slept. A good night is one that met
 * your sleep need. From that Leaf knows when your good nights usually start, how late you drift on short
 * nights, and, when the pattern is clear, asks the council to bring the nudge earlier.
 * Times are kept as minutes after 6pm, so a night that crosses midnight still sorts properly.
 */
object WindDown {
    data class Night(val date: LocalDate, val sleepH: Double, val onset: Int?, val plannedBed: Int?, val lead: Int?)
    data class Pattern(val nights: Int, val good: Int, val goodOnset: Int?, val goodLate: Int?, val poorLate: Int?)

    fun minsAfterSix(t: LocalTime): Int = ((t.hour * 60 + t.minute) - 18 * 60).let { if (it < -6 * 60) it + 24 * 60 else it }
    fun clock(m: Int): String = LocalTime.of(18, 0).plusMinutes(m.toLong()).toString()

    private fun median(xs: List<Int>): Int? = xs.sorted().let { if (it.isEmpty()) null else if (it.size % 2 == 1) it[it.size / 2] else (it[it.size / 2 - 1] + it[it.size / 2]) / 2 }

    /** The night a nudge belongs to is named by the morning it ends, like Health Connect's sleep. */
    fun recordNudge(b: BodyBrain, bedAt: ZonedDateTime, lead: Int) {
        val morning = if (bedAt.hour >= 12) bedAt.toLocalDate().plusDays(1) else bedAt.toLocalDate()
        b.store.put("wdn:$morning", JSONObject().put("bed", minsAfterSix(bedAt.toLocalTime())).put("lead", lead).toString())
    }

    fun nights(b: BodyBrain, days: Int = 28, today: LocalDate = LocalDate.now()): List<Night> = (0 until days).mapNotNull { i ->
        val d = today.minusDays(i.toLong())
        val sleep = b.day(d.toString())["sleep_h"] ?: return@mapNotNull null
        val onset = b.store.get("sleepOn:$d")?.toIntOrNull()
        val plan = try { b.store.get("wdn:$d")?.let { JSONObject(it) } } catch (e: Exception) { null }
        Night(d, sleep, onset, plan?.optInt("bed"), plan?.optInt("lead"))
    }

    fun pattern(nights: List<Night>, need: Double): Pattern {
        val good = nights.filter { it.sleepH >= need - 0.25 }
        val poor = nights.filter { it.sleepH < need - 0.75 }
        fun late(ns: List<Night>) = median(ns.mapNotNull { n -> if (n.onset != null && n.plannedBed != null) n.onset - n.plannedBed else null })
        return Pattern(nights.size, good.size, median(good.mapNotNull { it.onset }), late(good), late(poor))
    }

    fun pattern(b: BodyBrain) = pattern(nights(b), b.sleepNeed())

    /**
     * Caffeine lingers for hours, so the morning briefing names a cut-off eight hours before tonight's
     * bed. If short nights have been starting late, it comes an hour earlier.
     */
    fun caffeineCutoff(bed: LocalTime, poorLate: Int?): LocalTime =
        bed.minusHours(if (poorLate != null && poorLate >= 30) 9 else 8)

    fun caffeineLine(b: BodyBrain): String? {
        if (b.store.get("caffeine:on") == "0") return null
        val cut = caffeineCutoff(b.coach.bedtime(), pattern(b).poorLate)
        return "Last coffee or tea by ${cut}."
    }

    /** Added to the nudge once there are a few good nights to go on. */
    fun nudgeHint(b: BodyBrain, bed: LocalTime): String? = hint(pattern(b), minsAfterSix(bed))

    fun hint(p: Pattern, bed: Int): String? {
        val on = p.goodOnset ?: return null
        if (p.good < 3) return null
        return when {
            on <= bed - 15 -> "Your good nights lately began with sleep by ${clock(on)}, a bit before this plan."
            on >= bed + 30 -> "On your good nights you were asleep by about ${clock(on)}."
            else -> "Your good nights lately started with sleep by about ${clock(on)}."
        }
    }

    fun eveningLine(b: BodyBrain): String? {
        val p = pattern(nights(b, 14), b.sleepNeed())
        val on = p.goodOnset ?: return null
        if (p.good < 3) return null
        return "Good nights in the last two weeks: ${p.good} of ${p.nights}, usually asleep by ${clock(on)}."
    }

    fun reviewLine(b: BodyBrain): String? = listOfNotNull(reviewLine(pattern(b)), consistencyLine(nights(b, 7).mapNotNull { it.onset }))
        .joinToString(" ").ifBlank { null }

    /**
     * How much your sleep start moved around this week (median distance from your middle time).
     * A steady sleep time is one of the simplest things that helps sleep, so it's worth a line on Sundays.
     */
    fun consistencyLine(onsets: List<Int>): String? {
        if (onsets.size < 4) return null
        val mid = median(onsets) ?: return null
        val spread = median(onsets.map { kotlin.math.abs(it - mid) }) ?: return null
        val s = spread.roundTo5()
        return when {
            s <= 20 -> "You fell asleep around ${clock(mid)} most nights this week, within about $s min. That steadiness helps."
            s <= 45 -> "Sleep start moved about $s min either side of ${clock(mid)} this week."
            else -> "Sleep start moved about $s min either side of ${clock(mid)} this week. Keeping it within half an hour most nights tends to help."
        }
    }

    fun reviewLine(p: Pattern): String? {
        val poor = p.poorLate ?: return null
        if (poor < 20) return null
        val good = p.goodLate
        return "Wind-down: on short nights you fell asleep about ${poor.roundTo5()} min after your planned bed" +
            (if (good != null) ", against ${good.coerceAtLeast(0).roundTo5()} min on good nights." else ".")
    }

    /**
     * When short nights clearly start late compared with good ones, suggest starting the wind-down earlier.
     * The council votes, and the trial keeps it only if things improve.
     */
    fun proposal(b: BodyBrain): JSONObject? {
        val cur = b.windDownMinutesNow()
        val next = suggestLead(nights(b), b.sleepNeed(), cur) ?: return null
        return Proposals.param(Seeds.BODY, "windDownMin", next.toDouble(),
            "On short nights you've been falling asleep well after your planned bed. Start winding down ${next - cur} min earlier.")
    }

    fun suggestLead(nights: List<Night>, need: Double, current: Int, max: Int = 90): Int? {
        val withPlan = nights.filter { it.onset != null && it.plannedBed != null }
        val poorN = withPlan.count { it.sleepH < need - 0.75 }
        if (poorN < 4) return null
        val p = pattern(withPlan, need)
        val poor = p.poorLate ?: return null
        val good = p.goodLate ?: 0
        if (poor < 25 || poor - good < 15) return null
        val step = (((poor - good) / 2.0 / 5).roundToInt() * 5).coerceIn(10, 20)
        val next = (current + step).coerceAtMost(max)
        return if (next > current) next else null
    }

    private fun Int.roundTo5() = ((this / 5.0).roundToInt() * 5)
}
