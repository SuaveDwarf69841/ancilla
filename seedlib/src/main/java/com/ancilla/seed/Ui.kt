package com.ancilla.seed

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.text.TextUtils
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Leaf's look, shared by every screen. Calm and natural rather than cartoonish: warm paper
 * and deep forest in the light, charcoal and moss in the dark, soft cards, clear type.
 * Screens are still built in code; these helpers do all the styling.
 */
object Look {
    data class Palette(
        val bg: Int, val surface: Int, val surfaceAlt: Int, val ink: Int, val muted: Int, val line: Int,
        val primary: Int, val onPrimary: Int, val tonal: Int, val onTonal: Int, val accent: Int,
    )

    private val LIGHT = Palette(
        bg = 0xFFF4F1EA.toInt(), surface = 0xFFFFFDF8.toInt(), surfaceAlt = 0xFFEDE9DF.toInt(),
        ink = 0xFF1F2A22.toInt(), muted = 0xFF66706A.toInt(), line = 0xFFE2DDD1.toInt(),
        primary = 0xFF2F5D45.toInt(), onPrimary = 0xFFFFFFFF.toInt(),
        tonal = 0xFFE3ECE2.toInt(), onTonal = 0xFF22402F.toInt(), accent = 0xFFB0793B.toInt(),
    )
    private val DARK = Palette(
        bg = 0xFF121614.toInt(), surface = 0xFF1B201D.toInt(), surfaceAlt = 0xFF232A26.toInt(),
        ink = 0xFFE7ECE6.toInt(), muted = 0xFF9AA59D.toInt(), line = 0xFF2C3430.toInt(),
        primary = 0xFF8DBF94.toInt(), onPrimary = 0xFF0F2016.toInt(),
        tonal = 0xFF26352C.toInt(), onTonal = 0xFFCFE6D2.toInt(), accent = 0xFFD9A869.toInt(),
    )

    fun dark(ctx: Context) =
        (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    fun p(ctx: Context): Palette = if (dark(ctx)) DARK else LIGHT

    val SANS: Typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    val MEDIUM: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    val SERIF: Typeface = Typeface.create("serif", Typeface.NORMAL)

    fun rounded(color: Int, radius: Float, stroke: Int = 0, strokeW: Int = 0) = GradientDrawable().apply {
        setColor(color); cornerRadius = radius
        if (strokeW > 0) setStroke(strokeW, stroke)
    }

    fun pressable(ctx: Context, color: Int, radius: Float, stroke: Int = 0, strokeW: Int = 0): RippleDrawable {
        val ripple = if (dark(ctx)) 0x33FFFFFF else 0x22000000
        return RippleDrawable(ColorStateList.valueOf(ripple), rounded(color, radius, stroke, strokeW), rounded(Color.WHITE, radius))
    }

    /** Colours the window itself: background, status bar and navigation bar. */
    fun window(a: Activity) {
        val pal = p(a)
        a.window.decorView.setBackgroundColor(pal.bg)
        @Suppress("DEPRECATION")
        run {
            a.window.statusBarColor = pal.bg
            a.window.navigationBarColor = pal.bg
        }
        var flags = a.window.decorView.systemUiVisibility
        flags = if (!dark(a)) flags or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        else flags and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv() and View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR.inv()
        @Suppress("DEPRECATION")
        a.window.decorView.systemUiVisibility = flags
    }
}

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

/**
 * The page column. Each heading starts a new card, and everything added after it goes into
 * that card until the next heading or divider. So screens get cards without knowing about them.
 */
class SectionColumn(ctx: Context, attrs: AttributeSet? = null) : LinearLayout(ctx, attrs) {
    private var card: LinearLayout? = null

    init { orientation = VERTICAL }

    fun endSection() { card = null }

    override fun addView(child: View, index: Int, params: ViewGroup.LayoutParams) {
        val isHeading = child.tag == HEADING
        if (isHeading) {
            val pal = Look.p(context)
            val c = LinearLayout(context).apply {
                orientation = VERTICAL
                background = Look.rounded(pal.surface, context.dp(20).toFloat(), pal.line, context.dp(1))
                setPadding(context.dp(18), context.dp(14), context.dp(18), context.dp(16))
                elevation = if (Look.dark(context)) 0f else context.dp(1).toFloat()
            }
            val lp = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = context.dp(14) }
            super.addView(c, -1, lp)
            card = c
            c.addView(child, params)
            return
        }
        val c = card
        if (c != null) c.addView(child, params) else super.addView(child, index, params)
    }

    companion object { const val HEADING = "leaf-heading" }
}

fun Activity.page(): LinearLayout {
    Look.window(this)
    val pal = Look.p(this)
    val scroll = ScrollView(this)
    scroll.isFillViewport = true
    scroll.setBackgroundColor(pal.bg)
    scroll.clipToPadding = false
    val col = SectionColumn(this).apply {
        setPadding(dp(16), dp(20), dp(16), dp(48))
    }
    scroll.addView(col)
    setContentView(scroll)
    return col
}

