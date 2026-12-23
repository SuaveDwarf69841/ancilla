package com.ancilla.seed

import android.animation.ValueAnimator
import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.os.Build
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.TextUtils
import android.text.style.BulletSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.CompoundButton
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

/** The building blocks of Leaf's screens, on top of the basics in Ui.kt. */

private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

fun lp(w: Int, h: Int, weight: Float = 0f, top: Int = 0, bottom: Int = 0, start: Int = 0, end: Int = 0) =
    LinearLayout.LayoutParams(w, h, weight).apply { topMargin = top; bottomMargin = bottom; marginStart = start; marginEnd = end }

fun Context.icon(res: Int, color: Int): Drawable = resources.getDrawable(res, theme).mutate().apply { setTint(color) }

fun Context.iconView(res: Int, color: Int): ImageView = ImageView(this).apply {
    setImageDrawable(icon(res, color)); scaleType = ImageView.ScaleType.CENTER_INSIDE
    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
}

/** A round 48dp icon button. [label] is what a screen reader says. */
fun Context.iconButton(res: Int, label: String, color: Int = Look.p(this).ink, fill: Int = Color.TRANSPARENT, onClick: () -> Unit): ImageButton =
    ImageButton(this).apply {
        setImageDrawable(icon(res, color))
        contentDescription = label
        background = Look.pressable(context, fill, dp(24).toFloat())
        setPadding(dp(12), dp(12), dp(12), dp(12))
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        setOnClickListener { onClick() }
    }

/** Plain text that isn't selectable, so it never steals a tap from the row it sits in. */
fun LinearLayout.label(s: CharSequence, size: Float = 15f, color: Int = Look.p(context).ink, face: Typeface = Look.regular(context)): TextView =
    TextView(context).apply {
        text = s; textSize = size; typeface = face; setTextColor(color)
        setLineSpacing(0f, if (size >= 24f) 1.05f else 1.18f)
    }.also { addView(it, lp(MATCH, WRAP)) }

/** A title for what follows, sitting directly on the page. */
fun LinearLayout.section(title: String, action: String? = null, onAction: () -> Unit = {}): TextView {
    (this as? SectionColumn)?.endSection()
    val pal = Look.p(context)
    val r = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; minimumHeight = context.dp(40) }
    val t = TextView(context).apply {
        text = title; textSize = 18f; typeface = Look.semibold(context); setTextColor(pal.ink); letterSpacing = -0.01f
        if (android.os.Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
    }
    r.addView(t, lp(0, WRAP, 1f))
    if (action != null) r.addView(quiet(context, action, onAction))
    addView(r, lp(MATCH, WRAP, top = context.dp(22), bottom = context.dp(6), start = context.dp(4)))
    return t
}

private fun quiet(ctx: Context, s: String, onClick: () -> Unit) = TextView(ctx).apply {
    text = s; textSize = 14f; typeface = Look.medium(ctx); setTextColor(Look.p(ctx).primary)
    gravity = Gravity.CENTER; minHeight = ctx.dp(44)
    setPadding(ctx.dp(12), 0, ctx.dp(12), 0)
    background = Look.pressable(ctx, Color.TRANSPARENT, ctx.dp(14).toFloat())
    asButton(); setOnClickListener { onClick() }
}

/** A light tap you can feel. It follows the phone's own touch feedback setting. [done] is the fuller one, for finishing something. */
fun View.feel(done: Boolean = false) {
    performHapticFeedback(when {
        !done -> HapticFeedbackConstants.CLOCK_TICK
        Build.VERSION.SDK_INT >= 30 -> HapticFeedbackConstants.CONFIRM
        else -> HapticFeedbackConstants.VIRTUAL_KEY
    })
}

/** Pulling this down drags [sheet] with it, and far or fast enough closes it. */
@Suppress("ClickableViewAccessibility") // Back and a tap outside close the sheet too.
private fun View.dragToClose(sheet: View, close: () -> Unit) {
    var from = 0f; var at = 0L
    setOnTouchListener { _, e ->
        val pulled = (e.rawY - from).coerceAtLeast(0f)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { from = e.rawY; at = e.eventTime; parent.requestDisallowInterceptTouchEvent(true) }
            MotionEvent.ACTION_MOVE -> sheet.translationY = pulled
            MotionEvent.ACTION_UP -> if (pulled > context.dp(110) || pulled > context.dp(40) && e.eventTime - at < 250) close() else sheet.animate().translationY(0f).setDuration(160).start()
            MotionEvent.ACTION_CANCEL -> sheet.animate().translationY(0f).setDuration(160).start()
        }
        true
    }
}

