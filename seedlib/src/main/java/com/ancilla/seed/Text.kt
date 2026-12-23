package com.ancilla.seed

import java.text.SimpleDateFormat
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Date
import java.util.Locale
import kotlin.math.sqrt

/** Human names and formatting for the daily metrics the seeds share. */
object Metrics {
    private val LABELS = mapOf(
        "steps" to "steps",
        "sleep_h" to "sleep",
        "hr_avg" to "average heart rate",
        "rhr" to "resting heart rate",
        "kcal" to "calories eaten",
        "protein_g" to "protein",
        "exercise_min" to "exercise time",
        "mood" to "mood",
        "away_hours" to "time away from home",
        "places" to "places visited",
        "screen_min" to "screen time",
        "social_min" to "time in social & messaging apps",
        "notes" to "notes written",
    )

    fun label(key: String): String = LABELS[key] ?: key.replace('_', ' ')

    fun fmt(key: String, v: Double): String = when (key) {
        "steps" -> String.format("%,d steps", v.toLong())
        "sleep_h" -> String.format("%.1f h", v)
        "hr_avg", "rhr" -> String.format("%d bpm", v.toLong())
        "kcal" -> String.format("%,d kcal", v.toLong())
        "protein_g" -> String.format("%d g", v.toLong())
        "exercise_min", "screen_min", "social_min" -> String.format("%d min", v.toLong())
        "away_hours" -> String.format("%.1f h", v)
        "mood" -> String.format("%.0f/5", v)
        else -> String.format("%.1f", v)
    }
}

object Text {
    private val SPLIT = Regex("[^\\p{L}\\p{N}]+")

    private val STOP = setOf(
        "the", "and", "for", "are", "but", "not", "you", "all", "any", "can", "had", "her", "was", "one",
        "our", "out", "day", "get", "has", "him", "his", "how", "man", "new", "now", "old", "see", "two",
        "way", "who", "boy", "did", "its", "let", "put", "say", "she", "too", "use", "that", "with", "have",
        "this", "will", "your", "from", "they", "know", "want", "been", "good", "much", "some", "time",
        "very", "when", "come", "here", "just", "like", "long", "make", "many", "more", "only", "over",
        "such", "take", "than", "them", "well", "were", "what", "into", "also", "then", "there", "these",
        "would", "could", "should", "about", "which", "their", "other", "after", "where", "while", "being",
        "because", "today", "yesterday", "really", "think", "thing", "things", "something", "maybe",
        "still", "even", "back", "going", "doing", "does", "dont", "didnt", "cant", "ive", "im", "isnt",
        "wasnt", "youre", "theyre", "thats", "whats", "lets", "got", "gonna", "yeah", "okay", "asked",
        "answer", "tell", "said", "says",
    )

    /** Everyday and app words that make poor topics to watch ("reminder", "leaf", "data"…). */
    private val GENERIC = setOf(
        "leaf", "reminder", "reminders", "remind", "data", "set", "app", "apps", "access", "note", "notes",
        "memory", "memories", "chat", "mood", "timer", "alarm", "goal", "goals", "step", "steps", "focus",
        "today", "tomorrow", "week", "weeks", "month", "morning", "night", "evening", "work", "done", "need",
        "feel", "feeling", "felt", "help", "next", "first", "last", "start", "stop", "open", "list", "card",
        "cards", "plan", "check", "update", "test", "phone", "watch", "buds", "voice", "part", "parts",
        "core", "body", "mind", "knowledge", "people", "person", "place", "home", "minutes", "hours", "hour",
        "little", "great", "better", "best", "right", "sure", "keep", "trying", "try", "able", "every",
        "again", "around", "nothing", "everything", "anything", "someone", "pretty", "quite", "bit", "lot",
        "please", "thanks", "thank", "hello", "actually", "probably", "definitely", "maybe", "finish", "finished",
        "question", "skill", "skills", "journal", "playbook", "version", "error", "button", "screen", "setting",
        "settings", "notification", "file", "files", "message", "talk", "look", "show", "give", "made", "using",
        "used", "went", "left", "came", "took", "call", "called", "found", "find", "change", "different", "same",
        "small", "whole", "half", "end", "during", "before", "later", "soon", "always", "never", "often", "enough",
        "another", "each", "both", "since", "until", "without", "making", "getting", "having", "couple", "kind",
        "stuff", "idea", "point", "problem", "answer", "might", "must", "life", "year", "years", "days", "times",
        "learn", "session", "sessions", "progress", "important", "remember", "forget", "happy", "tired", "busy", "able",
    )

