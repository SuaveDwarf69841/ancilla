package com.ancilla.core

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.service.quicksettings.TileService
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.ancilla.seed.Look
import com.ancilla.seed.Seeds
import com.ancilla.seed.R as S

/**
 * The sign that a hands-free conversation is on: a notification with a Stop button, for exactly as
 * long as it lasts. It is also what lets the conversation carry on with the screen off.
 */
class TalkService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) { Voice.stop(); stopSelf(); return START_NOT_STICKY }
        try {
            ServiceCompat.startForeground(this, NOTE, note(), if (Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0)
            up = true
        } catch (e: Exception) { Talk.stop("Android didn't let Leaf listen. Unlock your phone, open Leaf and try again.") }
        // Ended before Android got round to starting this.
        if (!Talk.on) stopSelf()
        return START_NOT_STICKY
    }

    override fun onDestroy() { up = false }

    /** Swiping Leaf away ends the conversation too. */
    override fun onTaskRemoved(rootIntent: Intent?) { Voice.stop() }

    private fun note(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Hands-free conversation", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, VoiceActivity::class.java).setAction(VoiceActivity.LOOK).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, TalkService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        val b = Notification.Builder(this, CHANNEL)
            .setSmallIcon(S.drawable.ic_leaf_small).setColor(Look.part(Seeds.CORE, dark = false))
            .setContentTitle("Hands-free is on").setContentText("Say \"Leaf, stop\" or tap Stop to end.")
            .setOngoing(true).setShowWhen(true).setUsesChronometer(true).setCategory(Notification.CATEGORY_SERVICE)
            .setVisibility(Notification.VISIBILITY_PUBLIC) // It says nothing about what you talked about.
            .setContentIntent(open).addAction(Notification.Action.Builder(null, "Stop", stop).build())
        if (Build.VERSION.SDK_INT >= 31) b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        return b.build()
    }

    companion object {
        private const val CHANNEL = "leaf-talk"
        private const val NOTE = 4127
        private const val STOP = "com.ancilla.core.STOP_TALKING"

        /** False if Android won't allow it, which happens when Leaf isn't on the screen. */
        fun show(ctx: Context): Boolean = try {
            ContextCompat.startForegroundService(ctx, Intent(ctx, TalkService::class.java)); tile(ctx); true
        } catch (e: Exception) { false }

        /** Android has started it and it is showing. Stopping it any earlier would crash Leaf, so then it stops itself. */
        private var up = false

        fun hide(ctx: Context) { if (up) ctx.stopService(Intent(ctx, TalkService::class.java)); tile(ctx) }

        private fun tile(ctx: Context) = try { TileService.requestListeningState(ctx, ComponentName(ctx, TalkTile::class.java)) } catch (e: Exception) { }
    }
}