/** Tells screen readers that a plain view acts as a button. */
fun View.asButton() {
    accessibilityDelegate = object : View.AccessibilityDelegate() {
        override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(host, info)
            info.className = Button::class.java.name
        }
    }
}

/** A plain card. [fill] defaults to the page's surface colour. */
fun LinearLayout.card(fill: Int? = null, onClick: (() -> Unit)? = null, pad: Int = 18, top: Int = 8, build: LinearLayout.() -> Unit): LinearLayout {
    (this as? SectionColumn)?.endSection()
    val c = cardView(context, fill, onClick, pad)
    c.build()
    addView(c, lp(MATCH, WRAP, top = context.dp(top)))
    return c
}

fun cardView(ctx: Context, fill: Int? = null, onClick: (() -> Unit)? = null, pad: Int = 18) = LinearLayout(ctx).apply {
    orientation = LinearLayout.VERTICAL
    val color = fill ?: Look.p(ctx).surface
    val r = ctx.dp(22).toFloat()
    background = if (onClick != null) Look.pressable(ctx, color, r) else Look.rounded(color, r)
    clipToOutline = true; clipToPadding = false
    setPadding(ctx.dp(pad), ctx.dp(pad), ctx.dp(pad), ctx.dp(pad))
    if (onClick != null) { setOnClickListener { onClick() }; asButton() }
}

/** A box to fill later; it stays where it is while its contents change. */
fun LinearLayout.box(): LinearLayout {
    (this as? SectionColumn)?.endSection()
    return LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }.also { addView(it, lp(MATCH, WRAP)) }
}

/** Two or more equal tiles side by side. */
fun LinearLayout.tiles(vararg build: LinearLayout.() -> Unit): LinearLayout {
    (this as? SectionColumn)?.endSection()
    val r = LinearLayout(context)
    for ((i, b) in build.withIndex()) {
        val holder = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        holder.b()
        r.addView(holder, lp(0, MATCH, 1f, start = if (i == 0) 0 else context.dp(8)))
    }
    addView(r, lp(MATCH, WRAP, top = context.dp(8)))
    return r
}

