package com.ancilla.body

import com.ancilla.seed.Bus
import com.ancilla.seed.Msg
import com.ancilla.seed.Seeds
import org.json.JSONObject
import java.time.LocalDate

/**
 * A simple bodyweight program: four movement patterns, each a ladder of progressions.
 * Today's session follows readiness (harder when rested, lighter or none when not).
 * When every set reaches the top of the rep range with good form, that pattern moves up a rung.
 */
object Program {
    data class Rung(val name: String, val timed: Boolean = false)

    val LADDERS = linkedMapOf(
        "push" to listOf(
            Rung("wall push-ups"), Rung("incline push-ups"), Rung("knee push-ups"), Rung("push-ups"),
            Rung("diamond push-ups"), Rung("archer push-ups"), Rung("pseudo-planche push-ups"),
        ),
        "pull" to listOf(
            Rung("dead hang", timed = true), Rung("table rows, knees bent"), Rung("table rows, legs straight"),
            Rung("pull-up negatives (5 s down)"), Rung("chin-ups"), Rung("pull-ups"), Rung("archer pull-ups"),
        ),
        "legs" to listOf(
            Rung("squats"), Rung("split squats"), Rung("reverse lunges"), Rung("Bulgarian split squats"),
            Rung("assisted pistol squats"), Rung("pistol squats"),
        ),
        "core" to listOf(
            Rung("dead bugs"), Rung("plank", timed = true), Rung("hollow hold", timed = true),
            Rung("hanging knee raises"), Rung("hanging leg raises"), Rung("L-sit", timed = true),
        ),
    )

    /** Reps (or seconds for holds) that count as "done" for each set, and the top that earns a step up. */
    private fun range(r: Rung) = if (r.timed) 20 to 60 else 5 to 12

    fun level(b: BodyBrain, move: String): Int =
        b.store.getLong("prog:$move", 1).toInt().coerceIn(0, (LADDERS[move]?.size ?: 1) - 1)

    fun rung(b: BodyBrain, move: String): Rung = LADDERS.getValue(move)[level(b, move)]

    /** The exercise that sets logged now would count for. */
    fun doing(b: BodyBrain, move: String): String? {
        val m = move.lowercase().trim().let { key -> LADDERS.keys.firstOrNull { key.startsWith(it) } } ?: return null
        return LADDERS.getValue(m)[session(b)?.items?.firstOrNull { it.move == m }?.index ?: level(b, m)].name
    }

    /** One movement in today's session: which rung to do, how many sets, and the rep (or second) range. */
    data class Item(val move: String, val index: Int, val rung: Rung, val sets: Int, val lo: Int, val hi: Int, val done: String?)

    /** Today's session. [light] means every movement is a rung easier than usual. */
    data class Session(val light: Boolean, val items: List<Item>, val deload: Boolean = false, val returning: Int = 0)

    /**
     * Days since the last session when coming back from a week or more off (0 otherwise). The first
     * session back is a rung easier with two sets, so tendons get a gentle start.
     */
    fun daysOff(days: List<LocalDate>, today: LocalDate): Int {
        if (today in days) return 0
        val last = days.filter { it.isBefore(today) }.maxOrNull() ?: return 0
        val gap = java.time.temporal.ChronoUnit.DAYS.between(last, today).toInt()
        return if (gap >= 8 && days.size >= 3) gap else 0
    }

    /** Days with any sets logged, newest last (kept for ten weeks). */
    fun trainingDays(b: BodyBrain): List<LocalDate> =
        (b.store.get("prog:days") ?: "").split(",").mapNotNull { runCatching { LocalDate.parse(it) }.getOrNull() }

    private fun markDay(b: BodyBrain) {
        val today = LocalDate.now()
        val days = (trainingDays(b) + today).distinct().filter { !it.isBefore(today.minusDays(70)) }
        b.store.put("prog:days", days.joinToString(","))
        if (b.store.get("prog:blockStart") == null) b.store.put("prog:blockStart", today.toString())
    }

