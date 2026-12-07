package com.ancilla.seed

import android.content.ContentValues
import android.content.Context

/**
 * Leaf's mascot inside your own apps. A notice only goes to an app that already holds that
 * kind of information (Leaf never shows sleep details inside Workshop, or business inside
 * Daily Log), and only if you switched Leaf on for that app. The app picks notices up from
 * Leaf's notice door (see LeafConnect in the app module) and draws the bubble itself.
 */
object Mascot {
    const val NIGHTWISE = "nightwise"
    const val DAILY_LOG = "dailylog"
    const val ROCK_GEM = "rockgem"
    const val WORKSHOP = "workshop"

    val APPS = linkedMapOf(
        NIGHTWISE to "Nightwise",
        DAILY_LOG to "Daily Log",
        ROCK_GEM to "Rock & Gem Guide",
        WORKSHOP to "Workshop",
    )

    /** Which app may show a notice of this kind. Locked privacy rule. */
    private val HOME = mapOf(
        "sleep" to NIGHTWISE, "winddown" to NIGHTWISE, "bedtime" to NIGHTWISE,
        "water" to DAILY_LOG, "food" to DAILY_LOG, "workout" to DAILY_LOG, "habit" to DAILY_LOG, "verse" to DAILY_LOG,
        "rock" to ROCK_GEM, "field" to ROCK_GEM, "trip" to ROCK_GEM,
        "business" to WORKSHOP, "job" to WORKSHOP, "stock" to WORKSHOP,
    )

    fun enabled(ctx: Context, app: String): Boolean = SeedStore.get(ctx, Seeds.CORE).get("mascot:$app") == "1"
    fun setEnabled(ctx: Context, app: String, on: Boolean) = SeedStore.get(ctx, Seeds.CORE).put("mascot:$app", if (on) "1" else "0")

    fun offer(ctx: Context, part: String, kind: String, text: String) {
        val app = HOME[kind] ?: return
        if (!enabled(ctx, app)) return
        val mood = when {
            java.time.LocalTime.now().hour >= 21 || java.time.LocalTime.now().hour < 6 -> "sleepy"
            kind in setOf("job", "bedtime", "winddown") -> "bright"
            else -> "calm"
        }
        LeafDb.get(ctx).writableDatabase.insert("notices", null, ContentValues().apply {
            put("ts", System.currentTimeMillis()); put("app", app); put("text", text.take(160)); put("mood", mood); put("status", "new")
        })
    }

    /** Notices waiting for an app; marks them delivered. */
    fun take(ctx: Context, app: String): List<Triple<Long, String, String>> {
        val w = LeafDb.get(ctx).writableDatabase
        val dayAgo = System.currentTimeMillis() - 86_400_000L
        val out = w.rawQuery(
            "SELECT id, text, mood FROM notices WHERE app = ? AND status = 'new' AND ts > ? ORDER BY id LIMIT 3",
            arrayOf(app, dayAgo.toString())
        ).use { c ->
            val l = ArrayList<Triple<Long, String, String>>()
            while (c.moveToNext()) l.add(Triple(c.getLong(0), c.getString(1), c.getString(2)))
            l
        }
        for ((id, _, _) in out) w.execSQL("UPDATE notices SET status = 'delivered' WHERE id = ?", arrayOf<Any>(id))
        return out
    }
}
