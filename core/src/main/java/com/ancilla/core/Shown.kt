package com.ancilla.core

import com.ancilla.seed.Text

/** The facts gathered for the model, put into words for the person instead, for when there's no model to do it. */
object Shown {
    private val HEADS = listOf("Records:" to "On record", "People you asked about:" to "People", "From their memory" to "From your memories", "From their library:" to "From your library")
    private val YOU = listOf("they're" to "you're", "they've" to "you've", "their" to "your", "theirs" to "yours", "they" to "you") // not "them": in the records that is nearly always things, not the person
        .map { (a, b) -> Regex("\\b$a\\b", RegexOption.IGNORE_CASE) to b }

    fun facts(facts: String): String {
        val out = ArrayList<String>()
        var head = ""
        for (raw in facts.lines()) {
            val h = HEADS.firstOrNull { !raw.startsWith("- ") && raw.startsWith(it.first) }
            if (h != null) { head = h.second; if (out.isNotEmpty()) out.add(""); out.add("**$head**"); out.add(""); continue }
            val line = raw.removePrefix("- ").trim()
            // A note telling the model how to use what follows.
            if (line.isEmpty() || line.startsWith("(They asked about ")) continue
            out.add("- " + when (head) {
                "On record" -> toYou(line)
                "From your library" -> Text.clip(line, 260)
                else -> line
            }.replaceFirstChar { it.uppercase() })
        }
        return out.joinToString("\n")
    }

    /** "their goal" becomes "your goal", but never inside quotes or a note, which are the person's own words. */
    private fun toYou(line: String): String {
        val mine = line.substringBefore(" Note: ")
        return mine.split('"').mapIndexed { i, s ->
            if (i % 2 == 1) s else YOU.fold(s) { t, (from, to) -> from.replace(t) { m -> if (m.value[0].isUpperCase()) to.replaceFirstChar(Char::uppercase) else to } }
        }.joinToString("\"") + line.removePrefix(mine)
    }
}
