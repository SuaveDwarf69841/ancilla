package com.ancilla.core

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.ancilla.seed.Ai
import com.ancilla.seed.AppLock
import com.ancilla.seed.Policy
import com.ancilla.seed.SeedRuntime
import com.ancilla.seed.Seeds
import com.ancilla.seed.SeedStore
import com.ancilla.seed.Seen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * Talking with Leaf out loud: one question, or a hands-free conversation that goes on until you
 * say "Leaf, stop". It only ever starts from something you did (a tap, the tile, a long-press on
 * your Buds). A hands-free conversation shows a notification with a Stop button the whole time.
 */
object Talk {
    enum class Phase { OFF, STARTING, LISTENING, THINKING, SPEAKING }

    data class Now(
        val phase: Phase = Phase.OFF,
        val handsFree: Boolean = false,
        /** What you're saying right now. */
        val hearing: String = "",
        /** What you asked, and what Leaf answered. */
        val you: String = "",
        val leaf: String = "",
        /** Why it isn't listening, once it has ended. */
        val note: String = "",
        /** It's been quiet, so Leaf now only answers to its name. */
        val byName: Boolean = false,
        /** You're following a step-by-step guide, so "next" works without its name too. */
        val guiding: Boolean = false,
        /** An offline language pack Android could fetch, if that is what's missing. */
        val pack: String? = null,
    )

    private val state = MutableStateFlow(Now())
    val now: StateFlow<Now> = state.asStateFlow()
    /** How loud your voice is, 0 to 1. */
    @Volatile var level = 0f
        private set

    /** Whether a hands-free conversation is going. */
    val on: Boolean get() = state.value.let { it.handsFree && it.phase != Phase.OFF }

    private val scope = MainScope()
    private var job: Job? = null
    private var talking: Conversation? = null
    @Volatile private var guiding = false
    private val toSay = ConcurrentLinkedQueue<Pair<String, (() -> Unit)?>>()

    /** Stands in for the microphone, the Buds and the model, so debug builds can try a conversation without them. */
    class Rehearsal(val ears: Ears, val mouth: Mouth, val answer: suspend (String) -> String)
    @Volatile var rehearsal: Rehearsal? = null

    /** Whether a hands-free conversation could start: Leaf has somewhere to speak. */
    fun ready(ctx: Context) = rehearsal != null || Voice.buds(ctx) != null

    private fun store(ctx: Context) = SeedStore.get(ctx, Seeds.CORE)

    /** Whether talking to Leaf is hands-free. Off until you turn it on. */
    fun wanted(ctx: Context) = store(ctx).get("voice:handsFree") == "1"
    fun setWanted(ctx: Context, on: Boolean) = store(ctx).put("voice:handsFree", if (on) "1" else "0")

    val LIMITS = listOf(2, 10, 30)
    /** Minutes of quiet before a conversation ends by itself. */
    fun limit(ctx: Context): Int = store(ctx).getLong("voice:quietMinutes", 2).toInt().let { m -> LIMITS.firstOrNull { it == m } ?: LIMITS.first() }
    fun setLimit(ctx: Context, minutes: Int) = store(ctx).putNum("voice:quietMinutes", minutes)

    /** Why Leaf must not use the microphone right now, or null. Everything that listens asks this first. */
    fun blocked(ctx: Context): String? = when {
        Policy.paused(ctx) -> "I'm paused. Turn me back on in the Leaf tab."
        !Policy.allowed(ctx, Seeds.CORE, Policy.MICROPHONE) -> "The microphone is switched off for Leaf, in Settings under What each part may read."
        else -> null
    }

    /** Behind the app lock nothing new starts listening. A conversation you started before that carries on, so the screen can go off. */
    fun locked(ctx: Context): Boolean {
        if (!AppLock.locked(ctx)) return false
        Voice.stop()
        problem("Tap the microphone when you're ready.")
        return true
    }

    fun hasMic(ctx: Context) = ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /** Start listening because you asked for it. [handsFree] keeps going until told to stop; it needs your Buds. */
    fun start(context: Context, handsFree: Boolean) {
        val ctx = context.applicationContext
        if (locked(ctx)) return
        Voice.stop()
        val before = job
        state.value = Now(Phase.STARTING, handsFree)
        job = scope.launch {
            // The last one lets go of the microphone and the Buds before this one takes them.
            before?.cancelAndJoin()
            Voice.hush()
            val note = try {
                blocked(ctx) ?: if (handsFree) converse(ctx) else once(ctx)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                "Something went wrong, so I stopped listening."
            }
            end(note)
        }
    }

    /** Stops listening and speaking, now. */
    fun stop(note: String = Conversation.STOPPED) {
        scope.launch(Dispatchers.Main.immediate) { job?.cancel(); if (state.value.phase != Phase.OFF) end(note) }
    }

