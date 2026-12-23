package com.ancilla.knowledge

import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.lifecycle.lifecycleScope
import com.ancilla.seed.Bars
import com.ancilla.seed.Btn
import com.ancilla.seed.Bus
import com.ancilla.seed.Look
import com.ancilla.seed.Msg
import com.ancilla.seed.Offers
import com.ancilla.seed.Prose
import com.ancilla.seed.SeedRuntime
import com.ancilla.seed.Seeds
import com.ancilla.seed.Track
import com.ancilla.seed.addField
import com.ancilla.seed.box
import com.ancilla.seed.btn
import com.ancilla.seed.btnRow
import com.ancilla.seed.card
import com.ancilla.seed.dp
import com.ancilla.seed.hideKeyboard
import com.ancilla.seed.iconView
import com.ancilla.seed.input
import com.ancilla.seed.label
import com.ancilla.seed.lp
import com.ancilla.seed.navRow
import com.ancilla.seed.page
import com.ancilla.seed.say
import com.ancilla.seed.section
import com.ancilla.seed.segmented
import com.ancilla.seed.sheet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale
import com.ancilla.seed.R as S

/** Learn: review cards one at a time, follow a path, teach something back, move a project along. */
class LearnActivity : ComponentActivity() {
    private val kb get() = SeedRuntime.brain(this, Seeds.KNOWLEDGE) as KnowledgeBrain
    private val hue get() = Look.part(this, Seeds.KNOWLEDGE)
    private val pal get() = Look.p(this)
    private lateinit var home: LinearLayout
    private lateinit var review: LinearLayout
    private lateinit var cardBox: LinearLayout
    private lateinit var pathBox: LinearLayout
    private lateinit var projectBox: LinearLayout
    private var queue = ArrayList<Tutor.Card>()
    private var done = 0
    private val leaveReview = object : OnBackPressedCallback(false) { override fun handleOnBackPressed() = endReview() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val col = page("Learn", null, hue)
        review = col.box().apply { visibility = View.GONE }
        home = col.box()
        cardBox = home.box()

        home.section("Learning paths")
        pathBox = home.box()
        home.section("Projects")
        projectBox = home.box()

        home.section("Teach it back")
        home.card(top = 0) {
            label("Explain something in your own words. Leaf tells you what you've got, and asks about the biggest gap.", 14.5f, pal.muted)
            val topic = input("Topic")
            val words = input("Your explanation", 4)
            lateinit var out: TextView
            btn("Check my explanation", Btn.TONAL) {
                val t = topic.text.toString(); val e = words.text.toString()
                if (t.isBlank() || e.isBlank()) return@btn
                hideKeyboard(); out.say("Reading it…")
                lifecycleScope.launch {
                    out.say(Prose.render(this@LearnActivity, withContext(Dispatchers.Default) { Paths.teachBack(kb, t, e) }))
                    award(0.5, "taught back $t")
                }
            }
            out = label("", 15.5f).apply { visibility = View.GONE; setPadding(0, dp(12), 0, 0); setTextIsSelectable(true) }
        }
        onBackPressedDispatcher.addCallback(this, leaveReview)
        if (intent.getStringExtra("show") == "review" && savedInstanceState == null) startReview(if (intent.hasExtra(Offers.EXTRA)) FEW else 20)
    }

    /** How many cards a scroll break offers: a few, not the whole pile. */
    companion object { const val FEW = 5 }

    override fun onResume() { super.onResume(); showCards(); showPaths(); showProjects() }

    private fun award(base: Double, why: String) =
        Bus.send(SeedRuntime.seedContext(this, Seeds.KNOWLEDGE), Seeds.CORE, Msg.AWARD, JSONObject().put("stat", "focus").put("base", base).put("why", why))
    private fun toast(s: String) = android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show()
    private fun io(then: () -> Unit = {}, block: () -> Unit) { lifecycleScope.launch { withContext(Dispatchers.IO) { block() }; then() } }

    // ---- cards

