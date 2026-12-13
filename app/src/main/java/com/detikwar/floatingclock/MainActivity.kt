package com.detikwar.floatingclock

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.service.quicksettings.TileService
import android.view.Choreographer
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.SeekBar
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.detikwar.floatingclock.clock.ClockTimelineMath
import com.detikwar.floatingclock.clock.MarkerParseResult
import com.detikwar.floatingclock.clock.PrecisionClock
import com.detikwar.floatingclock.clock.SyncPhase
import com.detikwar.floatingclock.clock.TargetMode
import com.detikwar.floatingclock.data.ClockSettings
import com.detikwar.floatingclock.data.SettingsRepository
import com.detikwar.floatingclock.databinding.ActivityMainBinding
import com.detikwar.floatingclock.databinding.DialogAppUpdateBinding
import com.detikwar.floatingclock.ntp.NtpSyncClient
import com.detikwar.floatingclock.overlay.ClickThroughTileService
import com.detikwar.floatingclock.overlay.FloatingClockService
import com.detikwar.floatingclock.overlay.OverlayServiceState
import com.detikwar.floatingclock.update.AppUpdateManager
import com.detikwar.floatingclock.update.GitHubReleaseInfo
import com.detikwar.floatingclock.update.SemVerComparator
import com.detikwar.floatingclock.update.UpdateUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Calendar
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var settingsRepo: SettingsRepository

    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var syncJob: Job? = null
    private var foregroundResyncJob: Job? = null
    private var isForegroundLoopActive = false
    private var isBindingControls = false
    private var lastCountdownTextSecond = -1L
    private var lastBoundTargetKey = ""
    private var lastBoundMarkersRaw = ""
    private var lastPreviewWidthDp = -1
    private var updateDialog: AlertDialog? = null
    private var updateDialogBinding: DialogAppUpdateBinding? = null
    private var pendingInstallApk: java.io.File? = null
    private var dismissedReleaseTag: String? = null

    private val choreographer: Choreographer by lazy { Choreographer.getInstance() }

    private val overlayPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        updateOverlayActionState()
        if (Settings.canDrawOverlays(this)) {
            startOverlayWithNotificationPermission()
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        // Foreground overlay service works even if user declines optional notification permission on API 33+.
        FloatingClockService.start(this)
    }

    private val installPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        val apk = pendingInstallApk
        if (apk != null && apk.exists() && AppUpdateManager.canInstallPackages(this)) {
            pendingInstallApk = null
            dismissUpdateDialog()
            startActivity(AppUpdateManager.buildInstallApkIntent(this, apk))
        }
    }

    private val previewFrameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!isForegroundLoopActive) return
            val settings = settingsRepo.current
            binding.previewClockView.applySettings(settings)
            binding.previewClockView.renderFrame(settings)
            updateTargetRemainingLabel(settings)
            choreographer.postFrameCallback(this)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        applyEdgeInsets()
        settingsRepo = SettingsRepository.getInstance(this)
        binding.previewClockView.setInteractiveChromeEnabled(false)
        setupControls()
        observeStates()

        AppUpdateManager.cleanupOldApksOnStartup(this)
        bindAppVersionLabel()
        AppUpdateManager.maybeRunAutoCheckOnce(this)

        if (PrecisionClock.syncState.value.baseMonoNs == 0L) {
            triggerNtpSync()
        }
    }

    override fun onResume() {
        super.onResume()
        settingsRepo.reload()
        updateOverlayActionState()
        isForegroundLoopActive = true
        choreographer.postFrameCallback(previewFrameCallback)
        startForegroundAutoResync()
    }

    override fun onPause() {
        isForegroundLoopActive = false
        choreographer.removeFrameCallback(previewFrameCallback)
        foregroundResyncJob?.cancel()
        foregroundResyncJob = null
        super.onPause()
    }

    override fun onDestroy() {
        dismissUpdateDialog()
        uiScope.cancel()
        super.onDestroy()
    }

    private fun applyEdgeInsets() {
        val baseLeft = binding.mainContainer.paddingLeft
        val baseTop = binding.mainContainer.paddingTop
        val baseRight = binding.mainContainer.paddingRight
        val baseBottom = binding.mainContainer.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(binding.rootScroll) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            binding.mainContainer.updatePadding(
                left = baseLeft + bars.left,
                top = baseTop + bars.top,
                right = baseRight + bars.right,
                bottom = baseBottom + bars.bottom
            )
            insets
        }
    }

    private fun setupControls() {
        binding.btnToggleOverlay.setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                val intent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
                overlayPermissionLauncher.launch(intent)
            } else if (OverlayServiceState.isRunning.value) {
                FloatingClockService.stop(this)
            } else {
                startOverlayWithNotificationPermission()
            }
        }

        binding.btnToggleVisibility.setOnClickListener {
            FloatingClockService.toggleVisibility(this)
        }

        binding.btnTestSweep.setOnClickListener {
            val (_, windowMs) = ClockTimelineMath.parseOrDefaultMarkers(settingsRepo.current.customMarkersRaw)
            PrecisionClock.startReflexSimulation(windowMs)
        }

        val serverAdapter = ArrayAdapter(
            this,
            R.layout.ntp_spinner_item,
            NtpSyncClient.DEFAULT_SERVERS
        ).apply {
            setDropDownViewResource(R.layout.ntp_spinner_dropdown_item)
        }
        binding.spinnerNtpServer.adapter = serverAdapter
        binding.spinnerNtpServer.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (isBindingControls) return
                val host = NtpSyncClient.DEFAULT_SERVERS[position]
                if (settingsRepo.current.ntpHost != host) {
                    settingsRepo.update { it.copy(ntpHost = host) }
                    triggerNtpSync()
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        binding.btnResync.setOnClickListener {
            triggerNtpSync()
        }

        binding.rgTargetMode.setOnCheckedChangeListener { _, checkedId ->
            if (isBindingControls) return@setOnCheckedChangeListener
            val nextMode = if (checkedId == R.id.rbSpecificTime) {
                TargetMode.SPECIFIC_TIME
            } else {
                TargetMode.EVERY_MINUTE
            }
            settingsRepo.update { it.copy(targetMode = nextMode) }
        }

        binding.btnApplyTarget.setOnClickListener {
            applyTargetInputs()
        }

        binding.btnNextMinute.setOnClickListener {
            val utcMs = PrecisionClock.currentUtcMillis()
            val tzMs = PrecisionClock.cachedTimeZoneOffsetMs(utcMs)
            val nextMinLocalMs = ((utcMs + tzMs) / 60_000L + 1L) * 60_000L - tzMs
            val cal = Calendar.getInstance().apply { timeInMillis = nextMinLocalMs }
            val h = cal.get(Calendar.HOUR_OF_DAY)
            val m = cal.get(Calendar.MINUTE)
            settingsRepo.update {
                it.copy(
                    targetMode = TargetMode.SPECIFIC_TIME,
                    targetHour = h,
                    targetMinute = m,
                    targetSecond = 0
                )
            }
            binding.tvTargetError.visibility = View.GONE
        }

        binding.btnApplyMarkers.setOnClickListener {
            applyCustomMarkersInput()
        }

        binding.btnResetMarkers.setOnClickListener {
            binding.tvMarkersError.visibility = View.GONE
            settingsRepo.update { it.copy(customMarkersRaw = ClockTimelineMath.DEFAULT_MARKERS_RAW) }
        }

        binding.etCustomMarkers.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                applyCustomMarkersInput()
                true
            } else {
                false
            }
        }

        binding.seekLeadCompensation.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                val compMs = (progress - 12) * 25L
                settingsRepo.update { it.copy(leadCompensationMs = compMs) }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        binding.seekOverlayWidth.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                val widthDp = (ClockSettings.MIN_OVERLAY_WIDTH_DP + progress).coerceIn(
                    ClockSettings.MIN_OVERLAY_WIDTH_DP,
                    ClockSettings.MAX_OVERLAY_WIDTH_DP
                )
                settingsRepo.update { it.copy(overlayWidthDp = widthDp) }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        binding.seekOpacity.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                val opacityPct = (ClockSettings.MIN_OPACITY_PERCENT + progress).coerceIn(
                    ClockSettings.MIN_OPACITY_PERCENT,
                    ClockSettings.MAX_OPACITY_PERCENT
                )
                settingsRepo.update { it.copy(overlayOpacityPercent = opacityPct) }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        binding.switchBlinkAlert.setOnCheckedChangeListener { _, isChecked ->
            if (isBindingControls) return@setOnCheckedChangeListener
            settingsRepo.update { it.copy(blinkAlertEnabled = isChecked) }
        }

        binding.switchClickThrough.setOnCheckedChangeListener { _, isChecked ->
            if (isBindingControls) return@setOnCheckedChangeListener
            settingsRepo.update { it.copy(isClickThrough = isChecked) }
            FloatingClockService.syncSettingsIfRunning(this)
            runCatching {
                TileService.requestListeningState(
                    this,
                    ComponentName(this, ClickThroughTileService::class.java)
                )
            }
        }

        binding.btnCheckUpdate.setOnClickListener {
            dismissedReleaseTag = null
            val current = AppUpdateManager.uiState.value
            if (current is UpdateUiState.Available) {
                showOrUpdateAppDialog(current)
            } else {
                AppUpdateManager.checkManually(this)
            }
        }
    }

    private fun observeStates() {
        uiScope.launch {
            settingsRepo.settings.collectLatest { settings ->
                bindSettingsToControls(settings)
            }
        }
        uiScope.launch {
            PrecisionClock.syncState.collectLatest { snap ->
                bindSyncState(snap)
            }
        }
        uiScope.launch {
            OverlayServiceState.isRunning.collectLatest {
                updateOverlayActionState()
            }
        }
        uiScope.launch {
            OverlayServiceState.isHidden.collectLatest {
                updateOverlayActionState()
            }
        }
        uiScope.launch {
            AppUpdateManager.uiState.collectLatest { state ->
                bindUpdateState(state)
            }
        }
    }

    private fun bindAppVersionLabel() {
        val ver = AppUpdateManager.currentAppVersion(this)
        val tag = SemVerComparator.formatDisplayTag(ver.versionName)
        binding.tvCurrentVersion.text = "Versi terpasang: $tag (build ${ver.versionCode})"
    }

    private fun bindUpdateState(state: UpdateUiState) {
        when (state) {
            UpdateUiState.Idle -> {
                binding.panelUpdateChecking.visibility = View.GONE
                binding.tvUpdateStatus.visibility = View.GONE
                binding.btnCheckUpdate.isEnabled = true
                binding.btnCheckUpdate.text = getString(R.string.btn_check_update)
            }
            UpdateUiState.Checking -> {
                binding.panelUpdateChecking.visibility = View.VISIBLE
                binding.tvUpdateStatus.visibility = View.GONE
                binding.btnCheckUpdate.isEnabled = false
                binding.btnCheckUpdate.text = getString(R.string.btn_check_update)
            }
            is UpdateUiState.UpToDate -> {
                binding.panelUpdateChecking.visibility = View.GONE
                binding.tvUpdateStatus.visibility = View.VISIBLE
                binding.tvUpdateStatus.setTextColor(ContextCompat.getColor(this, R.color.status_synced))
                val currentTag = SemVerComparator.formatDisplayTag(
                    AppUpdateManager.currentAppVersion(this).versionName
                )
                binding.tvUpdateStatus.text = "Aplikasi sudah memakai versi terbaru ($currentTag)."
                binding.btnCheckUpdate.isEnabled = true
                binding.btnCheckUpdate.text = getString(R.string.btn_check_update)
                dismissUpdateDialog()
            }
            is UpdateUiState.Available -> {
                binding.panelUpdateChecking.visibility = View.GONE
                binding.tvUpdateStatus.visibility = View.VISIBLE
                binding.tvUpdateStatus.setTextColor(ContextCompat.getColor(this, R.color.status_syncing))
                val nextTag = SemVerComparator.formatDisplayTag(state.release.tagName)
                binding.tvUpdateStatus.text = "Pembaruan tersedia: $nextTag"
                binding.btnCheckUpdate.isEnabled = true
                binding.btnCheckUpdate.text = "Lihat Pembaruan ($nextTag)"
                if (dismissedReleaseTag != state.release.tagName) {
                    showOrUpdateAppDialog(state)
                }
            }
            is UpdateUiState.Downloading -> {
                binding.panelUpdateChecking.visibility = View.GONE
                binding.btnCheckUpdate.isEnabled = false
                showOrUpdateAppDialog(state)
            }
            is UpdateUiState.PermissionRequired -> {
                binding.panelUpdateChecking.visibility = View.GONE
                binding.btnCheckUpdate.isEnabled = true
                pendingInstallApk = state.apkFile
                showOrUpdateAppDialog(state)
            }
            is UpdateUiState.ReadyToInstall -> {
                binding.panelUpdateChecking.visibility = View.GONE
                binding.btnCheckUpdate.isEnabled = true
                dismissUpdateDialog()
                startActivity(AppUpdateManager.buildInstallApkIntent(this, state.apkFile))
            }
            is UpdateUiState.Error -> {
                binding.panelUpdateChecking.visibility = View.GONE
                binding.tvUpdateStatus.visibility = View.VISIBLE
                binding.tvUpdateStatus.setTextColor(ContextCompat.getColor(this, R.color.status_error_text))
                binding.tvUpdateStatus.text = state.message
                binding.btnCheckUpdate.isEnabled = true
                binding.btnCheckUpdate.text = getString(R.string.btn_retry_update)
                if (updateDialog?.isShowing == true || state.failedRelease != null) {
                    showOrUpdateAppDialog(state)
                }
            }
        }
    }

    private fun showOrUpdateAppDialog(state: UpdateUiState) {
        if (isFinishing || isDestroyed) return

        val dlgBinding = updateDialogBinding ?: DialogAppUpdateBinding.inflate(layoutInflater).also { b ->
            updateDialogBinding = b
            val dialog = AlertDialog.Builder(this)
                .setView(b.root)
                .setCancelable(true)
                .create()
            dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            dialog.setOnCancelListener {
                AppUpdateManager.cancelDownload()
                AppUpdateManager.dismissToIdleOrAvailable()
            }
            dialog.setOnDismissListener {
                updateDialog = null
                updateDialogBinding = null
            }
            updateDialog = dialog
            dialog.show()
        }

        val currentTag = SemVerComparator.formatDisplayTag(AppUpdateManager.currentAppVersion(this).versionName)
        when (state) {
            is UpdateUiState.Available -> {
                val rel = state.release
                val sizeNote = if (rel.apkSizeBytes > 0L) {
                    " | Ukuran: ${AppUpdateManager.formatBytesLabel(rel.apkSizeBytes)}"
                } else {
                    ""
                }
                dlgBinding.tvDialogTitle.text = getString(R.string.dialog_update_title)
                dlgBinding.tvDialogVersions.text =
                    "Saat ini: $currentTag -> Terbaru: ${SemVerComparator.formatDisplayTag(rel.tagName)}$sizeNote"
                dlgBinding.scrollDialogChangelog.visibility = View.VISIBLE
                dlgBinding.tvDialogChangelog.text = rel.changelog
                dlgBinding.panelDialogDownload.visibility = View.GONE
                dlgBinding.tvDialogMessage.visibility = View.GONE

                dlgBinding.btnDialogPrimary.visibility = View.VISIBLE
                dlgBinding.btnDialogPrimary.isEnabled = true
                dlgBinding.btnDialogPrimary.text = getString(R.string.btn_update_download_install)
                dlgBinding.btnDialogPrimary.setOnClickListener {
                    AppUpdateManager.startDownloadAndInstall(this, rel)
                }

                dlgBinding.btnDialogSecondary.text = getString(R.string.btn_update_later)
                dlgBinding.btnDialogSecondary.setOnClickListener {
                    dismissedReleaseTag = rel.tagName
                    dismissUpdateDialog()
                }
            }
            is UpdateUiState.Downloading -> {
                val rel = state.release
                dlgBinding.tvDialogTitle.text = "Mengunduh ${SemVerComparator.formatDisplayTag(rel.tagName)}"
                dlgBinding.tvDialogVersions.text = rel.apkFileName
                dlgBinding.scrollDialogChangelog.visibility = View.GONE
                dlgBinding.panelDialogDownload.visibility = View.VISIBLE
                dlgBinding.tvDialogMessage.visibility = View.GONE

                if (state.percent >= 0) {
                    dlgBinding.progressApkDownload.isIndeterminate = false
                    dlgBinding.progressApkDownload.progress = state.percent
                    dlgBinding.tvDownloadPercent.text = "${state.percent}%"
                } else {
                    dlgBinding.progressApkDownload.isIndeterminate = true
                    dlgBinding.tvDownloadPercent.text = "Mengunduh..."
                }
                val totalLabel = if (state.totalBytes > 0L) {
                    " / ${AppUpdateManager.formatBytesLabel(state.totalBytes)}"
                } else {
                    " terunduh"
                }
                dlgBinding.tvDownloadBytes.text =
                    "${AppUpdateManager.formatBytesLabel(state.downloadedBytes)}$totalLabel"

                dlgBinding.btnDialogPrimary.visibility = View.GONE
                dlgBinding.btnDialogSecondary.text = getString(R.string.btn_update_cancel)
                dlgBinding.btnDialogSecondary.setOnClickListener {
                    AppUpdateManager.cancelDownload()
                    dismissUpdateDialog()
                }
            }
            is UpdateUiState.PermissionRequired -> {
                pendingInstallApk = state.apkFile
                dlgBinding.tvDialogTitle.text = "Izin Pemasangan Diperlukan"
                dlgBinding.tvDialogVersions.text =
                    "Versi siap dipasang: ${SemVerComparator.formatDisplayTag(state.release.tagName)}"
                dlgBinding.scrollDialogChangelog.visibility = View.GONE
                dlgBinding.panelDialogDownload.visibility = View.GONE
                dlgBinding.tvDialogMessage.visibility = View.VISIBLE
                dlgBinding.tvDialogMessage.setTextColor(ContextCompat.getColor(this, R.color.status_syncing))
                dlgBinding.tvDialogMessage.text =
                    "Aktifkan izin \"Pasang aplikasi yang tidak dikenal\" untuk DetikWar di halaman pengaturan berikutnya agar pemasangan APK dapat dilanjutkan."

                dlgBinding.btnDialogPrimary.visibility = View.VISIBLE
                dlgBinding.btnDialogPrimary.isEnabled = true
                dlgBinding.btnDialogPrimary.text = getString(R.string.btn_update_open_permission)
                dlgBinding.btnDialogPrimary.setOnClickListener {
                    installPermissionLauncher.launch(AppUpdateManager.buildInstallPermissionIntent(this))
                }

                dlgBinding.btnDialogSecondary.text = getString(R.string.btn_update_later)
                dlgBinding.btnDialogSecondary.setOnClickListener {
                    dismissUpdateDialog()
                }
            }
            is UpdateUiState.Error -> {
                dlgBinding.tvDialogTitle.text = "Pembaruan Gagal"
                dlgBinding.tvDialogVersions.text = "Versi terpasang: $currentTag"
                dlgBinding.scrollDialogChangelog.visibility = View.GONE
                dlgBinding.panelDialogDownload.visibility = View.GONE
                dlgBinding.tvDialogMessage.visibility = View.VISIBLE
                dlgBinding.tvDialogMessage.setTextColor(ContextCompat.getColor(this, R.color.status_error_text))
                dlgBinding.tvDialogMessage.text = state.message

                dlgBinding.btnDialogPrimary.visibility = View.VISIBLE
                dlgBinding.btnDialogPrimary.isEnabled = true
                dlgBinding.btnDialogPrimary.text = getString(R.string.btn_retry_update)
                dlgBinding.btnDialogPrimary.setOnClickListener {
                    val rel: GitHubReleaseInfo? = state.failedRelease
                    if (rel != null) {
                        AppUpdateManager.startDownloadAndInstall(this, rel)
                    } else {
                        AppUpdateManager.checkManually(this)
                    }
                }

                dlgBinding.btnDialogSecondary.text = getString(R.string.btn_update_close)
                dlgBinding.btnDialogSecondary.setOnClickListener {
                    AppUpdateManager.dismissToIdleOrAvailable()
                    dismissUpdateDialog()
                }
            }
            else -> Unit
        }
    }

    private fun dismissUpdateDialog() {
        updateDialog?.dismiss()
        updateDialog = null
        updateDialogBinding = null
    }

    private fun bindSettingsToControls(settings: ClockSettings) {
        isBindingControls = true
        try {
            val serverIndex = NtpSyncClient.DEFAULT_SERVERS.indexOf(settings.ntpHost).coerceAtLeast(0)
            if (binding.spinnerNtpServer.selectedItemPosition != serverIndex) {
                binding.spinnerNtpServer.setSelection(serverIndex)
            }

            val targetCheckId = if (settings.targetMode == TargetMode.SPECIFIC_TIME) {
                R.id.rbSpecificTime
            } else {
                R.id.rbEveryMinute
            }
            if (binding.rgTargetMode.checkedRadioButtonId != targetCheckId) {
                binding.rgTargetMode.check(targetCheckId)
            }
            binding.panelSpecificTarget.visibility =
                if (settings.targetMode == TargetMode.SPECIFIC_TIME) View.VISIBLE else View.GONE

            val targetKey = "${settings.targetHour}:${settings.targetMinute}:${settings.targetSecond}"
            if (targetKey != lastBoundTargetKey) {
                lastBoundTargetKey = targetKey
                val hText = String.format(Locale.US, "%02d", settings.targetHour)
                val mText = String.format(Locale.US, "%02d", settings.targetMinute)
                val sText = String.format(Locale.US, "%02d", settings.targetSecond)
                if (binding.etTargetHour.text.toString() != hText) binding.etTargetHour.setText(hText)
                if (binding.etTargetMinute.text.toString() != mText) binding.etTargetMinute.setText(mText)
                if (binding.etTargetSecond.text.toString() != sText) binding.etTargetSecond.setText(sText)
            }
            lastCountdownTextSecond = -1L

            if (settings.customMarkersRaw != lastBoundMarkersRaw) {
                lastBoundMarkersRaw = settings.customMarkersRaw
                if (binding.etCustomMarkers.text.toString() != settings.customMarkersRaw) {
                    binding.etCustomMarkers.setText(settings.customMarkersRaw)
                }
            }

            val (_, windowMs) = ClockTimelineMath.parseOrDefaultMarkers(settings.customMarkersRaw)
            val windowSecLabel = String.format(Locale.US, "%.1f", windowMs / 1000f)
            binding.btnTestSweep.text = "Uji Animasi ($windowSecLabel Detik)"

            val compProgress = ((settings.leadCompensationMs / 25L).toInt() + 12).coerceIn(0, 24)
            if (binding.seekLeadCompensation.progress != compProgress) {
                binding.seekLeadCompensation.progress = compProgress
            }
            val sign = if (settings.leadCompensationMs > 0L) "+" else ""
            binding.labelLeadCompensation.text =
                "Kompensasi refleks target: $sign${settings.leadCompensationMs} ms"

            val widthProgress = (settings.overlayWidthDp - ClockSettings.MIN_OVERLAY_WIDTH_DP)
                .coerceIn(0, ClockSettings.MAX_OVERLAY_WIDTH_DP - ClockSettings.MIN_OVERLAY_WIDTH_DP)
            if (binding.seekOverlayWidth.progress != widthProgress) {
                binding.seekOverlayWidth.progress = widthProgress
            }
            binding.labelOverlayWidth.text =
                "Ukuran overlay (lebar & tinggi proporsional): ${settings.overlayWidthDp} dp"
            updatePreviewClockWidth(settings.overlayWidthDp)

            val opacityProgress = (settings.overlayOpacityPercent - ClockSettings.MIN_OPACITY_PERCENT)
                .coerceIn(0, ClockSettings.MAX_OPACITY_PERCENT - ClockSettings.MIN_OPACITY_PERCENT)
            if (binding.seekOpacity.progress != opacityProgress) {
                binding.seekOpacity.progress = opacityProgress
            }
            binding.labelOpacity.text =
                "Opasitas latar overlay: ${settings.overlayOpacityPercent}% (min 75%)"

            if (binding.switchBlinkAlert.isChecked != settings.blinkAlertEnabled) {
                binding.switchBlinkAlert.isChecked = settings.blinkAlertEnabled
            }

            if (binding.switchClickThrough.isChecked != settings.isClickThrough) {
                binding.switchClickThrough.isChecked = settings.isClickThrough
            }
        } finally {
            isBindingControls = false
        }
    }

    private fun updatePreviewClockWidth(widthDp: Int) {
        if (lastPreviewWidthDp == widthDp) return
        lastPreviewWidthDp = widthDp
        binding.previewStageContainer.post {
            val density = resources.displayMetrics.density
            val availablePx = (binding.previewStageContainer.width -
                binding.previewStageContainer.paddingLeft -
                binding.previewStageContainer.paddingRight).coerceAtLeast(1)
            val desiredPx = (widthDp * density).roundToInt().coerceAtMost(availablePx)
            val lp = binding.previewClockView.layoutParams
            if (lp.width != desiredPx) {
                lp.width = desiredPx
                binding.previewClockView.layoutParams = lp
            }
        }
    }

    private fun bindSyncState(snap: com.detikwar.floatingclock.clock.ClockSyncSnapshot) {
        when (snap.phase) {
            SyncPhase.IDLE -> {
                binding.tvSyncStatus.text = "Menunggu sinkronisasi NTP..."
                binding.tvSyncStatus.setTextColor(ContextCompat.getColor(this, R.color.status_syncing))
                binding.btnResync.isEnabled = true
                binding.btnResync.text = getString(R.string.btn_resync)
            }
            SyncPhase.SYNCING -> {
                binding.tvSyncStatus.text = "Menyinkronkan waktu ke ${settingsRepo.current.ntpHost}..."
                binding.tvSyncStatus.setTextColor(ContextCompat.getColor(this, R.color.status_syncing))
                binding.btnResync.isEnabled = false
                binding.btnResync.text = getString(R.string.btn_resyncing)
            }
            SyncPhase.SYNCED -> {
                binding.tvSyncStatus.text =
                    "Tersinkron ke ${snap.activeServerHost} (${snap.sampleCount} sampel)"
                binding.tvSyncStatus.setTextColor(ContextCompat.getColor(this, R.color.status_synced))
                binding.btnResync.isEnabled = true
                binding.btnResync.text = getString(R.string.btn_resync)
            }
            SyncPhase.ERROR -> {
                binding.tvSyncStatus.text =
                    "Sinkronisasi gagal (${snap.errorMessage}). Periksa internet atau ganti server."
                binding.tvSyncStatus.setTextColor(ContextCompat.getColor(this, R.color.status_error_text))
                binding.btnResync.isEnabled = true
                binding.btnResync.text = getString(R.string.btn_resync)
            }
        }

        if (snap.baseMonoNs > 0L) {
            val rttRounded = snap.rttMs.roundToInt().coerceAtLeast(1)
            binding.tvPingValue.text = if (snap.dispersionMs > 0.05) {
                String.format(Locale.US, "%d ms (±%.1f ms)", rttRounded, snap.dispersionMs)
            } else {
                "$rttRounded ms"
            }
            val liveOffset = PrecisionClock.liveDeviceOffsetMs() ?: snap.deviceOffsetMs
            val offsetRounded = liveOffset.roundToInt()
            binding.tvDeviceOffset.text = when {
                abs(offsetRounded) <= 3 -> "Selaras (±${abs(offsetRounded)} ms)"
                offsetRounded > 0 -> "HP lambat +$offsetRounded ms"
                else -> "HP cepat $offsetRounded ms"
            }
        } else {
            binding.tvPingValue.text = "-- ms"
            binding.tvDeviceOffset.text = "--"
        }
    }

    private fun updateOverlayActionState() {
        val hasOverlayPerm = Settings.canDrawOverlays(this)
        val isRunning = OverlayServiceState.isRunning.value
        val isHidden = OverlayServiceState.isHidden.value

        binding.tvPermissionNotice.visibility = if (hasOverlayPerm) View.GONE else View.VISIBLE
        binding.tvOverlayActiveBadge.visibility = if (isRunning) View.VISIBLE else View.GONE
        binding.tvOverlayActiveBadge.text = if (isHidden) {
            getString(R.string.badge_overlay_hidden)
        } else {
            getString(R.string.badge_overlay_active)
        }
        binding.tvOverlayActiveBadge.setTextColor(
            ContextCompat.getColor(
                this,
                if (isHidden) R.color.status_syncing else R.color.status_synced
            )
        )

        binding.btnToggleOverlay.text = when {
            !hasOverlayPerm -> getString(R.string.btn_grant_overlay)
            isRunning -> getString(R.string.btn_stop_overlay)
            else -> getString(R.string.btn_start_overlay)
        }

        binding.btnToggleVisibility.visibility = if (hasOverlayPerm && isRunning) View.VISIBLE else View.GONE
        binding.btnToggleVisibility.text = if (isHidden) {
            getString(R.string.btn_show_overlay)
        } else {
            getString(R.string.btn_hide_overlay)
        }
    }

    private fun startOverlayWithNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        FloatingClockService.start(this)
    }

    private fun startForegroundAutoResync() {
        foregroundResyncJob?.cancel()
        foregroundResyncJob = uiScope.launch {
            while (isActive) {
                delay(FOREGROUND_RESYNC_MS)
                // Overlay service runs its own resync loop; only resync here when service is inactive.
                if (!OverlayServiceState.isRunning.value) {
                    triggerNtpSync()
                }
            }
        }
    }

    private fun triggerNtpSync() {
        if (syncJob?.isActive == true) return
        syncJob = uiScope.launch {
            PrecisionClock.markSyncing()
            val result = NtpSyncClient.syncWithFallback(settingsRepo.current.ntpHost)
            PrecisionClock.applySyncResult(result)
        }
    }

    private fun applyTargetInputs() {
        val hour = binding.etTargetHour.text.toString().trim().toIntOrNull()
        val minute = binding.etTargetMinute.text.toString().trim().toIntOrNull()
        val second = binding.etTargetSecond.text.toString().trim().toIntOrNull()

        if (hour == null || hour !in 0..23 ||
            minute == null || minute !in 0..59 ||
            second == null || second !in 0..59
        ) {
            binding.tvTargetError.text =
                "Isi waktu target yang valid: Jam 00-23, Menit 00-59, Detik 00-59."
            binding.tvTargetError.visibility = View.VISIBLE
            return
        }

        binding.tvTargetError.visibility = View.GONE
        settingsRepo.update {
            it.copy(
                targetMode = TargetMode.SPECIFIC_TIME,
                targetHour = hour,
                targetMinute = minute,
                targetSecond = second
            )
        }
    }

    private fun applyCustomMarkersInput() {
        val raw = binding.etCustomMarkers.text.toString()
        when (val result = ClockTimelineMath.parseCustomMarkers(raw)) {
            is MarkerParseResult.Invalid -> {
                binding.tvMarkersError.text = result.message
                binding.tvMarkersError.visibility = View.VISIBLE
            }
            is MarkerParseResult.Valid -> {
                binding.tvMarkersError.visibility = View.GONE
                settingsRepo.update { it.copy(customMarkersRaw = result.normalizedText) }
            }
        }
    }

    private fun updateTargetRemainingLabel(settings: ClockSettings) {
        if (settings.targetMode != TargetMode.SPECIFIC_TIME) return
        val utcMs = PrecisionClock.currentUtcMillis()
        val tzMs = PrecisionClock.cachedTimeZoneOffsetMs(utcMs)
        val (_, windowMs) = ClockTimelineMath.parseOrDefaultMarkers(settings.customMarkersRaw)
        val state = ClockTimelineMath.computeTimelineState(
            utcMillis = utcMs,
            timeZoneOffsetMs = tzMs,
            targetMode = settings.targetMode,
            targetTimeOfDayMs = settings.targetTimeOfDayMs,
            windowMs = windowMs,
            leadCompensationMs = settings.leadCompensationMs
        )
        val remSec = (state.remainingToTargetMs + 999L) / 1000L
        if (remSec == lastCountdownTextSecond) return
        lastCountdownTextSecond = remSec

        val h = remSec / 3600L
        val m = (remSec % 3600L) / 60L
        val s = remSec % 60L
        binding.tvTargetRemaining.text = String.format(
            Locale.US,
            "Menuju target %02d:%02d:%02d: %02d:%02d:%02d lagi",
            settings.targetHour,
            settings.targetMinute,
            settings.targetSecond,
            h,
            m,
            s
        )
    }

    companion object {
        private const val FOREGROUND_RESYNC_MS = 30_000L
    }
}