    /**
     * An easier week every so often lets tendons and joints catch up. After six weeks of steady
     * training (at least 12 sessions since the block began) the next week is a deload: same
     * exercises, two sets each. Then a new block starts.
     */
    fun deloadWeek(b: BodyBrain): Boolean {
        val today = LocalDate.now()
        b.store.get("prog:deloadUntil")?.let { runCatching { LocalDate.parse(it) }.getOrNull() }?.let { until ->
            if (!today.isAfter(until)) return true
            b.store.put("prog:deloadUntil", ""); b.store.put("prog:blockStart", today.toString())
        }
        val start = b.store.get("prog:blockStart")?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return false
        val sessions = trainingDays(b).count { !it.isBefore(start) }
        if (start.plusWeeks(6).isAfter(today) || sessions < 12) return false
        b.store.put("prog:deloadUntil", today.plusDays(6).toString())
        b.journal("Program: six weeks of steady training, so this week is a deload (two sets each).")
        return true
    }

    /** Today's session from readiness, or null on a rest day. */
    fun session(b: BodyBrain): Session? {
        val score = b.coach.readiness()?.score ?: 65
        val (sets, drop) = when {
            score >= 80 -> 4 to 0
            score >= 60 -> 3 to 0
            score >= 40 -> 2 to 1
            else -> return null
        }
        val deload = deloadWeek(b)
        val off = daysOff(trainingDays(b), LocalDate.now())
        val d = if (off > 0) maxOf(drop, 1) else drop
        return Session(d > 0, LADDERS.keys.map { move ->
            val lv = (level(b, move) - d).coerceAtLeast(0)
            val r = LADDERS.getValue(move)[lv]
            val (lo, hi) = range(r)
            Item(move, lv, r, if (deload || off > 0) minOf(sets, 2) else sets, lo, hi, doneToday(b, move))
        }, deload, off)
    }

    /** Evening: what's left of today's session. "Still to do from today's session: pull and core." */
    fun openLine(open: List<String>, total: Int): String? = when {
        open.isEmpty() || total == 0 -> null
        open.size == total -> "Today's session is still open. Even one set of each keeps the habit going."
        else -> "Still to do from today's session: " + (if (open.size == 1) open[0] else open.dropLast(1).joinToString(", ") + " and " + open.last()) + "."
    }

    fun eveningLine(b: BodyBrain): String? {
        if (b.recentWorkoutMinutes(1) >= 20) return null // trained some other way today; don't nag about the ladder
        val s = session(b) ?: return null
        return openLine(s.items.filter { it.done == null }.map { it.move }, s.items.size)
    }

    /** What was logged for this movement today, like "push-ups 12, 11, 10", or null. */
    fun doneToday(b: BodyBrain, move: String): String? =
        b.store.get("prog:done:$move")?.split("|", limit = 2)?.takeIf { it.size == 2 && it[0] == LocalDate.now().toString() }?.get(1)

    /** Today's session in one line, or null on a rest day. */
    fun today(b: BodyBrain): String? {
        val s = session(b) ?: return null
        val done = b.store.get("prog:done") == LocalDate.now().toString()
        val head = when {
            s.returning > 0 -> "Welcome back after ${s.returning} days off: an easy first session (a rung easier, two sets)"
            s.deload -> "Deload week (two sets each, let your joints catch up)"
            s.light -> "Light session (a rung easier today)"
            else -> "Today's session"
        }
        return "$head: " + s.items.joinToString(", ") { "${it.sets}×${it.lo}–${it.hi}${if (it.rung.timed) " s" else ""} ${it.rung.name}" } +
            if (done) ". Already logged today." else ". Rest 1–2 minutes between sets."
    }

