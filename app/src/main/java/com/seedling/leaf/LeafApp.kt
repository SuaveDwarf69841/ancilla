package com.seedling.leaf

import android.app.Application
import com.ancilla.body.BodyBrain
import com.ancilla.core.CoreBrain
import com.ancilla.knowledge.KnowledgeBrain
import com.ancilla.memory.MemoryBrain
import com.ancilla.mind.MindBrain
import com.ancilla.seed.SeedBrain
import com.ancilla.seed.SeedContext
import com.ancilla.seed.SeedHost
import com.ancilla.seed.Seeds

/** The one Leaf app. It holds the brains of all five parts and hands each its own labelled context. */
class LeafApp : Application(), SeedHost {
    private val brains = HashMap<String, SeedBrain>()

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
