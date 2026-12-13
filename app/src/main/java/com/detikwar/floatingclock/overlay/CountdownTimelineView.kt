package com.detikwar.floatingclock.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import androidx.core.content.ContextCompat
import com.detikwar.floatingclock.R
import com.detikwar.floatingclock.clock.ClockTimelineMath
import com.detikwar.floatingclock.clock.MarkerSpec

class CountdownTimelineView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private val baseLabelTextSizePx = 9.5f * density

    private var scaleMultiplier = 1.0f
    private var currentProgress = 0f
    private var isActiveWindow = false
    private var isTargetHit = false

    private val trackInactiveColor = ContextCompat.getColor(context, R.color.track_inactive)
    private val activeCrimsonColor = ContextCompat.getColor(context, R.color.overlay_crimson)
    private val markerLabelColor = ContextCompat.getColor(context, R.color.text_marker)
    private val primaryWhiteColor = ContextCompat.getColor(context, R.color.text_primary)

    private val inactiveTrackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = trackInactiveColor
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 2.4f * density
    }

    private val activeLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = activeCrimsonColor
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 3.4f * density
    }

    private val inactiveDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = trackInactiveColor
        style = Paint.Style.FILL
    }

    private val activeDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = activeCrimsonColor
        style = Paint.Style.FILL
    }

    private val centerWhiteDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = primaryWhiteColor
        style = Paint.Style.FILL
    }

    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = markerLabelColor
        textAlign = Paint.Align.CENTER
        textSize = baseLabelTextSizePx
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        fontFeatureSettings = "tnum"
        setShadowLayer(1.5f * density, 0f, 0.5f * density, 0xCC000000.toInt())
    }

    private val activeLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = primaryWhiteColor
        textAlign = Paint.Align.CENTER
        textSize = baseLabelTextSizePx
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        fontFeatureSettings = "tnum"
        setShadowLayer(1.5f * density, 0f, 0.5f * density, 0xCC000000.toInt())
    }

    private var activeMarkers: List<MarkerSpec> = ClockTimelineMath.DEFAULT_MARKERS
    private var activeWindowMs: Long = ClockTimelineMath.MIN_COUNTDOWN_WINDOW_MS
    private var markerFractions: FloatArray = computeFractions(activeMarkers, activeWindowMs)

    init {
        contentDescription = "Garis progres hitung mundur target"
    }

    private fun computeFractions(markers: List<MarkerSpec>, windowMs: Long): FloatArray {
        return FloatArray(markers.size) { i ->
            ClockTimelineMath.markerFraction(markers[i].seconds, windowMs)
        }
    }

    fun setMarkers(markers: List<MarkerSpec>, windowMs: Long) {
        if (markers == activeMarkers && windowMs == activeWindowMs) return
        activeMarkers = markers
        activeWindowMs = windowMs
        markerFractions = computeFractions(markers, windowMs)
        invalidate()
    }

    fun applyScale(multiplier: Float) {
        val clamped = multiplier.coerceIn(0.68f, 1.65f)
        if (scaleMultiplier == clamped) return
        scaleMultiplier = clamped
        inactiveTrackPaint.strokeWidth = 2.4f * density * clamped
        activeLinePaint.strokeWidth = 3.4f * density * clamped
        labelPaint.textSize = baseLabelTextSizePx * clamped
        activeLabelPaint.textSize = baseLabelTextSizePx * clamped
        requestLayout()
        invalidate()
    }

    fun updateTimeline(progress: Float, activeWindow: Boolean, targetHit: Boolean) {
        val clamped = progress.coerceIn(0f, 1f)
        if (currentProgress == clamped && isActiveWindow == activeWindow && isTargetHit == targetHit) {
            return
        }
        currentProgress = clamped
        isActiveWindow = activeWindow
        isTargetHit = targetHit
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val desiredHeight = (26f * density * scaleMultiplier).toInt()
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val resolvedHeight = resolveSize(desiredHeight, heightMeasureSpec)
        setMeasuredDimension(width, resolvedHeight)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val horizPad = 6f * density * scaleMultiplier
        val startX = paddingLeft + horizPad
        val endX = width - paddingRight - horizPad
        if (endX <= startX) return

        val trackWidth = endX - startX
        val trackY = 6.5f * density * scaleMultiplier
        val labelY = trackY + 13.5f * density * scaleMultiplier

        canvas.drawLine(startX, trackY, endX, trackY, inactiveTrackPaint)

        val inactiveRadius = 2.6f * density * scaleMultiplier
        val passedRadius = 3.6f * density * scaleMultiplier
        val innerRadius = 1.4f * density * scaleMultiplier

        if (isActiveWindow && currentProgress > 0f) {
            val activeEndX = startX + (trackWidth * currentProgress)
            canvas.drawLine(startX, trackY, activeEndX, trackY, activeLinePaint)
        }

        for (i in markerFractions.indices) {
            val frac = markerFractions[i]
            val mx = startX + (trackWidth * frac)
            val reached = isActiveWindow && currentProgress >= frac - 0.002f
            val label = activeMarkers[i].label
            val textPaint = if (reached) activeLabelPaint else labelPaint
            val halfLabelW = textPaint.measureText(label) * 0.5f
            val clampedLabelX = mx.coerceIn(startX + halfLabelW, endX - halfLabelW)

            if (reached) {
                canvas.drawCircle(mx, trackY, passedRadius, activeDotPaint)
                canvas.drawCircle(mx, trackY, innerRadius, centerWhiteDotPaint)
            } else {
                canvas.drawCircle(mx, trackY, inactiveRadius, inactiveDotPaint)
            }
            canvas.drawText(label, clampedLabelX, labelY, textPaint)
        }

        // Right-edge target tick marks the exact 0.0s trigger boundary.
        val targetRadius = if (isTargetHit) 4.4f * density * scaleMultiplier else 2.8f * density * scaleMultiplier
        if (isTargetHit) {
            canvas.drawCircle(endX, trackY, targetRadius, activeDotPaint)
            canvas.drawCircle(endX, trackY, 1.9f * density * scaleMultiplier, centerWhiteDotPaint)
        } else {
            canvas.drawCircle(endX, trackY, targetRadius, inactiveDotPaint)
        }

        if (isActiveWindow && currentProgress > 0f && !isTargetHit) {
            val headX = startX + (trackWidth * currentProgress)
            canvas.drawCircle(headX, trackY, 4.2f * density * scaleMultiplier, activeDotPaint)
            canvas.drawCircle(headX, trackY, 1.7f * density * scaleMultiplier, centerWhiteDotPaint)
        }
    }
}
