package com.ancilla.core

import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.ancilla.seed.Btn
import com.ancilla.seed.Bus
import com.ancilla.seed.Look
import com.ancilla.seed.Msg
import com.ancilla.seed.SeedRuntime
import com.ancilla.seed.Seeds
import com.ancilla.seed.Text
import com.ancilla.seed.addField
import com.ancilla.seed.box
import com.ancilla.seed.btn
import com.ancilla.seed.card
import com.ancilla.seed.chip
import com.ancilla.seed.dp
import com.ancilla.seed.flow
import com.ancilla.seed.hideKeyboard
import com.ancilla.seed.label
import com.ancilla.seed.navRow
import com.ancilla.seed.page
import com.ancilla.seed.section
import com.ancilla.seed.sheet
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import com.ancilla.seed.R as S

/** One search over everything Leaf holds: its pages, goals, lists, people, memories and library. */
class SearchActivity : ComponentActivity() {
    private val core get() = SeedRuntime.brain(this, Seeds.CORE) as CoreBrain
    private lateinit var field: EditText
    private lateinit var near: LinearLayout
    private lateinit var far: LinearLayout
    private var looking: Job? = null
    private var fresh = false

    private class Row(val name: String, val sub: String, val cls: String, val section: String? = null, val id: Long = 0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val col = page("Find", "Look through everything Leaf holds at once.")
        field = col.addField("Pages, goals, lists, memories", S.drawable.i_search, "Search") { hideKeyboard(); keep(); look(0) }
        (field.parent as LinearLayout).background = Look.rounded(Look.p(this).surface, dp(28).toFloat())
        near = col.box(); far = col.box()
        field.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) = look(350)
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
        })
        fresh = savedInstanceState == null
        if (fresh) field.requestFocus()
    }

    /** The keyboard comes up by itself the first time only. Asking any earlier than this is ignored, and the first letter typed can land out of place. */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus || !fresh) return
        fresh = false
        field.post { getSystemService(InputMethodManager::class.java).showSoftInput(field, 0) }
    }

    // Something opened from here may have been changed or deleted.
    override fun onResume() { super.onResume(); look(0) }

    /** Core's own things show at once. Memory and Library follow when the typing pauses for [wait]. */
    private fun look(wait: Long) {
        val q = field.text.toString().trim()
        looking?.cancel()
        val found = nearby(q)
        if (q.length < 3) { far.removeAllViews(); return }
        looking = lifecycleScope.launch {
            delay(wait)
            // "look" tells both parts this is someone browsing, not a question to learn from.
            val ask = JSONObject().put("text", q).put("look", true)
            val m = async { Bus.request(core.ctx, Seeds.MEMORY, Msg.QUERY, JSONObject(ask.toString()).put("k", 8), 6_000) }
            val k = async { Bus.request(core.ctx, Seeds.KNOWLEDGE, Msg.QUERY, JSONObject(ask.toString()).put("k", 4), 6_000) }
            draw(q, found, rows(m.await()), rows(k.await()))
        }
    }

    private fun rows(r: JSONObject?): List<JSONObject> = r?.optJSONArray("results")?.let { a -> (0 until a.length()).map { a.getJSONObject(it) } } ?: emptyList()

    private fun nearby(q: String): Boolean {
        near.removeAllViews()
        if (q.isEmpty()) { recents(); return false }
        var any = false
        fun group(title: String, icon: Int, rows: List<Row>) {
            if (rows.isEmpty()) return
            any = true
            near.section(title)
            near.card(pad = 8, top = 0) { for (r in rows) navRow(icon, r.name, r.sub) { open(r.cls, r.section, r.id) } }
        }
        val goals = (core.db.goals() + core.db.goals("done").takeLast(200).reversed()).filter { Find.match(q, it.title) }.take(6)
        group("Goals and steps", S.drawable.i_goals, goals.map { Row(it.title, if (it.status == "done") "Done" else if (it.parent == null) "Goal" else "Step", GuideActivity::class.java.name, id = if (it.status == "open") it.id else 0) })
        val store = core.store
        val items = Lists.names(store).flatMap { n -> (if (Find.match(q, n)) listOf<Lists.Entry?>(null) else emptyList()).plus(Lists.entries(store, n).filter { Find.match(q, it.item) }).map { n to it } }.take(6)
        group("Lists", S.drawable.i_note, items.map { (n, e) -> Row(e?.item ?: cap(n), if (e == null) "List" else cap(n) + if (e.ticked) ", ticked off" else "", ListsActivity::class.java.name, n) })
        group("People", S.drawable.i_people, core.db.people().filter { Find.match(q, "${it.name} ${it.note}") }.take(4).map { Row(it.name, it.note, GuideActivity::class.java.name, "people", it.id) })
        group("Decisions", S.drawable.i_decide, core.db.decisions().filter { Find.match(q, "${it.asked} ${it.chose}") }.take(4).map { Row(Text.clip(it.asked.replace('\n', ' '), 90), if (it.open) "Still deciding" else "You chose: ${it.chose}", GuideActivity::class.java.name, "decide", it.id) })
        group("Pages", S.drawable.i_leaf, Find.pages(q).map { Row(it.name, "", it.cls, it.section) })
        return any
    }

    private fun draw(q: String, found: Boolean, memories: List<JSONObject>, passages: List<JSONObject>) {
        far.removeAllViews()
        fun talk(m: JSONObject) = Find.talk(m.optString("kind"), m.optString("text").trim())
        fun age(m: JSONObject) = Text.ago(m.optLong("created")).replaceFirstChar { it.uppercase() }
        // The library has its own results below, so the note that something was added to it would only repeat them.
        val (talks, notes) = memories.filterNot { it.optString("text").startsWith("Added to library:") }.partition { talk(it) != null }
        if (notes.isNotEmpty()) {
            far.section("Memories")
            far.card(pad = 8, top = 0) {
                for (m in notes) {
                    val text = m.optString("text").trim()
                    navRow(S.drawable.i_memory, Text.clip(text.replace('\n', ' '), 90), age(m), Look.part(context, Seeds.MEMORY)) { read("A memory", age(m), text, "See what it's linked to", MEMORY, m.optLong("id")) }
                }
            }
        }
        if (talks.isNotEmpty()) {
            far.section("From your talks")
            far.card(pad = 8, top = 0) {
                for (m in talks) {
                    val (asked, said) = talk(m) ?: continue
                    navRow(S.drawable.i_talk, Text.clip(asked.replace('\n', ' '), 90), age(m)) { read(Text.clip(asked, 120), age(m), said.ifEmpty { "Only what you said was kept." }, "See what it's linked to", MEMORY, m.optLong("id")) }
                }
            }
        }
        if (passages.isNotEmpty()) {
            far.section("In the library")
            far.card(pad = 8, top = 0) {
                for (p in passages) {
                    val text = p.optString("text").trim()
                    navRow(S.drawable.i_library, p.optString("title"), Text.clip(text.replace('\n', ' '), 90), Look.part(context, Seeds.KNOWLEDGE)) { read(p.optString("title"), "From your library", text, "Open Library", "com.ancilla.knowledge.MainActivity") }
                }
            }
        }
        if (!found && notes.isEmpty() && talks.isEmpty() && passages.isEmpty()) {
            far.card(top = 14) {
                label("Nothing on \"${Text.clip(q, 40)}\"", 17f, face = Look.medium(context))
                label("Try fewer words, or ask Leaf about it in Talk.", 14.5f, Look.p(context).muted).setPadding(0, dp(4), 0, 0)
            }
        }
    }

    private fun read(title: String, sub: String, text: String, more: String, cls: String, id: Long = 0) {
        hideKeyboard(); keep()
        sheet(title, sub) { d ->
            label(text, 16f).apply { setPadding(0, dp(10), 0, dp(10)); setTextIsSelectable(true); setLineSpacing(0f, 1.2f) }
            btn(more, Btn.TONAL) { d.dismiss(); open(cls, id = id) }
        }
    }

    private fun cap(s: String) = s.replaceFirstChar { it.uppercase() }

    private fun open(cls: String, section: String? = null, id: Long = 0) {
        hideKeyboard(); keep()
        startActivity(Intent().setClassName(this, cls).apply {
            if (section != null) putExtra(SettingsActivity.SECTION, section)
            if (id > 0) putExtra(ID, id)
        })
    }

    private fun past() = core.store.get(PAST).orEmpty().split("\n").filter { it.isNotEmpty() }

    /** Only a search that was finished or led somewhere is worth offering again. */
    private fun keep() { core.store.put(PAST, Find.recent(past(), field.text.toString()).joinToString("\n")) }

    private fun recents() {
        val past = past()
        if (past.isEmpty()) return
        near.section("Looked for lately", "Clear") { core.store.put(PAST, ""); look(0) }
        near.flow(*past.map { p -> chip(this, Text.clip(p, 30)) { field.setText(p); field.setSelection(field.text.length); hideKeyboard() } }.toTypedArray())
    }

    companion object {
        /** Opens one goal or memory on the page that holds it. */
        const val ID = "id"
        private const val PAST = "find.past"
        private const val MEMORY = "com.ancilla.memory.MainActivity"
    }
}
