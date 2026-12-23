package com.ancilla.seed

import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The screen of one part: its title and hue, a way to wake it, its own content via
 * buildDomain(), and, folded away at the bottom, how it has been growing.
 */
abstract class SeedActivity : ComponentActivity() {
    protected lateinit var col: LinearLayout
    private var growth: LinearLayout? = null
    private var growthOpen = false
    private var startBox: View? = null

    /** The big title at the top of the screen. */
    open val screenTitle: String get() = brain.displayName

    /** Which of the five parts this screen belongs to. */
    abstract val seedId: String

    protected val brain: SeedBrain get() = SeedRuntime.brain(this, seedId)
    protected val hue: Int get() = Look.part(this, seedId)

    abstract val tagline: String
    abstract fun buildDomain(col: LinearLayout)

    /** Override to ask for permissions first; call startSeed() when ready. */
    open fun onStartPressed() = startSeed()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildScreen()
    }

    /** The whole screen. The home screen replaces this; the parts share it. */
    protected open fun buildScreen() {
        col = page(screenTitle, tagline, hue)
        startBox = col.card(Look.tint(this, hue), top = 14) {
            label("${brain.displayName} isn't awake yet", 17f, face = Look.semibold(context))
            label("Wake it and it starts learning, within the limits you set.", 14.5f, Look.p(context).muted)
            btn("Wake ${brain.displayName}", Btn.PRIMARY) { onStartPressed() }
        }.apply { visibility = View.GONE } // shown only once we know the part is asleep
        buildDomain(col)
        col.divider()
        col.card(pad = 8, top = 16) {
            navRow(R.drawable.i_growth, "How ${brain.displayName} is growing", "Its skills, playbook and journal", hue, arrow = false) {
                growthOpen = !growthOpen
                growth?.visibility = if (growthOpen) View.VISIBLE else View.GONE
            }
            growth = box().apply { visibility = View.GONE; setPadding(dp(10), dp(4), dp(10), dp(10)) }
        }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    protected fun startSeed() {
        SeedRuntime.start(this)
        toast("${brain.displayName} is awake.")
        refresh()
    }

    protected fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    open fun refresh() {
        lifecycleScope.launch {
            // The part's own screen first; the growth details at the bottom can follow.
            val awake = withContext(Dispatchers.IO) { SeedRuntime.isStarted(this@SeedActivity) }
            startBox?.visibility = if (awake) View.GONE else View.VISIBLE
            onRefreshed()
            class State(val started: Boolean, val fit: Double, val lines: List<Pair<String, String>>)
            val st = withContext(Dispatchers.IO) {
                val b = brain
                val fit = try { b.fitness() } catch (e: Exception) { 0.5 }
                State(SeedRuntime.isStarted(this@SeedActivity), fit, growthLines(b))
            }
            growth?.apply {
                removeAllViews()
                if (st.started) {
                    label("Doing its job ${(st.fit * 100).toInt()}% well", 14f, Look.p(context).muted)
                    addView(Track(context, hue, st.fit.toFloat()), lp(-1, dp(20), top = dp(4)))
                }
                for ((head, body) in st.lines) {
                    label(head, 14.5f, face = Look.semibold(context)).setPadding(0, dp(14), 0, dp(2))
                    label(body, 13.5f, Look.p(context).muted).setTextIsSelectable(true)
                }
            }
        }
    }

    /** Called on the main thread each time the screen should show fresh facts. */
    open fun onRefreshed() {}

    private fun growthLines(b: SeedBrain): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        val summary = try { b.summary() } catch (e: Exception) { "" }
        if (summary.isNotBlank()) out.add("Now" to "$summary\nVersion ${b.genome.version()}, last checked ${Text.ago(b.store.getLong("lastTick"))}.")
        val book = try { Playbook.lines(b) } catch (e: Exception) { emptyList() }
        if (book.isNotEmpty()) out.add("Playbook" to book.joinToString("\n") { "•  $it" })
        val skills = b.skills.list().filter { it.type != "playbook" }
        if (skills.isNotEmpty()) out.add("Skills" to skills.joinToString("\n") { s ->
            "•  " + s.id + (if (!s.builtin) ", grown" else "") + (if (s.uses > 0) ", used ${s.uses} times, helped ${s.useful}" else "")
        })
        val journal = b.store.journalList(30)
        out.add("Journal" to if (journal.isEmpty()) "Nothing yet. What this part does and changes is written here."
            else journal.joinToString("\n") { (ts, t) -> "${Text.stamp(ts)}  $t" })
        return out
    }

}
