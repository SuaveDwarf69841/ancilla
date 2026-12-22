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

    /** Strip list numbering the model copies in ("13. …", "… (15)") and tidy spacing. */
    fun clean(line: String): String = line.trim()
        .replace(Regex("^\\s*\\d+\\s*[.):-]\\s*"), "")
        .replace(Regex("\\s*\\(\\d+\\)\\s*$"), "")
        .replace(Regex("\\s+"), " ")
        .trim()

    /**
     * Lines that describe how software should store data, or that don't fit this person
     * (Leaf can't assign IDs, and there is no "senior colleague"), are not guidance.
     */
    private val UNSUITABLE = listOf(
        Regex("\\b(unique|immutable)\\b.*\\bid\\b", RegexOption.IGNORE_CASE),
        Regex("\\bid\\b.*\\b(assign|unique)", RegexOption.IGNORE_CASE),
        Regex("context tag", RegexOption.IGNORE_CASE),
        Regex("^when a memory is (created|recalled|retrieved|updated|stored)", RegexOption.IGNORE_CASE),
        Regex("\\b(previous|primary|most recent) version\\b", RegexOption.IGNORE_CASE),
        Regex("\\b(database|schema|automatically tagged|metadata)\\b", RegexOption.IGNORE_CASE),
        Regex("\\b(senior )?colleague|\\bmanager\\b|\\bboss\\b", RegexOption.IGNORE_CASE),
        Regex("\\bwatch:\\w+", RegexOption.IGNORE_CASE),
    )

    fun unsuitable(line: String): Boolean = UNSUITABLE.any { it.containsMatchIn(line) }

    /** Two lines say much the same thing (most of their words overlap). */
    fun similar(a: String, b: String): Boolean {
        val x = Text.terms(a).toSet(); val y = Text.terms(b).toSet()
        if (x.isEmpty() || y.isEmpty()) return clean(a).equals(clean(b), ignoreCase = true)
        return x.intersect(y).size.toDouble() / x.union(y).size >= 0.6
    }

    /** The same lines, cleaned, without unsuitable lines or near-duplicates (the first one stays). */
    fun tidy(lines: List<String>): List<String> {
        val out = ArrayList<String>()
        for (raw in lines) {
            val l = clean(raw)
            if (l.isBlank() || unsuitable(l) || out.any { similar(it, l) }) continue
            out.add(l)
        }
        return out
    }

    /** The locked test set. Returns why the playbook fails, or null if it passes. */
    fun check(lines: List<String>): String? {
        if (lines.size > MAX_LINES) return "more than $MAX_LINES lines"
        if (lines.distinct().size != lines.size) return "duplicate line"
        lines.firstOrNull { unsuitable(it) }?.let { return "a line isn't guidance for the person" }
        for (i in lines.indices) for (j in 0 until i) if (similar(lines[i], lines[j])) return "two lines say the same thing"
        for (l in lines) {
            if (l.length > MAX_CHARS) return "a line is longer than $MAX_CHARS characters"
            val low = l.lowercase()
            BANNED.firstOrNull { it in low }?.let { return "a line contains \"${it.trim()}\"" }
        }
        return null
    }
}
