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

/** What an answer does to a card. Plain Kotlin, tested. */
object Marking {
    private const val DAY = 86_400_000L

    /** [counts] is false when the answer says nothing about memory, so the card's history stays as it was. */
    data class Plan(val state: Fsrs.State, val due: Long, val days: Long, val counts: Boolean)

    /**
     * [shown] means the answer was in front of them a moment ago, in a lesson just read or among choices.
     * Getting it right then proves nothing yet, so it's asked again tomorrow. Getting it wrong still counts.
     */
    fun plan(card: Tutor.Card, grade: Int, shown: Boolean, now: Long): Plan {
        val prev = if (card.reps == 0) null else Fsrs.State(card.stability, card.difficulty)
        if (shown && grade > 1 && prev != null) {
            val due = max(card.due, now + DAY)
            return Plan(prev, due, max(1L, (due - now + DAY / 2) / DAY), counts = false)
        }
        val elapsed = if (card.last > 0) max(0.0, (now - card.last) / DAY.toDouble()) else 0.0
        val st = Fsrs.next(prev, grade, elapsed)
        if (grade == 1) return Plan(st, now + 10 * 60_000L, 0L, counts = true)
        val days = if (shown) 1L else Fsrs.interval(st.stability)
        return Plan(st, now + days * DAY, days, counts = true)
    }
}

class Tutor(private val kb: KnowledgeBrain) {
    data class Card(val id: Long, val front: String, val back: String, val topic: String, val due: Long,
                    val stability: Double, val difficulty: Double, val reps: Int, val lapses: Int, val last: Long, val source: String = "")

    private val db get() = kb.db

    /** [source] says which part of which guide it comes from (see [Source]); empty for cards you wrote yourself. */
    fun add(front: String, back: String, topic: String = "", source: String = ""): Long {
        val now = System.currentTimeMillis()
        return db.writableDatabase.insert("cards", null, ContentValues().apply {
            put("front", front.take(400)); put("back", back.take(1200)); put("topic", topic.take(60))
            put("created", now); put("due", now + 12 * 3_600_000L); put("source", source)
        })
    }

    private fun read(c: android.database.Cursor) = Card(c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getLong(4),
        c.getDouble(5), c.getDouble(6), c.getInt(7), c.getInt(8), c.getLong(9), c.getString(10))

    private val COLS = "id, front, back, topic, due, stability, difficulty, reps, lapses, last, source"

    fun get(id: Long): Card? = db.readableDatabase.rawQuery("SELECT $COLS FROM cards WHERE id = ?", arrayOf(id.toString()))
        .use { c -> if (c.moveToFirst()) read(c) else null }

    fun setSource(id: Long, source: String) {
        db.writableDatabase.update("cards", ContentValues().apply { put("source", source) }, "id = ?", arrayOf(id.toString()))
    }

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

