package com.ancilla.knowledge

import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.ancilla.seed.Btn
import com.ancilla.seed.Look
import com.ancilla.seed.Seeds
import com.ancilla.seed.Track
import com.ancilla.seed.box
import com.ancilla.seed.btn
import com.ancilla.seed.btnRow
import com.ancilla.seed.card
import com.ancilla.seed.dp
import com.ancilla.seed.feel
import com.ancilla.seed.hideKeyboard
import com.ancilla.seed.input
import com.ancilla.seed.label
import com.ancilla.seed.lp
import com.ancilla.seed.say
import com.ancilla.seed.sheet
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One thing to do in a sitting. */
internal sealed interface Step {
    /** Remember the answer. [shown] when it was just in front of them, in a lesson or among choices. */
    data class Recall(val card: Tutor.Card, val shown: Boolean = false, val practice: Boolean = false) : Step
    /** Pick the answer out of a few: an easier way back in for a card that keeps slipping. It isn't marked. */
    data class Choose(val card: Tutor.Card, val options: List<String>) : Step
    /** Read a short lesson, then answer its questions. */
    data class Read(val course: Course, val lesson: Lesson) : Step
}

/** One sitting on the Learn screen, a step at a time: cards to remember, a lesson to read, and its questions. */
internal class Session(private val a: ComponentActivity, private val kb: KnowledgeBrain, private val box: LinearLayout, private val onEnd: (Done) -> Unit) {
    /** What the sitting came to. */
    data class Done(val answers: Int, val lessons: Int)

    companion object {
        /** Straight after a lesson, a handful of questions; the rest come up tomorrow. */
        const val CHECK = 5
        /** Missed cards come back after a few others, not straight away. */
        const val GAP = 3

        /** [slipped] cards, the stubborn ones with choices first and from memory after. */
        fun practice(slipped: List<Learned.Fact>, all: List<Tutor.Card>, most: Int = 8): List<Step> {
            val pick = slipped.take(most)
            val choose = pick.filter { it.misses >= 2 }.mapNotNull { f -> Learned.choices(f.card, all).takeIf { it.size == 2 }?.let { Step.Choose(f.card, (it + f.card.back).shuffled()) } }
            val seen = choose.map { it.card.id }.toSet()
            return choose + pick.map { Step.Recall(it.card, shown = it.card.id in seen, practice = true) }
        }
    }

    private val hue get() = Look.part(a, Seeds.KNOWLEDGE)
    private val pal get() = Look.p(a)
    private fun dp(v: Int) = a.dp(v)
    private val queue = ArrayList<Step>()
    private var gone = 0          // steps finished
    private var answers = 0
    private var lessons = 0
    private val first = LinkedHashMap<Long, Boolean>() // each card's first answer: known or not

    val open get() = box.visibility == View.VISIBLE

    fun start(steps: List<Step>) {
        queue.clear(); queue.addAll(steps); gone = 0; answers = 0; lessons = 0; first.clear()
        box.visibility = View.VISIBLE
        next()
    }

    fun end() {
        a.hideKeyboard()
        box.visibility = View.GONE
        onEnd(Done(answers, lessons))
    }

    private fun toast(s: String) = android.widget.Toast.makeText(a, s, android.widget.Toast.LENGTH_SHORT).show()
    private fun plural(n: Int, s: String) = "$n $s${if (n == 1) "" else "s"}"

    private fun next() {
        box.removeAllViews()
        generateSequence(box.parent) { it.parent }.filterIsInstance<android.widget.ScrollView>().firstOrNull()?.scrollTo(0, 0)
        when (val s = queue.firstOrNull()) {
            null -> done()
            is Step.Read -> read(s)
            is Step.Choose -> choose(s)
            is Step.Recall -> recall(s)
        }
    }

    private fun step(again: Step? = null) {
        queue.removeAt(0); gone++
        if (again != null) queue.add(minOf(GAP, queue.size), again)
        next()
    }

    private fun top(words: String) {
        box.label(words, 13.5f, pal.muted, Look.medium(a)).setPadding(dp(4), dp(8), 0, 0)
        box.addView(Track(a, hue, gone / (gone + queue.size).toFloat()), lp(-1, dp(20)))
    }

    private fun done() {
        val knew = first.values.count { it }
        box.card(Look.tint(a, hue), top = 14) {
            label(if (answers + lessons > 0) "Done for now" else "Nothing due right now", 30f, face = Look.light(context)).letterSpacing = -0.02f
            label(when {
                answers > 0 -> (if (lessons > 0) plural(lessons, "lesson") + " read. " else "") + "You knew $knew of ${first.size} first time." +
                    (if (knew < first.size) " The rest come back first next time." else " They'll come back when you're about to forget them.")
                lessons > 0 -> plural(lessons, "lesson") + " read."
                else -> "Your cards come back when you're about to forget them."
            }, 15f, pal.muted)
            btn("Back to Learn", Btn.PRIMARY) { end() }
        }
    }

