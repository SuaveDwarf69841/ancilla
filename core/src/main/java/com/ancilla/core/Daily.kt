package com.ancilla.core

import android.content.Context
import com.ancilla.seed.Bus
import com.ancilla.seed.Msg
import com.ancilla.seed.Nudge
import com.ancilla.seed.Policy
import com.ancilla.seed.Rhythm
import com.ancilla.seed.Seeds
import com.ancilla.seed.Text
import kotlinx.coroutines.CancellationException
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime

/**
 * The daily rhythm: morning briefing, evening wind-down recap, one journal question,
 * relationship nudges and the Sunday weekly review. Each can be switched off in Settings.
 */
object Daily {
    /** [lateMinutes]: how long after its time a missed job is still worth doing. */
    data class Job(val key: String, val label: String, val defaultTime: String, val lateMinutes: Int = 180)

    val JOBS = listOf(
        Job("morning", "Morning briefing", "auto", lateMinutes = 300),
        Job("evening", "Evening wind-down recap", "auto"),
        Job("journal", "Journal question", "20:30"),
        Job("people", "Relationship nudges", "18:00", lateMinutes = 240),
        Job("review", "Weekly review (Sundays)", "19:00", lateMinutes = 240),
    )

    private fun s(core: CoreBrain) = core.store

    fun enabled(core: CoreBrain, key: String) = s(core).get("job:$key:on") != "0"
    fun setEnabled(core: CoreBrain, key: String, on: Boolean) = s(core).put("job:$key:on", if (on) "1" else "0")
    fun timeSetting(core: CoreBrain, key: String) = s(core).get("job:$key:time") ?: JOBS.first { it.key == key }.defaultTime
    fun setTime(core: CoreBrain, key: String, t: String) = s(core).put("job:$key:time", t)

    /** The actual time today, learning from your routines when set to "auto". */
    suspend fun timeFor(ctx: Context, core: CoreBrain, key: String): LocalTime {
        val setting = timeSetting(core, key)
        if (setting != "auto") return parse(setting) ?: LocalTime.of(7, 0)
        return when (key) {
            "morning" -> {
                val wake = Bus.request(core.ctx, Seeds.MIND, Msg.STATUS)?.optJSONObject("detail")?.optString("wake")
                (wake?.let { parse(it) } ?: LocalTime.of(6, 45)).plusMinutes(15)
            }
            "evening" -> {
                val bed = Bus.request(core.ctx, Seeds.BODY, Msg.STATUS)?.optJSONObject("detail")?.optString("bedtime")
                (bed?.let { parse(it) } ?: LocalTime.of(22, 0)).minusMinutes(60)
            }
            else -> LocalTime.of(12, 0)
        }
    }

    fun parse(s: String): LocalTime? = try { LocalTime.parse(s.trim().padStart(5, '0')) } catch (e: Exception) { null }

    /**
     * Called every ~30 minutes: run any job whose time has come today. A job counts as done just before
     * its words reach you, so one that Android cuts short while it is being written is tried again.
     */
    suspend fun run(ctx: Context, core: CoreBrain) {
        val now = LocalTime.now()
        val today = LocalDate.now()
        for (job in JOBS) {
            if (!enabled(core, job.key)) continue
            if (job.key == "review" && today.dayOfWeek != DayOfWeek.SUNDAY) continue
            val doneKey = "job:${job.key}:done"
            if (s(core).get(doneKey) == today.toString()) continue
            if (!Rhythm.due(now, timeFor(ctx, core, job.key), job.lateMinutes, Policy.isQuietNow(ctx, now))) continue

            // Tries that never came back: Leaf was closed, most likely while the model was loading.
            val triesKey = "job:${job.key}:tries"
            val lost = s(core).get(triesKey)?.takeIf { it.startsWith("$today ") }?.substringAfter(' ')?.toIntOrNull() ?: 0
            s(core).put(triesKey, "$today ${lost + 1}")
            val done = { s(core).put(doneKey, today.toString()); s(core).delete(triesKey) }
            try {
                val simple = lost >= SIMPLE_AFTER
                when (job.key) {
                    "morning" -> { briefing(ctx, core, "morning", simple, done); Business.daily(ctx) }
                    "evening" -> briefing(ctx, core, "evening", simple, done)
                    "journal" -> journalQuestion(ctx, core, simple, done)
                    "people" -> { done(); people(ctx, core) }
                    "review" -> { if (simple) done(); weeklyReview(ctx, core); done() }
                }
            } catch (e: CancellationException) {
                s(core).put(triesKey, "$today $lost") // Android stopped the run; that isn't the job's fault
                throw e
            } catch (e: Exception) {
                core.journal("${job.label} problem: ${e.message ?: e.javaClass.simpleName}")
                if (lost + 1 >= SIMPLE_AFTER) done()
            }
        }
        keepDayFacts(core)
    }

