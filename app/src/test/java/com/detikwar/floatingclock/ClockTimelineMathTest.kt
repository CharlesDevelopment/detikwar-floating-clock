package com.detikwar.floatingclock

import com.detikwar.floatingclock.clock.ClockTimelineMath
import com.detikwar.floatingclock.clock.HighlightReminderMath
import com.detikwar.floatingclock.clock.MarkerParseResult
import com.detikwar.floatingclock.clock.TargetMode
import com.detikwar.floatingclock.clock.TimelineState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClockTimelineMathTest {
    @Test
    fun formatsClockCharsAndTenths() {
        // 17:18:59.2 UTC with +0h offset
        val utcMs = ((17L * 3600L) + (18L * 60L) + 59L) * 1000L + 240L
        val main = CharArray(9)
        val tenth = ClockTimelineMath.formatClockChars(utcMs, 0L, main)
        assertEquals("17:18:59.", String(main))
        assertEquals('2', tenth)
    }

    @Test
    fun countdownMarkersAlignWithProgressWindow() {
        assertEquals(1f / 6f, ClockTimelineMath.markerFraction(2.5f), 0.001f)
        assertEquals(2f / 6f, ClockTimelineMath.markerFraction(2.0f), 0.001f)
        assertEquals(3f / 6f, ClockTimelineMath.markerFraction(1.5f), 0.001f)
        assertEquals(4f / 6f, ClockTimelineMath.markerFraction(1.0f), 0.001f)
        assertEquals(5f / 6f, ClockTimelineMath.markerFraction(0.5f), 0.001f)
    }

    @Test
    fun everyMinuteActivatesInLastThreeSecondsAndCriticalWindow() {
        val baseMinuteUtc = 60_000L * 100L
        val beforeWindow = ClockTimelineMath.computeTimelineState(
            utcMillis = baseMinuteUtc + 56_500L,
            timeZoneOffsetMs = 0L,
            targetMode = TargetMode.EVERY_MINUTE,
            targetTimeOfDayMs = 0L
        )
        assertFalse(beforeWindow.isActiveWindow)
        assertFalse(beforeWindow.isCriticalWindow)
        assertEquals(0f, beforeWindow.progress, 0.001f)

        val earlyWindow = ClockTimelineMath.computeTimelineState(
            utcMillis = baseMinuteUtc + 57_800L,
            timeZoneOffsetMs = 0L,
            targetMode = TargetMode.EVERY_MINUTE,
            targetTimeOfDayMs = 0L
        )
        assertTrue(earlyWindow.isActiveWindow)
        assertFalse(earlyWindow.isCriticalWindow)

        val atHalfSecondLeft = ClockTimelineMath.computeTimelineState(
            utcMillis = baseMinuteUtc + 59_500L,
            timeZoneOffsetMs = 0L,
            targetMode = TargetMode.EVERY_MINUTE,
            targetTimeOfDayMs = 0L
        )
        assertTrue(atHalfSecondLeft.isActiveWindow)
        assertTrue(atHalfSecondLeft.isCriticalWindow)
        assertEquals(5f / 6f, atHalfSecondLeft.progress, 0.001f)

        val atZeroHit = ClockTimelineMath.computeTimelineState(
            utcMillis = baseMinuteUtc + 60_050L,
            timeZoneOffsetMs = 0L,
            targetMode = TargetMode.EVERY_MINUTE,
            targetTimeOfDayMs = 0L
        )
        assertTrue(atZeroHit.isTargetHit)
        assertTrue(atZeroHit.isCriticalWindow)
        assertEquals(1f, atZeroHit.progress, 0.001f)
    }

    @Test
    fun specificTargetModeTracksExactTargetTime() {
        // Target 20:00:00 in UTC+7
        val utc7Offset = 7L * 3600L * 1000L
        val targetOfDay = 20L * 3600L * 1000L
        val oneSecondBefore = (20L * 3600L * 1000L - utc7Offset) - 1000L

        val state = ClockTimelineMath.computeTimelineState(
            utcMillis = oneSecondBefore,
            timeZoneOffsetMs = utc7Offset,
            targetMode = TargetMode.SPECIFIC_TIME,
            targetTimeOfDayMs = targetOfDay
        )
        assertTrue(state.isActiveWindow)
        assertTrue(state.isCriticalWindow)
        assertEquals(4f / 6f, state.progress, 0.001f)
    }

    @Test
    fun parsesAndSortsCustomMarkersForAllSupportedExamples() {
        val single = ClockTimelineMath.parseCustomMarkers("0.4") as MarkerParseResult.Valid
        assertEquals(listOf("0.4"), single.markers.map { it.label })
        assertEquals(3000L, single.windowMs)

        val multi = ClockTimelineMath.parseCustomMarkers("2.5, 2.0, 1.5, 1.0, 0.4") as MarkerParseResult.Valid
        assertEquals(listOf("2.5", "2.0", "1.5", "1.0", "0.4"), multi.markers.map { it.label })
        assertEquals(3000L, multi.windowMs)

        val mixedUnsorted = ClockTimelineMath.parseCustomMarkers("0.3, 2, 1, 2.0") as MarkerParseResult.Valid
        assertEquals(listOf("2", "1", "0.3"), mixedUnsorted.markers.map { it.label })
        assertEquals("2, 1, 0.3", mixedUnsorted.normalizedText)

        val extended = ClockTimelineMath.parseCustomMarkers("4.0, 1.5") as MarkerParseResult.Valid
        assertEquals(4500L, extended.windowMs)

        assertTrue(ClockTimelineMath.parseCustomMarkers("") is MarkerParseResult.Invalid)
        assertTrue(ClockTimelineMath.parseCustomMarkers("2.0, abc") is MarkerParseResult.Invalid)
        assertTrue(ClockTimelineMath.parseCustomMarkers("0, -1") is MarkerParseResult.Invalid)
    }

    @Test
    fun highlightReminderRampsFrequencyAndKeepsWarmTintSafe() {
        val calmState = TimelineState(0.25f, isActiveWindow = true, isCriticalWindow = false, isTargetHit = false, remainingToTargetMs = 2250L, windowMs = 3000L)
        val criticalState = TimelineState(0.80f, isActiveWindow = true, isCriticalWindow = true, isTargetHit = false, remainingToTargetMs = 600L, windowMs = 3000L)
        val hitState = TimelineState(1.0f, isActiveWindow = true, isCriticalWindow = true, isTargetHit = true, remainingToTargetMs = 0L, windowMs = 3000L)

        assertEquals(HighlightReminderMath.CALM_PULSE_HZ, HighlightReminderMath.targetFrequencyHz(calmState), 0.01f)
        assertEquals(HighlightReminderMath.CRITICAL_PULSE_HZ, HighlightReminderMath.targetFrequencyHz(criticalState), 0.01f)

        val calmParams = HighlightReminderMath.computeParams(calmState, envelope = 1f, breathWave = 1f)
        val criticalParams = HighlightReminderMath.computeParams(criticalState, envelope = 1f, breathWave = 1f)
        val hitParams = HighlightReminderMath.computeParams(hitState, envelope = 1f, breathWave = 0f)
        val offParams = HighlightReminderMath.computeParams(criticalState, envelope = 0f, breathWave = 1f)

        assertTrue(criticalParams.haloIntensity > calmParams.haloIntensity)
        assertTrue(criticalParams.bgTintMix <= 0.28f)
        assertEquals(1f, hitParams.haloIntensity, 0.01f)
        assertEquals(0f, offParams.haloIntensity, 0.001f)
    }
}
