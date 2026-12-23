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
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.ChronoUnit

/**
 * What Leaf can do, not just say. Every tool has a level:
 *  - AUTO: Leaf just does it (timers, its own reminders, logging into Leaf itself)
 *  - ASK:  Leaf asks you first (anything written into your other apps, alarms, new goals)
 *  - NEVER: payments, messages to other people, deleting anything. Locked; no one can change it.
 */
object Tools {
    /** [example] and [what] are written for the model that chooses a tool (see [Picker]); [shown] is the same thing said to the person, in Settings. */
    data class Tool(val name: String, val part: String, val level: Level, val example: String, val what: String, val shown: String = what)

    val ALL = listOf(
        Tool("remember", Seeds.MEMORY, Level.AUTO, """{"text": "ring size is R"}""", "keep a fact they ask you to remember or note", "save something to memory"),
        Tool("set_timer", Seeds.CORE, Level.AUTO, """{"minutes": 10, "label": "tea"}""", "start a countdown", "start a countdown timer in the Clock app"),
        Tool("set_reminder", Seeds.CORE, Level.AUTO, """{"minutes": 20, "text": "check the oven"} or {"at": "17:00", "day": "today", "text": "call the bank"}""", "remind them later", "remind you of something later"),
        Tool("set_alarm", Seeds.CORE, Level.ASK, """{"at": "06:30", "label": "wake up"}""", "alarm clock, 24-hour time", "set an alarm in the Clock app"),
        Tool("log_water", Seeds.BODY, Level.AUTO, """{"glasses": 2}""", "water they drank", "log glasses of water"),
        Tool("log_workout", Seeds.BODY, Level.AUTO, """{"kind": "rowing", "minutes": 40, "note": ""}""", "exercise they did, with its minutes", "log a workout"),
        Tool("log_sets", Seeds.BODY, Level.AUTO, """{"move": "push", "reps": "10,9,8"}""", "sets they did; move is push, pull, legs or core", "log your bodyweight sets"),
        Tool("set_level", Seeds.BODY, Level.AUTO, """{"move": "pull", "exercise": "pull-ups"}""", "change which exercise they train", "set your level in bodyweight training"),
        Tool("log_mood", Seeds.MIND, Level.AUTO, """{"score": 4, "word": "calm"}""", "a mood they rate from 1 to 5", "log today's mood"),
        Tool("start_focus", Seeds.MIND, Level.AUTO, """{"minutes": 25, "topic": "invoices"}""", "start a focus block"),
        Tool("add_habit", Seeds.MIND, Level.AUTO, """{"name": "stretch", "per_week": 3}""", "start tracking a habit they want to build", "start tracking a habit"),
        Tool("habit_done", Seeds.MIND, Level.AUTO, """{"name": "stretch"}""", "they did one of their habits today", "check in a habit"),
        Tool("drop_habit", Seeds.MIND, Level.AUTO, """{"name": "stretch"}""", "stop tracking a habit"),
        Tool("add_todo", Seeds.CORE, Level.AUTO, """{"text": "polish the ring"}""", "a step for today", "add a step for today to your goals"),
        Tool("step_done", Seeds.CORE, Level.AUTO, """{"step": "ring the dentist"}""", "they finished one of their steps", "tick off a step you finished"),
        Tool("move_step", Seeds.CORE, Level.AUTO, """{"step": "ring the dentist", "to": "friday"}""", "put one of their steps on another day, or later", "move a step to another day"),
        Tool("list_add", Seeds.CORE, Level.AUTO, """{"list": "shopping", "items": "milk, eggs"}""", "put things on one of their lists", "add items to one of your lists"),
        Tool("list_tick", Seeds.CORE, Level.AUTO, """{"list": "shopping", "item": "milk"}""", "they got or finished something on one of their lists", "tick an item off one of your lists"),
        Tool("list_show", Seeds.CORE, Level.AUTO, """{"list": "shopping"}""", "read out one of their lists", "read out one of your lists"),
        Tool("add_goal", Seeds.CORE, Level.ASK, """{"title": "run a marathon", "level": "year"}""", "a new goal; level is life, year, month or week", "add a new goal"),
        Tool("add_card", Seeds.KNOWLEDGE, Level.AUTO, """{"front": "question", "back": "answer"}""", "a new study card they dictate", "add a card for you to learn"),
        Tool("quiz_me", Seeds.KNOWLEDGE, Level.AUTO, """{"topic": "rocks"}""", "ask them a study question; topic may be empty", "quiz you on a card that's due"),
        Tool("grade_card", Seeds.KNOWLEDGE, Level.AUTO, """{"result": "right"}""", "mark their answer to the waiting question: right, close or wrong", "mark your quiz answers"),
        Tool("start_path", Seeds.KNOWLEDGE, Level.AUTO, """{"topic": "faceting"}""", "plan learning something step by step", "plan a step-by-step learning path"),
        Tool("guide_start", Seeds.KNOWLEDGE, Level.AUTO, """{"topic": "cutting a cabochon"}""", "walk or talk them through doing a task now, one step at a time", "walk you through a task step by step"),
        Tool("guide_step", Seeds.KNOWLEDGE, Level.AUTO, """{"action": "next"}""", "move through the guide they're following: next, back or repeat", "move through a step-by-step guide"),
        Tool("plan_trip", Seeds.KNOWLEDGE, Level.AUTO, """{"place": "Kalgoorlie", "date": "saturday"}""", "plan a rock or gem trip", "plan a rock and gem field trip; Leaf sends the kit list the day before"),
        Tool("log_bench", Seeds.KNOWLEDGE, Level.AUTO, """{"project": "toy boat", "minutes": 60, "done": "sanded the hull", "next": "varnish"}""", "workshop time on a project", "log workshop time on a hobby project: what you did and the next step"),
        Tool("log_find", Seeds.KNOWLEDGE, Level.AUTO, """{"what": "garnet", "where": "the creek", "note": ""}""", "a rock or gem they found", "log a rock, mineral or gem you found"),
        Tool("app_write", Seeds.CORE, Level.ASK, """{"app": "Daily Log", "action": "add_note", "details": {"text": "slept badly"}}""", "write into their app, only when they name the app", "write something into one of your apps, like Daily Log or Nightwise"),
    )

