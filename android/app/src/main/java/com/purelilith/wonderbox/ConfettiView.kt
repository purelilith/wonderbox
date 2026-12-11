package com.purelilith.wonderbox

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.random.Random

/** Конфетти из смайликов для финала квеста. start() запускает на несколько секунд, потом само затихает. */
class ConfettiView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {

    private class Bit(var x: Float, var y: Float, val vy: Float, val sway: Float, val phase: Float, val size: Float, val glyph: String, val spin: Float)

    private val glyphs = listOf("🎉", "✨", "⭐", "🎊", "💛", "🌟")
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val bits = ArrayList<Bit>()
    private var t = 0f
    private var animator: ValueAnimator? = null

    fun start(durationMs: Long = 4500) {
        val d = resources.displayMetrics.density
        val w = width.toFloat().coerceAtLeast(1f)
        bits.clear()
        repeat(46) {
            bits.add(Bit(Random.nextFloat() * w, -Random.nextFloat() * height.coerceAtLeast(1), (160 + Random.nextFloat() * 220) * d,
                (10 + Random.nextFloat() * 30) * d, Random.nextFloat() * 6.28f, (16 + Random.nextFloat() * 22) * d,
                glyphs.random(), (Random.nextFloat() - 0.5f) * 120f))
        }
        t = 0f
        animator?.cancel()
        animator = ValueAnimator.ofFloat(0f, durationMs / 1000f).apply {
            duration = durationMs
            interpolator = LinearInterpolator()
            addUpdateListener {
                val now = it.animatedValue as Float
                val dt = now - t
                t = now
                for (b in bits) b.y += b.vy * dt
                invalidate()
            }
            start()
        }
    }

    override fun onDraw(c: Canvas) {
        for (b in bits) {
            if (b.y < -b.size || b.y > height + b.size) continue
            paint.textSize = b.size
            c.save()
            c.translate(b.x + Math.sin((t * 2 + b.phase).toDouble()).toFloat() * b.sway, b.y)
            c.rotate(b.spin * t)
            c.drawText(b.glyph, 0f, b.size / 3f, paint)
            c.restore()
        }
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        super.onDetachedFromWindow()
    }
}
