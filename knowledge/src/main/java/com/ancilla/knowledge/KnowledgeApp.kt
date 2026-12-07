package com.ancilla.knowledge

import android.app.Application
import com.ancilla.seed.SeedBrain
import com.ancilla.seed.SeedHost

class KnowledgeApp : Application(), SeedHost {
    override val brain: SeedBrain by lazy { KnowledgeBrain(this) }
}