/** A number and what it means. */
fun LinearLayout.stat(icon: Int, hue: Int, value: String, unit: String, name: String, onClick: (() -> Unit)? = null) {
    val c = cardView(context, null, onClick, 14)
    c.addView(context.iconView(icon, hue), lp(context.dp(20), context.dp(20)))
    val v = SpannableStringBuilder(value)
    if (unit.isNotEmpty()) {
        val at = v.length
        v.append(" $unit")
        v.setSpan(android.text.style.RelativeSizeSpan(0.55f), at, v.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
    c.label(v, 26f, face = Look.light(context)).apply { setPadding(0, context.dp(10), 0, 0); maxLines = 1; letterSpacing = -0.02f }
    c.label(name, 13f, Look.p(context).muted)
    addView(c, lp(MATCH, MATCH))
}

enum class Btn { PRIMARY, TONAL, QUIET, DANGER }

/** A button with an explicit weight, and an optional icon. */
fun LinearLayout.btn(label: String, style: Btn = Btn.TONAL, icon: Int? = null, wide: Boolean = true, onClick: () -> Unit): Button {
    val b = makeBtn(context, label, style, icon, onClick)
    addView(b, lp(if (wide) MATCH else WRAP, WRAP, top = context.dp(8)))
    return b
}

fun makeBtn(ctx: Context, label: String, style: Btn, icon: Int?, onClick: () -> Unit): Button = object : Button(ctx) {
    /** Keeps the icon beside the words instead of stranded at the button's edge. */
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        val d = compoundDrawablesRelative[0] ?: return
        val lines = layout ?: return
        val words = (0 until lines.lineCount).maxOfOrNull { lines.getLineWidth(it) } ?: return
        val free = (width - compoundPaddingLeft - compoundPaddingRight - words).coerceAtLeast(0f)
        d.setBounds((free / 2).toInt(), 0, (free / 2).toInt() + ctx.dp(18), ctx.dp(18))
    }
}.apply {
    val pal = Look.p(ctx)
    val red = Look.part(ctx, Seeds.BODY)
    val (fill, ink) = when (style) {
        Btn.PRIMARY -> pal.primary to pal.onPrimary
        Btn.TONAL -> pal.tonal to pal.onTonal
        Btn.QUIET -> Color.TRANSPARENT to pal.primary
        Btn.DANGER -> Look.wash(red, pal.surface, 0.14f) to red
    }
    text = label; isAllCaps = false; textSize = 15f; typeface = Look.medium(ctx); setTextColor(ink)
    letterSpacing = 0f; stateListAnimator = null
    minHeight = ctx.dp(48); minimumHeight = ctx.dp(48); minWidth = 0; minimumWidth = 0
    setPadding(ctx.dp(16), ctx.dp(8), ctx.dp(16), ctx.dp(8))
    maxLines = 2; ellipsize = TextUtils.TruncateAt.END
    background = Look.pressable(ctx, fill, ctx.dp(16).toFloat())
    if (icon != null) {
        val d = ctx.icon(icon, ink).apply { setBounds(0, 0, ctx.dp(18), ctx.dp(18)) }
        setCompoundDrawablesRelative(d, null, null, null); compoundDrawablePadding = ctx.dp(8)
    }
    setOnClickListener { onClick() }
}

/** Buttons that share a row equally. */
fun LinearLayout.btnRow(vararg b: Triple<String, Btn, () -> Unit>) {
    val r = LinearLayout(context)
    for ((i, t) in b.withIndex()) r.addView(makeBtn(context, t.first, t.second, null, t.third).apply { setPadding(context.dp(8), 0, context.dp(8), 0) },
        lp(0, WRAP, 1f, start = if (i == 0) 0 else context.dp(8)))
    addView(r, lp(MATCH, WRAP, top = context.dp(12)))
}

/** A tappable line: icon, title, what's happening there now, and an arrow. Returns the second line. */
fun LinearLayout.navRow(icon: Int?, title: String, sub: String = "", hue: Int = Look.p(context).primary, arrow: Boolean = true, onClick: () -> Unit): TextView {
    val pal = Look.p(context)
    val r = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = context.dp(60)
        setPadding(context.dp(10), context.dp(9), context.dp(6), context.dp(9))
        background = Look.pressable(context, Color.TRANSPARENT, context.dp(16).toFloat())
        setOnClickListener { onClick() }; asButton()
    }
    if (icon != null) r.addView(badge(context, icon, hue), lp(context.dp(40), context.dp(40), end = context.dp(14)))
    val words = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    words.label(title, 16f, face = Look.medium(context))
    val s = words.label(sub, 13.5f, pal.muted).apply { visibility = if (sub.isEmpty()) View.GONE else View.VISIBLE; maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
    r.addView(words, lp(0, WRAP, 1f))
    if (arrow) r.addView(context.iconView(R.drawable.i_next, pal.muted), lp(context.dp(20), context.dp(20), start = context.dp(8), end = context.dp(4)))
    addView(r, lp(MATCH, WRAP))
    return s
}

/** Set a line's text and show it only when there is something to say. */
fun TextView.say(s: CharSequence) { text = s; visibility = if (s.isEmpty()) View.GONE else View.VISIBLE }

fun badge(ctx: Context, icon: Int, hue: Int): ImageView = ctx.iconView(icon, hue).apply {
    background = Look.rounded(Look.wash(hue, Look.p(ctx).surface, if (Look.dark(ctx)) 0.16f else 0.12f), ctx.dp(13).toFloat())
    setPadding(ctx.dp(10), ctx.dp(10), ctx.dp(10), ctx.dp(10))
}

/** A setting that is on or off. */
fun LinearLayout.toggle(title: String, sub: String = "", on: Boolean, onChange: (Boolean) -> Unit): CompoundButton {
    val pal = Look.p(context)
    val sw = LeafSwitch(context).apply {
        isChecked = on
        contentDescription = title
        setOnCheckedChangeListener { _, v -> onChange(v) }
    }
    val r = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; minimumHeight = context.dp(56); setPadding(0, context.dp(4), 0, context.dp(4)); setOnClickListener { sw.toggle() } }
    val words = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(0, context.dp(4), 0, context.dp(4)); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS }
    words.label(title, 15.5f, face = Look.medium(context))
    if (sub.isNotEmpty()) words.label(sub, 13.5f, pal.muted)
    r.addView(words, lp(0, WRAP, 1f, end = context.dp(14)))
    r.addView(sw, lp(WRAP, WRAP))
    addView(r, lp(MATCH, WRAP))
    return sw
}

