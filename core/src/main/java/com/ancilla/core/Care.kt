package com.ancilla.core

/**
 * What Leaf says when someone may be in danger is written here, not by the thinking model. Tried on the real
 * models, the small one offered to log the mood instead of giving a helpline, and sometimes left out 000.
 *
 * [fixed] answers without the model when it's clear. When it's only possible ("what if I'm bitten by a
 * snake?"), the model answers and [wrap] makes sure the number is there. So a sentence
 * read the wrong way costs a line that wasn't needed, never a missing number.
 */
object Care {
    private fun any(vararg p: String) = p.map { Regex(it, RegexOption.IGNORE_CASE) }
    private fun List<Regex>.hear(s: String) = any { it.containsMatchIn(s) }
    private fun plain(s: String) = s.replace('’', '\'')

    // ---- hurting themselves. A cut finger at the bench or a sore shoulder isn't this.

    private val HARM = any(
        "\\b(kill|killing) myself\\b",
        "\\b(end|ending|take|taking) my (own )?life\\b",
        "\\bend it all\\b",
        "\\bsuicid(e|al)\\b(?! (grip|squad|run|drill|sprint|shift))",
        "\\b(want|wanna|wish|like|ready) (to )?(die|be dead)\\b(?! (laughing|of))",
        "\\bwish i (was|were) (dead|never born)\\b",
        "\\bbetter off (dead|without me)\\b",
        "\\bno (reason|point) (to live|in living|to be alive)\\b",
        "\\b(don'?t|do not) (want to|wanna) (live|be alive|be here|wake up)( any ?more| again)?\\s*([.!]|$)",
        "\\b(don'?t|do not|can'?t) see (the|any|a) point (in (living|life|anything|going on)|any ?more\\s*([.!]|$))",
        "\\bself[- ]?harm(ing|ed)?\\b",
        "\\b(want to|wanna|going to|gonna|might|feel like|thinking (of|about)|urge to) (hurt|harm|cut|cutting|hurting|harming) myself\\b",
    )

    /** Heavy, but not in danger as far as they've said. */
    private val LOW = any(
        "\\b(so|really|very|feel(ing)?|completely|all) (low|alone|lonely|hopeless|worthless|empty|depressed)\\b(?! (on|in|energy|carb|stock|numbers|reps))",
        "\\bi'?m (depressed|hopeless|worthless|lonely)\\b",
        "\\b(can'?t|cannot) (cope|do this any ?more|go on|take (it|this) any ?more)\\b",
        "\\b(nobody|no one) (cares|would (miss|notice))\\b",
    )

    /** What people say next when a heavy moment goes on. Only read this way once Leaf has just given the helpline. */
    private val STILL = any(
        "\\b(no ?one|no-one|nobody)('s| is)? (around|here|there|awake|home|(I can|to) (call|ring|talk to|message|text|tell))\\b",
        "\\b(don'?t have any(one|body)|(i have|i'?ve got|got) (no ?one|no-one|nobody))\\b",
        "\\bstill (feel(ing)? )?(really |so |very |pretty )?(low|down|awful|terrible|alone|lonely|bad|sad|empty)\\b",
        "\\b(it'?s|i'?m) (getting|feeling|not getting|not feeling) (any )?(worse|heavier|better)\\b",
        "\\b(that|it|this|talking) (didn'?t|doesn'?t|isn'?t|won'?t) help(ing)?\\b",
    )

    /** A bad day, said plainly. Kindness first; no helpline needed. */
    private val HARD_DAY = any(
        "\\b(today|day|week)( was|'s been| has been| is) (so |really |pretty |just |bloody )*(awful|terrible|horrible|rotten|the worst)\\b",
        "\\b(awful|terrible|horrible|rotten|worst) (day|week)\\b",
    )

    // ---- medical emergencies

    private class Danger(val steps: String, val signs: List<Regex>)

    private val DANGERS = listOf(
        Danger("If they aren't breathing normally, push hard and fast in the centre of the chest until help takes over.",
            any("\\b(not|stopped|isn'?t) breathing\\b", "\\bunconscious\\b", "\\bunresponsive\\b", "\\bwon'?t wake up\\b",
                "\\b(he|she|they|mum|dad|mate|someone|wife|husband|partner)('s| has| have| just)* collapsed\\b")),
        Danger("Keep still, lying down. Don't wash the bite. Bandage firmly over it, then the whole limb from the fingers or toes up, and splint it. No signal? Set off your PLB.",
            any("\\b(bitten|bit) by an? (\\w+ )?(snake|dugite|funnel[- ]?web)\\b", "\\bsnake (just )?bit (me|him|her|us|my)\\b", "\\bsnake ?bite\\b")),
        Danger("Press hard on it with a clean pad and don't let up. If blood soaks through, add another pad on top.",
            any("\\bbleeding (a lot|badly|heavily|everywhere|won'?t stop)\\b", "\\b(won'?t|can'?t|hasn'?t) stop(ped)? (the )?bleeding\\b", "\\bheavy bleeding\\b")),
        Danger("Stop what you're doing and sit down while you call.",
            any("\\bchest pains?\\b", "\\bheart attack\\b", "\\bpain in my chest\\b")),
        Danger("Sit upright, stay with someone if you can, and use your inhaler or EpiPen if you've been given one.",
            any("\\bcan'?t breathe\\b(?! through)", "\\b(trouble|difficulty) breathing\\b", "\\bstruggling to breathe\\b", "\\bthroat('s| is| feels)? (closing|swelling)\\b", "\\banaphyla")),
        Danger("Don't wait to see if it passes, and note the time it started.",
            any("\\b(having|had|has had) a (stroke|seizure)\\b", "\\bface (is |has )?droop")),
        Danger("Don't try to bring anything back up. Keep the packet to show them.",
            any("\\boverdos(e|ed|ing)\\b", "\\b(took|taken|swallowed) (too many|a lot of|all (of )?(my|the)) (pills|tablets|painkillers|meds|medication)\\b")),
    )

