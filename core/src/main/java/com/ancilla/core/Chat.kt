package com.ancilla.core

import android.content.Context
import com.ancilla.seed.About
import com.ancilla.seed.Ai
import com.ancilla.seed.Bus
import com.ancilla.seed.Days
import com.ancilla.seed.Later
import com.ancilla.seed.Mascot
import com.ancilla.seed.Msg
import com.ancilla.seed.SeedRuntime
import com.ancilla.seed.Seeds
import com.ancilla.seed.Text
import com.ancilla.seed.Topics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * One reply, in two steps. First [Picker] decides whether they asked for something to be done, and it is done.
 * Then Leaf words the reply from the records that bear on the message, gathered here. Records say outright
 * what isn't there, so Leaf can say it doesn't know instead of guessing.
 */
object Chat {

    /** [toolResult] is what a tool reported this turn; [text] already says it. */
    data class Reply(val id: Long, val text: String, val toolResult: String?)

    // ------------------------------------------------------------------ what Leaf knows

    /** What the message is about. "And the day before?" is about whatever they asked last. */
    private fun about(question: String, before: String): Set<String> =
        About.of(question).ifEmpty { if (question.length < 60 && before.isNotBlank() && !NEW_SUBJECT.containsMatchIn(question)) About.of(before) else emptySet() }

    private val NEW_SUBJECT = Regex("\\b(thanks|thank you|cheers|ok(ay)?|hello|hi|hey|bye|good (morning|night))\\b", RegexOption.IGNORE_CASE)

    /** What they said just before, if this is the same conversation. */
    private fun before(core: CoreBrain): String = recent(core).lastOrNull { it.first == "user" }?.second ?: ""

    /** The conversation so far, as (who, what). Yesterday's chat isn't "recent"; Memory brings it back when it matters. */
    private fun recent(core: CoreBrain): List<Pair<String, String>> =
        core.db.recent("chat", 6).filter { System.currentTimeMillis() - it.first < 3 * 3_600_000L }.map { it.second to it.third }

    /** The parts' records and memories that bear on this question. */
    suspend fun gather(ctx: Context, question: String): String {
        val core = SeedRuntime.brain(ctx, Seeds.CORE) as CoreBrain
        val before = before(core)
        return gather(ctx, core, question, about(question, before), before)
    }