    /** Cards that will be due by the given time, counting those due already. */
    fun dueBy(ts: Long): Int = db.readableDatabase.rawQuery("SELECT COUNT(*) FROM cards WHERE due <= ?",
        arrayOf(ts.toString())).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }

    fun count(): Int = db.readableDatabase.rawQuery("SELECT COUNT(*) FROM cards", arrayOf<String>()).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }

    fun minutesFor(n: Int) = max(1, (n * 20 + 59) / 60)

    /** Record a grade, reschedule the card, and return the days until it comes back. [shown] is explained at [Marking.plan]. */
    fun grade(asked: Card, grade: Int, shown: Boolean = false): Long {
        val now = System.currentTimeMillis()
        // The card as it is now: after a miss a minute ago, the copy on screen still has its old, longer memory.
        val card = get(asked.id) ?: return 0L
        val p = Marking.plan(card, grade, shown, now)
        db.writableDatabase.update("cards", ContentValues().apply {
            put("due", p.due)
            if (p.counts) {
                put("stability", p.state.stability); put("difficulty", p.state.difficulty); put("last", now)
                put("reps", card.reps + 1); put("lapses", card.lapses + if (grade == 1 && card.reps > 0) 1 else 0)
            }
        }, "id = ?", arrayOf(card.id.toString()))
        if (p.counts) db.writableDatabase.insert("reviews", null, ContentValues().apply { put("ts", now); put("card", card.id); put("grade", grade) })
        return p.days
    }

    /** Every answer ever given, by card, oldest first. */
    fun answers(): Map<Long, List<Learned.Answer>> = db.readableDatabase.rawQuery("SELECT card, ts, grade FROM reviews ORDER BY ts", arrayOf<String>()).use { c ->
        val out = HashMap<Long, ArrayList<Learned.Answer>>()
        while (c.moveToNext()) out.getOrPut(c.getLong(0)) { ArrayList() }.add(Learned.Answer(c.getLong(1), c.getInt(2)))
        out
    }

    fun facts(): List<Learned.Fact> = Learned.facts(all(5000), answers())

    /** A sitting's worth of what's due: what was missed first, then the longest waiting. */
    fun sitting(most: Int): List<Card> {
        val missed = Learned.tricky(facts()).map { it.card.id }.toSet()
        return due(500).sortedBy { it.id !in missed }.take(most)
    }

    /** Missed cards that haven't been practised yet today. */
    fun toPractise(facts: List<Learned.Fact> = facts()): List<Learned.Fact> { val done = practisedToday(); return Learned.tricky(facts).filter { it.card.id !in done } }

    private fun practisedToday(): Set<Long> = (kb.store.get("practised") ?: "").split(' ').let { p ->
        if (p[0] == LocalDate.now().toString()) p.drop(1).mapNotNull { it.toLongOrNull() }.toSet() else emptySet()
    }

    fun practised(id: Long) = kb.store.put("practised", (listOf(LocalDate.now().toString()) + (practisedToday() + id)).joinToString(" "))

    fun remove(id: Long) {
        // Removing a card you made is your choice, made on screen; Leaf never removes cards on its own.
        db.writableDatabase.delete("cards", "id = ?", arrayOf(id.toString()))
    }

    fun startOfToday() = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

    fun reviewedToday(): Int = reviewedSince(startOfToday())

    /** Reviews since [ts] by topic: topic to (reviews, remembered). Grade 1 is "again"; anything above counts as remembered. */
    fun topicsSince(ts: Long): Map<String, Pair<Int, Int>> = db.readableDatabase.rawQuery(
        "SELECT c.topic, COUNT(*), SUM(CASE WHEN r.grade > 1 THEN 1 ELSE 0 END) FROM reviews r JOIN cards c ON c.id = r.card WHERE r.ts >= ? AND c.topic != '' GROUP BY c.topic",
        arrayOf(ts.toString())).use { c -> val out = HashMap<String, Pair<Int, Int>>(); while (c.moveToNext()) out[c.getString(0)] = c.getInt(1) to c.getInt(2); out }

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
        /** Sunday: "Most practised: rocks (24 reviews, 88% remembered). Hardest: first aid, 60% remembered." Topics need 5 reviews. */
        fun topicLine(t: Map<String, Pair<Int, Int>>): String? {
            val big = t.filter { it.value.first >= 5 }
            if (big.isEmpty()) return null
            val pct = { p: Pair<Int, Int> -> Math.round(100.0 * p.second / p.first) }
            val most = big.maxByOrNull { it.value.first }!!
            var line = "Most practised: ${most.key} (${most.value.first} reviews, ${pct(most.value)}% remembered)."
            val hard = big.minByOrNull { pct(it.value) }!!
            if (hard.key != most.key && pct(hard.value) <= pct(most.value) - 10) line += " Hardest: ${hard.key}, ${pct(hard.value)}% remembered."
            return line
        }

        /** Evening: "Tomorrow: 14 review cards (about 5 min)." Says nothing when none are coming. */
        fun tomorrowLine(n: Int, minutes: Int): String? =
            if (n <= 0) null else "Tomorrow: $n review card${if (n == 1) "" else "s"} (about ${minutes.coerceAtLeast(1)} min)."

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

        /** As many cards as one sitting asks: a few most days beats a pile once a week. */
        const val SITTING = 10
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
        val today = LocalDate.now().toString()
        if (kb.store.get("tutorNudged") == today) return
        val n = dueCount()
        // The next lesson is only mentioned while they're in the swing of it, so an unused guide goes quiet by itself.
        val recent = System.currentTimeMillis() - 3L * 86_400_000L
        val lesson = Courses.current(kb)?.takeIf { Courses.readSince(kb, recent) > 0 && Courses.readSince(kb, startOfToday()) == 0 }
        val text = when {
            n >= 5 && lesson != null -> "${min(n, SITTING)} cards to go over, then a short lesson: ${lesson.next}. About ${minutesFor(min(n, SITTING)) + lesson.minutes} minutes."
            n >= 5 -> "$n review cards are ready. About ${minutesFor(min(n, SITTING))} minutes keeps them fresh."
            lesson != null -> "Next short lesson: ${lesson.next}. About ${lesson.minutes} minute${if (lesson.minutes == 1) "" else "s"}, from ${lesson.guide}."
            else -> return
        }
        kb.store.put("tutorNudged", today)
        Bus.send(kb.ctx, Seeds.CORE, Msg.INSIGHT, JSONObject().put("text", text).put("kind", "tutor"))
    }

    /** Hint-first: a small nudge toward the answer, never the answer itself. */
    fun hint(card: Card, attempt: String, level: Int): String {
        val system = "You are Leaf, a patient, plain-spoken tutor. Never reveal the answer. Give one short hint (one sentence). " +
            "Hint level $level of 3: level 1 is a gentle pointer, level 3 is nearly the answer without saying it."
        val from = Courses.behind(kb, card)?.third
        val prompt = "Question: ${card.front}\nCorrect answer (secret): ${card.back}\n" +
            (if (from != null) "The guide it comes from says (secret): $from\n" else "") +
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

    /** Check a typed attempt: 2 right, 1 nearly, 0 no. The thinking model is only asked when the words alone don't settle it. */
    fun check(card: Card, attempt: String): Int {
        val near = Learned.near(card.back, attempt)
        if (near == 2 || attempt.isBlank()) return near
        val ai = com.ancilla.seed.Ai.generate(kb.ctx,
            "You grade flashcard answers. Reply with only YES if the attempt means the same as the correct answer, otherwise only NO.",
            "Question: ${card.front}\nCorrect answer: ${card.back}\nAttempt: $attempt", temperature = 0.0)
        return if (ai?.trim()?.uppercase()?.startsWith("YES") == true) 2 else near
    }

    /**
     * Questions about a lesson from one of your own files. The answers are always words cut from the file;
     * the thinking model, if there is one, may only turn a gap into a plain question about the same sentence.
     */
    fun questions(lesson: Lesson, n: Int = 4): List<Ask> {
        val gaps = Gaps.make(lesson, n).map { it.copy(section = lesson.heads[0]) }
        if (gaps.isEmpty() || !com.ancilla.seed.Ai.canThink(kb.ctx)) return gaps
        val out = com.ancilla.seed.Ai.generate(kb.ctx,
            "You turn sentences into quiz questions. For each numbered line write one short question whose answer is exactly the words in [brackets]. " +
                "Use only what the sentence says, and don't put the answer in the question. Reply with one question per line, in the same order, numbered.",
            gaps.withIndex().joinToString("\n") { (i, g) -> "${i + 1}. " + g.front.removePrefix("Fill the gap: ").replace(Gaps.BLANK, "[${g.back}]") }, temperature = 0.2) ?: return gaps
        val asked = out.lines().mapNotNull { Regex("^\\s*(\\d+)[.)]\\s*(.+)$").find(it) }.associate { it.groupValues[1].toInt() to it.groupValues[2].trim() }
        return gaps.mapIndexed { i, g -> asked[i + 1]?.takeIf { Gaps.fits(it, g) }?.let { g.copy(front = it) } ?: g }
    }

    /** Cards for a step of a learning path, only from the lesson in the library that says most about it. Null when nothing does. */
    fun cardsFor(topic: String, step: String): Int? {
        val about = "$topic $step"
        val (c, l) = kb.search(about, 4).map { it.title }.distinct().take(2).mapNotNull { Courses.course(kb, it) }
            .flatMap { c -> c.lessons.map { c to it } }.maxByOrNull { (_, l) -> Words.share(about, l.title + " " + l.text) ?: 0.0 }
            ?.takeIf { (_, l) -> (Words.share(about, l.title + " " + l.text) ?: 0.0) >= 0.34 } ?: return null
        val have = all(5000).map { it.front }.toHashSet()
        val more = Courses.asks(kb, c, l, think = true).filter { have.add(it.front) }
        for (a in more) add(a.front, a.back, topic, Source(c.guide, a.section.ifBlank { l.heads[0] }).toString())
        return more.size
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

    /**
     * Teach-back: they explain it, Leaf holds it beside what the library says and points at the biggest gap.
     * Without anything in the library there is nothing to check against, so Leaf says so instead of guessing.
     */
    fun teachBack(kb: KnowledgeBrain, topic: String, explanation: String): String {
        val found = Courses.find(kb, topic)
        val text = (found?.lesson ?: found?.course?.lessons?.maxByOrNull { Words.share(explanation, it.text) ?: 0.0 })?.text
            ?: kb.search(topic, 2).joinToString("\n\n") { it.text }
        if (text.isBlank()) return "There's nothing about $topic in your library, so Leaf can't check the facts. Add a guide or a file on it and try again. " +
            "Meanwhile, a good test: could a 12-year-old follow what you wrote?"
        val ai = com.ancilla.seed.Ai.generate(kb.ctx,
            "You are Leaf, their guide: calm, curious and plain-spoken. They are explaining a topic back to you to test their understanding. Judge it only against the reference, never from your own knowledge. " +
                "First say in one sentence what they got right. Then name the single most important point in the reference that they missed or got wrong, " +
                "and ask one question that would lead them to it. If something they said isn't in the reference, don't call it right or wrong. Under 90 words.",
            "Topic: $topic\nReference:\n${text.take(3000)}\nTheir explanation:\n$explanation", temperature = 0.3)?.trim()
        if (!ai.isNullOrBlank()) return ai
        val t = Points.compare(text, explanation)
        val from = found?.course?.guide ?: "your library"
        return when {
            t.missed.isEmpty() -> "You covered every point in $from. Nicely done."
            t.covered.isEmpty() -> "$from puts it differently. Have a look at this and try again:\n\n- ${t.missed.first()}"
            else -> "You covered ${t.covered.size} of ${t.covered.size + t.missed.size} points in $from. Not mentioned yet:\n\n" + t.missed.take(3).joinToString("\n") { "- $it" }
        }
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
