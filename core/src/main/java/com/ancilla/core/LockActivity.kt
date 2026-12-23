package com.ancilla.core

import android.app.Activity
import android.app.KeyguardManager
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import com.ancilla.seed.AppLock
import com.ancilla.seed.Btn
import com.ancilla.seed.LeafPresence
import com.ancilla.seed.Look
import com.ancilla.seed.btn
import com.ancilla.seed.dp
import com.ancilla.seed.label
import com.ancilla.seed.lp
import com.ancilla.seed.say

/** Stands in front of Leaf while the app lock is on. It shows nothing about you. */
class LockActivity : ComponentActivity() {
    private lateinit var note: TextView
    private var asking = false
    private var asked = false

    /** The phone's own PIN screen, for a phone whose fingerprint and face prompt won't open. */
    private val pin = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r -> answer(r.resultCode == Activity.RESULT_OK, "") }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Leaf is locked"
        Look.window(this)
        val pal = Look.p(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(pal.bg); setPadding(dp(24), dp(24), dp(24), dp(32))
        }
        root.addView(View(this), lp(1, 0, 1f))
        root.addView(LeafPresence(this).apply { mood = LeafPresence.Mood.ASLEEP }, lp(dp(200), dp(200)))
        root.label("Leaf is locked", 26f, face = Look.light(this)).apply { gravity = Gravity.CENTER; setPadding(0, dp(16), 0, dp(6)) }
        root.label("Open it with your fingerprint, face or phone PIN.", 15f, pal.muted).gravity = Gravity.CENTER
        note = root.label("", 14.5f, pal.muted).apply { gravity = Gravity.CENTER; setPadding(0, dp(12), 0, 0); visibility = View.GONE; accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        root.addView(View(this), lp(1, 0, 1f))
        root.btn("Unlock", Btn.PRIMARY) { asking = false; ask() } // always asks again, even if Android never answered the last time
        setContentView(root)
        onBackPressedDispatcher.addCallback(this) { moveTaskToBack(true) }
    }

    override fun onResume() {
        super.onResume()
        if (!AppLock.locked(this)) { finish(); return }
        if (!asked) ask()
    }

    override fun onStop() {
        super.onStop()
        if (!asking) asked = false // ask straight away the next time you come back
    }

    private fun ask() {
        if (asking) return
        asking = true; asked = true
        note.say("")
        try { AppLock.ask(this, "Unlock Leaf", ::answer) } catch (e: Exception) {
            @Suppress("DEPRECATION")
            val i = getSystemService(KeyguardManager::class.java)?.createConfirmDeviceCredentialIntent("Unlock Leaf", null)
            if (i != null) pin.launch(i) else answer(true, "") // the phone has no screen lock to ask for
        }
    }

    private fun answer(ok: Boolean, why: String) {
        asking = false
        if (ok) { AppLock.unlocked(); finish() } else note.say(why)
    }

    @Suppress("DEPRECATION")
    override fun finish() { super.finish(); overridePendingTransition(0, android.R.anim.fade_out) }
}
