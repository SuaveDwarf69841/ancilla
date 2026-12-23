package com.ancilla.seed

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Leaf's look, shared by every screen. Cool morning mist in the light, a forest at night in
 * the dark, and one light source: Leaf itself. Each of the five parts has its own hue, used
 * only for things that belong to that part. Screens are built in code; these helpers style them.
 */
object Look {
    data class Palette(
        val bg: Int, val surface: Int, val surfaceAlt: Int, val ink: Int, val muted: Int, val line: Int,
        val primary: Int, val onPrimary: Int, val tonal: Int, val onTonal: Int, val accent: Int,
    )

    private val LIGHT = Palette(
        bg = 0xFFEDF2EE.toInt(), surface = 0xFFFFFFFF.toInt(), surfaceAlt = 0xFFE5ECE7.toInt(),
        ink = 0xFF11201A.toInt(), muted = 0xFF55675E.toInt(), line = 0xFFD3DDD6.toInt(),
        primary = 0xFF1C6848.toInt(), onPrimary = 0xFFFFFFFF.toInt(),
        tonal = 0xFFDAEBE0.toInt(), onTonal = 0xFF154A34.toInt(), accent = 0xFFA6620A.toInt(),
    )
    private val DARK = Palette(
        bg = 0xFF0A110F.toInt(), surface = 0xFF131C19.toInt(), surfaceAlt = 0xFF1C2723.toInt(),
        ink = 0xFFE6F0EA.toInt(), muted = 0xFF94A69D.toInt(), line = 0xFF26332E.toInt(),
        primary = 0xFF86D9A8.toInt(), onPrimary = 0xFF06281A.toInt(),
        tonal = 0xFF1B3329.toInt(), onTonal = 0xFFB6E9CB.toInt(), accent = 0xFFEDB85A.toInt(),
    )

    fun dark(ctx: Context) =
        (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    fun p(ctx: Context): Palette = if (dark(ctx)) DARK else LIGHT

    /** The hue that belongs to a part. */
    fun part(ctx: Context, seedId: String): Int = part(seedId, dark(ctx))

    fun part(seedId: String, dark: Boolean): Int = when (seedId) {
        Seeds.MEMORY -> if (dark) 0xFF6FD3D0 else 0xFF14797B
        Seeds.BODY -> if (dark) 0xFFF08A7C else 0xFFBF4438
        Seeds.MIND -> if (dark) 0xFFEDB85A else 0xFF9A6206
        Seeds.KNOWLEDGE -> if (dark) 0xFF8DB4F0 else 0xFF315FA8
        else -> if (dark) 0xFF86D9A8 else 0xFF1C6848
    }.toInt()

    /** A card fill in a part's colour, strong enough to stand apart from the page in both themes. */
    fun tint(ctx: Context, hue: Int): Int = wash(hue, p(ctx).surface, if (dark(ctx)) 0.10f else 0.15f)

    /** [color] laid thinly over [over], for quiet tinted backgrounds. */
    fun wash(color: Int, over: Int, amount: Float): Int {
        fun m(a: Int, b: Int) = (a * amount + b * (1 - amount)).toInt().coerceIn(0, 255)
        return Color.rgb(m(Color.red(color), Color.red(over)), m(Color.green(color), Color.green(over)), m(Color.blue(color), Color.blue(over)))
    }

    fun fade(color: Int, alpha: Float): Int = (color and 0x00FFFFFF) or ((alpha * 255).toInt().coerceIn(0, 255) shl 24)

    private val fonts = HashMap<Int, Typeface>()
    private fun font(ctx: Context, res: Int): Typeface = fonts.getOrPut(res) {
        try { ctx.resources.getFont(res) } catch (e: Exception) { Typeface.DEFAULT }
    }
    fun light(ctx: Context) = font(ctx, R.font.leaf_light)
    fun regular(ctx: Context) = font(ctx, R.font.leaf_regular)
    fun medium(ctx: Context) = font(ctx, R.font.leaf_medium)
    fun semibold(ctx: Context) = font(ctx, R.font.leaf_semibold)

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
                background = Look.rounded(pal.surface, context.dp(22).toFloat())
                setPadding(context.dp(18), context.dp(16), context.dp(18), context.dp(16))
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

/**
 * A scrolling page. With a [title] it gets a back arrow, the title and an optional line under it,
 * tinted with the [hue] of the part it belongs to.
 */
fun Activity.page(title: String? = null, sub: String? = null, hue: Int? = null): LinearLayout {
    Look.window(this)
    val pal = Look.p(this)
    val scroll = ScrollView(this)
    scroll.isFillViewport = true
    scroll.setBackgroundColor(pal.bg)
    scroll.clipToPadding = false
    scroll.isVerticalScrollBarEnabled = false
    val col = SectionColumn(this).apply {
        setPadding(dp(16), dp(if (title == null) 20 else 6), dp(16), dp(48))
    }
    scroll.addView(col)
    setContentView(scroll)
    if (title != null) {
        this.title = title
        val back = iconButton(R.drawable.i_back, "Back") { finish() }
        col.addView(back, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginStart = -dp(12) })
        col.label(title, 32f, hue ?: pal.ink, Look.light(this)).apply { letterSpacing = -0.02f }
        if (sub != null) col.label(sub, 15f, pal.muted).apply { setPadding(0, dp(4), dp(24), dp(4)) }
    }
    return col
}

fun LinearLayout.text(s: String = "", size: Float = 15f, bold: Boolean = false): TextView {
    val pal = Look.p(context)
    return TextView(context).apply {
        text = s
        when {
            size >= 24f -> { // page title
                textSize = size + 6f
                typeface = Look.light(context)
                setTextColor(pal.ink)
                letterSpacing = -0.02f
                setPadding(0, context.dp(4), 0, context.dp(2))
            }
            bold -> {
                textSize = size
                typeface = Look.semibold(context)
                setTextColor(pal.ink)
                setPadding(0, context.dp(6), 0, context.dp(2))
            }
            size <= 13.5f -> {
                textSize = size
                typeface = Look.regular(context)
                setTextColor(pal.muted)
                setLineSpacing(0f, 1.15f)
                setPadding(0, context.dp(3), 0, context.dp(3))
            }
            else -> {
                textSize = size
                typeface = Look.regular(context)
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
        typeface = Look.semibold(context)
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
    b.typeface = Look.medium(ctx)
    b.stateListAnimator = null
    b.minHeight = ctx.dp(48)
    b.minimumHeight = ctx.dp(48)
    b.setPadding(ctx.dp(14), ctx.dp(10), ctx.dp(14), ctx.dp(10))
    b.maxLines = 2
    b.ellipsize = TextUtils.TruncateAt.END
    if (primary) {
        b.background = Look.pressable(ctx, pal.primary, ctx.dp(16).toFloat())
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
        imeOptions = imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING // the keyboard shouldn't learn from what you tell Leaf
        textSize = 15f
        typeface = Look.regular(context)
        setTextColor(pal.ink)
        setHintTextColor(pal.muted)
        background = Look.rounded(pal.surfaceAlt, context.dp(14).toFloat())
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

