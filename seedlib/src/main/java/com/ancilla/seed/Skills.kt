package com.ancilla.seed

import android.content.ContentValues
import net.zetetic.database.sqlcipher.SQLiteDatabase
import org.json.JSONObject

/**
 * Skills are capabilities a seed has gained. They are data, not code: each seed
 * knows how to run certain skill *types* (a correlation rule, an alert, a topic watch...),
 * and other seeds can propose new skills of those types. A skill that is never useful
 * gets pruned so the seed doesn't bloat.
 */
data class Skill(
    val id: String,
    val type: String,
    val spec: JSONObject,
    val uses: Int,
    val useful: Int,
    val active: Boolean,
    val builtin: Boolean,
)

data class SkillDef(val id: String, val type: String, val spec: JSONObject)

class Skills(private val store: SeedStore) {

    fun list(type: String? = null, activeOnly: Boolean = true): List<Skill> {
        val where = ArrayList<String>()
        val args = ArrayList<String>()
        if (type != null) { where.add("type = ?"); args.add(type) }
        if (activeOnly) where.add("active = 1")
        val sql = "SELECT id, type, spec, uses, useful, active, builtin FROM skills" +
            (if (where.isEmpty()) "" else " WHERE " + where.joinToString(" AND ")) + " ORDER BY created"
        return store.readableDatabase.rawQuery(sql, args.toTypedArray()).use { c ->
            val out = ArrayList<Skill>()
            while (c.moveToNext()) {
                out.add(
                    Skill(
                        id = c.getString(0), type = c.getString(1),
                        spec = try { JSONObject(c.getString(2)) } catch (e: Exception) { JSONObject() },
                        uses = c.getInt(3), useful = c.getInt(4),
                        active = c.getInt(5) == 1, builtin = c.getInt(6) == 1,
                    )
                )
            }
            out
        }
    }

    fun exists(id: String): Boolean =
        store.readableDatabase.rawQuery("SELECT 1 FROM skills WHERE id = ?", arrayOf(id)).use { it.moveToFirst() }

    fun add(id: String, type: String, spec: JSONObject, builtin: Boolean = false): Boolean {
        val cv = ContentValues().apply {
            put("id", id); put("type", type); put("spec", spec.toString())
            put("created", System.currentTimeMillis()); put("builtin", if (builtin) 1 else 0)
        }
        return store.writableDatabase.insertWithOnConflict("skills", null, cv, SQLiteDatabase.CONFLICT_IGNORE) != -1L
    }

    fun remove(id: String) {
        get(id)?.let { archive(id, it.spec, "removed") }
        store.writableDatabase.delete("skills", "id = ? AND builtin = 0", arrayOf(id))
    }

    fun get(id: String): Skill? = list(activeOnly = false).firstOrNull { it.id == id }

    /** Change a skill's spec in place, keeping the old version in the archive. */
    fun update(id: String, spec: JSONObject, reason: String): Boolean {
        val old = get(id) ?: return false
        archive(id, old.spec, reason)
        store.writableDatabase.execSQL("UPDATE skills SET spec = ? WHERE id = ?", arrayOf<Any>(spec.toString(), id))
        return true
    }

    private fun archive(id: String, spec: JSONObject, reason: String) {
        store.writableDatabase.insert("skill_history", null, ContentValues().apply {
            put("skill", id); put("spec", spec.toString()); put("ts", System.currentTimeMillis()); put("reason", reason.take(300))
        })
    }

    /** Past versions of a skill, newest first: (time, spec, why it changed). */
    fun history(id: String, n: Int = 20): List<Triple<Long, JSONObject, String>> =
        store.readableDatabase.rawQuery(
            "SELECT ts, spec, reason FROM skill_history WHERE skill = ? ORDER BY id DESC LIMIT ?", arrayOf(id, n.toString())
        ).use { c ->
            val out = ArrayList<Triple<Long, JSONObject, String>>()
            while (c.moveToNext()) out.add(Triple(c.getLong(0), try { JSONObject(c.getString(1)) } catch (e: Exception) { JSONObject() }, c.getString(2)))
            out
        }

    fun recordUse(id: String, useful: Boolean) {
        store.writableDatabase.execSQL(
            "UPDATE skills SET uses = uses + 1, useful = useful + ? WHERE id = ?",
            arrayOf<Any>(if (useful) 1 else 0, id)
        )
    }

    /** Deactivate learned (non-builtin) skills that have been tried many times and never helped. */
    fun prune(minUses: Int): List<String> {
        val ids = store.readableDatabase.rawQuery(
            "SELECT id FROM skills WHERE builtin = 0 AND active = 1 AND uses >= ? AND useful = 0",
            arrayOf(minUses.toString())
        ).use { c ->
            val out = ArrayList<String>()
            while (c.moveToNext()) out.add(c.getString(0))
            out
        }
        for (id in ids) {
            store.writableDatabase.execSQL("UPDATE skills SET active = 0 WHERE id = ?", arrayOf<Any>(id))
        }
        return ids
    }

    /** Switch a learned skill off but keep it on record, so it isn't grown again. */
    fun retire(id: String) {
        store.writableDatabase.execSQL("UPDATE skills SET active = 0 WHERE id = ? AND builtin = 0", arrayOf<Any>(id))
    }

    fun clearLearned() {
        store.writableDatabase.delete("skills", "builtin = 0", arrayOf<String>())
    }

    fun count(): Int =
        store.readableDatabase.rawQuery("SELECT COUNT(*) FROM skills WHERE active = 1", arrayOf<String>()).use { c ->
            if (c.moveToFirst()) c.getInt(0) else 0
        }
}
