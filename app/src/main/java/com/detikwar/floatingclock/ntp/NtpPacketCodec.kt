package com.detikwar.floatingclock.ntp

import kotlin.math.max

data class NtpSample(
    val utcAtAnchorNs: Long,
    val anchorMonoNs: Long,
    val rttMs: Double,
    val offsetVsLocalMs: Double,
    val stratum: Int
)

data class AggregatedNtpEstimate(
    val utcAtAnchorNs: Long,
    val anchorMonoNs: Long,
    val minRttMs: Double,
    val medianOffsetVsLocalMs: Double,
    val dispersionMs: Double,
    val usedSampleCount: Int
)

object NtpSampleAggregator {
    // Select up to 3 lowest-RTT samples to minimize asymmetric queuing delay, then take median offset.
    fun aggregate(samples: List<NtpSample>): AggregatedNtpEstimate? {
        if (samples.isEmpty()) return null
        val sortedByRtt = samples.sortedBy { it.rttMs }
        val minRtt = sortedByRtt.first().rttMs
        val maxAllowedRtt = (minRtt * 2.5) + 15.0
        val cluster = sortedByRtt.filter { it.rttMs <= maxAllowedRtt }.take(3)
            .ifEmpty { listOf(sortedByRtt.first()) }

        val refAnchorNs = cluster.last().anchorMonoNs
        val projectedUtc = cluster.map { sample ->
            sample.utcAtAnchorNs + (refAnchorNs - sample.anchorMonoNs)
        }.sorted()
        val sortedOffsets = cluster.map { it.offsetVsLocalMs }.sorted()

        val mid = projectedUtc.size / 2
        val medianUtc = if (projectedUtc.size % 2 == 1) {
            projectedUtc[mid]
        } else {
            (projectedUtc[mid - 1] + projectedUtc[mid]) / 2L
        }
        val medianOffset = if (sortedOffsets.size % 2 == 1) {
            sortedOffsets[mid]
        } else {
            (sortedOffsets[mid - 1] + sortedOffsets[mid]) / 2.0
        }
        val dispersion = if (sortedOffsets.size <= 1) {
            0.0
        } else {
            (sortedOffsets.last() - sortedOffsets.first()) / 2.0
        }

        return AggregatedNtpEstimate(
            utcAtAnchorNs = medianUtc,
            anchorMonoNs = refAnchorNs,
            minRttMs = minRtt,
            medianOffsetVsLocalMs = medianOffset,
            dispersionMs = dispersion,
            usedSampleCount = cluster.size
        )
    }
}

object NtpPacketCodec {
    const val NTP_PORT = 123
    const val PACKET_SIZE = 48
    // Seconds between NTP epoch (1900-01-01) and Unix epoch (1970-01-01).
    const val NTP_TO_UNIX_EPOCH_SECONDS = 2_208_988_800L
    private const val NANOS_PER_SECOND = 1_000_000_000L
    private const val TWO_POW_32 = 4_294_967_296L

    fun encodeRequest(transmitEpochMs: Long): ByteArray {
        val buffer = ByteArray(PACKET_SIZE)
        // LI=0 (no warning), VN=4, Mode=3 (client).
        buffer[0] = 0x23
        writeTimestampMs(buffer, 40, transmitEpochMs)
        return buffer
    }

    fun decodeResponse(
        response: ByteArray,
        expectedRequest: ByteArray,
        requestTransmitMs: Long,
        t1MonoNs: Long,
        t4MonoNs: Long
    ): NtpSample? {
        if (response.size < PACKET_SIZE) return null

        val header = response[0].toInt() and 0xFF
        val leapIndicator = (header ushr 6) and 0x03
        val mode = header and 0x07
        val stratum = response[1].toInt() and 0xFF

        if (leapIndicator == 3) return null
        if (mode != 4 && mode != 5) return null
        if (stratum !in 1..15) return null

        // Verify originate timestamp echoes our request transmit timestamp when non-zero.
        if (!matchesOriginate(response, expectedRequest)) return null

        val t2Ns = readTimestampNs(response, 32) ?: return null
        val t3Ns = readTimestampNs(response, 40) ?: return null

        val flightNs = max(0L, t4MonoNs - t1MonoNs)
        val t1Ns = requestTransmitMs * 1_000_000L
        // Advance T4 by monotonic flight duration so wall-clock jumps cannot skew RTT.
        val t4Ns = t1Ns + flightNs
        val serverProcNs = max(0L, t3Ns - t2Ns)
        val rttNs = max(0L, flightNs - serverProcNs)
        val offsetNs = ((t2Ns - t1Ns) + (t3Ns - t4Ns)) / 2L
        val utcAtAnchorNs = t4Ns + offsetNs

        return NtpSample(
            utcAtAnchorNs = utcAtAnchorNs,
            anchorMonoNs = t4MonoNs,
            rttMs = rttNs / 1_000_000.0,
            offsetVsLocalMs = offsetNs / 1_000_000.0,
            stratum = stratum
        )
    }

    fun readTimestampNs(buffer: ByteArray, offset: Int): Long? {
        val seconds = readUnsignedInt(buffer, offset)
        val fraction = readUnsignedInt(buffer, offset + 4)
        if (seconds == 0L && fraction == 0L) return null
        val unixSeconds = seconds - NTP_TO_UNIX_EPOCH_SECONDS
        val nanos = (fraction * NANOS_PER_SECOND) / TWO_POW_32
        return unixSeconds * NANOS_PER_SECOND + nanos
    }

    private fun writeTimestampMs(buffer: ByteArray, offset: Int, epochMs: Long) {
        val seconds = (epochMs / 1000L) + NTP_TO_UNIX_EPOCH_SECONDS
        val remMs = epochMs % 1000L
        val fraction = (remMs * TWO_POW_32) / 1000L
        writeUnsignedInt(buffer, offset, seconds)
        writeUnsignedInt(buffer, offset + 4, fraction)
    }

    private fun matchesOriginate(response: ByteArray, request: ByteArray): Boolean {
        var anyNonZero = false
        for (i in 0 until 8) {
            if (response[24 + i] != 0.toByte()) {
                anyNonZero = true
            }
            if (response[24 + i] != request[40 + i]) {
                return false
            }
        }
        return anyNonZero
    }

    private fun readUnsignedInt(buffer: ByteArray, offset: Int): Long {
        return ((buffer[offset].toLong() and 0xFF) shl 24) or
            ((buffer[offset + 1].toLong() and 0xFF) shl 16) or
            ((buffer[offset + 2].toLong() and 0xFF) shl 8) or
            (buffer[offset + 3].toLong() and 0xFF)
    }

    private fun writeUnsignedInt(buffer: ByteArray, offset: Int, value: Long) {
        buffer[offset] = ((value ushr 24) and 0xFF).toByte()
        buffer[offset + 1] = ((value ushr 16) and 0xFF).toByte()
        buffer[offset + 2] = ((value ushr 8) and 0xFF).toByte()
        buffer[offset + 3] = (value and 0xFF).toByte()
    }
}
