package com.seedling.leaf

import android.app.Application
import com.ancilla.body.BodyBrain
import com.ancilla.core.Backup
import com.ancilla.core.CoreBrain
import com.ancilla.core.MainActivity
import com.ancilla.core.NightWorker
import com.ancilla.knowledge.KnowledgeBrain
import com.ancilla.memory.MemoryBrain
import com.ancilla.mind.MindBrain
import com.ancilla.seed.SeedBrain
import com.ancilla.seed.SeedContext
import com.ancilla.seed.SeedHost
import com.ancilla.seed.Nudge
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
        try {
            if (brain(Seeds.CORE).store.get("started") != null) NightWorker.schedule(this)
        } catch (e: Exception) { }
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