    // ---- a lesson

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun read(s: Step.Read) {
        val c = s.course; val l = s.lesson
        top("Lesson ${c.lessons.indexOf(l) + 1} of ${c.lessons.size}, ${c.guide}")
        // Written while they read. If the thinking model isn't done in time, the plain version is used.
        val reworded: Deferred<List<Ask>> = a.lifecycleScope.async(Dispatchers.Default) { Courses.asks(kb, c, l, think = true) }
        box.card(top = 8, pad = 22) {
            label(l.title, 24f, face = Look.medium(context)).apply { letterSpacing = -0.01f; if (android.os.Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true }
            for (block in l.text.split(Regex("\n\\s*\n"))) {
                // Parts that share a lesson keep their own headings.
                val head = l.heads.firstOrNull { l.heads.size > 1 && block.startsWith("$it. ") }
                if (head != null) label(head, 17f, face = Look.semibold(context)).setPadding(0, dp(18), 0, 0)
                for ((i, p) in paragraphs(if (head == null) block else block.substring(head.length + 2)).withIndex())
                    label(p, 16.5f).apply { setLineSpacing(0f, 1.32f); setPadding(0, dp(if (head != null && i == 0) 4 else 12), 0, 0); setTextIsSelectable(true) }
            }
            if (c.intro.isNotBlank() && l == c.lessons.first()) label(c.intro, 13.5f, pal.muted).setPadding(0, dp(16), 0, 0)
        }
        box.btn("Ask me about it", Btn.PRIMARY) {
            a.lifecycleScope.launch {
                val cards = withContext(Dispatchers.IO) {
                    val asks = if (reworded.isCompleted && !reworded.isCancelled && reworded.getCompletionExceptionOrNull() == null) reworded.getCompleted() else Courses.asks(kb, c, l)
                    Courses.finish(kb, c, l, asks)
                }
                if (queue.firstOrNull() != s) return@launch // tapped twice
                lessons++
                queue.addAll(1, cards.take(CHECK).map { Step.Recall(it, shown = true) })
                if (cards.isEmpty()) toast("Read. This one has no questions.")
                step()
            }
        }
        box.btn("Not now", Btn.QUIET) { end() }
    }

    /** Two or three sentences at a time read more easily on a phone than one long block. */
    private fun paragraphs(p: String): List<String> =
        if (p.length < 260 || p.contains('\n')) listOf(p) else Words.sentences(p).fold(ArrayList<String>()) { out, s ->
            if (out.isEmpty() || out.last().length > 170) out.add(s) else out[out.size - 1] = out.last() + " " + s; out
        }

    // ---- picking the answer

    private fun choose(s: Step.Choose) {
        top("${plural(queue.size, "step")} to go, ${s.card.topic}".trimEnd(',', ' '))
        box.card(top = 8, pad = 22) {
            label("Which is it?", 13.5f, pal.muted, Look.medium(context)).gravity = Gravity.CENTER
            label(s.card.front, 22f, face = Look.medium(context)).apply { gravity = Gravity.CENTER; letterSpacing = -0.01f; setPadding(0, dp(8), 0, dp(4)) }
        }
        val below = box.box()
        for (o in s.options) below.card(onClick = {
            if (o == s.card.back) { box.feel(done = true); toast("That's it. You'll be asked again without the choices."); step() } else miss(below, s, o)
        }) { label(o, 16f) }
    }

    /** A wrong pick shows the right answer in the guide's own words before moving on. */
    private fun miss(below: LinearLayout, s: Step.Choose, picked: String) {
        below.removeAllViews()
        below.card {
            label("Not \"$picked\"", 14.5f, pal.muted)
            label(s.card.back, 18f, hue, Look.medium(context)).setPadding(0, dp(6), 0, 0)
            val from = label("", 15f, pal.muted).apply { visibility = View.GONE; setPadding(0, dp(10), 0, 0) }
            a.lifecycleScope.launch {
                withContext(Dispatchers.IO) { Courses.behind(kb, s.card) }?.let { (guide, _, words) -> if (adds(words, s.card)) from.say("From $guide: \"$words\"") }
            }
        }
        below.btn("Got it", Btn.PRIMARY) { step() }
    }

    /** Whether the guide's sentence says anything the card doesn't. */
    private fun adds(words: String, c: Tutor.Card) = words.isNotBlank() && (Words.share(words, c.front + " " + c.back) ?: 1.0) < 0.95

    // ---- remembering it

    private fun recall(s: Step.Recall) {
        val card = s.card
        top("${queue.size} to go" + if (card.topic.isNotBlank()) ", ${card.topic}" else "")
        lateinit var answer: TextView
        lateinit var below: LinearLayout
        box.card(top = 8, pad = 22) {
            // Centred by gravity, not by empty views above and below: on a tall phone those took the whole page and pushed the buttons off it.
            minimumHeight = dp(240); gravity = Gravity.CENTER_VERTICAL
            label(card.front, if (card.front.length > 120) 20f else 24f, face = Look.medium(context)).apply { gravity = Gravity.CENTER; letterSpacing = -0.01f }
            answer = label("", 17f, hue).apply { gravity = Gravity.CENTER; visibility = View.GONE; setPadding(0, dp(16), 0, 0); accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        }
        below = box.box()
        var level = 0
        fun reveal() { answer.setTextColor(hue); answer.say(card.back); grades(below, s) }
        val attempt = below.input("Your answer (optional)")
        below.btnRow(
            Triple("Hint", Btn.TONAL) {
                level = (level + 1).coerceAtMost(3); answer.setTextColor(pal.muted); answer.say("Thinking of a hint…")
                a.lifecycleScope.launch { answer.say(withContext(Dispatchers.Default) { kb.tutor.hint(card, attempt.text.toString(), level) }) }
            },
            Triple("Check it", Btn.TONAL) {
                val said = attempt.text.toString()
                if (said.isBlank()) { toast("Type your answer first, or tap Show answer."); return@Triple }
                a.hideKeyboard(); answer.setTextColor(pal.muted); answer.say("Checking…")
                a.lifecycleScope.launch {
                    when (withContext(Dispatchers.Default) { kb.tutor.check(card, said) }) {
                        2 -> { toast("That's right."); reveal() }
                        1 -> { toast("Nearly. Here's the full answer."); reveal() }
                        else -> {
                            level = (level + 1).coerceAtMost(3)
                            answer.say("Not quite. " + withContext(Dispatchers.Default) { kb.tutor.hint(card, said, level) })
                        }
                    }
                }
            },
        )
        below.btn("Show answer", Btn.PRIMARY) { a.hideKeyboard(); reveal() }
        box.btn("Remove this card", Btn.QUIET) { a.lifecycleScope.launch { withContext(Dispatchers.IO) { kb.tutor.remove(card.id) }; step() } }
    }

    private fun grades(below: LinearLayout, s: Step.Recall) {
        val card = s.card
        below.removeAllViews()
        below.label("How well did you know it?", 15f, face = Look.medium(a)).apply { gravity = Gravity.CENTER; setPadding(0, dp(14), 0, 0) }
        var marked = false
        below.btnRow(*listOf(1 to "Again", 2 to "Hard", 3 to "Good", 4 to "Easy").map { (g, name) ->
            Triple(name, if (g == 3) Btn.PRIMARY else if (g == 1) Btn.DANGER else Btn.TONAL) {
                if (!marked) {
                    marked = true
                    a.lifecycleScope.launch {
                        val days = withContext(Dispatchers.IO) {
                            if (s.practice && g > 1) kb.tutor.practised(card.id)
                            kb.tutor.grade(card, g, s.shown)
                        }
                        answers++
                        if (card.id !in first) first[card.id] = g > 1
                        toast(if (g == 1) "It'll come back in a moment." else "Next in $days day${if (days == 1L) "" else "s"}.")
                        step(if (g == 1) s.copy(shown = false) else null)
                    }
                }
                Unit
            }
        }.toTypedArray())
        if (card.source.isNotBlank()) below.btn("See where this comes from", Btn.QUIET) { where(card) }
    }

    private fun where(card: Tutor.Card) {
        a.lifecycleScope.launch {
            val (guide, lesson, words) = withContext(Dispatchers.IO) { Courses.behind(kb, card) } ?: return@launch toast("That guide isn't in your library any more.")
            a.sheet(lesson.title, "From $guide") { d ->
                val at = lesson.text.indexOf(words)
                label(if (at < 0) lesson.text else android.text.SpannableString(lesson.text).apply {
                    setSpan(android.text.style.ForegroundColorSpan(hue), at, at + words.length, 0)
                    setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), at, at + words.length, 0)
                }, 16f).apply { setLineSpacing(0f, 1.3f); setPadding(0, dp(8), 0, dp(4)) }
                btn("Back to the card", Btn.TONAL) { d.dismiss() }
            }
        }
    }
}
