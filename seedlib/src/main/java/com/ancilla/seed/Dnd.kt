package com.ancilla.seed

import android.app.NotificationManager
import android.content.Context

/** Do Not Disturb, used only if you granted access and turned it on for focus or wind-down. */
object Dnd {
    fun canUse(ctx: Context) = ctx.getSystemService(NotificationManager::class.java)?.isNotificationPolicyAccessGranted == true

    fun on(ctx: Context, owner: String): Boolean {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return false
        if (!nm.isNotificationPolicyAccessGranted) return false
        if (nm.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL) return false // you already set it; leave it alone
        nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
        Policy.store(ctx).put("dndBy", owner)
        return true
    }

    /** Only undoes Do Not Disturb that Leaf itself turned on. */
    fun off(ctx: Context, owner: String) {
        val st = Policy.store(ctx)
        if (st.get("dndBy") != owner) return
        st.delete("dndBy")
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        if (nm.isNotificationPolicyAccessGranted && nm.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_PRIORITY)
            nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
    }
}
