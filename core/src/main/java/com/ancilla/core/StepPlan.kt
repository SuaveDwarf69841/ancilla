package com.ancilla.core

import com.ancilla.core.CoreDb.Goal
import com.ancilla.seed.About
import com.ancilla.seed.Text
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/**
 * How a goal becomes something to do today. Plain rules with no model and no Android, so the build can test them.
 *
 * Every goal has one next step. A day gets one step, or as many as you usually finish, up to three. A step you
 * don't get to moves on by itself and the day never grows to make up for it. One that has moved on three times
 * isn't put in front of you again: Leaf asks whether to make it smaller instead.
 */
object StepPlan {
    const val MOST = 3
    const val STUCK = 3
    /** A day runs until 4 am, so a late night still counts as the evening before. */
    private const val DAY_STARTS = 4L
    /** Below this readiness the day gets one step only. */
    private const val LOW_REST = 40

    /** What kind of day it is, as far as the parts know. */
    data class DayKind(val rest: Int? = null, val trip: Boolean = false) { val low get() = rest != null && rest < LOW_REST }

    fun dayOf(now: LocalDateTime): LocalDate = now.minusHours(DAY_STARTS).toLocalDate()

    fun isStep(g: Goal) = g.level == "day" || g.level == "week"

    // ---- the ladder

    private fun rank(g: Goal) = when (g.level) { "day" -> 0; "week" -> 1; "month" -> 2; else -> 3 }

    /** The open goals and steps as a tree. A step whose goal has gone stands on its own. */
    class Tree(open: List<Goal>) {
        private val byId = open.associateBy { it.id }
        private val kids = open.groupBy { it.parent }
        val roots = open.filter { it.parent == null || it.parent !in byId }

        fun children(g: Goal): List<Goal> = (kids[g.id] ?: emptyList()).sortedWith(compareBy({ rank(it) }, { it.id }))

        /** Steps that can be done now, in order. A step with a smaller step under it waits for that one. */
        fun ready(g: Goal): List<Goal> {
            val c = children(g)
            return if (c.isEmpty()) (if (isStep(g)) listOf(g) else emptyList()) else c.flatMap { ready(it) }
        }

        fun next(g: Goal): Goal? = ready(g).firstOrNull()

        /** How many are under it, however deep. */
        fun below(g: Goal): Int = children(g).sumOf { 1 + below(it) }

        fun root(g: Goal): Goal { var r = g; while (true) r = byId[r.parent ?: return r] ?: return r }
    }

    // ---- what usually works for this person

    /** When each step was finished, oldest first. */
    fun finished(all: List<Goal>, zone: ZoneId = ZoneId.systemDefault()): List<LocalDateTime> =
        all.filter { it.status == "done" && isStep(it) && it.doneAt > 0 }.map { LocalDateTime.ofInstant(Instant.ofEpochMilli(it.doneAt), zone) }.sorted()

    private fun days(history: List<LocalDateTime>, today: LocalDate, back: Long) =
        history.map { dayOf(it) }.filter { it.isBefore(today) && !it.isBefore(today.minusDays(back)) }

    /** How many steps a day usually holds: one until there is enough to go on. */
    fun room(history: List<LocalDateTime>, today: LocalDate): Int {
        val perDay = days(history, today, 28).groupingBy { it }.eachCount().values.sorted()
        return if (perDay.size < 5) 1 else perDay[(perDay.size - 1) / 2].coerceIn(1, MOST)
    }

    /** Weekdays that never see a step finished. Needs ten good days over a month before it says anything. */
    fun offDays(history: List<LocalDateTime>, today: LocalDate): Set<DayOfWeek> {
        val d = days(history, today, 56).distinct()
        if (d.size < 10 || d.min().isAfter(today.minusDays(28))) return emptySet()
        return DayOfWeek.entries.toSet() - d.map { it.dayOfWeek }.toSet()
    }

    /** The weekdays that work best, best first. */
    fun bestDays(history: List<LocalDateTime>, today: LocalDate): List<DayOfWeek> {
        val d = days(history, today, 56).distinct()
        if (d.size < 8) return emptyList()
        return d.groupingBy { it.dayOfWeek }.eachCount().filter { it.value >= 3 }.entries.sortedByDescending { it.value }.map { it.key }.take(2)
    }

