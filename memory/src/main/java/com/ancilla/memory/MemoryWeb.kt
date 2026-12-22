package com.ancilla.memory

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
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
                dx[i] += (w / 2 - x[i]) * 1.6f; dy[i] += (h / 2 - y[i]) * 2.2f
                val len = max(1f, hypot(dx[i], dy[i])); val s = min(len, heat) / len
                x[i] += dx[i] * s; y[i] += dy[i] * s
            }
            heat *= 0.972f
        }
        fit(x, 28 * d, w - 28 * d); fit(y, 24 * d, h - 34 * d)
    }

    /** Centres the finished web, stretching or shrinking it to use the space without distorting it much. */
    private fun fit(v: FloatArray, from: Float, to: Float) {
        val lo = v.minOrNull() ?: return; val hi = v.maxOrNull() ?: return
        val scale = if (hi - lo < 1f) 1f else min((to - from) / (hi - lo), 1.8f)
        for (i in v.indices) v[i] = (from + to) / 2 + (v[i] - (lo + hi) / 2) * scale
    }

    /** Up to five short names for the best-connected memories, using the words that set each one apart. */
    private val names: List<Pair<Int, String>> = run {
        val terms = nodes.map { Text.terms(it.text).distinct() }
        val common = terms.flatten().groupingBy { it }.eachCount()
        nodes.indices.filter { degree[it] > 0 }.sortedByDescending { degree[it] }.mapNotNull { i ->
            val keep = terms[i].sortedBy { common[it] ?: 0 }.take(2).toSet()
            terms[i].filter { it in keep }.joinToString(" ").takeIf { it.isNotBlank() }?.let { i to it }
        }.distinctBy { it.second }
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
        // Name only a few, and never one on top of another, so the web stays readable.
        val taken = ArrayList<RectF>()
        for ((i, name) in names) {
            if (taken.size == 5) break
            val half = txt.measureText(name) / 2
            val cx = x[i].coerceIn(half + 8 * d, max(half + 8 * d, width - half - 8 * d)); val base = y[i] + size(i) + 14 * d
            val r = RectF(cx - half - 4 * d, base - 13 * d, cx + half + 4 * d, base + 5 * d)
            if (taken.any { RectF.intersects(it, r) } || nodes.indices.any { it != i && r.contains(x[it], y[it]) }) continue
            taken.add(r)
            txt.style = Paint.Style.STROKE; txt.strokeWidth = 4 * d; txt.color = pal.surface; c.drawText(name, cx, base, txt)
            txt.style = Paint.Style.FILL; txt.color = pal.ink; c.drawText(name, cx, base, txt)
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
