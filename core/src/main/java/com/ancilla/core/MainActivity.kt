package com.ancilla.core

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.ancilla.seed.Bus
import com.ancilla.seed.Look
import com.ancilla.seed.Msg
import com.ancilla.seed.SeedActivity
import com.ancilla.seed.SeedRuntime
import com.ancilla.seed.Seeds
import com.ancilla.seed.asButton
import com.ancilla.seed.dp
import com.ancilla.seed.feel
import com.ancilla.seed.hideKeyboard
import com.ancilla.seed.icon
import com.ancilla.seed.lp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import com.ancilla.seed.R as S

/** What every part says about itself right now, gathered once per refresh. */
class Snapshot(val parts: Map<String, JSONObject>, val started: Boolean, val paused: Boolean, val loading: Boolean = false) {
    fun fitness(id: String): Double = parts[id]?.optDouble("fitness", 0.5) ?: 0.5
    fun detail(id: String): JSONObject = parts[id]?.optJSONObject("detail") ?: JSONObject()
    fun summary(id: String): String = parts[id]?.optString("summary") ?: ""
    fun lastTick(id: String): Long = parts[id]?.optLong("lastTick") ?: 0L
}

/** One of the four places in the bottom bar. */
interface Tab {
    val view: View
    /** Called with fresh facts whenever Leaf comes to the front or something changed. */
    fun render(s: Snapshot)
}

/** Leaf's home: Today, Talk, Life and Leaf itself, with a bar at the bottom to move between them. */
class MainActivity : SeedActivity() {
    override val seedId = Seeds.CORE
    override val tagline = ""
    override fun buildDomain(col: LinearLayout) {}

    val core get() = brain as CoreBrain
    private lateinit var tabs: Map<String, Tab>
    private lateinit var holder: FrameLayout
    private lateinit var bar: LinearLayout
    private var current = TODAY
    private var photo: File? = null
    private var tallest = 0
    private var drawn = false
    private var facts: Snapshot? = null
    private val stale = HashSet<String>()

    companion object {
        const val TAB = "tab"
        private const val REMEMBERED = "ui:snapshot"
        const val TODAY = "today"
        const val TALK = "talk"
        const val LIFE = "life"
        const val LEAF = "leaf"
        private val BAR = listOf(
            Triple(TODAY, "Today", S.drawable.i_today), Triple(TALK, "Talk", S.drawable.i_talk),
            Triple(LIFE, "Life", S.drawable.i_life), Triple(LEAF, "Leaf", S.drawable.i_leaf),
        )
    }

