package com.ancilla.core

import com.ancilla.seed.About
import com.ancilla.seed.Days
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The plain rules behind Leaf's links with your apps: how a link stands and what would fix it, what a
 * changed contract means, how old an app's news is, and how a request to write is put to you.
 * Nothing here touches Android, so the rules can be tested on their own. [Connect] does the work.
 */
object Links {
    /** What Leaf finds when it looks for an app's door, before opening it. */
    enum class Door { NOT_INSTALLED, NO_DOOR, STRANGER, LOCKED, OPEN }

    enum class State { NOT_INSTALLED, NO_DOOR, STRANGER, LOCKED, OFF, ASKING, SILENT, READ_OFF, EMPTY, OLD, CONNECTED }

    /** News older than this is no longer used, and the page suggests opening the app. */
    const val OLD_DAYS = 3L
    private const val DAY = 86_400_000L

    fun state(door: Door, connected: Boolean, asking: Boolean, off: Boolean, mayRead: Boolean, kinds: Int, newsAt: Long, now: Long): State = when {
        door == Door.NOT_INSTALLED -> State.NOT_INSTALLED
        door == Door.NO_DOOR -> State.NO_DOOR
        door == Door.STRANGER -> State.STRANGER
        door == Door.LOCKED -> State.LOCKED
        off -> State.OFF
        asking && !connected -> State.ASKING
        !connected -> State.SILENT
        !mayRead -> State.READ_OFF
        kinds == 0 -> State.EMPTY
        newsAt > 0 && now - newsAt > OLD_DAYS * DAY -> State.OLD
        else -> State.CONNECTED
    }

    fun works(s: State) = s == State.CONNECTED || s == State.OLD

    /** How the link stands, and what to do about it. [ago] is when the app last had news, in words. */
    fun words(app: String, s: State, part: String, ago: String): Pair<String, String> = when (s) {
        State.NOT_INSTALLED -> "Not on this phone" to "Leaf will find it once it's installed."
        State.NO_DOOR -> "Installed, not linked yet" to "This copy of $app was built without Leaf's link. Add the link, then install the new build over this one."
        State.STRANGER -> "Something else is answering" to "Another app is using $app's link address, so Leaf won't read from it or send it anything. Remove any app you don't recognise, then check again."
        State.LOCKED -> "The link doesn't recognise Leaf" to "$app's link was made for a different copy of Leaf. It needs the current link, then a new build."
        State.OFF -> "Not connected" to "Leaf isn't reading anything from it."
        State.ASKING -> "Waiting for your OK" to "Nothing is read until you allow it."
        State.SILENT -> "Linked, but nothing shared yet" to "Open $app and leave it on screen for a few seconds. It shares its news while it's open."
        State.READ_OFF -> "Connected, but reading is off" to "$part isn't allowed to read your apps."
        State.EMPTY -> "Connected, but sharing nothing" to "Open $app once. If this stays, its link is an older one that can't read its records, so it needs the current link."
        State.OLD -> "Connected, last news $ago" to "Open $app so it can share what's new. Leaf doesn't use figures this old."
        State.CONNECTED -> (if (ago.isBlank()) "Connected" else "Connected, last news $ago") to ""
    }

    // ------------------------------------------------------------------ contracts

    data class Offer(val key: String, val kind: String, val what: String)
    data class Act(val name: String, val what: String)
    data class Contract(val version: String, val offers: List<Offer>, val actions: List<Act>) {
        val major get() = version.substringBefore('.')
        /** The same for two contracts that share and do the same things, however they are worded. */
        val print get() = major + "|" + offers.map { "${it.key}:${it.kind}" }.sorted().joinToString(",") + "|" + actions.map { it.name }.sorted().joinToString(",")
    }

