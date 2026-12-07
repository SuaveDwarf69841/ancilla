package com.ancilla.seed

import android.os.Bundle
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The screen every seed shares: a Start button, the seed's state (genome version,
 * fitness, skills) and its journal. Each app adds its own section via buildDomain().
 */
abstract class SeedActivity : ComponentActivity() {
    protected lateinit var col: LinearLayout
    private lateinit var statusView: TextView
    private lateinit var journalView: TextView
    private lateinit var startButton: android.widget.Button

    /** The big title at the top of the screen. */
    open val screenTitle: String get() = brain.displayName
    /** A small line above the title. */
    open val overline: String get() = "LEAF  ·  ${brain.displayName.uppercase()}"

    /** Which of the five parts this screen belongs to. */
    abstract val seedId: String

    protected val brain: SeedBrain get() = SeedRuntime.brain(this, seedId)

    abstract val tagline: String
    abstract fun buildDomain(col: LinearLayout)

    /** Override to ask for permissions first; call startSeed() when ready. */
    open fun onStartPressed() = startSeed()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        col = page()
        col.text(overline, 11f).apply { letterSpacing = 0.12f; typeface = Look.MEDIUM }
        col.text(screenTitle, 30f, true)
        title = screenTitle
        col.text(tagline, 13f)
        startButton = col.button(if (seedId == Seeds.CORE) "Start Leaf" else "Start ${brain.displayName}") { onStartPressed() }
        buildDomain(col)
        col.divider()
        col.heading("How it's growing")
        statusView = col.text("", 13f)
        col.heading("Journal")
        col.text("What this part has done and how it has changed.", 13f)
        journalView = col.text("", 13f)
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    protected fun startSeed() {
        SeedRuntime.start(this)
        toast("${brain.displayName} is growing.")
        refresh()
    }

    protected fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    open fun refresh() {
        lifecycleScope.launch {
            val (status, journal) = withContext(Dispatchers.IO) { statusText() to journalText() }
            statusView.text = status
            journalView.text = journal
            startButton.visibility = if (SeedRuntime.isStarted(this@SeedActivity)) android.view.View.GONE else android.view.View.VISIBLE
            onRefreshed()
        }
    }

    /** Called on the main thread after the shared status refreshes. */
    open fun onRefreshed() {}

    private fun statusText(): String {
        val b = brain
        if (!SeedRuntime.isStarted(this)) return "Not started yet. Tap Start."
        val sb = StringBuilder()
        sb.append("Growing. Version ${b.genome.version()}, doing its job ")
            .append(String.format("%.0f%%", 100 * (try { b.fitness() } catch (e: Exception) { 0.5 })))
            .append(" well. Last checked ").append(Text.ago(b.store.getLong("lastTick"))).append(".")
        val summary = try { b.summary() } catch (e: Exception) { "" }
        if (summary.isNotBlank()) sb.append("\n\n").append(summary)
        val skills = b.skills.list()
        if (skills.isNotEmpty()) {
            sb.append("\n\nSkills")
            for (s in skills) {
                sb.append("\n • ").append(s.id)
                if (!s.builtin) sb.append("  (grown)")
                if (s.uses > 0) sb.append("  — used ${s.uses}×, helped ${s.useful}×")
            }
        }
        return sb.toString()
    }

    private fun journalText(): String {
        val entries = brain.store.journalList(30)
        if (entries.isEmpty()) return "(empty)"
        return entries.joinToString("\n") { (ts, t) -> "${Text.stamp(ts)}  $t" }
    }
}