/** An on/off switch drawn in Leaf's own shapes. The knob always stays inside its track. */
class LeafSwitch(ctx: Context) : CompoundButton(ctx) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var at = 0f // where the knob is: 0 off, 1 on
    private var slide: ValueAnimator? = null

    init { background = null; buttonDrawable = null; isClickable = true; isFocusable = true; minWidth = 0; minHeight = 0; setPadding(0, 0, 0, 0) }

    override fun getAccessibilityClassName(): CharSequence = "android.widget.Switch"

    override fun setChecked(on: Boolean) {
        val was = isChecked
        super.setChecked(on)
        val to = if (on) 1f else 0f
        slide?.cancel()
        // The parent's constructor can get here before this class is ready, and a switch not yet on screen has nothing to show moving.
        if (was == on || !isLaidOut) { at = to; invalidate(); return }
        feel()
        slide = ValueAnimator.ofFloat(at, to).apply { duration = 140; addUpdateListener { at = it.animatedValue as Float; invalidate() }; start() }
    }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(context.dp(50), context.dp(48)) // taller than it looks, so it is easy to hit

    override fun onDraw(c: Canvas) {
        val pal = Look.p(context); val dark = Look.dark(context)
        val r = context.dp(30) / 2f; val mid = height / 2f
        paint.color = Look.wash(pal.primary, if (dark) 0xFF33433C.toInt() else 0xFFBFCCC4.toInt(), at)
        c.drawRoundRect(0f, mid - r, width.toFloat(), mid + r, r, r, paint)
        paint.color = Look.wash(pal.onPrimary, if (dark) 0xFFB9C8C0.toInt() else Color.WHITE, at)
        c.drawCircle(r + (width - 2 * r) * at, mid, r - context.dp(4), paint)
    }
}

/** One choice out of a few, always visible. */
class Segmented(ctx: Context, private val options: List<Pair<String, String>>, private var picked: String, private val onPick: (String) -> Unit) : LinearLayout(ctx) {
    init {
        background = Look.rounded(Look.p(ctx).surfaceAlt, ctx.dp(16).toFloat())
        setPadding(ctx.dp(4), ctx.dp(4), ctx.dp(4), ctx.dp(4))
        draw()
    }

    fun pick(key: String) { picked = key; draw() }

    private fun draw() {
        removeAllViews()
        val pal = Look.p(context)
        for ((key, name) in options) {
            val on = key == picked
            addView(TextView(context).apply {
                text = name; textSize = 14f; gravity = Gravity.CENTER; minHeight = context.dp(42); maxLines = 1
                typeface = if (on) Look.semibold(context) else Look.medium(context)
                setTextColor(if (on) pal.onPrimary else pal.muted)
                background = Look.pressable(context, if (on) pal.primary else Color.TRANSPARENT, context.dp(13).toFloat())
                isSelected = on; asButton()
                setOnClickListener { if (picked != key) { this@Segmented.feel(); picked = key; draw(); onPick(key) } }
            }, lp(0, WRAP, 1f))
        }
    }
}

fun LinearLayout.segmented(options: List<Pair<String, String>>, picked: String, onPick: (String) -> Unit): Segmented =
    Segmented(context, options, picked, onPick).also { addView(it, lp(MATCH, WRAP, top = context.dp(8))) }

/** Lays children out left to right, wrapping onto new lines. */
class Flow(ctx: Context, private val gap: Int) : ViewGroup(ctx) {
    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val max = MeasureSpec.getSize(wSpec)
        var x = 0; var y = 0; var line = 0
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            if (c.visibility == GONE) continue
            c.measure(MeasureSpec.makeMeasureSpec(max, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            if (x > 0 && x + c.measuredWidth > max) { x = 0; y += line + gap; line = 0 }
            x += c.measuredWidth + gap; line = maxOf(line, c.measuredHeight)
        }
        setMeasuredDimension(max, y + line)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val max = r - l
        var x = 0; var y = 0; var line = 0
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            if (c.visibility == GONE) continue
            if (x > 0 && x + c.measuredWidth > max) { x = 0; y += line + gap; line = 0 }
            c.layout(x, y, x + c.measuredWidth, y + c.measuredHeight)
            x += c.measuredWidth + gap; line = maxOf(line, c.measuredHeight)
        }
    }
}

