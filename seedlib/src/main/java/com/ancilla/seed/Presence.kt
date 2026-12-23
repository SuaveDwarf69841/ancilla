package com.ancilla.seed

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

/**
 * Leaf itself: five translucent leaves around one light. Each leaf is a part, in that part's
 * hue, and grows longer the better the part is doing. It breathes when idle, passes light
 * around while thinking, opens to your voice while listening, and folds in when paused.
 */
class LeafPresence(ctx: Context) : View(ctx) {
    enum class Mood { IDLE, THINKING, LISTENING, SPEAKING, ASLEEP }

    companion object {
        /** Clockwise from the top. */
        val ORDER = listOf(Seeds.CORE, Seeds.KNOWLEDGE, Seeds.BODY, Seeds.MIND, Seeds.MEMORY)
    }

    var mood = Mood.IDLE
        set(v) { if (field != v) { field = v; invalidate() } }
    /** Voice loudness, 0 to 1, while listening. */
    var level = 0f
    /** Draw the drifting motes and orbit line (for the large version). */
    var ambient = true
    var onPart: ((String) -> Unit)? = null

    private val health = FloatArray(5) { 0.7f }
    private val shown = FloatArray(5) { 0.35f }
    private var open = 1f
    private var smoothLevel = 0f

    private val dark = Look.dark(ctx)
    private val hues = IntArray(5) { Look.part(ORDER[it], dark) }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val vein = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val petal = Path()
    private val shaders = arrayOfNulls<Shader>(5)
    private var core: Shader? = null
    private var halo: Shader? = null
    private var r = 0f
    private val moving = ValueAnimator.areAnimatorsEnabled()

    init { contentDescription = "Leaf" }

