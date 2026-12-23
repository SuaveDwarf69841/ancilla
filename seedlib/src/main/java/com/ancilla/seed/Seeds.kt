package com.ancilla.seed

/**
 * The five parts of Leaf. They all live inside one app; these strings are just their names
 * on the in-app message line. This list is part of the locked core: a part can only ever
 * talk to these.
 */
object Seeds {
    const val CORE = "com.ancilla.core"
    const val MEMORY = "com.ancilla.memory"
    const val BODY = "com.ancilla.body"
    const val MIND = "com.ancilla.mind"
    const val KNOWLEDGE = "com.ancilla.knowledge"

    val ALL = listOf(CORE, MEMORY, BODY, MIND, KNOWLEDGE)

    /** Order in which the background tick runs the parts: Core last, so it sees fresh news. */
    val TICK_ORDER = listOf(MEMORY, BODY, MIND, KNOWLEDGE, CORE)

    fun name(pkg: String): String = when (pkg) {
        CORE -> "Core"
        MEMORY -> "Memory"
        BODY -> "Body"
        MIND -> "Mind"
        KNOWLEDGE -> "Knowledge"
        else -> pkg
    }

    /** Short lowercase name, used for file names. */
    fun short(id: String): String = name(id).lowercase()
}

/** Message types spoken between seeds. */
object Msg {
    const val WAKE = "wake"           // Core -> any: start growing
    const val HEARTBEAT = "heartbeat" // any -> Core: I'm alive, here is my state
    const val STATUS = "status"       // ask a seed for its state (fitness, version, summary)
    const val JOURNAL = "journal"     // ask a seed for its journal entries
    const val QUERY = "query"         // ask Memory / Knowledge for information
    const val RESULT = "result"       // a reply to any request
    const val STORE = "store"         // any -> Memory: remember this
    const val METRIC = "metric"       // Body -> Mind: daily body metrics
    const val INSIGHT = "insight"     // any -> Core: something worth telling the person
    const val PROPOSAL = "proposal"   // any -> Core: I suggest changing / growing a seed
    const val APPLY = "apply"         // Core -> seed: apply an approved change
    const val ROLLBACK = "rollback"   // Core -> seed: undo a change that made things worse
    const val RESET = "reset"         // Core -> seed: return to the original seed
    const val VERDICT = "verdict"     // Core -> proposer: what happened to your proposal
    const val ACT = "act"             // Core -> part: carry out one of your tools (already approved)
    const val BRIEF = "brief"         // Core -> part: one or two lines for a briefing or review
    const val OFFER = "offer"         // Mind -> part: anything small worth doing right now?
    const val AWARD = "award"         // part -> Core: you did a real, checked thing; add stat points
}
