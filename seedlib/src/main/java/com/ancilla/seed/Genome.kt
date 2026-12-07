package com.ancilla.seed

import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.round

/**
 * A gene is one adjustable number in a seed. The default and the min/max bounds are
 * written in code, which is the locked core: seeds can move a gene within its bounds,
 * but can never change the bounds themselves.
 */
data class Gene(val key: String, val default: Double, val min: Double, val max: Double)

/** The mutable layer of a seed: versioned, bounded, and always reversible. */
class Genome(private val store: SeedStore, private val genes: List<Gene>) {
    private val byKey = genes.associateBy { it.key }
    @Volatile private var cache: Pair<Int, Map<String, Double>>? = null

    @Synchronized
    private fun current(): Pair<Int, Map<String, Double>> {
        cache?.let { return it }
        val latest = store.latestGenome()
        val version = latest?.first ?: 0
        val json = latest?.second
        val values = genes.associate { g ->
            val raw = json?.optDouble(g.key, g.default) ?: g.default
            g.key to (if (raw.isNaN()) g.default else raw.coerceIn(g.min, g.max))
        }
        return (version to values).also { cache = it }
    }

    fun version(): Int = current().first
    fun values(): Map<String, Double> = current().second

    operator fun get(key: String): Double =
        values()[key] ?: throw IllegalArgumentException("Unknown gene $key")

    /** The value a gene would have after a nudge, or null if it can't move (at its bound). */
    fun nudge(key: String, delta: Double): Double? {
        val g = byKey[key] ?: return null
        val cur = get(key)
        val next = round((cur + delta).coerceIn(g.min, g.max) * 10_000) / 10_000
        return if (abs(next - cur) < 1e-9) null else next
    }

    fun validate(changes: JSONObject): String? {
        if (changes.length() == 0) return "no changes"
        for (k in changes.keys()) {
            val g = byKey[k] ?: return "unknown gene '$k'"
            val v = changes.optDouble(k, Double.NaN)
            if (v.isNaN() || v < g.min || v > g.max) return "'$k'=$v is outside its locked bounds ${g.min}..${g.max}"
        }
        return null
    }

    @Synchronized
    fun apply(changes: JSONObject, reason: String): Int {
        val next = JSONObject()
        values().forEach { (k, v) -> next.put(k, v) }
        for (k in changes.keys()) next.put(k, changes.getDouble(k))
        val v = store.saveGenome(next, reason)
        cache = null
        return v
    }

    @Synchronized
    fun rollbackTo(version: Int) {
        store.deleteGenomeAbove(version)
        cache = null
    }

    @Synchronized
    fun reset() {
        store.clearGenome()
        cache = null
    }
}
