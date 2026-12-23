package com.ancilla.knowledge

import android.content.ContentValues
import com.ancilla.seed.Bus
import com.ancilla.seed.Msg
import com.ancilla.seed.Seeds
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToLong

/**
 * Spaced repetition with FSRS (the free scheduler Anki now uses). Each card has a
 * stability (how many days until you'd likely forget) and a difficulty. Grades:
 * 1 Again, 2 Hard, 3 Good, 4 Easy. Leaf aims for 90% recall.
 */
object Fsrs {
    private val W = doubleArrayOf(
        0.4072, 1.1829, 3.1262, 15.4722, 7.2102, 0.5316, 1.0651, 0.0234, 1.616,
        0.1544, 1.0824, 1.9813, 0.0953, 0.2975, 2.2042, 0.2407, 2.9466, 0.5034, 0.6567,
    )
    private const val DECAY = -0.5
    private const val FACTOR = 19.0 / 81.0
    const val RETENTION = 0.9

    data class State(val stability: Double, val difficulty: Double)

    fun retrievability(elapsedDays: Double, s: Double): Double = (1 + FACTOR * elapsedDays / s).pow(DECAY)

    fun interval(s: Double): Long = max(1L, min(36500L, (s / FACTOR * (RETENTION.pow(1 / DECAY) - 1)).roundToLong()))

    private fun d0(g: Int) = (W[4] - exp(W[5] * (g - 1)) + 1).coerceIn(1.0, 10.0)

    fun next(prev: State?, grade: Int, elapsedDays: Double): State {
        val g = grade.coerceIn(1, 4)
        if (prev == null || prev.stability <= 0) return State(W[g - 1], d0(g))
        val r = retrievability(elapsedDays, prev.stability)
        val dNew = run {
            val delta = -W[6] * (g - 3)
            val damped = prev.difficulty + delta * (10 - prev.difficulty) / 9
            (W[7] * d0(4) + (1 - W[7]) * damped).coerceIn(1.0, 10.0)
        }
        val sNew = if (g == 1) {
            min(prev.stability, W[11] * prev.difficulty.pow(-W[12]) * ((prev.stability + 1).pow(W[13]) - 1) * exp(W[14] * (1 - r)))
        } else {
            val hard = if (g == 2) W[15] else 1.0
            val easy = if (g == 4) W[16] else 1.0
            prev.stability * (1 + exp(W[8]) * (11 - prev.difficulty) * prev.stability.pow(-W[9]) * (exp(W[10] * (1 - r)) - 1) * hard * easy)
        }
        return State(max(0.1, sNew), dNew)
    }

    @Suppress("unused") fun halfLifeDays(s: Double) = s * ln(2.0)
}

class Tutor(private val kb: KnowledgeBrain) {
    data class Card(val id: Long, val front: String, val back: String, val topic: String, val due: Long,
                    val stability: Double, val difficulty: Double, val reps: Int, val lapses: Int, val last: Long)

    private val db get() = kb.db

    fun add(front: String, back: String, topic: String = ""): Long {
        val now = System.currentTimeMillis()
        return db.writableDatabase.insert("cards", null, ContentValues().apply {
            put("front", front.take(400)); put("back", back.take(1200)); put("topic", topic.take(60))
            put("created", now); put("due", now + 12 * 3_600_000L)
        })
    }

    private fun read(c: android.database.Cursor) = Card(c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getLong(4),
        c.getDouble(5), c.getDouble(6), c.getInt(7), c.getInt(8), c.getLong(9))

    private val COLS = "id, front, back, topic, due, stability, difficulty, reps, lapses, last"

    fun due(limit: Int = 20): List<Card> =
        db.readableDatabase.rawQuery("SELECT $COLS FROM cards WHERE due <= ? ORDER BY due LIMIT ?",
            arrayOf(System.currentTimeMillis().toString(), limit.toString())).use { c ->
            val out = ArrayList<Card>(); while (c.moveToNext()) out.add(read(c)); out
        }

    fun all(limit: Int = 200): List<Card> =
        db.readableDatabase.rawQuery("SELECT $COLS FROM cards ORDER BY id DESC LIMIT ?", arrayOf(limit.toString())).use { c ->
            val out = ArrayList<Card>(); while (c.moveToNext()) out.add(read(c)); out
        }

