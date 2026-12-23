package com.ancilla.seed

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.util.UUID

data class SeedMessage(
    val from: String,
    val to: String,
    val type: String,
    val payload: JSONObject,
    val id: String = UUID.randomUUID().toString(),
    val replyTo: String? = null,
    val wantReply: Boolean = false,
)

/**
 * The line between the five parts. All five live inside the one Leaf app, so a message is
 * handed straight from one part to another in memory: it never leaves the app, and no other
 * app on the phone can send or read one. The app does not hold the INTERNET permission,
 * so Android itself blocks any attempt to go online.
 */
object Bus {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Fire-and-forget message. */
    fun send(ctx: Context, to: String, type: String, payload: JSONObject = JSONObject(), replyTo: String? = null) {
        if (to !in Seeds.ALL) return // locked rule: only ever one of the five parts
        val msg = SeedMessage(SeedRuntime.seedOf(ctx), to, type, copy(payload), replyTo = replyTo)
        val target = SeedRuntime.seedContext(ctx, to)
        scope.launch {
            try {
                withTimeoutOrNull(45_000) { SeedRuntime.dispatch(target, msg) }
            } catch (e: Exception) {
                Log.w("Seed", "Failed to handle ${msg.type} from ${msg.from}", e)
            }
        }
    }

    /** Ask another part something and wait for its answer (null on timeout). */
    suspend fun request(
        ctx: Context,
        to: String,
        type: String,
        payload: JSONObject = JSONObject(),
        timeoutMs: Long = 8_000,
    ): JSONObject? {
        if (to !in Seeds.ALL) return null
        val msg = SeedMessage(SeedRuntime.seedOf(ctx), to, type, copy(payload), wantReply = true)
        val target = SeedRuntime.seedContext(ctx, to)
        return withTimeoutOrNull(timeoutMs) {
            withContext(Dispatchers.IO) {
                try {
                    SeedRuntime.dispatch(target, msg)?.let { copy(it) } ?: SeedRuntime.err("no answer")
                } catch (e: Exception) {
                    Log.w("Seed", "Failed to handle ${msg.type} from ${msg.from}", e)
                    SeedRuntime.err(e.message ?: "error")
                }
            }
        }
    }

    /** Each side gets its own copy, so neither can change what the other holds. */
    private fun copy(o: JSONObject): JSONObject = JSONObject(o.toString())

    /** All five parts are always present now; kept so callers read the same as before. */
    fun isInstalled(ctx: Context, seed: String): Boolean = seed in Seeds.ALL

    fun installedSeeds(ctx: Context): List<String> = Seeds.ALL
}
