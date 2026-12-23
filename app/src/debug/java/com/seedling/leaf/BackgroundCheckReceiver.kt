package com.seedling.leaf

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.ancilla.core.NightWorker
import com.ancilla.core.Reminders
import com.ancilla.mind.Focus
import com.ancilla.seed.Later
import com.ancilla.seed.Policy
import com.ancilla.seed.SeedRuntime
import com.ancilla.seed.Seeds
import kotlinx.coroutines.delay

/** Debug builds only: lets .github/scripts/background_check.py set things going and read back what happened. */
class BackgroundCheckReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val pending = goAsync()
        Thread {
            try { run(ctx.applicationContext, intent) } catch (e: Throwable) { Log.e(TAG, "problem", e) } finally { pending.finish() }
        }.start()
    }

    private fun run(ctx: Context, intent: Intent) {
        val core = SeedRuntime.brain(ctx, Seeds.CORE)
        when (intent.getStringExtra("do")) {
            "wake" -> {
                for (id in Seeds.ALL) SeedRuntime.start(SeedRuntime.seedContext(ctx, id))
                NightWorker.schedule(ctx)
            }
            "remind" -> Reminders.add(ctx, intent.getIntExtra("minutes", 1).toLong(), intent.getStringExtra("text") ?: "Reminder")
            "focus" -> Focus.start(SeedRuntime.seedContext(ctx, Seeds.MIND), 5, "check")
            "pause" -> Policy.setPaused(ctx, intent.getBooleanExtra("on", true))
            // Log every step of the night, and take a long time over one of them.
            "watch" -> {
                val slow = intent.getStringExtra("slow")
                NightWorker.onStep = { key -> Log.i(TAG, "step $key"); if (key == slow) delay(60_000) }
            }
        }
        Log.i(TAG, "night ${core.store.get(NightWorker.KEY)}")
        Log.i(TAG, "later ${Later.all(ctx).joinToString { it.id }}")
        for (id in Seeds.ALL) {
            val st = SeedRuntime.brain(ctx, id).store
            Log.i(TAG, "tick ${Seeds.short(id)} ${st.getLong("lastTick")}")
            for ((_, t) in st.journalList(15)) Log.i(TAG, "journal ${Seeds.short(id)}: ${t.lineSequence().first()}")
        }
        Log.i(TAG, "end ${intent.getStringExtra("tag")}")
    }

    private companion object { const val TAG = "LeafCheck" }
}
