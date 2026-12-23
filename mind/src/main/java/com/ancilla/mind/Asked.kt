package com.ancilla.mind

import com.ancilla.seed.About
import com.ancilla.seed.Days
import com.ancilla.seed.Metrics
import org.json.JSONObject
import java.time.LocalDate

/** Mind's records on what they just asked, one fact a line, saying outright what isn't recorded. */
internal object Asked {
    fun lines(m: MindBrain, p: JSONObject): List<String> {
        val a = p.optJSONArray("about") ?: return emptyList()
        val about = (0 until a.length()).map { a.optString(it) }.toSet()
        val text = p.optString("text")
        val day = About.DAY in about
        val today = LocalDate.now()
        val out = ArrayList<String>()
        if (About.MOOD in about) out.addAll(mood((0..6).map { today.minusDays(it.toLong()).let { d -> d to m.moodOn(d) } }, today))
        else if (day) m.moodOn(today)?.let { out.add("Mood today: $it.") }
        val habits = Routines.list(m)
        val asked = habits.filter { About.names(text, it.name) }
        if (asked.isNotEmpty() || About.HABITS in about || day) {
            if (habits.isNotEmpty()) for (h in asked.ifEmpty { habits }) out.add(habit(h))
            else if (About.HABITS in about) out.add("Habits: none being tracked.")
        }
        if (About.SCREEN in about) {
            fun on(k: String, i: Long) = m.metric(k, today.minusDays(i))
            fun line(name: String, i: Long) = "$name: " + (on("screen_min", i)?.let { "${hm(it)}, of which social and messaging ${on("social_min", i)?.let(::hm) ?: "not recorded"}" } ?: "not recorded") + "."
            out.add(line("Screen time today so far", 0)); out.add(line("Screen time yesterday", 1))
            val week = (1L..7L).mapNotNull { on("screen_min", it) }
            if (week.size >= 3) out.add("Screen time on a usual day this week: ${hm(week.average())}.")
        }
        if (About.FOCUS in about) {
            Focus.active(m.ctx)?.let { out.add("A focus block is running now, with ${((it.optLong("end") - System.currentTimeMillis()) / 60_000).coerceAtLeast(1)} minutes left.") }
            out.add("Focus time finished today: ${Focus.minutesOn(m.ctx, today)} minutes. In the last 7 days: ${(0L..6L).sumOf { Focus.minutesOn(m.ctx, today.minusDays(it)) }} minutes.")
        }
        if (About.MOOD in about || About.SLEEP in about) m.recentInsights(1).firstOrNull()?.let { out.add("Pattern Mind has noticed: ${it.second}") }
        return out
    }

    fun mood(days: List<Pair<LocalDate, String?>>, today: LocalDate): List<String> {
        val out = arrayListOf("Mood today: ${days[0].second ?: "not recorded"}.", "Mood yesterday: ${days[1].second ?: "not recorded"}.")
        val before = days.drop(2).filter { it.second != null }
        out.add("Mood earlier this week: " + (if (before.isEmpty()) "not recorded" else Days.list(before, today)) + ".")
        return out
    }

    fun habit(h: Routines.Item): String =
        "Habit \"${h.name}\": ${h.week.count { it }.let { n -> if (n == 0) "not done yet this week" else "done on $n day${if (n == 1) "" else "s"} so far this week" }}; they aim for ${h.perWeek}. ${if (h.doneToday) "Done today." else "Not done yet today."}"

    /** "3 h 32 min" reads better than 212 min, and is easier to repeat correctly. */
    private fun hm(min: Double): String { val m = min.toInt(); return if (m < 60) "$m min" else "${m / 60} h ${m % 60} min" }
}
