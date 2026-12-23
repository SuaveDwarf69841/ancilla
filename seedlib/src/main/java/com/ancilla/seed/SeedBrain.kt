package com.ancilla.seed

import android.content.Context
import org.json.JSONObject

/** The Leaf app's Application class implements this so the shared runtime can find each part's brain. */
interface SeedHost {
    fun brain(seedId: String): SeedBrain
}

/**
 * The part of a seed that thinks. Each of the five parts provides one. It is built with a
 * [SeedContext], which tells the runtime which part is speaking.
 *
 *  - genes:     the numbers this seed (and its siblings) may tune, with locked bounds
 *  - skills:    capabilities it has grown, as data
 *  - handle():  answer messages from other seeds
 *  - tick():    regular background work (every ~30 minutes)
 *  - reflect(): once a day, look at itself and its siblings and propose improvements
 *  - fitness(): one number 0..1 that says how well it is doing its job; Core uses it
 *               to decide whether a change is kept or rolled back
 *  - selfTest(): locked sanity check run after every change
 */
abstract class SeedBrain(val ctx: Context) {
    val seedId: String = SeedRuntime.seedOf(ctx)
    val store: SeedStore = SeedStore.get(ctx, seedId)
    val skills = Skills(store)
    abstract val displayName: String
    abstract val genes: List<Gene>
    val genome: Genome by lazy { Genome(store, genes) }

    open suspend fun handle(msg: SeedMessage): JSONObject? = null
    open suspend fun tick() {}
    open suspend fun reflect(): List<JSONObject> = emptyList()
    /** Heavy work that waits until the phone is charging and idle (overnight). */
    open suspend fun overnight() {}
    /**
     * The weekly council: this part's own, independent vote on another part's proposal.
     * It sees only the proposal, never the other votes. Default: yes, unless it would touch
     * this part's own area without evidence.
     */
    open fun vote(proposal: JSONObject): Boolean = proposal.optString("reason").length >= 12
    open fun fitness(): Double = 0.5
    open fun selfTest(): Boolean = true

    /** Return null if a proposed skill is acceptable, otherwise the reason it is not. */
    open fun validateSkill(type: String, spec: JSONObject): String? = "$displayName does not grow skills yet"
    /**
     * Whether a well-formed skill would be of any use to this person right now: null if so,
     * otherwise why not. Unlike [validateSkill] the answer can change, so it may be proposed again.
     */
    open fun worthGrowing(type: String, spec: JSONObject): String? = null
    open fun builtinSkills(): List<SkillDef> = emptyList()

    /** One or two plain sentences about what this seed currently knows. Core reads this. */
    open fun summary(): String = ""
    open fun detail(): JSONObject = JSONObject()
    open fun onReset() {}

    /** The starting lines of this part's playbook: plain guidance it follows and refines. */
    open fun starterPlaybook(): List<String> = emptyList()

    /** Not grouped into one save: on a fresh install that made waking the first part a second slower. */
    fun ensureBuiltins() {
        for (s in builtinSkills()) skills.add(s.id, s.type, s.spec, builtin = true)
        val pb = starterPlaybook()
        if (pb.isEmpty()) return
        val id = Playbook.id(seedId)
        val seen = try { org.json.JSONArray(store.get("starterSeen") ?: "[]") } catch (e: Exception) { org.json.JSONArray() }
        val seenSet = (0 until seen.length()).map { seen.getString(it) }.toMutableSet()
        if (skills.add(id, "playbook", JSONObject().put("lines", org.json.JSONArray(pb)), builtin = true)) {
            seenSet.addAll(pb)
        } else {
            // A newer version added starter lines: append the ones never offered before.
            // Lines the person or the council removed stay removed, because they are in seenSet.
            val fresh = pb.filter { it !in seenSet }
            val cur = skills.get(id)
            if (fresh.isNotEmpty() && cur != null) {
                val lines = cur.spec.optJSONArray("lines") ?: org.json.JSONArray()
                val have = (0 until lines.length()).map { lines.getString(it) }.toSet()
                for (l in fresh) if (l !in have) lines.put(l)
                skills.update(id, JSONObject(cur.spec.toString()).put("lines", lines), "new starter lines")
                journal("Added ${fresh.size} new starter playbook lines.")
            }
            seenSet.addAll(pb)
        }
        if (seenSet.size != seen.length()) store.put("starterSeen", org.json.JSONArray(seenSet.toList()).toString())
        tidyPlaybookOnce()
    }

