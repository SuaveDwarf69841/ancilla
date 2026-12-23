package com.ancilla.core

import android.Manifest
import android.app.TimePickerDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import com.ancilla.seed.Ai
import com.ancilla.seed.AppLock
import com.ancilla.seed.Btn
import com.ancilla.seed.Look
import com.ancilla.seed.Mascot
import com.ancilla.seed.Nudge
import com.ancilla.seed.Policy
import com.ancilla.seed.SeedRuntime
import com.ancilla.seed.Seeds
import com.ancilla.seed.Seen
import com.ancilla.seed.Text
import com.ancilla.seed.box
import com.ancilla.seed.btn
import com.ancilla.seed.btnRow
import com.ancilla.seed.card
import com.ancilla.seed.dp
import com.ancilla.seed.input
import com.ancilla.seed.label
import com.ancilla.seed.navRow
import com.ancilla.seed.page
import com.ancilla.seed.section
import com.ancilla.seed.segmented
import com.ancilla.seed.sheet
import com.ancilla.seed.toggle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.ancilla.seed.R as S

/**
 * Everything you control. The first page lists the areas; each opens as its own page
 * (the same activity with a [SECTION]).
 */
class SettingsActivity : ComponentActivity() {
    companion object { const val SECTION = "section" }

    private val core get() = SeedRuntime.brain(this, Seeds.CORE) as CoreBrain
    private val pal get() = Look.p(this)
    private lateinit var body: LinearLayout
    private var section = ""
    private var pendingKind = Ai.CHAT
    private var busy = ""
    private var backupPassword = ""

