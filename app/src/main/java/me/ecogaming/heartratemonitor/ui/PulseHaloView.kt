package me.ecogaming.heartratemonitor.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.min

/**
 * Native AMOLED concentric pulse halo drawn directly on Canvas.
 * Expands two subtle crimson rings in sync with the measured BPM.
 */
class PulseHaloView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density

    private val coreFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val coreBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * density
        color = Color.parseColor("#99F43F5E")
    }

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.4f * density
        color = Color.parseColor("#F43F5E")
    }

    private var phase = 0f
    private var active = false
    private var hasContact = false
    private var currentBpm = 72

    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1600L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            phase = it.animatedValue as Float
            invalidate()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val maxSide = (158f * density).toInt()
        val availW = MeasureSpec.getSize(widthMeasureSpec)
        val availH = MeasureSpec.getSize(heightMeasureSpec)
        val hMode = MeasureSpec.getMode(heightMeasureSpec)
        val side = if (hMode == MeasureSpec.UNSPECIFIED || availH <= 0) {
            min(availW, maxSide)
        } else {
            min(min(availW, availH), maxSide)
        }
        setMeasuredDimension(side, side)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val cx = w / 2f
        val cy = h / 2f
        val maxR = min(w, h) / 2f
        val coreR = maxR * 0.80f

        glowPaint.shader = RadialGradient(
            cx, cy, maxR,
            intArrayOf(
                Color.parseColor("#44F43F5E"),
                Color.parseColor("#14F43F5E"),
                Color.TRANSPARENT
            ),
            floatArrayOf(0.52f, 0.78f, 1.0f),
            Shader.TileMode.CLAMP
        )

        coreFillPaint.shader = RadialGradient(
            cx, cy - coreR * 0.28f, coreR * 1.15f,
            intArrayOf(
                Color.parseColor("#2A0A14"),
                Color.parseColor("#100508"),
                Color.parseColor("#000000")
            ),
            floatArrayOf(0f, 0.62f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val maxR = min(width, height) / 2f
        val coreR = maxR * 0.80f

        // Soft crimson outer aura
        glowPaint.alpha = when {
            active && hasContact -> 255
            active -> 165
            else -> 110
        }
        canvas.drawCircle(cx, cy, maxR, glowPaint)

        // Two staggered expanding pulse rings while measuring
        if (active) {
            val maxRingAlpha = if (hasContact) 165f else 90f
            drawPulseRing(canvas, cx, cy, coreR, maxR, phase, maxRingAlpha)
            drawPulseRing(canvas, cx, cy, coreR, maxR, (phase + 0.5f) % 1f, maxRingAlpha)
        } else {
            ringPaint.alpha = 55
            canvas.drawCircle(cx, cy, coreR + (maxR - coreR) * 0.35f, ringPaint)
        }

        // Core dark circular disc + crimson hairline border
        canvas.drawCircle(cx, cy, coreR, coreFillPaint)
        coreBorderPaint.color = when {
            active && hasContact -> Color.parseColor("#CCF43F5E")
            active -> Color.parseColor("#80FBBF24")
            else -> Color.parseColor("#4DF43F5E")
        }
        canvas.drawCircle(cx, cy, coreR, coreBorderPaint)
    }

    private fun drawPulseRing(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        startR: Float,
        endR: Float,
        progress: Float,
        maxAlpha: Float
    ) {
        val radius = startR + (endR - startR) * progress
        val alpha = ((1f - progress) * maxAlpha).toInt().coerceIn(0, 255)
        ringPaint.alpha = alpha
        canvas.drawCircle(cx, cy, radius, ringPaint)
    }

    fun setMeasuring(isMeasuring: Boolean) {
        active = isMeasuring
        if (!isMeasuring) hasContact = false
        if (isMeasuring) {
            if (!animator.isRunning) {
                animator.start()
            }
        } else {
            animator.cancel()
            phase = 0f
            invalidate()
        }
    }

    fun setContactState(contact: Boolean) {
        if (hasContact != contact) {
            hasContact = contact
            invalidate()
        }
    }

    fun updateBpm(bpm: Int) {
        if (bpm <= 0) return
        val clamped = bpm.coerceIn(45, 180)
        if (kotlin.math.abs(clamped - currentBpm) >= 4) {
            currentBpm = clamped
            // Two beats per full cycle for smooth concentric ripple
            animator.duration = (120_000L / currentBpm).coerceIn(700L, 2400L)
        }
    }

    override fun onDetachedFromWindow() {
        animator.cancel()
        super.onDetachedFromWindow()
    }
}
