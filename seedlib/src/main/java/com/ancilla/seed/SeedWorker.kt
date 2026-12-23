package com.ancilla.seed

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

/** Leaf's heartbeat: about every 30 minutes, even when the app is closed, each started part takes a turn. */
class SeedWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    override suspend fun doWork(): Result {
        for (id in Seeds.TICK_ORDER) {
            val ctx = SeedRuntime.seedContext(applicationContext, id)
            if (!SeedRuntime.isStarted(ctx)) continue
            try {
                tickOne(ctx)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e // Android stopped the background run; it simply runs again later.
            } catch (e: Exception) {
                SeedRuntime.brain(ctx).journal("Tick problem: ${e.javaClass.simpleName}: ${e.message}")
            }
        }
        return Result.success()
    }

    private suspend fun tickOne(ctx: Context) {
        val b = SeedRuntime.brain(ctx)
        b.ensureBuiltins()

        try {
            b.tick()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            b.journal("Tick problem: ${e.javaClass.simpleName}: ${e.message}")
        }
        val now = System.currentTimeMillis()
        b.store.putNum("lastTick", now)

        if (now - b.store.getLong("lastReflect") > SeedRuntime.REFLECT_EVERY_MS) {
            b.store.putNum("lastReflect", now)
            b.retireUnfit()
            val pruned = b.skills.prune(SeedRuntime.PRUNE_AFTER_USES)
            if (pruned.isNotEmpty()) b.journal("Let go of skills that never helped: ${pruned.joinToString()}")
            try {
                for (p in b.reflect()) Bus.send(ctx, Seeds.CORE, Msg.PROPOSAL, p)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                b.journal("Reflection problem: ${e.message}")
            }
        }

        SeedRuntime.heartbeat(ctx)
    }
}
