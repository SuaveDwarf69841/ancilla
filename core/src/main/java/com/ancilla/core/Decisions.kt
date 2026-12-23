package com.ancilla.core

import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.ancilla.seed.Btn
import com.ancilla.seed.Bus
import com.ancilla.seed.Look
import com.ancilla.seed.Msg
import com.ancilla.seed.Prose
import com.ancilla.seed.Seeds
import com.ancilla.seed.Text
import com.ancilla.seed.btn
import com.ancilla.seed.btnRow
import com.ancilla.seed.card
import com.ancilla.seed.confirm
import com.ancilla.seed.dp
import com.ancilla.seed.hideKeyboard
import com.ancilla.seed.input
import com.ancilla.seed.label
import com.ancilla.seed.navRow
import com.ancilla.seed.section
import com.ancilla.seed.segmented
import com.ancilla.seed.sheet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import com.ancilla.seed.R as S

/** Something being decided: what was asked, what Leaf laid out, what they chose and how it turned out. */
data class Decision(val id: Long, val ts: Long, val asked: String, val laidOut: String = "", val chose: String = "", val choseAt: Long = 0, val went: String = "") {
    val open get() = chose.isEmpty()

    /** Long enough after choosing to know, and not answered yet. */
    fun askHow(now: Long) = !open && went.isEmpty() && now - choseAt >= SETTLE

    fun toText(): String = JSONObject().put("asked", asked).put("laidOut", laidOut).put("chose", chose).put("choseAt", choseAt).put("went", went).toString()

    companion object {
        const val SETTLE = 14 * 86_400_000L
        const val KIND = "decision"
        val WENT = listOf("well" to "Well", "mixed" to "Mixed", "badly" to "Not well")

        fun read(id: Long, ts: Long, text: String): Decision? = try {
            JSONObject(text).let { Decision(id, ts, it.getString("asked"), it.optString("laidOut"), it.optString("chose"), it.optLong("choseAt"), it.optString("went")) }
        } catch (e: Exception) { null }
    }
}

/** Thinking a decision over goes on in the background, whether or not its page is still open. */
object Decisions {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = ConcurrentHashMap<Long, Job>()

    fun thinking(id: Long): Job? = jobs[id]?.takeIf { it.isActive }

    fun think(core: CoreBrain, id: Long): Job = thinking(id) ?: scope.launch {
        val d = core.db.decision(id) ?: return@launch
        val facts = Chat.gather(core.ctx, d.asked)
        val out = Chat.compose(core.ctx, "Help them decide: ${d.asked}\nLay out each option with its main trade-offs, what their own data (below) suggests, " +
            "and one question worth asking themselves. Do not choose for them.", facts, 2500)
            ?: ("Laying out the options needs a thinking model, which you can load in Settings." + if (facts.isBlank()) "" else "\n\nHere is what your parts know that bears on it.\n\n${Shown.facts(facts)}")
        // Read again: they may have chosen, or deleted it, in the meantime.
        core.db.decision(id)?.let { core.db.saveDecision(it.copy(laidOut = out)) }
    }.also { j -> jobs[id] = j; j.invokeOnCompletion { jobs.remove(id, j) } }
}

/** The Decide tab's list and pop-ups. [changed] runs after anything is saved. */
internal class DecideSheets(private val a: ComponentActivity, private val core: CoreBrain, private val changed: () -> Unit) {
    private val awaited = HashSet<Long>()

    fun list(box: LinearLayout) {
        box.removeAllViews()
        val all = core.db.decisions()
        val now = System.currentTimeMillis()
        val (asking, made) = all.partition { it.open }
        for (d in all) Decisions.thinking(d.id)?.let { job ->
            if (awaited.add(d.id)) a.lifecycleScope.launch { job.join(); awaited.remove(d.id); changed(); showing?.takeIf { it.first == d.id }?.second?.invoke() }
        }
        if (asking.isNotEmpty()) {
            box.section("Still deciding")
            box.card(pad = 8, top = 0) {
                for (d in asking) navRow(S.drawable.i_decide, Text.clip(d.asked.replace('\n', ' '), 90), if (Decisions.thinking(d.id) != null) "Leaf is thinking it over" else Text.ago(d.ts).replaceFirstChar { it.uppercase() }) { open(d) }
            }
        }
        if (made.isNotEmpty()) {
            box.section("Decided")
            box.card(pad = 8, top = 0) {
                for (d in made) navRow(S.drawable.i_check, d.chose, listOfNotNull(
                    if (d.askHow(now)) "How did it go?" else Decision.WENT.firstOrNull { it.first == d.went }?.let { "Went: ${it.second.lowercase()}" },
                    Text.clip(d.asked.replace('\n', ' '), 60)).joinToString("\n")) { open(d) }
            }
        }
    }

