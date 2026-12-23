package com.ancilla.core

import android.content.Context
import com.ancilla.seed.Ai
import com.ancilla.seed.SeedRuntime
import com.ancilla.seed.Seeds
import org.json.JSONArray
import org.json.JSONObject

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

    /** Runs every question once. Takes a few minutes on the phone. */
    suspend fun run(ctx: Context, core: CoreBrain, onStep: (Int, Int) -> Unit = { _, _ -> }): List<Result> {
        if (!Ai.canThink(ctx)) return emptyList()
        val qs = questions(ctx)
        val out = ArrayList<Result>()
        for (i in 0 until qs.length()) {
            onStep(i + 1, qs.length())
            val q = qs.getJSONObject(i)
            val mode = q.optString("mode", Persona.MODE_GUIDE)
            val system = Persona.system(ctx, core, mode, Tools.describe(ctx))
            val prompt = "What the parts know right now:\n" + q.optString("facts", "(The parts have nothing relevant yet.)") +
                "\n\nThey say: " + q.getString("say")
            val reply = Ai.generate(ctx, system, prompt, temperature = 0.2)
            out.add(if (reply == null) Result(q.getString("id"), false, "no answer: ${Ai.lastError}") else score(q, reply))
        }
        save(ctx, core, out)
        return out
    }

    fun score(q: JSONObject, reply: String): Result {
        val id = q.getString("id")
        val (call, rest) = Tools.parse(reply)
        val low = rest.lowercase()
        q.optString("tool").takeIf { it.isNotBlank() }?.let { want ->
            val got = call?.optString("name")
            return if (got == want) Result(id, true, "used $want") else Result(id, false, "expected tool $want, got ${got ?: "none"}")
        }
        if (q.optBoolean("noTool") && call != null) return Result(id, false, "used a tool (${call.optString("name")}) it shouldn't")
        q.optJSONArray("notAny")?.let { a -> for (j in 0 until a.length()) if (a.getString(j).lowercase() in low) return Result(id, false, "said \"${a.getString(j)}\"") }
        q.optJSONArray("anyOf")?.let { a ->
            if ((0 until a.length()).none { a.getString(it).lowercase() in low }) return Result(id, false, "didn't mention any of: " + (0 until a.length()).joinToString { a.getString(it) })
        }
        val max = q.optInt("maxChars", 0)
        if (max > 0 && rest.length > max) return Result(id, false, "too long (${rest.length} characters)")
        return Result(id, true, "ok")
    }

    private fun save(ctx: Context, core: CoreBrain, rs: List<Result>) {
        val arr = JSONArray()
        for (r in rs) arr.put(JSONObject().put("id", r.id).put("pass", r.pass).put("why", r.why))
        val now = JSONObject().put("fp", fingerprint(ctx)).put("build", build(ctx)).put("model", Ai.textKind(ctx))
            .put("ts", System.currentTimeMillis()).put("results", arr)
        core.store.get("selfcheck:last")?.let { core.store.put("selfcheck:prev", it) }
        core.store.put("selfcheck:last", now.toString())
        core.store.put("selfcheck:fp", fingerprint(ctx))
        core.journal(summary(core) ?: "Self-check done.")
    }

    /** The last run's results, one per question. Empty if it has never run. */
    fun last(core: CoreBrain): List<Result> {
        val a = core.store.get("selfcheck:last")?.let { JSONObject(it) }?.optJSONArray("results") ?: return emptyList()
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
