package com.ancilla.core

import android.os.Bundle
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.ancilla.seed.SeedRuntime
import com.ancilla.seed.Seeds
import com.ancilla.seed.Text
import com.ancilla.seed.button
import com.ancilla.seed.divider
import com.ancilla.seed.heading
import com.ancilla.seed.input
import com.ancilla.seed.page
import com.ancilla.seed.row
import com.ancilla.seed.rowButton
import com.ancilla.seed.text
import kotlinx.coroutines.launch

/** Goal ladder, decision helper and the people you want to keep in touch with. */
class GuideActivity : ComponentActivity() {
    private val core get() = SeedRuntime.brain(this, Seeds.CORE) as CoreBrain
    private lateinit var ladder: LinearLayout
    private lateinit var peopleBox: LinearLayout
    private lateinit var decisionOut: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Goals & people"
        val col = page()

        col.heading("Goal ladder")
        col.text("Long-term goals, broken into this month, this week and today. Leaf checks in honestly and never shames a missed day.", 13f)
        val goal = col.input("A goal (e.g. \"Cut and set my first faceted stone\")")
        col.row().apply {
            rowButton("Add goal") { addGoal(goal, breakDown = false) }
            rowButton("Add and break it down") { addGoal(goal, breakDown = true) }
        }
        ladder = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(ladder)

        col.divider()
        col.heading("Decision helper")
        col.text("For big choices: Leaf lays out the options, trade-offs and what your own data suggests, then leaves the choice to you.", 13f)
        val decision = col.input("The decision, and the options you see", lines = 3)
        col.button("Help me think it through") {
            val d = decision.text.toString().trim()
            if (d.isEmpty()) return@button
            decisionOut.text = "Thinking…"
            lifecycleScope.launch {
                val facts = Chat.gather(this@GuideActivity, d)
                decisionOut.text = Chat.compose(
                    this@GuideActivity,
                    "Help them decide: $d\nLay out each option with its main trade-offs, what their own data (below) suggests, " +
                        "and one question worth asking themselves. Do not choose for them.", facts, 2500
                ) ?: "Load a thinking model in Settings to use the decision helper.\n\nWhat the parts know:\n$facts"
            }
        }
        decisionOut = col.text("", 14f)

        col.divider()
        col.heading("Keep in touch")
        col.text("People you choose, and how often you'd like to reach out. Leaf only reminds you; it never reads or sends messages.", 13f)
        val name = col.input("Name")
        val every = col.input("Every how many days? (e.g. 14)")
        val note = col.input("Note (optional, e.g. \"ask about the new job\")")
        col.button("Add person") {
            val n = name.text.toString().trim()
            val d = every.text.toString().trim().toIntOrNull() ?: 14
            if (n.isNotEmpty()) { core.db.addPerson(n, d, note.text.toString().trim()); name.setText(""); note.setText(""); refresh() }
        }
        peopleBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(peopleBox)
        refresh()
    }

    private fun addGoal(input: EditText, breakDown: Boolean) {
        val t = input.text.toString().trim()
        if (t.isEmpty()) return
        input.setText("")
        val id = core.db.addGoal(null, "year", t)
        refresh()
        if (!breakDown) return
        lifecycleScope.launch {
            val plan = Chat.compose(
                this@GuideActivity,
                "Break this goal into a ladder: 2 monthly milestones, 3 steps for this week, and 1 small step for today. " +
                    "Reply ONLY with lines in the form MONTH: …, WEEK: …, TODAY: …\nGoal: $t", Chat.gather(this@GuideActivity, t), 1200
            )
            if (plan == null) { refresh(); return@launch }
            for (line in plan.lines()) {
                val m = Regex("^\\s*(MONTH|WEEK|TODAY)\\s*:\\s*(.+)$", RegexOption.IGNORE_CASE).find(line) ?: continue
                val level = when (m.groupValues[1].uppercase()) { "MONTH" -> "month"; "WEEK" -> "week"; else -> "day" }
                core.db.addGoal(id, level, m.groupValues[2].trim())
            }
            refresh()
        }
    }

    private fun refresh() {
        ladder.removeAllViews()
        val open = core.db.goals()
        val order = listOf("life", "year", "month", "week", "day")
        val roots = open.filter { it.parent == null || open.none { o -> o.id == it.parent } }
        fun show(g: CoreDb.Goal, depth: Int) {
            val label = when (g.level) { "day" -> "today"; "week" -> "this week"; "month" -> "this month"; else -> g.level }
            ladder.text("  ".repeat(depth) + "• ${g.title}  ($label)", 14f)
            ladder.row().apply {
                rowButton("Done") { core.db.setGoalStatus(g.id, "done"); refresh() }
                rowButton("Drop") { core.db.setGoalStatus(g.id, "dropped"); refresh() }
            }
            for (c in open.filter { it.parent == g.id }.sortedBy { order.indexOf(it.level) }) show(c, depth + 1)
        }
        for (g in roots.sortedBy { order.indexOf(it.level) }) show(g, 0)
        if (open.isEmpty()) ladder.text("No goals yet.", 13f)

        peopleBox.removeAllViews()
        val now = System.currentTimeMillis()
        for (p in core.db.people()) {
            val days = (now - p.last) / 86_400_000L
            peopleBox.text("${p.name} — every ${p.everyDays} days, last ${days}d ago" + if (p.note.isNotBlank()) " · ${Text.clip(p.note, 60)}" else "", 14f)
            peopleBox.row().apply {
                rowButton("I reached out") { core.db.touchedPerson(p.id); refresh() }
                rowButton("Remove") { core.db.removePerson(p.id); refresh() }
            }
        }
    }
}
