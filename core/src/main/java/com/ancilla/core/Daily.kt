package com.ancilla.core

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.ancilla.seed.Bus
import com.ancilla.seed.Msg
import com.ancilla.seed.Nudge
import com.ancilla.seed.SeedRuntime
import com.ancilla.seed.Seeds
import com.ancilla.seed.Text
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.util.concurrent.TimeUnit

/**
 * The daily rhythm: morning briefing, evening wind-down recap, one journal question,
 * relationship nudges and the Sunday weekly review. Each can be switched off in Settings.
 */
object Daily {
    data class Job(val key: String, val label: String, val defaultTime: String)

    val JOBS = listOf(
        Job("morning", "Morning briefing", "auto"),
        Job("evening", "Evening wind-down recap", "auto"),
        Job("journal", "Journal question", "20:30"),
        Job("people", "Relationship nudges", "18:00"),
        Job("review", "Weekly review (Sundays)", "19:00"),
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

    /** Called every ~30 minutes: run any job whose time has come today. */
    suspend fun run(ctx: Context, core: CoreBrain) {
        val now = LocalTime.now()
        val today = LocalDate.now()
        for (job in JOBS) {
            if (!enabled(core, job.key)) continue
            if (job.key == "review" && today.dayOfWeek != DayOfWeek.SUNDAY) continue
            val doneKey = "job:${job.key}:done"
            if (s(core).get(doneKey) == today.toString()) continue
            val at = timeFor(ctx, core, job.key)
            if (now.isBefore(at) || now.isAfter(at.plusMinutes(90))) continue
            s(core).put(doneKey, today.toString())
            when (job.key) {
                "morning" -> { briefing(ctx, core, "morning"); Business.daily(ctx) }
                "evening" -> briefing(ctx, core, "evening")
                "journal" -> journalQuestion(ctx, core)
                "people" -> people(ctx, core)
                "review" -> weeklyReview(ctx, core)
            }
        }
    }

    // ------------------------------------------------------------------ briefings

    suspend fun facts(core: CoreBrain, kind: String): String {
        val sb = StringBuilder()
        for (id in Seeds.ALL) {
            if (id == Seeds.CORE) continue
            val r = Bus.request(core.ctx, id, Msg.BRIEF, JSONObject().put("kind", kind), 8_000) ?: continue
            val arr = r.optJSONArray("lines") ?: continue
            for (i in 0 until arr.length()) sb.append("- ").append(Seeds.name(id)).append(": ").append(arr.optString(i)).append("\n")
        }
        val steps = core.db.goals().filter { it.level == "day" || it.level == "week" }.take(5)
        if (steps.isNotEmpty()) sb.append("- Goal ladder: ").append(steps.joinToString("; ") { it.title }).append("\n")
        sb.append(Connect.briefLines(core.ctx, kind))
        if (kind == "morning") priority(sb.toString(), steps.firstOrNull()?.title)?.let { sb.insert(0, "- Top priority: $it\n") }
        return sb.toString().trim()
    }

    /**
     * The one thing that matters most this morning, chosen by plain rules so it's predictable:
     * something someone is waiting on, then a trip today, then today's goal step, then training.
     */
    fun priority(facts: String, goalStep: String?): String? {
        val lines = facts.lines().map { it.removePrefix("- ").trim() }.filter { it.isNotBlank() }
        lines.firstOrNull { it.contains("overdue", ignoreCase = true) }?.let { return it.substringAfter(": ").trimEnd('.') }
        lines.firstOrNull { it.contains("Field trip today", ignoreCase = true) }?.let { return it.substringAfter(": ").trimEnd('.') }
        goalStep?.let { return it }
        lines.firstOrNull { it.contains("session:", ignoreCase = true) }?.let { return "today's training" }
        return null
    }

    /** Draft tomorrow's morning briefing overnight, so it's instant at wake-up. */
    suspend fun draftMorning(ctx: Context, core: CoreBrain) {
        val f = facts(core, "morning")
        val text = Chat.compose(
            ctx, MORNING_TASK, f, 900
        ) ?: plain("Good morning.", f)
        s(core).put("draft:morning", JSONObject().put("date", LocalDate.now().plusDays(1).toString()).put("text", text).toString())
    }

    private const val MORNING_TASK = "Write a spoken morning plan of at most 120 words. Start right after 'Good morning' with the top priority " +
        "and why it comes first. Then sleep and today's training in a sentence, the next step on their goals, and one thing to learn. " +
        "Plain sentences, no lists, no greetings beyond 'Good morning'. If a fact isn't given, leave it out rather than guess."

    private fun plain(opening: String, f: String) =
        opening + " " + f.lines().take(6).joinToString(" ") { it.removePrefix("- ").trimEnd('.') + "." }

    suspend fun briefing(ctx: Context, core: CoreBrain, kind: String) {
        val text = if (kind == "morning") {
            // Written fresh now, so last night's sleep and today's readiness are in it; the overnight draft is the fallback.
            val f = facts(core, "morning")
            Chat.compose(ctx, MORNING_TASK, f, 900)
                ?: s(core).get("draft:morning")?.let { JSONObject(it) }?.takeIf { it.optString("date") == LocalDate.now().toString() }?.optString("text")
                ?: plain("Good morning.", f)
        } else {
            val f = facts(core, "evening")
            Chat.compose(ctx, "Write a calm spoken evening recap of at most 100 words: what went well today, what's set for tomorrow, and when wind-down starts. No guilt.", f)
                ?: plain("Evening recap.", f)
        }
        core.db.addReview(kind, text)
        deliver(ctx, text, "briefing")
    }

    /** In your ears if your Buds are in; otherwise as text. */
    fun deliver(ctx: Context, text: String, kind: String) {
        val spoken = Voice.sayIfBuds(ctx, text)
        if (!spoken) Nudge.post(ctx, Seeds.CORE, text, kind = kind, urgent = true)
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

    private suspend fun journalQuestion(ctx: Context, core: CoreBrain) {
        val q = Chat.compose(ctx, "Ask one short, specific journal question for tonight based on their day. One sentence, a question.", facts(core, "evening"), 200)
            ?.lineSequence()?.firstOrNull { it.contains("?") }
            ?: QUESTIONS[LocalDate.now().dayOfYear % QUESTIONS.size]
        s(core).put("journal:question", q)
        deliver(ctx, "Journal question: $q Answer in Leaf when you're ready.", "journal")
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
                "and ONE focus for next week. Honest, no shame, end with the focus.", f.toString(), 1800
        ) ?: ("Weekly review.\n" + f)
        core.db.addReview("week", text)
        Bus.send(core.ctx, Seeds.MEMORY, Msg.STORE, JSONObject().put("kind", "review").put("importance", 0.6).put("text", text))
        deliver(ctx, Text.clip(text, 600), "review")
    }

    // ------------------------------------------------------------------ overnight

    suspend fun overnight(ctx: Context, core: CoreBrain) {
        // Each part's day becomes one memory, and tomorrow's briefing is prepared.
        val f = facts(core, "evening")
        if (f.isNotBlank()) {
            Bus.send(core.ctx, Seeds.MEMORY, Msg.STORE, JSONObject().put("kind", "day").put("importance", 0.4)
                .put("text", "Day summary ${LocalDate.now()}:\n$f"))
        }
        if (enabled(core, "morning")) draftMorning(ctx, core)
    }
}

/** Heavy jobs wait until the phone is charging and idle, roughly once a night. */
class NightWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext
        val hour = LocalTime.now().hour
        if (hour in 9..20) return Result.success() // only at night
        val core = SeedRuntime.brain(app, Seeds.CORE)
        if (core.store.get("night:done") == LocalDate.now().toString()) return Result.success()
        core.store.put("night:done", LocalDate.now().toString())
        for (id in listOf(Seeds.MEMORY, Seeds.BODY, Seeds.MIND, Seeds.KNOWLEDGE, Seeds.CORE)) {
            val ctx = SeedRuntime.seedContext(app, id)
            if (!SeedRuntime.isStarted(ctx)) continue
            val b = SeedRuntime.brain(ctx)
            try { b.overnight() } catch (e: Exception) { b.journal("Overnight problem: ${e.message}") }
        }
        return Result.success()
    }

    companion object {
        fun schedule(ctx: Context) {
            val c = Constraints.Builder().setRequiresCharging(true).setRequiresDeviceIdle(true).build()
            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(
                "leaf-night", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<NightWorker>(3, TimeUnit.HOURS).setConstraints(c).build()
            )
        }
    }
}
