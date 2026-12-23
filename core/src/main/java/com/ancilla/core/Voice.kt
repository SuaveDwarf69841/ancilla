package com.ancilla.core

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaPlayer
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.content.ContextCompat
import com.ancilla.seed.SeedStore
import com.ancilla.seed.Seeds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume
import kotlin.math.PI
import kotlin.math.sin

/**
 * Leaf's voice: only ever through your Galaxy Buds, and only ever on this phone.
 *
 *  - Before speaking, Leaf checks that your Buds are connected and sends its voice to them
 *    alone (never the phone speaker, never the watch). No Buds: it stays silent and answers in text.
 *  - It stops mid-sentence if the Buds disconnect or audio is about to fall back to the speaker.
 *  - Saying "Leaf, stop" while it talks stops it at once. The phone listens for that only while
 *    Leaf is speaking.
 *  - Your voice is turned into text by Android's on-device recogniser ([PhoneEars]), and Leaf only
 *    uses voices that are installed and need no network. If the phone lacks either, Leaf says so;
 *    there is no online fallback.
 *
 * A back-and-forth conversation is run by [Talk].
 */
object Voice {
    private val main = Handler(Looper.getMainLooper())
    private val scope = MainScope()
    private var tts: TextToSpeech? = null
    private var ttsReady: CompletableDeferred<Boolean>? = null
    private var saying: Job? = null
    @Volatile private var speaking = false

    private fun store(ctx: Context) = SeedStore.get(ctx, Seeds.CORE)

    /** Off by default: only devices whose name says "Buds" count. */
    fun anyHeadset(ctx: Context) = store(ctx).get("voice:anyHeadset") == "1"
    fun setAnyHeadset(ctx: Context, on: Boolean) = store(ctx).put("voice:anyHeadset", if (on) "1" else "0")

    private val BT_OUT = setOf(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLUETOOTH_SCO)

    private fun named(d: AudioDeviceInfo) = d.productName?.toString()?.contains("buds", ignoreCase = true) == true

    /** Whether this is one of the headsets Leaf may use. */
    internal fun isMine(ctx: Context, d: AudioDeviceInfo) = named(d) || anyHeadset(ctx)

