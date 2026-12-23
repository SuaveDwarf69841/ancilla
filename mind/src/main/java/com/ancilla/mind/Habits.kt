package com.ancilla.mind

import android.app.NotificationManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.ContentValues
import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.ancilla.seed.Bus
import com.ancilla.seed.Dnd
import com.ancilla.seed.Later
import com.ancilla.seed.Msg
import com.ancilla.seed.Policy
import com.ancilla.seed.SeedRuntime
import com.ancilla.seed.Seeds
import com.ancilla.seed.Seen
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** Focus blocks: a timer, optional Do Not Disturb, and Focus points when you finish. */
object Focus {
    const val KIND = "focus"

    fun useDnd(ctx: Context) = Policy.store(ctx).get("focus:dnd") == "1"
    fun setUseDnd(ctx: Context, on: Boolean) = Policy.store(ctx).put("focus:dnd", if (on) "1" else "0")

    fun active(ctx: Context): JSONObject? {
        val s = Policy.store(ctx).get("focus:active") ?: return null
        val o = JSONObject(s)
        return if (o.optLong("end") > System.currentTimeMillis()) o else null
    }

    fun start(ctx: Context, minutes: Int, topic: String): String {
        val m = minutes.coerceIn(5, 180)
        val now = System.currentTimeMillis()
        val id = now
        val o = JSONObject().put("id", id).put("start", now).put("end", now + m * 60_000L).put("minutes", m).put("topic", topic.take(80))
        Policy.store(ctx).put("focus:active", o.toString())
        val db = (SeedRuntime.brain(ctx, Seeds.MIND) as MindBrain).db
        db.writableDatabase.insert("focus", null, ContentValues().apply {
            put("id", id); put("start", now); put("minutes", m); put("topic", topic.take(80)); put("done", 0)
        })
        val dnd = useDnd(ctx) && Dnd.on(ctx, "focus")
        Later.add(ctx, KIND, now + m * 60_000L, KIND, JSONObject().put("id", id))
        return "Focus block started: $m minutes" + (if (topic.isNotBlank()) " on $topic" else "") + (if (dnd) ", Do Not Disturb on." else ".")
    }

    fun stop(ctx: Context, completed: Boolean) {
        val a = Policy.store(ctx).get("focus:active")?.let { JSONObject(it) } ?: return
        Policy.store(ctx).delete("focus:active")
        Later.cancel(ctx, KIND)
        finish(ctx, a.optLong("id"), completed, a)
    }

    /** Time's up for block [id]. Does nothing if you ended it early or started another. */
    fun end(ctx: Context, id: Long) {
        val st = Policy.store(ctx)
        val a = synchronized(this) {
            val o = st.get("focus:active")?.let { JSONObject(it) }
            if (o == null || o.optLong("id") != id) return
            st.delete("focus:active")
            o
        }
        val mind = SeedRuntime.seedContext(ctx, Seeds.MIND) // messages must come from a part
        finish(mind, id, true, a)
        val text = "Focus block done: ${a.optInt("minutes")} minutes. Take five."
        // Core shows it and, if your Buds are in, says it.
        Bus.send(mind, Seeds.CORE, Msg.INSIGHT, JSONObject().put("text", text).put("kind", "focus").put("urgent", true))
    }

    internal fun finish(ctx: Context, id: Long, completed: Boolean, a: JSONObject?) {
        Dnd.off(ctx, "focus")
        val mind = SeedRuntime.brain(ctx, Seeds.MIND) as MindBrain
        val planned = a?.optInt("minutes") ?: 0
        val actual = if (a != null) ((System.currentTimeMillis() - a.optLong("start")) / 60_000L).toInt().coerceAtMost(planned) else planned
        mind.db.writableDatabase.update("focus", ContentValues().apply { put("done", if (completed) 1 else 0); put("actual", actual) },
            "id = ?", arrayOf(id.toString()))
        mind.putMetric(LocalDate.now().toString(), "focus_min", minutesOn(ctx, LocalDate.now()).toDouble())
        if (completed && actual >= 10) {
            Bus.send(ctx, Seeds.CORE, Msg.AWARD, JSONObject().put("stat", "focus").put("base", (actual / 60.0).coerceIn(0.2, 1.5))
                .put("why", "a $actual-minute focus block" + (a?.optString("topic")?.takeIf { it.isNotBlank() }?.let { " on $it" } ?: "")))
        }
    }

    fun minutesOn(ctx: Context, date: LocalDate): Int {
        val zone = ZoneId.systemDefault()
        val s = date.atStartOfDay(zone).toInstant().toEpochMilli()
        val e = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val db = (SeedRuntime.brain(ctx, Seeds.MIND) as MindBrain).db
        return db.readableDatabase.rawQuery("SELECT COALESCE(SUM(actual), 0) FROM focus WHERE start >= ? AND start < ? AND done = 1",
            arrayOf(s.toString(), e.toString())).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
    }
}

