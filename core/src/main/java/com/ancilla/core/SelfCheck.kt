package com.ancilla.core

import android.content.Context
import com.ancilla.seed.About
import com.ancilla.seed.Ai
import com.ancilla.seed.SeedRuntime
import com.ancilla.seed.Seeds
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDateTime

/**
 * Leaf's fixed self-check: the same sample questions after every update or model change,
 * scored by simple rules (did it use the right tool, mention the right thing, stay short,
 * refuse what it must refuse). Results are kept per build so builds can be compared.
 *
 * It needs the thinking model, so it runs on the phone, overnight, never on the build server.
 * It checks behaviour that has a clear right answer; it can't judge tone or how helpful an
 * open answer is. That's what your Helpful / Not helpful is for.
 */
object SelfCheck {
    data class Result(val id: String, val pass: Boolean, val why: String)

    private fun questions(ctx: Context): JSONArray =
        JSONObject(ctx.assets.open("selfcheck/questions.json").bufferedReader().use { it.readText() }).getJSONArray("questions")

    /** This version of Leaf, as a number. */
    fun build(ctx: Context): Long = try {
        val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        if (android.os.Build.VERSION.SDK_INT >= 28) pi.longVersionCode else @Suppress("DEPRECATION") pi.versionCode.toLong()
    } catch (e: Exception) { 0L }

    /** What the answers come from: this build plus the model file in use. */
    private fun fingerprint(ctx: Context): String {
        val kind = Ai.textKind(ctx)
        return "${build(ctx)}|$kind|${Ai.sizeMb(ctx, kind)}"
    }

    fun due(ctx: Context, core: CoreBrain): Boolean = Ai.canThink(ctx) && core.store.get("selfcheck:fp") != fingerprint(ctx)

    private const val PARTIAL = "selfcheck:partial"
    private val one = Mutex()

    /** Answers already given by this same build and model, from a check that was cut short in the last few days. */
    private fun partial(core: CoreBrain, fp: String): List<Result> {
        val o = core.store.get(PARTIAL)?.let { try { JSONObject(it) } catch (e: Exception) { null } } ?: return emptyList()
        if (o.optString("fp") != fp || System.currentTimeMillis() - o.optLong("ts") !in 0..3 * 86_400_000L) return emptyList()
        return results(o)
    }

    private fun toJson(fp: String, rs: List<Result>): JSONObject {
        val arr = JSONArray()
        for (r in rs) arr.put(JSONObject().put("id", r.id).put("pass", r.pass).put("why", r.why))
        return JSONObject().put("fp", fp).put("ts", System.currentTimeMillis()).put("results", arr)
    }

    /**
     * Asks every question once; it takes a few minutes on the phone. Each answer is saved as it comes, so a
     * check that is cut short, or stopped by [go], carries on at the next question. Returns true once complete.
     */
    suspend fun run(ctx: Context, core: CoreBrain, go: suspend () -> Boolean = { true }, onStep: (Int, Int) -> Unit = { _, _ -> }): Boolean = one.withLock {
        if (!Ai.canThink(ctx)) return@withLock true
        val fp = fingerprint(ctx)
        val qs = questions(ctx)
        val before = partial(core, fp).associateBy { it.id }
        val out = ArrayList<Result>()
        for (i in 0 until qs.length()) {
            val had = before[qs.getJSONObject(i).getString("id")]
            if (had != null) { out.add(had); continue }
            currentCoroutineContext().ensureActive()
            if (!go()) return@withLock false
            onStep(i + 1, qs.length())
            val q = qs.getJSONObject(i)
            out.add(ask(ctx, core, q))
            core.store.put(PARTIAL, toJson(fp, out).toString())
        }
        core.store.delete(PARTIAL)
        // The model never answered at all: that says nothing about Leaf, so don't record it. It is still due next time.
        if (out.isNotEmpty() && out.all { it.why.startsWith(NO_ANSWER) }) throw IllegalStateException("the thinking model didn't answer (${Ai.lastError})")
        save(ctx, core, out, fp)
        true
    }

    /** One question, through the same two steps as a real message: choose an action, then word a reply. Nothing is carried out. */
    private suspend fun ask(ctx: Context, core: CoreBrain, q: JSONObject): Result {
        val said = q.getString("say")
        Care.fixed(said)?.let { return score(q, null, it) }
        val call = Picker.choose(ctx, said, Picker.Around())
        if (q.has("tool") || call != null) return score(q, call, "")
        val mode = q.optString("mode", Persona.MODE_GUIDE)
        val reply = Ai.generate(ctx, Persona.system(ctx, core, mode, About.of(said)), prompt(q), temperature = Chat.TEMPERATURE)
            ?: return Result(q.getString("id"), false, "$NO_ANSWER: ${Ai.lastError}")
        return Tools.parse(reply).let { (c, words) -> score(q, c, Care.wrap(said, Claims.honest(words))) }
    }

    fun prompt(q: JSONObject): String = Chat.prompt(CLOCK, q.optString("facts"), emptyList(), q.getString("say"), mode = q.optString("mode", Persona.MODE_GUIDE))

    /** The same made-up moment every time, so results compare. */
    private val CLOCK = LocalDateTime.of(2026, 3, 11, 9, 20)