    /** An everyday or app word, in any of its forms ("work", "working"). */
    fun generic(term: String): Boolean {
        val t = term.lowercase(Locale.ROOT)
        return t in STOP || t in GENERIC || stem(t) in GENERIC || singular(t) in GENERIC
    }

    /** True when a word is specific enough to be a topic Knowledge keeps an eye on. */
    fun watchable(term: String): Boolean {
        val t = term.lowercase(Locale.ROOT)
        return t.length >= 4 && !generic(t) && !t.any(Char::isDigit)
    }

    /**
     * A rough word stem so "running", "runs" and "ran"-free variants like "pullups"/"pull" meet:
     * strips common English endings, keeping at least 4 letters.
     */
    fun stem(w: String): String {
        val t = w.lowercase(Locale.ROOT)
        for (suf in listOf("ingly", "ings", "ing", "edly", "ies", "ied", "ers", "er", "ed", "es", "ly", "s")) {
            if (t.endsWith(suf) && t.length - suf.length >= 4) {
                val base = t.dropLast(suf.length)
                return if (suf == "ies" || suf == "ied") base + "y" else base
            }
        }
        return t
    }

    /** "agates" and "agate" are one thing; "glass" stays as it is. */
    fun singular(w: String): String = when {
        w.length > 4 && w.endsWith("ies") -> w.dropLast(3) + "y"
        w.length > 4 && w.endsWith("s") && !w.endsWith("ss") && !w.endsWith("us") && !w.endsWith("is") -> w.dropLast(1)
        else -> w
    }

    /** Meaningful lowercase words from a piece of text. */
    fun terms(s: String): List<String> =
        s.lowercase(Locale.ROOT).replace("'", "").replace("’", "").split(SPLIT)
            .filter { it.length >= 3 && it !in STOP && !it.all(Char::isDigit) }

    fun clip(s: String, n: Int): String = if (s.length <= n) s else s.take(n - 1).trimEnd() + "…"

    /** How long ago, the way a person would say it. */
    fun ago(ts: Long, now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): String {
        if (ts <= 0) return "never"
        val m = (now - ts) / 60_000
        fun day(t: Long) = Instant.ofEpochMilli(t).atZone(zone).toLocalDate()
        val days = ChronoUnit.DAYS.between(day(ts), day(now))
        fun some(n: Long, unit: String) = "$n $unit${if (n == 1L) "" else "s"} ago"
        return when {
            m < 1 -> "just now"
            m < 60 -> "$m min ago"
            days == 0L || m < 6 * 60 -> some(m / 60, "hour")
            days == 1L -> "yesterday"
            days < 14 -> some(days, "day")
            days < 60 -> some(days / 7, "week")
            else -> some(days / 30, "month")
        }
    }

    fun stamp(ts: Long): String = SimpleDateFormat("d MMM HH:mm", Locale.getDefault()).format(Date(ts))

    fun pearson(xs: List<Double>, ys: List<Double>): Double {
        val n = xs.size
        if (n < 3 || n != ys.size) return 0.0
        val mx = xs.average()
        val my = ys.average()
        var sxy = 0.0; var sxx = 0.0; var syy = 0.0
        for (i in 0 until n) {
            val dx = xs[i] - mx; val dy = ys[i] - my
            sxy += dx * dy; sxx += dx * dx; syy += dy * dy
        }
        if (sxx == 0.0 || syy == 0.0) return 0.0
        return sxy / sqrt(sxx * syy)
    }
}
