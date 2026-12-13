package com.detikwar.floatingclock.update

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException

data class GitHubReleaseInfo(
    val tagName: String,
    val releaseTitle: String,
    val changelog: String,
    val apkDownloadUrl: String,
    val apkFileName: String,
    val apkSizeBytes: Long
)

sealed class ReleaseCheckResult {
    data class Available(val release: GitHubReleaseInfo) : ReleaseCheckResult()
    data class UpToDate(val latestTag: String) : ReleaseCheckResult()
    object NotConfigured : ReleaseCheckResult()
    data class Error(val message: String) : ReleaseCheckResult()
}

sealed class ReleaseJsonParseResult {
    data class Success(val release: GitHubReleaseInfo) : ReleaseJsonParseResult()
    data class Invalid(val message: String) : ReleaseJsonParseResult()
}

object GitHubReleaseClient {

    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 15_000

    suspend fun checkLatestRelease(
        currentVersionName: String,
        owner: String = UpdateConfig.GITHUB_OWNER,
        repo: String = UpdateConfig.GITHUB_REPO
    ): ReleaseCheckResult = withContext(Dispatchers.IO) {
        if (!UpdateConfig.isConfigured(owner, repo)) {
            return@withContext ReleaseCheckResult.NotConfigured
        }

        val apiUrl = UpdateConfig.latestReleaseApiUrl(owner, repo)
        val connection = try {
            (URL(apiUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "DetikWar-Android-Updater")
            }
        } catch (e: Exception) {
            return@withContext ReleaseCheckResult.Error("URL pembaruan tidak valid (${e.message ?: "error"}). ")
        }

        try {
            val code = connection.responseCode
            if (code == HttpURLConnection.HTTP_OK) {
                val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                return@withContext evaluateReleaseJson(body, currentVersionName)
            }
            val msg = when (code) {
                HttpURLConnection.HTTP_NOT_FOUND ->
                    "Repositori belum memiliki rilis atau tidak ditemukan (HTTP 404)."
                HttpURLConnection.HTTP_FORBIDDEN, 429 ->
                    "Batas kuota GitHub API tercapai. Silakan coba beberapa saat lagi."
                else -> "Gagal memeriksa pembaruan dari GitHub (HTTP $code)."
            }
            ReleaseCheckResult.Error(msg)
        } catch (_: UnknownHostException) {
            ReleaseCheckResult.Error("Tidak ada koneksi internet. Periksa jaringan Anda lalu coba lagi.")
        } catch (_: SocketTimeoutException) {
            ReleaseCheckResult.Error("Koneksi ke GitHub habis waktu. Silakan coba lagi.")
        } catch (e: IOException) {
            ReleaseCheckResult.Error("Gagal menghubungi server pembaruan (${e.message ?: "gangguan jaringan"}).")
        } finally {
            connection.disconnect()
        }
    }

    fun evaluateReleaseJson(jsonBody: String, currentVersionName: String): ReleaseCheckResult {
        return when (val parsed = parseReleaseJson(jsonBody)) {
            is ReleaseJsonParseResult.Invalid -> ReleaseCheckResult.Error(parsed.message)
            is ReleaseJsonParseResult.Success -> {
                if (SemVerComparator.isNewerVersion(parsed.release.tagName, currentVersionName)) {
                    ReleaseCheckResult.Available(parsed.release)
                } else {
                    ReleaseCheckResult.UpToDate(parsed.release.tagName)
                }
            }
        }
    }

    fun parseReleaseJson(jsonBody: String): ReleaseJsonParseResult {
        val root = try {
            JsonParser.parseString(jsonBody).asJsonObject
        } catch (_: Exception) {
            return ReleaseJsonParseResult.Invalid("Respons GitHub Releases tidak valid.")
        }

        val tagName = root.optString("tag_name")
        if (tagName.isEmpty() || SemVerComparator.parse(tagName) == null) {
            return ReleaseJsonParseResult.Invalid("Versi tag_name pada rilis terbaru tidak valid.")
        }

        val releaseTitle = root.optString("name").ifEmpty { tagName }
        val changelog = root.optString("body").ifEmpty {
            "Tidak ada catatan perubahan pada rilis ini."
        }

        val assetsElement = root.get("assets")
        if (assetsElement == null || !assetsElement.isJsonArray) {
            return ReleaseJsonParseResult.Invalid("Rilis terbaru belum memiliki file APK.")
        }
        val assets = assetsElement.asJsonArray

        val apkCandidates = ArrayList<GitHubReleaseInfo>()
        for (element in assets) {
            if (!element.isJsonObject) continue
            val asset = element.asJsonObject
            val name = asset.optString("name")
            val url = asset.optString("browser_download_url")
            val size = asset.optLong("size", -1L)
            val isApk = name.endsWith(".apk", ignoreCase = true) ||
                url.substringBefore('?').endsWith(".apk", ignoreCase = true)
            if (isApk && url.startsWith("https://", ignoreCase = true)) {
                val fileName = name.ifEmpty { "detikwar-$tagName.apk" }
                apkCandidates.add(
                    GitHubReleaseInfo(
                        tagName = tagName,
                        releaseTitle = releaseTitle,
                        changelog = changelog,
                        apkDownloadUrl = url,
                        apkFileName = fileName,
                        apkSizeBytes = size
                    )
                )
            }
        }

        val preferredApk = apkCandidates.firstOrNull { !it.apkFileName.contains("-debug", ignoreCase = true) }
            ?: apkCandidates.firstOrNull()
        if (preferredApk != null) {
            return ReleaseJsonParseResult.Success(preferredApk)
        }

        return ReleaseJsonParseResult.Invalid(
            "Rilis $tagName ditemukan, tetapi tidak menyertakan asset file .apk."
        )
    }

    private fun JsonObject.optString(key: String): String {
        val el = get(key) ?: return ""
        if (el.isJsonNull || !el.isJsonPrimitive) return ""
        return runCatching { el.asString.trim() }.getOrDefault("")
    }

    private fun JsonObject.optLong(key: String, fallback: Long): Long {
        val el = get(key) ?: return fallback
        if (el.isJsonNull || !el.isJsonPrimitive) return fallback
        return runCatching { el.asLong }.getOrDefault(fallback)
    }
}
