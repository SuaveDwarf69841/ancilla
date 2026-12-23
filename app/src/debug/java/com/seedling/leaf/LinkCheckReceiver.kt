package com.seedling.leaf

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.ancilla.core.Business
import com.ancilla.core.Connect
import com.ancilla.core.CoreBrain
import com.ancilla.core.People
import com.ancilla.core.Tools
import com.ancilla.seed.Policy
import com.ancilla.seed.SeedRuntime
import com.ancilla.seed.Seeds
import kotlinx.coroutines.runBlocking
import org.json.JSONObject

/** Debug builds only: lets .github/scripts/link_check.py look at the links with your other apps, and ask Leaf for things a person would ask for. */
class LinkCheckReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val pending = goAsync()
        Thread {
            try { runBlocking { run(ctx.applicationContext, intent) } } catch (e: Throwable) { Log.e(TAG, "problem", e) }
            Log.i(TAG, "end ${intent.getStringExtra("tag")}")
            pending.finish()
        }.start()
    }

    private suspend fun run(ctx: Context, intent: Intent) {
        for (id in Seeds.ALL) SeedRuntime.start(SeedRuntime.seedContext(ctx, id))
        val core = SeedRuntime.brain(ctx, Seeds.CORE) as CoreBrain
        when (intent.getStringExtra("do")) {
            "quiet" -> { Policy.setQuiet(ctx, 0, 0); core.store.put("setup:hidden", "1") }
            // The same call the model makes, so the asking is the real thing.
            "tool" -> Log.i(TAG, "said ${Tools.handle(ctx, JSONObject(String(android.util.Base64.decode(intent.getStringExtra("call"), android.util.Base64.DEFAULT))))}")
        }
        Connect.check(ctx, core, now = true)
        for (app in Connect.APPS) {
            val l = Connect.look(ctx, app)
            Log.i(TAG, "look " + JSONObject().put("app", app.id).put("state", l.state.name).put("head", l.head).put("help", l.help)
                .put("asking", Connect.pending(ctx, app)?.why ?: "").put("waiting", l.waiting.joinToString("; ")).put("data", Connect.data(ctx, app.id)))
        }
        Log.i(TAG, "brief ${JSONObject().put("lines", Connect.briefLines(ctx, "morning")).put("bas", Business.bas(ctx)?.toString() ?: "").put("people", People.count(ctx))
            .put("asked", Tools.pending(ctx).joinToString("; ") { it.summary }).put("can", Connect.canWrite(ctx))}")
        for ((_, t) in core.store.journalList(12)) Log.i(TAG, "journal ${t.lineSequence().first()}")
    }

    private companion object { const val TAG = "LeafLinks" }
}
