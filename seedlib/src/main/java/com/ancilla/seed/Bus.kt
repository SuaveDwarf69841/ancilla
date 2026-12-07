package com.ancilla.seed

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class SeedMessage(
    val from: String,
    val to: String,
    val type: String,
    val payload: JSONObject,
    val id: String = UUID.randomUUID().toString(),
    val replyTo: String? = null,
    val wantReply: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("from", from)
        .put("to", to)
        .put("type", type)
        .put("payload", payload)
        .put("id", id)
        .put("wantReply", wantReply)
        .apply { if (replyTo != null) put("replyTo", replyTo) }

    companion object {
        fun fromJson(s: String): SeedMessage? = try {
            val o = JSONObject(s)
            SeedMessage(
                from = o.getString("from"),
                to = o.getString("to"),
                type = o.getString("type"),
                payload = o.optJSONObject("payload") ?: JSONObject(),
                id = o.getString("id"),
                replyTo = if (o.has("replyTo")) o.getString("replyTo") else null,
                wantReply = o.optBoolean("wantReply", false),
            )
        } catch (e: Exception) {
            null
        }
    }
}

/**
 * The seed link. Messages are explicit broadcasts addressed to one seed package and
 * protected by the signature permission, so they never reach any other app.
 * There is no network code anywhere in the seeds, and the apps do not hold the
 * INTERNET permission, so Android itself blocks any attempt to go online.
 */
object Bus {
    const val EXTRA = "com.ancilla.extra.MESSAGE"

    private val pending = ConcurrentHashMap<String, CompletableDeferred<JSONObject>>()

    /** Fire-and-forget message. */
    fun send(ctx: Context, to: String, type: String, payload: JSONObject = JSONObject(), replyTo: String? = null) {
        post(ctx, SeedMessage(ctx.packageName, to, type, payload, replyTo = replyTo))
    }

    /** Ask another seed something and wait for its answer (null on timeout). */
    suspend fun request(
        ctx: Context,
        to: String,
        type: String,
        payload: JSONObject = JSONObject(),
        timeoutMs: Long = 8_000,
    ): JSONObject? {
        if (!isInstalled(ctx, to)) return null
        val msg = SeedMessage(ctx.packageName, to, type, payload, wantReply = true)
        val deferred = CompletableDeferred<JSONObject>()
        pending[msg.id] = deferred
        return try {
            post(ctx, msg)
            withTimeoutOrNull(timeoutMs) { deferred.await() }
        } finally {
            pending.remove(msg.id)
        }
    }

    /** Called by the receiver: if this message answers one of our requests, hand it over. */
    internal fun complete(msg: SeedMessage): Boolean {
        val id = msg.replyTo ?: return false
        val d = pending.remove(id) ?: return false
        d.complete(msg.payload)
        return true
    }

    private fun post(ctx: Context, msg: SeedMessage) {
        // Locked rule: messages may only ever be addressed to one of the five seeds.
        if (msg.to !in Seeds.ALL) return
        val intent = Intent(Seeds.ACTION)
            .setPackage(msg.to)
            .addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
            .putExtra(EXTRA, msg.toJson().toString())
        ctx.sendBroadcast(intent, Seeds.PERMISSION)
    }

    fun isInstalled(ctx: Context, pkg: String): Boolean = try {
        ctx.packageManager.getPackageInfo(pkg, 0)
        true
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }

    fun installedSeeds(ctx: Context): List<String> = Seeds.ALL.filter { isInstalled(ctx, it) }
}
