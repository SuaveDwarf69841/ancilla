package com.ancilla.core

import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import androidx.activity.ComponentActivity
import com.ancilla.seed.Btn
import com.ancilla.seed.Look
import com.ancilla.seed.SeedRuntime
import com.ancilla.seed.Seeds
import com.ancilla.seed.Text
import com.ancilla.seed.Track
import com.ancilla.seed.addField
import com.ancilla.seed.box
import com.ancilla.seed.btn
import com.ancilla.seed.btnRow
import com.ancilla.seed.card
import com.ancilla.seed.confirm
import com.ancilla.seed.dp
import com.ancilla.seed.hideKeyboard
import com.ancilla.seed.input
import com.ancilla.seed.label
import com.ancilla.seed.lp
import com.ancilla.seed.navRow
import com.ancilla.seed.page
import com.ancilla.seed.section
import com.ancilla.seed.segmented
import com.ancilla.seed.sheet
import com.ancilla.seed.tickRow
import com.ancilla.seed.R as S

/** Goal ladder, the people you want to keep in touch with, and the decision helper. */
class GuideActivity : ComponentActivity() {
    private val core get() = SeedRuntime.brain(this, Seeds.CORE) as CoreBrain
    private lateinit var goals: LinearLayout
    private lateinit var people: LinearLayout
    private lateinit var decide: LinearLayout
    private lateinit var ladder: LinearLayout
    private lateinit var lately: LinearLayout
    private lateinit var peopleBox: LinearLayout
    private lateinit var decided: LinearLayout
    private val decisions by lazy { DecideSheets(this, core) { refresh() } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val col = page("Goals and people")
        val first = savedInstanceState?.getString("tab") ?: intent.getStringExtra(SettingsActivity.SECTION) ?: "goals"
        col.segmented(listOf("goals" to "Goals", "people" to "People", "decide" to "Decide"), first) { show(it) }
        goals = col.box(); people = col.box(); decide = col.box()
        buildGoals(); buildPeople(); buildDecide()
        show(first)
        refresh()
        val id = intent.getLongExtra(SearchActivity.ID, 0)
        if (savedInstanceState == null && id > 0) when (first) {
            "goals" -> core.db.goal(id)?.takeIf { it.status == "open" }?.let(::reveal)
            "people" -> core.db.people().firstOrNull { it.id == id }?.let(::person)
            "decide" -> core.db.decision(id)?.let(decisions::open)
        }
    }

    /** Brings a goal picked in Find into view, and opens what you can do with a step or a milestone. */
    private fun reveal(g: CoreDb.Goal) {
        val top = generateSequence(g) { x -> x.parent?.let { core.db.goal(it) } }.take(20).last()
        ladder.post { ladder.findViewWithTag<View>(top.id)?.let { it.requestRectangleOnScreen(android.graphics.Rect(0, 0, it.width, minOf(it.height, dp(420))), true) } }
        if (StepPlan.isStep(g)) sheets.step(g) else if (g.parent != null) sheets.milestone(g)
    }

    private var tab = "goals"
    private fun show(t: String) {
        tab = t; hideKeyboard()
        goals.visibility = if (t == "goals") View.VISIBLE else View.GONE
        people.visibility = if (t == "people") View.VISIBLE else View.GONE
        decide.visibility = if (t == "decide") View.VISIBLE else View.GONE
    }

    override fun onSaveInstanceState(outState: Bundle) { super.onSaveInstanceState(outState); outState.putString("tab", tab) }

    // ---- goals

    private val sheets by lazy { GoalSheets(this, core) { refresh() } }

    private fun buildGoals() {
        val pal = Look.p(this)
        ladder = goals.box()
        goals.card(top = 14) {
            label("Add a goal", 17f, face = Look.semibold(context))
            label("Something for this year. Break it down and Leaf fits one small step at a time into your days.", 14f, pal.muted).setPadding(0, dp(4), 0, dp(2))
            val e = input("Cut and set my first faceted stone")
            btnRow(
                Triple("Just add it", Btn.TONAL) { addGoal(e, false) },
                Triple("Break it down", Btn.PRIMARY) { addGoal(e, true) },
            )
        }
        lately = goals.box()
    }

    private fun addGoal(input: android.widget.EditText, breakDown: Boolean) {
        val t = input.text.toString().trim()
        if (t.isEmpty()) return
        input.setText(""); hideKeyboard()
        val g = core.db.goal(core.db.addGoal(null, "year", t)) ?: return
        refresh()
        if (breakDown) sheets.breakDown(g)
    }

