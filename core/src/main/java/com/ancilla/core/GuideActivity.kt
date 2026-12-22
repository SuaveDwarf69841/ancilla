package com.ancilla.core

import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.ancilla.seed.Btn
import com.ancilla.seed.Look
import com.ancilla.seed.Prose
import com.ancilla.seed.SeedRuntime
import com.ancilla.seed.Seeds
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
import com.ancilla.seed.page
import com.ancilla.seed.say
import com.ancilla.seed.segmented
import com.ancilla.seed.sheet
import com.ancilla.seed.tickRow
import kotlinx.coroutines.launch
import com.ancilla.seed.R as S

/** Goal ladder, the people you want to keep in touch with, and the decision helper. */
class GuideActivity : ComponentActivity() {
    private val core get() = SeedRuntime.brain(this, Seeds.CORE) as CoreBrain
    private lateinit var goals: LinearLayout
    private lateinit var people: LinearLayout
    private lateinit var decide: LinearLayout
    private lateinit var ladder: LinearLayout
    private lateinit var peopleBox: LinearLayout
    private var planning = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val col = page("Goals and people")
        val first = savedInstanceState?.getString("tab") ?: intent.getStringExtra(SettingsActivity.SECTION) ?: "goals"
        col.segmented(listOf("goals" to "Goals", "people" to "People", "decide" to "Decide"), first) { show(it) }
        goals = col.box(); people = col.box(); decide = col.box()
        buildGoals(); buildPeople(); buildDecide()
        show(first)
        refresh()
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

    private fun buildGoals() {
        val pal = Look.p(this)
        ladder = goals.box()
        goals.card(top = 14) {
            label("Add a goal", 17f, face = Look.semibold(context))
            label("Something for this year. Leaf can break it into this month, this week and today.", 14f, pal.muted).setPadding(0, dp(4), 0, dp(2))
            val e = input("Cut and set my first faceted stone")
            btnRow(
                Triple("Just add it", Btn.TONAL) { addGoal(e, false) },
                Triple("Break it down", Btn.PRIMARY) { addGoal(e, true) },
            )
        }
    }

    private fun addGoal(input: android.widget.EditText, breakDown: Boolean) {
        val t = input.text.toString().trim()
        if (t.isEmpty()) return
        input.setText(""); hideKeyboard()
        val id = core.db.addGoal(null, "year", t)
        planning = breakDown
        refresh()
        if (!breakDown) return
        lifecycleScope.launch {
            val plan = Chat.compose(
                this@GuideActivity,
                "Break this goal into a ladder: 2 monthly milestones, 3 steps for this week, and 1 small step for today. " +
                    "Reply ONLY with lines in the form MONTH: …, WEEK: …, TODAY: …\nGoal: $t", Chat.gather(this@GuideActivity, t), 1200
            )
            for (line in plan?.lines() ?: emptyList()) {
                val m = Regex("^\\s*(MONTH|WEEK|TODAY)\\s*:\\s*(.+)$", RegexOption.IGNORE_CASE).find(line) ?: continue
                val level = when (m.groupValues[1].uppercase()) { "MONTH" -> "month"; "WEEK" -> "week"; else -> "day" }
                core.db.addGoal(id, level, m.groupValues[2].trim())
            }
            planning = false
            if (plan == null) sheet("Leaf can't break it down yet", "That needs a thinking model. Your goal is saved, and you can add steps under it yourself.") { d ->
                btn("Load a model", Btn.PRIMARY) { d.dismiss(); startActivity(android.content.Intent(context, SettingsActivity::class.java).putExtra(SettingsActivity.SECTION, "models")) }
            }
            refresh()
        }
    }

