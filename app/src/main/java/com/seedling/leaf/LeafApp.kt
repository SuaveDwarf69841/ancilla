package com.seedling.leaf

import android.app.Activity
import android.app.Application
import android.content.ComponentCallbacks2
import android.os.Bundle
import com.ancilla.body.BodyBrain
import com.ancilla.core.Backup
import com.ancilla.core.CoreBrain
import com.ancilla.core.LockActivity
import com.ancilla.core.MainActivity
import com.ancilla.core.NightWorker
import com.ancilla.core.Photos
import com.ancilla.core.Reminders
import com.ancilla.knowledge.KnowledgeBrain
import com.ancilla.memory.MemoryBrain
import com.ancilla.mind.Focus
import com.ancilla.mind.MindBrain
import com.ancilla.seed.Ai
import com.ancilla.seed.AppLock
import com.ancilla.seed.Later
import com.ancilla.seed.SeedBrain
import com.ancilla.seed.SeedContext
import com.ancilla.seed.SeedHost
import com.ancilla.seed.Nudge
import com.ancilla.seed.Offers
import com.ancilla.seed.Seeds

/** The one Leaf app. It holds the brains of all five parts and hands each its own labelled context. */
class LeafApp : Application(), SeedHost {
    private val brains = HashMap<String, SeedBrain>()

    override fun onCreate() {
        super.onCreate()
        // The moment between closing and reopening Leaf after a restore: no part may open its data here.
        if (getProcessName() != packageName) return
        // A restore you confirmed is swapped in before any database opens.
        try { if (!Backup.atStart(this)) synchronized(brains) { brains.clear() } } catch (e: Exception) { }
        Nudge.openActivity = MainActivity::class.java
        AppLock.screen = LockActivity::class.java
        registerActivityLifecycleCallbacks(AppLock.watch)
        registerActivityLifecycleCallbacks(Showing())
        registerActivityLifecycleCallbacks(object : OfferWatch() {
            override fun onActivityCreated(a: Activity, saved: Bundle?) { if (saved == null) try { Offers.opened(a) } catch (e: Exception) { } }
        })
        try {
            if (brain(Seeds.CORE).store.get("started") != null) NightWorker.schedule(this)
        } catch (e: Exception) { }
        // Reminders and focus timers: set their alarm again, and run any that were missed.
        Later.on(Reminders.KIND) { ctx, item -> Reminders.fire(ctx, item) }
        Later.on(Focus.KIND) { ctx, item -> Focus.end(ctx, item.data.optLong("id")); true }
        Thread {
            try { Later.check(this) } catch (e: Exception) { }
            Photos.tidy(this)
        }.start()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) Ai.giveBackMemory()
    }

    /** Tells the AI engine whether any of Leaf's screens are showing. */
    private class Showing : ActivityLifecycleCallbacks {
        private var count = 0
        override fun onActivityStarted(a: Activity) { if (count++ == 0) Ai.setOnScreen(true) }
        override fun onActivityStopped(a: Activity) { if (--count == 0) Ai.setOnScreen(false) }
        override fun onActivityCreated(a: Activity, b: Bundle?) {}
        override fun onActivityResumed(a: Activity) {}
        override fun onActivityPaused(a: Activity) {}
        override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
        override fun onActivityDestroyed(a: Activity) {}
    }

    override fun brain(seedId: String): SeedBrain = synchronized(brains) {
        brains.getOrPut(seedId) {
            val ctx = SeedContext(this, seedId)
            when (seedId) {
                Seeds.CORE -> CoreBrain(ctx)
                Seeds.MEMORY -> MemoryBrain(ctx)
                Seeds.BODY -> BodyBrain(ctx)
                Seeds.MIND -> MindBrain(ctx)
                Seeds.KNOWLEDGE -> KnowledgeBrain(ctx)
                else -> throw IllegalArgumentException("No such part: $seedId")
            }
        }
    }
}

/** Notices when a screen is opened from a scroll break, so Leaf learns which offers you take up. */
private abstract class OfferWatch : Application.ActivityLifecycleCallbacks {
    override fun onActivityStarted(a: Activity) {}
    override fun onActivityResumed(a: Activity) {}
    override fun onActivityPaused(a: Activity) {}
    override fun onActivityStopped(a: Activity) {}
    override fun onActivitySaveInstanceState(a: Activity, out: Bundle) {}
    override fun onActivityDestroyed(a: Activity) {}
}
