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
import com.ancilla.seed.text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

class MainActivity : SeedActivity() {
    override val seedId = Seeds.BODY
    override val tagline = "Your sleep, movement, heart and food, from Samsung Health via Health Connect. Read-only, never shared outside your seeds."

    private val body get() = brain as BodyBrain
    private lateinit var today: TextView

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

    override fun onRefreshed() {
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