    private fun showCards() {
        lifecycleScope.launch {
            val (due, total, recall) = withContext(Dispatchers.IO) { Triple(kb.tutor.dueCount(), kb.tutor.count(), kb.tutor.retentionText()) }
            cardBox.removeAllViews()
            cardBox.card(Look.tint(this@LearnActivity, hue), top = 14) {
                label(when { due > 0 -> "$due card${if (due == 1) "" else "s"} ready"; total > 0 -> "All caught up"; else -> "Start with a deck" }, 30f, face = Look.light(context)).letterSpacing = -0.02f
                label(if (total == 0) "Study cards come back just before you'd forget them." else "$total cards in all. Recall: $recall.", 14.5f, pal.muted).setPadding(0, dp(2), 0, dp(4))
                if (due > 0) btn("Review now", Btn.PRIMARY, S.drawable.i_learn) { startReview() }
                btnRow(Triple("Add a card", Btn.TONAL) { addCard() }, Triple("Starter decks", if (total == 0) Btn.PRIMARY else Btn.TONAL) { addDecks() })
            }
        }
    }

    private fun addCard() {
        sheet("Add a card", "It comes up tomorrow.") { d ->
            val f = input("Question"); val b = input("Answer")
            btn("Add", Btn.PRIMARY) {
                val q = f.text.toString().trim(); val a = b.text.toString().trim()
                if (q.isNotEmpty() && a.isNotEmpty()) { d.dismiss(); io({ showCards() }) { kb.tutor.add(q, a) } }
            }
        }
    }

    private fun addDecks() = pickMany("Starter decks", "Short sets of study cards.", Packs.decks(this), "Add decks") { names ->
        lifecycleScope.launch { toast(withContext(Dispatchers.IO) { names.joinToString("\n") { try { Packs.addDeck(this@LearnActivity, kb, it) } catch (e: Exception) { "Failed: ${e.message}" } } }); showCards() }
    }

    // ---- reviewing, one card at a time

    private var total = 0

    private fun startReview(most: Int = 20) {
        lifecycleScope.launch {
            queue = ArrayList(withContext(Dispatchers.IO) { kb.tutor.due(most) })
            total = queue.size; done = 0
            home.visibility = View.GONE; review.visibility = View.VISIBLE; leaveReview.isEnabled = true
            next()
        }
    }

    private fun endReview() {
        hideKeyboard()
        if (done > 0) award((0.2 + done * 0.05).coerceAtMost(1.0), "reviewed $done cards")
        done = 0; leaveReview.isEnabled = false
        review.visibility = View.GONE; home.visibility = View.VISIBLE
        showCards()
    }

