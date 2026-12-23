package com.ancilla.core

import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import com.ancilla.seed.Bus
import com.ancilla.seed.Mascot
import com.ancilla.seed.Msg
import com.ancilla.seed.Nudge
import com.ancilla.seed.Policy
import com.ancilla.seed.SecureDb
import com.ancilla.seed.Seeds
import com.ancilla.seed.Seen
import net.zetetic.database.sqlcipher.SQLiteDatabase
import org.json.JSONArray
import org.json.JSONObject

/**
 * Your four apps, connected through the Seedling contract. Each app has a small "reader door"
 * (a content provider) that only Leaf can open, and a contract that lists what it shares.
 *
 * Every ~30 minutes Leaf checks each app's installed version. After an update it compares the
 * new contract with the old one:
 *  - new data of a kind a part already uses: mapped in automatically, noted in the journal
 *  - new kinds of data or new actions: wait for your tap
 *  - data removed or renamed: what relied on it pauses (not deleted) and comes back if it returns
 *  - a major version change: the whole connection is re-checked before use
 *
 * Leaf only READS from apps that can go online; it never writes your other data into them.
 * Writing (for example logging a set in Daily Log) is always "ask first".
 */
object Connect {
    data class App(val id: String, val pkg: String, val label: String, val part: String, val offline: Boolean)

    val APPS = listOf(
        App(Mascot.NIGHTWISE, "com.nightwise.app", "Nightwise", Seeds.BODY, offline = true),
        App(Mascot.DAILY_LOG, "app.dailylog.tracker", "Daily Log", Seeds.BODY, offline = false),
        App(Mascot.ROCK_GEM, "au.rockgem.guide", "Rock & Gem Guide", Seeds.KNOWLEDGE, offline = false),
        App(Mascot.WORKSHOP, "au.workshop.app", "Workshop", Seeds.CORE, offline = false),
    )

    /** Kinds of data each part already understands. New fields of these kinds join automatically. */
    private val KNOWN_KINDS = setOf("sleep", "energy", "bedtime", "food", "water", "workout", "weight", "habit", "verse",
        "stat", "mineral", "find", "trip", "permit", "job", "stock", "sale", "money", "calendar", "design", "note")

    private fun uri(app: App, path: String) = Uri.parse("content://${app.pkg}.seedling/$path")

    fun installed(ctx: Context, app: App): Long? = try {
        val info = ctx.packageManager.getPackageInfo(app.pkg, 0)
        info.longVersionCode
    } catch (e: PackageManager.NameNotFoundException) { null }

    private fun core(ctx: Context) = com.ancilla.seed.SeedRuntime.brain(ctx, Seeds.CORE) as CoreBrain

    private fun readJson(ctx: Context, app: App, path: String): JSONObject? = try {
        ctx.contentResolver.query(uri(app, path), null, null, null, null)?.use { c ->
            if (c.moveToFirst()) JSONObject(c.getString(c.getColumnIndexOrThrow("json"))) else null
        }
    } catch (e: Exception) { null }

    // ------------------------------------------------------------------ checking

    fun status(ctx: Context): List<String> = APPS.map { app ->
        val v = installed(ctx, app)
        val c = core(ctx).store.get("contract:${app.id}")?.let { JSONObject(it) }
        when {
            v == null -> "○ ${app.label}: not installed"
            c == null -> "◐ ${app.label}: installed, no Seedling contract yet (needs the update that adds it)"
            else -> "● ${app.label}: contract v${c.optString("version")}, ${c.optJSONArray("offers")?.length() ?: 0} kinds of data" +
                (if (!Policy.allowed(ctx, app.part, Policy.YOUR_APPS)) " — reading switched off" else "") +
                pausedText(ctx, app)
        }
    }

    private fun pausedText(ctx: Context, app: App): String {
        val p = core(ctx).store.get("paused:${app.id}") ?: return ""
        return if (p.isBlank()) "" else " — paused: $p"
    }

    suspend fun check(ctx: Context, core: CoreBrain) {
        for (app in APPS) {
            val version = installed(ctx, app) ?: continue
            val known = core.store.getLong("appVersion:${app.id}", -1)
            if (known != version || core.store.get("contract:${app.id}") == null) {
                val fresh = readJson(ctx, app, "contract")
                if (fresh != null) adapt(ctx, core, app, fresh)
                core.store.putNum("appVersion:${app.id}", version)
            }
            if (core.store.get("contract:${app.id}") == null) continue
            if (!Policy.allowed(ctx, app.part, Policy.YOUR_APPS)) continue
            if (core.store.get("contractApproval:${app.id}") != null) continue // waiting for your tap
            pull(ctx, core, app)
            if (Mascot.enabled(ctx, app.id)) deliverNotices(ctx, app)
        }
    }