    fun dueCount(): Int = db.readableDatabase.rawQuery("SELECT COUNT(*) FROM cards WHERE due <= ?",
        arrayOf(System.currentTimeMillis().toString())).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }

    fun count(): Int = db.readableDatabase.rawQuery("SELECT COUNT(*) FROM cards", arrayOf<String>()).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }

    fun minutesFor(n: Int) = max(1, (n * 20 + 59) / 60)

    /** Record a grade, reschedule the card, and return the days until it comes back. */
    fun grade(card: Card, grade: Int): Long {
        val now = System.currentTimeMillis()
        val elapsed = if (card.last > 0) (now - card.last) / 86_400_000.0 else 0.0
        val prev = if (card.reps == 0) null else Fsrs.State(card.stability, card.difficulty)
        val st = Fsrs.next(prev, grade, elapsed)
        val days = if (grade == 1) 0L else Fsrs.interval(st.stability)
        val due = if (grade == 1) now + 10 * 60_000L else now + days * 86_400_000L
        db.writableDatabase.update("cards", ContentValues().apply {
            put("stability", st.stability); put("difficulty", st.difficulty); put("due", due); put("last", now)
            put("reps", card.reps + 1); put("lapses", card.lapses + if (grade == 1 && card.reps > 0) 1 else 0)
        }, "id = ?", arrayOf(card.id.toString()))
        db.writableDatabase.insert("reviews", null, ContentValues().apply { put("ts", now); put("card", card.id); put("grade", grade) })
        return days
    }

    fun remove(id: Long) {
        // Removing a card you made is your choice, made on screen; Leaf never removes cards on its own.
        db.writableDatabase.delete("cards", "id = ?", arrayOf(id.toString()))
    }

    private fun startOfToday() = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

    fun reviewedToday(): Int = reviewedSince(startOfToday())

    fun reviewedSince(ts: Long): Int = db.readableDatabase.rawQuery("SELECT COUNT(*) FROM reviews WHERE ts >= ?",
        arrayOf(ts.toString())).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }

    /** Days you reviewed cards in the last 60, newest last. */
    fun reviewDays(): List<LocalDate> {
        val zone = ZoneId.systemDefault()
        val since = System.currentTimeMillis() - 60L * 86_400_000L
        return db.readableDatabase.rawQuery("SELECT ts FROM reviews WHERE ts >= ?", arrayOf(since.toString())).use { c ->
            val out = java.util.TreeSet<LocalDate>()
            while (c.moveToNext()) out.add(java.time.Instant.ofEpochMilli(c.getLong(0)).atZone(zone).toLocalDate())
            out.toList()
        }
    }

    companion object {
        /** Days in a row with reviews, counting today if done, else up to yesterday (still alive until midnight). */
        fun streak(days: List<LocalDate>, today: LocalDate): Int {
            val set = days.toSet()
            var d = if (today in set) today else today.minusDays(1)
            var n = 0
            while (d in set) { n++; d = d.minusDays(1) }
            return n
        }

        fun streakLine(n: Int, doneToday: Boolean): String? = when {
            n < 2 -> null
            doneToday -> "Review streak: $n days in a row."
            else -> "Review streak: $n days. A couple of cards before bed keeps it going."
        }
    }

    fun retentionText(): String {
        val since = System.currentTimeMillis() - 30L * 86_400_000L
        val (n, ok) = db.readableDatabase.rawQuery(
            "SELECT COUNT(*), SUM(CASE WHEN r.grade > 1 THEN 1 ELSE 0 END) FROM reviews r JOIN cards c ON c.id = r.card WHERE r.ts >= ? AND c.reps > 1",
            arrayOf(since.toString())).use { c -> if (c.moveToFirst()) c.getInt(0) to c.getInt(1) else 0 to 0 }
        return if (n < 10) "not enough reviews yet" else "${ok * 100 / n}% over the last month"
    }

    /** One gentle nudge a day when enough cards are waiting. */
    fun nudgeIfDue() {
        val n = dueCount()
        val today = LocalDate.now().toString()
        if (n < 5 || kb.store.get("tutorNudged") == today) return
        kb.store.put("tutorNudged", today)
        Bus.send(kb.ctx, Seeds.CORE, Msg.INSIGHT, JSONObject()
            .put("text", "$n review cards are ready. About ${minutesFor(n)} minutes keeps them fresh.").put("kind", "tutor"))
    }

    /** Hint-first: a small nudge toward the answer, never the answer itself. */
    fun hint(card: Card, attempt: String, level: Int): String {
        val system = "You are Leaf, a patient, plain-spoken tutor. Never reveal the answer. Give one short hint (one sentence). " +
            "Hint level $level of 3: level 1 is a gentle pointer, level 3 is nearly the answer without saying it."
        val prompt = "Question: ${card.front}\nCorrect answer (secret): ${card.back}\n" +
            (if (attempt.isNotBlank()) "Their attempt: $attempt\n" else "") + "Write the hint."
        val ai = com.ancilla.seed.Ai.generate(kb.ctx, system, prompt, temperature = 0.4)?.trim()
        if (!ai.isNullOrBlank() && !ai.contains(card.back, ignoreCase = true)) return ai
        val words = card.back.split(Regex("\\s+"))
        return when (level) {
            1 -> "It has ${words.size} word${if (words.size == 1) "" else "s"} and starts with \"${card.back.take(1)}\"."
            2 -> "It starts with \"${card.back.take(max(2, card.back.length / 4))}…\"."
            else -> words.joinToString(" ") { w -> w.take(1) + "_".repeat(max(0, w.length - 1)) }
        }
    }

    /** Check a typed attempt. Returns true if it's right (uses the model when loaded, else a close-match test). */
    fun check(card: Card, attempt: String): Boolean {
        val a = attempt.trim().lowercase()
        val b = card.back.trim().lowercase()
        if (a.isBlank()) return false
        if (a == b || (b.length > 3 && a.contains(b))) return true
        val ai = com.ancilla.seed.Ai.generate(kb.ctx,
            "You grade flashcard answers. Reply with only YES if the attempt means the same as the correct answer, otherwise only NO.",
            "Question: ${card.front}\nCorrect answer: ${card.back}\nAttempt: $attempt", temperature = 0.0)
        return ai?.trim()?.uppercase()?.startsWith("YES") == true
    }

    /** Turn some text (a library passage, a path step) into a few question/answer cards. */
    fun makeCards(topic: String, text: String, n: Int = 4): Int {
        val out = com.ancilla.seed.Ai.generate(kb.ctx,
            "You write flashcards. Reply with only a JSON array of objects with \"front\" (a question) and \"back\" (a short answer).",
            "Topic: $topic\nMake $n cards from this:\n${text.take(3000)}", temperature = 0.3) ?: return 0
        val json = out.substringAfter('[', "").substringBeforeLast(']', "")
        val arr = try { JSONArray("[$json]") } catch (e: Exception) { return 0 }
        var added = 0
        for (i in 0 until min(arr.length(), 8)) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optString("front").isBlank() || o.optString("back").isBlank()) continue
            add(o.optString("front"), o.optString("back"), topic); added++
        }
        return added
    }
}

