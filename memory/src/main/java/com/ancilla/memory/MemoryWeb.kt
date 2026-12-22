package com.ancilla.memory

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import com.ancilla.seed.Look
import com.ancilla.seed.Seeds
import com.ancilla.seed.Text
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The web of memories, drawn: a dot for each memory and a line for each link. Memories that
 * belong together pull close. Bright dots are vivid, faint ones are compressed. Tap one to read it.
 */
class MemoryWeb(ctx: Context, private val nodes: List<MemoryBrain.Hit>, private val links: List<Triple<Long, Long, Double>>, private val onPick: (MemoryBrain.Hit) -> Unit) : View(ctx) {
    private val d = resources.displayMetrics.density
    private val pal = Look.p(ctx)
    private val hue = Look.part(ctx, Seeds.MEMORY)
    private val at = nodes.withIndex().associate { (i, n) -> n.id to i }
    private val pairs = links.mapNotNull { (a, b, w) -> val i = at[a]; val j = at[b]; if (i != null && j != null && i != j) Triple(i, j, w.toFloat()) else null }
    private val degree = IntArray(nodes.size).also { for ((i, j, _) in pairs) { it[i]++; it[j]++ } }
    private val x = FloatArray(nodes.size)
    private val y = FloatArray(nodes.size)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; textSize = 12f * resources.displayMetrics.scaledDensity; typeface = Look.medium(ctx); color = pal.ink }

    init { contentDescription = "A web of ${nodes.size} memories and ${pairs.size} links. Search or the list below reads the same memories." }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) = settle(w.toFloat(), h.toFloat())

    /** A short force simulation: everything pushes apart, links pull together. */
    private fun settle(w: Float, h: Float) {
        val n = nodes.size
        if (n == 0 || w <= 0) return
        for (i in 0 until n) { val a = i * 2.399963; val r = sqrt((i + 0.5) / n) * min(w, h) * 0.42; x[i] = (w / 2 + cos(a) * r * w / h).toFloat(); y[i] = (h / 2 + sin(a) * r).toFloat() }
        val k = sqrt(w * h / n) * 0.62f
        val dx = FloatArray(n); val dy = FloatArray(n)
        var heat = w * 0.06f
        repeat(160) {
            dx.fill(0f); dy.fill(0f)
            for (i in 0 until n) for (j in i + 1 until n) {
                val vx = x[i] - x[j]; val vy = y[i] - y[j]; val dist = max(1f, hypot(vx, vy)); val f = k * k / dist / dist
                dx[i] += vx * f; dy[i] += vy * f; dx[j] -= vx * f; dy[j] -= vy * f
            }
            for ((i, j, s) in pairs) {
                val vx = x[i] - x[j]; val vy = y[i] - y[j]; val f = hypot(vx, vy) / k * (0.4f + s.coerceAtMost(1f))
                dx[i] -= vx * f; dy[i] -= vy * f; dx[j] += vx * f; dy[j] += vy * f
            }
            for (i in 0 until n) {
                dx[i] += (w / 2 - x[i]) * 0.12f; dy[i] += (h / 2 - y[i]) * 0.2f
                val len = max(1f, hypot(dx[i], dy[i])); val s = min(len, heat) / len
                x[i] = (x[i] + dx[i] * s).coerceIn(18 * d, w - 18 * d); y[i] = (y[i] + dy[i] * s).coerceIn(18 * d, h - 26 * d)
            }
            heat *= 0.972f
        }
    }

    private fun size(i: Int) = (4f + 1.7f * sqrt(degree[i].toFloat())) * d

    override fun onDraw(c: Canvas) {
        val dark = Look.dark(context)
        for ((i, j, w) in pairs) {
            line.strokeWidth = (0.8f + 1.6f * w.coerceAtMost(1f)) * d
            line.color = Look.fade(hue, (0.16f + 0.4f * w).coerceAtMost(0.55f))
            c.drawLine(x[i], y[i], x[j], y[j], line)
        }
        for (i in nodes.indices) {
            val s = size(i)
            if (dark) { dot.color = Look.fade(hue, 0.14f); c.drawCircle(x[i], y[i], s * 2.1f, dot) }
            dot.color = Look.wash(hue, pal.surface, when (nodes[i].tier) { 0 -> 1f; 1 -> 0.6f; else -> 0.32f })
            c.drawCircle(x[i], y[i], s, dot)
        }
        // Name only the few best-connected memories, so the web stays readable.
        for (i in nodes.indices.sortedByDescending { degree[it] }.take(4)) {
            val name = Text.terms(nodes[i].text).take(2).joinToString(" ")
            val half = txt.measureText(name) / 2
            c.drawText(name, x[i].coerceIn(half, width - half), y[i] + size(i) + 14 * d, txt)
        }
    }

    @Suppress("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.action == MotionEvent.ACTION_DOWN) return true
        if (e.action == MotionEvent.ACTION_UP) {
            val i = nodes.indices.minByOrNull { hypot(x[it] - e.x, y[it] - e.y) } ?: return true
            if (hypot(x[i] - e.x, y[i] - e.y) < 32 * d) onPick(nodes[i])
        }
        return true
    }
}