/** Ends a focus block that was started before an update, when these were still background jobs. */
class FocusEndWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        Focus.end(applicationContext, inputData.getLong("id", 0))
        return Result.success()
    }
}

/**
 * Reads the phone's own usage events (never the content of anything) to notice two things:
 * long unbroken stretches in social or video apps, and when your day usually starts.
 */
object Habits {
    private fun events(ctx: Context, from: Long, to: Long): UsageEvents? {
        if (!Senses.hasUsageAccess(ctx)) return null
        if (!Policy.allowed(ctx, Seeds.MIND, Policy.USAGE)) return null
        return ctx.getSystemService(UsageStatsManager::class.java)?.queryEvents(from, to)
    }

    /** Minutes of unbroken social-app use leading up to now (0 if not in one now). */
    fun socialStreakMinutes(ctx: Context): Int {
        val now = System.currentTimeMillis()
        val ev = events(ctx, now - 3 * 3_600_000L, now) ?: return 0
        var curPkg: String? = null
        var streakStart = 0L
        var lastSocialEnd = 0L
        val e = UsageEvents.Event()
        while (ev.hasNextEvent()) {
            ev.getNextEvent(e)
            when (e.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED -> {
                    val social = Senses.isSocial(ctx, e.packageName)
                    if (social) {
                        // Short hops (under 2 minutes away) don't break a streak.
                        if (curPkg == null && (lastSocialEnd == 0L || e.timeStamp - lastSocialEnd > 120_000L)) streakStart = e.timeStamp
                        curPkg = e.packageName
                    } else if (curPkg != null) {
                        lastSocialEnd = e.timeStamp; curPkg = null
                    }
                }
                UsageEvents.Event.SCREEN_NON_INTERACTIVE -> if (curPkg != null) { lastSocialEnd = e.timeStamp; curPkg = null; streakStart = 0 }
            }
        }
        return if (curPkg != null && streakStart > 0) ((now - streakStart) / 60_000L).toInt() else 0
    }

    /** Called every tick. Interrupts gently, and backs off when you keep going. */
    fun checkDoomscroll(mind: MindBrain) {
        val ctx = mind.ctx
        if (mind.store.get("doomscroll:on") == "0") return
        val mins = socialStreakMinutes(ctx)
        val threshold = mind.g("scrollMinutes").toInt()
        if (mins < threshold) return
        val today = LocalDate.now().toString()
        val count = mind.store.getLong("doomscroll:$today")
        val gap = 60L * (1 shl count.toInt().coerceAtMost(3)) // 1h, 2h, 4h, 8h between interruptions
        if (count >= 3 || System.currentTimeMillis() - mind.store.getLong("doomscroll:last") < gap * 60_000L) return
        mind.store.putNum("doomscroll:$today", count + 1)
        mind.store.putNum("doomscroll:last", System.currentTimeMillis())
        Seen.log(ctx, Seeds.MIND, "Usage", "noticed $mins minutes of scrolling")
        val line = mind.playbookLine("interrupt") ?: "You've been scrolling for about $mins minutes. Still choosing this, or drifting?"
        Bus.send(ctx, Seeds.CORE, Msg.INSIGHT, JSONObject().put("text", line.replace("{min}", mins.toString())).put("kind", "doomscroll"))
        mind.journal("Interrupted a $mins-minute scroll (#${count + 1} today).")
    }

    /** When your phone usually first wakes up in the morning: the median over the last two weeks. */
    fun learnWakeTime(ctx: Context): LocalTime? {
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val firsts = ArrayList<Int>()
        for (i in 1..14) {
            val d = today.minusDays(i.toLong())
            val from = d.atTime(4, 0).atZone(zone).toInstant().toEpochMilli()
            val to = d.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
            val ev = events(ctx, from, to) ?: return null
            val e = UsageEvents.Event()
            while (ev.hasNextEvent()) {
                ev.getNextEvent(e)
                if (e.eventType == UsageEvents.Event.KEYGUARD_HIDDEN || e.eventType == UsageEvents.Event.SCREEN_INTERACTIVE) {
                    val t = Instant.ofEpochMilli(e.timeStamp).atZone(zone).toLocalTime()
                    firsts.add(t.hour * 60 + t.minute); break
                }
            }
        }
        if (firsts.size < 5) return null
        val m = firsts.sorted()[firsts.size / 2]
        return LocalTime.of(m / 60, m % 60)
    }
}
