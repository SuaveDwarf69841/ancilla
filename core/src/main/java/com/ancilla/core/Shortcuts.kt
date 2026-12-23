package com.ancilla.core

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import com.ancilla.seed.AppLock
import com.ancilla.seed.Nudge
import com.ancilla.seed.Policy
import com.ancilla.seed.SeedRuntime
import com.ancilla.seed.Seeds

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

/**
 * Home-screen widget: the latest thing Leaf said, your next step when there is room, and Talk and Pause buttons.
 * While the app lock is on it says nothing about you, because anyone holding the phone can see it.
 */
class LeafWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        for (id in ids) mgr.updateAppWidget(id, views(ctx))
    }

    companion object {

        fun refresh(ctx: Context) {
            val mgr = AppWidgetManager.getInstance(ctx)
            val ids = mgr.getAppWidgetIds(ComponentName(ctx, LeafWidget::class.java))
            for (id in ids) mgr.updateAppWidget(id, views(ctx))
        }

        /** Android picks the layout that fits the size the widget has been given. */
        private fun views(ctx: Context): RemoteViews =
            if (Build.VERSION.SDK_INT < 31) views(ctx, small = false)
            else RemoteViews(mapOf(SizeF(120f, 80f) to views(ctx, small = true), SizeF(210f, 130f) to views(ctx, small = false), SizeF(210f, 184f) to views(ctx, small = false, step = true)))

        fun views(ctx: Context, small: Boolean, step: Boolean = false): RemoteViews {
            val v = RemoteViews(ctx.packageName, if (small) R.layout.leaf_widget_small else R.layout.leaf_widget)
            val private = AppLock.on(ctx)
            val last = if (private) null else try { Nudge.recent(ctx, 1).firstOrNull()?.third } catch (e: Exception) { null }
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
                Intent(ctx, WidgetTap::class.java).setAction(WidgetTap.PAUSE), PendingIntent.FLAG_IMMUTABLE)
            v.setOnClickPendingIntent(R.id.leaf_widget_talk, talk)
            v.setOnClickPendingIntent(R.id.leaf_widget, home)
            v.setOnClickPendingIntent(R.id.leaf_widget_pause, pause)
            // Android may redraw over the last version, so a step that was showing has to be put away.
            if (!small) v.setViewVisibility(R.id.leaf_widget_step, View.GONE)
            if (step && !private) step(ctx, v)
            return v
        }

        /** One step from today, or this week, that you can tick off right here. */
        private fun step(ctx: Context, v: RemoteViews) {
            val core = SeedRuntime.brain(ctx, Seeds.CORE) as CoreBrain
            val just = core.store.get(WidgetTap.JUST_DONE)?.split("|", limit = 3)?.takeIf { it.size == 3 && System.currentTimeMillis() - (it[1].toLongOrNull() ?: 0L) < WidgetTap.UNDO_MS }
            val next = if (just != null) null else core.db.goals().let { all -> all.firstOrNull { it.level == "day" } ?: all.firstOrNull { it.level == "week" } }
            val id = just?.get(0)?.toLongOrNull() ?: next?.id ?: return
            val title = just?.get(2) ?: next?.title ?: return
            v.setViewVisibility(R.id.leaf_widget_step, View.VISIBLE)
            v.setTextViewText(R.id.leaf_widget_step_text, if (just != null) "Done. Tap the tick to undo." else title)
            v.setImageViewResource(R.id.leaf_widget_step_tick, if (just != null) R.drawable.leaf_widget_done else R.drawable.leaf_widget_ring)
            v.setContentDescription(R.id.leaf_widget_step_tick, if (just != null) "Undo: $title" else "Done: $title")
            v.setOnClickPendingIntent(R.id.leaf_widget_step_tick, PendingIntent.getBroadcast(ctx, if (just != null) 5 else 4,
                Intent(ctx, WidgetTap::class.java).setAction(if (just != null) WidgetTap.UNDO else WidgetTap.DONE).putExtra("id", id).putExtra("title", title),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        }
    }
}

/** Taps on the widget's own buttons. Not exported, so only Leaf's widget can send them. */
class WidgetTap : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action == PAUSE) {
            val now = !Policy.paused(ctx)
            Policy.setPaused(ctx, now)
            if (now) Voice.stop()
            LeafWidget.refresh(ctx)
            return
        }
        // A widget drawn before the app lock was turned on may still have its old tick.
        if (AppLock.on(ctx)) { LeafWidget.refresh(ctx); return }
        val id = intent.getLongExtra("id", -1)
        if (id < 0) return
        val core = SeedRuntime.brain(ctx, Seeds.CORE) as CoreBrain
        if (intent.action == UNDO) {
            core.db.setGoalStatus(id, "open")
            core.store.delete(JUST_DONE)
            LeafWidget.refresh(ctx)
            return
        }
        if (intent.action != DONE) return
        core.db.setGoalStatus(id, "done")
        core.store.put(JUST_DONE, "$id|${System.currentTimeMillis()}|${intent.getStringExtra("title") ?: ""}")
        LeafWidget.refresh(ctx)
        // Leave a moment to undo, then move on to the next step.
        val wait = goAsync()
        Handler(Looper.getMainLooper()).postDelayed({ try { LeafWidget.refresh(ctx) } finally { wait.finish() } }, UNDO_MS + 200)
    }

    companion object {
        const val PAUSE = "com.ancilla.core.WIDGET_PAUSE"
        const val DONE = "com.ancilla.core.WIDGET_DONE"
        const val UNDO = "com.ancilla.core.WIDGET_UNDO"
        const val JUST_DONE = "widget:done"
        const val UNDO_MS = 8_000L
    }
}
