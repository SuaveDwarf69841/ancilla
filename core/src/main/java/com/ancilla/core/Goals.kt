package com.ancilla.core

import android.content.Context
import com.ancilla.core.CoreDb.Goal
import com.ancilla.core.StepPlan.DayKind
import com.ancilla.seed.Ai
import com.ancilla.seed.Bus
import com.ancilla.seed.Msg
import com.ancilla.seed.Offer
import com.ancilla.seed.Seeds
import com.ancilla.seed.Text
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.concurrent.ConcurrentHashMap

/**
 * Your goals, one small step at a time. The rules are in [StepPlan]; this keeps the ladder in step with them
 * and gives the briefing, the evening recap, the Sunday review and Talk the same words about it.
 * It never sends a notification of its own.
 */
object Goals {
    private const val PLANNED = "goals:planned"

    fun today(): LocalDate = StepPlan.dayOf(LocalDateTime.now())

    // ---- the day

    /** What kind of day it is, from what Body and Knowledge just said about themselves. */
    fun kind(body: JSONObject?, knowledge: JSONObject?) = DayKind(
        rest = body?.optJSONObject("readiness")?.optInt("score", -1)?.takeIf { it >= 0 },
        trip = !knowledge?.optString("trip").isNullOrBlank(),
    )

    private suspend fun ask(core: CoreBrain): DayKind {
        suspend fun detail(part: String) = Bus.request(core.ctx, part, Msg.STATUS, timeoutMs = 6_000)?.optJSONObject("detail")
        return kind(detail(Seeds.BODY), detail(Seeds.KNOWLEDGE))
    }

    fun planned(core: CoreBrain) = core.store.get(PLANNED) == today().toString()

    /** Settles today's steps, once a day. Whoever asks first (Today, the briefing) does it for the rest. */
    @Synchronized fun plan(core: CoreBrain, kind: DayKind) {
        if (planned(core)) return
        val day = today()
        val moves = StepPlan.plan(core.db.ladder(), day, kind)
        core.db.together { for (m in moves) core.db.placeStep(m.id, m.day, m.moved) }
        core.store.put(PLANNED, day.toString())
    }

    /** Today's steps as they stand, or as they are about to be if nobody has settled the day yet. */
    fun day(core: CoreBrain, all: List<Goal> = core.db.ladder()): List<Goal> =
        StepPlan.on(if (planned(core)) all else StepPlan.after(all, StepPlan.plan(all, today())), today())

    /** The one to show where there is only room for one: today's first step, or the next in line. */
    fun current(core: CoreBrain): Goal? {
        val all = core.db.ladder()
        return day(core, all).firstOrNull() ?: StepPlan.waiting(all, emptyList()).firstOrNull()
    }

    /** Brings one more step into today, when you feel like it. */
    fun oneMore(core: CoreBrain): Goal? {
        val all = core.db.ladder()
        val g = StepPlan.waiting(all, StepPlan.on(all, today())).firstOrNull() ?: return null
        core.db.placeStep(g.id, today(), g.moved)
        return g
    }

    // ---- changing the ladder

    /** Adds a step under [goal]. If nothing is on for today yet, it's today's. */
    fun addStep(core: CoreBrain, goal: Goal, title: String): Long {
        val all = core.db.ladder()
        val fresh = StepPlan.on(all, today()).isEmpty() && finishedOn(all, today()).isEmpty()
        return core.db.addGoal(goal.id, "week", title, if (fresh) today() else null)
    }

    fun addToday(core: CoreBrain, title: String) = core.db.addGoal(null, "day", title, today())

    fun finish(core: CoreBrain, g: Goal) {
        core.db.setGoalStatus(g.id, "done"); clearDraft(core, g)
        if (StepPlan.isStep(g)) return
        val n = core.db.stepsDone(g.id)
        core.journal("Reached: ${g.title}")
        Bus.send(core.ctx, Seeds.MEMORY, Msg.STORE, JSONObject().put("kind", "goal").put("importance", 0.7)
            .put("text", "Reached ${if (g.parent == null) "a goal" else "a milestone"}: ${g.title}" + (if (n > 0) ", after ${steps(n)}." else ".")))
    }

