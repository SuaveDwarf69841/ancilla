package com.ancilla.core

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.ModelDownloadListener
import android.speech.RecognitionListener
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.annotation.RequiresApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.coroutines.resume

/**
 * Turns speech into text with Android's on-device recogniser, which works without a network.
 * The ordinary recogniser may send your voice online, so Leaf never uses it, not even as a fallback.
 * Use and [close] it on the main thread.
 */
class PhoneEars(private val ctx: Context, private val onLevel: (Float) -> Unit = {}) : Ears {
    private var recognizer: SpeechRecognizer? = null
    /** Why Leaf can't listen, in words for the person. [pack] is a language that Android could fetch to fix it. */
    class Problem(val why: String, val pack: String? = null)

    @SuppressLint("NewApi") // possible() checks the version
    private fun get(): SpeechRecognizer = recognizer ?: SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx).also { recognizer = it }

    fun close() {
        recognizer?.let { try { it.cancel(); it.destroy() } catch (e: Exception) { } }
        recognizer = null
    }

    /** Checks that the phone can do this by itself, and picks the language pack to use. Null means ready. */
    suspend fun check(): Problem? = withContext(Dispatchers.Main.immediate) {
        if (!possible(ctx)) return@withContext Problem(NOT_ON_PHONE)
        if (Build.VERSION.SDK_INT < 33) return@withContext null
        val want = Locale.getDefault().toLanguageTag()
        val s = withTimeoutOrNull(3_000) { support(want) } ?: return@withContext null
        language = TalkRules.pack(want, s.installedOnDeviceLanguages)
        when {
            language != null -> null
            TalkRules.pack(want, s.pendingOnDeviceLanguages) != null -> Problem("Android is still fetching the offline language pack. Try again in a few minutes.")
            else -> TalkRules.pack(want, s.supportedOnDeviceLanguages)?.let { Problem(NO_PACK, it) }
        }
    }

    @RequiresApi(33)
    private suspend fun support(want: String): RecognitionSupport? = suspendCancellableCoroutine { k ->
        try {
            get().checkRecognitionSupport(intent(want), ctx.mainExecutor, object : RecognitionSupportCallback {
                override fun onSupportResult(s: RecognitionSupport) { if (k.isActive) k.resume(s) }
                override fun onError(error: Int) { if (k.isActive) k.resume(null) }
            })
        } catch (e: Exception) { if (k.isActive) k.resume(null) }
    }

    override suspend fun hear(onWords: (String) -> Unit): Ear = withContext(Dispatchers.Main.immediate) {
        var soFar = ""
        val heard = try { withTimeoutOrNull(90_000) { listen { soFar = it; onWords(it) } } } catch (e: UnsupportedOperationException) { Ear.Broken(NOT_ON_PHONE, lasting = true) }
        onLevel(0f)
        when {
            heard == null -> { close(); if (soFar.isBlank()) Ear.Broken(NO_ANSWER) else Ear.Words(soFar) }
            // Some recognisers end with nothing after getting it right along the way.
            heard is Ear.Quiet && soFar.isNotBlank() -> Ear.Words(soFar)
            else -> heard
        }.also { if (it is Ear.Broken) { close(); delay(300) } }
    }

    private suspend fun listen(onWords: (String) -> Unit): Ear = suspendCancellableCoroutine { k ->
        val main = Handler(Looper.getMainLooper())
        val r = get()
        fun done(e: Ear) { main.removeCallbacksAndMessages(null); if (k.isActive) k.resume(e) }
        r.setRecognitionListener(object : RecognitionListener {
            private fun best(b: Bundle?) = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.takeIf { it.isNotBlank() }
            override fun onReadyForSpeech(params: Bundle?) { main.removeCallbacksAndMessages(null) }
            override fun onRmsChanged(rmsdB: Float) = onLevel(((rmsdB + 2f) / 12f).coerceIn(0f, 1f))
            override fun onPartialResults(partialResults: Bundle?) { if (k.isActive) best(partialResults)?.let(onWords) }
            override fun onResults(results: Bundle?) = done(best(results)?.let { Ear.Words(it) } ?: Ear.Quiet)
            override fun onError(error: Int) = done(when (error) {
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> Ear.Quiet
                SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> Ear.Broken(NO_PACK, lasting = true)
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> Ear.Broken("Leaf isn't allowed to use the microphone right now.", lasting = true)
                SpeechRecognizer.ERROR_AUDIO -> Ear.Broken("Another app is using the microphone.")
                else -> Ear.Broken(NO_ANSWER)
            })
            override fun onBeginningOfSpeech() {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        k.invokeOnCancellation {
            main.removeCallbacksAndMessages(null)
            // Straight away when possible, so it can't cancel the next request instead.
            val stop = Runnable { try { r.cancel() } catch (e: Exception) { } }
            if (Looper.myLooper() == Looper.getMainLooper()) stop.run() else main.post(stop)
        }
        // Now and then it takes the request and never starts. Don't wait for that.
        main.postDelayed({ done(Ear.Broken(NO_ANSWER)) }, 8_000)
        try { r.startListening(intent(language)) } catch (e: Exception) { done(Ear.Broken(NO_ANSWER)) }
    }

    companion object {
        const val NOT_ON_PHONE = "This phone can't turn speech into text by itself, and Leaf won't send your voice anywhere else. You can still type in Talk."
        const val NO_PACK = "To understand speech without the internet, your phone needs its offline language pack."
        /** The installed language pack that suits you best, once [check] has found it. */
        private var language: String? = null
        private const val NO_ANSWER = "Your phone's speech recognition isn't answering. Try again in a moment."

        /** Whether Leaf may use the microphone and the phone can understand speech by itself. */
        fun possible(ctx: Context): Boolean =
            ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED && onPhone(ctx)

        fun onPhone(ctx: Context): Boolean = Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(ctx)

        private fun intent(language: String?) = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .apply { if (language != null) putExtra(RecognizerIntent.EXTRA_LANGUAGE, language) }

        /**
         * Asks Android to fetch an offline language pack. Android does the download, not Leaf, and it may
         * ask you first. [say] gets news of it, in words for the person.
         */
        @RequiresApi(33)
        fun fetch(ctx: Context, pack: String, say: (String) -> Unit) {
            val r = SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx)
            fun end(s: String) { say(s); r.destroy() }
            try {
                if (Build.VERSION.SDK_INT < 34) { r.triggerModelDownload(intent(pack)); say("Android is fetching the language pack. Try again in a few minutes."); return }
                say("Asking Android for the language pack.")
                r.triggerModelDownload(intent(pack), ctx.mainExecutor, object : ModelDownloadListener {
                    override fun onProgress(completedPercent: Int) = say("Android is fetching the language pack: $completedPercent%.")
                    override fun onSuccess() = end("The language pack is ready. Tap the microphone to talk.")
                    override fun onScheduled() = end("Android will fetch the language pack when it can, usually on Wi-Fi.")
                    override fun onError(error: Int) = end("Android couldn't fetch the language pack. Check that the phone is online, then try again.")
                })
            } catch (e: Exception) { end("Android couldn't fetch the language pack.") }
        }
    }
}

/**
 * The Buds' microphone and speaker, held open together the way a call does, so Leaf can hear you
 * through them with the phone in a pocket. [close] gives them back to your music.
 */
class BudsLine private constructor(private val am: AudioManager, val buds: AudioDeviceInfo) {
    private var hush: AudioTrack? = null

    /**
     * Plays silence. The recogniser does the recording, not Leaf, so without a sound of its own Android
     * decides after a few seconds that Leaf isn't using the Buds, and moves the microphone back to the phone.
     */
    private fun keep() {
        val rate = 16_000
        hush = try {
            AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(rate * 2).build().apply {
                    write(ShortArray(rate), 0, rate); setLoopPoints(0, rate, -1); setPreferredDevice(buds); play()
                }
        } catch (e: Exception) { null }
    }

    fun close() {
        hush?.release(); hush = null
        if (Build.VERSION.SDK_INT >= 31) try { am.clearCommunicationDevice() } catch (e: Exception) { }
        try { am.mode = AudioManager.MODE_NORMAL } catch (e: Exception) { }
    }

    companion object {
        /** Null if the Buds can't be used for talking, or don't answer in time. */
        suspend fun open(ctx: Context): BudsLine? {
            if (Build.VERSION.SDK_INT < 31) return null
            val am = ctx.getSystemService(AudioManager::class.java) ?: return null
            // A phone call has them, or is about to.
            if (am.mode != AudioManager.MODE_NORMAL) return null
            val mic = am.availableCommunicationDevices.firstOrNull {
                (it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || it.type == AudioDeviceInfo.TYPE_BLE_HEADSET) && Voice.isMine(ctx, it)
            } ?: return null
            val line = BudsLine(am, mic)
            var ok = false
            try {
                am.mode = AudioManager.MODE_IN_COMMUNICATION
                line.keep()
                ok = am.setCommunicationDevice(mic) && withTimeoutOrNull(5_000) {
                    while (am.communicationDevice?.id != mic.id) delay(100)
                    // The Buds need a moment to change over before the first word is heard.
                    delay(500); true
                } == true
            } finally { if (!ok) line.close() }
            return if (ok) line else null
        }
    }
}
