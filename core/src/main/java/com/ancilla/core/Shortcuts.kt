package com.ancilla.core

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.util.SizeF
import android.widget.RemoteViews
import com.ancilla.seed.Nudge
import com.ancilla.seed.Policy

/** Quick-settings tile: tap to talk to Leaf, or to end a hands-free conversation. */
class TalkTile : TileService() {
    override fun onStartListening() {
        qsTile?.apply { state = if (Talk.on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE; label = if (Talk.on) "Leaf is listening" else "Talk to Leaf"; updateTile() }
    }
    override fun onClick() {
        if (Talk.on) { Voice.stop(); return }
        val i = Intent(this, VoiceActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE))
        } else {
            @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated")
            startActivityAndCollapse(i)
        }
    }
}

/** Quick-settings tile: pause or resume everything Leaf does on its own. */
class PauseTile : TileService() {
    override fun onStartListening() = show()
    override fun onClick() {
        val now = !Policy.paused(this)
        Policy.setPaused(this, now)
        if (now) Voice.stop()
        show()
        LeafWidget.refresh(this)
    }
    private fun show() {
        val p = Policy.paused(this)
        qsTile?.apply {
            state = if (p) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            label = if (p) "Leaf paused" else "Pause Leaf"
            updateTile()
        }
    }
}

/** Home-screen widget: the latest thing Leaf said, a Talk button and a Pause button. */
class LeafWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        for (id in ids) mgr.updateAppWidget(id, views(ctx))
    }

    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action == ACTION_PAUSE) {
            val now = !Policy.paused(ctx)
            Policy.setPaused(ctx, now)
            if (now) Voice.stop()
            refresh(ctx)
            return
        }
        super.onReceive(ctx, intent)
    }

    companion object {
        const val ACTION_PAUSE = "com.ancilla.core.WIDGET_PAUSE"

        fun refresh(ctx: Context) {
            val mgr = AppWidgetManager.getInstance(ctx)
            val ids = mgr.getAppWidgetIds(ComponentName(ctx, LeafWidget::class.java))
            for (id in ids) mgr.updateAppWidget(id, views(ctx))
        }

        /** Android picks the layout that fits the size the widget has been given. */
        private fun views(ctx: Context): RemoteViews =
            if (Build.VERSION.SDK_INT < 31) views(ctx, small = false)
            else RemoteViews(mapOf(SizeF(120f, 80f) to views(ctx, small = true), SizeF(210f, 130f) to views(ctx, small = false)))

        fun views(ctx: Context, small: Boolean): RemoteViews {
            val v = RemoteViews(ctx.packageName, if (small) R.layout.leaf_widget_small else R.layout.leaf_widget)
            val last = try { Nudge.recent(ctx, 1).firstOrNull()?.third } catch (e: Exception) { null }
            v.setTextViewText(R.id.leaf_widget_text, when {
                Policy.paused(ctx) -> "Leaf is paused."
                last != null -> last
                else -> "Leaf is here when you need it."
            })
            v.setTextViewText(R.id.leaf_widget_pause, if (Policy.paused(ctx)) "Resume" else "Pause")
            val talk = PendingIntent.getActivity(ctx, 1,
                Intent(ctx, VoiceActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
            val home = PendingIntent.getActivity(ctx, 2,
                Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
            val pause = PendingIntent.getBroadcast(ctx, 3,
                Intent(ctx, LeafWidget::class.java).setAction(ACTION_PAUSE), PendingIntent.FLAG_IMMUTABLE)
            v.setOnClickPendingIntent(R.id.leaf_widget_talk, talk)
            v.setOnClickPendingIntent(R.id.leaf_widget, home)
            v.setOnClickPendingIntent(R.id.leaf_widget_pause, pause)
            return v
        }
    }
}