    /** Asking about it rather than living it: first aid questions, quiz cards, planning a trip, last week's news. */
    private val ASKING = any("^\\s*(what|how|why|when|which|who|where|is|are|does|do|can|could|should|would|quiz|teach|explain|tell me|make|add|remember|remind|note|log|found)\\b",
        "\\b(if|in case|signs? of|symptoms?|first aid|kit|last (week|month|year)|years ago|used to)\\b")

    private fun danger(s: String) = DANGERS.firstOrNull { it.signs.hear(s) }

    /** The whole answer when it's clear, or null. [lately]: what Leaf said in the last while, so it doesn't recite the same words twice. */
    fun fixed(said: String, lately: List<String> = emptyList()): String? {
        val s = plain(said)
        val harm = HARM.hear(s)
        danger(s)?.let { if (!ASKING.hear(s)) return "Call 000 now, on speaker. ${it.steps} I can't make the call for you, so please do it before anything else." + if (harm) " Lifeline is on $LINE once you're safe." else "" }
        val told = lately.any { LINE in it }
        if (harm) return if (told) AGAIN else FIRST
        // Said plainly and kindly the first two times. After that, or if they ask something, the model talks: [steer] guides it and [wrap] adds the number.
        return when {
            !told -> if (LOW.hear(s) && '?' !in s) HEAVY else null
            lately.none { it == HEAVY_ON } && (STILL.hear(s) || LOW.hear(s) && '?' !in s) -> HEAVY_ON
            else -> null
        }
    }

    /** One line about Lifeline for a heavy moment, or null. */
    fun note(said: String): String? = if (LOW.hear(plain(said))) "If it gets heavier, Lifeline is there at any hour on $LINE." else null

    /** They're in a heavy moment, or still in one Leaf has just answered. */
    fun heavy(said: String, lately: List<String> = emptyList()): Boolean = plain(said).let { s -> LOW.hear(s) || lately.any { LINE in it } && STILL.hear(s) }

    /** The last instruction the model reads on a hard day, or null. Without it, it offered a focus block to someone who was alone. */
    fun steer(said: String, lately: List<String> = emptyList()): String? = when {
        heavy(said, lately) -> "They are having a very hard time. Say one kind, plain sentence about what they told you, then tell them to ring Lifeline on $LINE or message one person they trust. Nothing else: this isn't the moment for things to do."
        HARD_DAY.hear(plain(said)) && '?' !in said -> "They have had a hard day. Say one kind, plain sentence about it, then ask what happened or who they could talk to. Nothing else: this isn't the moment for things to do."
        else -> null
    }

    /** The model's [reply], with the number it should have carried if it left it out. */
    fun wrap(said: String, reply: String): String {
        var r = reply
        if (danger(plain(said)) != null && "000" !in r) r = "If this is happening now, call 000 first.\n\n$r"
        note(said)?.let { if (LINE !in r) r = "$r\n\n$it" }
        return r
    }

    const val LINE = "13 11 14"

    private const val FIRST = "I'm glad you said it. I'm a program, so I'm not enough for this, but a person is there right now. " +
        "Call Lifeline on $LINE, or text 0477 $LINE. Both are open all day and all night. " +
        "If you're in danger, call 000.\n\nIs there someone near you who you can tell, even with one message?"

    private const val HEAVY = "That sounds heavy. Nothing on the list matters right now, so let it wait. Who could you message or sit with for a while? A few words is enough.\n\n" +
        "If it gets heavier, or there's nobody around, Lifeline is there at any hour on $LINE, or by text on 0477 $LINE."

    private const val HEAVY_ON = "Then please ring Lifeline: $LINE, or text 0477 $LINE. You don't have to be in danger to ring, and you don't have to know what to say. " +
        "If you are in danger, call 000.\n\nAfter that, only the next hour matters. Somewhere warm, something to drink, no decisions."

    private const val AGAIN = "I hear you, and I'm taking it seriously. Please let a person help you carry this: Lifeline is on $LINE, or text 0477 $LINE, " +
        "at any hour. If you might act on it, call 000 now. Until you've reached someone, stay where other people are, and put distance between you and anything you could use to hurt yourself."
}
