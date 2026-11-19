package vn.trungthanh.turboandroid

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

private val DEMO_PROMPTS = listOf(
    "Mở Cài đặt rồi vào mục Wi-Fi",
    "Kiểm tra ứng dụng đang mở và đọc cây giao diện màn hình",
    "Liệt kê các ứng dụng bên thứ ba đã cài trên máy",
)

// ───────────────────────────── 01 — Màn hình Chat & Dự án chính ─────────────────────────────

@Composable
fun ChatWorkspaceScreen(
    daemonUrl: String,
    daemonToken: String,
    projects: List<ProjectItem>,
    activeSessionId: String?,
    activeSessionTitle: String,
    activeSessionCwd: String,
    activeSessionAgentId: String,
    activeSessionModel: String,
    selectedProjectPath: String,
    selectedAgentId: String,
    sessionState: String,
    sessionStatusDetail: String,
    timeline: List<TimelineItem>,
    listState: LazyListState,
    agents: List<AgentInfo>,
    agentDetails: List<AgentDetail>,
    searchResults: List<SessionSummary>?,
    searchingContent: Boolean,
    sseConnected: Boolean,
    sseReconnecting: Boolean,
    healthOk: Boolean,
    screenThumb: ImageBitmap?,
    screenFull: ImageBitmap?,
    screenLoading: Boolean,
    screenUpdatedLabel: String,
    onSelectSession: (SessionSummary) -> Unit,
    onSelectProjectPath: (String) -> Unit,
    onSelectAgent: (String) -> Unit,
    onCreateSession: (cwd: String, agentId: String, model: String) -> Unit,
    onAddProject: (String) -> Unit,
    onTogglePinProject: (ProjectItem) -> Unit,
    onRemoveProject: (ProjectItem) -> Unit,
    onRenameSession: (SessionSummary, String) -> Unit,
    onTogglePinSession: (SessionSummary) -> Unit,
    onDeleteSession: (SessionSummary) -> Unit,
    onSearchContent: (String) -> Unit,
    onClearSearchContent: () -> Unit,
    onSendMessage: (text: String, attachments: List<PendingAttachment>) -> Unit,
    onStopSession: () -> Unit,
    onRefreshScreen: (Boolean) -> Unit,
    onOpenAgentsPage: () -> Unit,
    onOpenSettings: () -> Unit,
    prefillDraftText: String? = null,
    onConsumePrefillDraft: () -> Unit = {},
    onOpenTerminalAtProject: (String) -> Unit = {},
    onOpenCommandPalette: () -> Unit = {},
    onChangeModelFromSlash: ((agentId: String, model: String) -> Unit)? = null,
    // v5: Hàng đợi (Queue), Thay đổi tệp (FileChangesCard), Lịch chạy (Schedules)
    queueState: SessionQueueState = SessionQueueState(),
    queueBusy: Boolean = false,
    onEnqueueMessage: (text: String, attachments: List<PendingAttachment>) -> Unit = { _, _ -> },
    onToggleQueuePause: (Boolean) -> Unit = {},
    onReorderQueue: (List<String>) -> Unit = {},
    onRemoveQueueItem: (String) -> Unit = {},
    onChangeReverted: (changeId: String) -> Unit = {},
    onOpenFileInExplorer: (filePath: String) -> Unit = {},
    onOpenSchedules: () -> Unit = {},
    // v6: Collapsible side panel, Permission modes, Model + Effort picker, Auto-compact
    sidePanelCollapsed: Boolean = false,
    onToggleSidePanel: (() -> Unit)? = null,
    activeSessionEffort: String = "",
    activeSessionPermissionMode: String? = null,
    defaultPermissionMode: String = "auto",
    onSelectSessionPermissionMode: (String?) -> Unit = {},
    refreshingAgentModels: Boolean = false,
    onRefreshAgentModels: ((String) -> Unit)? = null,
    onApplySessionModelEffort: (agentId: String, modelId: String, effort: String) -> Unit = { _, _, _ -> },
    onSetAgentDefaultModelEffort: (agentId: String, modelId: String, effort: String) -> Unit = { _, _, _ -> },
    onCompactSession: (SessionSummary) -> Unit = {},
    onCompactActiveSession: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var draftText by rememberSaveable { mutableStateOf("") }
    var queueModeEnabled by rememberSaveable { mutableStateOf(false) }
    var showDrawer by rememberSaveable { mutableStateOf(false) }
    var showNewSessionDialog by rememberSaveable { mutableStateOf(false) }
    var showModelEffortSheet by rememberSaveable { mutableStateOf(false) }
    var showActiveSessionMenu by rememberSaveable { mutableStateOf(false) }
    var showFullScreenModal by rememberSaveable { mutableStateOf(false) }
    var thumbMinimized by rememberSaveable { mutableStateOf(true) } // thu nhỏ mặc định để chat dùng hết bề ngang

    // v4: Attachments state
    val pendingAttachments = remember { mutableStateListOf<PendingAttachment>() }
    var showAttachmentPickerMenu by rememberSaveable { mutableStateOf(false) }
    var attachmentNoticeError by remember { mutableStateOf<String?>(null) }

    // v4: Composer Popups (@ file picker & / command menu)
    var dismissedTriggerSignature by remember { mutableStateOf<String?>(null) }
    var showSlashModelDialog by rememberSaveable { mutableStateOf(false) }
    var showSlashStatusDialog by rememberSaveable { mutableStateOf(false) }

    // v4: Message Actions state (long-press trên tin nhắn)
    var actionTargetItem by remember { mutableStateOf<TimelineItem?>(null) }
    var selectTextTarget by remember { mutableStateOf<Pair<String, String>?>(null) }
    var editResendTarget by remember { mutableStateOf<TimelineItem.UserMessage?>(null) }

    fun uploadPendingAttachmentInBackground(item: PendingAttachment) {
        val sid = activeSessionId ?: return
        val idx = pendingAttachments.indexOfFirst { it.localId == item.localId }
        if (idx < 0) return
        pendingAttachments[idx] = pendingAttachments[idx].copy(uploading = true, error = null)
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.uploadAttachment(
                    baseUrl = daemonUrl,
                    token = daemonToken,
                    sessionId = sid,
                    name = item.name,
                    mime = item.mime,
                    dataBase64 = item.dataBase64,
                )
            }
            val curIdx = pendingAttachments.indexOfFirst { it.localId == item.localId }
            if (curIdx >= 0) {
                res.onSuccess { uploaded ->
                    if (item.thumbnail != null) {
                        AttachmentThumbnailCache.put(uploaded.path, item.thumbnail)
                    }
                    pendingAttachments[curIdx] = pendingAttachments[curIdx].copy(
                        uploadedPath = uploaded.path,
                        uploading = false,
                        error = null,
                    )
                }.onFailure { err ->
                    pendingAttachments[curIdx] = pendingAttachments[curIdx].copy(
                        uploading = false,
                        error = err.message ?: "Lỗi tải lên",
                    )
                }
            }
        }
    }

    val imagePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetMultipleContents(),
    ) { uris ->
        if (uris.isNotEmpty()) {
            scope.launch {
                for (u in uris) {
                    val parsed = withContext(Dispatchers.IO) { readUriToPendingAttachment(context, u) }
                    parsed.onSuccess { att ->
                        pendingAttachments.add(att)
                        uploadPendingAttachmentInBackground(att)
                    }.onFailure { err ->
                        attachmentNoticeError = err.message
                    }
                }
            }
        }
    }

    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNotEmpty()) {
            scope.launch {
                for (u in uris) {
                    val parsed = withContext(Dispatchers.IO) { readUriToPendingAttachment(context, u) }
                    parsed.onSuccess { att ->
                        pendingAttachments.add(att)
                        uploadPendingAttachmentInBackground(att)
                    }.onFailure { err ->
                        attachmentNoticeError = err.message
                    }
                }
            }
        }
    }

    val cameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicturePreview(),
    ) { bitmap ->
        if (bitmap != null) {
            scope.launch {
                val parsed = withContext(Dispatchers.IO) { bitmapToPendingAttachment(bitmap) }
                parsed.onSuccess { att ->
                    pendingAttachments.add(att)
                    uploadPendingAttachmentInBackground(att)
                }.onFailure { err ->
                    attachmentNoticeError = err.message
                }
            }
        }
    }

    val lastUserMessageId = remember(timeline) {
        timeline.lastOrNull { it is TimelineItem.UserMessage }?.id
    }

    val activeTrigger = remember(draftText) { detectComposerPopupTrigger(draftText) }
    val currentTriggerSignature = when (activeTrigger) {
        is ComposerPopupTrigger.FileMention -> "at:${activeTrigger.tokenStart}:${activeTrigger.query}"
        is ComposerPopupTrigger.SlashCommand -> "slash:${activeTrigger.query}"
        null -> null
    }
    val visiblePopupTrigger = if (currentTriggerSignature != null && currentTriggerSignature != dismissedTriggerSignature) {
        activeTrigger
    } else {
        null
    }

    LaunchedEffect(prefillDraftText) {
        val prefill = prefillDraftText?.trim().orEmpty()
        if (prefill.isNotEmpty()) {
            draftText = if (draftText.isBlank()) "$prefill " else "${draftText.trimEnd()} $prefill "
            onConsumePrefillDraft()
        }
    }

    val activeAgentInfo = agents.find { it.id.equals(activeSessionAgentId, ignoreCase = true) }
    val selectedAgentInfo = agents.find { it.id.equals(selectedAgentId, ignoreCase = true) }
    val unauthAgentForHint = when {
        activeAgentInfo != null && activeAgentInfo.available && !activeAgentInfo.loggedIn -> activeAgentInfo
        selectedAgentInfo != null && selectedAgentInfo.available && !selectedAgentInfo.loggedIn -> selectedAgentInfo
        else -> null
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBg),
    ) {
        val isWideTablet = maxWidth >= 660.dp
        val isPanelVisible = if (isWideTablet) !sidePanelCollapsed else showDrawer

        Row(
            modifier = Modifier
                .fillMaxSize()
                .animateContentSize(animationSpec = tween(180)),
        ) {
            if (isWideTablet) {
                AnimatedVisibility(
                    visible = !sidePanelCollapsed,
                    enter = expandHorizontally(animationSpec = tween(180)) + fadeIn(animationSpec = tween(180)),
                    exit = shrinkHorizontally(animationSpec = tween(180)) + fadeOut(animationSpec = tween(180)),
                ) {
                    Row(Modifier.fillMaxHeight()) {
                        ProjectsSidebar(
                            daemonUrl = daemonUrl,
                            daemonToken = daemonToken,
                            projects = projects,
                            activeSessionId = activeSessionId,
                            activeSessionState = sessionState,
                            selectedProjectPath = selectedProjectPath,
                            selectedAgentId = selectedAgentId,
                            agentDetails = agentDetails,
                            searchResults = searchResults,
                            searchingContent = searchingContent,
                            onSelectSession = onSelectSession,
                            onSelectProjectPath = onSelectProjectPath,
                            onCreateSession = onCreateSession,
                            onAddProject = onAddProject,
                            onTogglePinProject = onTogglePinProject,
                            onRemoveProject = onRemoveProject,
                            onRenameSession = onRenameSession,
                            onTogglePinSession = onTogglePinSession,
                            onDeleteSession = onDeleteSession,
                            onCompactSession = onCompactSession,
                            onSearchContent = onSearchContent,
                            onClearSearchContent = onClearSearchContent,
                            onOpenTerminalAtProject = onOpenTerminalAtProject,
                            modifier = Modifier.width(268.dp).fillMaxHeight(),
                        )
                        VDivider()
                    }
                }
            }

            Column(Modifier.weight(1f).fillMaxHeight()) {
                ChatTopBar(
                    isPanelVisible = isPanelVisible,
                    activeSessionTitle = activeSessionTitle,
                    activeSessionCwd = activeSessionCwd,
                    activeSessionAgentId = activeSessionAgentId,
                    activeSessionModel = activeSessionModel,
                    activeSessionEffort = activeSessionEffort,
                    activeSessionPermissionMode = activeSessionPermissionMode,
                    defaultPermissionMode = defaultPermissionMode,
                    sessionState = sessionState,
                    sessionStatusDetail = sessionStatusDetail,
                    sseConnected = sseConnected,
                    sseReconnecting = sseReconnecting,
                    healthOk = healthOk,
                    agentDetails = agentDetails,
                    onToggleSidePanel = {
                        if (isWideTablet && onToggleSidePanel != null) {
                            onToggleSidePanel()
                        } else {
                            showDrawer = !showDrawer
                        }
                    },
                    onOpenModelEffortPicker = { showModelEffortSheet = true },
                    onSelectSessionPermissionMode = onSelectSessionPermissionMode,
                    onOpenSessionMenu = { showActiveSessionMenu = true },
                    onOpenSchedules = onOpenSchedules,
                    onOpenSettings = onOpenSettings,
                    onOpenCommandPalette = onOpenCommandPalette,
                )
                HDivider()

                if (sseReconnecting) {
                    ReconnectBanner()
                }

                if (unauthAgentForHint != null) {
                    AgentLoginHintBanner(
                        agent = unauthAgentForHint,
                        isForNextSession = !unauthAgentForHint.id.equals(activeSessionAgentId, ignoreCase = true),
                        onOpenAgentsPage = onOpenAgentsPage,
                    )
                }

                // Vùng nội dung chính: Timeline + Live Screen Thumbnail + Floating STOP
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    if (timeline.isEmpty()) {
                        EmptyChatCockpit(
                            agentName = agents.firstOrNull { it.id.equals(activeSessionAgentId, ignoreCase = true) }?.name
                                ?: agentVisualFor(activeSessionAgentId).displayName,
                            cwd = activeSessionCwd,
                            onQuickPrompt = { prompt ->
                                draftText = prompt
                            },
                            onSendPromptImmediate = { prompt ->
                                onSendMessage(prompt, emptyList())
                            },
                        )
                    } else {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(
                                start = 20.dp,
                                end = if (isWideTablet && !thumbMinimized) 290.dp else 20.dp,
                                top = 16.dp,
                                bottom = 96.dp,
                            ),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            items(timeline, key = { it.id }) { item ->
                                TimelineRow(
                                    item = item,
                                    activeSessionId = activeSessionId.orEmpty(),
                                    activeAgentId = activeSessionAgentId,
                                    daemonUrl = daemonUrl,
                                    daemonToken = daemonToken,
                                    sessionCwd = activeSessionCwd,
                                    isLastUserMessage = item.id == lastUserMessageId,
                                    onLongPressMessage = { target ->
                                        actionTargetItem = target
                                    },
                                    onChangeReverted = onChangeReverted,
                                    onOpenFileInExplorer = onOpenFileInExplorer,
                                )
                            }
                        }
                    }

                    // Thẻ xem trước màn hình trực tiếp ở góc trên bên phải
                    LiveScreenThumbnailCard(
                        bitmap = screenThumb,
                        loading = screenLoading,
                        updatedLabel = screenUpdatedLabel,
                        minimized = thumbMinimized,
                        onToggleMinimize = { thumbMinimized = !thumbMinimized },
                        onRefresh = { onRefreshScreen(false) },
                        onEnlarge = {
                            showFullScreenModal = true
                            onRefreshScreen(true)
                        },
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 12.dp, end = 16.dp),
                    )

                    // Nút DỪNG (STOP) nổi màu đỏ ở góc dưới bên phải khi đang chạy
                    if (sessionState == "running" || sessionState == "stopping") {
                        FloatingStopButton(
                            stopping = sessionState == "stopping",
                            detail = sessionStatusDetail,
                            onClick = onStopSession,
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(end = 18.dp, bottom = 16.dp),
                        )
                    }
                }

                // v4: Thông báo lỗi đính kèm nếu vượt 20 MB hoặc lỗi đọc tệp
                if (attachmentNoticeError != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(DangerRed.copy(alpha = 0.14f))
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LineIcon(Ic.SHIELD_ALERT, DangerRed, size = 14.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = attachmentNoticeError.orEmpty(),
                            color = DangerRed,
                            fontSize = 12.sp,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = "Đóng",
                            color = TextSecondary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.clickable { attachmentNoticeError = null },
                        )
                    }
                }

                // v4: Popup @ chọn tệp hoặc / chọn lệnh hiển thị ngay trên ô nhập
                when (val trig = visiblePopupTrigger) {
                    is ComposerPopupTrigger.FileMention -> {
                        ComposerAtFilePopup(
                            daemonUrl = daemonUrl,
                            daemonToken = daemonToken,
                            sessionCwd = activeSessionCwd.ifEmpty { selectedProjectPath },
                            query = trig.query,
                            onSelectFile = { hit ->
                                draftText = applyFileMentionToDraft(
                                    draftText = draftText,
                                    trigger = trig,
                                    rawFilePath = hit.path,
                                    sessionCwd = activeSessionCwd.ifEmpty { selectedProjectPath },
                                )
                                dismissedTriggerSignature = null
                            },
                            onDismiss = {
                                dismissedTriggerSignature = currentTriggerSignature
                            },
                        )
                    }
                    is ComposerPopupTrigger.SlashCommand -> {
                        ComposerSlashCommandPopup(
                            daemonUrl = daemonUrl,
                            daemonToken = daemonToken,
                            activeAgentId = activeSessionAgentId,
                            sessionCwd = activeSessionCwd.ifEmpty { selectedProjectPath },
                            query = trig.query,
                            onSelectCommand = { cmd ->
                                when (cmd.name.lowercase()) {
                                    "clear" -> {
                                        draftText = ""
                                        dismissedTriggerSignature = null
                                        onCreateSession(
                                            activeSessionCwd.ifEmpty { selectedProjectPath },
                                            activeSessionAgentId,
                                            activeSessionModel,
                                        )
                                    }
                                    "model" -> {
                                        draftText = ""
                                        dismissedTriggerSignature = null
                                        showModelEffortSheet = true
                                    }
                                    "compact" -> {
                                        draftText = ""
                                        dismissedTriggerSignature = null
                                        onCompactActiveSession()
                                    }
                                    "status" -> {
                                        draftText = ""
                                        dismissedTriggerSignature = null
                                        showSlashStatusDialog = true
                                    }
                                    else -> {
                                        draftText = "${cmd.displayCommand} "
                                        dismissedTriggerSignature = null
                                    }
                                }
                            },
                            onDismiss = {
                                dismissedTriggerSignature = currentTriggerSignature
                            },
                        )
                    }
                    null -> {}
                }

                // v4: Thanh chọn nguồn đính kèm (khi chạm nút kẹp giấy)
                if (showAttachmentPickerMenu) {
                    HDivider()
                    AttachmentPickerMenuBar(
                        onPickImages = { imagePickerLauncher.launch("image/*") },
                        onPickFiles = { filePickerLauncher.launch(arrayOf("*/*")) },
                        onTakeCameraPhoto = { cameraLauncher.launch(null) },
                        onDismiss = { showAttachmentPickerMenu = false },
                    )
                }

                // v4: Các chip đính kèm có thumbnail/tên và nút x phía trên ô nhập
                if (pendingAttachments.isNotEmpty()) {
                    HDivider()
                    ComposerAttachmentsChipRow(
                        attachments = pendingAttachments,
                        onRemove = { item -> pendingAttachments.remove(item) },
                        onRetryUpload = { item -> uploadPendingAttachmentInBackground(item) },
                    )
                }

                // v5: Thanh hàng đợi tin nhắn (Queue Strip) nằm phía trên ô nhập
                if (queueState.items.isNotEmpty() || queueState.paused || queueModeEnabled) {
                    HDivider()
                    QueueStrip(
                        queueState = queueState,
                        sessionState = sessionState,
                        queueModeEnabled = queueModeEnabled,
                        busy = queueBusy,
                        onToggleQueueMode = { queueModeEnabled = it },
                        onTogglePause = onToggleQueuePause,
                        onReorder = onReorderQueue,
                        onRemoveItem = onRemoveQueueItem,
                        onEditItemInComposer = { qItem ->
                            draftText = qItem.text
                            onRemoveQueueItem(qItem.id)
                        },
                    )
                }

                HDivider()
                MessageComposerBar(
                    text = draftText,
                    onTextChange = {
                        draftText = it
                        if (it.isEmpty()) dismissedTriggerSignature = null
                    },
                    sessionState = sessionState,
                    activeAgentId = activeSessionAgentId,
                    hasAttachments = pendingAttachments.isNotEmpty(),
                    uploadingAttachments = pendingAttachments.any { it.uploading },
                    attachmentMenuExpanded = showAttachmentPickerMenu,
                    queueModeEnabled = queueModeEnabled,
                    queuedCount = queueState.items.size,
                    onToggleQueueMode = { queueModeEnabled = !queueModeEnabled },
                    onToggleAttachmentMenu = { showAttachmentPickerMenu = !showAttachmentPickerMenu },
                    onCameraShortcut = { cameraLauncher.launch(null) },
                    onInsertAtSymbol = {
                        draftText = if (draftText.isEmpty() || draftText.endsWith(" ")) {
                            "${draftText}@"
                        } else {
                            "$draftText @"
                        }
                        dismissedTriggerSignature = null
                    },
                    onInsertSlashSymbol = {
                        if (draftText.isBlank()) {
                            draftText = "/"
                            dismissedTriggerSignature = null
                        }
                    },
                    onSend = {
                        val clean = draftText.trim()
                        if ((clean.isNotEmpty() || pendingAttachments.isNotEmpty()) && pendingAttachments.none { it.uploading }) {
                            val snapshotAttachments = pendingAttachments.toList()
                            draftText = ""
                            pendingAttachments.clear()
                            showAttachmentPickerMenu = false
                            if (queueModeEnabled) {
                                onEnqueueMessage(clean, snapshotAttachments)
                            } else {
                                onSendMessage(clean, snapshotAttachments)
                            }
                        }
                    },
                    onEnqueue = {
                        val clean = draftText.trim()
                        if ((clean.isNotEmpty() || pendingAttachments.isNotEmpty()) && pendingAttachments.none { it.uploading }) {
                            val snapshotAttachments = pendingAttachments.toList()
                            draftText = ""
                            pendingAttachments.clear()
                            showAttachmentPickerMenu = false
                            onEnqueueMessage(clean, snapshotAttachments)
                        }
                    },
                )
            }
        }

        // Ngăn kéo danh sách dự án & phiên trên màn hình hẹp hoặc chia đôi màn hình
        if (!isWideTablet && showDrawer) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.65f))
                    .clickable { showDrawer = false },
            ) {
                Row(
                    modifier = Modifier
                        .width(292.dp)
                        .fillMaxHeight()
                        .clickable(enabled = false) {},
                ) {
                    ProjectsSidebar(
                        daemonUrl = daemonUrl,
                        daemonToken = daemonToken,
                        projects = projects,
                        activeSessionId = activeSessionId,
                        activeSessionState = sessionState,
                        selectedProjectPath = selectedProjectPath,
                        selectedAgentId = selectedAgentId,
                        agentDetails = agentDetails,
                        searchResults = searchResults,
                        searchingContent = searchingContent,
                        onSelectSession = { s ->
                            showDrawer = false
                            onSelectSession(s)
                        },
                        onSelectProjectPath = onSelectProjectPath,
                        onCreateSession = { cwd, ag, model ->
                            showDrawer = false
                            onCreateSession(cwd, ag, model)
                        },
                        onAddProject = onAddProject,
                        onTogglePinProject = onTogglePinProject,
                        onRemoveProject = onRemoveProject,
                        onRenameSession = onRenameSession,
                        onTogglePinSession = onTogglePinSession,
                        onDeleteSession = onDeleteSession,
                        onCompactSession = { s ->
                            showDrawer = false
                            onCompactSession(s)
                        },
                        onSearchContent = onSearchContent,
                        onClearSearchContent = onClearSearchContent,
                        onOpenTerminalAtProject = { path ->
                            showDrawer = false
                            onOpenTerminalAtProject(path)
                        },
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                    )
                    VDivider()
                }
            }
        }
    }

    if (showNewSessionDialog) {
        NewSessionDialog(
            daemonUrl = daemonUrl,
            daemonToken = daemonToken,
            initialProjectPath = activeSessionCwd.ifEmpty { selectedProjectPath },
            projects = projects,
            initialAgentId = selectedAgentId,
            agentDetails = agentDetails,
            onConfirm = { cwd, ag, model ->
                showNewSessionDialog = false
                onSelectAgent(ag)
                onCreateSession(cwd, ag, model)
            },
            onDismiss = { showNewSessionDialog = false },
        )
    }

    if (showFullScreenModal) {
        FullScreenPreviewDialog(
            bitmap = screenFull ?: screenThumb,
            loading = screenLoading,
            updatedLabel = screenUpdatedLabel,
            onRefresh = { onRefreshScreen(true) },
            onDismiss = { showFullScreenModal = false },
        )
    }

    // v4: Hộp thoại thao tác khi nhấn giữ tin nhắn (Sao chép, Chọn văn bản; tin nhắn cuối: Sửa & gửi lại, Gửi lại)
    val currentActionTarget = actionTargetItem
    if (currentActionTarget != null) {
        val (roleLabel, msgText) = when (currentActionTarget) {
            is TimelineItem.UserMessage -> "Bạn" to currentActionTarget.text
            is TimelineItem.AssistantMessage -> agentVisualFor(activeSessionAgentId).displayName to currentActionTarget.text
            else -> "Sự kiện" to ""
        }
        val isLastUser = currentActionTarget is TimelineItem.UserMessage && currentActionTarget.id == lastUserMessageId
        MessageActionsDialog(
            roleLabel = roleLabel,
            messagePreview = msgText,
            isLastUserMessage = isLastUser,
            onCopy = {
                copyTextToClipboard(context, msgText)
            },
            onSelectText = {
                selectTextTarget = roleLabel to msgText
            },
            onEditAndResend = if (isLastUser) {
                {
                    editResendTarget = currentActionTarget as TimelineItem.UserMessage
                }
            } else {
                null
            },
            onResend = if (isLastUser) {
                {
                    val userItem = currentActionTarget as TimelineItem.UserMessage
                    val resendAttachments = userItem.attachments.map { att ->
                        PendingAttachment(
                            localId = "resend-${att.path}-${System.currentTimeMillis()}",
                            name = att.name,
                            mime = att.mime,
                            size = att.size,
                            dataBase64 = "",
                            thumbnail = att.thumbnail,
                            uploadedPath = att.path,
                        )
                    }
                    onSendMessage(userItem.text, resendAttachments)
                }
            } else {
                null
            },
            onDismiss = { actionTargetItem = null },
        )
    }

    if (selectTextTarget != null) {
        val (title, txt) = selectTextTarget!!
        SelectMessageTextDialog(
            title = title,
            text = txt,
            onDismiss = { selectTextTarget = null },
        )
    }

    if (editResendTarget != null) {
        val target = editResendTarget!!
        EditAndResendMessageDialog(
            initialText = target.text,
            onSendEdited = { edited ->
                val resendAttachments = target.attachments.map { att ->
                    PendingAttachment(
                        localId = "edit-resend-${att.path}-${System.currentTimeMillis()}",
                        name = att.name,
                        mime = att.mime,
                        size = att.size,
                        dataBase64 = "",
                        thumbnail = att.thumbnail,
                        uploadedPath = att.path,
                    )
                }
                onSendMessage(edited, resendAttachments)
            },
            onMoveToComposer = { edited ->
                draftText = edited
            },
            onDismiss = { editResendTarget = null },
        )
    }

    if (showModelEffortSheet || showSlashModelDialog) {
        ModelEffortPickerSheet(
            initialAgentId = activeSessionAgentId,
            initialModelId = activeSessionModel,
            initialEffort = activeSessionEffort,
            agentDetails = agentDetails,
            showApplyToSessionButton = true,
            refreshingModels = refreshingAgentModels,
            onRefreshAgentModels = onRefreshAgentModels,
            onApplyToSession = { agId, modId, eff ->
                onApplySessionModelEffort(agId, modId, eff)
            },
            onSetAsDefault = { agId, modId, eff ->
                onSetAgentDefaultModelEffort(agId, modId, eff)
            },
            onDismiss = {
                showModelEffortSheet = false
                showSlashModelDialog = false
            },
        )
    }

    if (showActiveSessionMenu) {
        val currentSummary = projects.flatMap { it.sessions }.firstOrNull { it.id == activeSessionId }
            ?: SessionSummary(
                id = activeSessionId ?: "active",
                agent = activeSessionAgentId,
                title = activeSessionTitle,
                cwd = activeSessionCwd,
                state = sessionState,
                createdAt = "",
                model = activeSessionModel,
                effort = activeSessionEffort,
                permissionMode = activeSessionPermissionMode,
            )
        var showQuickRename by remember { mutableStateOf(false) }
        var showQuickDelete by remember { mutableStateOf(false) }
        SessionActionDialog(
            session = currentSummary,
            onCompactNow = {
                showActiveSessionMenu = false
                onCompactActiveSession()
            },
            onRename = {
                showActiveSessionMenu = false
                showQuickRename = true
            },
            onTogglePin = {
                showActiveSessionMenu = false
                onTogglePinSession(currentSummary)
            },
            onDelete = {
                showActiveSessionMenu = false
                showQuickDelete = true
            },
            onDismiss = { showActiveSessionMenu = false },
        )
        if (showQuickRename) {
            TextPromptDialog(
                title = "Đổi tên phiên trò chuyện",
                subtitle = "${currentSummary.cwd} · #${currentSummary.id.take(6)}",
                initialValue = currentSummary.title,
                placeholder = "Nhập tiêu đề phiên…",
                confirmLabel = "Lưu tên",
                onConfirm = { newTitle ->
                    showQuickRename = false
                    onRenameSession(currentSummary, newTitle)
                },
                onDismiss = { showQuickRename = false },
            )
        }
        if (showQuickDelete) {
            ConfirmActionDialog(
                title = "Xoá lịch sử phiên này?",
                message = "Phiên \"${currentSummary.title}\" sẽ bị dừng nếu đang chạy và xoá khỏi danh sách.",
                confirmLabel = "Xoá phiên",
                isDanger = true,
                onConfirm = {
                    showQuickDelete = false
                    onDeleteSession(currentSummary)
                },
                onDismiss = { showQuickDelete = false },
            )
        }
    }

    if (showSlashStatusDialog) {
        SlashStatusDialog(
            sessionId = activeSessionId,
            sessionTitle = activeSessionTitle,
            sessionState = sessionState,
            agentId = activeSessionAgentId,
            model = activeSessionModel,
            cwd = activeSessionCwd.ifEmpty { selectedProjectPath },
            sseConnected = sseConnected,
            healthOk = healthOk,
            messageCount = timeline.size,
            onSendStatusToCli = {
                onSendMessage("/status", emptyList())
            },
            onDismiss = { showSlashStatusDialog = false },
        )
    }
}

