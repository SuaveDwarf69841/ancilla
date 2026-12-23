package com.ancilla.core

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.provider.AlarmClock
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.ancilla.seed.Bus
import com.ancilla.seed.Feedback
import com.ancilla.seed.LeafDb
import com.ancilla.seed.Mascot
import com.ancilla.seed.Msg
import com.ancilla.seed.Nudge
import com.ancilla.seed.Policy
import com.ancilla.seed.Policy.Level
import com.ancilla.seed.SeedRuntime
import com.ancilla.seed.Seeds
import org.json.JSONObject

/**
 * What Leaf can do, not just say. Every tool has a level:
 *  - AUTO: Leaf just does it (timers, its own reminders, logging into Leaf itself)
 *  - ASK:  Leaf asks you first (anything written into your other apps, alarms, new goals)
 *  - NEVER: payments, messages to other people, deleting anything. Locked; no one can change it.
 */
object Tools {
    /** [what] is written for the model; [shown] is the same thing said to the person, in Settings. */
    data class Tool(val name: String, val part: String, val level: Level, val args: String, val what: String, val shown: String = what)

    val ALL = listOf(
        Tool("remember", Seeds.MEMORY, Level.AUTO, "text", "save something to memory"),
        Tool("set_timer", Seeds.CORE, Level.AUTO, "minutes, label", "start a countdown timer in the Clock app"),
        Tool("set_reminder", Seeds.CORE, Level.AUTO, "minutes, text", "remind them in N minutes with a Leaf notification", "remind you of something later"),
        Tool("set_alarm", Seeds.CORE, Level.ASK, "hour, minute, label", "set an alarm in the Clock app"),
        Tool("log_water", Seeds.BODY, Level.AUTO, "glasses", "log glasses of water"),
        Tool("log_workout", Seeds.BODY, Level.AUTO, "kind, minutes, note", "log a workout"),
        Tool("log_sets", Seeds.BODY, Level.AUTO, "move (push|pull|legs|core), reps (e.g. \"10,9,8\")", "log today's bodyweight sets for one pattern; moves them up a progression when every set hits the top", "log your bodyweight sets"),
        Tool("set_level", Seeds.BODY, Level.AUTO, "move (push|pull|legs|core), exercise", "set where they are on a bodyweight ladder", "set your level in bodyweight training"),
        Tool("log_mood", Seeds.MIND, Level.AUTO, "score (1-5), word", "log today's mood"),
        Tool("start_focus", Seeds.MIND, Level.AUTO, "minutes, topic", "start a focus block"),
        Tool("add_habit", Seeds.MIND, Level.AUTO, "name, per_week (1-7)", "start tracking a habit they want to build", "start tracking a habit"),
        Tool("habit_done", Seeds.MIND, Level.AUTO, "name", "check in a habit they did today", "check in a habit"),
        Tool("drop_habit", Seeds.MIND, Level.AUTO, "name", "stop tracking a habit", "stop tracking a habit"),
        Tool("add_todo", Seeds.CORE, Level.AUTO, "text", "add a step for today to the goal ladder", "add a step for today to your goals"),
        Tool("step_done", Seeds.CORE, Level.AUTO, "step", "tick off a step they finished", "tick off a step you finished"),
        Tool("move_step", Seeds.CORE, Level.AUTO, "step, to (today|tomorrow|a weekday|later)", "move a step to another day", "move a step to another day"),
        Tool("list_add", Seeds.CORE, Level.AUTO, "list (e.g. shopping, workshop), items", "add items to one of their lists", "add items to one of your lists"),
        Tool("list_tick", Seeds.CORE, Level.AUTO, "list, item", "tick an item off one of their lists when they've got or done it", "tick an item off one of your lists"),
        Tool("list_show", Seeds.CORE, Level.AUTO, "list", "read out what's on one of their lists", "read out one of your lists"),
        Tool("add_goal", Seeds.CORE, Level.ASK, "title, level (life|year|month|week)", "add a new goal"),
        Tool("add_card", Seeds.KNOWLEDGE, Level.AUTO, "front, back", "add a review card to the tutor", "add a card for you to learn"),
        Tool("quiz_me", Seeds.KNOWLEDGE, Level.AUTO, "topic (optional)", "ask them one of their due review cards", "quiz you on a card that's due"),
        Tool("grade_card", Seeds.KNOWLEDGE, Level.AUTO, "result (right|close|wrong)", "grade their answer to the waiting review question and get the next one", "mark your quiz answers"),
        Tool("start_path", Seeds.KNOWLEDGE, Level.AUTO, "topic", "plan a step-by-step learning path"),
        Tool("guide_start", Seeds.KNOWLEDGE, Level.AUTO, "topic", "start a step-by-step guide they can follow hands-busy (e.g. cutting a cabochon)", "walk you through a task step by step"),
        Tool("guide_step", Seeds.KNOWLEDGE, Level.AUTO, "action (next|back|repeat)", "move through the step-by-step guide they're following", "move through a step-by-step guide"),
        Tool("plan_trip", Seeds.KNOWLEDGE, Level.AUTO, "place, date (YYYY-MM-DD)", "plan a rock and gem field trip; Leaf sends the kit list the day before"),
        Tool("log_bench", Seeds.KNOWLEDGE, Level.AUTO, "project, minutes, done, next", "log workshop time on a hobby project (made if new): what they did and the next step", "log workshop time on a hobby project: what you did and the next step"),
        Tool("log_find", Seeds.KNOWLEDGE, Level.AUTO, "what, where, note", "log a rock, mineral or gem they found", "log a rock, mineral or gem you found"),
        Tool("app_write", Seeds.CORE, Level.ASK, "app, action, details", "write something into one of their apps", "add something to one of your apps, like Daily Log"),
    )

