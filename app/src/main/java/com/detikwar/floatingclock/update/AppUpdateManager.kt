package com.detikwar.floatingclock.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

data class AppVersionInfo(
    val versionName: String,
    val versionCode: Long
)

sealed class UpdateUiState {
    object Idle : UpdateUiState()
    object Checking : UpdateUiState()
    data class UpToDate(val latestTag: String) : UpdateUiState()
    data class Available(val release: GitHubReleaseInfo, val fromAutoCheck: Boolean) : UpdateUiState()
    data class Downloading(
        val release: GitHubReleaseInfo,
        val downloadedBytes: Long,
        val totalBytes: Long,
        val percent: Int
    ) : UpdateUiState()
    data class PermissionRequired(val release: GitHubReleaseInfo, val apkFile: File) : UpdateUiState()
    data class ReadyToInstall(val release: GitHubReleaseInfo, val apkFile: File) : UpdateUiState()
    data class Error(
        val message: String,
        val failedRelease: GitHubReleaseInfo? = null
    ) : UpdateUiState()
}

object AppUpdateManager {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _uiState = MutableStateFlow<UpdateUiState>(UpdateUiState.Idle)
    val uiState: StateFlow<UpdateUiState> = _uiState.asStateFlow()

    @Volatile
    private var hasAutoCheckedThisSession = false
    private var activeJob: Job? = null

    fun currentAppVersion(context: Context): AppVersionInfo {
        val pm = context.packageManager
        val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(context.packageName, 0)
        }
        val name = pkgInfo.versionName ?: "1.0.0"
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pkgInfo.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            pkgInfo.versionCode.toLong()
        }
        return AppVersionInfo(name, code)
    }

    fun cleanupOldApksOnStartup(context: Context) {
        val current = currentAppVersion(context)
        scope.launch(Dispatchers.IO) {
            ApkDownloader.cleanupStaleUpdates(context.applicationContext, current.versionCode)
        }
    }

    fun maybeRunAutoCheckOnce(context: Context) {
        if (hasAutoCheckedThisSession) return
        hasAutoCheckedThisSession = true
        if (!UpdateConfig.isConfigured()) return

        val appCtx = context.applicationContext
        val version = currentAppVersion(appCtx)
        activeJob = scope.launch {
            when (val res = GitHubReleaseClient.checkLatestRelease(version.versionName)) {
                is ReleaseCheckResult.Available -> {
                    _uiState.value = UpdateUiState.Available(res.release, fromAutoCheck = true)
                }
                is ReleaseCheckResult.UpToDate -> {
                    _uiState.value = UpdateUiState.UpToDate(res.latestTag)
                }
                is ReleaseCheckResult.NotConfigured,
                is ReleaseCheckResult.Error -> Unit
            }
        }
    }

    fun checkManually(context: Context) {
        val appCtx = context.applicationContext
        val version = currentAppVersion(appCtx)
        activeJob?.cancel()
        _uiState.value = UpdateUiState.Checking
        activeJob = scope.launch {
            when (val res = GitHubReleaseClient.checkLatestRelease(version.versionName)) {
                is ReleaseCheckResult.Available -> {
                    _uiState.value = UpdateUiState.Available(res.release, fromAutoCheck = false)
                }
                is ReleaseCheckResult.UpToDate -> {
                    _uiState.value = UpdateUiState.UpToDate(res.latestTag)
                }
                ReleaseCheckResult.NotConfigured -> {
                    _uiState.value = UpdateUiState.Error(
                        "Repositori GitHub belum diatur. Isi GITHUB_OWNER dan GITHUB_REPO di UpdateConfig.kt."
                    )
                }
                is ReleaseCheckResult.Error -> {
                    _uiState.value = UpdateUiState.Error(res.message)
                }
            }
        }
    }

    fun startDownloadAndInstall(context: Context, release: GitHubReleaseInfo) {
        val appCtx = context.applicationContext
        activeJob?.cancel()
        _uiState.value = UpdateUiState.Downloading(release, 0L, release.apkSizeBytes, 0)
        activeJob = scope.launch {
            val result = ApkDownloader.downloadApk(appCtx, release) { downloaded, total, pct ->
                scope.launch {
                    val current = _uiState.value
                    if (current is UpdateUiState.Downloading) {
                        _uiState.value = current.copy(
                            downloadedBytes = downloaded,
                            totalBytes = total,
                            percent = pct
                        )
                    }
                }
            }
            when (result) {
                is ApkDownloadResult.Success -> {
                    if (canInstallPackages(appCtx)) {
                        _uiState.value = UpdateUiState.ReadyToInstall(release, result.apkFile)
                    } else {
                        _uiState.value = UpdateUiState.PermissionRequired(release, result.apkFile)
                    }
                }
                ApkDownloadResult.Cancelled -> {
                    _uiState.value = UpdateUiState.Available(release, fromAutoCheck = false)
                }
                is ApkDownloadResult.Error -> {
                    _uiState.value = UpdateUiState.Error(result.message, failedRelease = release)
                }
            }
        }
    }

    fun cancelDownload() {
        val current = _uiState.value
        activeJob?.cancel()
        activeJob = null
        if (current is UpdateUiState.Downloading) {
            _uiState.value = UpdateUiState.Available(current.release, fromAutoCheck = false)
        }
    }

    fun dismissToIdleOrAvailable() {
        val current = _uiState.value
        if (current is UpdateUiState.Available) {
            _uiState.value = UpdateUiState.Available(current.release, fromAutoCheck = false)
        } else if (current is UpdateUiState.Error || current is UpdateUiState.PermissionRequired) {
            _uiState.value = UpdateUiState.Idle
        }
    }

    fun canInstallPackages(context: Context): Boolean {
        return context.packageManager.canRequestPackageInstalls()
    }

    fun buildInstallPermissionIntent(context: Context): Intent {
        return Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}")
        )
    }

    fun buildInstallApkIntent(context: Context, apkFile: File): Intent {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun formatBytesLabel(bytes: Long): String {
        if (bytes < 0L) return "--"
        val kb = bytes / 1024.0
        val mb = kb / 1024.0
        return when {
            mb >= 1.0 -> String.format(Locale.US, "%.1f MB", mb)
            kb >= 1.0 -> String.format(Locale.US, "%.0f KB", kb)
            else -> "$bytes B"
        }
    }
}