@Composable
private fun ChatTopBar(
    isPanelVisible: Boolean,
    activeSessionTitle: String,
    activeSessionCwd: String,
    activeSessionAgentId: String,
    activeSessionModel: String,
    activeSessionEffort: String,
    activeSessionPermissionMode: String?,
    defaultPermissionMode: String,
    sessionState: String,
    sessionStatusDetail: String,
    sseConnected: Boolean,
    sseReconnecting: Boolean,
    healthOk: Boolean,
    agentDetails: List<AgentDetail>,
    onToggleSidePanel: () -> Unit,
    onOpenModelEffortPicker: () -> Unit,
    onSelectSessionPermissionMode: (String?) -> Unit,
    onOpenSessionMenu: () -> Unit,
    onOpenSchedules: () -> Unit = {},
    onOpenSettings: () -> Unit,
    onOpenCommandPalette: () -> Unit = {},
) {
    val activeVis = agentVisualFor(activeSessionAgentId)
    val chipLabel = remember(activeSessionAgentId, activeSessionModel, activeSessionEffort, agentDetails) {
        formatAgentModelEffortChipText(
            agentId = activeSessionAgentId,
            modelId = activeSessionModel,
            effort = activeSessionEffort,
            agentDetails = agentDetails,
        )
    }
    var showFullTitleInfo by remember { mutableStateOf(false) }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .height(58.dp)
            .background(PanelBg),
    ) {
        val isCompactHeader = maxWidth < 860.dp
        val isVeryCompactHeader = maxWidth < 700.dp
        val itemGap = if (isCompactHeader) 6.dp else 8.dp
        val agentChipMaxWidth = when {
            isVeryCompactHeader -> 175.dp
            isCompactHeader -> 215.dp
            else -> 265.dp
        }

        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = if (isCompactHeader) 10.dp else 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HeaderSidebarToggleButton(
                isPanelVisible = isPanelVisible,
                onToggle = onToggleSidePanel,
            )
            Spacer(Modifier.width(itemGap))

            // Agent · Model · Effort chip (vd: "Claude · Opus 5.5 · Cao")
            Row(
                modifier = Modifier
                    .height(36.dp)
                    .widthIn(max = agentChipMaxWidth)
                    .surfaceCard(
                        radius = 10.dp,
                        bg = CardSurface,
                        borderColor = activeVis.tint.copy(alpha = 0.45f),
                    )
                    .clickable(onClick = onOpenModelEffortPicker)
                    .padding(horizontal = if (isCompactHeader) 9.dp else 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StatusDot(activeVis.tint, size = 7.dp)
                Spacer(Modifier.width(6.dp))
                Text(
                    text = chipLabel,
                    color = TextPrimary,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(Modifier.width(5.dp))
                LineIcon(Ic.CHEVRON_DOWN, TextSecondary, size = 13.dp)
            }

            Spacer(Modifier.width(itemGap))

            // Permission Mode chip ("Hỏi từng bước", "Tự sửa tệp", "Lập kế hoạch", "Tự động", "Bỏ qua hỏi")
            ChatPermissionModeChip(
                sessionPermissionMode = activeSessionPermissionMode,
                defaultPermissionMode = defaultPermissionMode,
                onSelectPermissionMode = onSelectSessionPermissionMode,
            )

            Spacer(Modifier.width(if (isCompactHeader) 8.dp else 10.dp))

            // Session title & working directory + running/compacting state (truncates first on narrower widths)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .widthIn(min = 64.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { showFullTitleInfo = true }
                    .padding(horizontal = 4.dp, vertical = 2.dp),
            ) {
                Text(
                    text = activeSessionTitle,
                    color = TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val stateText = when (sessionState) {
                    "compacting" -> sessionStatusDetail.ifEmpty { "Đang thu gọn ngữ cảnh…" }
                    "running" -> sessionStatusDetail.ifEmpty { "Đang thực thi trong $activeSessionCwd…" }
                    "stopping" -> sessionStatusDetail.ifEmpty { "Đang gửi tín hiệu dừng…" }
                    "error" -> sessionStatusDetail.ifEmpty { "Có lỗi trong lượt chạy · $activeSessionCwd" }
                    else -> activeSessionCwd
                }
                val stateColor = when (sessionState) {
                    "compacting" -> StatusAmber
                    "running" -> activeVis.tint
                    "error" -> DangerRed
                    else -> TextSecondary
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (sessionState == "compacting") {
                        SpinningRing(color = StatusAmber, size = 10.dp, stroke = 1.5.dp)
                        Spacer(Modifier.width(5.dp))
                    }
                    Text(
                        text = stateText,
                        color = stateColor,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Spacer(Modifier.width(itemGap))

            // Menu phiên ("Thu gọn ngay", Đổi tên, Ghim, Xoá)
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .surfaceCard(radius = 9.dp, bg = CardSurface)
                    .clickable(onClick = onOpenSessionMenu),
                contentAlignment = Alignment.Center,
            ) {
                LineIcon(Ic.MORE_VERT, TextSecondary, size = 16.dp)
            }

            Spacer(Modifier.width(6.dp))

            // v5: Biểu tượng đồng hồ mở trang "Lịch chạy" (Schedules)
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .surfaceCard(radius = 9.dp, bg = CardSurface)
                    .clickable(onClick = onOpenSchedules),
                contentAlignment = Alignment.Center,
            ) {
                LineIcon(Ic.CLOCK, ClaudeAmber, size = 16.dp)
            }

            Spacer(Modifier.width(6.dp))

            Box(
                modifier = Modifier
                    .size(36.dp)
                    .surfaceCard(radius = 9.dp, bg = CardSurface)
                    .clickable(onClick = onOpenCommandPalette),
                contentAlignment = Alignment.Center,
            ) {
                LineIcon(Ic.SEARCH, TextSecondary, size = 16.dp)
            }

            Spacer(Modifier.width(itemGap))

            // Connection dot & pill
            val (connColor, connText) = when {
                sseConnected -> StatusGreen to "Đã nối"
                sseReconnecting -> StatusAmber to "Đang nối lại"
                healthOk -> StatusGreen to "Sẵn sàng"
                else -> DangerRed to "Chưa nối"
            }
            Row(
                modifier = Modifier
                    .height(36.dp)
                    .clip(CircleShape)
                    .background(connColor.copy(alpha = 0.14f))
                    .border(1.dp, connColor.copy(alpha = 0.35f), CircleShape)
                    .clickable(onClick = onOpenSettings)
                    .padding(horizontal = if (isVeryCompactHeader) 9.dp else 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StatusDot(connColor, size = 7.dp)
                Spacer(Modifier.width(6.dp))
                Text(
                    text = connText,
                    color = connColor,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }

    if (showFullTitleInfo) {
        val effectivePermSpec = permissionModeSpecFor(activeSessionPermissionMode ?: defaultPermissionMode)
        Dialog(onDismissRequest = { showFullTitleInfo = false }) {
            Column(
                modifier = Modifier
                    .widthIn(max = 520.dp)
                    .fillMaxWidth()
                    .surfaceCard(radius = 18.dp, bg = PanelBg)
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconTile(Ic.CHAT, activeVis.tint, boxSize = 36.dp, radius = 10.dp, iconSize = 18.dp)
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = "Thông tin phiên hiện tại",
                        color = TextPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .clickable { showFullTitleInfo = false },
                        contentAlignment = Alignment.Center,
                    ) {
                        LineIcon(Ic.CLOSE, TextSecondary, size = 15.dp)
                    }
                }
                HDivider()
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("TIÊU ĐỀ PHIÊN", color = TextMuted, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
                    Text(activeSessionTitle, color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("THƯ MỤC LÀM VIỆC", color = TextMuted, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
                    Text(activeSessionCwd, color = ClaudeAmber, fontSize = 12.5.sp, fontFamily = FontFamily.Monospace)
                }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("TÁC NHÂN & CHẾ ĐỘ QUYỀN", color = TextMuted, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
                    Text("$chipLabel · ${effectivePermSpec.label}", color = TextSecondary, fontSize = 12.5.sp)
                }
            }
        }
    }
}

@Composable
private fun AgentLoginHintBanner(
    agent: AgentInfo,
    isForNextSession: Boolean,
    onOpenAgentsPage: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().background(StatusAmber.copy(alpha = 0.12f))) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StatusDot(StatusAmber, size = 7.dp)
            Spacer(Modifier.width(8.dp))
            Text(
                text = if (isForNextSession) {
                    "Đã chọn ${agent.name} cho phiên tiếp theo · Chưa đăng nhập"
                } else {
                    "${agent.name} chưa đăng nhập tài khoản"
                },
                color = TextSecondary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(StatusAmber)
                    .clickable(onClick = onOpenAgentsPage)
                    .padding(horizontal = 9.dp, vertical = 3.dp),
            ) {
                Text(
                    text = "Đăng nhập tại mục Agent →",
                    color = Color(0xFF0B0C0E),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(StatusAmber.copy(alpha = 0.25f)))
    }
}

@Composable
private fun ReconnectBanner() {
    Column(Modifier.fillMaxWidth().background(StatusAmber.copy(alpha = 0.14f))) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SpinningRing(color = StatusAmber, size = 14.dp, stroke = 1.8.dp)
            Spacer(Modifier.width(10.dp))
            Text(
                text = "Mất kết nối, đang nối lại",
                color = StatusAmber,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(StatusAmber.copy(alpha = 0.3f)))
    }
}

@Composable
private fun EmptyChatCockpit(
    agentName: String,
    cwd: String,
    onQuickPrompt: (String) -> Unit,
    onSendPromptImmediate: (String) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 28.dp, vertical = 28.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 560.dp)
                .surfaceCard(bg = CardSurface)
                .padding(22.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconTile(Ic.TERMINAL, ClaudeAmber, boxSize = 42.dp, radius = 12.dp, iconSize = 20.dp)
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(
                        text = "$agentName · Điều khiển Android trực tiếp",
                        color = TextPrimary,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "Dự án: $cwd · Debian 13 chroot",
                        color = TextMuted,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
            Text(
                text = "Nhập yêu cầu bằng tiếng Việt ở khung bên dưới hoặc chạm vào một mẫu lệnh để $agentName thực thi trong thư mục dự án và điều khiển thiết bị.",
                color = TextSecondary,
                fontSize = 13.sp,
                lineHeight = 19.sp,
            )
            Spacer(Modifier.height(16.dp))
            Text(
                text = "LỆNH MẪU NHANH",
                color = TextMuted,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.6.sp,
            )
            Spacer(Modifier.height(8.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DEMO_PROMPTS.forEachIndexed { index, prompt ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .surfaceCard(
                                radius = 12.dp,
                                bg = ElevatedSurface,
                                borderColor = if (index == 0) ClaudeAmber.copy(alpha = 0.45f) else Hairline,
                            )
                            .clickable { onQuickPrompt(prompt) }
                            .padding(horizontal = 14.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LineIcon(
                            d = if (index == 0) Ic.TAP else Ic.TERMINAL,
                            color = if (index == 0) ClaudeAmber else TextSecondary,
                            size = 16.dp,
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = prompt,
                            color = TextPrimary,
                            fontSize = 13.sp,
                            fontWeight = if (index == 0) FontWeight.SemiBold else FontWeight.Medium,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(8.dp))
                        Box(
                            modifier = Modifier
                                .height(28.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(ClaudeAmber.copy(alpha = 0.16f))
                                .clickable { onSendPromptImmediate(prompt) }
                                .padding(horizontal = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "Chạy ngay",
                                color = ClaudeAmber,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
            }
        }
    }
}

// ───────────────────────────── Dòng sự kiện trong Timeline ─────────────────────────────

@Composable
private fun TimelineRow(
    item: TimelineItem,
    activeSessionId: String,
    activeAgentId: String,
    daemonUrl: String,
    daemonToken: String,
    sessionCwd: String,
    isLastUserMessage: Boolean,
    onLongPressMessage: (TimelineItem) -> Unit,
    onChangeReverted: (changeId: String) -> Unit = {},
    onOpenFileInExplorer: (filePath: String) -> Unit = {},
) {
    when (item) {
        is TimelineItem.UserMessage -> UserBubble(
            item = item,
            daemonUrl = daemonUrl,
            daemonToken = daemonToken,
            sessionCwd = sessionCwd,
            isLastUserMessage = isLastUserMessage,
            onLongPress = { onLongPressMessage(item) },
        )
        is TimelineItem.AssistantMessage -> AssistantBubble(
            item = item,
            activeAgentId = activeAgentId,
            onLongPress = { onLongPressMessage(item) },
        )
        is TimelineItem.ToolStep -> ToolStepRow(item)
        is TimelineItem.ApprovalNotice -> ApprovalNoticeRow(item)
        is TimelineItem.TurnFileChanges -> FileChangesCard(
            item = item,
            sessionId = activeSessionId,
            sessionCwd = sessionCwd,
            daemonUrl = daemonUrl,
            daemonToken = daemonToken,
            onChangeReverted = onChangeReverted,
            onOpenFileInExplorer = onOpenFileInExplorer,
        )
        is TimelineItem.TurnResult -> Unit // thống kê lượt nằm ở tab Thống kê
        is TimelineItem.CompactedNotice -> CompactedContextDividerRow(item)
        is TimelineItem.ErrorNotice -> ErrorNoticeRow(item)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun UserBubble(
    item: TimelineItem.UserMessage,
    daemonUrl: String,
    daemonToken: String,
    sessionCwd: String,
    isLastUserMessage: Boolean,
    onLongPress: () -> Unit,
) {
    val effectiveAttachments = remember(item.attachments, item.text) {
        item.attachments.ifEmpty { extractFallbackAttachmentsFromText(item.text) }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
    val userMax = maxWidth * 0.85f
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = userMax)
                .surfaceCard(
                    radius = CardRadius,
                    bg = ClaudeAmber.copy(alpha = 0.16f),
                    borderColor = ClaudeAmber.copy(alpha = 0.42f),
                )
                .combinedClickable(
                    onClick = {},
                    onLongClick = onLongPress,
                )
                .padding(horizontal = 15.dp, vertical = 11.dp),
        ) {
            if (effectiveAttachments.isNotEmpty()) {
                SentMessageAttachmentsRow(
                    attachments = effectiveAttachments,
                    daemonUrl = daemonUrl,
                    daemonToken = daemonToken,
                    sessionCwd = sessionCwd,
                )
                if (item.text.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                }
            }
            if (item.text.isNotBlank()) {
                Text(
                    text = item.text,
                    color = TextPrimary,
                    fontSize = 15.sp,
                    lineHeight = 21.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
            if (isLastUserMessage) {
                Spacer(Modifier.height(4.dp))
                Row(
                    modifier = Modifier.align(Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Nhấn giữ: Sao chép · Sửa & gửi lại",
                        color = TextMuted,
                        fontSize = 10.sp,
                        modifier = Modifier.clickable(onClick = onLongPress),
                    )
                }
            }
        }
    }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AssistantBubble(
    item: TimelineItem.AssistantMessage,
    activeAgentId: String,
    onLongPress: () -> Unit,
) {
    val vis = agentVisualFor(activeAgentId)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Start,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .combinedClickable(
                    onClick = {},
                    onLongClick = onLongPress,
                )
                .padding(horizontal = 4.dp, vertical = 6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusDot(
                    color = if (item.partial) vis.tint else StatusGreen,
                    size = 6.dp,
                )
                Spacer(Modifier.width(7.dp))
                Text(
                    text = if (item.partial) "${vis.displayName} · đang trả lời…" else vis.displayName,
                    color = TextMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(onClick = onLongPress),
                    contentAlignment = Alignment.Center,
                ) {
                    LineIcon(Ic.MORE_VERT, TextMuted, size = 13.dp)
                }
            }
            Spacer(Modifier.height(6.dp))
            MarkdownText(
                markdown = item.text,
                textColor = TextPrimary,
                fontSize = 15.sp,
                lineHeight = 22.sp,
                onLongPress = onLongPress,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun ToolStepRow(item: TimelineItem.ToolStep) {
    var expanded by rememberSaveable(item.id) { mutableStateOf(false) }
    val vis = remember(item.tool) { toolVisualFor(item.tool) }
    val statusColor = when {
        !item.isDone -> ClaudeAmber
        item.ok -> StatusGreen
        else -> DangerRed
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .surfaceCard(
                radius = CardRadius,
                bg = CardSurface,
                borderColor = if (!item.isDone) ClaudeAmber.copy(alpha = 0.45f) else Hairline,
            )
            .clickable { expanded = !expanded }
            .padding(horizontal = 13.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconTile(
                d = vis.icon,
                color = vis.tint,
                boxSize = 32.dp,
                radius = 9.dp,
                iconSize = 16.dp,
            )
            Spacer(Modifier.width(11.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(5.dp))
                            .background(vis.tint.copy(alpha = 0.14f))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = vis.badge,
                            color = vis.tint,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.4.sp,
                        )
                    }
                    Spacer(Modifier.width(7.dp))
                    Text(
                        text = item.tool.removePrefix("mcp__android__"),
                        color = TextMuted,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(3.dp))
                Text(
                    text = item.summary,
                    color = TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = if (expanded) 4 else 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(10.dp))

            if (!item.isDone) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SpinningRing(color = ClaudeAmber, size = 15.dp, stroke = 2.dp)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Đang chạy",
                        color = ClaudeAmber,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (item.hasImage) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(StatusGreen.copy(alpha = 0.14f))
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = "Ảnh",
                                color = StatusGreen,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        Spacer(Modifier.width(6.dp))
                    }
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(statusColor.copy(alpha = 0.14f))
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    ) {
                        Text(
                            text = if (item.ok) "Xong" else "Lỗi",
                            color = statusColor,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
            Spacer(Modifier.width(6.dp))
            LineIcon(
                d = if (expanded) Ic.CHEVRON_DOWN else Ic.CHEVRON_RIGHT,
                color = TextMuted,
                size = 15.dp,
            )
        }

        if (expanded) {
            Column(Modifier.fillMaxWidth().padding(top = 10.dp)) {
                HDivider()
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "THAM SỐ ĐẦU VÀO",
                    color = TextMuted,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.5.sp,
                )
                Spacer(Modifier.height(4.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .surfaceCard(radius = 10.dp, bg = CodeSurface)
                        .padding(10.dp),
                ) {
                    Text(
                        text = item.inputFormatted.ifEmpty { "{}" },
                        color = TextSecondary,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                }

                if (item.isDone && item.resultText.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = if (item.ok) "KẾT QUẢ TRẢ VỀ" else "CHI TIẾT LỖI",
                        color = if (item.ok) TextMuted else DangerRed,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.5.sp,
                    )
                    Spacer(Modifier.height(4.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .surfaceCard(
                                radius = 10.dp,
                                bg = CodeSurface,
                                borderColor = if (item.ok) Hairline else DangerRed.copy(alpha = 0.4f),
                            )
                            .padding(10.dp),
                    ) {
                        Text(
                            text = item.resultText,
                            color = if (item.ok) TextSecondary else DangerRed,
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ApprovalNoticeRow(item: TimelineItem.ApprovalNotice) {
    val allowed = item.decision == "allow"
    val tint = if (allowed) StatusGreen else DangerRed
    val byLabel = if (item.by == "policy") "chính sách tự động" else "người dùng"
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(tint.copy(alpha = 0.12f))
            .border(1.dp, tint.copy(alpha = 0.32f), RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LineIcon(
            d = if (allowed) Ic.CHECK else Ic.CLOSE,
            color = tint,
            size = 14.dp,
            stroke = 2.2.dp,
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = if (allowed) "Đã cho phép ($byLabel)" else "Đã từ chối ($byLabel)",
            color = tint,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
        )
        if (item.summary.isNotEmpty()) {
            Spacer(Modifier.width(6.dp))
            Text(
                text = "· ${item.summary}",
                color = TextSecondary,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun TurnResultRow(item: TimelineItem.TurnResult) {
    val sec = String.format(Locale.US, "%.1fs", item.durationMs / 1000.0)
    val cost = item.costUsd?.let { String.format(Locale.US, "$%.4f", it) } ?: "—"
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(9.dp))
            .background(PanelBg)
            .border(1.dp, Hairline, RoundedCornerShape(9.dp))
            .padding(horizontal = 11.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StatusDot(StatusGreen, size = 6.dp)
        Spacer(Modifier.width(7.dp))
        Text(
            text = "Hoàn tất lượt · $sec · ${item.numTurns} bước · ${item.inputTokens}→${item.outputTokens} tok · $cost" +
                (if (item.contextWindow > 0) " · ngữ cảnh ${compactTokens(item.contextTokens)}/${compactTokens(item.contextWindow)} (${(item.contextTokens * 100 / item.contextWindow)}%)" else ""),
            color = TextMuted,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            style = TextStyle(fontFeatureSettings = "tnum"),
        )
    }
}

@Composable
private fun ErrorNoticeRow(item: TimelineItem.ErrorNotice) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .surfaceCard(
                radius = CardRadius,
                bg = DangerRed.copy(alpha = 0.12f),
                borderColor = DangerRed.copy(alpha = 0.45f),
            )
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LineIcon(Ic.SHIELD_ALERT, DangerRed, size = 18.dp)
        Spacer(Modifier.width(10.dp))
        Text(
            text = item.message,
            color = TextPrimary,
            fontSize = 13.sp,
            lineHeight = 19.sp,
        )
    }
}

// ───────────────────────────── Live Screen Thumbnail & Floating STOP ─────────────────────────────

@Composable
private fun LiveScreenThumbnailCard(
    bitmap: ImageBitmap?,
    loading: Boolean,
    updatedLabel: String,
    minimized: Boolean,
    onToggleMinimize: () -> Unit,
    onRefresh: () -> Unit,
    onEnlarge: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (minimized) {
        Row(
            modifier = modifier
                .height(34.dp)
                .surfaceCard(radius = 11.dp, bg = PanelBg.copy(alpha = 0.94f))
                .clickable(onClick = onToggleMinimize)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LineIcon(Ic.PHONE, ClaudeAmber, size = 14.dp)
            Spacer(Modifier.width(6.dp))
            Text(
                text = "Màn hình live",
                color = TextPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
        return
    }

    val landscapeShot = bitmap != null && bitmap.width > bitmap.height
    Column(
        modifier = modifier
            .width(if (landscapeShot) 260.dp else 124.dp)
            .surfaceCard(
                radius = CardRadius,
                bg = PanelBg.copy(alpha = 0.96f),
                borderColor = Hairline,
            )
            .padding(7.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StatusDot(if (loading) ClaudeAmber else StatusGreen, size = 6.dp)
            Spacer(Modifier.width(5.dp))
            Text(
                text = "Màn hình",
                color = TextSecondary,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Box(
                modifier = Modifier
                    .size(20.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .clickable(onClick = onRefresh),
                contentAlignment = Alignment.Center,
            ) {
                LineIcon(Ic.REFRESH, TextMuted, size = 12.dp)
            }
            Box(
                modifier = Modifier
                    .size(20.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .clickable(onClick = onToggleMinimize),
                contentAlignment = Alignment.Center,
            ) {
                LineIcon(Ic.CHEVRON_RIGHT, TextMuted, size = 12.dp)
            }
        }

        Spacer(Modifier.height(5.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(if (landscapeShot) 152.dp else 168.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(CodeSurface)
                .border(1.dp, Hairline, RoundedCornerShape(9.dp))
                .clickable(onClick = onEnlarge),
            contentAlignment = Alignment.Center,
        ) {
            if (bitmap != null) {
                Image(
                    bitmap = bitmap,
                    contentDescription = "Ảnh màn hình trực tiếp",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(8.dp),
                ) {
                    if (loading) {
                        SpinningRing(color = ClaudeAmber, size = 18.dp)
                    } else {
                        LineIcon(Ic.CAMERA, TextMuted, size = 20.dp)
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = if (loading) "Đang tải…" else "Chạm để chụp",
                        color = TextMuted,
                        fontSize = 10.sp,
                    )
                }
            }

            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(5.dp)
                    .size(22.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color.Black.copy(alpha = 0.65f)),
                contentAlignment = Alignment.Center,
            ) {
                LineIcon(Ic.EXPAND, Color.White, size = 11.dp)
            }
        }

        if (updatedLabel.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = updatedLabel,
                color = TextMuted,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                style = TextStyle(fontFeatureSettings = "tnum"),
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
        }
    }
}

@Composable
private fun FloatingStopButton(
    stopping: Boolean,
    detail: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .height(54.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(DangerRed)
            .border(1.5.dp, Color.White.copy(alpha = 0.28f), RoundedCornerShape(16.dp))
            .clickable(enabled = !stopping, onClick = onClick)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (stopping) {
            SpinningRing(color = Color.White, size = 18.dp, stroke = 2.2.dp)
        } else {
            LineIcon(Ic.STOP, Color.White, size = 18.dp, fill = true)
        }
        Spacer(Modifier.width(10.dp))
        Column {
            Text(
                text = if (stopping) "ĐANG DỪNG…" else "DỪNG NGAY",
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.4.sp,
            )
            if (detail.isNotEmpty()) {
                Text(
                    text = detail,
                    color = Color.White.copy(alpha = 0.85f),
                    fontSize = 10.sp,
                    maxLines = 1,
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageComposerBar(
    text: String,
    onTextChange: (String) -> Unit,
    sessionState: String,
    activeAgentId: String,
    hasAttachments: Boolean = false,
    uploadingAttachments: Boolean = false,
    attachmentMenuExpanded: Boolean = false,
    queueModeEnabled: Boolean = false,
    queuedCount: Int = 0,
    onToggleQueueMode: () -> Unit = {},
    onToggleAttachmentMenu: () -> Unit = {},
    onCameraShortcut: () -> Unit = {},
    onInsertAtSymbol: () -> Unit = {},
    onInsertSlashSymbol: () -> Unit = {},
    onSend: () -> Unit,
    onEnqueue: () -> Unit = onSend,
) {
    val canSend = (text.trim().isNotEmpty() || hasAttachments) && !uploadingAttachments
    val agentVis = agentVisualFor(activeAgentId)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(PanelBg)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Nút kẹp giấy (Paperclip) mở menu chọn ảnh / tệp / camera
        Box(
            modifier = Modifier
                .size(42.dp)
                .surfaceCard(
                    radius = 12.dp,
                    bg = if (attachmentMenuExpanded || hasAttachments) ClaudeAmber.copy(alpha = 0.16f) else CardSurface,
                    borderColor = if (attachmentMenuExpanded || hasAttachments) ClaudeAmber.copy(alpha = 0.5f) else Hairline,
                )
                .clickable(onClick = onToggleAttachmentMenu),
            contentAlignment = Alignment.Center,
        ) {
            LineIcon(
                d = Ic.PAPERCLIP,
                color = if (attachmentMenuExpanded || hasAttachments) ClaudeAmber else TextSecondary,
                size = 18.dp,
                stroke = 1.9.dp,
            )
        }

        Spacer(Modifier.width(6.dp))

        // Phím tắt Camera trực tiếp theo SPEC_V4 Mục 2
        Box(
            modifier = Modifier
                .size(42.dp)
                .surfaceCard(radius = 12.dp, bg = CardSurface)
                .clickable(onClick = onCameraShortcut),
            contentAlignment = Alignment.Center,
        ) {
            LineIcon(
                d = Ic.CAMERA,
                color = TextSecondary,
                size = 17.dp,
                stroke = 1.85.dp,
            )
        }

        Spacer(Modifier.width(8.dp))

        // Ô nhập văn bản kèm nút gợi ý nhanh @ và /
        Row(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 46.dp, max = 124.dp)
                .surfaceCard(
                    radius = CardRadius,
                    bg = CardSurface,
                    borderColor = if (text.isNotEmpty() || hasAttachments) ClaudeAmber.copy(alpha = 0.5f) else Hairline,
                )
                .padding(start = 13.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (text.isEmpty()) {
                    Text(
                        text = when {
                            queueModeEnabled -> "Nhập yêu cầu để thêm vào hàng đợi cho ${agentVis.displayName}…"
                            sessionState == "running" -> "Nhập tin nhắn tiếp theo (nhấn giữ nút Gửi để xếp hàng)…"
                            else -> "Nhập yêu cầu cho ${agentVis.displayName} (gõ @ chèn tệp, / lệnh, giữ Gửi để xếp hàng)…"
                        },
                        color = TextMuted,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = text,
                    onValueChange = onTextChange,
                    textStyle = TextStyle(
                        color = TextPrimary,
                        fontSize = 15.sp,
                        lineHeight = 21.sp,
                    ),
                    cursorBrush = SolidColor(ClaudeAmber),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { if (canSend) onSend() }),
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Spacer(Modifier.width(6.dp))

            // Hai nút nhỏ @ và / để chèn nhanh trên máy tính bảng
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(ElevatedSurface)
                    .clickable(onClick = onInsertAtSymbol),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "@",
                    color = TextSecondary,
                    fontSize = 13.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                )
            }
            if (text.isEmpty()) {
                Spacer(Modifier.width(4.dp))
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(RoundedCornerShape(7.dp))
                        .background(ElevatedSurface)
                        .clickable(onClick = onInsertSlashSymbol),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "/",
                        color = TextSecondary,
                        fontSize = 13.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }

        Spacer(Modifier.width(6.dp))

        // Nút bật/tắt nhanh chế độ "Xếp hàng"
        Box(
            modifier = Modifier
                .height(46.dp)
                .surfaceCard(
                    radius = 12.dp,
                    bg = if (queueModeEnabled || queuedCount > 0) ClaudeAmber.copy(alpha = 0.16f) else CardSurface,
                    borderColor = if (queueModeEnabled) ClaudeAmber else Hairline,
                )
                .clickable(onClick = onToggleQueueMode)
                .padding(horizontal = 9.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                LineIcon(
                    d = Ic.SORT,
                    color = if (queueModeEnabled || queuedCount > 0) ClaudeAmber else TextSecondary,
                    size = 14.dp,
                )
                Text(
                    text = if (queuedCount > 0) "Hàng ($queuedCount)" else "Xếp hàng",
                    color = if (queueModeEnabled || queuedCount > 0) ClaudeAmber else TextMuted,
                    fontSize = 9.5.sp,
                    fontWeight = if (queueModeEnabled) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                )
            }
        }

        Spacer(Modifier.width(6.dp))

        // Nút Gửi: Chạm = gửi (hoặc xếp hàng nếu bật chế độ Xếp hàng), Nhấn giữ (Long-press) = thêm vào hàng đợi
        Box(
            modifier = Modifier
                .size(46.dp)
                .clip(CardShape)
                .background(if (canSend) ClaudeAmber else CardSurface)
                .border(1.dp, if (canSend) ClaudeAmber else Hairline, CardShape)
                .combinedClickable(
                    enabled = canSend,
                    onClick = onSend,
                    onLongClick = onEnqueue,
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (uploadingAttachments) {
                SpinningRing(color = ClaudeAmber, size = 18.dp, stroke = 2.dp)
            } else if (queueModeEnabled) {
                LineIcon(
                    d = Ic.PLUS,
                    color = if (canSend) Color(0xFF0B0C0E) else TextMuted,
                    size = 19.dp,
                    stroke = 2.3.dp,
                )
            } else {
                LineIcon(
                    d = Ic.SEND,
                    color = if (canSend) Color(0xFF0B0C0E) else TextMuted,
                    size = 19.dp,
                    stroke = 2.2.dp,
                )
            }
        }
    }
}

@Composable
private fun FullScreenPreviewDialog(
    bitmap: ImageBitmap?,
    loading: Boolean,
    updatedLabel: String,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.92f))
                .padding(20.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconTile(Ic.PHONE, ClaudeAmber, boxSize = 36.dp, radius = 10.dp, iconSize = 18.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "Xem trực tiếp màn hình thiết bị",
                        color = Color.White,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = if (updatedLabel.isNotEmpty()) "Cập nhật lúc $updatedLabel · /api/screen.png?max=720" else "/api/screen.png?max=720",
                        color = Color(0xFF9CA3AF),
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                }
                Row(
                    modifier = Modifier
                        .height(38.dp)
                        .surfaceCard(radius = 10.dp, bg = CardSurface)
                        .clickable(onClick = onRefresh)
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (loading) {
                        SpinningRing(color = ClaudeAmber, size = 14.dp)
                    } else {
                        LineIcon(Ic.REFRESH, TextPrimary, size = 15.dp)
                    }
                    Spacer(Modifier.width(6.dp))
                    Text("Làm mới", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }
                Spacer(Modifier.width(10.dp))
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .surfaceCard(radius = 10.dp, bg = CardSurface)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    LineIcon(Ic.CLOSE, TextPrimary, size = 17.dp)
                }
            }

            Spacer(Modifier.height(14.dp))

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .surfaceCard(radius = 16.dp, bg = CodeSurface)
                    .padding(12.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (bitmap != null) {
                    Image(
                        bitmap = bitmap,
                        contentDescription = "Ảnh màn hình phóng to",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Text(
                        text = if (loading) "Đang chụp màn hình…" else "Không tải được ảnh màn hình",
                        color = TextMuted,
                        fontSize = 14.sp,
                    )
                }
            }
        }
    }
}

// ───────────────────────────── 02 — Approval Bottom Sheet ─────────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ApprovalBottomSheet(
    approval: ApprovalItem,
    totalPending: Int,
    submitting: Boolean,
    fallbackMode: String = "auto",
    onSwitchToBypass: () -> Unit = {},
    onDecision: (decision: String) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val isHighRisk = approval.risk.equals("high", ignoreCase = true)
    val riskColor = if (isHighRisk) DangerRed else StatusAmber
    val riskLabel = if (isHighRisk) "RỦI RO CAO" else "RỦI RO TRUNG BÌNH"

    val effectiveModeId = approval.mode.trim().ifEmpty { fallbackMode.trim() }.ifEmpty { "auto" }.lowercase()
    val modeSpec = permissionModeSpecFor(effectiveModeId)
    val modeTint = if (modeSpec.isBypass) DangerRed else ClaudeAmber
    val modeReasonText = when (effectiveModeId) {
        "auto" -> "Chế độ Tự động chỉ tự duyệt đọc/sửa tệp; lệnh bash hoặc thao tác có rủi ro vẫn hỏi xác nhận."
        "manual", "ask" -> "Chế độ Hỏi từng bước yêu cầu xác nhận trước mọi thao tác sửa tệp và chạy lệnh."
        "accept-edits" -> "Chế độ Tự sửa tệp tự động sửa tệp trong thư mục phiên; lệnh shell có tác dụng phụ vẫn hỏi xác nhận."
        "plan" -> "Chế độ Lập kế hoạch chỉ cho phép đọc/phân tích; mọi thao tác thực thi đều hỏi xác nhận."
        "bypass" -> "Yêu cầu này được gửi trước khi phiên chuyển sang chế độ Bỏ qua hỏi."
        else -> "Thao tác có rủi ro nên daemon yêu cầu bạn xác nhận trước khi thực thi."
    }
    var showBypassConfirm by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = {
            // Không tự đóng khi chạm ra ngoài để đảm bảo người dùng quyết định rõ ràng Cho phép / Từ chối
        },
        sheetState = sheetState,
        containerColor = PanelBg,
        scrimColor = Color.Black.copy(alpha = 0.72f),
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp)
                .padding(bottom = 24.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconTile(
                    d = Ic.SHIELD_ALERT,
                    color = riskColor,
                    boxSize = 40.dp,
                    radius = 12.dp,
                    iconSize = 20.dp,
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(riskColor.copy(alpha = 0.16f))
                                .border(1.dp, riskColor.copy(alpha = 0.4f), RoundedCornerShape(6.dp))
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                        ) {
                            Text(
                                text = riskLabel,
                                color = riskColor,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.5.sp,
                            )
                        }
                        if (totalPending > 1) {
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "1 / $totalPending đang chờ",
                                color = TextMuted,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Agent xin phép thực thi công cụ",
                        color = TextSecondary,
                        fontSize = 13.sp,
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            // Giải thích chế độ quyền hiện tại và liên kết chuyển nhanh sang Bỏ qua hỏi cho phiên này
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .surfaceCard(
                        radius = 11.dp,
                        bg = modeTint.copy(alpha = 0.08f),
                        borderColor = modeTint.copy(alpha = 0.35f),
                    )
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StatusDot(modeTint, size = 6.dp)
                    Spacer(Modifier.width(7.dp))
                    Text(
                        text = "Đang ở chế độ: ${modeSpec.label}",
                        color = modeTint,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = modeReasonText,
                    color = TextSecondary,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                )
                if (effectiveModeId != "bypass") {
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(enabled = !submitting) { showBypassConfirm = true }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LineIcon(Ic.SHIELD_ALERT, ClaudeAmber, size = 13.dp)
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = "Chuyển sang Bỏ qua hỏi cho phiên này",
                            color = ClaudeAmber,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .surfaceCard(
                        radius = CardRadius,
                        bg = CardSurface,
                        borderColor = riskColor.copy(alpha = 0.35f),
                    )
                    .padding(14.dp),
            ) {
                Text(
                    text = approval.tool,
                    color = ClaudeAmber,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = approval.summary,
                    color = TextPrimary,
                    fontSize = 17.sp,
                    lineHeight = 23.sp,
                    fontWeight = FontWeight.Bold,
                )
            }

            Spacer(Modifier.height(12.dp))

            Text(
                text = "LỆNH / THAM SỐ ĐẦY ĐỦ",
                color = TextMuted,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.5.sp,
            )
            Spacer(Modifier.height(6.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 72.dp, max = 210.dp)
                    .surfaceCard(radius = CardRadius, bg = CodeSurface)
                    .verticalScroll(rememberScrollState())
                    .horizontalScroll(rememberScrollState())
                    .padding(12.dp),
            ) {
                Text(
                    text = approval.inputFormatted,
                    color = TextPrimary,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    fontFamily = FontFamily.Monospace,
                )
            }

            Spacer(Modifier.height(20.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(54.dp)
                        .surfaceCard(
                            radius = CardRadius,
                            bg = DangerRed.copy(alpha = 0.14f),
                            borderColor = DangerRed.copy(alpha = 0.5f),
                        )
                        .clickable(enabled = !submitting) { onDecision("deny") },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    LineIcon(Ic.CLOSE, DangerRed, size = 18.dp, stroke = 2.2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Từ chối",
                        color = DangerRed,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }

                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(54.dp)
                        .clip(CardShape)
                        .background(StatusGreen)
                        .clickable(enabled = !submitting) { onDecision("allow") },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    if (submitting) {
                        SpinningRing(color = Color(0xFF0B0C0E), size = 18.dp, stroke = 2.2.dp)
                    } else {
                        LineIcon(Ic.CHECK, Color(0xFF0B0C0E), size = 18.dp, stroke = 2.4.dp)
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Cho phép",
                        color = Color(0xFF0B0C0E),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }

    if (showBypassConfirm) {
        BypassConfirmDialog(
            onConfirm = {
                showBypassConfirm = false
                onSwitchToBypass()
            },
            onDismiss = {
                showBypassConfirm = false
            },
        )
    }
}


// 24_310 -> "24k", 1_000_000 -> "1M" for the context meter.
internal fun compactTokens(n: Long): String = when {
    n >= 1_000_000 -> (if (n % 1_000_000 == 0L) "${n / 1_000_000}" else String.format("%.1f", n / 1_000_000.0)) + "M"
    n >= 1_000 -> "${n / 1_000}k"
    else -> n.toString()
}
