package com.ancilla.core

import android.Manifest
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.os.Build
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import com.ancilla.seed.Bus
import com.ancilla.seed.Msg
import com.ancilla.seed.SeedActivity
import com.ancilla.seed.Seeds
import com.ancilla.seed.Text
import com.ancilla.seed.button
import com.ancilla.seed.heading
import com.ancilla.seed.input
import com.ancilla.seed.text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

class MainActivity : SeedActivity() {
    override val seedId = Seeds.CORE
    override val tagline = "Leaf's Core: the voice you talk to, and the keeper of the rules by which all five parts grow."

    private val core get() = brain as CoreBrain
    private lateinit var chatView: TextView
    private lateinit var question: EditText
    private lateinit var seedsView: TextView
    private lateinit var insightsView: TextView
    private lateinit var modelView: TextView
    private lateinit var nameInput: EditText
    private lateinit var allJournals: TextView
    private var thinking = false

    private val askNotify = registerForActivityResult(ActivityResultContracts.RequestPermission()) { awaken() }

    private val pickModel = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        modelView.text = "Copying and loading the model… this can take a minute."
        lifecycleScope.launch {
            val msg = withContext(Dispatchers.IO) {
                try { Llm.importModel(this@MainActivity, uri) } catch (e: Exception) { "Failed: ${e.message}" }
            }
            modelView.text = msg
            refresh()
        }
    }

    override fun onStartPressed() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            askNotify.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            awaken()
        }
    }

    /** Start Core and wake the other four parts. */
    private fun awaken() {
        startSeed()
        val others = Seeds.ALL.filter { it != Seeds.CORE }
        for (s in others) Bus.send(this, s, Msg.WAKE)
        toast("All five parts are awake. Open Body and Mind below once to grant their permissions.")
    }

    /** Open one of the other parts' screens (they all live in this app). */
    private fun openPart(cls: String) {
        startActivity(android.content.Intent().setClassName(this, cls))
    }

    override fun buildDomain(col: LinearLayout) {
        col.heading("Talk")
        chatView = col.text("", 15f)
        question = col.input("Ask or tell me anything…", lines = 2)
        col.button("Send") { send() }

        col.heading("Parts")
        col.button("Memory") { openPart("com.ancilla.memory.MainActivity") }
        col.button("Body") { openPart("com.ancilla.body.MainActivity") }
        col.button("Mind") { openPart("com.ancilla.mind.MainActivity") }
        col.button("Knowledge") { openPart("com.ancilla.knowledge.MainActivity") }
        seedsView = col.text("", 13f)
        col.button("Check on the parts") { checkSeeds() }

        col.heading("Insights")
        insightsView = col.text("", 14f)

        col.heading("AI model")
        modelView = col.text("", 13f)
        col.button("Load model file (.task)") { pickModel.launch(arrayOf("*/*")) }
        col.text(
            "Download a MediaPipe-compatible model (e.g. Gemma 3 1B int4, a .task file) with your browser, " +
                "then load it here. It's copied into Leaf and runs fully offline. Without a model, Core still " +
                "shows you what the seeds found.",
            13f
        )

        col.heading("Name")
        nameInput = col.input("Your guide's name")
        nameInput.setText(core.name)
        col.button("Save name") {
            core.name = nameInput.text.toString()
            toast("I'm ${core.name}.")
        }

        col.heading("Evolution")
        col.button("Show every seed's journal") { showAllJournals() }
        col.button("Reset all evolution") {
            AlertDialog.Builder(this)
                .setTitle("Reset evolution?")
                .setMessage("Every seed returns to its original genome and forgets the skills it grew. Memories and data are kept.")
                .setPositiveButton("Reset") { _, _ ->
                    for (s in Bus.installedSeeds(this)) Bus.send(this, s, Msg.RESET)
                    for ((k, _) in core.store.withPrefix("trial:")) core.store.delete(k)
                    toast("All seeds reset.")
                    refresh()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
        allJournals = col.text("", 12f)
    }

    private fun send() {
        val q = question.text.toString().trim()
        if (q.isEmpty() || thinking) return
        thinking = true
        question.setText("")
        chatView.append((if (chatView.text.isEmpty()) "" else "\n\n") + "You: $q\n\n${core.name} is thinking…")
        lifecycleScope.launch {
            try {
                Chat.answer(this@MainActivity, q)
            } catch (e: Exception) {
                toast("Couldn't answer: ${e.message}")
            }
            thinking = false
            refresh()
        }
    }

    private fun checkSeeds() {
        seedsView.text = "Asking each seed…"
        lifecycleScope.launch {
            val now = System.currentTimeMillis()
            val replies = Seeds.ALL.map { pkg ->
                async { pkg to Bus.request(this@MainActivity, pkg, Msg.STATUS, JSONObject(), 5_000) }
            }.awaitAll()
            for ((pkg, st) in replies) {
                if (st != null) core.store.put("hb:$pkg", st.put("receivedAt", now).toString())
            }
            refresh()
        }
    }

    private fun showAllJournals() {
        allJournals.text = "Gathering journals…"
        lifecycleScope.launch {
            val all = ArrayList<Triple<Long, String, String>>()
            val replies = Bus.installedSeeds(this@MainActivity).map { pkg ->
                async { pkg to Bus.request(this@MainActivity, pkg, Msg.JOURNAL, JSONObject().put("limit", 60), 6_000) }
            }.awaitAll()
            for ((pkg, r) in replies) {
                val arr = r?.optJSONArray("entries") ?: continue
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    all.add(Triple(o.optLong("ts"), Seeds.name(pkg), o.optString("text")))
                }
            }
            allJournals.text = if (all.isEmpty()) "No entries yet." else
                all.sortedByDescending { it.first }.take(150)
                    .joinToString("\n") { (ts, seed, t) -> "${Text.stamp(ts)}  [$seed] $t" }
        }
    }

    override fun onRefreshed() {
        lifecycleScope.launch {
            val chat = withContext(Dispatchers.IO) { core.db.recent("chat", 12) }
            val insights = withContext(Dispatchers.IO) { core.db.recent("insights", 8) }
            val name = core.name
            if (!thinking) {
                chatView.text = if (chat.isEmpty()) "Say hello to $name." else chat.joinToString("\n\n") { (_, role, t) ->
                    (if (role == "user") "You: " else "$name: ") + t
                }
            }
            insightsView.text = if (insights.isEmpty()) "Nothing yet." else
                insights.reversed().joinToString("\n\n") { (ts, src, t) -> "${Text.stamp(ts)} · $src — $t" }
            modelView.text = when {
                Llm.hasModel(this@MainActivity) -> "Model on device (${Llm.sizeMb(this@MainActivity)} MB)." +
                    (Llm.lastError?.let { "\nLast load error: $it" } ?: "")
                else -> "No model loaded."
            }
            seedsView.text = withContext(Dispatchers.IO) { seedsText() }
        }
    }

    private fun seedsText(): String = Seeds.ALL.joinToString("\n\n") { pkg ->
        val name = Seeds.name(pkg)
        val hb = if (pkg == Seeds.CORE) com.ancilla.seed.SeedRuntime.statusPayload(core).put("receivedAt", System.currentTimeMillis())
        else core.heartbeat(pkg)
        if (hb == null) return@joinToString "◐ $name — no word yet (open it below and tap Start)"
        val line = String.format(
            "● %s — genome v%d · fitness %.2f · %d skills · heard %s",
            name, hb.optInt("version"), hb.optDouble("fitness", 0.5), hb.optInt("skills"), Text.ago(hb.optLong("receivedAt"))
        )
        val s = hb.optString("summary")
        if (s.isBlank()) line else "$line\n   ${Text.clip(s, 220)}"
    }
}
