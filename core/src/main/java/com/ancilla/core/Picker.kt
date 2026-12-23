package com.ancilla.core

import android.content.Context
import com.ancilla.seed.About
import com.ancilla.seed.Ai
import com.ancilla.seed.Bus
import com.ancilla.seed.Msg
import com.ancilla.seed.Policy.Level
import com.ancilla.seed.Seeds
import com.ancilla.seed.Text
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * Decides whether a message asks Leaf to do something, before Leaf words a reply. Asked on its own like this,
 * a small model picks the right tool nearly every time. Asked in the middle of a long chat instruction, the
 * same model often just says "timer set" and sets nothing.
 *
 * The model proposes; plain rules check it against the person's own words ([vet]), so a passing remark is
 * never logged and an amount they didn't say is never made up.
 */
object Picker {
    private const val HEAD = """You choose the action for Leaf, an assistant on one person's phone. Read what they just said and reply with one line and nothing else: an action from the list with its args, or the word none.
Choose an action when they tell you to do it, or report something it records. Answer none when they ask a question, chat, or share a thought or feeling.

Actions, each with example args:"""

    private const val TAIL = """Leaf cannot buy, pay, message or call people, look things up online, or delete. For those answer none.
Use only numbers and names they said. Leave out what they didn't say.

Examples:
"how much water have I had?" -> none
"I had a glass of water" -> log_water {"glasses": 1}
"I'm worn out" -> none
"text Sam I'm late" -> none
"did I walk today?" -> none
"walked for an hour" -> log_workout {"kind": "walking", "minutes": 60}
"remind me tomorrow at 8 to ring Jo" -> set_reminder {"at": "08:00", "day": "tomorrow", "text": "ring Jo"}
"what do I need to remember?" -> none"""

    fun system(tools: List<Tools.Tool>): String =
        HEAD + "\n" + tools.joinToString("\n") { "${it.name} ${it.example} - ${it.what}" } + "\n\n" + TAIL

    /**
     *  What the choice may depend on: names they already use, what's still open on their lists and among
     *  their steps, a question waiting for an answer, and the last exchange. */
    data class Around(val habits: List<String> = emptyList(), val projects: List<String> = emptyList(), val lists: Map<String, List<String>> = emptyMap(), val quiz: Pair<String, String>? = null, val before: Pair<String, String>? = null,
        val steps: List<String> = emptyList(), val guide: String? = null)

    fun prompt(said: String, around: Around): String = buildString {
        if (around.habits.isNotEmpty()) append("Their habits: ").append(around.habits.joinToString("; ")).append("\n")
        if (around.steps.isNotEmpty()) append("Their steps: ").append(around.steps.take(12).joinToString("; ")).append("\n")
        if (around.projects.isNotEmpty()) append("Their workshop projects: ").append(around.projects.joinToString("; ")).append("\n")
        if (around.lists.isNotEmpty()) append("Their lists: ").append(around.lists.entries.joinToString("; ") { (n, items) -> "$n: ${items.takeLast(12).joinToString(", ")}" }).append("\n")
        around.before?.let { (they, leaf) -> append("Just before, they said \"").append(Text.clip(they, 160)).append("\" and Leaf answered \"").append(Text.clip(leaf, 160)).append("\"\n") }
        around.guide?.let { append("They're following a guide, now at ").append(Text.clip(it, 200)).append(" If they've done it, or ask for another step, choose guide_step.\n") }
        around.quiz?.let { (q, a) -> append("A study question is waiting: \"").append(q).append("\" The right answer: \"").append(Text.clip(a, 300))
            .append("\" If this message answers it, or gives up on it, choose grade_card with right, close or wrong.\n") }
        append("\"").append(said.trim().replace('"', '\'')).append("\" ->")
    }

    private val LINE = Regex("\\b([a-z]+(?:_[a-z]+)*)\\b\\s*(\\{.*\\})?", RegexOption.DOT_MATCHES_ALL)

    /** The chosen action, or null for none or anything that isn't an action. */
    fun parse(reply: String): JSONObject? {
        val m = LINE.find(reply.trim().removePrefix("->").trim().lineSequence().firstOrNull() ?: return null) ?: return null
        if (Tools.ALL.none { it.name == m.groupValues[1] }) return null
        val args = try { JSONObject(m.groupValues[2].ifBlank { "{}" }) } catch (e: Exception) { JSONObject() }
        return JSONObject().put("name", m.groupValues[1]).put("args", args)
    }

    // ------------------------------------------------------------------ checking the choice

