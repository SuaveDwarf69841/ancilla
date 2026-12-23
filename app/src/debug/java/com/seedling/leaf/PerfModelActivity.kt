package com.seedling.leaf

import android.app.Activity
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import com.ancilla.core.Chat
import com.ancilla.core.CoreBrain
import com.ancilla.core.Persona
import com.ancilla.core.Tools
import com.ancilla.seed.Ai
import com.ancilla.seed.SeedRuntime
import com.ancilla.seed.Seeds
import kotlinx.coroutines.runBlocking

/** Debug builds only: times the AI model through Leaf's own engine code. It needs a model file in place. See perf.py. */
class PerfModelActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val what = intent.getStringExtra("what") ?: "ask"
        Thread {
            try { runBlocking { run(what) } } catch (e: Throwable) { Log.e(TAG, "$what failed", e) }
            Log.i(TAG, "$what done")
        }.start()
    }

    private fun say(name: String, v: Any?) = Log.i(TAG, "$name=" + v.toString().replace('\n', ' ').take(120))
    private fun timed(name: String, block: () -> String?) {
        val t = SystemClock.elapsedRealtime()
        val reply = block()
        say("${name}_ms", SystemClock.elapsedRealtime() - t)
        say("${name}_reply", reply ?: "none: ${Ai.lastError}")
    }

    private suspend fun run(what: String) {
        when (what) {
            // The second question shows the time without loading.
            "ask", "reload" -> for (n in listOf("first", "second")) timed("${what}_$n") { Ai.generate(this, "Answer in one short sentence.", "Say hello. /no_think") }
            // How soon the first words show, and that the pieces add up to a whole reply.
            "stream" -> {
                val t = SystemClock.elapsedRealtime()
                var first = 0L; var pieces = 0; var last = ""
                timed("stream_whole") { Ai.generate(this, "Answer plainly.", "Name five rocks and say one thing about each. /no_think") { if (it.isNotBlank() && first == 0L) first = SystemClock.elapsedRealtime() - t; pieces++; last = it } }
                say("stream_first_words_ms", first); say("stream_pieces", pieces); say("stream_length", last.length)
            }
            // A whole question the way the Talk screen asks it, with everything the parts know.
            "talk" -> {
                val t = SystemClock.elapsedRealtime()
                var first = 0L
                val r = Chat.answer(this, "Name five rocks /no_think") { if (first == 0L) first = SystemClock.elapsedRealtime() - t }
                say("talk_whole_ms", SystemClock.elapsedRealtime() - t); say("talk_first_words_ms", first); say("talk_reply", r.text)
            }
            // Telling the model what a tool did: carrying on in the same exchange, or asking everything again.
            "follow" -> {
                val core = SeedRuntime.brain(this, Seeds.CORE) as CoreBrain
                val system = Persona.system(this, core, Persona.MODE_GUIDE, Tools.describe(this))
                val said = "I had two glasses of water"
                val prompt = Chat.gather(this, said) + "\n\nThey say: $said /no_think"
                val told = "You used the tool log_water. Result: Logged 2 glasses.\nNow reply to them in one or two sentences. Do not use another tool. /no_think"
                timed("follow_question") { Ai.generate(this, system, prompt, keepIf = { true }) }
                timed("follow_same_exchange") { Ai.followUp(told) }
                timed("follow_asked_again") { Ai.generate(this, system, "$prompt\n\n$told", temperature = 0.5) }
            }
        }
    }

    private companion object { const val TAG = "LeafPerf" }
}
