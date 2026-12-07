package com.ancilla.body

import android.app.Application
import com.ancilla.seed.SeedBrain
import com.ancilla.seed.SeedHost

class BodyApp : Application(), SeedHost {
    override val brain: SeedBrain by lazy { BodyBrain(this) }
}