    /** After this many lost tries a job is written without the thinking model. */
    private const val SIMPLE_AFTER = 2

    /**
     * What the parts say about today, kept from the evening on. The day's summary is stored overnight,
     * often after midnight, when the parts would already be talking about the new day.
     */
    private suspend fun keepDayFacts(core: CoreBrain) {
        if (LocalTime.now().hour < 20) return
        val kept = s(core).get("day:facts")?.let { try { JSONObject(it) } catch (e: Exception) { null } }
        val now = System.currentTimeMillis()
        if (kept != null && now - kept.optLong("ts") in 0 until 55 * 60_000L) return
        s(core).put("day:facts", JSONObject().put("date", LocalDate.now().toString()).put("ts", now).put("text", facts(core, "evening")).toString())
    }

    // ------------------------------------------------------------------ briefings

    /** What every part says for this briefing or review. [day] is tomorrow when the morning is drafted overnight. */
    suspend fun facts(core: CoreBrain, kind: String, day: LocalDate = Goals.today()): String {
        val sb = StringBuilder()
        for (id in Seeds.ALL) {
            if (id == Seeds.CORE) continue
            val r = Bus.request(core.ctx, id, Msg.BRIEF, JSONObject().put("kind", kind), 8_000) ?: continue
            val arr = r.optJSONArray("lines") ?: continue
            for (i in 0 until arr.length()) sb.append("- ").append(Seeds.name(id)).append(": ").append(arr.optString(i)).append("\n")
        }
        for (l in Goals.brief(core, kind, day)) sb.append("- Goals: ").append(l).append("\n")
        sb.append(Connect.briefLines(core.ctx, kind))
        if (kind == "morning") priority(sb.toString(), Goals.lead(core, day))?.let { sb.insert(0, "- Top priority: $it\n") }
        return sb.toString().trim()
    }

    /**
     * The one thing that matters most this morning, chosen by plain rules so it's predictable:
     * something someone is waiting on, then a trip today, then today's step toward a goal, then training.
     */
    fun priority(facts: String, goalStep: String?): String? {
        val lines = facts.lines().map { it.removePrefix("- ").trim() }.filter { it.isNotBlank() }
        lines.firstOrNull { it.contains("overdue", ignoreCase = true) }?.let { return it.substringAfter(": ").trimEnd('.') }
        lines.firstOrNull { it.contains("Field trip today", ignoreCase = true) }?.let { return it.substringAfter(": ").trimEnd('.') }
        goalStep?.let { return it }
        lines.firstOrNull { it.contains("session:", ignoreCase = true) }?.let { return "today's training" }
        return null
    }

    /** Draft the morning briefing for [date] overnight, as the fallback for when the model can't write it at wake-up. */
    suspend fun draftMorning(ctx: Context, core: CoreBrain, date: LocalDate) {
        val f = facts(core, "morning", date)
        val text = Chat.compose(
            ctx, MORNING_TASK, f, 900
        ) ?: plain("Good morning.", f)
        s(core).put("draft:morning", JSONObject().put("date", date.toString()).put("text", text).toString())
    }

    private const val MORNING_TASK = "Write a spoken morning plan of at most 120 words. Start right after 'Good morning' with the top priority " +
        "and why it comes first. Then sleep and today's training in a sentence, the next step on their goals, and one thing to learn. " +
        "If two of the facts bear on each other, say how. " +
        "Plain sentences, no lists, no greetings beyond 'Good morning'. If a fact isn't given, leave it out rather than guess."

    private fun plain(opening: String, f: String) =
        opening + " " + f.lines().take(6).joinToString(" ") { it.removePrefix("- ").trimEnd('.') + "." }

    suspend fun briefing(ctx: Context, core: CoreBrain, kind: String, simple: Boolean = false, done: () -> Unit = {}) {
        suspend fun write(task: String, f: String, max: Int) = if (simple) null else Chat.compose(ctx, task, f, max)
        val text = if (kind == "morning") {
            // Written fresh now, so last night's sleep and today's readiness are in it; the overnight draft is the fallback.
            val f = facts(core, "morning")
            write(MORNING_TASK, f, 900)
                ?: s(core).get("draft:morning")?.let { JSONObject(it) }?.takeIf { it.optString("date") == LocalDate.now().toString() }?.optString("text")
                ?: plain("Good morning.", f)
        } else {
            val f = facts(core, "evening")
            write("Write a calm spoken evening recap of at most 100 words: what went well today, what's set for tomorrow, and when wind-down starts. " +
                "Leave out what they missed. End quietly, without a question.", f, 1200)
                ?: plain("That's the day.", f)
        }
        done()
        core.db.addReview(kind, text)
        deliver(ctx, text, "briefing")
    }

