package com.ancilla.memory

import android.widget.LinearLayout
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import com.ancilla.seed.SeedActivity
import com.ancilla.seed.Seeds
import com.ancilla.seed.Text
import com.ancilla.seed.button
import com.ancilla.seed.heading
import com.ancilla.seed.input
import com.ancilla.seed.text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : SeedActivity() {
    override val seedId = Seeds.MEMORY
    override val tagline = "Your web of linked memories. Things you use stay vivid; things you don't slowly compress, but are never lost."

    private val mem get() = brain as MemoryBrain
    private lateinit var results: TextView

    override fun buildDomain(col: LinearLayout) {
        col.heading("Remember something")
        val note = col.input("Something worth remembering…", lines = 3)
        col.button("Remember") {
            val t = note.text.toString()
            if (t.isBlank()) return@button
            lifecycleScope.launch {
                withContext(Dispatchers.IO) { mem.remember("note", t, 0.5, "You") }
                note.setText("")
                toast("Remembered.")
                refresh()
            }
        }

        col.heading("Search the web of memories")
        val q = col.input("What are you looking for?")
        col.button("Search") {
            val text = q.text.toString()
            lifecycleScope.launch {
                val hits = withContext(Dispatchers.IO) { mem.query(text, 8) }
                results.text = if (hits.isEmpty()) "Nothing found." else hits.joinToString("\n\n") { h ->
                    val tier = when (h.tier) { 0 -> "hot"; 1 -> "warm"; else -> "was compressed" }
                    "• [${h.kind} · $tier · ${String.format("%.2f", h.score)}] ${Text.clip(h.text, 300)}"
                }
                refresh()
            }
        }
        results = col.text("", 14f)
    }
}
