package com.ancilla.body

import android.os.Bundle
import android.os.SystemClock
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.ancilla.seed.Btn
import com.ancilla.seed.Look
import com.ancilla.seed.SeedRuntime
import com.ancilla.seed.Seeds
import com.ancilla.seed.Track
import com.ancilla.seed.box
import com.ancilla.seed.btn
import com.ancilla.seed.btnRow
import com.ancilla.seed.card
import com.ancilla.seed.dp
import com.ancilla.seed.feel
import com.ancilla.seed.iconButton
import com.ancilla.seed.label
import com.ancilla.seed.lp
import com.ancilla.seed.makeBtn
import com.ancilla.seed.navRow
import com.ancilla.seed.page
import com.ancilla.seed.sheet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import com.ancilla.seed.R as S

/** Today's bodyweight session: what to do, a quick way to log it, and where you are on each ladder. */
class TrainingActivity : ComponentActivity() {
    private val body get() = SeedRuntime.brain(this, Seeds.BODY) as BodyBrain
    private val hue get() = Look.part(this, Seeds.BODY)
    private lateinit var list: LinearLayout

    companion object { const val LOG = "log" }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        list = page("Training", "Four movements, each with its own ladder. Reach the top of the range on every set and you move up.", hue).box()
    }

    override fun onResume() { super.onResume(); refresh() }

    private fun refresh() {
        lifecycleScope.launch {
            val s = withContext(Dispatchers.IO) { Program.session(body) }
            draw(s)
            // Opened to log one movement straight away, like "push".
            intent.getStringExtra(LOG)?.let { move -> intent.removeExtra(LOG); s?.items?.firstOrNull { it.move == move }?.let { logSets(it) } }
        }
    }

    private fun draw(s: Program.Session?) {
        val pal = Look.p(this)
        list.removeAllViews()
        list.card(Look.tint(this, hue), top = 14) {
            val left = s?.items?.count { it.done == null } ?: 0
            label(when { s == null -> "Rest today"; left == 0 -> "All done for today"; s.returning > 0 -> "Welcome back"; s.light -> "A light session"; s.deload -> "A lighter week"; else -> "Today's session" }, 24f, face = Look.light(context))
            label(when {
                s == null -> "You're low on rest, and rest is when you get stronger. Your levels are waiting for you."
                left == 0 -> "Good work. Eat, sleep, and let it settle."
                s.returning > 0 -> "After ${s.returning} days off, an easy first session: one step easier, two sets each."
                s.light -> "One step easier than usual, because you're short on rest. It won't change your levels."
                s.deload -> "Six steady weeks done, so this week is two sets each. Your joints catch up, and you come back stronger."
                else -> "Rest 1 to 2 minutes between sets, and stop a set when your form goes."
            }, 14.5f, pal.muted).setPadding(0, dp(4), 0, 0)
        }
        if (s == null) list.card(top = 12) {
            val (name, moves) = Mobility.forDay(LocalDate.now())
            label("Ten minutes of mobility", 13.5f, hue, Look.semibold(context))
            label(name, 20f, face = Look.medium(context)).setPadding(0, dp(2), 0, dp(4))
            for (m in moves) label(cap(m), 15.5f).setPadding(0, dp(7), 0, dp(7))
        }
        for (move in Program.LADDERS.keys) movement(move, s?.items?.firstOrNull { it.move == move })
    }

    private fun movement(move: String, item: Program.Item?) {
        val pal = Look.p(this)
        val ladder = Program.LADDERS.getValue(move)
        val level = Program.level(body, move)
        val rung = item?.rung ?: ladder[level]
        list.card(top = 12) {
            label(cap(move), 13.5f, hue, Look.semibold(context))
            label(cap(rung.name), 20f, face = Look.medium(context)).setPadding(0, dp(2), 0, 0)
            if (item != null) label("${item.sets} sets of ${item.lo} to ${item.hi}${if (rung.timed) " seconds" else ""}", 14.5f, pal.muted)
            addView(Track(context, hue, (level + 1f) / ladder.size).apply { contentDescription = "Step ${level + 1} of ${ladder.size}" }, lp(-1, dp(18), top = dp(8)))
            // On an easier day the movement above is a step down, so say which step this one is.
            val easier = if (rung != ladder[level]) " (${ladder[level].name})" else ""
            label("Step ${level + 1} of ${ladder.size}$easier" + (ladder.getOrNull(level + 1)?.let { ". Next: ${it.name}" } ?: ". The top of the ladder"), 13.5f, pal.muted)
            item?.done?.let { label("Done today: $it", 14.5f, face = Look.medium(context)).setPadding(0, dp(8), 0, 0) }
            val change = Triple("Change level", Btn.TONAL) { pickLevel(move) }
            if (item == null) btnRow(change)
            else btnRow(change, Triple(if (item.done == null) "Log sets" else "Log again", if (item.done == null) Btn.PRIMARY else Btn.TONAL) { logSets(item) })
        }
    }

    /** One row a set, already filled in, so most days it's a few taps. */
    private fun logSets(item: Program.Item) {
        val pal = Look.p(this)
        val step = if (item.rung.timed) 5 else 1
        val sets = MutableList(item.sets) { item.lo }
        sheet(cap(item.rung.name), "How many ${if (item.rung.timed) "seconds" else "reps"} did you do in each set?") { d ->
            val rows = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            addView(rows, lp(-1, -2, top = dp(8)))
            fun fill() {
                rows.removeAllViews()
                for (i in sets.indices) rows.addView(LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    label("Set ${i + 1}", 16f, face = Look.medium(context)).layoutParams = lp(0, -2, 1f)
                    val n = TextView(context).apply { textSize = 24f; typeface = Look.light(context); setTextColor(pal.ink); gravity = Gravity.CENTER; text = sets[i].toString() }
                    fun add(by: Int) { sets[i] = (sets[i] + by).coerceIn(0, 300); n.text = sets[i].toString(); n.announceForAccessibility("Set ${i + 1}, ${sets[i]}") }
                    addView(iconButton(S.drawable.i_minus, "Fewer in set ${i + 1}", pal.onTonal, pal.tonal) { add(-step) }, lp(dp(48), dp(48)))
                    addView(n, lp(dp(72), -2))
                    addView(iconButton(S.drawable.i_plus, "More in set ${i + 1}", pal.onTonal, pal.tonal) { add(step) }, lp(dp(48), dp(48)))
                }, lp(-1, -2, top = dp(10)))
            }
            fill()
            rest()
            btn("Add another set", Btn.QUIET) { if (sets.size < 8) { sets.add(sets.lastOrNull() ?: item.lo); fill() } }
            btn("Save", Btn.PRIMARY) {
                val reps = sets.filter { it > 0 }
                if (reps.isNotEmpty()) { say(Program.log(body, item.move, reps)); d.dismiss(); refresh() }
            }
        }
    }

    /** A rest between sets: pick a length, and it counts down in the sheet and taps you when it's over. */
    private fun LinearLayout.rest() {
        val spot = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        addView(spot, lp(-1, -2, top = dp(14)))
        fun choose() {
            spot.removeAllViews(); spot.keepScreenOn = false
            spot.btnRow(Triple("Rest 1 min", Btn.TONAL) { spot.count(60, ::choose) }, Triple("Rest 2 min", Btn.TONAL) { spot.count(120, ::choose) })
        }
        choose()
    }

    private fun LinearLayout.count(seconds: Int, onEnd: () -> Unit) {
        val pal = Look.p(context)
        removeAllViews(); keepScreenOn = true
        val until = SystemClock.elapsedRealtime() + seconds * 1000L
        val clock = TextView(context).apply { textSize = 24f; typeface = Look.light(context); setTextColor(pal.ink); fontFeatureSettings = "tnum" }
        val track = Track(context, hue, 1f)
        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(clock, lp(0, -2, 1f))
            addView(makeBtn(context, "Skip", Btn.QUIET, null) { onEnd() }, lp(-2, -2))
        }, lp(-1, -2))
        addView(track, lp(-1, dp(18)))
        // Counting is tied to this clock being on screen, so skipping or closing the sheet ends it.
        clock.post(object : Runnable {
            override fun run() {
                if (!clock.isAttachedToWindow) return
                val left = until - SystemClock.elapsedRealtime()
                if (left > 0) {
                    val s = ((left + 999) / 1000).toInt()
                    clock.text = "%d:%02d".format(s / 60, s % 60); track.value = left / (seconds * 1000f)
                    clock.postDelayed(this, (left - 1) % 1000 + 1)
                } else {
                    clock.text = "Next set"; track.value = 0f
                    for (i in 0L..2L) clock.postDelayed({ clock.feel(done = true) }, i * 250)
                    clock.announceForAccessibility("Rest over. Next set.")
                    clock.postDelayed({ if (clock.isAttachedToWindow) onEnd() }, 8000)
                }
            }
        })
    }

    private fun pickLevel(move: String) {
        val now = Program.level(body, move)
        sheet("Where are you on ${cap(move)}?", "Pick the hardest one you can do for 5 good reps, or a 20 second hold.") { d ->
            for ((i, r) in Program.LADDERS.getValue(move).withIndex())
                navRow(if (i == now) S.drawable.i_check else S.drawable.i_workout, cap(r.name), if (i == now) "You're here" else "", if (i == now) hue else Look.p(context).muted, arrow = false) {
                    say(Program.setLevel(body, move, r.name)); d.dismiss(); refresh()
                }
        }
    }

    private fun cap(s: String) = s.replaceFirstChar { it.uppercase() }
    private fun say(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
}
