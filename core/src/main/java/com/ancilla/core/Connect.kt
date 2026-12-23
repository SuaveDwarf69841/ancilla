package com.ancilla.core

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import com.ancilla.seed.About
import com.ancilla.seed.Bus
import com.ancilla.seed.Mascot
import com.ancilla.seed.Msg
import com.ancilla.seed.Nudge
import com.ancilla.seed.Policy
import com.ancilla.seed.SecureDb
import com.ancilla.seed.SeedRuntime
import com.ancilla.seed.Seeds
import com.ancilla.seed.Seen
import com.ancilla.seed.Text
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import net.zetetic.database.sqlcipher.SQLiteDatabase
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit

/**
 * Your four apps, connected through the Seedling contract. Each app has a small "reader door"
 * (a content provider) that only Leaf can open, and a contract that lists what it shares.
 *
 * Every ~30 minutes Leaf reads each connected app's contract and compares it with the one you approved:
 *  - new data of a kind a part already uses: mapped in automatically, noted in the journal
 *  - new kinds of data or new actions: wait for your tap, while what you approved keeps working
 *  - data removed or renamed: what relied on it pauses (not deleted) and comes back if it returns
 *  - a major version change, or an app signed with a different key: everything stops until you say yes
 *
 * Leaf only talks to the real app: the door has to belong to that app's own package, signed with the key
 * it had when you connected it. Leaf only READS from your apps; it never writes your other data into them.
 * Writing (for example logging a set in Daily Log) is always "ask first", and that can't be changed.
 * The rules themselves are in [Links].
 */
object Connect {
    data class App(val id: String, val pkg: String, val label: String, val part: String, val offline: Boolean)

    val APPS = listOf(
        App(Mascot.NIGHTWISE, "com.nightwise.app", "Nightwise", Seeds.BODY, offline = false),
        App(Mascot.DAILY_LOG, "app.dailylog.tracker", "Daily Log", Seeds.BODY, offline = false),
        App(Mascot.ROCK_GEM, "au.rockgem.guide", "Rock & Gem Guide", Seeds.KNOWLEDGE, offline = false),
        App(Mascot.WORKSHOP, "au.workshop.app", "Workshop", Seeds.CORE, offline = false),
    )

    /** Kinds of data each part already understands. New fields of these kinds join automatically. */
    private val KNOWN_KINDS = setOf("sleep", "energy", "bedtime", "food", "water", "workout", "weight", "habit", "verse",
        "stat", "mineral", "find", "trip", "permit", "job", "stock", "sale", "money", "calendar", "design", "note")

    /** The most Leaf takes from an app in one go (the link kit's own limit), so a faulty app can't fill its store. */
    private const val MOST = 200_000
    private const val EVERY = 25 * 60_000L

    private val lock = Mutex()

    private fun uri(app: App, path: String) = Uri.parse("content://${app.pkg}.seedling/$path")

    fun installed(ctx: Context, app: App): Long? = try {
        ctx.packageManager.getPackageInfo(app.pkg, 0).longVersionCode
    } catch (e: PackageManager.NameNotFoundException) { null }

    private fun core(ctx: Context) = SeedRuntime.brain(ctx, Seeds.CORE) as CoreBrain

    // ------------------------------------------------------------------ the door

    /** Who would answer. Any app can claim an address, so Leaf checks it's the right one before every use. */
    fun door(ctx: Context, app: App): Links.Door {
        val here = installed(ctx, app) != null
        val answers = ctx.packageManager.resolveContentProvider("${app.pkg}.seedling", 0)?.packageName
        return when {
            answers != null && answers != app.pkg -> Links.Door.STRANGER
            !here -> Links.Door.NOT_INSTALLED
            answers == null -> Links.Door.NO_DOOR
            ctx.checkSelfPermission("${app.pkg}.permission.SEEDLING") != PackageManager.PERMISSION_GRANTED -> Links.Door.LOCKED
            else -> Links.Door.OPEN
        }
    }