    /** SAME: nothing to do. JOIN: takes effect by itself. ASK: waits for you, the old link keeps working. HOLD: nothing works until you say yes. */
    enum class Step { SAME, JOIN, ASK, HOLD }
    data class Change(val step: Step, val why: String, val added: List<String> = emptyList(), val gone: List<String> = emptyList())

    fun change(old: Contract?, new: Contract, knownKinds: Set<String>, newKey: Boolean): Change {
        if (old == null) return Change(Step.HOLD, "It isn't connected yet.")
        if (newKey) return Change(Step.HOLD, "It was signed with a different key than last time. Say yes only if you installed it yourself.")
        if (old.major != new.major) return Change(Step.HOLD, "Its link changed a lot in the last update, so Leaf has stopped until you check it.")
        val had = old.offers.map { it.key }.toSet()
        val has = new.offers.map { it.key }.toSet()
        val added = new.offers.filter { it.key !in had }
        val gone = old.offers.filter { it.key !in has }.map { it.key }
        val strange = added.filter { it.kind !in knownKinds }
        val acts = new.actions.filter { a -> old.actions.none { it.name == a.name } }
        if (strange.isNotEmpty() || acts.isNotEmpty()) return Change(Step.ASK, listOfNotNull(
            strange.takeIf { it.isNotEmpty() }?.let { l -> "It can now also share ${l.joinToString(", ") { it.what }}." },
            acts.takeIf { it.isNotEmpty() }?.let { l -> "It can now also ${l.joinToString(", ") { it.what }}, each time only if you approve it." },
        ).joinToString(" "), added.map { it.key }, gone)
        if (old.print == new.print && old.version == new.version) return Change(Step.SAME, "")
        return Change(Step.JOIN, "", added.map { it.key }, gone)
    }

    /** Mind looks for patterns with your mood in these. Running totals and the like would only mislead it. */
    val FOR_MIND = setOf("habit", "energy", "water", "workout")

    // ------------------------------------------------------------------ how old the news is

    /** The day an app's figures belong to, or null when Leaf can't tell. */
    fun day(newsAt: Long, zone: ZoneId = ZoneId.systemDefault()): LocalDate? =
        if (newsAt <= 0) null else Instant.ofEpochMilli(newsAt).atZone(zone).toLocalDate()

    /**
     * When the app's news dates from. Newer links say so themselves ([said]). For older ones it is the first
     * time Leaf saw these figures, and unknown (0) for figures it already had before it kept track.
     */
    fun newsAt(said: Long, changed: Boolean, first: Boolean, before: Long, now: Long): Long = when {
        said in 1..(now + 5 * 60_000L) -> said
        changed && !first -> now
        else -> before
    }

    private val AT = Regex("(\\d{4}-\\d\\d-\\d\\d)T(\\d\\d:\\d\\d)")
    private val DAY_TIME = DateTimeFormatter.ofPattern("EEE d MMM HH:mm", Locale.ENGLISH)

    /** Rock & Gem Guide's planned trip in readable dates, or null once it's over. */
    fun trip(s: String, now: LocalDateTime): String? {
        if (s.isBlank()) return null
        val times = AT.findAll(s).mapNotNull { try { LocalDateTime.parse(it.value) } catch (e: Exception) { null } }.toList()
        if (times.isNotEmpty() && times.max().let { if (times.size == 1) it.toLocalDate().plusDays(1).atStartOfDay() else it } < now) return null
        return AT.replace(s) { m -> try { LocalDateTime.parse(m.value).format(DAY_TIME) } catch (e: Exception) { m.value } }
    }

    // ------------------------------------------------------------------ what an app shared, as records Leaf answers from

    /** "today", "yesterday", "on Monday", "on 3 Dec", or "on a day Leaf can't tell". */
    fun on(day: LocalDate?, today: LocalDate): String =
        if (day == null) "on a day Leaf can't tell" else Days.past(day, today).let { if (it == "today" || it == "yesterday") it else "on $it" }

    private fun num(d: JSONObject, key: String): Double? = d.optDouble(key).takeIf { !it.isNaN() }