    fun setHealth(id: String, v: Double) {
        val i = ORDER.indexOf(id)
        if (i >= 0) { health[i] = v.toFloat().coerceIn(0f, 1f); invalidate() }
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        r = min(w, h) / 2f
        if (r <= 0) return
        // One leaf, pointing up from the centre, one unit long = r.
        petal.reset()
        petal.moveTo(0f, 0f)
        petal.cubicTo(-0.34f * r, -0.24f * r, -0.30f * r, -0.68f * r, 0f, -r)
        petal.cubicTo(0.30f * r, -0.68f * r, 0.34f * r, -0.24f * r, 0f, 0f)
        petal.close()
        for (i in 0..4) shaders[i] = LinearGradient(0f, 0f, 0f, -r,
            intArrayOf(Look.fade(hues[i], if (dark) 0.10f else 0.16f), Look.fade(hues[i], if (dark) 0.55f else 0.62f), Look.fade(hues[i], if (dark) 0.95f else 0.92f)),
            floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        val light = if (dark) 0xFFF1FFF6.toInt() else Color.WHITE
        core = RadialGradient(0f, 0f, r * 0.30f, intArrayOf(light, Look.fade(light, 0.75f), Look.fade(light, 0f)), floatArrayOf(0f, 0.32f, 1f), Shader.TileMode.CLAMP)
        halo = RadialGradient(0f, 0f, r, intArrayOf(Look.fade(hues[0], if (dark) 0.26f else 0.16f), Look.fade(hues[0], 0f)), null, Shader.TileMode.CLAMP)
        vein.strokeWidth = (r * 0.012f).coerceAtLeast(1f)
    }

    override fun onDraw(c: Canvas) {
        if (r <= 0) return
        val t = if (moving) SystemClock.uptimeMillis() / 1000.0 else 0.0
        c.save()
        c.translate(width / 2f, height / 2f)
        glow.shader = halo
        c.drawCircle(0f, 0f, r, glow)

        val want = if (mood == Mood.ASLEEP) 0.55f else 1f
        open += (want - open) * if (moving) 0.06f else 1f
        smoothLevel += (level - smoothLevel) * 0.25f

        if (ambient) {
            dot.style = Paint.Style.STROKE; dot.strokeWidth = resources.displayMetrics.density * 0.75f
            dot.color = Look.fade(hues[0], if (dark) 0.22f else 0.26f)
            c.drawCircle(0f, 0f, r * 0.93f, dot)
            dot.style = Paint.Style.FILL
            for (i in 0 until 15) {
                val a = i * 2.399 + t * (0.03 + (i % 4) * 0.012) * (if (i % 2 == 0) 1 else -1)
                val rad = r * (0.93f - 0.09f * ((i * 7) % 5) / 5f)
                dot.color = Look.fade(hues[i % 5], (0.45 + 0.35 * sin(t * 0.8 + i)).toFloat())
                c.drawCircle((cos(a) * rad).toFloat(), (sin(a) * rad).toFloat(), r * (0.009f + 0.004f * (i % 3)), dot)
            }
        }

        val turn = when (mood) { Mood.THINKING -> (t * 22 % 360).toFloat(); else -> (sin(t * 0.35) * 4).toFloat() }
        for (i in 0..4) {
            shown[i] += (health[i] - shown[i]) * if (moving) 0.05f else 1f
            val breath = (1 + 0.025 * sin(t * 1.1 + i * 0.9)).toFloat()
            val stir = when (mood) {
                Mood.THINKING -> (0.12 * maxOf(0.0, cos(t * 3.2 - i * 2 * PI / 5))).toFloat()
                Mood.LISTENING -> 0.04f + 0.22f * smoothLevel * (0.6f + 0.4f * sin(t * 9 + i * 1.7).toFloat())
                Mood.SPEAKING -> (0.07 * (0.5 + 0.5 * sin(t * 6 + i * 1.3))).toFloat()
                else -> 0f
            }
            val len = ((0.52f + 0.30f * shown[i]) * breath * open + stir).coerceAtMost(0.98f)
            c.save()
            c.rotate(turn + i * 72f)
            c.scale(len * (if (mood == Mood.ASLEEP) 0.8f else 1f), len)
            fill.shader = shaders[i]
            fill.alpha = if (mood == Mood.THINKING) (165 + 90 * maxOf(0.0, cos(t * 3.2 - i * 2 * PI / 5))).toInt() else if (mood == Mood.ASLEEP) 120 else 235
            c.drawPath(petal, fill)
            vein.color = Look.fade(if (dark) Color.WHITE else 0xFFFFFFFF.toInt(), if (dark) 0.35f else 0.7f)
            c.drawLine(0f, -0.16f * r, 0f, -0.86f * r, vein)
            c.restore()
        }
        glow.shader = core
        c.save()
        val s = (1 + 0.08 * sin(t * 1.1) + 0.5 * smoothLevel).toFloat() * open
        c.scale(s, s)
        c.drawCircle(0f, 0f, r * 0.30f, glow)
        c.restore()
        c.restore()
        // About 30 frames a second is plenty for something this slow, and half that once it has settled
        // into breathing. Fewer frames are kinder to the battery.
        val settled = (mood == Mood.IDLE || mood == Mood.ASLEEP) && smoothLevel < 0.01f &&
            abs(want - open) < 0.01f && (0..4).all { abs(health[it] - shown[it]) < 0.01f }
        if (moving && isShown && hasWindowFocus()) postInvalidateDelayed(if (settled) 66 else 33)
    }

    override fun onWindowFocusChanged(has: Boolean) { super.onWindowFocusChanged(has); if (has) invalidate() }
    override fun onVisibilityAggregated(isVisible: Boolean) { super.onVisibilityAggregated(isVisible); if (isVisible) invalidate() }

    @Suppress("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val f = onPart ?: return super.onTouchEvent(e)
        if (e.action == MotionEvent.ACTION_DOWN) return true
        if (e.action == MotionEvent.ACTION_UP) {
            val x = e.x - width / 2f; val y = e.y - height / 2f
            if (hypot(x, y) in (r * 0.12f)..r) {
                val deg = (Math.toDegrees(atan2(y, x).toDouble()) + 90 + 360 + 36) % 360
                f(ORDER[(deg / 72).toInt().coerceIn(0, 4)])
                return true
            }
        }
        return super.onTouchEvent(e)
    }

}
