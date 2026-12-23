package com.ancilla.knowledge

import com.ancilla.seed.About
import com.ancilla.seed.Days
import org.json.JSONObject
import java.time.LocalDate

/** Knowledge's records on what they just asked, one fact a line, saying outright what isn't recorded. */
internal object Asked {
    fun lines(kb: KnowledgeBrain, p: JSONObject): List<String> {
        val a = p.optJSONArray("about") ?: return emptyList()
        val about = (0 until a.length()).map { a.optString(it) }.toSet()
        val text = p.optString("text")
        val day = About.DAY in about
        val today = LocalDate.now()
        val out = ArrayList<String>()
        if (About.STUDY in about || day) {
            val due = kb.tutor.dueCount()
            out.add("Study cards due now: $due" + (if (due > 0) ", about ${kb.tutor.minutesFor(due)} min" else "") + ". Reviewed today: ${kb.tutor.reviewedToday()}.")
            Courses.current(kb)?.let { out.add("Next short lesson, waiting in Learn: \"${it.next}\" from \"${it.guide}\", about ${it.minutes} min.") }
            Paths.current(kb)?.let { (topic, step) -> out.add("Learning path: $topic. Next step: ${step.trimEnd('.')}.") }
                ?: if (About.STUDY in about) out.add("Learning path: none started.") else Unit
        }
        val projects = Projects.active(kb)
        val asked = projects.filter { About.names(text, it.name) }
        if (asked.isNotEmpty() || About.PROJECTS in about || day) {
            for (x in asked.ifEmpty { projects.take(if (day) 2 else 4) }) {
                out.add("Project \"${x.name}\", next step: ${x.next.trim().trimEnd('.').ifBlank { "not set" }}. Last touched ${com.ancilla.seed.Text.ago(x.updated)}.")
            }
            if (projects.isEmpty() && About.PROJECTS in about) out.add("Hobby projects: none recorded in Leaf.")
        }
        if (About.PROJECTS in about) out.add("Bench time logged in the last 7 days: ${Workshop.hm(Workshop.minutesSince(kb, today.minusDays(6)))}.")
        val trips = Trips.upcoming(kb)
        if (About.TRIPS in about || trips.any { About.names(text, it.optString("place")) }) {
            if (trips.isEmpty()) out.add("Field trips planned in Leaf: none.")
            trips.take(3).forEachIndexed { i, t -> out.add("${if (i == 0) "Next field trip" else "After that"}: ${t.optString("place")}, ${Days.ahead(LocalDate.parse(t.optString("date")), today)}.") }
            out.add("Finds logged in Leaf: ${kb.store.getLong("finds")}.")
        } else if (day) trips.firstOrNull()?.let { t -> out.add("Next field trip: ${t.optString("place")}, ${Days.ahead(LocalDate.parse(t.optString("date")), today)}.") }
        return out
    }
}
