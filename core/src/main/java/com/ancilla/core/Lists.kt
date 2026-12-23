package com.ancilla.core

import com.ancilla.seed.SeedStore
import org.json.JSONArray
import org.json.JSONObject

/**
 * Simple lists kept by chat: "add sandpaper and 600 grit to the workshop list", "what's on the shopping list?",
 * "got the milk". Ticking an item off moves it to the list's recent ticks, so it can be put back.
 */
object Lists {
    private const val KEY = "lists"
    private const val MAX_ITEMS = 60
    const val DEFAULT = "shopping"

    data class Entry(val item: String, val ticked: Boolean)

    fun name(raw: String): String = raw.lowercase().trim()
        .removePrefix("the ").removePrefix("my ").removeSuffix(" list").trim().ifBlank { DEFAULT }

    /** Splits "sandpaper, 600 grit and flux" into three items. */
    fun split(items: String): List<String> = items.split(Regex(",|;|\\band\\b|\\n"))
        .map { it.trim().trimEnd('.').trim() }.filter { it.isNotBlank() }.map { it.take(80) }

    /** Pure list logic, so it can be tested: returns the new state of one list and what changed. */
    fun add(cur: List<Entry>, items: List<String>): Pair<List<Entry>, List<String>> {
        val have = cur.filter { !it.ticked }.map { it.item.lowercase() }.toSet()
        val fresh = items.filter { it.lowercase() !in have }.distinctBy { it.lowercase() }
        val kept = cur.filter { e -> !(e.ticked && fresh.any { it.equals(e.item, true) }) }
        return (kept + fresh.map { Entry(it, false) }).takeLast(MAX_ITEMS) to fresh
    }

    fun tick(cur: List<Entry>, said: String): Pair<List<Entry>, String?> {
        val s = said.lowercase().trim().removePrefix("the ").removePrefix("some ")
        val open = cur.filter { !it.ticked }
        val hit = open.firstOrNull { it.item.lowercase() == s }
            ?: open.filter { it.item.lowercase().contains(s) || s.contains(it.item.lowercase()) }.minByOrNull { it.item.length }
            ?: return cur to null
        return cur.map { if (it === hit) it.copy(ticked = true) else it }.let { l -> l.filter { !it.ticked } + l.filter { it.ticked }.takeLast(10) } to hit.item
    }

    private fun load(store: SeedStore): JSONObject = try { JSONObject(store.get(KEY) ?: "{}") } catch (e: Exception) { JSONObject() }

    fun entries(store: SeedStore, list: String): List<Entry> {
        val a = load(store).optJSONArray(list) ?: return emptyList()
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { Entry(it.optString("i"), it.optBoolean("t")) }
    }

    private fun save(store: SeedStore, list: String, es: List<Entry>) {
        val o = load(store)
        o.put(list, JSONArray(es.map { JSONObject().put("i", it.item).put("t", it.ticked) }))
        store.put(KEY, o.toString())
    }

    fun names(store: SeedStore): List<String> = load(store).keys().asSequence().toList().sorted()

    fun addItems(store: SeedStore, rawList: String, items: String): String {
        val list = name(rawList)
        val wanted = split(items)
        if (wanted.isEmpty()) return "What should go on the $list list?"
        val (next, fresh) = add(entries(store, list), wanted)
        save(store, list, next)
        val open = next.count { !it.ticked }
        return if (fresh.isEmpty()) "That's already on the $list list."
        else "Added ${fresh.joinToString(", ")} to the $list list ($open item${if (open == 1) "" else "s"})."
    }

    /** Adds exactly what was typed, commas and all, or puts a ticked item back. */
    fun addOne(store: SeedStore, list: String, item: String) = save(store, list, add(entries(store, list), listOf(item.trim().take(80))).first)

    fun remove(store: SeedStore, list: String) { val o = load(store); o.remove(list); store.put(KEY, o.toString()) }

    fun tickItem(store: SeedStore, rawList: String, item: String): String {
        val list = name(rawList)
        val (next, hit) = tick(entries(store, list), item)
        if (hit == null) return "I can't find \"$item\" on the $list list."
        save(store, list, next)
        val left = next.count { !it.ticked }
        return "Ticked off $hit. " + if (left == 0) "The $list list is clear." else "$left left on the $list list."
    }

    fun show(store: SeedStore, rawList: String): String {
        val list = name(rawList)
        val open = entries(store, list).filter { !it.ticked }.map { it.item }
        if (open.isEmpty()) {
            val others = names(store).filter { n -> n != list && entries(store, n).any { !it.ticked } }
            return "The $list list is empty." + if (others.isNotEmpty()) " You also have: ${others.joinToString(", ")}." else ""
        }
        return "On the $list list: ${open.joinToString(", ")}."
    }

    /** For chat context: open lists in one line each. */
    fun facts(store: SeedStore): String = names(store).mapNotNull { n ->
        entries(store, n).filter { !it.ticked }.map { it.item }.takeIf { it.isNotEmpty() }?.let { "- List '$n': ${it.take(15).joinToString(", ")}" }
    }.joinToString("\n")
}
