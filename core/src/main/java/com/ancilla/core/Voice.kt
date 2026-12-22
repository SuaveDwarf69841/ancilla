package com.ancilla.core

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.ancilla.seed.SeedStore
import com.ancilla.seed.Seeds
import java.io.File
import java.util.Locale

/**
 * Leaf's voice: only ever through your Galaxy Buds.
 *
 *  - Before speaking, Leaf checks that your Buds are connected and sends its voice to them
 *    alone (never the phone speaker, never the watch). No Buds: it stays silent and answers in text.
 *  - It stops mid-sentence if the Buds disconnect or audio is about to fall back to the speaker.
 *  - Saying "Leaf, stop" while it talks stops it at once. The phone listens for that only while
 *    Leaf is speaking, using on-phone speech recognition, and stops listening when it goes quiet.
 *  - Speech recognition and the voice both run on the phone (Android's on-device recogniser and
 *    the phone's text-to-speech voices).
 */
object Voice {
    private val main = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var player: MediaPlayer? = null
    private var stopListener: SpeechRecognizer? = null
    private var speaking = false
    private var onDone: (() -> Unit)? = null

    private fun store(ctx: Context) = SeedStore.get(ctx, Seeds.CORE)

    /** Off by default: only devices whose name says "Buds" count. */
    fun anyHeadset(ctx: Context) = store(ctx).get("voice:anyHeadset") == "1"
    fun setAnyHeadset(ctx: Context, on: Boolean) = store(ctx).put("voice:anyHeadset", if (on) "1" else "0")

    private val BT_OUT = setOf(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLUETOOTH_SCO)

    /** Your Buds as an audio output, or null if they aren't connected. */
    fun buds(ctx: Context): AudioDeviceInfo? {
        val am = ctx.getSystemService(AudioManager::class.java) ?: return null
        val outs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).filter { it.type in BT_OUT }
        val named = outs.filter { it.productName?.toString()?.contains("buds", ignoreCase = true) == true }
        val pick = named.ifEmpty { if (anyHeadset(ctx)) outs else emptyList() }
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
        ensureTts(ctx) {
            val all = try { tts?.voices?.toList() ?: emptyList() } catch (e: Exception) { emptyList() }
            val usable = all.filter { v ->
                v.locale.language == "en" && !v.isNetworkConnectionRequired &&
                    !(v.features?.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) ?: false)
            }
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

    private fun applyChoice(ctx: Context) {
        val t = tts ?: return
        try {
            chosen(ctx)?.let { name -> t.voices?.firstOrNull { it.name == name }?.let { t.voice = it } }
            t.setPitch(pitch(ctx))
            t.setSpeechRate(rate(ctx))
        } catch (e: Exception) { }
    }

    private fun ensureTts(ctx: Context, then: () -> Unit) {
        if (tts != null && ttsReady) { then(); return }
        if (tts == null) {
            tts = TextToSpeech(ctx.applicationContext) { status ->
                ttsReady = status == TextToSpeech.SUCCESS
                if (ttsReady) {
                    tts?.language = Locale.getDefault()
                    applyChoice(ctx)
                    main.post(then)
                }
            }
        }
    }

    /** Speak if the Buds are in; returns false (and says nothing) otherwise. */
    fun sayIfBuds(ctx: Context, text: String, done: (() -> Unit)? = null): Boolean {
        if (buds(ctx) == null) return false
        main.post { speak(ctx.applicationContext, text, done) }
        return true
    }

