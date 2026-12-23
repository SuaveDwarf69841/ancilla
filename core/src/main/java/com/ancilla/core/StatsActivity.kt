package com.ancilla.core

import android.graphics.Rect
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import androidx.activity.ComponentActivity
import com.ancilla.seed.Look
import com.ancilla.seed.Seeds
import com.ancilla.seed.Text
import com.ancilla.seed.Track
import com.ancilla.seed.box
import com.ancilla.seed.card
import com.ancilla.seed.dp
import com.ancilla.seed.iconView
import com.ancilla.seed.label
import com.ancilla.seed.lp
import com.ancilla.seed.page
import com.ancilla.seed.section
import com.ancilla.seed.R as S

/** The skill tree: your lifelike stats, what feeds them, and what each level really unlocks. */
class StatsActivity : ComponentActivity() {
    private lateinit var tree: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tree = page("Skill tree", "10 is a beginner and 300 is the very top. A steady year is worth about 290, and missed days are never punished.").box()
    }

    private fun hue(key: String) = when (key) {
        "rest" -> Look.part(this, Seeds.BODY)
        "focus" -> Look.part(this, Seeds.MIND)
        "fieldcraft" -> Look.part(this, Seeds.KNOWLEDGE)
        "craft" -> Look.part(this, Seeds.MEMORY)
        else -> Look.p(this).primary
    }

    override fun onResume() {
        super.onResume()
        val pal = Look.p(this)
        tree.removeAllViews()
        val values = Stats.ALL.map { Stats.value(this, it.key) }
        val cards = ArrayList<View>()
        tree.card(pad = 12, top = 14) {
            addView(SkillTree(context, Stats.ALL.mapIndexed { i, s -> SkillTree.Skill(s.label, values[i], hue(s.key), s.unlocks.map { it.first }) }) { i ->
                // Asking for a screenful below the card's top brings the card itself to the top.
                cards[i].let { it.requestRectangleOnScreen(Rect(0, -dp(12), it.width, resources.displayMetrics.heightPixels - dp(120))) }
            }, lp(-1, -2))
            label("Leaves grow with the number. A filled bud is something you've unlocked.", 13.5f, pal.muted).gravity = Gravity.CENTER
        }
        for ((i, s) in Stats.ALL.withIndex()) {
            val v = values[i]
            val c = hue(s.key)
            tree.card(top = 12) {
                val top = LinearLayout(context).apply { gravity = Gravity.BOTTOM }
                top.label(s.label, 20f, face = Look.semibold(context)).layoutParams = lp(0, -2, 1f)
                top.label("%.0f".format(v), 34f, c, Look.light(context)).apply { layoutParams = lp(-2, -2); includeFontPadding = false }
                addView(top, lp(-1, -2))
                addView(Track(context, c, (v / Stats.TOP).toFloat(), s.unlocks.map { (it.first / Stats.TOP).toFloat() }), lp(-1, dp(28), top = dp(4)))
                label("Grows from ${s.what}.", 13.5f, pal.muted).setPadding(0, dp(2), 0, dp(6))
                for ((at, what) in s.unlocks) {
                    val got = v >= at
                    if (!got && s.unlocks.first { v < it.first }.first != at) continue
                    val r = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(5), 0, dp(5)) }
                    r.addView(context.iconView(if (got) S.drawable.i_check else S.drawable.i_skills, if (got) c else pal.muted), lp(dp(18), dp(18), end = dp(10)))
                    r.label(if (got) what else "At $at: ${if (what.startsWith("Leaf ")) what else what.replaceFirstChar { it.lowercase() }}", 14.5f, if (got) pal.ink else pal.muted).layoutParams = lp(0, -2, 1f)
                    addView(r)
                }
                cards.add(this)
            }
        }
        val dl = Connect.dailyLogStats(this)
        if (dl.isNotEmpty()) {
            tree.section("From Daily Log")
            tree.card(top = 0) {
                for ((k, v) in dl) {
                    label("$k  %.0f".format(v), 14.5f, face = Look.medium(context)).setPadding(0, dp(6), 0, 0)
                    addView(Track(context, pal.primary, (v / Stats.TOP).toFloat()), lp(-1, dp(18)))
                }
            }
        }
        tree.section("Recent gains")
        tree.card(top = 0) {
            val log = Stats.log(this@StatsActivity, 20)
            if (log.isEmpty()) label("None yet. Finish a focus block, review your cards or confirm a field find.", 14.5f, pal.muted)
            for ((ts, stat, what) in log) {
                val r = LinearLayout(context).apply { setPadding(0, dp(6), 0, dp(6)) }
                r.label("$stat ${what.replace("  ", ", ")}", 14.5f).layoutParams = lp(0, -2, 1f, end = dp(8))
                r.label(Text.ago(ts), 13f, pal.muted).layoutParams = lp(-2, -2)
                addView(r)
            }
        }
    }
}