    /** In your ears if your Buds are in; otherwise as text. */
    fun deliver(ctx: Context, text: String, kind: String) {
        fun show() { Nudge.post(ctx, Seeds.CORE, text, kind = kind, urgent = true) }
        if (!Voice.sayIfBuds(ctx, text) { show() }) show()
    }

    // ------------------------------------------------------------------ journal, people, review

    private val QUESTIONS = listOf(
        "What's one thing that went better than expected today?",
        "What did you learn today, even something small?",
        "What drained your energy today, and what restored it?",
        "What's one thing you'd do differently tomorrow?",
        "Who made your day better, and did they know?",
        "What are you putting off, and what's the smallest first step?",
        "What did you make or fix with your hands this week?",
    )

    private suspend fun journalQuestion(ctx: Context, core: CoreBrain, simple: Boolean, done: () -> Unit) {
        val q = (if (simple) null else Chat.compose(ctx, "Ask one short journal question for tonight about something that really happened in their day, because you'd like to know. One sentence, a question.", facts(core, "evening"), 200))
            ?.lineSequence()?.firstOrNull { it.contains("?") }
            ?: QUESTIONS[LocalDate.now().dayOfYear % QUESTIONS.size]
        done()
        s(core).put("journal:question", q)
        deliver(ctx, "Before the day closes: $q Answer whenever it suits.", "journal")
    }

    fun answerJournal(core: CoreBrain, answer: String) {
        val q = s(core).get("journal:question") ?: "Journal"
        Bus.send(core.ctx, Seeds.MEMORY, Msg.STORE, JSONObject().put("kind", "journal").put("importance", 0.6).put("text", "$q\n$answer"))
        s(core).delete("journal:question")
    }

    private fun people(ctx: Context, core: CoreBrain) {
        val now = System.currentTimeMillis()
        val due = core.db.people().filter { now - it.last > it.everyDays * 86_400_000L }
        if (due.isEmpty()) return
        val p = due.minByOrNull { it.last }!!
        val days = (now - p.last) / 86_400_000L
        val note = if (p.note.isNotBlank()) " (${p.note})" else ""
        Nudge.post(ctx, Seeds.MIND, "It's been $days days since you last reached out to ${p.name}$note. A quick hello?", kind = "people")
    }

    suspend fun weeklyReview(ctx: Context, core: CoreBrain) {
        val f = StringBuilder(facts(core, "review")) // the kind every part answers its weekly lines to
        val weekAgo = System.currentTimeMillis() - 7 * 86_400_000L
        f.append("\n- Goal steps done this week: ").append(core.db.doneSince(weekAgo))
        val week = try { WeekBrief.read(ctx, core) } catch (e: Exception) { null }
        if (week != null && !week.quiet) f.append("\n- How Leaf changed itself:\n").append(WeekBrief.text(week))
        val gains = Stats.log(ctx, 40).filter { it.first > weekAgo }
        if (gains.isNotEmpty()) f.append("\n- Stat gains: ").append(gains.joinToString("; ") { "${it.second} ${it.third}" })
        val text = Chat.compose(
            ctx, "Write the Sunday weekly review in under 220 words: how the week went in each area, what changed in each part, " +
                "one link between areas if the facts show one, and ONE focus for next week. Honest, no shame, end with the focus.", f.toString(), 1800
        ) ?: ("Weekly review.\n" + f)
        core.db.addReview("week", text)
        Bus.send(core.ctx, Seeds.MEMORY, Msg.STORE, JSONObject().put("kind", "review").put("importance", 0.6).put("text", text))
        deliver(ctx, Text.clip(text, 600), "review")
    }

    // ------------------------------------------------------------------ overnight

    /** The day that ended with [night] becomes one memory. */
    suspend fun rememberDay(core: CoreBrain, night: LocalDate) {
        val kept = s(core).get("day:facts")?.let { try { JSONObject(it) } catch (e: Exception) { null } }
        val f = when {
            LocalDate.now() == night -> facts(core, "evening")
            kept?.optString("date") == night.toString() -> kept.optString("text")
            else -> "" // the day has gone and nothing was kept; a wrong summary is worse than none
        }
        if (f.isBlank()) return
        Bus.send(core.ctx, Seeds.MEMORY, Msg.STORE, JSONObject().put("kind", "day").put("importance", 0.4)
            .put("text", "Day summary $night:\n$f"))
    }
}
