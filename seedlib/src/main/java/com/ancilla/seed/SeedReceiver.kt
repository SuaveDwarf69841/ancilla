package com.ancilla.seed

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Receives messages from sibling seeds (only apps signed with the seed key can reach it). */
class SeedReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val raw = intent.getStringExtra(Bus.EXTRA) ?: return
        val msg = SeedMessage.fromJson(raw) ?: return
        if (msg.to != context.packageName) return
        if (msg.from !in Seeds.ALL) return
        if (Bus.complete(msg)) return
        if (msg.type == Msg.RESULT) return // a late reply nobody is waiting for

        val app = context.applicationContext
        val pending = goAsync()
        scope.launch {
            try {
                val reply = withTimeoutOrNull(45_000) { SeedRuntime.dispatch(app, msg) }
                if (msg.wantReply) {
                    Bus.send(app, msg.from, Msg.RESULT, reply ?: SeedRuntime.err("no answer"), replyTo = msg.id)
                }
            } catch (e: Exception) {
                Log.w("Seed", "Failed to handle ${msg.type} from ${msg.from}", e)
                if (msg.wantReply) {
                    Bus.send(app, msg.from, Msg.RESULT, SeedRuntime.err(e.message ?: "error"), replyTo = msg.id)
                }
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
