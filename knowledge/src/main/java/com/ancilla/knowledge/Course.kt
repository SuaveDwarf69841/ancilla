package com.ancilla.knowledge

import com.ancilla.seed.Text
import kotlin.math.max
import kotlin.math.roundToInt

/** One short read, word for word from a guide in the library. [heads] are the headings it covers. */
data class Lesson(val title: String, val text: String, val heads: List<String>) {
    val words get() = text.split(Regex("\\s+")).count { it.isNotBlank() }
    /** Reading it and answering its questions. */
    val minutes get() = max(1, (words / 180.0 + 0.75).roundToInt())
}

/** A guide cut into lessons, in the guide's own order. [intro] is what it says before the first heading. */
data class Course(val guide: String, val intro: String, val lessons: List<Lesson>)

/** How two bits of text are compared: by the roots of their words, so "bandages" meets "bandage". Plain Kotlin, tested. */
object Words {
    private val NUMBER = Regex("\\d+(?:[.,:/]\\d+)*")

    fun root(w: String): String = Text.stem(Text.singular(w.lowercase())).let { if (it.length > 4 && it.endsWith("e")) it.dropLast(1) else it }
    fun roots(s: String): List<String> = Text.terms(s).map(::root)
    fun numbers(s: String): Set<String> = NUMBER.findAll(s).map { it.value.replace(",", "") }.toSet()

    /** The same word in another form: rock and rocks, silver and silversmithing. */
    fun alike(a: String, b: String): Boolean = a == b || (minOf(a.length, b.length) >= 4 && (a.startsWith(b) || b.startsWith(a))) ||
        (minOf(a.length, b.length) == 3 && (a == b + "s" || b == a + "s"))

    /** How much of [part] is found in [whole], from 0 to 1, by its meaningful words. Null when it has none. */
    fun share(part: String, whole: String): Double? {
        val p = roots(part).distinct()
        if (p.isEmpty()) return null
        val w = roots(whole).toSet()
        return p.count { a -> w.any { alike(a, it) } } / p.size.toDouble()
    }

    private val SHORT = setOf("e.g", "i.e", "etc", "vs", "approx", "dr", "mr", "mrs", "st", "no", "fig", "inc", "ltd", "co", "prof")

    fun sentences(s: String): List<String> {
        val out = ArrayList<String>()
        var from = 0
        for (m in Regex("[.!?][\"”')]*\\s+(?=[\"“'(]*[\\p{Lu}\\d])").findAll(s)) {
            val last = s.substring(from, m.range.first).takeLastWhile { !it.isWhitespace() }.trimStart('(', '"', '“').lowercase()
            if (last in SHORT || (last.length == 1 && last[0].isLetter())) continue
            out.add(s.substring(from, m.range.last + 1).trim()); from = m.range.last + 1
        }
        s.substring(from).trim().takeIf { it.isNotEmpty() }?.let(out::add)
        return out
    }
}

/**
 * Cuts a guide into lessons of a minute or so. It never rewrites anything: a lesson is the guide's own
 * paragraphs, cut at its own headings where it has them.
 */
object CourseText {
    private const val LONG = 190  // words; longer parts are cut in two or more
    private const val SHORT = 45  // shorter neighbours are read together
    private const val TOGETHER = 110

    private val SKIP = setOf("references", "see also", "external links", "further reading", "contents", "bibliography", "notes", "sources", "navigation menu")
    /** A capital in the middle of a sentence. */
    private val NAME = Regex("(?<=[\\p{Ll},;] )(\\p{Lu}[\\p{L}'’]*)")
    private val HASH = Regex("^#{1,6}\\s+(.+?)\\s*#*$")

    private class Part(val head: String, val paras: ArrayList<String> = ArrayList()) { fun words() = paras.sumOf { count(it) } }

    private fun count(s: String) = s.split(Regex("\\s+")).count { it.isNotBlank() }

    /** "Snakebite. Keep the person still…" opens with its own heading. */
    private fun leadIn(p: String): String? {
        val at = p.indexOf(". ")
        if (at !in 2..60 || p.length - at < 20) return null
        val h = p.substring(0, at)
        return h.takeIf { count(it) <= 6 && !it.contains(',') && !it.contains('\n') && it[0].let { c -> c.isUpperCase() || c.isDigit() } }
    }

