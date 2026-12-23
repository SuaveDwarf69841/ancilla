package com.ancilla.core

import android.content.ContentValues
import android.content.Context
import com.ancilla.seed.SecureDb
import net.zetetic.database.sqlcipher.SQLiteDatabase
import java.time.LocalDate

/**
 * Core's own records: chat, insights, your goal ladder, the people you want to keep in touch
 * with, your lifelike stats, and reviews.
 */
class CoreDb(ctx: Context) : SecureDb(ctx, "core.db", 3) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE insights (id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER NOT NULL, source TEXT NOT NULL, text TEXT NOT NULL)")
        db.execSQL("CREATE TABLE chat (id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER NOT NULL, role TEXT NOT NULL, text TEXT NOT NULL)")
        onUpgrade(db, 1, 3)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            // Goal ladder: long-term goals broken into month → week → day steps.
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS goals (id INTEGER PRIMARY KEY AUTOINCREMENT, parent INTEGER, level TEXT NOT NULL, " +
                    "title TEXT NOT NULL, status TEXT NOT NULL DEFAULT 'open', created INTEGER NOT NULL, done_at INTEGER)"
            )
            // People you chose to keep in touch with. Leaf never reads your messages.
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS people (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, " +
                    "every_days INTEGER NOT NULL, last INTEGER NOT NULL, note TEXT)"
            )
            // Lifelike stats: current value, and every change with its reason.
            db.execSQL("CREATE TABLE IF NOT EXISTS stats (key TEXT PRIMARY KEY, value REAL NOT NULL, updated INTEGER NOT NULL, last_gain INTEGER NOT NULL)")
            db.execSQL("CREATE TABLE IF NOT EXISTS stat_log (id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER NOT NULL, key TEXT NOT NULL, delta REAL NOT NULL, why TEXT NOT NULL)")
            db.execSQL("CREATE TABLE IF NOT EXISTS reviews (id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER NOT NULL, kind TEXT NOT NULL, text TEXT NOT NULL)")
        }
        if (oldVersion < 3) {
            // The day a step is planned for (none: it waits its turn), its rough size, and how often it has moved on.
            // The oldest backups don't say which version they hold, so look before adding.
            val has = db.rawQuery("SELECT name FROM pragma_table_info('goals')", arrayOf<String>()).use { c -> HashSet<String>().apply { while (c.moveToNext()) add(c.getString(0)) } }
            if ("day" !in has) {
                db.execSQL("ALTER TABLE goals ADD COLUMN day TEXT")
                db.execSQL("UPDATE goals SET day = date(created / 1000, 'unixepoch', 'localtime') WHERE level = 'day' AND status = 'open'")
            }
            for (n in listOf("minutes", "moved")) if (n !in has) db.execSQL("ALTER TABLE goals ADD COLUMN $n INTEGER NOT NULL DEFAULT 0")
        }
    }

    fun add(table: String, a: String, b: String): Long {
        val col = if (table == "chat") "role" else "source"
        return writableDatabase.insert(table, null, ContentValues().apply {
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

    /** One side of the conversation. [mine] is what the person said. */
    data class Line(val id: Long, val ts: Long, val mine: Boolean, val text: String)

    /** The last [n] lines of the conversation, oldest first. */
    fun chat(n: Int): List<Line> =
        readableDatabase.rawQuery("SELECT id, ts, role, text FROM chat ORDER BY id DESC LIMIT ?", arrayOf(n.toString())).use { c ->
            val out = ArrayList<Line>()
            while (c.moveToNext()) out.add(Line(c.getLong(0), c.getLong(1), c.getString(2) == "user", c.getString(3)))
            out.reversed()
        }

    fun deleteChat(vararg ids: Long) = together { for (id in ids) writableDatabase.delete("chat", "id = ?", arrayOf(id.toString())) }

    /** The question a chat reply answered, for a thumbs up or down on that reply. */
    fun askedBefore(replyId: Long): String? =
        readableDatabase.rawQuery("SELECT text FROM chat WHERE id < ? AND role = 'user' ORDER BY id DESC LIMIT 1", arrayOf(replyId.toString()))
            .use { c -> if (c.moveToFirst()) c.getString(0) else null }

    // ---- goal ladder

    /** [day] is when a step is planned for; none means it waits its turn. [moved] counts the days it has slipped past. */
    data class Goal(
        val id: Long, val parent: Long?, val level: String, val title: String, val status: String = "open",
        val day: LocalDate? = null, val minutes: Int = 0, val moved: Int = 0, val created: Long = 0, val doneAt: Long = 0,
    )

    fun addGoal(parent: Long?, level: String, title: String, day: LocalDate? = null, minutes: Int = 0): Long =
        writableDatabase.insert("goals", null, ContentValues().apply {
            if (parent != null) put("parent", parent)
            put("level", level); put("title", title.trim().take(200)); put("created", System.currentTimeMillis())
            if (day != null) put("day", day.toString())
            put("minutes", minutes)
        })

    private fun goalsWhere(where: String, vararg args: String): List<Goal> =
        readableDatabase.rawQuery("SELECT id, parent, level, title, status, day, minutes, moved, created, done_at FROM goals WHERE $where", arrayOf(*args)).use { c ->
            val out = ArrayList<Goal>()
            while (c.moveToNext()) out.add(Goal(
                c.getLong(0), if (c.isNull(1)) null else c.getLong(1), c.getString(2), c.getString(3), c.getString(4),
                if (c.isNull(5)) null else try { LocalDate.parse(c.getString(5)) } catch (e: Exception) { null },
                c.getInt(6), c.getInt(7), c.getLong(8), if (c.isNull(9)) 0 else c.getLong(9)))
            out
        }

    fun goals(status: String = "open"): List<Goal> = goalsWhere("status = ? ORDER BY id", status)

    fun goal(id: Long): Goal? = goalsWhere("id = ?", id.toString()).firstOrNull()

    /** Everything open, and what was closed lately: enough to plan a day and to see what usually works. */
    fun ladder(days: Int = 60): List<Goal> =
        goalsWhere("status = 'open' OR done_at > ? ORDER BY id", (System.currentTimeMillis() - days * 86_400_000L).toString())

    /** What was finished most recently, newest first. */
    fun doneLately(since: Long, n: Int): List<Goal> =
        goalsWhere("status = 'done' AND done_at > ? ORDER BY done_at DESC, id DESC LIMIT ?", since.toString(), n.toString())

    /** Every goal and step under [id], however deep. */
    private val under = "WITH RECURSIVE t(id) AS (SELECT id FROM goals WHERE parent = ? UNION ALL SELECT g.id FROM goals g JOIN t ON g.parent = t.id) SELECT id FROM t"

    fun stepsDone(id: Long, since: Long = 0): Int =
        readableDatabase.rawQuery("SELECT COUNT(*) FROM goals WHERE status = 'done' AND level IN ('day', 'week') AND done_at > ? AND id IN ($under)", arrayOf(since.toString(), id.toString()))
            .use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }

    /**
     * Done, let go ("dropped") or open again. Whatever is still open under a finished goal goes with it, and
     * comes back with it if you put it back.
     */
    fun setGoalStatus(id: Long, status: String) = together {
        val db = writableDatabase
        if (status == "open") {
            val at = goal(id)?.doneAt ?: 0
            if (at > 0) db.execSQL("UPDATE goals SET status = 'open', done_at = NULL WHERE status = 'dropped' AND done_at = ? AND id IN ($under)", arrayOf<Any>(at, id))
            db.execSQL("UPDATE goals SET status = 'open', done_at = NULL WHERE id = ?", arrayOf<Any>(id))
        } else {
            val now = System.currentTimeMillis()
            db.execSQL("UPDATE goals SET status = ?, done_at = ? WHERE id = ?", arrayOf<Any>(status, now, id))
            db.execSQL("UPDATE goals SET status = 'dropped', done_at = ? WHERE status = 'open' AND id IN ($under)", arrayOf<Any>(now, id))
        }
    }

    /** Plan a step for [day], or leave it waiting its turn. */
    fun placeStep(id: Long, day: LocalDate?, moved: Int = 0) {
        writableDatabase.update("goals", ContentValues().apply { if (day == null) putNull("day") else put("day", day.toString()); put("moved", moved) }, "id = ?", arrayOf(id.toString()))
    }

    fun renameGoal(id: Long, title: String) {
        writableDatabase.update("goals", ContentValues().apply { put("title", title.trim().take(200)) }, "id = ?", arrayOf(id.toString()))
    }

    fun doneSince(since: Long): Int =
        readableDatabase.rawQuery("SELECT COUNT(*) FROM goals WHERE status = 'done' AND done_at > ?", arrayOf(since.toString()))
            .use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }

    // ---- people

    data class Person(val id: Long, val name: String, val everyDays: Int, val last: Long, val note: String)

    fun addPerson(name: String, everyDays: Int, note: String) =
        writableDatabase.insert("people", null, ContentValues().apply {
            put("name", name.take(60)); put("every_days", everyDays.coerceIn(1, 365)); put("last", System.currentTimeMillis()); put("note", note.take(200))
        })

    fun people(): List<Person> =
        readableDatabase.rawQuery("SELECT id, name, every_days, last, COALESCE(note, '') FROM people ORDER BY name", arrayOf<String>()).use { c ->
            val out = ArrayList<Person>()
            while (c.moveToNext()) out.add(Person(c.getLong(0), c.getString(1), c.getInt(2), c.getLong(3), c.getString(4)))
            out
        }

    fun touchedPerson(id: Long) =
        writableDatabase.execSQL("UPDATE people SET last = ? WHERE id = ?", arrayOf<Any>(System.currentTimeMillis(), id))

    fun changePerson(id: Long, everyDays: Int, note: String) =
        writableDatabase.update("people", ContentValues().apply { put("every_days", everyDays.coerceIn(1, 365)); put("note", note.take(200)) }, "id = ?", arrayOf(id.toString()))

    /** Takes back a "We talked" tapped by mistake. */
    fun lastTouched(id: Long, ts: Long) = writableDatabase.execSQL("UPDATE people SET last = ? WHERE id = ?", arrayOf<Any>(ts, id))

    fun removePerson(id: Long) = writableDatabase.delete("people", "id = ?", arrayOf(id.toString()))

    // ---- reviews

    fun addReview(kind: String, text: String) =
        writableDatabase.insert("reviews", null, ContentValues().apply {
            put("ts", System.currentTimeMillis()); put("kind", kind); put("text", text)
        })

    fun deleteReview(id: Long) = writableDatabase.delete("reviews", "id = ?", arrayOf(id.toString()))

    /** Newest first. Kept with the reviews, so backups already carry them. */
    fun decisions(): List<Decision> =
        readableDatabase.rawQuery("SELECT id, ts, text FROM reviews WHERE kind = ? ORDER BY id DESC LIMIT 200", arrayOf(Decision.KIND)).use { c ->
            val out = ArrayList<Decision>()
            while (c.moveToNext()) Decision.read(c.getLong(0), c.getLong(1), c.getString(2))?.let(out::add)
            out
        }

    fun decision(id: Long): Decision? =
        readableDatabase.rawQuery("SELECT id, ts, text FROM reviews WHERE kind = ? AND id = ?", arrayOf(Decision.KIND, id.toString()))
            .use { c -> if (c.moveToFirst()) Decision.read(c.getLong(0), c.getLong(1), c.getString(2)) else null }

    fun saveDecision(d: Decision) =
        writableDatabase.update("reviews", ContentValues().apply { put("text", d.toText()) }, "id = ?", arrayOf(d.id.toString()))

    fun reviews(kind: String, n: Int): List<Pair<Long, String>> =
        readableDatabase.rawQuery("SELECT ts, text FROM reviews WHERE kind = ? ORDER BY id DESC LIMIT ?", arrayOf(kind, n.toString())).use { c ->
            val out = ArrayList<Pair<Long, String>>()
            while (c.moveToNext()) out.add(c.getLong(0) to c.getString(1))
            out
        }
}