    private fun refresh() {
        val pal = Look.p(this)
        ladder.removeAllViews()
        val all = core.db.ladder()
        val open = all.filter { it.status == "open" }
        val tree = StepPlan.Tree(open)
        val today = Goals.today()
        val next = tree.roots.mapNotNull { tree.next(it)?.id }.toSet()
        val (loose, goalsNow) = tree.roots.partition { StepPlan.isStep(it) }

        /** When a step is on, or that it's next, and its size. */
        fun sub(g: CoreDb.Goal) = listOfNotNull(
            g.day?.let { StepPlan.dayWord(maxOf(it, today), today) } ?: if (g.moved >= StepPlan.STUCK) "Keeps moving on. Make it smaller?" else if (g.id in next) "Next" else null,
            StepPlan.size(g.minutes).ifEmpty { null },
        ).joinToString(", ").replaceFirstChar { it.uppercase() }

        fun LinearLayout.steps(g: CoreDb.Goal, depth: Int) {
            val step = StepPlan.isStep(g)
            tickRow(g.title, if (step) sub(g) else "Milestone", depth.coerceAtMost(3), onTap = { if (step) sheets.step(g) else sheets.milestone(g) }) { Goals.finish(core, g); refresh() }
            for (c in tree.children(g)) steps(c, depth + 1)
        }
        for (g in goalsNow) ladder.card(top = 12) {
            tag = g.id
            label(when (g.level) { "life" -> "For life"; "month" -> "This month"; else -> "This year" }, 13f, pal.primary, Look.semibold(context))
            label(g.title, 20f, face = Look.medium(context)).apply { letterSpacing = -0.01f; setPadding(0, dp(2), 0, 0) }
            val n = core.db.stepsDone(g.id)
            if (n > 0) label("$n step${if (n == 1) "" else "s"} done so far", 14f, pal.muted).setPadding(0, dp(2), 0, 0)
            val kids = tree.children(g)
            for (c in kids) steps(c, 0) // straight into the card: a box here would clip the ticks' tap area
            // Steps go under the milestone they're for: the first one still open.
            val marks = kids.filter { !StepPlan.isStep(it) }
            val asked = (listOf(g) + marks).firstOrNull { Goals.draft(core, it) != null }
            when {
                (listOf(g) + marks).any { Goals.thinking(it) } -> label("Leaf is working out some steps. You can carry on; they'll be here when you're back.", 14.5f, pal.muted).setPadding(0, dp(10), 0, dp(4))
                asked != null -> {
                    label("Leaf has some steps to suggest.", 14.5f, pal.muted).setPadding(0, dp(10), 0, 0)
                    btnRow(Triple("No thanks", Btn.TONAL) { Goals.clearDraft(core, asked); refresh() }, Triple("Look at them", Btn.PRIMARY) { sheets.steps(asked, Goals.draft(core, asked)) })
                }
                tree.next(g) == null -> {
                    label(if (kids.isEmpty()) "No steps yet. What could you do in ten minutes?" else "No next step yet. What could you do in ten minutes?", 14.5f, pal.muted).setPadding(0, dp(10), 0, 0)
                    btn("Break it down", Btn.PRIMARY) { sheets.breakDown(marks.firstOrNull() ?: g) }
                }
            }
            addField("Add a step") { Goals.addStep(core, g, it); hideKeyboard(); refresh() }
            btnRow(
                Triple("Let it go", Btn.TONAL) { sheets.letGo(g) },
                Triple("I did it", Btn.TONAL) { Goals.finish(core, g); refresh() },
            )
        }
        if (loose.isNotEmpty()) ladder.card(top = 12) {
            label("On their own", 17f, face = Look.semibold(context))
            for (g in loose.sortedBy { it.day ?: java.time.LocalDate.MAX }) steps(g, 0)
        }
        if (open.isEmpty()) ladder.card(top = 14) { label("No goals yet. Start with one thing you'd be glad to have done by this time next year.", 15f, pal.muted) }

        lately.removeAllViews()
        val done = core.db.doneLately(System.currentTimeMillis() - 14 * 86_400_000L, 5)
        if (done.isNotEmpty()) {
            lately.section("Done lately")
            lately.card(pad = 8, top = 0) {
                for (g in done) navRow(S.drawable.i_check, g.title, Text.ago(g.doneAt).replaceFirstChar { it.uppercase() }, arrow = false) {
                    confirm("Put it back?", "\"${g.title}\" goes back on your list.", "Put it back") { Goals.putBack(core, g); refresh() }
                }
            }
        }

        peopleBox.removeAllViews()
        val now = System.currentTimeMillis()
        val list = core.db.people().sortedByDescending { (now - it.last).toDouble() / it.everyDays }
        if (list.isEmpty()) peopleBox.card(top = 14) { label("No one here yet. Add someone you'd like to stay close to.", 15f, pal.muted) }
        for (p in list) {
            val days = Touch.days(p.last, now)
            val due = days >= p.everyDays
            val hue = if (due) Look.part(this, Seeds.MIND) else pal.primary
            peopleBox.card(pad = 12, top = 12) {
                navRow(null, p.name, "${Touch.since(p.last, now)}, ${Touch.every(p.everyDays)}") { person(p) }
                box().apply {
                    setPadding(dp(10), 0, dp(10), dp(4))
                    if (p.note.isNotBlank()) label(p.note.replaceFirstChar { it.uppercase() }, 15f).setPadding(0, 0, 0, dp(4))
                    addView(Track(context, hue, days.toFloat() / p.everyDays), lp(-1, dp(18)))
                    label(Touch.next(p.last, p.everyDays, now), 14f, if (due) hue else pal.muted)
                    btn("We talked", if (due) Btn.PRIMARY else Btn.TONAL) { talked(p) }
                }
            }
        }
        decisions.list(decided)
    }

