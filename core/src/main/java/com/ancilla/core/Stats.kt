package com.ancilla.core

import android.content.ContentValues
import android.content.Context
import com.ancilla.seed.SeedRuntime
import com.ancilla.seed.Seeds
import kotlin.math.max

/**
 * Lifelike progression, in the same style as Daily Log's RPG stats: real-world scales
 * (10 is a beginner, 300 is the very top), about 290 points for a full year of steady effort,
 * gains that slow as you improve, and slow fading when a skill goes unused, like detraining.
 * Points only ever come from real, checked actions, never from opening the app or chatting.
 */
object Stats {
    data class Stat(val key: String, val label: String, val what: String, val unlocks: List<Pair<Int, String>>)

    val ALL = listOf(
        Stat("rest", "Rest", "meeting your sleep need and keeping a regular bedtime (Nightwise, Body)", listOf(
            30 to "Wind-down coach plans weekends too",
            80 to "Sleep-shift plans for early market days",
            150 to "Leaf checks your sleep weekly instead of nightly",
        )),
        Stat("strength", "Strength", "bodyweight sessions logged and progressions earned (Body)", listOf(
            25 to "Leaf adds skill work: handstand and L-sit practice",
            80 to "Weighted and one-arm progressions",
            160 to "Leaf plans training blocks with a deload week",
        )),
        Stat("focus", "Focus", "deep-work blocks finished and topics passed on review", listOf(
            20 to "50-minute focus blocks",
            60 to "90-minute focus blocks",
            120 to "Learning paths can skip ahead after a strong check",
        )),
        Stat("fieldcraft", "Fieldcraft", "specimens identified and confirmed, trips logged (Rock & Gem Guide, field guide)", listOf(
            25 to "Field guide adds streak and hardness drills",
            75 to "New field guide region: grading gem rough",
            160 to "Field guide quizzes you on lookalike minerals",
        )),
        Stat("craft", "Craft", "pieces finished, first-time techniques, cutting designs completed (Workshop)", listOf(
            30 to "Advanced technique paths: bezel setting, faceting",
            90 to "Monthly design challenges",
            180 to "Master-piece planning with a full materials list",
        )),
        Stat("trade", "Trade", "jobs delivered on time and steady sales, never raw revenue (Workshop)", listOf(
            30 to "Cash-flow forecast in the business sidekick",
            90 to "Pricing reviews of slow-moving stock",
            180 to "Season planning for markets",
        )),
    )

    /** Daily Log's own six stats, shown on the tree once Daily Log is connected (read-only). */
    val DAILY_LOG = listOf("Strength", "Vitality", "Agility", "Endurance", "Intellect", "Wisdom")

    const val START = 10.0
    const val TOP = 300.0
    private const val DAY = 86_400_000L

    private fun db(ctx: Context) = (SeedRuntime.brain(ctx, Seeds.CORE) as CoreBrain).db

    /** Current value, with any fading applied for time since the last real gain. */
    fun value(ctx: Context, key: String): Double {
        val d = db(ctx)
        val row = d.readableDatabase.rawQuery("SELECT value, updated, last_gain FROM stats WHERE key = ?", arrayOf(key)).use { c ->
            if (c.moveToFirst()) Triple(c.getDouble(0), c.getLong(1), c.getLong(2)) else null
        } ?: return START
        val (v, updated, lastGain) = row
        val now = System.currentTimeMillis()
        // Fade 0.5% of what's above the start per idle week, only after a week without gains.
        val idleFrom = max(updated, lastGain + 7 * DAY)
        if (now <= idleFrom) return v
        val weeks = (now - idleFrom).toDouble() / (7 * DAY)
        val faded = START + (v - START) * Math.pow(0.995, weeks)
        save(ctx, key, faded, lastGain)
        return faded
    }

    private fun save(ctx: Context, key: String, v: Double, lastGain: Long) {
        db(ctx).writableDatabase.insertWithOnConflict("stats", null, ContentValues().apply {
            put("key", key); put("value", v); put("updated", System.currentTimeMillis()); put("last_gain", lastGain)
        }, net.zetetic.database.sqlcipher.SQLiteDatabase.CONFLICT_REPLACE)
    }

    /**
     * Award points for a checked action. [base] is the size of the action on a fresh stat;
     * real gain shrinks as the stat rises, like real training. Returns the gain.
     */
    fun award(ctx: Context, key: String, base: Double, why: String): Double {
        if (ALL.none { it.key == key }) return 0.0
        val v = value(ctx, key)
        val room = ((TOP + 20 - v) / (TOP + 20 - START)).coerceIn(0.05, 1.0)
        val gain = base * room
        val next = (v + gain).coerceAtMost(TOP)
        save(ctx, key, next, System.currentTimeMillis())
        db(ctx).writableDatabase.insert("stat_log", null, ContentValues().apply {
            put("ts", System.currentTimeMillis()); put("key", key); put("delta", gain); put("why", why.take(120))
        })
        val before = ALL.first { it.key == key }.unlocks.filter { v < it.first && next >= it.first }
        for ((at, what) in before) {
            com.ancilla.seed.Nudge.post(ctx, Seeds.CORE, "${label(key)} reached $at. Unlocked: $what.", kind = "stat", urgent = true)
        }
        return gain
    }

    fun label(key: String) = ALL.firstOrNull { it.key == key }?.label ?: key

    fun log(ctx: Context, n: Int): List<Triple<Long, String, String>> =
        db(ctx).readableDatabase.rawQuery("SELECT ts, key, delta, why FROM stat_log ORDER BY id DESC LIMIT ?", arrayOf(n.toString())).use { c ->
            val out = ArrayList<Triple<Long, String, String>>()
            while (c.moveToNext()) out.add(Triple(c.getLong(0), label(c.getString(1)), String.format("+%.1f  %s", c.getDouble(2), c.getString(3))))
            out
        }

    /** The skill tree as text: one branch per stat, with the next real unlock. */
    fun tree(ctx: Context, dailyLog: Map<String, Double>): String {
        val sb = StringBuilder()
        if (dailyLog.isNotEmpty()) {
            sb.append("Body and mind (from Daily Log)\n")
            for (k in DAILY_LOG) dailyLog[k]?.let { sb.append("  ├ ").append(k).append("  ").append(bar(it)).append(String.format("  %.0f\n", it)) }
            sb.append("\n")
        }
        for (s in ALL) {
            val v = value(ctx, s.key)
            sb.append(s.label).append("  ").append(bar(v)).append(String.format("  %.1f\n", v))
            sb.append("  └ from ").append(s.what).append("\n")
            val next = s.unlocks.firstOrNull { v < it.first }
            val got = s.unlocks.filter { v >= it.first }
            for ((at, what) in got) sb.append("    ✓ ").append(at).append(": ").append(what).append("\n")
            if (next != null) sb.append("    ○ ").append(next.first).append(": ").append(next.second).append("\n")
            sb.append("\n")
        }
        return sb.toString().trimEnd()
    }

    private fun bar(v: Double): String {
        val filled = ((v / TOP) * 20).toInt().coerceIn(0, 20)
        return "▕" + "█".repeat(filled) + "░".repeat(20 - filled) + "▏"
    }
}