    private fun standsAlone(p: String): String? {
        HASH.find(p)?.takeIf { !p.contains('\n') }?.let { return it.groupValues[1].trim('*', ' ') }
        return p.takeIf { !it.contains('\n') && it.length in 3..70 && count(it) <= 9 && it.last() !in ".!?:;," && it.first() !in "-*•" && it.any(Char::isLetter) }
    }

    /** Markdown marks and table rules are for a computer, not for reading. The words stay as they are. */
    private fun tidy(s: String): String = if (s.none { it in "*`|[_" }) s else s
        .replace(Regex("(?m)^[ \\t]*\\|?[ \\t:|-]*-{3}[ \\t:|-]*\\|?[ \\t]*$"), "")
        .replace(Regex("(?m)^[ \\t]*\\|[ \\t]*(.+?)[ \\t]*\\|[ \\t]*$")) { m -> "• " + m.groupValues[1].split('|').joinToString(": ") { it.trim() } }
        .replace(Regex("!\\[[^\\]]*\\]\\([^)]*\\)"), "")
        .replace(Regex("\\[([^\\]]+)\\]\\([^)]*\\)"), "$1")
        .replace(Regex("(\\*\\*|__)(?=\\S)(.+?)(?<=\\S)\\1"), "$2")
        .replace(Regex("(?<![\\w*])\\*(?=\\S)([^*\\n]+?)(?<=\\S)\\*(?![\\w*])"), "$1")
        .replace(Regex("`([^`\\n]+)`"), "$1")
        .replace(Regex("(?m)^[ \\t]*[-*][ \\t]+"), "• ")

    fun cut(guide: String, text: String): Course {
        var paras = tidy(text).split(Regex("\\n\\s*\\n")).map { it.trim() }.filter { it.isNotEmpty() }
            // "## Heading" directly above its text, with no blank line between.
            .flatMap { p -> if (HASH.containsMatchIn(p.substringBefore('\n')) && p.contains('\n')) listOf(p.substringBefore('\n').trim(), p.substringAfter('\n').trim()) else listOf(p) }
            .filter { it.isNotEmpty() }
        val opens = paras.count { leadIn(it) != null }
        val byLeadIn = opens >= 3 && opens * 10 >= paras.size * 7
        // The guide's own name at the top isn't a heading.
        if (paras.size > 1 && standsAlone(paras[0]) != null && !paras[0].startsWith("##")) paras = paras.drop(1)

        val intro = ArrayList<String>()
        val parts = ArrayList<Part>()
        var skipping = false
        for (p in paras) {
            val lead = if (byLeadIn) leadIn(p) else null
            val alone = if (lead == null) standsAlone(p) else null
            when {
                lead != null -> { skipping = false; parts.add(Part(lead, arrayListOf(p.substring(lead.length + 2).trim()))) }
                alone != null -> { skipping = alone.lowercase() in SKIP; if (!skipping) parts.add(Part(alone)) }
                skipping -> {}
                parts.isEmpty() -> intro.add(p)
                else -> parts.last().paras.add(p)
            }
        }
        parts.removeAll { it.paras.isEmpty() }
        val lessons = if (parts.isEmpty()) plain(intro).also { intro.clear() } else {
            // A long opening is worth reading in its own right; a line or two is only a note.
            if (intro.sumOf(::count) > 2 * SHORT) parts.add(0, Part("Introduction", ArrayList(intro))).also { intro.clear() }
            join(parts, NAME.findAll(text).map { it.groupValues[1] }.toSet())
        }
        return Course(guide, intro.joinToString("\n\n"), unique(lessons))
    }