fun chip(ctx: Context, label: String, icon: Int? = null, on: Boolean = false, onClick: () -> Unit): TextView = TextView(ctx).apply {
    val pal = Look.p(ctx)
    val ink = if (on) pal.onPrimary else pal.onTonal
    text = label; textSize = 14f; typeface = Look.medium(ctx); setTextColor(ink)
    gravity = Gravity.CENTER; minHeight = ctx.dp(44); minWidth = ctx.dp(48)
    setPadding(ctx.dp(14), ctx.dp(6), ctx.dp(14), ctx.dp(6))
    background = Look.pressable(ctx, if (on) pal.primary else pal.tonal, ctx.dp(14).toFloat())
    if (icon != null) {
        setCompoundDrawablesRelative(ctx.icon(icon, ink).apply { setBounds(0, 0, ctx.dp(16), ctx.dp(16)) }, null, null, null)
        compoundDrawablePadding = ctx.dp(7)
    }
    isSelected = on; asButton(); setOnClickListener { onClick() }
}

fun LinearLayout.flow(vararg views: View): Flow = Flow(context, context.dp(8)).also { f ->
    views.forEach { f.addView(it, ViewGroup.LayoutParams(WRAP, WRAP)) }
    addView(f, lp(MATCH, WRAP, top = context.dp(10)))
}

/** A panel that slides up from the bottom, for a short choice or form. */
fun Activity.sheet(title: String, sub: String = "", build: LinearLayout.(Dialog) -> Unit): Dialog {
    val pal = Look.p(this)
    val d = Dialog(this, android.R.style.Theme_Material_Light_Dialog)
    d.requestWindowFeature(Window.FEATURE_NO_TITLE)
    val r = dp(28).toFloat()
    val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), 0, dp(20), dp(28)) }
    val handle = FrameLayout(this).apply {
        addView(View(context).apply { background = Look.rounded(pal.line, dp(2).toFloat()) }, FrameLayout.LayoutParams(dp(36), dp(4), Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(12) })
    }
    body.addView(handle, lp(MATCH, dp(32)))
    body.label(title, 22f, face = Look.medium(this)).letterSpacing = -0.01f
    if (sub.isNotEmpty()) body.label(sub, 14.5f, pal.muted).setPadding(0, dp(4), 0, dp(8))
    body.build(d)
    val scroll = ScrollView(this).apply {
        background = GradientDrawable().apply { setColor(pal.surface); cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f) }
        clipToOutline = true; addView(body)
    }
    // When the keyboard takes room, show the button at the end of the sheet, as long as the field being typed in stays in view.
    scroll.addOnLayoutChangeListener { _, _, t, _, b, _, ot, _, ob ->
        if (b - t < ob - ot) scroll.post {
            val end = (body.height - scroll.height).coerceAtLeast(0)
            val field = body.findFocus()?.let { f -> Rect().also { f.getDrawingRect(it); body.offsetDescendantRectToMyCoords(f, it) }.top - dp(8) } ?: end
            scroll.smoothScrollTo(0, minOf(end, field.coerceAtLeast(0)))
        }
    }
    handle.dragToClose(scroll) { d.dismiss() }
    val frame = FrameLayout(this).apply { addView(scroll, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM)) }
    d.setContentView(frame, ViewGroup.LayoutParams(MATCH, WRAP))
    d.window?.apply {
        setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        setGravity(Gravity.BOTTOM); setLayout(MATCH, WRAP)
        setDimAmount(0.5f); addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        setWindowAnimations(android.R.style.Animation_InputMethod)
        @Suppress("DEPRECATION") setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        @Suppress("DEPRECATION") navigationBarColor = pal.surface
        if (Build.VERSION.SDK_INT >= 30) {
            // The sheet reaches the bottom edge of the screen, and its words stay clear of the gesture bar and the keyboard.
            // The window has to fill the screen: Android tells a shorter one nothing about the keyboard.
            setDecorFitsSystemWindows(false)
            attributes = attributes.apply { fitInsetsTypes = 0 }
            setLayout(MATCH, MATCH); frame.layoutParams = FrameLayout.LayoutParams(MATCH, MATCH)
            // Without this flag a dialog that fills the screen gets a black bar along the top and the bottom.
            addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
            @Suppress("DEPRECATION") run {
                statusBarColor = Color.TRANSPARENT; navigationBarColor = Color.TRANSPARENT
                isStatusBarContrastEnforced = false; isNavigationBarContrastEnforced = false
            }
            // Dark marks for the gesture bar on a light sheet; the clock above stays light over the dimmed page.
            val lightNav = android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            decorView.windowInsetsController?.setSystemBarsAppearance(if (Look.dark(this@sheet)) 0 else lightNav, lightNav or android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS)
            frame.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            frame.setOnClickListener { d.cancel() } // The space above the sheet is part of the window now.
            frame.setOnApplyWindowInsetsListener { _, i ->
                val keyboard = i.getInsets(WindowInsets.Type.ime()).bottom
                frame.setPadding(0, i.getInsets(WindowInsets.Type.statusBars()).top, 0, keyboard)
                body.setPadding(dp(20), 0, dp(20), dp(28) + if (keyboard > 0) 0 else i.getInsets(WindowInsets.Type.navigationBars()).bottom)
                i
            }
        }
    }
    d.setCanceledOnTouchOutside(true)
    if (!isFinishing) d.show()
    return d
}