    fun letGo(core: CoreBrain, g: Goal) { core.db.setGoalStatus(g.id, "dropped"); clearDraft(core, g) }

    /** Something to do again and again is a habit, not a step: Mind keeps it from here. Returns what Mind said. */
    suspend fun makeHabit(core: CoreBrain, g: Goal, perWeek: Int): String {
        val said = Bus.request(core.ctx, Seeds.MIND, Msg.ACT, JSONObject().put("tool", "add_habit").put("args", JSONObject().put("name", StepPlan.soft(g.title)).put("per_week", perWeek)))
            ?.optString("message").orEmpty().ifBlank { return "Mind didn't answer, so the step stays as it is." }
        if (said.startsWith("Tracking") || said.startsWith("You're already")) letGo(core, g)
        return said
    }

    fun putBack(core: CoreBrain, g: Goal) {
        core.db.setGoalStatus(g.id, "open")
        if (g.day != null && g.day.isBefore(today())) core.db.placeStep(g.id, null)
    }

    /** A chosen day is a plan, not a slip, so it starts the count again. */
    fun move(core: CoreBrain, g: Goal, day: LocalDate?) = core.db.placeStep(g.id, day)

    /** Puts a smaller step in front of [g], for today. [g] comes back when it's done. */
    fun smaller(core: CoreBrain, g: Goal, first: String) = core.db.together {
        core.db.addGoal(g.id, "day", first, today(), 10)
        core.db.placeStep(g.id, null)
    }

    /** Saves a goal's steps: they sit under the first milestone, so the next one waits its turn. */
    fun use(core: CoreBrain, g: Goal, d: StepPlan.Draft) = core.db.together {
        val marks = d.milestones.map { core.db.addGoal(g.id, "month", it) }
        val under = marks.firstOrNull() ?: g.id
        d.first?.let { core.db.addGoal(under, "day", it.title, today(), it.minutes) }
        for (s in d.steps) core.db.addGoal(under, "week", s.title, null, s.minutes)
        clearDraft(core, g)
    }

    // ---- breaking a goal down with the model

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val thinking = ConcurrentHashMap<Long, Job>()

    fun thinking(g: Goal) = thinking[g.id]?.isActive == true

    /** Works out steps for [g] and keeps them until you've looked, even if you leave the screen meanwhile. */
    fun suggest(ctx: Context, core: CoreBrain, g: Goal): Job = thinking[g.id]?.takeIf { it.isActive } ?: scope.launch {
        val app = ctx.applicationContext
        val done = core.db.doneLately(0, 40).filter { it.parent == g.id }.joinToString("; ") { it.title }
        val top = g.parent == null && g.level != "month"
        val reply = Chat.compose(app, buildString {
            append("Break this goal into steps small enough to finish. ")
            if (top) append("Give a first milestone they could reach in about a month, and the one after it. ")
            append("Give three steps for this week, in the order they need doing, and one first step for today that takes ten minutes or less. ")
            append("Each step is one thing to do, starts with a verb and names the thing. ")
            append("Don't assume tools, money or people they haven't mentioned. ")
            if (done.isNotEmpty()) append("Already done, so don't repeat: $done. ")
            append("Reply ONLY with these lines, with a rough time in minutes after each step:\n")
            if (top) append("MONTH: …\nMONTH: …\n")
            append("WEEK: … | 30\nWEEK: … | 30\nWEEK: … | 30\nTODAY: … | 10\nGoal: ${g.title}")
        }, Chat.gather(app, g.title), 1200)
        if (reply != null && !StepPlan.parse(reply, g.title).empty) core.store.put("goal:draft:${g.id}", reply)
    }.also { j -> thinking[g.id] = j; j.invokeOnCompletion { thinking.remove(g.id, j) } }

    fun draft(core: CoreBrain, g: Goal): StepPlan.Draft? =
        core.store.get("goal:draft:${g.id}")?.let { StepPlan.parse(it, g.title) }?.takeIf { !it.empty }

    fun clearDraft(core: CoreBrain, g: Goal) = core.store.delete("goal:draft:${g.id}")

