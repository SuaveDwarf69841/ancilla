package com.ancilla.memory

import com.ancilla.seed.Text
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.Month
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

/**
 * How Memory reads a question and decides which stored words answer it. Everything here is plain
 * Kotlin, so the rules are checked by unit tests on every build.
 *
 *  - Small talk and filler ("thanks", "hey Leaf", "do you remember") isn't searched for.
 *  - "What did I do yesterday / last week / on Tuesday / in November?" looks at that stretch of days.
 *  - "gem" finds "gems", "run" finds "running" and "ran", "mum" finds "mother", "calisthetics" finds "calisthenics".
 *  - Rare words count for more than common ones, and earlier questions count for less than what was told.
 */
object Recall {

    /** A stretch of days a question is about, end not included. */
    data class Span(val from: LocalDateTime, val to: LocalDateTime, val label: String)

    /**
     * What a question is looking for.
     * [question] is true when it reads as asking for something, so finding nothing counts as a miss.
     * [meaning] is the wording to compare with memories by meaning.
     */
    data class Ask(val terms: List<String>, val span: Span?, val newest: Boolean, val question: Boolean, val meaning: String) {
        val empty get() = terms.isEmpty() && span == null
    }

    // ------------------------------------------------------------------ reading the question

    private val SMALL = setOf(
        "hello", "hey", "hiya", "thanks", "thank", "cheers", "please", "leaf", "okay", "cool", "nice", "awesome", "bye",
        "goodbye", "goodnight", "great", "lovely", "brilliant", "excellent", "sorry", "welcome", "lol", "haha", "yep", "yes", "nope", "sure", "perfect", "hows",
        "whos", "wheres", "whens", "whys", "hmm", "wow", "ill", "youll", "ive", "shes", "hes", "arent", "wont",
        "doesnt", "havent", "couldnt", "wouldnt", "shouldnt", "alright", "mate",
    )

    /** Words about the asking rather than the thing asked about. Used only when nothing better is there. */
    private val FILL = setOf(
        "remember", "remind", "reminder", "anything", "everything", "nothing", "mention", "mentioned", "told", "find", "search",
        "look", "show", "memory", "memories", "last", "ever", "again", "ago", "recently", "lately", "week", "weeks",
        "month", "months", "days", "year", "years", "talk", "talked", "talking", "happen", "happened", "were",
        "every", "usually", "always", "actually", "wrote", "written", "write", "note", "notes", "noted", "latest", "recent",
        "since", "through", "during", "between", "before", "morning", "afternoon", "evening", "night", "tonight",
    )

    private val GREETING = Regex("^\\s*(hi|hey|hello|g'?day|good (morning|afternoon|evening|night))( there)?( leaf)?\\b[,!. ]*", RegexOption.IGNORE_CASE)
    private val PLEASANTRY = Regex("^\\s*(how('?s| is| are) (it going|things|you( going| doing)?|life)|what'?s up|you there)( today| mate| leaf)?[?!. ]*$", RegexOption.IGNORE_CASE)
    private val NEWEST = Regex("\\b(when did (i|we) last|last time (i|we)|most recent(ly)?|latest|how long since|how long ago)\\b", RegexOption.IGNORE_CASE)
    private val ASKING = Regex("^\\s*(so |and |but |ok(ay)? |hey |leaf,? )*(what|when|where|who|whose|which|why|how|did|do|does|have|has|was|were|is|are|am|can you (tell|remind|find)|tell me|show me|find|search|remind me (what|when|where|who|which|how)|any)\\b", RegexOption.IGNORE_CASE)
    private val LOOKING_BACK = Regex("\\b(did|was|were|had|been|have (i|we)|has|happened|wrote|told|said|logged|noted|mentioned|felt)\\b", RegexOption.IGNORE_CASE)
    private val POINTING_BACK = Regex("\\b(that|this|it|those|these|them|they|he|she|there|then|more|else|why)\\b", RegexOption.IGNORE_CASE)

    private fun asking(t: String) = t.trimEnd().endsWith("?") || ASKING.containsMatchIn(t)

