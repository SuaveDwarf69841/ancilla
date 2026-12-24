package com.ancilla.core

/** What the search page looks through that lives in Core: Leaf's own pages, goals, lists and people. */
object Find {
    /** A page of Leaf, and the other words someone might look for it by. [section] opens it at the right place. */
    data class Page(val name: String, val also: String, val cls: String, val section: String? = null)

    private const val SET = "com.ancilla.core.SettingsActivity"
    private const val GUIDE = "com.ancilla.core.GuideActivity"
    val PAGES = listOf(
        Page("Body", "sleep steps heart water exercise readiness bedtime health", "com.ancilla.body.MainActivity"),
        Page("Training", "workout push-ups pull-ups sets reps mobility rest", "com.ancilla.body.TrainingActivity"),
        Page("Mind and focus", "mood habits timer do not disturb scrolling thoughts patterns", "com.ancilla.mind.MainActivity"),
        Page("Learn", "cards quiz lessons projects paths review bench", "com.ancilla.knowledge.LearnActivity"),
        Page("What you've learned", "facts progress topics", "com.ancilla.knowledge.LearnedActivity"),
        Page("Library", "guides files articles step-by-step cabochon bezel", "com.ancilla.knowledge.MainActivity"),
        Page("Memory", "notes remember web", "com.ancilla.memory.MainActivity"),
        Page("Journal", "diary write days evening question", "com.ancilla.memory.JournalActivity"),
        Page("Goals", "steps milestones plans", GUIDE),
        Page("People", "friends family contacts keep in touch", GUIDE, "people"),
        Page("Think a decision through", "decide choice options", GUIDE, "decide"),
        Page("Lists", "shopping workshop to do", "com.ancilla.core.ListsActivity"),
        Page("Skill tree", "stats levels unlocks", "com.ancilla.core.StatsActivity"),
        Page("How Leaf is growing", "changes council journal week", "com.ancilla.core.GrowthActivity"),
        Page("Settings", "options preferences", SET),
        Page("AI models", "thinking model load gemma", SET, "models"),
        Page("Voice", "buds microphone speak headphones", SET, "voice"),
        Page("Nudges and quiet hours", "notifications limits pause", SET, "limits"),
        Page("Daily rhythm", "briefing recap morning evening times", SET, "rhythm"),
        Page("What each part may read", "permissions health location screen time", SET, "reads"),
        Page("What Leaf may do", "actions ask first alarms reminders", SET, "actions"),
        Page("Privacy", "lock fingerprint pin", SET, "privacy"),
        Page("Your apps", "nightwise daily log workshop rock gem guide link", SET, "apps"),
        Page("Backup", "save restore export password", SET, "backup"),
        Page("What Leaf saw", "readings nudges log", SET, "seen"),
    )

    /** The last few searches that led somewhere, newest first. "sto" gives way to the "stone" it was on the way to. */
    fun recent(was: List<String>, q: String): List<String> {
        val now = q.trim().replace('\n', ' ')
        if (now.length < 2) return was
        return (listOf(now) + was.filter { !now.startsWith(it, true) && !it.equals(now, true) }).take(6)
    }

    /** A saved talk, as "They said: … / Leaf: …", split into the two sides. Null for any other memory. */
    fun talk(kind: String, text: String): Pair<String, String>? {
        if (kind != "chat" || !text.startsWith("They said:")) return null
        return text.removePrefix("They said:").substringBefore("\nLeaf:").trim() to text.substringAfter("\nLeaf:", "").trim()
    }

    private fun words(s: String) = s.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }

    /** True when every word typed so far starts some word in [text], in any order. */
    fun match(query: String, text: String): Boolean {
        val want = words(query)
        val have = words(text)
        return want.isNotEmpty() && want.all { w -> have.any { it.startsWith(w) } }
    }

    /** Pages whose name matches come before those found by their other words. */
    fun pages(query: String): List<Page> =
        PAGES.filter { match(query, "${it.name} ${it.also}") }.sortedBy { if (match(query, it.name)) 0 else 1 }.take(4)
}
