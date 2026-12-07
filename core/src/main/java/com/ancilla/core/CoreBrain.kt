package com.ancilla.core

import android.content.Context
import com.ancilla.seed.Ai
import com.ancilla.seed.Bus
import com.ancilla.seed.Feedback
import com.ancilla.seed.Gene
import com.ancilla.seed.Msg
import com.ancilla.seed.Nudge
import com.ancilla.seed.Playbook
import com.ancilla.seed.Proposals
import com.ancilla.seed.SeedBrain
import com.ancilla.seed.SeedMessage
import com.ancilla.seed.SeedRuntime
import com.ancilla.seed.Seeds
import com.ancilla.seed.Seen
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.time.LocalDate
import java.util.UUID

/**
 * Core: the voice you talk to, and the keeper of the rules by which all five parts grow.
 * Proposals from the parts go to a nightly council (each part votes on its own, without
 * seeing the others; three of five must agree), then the locked governor runs the change on
 * a 24-hour trial and rolls it back if that part got worse. New kinds of ability wait for you.
 */
class CoreBrain(ctx: Context) : SeedBrain(ctx) {
    override val displayName = "Core"

    override val genes = listOf(
        Gene("contextNodes", 6.0, 2.0, 12.0),     // memories pulled into each answer
        Gene("knowledgePassages", 2.0, 0.0, 5.0), // library passages pulled into each answer
        // Guiding style: how Leaf guides you. The character itself is locked.
        Gene("directness", 0.6, 0.2, 0.9),
        Gene("explainDepth", 0.4, 0.1, 0.9),
        Gene("nudgeEagerness", 0.5, 0.1, 0.9),
    )

    val db = CoreDb(ctx)
    val governor = Governor(this)

    var name: String
        get() = store.get("name")?.takeIf { it.isNotBlank() } ?: "Leaf"
        set(v) = store.put("name", v.trim().take(40))

    override fun starterPlaybook() = listOf(
        "Lead with the answer, then one line of reasoning.",
        "When they seem stuck, offer one small next step instead of a plan.",
        "Say which part a suggestion comes from when it helps.",
        "Coaching: ask what they want first, reflect it back in one line, then offer one option and let them choose.",
        "Coaching: when they slip, name it plainly without blame and ask what would make tomorrow easier.",
        "Tutoring: check what they already know with one question before explaining.",
        "Tutoring: explain with one concrete example, then ask them to try one themselves.",
        "Planning: turn a big goal into a first step that takes under 15 minutes, and put it on a time.",
        "Planning: if the week is already full, suggest dropping something before adding something.",
        "Business: separate facts, guesses and decisions; suggest an accountant or the ATO for tax and GST rules.",
        "Business: price from costs and time first, then check what similar sellers charge.",
        "Health and money: treat patterns as hints and suggest a professional when it matters.",
        "When the parts don't know, say so and ask instead of guessing.",
        "Encourage time with the people in their life; never compete with them.",
    )

    override suspend fun handle(msg: SeedMessage): JSONObject? {
        val p = msg.payload
        when (msg.type) {
            Msg.HEARTBEAT -> store.put("hb:${msg.from}", p.put("receivedAt", System.currentTimeMillis()).toString())
            Msg.INSIGHT -> onInsight(msg.from, p.optString("text"), p.optString("kind", "insight"), p.optBoolean("urgent"))
            Msg.PROPOSAL -> governor.consider(msg.from, p)
            Msg.AWARD -> return JSONObject().put("gain", Stats.award(ctx, p.optString("stat"), p.optDouble("base", 0.5), p.optString("why")))
            Msg.ACT -> if (p.optString("tool") == "app_write") {
                return JSONObject().put("message", Connect.write(ctx, p.optJSONObject("args") ?: JSONObject()))
            }
        }
        return null
    }

    override suspend fun tick() {
        governor.reviewTrials()
        val now = System.currentTimeMillis()
        if (now - store.getLong("lastWake") > 12 * 60 * 60 * 1000L) {
            store.putNum("lastWake", now)
            for (s in Seeds.ALL) if (s != Seeds.CORE) Bus.send(ctx, s, Msg.WAKE)
        }
        try { Daily.run(ctx, this) } catch (e: Exception) { journal("Daily jobs problem: ${e.message}") }
        try { Connect.check(ctx, this) } catch (e: Exception) { journal("App check problem: ${e.message}") }
    }

    override suspend fun overnight() {
        Seen.prune(ctx)
        val edits = mutableListOf<JSONObject>()
        Playbooks.propose(this, edits)
        for (p in edits) governor.consider(Seeds.CORE, p)
        tuneStyle()
        governor.council()
        Daily.overnight(ctx, this)
    }

