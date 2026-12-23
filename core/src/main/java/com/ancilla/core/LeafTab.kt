package com.ancilla.core

import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.ancilla.seed.LeafPresence
import com.ancilla.seed.Look
import com.ancilla.seed.Policy
import com.ancilla.seed.SectionColumn
import com.ancilla.seed.Seeds
import com.ancilla.seed.Seen
import com.ancilla.seed.Track
import com.ancilla.seed.asButton
import com.ancilla.seed.box
import com.ancilla.seed.card
import com.ancilla.seed.dp
import com.ancilla.seed.iconView
import com.ancilla.seed.label
import com.ancilla.seed.lp
import com.ancilla.seed.navRow
import com.ancilla.seed.toggle
import com.ancilla.seed.R as S

/** Leaf itself: how each of its five parts is doing, how it is growing, and what you allow. */
class LeafTab(private val a: MainActivity) : Tab {
    private val pal = Look.p(a)
    private val presence = LeafPresence(a)
    private val line: TextView
    private val body: LinearLayout
    override val view: ScrollView

    init {
        val col = SectionColumn(a).apply { setPadding(a.dp(16), a.dp(20), a.dp(16), a.dp(28)) }
        col.addView(presence, lp(a.dp(292), a.dp(292)).apply { gravity = Gravity.CENTER_HORIZONTAL })
        presence.contentDescription = "Leaf's five parts. The list below opens each one."
        presence.onPart = { a.openSeed(it) }
        line = col.label("", 16f, pal.muted).apply { gravity = Gravity.CENTER; setPadding(a.dp(16), a.dp(12), a.dp(16), a.dp(4)) }
        body = col.box()
        view = ScrollView(a).apply { isVerticalScrollBarEnabled = false; addView(col) }
    }

    override fun render(s: Snapshot) {
        for (id in Seeds.ALL) presence.setHealth(id, if (s.started) s.fitness(id) else 0.0)
        presence.mood = if (s.paused || !s.started) LeafPresence.Mood.ASLEEP else LeafPresence.Mood.IDLE
        val trials = a.core.store.withPrefix("trial:").size
        line.text = when {
            !s.started -> "Asleep. Wake it from Today."
            s.paused -> "Paused."
            trials > 0 -> "Five parts, one mind. Trying out $trials change${if (trials == 1) "" else "s"} right now."
            else -> "Five parts, one mind. The longer the leaf, the better that part is doing."
        }
        body.removeAllViews()
        body.card(pad = 8, top = 14) { for (id in LeafPresence.ORDER) part(id, s) }
        body.card(pad = 8, top = 14) {
            navRow(S.drawable.i_growth, "How Leaf is growing", "What it tried, kept and undid this week") { a.open(GrowthActivity::class.java) }
            navRow(S.drawable.i_eye, "What Leaf saw today", Seen.today(a).size.let { if (it == 0) "Nothing yet" else "$it readings, all kept on this phone" }) { a.open(SettingsActivity::class.java, "seen") }
            navRow(S.drawable.i_apps, "Your apps", AppsPage.summary(a)) { a.open(SettingsActivity::class.java, "apps") }
            navRow(S.drawable.i_settings, "Settings", "Models, voice, limits, permissions and backup") { a.open(SettingsActivity::class.java) }
        }
        body.card(top = 14, pad = 14) {
            toggle("Pause Leaf", "No reading and no nudges until you turn it back on.", s.paused) { Policy.setPaused(a, it); if (it) Voice.stop(); LeafWidget.refresh(a); a.refresh() }
        }
        body.addView(LinearLayout(a).apply {
            gravity = Gravity.CENTER; setPadding(0, a.dp(20), 0, 0)
            addView(a.iconView(S.drawable.i_shield, pal.muted), lp(a.dp(16), a.dp(16), end = a.dp(8)))
            label("Leaf has no internet access. Nothing leaves this phone.", 13f, pal.muted).layoutParams = lp(-2, -2)
        })
    }

    private fun LinearLayout.part(id: String, s: Snapshot) {
        val hue = Look.part(a, id)
        val fit = if (s.started) s.fitness(id) else 0.0
        val row = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(a.dp(12), a.dp(10), a.dp(12), a.dp(8))
            background = Look.pressable(a, android.graphics.Color.TRANSPARENT, a.dp(16).toFloat())
            setOnClickListener { a.openSeed(id) }; asButton()
            contentDescription = "${Seeds.name(id)}, doing its job ${(fit * 100).toInt()} percent well"
        }
        val top = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS }
        top.label(Seeds.name(id), 16f, hue, Look.semibold(a)).layoutParams = lp(0, -2, 1f)
        top.label(WHAT.getValue(id), 13f, pal.muted).layoutParams = lp(-2, -2)
        row.addView(top)
        row.addView(Track(a, hue, fit.toFloat()), lp(-1, a.dp(18), top = a.dp(4)))
        addView(row, lp(-1, -2))
    }

    private companion object {
        val WHAT = mapOf(
            Seeds.CORE to "Talks with you, keeps the rules", Seeds.KNOWLEDGE to "Library and learning", Seeds.BODY to "Sleep, movement, heart",
            Seeds.MIND to "Mood, focus, patterns", Seeds.MEMORY to "Remembers and links",
        )
    }
}
