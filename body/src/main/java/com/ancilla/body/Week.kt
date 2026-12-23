package com.ancilla.body

import java.time.LocalDate
import java.util.Locale
import kotlin.math.abs

/** One of Body's numbers over the last seven days, set against the three weeks before. */
class Week(val days: List<Pair<LocalDate, Double?>>, val average: Double?, val before: Double?) {
    enum class Kind(val title: String, val tolerance: Double, val soFar: Boolean) {
        STEPS("Steps", 0.05, true), HEART("Resting heart", 0.02, false), EXERCISE("Exercise", 0.1, true), WATER("Water", 0.1, true);

        fun fmt(v: Double): String = when (this) {
            STEPS -> String.format(Locale.US, "%,.0f", v)
            WATER -> String.format(Locale.US, "%.1f", v).removeSuffix(".0")
            else -> String.format(Locale.US, "%.0f", v)
        }

        /** Short enough to sit on top of a bar. */
        fun short(v: Double): String = if (this == STEPS && v >= 1000) String.format(Locale.US, "%.1fk", v / 1000) else fmt(v)

        fun headline(v: Double): String = when (this) {
            STEPS -> "${fmt(v)} a day"
            HEART -> "${fmt(v)} bpm on average"
            EXERCISE -> "${fmt(v)} minutes a day"
            WATER -> "${fmt(v)} ${if (fmt(v) == "1") "glass" else "glasses"} a day"
        }
    }

    companion object {
        const val DAYS = 28
        private const val ENOUGH = 5

        /** [values] runs oldest to newest and ends today. A count that's still going up today is left out of the average. */
        fun of(kind: Kind, today: LocalDate, values: List<Double?>): Week {
            val week = values.takeLast(7)
            val full = (if (kind.soFar) week.dropLast(1) else week).filterNotNull()
            val before = values.dropLast(7).filterNotNull()
            return Week(week.mapIndexed { i, v -> today.minusDays((week.size - 1 - i).toLong()) to v },
                full.takeIf { it.isNotEmpty() }?.average(), before.takeIf { it.size >= ENOUGH }?.average())
        }

        fun of(b: BodyBrain, kind: Kind, today: LocalDate = LocalDate.now()): Week = of(kind, today, (DAYS - 1 downTo 0).map { i ->
            val date = today.minusDays(i.toLong())
            when (kind) {
                Kind.STEPS -> b.day(date.toString())["steps"]
                Kind.HEART -> b.day(date.toString())["rhr"]
                // A day Body has read with no exercise in it is a rest day, not a gap.
                Kind.EXERCISE -> b.day(date.toString()).let { it["exercise_min"] ?: if (it.isEmpty()) null else 0.0 }
                Kind.WATER -> Logs.total(b, "water", date).takeIf { it > 0 }
            }
        })

        fun compare(kind: Kind, average: Double?, before: Double?): String? {
            if (average == null || before == null) return null
            val was = kind.fmt(before)
            return when {
                kind.fmt(average) == was || abs(average - before) <= before * kind.tolerance -> "About your usual, $was."
                average > before -> "Up from your usual $was."
                else -> "Down from your usual $was."
            }
        }
    }
}
