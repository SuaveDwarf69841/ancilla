package com.ancilla.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** What one stretch of listening brought back. */
sealed interface Ear {
    data class Words(val text: String) : Ear
    /** Nobody said anything. */
    object Quiet : Ear
    /** Listening failed. [lasting] means trying again won't help, and [why] is for the person. */
    data class Broken(val why: String, val lasting: Boolean = false) : Ear
}

interface Ears {
    /** Listens until a sentence ends. [onWords] gets the words so far, while they're being said. */
    suspend fun hear(onWords: (String) -> Unit = {}): Ear
}

interface Mouth {
    /** Says it to the end. Cancel to cut it short. */
    suspend fun say(text: String)
    /** A soft two-note sound: rising when it's your turn, falling when Leaf has heard you. */
    suspend fun chime(yourTurn: Boolean)
}

/** How Leaf takes what it hears. Kept apart from the phone so it can be tested. */
object TalkRules {
    /** After this long without an exchange, Leaf only answers what starts with its name: it may not be meant for it. */
    const val BY_NAME_AFTER_MS = 30_000L

    /** While you follow a step-by-step guide, a step can take a while, so Leaf waits at least this long for "next". */
    const val GUIDE_QUIET_MS = 30 * 60_000L

    enum class Meant { ASK, STOP, NAME_ONLY, NOTHING, NOT_FOR_LEAF }
    enum class Cut { STOP, WAIT }

    private val NAME = setOf("leaf", "leif", "lief", "leafs", "leaf's")
    /** What "Leaf" is often heard as. Enough to count as being spoken to, too common to take out of a sentence. */
    private val NEARLY = setOf("leave", "leaves", "lee", "leap", "life")
    private val HELLO = setOf("hey", "hi", "ok", "okay", "hello", "so", "and")
    private val POLITE = setOf("please", "thanks", "thank", "you", "now", "ok", "okay")
    private val FILLER = setOf("um", "uh", "hmm", "mm", "ah", "er", "oh", "mhm")
    private val STOP = setOf("stop", "stop listening", "stop talking", "stop there", "that's all", "thats all", "that is all", "that'll be all",
        "that's enough", "enough", "stop it", "goodbye", "good bye", "bye", "bye bye", "good night", "goodnight", "end conversation", "end the conversation", "be quiet")
    private val STEPS = mapOf(
        "next" to setOf("next", "next step", "next one", "what's next", "done", "that's done", "all done", "keep going", "continue"),
        "back" to setOf("back", "go back", "back a step", "go back a step", "step back", "previous", "previous step"),
        "repeat" to setOf("repeat", "repeat that", "repeat the step", "again", "say that again", "say it again", "one more time", "what was that", "where was i", "where are we", "what step am i on"),
    )
    private val WAIT = setOf("wait", "hold on", "hang on", "skip", "skip that")

    private fun words(s: String) = s.lowercase().replace('’', '\'').replace(Regex("[^\\p{L}\\p{N}']+"), " ").trim().split(' ').filter { it.isNotEmpty() }

    /** The words without Leaf's name and politeness around them: "Leaf, stop please" is "stop". */
    private fun bare(w: List<String>): String {
        val named = w.dropWhile { it in HELLO }.let { if (it.firstOrNull() in NAME || it.firstOrNull() in NEARLY && it.size > 1) it.drop(1) else it }
        val end = named.dropWhile { it == "please" }.dropLastWhile { it in NAME || it in POLITE }
        return end.joinToString(" ")
    }

    private fun named(w: List<String>): Boolean = w.dropWhile { it in HELLO }.firstOrNull().let { it in NAME || it in NEARLY }

    /** Moving through a step-by-step guide: next, back or repeat. Only when that's all that was said. */
    fun step(text: String): String? = bare(words(text)).let { b -> STEPS.entries.firstOrNull { b in it.value }?.key }

    /** What to do with something heard [quietMs] after the last exchange. [guiding]: a step-by-step guide is going, so "next" is for Leaf. */
    fun meant(text: String, quietMs: Long, guiding: Boolean = false): Meant {
        val w = words(text)
        return when {
            w.all { it in FILLER } -> Meant.NOTHING
            bare(w) in STOP -> Meant.STOP
            named(w) && w.dropWhile { it in HELLO }.size == 1 -> Meant.NAME_ONLY
            quietMs > BY_NAME_AFTER_MS && !named(w) && !urgent(text) && !(guiding && step(text) != null) -> Meant.NOT_FOR_LEAF
            else -> Meant.ASK
        }
    }

    /** Danger gets an answer without Leaf's name. */
    private fun urgent(text: String) = "000" in Care.fixed(text).orEmpty()

    /** Emergency numbers the way they're said: a voice reads "000" as "zero" and 0477 as a quantity. */
    fun numbers(text: String): String = text
        .replace(Regex("(?<![\\d.,])000\\b"), "triple zero")
        .replace(Regex("(?:\\b0477 )?\\b13 11 14\\b")) { (if (it.value.length > 8) "0 4 7 7, " else "") + "13, 11, 14" }

    /** The question itself: "Hey Leaf, how did I sleep?" is "how did I sleep?". */
    fun question(text: String): String {
        val rest = Regex("^\\s*(?:(?:hey|hi|ok|okay|hello)[\\s,]+)?(?:leaf|leif|lief)\\b[\\s,.!:]*", RegexOption.IGNORE_CASE).replaceFirst(text, "").trim()
        return rest.ifEmpty { text.trim() }
    }

