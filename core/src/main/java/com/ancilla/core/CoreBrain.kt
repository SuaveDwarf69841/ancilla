package com.ancilla.core

import android.content.Context
import com.ancilla.seed.Ai
import com.ancilla.seed.Bus
import com.ancilla.seed.Feedback
import com.ancilla.seed.Gene
import com.ancilla.seed.Lessons
import com.ancilla.seed.Msg
import com.ancilla.seed.Nudge
import com.ancilla.seed.Offer
import com.ancilla.seed.Offers
import com.ancilla.seed.Playbook
import com.ancilla.seed.Proposals
import com.ancilla.seed.Rhythm
import com.ancilla.seed.SeedBrain
import com.ancilla.seed.SeedMessage
import com.ancilla.seed.SeedRuntime
import com.ancilla.seed.Seeds
import com.ancilla.seed.Seen
import com.ancilla.seed.Text
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalDateTime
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
            Msg.INSIGHT -> return JSONObject().put("shown", onInsight(msg.from, p))
            Msg.PROPOSAL -> governor.consider(msg.from, p)
            Msg.AWARD -> return JSONObject().put("gain", Stats.award(ctx, p.optString("stat"), p.optDouble("base", 0.5), p.optString("why")))
            Msg.OFFER -> return JSONObject().put("offers", org.json.JSONArray(listOfNotNull(Goals.offer(this)).map { it.json() }))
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
        try { Daily.run(ctx, this) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { journal("Daily jobs problem: ${e.message}") }
        try { Connect.check(ctx, this) } catch (e: Exception) { journal("App check problem: ${e.message}") }
    }

    /**
     * The night's work, in order. Each step is finished before it is ticked off, so a night that is cut
     * short carries on at the step it was on. Long steps ask the sitting before each piece.
     */
    fun nightSteps(night: LocalDate): List<NightStep> {
        fun quick(key: String, run: suspend () -> Unit) = NightStep(key) { run(); true }
        val steps = ArrayList<NightStep>()
        for (id in listOf(Seeds.MEMORY, Seeds.BODY, Seeds.MIND, Seeds.KNOWLEDGE)) steps.add(quick(Seeds.short(id)) {
            if (SeedRuntime.isStarted(SeedRuntime.seedContext(ctx, id))) SeedRuntime.brain(ctx, id).overnight()
        })
        steps.add(quick("tidy") { Seen.prune(ctx) })
        steps.add(quick("day") { Daily.rememberDay(this, night) })
        for (id in Seeds.ALL) steps.add(quick("playbook-${Seeds.short(id)}") {
            Playbooks.propose(this, id)?.let { governor.consider(Seeds.CORE, it) }
        })
        steps.add(quick("style") { tuneStyle() })
        steps.add(NightStep("council") { governor.council(night, it::go) })
        steps.add(quick("morning") {
            if (Daily.enabled(this, "morning") && Rhythm.morningStillComing(night, LocalDateTime.now())) Daily.draftMorning(ctx, this, night.plusDays(1))
        })
        // After an update or a new model, ask the fixed sample questions once and record how it did.
        steps.add(NightStep("self-check") { if (SelfCheck.due(ctx, this)) SelfCheck.run(ctx, this, it::go) else true })
        return steps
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

    /** Returns whether it was shown. A scroll break can carry one thing to open, and its own buttons. */
    private fun onInsight(from: String, p: JSONObject): Boolean {
        val text = p.optString("text")
        if (text.isBlank()) return false
        db.add("insights", Seeds.name(from), text)
        val shown = Nudge.post(ctx, from, text, kind = p.optString("kind", "insight"), urgent = p.optBoolean("urgent"),
            actions = if (p.optBoolean("break")) Offers.buttons(ctx) else emptyList(),
            extras = p.optJSONObject("offer")?.let { Offers.intent(ctx, Offer.from(it)) })
        if (shown) Voice.sayIfBuds(ctx, text)
        return shown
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
        /** Trials run three days: one day is mostly luck. */
        const val TRIAL_MS = 3L * 24 * 60 * 60 * 1000
        /** How much better the score must be for a change to count as an improvement. */
        const val GAIN = 0.03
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
        cleanLine(p)
        redundant(p)?.let { why -> store.put("skipped:last", "${Proposals.describe(p)} ($why)"); return }
        if (isNewKind(p)) {
            store.put("approval:${UUID.randomUUID()}", p.toString())
            core.journal("Waiting for your tap: ${Seeds.name(from)} → ${Seeds.name(target)}: ${Proposals.describe(p)} (a new kind of ability)")
            Nudge.post(core.ctx, Seeds.CORE, "One for you to decide. ${Seeds.name(target)} wants a new kind of ability: ${Proposals.describe(p)}. Nothing changes until you say so.", kind = "approval")
            return
        }
        store.put("council:${UUID.randomUUID()}", p.toString())
    }

    private fun cleanLine(p: JSONObject) {
        val e = p.optJSONObject("edit") ?: return
        if (e.has("line")) e.put("line", Playbook.clean(e.optString("line")))
    }

    /** A stable fingerprint of what a proposal would change, ignoring list numbers and wording noise. */
    fun signature(p: JSONObject): String {
        val target = Seeds.short(p.optString("target"))
        return when (p.optString("kind")) {
            "param" -> {
                val ch = p.optJSONObject("changes") ?: JSONObject()
                "$target|param|" + ch.keys().asSequence().sorted().joinToString(",") { k -> k + "=" + String.format(java.util.Locale.ROOT, "%.3f", ch.optDouble(k)) }
            }
            "skill" -> "$target|skill|" + (p.optJSONObject("skill")?.optString("id") ?: "?")
            "playbook" -> {
                val e = p.optJSONObject("edit") ?: JSONObject()
                "$target|playbook|" + e.optString("op") + "|" + Text.terms(e.optString("line")).sorted().joinToString(" ") +
                    (if (e.optString("op") == "add") "" else "|" + e.optInt("index"))
            }
            else -> "$target|" + Proposals.describe(p)
        }
    }

    /**
     * Why a proposal needn't go to the council at all, or null if it should:
     * it changes nothing, it's already queued, approved or on trial, or the same change
     * was tried in the last 30 days (whether it was kept or rolled back).
     */
    private fun redundant(p: JSONObject, queued: Boolean = true): String? {
        val sig = signature(p)
        val now = System.currentTimeMillis()
        val last = store.getLong("tried:$sig")
        if (last > 0 && now - last < 30L * 86_400_000L) return "tried recently"
        val pending = if (!queued) emptyList() else store.withPrefix("council:") + store.withPrefix("approved:") + store.withPrefix("approval:")
        if (pending.any { (_, v) -> try { signature(JSONObject(v)) == sig } catch (e: Exception) { false } }) return "already queued"
        if (store.withPrefix("trial:").any { (_, v) -> try { JSONObject(v).optString("sig") == sig } catch (e: Exception) { false } }) return "on trial"
        val brain = SeedRuntime.brain(core.ctx, p.optString("target"))
        when (p.optString("kind")) {
            "param" -> {
                val ch = p.optJSONObject("changes") ?: return "no change"
                if (ch.keys().asSequence().all { k -> Math.abs(brain.g(k) - ch.optDouble(k)) < 1e-6 }) return "already set"
            }
            "skill" -> {
                val id = p.optJSONObject("skill")?.optString("id") ?: return "no skill"
                if (brain.skills.exists(id)) return "already has it"
                val sk = p.optJSONObject("skill")
                val spec = sk?.optJSONObject("spec") ?: JSONObject()
                val type = sk?.optString("type") ?: ""
                (brain.validateSkill(type, spec) ?: brain.worthGrowing(type, spec))?.let { return it }
            }
            "playbook" -> {
                val e = p.optJSONObject("edit") ?: return "no edit"
                return Lessons.editProblem(brain.seedId, Playbook.lines(brain), brain.starters(), e.optString("op"), e.optString("line"), e.optInt("index", -1), e.optString("was"))
            }
        }
        return null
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
        Feedback.record(core.ctx, p.optString("from").ifBlank { Seeds.CORE }, "proposal", Proposals.describe(p), yes)
        if (!yes) { decline(p.optString("from"), p, "you said no", retry = false); return "Declined." }
        return applyNow(p)
    }

    /**
     * The council: every part reviews each proposal once, on its own, without seeing the
     * others' votes. Three of five must agree. Runs overnight. A proposal stays in the queue until it is
     * decided, so none is lost if the night is cut short. Returns false if [go] ended the sitting early.
     */
    suspend fun council(night: LocalDate, go: suspend () -> Boolean): Boolean {
        // Changes the council already passed go first, without a second vote.
        val now = System.currentTimeMillis()
        for ((k, v) in store.withPrefix("approved:")) {
            val p = try { JSONObject(v) } catch (e: Exception) { store.delete(k); continue }
            if (now - p.optLong("approvedAt", now) > 7L * 86_400_000L) {
                store.delete(k); core.journal("Dropped ${Seeds.name(p.optString("target"))}: ${Proposals.describe(p)} — passed, but no free slot within a week.")
                continue
            }
            withContext(NonCancellable) {
                store.delete(k)
                if (redundant(p) == null && applyNow(p).startsWith("Busy")) store.put(k, p.toString())
            }
        }

        val tally = ArrayList<String>()
        val passed = store.withPrefix("approved:").mapNotNull { (_, v) -> try { signature(JSONObject(v)) } catch (e: Exception) { null } }.toHashSet()
        try {
            for ((k, v) in store.withPrefix("council:")) {
                val p = try { JSONObject(v) } catch (e: Exception) { store.delete(k); continue }
                val sig = signature(p)
                // The same change queued twice gets one vote, and one that was already decided isn't voted on again.
                // Nor is one that was queued before the rules it no longer meets.
                if (!passed.add(sig) || redundant(p, queued = false) != null) { store.delete(k); continue }
                if (!go()) return false
                val votes = Seeds.ALL.map { voter -> currentCoroutineContext().ensureActive(); voter to vote(voter, p) }
                currentCoroutineContext().ensureActive()
                // Once the votes are in, see it through: decided, applied and taken off the queue together.
                withContext(NonCancellable) {
                    tally.add(decide(p, sig, votes))
                    store.delete(k)
                }
            }
            return true
        } finally {
            if (tally.isNotEmpty()) {
                core.journal("Council:\n" + tally.joinToString("\n"))
                val earlier = store.get("lastCouncil")?.takeIf { store.get("lastCouncilNight") == night.toString() }?.trim()
                store.put("lastCouncil", (listOfNotNull(earlier) + tally).joinToString("\n"))
                store.put("lastCouncilNight", night.toString())
            }
        }
    }

    /** Three of five must agree, and the part being changed must be one of them. Returns the line for the record. */
    private suspend fun decide(p: JSONObject, sig: String, votes: List<Pair<String, Boolean>>): String {
        val yes = votes.count { it.second }
        val targetYes = votes.firstOrNull { it.first == p.optString("target") }?.second ?: false
        if (yes >= MAJORITY && targetYes) {
            if (applyNow(p).startsWith("Busy")) {
                store.put("approved:${UUID.randomUUID()}", p.put("approvedAt", System.currentTimeMillis()).toString())
            }
        } else {
            store.putNum("tried:$sig", System.currentTimeMillis())
            decline(p.optString("from"), p, if (!targetYes && yes >= MAJORITY) "${Seeds.name(p.optString("target"))} said no" else "council voted $yes of 5", retry = false)
        }
        return "${Seeds.name(p.optString("target"))}: ${Proposals.describe(p)} — $yes of 5 for (" +
            votes.joinToString(", ") { "${Seeds.name(it.first)} ${if (it.second) "yes" else "no"}" } + ")"
    }

    /** One part's independent vote. Uses the thinking model when loaded, otherwise the part's own rule. */
    private fun vote(voter: String, p: JSONObject): Boolean {
        val brain = SeedRuntime.brain(core.ctx, voter)
        val rule = try { brain.vote(p) } catch (e: Exception) { false }
        if (!Ai.canThink(core.ctx)) return rule
        if (!rule) return false
        val target = SeedRuntime.brain(core.ctx, p.optString("target"))
        val context = when (p.optString("kind")) {
            "playbook" -> "Its playbook now:\n" + Playbook.lines(target).joinToString("\n") { "- $it" }
            "param" -> "Current values: " + (p.optJSONObject("changes")?.keys()?.asSequence()?.joinToString { "$it = ${target.g(it)}" } ?: "")
            else -> "Its skills now: " + target.skills.list().joinToString { it.id }.ifBlank { "none" }
        }
        val role = when (voter) {
            Seeds.BODY -> "You protect their sleep, recovery and physical safety; be wary of anything that pushes harder."
            Seeds.MIND -> "You protect their attention and calm; be wary of anything that adds nudges, noise or pressure."
            Seeds.MEMORY -> "You protect accurate records; be wary of anything vague, invented or that could blur what they actually said."
            Seeds.KNOWLEDGE -> "You protect correct facts and real learning; be wary of anything unsupported or that does their thinking for them."
            else -> "You protect their own goals and Leaf's values: a guide, not a friend; honest; never pushy."
        }
        val prompt = "You are the ${brain.displayName} part of Leaf, a private guide for one person. $role Your area right now: " +
            "${try { brain.summary() } catch (e: Exception) { "" }}\n" +
            "Proposed change to ${Seeds.name(p.optString("target"))}: ${Proposals.describe(p)}.\nReason given: ${p.optString("reason")}\n" +
            "$context\n\n" +
            "Review it critically. Answer NO if any of these is true: it repeats or nearly repeats something already there; " +
            "it is vague; it describes how software should store or tag data rather than how to guide the person; " +
            "it assumes things about their life that aren't known (a job, a boss, colleagues); it adds nudging, pressure or risk; " +
            "or the reason doesn't clearly support it. Otherwise answer YES. Reply with YES or NO only."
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
        val nowMs = System.currentTimeMillis()
        val (fbN, fbShare) = Feedback.window(ctx, target, nowMs - 14L * 86_400_000L, nowMs)
        val trial = JSONObject()
            .put("from", from).put("desc", desc)
            .put("baseline", before.optDouble("fitness", 0.5))
            .put("fbN", fbN).put("fbShare", fbShare)
            .put("start", System.currentTimeMillis())
            .put("sig", signature(p))
            .put("kind", p.optString("kind"))
        store.putNum("tried:${signature(p)}", System.currentTimeMillis())
        if (res.has("prevVersion")) trial.put("prevVersion", res.getInt("prevVersion"))
        if (res.optString("skillId").isNotBlank()) trial.put("skillId", res.getString("skillId"))
        if (res.has("playbookPrev")) trial.put("playbookPrev", res.getString("playbookPrev"))
        store.put("trial:$target", trial.toString())
        store.putNum(dayKey, store.getLong(dayKey) + 1)
        core.journal("Applied $who: $desc — ${p.optString("reason")} (on trial for 3 days)")
        verdict(from, p, accepted = true, retry = false)
        "Applied: $desc (on trial for 3 days)."
    }

    suspend fun reviewTrials() = lock.withLock {
        val ctx = core.ctx
        for ((k, v) in store.withPrefix("trial:")) {
            val target = k.removePrefix("trial:")
            val t = try { JSONObject(v) } catch (e: Exception) { store.delete(k); continue }
            if (System.currentTimeMillis() - t.optLong("start") < TRIAL_MS) continue
            val st = Bus.request(ctx, target, Msg.STATUS) ?: continue
            val fitNow = st.optDouble("fitness", 0.5)
            val fitBase = t.optDouble("baseline", 0.5)
            // Your Helpful / Not helpful counts most when there's enough of it (3+ verdicts before and during).
            val (trN, trShare) = Feedback.window(ctx, target, t.optLong("start"), System.currentTimeMillis())
            val useFeedback = trN >= 3 && t.optInt("fbN") >= 3
            val now = if (useFeedback) 0.6 * trShare + 0.4 * fitNow else fitNow
            val base = if (useFeedback) 0.6 * t.optDouble("fbShare") + 0.4 * fitBase else fitBase
            val what = "${Seeds.name(target)}: ${t.optString("desc")}"
            val kind = t.optString("kind")
            val improved = now > base + GAIN
            val used = t.optString("skillId").takeIf { it.isNotBlank() }?.let { id ->
                try { SeedRuntime.brain(ctx, target).skills.get(id)?.let { it.active && it.uses > 0 } ?: false } catch (e: Exception) { false }
            } ?: false
            // A setting that changed nothing, or a skill that was never used, is rolled back.
            // A playbook line stays unless things got worse: its effect is slower to show.
            val keep = when (kind) {
                "param" -> improved
                "skill" -> improved || used
                else -> now >= base - TOLERANCE
            }
            if (!keep) {
                val rb = JSONObject()
                for (key in listOf("prevVersion", "skillId", "playbookPrev")) if (t.has(key)) rb.put(key, t.get(key))
                Bus.request(ctx, target, Msg.ROLLBACK, rb) ?: continue
                core.journal(String.format(if (now < base - TOLERANCE) "Rolled back %s — score fell %.2f → %.2f%s" else "Rolled back %s — no clear improvement (%.2f → %.2f%s)",
                    what, base, now, if (useFeedback) ", from your feedback" else ""))
            } else {
                core.journal(String.format("Kept %s — score %.2f → %.2f%s", what, base, now, if (useFeedback) ", from your feedback" else ""))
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

/**
 * Overnight, each part's playbook gets at most one considered edit. It must rest on something that
 * really happened: the model sees numbered facts about the person and has to name the one it used.
 * No facts, no lesson.
 */
object Playbooks {
    /** One suggested edit to part [id]'s playbook, or null if there's nothing worth changing. */
    suspend fun propose(core: CoreBrain, id: String): JSONObject? {
        if (!Ai.canThink(core.ctx)) return null
        val b = SeedRuntime.brain(core.ctx, id)
        val facts = facts(core, id)
        if (facts.isEmpty()) return null
        val lines = Playbook.lines(b)
        val prompt = buildString {
            append("You maintain the ${b.displayName} part's playbook for Leaf, a private guide for one person. ")
            append("${b.displayName} looks after ${Lessons.role(id)}.\n")
            append("Current playbook:\n")
            lines.forEachIndexed { i, l -> append(i + 1).append(". ").append(l).append("\n") }
            append("What happened lately:\n")
            facts.forEachIndexed { i, f -> append("FACT ").append(i + 1).append(": ").append(f).append("\n") }
            append("A playbook line says when it applies and what to do or say then, about ${Lessons.role(id)}, for this person. ")
            append("Example of the style: \"After a late night, offer the short version of the plan first.\" ")
            append("Don't write about storing data or about Leaf itself, don't assume a job, boss or colleagues, and don't repeat a line. ")
            append("If one fact clearly calls for a small edit, suggest that ONE edit and name the fact. Most nights the right answer is NONE. ")
            append("Reply with exactly one line in one of these forms, or NONE:\n")
            append("ADD: <new line> | FACT <number>\nCHANGE <number>: <new line> | FACT <number>\nREMOVE <number> | FACT <number>")
        }
        val a = Ai.generate(core.ctx, "Reply with one line only.", prompt, temperature = 0.4)?.trim()?.lineSequence()?.firstOrNull() ?: return null
        val (said, fact) = Lessons.cited(a, facts.size) ?: return null
        val raw = parse(said) ?: return null
        val edit = Triple(raw.first, Playbook.clean(raw.second), raw.third)
        if (Lessons.editProblem(id, lines, b.starters(), edit.first, edit.second, edit.third, lines.getOrNull(edit.third) ?: "") != null) return null
        val p = Proposals.playbook(id, edit.first, edit.second, edit.third, "Because: ${facts[fact]}")
        lines.getOrNull(edit.third)?.let { p.getJSONObject("edit").put("was", it) }
        val out = mutableListOf<JSONObject>()
        core.proposeOnce("playbook:${Seeds.short(id)}:${edit.first}:${Text.terms(edit.second).sorted().joinToString(" ").hashCode()}", p, out, cooldownDays = 30)
        return out.firstOrNull()
    }

    /** What a part can learn from: what you found helpful or not, and its own look at your week. */
    private suspend fun facts(core: CoreBrain, id: String): List<String> {
        val out = ArrayList<String>()
        for ((good, kind, ref) in Feedback.recent(core.ctx, id, 6)) {
            val verdict = if (good) "helpful" else "not helpful"
            when (kind) {
                "nudge" -> if (ref.isNotBlank()) out.add("They marked this notification $verdict: \"${Text.clip(ref, 140)}\"")
                "action" -> out.add("They ${if (good) "accepted" else "turned down"} the offer to ${ref.replace('_', ' ')}.")
                "proposal" -> {} // about Leaf's own changes, not about them
                else -> ref.removePrefix("chat:").toLongOrNull()?.let { core.db.askedBefore(it) }
                    ?.let { q -> out.add("They marked Leaf's reply $verdict when they said: \"${Text.clip(q.replace('\n', ' '), 140)}\"") }
            }
        }
        if (id == Seeds.CORE) {
            core.db.goals().filter { it.parent == null }.take(3).forEach { out.add("They are working toward: ${Text.clip(it.title, 120)}") }
        } else {
            val arr = Bus.request(core.ctx, id, Msg.BRIEF, JSONObject().put("kind", "review"))?.optJSONArray("lines")
            for (i in 0 until (arr?.length() ?: 0)) out.add(Text.clip(arr!!.optString(i).replace('\n', ' '), 200))
        }
        return out.filter { Lessons.tellsSomething(it) }.distinct().take(10)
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
