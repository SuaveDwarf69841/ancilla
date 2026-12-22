package com.ancilla.knowledge

import com.ancilla.seed.Bus
import com.ancilla.seed.Msg
import com.ancilla.seed.Seeds
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/**
 * Bench time in the workshop. "Did 40 minutes on the jasper pendant, sanded the back" logs a session
 * against a hobby project (making it if it's new), and the Sunday review gets a weekly look:
 * sessions, time, what got done, what's next and what's gone quiet.
 */
object Workshop {
    private const val KEY = "bench"
    private const val KEEP_DAYS = 120L

    data class Session(val project: String, val minutes: Int, val done: String, val day: LocalDate)

    private fun load(kb: KnowledgeBrain): JSONArray = try { JSONArray(kb.store.get(KEY) ?: "[]") } catch (e: Exception) { JSONArray() }

    fun sessions(kb: KnowledgeBrain): List<Session> {
        val a = load(kb)
        return (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val d = try { LocalDate.parse(o.optString("day")) } catch (e: Exception) { return@mapNotNull null }
            Session(o.optString("p"), o.optInt("min"), o.optString("done"), d)
        }
    }

    /** Exact name first, then a name that contains what they said (or the other way round). */
    fun match(names: List<String>, said: String): String? {
        val s = said.trim().lowercase().removePrefix("the ").removePrefix("my ")
        if (s.isBlank()) return null
        names.firstOrNull { it.lowercase() == s }?.let { return it }
        return names.filter { it.lowercase().contains(s) || s.contains(it.lowercase()) }.minByOrNull { it.length }
    }

    fun log(kb: KnowledgeBrain, project: String, minutes: Int, done: String, next: String): String {
        if (project.isBlank()) return "Which project was it?"
        val mins = minutes.coerceIn(0, 12 * 60)
        val active = Projects.active(kb)
        val name = match(active.map { it.name }, project)
        val isNew = name == null
        if (isNew) Projects.add(kb, project.trim().replaceFirstChar { it.uppercase() }, next.trim())
        val p = Projects.active(kb).first { it.name.equals(name ?: project.trim(), ignoreCase = true) }
        val note = listOfNotNull(if (mins > 0) "$mins min" else null, done.trim().ifBlank { null }).joinToString(": ")
        Projects.update(kb, p.id, next = next.trim().ifBlank { null }, note = note.ifBlank { "worked on it" })

        val a = load(kb)
        a.put(JSONObject().put("p", p.name).put("min", mins).put("done", done.trim().take(160)).put("day", LocalDate.now().toString()))
        val cutoff = LocalDate.now().minusDays(KEEP_DAYS)
        val keep = JSONArray()
        for (i in 0 until a.length()) {
            val o = a.getJSONObject(i)
            val d = try { LocalDate.parse(o.optString("day")) } catch (e: Exception) { null }
            if (d != null && !d.isBefore(cutoff)) keep.put(o)
        }
        kb.store.put(KEY, keep.toString())
        kb.journal("Bench time: ${p.name}${if (mins > 0) ", $mins min" else ""}.")

        val week = minutesSince(kb, LocalDate.now().minusDays(6))
        val nextLine = next.trim().ifBlank { p.next }.let { if (it.isNotBlank()) " Next: $it." else " What's the next step?" }
        return (if (isNew) "Started a project, ${p.name}, and logged the session." else "Logged on ${p.name}.") +
            (if (week > 0) " That's ${hm(week)} at the bench this week." else "") + nextLine
    }

    fun minutesSince(kb: KnowledgeBrain, from: LocalDate) = sessions(kb).filter { !it.day.isBefore(from) }.sumOf { it.minutes }

    fun hm(m: Int): String = when {
        m < 60 -> "$m min"
        m % 60 == 0 -> "${m / 60} h"
        else -> "${m / 60} h ${m % 60} min"
    }

    /** The Sunday review's weekly look at the workshop. Empty when nothing's going on. */
    fun weekLines(kb: KnowledgeBrain, today: LocalDate = LocalDate.now()): List<String> =
        weekLines(sessions(kb), Projects.active(kb).map { it.name to it.next }, today)

    fun weekLines(all: List<Session>, active: List<Pair<String, String>>, today: LocalDate): List<String> {
        val from = today.minusDays(6)
        val week = all.filter { !it.day.isBefore(from) && !it.day.isAfter(today) }
        val before = all.filter { it.day.isBefore(from) && !it.day.isBefore(from.minusDays(7)) }
        if (week.isEmpty() && active.isEmpty()) return emptyList()
        val out = ArrayList<String>()
        if (week.isEmpty()) {
            out.add("Workshop: no bench time logged this week.")
        } else {
            val total = week.sumOf { it.minutes }
            val days = week.map { it.day }.distinct().size
            val prev = before.sumOf { it.minutes }
            val trend = when {
                prev == 0 || total == 0 -> ""
                total > prev * 1.2 -> ", up from ${hm(prev)}"
                total < prev * 0.8 -> ", down from ${hm(prev)}"
                else -> ", about the same as last week"
            }
            out.add("Workshop: ${week.size} session${if (week.size == 1) "" else "s"} on $days day${if (days == 1) "" else "s"}" +
                (if (total > 0) ", ${hm(total)}$trend" else "") + ".")
            for ((p, ss) in week.groupBy { it.project }.entries.sortedByDescending { e -> e.value.sumOf { it.minutes } }.take(4)) {
                val done = ss.map { it.done }.filter { it.isNotBlank() }.distinct().take(2).joinToString("; ")
                val mins = ss.sumOf { it.minutes }
                out.add("  $p: ${if (mins > 0) hm(mins) else "${ss.size} session${if (ss.size == 1) "" else "s"}"}" + (if (done.isNotBlank()) " ($done)" else ""))
            }
        }
        val touched = week.map { it.project.lowercase() }.toSet()
        active.firstOrNull { it.second.isNotBlank() && it.first.lowercase() in touched }?.let { out.add("Next up: ${it.second} on ${it.first}.") }
            ?: active.firstOrNull { it.second.isNotBlank() }?.let { out.add("Next up: ${it.second} on ${it.first}.") }
        val quiet = active.map { it.first }.filter { it.lowercase() !in touched }
        if (quiet.isNotEmpty() && week.isNotEmpty()) out.add("Not touched this week: ${quiet.take(3).joinToString(", ")}.")
        return out
    }
}
