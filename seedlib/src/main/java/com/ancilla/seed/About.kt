package com.ancilla.seed

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * What a message is about, so each part can hand over the records that answer it, and say plainly
 * when there are none. Plain word rules, checked by unit tests on every build.
 */
object About {
    const val SLEEP = "sleep"
    const val TRAINING = "training"
    const val BODY = "body"          // steps, heart rate, weight
    const val WATER = "water"
    const val FOOD = "food"
    const val MOOD = "mood"
    const val HABITS = "habits"
    const val SCREEN = "screen"
    const val FOCUS = "focus"
    const val BUSINESS = "business"
    const val GOALS = "goals"
    const val STUDY = "study"
    const val PROJECTS = "projects"
    const val TRIPS = "trips"
    const val REMINDERS = "reminders"
    const val LISTS = "lists"
    /** The day as a whole: "what should I do first?", "how did today go?" */
    const val DAY = "day"

    /** Topics each part keeps records on. */
    val OF_BODY = setOf(SLEEP, TRAINING, BODY, WATER, FOOD)
    val OF_MIND = setOf(MOOD, HABITS, SCREEN, FOCUS)
    val OF_KNOWLEDGE = setOf(STUDY, PROJECTS, TRIPS)
    val ALL = OF_BODY + OF_MIND + OF_KNOWLEDGE + setOf(BUSINESS, GOALS, REMINDERS, LISTS, DAY)

    private fun re(words: String) = Regex("\\b($words)\\b", RegexOption.IGNORE_CASE)

    private val WORDS = listOf(
        SLEEP to re("nightwise|caffeine|coffee|sleep\\w*|slept|asleep|bed|bedtime|naps?|napped|insomnia|wind(ing)? down|rested|tired|exhausted|woke|wake up"),
        TRAINING to re("train(ed|ing)?|workouts?|work(ed|ing)? out|exercis\\w*|gym|push-?ups?|pull-?ups?|chin-?ups?|squats?|planks?|reps|runs?|running|ran|rowing|muscles?|deload|readiness|recover\\w*|sore|fitness|session"),
        BODY to re("steps|walk(s|ed|ing)?|heart( rate)?|pulse|bpm|weigh(t|s|ed)?|kilos?|kgs?|my health"),
        WATER to re("water|hydrat\\w*|drank"),
        FOOD to re("daily ?log|eat(en|ing)?|ate|food|calories|kcal|protein|breakfast|lunch|dinner|meals?|diet|nutrition"),
        MOOD to re("moods?|feel(s|ing|ings)?|felt|happy|happier|sad|anxious|anxiety|stress(ed)?|flat|lonely|overwhelmed"),
        HABITS to re("habits?|routines?"),
        SCREEN to re("screen( time)?|phone|scroll(ed|ing)?|social media|instagram|tiktok|facebook|youtube|reddit"),
        FOCUS to re("focus(ed|ing)?|concentrat\\w*|distract\\w*|procrastinat\\w*"),
        BUSINESS to re("business|jobs?|customers?|clients?|invoices?|sales?|sold|sell(ing)?|stock|orders?|earn(ed|ings)?|income|revenue|gst|bas|pric(e|es|ing)|market stall|markets"),
        GOALS to re("goals?|working towards?|targets?|ambitions?|milestones?|(next|open|my) steps?|steps? (for|left)"),
        STUDY to re("study(ing)?|studied|learn(t|ed|ing)?|cards?|flash ?cards?|quiz(zes)?|revis(e|ion)|lessons?|learning path"),
        PROJECTS to re("projects?|bench|workshop|unfinished"),
        TRIPS to re("trips?|fossick\\w*|prospect(ing)?|detecting|finds?|field ?work|rock (and|&) gem"),
        LISTS to re("lists?|shopping|groceries|buy|got (the|some)|need (to get|more)"),
        REMINDERS to re("reminders?|remind(ed)?|timers?|alarms?"),
    )

    private val WHOLE_DAY = Regex(
        "\\b(what (should|shall|can|do|must) i (do|start|work|focus|tackle|get)|plan (my|the|out) (day|morning|afternoon|evening|week)|plan for (today|tomorrow)|" +
            "how (did|was|is|'s|has) (today|my day|the day|my week)|how am i (doing|going|tracking)|how have i been|what('s| is) (on|next|important|my next|the plan)|" +
            "what matters|priorit\\w+|brief me|catch me up|sort (today|my day) out|next (small )?step|worth remembering)\\b", RegexOption.IGNORE_CASE)

    fun of(text: String): Set<String> {
        val t = text.replace('’', '\'')
        val out = LinkedHashSet<String>()
        for ((topic, words) in WORDS) if (words.containsMatchIn(t)) out.add(topic)
        if (WHOLE_DAY.containsMatchIn(t)) out.add(DAY)
        return out
    }

    private val THEM = Regex("\\b(i|i'm|i've|i'd|i'll|im|ive|me|my|mine|we|our|us)\\b", RegexOption.IGNORE_CASE)

    /** The message is about the person rather than the world: "what's my ring size?", not "what's an agate?". */
    fun them(text: String): Boolean = THEM.containsMatchIn(text.replace('’', '\''))

    /** True when [text] names [name], in full or by one of its telling words: "how's the opal going?" names "Opal pendant". */
    fun names(text: String, name: String): Boolean {
        val said = Text.terms(text).map { Text.stem(it) }.toSet()
        val its = Text.terms(name).filter { !Text.generic(it) }.ifEmpty { Text.terms(name) }.map { Text.stem(it) }
        return its.isNotEmpty() && its.any { it in said }
    }
}

/** Dates in plain words, so the model never has to work one out. */
object Days {
    private val FULL = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ENGLISH)
    private val SHORT = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

    fun weekday(d: LocalDate): String = d.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.ENGLISH)

    /** A recent day: "today", "yesterday", "Monday" within the week, else "3 Nov" (with the year when it isn't this one). */
    fun past(d: LocalDate, today: LocalDate): String = when (ChronoUnit.DAYS.between(d, today)) {
        0L -> "today"
        1L -> "yesterday"
        in 2L..6L -> weekday(d)
        else -> d.format(SHORT) + if (d.year == today.year) "" else " ${d.year}"
    }

    /** "today", "tomorrow", or "Saturday 26 December, in 3 days". */
    fun ahead(d: LocalDate, today: LocalDate): String = when (val n = ChronoUnit.DAYS.between(today, d)) {
        0L -> "today"
        1L -> "tomorrow, ${d.format(FULL)}"
        else -> "${d.format(FULL)}${if (d.year == today.year) "" else " ${d.year}"}, " + if (n > 0) "in $n days" else "${-n} days ago"
    }

    /** "last night" style line of values, newest first: "yesterday 6.8 h, Monday 7.9 h, Sunday not recorded". */
    fun list(values: List<Pair<LocalDate, String?>>, today: LocalDate): String =
        values.joinToString(", ") { (d, v) -> "${past(d, today)} ${v ?: "not recorded"}" }
}
