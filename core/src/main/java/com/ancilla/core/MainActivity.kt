package com.ancilla.core

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.ancilla.seed.Ai
import com.ancilla.seed.Bus
import com.ancilla.seed.Feedback
import com.ancilla.seed.Msg
import com.ancilla.seed.Proposals
import com.ancilla.seed.SeedActivity
import com.ancilla.seed.SeedRuntime
import com.ancilla.seed.Seeds
import com.ancilla.seed.Text
import com.ancilla.seed.button
import com.ancilla.seed.heading
import com.ancilla.seed.input
import com.ancilla.seed.row
import com.ancilla.seed.rowButton
import com.ancilla.seed.text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/** Leaf's home: talk, what's waiting for you, the parts, and the way into everything else. */
class MainActivity : SeedActivity() {
    override val seedId = Seeds.CORE
    override val tagline = "Your guide. It lives only on this phone, learns from your days, and grows within limits you set."

    private val core get() = brain as CoreBrain

    override val screenTitle: String get() {
        val h = java.time.LocalTime.now().hour
        return when { h < 5 -> "Late night"; h < 12 -> "Good morning"; h < 17 -> "Good afternoon"; else -> "Good evening" }
    }
    override val overline: String get() = "LEAF  ·  " + java.time.LocalDate.now()
        .format(java.time.format.DateTimeFormatter.ofPattern("EEEE d MMMM")).uppercase()
    private lateinit var chatView: TextView
    private lateinit var question: EditText
    private lateinit var modeView: TextView
    private lateinit var waiting: LinearLayout
    private lateinit var journalBox: LinearLayout
    private lateinit var seedsView: TextView
    private var mode = Persona.MODE_GUIDE
    private var thinking = false
    private var lastReplyId = -1L
    private var photo: File? = null

    private val askNotify = registerForActivityResult(ActivityResultContracts.RequestPermission()) { awaken() }

