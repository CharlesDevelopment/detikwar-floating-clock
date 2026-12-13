package com.detikwar.floatingclock.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.text.TextUtils
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.AppCompatImageButton
import androidx.appcompat.widget.AppCompatImageView
import androidx.core.content.ContextCompat
import com.detikwar.floatingclock.R
import com.detikwar.floatingclock.clock.ClockTimelineMath
import com.detikwar.floatingclock.clock.HighlightReminderMath
import com.detikwar.floatingclock.clock.HighlightVisualParams
import com.detikwar.floatingclock.clock.MarkerSpec
import com.detikwar.floatingclock.clock.PrecisionClock
import com.detikwar.floatingclock.clock.SyncPhase
import com.detikwar.floatingclock.clock.TargetMode
import com.detikwar.floatingclock.data.ClockSettings
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt

class OverlayClockView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private var currentScale = 1.0f

    private val surfaceBgDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = 14f * density
        setColor(Color.argb(230, 20, 23, 29))
        setStroke((1f * density).roundToInt().coerceAtLeast(1), ContextCompat.getColor(context, R.color.border_subtle))
    }

    private val statusDotDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(ContextCompat.getColor(context, R.color.status_syncing))
    }

    private val glowOuterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val glowRect = RectF()
    private var activeHighlight = HighlightVisualParams(0f, 0f, 0f)

    private val topRow: LinearLayout
    private val cardContainer: LinearLayout
    private val statusDotView: View
    private val pingTextView: TextView
    private val targetLabelView: TextView
    val hideButtonView: OverlayIconButton
    val lockButtonView: OverlayIconButton
    val closeButtonView: OverlayIconButton
    private val clockRow: LinearLayout
    private val mainClockView: TextView
    private val msDigitView: TextView
    private val timelineView: CountdownTimelineView
    val resizeHandleView: ResizeGripView

    // Pre-allocated char buffer avoids per-frame String allocations at 60fps.
    private val mainChars = CharArray(9)
    private var lastSecondBucket = Long.MIN_VALUE
    private var lastTenthChar = '\u0000'
    private var lastDotColorRes = 0
    private var lastWidthDp = -1
    private var lastOpacity = -1
    private var lastAppliedBgArgb = 0
    private var lastMarkersRaw = ""
    private var parsedMarkers: List<MarkerSpec> = ClockTimelineMath.DEFAULT_MARKERS
    private var activeWindowMs: Long = ClockTimelineMath.MIN_COUNTDOWN_WINDOW_MS
    private var isInteractiveChromeAllowed = false
    private var lastIsClickThrough = false

    private var lastFrameMonoNs = 0L
    private var pulsePhaseCycles = 0.0
    private var highlightEnvelope = 0f

    private val subtleBorderColor = ContextCompat.getColor(context, R.color.border_subtle)
    private val crimsonAlertColor = ContextCompat.getColor(context, R.color.accent_crimson)
    private val warmPeakGlowColor = Color.rgb(255, 178, 170)

    init {
        setWillNotDraw(false)
        val haloPad = (5f * density).roundToInt()
        setPadding(haloPad, haloPad, haloPad, haloPad)

        cardContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = surfaceBgDrawable
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        }

        topRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        statusDotView = View(context).apply {
            val dotSize = (5.5f * density).roundToInt()
            layoutParams = LinearLayout.LayoutParams(dotSize, dotSize).apply {
                marginEnd = (4f * density).roundToInt()
            }
            background = statusDotDrawable
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        pingTextView = TextView(context).apply {
            setTextColor(ContextCompat.getColor(context, R.color.overlay_secondary))
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 10.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            fontFeatureSettings = "tnum"
            includeFontPadding = false
            maxLines = 1
            text = "Sync..."
            setShadowLayer(1.5f * density, 0f, 0.5f * density, 0xCC000000.toInt())
        }

        targetLabelView = TextView(context).apply {
            setTextColor(ContextCompat.getColor(context, R.color.overlay_secondary))
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 10f)
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            fontFeatureSettings = "tnum"
            includeFontPadding = false
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            text = "Tiap :00"
            setShadowLayer(1.5f * density, 0f, 0.5f * density, 0xCC000000.toInt())
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = (4f * density).roundToInt()
                marginEnd = (4f * density).roundToInt()
            }
        }

        val btnSize = (18f * density).roundToInt()
        val btnPad = (3.5f * density).roundToInt()
        val btnGap = (3.5f * density).roundToInt()

        hideButtonView = OverlayIconButton(context).apply {
            setImageResource(R.drawable.ic_eye_off)
            setBackgroundResource(R.drawable.bg_overlay_icon_btn)
            contentDescription = "Sembunyikan overlay"
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(btnPad, btnPad, btnPad, btnPad)
            layoutParams = LinearLayout.LayoutParams(btnSize, btnSize).apply {
                marginEnd = btnGap
            }
            visibility = View.GONE
        }

        lockButtonView = OverlayIconButton(context).apply {
            setImageResource(R.drawable.ic_lock_closed)
            setBackgroundResource(R.drawable.bg_overlay_icon_btn)
            contentDescription = "Kunci dan aktifkan click-through"
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(btnPad, btnPad, btnPad, btnPad)
            layoutParams = LinearLayout.LayoutParams(btnSize, btnSize).apply {
                marginEnd = btnGap
            }
            visibility = View.GONE
        }

        closeButtonView = OverlayIconButton(context).apply {
            setImageResource(R.drawable.ic_close_small)
            setBackgroundResource(R.drawable.bg_overlay_icon_btn)
            contentDescription = "Tutup overlay"
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(btnPad, btnPad, btnPad, btnPad)
            layoutParams = LinearLayout.LayoutParams(btnSize, btnSize)
            visibility = View.GONE
        }

        topRow.addView(statusDotView)
        topRow.addView(pingTextView)
        topRow.addView(targetLabelView)
        topRow.addView(hideButtonView)
        topRow.addView(lockButtonView)
        topRow.addView(closeButtonView)

        clockRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_HORIZONTAL
            isBaselineAligned = true
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val numeralTypeface = Typeface.create("sans-serif-medium", Typeface.BOLD)

        mainClockView = TextView(context).apply {
            setTextColor(ContextCompat.getColor(context, R.color.text_primary))
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 27.5f)
            typeface = numeralTypeface
            fontFeatureSettings = "tnum"
            includeFontPadding = false
            maxLines = 1
            text = "00:00:00."
            setShadowLayer(2f * density, 0f, 1f * density, 0xCC000000.toInt())
        }

        msDigitView = TextView(context).apply {
            setTextColor(ContextCompat.getColor(context, R.color.overlay_crimson))
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 27.5f)
            typeface = numeralTypeface
            fontFeatureSettings = "tnum"
            includeFontPadding = false
            maxLines = 1
            text = "0"
            setShadowLayer(2f * density, 0f, 1f * density, 0xCC000000.toInt())
        }

        clockRow.addView(mainClockView)
        clockRow.addView(msDigitView)

        timelineView = CountdownTimelineView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        cardContainer.addView(topRow)
        cardContainer.addView(clockRow)
        cardContainer.addView(timelineView)
        addView(cardContainer)

        val handleSize = (26f * density).roundToInt()
        resizeHandleView = ResizeGripView(context).apply {
            setImageResource(R.drawable.ic_resize_grip)
            contentDescription = "Tarik sudut ini untuk mengubah ukuran jam"
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            val pad = (6f * density).roundToInt()
            setPadding(pad, pad, pad, pad)
            layoutParams = LayoutParams(handleSize, handleSize).apply {
                gravity = Gravity.BOTTOM or Gravity.END
                marginEnd = (4f * density).roundToInt()
                bottomMargin = (4f * density).roundToInt()
            }
            visibility = View.GONE
        }
        addView(resizeHandleView)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    class ResizeGripView(context: Context) : AppCompatImageView(context) {
        override fun performClick(): Boolean {
            super.performClick()
            return true
        }
    }

    class OverlayIconButton(context: Context) : AppCompatImageButton(context) {
        override fun performClick(): Boolean {
            super.performClick()
            return true
        }
    }

    fun setInteractiveChromeEnabled(enabled: Boolean) {
        isInteractiveChromeAllowed = enabled
        updateChromeVisibility(lastIsClickThrough)
    }

    fun setOnHideClickListener(listener: OnClickListener) {
        hideButtonView.setOnClickListener(listener)
    }

    fun setOnLockClickListener(listener: OnClickListener) {
        lockButtonView.setOnClickListener(listener)
    }

    fun setOnCloseClickListener(listener: OnClickListener) {
        closeButtonView.setOnClickListener(listener)
    }

    fun unlockButtonSizePx(): Int {
        return (22f * density * currentScale.coerceIn(0.82f, 1.35f)).roundToInt()
    }

    fun unlockDockOffsetPx(overlayWidthPx: Int): Pair<Int, Int> {
        val unlockSize = unlockButtonSizePx()
        val xOffset = (overlayWidthPx - paddingRight - cardContainer.paddingRight - unlockSize)
            .coerceAtLeast(0)
        val yOffset = (paddingTop + cardContainer.paddingTop - (2f * density).roundToInt())
            .coerceAtLeast(0)
        return xOffset to yOffset
    }

    private fun updateChromeVisibility(clickThrough: Boolean) {
        lastIsClickThrough = clickThrough
        val normalVisible = isInteractiveChromeAllowed && !clickThrough
        val normalVis = if (normalVisible) View.VISIBLE else View.GONE
        if (resizeHandleView.visibility != normalVis) {
            resizeHandleView.visibility = normalVis
        }
        if (hideButtonView.visibility != normalVis) {
            hideButtonView.visibility = normalVis
        }
        if (lockButtonView.visibility != normalVis) {
            lockButtonView.visibility = normalVis
        }
        if (closeButtonView.visibility != normalVis) {
            closeButtonView.visibility = normalVis
        }

        // Reserve top-right corner room for the separate floating Unlock window during Click-Through.
        val targetLp = targetLabelView.layoutParams as LinearLayout.LayoutParams
        val desiredEndMargin = if (isInteractiveChromeAllowed && clickThrough) {
            unlockButtonSizePx() + (6f * density).roundToInt()
        } else {
            (4f * density * currentScale).roundToInt()
        }
        if (targetLp.marginEnd != desiredEndMargin) {
            targetLp.marginEnd = desiredEndMargin
            targetLabelView.layoutParams = targetLp
        }
    }

    fun applySettings(settings: ClockSettings) {
        lastOpacity = settings.overlayOpacityPercent

        if (lastMarkersRaw != settings.customMarkersRaw) {
            lastMarkersRaw = settings.customMarkersRaw
            val (markers, windowMs) = ClockTimelineMath.parseOrDefaultMarkers(settings.customMarkersRaw)
            parsedMarkers = markers
            activeWindowMs = windowMs
            timelineView.setMarkers(markers, windowMs)
        }

        if (lastWidthDp != settings.overlayWidthDp) {
            lastWidthDp = settings.overlayWidthDp
            val scale = (settings.overlayWidthDp / ClockSettings.DEFAULT_OVERLAY_WIDTH_DP.toFloat())
                .coerceIn(0.68f, 1.65f)
            currentScale = scale

            val haloPad = (5f * density * scale.coerceAtMost(1.25f)).roundToInt()
            setPadding(haloPad, haloPad, haloPad, haloPad)

            val hPad = (11f * density * scale).roundToInt()
            val vPad = (8f * density * scale).roundToInt()
            cardContainer.setPadding(hPad, vPad, hPad, vPad)
            surfaceBgDrawable.cornerRadius = 14f * density * scale

            val dotSize = (5.5f * density * scale).roundToInt().coerceAtLeast(4)
            val dotLp = statusDotView.layoutParams as LinearLayout.LayoutParams
            dotLp.width = dotSize
            dotLp.height = dotSize
            dotLp.marginEnd = (4f * density * scale).roundToInt()
            statusDotView.layoutParams = dotLp

            val btnSize = (18f * density * scale).roundToInt().coerceAtLeast((15f * density).roundToInt())
            val btnPad = (3.5f * density * scale).roundToInt().coerceAtLeast((2.5f * density).roundToInt())
            val btnGap = (3.5f * density * scale).roundToInt().coerceAtLeast((2f * density).roundToInt())

            for ((btn, hasGap) in listOf(hideButtonView to true, lockButtonView to true, closeButtonView to false)) {
                val lp = btn.layoutParams as LinearLayout.LayoutParams
                lp.width = btnSize
                lp.height = btnSize
                lp.marginEnd = if (hasGap) btnGap else 0
                btn.layoutParams = lp
                btn.setPadding(btnPad, btnPad, btnPad, btnPad)
            }

            val handleSize = (26f * density * scale.coerceIn(0.85f, 1.3f)).roundToInt()
            val handlePad = (6f * density * scale.coerceIn(0.85f, 1.3f)).roundToInt()
            val handleLp = resizeHandleView.layoutParams as LayoutParams
            handleLp.width = handleSize
            handleLp.height = handleSize
            resizeHandleView.layoutParams = handleLp
            resizeHandleView.setPadding(handlePad, handlePad, handlePad, handlePad)

            val clockParams = clockRow.layoutParams as LinearLayout.LayoutParams
            clockParams.topMargin = (2f * density * scale).roundToInt()
            clockParams.bottomMargin = (3f * density * scale).roundToInt()
            clockRow.layoutParams = clockParams

            pingTextView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 10.5f * scale)
            targetLabelView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 10f * scale)
            mainClockView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 27.5f * scale)
            msDigitView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 27.5f * scale)
            timelineView.applyScale(scale)
        }

        updateChromeVisibility(settings.isClickThrough)
        updateCardBackgroundColor(activeHighlight.bgTintMix)

        val clickSuffix = if (settings.isClickThrough) " · Lock" else ""
        val modeLabel = if (settings.targetMode == TargetMode.EVERY_MINUTE) {
            "Tiap :00$clickSuffix"
        } else {
            String.format(
                Locale.US,
                "%02d:%02d:%02d%s",
                settings.targetHour,
                settings.targetMinute,
                settings.targetSecond,
                clickSuffix
            )
        }
        if (targetLabelView.text != modeLabel) {
            targetLabelView.text = modeLabel
        }
    }

    fun renderFrame(settings: ClockSettings) {
        val snap = PrecisionClock.syncState.value
        val utcMs = PrecisionClock.currentUtcMillis()
        val tzOffsetMs = PrecisionClock.cachedTimeZoneOffsetMs(utcMs)

        val tenthChar = ClockTimelineMath.formatClockChars(utcMs, tzOffsetMs, mainChars)
        val secondBucket = Math.floorDiv(utcMs + tzOffsetMs, 1000L)
        if (secondBucket != lastSecondBucket) {
            lastSecondBucket = secondBucket
            mainClockView.setText(mainChars, 0, mainChars.size)
        }
        if (tenthChar != lastTenthChar) {
            lastTenthChar = tenthChar
            msDigitView.text = DIGIT_STRINGS[tenthChar.code - '0'.code]
        }

        val pingLabel = PrecisionClock.pingDisplayText()
        if (pingTextView.text != pingLabel) {
            pingTextView.text = pingLabel
        }

        val dotColorRes = when {
            snap.phase == SyncPhase.SYNCED -> R.color.status_synced
            snap.phase == SyncPhase.SYNCING || snap.baseMonoNs > 0L -> R.color.status_syncing
            else -> R.color.accent_crimson
        }
        if (dotColorRes != lastDotColorRes) {
            lastDotColorRes = dotColorRes
            statusDotDrawable.setColor(ContextCompat.getColor(context, dotColorRes))
        }

        val simRemaining = PrecisionClock.activeSimulationRemainingMs()
        val timelineState = ClockTimelineMath.computeTimelineState(
            utcMillis = utcMs,
            timeZoneOffsetMs = tzOffsetMs,
            targetMode = settings.targetMode,
            targetTimeOfDayMs = settings.targetTimeOfDayMs,
            windowMs = activeWindowMs,
            leadCompensationMs = settings.leadCompensationMs,
            simulationRemainingMs = simRemaining
        )
        timelineView.updateTimeline(
            progress = timelineState.progress,
            activeWindow = timelineState.isActiveWindow,
            targetHit = timelineState.isTargetHit
        )

        updateHighlightReminder(settings.blinkAlertEnabled, timelineState)
    }

    private fun updateHighlightReminder(
        enabled: Boolean,
        state: com.detikwar.floatingclock.clock.TimelineState
    ) {
        val nowNs = SystemClock.elapsedRealtimeNanos()
        val dtSec = if (lastFrameMonoNs == 0L) {
            0.016f
        } else {
            ((nowNs - lastFrameMonoNs) / 1_000_000_000.0).toFloat().coerceIn(0f, 0.1f)
        }
        lastFrameMonoNs = nowNs

        val shouldAnimate = enabled && state.isActiveWindow
        highlightEnvelope = if (shouldAnimate) {
            (highlightEnvelope + dtSec * 3.5f).coerceAtMost(1f)
        } else {
            (highlightEnvelope - dtSec * 4.5f).coerceAtLeast(0f)
        }

        if (highlightEnvelope <= 0.001f) {
            pulsePhaseCycles = 0.0
            if (activeHighlight.haloIntensity > 0f || activeHighlight.borderIntensity > 0f) {
                activeHighlight = HighlightVisualParams(0f, 0f, 0f)
                surfaceBgDrawable.setStroke(
                    (1f * density).roundToInt().coerceAtLeast(1),
                    subtleBorderColor
                )
                updateCardBackgroundColor(0f)
                invalidate()
            }
            return
        }

        val freqHz = HighlightReminderMath.targetFrequencyHz(state)
        // Advance phase continuously so accelerating from 1.15Hz to 2.55Hz never skips a beat.
        pulsePhaseCycles = (pulsePhaseCycles + dtSec * freqHz) % 1000.0
        val rawWave = (0.5 - 0.5 * cos(2.0 * PI * pulsePhaseCycles)).toFloat()
        val shapedWave = rawWave.pow(1.15f)

        val params = HighlightReminderMath.computeParams(state, highlightEnvelope, shapedWave)
        activeHighlight = params

        val borderPx = ((1.0f + 1.4f * params.borderIntensity) * density).roundToInt().coerceAtLeast(1)
        val borderColor = blendArgb(
            subtleBorderColor,
            blendArgb(crimsonAlertColor, warmPeakGlowColor, params.borderIntensity * 0.45f),
            params.borderIntensity.coerceIn(0f, 1f)
        )
        surfaceBgDrawable.setStroke(borderPx, borderColor)
        updateCardBackgroundColor(params.bgTintMix)
        invalidate()
    }

    private fun updateCardBackgroundColor(tintMix: Float) {
        val alpha = ((lastOpacity.coerceIn(75, 100) / 100f) * 255f).roundToInt().coerceIn(191, 255)
        val clampedMix = tintMix.coerceIn(0f, 0.30f)
        // Base #14171D shifts gently toward warm crimson #20161A while preserving WCAG AA contrast.
        val r = (20 + (12 * clampedMix / 0.28f)).roundToInt().coerceIn(20, 36)
        val g = (23 - (1 * clampedMix / 0.28f)).roundToInt().coerceIn(20, 24)
        val b = (29 - (3 * clampedMix / 0.28f)).roundToInt().coerceIn(24, 29)
        val nextColor = Color.argb(alpha, r, g, b)
        if (nextColor != lastAppliedBgArgb) {
            lastAppliedBgArgb = nextColor
            surfaceBgDrawable.setColor(nextColor)
        }
    }

    override fun onDraw(canvas: Canvas) {
        val halo = activeHighlight.haloIntensity
        if (halo > 0.01f && cardContainer.width > 0 && cardContainer.height > 0) {
            val baseRadius = 14f * density * currentScale
            val left = cardContainer.left.toFloat()
            val top = cardContainer.top.toFloat()
            val right = cardContainer.right.toFloat()
            val bottom = cardContainer.bottom.toFloat()

            // Concentric multi-ring halo creates soft GPU-accelerated edge glow without BlurMaskFilter quirks.
            drawGlowRing(canvas, left, top, right, bottom, baseRadius, 4.5f * density, (45 * halo).roundToInt())
            drawGlowRing(canvas, left, top, right, bottom, baseRadius, 2.6f * density, (95 * halo).roundToInt())
            drawGlowRing(canvas, left, top, right, bottom, baseRadius, 1.3f * density, (150 * halo).roundToInt())
        }
        super.onDraw(canvas)
    }

    private fun drawGlowRing(
        canvas: Canvas,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        baseRadius: Float,
        spreadPx: Float,
        alpha: Int
    ) {
        glowOuterPaint.color = Color.argb(alpha.coerceIn(0, 255), 255, 102, 96)
        glowOuterPaint.strokeWidth = spreadPx * 1.15f
        val inset = spreadPx * 0.5f
        glowRect.set(left - inset, top - inset, right + inset, bottom + inset)
        val r = baseRadius + inset
        canvas.drawRoundRect(glowRect, r, r, glowOuterPaint)
    }

    private fun blendArgb(c1: Int, c2: Int, ratio: Float): Int {
        val r = (Color.red(c1) + (Color.red(c2) - Color.red(c1)) * ratio).roundToInt()
        val g = (Color.green(c1) + (Color.green(c2) - Color.green(c1)) * ratio).roundToInt()
        val b = (Color.blue(c1) + (Color.blue(c2) - Color.blue(c1)) * ratio).roundToInt()
        return Color.rgb(r, g, b)
    }

    companion object {
        private val DIGIT_STRINGS = arrayOf("0", "1", "2", "3", "4", "5", "6", "7", "8", "9")
    }
}