    private fun refresh() {
        val pal = Look.p(this)
        ladder.removeAllViews()
        val open = core.db.goals()
        val order = listOf("life", "year", "month", "week", "day")
        val when_ = mapOf("life" to "For life", "year" to "This year", "month" to "This month", "week" to "This week", "day" to "Today")
        val roots = open.filter { it.parent == null || open.none { o -> o.id == it.parent } }
        val (loose, trees) = roots.partition { it.level == "day" || it.level == "week" }
        fun LinearLayout.steps(g: CoreDb.Goal, depth: Int) {
            tickRow(g.title, when_[g.level] ?: g.level, depth.coerceAtMost(3), onMore = { drop(g) }) { core.db.setGoalStatus(g.id, "done"); refresh() }
            for (c in open.filter { it.parent == g.id }.sortedBy { order.indexOf(it.level) }) steps(c, depth + 1)
        }
        if (planning) ladder.card(Look.wash(pal.primary, pal.surface, 0.10f), top = 14) { label("Leaf is working out the steps", 15f, face = Look.medium(context)) }
        for (g in trees.sortedBy { order.indexOf(it.level) }) ladder.card(top = 12) {
            label(when_[g.level] ?: g.level, 13f, pal.primary, Look.semibold(context))
            label(g.title, 20f, face = Look.medium(context)).apply { letterSpacing = -0.01f; setPadding(0, dp(2), 0, dp(6)) }
            for (c in open.filter { it.parent == g.id }.sortedBy { order.indexOf(it.level) }) steps(c, 0)
            addField("Add a step for this week") { core.db.addGoal(g.id, "week", it); hideKeyboard(); refresh() }
            btnRow(
                Triple("Let it go", Btn.TONAL) { drop(g) },
                Triple("I did it", Btn.PRIMARY) { core.db.setGoalStatus(g.id, "done"); refresh() },
            )
        }
        if (loose.isNotEmpty()) ladder.card(top = 12) {
            label("On their own", 17f, face = Look.semibold(context))
            for (g in loose) steps(g, 0)
        }
        if (open.isEmpty()) ladder.card(top = 14) { label("No goals yet. Start with one thing you'd be glad to have done by this time next year.", 15f, pal.muted) }

        peopleBox.removeAllViews()
        val now = System.currentTimeMillis()
        val list = core.db.people().sortedByDescending { (now - it.last).toDouble() / it.everyDays }
        if (list.isEmpty()) peopleBox.card(top = 14) { label("No one here yet. Add someone you'd like to stay close to.", 15f, pal.muted) }
        for (p in list) {
            val days = (now - p.last) / 86_400_000L
            val due = days >= p.everyDays
            val hue = if (due) Look.part(this, Seeds.MIND) else pal.primary
            peopleBox.card(top = 12) {
                label(p.name, 19f, face = Look.medium(context))
                label((if (days == 0L) "In touch today" else "$days day${if (days == 1L) "" else "s"} since you were in touch") + ", every ${p.everyDays}", 14f, pal.muted)
                if (p.note.isNotBlank()) label(p.note.replaceFirstChar { it.uppercase() }, 14.5f).setPadding(0, dp(6), 0, 0)
                addView(Track(context, hue, days.toFloat() / p.everyDays), lp(-1, dp(18), top = dp(6)))
                btnRow(
                    Triple("Remove", Btn.TONAL) { confirm("Remove ${p.name}?", "Leaf stops reminding you about them.", "Remove", danger = true) { core.db.removePerson(p.id); refresh() } },
                    Triple("We talked", if (due) Btn.PRIMARY else Btn.TONAL) { core.db.touchedPerson(p.id); refresh() },
                )
            }
        }
    }

    private fun drop(g: CoreDb.Goal) = confirm("Let this go?", "\"${g.title}\" leaves your ladder. That's fine; plans change.", "Let it go") { core.db.setGoalStatus(g.id, "dropped"); refresh() }

    // ---- people

    private fun buildPeople() {
        val pal = Look.p(this)
        people.label("Leaf only reminds you. It never reads or sends messages.", 14.5f, pal.muted).setPadding(dp(4), dp(14), dp(4), 0)
        peopleBox = people.box()
        people.btn("Add someone", Btn.PRIMARY, S.drawable.i_plus) {
            sheet("Add someone", "Leaf nudges you when it's been longer than you'd like.") { d ->
                val name = input("Name")
                var every = "14"
                segmented(listOf("7" to "Weekly", "14" to "2 weeks", "30" to "Monthly", "90" to "Seasonal"), every) { every = it }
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
            lateinit var out: android.widget.TextView
            btn("Think it through", Btn.PRIMARY) {
                val d = e.text.toString().trim()
                if (d.isEmpty()) return@btn
                hideKeyboard(); out.say("Thinking it over…")
                lifecycleScope.launch {
                    val facts = Chat.gather(this@GuideActivity, d)
                    out.say(Prose.render(this@GuideActivity, Chat.compose(
                        this@GuideActivity,
                        "Help them decide: $d\nLay out each option with its main trade-offs, what their own data (below) suggests, " +
                            "and one question worth asking themselves. Do not choose for them.", facts, 2500
                    ) ?: "Thinking it through needs a thinking model, which you can load in Settings.\n\nWhat the parts know about it:\n$facts"))
                }
            }
            out = label("", 15.5f).apply { visibility = View.GONE; setPadding(0, dp(14), 0, 0); setLineSpacing(0f, 1.25f); setTextIsSelectable(true) }
        }
    }
}
