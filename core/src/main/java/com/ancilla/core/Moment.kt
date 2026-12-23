package com.ancilla.core

import com.ancilla.seed.Days
import com.ancilla.seed.Text
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.Month
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.util.Locale

/**
 * Times, dates and amounts in what they said, worked out by plain rules. A small model reads words well
 * but does sums badly, so it never has to work out "an hour and a half" or "how long until Friday" itself.
 */
object Moment {
    private val CLOCK = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)

    fun clock(t: LocalTime): String = t.format(CLOCK).lowercase(Locale.ENGLISH)

    fun now(at: LocalDateTime): String =
        "Now: ${Days.weekday(at.toLocalDate())} ${at.format(DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH))}, ${clock(at.toLocalTime())}."

    // ------------------------------------------------------------------ numbers

    private val UNITS = listOf("zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve",
        "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen")
    private val TENS = mapOf("twenty" to 20, "thirty" to 30, "forty" to 40, "fifty" to 50, "sixty" to 60, "ninety" to 90)
    private val NUM = "(\\d+(?:\\.\\d+)?|" + (TENS.keys.joinToString("|") { "$it(?:[- ](?:${UNITS.subList(1, 10).joinToString("|")}))?" }) + "|" + UNITS.drop(1).reversed().joinToString("|") + ")"

    private fun value(s: String): Double? {
        s.toDoubleOrNull()?.let { return it }
        val parts = s.lowercase(Locale.ROOT).split(' ', '-')
        val a = TENS[parts[0]] ?: UNITS.indexOf(parts[0]).takeIf { it >= 0 } ?: return null
        return (a + (parts.getOrNull(1)?.let { UNITS.indexOf(it).coerceAtLeast(0) } ?: 0)).toDouble()
    }

    /** Every number they said, in digits or words. */
    fun numbers(said: String): Set<Double> =
        Regex("(?<![\\w.])$NUM(?![\\w])", RegexOption.IGNORE_CASE).findAll(said).mapNotNull { value(it.value) }.toSet()

    private fun re(p: String) = Regex(p, RegexOption.IGNORE_CASE)
    private val HALF_HOUR = re("\\bhalf an? hour\\b|\\bhalf hour\\b")
    private val QUARTERS = re("\\b(three[- ]quarters?|a? ?quarter) (?:of an|an|of the) hour\\b")
    private val COUPLE = re("\\ba couple of (?=hour|min|sec|glass|cup)")
    private val HOURS_HALF = re("\\b(an?|one|$NUM) (?:and a half hours?|hours? and a half)\\b")
    private val HOURS = re("\\b(?:(an?)|$NUM) ?(?:hours?|hrs?|h)\\b")
    private val MINS = re("\\b(?:(an?)|$NUM)[ -]?(?:minutes?|mins?|min|m)\\b")
    private val SECS = re("\\b(?:(an?)|$NUM)[ -]?(?:seconds?|secs?|s)\\b")

    /** How long, in seconds: "an hour and a half", "90 min", "1h 20". Null if they didn't say. */
    fun seconds(said: String): Int? {
        val t = said.replace('’', '\'').replace(COUPLE, "2 ")
        QUARTERS.find(t)?.let { return if (it.value.startsWith("t", true)) 2700 else 900 }
        HOURS_HALF.find(t)?.let { m -> return (((value(m.groupValues[1]) ?: 1.0) + 0.5) * 3600).toInt() }
        var total = 0.0
        var any = false
        fun add(m: MatchResult?, unit: Int) { if (m != null) { total += (if (m.groupValues[1].isNotBlank()) 1.0 else value(m.groupValues[2]) ?: return) * unit; any = true } }
        if (HALF_HOUR.containsMatchIn(t)) { total += 1800; any = true } else add(HOURS.find(t), 3600)
        add(MINS.find(t), 60); add(SECS.find(t), 1)
        return if (any) total.toInt() else null
    }

    /** "10 minutes", "1 hour 30 minutes", "45 seconds". */
    fun long(seconds: Int): String {
        fun n(v: Int, unit: String) = if (v == 0) null else "$v $unit${if (v == 1) "" else "s"}"
        return listOfNotNull(n(seconds / 3600, "hour"), n(seconds % 3600 / 60, "minute"), n(seconds % 60, "second")).joinToString(" ").ifBlank { "0 minutes" }
    }

    private val GLASSES = re("\\b(?:(an?|another)|$NUM)(?: (?:big|small|tall|full|more))? (?:glass(?:es)?|cups?)\\b")
    private val ML = re("\\b(\\d+(?:\\.\\d+)?) ?mls?\\b")
    private val LITRES = re("\\b(?:(half a|an?)|$NUM) ?(?:l|litres?|liters?)\\b")

    /** Water in 250 ml glasses, or null if they didn't say how much. */
    fun glasses(words: String): Double? {
        val said = words.replace(COUPLE, "2 ")
        GLASSES.find(said)?.let { m -> return if (m.groupValues[1].isNotBlank()) 1.0 else value(m.groupValues[2]) }
        ML.find(said)?.let { return it.groupValues[1].toDouble() / 250 }
        LITRES.find(said)?.let { m -> return when { m.groupValues[1].startsWith("half", true) -> 2.0; m.groupValues[1].isNotBlank() -> 4.0; else -> (value(m.groupValues[2]) ?: return null) * 4 } }
        return null
    }

    // ------------------------------------------------------------------ dates

    private val DAY = "(monday|tuesday|wednesday|thursday|friday|saturday|sunday)"
    private val MONTH = "(jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|june?|july?|aug(?:ust)?|sept?(?:ember)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)"
    private val DATED = re("\\b(\\d{1,2})(?:st|nd|rd|th)?(?: of)? $MONTH\\b(?: (\\d{4}))?")
    private val DATED_US = re("\\b$MONTH (\\d{1,2})(?:st|nd|rd|th)?\\b")
    private val ISO = re("\\b(\\d{4})-(\\d{2})-(\\d{2})\\b")
    private val SLASHED = re("\\b(\\d{1,2})/(\\d{1,2})(?:/(\\d{2,4}))?\\b")
    private val IN_DAYS = re("\\bin (an?|$NUM) (day|week)s?\\b")
    private val WEEKDAY = re("\\b(next |this |on |coming )?$DAY\\b")

    private fun month(s: String): Int = Month.entries.first { it.name.startsWith(s.take(3).uppercase(Locale.ROOT)) }.value
    private fun of(y: Int, m: Int, d: Int): LocalDate? = try { LocalDate.of(y, m, d) } catch (e: java.time.DateTimeException) { null }
    /** That day this year, or next year once it has passed. */
    private fun coming(m: Int, d: Int, today: LocalDate): LocalDate? = of(today.year, m, d)?.takeIf { !it.isBefore(today) } ?: of(today.year + 1, m, d)

    /** The coming day they mean: "today", "tomorrow", "Saturday", "26 December", "in 3 days", "2026-12-26". Null if none is named. */
    fun date(said: String, today: LocalDate): LocalDate? {
        ISO.find(said)?.let { m -> return of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt()) }
        DATED.find(said)?.let { m ->
            val (d, mo, y) = m.destructured
            return if (y.isNotBlank()) of(y.toInt(), month(mo), d.toInt()) else coming(month(mo), d.toInt(), today)
        }
        DATED_US.find(said)?.let { m -> return coming(month(m.groupValues[1]), m.groupValues[2].toInt(), today) }
        SLASHED.find(said)?.let { m -> // Australian: day first
            val (d, mo, y) = m.destructured
            if (mo.toInt() !in 1..12) return null
            return if (y.isNotBlank()) of(y.toInt().let { if (it < 100) it + 2000 else it }, mo.toInt(), d.toInt()) else coming(mo.toInt(), d.toInt(), today)
        }
        if (re("\\bday after tomorrow\\b").containsMatchIn(said)) return today.plusDays(2)
        if (re("\\btomorrow\\b").containsMatchIn(said)) return today.plusDays(1)
        if (re("\\b(today|tonight|this (morning|arvo|afternoon|evening))\\b").containsMatchIn(said)) return today
        IN_DAYS.find(said)?.let { m -> return today.plusDays((value(m.groupValues[1]) ?: 1.0).toLong() * if (m.groupValues.last().equals("week", true)) 7 else 1) }
        WEEKDAY.find(said)?.let { m -> return today.with(TemporalAdjusters.next(DayOfWeek.valueOf(m.groupValues[2].uppercase(Locale.ROOT)))) }
        return special(said, today).firstOrNull()?.second
    }

    private fun easter(y: Int): LocalDate {
        val a = y % 19; val b = y / 100; val c = y % 100
        val h = (19 * a + b - b / 4 - (b - (b + 8) / 25 + 1) / 3 + 15) % 30
        val l = (32 + 2 * (b % 4) + 2 * (c / 4) - h - c % 4) % 7
        val m = (a + 11 * h + 22 * l) / 451
        val n = h + l - 7 * m + 114
        return LocalDate.of(y, n / 31, n % 31 + 1)
    }

    private fun special(said: String, today: LocalDate): List<Pair<String, LocalDate>> {
        val t = said.lowercase(Locale.ROOT).replace('’', '\'')
        fun fixed(name: String, m: Int, d: Int, vararg keys: String) = if (keys.any { it in t }) coming(m, d, today)?.let { name to it } else null
        fun easterDay(name: String, off: Long, key: String) = if (key !in t) null else
            name to easter(today.year).plusDays(off).let { if (it.isBefore(today)) easter(today.year + 1).plusDays(off) else it }
        return listOfNotNull(
            if ("christmas eve" in t) fixed("Christmas Eve", 12, 24, "christmas eve") else fixed("Christmas Day", 12, 25, "christmas", "xmas"),
            fixed("Boxing Day", 12, 26, "boxing day"), fixed("New Year's Eve", 12, 31, "new year's eve", "new years eve"),
            if ("eve" in t.substringAfter("new year", "")) null else fixed("New Year's Day", 1, 1, "new year"),
            fixed("Australia Day", 1, 26, "australia day"), fixed("Valentine's Day", 2, 14, "valentine"), fixed("Anzac Day", 4, 25, "anzac"),
            fixed("Halloween", 10, 31, "halloween"),
            easterDay("Good Friday", -2, "good friday"), easterDay("Easter Sunday", 0, "easter"),
        )
    }

    private val AHEAD = re("\\b(how (long|many)|when('s| is| are)?|what (day|date)|until|till|by|due|next|this|on|plan)\\b")
    private val LOOKING_BACK = re("\\b(did|was|were|had|last|ago|yesterday)\\b")

    /** Coming days named in the question, with how far off each one is. */
    fun mentioned(question: String, today: LocalDate): List<String> {
        val q = question.replace('’', '\'')
        if (LOOKING_BACK.containsMatchIn(q) || !AHEAD.containsMatchIn(q)) return emptyList()
        special(q, today).takeIf { it.isNotEmpty() }?.let { all -> return all.map { (n, d) -> if (d == today) "$n is today." else "$n is ${Days.ahead(d, today)}." } }
        val m = listOf(DATED, DATED_US, WEEKDAY).firstNotNullOfOrNull { it.find(q) } ?: return emptyList()
        val d = date(m.value, today) ?: return emptyList()
        return listOf("${m.value.trim().removePrefix("on ").replaceFirstChar { it.uppercase() }}: that's ${Days.ahead(d, today)}.")
    }

    // ------------------------------------------------------------------ times

    private val HAS_HALF = re("\\d ?(a\\.?m|p\\.?m)\\b|\\b(morning|afternoon|arvo|evening|night|tonight|noon|midday|midnight|o'clock at)\\b")

    /**
     * When a reminder should go off. [at] is the time the model read, [day] the day it read, [said] their own words.
     * "At 5" with no am or pm means the next 5 o'clock to come. Null when no time can be made out.
     */
    fun due(at: String, day: String, said: String, now: LocalDateTime): LocalDateTime? {
        val t = time(at) ?: return null
        val named = date(said, now.toLocalDate()) ?: date(day, now.toLocalDate())
        val today = named == null || named == now.toLocalDate()
        if (!today) return named!!.atTime(t)
        val first = now.toLocalDate().atTime(t)
        if (!HAS_HALF.containsMatchIn(said) && t.hour in 1..12) {
            val both = listOf(now.toLocalDate().atTime(t.withHour(t.hour % 12)), now.toLocalDate().atTime(t.withHour(t.hour % 12 + 12)))
            both.firstOrNull { it.isAfter(now) }?.let { return it }
        }
        return if (first.isAfter(now)) first else first.plusDays(1)
    }

    fun time(s: String): LocalTime? {
        val m = re("^\\s*(\\d{1,2})(?:[:.](\\d{2}))?\\s*(a\\.?m\\.?|p\\.?m\\.?)?\\s*$").find(s) ?: return null
        var h = m.groupValues[1].toInt()
        val min = m.groupValues[2].ifBlank { "0" }.toInt()
        if (m.groupValues[3].startsWith("p", true) && h < 12) h += 12
        if (m.groupValues[3].startsWith("a", true) && h == 12) h = 0
        return if (h in 0..23 && min in 0..59) LocalTime.of(h, min) else null
    }

    private const val HOUR = "(\\d{1,2}|twelve|eleven|ten|nine|eight|seven|six|five|four|three|two|one)"
    private val PAST_TO = re("\\b(half|(?:a )?quarter|twenty[- ]five|twenty|ten|five|\\d{1,2})(?: minutes?)? (past|to|before|after) $HOUR\\b(?! ?(?:min|hour|hr|sec|rep|set|day|week|km))")
    private val DIGITAL = re("\\b(\\d{1,2})[:.](\\d{2}) ?(a\\.?m|p\\.?m)?\\b")
    private val ON_HOUR = re("\\b(?:at|for|by|around|about) $HOUR(?: o'?clock)?(?: ?(a\\.?m|p\\.?m)\\b| in the \\w+|(?= (?:tomorrow|tonight|today|to (?!\\d)|on|this|please|and|every|sharp)|\\s*$|[,.!?]))|\\b(\\d{1,2}) ?(a\\.?m|p\\.?m)\\b")
    private val AFTERNOON = re("\\b(afternoon|arvo|evening|tonight|night)\\b")

    /** A time said in words or digits ("ten to six", "5.15am", "at 7"), or null if there isn't exactly one kind of it. With no am or pm it's a morning hour. */
    fun spoken(said: String): LocalTime? {
        val t = said.replace('’', '\'')
        fun half(h: Int, m: Int, mark: String): LocalTime? = when {
            h !in 0..23 || m !in 0..59 -> null
            mark.startsWith("p", true) && h < 12 -> LocalTime.of(h + 12, m)
            mark.startsWith("a", true) && h == 12 -> LocalTime.of(0, m)
            mark.isEmpty() && h in 1..11 && AFTERNOON.containsMatchIn(t) -> LocalTime.of(h + 12, m)
            else -> LocalTime.of(h, m)
        }
        PAST_TO.find(t)?.let { m ->
            val h = value(m.groupValues[3])?.toInt()?.takeIf { it in 1..12 } ?: return null
            val mins = when { m.groupValues[1].equals("half", true) -> 30; "quarter" in m.groupValues[1].lowercase() -> 15; else -> value(m.groupValues[1])?.toInt() ?: return null }
            val back = m.groupValues[2].lowercase().let { it == "to" || it == "before" }
            return half(h, 0, Regex("(?i)\\b[ap]\\.?m\\b").find(t, m.range.last)?.value ?: "")?.let { if (back) it.minusMinutes(mins.toLong()) else it.plusMinutes(mins.toLong()) }
        }
        DIGITAL.find(t)?.let { m -> return half(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3]) }
        if (re("\\b(midday|noon)\\b").containsMatchIn(t)) return LocalTime.NOON
        if (re("\\bmidnight\\b").containsMatchIn(t)) return LocalTime.MIDNIGHT
        return ON_HOUR.find(t)?.let { m ->
            val h = value(m.groupValues[1].ifBlank { m.groupValues[3] })?.toInt() ?: return null
            half(h, 0, m.groupValues[2].ifBlank { m.groupValues[4] })
        }
    }

    /** The time the model read, unless their own words plainly say another. The model may still know which half of the day is meant. */
    fun check(at: String, said: String): String {
        val theirs = spoken(said) ?: return at
        val read = time(at)
        val same = read != null && read.minute == theirs.minute && read.hour % 12 == theirs.hour % 12
        return if (same && (read == theirs || !HAS_HALF.containsMatchIn(said))) at else String.format(Locale.ROOT, "%02d:%02d", theirs.hour, theirs.minute)
    }

    /** "at 5:00 pm today", "at 9:00 am tomorrow, Thursday 24 December". */
    fun at(t: LocalDateTime, today: LocalDate): String = "at ${clock(t.toLocalTime())} " + when (ChronoUnit.DAYS.between(today, t.toLocalDate())) {
        0L -> "today"
        1L -> "tomorrow"
        else -> "on ${Days.weekday(t.toLocalDate())} ${Text.stamp(t.atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()).substringBeforeLast(' ')}"
    }
}
