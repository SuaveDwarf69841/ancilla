package com.ancilla.core

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import com.ancilla.seed.Ai
import com.ancilla.seed.Bus
import com.ancilla.seed.Mascot
import com.ancilla.seed.Msg
import com.ancilla.seed.Nudge
import com.ancilla.seed.Policy
import com.ancilla.seed.SeedRuntime
import com.ancilla.seed.Seeds
import com.ancilla.seed.Seen
import com.ancilla.seed.Text
import com.ancilla.seed.button
import com.ancilla.seed.divider
import com.ancilla.seed.heading
import com.ancilla.seed.input
import com.ancilla.seed.page
import com.ancilla.seed.row
import com.ancilla.seed.rowButton
import com.ancilla.seed.text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Everything you control: models, voice, limits, permissions, apps, backup, and what Leaf saw. */
class SettingsActivity : ComponentActivity() {
    private val core get() = SeedRuntime.brain(this, Seeds.CORE) as CoreBrain
    private lateinit var modelView: TextView
    private lateinit var voiceView: TextView
    private lateinit var appsView: TextView
    private lateinit var seenView: TextView
    private lateinit var journals: TextView
    private var pendingKind = Ai.CHAT
    private lateinit var trainedCheck: CheckBox
    private var backupPassword = ""

    private val pickModel = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        modelView.text = "Copying and loading the model… this can take a few minutes for a 3–4 GB file."
        lifecycleScope.launch {
            val msg = withContext(Dispatchers.IO) { try { Ai.importModel(this@SettingsActivity, pendingKind, uri) } catch (e: Exception) { "Failed: ${e.message}" } }
            modelView.text = msg
            refreshModel()
        }
    }

    private val askMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { refreshVoice() }

    private val saveBackup = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri == null) return@registerForActivityResult
        val pw = backupPassword
        lifecycleScope.launch {
            val r = withContext(Dispatchers.IO) { try { Backup.export(this@SettingsActivity, pw, uri) } catch (e: Exception) { "Backup failed: ${e.message}" } }
            alert(r)
        }
    }

    private val openBackup = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        val pw = backupPassword
        lifecycleScope.launch {
            val r = withContext(Dispatchers.IO) { try { Backup.restore(this@SettingsActivity, pw, uri) } catch (e: Exception) { "Restore failed: ${e.message}" } }
            alert(r)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Leaf settings"
        val col = page()
        col.text("Settings", 26f, true)
        col.text("Nothing here ever leaves the phone. Leaf has no internet permission at all.", 13f)

        // ---- models
        col.heading("AI models")
        modelView = col.text("", 13f)
        col.button("Load thinking model (Gemma 4, .litertlm)") { pendingKind = Ai.CHAT; pickModel.launch(arrayOf("*/*")) }
        col.button("Load meaning model (EmbeddingGemma, .litertlm)") { pendingKind = Ai.EMBED; pickModel.launch(arrayOf("*/*")) }
        col.button("Load my trained model (from the training kit)") { pendingKind = Ai.TRAINED; pickModel.launch(arrayOf("*/*")) }
        trainedCheck = CheckBox(this).apply {
            text = "Use my trained model for text (photos still use the thinking model)"
            isChecked = Ai.useTrained(this@SettingsActivity)
            setOnCheckedChangeListener { _, on -> Ai.setUseTrained(this@SettingsActivity, on); refreshModel() }
        }
        col.addView(trainedCheck)
        col.text(
            "Download the files on a computer or with your browser, then load them here; Leaf copies them in and runs them offline.\n" +
                "• Thinking: gemma-4-E4B-it (about 3.7 GB, best) or gemma-4-E2B-it (about 2.6 GB, faster) from huggingface.co/litert-community.\n" +
                "• Meaning: an EmbeddingGemma .litertlm from huggingface.co/litert-community.", 12f
        )

        // ---- voice
        col.divider()
        col.heading("Voice (Galaxy Buds only)")
        voiceView = col.text("", 13f)
        col.button("Allow the microphone (for Talk and \"Leaf, stop\")") { askMic.launch(Manifest.permission.RECORD_AUDIO) }
        col.button("Test Leaf's voice") {
            if (!Voice.sayIfBuds(this, "This is Leaf. You'll only ever hear me through your Buds.")) toast("Your Buds aren't connected, so Leaf stays silent.")
        }
        col.button("Choose Leaf's voice") { pickVoice() }
        col.row().apply {
            rowButton("Deeper") { Voice.setPitch(this@SettingsActivity, Voice.pitch(this@SettingsActivity) - 0.1f); sample(); refreshVoice() }
            rowButton("Normal pitch") { Voice.setPitch(this@SettingsActivity, 1f); sample(); refreshVoice() }
            rowButton("Lighter") { Voice.setPitch(this@SettingsActivity, Voice.pitch(this@SettingsActivity) + 0.1f); sample(); refreshVoice() }
        }
        col.row().apply {
            rowButton("Slower") { Voice.setRate(this@SettingsActivity, Voice.rate(this@SettingsActivity) - 0.1f); sample(); refreshVoice() }
            rowButton("Normal speed") { Voice.setRate(this@SettingsActivity, 1f); sample(); refreshVoice() }
            rowButton("Faster") { Voice.setRate(this@SettingsActivity, Voice.rate(this@SettingsActivity) + 0.1f); sample(); refreshVoice() }
        }
        col.text("Want more voices? Settings → General management → Text-to-speech → Preferred engine: Speech Services by Google → ⚙ → Install voice data → English (Australia, UK or US). Each has male voices that work offline.", 12f)
        col.button("Open text-to-speech settings") {
            try { startActivity(Intent("com.android.settings.TTS_SETTINGS")) } catch (e: Exception) { startActivity(Intent(Settings.ACTION_SETTINGS)) }
        }
        val anyHs = CheckBox(this).apply {
            text = "Also treat other Bluetooth headphones as my Buds"
            isChecked = Voice.anyHeadset(this@SettingsActivity)
            setOnCheckedChangeListener { _, on -> Voice.setAnyHeadset(this@SettingsActivity, on); refreshVoice() }
        }
        col.addView(anyHs)
        col.text(
            "Buds long-press: make Leaf your assistant, then set the Buds to Voice command.\n" +
                "1. Phone: Settings → Apps → Choose default apps → Digital assistant app → Device assistance app → Leaf.\n" +
                "2. Galaxy Wearable: Earbuds settings → Earbud controls → Touch and hold → Voice command.\n" +
                "Backups: the Talk to Leaf quick-settings tile and the home-screen widget.", 12f
        )
        col.button("Open default assistant settings") {
            try { startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)) } catch (e: Exception) {
                startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
            }
        }

        // ---- limits
        col.divider()
        col.heading("Your limits")
        col.text("Only you can change these. The parts can't, and the council can't vote on them.", 12f)
        val pause = CheckBox(this).apply {
            text = "Pause Leaf (no reading, no nudges)"
            isChecked = Policy.paused(this@SettingsActivity)
            setOnCheckedChangeListener { _, on -> Policy.setPaused(this@SettingsActivity, on) }
        }
        col.addView(pause)
        val quiet = col.input("Quiet hours, e.g. 22-7 (now ${Policy.quietStart(this)}-${Policy.quietEnd(this)})")
        val budget = col.input("Nudges per day, all parts together (now ${Policy.budget(this)})")
        budget.inputType = InputType.TYPE_CLASS_NUMBER
        col.button("Save limits") {
            quiet.text.toString().split('-').mapNotNull { it.trim().toIntOrNull() }.takeIf { it.size == 2 }?.let { Policy.setQuiet(this, it[0], it[1]) }
            budget.text.toString().toIntOrNull()?.let { Policy.setBudget(this, it) }
            toast("Saved.")
        }

        // ---- daily rhythm
        col.heading("Daily rhythm")
        for (job in Daily.JOBS) {
            val r = col.row()
            r.addView(CheckBox(this).apply {
                text = job.label
                isChecked = Daily.enabled(core, job.key)
                setOnCheckedChangeListener { _, on -> Daily.setEnabled(core, job.key, on) }
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 2f))
            val t = EditText(this).apply { hint = Daily.timeSetting(core, job.key); isSingleLine = true }
            r.addView(t, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            r.addView(android.widget.Button(this).apply {
                text = "Set"; isAllCaps = false
                setOnClickListener {
                    val v = t.text.toString().trim()
                    if (v == "auto" || Daily.parse(v) != null) { Daily.setTime(core, job.key, v); t.hint = v; t.setText(""); toast("Saved.") } else toast("Use HH:mm or auto.")
                }
            })
        }
        col.text("\"auto\" learns from your routines: the morning briefing follows your usual wake time, the evening recap comes an hour before your usual bedtime.", 12f)

        // ---- permissions per part
        col.divider()
        col.heading("What each part may read")
        for (part in Seeds.ALL) {
            col.text(Seeds.name(part), 15f, true)
            for (src in Policy.SOURCES) {
                col.addView(CheckBox(this).apply {
                    text = src
                    isChecked = Policy.allowed(this@SettingsActivity, part, src)
                    setOnCheckedChangeListener { _, on -> Policy.setAllowed(this@SettingsActivity, part, src, on) }
                })
            }
        }
        col.button("Allow usage access (screen time)") { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
        col.button("Allow Do Not Disturb control (focus and wind-down)") { startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)) }

        // ---- actions
        col.divider()
        col.heading("What Leaf may do")
        col.text("Automatic, ask first, or never. Paying, messaging other people, calls and deleting are locked to never.", 12f)
        for (t in Tools.ALL) {
            col.text("${t.name.replace('_', ' ')}: ${t.what}", 13f)
            col.row().apply {
                for (lvl in Policy.Level.values()) {
                    rowButton(lvl.name.lowercase().replace("ask", "ask first") + if (Tools.level(this@SettingsActivity, t) == lvl) " ●" else "") {
                        Policy.setLevel(this@SettingsActivity, t.name, lvl); recreate()
                    }
                }
            }
        }

        // ---- apps
        col.divider()
        col.heading("Your apps")
        appsView = col.text("", 13f)
        col.text("Show Leaf's mascot inside:", 13f)
        for ((id, label) in Mascot.APPS) {
            col.addView(CheckBox(this).apply {
                text = label
                isChecked = Mascot.enabled(this@SettingsActivity, id)
                setOnCheckedChangeListener { _, on -> Mascot.setEnabled(this@SettingsActivity, id, on) }
            })
        }
        col.text("A notice only appears in an app that already holds that kind of information, and counts toward your daily nudges.", 12f)

        // ---- backup
        col.divider()
        col.heading("Encrypted cable backup")
        col.text("Writes all of Leaf's data, encrypted with your password, to one file. Copy it to a computer over a USB cable. Nothing is uploaded.", 12f)
        col.row().apply {
            rowButton("Back up now") { askPassword { backupPassword = it; saveBackup.launch("leaf-backup-${java.time.LocalDate.now()}.zip") } }
            rowButton("Restore…") { askPassword { backupPassword = it; openBackup.launch(arrayOf("application/zip", "*/*")) } }
        }

        // ---- seen
        col.divider()
        col.heading("What Leaf saw today")
        seenView = col.text("", 12f)
        col.heading("Recent nudges")
        val nudges = col.text("", 12f)
        nudges.text = Nudge.recent(this, 15).joinToString("\n") { "${Text.stamp(it.first)}  ${it.second}: ${Text.clip(it.third, 90)}" }.ifBlank { "None yet." }

        // ---- evolution
        col.divider()
        col.heading("Evolution")
        col.text(core.store.get("lastCouncil")?.let { "Last council:\n$it" } ?: "The council hasn't met yet. It meets overnight while the phone charges.", 12f)
        col.button("Show every part's journal") { showJournals() }
        col.button("Reset all evolution") {
            AlertDialog.Builder(this).setTitle("Reset evolution?")
                .setMessage("Every part returns to its original settings, skills and playbook. Memories and data are kept.")
                .setPositiveButton("Reset") { _, _ ->
                    for (s in Seeds.ALL) Bus.send(SeedRuntime.seedContext(this, Seeds.CORE), s, Msg.RESET)
                    for ((k, _) in core.store.withPrefix("trial:")) core.store.delete(k)
                    toast("All parts reset.")
                }.setNegativeButton("Cancel", null).show()
        }
        journals = col.text("", 12f)

        col.divider()
        col.button("Leaf's app info (check: no internet permission)") {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }
    }

    override fun onResume() {
        super.onResume()
        refreshModel()
        refreshVoice()
        appsView.text = Connect.status(this).joinToString("\n")
        seenView.text = Seen.today(this).joinToString("\n") { "${Text.stamp(it.first)}  ${it.second}: ${it.third}" }.ifBlank { "Nothing read yet today." }
    }

    private fun refreshModel() {
        if (::trainedCheck.isInitialized) {
            trainedCheck.visibility = if (Ai.has(this, Ai.TRAINED)) android.view.View.VISIBLE else android.view.View.GONE
            trainedCheck.isChecked = Ai.useTrained(this)
        }
        modelView.text = buildString {
            append(if (Ai.has(this@SettingsActivity, Ai.CHAT)) "Thinking model: ${Ai.sizeMb(this@SettingsActivity, Ai.CHAT)} MB" + (if (Ai.backendUsed.isNotBlank()) " on ${Ai.backendUsed}" else "") else "Thinking model: not loaded")
            append("\n")
            if (Ai.has(this@SettingsActivity, Ai.TRAINED)) append("Trained model: ${Ai.sizeMb(this@SettingsActivity, Ai.TRAINED)} MB, " + (if (Ai.useTrained(this@SettingsActivity)) "answering text questions" else "switched off") + "\n")
            append(if (Ai.has(this@SettingsActivity, Ai.EMBED)) "Meaning model: ${Ai.sizeMb(this@SettingsActivity, Ai.EMBED)} MB" else "Meaning model: not loaded (Memory links by shared words only)")
            Ai.lastError?.let { append("\nLast problem: ").append(it) }
        }
    }

    private fun refreshVoice() {
        val mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val buds = Voice.budsName(this)
        voiceView.text = (if (buds != null) "Buds connected: $buds. Leaf will speak only to them." else "Buds not connected: Leaf stays silent and answers in text.") +
            "\nMicrophone: " + (if (mic) "allowed (only while you Talk, or while Leaf speaks to hear \"Leaf, stop\")" else "not allowed") +
            "\nVoice: " + (Voice.chosen(this) ?: "phone's default") +
            String.format(" · pitch %.1f · speed %.1f", Voice.pitch(this), Voice.rate(this))
    }

    private fun showJournals() {
        journals.text = "Gathering journals…"
        lifecycleScope.launch {
            val all = ArrayList<Triple<Long, String, String>>()
            val replies = Seeds.ALL.map { id ->
                async { id to Bus.request(SeedRuntime.seedContext(this@SettingsActivity, Seeds.CORE), id, Msg.JOURNAL, JSONObject().put("limit", 60), 6_000) }
            }.awaitAll()
            for ((id, r) in replies) {
                val arr = r?.optJSONArray("entries") ?: continue
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    all.add(Triple(o.optLong("ts"), Seeds.name(id), o.optString("text")))
                }
            }
            journals.text = if (all.isEmpty()) "No entries yet." else
                all.sortedByDescending { it.first }.take(150).joinToString("\n") { (ts, seed, t) -> "${Text.stamp(ts)}  [$seed] $t" }
        }
    }

    private fun askPassword(then: (String) -> Unit) {
        val e = EditText(this).apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD; hint = "Backup password (8+ characters)" }
        AlertDialog.Builder(this).setTitle("Backup password").setView(e)
            .setPositiveButton("OK") { _, _ ->
                val pw = e.text.toString()
                if (pw.length < 8) toast("Use at least 8 characters.") else then(pw)
            }.setNegativeButton("Cancel", null).show()
    }

    private fun sample() {
        if (!Voice.sayIfBuds(this, "This is how Leaf sounds now.")) toast("Connect your Buds to hear it. Leaf never speaks from the phone.")
    }

    private fun pickVoice() {
        Voice.voices(this) { list ->
            if (list.isEmpty()) { alert("No offline English voices are installed. Use \"Open text-to-speech settings\" to add some."); return@voices }
            val labels = (listOf("Phone's default voice") + list.map { it.label }).toTypedArray()
            val cur = Voice.chosen(this)
            val checked = list.indexOfFirst { it.name == cur }.let { if (it < 0) 0 else it + 1 }
            AlertDialog.Builder(this).setTitle("Leaf's voice")
                .setSingleChoiceItems(labels, checked) { _, which ->
                    Voice.choose(this, if (which == 0) null else list[which - 1].name)
                    sample()
                }
                .setPositiveButton("Done") { _, _ -> refreshVoice() }
                .show()
        }
    }

    private fun alert(s: String) = AlertDialog.Builder(this).setMessage(s).setPositiveButton("OK", null).show()
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}