/** A question with one consequence, asked in a sheet. */
fun Activity.confirm(title: String, sub: String, yes: String, danger: Boolean = false, onYes: () -> Unit) {
    sheet(title, sub) { d ->
        btnRow(
            Triple("Cancel", Btn.TONAL) { d.dismiss() },
            Triple(yes, if (danger) Btn.DANGER else Btn.PRIMARY) { d.dismiss(); onYes() },
        )
    }
}

/** The little Markdown a small model tends to write: bold, bullets and headings. */
object Prose {
    private val BOLD = Regex("\\*\\*(.+?)\\*\\*")

    fun render(ctx: Context, s: String): CharSequence {
        val out = SpannableStringBuilder()
        for ((i, raw) in s.trim().lines().withIndex()) {
            if (i > 0) out.append("\n")
            val start = out.length
            val bullet = Regex("^\\s*[-*•]\\s+").find(raw)
            val head = Regex("^#{1,4}\\s+").find(raw)
            val line = when { bullet != null -> raw.substring(bullet.range.last + 1); head != null -> raw.substring(head.range.last + 1); else -> raw }
            var at = 0
            for (m in BOLD.findAll(line)) {
                out.append(line, at, m.range.first)
                val b = out.length
                out.append(m.groupValues[1])
                out.setSpan(StyleSpan(Typeface.BOLD), b, out.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                at = m.range.last + 1
            }
            out.append(line, at, line.length)
            if (head != null) out.setSpan(StyleSpan(Typeface.BOLD), start, out.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (bullet != null && out.length > start) out.setSpan(BulletSpan(ctx.dp(8), Look.p(ctx).primary, ctx.dp(2).coerceAtLeast(2)), start, out.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return out
    }
}

/** A round tick you tap to finish something. With [onTap] the words open what else you can do with it. */
fun LinearLayout.tickRow(title: String, sub: String = "", indent: Int = 0, hue: Int = Look.p(context).primary, onMore: (() -> Unit)? = null, onTap: (() -> Unit)? = null, onTick: () -> Unit) {
    val pal = Look.p(context)
    val r = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; minimumHeight = context.dp(52) }
    val tick = ImageButton(context).apply {
        contentDescription = "Done: $title"
        background = Look.pressable(context, Color.TRANSPARENT, context.dp(24).toFloat())
        setImageDrawable(GradientDrawable().apply { shape = GradientDrawable.OVAL; setStroke(context.dp(2), hue); setSize(context.dp(22), context.dp(22)) })
        setOnClickListener {
            feel(done = true)
            setImageDrawable(context.icon(R.drawable.i_check, hue)); isEnabled = false
            postDelayed({ onTick() }, 220)
        }
    }
    r.addView(tick, lp(context.dp(48), context.dp(48), start = context.dp(indent * 20)))
    val words = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(context.dp(2), context.dp(6), 0, context.dp(6)) }
    words.label(title, 15.5f)
    if (sub.isNotEmpty()) words.label(sub, 13f, pal.muted)
    if (onTap == null) r.addView(words, lp(0, WRAP, 1f)) else r.addView(LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL; minimumHeight = context.dp(52)
        background = Look.pressable(context, Color.TRANSPARENT, context.dp(14).toFloat())
        addView(words, lp(0, WRAP, 1f))
        addView(context.iconView(R.drawable.i_next, pal.muted), lp(context.dp(18), context.dp(18), start = context.dp(8), end = context.dp(4)))
        setOnClickListener { onTap() }; asButton()
    }, lp(0, WRAP, 1f))
    if (onMore != null) r.addView(context.iconButton(R.drawable.i_close, "Drop: $title", pal.muted) { onMore() }, lp(context.dp(44), context.dp(44)))
    // The ring lines up with the card's text while the area you can tap reaches into its margin.
    addView(r, lp(MATCH, WRAP, start = context.dp(-12)))
}

/**
 * Weeks as a calendar, Monday first and ending with this week. [level] shades a day from 0 to 1 (null is nothing
 * recorded), [says] is what a screen reader hears, and [onTap] makes the days up to today buttons.
 */
fun LinearLayout.dayGrid(today: LocalDate, weeks: Int, hue: Int, level: (LocalDate) -> Float?, says: (LocalDate) -> String, onTap: ((LocalDate) -> Unit)? = null) {
    val pal = Look.p(context)
    val first = today.with(DayOfWeek.MONDAY).minusWeeks(weeks - 1L)
    addView(LinearLayout(context).apply {
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        for (d in DayOfWeek.values()) label(d.getDisplayName(TextStyle.SHORT, Locale.getDefault()), 12f, pal.muted).apply { gravity = Gravity.CENTER; layoutParams = lp(0, WRAP, 1f) }
    }, lp(MATCH, WRAP, top = context.dp(12), bottom = context.dp(4)))
    for (w in 0 until weeks) addView(LinearLayout(context).apply {
        for (n in 0..6) {
            val day = first.plusDays(w * 7L + n)
            if (day.isAfter(today)) { addView(View(context), lp(0, context.dp(44), 1f)); continue }
            val shade = level(day)?.coerceIn(0f, 1f)
            val fill = if (shade == null) Look.wash(hue, pal.surface, 0.07f) else Look.wash(hue, pal.surface, 0.25f + 0.75f * shade)
            addView(TextView(context).apply {
                // The month is named where it starts, and on the very first day shown.
                val named = day.dayOfMonth == 1 || day == first
                text = if (named) day.dayOfMonth.toString() + " " + day.month.getDisplayName(TextStyle.SHORT, Locale.getDefault()) else day.dayOfMonth.toString()
                textSize = if (named) 11f else 13f; maxLines = 1; gravity = Gravity.CENTER; includeFontPadding = false
                typeface = if (day == today) Look.semibold(context) else Look.regular(context)
                setTextColor(if (shade == null) pal.muted else if (shade > 0.5f) pal.surface else pal.ink)
                background = InsetDrawable(Look.pressable(context, fill, context.dp(10).toFloat()), context.dp(2))
                contentDescription = says(day)
                if (onTap != null) { asButton(); setOnClickListener { feel(done = shade == null); onTap(day) } }
            }, lp(0, context.dp(44), 1f))
        }
    }, lp(MATCH, WRAP))
}

/** A habit: a round tick for today, and a dot for each of the last seven days. [week] ends today. */
fun LinearLayout.habitRow(name: String, perWeek: Int, week: List<Boolean>, hue: Int, onMore: (() -> Unit)? = null, onOpen: (() -> Unit)? = null, onTap: () -> Unit) {
    val pal = Look.p(context)
    val done = week.last()
    val sub = "${week.count { it }} of $perWeek day${if (perWeek == 1) "" else "s"} this week"
    val r = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; minimumHeight = context.dp(60) }
    r.addView(ImageButton(context).apply {
        contentDescription = if (done) "$name, done today" else "Mark $name done today"
        background = InsetDrawable(Look.pressable(context, if (done) hue else Look.wash(hue, pal.surface, 0.14f), context.dp(18).toFloat()), context.dp(6))
        setImageDrawable(context.icon(R.drawable.i_check, if (done) pal.surface else Look.wash(hue, pal.surface, 0.55f)))
        setPadding(context.dp(14), context.dp(14), context.dp(14), context.dp(14)); scaleType = ImageView.ScaleType.CENTER_INSIDE
        setOnClickListener { feel(done = !done); onTap() }
    }, lp(context.dp(48), context.dp(48), start = context.dp(-6), end = context.dp(8)))
    val words = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(0, context.dp(8), 0, context.dp(8)) }
    words.label(name.replaceFirstChar { it.uppercase() }, 15.5f, face = Look.medium(context))
    words.label(sub, 13f, pal.muted)
    if (onOpen != null) { r.contentDescription = "${name.replaceFirstChar { it.uppercase() }}, $sub. See its weeks"; r.asButton(); r.setOnClickListener { onOpen() } }
    r.addView(words, lp(0, WRAP, 1f, end = context.dp(8)))
    for (d in week) r.addView(View(context).apply {
        background = Look.rounded(if (d) hue else Look.wash(hue, pal.surface, 0.18f), context.dp(4).toFloat())
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }, lp(context.dp(8), context.dp(8), start = context.dp(4)))
    if (onMore != null) r.addView(context.iconButton(R.drawable.i_close, "Stop tracking $name", pal.muted) { onMore() }, lp(context.dp(44), context.dp(44), start = context.dp(4)))
    addView(r, lp(MATCH, WRAP))
}

