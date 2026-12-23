package com.ancilla.seed

import android.app.Activity
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/**
 * Something small and better to do than scrolling: a few quiz cards, an open habit, a bit of
 * training, the next step on a project. Parts answer Msg.OFFER with these; Mind picks one.
 * This keeps the record of what was offered and what you took up. It stays in Mind's encrypted store.
 */
data class Offer(val kind: String, val text: String, val open: String, val show: String = "") {
    fun json(): JSONObject = JSONObject().put("kind", kind).put("text", text).put("open", open).put("show", show)

    companion object {
        fun from(o: JSONObject) = Offer(o.optString("kind"), o.optString("text"), o.optString("open"), o.optString("show"))
        fun list(a: JSONArray?): List<Offer> = (0 until (a?.length() ?: 0)).mapNotNull { a!!.optJSONObject(it)?.let(::from) }
            .filter { it.kind.isNotBlank() && it.text.isNotBlank() && it.open.isNotBlank() }
    }
}

object Offers {
    /** On the intent of a screen opened from an offer: which kind it was. */
    const val EXTRA = "leafOffer"
    const val ON = "doomscroll:on"
    const val PLAIN = "plain" // a scroll break with nothing offered
    private const val LOG = "break:log"
    private const val SKIP = "break:skip"

    data class Past(val ts: Long, val kind: String, val taken: Boolean)

    private fun store(ctx: Context) = SeedStore.get(ctx.applicationContext, Seeds.MIND)

    fun past(ctx: Context): List<Past> {
        val a = try { JSONArray(store(ctx).get(LOG) ?: "[]") } catch (e: Exception) { JSONArray() }
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { Past(it.optLong("ts"), it.optString("kind"), it.optBoolean("taken")) }
    }

    private fun save(ctx: Context, l: List<Past>) = store(ctx).put(LOG,
        JSONArray(l.takeLast(60).map { JSONObject().put("ts", it.ts).put("kind", it.kind).put("taken", it.taken) }).toString())

    @Synchronized fun shown(ctx: Context, kind: String) = save(ctx, past(ctx) + Past(System.currentTimeMillis(), kind, false))

    /** Any screen of Leaf that just opened. Counts as taken up when it came from an offer. */
    fun opened(a: Activity) { a.intent?.getStringExtra(EXTRA)?.let { taken(a, it) } }

    @Synchronized private fun taken(ctx: Context, kind: String) {
        val l = past(ctx)
        val i = l.indexOfLast { it.kind == kind }
        if (i >= 0 && !l[i].taken) save(ctx, l.toMutableList().also { it[i] = l[i].copy(taken = true) })
    }

    fun skippedToday(ctx: Context) = store(ctx).get(SKIP) == LocalDate.now().toString()

    fun intent(ctx: Context, o: Offer): Intent = Intent().setClassName(ctx.applicationContext, o.open).putExtra(EXTRA, o.kind)
        .apply { if (o.show.isNotBlank()) putExtra("show", o.show) }

    /** The buttons on a scroll break, so stopping it never needs a trip into Settings. */
    fun buttons(ctx: Context): List<Pair<String, Intent>> = listOf("Not today" to SKIP_TODAY, "Turn off" to TURN_OFF)
        .map { (label, action) -> label to Intent(ctx.applicationContext, OfferReceiver::class.java).setAction(action) }

    internal const val SKIP_TODAY = "com.ancilla.seed.OFFER_SKIP_TODAY"
    internal const val TURN_OFF = "com.ancilla.seed.OFFER_TURN_OFF"

    internal fun answer(ctx: Context, action: String?) {
        when (action) {
            SKIP_TODAY -> store(ctx).put(SKIP, LocalDate.now().toString())
            TURN_OFF -> store(ctx).put(ON, "0")
        }
    }
}

/** "Not today" and "Turn off" on a scroll break. Only Leaf's own notification can call it. */
class OfferReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        Offers.answer(ctx, intent.action)
        val id = intent.getIntExtra("notificationId", -1)
        if (id >= 0) ctx.getSystemService(NotificationManager::class.java)?.cancel(id)
    }
}
