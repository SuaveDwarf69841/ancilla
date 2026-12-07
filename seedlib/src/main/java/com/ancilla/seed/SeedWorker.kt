package com.ancilla.seed

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

/** The seed's heartbeat: runs about every 30 minutes, even when the app is closed. */
class SeedWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    override suspend fun doWork(): Result {
        val ctx = applicationContext
        if (!SeedRuntime.isStarted(ctx)) return Result.success()
        val b = SeedRuntime.brain(ctx)
        b.ensureBuiltins()

        try {
            b.tick()
        } catch (e: Exception) {
            b.journal("Tick problem: ${e.javaClass.simpleName}: ${e.message}")
        }
        val now = System.currentTimeMillis()
        b.store.putNum("lastTick", now)

        if (now - b.store.getLong("lastReflect") > SeedRuntime.REFLECT_EVERY_MS) {
            b.store.putNum("lastReflect", now)
            val pruned = b.skills.prune(SeedRuntime.PRUNE_AFTER_USES)
            if (pruned.isNotEmpty()) b.journal("Let go of skills that never helped: ${pruned.joinToString()}")
            try {
                for (p in b.reflect()) Bus.send(ctx, Seeds.CORE, Msg.PROPOSAL, p)
            } catch (e: Exception) {
                b.journal("Reflection problem: ${e.message}")
            }
        }

        SeedRuntime.heartbeat(ctx)
        return Result.success()
    }
}