/** A single-line field with a round button at its end. */
fun LinearLayout.addField(hint: String, icon: Int = R.drawable.i_plus, action: String = "Add", onAdd: (String) -> Unit): android.widget.EditText {
    val pal = Look.p(context)
    val r = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; background = Look.rounded(pal.surfaceAlt, context.dp(16).toFloat()); setPadding(context.dp(2), 0, context.dp(2), 0) }
    val e = r.input(hint).apply { background = null }
    e.layoutParams = lp(0, WRAP, 1f)
    fun go() { val t = e.text.toString().trim(); if (t.isNotEmpty()) { onAdd(t) } }
    r.addView(context.iconButton(icon, action, pal.primary) { go() }, lp(context.dp(48), context.dp(48)))
    e.imeOptions = e.imeOptions or android.view.inputmethod.EditorInfo.IME_ACTION_DONE
    e.setOnEditorActionListener { _, _, _ -> go(); true }
    addView(r, lp(MATCH, WRAP, top = context.dp(8)))
    return e
}

/** Hides the keyboard. */
fun Activity.hideKeyboard() {
    val v = currentFocus ?: return
    getSystemService(android.view.inputmethod.InputMethodManager::class.java)?.hideSoftInputFromWindow(v.windowToken, 0)
    v.clearFocus()
}


