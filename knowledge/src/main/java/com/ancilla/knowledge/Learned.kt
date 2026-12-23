package com.ancilla.knowledge

/**
 * What has really been learned, judged only by what was remembered and after how long. Getting a card
 * right a minute after reading it proves little; getting it right after a week away proves it stuck.
 */
object Learned {
    enum class State { NEW, SHAKY, GROWING, LEARNED }

    /** One answer: when, and the grade (1 missed, 2 to 4 remembered). */
    data class Answer(val ts: Long, val grade: Int)

    data class Fact(val card: Tutor.Card, val state: State, val misses: Int, val since: Long)

    /** A topic's facts, sorted into what stuck and what hasn't yet. */
    data class Topic(val name: String, val facts: List<Fact>) {
        fun count(s: State) = facts.count { it.state == s }
        val learned get() = count(State.LEARNED)
        val shaky get() = count(State.SHAKY)
    }

    private const val DAY = 86_400_000L
    /** A card due in seven days may be answered a few hours early. */
    const val WEEK = 6 * DAY + DAY / 2
    /** Getting it right again a few minutes after a miss doesn't settle it; a later day does. */
    const val LATER = 12 * 3_600_000L

    /** [answers] oldest first. */
    fun state(answers: List<Answer>): State = settled(answers).first

    /** The state, and when it was reached (for "stuck this week"). */
    fun settled(answers: List<Answer>): Pair<State, Long> {
        if (answers.isEmpty()) return State.NEW to 0L
        val miss = answers.indexOfLast { it.grade <= 1 }
        val rest = answers.drop(miss + 1)
        if (miss >= 0 && rest.none { it.ts - answers[miss].ts >= LATER }) return State.SHAKY to answers[miss].ts
        // Remembered after a week or more since the last time it was seen, with no miss after that.
        for (i in (miss + 1).coerceAtLeast(1) until answers.size) {
            if (answers[i].ts - answers[i - 1].ts >= WEEK) return State.LEARNED to answers[i].ts
        }
        return State.GROWING to answers.last().ts
    }

    fun facts(cards: List<Tutor.Card>, answers: Map<Long, List<Answer>>): List<Fact> = cards.map { c ->
        val a = answers[c.id].orEmpty()
        val (s, since) = settled(a)
        Fact(c, s, a.count { it.grade <= 1 }, since)
    }

    /** Most learned first, so the page opens on what stuck. Cards without a topic go under [other]. */
    fun topics(facts: List<Fact>, other: String = "Your own cards"): List<Topic> =
        facts.groupBy { it.card.topic.trim().ifBlank { other } }.map { (n, f) -> Topic(n, f) }
            .sortedWith(compareByDescending<Topic> { it.learned }.thenByDescending { it.count(State.GROWING) }.thenBy { it.name })

    /** What to practise: missed and not yet put right on a later day, the most missed first. */
    fun tricky(facts: List<Fact>): List<Fact> = facts.filter { it.state == State.SHAKY }.sortedWith(compareByDescending<Fact> { it.misses }.thenBy { it.since })

    /** Wrong answers to choose from: other answers on the same topic, of a similar length, none of them the same as the right one. */
    fun choices(card: Tutor.Card, all: List<Tutor.Card>, n: Int = 3): List<String> {
        fun plain(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
        val right = plain(card.back)
        val others = all.filter { it.id != card.id && it.topic == card.topic && it.back.length <= 160 }.distinctBy { plain(it.back) }
            .filter { o -> plain(o.back).let { it.isNotEmpty() && !it.contains(right) && !right.contains(it) } }
        val number = card.back.any(Char::isDigit)
        // The same kind of answer makes it a real choice: an amount among amounts, a few words among a few words.
        return others.sortedWith(compareBy({ it.back.any(Char::isDigit) != number }, { kotlin.math.abs(it.back.length - card.back.length) }, { it.id })).take(n - 1).map { it.back }
    }

    /** A typed answer beside the stored one: 2 it says the same, 1 part of it is there, 0 no. Used when no thinking model is loaded. */
    fun near(answer: String, attempt: String): Int {
        fun plain(s: String) = s.lowercase().replace(Regex("[^\\p{L}\\p{N}.%$]+"), " ").trim().trimEnd('.')
        val a = plain(answer); val b = plain(attempt)
        if (b.isEmpty()) return 0
        if (a == b || " $b ".contains(" $a ")) return 2
        val yes = Regex("^(yes|no)\\b", RegexOption.IGNORE_CASE)
        val want = yes.find(answer)?.value?.lowercase(); val got = yes.find(attempt.trim())?.value?.lowercase()
        if (want != null && got != null && want != got) return 0
        val nums = numbers(answer); val said = numbers(attempt)
        // An amount is right or it isn't: "5" is not "20 minutes", and "7 to 9" needs both.
        if (nums.isNotEmpty() && nums.size <= 2 && Words.roots(answer).size <= 2) return if (said == nums) 2 else if (said.any { it in nums }) 1 else 0
        // The heart of a long answer comes before any brackets, semicolon or full stop.
        val heart = answer.split(Regex("[(;:.]\\s?"), limit = 2)[0].ifBlank { answer }
        val share = maxOf(Words.share(answer, attempt) ?: 0.0, Words.share(heart, attempt) ?: 0.0)
        return if (share >= 0.75) 2 else if (share >= 0.34 || (want != null && want == got)) 1 else 0
    }

    private val SPELT = listOf("two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve")
    private fun numbers(s: String): Set<String> = Words.numbers(s) + s.lowercase().split(Regex("[^a-z]+")).mapNotNull { w -> SPELT.indexOf(w).takeIf { it >= 0 }?.let { "${it + 2}" } }
}
