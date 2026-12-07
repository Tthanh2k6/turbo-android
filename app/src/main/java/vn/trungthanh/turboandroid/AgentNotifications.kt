package vn.trungthanh.turboandroid

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

object AgentNotificationPermission {
    private const val PREFS_NAME = "turbo_android_prefs"
    private const val KEY_ASKED_NOTIF_PERMISSION = "asked_post_notifications_v4"

    fun isGranted(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun shouldRequestOnFirstUse(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        if (isGranted(context)) return false
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return !prefs.getBoolean(KEY_ASKED_NOTIF_PERMISSION, false)
    }

    fun markRequested(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_ASKED_NOTIF_PERMISSION, true)
            .apply()
    }
}

/**
 * BroadcastReceiver xử lý nút hành động "Cho phép" / "Từ chối" trực tiếp từ thông báo Android
 * mà không bắt buộc người dùng phải mở giao diện ứng dụng lên trước.
 */
class ApprovalActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val approvalId = intent.getStringExtra(AgentNotificationCenter.EXTRA_APPROVAL_ID)?.trim().orEmpty()
        val notifId = intent.getIntExtra(AgentNotificationCenter.EXTRA_NOTIFICATION_ID, 0)
        if (approvalId.isEmpty()) return

        val decision = when (action) {
            AgentNotificationCenter.ACTION_APPROVAL_ALLOW -> "allow"
            AgentNotificationCenter.ACTION_APPROVAL_DENY -> "deny"
            else -> return
        }

        if (notifId != 0) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            try {
                nm?.cancel(notifId)
            } catch (_: Exception) {
            }
        }

        val pendingResult = goAsync()
        val appCtx = context.applicationContext
        val baseUrl = DaemonConfig.loadUrl(appCtx)
        val token = DaemonConfig.loadToken(appCtx)

        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                DaemonApi.resolveApproval(baseUrl, token, approvalId, decision)
                AgentNotificationCenter.notifyApprovalResolvedFromAction(approvalId, decision)
            } catch (_: Exception) {
            } finally {
                try {
                    pendingResult.finish()
                } catch (_: Exception) {
                }
            }
        }
    }
}

/**
 * Trung tâm quản lý luồng SSE toàn cục GET /api/events?since=<seq> (SPEC_V4 Mục 4).
 * Giữ luồng hoạt động khi ứng dụng đang mở HOẶC khi AgentRunService đang chạy,
 * đồng thời phát thông báo hệ thống trên kênh "Agent" cho các sự kiện:
 * - "Cần duyệt: <summary>" (kèm 2 nút Cho phép / Từ chối)
 * - "Xong: <title> (12 s)" (tôn trọng cờ notifyOnDone)
 * - "Lỗi: <message>"
 * Không bao giờ phát thông báo cho phiên đang hiển thị trực tiếp trên màn hình.
 */
object AgentNotificationCenter {
    const val CHANNEL_ID = "turbo_agent_events_channel"
    const val CHANNEL_NAME = "Agent"

    const val EXTRA_OPEN_SESSION_ID = "vn.trungthanh.turboandroid.extra.OPEN_SESSION_ID"
    const val EXTRA_APPROVAL_ID = "vn.trungthanh.turboandroid.extra.APPROVAL_ID"
    const val EXTRA_NOTIFICATION_ID = "vn.trungthanh.turboandroid.extra.NOTIFICATION_ID"

    const val ACTION_APPROVAL_ALLOW = "vn.trungthanh.turboandroid.action.APPROVAL_ALLOW"
    const val ACTION_APPROVAL_DENY = "vn.trungthanh.turboandroid.action.APPROVAL_DENY"

    private val activeHolders = LinkedHashSet<String>()
    private val sessionTitles = ConcurrentHashMap<String, String>()
    private val notifiedEventKeys = LinkedHashSet<String>()

