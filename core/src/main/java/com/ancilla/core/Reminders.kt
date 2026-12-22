package com.ancilla.core

import android.content.Context
import com.ancilla.seed.Later
import com.ancilla.seed.Nudge
import com.ancilla.seed.Policy
import com.ancilla.seed.Rhythm
import com.ancilla.seed.Seeds
import org.json.JSONObject

/** Reminders you ask for. They go off at their minute even while the phone sleeps, and survive a restart. */
object Reminders {
    const val KIND = "reminder"

    fun add(ctx: Context, minutes: Long, text: String) {
        val now = System.currentTimeMillis()
        Later.add(ctx, "$KIND-$now", now + minutes * 60_000L, KIND, JSONObject().put("text", text.take(300)))
    }

    /** Shows a due reminder. While Leaf is paused it is kept, and shown when you turn Leaf back on. */
    fun fire(ctx: Context, item: Later.Item): Boolean {
        if (Policy.paused(ctx)) return false
        val text = Rhythm.lateText(item.data.optString("text", "Reminder"), item.at, System.currentTimeMillis())
        // The same number each time, so a reminder can never show twice.
        Nudge.post(ctx, Seeds.CORE, text, kind = "reminder", urgent = true, noteId = item.id.hashCode() and 0xFFFFFF)
        Voice.sayIfBuds(ctx, text)
        return true
    }
}
