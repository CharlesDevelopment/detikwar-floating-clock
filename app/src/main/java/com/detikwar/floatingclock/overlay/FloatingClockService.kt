package com.detikwar.floatingclock.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.service.quicksettings.TileService
import android.view.Choreographer
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.ImageView
import androidx.appcompat.widget.AppCompatImageButton
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.detikwar.floatingclock.MainActivity
import com.detikwar.floatingclock.R
import com.detikwar.floatingclock.clock.PrecisionClock
import com.detikwar.floatingclock.clock.TargetMode
import com.detikwar.floatingclock.data.ClockSettings
import com.detikwar.floatingclock.data.SettingsRepository
import com.detikwar.floatingclock.ntp.NtpSyncClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

class FloatingClockService : Service() {

    private lateinit var windowManager: WindowManager
    private lateinit var settingsRepo: SettingsRepository
    private var overlayView: OverlayClockView? = null
    private var layoutParams: WindowManager.LayoutParams? = null

    private var unlockHandleView: UnlockOverlayButton? = null
    private var unlockLayoutParams: WindowManager.LayoutParams? = null

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val choreographer: Choreographer by lazy { Choreographer.getInstance() }
    private var isLoopRunning = false
    private var isOverlayHidden = false
    private var settingsCollectorStarted = false
    private var syncLoopJob: Job? = null

