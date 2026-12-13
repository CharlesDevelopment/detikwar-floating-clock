package com.detikwar.floatingclock

import com.detikwar.floatingclock.ntp.NtpPacketCodec
import com.detikwar.floatingclock.ntp.NtpSample
import com.detikwar.floatingclock.ntp.NtpSampleAggregator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class NtpPacketCodecTest {
    @Test
    fun encodeAndDecodeComputesRttAndOffset() {
        val requestTransmitMs = 1_700_000_000_000L
        val req = NtpPacketCodec.encodeRequest(requestTransmitMs)
        assertEquals(NtpPacketCodec.PACKET_SIZE, req.size)
        assertEquals(0x23.toByte(), req[0])

        val resp = ByteArray(NtpPacketCodec.PACKET_SIZE)
        resp[0] = 0x24 // LI=0, VN=4, Mode=4 (Server)
        resp[1] = 2    // Stratum 2
        // Echo request transmit timestamp into originate timestamp [24..31]
        System.arraycopy(req, 40, resp, 24, 8)

        // Server clock is +500ms ahead; symmetric 10ms forward, 2ms server proc, 10ms return.
        val t2Ms = requestTransmitMs + 510L
        val t3Ms = requestTransmitMs + 512L
        writeNtpTimestampMs(resp, 32, t2Ms)
        writeNtpTimestampMs(resp, 40, t3Ms)

        val t1MonoNs = 10_000_000_000L
        val t4MonoNs = t1MonoNs + 22_000_000L // total flight 22ms -> RTT = 22 - 2 = 20ms

        val sample = NtpPacketCodec.decodeResponse(
            response = resp,
            expectedRequest = req,
            requestTransmitMs = requestTransmitMs,
            t1MonoNs = t1MonoNs,
            t4MonoNs = t4MonoNs
        )

        assertNotNull(sample)
        assertEquals(20.0, sample!!.rttMs, 0.5)
        assertEquals(500.0, sample.offsetVsLocalMs, 0.5)
        assertEquals(2, sample.stratum)
    }

    @Test
    fun rejectsKissOfDeathStratumZero() {
        val req = NtpPacketCodec.encodeRequest(1_700_000_000_000L)
        val resp = ByteArray(NtpPacketCodec.PACKET_SIZE)
        resp[0] = 0x24
        resp[1] = 0 // KoD
        System.arraycopy(req, 40, resp, 24, 8)

        val sample = NtpPacketCodec.decodeResponse(resp, req, 1_700_000_000_000L, 0L, 10_000_000L)
        assertNull(sample)
    }

    @Test
    fun computesOffsetOnAsymmetricPathAndRejectsMismatchedOriginate() {
        val requestTransmitMs = 1_700_000_000_000L
        val req = NtpPacketCodec.encodeRequest(requestTransmitMs)
        val resp = ByteArray(NtpPacketCodec.PACKET_SIZE)
        resp[0] = 0x24
        resp[1] = 2

        // Mismatched originate timestamp (all zero) must be rejected.
        writeNtpTimestampMs(resp, 32, requestTransmitMs + 509L)
        writeNtpTimestampMs(resp, 40, requestTransmitMs + 511L)
        assertNull(NtpPacketCodec.decodeResponse(resp, req, requestTransmitMs, 10_000_000_000L, 10_022_000_000L))

        // Valid originate echo with 9ms forward / 11ms return yields 499ms midpoint offset.
        System.arraycopy(req, 40, resp, 24, 8)
        val valid = NtpPacketCodec.decodeResponse(resp, req, requestTransmitMs, 10_000_000_000L, 10_022_000_000L)
        assertNotNull(valid)
        assertEquals(20.0, valid!!.rttMs, 0.5)
        assertEquals(499.0, valid.offsetVsLocalMs, 0.5)
    }

    @Test
    fun aggregatorFiltersLatencyOutliersAndUsesLowestRttMedian() {
        val baseMono = 100_000_000_000L
        val samples = listOf(
            // Outlier spike with high queuing delay should be excluded.
            NtpSample(utcAtAnchorNs = 1_700_000_000_250_000_000L, anchorMonoNs = baseMono, rttMs = 190.0, offsetVsLocalMs = 250.0, stratum = 2),
            NtpSample(utcAtAnchorNs = 1_700_000_000_100_000_000L, anchorMonoNs = baseMono + 50_000_000L, rttMs = 18.0, offsetVsLocalMs = 100.0, stratum = 2),
            NtpSample(utcAtAnchorNs = 1_700_000_000_104_000_000L, anchorMonoNs = baseMono + 100_000_000L, rttMs = 22.0, offsetVsLocalMs = 104.0, stratum = 2),
            NtpSample(utcAtAnchorNs = 1_700_000_000_102_000_000L, anchorMonoNs = baseMono + 150_000_000L, rttMs = 19.5, offsetVsLocalMs = 102.0, stratum = 2)
        )

        val est = NtpSampleAggregator.aggregate(samples)
        assertNotNull(est)
        assertEquals(18.0, est!!.minRttMs, 0.01)
        assertEquals(102.0, est.medianOffsetVsLocalMs, 0.01)
        assertEquals(2.0, est.dispersionMs, 0.01)
        assertEquals(3, est.usedSampleCount)
    }

    private fun writeNtpTimestampMs(buf: ByteArray, offset: Int, epochMs: Long) {
        val secs = (epochMs / 1000L) + NtpPacketCodec.NTP_TO_UNIX_EPOCH_SECONDS
        val remMs = epochMs % 1000L
        val frac = (remMs * 4_294_967_296L) / 1000L
        for (i in 0..3) {
            buf[offset + i] = ((secs ushr (24 - i * 8)) and 0xFF).toByte()
            buf[offset + 4 + i] = ((frac ushr (24 - i * 8)) and 0xFF).toByte()
        }
    }
}