    /**
     * Log one movement's sets, e.g. move "push", reps "12,12,11". Moves up a rung when every set
     * hits the top of the range (at least 3 sets). On a light day it is the easier rung that gets
     * logged, and that never moves a pattern up. Returns a short message for Leaf to say.
     */
    fun log(b: BodyBrain, move: String, reps: List<Int>): String {
        val m = move.lowercase().trim().let { key -> LADDERS.keys.firstOrNull { key.startsWith(it) } } ?: return "Which pattern: push, pull, legs or core?"
        if (reps.isEmpty() || reps.any { it <= 0 || it > 300 }) return "How many reps (or seconds) in each set?"
        val lv = level(b, m)
        val at = session(b)?.items?.firstOrNull { it.move == m }?.index ?: lv
        val r = LADDERS.getValue(m)[at]
        val (_, hi) = range(r)
        Logs.add(b, "sets", reps.sum().toDouble(), "$m: ${r.name} ${reps.joinToString(",")}")
        b.store.put("prog:done", LocalDate.now().toString())
        markDay(b)
        b.store.put("prog:done:$m", "${LocalDate.now()}|${r.name} ${reps.joinToString(", ")}${if (r.timed) " s" else ""}")
        Bus.send(b.ctx, Seeds.CORE, Msg.AWARD, JSONObject().put("stat", "strength").put("base", 0.4).put("why", "${r.name} session"))
        val ladder = LADDERS.getValue(m)
        if (at == lv && reps.size >= 3 && reps.all { it >= hi } && lv < ladder.size - 1) {
            b.store.putNum("prog:$m", (lv + 1).toLong())
            recordLevel(b, m, lv, lv + 1)
            Bus.send(b.ctx, Seeds.CORE, Msg.AWARD, JSONObject().put("stat", "strength").put("base", 2.0).put("why", "progressed to ${ladder[lv + 1].name}"))
            Bus.send(b.ctx, Seeds.MEMORY, Msg.STORE, JSONObject().put("kind", "body").put("importance", 0.5)
                .put("text", "Progressed from ${r.name} to ${ladder[lv + 1].name}."))
            b.journal("Program: ${m} moved up to ${ladder[lv + 1].name}.")
            return "Logged ${r.name}: ${reps.joinToString(", ")}. That's every set at $hi, so next time it's ${ladder[lv + 1].name}."
        }
        val unit = if (r.timed) " s" else ""
        val bestKey = "prog:best:$m:${r.name}"
        val pb = bestNote(b.store.getLong(bestKey).toInt(), reps, r.name, unit)
        if (reps.max() > b.store.getLong(bestKey)) b.store.putNum(bestKey, reps.max().toLong())
        if (pb != null && at == lv) return "Logged ${r.name}: ${reps.joinToString(", ") { "$it$unit" }}. $pb"
        if (at < lv) return "Logged ${r.name}: ${reps.joinToString(", ") { "$it$unit" }}. A light day, so your level stays where it is."
        return "Logged ${r.name}: ${reps.joinToString(", ") { "$it$unit" }}. Aim for ${if (reps.size < 3) "3 sets" else "$hi$unit on every set"} to move up."
    }

    /** "A new best set of 14 for push-ups." Only once there's an earlier best to beat. */
    fun bestNote(old: Int, reps: List<Int>, rung: String, unit: String = ""): String? {
        val top = reps.maxOrNull() ?: return null
        return if (old > 0 && top > old) "A new best set for ${softLower(rung)}: $top$unit, up from $old$unit." else null
    }

    /** "Incline push-up" -> "incline push-up", but keep names that start with a capital letter in a code, like "L-sit". */
    fun softLower(name: String): String =
        if (name.length >= 2 && name[0].isUpperCase() && name[1].isLowerCase()) name[0].lowercaseChar() + name.substring(1) else name

    /** Set where they are on a ladder, if Leaf's starting point is wrong (e.g. they can already do pull-ups). */
    fun setLevel(b: BodyBrain, move: String, name: String): String {
        val m = LADDERS.keys.firstOrNull { move.lowercase().startsWith(it) } ?: return "Which pattern: push, pull, legs or core?"
        val i = LADDERS.getValue(m).indexOfFirst { it.name.equals(name.trim(), ignoreCase = true) || it.name.startsWith(name.trim(), ignoreCase = true) }
        if (i < 0) return "That isn't on the $m ladder. Options: " + LADDERS.getValue(m).joinToString { it.name }
        recordLevel(b, m, level(b, m), i)
        b.store.putNum("prog:$m", i.toLong())
        return "Got it: your $m work starts at ${LADDERS.getValue(m)[i].name}."
    }