    fun heartbeat(id: String): JSONObject? = store.get("hb:$id")?.let { try { JSONObject(it) } catch (e: Exception) { null } }

    override fun fitness(): Double {
        val others = Seeds.ALL.filter { it != Seeds.CORE }
        val now = System.currentTimeMillis()
        val alive = others.count { now - (heartbeat(it)?.optLong("receivedAt") ?: 0L) < 3 * 60 * 60 * 1000L }
        val liveness = alive.toDouble() / others.size
        val liked = Feedback.score(ctx, Seeds.CORE) ?: return liveness
        return 0.4 * liveness + 0.6 * liked
    }

    override fun summary(): String {
        val trials = store.withPrefix("trial:").size
        val queued = store.withPrefix("council:").size
        val model = if (Ai.canThink(ctx)) "Thinking model loaded." else "No thinking model loaded yet."
        return "$trials change(s) on trial, $queued waiting for tonight's council. $model"
    }

    // ------------------------------------------------------------------ insights

    private fun onInsight(from: String, text: String, kind: String, urgent: Boolean) {
        if (text.isBlank()) return
        db.add("insights", Seeds.name(from), text)
        if (Nudge.post(ctx, from, text, kind = kind, urgent = urgent)) Voice.sayIfBuds(ctx, text)
    }

    // ------------------------------------------------------------------ guiding style

    /** Your "shorter" / "more detail" taps and thumbs gently steer the guiding style. */
    private suspend fun tuneStyle() {
        val since = System.currentTimeMillis() - 7 * 86_400_000L
        val counts = HashMap<String, Int>()
        com.ancilla.seed.LeafDb.get(ctx).readableDatabase.rawQuery(
            "SELECT kind, COUNT(*) FROM feedback WHERE part = ? AND ts > ? GROUP BY kind",
            arrayOf(Seeds.CORE, since.toString())
        ).use { c -> while (c.moveToNext()) counts[c.getString(0)] = c.getInt(1) }
        val shorter = counts["shorter"] ?: 0
        val longer = counts["longer"] ?: 0
        val p = when {
            shorter >= 3 && shorter > longer * 2 -> genome.nudge("explainDepth", -0.1)?.let {
                Proposals.param(Seeds.CORE, "explainDepth", it, "You asked for shorter answers $shorter times this week.")
            }
            longer >= 3 && longer > shorter * 2 -> genome.nudge("explainDepth", 0.1)?.let {
                Proposals.param(Seeds.CORE, "explainDepth", it, "You asked for more detail $longer times this week.")
            }
            else -> null
        }
        if (p != null) governor.consider(Seeds.CORE, p.put("key", "style:${LocalDate.now()}"))
    }

    override fun vote(proposal: JSONObject): Boolean {
        // Core votes no on anything that would make Leaf nudge more while you're giving thumbs-down.
        val liked = Feedback.score(ctx, Seeds.CORE)
        val ch = proposal.optJSONObject("changes")
        if (ch != null && ch.has("nudgeEagerness") && ch.optDouble("nudgeEagerness") > g("nudgeEagerness") && (liked ?: 1.0) < 0.6) return false
        return super.vote(proposal)
    }
}

/** The locked rules of growth. Parts can propose anything; this decides. */
class Governor(private val core: CoreBrain) {
    companion object {
        const val MAX_PER_DAY = 2
        const val TRIAL_MS = 24L * 60 * 60 * 1000
        const val TOLERANCE = 0.05
        const val MAJORITY = 3
        private val lock = Mutex()
    }

    private val store get() = core.store

    /** A proposal arrives: new kinds of ability wait for you; everything else goes to the council. */
    suspend fun consider(from: String, p: JSONObject) {
        val target = p.optString("target")
        p.put("from", from)
        if (target !in Seeds.ALL) { decline(from, p, "unknown part", retry = false); return }
        if (isNewKind(p)) {
            store.put("approval:${UUID.randomUUID()}", p.toString())
            core.journal("Waiting for your tap: ${Seeds.name(from)} → ${Seeds.name(target)}: ${Proposals.describe(p)} (a new kind of ability)")
            Nudge.post(core.ctx, Seeds.CORE, "${Seeds.name(target)} would like a new kind of ability: ${Proposals.describe(p)}. Open Leaf to decide.", kind = "approval")
            return
        }
        store.put("council:${UUID.randomUUID()}", p.toString())
    }

