package com.ancilla.core

import android.widget.EditText
import android.widget.LinearLayout
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.ancilla.core.CoreDb.Goal
import com.ancilla.seed.Ai
import com.ancilla.seed.Btn
import com.ancilla.seed.Flow
import com.ancilla.seed.Look
import com.ancilla.seed.btn
import com.ancilla.seed.chip
import com.ancilla.seed.confirm
import com.ancilla.seed.dp
import com.ancilla.seed.feel
import com.ancilla.seed.flow
import com.ancilla.seed.input
import com.ancilla.seed.label
import com.ancilla.seed.navRow
import com.ancilla.seed.segmented
import com.ancilla.seed.sheet
import kotlinx.coroutines.launch
import com.ancilla.seed.R as S

/**
 * What you can do with a step or a goal, in pop-ups shared by Today and Goals.
 * [changed] runs after anything is saved, so the screen underneath can catch up.
 */
internal class GoalSheets(private val a: ComponentActivity, private val core: CoreBrain, private val changed: () -> Unit) {
    private val today get() = Goals.today()

    /** "Cut my first stone. Thursday, about 20 min": what a step is for, when and how big. Today's own list leaves the day out. */
    fun about(all: List<Goal>, g: Goal, day: Boolean = true): String {
        val whenAndSize = listOfNotNull(g.day?.takeIf { day }?.let { StepPlan.dayWord(maxOf(it, today), today) }, StepPlan.size(g.minutes).ifEmpty { null }).joinToString(", ").replaceFirstChar { it.uppercase() }
        return listOfNotNull(Goals.toward(all, g)?.title, whenAndSize.ifEmpty { null }).joinToString(". ")
    }

    fun step(g: Goal) {
        val stuck = g.moved >= StepPlan.STUCK
        val sub = if (stuck) "This one keeps moving on. It may be too big for one go, or it isn't the time for it." else about(core.db.ladder(1), g)
        a.sheet(g.title, sub) { d ->
            fun row(icon: Int, title: String, sub: String, go: () -> Unit) = navRow(icon, title, sub, arrow = false) { d.dismiss(); go() }
            row(S.drawable.i_minus, "Make it smaller", "Start with just the first ten minutes") { smaller(g) }
            if (g.day != today) row(S.drawable.i_today, "Do it today", "") { Goals.move(core, g, today); changed() }
            row(S.drawable.i_clock, "Another day", "") { day(g) }
            row(S.drawable.i_check, "It's done", "") { Goals.finish(core, g); changed() }
            row(S.drawable.i_growth, "Make it a habit", "For something you'll do again and again") { habit(g) }
            row(S.drawable.i_note, "Change the words", "") { rename(g) }
            row(S.drawable.i_close, "Let it go", "Plans change") { letGo(g) }
        }
    }

    private fun habit(g: Goal) = a.sheet("Make it a habit", "\"${g.title}\" moves to your habits, with a tick for each day.") { d ->
        label("Days a week", 14.5f, face = Look.semibold(context)).setPadding(0, context.dp(8), 0, 0)
        var days = "3"
        segmented((1..7).map { "$it" to "$it" }, days) { days = it }
        btn("Start", Btn.PRIMARY) {
            d.dismiss()
            a.lifecycleScope.launch { val said = Goals.makeHabit(core, g, days.toInt()); android.widget.Toast.makeText(a, said, android.widget.Toast.LENGTH_LONG).show(); changed() }
        }
    }

    /** A milestone, or a goal under another. */
    fun milestone(g: Goal) = a.sheet(g.title, listOfNotNull("A milestone", Goals.toward(core.db.ladder(1), g)?.let { "for \"${it.title}\"" }).joinToString(" ")) { d ->
        fun row(icon: Int, title: String, sub: String, go: () -> Unit) = navRow(icon, title, sub, arrow = false) { d.dismiss(); go() }
        row(S.drawable.i_goals, "Break it down", "Small steps for this week and today") { breakDown(g) }
        row(S.drawable.i_check, "I've reached it", "") { Goals.finish(core, g); changed() }
        row(S.drawable.i_note, "Change the words", "") { rename(g) }
        row(S.drawable.i_close, "Let it go", "Plans change") { letGo(g) }
    }

    fun letGo(g: Goal) {
        val under = StepPlan.Tree(core.db.goals()).below(g)
        val steps = if (under == 0) "" else if (under == 1) " and the step under it" else " and the $under steps under it"
        a.confirm("Let this go?", "\"${g.title}\"$steps ${if (under == 0) "leaves" else "leave"} your list. That's fine; plans change.", "Let it go") { Goals.letGo(core, g); changed() }
    }