    private fun re(p: String) = Regex(p, RegexOption.IGNORE_CASE)
    /** "Did I stretch?" is a question; "did my stretches" and "had two glasses" are not. */
    private val QUESTION = re("^\\s*(so |and |but |ok(ay)?,? |hey,? |leaf,? )*((did|do|have|had|am) (i|we|you|it|they)|(does|has|is|are|was|were|how|what|when|where|who|which|why|should|will|would))\\b")
    private val WONDERING = re("\\b(thinking (about|of)|might|maybe|wondering|not sure|considering|should i|would it|wish i|used to|going to try)\\b")
    private val NOT_DONE = re("\\b(skipped|skip|missed|didn'?t|did not|haven'?t|have not|couldn'?t|can'?t|won'?t|forgot|no time|never|not today|don'?t feel)\\b")
    private val REMEMBER = re("\\b(remember|don'?t forget|do not forget|note( that| down|:)?|write (this|that|it)? ?down|jot|keep in mind|for the record|save (this|that|to memory)|make a note|memori[sz]e)\\b")
    private val BENCH = re("\\b(bench|workshop|log|project|worked on|next (is|step|up|i))\\b")
    private val FOUND = re("\\b(found|finds?|pick(ed)? up|dug|digging|spotted|scored|collected|came across|come across|turned up|unearthed|pulled|bagged|panned|specked|fossick\\w*|detect\\w*|log)\\b")
    private val QUIZ = re("\\b(quiz\\w*|tests?|ask me|(flash ?)?cards?|revis\\w+|review|practi[cs]e|question me|questions?|another( one)?|next( one)?|go again|one more|more)\\b")
    private val MOOD = re("\\b(moods?|out of (5|five)|/ ?5)\\b")
    /** Tools that record something they say happened. */
    private val RECORDS = setOf("log_water", "log_workout", "log_sets", "log_mood", "log_bench", "log_find", "habit_done", "step_done", "list_tick", "remember")
    /** The ones that would be plainly wrong for something they say they didn't do. */
    private val DID = setOf("log_water", "log_workout", "log_sets", "habit_done", "step_done", "list_tick")
    /** Tools that begin something new, which needs more than a passing thought. */
    private val STARTS = setOf("add_habit", "add_goal", "start_path", "plan_trip", "set_level", "drop_habit", "list_add", "move_step")