    @Volatile
    private var appContext: Context? = null
    @Volatile
    private var globalStream: GlobalEventsSseStream? = null
    @Volatile
    private var streamBaseUrl: String = ""
    @Volatile
    private var streamToken: String = ""
    @Volatile
    private var lastKnownSeq: Int = 0

    @Volatile
    private var onScreenSessionId: String? = null

    @Volatile
    var onGlobalEventListener: ((JSONObject) -> Unit)? = null

    @Volatile
    var onApprovalResolvedListener: ((approvalId: String, decision: String) -> Unit)? = null

    fun ensureChannel(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            CHANNEL_NAME,
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "Thông báo phê duyệt công cụ, hoàn tất lượt chạy và lỗi từ Agent"
            enableVibration(true)
            setShowBadge(true)
        }
        nm.createNotificationChannel(channel)
    }

    fun updateSessionTitles(sessions: List<SessionSummary>) {
        for (s in sessions) {
            if (s.id.isNotBlank() && s.title.isNotBlank()) {
                sessionTitles[s.id] = s.title
            }
        }
    }

    fun setOnScreenSession(sessionId: String?) {
        onScreenSessionId = sessionId?.trim()?.takeIf { it.isNotEmpty() }
        // Nếu người dùng vừa chuyển sang phiên này trên màn hình, xoá thông báo cũ của phiên đó
        if (onScreenSessionId != null) {
            dismissNotificationsForSession(onScreenSessionId!!)
        }
    }

    @Synchronized
    fun acquireHolder(
        holderId: String,
        context: Context,
        baseUrl: String = DaemonConfig.loadUrl(context),
        token: String = DaemonConfig.loadToken(context),
        forceReconnect: Boolean = false,
    ) {
        val appCtx = context.applicationContext
        appContext = appCtx
        ensureChannel(appCtx)
        activeHolders.add(holderId)

        val cleanUrl = baseUrl.trim().trimEnd('/').ifEmpty { DaemonConfig.DEFAULT_URL }
        val cleanToken = token.trim()
        val configChanged = cleanUrl != streamBaseUrl || cleanToken != streamToken

        if (globalStream == null || configChanged || forceReconnect) {
            globalStream?.let { old ->
                val seq = old.currentSeq()
                if (seq > lastKnownSeq) lastKnownSeq = seq
                old.stop()
            }
            streamBaseUrl = cleanUrl
            streamToken = cleanToken
            val stream = GlobalEventsSseStream(
                baseUrl = cleanUrl,
                token = cleanToken,
                initialSinceSeq = lastKnownSeq,
                onConnectionState = { _ -> },
                onEvent = { json ->
                    handleIncomingGlobalEvent(json)
                },
            )
            globalStream = stream
            stream.start()
        }
    }

    @Synchronized
    fun releaseHolder(holderId: String) {
        activeHolders.remove(holderId)
        if (activeHolders.isEmpty()) {
            globalStream?.let { old ->
                val seq = old.currentSeq()
                if (seq > lastKnownSeq) lastKnownSeq = seq
                old.stop()
            }
            globalStream = null
        }
    }

    internal fun notifyApprovalResolvedFromAction(approvalId: String, decision: String) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            onApprovalResolvedListener?.invoke(approvalId, decision)
        } else {
            Handler(Looper.getMainLooper()).post {
                onApprovalResolvedListener?.invoke(approvalId, decision)
            }
        }
    }

    private fun handleIncomingGlobalEvent(json: JSONObject) {
        val seq = json.optInt("seq", -1)
        if (seq > lastKnownSeq) {
            lastKnownSeq = seq
        }

        val type = json.optString("type", "").trim()
        val sessionId = json.optString("sessionId")
            .ifEmpty { json.optString("id") }
            .trim()
        val titleFromEvent = json.optString("title", "").trim()
        if (sessionId.isNotEmpty() && titleFromEvent.isNotEmpty()) {
            sessionTitles[sessionId] = titleFromEvent
        }

        // Chuyển sự kiện cho MainActivity cập nhật UI nếu đang mở
        onGlobalEventListener?.invoke(json)

        // Sự kiện cũ do daemon phát lại lúc app vừa mở: chỉ để cập nhật giao diện, không báo lại.
        if (json.optBoolean(GlobalEventsSseStream.REPLAYED_KEY, false)) return

        val ctx = appContext ?: return
        if (!AgentNotificationPermission.isGranted(ctx)) return

        when (type) {
            "approval", "approval_request" -> {
                val approvalId = json.optString("id")
                    .ifEmpty { json.optString("approvalId") }
                    .trim()
                val targetSessionId = json.optString("sessionId").trim()
                // Không thông báo nếu phiên đang hiển thị trực tiếp trên màn hình
                if (targetSessionId.isNotEmpty() && targetSessionId == onScreenSessionId) {
                    return
                }
                val dedupKey = "appr:${approvalId.ifEmpty { "$seq" }}"
                if (!markEventNotified(dedupKey)) return

                val summary = json.optString("summary")
                    .ifEmpty { json.optString("tool", "Thao tác công cụ") }
                    .trim()
                postApprovalNotification(
                    context = ctx,
                    approvalId = approvalId,
                    sessionId = targetSessionId,
                    summary = summary,
                )
            }

            "turn_done", "result" -> {
                val targetSessionId = json.optString("sessionId")
                    .ifEmpty { json.optString("id") }
                    .trim()
                // Không thông báo nếu phiên đang hiển thị trên màn hình
                if (targetSessionId.isNotEmpty() && targetSessionId == onScreenSessionId) {
                    return
                }
                // Tôn trọng cài đặt notifyOnDone
                if (!DaemonConfig.loadNotifyOnDone(ctx)) {
                    return
                }
                val dedupKey = "done:$targetSessionId:$seq:${json.optLong("durationMs", 0L)}"
                if (!markEventNotified(dedupKey)) return

                val resolvedTitle = titleFromEvent
                    .ifEmpty { sessionTitles[targetSessionId].orEmpty() }
                    .ifEmpty { if (targetSessionId.isNotEmpty()) "Phiên #${targetSessionId.take(6)}" else "Phiên Agent" }
                val durationMs = json.optLong("durationMs", 0L)
                val costUsd = if (json.has("costUsd") && !json.isNull("costUsd")) json.optDouble("costUsd", 0.0) else 0.0

                postTurnDoneNotification(
                    context = ctx,
                    sessionId = targetSessionId,
                    title = resolvedTitle,
                    durationMs = durationMs,
                    costUsd = costUsd,
                )
            }

            "error" -> {
                val targetSessionId = json.optString("sessionId")
                    .ifEmpty { json.optString("id") }
                    .trim()
                if (targetSessionId.isNotEmpty() && targetSessionId == onScreenSessionId) {
                    return
                }
                val message = json.optString("message")
                    .ifEmpty { json.optString("error", "Đã xảy ra lỗi từ Agent") }
                    .trim()
                val dedupKey = "err:$targetSessionId:$seq:${message.hashCode()}"
                if (!markEventNotified(dedupKey)) return

                postErrorNotification(
                    context = ctx,
                    sessionId = targetSessionId,
                    message = message,
                )
            }
        }
    }

    @Synchronized
    private fun markEventNotified(key: String): Boolean {
        if (notifiedEventKeys.contains(key)) return false
        if (notifiedEventKeys.size > 300) {
            val first = notifiedEventKeys.firstOrNull()
            if (first != null) notifiedEventKeys.remove(first)
        }
        notifiedEventKeys.add(key)
        return true
    }

    private fun buildOpenSessionPendingIntent(context: Context, sessionId: String, requestCode: Int): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
            if (sessionId.isNotEmpty()) {
                putExtra(EXTRA_OPEN_SESSION_ID, sessionId)
            }
        }
        return PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun postApprovalNotification(
        context: Context,
        approvalId: String,
        sessionId: String,
        summary: String,
    ) {
        ensureChannel(context)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val notifId = 4100 + (approvalId.ifEmpty { sessionId }.hashCode() and 0x7FFF)
        val contentIntent = buildOpenSessionPendingIntent(context, sessionId, notifId)

        val sessionTitle = sessionTitles[sessionId].orEmpty()
        val bodyText = if (sessionTitle.isNotEmpty()) {
            "Phiên: $sessionTitle · Chọn Cho phép hoặc Từ chối"
        } else {
            "Agent đang chờ bạn duyệt thao tác"
        }

        val builder = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Cần duyệt: $summary")
            .setContentText(bodyText)
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
            .setCategory(Notification.CATEGORY_STATUS)

        if (approvalId.isNotEmpty()) {
            val allowIntent = Intent(context, ApprovalActionReceiver::class.java).apply {
                action = ACTION_APPROVAL_ALLOW
                putExtra(EXTRA_APPROVAL_ID, approvalId)
                putExtra(EXTRA_NOTIFICATION_ID, notifId)
            }
            val allowPi = PendingIntent.getBroadcast(
                context,
                notifId + 1,
                allowIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

            val denyIntent = Intent(context, ApprovalActionReceiver::class.java).apply {
                action = ACTION_APPROVAL_DENY
                putExtra(EXTRA_APPROVAL_ID, approvalId)
                putExtra(EXTRA_NOTIFICATION_ID, notifId)
            }
            val denyPi = PendingIntent.getBroadcast(
                context,
                notifId + 2,
                denyIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

            builder.addAction(Notification.Action.Builder(null as Icon?, "Cho phép", allowPi).build())
            builder.addAction(Notification.Action.Builder(null as Icon?, "Từ chối", denyPi).build())
        }

        try {
            nm.notify(notifId, builder.build())
        } catch (_: Exception) {
        }
    }

    private fun postTurnDoneNotification(
        context: Context,
        sessionId: String,
        title: String,
        durationMs: Long,
        costUsd: Double,
    ) {
        ensureChannel(context)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val notifId = 5100 + (sessionId.hashCode() and 0x7FFF)
        val contentIntent = buildOpenSessionPendingIntent(context, sessionId, notifId)

        val sec = ((durationMs + 500L) / 1000L).coerceAtLeast(1L)
        val notifTitle = "Xong: $title ($sec s)"
        val notifBody = if (costUsd > 0.0 && !costUsd.isNaN()) {
            String.format(Locale.US, "Hoàn tất lượt chạy ($%.4f) · Chạm để mở phiên", costUsd)
        } else {
            "Hoàn tất lượt chạy · Chạm để mở phiên"
        }

        val notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(notifTitle)
            .setContentText(notifBody)
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
            .build()

        try {
            nm.notify(notifId, notification)
        } catch (_: Exception) {
        }
    }

    private fun postErrorNotification(
        context: Context,
        sessionId: String,
        message: String,
    ) {
        ensureChannel(context)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val notifId = 6100 + (sessionId.hashCode() and 0x7FFF)
        val contentIntent = buildOpenSessionPendingIntent(context, sessionId, notifId)

        val sessionTitle = sessionTitles[sessionId].orEmpty()
        val notifBody = if (sessionTitle.isNotEmpty()) {
            "Phiên: $sessionTitle · Chạm để kiểm tra"
        } else {
            "Chạm để mở phiên và xem chi tiết lỗi"
        }

        val notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Lỗi: $message")
            .setContentText(notifBody)
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
            .build()

        try {
            nm.notify(notifId, notification)
        } catch (_: Exception) {
        }
    }

    private fun dismissNotificationsForSession(sessionId: String) {
        val ctx = appContext ?: return
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val hashPart = sessionId.hashCode() and 0x7FFF
        try {
            nm.cancel(5100 + hashPart)
            nm.cancel(6100 + hashPart)
        } catch (_: Exception) {
        }
    }
}
