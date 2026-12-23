package com.ancilla.core

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.ancilla.seed.Btn
import com.ancilla.seed.LeafPresence
import com.ancilla.seed.Look
import com.ancilla.seed.Prose
import com.ancilla.seed.btn
import com.ancilla.seed.card
import com.ancilla.seed.dp
import com.ancilla.seed.icon
import com.ancilla.seed.iconButton
import com.ancilla.seed.label
import com.ancilla.seed.lp
import com.ancilla.seed.say
import com.ancilla.seed.toggle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.ancilla.seed.R as S

/**
 * Talking out loud. Opened by the Talk button, the quick-settings tile, the home widget, or a
 * long-press on your Buds (when Leaf is the default assistant). It listens once and answers, or
 * keeps going hands-free. Leaf only ever speaks through your Buds; without them the answer is text.
 * [Talk] does the work, so a hands-free conversation carries on if this screen goes away.
 */
class VoiceActivity : ComponentActivity() {
    private lateinit var presence: LeafPresence
    private lateinit var mic: TextView
    private lateinit var status: TextView
    private lateinit var said: TextView
    private lateinit var reply: TextView
    private lateinit var extra: LinearLayout
    private lateinit var free: LinearLayout
    private lateinit var go: ImageButton
    private var drawn: Talk.Now? = null

