package com.ancilla.memory

import kotlin.math.ln

/** Finds which memories belong together and a word for what each group is about. */
object Topics {
    /** A group of memories: [hub] is the best connected one, [name] the word most of them share. */
    data class Topic(val name: String, val hub: Int, val members: List<Int>)

    /** Words that turn up everywhere and say nothing about a subject. */
    private val DULL = setOf("general", "added", "library", "guide", "facts", "using", "really", "better", "worked", "found", "today", "yesterday", "days", "week")

    /** [terms] holds each memory's words, [links] pairs of positions in that list with a weight. Biggest group first. */
    fun of(terms: List<List<String>>, links: List<Triple<Int, Int, Float>>): List<Topic> {
        val n = terms.size
        val near = Array(n) { ArrayList<Pair<Int, Float>>() }
        for ((a, b, w) in links) { near[a].add(b to w); near[b].add(a to w) }
        // Each memory keeps joining the group it is most strongly linked to, until nothing moves.
        val group = IntArray(n) { it }
        for (round in 0 until 12) {
            var moved = false
            for (i in 0 until n) {
                if (near[i].isEmpty()) continue
                val pull = near[i].groupBy({ group[it.first] }, { it.second }).mapValues { it.value.sum() }
                val most = pull.values.max()
                if (pull[group[i]] == most) continue
                group[i] = pull.filterValues { it == most }.keys.min(); moved = true
            }
            if (!moved) break
        }
        val words = terms.map { it.toSet() }
        val everywhere = words.flatten().groupingBy { it }.eachCount()
        val used = HashSet<String>()
        return (0 until n).groupBy { group[it] }.values.filter { it.size > 1 }.sortedByDescending { it.size }.mapNotNull { members ->
            val here = members.flatMap { words[it] }.groupingBy { it }.eachCount()
            val name = here.filter { it.value > 1 && it.key !in used && it.key !in DULL }
                .maxByOrNull { (t, c) -> c * ln(1.0 + n.toDouble() / everywhere.getValue(t)) }?.key ?: return@mapNotNull null
            used.add(name)
            Topic(name, members.maxByOrNull { near[it].size }!!, members)
        }
    }
}
