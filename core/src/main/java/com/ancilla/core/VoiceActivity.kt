package com.ancilla.core

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import com.ancilla.seed.Policy
import com.ancilla.seed.button
import com.ancilla.seed.page
import com.ancilla.seed.row
import com.ancilla.seed.rowButton
import com.ancilla.seed.text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Push-to-talk. Opened by the Talk button, the quick-settings tile, the home widget, or a
 * long-press on your Buds (when Leaf is the default assistant). It listens once, answers,
 * and speaks the answer only through your Buds. Without Buds it shows the answer as text.
 */
class VoiceActivity : ComponentActivity() {
    private lateinit var status: TextView
    private lateinit var said: TextView
    private lateinit var reply: TextView
    private var busy = false

    private val askMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) listenOnce() else status.text = "Leaf needs the microphone to hear you. You can still type on the home screen."
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val col = page()
        col.text("Talk to Leaf", 26f, true)
        status = col.text("")
        said = col.text("", 15f)
        reply = col.text("", 17f)
        val r: LinearLayout = col.row()
        r.rowButton("Listen again") { listenOnce() }
        r.rowButton("Stop") { Voice.stop() }
        col.button("Close") { Voice.stop(); finish() }
        listenOnce()
    }

    private fun listenOnce() {
        if (busy) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            askMic.launch(Manifest.permission.RECORD_AUDIO); return
        }
        Voice.stop()
        busy = true
        val where = Voice.budsName(this)
        status.text = if (where != null) "Listening through $where…" else "Listening… (no Buds connected, so the answer will be text only)"
        Voice.listen(this) { heard -> onHeard(heard) }
    }

    private fun onHeard(heard: String?) {
        if (heard.isNullOrBlank()) {
            busy = false
            status.text = "I didn't catch that. Tap Again."
            return
        }
        said.text = "You: $heard"
        if (heard.trim().lowercase().trimEnd('.', '!').let { it == "leaf stop" || it == "leaf, stop" || it == "stop" }) {
            Voice.stop(); busy = false; status.text = "Stopped."; return
        }
        if (Policy.paused(this)) { busy = false; status.text = "Leaf is paused. Unpause it in Settings."; return }
        status.text = "Thinking…"
        lifecycleScope.launch {
            val r = withContext(Dispatchers.Default) {
                try { Chat.answer(this@VoiceActivity, heard) } catch (e: Exception) { null }
            }
            busy = false
            val text = r?.text ?: "Sorry, I couldn't think just now. Check that a model is loaded in Settings."
            reply.text = text + (r?.toolResult?.let { "\n\n✓ $it" } ?: "")
            val spoke = Voice.sayIfBuds(this@VoiceActivity, Voice.speakable(text))
            status.text = if (spoke) "Speaking through your Buds. Say \"Leaf, stop\" to stop." else "Done."
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing && !Voice.isSpeaking()) Voice.stop()
    }
}