    private val askMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) begin() else Talk.problem("Leaf needs the microphone to hear you. You can still type in Talk.")
    }
    /** So the notification with the Stop button can show. It isn't needed to talk. */
    private val askNotify = registerForActivityResult(ActivityResultContracts.RequestPermission()) { begin() }
    private var askedNotify = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Talk to Leaf"
        Look.window(this)
        val pal = Look.p(this)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(pal.bg); setPadding(dp(20), dp(8), dp(20), dp(20)) }

        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        mic = TextView(this).apply {
            textSize = 14f; typeface = Look.semibold(context); gravity = Gravity.CENTER_VERTICAL
            minHeight = dp(40); setPadding(dp(14), dp(6), dp(16), dp(6)); compoundDrawablePadding = dp(8)
        }
        top.addView(LinearLayout(this).apply { addView(mic) }, lp(0, -2, 1f))
        top.addView(iconButton(S.drawable.i_close, "Close") { Voice.stop(); finish() }, lp(dp(48), dp(48)))
        root.addView(top, lp(-1, -2))

        // Sideways there's no height to spare, so the leaf goes and the card scrolls with the words. Stop always stays in reach.
        val short = resources.configuration.screenHeightDp < 480
        presence = LeafPresence(this).apply { if (short) visibility = View.GONE }
        root.addView(presence, lp(dp(220), dp(220), top = dp(4)).apply { gravity = Gravity.CENTER_HORIZONTAL })
        status = root.label("", 16f, pal.muted, Look.medium(this)).apply {
            gravity = Gravity.CENTER; setPadding(dp(12), dp(12), dp(12), dp(4)); accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        val words = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        said = words.label("", 16f, pal.muted).apply { gravity = Gravity.CENTER; setPadding(0, dp(8), 0, 0); visibility = View.GONE }
        reply = words.label("", 20f, face = Look.regular(this)).apply { setPadding(0, dp(14), 0, dp(14)); setLineSpacing(0f, 1.25f); visibility = View.GONE; setTextIsSelectable(true) }
        extra = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        words.addView(extra, lp(-1, -2))
        root.addView(ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(words) }, lp(-1, 0, 1f))

        free = (if (short) words else root).card(pad = 14, top = 8) {
            toggle("Hands-free", "Leaf answers in your Buds, then listens again until you say \"Leaf, stop\".", Talk.wanted(context)) { chooseFree(it) }
        }
        go = iconButton(S.drawable.i_mic, "Listen", pal.onPrimary, pal.primary) { if (Talk.now.value.phase == Talk.Phase.OFF) begin() else Voice.stop() }
        go.background = Look.pressable(this, pal.primary, dp(38).toFloat())
        go.setPadding(dp(22), dp(22), dp(22), dp(22))
        root.addView(go, lp(dp(76), dp(76), top = dp(12)).apply { gravity = Gravity.CENTER_HORIZONTAL })
        setContentView(root)

        draw(Talk.now.value)
        lifecycleScope.launch { repeatOnLifecycle(Lifecycle.State.STARTED) { Talk.now.collect { draw(it) } } }
        lifecycleScope.launch { repeatOnLifecycle(Lifecycle.State.RESUMED) { while (true) { presence.level = if (Talk.now.value.phase == Talk.Phase.LISTENING) Talk.level else 0f; delay(50) } } }
        // Only a fresh opening starts listening. Turning the phone, or coming back later, doesn't.
        if (savedInstanceState == null && intent.action != LOOK && !Talk.on) begin()
    }

    /** Asked for again while this screen is open, by the tile or a long-press on the Buds. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == LOOK) return
        if (Talk.on) Talk.skip() else begin()
    }

    private fun begin() {
        if (Talk.locked(this)) return
        if (!Talk.hasMic(this)) { askMic.launch(Manifest.permission.RECORD_AUDIO); return }
        val handsFree = Talk.wanted(this) && Talk.ready(this)
        if (handsFree && Build.VERSION.SDK_INT >= 33 && !askedNotify && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            askedNotify = true; askNotify.launch(Manifest.permission.POST_NOTIFICATIONS); return
        }
        Talk.start(this, handsFree)
    }

    private fun chooseFree(on: Boolean) {
        Talk.setWanted(this, on)
        when {
            !on -> if (Talk.on) Voice.stop()
            !Talk.ready(this) -> { Voice.stop(); Talk.problem(Talk.NO_BUDS) }
            else -> begin()
        }
    }

    private fun draw(n: Talk.Now) {
        val pal = Look.p(this)
        val before = drawn
        drawn = n
        val buds = Voice.budsName(this)
        status.text = when (n.phase) {
            Talk.Phase.OFF -> n.note.ifEmpty { "Tap the microphone to talk." }
            Talk.Phase.STARTING -> "Getting ready"
            Talk.Phase.LISTENING -> when {
                n.byName && n.guiding -> "Listening for \"next\", \"back\" or \"repeat\". Start anything else with \"Leaf\"."
                n.byName -> "Listening. Start with \"Leaf\" so I know it's for me."
                n.handsFree || buds != null -> "Listening"
                else -> "Listening. Your Buds aren't connected, so I'll answer in text."
            }
            Talk.Phase.THINKING -> "Thinking"
            Talk.Phase.SPEAKING -> "Say \"Leaf, stop\" to stop."
        }
        said.say(n.hearing.ifEmpty { n.you }.let { if (it.isEmpty()) "" else "“$it”" })
        if (n.leaf != before?.leaf) reply.say(if (n.leaf.isEmpty()) "" else Prose.render(this, n.leaf))
        // Once there's an answer to read, or something to fetch first, that gets the room.
        val reading = n.leaf.isNotEmpty()
        val size = dp(if (reading || n.phase == Talk.Phase.OFF && n.pack != null) 120 else 220)
        if (presence.layoutParams.height != size) presence.layoutParams = presence.layoutParams.apply { width = size; height = size }
        free.visibility = if (n.phase == Talk.Phase.OFF || !n.handsFree && !reading) View.VISIBLE else View.GONE
        if (before != null && n.phase == before.phase && n.handsFree == before.handsFree && n.pack == before.pack) return

        presence.mood = when (n.phase) {
            Talk.Phase.LISTENING -> LeafPresence.Mood.LISTENING
            Talk.Phase.THINKING -> LeafPresence.Mood.THINKING
            Talk.Phase.SPEAKING -> LeafPresence.Mood.SPEAKING
            else -> LeafPresence.Mood.IDLE
        }
        // The one sign that always tells the truth about the microphone. While Leaf speaks it's on too, to hear "Leaf, stop".
        val live = n.phase == Talk.Phase.LISTENING || n.phase == Talk.Phase.SPEAKING
        val ink = if (live) pal.onPrimary else pal.muted
        mic.text = if (live) "Microphone on" else "Microphone off"
        mic.setTextColor(ink)
        mic.background = Look.rounded(if (live) pal.primary else pal.surfaceAlt, dp(20).toFloat())
        mic.setCompoundDrawablesRelative(icon(S.drawable.i_mic, ink).apply { setBounds(0, 0, dp(16), dp(16)) }, null, null, null)
        go.setImageDrawable(icon(if (n.phase == Talk.Phase.OFF) S.drawable.i_mic else S.drawable.i_stop, pal.onPrimary))
        go.contentDescription = if (n.phase == Talk.Phase.OFF) "Listen" else "Stop"

        extra.removeAllViews()
        if (n.phase == Talk.Phase.SPEAKING && n.handsFree) extra.btn("Skip the rest", Btn.TONAL, S.drawable.i_next) { Talk.skip() }
        val pack = n.pack
        if (n.phase == Talk.Phase.OFF && pack != null && Build.VERSION.SDK_INT >= 33) extra.btn("Get the language pack", Btn.TONAL, S.drawable.i_down) {
            PhoneEars.fetch(this, pack) { Talk.problem(it) }
        }
    }

    override fun onStop() {
        super.onStop()
        // One question ends when you leave. A hands-free conversation goes on, with its notification showing.
        if (!isChangingConfigurations && !Talk.on && Talk.now.value.phase in listOf(Talk.Phase.STARTING, Talk.Phase.LISTENING)) Voice.stop()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing) Talk.stop()
    }

    companion object {
        /** Opens this screen to look, without starting to listen. */
        const val LOOK = "com.ancilla.core.LOOK"
    }
}
