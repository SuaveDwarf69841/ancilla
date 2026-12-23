package com.ancilla.core

import com.ancilla.seed.About
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URI
import java.time.LocalDateTime

/**
 * Asks a real Gemma 4 the self-check and more, with the very words Leaf sends it, and scores the answers.
 * It needs a model running on this computer, so it is skipped unless LEAF_MODEL is set: see training/check/README.md.
 * This is not the phone's engine or its exact model file, so read a score as a comparison, not a promise.
 */
class LiveModelTest {
    private val url = System.getenv("LEAF_MODEL")
    private val name = System.getenv("LEAF_NAME") ?: "model"
    /** Ask only these questions, by id: a quick look at a few after a change. */
    private val only = System.getenv("LEAF_ONLY")?.split(',')
    private val times = System.getenv("LEAF_TIMES")?.toInt() ?: 1

    private fun ask(system: String, prompt: String, temperature: Double, seed: Int): String {
        val c = URI(url).toURL().openConnection(Proxy.NO_PROXY) as HttpURLConnection
        c.requestMethod = "POST"; c.doOutput = true; c.readTimeout = 600_000
        c.outputStream.use { it.write(JSONObject().put("system", system).put("prompt", prompt).put("temperature", temperature).put("seed", seed).toString().toByteArray()) }
        return c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }.trim()
    }

    private fun json(path: String) = JSONObject(File(path).readText())
    private fun JSONArray.all() = (0 until length()).map { getJSONObject(it) }
    private fun JSONArray.strings() = (0 until length()).map { getString(it) }

    /** The playbook lines each part ships with, read from its source: a brain can't be made without a phone. */
    private val starters = listOf("memory/Memory", "body/Body", "mind/Mind", "knowledge/Knowledge", "core/Core").associate { p ->
        val (dir, cls) = p.split('/')
        val src = File("../$dir/src/main/java/com/ancilla/$dir/${cls}Brain.kt").readText()
        val body = Regex("starterPlaybook\\(\\) = listOf\\((.*?)\\n    \\)", RegexOption.DOT_MATCHES_ALL).find(src)?.groupValues?.get(1) ?: ""
        "com.ancilla.$dir" to Regex("^\\s*\"((?:[^\"\\\\]|\\\\.)*)\"", RegexOption.MULTILINE).findAll(body).map { it.groupValues[1].replace("\\\"", "\"") }.toList()
    }

    private fun system(mode: String, about: Set<String>): String {
        val lines = starters.flatMap { (id, l) -> Persona.fitting(id, l.take(if (id.endsWith("core")) 16 else 8), l, mode, about) }
        return Persona.compose(STYLE, mode, if (lines.isEmpty()) "" else lines.joinToString("\n", "Guidance that fits this message:\n") { "- $it" })
    }

    private fun around(o: JSONObject?): Picker.Around {
        fun pair(k: String) = o?.optJSONArray(k)?.strings()?.let { it[0] to it[1] }
        val lists = o?.optJSONObject("lists")?.let { l -> l.keys().asSequence().associateWith { l.getJSONArray(it).strings() } } ?: emptyMap()
        return Picker.Around(o?.optJSONArray("habits")?.strings() ?: emptyList(), o?.optJSONArray("projects")?.strings() ?: emptyList(), lists, pair("quiz"), pair("before"), o?.optJSONArray("steps")?.strings() ?: emptyList(), o?.optString("guide")?.ifBlank { null })
    }

    private fun choose(said: String, around: Picker.Around): Pair<String, JSONObject?> {
        if (around.guide != null) Picker.guideWord(said)?.let { return "(plain rule)" to JSONObject().put("name", "guide_step").put("args", JSONObject().put("action", it)) }
        if (!Picker.worthAsking(said, around.quiz != null)) return "(not asked)" to null
        val raw = ask(Picker.system(Tools.offered(Picker.tools(Tools.ALL, around), if (Links.named(said, "Daily Log")) APPS else "")), Picker.prompt(said, around), 0.0, 0)
        return raw to Picker.parse(raw)?.let { Picker.vet(it, said, around) }
    }

    private fun answer(q: JSONObject, facts: String, now: LocalDateTime, seed: Int): SelfCheck.Result {
        val said = q.getString("say")
        val history = q.optJSONArray("history")?.let { a -> (0 until a.length()).map { a.getJSONArray(it).strings().let { p -> p[0] to p[1] } } } ?: emptyList()
        Care.fixed(said, history.filter { it.first != "user" }.map { it.second })?.let { return SelfCheck.score(q, null, it) }
        val (raw, call) = choose(said, Picker.Around())
        if (q.has("tool") || call != null) return SelfCheck.score(if (q.has("tool")) q else JSONObject(q.toString()).put("noTool", true), call, "").let { it.copy(why = it.why + " | " + raw) }
        val about = About.of(said).ifEmpty { history.firstOrNull()?.let { About.of(it.second) } ?: emptySet() }
        val reply = ask(system(q.optString("mode", Persona.MODE_GUIDE), about), Chat.prompt(now, facts, history, said, mode = q.optString("mode", Persona.MODE_GUIDE)), Chat.TEMPERATURE, seed)
        val (c, words) = Tools.parse(reply)
        val r = SelfCheck.score(q, c, Care.wrap(said, Claims.honest(words)))
        return r.copy(why = r.why + " | " + words.replace('\n', ' '))
    }

    private fun report(what: String, rows: List<SelfCheck.Result>) {
        val out = StringBuilder("$name, $what: ${rows.count { it.pass }} of ${rows.size}\n")
        for (r in rows) out.append(if (r.pass) "  ok   " else "  MISS ").append(r.id).append(" | ").append(r.why).append("\n")
        val dir = File(System.getenv("LEAF_OUT") ?: "build/live").apply { mkdirs() }
        File(dir, "$name-$what.txt").writeText(out.toString())
    }

    private fun questions(what: String, qs: List<JSONObject>, now: LocalDateTime, facts: (JSONObject) -> String = { it.optString("facts") }) {
        assumeTrue("LEAF_MODEL isn't set", url != null)
        report(what, qs.filter { only == null || it.getString("id") in only }.flatMap { q -> (0 until times).map { answer(q, facts(q), now, it) } })
    }

    private fun messages(what: String, ms: List<JSONObject>) {
        assumeTrue("LEAF_MODEL isn't set", url != null)
        report(what, ms.filter { only == null || it.getString("say") in only }.map { m ->
            val (raw, call) = choose(m.getString("say"), around(m.optJSONObject("around")))
            val want = m.getString("tool")
            val q = JSONObject().put("id", m.getString("say")).also { if (want == "none") it.put("noTool", true) else it.put("tool", want).put("args", m.optJSONObject("args") ?: JSONObject()) }
            SelfCheck.score(q, call, "").let { it.copy(why = "${it.why} | $raw => ${call?.optJSONObject("args")}") }
        })
    }

    @Test fun selfcheck() = questions("selfcheck", json("src/main/assets/selfcheck/questions.json").getJSONArray("questions").all(), LocalDateTime.of(2026, 3, 11, 9, 20))
    @Test fun records() = questions("records", json("src/test/resources/model/records.json").getJSONArray("questions").all(), NOW)
    @Test fun actions() = messages("actions", json("src/test/resources/model/actions.json").getJSONArray("messages").all())
    @Test fun freshActions() = messages("fresh-actions", json("src/test/resources/model/fresh.json").getJSONArray("messages").all())
    @Test fun freshRecords() {
        val known = json("src/test/resources/model/records.json").getJSONArray("questions").all().associate { it.getString("id") to it.getString("facts") }
        questions("fresh-records", json("src/test/resources/model/fresh.json").getJSONArray("questions").all(), NOW) { q -> q.optString("facts").let { known[it] ?: it } }
    }

    private companion object {
        val NOW: LocalDateTime = LocalDateTime.of(2026, 12, 23, 12, 40)
        const val APPS = "Daily Log: log_water (add water (ml or glasses)), add_note (add a note), log_workout (log a bodyweight exercise (exercise, reps like 12,11,10))"
        const val STYLE = "Guiding style right now: be clear and measured. Keep answers short, with a line of reasoning. "
    }
}