    /** Water, weight and food by the day come from Body, which keeps them; this is Daily Log's own line for the day. */
    fun dailyLog(d: JSONObject, about: Set<String>, day: LocalDate?, today: LocalDate): List<String> = listOfNotNull(
        if (about.any { it in setOf(About.FOOD, About.WATER, About.BODY) }) d.optString("today").ifBlank { null }?.let { "Daily Log ${on(day, today)}: ${it.trimEnd('.')}." } else null,
        if (About.TRAINING in about) num(d, "workouts_today")?.let { "Workouts in Daily Log ${on(day, today)}: ${plain(it)}." } else null,
        if (About.HABITS in about) num(d, "habits_pct")?.let { "Habits done in Daily Log ${on(day, today)}: ${plain(it)}%." } else null,
    )

    fun nightwise(d: JSONObject, about: Set<String>, day: LocalDate?, today: LocalDate): List<String> = if (About.SLEEP !in about) emptyList() else listOfNotNull(
        d.optString("sleep_debt").ifBlank { null }?.let { "Sleep debt, from Nightwise${if (day == today) "" else " ${on(day, today)}"}: ${it.trimEnd('.')}." },
        num(d, "last_mood")?.let { "How they rated their last morning in Nightwise: ${plain(it)} out of 5." },
    )

