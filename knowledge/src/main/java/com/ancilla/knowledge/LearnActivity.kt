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

/** Learn: a few cards and a short lesson at a time, guides and paths, teaching it back, and hobby projects. */
class LearnActivity : ComponentActivity() {
    private val kb get() = SeedRuntime.brain(this, Seeds.KNOWLEDGE) as KnowledgeBrain
    private val hue get() = Look.part(this, Seeds.KNOWLEDGE)
    private val pal get() = Look.p(this)
    private lateinit var home: LinearLayout
    private lateinit var review: LinearLayout
    private lateinit var cardBox: LinearLayout
    private lateinit var pathBox: LinearLayout
    private lateinit var projectBox: LinearLayout
    private lateinit var guideBox: LinearLayout
    private lateinit var session: Session
    private val leaveReview = object : OnBackPressedCallback(false) { override fun handleOnBackPressed() = session.end() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val col = page("Learn", null, hue)
        review = col.box().apply { visibility = View.GONE }
        home = col.box()
        session = Session(this, kb, review, ::ended)
        cardBox = home.box()

        home.section("Guides")
        guideBox = home.box()
        home.section("Learning paths")
        pathBox = home.box()
        home.section("Projects")
        projectBox = home.box()

        home.section("Teach it back")
        home.card(top = 0) {
            label("Explain something in your own words. Leaf holds it beside your library and points at the biggest gap.", 14.5f, pal.muted)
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
        if (savedInstanceState != null) return
        intent.getStringExtra("guide")?.let { openGuide(it) }
        intent.getStringExtra("topic")?.let { startTopic(it) }
        when (intent.getStringExtra("show")) {
            "review" -> startReview(if (intent.hasExtra(Offers.EXTRA)) FEW else 20)
            "lesson" -> startLesson()
            "practise" -> startPractice()
        }
    }

    companion object {
        /** How many cards a scroll break offers: a few, not the whole pile. */
        const val FEW = 5
        /** With more than this waiting, going over them comes before anything new. */
        const val BACKLOG = 30
        private const val MOST = 40 // lessons listed at once
    }

    override fun onResume() { super.onResume(); showCards(); showPaths(); showProjects() }

    private fun award(base: Double, why: String) =
        Bus.send(SeedRuntime.seedContext(this, Seeds.KNOWLEDGE), Seeds.CORE, Msg.AWARD, JSONObject().put("stat", "focus").put("base", base).put("why", why))
    private fun toast(s: String) = android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show()
    private fun io(then: () -> Unit = {}, block: () -> Unit) { lifecycleScope.launch { withContext(Dispatchers.IO) { block() }; then() } }

    // ---- today's sitting

    private data class Now(val due: Int, val total: Int, val guides: List<Courses.Following>, val learned: Int, val shaky: Int) {
        val lesson get() = guides.firstOrNull { it.next.isNotEmpty() }
    }

    private fun showCards() {
        lifecycleScope.launch {
            val n = withContext(Dispatchers.IO) {
                val f = kb.tutor.facts()
                Now(kb.tutor.dueCount(), f.size, Courses.following(kb), f.count { it.state == Learned.State.LEARNED }, kb.tutor.toPractise(f).size)
            }
            val sit = minOf(n.due, Tutor.SITTING)
            val next = n.lesson.takeIf { n.due <= BACKLOG }
            val mins = (if (sit > 0) kb.tutor.minutesFor(sit) else 0) + (next?.minutes ?: 0)
            cardBox.removeAllViews()
            cardBox.card(Look.tint(this@LearnActivity, hue), top = 14) {
                label(when {
                    n.total == 0 && next == null -> "Learn something"
                    mins > 0 -> "About $mins minute${if (mins == 1) "" else "s"}"
                    else -> "All caught up"
                }, 30f, face = Look.light(context)).letterSpacing = -0.02f
                val cards = "$sit card${if (sit == 1) "" else "s"} to go over"
                label(when {
                    sit > 0 && next != null -> "$cards, then a short lesson: ${next.next}."
                    sit > 0 -> "$cards. What you missed last time comes first."
                    next != null -> "A short lesson: ${next.next}."
                    n.total == 0 -> "Pick a guide. Each lesson is a minute or two, then a few questions, and they come back just before you'd forget."
                    else -> "Your cards come back just before you'd forget them."
                }, 15f, pal.muted).setPadding(0, dp(2), 0, dp(4))
                if (mins > 0) btn("Start", Btn.PRIMARY, S.drawable.i_learn) { startToday() }
                else btn("Learn something new", if (n.total == 0) Btn.PRIMARY else Btn.TONAL, S.drawable.i_library) { pickGuide() }
                btnRow(Triple("Add a card", Btn.TONAL) { addCard() }, Triple("Starter decks", Btn.TONAL) { addDecks() })
            }
            if (n.total > 0) cardBox.card(pad = 8) {
                navRow(S.drawable.i_skills, "What you've learned", when {
                    n.learned > 0 -> "${n.learned} fact${if (n.learned == 1) "" else "s"} you still knew after a week or more"
                    else -> "What you still know after a week shows here"
                }, hue) { startActivity(android.content.Intent(this@LearnActivity, LearnedActivity::class.java)) }
                if (n.shaky > 0) navRow(S.drawable.i_focus, "Practise what slipped", "${n.shaky} card${if (n.shaky == 1) "" else "s"} you missed", hue) { startPractice() }
            }
            guideBox.removeAllViews()
            guideBox.card(pad = 8, top = 0) {
                for (g in n.guides) navRow(S.drawable.i_library, g.guide, "${g.read} of ${g.lessons} lessons" + if (g.next.isEmpty()) ", all read" else ". Next: ${g.next}", hue) { openGuide(g.guide) }
                navRow(S.drawable.i_plus, "Learn something new", if (n.guides.isEmpty()) "Short lessons from the guides and files in your library" else "", hue, arrow = false) { pickGuide() }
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

    private fun addDecks() = pickMany("Starter decks", "Only the cards, without the lessons.", Packs.decks(this), "Add decks") { names ->
        lifecycleScope.launch { toast(withContext(Dispatchers.IO) { names.joinToString("\n") { try { Packs.addDeck(this@LearnActivity, kb, it) } catch (e: Exception) { "Failed: ${e.message}" } } }); showCards() }
    }

    private fun begin(steps: () -> List<Step>) {
        lifecycleScope.launch {
            val l = withContext(Dispatchers.IO) { steps() }
            home.visibility = View.GONE; leaveReview.isEnabled = true
            session.start(l)
        }
    }

    private fun startReview(most: Int) = begin { kb.tutor.sitting(most).map { Step.Recall(it) } }
    private fun startPractice() = begin { Session.practice(kb.tutor.toPractise(), kb.tutor.all(5000)) }
    private fun startTopic(topic: String) = begin {
        val facts = Learned.topics(kb.tutor.facts()).firstOrNull { it.name == topic }?.facts.orEmpty()
        // What's shakiest first, then what has gone longest without being asked.
        facts.sortedWith(compareBy({ it.state.ordinal.let { o -> if (o == Learned.State.SHAKY.ordinal) -1 else o } }, { it.card.due })).take(Tutor.SITTING).map { Step.Recall(it.card) }
    }
    private fun startLesson() = begin { listOfNotNull(nextLesson()) }
    /** What's due, then one lesson, unless the pile of cards is already big enough. */
    private fun startToday() = begin {
        kb.tutor.sitting(Tutor.SITTING).map { Step.Recall(it) } + listOfNotNull(if (kb.tutor.dueCount() <= BACKLOG) nextLesson() else null)
    }

    private fun nextLesson(): Step.Read? {
        val g = Courses.current(kb) ?: return null
        val c = Courses.course(kb, g.guide) ?: return null
        return (c.lessons.firstOrNull { it.title == g.next } ?: Courses.next(kb, c))?.let { Step.Read(c, it) }
    }

    private fun ended(d: Session.Done) {
        if (d.answers + d.lessons > 0) award((0.2 + d.answers * 0.05 + d.lessons * 0.3).coerceAtMost(1.0),
            listOfNotNull(if (d.lessons > 0) "read ${d.lessons} lesson${if (d.lessons == 1) "" else "s"}" else null, if (d.answers > 0) "answered ${d.answers} cards" else null).joinToString(" and "))
        leaveReview.isEnabled = false
        home.visibility = View.VISIBLE
        showCards()
    }

    // ---- guides

    private fun pickGuide() {
        lifecycleScope.launch {
            val (mine, starters) = withContext(Dispatchers.IO) {
                val on = Courses.following(kb).map { it.guide }.toSet()
                val docs = kb.recentDocs(40).distinct()
                docs.filter { it !in on } to Packs.packs(this@LearnActivity).filter { it !in on && it !in docs }
            }
            if (mine.isEmpty() && starters.isEmpty()) return@launch toast("You're learning from every guide you have. Add files in Library for more.")
            sheet("Learn something new", "Lessons are a guide's own words, a minute or two each.") { d ->
                for (g in mine) navRow(S.drawable.i_file, g, "In your library", hue) { d.dismiss(); openGuide(g) }
                for (g in starters) navRow(S.drawable.i_library, g, "Starter guide", hue) { d.dismiss(); openGuide(g) }
            }
        }
    }

    /** A guide's lessons: what's been read, what's next, and any of them to read again. */
    private fun openGuide(guide: String) {
        lifecycleScope.launch {
            val (c, read, on) = withContext(Dispatchers.IO) { Triple(Courses.course(kb, guide), Courses.read(kb, guide), Courses.following(kb).any { it.guide == guide }) }
            if (c == null) return@launch toast("There's nothing in that file to read as a lesson.")
            val next = c.lessons.firstOrNull { it.title !in read }
            fun open(l: Lesson) = begin { Courses.follow(kb, guide)?.let { now -> listOf(Step.Read(now, now.lessons.firstOrNull { it.title == l.title } ?: l)) }.orEmpty() }
            sheet(guide, if (read.isEmpty()) "${c.lessons.size} short lesson${if (c.lessons.size == 1) "" else "s"}" else "${c.lessons.count { it.title in read }} of ${c.lessons.size} lessons read") { d ->
                if (next != null) btn(if (read.isEmpty()) "Start the first lesson" else "Next lesson", Btn.PRIMARY) { d.dismiss(); open(next) }
                val from = (c.lessons.indexOf(next) - 6).coerceAtLeast(0)
                val shown = if (c.lessons.size <= MOST) c.lessons else c.lessons.drop(from).take(MOST)
                for (l in shown) navRow(if (l.title in read) S.drawable.i_check else S.drawable.i_next, l.title, "${l.minutes} min" + if (l.title in read) ", read" else "",
                    if (l.title in read || l == next) hue else pal.muted, arrow = false) { d.dismiss(); open(l) }
                if (shown.size < c.lessons.size) label("${c.lessons.size - shown.size} more come up as you go.", 14f, pal.muted).setPadding(dp(10), dp(8), 0, 0)
                if (on) btn("Put this guide away", Btn.QUIET) { d.dismiss(); io({ showCards(); toast("Put away. Your cards stay.") }) { Courses.putAway(kb, guide) } }
            }
        }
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
                if (paths.isEmpty()) label("Name a topic. If a guide covers it you get its lessons; if not, Leaf plans the steps.", 14.5f, pal.muted)
                lateinit var e: android.widget.EditText
                e = addField("What do you want to learn?", S.drawable.i_send, "Plan a path") { t ->
                    hideKeyboard(); toast("Looking in your library…")
                    lifecycleScope.launch {
                        val f = withContext(Dispatchers.IO) { Courses.find(kb, t) }
                        if (f != null) { e.setText(""); openGuide(f.course.guide); return@launch }
                        val p = withContext(Dispatchers.Default) { Paths.create(kb, t) }
                        if (p == null) toast("Couldn't plan that. Is a thinking model loaded in Settings?") else { e.setText(""); showPaths() }
                    }
                }
            }
        }
    }

    private fun makeCards(p: Paths.Path) {
        toast("Looking in your library…")
        lifecycleScope.launch {
            val n = withContext(Dispatchers.Default) { kb.tutor.cardsFor(p.topic, p.steps[p.done]) }
            toast(when {
                n == null -> "Your library has nothing on this step yet. Add a guide or file about it and Leaf can make cards from that."
                n == 0 -> "You already have the cards for this step."
                else -> "Added $n card${if (n == 1) "" else "s"} from your library."
            })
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
