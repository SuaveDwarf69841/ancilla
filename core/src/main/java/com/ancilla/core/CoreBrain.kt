package com.ancilla.core

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.Build
import com.ancilla.seed.Bus
import com.ancilla.seed.Gene
import com.ancilla.seed.Msg
import com.ancilla.seed.Proposals
import com.ancilla.seed.SeedBrain
import com.ancilla.seed.SeedMessage
import com.ancilla.seed.Seeds
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.time.LocalDate

class CoreDb(ctx: Context) : SQLiteOpenHelper(ctx, "core.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE insights (id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER NOT NULL, source TEXT NOT NULL, text TEXT NOT NULL)")
        db.execSQL("CREATE TABLE chat (id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER NOT NULL, role TEXT NOT NULL, text TEXT NOT NULL)")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}

    fun add(table: String, a: String, b: String) {
        val col = if (table == "chat") "role" else "source"
        writableDatabase.insert(table, null, ContentValues().apply {
            put("ts", System.currentTimeMillis()); put(col, a); put("text", b)
        })
    }

    /** Oldest first. Triples of (ts, role/source, text). */
    fun recent(table: String, n: Int): List<Triple<Long, String, String>> {
        val col = if (table == "chat") "role" else "source"
        return readableDatabase.rawQuery(
            "SELECT ts, $col, text FROM $table ORDER BY id DESC LIMIT ?", arrayOf(n.toString())
        ).use { c ->
            val out = ArrayList<Triple<Long, String, String>>()
            while (c.moveToNext()) out.add(Triple(c.getLong(0), c.getString(1), c.getString(2)))
            out.reversed()
        }
    }
}

/**
 * Core: the voice you talk to, and the governor of growth.
 * Every change any seed proposes goes through Core's locked rules:
 * one change on trial per seed at a time, at most two changes per seed per day,
 * the change must pass the target's own self-test, and after 24 hours it is kept
 * only if the seed's fitness didn't drop. Otherwise it is rolled back automatically.
 */
class CoreBrain(ctx: Context) : SeedBrain(ctx) {
    override val displayName = "Core"

    override val genes = listOf(
        Gene("contextNodes", 6.0, 2.0, 12.0),     // memories pulled into each answer
        Gene("knowledgePassages", 2.0, 0.0, 5.0), // library passages pulled into each answer
        Gene("notifyPerDay", 3.0, 0.0, 10.0),     // most insight notifications per day
    )

    val db = CoreDb(ctx)
    private val governor = Governor(this)

    var name: String
        get() = store.get("name")?.takeIf { it.isNotBlank() } ?: "Ancilla"
        set(v) = store.put("name", v.trim().take(40))

    override suspend fun handle(msg: SeedMessage): JSONObject? {
        when (msg.type) {
            Msg.HEARTBEAT -> store.put("hb:${msg.from}", msg.payload.put("receivedAt", System.currentTimeMillis()).toString())
            Msg.INSIGHT -> onInsight(msg.from, msg.payload.optString("text"))
            Msg.PROPOSAL -> governor.consider(msg.from, msg.payload)
        }
        return null
    }

    override suspend fun tick() {
        governor.reviewTrials()
        val now = System.currentTimeMillis()
        if (now - store.getLong("lastWake") > 12 * 60 * 60 * 1000L) {
            store.putNum("lastWake", now)
            for (s in Bus.installedSeeds(ctx)) if (s != Seeds.CORE) Bus.send(ctx, s, Msg.WAKE)
        }
    }

    fun heartbeat(pkg: String): JSONObject? = store.get("hb:$pkg")?.let { try { JSONObject(it) } catch (e: Exception) { null } }

    override fun fitness(): Double {
        val others = Bus.installedSeeds(ctx).filter { it != Seeds.CORE }
        if (others.isEmpty()) return 0.5
        val now = System.currentTimeMillis()
        val alive = others.count { now - (heartbeat(it)?.optLong("receivedAt") ?: 0L) < 3 * 60 * 60 * 1000L }
        return alive.toDouble() / others.size
    }

    override fun summary(): String {
        val others = Bus.installedSeeds(ctx).filter { it != Seeds.CORE }
        val now = System.currentTimeMillis()
        val alive = others.count { now - (heartbeat(it)?.optLong("receivedAt") ?: 0L) < 3 * 60 * 60 * 1000L }
        val trials = store.withPrefix("trial:").size
        return "${alive} of ${others.size} other seeds alive. $trials change(s) on trial. " +
            (if (Llm.hasModel(ctx)) "AI model loaded." else "No AI model loaded yet.")
    }

    // ------------------------------------------------------------------ insights