    /** SHA-256 of the certificate the app is signed with now. */
    private fun key(ctx: Context, app: App): String? = try {
        ctx.packageManager.getPackageInfo(app.pkg, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo?.apkContentsSigners
            ?.map { s -> MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) } }
            ?.minOrNull()
    } catch (e: Exception) { null }

    /** True when the app is still signed with the key it had when you connected it (or a proper successor of it). */
    private fun sameKey(ctx: Context, app: App, known: String): Boolean = try {
        ctx.packageManager.hasSigningCertificate(app.pkg, known.chunked(2).map { it.toInt(16).toByte() }.toByteArray(), PackageManager.CERT_INPUT_SHA256)
    } catch (e: Exception) { false }

    /** Connected, not stopped, and the real app is behind the door. Checked before every read and every write. */
    private fun usable(ctx: Context, core: CoreBrain, app: App): Boolean = contract(core, app) != null &&
        core.store.get("hold:${app.id}") == null && door(ctx, app) == Links.Door.OPEN &&
        core.store.get("key:${app.id}").let { it == null || sameKey(ctx, app, it) }

    private fun readJson(ctx: Context, app: App, path: String): JSONObject? = try {
        ctx.contentResolver.query(uri(app, path), null, null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(c.getColumnIndexOrThrow("json"))?.takeIf { it.length <= MOST }?.let { JSONObject(it) } else null
        }
    } catch (e: Exception) { null }

    // ------------------------------------------------------------------ contracts

    private fun JSONArray?.objects(): List<JSONObject> = (0 until (this?.length() ?: 0)).mapNotNull { this!!.optJSONObject(it) }

    private fun parse(o: JSONObject) = Links.Contract(
        o.optString("version"),
        o.optJSONArray("offers").objects().map { Links.Offer(it.optString("key"), it.optString("kind"), Text.clip(it.optString("what").ifBlank { it.optString("key") }, 90)) },
        o.optJSONArray("actions").objects().map { Links.Act(it.optString("name"), Text.clip(it.optString("what"), 90)) },
    )

    private fun read(s: String?): JSONObject? = s?.let { try { JSONObject(it) } catch (e: Exception) { null } }
    private fun contract(core: CoreBrain, app: App): Links.Contract? = read(core.store.get("contract:${app.id}"))?.let(::parse)

    /** Look at every app: is it there, has its link changed, and is there news? [now] doesn't wait for the half hour. */
    suspend fun check(ctx: Context, core: CoreBrain, now: Boolean = false) = lock.withLock {
        if (Policy.paused(ctx)) return@withLock
        for (app in APPS) try { check(ctx, core, app, now) } catch (e: CancellationException) { throw e } catch (e: Exception) {
            core.journal("Couldn't check ${app.label}: ${e.message}")
        }
    }

    private fun check(ctx: Context, core: CoreBrain, app: App, now: Boolean) {
        val st = core.store
        if (st.get("off:${app.id}") != null || door(ctx, app) != Links.Door.OPEN) return
        val key = key(ctx, app) ?: return
        val old = contract(core, app)
        val known = st.get("key:${app.id}")
        if (old != null && known == null) st.put("key:${app.id}", key) // connected before Leaf kept track of keys
        val newKey = old != null && known != null && !sameKey(ctx, app, known)
        if (newKey) st.put("hold:${app.id}", "1")

        val fresh = readJson(ctx, app, "contract")
        if (fresh != null) adapt(ctx, core, app, old, fresh, key, newKey)
        if (!usable(ctx, core, app) || !Policy.allowed(ctx, app.part, Policy.YOUR_APPS)) return
        pull(ctx, core, app, now)
        if (Mascot.enabled(ctx, app.id)) deliverNotices(ctx, app)
    }

    /** Compare the app's contract with the one you approved, and adapt. */
    private fun adapt(ctx: Context, core: CoreBrain, app: App, old: Links.Contract?, fresh: JSONObject, key: String, newKey: Boolean) {
        val st = core.store
        val next = parse(fresh)
        val c = Links.change(old, next, KNOWN_KINDS, newKey)
        val waiting = read(st.get("contractApproval:${app.id}"))
        when (c.step) {
            Links.Step.SAME, Links.Step.JOIN -> {
                // The key and the version are the ones you know, so nothing is left to ask.
                for (k in listOf("hold", "contractApproval")) st.delete("$k:${app.id}")
                if (c.step == Links.Step.SAME) return
                if (c.added.isNotEmpty()) core.journal("${app.label} update: mapped in ${c.added.joinToString()} automatically.")
                if (c.gone.isNotEmpty()) core.journal("${app.label} update: ${c.gone.joinToString()} disappeared, so anything using it is paused until it returns.")
                st.put("contract:${app.id}", fresh.toString())
            }
            Links.Step.ASK, Links.Step.HOLD -> {
                if (c.step == Links.Step.HOLD && old != null) st.put("hold:${app.id}", "1")
                val print = "${next.print}|$key"
                if (st.get("declined:${app.id}") == print) return // you already said no to exactly this
                if (waiting?.optString("print") == print && waiting.optJSONObject("contract") != null) return
                st.put("contractApproval:${app.id}", JSONObject().put("contract", fresh).put("why", c.why).put("print", print).put("key", key).toString())
                core.journal("${app.label} is waiting for your yes or no. ${c.why}")
                Nudge.post(ctx, Seeds.CORE, if (old == null) "${app.label} can connect to Leaf now. Tap to see what it would share." else "${app.label}: ${c.why}",
                    kind = "approval", extras = Intent(ctx, SettingsActivity::class.java).putExtra(SettingsActivity.SECTION, "apps"))
            }
        }
    }

    data class Ask(val app: App, val title: String, val why: String)

    fun pendingApprovals(ctx: Context): List<Ask> = APPS.mapNotNull { app -> pending(ctx, app) }

    fun pending(ctx: Context, app: App): Ask? {
        val core = core(ctx)
        val p = read(core.store.get("contractApproval:${app.id}")) ?: return null
        if (door(ctx, app) != Links.Door.OPEN) return null
        val c = p.optJSONObject("contract")?.let(::parse) ?: return null
        if (contract(core, app) != null) return Ask(app, "${app.label} has changed. Keep it connected?", p.optString("why"))
        return Ask(app, "Connect ${app.label} to Leaf?", "Leaf would read ${list(Links.brief(c.offers))}." +
            (if (c.actions.isEmpty()) "" else " When you ask, it could also ${list(c.actions.map { it.what })}, and it checks with you every time."))
    }

    private fun list(l: List<String>) = if (l.size < 2) l.joinToString() else l.dropLast(1).joinToString(", ") + " and " + l.last()

    /** Your yes or no. A yes reads the app straight away. */
    suspend fun approve(ctx: Context, app: App, yes: Boolean) {
        val core = core(ctx)
        val st = core.store
        lock.withLock {
            val p = read(st.get("contractApproval:${app.id}")) ?: return
            st.delete("contractApproval:${app.id}")
            if (!yes) {
                st.put("declined:${app.id}", p.optString("print"))
                core.journal("You said no to ${app.label} for now." + if (contract(core, app) != null && st.get("hold:${app.id}") == null) " What you'd already approved keeps working." else "")
                return
            }
            // What was shown is what gets connected: a different copy of the app has to ask again.
            if (p.optString("key").isNotBlank() && p.optString("key") != key(ctx, app)) return@withLock
            st.put("contract:${app.id}", p.getJSONObject("contract").toString())
            key(ctx, app)?.let { st.put("key:${app.id}", it) }
            for (k in listOf("hold", "declined", "off")) st.delete("$k:${app.id}")
            core.journal("You connected ${app.label}. ${p.optString("why")}".trim())
        }
        check(ctx, core, now = true)
    }

    /** Look again at an app you disconnected or said no to. Nothing is read until you allow it. */
    suspend fun reconsider(ctx: Context, app: App) {
        val core = core(ctx)
        for (k in listOf("off", "declined")) core.store.delete("$k:${app.id}")
        check(ctx, core, now = true)
    }

    /** Stop reading an app and forget what was copied from it. What you learned or logged in Leaf itself stays. */
    suspend fun disconnect(ctx: Context, app: App) = lock.withLock {
        val core = core(ctx)
        for (k in listOf("contract", "contractApproval", "declined", "hold", "key", "appdata", "newsAt", "pulled", "sent", "paused", "appVersion")) core.store.delete("$k:${app.id}")
        core.store.put("off:${app.id}", "1")
        if (app.id == Mascot.WORKSHOP) People.clear(ctx)
        for (part in listOf(Seeds.BODY, Seeds.MIND, Seeds.KNOWLEDGE)) Bus.send(core.ctx, part, Msg.METRIC, JSONObject().put("app", app.id).put("forget", true))
        core.journal("You disconnected ${app.label}. Leaf forgot what it had copied from it.")
    }

    // ------------------------------------------------------------------ how each link stands

    data class Look(val app: App, val state: Links.State, val head: String, val help: String, val shares: List<Pair<String, String>>, val can: List<String>, val waiting: List<String>)

    fun look(ctx: Context, app: App): Look {
        val core = core(ctx)
        val st = core.store
        val c = contract(core, app)
        val data = data(ctx, app.id)
        val at = newsAt(ctx, app.id)
        val people = if (app.id == Mascot.WORKSHOP && c?.offers?.any { it.key == "people" } == true) People.count(ctx) else 0
        val held = st.get("hold:${app.id}") != null
        val off = st.get("off:${app.id}") != null || st.get("declined:${app.id}").let { it != null && (c == null || held) && st.get("contractApproval:${app.id}") == null }
        val s = Links.state(door(ctx, app), c != null && !held, st.get("contractApproval:${app.id}") != null, off,
            Policy.allowed(ctx, app.part, Policy.YOUR_APPS), data.length() + people, at, System.currentTimeMillis())
        val (head, help) = Links.words(app.label, s, Seeds.name(app.part), if (at > 0) Text.ago(at) else "")
        return Look(app, s, head, help,
            c?.offers.orEmpty().map { o -> o.what.replaceFirstChar { it.uppercase() } to (if (o.key == "people") (if (people > 0) "$people" else "") else shown(data.opt(o.key), o.kind)) },
            c?.actions.orEmpty().map { it.what }, unfinished(core, app).map { it.optString("text") })
    }

    private fun shown(v: Any?, kind: String): String = when (v) {
        null, JSONObject.NULL -> ""
        is Number -> if (kind == "money") Links.dollars(v.toDouble()) else Links.plain(v.toDouble())
        is JSONArray -> "${v.length()}"
        is JSONObject -> v.keys().asSequence().mapNotNull { k -> (v.opt(k) as? Number)?.let { "$k ${Links.plain(it.toDouble())}" } }.joinToString(", ")
        else -> Text.clip(Links.day(v.toString()), 80)
    }

    fun connected(ctx: Context): Int = APPS.count { Links.works(look(ctx, it).state) }

    // ------------------------------------------------------------------ reading

    private fun pull(ctx: Context, core: CoreBrain, app: App, force: Boolean) {
        val st = core.store
        val now = System.currentTimeMillis()
        if (!force && now - st.getLong("pulled:${app.id}") < EVERY) return
        val data = readJson(ctx, app, "summary") ?: return
        st.putNum("pulled:${app.id}", now)
        val offers = contract(core, app)?.offers.orEmpty()
        // Other people's details (Workshop contacts) are kept apart, never in memory or journals, and only if you approved them.
        if (app.id == Mascot.WORKSHOP) {
            if (offers.none { it.key == "people" }) People.clear(ctx) else data.optJSONArray("people")?.let { People.sync(ctx, it) }
        }
        val kept = JSONObject()
        for (o in offers) if (o.key != "people" && data.has(o.key)) kept.put(o.key, data.get(o.key))
        val before = st.get("appdata:${app.id}")
        val changed = before != kept.toString()
        val was = st.getLong("newsAt:${app.id}")
        val at = Links.newsAt(data.optLong("_at"), changed, before == null, was, now)
        st.put("appdata:${app.id}", kept.toString())
        st.putNum("newsAt:${app.id}", at)
        finished(core, app, data.optJSONArray("_done"))
        if (!changed && at == was) return // nothing new since last time
        Seen.log(ctx, app.part, app.label, "read ${kept.length()} kinds of data")
        // Let the right part know: Body gets sleep and training, Knowledge gets finds, and Mind looks for patterns.
        val msg = JSONObject().put("app", app.id).put("data", kept).put("day", Links.day(at)?.toString() ?: "")
        Bus.send(core.ctx, app.part, Msg.METRIC, msg)
        val forMind = offers.filter { it.kind in Links.FOR_MIND && kept.has(it.key) }
        if (app.part != Seeds.MIND && forMind.isNotEmpty() && Policy.allowed(ctx, Seeds.MIND, Policy.YOUR_APPS)) {
            Bus.send(core.ctx, Seeds.MIND, Msg.METRIC, JSONObject().put("app", app.id).put("day", Links.day(at)?.toString() ?: "")
                .put("data", JSONObject().apply { for (o in forMind) put(o.key, kept.get(o.key)) }))
        }
    }

    fun data(ctx: Context, appId: String): JSONObject = read(core(ctx).store.get("appdata:$appId")) ?: JSONObject()

    /** When the app's figures date from, or 0 when Leaf can't tell. */
    fun newsAt(ctx: Context, appId: String): Long = core(ctx).store.getLong("newsAt:$appId")

    /** How many days old the app's figures are: 0 for today's, null when Leaf can't tell. */
    fun daysOld(ctx: Context, appId: String): Long? = Links.day(newsAt(ctx, appId))?.let { ChronoUnit.DAYS.between(it, LocalDate.now()) }

    /** Daily Log's six stats, for the skill tree. */
    fun dailyLogStats(ctx: Context): Map<String, Double> {
        val s = data(ctx, Mascot.DAILY_LOG).optJSONObject("stats") ?: return emptyMap()
        return Stats.DAILY_LOG.mapNotNull { k -> s.optDouble(k.lowercase()).takeIf { !it.isNaN() }?.let { k to it } }.toMap()
    }

    /** One-liners from your apps for briefings, including the business sidekick. Old figures are left out or dated. */
    fun briefLines(ctx: Context, kind: String): String {
        val sb = StringBuilder()
        val nw = data(ctx, Mascot.NIGHTWISE)
        val nights = daysOld(ctx, Mascot.NIGHTWISE)
        nw.optString("tonight_bedtime").takeIf { it.isNotBlank() && nights == 0L }?.let { sb.append("- Nightwise: tonight's bedtime $it\n") }
        nw.optString("sleep_debt").takeIf { it.isNotBlank() && nights != null && nights <= 1 }?.let { sb.append("- Nightwise: sleep debt $it\n") }
        val dl = data(ctx, Mascot.DAILY_LOG)
        dl.optString("today").takeIf { it.isNotBlank() }?.let {
            when (daysOld(ctx, Mascot.DAILY_LOG)) { 0L -> sb.append("- Daily Log today: $it\n"); 1L -> if (kind == "morning") sb.append("- Daily Log yesterday: $it\n") }
        }
        Links.trip(data(ctx, Mascot.ROCK_GEM).optString("next_trip"), LocalDateTime.now())?.let { sb.append("- Rock & Gem Guide: next trip $it\n") }
        if (kind != "evening") sb.append(Business.lines(ctx))
        return sb.toString()
    }

    /** What an app last shared, for answering a question: null when it isn't connected or its figures are over two weeks old. */
    private fun recent(ctx: Context, id: String): Pair<JSONObject, LocalDate?>? {
        val d = data(ctx, id)
        if (d.length() == 0 || !usable(ctx, core(ctx), APPS.first { it.id == id }) || (daysOld(ctx, id) ?: 0) > 14) return null
        return d to Links.day(newsAt(ctx, id))
    }

    /** What the apps a question touches on have shared, a dated line each, for Leaf to answer from. */
    fun asked(ctx: Context, about: Set<String>): List<String> {
        val today = LocalDate.now()
        val out = ArrayList<String>()
        if (About.BUSINESS in about) recent(ctx, Mascot.WORKSHOP).let { out.addAll(Business.asked(it?.first ?: JSONObject(), it?.second, today)) }
        recent(ctx, Mascot.DAILY_LOG)?.let { (d, day) -> out.addAll(Links.dailyLog(d, about, day, today)) }
        recent(ctx, Mascot.NIGHTWISE)?.let { (d, day) -> out.addAll(Links.nightwise(d, about, day, today)) }
        recent(ctx, Mascot.ROCK_GEM)?.let { (d, _) -> out.addAll(Links.rockGem(d, about, LocalDateTime.now())) }
        return out
    }

    /** Workshop jobs past their date, from recent figures only. */
    fun overdueJobs(ctx: Context): Int =
        if ((daysOld(ctx, Mascot.WORKSHOP) ?: Long.MAX_VALUE) > Links.OLD_DAYS) 0 else data(ctx, Mascot.WORKSHOP).optInt("jobs_overdue", 0)

    /** The name of an action an app offers whose name contains [word] (e.g. "workout"), if it's connected. */
    fun actionLike(ctx: Context, appId: String, word: String): String? {
        val app = APPS.firstOrNull { it.id == appId } ?: return null
        return offered(ctx, app).map { it.name }.firstOrNull { it.contains(word, ignoreCase = true) }
    }

    private fun offered(ctx: Context, app: App): List<Links.Act> = core(ctx).let { if (usable(ctx, it, app)) contract(it, app)?.actions.orEmpty() else emptyList() }

    /** What your apps can take, for the model: only the ones [said] names, since a longer list muddles a small model. Blank when that leaves nothing. */
    fun canWrite(ctx: Context, said: String? = null): String = APPS.filter { said == null || Links.named(said, it.label) }.mapNotNull { app ->
        offered(ctx, app).takeIf { it.isNotEmpty() }?.let { l -> "${app.label}: " + l.joinToString(", ") { "${it.name} (${it.what})" } }
    }.joinToString("; ")

    // ------------------------------------------------------------------ writing (always ask first)

    private fun find(name: String): App? = name.lowercase().trim().let { n ->
        APPS.firstOrNull { n == it.id || n == it.label.lowercase() } ?: n.takeIf { it.length >= 4 }?.let { APPS.firstOrNull { a -> n.contains(a.label.lowercase().substringBefore(' ')) } }
    }

    /** A request put in order before you're asked about it: (the request, or null with the reason it can't be done). */
    fun prepare(ctx: Context, args: JSONObject): Pair<JSONObject?, String> {
        val app = find(args.optString("app")) ?: return null to "I don't know an app called \"${args.optString("app")}\"."
        val can = offered(ctx, app).map { it.name }
        if (can.isEmpty()) return null to "${app.label} isn't connected, or doesn't let Leaf add anything."
        val action = Links.action(args.optString("action"), can) ?: return null to "${app.label} doesn't offer \"${args.optString("action")}\". It offers: ${can.joinToString()}."
        val details = args.optJSONObject("details") ?: read(args.optString("details").takeIf { it.trim().startsWith("{") })
            ?: JSONObject().apply {
                args.optString("details").takeIf { it.isNotBlank() }?.let { put("text", it) }
                for (k in args.keys()) if (k !in setOf("app", "action", "details")) put(k, args.get(k))
            }
        if (details.toString().length > 2_000) return null to "That's too long to add to ${app.label}."
        return JSONObject().put("app", app.label).put("action", action).put("details", details) to ""
    }

    /** The question you're asked, showing everything that would be sent. */
    fun sentence(ctx: Context, args: JSONObject): Pair<String, String> {
        val app = find(args.optString("app"))
        val d = args.optJSONObject("details") ?: JSONObject().apply { args.optString("details").takeIf { it.isNotBlank() }?.let { put("text", it) } }
        val what = app?.let { a -> contract(core(ctx), a)?.actions?.firstOrNull { it.name == args.optString("action") }?.what } ?: ""
        return Links.ask(app?.label ?: args.optString("app"), args.optString("action"), what, d.keys().asSequence().associateWith { d.opt(it)?.toString() ?: "" }) to
            (if (app?.offline == false) "${app.label} can go online. Only this is sent to it." else "")
    }

    /** Carry out an approved action in one of your apps. */
    fun write(ctx: Context, args: JSONObject): String {
        val core = core(ctx)
        val (ready, why) = prepare(ctx, args)
        if (ready == null) return why
        val app = find(ready.optString("app"))!!
        return try {
            val r = ctx.contentResolver.call(uri(app, ""), "action", ready.optString("action"), Bundle().apply { putString("json", ready.getJSONObject("details").toString()) })
            val id = r?.getLong("id", 0L) ?: 0L
            if (id > 0) {
                val text = sentence(ctx, ready).first.trimEnd('?')
                core.store.put("sent:${app.id}", JSONArray((unfinished(core, app) + JSONObject().put("id", id).put("text", text)).takeLast(20)).toString())
                "Ready for ${app.label}. It goes in when you next open it."
            } else r?.getString("message")?.let { Text.clip(it, 200) } ?: "Done in ${app.label}."
        } catch (e: Exception) { "${app.label} refused: ${e.message}" }
    }

    private fun unfinished(core: CoreBrain, app: App): List<JSONObject> =
        try { JSONArray(core.store.get("sent:${app.id}") ?: "[]").objects() } catch (e: Exception) { emptyList() }

    /** The app says what became of the requests it was given. */
    private fun finished(core: CoreBrain, app: App, done: JSONArray?) {
        val waiting = unfinished(core, app)
        if (waiting.isEmpty() || done == null) return
        val said = done.objects().associateBy { it.optLong("id") }
        for (w in waiting) said[w.optLong("id")]?.let { core.journal("${app.label}: ${w.optString("text")}. ${Text.clip(it.optString("said"), 120)}".trim()) }
        core.store.put("sent:${app.id}", JSONArray(waiting.filter { it.optLong("id") !in said }).toString())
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
        // Workshop only shares while it's open, so its figures can be days behind. Older ones aren't worth repeating.
        val old = Connect.daysOld(ctx, Mascot.WORKSHOP)
        if (w.length() == 0 || old == null || old > Links.OLD_DAYS) return ""
        val sb = StringBuilder()
        w.optInt("jobs_overdue", -1).takeIf { it > 0 }?.let { sb.append("- Workshop: $it job(s) overdue\n") }
        w.optInt("jobs_awaiting_approval", -1).takeIf { it > 0 }?.let { sb.append("- Workshop: $it job(s) waiting on customer approval\n") }
        w.optInt("slow_stock", -1).takeIf { it > 0 }?.let { sb.append("- Workshop: $it item(s) unsold for 90+ days\n") }
        w.optString("cash_warning").takeIf { it.isNotBlank() }?.let { sb.append("- Workshop: $it\n") }
        return sb.toString()
    }

    /** Every figure Workshop shares, zeros included, for a question about the business. [asOf] is the day they date from, null when Leaf can't tell. */
    fun asked(w: JSONObject, asOf: LocalDate?, today: LocalDate): List<String> {
        if (w.length() == 0) return listOf("Workshop app: not connected or nothing recent from it, so there are no job, stock or sales figures.")
        fun n(key: String, what: String) = if (w.has(key) && !w.isNull(key)) "$what: ${w.optInt(key)}." else null
        fun money(key: String) = w.optDouble(key).takeIf { !it.isNaN() }
        val owed = money("bas_gst_owed")
        return listOfNotNull(
            when (asOf) { today -> null; null -> "Workshop's figures: Leaf can't tell which day they're from."; else -> "Workshop last shared its figures ${Links.on(asOf, today)}, so they may have changed since." },
            n("jobs_open", "Workshop jobs open"), n("jobs_overdue", "Workshop jobs overdue"),
            n("jobs_awaiting_approval", "Workshop items out on approval that are due back"),
            n("sales_7d", "Workshop sales in the last 7 days"),
            n("slow_stock", "Workshop items unsold for 90 days or more"), n("low_stock", "Workshop items running low"),
            if (w.has("cash_warning")) "Workshop invoices overdue: ${w.optString("cash_warning").ifBlank { "none" }.removeSuffix(" overdue")}." else null,
            if (owed == null) null else "Next BAS: ${w.optString("bas_quarter").ifBlank { "this quarter" }}, due ${Links.day(w.optString("bas_due")).ifBlank { "on a day Leaf isn't given" }}. " +
                (if (owed < 0) "GST refund so far: ${Links.dollars(-owed)}." else "GST to pay so far: ${Links.dollars(owed)}.") + (money("bas_sales")?.let { " Sales in it, GST included: ${Links.dollars(it)}." } ?: ""),
            if (owed == null) "Workshop money amounts: Leaf isn't given these." else "Other Workshop money amounts, such as profit: Leaf isn't given these.",
        )
    }

    /** What Workshop works out for your next BAS. [owed] is below zero when a refund is due, and [asOf] is the day the figures date from. */
    data class Bas(val quarter: String, val due: LocalDate?, val owed: Double, val sales: Double, val asOf: LocalDate?)

    /** The BAS you'll lodge next, or null when Workshop doesn't share it (its link is older, or GST is switched off there). */
    fun bas(ctx: Context): Bas? {
        val w = Connect.data(ctx, Mascot.WORKSHOP)
        val owed = w.optDouble("bas_gst_owed").takeIf { !it.isNaN() } ?: return null
        return Bas(w.optString("bas_quarter"), try { LocalDate.parse(w.optString("bas_due")) } catch (e: Exception) { null },
            owed, w.optDouble("bas_sales", 0.0), Links.day(Connect.newsAt(ctx, Mascot.WORKSHOP)))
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

    fun clear(ctx: Context) { db(ctx).writableDatabase.delete("people", null, arrayOf<String>()) }

    fun count(ctx: Context): Int = db(ctx).readableDatabase.rawQuery("SELECT COUNT(*) FROM people", arrayOf<String>()).use { if (it.moveToFirst()) it.getInt(0) else 0 }

    /** Details only when your question names that person, by first name or in full. */
    fun mentioned(ctx: Context, question: String): String =
        db(ctx).readableDatabase.rawQuery("SELECT name, details FROM people", arrayOf<String>()).use { c ->
            val sb = StringBuilder()
            while (c.moveToNext()) if (Links.names(question, c.getString(0))) {
                sb.append("- ").append(line(c.getString(0), try { JSONObject(c.getString(1)) } catch (e: Exception) { JSONObject() })).append("\n")
            }
            sb.toString()
        }

    fun line(name: String, d: JSONObject): String = "$name (${d.optString("role").ifBlank { "contact" }} in Workshop). " +
        "Last sale: ${d.optString("last").ifBlank { "not recorded" }}. Birthday: ${d.optString("bday").ifBlank { "not recorded" }}."
}
