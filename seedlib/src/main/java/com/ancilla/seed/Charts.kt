package com.ancilla.seed

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import kotlin.math.max
import kotlin.math.min

/** An open ring that fills to [value] (0 to 1), with a word or number in the middle. */
class Ring(ctx: Context, private val hue: Int) : View(ctx) {
    var value = 0f; set(v) { field = v.coerceIn(0f, 1f); invalidate() }
    var big = ""; set(v) { field = v; contentDescription = "$v $small"; invalidate() }
    var small = ""; set(v) { field = v; contentDescription = "$big $v"; invalidate() }
    private val pal = Look.p(ctx)
    private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val box = RectF()

    override fun onDraw(c: Canvas) {
        val s = min(width, height).toFloat()
        val w = s * 0.075f
        arc.strokeWidth = w
        box.set((width - s) / 2 + w, (height - s) / 2 + w, (width + s) / 2 - w, (height + s) / 2 - w)
        arc.color = Look.wash(hue, pal.surface, 0.16f)
        c.drawArc(box, 135f, 270f, false, arc)
        arc.color = hue
        if (value > 0) c.drawArc(box, 135f, 270f * value, false, arc)
        txt.typeface = Look.light(context); txt.textSize = s * (if (big.length > 3) 0.22f else 0.33f); txt.color = pal.ink
        c.drawText(big, width / 2f, height / 2f + txt.textSize * 0.32f, txt)
        txt.typeface = Look.medium(context); txt.textSize = s * 0.095f; txt.color = pal.muted
        c.drawText(small, width / 2f, height / 2f + s * 0.34f, txt)
    }
}

/** A week or two of days as bars, with an optional target line. Null means no data that day. */
class Bars(ctx: Context, private val hue: Int, private val values: List<Double?>, private val labels: List<String>,
           private val target: Double? = null, private val fmt: (Double) -> String) : View(ctx) {
    private val pal = Look.p(ctx)
    private val d = resources.displayMetrics.density
    private val sp = resources.displayMetrics.scaledDensity
    private val bar = Paint(Paint.ANTI_ALIAS_FLAG)
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; textSize = 12f * sp }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = d; pathEffect = android.graphics.DashPathEffect(floatArrayOf(4 * d, 4 * d), 0f) }
    private val box = RectF()

    init {
        contentDescription = labels.zip(values).joinToString("; ") { (l, v) -> "$l ${v?.let(fmt) ?: "no data"}" }
    }

    override fun onDraw(c: Canvas) {
        val top = 20 * d; val bottom = height - 22 * d
        val peak = max(values.filterNotNull().maxOrNull() ?: 1.0, target ?: 0.0) * 1.02
        val slot = width / values.size.toFloat()
        val bw = min(slot * 0.62f, 30 * d)
        target?.let {
            val y = (bottom - (bottom - top) * (it / peak)).toFloat()
            line.color = pal.muted
            c.drawLine(0f, y, width.toFloat(), y, line)
        }
        for ((i, v) in values.withIndex()) {
            val x = slot * i + slot / 2
            val last = i == values.size - 1
            txt.color = if (last) pal.ink else pal.muted
            txt.typeface = if (last) Look.semibold(context) else Look.regular(context)
            c.drawText(labels[i], x, height - 5 * d, txt)
            if (v == null) { bar.color = pal.line; c.drawCircle(x, bottom - 3 * d, 2 * d, bar); continue }
            val h = ((bottom - top) * (v / peak)).toFloat().coerceAtLeast(4 * d)
            box.set(x - bw / 2, bottom - h, x + bw / 2, bottom)
            bar.color = if (last) hue else Look.wash(hue, pal.surface, if (Look.dark(context)) 0.42f else 0.38f)
            c.drawRoundRect(box, 7 * d, 7 * d, bar)
            if (last || values.size <= 7) {
                // A halo in the card's colour keeps the number clear of the target line.
                val ink = txt.color
                txt.style = Paint.Style.STROKE; txt.strokeWidth = 5 * d; txt.color = pal.surface
                c.drawText(fmt(v), x, bottom - h - 6 * d, txt)
                txt.style = Paint.Style.FILL; txt.color = ink
                c.drawText(fmt(v), x, bottom - h - 6 * d, txt)
            }
        }
    }
}

/** A thin progress line. [marks] (0 to 1) are drawn as notches, for the next unlocks. */
class Track(ctx: Context, private val hue: Int, value: Float, private val marks: List<Float> = emptyList()) : View(ctx) {
    var value = value; set(v) { field = v; invalidate() }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()

    override fun onDraw(c: Canvas) {
        val d = resources.displayMetrics.density
        val h = 8 * d; val y = height / 2f
        val pal = Look.p(context)
        box.set(0f, y - h / 2, width.toFloat(), y + h / 2)
        p.color = Look.wash(hue, pal.surface, 0.18f)
        c.drawRoundRect(box, h / 2, h / 2, p)
        box.right = (width * value.coerceIn(0f, 1f)).coerceAtLeast(h)
        p.color = hue
        c.drawRoundRect(box, h / 2, h / 2, p)
        for (m in marks) {
            val x = width * m
            p.color = pal.surface; c.drawCircle(x, y, 7 * d, p)
            p.color = if (value >= m) hue else Look.wash(hue, pal.surface, 0.45f); c.drawCircle(x, y, 4.5f * d, p)
        }
    }
}
