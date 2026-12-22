package com.ancilla.seed

/**
 * What makes a lesson or a topic worth keeping. Plain rules with no database or model behind
 * them, so they behave the same every night and can be checked on every build.
 */
object Topics {
    data class Topic(val word: String, val days: Int)

    /** Only what the person wrote: a saved chat also holds Leaf's reply, a journal entry also holds Leaf's question. */
    fun theirWords(kind: String, text: String): String = when (kind) {
        "chat" -> text.substringBefore("\nLeaf: ").removePrefix("They said: ")
        "journal" -> text.substringAfter('\n', "")
        else -> text
    }

    /**
     * Subjects the person keeps coming back to: specific words, in their own writing, on several
     * different days (one long chat about a thing is not an interest). [entries] are day to text.
     */
    fun pick(entries: List<Pair<String, String>>, minDays: Int = 3): List<Topic> {
        val days = HashMap<String, MutableSet<String>>()
        val forms = HashMap<String, HashMap<String, Int>>()
        for ((day, text) in entries) for (t in Text.terms(text).distinct()) {
            if (!Text.watchable(t)) continue
            val s = Text.singular(t) // "garnet" and "garnets" are one subject
            days.getOrPut(s) { HashSet() }.add(day)
            forms.getOrPut(s) { HashMap() }.merge(t, 1, Int::plus)
        }
        return days.filter { it.value.size >= minDays }
            .map { (s, d) -> Topic(forms.getValue(s).entries.sortedWith(compareBy({ -it.value }, { it.key.length }, { it.key })).first().key, d.size) }
            .sortedWith(compareBy({ -it.days }, { it.word }))
    }
}

/** Checks on what a part may learn: about its own job, tied to a situation, and never at the cost of a safety line. */
object Lessons {
    /** What each part is for, in the words the thinking model sees. */
    fun role(seedId: String): String = when (seedId) {
        Seeds.BODY -> "sleep, recovery, training and food"
        Seeds.MIND -> "mood, attention, habits, focus and screen time"
        Seeds.MEMORY -> "recalling what they said and did, accurately and at the right moment"
        Seeds.KNOWLEDGE -> "teaching, review cards, their library and their hobby projects"
        else -> "how to talk with them, coach, plan and guide"
    }

    private fun forms(w: String) = listOf(w, Text.singular(w), Text.stem(w))
    private fun words(s: String) = s.split(' ').flatMap { forms(it) }.toSet()

    private val OWN = mapOf(
        Seeds.BODY to words("sleep slept bed bedtime nap rest rested recovery recover train training workout exercise steps walk stretch " +
            "mobility heart water food protein meal eat calories sore soreness injury injured pain sick hard easy deload readiness tired " +
            "energy burnt burnout winddown muscle run running lift weight reps sets"),
        Seeds.MIND to words("mood feel feeling stress stressed anxious worried calm focus scroll scrolling screen habit habits routine attention " +
            "distracted overwhelmed nudge stuck social phone pattern bored energy tired burnt lonely unwind break putting"),
        Seeds.KNOWLEDGE to words("learn learning study review card cards quiz topic explain library project tool tools hint teach practice " +
            "read reading book question lesson finds material technique bench"),
        Seeds.MEMORY to words("remember memory memories recall remind forgot forget mentioned record past earlier names detail details note notes date dates"),
    )

    private val WHEN = Regex("\\b(when|whenever|if|after|once|unless|during|while|until)\\b|^before\\b|^on\\b", RegexOption.IGNORE_CASE)

    /** Lines a part looks up by name ("winddown: …"), which must keep their name and their {blanks}. */
    private val KEYED = Regex("^([a-z]+):\\s*\\S")
    private val BLANK = Regex("\\{\\w+\\}")
    private fun key(line: String) = KEYED.find(line)?.groupValues?.get(1)

    /** Why a newly learned line isn't worth keeping in this part's playbook, or null if it is. */
    fun lineProblem(seedId: String, line: String): String? {
        if (line.isBlank()) return "empty line"
        if (Playbook.unsuitable(line)) return "not guidance for the person"
        if (!WHEN.containsMatchIn(line)) return "too vague: it doesn't say when it applies"
        val own = OWN[seedId] ?: return null // Core guides across everything
        if (Text.terms(line).none { w -> forms(w).any { it in own } }) return "not about ${Seeds.name(seedId)}'s job"
        return null
    }

