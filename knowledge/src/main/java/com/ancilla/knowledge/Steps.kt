package com.ancilla.knowledge

import android.content.Context

/**
 * Step-by-step guides you can follow hands-busy: "walk me through cutting a cabochon", then "next",
 * "back", "repeat". One guide at a time; where you are is kept until you finish or start another.
 */
object Steps {
    fun guides(ctx: Context): List<String> =
        (ctx.assets.list("steps") ?: emptyArray()).filter { it.endsWith(".txt") }.map { it.removeSuffix(".txt") }.sorted()

    fun load(ctx: Context, name: String): List<String> =
        ctx.assets.open("steps/$name.txt").bufferedReader().use { it.readLines() }.map { it.trim() }.filter { it.isNotBlank() }

    /** Best guide for what they said, by shared words. */
    fun match(names: List<String>, said: String): String? {
        val want = com.ancilla.seed.Text.terms(said).map(::stem).toSet()
        if (want.isEmpty()) return names.singleOrNull()
        return names.maxByOrNull { n -> com.ancilla.seed.Text.terms(n).count { stem(it) in want } }
            ?.takeIf { n -> com.ancilla.seed.Text.terms(n).any { stem(it) in want } }
    }

    /** Rough word root, so "soldering", "solder" and "solders" match, and "cutting" matches "cut". */
    fun stem(w: String): String {
        var s = w.lowercase().trimEnd('s')
        for (suf in listOf("ing", "ed")) if (s.length > suf.length + 2 && s.endsWith(suf)) { s = s.dropLast(suf.length); break }
        if (s.length > 3 && s[s.length - 1] == s[s.length - 2] && s.last() !in "aeiouls") s = s.dropLast(1) // cutt -> cut, but keep "bell"
        return s
    }

    /** Pure stepping, so it can be tested: the new index and what to say. */
    fun move(steps: List<String>, at: Int, action: String): Pair<Int, String> {
        val n = steps.size
        return when (action.lowercase().trim()) {
            "back", "previous" -> (at - 1).coerceAtLeast(0).let { it to say(steps, it) }
            "repeat", "again", "where" -> at to say(steps, at)
            else -> if (at + 1 >= n) n to "That's the last step. Nicely done." else (at + 1).let { it to say(steps, it) }
        }
    }

    /** Morning: a guide that fits the active project's next step, unless one is already under way. */
    fun briefLine(names: List<String>, project: String, next: String, current: String?): String? {
        if (current != null) return null
        val g = match(names, "$project $next") ?: return null
        // The morning offers a guide unasked, so ask for more than one shared word ("set up the desk" isn't "setting a cabochon").
        val want = com.ancilla.seed.Text.terms("$project $next").map(::stem).toSet()
        val terms = com.ancilla.seed.Text.terms(g).map(::stem)
        if (terms.count { it in want } < minOf(2, terms.size)) return null
        return "There's a step-by-step guide for that: say \"walk me through ${g.lowercase()}\"."
    }

    fun say(steps: List<String>, i: Int) = "Step ${i + 1} of ${steps.size}: ${steps[i]}"

    fun start(kb: KnowledgeBrain, topic: String): String {
        val all = guides(kb.ctx)
        val name = match(all, topic) ?: return "I don't have a step-by-step guide for that yet. I have: ${all.joinToString(", ")}."
        go(kb, name, 0)
        return "$name, ${load(kb.ctx, name).size} steps. Say next, back or repeat. " + say(load(kb.ctx, name), 0)
    }

    fun step(kb: KnowledgeBrain, action: String): String {
        val name = kb.store.get("steps:name")?.takeIf { it.isNotBlank() } ?: return "There's no guide going. Ask me to walk you through something."
        val steps = load(kb.ctx, name)
        val (i, text) = move(steps, kb.store.getLong("steps:at").toInt().coerceIn(0, steps.size - 1), action)
        if (i >= steps.size) finish(kb, name)
        else kb.store.putNum("steps:at", i.toLong())
        return text
    }

    /** The guide being followed and the step they're on, counted from 0. */
    fun at(kb: KnowledgeBrain): Pair<String, Int>? {
        val name = kb.store.get("steps:name")?.takeIf { it in guides(kb.ctx) } ?: return null
        return name to kb.store.getLong("steps:at").toInt().coerceIn(0, load(kb.ctx, name).size - 1)
    }

    fun go(kb: KnowledgeBrain, name: String, i: Int) { kb.store.put("steps:name", name); kb.store.putNum("steps:at", i.toLong()) }

    fun finish(kb: KnowledgeBrain, name: String) { kb.store.put("steps:name", ""); kb.journal("Finished the guide: $name.") }

    /** For chat context while a guide is going. */
    fun current(kb: KnowledgeBrain): String? {
        val name = kb.store.get("steps:name")?.takeIf { it.isNotBlank() } ?: return null
        val steps = load(kb.ctx, name)
        val i = kb.store.getLong("steps:at").toInt().coerceIn(0, steps.size - 1)
        return "$name, step ${i + 1} of ${steps.size}: ${steps[i]}"
    }
}