    /** Short neighbours become one lesson, each keeping its heading; long ones are cut. */
    private fun join(parts: List<Part>, names: Set<String>): List<Lesson> {
        val out = ArrayList<Lesson>()
        var i = 0
        while (i < parts.size) {
            val run = arrayListOf(parts[i++])
            while (i < parts.size && run.size < 3 && run.last().words() < SHORT && parts[i].words() < SHORT && run.sumOf { it.words() } + parts[i].words() <= TOGETHER) run.add(parts[i++])
            if (run.size > 1) {
                val heads = run.map { it.head }
                out.add(Lesson(heads.first() + heads.drop(1).joinToString("") { ", " + soft(it, names) }, run.joinToString("\n\n") { it.head + ". " + it.paras.joinToString("\n\n") }, heads))
                continue
            }
            val p = run[0]
            val cut = pieces(p.paras)
            cut.forEachIndexed { n, t -> out.add(Lesson(if (cut.size == 1) p.head else "${p.head}, part ${n + 1}", t, listOf(p.head))) }
        }
        return out
    }

    /** A heading in the middle of a title starts small, unless it opens with a name. */
    private fun soft(head: String, names: Set<String>): String {
        val first = head.takeWhile { it.isLetter() || it in "'’" }
        val next = head.drop(first.length).trimStart().firstOrNull()
        val name = first.length < 2 || first.drop(1).any { it.isUpperCase() } || first in names || next?.isUpperCase() == true
        return if (name) head else first.replaceFirstChar { it.lowercase() } + head.drop(first.length)
    }

    /** Text without headings: lessons of a page or so, each named by how it begins. */
    private fun plain(paras: List<String>): List<Lesson> = pieces(paras).map { t ->
        val first = t.lineSequence().first().split(Regex("\\s+"))
        val name = first.take(7).joinToString(" ").trimEnd('.', ',', ';', ':') + if (first.size > 7) "…" else ""
        Lesson(name, t, listOf(name))
    }

    /** Whole sentences, in even pieces of at most [LONG] words. */
    private fun pieces(paras: List<String>): List<String> {
        val total = paras.sumOf(::count)
        if (total == 0) return emptyList()
        if (total <= LONG) return listOf(paras.joinToString("\n\n"))
        val aim = total / ((total + LONG - 1) / LONG)
        val out = ArrayList<String>()
        val sb = StringBuilder(); var n = 0
        fun close() { if (sb.isNotBlank()) out.add(sb.toString().trim()); sb.setLength(0); n = 0 }
        for (p in paras) {
            var first = true
            for (s in Words.sentences(p)) {
                val w = count(s)
                if (n > 0 && n + w / 2 > aim) { close(); first = true }
                sb.append(if (sb.isEmpty()) "" else if (first) "\n\n" else " ").append(s); n += w; first = false
            }
        }
        if (n in 1 until SHORT && out.isNotEmpty()) { val tail = sb.toString(); sb.setLength(0); out[out.size - 1] = out.last() + "\n\n" + tail } else close()
        return out
    }

    /** A lesson is remembered by its title, so no two in a guide may share one. */
    private fun unique(l: List<Lesson>): List<Lesson> {
        val seen = HashMap<String, Int>()
        return l.map { x -> val n = (seen[x.title] ?: 0) + 1; seen[x.title] = n; if (n == 1) x else x.copy(title = "${x.title} ($n)") }
    }
}

/** A question and its answer, before it becomes a card. [section] is the heading of the guide it comes from. */
data class Ask(val front: String, val back: String, val section: String = "")

/** Finding the part of a guide that something is about. */
object Finder {
    /** How well a guide answers "teach me about [topic]", from 0 to 3: its name counts most, then its headings, then its text. */
    fun fit(topic: String, c: Course): Double {
        val t = Words.roots(topic).distinct()
        if (t.isEmpty()) return 0.0
        val title = Words.roots(c.guide); val intro = Words.roots(c.intro)
        val heads = c.lessons.flatMap { Words.roots(it.title) }
        val body = c.lessons.flatMap { Words.roots(it.text) }
        return t.sumOf { w ->
            fun List<String>.has() = any { Words.alike(it, w) }
            when { title.has() -> 3.0; intro.has() || heads.has() -> 2.0; body.count { Words.alike(it, w) } >= 3 -> 1.0; else -> 0.0 }
        } / t.size
    }

