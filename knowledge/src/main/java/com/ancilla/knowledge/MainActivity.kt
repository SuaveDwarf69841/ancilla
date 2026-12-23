package com.ancilla.knowledge

import android.app.Activity
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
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
import com.ancilla.seed.dp
import com.ancilla.seed.hideKeyboard
import com.ancilla.seed.label
import com.ancilla.seed.navRow
import com.ancilla.seed.say
import com.ancilla.seed.section
import com.ancilla.seed.sheet
import com.ancilla.seed.toggle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.ancilla.seed.R as S

/** Pick any number of things from a list, then act on them. */
internal fun Activity.pickMany(title: String, sub: String, names: List<String>, action: String, then: (List<String>) -> Unit) {
    if (names.isEmpty()) return
    val picked = LinkedHashSet<String>()
    sheet(title, sub) { d ->
        for (n in names) toggle(n, "", false) { if (it) picked.add(n) else picked.remove(n) }
        btn(action, Btn.PRIMARY) { d.dismiss(); if (picked.isNotEmpty()) then(picked.toList()) }
    }
}

/** The library: everything Leaf can look up without the internet. */
class MainActivity : SeedActivity() {
    override val seedId = Seeds.KNOWLEDGE
    override val screenTitle = "Library"
    override val tagline = "Your own offline shelf. Leaf looks here when it answers you."

    private val kb get() = brain as KnowledgeBrain
    private lateinit var found: LinearLayout
    private lateinit var shelf: LinearLayout
    private lateinit var follow: LinearLayout
    private lateinit var status: TextView

    private val pick = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) add("Adding ${uris.size} file${if (uris.size == 1) "" else "s"}…") { uris.map { kb.importFile(it) } }
    }

    private fun add(doing: String, work: () -> List<String>) {
        status.say(doing)
        lifecycleScope.launch {
            status.say(withContext(Dispatchers.IO) { try { work().joinToString("\n") } catch (e: Exception) { "That didn't work: ${e.message}" } })
            refresh()
        }
    }

    override fun buildDomain(col: LinearLayout) {
        val top = col.box()
        val q = top.addField("Search the library", S.drawable.i_search, "Search") { text ->
            hideKeyboard()
            lifecycleScope.launch {
                val hits = withContext(Dispatchers.IO) { kb.search(text, 5) }
                found.removeAllViews()
                found.section(if (hits.isEmpty()) "Nothing on \"${Text.clip(text, 24)}\"" else "On \"${Text.clip(text, 24)}\"", "Clear") { found.removeAllViews() }
                for (h in hits) found.card {
                    label(h.title, 14f, hue, Look.semibold(context))
                    label(h.text.trim(), 15f).apply { setPadding(0, dp(4), 0, 0); setTextIsSelectable(true); setLineSpacing(0f, 1.25f) }
                }
            }
        }
        (q.parent as LinearLayout).background = Look.rounded(Look.p(this).surface, dp(28).toFloat())
        found = col.box()
        col.card(pad = 8, top = 14) {
            navRow(S.drawable.i_file, "Add your own files", "Text, Markdown or saved web pages", hue) { pick.launch(arrayOf("text/*", "application/xhtml+xml", "application/octet-stream")) }
            navRow(S.drawable.i_library, "Add starter guides", "Rocks, calisthenics, sleep, business, silversmithing, verses", hue) {
                pickMany("Starter guides", "Written for you and stored on the phone.", Packs.packs(this@MainActivity), "Add to library") { names -> add("Adding…") { names.map { Packs.addPack(this@MainActivity, kb, it) } } }
            }
            follow = box()
            navRow(S.drawable.i_learn, "Learn from it", "Short lessons, cards and projects", hue) { startActivity(android.content.Intent(this@MainActivity, LearnActivity::class.java)) }
        }
        status = col.box().label("", 14f, Look.p(this).muted).apply { visibility = android.view.View.GONE; setPadding(dp(4), dp(10), dp(4), 0) }
        shelf = col.box()
    }

    override fun onRefreshed() {
        lifecycleScope.launch {
            val (n, docs) = withContext(Dispatchers.IO) { kb.docCount() to kb.recentDocs(30) }
            follow.removeAllViews()
            follow.navRow(S.drawable.i_project, "Step-by-step guides", Steps.at(kb)?.let { (g, i) -> "$g, step ${i + 1}" } ?: "Follow one at the bench, a step at a time", hue) { StepsActivity.choose(this@MainActivity, kb) }
            shelf.removeAllViews()
            shelf.section(if (n == 0L) "On the shelf" else "On the shelf, $n")
            if (docs.isEmpty()) shelf.card(top = 0) { label("Empty so far. The starter guides are a quick way to begin.", 14.5f, Look.p(context).muted) }
            else shelf.card(pad = 8, top = 0) {
                for (t in docs.distinct()) navRow(S.drawable.i_library, t, "", hue) { startActivity(android.content.Intent(this@MainActivity, LearnActivity::class.java).putExtra("guide", t)) }
            }
        }
    }
}