    private val askNotify = registerForActivityResult(ActivityResultContracts.RequestPermission()) { awaken() }
    private val takePhoto = registerForActivityResult(ActivityResultContracts.TakePicture()) { ok -> if (ok) photo?.let { talk.askAboutPhoto(it) } }
    private val pickPhoto = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) lifecycleScope.launch { withContext(Dispatchers.IO) { copyPhoto(uri) }?.let { talk.askAboutPhoto(it) } }
    }
    private val back = object : OnBackPressedCallback(false) { override fun handleOnBackPressed() = go(TODAY) }

    private val talk get() = tabs.getValue(TALK) as TalkTab

    override fun onCreate(savedInstanceState: Bundle?) {
        current = savedInstanceState?.getString(TAB) ?: intent.getStringExtra(TAB)?.takeIf { t -> BAR.any { it.first == t } } ?: TODAY
        super.onCreate(savedInstanceState)
        onBackPressedDispatcher.addCallback(this, back)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(TAB, current)
    }

    /** The widget shows your next step, so bring it up to date when you leave. */
    override fun onPause() { super.onPause(); LeafWidget.refresh(this) }

    override fun buildScreen() {
        title = "Leaf"
        Look.window(this)
        val pal = Look.p(this)
        window.navigationBarColor = pal.surface
        holder = FrameLayout(this)
        bar = LinearLayout(this).apply { setBackgroundColor(pal.surface); setPadding(dp(8), dp(6), dp(8), dp(6)) }
        drawn = false; facts = null; stale.clear()
        tabs = linkedMapOf(TODAY to TodayTab(this), TALK to TalkTab(this), LIFE to LifeTab(this), LEAF to LeafTab(this))
        for ((_, t) in tabs) holder.addView(t.view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(pal.bg)
            addView(holder, lp(-1, 0, 1f))
            addView(bar, lp(-1, -2))
        }
        // While you type, the bar steps aside so the conversation keeps the room.
        root.addOnLayoutChangeListener { _, _, t, _, b, _, _, _, _ ->
            tallest = maxOf(tallest, b - t)
            val want = if (b - t < tallest * 0.8) View.GONE else View.VISIBLE
            if (bar.visibility != want) bar.post { bar.visibility = want }
        }
        setContentView(root)
        go(current)
    }

    fun go(tab: String) {
        val moved = tab != current
        current = tab
        back.isEnabled = tab != TODAY
        if (tab != TALK) hideKeyboard()
        for ((k, t) in tabs) t.view.visibility = if (k == tab) View.VISIBLE else View.GONE
        if (moved) tabs.getValue(tab).view.apply {
            animate().cancel(); alpha = 0f; translationY = dp(10).toFloat()
            animate().alpha(1f).translationY(0f).setDuration(180).setInterpolator(DecelerateInterpolator()).start()
        }
        drawBar()
        renderCurrent()
    }

    /** New facts are drawn on the tab you're looking at now, and on the others when you open them. */
    private fun show(s: Snapshot) { facts = s; stale.addAll(tabs.keys); renderCurrent() }

    private fun renderCurrent() {
        val s = facts ?: return
        if (stale.remove(current)) tabs.getValue(current).render(s)
    }

    /** Straight into a conversation, with the keyboard up. */
    fun startTalking() { go(TALK); talk.focus() }

    private fun drawBar() {
        val pal = Look.p(this)
        bar.removeAllViews()
        for ((key, name, icon) in BAR) {
            val on = key == current
            val tint = if (on) pal.primary else pal.muted
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                minimumHeight = dp(54); isSelected = on; contentDescription = name; asButton()
                background = Look.pressable(this@MainActivity, Color.TRANSPARENT, dp(16).toFloat())
                setOnClickListener { if (!on) feel(); go(key) }
            }
            cell.addView(ImageView(this).apply {
                setImageDrawable(icon(icon, tint)); setPadding(dp(18), dp(4), dp(18), dp(4))
                if (on) background = Look.rounded(pal.tonal, dp(16).toFloat())
            }, lp(dp(60), dp(32)))
            cell.addView(TextView(this).apply {
                text = name; textSize = 12f; gravity = Gravity.CENTER; setTextColor(if (on) pal.ink else pal.muted)
                typeface = if (on) Look.semibold(context) else Look.medium(context)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, lp(-1, -2, top = dp(2)))
            bar.addView(cell, lp(0, -2, 1f))
        }
    }

    // ---- waking up

    override fun onStartPressed() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) askNotify.launch(Manifest.permission.POST_NOTIFICATIONS) else awaken()
    }

    private fun awaken() {
        startSeed()
        for (s in Seeds.ALL) if (s != Seeds.CORE) Bus.send(this, s, Msg.WAKE)
        NightWorker.schedule(this)
        toast("All five parts are awake.")
    }

    // ---- shared by the tabs

    fun tell(s: String) = toast(s)
    fun open(cls: Class<*>, extra: String? = null) = startActivity(Intent(this, cls).apply { if (extra != null) putExtra(SettingsActivity.SECTION, extra) })
    fun openPart(cls: String, extra: String? = null) = startActivity(Intent().setClassName(this, cls).apply { if (extra != null) putExtra("show", extra) })
    fun openSeed(id: String) = when (id) {
        Seeds.CORE -> open(GrowthActivity::class.java)
        else -> openPart("$id.MainActivity")
    }

    fun snap() {
        val f = File(cacheDir, "photos/leaf-${System.currentTimeMillis()}.jpg").apply { parentFile?.mkdirs() }
        photo = f
        takePhoto.launch(FileProvider.getUriForFile(this, "$packageName.photos", f))
    }

    fun choosePhoto() = pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))

    private fun copyPhoto(uri: Uri): File? = try {
        val f = File(cacheDir, "photos/leaf-${System.currentTimeMillis()}.jpg").apply { parentFile?.mkdirs() }
        contentResolver.openInputStream(uri)?.use { i -> f.outputStream().use { i.copyTo(it) } }
        f
    } catch (e: Exception) { null }

    override fun refresh() {
        lifecycleScope.launch {
            // The parts can take seconds to answer after a cold start, so show what was last known first.
            if (!drawn) { drawn = true; show(withContext(Dispatchers.IO) { remembered() }) }
            show(withContext(Dispatchers.IO) { snapshot() })
        }
    }

    private suspend fun snapshot(): Snapshot = coroutineScope {
        val c = core
        val before = remembered().parts
        val parts = Seeds.ALL.map { id ->
            async { id to if (id == Seeds.CORE) SeedRuntime.statusPayload(c) else Bus.request(c.ctx, id, Msg.STATUS, timeoutMs = 6_000) ?: before[id] ?: JSONObject() }
        }.associate { it.await() }
        c.store.put(REMEMBERED, JSONObject().put("day", LocalDate.now().toString()).put("parts", JSONObject(parts)).toString())
        Snapshot(parts, c.store.get("started") != null, com.ancilla.seed.Policy.paused(this@MainActivity))
    }

    /** What the parts said last time today, or an empty "loading" snapshot. */
    private fun remembered(): Snapshot {
        val o = core.store.get(REMEMBERED)?.let { try { JSONObject(it) } catch (e: Exception) { null } }
        val saved = o?.takeIf { it.optString("day") == LocalDate.now().toString() }?.optJSONObject("parts")
        val parts = saved?.keys()?.asSequence()?.associateWith { saved.optJSONObject(it) ?: JSONObject() } ?: emptyMap()
        return Snapshot(parts, core.store.get("started") != null, com.ancilla.seed.Policy.paused(this), loading = parts.isEmpty())
    }
}