fun LinearLayout.text(s: String = "", size: Float = 15f, bold: Boolean = false): TextView {
    val pal = Look.p(context)
    return TextView(context).apply {
        text = s
        when {
            size >= 24f -> { // page title
                textSize = size + 4f
                typeface = Look.SERIF
                setTextColor(pal.ink)
                letterSpacing = -0.01f
                setPadding(0, context.dp(4), 0, context.dp(2))
            }
            bold -> {
                textSize = size
                typeface = Look.MEDIUM
                setTextColor(pal.ink)
                setPadding(0, context.dp(6), 0, context.dp(2))
            }
            size <= 13.5f -> {
                textSize = size
                typeface = Look.SANS
                setTextColor(pal.muted)
                setLineSpacing(0f, 1.15f)
                setPadding(0, context.dp(3), 0, context.dp(3))
            }
            else -> {
                textSize = size
                typeface = Look.SANS
                setTextColor(pal.ink)
                setLineSpacing(0f, 1.2f)
                setPadding(0, context.dp(4), 0, context.dp(4))
            }
        }
        setTextIsSelectable(true)
        setLinkTextColor(pal.primary)
    }.also { addView(it) }
}

fun LinearLayout.heading(s: String): TextView {
    val pal = Look.p(context)
    return TextView(context).apply {
        text = s
        textSize = 17f
        typeface = Look.MEDIUM
        setTextColor(pal.ink)
        setPadding(0, 0, 0, context.dp(6))
        tag = SectionColumn.HEADING
    }.also { addView(it) }
}

private fun styleButton(b: Button, primary: Boolean) {
    val ctx = b.context
    val pal = Look.p(ctx)
    b.isAllCaps = false
    b.textSize = 15f
    b.typeface = Look.MEDIUM
    b.stateListAnimator = null
    b.minHeight = ctx.dp(48)
    b.minimumHeight = ctx.dp(48)
    b.setPadding(ctx.dp(14), ctx.dp(10), ctx.dp(14), ctx.dp(10))
    b.maxLines = 2
    b.ellipsize = TextUtils.TruncateAt.END
    if (primary) {
        b.background = Look.pressable(ctx, pal.primary, ctx.dp(24).toFloat())
        b.setTextColor(pal.onPrimary)
    } else {
        b.background = Look.pressable(ctx, pal.tonal, ctx.dp(16).toFloat())
        b.setTextColor(pal.onTonal)
    }
}

/** A full-width button. The first one in a section is filled; the rest are softer. */
fun LinearLayout.button(label: String, onClick: () -> Unit): Button {
    val hasButton = (0 until childCount).any { getChildAt(it) is Button }
    return Button(context).apply {
        text = label
        setOnClickListener { onClick() }
        styleButton(this, primary = !hasButton)
    }.also {
        addView(it, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = context.dp(6); bottomMargin = context.dp(4)
        })
    }
}

fun LinearLayout.input(hint: String, lines: Int = 1): EditText {
    val pal = Look.p(context)
    return EditText(context).apply {
        this.hint = hint
        textSize = 15f
        setTextColor(pal.ink)
        setHintTextColor(pal.muted)
        background = Look.rounded(pal.surfaceAlt, context.dp(14).toFloat(), pal.line, context.dp(1))
        setPadding(context.dp(14), context.dp(12), context.dp(14), context.dp(12))
        if (lines > 1) {
            minLines = lines
            gravity = Gravity.TOP or Gravity.START
        } else {
            isSingleLine = true
        }
    }.also {
        addView(it, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = context.dp(6); bottomMargin = context.dp(4)
        })
    }
}

fun LinearLayout.row(): LinearLayout =
    LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }.also {
        addView(it, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = context.dp(4); bottomMargin = context.dp(2)
        })
    }

/** A button that shares a row equally with its siblings. */
fun LinearLayout.rowButton(label: String, primary: Boolean = false, onClick: () -> Unit): Button =
    Button(context).apply {
        text = label
        setOnClickListener { onClick() }
        styleButton(this, primary = primary)
        textSize = 14f
        setPadding(context.dp(6), context.dp(8), context.dp(6), context.dp(8))
    }.also {
        val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        lp.marginStart = context.dp(3); lp.marginEnd = context.dp(3)
        addView(it, lp)
    }

/** A styled checkbox (use instead of a bare CheckBox so it matches). */
fun LinearLayout.check(label: String, on: Boolean, onChange: (Boolean) -> Unit): CheckBox {
    val pal = Look.p(context)
    return CheckBox(context).apply {
        text = label
        textSize = 15f
        setTextColor(pal.ink)
        isChecked = on
        buttonTintList = ColorStateList.valueOf(pal.primary)
        setPadding(context.dp(6), context.dp(6), 0, context.dp(6))
        setOnCheckedChangeListener { _, v -> onChange(v) }
    }.also { addView(it) }
}

/** Ends the current card and leaves a little space. */
fun LinearLayout.divider(): View {
    (this as? SectionColumn)?.endSection()
    return View(context).also {
        addView(it, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, context.dp(6)))
    }
}

/** Restyle any checkboxes a screen made itself, once it's built. */
fun View.tintChecks() {
    val pal = Look.p(context)
    if (this is CheckBox) {
        buttonTintList = ColorStateList.valueOf(pal.primary)
        setTextColor(pal.ink)
        textSize = 15f
    }
    if (this is ViewGroup) for (i in 0 until childCount) getChildAt(i).tintChecks()
}

@Suppress("unused") private val unusedBuild = Build.VERSION.SDK_INT