/** Learning paths: a topic broken into ordered steps, built from your library when it can. */
object Paths {
    data class Path(val id: Long, val topic: String, val steps: List<String>, val done: Int)

    fun create(kb: KnowledgeBrain, topic: String): Path? {
        val passages = kb.search(topic, 3).joinToString("\n\n") { "[${it.title}] ${it.text}" }
        val out = com.ancilla.seed.Ai.generate(kb.ctx,
            "You plan learning. Reply with 5 to 8 lines, one step per line, each a concrete thing to learn or do, simplest first. No numbering, no extra text.",
            "They want to learn: $topic\n" + (if (passages.isNotBlank()) "Material they already have:\n$passages" else ""), temperature = 0.4)
            ?: return null
        val steps = out.lines().map { it.trim().trimStart('-', '*', '•', ' ').replace(Regex("^\\d+[.)]\\s*"), "") }
            .filter { it.length in 4..200 }.take(8)
        if (steps.size < 2) return null
        val id = kb.db.writableDatabase.insert("paths", null, ContentValues().apply {
            put("topic", topic.take(80)); put("steps", JSONArray(steps).toString()); put("created", System.currentTimeMillis())
        })
        kb.journal("Built a learning path for '$topic' (${steps.size} steps).")
        return Path(id, topic, steps, 0)
    }

