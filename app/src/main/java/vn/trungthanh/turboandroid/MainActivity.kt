package vn.trungthanh.turboandroid

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toArgb
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {

    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var sseStream: SseSessionStream? = null
    private val seenSeqs = HashSet<Int>()

    // ───────────────────────────── UI State ─────────────────────────────
    private var currentScreen by mutableStateOf("chat")
    private var daemonUrl by mutableStateOf(DaemonConfig.DEFAULT_URL)
    private var daemonToken by mutableStateOf("")
    private var selectedAgent by mutableStateOf(DaemonConfig.DEFAULT_AGENT)

    private var healthStatus by mutableStateOf<HealthStatus?>(null)
    private var checkingHealth by mutableStateOf(false)

    private var sessions by mutableStateOf<List<SessionSummary>>(emptyList())
    private var activeSessionId by mutableStateOf<String?>(null)
    private var sessionState by mutableStateOf("idle")
    private var sessionStatusDetail by mutableStateOf("")
    private var timeline by mutableStateOf<List<TimelineItem>>(emptyList())

    private var sseConnected by mutableStateOf(false)
    private var sseReconnecting by mutableStateOf(false)

    private var pendingApprovals by mutableStateOf<List<ApprovalItem>>(emptyList())
    private var submittingApproval by mutableStateOf(false)

    private var screenThumb by mutableStateOf<ImageBitmap?>(null)
    private var screenFull by mutableStateOf<ImageBitmap?>(null)
    private var screenLoading by mutableStateOf(false)
    private var screenUpdatedLabel by mutableStateOf("")
    private var canDrawOverlays by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(ObsidianBg.toArgb()),
            navigationBarStyle = SystemBarStyle.dark(PanelBg.toArgb()),
        )
        super.onCreate(savedInstanceState)

        daemonUrl = DaemonConfig.loadUrl(this)
        daemonToken = DaemonConfig.loadToken(this)
        selectedAgent = DaemonConfig.loadSelectedAgent(this)
        canDrawOverlays = Settings.canDrawOverlays(this)

        AgentRunService.onStopTriggeredListener = {
            sessionState = "idle"
            sessionStatusDetail = ""
            sessions = sessions.map {
                if (it.state == "running" || it.state == "stopping") it.copy(state = "idle") else it
            }
        }

        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = ClaudeAmber,
                    background = ObsidianBg,
                    surface = CardSurface,
                ),
            ) {
                val listState = rememberLazyListState()

                BackHandler(enabled = currentScreen == "settings") {
                    currentScreen = "chat"
                }

                // Tự động cuộn xuống cuối khi có tin nhắn hoặc bước công cụ mới
                val lastItemKey = timeline.lastOrNull()?.let { "${it.id}-${(it as? TimelineItem.AssistantMessage)?.text?.length ?: 0}-${(it as? TimelineItem.ToolStep)?.isDone}" }
                LaunchedEffect(lastItemKey) {
                    if (timeline.isNotEmpty()) {
                        listState.animateScrollToItem(timeline.size - 1)
                    }
                }

                val activeSession = sessions.find { it.id == activeSessionId }
                val activeSessionAgent = activeSession?.agent?.ifEmpty { selectedAgent } ?: selectedAgent
                val activeTitle = activeSession?.title
                    ?: if (activeSessionId != null) {
                        "Phiên #${activeSessionId!!.take(6)}"
                    } else {
                        "Phiên ${agentVisualFor(activeSessionAgent).displayName}"
                    }

                Crossfade(targetState = currentScreen, label = "screen") { screen ->
                    when (screen) {
                        "settings" -> SettingsScreen(
                            initialUrl = daemonUrl,
                            initialToken = daemonToken,
                            tokenFilePath = File(filesDir, "token").absolutePath,
                            healthStatus = healthStatus,
                            checkingHealth = checkingHealth,
                            canDrawOverlays = canDrawOverlays,
                            onOpenOverlayPermission = { openOverlayPermissionSettings() },
                            onSaveAndCheckHealth = { newUrl, newToken ->
                                val cleanUrl = newUrl.trim().trimEnd('/').ifEmpty { DaemonConfig.DEFAULT_URL }
                                val cleanToken = newToken.trim()
                                daemonUrl = cleanUrl
                                daemonToken = cleanToken
                                DaemonConfig.saveConfig(this@MainActivity, cleanUrl, cleanToken)
                                refreshAll(forceReconnectSse = true)
                            },
                            onReloadFileToken = {
                                val fileTok = DaemonConfig.readTokenFromFileOnly(this@MainActivity)
                                if (fileTok.isNotEmpty()) {
                                    daemonToken = fileTok
                                    DaemonConfig.saveConfig(this@MainActivity, daemonUrl, fileTok)
                                    refreshAll(forceReconnectSse = true)
                                }
                                fileTok
                            },
                            onBack = { currentScreen = "chat" },
                        )

                        else -> ChatWorkspaceScreen(
                            sessions = sessions,
                            activeSessionId = activeSessionId,
                            activeSessionTitle = activeTitle,
                            activeSessionAgentId = activeSessionAgent,
                            selectedAgentId = selectedAgent,
                            sessionState = sessionState,
                            sessionStatusDetail = sessionStatusDetail,
                            timeline = timeline,
                            listState = listState,
                            agents = healthStatus?.agents ?: DaemonApi.defaultAgents,
                            sseConnected = sseConnected,
                            sseReconnecting = sseReconnecting,
                            healthOk = healthStatus?.ok == true,
                            screenThumb = screenThumb,
                            screenFull = screenFull,
                            screenLoading = screenLoading,
                            screenUpdatedLabel = screenUpdatedLabel,
                            onSelectSession = { id -> selectSession(id) },
                            onSelectAgent = { agentId ->
                                val clean = agentId.trim().lowercase().ifEmpty { DaemonConfig.DEFAULT_AGENT }
                                selectedAgent = clean
                                DaemonConfig.saveSelectedAgent(this@MainActivity, clean)
                            },
                            onCreateSession = { createNewSessionAndSwitch(selectedAgent) },
                            onSendMessage = { text -> sendUserMessage(text) },
                            onStopSession = { stopActiveSession() },
                            onRefreshScreen = { fullRes -> refreshScreenThumbnail(fullRes) },
                            onOpenSettings = { currentScreen = "settings" },
                        )
                    }
                }

                val currentApproval = pendingApprovals.firstOrNull()
                if (currentApproval != null) {
                    ApprovalBottomSheet(
                        approval = currentApproval,
                        totalPending = pendingApprovals.size,
                        submitting = submittingApproval,
                        onDecision = { decision ->
                            submitApprovalDecision(currentApproval.approvalId, decision)
                        },
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        canDrawOverlays = Settings.canDrawOverlays(this)
        AgentRunService.refreshOverlayIfRunning()
        // Kiểm tra lại filesDir/token phòng trường hợp PM vừa đẩy token mới qua USB
        val latestToken = DaemonConfig.loadToken(this)
        val tokenChanged = latestToken != daemonToken && latestToken.isNotEmpty()
        if (tokenChanged) {
            daemonToken = latestToken
        }
        refreshAll(forceReconnectSse = tokenChanged || sseStream == null)
    }

    override fun onDestroy() {
        AgentRunService.onStopTriggeredListener = null
        sseStream?.stop()
        sseStream = null
        ioScope.cancel()
        super.onDestroy()
    }

    // ───────────────────────────── Điều phối mạng & dữ liệu ─────────────────────────────

    private fun refreshAll(forceReconnectSse: Boolean = false) {
        val url = daemonUrl
        val token = daemonToken

        // 1. Kiểm tra /api/health
        checkingHealth = true
        ioScope.launch {
            val h = withContext(Dispatchers.IO) {
                DaemonApi.fetchHealth(url, token)
            }
            healthStatus = h
            checkingHealth = false
        }

        // 2. Lấy các yêu cầu phê duyệt đang chờ (GET /api/approvals khi mở lại app)
        ioScope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.fetchApprovals(url, token)
            }
            res.onSuccess { list ->
                if (list.isNotEmpty()) {
                    val existingIds = pendingApprovals.map { it.approvalId }.toSet()
                    val merged = pendingApprovals.toMutableList()
                    for (item in list) {
                        if (item.approvalId !in existingIds) {
                            merged.add(item)
                        }
                    }
                    pendingApprovals = merged
                }
            }
        }

        // 3. Lấy danh sách phiên hoặc tạo phiên mặc định
        ioScope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.fetchSessions(url, token)
            }
            res.onSuccess { list ->
                val sorted = list.asReversed()
                sessions = sorted
                val running = sorted.firstOrNull { it.state == "running" }
                if (running != null) {
                    AgentRunService.startForSession(
                        context = this@MainActivity,
                        sessionId = running.id,
                        afterSeq = seenSeqs.maxOrNull() ?: 0,
                        assumeRunning = false,
                    )
                }
                val currentId = activeSessionId
                when {
                    currentId != null && sorted.any { it.id == currentId } -> {
                        val matched = sorted.first { it.id == currentId }
                        sessionState = matched.state
                        if (forceReconnectSse || sseStream == null) {
                            connectSseForSession(currentId, resetTimeline = false)
                        }
                    }
                    sorted.isNotEmpty() -> {
                        selectSession(sorted.first().id)
                    }
                    else -> {
                        createNewSessionAndSwitch()
                    }
                }
            }
        }

        // 4. Làm mới ảnh chụp màn hình thu nhỏ
        refreshScreenThumbnail(fullRes = false)
    }

    private fun selectSession(sessionId: String) {
        if (activeSessionId == sessionId && sseStream != null) return
        activeSessionId = sessionId
        val matched = sessions.find { it.id == sessionId }
        sessionState = matched?.state ?: "idle"
        sessionStatusDetail = ""
        connectSseForSession(sessionId, resetTimeline = true)
    }

    private fun connectSseForSession(sessionId: String, resetTimeline: Boolean) {
        sseStream?.stop()
        sseStream = null
        if (resetTimeline) {
            timeline = emptyList()
            seenSeqs.clear()
        }
        val maxKnownSeq = seenSeqs.maxOrNull() ?: 0
        sseConnected = false
        sseReconnecting = false

        val stream = SseSessionStream(
            baseUrl = daemonUrl,
            token = daemonToken,
            sessionId = sessionId,
            initialAfterSeq = maxKnownSeq,
            onConnectionState = { connected, reconnecting ->
                sseConnected = connected
                sseReconnecting = reconnecting
                if (connected) {
                    // Khi nối lại thành công, đồng bộ lại danh sách chờ phê duyệt
                    syncPendingApprovals()
                }
            },
            onEvent = { json ->
                handleSseEvent(sessionId, json)
            },
        )
        sseStream = stream
        stream.start()
    }

    private fun syncPendingApprovals() {
        val url = daemonUrl
        val token = daemonToken
        ioScope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.fetchApprovals(url, token)
            }
            res.onSuccess { list ->
                pendingApprovals = list
            }
        }
    }

    private fun createNewSessionAndSwitch(
        agentId: String = selectedAgent,
        onCreated: ((String) -> Unit)? = null,
    ) {
        val url = daemonUrl
        val token = daemonToken
        val chosenAgent = agentId.trim().lowercase().ifEmpty { DaemonConfig.DEFAULT_AGENT }
        ioScope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.createSession(url, token, agent = chosenAgent, cwd = "/home/thanh")
            }
            res.onSuccess { newId ->
                val newSummary = SessionSummary(
                    id = newId,
                    agent = chosenAgent,
                    title = "Phiên mới #${newId.take(5)}",
                    cwd = "/home/thanh",
                    state = "idle",
                    createdAt = nowTimeLabel(),
                )
                sessions = listOf(newSummary) + sessions.filterNot { it.id == newId }
                selectSession(newId)
                onCreated?.invoke(newId)
            }.onFailure { err ->
                appendLocalError("Không tạo được phiên mới: ${err.message ?: "kiểm tra kết nối daemon"}")
            }
        }
    }

    private fun sendUserMessage(text: String) {
        val currentId = activeSessionId
        if (currentId == null) {
            createNewSessionAndSwitch(selectedAgent) { createdId ->
                postMessageToSession(createdId, text)
            }
        } else {
            postMessageToSession(currentId, text)
        }
    }

    private fun postMessageToSession(sessionId: String, text: String) {
        val url = daemonUrl
        val token = daemonToken

        // Hiển thị ngay bong bóng tin nhắn của người dùng; khi SSE user_text về sẽ khớp lại theo nội dung
        val optimistic = TimelineItem.UserMessage(
            id = "opt-${System.currentTimeMillis()}",
            seq = -1,
            ts = nowTimeLabel(),
            text = text,
        )
        timeline = timeline + optimistic
        sessionState = "running"
        sessions = sessions.map {
            if (it.id == sessionId) it.copy(state = "running") else it
        }
        updateSessionTitleIfNeeded(sessionId, text)

        AgentRunService.startForSession(
            context = this,
            sessionId = sessionId,
            afterSeq = seenSeqs.maxOrNull() ?: 0,
            assumeRunning = true,
        )

        ioScope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.sendMessage(url, token, sessionId, text)
            }
            res.onFailure { err ->
                sessionState = "error"
                sessions = sessions.map {
                    if (it.id == sessionId) it.copy(state = "error") else it
                }
                AgentRunService.notifySessionStopped(sessionId)
                appendLocalError("Gửi tin nhắn thất bại: ${err.message ?: "lỗi kết nối"}")
            }
        }
    }

    private fun stopActiveSession() {
        val sessionId = activeSessionId ?: return
        val url = daemonUrl
        val token = daemonToken
        val sessionAgent = sessions.find { it.id == sessionId }?.agent ?: selectedAgent
        sessionState = "stopping"
        sessionStatusDetail = "SIGINT → ${agentVisualFor(sessionAgent).displayName}"

        ioScope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.stopSession(url, token, sessionId)
            }
            res.onSuccess {
                sessionState = "idle"
                sessionStatusDetail = ""
                sessions = sessions.map {
                    if (it.id == sessionId) it.copy(state = "idle") else it
                }
                AgentRunService.notifySessionStopped(sessionId)
            }.onFailure { err ->
                sessionState = "idle"
                sessionStatusDetail = ""
                sessions = sessions.map {
                    if (it.id == sessionId) it.copy(state = "idle") else it
                }
                AgentRunService.notifySessionStopped(sessionId)
                appendLocalError("Không dừng được phiên: ${err.message}")
            }
        }
    }

    private fun submitApprovalDecision(approvalId: String, decision: String) {
        if (submittingApproval) return
        val url = daemonUrl
        val token = daemonToken
        submittingApproval = true

        ioScope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.resolveApproval(url, token, approvalId, decision)
            }
            submittingApproval = false
            res.onSuccess {
                pendingApprovals = pendingApprovals.filterNot { it.approvalId == approvalId }
            }.onFailure { err ->
                appendLocalError("Gửi quyết định phê duyệt thất bại: ${err.message}")
                syncPendingApprovals()
            }
        }
    }

    private fun refreshScreenThumbnail(fullRes: Boolean) {
        if (screenLoading && !fullRes) return
        val url = daemonUrl
        val token = daemonToken
        screenLoading = true
        ioScope.launch {
            val bmp = withContext(Dispatchers.IO) {
                DaemonApi.fetchScreenBitmap(url, token, maxSide = if (fullRes) 720 else 480)
            }
            screenLoading = false
            if (bmp != null) {
                if (fullRes) {
                    screenFull = bmp
                    if (screenThumb == null) screenThumb = bmp
                } else {
                    screenThumb = bmp
                }
                screenUpdatedLabel = nowTimeLabel()
            }
        }
    }

    // ───────────────────────────── Xử lý Sự kiện SSE Chuẩn hoá ─────────────────────────────

    private fun handleSseEvent(sessionId: String, json: JSONObject) {
        if (sessionId != activeSessionId) return

        val seq = json.optInt("seq", 0)
        val ts = json.optString("ts", "")
        val type = json.optString("type", "")

        if (seq > 0 && !seenSeqs.add(seq)) {
            return
        }

        when (type) {
            "user_text" -> {
                val text = json.optString("text", "")
                updateSessionTitleIfNeeded(sessionId, text)
                val optIdx = timeline.indexOfFirst {
                    it is TimelineItem.UserMessage && it.seq == -1 && it.text.trim() == text.trim()
                }
                val realItem = TimelineItem.UserMessage(
                    id = "user-$seq",
                    seq = seq,
                    ts = ts,
                    text = text,
                )
                timeline = if (optIdx >= 0) {
                    timeline.toMutableList().apply { set(optIdx, realItem) }
                } else {
                    timeline + realItem
                }
            }

            "assistant_text" -> {
                val text = json.optString("text", "")
                val partial = json.optBoolean("partial", false)
                val list = timeline.toMutableList()
                val lastIdx = list.indexOfLast { it is TimelineItem.AssistantMessage && it.partial }

                if (partial) {
                    if (lastIdx >= 0 && lastIdx == list.lastIndex) {
                        val prev = list[lastIdx] as TimelineItem.AssistantMessage
                        list[lastIdx] = prev.copy(
                            text = prev.text + text,
                            seq = maxOf(prev.seq, seq),
                            ts = ts,
                        )
                    } else if (text.isNotEmpty()) {
                        list.add(
                            TimelineItem.AssistantMessage(
                                id = "ast-$seq",
                                seq = seq,
                                ts = ts,
                                text = text,
                                partial = true,
                            ),
                        )
                    }
                } else {
                    if (lastIdx >= 0) {
                        val prev = list[lastIdx] as TimelineItem.AssistantMessage
                        list[lastIdx] = prev.copy(
                            text = if (text.isNotEmpty()) text else prev.text,
                            partial = false,
                            seq = maxOf(prev.seq, seq),
                            ts = ts,
                        )
                    } else if (text.isNotEmpty()) {
                        list.add(
                            TimelineItem.AssistantMessage(
                                id = "ast-$seq",
                                seq = seq,
                                ts = ts,
                                text = text,
                                partial = false,
                            ),
                        )
                    }
                }
                timeline = list
            }

            "tool_use" -> {
                val toolUseId = json.optString("toolUseId").ifEmpty { "tu-$seq" }
                val tool = json.optString("tool", "tool")
                val inputVal = json.opt("input")
                val formatted = DaemonApi.formatJsonInput(inputVal)
                val summary = json.optString("summary").ifEmpty {
                    DaemonApi.buildFallbackSummary(tool, inputVal)
                }

                // Khép lại bong bóng assistant_text đang stream trước khi bước sang tool_use mới
                val list = timeline.map {
                    if (it is TimelineItem.AssistantMessage && it.partial) it.copy(partial = false) else it
                }.toMutableList()

                val existingIdx = list.indexOfFirst { it is TimelineItem.ToolStep && it.toolUseId == toolUseId }
                val step = TimelineItem.ToolStep(
                    id = "tool-$toolUseId",
                    seq = seq,
                    ts = ts,
                    toolUseId = toolUseId,
                    tool = tool,
                    inputFormatted = formatted,
                    summary = summary,
                    isDone = false,
                )
                if (existingIdx >= 0) {
                    list[existingIdx] = step
                } else {
                    list.add(step)
                }
                timeline = list
            }

            "tool_result" -> {
                val toolUseId = json.optString("toolUseId", "")
                val ok = json.optBoolean("ok", true)
                val text = json.optString("text", "")
                val hasImage = json.optBoolean("hasImage", false)

                val list = timeline.toMutableList()
                val targetIdx = if (toolUseId.isNotEmpty()) {
                    list.indexOfLast { it is TimelineItem.ToolStep && it.toolUseId == toolUseId }
                } else {
                    list.indexOfLast { it is TimelineItem.ToolStep && !it.isDone }
                }
                if (targetIdx >= 0) {
                    val prev = list[targetIdx] as TimelineItem.ToolStep
                    list[targetIdx] = prev.copy(
                        isDone = true,
                        ok = ok,
                        resultText = text,
                        hasImage = hasImage,
                    )
                    timeline = list
                }
                // Tự động chụp lại thumbnail màn hình sau mỗi tool_result (theo đúng spec)
                refreshScreenThumbnail(fullRes = false)
            }

            "approval_request" -> {
                val approvalId = json.optString("approvalId").ifEmpty { json.optString("id") }
                val tool = json.optString("tool", "tool")
                val inputVal = json.opt("input")
                val formatted = DaemonApi.formatJsonInput(inputVal)
                val summary = json.optString("summary").ifEmpty {
                    DaemonApi.buildFallbackSummary(tool, inputVal)
                }
                val risk = json.optString("risk", "medium")
                if (approvalId.isNotEmpty() && pendingApprovals.none { it.approvalId == approvalId }) {
                    pendingApprovals = pendingApprovals + ApprovalItem(
                        approvalId = approvalId,
                        tool = tool,
                        inputFormatted = formatted,
                        summary = summary,
                        risk = risk,
                    )
                }
            }

            "approval_resolved" -> {
                val approvalId = json.optString("approvalId").ifEmpty { json.optString("id") }
                val decision = json.optString("decision", "allow")
                val by = json.optString("by", "user")
                val matched = pendingApprovals.find { it.approvalId == approvalId }
                pendingApprovals = pendingApprovals.filterNot { it.approvalId == approvalId }
                timeline = timeline + TimelineItem.ApprovalNotice(
                    id = "appr-$seq-$approvalId",
                    seq = seq,
                    ts = ts,
                    approvalId = approvalId,
                    summary = matched?.summary.orEmpty(),
                    decision = decision,
                    by = by,
                )
            }

            "status" -> {
                val state = json.optString("state", "idle")
                val detail = json.optString("detail", "")
                sessionState = state
                sessionStatusDetail = detail
                sessions = sessions.map {
                    if (it.id == sessionId) it.copy(state = state) else it
                }
                if (state == "running") {
                    AgentRunService.startForSession(
                        context = this,
                        sessionId = sessionId,
                        afterSeq = seq,
                        assumeRunning = false,
                    )
                }
                if (state == "idle" || state == "error") {
                    timeline = timeline.map {
                        when {
                            it is TimelineItem.AssistantMessage && it.partial -> it.copy(partial = false)
                            it is TimelineItem.ToolStep && !it.isDone -> it.copy(isDone = true)
                            else -> it
                        }
                    }
                }
            }

            "result" -> {
                val costUsd = json.optDouble("costUsd", 0.0).let { if (it.isNaN()) 0.0 else it }
                val durationMs = json.optLong("durationMs", 0L)
                val numTurns = json.optInt("numTurns", 1)
                val inputTokens = json.optInt("inputTokens", 0)
                val outputTokens = json.optInt("outputTokens", 0)

                sessionState = "idle"
                sessionStatusDetail = ""
                sessions = sessions.map {
                    if (it.id == sessionId) it.copy(state = "idle") else it
                }
                timeline = timeline.map {
                    if (it is TimelineItem.AssistantMessage && it.partial) it.copy(partial = false) else it
                } + TimelineItem.TurnResult(
                    id = "res-$seq",
                    seq = seq,
                    ts = ts,
                    costUsd = costUsd,
                    durationMs = durationMs,
                    numTurns = numTurns,
                    inputTokens = inputTokens,
                    outputTokens = outputTokens,
                )
                refreshScreenThumbnail(fullRes = false)
            }

            "error" -> {
                val message = json.optString("message", "Đã xảy ra lỗi từ daemon")
                appendLocalError(message, seq = seq, ts = ts)
            }
        }
    }

    private fun updateSessionTitleIfNeeded(sessionId: String, firstMessage: String) {
        val shortTitle = firstMessage.trim().replace("\n", " ").take(42)
        if (shortTitle.isEmpty()) return
        sessions = sessions.map { s ->
            if (s.id == sessionId && (s.title.startsWith("Phiên") || s.title.isBlank())) {
                s.copy(title = shortTitle)
            } else {
                s
            }
        }
    }

    private fun appendLocalError(
        message: String,
        seq: Int = -1,
        ts: String = nowTimeLabel(),
    ) {
        timeline = timeline + TimelineItem.ErrorNotice(
            id = "err-${if (seq > 0) seq else System.currentTimeMillis()}",
            seq = seq,
            ts = ts,
            message = message,
        )
    }

    private fun openOverlayPermissionSettings() {
        val pkgUri = Uri.parse("package:$packageName")
        val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkgUri)
        try {
            startActivity(intent)
        } catch (_: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION))
            } catch (_: Exception) {
            }
        }
    }

    private fun nowTimeLabel(): String =
        SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
}