    /** Compare a new contract with the one Leaf knows, and adapt. */
    private fun adapt(ctx: Context, core: CoreBrain, app: App, fresh: JSONObject) {
        val old = core.store.get("contract:${app.id}")?.let { JSONObject(it) }
        val oldMajor = old?.optString("version")?.substringBefore('.') ?: ""
        val newMajor = fresh.optString("version").substringBefore('.')
        val oldKeys = offers(old).associateBy { it.optString("key") }
        val newKeys = offers(fresh).associateBy { it.optString("key") }
        val added = newKeys.keys - oldKeys.keys
        val removed = oldKeys.keys - newKeys.keys
        val newKinds = added.filter { newKeys[it]?.optString("kind") !in KNOWN_KINDS }
        val oldActions = (old?.optJSONArray("actions") ?: JSONArray()).let { a -> (0 until a.length()).map { a.optJSONObject(it).optString("name") } }.toSet()
        val newActions = (fresh.optJSONArray("actions") ?: JSONArray()).let { a -> (0 until a.length()).map { a.optJSONObject(it).optString("name") } }.toSet() - oldActions

        if (old == null || (oldMajor.isNotBlank() && oldMajor != newMajor) || newKinds.isNotEmpty() || newActions.isNotEmpty()) {
            val why = when {
                old == null -> "first connection"
                oldMajor != newMajor -> "major version change ${old.optString("version")} → ${fresh.optString("version")}"
                else -> "new kinds of data (${newKinds.joinToString()}) or actions (${newActions.joinToString()})"
            }
            core.store.put("contractApproval:${app.id}", JSONObject().put("contract", fresh).put("why", why).toString())
            core.journal("${app.label} needs your tap: $why.")
            Nudge.post(ctx, Seeds.CORE, "${app.label} changed ($why). Open Leaf → Settings → Your apps to approve.", kind = "approval")
            return
        }
        if (added.isNotEmpty()) core.journal("${app.label} update: mapped in ${added.joinToString()} automatically.")
        val paused = removed.joinToString()
        core.store.put("paused:${app.id}", paused)
        if (removed.isNotEmpty()) core.journal("${app.label} update: ${removed.joinToString()} disappeared, so anything using it is paused until it returns.")
        core.store.put("contract:${app.id}", fresh.toString())
    }

    fun pendingApprovals(ctx: Context): List<Pair<App, String>> = APPS.mapNotNull { app ->
        core(ctx).store.get("contractApproval:${app.id}")?.let { app to JSONObject(it).optString("why") }
    }

    fun approve(ctx: Context, app: App, yes: Boolean) {
        val core = core(ctx)
        val pending = core.store.get("contractApproval:${app.id}")?.let { JSONObject(it) } ?: return
        core.store.delete("contractApproval:${app.id}")
        if (yes) {
            core.store.put("contract:${app.id}", pending.getJSONObject("contract").toString())
            core.journal("You approved ${app.label}'s contract (${pending.optString("why")}).")
        } else {
            core.journal("You declined ${app.label}'s contract change; Leaf keeps using the previous one.")
        }
    }

