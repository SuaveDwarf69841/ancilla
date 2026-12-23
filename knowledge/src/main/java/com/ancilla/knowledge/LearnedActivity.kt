package com.ancilla.knowledge

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.ancilla.seed.Btn
import com.ancilla.seed.Look
import com.ancilla.seed.SeedRuntime
import com.ancilla.seed.Seeds
import com.ancilla.seed.box
import com.ancilla.seed.btn
import com.ancilla.seed.card
import com.ancilla.seed.dp
import com.ancilla.seed.iconView
import com.ancilla.seed.label
import com.ancilla.seed.lp
import com.ancilla.seed.page
import com.ancilla.seed.section
import com.ancilla.seed.sheet
import com.ancilla.knowledge.Learned.State
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.ancilla.seed.R as S

/** What has really been learned: facts still known after a week or more away, topic by topic. */
class LearnedActivity : ComponentActivity() {
    private val kb get() = SeedRuntime.brain(this, Seeds.KNOWLEDGE) as KnowledgeBrain
    private val hue get() = Look.part(this, Seeds.KNOWLEDGE)
    private val pal get() = Look.p(this)
    private lateinit var body: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        body = page("What you've learned", null, hue).box()
        body.label("Adding it up…", 15f, pal.muted) // replaced as soon as the cards are read
    }

    override fun onResume() {
        super.onResume()
        lifecycleScope.launch {
            val (facts, slipped) = withContext(Dispatchers.IO) { kb.tutor.facts().let { it to kb.tutor.toPractise(it).size } }
            body.removeAllViews()
            render(facts, slipped)
        }
    }

    private fun learn(key: String, value: String) = startActivity(Intent(this, LearnActivity::class.java).putExtra(key, value))

    /** Learned is the full colour, getting there a lighter wash of it. Needs practice is amber, and says so in words. */
    private fun colour(s: State) = when (s) {
        State.LEARNED -> hue
        State.GROWING -> Look.wash(hue, pal.surface, 0.45f)
        State.SHAKY -> pal.accent
        State.NEW -> pal.line
    }

    private fun name(s: State) = when (s) {
        State.LEARNED -> "Learned"
        State.GROWING -> "Getting there"
        State.SHAKY -> "Needs practice"
        State.NEW -> "Not asked yet"
    }

    private fun render(facts: List<Learned.Fact>, slipped: Int) {
        if (facts.isEmpty()) {
            body.card(top = 14) {
                label("When you've read a lesson or added some cards, this shows what you still know a week later.", 15f, pal.muted)
                btn("Pick a guide", Btn.PRIMARY, S.drawable.i_learn) { finish(); startActivity(Intent(this@LearnedActivity, LearnActivity::class.java)) }
            }
            return
        }
        val n = facts.count { it.state == State.LEARNED }
        body.card(top = 14) {
            label("$n fact${if (n == 1) "" else "s"} learned", 30f, face = Look.light(context)).letterSpacing = -0.02f
            label(if (n > 0) "You still knew ${if (n == 1) "it" else "each of them"} after a week or more away." else "A fact counts once you still know it after a week away.", 14.5f, pal.muted)
                .setPadding(0, dp(2), 0, dp(12))
            val parts = SHOWN.map { s -> s to facts.count { it.state == s } }
            addView(Stack(context, parts.map { (s, k) -> k to colour(s) }, 14), lp(-1, dp(22)).apply { bottomMargin = dp(8) })
            for ((s, k) in parts) {
                val r = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(4), 0, dp(4)) }
                r.addView(View(context).apply { background = Look.rounded(colour(s), dp(5).toFloat()) }, lp(dp(10), dp(10), end = dp(10)))
                r.label(name(s), 15f).layoutParams = lp(0, -2, 1f)
                r.addView(android.widget.TextView(context).apply { text = "$k"; textSize = 15f; typeface = Look.semibold(context); setTextColor(pal.ink) })
                addView(r)
            }
            if (slipped > 0) btn("Practise what slipped", Btn.PRIMARY, S.drawable.i_focus) { learn("show", "practise") }
        }

        val fresh = facts.filter { it.state == State.LEARNED && it.since >= System.currentTimeMillis() - 7L * 86_400_000L }.sortedByDescending { it.since }
        if (fresh.isNotEmpty()) {
            body.section("Stuck this week")
            body.card(top = 0) { for (f in fresh.take(5)) fact(f) }
        }

        body.section("By topic")
        for ((i, t) in Learned.topics(facts).withIndex()) body.card(onClick = { open(t) }, top = if (i == 0) 0 else 8) {
            val r = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
            r.label(t.name, 16.5f, face = Look.medium(context)).layoutParams = lp(0, -2, 1f)
            r.addView(context.iconView(S.drawable.i_next, pal.muted), lp(dp(20), dp(20)))
            addView(r)
            label("${t.learned} of ${t.facts.size} learned" + if (t.shaky > 0) ", ${t.shaky} need${if (t.shaky == 1) "s" else ""} practice" else "", 13.5f, pal.muted)
            addView(Stack(context, SHOWN.map { s -> t.count(s) to colour(s) }, 8), lp(-1, dp(18), top = dp(6)))
        }
    }

    private fun LinearLayout.fact(f: Learned.Fact) {
        label(f.card.front, 14f, pal.muted).setPadding(0, dp(7), 0, 0)
        label(f.card.back, 15.5f).setPadding(0, dp(1), 0, dp(7))
    }

    /** Every fact in a topic, under what's true of it now. */
    private fun open(t: Learned.Topic) {
        sheet(t.name, "${t.learned} of ${t.facts.size} learned") { d ->
            btn("Ask me about this", Btn.PRIMARY) { d.dismiss(); learn("topic", t.name) }
            for (s in listOf(State.SHAKY, State.LEARNED, State.GROWING, State.NEW)) {
                val some = t.facts.filter { it.state == s }
                if (some.isEmpty()) continue
                label("${name(s)}, ${some.size}", 16f, face = Look.semibold(context)).setPadding(0, dp(16), 0, dp(2))
                // Answers to what hasn't been asked yet stay hidden, so looking here doesn't spoil the question.
                for (f in some.take(MOST)) if (s == State.NEW) label(f.card.front, 14.5f, pal.muted).setPadding(0, dp(5), 0, dp(5)) else fact(f)
                if (some.size > MOST) label("And ${some.size - MOST} more", 14f, pal.muted)
            }
        }
    }

    private companion object {
        val SHOWN = listOf(State.LEARNED, State.GROWING, State.SHAKY, State.NEW)
        const val MOST = 40
    }
}

/** One bar split into counts, with a small gap between the pieces. The counts are written beside it, so it isn't read out. */
internal class Stack(ctx: Context, private val parts: List<Pair<Int, Int>>, private val thick: Int) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    override fun onDraw(c: Canvas) {
        val some = parts.filter { it.first > 0 }
        if (some.isEmpty()) return
        val d = resources.displayMetrics.density
        val gap = 2 * d; val h = thick * d; val least = 6 * d
        val room = width - gap * (some.size - 1)
        val total = some.sumOf { it.first }
        // Even a single fact gets a piece you can see; the rest share what's left.
        val raw = some.map { maxOf(least, room * it.first / total) }
        val fix = room / raw.sum()
        var x = 0f
        for ((i, s) in some.withIndex()) {
            val w = raw[i] * fix
            box.set(x, (height - h) / 2, x + w, (height + h) / 2)
            p.color = s.second
            c.drawRoundRect(box, minOf(4 * d, w / 2), minOf(4 * d, h / 2), p)
            x += w + gap
        }
    }
}
