package com.ancilla.memory

import android.os.Bundle
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.ancilla.seed.Btn
import com.ancilla.seed.Look
import com.ancilla.seed.SeedRuntime
import com.ancilla.seed.Seeds
import com.ancilla.seed.Text
import com.ancilla.seed.box
import com.ancilla.seed.btn
import com.ancilla.seed.btnRow
import com.ancilla.seed.card
import com.ancilla.seed.confirm
import com.ancilla.seed.dayGrid
import com.ancilla.seed.dp
import com.ancilla.seed.hideKeyboard
import com.ancilla.seed.input
import com.ancilla.seed.label
import com.ancilla.seed.page
import com.ancilla.seed.section
import com.ancilla.seed.sheet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** The journal: write when you like, and read back through what you've written, day by day. */
class JournalActivity : ComponentActivity() {
    private val mem get() = SeedRuntime.brain(this, Seeds.MEMORY) as MemoryBrain
    private lateinit var past: LinearLayout
    private lateinit var today: EditText
    private var shown = FIRST

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val col = page("Journal", "Your own words, kept on this phone.", Look.part(this, Seeds.MEMORY))
        col.card(top = 14) {
            today = input("What's worth keeping from today?", lines = 4)
            savedInstanceState?.getString(DRAFT)?.let { today.setText(it) }
            btn("Keep it", Btn.PRIMARY) {
                val t = today.text.toString().trim()
                if (t.isEmpty()) { today.requestFocus(); return@btn }
                today.setText(""); hideKeyboard()
                save { mem.remember(Pages.KIND, Pages.write("", t), 0.6, "You") }
            }
        }
        past = col.box()
    }

    override fun onSaveInstanceState(outState: Bundle) { super.onSaveInstanceState(outState); outState.putString(DRAFT, today.text.toString()) }

    override fun onResume() { super.onResume(); draw() }

    private fun save(what: () -> Unit) { lifecycleScope.launch { withContext(Dispatchers.IO) { what() }; draw() } }

    private fun day(h: MemoryBrain.Hit): LocalDate = Instant.ofEpochMilli(h.created).atZone(ZoneId.systemDefault()).toLocalDate()

    private fun draw() {
        lifecycleScope.launch {
            val all = withContext(Dispatchers.IO) { mem.pages() }
            val now = LocalDate.now()
            val days = all.groupBy { day(it) }
            past.removeAllViews()
            for ((name, d) in Pages.before(now)) days[d]?.let { then ->
                past.section(name)
                for (h in then) past.entry(h, null)
            }
            past.section("The last five weeks")
            past.card(top = 0) {
                dayGrid(now, 5, Look.part(context, Seeds.MEMORY), { if (it in days) 1f else null }, { it.format(DAY) + if (it in days) ", written" else ", nothing written" }) { d ->
                    val there = days[d]
                    when { there == null -> write(d); there.size == 1 -> read(there[0]); else -> pick(d, there) }
                }
                label("Tap a day to read it, or to write about one you missed.", 13.5f, Look.p(context).muted).setPadding(0, dp(10), 0, 0)
            }
            if (all.isEmpty()) {
                past.card { label("Nothing here yet. Leaf asks a question most evenings, and your answers gather here too.", 15f, Look.p(context).muted) }
                return@launch
            }
            for ((month, pages) in all.take(shown).groupBy { day(it).withDayOfMonth(1) }) {
                past.section(month.format(MONTH))
                for (h in pages) past.entry(h, day(h).format(SHORT))
            }
            if (all.size > shown) past.btn("Show earlier", Btn.QUIET) { shown += FIRST; draw() }
        }
    }

    private fun LinearLayout.entry(h: MemoryBrain.Hit, date: String?) = card(onClick = { read(h) }, pad = 16) {
        val pal = Look.p(context); val p = Pages.read(h.text)
        val over = listOfNotNull(date, p.question.ifEmpty { null }).joinToString(". ")
        if (over.isNotEmpty()) label(over, 13f, pal.muted).setPadding(0, 0, 0, dp(4))
        label(Text.clip(p.words, 220), 16f).setLineSpacing(0f, 1.15f)
    }

    private fun pick(d: LocalDate, there: List<MemoryBrain.Hit>) {
        sheet(d.format(DAY)) { s ->
            for (h in there) card(fill = Look.p(context).surfaceAlt, onClick = { s.dismiss(); read(h) }, pad = 16) { label(Text.clip(Pages.read(h.text).words, 140), 15.5f) }
        }
    }

    private fun read(h: MemoryBrain.Hit) {
        val p = Pages.read(h.text)
        sheet(day(h).format(DAY), p.question) { s ->
            label(p.words, 17f).apply { setPadding(0, dp(10), 0, dp(12)); setTextIsSelectable(true); setLineSpacing(0f, 1.25f) }
            btnRow(
                Triple("Delete", Btn.TONAL) {
                    s.dismiss()
                    confirm("Delete this page for good?", "Memory forgets it too. This can't be undone.", "Delete", danger = true) { save { mem.forget(h.id) } }
                },
                Triple("Change it", Btn.TONAL) { s.dismiss(); change(h, p) },
            )
        }
    }

    private fun change(h: MemoryBrain.Hit, p: Pages.Page) {
        sheet(day(h).format(DAY), p.question) { s ->
            val e = input("Your words", lines = 6).apply { setText(p.words) }.also(::ready)
            btn("Save", Btn.PRIMARY) {
                val t = e.text.toString().trim()
                if (t.isNotEmpty()) { s.dismiss(); save { mem.rewrite(h.id, Pages.write(p.question, t)) } }
            }
        }
    }

    /** A page for a day that has none. Its hour is only a place in the order, so it takes the evening, or now if that's still to come. */
    private fun write(d: LocalDate) {
        sheet(d.format(DAY), "What do you remember of it?") { s ->
            val e = input("Your words", lines = 5).also(::ready)
            btn("Keep it", Btn.PRIMARY) {
                val t = e.text.toString().trim()
                val at = minOf(d.atTime(LocalTime.of(20, 0)).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), System.currentTimeMillis())
                if (t.isNotEmpty()) { s.dismiss(); save { mem.remember(Pages.KIND, Pages.write("", t), 0.6, "You", at) } }
            }
        }
    }

    /** Ready to type in, once the sheet has slid up. */
    private fun ready(e: EditText) {
        e.requestFocus(); e.setSelection(e.text.length)
        e.postDelayed({ getSystemService(InputMethodManager::class.java)?.showSoftInput(e, 0) }, 250)
    }

    private companion object {
        const val FIRST = 40
        const val DRAFT = "draft"
        val DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("EEEE d MMMM")
        val SHORT: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE d")
        val MONTH: DateTimeFormatter = DateTimeFormatter.ofPattern("MMMM yyyy")
    }
}
