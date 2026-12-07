package com.ancilla.core

import android.app.Application
import com.ancilla.seed.SeedBrain
import com.ancilla.seed.SeedHost

class CoreApp : Application(), SeedHost {
    override val brain: SeedBrain by lazy { CoreBrain(this) }
}
