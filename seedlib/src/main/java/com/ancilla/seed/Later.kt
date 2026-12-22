package com.ancilla.seed

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Things due at a time you chose: reminders and the end of a focus block. They go through the phone's
 * alarm clock service, because ordinary background jobs can be held back for hours while the phone sleeps.
 *
 * Each one is written into Leaf's encrypted store first and removed only once it has gone off. Alarms
 * are lost when the phone restarts, so they are set again after a restart, after an update and whenever
 * Leaf starts; the half-hourly check also picks up any that were missed.
 */
object Later {
    data class Item(val id: String, val at: Long, val kind: String, val data: JSONObject)

    /** Does the thing. Returns false to keep it for the next check (for example while Leaf is paused). */
    fun interface Handler { fun run(ctx: Context, item: Item): Boolean }

    private const val PREFIX = "later:"
    private val handlers = ConcurrentHashMap<String, Handler>()

    /** Set at app start-up, before anything can go off. */
    fun on(kind: String, handler: Handler) { handlers[kind] = handler }

    private fun store(ctx: Context) = SeedStore.get(ctx, Seeds.CORE)

    fun add(ctx: Context, id: String, at: Long, kind: String, data: JSONObject): Unit = synchronized(this) {
        store(ctx).put(PREFIX + id, JSONObject().put("at", at).put("kind", kind).put("data", data).toString())
        arm(ctx)
    }

    fun cancel(ctx: Context, id: String): Unit = synchronized(this) {
        store(ctx).delete(PREFIX + id)
        arm(ctx)
    }

    fun all(ctx: Context): List<Item> = store(ctx).withPrefix(PREFIX).mapNotNull { (k, v) ->
        try {
            val o = JSONObject(v)
            Item(k.removePrefix(PREFIX), o.getLong("at"), o.getString("kind"), o.optJSONObject("data") ?: JSONObject())
        } catch (e: Exception) { null }
    }.sortedBy { it.at }

    /** Run everything that is due, once each, and set the alarm for the next. One caller at a time. */
    fun check(ctx: Context): Unit = synchronized(this) {
        val now = System.currentTimeMillis()
        for (item in all(ctx)) {
            if (item.at > now) break
            val handler = handlers[item.kind] ?: continue
            val done = try { handler.run(ctx, item) } catch (e: Exception) {
                store(ctx).journal("Reminder problem: ${e.javaClass.simpleName}: ${e.message}")
                true
            }
            if (done) store(ctx).delete(PREFIX + item.id)
        }
        arm(ctx)
    }

    /** One alarm at a time, for whatever is due next. */
    private fun arm(ctx: Context) {
        val app = ctx.applicationContext
        val am = app.getSystemService(AlarmManager::class.java) ?: return
        val pi = PendingIntent.getBroadcast(app, 0, Intent(app, LaterReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val now = System.currentTimeMillis()
        val next = all(ctx).firstOrNull { it.at > now }
        if (next == null) { am.cancel(pi); return }
        val exact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
        try {
            if (exact) { am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.at, pi); return }
        } catch (e: SecurityException) { }
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.at, pi)
    }
}

/** The alarm going off, the phone starting up, or Leaf being updated: each means "check what's due". */
class LaterReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val pending = goAsync()
        Thread {
            try { Later.check(ctx.applicationContext) } catch (e: Exception) { } finally { pending.finish() }
        }.start()
    }
}
