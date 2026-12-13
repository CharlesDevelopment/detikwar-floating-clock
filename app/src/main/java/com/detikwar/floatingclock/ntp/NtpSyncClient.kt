package com.detikwar.floatingclock.ntp

import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import kotlin.math.roundToInt

sealed class NtpSyncResult {
    data class Success(
        val estimate: AggregatedNtpEstimate,
        val serverHost: String,
        val totalValidSamples: Int
    ) : NtpSyncResult()

    data class Failure(
        val message: String
    ) : NtpSyncResult()
}

object NtpSyncClient {
    val DEFAULT_SERVERS = listOf(
        "time.google.com",
        "time.cloudflare.com",
        "id.pool.ntp.org",
        "pool.ntp.org",
        "time.windows.com"
    )

    private const val PROBE_COUNT = 7
    private const val SOCKET_TIMEOUT_MS = 1600
    private const val INTER_PROBE_DELAY_MS = 45L

    suspend fun syncWithFallback(preferredHost: String): NtpSyncResult = withContext(Dispatchers.IO) {
        val candidates = buildList {
            add(preferredHost)
            DEFAULT_SERVERS.forEach { if (it != preferredHost) add(it) }
        }

        var lastError = "Tidak dapat terhubung ke server NTP"
        for (host in candidates) {
            val result = queryBestEstimate(host)
            if (result is NtpSyncResult.Success) {
                return@withContext result
            }
            if (result is NtpSyncResult.Failure) {
                lastError = "$host: ${result.message}"
            }
        }
        NtpSyncResult.Failure(lastError)
    }

    private fun queryBestEstimate(host: String): NtpSyncResult {
        val addresses = try {
            InetAddress.getAllByName(host)
        } catch (e: Exception) {
            return NtpSyncResult.Failure("DNS gagal (${e.javaClass.simpleName})")
        }
        if (addresses.isEmpty()) {
            return NtpSyncResult.Failure("Alamat IP server kosong")
        }

        val targetAddress = addresses.first()
        val samples = mutableListOf<NtpSample>()
        var lastException: String? = null

        DatagramSocket().use { socket ->
            socket.soTimeout = SOCKET_TIMEOUT_MS
            runCatching { socket.trafficClass = 0x10 }
            // Throwaway warm-up probe primes ARP/socket routing before measured burst.
            runCatching { executeSingleProbe(socket, targetAddress) }

            for (i in 0 until PROBE_COUNT) {
                try {
                    val sample = executeSingleProbe(socket, targetAddress)
                    if (sample != null) {
                        samples.add(sample)
                    }
                } catch (e: Exception) {
                    lastException = e.message ?: e.javaClass.simpleName
                }
                if (i < PROBE_COUNT - 1) {
                    try {
                        Thread.sleep(INTER_PROBE_DELAY_MS)
                    } catch (_: InterruptedException) {
                        break
                    }
                }
            }
        }

        val estimate = NtpSampleAggregator.aggregate(samples)
            ?: return NtpSyncResult.Failure(lastException ?: "Paket NTP tidak valid atau timeout")

        return NtpSyncResult.Success(
            estimate = estimate,
            serverHost = host,
            totalValidSamples = samples.size
        )
    }

    private fun executeSingleProbe(socket: DatagramSocket, address: InetAddress): NtpSample? {
        val transmitWallMs = System.currentTimeMillis()
        val requestBytes = NtpPacketCodec.encodeRequest(transmitWallMs)
        val outPacket = DatagramPacket(
            requestBytes,
            requestBytes.size,
            address,
            NtpPacketCodec.NTP_PORT
        )
        val inBuffer = ByteArray(NtpPacketCodec.PACKET_SIZE)
        val inPacket = DatagramPacket(inBuffer, inBuffer.size)

        val t1MonoNs = SystemClock.elapsedRealtimeNanos()
        socket.send(outPacket)
        socket.receive(inPacket)
        val t4MonoNs = SystemClock.elapsedRealtimeNanos()

        return NtpPacketCodec.decodeResponse(
            response = inBuffer,
            expectedRequest = requestBytes,
            requestTransmitMs = transmitWallMs,
            t1MonoNs = t1MonoNs,
            t4MonoNs = t4MonoNs
        )
    }

    fun formatPingLabel(rttMs: Double): String {
        val rounded = rttMs.roundToInt().coerceAtLeast(1)
        return "${rounded}ms"
    }
}