    /** The lesson that is about [topic] itself, if the topic is narrower than the whole guide. */
    fun lesson(topic: String, c: Course): Lesson? {
        val name = Words.roots(c.guide)
        val t = Words.roots(topic).distinct().filter { w -> name.none { Words.alike(it, w) } }
        if (t.isEmpty()) return null
        return c.lessons.map { l -> l to t.count { w -> Words.roots(l.title).any { Words.alike(it, w) } } }
            .filter { it.second > 0 }.maxByOrNull { it.second }?.first
    }

    /** The words in the guide that a card's answer rests on: its best sentence, and the next one when the answer runs on. */
    fun passage(front: String, back: String, text: String): String {
        val s = text.split(Regex("\\n+")).flatMap { Words.sentences(it.trim()) }
        if (s.isEmpty()) return ""
        val whole = front.replace(Gaps.BLANK, back)
        fun worth(x: String): Double {
            val nums = Words.numbers(back)
            return 2 * (Words.share(back, x) ?: 0.0) + (Words.share(whole, x) ?: 0.0) + if (nums.isNotEmpty() && Words.numbers(x).containsAll(nums)) 1.0 else 0.0
        }
        val i = s.indices.maxByOrNull { worth(s[it]) } ?: return ""
        val next = s.getOrNull(i + 1)
        return if (next != null && (Words.share(back, s[i]) ?: 1.0) < 0.7 && worth(s[i] + " " + next) > worth(s[i]) + 0.3) s[i] + " " + next else s[i]
    }
}

/**
 * Questions made from a lesson's own words. Nothing is made up: each is a sentence from the guide with
 * a gap cut out of it, so the answer is always the guide's.
 */
object Gaps {
    const val BLANK = "____"
    private const val UNIT = "(?:\\s?(?:%|°C?|percent|per cent|mm|cm|km|kg|mg|ml|g|m|litres?|liters?|hours?|minutes?|seconds?|days?|weeks?|months?|years?|degrees(?: C)?|million|billion|thousand|metres?|meters?|kilometres?|grams?|cent(?:s|uries|ury)?)\\b|%)?"
    private const val N = "\\d+(?:,\\d{3})*(?:\\.\\d+)?"
    // One of a run of numbers ("80, 220, 280") or half of a pair ("18 by 13 mm") makes a poor question.
    private val NUMBER = Regex("(?<![\\w.,/-])(?<!\\d,\\s)(?<!\\d (?:and|by|or) )\\$?$N(?:\\s?(?:to|-|–)\\s?$N)?$UNIT(?![\\w/]|[.,]\\d)(?!,?\\s(?:and |by |or )?\\d)")
    private val IS = Regex("^(?:(?:The|A|An) )?((?:[\\p{L}'’-]+ ){0,2}[\\p{L}'’-]+) (?:is|are|was|were|means|refers to) (?:a|an|the|made|used|called|when|where|how)\\b")
    private val CALLED = Regex("\\b(?:called|known as|named) ((?:[\\p{L}'’-]+ ){0,1}[\\p{L}'’-]+)(?=[,.;)]|$)")
    private val VAGUE = setOf("it", "they", "this", "these", "that", "those", "he", "she", "we", "you", "there", "its", "their", "his", "her", "such", "here", "one", "some", "others", "both", "each", "then", "also", "but", "and", "so")

    private data class Pick(val at: Int, val ask: Ask, val worth: Double)

    /** Up to [n] fill-the-gap questions, one per sentence, in the order the lesson says them. */
    fun make(lesson: Lesson, n: Int = 4): List<Ask> {
        val often = Words.roots(lesson.text).groupingBy { it }.eachCount()
        val picks = ArrayList<Pick>()
        for ((i, s) in lesson.text.split(Regex("\\n+")).flatMap { Words.sentences(it.trim().trimStart('-', '*', '•', ' ')) }.withIndex()) {
            val w = s.split(Regex("\\s+"))
            if (w.size !in 6..34 || "|" in s || s.length > 260 || w[0].lowercase().trim(',', '"') in VAGUE || s.endsWith("?") || s.endsWith(":")) continue
            best(s, often)?.let { (gap, worth) -> picks.add(Pick(i, Ask("Fill the gap: " + s.replaceRange(gap, BLANK), s.substring(gap)), worth)) }
        }
        val answers = HashSet<String>()
        // Gaps in passing words are only used when a lesson has little else to ask.
        val strong = picks.count { it.worth >= 0.6 }
        if (strong >= 2) picks.removeAll { it.worth < 0.6 }
        return picks.sortedByDescending { it.worth }.filter { answers.add(it.ask.back.lowercase()) }.take(n).sortedBy { it.at }.map { it.ask }
    }

