package com.ancilla.memory

import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.ancilla.seed.Btn
import com.ancilla.seed.Look
import com.ancilla.seed.SeedRuntime
import com.ancilla.seed.Seeds
import com.ancilla.seed.Text
import com.ancilla.seed.btn
import com.ancilla.seed.confirm
import com.ancilla.seed.dp
import com.ancilla.seed.iconButton
import com.ancilla.seed.label
import com.ancilla.seed.lp
import com.ancilla.seed.navRow
import com.ancilla.seed.sheet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.ancilla.seed.R as S

/** The whole web, edge to edge: drag to move, pinch to look closer, tap a memory to read it and follow its links. */
class WebActivity : ComponentActivity() {
    private val mem get() = SeedRuntime.brain(this, Seeds.MEMORY) as MemoryBrain
    private lateinit var root: LinearLayout
    private lateinit var foot: TextView
    private var web: MemoryWeb? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Your web"
        Look.window(this)
        val pal = Look.p(this)
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(pal.bg) }
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), dp(8), dp(16), 0) }
        head.addView(iconButton(S.drawable.i_back, "Back", pal.ink) { finish() }, lp(dp(48), dp(48)))
        head.label("Your web", 20f, face = Look.medium(this)).layoutParams = lp(0, -2, 1f, start = dp(4))
        root.addView(head, lp(-1, -2))
        foot = root.label("", 13.5f, pal.muted).apply { gravity = Gravity.CENTER; setPadding(dp(20), dp(8), dp(20), dp(16)) }
        setContentView(root)
        draw()
    }

    private fun draw() {
        lifecycleScope.launch {
            val (nodes, links) = withContext(Dispatchers.IO) { mem.web(160) }
            web?.let { root.removeView(it) }
            web = MemoryWeb(this@WebActivity, nodes, links, explore = true) { readMemory(mem, it) { draw() } }.also { root.addView(it, 1, lp(-1, 0, 1f)) }
            foot.text = MemoryWeb.legend(this@WebActivity, nodes) ?: "Drag to move, pinch to look closer."
        }
    }
}

private val KINDS = mapOf("note" to "note", "chat" to "from a conversation", "mood" to "mood", "body" to "from Body", "insight" to "pattern", "journal" to "journal",
    "knowledge" to "from your library", "find" to "field find", "field" to "field find")

internal fun MemoryBrain.Hit.kindName() = (KINDS[kind] ?: kind).replaceFirstChar { it.uppercase() }
internal fun MemoryBrain.Hit.age() = Text.ago(created) + when (tier) { 0 -> ""; 1 -> ", fading"; else -> ", compressed" }

/** One memory in a sheet, with the memories it is linked to, so you can wander from one to the next. */
internal fun ComponentActivity.readMemory(mem: MemoryBrain, h: MemoryBrain.Hit, onForgotten: () -> Unit) {
    lifecycleScope.launch {
        val near = withContext(Dispatchers.IO) { mem.linked(h.id, 4) }
        sheet(h.kindName(), h.age().replaceFirstChar { it.uppercase() }) { d ->
            label(h.text, 17f).apply { setPadding(0, dp(10), 0, dp(10)); setTextIsSelectable(true) }
            if (near.isNotEmpty()) label("Linked to", 14.5f, face = Look.semibold(context)).setPadding(0, dp(8), 0, 0)
            for (n in near) navRow(null, Text.clip(n.text.replace('\n', ' '), 80), "${n.kindName()}, ${n.age()}") { d.dismiss(); readMemory(mem, n, onForgotten) }
            btn("Forget this", Btn.DANGER, S.drawable.i_trash) {
                d.dismiss()
                confirm("Forget this for good?", "It's removed from the web and the archive. This can't be undone.", "Forget", danger = true) {
                    lifecycleScope.launch { withContext(Dispatchers.IO) { mem.forget(h.id) }; onForgotten() }
                }
            }
        }
    }
}
