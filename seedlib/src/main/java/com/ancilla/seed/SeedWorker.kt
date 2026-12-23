package com.ancilla.seed

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalTime

/**
 * Leaf's heartbeat: about every 30 minutes, even when the app is closed, each started part takes a turn.
 * Only one run works at a time. If Android stops a run, the next one starts with the parts that missed out,
 * because a part that has just had its turn is skipped.
 */
class SeedWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    override suspend fun doWork(): Result = turn.withLock {
        val app = applicationContext
        // Things you asked for at a set time, in case their alarm was missed.
        try { Later.check(app) } catch (e: Exception) { SeedRuntime.brain(app, Seeds.CORE).journal("Reminder problem: ${e.message}") }
        if (Policy.paused(app)) {
            // Paused means no reading at all; only undo Leaf's own Do Not Disturb in the morning.
            if (LocalTime.now().hour in 5..11) Dnd.off(app, "winddown")
            return@withLock Result.success()
        }
        val only = inputData.getString(PART)
        for (id in Seeds.TICK_ORDER) {
            if (only != null && id != only) continue
            val ctx = SeedRuntime.seedContext(app, id)
            if (!SeedRuntime.isStarted(ctx)) continue
            val since = System.currentTimeMillis() - SeedRuntime.brain(ctx).store.getLong("lastTick")
            if (only == null && since in 0 until JUST_NOW_MS) continue
            try {
                tickOne(ctx)
            } catch (e: CancellationException) {
                throw e // Android stopped the background run; it simply runs again later.
            } catch (e: Exception) {
                SeedRuntime.brain(ctx).journal("Tick problem: ${e.javaClass.simpleName}: ${e.message}")
            }
        }
        Result.success()
    }

    private suspend fun tickOne(ctx: Context) {
        val b = SeedRuntime.brain(ctx)
        b.ensureBuiltins()

        try {
            b.tick()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            b.journal("Tick problem: ${e.javaClass.simpleName}: ${e.message}")
        }
        val now = System.currentTimeMillis()
        b.store.putNum("lastTick", now)

        if (now - b.store.getLong("lastReflect") > SeedRuntime.REFLECT_EVERY_MS) {
            b.retireUnfit()
            val pruned = b.skills.prune(SeedRuntime.PRUNE_AFTER_USES)
            if (pruned.isNotEmpty()) b.journal("Let go of skills that never helped: ${pruned.joinToString()}")
            try {
                for (p in b.reflect()) Bus.send(ctx, Seeds.CORE, Msg.PROPOSAL, p)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                b.journal("Reflection problem: ${e.message}")
            }
            // Only now is it done; a run stopped above reflects again next time.
            b.store.putNum("lastReflect", now)
        }

        SeedRuntime.heartbeat(ctx)
    }

    companion object {
        /** Input: tick just this part, even if it had a turn a moment ago. */
        const val PART = "part"
        private const val JUST_NOW_MS = 10 * 60_000L
        private val turn = Mutex()
    }
}