    fun list(kb: KnowledgeBrain): List<Path> =
        kb.db.readableDatabase.rawQuery("SELECT id, topic, steps, done FROM paths ORDER BY id DESC", arrayOf<String>()).use { c ->
            val out = ArrayList<Path>()
            while (c.moveToNext()) {
                val arr = JSONArray(c.getString(2))
                out.add(Path(c.getLong(0), c.getString(1), (0 until arr.length()).map { arr.optString(it) }, c.getInt(3)))
            }
            out
        }

    fun advance(kb: KnowledgeBrain, p: Path) {
        kb.db.writableDatabase.update("paths", ContentValues().apply { put("done", min(p.steps.size, p.done + 1)) },
            "id = ?", arrayOf(p.id.toString()))
        Bus.send(kb.ctx, Seeds.CORE, Msg.AWARD, JSONObject().put("stat", "focus").put("base", 0.6)
            .put("why", "finished a step of ${p.topic}"))
    }

    fun current(kb: KnowledgeBrain): Pair<String, String>? =
        list(kb).firstOrNull { it.done < it.steps.size }?.let { it.topic to it.steps[it.done] }

    /** Teach-back: they explain it, Leaf points at the gaps with a question rather than a lecture. */
    fun teachBack(kb: KnowledgeBrain, topic: String, explanation: String): String {
        val passages = kb.search(topic, 2).joinToString("\n\n") { it.text }
        return com.ancilla.seed.Ai.generate(kb.ctx,
            "You are Leaf, their guide: calm, curious and plain-spoken. They are explaining a topic back to you to test their understanding. First say in one sentence what they got right. " +
                "Then name the single most important gap or mistake, and ask one question that would lead them to fix it. Under 90 words.",
            "Topic: $topic\n" + (if (passages.isNotBlank()) "Reference:\n$passages\n" else "") + "Their explanation:\n$explanation",
            temperature = 0.4)?.trim()
            ?: "Load a thinking model in Settings for teach-back feedback. Meanwhile: could you explain it to a 12-year-old in three sentences?"
    }
}

/** Hobby projects you're working on, with the next step for each. */
object Projects {
    data class Project(val id: Long, val name: String, val status: String, val next: String, val notes: String, val updated: Long)

    fun add(kb: KnowledgeBrain, name: String, next: String) {
        kb.db.writableDatabase.insert("projects", null, ContentValues().apply {
            put("name", name.take(80)); put("next_step", next.take(200)); put("updated", System.currentTimeMillis())
        })
    }

    fun update(kb: KnowledgeBrain, id: Long, next: String? = null, status: String? = null, note: String? = null) {
        val cur = all(kb).firstOrNull { it.id == id } ?: return
        kb.db.writableDatabase.update("projects", ContentValues().apply {
            next?.let { put("next_step", it.take(200)) }
            status?.let { put("status", it) }
            note?.let { put("notes", (cur.notes + "\n" + com.ancilla.seed.Text.stamp(System.currentTimeMillis()) + ": " + it).takeLast(4000)) }
            put("updated", System.currentTimeMillis())
        }, "id = ?", arrayOf(id.toString()))
        if (note != null || next != null) Bus.send(kb.ctx, Seeds.CORE, Msg.AWARD, JSONObject().put("stat", "craft").put("base", 0.4)
            .put("why", "moved ${cur.name} forward"))
    }

    fun all(kb: KnowledgeBrain): List<Project> =
        kb.db.readableDatabase.rawQuery("SELECT id, name, status, next_step, notes, updated FROM projects ORDER BY updated DESC", arrayOf<String>()).use { c ->
            val out = ArrayList<Project>()
            while (c.moveToNext()) out.add(Project(c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getString(4), c.getLong(5)))
            out
        }

    fun active(kb: KnowledgeBrain) = all(kb).filter { it.status == "active" }

    /** A project untouched for two weeks gets one quiet mention, then Leaf lets it be. */
    fun checkStale(kb: KnowledgeBrain) {
        val now = System.currentTimeMillis()
        for (p in active(kb)) {
            if (now - p.updated < 14L * 86_400_000L) continue
            val k = "staleSaid:${p.id}:${p.updated}"
            if (kb.store.get(k) != null) continue
            kb.store.put(k, "1")
            val step = if (p.next.isNotBlank()) " The next step you set was: ${p.next}." else ""
            Bus.send(kb.ctx, Seeds.CORE, Msg.INSIGHT, JSONObject()
                .put("text", "${p.name} hasn't moved in two weeks.$step Park it, or pick a ten-minute start?").put("kind", "project"))
        }
    }
}