    /** Roughly when steps get finished, to the half hour, or null if it varies too much to say. */
    fun usualTime(history: List<LocalDateTime>, today: LocalDate): LocalTime? {
        val since = today.minusDays(56)
        val m = history.filter { !dayOf(it).isBefore(since) }.map { it.minusHours(DAY_STARTS).toLocalTime().let { t -> t.hour * 60 + t.minute } }.sorted()
        if (m.size < 6 || m[m.size * 3 / 4] - m[m.size / 4] > 240) return null
        return LocalTime.MIDNIGHT.plusHours(DAY_STARTS).plusMinutes((m[m.size / 2] + 15) / 30 * 30L)
    }

    // ---- the plan for a day

    /** Where a step goes: [day] is null when it waits its turn. */
    data class Move(val id: Long, val day: LocalDate?, val moved: Int)

    /**
     * Lays out [today]. Steps you put on today stay. Missed ones move on: what you wrote for yourself comes
     * along (three at most), and so does a goal's step unless today isn't a day for it. Then, if there is
     * still room, the goal that has waited longest gets its next step in.
     */
    fun plan(all: List<Goal>, today: LocalDate, kind: DayKind = DayKind(), zone: ZoneId = ZoneId.systemDefault()): List<Move> {
        val open = all.filter { it.status == "open" }
        val tree = Tree(open)
        val history = finished(all, zone)
        val free = kind.trip || today.dayOfWeek in offDays(history, today)
        val out = ArrayList<Move>()
        val placed = open.filter { it.day == today && isStep(it) }.toMutableList()
        val missed = open.filter { it.day != null && it.day.isBefore(today) && isStep(it) }.sortedWith(compareByDescending<Goal> { it.day }.thenBy { it.id })
        for (g in missed) {
            if (tree.children(g).isNotEmpty()) { out.add(Move(g.id, null, g.moved)); continue } // its smaller step is the one that counts
            val moved = g.moved + 1
            val own = tree.root(g).id == g.id
            val comes = moved < STUCK && if (own) placed.size < MOST else !free && placed.size < (if (kind.low) 1 else MOST)
            out.add(Move(g.id, if (comes) today else null, moved))
            if (comes) placed.add(g)
        }
        if (free) return out
        val room = if (kind.low) 1 else room(history, today)
        val skip = missed.map { it.id }.toSet()
        for (g in waiting(all, placed, zone)) {
            if (placed.size >= room) break
            if (g.id in skip) continue
            out.add(Move(g.id, today, g.moved)); placed.add(g)
        }
        return out
    }

    /**
     * The next step of every goal not already in [placed], longest-waiting goal first. A goal whose next step has
     * its own day, or keeps moving on, isn't jumped ahead of: its later steps may depend on that one.
     */
    fun waiting(all: List<Goal>, placed: List<Goal>, zone: ZoneId = ZoneId.systemDefault()): List<Goal> {
        val tree = Tree(all.filter { it.status == "open" })
        val busy = placed.map { tree.root(it).id }.toSet()
        val byId = all.associateBy { it.id }
        val touched = HashMap<Long, Long>()
        for (d in all) if (d.status == "done") {
            var g: Goal? = d
            while (g != null) { touched[g.id] = maxOf(touched[g.id] ?: 0, d.doneAt); g = g.parent?.let { byId[it] } }
        }
        return tree.roots.filter { it.id !in busy }.mapNotNull { r -> tree.next(r)?.let { r to it } }
            .filter { (_, s) -> s.day == null && s.moved < STUCK }
            .sortedWith(compareBy({ touched[it.first.id] ?: 0L }, { it.first.id })).map { it.second }
    }

    /** The same goals as they would be after [moves], to look at a day without settling it. */
    fun after(all: List<Goal>, moves: List<Move>): List<Goal> {
        val m = moves.associateBy { it.id }
        return all.map { g -> m[g.id]?.let { g.copy(day = it.day, moved = it.moved) } ?: g }
    }

    /** What's on for [day]: steps toward a goal first, then the rest. */
    fun on(all: List<Goal>, day: LocalDate): List<Goal> {
        val tree = Tree(all.filter { it.status == "open" })
        return tree.roots.flatMap { tree.ready(it) }.filter { it.day == day }.sortedWith(compareBy({ tree.root(it).id == it.id }, { it.id }))
    }

    /** Steps that keep moving on, so are due a kinder look rather than another day. */
    fun stuck(all: List<Goal>): List<Goal> {
        val tree = Tree(all.filter { it.status == "open" })
        return tree.roots.flatMap { tree.ready(it) }.filter { it.moved >= STUCK && it.day == null }.sortedByDescending { it.moved }
    }

