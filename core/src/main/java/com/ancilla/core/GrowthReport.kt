package com.ancilla.core

import android.content.Context
import com.ancilla.seed.Bus
import com.ancilla.seed.Feedback
import com.ancilla.seed.Msg
import com.ancilla.seed.Seeds
import com.ancilla.seed.Text

/**
 * The full account of how Leaf changed itself this week, in its own words: what it tried, what it
 * kept, what it undid, and how your Helpful / Not helpful went for each part.
 * Built from Leaf's own records on the phone; no model needed. It can quote topics from your notes,
 * so [WeekBrief] is the version meant for sharing.
 */
object GrowthReport {
    suspend fun build(ctx: Context, core: CoreBrain, days: Int = 7): String {
        val since = System.currentTimeMillis() - days * 86_400_000L
        val log = core.store.journalList(400).filter { it.first > since }.map { it.second }
        fun pick(prefix: String) = log.filter { it.startsWith(prefix) }.map { Text.clip(it.removePrefix(prefix).trim(), 160) }.distinct()
        val tried = pick("Applied")
        val kept = pick("Kept")
        val undone = pick("Rolled back")
        val declined = log.count { it.startsWith("Declined") }

        val sb = StringBuilder("How Leaf grew in the last $days days\n")
        sb.append("\nTried (${tried.size}):\n").append(tried.take(8).joinToString("\n") { "• $it" }.ifBlank { "• nothing" })
        sb.append("\n\nKept (${kept.size}):\n").append(kept.take(8).joinToString("\n") { "• $it" }.ifBlank { "• nothing yet" })
        sb.append("\n\nUndone (${undone.size}):\n").append(undone.take(8).joinToString("\n") { "• $it" }.ifBlank { "• nothing" })
        sb.append("\n\nTurned down by the council: $declined")

        sb.append("\n\nYour feedback:\n")
        for (id in Seeds.ALL) {
            val (n, share) = Feedback.window(ctx, id, since, System.currentTimeMillis())
            sb.append("• ${Seeds.name(id)}: ").append(if (n == 0) "no votes" else "$n votes, ${(share * 100).toInt()}% helpful").append("\n")
        }
        sb.append("\n").append(SelfCheck.summary(core) ?: "Self-check: not run yet (it runs overnight after an update, once a thinking model is loaded).")
        val mem = Bus.request(ctx, Seeds.MEMORY, Msg.STATUS)?.optJSONObject("detail")
        if (mem != null && mem.optLong("queries") > 0) sb.append("\nMemory finds something for ${(mem.optDouble("hitRate") * 100).toInt()}% of questions.")
        mem?.optString("missed")?.takeIf { it.isNotBlank() }?.let { sb.append("\nNothing found lately for: $it.") }
        if (Seeds.ALL.all { Feedback.window(ctx, it, since, System.currentTimeMillis()).first < 3 }) {
            sb.append("\nTip: tap Helpful or Not helpful on replies and notifications. Leaf only keeps changes that your votes, or its own measures, show helped.")
        }
        return sb.toString().trim()
    }
}