    private val takePhoto = registerForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        if (ok) photo?.let { askAboutPhoto(it) }
    }
    private val pickPhoto = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) lifecycleScope.launch {
            val f = withContext(Dispatchers.IO) { copyPhoto(uri) }
            if (f != null) askAboutPhoto(f)
        }
    }

    override fun onStartPressed() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) askNotify.launch(Manifest.permission.POST_NOTIFICATIONS) else awaken()
    }

    private fun awaken() {
        startSeed()
        for (s in Seeds.ALL) if (s != Seeds.CORE) Bus.send(this, s, Msg.WAKE)
        NightWorker.schedule(this)
        toast("All five parts are awake. Open Body and Mind below once to grant their permissions.")
    }

    private fun open(cls: Class<*>) = startActivity(Intent(this, cls))
    private fun openPart(cls: String) = startActivity(Intent().setClassName(this, cls))

    private lateinit var setupBox: LinearLayout

    override fun buildDomain(col: LinearLayout) {
        setupBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(setupBox, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = (14 * resources.displayMetrics.density).toInt() })
        col.heading("Talk")
        modeView = col.text("", 13f)
        col.row().apply {
            rowButton("Guide") { setMode(Persona.MODE_GUIDE) }
            rowButton("Socratic") { setMode(Persona.MODE_SOCRATIC) }
            rowButton("Tutor") { setMode(Persona.MODE_TUTOR) }
        }
        chatView = col.text("", 15f)
        question = col.input("Ask or tell Leaf anything…", lines = 2)
        col.row().apply {
            rowButton("Send", primary = true) { send(question.text.toString().trim()) }
            rowButton("Talk") { open(VoiceActivity::class.java) }
            rowButton("Stop") { Voice.stop() }
        }
        col.row().apply {
            rowButton("Helpful") { feedback("thumb", true) }
            rowButton("Not helpful") { feedback("thumb", false) }
            rowButton("Shorter") { feedback("shorter", false) }
            rowButton("More detail") { feedback("longer", false) }
        }
        col.row().apply {
            rowButton("Take photo") { snap() }
            rowButton("Choose photo") { pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
        }
        col.text("Photos: point at a rock, plant or bird for the field guide, or at a receipt or label to log it. Leaf suggests; you confirm.", 12f)

        col.heading("Waiting for you")
        waiting = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(waiting)

        journalBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(journalBox)

        col.heading("Your guide")
        col.row().apply {
            rowButton("Goals & people") { open(GuideActivity::class.java) }
            rowButton("Skill tree") { open(StatsActivity::class.java) }
        }
        col.row().apply {
            rowButton("Learn") { openPart("com.ancilla.knowledge.LearnActivity") }
            rowButton("Focus & mood") { openPart("com.ancilla.mind.MainActivity") }
        }
        col.row().apply {
            rowButton("Today's briefing") { replayBriefing() }
            rowButton("Settings") { open(SettingsActivity::class.java) }
        }
        col.row().apply {
            rowButton("How Leaf is growing") { showGrowth() }
        }

        col.heading("Parts")
        col.row().apply {
            rowButton("Memory") { openPart("com.ancilla.memory.MainActivity") }
            rowButton("Body") { openPart("com.ancilla.body.MainActivity") }
        }
        col.row().apply {
            rowButton("Mind") { openPart("com.ancilla.mind.MainActivity") }
            rowButton("Knowledge") { openPart("com.ancilla.knowledge.MainActivity") }
        }
        seedsView = col.text("", 13f)
    }

    private fun setMode(m: String) {
        mode = m
        modeView.text = when (m) {
            Persona.MODE_SOCRATIC -> "Socratic mode: Leaf asks questions that lead you to the answer."
            Persona.MODE_TUTOR -> "Tutor mode: hints first. Say \"just tell me\" for the straight answer."
            else -> "Guide mode."
        }
    }

    private fun send(q: String, imagePath: String? = null) {
        if (q.isEmpty() || thinking) return
        thinking = true
        question.setText("")
        chatView.append((if (chatView.text.isEmpty()) "" else "\n\n") + "You: $q\n\nLeaf is thinking…")
        lifecycleScope.launch {
            try {
                val r = Chat.answer(this@MainActivity, q, mode, imagePath)
                lastReplyId = r.id
                Voice.sayIfBuds(this@MainActivity, r.text)
            } catch (e: Exception) {
                toast("Couldn't answer: ${e.message}")
            }
            thinking = false
            refresh()
        }
    }

    private fun feedback(kind: String, good: Boolean) {
        if (lastReplyId < 0) { toast("Ask something first."); return }
        Feedback.record(this, Seeds.CORE, kind, "chat:$lastReplyId", good)
        toast(when (kind) { "shorter" -> "Noted: shorter."; "longer" -> "Noted: more detail."; else -> "Thanks, noted." })
    }

    // ---- photos (camera helper and field guide)

    private fun snap() {
        val f = File(cacheDir, "photos/leaf-${System.currentTimeMillis()}.jpg").apply { parentFile?.mkdirs() }
        photo = f
        takePhoto.launch(FileProvider.getUriForFile(this, "$packageName.photos", f))
    }

    private fun copyPhoto(uri: Uri): File? = try {
        val f = File(cacheDir, "photos/leaf-${System.currentTimeMillis()}.jpg").apply { parentFile?.mkdirs() }
        contentResolver.openInputStream(uri)?.use { i -> f.outputStream().use { i.copyTo(it) } }
        f
    } catch (e: Exception) { null }

    private fun askAboutPhoto(f: File) {
        android.app.AlertDialog.Builder(this)
            .setTitle("What's in the photo?")
            .setItems(arrayOf("Rock or gem (field guide)", "Plant or bird (field guide)", "Receipt or label")) { _, which ->
                val q = when (which) {
                    0 -> "Field guide: what rock, mineral or gem could this be? Give your top 3 likely matches, and the field tests that tell them apart (streak, hardness, lustre, cleavage). If Rock & Gem Guide data is in the facts, prefer its entries. You suggest; I confirm."
                    1 -> "Field guide: what plant or bird could this be? Give your top 3 likely matches and how to tell them apart in the field. You suggest; I confirm."
                    else -> "Read this receipt or label. List the items and totals plainly, and say what you'd log and where. Don't log anything yet."
                }
                send(q, f.absolutePath)
                if (which < 2) confirmFind(which == 0)
            }
            .show()
    }

    private fun confirmFind(rock: Boolean) {
        android.app.AlertDialog.Builder(this)
            .setTitle("Once you've checked it")
            .setMessage("When you've confirmed what it is with a field test, tell Leaf so it counts toward Fieldcraft.")
            .setPositiveButton("I confirmed it") { _, _ ->
                val name = EditText(this).apply { hint = "What was it?" }
                android.app.AlertDialog.Builder(this).setView(name).setPositiveButton("Save") { _, _ ->
                    val n = name.text.toString().trim()
                    if (n.isNotEmpty()) {
                        Bus.send(this, Seeds.MEMORY, Msg.STORE, JSONObject().put("kind", if (rock) "find" else "field").put("importance", 0.5).put("text", "Field find confirmed: $n"))
                        Stats.award(this, "fieldcraft", 1.5, "confirmed $n")
                        toast("Saved: $n.")
                    }
                }.show()
            }
            .setNegativeButton("Later", null)
            .show()
    }

    private fun replayBriefing() {
        val b = core.db.reviews("morning", 1).firstOrNull() ?: core.db.reviews("evening", 1).firstOrNull()
        if (b == null) { toast("No briefing yet today."); return }
        chatView.append("\n\nBriefing (${Text.stamp(b.first)}):\n${b.second}")
        if (!Voice.sayIfBuds(this, b.second)) toast("Your Buds aren't connected, so here it is as text.")
    }

    private fun showGrowth() {
        lifecycleScope.launch {
            val text = withContext(Dispatchers.IO) { GrowthReport.build(this@MainActivity, core) }
            android.app.AlertDialog.Builder(this@MainActivity)
                .setTitle("How Leaf is growing")
                .setMessage(text)
                .setPositiveButton("Close", null)
                .setNeutralButton("Copy") { _, _ ->
                    val cm = getSystemService(android.content.ClipboardManager::class.java)
                    cm?.setPrimaryClip(android.content.ClipData.newPlainText("Leaf growth report", text))
                    toast("Copied. It stays on your phone unless you paste it somewhere.")
                }
                .show()
        }
    }

    // ---- refreshing

    override fun onRefreshed() {
        lifecycleScope.launch {
            val chat = withContext(Dispatchers.IO) { core.db.recent("chat", 12) }
            if (!thinking) {
                chatView.text = if (chat.isEmpty()) "Ask Leaf anything. With your Buds in, it answers in your ears." else
                    chat.joinToString("\n\n") { (_, role, t) -> (if (role == "user") "You: " else "Leaf: ") + t }
            }
            setMode(mode)
            buildSetup()
            buildWaiting()
            buildJournal()
            seedsView.text = withContext(Dispatchers.IO) { seedsText() }
        }
    }

    /** First-run steps. Each one ticks itself off; the card disappears when all are done or hidden. */
    private fun buildSetup() {
        setupBox.removeAllViews()
        setupBox.background = null; setupBox.setPadding(0, 0, 0, 0)
        val st = core.store
        if (st.get("setup:hidden") == "1") return
        val steps = listOf(
            Triple("Tap Start to wake the five parts", SeedRuntime.isStarted(this), null),
            Triple("Load a thinking model", Ai.canThink(this), { open(SettingsActivity::class.java) }),
            Triple("Load a meaning model (optional, better memory links)", Ai.canEmbed(this), { open(SettingsActivity::class.java) }),
            Triple("Open Body and Mind once to allow health and usage data", st.get("setup:perms") == "1",
                { st.put("setup:perms", "1"); openPart("com.ancilla.body.MainActivity") }),
            Triple("Choose Leaf's voice for your Buds", Voice.chosen(this) != null, { open(SettingsActivity::class.java) }),
            Triple("Add starter knowledge and study decks", st.get("setup:packs") == "1",
                { st.put("setup:packs", "1"); openPart("com.ancilla.knowledge.MainActivity") }),
        )
        if (steps.all { it.second }) { setupBox.background = null; setupBox.setPadding(0, 0, 0, 0); return }
        val pal = com.ancilla.seed.Look.p(this)
        val pad = (16 * resources.displayMetrics.density).toInt()
        setupBox.background = com.ancilla.seed.Look.rounded(pal.surface, pad * 1.25f, pal.line, (resources.displayMetrics.density).toInt().coerceAtLeast(1))
        setupBox.setPadding(pad, pad, pad, pad)
        setupBox.heading("Getting started")
        setupBox.text("${steps.count { it.second }} of ${steps.size} done.", 13f)
        for ((label, done, go) in steps) {
            if (done) setupBox.text("Done: $label", 13f)
            else if (go == null) setupBox.text("Next: $label", 14f, true)
            else setupBox.button(label) { go() }
        }
        setupBox.button("Hide this") { st.put("setup:hidden", "1"); buildSetup() }
    }

    private fun buildWaiting() {
        waiting.removeAllViews()
        var any = false
        for (p in Tools.pending(this)) {
            any = true
            waiting.text("Leaf would like to: ${p.summary}", 14f)
            waiting.row().apply {
                rowButton("Approve") { lifecycleScope.launch { toast(Tools.decide(this@MainActivity, p.id, true)); refresh() } }
                rowButton("No") { lifecycleScope.launch { Tools.decide(this@MainActivity, p.id, false); refresh() } }
            }
        }
        for ((key, p) in core.governor.approvals()) {
            any = true
            waiting.text("New kind of ability for ${Seeds.name(p.optString("target"))}: ${Proposals.describe(p)}. Why: ${p.optString("reason")}", 14f)
            waiting.row().apply {
                rowButton("Allow") { lifecycleScope.launch { toast(core.governor.decideApproval(key, true)); refresh() } }
                rowButton("No") { lifecycleScope.launch { core.governor.decideApproval(key, false); refresh() } }
            }
        }
        for ((app, why) in Connect.pendingApprovals(this)) {
            any = true
            waiting.text("${app.label} changed: $why.", 14f)
            waiting.row().apply {
                rowButton("Approve") { Connect.approve(this@MainActivity, app, true); refresh() }
                rowButton("Not now") { Connect.approve(this@MainActivity, app, false); refresh() }
            }
        }
        if (!any) waiting.text("Nothing. Leaf asks here before it does anything new, writes into your apps, or adds a new kind of ability.", 13f)
    }

    private fun buildJournal() {
        journalBox.removeAllViews()
        val q = core.store.get("journal:question") ?: return
        journalBox.heading("Tonight's question")
        journalBox.text(q, 15f)
        val a = journalBox.input("Your answer (kept in Memory)", lines = 3)
        journalBox.button("Save answer") {
            val t = a.text.toString().trim()
            if (t.isNotEmpty()) { Daily.answerJournal(core, t); toast("Saved."); refresh() }
        }
    }

    private fun seedsText(): String = Seeds.ALL.joinToString("\n") { id ->
        val name = Seeds.name(id)
        val hb = if (id == Seeds.CORE) com.ancilla.seed.SeedRuntime.statusPayload(core) else core.heartbeat(id)
        if (hb == null) "◐ $name — no word yet (open it and tap Start)"
        else String.format("● %s — v%d · fitness %.2f · %d skills", name, hb.optInt("version"), hb.optDouble("fitness", 0.5), hb.optInt("skills"))
    }
}