    /** The choice, corrected from their own words, or null if they didn't really ask for it. */
    fun vet(call: JSONObject, said: String, around: Around = Around(), today: LocalDate = StepPlan.dayOf(LocalDateTime.now())): JSONObject? {
        val a = JSONObject((call.optJSONObject("args") ?: JSONObject()).toString())
        val t = said.replace('’', '\'').trim()
        val name = sorted(call.optString("name"), a, t, around)
        val asks = QUESTION.containsMatchIn(t)
        when {
            name == "grade_card" && around.quiz == null -> return null
            name == "guide_step" && around.guide == null -> return null
            name in RECORDS && asks -> return null
            name in DID && NOT_DONE.containsMatchIn(t) -> return null
            name in STARTS && (WONDERING.containsMatchIn(t) || (asks && t.endsWith("?"))) -> return null
            // A step, goal or list item is in their words. "Celebrate the sale" would be the model's idea, not theirs.
            name in THEIRS && !ORDER.containsMatchIn(t) && !theirs(a.optString(THEIRS.getValue(name)), t) -> return null
            // "I sold my first ring!" is news worth an answer, not an hour at the bench.
            name == "log_bench" && Moment.seconds(t) == null && !BENCH.containsMatchIn(t) && around.projects.none { it.lowercase() in t.lowercase() } -> return null
            // Their other apps are only written to when they name one.
            name == "app_write" && !Links.named(t, a.optString("app")) -> return null
            // "I can't face the call today" isn't asking to be reminded of it.
            name == "set_reminder" && !REMIND.containsMatchIn(t) && Moment.spoken(t) == null && Moment.seconds(t) == null -> return null
            // "I sold my first ring" isn't a find either.
            name == "log_find" && !FOUND.containsMatchIn(t) -> return null
            // Asking about rocks isn't asking to be quizzed on them.
            name == "quiz_me" && !QUIZ.containsMatchIn(t) -> return null
            name == "remember" && !REMEMBER.containsMatchIn(t) -> return null
            name == "log_mood" && !MOOD.containsMatchIn(t) && Moment.numbers(t).none { it in 1.0..5.0 } -> return null
        }
        val seconds = Moment.seconds(t)
        when (name) {
            "remember" -> a.put("text", keep(a.optString("text"), t))
            "set_timer" -> { a.remove("minutes"); a.remove("seconds"); seconds?.let { a.put("seconds", it) } }
            "start_focus" -> if (seconds != null) a.put("minutes", (seconds + 59) / 60) else a.remove("minutes")
            "add_goal" -> a.put("title", whole(a.optString("title"), t))
            // A project they didn't name would start a new one, so it's one of theirs or Leaf asks.
            "log_bench" -> {
                if (seconds != null) a.put("minutes", (seconds + 59) / 60) else a.remove("minutes")
                if (a.optString("project").isBlank() || !theirs(a.optString("project"), t)) around.projects.filter { About.names(t, it) }.let { l -> if (l.size == 1) a.put("project", l[0]) else a.remove("project") }
            }
            "log_workout" -> if (seconds != null) a.put("minutes", (seconds + 59) / 60) else a.remove("minutes")
            "log_water" -> { a.remove("glasses"); (Moment.glasses(t) ?: Moment.numbers(t).singleOrNull())?.let { a.put("glasses", it) } }
            "log_mood" -> { val n = Moment.numbers(t).filter { it in 1.0..5.0 }; if (n.size == 1) a.put("score", n[0].toInt()) }
            "log_sets" -> { val n = Moment.numbers(t); if (Regex("\\d+").findAll(a.optString("reps")).any { it.value.toDouble() !in n }) a.remove("reps") }
            "set_reminder" -> { a.put("said", t); if (a.optString("text").isBlank()) a.put("text", a.optString("label")); a.remove("label"); if (seconds != null && re("\\bin\\b|\\bfrom now\\b").containsMatchIn(t)) { a.put("minutes", maxOf(1, (seconds + 59) / 60)); a.remove("at") } else { a.remove("minutes"); a.put("at", Moment.check(a.optString("at"), t)) } }
            "set_alarm" -> { a.put("said", t); a.put("at", Moment.check(a.optString("at"), t)) }
            // "Got the job!" is news, not shopping: only something that's on a list can be ticked off it.
            "list_tick" -> if (!re("\\b(lists?|tick)\\b").containsMatchIn(t) || around.lists.isNotEmpty()) {
                val on = around.lists.entries.firstOrNull { (_, items) -> Lists.tick(items.map { Lists.Entry(it, false) }, a.optString("item")).second != null } ?: return null
                a.put("list", on.key)
            }
            "step_done", "move_step" -> {
                // Only a step they have, and one their words point to. Asked by name, the tool itself says it can't find it.
                val hits = steps(a.optString("step"), t, around)
                if (hits.isEmpty() && !STEP.containsMatchIn(t)) return null
                if (hits.size == 1) a.put("step", hits[0])
                if (name == "move_step") {
                    a.put("to", whichDay(t, today))
                    // "I can't face the call today" names no new day, so it's for Leaf to talk about, not to move.
                    if (a.optString("to") in setOf("", "$today") && !MOVE.containsMatchIn(t)) return null
                }
            }
            "guide_step" -> a.put("action", guideWord(t) ?: a.optString("action", "next"))
            "plan_trip" -> a.put("said", t)
        }
        return JSONObject().put("name", name).put("args", a)
    }

    /** "Open a stall" when they said "open a market stall": the words the model dropped from the middle go back in. */
    private fun whole(text: String, said: String): String {
        val terms = Text.terms(text).ifEmpty { return text }
        val at = re("(?<![\\p{L}\\p{N}])${Regex.escape(terms.first())}(?![\\p{L}\\p{N}])").findAll(said).lastOrNull()?.range?.first ?: return text
        val end = re("(?<![\\p{L}\\p{N}])${Regex.escape(terms.last())}(?![\\p{L}\\p{N}])").find(said, at)?.range?.last ?: return text
        val theirs = said.substring(at, end + 1)
        val all = Text.terms(theirs)
        return if (theirs.none { it in ".!?;" } && all.containsAll(terms) && all.size in terms.size + 1..terms.size + 3) theirs else text
    }

    private val REMIND = re("\\b(remind\\w*|forget|nudge|ping|prompt|poke|alert|heads up|tell me|let me know|give me a \\w+|set)\\b")
    private val STEP = re("\\b(steps?|tick|mark)\\b")
    private val MOVE = re("\\b(mov(e|ing)|shift|push|put (it |that )?(off|back)|postpone|reschedule|bump|bring|swap|instead|delay|leave|steps?)\\b")
    private val LATER = re("\\b(later|some ?(day|time)|whenever|can wait|another (day|time)|no rush|not (now|today))\\b")

