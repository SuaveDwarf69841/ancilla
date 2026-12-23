package com.ancilla.seed

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import kotlin.math.round

/**
 * The shared, locked runtime of every seed: starting, heartbeats, and the
 * change protocol (apply / rollback / reset). Seeds can change their genome and
 * skills, but nothing in this file.
 */
object SeedRuntime {
    const val TICK_MINUTES = 30L
    const val MAX_SKILLS = 60
    const val PRUNE_AFTER_USES = 21
    const val REFLECT_EVERY_MS = 20L * 60 * 60 * 1000

    /** The brain of the part that [ctx] belongs to (a part's own context, or one of its screens). */
    fun brain(ctx: Context): SeedBrain = brain(ctx, seedOf(ctx))

    fun brain(ctx: Context, seedId: String): SeedBrain = (ctx.applicationContext as SeedHost).brain(seedId)

    /** The context a part's brain was built with; messages sent with it come from that part. */
    fun seedContext(ctx: Context, seedId: String): Context = brain(ctx, seedId).ctx

    /** Which part is speaking: a part's own context, or a screen that belongs to one part. */
    fun seedOf(ctx: Context): String = when (ctx) {
        is SeedContext -> ctx.seedId
        is SeedActivity -> ctx.seedId
        else -> throw IllegalArgumentException("Not a part's context: ${ctx.javaClass.name}")
    }

    fun isStarted(ctx: Context): Boolean = brain(ctx).store.get("started") != null

    fun start(ctx: Context) {
        val b = brain(ctx)
        b.ensureBuiltins()
        val first = b.store.get("started") == null
        if (first) {
            b.store.putNum("started", System.currentTimeMillis())
            b.journal("${b.displayName} seed planted.")
        }
        val wm = WorkManager.getInstance(ctx)
        wm.enqueueUniquePeriodicWork(
            "seed-tick",
            ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<SeedWorker>(TICK_MINUTES, TimeUnit.MINUTES).build()
        )
        // Waking a part that is already running normally needs nothing more, and must never cancel a run in progress.
        val idle = System.currentTimeMillis() - b.store.getLong("lastTick")
        if (first || idle > 2 * TICK_MINUTES * 60_000L) tickSoon(ctx, ExistingWorkPolicy.KEEP)
    }

    /** Give this part a turn right away (e.g. after the person grants a permission). */
    fun tickNow(ctx: Context) = tickSoon(ctx, ExistingWorkPolicy.APPEND_OR_REPLACE)

    /** One extra turn for this part alone. */
    private fun tickSoon(ctx: Context, policy: ExistingWorkPolicy) {
        val id = seedOf(ctx)
        WorkManager.getInstance(ctx).enqueueUniqueWork("seed-now-${Seeds.short(id)}", policy,
            OneTimeWorkRequestBuilder<SeedWorker>().setInputData(workDataOf(SeedWorker.PART to id)).build())
    }

    fun statusPayload(b: SeedBrain): JSONObject = JSONObject()
        .put("seed", b.displayName)
        .put("started", b.store.get("started") != null)
        .put("version", b.genome.version())
        .put("fitness", round(safeFitness(b) * 1000) / 1000)
        .put("skills", b.skills.count())
        .put("lastTick", b.store.getLong("lastTick"))
        .put("summary", safe { b.summary() } ?: "")
        .put("genome", JSONObject(b.genome.values()))
        .put("detail", safe { b.detail() } ?: JSONObject())

    fun heartbeat(ctx: Context) {
        Bus.send(ctx, Seeds.CORE, Msg.HEARTBEAT, statusPayload(brain(ctx)))
    }

    suspend fun dispatch(ctx: Context, msg: SeedMessage): JSONObject? {
        val b = brain(ctx)
        val fromCore = msg.from == Seeds.CORE
        return when (msg.type) {
            Msg.WAKE -> {
                start(ctx); ok()
            }
            Msg.STATUS -> statusPayload(b)
            Msg.JOURNAL -> {
                val limit = msg.payload.optInt("limit", 40).coerceIn(1, 500)
                val arr = JSONArray()
                for ((ts, text) in b.store.journalList(limit)) arr.put(JSONObject().put("ts", ts).put("text", text))
                JSONObject().put("seed", b.displayName).put("entries", arr)
            }
            Msg.VERDICT -> {
                // Declined for a temporary reason (busy, daily limit): forget that we proposed it,
                // so the next daily reflection proposes it again. Accepted or permanently declined:
                // never propose it again. (If no verdict arrives, it is retried after a week.)
                val key = msg.payload.optString("key")
                if (fromCore && key.isNotBlank()) {
                    if (msg.payload.optBoolean("retry")) b.store.delete("proposed:$key")
                    else b.store.putNum("proposed:$key", Long.MAX_VALUE / 2)
                }
                null
            }
            Msg.APPLY -> if (fromCore) apply(b, msg.payload) else err("only Core may apply changes")
            Msg.ROLLBACK -> if (fromCore) rollback(b, msg.payload) else err("only Core may roll back")
            Msg.RESET -> if (fromCore) {
                b.genome.reset()
                b.skills.clearLearned()
                b.ensureBuiltins()
                b.onReset()
                b.journal("Evolution reset: back to the original seed.")
                ok()
            } else err("only Core may reset")
            else -> b.handle(msg)
        }
    }

