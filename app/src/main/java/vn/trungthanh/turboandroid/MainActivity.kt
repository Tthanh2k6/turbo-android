package vn.trungthanh.turboandroid

import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.SideEffect
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.delay
import androidx.compose.runtime.snapshotFlow
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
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

    /** Trạng thái đã nạp xong của một phiên chat để khôi phục tức thì khi quay lại. */
    private data class CachedSessionTimeline(
        val timeline: List<TimelineItem>,
        val seenSeqs: Set<Int>,
        val sessionState: String,
        val sessionStatusDetail: String,
        val currentTurnHasFileChanges: Boolean,
    )

    // Bộ đệm LRU tối đa 6 phiên gần nhất (tránh phát lại lịch sử từ seq 0 mỗi lần đổi phiên).
    private val sessionTimelineCache = object : LinkedHashMap<String, CachedSessionTimeline>(
        SESSION_CACHE_MAX + 1,
        0.75f,
        true,
    ) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, CachedSessionTimeline>?,
        ): Boolean = size > SESSION_CACHE_MAX
    }

    /** Bộ đếm cho id hàng timeline khi sự kiện thiếu seq (seq <= 0), để khoá LazyColumn không trùng. */
    private var localTimelineKeyCounter = 0L

    /** Phần id theo seq: seq > 0 thì là seq; thiếu seq thì thêm số đếm tăng dần cho duy nhất. */
    private fun seqKey(seq: Int): String = if (seq > 0) seq.toString() else "$seq-l${++localTimelineKeyCounter}"

    // ───────────────────────────── UI State ─────────────────────────────
    private var currentScreen by mutableStateOf("chat")
    private var selectedSettingsTab by mutableStateOf("agents")
    private var showCommandPalette by mutableStateOf(false)
    private var pendingOpenFilePath by mutableStateOf<String?>(null)
    private var pendingTerminalCwd by mutableStateOf<String?>(null)
    private var prefillChatDraft by mutableStateOf<String?>(null)

    // Thông báo cấp ứng dụng (lỗi không gắn với phiên chat đang mở: Git nhanh, dự án, phiên ở bảng bên).
    private data class AppNotice(val id: Long, val message: String, val retry: (() -> Unit)? = null)
    private var appNotice by mutableStateOf<AppNotice?>(null)

    private var daemonUrl by mutableStateOf(DaemonConfig.DEFAULT_URL)
    private var daemonToken by mutableStateOf("")
    private var selectedAgent by mutableStateOf(DaemonConfig.DEFAULT_AGENT)
    private var selectedProjectPath by mutableStateOf(DaemonConfig.DEFAULT_PROJECT_PATH)

    private var themeSettings by mutableStateOf(AppThemeSettings())
    private var daemonSettings by mutableStateOf(DaemonSettings())
    private var lastLoadedDaemonPermissionMode: String? = null

    private var healthStatus by mutableStateOf<HealthStatus?>(null)
    private var checkingHealth by mutableStateOf(false)

    private var agentDetails by mutableStateOf<List<AgentDetail>>(DaemonApi.defaultAgentDetails)
    private var loadingAgents by mutableStateOf(false)
    /** Lỗi của lần áp dụng model/mức suy nghĩ gần nhất cho phiên; hiện trong bộ chọn model. */
    private var sessionModelError by mutableStateOf<String?>(null)

    private var projects by mutableStateOf<List<ProjectItem>>(emptyList())
    private var sessions by mutableStateOf<List<SessionSummary>>(emptyList())
    private var activeSessionId by mutableStateOf<String?>(null)
    private var sessionState by mutableStateOf("idle")
    private var sessionStatusDetail by mutableStateOf("")
    private var timeline by mutableStateOf<List<TimelineItem>>(emptyList())

    private var searchResults by mutableStateOf<List<SessionSummary>?>(null)
    private var searchingContent by mutableStateOf(false)
    // Lỗi tìm trong nội dung phiên: hiện ở sidebar (InlineNotice + "Thử lại"), không vào chat
    private var searchContentError by mutableStateOf<String?>(null)

    /**
     * Nạp lịch sử khi mở phiên: sự kiện phát lại được áp vào [replayBuffer] (không ghi state), rồi gán
     * timeline một lần khi đã bắt kịp. Nhờ vậy chat hiện thẳng phần cuối, không cuộn dần từ đầu xuống.
     */
    private var historyLoading by mutableStateOf(false)
    private var replayBuffer: MutableList<TimelineItem>? = null
    private val replayHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val replayCapFlush = Runnable { flushReplayBuffer() }

    private fun flushReplayBuffer() {
        replayHandler.removeCallbacks(replayCapFlush)
        val buf = replayBuffer ?: return
        replayBuffer = null
        timeline = buf
        historyLoading = false
    }

    private var activeJob by mutableStateOf<JobStatus?>(null)
    private var activeJobTitle by mutableStateOf("")
    private var jobRefreshCounter by mutableIntStateOf(0)

    private var sseConnected by mutableStateOf(false)
    private var sseReconnecting by mutableStateOf(false)

    private var pendingApprovals by mutableStateOf<List<ApprovalItem>>(emptyList())
    private var submittingApproval by mutableStateOf(false)

    private var screenThumb by mutableStateOf<ImageBitmap?>(null)
    private var screenFull by mutableStateOf<ImageBitmap?>(null)
    private var screenLoading by mutableStateOf(false)
    private var screenUpdatedLabel by mutableStateOf("")
    private var canDrawOverlays by mutableStateOf(false)

    private var isActivityResumed by mutableStateOf(false)
    private var pendingNotificationSessionId by mutableStateOf<String?>(null)

    // ───────────────────────────── v5 UI State (Hàng đợi, Thay đổi tệp, Xem trước Web) ─────────────────────────────
    private var sessionQueueState by mutableStateOf(SessionQueueState())
    private var queueBusy by mutableStateOf(false)
    private var activeSessionTodos by mutableStateOf<List<TodoItem>>(emptyList())
    private var previewPort by mutableIntStateOf(5173)
    private var previewPath by mutableStateOf("/")
    private var pendingPreviewTarget by mutableStateOf<Pair<Int, String>?>(null)
    private var fileChangeReloadTick by mutableIntStateOf(0)
    private var currentTurnHasFileChanges by mutableStateOf(false)

    // ───────────────────────────── v6 UI State (Thanh bên thu gọn, Chế độ quyền, Model/Effort, Tự thu gọn) ─────────────────────────────
    private var railHidden by mutableStateOf(false)
    private var sidePanelCollapsedByTab by mutableStateOf(
        mapOf(
            "chat" to false,
            "files" to false,
            "git" to false,
            "terminal" to true,
            "usage" to true,
            "settings" to false,
        ),
    )

    private val postNotificationsPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { _ ->
        AgentNotificationPermission.markRequested(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        themeSettings = AppThemeState.load(this)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(ObsidianBg.toArgb()),
            navigationBarStyle = SystemBarStyle.dark(PanelBg.toArgb()),
        )
        super.onCreate(savedInstanceState)

        daemonUrl = DaemonConfig.loadUrl(this)
        daemonToken = DaemonConfig.loadToken(this)
        selectedAgent = DaemonConfig.loadSelectedAgent(this)
        selectedProjectPath = DaemonConfig.loadSelectedProjectPath(this)
        canDrawOverlays = Settings.canDrawOverlays(this)
        railHidden = SidebarLayoutPreferences.isRailHidden(this)
        sidePanelCollapsedByTab = mapOf(
            "chat" to SidebarLayoutPreferences.isTabSidebarCollapsed(this, "chat", defaultCollapsed = false),
            "files" to SidebarLayoutPreferences.isTabSidebarCollapsed(this, "files", defaultCollapsed = false),
            "git" to SidebarLayoutPreferences.isTabSidebarCollapsed(this, "git", defaultCollapsed = false),
            "terminal" to SidebarLayoutPreferences.isTabSidebarCollapsed(this, "terminal", defaultCollapsed = true),
            "usage" to SidebarLayoutPreferences.isTabSidebarCollapsed(this, "usage", defaultCollapsed = true),
            "settings" to SidebarLayoutPreferences.isTabSidebarCollapsed(this, "settings", defaultCollapsed = false),
        )

        if (savedInstanceState != null) {
            savedInstanceState.getString("state_current_screen")?.takeIf { it.isNotBlank() }?.let {
                currentScreen = it
            }
            savedInstanceState.getString("state_settings_tab")?.takeIf { it.isNotBlank() }?.let {
                selectedSettingsTab = it
            }
            savedInstanceState.getString("state_active_session_id")?.takeIf { it.isNotBlank() }?.let {
                activeSessionId = it
            }
            val savedPort = savedInstanceState.getInt("state_preview_port", -1)
            if (savedPort in 1..65535) {
                previewPort = savedPort
            }
            savedInstanceState.getString("state_preview_path")?.takeIf { it.isNotBlank() }?.let {
                previewPath = it
            }
        }

        handleNotificationIntent(intent)
        requestPostNotificationsPermissionOnFirstUse()

        AgentNotificationCenter.ensureChannel(this)
        AgentNotificationCenter.onGlobalEventListener = { json ->
            handleGlobalEventFromCenter(json)
        }
        AgentNotificationCenter.onApprovalResolvedListener = { approvalId, _ ->
            pendingApprovals = pendingApprovals.filterNot { it.approvalId == approvalId }
        }

        AgentRunService.onStopTriggeredListener = {
            sessionState = "idle"
            sessionStatusDetail = ""
            updateSessionInLocalLists(activeSessionId) {
                if (it.state == "running" || it.state == "stopping") it.copy(state = "idle") else it
            }
        }

        setContent {
            AppTheme(
                settings = themeSettings,
                onPaletteApplied = { pal ->
                    val statusStyle = if (pal.isDark) {
                        SystemBarStyle.dark(pal.bg.toArgb())
                    } else {
                        SystemBarStyle.light(pal.bg.toArgb(), pal.hairline.toArgb())
                    }
                    val navStyle = if (pal.isDark) {
                        SystemBarStyle.dark(pal.panelBg.toArgb())
                    } else {
                        SystemBarStyle.light(pal.panelBg.toArgb(), pal.hairline.toArgb())
                    }
                    enableEdgeToEdge(statusBarStyle = statusStyle, navigationBarStyle = navStyle)
                },
            ) {
                // Khởi tạo listState theo từng phiên; nếu đã khôi phục từ bộ đệm thì mở thẳng ở đáy.
                val listState = remember(activeSessionId) {
                    val rows = buildTimelineDisplayRows(timeline)
                    if (rows.isEmpty()) {
                        LazyListState()
                    } else {
                        LazyListState(
                            firstVisibleItemIndex = rows.lastIndex,
                            firstVisibleItemScrollOffset = Int.MAX_VALUE,
                        )
                    }
                }

                BackHandler(enabled = currentScreen != "chat") {
                    currentScreen = "chat"
                }

                // Đồng bộ phiên đang mở trên màn hình để AgentNotificationCenter không bắn thông báo trùng
                LaunchedEffect(isActivityResumed, currentScreen, activeSessionId) {
                    val onScreen = if (isActivityResumed && currentScreen == "chat") activeSessionId else null
                    AgentNotificationCenter.setOnScreenSession(onScreen)
                }

                // Làm mới cài đặt daemon khi ứng dụng ON_RESUME và mỗi khi mở màn hình Chat
                DisposableEffect(this@MainActivity) {
                    val observer = LifecycleEventObserver { _, event ->
                        if (event == Lifecycle.Event.ON_RESUME) {
                            refreshDaemonSettings()
                        }
                    }
                    this@MainActivity.lifecycle.addObserver(observer)
                    onDispose {
                        this@MainActivity.lifecycle.removeObserver(observer)
                    }
                }

                LaunchedEffect(currentScreen) {
                    if (currentScreen == "chat") {
                        refreshDaemonSettings()
                    }
                }

                // Tự động cuộn xuống cuối khi có tin nhắn, bước công cụ, câu hỏi, kế hoạch hoặc agent phụ mới
                val lastItemKey = timeline.lastOrNull()?.let {
                    "${it.id}-${(it as? TimelineItem.AssistantMessage)?.text?.length ?: 0}-${(it as? TimelineItem.ToolStep)?.isDone}-${(it as? TimelineItem.AgentQuestion)?.resolved}-${(it as? TimelineItem.PlanProposal)?.resolved}-${(it as? TimelineItem.SubagentTask)?.let { st -> "${st.status}-${st.childItems.size}-${st.toolUses}-${st.resultReceived}" }}"
                }
                // Chỉ bám đáy khi người dùng đang ở cuối danh sách. Kéo lên để đọc thì thôi bám;
                // kéo (hoặc bấm "Xuống cuối") về tận đáy thì bám lại.
                var followBottom by remember { mutableStateOf(true) }
                var followSessionId by remember { mutableStateOf<String?>(null) }
                val chatDragged = listState.interactionSource.collectIsDraggedAsState()
                LaunchedEffect(listState) {
                    snapshotFlow { listState.canScrollForward to chatDragged.value }
                        .collect { (canScrollDown, dragging) ->
                            if (dragging) {
                                followBottom = false
                            } else if (!canScrollDown) {
                                followBottom = true
                            }
                        }
                }
                LaunchedEffect(lastItemKey, activeSessionId) {
                    if (activeSessionId != followSessionId) {
                        // Mở phiên khác: luôn bắt đầu ở cuối.
                        followSessionId = activeSessionId
                        followBottom = true
                    }
                    // Người dùng vừa gửi tin: đưa về cuối để thấy câu trả lời.
                    if (timeline.lastOrNull() is TimelineItem.UserMessage) followBottom = true
                    if (timeline.isEmpty() || !followBottom || chatDragged.value) return@LaunchedEffect
                    // Danh sách hiển thị gộp các bước công cụ nên ít hàng hơn timeline.
                    val target = (buildTimelineDisplayRows(timeline).size - 1).coerceAtLeast(0)
                    // Nhảy tới tận đáy (cả khi tin cuối dài hơn màn hình); không dùng hiệu ứng
                    // để khỏi giành cử chỉ với ngón tay người dùng.
                    listState.scrollToItem(target, Int.MAX_VALUE)
                }

                val activeSession = sessions.find { it.id == activeSessionId }
                val activeSessionAgent = activeSession?.agent?.ifEmpty { selectedAgent } ?: selectedAgent
                val activeSessionCwd = activeSession?.cwd?.ifEmpty { selectedProjectPath } ?: selectedProjectPath
                val activeSessionModel = activeSession?.model.orEmpty()
                val activeSessionEffort = activeSession?.effort.orEmpty()
                val activeSessionPermissionMode = activeSession?.permissionMode
                val activeSessionAutoCompact = activeSession?.autoCompact
                    ?: daemonSettings.autoCompactByAgent[activeSessionAgent]
                    ?: daemonSettings.autoCompact
                val activeSessionAutoCompactThreshold = if (activeSessionAutoCompact.enabled) {
                    activeSessionAutoCompact.thresholdPercent
                } else {
                    null
                }
                val activeSessionContextUsage = remember(timeline, activeSessionAutoCompactThreshold) {
                    resolveSessionContextUsage(timeline, activeSessionAutoCompactThreshold)
                }
                var pendingOpenContextPopover by remember { mutableStateOf(false) }
                var pendingOpenModelPicker by remember { mutableStateOf(false) }
                val activeTitle = activeSession?.title
                    ?: if (activeSessionId != null) {
                        "Phiên #${activeSessionId!!.take(6)}"
                    } else {
                        "Phiên ${agentVisualFor(activeSessionAgent).displayName}"
                    }

                val runningCount = sessions.count { it.state == "running" || it.state == "stopping" }

                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(ObsidianBg)
                        .statusBarsPadding()
                        .navigationBarsPadding()
                        .imePadding()
                        .onPreviewKeyEvent { event ->
                            if (event.type != KeyEventType.KeyDown) {
                                return@onPreviewKeyEvent false
                            }
                            val ctrlOrMeta = event.isCtrlPressed || event.isMetaPressed
                            when {
                                ctrlOrMeta && event.key == Key.K -> {
                                    showCommandPalette = !showCommandPalette
                                    true
                                }
                                ctrlOrMeta && event.isShiftPressed && event.key == Key.B -> {
                                    setRailHiddenState(!railHidden)
                                    true
                                }
                                ctrlOrMeta && !event.isShiftPressed && event.key == Key.B -> {
                                    toggleSidePanelForScreen(currentScreen)
                                    true
                                }
                                !ctrlOrMeta && event.isShiftPressed && event.key == Key.Tab && currentScreen == "chat" -> {
                                    val effectiveMode = activeSessionPermissionMode ?: daemonSettings.permissionMode
                                    val nextMode = cycleNextPermissionMode(effectiveMode)
                                    applySessionPermissionMode(nextMode)
                                    true
                                }
                                else -> false
                            }
                        },
                ) {
                    val showLeftRail = maxWidth >= 560.dp

                    Column(Modifier.fillMaxSize()) {
                        Row(Modifier.weight(1f).fillMaxWidth()) {
                            if (showLeftRail) {
                                AnimatedVisibility(
                                    visible = !railHidden,
                                    enter = expandHorizontally(animationSpec = tween(180)) + fadeIn(animationSpec = tween(180)),
                                    exit = shrinkHorizontally(animationSpec = tween(180)) + fadeOut(animationSpec = tween(180)),
                                ) {
                                    Row(Modifier.fillMaxHeight()) {
                                        AppNavigationRail(
                                            currentScreen = currentScreen,
                                            healthOk = healthStatus?.ok == true,
                                            runningCount = runningCount,
                                            onNavigate = { dest -> handleRailNavigate(dest) },
                                            onOpenCommandPalette = { showCommandPalette = true },
                                            onLongPressActiveItem = { setRailHiddenState(true) },
                                        )
                                        VDivider()
                                    }
                                }
                                if (railHidden) {
                                    // Tay kéo rộng 28dp (width ngoài thắng width 20dp bên trong) + dải trong suốt
                                    // 16dp quanh vạch tay kéo (cao 160dp) = vùng chạm 44dp; mép còn lại chỉ nhận vuốt.
                                    HiddenRailEdgeHandle(
                                        onRestoreRail = { setRailHiddenState(false) },
                                        modifier = Modifier
                                            .width(RailHandleWidth)
                                            .railRestoreSwipe { setRailHiddenState(false) },
                                    )
                                }
                            }

                            Box(
                                Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .then(
                                        if (showLeftRail && railHidden) {
                                            Modifier.railEdgeSwipeObserver { setRailHiddenState(false) }
                                        } else {
                                            Modifier
                                        },
                                    ),
                            ) {
                                // Mỗi màn giữ trạng thái rememberSaveable (tab, nháp) khi rời đi rồi quay lại.
                                // Cả nhóm cài đặt dùng chung một khoá để đổi mục không dựng lại cả hub.
                                val screenKey = normalizeSidebarTabKey(currentScreen)
                                val liveSettingsTab = when (currentScreen) {
                                    "settings" -> selectedSettingsTab
                                    "agents", "mcp", "skills", "plugins", "github", "schedules" -> currentScreen
                                    else -> null
                                }
                                var lastSettingsTab by remember { mutableStateOf(selectedSettingsTab) }
                                SideEffect { if (liveSettingsTab != null) lastSettingsTab = liveSettingsTab }
                                val screenStateHolder = rememberSaveableStateHolder()
                                Crossfade(
                                    targetState = screenKey,
                                    animationSpec = tween(120),
                                    label = "screen",
                                ) { screen ->
                                    screenStateHolder.SaveableStateProvider(screen) {
                                    when (screen) {
                                        "files" -> ExplorerScreen(
                                            daemonUrl = daemonUrl,
                                            daemonToken = daemonToken,
                                            selectedProjectPath = selectedProjectPath,
                                            projects = projects,
                                            sidePanelCollapsed = isSidePanelCollapsed("files"),
                                            onToggleSidePanel = { toggleSidePanelForScreen("files") },
                                            pendingOpenFilePath = pendingOpenFilePath,
                                            onConsumePendingOpenFile = { pendingOpenFilePath = null },
                                            onSelectProjectPath = { path -> switchSharedProject(path) },
                                            onOpenTerminalAt = { cwd -> openTerminalAtDirectory(cwd) },
                                            onAskAgentAboutFile = { filePath -> askAgentAboutFile(filePath) },
                                            onOpenCommandPalette = { showCommandPalette = true },
                                        )

                                        "git" -> GitScreen(
                                            daemonUrl = daemonUrl,
                                            daemonToken = daemonToken,
                                            selectedProjectPath = selectedProjectPath,
                                            projects = projects,
                                            selectedAgentId = selectedAgent,
                                            sidePanelCollapsed = isSidePanelCollapsed("git"),
                                            onToggleSidePanel = { toggleSidePanelForScreen("git") },
                                            refreshTrigger = jobRefreshCounter,
                                            onSelectProjectPath = { path -> switchSharedProject(path) },
                                            onOpenFileInExplorer = { filePath ->
                                                pendingOpenFilePath = filePath
                                                currentScreen = "files"
                                            },
                                            onOpenJob = { job, title ->
                                                activeJob = job
                                                activeJobTitle = title
                                            },
                                            onOpenCommandPalette = { showCommandPalette = true },
                                        )

                                        "terminal" -> TerminalScreen(
                                            daemonUrl = daemonUrl,
                                            daemonToken = daemonToken,
                                            selectedProjectPath = selectedProjectPath,
                                            projectRoot = selectedProjectPath,
                                            projects = projects,
                                            sidePanelCollapsed = isSidePanelCollapsed("terminal"),
                                            onToggleSidePanel = { toggleSidePanelForScreen("terminal") },
                                            pendingTerminalCwd = pendingTerminalCwd,
                                            onConsumePendingTerminalCwd = { pendingTerminalCwd = null },
                                            onSelectProjectPath = { path: String -> switchSharedProject(path) },
                                            onOpenPreview = { port: Int, path: String -> openPreviewAt(port, path) },
                                            onOpenCommandPalette = { showCommandPalette = true },
                                        )

                                        "usage" -> UsageScreen(
                                            daemonUrl = daemonUrl,
                                            daemonToken = daemonToken,
                                            sessionTitle = sessions.find { it.id == activeSessionId }?.title ?: "",
                                            sessionAgent = sessions.find { it.id == activeSessionId }?.agent ?: "",
                                            sessionTurns = timeline.filterIsInstance<TimelineItem.TurnResult>(),
                                            sessionAutoCompactThresholdPercent = if (activeSessionAutoCompact.enabled) {
                                                activeSessionAutoCompact.thresholdPercent
                                            } else {
                                                null
                                            },
                                            sidePanelCollapsed = isSidePanelCollapsed("usage"),
                                            onToggleSidePanel = { toggleSidePanelForScreen("usage") },
                                            onOpenPreview = { port, path -> openPreviewAt(port, path) },
                                            onOpenCommandPalette = { showCommandPalette = true },
                                        )

                                        "preview" -> PreviewScreen(
                                            daemonUrl = daemonUrl,
                                            daemonToken = daemonToken,
                                            initialPort = previewPort,
                                            initialPath = previewPath,
                                            pendingPreviewTarget = pendingPreviewTarget,
                                            onConsumePendingPreviewTarget = { pendingPreviewTarget = null },
                                            fileChangeReloadTick = fileChangeReloadTick,
                                            onOpenCommandPalette = { showCommandPalette = true },
                                        )

                                        "settings" -> {
                                            val effectiveTab = liveSettingsTab ?: lastSettingsTab
                                            SettingsHubScreen(
                                                selectedTabId = effectiveTab,
                                                onSelectTab = { tabId ->
                                                    selectedSettingsTab = tabId
                                                    if (currentScreen != "settings") {
                                                        currentScreen = "settings"
                                                    }
                                                },
                                                daemonUrl = daemonUrl,
                                                daemonToken = daemonToken,
                                                tokenFilePath = File(filesDir, "token").absolutePath,
                                                healthStatus = healthStatus,
                                                agentDetails = agentDetails,
                                                loadingAgents = loadingAgents,
                                                selectedDefaultAgentId = selectedAgent,
                                                checkingHealth = checkingHealth,
                                                canDrawOverlays = canDrawOverlays,
                                                themeSettings = themeSettings,
                                                daemonSettings = daemonSettings,
                                                jobRefreshCounter = jobRefreshCounter,
                                                selectedProjectPath = selectedProjectPath,
                                                activeSessionId = activeSessionId,
                                                sessions = sessions,
                                                projects = projects,
                                                sidePanelCollapsed = isSidePanelCollapsed("settings"),
                                                onToggleSidePanel = { toggleSidePanelForScreen("settings") },
                                                onOpenSession = { targetSessionId ->
                                                    openSessionByIdFromSchedule(targetSessionId)
                                                },
                                                onBackToChat = { currentScreen = "chat" },
                                                onRefreshAgents = { refreshAgentsDetail() },
                                                onAgentsUpdated = { updated -> agentDetails = updated },
                                                onSelectDefaultAgent = { agId -> selectDefaultAgent(agId) },
                                                onStartSessionWithAgent = { agId, model ->
                                                    selectDefaultAgent(agId)
                                                    currentScreen = "chat"
                                                    createNewSessionAndSwitch(
                                                        cwd = selectedProjectPath,
                                                        agentId = agId,
                                                        model = model,
                                                    )
                                                },
                                                onOpenJob = { job, title ->
                                                    activeJob = job
                                                    activeJobTitle = title
                                                },
                                                onUpdateThemeSettings = { newTheme ->
                                                    themeSettings = newTheme
                                                    AppThemeState.save(this@MainActivity, newTheme)
                                                },
                                                onUpdateDaemonSettings = { newDaemonSettings ->
                                                    val modeChanged = newDaemonSettings.permissionMode != daemonSettings.permissionMode
                                                    daemonSettings = newDaemonSettings
                                                    lastLoadedDaemonPermissionMode = newDaemonSettings.permissionMode
                                                    if (modeChanged && activeSessionId != null) {
                                                        val sid = activeSessionId!!
                                                        updateSessionInLocalLists(sid) { it.copy(permissionMode = null) }
                                                        val url = daemonUrl
                                                        val token = daemonToken
                                                        ioScope.launch {
                                                            withContext(Dispatchers.IO) {
                                                                DaemonApi.updateSession(
                                                                    baseUrl = url,
                                                                    token = token,
                                                                    sessionId = sid,
                                                                    clearPermissionMode = true,
                                                                )
                                                            }
                                                        }
                                                    }
                                                    DaemonConfig.saveNotifyOnDone(
                                                        this@MainActivity,
                                                        newDaemonSettings.notifyOnDone,
                                                    )
                                                    if (newDaemonSettings.defaultAgent.isNotEmpty()) {
                                                        selectedAgent = newDaemonSettings.defaultAgent
                                                        DaemonConfig.saveSelectedAgent(
                                                            this@MainActivity,
                                                            newDaemonSettings.defaultAgent,
                                                        )
                                                    }
                                                },
                                                onOpenOverlayPermission = { openOverlayPermissionSettings() },
                                                onSaveAndCheckHealth = { newUrl, newToken ->
                                                    val cleanUrl = newUrl.trim().trimEnd('/').ifEmpty { DaemonConfig.DEFAULT_URL }
                                                    val cleanToken = newToken.trim()
                                                    val connectionChanged = cleanUrl != daemonUrl || cleanToken != daemonToken
                                                    daemonUrl = cleanUrl
                                                    daemonToken = cleanToken
                                                    DaemonConfig.saveConfig(this@MainActivity, cleanUrl, cleanToken)
                                                    if (connectionChanged) {
                                                        clearSessionTimelineCache(resetActive = true)
                                                    }
                                                    refreshAll(forceReconnectSse = true)
                                                },
                                                onReloadFileToken = {
                                                    val fileTok = DaemonConfig.readTokenFromFileOnly(this@MainActivity)
                                                    if (fileTok.isNotEmpty()) {
                                                        val tokenChanged = fileTok != daemonToken
                                                        daemonToken = fileTok
                                                        DaemonConfig.saveConfig(this@MainActivity, daemonUrl, fileTok)
                                                        if (tokenChanged) {
                                                            clearSessionTimelineCache(resetActive = true)
                                                        }
                                                        refreshAll(forceReconnectSse = true)
                                                    }
                                                    fileTok
                                                },
                                            )
                                        }

                                        else -> {
                                            val chatSessionId = activeSessionId
                                            ChatWorkspaceScreen(
                                            daemonUrl = daemonUrl,
                                            daemonToken = daemonToken,
                                            projects = projects,
                                            activeSessionId = activeSessionId,
                                            activeSessionTitle = activeTitle,
                                            activeSessionCwd = activeSessionCwd,
                                            activeSessionAgentId = activeSessionAgent,
                                            activeSessionModel = activeSessionModel,
                                            activeSessionEffort = activeSessionEffort,
                                            activeSessionPermissionMode = activeSessionPermissionMode,
                                            defaultPermissionMode = daemonSettings.permissionMode,
                                            sidePanelCollapsed = isSidePanelCollapsed("chat"),
                                            onToggleSidePanel = { toggleSidePanelForScreen("chat") },
                                            selectedProjectPath = selectedProjectPath,
                                            selectedAgentId = selectedAgent,
                                            sessionState = sessionState,
                                            sessionStatusDetail = sessionStatusDetail,
                                            timeline = timeline,
                                            listState = listState,
                                            agents = healthStatus?.agents ?: agentDetails.map { it.toAgentInfo() },
                                            agentDetails = agentDetails,
                                            searchResults = searchResults,
                                            searchingContent = searchingContent,
                                            searchContentError = searchContentError,
                                            historyLoading = historyLoading,
                                            sessionModelError = sessionModelError,
                                            onClearSessionModelError = { sessionModelError = null },
                                            sseConnected = sseConnected,
                                            sseReconnecting = sseReconnecting,
                                            healthOk = healthStatus?.ok == true,
                                            screenThumb = screenThumb,
                                            screenFull = screenFull,
                                            screenLoading = screenLoading,
                                            screenUpdatedLabel = screenUpdatedLabel,
                                            onSelectSession = { s -> selectSession(s.id, s.cwd) },
                                            onSelectProjectPath = { path -> switchSharedProject(path) },
                                            onSelectAgent = { agentId ->
                                                selectDefaultAgent(agentId)
                                            },
                                            onCreateSession = { cwd, agId, model, onResult ->
                                                createNewSessionAndSwitch(
                                                    cwd = cwd,
                                                    agentId = agId,
                                                    model = model,
                                                    onCreated = onResult?.let { cb -> { _: String -> cb(null) } },
                                                    onFailed = onResult,
                                                )
                                            },
                                            onAddProject = { path -> addProjectFolder(path) },
                                            onTogglePinProject = { proj -> togglePinProject(proj) },
                                            onRemoveProject = { proj -> removeProjectFolder(proj) },
                                            onRenameSession = { sess, newTitle -> renameSession(sess, newTitle) },
                                            onTogglePinSession = { sess -> togglePinSession(sess) },
                                            onDeleteSession = { sess -> deleteSession(sess) },
                                            onSearchContent = { query -> searchSessionsContent(query) },
                                            onClearSearchContent = {
                                                searchResults = null
                                                searchContentError = null
                                            },
                                            onSendMessage = { text, attachments ->
                                                sendUserMessage(text, attachments)
                                            },
                                            onStopSession = { stopActiveSession() },
                                            onRefreshScreen = { fullRes -> refreshScreenThumbnail(fullRes) },
                                            onOpenAgentsPage = {
                                                selectedSettingsTab = "agents"
                                                currentScreen = "settings"
                                            },
                                            onOpenSettings = {
                                                selectedSettingsTab = "connection"
                                                currentScreen = "settings"
                                            },
                                            prefillDraftText = prefillChatDraft,
                                            onConsumePrefillDraft = { prefillChatDraft = null },
                                            onOpenTerminalAtProject = { cwd -> openTerminalAtDirectory(cwd) },
                                            onOpenCommandPalette = { showCommandPalette = true },
                                            onChangeModelFromSlash = { agId, newModel ->
                                                applySlashModelSelection(agId, newModel)
                                            },
                                            onSelectSessionPermissionMode = { modeOrNull ->
                                                applySessionPermissionMode(modeOrNull)
                                            },
                                            onApplySessionModelEffort = { agId, modId, eff ->
                                                applySessionModelAndEffort(agId, modId, eff)
                                            },
                                            onSetAgentDefaultModelEffort = { agId, modId, eff ->
                                                applyAgentDefaultModelAndEffort(agId, modId, eff)
                                            },
                                            onRefreshAgentModels = { agId ->
                                                refreshSingleAgentModels(agId)
                                            },
                                            onCompactSession = { sess ->
                                                compactTargetSession(sess.id)
                                            },
                                            onCompactActiveSession = {
                                                activeSessionId?.let { compactTargetSession(it) }
                                            },
                                            queueState = sessionQueueState,
                                            queueBusy = queueBusy,
                                            sessionTodos = activeSessionTodos,
                                            onEnqueueMessage = { text, attachments ->
                                                enqueueUserMessage(text, attachments)
                                            },
                                            onToggleQueuePause = { paused ->
                                                toggleActiveSessionQueuePause(paused)
                                            },
                                            onReorderQueue = { orderedIds ->
                                                reorderActiveSessionQueue(orderedIds)
                                            },
                                            onRemoveQueueItem = { itemId ->
                                                removeActiveSessionQueueItem(itemId)
                                            },
                                            onRemoveQueueItemInSession = { sid, itemId ->
                                                removeSessionQueueItem(sid, itemId)
                                            },
                                            onClearQueue = {
                                                clearActiveSessionQueue()
                                            },
                                            onRunQueueItemNow = { qItem ->
                                                runQueueItemNow(qItem)
                                            },
                                            onChangeReverted = { changeId ->
                                                markChangeRevertedInTimeline(chatSessionId, changeId)
                                            },
                                            onOpenFileInExplorer = { filePath ->
                                                pendingOpenFilePath = filePath
                                                currentScreen = "files"
                                            },
                                            onOpenSchedules = {
                                                selectedSettingsTab = "schedules"
                                                currentScreen = "settings"
                                            },
                                            sessionContextUsage = activeSessionContextUsage,
                                            sessionAutoCompactThresholdPercent = activeSessionAutoCompactThreshold,
                                            pendingOpenContextPopover = pendingOpenContextPopover,
                                            onConsumeOpenContextPopover = { pendingOpenContextPopover = false },
                                            pendingOpenModelPicker = pendingOpenModelPicker,
                                            onConsumeOpenModelPicker = { pendingOpenModelPicker = false },
                                            onQuestionAnswered = { qid, summary ->
                                                markQuestionAnsweredInTimeline(chatSessionId, qid, summary)
                                            },
                                            onPlanDecided = { pid, decision, mode ->
                                                markPlanDecidedInTimeline(chatSessionId, pid, decision, mode)
                                            },
                                        )
                                        }
                                    }
                                    }
                                }

                                // Phần chạm thêm cho tay kéo rail: trong suốt, rộng 16dp, chỉ cao bằng dải quanh vạch
                                // của tay kéo (không phủ hết mép trái nội dung). Vuốt từ mép do railEdgeSwipeObserver lo.
                                if (showLeftRail && railHidden) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.CenterStart)
                                            .width(RailEdgeOverlayWidth)
                                            .height(RailHandleBandHeight)
                                            .clickable { setRailHiddenState(false) }
                                            .semantics {
                                                contentDescription = "Hiện thanh điều hướng"
                                                role = Role.Button
                                            },
                                    )
                                }

                                val notice = appNotice
                                if (notice != null) {
                                    val retry = notice.retry
                                    LaunchedEffect(notice.id) {
                                        delay(10_000)
                                        if (appNotice?.id == notice.id) appNotice = null
                                    }
                                    InlineNotice(
                                        text = notice.message,
                                        kind = NoticeKind.Error,
                                        onDismiss = { appNotice = null },
                                        action = if (retry != null) {
                                            {
                                                AppButton(
                                                    label = "Thử lại",
                                                    onClick = {
                                                        appNotice = null
                                                        retry()
                                                    },
                                                    kind = ButtonKind.Ghost,
                                                    compact = true,
                                                )
                                            }
                                        } else {
                                            null
                                        },
                                        modifier = Modifier
                                            .align(Alignment.BottomCenter)
                                            .padding(16.dp)
                                            .widthIn(max = 560.dp),
                                    )
                                }
                            }
                        }

                        if (!showLeftRail) {
                            HDivider()
                            AppCompactNavigationBar(
                                currentScreen = currentScreen,
                                runningCount = runningCount,
                                onNavigate = { dest -> handleRailNavigate(dest) },
                                onOpenCommandPalette = { showCommandPalette = true },
                            )
                        }
                    }
                }

                // Hộp thoại Command Palette (Ctrl+K hoặc nút kính lúp)
                if (showCommandPalette) {
                    CommandPalette(
                        daemonUrl = daemonUrl,
                        daemonToken = daemonToken,
                        selectedProjectPath = selectedProjectPath,
                        projects = projects,
                        sessions = sessions,
                        onNavigateScreen = { dest -> currentScreen = dest },
                        onJumpToFile = { filePath ->
                            pendingOpenFilePath = filePath
                            currentScreen = "files"
                        },
                        onJumpToProject = { projPath ->
                            switchSharedProject(projPath)
                        },
                        onJumpToSession = { sess ->
                            selectSession(sess.id, sess.cwd)
                            currentScreen = "chat"
                        },
                        onJumpToSettingsSection = { secId ->
                            selectedSettingsTab = secId
                            currentScreen = "settings"
                        },
                        onRunGitPull = { runQuickGitRemoteJob("pull") },
                        onRunGitPush = { runQuickGitRemoteJob("push") },
                        onRunGitFetch = { runQuickGitRemoteJob("fetch") },
                        onOpenTerminalAtProject = { cwd -> openTerminalAtDirectory(cwd) },
                        onCreateNewChatSession = {
                            currentScreen = "chat"
                            createNewSessionAndSwitch(
                                cwd = selectedProjectPath,
                                agentId = selectedAgent,
                            )
                        },
                        onOpenPreview = { port, path ->
                            openPreviewAt(port, path)
                        },
                        onDismiss = { showCommandPalette = false },
                        onOpenContextPopover = {
                            currentScreen = "chat"
                            pendingOpenContextPopover = true
                        },
                        onCompactActiveSession = {
                            currentScreen = "chat"
                            activeSessionId?.let { compactTargetSession(it) }
                        },
                        onOpenModelEffortPicker = {
                            currentScreen = "chat"
                            pendingOpenModelPicker = true
                        },
                    )
                }

                // Hộp thoại phê duyệt công cụ
                val currentApproval = pendingApprovals.firstOrNull()
                if (currentApproval != null) {
                    val approvalSession = sessions.find {
                        it.id == currentApproval.sessionId.ifEmpty { activeSessionId.orEmpty() }
                    }
                    val fallbackApprovalMode = approvalSession?.permissionMode
                        ?.takeIf { it.isNotBlank() }
                        ?: daemonSettings.permissionMode.ifBlank { "auto" }
                    ApprovalBottomSheet(
                        approval = currentApproval,
                        totalPending = pendingApprovals.size,
                        submitting = submittingApproval,
                        fallbackMode = fallbackApprovalMode,
                        onSwitchToBypass = {
                            switchSessionToBypassFromApproval(currentApproval)
                        },
                        onDecision = { decision ->
                            submitApprovalDecision(currentApproval.approvalId, decision)
                        },
                    )
                }

                // Hộp thoại tiến trình Job Sheet (Đăng nhập Agent/GitHub, Cài đặt CLI/Skill/Plugin)
                val currentJob = activeJob
                if (currentJob != null) {
                    JobSheet(
                        daemonUrl = daemonUrl,
                        daemonToken = daemonToken,
                        initialJob = currentJob,
                        title = activeJobTitle,
                        onJobFinished = {
                            jobRefreshCounter++
                            refreshAgentsDetail()
                            refreshHealthOnly()
                        },
                        onDismiss = {
                            activeJob = null
                            jobRefreshCounter++
                            refreshAgentsDetail()
                            refreshHealthOnly()
                        },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleNotificationIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        isActivityResumed = true
        canDrawOverlays = Settings.canDrawOverlays(this)
        AgentRunService.refreshOverlayIfRunning()
        val latestToken = DaemonConfig.loadToken(this)
        val tokenChanged = latestToken != daemonToken && latestToken.isNotEmpty()
        if (tokenChanged) {
            daemonToken = latestToken
            clearSessionTimelineCache(resetActive = true)
        }
        AgentNotificationCenter.setOnScreenSession(if (currentScreen == "chat") activeSessionId else null)
        AgentNotificationCenter.acquireHolder(
            holderId = "activity",
            context = this,
            baseUrl = daemonUrl,
            token = daemonToken,
            forceReconnect = tokenChanged,
        )
        refreshAll(forceReconnectSse = tokenChanged || sseStream == null)
    }

    override fun onPause() {
        isActivityResumed = false
        AgentNotificationCenter.setOnScreenSession(null)
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("state_current_screen", currentScreen)
        outState.putString("state_settings_tab", selectedSettingsTab)
        outState.putString("state_active_session_id", activeSessionId)
        outState.putInt("state_preview_port", previewPort)
        outState.putString("state_preview_path", previewPath)
    }

    override fun onDestroy() {
        isActivityResumed = false
        AgentNotificationCenter.setOnScreenSession(null)
        AgentNotificationCenter.onGlobalEventListener = null
        AgentNotificationCenter.onApprovalResolvedListener = null
        AgentNotificationCenter.releaseHolder("activity")
        AgentRunService.onStopTriggeredListener = null
        replayHandler.removeCallbacks(replayCapFlush)
        sessionTimelineCache.clear()
        sseStream?.stop()
        sseStream = null
        ioScope.cancel()
        super.onDestroy()
    }

    private fun requestPostNotificationsPermissionOnFirstUse() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            AgentNotificationPermission.shouldRequestOnFirstUse(this)
        ) {
            try {
                postNotificationsPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } catch (_: Exception) {
            }
        }
    }

    private fun handleNotificationIntent(intent: Intent?) {
        val openSessionId = intent?.getStringExtra(AgentNotificationCenter.EXTRA_OPEN_SESSION_ID)?.trim().orEmpty()
        if (openSessionId.isNotEmpty()) {
            intent?.removeExtra(AgentNotificationCenter.EXTRA_OPEN_SESSION_ID)
            pendingNotificationSessionId = openSessionId
            currentScreen = "chat"
            val matched = sessions.find { it.id == openSessionId }
            if (matched != null) {
                pendingNotificationSessionId = null
                selectSession(matched.id, matched.cwd)
            }
        }
    }

    private fun handleGlobalEventFromCenter(json: JSONObject) {
        val type = json.optString("type", "").trim()
        when (type) {
            "session_state" -> {
                val id = json.optString("id").ifEmpty { json.optString("sessionId") }.trim()
                val state = json.optString("state", "").trim()
                val title = json.optString("title", "").trim()
                if (id.isNotEmpty()) {
                    updateSessionInLocalLists(id) { prev ->
                        prev.copy(
                            state = state.ifEmpty { prev.state },
                            title = title.ifEmpty { prev.title },
                            updatedAt = nowIsoString(),
                        )
                    }
                    if (id == activeSessionId && state.isNotEmpty()) {
                        sessionState = state
                    }
                    if (state == "running") {
                        AgentRunService.startForSession(
                            context = this,
                            sessionId = id,
                            afterSeq = 0,
                            assumeRunning = false,
                        )
                    }
                }
            }

            "approval", "approval_request" -> {
                val approvalId = json.optString("approvalId").ifEmpty { json.optString("id") }.trim()
                val mode = json.optString("mode", json.optString("permissionMode", "")).trim()
                val reqSessionId = json.optString("sessionId", "").trim()
                if (approvalId.isNotEmpty() && (mode.isNotEmpty() || reqSessionId.isNotEmpty())) {
                    pendingApprovals = pendingApprovals.map { existing ->
                        if (existing.approvalId == approvalId) {
                            existing.copy(
                                mode = mode.ifEmpty { existing.mode },
                                sessionId = reqSessionId.ifEmpty { existing.sessionId },
                            )
                        } else {
                            existing
                        }
                    }
                }
                syncPendingApprovals()
            }

            "turn_done" -> {
                val id = json.optString("sessionId").ifEmpty { json.optString("id") }.trim()
                val title = json.optString("title", "").trim()
                if (id.isNotEmpty()) {
                    updateSessionInLocalLists(id) { prev ->
                        prev.copy(
                            state = "idle",
                            title = title.ifEmpty { prev.title },
                            updatedAt = nowIsoString(),
                        )
                    }
                }
            }

            "error" -> {
                val id = json.optString("sessionId").ifEmpty { json.optString("id") }.trim()
                if (id.isNotEmpty()) {
                    updateSessionInLocalLists(id) { prev ->
                        prev.copy(state = "error", updatedAt = nowIsoString())
                    }
                }
            }
        }
    }

    private fun applySlashModelSelection(agentId: String, chosenModel: String) {
        val cleanModel = chosenModel.trim()
        if (cleanModel.isEmpty()) return
        val url = daemonUrl
        val token = daemonToken
        agentDetails = agentDetails.map {
            if (it.id.equals(agentId, ignoreCase = true)) it.copy(defaultModel = cleanModel) else it
        }
        updateSessionInLocalLists(activeSessionId) { it.copy(model = cleanModel) }
        ioScope.launch {
            withContext(Dispatchers.IO) {
                DaemonApi.updateAgentDefaultModel(url, token, agentId, cleanModel)
            }
            if (timeline.isNotEmpty()) {
                createNewSessionAndSwitch(
                    cwd = selectedProjectPath,
                    agentId = agentId,
                    model = cleanModel,
                )
            }
        }
    }

    // ───────────────────────────── v6: Thanh bên thu gọn, Chế độ quyền, Model/Effort & Tự thu gọn ─────────────────────────────

    private fun normalizeSidebarTabKey(screen: String): String = when (screen) {
        "settings", "agents", "mcp", "skills", "plugins", "github", "schedules" -> "settings"
        else -> screen
    }

    private fun isSidePanelCollapsed(screen: String): Boolean {
        val key = normalizeSidebarTabKey(screen)
        val defaultCollapsed = key == "terminal" || key == "usage"
        return sidePanelCollapsedByTab[key] ?: defaultCollapsed
    }

    private fun setSidePanelCollapsed(screen: String, collapsed: Boolean) {
        val key = normalizeSidebarTabKey(screen)
        sidePanelCollapsedByTab = sidePanelCollapsedByTab.toMutableMap().apply { put(key, collapsed) }
        SidebarLayoutPreferences.setTabSidebarCollapsed(this, key, collapsed)
    }

    private fun toggleSidePanelForScreen(screen: String = currentScreen) {
        setSidePanelCollapsed(screen, !isSidePanelCollapsed(screen))
    }

    private fun setRailHiddenState(hidden: Boolean) {
        railHidden = hidden
        SidebarLayoutPreferences.setRailHidden(this, hidden)
    }

    private fun handleRailNavigate(dest: String) {
        val currentGroup = normalizeSidebarTabKey(currentScreen)
        val destGroup = normalizeSidebarTabKey(dest)
        if (currentGroup == destGroup) {
            toggleSidePanelForScreen(destGroup)
        } else {
            // Giữ lựa chọn thu/mở bảng bên đã lưu của màn đích (C34).
            currentScreen = dest
        }
    }

    private fun switchSessionToBypassFromApproval(approval: ApprovalItem) {
        val targetSessionId = approval.sessionId.trim().ifEmpty { activeSessionId.orEmpty() }
        if (targetSessionId.isNotEmpty()) {
            updateSessionInLocalLists(targetSessionId) { it.copy(permissionMode = "bypass") }
            val url = daemonUrl
            val token = daemonToken
            ioScope.launch {
                val res = withContext(Dispatchers.IO) {
                    DaemonApi.updateSession(
                        baseUrl = url,
                        token = token,
                        sessionId = targetSessionId,
                        permissionMode = "bypass",
                        clearPermissionMode = false,
                    )
                }
                res.onFailure { err ->
                    val msg = "Không đổi được chế độ quyền của phiên: ${err.message}"
                    if (targetSessionId == activeSessionId) appendLocalError(msg) else showAppNotice(msg)
                    refreshProjectsAndSessions()
                }
            }
        } else {
            applySessionPermissionMode("bypass")
        }
        pendingApprovals = pendingApprovals.map {
            if (it.approvalId == approval.approvalId || (targetSessionId.isNotEmpty() && it.sessionId == targetSessionId)) {
                it.copy(mode = "bypass")
            } else {
                it
            }
        }
        submitApprovalDecision(approval.approvalId, "allow")
    }

    private fun applySessionPermissionMode(modeOrNull: String?) {
        val sid = activeSessionId
        val url = daemonUrl
        val token = daemonToken
        if (sid != null) {
            updateSessionInLocalLists(sid) { it.copy(permissionMode = modeOrNull) }
            ioScope.launch {
                val res = withContext(Dispatchers.IO) {
                    DaemonApi.updateSession(
                        baseUrl = url,
                        token = token,
                        sessionId = sid,
                        permissionMode = modeOrNull,
                        clearPermissionMode = modeOrNull == null,
                    )
                }
                res.onFailure { err ->
                    val msg = "Không đổi được chế độ quyền của phiên: ${err.message}"
                    if (sid == activeSessionId) appendLocalError(msg) else showAppNotice(msg)
                    refreshProjectsAndSessions()
                }
            }
        } else if (modeOrNull != null) {
            val updated = daemonSettings.copy(permissionMode = modeOrNull)
            daemonSettings = updated
            ioScope.launch {
                withContext(Dispatchers.IO) {
                    DaemonApi.updateSettings(url, token, permissionMode = modeOrNull)
                }
            }
        }
    }

    private fun applySessionModelAndEffort(agentId: String, modelId: String, effort: String) {
        val cleanAgent = agentId.trim().lowercase().ifEmpty { selectedAgent }
        val cleanModel = modelId.trim()
        val cleanEffort = effort.trim().lowercase()
        val url = daemonUrl
        val token = daemonToken

        sessionModelError = null
        selectDefaultAgent(cleanAgent)
        val current = sessions.find { it.id == activeSessionId }
        if (current != null && current.agent.equals(cleanAgent, ignoreCase = true)) {
            updateSessionInLocalLists(current.id) {
                it.copy(
                    model = cleanModel.ifEmpty { it.model },
                    effort = cleanEffort.ifEmpty { it.effort },
                )
            }
            ioScope.launch {
                val res = withContext(Dispatchers.IO) {
                    DaemonApi.updateSession(
                        baseUrl = url,
                        token = token,
                        sessionId = current.id,
                        model = cleanModel.takeIf { it.isNotEmpty() },
                        effort = cleanEffort.takeIf { it.isNotEmpty() },
                    )
                }
                res.onFailure { err ->
                    val msg = "Không áp dụng được model/mức suy nghĩ cho phiên: ${err.message}"
                    if (current.id == activeSessionId) {
                        sessionModelError = "Không áp dụng được cho phiên: ${err.message ?: "lỗi không rõ"}. Chọn lại để thử lại."
                        appendLocalError(msg)
                    } else {
                        showAppNotice(msg)
                    }
                }
            }
        } else {
            createNewSessionAndSwitch(
                cwd = selectedProjectPath,
                agentId = cleanAgent,
                model = cleanModel,
                effort = cleanEffort,
            )
        }
    }

    private fun applyAgentDefaultModelAndEffort(agentId: String, modelId: String, effort: String) {
        val cleanAgent = agentId.trim().lowercase()
        val cleanModel = modelId.trim()
        val cleanEffort = effort.trim().lowercase()
        if (cleanAgent.isEmpty()) return
        val url = daemonUrl
        val token = daemonToken

        agentDetails = agentDetails.map { ag ->
            if (ag.id.equals(cleanAgent, ignoreCase = true)) {
                ag.copy(
                    defaultModel = cleanModel.ifEmpty { ag.defaultModel },
                    defaultEffort = cleanEffort.ifEmpty { ag.defaultEffort },
                )
            } else {
                ag
            }
        }

        ioScope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.updateAgentDefaultModel(
                    baseUrl = url,
                    token = token,
                    agentId = cleanAgent,
                    defaultModel = cleanModel,
                    defaultEffort = cleanEffort.takeIf { it.isNotEmpty() },
                )
            }
            res.onSuccess {
                refreshAgentsDetail()
            }.onFailure { err ->
                appendLocalError("Không lưu được model mặc định cho $cleanAgent: ${err.message}")
            }
        }
    }

    private fun refreshSingleAgentModels(agentId: String) {
        val cleanAgent = agentId.trim().lowercase()
        if (cleanAgent.isEmpty()) return
        val url = daemonUrl
        val token = daemonToken
        loadingAgents = true
        ioScope.launch {
            withContext(Dispatchers.IO) {
                DaemonApi.refreshAgentModels(url, token, cleanAgent)
            }
            refreshAgentsDetail()
        }
    }

    private fun compactTargetSession(sessionId: String) {
        val cleanId = sessionId.trim()
        if (cleanId.isEmpty()) return
        val url = daemonUrl
        val token = daemonToken
        if (cleanId == activeSessionId) {
            sessionState = "compacting"
            sessionStatusDetail = "Đang thu gọn ngữ cảnh…"
        }
        ioScope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.compactSession(url, token, cleanId)
            }
            res.onFailure { err ->
                val msg = "Không thu gọn được ngữ cảnh: ${err.message}"
                if (cleanId == activeSessionId) {
                    if (sessionState == "compacting") {
                        sessionState = "idle"
                        sessionStatusDetail = ""
                    }
                    appendLocalError(msg)
                } else {
                    showAppNotice(msg)
                }
            }
        }
    }

    // ───────────────────────────── Điều phối mạng & dữ liệu ─────────────────────────────

    private fun selectDefaultAgent(agentId: String) {
        val clean = agentId.trim().lowercase().ifEmpty { DaemonConfig.DEFAULT_AGENT }
        selectedAgent = clean
        DaemonConfig.saveSelectedAgent(this, clean)
    }

    private fun switchSharedProject(path: String) {
        val clean = path.trim().ifEmpty { DaemonConfig.DEFAULT_PROJECT_PATH }
        selectedProjectPath = clean
        DaemonConfig.saveSelectedProjectPath(this, clean)
        if (projects.none { it.path == clean }) {
            val projName = clean.trimEnd('/').substringAfterLast('/').ifEmpty { clean }
            projects = listOf(
                ProjectItem(
                    path = clean,
                    name = projName,
                    pinned = false,
                    sessions = emptyList(),
                ),
            ) + projects
            val url = daemonUrl
            val token = daemonToken
            ioScope.launch {
                withContext(Dispatchers.IO) {
                    DaemonApi.addProject(url, token, clean)
                }
                refreshProjectsAndSessions()
            }
        }
    }

    private fun openTerminalAtDirectory(cwd: String) {
        val clean = cwd.trim().ifEmpty { selectedProjectPath }
        switchSharedProject(clean)
        pendingTerminalCwd = clean
        currentScreen = "terminal"
    }

    private fun askAgentAboutFile(filePath: String) {
        val clean = filePath.trim()
        if (clean.isEmpty()) return
        prefillChatDraft = "@$clean"
        currentScreen = "chat"
    }

    private fun runQuickGitRemoteJob(action: String) {
        val url = daemonUrl
        val token = daemonToken
        val repo = selectedProjectPath.trim().ifEmpty { "/home/thanh" }
        ioScope.launch {
            val res = withContext(Dispatchers.IO) {
                when (action) {
                    "fetch" -> DaemonApi.gitFetch(url, token, repo)
                    "push" -> DaemonApi.gitPush(url, token, repo)
                    else -> DaemonApi.gitPull(url, token, repo)
                }
            }
            res.onSuccess { maybeJob ->
                val title = when (action) {
                    "fetch" -> "Git Fetch ($repo)"
                    "push" -> "Git Push ($repo)"
                    else -> "Git Pull ($repo)"
                }
                if (maybeJob != null) {
                    activeJob = maybeJob
                    activeJobTitle = title
                } else {
                    jobRefreshCounter++
                    currentScreen = "git"
                }
            }.onFailure { err ->
                currentScreen = "git"
                showAppNotice("Git $action thất bại: ${err.message ?: "lỗi kết nối"}") {
                    runQuickGitRemoteJob(action)
                }
            }
        }
    }

    private fun refreshAll(forceReconnectSse: Boolean = false) {
        refreshHealthOnly()
        refreshAgentsDetail()
        refreshDaemonSettings()
        syncPendingApprovals()
        refreshProjectsAndSessions(forceReconnectSse = forceReconnectSse)
        refreshScreenThumbnail(fullRes = false)
    }

    private fun refreshHealthOnly() {
        val url = daemonUrl
        val token = daemonToken
        checkingHealth = true
        ioScope.launch {
            val h = withContext(Dispatchers.IO) {
                DaemonApi.fetchHealth(url, token)
            }
            healthStatus = h
            checkingHealth = false
        }
    }

    private fun refreshAgentsDetail() {
        val url = daemonUrl
        val token = daemonToken
        loadingAgents = true
        ioScope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.fetchAgents(url, token)
            }
            loadingAgents = false
            res.onSuccess { list ->
                agentDetails = list
                // Đồng bộ sang healthStatus.agents nếu có
                healthStatus = healthStatus?.copy(agents = list.map { it.toAgentInfo() })
            }
        }
    }

    private fun refreshDaemonSettings() {
        val url = daemonUrl
        val token = daemonToken
        ioScope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.fetchSettings(url, token)
            }
            res.onSuccess { s ->
                val prevMode = lastLoadedDaemonPermissionMode
                val externalModeChanged = prevMode != null && prevMode != s.permissionMode
                lastLoadedDaemonPermissionMode = s.permissionMode
                daemonSettings = s
                if (externalModeChanged && activeSessionId != null) {
                    val sid = activeSessionId!!
                    val activeHasOverride = sessions.find { it.id == sid }?.permissionMode != null
                    if (activeHasOverride) {
                        updateSessionInLocalLists(sid) { it.copy(permissionMode = null) }
                        withContext(Dispatchers.IO) {
                            DaemonApi.updateSession(
                                baseUrl = url,
                                token = token,
                                sessionId = sid,
                                clearPermissionMode = true,
                            )
                        }
                    }
                }
                DaemonConfig.saveNotifyOnDone(this@MainActivity, s.notifyOnDone)
            }
        }
    }

    private fun refreshProjectsAndSessions(forceReconnectSse: Boolean = false) {
        val url = daemonUrl
        val token = daemonToken
        ioScope.launch {
            val projRes = withContext(Dispatchers.IO) {
                DaemonApi.fetchProjects(url, token)
            }

            if (projRes.isSuccess) {
                val loadedProjects = projRes.getOrNull().orEmpty()
                val finalProjects = loadedProjects.ifEmpty {
                    listOf(
                        ProjectItem(
                            path = selectedProjectPath.ifEmpty { "/home/thanh" },
                            name = selectedProjectPath.trimEnd('/').substringAfterLast('/').ifEmpty { "thanh" },
                            pinned = false,
                            sessions = emptyList(),
                        ),
                    )
                }
                projects = finalProjects
                val flatSessions = finalProjects.flatMap { it.sessions }.distinctBy { it.id }
                sessions = flatSessions
                reconcileActiveSessionAfterLoad(flatSessions, forceReconnectSse)
            } else {
                // Fallback sang GET /api/sessions nếu daemon chưa có /api/projects
                val sessRes = withContext(Dispatchers.IO) {
                    DaemonApi.fetchSessions(url, token)
                }
                sessRes.onSuccess { list ->
                    val sorted = list.asReversed()
                    sessions = sorted
                    val grouped = sorted.groupBy { it.cwd.ifEmpty { "/home/thanh" } }
                    val builtProjects = grouped.map { (cwd, sessList) ->
                        ProjectItem(
                            path = cwd,
                            name = cwd.trimEnd('/').substringAfterLast('/').ifEmpty { cwd },
                            pinned = false,
                            sessions = sessList,
                        )
                    }.ifEmpty {
                        listOf(
                            ProjectItem(
                                path = "/home/thanh",
                                name = "thanh",
                                pinned = false,
                                sessions = emptyList(),
                            ),
                        )
                    }
                    projects = builtProjects
                    reconcileActiveSessionAfterLoad(sorted, forceReconnectSse)
                }
            }
        }
    }

    private fun reconcileActiveSessionAfterLoad(
        allSessions: List<SessionSummary>,
        forceReconnectSse: Boolean,
    ) {
        AgentNotificationCenter.updateSessionTitles(allSessions)
        val running = allSessions.firstOrNull { it.state == "running" }
        if (running != null) {
            AgentRunService.startForSession(
                context = this@MainActivity,
                sessionId = running.id,
                afterSeq = seenSeqs.maxOrNull() ?: 0,
                assumeRunning = false,
            )
        }
        val notifTargetId = pendingNotificationSessionId
        if (!notifTargetId.isNullOrBlank()) {
            val notifSession = allSessions.find { it.id == notifTargetId }
            pendingNotificationSessionId = null
            if (notifSession != null) {
                currentScreen = "chat"
                selectSession(notifSession.id, notifSession.cwd)
                return
            }
        }
        val currentId = activeSessionId
        when {
            currentId != null && allSessions.any { it.id == currentId } -> {
                val matched = allSessions.first { it.id == currentId }
                sessionState = matched.state
                if (forceReconnectSse || sseStream == null) {
                    val coldStart = sseStream == null && timeline.isEmpty() && seenSeqs.isEmpty()
                    connectSseForSession(currentId, resetTimeline = coldStart)
                }
                refreshActiveSessionQueue(currentId)
            }
            allSessions.isNotEmpty() -> {
                // Phiên cũ không còn trên daemon: bỏ khỏi bộ đệm và không lưu lại khi chuyển.
                if (currentId != null) {
                    sessionTimelineCache.remove(currentId)
                    resetActiveSessionState(clearActiveId = true)
                }
                val first = allSessions.first()
                selectSession(first.id, first.cwd)
            }
            else -> {
                if (currentId != null) {
                    sessionTimelineCache.remove(currentId)
                    resetActiveSessionState(clearActiveId = true)
                }
                createNewSessionAndSwitch(
                    cwd = selectedProjectPath.ifEmpty { daemonSettings.defaultCwd },
                    agentId = selectedAgent,
                )
            }
        }
    }

    private fun updateSessionInLocalLists(
        sessionId: String?,
        transform: (SessionSummary) -> SessionSummary,
    ) {
        if (sessionId == null) return
        sessions = sessions.map { if (it.id == sessionId) transform(it) else it }
        projects = projects.map { proj ->
            proj.copy(
                sessions = proj.sessions.map { if (it.id == sessionId) transform(it) else it },
            )
        }
        searchResults = searchResults?.map { if (it.id == sessionId) transform(it) else it }
    }

    /** Lưu timeline + seenSeqs của phiên đang mở vào bộ đệm LRU nếu đã nạp xong. */
    private fun saveCurrentSessionToCacheIfReady() {
        val prevId = activeSessionId ?: return
        if (replayBuffer != null || sseStream == null) return
        // Tránh lưu bản trống do hết giờ chờ khi daemon mất kết nối.
        if (seenSeqs.isEmpty() && !sseConnected) return
        sessionTimelineCache[prevId] = CachedSessionTimeline(
            timeline = timeline.toList(),
            seenSeqs = HashSet(seenSeqs),
            sessionState = sessionState,
            sessionStatusDetail = sessionStatusDetail,
            currentTurnHasFileChanges = currentTurnHasFileChanges,
        )
    }

    /** Dừng SSE và dọn state phiên hiện tại (dùng khi xoá phiên hoặc đổi daemon/token). */
    private fun resetActiveSessionState(clearActiveId: Boolean = false) {
        sseStream?.stop()
        sseStream = null
        activeSessionTodos = emptyList()
        replayHandler.removeCallbacks(replayCapFlush)
        replayBuffer = null
        historyLoading = false
        timeline = emptyList()
        seenSeqs.clear()
        sessionState = "idle"
        sessionStatusDetail = ""
        currentTurnHasFileChanges = false
        if (clearActiveId) {
            activeSessionId = null
        }
    }

    /** Xoá toàn bộ bộ đệm phiên khi đổi URL daemon hoặc token để tránh trộn dữ liệu. */
    private fun clearSessionTimelineCache(resetActive: Boolean = false) {
        sessionTimelineCache.clear()
        if (resetActive) {
            resetActiveSessionState(clearActiveId = false)
        }
    }

    private fun selectSession(sessionId: String, cwd: String? = null) {
        if (!cwd.isNullOrBlank()) {
            selectedProjectPath = cwd
            DaemonConfig.saveSelectedProjectPath(this, cwd)
        }
        if (activeSessionId == sessionId && sseStream != null) {
            refreshActiveSessionQueue(sessionId)
            return
        }
        // Lấy trước bản đệm của phiên đích để việc lưu phiên cũ không đẩy nó ra khỏi LRU.
        val cached = sessionTimelineCache.remove(sessionId)
        if (activeSessionId != null && activeSessionId != sessionId) {
            saveCurrentSessionToCacheIfReady()
        }

        // Huỷ mọi bộ đệm phát lại dang dở của phiên cũ trước khi gán phiên mới.
        sseStream?.stop()
        sseStream = null
        replayHandler.removeCallbacks(replayCapFlush)
        replayBuffer = null
        historyLoading = false

        activeSessionId = sessionId
        sessionModelError = null
        sessionQueueState = SessionQueueState()
        val matched = sessions.find { it.id == sessionId }

        if (cached != null) {
            seenSeqs.clear()
            seenSeqs.addAll(cached.seenSeqs)
            timeline = cached.timeline
            val restoredState = matched?.state?.takeIf { it.isNotBlank() } ?: cached.sessionState
            sessionState = restoredState
            sessionStatusDetail = if (restoredState == cached.sessionState) cached.sessionStatusDetail else ""
            currentTurnHasFileChanges = cached.currentTurnHasFileChanges
            connectSseForSession(sessionId, resetTimeline = false)
        } else {
            sessionState = matched?.state ?: "idle"
            sessionStatusDetail = ""
            currentTurnHasFileChanges = false
            connectSseForSession(sessionId, resetTimeline = true)
        }
        refreshActiveSessionQueue(sessionId)
    }

    private fun openPreviewAt(port: Int, path: String = "/") {
        val cleanPort = port.coerceIn(1, 65535)
        val cleanPath = path.trim().ifEmpty { "/" }.let { if (it.startsWith("/")) it else "/$it" }
        previewPort = cleanPort
        previewPath = cleanPath
        pendingPreviewTarget = cleanPort to cleanPath
        currentScreen = "preview"
    }

    private fun openSessionByIdFromSchedule(targetSessionId: String) {
        val cleanId = targetSessionId.trim()
        if (cleanId.isEmpty()) return
        val existing = sessions.find { it.id == cleanId }
        if (existing != null) {
            currentScreen = "chat"
            selectSession(existing.id, existing.cwd)
        } else {
            pendingNotificationSessionId = cleanId
            currentScreen = "chat"
            refreshProjectsAndSessions(forceReconnectSse = true)
        }
    }

    // ───────────────────────────── v5: Quản lý Hàng đợi (Session Queue) & Hoàn tác tệp ─────────────────────────────

    private fun refreshActiveSessionQueue(sessionId: String? = activeSessionId) {
        val sid = sessionId?.trim().orEmpty()
        if (sid.isEmpty()) {
            sessionQueueState = SessionQueueState()
            return
        }
        val url = daemonUrl
        val token = daemonToken
        ioScope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.fetchSessionQueue(url, token, sid)
            }
            if (sid == activeSessionId) {
                res.onSuccess { st ->
                    sessionQueueState = st
                }
            }
        }
    }

    private fun enqueueUserMessage(
        text: String,
        pendingAttachments: List<PendingAttachment> = emptyList(),
    ) {
        val currentId = activeSessionId
        if (currentId == null) {
            createNewSessionAndSwitch(
                cwd = selectedProjectPath,
                agentId = selectedAgent,
            ) { createdId ->
                enqueueToSession(createdId, text, pendingAttachments)
            }
        } else {
            enqueueToSession(currentId, text, pendingAttachments)
        }
    }

    private fun enqueueToSession(
        sessionId: String,
        text: String,
        pendingAttachments: List<PendingAttachment>,
    ) {
        val url = daemonUrl
        val token = daemonToken
        queueBusy = true
        ioScope.launch {
            val uploadedPaths = mutableListOf<String>()
            for (att in pendingAttachments) {
                val existingPath = att.uploadedPath?.trim().orEmpty()
                if (existingPath.isNotEmpty()) {
                    uploadedPaths.add(existingPath)
                } else if (att.dataBase64.isNotEmpty()) {
                    val uploadRes = withContext(Dispatchers.IO) {
                        DaemonApi.uploadAttachment(
                            baseUrl = url,
                            token = token,
                            sessionId = sessionId,
                            name = att.name,
                            mime = att.mime,
                            dataBase64 = att.dataBase64,
                        )
                    }
                    val uploaded = uploadRes.getOrElse { err ->
                        val msg = "Tải tệp đính kèm \"${att.name}\" vào hàng đợi thất bại: ${err.message}"
                        if (sessionId == activeSessionId) {
                            queueBusy = false
                            appendLocalError(msg)
                        } else {
                            showAppNotice(msg)
                        }
                        return@launch
                    }
                    uploadedPaths.add(uploaded.path)
                }
            }
            val res = withContext(Dispatchers.IO) {
                DaemonApi.enqueueSessionPrompt(url, token, sessionId, text, uploadedPaths)
            }
            if (sessionId == activeSessionId) queueBusy = false
            res.onSuccess { updatedQueue ->
                if (sessionId == activeSessionId) {
                    sessionQueueState = updatedQueue
                }
            }.onFailure { err ->
                val msg = "Không thêm được vào hàng đợi: ${err.message}"
                if (sessionId == activeSessionId) appendLocalError(msg) else showAppNotice(msg)
            }
        }
    }

    private fun toggleActiveSessionQueuePause(paused: Boolean) {
        val sid = activeSessionId ?: return
        val url = daemonUrl
        val token = daemonToken
        sessionQueueState = sessionQueueState.copy(paused = paused)
        queueBusy = true
        ioScope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.setSessionQueuePaused(url, token, sid, paused)
            }
            queueBusy = false
            res.onSuccess { st ->
                if (sid == activeSessionId) sessionQueueState = st
            }.onFailure {
                refreshActiveSessionQueue(sid)
            }
        }
    }

    private fun reorderActiveSessionQueue(orderedIds: List<String>) {
        val sid = activeSessionId ?: return
        val url = daemonUrl
        val token = daemonToken
        val reorderedLocal = orderedIds.mapNotNull { id ->
            sessionQueueState.items.find { it.id == id }
        }
        if (reorderedLocal.size == sessionQueueState.items.size) {
            sessionQueueState = sessionQueueState.copy(items = reorderedLocal)
        }
        queueBusy = true
        ioScope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.reorderSessionQueue(url, token, sid, orderedIds)
            }
            queueBusy = false
            res.onSuccess { st ->
                if (sid == activeSessionId) sessionQueueState = st
            }.onFailure {
                refreshActiveSessionQueue(sid)
            }
        }
    }

    private fun removeActiveSessionQueueItem(itemId: String) {
        removeSessionQueueItem(activeSessionId ?: return, itemId)
    }

    private fun clearActiveSessionQueue() {
        val sid = activeSessionId ?: return
        val url = daemonUrl
        val token = daemonToken
        sessionQueueState = sessionQueueState.copy(items = emptyList())
        queueBusy = true
        ioScope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.clearSessionQueue(url, token, sid)
            }
            if (sid == activeSessionId) queueBusy = false
            res.onSuccess { st ->
                if (sid == activeSessionId) sessionQueueState = st
            }.onFailure {
                refreshActiveSessionQueue(sid)
            }
        }
    }

    private fun runQueueItemNow(item: QueuedPromptItem) {
        val sid = activeSessionId ?: return
        removeSessionQueueItem(sid, item.id)
        val restoredAttachments = item.attachments.mapIndexed { idx, path ->
            PendingAttachment(
                localId = "runnow-${item.id}-$idx",
                name = path.substringAfterLast('/').ifEmpty { "Tệp" },
                mime = "",
                size = 0L,
                dataBase64 = "",
                uploadedPath = path,
            )
        }
        postMessageToSession(sid, item.text, restoredAttachments)
    }

    /**
     * Xoá một mục hàng đợi của đúng phiên [sid] (có thể không còn là phiên đang mở, vd bấm × rồi đổi
     * phiên trong 5 giây hoàn lại). Id dự phòng "q-<chỉ số>" trùng giữa các phiên nên không xoá ở phiên khác.
     */
    private fun removeSessionQueueItem(sid: String, itemId: String) {
        val isActive = sid == activeSessionId
        if (!isActive && QueueFallbackIdRegex.matches(itemId)) return
        val url = daemonUrl
        val token = daemonToken
        if (isActive) {
            sessionQueueState = sessionQueueState.copy(
                items = sessionQueueState.items.filterNot { it.id == itemId },
            )
            queueBusy = true
        }
        ioScope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.deleteSessionQueueItem(url, token, sid, itemId)
            }
            if (isActive) queueBusy = false
            res.onSuccess { st ->
                if (sid == activeSessionId) sessionQueueState = st
            }.onFailure {
                refreshActiveSessionQueue(sid)
            }
        }
    }

    private fun markChangeRevertedInTimeline(sessionId: String?, changeId: String) {
        if (sessionId == null || sessionId != activeSessionId) return
        timeline = timeline.map { item ->
            if (item is TimelineItem.TurnFileChanges) {
                item.copy(
                    changes = item.changes.map { ch ->
                        if (ch.changeId == changeId) ch.copy(reverted = true) else ch
                    },
                )
            } else {
                item
            }
        }
        fileChangeReloadTick++
    }

    /** Đánh dấu thẻ câu hỏi trong timeline đã trả lời ngay sau khi gửi thành công. */
    private fun markQuestionAnsweredInTimeline(sessionId: String?, questionId: String, answerSummary: String) {
        if (sessionId == null || sessionId != activeSessionId || questionId.isBlank()) return
        timeline = timeline.map { item ->
            if (item is TimelineItem.AgentQuestion && item.questionId == questionId) {
                item.copy(
                    resolved = true,
                    cancelled = false,
                    answerSummary = answerSummary.ifBlank { item.answerSummary },
                )
            } else {
                item
            }
        }
    }

    /** Đánh dấu thẻ kế hoạch đã quyết và đồng bộ chế độ quyền phiên nếu người dùng duyệt. */
    private fun markPlanDecidedInTimeline(sessionId: String?, planId: String, decision: String, mode: String?) {
        if (sessionId == null || sessionId != activeSessionId || planId.isBlank()) return
        val canonicalMode = normalizePlanPermissionMode(mode)
        timeline = timeline.map { item ->
            if (item is TimelineItem.PlanProposal && item.planId == planId) {
                item.copy(
                    resolved = true,
                    decision = decision,
                    mode = canonicalMode.ifEmpty { item.mode },
                    cancelled = false,
                )
            } else {
                item
            }
        }
        if (decision == "approve" && canonicalMode.isNotEmpty()) {
            updateSessionInLocalLists(sessionId) { it.copy(permissionMode = canonicalMode) }
        }
    }

    private fun connectSseForSession(sessionId: String, resetTimeline: Boolean) {
        sseStream?.stop()
        sseStream = null
        replayHandler.removeCallbacks(replayCapFlush)
        if (resetTimeline) {
            timeline = emptyList()
            seenSeqs.clear()
            replayBuffer = mutableListOf()
            historyLoading = true
            // Chặn trên phòng khi không nhận được tín hiệu "đã bắt kịp" từ luồng SSE.
            replayHandler.postDelayed(replayCapFlush, 30_000L)
        } else {
            flushReplayBuffer()
        }
        val maxKnownSeq = seenSeqs.maxOrNull() ?: 0
        sseConnected = false
        sseReconnecting = false

        lateinit var stream: SseSessionStream
        stream = SseSessionStream(
            baseUrl = daemonUrl,
            token = daemonToken,
            sessionId = sessionId,
            initialAfterSeq = maxKnownSeq,
            onConnectionState = { connected, reconnecting ->
                if (sseStream !== stream) return@SseSessionStream
                sseConnected = connected
                sseReconnecting = reconnecting
                if (connected) {
                    syncPendingApprovals()
                } else if (!reconnecting) {
                    flushReplayBuffer()
                }
            },
            onEvent = { json ->
                handleSseEvents(sessionId, listOf(json))
            },
            // Phát lại phiên dài: áp cả lô sự kiện vào timeline một lần (xem handleSseEvents).
            onEvents = { batch ->
                handleSseEvents(sessionId, batch)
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
                val existingById = pendingApprovals.associateBy { it.approvalId }
                pendingApprovals = list.map { fetched ->
                    val prev = existingById[fetched.approvalId]
                    if (prev != null) {
                        fetched.copy(
                            mode = fetched.mode.ifEmpty { prev.mode },
                            sessionId = fetched.sessionId.ifEmpty { prev.sessionId },
                        )
                    } else {
                        fetched
                    }
                }
            }
        }
    }

    // ───────────────────────────── Thao tác Dự án & Phiên (v2) ─────────────────────────────

    private fun addProjectFolder(path: String) {
        val clean = path.trim()
        if (clean.isEmpty()) return
        val url = daemonUrl
        val token = daemonToken
        selectedProjectPath = clean
        DaemonConfig.saveSelectedProjectPath(this, clean)

        ioScope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.addProject(url, token, clean)
            }
            res.onSuccess {
                refreshProjectsAndSessions()
            }.onFailure { err ->
                showAppNotice("Không thêm được dự án \"$clean\": ${err.message}")
            }
        }
    }

    private fun togglePinProject(project: ProjectItem) {
        val url = daemonUrl
        val token = daemonToken
        val nextPinned = !project.pinned
        projects = projects.map {
            if (it.path == project.path) it.copy(pinned = nextPinned) else it
        }
        ioScope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.updateProjectPin(url, token, project.path, nextPinned)
            }
            res.onSuccess {
                refreshProjectsAndSessions()
            }.onFailure { err ->
                showAppNotice("Không ghim được dự án: ${err.message}")
                refreshProjectsAndSessions()
            }
        }
    }

    private fun removeProjectFolder(project: ProjectItem) {
        val url = daemonUrl
        val token = daemonToken
        projects = projects.filterNot { it.path == project.path }
        ioScope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.removeProject(url, token, project.path)
            }
            res.onSuccess {
                refreshProjectsAndSessions()
            }.onFailure { err ->
                showAppNotice("Không bỏ được dự án khỏi danh sách: ${err.message}")
                refreshProjectsAndSessions()
            }
        }
    }

    private fun createNewSessionAndSwitch(
        cwd: String = selectedProjectPath,
        agentId: String = selectedAgent,
        model: String = "",
        effort: String = "",
        onCreated: ((String) -> Unit)? = null,
        /** Có thì lỗi trả về đây (hộp Phiên mới hiện trong hộp) thay vì ghi vào chat. */
        onFailed: ((String) -> Unit)? = null,
    ) {
        val url = daemonUrl
        val token = daemonToken
        val chosenAgent = agentId.trim().lowercase().ifEmpty { DaemonConfig.DEFAULT_AGENT }
        val chosenCwd = cwd.trim().ifEmpty { "/home/thanh" }
        val matchedAgentDetail = agentDetails.find { it.id.equals(chosenAgent, ignoreCase = true) }
        val chosenModel = model.trim().ifEmpty {
            matchedAgentDetail?.defaultModel.orEmpty()
        }
        val chosenEffort = effort.trim().lowercase().ifEmpty {
            matchedAgentDetail?.defaultEffort.orEmpty()
        }

        selectedProjectPath = chosenCwd
        DaemonConfig.saveSelectedProjectPath(this, chosenCwd)

        ioScope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.createSession(
                    baseUrl = url,
                    token = token,
                    agent = chosenAgent,
                    cwd = chosenCwd,
                    model = chosenModel,
                    effort = chosenEffort,
                )
            }
            res.onSuccess { newId ->
                val nowIso = nowIsoString()
                val newSummary = SessionSummary(
                    id = newId,
                    agent = chosenAgent,
                    title = "Phiên mới",
                    cwd = chosenCwd,
                    state = "idle",
                    createdAt = nowIso,
                    updatedAt = nowIso,
                    pinned = false,
                    messageCount = 0,
                    model = chosenModel,
                    effort = chosenEffort,
                )
                sessions = listOf(newSummary) + sessions.filterNot { it.id == newId }
                val hasProj = projects.any { it.path == chosenCwd }
                projects = if (hasProj) {
                    projects.map { p ->
                        if (p.path == chosenCwd) {
                            p.copy(sessions = listOf(newSummary) + p.sessions.filterNot { it.id == newId })
                        } else {
                            p
                        }
                    }
                } else {
                    val projName = chosenCwd.trimEnd('/').substringAfterLast('/').ifEmpty { chosenCwd }
                    listOf(
                        ProjectItem(
                            path = chosenCwd,
                            name = projName,
                            pinned = false,
                            sessions = listOf(newSummary),
                        ),
                    ) + projects
                }
                selectSession(newId, chosenCwd)
                refreshProjectsAndSessions()
                onCreated?.invoke(newId)
            }.onFailure { err ->
                val reason = err.message ?: "kiểm tra kết nối daemon"
                if (onFailed != null) {
                    onFailed(reason)
                } else {
                    appendLocalError("Không tạo được phiên mới: $reason")
                }
            }
        }
    }

    private fun renameSession(session: SessionSummary, newTitle: String) {
        val clean = newTitle.trim()
        if (clean.isEmpty()) return
        val url = daemonUrl
        val token = daemonToken
        updateSessionInLocalLists(session.id) { it.copy(title = clean) }
        ioScope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.updateSession(url, token, session.id, title = clean)
            }
            res.onSuccess {
                refreshProjectsAndSessions()
            }.onFailure { err ->
                showAppNotice("Đổi tên phiên thất bại: ${err.message}")
            }
        }
    }

    private fun togglePinSession(session: SessionSummary) {
        val url = daemonUrl
        val token = daemonToken
        val nextPin = !session.pinned
        updateSessionInLocalLists(session.id) { it.copy(pinned = nextPin) }
        ioScope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.updateSession(url, token, session.id, pinned = nextPin)
            }
            res.onSuccess {
                refreshProjectsAndSessions()
            }.onFailure { err ->
                showAppNotice("Không ghim được phiên: ${err.message}")
            }
        }
    }

    private fun deleteSession(session: SessionSummary) {
        val url = daemonUrl
        val token = daemonToken
        val wasActive = activeSessionId == session.id
        sessionTimelineCache.remove(session.id)
        sessions = sessions.filterNot { it.id == session.id }
        projects = projects.map { p ->
            p.copy(sessions = p.sessions.filterNot { it.id == session.id })
        }
        searchResults = searchResults?.filterNot { it.id == session.id }

        if (wasActive) {
            resetActiveSessionState(clearActiveId = true)
            val nextSession = sessions.firstOrNull { it.cwd == session.cwd } ?: sessions.firstOrNull()
            if (nextSession != null) {
                selectSession(nextSession.id, nextSession.cwd)
            }
        }

        ioScope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.deleteSession(url, token, session.id)
            }
            res.onSuccess {
                AgentRunService.notifySessionStopped(session.id)
                refreshProjectsAndSessions()
            }.onFailure { err ->
                showAppNotice("Xoá phiên thất bại: ${err.message}")
                refreshProjectsAndSessions()
            }
        }
    }

    private fun searchSessionsContent(query: String) {
        val clean = query.trim()
        if (clean.isEmpty()) {
            searchResults = null
            searchContentError = null
            return
        }
        val url = daemonUrl
        val token = daemonToken
        searchContentError = null
        searchingContent = true
        ioScope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.searchSessions(url, token, clean)
            }
            searchingContent = false
            res.onSuccess { list ->
                searchResults = list
                searchContentError = null
            }.onFailure { err ->
                searchResults = null
                searchContentError = err.message ?: "lỗi không rõ"
            }
        }
    }

    // ───────────────────────────── Gửi tin nhắn & Dừng phiên ─────────────────────────────

    private fun sendUserMessage(
        text: String,
        attachments: List<PendingAttachment> = emptyList(),
    ) {
        requestPostNotificationsPermissionOnFirstUse()
        val currentId = activeSessionId
        if (currentId == null) {
            createNewSessionAndSwitch(
                cwd = selectedProjectPath,
                agentId = selectedAgent,
            ) { createdId ->
                postMessageToSession(createdId, text, attachments)
            }
        } else {
            postMessageToSession(currentId, text, attachments)
        }
    }

    private fun postMessageToSession(
        sessionId: String,
        text: String,
        pendingAttachments: List<PendingAttachment> = emptyList(),
    ) {
        val url = daemonUrl
        val token = daemonToken

        val optimisticAttachments = pendingAttachments.map { it.toMessageAttachment() }
        val optimisticId = "opt-${System.currentTimeMillis()}"
        val optimistic = TimelineItem.UserMessage(
            id = optimisticId,
            seq = -1,
            ts = nowTimeLabel(),
            text = text,
            attachments = optimisticAttachments,
        )
        if (sessionId == activeSessionId) {
            timeline = timeline + optimistic
            sessionState = "running"
        }
        val nowIso = nowIsoString()
        updateSessionInLocalLists(sessionId) {
            it.copy(state = "running", updatedAt = nowIso, messageCount = it.messageCount + 1)
        }
        updateSessionTitleIfNeeded(sessionId, text.ifBlank { pendingAttachments.firstOrNull()?.name.orEmpty() })

        AgentRunService.startForSession(
            context = this,
            sessionId = sessionId,
            afterSeq = if (sessionId == activeSessionId) seenSeqs.maxOrNull() ?: 0 else 0,
            assumeRunning = true,
        )

        ioScope.launch {
            val uploadedPaths = mutableListOf<String>()
            val resolvedMessageAttachments = mutableListOf<MessageAttachment>()

            for (att in pendingAttachments) {
                val existingPath = att.uploadedPath?.trim().orEmpty()
                if (existingPath.isNotEmpty()) {
                    if (att.thumbnail != null) {
                        AttachmentThumbnailCache.put(existingPath, att.thumbnail)
                    }
                    uploadedPaths.add(existingPath)
                    resolvedMessageAttachments.add(
                        MessageAttachment(
                            path = existingPath,
                            name = att.name,
                            mime = att.mime,
                            size = att.size,
                            thumbnail = att.thumbnail,
                        ),
                    )
                } else if (att.dataBase64.isNotEmpty()) {
                    val uploadRes = withContext(Dispatchers.IO) {
                        DaemonApi.uploadAttachment(
                            baseUrl = url,
                            token = token,
                            sessionId = sessionId,
                            name = att.name,
                            mime = att.mime,
                            dataBase64 = att.dataBase64,
                        )
                    }
                    val uploaded = uploadRes.getOrElse { err ->
                        val msg = "Tải tệp đính kèm \"${att.name}\" thất bại: ${err.message}"
                        updateSessionInLocalLists(sessionId) { it.copy(state = "error") }
                        AgentRunService.notifySessionStopped(sessionId)
                        if (sessionId == activeSessionId) {
                            sessionState = "error"
                            appendLocalError(msg)
                        } else {
                            // Bỏ bản đệm chứa tin lạc quan chưa gửi được.
                            sessionTimelineCache.remove(sessionId)
                            showAppNotice(msg)
                        }
                        return@launch
                    }
                    if (att.thumbnail != null) {
                        AttachmentThumbnailCache.put(uploaded.path, att.thumbnail)
                    }
                    uploadedPaths.add(uploaded.path)
                    resolvedMessageAttachments.add(
                        MessageAttachment(
                            path = uploaded.path,
                            name = uploaded.name,
                            mime = uploaded.mime,
                            size = uploaded.size,
                            thumbnail = att.thumbnail,
                        ),
                    )
                }
            }

            if (resolvedMessageAttachments.isNotEmpty() && sessionId == activeSessionId) {
                timeline = timeline.map {
                    if (it is TimelineItem.UserMessage && it.id == optimisticId) {
                        it.copy(attachments = resolvedMessageAttachments)
                    } else {
                        it
                    }
                }
            }

            val res = withContext(Dispatchers.IO) {
                DaemonApi.sendMessage(url, token, sessionId, text, uploadedPaths)
            }
            res.onFailure { err ->
                val msg = "Gửi tin nhắn thất bại: ${err.message ?: "lỗi kết nối"}"
                updateSessionInLocalLists(sessionId) { it.copy(state = "error") }
                AgentRunService.notifySessionStopped(sessionId)
                if (sessionId == activeSessionId) {
                    sessionState = "error"
                    appendLocalError(msg)
                } else {
                    sessionTimelineCache.remove(sessionId)
                    showAppNotice(msg)
                }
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
                if (sessionId == activeSessionId) {
                    sessionState = "idle"
                    sessionStatusDetail = ""
                }
                updateSessionInLocalLists(sessionId) { it.copy(state = "idle") }
                AgentRunService.notifySessionStopped(sessionId)
            }.onFailure { err ->
                val msg = "Không dừng được phiên: ${err.message}"
                if (sessionId == activeSessionId) {
                    sessionState = "idle"
                    sessionStatusDetail = ""
                    appendLocalError(msg)
                } else {
                    showAppNotice(msg)
                }
                updateSessionInLocalLists(sessionId) { it.copy(state = "idle") }
                AgentRunService.notifySessionStopped(sessionId)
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

    /**
     * Tác dụng phụ gom lại trong một lô sự kiện SSE, chạy một lần ở cuối lô.
     * Trước đây mỗi sự kiện phát lại đều gọi mạng (hàng đợi, ảnh màn hình), khởi động dịch vụ
     * và ghi lại danh sách phiên, nên phiên dài mở rất chậm.
     */
    private class SseBatchEffects {
        var refreshQueue = false
        var refreshThumbnail = false
        var runningSeq: Int? = null
        val sessionTransforms = ArrayList<(SessionSummary) -> SessionSummary>()
    }

    /**
     * Áp một lô sự kiện SSE (đúng thứ tự) vào bản sao timeline rồi gán state đúng một lần:
     * Compose chỉ recompose một lần cho cả lô thay vì sao chép O(n) và ghi state cho từng sự kiện.
     * Lô 1 sự kiện (stream trực tiếp) cho kết quả y như xử lý từng sự kiện trước đây.
     */
    private fun handleSseEvents(sessionId: String, events: List<JSONObject>) {
        if (sessionId != activeSessionId || events.isEmpty()) return
        val caughtUp = events.any { it.optString("type") == SseSessionStream.CAUGHT_UP_TYPE }
        val realEvents = if (caughtUp) events.filterNot { it.optString("type") == SseSessionStream.CAUGHT_UP_TYPE } else events
        val buffering = replayBuffer
        val list = buffering ?: timeline.toMutableList()
        val fx = SseBatchEffects()
        var changed = false
        for (json in realEvents) {
            if (applySseEvent(sessionId, json, list, fx)) changed = true
        }
        if (buffering != null) {
            // Đang nạp lịch sử: chưa ghi state. Luồng SSE báo đã nhận hết phần phát lại thì hiện một lần.
            if (caughtUp) flushReplayBuffer()
        } else if (changed) {
            timeline = list
        }

        if (fx.sessionTransforms.isNotEmpty()) {
            val transforms = fx.sessionTransforms.toList()
            updateSessionInLocalLists(sessionId) { s -> transforms.fold(s) { acc, f -> f(acc) } }
        }
        fx.runningSeq?.let { runningSeq ->
            AgentRunService.startForSession(
                context = this,
                sessionId = sessionId,
                afterSeq = runningSeq,
                assumeRunning = false,
            )
        }
        if (fx.refreshQueue) refreshActiveSessionQueue(sessionId)
        if (fx.refreshThumbnail) refreshScreenThumbnail(fullRes = false)
    }

    /** Áp một sự kiện vào [list] (sửa tại chỗ). Trả về true nếu timeline đổi. */
    private fun applySseEvent(
        sessionId: String,
        json: JSONObject,
        list: MutableList<TimelineItem>,
        fx: SseBatchEffects,
    ): Boolean {
        val seq = json.optInt("seq", 0)
        val ts = json.optString("ts", "")
        val type = json.optString("type", "")

        if (seq > 0 && !seenSeqs.add(seq)) {
            return false
        }

        var changed = false
        when (type) {
            "todos" -> {
                val arr = json.optJSONArray("items") ?: json.optJSONArray("todos")
                if (arr != null) {
                    val parsed = ArrayList<TodoItem>(arr.length())
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val text = obj.optString("text")
                            .ifEmpty { obj.optString("content") }
                            .ifEmpty { obj.optString("title") }
                            .trim()
                        if (text.isEmpty()) continue
                        val st = obj.optString("status", "pending").trim().lowercase(Locale.ROOT)
                        val normStatus = when (st) {
                            "done", "completed" -> "completed"
                            "in_progress", "running", "active" -> "in_progress"
                            "cancelled", "canceled" -> "cancelled"
                            else -> "pending"
                        }
                        parsed.add(TodoItem(text = text, status = normStatus))
                    }
                    activeSessionTodos = parsed
                }
            }
            "user_text" -> {
                currentTurnHasFileChanges = false
                val text = json.optString("text", "")
                sessionTitleTransform(text)?.let { fx.sessionTransforms.add(it) }
                val sseAttachments = parseSseUserAttachments(json)
                val optIdx = list.indexOfFirst {
                    it is TimelineItem.UserMessage && it.seq == -1 &&
                        (it.text.trim() == text.trim() || (it.attachments.isNotEmpty() && text.contains(it.text.trim())))
                }
                val optimisticAttachments = if (optIdx >= 0) {
                    (list[optIdx] as? TimelineItem.UserMessage)?.attachments.orEmpty()
                } else {
                    emptyList()
                }
                val mergedAttachments = when {
                    optimisticAttachments.isNotEmpty() -> optimisticAttachments
                    sseAttachments.isNotEmpty() -> sseAttachments
                    else -> extractFallbackAttachmentsFromText(text)
                }
                val realItem = TimelineItem.UserMessage(
                    id = "user-${seqKey(seq)}",
                    seq = seq,
                    ts = ts,
                    text = text,
                    attachments = mergedAttachments,
                )
                if (optIdx >= 0) {
                    list[optIdx] = realItem
                } else {
                    list.add(realItem)
                }
                changed = true
                fx.refreshQueue = true
            }

            "file_change" -> {
                val parsedChange = DaemonApi.parseSseFileChangeEvent(json, seq, ts)
                if (parsedChange != null) {
                    currentTurnHasFileChanges = true
                    val lastBoundaryIdx = list.indexOfLast {
                        it is TimelineItem.UserMessage || it is TimelineItem.TurnResult
                    }
                    val existingCardIdx = (lastBoundaryIdx + 1..list.lastIndex).firstOrNull { idx ->
                        list[idx] is TimelineItem.TurnFileChanges
                    } ?: -1

                    if (existingCardIdx >= 0) {
                        val existingCard = list.removeAt(existingCardIdx) as TimelineItem.TurnFileChanges
                        val updatedChanges = existingCard.changes.toMutableList()
                        val matchIdx = updatedChanges.indexOfFirst { it.changeId == parsedChange.changeId }
                        if (matchIdx >= 0) {
                            updatedChanges[matchIdx] = parsedChange
                        } else {
                            updatedChanges.add(parsedChange)
                        }
                        list.add(
                            existingCard.copy(
                                seq = maxOf(existingCard.seq, seq),
                                ts = ts.ifEmpty { existingCard.ts },
                                changes = updatedChanges,
                            ),
                        )
                    } else {
                        list.add(
                            TimelineItem.TurnFileChanges(
                                id = "fchg-$seq-${parsedChange.changeId}",
                                seq = seq,
                                ts = ts,
                                changes = listOf(parsedChange),
                            ),
                        )
                    }
                    changed = true
                }
            }

            "queue", "queue_updated" -> {
                sessionQueueState = DaemonApi.parseQueueStateFromJson(
                    raw = json.toString(),
                    fallbackPaused = sessionQueueState.paused,
                )
            }

            "assistant_text" -> {
                val text = json.optString("text", "")
                val partial = json.optBoolean("partial", false)
                val parentToolUseId = json.optString("parentToolUseId", "").trim()
                if (parentToolUseId.isNotEmpty()) {
                    if (applySubagentChildAssistantText(list, parentToolUseId, seq, ts, text, partial)) {
                        changed = true
                    }
                } else {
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
                                    id = "ast-${seqKey(seq)}",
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
                                    id = "ast-${seqKey(seq)}",
                                    seq = seq,
                                    ts = ts,
                                    text = text,
                                    partial = false,
                                ),
                            )
                        }
                    }
                    changed = true
                }
            }

            "tool_use" -> {
                val toolUseId = json.optString("toolUseId").ifEmpty { "tu-$seq" }
                val tool = json.optString("tool", "tool")
                val parentToolUseId = json.optString("parentToolUseId", "").trim()
                if (tool in setOf("Edit", "Write", "MultiEdit", "NotebookEdit", "fileChange", "edit_file", "write_file")) {
                    currentTurnHasFileChanges = true
                }
                val inputVal = json.opt("input")
                // Luồng SSE đã định dạng sẵn input (SseSessionStream.PREFORMATTED_INPUT_KEY).
                val formatted = if (json.has(SseSessionStream.PREFORMATTED_INPUT_KEY)) {
                    json.optString(SseSessionStream.PREFORMATTED_INPUT_KEY)
                } else {
                    DaemonApi.formatJsonInput(inputVal)
                }
                val summary = json.optString("summary").ifEmpty {
                    DaemonApi.buildFallbackSummary(tool, inputVal)
                }

                if (parentToolUseId.isNotEmpty()) {
                    val childStep = TimelineItem.ToolStep(
                        id = "tool-$toolUseId",
                        seq = seq,
                        ts = ts,
                        toolUseId = toolUseId,
                        tool = tool,
                        inputFormatted = formatted,
                        summary = summary,
                        isDone = false,
                    )
                    applySubagentChildToolUse(list, parentToolUseId, childStep)
                    changed = true
                } else {
                    val inputObj = extractJsonObject(inputVal) ?: extractJsonObject(formatted)
                    val shortTool = tool.removePrefix("mcp__android__")
                    val isAgentOrTask = shortTool.equals("Agent", ignoreCase = true) ||
                        shortTool.equals("Task", ignoreCase = true)
                    val isBgBash = shortTool.equals("Bash", ignoreCase = true) && isRunInBackground(inputObj)
                    val existingSubIdx = list.indexOfFirst {
                        it is TimelineItem.SubagentTask && it.toolUseId == toolUseId
                    }

                    finalizePartialAssistants(list)

                    if (isAgentOrTask || isBgBash || existingSubIdx >= 0) {
                        val desc = inputObj?.optString("description", "").orEmpty().trim()
                        val prompt = if (isBgBash) {
                            inputObj?.optString("command", "").orEmpty().trim()
                        } else {
                            inputObj?.optString("prompt", "").orEmpty().trim()
                        }
                        val subagentType = inputObj?.optString("subagent_type", "").orEmpty().trim()
                            .ifEmpty { inputObj?.optString("subagentType", "").orEmpty().trim() }
                        val model = inputObj?.optString("model", "").orEmpty().trim()
                        val bg = isBgBash || isRunInBackground(inputObj)

                        if (existingSubIdx >= 0) {
                            val prev = list[existingSubIdx] as TimelineItem.SubagentTask
                            val mergedBg = prev.background || bg
                            val nextStatus = if (mergedBg && !prev.hasTaskEvents && prev.status == "running") {
                                "backgrounded"
                            } else {
                                prev.status
                            }
                            list[existingSubIdx] = prev.copy(
                                seq = if (prev.seq <= 0) seq else prev.seq,
                                ts = prev.ts.ifEmpty { ts },
                                toolName = shortTool.ifEmpty { prev.toolName },
                                isBackgroundBash = prev.isBackgroundBash || isBgBash,
                                description = prev.description.ifEmpty {
                                    desc.ifEmpty { if (isBgBash) "" else summary }
                                },
                                prompt = prompt.ifEmpty { prev.prompt },
                                subagentType = prev.subagentType.ifEmpty { subagentType },
                                model = model.ifEmpty { prev.model },
                                background = mergedBg,
                                status = nextStatus,
                                inputFormatted = formatted.ifEmpty { prev.inputFormatted },
                            )
                        } else {
                            list.add(
                                TimelineItem.SubagentTask(
                                    id = "subagent-$toolUseId",
                                    seq = seq,
                                    ts = ts,
                                    toolUseId = toolUseId,
                                    toolName = shortTool,
                                    isBackgroundBash = isBgBash,
                                    description = desc.ifEmpty { if (isBgBash) "" else summary },
                                    prompt = prompt,
                                    subagentType = subagentType,
                                    model = model,
                                    background = bg,
                                    status = if (bg) "backgrounded" else "running",
                                    inputFormatted = formatted,
                                ),
                            )
                        }
                        changed = true
                    } else {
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
                        changed = true
                    }
                }
            }

            "tool_result" -> {
                val toolUseId = json.optString("toolUseId", "")
                val parentToolUseId = json.optString("parentToolUseId", "").trim()
                val ok = json.optBoolean("ok", true)
                val text = json.optString("text", "")
                val hasImage = json.optBoolean("hasImage", false)

                val handledAsChild = applySubagentChildToolResult(
                    list = list,
                    parentToolUseId = parentToolUseId,
                    toolUseId = toolUseId,
                    ok = ok,
                    resultText = text,
                    hasImage = hasImage,
                )
                if (handledAsChild) {
                    changed = true
                } else if (parentToolUseId.isEmpty()) {
                    val subIdx = if (toolUseId.isNotEmpty()) {
                        list.indexOfLast { it is TimelineItem.SubagentTask && it.toolUseId == toolUseId }
                    } else {
                        -1
                    }
                    if (subIdx >= 0) {
                        val prev = list[subIdx] as TimelineItem.SubagentTask
                        val isBackground = prev.background
                        val nextStatus = when {
                            isBackground -> {
                                // Tác vụ chạy nền: tool_result chỉ báo đã khởi chạy, không coi là hoàn tất.
                                when {
                                    !ok && !prev.hasTaskEvents -> "failed"
                                    prev.hasTaskEvents -> prev.status
                                    else -> "backgrounded"
                                }
                            }
                            !ok -> "failed"
                            prev.status == "running" -> "completed"
                            else -> prev.status
                        }
                        val isTerminal = nextStatus != "running" && nextStatus != "backgrounded"
                        val computedDuration = if (!isBackground && isTerminal && prev.durationMs == null) {
                            computeDurationMs(prev.ts, ts)
                        } else {
                            prev.durationMs
                        }
                        val nextChildren = if (isTerminal) {
                            finalizeSubagentChildren(prev.childItems)
                        } else {
                            prev.childItems
                        }
                        list[subIdx] = prev.copy(
                            status = nextStatus,
                            durationMs = computedDuration,
                            resultText = text.ifEmpty { prev.resultText },
                            resultOk = ok,
                            resultReceived = true,
                            childItems = nextChildren,
                        )
                        changed = true
                    } else {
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
                            changed = true
                        }
                    }
                }
                fx.refreshThumbnail = true
            }

            "task" -> {
                if (applyTaskEvent(list, json, seq, ts)) {
                    changed = true
                }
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
                val mode = json.optString("mode", json.optString("permissionMode", "")).trim()
                val reqSessionId = json.optString("sessionId", sessionId).trim()
                if (approvalId.isNotEmpty() && pendingApprovals.none { it.approvalId == approvalId }) {
                    pendingApprovals = pendingApprovals + ApprovalItem(
                        approvalId = approvalId,
                        tool = tool,
                        inputFormatted = formatted,
                        summary = summary,
                        risk = risk,
                        mode = mode,
                        sessionId = reqSessionId,
                    )
                }
            }

            "approval_resolved" -> {
                val approvalId = json.optString("approvalId").ifEmpty { json.optString("id") }
                val decision = json.optString("decision", "allow")
                val by = json.optString("by", "user")
                val matched = pendingApprovals.find { it.approvalId == approvalId }
                pendingApprovals = pendingApprovals.filterNot { it.approvalId == approvalId }
                list.add(
                    TimelineItem.ApprovalNotice(
                        id = "appr-$seq-$approvalId",
                        seq = seq,
                        ts = ts,
                        approvalId = approvalId,
                        summary = matched?.summary.orEmpty(),
                        decision = decision,
                        by = by,
                    ),
                )
                changed = true
            }

            "question" -> {
                val questionId = json.optString("id", "").trim().ifEmpty { "q-${seqKey(seq)}" }
                val parsedQuestions = parseSseQuestionItems(json)
                if (parsedQuestions.isNotEmpty()) {
                    finalizePartialAssistants(list)
                    val existingIdx = list.indexOfFirst {
                        it is TimelineItem.AgentQuestion && it.questionId == questionId
                    }
                    if (existingIdx >= 0) {
                        val prev = list[existingIdx] as TimelineItem.AgentQuestion
                        list[existingIdx] = prev.copy(
                            seq = maxOf(prev.seq, seq),
                            ts = ts.ifEmpty { prev.ts },
                            questions = parsedQuestions,
                        )
                    } else {
                        list.add(
                            TimelineItem.AgentQuestion(
                                id = "question-$questionId",
                                seq = seq,
                                ts = ts,
                                questionId = questionId,
                                questions = parsedQuestions,
                            ),
                        )
                    }
                    changed = true
                }
            }

            "question_resolved" -> {
                val questionId = json.optString("id", "").trim()
                val cancelled = json.optBoolean("cancelled", false)
                val summaryFromEvent = summarizeSseQuestionAnswers(json)
                val targetIdx = list.indexOfLast {
                    it is TimelineItem.AgentQuestion && it.questionId == questionId
                }
                if (targetIdx >= 0) {
                    val prev = list[targetIdx] as TimelineItem.AgentQuestion
                    list[targetIdx] = prev.copy(
                        resolved = true,
                        cancelled = cancelled,
                        answerSummary = prev.answerSummary.ifEmpty { summaryFromEvent },
                    )
                    changed = true
                }
            }

            "plan_proposed" -> {
                val planId = json.optString("id", "").trim().ifEmpty { "plan-${seqKey(seq)}" }
                val planText = json.optString("text", "")
                val parsedSteps = parseSsePlanSteps(json)
                if (planText.isNotBlank() || parsedSteps.isNotEmpty()) {
                    finalizePartialAssistants(list)
                    val existingIdx = list.indexOfFirst {
                        it is TimelineItem.PlanProposal && it.planId == planId
                    }
                    if (existingIdx >= 0) {
                        val prev = list[existingIdx] as TimelineItem.PlanProposal
                        list[existingIdx] = prev.copy(
                            seq = maxOf(prev.seq, seq),
                            ts = ts.ifEmpty { prev.ts },
                            text = planText.ifEmpty { prev.text },
                            steps = parsedSteps.ifEmpty { prev.steps },
                        )
                    } else {
                        list.add(
                            TimelineItem.PlanProposal(
                                id = "plan-$planId",
                                seq = seq,
                                ts = ts,
                                planId = planId,
                                text = planText,
                                steps = parsedSteps,
                            ),
                        )
                    }
                    changed = true
                }
            }

            "plan_resolved" -> {
                val planId = json.optString("id", "").trim()
                val decision = json.optString("decision", "").trim()
                val mode = json.optString("mode", "").trim()
                val cancelled = json.optBoolean("cancelled", false)
                val targetIdx = list.indexOfLast {
                    it is TimelineItem.PlanProposal && it.planId == planId
                }
                if (targetIdx >= 0) {
                    val prev = list[targetIdx] as TimelineItem.PlanProposal
                    list[targetIdx] = prev.copy(
                        resolved = true,
                        decision = decision.ifEmpty { prev.decision },
                        mode = mode.ifEmpty { prev.mode },
                        cancelled = cancelled,
                    )
                    changed = true
                }
                // Chỉ đồng bộ chế độ quyền phiên khi là sự kiện trực tiếp (tránh ghi đè khi phát lại lịch sử).
                if (decision == "approve" && !cancelled && mode.isNotEmpty() && replayBuffer == null) {
                    val canonicalMode = normalizePlanPermissionMode(mode)
                    if (canonicalMode.isNotEmpty()) {
                        fx.sessionTransforms.add { it.copy(permissionMode = canonicalMode) }
                    }
                }
            }

            "status" -> {
                val prevSessionState = sessionState
                val state = json.optString("state", "idle")
                val detail = json.optString("detail", "")
                sessionState = state
                sessionStatusDetail = detail
                fx.sessionTransforms.add { it.copy(state = state) }
                if (state == "running") {
                    // Gom: cả lô chỉ khởi động dịch vụ một lần với seq "running" mới nhất.
                    fx.runningSeq = seq
                }
                if (state == "idle" || state == "error") {
                    for (i in list.indices) {
                        val it = list[i]
                        when {
                            it is TimelineItem.AssistantMessage && it.partial -> list[i] = it.copy(partial = false)
                            it is TimelineItem.ToolStep && !it.isDone -> list[i] = it.copy(isDone = true)
                            it is TimelineItem.SubagentTask && it.status == "running" -> {
                                val shouldFinalize = state == "error" ||
                                    prevSessionState == "stopping" ||
                                    !it.background
                                if (shouldFinalize) {
                                    val finalStatus = when {
                                        state == "error" -> "failed"
                                        prevSessionState == "stopping" -> "stopped"
                                        it.resultReceived && !it.resultOk -> "failed"
                                        else -> "completed"
                                    }
                                    list[i] = it.copy(
                                        status = finalStatus,
                                        durationMs = it.durationMs ?: computeDurationMs(it.ts, ts),
                                        childItems = finalizeSubagentChildren(it.childItems),
                                    )
                                }
                            }
                        }
                    }
                    changed = true
                    if (currentTurnHasFileChanges) {
                        currentTurnHasFileChanges = false
                        fileChangeReloadTick++
                    }
                    fx.refreshQueue = true
                }
            }

            "compacted" -> {
                val beforeTokens = when {
                    json.has("before") && !json.isNull("before") ->
                        json.optLong("before", 0L).coerceAtLeast(0L)
                    json.has("beforeTokens") && !json.isNull("beforeTokens") ->
                        json.optLong("beforeTokens", 0L).coerceAtLeast(0L)
                    else -> 0L
                }
                val afterTokens = when {
                    json.has("after") && !json.isNull("after") ->
                        json.optLong("after", 0L).coerceAtLeast(0L)
                    json.has("afterTokens") && !json.isNull("afterTokens") ->
                        json.optLong("afterTokens", 0L).coerceAtLeast(0L)
                    else -> 0L
                }
                val detail = json.optString("detail", "").trim()
                if (sessionState == "compacting") {
                    sessionState = "idle"
                    sessionStatusDetail = ""
                }
                list.add(
                    TimelineItem.CompactedNotice(
                        id = "compact-$seq-${System.currentTimeMillis()}",
                        seq = seq,
                        ts = ts,
                        beforeTokens = beforeTokens,
                        afterTokens = afterTokens,
                        detail = detail,
                    ),
                )
                changed = true
            }

            "result" -> {
                val costUsd: Double? = if (json.has("costUsd") && !json.isNull("costUsd")) {
                    json.optDouble("costUsd", Double.NaN).takeIf { !it.isNaN() }
                } else {
                    null
                }
                val costCumulative: Double? = if (json.has("costCumulative") && !json.isNull("costCumulative")) {
                    json.optDouble("costCumulative", Double.NaN).takeIf { !it.isNaN() }
                } else {
                    null
                }
                val durationMs = json.optLong("durationMs", 0L)
                val numTurns = json.optInt("numTurns", 1)
                val inputTokens = json.optInt("inputTokens", 0)
                val outputTokens = json.optInt("outputTokens", 0)
                val contextTokens = json.optLong("contextTokens", 0L)
                val contextWindow = json.optLong("contextWindow", 0L)

                sessionState = "idle"
                sessionStatusDetail = ""
                // Dùng ts của sự kiện, không dùng giờ hiện tại: khi mở phiên, sự kiện cũ được phát lại và trước đây
                // làm phiên nhảy lên đầu thanh bên chỉ vì vừa bấm vào.
                fx.sessionTransforms.add { it.copy(state = "idle", updatedAt = laterIso(it.updatedAt, ts)) }
                finalizePartialAssistants(list)
                list.add(
                    TimelineItem.TurnResult(
                        id = "res-${seqKey(seq)}",
                        seq = seq,
                        ts = ts,
                        costUsd = costUsd,
                        costCumulative = costCumulative,
                        durationMs = durationMs,
                        numTurns = numTurns,
                        inputTokens = inputTokens,
                        outputTokens = outputTokens,
                        contextTokens = contextTokens,
                        contextWindow = contextWindow,
                    ),
                )
                changed = true
                if (currentTurnHasFileChanges) {
                    currentTurnHasFileChanges = false
                    fileChangeReloadTick++
                }
                fx.refreshQueue = true
                fx.refreshThumbnail = true
            }

            "error" -> {
                val message = json.optString("message", "Đã xảy ra lỗi từ daemon")
                list.add(localErrorItem(message, seq = seq, ts = ts))
                changed = true
            }
        }
        return changed
    }

    /** Đóng mọi tin trợ lý đang dở (partial) ngay trong [list], không sao chép cả danh sách. */
    private fun finalizePartialAssistants(list: MutableList<TimelineItem>) {
        for (i in list.indices) {
            val it = list[i]
            if (it is TimelineItem.AssistantMessage && it.partial) list[i] = it.copy(partial = false)
        }
    }

    /** Trích JSONObject từ giá trị `input` của sự kiện `tool_use` (hoặc chuỗi JSON đã định dạng). */
    private fun extractJsonObject(raw: Any?): JSONObject? = when (raw) {
        is JSONObject -> raw
        is String -> {
            val trimmed = raw.trim()
            if (trimmed.startsWith("{")) runCatching { JSONObject(trimmed) }.getOrNull() else null
        }
        else -> null
    }

    /** Kiểm tra cờ chạy nền trong `input` của Agent/Task/Bash. */
    private fun isRunInBackground(inputObj: JSONObject?): Boolean {
        if (inputObj == null) return false
        return inputObj.optBoolean("run_in_background", false) ||
            inputObj.optBoolean("runInBackground", false)
    }

    /** Tính thời lượng (ms) giữa hai mốc ISO; trả null nếu không đọc được hoặc âm. */
    private fun computeDurationMs(startTs: String, endTs: String): Long? {
        val start = parseIsoMillis(startTs) ?: return null
        val end = parseIsoMillis(endTs) ?: return null
        val diff = end - start
        return if (diff >= 0L) diff else null
    }

    /** Đóng mọi tin trợ lý dang dở và bước công cụ chưa xong bên trong thẻ agent phụ. */
    private fun finalizeSubagentChildren(children: List<TimelineItem>): List<TimelineItem> {
        if (children.isEmpty()) return children
        var modified = false
        val out = children.map { child ->
            when {
                child is TimelineItem.AssistantMessage && child.partial -> {
                    modified = true
                    child.copy(partial = false)
                }
                child is TimelineItem.ToolStep && !child.isDone -> {
                    modified = true
                    child.copy(isDone = true)
                }
                else -> child
            }
        }
        return if (modified) out else children
    }

    /** Tìm chỉ số thẻ agent phụ cha theo `parentToolUseId` (khớp trực tiếp hoặc lồng trong bước con). */
    private fun findSubagentIndexByParent(list: List<TimelineItem>, parentToolUseId: String): Int {
        val direct = list.indexOfLast { it is TimelineItem.SubagentTask && it.toolUseId == parentToolUseId }
        if (direct >= 0) return direct
        return list.indexOfLast { item ->
            item is TimelineItem.SubagentTask && item.childItems.any { child ->
                child is TimelineItem.ToolStep && child.toolUseId == parentToolUseId
            }
        }
    }

    /** Đảm bảo có thẻ agent phụ cha cho `parentToolUseId` để sự kiện con không lẫn ra timeline chính. */
    private fun ensureParentSubagentIndex(
        list: MutableList<TimelineItem>,
        parentToolUseId: String,
        seq: Int,
        ts: String,
    ): Int {
        val existing = findSubagentIndexByParent(list, parentToolUseId)
        if (existing >= 0) return existing
        val toolIdx = list.indexOfLast { it is TimelineItem.ToolStep && it.toolUseId == parentToolUseId }
        if (toolIdx >= 0) {
            val prevTool = list[toolIdx] as TimelineItem.ToolStep
            val prevInput = extractJsonObject(prevTool.inputFormatted)
            val shortTool = prevTool.tool.removePrefix("mcp__android__")
            val isBgBash = shortTool.equals("Bash", ignoreCase = true)
            val bg = isBgBash || isRunInBackground(prevInput)
            list[toolIdx] = TimelineItem.SubagentTask(
                id = "subagent-$parentToolUseId",
                seq = prevTool.seq,
                ts = prevTool.ts.ifEmpty { ts },
                toolUseId = parentToolUseId,
                toolName = shortTool,
                isBackgroundBash = isBgBash,
                description = prevInput?.optString("description", "").orEmpty().trim()
                    .ifEmpty { if (isBgBash) "" else prevTool.summary },
                prompt = if (isBgBash) {
                    prevInput?.optString("command", "").orEmpty().trim()
                } else {
                    prevInput?.optString("prompt", "").orEmpty().trim()
                },
                subagentType = prevInput?.optString("subagent_type", "").orEmpty().trim(),
                model = prevInput?.optString("model", "").orEmpty().trim(),
                background = bg,
                status = when {
                    bg -> if (prevTool.isDone && !prevTool.ok) "failed" else "backgrounded"
                    prevTool.isDone -> if (prevTool.ok) "completed" else "failed"
                    else -> "running"
                },
                resultText = prevTool.resultText,
                resultOk = prevTool.ok,
                resultReceived = prevTool.isDone,
                inputFormatted = prevTool.inputFormatted,
            )
            return toolIdx
        }
        finalizePartialAssistants(list)
        list.add(
            TimelineItem.SubagentTask(
                id = "subagent-$parentToolUseId",
                seq = seq,
                ts = ts,
                toolUseId = parentToolUseId,
                toolName = "Agent",
                status = "running",
            ),
        )
        return list.lastIndex
    }

    /** Gom `tool_use` con (có `parentToolUseId`) vào thẻ agent phụ cha. */
    private fun applySubagentChildToolUse(
        list: MutableList<TimelineItem>,
        parentToolUseId: String,
        step: TimelineItem.ToolStep,
    ) {
        val parentIdx = ensureParentSubagentIndex(list, parentToolUseId, step.seq, step.ts)
        val parent = list[parentIdx] as TimelineItem.SubagentTask
        val children = parent.childItems.toMutableList()
        finalizePartialAssistants(children)
        val existingIdx = children.indexOfFirst { it is TimelineItem.ToolStep && it.toolUseId == step.toolUseId }
        if (existingIdx >= 0) {
            children[existingIdx] = step
        } else {
            children.add(step)
        }
        list[parentIdx] = parent.copy(childItems = children)
    }

    /** Gom `assistant_text` con (có `parentToolUseId`) vào thẻ agent phụ cha. */
    private fun applySubagentChildAssistantText(
        list: MutableList<TimelineItem>,
        parentToolUseId: String,
        seq: Int,
        ts: String,
        text: String,
        partial: Boolean,
    ): Boolean {
        val parentIdx = ensureParentSubagentIndex(list, parentToolUseId, seq, ts)
        val parent = list[parentIdx] as TimelineItem.SubagentTask
        val children = parent.childItems.toMutableList()
        val lastIdx = children.indexOfLast { it is TimelineItem.AssistantMessage && it.partial }
        var changed = false
        if (partial) {
            if (lastIdx >= 0 && lastIdx == children.lastIndex) {
                val prev = children[lastIdx] as TimelineItem.AssistantMessage
                children[lastIdx] = prev.copy(
                    text = prev.text + text,
                    seq = maxOf(prev.seq, seq),
                    ts = ts,
                )
                changed = true
            } else if (text.isNotEmpty()) {
                children.add(
                    TimelineItem.AssistantMessage(
                        id = "subast-$parentToolUseId-${seqKey(seq)}",
                        seq = seq,
                        ts = ts,
                        text = text,
                        partial = true,
                    ),
                )
                changed = true
            }
        } else {
            if (lastIdx >= 0) {
                val prev = children[lastIdx] as TimelineItem.AssistantMessage
                children[lastIdx] = prev.copy(
                    text = if (text.isNotEmpty()) text else prev.text,
                    partial = false,
                    seq = maxOf(prev.seq, seq),
                    ts = ts,
                )
                changed = true
            } else if (text.isNotEmpty()) {
                children.add(
                    TimelineItem.AssistantMessage(
                        id = "subast-$parentToolUseId-${seqKey(seq)}",
                        seq = seq,
                        ts = ts,
                        text = text,
                        partial = false,
                    ),
                )
                changed = true
            }
        }
        if (changed) {
            list[parentIdx] = parent.copy(childItems = children)
        }
        return changed
    }

    /** Cập nhật `tool_result` của bước con trong thẻ agent phụ (theo `parentToolUseId` hoặc khớp `toolUseId` bước con). */
    private fun applySubagentChildToolResult(
        list: MutableList<TimelineItem>,
        parentToolUseId: String,
        toolUseId: String,
        ok: Boolean,
        resultText: String,
        hasImage: Boolean,
    ): Boolean {
        if (parentToolUseId.isNotEmpty()) {
            val parentIdx = findSubagentIndexByParent(list, parentToolUseId)
            if (parentIdx < 0) return false
            val parent = list[parentIdx] as TimelineItem.SubagentTask
            val children = parent.childItems.toMutableList()
            val targetIdx = if (toolUseId.isNotEmpty()) {
                children.indexOfLast { it is TimelineItem.ToolStep && it.toolUseId == toolUseId }
            } else {
                children.indexOfLast { it is TimelineItem.ToolStep && !it.isDone }
            }
            if (targetIdx < 0) return false
            val prev = children[targetIdx] as TimelineItem.ToolStep
            children[targetIdx] = prev.copy(
                isDone = true,
                ok = ok,
                resultText = resultText,
                hasImage = hasImage,
            )
            list[parentIdx] = parent.copy(childItems = children)
            return true
        }
        if (toolUseId.isEmpty()) return false
        for (i in list.lastIndex downTo 0) {
            val parent = list[i] as? TimelineItem.SubagentTask ?: continue
            val targetIdx = parent.childItems.indexOfLast {
                it is TimelineItem.ToolStep && it.toolUseId == toolUseId
            }
            if (targetIdx >= 0) {
                val children = parent.childItems.toMutableList()
                val prev = children[targetIdx] as TimelineItem.ToolStep
                children[targetIdx] = prev.copy(
                    isDone = true,
                    ok = ok,
                    resultText = resultText,
                    hasImage = hasImage,
                )
                list[i] = parent.copy(childItems = children)
                return true
            }
        }
        return false
    }

    /** Chuẩn hoá trạng thái từ sự kiện SSE `task`. */
    private fun normalizeTaskStatus(raw: String): String = when (raw.trim().lowercase(Locale.ROOT)) {
        "running", "in_progress", "started", "pending" -> "running"
        "completed", "complete", "done", "success", "succeeded" -> "completed"
        "failed", "fail", "error", "errored" -> "failed"
        "stopped", "cancelled", "canceled", "aborted", "killed", "interrupted" -> "stopped"
        else -> ""
    }

    /** Gộp sự kiện SSE `task` (started/progress/updated/done) vào bản ghi `TimelineItem.SubagentTask`. */
    private fun applyTaskEvent(
        list: MutableList<TimelineItem>,
        json: JSONObject,
        seq: Int,
        ts: String,
    ): Boolean {
        val taskId = json.optString("taskId", "").trim()
        val toolUseId = json.optString("toolUseId", "").trim()
        val phase = json.optString("phase", "").trim().lowercase(Locale.ROOT)
        val description = json.optString("description", "").trim()
        val subagentType = json.optString("subagentType", "").trim()
        val background = if (json.has("background") && !json.isNull("background")) {
            json.optBoolean("background")
        } else {
            null
        }
        val normalizedStatus = normalizeTaskStatus(json.optString("status", ""))
        val tokens = if (json.has("tokens") && !json.isNull("tokens")) {
            json.optLong("tokens", -1L).takeIf { it >= 0L }
        } else {
            null
        }
        val toolUses = if (json.has("toolUses") && !json.isNull("toolUses")) {
            json.optInt("toolUses", -1).takeIf { it >= 0 }
        } else {
            null
        }
        val durationMs = if (json.has("durationMs") && !json.isNull("durationMs")) {
            json.optLong("durationMs", -1L).takeIf { it >= 0L }
        } else {
            null
        }
        val lastTool = json.optString("lastTool", "").trim()
        val summary = json.optString("summary", "").trim()

        val subIdx = when {
            toolUseId.isNotEmpty() -> list.indexOfLast {
                it is TimelineItem.SubagentTask && (
                    it.toolUseId == toolUseId || (taskId.isNotEmpty() && it.taskId == taskId)
                    )
            }
            taskId.isNotEmpty() -> list.indexOfLast {
                it is TimelineItem.SubagentTask && it.taskId == taskId
            }
            else -> -1
        }
        if (subIdx >= 0) {
            val prev = list[subIdx] as TimelineItem.SubagentTask
            val nextStatus = when {
                normalizedStatus.isNotEmpty() -> normalizedStatus
                phase == "started" -> "running"
                phase == "progress" && (prev.status == "backgrounded" || prev.status.isEmpty()) -> "running"
                phase == "done" -> if (prev.status == "running" || prev.status == "backgrounded") "completed" else prev.status
                else -> prev.status.ifEmpty { "running" }
            }
            val isTerminal = nextStatus != "running" && nextStatus != "backgrounded"
            val nextDurationMs = when {
                durationMs != null -> durationMs
                isTerminal -> computeDurationMs(prev.ts, ts) ?: prev.durationMs
                else -> prev.durationMs
            }
            val nextChildren = if (isTerminal) {
                finalizeSubagentChildren(prev.childItems)
            } else {
                prev.childItems
            }
            list[subIdx] = prev.copy(
                taskId = taskId.ifEmpty { prev.taskId },
                toolUseId = toolUseId.ifEmpty { prev.toolUseId },
                description = description.ifEmpty { prev.description },
                subagentType = subagentType.ifEmpty { prev.subagentType },
                background = background ?: prev.background,
                status = nextStatus,
                tokens = tokens ?: prev.tokens,
                toolUses = toolUses ?: prev.toolUses,
                durationMs = nextDurationMs,
                lastTool = lastTool.ifEmpty { prev.lastTool },
                summary = summary.ifEmpty { prev.summary },
                hasTaskEvents = true,
                childItems = nextChildren,
            )
            return true
        }

        if (toolUseId.isNotEmpty()) {
            val toolIdx = list.indexOfLast { it is TimelineItem.ToolStep && it.toolUseId == toolUseId }
            if (toolIdx >= 0) {
                val prevTool = list[toolIdx] as TimelineItem.ToolStep
                val prevInput = extractJsonObject(prevTool.inputFormatted)
                val shortTool = prevTool.tool.removePrefix("mcp__android__")
                val isBgBash = shortTool.equals("Bash", ignoreCase = true)
                val nextStatus = when {
                    normalizedStatus.isNotEmpty() -> normalizedStatus
                    phase == "started" || phase == "progress" -> "running"
                    phase == "done" -> if (prevTool.isDone && !prevTool.ok) "failed" else "completed"
                    else -> "running"
                }
                val isTerminal = nextStatus != "running" && nextStatus != "backgrounded"
                list[toolIdx] = TimelineItem.SubagentTask(
                    id = "subagent-$toolUseId",
                    seq = prevTool.seq,
                    ts = prevTool.ts.ifEmpty { ts },
                    toolUseId = toolUseId,
                    taskId = taskId,
                    toolName = shortTool,
                    isBackgroundBash = isBgBash,
                    description = description.ifEmpty {
                        prevInput?.optString("description", "").orEmpty().trim()
                            .ifEmpty { if (isBgBash) "" else prevTool.summary }
                    },
                    prompt = if (isBgBash) {
                        prevInput?.optString("command", "").orEmpty().trim()
                    } else {
                        prevInput?.optString("prompt", "").orEmpty().trim()
                    },
                    subagentType = subagentType.ifEmpty {
                        prevInput?.optString("subagent_type", "").orEmpty().trim()
                    },
                    model = prevInput?.optString("model", "").orEmpty().trim(),
                    background = background ?: (isBgBash || isRunInBackground(prevInput)),
                    status = nextStatus,
                    tokens = tokens,
                    toolUses = toolUses,
                    durationMs = durationMs
                        ?: if (isTerminal) computeDurationMs(prevTool.ts, ts) else null,
                    lastTool = lastTool,
                    summary = summary,
                    resultText = prevTool.resultText,
                    resultOk = prevTool.ok,
                    resultReceived = prevTool.isDone,
                    hasTaskEvents = true,
                    inputFormatted = prevTool.inputFormatted,
                )
                return true
            }
        }

        if (toolUseId.isEmpty() && taskId.isEmpty() && description.isEmpty()) {
            return false
        }
        val keyPart = toolUseId.ifEmpty { taskId }.ifEmpty { seqKey(seq) }
        val nextStatus = when {
            normalizedStatus.isNotEmpty() -> normalizedStatus
            phase == "done" -> "completed"
            else -> "running"
        }
        finalizePartialAssistants(list)
        list.add(
            TimelineItem.SubagentTask(
                id = "subagent-$keyPart",
                seq = seq,
                ts = ts,
                toolUseId = toolUseId,
                taskId = taskId,
                toolName = "Agent",
                isBackgroundBash = false,
                description = description,
                subagentType = subagentType,
                background = background ?: false,
                status = nextStatus,
                tokens = tokens,
                toolUses = toolUses,
                durationMs = durationMs,
                lastTool = lastTool,
                summary = summary,
                hasTaskEvents = true,
            ),
        )
        return true
    }

    /** Đọc mảng câu hỏi từ sự kiện SSE `question`. */
    private fun parseSseQuestionItems(json: JSONObject): List<AgentQuestionItem> {
        val arr = json.optJSONArray("questions") ?: return emptyList()
        val out = ArrayList<AgentQuestionItem>(arr.length())
        for (i in 0 until arr.length()) {
            val qObj = arr.optJSONObject(i) ?: continue
            val qId = qObj.optString("id", "").trim()
            val header = qObj.optString("header", "").trim()
            val multiSelect = qObj.optBoolean("multiSelect", false)
            val optsArr = qObj.optJSONArray("options")
            val options = ArrayList<AgentQuestionOption>()
            if (optsArr != null) {
                for (j in 0 until optsArr.length()) {
                    val oObj = optsArr.optJSONObject(j) ?: continue
                    val label = oObj.optString("label", "").trim()
                    if (label.isEmpty()) continue
                    val desc = oObj.optString("description", "").trim()
                    options.add(AgentQuestionOption(label = label, description = desc))
                }
            }
            val qText = qObj.optString("question", "").trim()
                .ifEmpty { if (options.isNotEmpty()) "Câu hỏi ${i + 1}" else "" }
            if (qText.isEmpty()) continue
            out.add(
                AgentQuestionItem(
                    id = qId,
                    question = qText,
                    header = header,
                    options = options,
                    multiSelect = multiSelect,
                ),
            )
        }
        return out
    }

    /** Tóm tắt ngắn câu trả lời nếu sự kiện `question_resolved` có kèm trường `answers`. */
    private fun summarizeSseQuestionAnswers(json: JSONObject): String {
        val obj = json.optJSONObject("answers") ?: return ""
        val parts = ArrayList<String>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val v = obj.opt(k)
            val formatted = when (v) {
                is org.json.JSONArray -> {
                    val items = ArrayList<String>()
                    for (i in 0 until v.length()) {
                        val s = v.optString(i, "").trim()
                        if (s.isNotEmpty()) items.add(s)
                    }
                    items.joinToString(", ")
                }
                else -> v?.toString()?.trim().orEmpty()
            }
            if (formatted.isNotEmpty()) parts.add(formatted)
        }
        return parts.joinToString("; ")
    }

    /** Đọc danh sách bước tùy chọn từ sự kiện SSE `plan_proposed`. */
    private fun parseSsePlanSteps(json: JSONObject): List<PlanStepItem> {
        val arr = json.optJSONArray("steps") ?: return emptyList()
        val out = ArrayList<PlanStepItem>(arr.length())
        for (i in 0 until arr.length()) {
            when (val elem = arr.opt(i)) {
                is String -> {
                    val clean = elem.trim()
                    if (clean.isNotEmpty()) out.add(PlanStepItem(text = clean))
                }
                is JSONObject -> {
                    val stepText = elem.optString("text", "")
                        .ifEmpty { elem.optString("step", "") }
                        .ifEmpty { elem.optString("title", "") }
                        .trim()
                    if (stepText.isNotEmpty()) {
                        val status = elem.optString("status", "pending").trim().ifEmpty { "pending" }
                        out.add(PlanStepItem(text = stepText, status = status))
                    }
                }
            }
        }
        return out
    }

    private fun parseSseUserAttachments(json: JSONObject): List<MessageAttachment> {
        val arr = json.optJSONArray("attachments") ?: return emptyList()
        val list = mutableListOf<MessageAttachment>()
        for (i in 0 until arr.length()) {
            val item = arr.opt(i)
            when (item) {
                is String -> {
                    val p = item.trim()
                    if (p.isNotEmpty()) {
                        val n = p.substringAfterLast('/')
                        list.add(
                            MessageAttachment(
                                path = p,
                                name = n,
                                mime = guessMimeFromFilename(n),
                                thumbnail = AttachmentThumbnailCache.get(p) ?: AttachmentThumbnailCache.get(n),
                            ),
                        )
                    }
                }
                is JSONObject -> {
                    val p = item.optString("path").ifEmpty { item.optString("file") }.trim()
                    if (p.isNotEmpty()) {
                        val n = item.optString("name").ifEmpty { p.substringAfterLast('/') }
                        val m = item.optString("mime").ifEmpty { guessMimeFromFilename(n) }
                        val sz = item.optLong("size", 0L)
                        list.add(
                            MessageAttachment(
                                path = p,
                                name = n,
                                mime = m,
                                size = sz,
                                thumbnail = AttachmentThumbnailCache.get(p) ?: AttachmentThumbnailCache.get(n),
                            ),
                        )
                    }
                }
            }
        }
        return list
    }

    private fun updateSessionTitleIfNeeded(sessionId: String, firstMessage: String) {
        val transform = sessionTitleTransform(firstMessage) ?: return
        updateSessionInLocalLists(sessionId, transform)
    }

    /** Mốc muộn hơn trong hai chuỗi ISO (chuỗi rỗng coi như sớm nhất); không bao giờ lùi updatedAt. */
    private fun laterIso(current: String, candidate: String): String =
        if (candidate.isNotBlank() && candidate > current) candidate else current

    /** Phép đổi tiêu đề phiên theo tin đầu (null nếu tin rỗng); dùng chung cho lô sự kiện SSE. */
    private fun sessionTitleTransform(firstMessage: String): ((SessionSummary) -> SessionSummary)? {
        val shortTitle = firstMessage.trim().replace("\n", " ").take(60)
        if (shortTitle.isEmpty()) return null
        return { s ->
            if (s.title == "Phiên mới" || s.title.startsWith("Phiên mới") || s.title.isBlank()) {
                s.copy(title = shortTitle)
            } else {
                s
            }
        }
    }

    /** Lỗi không thuộc phiên chat đang mở: hiện ở khe thông báo chung, không chèn vào dòng chat. */
    private fun showAppNotice(message: String, retry: (() -> Unit)? = null) {
        appNotice = AppNotice(id = System.nanoTime(), message = message, retry = retry)
    }

    private fun appendLocalError(
        message: String,
        seq: Int = -1,
        ts: String = nowTimeLabel(),
    ) {
        timeline = timeline + localErrorItem(message, seq, ts)
    }

    private fun localErrorItem(message: String, seq: Int, ts: String): TimelineItem =
        TimelineItem.ErrorNotice(
            id = "err-${seqKey(seq)}",
            seq = seq,
            ts = ts,
            message = message,
        )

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

    private fun nowIsoString(): String =
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).format(Date())
}

