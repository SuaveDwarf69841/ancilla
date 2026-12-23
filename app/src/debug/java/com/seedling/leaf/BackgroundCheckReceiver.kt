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
        if (intent.getBooleanExtra("turns", false)) logUnlocks()
        val core = SeedRuntime.brain(ctx, Seeds.CORE)
        when (intent.getStringExtra("do")) {
            "wake" -> {
                for (id in Seeds.ALL) { SeedRuntime.start(SeedRuntime.seedContext(ctx, id)); Log.i(TAG, "woke ${Seeds.short(id)}") }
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
        // For the speed check: when has every part also had its first turn?
        if (intent.getBooleanExtra("turns", false)) {
            val waiting = Seeds.ALL.toMutableList()
            for (i in 0 until 450) {
                waiting.removeAll { id -> (SeedRuntime.brain(ctx, id).store.getLong("lastTick") > 0).also { if (it) Log.i(TAG, "turn ${Seeds.short(id)}") } }
                if (waiting.isEmpty()) { Log.i(TAG, "all turns"); break }
                Thread.sleep(100)
            }
        }
    }

    /** Which of Leaf's code makes a database connection open, for the speed check: opening one is the slow part. */
    private fun logUnlocks() = Thread {
        val last = HashMap<Long, String>()
        val end = System.currentTimeMillis() + 8_000
        while (System.currentTimeMillis() < end) {
            for ((t, st) in Thread.getAllStackTraces()) {
                val opening = st.any { it.className.endsWith("SQLiteConnection") && it.methodName == "open" }
                val by = if (opening) st.filter { "com.ancilla" in it.className || "com.seedling" in it.className }.take(5).joinToString(" < ") { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" } else ""
                if (by != last.put(t.id, by) && by.isNotEmpty()) Log.i(TAG, "opening ${t.name}: $by")
            }
            Thread.sleep(40)
        }
    }.start()

    private companion object { const val TAG = "LeafCheck" }
}
