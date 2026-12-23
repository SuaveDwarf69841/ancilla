package com.ancilla.body

import java.time.LocalDate
import kotlin.math.roundToInt

/**
 * A daily steps target that grows from your own normal: a little above your median of the last
 * two weeks, rounded to 500. As you walk more the median rises, and so does the target.
 */
object Steps {
    const val MIN = 4000
    const val MAX = 15000

    fun target(history: List<Double>): Int? {
        if (history.size < 7) return null
        val s = history.sorted()
        val median = if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
        return ((median * 1.05 / 500).roundToInt() * 500).coerceIn(MIN, MAX)
    }

    fun target(b: BodyBrain, today: LocalDate = LocalDate.now()): Int? =
        target(b.historyOf("steps", today.minusDays(14), today.minusDays(1)))

    fun eveningLine(steps: Double?, target: Int?): String? {
        if (steps == null) return null
        val n = fmt(steps.toInt())
        if (target == null) return "Steps today: $n."
        val gap = target - steps.toInt()
        return when {
            gap <= 0 -> "Steps today: $n, past your ${fmt(target)} target."
            gap <= 2500 -> "Steps today: $n of your ${fmt(target)} target. About ${((gap / 100.0) / 5).roundToInt().coerceAtLeast(1) * 5} minutes of walking would cover it."
            else -> "Steps today: $n of your ${fmt(target)} target."
        }
    }

    fun weekLine(days: List<Double>, target: Int?): String? {
        if (target == null || days.isEmpty()) return null
        val hit = days.count { it >= target }
        return "Steps target (${fmt(target)}) met on $hit of ${days.size} days."
    }

    private fun fmt(n: Int) = String.format(java.util.Locale.US, "%,d", n)
}
