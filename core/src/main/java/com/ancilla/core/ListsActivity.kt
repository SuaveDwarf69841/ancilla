package com.ancilla.core

import android.graphics.Rect
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.activity.ComponentActivity
import com.ancilla.seed.Btn
import com.ancilla.seed.Look
import com.ancilla.seed.SeedRuntime
import com.ancilla.seed.Seeds
import com.ancilla.seed.addField
import com.ancilla.seed.asButton
import com.ancilla.seed.box
import com.ancilla.seed.btn
import com.ancilla.seed.card
import com.ancilla.seed.chip
import com.ancilla.seed.confirm
import com.ancilla.seed.dp
import com.ancilla.seed.feel
import com.ancilla.seed.flow
import com.ancilla.seed.icon
import com.ancilla.seed.input
import com.ancilla.seed.label
import com.ancilla.seed.lp
import com.ancilla.seed.page
import com.ancilla.seed.sheet
import com.ancilla.seed.tickRow
import com.ancilla.seed.R as S

/** Shopping, workshop and any other list. The same lists you can add to and tick off by talking to Leaf. */
class ListsActivity : ComponentActivity() {
    private val store get() = (SeedRuntime.brain(this, Seeds.CORE) as CoreBrain).store
    private lateinit var names: LinearLayout
    private lateinit var items: LinearLayout
    private lateinit var foot: LinearLayout
    private lateinit var field: EditText
    private var list = Lists.DEFAULT

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val col = page("Lists", "You can also just tell Leaf, like \"add flux to the workshop list\".")
        list = savedInstanceState?.getString("list") ?: intent.getStringExtra(SettingsActivity.SECTION) ?: Lists.names(store).let { all ->
            all.firstOrNull { n -> Lists.entries(store, n).any { !it.ticked } } ?: all.firstOrNull() ?: Lists.DEFAULT
        }
        names = col.box()
        col.card(top = 14) {
            // The field stays put while the list below it changes, so you can add one thing after another.
            field = addField("Add an item") { t -> Lists.addOne(store, list, t); field.setText(""); draw(); showNewest() }
            // As wide as the card's margin, so the whole of each round tick can be tapped.
            items = box().apply {
                (layoutParams as LinearLayout.LayoutParams).marginStart -= dp(12)
                setPadding(dp(12), 0, 0, 0); clipToPadding = false
            }
        }
        foot = col.box()
    }

    override fun onResume() { super.onResume(); draw() }
    override fun onSaveInstanceState(outState: Bundle) { super.onSaveInstanceState(outState); outState.putString("list", list) }

    private fun title(n: String) = n.replaceFirstChar { it.uppercase() }

    private fun draw() {
        val pal = Look.p(this)
        val all = (Lists.names(store) + list).distinct().sorted()
        names.removeAllViews()
        names.flow(*(all.map { n -> chip(this, title(n), on = n == list) { list = n; draw() } } + chip(this, "New list", S.drawable.i_plus) { newList() }).toTypedArray())

        val es = Lists.entries(store, list)
        items.removeAllViews()
        for (e in es.filter { !it.ticked }.reversed()) items.tickRow(e.item) { Lists.tickItem(store, list, e.item); draw() }
        if (es.none { !it.ticked }) items.label(if (es.isEmpty()) "Nothing here yet." else "All done.", 14.5f, pal.muted).setPadding(0, dp(12), 0, 0)

        foot.removeAllViews()
        val done = es.filter { it.ticked }.reversed()
        if (done.isNotEmpty()) {
            foot.card(top = 10) {
                label("Ticked off", 14.5f, pal.muted, Look.semibold(context))
                for (e in done) doneRow(e.item)
            }
        }
        if (list in Lists.names(store)) foot.btn("Delete this list", Btn.QUIET) {
            confirm("Delete the $list list?", "Everything on it goes too. This can't be undone.", "Delete", danger = true) { Lists.remove(store, list); list = Lists.names(store).firstOrNull() ?: Lists.DEFAULT; draw() }
        }
    }

    /** Scrolls so that what you just added is above the keyboard. The newest item comes first. */
    private fun showNewest() = items.post { items.requestRectangleOnScreen(Rect(0, 0, items.width, dp(110).coerceAtMost(items.height))) }

    /** Something already ticked. Tap to put it back. */
    private fun LinearLayout.doneRow(item: String) {
        val pal = Look.p(context)
        val r = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL; minimumHeight = context.dp(48); contentDescription = "Put back: $item"; asButton()
            setOnClickListener { feel(); Lists.addOne(store, list, item); draw() }
        }
        r.addView(ImageView(context).apply { setImageDrawable(context.icon(S.drawable.i_check, pal.muted)) }, lp(context.dp(22), context.dp(22), start = context.dp(1), end = context.dp(15)))
        r.label(item, 15.5f, pal.muted).importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        addView(r, lp(-1, -2))
    }

    private fun newList() = sheet("New list") { d ->
        lateinit var e: EditText
        e = input("Name, like \"camping\"")
        btn("Start the list", Btn.PRIMARY) { if (e.text.isNotBlank()) { list = Lists.name(e.text.toString()); d.dismiss(); draw(); field.requestFocus() } }
    }
}
