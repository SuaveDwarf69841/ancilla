package com.ancilla.body

/** Evening: when the last few nights fell well short of what you usually sleep, say so once. */
object SleepDebt {
    /** What you usually get on nights you slept well enough: the upper half of the last four weeks, never under 7 h. */
    fun need(month: List<Double>): Double {
        if (month.size < 7) return 7.5
        val s = month.sorted()
        return s.subList(s.size / 2, s.size).average().coerceIn(7.0, 9.0)
    }

    fun line(last3: List<Double>, need: Double): String? {
        if (last3.size < 3) return null
        val short = last3.sumOf { (need - it).coerceAtLeast(0.0) }
        if (short < 2.0) return null
        val h = Math.round(short * 2) / 2.0
        val hs = if (h == Math.floor(h)) "${h.toInt()}" else "$h"
        return "You're about $hs h short over the last three nights. An earlier night tonight would help more than anything else."
    }
}