    /** Level changes per pattern, as (date, level) oldest first. The first entry also keeps where it started. */
    fun history(b: BodyBrain, move: String): List<Pair<LocalDate, Int>> =
        (b.store.get("prog:hist:$move") ?: "").split(",").mapNotNull { e ->
            val (d, l) = e.split(":").takeIf { it.size == 2 } ?: return@mapNotNull null
            runCatching { LocalDate.parse(d) to l.toInt() }.getOrNull()
        }

    private fun recordLevel(b: BodyBrain, move: String, from: Int, to: Int) {
        val today = LocalDate.now()
        var h = history(b, move)
        if (h.isEmpty()) h = listOf(today.minusDays(1) to from)
        h = (h + (today to to)).takeLast(40)
        b.store.put("prog:hist:$move", h.joinToString(",") { "${it.first}:${it.second}" })
    }

    /** "Four weeks ago push was knee push-ups; now it's push-ups." Only patterns that moved. */
    fun progressLines(hist: Map<String, List<Pair<LocalDate, Int>>>, today: LocalDate, days: Long = 28): List<String> {
        val since = today.minusDays(days)
        val out = ArrayList<String>()
        for ((move, h) in hist) {
            if (h.isEmpty()) continue
            val ladder = LADDERS[move] ?: continue
            val then = h.lastOrNull { !it.first.isAfter(since) }?.second ?: h.first().second
            val now = h.last().second
            if (now > then && now in ladder.indices && then in ladder.indices) out.add("$move: ${ladder[then].name} → ${ladder[now].name}")
        }
        return if (out.isEmpty()) emptyList() else listOf("Progress over the last four weeks: " + out.joinToString("; ") + ".")
    }

    fun summary(b: BodyBrain): String = "Bodyweight levels: " + LADDERS.keys.joinToString(", ") { "$it ${rung(b, it).name}" } + "."
}

/** Lines for the Sunday review: how training went this week. */
fun Program.weekLines(b: BodyBrain): List<String> {
    val since = LocalDate.now().minusDays(6)
    val n = trainingDays(b).count { !it.isBefore(since) }
    val out = ArrayList<String>()
    out.add("Bodyweight sessions this week: $n" + if (n >= 3) " — steady." else if (n == 0) "." else ", aim for three.")
    out.add(summary(b))
    out.addAll(progressLines(LADDERS.keys.associateWith { history(b, it) }, LocalDate.now()))
    val today = LocalDate.now()
    fun reps(from: Long, to: Long) = (from..to).sumOf { Logs.total(b, "sets", today.minusDays(it)) }.toInt()
    volumeLine(reps(0, 6), reps(7, 13))?.let { out.add(it) }
    return out
}

/** Total reps (and seconds of holds) this week against last week. */
fun Program.volumeLine(thisWeek: Int, lastWeek: Int): String? {
    if (thisWeek == 0 && lastWeek == 0) return null
    if (lastWeek == 0) return "Volume this week: $thisWeek reps."
    val pct = Math.round((thisWeek - lastWeek) * 100.0 / lastWeek).toInt()
    return when {
        pct >= 30 -> "Volume this week: $thisWeek reps, up $pct% on last week. A big jump; watch your joints."
        pct >= 5 -> "Volume this week: $thisWeek reps, up $pct% on last week."
        pct <= -30 -> "Volume this week: $thisWeek reps, down ${-pct}% on last week."
        pct <= -5 -> "Volume this week: $thisWeek reps, down ${-pct}% on last week."
        else -> "Volume this week: $thisWeek reps, about the same as last week."
    }
}