    private fun offers(c: JSONObject?): List<JSONObject> {
        val a = c?.optJSONArray("offers") ?: return emptyList()
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }
    }

    // ------------------------------------------------------------------ reading

    private fun pull(ctx: Context, core: CoreBrain, app: App) {
        val last = core.store.getLong("pulled:${app.id}")
        if (System.currentTimeMillis() - last < 25 * 60 * 1000L) return
        val data = readJson(ctx, app, "summary") ?: return
        core.store.putNum("pulled:${app.id}", System.currentTimeMillis())
        // Other people's details (Workshop contacts) are kept apart, never in memory or journals.
        if (app.id == Mascot.WORKSHOP) data.optJSONArray("people")?.let { People.sync(ctx, it); data.remove("people") }
        val contract = core.store.get("contract:${app.id}")?.let { JSONObject(it) }
        val allowedKeys = offers(contract).map { it.optString("key") }.toSet()
        val kept = JSONObject()
        for (k in data.keys()) if (k in allowedKeys) kept.put(k, data.get(k))
        core.store.put("appdata:${app.id}", kept.toString())
        Seen.log(ctx, app.part, app.label, "read ${kept.length()} kinds of data")
        // Let the right part know: Body gets sleep and training, Knowledge gets finds, etc.
        Bus.send(core.ctx, app.part, Msg.METRIC, JSONObject().put("app", app.id).put("data", kept))
    }

    fun data(ctx: Context, appId: String): JSONObject =
        core(ctx).store.get("appdata:$appId")?.let { try { JSONObject(it) } catch (e: Exception) { null } } ?: JSONObject()

    /** Daily Log's six stats, for the skill tree. */
    fun dailyLogStats(ctx: Context): Map<String, Double> {
        val s = data(ctx, Mascot.DAILY_LOG).optJSONObject("stats") ?: return emptyMap()
        return Stats.DAILY_LOG.mapNotNull { k -> s.optDouble(k.lowercase()).takeIf { !it.isNaN() }?.let { k to it } }.toMap()
    }

    /** One-liners from your apps for briefings, including the business sidekick. */
    fun briefLines(ctx: Context, kind: String): String {
        val sb = StringBuilder()
        val nw = data(ctx, Mascot.NIGHTWISE)
        nw.optString("tonight_bedtime").takeIf { it.isNotBlank() }?.let { sb.append("- Nightwise: tonight's bedtime $it\n") }
        nw.optString("sleep_debt").takeIf { it.isNotBlank() }?.let { sb.append("- Nightwise: sleep debt $it\n") }
        val dl = data(ctx, Mascot.DAILY_LOG)
        dl.optString("today").takeIf { it.isNotBlank() }?.let { sb.append("- Daily Log: $it\n") }
        val rg = data(ctx, Mascot.ROCK_GEM)
        rg.optString("next_trip").takeIf { it.isNotBlank() }?.let { sb.append("- Rock & Gem Guide: next trip $it\n") }
        if (kind != "evening") sb.append(Business.lines(ctx))
        return sb.toString()
    }

    /** The name of an action an app offers whose name contains [word] (e.g. "workout"), if it's connected. */
    fun actionLike(ctx: Context, appId: String, word: String): String? {
        val c = core(ctx).store.get("contract:$appId")?.let { JSONObject(it) } ?: return null
        val a = c.optJSONArray("actions") ?: return null
        return (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optString("name") }.firstOrNull { it.contains(word, ignoreCase = true) }
    }

    // ------------------------------------------------------------------ writing (always ask first)

    /** Carry out an approved action in one of your apps. */
    fun write(ctx: Context, args: JSONObject): String {
        val appName = args.optString("app").lowercase()
        val app = APPS.firstOrNull { appName.contains(it.label.lowercase().substringBefore(' ')) || appName == it.id }
            ?: return "I don't know an app called \"${args.optString("app")}\"."
        val contract = core(ctx).store.get("contract:${app.id}")?.let { JSONObject(it) } ?: return "${app.label} isn't connected yet."
        val action = args.optString("action")
        val actions = contract.optJSONArray("actions") ?: JSONArray()
        val ok = (0 until actions.length()).any { actions.optJSONObject(it)?.optString("name") == action }
        if (!ok) return "${app.label} doesn't offer \"$action\"."
        return try {
            val extras = Bundle().apply { putString("json", (args.optJSONObject("details") ?: JSONObject().put("text", args.optString("details"))).toString()) }
            val r = ctx.contentResolver.call(uri(app, ""), "action", action, extras)
            r?.getString("message") ?: "Done in ${app.label}."
        } catch (e: Exception) { "${app.label} refused: ${e.message}" }
    }

    private fun deliverNotices(ctx: Context, app: App) {
        for ((_, text, mood) in Mascot.take(ctx, app.id)) {
            try {
                ctx.contentResolver.insert(uri(app, "notices"), ContentValues().apply { put("text", text); put("mood", mood) })
            } catch (e: Exception) { }
        }
    }
}

/** The business sidekick: a daily look at Workshop. */
object Business {
    fun lines(ctx: Context): String {
        val w = Connect.data(ctx, Mascot.WORKSHOP)
        if (w.length() == 0) return ""
        val sb = StringBuilder()
        w.optInt("jobs_overdue", -1).takeIf { it > 0 }?.let { sb.append("- Workshop: $it job(s) overdue\n") }
        w.optInt("jobs_awaiting_approval", -1).takeIf { it > 0 }?.let { sb.append("- Workshop: $it job(s) waiting on customer approval\n") }
        w.optInt("slow_stock", -1).takeIf { it > 0 }?.let { sb.append("- Workshop: $it item(s) unsold for 90+ days\n") }
        w.optString("cash_warning").takeIf { it.isNotBlank() }?.let { sb.append("- Workshop: $it\n") }
        return sb.toString()
    }