    private val LOCKED_NEVER = setOf("pay", "send_message", "delete", "call")

    /** Writing into another app always asks first (or never happens). No setting can make it automatic. */
    val ALWAYS_ASKS = setOf("app_write")

    fun level(ctx: Context, t: Tool): Level =
        Policy.level(ctx, t.name, t.level).let { if (it == Level.AUTO && t.name in ALWAYS_ASKS) Level.ASK else it }

    fun describe(ctx: Context): String = buildString {
        append("You can use one tool per reply when it clearly helps. To use one, put this on its own line:\n")
        append("<tool>{\"name\": \"…\", \"args\": {…}}</tool>\n")
        append("Then say in one sentence what you did. Available tools:\n")
        for (t in ALL) {
            val lvl = level(ctx, t)
            if (lvl == Level.NEVER) continue
            val apps = if (t.name == "app_write") Connect.canWrite(ctx).ifBlank { continue } else ""
            append("- ").append(t.name).append("(").append(t.args).append("): ").append(t.what)
            if (apps.isNotBlank()) append(", only these: ").append(apps)
            if (lvl == Level.ASK) append(" [they will be asked to approve]")
            append("\n")
        }
        append("You can never pay for anything, message other people, make calls or delete anything.")
    }

    private val TAG = Regex("<tool>\\s*(\\{.*?\\})\\s*</tool>", RegexOption.DOT_MATCHES_ALL)
    private val BROKEN = Regex("<tool>.*?(</tool>|$)", RegexOption.DOT_MATCHES_ALL)

    /** Finds a tool call in the model's reply: (call, reply with the call removed). A call that makes no sense is left out too. */
    fun parse(reply: String): Pair<JSONObject?, String> {
        val m = TAG.find(reply) ?: return null to reply.replace(BROKEN, "").trim()
        val call = try { JSONObject(m.groupValues[1]) } catch (e: Exception) { null }
        return call to reply.removeRange(m.range).trim()
    }

    /**
     * The part of a half-written reply that can be shown: no tool call, not even the start of one.
     * After a real call nothing more shows, because Leaf answers again once the tool has run.
     */
    fun visible(soFar: String): String {
        val words = TAG.find(soFar)?.let { soFar.substring(0, it.range.first) } ?: soFar.replace(BROKEN, "")
        val at = words.lastIndexOf('<')
        return (if (at >= 0 && "<tool>".startsWith(words.substring(at))) words.substring(0, at) else words).trim()
    }

    /** Run or queue a tool call. Returns a short, plain result for Leaf to report. */
    suspend fun handle(ctx: Context, call: JSONObject): String {
        val name = call.optString("name").substringBefore('(').trim() // small models copy the "(…)" from the list
        var args = call.optJSONObject("args") ?: JSONObject()
        if (name in LOCKED_NEVER) return "Refused: Leaf never does \"$name\"."
        val t = ALL.firstOrNull { it.name == name } ?: return "There's no tool called \"$name\"."
        val level = level(ctx, t)
        // Don't ask for a yes to something the app can't do.
        if (name == "app_write" && level != Level.NEVER) { val (ready, why) = Connect.prepare(ctx, args); args = ready ?: return why }
        return when (level) {
            Level.NEVER -> "Refused: you've set \"$name\" to never."
            Level.ASK -> {
                val id = queue(ctx, t, args)
                "Waiting for your approval (request #$id): ${summary(t, args)}. Approve it on Leaf's home screen."
            }
            Level.AUTO -> run(ctx, t, args)
        }
    }