    /** Keeps the question first, so leaving the page while Leaf thinks loses nothing. */
    fun start(asked: String) {
        val id = core.db.addReview(Decision.KIND, Decision(0, 0, asked).toText())
        think(id)
        core.db.decision(id)?.let(::open)
    }

    private fun think(id: Long) { Decisions.think(core, id); changed() }

    /** The decision on screen, and how to fill in Leaf's thoughts when they arrive. */
    private var showing: Pair<Long, () -> Unit>? = null

    fun open(d: Decision) {
        a.hideKeyboard()
        a.sheet(if (d.open) "What are you deciding?" else d.chose, (if (d.open) "Started " else "Decided ") + Text.ago(if (d.open) d.ts else d.choseAt)) { box ->
            val pal = Look.p(context)
            label(d.asked, 17f, face = Look.medium(context)).apply { setPadding(0, a.dp(8), 0, a.dp(8)); setTextIsSelectable(true) }
            val out: TextView = label("", 15.5f).apply { setPadding(0, a.dp(2), 0, a.dp(10)); setLineSpacing(0f, 1.25f); setTextIsSelectable(true) }
            fun fill() {
                val now = core.db.decision(d.id)?.laidOut.orEmpty()
                out.text = if (Decisions.thinking(d.id) != null) "Thinking it over. You can leave; it will be here when you're back." else Prose.render(context, now)
                out.setTextColor(if (Decisions.thinking(d.id) != null) pal.muted else pal.ink)
                out.visibility = if (out.text.isEmpty()) android.view.View.GONE else android.view.View.VISIBLE
            }
            fill()
            val mine = d.id to { fill() }
            showing = mine
            box.setOnDismissListener { if (showing === mine) showing = null } // told late, when another may already be open
            fun delete() = a.confirm("Delete this decision?", "What Leaf laid out goes with it. This can't be undone.", "Delete", danger = true) { core.db.deleteReview(d.id); changed() }
            if (d.open) {
                val e = input("What you chose, once you know")
                btn("I've decided", Btn.PRIMARY) {
                    val t = e.text.toString().trim()
                    if (t.isEmpty()) { e.requestFocus(); return@btn }
                    box.dismiss(); chose(d.id, t)
                }
                btnRow(
                    Triple("Delete", Btn.TONAL) { box.dismiss(); delete() },
                    Triple("Think again", Btn.TONAL) { think(d.id); fill() },
                )
            } else {
                label("How did it go?", 15.5f, face = Look.semibold(context)).setPadding(0, a.dp(8), 0, 0)
                segmented(Decision.WENT, d.went) { w -> core.db.decision(d.id)?.let { core.db.saveDecision(it.copy(went = w)) }; changed() }
                btnRow(
                    Triple("Delete", Btn.TONAL) { box.dismiss(); delete() },
                    Triple("Decide again", Btn.TONAL) { box.dismiss(); core.db.decision(d.id)?.let { core.db.saveDecision(it.copy(chose = "", choseAt = 0, went = "")) }; changed(); core.db.decision(d.id)?.let(::open) },
                )
            }
        }
    }

    private fun chose(id: Long, what: String) {
        val d = core.db.decision(id) ?: return
        core.db.saveDecision(d.copy(chose = what.take(200), choseAt = System.currentTimeMillis()))
        changed()
        if (!Care.heavy(d.asked) && !Care.heavy(what)) Bus.send(core.ctx, Seeds.MEMORY, Msg.STORE, JSONObject().put("kind", Decision.KIND).put("importance", 0.6)
            .put("text", "Decided: ${what.take(200)}\nThe question was: ${Text.clip(d.asked, 300)}"))
    }
}