    private val pickModel = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        busy = "Copying and loading the model. This can take a few minutes for a 3 to 4 GB file."
        draw()
        lifecycleScope.launch {
            val msg = withContext(Dispatchers.IO) { try { Ai.importModel(this@SettingsActivity, pendingKind, uri) } catch (e: Exception) { "Failed: ${e.message}" } }
            busy = ""; draw(); alert(msg)
        }
    }

    private val askMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { draw() }

    private val saveBackup = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri == null) return@registerForActivityResult
        // Android may have closed Leaf while you chose a place; then the password is asked for again.
        if (backupPassword.isEmpty()) newPassword { save(uri) } else save(uri)
    }

    private val openBackup = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) sheet("Backup password", "The one you chose when you saved it.") { d ->
            val e = passwordField("Password")
            btn("Check the backup", Btn.PRIMARY) { d.dismiss(); check(uri, e.text.toString()) }
        }
    }

    private class Area(val key: String, val icon: Int, val title: String, val sub: String, val now: () -> String, val build: LinearLayout.() -> Unit)

    private val areas by lazy {
        listOf(
            Area("models", S.drawable.i_model, "AI models", "Leaf thinks with models you load from a file. They run offline.", {
                if (Ai.canThink(this)) "Thinking model loaded" else "No thinking model yet" }) { models() },
            Area("voice", S.drawable.i_play, "Voice", "Leaf only ever speaks through your Buds.", { Voice.budsName(this)?.let { "$it connected" } ?: "Buds not connected" }) { voice() },
            Area("limits", S.drawable.i_bell, "Nudges and quiet hours", "Only you can change these. The parts can't, and the council can't vote on them.", {
                "Up to ${Policy.budget(this)} a day, quiet ${hour(Policy.quietStart(this))} to ${hour(Policy.quietEnd(this))}" }) { limits() },
            Area("rhythm", S.drawable.i_clock, "Daily rhythm", "\"Auto\" learns from you: the briefing follows your usual wake time, and the recap comes an hour before bed.", {
                "${Daily.JOBS.count { Daily.enabled(core, it.key) }} of ${Daily.JOBS.size} on" }) { rhythm() },
            Area("reads", S.drawable.i_eye, "What each part may read", "Turn anything off and that part stops reading it straight away.", { "Health, screen time, location and apps" }) { reads() },
            Area("actions", S.drawable.i_shield, "What Leaf may do", "Paying, messaging other people, calling and deleting are locked off for good.", {
                "${Tools.ALL.count { Tools.level(this, it) == Policy.Level.ASK }} ask first" }) { actions() },
            Area("privacy", S.drawable.i_lock, "Privacy", "Who can see what Leaf knows on this phone.", {
                if (AppLock.on(this)) "Leaf is locked when you leave it" else "App lock off" }) { privacy() },
            Area("apps", S.drawable.i_apps, "Your apps", "Leaf can read from the apps you made, and appear inside them with a short notice.", {
                "${Connect.APPS.count { Connect.installed(this, it) != null }} of ${Connect.APPS.size} installed" }) { apps() },
            Area("backup", S.drawable.i_backup, "Backup", "Everything Leaf knows, encrypted with your password, in one file you keep. Nothing is uploaded.", {
                Backup.lastSaved(this).let { if (it == 0L) "Not saved yet" else "Last saved ${Text.ago(it)}" } }) { backup() },
            Area("seen", S.drawable.i_journal, "What Leaf saw", "Every reading from today and every recent nudge.", { "${Seen.today(this).size} readings today" }) { seen() },
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        section = intent.getStringExtra(SECTION) ?: ""
        val area = areas.firstOrNull { it.key == section }
        body = page(area?.title ?: "Settings", area?.sub ?: "Leaf has no internet permission, so nothing here can leave the phone.").box()
    }

    override fun onResume() { super.onResume(); draw() }

    private fun draw() {
        body.removeAllViews()
        val area = areas.firstOrNull { it.key == section }
        if (area != null) { area.build(body); return }
        body.card(pad = 8, top = 14) {
            for (a in areas) navRow(a.icon, a.title, a.now()) { startActivity(Intent(this@SettingsActivity, SettingsActivity::class.java).putExtra(SECTION, a.key)) }
        }
        body.card(pad = 8, top = 14) {
            navRow(S.drawable.i_growth, "Growth and reset", "What changed, the council, every journal") { startActivity(Intent(this@SettingsActivity, GrowthActivity::class.java)) }
            navRow(S.drawable.i_phone, "Android's app info", "Check for yourself: no internet permission") {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            }
        }
        val v = try { packageManager.getPackageInfo(packageName, 0) } catch (e: Exception) { null }
        body.label("Leaf ${v?.versionName ?: ""}, build ${v?.longVersionCode ?: ""}", 13f, pal.muted).apply { gravity = android.view.Gravity.CENTER; setPadding(0, dp(20), 0, 0) }
    }

    private fun LinearLayout.fine(s: String) = label(s, 13.5f, pal.muted).apply { setPadding(0, dp(8), 0, 0); setTextIsSelectable(true) }

    // ---- models

    private fun LinearLayout.model(kind: String, name: String, what: String, file: String) {
        val has = Ai.has(this@SettingsActivity, kind)
        card(top = 12) {
            label(name, 18f, face = Look.semibold(context))
            label(if (has) "Loaded, ${"%,d".format(Ai.sizeMb(context, kind))} MB" + (if (kind == Ai.CHAT && Ai.backendUsed.isNotBlank()) ", running on ${Ai.backendUsed}" else "") else "Not loaded", 14f, if (has) pal.primary else pal.muted, Look.medium(context))
            label(what, 14.5f, pal.muted).setPadding(0, dp(6), 0, 0)
            if (kind == Ai.TRAINED && has) toggle("Use it for text", "Photos still use the thinking model.", Ai.useTrained(context)) { Ai.setUseTrained(context, it); draw() }
            btn(if (has) "Replace" else "Load from a file", if (has || kind != Ai.CHAT) Btn.TONAL else Btn.PRIMARY, S.drawable.i_file) { pendingKind = kind; pickModel.launch(arrayOf("*/*")) }
            fine(file)
        }
    }

    private fun LinearLayout.models() {
        if (busy.isNotEmpty()) card(Look.wash(pal.primary, pal.surface, 0.12f), top = 12) { label(busy, 15f, face = Look.medium(context)) }
        model(Ai.CHAT, "Thinking model", "Leaf's mind: talking, photos, planning and briefings.",
            "On a computer or in your browser, get gemma-4-E4B-it (about 3.7 GB, best) or gemma-4-E2B-it (about 2.6 GB, faster) as a .litertlm file from huggingface.co/litert-community.")
        model(Ai.EMBED, "Meaning model", "Links memories by what they mean, not just by shared words. Optional.", "An EmbeddingGemma .litertlm file from huggingface.co/litert-community.")
        model(Ai.TRAINED, "Your trained model", "A thinking model you trained yourself with the training kit. Optional.", "The .litertlm file the training notebook makes.")
        Ai.lastError?.let { e -> card(top = 12) { label("Last problem", 16f, face = Look.semibold(context)); fine(e) } }
    }

    // ---- voice

    private fun LinearLayout.voice() {
        val a = this@SettingsActivity
        val mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        card(pad = 8, top = 12) {
            navRow(S.drawable.i_play, "Leaf's voice", Voice.chosen(a) ?: "The phone's default voice") { pickVoice() }
            navRow(S.drawable.i_mic, "Microphone", if (mic) "Allowed. It's only on while you talk or while Leaf speaks." else "Tap to allow, so you can talk to Leaf") { if (!mic) askMic.launch(Manifest.permission.RECORD_AUDIO) else toast("Already allowed.") }
        }
        card(top = 12) {
            fun nudge(name: String, value: Float, less: String, more: String, set: (Float) -> Unit) {
                label("$name %.1f".format(value), 16f, face = Look.medium(context)).setPadding(0, dp(6), 0, 0)
                btnRow(
                    Triple(less, Btn.TONAL) { set(value - 0.1f); sample(); draw() },
                    Triple("Normal", Btn.TONAL) { set(1f); sample(); draw() },
                    Triple(more, Btn.TONAL) { set(value + 0.1f); sample(); draw() },
                )
            }
            nudge("Pitch", Voice.pitch(a), "Deeper", "Lighter") { Voice.setPitch(a, it) }
            nudge("Speed", Voice.rate(a), "Slower", "Faster") { Voice.setRate(a, it) }
            btn("Hear it", Btn.PRIMARY, S.drawable.i_play) { sample() }
        }
        card(top = 12) { toggle("Use other Bluetooth headphones too", "Leaf treats them like your Buds.", Voice.anyHeadset(a)) { Voice.setAnyHeadset(a, it); draw() } }
        section("Hands-free")
        card(top = 0) {
            toggle("Keep the conversation going", "Leaf answers in your Buds, then listens again until you say \"Leaf, stop\". It works with the screen off.", Talk.wanted(a)) { Talk.setWanted(a, it) }
            label("Stop listening after a quiet spell of", 15.5f, face = Look.medium(context)).setPadding(0, dp(10), 0, dp(8))
            segmented(Talk.LIMITS.map { "$it" to "$it min" }, "${Talk.limit(a)}") { Talk.setLimit(a, it.toInt()) }
            fine("While you follow a step-by-step guide it waits 30 minutes, so you can work between steps.")
            fine(if (PhoneEars.onPhone(a)) "Your phone turns your speech into text by itself. Your voice never leaves it." else PhoneEars.NOT_ON_PHONE)
        }
        section("More voices")
        card(top = 0) {
            label("In Android's text-to-speech settings, choose Speech Services by Google, then install English voices for Australia, the UK or the US. Each has male voices that work offline.", 14.5f, pal.muted)
            btn("Open text-to-speech settings") { try { startActivity(Intent("com.android.settings.TTS_SETTINGS")) } catch (e: Exception) { startActivity(Intent(Settings.ACTION_SETTINGS)) } }
        }
        section("Long-press your Buds to talk")
        card(top = 0) {
            label("1. Make Leaf the phone's assistant: Settings, Apps, Choose default apps, Digital assistant app, Device assistance app, Leaf.\n\n2. In Galaxy Wearable: Earbuds settings, Earbud controls, Touch and hold, Voice command.\n\nThe Talk to Leaf quick-settings tile and the home-screen widget work too.", 14.5f, pal.muted)
            btn("Open assistant settings") { try { startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)) } catch (e: Exception) { startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)) } }
        }
    }

    private fun sample() { if (!Voice.sayIfBuds(this, "Leaf here. This is how I'll sound. If it grates, there are others.") { alert(Talk.NO_VOICE) }) toast("Connect your Buds to hear it. Leaf never speaks from the phone.") }

    private fun pickVoice() = Voice.voices(this) { list ->
        if (list.isEmpty()) { alert("No offline English voices are installed yet. \"More voices\" below shows how to add some."); return@voices }
        val cur = Voice.chosen(this)
        sheet("Leaf's voice", "Tap one to hear it through your Buds.") { d ->
            for ((name, label) in listOf<Pair<String?, String>>(null to "The phone's default voice") + list.map { it.name to it.label })
                navRow(if (name == cur) S.drawable.i_check else S.drawable.i_play, label, hue = if (name == cur) pal.primary else pal.muted, arrow = false) {
                    Voice.choose(this@SettingsActivity, name); sample(); d.dismiss(); draw()
                }
        }
    }

    // ---- limits

    private fun hour(h: Int) = "%02d:00".format(h)

    private fun LinearLayout.limits() {
        val a = this@SettingsActivity
        card(top = 12) {
            label("Nudges a day", 17f, face = Look.semibold(context))
            label("All five parts share this. Reminders and timers you ask for don't count.", 14f, pal.muted)
            val n = Policy.budget(a)
            val opts = (listOf(0, 2, 4, 6, 8) + n).distinct().sorted()
            segmented(opts.map { it.toString() to if (it == 0) "None" else it.toString() }, n.toString()) { Policy.setBudget(a, it.toInt()) }
        }
        card(top = 12) {
            label("Quiet hours", 17f, face = Look.semibold(context))
            val s = Policy.quietStart(a); val e = Policy.quietEnd(a)
            btnRow(
                Triple("From ${hour(s)}", Btn.TONAL) { pickTime(s, 0) { h, _ -> Policy.setQuiet(a, h, Policy.quietEnd(a)); draw() } },
                Triple("Until ${hour(e)}", Btn.TONAL) { pickTime(e, 0) { h, _ -> Policy.setQuiet(a, Policy.quietStart(a), h); draw() } },
            )
            fine("Quiet hours start and end on the hour.")
        }
        card(top = 12) { toggle("Pause Leaf", "No reading and no nudges.", Policy.paused(a)) { Policy.setPaused(a, it); if (it) Voice.stop(); LeafWidget.refresh(a) } }
    }

    private fun pickTime(h: Int, m: Int, then: (Int, Int) -> Unit) = TimePickerDialog(this, { _, hh, mm -> then(hh, mm) }, h, m, true).show()

    // ---- rhythm

    private fun LinearLayout.rhythm() {
        for (job in Daily.JOBS) card(top = 12) {
            toggle(job.label, "", Daily.enabled(core, job.key)) { Daily.setEnabled(core, job.key, it); draw() }
            if (Daily.enabled(core, job.key)) {
                val now = Daily.timeSetting(core, job.key)
                val pick = { val t = Daily.parse(now) ?: java.time.LocalTime.of(7, 0); pickTime(t.hour, t.minute) { h, m -> Daily.setTime(core, job.key, "%02d:%02d".format(h, m)); draw() } }
                if (job.defaultTime == "auto") segmented(listOf("auto" to "Auto", "set" to if (now == "auto") "Set a time" else now), if (now == "auto") "auto" else "set") {
                    if (it == "auto") { Daily.setTime(core, job.key, "auto"); draw() } else pick()
                } else btn("At $now", Btn.TONAL, S.drawable.i_clock) { pick() }
            }
        }
    }

    // ---- what the parts may read

    private fun LinearLayout.reads() {
        val a = this@SettingsActivity
        for (part in Seeds.ALL) card(top = 12) {
            label(Seeds.name(part), 18f, Look.part(context, part), Look.semibold(context))
            for (src in Policy.SOURCES) toggle(if (src == Policy.USAGE) "Screen time" else src.replaceFirstChar { it.uppercase() }, "", Policy.allowed(a, part, src)) { Policy.setAllowed(a, part, src, it) }
        }
        section("Android's own permissions")
        card(pad = 8, top = 0) {
            navRow(S.drawable.i_phone, "Usage access", "For screen time and gentle scroll breaks") { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
            navRow(S.drawable.i_sleep, "Do Not Disturb control", "For focus blocks and winding down") { startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)) }
        }
    }

    // ---- what Leaf may do

    private fun LinearLayout.actions() {
        val names = mapOf(Policy.Level.AUTO to "Go ahead", Policy.Level.ASK to "Ask first", Policy.Level.NEVER to "Never")
        for (t in Tools.ALL) card(top = 10) {
            label(t.shown.replaceFirstChar { it.uppercase() }, 16f, face = Look.medium(context))
            segmented(Policy.Level.values().map { it.name to names.getValue(it) }, Tools.level(context, t).name) { Policy.setLevel(context, t.name, Policy.Level.valueOf(it)) }
        }
    }

    // ---- privacy

    private fun LinearLayout.privacy() {
        val a = this@SettingsActivity
        card(top = 12) {
            toggle("Lock Leaf", "Asks for your fingerprint, face or phone PIN when you open Leaf.", AppLock.on(a)) { on -> lock(on) }
            fine("While it's on, the home-screen widget and the picture in your recent apps don't show anything private. Coming back within a minute doesn't ask again.")
        }
        card(top = 12) {
            toggle("Keep Leaf off the lock screen", "Notifications wait until you unlock the phone. Reminders still make their sound.", Policy.hideWhenLocked(a)) { Policy.setHideWhenLocked(a, it) }
        }
        section("Always on")
        card(top = 0) {
            for ((head, text) in listOf(
                "Encrypted on this phone" to "Everything Leaf remembers is stored with a key only this phone has.",
                "No internet and no phone backups" to "Leaf can't go online, and Android doesn't copy its data to the cloud or a new phone. Something only leaves Leaf when you save a backup, share it, or approve it for one of your apps.",
                "Photos aren't kept" to "Leaf's copy of a photo is deleted once it has answered.",
            )) {
                label(head, 16f, face = Look.medium(context)).setPadding(0, dp(6), 0, 0)
                label(text, 14.5f, pal.muted).setPadding(0, 0, 0, dp(6))
            }
        }
    }

    private fun lock(on: Boolean) {
        if (!on) { AppLock.set(this, false); LeafWidget.refresh(this); draw(); return }
        if (!AppLock.canUse(this)) { draw(); alert("Set a screen lock on your phone first, such as a PIN or fingerprint. Leaf uses the same one."); return }
        // Only switched on once it has worked, so you can't lock yourself out.
        try {
            AppLock.ask(this, "Lock Leaf") { ok, why ->
                if (ok) { AppLock.set(this, true); LeafWidget.refresh(this) } else if (why.isNotBlank()) toast(why)
                draw()
            }
        } catch (e: Exception) { draw(); alert("Your phone couldn't ask for your fingerprint, face or PIN, so the lock stays off.") }
    }

    // ---- apps

    private fun LinearLayout.apps() {
        val status = Connect.status(this@SettingsActivity)
        for ((i, app) in Connect.APPS.withIndex()) card(top = 12) {
            label(app.label, 18f, face = Look.semibold(context))
            label(status.getOrElse(i) { "" }.substringAfter(": ").replaceFirstChar { it.uppercase() }, 14f, pal.muted)
            toggle("Show Leaf inside it", "", Mascot.enabled(context, app.id)) { Mascot.setEnabled(context, app.id, it) }
        }
        fine("A notice only appears in an app that already holds that kind of information, and it counts toward your daily nudges.")
    }

    // ---- backup

    private fun LinearLayout.backup() {
        if (busy.isNotEmpty()) { card(Look.wash(pal.primary, pal.surface, 0.12f), top = 12) { label(busy, 15f, face = Look.medium(context)) }; return }
        val last = Backup.lastSaved(context)
        card(top = 12) {
            label("Save a backup", 18f, face = Look.semibold(context))
            label(if (last == 0L) "You haven't saved one yet. If this phone is lost or Leaf is removed, everything it has learned goes with it."
                else "Last saved ${Text.ago(last)}.", 14.5f, pal.muted)
            btn("Save a backup", Btn.PRIMARY, S.drawable.i_backup) { newPassword { saveBackup.launch("leaf-backup-${java.time.LocalDate.now()}.zip") } }
            fine("Keep a copy somewhere other than this phone, such as a computer or a USB stick. Your models aren't in it, so keep those files too.")
        }
        card(top = 12) {
            label("Restore a backup", 18f, face = Look.semibold(context))
            label("Leaf checks the file first, then asks before it replaces anything.", 14.5f, pal.muted)
            btn("Choose a backup file", Btn.TONAL, S.drawable.i_file) { openBackup.launch(arrayOf("application/zip", "*/*")) }
        }
        Backup.outcome(context)?.let { (title, sub) -> tell(title, sub) }
    }

    /** Runs slow file work with a note on the page, then [then] with its result, or says what went wrong. */
    private fun <T> working(note: String, work: () -> T, then: (T) -> Unit) {
        busy = note; draw()
        lifecycleScope.launch {
            val r = withContext(Dispatchers.IO) { runCatching(work) }
            busy = ""; draw()
            r.onSuccess(then).onFailure { alert((it as? Backup.Problem)?.message ?: "That didn't work. Nothing in Leaf has changed.") }
        }
    }

    private fun save(uri: Uri) {
        val pw = backupPassword
        backupPassword = ""
        working("Saving your backup and checking it. Keep Leaf open.", { Backup.save(this, pw, uri) }) {
            tell("Backup saved", "Leaf read it back and it's complete. Only your password opens it, so keep that safe too.")
        }
    }

    private fun check(uri: Uri, pw: String) = working("Checking the backup. Nothing has changed yet.", { Backup.check(this, pw, uri) }) { made ->
        val day = java.time.Instant.ofEpochMilli(made).atZone(java.time.ZoneId.systemDefault()).format(java.time.format.DateTimeFormatter.ofPattern("d MMMM yyyy 'at' HH:mm"))
        sheet("Replace everything Leaf knows?", "The backup is complete. It was saved on $day. Everything Leaf has now, including anything it learned since then, is replaced, and this can't be undone. Leaf then restarts.") { d ->
            d.setOnCancelListener { Backup.cancel(this@SettingsActivity) }
            btnRow(
                Triple("Cancel", Btn.TONAL) { d.cancel() },
                Triple("Replace", Btn.DANGER) { d.dismiss(); try { Backup.replaceAndRestart(this@SettingsActivity) } catch (e: Exception) { alert("The restore couldn't start. Nothing in Leaf has changed.") } },
            )
        }
    }

    private fun LinearLayout.passwordField(hint: String) = input(hint).apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD; typeface = Look.regular(context)
        importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO // a password manager may sync online
    }

    private fun newPassword(then: () -> Unit) {
        sheet("Choose a password", "You need it to restore. Leaf can't recover it for you.") { d ->
            val one = passwordField("8 characters or more")
            val two = passwordField("The same again")
            btn("Continue", Btn.PRIMARY) {
                val pw = one.text.toString()
                if (pw.length < 8) toast("Use at least 8 characters.")
                else if (pw != two.text.toString()) toast("The two don't match.")
                else { d.dismiss(); backupPassword = pw; then() }
            }
        }
    }

    // ---- seen

    private fun LinearLayout.seen() {
        fun entry(box: LinearLayout, head: String, text: String) {
            box.label(head, 13f, pal.muted, Look.medium(this@SettingsActivity)).setPadding(0, dp(8), 0, 0)
            box.label(text, 14.5f).setTextIsSelectable(true)
        }
        section("Read today")
        card(top = 0) {
            val l = Seen.today(context)
            if (l.isEmpty()) label("Nothing read yet today.", 14.5f, pal.muted)
            for ((ts, who, what) in l.take(80)) entry(this, "$who, ${Text.stamp(ts)}", what)
        }
        section("Recent nudges")
        card(top = 0) {
            val l = Nudge.recent(context, 15)
            if (l.isEmpty()) label("None yet.", 14.5f, pal.muted)
            for ((ts, who, what) in l) entry(this, "${who.replace(" · ", ", ")}, ${Text.stamp(ts)}", what)
        }
    }

    private fun tell(title: String, sub: String) { sheet(title, sub) { d -> btn("OK", Btn.PRIMARY) { d.dismiss() } } }
    private fun alert(s: String) { sheet(s) { d -> btn("OK", Btn.PRIMARY) { d.dismiss() } } }
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}