    /**
     * Read a question. [before] is what they said just before it, used only when the question
     * points back at it without naming anything ("and when was that?").
     */
    fun read(text: String, now: LocalDateTime, before: String = ""): Ask {
        val t = text.replace('’', '\'').replace(GREETING, "")
        if (PLEASANTRY.matches(t)) return Ask(emptyList(), null, newest = false, question = false, meaning = text)
        val question = asking(t)
        val newest = NEWEST.containsMatchIn(t)
        var rest = NEWEST.replace(t, " ")
        var span: Span? = null
        if (!newest) for ((re, make) in SPANS) {
            val m = re.find(rest) ?: continue
            val s = make(m, now) ?: continue
            val without = rest.removeRange(m.range)
            // "I ran yesterday" tells Leaf something; "what did I do yesterday?" and a bare "yesterday" look back.
            if ((question && LOOKING_BACK.containsMatchIn(rest)) || without.none { it.isLetterOrDigit() }) { span = s; rest = without }
            break
        }
        var terms = words(rest, fallBack = span == null)
        val follows = terms.isEmpty() && span == null && question && before.isNotBlank() && POINTING_BACK.containsMatchIn(t)
        if (follows) terms = words(before, fallBack = false)
        return Ask(terms, span, newest, question, if (follows) "$before $text" else text)
    }

    private fun words(s: String, fallBack: Boolean): List<String> {
        val all = Text.terms(s).distinct().filter { it !in SMALL }
        val main = all.filter { it !in FILL }
        return (if (main.isEmpty() && fallBack) all else main).take(20)
    }

    // ------------------------------------------------------------------ dates

    private val COUNTS = mapOf("a" to 1, "an" to 1, "one" to 1, "two" to 2, "couple of" to 2, "a couple of" to 2, "three" to 3, "few" to 3,
        "a few" to 3, "four" to 4, "five" to 5, "six" to 6, "seven" to 7, "eight" to 8, "nine" to 9, "ten" to 10)
    private const val N = "(\\d{1,3}|a couple of|couple of|a few|few|an?|one|two|three|four|five|six|seven|eight|nine|ten)"
    private const val DAYS = "(monday|tuesday|wednesday|thursday|friday|saturday|sunday)"
    private const val MONTHS = "(january|february|march|april|may|june|july|august|september|october|november|december)"

    private fun number(s: String) = s.lowercase(Locale.ROOT).let { it.toIntOrNull() ?: COUNTS[it] ?: 1 }
    private fun re(p: String) = Regex("\\b$p\\b", RegexOption.IGNORE_CASE)
    private fun days(from: LocalDate, to: LocalDate, label: String) = Span(from.atStartOfDay(), to.atStartOfDay(), label)

