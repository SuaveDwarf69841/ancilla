package com.ancilla.memory

import android.app.Application
import com.ancilla.seed.SeedBrain
import com.ancilla.seed.SeedHost

class MemoryApp : Application(), SeedHost {
    override val brain: SeedBrain by lazy { MemoryBrain(this) }
}