/** Số phiên tối đa giữ trong bộ đệm timeline LRU khi chuyển qua lại. */
private const val SESSION_CACHE_MAX = 6

/** Id hàng đợi dự phòng theo chỉ số (DaemonClient: "q-<chỉ số>") khi daemon không trả id. */
private val QueueFallbackIdRegex = Regex("^q-\\d+$")

/** Rail ẩn: tay kéo + dải phủ lề nội dung cộng lại 44dp (vùng chạm tối thiểu, DESIGN §2). */
private val RailHandleWidth = 28.dp
private val RailEdgeOverlayWidth = 44.dp - RailHandleWidth

/** Chiều cao dải chạm thêm quanh vạch 64dp của tay kéo (căn giữa theo chiều dọc). */
private val RailHandleBandHeight = 160.dp

/**
 * Vuốt ngang bắt đầu trong [edgeWidth] mép trái nội dung (hơn 24dp sang phải) thì hiện lại rail.
 * Chỉ quan sát ở pass Initial và không tiêu thụ gì: chạm, kéo, chọn chữ ở mép vẫn tới nội dung.
 */
@androidx.compose.runtime.Composable
private fun Modifier.railEdgeSwipeObserver(
    edgeWidth: androidx.compose.ui.unit.Dp = RailEdgeOverlayWidth,
    onRestore: () -> Unit,
): Modifier {
    val currentOnRestore by androidx.compose.runtime.rememberUpdatedState(onRestore)
    return this.pointerInput(edgeWidth) {
        val edgePx = edgeWidth.toPx()
        val thresholdPx = 24.dp.toPx()
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (down.position.x > edgePx) return@awaitEachGesture
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed) break
                val dx = change.position.x - down.position.x
                val dy = kotlin.math.abs(change.position.y - down.position.y)
                if (dx > thresholdPx && dx > dy * 1.5f) {
                    currentOnRestore()
                    break
                }
            }
        }
    }
}

/** Vuốt ngang từ mép trái (hơn 24dp) để hiện lại rail đã ẩn. */
@androidx.compose.runtime.Composable
private fun Modifier.railRestoreSwipe(onRestore: () -> Unit): Modifier {
    var dragged by remember { mutableStateOf(0f) }
    val thresholdPx = with(androidx.compose.ui.platform.LocalDensity.current) { 24.dp.toPx() }
    val state = rememberDraggableState { delta -> dragged += delta }
    return this.draggable(
        state = state,
        orientation = Orientation.Horizontal,
        onDragStarted = { dragged = 0f },
        onDragStopped = {
            if (dragged > thresholdPx) onRestore()
            dragged = 0f
        },
    )
}