    /** A goal their question names, as a plain answer to "what's next for the markets?". */
    fun named(open: List<Goal>, question: String, today: LocalDate): List<String> {
        val tree = Tree(open)
        return open.filter { !isStep(it) && About.names(question, it.title) }.take(2).map { g ->
            "What's next for their goal \"${g.title.trimEnd('.', ' ')}\": " + (tree.next(g)?.let { s -> s.title.trimEnd('.', ' ') + (s.day?.let { " (${dayPhrase(maxOf(it, today), today)})" } ?: "") } ?: "no step chosen yet") + "."
        }
    }

    /** What Talk may say about the goals: today's steps ([on]), what's finished, then each goal with the step that comes next. */
    fun facts(open: List<Goal>, on: List<Goal>, done: List<Goal>, today: LocalDate): List<String> {
        val tree = Tree(open)
        if (tree.roots.isEmpty() && done.isEmpty()) return listOf("Goals: none set.")
        fun t(g: Goal) = g.title.trimEnd('.', ' ')
        fun at(g: Goal) = g.day?.let { " (${dayPhrase(maxOf(it, today), today)})" } ?: ""
        val (own, goals) = tree.roots.partition { isStep(it) }
        val shown = on.map { it.id }.toSet()
        val other = own.filter { it.id !in shown }.sortedBy { it.day ?: LocalDate.MAX }
        return listOfNotNull(
            // The number first: asked for "the steps", a small model otherwise gives the first and stops.
            if (on.isEmpty()) "Steps for today: none." else "${on.size} step${if (on.size == 1) "" else "s"} for today: ${on.joinToString("; ") { t(it) }}.",
            if (done.isEmpty()) null else "${done.size} step${if (done.size == 1) "" else "s"} finished today: ${done.joinToString("; ") { t(it) }}.",
        ) + goals.take(5).map { g ->
            "Goal${when (g.level) { "month" -> " for this month"; "year" -> " for this year"; "life" -> " for life"; else -> "" }}: ${t(g)}. " +
                (tree.next(g)?.let { "Next step: ${t(it)}${at(it)}." } ?: "It has no next step yet.")
        } + listOfNotNull(if (other.isEmpty()) null else "Other steps: ${other.take(5).joinToString("; ") { t(it) + at(it) }}.")
    }

    // ---- days and times in words

    fun dayWord(day: LocalDate, today: LocalDate): String = when (val n = java.time.temporal.ChronoUnit.DAYS.between(today, day)) {
        0L -> "Today"
        1L -> "Tomorrow"
        in 2L..6L -> name(day.dayOfWeek)
        else -> day.format(DateTimeFormatter.ofPattern(if (n in -300..300) "d MMMM" else "d MMMM yyyy", Locale.ENGLISH))
    }

    /** The same, inside a sentence. */
    fun dayPhrase(day: LocalDate, today: LocalDate): String = dayWord(day, today).let { if (day.isBefore(today.plusDays(2))) it.lowercase() else it }

    fun name(d: DayOfWeek): String = d.getDisplayName(TextStyle.FULL, Locale.ENGLISH)

    fun clock(t: LocalTime): String = t.format(DateTimeFormatter.ofPattern(if (t.minute == 0) "h a" else "h:mm a", Locale.ENGLISH)).lowercase(Locale.ENGLISH)

    fun size(minutes: Int): String = if (minutes <= 0) "" else "about $minutes min"

    /** A title inside a sentence: "Sort the rough" becomes "sort the rough", but "ATO form" stays as it is. */
    fun soft(title: String): String = if (title.length > 1 && title[1].isUpperCase()) title else title.replaceFirstChar { it.lowercase() }

    data class Choice(val day: LocalDate, val label: String, val why: String = "")

    /** Days worth offering when a step needs another one, without repeating any. */
    fun choices(history: List<LocalDateTime>, today: LocalDate): List<Choice> {
        fun coming(d: DayOfWeek) = (1L..7L).map { today.plusDays(it) }.first { it.dayOfWeek == d }
        val out = ArrayList<Choice>()
        out.add(Choice(today.plusDays(1), "Tomorrow"))
        for (d in bestDays(history, today)) out.add(Choice(coming(d), name(d), "${name(d)}s often work for you"))
        out.add(Choice(coming(DayOfWeek.SATURDAY), "Saturday"))
        out.add(Choice(today.plusDays(7), "In a week", name(today.dayOfWeek)))
        return out.distinctBy { it.day }.sortedBy { it.day }
    }

