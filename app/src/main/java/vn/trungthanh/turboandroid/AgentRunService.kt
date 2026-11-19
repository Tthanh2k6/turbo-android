package vn.trungthanh.turboandroid

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.Icon
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import kotlin.math.abs

class AgentRunService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var pollJob: Job? = null
    private var hideStoppedJob: Job? = null

    private var sseStream: SseSessionStream? = null
    private var watchedSessionId: String? = null
    private var watchedSessionSawRunningOnSse: Boolean = false

    private val runningSessionIds = LinkedHashSet<String>()
    private var lastRunningAtElapsed: Long = 0L

    private var assumedRunningSessionId: String? = null
    private var assumedRunningUntilElapsed: Long = 0L
    private var stopCooldownUntilElapsed: Long = 0L
    private var latestToolSummary: String = ""

    private var overlayRootView: FrameLayout? = null
    private var overlayPillView: TextView? = null
    private var overlayLayoutParams: WindowManager.LayoutParams? = null
    private var savedOverlayY: Int? = null

    private var isShowingStoppedFeedback: Boolean = false
    private var isStoppingInProgress: Boolean = false

    override fun onCreate() {
        super.onCreate()
        instance = this
        lastRunningAtElapsed = SystemClock.elapsedRealtime()
        ensureNotificationChannel()
        AgentNotificationCenter.acquireHolder("service", this)
        promoteToForeground()
        startPollingLoop()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        instance = this
        ensureNotificationChannel()
        AgentNotificationCenter.acquireHolder("service", this)
        promoteToForeground()

        when (intent?.action) {
            ACTION_STOP_ALL -> {
                triggerStopAllRunningSessions(fromOverlayTap = false)
            }

            else -> {
                val sessionId = intent?.getStringExtra(EXTRA_SESSION_ID)?.trim().orEmpty()
                val afterSeq = intent?.getIntExtra(EXTRA_AFTER_SEQ, 0) ?: 0
                val assumeRunning = intent?.getBooleanExtra(EXTRA_ASSUME_RUNNING, false) == true

                lastRunningAtElapsed = SystemClock.elapsedRealtime()

                if (assumeRunning && sessionId.isNotEmpty()) {
                    stopCooldownUntilElapsed = 0L
                    isShowingStoppedFeedback = false
                    hideStoppedJob?.cancel()
                    assumedRunningSessionId = sessionId
                    assumedRunningUntilElapsed = SystemClock.elapsedRealtime() + ASSUME_RUNNING_GRACE_MS
                    runningSessionIds.add(sessionId)
                    updateOverlayVisibility()
                    updateForegroundNotification()
                }

                if (sessionId.isNotEmpty() && (sessionId != watchedSessionId || sseStream == null)) {
                    connectSseForSession(sessionId, afterSeq)
                }

                serviceScope.launch {
                    pollSessionsOnce()
                }
            }
        }

        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        if (instance === this) {
            instance = null
        }
        AgentNotificationCenter.releaseHolder("service")
        hideStoppedJob?.cancel()
        pollJob?.cancel()
        sseStream?.stop()
        sseStream = null
        removeOverlayView()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun handleLocalSessionStopped(sessionId: String?) {
        val stoppedId = sessionId?.trim().orEmpty()
        if (stoppedId.isNotEmpty()) {
            runningSessionIds.remove(stoppedId)
            if (assumedRunningSessionId == stoppedId) {
                assumedRunningSessionId = null
                assumedRunningUntilElapsed = 0L
            }
        } else {
            runningSessionIds.clear()
            assumedRunningSessionId = null
            assumedRunningUntilElapsed = 0L
        }
        stopCooldownUntilElapsed = SystemClock.elapsedRealtime() + POST_STOP_COOLDOWN_MS
        if (runningSessionIds.isEmpty()) {
            latestToolSummary = ""
        }
        updateOverlayVisibility()
        updateForegroundNotification()
    }

    // ───────────────────────────── Foreground Notification ─────────────────────────────

    private fun ensureNotificationChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            CHANNEL_NAME,
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Theo dõi phiên agent đang chạy và hiển thị nút DỪNG nổi"
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val stopIntent = Intent(this, AgentRunService::class.java).apply {
            action = ACTION_STOP_ALL
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val isRunning = runningSessionIds.isNotEmpty()
        val contentText = when {
            isShowingStoppedFeedback -> "Đã dừng phiên chạy"
            isRunning && latestToolSummary.isNotBlank() -> "Đang chạy: $latestToolSummary"
            isRunning -> "Agent đang điều khiển thiết bị · Chạm Dừng để ngắt ngay"
            else -> "Đang theo dõi phiên chạy (tự tắt sau 60 giây nghỉ)"
        }

        val stopAction = Notification.Action.Builder(
            null as Icon?,
            "Dừng",
            stopPendingIntent,
        ).build()

        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(CHANNEL_NAME)
            .setContentText(contentText)
            .setContentIntent(contentPendingIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(stopAction)
            .build()
    }

    private fun promoteToForeground() {
        val notification = buildNotification()
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (_: Exception) {
        }
    }

    private fun updateForegroundNotification() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        try {
            nm.notify(NOTIFICATION_ID, buildNotification())
        } catch (_: Exception) {
        }
    }

    // ───────────────────────────── SSE + 2s Session Polling ─────────────────────────────

    private fun connectSseForSession(sessionId: String, initialAfterSeq: Int) {
        sseStream?.stop()
        sseStream = null
        watchedSessionId = sessionId
        watchedSessionSawRunningOnSse = false

        val baseUrl = DaemonConfig.loadUrl(this)
        val token = DaemonConfig.loadToken(this)

        val stream = SseSessionStream(
            baseUrl = baseUrl,
            token = token,
            sessionId = sessionId,
            initialAfterSeq = initialAfterSeq,
            onConnectionState = { _, _ -> },
            onEvent = { json ->
                handleSseEvent(sessionId, json)
            },
        )
        sseStream = stream
        stream.start()
    }

    private fun handleSseEvent(sessionId: String, json: JSONObject) {
        if (sessionId != watchedSessionId) return
        val now = SystemClock.elapsedRealtime()
        val type = json.optString("type", "")

        when (type) {
            "user_text" -> {
                watchedSessionSawRunningOnSse = true
            }

            "tool_use" -> {
                watchedSessionSawRunningOnSse = true
                val summary = json.optString("summary", "").trim()
                if (summary.isNotEmpty()) {
                    latestToolSummary = summary
                }
                if (now >= stopCooldownUntilElapsed && !isShowingStoppedFeedback) {
                    assumedRunningUntilElapsed = 0L
                    runningSessionIds.add(sessionId)
                    lastRunningAtElapsed = now
                    updateOverlayVisibility()
                    updateForegroundNotification()
                }
            }

            "status" -> {
                val state = json.optString("state", "idle")
                val detail = json.optString("detail", "").trim()
                if (state == "running") {
                    watchedSessionSawRunningOnSse = true
                    if (detail.isNotEmpty()) {
                        latestToolSummary = detail
                    }
                    if (now >= stopCooldownUntilElapsed && !isShowingStoppedFeedback) {
                        assumedRunningUntilElapsed = 0L
                        runningSessionIds.add(sessionId)
                        lastRunningAtElapsed = now
                        updateOverlayVisibility()
                        updateForegroundNotification()
                    }
                } else if (state == "idle" || state == "error") {
                    val withinInitialGrace = assumedRunningSessionId == sessionId &&
                        now < assumedRunningUntilElapsed &&
                        !watchedSessionSawRunningOnSse
                    if (!withinInitialGrace) {
                        if (assumedRunningSessionId == sessionId) {
                            assumedRunningSessionId = null
                            assumedRunningUntilElapsed = 0L
                        }
                        runningSessionIds.remove(sessionId)
                        if (runningSessionIds.isEmpty()) {
                            latestToolSummary = ""
                        }
                        updateOverlayVisibility()
                        updateForegroundNotification()
                        serviceScope.launch {
                            pollSessionsOnce()
                        }
                    }
                }
            }

            "result" -> {
                val withinInitialGrace = assumedRunningSessionId == sessionId &&
                    now < assumedRunningUntilElapsed &&
                    !watchedSessionSawRunningOnSse
                if (!withinInitialGrace) {
                    if (assumedRunningSessionId == sessionId) {
                        assumedRunningSessionId = null
                        assumedRunningUntilElapsed = 0L
                    }
                    runningSessionIds.remove(sessionId)
                    if (runningSessionIds.isEmpty()) {
                        latestToolSummary = ""
                    }
                    updateOverlayVisibility()
                    updateForegroundNotification()
                    serviceScope.launch {
                        pollSessionsOnce()
                    }
                }
            }
        }
    }

    private fun startPollingLoop() {
        pollJob?.cancel()
        pollJob = serviceScope.launch {
            while (isActive) {
                pollSessionsOnce()
                val now = SystemClock.elapsedRealtime()
                if (runningSessionIds.isEmpty() && !isShowingStoppedFeedback && !isStoppingInProgress) {
                    if (now - lastRunningAtElapsed >= IDLE_AUTO_STOP_MS) {
                        stopForegroundAndSelf()
                        return@launch
                    }
                }
                delay(POLL_INTERVAL_MS)
            }
        }
    }

    private suspend fun pollSessionsOnce() {
        if (isStoppingInProgress) return
        val baseUrl = DaemonConfig.loadUrl(this)
        val token = DaemonConfig.loadToken(this)

        val res = withContext(Dispatchers.IO) {
            DaemonApi.fetchSessions(baseUrl, token)
        }

        val now = SystemClock.elapsedRealtime()
        res.onSuccess { list ->
            AgentNotificationCenter.updateSessionTitles(list)
            val liveRunning = LinkedHashSet<String>()
            if (now >= stopCooldownUntilElapsed) {
                for (session in list) {
                    if (session.state == "running") {
                        liveRunning.add(session.id)
                    }
                }
            }

            val assumedId = assumedRunningSessionId
            if (assumedId != null) {
                if (assumedId in liveRunning) {
                    // Daemon has confirmed the session is running
                    assumedRunningSessionId = null
                    assumedRunningUntilElapsed = 0L
                } else if (now < assumedRunningUntilElapsed && now >= stopCooldownUntilElapsed) {
                    // Keep assumed session running while initial POST /messages is in flight
                    liveRunning.add(assumedId)
                } else {
                    assumedRunningSessionId = null
                    assumedRunningUntilElapsed = 0L
                }
            }

            val changed = liveRunning != runningSessionIds
            runningSessionIds.clear()
            runningSessionIds.addAll(liveRunning)

            if (runningSessionIds.isNotEmpty()) {
                lastRunningAtElapsed = now
                val currentWatched = watchedSessionId
                if (currentWatched == null || currentWatched !in runningSessionIds) {
                    connectSseForSession(runningSessionIds.first(), initialAfterSeq = 0)
                }
            } else {
                latestToolSummary = ""
            }

            updateOverlayVisibility()
            if (changed) {
                updateForegroundNotification()
            }
        }.onFailure {
            // If daemon is unreachable and initial grace expired, clear assumed running state
            if (assumedRunningSessionId != null && now >= assumedRunningUntilElapsed) {
                assumedRunningSessionId = null
                assumedRunningUntilElapsed = 0L
                runningSessionIds.clear()
                updateOverlayVisibility()
                updateForegroundNotification()
            }
        }
    }

    private fun stopForegroundAndSelf() {
        removeOverlayView()
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (_: Exception) {
        }
        stopSelf()
    }

    // ───────────────────────────── Stop All Running Sessions ─────────────────────────────

    private fun triggerStopAllRunningSessions(fromOverlayTap: Boolean) {
        if (isStoppingInProgress || isShowingStoppedFeedback) return
        isStoppingInProgress = true

        val snapshotIds = LinkedHashSet<String>().apply {
            addAll(runningSessionIds)
            watchedSessionId?.takeIf { it.isNotBlank() }?.let { add(it) }
            assumedRunningSessionId?.takeIf { it.isNotBlank() }?.let { add(it) }
        }

        runningSessionIds.clear()
        assumedRunningSessionId = null
        assumedRunningUntilElapsed = 0L
        latestToolSummary = ""
        stopCooldownUntilElapsed = SystemClock.elapsedRealtime() + POST_STOP_COOLDOWN_MS
        onStopTriggeredListener?.invoke()

        serviceScope.launch {
            withContext(Dispatchers.IO) {
                val baseUrl = DaemonConfig.loadUrl(this@AgentRunService)
                val token = DaemonConfig.loadToken(this@AgentRunService)
                val idsToStop = LinkedHashSet<String>()

                DaemonApi.fetchSessions(baseUrl, token).onSuccess { sessions ->
                    for (s in sessions) {
                        if (s.state == "running" || s.state == "stopping") {
                            idsToStop.add(s.id)
                        }
                    }
                }
                idsToStop.addAll(snapshotIds)

                for (id in idsToStop) {
                    if (id.isNotBlank()) {
                        DaemonApi.stopSession(baseUrl, token, id)
                    }
                }
            }

            isStoppingInProgress = false
            lastRunningAtElapsed = SystemClock.elapsedRealtime()

            if (fromOverlayTap || overlayRootView != null) {
                isShowingStoppedFeedback = true
                ensureOverlayAdded()
                applyOverlayVisualState(stopped = true)
                updateForegroundNotification()

                hideStoppedJob?.cancel()
                hideStoppedJob = serviceScope.launch {
                    delay(STOPPED_FEEDBACK_MS)
                    isShowingStoppedFeedback = false
                    updateOverlayVisibility()
                    updateForegroundNotification()
                }
            } else {
                updateOverlayVisibility()
                updateForegroundNotification()
            }
        }
    }

    // ───────────────────────────── System Overlay Window ("■ DỪNG") ─────────────────────────────

    private fun updateOverlayVisibility() {
        if (!Settings.canDrawOverlays(this)) {
            removeOverlayView()
            return
        }

        val shouldShow = isShowingStoppedFeedback || runningSessionIds.isNotEmpty()
        if (shouldShow) {
            ensureOverlayAdded()
            applyOverlayVisualState(stopped = isShowingStoppedFeedback)
        } else {
            removeOverlayView()
        }
    }

    private fun ensureOverlayAdded() {
        if (!Settings.canDrawOverlays(this)) return
        if (overlayRootView != null) return

        val wm = getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return
        val margin24 = dpToPx(24)
        val pillHeight56 = dpToPx(56)
        val screenHeight = resources.displayMetrics.heightPixels
        val maxY = (screenHeight - pillHeight56 - margin24).coerceAtLeast(margin24)
        val initialY = (savedOverlayY ?: margin24).coerceIn(margin24, maxY)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = margin24
            y = initialY
        }

        val root = FrameLayout(this).apply {
            contentDescription = OVERLAY_CONTENT_DESC
            clipChildren = false
            clipToPadding = false
        }

        val pill = TextView(this).apply {
            contentDescription = OVERLAY_CONTENT_DESC
            gravity = Gravity.CENTER
            minHeight = pillHeight56
            minimumHeight = pillHeight56
            setPadding(dpToPx(20), 0, dpToPx(20), 0)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            letterSpacing = 0.04f
            isSingleLine = true
            elevation = dpToPxF(6f)
            outlineProvider = ViewOutlineProvider.BACKGROUND
        }

        root.addView(
            pill,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                pillHeight56,
            ),
        )

        attachVerticalDragAndTapListener(root, pill, params, wm)

        try {
            wm.addView(root, params)
            overlayRootView = root
            overlayPillView = pill
            overlayLayoutParams = params
            applyOverlayVisualState(stopped = isShowingStoppedFeedback)
        } catch (_: Exception) {
            overlayRootView = null
            overlayPillView = null
            overlayLayoutParams = null
        }
    }

    private fun applyOverlayVisualState(stopped: Boolean) {
        val pill = overlayPillView ?: return
        val bg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpToPxF(28f)
            if (stopped) {
                setColor(COLOR_CARD_SURFACE)
                setStroke(dpToPx(2), COLOR_STATUS_GREEN)
            } else {
                setColor(COLOR_DANGER_RED)
                setStroke(dpToPx(2), COLOR_RUNNING_BORDER)
            }
        }
        pill.background = bg
        if (stopped) {
            pill.text = "Đã dừng"
            pill.setTextColor(COLOR_STATUS_GREEN)
        } else {
            pill.text = "■ DỪNG"
            pill.setTextColor(COLOR_TEXT_WHITE)
        }
    }

    private fun attachVerticalDragAndTapListener(
        root: View,
        pill: View,
        params: WindowManager.LayoutParams,
        wm: WindowManager,
    ) {
        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        var downRawY = 0f
        var startParamY = 0
        var dragging = false

        root.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawY = event.rawY
                    startParamY = params.y
                    dragging = false
                    if (!isShowingStoppedFeedback) {
                        pill.alpha = 0.88f
                    }
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dy = (event.rawY - downRawY).toInt()
                    if (!dragging && abs(dy) > touchSlop) {
                        dragging = true
                    }
                    if (dragging) {
                        val margin24 = dpToPx(24)
                        val pillHeight56 = dpToPx(56)
                        val screenHeight = resources.displayMetrics.heightPixels
                        val maxY = (screenHeight - pillHeight56 - margin24).coerceAtLeast(margin24)
                        val newY = (startParamY + dy).coerceIn(margin24, maxY)
                        params.y = newY
                        savedOverlayY = newY
                        try {
                            wm.updateViewLayout(root, params)
                        } catch (_: Exception) {
                        }
                    }
                    true
                }

                MotionEvent.ACTION_UP -> {
                    pill.alpha = 1.0f
                    if (!dragging) {
                        v.performClick()
                        triggerStopAllRunningSessions(fromOverlayTap = true)
                    }
                    dragging = false
                    true
                }

                MotionEvent.ACTION_CANCEL -> {
                    pill.alpha = 1.0f
                    dragging = false
                    true
                }

                else -> false
            }
        }
    }

    private fun removeOverlayView() {
        val view = overlayRootView ?: return
        overlayRootView = null
        overlayPillView = null
        overlayLayoutParams = null
        val wm = getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return
        try {
            wm.removeView(view)
        } catch (_: Exception) {
        }
    }

    private fun dpToPx(dp: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            dp.toFloat(),
            resources.displayMetrics,
        ).toInt()

    private fun dpToPxF(dp: Float): Float =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            dp,
            resources.displayMetrics,
        )

    companion object {
        const val CHANNEL_ID = "turbo_agent_run_channel"
        const val CHANNEL_NAME = "Agent đang chạy"
        const val NOTIFICATION_ID = 2201
        const val OVERLAY_CONTENT_DESC = "turbo-android-stop"

        const val ACTION_START_MONITOR = "vn.trungthanh.turboandroid.action.START_MONITOR"
        const val ACTION_STOP_ALL = "vn.trungthanh.turboandroid.action.STOP_ALL"
        const val ACTION_NOTIFY_STOPPED = "vn.trungthanh.turboandroid.action.NOTIFY_STOPPED"

        const val EXTRA_SESSION_ID = "extra_session_id"
        const val EXTRA_AFTER_SEQ = "extra_after_seq"
        const val EXTRA_ASSUME_RUNNING = "extra_assume_running"

        private const val POLL_INTERVAL_MS = 2000L
        private const val IDLE_AUTO_STOP_MS = 60_000L
        private const val STOPPED_FEEDBACK_MS = 1500L
        private const val ASSUME_RUNNING_GRACE_MS = 4000L
        private const val POST_STOP_COOLDOWN_MS = 3000L

        // App palette tokens matching DesignSystem.kt
        private val COLOR_DANGER_RED = Color.parseColor("#FF3B30")
        private val COLOR_RUNNING_BORDER = Color.parseColor("#47FFFFFF")
        private val COLOR_CARD_SURFACE = Color.parseColor("#16191E")
        private val COLOR_STATUS_GREEN = Color.parseColor("#2FD159")
        private val COLOR_TEXT_WHITE = Color.parseColor("#F3F4F6")

        @Volatile
        private var instance: AgentRunService? = null

        @Volatile
        var onStopTriggeredListener: (() -> Unit)? = null

        fun startForSession(
            context: Context,
            sessionId: String?,
            afterSeq: Int = 0,
            assumeRunning: Boolean = true,
        ) {
            val appCtx = context.applicationContext
            val intent = Intent(appCtx, AgentRunService::class.java).apply {
                action = ACTION_START_MONITOR
                if (!sessionId.isNullOrBlank()) {
                    putExtra(EXTRA_SESSION_ID, sessionId)
                }
                putExtra(EXTRA_AFTER_SEQ, afterSeq)
                putExtra(EXTRA_ASSUME_RUNNING, assumeRunning)
            }
            try {
                appCtx.startForegroundService(intent)
            } catch (_: Exception) {
            }
        }

        fun notifySessionStopped(sessionId: String? = null) {
            instance?.handleLocalSessionStopped(sessionId)
        }

        fun refreshOverlayIfRunning() {
            instance?.updateOverlayVisibility()
        }
    }
}