    private fun apply(b: SeedBrain, p: JSONObject): JSONObject {
        val reason = p.optString("reason")
        when (p.optString("kind")) {
            "param" -> {
                val changes = p.optJSONObject("changes") ?: return err("missing changes")
                b.genome.validate(changes)?.let { return err(it) }
                val prev = b.genome.version()
                val v = b.genome.apply(changes, reason)
                if (!safeSelfTest(b)) {
                    b.genome.rollbackTo(prev)
                    b.journal("Refused change ${Proposals.describe(p)}: self-test failed, reverted.")
                    return err("self-test failed; reverted")
                }
                b.journal("Genome v$v: ${Proposals.describe(p)} — $reason")
                return ok().put("version", v).put("prevVersion", prev)
            }
            "skill" -> {
                val s = p.optJSONObject("skill") ?: return err("missing skill")
                val id = s.optString("id")
                val type = s.optString("type")
                val spec = s.optJSONObject("spec") ?: JSONObject()
                if (id.isBlank() || id.length > 120) return err("bad skill id")
                if (b.skills.exists(id)) return err("already has skill $id")
                if (b.skills.count() >= MAX_SKILLS) return err("skill limit reached")
                b.validateSkill(type, spec)?.let { return err(it) }
                b.skills.add(id, type, spec)
                if (!safeSelfTest(b)) {
                    b.skills.remove(id)
                    return err("self-test failed; skill removed")
                }
                b.journal("Grew a new skill: $id — $reason")
                return ok().put("skillId", id)
            }
            "playbook" -> {
                val id = p.optString("skillId", Playbook.id(b.seedId))
                val edit = p.optJSONObject("edit") ?: return err("missing edit")
                if (edit.has("line")) edit.put("line", Playbook.clean(edit.optString("line")))
                val cur = Playbook.lines(b)
                Lessons.editProblem(b.seedId, cur, b.starters(), edit.optString("op"), edit.optString("line"), edit.optInt("index", -1), edit.optString("was"))
                    ?.let { return err(it) }
                val next = Playbook.applyEdit(cur, edit) ?: return err("edit doesn't fit the playbook")
                Playbook.check(next)?.let { return err("locked test failed: $it") }
                val prev = JSONObject().put("lines", org.json.JSONArray(cur))
                b.skills.update(id, JSONObject().put("lines", org.json.JSONArray(next)), reason)
                if (!safeSelfTest(b)) {
                    b.skills.update(id, prev, "self-test failed; reverted")
                    return err("self-test failed; reverted")
                }
                b.journal("Playbook: ${Proposals.describe(p)} — $reason")
                return ok().put("playbookPrev", prev.toString()).put("skillId", "")
            }
            else -> return err("unknown kind of change")
        }
    }

    private fun rollback(b: SeedBrain, p: JSONObject): JSONObject {
        if (p.has("playbookPrev")) {
            val prev = try { JSONObject(p.getString("playbookPrev")) } catch (e: Exception) { null }
            if (prev != null) {
                // The earlier version may predate a clean-up; don't bring poor lines back with it.
                prev.optJSONArray("lines")?.let { a ->
                    prev.put("lines", JSONArray(Lessons.sweep(b.seedId, (0 until a.length()).map { a.optString(it) }, b.starters())))
                }
                b.skills.update(Playbook.id(b.seedId), prev, "rolled back by Core")
                b.journal("Core rolled back a playbook edit (it made things worse).")
            }
        }
        if (p.optString("skillId").isNotBlank()) {
            val id = p.getString("skillId")
            b.skills.remove(id)
            b.journal("Core rolled back skill $id (it made things worse).")
        }
        if (p.has("prevVersion")) {
            val v = p.getInt("prevVersion")
            b.genome.rollbackTo(v)
            b.journal("Core rolled genome back to v$v (the change made things worse).")
        }
        return ok()
    }

    private fun safeSelfTest(b: SeedBrain): Boolean = try { b.selfTest() } catch (e: Exception) { false }
    private fun safeFitness(b: SeedBrain): Double =
        try { b.fitness().takeIf { !it.isNaN() }?.coerceIn(0.0, 1.0) ?: 0.5 } catch (e: Exception) { 0.5 }

    private inline fun <T> safe(block: () -> T): T? = try { block() } catch (e: Exception) { null }

    fun ok(): JSONObject = JSONObject().put("ok", true)
    fun err(why: String): JSONObject = JSONObject().put("ok", false).put("error", why)
}
