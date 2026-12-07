package com.ancilla.body

import android.content.Intent
import android.provider.Settings
import android.widget.LinearLayout
import android.widget.TextView
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.lifecycleScope
import com.ancilla.seed.Metrics
import com.ancilla.seed.SeedActivity
import com.ancilla.seed.Seeds
import com.ancilla.seed.SeedRuntime
import com.ancilla.seed.Text
import com.ancilla.seed.button
import com.ancilla.seed.heading
import com.ancilla.seed.row
import com.ancilla.seed.text
import com.ancilla.seed.input
import com.ancilla.seed.rowButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

class MainActivity : SeedActivity() {
    override val seedId = Seeds.BODY
    override val tagline = "Your sleep, movement, heart and food, from Samsung Health via Health Connect. Read-only, never shared outside your seeds."

    private val body get() = brain as BodyBrain
    private lateinit var today: TextView
    private lateinit var coachView: TextView

    private val askHealth = registerForActivityResult(PermissionController.createRequestPermissionResultContract()) { granted ->
        if (granted.intersect(Health.READ).isNotEmpty()) {
            startSeed()
            syncNow()
        } else {
            toast("Body needs at least one health permission to grow.")
        }
    }

    override fun onStartPressed() {
        if (!Health.available(this)) {
            toast("Health Connect isn't available. Update it from Settings → Apps.")
            return
        }
        askHealth.launch(Health.ALL)
    }

    override fun buildDomain(col: LinearLayout) {
        col.heading("Coach")
        coachView = col.text("", 14f)
        val lr = col.row()
        lr.rowButton("+1 glass water") { log { body.handle(act("log_water", org.json.JSONObject().put("glasses", 1))) } }
        val wk = col.input("Workout: minutes and kind, e.g. 40 rowing")
        col.button("Log workout") {
            val t = wk.text.toString().trim()
            val m = Regex("\\d+").find(t)?.value?.toIntOrNull() ?: return@button
            val kind = t.replace(Regex("\\d+\\s*(min(ute)?s?)?"), "").trim().ifBlank { "workout" }
            wk.setText("")
            log { body.handle(act("log_workout", org.json.JSONObject().put("minutes", m).put("kind", kind))) }
        }
        col.text("Bedtime (HH:MM). Nightwise's plan takes over on nights it shares one.", 13f)
        val bed = col.input(body.store.get("bedtime") ?: "22:30")
        val need = col.input("Sleep need in hours (now ${body.sleepNeed()})")
        col.button("Save bedtime and sleep need") {
            bed.text.toString().trim().takeIf { Regex("^\\d{1,2}:\\d{2}$").matches(it) }?.let { body.store.put("bedtime", it.padStart(5, '0')) }
            need.text.toString().toDoubleOrNull()?.takeIf { it in 5.0..11.0 }?.let { body.store.putNum("sleepNeed", it) }
            toast("Saved."); refresh()
        }
        col.addView(android.widget.CheckBox(this).apply {
            text = "Wind-down nudge before bed"
            isChecked = body.store.get("winddown:on") != "0"
            setOnCheckedChangeListener { _, on -> body.store.put("winddown:on", if (on) "1" else "0") }
        })
        col.addView(android.widget.CheckBox(this).apply {
            text = "Turn on Do Not Disturb at wind-down (Leaf turns it off in the morning)"
            isChecked = body.store.get("winddown:dnd") == "1"
            setOnCheckedChangeListener { _, on ->
                body.store.put("winddown:dnd", if (on) "1" else "0")
                if (on && !com.ancilla.seed.Dnd.canUse(this@MainActivity))
                    startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
            }
        })

        col.heading("Today")
        today = col.text("", 14f)
        col.button("Sync now") { syncNow() }
        col.button("Open Health Connect settings") {
            try {
                startActivity(Intent("android.health.connect.action.HEALTH_HOME_SETTINGS"))
            } catch (e: Exception) {
                startActivity(Intent(Settings.ACTION_SETTINGS))
            }
        }
        col.text(
            "Tip: in Samsung Health → Settings → Health Connect, let Samsung Health share its data. " +
                "In Health Connect, also allow Leaf to 'access data in the background' so it can sync while closed.",
            13f
        )
    }

    override fun onResume() {
        super.onResume()
        if (SeedRuntime.isStarted(this)) syncNow(quiet = true)
    }

    private fun syncNow(quiet: Boolean = false) {
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                try { body.sync() } catch (e: Exception) { "Sync failed: ${e.message}" }
            }
            if (!quiet && result != "ok") toast(result)
            refresh()
        }
    }

    private fun act(tool: String, args: org.json.JSONObject) =
        com.ancilla.seed.SeedMessage(Seeds.CORE, Seeds.BODY, com.ancilla.seed.Msg.ACT, org.json.JSONObject().put("tool", tool).put("args", args))

    private fun log(block: suspend () -> org.json.JSONObject?) {
        lifecycleScope.launch {
            val r = withContext(Dispatchers.IO) { block() }
            toast(r?.optString("message") ?: "Done.")
            refresh()
        }
    }

    override fun onRefreshed() {
        lifecycleScope.launch {
            val r = withContext(Dispatchers.IO) { body.coach.readiness() }
            coachView.text = (if (r == null) "Readiness needs last night's sleep or your resting heart rate." else
                "Readiness ${r.score}/100\n${r.why}\n\n${r.plan}") + "\n\nBed tonight: ${body.coach.bedtime()}"
        }
        lifecycleScope.launch {
            val (t, last) = withContext(Dispatchers.IO) {
                body.day(LocalDate.now().toString()) to body.store.getLong("lastSync")
            }
            today.text = if (t.isEmpty()) "No data for today yet." else
                t.entries.joinToString("\n") { (k, v) -> "• ${Metrics.label(k)}: ${Metrics.fmt(k, v)}" } +
                    "\n\nSynced ${Text.ago(last)}"
        }
    }
}
