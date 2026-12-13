package com.detikwar.floatingclock.clock

import android.os.SystemClock
import com.detikwar.floatingclock.ntp.NtpSyncClient
import com.detikwar.floatingclock.ntp.NtpSyncResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.TimeZone

enum class SyncPhase {
    IDLE,
    SYNCING,
    SYNCED,
    ERROR
}

data class ClockSyncSnapshot(
    val phase: SyncPhase = SyncPhase.IDLE,
    val baseUtcNs: Long = 0L,
    val baseMonoNs: Long = 0L,
    val rttMs: Double = 0.0,
    val dispersionMs: Double = 0.0,
    val deviceOffsetMs: Double = 0.0,
    val activeServerHost: String = "",
    val errorMessage: String = "",
    val sampleCount: Int = 0
) {
    val isSynced: Boolean get() = phase == SyncPhase.SYNCED || (baseMonoNs > 0L && phase == SyncPhase.SYNCING)
}

object PrecisionClock {
    private val _syncState = MutableStateFlow(ClockSyncSnapshot())
    val syncState: StateFlow<ClockSyncSnapshot> = _syncState.asStateFlow()

    @Volatile
    private var activeSnapshot: ClockSyncSnapshot = ClockSyncSnapshot()

    @Volatile
    private var simStartMonoNs: Long = -1L

    @Volatile
    private var simWindowMs: Long = ClockTimelineMath.MIN_COUNTDOWN_WINDOW_MS

    fun markSyncing() {
        val current = activeSnapshot
        val next = current.copy(phase = SyncPhase.SYNCING, errorMessage = "")
        activeSnapshot = next
        _syncState.value = next
    }

    fun applySyncResult(result: NtpSyncResult) {
        val next = when (result) {
            is NtpSyncResult.Success -> {
                val est = result.estimate
                ClockSyncSnapshot(
                    phase = SyncPhase.SYNCED,
                    baseUtcNs = est.utcAtAnchorNs,
                    baseMonoNs = est.anchorMonoNs,
                    rttMs = est.minRttMs,
                    dispersionMs = est.dispersionMs,
                    deviceOffsetMs = est.medianOffsetVsLocalMs,
                    activeServerHost = result.serverHost,
                    errorMessage = "",
                    sampleCount = result.totalValidSamples
                )
            }
            is NtpSyncResult.Failure -> {
                activeSnapshot.copy(
                    phase = SyncPhase.ERROR,
                    errorMessage = result.message
                )
            }
        }
        activeSnapshot = next
        _syncState.value = next
    }

    fun currentUtcMillis(): Long {
        val snap = activeSnapshot
        if (snap.baseMonoNs > 0L) {
            val elapsedNs = SystemClock.elapsedRealtimeNanos() - snap.baseMonoNs
            return (snap.baseUtcNs + elapsedNs) / 1_000_000L
        }
        return System.currentTimeMillis()
    }

    fun liveDeviceOffsetMs(): Double? {
        val snap = activeSnapshot
        if (snap.baseMonoNs <= 0L) return null
        return (currentUtcMillis() - System.currentTimeMillis()).toDouble()
    }

    fun startReflexSimulation(windowMs: Long = ClockTimelineMath.MIN_COUNTDOWN_WINDOW_MS) {
        simWindowMs = windowMs.coerceAtLeast(ClockTimelineMath.MIN_COUNTDOWN_WINDOW_MS)
        simStartMonoNs = SystemClock.elapsedRealtimeNanos()
    }

    fun activeSimulationRemainingMs(): Long? {
        val startNs = simStartMonoNs
        if (startNs < 0L) return null
        val elapsedMs = (SystemClock.elapsedRealtimeNanos() - startNs) / 1_000_000L
        val totalWindowPlusHold = simWindowMs + ClockTimelineMath.TARGET_HIT_HOLD_MS
        if (elapsedMs > totalWindowPlusHold) {
            simStartMonoNs = -1L
            return null
        }
        return simWindowMs - elapsedMs
    }

    fun cachedTimeZoneOffsetMs(utcMillis: Long): Long {
        return TimeZone.getDefault().getOffset(utcMillis).toLong()
    }

    fun pingDisplayText(): String {
        val snap = activeSnapshot
        return when {
            snap.baseMonoNs > 0L -> NtpSyncClient.formatPingLabel(snap.rttMs)
            snap.phase == SyncPhase.SYNCING -> "Sync..."
            snap.phase == SyncPhase.ERROR -> "Err"
            else -> "--ms"
        }
    }
}