    // ---- people

    private fun person(p: CoreDb.Person) {
        sheet(p.name, "Leaf nudges you when it's been longer than you'd like.") { d ->
            var every = p.everyDays.toString()
            segmented(RHYTHMS, every) { every = it }
            val note = input("Something to ask or remember").apply { setText(p.note) }
            btn("Save", Btn.PRIMARY) { core.db.changePerson(p.id, every.toInt(), note.text.toString().trim()); d.dismiss(); refresh() }
            btn("Remove ${p.name}", Btn.DANGER, S.drawable.i_trash) {
                d.dismiss()
                confirm("Remove ${p.name}?", "Leaf stops reminding you about them.", "Remove", danger = true) { core.db.removePerson(p.id); refresh() }
            }
        }
    }

    /** Counts straight away; the pop-up is only for what to pick up next time, or to take it back. */
    private fun talked(p: CoreDb.Person) {
        core.db.touchedPerson(p.id); refresh()
        sheet("In touch with ${p.name}", "Anything to ask next time?") { d ->
            val note = input("Something to ask or remember").apply { setText(p.note) }
            btnRow(
                Triple("Undo", Btn.TONAL) { core.db.lastTouched(p.id, p.last); d.dismiss(); refresh() },
                Triple("Keep", Btn.PRIMARY) { core.db.changePerson(p.id, p.everyDays, note.text.toString().trim()); d.dismiss(); refresh() },
            )
        }
    }

    private fun buildPeople() {
        val pal = Look.p(this)
        people.label("Leaf only reminds you. It never reads or sends messages.", 14.5f, pal.muted).setPadding(dp(4), dp(14), dp(4), 0)
        peopleBox = people.box()
        people.btn("Add someone", Btn.PRIMARY, S.drawable.i_plus) {
            sheet("Add someone", "Leaf nudges you when it's been longer than you'd like.") { d ->
                val name = input("Name")
                var every = "14"
                segmented(RHYTHMS, every) { every = it }
                val note = input("A note, like \"ask about the new job\"")
                btn("Add", Btn.PRIMARY) {
                    val n = name.text.toString().trim()
                    if (n.isNotEmpty()) { core.db.addPerson(n, every.toInt(), note.text.toString().trim()); d.dismiss(); refresh() }
                }
            }
        }
    }

    // ---- decisions

    private fun buildDecide() {
        val pal = Look.p(this)
        decide.card(top = 14) {
            label("What are you deciding?", 20f, face = Look.medium(context))
            label("Leaf lays out the options, the trade-offs and what your own data suggests. The choice stays yours.", 14.5f, pal.muted).setPadding(0, dp(4), 0, dp(4))
            val e = input("The decision, and the options you see", lines = 4)
            btn("Think it through", Btn.PRIMARY) {
                val d = e.text.toString().trim()
                if (d.isEmpty()) { e.requestFocus(); return@btn }
                hideKeyboard()
                val care = Care.fixed(d)
                if (care != null) { sheet("Before anything else") { label(care, 16f).apply { setPadding(0, dp(8), 0, dp(12)); setTextIsSelectable(true) } }; return@btn }
                e.setText(""); decisions.start(d)
            }
        }
        decided = decide.box()
    }

    private companion object {
        val RHYTHMS = listOf("7" to "Weekly", "14" to "2 weeks", "30" to "Monthly", "90" to "Seasonal")
    }
}
