package com.ancilla.knowledge

import android.content.Context

/** Starter knowledge and study decks bundled inside the app. Nothing is downloaded. */
object Packs {
    /** Which deck asks about which starter guide. */
    private val DECK = mapOf(
        "Bush first aid" to "Bush first aid",
        "Calisthenics" to "Calisthenics",
        "Cutting cabochons" to "Cabochons",
        "KJV verses for strength and work" to "KJV verses",
        "Rocks and gems (WA)" to "Rocks and gems",
        "Sleep" to "Sleep",
        "Small business in Australia" to "Small business",
        "Workshop and silversmithing" to "Silversmithing",
    )

    fun packs(ctx: Context): List<String> =
        (ctx.assets.list("packs") ?: emptyArray()).filter { it.endsWith(".txt") }.map { it.removeSuffix(".txt") }.sorted()

    fun decks(ctx: Context): List<String> =
        (ctx.assets.list("decks") ?: emptyArray()).filter { it.endsWith(".tsv") }.map { it.removeSuffix(".tsv") }.sorted()

    fun text(ctx: Context, pack: String): String? =
        if (pack !in DECK) null else ctx.assets.open("packs/$pack.txt").bufferedReader().use { it.readText() }

    /** One card a line: question, answer, and the heading of the guide it comes from. */
    fun parse(lines: Sequence<String>): List<Ask> = lines.mapNotNull { l ->
        val p = l.split('\t')
        if (p.size < 2 || p[0].isBlank() || p[1].isBlank()) null else Ask(p[0].trim(), p[1].trim(), p.getOrElse(2) { "" }.trim())
    }.toList()

    fun deck(ctx: Context, name: String): List<Ask> = ctx.assets.open("decks/$name.tsv").bufferedReader().useLines { parse(it) }

    /** The questions written for a starter guide, and the topic their cards go under. Null for your own files. */
    fun asks(ctx: Context, guide: String): Pair<String, List<Ask>>? = DECK[guide]?.let { it to deck(ctx, it) }

    fun guideOf(deck: String): String? = DECK.entries.firstOrNull { it.value == deck }?.key

    fun addPack(ctx: Context, kb: KnowledgeBrain, name: String): String {
        if (kb.hasDoc(name)) return "'$name' is already in the library."
        return kb.importText(name, ctx.assets.open("packs/$name.txt").bufferedReader().use { it.readText() })
    }

    /** Adds the deck's cards, skipping any question already in the deck list. */
    fun addDeck(ctx: Context, kb: KnowledgeBrain, name: String): String {
        val have = kb.tutor.all(5000).map { it.front }.toSet()
        val guide = guideOf(name).orEmpty()
        val more = deck(ctx, name).filter { it.front !in have }
        for (a in more) kb.tutor.add(a.front, a.back, name, if (guide.isEmpty()) "" else Source(guide, a.section).toString())
        return if (more.isEmpty()) "'$name' cards are already in your deck." else "Added ${more.size} cards from '$name'. They start coming up tomorrow."
    }

    /** Cards added before Leaf noted where each one comes from: match them to their guide, once. */
    fun linkOld(ctx: Context, kb: KnowledgeBrain) {
        if (kb.store.get("cards:linked") != null) return
        val old = kb.tutor.all(5000).filter { it.source.isBlank() }.associateBy { it.front }
        if (old.isNotEmpty()) for (d in decks(ctx)) {
            val guide = guideOf(d) ?: continue
            for (a in deck(ctx, d)) old[a.front]?.let { kb.tutor.setSource(it.id, Source(guide, a.section).toString()) }
        }
        kb.store.put("cards:linked", "1")
    }
}