    /** The open steps [what] can mean, going by what they said. */
    private fun steps(what: String, said: String, around: Around) = StepPlan.match(around.steps, what) { it }.filter { points(it, said) }

    /**
     * Their words share a word with the step, give or take its ending: "the photos" is "Photograph every piece".
     * But "sold my first ring" is a thing, not the doing of "Ring the dentist".
     */
    private fun points(step: String, said: String): Boolean {
        val own = Text.terms(said).map { it.take(5) }
        val its = Text.terms(step)
        val verb = its.firstOrNull() ?: return false
        return re("\\b(that|it)\\b").containsMatchIn(said) || its.drop(1).any { it.take(5) in own } ||
            (verb.take(5) in own && !re("\\b(an?|the|my|his|her|our|their|first|new|this|another) $verb\\b").containsMatchIn(said))
    }

    /**
     * Habits, steps and list items are all things to tick off, and a small model mixes them up. What they named
     * is only in one place, so that settles which it is.
     */
    private fun sorted(name: String, a: JSONObject, said: String, around: Around): String {
        val key = mapOf("habit_done" to "name", "drop_habit" to "name", "list_tick" to "item", "step_done" to "step", "move_step" to "step")
        val what = a.optString(key[name] ?: return name).ifBlank { return name }
        val habit = around.habits.firstOrNull { About.names(what, it) }
        val item = around.lists.values.any { items -> Lists.tick(items.map { Lists.Entry(it, false) }, what).second != null }
        val step = steps(what, said, around).isNotEmpty()
        return when {
            key[name] == "name" && habit != null || key[name] == "item" && item || key[name] == "step" && step -> name
            step && (name != "drop_habit" || LATER.containsMatchIn(said)) -> { a.put("step", what); if (LATER.containsMatchIn(said)) "move_step" else "step_done" }
            habit != null && name == "step_done" -> { a.put("name", habit); "habit_done" }
            item && name != "drop_habit" && name != "move_step" -> { a.put("item", what); "list_tick" }
            else -> name
        }
    }

    /** The day a step goes to, as they said it: the one after "to" when they name two. Empty when they didn't say, so Leaf asks. */
    private fun whichDay(said: String, today: LocalDate): String {
        val after = said.substringAfterLast(" to ", "")
        if (re("\\bnext week\\b").containsMatchIn(said)) return "week"
        if (re("\\bweekend\\b").containsMatchIn(said)) return "weekend"
        return (Moment.date(after, today) ?: Moment.date(said.replace(re("\\bnot (today|tonight|tomorrow)\\b"), "later"), today))?.toString()
            ?: if (LATER.containsMatchIn(said)) "later" else ""
    }

    /** The arg that holds their own words. */
    private val THEIRS = mapOf("add_todo" to "text", "add_goal" to "title", "list_add" to "items")
    private fun theirs(text: String, said: String): Boolean {
        val own = Text.terms(said).map { Text.stem(it) }.toSet()
        return Text.terms(text).all { Text.stem(it) in own }
    }

    private val ASKED_TO = re("^\\s*(hey )?(leaf,? )?(please |can you |could you )*(remember|don'?t forget|do not forget|note( down)?|make a note|write (this |that |it )?down|keep in mind|for the record|save (this|that))( that| of| to memory)?[,:]? +")

    /** What to remember: the model's wording, unless it dropped or changed a number or a word they used. Then their own words. */
    private fun keep(text: String, said: String): String {
        val own = said.replace(ASKED_TO, "").trim().trimEnd('.', '!').ifBlank { said }
        val theirs = Text.terms(said).toSet()
        val words = Text.terms(text)
        val numbers = Regex("\\d+").findAll(own).map { it.value }.toSet()
        val faithful = words.isNotEmpty() && words.all { it in theirs } && numbers.all { it in text } && Text.terms(own).all { it in words }
        return if (faithful) text else own
    }

    private const val SO = "^\\s*(ok(ay)?|right|yep|yes|cool|great|alright|leaf|and|now)?[,. ]*"
    private val NEXT = re(SO + "((i'?m |that'?s |all )?(done|finished)( (that|it|this one|with that))?|next( (one|step|bit))?|what'?s next|what now|go on|keep going|carry on|continue|then what)([,. ]+(what'?s )?(next|now)( step| one)?)?( please)?[.!?\\s]*$")
    private val BACK = re(SO + "(go )?(back|previous)( (one|a|1|to the last))?( step)?( please)?[.!?\\s]*$")
    private val AGAIN = re(SO + "((say|read|tell me) )?(that |it |the step )?(repeat|again|one more time|what was that|what did you say)( (that|it|please|the step))*[.!?\\s]*$")