    private fun onInsight(from: String, text: String) {
        if (text.isBlank()) return
        db.add("insights", Seeds.name(from), text)
        notifyPerson(text)
    }

    private fun notifyPerson(text: String) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val day = LocalDate.now().toString()
        val sent = store.getLong("notified:$day")
        if (sent >= g("notifyPerDay").toLong()) return
        store.putNum("notified:$day", sent + 1)

        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(NotificationChannel("insights", "Insights", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(
            ctx, 0,
            Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = Notification.Builder(ctx, "insights")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(name)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        nm.notify((System.currentTimeMillis() % 1_000_000).toInt(), n)
    }
}

/** The locked rules of growth. Seeds can propose anything; this decides. */
class Governor(private val core: CoreBrain) {
    companion object {
        const val MAX_PER_DAY = 2
        const val TRIAL_MS = 24L * 60 * 60 * 1000
        const val TOLERANCE = 0.05
        private val lock = Mutex()
    }

    suspend fun consider(from: String, p: JSONObject) = lock.withLock {
        val ctx = core.ctx
        val target = p.optString("target")
        val desc = Proposals.describe(p)
        val who = "${Seeds.name(from)} → ${Seeds.name(target)}"

        fun decline(why: String, retry: Boolean) {
            core.journal("Declined $who: $desc ($why)")
            verdict(from, p, accepted = false, retry = retry)
        }

        if (target !in Seeds.ALL) return@withLock decline("unknown seed", retry = false)
        if (!Bus.isInstalled(ctx, target)) return@withLock decline("${Seeds.name(target)} isn't installed", retry = true)
        if (core.store.get("trial:$target") != null) return@withLock decline("another change is still on trial", retry = true)
        val dayKey = "applied:$target:${LocalDate.now()}"
        if (core.store.getLong(dayKey) >= MAX_PER_DAY) return@withLock decline("daily change limit reached", retry = true)

        val before = Bus.request(ctx, target, Msg.STATUS)
            ?: return@withLock decline("${Seeds.name(target)} didn't answer", retry = true)
        val res = Bus.request(ctx, target, Msg.APPLY, p, timeoutMs = 12_000)
            ?: return@withLock decline("${Seeds.name(target)} didn't answer", retry = true)
        if (!res.optBoolean("ok")) return@withLock decline(res.optString("error", "refused"), retry = false)

        val trial = JSONObject()
            .put("from", from)
            .put("desc", desc)
            .put("baseline", before.optDouble("fitness", 0.5))
            .put("start", System.currentTimeMillis())
        if (res.has("prevVersion")) trial.put("prevVersion", res.getInt("prevVersion"))
        if (res.has("skillId")) trial.put("skillId", res.getString("skillId"))
        core.store.put("trial:$target", trial.toString())
        core.store.putNum(dayKey, core.store.getLong(dayKey) + 1)
        core.journal("Applied $who: $desc — ${p.optString("reason")} (on trial for 24h)")
        verdict(from, p, accepted = true, retry = false)
    }

    suspend fun reviewTrials() = lock.withLock {
        val ctx = core.ctx
        for ((k, v) in core.store.withPrefix("trial:")) {
            val target = k.removePrefix("trial:")
            val t = try { JSONObject(v) } catch (e: Exception) { core.store.delete(k); continue }
            if (System.currentTimeMillis() - t.optLong("start") < TRIAL_MS) continue
            if (!Bus.isInstalled(ctx, target)) { core.store.delete(k); continue }
            val st = Bus.request(ctx, target, Msg.STATUS) ?: continue // try again next tick
            val now = st.optDouble("fitness", 0.5)
            val base = t.optDouble("baseline", 0.5)
            val what = "${Seeds.name(target)}: ${t.optString("desc")}"
            if (now < base - TOLERANCE) {
                val rb = JSONObject()
                if (t.has("prevVersion")) rb.put("prevVersion", t.getInt("prevVersion"))
                if (t.has("skillId")) rb.put("skillId", t.getString("skillId"))
                Bus.request(ctx, target, Msg.ROLLBACK, rb) ?: continue
                core.journal(String.format("Rolled back %s — fitness fell %.2f → %.2f", what, base, now))
            } else {
                core.journal(String.format("Kept %s — fitness %.2f → %.2f", what, base, now))
            }
            core.store.delete(k)
        }
    }

    private fun verdict(to: String, p: JSONObject, accepted: Boolean, retry: Boolean) {
        val key = p.optString("key")
        if (key.isBlank()) return
        Bus.send(core.ctx, to, Msg.VERDICT, JSONObject().put("key", key).put("accepted", accepted).put("retry", retry))
    }
}