    private var appliedWidthDp = -1
    private var appliedClickThrough: Boolean? = null

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!isLoopRunning || isOverlayHidden) return
            overlayView?.let { view ->
                val settings = settingsRepo.current
                view.applySettings(settings)
                view.renderFrame(settings)
            }
            choreographer.postFrameCallback(this)
        }
    }

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        settingsRepo = SettingsRepository.getInstance(this)
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_TOGGLE_VISIBILITY -> {
                setOverlayHidden(!isOverlayHidden)
                return START_STICKY
            }
            ACTION_TOGGLE_CLICK_THROUGH -> {
                setClickThrough(!settingsRepo.current.isClickThrough)
            }
            ACTION_SYNC_SETTINGS -> {
                settingsRepo.reload()
                requestQuickTileRefresh()
            }
            ACTION_RESYNC_NOW -> {
                triggerImmediateResync()
            }
        }

        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return START_NOT_STICKY
        }

        startForegroundCompat()
        ensureOverlayAttached()
        applyWindowSettings(settingsRepo.current)
        observeSettingsChanges()
        if (!isOverlayHidden) {
            startFrameLoop()
        }
        startPeriodicNtpSync()
        OverlayServiceState.setRunning(true)
        OverlayServiceState.setHidden(isOverlayHidden)
        return START_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        clampOverlayInsideScreen()
    }

    override fun onDestroy() {
        stopFrameLoop()
        serviceScope.cancel()
        detachUnlockHandle()
        overlayView?.let { view ->
            if (view.isAttachedToWindow) {
                windowManager.removeViewImmediate(view)
            }
        }
        overlayView = null
        OverlayServiceState.setRunning(false)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun setClickThrough(enabled: Boolean) {
        if (settingsRepo.current.isClickThrough != enabled) {
            settingsRepo.update { it.copy(isClickThrough = enabled) }
        }
        applyWindowSettings(settingsRepo.current)
        requestQuickTileRefresh()
        refreshNotification()
    }

    private fun setOverlayHidden(hidden: Boolean) {
        isOverlayHidden = hidden
        OverlayServiceState.setHidden(hidden)
        val view = overlayView
        val params = layoutParams
        if (view != null && params != null) {
            if (hidden) {
                stopFrameLoop()
                detachUnlockHandle()
                view.visibility = View.GONE
                params.flags = buildWindowFlags(clickThrough = true)
                if (view.isAttachedToWindow) {
                    windowManager.updateViewLayout(view, params)
                }
            } else {
                val settings = settingsRepo.current
                params.flags = buildWindowFlags(settings.isClickThrough)
                view.applySettings(settings)
                view.renderFrame(settings)
                view.visibility = View.VISIBLE
                if (view.isAttachedToWindow) {
                    windowManager.updateViewLayout(view, params)
                    view.post {
                        clampOverlayInsideScreen()
                        syncUnlockHandleWindow(settingsRepo.current)
                    }
                }
                startFrameLoop()
            }
        }
        refreshNotification()
    }

    private fun observeSettingsChanges() {
        if (settingsCollectorStarted) return
        settingsCollectorStarted = true
        serviceScope.launch {
            settingsRepo.settings.collectLatest { settings ->
                applyWindowSettings(settings)
            }
        }
    }

    private fun applyWindowSettings(settings: ClockSettings) {
        val view = overlayView ?: return
        val params = layoutParams ?: return
        var layoutChanged = false

        val clampedWidthDp = settings.overlayWidthDp.coerceAtMost(maxScreenWidthDp())
        if (appliedWidthDp != clampedWidthDp) {
            appliedWidthDp = clampedWidthDp
            params.width = dpToPx(clampedWidthDp)
            layoutChanged = true
        }

        if (appliedClickThrough != settings.isClickThrough) {
            appliedClickThrough = settings.isClickThrough
            params.flags = buildWindowFlags(isOverlayHidden || settings.isClickThrough)
            layoutChanged = true
            requestQuickTileRefresh()
            refreshNotification()
        }

        val resolvedSettings = settings.copy(overlayWidthDp = clampedWidthDp)
        view.applySettings(resolvedSettings)
        if (!resolvedSettings.isClickThrough || isOverlayHidden) {
            detachUnlockHandle()
        }
        if (layoutChanged && view.isAttachedToWindow) {
            windowManager.updateViewLayout(view, params)
            if (!isOverlayHidden) {
                view.post {
                    clampOverlayInsideScreen()
                    syncUnlockHandleWindow(settingsRepo.current)
                }
            }
        } else {
            syncUnlockHandleWindow(resolvedSettings)
        }
    }

    private fun buildWindowFlags(clickThrough: Boolean): Int {
        val base = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        return if (clickThrough) {
            base or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        } else {
            base
        }
    }

    private fun startForegroundCompat() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun ensureOverlayAttached() {
        if (overlayView != null) return

        val settings = settingsRepo.current
        val widthDp = settings.overlayWidthDp.coerceAtMost(maxScreenWidthDp())
        appliedWidthDp = widthDp
        appliedClickThrough = settings.isClickThrough

        val params = WindowManager.LayoutParams(
            dpToPx(widthDp),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            buildWindowFlags(isOverlayHidden || settings.isClickThrough),
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = settings.overlayX
            y = settings.overlayY
        }

        val view = OverlayClockView(this).apply {
            setInteractiveChromeEnabled(true)
            applySettings(settings.copy(overlayWidthDp = widthDp))
            setOnHideClickListener { setOverlayHidden(true) }
            setOnLockClickListener { setClickThrough(true) }
            setOnCloseClickListener { stopSelf() }
            setOnTouchListener(createDragAndPinchListener(this, params))
            resizeHandleView.setOnTouchListener(createResizeTouchListener(this, params))
        }

        layoutParams = params
        overlayView = view
        windowManager.addView(view, params)
        view.post {
            clampOverlayInsideScreen()
            syncUnlockHandleWindow(settingsRepo.current)
        }
    }

    // Separate touchable floating window lets user tap Unlock while main clock remains FLAG_NOT_TOUCHABLE.
    private fun syncUnlockHandleWindow(settings: ClockSettings) {
        val clockView = overlayView ?: return
        val clockParams = layoutParams ?: return
        val shouldShowUnlock = settings.isClickThrough && !isOverlayHidden && clockView.isAttachedToWindow

        if (!shouldShowUnlock) {
            detachUnlockHandle()
            return
        }

        val btnSize = clockView.unlockButtonSizePx()
        val overlayWidthPx = clockView.width.takeIf { it > 0 } ?: clockParams.width
        val (xOff, yOff) = clockView.unlockDockOffsetPx(overlayWidthPx)
        val screenBounds = currentScreenBounds()
        val targetX = (clockParams.x + xOff).coerceIn(0, (screenBounds.width() - btnSize).coerceAtLeast(0))
        val targetY = (clockParams.y + yOff).coerceIn(0, (screenBounds.height() - btnSize).coerceAtLeast(0))

        val existingView = unlockHandleView
        val existingParams = unlockLayoutParams
        if (existingView != null && existingParams != null && existingView.isAttachedToWindow) {
            if (existingParams.x != targetX ||
                existingParams.y != targetY ||
                existingParams.width != btnSize ||
                existingParams.height != btnSize
            ) {
                existingParams.x = targetX
                existingParams.y = targetY
                existingParams.width = btnSize
                existingParams.height = btnSize
                val pad = (btnSize * 0.18f).roundToInt().coerceAtLeast(4)
                existingView.setPadding(pad, pad, pad, pad)
                windowManager.updateViewLayout(existingView, existingParams)
            }
            return
        }

        val handleParams = WindowManager.LayoutParams(
            btnSize,
            btnSize,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = targetX
            y = targetY
        }

        val handleView = UnlockOverlayButton(this).apply {
            setImageResource(R.drawable.ic_lock_open)
            setBackgroundResource(R.drawable.bg_overlay_unlock_btn)
            contentDescription = "Buka kunci overlay"
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            val pad = (btnSize * 0.18f).roundToInt().coerceAtLeast(4)
            setPadding(pad, pad, pad, pad)
            setOnClickListener { setClickThrough(false) }
        }

        unlockLayoutParams = handleParams
        unlockHandleView = handleView
        windowManager.addView(handleView, handleParams)
    }

    private fun detachUnlockHandle() {
        unlockHandleView?.let { view ->
            if (view.isAttachedToWindow) {
                windowManager.removeViewImmediate(view)
            }
        }
        unlockHandleView = null
        unlockLayoutParams = null
    }

    class UnlockOverlayButton(context: Context) : AppCompatImageButton(context) {
        override fun performClick(): Boolean {
            super.performClick()
            return true
        }
    }

    private fun createDragAndPinchListener(
        overlay: OverlayClockView,
        params: WindowManager.LayoutParams
    ): View.OnTouchListener {
        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        var wasPinching = false
        var pinchStartWidthDp = ClockSettings.DEFAULT_OVERLAY_WIDTH_DP
        var pinchScaleAccum = 1f
        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop

        val scaleDetector = ScaleGestureDetector(
            this,
            object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                    wasPinching = true
                    pinchStartWidthDp = appliedWidthDp.coerceAtLeast(ClockSettings.MIN_OVERLAY_WIDTH_DP)
                    pinchScaleAccum = 1f
                    return true
                }

                override fun onScale(detector: ScaleGestureDetector): Boolean {
                    pinchScaleAccum *= detector.scaleFactor
                    val nextWidthDp = (pinchStartWidthDp * pinchScaleAccum).roundToInt().coerceIn(
                        ClockSettings.MIN_OVERLAY_WIDTH_DP,
                        maxScreenWidthDp()
                    )
                    if (nextWidthDp != appliedWidthDp) {
                        appliedWidthDp = nextWidthDp
                        params.width = dpToPx(nextWidthDp)
                        val updated = settingsRepo.current.copy(overlayWidthDp = nextWidthDp)
                        overlay.applySettings(updated)
                        windowManager.updateViewLayout(overlay, params)
                    }
                    return true
                }

                override fun onScaleEnd(detector: ScaleGestureDetector) {
                    settingsRepo.saveOverlayWidthDp(appliedWidthDp)
                    clampOverlayInsideScreen()
                }
            }
        )

        return View.OnTouchListener { view, event ->
            if (settingsRepo.current.isClickThrough || isOverlayHidden) {
                return@OnTouchListener false
            }

            scaleDetector.onTouchEvent(event)
            if (event.pointerCount > 1 || scaleDetector.isInProgress) {
                wasPinching = true
                return@OnTouchListener true
            }

            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    wasPinching = false
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (wasPinching) return@OnTouchListener true
                    val dx = (event.rawX - initialTouchX).roundToInt()
                    val dy = (event.rawY - initialTouchY).roundToInt()
                    val (clampedX, clampedY) = clampCoordinates(initialX + dx, initialY + dy, view.width, view.height)
                    params.x = clampedX
                    params.y = clampedY
                    windowManager.updateViewLayout(view, params)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (wasPinching) {
                        wasPinching = false
                        return@OnTouchListener true
                    }
                    settingsRepo.saveOverlayPosition(params.x, params.y)
                    if (abs(event.rawX - initialTouchX) < touchSlop &&
                        abs(event.rawY - initialTouchY) < touchSlop
                    ) {
                        view.performClick()
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    wasPinching = false
                    settingsRepo.saveOverlayPosition(params.x, params.y)
                    true
                }
                else -> false
            }
        }
    }

    private fun createResizeTouchListener(
        overlay: OverlayClockView,
        params: WindowManager.LayoutParams
    ): View.OnTouchListener {
        var startWidthDp = ClockSettings.DEFAULT_OVERLAY_WIDTH_DP
        var startWidthPx = 1f
        var startHeightPx = 1f
        var startRawX = 0f
        var startRawY = 0f

        return View.OnTouchListener { handle, event ->
            if (settingsRepo.current.isClickThrough || isOverlayHidden) {
                return@OnTouchListener false
            }
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startWidthDp = settingsRepo.current.overlayWidthDp
                    startWidthPx = overlay.width.coerceAtLeast(dpToPx(startWidthDp)).toFloat()
                    startHeightPx = overlay.height.coerceAtLeast(1).toFloat()
                    startRawX = event.rawX
                    startRawY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - startRawX
                    val dy = event.rawY - startRawY
                    // Follow whichever axis moves proportionally further so horizontal, vertical, and diagonal drags scale 2D smoothly.
                    val rx = ((startWidthPx + dx) / startWidthPx).coerceAtLeast(0.4f)
                    val ry = ((startHeightPx + dy) / startHeightPx).coerceAtLeast(0.4f)
                    val scaleFactor = if (abs(rx - 1f) >= abs(ry - 1f)) rx else ry
                    val nextWidthDp = (startWidthDp * scaleFactor).roundToInt().coerceIn(
                        ClockSettings.MIN_OVERLAY_WIDTH_DP,
                        maxScreenWidthDp()
                    )
                    if (nextWidthDp != appliedWidthDp) {
                        appliedWidthDp = nextWidthDp
                        params.width = dpToPx(nextWidthDp)
                        val updatedSettings = settingsRepo.current.copy(overlayWidthDp = nextWidthDp)
                        overlay.applySettings(updatedSettings)
                        windowManager.updateViewLayout(overlay, params)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    settingsRepo.saveOverlayWidthDp(appliedWidthDp)
                    clampOverlayInsideScreen()
                    handle.performClick()
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    settingsRepo.saveOverlayWidthDp(appliedWidthDp)
                    clampOverlayInsideScreen()
                    true
                }
                else -> false
            }
        }
    }

    private fun currentScreenBounds(): android.graphics.Rect {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            windowManager.currentWindowMetrics.bounds
        } else {
            val dm = resources.displayMetrics
            android.graphics.Rect(0, 0, dm.widthPixels, dm.heightPixels)
        }
    }

    private fun maxScreenWidthDp(): Int {
        val screenDp = (currentScreenBounds().width() / resources.displayMetrics.density).toInt() - 12
        return screenDp.coerceIn(ClockSettings.MIN_OVERLAY_WIDTH_DP, ClockSettings.MAX_OVERLAY_WIDTH_DP)
    }

    private fun clampOverlayInsideScreen() {
        val view = overlayView ?: return
        val params = layoutParams ?: return
        val (cx, cy) = clampCoordinates(params.x, params.y, view.width, view.height)
        if (cx != params.x || cy != params.y) {
            params.x = cx
            params.y = cy
            windowManager.updateViewLayout(view, params)
            settingsRepo.saveOverlayPosition(cx, cy)
        }
        syncUnlockHandleWindow(settingsRepo.current)
    }

    private fun clampCoordinates(x: Int, y: Int, viewWidth: Int, viewHeight: Int): Pair<Int, Int> {
        val screenBounds = currentScreenBounds()
        val maxX = (screenBounds.width() - viewWidth).coerceAtLeast(0)
        val maxY = (screenBounds.height() - viewHeight).coerceAtLeast(0)
        return x.coerceIn(0, maxX) to y.coerceIn(0, maxY)
    }

    private fun dpToPx(dp: Int): Int {
        return (dp * resources.displayMetrics.density).roundToInt()
    }

    private fun startFrameLoop() {
        if (isLoopRunning || isOverlayHidden) return
        isLoopRunning = true
        choreographer.postFrameCallback(frameCallback)
    }

    private fun stopFrameLoop() {
        isLoopRunning = false
        choreographer.removeFrameCallback(frameCallback)
    }

    private fun startPeriodicNtpSync() {
        if (syncLoopJob?.isActive == true) return
        syncLoopJob = serviceScope.launch {
            while (isActive) {
                executeSyncOnce()
                delay(RESYNC_INTERVAL_MS)
            }
        }
    }

    private fun triggerImmediateResync() {
        serviceScope.launch {
            executeSyncOnce()
        }
    }

    private suspend fun executeSyncOnce() {
        PrecisionClock.markSyncing()
        val result = NtpSyncClient.syncWithFallback(settingsRepo.current.ntpHost)
        PrecisionClock.applySyncResult(result)
        refreshNotification()
    }

    private fun refreshNotification() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification())
    }

    private fun requestQuickTileRefresh() {
        runCatching {
            TileService.requestListeningState(
                this,
                ComponentName(this, ClickThroughTileService::class.java)
            )
        }
    }

    private fun ensureNotificationChannel() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Jam Mengambang DetikWar",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Kontrol overlay, sembunyikan sementara, dan sinkronisasi NTP"
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val settings = settingsRepo.current
        val snap = PrecisionClock.syncState.value

        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            10,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val toggleVisIntent = Intent(this, FloatingClockService::class.java).apply {
            action = ACTION_TOGGLE_VISIBILITY
        }
        val toggleVisPending = PendingIntent.getService(
            this,
            13,
            toggleVisIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val visLabel = if (isOverlayHidden) "Show" else "Hide"

        val toggleClickIntent = Intent(this, FloatingClockService::class.java).apply {
            action = ACTION_TOGGLE_CLICK_THROUGH
        }
        val toggleClickPending = PendingIntent.getService(
            this,
            12,
            toggleClickIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val lockLabel = if (settings.isClickThrough) "Unlock" else "Lock"

        val stopIntent = Intent(this, FloatingClockService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            11,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val subStatus = when {
            isOverlayHidden -> "Tersembunyi"
            settings.isClickThrough -> "Terkunci"
            else -> "Tampil"
        }

        val title = when {
            isOverlayHidden -> "DetikWar · Disembunyikan"
            settings.isClickThrough -> "DetikWar · Click-Through Aktif"
            else -> "DetikWar · Overlay Aktif"
        }

        val pingLabel = PrecisionClock.pingDisplayText()
        val serverLabel = snap.activeServerHost.ifBlank { settings.ntpHost }
        val targetLabel = if (settings.targetMode == TargetMode.EVERY_MINUTE) {
            "Tiap :00"
        } else {
            String.format(
                Locale.US,
                "%02d:%02d:%02d",
                settings.targetHour,
                settings.targetMinute,
                settings.targetSecond
            )
        }
        val offsetLabel = PrecisionClock.liveDeviceOffsetMs()?.let { offsetMs ->
            val r = offsetMs.roundToInt()
            when {
                abs(r) <= 3 -> "Selaras"
                r > 0 -> "+${r}ms"
                else -> "${r}ms"
            }
        } ?: "--"

        val compactText = "Ping $pingLabel | $serverLabel | Target $targetLabel"
        val touchModeDetail = when {
            isOverlayHidden -> "Overlay disembunyikan sementara (NTP tetap sinkron)"
            settings.isClickThrough -> "Sentuhan jam tembus (tap ikon gembok terbuka atau Unlock)"
            else -> "Mode normal (bisa digeser, resize, Hide, Lock, atau Close)"
        }
        val bigText = buildString {
            append(touchModeDetail)
            append('\n')
            append("Server: ").append(serverLabel)
            append(" | Ping: ").append(pingLabel)
            append(" | Selisih HP: ").append(offsetLabel)
            append('\n')
            append("Target: ").append(targetLabel)
            append(" | Ukuran: ").append(settings.overlayWidthDp).append("dp")
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_clock)
            .setColor(ContextCompat.getColor(this, R.color.accent_crimson))
            .setSubText(subStatus)
            .setContentTitle(title)
            .setContentText(compactText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(bigText))
            .setContentIntent(openPending)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(0, visLabel, toggleVisPending)
            .addAction(0, lockLabel, toggleClickPending)
            .addAction(0, "Close", stopPending)
            .build()
    }

    companion object {
        const val ACTION_START = "com.detikwar.floatingclock.ACTION_START"
        const val ACTION_STOP = "com.detikwar.floatingclock.ACTION_STOP"
        const val ACTION_TOGGLE_VISIBILITY = "com.detikwar.floatingclock.ACTION_TOGGLE_VISIBILITY"
        const val ACTION_TOGGLE_CLICK_THROUGH = "com.detikwar.floatingclock.ACTION_TOGGLE_CLICK_THROUGH"
        const val ACTION_SYNC_SETTINGS = "com.detikwar.floatingclock.ACTION_SYNC_SETTINGS"
        const val ACTION_RESYNC_NOW = "com.detikwar.floatingclock.ACTION_RESYNC_NOW"
        private const val CHANNEL_ID = "detikwar_overlay_channel"
        private const val NOTIFICATION_ID = 4201
        private const val RESYNC_INTERVAL_MS = 30_000L

        fun start(context: Context) {
            val intent = Intent(context, FloatingClockService::class.java).apply {
                action = ACTION_START
            }
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, FloatingClockService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }

        fun toggleVisibility(context: Context) {
            if (!OverlayServiceState.isRunning.value) return
            val intent = Intent(context, FloatingClockService::class.java).apply {
                action = ACTION_TOGGLE_VISIBILITY
            }
            context.startService(intent)
        }

        fun syncSettingsIfRunning(context: Context) {
            if (!OverlayServiceState.isRunning.value) return
            val intent = Intent(context, FloatingClockService::class.java).apply {
                action = ACTION_SYNC_SETTINGS
            }
            context.startService(intent)
        }
    }
}