    private fun end(note: String) {
        level = 0f; talking = null
        state.update { it.copy(phase = Phase.OFF, hearing = "", byName = false, note = note) }
        while (true) (toSay.poll() ?: break).second?.invoke()
    }

    /** Cuts Leaf's answer short and lets you speak. */
    fun skip() { talking?.skip() }

    /** Lets a reminder or briefing wait for its turn in a conversation. False if there is no conversation. */
    fun queue(text: String, unsaid: (() -> Unit)?): Boolean = on.also { if (it) toSay.add(text to unsaid) }

    fun problem(note: String, pack: String? = null) { state.value = Now(note = note, pack = pack) }

    // ---- one question

    private suspend fun once(ctx: Context): String {
        val ears = PhoneEars(ctx) { level = it }
        var line: BudsLine? = null
        try {
            ears.check()?.let { p -> state.update { it.copy(pack = p.pack) }; return p.why }
            Ai.warm(ctx)
            line = BudsLine.open(ctx)
            state.update { it.copy(phase = Phase.LISTENING) }
            val heard = ears.hear { w -> state.update { it.copy(hearing = w) } }
            Seen.log(ctx, Seeds.CORE, "Microphone", "one question")
            line?.close(); line = null
            val text = when (heard) {
                is Ear.Words -> heard.text
                is Ear.Broken -> { offerPack(heard); return heard.why }
                Ear.Quiet -> return "I didn't catch that. Tap the microphone to try again."
            }
            when (TalkRules.meant(text, 0)) {
                // "Good night" ends a conversation, but on its own it deserves an answer.
                TalkRules.Meant.STOP -> if (text.contains("stop", ignoreCase = true)) return Conversation.STOPPED
                TalkRules.Meant.NOTHING, TalkRules.Meant.NAME_ONLY -> return "I didn't catch that. Tap the microphone to try again."
                else -> {}
            }
            val q = TalkRules.question(text)
            state.update { it.copy(phase = Phase.THINKING, hearing = "", you = q) }
            val answer = think(ctx, q, aloud = Voice.buds(ctx) != null)
            val to = Voice.buds(ctx) ?: return "Tap the microphone to keep talking."
            if (!Voice.canSpeak(ctx)) return NO_VOICE
            state.update { it.copy(phase = Phase.SPEAKING) }
            return if (Conversation.sayUnlessCut(ears, Voice.BudsMouth(ctx, to), answer) == null) "Tap the microphone to keep talking." else Conversation.STOPPED
        } finally { line?.close(); ears.close() }
    }

    // ---- a conversation