    /** A step called for in so many words, while their hands are busy: no model needed, so it comes at once. */
    fun guideWord(said: String): String? = said.replace('’', '\'').let { t ->
        when { AGAIN.containsMatchIn(t) -> "repeat"; BACK.containsMatchIn(t) -> "back"; NEXT.containsMatchIn(t) -> "next"; else -> null }
    }

    /** What the model may choose from now: marking an answer or moving a step only when there's one waiting. */
    fun tools(all: List<Tools.Tool>, around: Around) = all.filter { (it.name != "grade_card" || around.quiz != null) && (it.name != "guide_step" || around.guide != null) }

    private val ORDER = re("\\b((walk|talk|guide) me|remind|reminder|timer|alarm|wake me|time me|quiz|test me|log|track(ing)?|remember|don'?t forget|note|add|start|stop|plan (a|my|the)? ?(trip|visit)|flash ?card|card|record|save|put|make|set|teach me|move me|focus|lists?)\\b")
    private val ASKING = re("^\\s*(so |and |but |ok(ay)?,? |hey,? |leaf,? |(just |please )?tell me[,:]? )*((did|do|am|was|were) (i|we|you|it|they|that|the)|(what|how|why|when|where|who|whose|which|is|are|does|should|would))\\b")

    /** Plain questions skip the choosing step, so they're answered sooner. */
    fun worthAsking(said: String, quiz: Boolean): Boolean {
        val t = said.replace('’', '\'').trim()
        if (quiz) return true
        return t.isNotEmpty() && !(ASKING.containsMatchIn(t) && !ORDER.containsMatchIn(t))
    }

    /** The tool call this message asks for, checked, or null. Needs the thinking model. */
    suspend fun choose(ctx: Context, said: String, around: Around): JSONObject? {
        val step = Tools.ALL.first { it.name == "guide_step" }
        if (around.guide != null && around.quiz == null && Tools.level(ctx, step) == Level.AUTO) guideWord(said)?.let {
            return JSONObject().put("name", step.name).put("args", JSONObject().put("action", it))
        }
        if (!worthAsking(said, around.quiz != null)) return null
        val tools = Tools.offered(tools(Tools.ALL.filter { Tools.level(ctx, it) != Level.NEVER }, around), Connect.canWrite(ctx, said))
        val reply = Ai.generate(ctx, system(tools), prompt(Text.clip(said, 600), around), temperature = 0.0) ?: return null
        return parse(reply)?.let { vet(it, said, around) }
    }

    /** The names and the waiting question the choice may need. */
    suspend fun around(core: CoreBrain, before: Pair<String, String>?): Around {
        fun list(o: JSONObject?, key: String) = o?.optJSONArray(key)?.let { a -> (0 until a.length()).map { i -> a.optJSONObject(i)?.optString("name") ?: a.optString(i) } } ?: emptyList()
        val mind = Bus.request(core.ctx, Seeds.MIND, Msg.STATUS, timeoutMs = 6_000)?.optJSONObject("detail")
        val know = Bus.request(core.ctx, Seeds.KNOWLEDGE, Msg.STATUS, timeoutMs = 6_000)?.optJSONObject("detail")
        return Around(list(mind, "habits"), list(know, "projects"),
            Lists.names(core.store).associateWith { n -> Lists.entries(core.store, n).filter { !it.ticked }.map { it.item } }.filterValues { it.isNotEmpty() },
            know?.optJSONObject("quiz")?.let { it.optString("front") to it.optString("back") }, before, Goals.stepNames(core),
            know?.optString("guide")?.ifBlank { null })
    }

    /**
     * The message is only an instruction, so what the tool reports is the whole answer: exact, and there at once.
     * Anything more (a question too, a second thought, a hard day) deserves words from Leaf as well.
     */
    fun onlyThat(said: String, call: JSONObject): Boolean {
        val t = said.trim().trimEnd('.', '!', ' ')
        if ('?' in t && !re("^\\s*(can|could|will|would) you\\b").containsMatchIn(t)) return call.optString("name") in setOf("quiz_me", "grade_card", "add_card")
        if (call.optString("name") == "log_mood" && (call.optJSONObject("args")?.optInt("score", 3) ?: 3) <= 2) return false
        return Regex("[.!?]\\s+\\p{L}").findAll(t).none() || call.optString("name") in setOf("add_card", "log_bench", "grade_card")
    }
}
