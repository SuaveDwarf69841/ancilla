package com.ancilla.mind

import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.pm.ApplicationInfo
import com.ancilla.seed.Policy
import com.ancilla.seed.Seeds
import org.json.JSONObject

/**
 * Which apps count as scrolling. Feeds do by default. Messaging doesn't, because talking to someone
 * isn't drifting, and neither do video, games or news until you say so. Only the app's name is used.
 */
object ScrollApps {
    private const val KEY = "scroll:apps"

    private val FEEDS = listOf(
        "com.instagram", "com.zhiliaoapp", "com.ss.android.ugc", "com.facebook.katana", "com.facebook.lite", "com.reddit",
        "com.twitter", "com.snapchat", "com.pinterest", "com.tumblr", "com.linkedin", "com.bereal", "xyz.blueskyweb",
    )
    private val TALKING = listOf(
        "com.whatsapp", "com.facebook.orca", "com.facebook.mlite", "org.telegram", "com.discord", "com.google.android.apps.messaging",
        "com.samsung.android.messaging", "org.thoughtcrime.securesms", "com.viber", "jp.naver.line", "com.tencent.mm",
    )
    private val OFFERED = setOf(ApplicationInfo.CATEGORY_SOCIAL, ApplicationInfo.CATEGORY_VIDEO, ApplicationInfo.CATEGORY_GAME, ApplicationInfo.CATEGORY_NEWS)

    private fun List<String>.has(pkg: String) = any { pkg == it || pkg.startsWith("$it.") }

    /** Whether an app counts before you've said anything about it. */
    fun usually(pkg: String, category: Int): Boolean =
        FEEDS.has(pkg) || (category == ApplicationInfo.CATEGORY_SOCIAL && !TALKING.has(pkg))

    private fun category(ctx: Context, pkg: String): Int =
        try { ctx.packageManager.getApplicationInfo(pkg, 0).category } catch (e: Exception) { ApplicationInfo.CATEGORY_UNDEFINED }

    fun choices(m: MindBrain): JSONObject = try { JSONObject(m.store.get(KEY) ?: "{}") } catch (e: Exception) { JSONObject() }

    fun counts(ctx: Context, picked: JSONObject, pkg: String): Boolean =
        if (picked.has(pkg)) picked.optBoolean(pkg) else usually(pkg, category(ctx, pkg))

    fun choose(m: MindBrain, pkg: String, on: Boolean) = m.store.put(KEY, choices(m).put(pkg, on).toString())

    data class App(val pkg: String, val name: String, val counts: Boolean)

    /** Apps you used this week that could count, most used first. */
    fun list(m: MindBrain): List<App> {
        val ctx = m.ctx
        if (!Senses.hasUsageAccess(ctx) || !Policy.allowed(ctx, Seeds.MIND, Policy.USAGE)) return emptyList()
        val now = System.currentTimeMillis()
        val used = ctx.getSystemService(UsageStatsManager::class.java)?.queryAndAggregateUsageStats(now - 7 * 86_400_000L, now) ?: return emptyList()
        val picked = choices(m)
        return used.values.filter { it.totalTimeInForeground > 60_000L }.sortedByDescending { it.totalTimeInForeground }.map { it.packageName }
            .filter { picked.has(it) || FEEDS.has(it) || TALKING.has(it) || category(ctx, it) in OFFERED }
            .mapNotNull { pkg ->
                val name = try { ctx.packageManager.run { getApplicationLabel(getApplicationInfo(pkg, 0)).toString() } } catch (e: Exception) { return@mapNotNull null }
                App(pkg, name, counts(ctx, picked, pkg))
            }.take(15)
    }
}