    fun rename(g: Goal) = a.sheet("Change the words") { d ->
        val e = input(g.title, lines = 2).apply { setText(g.title); setSelection(text.length) }
        btn("Save", Btn.PRIMARY) { val t = e.text.toString().trim(); if (t.isNotEmpty()) { core.db.renameGoal(g.id, t); d.dismiss(); changed() } }
    }

    private fun day(g: Goal) = a.sheet("When suits?", g.title) { d ->
        for (c in StepPlan.choices(StepPlan.finished(core.db.ladder()), today)) navRow(S.drawable.i_clock, c.label, c.why, arrow = false) { d.dismiss(); Goals.move(core, g, c.day); changed() }
        navRow(S.drawable.i_pause, "No day yet", "It comes back when there's room", arrow = false) { d.dismiss(); Goals.move(core, g, null); changed() }
    }

    /** The first ten minutes of a step, in your words, a ready-made way in, or an idea from the model. */
    fun smaller(g: Goal) = a.sheet("The first ten minutes", "What would get \"${g.title}\" started?") { d ->
        val e = input("Clear a space for it", lines = 2)
        fun use(s: String) { feel(); e.setText(s); e.setSelection(e.text.length) }
        val low = StepPlan.soft(g.title)
        val ideas: Flow = flow(chip(context, "Just set up for it") { use("Set up for: $low") }, chip(context, "Ten minutes, then stop") { use("Ten minutes of: $low") })
        btn("Start with this today", Btn.PRIMARY) {
            val t = e.text.toString().trim()
            if (t.isNotEmpty()) { Goals.smaller(core, g, t); d.dismiss(); changed() }
        }
        if (Ai.canThink(context)) {
            val wait = label("Leaf is thinking of a first step too.", 13.5f, Look.p(context).muted).apply { setPadding(0, context.dp(10), 0, 0) }
            val job = a.lifecycleScope.launch {
                val idea = Goals.smallerIdea(a, core, g)
                wait.visibility = android.view.View.GONE
                if (idea != null) ideas.addView(chip(context, idea, S.drawable.i_leaf) { use(idea) }.apply { gravity = android.view.Gravity.CENTER_VERTICAL }, 0)
            }
            d.setOnDismissListener { job.cancel() }
        }
    }

    // ---- breaking a goal down

    /** With a thinking model Leaf suggests the steps first; without one, or if it has nothing, you fill them in. */
    fun breakDown(g: Goal) {
        val ready = Goals.draft(core, g)
        if (ready != null || !Ai.canThink(a)) { steps(g, ready); return }
        val job = Goals.suggest(a, core, g)
        changed() // shows that Leaf is working on it
        a.lifecycleScope.launch { job.join(); changed(); steps(g, Goals.draft(core, g)) }
    }

    fun steps(g: Goal, draft: StepPlan.Draft?) {
        val d0 = draft ?: StepPlan.Draft(emptyList(), emptyList(), null)
        val top = g.parent == null && g.level != "month"
        a.sheet("Break it down", if (draft != null) "Leaf suggests these for \"${g.title}\". Change anything, or clear what doesn't fit." else g.title) { d ->
            fun head(s: String) = label(s, 14.5f, face = Look.semibold(context)).setPadding(0, context.dp(12), 0, 0)
            fun LinearLayout.field(hint: String, was: String): EditText = input(hint).apply { setText(was) }
            val marks = if (!top) emptyList() else {
                head("A first milestone, about a month away")
                val first = field("Finish three practice stones", d0.milestones.getOrElse(0) { "" })
                listOf(first) + d0.milestones.drop(1).map { head("And after that"); field("", it) }
            }
            head("This week, in order")
            val week = (0 until maxOf(2, d0.steps.size)).map { i -> field(if (i == 0) "The first thing to do" else "And then", d0.steps.getOrNull(i)?.title ?: "") }
            head("Today, in ten minutes or less")
            val now = field("One small thing to begin", d0.first?.title ?: "")
            btn("Use these steps", Btn.PRIMARY) {
                fun said(e: EditText) = e.text.toString().trim().ifEmpty { null }
                // A size Leaf gave only holds while its words do.
                fun piece(e: EditText, was: StepPlan.Piece?, size: Int = 0) = said(e)?.let { if (it == was?.title) was else StepPlan.Piece(it, size) }
                val out = StepPlan.Draft(marks.mapNotNull { said(it) }, week.mapIndexedNotNull { i, e -> piece(e, d0.steps.getOrNull(i)) }, piece(now, d0.first, 10))
                if (!out.empty) { Goals.use(core, g, out); d.dismiss(); changed() }
            }
        }
    }
}
