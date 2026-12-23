package com.ancilla.core

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.ancilla.seed.Ai
import com.ancilla.seed.Btn
import com.ancilla.seed.Bus
import com.ancilla.seed.Look
import com.ancilla.seed.Msg
import com.ancilla.seed.SeedRuntime
import com.ancilla.seed.Seeds
import com.ancilla.seed.Text
import com.ancilla.seed.box
import com.ancilla.seed.btn
import com.ancilla.seed.btnRow
import com.ancilla.seed.card
import com.ancilla.seed.confirm
import com.ancilla.seed.dp
import com.ancilla.seed.label
import com.ancilla.seed.page
import com.ancilla.seed.section
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** How Leaf changed itself this week, the council's last meeting, and every part's journal. */
class GrowthActivity : ComponentActivity() {
    private val core get() = SeedRuntime.brain(this, Seeds.CORE) as CoreBrain
    private lateinit var report: LinearLayout
    private lateinit var checks: LinearLayout
    private lateinit var journals: LinearLayout
    private var text = ""
    private var detailed = false
    private var week: WeekBrief.Week? = null
    private var progress: TextView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pal = Look.p(this)
        val col = page("How Leaf is growing", "Leaf tests each change for a few days and undoes the ones that don't work out.")
        report = col.box()
        col.section("Self-check")
        checks = col.box()
        drawChecks()
        col.section("The last council")
        col.card(top = 0) {
            label(core.store.get("lastCouncil")?.trim() ?: "The council hasn't met yet. The five parts vote overnight while your phone charges.", 14.5f, pal.muted).setTextIsSelectable(true)
        }
        journals = col.box()
        col.btnRow(
            Triple("Read every journal", Btn.TONAL) { showJournals() },
            Triple("Copy all details", Btn.TONAL) { copy(text, "Copied. This one can quote topics from your notes.") },
        )
        col.btn("Reset all growth", Btn.DANGER) {
            confirm("Reset all growth?", "Every part goes back to its original settings, skills and playbook. Your memories and data are kept.", "Reset", danger = true) {
                for (s in Seeds.ALL) Bus.send(core.ctx, s, Msg.RESET)
                for ((k, _) in core.store.withPrefix("trial:")) core.store.delete(k)
                toast("All parts reset.")
            }
        }
    }

    override fun onResume() {
        super.onResume()
        lifecycleScope.launch {
            withContext(Dispatchers.IO) { week = WeekBrief.read(core.ctx, core); text = GrowthReport.build(core.ctx, core) }
            draw()
        }
    }

    /** Setting names are written like "windDownMin" in the report; here they read as words. */
    private fun plain(s: String) = s.replace(Regex("\\b[a-z]+(?:[A-Z][a-z]+)+\\b")) { m -> m.value.replace(Regex("[A-Z]")) { " " + it.value.lowercase() } }

    /** The report is plain text: a line ending in ":" starts a card, "•" lines fill it. */
    private fun draw() {
        val pal = Look.p(this)
        report.removeAllViews()
        if (text.isBlank()) return
        week?.let { if (it.quiet) nothingYet() else brief(WeekBrief.text(it)) }
        if (!Regex("\\([1-9]\\d*\\):").containsMatchIn(text)) return
        // The log repeats the short version in Leaf's own shorthand, so it stays folded until asked for.
        if (!detailed) { report.btn("Show every change in detail", Btn.QUIET) { detailed = true; draw() }; return }
        report.section("In detail")
        for (block in text.trim().split(Regex("\n\\s*\n")).drop(1)) {
            if (block.startsWith("Your feedback") || block.startsWith("Turned down")) continue // already in the short version
            val lines = block.lines().filter { it.isNotBlank() && !it.trim().startsWith("Self-check") && !it.contains(" 0% of ") } // shown in its own card below
            if (lines.isEmpty()) continue
            val headed = lines.first().trim().endsWith(":")
            // Zeros say nothing on their own, so only what really happened gets a card.
            if (lines.first().contains("(0)")) continue
            report.card(top = 10) {
                if (headed) label(lines.first().trim().removeSuffix(":"), 17f, face = Look.semibold(context)).setPadding(0, 0, 0, dp(4))
                for (l in if (headed) lines.drop(1) else lines) {
                    val s = plain(l.trim().removePrefix("•").trim()).replaceFirstChar { it.uppercase() }
                    label(s, 14.5f, pal.muted).apply { setPadding(0, dp(4), 0, dp(4)); setTextIsSelectable(true) }
                }
            }
        }
    }

    /** The week in short. What the card shows is exactly what gets copied or shared. */
    private fun brief(s: String) {
        val pal = Look.p(this)
        report.section("This week in short")
        report.card(top = 0) {
            for ((i, l) in s.lines().withIndex()) when {
                l.isBlank() -> {}
                i == 0 -> label(l, 17f, face = Look.semibold(context)).setPadding(0, 0, 0, dp(4))
                l.endsWith(":") -> label(l.removeSuffix(":"), 14.5f, face = Look.semibold(context)).setPadding(0, dp(10), 0, 0)
                else -> label(l, 14.5f, pal.muted).setPadding(0, dp(4), 0, dp(2))
            }
            btnRow(
                Triple("Copy", Btn.TONAL) { copy(s, "Copied. It stays on your phone unless you paste it somewhere.") },
                Triple("Share", Btn.PRIMARY) {
                    startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, s), "Share Leaf's week"))
                },
            )
            label("Only the words above are copied or shared. Topics and wording from your notes are left out.", 13.5f, pal.muted).setPadding(0, dp(10), 0, 0)
        }
    }

    private fun copy(s: String, said: String) {
        getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Leaf's week", s))
        toast(said)
    }

    /** The same sample questions after every update, so you can see whether Leaf got better or worse. */
    private fun drawChecks(note: String? = null) {
        val pal = Look.p(this)
        checks.removeAllViews()
        checks.card(top = 0) {
            val rs = SelfCheck.last(core)
            if (rs.isEmpty()) label("Leaf answers the same sample questions after each update, to see if it got better or worse. It runs overnight.", 14.5f, pal.muted)
            else {
                label("${rs.count { it.pass }} of ${rs.size} passed", 20f, face = Look.light(context))
                for (r in rs.sortedBy { it.pass }) {
                    label((if (r.pass) "Passed: " else "Failed: ") + r.id.replace('-', ' ').replace('_', ' '), 14.5f, if (r.pass) pal.muted else pal.ink, if (r.pass) Look.regular(context) else Look.medium(context)).setPadding(0, dp(6), 0, 0)
                    if (!r.pass) label(r.why.replaceFirstChar { it.uppercase() }, 13.5f, pal.muted)
                }
            }
            when {
                note != null -> progress = label(note, 14.5f, pal.primary, Look.medium(context)).apply { setPadding(0, dp(12), 0, 0) }
                !Ai.canThink(context) -> label("It needs a thinking model. Load one in Settings.", 14.5f, pal.muted).setPadding(0, dp(12), 0, 0)
                else -> btn("Run it now", Btn.TONAL) { runChecks() }
            }
        }
    }

    private fun runChecks() {
        drawChecks("Starting. This takes a few minutes; keep this screen open.")
        lifecycleScope.launch {
            val problem = try {
                withContext(Dispatchers.IO) { SelfCheck.run(core.ctx, core) { i, n -> runOnUiThread { progress?.text = "Question $i of $n. Keep this screen open." } } }
                null
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { e.message ?: "unknown problem" }
            progress = null
            drawChecks()
            if (problem != null) toast("The self-check stopped: $problem")
        }
    }

    private fun nothingYet() {
        report.card(top = 10) {
            label("No changes yet", 20f, face = Look.light(context))
            label("When Leaf tries something new about itself, you'll see here what it tried and whether it helped. Tapping Helpful or Not helpful on its replies teaches it fastest.", 14.5f, Look.p(context).muted).setPadding(0, dp(4), 0, 0)
        }
    }

    private fun showJournals() {
        lifecycleScope.launch {
            val all = Seeds.ALL.map { id ->
                async { id to Bus.request(core.ctx, id, Msg.JOURNAL, JSONObject().put("limit", 60), 6_000) }
            }.awaitAll().flatMap { (id, r) ->
                val arr = r?.optJSONArray("entries")
                (0 until (arr?.length() ?: 0)).mapNotNull { i -> arr!!.optJSONObject(i)?.let { Triple(it.optLong("ts"), id, it.optString("text")) } }
            }.sortedByDescending { it.first }.take(120)
            journals.removeAllViews()
            journals.section("Every part's journal")
            journals.card(top = 0) {
                if (all.isEmpty()) label("Nothing written yet.", 14.5f, Look.p(context).muted)
                for ((ts, id, t) in all) {
                    label("${Seeds.name(id)}, ${Text.stamp(ts)}", 13f, Look.part(context, id), Look.semibold(context)).setPadding(0, dp(10), 0, 0)
                    label(t, 14.5f).setTextIsSelectable(true)
                }
            }
        }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}
