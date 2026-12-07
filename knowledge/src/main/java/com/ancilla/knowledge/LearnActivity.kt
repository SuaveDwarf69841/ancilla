package com.ancilla.knowledge

import android.os.Bundle
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.ancilla.seed.Bus
import com.ancilla.seed.Msg
import com.ancilla.seed.SeedRuntime
import com.ancilla.seed.Seeds
import com.ancilla.seed.button
import com.ancilla.seed.divider
import com.ancilla.seed.heading
import com.ancilla.seed.input
import com.ancilla.seed.page
import com.ancilla.seed.row
import com.ancilla.seed.rowButton
import com.ancilla.seed.text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Tutor (review cards, hint-first), learning paths, teach-back and hobby projects. */
class LearnActivity : ComponentActivity() {
    private val kb get() = SeedRuntime.brain(this, Seeds.KNOWLEDGE) as KnowledgeBrain
    private lateinit var cardBox: LinearLayout
    private lateinit var pathBox: LinearLayout
    private lateinit var projectBox: LinearLayout
    private var queue = ArrayList<Tutor.Card>()
    private var reviewedThisSession = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val col = page()
        col.text("Learn", 26f, true)
        col.text("Review cards, learning paths, teach-back and your projects. Hints come first; the answer is there when you want it.", 13f)

        col.heading("Review")
        cardBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(cardBox)
        col.button("Start today's review") { startReview() }
        col.button("Add a starter deck") {
            chooseAndAdd("Starter decks", Packs.decks(this), { Packs.addDeck(this, kb, it) }) { toast(it); showCardsSummary() }
        }
        col.text("Add a card", 15f, true)
        val f = col.input("Question")
        val b = col.input("Answer")
        col.button("Add card") {
            if (f.text.isBlank() || b.text.isBlank()) return@button
            val front = f.text.toString(); val back = b.text.toString()
            io { kb.tutor.add(front, back) }
            f.setText(""); b.setText(""); toast("Added. It comes up tomorrow.")
        }

        col.divider()
        col.heading("Learning paths")
        val topic = col.input("What do you want to learn?")
        col.button("Plan a path") {
            val t = topic.text.toString().trim()
            if (t.isBlank()) return@button
            toast("Planning…")
            lifecycleScope.launch {
                val p = withContext(Dispatchers.Default) { Paths.create(kb, t) }
                if (p == null) toast("Couldn't plan that. Is a thinking model loaded in Settings?") else { topic.setText(""); showPaths() }
            }
        }
        pathBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(pathBox)

        col.divider()
        col.heading("Teach it back")
        col.text("Explain something in your own words. Leaf tells you what you got right and asks about the biggest gap.", 13f)
        val tbTopic = col.input("Topic")
        val tbText = col.input("Your explanation", 5)
        val tbOut = col.text("", 14f)
        col.button("Check my explanation") {
            val t = tbTopic.text.toString(); val e = tbText.text.toString()
            if (t.isBlank() || e.isBlank()) return@button
            tbOut.text = "Reading…"
            lifecycleScope.launch {
                tbOut.text = withContext(Dispatchers.Default) { Paths.teachBack(kb, t, e) }
                Bus.send(this@LearnActivity, Seeds.CORE, Msg.AWARD, JSONObject().put("stat", "focus").put("base", 0.5).put("why", "taught back $t"))
            }
        }

