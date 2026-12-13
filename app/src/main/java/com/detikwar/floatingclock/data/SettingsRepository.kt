package com.detikwar.floatingclock.data

import android.content.Context
import android.content.SharedPreferences
import com.detikwar.floatingclock.clock.ClockTimelineMath
import com.detikwar.floatingclock.clock.TargetMode
import com.detikwar.floatingclock.ntp.NtpSyncClient
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class ClockSettings(
    val ntpHost: String = NtpSyncClient.DEFAULT_SERVERS.first(),
    val targetMode: TargetMode = TargetMode.EVERY_MINUTE,
    val targetHour: Int = 12,
    val targetMinute: Int = 0,
    val targetSecond: Int = 0,
    val leadCompensationMs: Long = 0L,
    val overlayWidthDp: Int = DEFAULT_OVERLAY_WIDTH_DP,
    val overlayOpacityPercent: Int = 90,
    val blinkAlertEnabled: Boolean = true,
    val customMarkersRaw: String = ClockTimelineMath.DEFAULT_MARKERS_RAW,
    val isClickThrough: Boolean = false,
    val overlayX: Int = 40,
    val overlayY: Int = 180
) {
    val targetTimeOfDayMs: Long
        get() = ((targetHour * 3600L) + (targetMinute * 60L) + targetSecond) * 1000L

    companion object {
        const val MIN_OVERLAY_WIDTH_DP = 148
        const val MAX_OVERLAY_WIDTH_DP = 340
        const val DEFAULT_OVERLAY_WIDTH_DP = 212
        const val MIN_OPACITY_PERCENT = 75
        const val MAX_OPACITY_PERCENT = 100
    }
}

