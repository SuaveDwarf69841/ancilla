package com.ancilla.memory

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.style.ForegroundColorSpan
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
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
 * belong together pull close. Bright dots are vivid, faint ones are compressed, and the colour is the
 * part of Leaf it came from. Tap one to read it. With [explore] you can also drag and pinch.
 */
class MemoryWeb(ctx: Context, private val nodes: List<MemoryBrain.Hit>, private val links: List<Triple<Long, Long, Double>>, private val explore: Boolean = false, private val onPick: (MemoryBrain.Hit) -> Unit) : View(ctx) {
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

    /** Groups of linked memories, each named by the word its members share. */
    private val topics = Topics.of(nodes.map { Text.terms(subject(it.text)) }, pairs)

    private val hues = nodes.map { Look.part(ctx, source(it.kind)) }

    // Where the page is looking, when you can move around in it.
    private var zoom = 1f
    private var panX = 0f
    private var panY = 0f
    private fun sx(i: Int) = (x[i] - width / 2f) * zoom + width / 2f + panX
    private fun sy(i: Int) = (y[i] - height / 2f) * zoom + height / 2f + panY

    private fun look(z: Float, px: Float, py: Float) {
        zoom = z.coerceIn(1f, 6f)
        val mx = width * (zoom - 0.4f) / 2; val my = height * (zoom - 0.4f) / 2
        panX = px.coerceIn(-mx, mx); panY = py.coerceIn(-my, my)
        invalidate()
    }

    private val pinch = ScaleGestureDetector(ctx, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(g: ScaleGestureDetector): Boolean {
            val z = (zoom * g.scaleFactor).coerceIn(1f, 6f); val by = z / zoom
            // Keep whatever is under the fingers in place.
            val fx = g.focusX - width / 2f; val fy = g.focusY - height / 2f
            look(z, fx - (fx - panX) * by, fy - (fy - panY) * by)
            return true
        }
    })
    private val hands = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onSingleTapUp(e: MotionEvent): Boolean { pick(e.x, e.y); return true }
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean { if (explore) look(zoom, panX - dx, panY - dy); return explore }
    })

    private fun pick(px: Float, py: Float) {
        val i = nodes.indices.minByOrNull { hypot(sx(it) - px, sy(it) - py) } ?: return
        if (hypot(sx(i) - px, sy(i) - py) < 32 * d) onPick(nodes[i])
    }

    private fun size(i: Int) = (4f + 1.7f * sqrt(degree[i].toFloat())) * d

    override fun onDraw(c: Canvas) {
        val dark = Look.dark(context)
        for ((i, j, w) in pairs) {
            line.strokeWidth = (0.8f + 1.6f * w.coerceAtMost(1f)) * d
            line.color = Look.fade(hue, (0.16f + 0.4f * w).coerceAtMost(0.55f))
            c.drawLine(sx(i), sy(i), sx(j), sy(j), line)
        }
        for (i in nodes.indices) {
            val s = size(i)
            if (dark) { dot.color = Look.fade(hues[i], 0.14f); c.drawCircle(sx(i), sy(i), s * 2.1f, dot) }
            dot.color = Look.wash(hues[i], pal.surface, when (nodes[i].tier) { 0 -> 1f; 1 -> 0.6f; else -> 0.32f })
            c.drawCircle(sx(i), sy(i), s, dot)
        }
        // Name only a few, and never one on top of another, so the web stays readable.
        val taken = ArrayList<RectF>()
        for (t in topics) {
            if (taken.size >= 5 * zoom) break
            val i = t.hub; val name = t.name.replaceFirstChar { it.uppercase() }
            if (sx(i) < 0 || sx(i) > width || sy(i) < 0 || sy(i) > height) continue
            val half = txt.measureText(name) / 2
            val cx = sx(i).coerceIn(half + 8 * d, max(half + 8 * d, width - half - 8 * d)); val base = sy(i) + size(i) + 14 * d
            val r = RectF(cx - half - 4 * d, base - 13 * d, cx + half + 4 * d, base + 5 * d)
            if (taken.any { RectF.intersects(it, r) } ) continue
            taken.add(r)
            txt.style = Paint.Style.STROKE; txt.strokeWidth = 4 * d; txt.color = if (explore) pal.bg else pal.surface; c.drawText(name, cx, base, txt)
            txt.style = Paint.Style.FILL; txt.color = pal.ink; c.drawText(name, cx, base, txt)
        }
    }

    @Suppress("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (explore) pinch.onTouchEvent(e)
        if (!pinch.isInProgress) hands.onTouchEvent(e)
        return true
    }

    companion object {
        private const val ADDED = "Added to library: "

        /** A library entry is about its title. The opening lines that follow are often the same from guide to guide. */
        private fun subject(text: String) = if (text.startsWith(ADDED)) text.removePrefix(ADDED).substringBefore(". ") else text

        /** The part of Leaf a memory came from, which gives it its colour. */
        private fun source(kind: String) = when (kind) {
            "body", "bodyweight", "fuel" -> Seeds.BODY
            "mood", "insight", "habit", "focus", "journal", "winddown", "doomscroll" -> Seeds.MIND
            "knowledge", "find", "field", "trip", "project", "tutor" -> Seeds.KNOWLEDGE
            else -> Seeds.MEMORY
        }

        /** What the colours mean, or null while there is only one. */
        fun legend(ctx: Context, nodes: List<MemoryBrain.Hit>): CharSequence? {
            val here = nodes.map { source(it.kind) }.toSet()
            if (here.size < 2) return null
            val out = SpannableStringBuilder()
            for ((part, name) in listOf(Seeds.MEMORY to "Notes and chats", Seeds.BODY to "Body", Seeds.MIND to "Mind", Seeds.KNOWLEDGE to "Learning and finds")) if (part in here) {
                if (out.isNotEmpty()) out.append("   ")
                out.append("\u25CF", ForegroundColorSpan(Look.part(ctx, part)), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE).append("\u00A0").append(name.replace(' ', '\u00A0'))
            }
            return out
        }
    }
}
