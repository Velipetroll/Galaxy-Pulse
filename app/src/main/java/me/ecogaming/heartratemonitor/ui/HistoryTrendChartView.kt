package me.ecogaming.heartratemonitor.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import kotlin.math.max
import kotlin.math.min

/**
 * Pure native AMOLED trend chart drawn on Canvas (zero third-party charting dependencies).
 * Displays chronological BPM history (up to last 20 readings) over a subtle 60-100 bpm healthy band.
 */
class HistoryTrendChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density

    private val healthyBandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#144ADE80")
    }

    private val refLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
        color = Color.parseColor("#334ADE80")
        pathEffect = DashPathEffect(floatArrayOf(4f * density, 4f * density), 0f)
    }

    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#71717A")
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 9.5f, resources.displayMetrics)
        textAlign = Paint.Align.RIGHT
    }

    private val areaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.2f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.parseColor("#FFF43F5E")
    }

    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#FFFB7185")
    }

    private val latestGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#44F43F5E")
    }

    private val latestDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#FFFFFFFF")
    }

    private var chronologicalValues: List<Int> = emptyList()
    private val linePath = Path()
    private val areaPath = Path()

    /** Expects newest-first entries from HeartRateHistory; plots up to 20 oldest->newest */
    fun setValuesNewestFirst(values: List<Int>) {
        chronologicalValues = values.take(20).reversed()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f || chronologicalValues.isEmpty()) return

        val padLeft = 10f * density
        val padRight = 32f * density
        val padTop = 12f * density
        val padBottom = 12f * density

        val chartW = (w - padLeft - padRight).coerceAtLeast(1f)
        val chartH = (h - padTop - padBottom).coerceAtLeast(1f)

        val dataMin = chronologicalValues.min()
        val dataMax = chronologicalValues.max()
        val yMin = min(55, dataMin - 8).toFloat()
        val yMax = max(108, dataMax + 8).toFloat()
        val ySpan = (yMax - yMin).coerceAtLeast(20f)

        fun yFor(bpm: Float): Float = padTop + chartH * (1f - ((bpm - yMin) / ySpan))

        // Healthy resting band (60..100 bpm)
        val y100 = yFor(100f).coerceIn(padTop, padTop + chartH)
        val y60 = yFor(60f).coerceIn(padTop, padTop + chartH)
        canvas.drawRect(padLeft, y100, padLeft + chartW, y60, healthyBandPaint)
        canvas.drawLine(padLeft, y100, padLeft + chartW, y100, refLinePaint)
        canvas.drawLine(padLeft, y60, padLeft + chartW, y60, refLinePaint)

        // Axis labels on right gutter
        val labelX = w - 2f * density
        canvas.drawText("100", labelX, y100 + 3f * density, labelPaint)
        canvas.drawText("60", labelX, y60 + 3f * density, labelPaint)

        val n = chronologicalValues.size
        if (n == 1) {
            val cx = padLeft + chartW * 0.5f
            val cy = yFor(chronologicalValues[0].toFloat())
            canvas.drawCircle(cx, cy, 8f * density, latestGlowPaint)
            canvas.drawCircle(cx, cy, 4f * density, linePaint)
            canvas.drawCircle(cx, cy, 2f * density, latestDotPaint)
            return
        }

        val stepX = chartW / (n - 1).toFloat()
        linePath.reset()
        areaPath.reset()

        val ptsX = FloatArray(n)
        val ptsY = FloatArray(n)

        for (i in 0 until n) {
            val x = padLeft + i * stepX
            val y = yFor(chronologicalValues[i].toFloat())
            ptsX[i] = x
            ptsY[i] = y

            if (i == 0) {
                linePath.moveTo(x, y)
                areaPath.moveTo(x, padTop + chartH)
                areaPath.lineTo(x, y)
            } else {
                val prevX = ptsX[i - 1]
                val prevY = ptsY[i - 1]
                val midX = (prevX + x) * 0.5f
                linePath.cubicTo(midX, prevY, midX, y, x, y)
                areaPath.cubicTo(midX, prevY, midX, y, x, y)
            }
        }
        areaPath.lineTo(ptsX[n - 1], padTop + chartH)
        areaPath.close()

        areaPaint.shader = LinearGradient(
            0f, padTop, 0f, padTop + chartH,
            Color.parseColor("#44F43F5E"),
            Color.parseColor("#00F43F5E"),
            Shader.TileMode.CLAMP
        )

        canvas.drawPath(areaPath, areaPaint)
        canvas.drawPath(linePath, linePaint)

        for (i in 0 until n - 1) {
            canvas.drawCircle(ptsX[i], ptsY[i], 2.5f * density, dotPaint)
        }
        // Highlight newest measurement on the right
        val lx = ptsX[n - 1]
        val ly = ptsY[n - 1]
        canvas.drawCircle(lx, ly, 7.5f * density, latestGlowPaint)
        canvas.drawCircle(lx, ly, 3.8f * density, linePaint)
        canvas.drawCircle(lx, ly, 1.8f * density, latestDotPaint)
    }
}
