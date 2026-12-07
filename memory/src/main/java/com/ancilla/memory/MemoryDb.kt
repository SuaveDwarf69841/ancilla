package com.ancilla.memory

import android.content.Context
import net.zetetic.database.sqlcipher.SQLiteDatabase
import com.ancilla.seed.SecureDb

/**
 * The memory graph.
 *  nodes:   each memory (text, kind, importance, tier: 0 hot, 1 warm, 2 cold/compressed)
 *  terms:   inverted index word -> node, used to find where a thought "lands" in the graph
 *  edges:   weighted links between nodes (stored once, with a < b)
 *  archive: the full original text of compressed nodes, so nothing is ever truly lost
 *  vecs:    each memory's meaning as a vector, so memories that mean the same thing link up
 */
class MemoryDb(ctx: Context) : SecureDb(ctx, "memory.db", 2) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE nodes (id INTEGER PRIMARY KEY AUTOINCREMENT, kind TEXT NOT NULL, text TEXT NOT NULL, " +
                "summary TEXT, source TEXT, created INTEGER NOT NULL, last_access INTEGER NOT NULL, " +
                "uses INTEGER NOT NULL DEFAULT 0, importance REAL NOT NULL DEFAULT 0.3, " +
                "tier INTEGER NOT NULL DEFAULT 0, nterms INTEGER NOT NULL DEFAULT 0)"
        )
        db.execSQL("CREATE TABLE terms (term TEXT NOT NULL, node INTEGER NOT NULL)")
        db.execSQL("CREATE INDEX idx_terms_term ON terms(term)")
        db.execSQL("CREATE INDEX idx_terms_node ON terms(node)")
        db.execSQL("CREATE TABLE edges (a INTEGER NOT NULL, b INTEGER NOT NULL, w REAL NOT NULL, last INTEGER NOT NULL, PRIMARY KEY (a, b))")
        db.execSQL("CREATE INDEX idx_edges_b ON edges(b)")
        db.execSQL("CREATE TABLE archive (node INTEGER PRIMARY KEY, text TEXT NOT NULL)")
        onUpgrade(db, 1, 2)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Memory by meaning: one vector per memory from the on-phone meaning model.
        if (oldVersion < 2) db.execSQL("CREATE TABLE IF NOT EXISTS vecs (node INTEGER PRIMARY KEY, v BLOB NOT NULL)")
    }
}
