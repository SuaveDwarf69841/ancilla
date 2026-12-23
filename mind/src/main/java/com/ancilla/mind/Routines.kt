package com.ancilla.mind

import com.ancilla.seed.Bus
import com.ancilla.seed.Msg
import com.ancilla.seed.Seeds
import org.json.JSONArray
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

/**
 * Habits you choose to build ("stretch", "read 20 minutes"), checked in by chat.
 * No streaks to lose and no guilt: just how many days this week against your own target,
 * and a gentle note on which days tend to work.
 */
object Routines {
    private fun load(m: MindBrain): JSONArray = try { JSONArray(m.store.get("routines") ?: "[]") } catch (e: Exception) { JSONArray() }
    private fun save(m: MindBrain, a: JSONArray) = m.store.put("routines", a.toString())

    private fun find(a: JSONArray, name: String): JSONObject? {
        val n = name.trim().lowercase()
        if (n.isEmpty()) return null
        val all = (0 until a.length()).map { a.getJSONObject(it) }
        // The exact name wins, so "read" never ticks off "read 20 minutes" when both are tracked.
        return all.firstOrNull { it.optString("name").lowercase() == n } ?: all.firstOrNull {
            val h = it.optString("name").lowercase()
            h.startsWith(n) || n.startsWith(h)
        }
    }

    private fun days(h: JSONObject): List<LocalDate> {
        val d = h.optJSONArray("done") ?: JSONArray()
        return (0 until d.length()).mapNotNull { runCatching { LocalDate.parse(d.getString(it)) }.getOrNull() }
    }

    fun add(m: MindBrain, name: String, perWeek: Int): String {
        val n = name.trim().take(60)
        if (n.isBlank()) return "What's the habit?"
        val a = load(m)
        if ((0 until a.length()).any { a.getJSONObject(it).optString("name").equals(n, ignoreCase = true) }) return "You're already tracking \"$n\"."
        if (a.length() >= 8) return "That's eight habits already. Building fewer at once tends to work better."
        val target = perWeek.coerceIn(1, 7)
        a.put(JSONObject().put("name", n).put("perWeek", target).put("since", LocalDate.now().toString()).put("done", JSONArray()))
        save(m, a)
        return "Tracking \"$n\", $target day${if (target == 1) "" else "s"} a week. Tell me when you've done it."
    }

    fun done(m: MindBrain, name: String): String {
        val a = load(m)
        val h = find(a, name) ?: return if (a.length() == 0) "No habits yet. Say which one you'd like to build." else
            "Which one? You're tracking: " + (0 until a.length()).joinToString { a.getJSONObject(it).optString("name") }
        val today = LocalDate.now()
        if (today in days(h)) return "${h.optString("name")} is already ticked off today."
        val ds = (days(h) + today).distinct().filter { !it.isBefore(today.minusDays(56)) }.sorted()
        h.put("done", JSONArray(ds.map { it.toString() }))
        val first = h.optString("awarded") != today.toString() // undoing and ticking again earns nothing extra
        h.put("awarded", today.toString())
        save(m, a)
        if (first) Bus.send(m.ctx, Seeds.CORE, Msg.AWARD, JSONObject().put("stat", "focus").put("base", 0.2).put("why", "kept a habit: ${h.optString("name")}"))
        val week = ds.count { !it.isBefore(today.minusDays(6)) }
        return "Noted: ${h.optString("name")}. That's $week of ${h.optInt("perWeek")} this week."
    }

    /** Takes back today's tick, for a tap by mistake. */
    fun undo(m: MindBrain, name: String): String {
        val a = load(m)
        val h = find(a, name) ?: return "I'm not tracking that."
        h.put("done", JSONArray(days(h).filter { it != LocalDate.now() }.map { it.toString() }))
        save(m, a)
        return "Taken back: ${h.optString("name")}."
    }

    /** Every day kept for a habit, up to eight weeks. */
    fun history(m: MindBrain, name: String): Set<LocalDate> = find(load(m), name)?.let { days(it).toSet() } ?: emptySet()

    /** Fills in or clears a day that was forgotten. Only today's tick earns anything. */
    fun mark(m: MindBrain, name: String, day: LocalDate, on: Boolean): String {
        val today = LocalDate.now()
        if (day == today) return if (on) done(m, name) else undo(m, name)
        val a = load(m)
        val h = find(a, name) ?: return "I'm not tracking that."
        h.put("done", JSONArray(marked(days(h), day, on, today).map { it.toString() }))
        save(m, a)
        return if (on) "Filled in." else "Cleared."
    }

    fun marked(ds: List<LocalDate>, day: LocalDate, on: Boolean, today: LocalDate): List<LocalDate> =
        (if (on) ds + day else ds - day).distinct().filter { !it.isAfter(today) && !it.isBefore(today.minusDays(56)) }.sorted()

    /** A habit for the screen: [week] is the last seven days, oldest first, ending today. */
    data class Item(val name: String, val perWeek: Int, val week: List<Boolean>) { val doneToday get() = week.last() }