    /** Ask me for new kinds only: a skill of a type the target part doesn't have yet. */
    private fun isNewKind(p: JSONObject): Boolean {
        if (p.optString("kind") != "skill") return false
        val type = p.optJSONObject("skill")?.optString("type") ?: return true
        val brain = SeedRuntime.brain(core.ctx, p.optString("target"))
        return brain.skills.list(type).isEmpty() && brain.skills.list(type, activeOnly = false).isEmpty()
    }

    fun approvals(): List<Pair<String, JSONObject>> =
        store.withPrefix("approval:").mapNotNull { (k, v) -> try { k to JSONObject(v) } catch (e: Exception) { null } }

    suspend fun decideApproval(key: String, yes: Boolean): String {
        val p = store.get(key)?.let { JSONObject(it) } ?: return "Already decided."
        store.delete(key)
        if (!yes) { decline(p.optString("from"), p, "you said no", retry = false); return "Declined." }
        return applyNow(p)
    }

    /**
     * The council: every part reviews each proposal once, on its own, without seeing the
     * others' votes. Three of five must agree. Runs overnight.
     */
    suspend fun council() {
        val queued = store.withPrefix("council:")
        if (queued.isEmpty()) return
        val tally = StringBuilder()
        for ((k, v) in queued) {
            val p = try { JSONObject(v) } catch (e: Exception) { store.delete(k); continue }
            val votes = Seeds.ALL.map { voter -> voter to vote(voter, p) }
            val yes = votes.count { it.second }
            val line = "${Seeds.name(p.optString("target"))}: ${Proposals.describe(p)} — $yes of 5 for (" +
                votes.joinToString(", ") { "${Seeds.name(it.first)} ${if (it.second) "yes" else "no"}" } + ")"
            tally.append(line).append("\n")
            if (yes >= MAJORITY) {
                val r = applyNow(p)
                if (r.startsWith("Busy")) continue // stays queued for tomorrow night
            } else {
                decline(p.optString("from"), p, "council voted $yes of 5", retry = false)
            }
            store.delete(k)
        }
        core.journal("Council:\n" + tally.toString().trim())
        store.put("lastCouncil", tally.toString())
    }

    /** One part's independent vote. Uses the thinking model when loaded, otherwise the part's own rule. */
    private fun vote(voter: String, p: JSONObject): Boolean {
        val brain = SeedRuntime.brain(core.ctx, voter)
        val rule = try { brain.vote(p) } catch (e: Exception) { false }
        if (!Ai.canThink(core.ctx)) return rule
        val prompt = "You are the ${brain.displayName} part of Leaf, a private guide. Your area right now: " +
            "${try { brain.summary() } catch (e: Exception) { "" }}\n" +
            "Proposed change to ${Seeds.name(p.optString("target"))}: ${Proposals.describe(p)}.\nReason given: ${p.optString("reason")}\n" +
            "Would this change help the person, without more nudging, pressure or risk? Answer with YES or NO and nothing else."
        val a = Ai.generate(core.ctx, "Answer YES or NO only.", prompt, temperature = 0.2)?.trim()?.uppercase() ?: return rule
        return when {
            a.startsWith("YES") -> true
            a.startsWith("NO") -> false
            else -> rule
        }
    }

    /** Apply with a 24-hour trial. Returns a short status. */
    suspend fun applyNow(p: JSONObject): String = lock.withLock {
        val ctx = core.ctx
        val target = p.optString("target")
        val from = p.optString("from")
        val desc = Proposals.describe(p)
        val who = "${Seeds.name(from)} → ${Seeds.name(target)}"
        if (store.get("trial:$target") != null) return@withLock "Busy: another change is on trial."
        val dayKey = "applied:$target:${LocalDate.now()}"
        if (store.getLong(dayKey) >= MAX_PER_DAY) return@withLock "Busy: daily change limit reached."

        val before = Bus.request(ctx, target, Msg.STATUS) ?: return@withLock "Busy: ${Seeds.name(target)} didn't answer."
        val res = Bus.request(ctx, target, Msg.APPLY, p, timeoutMs = 12_000) ?: return@withLock "Busy: ${Seeds.name(target)} didn't answer."
        if (!res.optBoolean("ok")) {
            decline(from, p, res.optString("error", "refused"), retry = false)
            return@withLock "Refused: ${res.optString("error")}"
        }
        val trial = JSONObject()
            .put("from", from).put("desc", desc)
            .put("baseline", before.optDouble("fitness", 0.5))
            .put("start", System.currentTimeMillis())
        if (res.has("prevVersion")) trial.put("prevVersion", res.getInt("prevVersion"))
        if (res.optString("skillId").isNotBlank()) trial.put("skillId", res.getString("skillId"))
        if (res.has("playbookPrev")) trial.put("playbookPrev", res.getString("playbookPrev"))
        store.put("trial:$target", trial.toString())
        store.putNum(dayKey, store.getLong(dayKey) + 1)
        core.journal("Applied $who: $desc — ${p.optString("reason")} (on trial for 24h)")
        verdict(from, p, accepted = true, retry = false)
        "Applied: $desc (on trial for 24 hours)."
    }

