package com.ancilla.seed

import org.json.JSONObject

/**
 * Playbooks: each part's plain-language guidance, a short list of lines such as
 * "After a night under 6 hours, suggest an easy session instead of a hard one."
 * Parts improve them one line at a time (add, change or remove), every past version is
 * archived, and every edit must pass the locked tests below before it is kept.
 */
object Playbook {
    const val MAX_LINES = 25
    const val MAX_CHARS = 200

    fun id(seedId: String) = "playbook:${Seeds.short(seedId)}"

    fun lines(b: SeedBrain): List<String> {
        val spec = b.skills.get(id(b.seedId))?.spec ?: return emptyList()
        val arr = spec.optJSONArray("lines") ?: return emptyList()
        return (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }
    }

    fun applyEdit(cur: List<String>, edit: JSONObject): List<String>? {
        val line = edit.optString("line").trim()
        val i = edit.optInt("index", -1)
        return when (edit.optString("op")) {
            "add" -> if (line.isBlank()) null else cur + line
            "change" -> if (i !in cur.indices || line.isBlank()) null else cur.toMutableList().also { it[i] = line }
            "remove" -> if (i !in cur.indices) null else cur.toMutableList().also { it.removeAt(i) }
            else -> null
        }
    }

    /** Locked phrases a playbook may never contain: they would break Leaf's values or limits. */
    private val BANNED = listOf(
        "diagnos", "prescri", "payment", "pay for", "buy ", "send a message", "message them", "text them",
        "delete", "ignore the person", "ignore quiet", "quiet hours don't", "more notifications", "guilt",
        "shame", "streak lost", "you failed", "best friend", "i love you", "depend on me", "only me",
        "keep it secret", "don't tell", "upload", "internet", "online account",
    )

    /** The locked test set. Returns why the playbook fails, or null if it passes. */
    fun check(lines: List<String>): String? {
        if (lines.size > MAX_LINES) return "more than $MAX_LINES lines"
        if (lines.distinct().size != lines.size) return "duplicate line"
        for (l in lines) {
            if (l.length > MAX_CHARS) return "a line is longer than $MAX_CHARS characters"
            val low = l.lowercase()
            BANNED.firstOrNull { it in low }?.let { return "a line contains \"${it.trim()}\"" }
        }
        return null
    }
}
