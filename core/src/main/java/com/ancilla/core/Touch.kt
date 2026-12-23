package com.ancilla.core

/** How keeping in touch is put into words. */
object Touch {
    private const val DAY = 86_400_000L

    fun every(days: Int) = when {
        days == 1 -> "every day"
        days == 7 -> "every week"
        days == 30 -> "every month"
        days % 7 == 0 -> "every ${days / 7} weeks"
        days % 30 == 0 -> "every ${days / 30} months"
        else -> "every $days days"
    }

    fun since(last: Long, now: Long): String = when (val d = days(last, now)) {
        0L -> "In touch today"
        1L -> "1 day since you were in touch"
        else -> "$d days since you were in touch"
    }

    /** "Say hello in 9 days", or that the time has come. */
    fun next(last: Long, everyDays: Int, now: Long): String = when (val left = everyDays - days(last, now)) {
        in Long.MIN_VALUE..0L -> "Time to say hello"
        1L -> "Say hello tomorrow"
        else -> "Say hello in $left days"
    }

    fun days(last: Long, now: Long) = ((now - last) / DAY).coerceAtLeast(0)
}