    /** A first ten minutes of [g] in the model's words, or null without a model or a usable answer. */
    suspend fun smallerIdea(ctx: Context, core: CoreBrain, g: Goal): String? {
        if (!Ai.canThink(ctx)) return null
        val goal = g.parent?.let { core.db.goal(it) }?.title
        val reply = Chat.compose(ctx, "They keep putting off this step: \"${g.title}\"" + (goal?.let { ", toward \"$it\"" } ?: "") +
            ". Name one physical first action for it that takes ten minutes or less. Reply with that action only, in at most twelve words.", "(none needed)", 200)
        return reply?.lineSequence()?.firstOrNull { it.isNotBlank() }?.let { StepPlan.piece(it.trim().trimStart('-', '*', ' ')) }?.title
            ?.takeIf { it.length <= 90 && !it.equals(g.title, ignoreCase = true) }
    }

    // ---- words for the rest of Leaf

    private fun steps(n: Int) = "$n step${if (n == 1) "" else "s"}"

    fun finishedOn(all: List<Goal>, day: LocalDate): List<Goal> = all.filter { it.status == "done" && StepPlan.isStep(it) &&
        StepPlan.dayOf(LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(it.doneAt), java.time.ZoneId.systemDefault())) == day }

    /** What a step is for: its goal, or the milestone or bigger step just above it. */
    fun toward(all: List<Goal>, g: Goal): Goal? = all.firstOrNull { it.id == g.parent && it.status == "open" }

    /** Leaf's lines about your goals for a briefing or review. [date] can be tomorrow, when the morning is drafted ahead. */
    suspend fun brief(core: CoreBrain, kind: String, date: LocalDate = today()): List<String> {
        val day = ask(core)
        if (date == today()) plan(core, day)
        return lines(core.db.ladder(), kind, date, today(), day)
    }

    /** The title of the step that leads the day, for the morning's top priority. */
    fun lead(core: CoreBrain, date: LocalDate = today()): String? {
        val all = core.db.ladder()
        val then = if (date == today()) all else StepPlan.after(all, StepPlan.plan(all, date))
        return StepPlan.on(then, date).firstOrNull()?.title
    }

    fun lines(all: List<Goal>, kind: String, date: LocalDate, today: LocalDate, day: DayKind): List<String> {
        val out = ArrayList<String>()
        val history = StepPlan.finished(all)
        val then = if (date == today) all else StepPlan.after(all, StepPlan.plan(all, date, day))
        val on = StepPlan.on(then, date)
        val tree = StepPlan.Tree(all.filter { it.status == "open" })
        fun said(g: Goal) = "\"${Text.clip(g.title, 90)}\""
        fun full(g: Goal) = said(g) + (if (g.minutes > 0) ", about ${g.minutes} minutes" else "") + (toward(all, g)?.let { ", toward ${said(it)}" } ?: "")
        when (kind) {
            "morning" -> {
                on.firstOrNull()?.let { out.add("Today's step is ${full(it)}." + if (day.low) " Ten minutes of it is plenty on a day like this." else "") }
                if (on.size > 1) out.add("Also today: ${on.drop(1).joinToString("; ") { said(it) }}.")
                if (on.isNotEmpty()) StepPlan.usualTime(history, today)?.let { out.add("You usually finish steps around ${StepPlan.clock(it)}.") }
                val stuck = StepPlan.stuck(then).firstOrNull()
                if (stuck != null) out.add("${said(stuck)} keeps moving on. A smaller first step might suit it better.")
                else if (on.isEmpty()) tree.roots.firstOrNull { !StepPlan.isStep(it) && tree.next(it) == null }?.let { out.add("${said(it)} has no next step yet. What could be done in ten minutes?") }
            }
            "evening" -> {
                val done = finishedOn(all, today)
                if (done.isNotEmpty()) out.add("Finished today: ${done.joinToString("; ") { said(it) }}.")
                if (on.isNotEmpty()) out.add("Still open: ${on.joinToString("; ") { said(it) }}. Whatever doesn't happen tonight moves on by itself.")
                else {
                    val next = StepPlan.after(all, StepPlan.plan(all, today.plusDays(1)))
                    StepPlan.on(next, today.plusDays(1)).firstOrNull()?.let { out.add("Next step, tomorrow: ${said(it)}.") }
                }
            }
            "review" -> {
                val week = System.currentTimeMillis() - 7 * 86_400_000L
                val byId = all.associateBy { it.id }
                for (r in tree.roots.filter { !StepPlan.isStep(it) }.take(4)) {
                    val n = all.count { it.status == "done" && StepPlan.isStep(it) && it.doneAt > week && generateSequence(it) { g -> byId[g.parent] }.any { g -> g.id == r.id } }
                    out.add("${said(r)}: ${if (n == 0) "a quiet week" else "${steps(n)} done"}, " + (tree.next(r)?.let { "next is ${said(it)}" } ?: "no next step yet") + ".")
                }
                StepPlan.stuck(all).firstOrNull()?.let { out.add("${said(it)} has moved on ${it.moved} times: make it smaller, give it a day, or let it go.") }
                val best = StepPlan.bestDays(history, today)
                if (best.isNotEmpty()) out.add("Steps get done most on ${best.joinToString(" and ") { StepPlan.name(it) + "s" }}" + (StepPlan.usualTime(history, today)?.let { ", around ${StepPlan.clock(it)}" } ?: "") + ".")
            }
        }
        return out
    }

    /** The ladder in a line or two for Talk: each goal with its next step and when it's on. */
    fun forTalk(core: CoreBrain): String {
        val all = core.db.ladder(1)
        val day = today()
        val tree = StepPlan.Tree(all.filter { it.status == "open" })
        if (tree.roots.isEmpty()) return ""
        fun at(g: Goal) = g.day?.let { " (${StepPlan.dayPhrase(maxOf(it, day), day)})" } ?: ""
        val (own, goals) = tree.roots.partition { StepPlan.isStep(it) }
        val parts = goals.take(5).map { g -> "\"${g.title}\", next step: " + (tree.next(g)?.let { "\"${it.title}\"${at(it)}" } ?: "none yet") }.toMutableList()
        if (own.isNotEmpty()) parts.add("other steps: " + own.sortedBy { it.day ?: LocalDate.MAX }.take(5).joinToString(", ") { "\"${it.title}\"${at(it)}" })
        return "Goals: ${parts.joinToString("; ")}.\n"
    }

    /** One small thing toward a goal, for when scrolling has run long. */
    fun offer(core: CoreBrain): Offer? {
        val g = day(core).firstOrNull { it.minutes <= 20 } ?: return null
        return Offer("goal", if (g.minutes in 1..20) "\"${Text.clip(g.title, 60)}\", about ${g.minutes} minutes" else "ten minutes on \"${Text.clip(g.title, 60)}\"", "com.ancilla.core.GuideActivity")
    }

    // ---- by name, from Talk

    private fun find(core: CoreBrain, said: String, then: (Goal) -> String): String {
        val open = core.db.goals()
        val hits = StepPlan.match(open, said)
        val names = { l: List<Goal> -> l.take(4).joinToString("; ") { "\"${it.title}\"" } }
        return when {
            hits.size == 1 -> then(hits[0])
            hits.isNotEmpty() -> "Which one: ${names(hits)}?"
            else -> open.filter { StepPlan.isStep(it) }.let { s -> if (s.isEmpty()) "There are no open steps." else "I can't find that step. Open now: ${names(s)}." }
        }
    }

    fun finishByName(core: CoreBrain, said: String) = find(core, said) { g ->
        finish(core, g)
        val all = core.db.ladder(1)
        val next = toward(all, g)?.let { p -> StepPlan.Tree(all.filter { it.status == "open" }).next(p) }
        "Done: ${g.title}." + (next?.let { " Next, whenever you're ready: ${it.title}." } ?: "")
    }

    fun moveByName(core: CoreBrain, said: String, to: String): String {
        val (day, ok) = StepPlan.dayFrom(to, today())
        if (!ok) return "Which day? Say something like tomorrow, Thursday or later."
        return find(core, said) { g ->
            move(core, g, day)
            if (day == null) "\"${g.title}\" can wait. It comes back when there's room." else "\"${g.title}\" is on for ${StepPlan.dayPhrase(day, today())}."
        }
    }
}
