package com.ancilla.seed

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The plain rules of when background work is due, late or already done. Android may delay, cut short
 * or skip any background run, so everything here is decided from what was written down, never from
 * "this ran, so it must have finished". No Android calls, so the build can test it.
 */
object Rhythm {
    const val NIGHT_STARTS = 21
    const val NIGHT_ENDS = 9
    /** From this hour an unfinished night may catch up whenever the phone charges with its screen off. */
    const val CATCH_UP_FROM = 5
    /** After this it isn't worth it: the next night is close. */
    const val CATCH_UP_UNTIL = 18
    /** A daily job is simply on time for this long; later than this it also waits for quiet hours to pass. */
    const val ON_TIME_MINUTES = 90

    /** The evening a night began: 9 pm to midnight belongs to today, everything before 9 pm to last night. */
    fun nightOf(now: LocalDateTime): LocalDate =
        if (now.hour >= NIGHT_STARTS) now.toLocalDate() else now.toLocalDate().minusDays(1)

    fun canCatchUp(now: LocalDateTime): Boolean = now.hour in CATCH_UP_FROM until CATCH_UP_UNTIL

    /** The gap in the early evening when last night is let go and tonight hasn't begun. */
    fun betweenNights(now: LocalDateTime): Boolean = now.hour in CATCH_UP_UNTIL until NIGHT_STARTS

    /** Is the briefing drafted during [night] still ahead of us? */
    fun morningStillComing(night: LocalDate, now: LocalDateTime): Boolean =
        now.isBefore(night.plusDays(1).atTime(NIGHT_ENDS, 0))

    /**
     * Should a daily job set for [at] run now? Counted in minutes of the same day, so a job at 22:45
     * is still due at 23:30. After [ON_TIME_MINUTES] it may catch up until [lateMinutes], outside quiet hours.
     */
    fun due(now: LocalTime, at: LocalTime, lateMinutes: Int, quiet: Boolean): Boolean {
        val late = (now.toSecondOfDay() - at.toSecondOfDay()) / 60.0
        return when {
            late < 0 -> false
            late <= ON_TIME_MINUTES -> true
            else -> late <= lateMinutes && !quiet
        }
    }

    /** A reminder's words, saying when it was due if it comes more than ten minutes late. */
    fun lateText(text: String, at: Long, now: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        if (now - at < 10 * 60_000L) return text
        val due = Instant.ofEpochMilli(at).atZone(zone)
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val clock = due.format(DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)).lowercase(Locale.ENGLISH)
        val day = when (due.toLocalDate()) {
            today -> ""
            today.minusDays(1) -> "yesterday "
            else -> due.format(DateTimeFormatter.ofPattern("EEEE ", Locale.ENGLISH))
        }
        return "$text (due ${day}at $clock)"
    }
}

/**
 * How far one night's work has got, written down after every step so that a night cut short picks up
 * at the step it was on, and a finished night isn't done again.
 */
data class NightLog(
    val night: LocalDate,
    val done: Set<String> = emptySet(),
    /** The step that was running when this was written. Still set at the next start only if Leaf was closed during it. */
    val current: String = "",
    /** How many times in a row Leaf was closed during [current]. */
    val closed: Int = 0,
    val sittings: Int = 0,
    val pauses: List<String> = emptyList(),
    val finishedAt: Long = 0,
) {
    val finished get() = finishedAt > 0

    fun sitDown() = copy(sittings = sittings + 1)
    fun begin(step: String) = copy(current = step, closed = if (current == step) closed + 1 else 0)
    fun complete(step: String) = copy(done = done + step, current = "", closed = 0)
    fun pause(why: String) = copy(current = "", closed = 0, pauses = (pauses + why).takeLast(12))
    fun finish(now: Long) = copy(current = "", closed = 0, finishedAt = now)

    /** "3 sittings (paused: Android's time limit, phone picked up ×2)" */
    fun story(): String {
        val n = "$sittings sitting" + if (sittings == 1) "" else "s"
        if (pauses.isEmpty()) return n
        return "$n (paused: " + pauses.groupingBy { it }.eachCount().entries.joinToString { (why, c) -> if (c > 1) "$why ×$c" else why } + ")"
    }

    fun encode(): String = listOf(night, done.joinToString(","), current, closed, sittings, pauses.joinToString(","), finishedAt).joinToString("|")

    companion object {
        fun decode(s: String?): NightLog? = try {
            val f = s!!.split("|")
            fun list(i: Int) = f[i].split(",").filter { it.isNotBlank() }
            NightLog(LocalDate.parse(f[0]), list(1).toSet(), f[2], f[3].toInt(), f[4].toInt(), list(5), f[6].toLong())
        } catch (e: Exception) { null }
    }
}
