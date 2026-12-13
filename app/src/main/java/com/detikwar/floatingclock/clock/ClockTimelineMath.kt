package com.detikwar.floatingclock.clock

import kotlin.math.roundToInt
import kotlin.math.roundToLong

enum class TargetMode {
    EVERY_MINUTE,
    SPECIFIC_TIME
}

data class MarkerSpec(
    val seconds: Float,
    val label: String
)

sealed class MarkerParseResult {
    data class Valid(
        val markers: List<MarkerSpec>,
        val windowMs: Long,
        val normalizedText: String
    ) : MarkerParseResult()

    data class Invalid(val message: String) : MarkerParseResult()
}

data class TimelineState(
    val progress: Float,
    val isActiveWindow: Boolean,
    val isCriticalWindow: Boolean,
    val isTargetHit: Boolean,
    val remainingToTargetMs: Long,
    val windowMs: Long
)

data class HighlightVisualParams(
    val borderIntensity: Float,
    val haloIntensity: Float,
    val bgTintMix: Float
)

object HighlightReminderMath {
    const val CALM_PULSE_HZ = 1.15f
    const val CRITICAL_PULSE_HZ = 2.55f

    fun targetFrequencyHz(state: TimelineState): Float {
        return when {
            state.isCriticalWindow -> CRITICAL_PULSE_HZ
            state.isActiveWindow -> CALM_PULSE_HZ
            else -> 0f
        }
    }

    fun computeParams(
        state: TimelineState,
        envelope: Float,
        breathWave: Float
    ): HighlightVisualParams {
        val env = envelope.coerceIn(0f, 1f)
        if (env <= 0.001f) {
            return HighlightVisualParams(0f, 0f, 0f)
        }
        val wave = breathWave.coerceIn(0f, 1f)
        if (state.isTargetHit) {
            return HighlightVisualParams(
                borderIntensity = env,
                haloIntensity = env,
                bgTintMix = 0.28f * env
            )
        }
        val urgency = if (state.isCriticalWindow) 1.0f else 0.55f
        val borderIntensity = (0.35f + 0.65f * wave) * env * urgency
        val haloIntensity = (0.20f + 0.80f * wave) * env * urgency
        val bgTintMix = (0.08f + 0.16f * wave) * env * urgency
        return HighlightVisualParams(borderIntensity, haloIntensity, bgTintMix)
    }
}

object ClockTimelineMath {
    const val MIN_COUNTDOWN_WINDOW_MS = 3000L
    const val CRITICAL_BLINK_WINDOW_MS = 1500L
    const val TARGET_HIT_HOLD_MS = 350L
    const val DEFAULT_MARKERS_RAW = "2.5, 2.0, 1.5, 1.0, 0.5"
    private const val MS_PER_MINUTE = 60_000L
    private const val MS_PER_DAY = 86_400_000L

    val DEFAULT_MARKERS: List<MarkerSpec> = listOf(
        MarkerSpec(2.5f, "2.5"),
        MarkerSpec(2.0f, "2.0"),
        MarkerSpec(1.5f, "1.5"),
        MarkerSpec(1.0f, "1.0"),
        MarkerSpec(0.5f, "0.5")
    )

    fun parseCustomMarkers(raw: String): MarkerParseResult {
        val tokens = raw.split(',', ';')
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        if (tokens.isEmpty()) {
            return MarkerParseResult.Invalid(
                "Masukkan minimal 1 angka detik (0.1 sampai 10.0), contoh: 2.5, 2.0, 1.0, 0.4"
            )
        }

        val uniqueByHundredths = linkedMapOf<Int, MarkerSpec>()
        for (token in tokens) {
            val normalizedToken = token.replace(',', '.')
            val value = normalizedToken.toFloatOrNull()
            if (value == null || !value.isFinite() || value < 0.1f || value > 10.0f) {
                return MarkerParseResult.Invalid(
                    "Nilai \"$token\" tidak valid. Gunakan angka 0.1 sampai 10.0 dipisahkan koma."
                )
            }
            val key = (value * 100f).roundToInt()
            val roundedSec = key / 100f
            if (!uniqueByHundredths.containsKey(key)) {
                uniqueByHundredths[key] = MarkerSpec(
                    seconds = roundedSec,
                    label = formatMarkerLabel(normalizedToken, roundedSec)
                )
            }
        }

        val sorted = uniqueByHundredths.values.sortedByDescending { it.seconds }
        val windowMs = computeWindowMs(sorted)
        val normalizedText = sorted.joinToString(", ") { it.label }
        return MarkerParseResult.Valid(sorted, windowMs, normalizedText)
    }

    fun parseOrDefaultMarkers(raw: String): Pair<List<MarkerSpec>, Long> {
        return when (val parsed = parseCustomMarkers(raw)) {
            is MarkerParseResult.Valid -> parsed.markers to parsed.windowMs
            is MarkerParseResult.Invalid -> DEFAULT_MARKERS to MIN_COUNTDOWN_WINDOW_MS
        }
    }

    fun computeWindowMs(markers: List<MarkerSpec>): Long {
        val maxSec = markers.maxOfOrNull { it.seconds } ?: return MIN_COUNTDOWN_WINDOW_MS
        if (maxSec <= 2.75f) return MIN_COUNTDOWN_WINDOW_MS
        // Add 0.5s lead margin so the leftmost marker never collides with the track edge.
        return ((maxSec + 0.5f) * 1000f).roundToLong().coerceAtLeast(MIN_COUNTDOWN_WINDOW_MS)
    }

