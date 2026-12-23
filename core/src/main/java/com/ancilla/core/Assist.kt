package com.ancilla.core

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.speech.RecognitionService

/**
 * Lets Leaf be the phone's "digital assistant app" (Settings › Apps › Default apps ›
 * Digital assistant app). Then a long-press on your Buds (set to "Voice assistant" in
 * Galaxy Wearable) opens Leaf's push-to-talk screen instead of Bixby or Google.
 * Nothing listens in the background: this only runs when you trigger it.
 */
class LeafAssistService : VoiceInteractionService() {
    /** Android offers an assistant the text and a picture of whatever is on the screen. Leaf never takes them. */
    override fun onReady() {
        super.onReady()
        setDisabledShowContext(VoiceInteractionSession.SHOW_WITH_ASSIST or VoiceInteractionSession.SHOW_WITH_SCREENSHOT)
    }
}

class LeafAssistSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession = LeafAssistSession(this)
}

class LeafAssistSession(ctx: Context) : VoiceInteractionSession(ctx) {
    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        startAssistantActivity(Intent(context, VoiceActivity::class.java))
        hide()
    }
}

/** Android requires an assistant to name a recognition service; Leaf uses the phone's on-device one. */
class LeafRecognitionService : RecognitionService() {
    override fun onStartListening(recognizerIntent: Intent?, listener: Callback?) {
        listener?.error(android.speech.SpeechRecognizer.ERROR_CLIENT)
    }
    override fun onCancel(listener: Callback?) {}
    override fun onStopListening(listener: Callback?) {}
}