    /** Your Buds as an audio output, or null if they aren't connected. */
    fun buds(ctx: Context): AudioDeviceInfo? {
        val am = ctx.getSystemService(AudioManager::class.java) ?: return null
        val outs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).filter { it.type in BT_OUT }
        val pick = outs.filter { named(it) }.ifEmpty { if (anyHeadset(ctx)) outs else emptyList() }
        return pick.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLE_HEADSET }
            ?: pick.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP }
            ?: pick.firstOrNull()
    }

    fun budsName(ctx: Context): String? = buds(ctx)?.productName?.toString()

    // ---- choosing the voice (all offline voices already on the phone)

    data class VoiceOption(val name: String, val label: String, val male: Boolean?)

    /** Google's offline English voices that are male, by their short code. */
    private val GOOGLE_MALE = setOf("iol", "iom", "tpd", "gbb", "gbd", "rjs", "aub", "aud")
    private val GOOGLE_FEMALE = setOf("iob", "iog", "sfg", "tpc", "tpf", "gba", "gbc", "gbg", "aua", "auc")

    private fun guessMale(name: String): Boolean? {
        val n = name.lowercase()
        Regex("-x-([a-z]{3})-").find(n)?.groupValues?.get(1)?.let { code ->
            if (code in GOOGLE_MALE) return true
            if (code in GOOGLE_FEMALE) return false
        }
        if (Regex("smtm\\d").containsMatchIn(n) || n.contains("male") && !n.contains("female")) return true
        if (Regex("smtf\\d").containsMatchIn(n) || n.contains("female")) return false
        return null
    }

    private fun region(l: Locale): String = when (l.country.uppercase()) {
        "AU" -> "Australian"; "GB" -> "British"; "US" -> "American"; "IN" -> "Indian"; "NG" -> "Nigerian"
        "IE" -> "Irish"; "ZA" -> "South African"; "NZ" -> "New Zealand"; else -> l.displayCountry.ifBlank { "English" }
    }

    /** Offline English voices installed on the phone; male ones first. Calls back on the main thread. */
    fun voices(ctx: Context, cb: (List<VoiceOption>) -> Unit) {
        scope.launch {
            ready(ctx)
            val usable = offline().filter { it.locale.language == "en" }
            val opts = usable.map { v ->
                val m = guessMale(v.name)
                val code = Regex("-x-([a-z]{3})-").find(v.name.lowercase())?.groupValues?.get(1) ?: v.name.takeLast(6)
                val who = when (m) { true -> "male"; false -> "female"; null -> "voice" }
                VoiceOption(v.name, "${region(v.locale)} · $who · $code", m)
            }.distinctBy { it.name }
                .sortedWith(compareBy<VoiceOption>({ if (it.male == true) 0 else if (it.male == null) 1 else 2 }, { it.label }))
            cb(opts)
        }
    }

    fun chosen(ctx: Context): String? = store(ctx).get("voice:name")
    fun choose(ctx: Context, name: String?) = if (name == null) store(ctx).delete("voice:name") else store(ctx).put("voice:name", name)
    fun pitch(ctx: Context): Float = store(ctx).getDouble("voice:pitch", 1.0).toFloat()
    fun setPitch(ctx: Context, p: Float) = store(ctx).putNum("voice:pitch", p.coerceIn(0.6f, 1.4f))
    fun rate(ctx: Context): Float = store(ctx).getDouble("voice:rate", 1.0).toFloat()
    fun setRate(ctx: Context, r: Float) = store(ctx).putNum("voice:rate", r.coerceIn(0.7f, 1.5f))

    /** The voices that are on this phone and need no network. */
    private fun offline(): List<android.speech.tts.Voice> = try {
        tts?.voices.orEmpty().filter { !it.isNetworkConnectionRequired && it.features?.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) != true }
    } catch (e: Exception) { emptyList() }

    /** Sets the voice you chose, or the phone's own. False if the phone has none that works offline. */
    private fun applyChoice(ctx: Context): Boolean {
        val t = tts ?: return false
        return try {
            val here = offline()
            val lang = Locale.getDefault().language
            val pick = here.firstOrNull { it.name == chosen(ctx) }
                ?: run { t.language = Locale.getDefault(); t.voice }?.let { v -> here.firstOrNull { it.name == v.name } }
                ?: here.filter { it.locale.language == lang }.maxByOrNull { it.quality }
                ?: here.filter { it.locale.language == "en" }.maxByOrNull { it.quality }
                ?: return false
            t.voice = pick
            t.setPitch(pitch(ctx))
            t.setSpeechRate(rate(ctx))
            true
        } catch (e: Exception) { false }
    }

    /** Starts the phone's text-to-speech if needed. False if it isn't there or won't start. */
    private suspend fun ready(ctx: Context): Boolean = withContext(Dispatchers.Main.immediate) {
        val wait = ttsReady ?: CompletableDeferred<Boolean>().also { d ->
            // Sound files left behind if Leaf was closed while speaking.
            ctx.cacheDir.listFiles { f -> f.name.startsWith("leaf-voice") }?.forEach { it.delete() }
            ttsReady = d
            tts = TextToSpeech(ctx.applicationContext) { status -> d.complete(status == TextToSpeech.SUCCESS) }
        }
        (withTimeoutOrNull(10_000) { wait.await() } ?: false).also { ok -> if (!ok) { try { tts?.shutdown() } catch (e: Exception) { }; tts = null; ttsReady = null } }
    }

    /** Whether Leaf can speak without a network. */
    suspend fun canSpeak(ctx: Context): Boolean = withContext(Dispatchers.Main.immediate) { ready(ctx) && applyChoice(ctx) }

    /**
     * Speak if the Buds are in; returns false (and says nothing) otherwise. [unsaid] is called if
     * it turns out the phone has no offline voice to say it with.
     */
    fun sayIfBuds(ctx: Context, text: String, unsaid: (() -> Unit)? = null): Boolean {
        val app = ctx.applicationContext
        if (buds(app) == null) return false
        // In a conversation it waits for its turn, so two voices never overlap.
        if (Talk.queue(text, unsaid)) return true
        scope.launch {
            val before = saying
            val job = launch(start = CoroutineStart.LAZY) {
                before?.cancelAndJoin()
                val to = buds(app)
                if (to == null || !canSpeak(app)) { unsaid?.invoke(); return@launch }
                val ears = if (Talk.blocked(app) == null && PhoneEars.possible(app)) PhoneEars(app) else null
                try { Conversation.sayUnlessCut(ears, BudsMouth(app, to), text) } finally { ears?.close() }
            }
            saying = job
            job.start()
        }
        return true
    }

    /** Stop talking and stop listening, now (also used by the Stop buttons and when you pause Leaf). */
    fun stop() {
        scope.launch(Dispatchers.Main.immediate) { saying?.cancel() }
        Talk.stop()
    }

    /** Waits until anything Leaf was saying has gone quiet. */
    internal suspend fun hush() { saying?.cancelAndJoin() }

    fun isSpeaking() = speaking

    // ---- making the sound

    private val attempt = AtomicInteger()

    /** Speaks through one device only. Ends early if that device goes away. */
    internal class BudsMouth(private val ctx: Context, private val to: AudioDeviceInfo, private val inCall: Boolean = false) : Mouth {
        private val attributes = AudioAttributes.Builder()
            .setUsage(if (inCall) AudioAttributes.USAGE_VOICE_COMMUNICATION else AudioAttributes.USAGE_ASSISTANT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()

        private fun there() = ctx.getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.id == to.id }

        override suspend fun say(text: String) = withContext(Dispatchers.Main.immediate) {
            val words = speakable(text)
            if (words.isBlank() || !canSpeak(ctx)) return@withContext
            // What Leaf says can be private, so the sound file is gone as soon as it has been played.
            val file = File(ctx.cacheDir, "leaf-voice-${attempt.incrementAndGet()}.wav")
            try {
                // Check again: the Buds may have gone while the voice was being prepared.
                if (withTimeoutOrNull(60_000) { write(words, file) } == true && there()) play(file)
            } finally { speaking = false; file.delete() }
        }

        private suspend fun write(words: String, file: File): Boolean = suspendCancellableCoroutine { k ->
            val id = file.name
            fun done(ok: Boolean) { if (k.isActive) k.resume(ok) }
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                @Deprecated("Deprecated in Java") override fun onError(utteranceId: String?) { main.post { if (utteranceId == id) done(false) } }
                override fun onDone(utteranceId: String?) { main.post { if (utteranceId == id) done(true) } }
            })
            k.invokeOnCancellation { try { tts?.stop() } catch (e: Exception) { } }
            if (tts?.synthesizeToFile(words, Bundle(), file, id) != TextToSpeech.SUCCESS) done(false)
        }

        private suspend fun play(file: File) {
            val mp = MediaPlayer()
            var gone: AudioDeviceCallback? = null
            var noisy: BroadcastReceiver? = null
            val am = ctx.getSystemService(AudioManager::class.java)
            try {
                suspendCancellableCoroutine<Unit> { k ->
                    fun done() { if (k.isActive) k.resume(Unit) }
                    // Stop the moment the Buds go away, before Android moves the sound somewhere else.
                    gone = object : AudioDeviceCallback() {
                        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) { if (removed.any { it.id == to.id }) { quiet(mp); done() } }
                    }.also { am.registerAudioDeviceCallback(it, main) }
                    noisy = object : BroadcastReceiver() {
                        override fun onReceive(c: Context, i: Intent) { quiet(mp); done() }
                    }.also { ContextCompat.registerReceiver(ctx, it, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED) }
                    try {
                        mp.setAudioAttributes(attributes)
                        mp.setDataSource(file.absolutePath)
                        mp.setOnCompletionListener { done() }
                        mp.setOnErrorListener { _, _, _ -> done(); true }
                        mp.prepare()
                        if (mp.setPreferredDevice(to)) { mp.start(); speaking = true } else done()
                    } catch (e: Exception) { done() }
                }
            } finally {
                quiet(mp); mp.release()
                gone?.let { am.unregisterAudioDeviceCallback(it) }
                noisy?.let { try { ctx.unregisterReceiver(it) } catch (e: Exception) { } }
            }
        }

        private fun quiet(mp: MediaPlayer) { try { if (mp.isPlaying) mp.pause() } catch (e: Exception) { } }

        override suspend fun chime(yourTurn: Boolean) {
            if (!there()) return
            val rate = 24_000
            val note = rate / 9
            val sound = ShortArray(note * 2) { i ->
                val hz = if ((i < note) == yourTurn) 523.25 else 698.46
                (sin(2 * PI * hz * i / rate) * sin(PI * (i % note) / note) * 4_000).toInt().toShort()
            }
            val t = try {
                AudioTrack.Builder().setAudioAttributes(attributes)
                    .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(sound.size * 2).build()
            } catch (e: Exception) { return }
            try {
                t.write(sound, 0, sound.size)
                if (t.setPreferredDevice(to)) { t.play(); delay(300) }
            } catch (e: IllegalStateException) { } finally { t.release() }
        }
    }

    /** Turn an on-screen answer into something that sounds right: no markdown, no tool tags, not too long. */
    fun speakable(text: String): String = TalkRules.numbers(text)
        .replace(Regex("<tool>.*?</tool>", RegexOption.DOT_MATCHES_ALL), "")
        .replace(Regex("[*_#`>]+"), "")
        .replace(Regex("\\[(.*?)\\]\\(.*?\\)"), "$1")
        .replace(Regex("\\s+"), " ")
        .trim()
        .let { if (it.length > 900) it.take(900).substringBeforeLast('.') + "." else it }
}
