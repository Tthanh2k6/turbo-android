package vn.trungthanh.turboandroid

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
import androidx.compose.foundation.lazy.rememberLazyListState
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

    // ───────────────────────────── UI State ─────────────────────────────
    private var currentScreen by mutableStateOf("chat")
    private var selectedSettingsTab by mutableStateOf("agents")
    private var showCommandPalette by mutableStateOf(false)
    private var pendingOpenFilePath by mutableStateOf<String?>(null)
    private var pendingTerminalCwd by mutableStateOf<String?>(null)
    private var prefillChatDraft by mutableStateOf<String?>(null)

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

    private var projects by mutableStateOf<List<ProjectItem>>(emptyList())
    private var sessions by mutableStateOf<List<SessionSummary>>(emptyList())
    private var activeSessionId by mutableStateOf<String?>(null)
    private var sessionState by mutableStateOf("idle")
    private var sessionStatusDetail by mutableStateOf("")
    private var timeline by mutableStateOf<List<TimelineItem>>(emptyList())

    private var searchResults by mutableStateOf<List<SessionSummary>?>(null)
    private var searchingContent by mutableStateOf(false)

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
                val listState = rememberLazyListState()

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

                // Tự động cuộn xuống cuối khi có tin nhắn hoặc bước công cụ mới
                val lastItemKey = timeline.lastOrNull()?.let {
                    "${it.id}-${(it as? TimelineItem.AssistantMessage)?.text?.length ?: 0}-${(it as? TimelineItem.ToolStep)?.isDone}"
                }
                LaunchedEffect(lastItemKey, activeSessionId) {
                    if (timeline.isNotEmpty()) {
                        val target = timeline.size - 1
                        val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
                        // Mở phiên / tải lại lịch sử: nhảy thẳng xuống cuối, không lướt qua cả cuộc trò chuyện.
                        // Chỉ cuộn mượt khi đang ở gần cuối và có tin mới.
                        if (target - lastVisible > 3) listState.scrollToItem(target)
                        else listState.animateScrollToItem(target)
                    }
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
                                    HiddenRailEdgeHandle(
                                        onRestoreRail = { setRailHiddenState(false) },
                                    )
                                }
                            }

                            Box(Modifier.weight(1f).fillMaxHeight()) {
                                Crossfade(targetState = currentScreen, label = "screen") { screen ->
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

                                        "settings", "agents", "mcp", "skills", "plugins", "github", "schedules" -> {
                                            val effectiveTab = if (screen != "settings") screen else selectedSettingsTab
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
                                            )
                                        }

                                        else -> ChatWorkspaceScreen(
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
                                            onCreateSession = { cwd, agId, model ->
                                                createNewSessionAndSwitch(
                                                    cwd = cwd,
                                                    agentId = agId,
                                                    model = model,
                                                )
                                            },
                                            onAddProject = { path -> addProjectFolder(path) },
                                            onTogglePinProject = { proj -> togglePinProject(proj) },
                                            onRemoveProject = { proj -> removeProjectFolder(proj) },
                                            onRenameSession = { sess, newTitle -> renameSession(sess, newTitle) },
                                            onTogglePinSession = { sess -> togglePinSession(sess) },
                                            onDeleteSession = { sess -> deleteSession(sess) },
                                            onSearchContent = { query -> searchSessionsContent(query) },
                                            onClearSearchContent = { searchResults = null },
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
                                            onChangeReverted = { changeId ->
                                                markChangeRevertedInTimeline(changeId)
                                            },
                                            onOpenFileInExplorer = { filePath ->
                                                pendingOpenFilePath = filePath
                                                currentScreen = "files"
                                            },
                                            onOpenSchedules = {
                                                selectedSettingsTab = "schedules"
                                                currentScreen = "settings"
                                            },
                                        )
                                    }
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
            currentScreen = dest
            setSidePanelCollapsed(destGroup, false)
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
                    appendLocalError("Không đổi được chế độ quyền của phiên: ${err.message}")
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
                    appendLocalError("Không đổi được chế độ quyền của phiên: ${err.message}")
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
                    appendLocalError("Không áp dụng được model/mức suy nghĩ cho phiên: ${err.message}")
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
                if (cleanId == activeSessionId && sessionState == "compacting") {
                    sessionState = "idle"
                    sessionStatusDetail = ""
                }
                appendLocalError("Không thu gọn được ngữ cảnh: ${err.message}")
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
                appendLocalError("Git $action thất bại: ${err.message}")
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
                    connectSseForSession(currentId, resetTimeline = false)
                }
                refreshActiveSessionQueue(currentId)
            }
            allSessions.isNotEmpty() -> {
                val first = allSessions.first()
                selectSession(first.id, first.cwd)
            }
            else -> {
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

    private fun selectSession(sessionId: String, cwd: String? = null) {
        if (!cwd.isNullOrBlank()) {
            selectedProjectPath = cwd
            DaemonConfig.saveSelectedProjectPath(this, cwd)
        }
        if (activeSessionId == sessionId && sseStream != null) {
            refreshActiveSessionQueue(sessionId)
            return
        }
        activeSessionId = sessionId
        val matched = sessions.find { it.id == sessionId }
        sessionState = matched?.state ?: "idle"
        sessionStatusDetail = ""
        sessionQueueState = SessionQueueState()
        currentTurnHasFileChanges = false
        connectSseForSession(sessionId, resetTimeline = true)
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
                        queueBusy = false
                        appendLocalError("Tải tệp đính kèm \"${att.name}\" vào hàng đợi thất bại: ${err.message}")
                        return@launch
                    }
                    uploadedPaths.add(uploaded.path)
                }
            }
            val res = withContext(Dispatchers.IO) {
                DaemonApi.enqueueSessionPrompt(url, token, sessionId, text, uploadedPaths)
            }
            queueBusy = false
            res.onSuccess { updatedQueue ->
                if (sessionId == activeSessionId) {
                    sessionQueueState = updatedQueue
                }
            }.onFailure { err ->
                appendLocalError("Không thêm được vào hàng đợi: ${err.message}")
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
        val sid = activeSessionId ?: return
        val url = daemonUrl
        val token = daemonToken
        sessionQueueState = sessionQueueState.copy(
            items = sessionQueueState.items.filterNot { it.id == itemId },
        )
        queueBusy = true
        ioScope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.deleteSessionQueueItem(url, token, sid, itemId)
            }
            queueBusy = false
            res.onSuccess { st ->
                if (sid == activeSessionId) sessionQueueState = st
            }.onFailure {
                refreshActiveSessionQueue(sid)
            }
        }
    }

    private fun markChangeRevertedInTimeline(changeId: String) {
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
                appendLocalError("Không thêm được dự án \"$clean\": ${err.message}")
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
                appendLocalError("Không ghim được dự án: ${err.message}")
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
                appendLocalError("Không bỏ được dự án khỏi danh sách: ${err.message}")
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
                appendLocalError("Không tạo được phiên mới: ${err.message ?: "kiểm tra kết nối daemon"}")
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
                appendLocalError("Đổi tên phiên thất bại: ${err.message}")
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
                appendLocalError("Không ghim được phiên: ${err.message}")
            }
        }
    }

    private fun deleteSession(session: SessionSummary) {
        val url = daemonUrl
        val token = daemonToken
        val wasActive = activeSessionId == session.id
        sessions = sessions.filterNot { it.id == session.id }
        projects = projects.map { p ->
            p.copy(sessions = p.sessions.filterNot { it.id == session.id })
        }
        searchResults = searchResults?.filterNot { it.id == session.id }

        if (wasActive) {
            sseStream?.stop()
            sseStream = null
            timeline = emptyList()
            val nextSession = sessions.firstOrNull { it.cwd == session.cwd } ?: sessions.firstOrNull()
            if (nextSession != null) {
                selectSession(nextSession.id, nextSession.cwd)
            } else {
                activeSessionId = null
                sessionState = "idle"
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
                appendLocalError("Xoá phiên thất bại: ${err.message}")
                refreshProjectsAndSessions()
            }
        }
    }

    private fun searchSessionsContent(query: String) {
        val clean = query.trim()
        if (clean.isEmpty()) {
            searchResults = null
            return
        }
        val url = daemonUrl
        val token = daemonToken
        searchingContent = true
        ioScope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.searchSessions(url, token, clean)
            }
            searchingContent = false
            res.onSuccess { list ->
                searchResults = list
            }.onFailure { err ->
                appendLocalError("Tìm kiếm thất bại: ${err.message}")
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
        timeline = timeline + optimistic
        sessionState = "running"
        val nowIso = nowIsoString()
        updateSessionInLocalLists(sessionId) {
            it.copy(state = "running", updatedAt = nowIso, messageCount = it.messageCount + 1)
        }
        updateSessionTitleIfNeeded(sessionId, text.ifBlank { pendingAttachments.firstOrNull()?.name.orEmpty() })

        AgentRunService.startForSession(
            context = this,
            sessionId = sessionId,
            afterSeq = seenSeqs.maxOrNull() ?: 0,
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
                        sessionState = "error"
                        updateSessionInLocalLists(sessionId) { it.copy(state = "error") }
                        AgentRunService.notifySessionStopped(sessionId)
                        appendLocalError("Tải tệp đính kèm \"${att.name}\" thất bại: ${err.message}")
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

            if (resolvedMessageAttachments.isNotEmpty()) {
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
                sessionState = "error"
                updateSessionInLocalLists(sessionId) { it.copy(state = "error") }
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
                updateSessionInLocalLists(sessionId) { it.copy(state = "idle") }
                AgentRunService.notifySessionStopped(sessionId)
            }.onFailure { err ->
                sessionState = "idle"
                sessionStatusDetail = ""
                updateSessionInLocalLists(sessionId) { it.copy(state = "idle") }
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
                currentTurnHasFileChanges = false
                val text = json.optString("text", "")
                updateSessionTitleIfNeeded(sessionId, text)
                val sseAttachments = parseSseUserAttachments(json)
                val optIdx = timeline.indexOfFirst {
                    it is TimelineItem.UserMessage && it.seq == -1 &&
                        (it.text.trim() == text.trim() || (it.attachments.isNotEmpty() && text.contains(it.text.trim())))
                }
                val optimisticAttachments = if (optIdx >= 0) {
                    (timeline[optIdx] as? TimelineItem.UserMessage)?.attachments.orEmpty()
                } else {
                    emptyList()
                }
                val mergedAttachments = when {
                    optimisticAttachments.isNotEmpty() -> optimisticAttachments
                    sseAttachments.isNotEmpty() -> sseAttachments
                    else -> extractFallbackAttachmentsFromText(text)
                }
                val realItem = TimelineItem.UserMessage(
                    id = "user-$seq",
                    seq = seq,
                    ts = ts,
                    text = text,
                    attachments = mergedAttachments,
                )
                timeline = if (optIdx >= 0) {
                    timeline.toMutableList().apply { set(optIdx, realItem) }
                } else {
                    timeline + realItem
                }
                refreshActiveSessionQueue(sessionId)
            }

            "file_change" -> {
                val parsedChange = DaemonApi.parseSseFileChangeEvent(json, seq, ts)
                if (parsedChange != null) {
                    currentTurnHasFileChanges = true
                    val list = timeline.toMutableList()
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
                    timeline = list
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
                if (tool in setOf("Edit", "Write", "MultiEdit", "NotebookEdit", "fileChange", "edit_file", "write_file")) {
                    currentTurnHasFileChanges = true
                }
                val inputVal = json.opt("input")
                val formatted = DaemonApi.formatJsonInput(inputVal)
                val summary = json.optString("summary").ifEmpty {
                    DaemonApi.buildFallbackSummary(tool, inputVal)
                }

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
                updateSessionInLocalLists(sessionId) { it.copy(state = state) }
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
                    if (currentTurnHasFileChanges) {
                        currentTurnHasFileChanges = false
                        fileChangeReloadTick++
                    }
                    refreshActiveSessionQueue(sessionId)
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
                timeline = timeline + TimelineItem.CompactedNotice(
                    id = "compact-$seq-${System.currentTimeMillis()}",
                    seq = seq,
                    ts = ts,
                    beforeTokens = beforeTokens,
                    afterTokens = afterTokens,
                    detail = detail,
                )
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
                updateSessionInLocalLists(sessionId) { it.copy(state = "idle", updatedAt = nowIsoString()) }
                timeline = timeline.map {
                    if (it is TimelineItem.AssistantMessage && it.partial) it.copy(partial = false) else it
                } + TimelineItem.TurnResult(
                    id = "res-$seq",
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
                )
                if (currentTurnHasFileChanges) {
                    currentTurnHasFileChanges = false
                    fileChangeReloadTick++
                }
                refreshActiveSessionQueue(sessionId)
                refreshScreenThumbnail(fullRes = false)
            }

            "error" -> {
                val message = json.optString("message", "Đã xảy ra lỗi từ daemon")
                appendLocalError(message, seq = seq, ts = ts)
            }
        }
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
        val shortTitle = firstMessage.trim().replace("\n", " ").take(60)
        if (shortTitle.isEmpty()) return
        updateSessionInLocalLists(sessionId) { s ->
            if (s.title == "Phiên mới" || s.title.startsWith("Phiên mới") || s.title.isBlank()) {
                s.copy(title = shortTitle, updatedAt = nowIsoString())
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

    private fun nowIsoString(): String =
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).format(Date())
}