    private suspend fun converse(ctx: Context): String {
        val am = ctx.getSystemService(AudioManager::class.java)
        val stand = rehearsal
        if (!ready(ctx)) return NO_BUDS
        // Give a conversation that has only just ended time to let go of the Buds.
        withTimeoutOrNull(1_500) { while (am.mode != AudioManager.MODE_NORMAL) delay(100) } ?: return "You're on a call. Try again afterwards."
        if (stand == null && !Voice.canSpeak(ctx)) return NO_VOICE
        val ears = PhoneEars(ctx) { level = it }
        var line: BudsLine? = null
        var began = 0L
        val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
        val ended = CompletableDeferred<String>()
        // Your music waits while you talk. If something else takes over the sound for good, Leaf stops.
        val request = focus.setOnAudioFocusChangeListener { if (it == AudioManager.AUDIOFOCUS_LOSS) ended.complete("Another app started playing, so I stopped listening.") }.build()
        val gone = object : AudioDeviceCallback() {
            override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) {
                if (!ready(ctx)) ended.complete("Your Buds disconnected, so I stopped listening.")
            }
        }
        val calls = if (Build.VERSION.SDK_INT >= 31) AudioManager.OnModeChangedListener { m ->
            if (m != AudioManager.MODE_NORMAL && m != AudioManager.MODE_IN_COMMUNICATION) ended.complete("A call came in, so I stopped listening.")
        } else null
        try {
            if (stand == null) ears.check()?.let { p -> state.update { it.copy(pack = p.pack) }; return p.why }
            if (!TalkService.show(ctx)) return "Android didn't let Leaf keep listening. Open Leaf and try again."
            Ai.setTalking(true); Ai.warm(ctx)
            am.registerAudioDeviceCallback(gone, Handler(Looper.getMainLooper()))
            if (Build.VERSION.SDK_INT >= 31 && calls != null) am.addOnModeChangedListener(ctx.mainExecutor, calls)
            am.requestAudioFocus(request)
            line = BudsLine.open(ctx)
            // Without that line Leaf still speaks through the Buds, and hears you through the phone's own microphone.
            val mouth = stand?.mouth ?: Voice.BudsMouth(ctx, line?.buds ?: Voice.buds(ctx) ?: return NO_BUDS, inCall = line != null)
            val talk = Conversation(
                stand?.ears ?: ears, mouth, limit(ctx) * 60_000L,
                think = { q -> think(ctx, q, aloud = true) },
                show = { s ->
                    // The model may have been put away during a quiet spell. Fetch it while you're still speaking.
                    if (s is Conversation.Step.Hearing && state.value.let { it.hearing.isEmpty() && !it.byName }) Ai.warm(ctx)
                    show(s)
                },
                blocked = { blocked(ctx) }, waiting = { toSay.poll()?.first }, guiding = { guiding },
                now = SystemClock::elapsedRealtime,
            )
            talking = talk; guiding = false
            began = SystemClock.elapsedRealtime()
            return coroutineScope {
                val run = launch { ended.complete(talk.run().also { why -> if (why == PhoneEars.NO_PACK) offerPack(Ear.Broken(why)) }) }
                try { ended.await() } finally { run.cancelAndJoin() }
            }
        } finally {
            ears.close(); line?.close()
            am.abandonAudioFocusRequest(request)
            am.unregisterAudioDeviceCallback(gone)
            if (Build.VERSION.SDK_INT >= 31 && calls != null) am.removeOnModeChangedListener(calls)
            Ai.setTalking(false)
            TalkService.hide(ctx)
            val minutes = (SystemClock.elapsedRealtime() - began) / 60_000
            if (began > 0) scope.launch(Dispatchers.IO) { Seen.log(ctx, Seeds.CORE, "Microphone", "a hands-free conversation, ${if (minutes < 1) "under a minute" else if (minutes == 1L) "1 minute" else "$minutes minutes"}") }
        }
    }

    private fun show(s: Conversation.Step) = state.update {
        when (s) {
            is Conversation.Step.Listening -> it.copy(phase = Phase.LISTENING, hearing = "", byName = s.byName, guiding = guiding)
            is Conversation.Step.Hearing -> it.copy(hearing = s.words)
            is Conversation.Step.Thinking -> it.copy(phase = Phase.THINKING, hearing = "", you = s.question, leaf = "", byName = false)
            // The answer may already be on the screen in full. Anything else, such as a reminder, replaces it.
            is Conversation.Step.Speaking -> it.copy(phase = Phase.SPEAKING, hearing = "", byName = false).let { n -> if (n.leaf.startsWith(s.words)) n else n.copy(you = "", leaf = s.words) }
        }
    }

    /** The step-by-step guide that's going and the step it's at, or null. */
    private fun guide(ctx: Context): String? = SeedStore.get(ctx, Seeds.KNOWLEDGE).let { s -> s.get("steps:name")?.takeIf { it.isNotBlank() }?.let { "$it, ${s.get("steps:at")}" } }

    /** "Next", "back" and "repeat" in a guide don't need the model, so the step comes straight away. */
    private suspend fun step(ctx: Context, question: String): String? {
        val action = TalkRules.step(question)?.takeIf { guide(ctx) != null } ?: return null
        return withContext(Dispatchers.Default) {
            val said = Tools.handle(ctx, JSONObject().put("name", "guide_step").put("args", JSONObject().put("action", action)))
            (SeedRuntime.brain(ctx, Seeds.CORE) as CoreBrain).db.run { add("chat", "user", question); add("chat", "leaf", said) }
            said
        }
    }

    private suspend fun think(ctx: Context, question: String, aloud: Boolean): String {
        step(ctx, question)?.let { said ->
            guiding = guide(ctx) != null
            state.update { it.copy(leaf = said) }
            return said
        }
        val before = guide(ctx)
        // The model can't be interrupted, so it thinks on its own: stopping lets go of your Buds at once,
        // and the answer still lands in Talk when it's done.
        rehearsal?.let { return it.answer(question).also { a -> state.update { n -> n.copy(leaf = a) } } }
        val r = scope.async(Dispatchers.Default) {
            try { Chat.answer(ctx, question, aloud = aloud) { soFar -> state.update { if (it.phase == Phase.THINKING && it.you == question) it.copy(leaf = soFar) else it } } }
            catch (e: Exception) { null }
        }.await()
        guide(ctx).let { if (it != before) guiding = it != null }
        val text = r?.text ?: "I couldn't think just now. Check that a model is loaded in Settings."
        state.update { it.copy(leaf = text + (r?.toolResult?.let { t -> "\n\n$t" } ?: "")) }
        return text
    }

    private fun offerPack(b: Ear.Broken) { if (b.why == PhoneEars.NO_PACK && Build.VERSION.SDK_INT >= 33) state.update { it.copy(pack = Locale.getDefault().toLanguageTag()) } }

    const val NO_BUDS = "Connect your Buds to talk hands-free. Leaf never speaks from the phone."
    const val NO_VOICE = "This phone has no offline voice yet, so I'm answering in text. Settings, Voice shows how to add one."
}
