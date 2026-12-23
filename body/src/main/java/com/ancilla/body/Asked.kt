package com.ancilla.body

import com.ancilla.seed.About
import com.ancilla.seed.Days
import com.ancilla.seed.Metrics
import org.json.JSONObject
import java.time.LocalDate

/**
 * Body's records on what they just asked, one fact a line. What isn't recorded is said outright,
 * so Leaf can say so too instead of guessing.
 */
internal object Asked {
    fun lines(b: BodyBrain, p: JSONObject): List<String> {
        val a = p.optJSONArray("about") ?: return emptyList()
        val about = (0 until a.length()).map { a.optString(it) }.toSet()
        val day = About.DAY in about
        val today = LocalDate.now()
        val out = ArrayList<String>()
        if (About.SLEEP in about) out.addAll(sleep((0..6).map { today.minusDays(it.toLong()).let { d -> d to b.day(d.toString())["sleep_h"] } }, b.sleepNeed(), today))
        else if (day) b.day(today.toString())["sleep_h"].let { out.add("Sleep last night: ${it?.let { h -> Metrics.fmt("sleep_h", h) } ?: "not recorded"}.") }
        if (About.SLEEP in about) out.add("Bedtime tonight: ${bedtime(b, today)}.")
        if (About.SLEEP in about) WindDown.caffeineLine(b)?.let { out.add("For tonight's sleep: ${it.replaceFirstChar(Char::lowercase)}") }
        if (About.TRAINING in about || day) {
            b.coach.readiness()?.let { out.add("Readiness today: ${it.score} out of 100, because of ${it.why}. What fits: ${it.plan}") }
                ?: out.add("Readiness today: not known, because last night's sleep and heart rate aren't recorded.")
            out.add("Training plan today: ${Program.today(b) ?: Mobility.line(today)}")
        }
        if (About.TRAINING in about) {
            out.add("Training minutes logged in the last 7 days: ${b.recentWorkoutMinutes(7)}.")
            val days = Program.trainingDays(b).filter { it.isAfter(today.minusDays(14)) }.sortedDescending()
            out.add("Bodyweight sessions logged in the last two weeks: " + (if (days.isEmpty()) "none" else days.joinToString(", ") { Days.past(it, today) }) + ".")
            val done = Program.LADDERS.keys.mapNotNull { m -> Program.doneToday(b, m) }
            if (done.isNotEmpty()) out.add("Sets logged today: ${done.joinToString("; ")}.")
            out.add("Exercise they're up to: " + Program.LADDERS.keys.joinToString(", ") { "$it ${Program.rung(b, it).name}" } + ".")
        }
        if (About.BODY in about) for (k in listOf("steps", "rhr", "hr_avg")) out.add(recent(b, k, today))
        if (About.WATER in about) out.add(water(Logs.total(b, "water", today), b.day(today.toString())["dl_water_glasses"], b.g("waterGlasses") + if (Fuel.trainedToday(b)) 2 else 0))
        if (About.FOOD in about) for (k in listOf("kcal", "protein_g")) out.add(recent(b, k, today))
        if (About.BODY in about || About.FOOD in about) {
            val w = (0..30).firstNotNullOfOrNull { i -> today.minusDays(i.toLong()).let { d -> b.day(d.toString())["dl_weight_kg"]?.let { d to it } } }
            out.add("Weight: " + (w?.let { (d, kg) -> String.format(java.util.Locale.ROOT, "%.1f kg (%s, Daily Log)", kg, Days.past(d, today)) } ?: "not recorded") + ".")
        }
        if (about.any { it in setOf(About.SLEEP, About.BODY) }) b.store.get("hcState")?.takeIf { it != "ok" }?.let { out.add("Health Connect: $it") }
        return out
    }

    /** [nights] newest first, by the day they woke up. */
    fun sleep(nights: List<Pair<LocalDate, Double?>>, need: Double, today: LocalDate): List<String> {
        fun h(v: Double?) = v?.let { Metrics.fmt("sleep_h", it) }
        val known = nights.filter { it.second != null }
        val out = arrayListOf("Sleep last night: ${h(nights.first().second)?.let { "$it, and their need is ${h(need)}" } ?: "not recorded"}.")
        if (known.isEmpty() || (known.size == 1 && nights.first().second != null)) out.add("Sleep the nights before: none recorded this week.")
        else {
            out.add("Sleep the nights before, by the day they woke: ${Days.list(nights.drop(1).map { (d, v) -> d to h(v) }, today)}.")
            val best = known.maxBy { it.second!! }; val worst = known.minBy { it.second!! }
            fun night(n: Pair<LocalDate, Double?>) = "${h(n.second)} (${if (n.first == today) "last night" else "woke ${Days.past(n.first, today)}"})"
            out.add("Average of the ${known.size} recorded nights: ${h(known.mapNotNull { it.second }.average())}. Longest: ${night(best)}. Shortest: ${night(worst)}.")
        }
        return out
    }

    fun water(leaf: Double, dailyLog: Double?, aim: Double): String {
        fun n(d: Double) = if (d == d.toLong().toDouble()) d.toLong().toString() else String.format(java.util.Locale.ROOT, "%.1f", d)
        val said = when {
            leaf > 0 && dailyLog != null && dailyLog > 0 -> "${n(leaf)} glasses logged in Leaf, ${n(dailyLog)} in Daily Log"
            dailyLog != null && dailyLog > 0 -> "${n(dailyLog)} glasses, from Daily Log"
            leaf > 0 -> "${n(leaf)} glasses logged"
            else -> "none logged"
        }
        return "Water today: $said. Their aim is ${n(aim)} glasses."
    }

    private fun recent(b: BodyBrain, key: String, today: LocalDate): String {
        fun on(i: Int) = b.day(today.minusDays(i.toLong()).toString())[key]
        val name = Metrics.label(key).replaceFirstChar { it.uppercase() }
        val now = on(0); val before = on(1)
        val week = (1..7).mapNotNull { on(it) }
        if (now == null && week.isEmpty()) return "$name: not recorded."
        return "$name today so far: ${now?.let { Metrics.fmt(key, it) } ?: "not recorded"}. Yesterday: ${before?.let { Metrics.fmt(key, it) } ?: "not recorded"}." +
            if (week.size >= 3) " Usual day this week: ${Metrics.fmt(key, week.average())}." else ""
    }

    private fun bedtime(b: BodyBrain, today: LocalDate): String {
        val from = when {
            b.store.get("app:bedtimeDate") == today.toString() && b.store.get("app:bedtime") != null -> "Nightwise's plan"
            b.store.get("bedtime") != null -> "the time they set"
            else -> "Leaf's starting guess; they haven't set one"
        }
        return "${b.coach.bedtime()} ($from)"
    }
}