    /** Every figure Workshop shares, zeros included, for a question about the business. */
    fun asked(w: JSONObject): List<String> {
        if (w.length() == 0) return listOf("Workshop app: not connected, so there are no job, stock or sales figures.")
        fun n(key: String, what: String) = if (w.has(key) && !w.isNull(key)) "$what: ${w.optInt(key)}." else null
        return listOfNotNull(
            n("jobs_open", "Workshop jobs open"), n("jobs_overdue", "Workshop jobs overdue"),
            n("jobs_awaiting_approval", "Workshop jobs waiting on customer approval"),
            n("sales_7d", "Workshop sales in the last 7 days"),
            n("slow_stock", "Workshop items unsold for 90 days or more"), n("low_stock", "Workshop items running low"),
            if (w.has("cash_warning")) "Workshop invoices overdue: ${w.optString("cash_warning").ifBlank { "none" }.removeSuffix(" overdue")}." else null,
            "Workshop money amounts: Leaf isn't given these.",
        )
    }

    /** "2 job(s) overdue" as a person would say it: "2 jobs overdue". */
    internal fun spoken(lines: List<String>): String = lines.joinToString(" ") { l ->
        l.removePrefix("- Workshop: ").trim().trimEnd('.').replace(Regex("(\\d+) (\\w+)\\(s\\)")) { m ->
            m.groupValues[1] + " " + m.groupValues[2] + if (m.groupValues[1] == "1") "" else "s"
        } + "."
    }

    /** One business nudge a day at most, shown in Workshop if you allowed Leaf there. */
    fun daily(ctx: Context) {
        val l = lines(ctx).lines().filter { it.isNotBlank() }
        if (l.isEmpty()) return
        Nudge.post(ctx, Seeds.CORE, "From Workshop: " + spoken(l), kind = "business")
    }
}

/**
 * Other people's details from Workshop, kept in their own encrypted list. Memories and journals
 * only ever say "customer 12". Never protected from clean-up, and they follow Workshop: when a
 * contact changes or is deleted there, it changes or goes here too.
 */
object People {
    private class Db(ctx: Context) : SecureDb(ctx, "people.db", 1) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE people (id TEXT PRIMARY KEY, label TEXT NOT NULL, name TEXT NOT NULL, details TEXT NOT NULL)")
        }
        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}
    }

    @Volatile private var db: Db? = null
    private fun db(ctx: Context) = db ?: synchronized(this) { db ?: Db(ctx.applicationContext).also { db = it } }

    fun sync(ctx: Context, rows: JSONArray) {
        val w = db(ctx).writableDatabase
        w.beginTransaction()
        try {
            w.delete("people", null, arrayOf<String>())
            for (i in 0 until rows.length()) {
                val r = rows.optJSONObject(i) ?: continue
                w.insert("people", null, ContentValues().apply {
                    put("id", r.optString("id")); put("label", "${r.optString("role", "contact")} ${r.optString("id")}")
                    put("name", r.optString("name")); put("details", r.toString())
                })
            }
            w.setTransactionSuccessful()
        } finally { w.endTransaction() }
    }

    /** Details only when your question names that person, by first name or in full. */
    fun mentioned(ctx: Context, question: String): String =
        db(ctx).readableDatabase.rawQuery("SELECT name, details FROM people", arrayOf<String>()).use { c ->
            val sb = StringBuilder()
            while (c.moveToNext()) if (named(question, c.getString(0))) {
                sb.append("- ").append(line(c.getString(0), try { JSONObject(c.getString(1)) } catch (e: Exception) { JSONObject() })).append("\n")
            }
            sb.toString()
        }

    /** The first name as a word of its own: "Ann" isn't named by "planning". */
    fun named(text: String, name: String): Boolean {
        val first = name.trim().substringBefore(' ')
        return first.length >= 2 && Regex("(?<![\\p{L}])${Regex.escape(first)}('s|’s)?(?![\\p{L}])", RegexOption.IGNORE_CASE).findAll(text)
            .any { first.length >= 4 || it.value[0].isUpperCase() || text.none(Char::isUpperCase) } // "Will" and "will", "Al" and "al"
    }

    fun line(name: String, d: JSONObject): String = "$name (${d.optString("role").ifBlank { "contact" }} in Workshop). " +
        "Last sale: ${d.optString("last").ifBlank { "not recorded" }}. Birthday: ${d.optString("bday").ifBlank { "not recorded" }}."
}
