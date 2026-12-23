package com.ancilla.knowledge

import android.content.Context

/** Starter knowledge and study decks bundled inside the app. Nothing is downloaded. */
object Packs {
    fun packs(ctx: Context): List<String> =
        (ctx.assets.list("packs") ?: emptyArray()).filter { it.endsWith(".txt") }.map { it.removeSuffix(".txt") }.sorted()

    fun decks(ctx: Context): List<String> =
        (ctx.assets.list("decks") ?: emptyArray()).filter { it.endsWith(".tsv") }.map { it.removeSuffix(".tsv") }.sorted()

    fun addPack(ctx: Context, kb: KnowledgeBrain, name: String): String {
        if (kb.hasDoc(name)) return "'$name' is already in the library."
        val text = ctx.assets.open("packs/$name.txt").bufferedReader().use { it.readText() }
        return kb.importText(name, text)
    }

    /** Adds the deck's cards, skipping any question already in the deck list. */
    fun addDeck(ctx: Context, kb: KnowledgeBrain, name: String): String {
        val have = kb.tutor.all(5000).map { it.front }.toSet()
        var n = 0
        ctx.assets.open("decks/$name.tsv").bufferedReader().useLines { lines ->
            for (l in lines) {
                val parts = l.split('\t', limit = 2)
                if (parts.size < 2 || parts[0].isBlank() || parts[0] in have) continue
                kb.tutor.add(parts[0].trim(), parts[1].trim(), name); n++
            }
        }
        return if (n == 0) "'$name' cards are already in your deck." else "Added $n cards from '$name'. They start coming up tomorrow."
    }
}
