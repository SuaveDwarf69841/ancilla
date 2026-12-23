package com.ancilla.knowledge

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import com.ancilla.seed.Btn
import com.ancilla.seed.Look
import com.ancilla.seed.SeedRuntime
import com.ancilla.seed.Seeds
import com.ancilla.seed.Track
import com.ancilla.seed.dp
import com.ancilla.seed.feel
import com.ancilla.seed.iconButton
import com.ancilla.seed.label
import com.ancilla.seed.lp
import com.ancilla.seed.makeBtn
import com.ancilla.seed.navRow
import com.ancilla.seed.sheet
import kotlin.math.abs
import com.ancilla.seed.R as S

/**
 * One step of a guide at a time, in words big enough to read from the bench. It shares its place with
 * chat, so "next" by voice and the button here move the same guide. The screen stays on.
 */
class StepsActivity : ComponentActivity() {
    private val kb get() = SeedRuntime.brain(this, Seeds.KNOWLEDGE) as KnowledgeBrain
    private val hue get() = Look.part(this, Seeds.KNOWLEDGE)
    private lateinit var name: String
    private lateinit var steps: List<String>
    private var done = false

    private lateinit var count: TextView
    private lateinit var words: TextView
    private lateinit var page: ScrollView
    private lateinit var track: Track
    private lateinit var back: Button
    private lateinit var next: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        name = intent.getStringExtra(GUIDE)?.takeIf { it in Steps.guides(this) } ?: Steps.at(kb)?.first ?: return finish()
        steps = Steps.load(this, name)
        done = savedInstanceState?.getBoolean("done") ?: false
        if (!done && Steps.at(kb)?.first != name) Steps.go(kb, name, 0)
        title = name
        Look.window(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val pal = Look.p(this)

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(pal.bg) }
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), dp(8), dp(16), 0) }
        head.addView(iconButton(S.drawable.i_close, "Close", pal.ink) { finish() }, lp(dp(48), dp(48)))
        head.label(name, 18f, face = Look.medium(this)).layoutParams = lp(0, -2, 1f, start = dp(4))
        root.addView(head, lp(-1, -2))

        val top = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(8), dp(24), 0) }
        count = top.label("", 15f, hue, Look.semibold(this))
        track = Track(this, hue, 0f)
        top.addView(track, lp(-1, dp(18), top = dp(4)))
        root.addView(top, lp(-1, -2))

        words = TextView(this).apply {
            textSize = 28f; typeface = Look.light(context); setTextColor(pal.ink); setLineSpacing(0f, 1.2f)
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(24), dp(16), dp(24), dp(16))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        page = ScrollView(this).apply { isFillViewport = true; addView(words) }
        val swipe = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onFling(a: MotionEvent?, b: MotionEvent, vx: Float, vy: Float): Boolean {
                if (abs(vx) < abs(vy) * 2 || abs(vx) < dp(400)) return false
                if (vx < 0) forward() else backward()
                return true
            }
        })
        @Suppress("ClickableViewAccessibility") // Swiping only repeats what the two buttons do.
        page.setOnTouchListener { _, e -> swipe.onTouchEvent(e) }
        root.addView(page, lp(-1, 0, 1f))

        // Tall buttons, so a wet or gloved thumb still finds them.
        val foot = LinearLayout(this).apply { setPadding(dp(20), dp(8), dp(20), dp(20)) }
        back = makeBtn(this, "Back", Btn.TONAL, null) { if (done) startOver() else backward() }.apply { minHeight = dp(76); textSize = 18f }
        next = makeBtn(this, "Next", Btn.PRIMARY, null) { if (done) finish() else forward() }.apply { minHeight = dp(76); textSize = 18f }
        foot.addView(back, lp(0, -1, 1f, end = dp(10)))
        foot.addView(next, lp(0, -1, 2f))
        root.addView(foot, lp(-1, -2))
        setContentView(root)
    }

    override fun onResume() { super.onResume(); if (!isFinishing) draw() }
    override fun onSaveInstanceState(outState: Bundle) { super.onSaveInstanceState(outState); outState.putBoolean("done", done) }

    private fun place() = Steps.at(kb)?.takeIf { it.first == name }?.second ?: 0

    private fun forward() {
        if (done) return
        val last = place() == steps.size - 1
        next.feel(done = last)
        if (last) { Steps.finish(kb, name); done = true } else Steps.go(kb, name, place() + 1)
        draw()
    }

    private fun backward() {
        if (done || place() == 0) return
        back.feel(); Steps.go(kb, name, place() - 1); draw()
    }

    private fun startOver() { done = false; Steps.go(kb, name, 0); draw() }

    private fun draw() {
        val i = place()
        count.text = if (done) "All ${steps.size} steps done" else "Step ${i + 1} of ${steps.size}"
        track.value = if (done) 1f else (i + 1f) / steps.size
        words.text = if (done) "That's the last step. Nicely done." else steps[i]
        page.scrollTo(0, 0)
        back.text = if (done) "Start over" else "Back"
        back.isEnabled = done || i > 0; back.alpha = if (back.isEnabled) 1f else 0.45f
        next.text = if (done) "Close" else if (i == steps.size - 1) "Finish" else "Next"
    }

    companion object {
        const val GUIDE = "guide"

        /** Pick a guide, or carry on with the one you're in. */
        fun choose(a: Activity, kb: KnowledgeBrain) = a.sheet("Step-by-step guides", "One step at a time, in big words. You can also ask Leaf to walk you through one, and say \"next\".") { d ->
            val now = Steps.at(kb)
            for (g in Steps.guides(a).sortedBy { it != now?.first }) {
                val n = Steps.load(a, g).size
                navRow(S.drawable.i_project, g, now?.takeIf { it.first == g }?.let { "Carry on at step ${it.second + 1} of $n" } ?: "$n steps", Look.part(a, Seeds.KNOWLEDGE)) {
                    d.dismiss(); a.startActivity(Intent(a, StepsActivity::class.java).putExtra(GUIDE, g))
                }
            }
        }
    }
}
