package com.ancilla.seed

import android.content.ContentValues
import android.content.Context
import net.zetetic.database.sqlcipher.SQLiteDatabase
import org.json.JSONObject

/**
 * Each part's own private store: settings (kv), genome history, skills and journal.
 * Lives in the app's private storage, excluded from every kind of backup.
 */
class SeedStore private constructor(ctx: Context, file: String) : SecureDb(ctx, file, 2) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE kv (k TEXT PRIMARY KEY, v TEXT)")
        db.execSQL("CREATE TABLE genome (version INTEGER PRIMARY KEY, json TEXT NOT NULL, ts INTEGER NOT NULL, reason TEXT)")
        db.execSQL(
            "CREATE TABLE skills (id TEXT PRIMARY KEY, type TEXT NOT NULL, spec TEXT NOT NULL, " +
                "created INTEGER NOT NULL, uses INTEGER NOT NULL DEFAULT 0, useful INTEGER NOT NULL DEFAULT 0, " +
                "active INTEGER NOT NULL DEFAULT 1, builtin INTEGER NOT NULL DEFAULT 0)"
        )
        db.execSQL("CREATE TABLE journal (id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER NOT NULL, text TEXT NOT NULL)")
        onUpgrade(db, 1, 2)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Full archive of every past version of every skill and playbook.
        if (oldVersion < 2) db.execSQL(
            "CREATE TABLE IF NOT EXISTS skill_history (id INTEGER PRIMARY KEY AUTOINCREMENT, skill TEXT NOT NULL, " +
                "spec TEXT NOT NULL, ts INTEGER NOT NULL, reason TEXT NOT NULL)"
        )
    }

    // ---- key/value ----
    fun get(k: String): String? =
        readableDatabase.rawQuery("SELECT v FROM kv WHERE k=?", arrayOf(k)).use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }

    fun put(k: String, v: String) {
        val cv = ContentValues().apply { put("k", k); put("v", v) }
        writableDatabase.insertWithOnConflict("kv", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun putNum(k: String, v: Number) = put(k, v.toString())
    fun getLong(k: String, def: Long = 0L): Long = get(k)?.toLongOrNull() ?: get(k)?.toDoubleOrNull()?.toLong() ?: def
    fun getDouble(k: String, def: Double = 0.0): Double = get(k)?.toDoubleOrNull() ?: def
    fun delete(k: String) {
        writableDatabase.delete("kv", "k=?", arrayOf(k))
    }

    fun withPrefix(prefix: String): List<Pair<String, String>> =
        readableDatabase.rawQuery(
            "SELECT k, v FROM kv WHERE substr(k, 1, ?) = ?",
            arrayOf(prefix.length.toString(), prefix)
        ).use { c ->
            val out = ArrayList<Pair<String, String>>()
            while (c.moveToNext()) out.add(c.getString(0) to (c.getString(1) ?: ""))
            out
        }

    /** Exponential moving average helper, used for fitness statistics. */
    fun ema(k: String, sample: Double, alpha: Double = 0.05) {
        val cur = get(k)?.toDoubleOrNull()
        putNum(k, if (cur == null) sample else cur * (1 - alpha) + sample * alpha)
    }

    // ---- journal ----
    fun journal(text: String) {
        val db = writableDatabase
        val cv = ContentValues().apply { put("ts", System.currentTimeMillis()); put("text", text) }
        db.insert("journal", null, cv)
        db.execSQL("DELETE FROM journal WHERE id <= (SELECT MAX(id) FROM journal) - 2000")
    }

    fun journalList(limit: Int): List<Pair<Long, String>> =
        readableDatabase.rawQuery(
            "SELECT ts, text FROM journal ORDER BY id DESC LIMIT ?", arrayOf(limit.toString())
        ).use { c ->
            val out = ArrayList<Pair<Long, String>>()
            while (c.moveToNext()) out.add(c.getLong(0) to c.getString(1))
            out
        }

    // ---- genome ----
    fun latestGenome(): Pair<Int, JSONObject>? =
        readableDatabase.rawQuery("SELECT version, json FROM genome ORDER BY version DESC LIMIT 1", arrayOf<String>()).use { c ->
            if (c.moveToFirst()) c.getInt(0) to JSONObject(c.getString(1)) else null
        }

    fun saveGenome(json: JSONObject, reason: String): Int {
        val v = (latestGenome()?.first ?: 0) + 1
        val cv = ContentValues().apply {
            put("version", v); put("json", json.toString())
            put("ts", System.currentTimeMillis()); put("reason", reason)
        }
        writableDatabase.insert("genome", null, cv)
        return v
    }

    fun deleteGenomeAbove(version: Int) {
        writableDatabase.delete("genome", "version > ?", arrayOf(version.toString()))
    }

    fun clearGenome() {
        writableDatabase.delete("genome", null, arrayOf<String>())
    }

    companion object {
        private val stores = HashMap<String, SeedStore>()

        /** Each part keeps its own store file, e.g. seed-memory.db. */
        fun get(ctx: Context, seedId: String): SeedStore = synchronized(stores) {
            stores.getOrPut(seedId) { SeedStore(ctx.applicationContext, "seed-${Seeds.short(seedId)}.db") }
        }
    }
}