    fun summary(t: Tool, args: JSONObject): String = "${t.name.replace('_', ' ')} " +
        args.keys().asSequence().joinToString(", ") { "$it: ${args.opt(it)}" }

    private fun queue(ctx: Context, t: Tool, args: JSONObject): Long =
        LeafDb.get(ctx).writableDatabase.insert("actions", null, ContentValues().apply {
            put("ts", System.currentTimeMillis()); put("part", t.part); put("tool", t.name)
            put("args", args.toString()); put("summary", summary(t, args)); put("status", "waiting")
        })

    data class Pending(val id: Long, val tool: String, val args: JSONObject, val summary: String)

    fun pending(ctx: Context): List<Pending> =
        LeafDb.get(ctx).readableDatabase.rawQuery(
            "SELECT id, tool, args, summary FROM actions WHERE status = 'waiting' ORDER BY id", arrayOf<String>()
        ).use { c ->
            val out = ArrayList<Pending>()
            while (c.moveToNext()) out.add(Pending(c.getLong(0), c.getString(1), JSONObject(c.getString(2)), c.getString(3)))
            out
        }

    suspend fun decide(ctx: Context, id: Long, approve: Boolean): String {
        val p = pending(ctx).firstOrNull { it.id == id } ?: return "That request is gone."
        LeafDb.get(ctx).writableDatabase.execSQL(
            "UPDATE actions SET status = ? WHERE id = ?", arrayOf<Any>(if (approve) "approved" else "declined", id)
        )
        val t = ALL.firstOrNull { it.name == p.tool }
        // Saying yes or no to what a part suggested is a verdict on that part, like Helpful / Not helpful.
        Feedback.record(ctx, t?.part ?: Seeds.CORE, "action", p.tool, approve)
        if (!approve) return "Declined."
        if (t == null) return "Unknown tool."
        return run(ctx, t, p.args)
    }

    /** Actually carry out a tool (already allowed). */
    suspend fun run(ctx: Context, t: Tool, a: JSONObject): String {
        val core = SeedRuntime.brain(ctx, Seeds.CORE) as CoreBrain
        return when (t.name) {
            "remember" -> {
                Bus.send(core.ctx, Seeds.MEMORY, Msg.STORE, JSONObject().put("kind", "note").put("text", a.optString("text")).put("importance", 0.6))
                "Saved to memory."
            }
            "set_timer" -> {
                val mins = a.optInt("minutes", 0).coerceIn(1, 24 * 60)
                val i = Intent(AlarmClock.ACTION_SET_TIMER)
                    .putExtra(AlarmClock.EXTRA_LENGTH, mins * 60)
                    .putExtra(AlarmClock.EXTRA_MESSAGE, a.optString("label", "Leaf timer"))
                    .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                try { ctx.startActivity(i); "Timer set for $mins minutes." } catch (e: Exception) { "Couldn't reach the Clock app." }
            }
            "set_alarm" -> {
                val i = Intent(AlarmClock.ACTION_SET_ALARM)
                    .putExtra(AlarmClock.EXTRA_HOUR, a.optInt("hour").coerceIn(0, 23))
                    .putExtra(AlarmClock.EXTRA_MINUTES, a.optInt("minute").coerceIn(0, 59))
                    .putExtra(AlarmClock.EXTRA_MESSAGE, a.optString("label", "Leaf alarm"))
                    .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                try { ctx.startActivity(i); "Alarm set." } catch (e: Exception) { "Couldn't reach the Clock app." }
            }
            "set_reminder" -> {
                val mins = a.optInt("minutes", 0).coerceIn(1, 7 * 24 * 60)
                remind(ctx, mins.toLong(), a.optString("text", "Reminder"))
                "Reminder set for $mins minutes from now."
            }
            "list_add" -> Lists.addItems(core.store, a.optString("list"), a.optString("items"))
            "list_tick" -> Lists.tickItem(core.store, a.optString("list"), a.optString("item"))
            "list_show" -> Lists.show(core.store, a.optString("list"))
            "add_todo" -> {
                val text = a.optString("text").trim()
                if (text.isEmpty()) return "What's the step?"
                Goals.addToday(core, text)
                "Added to today's steps."
            }
            "step_done" -> Goals.finishByName(core, a.optString("step"))
            "move_step" -> Goals.moveByName(core, a.optString("step"), a.optString("to"))
            "add_goal" -> {
                val level = a.optString("level", "month").takeIf { it in setOf("life", "year", "month", "week") } ?: "month"
                core.db.addGoal(null, level, a.optString("title"))
                "Goal added. Goals can break it into small steps."
            }
            "app_write" -> {
                val r = Bus.request(core.ctx, Seeds.CORE, Msg.ACT, JSONObject().put("tool", "app_write").put("args", a), 10_000)
                r?.optString("message")?.takeIf { it.isNotBlank() } ?: "Couldn't reach that app."
            }
            else -> {
                val r = Bus.request(core.ctx, t.part, Msg.ACT, JSONObject().put("tool", t.name).put("args", a), 10_000)
                val msg = r?.optString("message")?.takeIf { it.isNotBlank() } ?: "${Seeds.name(t.part)} didn't answer."
                if (t.name == "log_sets" && r != null) offerToDailyLog(ctx, core, a, r.optString("exercise"))?.let { return "$msg $it" }
                if (t.name == "log_find" && r != null) offerToRockGem(ctx, core, a)?.let { return "$msg $it" }
                msg
            }
        }
    }