    private fun next() {
        review.removeAllViews()
        val card = queue.firstOrNull()
        if (card == null) {
            review.card(Look.tint(this@LearnActivity, hue), top = 14) {
                label(if (done > 0) "Done for now" else "Nothing due right now", 30f, face = Look.light(context)).letterSpacing = -0.02f
                label(if (done > 0) "$done card${if (done == 1) "" else "s"} reviewed. They'll come back when you're about to forget them." else "Your cards come back when you're about to forget them.", 15f, pal.muted)
                btn("Back to Learn", Btn.PRIMARY) { endReview() }
            }
            return
        }
        review.label("${queue.size} to go" + if (card.topic.isNotBlank()) ", ${card.topic}" else "", 13.5f, pal.muted, Look.medium(this)).setPadding(dp(4), dp(8), 0, 0)
        review.addView(Track(this, hue, if (total == 0) 0f else 1 - queue.size.toFloat() / maxOf(total, queue.size)), lp(-1, dp(20)))
        lateinit var answer: TextView
        lateinit var below: LinearLayout
        review.card(top = 8, pad = 22) {
            minimumHeight = dp(240)
            addView(View(context), lp(1, 0, 1f))
            label(card.front, 24f, face = Look.medium(context)).apply { gravity = Gravity.CENTER; letterSpacing = -0.01f }
            answer = label("", 17f, hue).apply { gravity = Gravity.CENTER; visibility = View.GONE; setPadding(0, dp(16), 0, 0); accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
            addView(View(context), lp(1, 0, 1f))
        }
        below = review.box()
        var level = 0
        fun reveal() { answer.setTextColor(hue); answer.say(card.back); grades(below, card) }
        val attempt = below.input("Your answer (optional)")
        below.btnRow(
            Triple("Hint", Btn.TONAL) {
                level = (level + 1).coerceAtMost(3); answer.setTextColor(pal.muted); answer.say("Thinking of a hint…")
                lifecycleScope.launch { answer.say(withContext(Dispatchers.Default) { kb.tutor.hint(card, attempt.text.toString(), level) }) }
            },
            Triple("Check it", Btn.TONAL) {
                val a = attempt.text.toString()
                if (a.isBlank()) { toast("Type your answer first, or tap Show answer."); return@Triple }
                hideKeyboard(); answer.setTextColor(pal.muted); answer.say("Checking…")
                lifecycleScope.launch {
                    if (withContext(Dispatchers.Default) { kb.tutor.check(card, a) }) { toast("That's right."); reveal() } else {
                        level = (level + 1).coerceAtMost(3)
                        answer.say("Not quite. " + withContext(Dispatchers.Default) { kb.tutor.hint(card, a, level) })
                    }
                }
            },
        )
        below.btn("Show answer", Btn.PRIMARY) { hideKeyboard(); reveal() }
        review.btn("Remove this card", Btn.QUIET) { io({ queue.removeAt(0); next() }) { kb.tutor.remove(card.id) } }
    }

    private fun grades(below: LinearLayout, card: Tutor.Card) {
        below.removeAllViews()
        below.label("How well did you know it?", 15f, face = Look.medium(this)).apply { gravity = Gravity.CENTER; setPadding(0, dp(14), 0, 0) }
        below.btnRow(*listOf(1 to "Again", 2 to "Hard", 3 to "Good", 4 to "Easy").map { (g, name) ->
            Triple(name, if (g == 3) Btn.PRIMARY else if (g == 1) Btn.DANGER else Btn.TONAL) {
                lifecycleScope.launch {
                    val days = withContext(Dispatchers.IO) { kb.tutor.grade(card, g) }
                    done++
                    queue.removeAt(0)
                    if (g == 1) queue.add(card.copy(reps = card.reps + 1, last = System.currentTimeMillis()))
                    toast(if (g == 1) "It'll come back in a few minutes." else "Next in $days day${if (days == 1L) "" else "s"}.")
                    next()
                }
                Unit
            }
        }.toTypedArray())
    }

    // ---- paths

    private fun showPaths() {
        lifecycleScope.launch {
            val paths = withContext(Dispatchers.IO) { Paths.list(kb) }
            pathBox.removeAllViews()
            for (p in paths.take(6)) pathBox.card(top = 8) {
                label(p.topic, 18f, face = Look.semibold(context))
                label("${p.done} of ${p.steps.size} steps", 13.5f, pal.muted)
                addView(Track(context, hue, p.done / p.steps.size.toFloat()), lp(-1, dp(22), bottom = dp(4)))
                for ((i, s) in p.steps.withIndex()) {
                    val r = LinearLayout(context).apply { setPadding(0, dp(5), 0, dp(5)) }
                    r.addView(context.iconView(if (i < p.done) S.drawable.i_check else S.drawable.i_next, if (i <= p.done) hue else pal.line), lp(dp(18), dp(20), end = dp(10)))
                    r.label(s, 15f, if (i == p.done) pal.ink else pal.muted, if (i == p.done) Look.medium(context) else Look.regular(context)).layoutParams = lp(0, -2, 1f)
                    addView(r)
                }
                if (p.done < p.steps.size) btnRow(
                    Triple("Make cards", Btn.TONAL) { makeCards(p) },
                    Triple("Step done", Btn.PRIMARY) { io({ showPaths() }) { Paths.advance(kb, p) } },
                )
            }
            pathBox.card(top = 8) {
                if (paths.isEmpty()) label("Name a topic and Leaf breaks it into steps, using your library where it can.", 14.5f, pal.muted)
                lateinit var e: android.widget.EditText
                e = addField("What do you want to learn?", S.drawable.i_send, "Plan a path") { t ->
                    hideKeyboard(); toast("Planning…")
                    lifecycleScope.launch {
                        val p = withContext(Dispatchers.Default) { Paths.create(kb, t) }
                        if (p == null) toast("Couldn't plan that. Is a thinking model loaded in Settings?") else { e.setText(""); showPaths() }
                    }
                }
            }
        }
    }

    private fun makeCards(p: Paths.Path) {
        toast("Writing cards…")
        lifecycleScope.launch {
            val n = withContext(Dispatchers.Default) {
                val step = p.steps[p.done]
                kb.tutor.makeCards(p.topic, step + "\n\n" + kb.search("${p.topic} $step", 2).joinToString("\n\n") { it.text })
            }
            toast(if (n > 0) "Added $n cards." else "Couldn't write cards. Is a thinking model loaded?")
            showCards()
        }
    }

    // ---- projects

    private fun showProjects() {
        lifecycleScope.launch {
            val today = LocalDate.now()
            val (ps, bench) = withContext(Dispatchers.IO) { Projects.all(kb) to Workshop.sessions(kb).filter { it.day > today.minusDays(7) } }
            projectBox.removeAllViews()
            if (bench.sumOf { it.minutes } > 0) projectBox.card(top = 0) {
                label("${Workshop.hm(bench.sumOf { it.minutes })} at the bench", 20f, face = Look.medium(context))
                label("In the last seven days", 13.5f, pal.muted)
                val days = (6 downTo 0).map { today.minusDays(it.toLong()) }
                addView(Bars(context, hue, days.map { d -> bench.filter { it.day == d }.sumOf { it.minutes }.takeIf { it > 0 }?.toDouble() },
                    days.map { it.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault()) }) { "${it.toInt()}m" }, lp(-1, dp(120), top = dp(12)))
            }
            projectBox.card(pad = 8, top = if (bench.sumOf { it.minutes } > 0) 8 else 0) {
                for (p in ps) navRow(S.drawable.i_project, p.name, (if (p.status == "active") "" else "Parked. ") + if (p.next.isBlank()) "Tap to set the next step" else "Next: ${p.next}", hue) { openProject(p) }
                navRow(S.drawable.i_plus, "Start a project", if (ps.isEmpty()) "Something you want to make or finish" else "", hue, arrow = false) {
                    sheet("Start a project") { d ->
                        val n = input("Name"); val s = input("The first small step")
                        btn("Start", Btn.PRIMARY) { val name = n.text.toString().trim(); val step = s.text.toString().trim(); if (name.isNotEmpty()) { d.dismiss(); io({ showProjects() }) { Projects.add(kb, name, step) } } }
                    }
                }
            }
        }
    }

