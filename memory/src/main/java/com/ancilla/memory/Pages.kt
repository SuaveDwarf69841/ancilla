package com.ancilla.memory

import java.time.LocalDate

/** How a journal page is stored: the question on the first line, if there was one, then what was written. */
object Pages {
    const val KIND = "journal"
    const val MAX = 20_000
    private const val FREE = "Journal"

    data class Page(val question: String, val words: String)

    fun read(text: String): Page {
        val first = text.substringBefore('\n').trim()
        val rest = text.substringAfter('\n', "").trim()
        return when {
            rest.isEmpty() -> Page("", text.trim())
            first == FREE -> Page("", rest)
            first.endsWith("?") -> Page(first, rest)
            else -> Page("", text.trim())
        }
    }

    fun write(question: String, words: String) = "${question.ifBlank { FREE }}\n${words.trim()}"

    /** The same date a year and a month back. None when that month was too short to have it. */
    fun before(today: LocalDate): List<Pair<String, LocalDate>> =
        listOf("A year ago today" to today.minusYears(1), "A month ago today" to today.minusMonths(1)).filter { it.second.dayOfMonth == today.dayOfMonth }
}