    fun list(m: MindBrain): List<Item> {
        val a = load(m)
        val today = LocalDate.now()
        return (0 until a.length()).map { a.getJSONObject(it) }.map { h ->
            val ds = days(h).toSet()
            Item(h.optString("name"), h.optInt("perWeek", 7), (6 downTo 0).map { today.minusDays(it.toLong()) in ds })
        }
    }

    fun drop(m: MindBrain, name: String): String {
        val a = load(m)
        val h = find(a, name) ?: return "I'm not tracking that."
        val keep = JSONArray()
        for (i in 0 until a.length()) if (a.getJSONObject(i) !== h) keep.put(a.getJSONObject(i))
        save(m, keep)
        return "Stopped tracking \"${h.optString("name")}\". Its history is kept in Memory."
            .also { Bus.send(m.ctx, Seeds.MEMORY, Msg.STORE, JSONObject().put("kind", "habit").put("importance", 0.3)
                .put("text", "Stopped tracking the habit \"${h.optString("name")}\" after ${days(h).size} check-ins.")) }
    }

    /** Habits not done today whose week target isn't met yet. */
    private fun openToday(m: MindBrain): List<String> {
        val a = load(m)
        val today = LocalDate.now()
        return (0 until a.length()).map { a.getJSONObject(it) }.filter { h ->
            val ds = days(h)
            today !in ds && ds.count { !it.isBefore(today.minusDays(6)) } < h.optInt("perWeek", 7)
        }.map { it.optString("name") }.filter { it.isNotBlank() }
    }

    /** Evening: habits still open today, only where this week's target isn't met yet. */
    fun eveningLine(m: MindBrain): String? {
        val open = openToday(m)
        return if (open.isEmpty()) null else "Still open today, if you want them: ${open.joinToString(", ")}."
    }

    /** Morning: "Habits for today: read 20 minutes and stretches." At most four, so it stays a glance. */
    fun morningLine(open: List<String>): String? = when {
        open.isEmpty() -> null
        open.size == 1 -> "Habit for today: ${open[0]}."
        open.size <= 4 -> "Habits for today: " + open.dropLast(1).joinToString(", ") + " and " + open.last() + "."
        else -> "Habits for today: " + open.take(4).joinToString(", ") + " and ${open.size - 4} more."
    }

    fun morningLine(m: MindBrain): String? = morningLine(openToday(m))

    /** Days in a row a habit was done, counting today if done, else up to yesterday. */
    fun streak(days: List<LocalDate>, today: LocalDate): Int {
        val set = days.toSet()
        var d = if (today in set) today else today.minusDays(1)
        var n = 0
        while (d in set) { n++; d = d.minusDays(1) }
        return n
    }

    /** Daily habits on a run of three days or more, longest first. */
    fun streakLine(streaks: List<Pair<String, Int>>): String? {
        val good = streaks.filter { it.second >= 3 }.sortedByDescending { it.second }
        if (good.isEmpty()) return null
        return "On a roll: " + good.take(3).joinToString(", ") { "${it.first} ${it.second} days" } + "."
    }

    fun streakLine(m: MindBrain): String? {
        val a = load(m)
        val today = LocalDate.now()
        return streakLine((0 until a.length()).map { a.getJSONObject(it) }.filter { it.optInt("perWeek", 7) >= 7 }
            .map { it.optString("name") to streak(days(it), today) })
    }

    /** Sunday: each habit against its target, and which weekdays tend to work. */
    fun weekLines(m: MindBrain): List<String> {
        val a = load(m)
        val today = LocalDate.now()
        val out = ArrayList<String>()
        for (i in 0 until a.length()) {
            val h = a.getJSONObject(i)
            val ds = days(h)
            val week = ds.count { !it.isBefore(today.minusDays(6)) }
            out.add("${h.optString("name")}: $week of ${h.optInt("perWeek")} days" + (bestDays(ds)?.let { "; $it" } ?: "") + ".")
        }
        return out
    }

    /** Which weekdays tend to work, once there are enough days to tell. */
    fun bestDays(ds: Collection<LocalDate>): String? {
        if (ds.size < 8) return null
        val byDay = ds.groupingBy { it.dayOfWeek }.eachCount()
        val best = byDay.maxByOrNull { it.value }?.key ?: return null
        val worst = DayOfWeek.values().filter { (byDay[it] ?: 0) == 0 }
        return "${best.getDisplayName(TextStyle.FULL, Locale.getDefault())}s work best" +
            if (worst.size in 1..2) ", " + worst.joinToString(" and ") { it.getDisplayName(TextStyle.FULL, Locale.getDefault()) + "s" } + " not yet" else ""
    }

    fun summary(m: MindBrain): String? {
        val a = load(m)
        if (a.length() == 0) return null
        val today = LocalDate.now()
        return "Habits: " + (0 until a.length()).joinToString("; ") { i ->
            val h = a.getJSONObject(i)
            val ds = days(h)
            "${h.optString("name")} ${ds.count { !it.isBefore(today.minusDays(6)) }}/${h.optInt("perWeek")} this week" + if (today in ds) " (done today)" else ""
        } + "."
    }
}
