package com.ancilla.core

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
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
    private lateinit var journals: LinearLayout
    private var text = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pal = Look.p(this)
        val col = page("How Leaf is growing", "Leaf tests each change for a few days and keeps it only if it clearly helps.")
        report = col.box()
        col.section("The last council")
        col.card(top = 0) {
            label(core.store.get("lastCouncil")?.trim() ?: "The council hasn't met yet. The five parts vote overnight while your phone charges.", 14.5f, pal.muted).setTextIsSelectable(true)
        }
        journals = col.box()
        col.btnRow(
            Triple("Read every journal", Btn.TONAL) { showJournals() },
            Triple("Copy report", Btn.TONAL) {
                getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Leaf growth report", text))
                toast("Copied. It stays on your phone unless you paste it somewhere.")
            },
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
        lifecycleScope.launch { text = withContext(Dispatchers.IO) { GrowthReport.build(this@GrowthActivity, core) }; draw() }
    }

    /** The report is plain text: a line ending in ":" starts a card, "•" lines fill it. */
    private fun draw() {
        val pal = Look.p(this)
        report.removeAllViews()
        for (block in text.trim().split(Regex("\n\\s*\n")).drop(1)) {
            val lines = block.lines().filter { it.isNotBlank() }
            if (lines.isEmpty()) continue
            val headed = lines.first().trim().endsWith(":")
            report.card(top = 10) {
                if (headed) label(lines.first().trim().removeSuffix(":"), 17f, face = Look.semibold(context)).setPadding(0, 0, 0, dp(4))
                for (l in if (headed) lines.drop(1) else lines) {
                    val s = l.trim().removePrefix("•").trim().replaceFirstChar { it.uppercase() }
                    label(s, 14.5f, pal.muted).apply { setPadding(0, dp(4), 0, dp(4)); setTextIsSelectable(true) }
                }
            }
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