    private val LOCKED_NEVER = setOf("pay", "send_message", "delete", "call")

    /** Writing into another app always asks first (or never happens). No setting can make it automatic. */
    val ALWAYS_ASKS = setOf("app_write")

    /** The tools Leaf may use now. Writing into an app is only offered with [apps], what the connected ones can take; blank leaves it out. */
    fun offered(tools: List<Tool>, apps: String): List<Tool> = tools.mapNotNull { t ->
        if (t.name != "app_write") t else if (apps.isBlank()) null else t.copy(what = "${t.what}. Only these: $apps")
    }

    fun level(ctx: Context, t: Tool): Level =
        Policy.level(ctx, t.name, t.level).let { if (it == Level.AUTO && t.name in ALWAYS_ASKS) Level.ASK else it }

    private val TAG = Regex("<tool>\\s*(\\{.*?\\})\\s*</tool>", RegexOption.DOT_MATCHES_ALL)
    private val BROKEN = Regex("<tool>.*?(</tool>|$)", RegexOption.DOT_MATCHES_ALL)

    /**
     * Finds a tool call written into a reply. [Picker] chooses tools now, but a model you trained yourself
     * learned to write them this way, so they still work: (call, reply with the call removed).
     * A call that makes no sense is left out too.
     */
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
        missing(name, args)?.let { return it }
        val level = level(ctx, t)
        // Don't ask for a yes to something the app can't do.
        if (name == "app_write" && level != Level.NEVER) { val (ready, why) = Connect.prepare(ctx, args); args = ready ?: return why }
        return when (level) {
            Level.NEVER -> "Refused: you've set \"$name\" to never."
            Level.ASK -> {
                val id = queue(ctx, t, args)
                val what = if (name == "app_write") Connect.sentence(ctx, args).first else sentence(name, args, "")
                "That needs your yes first. $what It's waiting on the Today screen (request #$id)."
            }
            Level.AUTO -> run(ctx, t, args)
        }
    }

    fun summary(t: Tool, args: JSONObject): String = "${t.name.replace('_', ' ')} " +
        args.keys().asSequence().filter { it != "said" }.joinToString(", ") { "$it: ${args.opt(it)}" }

    /** A request waiting for a yes, as a question. */
    fun sentence(tool: String, a: JSONObject, summary: String): String = when (tool) {
        "set_alarm" -> "Set an alarm for ${alarmTime(a)?.let { Moment.clock(it) } ?: "a time you haven't said"}" + a.optString("label").let { if (it.isBlank()) "?" else ", \"$it\"?" }
        "add_goal" -> "Add a goal for this ${a.optString("level", "year")}: \"${a.optString("title")}\"?".replace("for this life", "for life")
        else -> summary.ifBlank { summary(ALL.first { it.name == tool }, a) }.replaceFirstChar { it.uppercase() } + "?"
    }

    /** The time an alarm is for. Requests saved by an earlier Leaf hold an hour and a minute instead. */
    private fun alarmTime(a: JSONObject): LocalTime? = Moment.time(a.optString("at"))
        ?: if (a.has("hour")) LocalTime.of(a.optInt("hour").coerceIn(0, 23), a.optInt("minute").coerceIn(0, 59)) else null

    private fun queue(ctx: Context, t: Tool, args: JSONObject): Long =
        LeafDb.get(ctx).writableDatabase.insert("actions", null, ContentValues().apply {
            put("ts", System.currentTimeMillis()); put("part", t.part); put("tool", t.name)
            put("args", args.toString()); put("summary", summary(t, args)); put("status", "waiting")
        })

    /** What Leaf asks when an action can't be done without something they didn't say. Better one question than a made-up amount. */
    private fun missing(name: String, a: JSONObject): String? = when (name) {
        "remember" -> if (a.optString("text").isBlank()) "What should I remember?" else null
        "set_timer" -> if (!a.has("seconds") && !a.has("minutes")) "How long should the timer run?" else null
        "set_alarm" -> if (alarmTime(a) == null) "What time should the alarm go off?" else alarmTooFar(a)
        "set_reminder" -> when {
            a.optString("text").isBlank() -> "What should I remind you about?"
            !a.has("minutes") && reminderAt(a) == null -> "When should I remind you?"
            else -> null
        }
        "log_water" -> if (!a.has("glasses")) "How many glasses was it?" else null
        "add_todo" -> if (a.optString("text").isBlank()) "What should I add?" else null
        "add_goal" -> if (a.optString("title").isBlank()) "What's the goal?" else null
        "list_tick" -> if (a.optString("item").isBlank()) "What should I tick off?" else null
        else -> null
    }

    private fun reminderAt(a: JSONObject): LocalDateTime? = Moment.due(a.optString("at"), a.optString("day"), a.optString("said"), LocalDateTime.now())

    /** The Clock app's one-off alarms only reach the next 24 hours. */
    private fun alarmTooFar(a: JSONObject): String? {
        val now = LocalDateTime.now()
        val day = Moment.date(a.optString("said"), now.toLocalDate()) ?: return null
        val next = now.toLocalDate().atTime(alarmTime(a)).let { if (it.isAfter(now)) it else it.plusDays(1) }
        return if (day == next.toLocalDate() || day.isBefore(next.toLocalDate())) null
        else "The Clock app only lets me set an alarm for the next 24 hours. I can remind you ${Moment.at(day.atTime(alarmTime(a)), now.toLocalDate())} instead: just say \"remind me\"."
    }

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
            "set_timer" -> {
                val secs = (if (a.has("seconds")) a.optInt("seconds") else a.optInt("minutes") * 60).coerceIn(1, 24 * 3600)
                val i = Intent(AlarmClock.ACTION_SET_TIMER)
                    .putExtra(AlarmClock.EXTRA_LENGTH, secs)
                    .putExtra(AlarmClock.EXTRA_MESSAGE, a.optString("label").ifBlank { "Leaf timer" })
                    .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                val what = a.optString("label").let { if (it.isBlank()) "" else ", for ${it.removePrefix("for ")}" }
                try { ctx.startActivity(i); "Timer set for ${Moment.long(secs)}$what." } catch (e: Exception) { "I couldn't reach the Clock app, so no timer is running." }
            }
            "set_alarm" -> {
                val at = alarmTime(a) ?: return "What time should the alarm go off?"
                val i = Intent(AlarmClock.ACTION_SET_ALARM)
                    .putExtra(AlarmClock.EXTRA_HOUR, at.hour)
                    .putExtra(AlarmClock.EXTRA_MINUTES, at.minute)
                    .putExtra(AlarmClock.EXTRA_MESSAGE, a.optString("label").ifBlank { "Leaf alarm" })
                    .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                try { ctx.startActivity(i); "Alarm set for ${Moment.clock(at)}." } catch (e: Exception) { "I couldn't reach the Clock app, so no alarm is set." }
            }
            "set_reminder" -> {
                val now = LocalDateTime.now()
                val at = if (a.has("minutes")) now.plusMinutes(a.optLong("minutes").coerceIn(1, 366L * 24 * 60)) else reminderAt(a) ?: return "When should I remind you?"
                remind(ctx, ChronoUnit.MINUTES.between(now, at.plusSeconds(59)).coerceAtLeast(1), a.optString("text"))
                "I'll remind you ${Moment.at(at, now.toLocalDate())}: ${a.optString("text").trimEnd('.')}."
            }
            "list_add" -> Lists.addItems(core.store, a.optString("list"), a.optString("items"))
            "list_tick" -> Lists.tickItem(core.store, a.optString("list"), a.optString("item"))
            "list_show" -> Lists.show(core.store, a.optString("list"))
            "add_todo" -> {
                val text = a.optString("text").trim()
                if (text.isEmpty()) return "What's the step?"
                Goals.addToday(core, text)
                "Added to today's steps: ${text.trimEnd('.')}."
            }
            "step_done" -> Goals.finishByName(core, a.optString("step"))
            "move_step" -> Goals.moveByName(core, a.optString("step"), a.optString("to"))
            "add_goal" -> {
                val level = a.optString("level", "month").takeIf { it in setOf("life", "year", "month", "week") } ?: "month"
                core.db.addGoal(null, level, a.optString("title"))
                "Goal added: ${a.optString("title").trimEnd('.')}. Goals can break it into small steps."
            }
            "app_write" -> {
                val r = Bus.request(core.ctx, Seeds.CORE, Msg.ACT, JSONObject().put("tool", "app_write").put("args", a), 10_000)
                r?.optString("message")?.takeIf { it.isNotBlank() } ?: "Couldn't reach that app."
            }
            else -> {
                // "Saturday" is worked out here, not by the model.
                if (t.name == "plan_trip") (Moment.date(a.optString("said"), LocalDate.now()) ?: Moment.date(a.optString("date"), LocalDate.now()))?.let { a.put("date", it.toString()) }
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
        val today = LocalDate.now().toString()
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
        val key = "rg:offered:${LocalDate.now()}"
        val n = core.store.getLong(key)
        if (n >= 3) return null
        core.store.putNum(key, n + 1)
        val t = ALL.first { it.name == "app_write" }
        val details = JSONObject().put("name", what.take(80)).put("date", LocalDate.now().toString())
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