        col.divider()
        col.heading("Projects")
        val pn = col.input("Project name")
        val ps = col.input("First small step")
        col.button("Add project") {
            if (pn.text.isBlank()) return@button
            val n = pn.text.toString(); val s = ps.text.toString()
            io { Projects.add(kb, n, s) }
            pn.setText(""); ps.setText(""); showProjects()
        }
        projectBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(projectBox)
    }

    override fun onResume() {
        super.onResume()
        showCardsSummary(); showPaths(); showProjects()
    }

    private fun io(block: () -> Unit) = lifecycleScope.launch(Dispatchers.IO) { block() }
    private fun toast(s: String) = android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show()

    // ---- review

    private fun showCardsSummary() {
        cardBox.removeAllViews()
        lifecycleScope.launch {
            val (due, total, ret) = withContext(Dispatchers.IO) { Triple(kb.tutor.dueCount(), kb.tutor.count(), kb.tutor.retentionText()) }
            cardBox.text("$due due now · $total cards · recall: $ret", 14f)
        }
    }

    private fun startReview() {
        lifecycleScope.launch {
            queue = ArrayList(withContext(Dispatchers.IO) { kb.tutor.due(20) })
            reviewedThisSession = 0
            showNext()
        }
    }

    private fun showNext() {
        cardBox.removeAllViews()
        val card = queue.firstOrNull()
        if (card == null) {
            cardBox.text(if (reviewedThisSession > 0) "Done: $reviewedThisSession cards reviewed." else "Nothing due right now.", 15f, true)
            if (reviewedThisSession > 0) Bus.send(this, Seeds.CORE, Msg.AWARD, JSONObject().put("stat", "focus")
                .put("base", (0.2 + reviewedThisSession * 0.05).coerceAtMost(1.0)).put("why", "reviewed $reviewedThisSession cards"))
            return
        }
        cardBox.text("${queue.size} left" + if (card.topic.isNotBlank()) " · ${card.topic}" else "", 12f)
        cardBox.text(card.front, 18f, true)
        val attempt = cardBox.input("Your answer (optional)")
        val feedback: TextView = cardBox.text("", 14f)
        var hintLevel = 0
        val r1 = cardBox.row()
        r1.rowButton("Check") {
            val a = attempt.text.toString()
            feedback.text = "Checking…"
            lifecycleScope.launch {
                val ok = withContext(Dispatchers.Default) { kb.tutor.check(card, a) }
                feedback.text = if (ok) "✓ Right. Answer: ${card.back}" else {
                    hintLevel++
                    "Not quite. Hint: " + withContext(Dispatchers.Default) { kb.tutor.hint(card, a, hintLevel.coerceAtMost(3)) }
                }
                if (ok) showGrades(card)
            }
        }
        r1.rowButton("Hint") {
            hintLevel = (hintLevel + 1).coerceAtMost(3)
            feedback.text = "Thinking of a hint…"
            lifecycleScope.launch {
                feedback.text = "Hint: " + withContext(Dispatchers.Default) { kb.tutor.hint(card, attempt.text.toString(), hintLevel) }
            }
        }
        r1.rowButton("Just tell me") {
            feedback.text = "Answer: ${card.back}"
            showGrades(card)
        }
        cardBox.button("Remove this card") {
            io { kb.tutor.remove(card.id) }
            queue.removeAt(0); showNext()
        }
    }

    private fun showGrades(card: Tutor.Card) {
        if (cardBox.findViewWithTag<LinearLayout>("grades") != null) return
        cardBox.text("How well did you know it?", 13f)
        val r = cardBox.row().apply { tag = "grades" }
        for ((g, label) in listOf(1 to "Again", 2 to "Hard", 3 to "Good", 4 to "Easy")) {
            r.rowButton(label) {
                lifecycleScope.launch {
                    val days = withContext(Dispatchers.IO) { kb.tutor.grade(card, g) }
                    reviewedThisSession++
                    queue.removeAt(0)
                    if (g == 1) queue.add(card.copy(reps = card.reps + 1, last = System.currentTimeMillis()))
                    toast(if (g == 1) "It'll come back in a few minutes." else "Next in $days day${if (days == 1L) "" else "s"}.")
                    showNext()
                }
            }
        }
    }

    // ---- paths

    private fun showPaths() {
        pathBox.removeAllViews()
        lifecycleScope.launch {
            val paths = withContext(Dispatchers.IO) { Paths.list(kb) }
            if (paths.isEmpty()) { pathBox.text("No paths yet.", 13f); return@launch }
            for (p in paths.take(6)) {
                pathBox.text("${p.topic} (${p.done}/${p.steps.size})", 15f, true)
                pathBox.text(p.steps.mapIndexed { i, s -> (if (i < p.done) "✓ " else if (i == p.done) "→ " else "   ") + s }.joinToString("\n"), 13f)
                if (p.done < p.steps.size) {
                    val r = pathBox.row()
                    r.rowButton("Step done") { io { Paths.advance(kb, p) }.invokeOnCompletion { runOnUiThread { showPaths() } } }
                    r.rowButton("Make cards") {
                        toast("Writing cards…")
                        lifecycleScope.launch {
                            val n = withContext(Dispatchers.Default) {
                                val step = p.steps[p.done]
                                kb.tutor.makeCards(p.topic, step + "\n\n" + kb.search("${p.topic} $step", 2).joinToString("\n\n") { it.text })
                            }
                            toast(if (n > 0) "Added $n cards." else "Couldn't write cards. Is a thinking model loaded?")
                            showCardsSummary()
                        }
                    }
                }
            }
        }
    }

    // ---- projects

    private fun showProjects() {
        projectBox.removeAllViews()
        lifecycleScope.launch {
            val ps = withContext(Dispatchers.IO) { Projects.all(kb) }
            if (ps.isEmpty()) { projectBox.text("No projects yet.", 13f); return@launch }
            for (p in ps) {
                projectBox.text("${p.name} · ${p.status}", 15f, true)
                if (p.next.isNotBlank()) projectBox.text("Next: ${p.next}", 13f)
                val note = projectBox.input("What did you do / what's next?")
                val r = projectBox.row()
                r.rowButton("Log progress") {
                    val t = note.text.toString(); if (t.isBlank()) return@rowButton
                    io { Projects.update(kb, p.id, note = t) }.invokeOnCompletion { runOnUiThread { showProjects() } }
                }
                r.rowButton("Set next step") {
                    val t = note.text.toString(); if (t.isBlank()) return@rowButton
                    io { Projects.update(kb, p.id, next = t) }.invokeOnCompletion { runOnUiThread { showProjects() } }
                }
                r.rowButton(if (p.status == "active") "Park" else "Resume") {
                    io { Projects.update(kb, p.id, status = if (p.status == "active") "parked" else "active") }
                        .invokeOnCompletion { runOnUiThread { showProjects() } }
                }
            }
        }
    }

    private fun chooseAndAdd(title: String, names: List<String>, add: (String) -> String, done: (String) -> Unit) {
        if (names.isEmpty()) return
        val picked = BooleanArray(names.size)
        android.app.AlertDialog.Builder(this)
            .setTitle(title)
            .setMultiChoiceItems(names.toTypedArray(), picked) { _, i, on -> picked[i] = on }
            .setPositiveButton("Add") { _, _ ->
                val chosen = names.filterIndexed { i, _ -> picked[i] }
                if (chosen.isEmpty()) return@setPositiveButton
                lifecycleScope.launch {
                    val msgs = withContext(Dispatchers.IO) { chosen.map { n -> try { add(n) } catch (e: Exception) { "Failed: ${e.message}" } } }
                    done(msgs.joinToString("\n"))
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
