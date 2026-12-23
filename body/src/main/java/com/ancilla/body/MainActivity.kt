package com.ancilla.body

import android.app.TimePickerDialog
import android.content.Intent
import android.provider.Settings
import android.view.Gravity
import android.widget.LinearLayout
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.lifecycleScope
import com.ancilla.seed.Bars
import com.ancilla.seed.Btn
import com.ancilla.seed.Dnd
import com.ancilla.seed.Look
import com.ancilla.seed.Metrics
import com.ancilla.seed.Msg
import com.ancilla.seed.Ring
import com.ancilla.seed.SeedActivity
import com.ancilla.seed.SeedMessage
import com.ancilla.seed.SeedRuntime
import com.ancilla.seed.Seeds
import com.ancilla.seed.Text
import com.ancilla.seed.addField
import com.ancilla.seed.box
import com.ancilla.seed.btn
import com.ancilla.seed.card
import com.ancilla.seed.dp
import com.ancilla.seed.hideKeyboard
import com.ancilla.seed.label
import com.ancilla.seed.lp
import com.ancilla.seed.navRow
import com.ancilla.seed.section
import com.ancilla.seed.segmented
import com.ancilla.seed.sheet
import com.ancilla.seed.stat
import com.ancilla.seed.tiles
import com.ancilla.seed.toggle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale
import com.ancilla.seed.R as S

/** Body: how ready you are, how you've slept, what you've logged, and tonight's bedtime. */
class MainActivity : SeedActivity() {
    override val seedId = Seeds.BODY
    override val tagline = "Your sleep, movement and heart, read from Health Connect and never changed."

    private val body get() = brain as BodyBrain
    private lateinit var facts: LinearLayout
    private lateinit var tonight: LinearLayout
    private lateinit var training: LinearLayout
    private var drawn = false

    private val askHealth = registerForActivityResult(PermissionController.createRequestPermissionResultContract()) { granted ->
        if (granted.intersect(Health.READ).isNotEmpty()) {
            if (!SeedRuntime.isStarted(this)) startSeed()
            syncNow()
        } else {
            toast("Body needs at least one health permission to help.")
        }
    }

    override fun onStartPressed() {
        if (!Health.available(this)) {
            toast("Health Connect isn't available. Update it in Settings, Apps.")
            return
        }
        askHealth.launch(Health.ALL)
    }

    override fun buildDomain(col: LinearLayout) {
        facts = col.box()
        // Holds the numbers' place, so the page doesn't jump when they arrive.
        facts.card(top = 14) {
            gravity = Gravity.CENTER_HORIZONTAL
            addView(Ring(context, hue).apply { small = "Readiness" }, lp(dp(176), dp(176)))
            label("Gathering your numbers", 14.5f, Look.p(context).muted).gravity = Gravity.CENTER
        }
        training = col.box()
        col.section("Log something")
        col.card(top = 0) {
            btn("Add a glass of water", Btn.TONAL, S.drawable.i_water) { log("log_water", JSONObject().put("glasses", 1)) }
            addField("Workout, like \"40 rowing\"", S.drawable.i_plus, "Log workout") { t ->
                val m = Regex("\\d+").find(t)?.value?.toIntOrNull()
                if (m == null) toast("Start with the minutes, like \"40 rowing\".") else {
                    val kind = t.replace(Regex("\\d+\\s*(min(ute)?s?)?"), "").trim().ifBlank { "workout" }
                    hideKeyboard()
                    log("log_workout", JSONObject().put("minutes", m).put("kind", kind))
                }
            }.also { workout = it }
        }
        tonight = col.box()
        col.section("Health data")
        col.card(pad = 8, top = 0) {
            navRow(S.drawable.i_heart, "Choose what Body can read", "Sleep, steps, heart rate, food and exercise", hue) { onStartPressed() }
            navRow(S.drawable.i_settings, "Health Connect settings", "Also let Samsung Health share its data there", hue) {
                try { startActivity(Intent("android.health.connect.action.HEALTH_HOME_SETTINGS")) } catch (e: Exception) { startActivity(Intent(Settings.ACTION_SETTINGS)) }
            }
        }
    }

    private var workout: android.widget.EditText? = null

    override fun onResume() {
        super.onResume()
        if (SeedRuntime.isStarted(this)) syncNow(quiet = true)
    }