    private fun formatMarkerLabel(rawToken: String, roundedSec: Float): String {
        val dotIndex = rawToken.indexOf('.')
        if (dotIndex == -1) {
            val intVal = roundedSec.roundToInt()
            if (kotlin.math.abs(roundedSec - intVal) < 0.005f) {
                return intVal.toString()
            }
        }
        val hundredths = (roundedSec * 100f).roundToInt()
        return if (hundredths % 10 == 0) {
            String.format(java.util.Locale.US, "%.1f", roundedSec)
        } else {
            String.format(java.util.Locale.US, "%.2f", roundedSec)
        }
    }

    fun markerFraction(secondsRemaining: Float, windowMs: Long = MIN_COUNTDOWN_WINDOW_MS): Float {
        val windowSec = windowMs / 1000f
        return ((windowSec - secondsRemaining) / windowSec).coerceIn(0f, 1f)
    }

    fun formatClockChars(
        utcMillis: Long,
        timeZoneOffsetMs: Long,
        outMain: CharArray
    ): Char {
        val localMs = Math.floorMod(utcMillis + timeZoneOffsetMs, MS_PER_DAY)
        val totalSeconds = (localMs / 1000L).toInt()
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        val tenths = ((localMs % 1000L) / 100L).toInt()

        outMain[0] = ('0'.code + hours / 10).toChar()
        outMain[1] = ('0'.code + hours % 10).toChar()
        outMain[2] = ':'
        outMain[3] = ('0'.code + minutes / 10).toChar()
        outMain[4] = ('0'.code + minutes % 10).toChar()
        outMain[5] = ':'
        outMain[6] = ('0'.code + seconds / 10).toChar()
        outMain[7] = ('0'.code + seconds % 10).toChar()
        outMain[8] = '.'
        return ('0'.code + tenths).toChar()
    }

    fun computeTimelineState(
        utcMillis: Long,
        timeZoneOffsetMs: Long,
        targetMode: TargetMode,
        targetTimeOfDayMs: Long,
        windowMs: Long = MIN_COUNTDOWN_WINDOW_MS,
        leadCompensationMs: Long = 0L,
        simulationRemainingMs: Long? = null
    ): TimelineState {
        val safeWindowMs = windowMs.coerceAtLeast(MIN_COUNTDOWN_WINDOW_MS)
        if (simulationRemainingMs != null) {
            return stateFromRemaining(
                remainingMs = simulationRemainingMs,
                sinceHitMs = if (simulationRemainingMs <= 0L) -simulationRemainingMs else null,
                windowMs = safeWindowMs
            )
        }

        val effectiveUtcMs = utcMillis + leadCompensationMs
        if (targetMode == TargetMode.EVERY_MINUTE) {
            val msInMinute = Math.floorMod(effectiveUtcMs + timeZoneOffsetMs, MS_PER_MINUTE)
            if (msInMinute in 0L..TARGET_HIT_HOLD_MS) {
                return TimelineState(
                    progress = 1f,
                    isActiveWindow = true,
                    isCriticalWindow = true,
                    isTargetHit = true,
                    remainingToTargetMs = 0L,
                    windowMs = safeWindowMs
                )
            }
            val remainingMs = MS_PER_MINUTE - msInMinute
            return stateFromRemaining(remainingMs, sinceHitMs = null, windowMs = safeWindowMs)
        }

        val localMsOfDay = Math.floorMod(effectiveUtcMs + timeZoneOffsetMs, MS_PER_DAY)
        val normalizedTarget = Math.floorMod(targetTimeOfDayMs, MS_PER_DAY)
        val elapsedSinceTarget = Math.floorMod(localMsOfDay - normalizedTarget, MS_PER_DAY)
        if (elapsedSinceTarget in 0L..TARGET_HIT_HOLD_MS) {
            return TimelineState(
                progress = 1f,
                isActiveWindow = true,
                isCriticalWindow = true,
                isTargetHit = true,
                remainingToTargetMs = 0L,
                windowMs = safeWindowMs
            )
        }
        val remainingMs = Math.floorMod(normalizedTarget - localMsOfDay, MS_PER_DAY)
        return stateFromRemaining(remainingMs, sinceHitMs = null, windowMs = safeWindowMs)
    }

    private fun stateFromRemaining(
        remainingMs: Long,
        sinceHitMs: Long?,
        windowMs: Long
    ): TimelineState {
        if (sinceHitMs != null && sinceHitMs in 0L..TARGET_HIT_HOLD_MS) {
            return TimelineState(
                progress = 1f,
                isActiveWindow = true,
                isCriticalWindow = true,
                isTargetHit = true,
                remainingToTargetMs = 0L,
                windowMs = windowMs
            )
        }
        if (remainingMs in 1L..windowMs) {
            val progress = ((windowMs - remainingMs).toFloat() / windowMs.toFloat())
                .coerceIn(0f, 1f)
            return TimelineState(
                progress = progress,
                isActiveWindow = true,
                isCriticalWindow = remainingMs <= CRITICAL_BLINK_WINDOW_MS,
                isTargetHit = false,
                remainingToTargetMs = remainingMs,
                windowMs = windowMs
            )
        }
        return TimelineState(
            progress = 0f,
            isActiveWindow = false,
            isCriticalWindow = false,
            isTargetHit = false,
            remainingToTargetMs = remainingMs,
            windowMs = windowMs
        )
    }
}
