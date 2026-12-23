package com.ancilla.seed

import android.app.Activity
import android.app.Application
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.hardware.biometrics.BiometricManager.Authenticators
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.SystemClock
import android.view.View
import android.view.WindowManager
import java.util.Collections
import java.util.WeakHashMap

/**
 * An optional lock on Leaf's screens, opened with the phone's own fingerprint, face or PIN. It decides who may
 * look, nothing more: it isn't part of how the data is encrypted, so it can never cost you your data. If the phone
 * has no screen lock there is nothing to ask for, and Leaf opens as usual.
 */
object AppLock {
    private const val ON = "lock:on"
    /** Coming back this soon doesn't ask again, so taking a photo or picking a file isn't interrupted. */
    private const val GRACE_MS = 60_000L

    /** The lock screen. The app sets this at start-up. */
    @Volatile var screen: Class<out Activity>? = null

    @Volatile private var opened = false
    @Volatile private var showing = 0
    @Volatile private var leftAt = 0L

    fun on(ctx: Context): Boolean = Policy.store(ctx).get(ON) == "1"

    /** Whether the phone has a fingerprint, face, PIN, pattern or password to ask for. */
    fun canUse(ctx: Context): Boolean = ctx.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true

    /** True while Leaf mustn't show, listen or answer until it has been unlocked. */
    fun locked(ctx: Context): Boolean =
        !stillOpen(opened, showing > 0, leftAt, SystemClock.elapsedRealtime()) && on(ctx) && canUse(ctx)

    /** Unlocked, and either on the screen now or put away only a moment ago. */
    internal fun stillOpen(opened: Boolean, showing: Boolean, leftAt: Long, now: Long): Boolean =
        opened && (showing || now - leftAt < GRACE_MS)

    fun unlocked() { opened = true; leftAt = SystemClock.elapsedRealtime() }

    fun set(ctx: Context, on: Boolean) {
        Policy.store(ctx).put(ON, if (on) "1" else "0")
        if (on) unlocked() // you've just shown it's you
        for (a in synchronized(live) { live.keys.toList() }) shield(a, on)
    }

    /** Asks for the fingerprint, face or PIN. [done] gets true, or false and why not. */
    fun ask(a: Activity, title: String, done: (Boolean, String) -> Unit) {
        val b = BiometricPrompt.Builder(a).setTitle(title)
        if (Build.VERSION.SDK_INT >= 30) b.setAllowedAuthenticators(Authenticators.BIOMETRIC_WEAK or Authenticators.DEVICE_CREDENTIAL)
        else @Suppress("DEPRECATION") b.setDeviceCredentialAllowed(true)
        b.build().authenticate(CancellationSignal(), a.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) = done(true, "")
            override fun onAuthenticationError(code: Int, why: CharSequence?) = done(false, why?.toString() ?: "")
        })
    }

    // ---- watching Leaf's screens

    private val live: MutableMap<Activity, Boolean> = Collections.synchronizedMap(WeakHashMap())

    /** While the lock is on, the picture in the recent-apps list is left blank too. */
    private fun shield(a: Activity, on: Boolean) {
        if (Build.VERSION.SDK_INT >= 33) a.setRecentsScreenshotEnabled(!on)
        else if (on) a.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else a.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    private fun content(a: Activity): View? = a.window?.decorView?.findViewById(android.R.id.content)

    val watch = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityCreated(a: Activity, saved: Bundle?) {
            live[a] = true
            if (on(a)) shield(a, true)
            // Journals and health notes aren't for a password manager, which may sync online.
            a.window?.decorView?.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        }

        override fun onActivityStarted(a: Activity) {
            val locked = locked(a) // before this screen counts as showing
            showing++
            if (!locked) return
            opened = false
            val lock = screen
            if (lock == null || a.javaClass == lock) return
            // Nothing private is drawn underneath while the lock screen slides over.
            content(a)?.alpha = 0f
            a.startActivity(Intent(a, lock).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        }

        override fun onActivityResumed(a: Activity) { if (content(a)?.alpha == 0f && !locked(a)) content(a)?.alpha = 1f }
        override fun onActivityStopped(a: Activity) { if (--showing == 0) leftAt = SystemClock.elapsedRealtime() }
        override fun onActivityPaused(a: Activity) {}
        override fun onActivitySaveInstanceState(a: Activity, out: Bundle) {}
        override fun onActivityDestroyed(a: Activity) { live.remove(a) }
    }
}
