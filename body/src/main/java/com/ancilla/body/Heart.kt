package com.ancilla.body

/** Sunday: resting heart rate this week against the three weeks before. */
object Heart {
    /** Readings a watch can't really mean as resting (0 from a missed sync, or a spike while moving). */
    fun plausible(xs: List<Double>) = xs.filter { it in 30.0..120.0 }

    fun weekLine(thisWeekRaw: List<Double>, beforeRaw: List<Double>): String? {
        val thisWeek = plausible(thisWeekRaw)
        val before = plausible(beforeRaw)
        if (thisWeek.size < 3) return null
        val now = thisWeek.average()
        val head = "Resting heart rate this week: ${Math.round(now)} bpm"
        if (before.size < 7) return "$head."
        val was = before.average()
        val d = now - was
        return head + when {
            d >= 5 -> ", ${Math.round(d)} above your usual ${Math.round(was)}. Worth an easier few days if you feel run down."
            d <= -3 -> ", down from your usual ${Math.round(was)}. Your fitness is showing."
            else -> ", close to your usual ${Math.round(was)}."
        }
    }
}