    suspend fun reviewTrials() = lock.withLock {
        val ctx = core.ctx
        for ((k, v) in store.withPrefix("trial:")) {
            val target = k.removePrefix("trial:")
            val t = try { JSONObject(v) } catch (e: Exception) { store.delete(k); continue }
            if (System.currentTimeMillis() - t.optLong("start") < TRIAL_MS) continue
            val st = Bus.request(ctx, target, Msg.STATUS) ?: continue
            val now = st.optDouble("fitness", 0.5)
            val base = t.optDouble("baseline", 0.5)
            val what = "${Seeds.name(target)}: ${t.optString("desc")}"
            if (now < base - TOLERANCE) {
                val rb = JSONObject()
                for (key in listOf("prevVersion", "skillId", "playbookPrev")) if (t.has(key)) rb.put(key, t.get(key))
                Bus.request(ctx, target, Msg.ROLLBACK, rb) ?: continue
                core.journal(String.format("Rolled back %s — fitness fell %.2f → %.2f", what, base, now))
            } else {
                core.journal(String.format("Kept %s — fitness %.2f → %.2f", what, base, now))
            }
            store.delete(k)
        }
    }

    private fun decline(from: String, p: JSONObject, why: String, retry: Boolean) {
        core.journal("Declined ${Seeds.name(from)} → ${Seeds.name(p.optString("target"))}: ${Proposals.describe(p)} ($why)")
        verdict(from, p, accepted = false, retry = retry)
    }

    private fun verdict(to: String, p: JSONObject, accepted: Boolean, retry: Boolean) {
        val key = p.optString("key")
        if (key.isBlank() || to !in Seeds.ALL) return
        Bus.send(core.ctx, to, Msg.VERDICT, JSONObject().put("key", key).put("accepted", accepted).put("retry", retry))
    }
}

/** Overnight, each part's playbook gets one considered edit, based on your feedback and its journal. */
object Playbooks {
    fun propose(core: CoreBrain, out: MutableList<JSONObject>) {
        if (!Ai.canThink(core.ctx)) return
        for (id in Seeds.ALL) {
            val b = SeedRuntime.brain(core.ctx, id)
            val lines = Playbook.lines(b)
            val journal = b.store.journalList(15).joinToString("\n") { it.second }
            val liked = Feedback.score(core.ctx, id)
            val prompt = buildString {
                append("You maintain the ${b.displayName} part's playbook for Leaf, a private guide.\n")
                append("Current playbook:\n")
                lines.forEachIndexed { i, l -> append(i + 1).append(". ").append(l).append("\n") }
                append("Recent journal:\n").append(journal).append("\n")
                if (liked != null) append(String.format("Share of thumbs-up lately: %.0f%%\n", liked * 100))
                append("Suggest at most ONE small edit that would make this part more useful to the person. ")
                append("Reply with exactly one line in one of these forms, or NONE:\n")
                append("ADD: <new line>\nCHANGE <number>: <new line>\nREMOVE <number>")
            }
            val a = Ai.generate(core.ctx, "Reply with one line only.", prompt, temperature = 0.4)?.trim()?.lineSequence()?.firstOrNull() ?: continue
            val edit = parse(a) ?: continue
            val p = Proposals.playbook(id, edit.first, edit.second, edit.third, "Overnight review of ${b.displayName}'s journal and your feedback.")
            core.proposeOnce("playbook:${Seeds.short(id)}:${a.hashCode()}", p, out, cooldownDays = 30)
        }
    }

    private fun parse(a: String): Triple<String, String, Int>? {
        val add = Regex("^ADD:\\s*(.+)$", RegexOption.IGNORE_CASE).find(a)
        if (add != null) return Triple("add", add.groupValues[1].trim(), -1)
        val ch = Regex("^CHANGE\\s+(\\d+):\\s*(.+)$", RegexOption.IGNORE_CASE).find(a)
        if (ch != null) return Triple("change", ch.groupValues[2].trim(), ch.groupValues[1].toInt() - 1)
        val rm = Regex("^REMOVE\\s+(\\d+)", RegexOption.IGNORE_CASE).find(a)
        if (rm != null) return Triple("remove", "", rm.groupValues[1].toInt() - 1)
        return null
    }
}
