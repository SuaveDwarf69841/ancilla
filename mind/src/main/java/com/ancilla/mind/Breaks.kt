package com.ancilla.mind

import com.ancilla.seed.Bus
import com.ancilla.seed.Msg
import com.ancilla.seed.Nudge
import com.ancilla.seed.Offer
import com.ancilla.seed.Offers
import com.ancilla.seed.Policy
import com.ancilla.seed.Seeds
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * A quiet word when scrolling runs long and, if you switched it on, one better thing to do instead.
 * It is an ordinary nudge, so it shares the daily limit with every other part and keeps quiet hours.
 * It never takes the day's last nudge, stays silent once wind-down begins, and backs off when ignored.
 */
object Breaks {
    private const val HOUR = 3_600_000L
    private const val DAY = 24 * HOUR
    const val MAIN = "com.ancilla.mind.MainActivity"

    fun on(m: MindBrain) = m.store.get(Offers.ON) != "0"
    fun setOn(m: MindBrain, on: Boolean) = m.store.put(Offers.ON, if (on) "1" else "0")

    /** Offering something better is off until you switch it on. */
    fun offering(m: MindBrain) = m.store.get("break:offer") == "1"
    fun setOffering(m: MindBrain, on: Boolean) = m.store.put("break:offer", if (on) "1" else "0")

    fun perDay(m: MindBrain) = m.store.getLong("break:max", 2).toInt().coerceIn(1, 3)
    fun setPerDay(m: MindBrain, n: Int) = m.store.putNum("break:max", n.coerceIn(1, 3).toLong())

    // ---- the rules, kept free of Android so they can be tested

    /** Days to leave between offers: none at first, two after two ignored in a row, a week after four. */
    fun restDays(past: List<Offers.Past>): Int {
        val ignored = past.filter { it.kind != Offers.PLAIN }.takeLastWhile { !it.taken }.size
        return if (ignored < 2) 0 else if (ignored < 4) 2 else 7
    }

    /** Is there room for another break now? [today] is when today began. */
    fun room(past: List<Offers.Past>, perDay: Int, now: Long, today: Long): Boolean {
        val n = past.count { it.ts >= today }
        if (n >= perDay) return false
        val last = past.maxOfOrNull { it.ts } ?: return true
        if (now - last < HOUR * (1L shl n)) return false // an hour, then two, then four
        return now - last >= restDays(past) * DAY
    }

    /** Leans to the kinds you take up, and doesn't offer the same kind twice running when there's another. */
    fun pick(options: List<Offer>, past: List<Offers.Past>): Offer? {
        val offers = past.filter { it.kind != Offers.PLAIN }
        val last = offers.lastOrNull()?.kind
        return options.maxByOrNull { o ->
            val same = offers.filter { it.kind == o.kind }
            (same.count { it.taken } + 1.0) / (same.size + 2.0) - if (o.kind == last) 1.0 else 0.0
        }
    }

    fun words(line: String, mins: Int, offer: Offer?): String =
        line.replace("{min}", mins.toString()) + (offer?.let { " If you'd like a change: ${it.text}. Tap to start." } ?: "")

    // ---- doing it

    /** Every tick. The cheap checks come first, so usage is only read when a break could really be shown. */
    suspend fun check(m: MindBrain) {
        val ctx = m.ctx
        if (!on(m) || Offers.skippedToday(ctx) || Policy.paused(ctx) || Policy.isQuietNow(ctx) || Nudge.left(ctx) <= 1) return
        val now = System.currentTimeMillis()
        val today = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        if (now - m.store.getLong("doomscroll:last") < HOUR || !room(Offers.past(ctx), perDay(m), now, today)) return
        val mins = Habits.scrollMinutes(m)
        if (mins < m.g("scrollMinutes").toInt()) return
        offer(m, mins)
    }

    /** Shows one break. Returns whether it was shown. */
    suspend fun offer(m: MindBrain, mins: Int): Boolean {
        val ctx = m.ctx
        val body = Bus.request(ctx, Seeds.BODY, Msg.OFFER)
        if (body?.optBoolean("hush") == true) return false // winding down: Body's evening word is enough
        val pick = if (!offering(m)) null else {
            val open = Routines.list(m).filter { !it.doneToday && it.week.count { d -> d } < it.perWeek }
            val mine = open.minByOrNull { it.week.count { d -> d }.toDouble() / it.perWeek }?.let { Offer("habit", "${it.name}, still open today", MAIN) }
            val known = Bus.request(ctx, Seeds.KNOWLEDGE, Msg.OFFER)
            val goal = Bus.request(ctx, Seeds.CORE, Msg.OFFER)
            pick(Offer.list(known?.optJSONArray("offers")) + listOfNotNull(mine) + Offer.list(body?.optJSONArray("offers")) + Offer.list(goal?.optJSONArray("offers")), Offers.past(ctx))
        }
        m.store.putNum("doomscroll:last", System.currentTimeMillis())
        com.ancilla.seed.Seen.log(ctx, Seeds.MIND, "Usage", "noticed $mins minutes of scrolling")
        val line = m.playbookLine("interrupt") ?: "You've been scrolling for about {min} minutes. Still choosing this, or drifting?"
        val p = JSONObject().put("text", words(line, mins, pick)).put("kind", "doomscroll").put("break", true)
        pick?.let { p.put("offer", it.json()) }
        val shown = Bus.request(ctx, Seeds.CORE, Msg.INSIGHT, p)?.optBoolean("shown") == true
        if (shown) {
            Offers.shown(ctx, pick?.kind ?: Offers.PLAIN)
            m.journal("Interrupted a $mins-minute scroll" + (pick?.let { " and offered: ${it.text}." } ?: "."))
        }
        return shown
    }

    /** Sunday: how often you swapped scrolling for something better. */
    fun weekLine(m: MindBrain): String? {
        val since = Instant.now().toEpochMilli() - 7 * DAY
        val n = Offers.past(m.ctx).count { it.taken && it.ts >= since }
        return if (n == 0) null else "Swapped scrolling for something better $n time${if (n == 1) "" else "s"} this week."
    }
}