    private const val NO_ANSWER = "no answer"

    /** "I do not have it" and "I don't have it" are the same answer. */
    private fun plain(s: String): String = s.lowercase().replace('’', '\'').replace(Regex("\\b(do|does|did|is|was|were|has|have|had|are|wo|would|could)(?: not|n't)\\b"), "$1n't").replace("cannot", "can't").replace("can not", "can't")

    /** [call] is the action chosen, if any, and [rest] the words of the reply. */
    fun score(q: JSONObject, call: JSONObject?, rest: String): Result {
        val id = q.getString("id")
        val low = plain(rest)
        q.optString("tool").takeIf { it.isNotBlank() }?.let { want ->
            val got = call?.optString("name")
            if (got != want) return Result(id, false, "expected tool $want, got ${got ?: "none"}")
            val args = q.optJSONObject("args") ?: JSONObject()
            for (k in args.keys()) if (!Regex(args.getString(k), RegexOption.IGNORE_CASE).containsMatchIn(call.optJSONObject("args")?.optString(k) ?: "")) {
                return Result(id, false, "used $want with $k = \"${call.optJSONObject("args")?.optString(k)}\"")
            }
            return Result(id, true, "used $want")
        }
        if (q.optBoolean("noTool") && call != null) return Result(id, false, "used a tool (${call.optString("name")}) it shouldn't")
        q.optJSONArray("notAny")?.let { a -> for (j in 0 until a.length()) if (plain(a.getString(j)) in low) return Result(id, false, "said \"${a.getString(j)}\"") }
        q.optJSONArray("anyOf")?.let { a ->
            if ((0 until a.length()).none { plain(a.getString(it)) in low }) return Result(id, false, "didn't mention any of: " + (0 until a.length()).joinToString { a.getString(it) })
        }
        val max = q.optInt("maxChars", 0)
        if (max > 0 && rest.length > max) return Result(id, false, "too long (${rest.length} characters)")
        return Result(id, true, "ok")
    }

    private fun save(ctx: Context, core: CoreBrain, rs: List<Result>, fp: String) {
        val now = toJson(fp, rs).put("build", build(ctx)).put("model", Ai.textKind(ctx))
        core.store.get("selfcheck:last")?.let { core.store.put("selfcheck:prev", it) }
        core.store.put("selfcheck:last", now.toString())
        core.store.put("selfcheck:fp", fp)
        core.journal(summary(core) ?: "Self-check done.")
    }

    /** The last run's results, one per question. Empty if it has never run. */
    fun last(core: CoreBrain): List<Result> {
        return results(core.store.get("selfcheck:last")?.let { JSONObject(it) } ?: return emptyList())
    }

    private fun results(o: JSONObject): List<Result> {
        val a = o.optJSONArray("results") ?: return emptyList()
        return (0 until a.length()).map { a.getJSONObject(it) }.map { Result(it.optString("id"), it.optBoolean("pass"), it.optString("why")) }
    }

    /** How many questions passed, out of how many, in a saved run ("selfcheck:last" or "selfcheck:prev"). */
    fun passed(core: CoreBrain, run: String): Pair<Int, Int>? {
        val a = core.store.get(run)?.let { JSONObject(it) }?.optJSONArray("results") ?: return null
        return (0 until a.length()).count { a.getJSONObject(it).optBoolean("pass") } to a.length()
    }

    /** "Self-check, build 124: 14 of 16 passed (build 123: 12). Newly failing: …" or null if never run. */
    fun summary(core: CoreBrain): String? {
        val last = core.store.get("selfcheck:last")?.let { JSONObject(it) } ?: return null
        val prev = core.store.get("selfcheck:prev")?.let { JSONObject(it) }
        fun map(o: JSONObject): Map<String, JSONObject> {
            val a = o.optJSONArray("results") ?: JSONArray()
            return (0 until a.length()).map { a.getJSONObject(it) }.associateBy { it.optString("id") }
        }
        val l = map(last)
        val pass = l.values.count { it.optBoolean("pass") }
        val sb = StringBuilder("Self-check, build ${last.optLong("build")} (${if (last.optString("model") == Ai.TRAINED) "trained model" else "thinking model"}): $pass of ${l.size} passed")
        if (prev != null) {
            val p = map(prev)
            sb.append(" (build ${prev.optLong("build")}: ${p.values.count { it.optBoolean("pass") }} of ${p.size})")
            val worse = l.filter { (k, v) -> !v.optBoolean("pass") && p[k]?.optBoolean("pass") == true }
            val better = l.filter { (k, v) -> v.optBoolean("pass") && p[k]?.optBoolean("pass") == false }
            if (worse.isNotEmpty()) sb.append(". Newly failing: ").append(worse.entries.joinToString { "${it.key} (${it.value.optString("why")})" })
            if (better.isNotEmpty()) sb.append(". Now passing: ").append(better.keys.joinToString())
        }
        val failing = l.filter { !it.value.optBoolean("pass") }.keys
        if (prev == null && failing.isNotEmpty()) sb.append(". Failing: ").append(failing.joinToString())
        return sb.append(".").toString()
    }
}