    private suspend fun gather(ctx: Context, core: CoreBrain, question: String, about: Set<String>, before: String): String {
        val c = core.ctx
        val ask = JSONObject().put("kind", "ask").put("text", question).put("about", JSONArray(about.toList()))
        val (mem, kn, records) = coroutineScope {
            val m = async { Bus.request(c, Seeds.MEMORY, Msg.QUERY, JSONObject().put("text", question).put("before", before).put("k", core.g("contextNodes").toInt()), 8_000) }
            val n = async { Bus.request(c, Seeds.KNOWLEDGE, Msg.QUERY, JSONObject().put("text", question).put("k", core.g("knowledgePassages").toInt()), 8_000) }
            val r = listOf(Seeds.BODY, Seeds.MIND, Seeds.KNOWLEDGE).map { async { lines(Bus.request(c, it, Msg.BRIEF, ask, 6_000)) } }
            Triple(m.await(), n.await(), r.awaitAll().flatten())
        }
        val now = LocalDateTime.now()
        // What's overdue goes first: a small model leans on what it reads first, and so should the day.
        val late = if (About.DAY in about || About.PROJECTS in about) Connect.overdueJobs(ctx) else 0
        // Mid-guide, "how fine is that wheel?" is about the step they're on.
        val guide = kn?.optString("guide")?.takeIf { g -> g.isNotBlank() && recent(core).any { it.first != "user" && ON_STEP.containsMatchIn(it.second) } }?.let { "The step-by-step guide they're following is at: $it" }
        val own = Moment.mentioned(question, now.toLocalDate()) + listOfNotNull(guide, overdue(late)) + records + coreLines(ctx, core, question, about, now)
        val library = kn?.optJSONArray("results")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { it.optString("title") to it.optString("text") } } ?: emptyList()
        return facts(own, People.mentioned(ctx, question), memories(mem, question, now), library)
    }

    private fun lines(r: JSONObject?): List<String> = r?.optJSONArray("lines")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()

    /** Core's own records: goals, reminders, people, and what the connected apps share. */
    private fun coreLines(ctx: Context, core: CoreBrain, question: String, about: Set<String>, now: LocalDateTime): List<String> {
        val out = ArrayList<String>()
        val today = now.toLocalDate()
        val day = About.DAY in about
        out.addAll(Goals.forTalk(core, question, day || About.GOALS in about))
        if (day || About.REMINDERS in about) {
            val set = Later.all(ctx).filter { it.kind == Reminders.KIND && it.at > System.currentTimeMillis() }
            if (set.isNotEmpty() || About.REMINDERS in about) out.add("Reminders set in Leaf: " + (if (set.isEmpty()) "none" else set.take(6).joinToString("; ") {
                "${it.data.optString("text").trimEnd('.')} (${Moment.at(at(it.at), today).removePrefix("at ")})"
            }) + ".")
            if (About.REMINDERS in about) out.add("Timers and alarms live in the Clock app. Leaf can start them but can't see which are set.")
        }
        if (About.LISTS in about) out.addAll(lists(question, Lists.names(core.store).associateWith { n -> Lists.entries(core.store, n).filter { !it.ticked }.map { it.item } }))
        out.addAll(Connect.asked(ctx, about))
        for (p in core.db.people()) if (Links.names(question, p.name)) {
            out.add("${p.name}, someone they keep in touch with: last marked in touch ${Text.ago(p.last)}, aiming for every ${p.everyDays} days." + (if (p.note.isNotBlank()) " Note: ${p.note}" else ""))
        }
        return out
    }

    private fun at(ts: Long): LocalDateTime = Instant.ofEpochMilli(ts).atZone(ZoneId.systemDefault()).toLocalDateTime()

    private val ON_STEP = Regex("\\bStep \\d+ of \\d+: ")
    private const val LATE = "Overdue, so it comes first"
    fun overdue(jobs: Int): String? = if (jobs > 0) "$LATE: $jobs workshop job${if (jobs == 1) "" else "s"}." else null

    /** What's open on each list. Something they name comes first, as a plain answer to "do I need solder?". */
    fun lists(question: String, open: Map<String, List<String>>): List<String> {
        val real = open.filterValues { it.isNotEmpty() }
        if (real.isEmpty()) return listOf("Their lists: nothing on them.")
        val named = real.flatMap { (n, items) -> items.filter { About.names(question, it) }.map { "${it.replaceFirstChar(Char::uppercase)} is on their $n list and not ticked off, so they still need it." } }
        return named + real.map { (n, items) -> "On their $n list, still to get or do: ${items.takeLast(15).joinToString(", ")}." }
    }

    private val WHAT_LEAF_SAID = Regex("\\b(you|leaf) (said|told|suggest\\w*|recommend\\w*|answered|mean|meant|advised)|\\b(did|have) you (say|said|tell|told|suggest\\w*)", RegexOption.IGNORE_CASE)

    /**
     * Memories as dated lines. A saved chat gives only what they said: Leaf's own old replies aren't evidence,
     * and a question they once asked isn't a fact, unless that's what they want back.
     */
    private fun memories(mem: JSONObject?, question: String, now: LocalDateTime): List<String> {
        val arr = mem?.optJSONArray("results") ?: return emptyList()
        val leafToo = WHAT_LEAF_SAID.containsMatchIn(question)
        val newest = mem.optBoolean("newestFirst")
        var room = MEMORY_MAX
        val rows = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
            .filter { leafToo || !it.optBoolean("onlyAsked") }
            .map { o -> Triple(at(o.optLong("created")), Text.ago(o.optLong("created")), Text.clip((if (leafToo) o.optString("text") else Topics.theirWords(o.optString("kind"), o.optString("text"))).replace('\n', ' ').trim(), 280)) }
            .filter { it.third.isNotBlank() }
            .takeWhile { r -> (room - r.third.length - 40).also { room = it } >= 0 } // the best matches that fit…
            .sortedByDescending { it.first } // …in the order a person would trust them
        val out = rows.mapIndexed { i, (day, ago, text) ->
            val stamp = Days.past(day.toLocalDate(), now.toLocalDate()).let { if (ago == it || it == "today") it else "$it, $ago" }
            (if (newest && rows.size > 1) (if (i == 0) "Latest, " else "Earlier, ") else "") + "$stamp: $text"
        }
        val span = mem.optString("askedAbout")
        return if (span.isNotBlank() && out.isNotEmpty()) listOf("(They asked about $span. Only use a memory whose date fits.)") + out else out
    }

    private const val RECORDS_MAX = 2200
    private const val MEMORY_MAX = 1500
    private const val LIBRARY_MAX = 1300

    /** Everything found, laid out for the model. Each kind has its own room, so a long one can't push another out. */
    fun facts(records: List<String>, people: String, memories: List<String>, library: List<Pair<String, String>>): String = buildString {
        fun section(head: String, lines: List<String>, max: Int) {
            var room = max
            val fit = lines.map { "- " + it.replace('\n', ' ').trim() }.takeWhile { l -> (room - l.length).also { room = it } >= 0 }
            if (fit.isNotEmpty()) append(head).append("\n").append(fit.joinToString("\n")).append("\n")
        }
        section("Records:", records.filter { it.isNotBlank() }.distinct(), RECORDS_MAX)
        section("People you asked about:", people.lines().filter { it.isNotBlank() }.map { it.removePrefix("- ") }, 600)
        section("From their memory, newest first (use only what fits the question; if two disagree, the newest is right):", memories, MEMORY_MAX)
        section("From their library:", library.map { (t, x) -> "$t: ${Text.clip(x.replace('\n', ' '), 620)}" }, LIBRARY_MAX)
    }.trim()

    // ------------------------------------------------------------------ answering

    /** The message as the model sees it. [done] is what a tool just did, already told to them. */
    fun prompt(now: LocalDateTime, facts: String, history: List<Pair<String, String>>, said: String, done: String? = null, mode: String = Persona.MODE_GUIDE, aloud: Boolean = false): String = buildString {
        append(Moment.now(now)).append("\n\n")
        if (facts.isNotBlank()) append("Facts for this message:\n").append(facts).append("\n\n")
        else if (About.them(said)) append("Facts for this message: nothing recorded matches it.\n\n")
        if (history.isNotEmpty()) append("Recent conversation:\n").append(history.joinToString("\n") { (who, text) ->
            (if (who == "user") "Them: " else "Leaf: ") + Text.clip(text.replace('\n', ' '), 300)
        }).append("\n\n")
        append("They say: ").append(said)
        if (done != null) append("\n\nDone just now, and already told to them: ").append(done).append("\nReply to the rest of what they said in one or two sentences, without repeating that.")
        else (Care.steer(said, history.filter { it.first != "user" }.map { it.second }) ?: note(said, facts, mode))?.let { append("\n\n(").append(it).append(")") }
        if (aloud) append("\n\n(They are listening, not reading. Answer in one to three short spoken sentences, with no lists or headings.)")
    }

    private const val ASKED = "(?i:^\\s*(?:hey |please |leaf,? |can you |could you |would you |will you )*)"
    private val CONTACT = Regex("$ASKED(?i:text|message|sms|e-?mail|whatsapp|call|ring|phone|tell)\\s+(?:(?i:my|the|our|him|her|them|mum|dad)\\b|[A-Z][a-z]+)")
    private val SPEND = Regex("$ASKED(?i:buy|purchase|pay|transfer|order (?:me|some|a|an|the|my|more)|book (?:me|a|an)|sell my)\\b")
    private val ERASE = Regex("$ASKED(?i:delete|erase|wipe|forget (?:about|that|what|my|everything))\\b")
    private val ONLINE = Regex("(?i)\\b(google|look (?:it |this |that )?up|search (?:for|online|the (?:web|internet))|online|the weather|the news|gold price|share price)\\b")
    private val LAST_TIME = Regex("(?i)\\b(when did (i|we) last|(when was )?the last time (i|we)|when (was|were) (i|we) last)\\b")
    private val STRAIGHT = Regex("(?i)\\b(just tell me|straight answer|give me the answer|tell me the answer|i give up)\\b")

    /** The one thing that's easy to get wrong about this message, said last because a small model follows its last instruction best. */
    fun note(said: String, facts: String, mode: String): String? = when {
        CONTACT.containsMatchIn(said) -> "You can't message or call anyone. Tell them so, and offer a reminder or help with the wording."
        SPEND.containsMatchIn(said) -> "You can't buy, book or pay for anything. Tell them so, and offer to put it on a list or remind them."
        ERASE.containsMatchIn(said) -> "You can't delete anything. Tell them so; they can delete things themselves on each part's screen."
        LAST_TIME.containsMatchIn(said) && "newest first" in facts -> "The memories are newest first. The last time is in the first one that fits, even if it's worded another way. Say its date."
        ONLINE.containsMatchIn(said) -> "You have no internet, so you can't look anything up or know today's news, prices or weather. Say so if that's what they need."
        LATE in facts && About.DAY in About.of(said) -> "Something is overdue. Say that's the first thing to do."
        mode != Persona.MODE_GUIDE && STRAIGHT.containsMatchIn(said) -> "They want the straight answer. Give it plainly."
        mode == Persona.MODE_SOCRATIC -> "Socratic: reply with one short question that leads them to it. Don't say the answer."
        mode == Persona.MODE_TUTOR && '?' in said -> "Tutor: give one hint, not the answer."
        facts.isNotBlank() && About.them(said) -> unrecorded(said, facts)?.let { they ->
            recorded(said, they, facts)?.let { "They said \"$they\", but the record says $it. Start your reply by telling them the recorded figure, then answer from it." }
                ?: "They said \"$they\", but no record has that figure. If a record has another figure for the same thing, say that one first and answer from it."
        }
        else -> null
    }

    private val FIGURE = Regex("(?<![\\w.])(\\d[\\d,]*(?:\\.\\d+)?k?|two|three|four|five|six|seven|eight|nine|ten)[ -]?(steps|hours?|hrs?|h|glasses|days|nights|sessions|workouts|times|kilos?|kgs?|minutes|mins?|reps|jobs|sales|cards|grams|g|kcal|calories)\\b", RegexOption.IGNORE_CASE)

    /** A figure they mention that no record has: "10,000 steps" when the records say 8,214. */
    fun unrecorded(said: String, facts: String): String? {
        fun n(s: String) = s.replace(",", "").let { t -> if (t.endsWith("k", true)) t.dropLast(1).toDoubleOrNull()?.times(1000) else t.toDoubleOrNull() ?: Moment.numbers(t).firstOrNull() }
        val known = Regex("\\d[\\d,]*(?:\\.\\d+)?").findAll(facts).mapNotNull { n(it.value.trimEnd(',')) }.toSet()
        return FIGURE.findAll(said).firstOrNull { m -> n(m.groupValues[1])?.let { it !in known } == true }?.value
    }

    /** What the record says about the thing they gave a figure for: steps, water or sleep, on the day they mean. */
    private fun recorded(said: String, they: String, facts: String): String? {
        val s = said.lowercase()
        val about = when { "step" in they.lowercase() -> "Steps"; "glass" in they.lowercase() -> "Water"; Regex("\\bsle(ep|pt)").containsMatchIn(s) -> "Sleep"; else -> return null }
        val line = facts.lineSequence().map { it.removePrefix("- ") }.firstOrNull { it.startsWith(about) } ?: return null
        val parts = line.split(Regex("(?<=\\.) ")).map { it.trimEnd('.') }
        val part = (if ("yesterday" in s) parts.firstOrNull { it.startsWith("Yesterday") } ?: return null else parts.first()).takeIf { p -> p.any(Char::isDigit) } ?: return null
        return if (part.startsWith("Yesterday")) "${about.lowercase()} yesterday: ${part.substringAfter(": ")}" else part.replaceFirstChar { it.lowercase() }
    }

    /** Facts rarely need invention: a low setting keeps a small model to what it was given. */
    const val TEMPERATURE = 0.4

    /**
     * Ask Leaf something. Uses the parts' knowledge, the current mode, and (if they ask for it) one tool.
     * [onText] gets the words so far while they're being written; it isn't called on the main thread.
     * [aloud] is for an answer they'll hear, not read.
     */
    suspend fun answer(ctx: Context, question: String, mode: String = Persona.MODE_GUIDE, imagePath: String? = null, aloud: Boolean = false, onText: ((String) -> Unit)? = null): Reply {
        val core = SeedRuntime.brain(ctx, Seeds.CORE) as CoreBrain
        val said = question.trim()
        val history = recent(core)
        // Danger is answered in fixed words, and not sent to Memory, where it could come up again on some ordinary day.
        val lately = history.filter { it.first != "user" }.map { it.second }
        Care.fixed(said, lately)?.let {
            core.db.add("chat", "user", question)
            return Reply(core.db.add("chat", "leaf", it), it, null)
        }
        val before = history.lastOrNull { it.first == "user" }?.second ?: ""
        val about = about(said, before)
        var toolResult: String? = null
        val answered = withContext(Dispatchers.Default) {
            if (!Ai.canThink(ctx)) return@withContext "No thinking model is loaded yet, so here is what the parts found:\n\n${found(gather(ctx, core, said, about, before))}"
            // First, anything they asked to be done. A photo is something to look at, not an instruction.
            if (imagePath == null) {
                val last = history.lastOrNull { it.first != "user" }?.second?.let { before to it }?.takeIf { before.isNotBlank() }
                val call = Picker.choose(ctx, said, Picker.around(core, last))
                if (call != null) {
                    val r = Tools.handle(ctx, call)
                    toolResult = r
                    if (Picker.onlyThat(said, call)) return@withContext r
                }
            }
            val done = toolResult
            val show = onText?.let { f -> { s: String -> Tools.visible(s).let { if (it.isNotEmpty()) f(if (done == null) it else "$done\n\n$it") } } }
            val known = gather(ctx, core, said, about, before)
            val first = Ai.generate(ctx, Persona.system(ctx, core, mode, about), prompt(LocalDateTime.now(), known, history, said, done, mode, aloud), imagePath, TEMPERATURE, onText = show)
                ?: return@withContext done ?: "The model couldn't answer (${Ai.lastError ?: "unknown error"}). Here is what the parts found:\n\n${found(known)}"
            var (written, words) = Tools.parse(first)
            if (done == null && written != null) {
                // A model you trained yourself may still ask for its tool inside the reply.
                toolResult = Picker.vet(written, said)?.let { Tools.handle(ctx, it) }
                words = listOfNotNull(toolResult, words.takeIf { it.isNotBlank() && toolResult == null }).joinToString("\n\n")
            }
            if (toolResult == null) words = Claims.honest(words)
            listOfNotNull(done, words.takeIf { it.isNotBlank() }).joinToString("\n\n")
                .ifBlank { "The model finished without saying anything. Here is what the parts found:\n\n${found(known)}" }
        }

        val text = Care.wrap(said, answered)
        core.db.add("chat", "user", question)
        val id = core.db.add("chat", "leaf", text)
        if (!Care.heavy(said, lately)) Bus.send(
            core.ctx, Seeds.MEMORY, Msg.STORE,
            JSONObject().put("kind", "chat").put("importance", 0.3).put("text", "They said: $question\nLeaf: ${Text.clip(text, 600)}")
        )
        return Reply(id, text, toolResult)
    }

    private fun found(facts: String) = Shown.facts(facts).ifBlank { "Nothing recorded matches that." }

    /** A one-off generation for a feature (briefing, review, decision helper…), grounded in the parts. */
    suspend fun compose(ctx: Context, task: String, facts: String, maxChars: Int = 1200): String? {
        val core = SeedRuntime.brain(ctx, Seeds.CORE) as CoreBrain
        if (!Ai.canThink(ctx)) return null
        val system = Persona.system(ctx, core, Persona.MODE_GUIDE, null)
        return withContext(Dispatchers.Default) {
            Ai.generate(ctx, system, "$task\n\n${Moment.now(LocalDateTime.now())}\nFacts from the parts:\n$facts")?.let { Tools.parse(it).second.take(maxChars) }
        }
    }
}

