package com.ancilla.core

import android.os.Bundle
import android.widget.TextView
import androidx.activity.ComponentActivity
import com.ancilla.seed.Text
import com.ancilla.seed.heading
import com.ancilla.seed.page
import com.ancilla.seed.text

/** The skill tree: your lifelike stats, what feeds them, and what each level really unlocks. */
class StatsActivity : ComponentActivity() {
    private lateinit var tree: TextView
    private lateinit var gains: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Skill tree"
        val col = page()
        col.text("Skill tree", 26f, true)
        col.text(
            "Real-world scales: 10 is a beginner, 300 is the very top. A full year of steady effort is worth about 290 points. " +
                "Points only come from real, checked actions. Gains slow as you improve, and unused skills fade slowly, like detraining. " +
                "Missed days are never punished.", 13f
        )
        tree = col.text("", 13f).apply { typeface = android.graphics.Typeface.MONOSPACE }
        col.heading("Recent gains")
        gains = col.text("", 13f)
    }

    override fun onResume() {
        super.onResume()
        tree.text = Stats.tree(this, Connect.dailyLogStats(this))
        val log = Stats.log(this, 30)
        gains.text = if (log.isEmpty()) "None yet. Finish a focus block, review your cards, or confirm a field find." else
            log.joinToString("\n") { "${Text.stamp(it.first)}  ${it.second}  ${it.third}" }
    }
}