    fun rockGem(d: JSONObject, about: Set<String>, now: LocalDateTime): List<String> {
        if (About.TRIPS !in about) return emptyList()
        val finds = d.optJSONArray("recent_finds")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }.orEmpty()
        return listOfNotNull(
            trip(d.optString("next_trip"), now)?.let { "Next trip in Rock & Gem Guide: $it." },
            num(d, "finds_total")?.let { "Finds logged in Rock & Gem Guide: ${plain(it)}." },
            finds.take(6).map { f -> listOf(f.optString("name"), f.optString("where"), day(f.optString("date"))).filter { it.isNotBlank() }.joinToString(", ") }
                .filter { it.isNotBlank() }.takeIf { it.isNotEmpty() }?.let { "Latest finds in Rock & Gem Guide: ${it.joinToString("; ")}." },
        )
    }

    // ------------------------------------------------------------------ who or what a message names

    /** Whether they name an app: "daily log", "dailylog", "rock and gem". Leaf also has a workshop list, so Workshop alone counts only as "workshop app" or "in Workshop". */
    fun named(said: String, app: String): Boolean {
        val s = said.lowercase(Locale.ENGLISH).replace("&", "and")
        return when (app.lowercase(Locale.ENGLISH).replace("&", "and").substringBefore(' ')) {
            "daily", "dailylog" -> Regex("\\bdaily ?log\\b").containsMatchIn(s)
            "rock", "rockgem" -> Regex("\\brock( and |-?)?gem\\b").containsMatchIn(s)
            "nightwise" -> "nightwise" in s
            "workshop" -> Regex("\\bworkshop app\\b").containsMatchIn(s) || Regex("\\b(in|into|to) Workshop\\b(?! list)").containsMatchIn(said)
            else -> false
        }
    }

    /** First names that are also ordinary words, plenty of them stones: on their own they don't mean the person. */
    private val WORDS = ("will may june april august grace hope faith joy rose ruby jade opal pearl amber gem jasper garnet coral crystal " +
        "mark rob bill sue pat jack art dean chance summer autumn dawn eve sky ash olive ivy iris lily heather daisy sandy rocky cliff reed " +
        "forest hunter mason miles grant frank ernest max drew chase wade carol penny rich guy ray gene job christian major king price long young").split(' ').toSet()

    /**
     * Whether a question names this person. Whole words only, so "job" never brings up Jo. A first name that is
     * also a word counts with the surname, or with a capital letter in the middle of the question.
     */
    fun names(question: String, person: String): Boolean {
        val name = person.trim().replace(Regex("\\s+"), " ")
        if (name.length < 2) return false
        fun whole(s: String, vararg o: RegexOption) = Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(s) + "(?![\\p{L}\\p{N}])", o.toSet()).find(question)
        val first = name.substringBefore(' ')
        if (name != first && whole(name, RegexOption.IGNORE_CASE) != null) return true
        if (first.length < 2) return false
        if (first.lowercase() !in WORDS) return whole(first, RegexOption.IGNORE_CASE) != null
        val at = whole(first.replaceFirstChar { it.uppercase() })?.range?.first ?: return false
        return question.substring(0, at).trimEnd().let { it.isNotEmpty() && it.last() !in ".?!" }
    }

    // ------------------------------------------------------------------ asking before writing

    /** Everything an approved request would send, put as a question. Nothing that isn't shown here is sent. */
    fun ask(app: String, action: String, what: String, details: Map<String, String>): String {
        val d = details.filterValues { it.isNotBlank() }
        fun only(vararg keys: String) = d.keys.all { it in keys }
        val num = { k: String -> d[k]?.toDoubleOrNull() }
        return when {
            action == "log_water" && only("glasses") && num("glasses") != null ->
                num("glasses")!!.let { n -> "Add ${plain(n)} glass${if (n == 1.0) "" else "es"} of water to $app?" }
            action == "log_water" && only("ml") && num("ml") != null -> "Add ${plain(num("ml")!!)} ml of water to $app?"
            action == "add_note" && only("text") && d.isNotEmpty() -> "Add this note to $app: \"${d["text"]}\"?"
            action == "add_find" && only("name", "date", "where", "note") && d["name"] != null ->
                "Add ${d["name"]} to your finds in $app" + (d["where"]?.let { ", found at $it" } ?: "") + (d["date"]?.let { " on ${date(it)}" } ?: "") +
                    (d["note"]?.let { ", with the note \"$it\"" } ?: "") + "?"
            else -> "${what.ifBlank { action.replace('_', ' ') }.replaceFirstChar { it.uppercase() }} in $app" +
                (if (d.isEmpty()) "" else ": " + d.entries.joinToString(", ") { (k, v) -> if (k == "text") v else "${k.replace('_', ' ')} $v" }) + "?"
        }
    }

    private val BAS = listOf("bas_quarter", "bas_due", "bas_sales", "bas_gst_sales", "bas_gst_purchases", "bas_gst_owed")

    /** What an app would share, for the sentence that asks you. The six BAS figures are one thing to you, so they read as one. Any other is named. */
    fun brief(offers: List<Offer>): List<String> {
        if (!offers.map { it.key }.containsAll(BAS)) return offers.map { it.what }
        return offers.filter { it.key !in BAS || it.key == BAS[0] }
            .map { if (it.key == BAS[0]) "your next BAS (its quarter, due date, sales, and the GST collected, paid and owed)" else it.what }
    }

    fun dollars(n: Double): String = (if (n <= -0.005) "-$" else "$") + String.format(Locale.ENGLISH, "%,.2f", kotlin.math.abs(n))
    /** "2027-02-28" as "28 Feb 2027". Anything else stays as the app wrote it. */
    fun day(s: String): String = if (s.length != 10) s else try { LocalDate.parse(s).format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)) } catch (e: Exception) { s }
    private fun date(s: String) = try { LocalDate.parse(s).format(DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)) } catch (e: Exception) { s }
    fun plain(n: Double): String = if (n == n.toLong().toDouble()) n.toLong().toString() else String.format(Locale.ENGLISH, "%.1f", n)

    /** The action the model meant: "log water" and "Log_Water" are both log_water. */
    fun action(said: String, offered: List<String>): String? {
        val s = said.substringBefore('(').trim().lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_')
        return offered.firstOrNull { it == said } ?: offered.firstOrNull { it.lowercase() == s }
    }
}
