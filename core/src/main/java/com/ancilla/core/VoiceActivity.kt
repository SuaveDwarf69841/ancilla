package com.ancilla.core

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import com.ancilla.seed.Ai
import com.ancilla.seed.AppLock
import com.ancilla.seed.LeafPresence
import com.ancilla.seed.Look
import com.ancilla.seed.Policy
import com.ancilla.seed.Prose
import com.ancilla.seed.dp
import com.ancilla.seed.icon
import com.ancilla.seed.iconButton
import com.ancilla.seed.label
import com.ancilla.seed.lp
import com.ancilla.seed.say
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.ancilla.seed.R as S

/**
 * Push-to-talk. Opened by the Talk button, the quick-settings tile, the home widget, or a
 * long-press on your Buds (when Leaf is the default assistant). It listens once, answers,
 * and speaks the answer only through your Buds. Without Buds it shows the answer as text.
 */
class VoiceActivity : ComponentActivity() {
    private lateinit var presence: LeafPresence
    private lateinit var status: TextView
    private lateinit var said: TextView
    private lateinit var reply: TextView
    private var busy = false

    private val askMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) listenOnce() else rest("Leaf needs the microphone to hear you. You can still type in Talk.")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Talk to Leaf"
        Look.window(this)
        val pal = Look.p(this)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(pal.bg); setPadding(dp(20), dp(8), dp(20), dp(24)) }
        root.addView(iconButton(S.drawable.i_close, "Close") { Voice.stop(); finish() }, lp(dp(48), dp(48)).apply { gravity = Gravity.END })
        presence = LeafPresence(this)
        root.addView(presence, lp(dp(280), dp(280), top = dp(8)).apply { gravity = Gravity.CENTER_HORIZONTAL })
        status = root.label("", 15.5f, pal.muted, Look.medium(this)).apply {
            gravity = Gravity.CENTER; setPadding(dp(16), dp(20), dp(16), dp(8)); accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        val words = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        said = words.label("", 16f, pal.muted).apply { gravity = Gravity.CENTER; visibility = View.GONE }
        reply = words.label("", 20f, face = Look.regular(this)).apply { setPadding(0, dp(14), 0, dp(14)); setLineSpacing(0f, 1.25f); visibility = View.GONE; setTextIsSelectable(true) }
        root.addView(ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(words) }, lp(-1, 0, 1f))
        val mic = iconButton(S.drawable.i_mic, "Listen again", pal.onPrimary, pal.primary) { if (Voice.isSpeaking()) { Voice.stop(); rest("Stopped.") } else listenOnce() }
        mic.background = Look.pressable(this, pal.primary, dp(38).toFloat())
        mic.setImageDrawable(icon(S.drawable.i_mic, pal.onPrimary)); mic.setPadding(dp(22), dp(22), dp(22), dp(22))
        root.addView(mic, lp(dp(76), dp(76), top = dp(8)).apply { gravity = Gravity.CENTER_HORIZONTAL })
        setContentView(root)
        if (AppLock.locked(this)) rest("Tap the microphone when you're ready.") else listenOnce()
    }

    private fun rest(s: String) { busy = false; status.text = s; presence.mood = LeafPresence.Mood.IDLE; presence.level = 0f }

    private fun listenOnce() {
        if (busy) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            askMic.launch(Manifest.permission.RECORD_AUDIO); return
        }
        Voice.stop()
        busy = true
        presence.mood = LeafPresence.Mood.LISTENING
        Ai.warm(this)
        val where = Voice.budsName(this)
        status.text = if (where != null) "Listening through $where" else "Listening. Your Buds aren't connected, so I'll answer in text."
        Voice.listen(this, { presence.level = it }) { heard -> onHeard(heard) }
    }

    private fun onHeard(heard: String?) {
        presence.level = 0f
        if (heard.isNullOrBlank()) { rest("I didn't catch that. Tap the microphone to try again."); return }
        said.say("“$heard”")
        if (heard.trim().lowercase().trimEnd('.', '!').let { it == "leaf stop" || it == "leaf, stop" || it == "stop" }) { Voice.stop(); rest("Stopped."); return }
        if (Policy.paused(this)) { rest("Leaf is paused. Turn it back on in the Leaf tab."); return }
        status.text = "Thinking"
        presence.mood = LeafPresence.Mood.THINKING
        lifecycleScope.launch {
            val r = withContext(Dispatchers.Default) {
                try { Chat.answer(this@VoiceActivity, heard) } catch (e: Exception) { null }
            }
            val text = r?.text ?: "Sorry, I couldn't think just now. Check that a model is loaded in Settings."
            reply.say(Prose.render(this@VoiceActivity, text + (r?.toolResult?.let { "\n\n$it" } ?: "")))
            val spoke = Voice.sayIfBuds(this@VoiceActivity, Voice.speakable(text)) { runOnUiThread { if (!busy) rest("Tap the microphone to keep talking.") } }
            rest(if (spoke) "Speaking through your Buds. Say \"Leaf, stop\" to stop." else "Tap the microphone to keep talking.")
            if (spoke) presence.mood = LeafPresence.Mood.SPEAKING
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing && !Voice.isSpeaking()) Voice.stop()
    }
}
