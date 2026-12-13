package com.detikwar.floatingclock.update

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.coroutineContext

sealed class ApkDownloadResult {
    data class Success(val apkFile: File) : ApkDownloadResult()
    object Cancelled : ApkDownloadResult()
    data class Error(val message: String) : ApkDownloadResult()
}

object ApkDownloader {

    private const val UPDATES_DIR = "updates"
    private const val APK_FILE_NAME = "detikwar-update.apk"
    private const val PART_FILE_NAME = "detikwar-update.apk.part"
    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 30_000
    private const val MAX_REDIRECTS = 5

    fun updatesDirectory(context: Context): File {
        return File(context.cacheDir, UPDATES_DIR)
    }

    fun cleanupStaleUpdates(context: Context, currentVersionCode: Long) {
        val dir = updatesDirectory(context)
        if (!dir.exists() || !dir.isDirectory) return

        val files = dir.listFiles() ?: return
        for (file in files) {
            if (file.name.endsWith(".part")) {
                file.delete()
                continue
            }
            if (file.name.endsWith(".apk")) {
                val archivedCode = readArchiveVersionCode(context, file)
                // Delete installed or older cached APKs automatically on startup.
                if (archivedCode == null || archivedCode <= currentVersionCode) {
                    file.delete()
                }
            }
        }
    }

    private fun readArchiveVersionCode(context: Context, apkFile: File): Long? {
        val pm = context.packageManager
        val pkgInfo = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(
                    apkFile.absolutePath,
                    PackageManager.PackageInfoFlags.of(0L)
                )
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(apkFile.absolutePath, 0)
            }
        }.getOrNull() ?: return null

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pkgInfo.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            pkgInfo.versionCode.toLong()
        }
    }

    suspend fun downloadApk(
        context: Context,
        release: GitHubReleaseInfo,
        onProgress: (downloadedBytes: Long, totalBytes: Long, percent: Int) -> Unit
    ): ApkDownloadResult = withContext(Dispatchers.IO) {
        val dir = updatesDirectory(context)
        if (!dir.exists() && !dir.mkdirs()) {
            return@withContext ApkDownloadResult.Error("Gagal menyiapkan folder unduhan cache.")
        }

        val partFile = File(dir, PART_FILE_NAME)
        val finalFile = File(dir, APK_FILE_NAME)
        if (partFile.exists()) partFile.delete()
        if (finalFile.exists()) finalFile.delete()

        var connection: HttpURLConnection? = null
        try {
            connection = openFollowingRedirects(release.apkDownloadUrl)
            val code = connection.responseCode
            if (code != HttpURLConnection.HTTP_OK) {
                return@withContext ApkDownloadResult.Error("Gagal mengunduh APK (HTTP $code).")
            }

            val headerLen = connection.contentLengthLong
            val totalBytes = if (headerLen > 0L) headerLen else release.apkSizeBytes
            val buffer = ByteArray(16 * 1024)
            var downloaded = 0L
            var lastReportedPct = -1
            var lastReportMs = 0L

            connection.inputStream.use { input ->
                FileOutputStream(partFile).use { output ->
                    while (true) {
                        coroutineContext.ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        downloaded += read

                        val pct = if (totalBytes > 0L) {
                            ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100)
                        } else {
                            -1
                        }
                        val nowMs = System.currentTimeMillis()
                        if (pct != lastReportedPct || (nowMs - lastReportMs) >= 80L) {
                            lastReportedPct = pct
                            lastReportMs = nowMs
                            onProgress(downloaded, totalBytes, pct)
                        }
                    }
                    output.flush()
                }
            }

            if (downloaded <= 0L) {
                partFile.delete()
                return@withContext ApkDownloadResult.Error("File APK yang terunduh kosong.")
            }
            if (totalBytes > 0L && downloaded < totalBytes) {
                partFile.delete()
                return@withContext ApkDownloadResult.Error("Unduhan APK terputus sebelum selesai.")
            }

            if (!partFile.renameTo(finalFile)) {
                partFile.copyTo(finalFile, overwrite = true)
                partFile.delete()
            }
            onProgress(downloaded, totalBytes, 100)
            ApkDownloadResult.Success(finalFile)
        } catch (_: CancellationException) {
            partFile.delete()
            ApkDownloadResult.Cancelled
        } catch (e: Exception) {
            partFile.delete()
            ApkDownloadResult.Error("Unduhan gagal: ${e.message ?: "periksa koneksi internet Anda."}")
        } finally {
            connection?.disconnect()
        }
    }

    private fun openFollowingRedirects(startUrl: String): HttpURLConnection {
        var currentUrl = startUrl
        repeat(MAX_REDIRECTS) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", "DetikWar-Android-Updater")
                setRequestProperty("Accept", "application/octet-stream")
            }
            val code = conn.responseCode
            if (code in listOf(
                    HttpURLConnection.HTTP_MOVED_PERM,
                    HttpURLConnection.HTTP_MOVED_TEMP,
                    HttpURLConnection.HTTP_SEE_OTHER,
                    307,
                    308
                )
            ) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) {
                    throw IllegalStateException("Redirect URL kosong")
                }
                val resolved = URL(URL(currentUrl), location)
                if (!resolved.protocol.equals("https", ignoreCase = true)) {
                    throw SecurityException("Hanya unduhan HTTPS yang diizinkan")
                }
                currentUrl = resolved.toString()
            } else {
                return conn
            }
        }
        throw IllegalStateException("Terlalu banyak pengalihan URL unduhan")
    }
}