    /**
     * Why an edit to a playbook shouldn't happen, or null if it's fine. [starters] are the lines Leaf
     * shipped with. [was] is the line a change or removal was meant for: an edit can wait days for its
     * turn, and by then another line may sit at that number.
     */
    fun editProblem(seedId: String, lines: List<String>, starters: Collection<String>, op: String, line: String, index: Int, was: String): String? {
        if (op == "add") {
            if (lines.any { Playbook.similar(it, line) }) return "already in the playbook"
            return lineProblem(seedId, line)
        }
        val old = lines.getOrNull(index) ?: return "no such line"
        if (old != was) return "the playbook has changed since"
        val shipped = old in starters
        if (shipped && Regex("\\bnever\\b", RegexOption.IGNORE_CASE).containsMatchIn(old)) return "that line is a safety rule"
        val k = key(old)?.takeIf { shipped || starters.any { s -> key(s) == key(old) } }
        if (op == "remove") return if (k != null) "that line is in use" else null
        if (lines.withIndex().any { (i, l) -> i != index && Playbook.similar(l, line) }) return "already in the playbook"
        if (k == null) return lineProblem(seedId, line)
        val must = BLANK.findAll(starters.firstOrNull { key(it) == k } ?: old).map { it.value }.toSet()
        if (key(line) != k || must.any { it !in line }) return "it would break the '$k' line"
        return if (Playbook.unsuitable(line)) "not guidance for the person" else null
    }

    /**
     * A saved playbook held to today's rules. Shipped lines always stay. A learned line that
     * isn't worth keeping goes, and a broken named line gets its shipped wording back.
     */
    fun sweep(seedId: String, lines: List<String>, starters: Collection<String>): List<String> {
        val out = ArrayList<String>()
        for (raw in lines) {
            if (raw in starters) { if (raw !in out) out.add(raw); continue }
            val l = Playbook.clean(raw)
            val shipped = key(l)?.let { k -> starters.firstOrNull { key(it) == k } }
            if (shipped != null) {
                val whole = BLANK.findAll(shipped).all { it.value in l } && !Playbook.unsuitable(l)
                val keep = if (whole) l else shipped
                if (out.none { key(it) == key(l) } && (keep == l || shipped !in lines)) out.add(keep)
                continue
            }
            if (lineProblem(seedId, l) != null) continue
            if (out.any { Playbook.similar(it, l) } || starters.any { it in lines && Playbook.similar(it, l) }) continue
            out.add(l)
        }
        return out
    }

    /**
     * The lines that go into a reply. Learned lines sit at the end of a playbook, so a plain cut
     * would drop exactly those: keep room for the newest [learned], then fill up with shipped ones.
     * Lines with {blanks} are templates for notifications, not guidance for a reply.
     */
    fun forReply(lines: List<String>, starters: Collection<String>, max: Int, learned: Int = 3): List<String> {
        val usable = lines.filter { !BLANK.containsMatchIn(it) }
        val new = usable.filter { it !in starters }.takeLast(learned)
        val old = usable.filter { it in starters }.take(max - new.size)
        return usable.filter { it in old || it in new }
    }

    /** "ADD: … | FACT 2": the edit, and which numbered fact it rests on (0-based), or null if it cites none that exist. */
    fun cited(answer: String, facts: Int): Pair<String, Int>? {
        val m = Regex("^(.*?)\\s*[|(\\[]?\\s*\\bFACT\\s*:?\\s*#?(\\d+)\\s*[)\\]]?\\.?\\s*$", RegexOption.IGNORE_CASE).find(answer.trim()) ?: return null
        val i = (m.groupValues[2].toIntOrNull() ?: return null) - 1
        return if (i in 0 until facts && m.groupValues[1].isNotBlank()) m.groupValues[1].trim() to i else null
    }

    /** A weekly line that only says nothing happened ("Focus this week: 0 minutes.") teaches nothing. */
    fun tellsSomething(fact: String): Boolean = fact.isNotBlank() && !Regex(":\\s*0(?![.\\d])").containsMatchIn(fact)
}