    /** Checked in order, so the more exact wording comes first. */
    private val SPANS: List<Pair<Regex, (MatchResult, LocalDateTime) -> Span?>> = listOf(
        re("(the )?day before yesterday") to { _, now -> now.toLocalDate().let { days(it.minusDays(2), it.minusDays(1), "the day before yesterday") } },
        re("yesterday( morning| afternoon| evening| night)?") to { _, now -> now.toLocalDate().let { days(it.minusDays(1), it, "yesterday") } },
        re("last night") to { _, now -> now.toLocalDate().let { Span(it.minusDays(1).atTime(17, 0), it.atTime(LocalTime.NOON), "last night") } },
        re("(earlier )?(today|this morning|this afternoon|this evening|tonight)") to { _, now -> now.toLocalDate().let { days(it, it.plusDays(1), "today") } },
        re("$N (day|week|fortnight|month|year)s? ago") to { m, now ->
            val n = number(m.groupValues[1]).toLong()
            val d = now.toLocalDate()
            val label = m.value.lowercase(Locale.ROOT)
            when (m.groupValues[2].lowercase(Locale.ROOT)) {
                "day" -> days(d.minusDays(n), d.minusDays(n - 1), label)
                "week" -> d.minusWeeks(n).let { days(it.minusDays(3), it.plusDays(4), "about $label") }
                "fortnight" -> d.minusWeeks(2 * n).let { days(it.minusDays(3), it.plusDays(4), "about $label") }
                "month" -> d.minusMonths(n).let { days(it.minusDays(15), it.plusDays(16), "about $label") }
                else -> d.minusYears(n).let { days(it.minusMonths(2), it.plusMonths(2), "about $label") }
            }
        },
        re("(in |over |during )?(the )?(last|past) (\\d{1,3}|couple of|few|two|three|four|five|six|seven|eight|nine|ten) (day|week|month)s") to { m, now ->
            val n = number(m.groupValues[4]).toLong()
            val d = now.toLocalDate()
            val from = when (m.groupValues[5].lowercase(Locale.ROOT)) { "day" -> d.minusDays(n); "week" -> d.minusWeeks(n); else -> d.minusMonths(n) }
            days(from, d.plusDays(1), "since $from")
        },
        re("(in |over |during )?(the )?past (week|fortnight|month|year)") to { m, now ->
            val d = now.toLocalDate()
            val from = when (m.groupValues[3].lowercase(Locale.ROOT)) { "week" -> d.minusWeeks(1); "fortnight" -> d.minusWeeks(2); "month" -> d.minusMonths(1); else -> d.minusYears(1) }
            days(from, d.plusDays(1), "since $from")
        },
        re("(last|this|over the|on the|at the) weekend") to { m, now ->
            // The weekend just gone, or the one we're in, unless they said "last".
            val d = now.toLocalDate()
            var sat = d.with(TemporalAdjusters.previousOrSame(DayOfWeek.SATURDAY))
            if (m.groupValues[1].equals("last", true) && d.dayOfWeek >= DayOfWeek.SATURDAY) sat = sat.minusWeeks(1)
            days(sat, sat.plusDays(2), "the weekend of $sat")
        },
        re("this week") to { _, now -> now.toLocalDate().let { days(it.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)), it.plusDays(1), "this week") } },
        re("last week") to { _, now -> now.toLocalDate().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).let { days(it.minusWeeks(1), it, "last week") } },
        re("this month") to { _, now -> now.toLocalDate().let { days(it.withDayOfMonth(1), it.plusDays(1), "this month") } },
        re("last month") to { _, now -> now.toLocalDate().withDayOfMonth(1).let { days(it.minusMonths(1), it, "last month") } },
        re("this year") to { _, now -> now.toLocalDate().let { days(it.withDayOfYear(1), it.plusDays(1), "this year") } },
        re("last year") to { _, now -> now.toLocalDate().withDayOfYear(1).let { days(it.minusYears(1), it, "last year") } },
        re("(on )?(the )?(\\d{1,2})(st|nd|rd|th)?( of)? $MONTHS") to { m, now -> date(m.groupValues[3], m.groupValues[6], now) },
        re("(on )?$MONTHS (the )?(\\d{1,2})(st|nd|rd|th)?") to { m, now -> date(m.groupValues[4], m.groupValues[2], now) },
        re("(on |last |on last |this )?$DAYS( morning| afternoon| evening| night)?") to { m, now ->
            val d = now.toLocalDate().with(TemporalAdjusters.previous(DayOfWeek.valueOf(m.groupValues[2].uppercase(Locale.ROOT))))
            days(d, d.plusDays(1), "$d")
        },
        re("(in|last|during|back in) $MONTHS") to { m, now ->
            val first = now.toLocalDate().withDayOfMonth(1)
            val month = Month.valueOf(m.groupValues[2].uppercase(Locale.ROOT))
            var from = first.withMonth(month.value)
            if (from > first || (from == first && m.groupValues[1].equals("last", true))) from = from.minusYears(1)
            days(from, from.plusMonths(1), "${month.name.lowercase(Locale.ROOT).replaceFirstChar { it.uppercase() }} ${from.year}")
        },
        re("(lately|recently|these days)") to { _, now -> now.toLocalDate().let { days(it.minusDays(14), it.plusDays(1), "the last two weeks") } },
    )

    private fun date(day: String, month: String, now: LocalDateTime): Span? {
        val today = now.toLocalDate()
        val m = Month.valueOf(month.uppercase(Locale.ROOT))
        // The latest such date that isn't in the future (29 February may be a few years back).
        for (y in today.year downTo today.year - 4) {
            val d = try { LocalDate.of(y, m, day.toInt()) } catch (e: java.time.DateTimeException) { continue }
            if (d <= today) return days(d, d.plusDays(1), "$d")
        }
        return null
    }

    // ------------------------------------------------------------------ words

    private val IRREGULAR = mapOf(
        "ran" to "run", "runner" to "run", "slept" to "sleep", "asleep" to "sleep", "bought" to "buy", "ate" to "eat", "eaten" to "eat",
        "found" to "find", "made" to "make", "broke" to "break", "broken" to "break", "wrote" to "write", "written" to "write",
        "sold" to "sell", "felt" to "feel", "met" to "meet", "swam" to "swim", "swum" to "swim", "rode" to "ride", "ridden" to "ride",
        "drove" to "drive", "driven" to "drive", "built" to "build", "caught" to "catch", "taught" to "teach", "lost" to "lose",
        "paid" to "pay", "spent" to "spend", "sent" to "send", "kept" to "keep", "bent" to "bend", "gone" to "went", "grew" to "grow",
        "grown" to "grow", "drank" to "drink", "drunk" to "drink", "fell" to "fall", "fallen" to "fall", "wore" to "wear", "worn" to "wear",
        "children" to "child", "teeth" to "tooth", "feet" to "foot", "knives" to "knife", "wives" to "wife", "shelves" to "shelf",
        "weekly" to "week", "monthly" to "month", "dug" to "dig", "hung" to "hang", "won" to "win", "stole" to "steal", "stolen" to "steal",
        "chose" to "choose", "chosen" to "choose", "forgot" to "forget", "forgotten" to "forget", "began" to "begin", "begun" to "begin",
    )

    /** Words whose ending only looks like a word ending. */
    private val WHOLE = setOf("earring", "ceiling", "evening", "morning", "during", "red", "lens")

    /** The part a word shares with its other forms: run, runs, running and ran all give "run". */
    fun root(word: String): String {
        var t = word.lowercase(Locale.ROOT)
        t = IRREGULAR[t] ?: t
        if (t in WHOLE) return t
        if (t.length >= 5 && (t.endsWith("ies") || t.endsWith("ied"))) return t.dropLast(3) + "i"
        if (t.length >= 4 && t.endsWith("s") && !t.endsWith("ss") && !t.endsWith("us") && !t.endsWith("is")) t = t.dropLast(1)
        if (t in WHOLE) return t
        t = IRREGULAR[t] ?: t
        fun strip(suffix: String, keep: Int) {
            if (!t.endsWith(suffix) || t.length - suffix.length < keep) return
            val base = t.dropLast(suffix.length)
            if (base.any { it in "aeiouy" }) t = base
        }
        val was = t
        if (!t.endsWith("eed")) strip("ed", 3)
        if (t == was) strip("ing", 3)
        if (t == was) { strip("er", 5); if (t == was) strip("or", 5) }
        if (t.length >= 4 && t.endsWith("e")) t = t.dropLast(1)
        if (t.length >= 4 && t[t.length - 1] == t[t.length - 2] && t.last() !in "aeiou") t = t.dropLast(1)
        if (t.length >= 3 && t.endsWith("y") && t[t.length - 2] !in "aeiou") t = t.dropLast(1) + "i"
        return t
    }

    /** Everyday words for the same thing. Kept short and safe: a wrong pair would bring up the wrong memory. */
    private val SAME: Map<String, Set<String>> = listOf(
        "gym workout training exercise calisthenics", "mum mom mother mummy", "dad father", "doctor clinic medical",
        "medicine medication prescription tablet pill", "allergy allergic", "detecting prospecting fossicking", "car ute vehicle",
        "customer client", "kid child", "sleep nap insomnia", "cost price pay spend", "tired exhausted fatigue",
        "sad unhappy depressed", "happy glad", "anxious anxiety worried stressed nervous", "food eat meal", "stone gemstone rock gem",
        "silver silversmith silversmithing", "necklace pendant", "birthday bday", "holiday vacation", "movie film", "photo picture",
        "bible scripture verse kjv", "sore pain hurt ache injury injured", "run jog", "bike bicycle cycling", "meeting appointment",
        "goal target", "pushup push pressup", "pullup pull chinup", "job shift",
    ).flatMap { line ->
        val roots = line.split(' ').map(::root).toSet()
        roots.map { it to roots }
    }.groupBy({ it.first }, { it.second }).mapValues { (_, v) -> v.flatten().toSet() }

    /** Which stored words answer to [term], and how well: 1 for the word itself, less the further away it is. */
    fun match(term: String, stored: Map<String, List<String>>): Map<String, Double> {
        val out = HashMap<String, Double>()
        fun add(words: List<String>?, how: Double) = words?.forEach { w -> out[w] = max(out[w] ?: 0.0, if (w == term) 1.0 else how) }
        val r = root(term)
        add(stored[r], 0.9)
        for (s in SAME[r].orEmpty()) add(stored[s], 0.6)
        // Longer words that begin with this one, or the other way round: silver and silversmithing.
        for ((other, words) in stored) {
            if (other == r) continue
            if ((r.length >= 4 && other.startsWith(r)) || (other.length >= 5 && r.startsWith(other))) add(words, 0.55)
        }
        // A slip of the thumb or a misheard word, only when nothing else fits.
        if (out.isEmpty() && term.length >= 5) {
            val allowed = if (term.length >= 9) 2 else 1
            for ((_, words) in stored) for (w in words) {
                if (w.length >= 5 && w[0] == term[0] && abs(w.length - term.length) <= allowed && slips(w, term, allowed) <= allowed) add(listOf(w), 0.6)
            }
        }
        return out.entries.sortedByDescending { it.value }.take(40).associate { it.key to it.value }
    }

    /** Stored words grouped by their root, ready for [match]. */
    fun group(words: Collection<String>): Map<String, List<String>> = words.groupBy(::root)

    /** Letters added, dropped, changed or swapped between two words; gives up past [limit]. */
    private fun slips(a: String, b: String, limit: Int): Int {
        var older = IntArray(b.length + 1)
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1)
            cur[0] = i
            for (j in 1..b.length) {
                val same = a[i - 1] == b[j - 1]
                cur[j] = min(min(cur[j - 1], prev[j]) + 1, prev[j - 1] + if (same) 0 else 1)
                if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) cur[j] = min(cur[j], older[j - 2] + 1)
            }
            if (cur.min() > limit) return limit + 1
            older = prev; prev = cur
        }
        return prev[b.length]
    }

    // ------------------------------------------------------------------ scoring

    /** One stored word in one memory. [text] is only needed for conversations. */
    data class Row(val word: String, val node: Long, val tier: Int, val kind: String, val text: String)

    /**
     * How strongly each memory answers the words asked for, from 0 to 1. A rare word tells more than
     * a common one, and a conversation where they only asked the same thing before tells little.
     */
    fun score(terms: List<String>, matches: List<Map<String, Double>>, rows: List<Row>, total: Long): Map<Long, Double> {
        val byWord = rows.groupBy { it.word }
        val sum = HashMap<Long, Double>()
        val info = HashMap<Long, Row>()
        var all = 0.0
        for (i in terms.indices) {
            val best = HashMap<Long, Double>()
            for ((word, how) in matches[i]) for (row in byWord[word].orEmpty()) {
                info[row.node] = row
                best[row.node] = max(best[row.node] ?: 0.0, how)
            }
            val weight = ln(1.0 + max(1L, total).toDouble() / max(1, best.size))
            all += weight
            for ((node, how) in best) sum[node] = (sum[node] ?: 0.0) + how * weight
        }
        if (all <= 0) return emptyMap()
        return sum.mapValues { (node, s) ->
            val row = info.getValue(node)
            s / all * (when (row.tier) { 0 -> 1.0; 1 -> 0.75; else -> 0.5 }) * (if (onlyAsked(row.kind, row.text)) 0.5 else 1.0)
        }
    }

    /** A saved conversation in which they asked something rather than told Leaf something. */
    fun onlyAsked(kind: String, text: String): Boolean =
        kind == "chat" && text.startsWith("They said:") && asking(text.substringBefore("\nLeaf:").removePrefix("They said:"))
}
