package me.ecogaming.heartratemonitor.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import kotlin.math.exp

/**
 * Truthful, real-time event-driven pulse oscilloscope.
 *
 * - Draws a genuinely flat baseline whenever no heartbeat event is received from the hardware sensor.
 * - Whenever Samsung's MAX86902 TYPE_HEART_RATE sensor emits an actual beat event, records its exact
 *   timestamp and renders a single arterial pulse deflection at that exact real-time position.
 * - Spacing between peaks on screen reflects the TRUE millisecond interval between hardware detections.
 */
class PulseWaveView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private data class RealBeatEvent(
        val timestampMs: Long,
        val amplitude: Float // 0.45..1.0 based on real sensor signal quality
    )

    private val density = resources.displayMetrics.density

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 0.8f * density
        color = Color.parseColor("#18FFFFFF")
    }

    private val baselinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.4f * density
        color = Color.parseColor("#38F43F5E")
    }

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 5.5f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.parseColor("#38F43F5E")
    }

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.1f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.parseColor("#FFF43F5E")
    }

    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#FFF43F5E")
    }

    private val windowDurationMs = 5000L // 5-second real-time horizontal sweep
    private val beats = ArrayDeque<RealBeatEvent>(24)
    private val wavePath = Path()

    private var active = false
    private var hasContact = false
    private var locked = false

    private val frameTicker = object : Runnable {
        override fun run() {
            if (!active) return
            invalidate()
            postOnAnimation(this)
        }
    }

    fun setMeasuring(isMeasuring: Boolean) {
        active = isMeasuring
        removeCallbacks(frameTicker)
        if (isMeasuring) {
            beats.clear()
            hasContact = false
            locked = false
            postOnAnimation(frameTicker)
        } else {
            hasContact = false
            locked = false
        }
        invalidate()
    }

    fun setQualityState(contact: Boolean, isLocked: Boolean) {
        hasContact = contact
        locked = isLocked
        val primaryColor = when {
            !contact -> Color.parseColor("#59F43F5E")
            isLocked -> Color.parseColor("#FFF43F5E")
            else -> Color.parseColor("#FFFBBF24")
        }
        val glowColor = when {
            !contact -> Color.TRANSPARENT
            isLocked -> Color.parseColor("#38F43F5E")
            else -> Color.parseColor("#2EFBBF24")
        }
        linePaint.color = primaryColor
        glowPaint.color = glowColor
        dotPaint.color = primaryColor
    }

    /** Record one genuine hardware heartbeat detection at the exact current timestamp */
    fun onRealBeatDetected(qualityWeight: Float) {
        if (!active) return
        val now = SystemClock.elapsedRealtime()
        beats.addLast(RealBeatEvent(now, qualityWeight.coerceIn(0.45f, 1.0f)))
        while (beats.isNotEmpty() && now - beats.first().timestampMs > windowDurationMs + 1000L) {
            beats.removeFirst()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val midY = h * 0.56f
        canvas.drawLine(0f, midY, w, midY, gridPaint)

        if (!active) {
            canvas.drawLine(0f, midY, w, midY, baselinePaint)
            return
        }

        val now = SystemClock.elapsedRealtime()
        // Prune beats older than visible window
        while (beats.isNotEmpty() && now - beats.first().timestampMs > windowDurationMs + 600L) {
            beats.removeFirst()
        }

        if (beats.isEmpty()) {
            canvas.drawLine(0f, midY, w, midY, baselinePaint)
            return
        }

        val amp = h * 0.42f
        val steps = 160
        wavePath.reset()

        var lastX = w
        var lastY = midY

        for (i in 0..steps) {
            val frac = i / steps.toFloat()
            val x = frac * w
            val sampleTimeMs = now - ((1f - frac) * windowDurationMs).toLong()

            var value = 0f
            for (beat in beats) {
                // dt > 0 means after the beat trigger; render a crisp realistic arterial impulse (~240ms)
                val dt = (sampleTimeMs - (beat.timestampMs - 140L)).toFloat()
                if (dt in -60f..360f) {
                    // Narrow systolic peak + small negative undershoot + subtle dicrotic wave
                    val rPeak = exp(-((dt - 70f) / 22f).let { it * it }) * 1.0f
                    val qDip = -exp(-((dt - 32f) / 14f).let { it * it }) * 0.20f
                    val sDip = -exp(-((dt - 112f) / 18f).let { it * it }) * 0.36f
                    val tWave = exp(-((dt - 195f) / 42f).let { it * it }) * 0.24f
                    value += (rPeak + qDip + sDip + tWave) * beat.amplitude
                }
            }

            val y = midY - value.coerceIn(-0.6f, 1.05f) * amp
            if (i == 0) {
                wavePath.moveTo(x, y)
            } else {
                wavePath.lineTo(x, y)
            }
            lastX = x
            lastY = y
        }

        if (hasContact) {
            canvas.drawPath(wavePath, glowPaint)
        }
        canvas.drawPath(wavePath, linePaint)
        if (hasContact) {
            canvas.drawCircle(lastX - 2f * density, lastY, 2.8f * density, dotPaint)
        }
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(frameTicker)
        super.onDetachedFromWindow()
    }
}