    /** Whether something heard while Leaf is speaking should cut it short. */
    fun cut(text: String): Cut? {
        val w = words(text)
        val b = bare(w)
        return when {
            b in STOP -> Cut.STOP
            // In the middle of other sounds, only with the name right before it.
            w.zipWithNext().any { (a, z) -> z == "stop" && (a in NAME || a in NEARLY) } -> Cut.STOP
            b in WAIT -> Cut.WAIT
            else -> null
        }
    }

    /** The best offline language pack for [want] ("en-AU"): that one, else another kind of the same language. */
    fun pack(want: String, installed: List<String>): String? {
        fun norm(s: String) = s.replace('_', '-').lowercase()
        return installed.firstOrNull { norm(it) == norm(want) } ?: installed.firstOrNull { norm(it).substringBefore('-') == norm(want).substringBefore('-') }
    }
}

/**
 * A spoken back-and-forth: Leaf listens, answers aloud and listens again, until it's told to stop
 * or nobody has talked to it for [quietLimitMs]. The phone's side of it (microphone, Buds, model)
 * comes in from outside. Everything here ends at once when its coroutine is cancelled.
 */
class Conversation(
    private val ears: Ears,
    private val mouth: Mouth,
    private val quietLimitMs: Long,
    private val think: suspend (String) -> String,
    private val show: (Step) -> Unit,
    /** A reason to end right now, such as Leaf being paused. */
    private val blocked: () -> String? = { null },
    /** Something else Leaf has to say, such as a reminder that came due. */
    private val waiting: () -> String? = { null },
    /** Whether you're following a step-by-step guide. */
    private val guiding: () -> Boolean = { false },
    private val now: () -> Long,
) {
    sealed interface Step {
        /** [byName]: it's been quiet, so Leaf now only answers to its name. */
        data class Listening(val byName: Boolean) : Step
        data class Hearing(val words: String) : Step
        data class Thinking(val question: String) : Step
        data class Speaking(val words: String) : Step
    }

    @Volatile private var cutting: CompletableDeferred<TalkRules.Cut?>? = null

    /** Cuts the answer short and goes back to listening. */
    fun skip() { cutting?.complete(TalkRules.Cut.WAIT) }

    /** Runs until it ends, and says why, for the person to read. */
    suspend fun run(): String {
        var last = now()
        var failures = 0
        mouth.chime(yourTurn = true)
        while (true) {
            blocked()?.let { return it }
            waiting()?.let {
                if (speak(it) == TalkRules.Cut.STOP) return STOPPED
                last = now(); mouth.chime(yourTurn = true)
            }
            if (now() - last >= if (guiding()) maxOf(quietLimitMs, TalkRules.GUIDE_QUIET_MS) else quietLimitMs) {
                show(Step.Speaking(""))
                mouth.say("I'll stop listening now.")
                return "It went quiet, so I stopped listening."
            }
            show(Step.Listening(byName = now() - last > TalkRules.BY_NAME_AFTER_MS))
            val from = now()
            var began = 0L
            val heard = ears.hear { w -> if (began == 0L) began = now(); show(Step.Hearing(w)) }
            when (heard) {
                is Ear.Broken -> {
                    if (heard.lasting || ++failures >= 5) return heard.why
                    delay(500L * failures)
                }
                Ear.Quiet -> { failures = 0; if (now() - from < 1_000) delay(700) }
                is Ear.Words -> {
                    failures = 0
                    when (TalkRules.meant(heard.text, (if (began == 0L) from else began) - last, guiding())) {
                        TalkRules.Meant.STOP -> return STOPPED
                        TalkRules.Meant.NOTHING, TalkRules.Meant.NOT_FOR_LEAF -> {}
                        TalkRules.Meant.NAME_ONLY -> { last = now(); mouth.chime(yourTurn = true) }
                        TalkRules.Meant.ASK -> {
                            val q = TalkRules.question(heard.text)
                            show(Step.Thinking(q))
                            mouth.chime(yourTurn = false)
                            if (speak(think(q)) == TalkRules.Cut.STOP) return STOPPED
                            last = now()
                            mouth.chime(yourTurn = true)
                        }
                    }
                }
            }
        }
    }

    private suspend fun speak(text: String): TalkRules.Cut? {
        show(Step.Speaking(text))
        val cut = CompletableDeferred<TalkRules.Cut?>()
        cutting = cut
        return try { sayUnlessCut(ears, mouth, text, cut) } finally { cutting = null }
    }

    companion object {
        const val STOPPED = "Stopped."

        /** Says [text] while listening for "Leaf, stop". Ends when it's said, or as soon as it's cut short. */
        suspend fun sayUnlessCut(ears: Ears?, mouth: Mouth, text: String, cut: CompletableDeferred<TalkRules.Cut?> = CompletableDeferred()): TalkRules.Cut? = coroutineScope {
            fun check(w: String) { TalkRules.cut(w)?.let { cut.complete(it) } }
            val listening = launch {
                var failures = 0
                while (isActive && ears != null && failures < 5) {
                    when (val h = ears.hear(::check)) {
                        is Ear.Words -> { failures = 0; check(h.text) }
                        is Ear.Broken -> { failures++; if (h.lasting) break }
                        Ear.Quiet -> failures = 0
                    }
                    delay(200)
                }
            }
            val speaking = launch {
                try { mouth.say(text) } catch (e: CancellationException) { throw e } catch (e: Exception) { }
                cut.complete(null)
            }
            try { cut.await() } finally { speaking.cancelAndJoin(); listening.cancelAndJoin() }
        }
    }
}
