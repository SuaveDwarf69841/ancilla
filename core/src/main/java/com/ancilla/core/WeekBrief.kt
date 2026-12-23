package com.ancilla.core

import android.content.Context
import com.ancilla.seed.Feedback
import com.ancilla.seed.SeedRuntime
import com.ancilla.seed.Seeds
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Leaf's week in a few lines, made to be copied or shared by hand.
 *
 * Topics, guidance wording and the reasons behind a change can come from notes and memories,
 * so nothing here is copied from the journal: each change is named from the fixed words below,
 * and anything unrecognised becomes "a change to itself". Only numbers pass through.
 */
object WeekBrief {
    enum class Outcome(val title: String) {
        HELPED("Helped, so it stayed"),
        KEPT("Kept, no clear difference yet"),
        UNDONE("Undone"),
        TESTING("Still being tested"),
    }

    data class Change(val part: String, val what: String, val outcome: Outcome, val note: String = "")

    /** Votes for one part: how many, and how many of them were Helpful. */
    data class Votes(val part: String, val n: Int, val good: Int)

    data class Week(
        val from: LocalDate,
        val to: LocalDate,
        val version: Long,
        val started: Int,
        val declined: Int,
        val changes: List<Change>,
        val votes: List<Votes>,
        val check: Pair<Int, Int>?,
        val checkBefore: Pair<Int, Int>?,
        val problems: Int,
    ) {
        val quiet get() = started == 0 && declined == 0 && changes.isEmpty() && votes.isEmpty() && check == null && problems == 0
    }

    private const val PER_LIST = 6

    private val SETTINGS = mapOf(
        "lookbackDays" to "days of health data it checks",
        "alertK" to "how unusual a reading must be to mention",
        "windDownMin" to "minutes of wind-down before bed",
        "waterGlasses" to "glasses of water a day it aims for",
        "minR" to "how strong a pattern must be to mention",
        "windowDays" to "days it looks back for patterns",
        "scrollMinutes" to "minutes of scrolling before a nudge",
        "passageChars" to "length of library passages",
        "digestPerTopic" to "items per topic in the digest",
        "contextNodes" to "memories used per answer",
        "knowledgePassages" to "library passages used per answer",
        "directness" to "how direct it is",
        "explainDepth" to "how much it explains",
        "nudgeEagerness" to "how readily it nudges",
        "linkThreshold" to "how alike memories must be to link",
        "spreadDecay" to "how far one memory leads to others",
        "hebbRate" to "how fast memory links strengthen",
        "edgeDecayPerDay" to "how fast memory links fade",
        "warmDays" to "days a memory stays fresh",
        "coldDays" to "days before a memory is compressed",
        "protectImportance" to "how important a memory must be to protect",
        "meaningThreshold" to "how alike in meaning memories must be to link",
        "meaningWeight" to "how much meaning counts in search",
    )

    private val SKILLS = mapOf(
        "watch" to "a new topic to watch",
        "guard" to "a new kind of memory to protect",
        "alert" to "a new health alert",
        "rule" to "a new pattern to look for",
    )

    private val PARTS = Seeds.ALL.joinToString("|") { Seeds.name(it) }
    private val RESULT = Regex("^(Kept|Rolled back) ($PARTS): (.*) — ([^—]*)$", RegexOption.DOT_MATCHES_ALL)
    private val SCORES = Regex("(\\d+[.,]\\d+) → (\\d+[.,]\\d+)")
    private val SETTING = Regex("(\\w+) → (-?\\d+(?:\\.\\d+)?)")
    private val PROBLEM = Regex("^(Tick|Daily jobs|App check|Self-check|Overnight|Reflection|Trip reminder) problem: ")

    /** A change in fixed words. [desc] is what Proposals.describe wrote; none of its free text survives. */
    fun plain(desc: String): String {
        if (desc.startsWith("add playbook line")) return "a new line of guidance"
        if (desc.startsWith("change playbook line")) return "a reworded line of guidance"
        if (desc.startsWith("remove playbook line")) return "a line of guidance removed"
        if (desc.startsWith("new skill ")) return SKILLS[desc.removePrefix("new skill ").substringBefore(':')] ?: "a new ability"
        val named = desc.split(", ").map { s ->
            val m = SETTING.matchEntire(s) ?: return "a change to itself"
            val label = SETTINGS[m.groupValues[1]] ?: return "a change to itself"
            "$label: ${m.groupValues[2].removeSuffix(".0")}"
        }
        return named.joinToString(", ")
    }