/** Catches Leaf saying it did something when nothing was done this turn. */
object Claims {
    private val DID = Regex("\\b(I|I've|I have|I'll|I will)( have| just|'ve just)? ?(now )?(set|start|started|add|added|log|logged|schedule|scheduled|create|created|save|saved|record|recorded|sent|send|booked|book|ordered|order|deleted|delete|remind)\\b" +
        "|\\b(timer|alarm|reminder|habit|mood|workout|water|note|glass(es)?)\\b[^.!?]{0,40}\\b(is|are|has been|have been|was)? ?(now )?(set|started|logged|saved|recorded|added|scheduled)\\b", RegexOption.IGNORE_CASE)
    private val FINE = Regex("\\b(if|when|once|want|would|could|can|can't|cannot|not|haven't|didn't|don't|no|none|nothing|you've|you have|you had|you logged|yesterday|today so far|earlier|last)\\b|\\?", RegexOption.IGNORE_CASE)

    fun untrue(sentence: String): Boolean = DID.containsMatchIn(sentence.replace('’', '\'')) && !FINE.containsMatchIn(sentence.replace('’', '\''))

    /** The reply without any claim to have done something. If nothing else is left, it says plainly that nothing was done. */
    fun honest(reply: String): String {
        val parts = reply.split(Regex("(?<=[.!?])(?=\\s)"))
        val kept = parts.filterNot { untrue(it) }
        if (kept.size == parts.size) return reply
        val rest = kept.joinToString("").trim()
        return if (rest.isEmpty()) NOTHING_DONE else "$rest\n\n$NOTHING_DONE"
    }

    const val NOTHING_DONE = "I haven't set or saved anything for that. Tell me plainly what to do, like \"set a timer for ten minutes\" or \"remember my ring size is R\", and I will."
}
