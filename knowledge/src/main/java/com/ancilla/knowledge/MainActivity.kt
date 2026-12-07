package com.ancilla.knowledge

import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import com.ancilla.seed.SeedActivity
import com.ancilla.seed.Seeds
import com.ancilla.seed.button
import com.ancilla.seed.heading
import com.ancilla.seed.input
import com.ancilla.seed.text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : SeedActivity() {
    override val seedId = Seeds.KNOWLEDGE
    override val tagline = "Your offline library. Import articles, notes and saved web pages; Core uses them to answer you."

    private val kb get() = brain as KnowledgeBrain
    private lateinit var results: TextView
    private lateinit var importStatus: TextView

    private val pick = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@registerForActivityResult
        importStatus.text = "Importing ${uris.size} file(s)…"
        lifecycleScope.launch {
            val msgs = withContext(Dispatchers.IO) {
                uris.map { u -> try { kb.importFile(u) } catch (e: Exception) { "Failed: ${e.message}" } }
            }
            importStatus.text = msgs.joinToString("\n")
            refresh()
        }
    }

    override fun buildDomain(col: LinearLayout) {
        col.button("Open Learn: cards, paths, teach-back, projects") {
            startActivity(android.content.Intent(this, LearnActivity::class.java))
        }
        col.heading("Add to the library")
        col.text(
            "Import .txt, .md or .html files. To add a Wikipedia article or web page, open it in your browser, " +
                "use Share → Save/Download as a page or file, then import it here.",
            13f
        )
        col.button("Import files") {
            pick.launch(arrayOf("text/*", "application/xhtml+xml", "application/octet-stream"))
        }
        col.button("Add starter knowledge") {
            chooseAndAdd("Starter knowledge", Packs.packs(this), { Packs.addPack(this, kb, it) }) { importStatus.text = it; refresh() }
        }
        importStatus = col.text("", 13f)

        col.heading("Search the library")
        val q = col.input("Search…")
        col.button("Search") {
            val text = q.text.toString()
            lifecycleScope.launch {
                val hits = withContext(Dispatchers.IO) { kb.search(text, 5) }
                results.text = if (hits.isEmpty()) "Nothing found." else
                    hits.joinToString("\n\n") { "• ${it.title}\n${it.text}" }
            }
        }
        results = col.text("", 14f)
    }

    private fun chooseAndAdd(title: String, names: List<String>, add: (String) -> String, done: (String) -> Unit) {
        if (names.isEmpty()) return
        val picked = BooleanArray(names.size)
        android.app.AlertDialog.Builder(this)
            .setTitle(title)
            .setMultiChoiceItems(names.toTypedArray(), picked) { _, i, on -> picked[i] = on }
            .setPositiveButton("Add") { _, _ ->
                val chosen = names.filterIndexed { i, _ -> picked[i] }
                if (chosen.isEmpty()) return@setPositiveButton
                lifecycleScope.launch {
                    val msgs = withContext(Dispatchers.IO) { chosen.map { n -> try { add(n) } catch (e: Exception) { "Failed: ${e.message}" } } }
                    done(msgs.joinToString("\n"))
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