    private fun openProject(p: Projects.Project) {
        sheet(p.name, if (p.next.isBlank()) "" else "Next: ${p.next}") { d ->
            fun save(next: String? = null, status: String? = null, note: String? = null) { d.dismiss(); io({ showProjects() }) { Projects.update(kb, p.id, next, status, note) } }
            if (p.status == "active") {
                var mins = 0
                label("Time at the bench", 14.5f, pal.muted).setPadding(0, dp(4), 0, dp(6))
                segmented(listOf("0" to "Skip", "15" to "15m", "30" to "30m", "60" to "1h", "120" to "2h"), "0") { mins = it.toInt() }
                addField("What did you do?", S.drawable.i_check, "Log progress") { did -> d.dismiss(); io({ showProjects() }) { Workshop.log(kb, p.name, mins, did, "") } }
            } else addField("What did you do?", S.drawable.i_check, "Log progress") { save(note = it) }
            addField("What's the next small step?", S.drawable.i_check, "Set next step") { save(next = it) }
            btn(if (p.status == "active") "Park it for now" else "Pick it back up") { save(status = if (p.status == "active") "parked" else "active") }
            if (p.notes.isNotBlank()) label(p.notes, 14f, pal.muted).setPadding(0, dp(14), 0, 0)
        }
    }
}
