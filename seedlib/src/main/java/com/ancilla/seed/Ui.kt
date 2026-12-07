package com.ancilla.seed

import android.app.Activity
import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Tiny helpers so each seed can build a simple screen in code (no layout files). */

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

fun Activity.page(): LinearLayout {
    val scroll = ScrollView(this)
    scroll.isFillViewport = true
    val col = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(28), dp(18), dp(40))
    }
    scroll.addView(col)
    setContentView(scroll)
    return col
}

fun LinearLayout.text(s: String = "", size: Float = 15f, bold: Boolean = false): TextView =
    TextView(context).apply {
        text = s
        textSize = size
        if (bold) setTypeface(typeface, Typeface.BOLD)
        setPadding(0, context.dp(4), 0, context.dp(4))
        setTextIsSelectable(true)
    }.also { addView(it) }

fun LinearLayout.heading(s: String): TextView =
    text(s, 19f, true).also { it.setPadding(0, context.dp(18), 0, context.dp(4)) }

fun LinearLayout.button(label: String, onClick: () -> Unit): Button =
    Button(context).apply {
        text = label
        isAllCaps = false
        setOnClickListener { onClick() }
    }.also {
        addView(it, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
    }

fun LinearLayout.input(hint: String, lines: Int = 1): EditText =
    EditText(context).apply {
        this.hint = hint
        if (lines > 1) {
            minLines = lines
            gravity = Gravity.TOP or Gravity.START
        } else {
            isSingleLine = true
        }
    }.also {
        addView(it, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
    }

fun LinearLayout.row(): LinearLayout =
    LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }.also {
        addView(it, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
    }

/** A button that shares a row equally with its siblings. */
fun LinearLayout.rowButton(label: String, onClick: () -> Unit): Button =
    Button(context).apply {
        text = label
        isAllCaps = false
        setOnClickListener { onClick() }
    }.also { addView(it, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)) }

fun LinearLayout.divider(): View =
    View(context).apply { setBackgroundColor(0x33888888) }.also {
        val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, context.dp(1))
        lp.topMargin = context.dp(14)
        lp.bottomMargin = context.dp(6)
        addView(it, lp)
    }
