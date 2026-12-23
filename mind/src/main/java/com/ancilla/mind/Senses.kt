package com.ancilla.mind

import android.Manifest
import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import android.os.Process
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.math.roundToInt

/**
 * What Mind can sense on the phone itself. Mind only has approximate location (Android blurs
 * it to roughly 2 km), further reduced to a grid cell
 * (no addresses, no maps); app usage is reduced to minutes per day.
 */
object Senses {
    private val executor = Executors.newSingleThreadExecutor()

    fun hasLocation(ctx: Context): Boolean =
        ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ctx.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    fun hasBackgroundLocation(ctx: Context): Boolean =
        ctx.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED

    fun cell(lat: Double, lon: Double): String = "${(lat * 500).roundToInt()}:${(lon * 500).roundToInt()}"

    suspend fun currentCell(ctx: Context): String? {
        if (!hasLocation(ctx)) return null
        val lm = ctx.getSystemService(LocationManager::class.java) ?: return null
        // If the phone already worked out where it is in the last few minutes, use that instead of asking again.
        val known = lastKnown(lm)?.takeIf { System.currentTimeMillis() - it.time < 10 * 60 * 1000L }
        // In the background Android only answers with "allow all the time"; without it, asking just keeps the phone awake waiting.
        val mayAsk = hasBackgroundLocation(ctx) || onScreen()
        val loc = known ?: (if (mayAsk) fresh(lm) else null) ?: lastKnown(lm) ?: return null
        if (System.currentTimeMillis() - loc.time > 60 * 60 * 1000L) return null
        return cell(loc.latitude, loc.longitude)
    }

    private fun onScreen(): Boolean = ActivityManager.RunningAppProcessInfo()
        .also { ActivityManager.getMyMemoryState(it) }.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE

    @SuppressLint("MissingPermission")
    private suspend fun fresh(lm: LocationManager): Location? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val providers = lm.allProviders
        val provider = listOf("fused", LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)
            .firstOrNull { it in providers } ?: return null
        return try {
            withTimeoutOrNull(10_000) {
                suspendCancellableCoroutine<Location?> { cont ->
                    val signal = CancellationSignal()
                    cont.invokeOnCancellation { signal.cancel() }
                    lm.getCurrentLocation(provider, signal, executor) { loc -> if (cont.isActive) cont.resume(loc) }
                }
            }
        } catch (e: SecurityException) {
            null
        } catch (e: IllegalArgumentException) {
            null
        }
    }

    @SuppressLint("MissingPermission")
    private fun lastKnown(lm: LocationManager): Location? =
        lm.allProviders.mapNotNull {
            try { lm.getLastKnownLocation(it) } catch (e: Exception) { null }
        }.maxByOrNull { it.time }

    fun hasUsageAccess(ctx: Context): Boolean {
        val ops = ctx.getSystemService(AppOpsManager::class.java) ?: return false
        return ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName) ==
            AppOpsManager.MODE_ALLOWED
    }

    private val SOCIAL_PREFIXES = listOf(
        "com.whatsapp", "com.facebook", "com.instagram", "com.snapchat", "org.telegram", "com.discord",
        "com.twitter", "com.zhiliaoapp", "com.ss.android.ugc", "com.reddit", "com.google.android.apps.messaging",
        "com.samsung.android.messaging", "org.thoughtcrime.securesms", "com.linkedin", "com.pinterest",
        "com.tumblr", "com.bereal", "com.viber", "jp.naver.line", "com.tencent.mm",
    )
    private val IGNORE = setOf("com.android.systemui", "com.sec.android.app.launcher", "com.google.android.apps.nexuslauncher")

    fun isSocial(ctx: Context, pkg: String): Boolean {
        if (SOCIAL_PREFIXES.any { pkg.startsWith(it) }) return true
        return try {
            ctx.packageManager.getApplicationInfo(pkg, 0).category == ApplicationInfo.CATEGORY_SOCIAL
        } catch (e: Exception) {
            false
        }
    }

    /** (screen minutes, social minutes) for a day, or null without usage access. */
    fun usage(ctx: Context, date: LocalDate): Pair<Double, Double>? {
        if (!hasUsageAccess(ctx)) return null
        val usm = ctx.getSystemService(UsageStatsManager::class.java) ?: return null
        val zone = ZoneId.systemDefault()
        val start = date.atStartOfDay(zone).toInstant().toEpochMilli()
        val end = minOf(date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(), System.currentTimeMillis())
        if (end <= start) return null
        var total = 0L
        var social = 0L
        for ((pkg, s) in usm.queryAndAggregateUsageStats(start, end)) {
            if (pkg.startsWith("com.ancilla.") || pkg in IGNORE) continue
            val t = s.totalTimeInForeground
            if (t <= 0) continue
            total += t
            if (isSocial(ctx, pkg)) social += t
        }
        return total / 60_000.0 to social / 60_000.0
    }
}
