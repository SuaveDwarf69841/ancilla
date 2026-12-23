package com.ancilla.seed

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import net.zetetic.database.sqlcipher.SQLiteDatabase
import java.time.LocalDate
import java.time.LocalTime

/**
 * Tables every part shares: what Leaf read ("what Leaf saw today"), the nudges it sent,
 * actions waiting for your approval, and your thumbs up / down.
 */
class LeafDb private constructor(ctx: Context) : SecureDb(ctx, "leaf.db", 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE seen (id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER NOT NULL, part TEXT NOT NULL, source TEXT NOT NULL, detail TEXT NOT NULL)")
        db.execSQL("CREATE TABLE nudges (id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER NOT NULL, part TEXT NOT NULL, kind TEXT NOT NULL, text TEXT NOT NULL, status TEXT NOT NULL)")
        db.execSQL("CREATE TABLE actions (id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER NOT NULL, part TEXT NOT NULL, tool TEXT NOT NULL, args TEXT NOT NULL, summary TEXT NOT NULL, status TEXT NOT NULL)")
        db.execSQL("CREATE TABLE feedback (id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER NOT NULL, part TEXT NOT NULL, kind TEXT NOT NULL, ref TEXT NOT NULL, good INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE notices (id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER NOT NULL, app TEXT NOT NULL, text TEXT NOT NULL, mood TEXT NOT NULL, status TEXT NOT NULL)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}

    companion object {
        @Volatile private var inst: LeafDb? = null
        fun get(ctx: Context): LeafDb = inst ?: synchronized(this) { inst ?: LeafDb(ctx.applicationContext).also { inst = it } }
    }
}

/**
 * Your hard limits. They live outside the parts' reach: no part can change them, the council
 * can't vote on them, and only you can change them in Settings.
 */
object Policy {
    private fun s(ctx: Context) = SeedStore.get(ctx, Seeds.CORE)

    // Sources each part may read. Off unless listed here or switched on by you.
    const val HEALTH = "health"
    const val USAGE = "usage"
    const val LOCATION = "location"
    const val CAMERA = "camera"
    const val MICROPHONE = "microphone"
    const val YOUR_APPS = "your apps"

    val SOURCES = listOf(HEALTH, USAGE, LOCATION, CAMERA, MICROPHONE, YOUR_APPS)

    private val DEFAULTS = mapOf(
        Seeds.BODY to setOf(HEALTH, YOUR_APPS),
        Seeds.MIND to setOf(USAGE, LOCATION, YOUR_APPS),
        Seeds.KNOWLEDGE to setOf(CAMERA, YOUR_APPS),
        Seeds.MEMORY to emptySet(),
        Seeds.CORE to setOf(MICROPHONE, CAMERA, YOUR_APPS),
    )

    /** Leaf-wide settings (in Core's encrypted store). */
    fun store(ctx: Context): SeedStore = s(ctx)

    fun allowed(ctx: Context, part: String, source: String): Boolean {
        val v = s(ctx).get("allow:$part:$source") ?: return source in (DEFAULTS[part] ?: emptySet())
        return v == "1"
    }

    fun setAllowed(ctx: Context, part: String, source: String, on: Boolean) = s(ctx).put("allow:$part:$source", if (on) "1" else "0")

    // Pause everything (quick-settings tile).
    fun paused(ctx: Context): Boolean = s(ctx).get("paused") == "1"
    fun setPaused(ctx: Context, on: Boolean) {
        s(ctx).put("paused", if (on) "1" else "0")
        // Reminders that came due during the pause were kept; show them now.
        if (!on) { val app = ctx.applicationContext; Thread { try { Later.check(app) } catch (e: Exception) { } }.start() }
    }

    /** Keep Leaf's notifications off the lock screen until the phone is unlocked. */
    fun hideWhenLocked(ctx: Context): Boolean = s(ctx).get("lockscreen:hide") == "1"
    fun setHideWhenLocked(ctx: Context, on: Boolean) = s(ctx).put("lockscreen:hide", if (on) "1" else "0")

    // Quiet hours and the shared daily nudge budget.
    fun quietStart(ctx: Context): Int = s(ctx).getLong("quietStart", 22).toInt()
    fun quietEnd(ctx: Context): Int = s(ctx).getLong("quietEnd", 7).toInt()
    fun setQuiet(ctx: Context, start: Int, end: Int) {
        s(ctx).putNum("quietStart", start.coerceIn(0, 23)); s(ctx).putNum("quietEnd", end.coerceIn(0, 23))
    }
    fun budget(ctx: Context): Int = s(ctx).getLong("nudgeBudget", 4).toInt()
    fun setBudget(ctx: Context, n: Int) = s(ctx).putNum("nudgeBudget", n.coerceIn(0, 12))

    fun isQuietNow(ctx: Context, now: LocalTime = LocalTime.now()): Boolean {
        val a = quietStart(ctx)
        val b = quietEnd(ctx)
        val h = now.hour
        return if (a == b) false else if (a < b) h in a until b else h >= a || h < b
    }

    // What Leaf may do on its own. Locked levels for the risky kinds of action.
    enum class Level { AUTO, ASK, NEVER }

    private val LOCKED_NEVER = setOf("pay", "send_message", "delete", "call")

    fun level(ctx: Context, tool: String, default: Level): Level {
        if (tool in LOCKED_NEVER) return Level.NEVER
        val v = s(ctx).get("level:$tool") ?: return default
        return try { Level.valueOf(v) } catch (e: Exception) { default }
    }

    fun setLevel(ctx: Context, tool: String, level: Level) {
        if (tool in LOCKED_NEVER) return
        s(ctx).put("level:$tool", level.name)
    }
}

/** "What Leaf saw today": a plain record of every source each part read. Kept for 7 days. */
object Seen {
    fun log(ctx: Context, part: String, source: String, detail: String) {
        val w = LeafDb.get(ctx).writableDatabase
        w.insert("seen", null, ContentValues().apply {
            put("ts", System.currentTimeMillis()); put("part", Seeds.name(part)); put("source", source); put("detail", detail.take(200))
        })
    }

    fun today(ctx: Context): List<Triple<Long, String, String>> {
        val start = LocalDate.now().atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        return LeafDb.get(ctx).readableDatabase.rawQuery(
            "SELECT ts, part || ' · ' || source, detail FROM seen WHERE ts >= ? ORDER BY id DESC LIMIT 300",
            arrayOf(start.toString())
        ).use { c ->
            val out = ArrayList<Triple<Long, String, String>>()
            while (c.moveToNext()) out.add(Triple(c.getLong(0), c.getString(1), c.getString(2)))
            out
        }
    }

    fun prune(ctx: Context) {
        val cutoff = System.currentTimeMillis() - 7L * 86_400_000L
        LeafDb.get(ctx).writableDatabase.delete("seen", "ts < ?", arrayOf(cutoff.toString()))
    }
}

/**
 * The one way any part reaches you. It respects pause, quiet hours and the shared daily
 * budget, so five parts never means five times the notifications.
 */
object Nudge {
    const val CHANNEL = "leaf"
    const val URGENT_CHANNEL = "leaf-urgent"

    /** The screen a notification opens. The app sets this at start-up. */
    @Volatile var openActivity: Class<*>? = null

    /**
     * Returns true if the nudge was shown. [urgent] ignores the budget (not quiet hours or pause);
     * use it only for things you asked for, such as a reminder or a timer.
     */
    fun post(
        ctx: Context, part: String, text: String, kind: String = "note", urgent: Boolean = false,
        actions: List<Pair<String, Intent>> = emptyList(), extras: Intent? = null,
        /** Give the same number to replace an earlier notification instead of adding another. */
        noteId: Int? = null,
    ): Boolean {
        val app = ctx.applicationContext
        val db = LeafDb.get(app).writableDatabase
        fun record(status: String) {
            db.insert("nudges", null, ContentValues().apply {
                put("ts", System.currentTimeMillis()); put("part", Seeds.name(part)); put("kind", kind); put("text", text.take(500)); put("status", status)
            })
        }
        if (Policy.paused(app)) { record("held: paused"); return false }
        if (!urgent && Policy.isQuietNow(app)) { record("held: quiet hours"); return false }
        val store = SeedStore.get(app, Seeds.CORE)
        val dayKey = "nudged:${LocalDate.now()}"
        if (!urgent && store.getLong(dayKey) >= Policy.budget(app)) { record("held: daily budget used"); return false }
        if (Build.VERSION.SDK_INT >= 33 &&
            app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) { record("held: notifications off"); return false }

        val nm = app.getSystemService(NotificationManager::class.java) ?: return false
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Leaf", NotificationManager.IMPORTANCE_DEFAULT))
        nm.createNotificationChannel(NotificationChannel(URGENT_CHANNEL, "Leaf reminders and timers", NotificationManager.IMPORTANCE_HIGH))
        val id = noteId ?: (System.currentTimeMillis() % 1_000_000).toInt()
        fun plain() = Notification.Builder(app, if (urgent) URGENT_CHANNEL else CHANNEL)
            .setSmallIcon(R.drawable.ic_leaf_small)
            .setColor(Look.part(part, dark = false))
        val b = plain()
            // On a phone set to hide sensitive notifications, the lock screen shows this instead of the words.
            .setPublicVersion(plain().setContentTitle("Leaf").setContentText(if (kind == "reminder") "A reminder is due" else "Something for you").build())
            .setVisibility(if (Policy.hideWhenLocked(app)) Notification.VISIBILITY_SECRET else Notification.VISIBILITY_PRIVATE)
            .setContentTitle(if (part == Seeds.CORE) "Leaf" else "Leaf · ${Seeds.name(part)}")
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setAutoCancel(true)
        val open = extras ?: openActivity?.let { Intent(app, it) }
        if (open != null) {
            open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            b.setContentIntent(PendingIntent.getActivity(app, id, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        }
        // Ordinary nudges carry Helpful / Not helpful, so each part is scored by what you think of it.
        val buttons = if (actions.isEmpty() && !urgent && kind != "approval") listOf(
            "Helpful" to NudgeFeedbackReceiver.intent(app, part, kind, text, true),
            "Not helpful" to NudgeFeedbackReceiver.intent(app, part, kind, text, false),
        ) else actions
        for ((i, a) in buttons.withIndex()) {
            val pi = PendingIntent.getBroadcast(app, id * 10 + i, a.second.putExtra("notificationId", id),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            b.addAction(Notification.Action.Builder(null, a.first, pi).build())
        }
        nm.notify(id, b.build())
        if (!urgent) store.putNum(dayKey, store.getLong(dayKey) + 1)
        record("shown")
        Mascot.offer(app, part, kind, text)
        return true
    }

    /** How many of today's shared nudges are left. */
    fun left(ctx: Context): Int = Policy.budget(ctx) - Policy.store(ctx).getLong("nudged:${LocalDate.now()}").toInt()

    fun recent(ctx: Context, n: Int): List<Triple<Long, String, String>> =
        LeafDb.get(ctx).readableDatabase.rawQuery(
            "SELECT ts, part || ' · ' || status, text FROM nudges ORDER BY id DESC LIMIT ?", arrayOf(n.toString())
        ).use { c ->
            val out = ArrayList<Triple<Long, String, String>>()
            while (c.moveToNext()) out.add(Triple(c.getLong(0), c.getString(1), c.getString(2)))
            out
        }
}

/** Your thumbs up / down. Parts read it as part of their fitness, so changes that annoy you get rolled back. */
object Feedback {
    fun record(ctx: Context, part: String, kind: String, ref: String, good: Boolean) {
        LeafDb.get(ctx).writableDatabase.insert("feedback", null, ContentValues().apply {
            put("ts", System.currentTimeMillis()); put("part", part); put("kind", kind); put("ref", ref.take(200)); put("good", if (good) 1 else 0)
        })
    }

    /** "Shorter" and "More detail" steer style; they aren't a verdict, so they don't count toward the score. */
    private const val VERDICTS = "kind NOT IN ('shorter', 'longer')"

    /** Share of thumbs-up for a part over the last [days] days, or null with fewer than 3 votes. */
    fun score(ctx: Context, part: String, days: Int = 14): Double? {
        val now = System.currentTimeMillis()
        return window(ctx, part, now - days * 86_400_000L, now).let { (n, share) -> if (n >= 3) share else null }
    }

    /** What was helpful or not lately, newest first: (good, kind, what it was about). */
    fun recent(ctx: Context, part: String, n: Int, days: Int = 14): List<Triple<Boolean, String, String>> =
        LeafDb.get(ctx).readableDatabase.rawQuery(
            "SELECT good, kind, ref FROM feedback WHERE part = ? AND ts > ? AND $VERDICTS ORDER BY ts DESC LIMIT ?",
            arrayOf(part, (System.currentTimeMillis() - days * 86_400_000L).toString(), n.toString())
        ).use { c ->
            val out = ArrayList<Triple<Boolean, String, String>>()
            while (c.moveToNext()) out.add(Triple(c.getInt(0) == 1, c.getString(1), c.getString(2) ?: ""))
            out
        }

    /** How many verdicts a part got between two times, and the share that were good. */
    fun window(ctx: Context, part: String, from: Long, to: Long): Pair<Int, Double> =
        LeafDb.get(ctx).readableDatabase.rawQuery(
            "SELECT COUNT(*), SUM(good) FROM feedback WHERE part = ? AND ts > ? AND ts <= ? AND $VERDICTS",
            arrayOf(part, from.toString(), to.toString())
        ).use { c ->
            if (c.moveToFirst() && c.getInt(0) > 0) c.getInt(0) to c.getDouble(1) / c.getInt(0) else 0 to 0.0
        }
}

/** The Helpful / Not helpful buttons on Leaf's own notifications. */
class NudgeFeedbackReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val part = intent.getStringExtra("part") ?: return
        Feedback.record(ctx, part, "nudge", intent.getStringExtra("text") ?: "", intent.getBooleanExtra("good", false))
        val id = intent.getIntExtra("notificationId", -1)
        if (id >= 0) ctx.getSystemService(NotificationManager::class.java)?.cancel(id)
    }

    companion object {
        fun intent(ctx: Context, part: String, kind: String, text: String, good: Boolean): Intent =
            Intent(ctx, NudgeFeedbackReceiver::class.java)
                .setAction("com.ancilla.seed.NUDGE_FEEDBACK.$good")
                .putExtra("part", part).putExtra("kind", kind).putExtra("text", text.take(200)).putExtra("good", good)
    }
}