    /** The lines this part shipped with, in this version or an earlier one. */
    fun starters(): Set<String> {
        val a = try { org.json.JSONArray(store.get("starterSeen") ?: "[]") } catch (e: Exception) { org.json.JSONArray() }
        return (0 until a.length()).map { a.getString(it) }.toSet() + starterPlaybook()
    }

    /** Skills saved under looser rules: switch off the learned ones today's rules wouldn't let in. */
    fun retireUnfit() {
        val unfit = skills.list().filter { !it.builtin && it.type != "playbook" }
            .filter { try { validateSkill(it.type, it.spec) != null } catch (e: Exception) { false } }
        if (unfit.isEmpty()) return
        for (s in unfit) skills.retire(s.id)
        journal("Stopped using skills that were too general to help: ${unfit.joinToString { it.id.substringAfter(':') }}.")
    }

    /**
     * Clean-up of lines the overnight review added before the stricter checks: list numbers,
     * near-duplicates, and lines that are vague, off this part's job or about storing data.
     * Runs once per set of rules. The old version stays in the skill's history.
     */
    private fun tidyPlaybookOnce() {
        if (store.get("playbookTidy") == "2") return
        val id = Playbook.id(seedId)
        val cur = skills.get(id)
        if (cur != null) {
            val arr = cur.spec.optJSONArray("lines") ?: org.json.JSONArray()
            val lines = (0 until arr.length()).map { arr.optString(it) }
            val tidy = Lessons.sweep(seedId, lines, starters())
            if (tidy != lines) {
                skills.update(id, JSONObject(cur.spec.toString()).put("lines", org.json.JSONArray(tidy)), "tidy: numbering, repeats, vague or off-topic lines")
                journal("Tidied the playbook: ${lines.size} lines → ${tidy.size} (removed numbering, repeats and lines too vague or off this part's job).")
            }
        }
        store.put("playbookTidy", "2")
    }

    fun g(key: String): Double = genome[key]
    fun journal(text: String) = store.journal(text)

    /** Propose once: remembers what it already proposed so it doesn't nag Core every day. */
    fun proposeOnce(key: String, proposal: JSONObject, out: MutableList<JSONObject>, cooldownDays: Int = 7) {
        val k = "proposed:$key"
        val last = store.getLong(k, 0L)
        val now = System.currentTimeMillis()
        if (last > now || now - last < cooldownDays * 86_400_000L) return
        store.putNum(k, now)
        proposal.put("key", key)
        out.add(proposal)
        journal("Proposed to ${Seeds.name(proposal.optString("target"))}: ${Proposals.describe(proposal)}")
    }
}

object Proposals {
    fun playbook(target: String, op: String, line: String, index: Int, reason: String): JSONObject =
        JSONObject()
            .put("target", target)
            .put("kind", "playbook")
            .put("edit", JSONObject().put("op", op).put("line", line).put("index", index))
            .put("reason", reason)

    fun param(target: String, key: String, value: Double, reason: String): JSONObject =
        JSONObject()
            .put("target", target)
            .put("kind", "param")
            .put("changes", JSONObject().put(key, value))
            .put("reason", reason)

    fun skill(target: String, def: SkillDef, reason: String): JSONObject =
        JSONObject()
            .put("target", target)
            .put("kind", "skill")
            .put("skill", JSONObject().put("id", def.id).put("type", def.type).put("spec", def.spec))
            .put("reason", reason)

    fun describe(p: JSONObject): String = when (p.optString("kind")) {
        "param" -> {
            val ch = p.optJSONObject("changes") ?: JSONObject()
            ch.keys().asSequence().joinToString { k -> "$k → ${ch.opt(k)}" }
        }
        "skill" -> "new skill " + (p.optJSONObject("skill")?.optString("id") ?: "?")
        "playbook" -> {
            val e = p.optJSONObject("edit") ?: JSONObject()
            when (e.optString("op")) {
                "add" -> "add playbook line \"${e.optString("line")}\""
                "change" -> "change playbook line ${e.optInt("index") + 1} to \"${e.optString("line")}\""
                "remove" -> "remove playbook line ${e.optInt("index") + 1}" + e.optString("was").let { if (it.isBlank()) "" else " \"$it\"" }
                else -> "playbook edit"
            }
        }
        else -> "unknown change"
    }
}
