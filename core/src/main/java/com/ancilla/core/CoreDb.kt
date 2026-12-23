package com.ancilla.core

import android.content.ContentValues
import android.content.Context
import com.ancilla.seed.SecureDb
import net.zetetic.database.sqlcipher.SQLiteDatabase

/**
 * Core's own records: chat, insights, your goal ladder, the people you want to keep in touch
 * with, your lifelike stats, and reviews.
 */
class CoreDb(ctx: Context) : SecureDb(ctx, "core.db", 2) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE insights (id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER NOT NULL, source TEXT NOT NULL, text TEXT NOT NULL)")
        db.execSQL("CREATE TABLE chat (id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER NOT NULL, role TEXT NOT NULL, text TEXT NOT NULL)")
        onUpgrade(db, 1, 2)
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

    /** The question a chat reply answered, for a thumbs up or down on that reply. */
    fun askedBefore(replyId: Long): String? =
        readableDatabase.rawQuery("SELECT text FROM chat WHERE id < ? AND role = 'user' ORDER BY id DESC LIMIT 1", arrayOf(replyId.toString()))
            .use { c -> if (c.moveToFirst()) c.getString(0) else null }

    // ---- goal ladder

    data class Goal(val id: Long, val parent: Long?, val level: String, val title: String, val status: String)

    fun addGoal(parent: Long?, level: String, title: String): Long =
        writableDatabase.insert("goals", null, ContentValues().apply {
            if (parent != null) put("parent", parent)
            put("level", level); put("title", title.take(200)); put("created", System.currentTimeMillis())
        })

    fun goals(status: String = "open"): List<Goal> =
        readableDatabase.rawQuery(
            "SELECT id, parent, level, title, status FROM goals WHERE status = ? ORDER BY id", arrayOf(status)
        ).use { c ->
            val out = ArrayList<Goal>()
            while (c.moveToNext()) out.add(Goal(c.getLong(0), if (c.isNull(1)) null else c.getLong(1), c.getString(2), c.getString(3), c.getString(4)))
            out
        }

    fun setGoalStatus(id: Long, status: String) {
        writableDatabase.execSQL(
            "UPDATE goals SET status = ?, done_at = ? WHERE id = ?",
            arrayOf<Any>(status, System.currentTimeMillis(), id)
        )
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

    fun removePerson(id: Long) = writableDatabase.delete("people", "id = ?", arrayOf(id.toString()))

    // ---- reviews

    fun addReview(kind: String, text: String) =
        writableDatabase.insert("reviews", null, ContentValues().apply {
            put("ts", System.currentTimeMillis()); put("kind", kind); put("text", text)
        })

    fun reviews(kind: String, n: Int): List<Pair<Long, String>> =
        readableDatabase.rawQuery("SELECT ts, text FROM reviews WHERE kind = ? ORDER BY id DESC LIMIT ?", arrayOf(kind, n.toString())).use { c ->
            val out = ArrayList<Pair<Long, String>>()
            while (c.moveToNext()) out.add(c.getLong(0) to c.getString(1))
            out
        }
}
