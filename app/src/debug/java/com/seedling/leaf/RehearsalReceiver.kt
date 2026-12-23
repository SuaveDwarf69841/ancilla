package com.seedling.leaf

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.ancilla.core.Ear
import com.ancilla.core.Ears
import com.ancilla.core.Mouth
import com.ancilla.core.PhoneEars
import com.ancilla.core.Talk
import com.ancilla.core.Tools
import com.ancilla.core.Voice
import com.ancilla.seed.AppLock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/**
 * Debug builds only: stands in for a voice and a pair of Buds, so a hands-free conversation can be
 * tried on a simulated phone. "do" is on, off, say (with "words"), guide to start one, lock or
 * unlock for the app lock, or probe, which reports what the phone itself offers. What happens is logged as LeafTalk.
 */
class RehearsalReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        when (intent.getStringExtra("do")) {
            "on" -> { while (heard.tryReceive().isSuccess) { }; Talk.rehearsal = Talk.Rehearsal(ears, mouth) { q -> delay(1_500); ANSWERS.firstOrNull { it.first in q }?.second ?: "I don't have an answer for that in this rehearsal." } }
            "off" -> Talk.rehearsal = null
            "guide" -> MainScope().launch(Dispatchers.Default) { log("guide: " + Tools.handle(ctx.applicationContext, JSONObject().put("name", "guide_start").put("args", JSONObject().put("topic", "cabochon")))) }
            "lock" -> AppLock.set(ctx, true)
            "unlock" -> AppLock.set(ctx, false)
            "say" -> heard.trySend(intent.getStringExtra("words") ?: "")
            "probe" -> MainScope().launch { probe(ctx.applicationContext) }
        }
        log("did ${intent.getStringExtra("do")}")
    }

    private suspend fun probe(ctx: Context) {
        log("probe on-device recogniser: ${PhoneEars.onPhone(ctx)}")
        val e = PhoneEars(ctx)
        val p = e.check()
        log("probe language: ${p?.let { "${it.why} pack=${it.pack}" } ?: "ready"}")
        log("probe hears: ${withTimeoutOrNull(20_000) { e.hear() }?.let { when (it) { is Ear.Words -> "words"; is Ear.Quiet -> "quiet"; is Ear.Broken -> "broken, lasting=${it.lasting}: ${it.why}" } } ?: "no answer"}")
        e.close()
        log("probe offline voice: ${Voice.canSpeak(ctx)}")
        log("probe done")
    }

    private companion object {
        fun log(s: String) = Log.i("LeafTalk", s)
        val heard = Channel<String>(Channel.UNLIMITED)
        val ANSWERS = listOf(
            "grit" to "Go to 600 next, and sand across the 400 scratches so you can see when they're gone. Rinse the stone first, or one stray grain will undo your work.",
            "sets" to "Two sets to go. Rest for ninety seconds, then do eight push-ups.",
        )

        val ears = object : Ears {
            override suspend fun hear(onWords: (String) -> Unit): Ear {
                val s = withTimeoutOrNull(5_000) { heard.receive() } ?: return Ear.Quiet
                var soFar = ""
                for (w in s.split(' ')) { soFar = "$soFar $w".trim(); onWords(soFar); delay(120) }
                log("heard: $s")
                return Ear.Words(s)
            }
        }
        val mouth = object : Mouth {
            override suspend fun say(text: String) { log("saying: $text"); delay(text.length * 110L); log("said: $text") }
            override suspend fun chime(yourTurn: Boolean) { log(if (yourTurn) "chime: your turn" else "chime: heard you"); delay(200) }
        }
    }
}