class SettingsRepository(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences("detikwar_prefs", Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(readFromPrefs())
    val settings: StateFlow<ClockSettings> = _settings.asStateFlow()

    val current: ClockSettings get() = _settings.value

    private fun readFromPrefs(): ClockSettings {
        val modeName = prefs.getString(KEY_TARGET_MODE, TargetMode.EVERY_MINUTE.name)
        val clickThrough = if (prefs.contains(KEY_CLICK_THROUGH)) {
            prefs.getBoolean(KEY_CLICK_THROUGH, false)
        } else {
            prefs.getBoolean(KEY_LEGACY_LOCKED, false)
        }
        return ClockSettings(
            ntpHost = prefs.getString(KEY_NTP_HOST, NtpSyncClient.DEFAULT_SERVERS.first())
                ?: NtpSyncClient.DEFAULT_SERVERS.first(),
            targetMode = runCatching { TargetMode.valueOf(modeName ?: "") }
                .getOrDefault(TargetMode.EVERY_MINUTE),
            targetHour = prefs.getInt(KEY_TARGET_HOUR, 12).coerceIn(0, 23),
            targetMinute = prefs.getInt(KEY_TARGET_MINUTE, 0).coerceIn(0, 59),
            targetSecond = prefs.getInt(KEY_TARGET_SECOND, 0).coerceIn(0, 59),
            leadCompensationMs = prefs.getLong(KEY_LEAD_COMP_MS, 0L).coerceIn(-500L, 500L),
            overlayWidthDp = prefs.getInt(KEY_OVERLAY_WIDTH_DP, ClockSettings.DEFAULT_OVERLAY_WIDTH_DP)
                .coerceIn(ClockSettings.MIN_OVERLAY_WIDTH_DP, ClockSettings.MAX_OVERLAY_WIDTH_DP),
            overlayOpacityPercent = prefs.getInt(KEY_OPACITY, 90)
                .coerceIn(ClockSettings.MIN_OPACITY_PERCENT, ClockSettings.MAX_OPACITY_PERCENT),
            blinkAlertEnabled = prefs.getBoolean(KEY_BLINK_ALERT, true),
            customMarkersRaw = prefs.getString(KEY_CUSTOM_MARKERS, ClockTimelineMath.DEFAULT_MARKERS_RAW)
                ?: ClockTimelineMath.DEFAULT_MARKERS_RAW,
            isClickThrough = clickThrough,
            overlayX = prefs.getInt(KEY_OVERLAY_X, 40),
            overlayY = prefs.getInt(KEY_OVERLAY_Y, 180)
        )
    }

    fun update(transform: (ClockSettings) -> ClockSettings) {
        val next = transform(_settings.value).let {
            it.copy(
                targetHour = it.targetHour.coerceIn(0, 23),
                targetMinute = it.targetMinute.coerceIn(0, 59),
                targetSecond = it.targetSecond.coerceIn(0, 59),
                leadCompensationMs = it.leadCompensationMs.coerceIn(-500L, 500L),
                overlayWidthDp = it.overlayWidthDp.coerceIn(
                    ClockSettings.MIN_OVERLAY_WIDTH_DP,
                    ClockSettings.MAX_OVERLAY_WIDTH_DP
                ),
                overlayOpacityPercent = it.overlayOpacityPercent.coerceIn(
                    ClockSettings.MIN_OPACITY_PERCENT,
                    ClockSettings.MAX_OPACITY_PERCENT
                )
            )
        }
        prefs.edit()
            .putString(KEY_NTP_HOST, next.ntpHost)
            .putString(KEY_TARGET_MODE, next.targetMode.name)
            .putInt(KEY_TARGET_HOUR, next.targetHour)
            .putInt(KEY_TARGET_MINUTE, next.targetMinute)
            .putInt(KEY_TARGET_SECOND, next.targetSecond)
            .putLong(KEY_LEAD_COMP_MS, next.leadCompensationMs)
            .putInt(KEY_OVERLAY_WIDTH_DP, next.overlayWidthDp)
            .putInt(KEY_OPACITY, next.overlayOpacityPercent)
            .putBoolean(KEY_BLINK_ALERT, next.blinkAlertEnabled)
            .putString(KEY_CUSTOM_MARKERS, next.customMarkersRaw)
            .putBoolean(KEY_CLICK_THROUGH, next.isClickThrough)
            .putInt(KEY_OVERLAY_X, next.overlayX)
            .putInt(KEY_OVERLAY_Y, next.overlayY)
            .apply()
        _settings.value = next
    }

    fun saveOverlayPosition(x: Int, y: Int) {
        prefs.edit().putInt(KEY_OVERLAY_X, x).putInt(KEY_OVERLAY_Y, y).apply()
        _settings.value = _settings.value.copy(overlayX = x, overlayY = y)
    }

    fun saveOverlayWidthDp(widthDp: Int) {
        val clamped = widthDp.coerceIn(ClockSettings.MIN_OVERLAY_WIDTH_DP, ClockSettings.MAX_OVERLAY_WIDTH_DP)
        prefs.edit().putInt(KEY_OVERLAY_WIDTH_DP, clamped).apply()
        _settings.value = _settings.value.copy(overlayWidthDp = clamped)
    }

    fun reload() {
        _settings.value = readFromPrefs()
    }

    companion object {
        @Volatile
        private var instance: SettingsRepository? = null

        fun getInstance(context: Context): SettingsRepository {
            return instance ?: synchronized(this) {
                instance ?: SettingsRepository(context).also { instance = it }
            }
        }

        private const val KEY_NTP_HOST = "ntp_host"
        private const val KEY_TARGET_MODE = "target_mode"
        private const val KEY_TARGET_HOUR = "target_hour"
        private const val KEY_TARGET_MINUTE = "target_minute"
        private const val KEY_TARGET_SECOND = "target_second"
        private const val KEY_LEAD_COMP_MS = "lead_comp_ms"
        private const val KEY_OVERLAY_WIDTH_DP = "overlay_width_dp"
        private const val KEY_OPACITY = "opacity_pct"
        private const val KEY_BLINK_ALERT = "blink_alert_enabled"
        private const val KEY_CUSTOM_MARKERS = "custom_markers_raw"
        private const val KEY_CLICK_THROUGH = "click_through_enabled"
        private const val KEY_LEGACY_LOCKED = "position_locked"
        private const val KEY_OVERLAY_X = "overlay_x"
        private const val KEY_OVERLAY_Y = "overlay_y"
    }
}