    private fun speak(ctx: Context, text: String, done: (() -> Unit)?) {
        stop()
        val device = buds(ctx) ?: run { done?.invoke(); return }
        onDone = done
        ensureTts(ctx) {
            applyChoice(ctx)
            val file = File(ctx.cacheDir, "leaf-voice.wav")
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onError(utteranceId: String?) { main.post { finish() } }
                override fun onDone(utteranceId: String?) { main.post { play(ctx, file, device) } }
            })
            tts?.synthesizeToFile(text.take(3900), Bundle(), file, "leaf")
        }
    }

    private fun play(ctx: Context, file: File, device: AudioDeviceInfo) {
        // Check again: the Buds may have gone while the voice was being prepared.
        val now = buds(ctx)
        if (now == null || now.id != device.id) { finish(); return }
        val mp = MediaPlayer()
        try {
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            mp.setDataSource(file.absolutePath)
            mp.setPreferredDevice(device)
            mp.setOnCompletionListener { finish() }
            mp.prepare()
            player = mp
            speaking = true
            watch(ctx, device)
            mp.start()
            listenForStop(ctx)
        } catch (e: Exception) {
            mp.release()
            finish()
        }
    }

    // ---- stop when the Buds go away

    private var deviceCb: AudioDeviceCallback? = null
    private var noisy: BroadcastReceiver? = null

    private fun watch(ctx: Context, device: AudioDeviceInfo) {
        val am = ctx.getSystemService(AudioManager::class.java) ?: return
        deviceCb = object : AudioDeviceCallback() {
            override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) {
                if (removed.any { it.id == device.id }) stop()
            }
        }.also { am.registerAudioDeviceCallback(it, main) }
        noisy = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) { stop() }
        }.also { androidx.core.content.ContextCompat.registerReceiver(ctx, it, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED) }
        appCtx = ctx
    }

    private var appCtx: Context? = null

    private fun unwatch() {
        val ctx = appCtx ?: return
        deviceCb?.let { ctx.getSystemService(AudioManager::class.java)?.unregisterAudioDeviceCallback(it) }
        noisy?.let { try { ctx.unregisterReceiver(it) } catch (e: Exception) { } }
        deviceCb = null
        noisy = null
    }

    // ---- "Leaf, stop"

    private fun canListen(ctx: Context) =
        ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED &&
            SpeechRecognizer.isRecognitionAvailable(ctx)

    private fun recognizer(ctx: Context): SpeechRecognizer =
        if (Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(ctx)) {
            SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx)
        } else {
            SpeechRecognizer.createSpeechRecognizer(ctx)
        }

    private fun recogIntent(partial: Boolean) = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, partial)

    private fun isStop(s: String): Boolean {
        val t = s.lowercase()
        return t.contains("stop") && (t.contains("leaf") || t.contains("leave") || t.contains("lee") || t.trim() == "stop")
    }

    private fun listenForStop(ctx: Context) {
        if (!canListen(ctx) || !speaking) return
        val r = try { recognizer(ctx) } catch (e: Exception) { return }
        stopListener = r
        r.setRecognitionListener(object : SimpleListener() {
            override fun onPartialResults(partialResults: Bundle?) { check(partialResults) }
            override fun onResults(results: Bundle?) {
                if (!check(results)) main.postDelayed({ if (speaking) { r.destroy(); listenForStop(ctx) } }, 150)
            }
            override fun onError(error: Int) {
                main.postDelayed({ if (speaking) { r.destroy(); listenForStop(ctx) } }, 300)
            }
            private fun check(b: Bundle?): Boolean {
                val heard = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) ?: return false
                if (heard.any { isStop(it) }) { stop(); return true }
                return false
            }
        })
        try { r.startListening(recogIntent(partial = true)) } catch (e: Exception) { }
    }

    /** Stop talking now (also used by "Leaf, stop" and the Stop button). */
    fun stop() {
        main.post {
            speaking = false
            try { tts?.stop() } catch (e: Exception) { }
            player?.let { try { it.stop() } catch (e: Exception) { }; it.release() }
            player = null
            stopListener?.let { try { it.cancel(); it.destroy() } catch (e: Exception) { } }
            stopListener = null
            unwatch()
            val d = onDone
            onDone = null
            d?.invoke()
        }
    }

    private fun finish() {
        if (!speaking && player == null) { val d = onDone; onDone = null; d?.invoke(); return }
        stop()
    }

    fun isSpeaking() = speaking

    // ---- listening to you (push-to-talk)

    /**
     * Listen once and return what you said, through the Buds' microphone when they're connected.
     * Never always-on: it listens only after you press Talk or long-press your Buds.
     */
    fun listen(ctx: Context, onLevel: (Float) -> Unit = {}, onText: (String?) -> Unit) {
        if (!canListen(ctx)) { onText(null); return }
        val am = ctx.getSystemService(AudioManager::class.java)
        var routed = false
        if (Build.VERSION.SDK_INT >= 31 && am != null) {
            val mic = am.availableCommunicationDevices.firstOrNull {
                (it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || it.type == AudioDeviceInfo.TYPE_BLE_HEADSET) &&
                    (anyHeadset(ctx) || it.productName?.toString()?.contains("buds", true) == true)
            }
            if (mic != null) routed = am.setCommunicationDevice(mic)
        }
        main.post {
            val r = try { recognizer(ctx) } catch (e: Exception) { onText(null); return@post }
            fun done(text: String?) {
                r.destroy()
                if (routed && Build.VERSION.SDK_INT >= 31) am?.clearCommunicationDevice()
                onText(text)
            }
            r.setRecognitionListener(object : SimpleListener() {
                override fun onResults(results: Bundle?) {
                    done(results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull())
                }
                override fun onError(error: Int) { done(null) }
                override fun onRmsChanged(rmsdB: Float) { onLevel(((rmsdB + 2f) / 12f).coerceIn(0f, 1f)) }
            })
            r.startListening(recogIntent(partial = false))
        }
    }

    open class SimpleListener : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onError(error: Int) {}
        override fun onResults(results: Bundle?) {}
        override fun onPartialResults(partialResults: Bundle?) {}
        override fun onEvent(eventType: Int, params: Bundle?) {}
    }

    /** Turn an on-screen answer into something that sounds right: no markdown, no tool tags, not too long. */
    fun speakable(text: String): String = text
        .replace(Regex("<tool>.*?</tool>", RegexOption.DOT_MATCHES_ALL), "")
        .replace(Regex("[*_#`>]+"), "")
        .replace(Regex("\\[(.*?)\\]\\(.*?\\)"), "$1")
        .replace(Regex("\\s+"), " ")
        .trim()
        .let { if (it.length > 900) it.take(900).substringBeforeLast('.') + "." else it }
}
