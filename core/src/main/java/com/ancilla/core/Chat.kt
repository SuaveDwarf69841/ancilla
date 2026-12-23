package com.ancilla.core

import android.content.Context
import com.ancilla.seed.Ai
import com.ancilla.seed.Bus
import com.ancilla.seed.Msg
import com.ancilla.seed.SeedRuntime
import com.ancilla.seed.Seeds
import com.ancilla.seed.Text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONObject

object Chat {

    data class Reply(val id: Long, val text: String, val toolResult: String?)

    /** What the parts know that bears on this question. */
    suspend fun gather(ctx: Context, question: String): String {
        val core = SeedRuntime.brain(ctx, Seeds.CORE) as CoreBrain
        val k = core.g("contextNodes").toInt()
        val kp = core.g("knowledgePassages").toInt()
        val c = core.ctx
        // "And when was that?" needs what they said just before.
        val before = core.db.recent("chat", 2).lastOrNull { it.second == "user" }?.takeIf { System.currentTimeMillis() - it.first < 30 * 60_000 }?.third ?: ""
        val (mem, kn, body, mind) = coroutineScope {
            val m = async { Bus.request(c, Seeds.MEMORY, Msg.QUERY, JSONObject().put("text", question).put("before", before).put("k", k), 8_000) }
            val n = async { Bus.request(c, Seeds.KNOWLEDGE, Msg.QUERY, JSONObject().put("text", question).put("k", kp), 8_000) }
            val b = async { Bus.request(c, Seeds.BODY, Msg.STATUS, JSONObject(), 6_000) }
            val d = async { Bus.request(c, Seeds.MIND, Msg.STATUS, JSONObject(), 6_000) }
            listOf(m.await(), n.await(), b.await(), d.await())
        }
        val sb = StringBuilder()
        body?.optString("summary")?.takeIf { it.isNotBlank() }?.let { sb.append("Body: ").append(it).append("\n") }
        mind?.optString("summary")?.takeIf { it.isNotBlank() }?.let { sb.append("Mind: ").append(it).append("\n") }
        People.mentioned(ctx, question).takeIf { it.isNotBlank() }?.let { sb.append("People you asked about (from Workshop):\n").append(it) }
        Connect.forQuestion(ctx, question).takeIf { it.isNotBlank() }?.let { sb.append(it) }
        val goals = core.db.goals().take(6)
        if (goals.isNotEmpty()) sb.append("Open goals and steps: ").append(goals.joinToString("; ") { "${it.title} (${it.level})" }).append("\n")
        if (Regex("(?i)\\blists?\\b|\\bgot (the|some)\\b|\\bbuy\\b|\\bshopping\\b").containsMatchIn(question))
            Lists.facts(core.store).takeIf { it.isNotBlank() }?.let { sb.append("Their lists:\n").append(it).append("\n") }
        mem?.optJSONArray("results")?.let { arr ->
            val today = java.time.LocalDate.now()
            val about = mem.optString("askedAbout")
            if (arr.length() > 0) sb.append(when {
                mem.optBoolean("newestFirst") -> "Related memories, newest first (today is $today):\n"
                about.isNotBlank() -> "Related memories (today is $today; they asked about $about, so check each date):\n"
                else -> "Related memories:\n"
            })
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                sb.append("- [").append(o.optString("kind")).append(", ").append(Text.stamp(o.optLong("created"))).append("] ")
                    .append(Text.clip(o.optString("text").replace('\n', ' '), 280)).append("\n")
            }
        }
        kn?.optString("guide")?.takeIf { it.isNotBlank() }?.let {
            sb.append("They're following a step-by-step guide, now at ").append(it)
                .append(". If they say next, back or repeat (or that they've done it), use guide_step.\n")
        }
        kn?.optJSONObject("quiz")?.let { q ->
            sb.append("A review question is waiting for their answer: \"").append(q.optString("front"))
                .append("\" Correct answer: \"").append(Text.clip(q.optString("back"), 300))
                .append("\". If they've answered, judge it and use grade_card (right, close or wrong).\n")
        }
        kn?.optJSONArray("results")?.let { arr ->
            if (arr.length() > 0) sb.append("From their library:\n")
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                sb.append("- ").append(o.optString("title")).append(": ").append(Text.clip(o.optString("text").replace('\n', ' '), 600)).append("\n")
            }
        }
        return Text.clip(sb.toString().trim(), 3500).ifBlank { "(The parts have nothing relevant yet.)" }
    }

    /**
     * Ask Leaf something. Uses the parts' knowledge, the current mode, and (if needed) one tool.
     * [onText] gets the words so far while they're being written; it isn't called on the main thread.
     * [aloud] is for an answer they'll hear, not read.
     */
    suspend fun answer(ctx: Context, question: String, mode: String = Persona.MODE_GUIDE, imagePath: String? = null, aloud: Boolean = false, onText: ((String) -> Unit)? = null): Reply {
        val core = SeedRuntime.brain(ctx, Seeds.CORE) as CoreBrain
        // Danger is answered in fixed words, and not sent to Memory, where it could come up again on some ordinary day.
        val said = core.db.recent("chat", 6).filter { it.second != "user" && System.currentTimeMillis() - it.first < 2 * 3_600_000L }.map { it.third }
        Care.fixed(question, said)?.let {
            core.db.add("chat", "user", question)
            return Reply(core.db.add("chat", "leaf", it), it, null)
        }
        val known = gather(ctx, question)
        val history = core.db.recent("chat", 6).joinToString("\n") { (_, role, text) ->
            (if (role == "user") "Them: " else "Leaf: ") + Text.clip(text.replace('\n', ' '), 300)
        }
        val system = Persona.system(ctx, core, mode, Tools.describe(ctx))
        val prompt = buildString {
            append("What the parts know right now:\n").append(known).append("\n\n")
            if (history.isNotBlank()) append("Recent conversation:\n").append(history).append("\n\n")
            append("They say: ").append(question.trim())
            if (aloud) append("\n\n(They are listening, not reading. Answer in one to three short spoken sentences, with no lists or headings.)")
        }

        val show = onText?.let { f -> { s: String -> Tools.visible(s).let { if (it.isNotEmpty()) f(it) } } }
        var toolResult: String? = null
        val answered = withContext(Dispatchers.Default) {
            if (!Ai.canThink(ctx)) {
                "No thinking model is loaded yet, so here is what the parts found:\n\n$known"
            } else {
                val first = Ai.generate(ctx, system, prompt, imagePath, keepIf = { Tools.parse(it).first != null }, onText = show)
                if (first == null) {
                    "The model couldn't answer (${Ai.lastError ?: "unknown error"}). Here is what the parts found:\n\n$known"
                } else {
                    val (call, rest) = Tools.parse(first)
                    if (call == null) rest.ifBlank { "The model finished without saying anything. Here is what the parts found:\n\n$known" } else {
                        toolResult = Tools.handle(ctx, call)
                        val told = "You used the tool ${call.optString("name")}. Result: $toolResult\nNow reply to them in one or two sentences. Do not use another tool."
                        // Carrying on in the same exchange saves reading the whole question again.
                        val follow = Ai.followUp(told, show) ?: Ai.generate(ctx, system, "$prompt\n\n$told", temperature = 0.5, onText = show)
                        (follow?.let { Tools.parse(it).second } ?: rest).ifBlank { toolResult!! }
                    }
                }
            }
        }

        val text = Care.wrap(question, answered)
        core.db.add("chat", "user", question)
        val id = core.db.add("chat", "leaf", text)
        Bus.send(
            core.ctx, Seeds.MEMORY, Msg.STORE,
            JSONObject().put("kind", "chat").put("importance", 0.3).put("text", "They said: $question\nLeaf: ${Text.clip(text, 600)}")
        )
        return Reply(id, text, toolResult)
    }

    /** A one-off generation for a feature (briefing, review, decision helper…), grounded in the parts. */
    suspend fun compose(ctx: Context, task: String, facts: String, maxChars: Int = 1200): String? {
        val core = SeedRuntime.brain(ctx, Seeds.CORE) as CoreBrain
        if (!Ai.canThink(ctx)) return null
        val system = Persona.system(ctx, core, Persona.MODE_GUIDE, "Do not use tools in this reply.")
        return withContext(Dispatchers.Default) {
            Ai.generate(ctx, system, "$task\n\nFacts from the parts:\n$facts")?.let { Tools.parse(it).second.take(maxChars) }
        }
    }
}