    /** The bit of a sentence most worth remembering: what a thing is called, an amount, or the lesson's own key word. */
    private fun best(s: String, often: Map<String, Int>): Pair<IntRange, Double>? {
        fun once(r: IntRange) = Regex("(?<!\\p{L})${Regex.escape(s.substring(r))}(?!\\p{L})", RegexOption.IGNORE_CASE).findAll(s).count() == 1
        fun solid(r: IntRange) = s.substring(r).split(' ').let { p -> p.none { it.lowercase() in VAGUE } && p.any { !Text.generic(it) && it.length >= 4 } }
        CALLED.find(s)?.groups?.get(1)?.range?.takeIf { solid(it) && once(it) }?.let { return it to 3.0 }
        IS.find(s)?.groups?.get(1)?.range?.takeIf { solid(it) && once(it) }?.let { return it to 2.8 }
        NUMBER.findAll(s).map { it.range }.filter(::once).maxByOrNull { it.last - it.first }?.let { r ->
            val bare = s.substring(r).all { it.isDigit() }
            return r to if (bare) 1.8 else 2.5
        }
        val words = Regex("[\\p{L}][\\p{L}'’-]+").findAll(s).map { it.range }
            .filter { r -> s.substring(r).let { it.length >= 5 && !Text.generic(it) && !it.endsWith("ly") } && s.getOrNull(r.last + 1).let { it == null || it !in "._/›" || s.getOrNull(r.last + 2)?.isLetterOrDigit() != true } && once(r) }
        return words.maxByOrNull { r -> weight(s, r, often) }?.let { it to weight(s, it, often) / 4 }
    }

    private fun weight(s: String, r: IntRange, often: Map<String, Int>): Double {
        val w = s.substring(r)
        return minOf(3, often[Words.root(w)] ?: 0) + (if (r.first > 0 && w[0].isUpperCase()) 1.5 else 0.0) + minOf(w.length, 12) / 12.0
    }

    private val NOT = Regex("\\b(?:not|never|except|without|isn'?t|aren'?t|doesn'?t|don'?t|can'?t|won'?t)\\b", RegexOption.IGNORE_CASE)

    /**
     * The thinking model may turn a gap into a plain question, but the answer stays the guide's own words.
     * Its question is used only if it asks about that sentence, brings in nothing new and doesn't give the answer away.
     */
    fun fits(question: String, gap: Ask): Boolean {
        val q = question.trim()
        val whole = gap.front.replace(BLANK, gap.back)
        if (q.length !in 10..180 || !q.endsWith("?") || q.count { it == '?' } != 1 || q.contains('\n')) return false
        if (Regex("(?<!\\p{L})${Regex.escape(gap.back)}(?!\\p{L})", RegexOption.IGNORE_CASE).containsMatchIn(q)) return false
        if (!Words.numbers(whole).containsAll(Words.numbers(q)) || Words.numbers(q).any { it in Words.numbers(gap.back) }) return false
        if (NOT.containsMatchIn(q) != NOT.containsMatchIn(whole)) return false
        return (Words.share(q, whole) ?: 0.0) >= 0.6
    }
}

/** Explaining something back: which of the guide's points were covered, and which weren't. */
object Points {
    data class Told(val covered: List<String>, val missed: List<String>)

    fun compare(text: String, said: String): Told {
        val points = Words.sentences(text.replace(Regex("\\s*\\n+\\s*"), " ")).filter { Words.roots(it).distinct().size >= 3 }
        val (yes, no) = points.partition { p -> (Words.share(p, said) ?: 0.0) >= 0.34 }
        return Told(yes, no)
    }
}