val MOODS = listOf("Low", "Meh", "OK", "Good", "Great")

/** Five dots from small to large, one per mood. [picked] is 1 to 5, or 0 for not yet today. */
fun LinearLayout.moodPicker(picked: Int, onPick: (Int) -> Unit) {
    val pal = Look.p(context)
    val hue = Look.part(context, Seeds.MIND)
    val r = LinearLayout(context)
    for (i in 1..5) {
        val on = i == picked
        val cell = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            background = Look.pressable(context, if (on) Look.wash(hue, pal.surface, 0.16f) else Color.TRANSPARENT, context.dp(16).toFloat())
            setPadding(0, context.dp(8), 0, context.dp(8))
            contentDescription = MOODS[i - 1]; isSelected = on; asButton()
            setOnClickListener { feel(); onPick(i) }
        }
        val s = context.dp(12 + i * 4)
        val dot = View(context).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(if (on) hue else Look.wash(hue, pal.surface, 0.20f + i * 0.11f)) } }
        val slot = FrameLayout(context).apply { addView(dot, FrameLayout.LayoutParams(s, s, Gravity.CENTER)) }
        cell.addView(slot, lp(MATCH, context.dp(36)))
        cell.label(MOODS[i - 1], 13f, if (on) pal.ink else pal.muted, if (on) Look.semibold(context) else Look.regular(context)).apply { gravity = Gravity.CENTER; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
        r.addView(cell, lp(0, WRAP, 1f))
    }
    addView(r, lp(MATCH, WRAP, top = context.dp(6)))
}
