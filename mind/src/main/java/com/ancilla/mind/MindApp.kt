package com.ancilla.mind

import android.app.Application
import com.ancilla.seed.SeedBrain
import com.ancilla.seed.SeedHost

class MindApp : Application(), SeedHost {
    override val brain: SeedBrain by lazy { MindBrain(this) }
}