    /** A day said in words, like "tomorrow", "thursday" or "2027-01-14". Null day means it waits its turn; null answer, not understood. */
    fun dayFrom(said: String, today: LocalDate): Pair<LocalDate?, Boolean> {
        val s = said.trim().lowercase(Locale.ENGLISH).removePrefix("on ").removePrefix("next ").removePrefix("this ").trim()
        val d = when (s) {
            "today", "tonight", "now" -> today
            "tomorrow" -> today.plusDays(1)
            "weekend" -> (1L..7L).map { today.plusDays(it) }.first { it.dayOfWeek == DayOfWeek.SATURDAY }
            "week" -> today.plusDays(7)
            "later", "someday", "sometime", "whenever", "no day" -> return null to true
            else -> DayOfWeek.entries.firstOrNull { s == name(it).lowercase(Locale.ENGLISH) || s == name(it).lowercase(Locale.ENGLISH).take(3) }
                ?.let { w -> (1L..7L).map { today.plusDays(it) }.first { it.dayOfWeek == w } }
                ?: try { LocalDate.parse(s) } catch (e: Exception) { null }
        }
        return if (d == null || d.isBefore(today)) null to false else d to true
    }

    // ---- breaking a goal down

    data class Piece(val title: String, val minutes: Int = 0)

    /** A goal broken down: milestones about a month apart, a few steps in order, and one small one to begin with. */
    data class Draft(val milestones: List<String>, val steps: List<Piece>, val first: Piece?) {
        val empty get() = milestones.isEmpty() && steps.isEmpty() && first == null
    }

    private val LINE = Regex("^[\\s\\-*•#\\d.)]*(MONTH|WEEK|TODAY)\\s*\\d*\\s*[:\\-–]\\s*(.+)$", RegexOption.IGNORE_CASE)
    private val SIZE = Regex("\\s*[|(,–-]\\s*(?:about |around |~)?(\\d{1,3})\\s*(?:min(?:ute)?s?\\.?)?\\s*\\)?\\s*$", RegexOption.IGNORE_CASE)
    private val SAID_MINUTES = Regex("\\d\\s*min(ute)?s?\\b", RegexOption.IGNORE_CASE)

    /** One step as a model wrote it, tidied: no marks, no size on the end, no placeholder. */
    fun piece(raw: String): Piece? {
        var s = raw.replace("**", "").trim().trim('"', '“', '”')
        var min = 0
        SIZE.find(s)?.let { m ->
            // A number on the end is only a size when it's written like one: "| 15", "(15 min)", ", 15 minutes".
            if ("|" in m.value || SAID_MINUTES.containsMatchIn(m.value)) { min = m.groupValues[1].toInt(); s = s.substring(0, m.range.first) }
        }
        s = s.trim().trimEnd('|', '.', ',', ';').trim().trim('"', '“', '”').trim()
        if (s.count { it.isLetter() } < 3 || s.startsWith("<")) return null
        return Piece(Text.clip(s.replaceFirstChar { it.uppercase() }, 120), if (min in 1..240) min else 0)
    }

    fun parse(reply: String, goal: String): Draft {
        val seen = hashSetOf(goal.trim().lowercase())
        val months = ArrayList<String>(); val weeks = ArrayList<Piece>(); var first: Piece? = null
        for (line in reply.lines()) {
            val m = LINE.find(line.replace("**", "")) ?: continue
            val p = piece(m.groupValues[2]) ?: continue
            if (!seen.add(p.title.lowercase())) continue
            when (m.groupValues[1].uppercase()) {
                "MONTH" -> if (months.size < 2) months.add(p.title)
                "WEEK" -> if (weeks.size < 3) weeks.add(p)
                else -> if (first == null) first = p.copy(minutes = if (p.minutes in 1..15) p.minutes else 10)
            }
        }
        return Draft(months, weeks, first)
    }

    // ---- finding a step by what was said

    /** The step they mean. More than one means it isn't clear; none means nothing fits. */
    fun match(open: List<Goal>, said: String): List<Goal> = match(open.filter { isStep(it) }, said) { it.title }

    fun <T> match(steps: List<T>, said: String, title: (T) -> String): List<T> {
        val s = said.trim().trim('"', '.').lowercase()
        if (s.isEmpty()) return emptyList()
        steps.filter { title(it).lowercase() == s }.takeIf { it.isNotEmpty() }?.let { return it.take(1) }
        steps.filter { title(it).lowercase().contains(s) }.takeIf { it.isNotEmpty() }?.let { return it }
        val want = Text.terms(s).map { Text.stem(it) }.toSet()
        if (want.isEmpty()) return emptyList()
        val scored = steps.map { g -> g to Text.terms(title(g)).map { Text.stem(it) }.toSet().let { t -> t.count { it in want } / want.size.toDouble() } }
        val best = scored.maxOfOrNull { it.second } ?: 0.0
        return if (best < 0.5) emptyList() else scored.filter { it.second == best }.map { it.first }
    }
}
