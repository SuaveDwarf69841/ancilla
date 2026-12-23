package com.ancilla.knowledge

import com.ancilla.seed.Bus
import com.ancilla.seed.Msg
import com.ancilla.seed.Seeds
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.format.DateTimeParseException

/**
 * Field trips for rocks and gems: plan one, get the kit list and safety reminders the day before,
 * and log what you find. Finds go to Memory and count toward Fieldcraft.
 */
object Trips {
    val KIT = listOf(
        "Miner's Right (carry it)", "written consent for the lease or tenement, if needed",
        "5 L of water per person per day", "PLB or satellite messenger", "first-aid kit with snake bandages",
        "hat, sunscreen, long sleeves", "rock hammer and safety glasses", "10x hand lens", "streak plate and magnet",
        "sample bags and a marker", "spare tyre and fuel",
    )

    private fun load(kb: KnowledgeBrain): JSONArray = try { JSONArray(kb.store.get("trips") ?: "[]") } catch (e: Exception) { JSONArray() }
    private fun save(kb: KnowledgeBrain, a: JSONArray) = kb.store.put("trips", a.toString())

    fun plan(kb: KnowledgeBrain, place: String, date: String): String {
        if (place.isBlank()) return "Where are you going?"
        val d = try { LocalDate.parse(date.trim()) } catch (e: DateTimeParseException) { null }
            ?: return "Which day is the trip to ${place.trim()}?"
        val a = load(kb)
        a.put(JSONObject().put("place", place.trim().take(80)).put("date", d.toString()).put("reminded", false))
        save(kb, a)
        kb.journal("Planned a field trip to $place on $d.")
        val summer = d.monthValue in listOf(11, 12, 1, 2, 3)
        return "Trip saved: $place, ${com.ancilla.seed.Days.ahead(d, LocalDate.now())}. I'll send the kit list the day before." +
            (if (summer) " It's the hot season, so start early and carry extra water." else "") +
            " Check the tenement map for who holds the ground, and tell someone your route and return time."
    }

    fun upcoming(kb: KnowledgeBrain): List<JSONObject> {
        val today = LocalDate.now()
        val a = load(kb)
        return (0 until a.length()).map { a.getJSONObject(it) }.filter { !LocalDate.parse(it.optString("date")).isBefore(today) }
            .sortedBy { it.optString("date") }
    }

    /** Daily: the day before a trip, send the kit list and safety reminder once. */
    fun tick(kb: KnowledgeBrain) {
        val tomorrow = LocalDate.now().plusDays(1).toString()
        val a = load(kb)
        var changed = false
        for (i in 0 until a.length()) {
            val t = a.getJSONObject(i)
            if (t.optString("date") == tomorrow && !t.optBoolean("reminded")) {
                t.put("reminded", true); changed = true
                Bus.send(kb.ctx, Seeds.CORE, Msg.INSIGHT, JSONObject().put("kind", "trip").put("text",
                    "Field trip to ${t.optString("place")} tomorrow. Pack: ${KIT.take(7).joinToString(", ")}. Tell someone your route and when you'll be back."))
            }
        }
        // The evening of a trip: one follow-up to log finds while they're fresh.
        if (java.time.LocalTime.now().hour >= 18) {
            val today = LocalDate.now().toString()
            for (i in 0 until a.length()) {
                val t = a.getJSONObject(i)
                if (t.optString("date") != today || t.optBoolean("followed")) continue
                t.put("followed", true); changed = true
                Bus.send(kb.ctx, Seeds.CORE, Msg.INSIGHT, JSONObject().put("kind", "trip").put("text",
                    followUp(t.optString("place"), kb.store.getLong("findsOn:$today").toInt())))
            }
        }
        // Keep the list short: trips more than 60 days old drop off.
        val keep = JSONArray()
        for (i in 0 until a.length()) {
            val t = a.getJSONObject(i)
            if (!LocalDate.parse(t.optString("date")).isBefore(LocalDate.now().minusDays(60))) keep.put(t) else changed = true
        }
        if (changed) save(kb, keep)
    }

    fun logFind(kb: KnowledgeBrain, what: String, where: String, note: String): String {
        if (what.isBlank()) return "What did you find?"
        val place = where.ifBlank { upcoming(kb).firstOrNull { it.optString("date") == LocalDate.now().toString() }?.optString("place") ?: "" }
        val text = "Find: $what" + (if (place.isNotBlank()) " at $place" else "") + " on ${LocalDate.now()}." + (if (note.isNotBlank()) " $note" else "")
        Bus.send(kb.ctx, Seeds.MEMORY, Msg.STORE, JSONObject().put("kind", "find").put("importance", 0.6).put("text", text))
        Bus.send(kb.ctx, Seeds.CORE, Msg.AWARD, JSONObject().put("stat", "fieldcraft").put("base", 0.5).put("why", "logged a find: $what"))
        val n = kb.store.getLong("finds") + 1
        kb.store.putNum("finds", n)
        val dayKey = "findsOn:${LocalDate.now()}"
        kb.store.putNum(dayKey, kb.store.getLong(dayKey) + 1)
        return "Logged: $what${if (place.isNotBlank()) " at $place" else ""}. That's find number $n. A photo and a streak test will help confirm it later."
    }

    /** Sunday: finds and trips over the last 30 days. Empty when there's been neither. */
    fun monthLine(finds: Int, places: List<String>, total: Long): String? {
        if (finds == 0 && places.isEmpty()) return null
        if (finds == 0) return "${places.size} trip${if (places.size == 1) "" else "s"} in the last 30 days (${places.distinct().joinToString(", ")}), no finds logged."
        val trips = if (places.isEmpty()) "" else " over ${places.size} trip${if (places.size == 1) "" else "s"} (${places.distinct().joinToString(", ")})"
        return "Finds in the last 30 days: $finds$trips." + if (total > finds) " $total logged in all." else ""
    }

    fun monthLine(kb: KnowledgeBrain): String? {
        val today = LocalDate.now()
        val finds = (0L until 30L).sumOf { kb.store.getLong("findsOn:${today.minusDays(it)}") }.toInt()
        val a = load(kb)
        val places = (0 until a.length()).map { a.getJSONObject(it) }.filter {
            val d = try { LocalDate.parse(it.optString("date")) } catch (e: Exception) { null }
            d != null && !d.isAfter(today) && !d.isBefore(today.minusDays(29))
        }.map { it.optString("place") }
        return monthLine(finds, places, kb.store.getLong("finds"))
    }

    /** What Leaf says the evening of a trip. */
    fun followUp(place: String, findsToday: Int): String = when (findsToday) {
        0 -> "Back from $place? Tell me anything you found, like \"found red jasper by the creek\", and I'll log it while it's fresh."
        1 -> "Back from $place? One find logged today. Anything else worth noting before you forget where it came from?"
        else -> "Back from $place? $findsToday finds logged today. A photo and a streak test of each will help confirm them."
    }

    fun briefLine(kb: KnowledgeBrain): String? {
        val t = upcoming(kb).firstOrNull() ?: return null
        val days = java.time.temporal.ChronoUnit.DAYS.between(LocalDate.now(), LocalDate.parse(t.optString("date")))
        return when (days) {
            0L -> "Field trip today: ${t.optString("place")}. Water, PLB, and tell someone your return time."
            1L -> "Field trip tomorrow: ${t.optString("place")}."
            in 2..14 -> "Field trip to ${t.optString("place")} in $days days."
            else -> null
        }
    }
}