    /**
     * After a bodyweight session is logged, offer once a day to copy it into Daily Log, if Daily Log is
     * connected and has a workout action. It waits for your approval like any other write to your apps.
     */
    private fun offerToDailyLog(ctx: Context, core: CoreBrain, a: JSONObject, exercise: String): String? {
        val action = Connect.actionLike(ctx, Mascot.DAILY_LOG, "workout") ?: return null
        val today = java.time.LocalDate.now().toString()
        if (core.store.get("dl:offered") == today) return null
        core.store.put("dl:offered", today)
        val t = ALL.first { it.name == "app_write" }
        val args = JSONObject().put("app", "Daily Log").put("action", action)
            .put("details", JSONObject().put("exercise", exercise.ifBlank { a.optString("move") }).put("reps", a.optString("reps")).put("date", today))
        val id = queue(ctx, t, args)
        return "I've also asked to add today's session to Daily Log (request #$id); approve it on the home screen if you want it there."
    }

    /**
     * After a find is logged, offer to add it to Rock & Gem Guide's collection too, if that app offers a
     * find action. Rock & Gem Guide can reach the internet, so nothing goes there without your approval,
     * and only the find itself is sent (what, where you called it, your note). At most three offers a day.
     */
    private fun offerToRockGem(ctx: Context, core: CoreBrain, a: JSONObject): String? {
        val action = Connect.actionLike(ctx, Mascot.ROCK_GEM, "find") ?: return null
        val what = a.optString("what").trim().takeIf { it.isNotBlank() } ?: return null
        val key = "rg:offered:${java.time.LocalDate.now()}"
        val n = core.store.getLong(key)
        if (n >= 3) return null
        core.store.putNum(key, n + 1)
        val t = ALL.first { it.name == "app_write" }
        val details = JSONObject().put("name", what.take(80)).put("date", java.time.LocalDate.now().toString())
        a.optString("where").trim().takeIf { it.isNotBlank() }?.let { details.put("where", it.take(80)) }
        a.optString("note").trim().takeIf { it.isNotBlank() }?.let { details.put("note", it.take(200)) }
        val id = queue(ctx, t, JSONObject().put("app", "Rock & Gem Guide").put("action", action).put("details", details))
        return "I've also asked to add it to your Rock & Gem Guide collection (request #$id); approve it on the home screen if you want it there."
    }

    fun remind(ctx: Context, minutes: Long, text: String) = Reminders.add(ctx, minutes, text)
}

/** Shows a reminder that was set before an update, when these were still background jobs. */
class ReminderWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        val text = inputData.getString("text") ?: "Reminder"
        Nudge.post(applicationContext, Seeds.CORE, text, kind = "reminder", urgent = true)
        Voice.sayIfBuds(applicationContext, text)
        return Result.success()
    }
}
