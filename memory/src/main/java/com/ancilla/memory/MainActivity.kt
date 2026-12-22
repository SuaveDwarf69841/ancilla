package com.ancilla.memory

import android.widget.LinearLayout
import androidx.lifecycle.lifecycleScope
import com.ancilla.seed.Btn
import com.ancilla.seed.Look
import com.ancilla.seed.SeedActivity
import com.ancilla.seed.Seeds
import com.ancilla.seed.Text
import com.ancilla.seed.addField
import com.ancilla.seed.box
import com.ancilla.seed.btn
import com.ancilla.seed.card
import com.ancilla.seed.confirm
import com.ancilla.seed.dp
import com.ancilla.seed.hideKeyboard
import com.ancilla.seed.label
import com.ancilla.seed.lp
import com.ancilla.seed.section
import com.ancilla.seed.sheet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.ancilla.seed.R as S

/** Memory: the living web, a search over it, and a place to add to it. */
class MainActivity : SeedActivity() {
    override val seedId = Seeds.MEMORY
    override val tagline = "What you use stays vivid. The rest slowly compresses, but nothing is ever lost."

    private val mem get() = brain as MemoryBrain
    private lateinit var found: LinearLayout
    private lateinit var web: LinearLayout
    private lateinit var recent: LinearLayout

    override fun buildDomain(col: LinearLayout) {
        val top = col.box()
        lateinit var q: android.widget.EditText
        q = top.addField("Search your memories", S.drawable.i_search, "Search") { text ->
            hideKeyboard()
            lifecycleScope.launch { results(text, withContext(Dispatchers.IO) { mem.query(text, 8) }) { q.setText("") } }
        }
        (q.parent as LinearLayout).background = Look.rounded(Look.p(this).surface, dp(28).toFloat())
        found = col.box()
        web = col.box()
        col.section("Remember something")
        col.card(top = 0) {
            lateinit var e: android.widget.EditText
            e = addField("Something worth keeping", S.drawable.i_plus, "Remember") { t ->
                lifecycleScope.launch { withContext(Dispatchers.IO) { mem.remember("note", t, 0.5, "You") }; e.setText(""); hideKeyboard(); toast("Remembered."); refresh() }
            }
        }
        recent = col.box()
    }

    private fun results(q: String, hits: List<MemoryBrain.Hit>, clear: () -> Unit) {
        found.removeAllViews()
        found.section(if (hits.isEmpty()) "Nothing about \"${Text.clip(q, 24)}\" yet" else "About \"${Text.clip(q, 24)}\"", "Clear") { found.removeAllViews(); clear() }
        for (h in hits) found.memory(h)
    }

    private fun LinearLayout.memory(h: MemoryBrain.Hit) = card(onClick = { read(h) }, pad = 16) {
        label(Text.clip(h.text.replace('\n', ' '), 180), 15.5f)
        label(about(h), 13f, Look.p(context).muted).setPadding(0, dp(6), 0, 0)
    }

    private fun about(h: MemoryBrain.Hit): String =
        (KINDS[h.kind] ?: h.kind).replaceFirstChar { it.uppercase() } + ", " + Text.ago(h.created) + when (h.tier) { 0 -> ""; 1 -> ", fading"; else -> ", compressed" }

    private fun read(h: MemoryBrain.Hit) {
        sheet((KINDS[h.kind] ?: h.kind).replaceFirstChar { it.uppercase() }, about(h).substringAfter(", ").replaceFirstChar { it.uppercase() }) { d ->
            label(h.text, 17f).apply { setPadding(0, dp(10), 0, dp(10)); setTextIsSelectable(true) }
            btn("Forget this", Btn.DANGER, S.drawable.i_trash) {
                d.dismiss()
                confirm("Forget this for good?", "It's removed from the web and the archive. This can't be undone.", "Forget", danger = true) {
                    lifecycleScope.launch { withContext(Dispatchers.IO) { mem.forget(h.id) }; found.removeAllViews(); refresh() }
                }
            }
        }
    }

    override fun onRefreshed() {
        lifecycleScope.launch {
            val (nodes, links) = withContext(Dispatchers.IO) { mem.web(48) }
            val (hot, warm, cold) = withContext(Dispatchers.IO) { mem.tierCounts() }
            web.removeAllViews(); recent.removeAllViews()
            if (nodes.isEmpty()) {
                web.card(top = 14) { label("Your web starts with one memory. Add one below, or just talk to Leaf.", 15f, Look.p(context).muted) }
                return@launch
            }
            web.card(pad = 0, top = 14) {
                addView(MemoryWeb(context, nodes, links) { read(it) }, lp(-1, dp(340)))
                label("${hot + warm + cold} memories: $hot vivid, $warm fading, $cold compressed. Tap a dot to read it.", 13.5f, Look.p(context).muted).setPadding(dp(18), dp(4), dp(18), dp(16))
            }
            recent.section("Newest")
            for (h in nodes.take(5)) recent.memory(h)
        }
    }

    private companion object {
        val KINDS = mapOf("note" to "note", "chat" to "from a conversation", "mood" to "mood", "body" to "from Body", "insight" to "pattern", "journal" to "journal",
            "knowledge" to "from your library", "find" to "field find", "field" to "field find")
    }
}
