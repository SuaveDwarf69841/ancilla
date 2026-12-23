package com.ancilla.core

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import com.ancilla.seed.Look
import com.ancilla.seed.dp
import com.ancilla.seed.feel
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Your skills as a young tree. Each branch is a skill: its leaf grows with the number, and the buds along
 * it are what the skill unlocks, filled in once you have them. Tap a branch to go to its card.
 */
class SkillTree(ctx: Context, private val skills: List<Skill>, private val onPick: (Int) -> Unit) : View(ctx) {
    class Skill(val name: String, val value: Double, val hue: Int, val unlocks: List<Int>)

    private val pal = Look.p(ctx)
    private val d = resources.displayMetrics.density
    private val wood = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; color = Look.wash(pal.primary, pal.surface, 0.45f) }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.5f * d; strokeCap = Paint.Cap.ROUND }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 14.5f * resources.displayMetrics.scaledDensity }
    private val path = Path()
    private val at = FloatArray(2)
    private var grown = 0f

    init {
        contentDescription = "Your skills: " + skills.joinToString(", ") { "${it.name} %.0f".format(it.value) }
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 700; interpolator = DecelerateInterpolator()
            addUpdateListener { grown = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), context.dp(70 + 56 * skills.size))

    private fun side(i: Int) = if (i % 2 == 0) -1 else 1
    private fun root(i: Int) = height - 44 * d - i * 56 * d
    private fun tipY(i: Int) = root(i) - 34 * d
    private fun tipX(i: Int) = width / 2f + side(i) * width * 0.27f

    override fun onDraw(c: Canvas) {
        val cx = width / 2f
        val top = root(skills.size - 1) - 6 * d
        // The trunk narrows as it climbs.
        path.reset()
        path.moveTo(cx - 6 * d, height - 6 * d); path.quadTo(cx - 2 * d, height * 0.6f, cx - 1.2f * d, top)
        path.lineTo(cx + 1.2f * d, top); path.quadTo(cx + 2 * d, height * 0.6f, cx + 6 * d, height - 6 * d); path.close()
        fill.color = wood.color
        c.drawPath(path, fill)
        for ((i, s) in skills.withIndex()) branch(c, i, s)
    }

    private fun branch(c: Canvas, i: Int, s: Skill) {
        val cx = width / 2f; val side = side(i); val x = tipX(i); val y = tipY(i)
        path.reset(); path.moveTo(cx, root(i)); path.cubicTo(cx + side * width * 0.04f, root(i) - 26 * d, cx + side * width * 0.12f, y, x, y)
        wood.strokeWidth = 2.5f * d
        c.drawPath(path, wood)
        val along = PathMeasure(path, false)
        for ((n, need) in s.unlocks.withIndex()) {
            along.getPosTan(along.length * (0.48f + 0.18f * n), at, null)
            val got = s.value >= need
            fill.color = if (got) s.hue else pal.surface
            c.drawCircle(at[0], at[1], 5 * d, fill)
            if (!got) { line.color = Look.wash(s.hue, pal.surface, 0.55f); c.drawCircle(at[0], at[1], 4.5f * d, line) }
        }
        // The square root keeps a beginner's leaf big enough to see while there's still room to grow.
        val len = (18 + 44 * sqrt((s.value / Stats.TOP).coerceIn(0.0, 1.0)).toFloat()) * d * grown
        c.save(); c.translate(x, y); c.rotate(if (side > 0) -32f else -148f)
        path.reset(); path.moveTo(0f, 0f); path.quadTo(len * 0.45f, -len * 0.5f, len, 0f); path.quadTo(len * 0.45f, len * 0.5f, 0f, 0f); path.close()
        fill.color = s.hue; c.drawPath(path, fill)
        line.color = Look.wash(s.hue, pal.surface, 0.45f); c.drawLine(len * 0.12f, 0f, len * 0.8f, 0f, line)
        c.restore()

        val number = "%.0f".format(s.value)
        text.typeface = Look.medium(context); val nameWide = text.measureText(s.name + "  ")
        text.typeface = Look.semibold(context); val wide = nameWide + text.measureText(number)
        val left = (x + side * 8 * d - wide / 2).coerceIn(0f, width - wide)
        val base = y + 26 * d
        text.color = s.hue; c.drawText(number, left + nameWide, base, text)
        text.typeface = Look.medium(context); text.color = pal.ink; c.drawText(s.name, left, base, text)
    }

    @Suppress("ClickableViewAccessibility") // A shortcut only: the same cards are right below, in order.
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> return true
            MotionEvent.ACTION_UP -> skills.indices.filter { (e.x > width / 2f) == (side(it) > 0) }.minByOrNull { abs(e.y - tipY(it)) }
                ?.takeIf { abs(e.y - tipY(it)) < 50 * d }?.let { feel(); onPick(it) }
        }
        return true
    }
}