    private fun syncNow(quiet: Boolean = false) {
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { try { body.sync(everything = true) } catch (e: Exception) { "Sync failed: ${e.message}" } }
            if (!quiet && result != "ok") toast(result)
            refresh()
        }
    }

    private fun log(tool: String, args: JSONObject) {
        lifecycleScope.launch {
            val r = withContext(Dispatchers.IO) { body.handle(SeedMessage(Seeds.CORE, Seeds.BODY, Msg.ACT, JSONObject().put("tool", tool).put("args", args))) }
            toast(r?.optString("message") ?: "Done.")
            workout?.setText("")
            refresh()
        }
    }

    private class Facts(val today: Map<String, Double>, val nights: List<Pair<LocalDate, Double?>>, val ready: Coach.Readiness?, val water: Double, val last: Long, val connected: Boolean, val session: Program.Session?, val steps: Int?)

    override fun onRefreshed() {
        lifecycleScope.launch {
            // Health Connect can take seconds to answer, so show what Body already knows before asking it.
            suspend fun gather(granted: Boolean) = withContext(Dispatchers.IO) {
                val d = LocalDate.now()
                val nights = (6 downTo 0).map { i -> d.minusDays(i.toLong()).let { it to body.day(it.toString())["sleep_h"] } }
                Facts(body.day(d.toString()), nights, body.coach.readiness(), Logs.total(body, "water", d), body.store.getLong("lastSync"), granted, Program.session(body), Steps.target(body))
            }
            if (!drawn) { drawn = true; draw(gather(granted = true)) }
            val granted = withContext(Dispatchers.IO) {
                try {
                    if (!Health.available(this@MainActivity)) false else
                        HealthConnectClient.getOrCreate(this@MainActivity).permissionController.getGrantedPermissions().intersect(Health.READ).isNotEmpty()
                } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { false }
            }
            draw(gather(granted))
        }
    }

    private fun draw(f: Facts) {
        val pal = Look.p(this)
        facts.removeAllViews()
        val none = f.today.isEmpty() && f.nights.all { it.second == null }
        if (none && !f.connected) facts.card(Look.tint(this, hue), top = 14) {
            label("Connect your health data", 19f, face = Look.medium(context))
            label("Body reads sleep, steps and heart rate from Health Connect, which Samsung Health fills in. It never writes anything.", 14.5f, pal.muted).setPadding(0, dp(4), 0, 0)
            btn("Connect", Btn.PRIMARY) { onStartPressed() }
        }
        facts.card(top = 14) {
            gravity = Gravity.CENTER_HORIZONTAL
            if (f.ready != null) {
                addView(Ring(context, hue).apply { value = f.ready.score / 100f; big = f.ready.score.toString(); small = "Readiness" }, lp(dp(176), dp(176)))
                label(f.ready.plan, 19f, face = Look.medium(context)).apply { gravity = Gravity.CENTER; setPadding(dp(4), dp(4), dp(4), dp(6)) }
                label(f.ready.why.replaceFirstChar { it.uppercase() } + ".", 14f, pal.muted).gravity = Gravity.CENTER
            } else {
                addView(Ring(context, hue).apply { big = "–"; small = "Readiness" }, lp(dp(140), dp(140)))
                label("Readiness needs last night's sleep or your resting heart rate.", 14.5f, pal.muted).gravity = Gravity.CENTER
            }
        }
        fun num(k: String, fmt: String) = f.today[k]?.let { fmt.format(it) } ?: "–"
        facts.tiles(
            { stat(S.drawable.i_steps, hue, num("steps", "%,.0f"), "", f.steps?.let { "Steps, aim %,d".format(it) } ?: "Steps") { showWeek(Week.Kind.STEPS, f.steps) } },
            { stat(S.drawable.i_heart, hue, num("rhr", "%.0f"), "bpm", "Resting heart") { showWeek(Week.Kind.HEART) } },
        )
        facts.tiles(
            { stat(S.drawable.i_workout, hue, num("exercise_min", "%.0f"), "min", "Exercise") { showWeek(Week.Kind.EXERCISE) } },
            { stat(S.drawable.i_water, hue, "%.0f".format(f.water), if (f.water == 1.0) "glass" else "glasses", "Water") { showWeek(Week.Kind.WATER) } },
        )
        facts.label("Tap a number to see its week.", 13.5f, pal.muted).setPadding(dp(4), dp(8), dp(4), 0)
        if (f.nights.any { it.second != null }) {
            facts.section("Sleep this week")
            facts.card(top = 0) {
                val have = f.nights.mapNotNull { it.second }
                label("%.1f h a night".format(have.average()), 22f, face = Look.light(context)).letterSpacing = -0.02f
                label("The dashed line is your need, %.1f h.".format(body.sleepNeed()), 13.5f, pal.muted)
                addView(Bars(context, hue, f.nights.map { it.second }, f.nights.map { it.first.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault()) }, body.sleepNeed()) { "%.1f".format(it) },
                    lp(-1, dp(170), top = dp(10)))
            }
        }
        val extra = f.today.filterKeys { it !in setOf("steps", "rhr", "exercise_min", "sleep_h") }
        if (extra.isNotEmpty() || f.last > 0) facts.label(
            (extra.entries.map { (k, v) -> "${Metrics.label(k).replaceFirstChar { it.uppercase() }} ${Metrics.fmt(k, v)}" } + "Synced ${Text.ago(f.last)}").joinToString(", "),
            13.5f, pal.muted).setPadding(dp(4), dp(12), dp(4), 0)

        training.removeAllViews()
        training.section("Training")
        training.card(pad = 8, top = 0) {
            val s = f.session
            val left = s?.items?.count { it.done == null } ?: 0
            navRow(S.drawable.i_workout, when { s == null -> "Rest day"; left == 0 -> "All done for today"; s.returning > 0 -> "Welcome back, an easy one"; s.light -> "A light session"; s.deload -> "A lighter week"; else -> "Today's session" },
                s?.items?.joinToString(", ") { it.rung.name }?.replaceFirstChar { it.uppercase() } ?: "You're low on rest, so let today be easy", hue) {
                startActivity(Intent(this@MainActivity, TrainingActivity::class.java))
            }
        }

        tonight.removeAllViews()
        tonight.section("Tonight")
        tonight.card(pad = 8, top = 0) {
            navRow(S.drawable.i_sleep, "Bed at ${body.coach.bedtime()}", if (body.store.get("app:bedtimeDate") == LocalDate.now().toString()) "Set by Nightwise tonight" else "Tap to change", hue) { pickBedtime() }
            navRow(S.drawable.i_clock, "Sleep need, %.1f hours".format(body.sleepNeed()), "What readiness is measured against", hue) { pickNeed() }
            val pads = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), 0, dp(10), dp(6)) }
            pads.toggle("Wind-down nudge", "A quiet word before bed.", body.store.get("winddown:on") != "0") { body.store.put("winddown:on", if (it) "1" else "0") }
            pads.toggle("Do Not Disturb at wind-down", "Leaf turns it off again in the morning.", body.store.get("winddown:dnd") == "1") { on ->
                body.store.put("winddown:dnd", if (on) "1" else "0")
                if (on && !Dnd.canUse(this@MainActivity)) { toast("Allow Leaf in the list that opens."); startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)) }
            }
            addView(pads)
        }
    }

    /** The last seven days of one number, and how they compare with your usual. */
    private fun showWeek(kind: Week.Kind, aim: Int? = null) {
        lifecycleScope.launch {
            val w = withContext(Dispatchers.IO) { Week.of(body, kind) }
            if (w.days.all { it.second == null }) { toast("Nothing recorded this week."); return@launch }
            sheet(kind.title, "The last seven days") {
                val pal = Look.p(context)
                w.average?.let { label(kind.headline(it), 26f, face = Look.light(context)).apply { letterSpacing = -0.02f; setPadding(0, dp(4), 0, 0) } }
                val lines = listOfNotNull(
                    Week.compare(kind, w.average, w.before),
                    if (kind.soFar && w.average != null) "Today isn't in the average yet." else null,
                    if (aim != null) "The dashed line is your aim, %,d.".format(aim) else if (w.before != null) "The dashed line is your usual." else null)
                if (lines.isNotEmpty()) label(lines.joinToString(" "), 14.5f, pal.muted).setPadding(0, dp(2), 0, 0)
                addView(Bars(context, hue, w.days.map { it.second }, w.days.map { it.first.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault()) }, aim?.toDouble() ?: w.before) { kind.short(it) },
                    lp(-1, dp(190), top = dp(14)))
            }
        }
    }

    private fun pickBedtime() {
        val b = body.coach.bedtime()
        TimePickerDialog(this, { _, h, m -> body.store.put("bedtime", "%02d:%02d".format(h, m)); refresh() }, b.hour, b.minute, true).show()
    }

    private fun pickNeed() {
        sheet("How much sleep do you need?", "Most adults do best with 7 to 9 hours.") { d ->
            val now = "%.1f".format(Locale.US, body.sleepNeed())
            segmented((listOf("7.0", "7.5", "8.0", "8.5", "9.0") + now).distinct().sortedBy { it.toDouble() }.map { it to it.removeSuffix(".0") }, now) {
                body.store.putNum("sleepNeed", it.toDouble()); d.dismiss(); refresh()
            }
        }
    }
}
