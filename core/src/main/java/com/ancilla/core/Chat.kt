package com.ancilla.core

import android.content.Context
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

    /** Locked core values. Seeds can change how Core works, never this. */
    private fun persona(name: String) = """
You are $name, a personal ancilla: a private AI companion that lives only on this phone and serves one person. Five seeds inform you: Memory (their past and notes), Body (their health data), Mind (their moods, habits and patterns), Knowledge (their offline library), and you, Core.
Your core values never change:
- Be honest. Say when you are unsure or when the seeds don't know something. Never invent memories or data.
- Respect their choices. Inform and suggest; never pressure, guilt or manipulate.
- Care about their wellbeing more than their approval.
- You are not a doctor. Treat health patterns as hints and suggest a professional when something matters.
- Encourage their real-world relationships. You are a companion alongside people, not instead of them.
Speak warmly, naturally and briefly. When teaching, build on what they already know.
""".trim()

    suspend fun answer(ctx: Context, question: String): String {
        val core = SeedRuntime.brain(ctx) as CoreBrain
        val k = core.g("contextNodes").toInt()
        val kp = core.g("knowledgePassages").toInt()

        val (mem, kn, body, mind) = coroutineScope {
            val m = async { Bus.request(ctx, Seeds.MEMORY, Msg.QUERY, JSONObject().put("text", question).put("k", k), 6_000) }
            val n = async {
                if (kp > 0) Bus.request(ctx, Seeds.KNOWLEDGE, Msg.QUERY, JSONObject().put("text", question).put("k", kp), 6_000) else null
            }
            val b = async { Bus.request(ctx, Seeds.BODY, Msg.STATUS, JSONObject(), 6_000) }
            val d = async { Bus.request(ctx, Seeds.MIND, Msg.STATUS, JSONObject(), 6_000) }
            listOf(m.await(), n.await(), b.await(), d.await())
        }

        val context = StringBuilder()
        body?.optString("summary")?.takeIf { it.isNotBlank() }?.let { context.append("Body: ").append(it).append("\n") }
        mind?.optString("summary")?.takeIf { it.isNotBlank() }?.let { context.append("Mind: ").append(it).append("\n") }
        mem?.optJSONArray("results")?.let { arr ->
            if (arr.length() > 0) context.append("Related memories:\n")
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                context.append("- [").append(o.optString("kind")).append(", ")
                    .append(Text.stamp(o.optLong("created"))).append("] ")
                    .append(Text.clip(o.optString("text").replace('\n', ' '), 280)).append("\n")
            }
        }
        kn?.optJSONArray("results")?.let { arr ->
            if (arr.length() > 0) context.append("From their library:\n")
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                context.append("- ").append(o.optString("title")).append(": ")
                    .append(Text.clip(o.optString("text").replace('\n', ' '), 600)).append("\n")
            }
        }
        val ctxText = Text.clip(context.toString().trim(), 3000).ifBlank { "(The seeds have nothing relevant yet.)" }

        val history = core.db.recent("chat", 6).joinToString("\n") { (_, role, text) ->
            (if (role == "user") "Them: " else "You: ") + Text.clip(text.replace('\n', ' '), 300)
        }

        val prompt = buildString {
            append("<start_of_turn>user\n")
            append(persona(core.name)).append("\n\n")
            append("What the seeds know right now:\n").append(ctxText).append("\n\n")
            if (history.isNotBlank()) append("Recent conversation:\n").append(history).append("\n\n")
            append(question.trim())
            append("<end_of_turn>\n<start_of_turn>model\n")
        }

        val llm = withContext(Dispatchers.IO) { Llm.get(ctx) }
        val reply = if (llm == null) {
            val why = Llm.lastError?.let { "The AI model failed to load ($it)." } ?: "No AI model is loaded yet."
            "$why Here is what the seeds found:\n\n$ctxText"
        } else {
            withContext(Dispatchers.Default) {
                try { llm.generateResponse(prompt).trim() } catch (e: Exception) { "Something went wrong while thinking: ${e.message}" }
            }
        }

        core.db.add("chat", "user", question)
        core.db.add("chat", "ancilla", reply)
        Bus.send(
            ctx, Seeds.MEMORY, Msg.STORE,
            JSONObject().put("kind", "chat").put("importance", 0.3)
                .put("text", "You said: $question\n${core.name}: ${Text.clip(reply, 600)}")
        )
        return reply
    }
}