    /** The result one journal line records, or null if it isn't one. Reads the older "fitness" wording too. */
    fun result(line: String): Change? {
        val m = RESULT.matchEntire(line.trim()) ?: return null
        val (verb, part, desc, tail) = m.destructured
        val scores = SCORES.find(tail)?.destructured?.toList()?.map { it.replace(',', '.') }
        val rise = scores?.let { (a, b) -> b.toDouble() - a.toDouble() } ?: 0.0
        val outcome = when {
            verb != "Kept" -> Outcome.UNDONE
            rise >= Governor.GAIN - 1e-9 -> Outcome.HELPED
            else -> Outcome.KEPT
        }
        val note = listOfNotNull(
            scores?.let { (a, b) -> if (a == b) "score stayed at $a" else "score $a → $b" },
            "from your votes".takeIf { "from your feedback" in tail },
        ).joinToString(", ")
        return Change(part, plain(desc), outcome, note)
    }

    fun problems(lines: List<String>): Int = lines.count { PROBLEM.containsMatchIn(it) }

    /** What goes on screen, to the clipboard and to the share sheet: always this same text. */
    fun text(w: Week): String = buildString {
        val day = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
        append("Leaf's week, ${w.from.format(day)} to ${w.to.format(day)} ${w.to.year} (version ${w.version})\n")
        fun n(o: Outcome) = w.changes.count { it.outcome == o }
        if (w.started == 0 && w.changes.isEmpty()) append("Leaf changed nothing about itself this week.")
        else append("Changes: ${w.started} started, ${n(Outcome.HELPED) + n(Outcome.KEPT)} kept, ${n(Outcome.UNDONE)} undone, ${n(Outcome.TESTING)} still being tested.")
        if (w.declined > 0) append(" The council turned down ${w.declined}.")
        append("\n")
        for (o in Outcome.entries) {
            val lines = w.changes.filter { it.outcome == o }
                .map { c -> "${c.part}: ${c.what}" + if (c.note.isBlank()) "" else " (${c.note})" }
                .groupingBy { it }.eachCount().map { (l, k) -> if (k == 1) l else "$l, $k times" }
            if (lines.isEmpty()) continue
            append("\n${o.title}:\n")
            for (l in lines.take(PER_LIST)) append("• $l\n")
            if (lines.size > PER_LIST) append("• and ${lines.size - PER_LIST} more\n")
        }
        append("\n")
        if (w.votes.isEmpty()) append("Your votes: none this week.\n")
        else append("Your votes: ${w.votes.sumOf { it.good }} of ${w.votes.sumOf { it.n }} helpful (")
            .append(w.votes.joinToString(", ") { "${it.part} ${it.good} of ${it.n}" }).append(").\n")
        w.check?.let { (p, of) ->
            append("Self-check: $p of $of passed")
            w.checkBefore?.let { (bp, bof) -> append(", $bp of $bof the time before") }
            append(".\n")
        }
        if (w.problems > 0) append("Background problems: ${w.problems}.\n")
    }.trim()

    fun read(ctx: Context, core: CoreBrain, days: Int = 7): Week {
        val now = System.currentTimeMillis()
        val since = now - days * 86_400_000L
        fun week(id: String) = SeedRuntime.brain(ctx, id).store.journalList(2000).filter { it.first > since }.map { it.second }
        val log = week(Seeds.CORE)
        val testing = core.store.withPrefix("trial:").mapNotNull { (k, v) ->
            try { Change(Seeds.name(k.removePrefix("trial:")), plain(JSONObject(v).optString("desc")), Outcome.TESTING) } catch (e: Exception) { null }
        }
        val zone = ZoneId.systemDefault()
        return Week(
            from = Instant.ofEpochMilli(since).atZone(zone).toLocalDate().plusDays(1),
            to = Instant.ofEpochMilli(now).atZone(zone).toLocalDate(),
            version = SelfCheck.build(ctx),
            started = log.count { it.startsWith("Applied ") },
            declined = log.count { it.startsWith("Declined ") },
            changes = log.mapNotNull { result(it) } + testing,
            votes = Seeds.ALL.mapNotNull { id ->
                val (n, share) = Feedback.window(ctx, id, since, now)
                if (n == 0) null else Votes(Seeds.name(id), n, Math.round(share * n).toInt())
            },
            check = SelfCheck.passed(core, "selfcheck:last"),
            checkBefore = SelfCheck.passed(core, "selfcheck:prev"),
            problems = Seeds.ALL.sumOf { problems(if (it == Seeds.CORE) log else week(it)) },
        )
    }
}
