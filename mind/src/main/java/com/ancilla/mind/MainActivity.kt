package com.ancilla.mind

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import com.ancilla.seed.SeedActivity
import com.ancilla.seed.Seeds
import com.ancilla.seed.SeedRuntime
import com.ancilla.seed.Text
import com.ancilla.seed.button
import com.ancilla.seed.heading
import com.ancilla.seed.input
import com.ancilla.seed.row
import com.ancilla.seed.rowButton
import com.ancilla.seed.text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : SeedActivity() {
    override val seedId = Seeds.MIND
    override val tagline = "Your moods, curiosities and habits — and the patterns between them and your body."

    private val mind get() = brain as MindBrain
    private lateinit var moodWord: EditText
    private lateinit var senses: TextView
    private lateinit var insights: TextView

    private val askLocation = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        startSeed()
        if (Senses.hasLocation(this) && !Senses.hasBackgroundLocation(this)) {
            toast("Next: choose 'Allow all the time' so Mind can notice where you go while closed.")
            askBackground.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        }
    }

    private val askBackground = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        SeedRuntime.tickNow(this)
        refresh()
    }

    override fun onStartPressed() {
        askLocation.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION))
    }

    override fun buildDomain(col: LinearLayout) {
        col.heading("How are you feeling?")
        moodWord = col.input("One word (optional)")
        val r = col.row()
        for (i in 1..5) {
            r.rowButton(listOf("😞", "🙁", "😐", "🙂", "😄")[i - 1]) { saveMood(i) }
        }

        col.heading("Note a thought or curiosity")
        val note = col.input("Start with 'Remember' or include 'important' to protect it forever.", lines = 3)
        col.button("Save note") {
            val t = note.text.toString().trim()
            if (t.isEmpty()) return@button
            lifecycleScope.launch {
                withContext(Dispatchers.IO) { mind.addNote(t) }
                note.setText("")
                toast("Saved.")
                refresh()
            }
        }

        col.heading("Patterns Mind has noticed")
        insights = col.text("", 14f)

        col.heading("Senses")
        senses = col.text("", 13f)
        col.button("Allow usage access (screen & social time)") {
            startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
        }
        col.button("Location: allow 'all the time'") {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }
    }

    private fun saveMood(score: Int) {
        val w = moodWord.text.toString().trim()
        lifecycleScope.launch {
            withContext(Dispatchers.IO) { mind.logMood(score, w) }
            moodWord.setText("")
            toast("Mood saved.")
            refresh()
        }
    }

    override fun onRefreshed() {
        lifecycleScope.launch {
            val list = withContext(Dispatchers.IO) { mind.recentInsights(10) }
            insights.text = if (list.isEmpty()) "None yet. Patterns need at least a week of data." else
                list.joinToString("\n\n") { (ts, t) -> "${Text.stamp(ts)} — $t" }
            senses.text = listOf(
                "Location: " + when {
                    Senses.hasBackgroundLocation(this@MainActivity) -> "all the time ✓"
                    Senses.hasLocation(this@MainActivity) -> "only while open"
                    else -> "off"
                },
                "Usage access: " + if (Senses.hasUsageAccess(this@MainActivity)) "on ✓" else "off",
            ).joinToString("\n")
        }
    }
}
