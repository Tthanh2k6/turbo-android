package vn.trungthanh.turboandroid

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import kotlinx.coroutines.delay
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import kotlin.reflect.KProperty
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.platform.LocalConfiguration
import android.content.res.Configuration
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

private val DEMO_PROMPTS = listOf(
    "Tóm tắt cấu trúc dự án này",
    "Chạy test và sửa lỗi đầu tiên",
    "Xem git diff và viết commit message",
)

/**
 * Cột đọc mặc định kiểu Claude Desktop / Antigravity (~800dp căn giữa, có khoảng thở hai bên).
 * Người dùng có thể chuyển sang toàn chiều ngang ngay trong menu ⋮ của phiên.
 */
private val ChatColumnMax = 800.dp

/** Khối rộng (thẻ thay đổi tệp, khối mã dòng dài, bảng rộng trong trả lời agent) được tràn ra tới đây. */
private val ChatWideMax = 940.dp

/** Chữ trả lời agent: cột đọc trừ lề trái 4dp của bong bóng, để mép chữ trùng các hàng 720dp khác. */
private val AssistantProseMax = ChatColumnMax - 4.dp

/** Lề ngang của danh sách chat; ô soạn tin cùng mép chữ nên rộng thêm đúng phần lề của nó. */
private val ChatSidePadding = 20.dp
private val ComposerOuterPadding = 12.dp

/** Nháp theo từng phiên: đọc/ghi `draftText` là đọc/ghi mục của phiên đang mở. */
private class SessionDraftDelegate(
    private val drafts: SnapshotStateMap<String, String>,
    private val key: String,
) {
    operator fun getValue(thisRef: Any?, property: KProperty<*>): String = drafts[key].orEmpty()
    operator fun setValue(thisRef: Any?, property: KProperty<*>, value: String) {
        ChatDraftOverflow.touch(key)
        if (value.isEmpty()) drafts.remove(key) else drafts[key] = value
    }
}

/** Hạn mức nháp ghi vào Bundle (mỗi ký tự 2 byte; cả Bundle nên dưới ~500 KB). */
private const val DRAFT_SAVE_MAX_SESSIONS = 8
private const val DRAFT_SAVE_MAX_CHARS = 16_000
private const val DRAFT_SAVE_TOTAL_CHARS = 64_000

/**
 * Nháp không vừa Bundle (quá dài, quá nhiều phiên): giữ nguyên bản trong bộ nhớ tiến trình (sống qua
 * xoay máy/đổi màn, không sống qua khi tiến trình bị giết). `recent` xếp khoá theo lần sửa, cũ → mới.
 */
private object ChatDraftOverflow {
    val full = HashMap<String, String>()
    val recent = LinkedHashSet<String>()
    fun touch(key: String) {
        recent.remove(key)
        recent.add(key)
    }
}

private val SessionDraftsSaver = Saver<SnapshotStateMap<String, String>, ArrayList<String>>(
    save = { map ->
        ChatDraftOverflow.full.clear()
        val order = ChatDraftOverflow.recent.toList()
        // Nháp sửa gần nhất trước; khoá chưa từng ghi nhận (vừa khôi phục) xếp sau.
        val keys = map.keys.sortedByDescending { order.indexOf(it) }
        var budget = DRAFT_SAVE_TOTAL_CHARS
        val out = ArrayList<String>()
        keys.forEachIndexed { i, k ->
            val v = map[k] ?: return@forEachIndexed
            if (i < DRAFT_SAVE_MAX_SESSIONS && v.length <= DRAFT_SAVE_MAX_CHARS && v.length <= budget) {
                budget -= v.length
                out.add(k)
                out.add(v)
            } else {
                ChatDraftOverflow.full[k] = v
            }
        }
        out
    },
    restore = { flat ->
        mutableStateMapOf<String, String>().apply {
            flat.chunked(2).forEach { if (it.size == 2) put(it[0], it[1]) }
            putAll(ChatDraftOverflow.full)
            ChatDraftOverflow.full.clear()
        }
    },
)

/**
 * Đính kèm đã tải lên được giữ qua xoay màn hình (chỉ giữ siêu dữ liệu + đường dẫn trên daemon,
 * không giữ dữ liệu base64 vì có thể tới 20 MB). Mục chưa tải xong không giữ được thì bỏ.
 * Ảnh thu nhỏ lấy lại từ [AttachmentThumbnailCache].
 */
private val PendingAttachmentsSaver = Saver<SnapshotStateList<PendingAttachment>, ArrayList<String>>(
    save = { list ->
        ArrayList(
            list.filter { !it.uploadedPath.isNullOrBlank() }.map { att ->
                org.json.JSONObject()
                    .put("localId", att.localId)
                    .put("name", att.name)
                    .put("mime", att.mime)
                    .put("size", att.size)
                    .put("uploadedPath", att.uploadedPath)
                    .toString()
            },
        )
    },
    restore = { saved ->
        val restored = saved.mapNotNull { raw ->
            runCatching {
                val o = org.json.JSONObject(raw)
                val path = o.getString("uploadedPath")
                PendingAttachment(
                    localId = o.getString("localId"),
                    name = o.getString("name"),
                    mime = o.optString("mime"),
                    size = o.optLong("size"),
                    dataBase64 = "",
                    thumbnail = AttachmentThumbnailCache.get(path),
                    uploadedPath = path,
                )
            }.getOrNull()
        }
        mutableStateListOf<PendingAttachment>().apply { addAll(restored) }
    },
)

/** Tên hiển thị của tệp vừa chọn (đọc nhanh để hiện chip giữ chỗ trước khi đọc nội dung). */
private fun queryUriDisplayName(context: Context, uri: Uri): String {
    val fromResolver = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && !c.isNull(idx)) c.getString(idx) else null
            } else {
                null
            }
        }
    }.getOrNull()
    return fromResolver?.trim()?.takeIf { it.isNotEmpty() }
        ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
        ?: "Tệp"
}

/** Khung giới hạn bề rộng, căn giữa trong chiều ngang còn lại. */
@Composable
private fun CenteredColumnBox(
    maxWidth: Dp,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Box(modifier = modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        Box(Modifier.widthIn(max = maxWidth).fillMaxWidth()) { content() }
    }
}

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
    /** `onResult` (có thể null) nhận `null` khi tạo xong, chuỗi lỗi khi không tạo được. */
    onCreateSession: (cwd: String, agentId: String, model: String, onResult: ((error: String?) -> Unit)?) -> Unit,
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
    sessionTodos: List<TodoItem> = emptyList(),
    onEnqueueMessage: (text: String, attachments: List<PendingAttachment>) -> Unit = { _, _ -> },
    onToggleQueuePause: (Boolean) -> Unit = {},
    onReorderQueue: (List<String>) -> Unit = {},
    onRemoveQueueItem: (String) -> Unit = {},
    onRemoveQueueItemInSession: ((sessionId: String, itemId: String) -> Unit)? = null,
    onClearQueue: (() -> Unit)? = null,
    onRunQueueItemNow: ((QueuedPromptItem) -> Unit)? = null,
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
    /** Lỗi của lần tìm trong nội dung phiên gần nhất (null = không lỗi); hiện trong bảng bên kèm "Thử lại". */
    searchContentError: String? = null,
    /** Đang nạp lịch sử phiên vừa mở: hiện "Đang tải…" thay vì màn trống, rồi hiện thẳng phần cuối. */
    historyLoading: Boolean = false,
    /** Lỗi của lần áp dụng model/mức suy nghĩ gần nhất (null = không lỗi); hiện trong bộ chọn model. */
    sessionModelError: String? = null,
    onClearSessionModelError: () -> Unit = {},
    /** Số liệu ngữ cảnh phiên hiện tại (null = ẩn đồng hồ ngữ cảnh). */
    sessionContextUsage: SessionContextUsage? = null,
    /** Ngưỡng tự thu gọn của phiên (50..95, null = đang tắt). */
    sessionAutoCompactThresholdPercent: Int? = null,
    /** Mở popover ngữ cảnh từ lệnh ngoài (vd CommandPalette /context). */
    pendingOpenContextPopover: Boolean = false,
    onConsumeOpenContextPopover: () -> Unit = {},
    /** Mở danh sách model/mức suy nghĩ từ lệnh ngoài (vd CommandPalette /effort). */
    pendingOpenModelPicker: Boolean = false,
    onConsumeOpenModelPicker: () -> Unit = {},
    /** Báo về khi người dùng đã gửi câu trả lời cho thẻ "Agent hỏi" (D1). */
    onQuestionAnswered: (questionId: String, answerSummary: String) -> Unit = { _, _ -> },
    /** Báo về khi người dùng đã duyệt hoặc yêu cầu sửa thẻ "Kế hoạch" (A1). */
    onPlanDecided: (planId: String, decision: String, mode: String?) -> Unit = { _, _, _ -> },
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // Nháp gắn với từng phiên: chuyển phiên thì nháp nửa chừng ở lại phiên cũ, không bị gửi nhầm.
    val sessionDrafts = rememberSaveable(saver = SessionDraftsSaver) { mutableStateMapOf<String, String>() }
    var draftText by SessionDraftDelegate(sessionDrafts, activeSessionId.orEmpty())
    // Gõ khi chưa có phiên rồi phiên được tạo: chuyển nháp sang phiên mới.
    LaunchedEffect(activeSessionId) {
        val sid = activeSessionId ?: return@LaunchedEffect
        val orphan = sessionDrafts[""]
        if (!orphan.isNullOrEmpty() && sessionDrafts[sid].isNullOrEmpty()) {
            sessionDrafts[sid] = orphan
            sessionDrafts.remove("")
        }
    }

    /** Đưa chữ vào ô nhập mà không xoá phần người dùng đang gõ dở. */
    fun insertIntoDraft(text: String) {
        draftText = if (draftText.isBlank()) text else draftText.trimEnd() + "\n\n" + text
    }

    var queueModeEnabled by rememberSaveable(activeSessionId) { mutableStateOf(false) }
    var showSessionChangesDialog by rememberSaveable { mutableStateOf(false) }
    // Mục hàng đợi đang được sửa trong ô nhập (giữ nguyên attachments + có banner Huỷ sửa).
    var editingQueueItemId by rememberSaveable(activeSessionId) { mutableStateOf<String?>(null) }
    val editingQueueItem = remember(queueState.items, editingQueueItemId) {
        editingQueueItemId?.let { id -> queueState.items.firstOrNull { it.id == id } }
    }
    val editingQueueItemIndex = remember(queueState.items, editingQueueItemId) {
        editingQueueItemId?.let { id -> queueState.items.indexOfFirst { it.id == id } }?.takeIf { it >= 0 }
    }

    /** Bản sửa đã đi (lưu lại vào hàng đợi hoặc gửi): gỡ mục gốc khỏi hàng đợi. */
    fun commitQueueEdits() {
        val id = editingQueueItemId ?: return
        if (queueState.items.any { it.id == id }) {
            onRemoveQueueItem(id)
        }
        editingQueueItemId = null
    }
    var showDrawer by rememberSaveable { mutableStateOf(false) }
    var showModelEffortSheet by rememberSaveable { mutableStateOf(false) }
    var showContextPopover by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(pendingOpenContextPopover) {
        if (pendingOpenContextPopover) {
            delay(60L)
            showContextPopover = true
            onConsumeOpenContextPopover()
        }
    }
    LaunchedEffect(pendingOpenModelPicker) {
        if (pendingOpenModelPicker) {
            delay(60L)
            showModelEffortSheet = true
            onConsumeOpenModelPicker()
        }
    }
    var showActiveSessionMenu by rememberSaveable { mutableStateOf(false) }
    var fullWidthReading by rememberSaveable { mutableStateOf(false) }
    val effectiveColumnMax = if (fullWidthReading) Dp.Infinity else ChatColumnMax
    val effectiveWideMax = if (fullWidthReading) Dp.Infinity else ChatWideMax
    var showQuickRename by rememberSaveable { mutableStateOf(false) }
    var showQuickDelete by rememberSaveable { mutableStateOf(false) }
    val knownActiveSummary = remember(projects, activeSessionId) {
        projects.firstNotNullOfOrNull { p -> p.sessions.firstOrNull { it.id == activeSessionId } }
    }
    val activeSessionSummary = knownActiveSummary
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
    var showFullScreenModal by rememberSaveable { mutableStateOf(false) }
    var thumbMinimized by rememberSaveable { mutableStateOf(true) } // thu nhỏ mặc định để chat dùng hết bề ngang

    // v4: Attachments state (dọn sạch khi chuyển giữa hai phiên đã tồn tại để tránh gửi nhầm tệp).
    val pendingAttachments = rememberSaveable(saver = PendingAttachmentsSaver) { mutableStateListOf<PendingAttachment>() }
    var lastAttachmentSessionId by remember { mutableStateOf(activeSessionId) }
    LaunchedEffect(activeSessionId) {
        val prev = lastAttachmentSessionId
        if (prev != null && activeSessionId != null && prev != activeSessionId) {
            pendingAttachments.clear()
        }
        lastAttachmentSessionId = activeSessionId
    }
    var showAttachmentPickerMenu by rememberSaveable { mutableStateOf(false) }
    var attachmentNoticeError by remember { mutableStateOf<String?>(null) }
    // Ảnh gần đây đã chọn ở dải ảnh → localId của chip tương ứng, để chạm lần hai gỡ đúng chip.
    val recentImageAttachmentIds = remember { mutableStateMapOf<Uri, String>() }

    // v4: Composer Popups (@ file picker & / command menu)
    var dismissedTriggerSignature by remember { mutableStateOf<String?>(null) }
    // Bàn phím rời: ↑ ↓ chọn hàng trong popup @ / /, Enter/Tab chèn, Esc đóng.
    val popupKeys = rememberComposerPopupKeyState()
    var showSlashStatusDialog by rememberSaveable { mutableStateOf(false) }

    // Sửa & gửi lại tin nhắn cuối của người dùng
    var editResendTarget by remember { mutableStateOf<TimelineItem.UserMessage?>(null) }

    fun resendUserMessage(userItem: TimelineItem.UserMessage, text: String = userItem.text) {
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
        onSendMessage(text, resendAttachments)
    }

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

    /**
     * Hiện ngay một chip giữ chỗ (tên tệp + vòng quay) rồi mới đọc và mã hoá tệp (tới 20 MB) ở IO;
     * xong thì thay đúng chỗ đó. Người dùng xoá chip giữ chỗ trong lúc đọc thì bỏ kết quả.
     */
    fun addAttachmentsFromSources(
        sources: List<Pair<suspend () -> String, suspend () -> Result<PendingAttachment>>>,
        sourceUris: List<Uri?> = emptyList(),
    ) {
        if (sources.isEmpty()) return
        scope.launch {
            val stamp = System.currentTimeMillis()
            val placeholders = sources.mapIndexed { i, (nameOf, _) ->
                val ph = PendingAttachment(
                    localId = "reading-$stamp-$i",
                    name = withContext(Dispatchers.IO) { nameOf() },
                    mime = "",
                    size = 0L,
                    dataBase64 = "",
                    uploading = true,
                )
                pendingAttachments.add(ph)
                sourceUris.getOrNull(i)?.let { recentImageAttachmentIds[it] = ph.localId }
                ph
            }
            sources.forEachIndexed { i, (_, read) ->
                val parsed = withContext(Dispatchers.IO) { read() }
                val idx = pendingAttachments.indexOfFirst { it.localId == placeholders[i].localId }
                val uri = sourceUris.getOrNull(i)
                parsed.onSuccess { att ->
                    if (idx >= 0) {
                        pendingAttachments[idx] = att
                        if (uri != null) recentImageAttachmentIds[uri] = att.localId
                        uploadPendingAttachmentInBackground(att)
                    } else if (uri != null) {
                        recentImageAttachmentIds.remove(uri)
                    }
                }.onFailure { err ->
                    if (idx >= 0) pendingAttachments.removeAt(idx)
                    if (uri != null) recentImageAttachmentIds.remove(uri)
                    attachmentNoticeError = err.message
                }
            }
        }
    }

    fun addAttachmentsFromUris(uris: List<Uri>, rememberUris: Boolean = false) {
        addAttachmentsFromSources(
            uris.map { u ->
                Pair<suspend () -> String, suspend () -> Result<PendingAttachment>>(
                    { queryUriDisplayName(context, u) },
                    { readUriToPendingAttachment(context, u) },
                )
            },
            sourceUris = if (rememberUris) uris else emptyList(),
        )
    }

    val imagePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetMultipleContents(),
    ) { uris -> addAttachmentsFromUris(uris) }

    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris -> addAttachmentsFromUris(uris) }

    val cameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicturePreview(),
    ) { bitmap ->
        if (bitmap != null) {
            addAttachmentsFromSources(
                listOf(
                    Pair<suspend () -> String, suspend () -> Result<PendingAttachment>>(
                        { "Ảnh chụp" },
                        { bitmapToPendingAttachment(bitmap) },
                    ),
                ),
            )
        }
    }

    val lastUserMessage = remember(timeline) {
        timeline.lastOrNull { it is TimelineItem.UserMessage } as? TimelineItem.UserMessage
    }
    val lastUserMessageId = lastUserMessage?.id
    // Các đoạn trả lời sau đoạn đầu của cùng một lượt: không lặp lại dòng tên agent.
    val assistantContinuationIds = remember(timeline) {
        val ids = HashSet<String>()
        var seenAssistantInTurn = false
        for (t in timeline) {
            when (t) {
                is TimelineItem.UserMessage -> seenAssistantInTurn = false
                is TimelineItem.AssistantMessage -> {
                    if (seenAssistantInTurn) ids.add(t.id)
                    seenAssistantInTurn = true
                }
                else -> Unit
            }
        }
        ids
    }

    // Dựng danh sách hàng hiển thị một lần để dùng chung cho LazyColumn và chip agent phụ trên thanh trên.
    val displayRows = remember(timeline) { buildTimelineDisplayRows(timeline) }
    val runningSubagents = remember(displayRows) {
        displayRows.mapIndexedNotNull { idx, row ->
            val task = (row as? TimelineDisplayRow.Single)?.item as? TimelineItem.SubagentTask
            if (task != null && task.status == "running") RunningSubagentEntry(task, idx) else null
        }
    }

    // Đang chạy mà chưa có chữ đang chảy, bước công cụ/agent phụ đang chạy hay thẻ chờ người dùng: hiện "Đang nghĩ…" ở cuối.
    val lastTimelineItem = timeline.lastOrNull()
    val awaitingOutput = sessionState == "running" && when (lastTimelineItem) {
        null -> false
        is TimelineItem.AssistantMessage -> !lastTimelineItem.partial
        is TimelineItem.ToolStep -> lastTimelineItem.isDone
        is TimelineItem.AgentQuestion -> lastTimelineItem.resolved
        is TimelineItem.PlanProposal -> lastTimelineItem.resolved
        is TimelineItem.SubagentTask -> lastTimelineItem.status != "running"
        else -> true
    }
    val thinkingAnchor = lastTimelineItem?.let {
        "${it.id}-${(it as? TimelineItem.ToolStep)?.isDone}-${(it as? TimelineItem.AssistantMessage)?.partial}-${(it as? TimelineItem.AgentQuestion)?.resolved}-${(it as? TimelineItem.PlanProposal)?.resolved}-${(it as? TimelineItem.SubagentTask)?.status}"
    }
    val thinkingSince = remember(thinkingAnchor, awaitingOutput) { System.currentTimeMillis() }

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
                            onCreateSession = { cwd, ag, model, onResult -> onCreateSession(cwd, ag, model, onResult) },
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
                            searchContentError = searchContentError,
                            onOpenAgentsPage = onOpenAgentsPage,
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
                    modelDropdown = {
                        // Bộ chọn model của phiên: thả xuống neo dưới nút model, chỉ model của agent phiên
                        SessionModelDropdown(
                            expanded = showModelEffortSheet,
                            onDismiss = { showModelEffortSheet = false },
                            agentId = activeSessionAgentId,
                            modelId = activeSessionModel,
                            effort = activeSessionEffort,
                            agentDetails = agentDetails,
                            canApplyEffortNow = !activeSessionId.isNullOrEmpty(),
                            refreshingModels = refreshingAgentModels,
                            onRefreshAgentModels = onRefreshAgentModels,
                            error = sessionModelError,
                            onDismissError = onClearSessionModelError,
                            onApply = { agId, modId, eff -> onApplySessionModelEffort(agId, modId, eff) },
                            onSetAsDefault = { agId, modId, eff -> onSetAgentDefaultModelEffort(agId, modId, eff) },
                        )
                    },
                    onSelectSessionPermissionMode = onSelectSessionPermissionMode,
                    sessionMenuOpen = showActiveSessionMenu,
                    onOpenSessionMenu = { showActiveSessionMenu = true },
                    onDismissSessionMenu = { showActiveSessionMenu = false },
                    sessionMenuContent = {
                        MenuRow(
                            label = if (thumbMinimized) "Xem màn hình thiết bị" else "Ẩn màn hình thiết bị",
                            onClick = {
                                showActiveSessionMenu = false
                                thumbMinimized = !thumbMinimized
                            },
                            icon = Ic.PHONE,
                        )
                        MenuRow(
                            label = "Lịch chạy",
                            onClick = {
                                showActiveSessionMenu = false
                                onOpenSchedules()
                            },
                            icon = Ic.CLOCK,
                        )
                        MenuRow(
                            label = if (fullWidthReading) "Cột đọc vừa (800dp)" else "Cột đọc toàn màn hình",
                            onClick = {
                                showActiveSessionMenu = false
                                fullWidthReading = !fullWidthReading
                            },
                            icon = Ic.EYE,
                        )
                        HDivider()
                        SessionMenuItems(
                            session = activeSessionSummary,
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
                                onTogglePinSession(activeSessionSummary)
                            },
                            onDelete = {
                                showActiveSessionMenu = false
                                showQuickDelete = true
                            },
                        )
                    },
                    onOpenSchedules = onOpenSchedules,
                    onOpenSettings = onOpenSettings,
                    onOpenCommandPalette = onOpenCommandPalette,
                    screenCardOpen = !thumbMinimized,
                    onToggleScreenCard = { thumbMinimized = !thumbMinimized },
                    runningSubagents = runningSubagents,
                    onJumpToSubagentRow = { rowIndex ->
                        scope.launch {
                            if (rowIndex in displayRows.indices) {
                                listState.animateScrollToItem(rowIndex)
                            }
                        }
                    },
                )
                HDivider()

                if (unauthAgentForHint != null) {
                    AgentLoginHintBanner(
                        agent = unauthAgentForHint,
                        isForNextSession = !unauthAgentForHint.id.equals(activeSessionAgentId, ignoreCase = true),
                        onOpenAgentsPage = onOpenAgentsPage,
                    )
                }

                // Vùng nội dung chính: Timeline + Live Screen Thumbnail + Floating STOP
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                    if (timeline.isEmpty() && historyLoading) {
                        Row(
                            modifier = Modifier.align(Alignment.Center),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            SpinningRing(color = TextMuted, size = 18.dp)
                            Text(
                                text = "Đang tải cuộc trò chuyện…",
                                style = AppTextStyle,
                                fontSize = TextSize.body,
                                lineHeight = 20.sp,
                                color = TextMuted,
                            )
                        }
                    } else if (timeline.isEmpty()) {
                        EmptyChatCockpit(
                            agentId = activeSessionAgentId,
                            agentName = agents.firstOrNull { it.id.equals(activeSessionAgentId, ignoreCase = true) }?.name
                                ?: agentVisualFor(activeSessionAgentId).displayName,
                            onQuickPrompt = { prompt ->
                                insertIntoDraft(prompt)
                            },
                        )
                    } else {
                        val firstRowKey = displayRows.firstOrNull()?.key
                        // Khoá LazyColumn gắn mã phiên để khi khôi phục từ bộ đệm không dùng nhầm state của phiên khác.
                        val rowKeys = remember(activeSessionId, displayRows) {
                            val prefix = activeSessionId.orEmpty()
                            val seen = HashSet<String>()
                            displayRows.mapIndexed { i, r ->
                                val base = "$prefix:${r.key}"
                                if (seen.add(base)) base else "$base#$i"
                            }
                        }
                        // Cột chữ căn giữa; chỉ chừa chỗ cho thẻ màn hình đang mở khi lề hai bên không đủ.
                        val sideGutter = if (effectiveColumnMax == Dp.Infinity) 0.dp else (maxWidth - effectiveColumnMax) / 2
                        val reserveForThumb = isWideTablet && !thumbMinimized && sideGutter < 290.dp
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(
                                start = ChatSidePadding,
                                end = if (reserveForThumb) 290.dp else ChatSidePadding,
                                top = 24.dp,
                                bottom = 96.dp,
                            ),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            // Thoáng mắt giữa các mục; lượt mới (tin người dùng) cách thêm 28dp.
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(displayRows.size, key = { rowKeys[it] }) { rowIndex ->
                                val row = displayRows[rowIndex]
                                val single = (row as? TimelineDisplayRow.Single)?.item
                                val rowMax = if (
                                    single is TimelineItem.TurnFileChanges ||
                                    single is TimelineItem.AssistantMessage ||
                                    single is TimelineItem.PlanProposal ||
                                    single is TimelineItem.SubagentTask
                                ) {
                                    effectiveWideMax
                                } else {
                                    effectiveColumnMax
                                }
                                val turnGap = if (single is TimelineItem.UserMessage && row.key != firstRowKey) 28.dp else 0.dp
                                Box(
                                    Modifier
                                        .widthIn(max = rowMax)
                                        .fillMaxWidth()
                                        .padding(top = turnGap),
                                ) {
                                    when (row) {
                                        is TimelineDisplayRow.ToolGroup -> ToolStepGroup(row.steps)
                                        is TimelineDisplayRow.Single -> TimelineRow(
                                            item = row.item,
                                            activeSessionId = activeSessionId.orEmpty(),
                                            activeAgentId = activeSessionAgentId,
                                            daemonUrl = daemonUrl,
                                            daemonToken = daemonToken,
                                            sessionCwd = activeSessionCwd,
                                            isLastUserMessage = row.item.id == lastUserMessageId,
                                            showAssistantHeader = row.item.id !in assistantContinuationIds,
                                            onEditAndResend = { target -> editResendTarget = target },
                                            onResend = { target -> resendUserMessage(target) },
                                            onResendLast = lastUserMessage?.let { last ->
                                                if (sessionState == "running" || sessionState == "stopping") {
                                                    null
                                                } else {
                                                    { resendUserMessage(last) }
                                                }
                                            },
                                            onChangeReverted = onChangeReverted,
                                            onOpenFileInExplorer = onOpenFileInExplorer,
                                            onQuestionAnswered = onQuestionAnswered,
                                            onPlanDecided = onPlanDecided,
                                        )
                                    }
                                }
                            }
                            if (awaitingOutput) {
                                item(key = "thinking") {
                                    Box(Modifier.widthIn(max = ChatColumnMax).fillMaxWidth()) {
                                        ThinkingRow(agentId = activeSessionAgentId, sinceMillis = thinkingSince)
                                    }
                                }
                            }
                        }
                        // Hàng "Đang nghĩ…" vừa hiện mà người dùng đang ở cuối: kéo nốt xuống để thấy nó.
                        LaunchedEffect(awaitingOutput, activeSessionId) {
                            if (!awaitingOutput || listState.isScrollInProgress) return@LaunchedEffect
                            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
                            if (lastVisible >= displayRows.size - 1) {
                                listState.scrollToItem(displayRows.size, Int.MAX_VALUE)
                            }
                        }
                        // Đang đọc ngược lên: nút đưa về cuối (và bám đáy trở lại).
                        JumpToBottomButton(
                            listState = listState,
                            rowCount = displayRows.size,
                            onClick = {
                                scope.launch {
                                    val last = (listState.layoutInfo.totalItemsCount - 1).coerceAtLeast(0)
                                    listState.scrollToItem(last, Int.MAX_VALUE)
                                }
                            },
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 16.dp),
                        )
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

                    // Nút Dừng đã được tích hợp trực tiếp vào thanh điều khiển của MessageComposerBar.
                }

                // v4: Thông báo lỗi đính kèm nếu vượt 20 MB hoặc lỗi đọc tệp
                if (attachmentNoticeError != null) {
                    HDivider()
                    CenteredColumnBox(maxWidth = ChatColumnMax + ComposerOuterPadding * 2) {
                        InlineNotice(
                            text = attachmentNoticeError.orEmpty(),
                            kind = NoticeKind.Error,
                            onDismiss = { attachmentNoticeError = null },
                            modifier = Modifier.padding(horizontal = ComposerOuterPadding, vertical = 8.dp),
                        )
                    }
                }

                // v4: Popup @ chọn tệp hoặc / chọn lệnh hiển thị ngay trên ô nhập
                CenteredColumnBox(maxWidth = ChatColumnMax + ComposerOuterPadding * 2) {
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
                                keyState = popupKeys,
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
                                                null,
                                            )
                                        }
                                        "model", "effort" -> {
                                            draftText = ""
                                            dismissedTriggerSignature = null
                                            showModelEffortSheet = true
                                        }
                                        "context" -> {
                                            draftText = ""
                                            dismissedTriggerSignature = null
                                            showContextPopover = true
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
                                        "diff" -> {
                                            draftText = ""
                                            dismissedTriggerSignature = null
                                            showSessionChangesDialog = true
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
                                keyState = popupKeys,
                            )
                        }
                        null -> {}
                    }
                }

                // v4: Thanh chọn nguồn đính kèm (khi chạm nút kẹp giấy)
                if (showAttachmentPickerMenu) {
                    HDivider()
                    CenteredColumnBox(maxWidth = ChatColumnMax + ComposerOuterPadding * 2) {
                        AttachmentPickerMenuBar(
                            onPickRecentImage = { uri -> addAttachmentsFromUris(listOf(uri), rememberUris = true) },
                            onUnpickRecentImage = { uri ->
                                val id = recentImageAttachmentIds.remove(uri)
                                if (id != null) pendingAttachments.removeAll { it.localId == id }
                            },
                            onPickImages = { imagePickerLauncher.launch("image/*") },
                            onPickFiles = { filePickerLauncher.launch(arrayOf("*/*")) },
                            onTakeCameraPhoto = { cameraLauncher.launch(null) },
                            onDismiss = { showAttachmentPickerMenu = false },
                        )
                    }
                }

                // v4: Các chip đính kèm có thumbnail/tên và nút x phía trên ô nhập
                if (pendingAttachments.isNotEmpty()) {
                    HDivider()
                    CenteredColumnBox(maxWidth = ChatColumnMax + ComposerOuterPadding * 2) {
                        ComposerAttachmentsChipRow(
                            attachments = pendingAttachments,
                            onRemove = { item ->
                                pendingAttachments.remove(item)
                                recentImageAttachmentIds.entries.removeAll { it.value == item.localId }
                            },
                            onRetryUpload = { item -> uploadPendingAttachmentInBackground(item) },
                        )
                    }
                }

                // Dải Việc cần làm (Todos) từ agent (chỉ hiện khi còn việc chưa xong)
                if (sessionTodos.isNotEmpty()) {
                    CenteredColumnBox(maxWidth = ChatColumnMax + ComposerOuterPadding * 2) {
                        TodoStrip(todos = sessionTodos)
                    }
                }

                // v5: Thanh hàng đợi tin nhắn (Queue Strip 2.0) nằm phía trên ô nhập
                if (queueState.items.isNotEmpty() || queueState.paused) {
                    CenteredColumnBox(maxWidth = ChatColumnMax + ComposerOuterPadding * 2) {
                        QueueStrip(
                            queueState = queueState,
                            sessionState = sessionState,
                            queueModeEnabled = queueModeEnabled,
                            busy = queueBusy,
                            onToggleQueueMode = { queueModeEnabled = it },
                            onTogglePause = onToggleQueuePause,
                            onReorder = onReorderQueue,
                            onRemoveItem = onRemoveQueueItem,
                            onRunNow = onRunQueueItemNow,
                            onClearAll = onClearQueue,
                            editingItemId = editingQueueItemId,
                            sessionId = activeSessionId,
                            onRemoveItemInSession = onRemoveQueueItemInSession,
                            onEditItemInComposer = { qItem ->
                                editingQueueItemId = qItem.id
                                draftText = qItem.text
                                // Khôi phục tệp đính kèm của mục hàng đợi vào Composer để không bị rơi khi sửa.
                                pendingAttachments.clear()
                                qItem.attachments.forEachIndexed { idx, path ->
                                    pendingAttachments.add(
                                        PendingAttachment(
                                            localId = "qedit-${qItem.id}-$idx",
                                            name = path.substringAfterLast('/').ifEmpty { "Tệp" },
                                            mime = "",
                                            size = 0L,
                                            dataBase64 = "",
                                            thumbnail = AttachmentThumbnailCache.get(path),
                                            uploadedPath = path,
                                        ),
                                    )
                                }
                            },
                        )
                    }
                }

                // Banner báo đang sửa một mục hàng đợi trong ô nhập
                if (editingQueueItem != null && editingQueueItemIndex != null) {
                    CenteredColumnBox(maxWidth = ChatColumnMax + ComposerOuterPadding * 2) {
                        QueueEditBanner(
                            itemIndex = editingQueueItemIndex,
                            attachmentCount = pendingAttachments.size,
                            onCancel = {
                                editingQueueItemId = null
                                draftText = ""
                                pendingAttachments.clear()
                                recentImageAttachmentIds.clear()
                            },
                        )
                    }
                }

                val isEditingQueue = editingQueueItem != null
                // Chống lỗi HTTP 409: codex / agy / opencode không nhận POST /messages khi đang chạy,
                // và mọi agent đều từ chối khi stopping / compacting → tự động chuyển sang Xếp hàng.
                val autoQueueWhenBusy = when (sessionState) {
                    "stopping", "compacting" -> true
                    "running" -> activeSessionAgentId.lowercase() != "claude"
                    else -> false
                }
                val effectiveQueueMode = queueModeEnabled || isEditingQueue || autoQueueWhenBusy

                MessageComposerBar(
                    text = draftText,
                    onTextChange = {
                        draftText = it
                        if (it.isEmpty() && pendingAttachments.isEmpty()) {
                            dismissedTriggerSignature = null
                            editingQueueItemId = null
                        }
                    },
                    sessionState = sessionState,
                    activeAgentId = activeSessionAgentId,
                    popupKeyState = popupKeys,
                    onStop = if (sessionState == "running" || sessionState == "stopping") onStopSession else null,
                    onEditLast = lastUserMessage?.let { last -> { editResendTarget = last } },
                    onToggleQueuePause = { onToggleQueuePause(!queueState.paused) },
                    hasAttachments = pendingAttachments.isNotEmpty(),
                    uploadingAttachments = pendingAttachments.any { it.uploading },
                    attachmentMenuExpanded = showAttachmentPickerMenu,
                    queueModeEnabled = effectiveQueueMode,
                    autoQueueActive = autoQueueWhenBusy && !queueModeEnabled && !isEditingQueue,
                    queuedCount = queueState.items.size,
                    onToggleQueueMode = { queueModeEnabled = !queueModeEnabled },
                    onToggleAttachmentMenu = { showAttachmentPickerMenu = !showAttachmentPickerMenu },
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
                            recentImageAttachmentIds.clear()
                            showAttachmentPickerMenu = false
                            if (effectiveQueueMode) {
                                onEnqueueMessage(clean, snapshotAttachments)
                            } else {
                                onSendMessage(clean, snapshotAttachments)
                            }
                            commitQueueEdits()
                        }
                    },
                    onEnqueue = {
                        val clean = draftText.trim()
                        if ((clean.isNotEmpty() || pendingAttachments.isNotEmpty()) && pendingAttachments.none { it.uploading }) {
                            val snapshotAttachments = pendingAttachments.toList()
                            draftText = ""
                            pendingAttachments.clear()
                            recentImageAttachmentIds.clear()
                            showAttachmentPickerMenu = false
                            onEnqueueMessage(clean, snapshotAttachments)
                            commitQueueEdits()
                        }
                    },
                    contextUsage = sessionContextUsage,
                    autoCompactThresholdPercent = sessionAutoCompactThresholdPercent,
                    contextPopoverExpanded = showContextPopover,
                    onOpenContextPopover = { showContextPopover = true },
                    onDismissContextPopover = { showContextPopover = false },
                    onCompactNow = onCompactActiveSession,
                    canCompact = !activeSessionId.isNullOrEmpty(),
                    onOpenAutoCompactSettings = onOpenAgentsPage,
                    sessionChangesChip = {
                        SessionChangesCompactChip(
                            timeline = timeline,
                            onOpenSheet = { showSessionChangesDialog = true },
                        )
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
                        onCreateSession = { cwd, ag, model, onResult ->
                            // Ngăn kéo đóng khi đã tạo xong; lỗi thì giữ để hộp Phiên mới báo lỗi
                            onCreateSession(cwd, ag, model) { err ->
                                if (err == null) showDrawer = false
                                onResult(err)
                            }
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
                        searchContentError = searchContentError,
                        onOpenAgentsPage = {
                            showDrawer = false
                            onOpenAgentsPage()
                        },
                    )
                    VDivider()
                }
            }
        }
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

    if (editResendTarget != null) {
        val target = editResendTarget!!
        EditAndResendMessageDialog(
            initialText = target.text,
            onSendEdited = { edited -> resendUserMessage(target, edited) },
            onMoveToComposer = { edited ->
                insertIntoDraft(edited)
            },
            onDismiss = { editResendTarget = null },
        )
    }

    if (showQuickRename) {
        val target = activeSessionSummary
        TextPromptDialog(
            title = "Đổi tên phiên",
            subtitle = "${target.cwd} · #${target.id.take(6)}",
            initialValue = target.title,
            placeholder = "Tên phiên",
            confirmLabel = "Lưu",
            onConfirm = { newTitle ->
                showQuickRename = false
                onRenameSession(target, newTitle)
            },
            onDismiss = { showQuickRename = false },
        )
    }
    if (showQuickDelete) {
        val target = activeSessionSummary
        ConfirmActionDialog(
            title = "Xoá phiên này?",
            message = "Phiên \"${target.title}\" sẽ bị dừng nếu đang chạy, và lịch sử của phiên bị xoá khỏi Turbo Android.",
            confirmLabel = "Xoá phiên",
            isDanger = true,
            onConfirm = {
                showQuickDelete = false
                onDeleteSession(target)
            },
            onDismiss = { showQuickDelete = false },
        )
    }

    if (showSessionChangesDialog) {
        SessionChangesDialog(
            timeline = timeline,
            sessionId = activeSessionId.orEmpty(),
            sessionCwd = activeSessionCwd.ifEmpty { selectedProjectPath },
            daemonUrl = daemonUrl,
            daemonToken = daemonToken,
            onChangeReverted = onChangeReverted,
            onOpenFileInExplorer = onOpenFileInExplorer,
            onDismiss = { showSessionChangesDialog = false },
        )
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
    modelDropdown: @Composable () -> Unit = {},
    onSelectSessionPermissionMode: (String?) -> Unit,
    sessionMenuOpen: Boolean,
    onOpenSessionMenu: () -> Unit,
    onDismissSessionMenu: () -> Unit,
    sessionMenuContent: @Composable ColumnScope.() -> Unit,
    onOpenSchedules: () -> Unit = {},
    onOpenSettings: () -> Unit,
    onOpenCommandPalette: () -> Unit = {},
    screenCardOpen: Boolean = false,
    onToggleScreenCard: () -> Unit = {},
    runningSubagents: List<RunningSubagentEntry> = emptyList(),
    onJumpToSubagentRow: (Int) -> Unit = {},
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
    val shortModelChipLabel = remember(activeSessionAgentId, activeSessionModel, agentDetails) {
        val detail = agentDetails.firstOrNull { it.id.equals(activeSessionAgentId, ignoreCase = true) }
            ?: DaemonApi.defaultAgentDetails.firstOrNull { it.id.equals(activeSessionAgentId, ignoreCase = true) }
        val effectiveModelId = activeSessionModel.trim().ifEmpty { detail?.defaultModel.orEmpty() }
        val matchedOpt = detail?.modelOptions?.firstOrNull { it.id.equals(effectiveModelId, ignoreCase = true) }
        if (effectiveModelId.isNotEmpty()) {
            modelDisplay(activeSessionAgentId, effectiveModelId, matchedOpt?.label).name
        } else {
            activeVis.shortBadge
        }
    }
    var showFullTitleInfo by remember { mutableStateOf(false) }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .height(58.dp)
            .background(ObsidianBg),
    ) {
        val isCompactHeader = maxWidth < 860.dp
        val isNarrowHeader = maxWidth < 720.dp
        val itemGap = if (isNarrowHeader) 4.dp else if (isCompactHeader) 6.dp else 8.dp
        val actionSize = 44.dp
        val connBadge = when {
            sseConnected -> null
            sseReconnecting -> StatusAmber to "Đang nối lại"
            healthOk -> null
            else -> DangerRed to "Chưa nối"
        }
        val modelPickerMaxWidth = when {
            isNarrowHeader -> {
                val rightFixed = actionSize * 5 +
                    (if (runningSubagents.isNotEmpty()) 52.dp else 0.dp) +
                    (if (connBadge != null) 80.dp else 0.dp)
                val reservedForTitle = 120.dp
                (maxWidth - 16.dp - actionSize - itemGap * 2 - rightFixed - reservedForTitle)
                    .coerceIn(76.dp, 140.dp)
            }
            isCompactHeader -> 215.dp
            else -> 265.dp
        }

        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = if (isCompactHeader) 8.dp else 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HeaderSidebarToggleButton(
                isPanelVisible = isPanelVisible,
                onToggle = onToggleSidePanel,
            )
            Spacer(Modifier.width(itemGap))

            // Tên phiên và thư mục làm việc; khi phiên đang chạy, dòng dưới báo trạng thái (luôn có chỗ hiển thị).
            Column(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 44.dp)
                    .clip(RoundedCornerShape(Radius.md))
                    .clickable { showFullTitleInfo = true }
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = activeSessionTitle,
                    color = TextPrimary,
                    fontSize = TextSize.title,
                    lineHeight = 23.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val statusText = when (sessionState) {
                    "compacting" -> sessionStatusDetail.ifEmpty { "Đang thu gọn ngữ cảnh…" }
                    "running" -> sessionStatusDetail.ifEmpty { "Đang chạy…" }
                    "stopping" -> sessionStatusDetail.ifEmpty { "Đang dừng…" }
                    "error" -> sessionStatusDetail.ifEmpty { "Lượt chạy gặp lỗi" }
                    else -> ""
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    when (sessionState) {
                        "compacting" -> {
                            SpinningRing(color = StatusAmber, size = 10.dp, stroke = 1.5.dp)
                            Spacer(Modifier.width(6.dp))
                        }
                        "running" -> {
                            // Cùng kiểu vòng quay với bảng bên để hai nơi báo cùng một trạng thái.
                            SpinningRing(color = activeVis.tint, size = 10.dp, stroke = 1.5.dp)
                            Spacer(Modifier.width(6.dp))
                        }
                        "error" -> {
                            StatusDot(DangerRed, size = 6.dp)
                            Spacer(Modifier.width(6.dp))
                        }
                    }
                    val shortCwd = activeSessionCwd.replaceFirst(Regex("^/home/[^/]+"), "~")
                    Text(
                        text = statusText.ifEmpty { shortCwd },
                        color = TextMuted,
                        fontSize = TextSize.caption,
                        lineHeight = 16.sp,
                        fontFamily = if (statusText.isEmpty()) MonoFont else AppFont,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // Kết nối: chỉ báo khi mất kết nối hoặc đang nối lại
            if (connBadge != null) {
                Spacer(Modifier.width(itemGap))
                Box(
                    modifier = Modifier
                        .height(44.dp)
                        .clip(RoundedCornerShape(Radius.sm))
                        .clickable(
                            role = Role.Button,
                            onClickLabel = "Mở cài đặt kết nối",
                            onClick = onOpenSettings,
                        )
                        .padding(horizontal = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Badge(text = connBadge.second, color = connBadge.first)
                }
            }

            // Chip "N agent phụ đang chạy" cạnh chip model (màn hẹp chỉ hiện số; chỉ hiện khi N > 0)
            if (runningSubagents.isNotEmpty()) {
                Spacer(Modifier.width(itemGap))
                RunningSubagentsChip(
                    entries = runningSubagents,
                    onJumpToRow = onJumpToSubagentRow,
                    compact = isNarrowHeader,
                )
            }

            Spacer(Modifier.width(itemGap))

            // Agent · Model · Effort (màn hẹp chỉ hiện tên model, bỏ mức suy nghĩ)
            // Bộ chọn thả xuống neo vào nút này (cùng một Box)
            Box {
                PickerButton(
                    label = if (isNarrowHeader) shortModelChipLabel else chipLabel,
                    onClick = onOpenModelEffortPicker,
                    dot = activeVis.tint,
                    maxWidth = modelPickerMaxWidth,
                    pill = true,
                )
                modelDropdown()
            }

            // Chế độ quyền: màn hẹp chỉ hiện biểu tượng + contentDescription (vùng chạm ≥44dp)
            if (isNarrowHeader) {
                CompactPermissionModeButton(
                    sessionPermissionMode = activeSessionPermissionMode,
                    defaultPermissionMode = defaultPermissionMode,
                    onSelectPermissionMode = onSelectSessionPermissionMode,
                )
            } else {
                ChatPermissionModeChip(
                    sessionPermissionMode = activeSessionPermissionMode,
                    defaultPermissionMode = defaultPermissionMode,
                    onSelectPermissionMode = onSelectSessionPermissionMode,
                )
                Spacer(Modifier.width(itemGap))
            }

            // Dọn TopBar thoáng: Màn hình thiết bị & Lịch chạy nằm gọn trong menu ⋮; giữ Tìm kiếm + ⋮.
            AppIconButton(icon = Ic.SEARCH, onClick = onOpenCommandPalette, size = actionSize, contentDescription = "Tìm lệnh, tệp, phiên")
            // Menu phiên (Màn hình thiết bị, Lịch chạy, Độ rộng đọc, Thu gọn, Đổi tên, Ghim, Xoá) neo vào nút ⋮
            Box {
                AppIconButton(icon = Ic.MORE_VERT, onClick = onOpenSessionMenu, size = actionSize, contentDescription = "Tuỳ chọn phiên")
                AppMenu(expanded = sessionMenuOpen, onDismiss = onDismissSessionMenu, content = sessionMenuContent)
            }
        }
    }

    if (showFullTitleInfo) {
        val effectivePermSpec = permissionModeSpecFor(activeSessionPermissionMode ?: defaultPermissionMode)
        AppDialog(
            title = "Thông tin phiên",
            onDismiss = { showFullTitleInfo = false },
            maxWidth = 520.dp,
            actions = {
                AppButton(
                    label = "Đóng",
                    onClick = { showFullTitleInfo = false },
                    kind = ButtonKind.Ghost,
                )
            },
        ) {
            SessionInfoField(label = "Tiêu đề", value = activeSessionTitle)
            Spacer(Modifier.height(12.dp))
            SessionInfoField(label = "Thư mục làm việc", value = activeSessionCwd, mono = true)
            Spacer(Modifier.height(12.dp))
            SessionInfoField(label = "Agent", value = chipLabel)
            Spacer(Modifier.height(12.dp))
            SessionInfoField(label = "Chế độ quyền", value = effectivePermSpec.label)
        }
    }
}

@Composable
private fun CompactPermissionModeButton(
    sessionPermissionMode: String?,
    defaultPermissionMode: String,
    onSelectPermissionMode: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    var showMenu by rememberSaveable { mutableStateOf(false) }
    var pendingBypass by remember { mutableStateOf(false) }
    val effectiveModeId = sessionPermissionMode?.takeIf { it.isNotBlank() } ?: defaultPermissionMode.ifBlank { "auto" }
    val spec = permissionModeSpecFor(effectiveModeId)

    AppIconButton(
        icon = spec.icon,
        onClick = { showMenu = true },
        modifier = modifier,
        tint = if (spec.isBypass) DangerRed else TextSecondary,
        size = 44.dp,
        iconSize = 18.dp,
        contentDescription = "Chế độ quyền: ${spec.label}",
    )

    if (showMenu) {
        PermissionModeMenuDialog(
            sessionOverrideMode = sessionPermissionMode?.takeIf { it.isNotBlank() },
            defaultMode = defaultPermissionMode.ifBlank { "auto" },
            onSelectMode = { chosen ->
                showMenu = false
                if (chosen == "bypass") pendingBypass = true else onSelectPermissionMode(chosen)
            },
            onDismiss = { showMenu = false },
        )
    }
    if (pendingBypass) {
        BypassConfirmDialog(
            onConfirm = { pendingBypass = false; onSelectPermissionMode("bypass") },
            onDismiss = { pendingBypass = false },
        )
    }
}

@Composable
private fun SessionInfoField(label: String, value: String, mono: Boolean = false) {
    Column {
        Text(
            text = label,
            color = TextMuted,
            fontSize = TextSize.caption,
            lineHeight = 16.sp,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = value,
            color = TextPrimary,
            fontSize = TextSize.body,
            lineHeight = 20.sp,
            fontFamily = if (mono) MonoFont else AppFont,
        )
    }
}

@Composable
private fun AgentLoginHintBanner(
    agent: AgentInfo,
    isForNextSession: Boolean,
    onOpenAgentsPage: () -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StatusDot(StatusAmber, size = 7.dp)
            Spacer(Modifier.width(10.dp))
            Text(
                text = if (isForNextSession) {
                    "${agent.name} chưa đăng nhập · dùng cho phiên tiếp theo"
                } else {
                    "${agent.name} chưa đăng nhập"
                },
                color = TextSecondary,
                fontSize = TextSize.body,
                lineHeight = 18.sp,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            AppButton(
                label = "Đăng nhập",
                onClick = onOpenAgentsPage,
                compact = true,
            )
        }
        HDivider()
    }
}

private val DEMO_PROMPT_ICONS = listOf(Ic.TREE, Ic.PLAY, Ic.GIT_COMMIT)

@Composable
private fun EmptyChatCockpit(
    agentId: String,
    agentName: String,
    onQuickPrompt: (String) -> Unit,
) {
    val vis = agentVisualFor(agentId)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 28.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Pill nhận diện agent gọn gàng (không lặp chữ thừa)
        Row(
            modifier = Modifier
                .clip(CircleShape)
                .background(CardSurface)
                .border(1.dp, Hairline, CircleShape)
                .padding(horizontal = 14.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            StatusDot(vis.tint, size = 8.dp)
            Text(
                text = agentName,
                color = TextPrimary,
                fontSize = TextSize.body,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
        }

        Spacer(Modifier.height(14.dp))

        Text(
            text = "Bắt đầu việc gì hôm nay?",
            color = TextPrimary,
            fontSize = TextSize.display,
            lineHeight = 32.sp,
            fontWeight = FontWeight.SemiBold,
        )

        Spacer(Modifier.height(22.dp))

        Column(
            modifier = Modifier
                .widthIn(max = 560.dp)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            DEMO_PROMPTS.forEachIndexed { index, prompt ->
                val shape = RoundedCornerShape(Radius.md)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clip(shape)
                        .background(CardSurface)
                        .border(1.dp, Hairline, shape)
                        .clickable { onQuickPrompt(prompt) }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LineIcon(
                        d = DEMO_PROMPT_ICONS.getOrElse(index) { Ic.TERMINAL },
                        color = TextSecondary,
                        size = 16.dp,
                        stroke = 1.7.dp,
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = prompt,
                        color = TextPrimary,
                        fontSize = TextSize.body,
                        lineHeight = 20.sp,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    LineIcon(
                        d = Ic.CHEVRON_RIGHT,
                        color = TextMuted,
                        size = 14.dp,
                        stroke = 1.7.dp,
                    )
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
    showAssistantHeader: Boolean,
    onEditAndResend: (TimelineItem.UserMessage) -> Unit,
    onResend: (TimelineItem.UserMessage) -> Unit,
    onResendLast: (() -> Unit)? = null,
    onChangeReverted: (changeId: String) -> Unit = {},
    onOpenFileInExplorer: (filePath: String) -> Unit = {},
    onQuestionAnswered: (questionId: String, answerSummary: String) -> Unit = { _, _ -> },
    onPlanDecided: (planId: String, decision: String, mode: String?) -> Unit = { _, _, _ -> },
) {
    when (item) {
        is TimelineItem.UserMessage -> UserBubble(
            item = item,
            daemonUrl = daemonUrl,
            daemonToken = daemonToken,
            sessionCwd = sessionCwd,
            isLastUserMessage = isLastUserMessage,
            onEditAndResend = { onEditAndResend(item) },
            onResend = { onResend(item) },
            onOpenFileInExplorer = onOpenFileInExplorer,
        )
        is TimelineItem.AssistantMessage -> AssistantBubble(
            item = item,
            activeAgentId = activeAgentId,
            showHeader = showAssistantHeader,
            onOpenFile = { ref -> onOpenFileInExplorer(resolveFileRef(ref, sessionCwd)) },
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
        // Một dòng kết lượt; thống kê chi tiết nằm ở tab Thống kê.
        is TimelineItem.TurnResult -> TurnDoneFooter(item)
        is TimelineItem.CompactedNotice -> CompactedContextDividerRow(item)
        is TimelineItem.ErrorNotice -> ErrorNoticeRow(item, onResendLast = onResendLast)
        is TimelineItem.AgentQuestion -> AgentQuestionCard(
            item = item,
            sessionId = activeSessionId,
            daemonUrl = daemonUrl,
            daemonToken = daemonToken,
            onAnswered = onQuestionAnswered,
        )
        is TimelineItem.PlanProposal -> PlanProposalCard(
            item = item,
            sessionId = activeSessionId,
            daemonUrl = daemonUrl,
            daemonToken = daemonToken,
            onDecided = onPlanDecided,
            onOpenFile = { ref -> onOpenFileInExplorer(resolveFileRef(ref, sessionCwd)) },
        )
        is TimelineItem.SubagentTask -> SubagentCard(
            item = item,
            onOpenFile = { ref -> onOpenFileInExplorer(resolveFileRef(ref, sessionCwd)) },
        )
    }
}

/** "Xong · 2 phút 13 giây · 12,3K tok · $0.04" dưới câu trả lời: báo rõ lượt đã kết thúc. */
@Composable
private fun TurnDoneFooter(item: TimelineItem.TurnResult) {
    val seconds = item.durationMs / 1000L
    val ioTokens = item.inputTokens.toLong() + item.outputTokens.toLong()
    val totalTokens = if (ioTokens > 0L) ioTokens else item.contextTokens.toLong()
    val cost = item.costUsd ?: 0.0
    val summary = buildList {
        if (seconds > 0L) add(formatDuration(seconds * 1000L))
        if (totalTokens > 0L) add("${formatTokenCount(totalTokens)} tok")
        if (cost > 0.0) {
            val formattedCost = if (cost < 0.01) {
                String.format(Locale.US, "$%.4f", cost)
            } else {
                String.format(Locale.US, "$%.2f", cost)
            }
            add(formattedCost)
        }
    }.ifEmpty { listOf("Xong") }.joinToString(" · ")
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 4.dp, top = 2.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LineIcon(d = Ic.CHECK, color = TextMuted, size = 12.dp, stroke = 1.8.dp)
        Spacer(Modifier.width(6.dp))
        Text(
            text = summary,
            color = TextMuted,
            fontSize = TextSize.caption,
            lineHeight = 16.sp,
            style = AppTextStyle.copy(fontFeatureSettings = "tnum"),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Chấm màu nhịp thở mượt khi agent đang suy nghĩ hoặc đang stream câu trả lời. */
@Composable
private fun PulsingStatusDot(color: Color, size: Dp = 7.dp) {
    val transition = rememberInfiniteTransition(label = "agent-pulse")
    val alpha by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 850),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "agent-pulse-alpha",
    )
    StatusDot(color = color.copy(alpha = alpha), size = size)
}

/**
 * Hàng cuối danh sách khi agent đang chạy mà chưa có chữ hay bước công cụ mới:
 * pill trạng thái tinh tế với chấm agent nhịp thở, vòng quay, "Đang suy nghĩ…", và thời gian chờ.
 */
@Composable
private fun ThinkingRow(agentId: String, sinceMillis: Long) {
    val vis = agentVisualFor(agentId)
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(sinceMillis) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1000L)
        }
    }
    val elapsedSec = ((now - sinceMillis) / 1000L).coerceAtLeast(0L)
    Row(
        modifier = Modifier
            .padding(start = 4.dp, top = 4.dp, bottom = 4.dp)
            .clip(CircleShape)
            .background(CardSurface)
            .border(1.dp, Hairline, CircleShape)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PulsingStatusDot(vis.tint, size = 7.dp)
        Spacer(Modifier.width(8.dp))
        SpinningRing(color = TextMuted, size = 12.dp, stroke = 1.6.dp)
        Spacer(Modifier.width(8.dp))
        Text(
            text = if (elapsedSec >= 5L) "Đang suy nghĩ… ${formatDuration(elapsedSec * 1000L)}" else "Đang suy nghĩ…",
            color = TextSecondary,
            fontSize = TextSize.caption,
            fontWeight = FontWeight.Medium,
            style = AppTextStyle.copy(fontFeatureSettings = "tnum"),
            maxLines = 1,
        )
    }
}

/**
 * Nút "Xuống cuối" chỉ hiện khi người dùng thật sự rời đáy (hơn ~80dp), để không nháy theo từng
 * token khi danh sách đang bám đáy. Đọc trạng thái cuộn trong composable nhỏ này để khỏi dựng lại
 * cả màn. Trong lúc rời đáy mà có thêm hàng mới thì đổi nhãn thành "Có nội dung mới".
 */
@Composable
private fun JumpToBottomButton(
    listState: LazyListState,
    rowCount: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val awayThresholdPx = with(LocalDensity.current) { 80.dp.toPx() }
    val showJump by remember(listState) {
        derivedStateOf {
            val li = listState.layoutInfo
            val last = li.visibleItemsInfo.lastOrNull()
            last != null && (
                last.index < li.totalItemsCount - 1 ||
                    last.offset + last.size - li.viewportEndOffset > awayThresholdPx
                )
        }
    }
    val latestRowCount by rememberUpdatedState(rowCount)
    var rowCountWhenLeft by remember { mutableStateOf(rowCount) }
    LaunchedEffect(showJump) {
        if (showJump) rowCountWhenLeft = latestRowCount
    }
    if (showJump) {
        AppButton(
            label = if (rowCount > rowCountWhenLeft) "Có nội dung mới" else "Xuống cuối",
            onClick = onClick,
            kind = ButtonKind.Tonal,
            compact = true,
            icon = Ic.ARROW_DOWN,
            modifier = modifier,
        )
    }
}

@Composable
private fun UserBubble(
    item: TimelineItem.UserMessage,
    daemonUrl: String,
    daemonToken: String,
    sessionCwd: String,
    isLastUserMessage: Boolean,
    onEditAndResend: () -> Unit,
    onResend: () -> Unit,
    onOpenFileInExplorer: (String) -> Unit,
) {
    val effectiveAttachments = remember(item.attachments, item.text) {
        item.attachments.ifEmpty { extractFallbackAttachmentsFromText(item.text) }
    }

    val bubbleShape = RoundedCornerShape(
        topStart = 18.dp,
        topEnd = 18.dp,
        bottomStart = 18.dp,
        bottomEnd = 6.dp,
    )

    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val userMax = maxWidth * 0.82f
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.End,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = userMax)
                    .clip(bubbleShape)
                    .background(ElevatedSurface)
                    .border(1.dp, Hairline.copy(alpha = 0.7f), bubbleShape)
                    .padding(horizontal = 16.dp, vertical = 11.dp),
            ) {
                if (effectiveAttachments.isNotEmpty()) {
                    SentMessageAttachmentsRow(
                        attachments = effectiveAttachments,
                        daemonUrl = daemonUrl,
                        daemonToken = daemonToken,
                        sessionCwd = sessionCwd,
                        onOpenFileInExplorer = onOpenFileInExplorer,
                    )
                    if (item.text.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                    }
                }
                if (item.text.isNotBlank()) {
                    // Nhấn giữ trên chữ để bôi đen và chép trực tiếp, không cần mở hộp thoại.
                    SelectionContainer {
                        Text(
                            text = item.text,
                            color = TextPrimary,
                            fontSize = TextSize.reading,
                            lineHeight = 24.sp,
                        )
                    }
                }
            }
            if (item.text.isNotBlank() || isLastUserMessage) {
                Row(
                    modifier = Modifier.padding(top = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    if (item.text.isNotBlank()) {
                        CopyMessageButton(text = item.text, iconOnly = true)
                    }
                    if (isLastUserMessage) {
                        AppIconButton(
                            icon = Ic.EDIT,
                            onClick = onEditAndResend,
                            tint = TextMuted,
                            size = 36.dp,
                            iconSize = 15.dp,
                            contentDescription = "Sửa & gửi lại",
                        )
                        AppIconButton(
                            icon = Ic.REFRESH,
                            onClick = onResend,
                            tint = TextMuted,
                            size = 36.dp,
                            iconSize = 15.dp,
                            contentDescription = "Gửi lại",
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AssistantBubble(
    item: TimelineItem.AssistantMessage,
    activeAgentId: String,
    showHeader: Boolean,
    onOpenFile: (String) -> Unit,
) {
    val vis = agentVisualFor(activeAgentId)
    // Hàng rộng tới 960dp (ChatWideMax): chữ và tiêu đề ở cột đọc căn giữa, chỉ khối mã/bảng rộng tràn ra.
    val proseColumn = Modifier.widthIn(max = AssistantProseMax).fillMaxWidth()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 4.dp, top = 2.dp, bottom = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Tên agent chỉ ở đoạn đầu của lượt; các đoạn sau (giữa các bước công cụ) chỉ còn nút chép.
        if (showHeader) {
            Row(proseColumn, verticalAlignment = Alignment.CenterVertically) {
                if (item.partial) {
                    PulsingStatusDot(vis.tint, size = 7.dp)
                } else {
                    StatusDot(vis.tint, size = 6.dp)
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    text = vis.displayName,
                    color = TextMuted,
                    fontSize = TextSize.caption,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (item.text.isNotBlank()) {
                    CopyMessageButton(text = item.text, iconOnly = true)
                }
            }
            Spacer(Modifier.height(4.dp))
        }
        if (item.partial) {
            // Đang chảy: chữ đổi theo từng token nên tắt chọn chữ (vùng chọn sẽ nhảy); bật lại khi xong.
            // Phần đã ổn định (trước đoạn trống cuối) giữ nguyên chuỗi nên không phải phân tích lại.
            val (stable, tail) = remember(item.text) { splitStreamingMarkdown(item.text) }
            DisableSelection {
                Column(Modifier.fillMaxWidth()) {
                    if (stable.isNotEmpty()) {
                        MarkdownText(
                            markdown = stable,
                            textColor = TextPrimary,
                            fontSize = TextSize.reading,
                            onOpenFile = onOpenFile,
                            modifier = Modifier.fillMaxWidth(),
                            proseMaxWidth = AssistantProseMax,
                        )
                        Spacer(Modifier.height(12.dp))
                    }
                    MarkdownText(
                        markdown = tail,
                        textColor = TextPrimary,
                        fontSize = TextSize.reading,
                        onOpenFile = onOpenFile,
                        modifier = Modifier.fillMaxWidth(),
                        proseMaxWidth = AssistantProseMax,
                    )
                }
            }
        } else {
            // Nhấn giữ trên chữ để bôi đen và chép trực tiếp ngay trong khung chat.
            SelectionContainer {
                MarkdownText(
                    markdown = item.text,
                    textColor = TextPrimary,
                    fontSize = TextSize.reading,
                    onOpenFile = onOpenFile,
                    modifier = Modifier.fillMaxWidth(),
                    proseMaxWidth = AssistantProseMax,
                )
            }
        }
    }
}

/** Dưới ngưỡng này phân tích cả tin mỗi token vẫn rẻ, không cần tách. */
private const val STREAM_SPLIT_MIN_CHARS = 1500

/**
 * Tách câu trả lời đang chảy thành phần đã ổn định (tới đoạn trống cuối cùng nằm ngoài khối mã)
 * và phần đuôi đang được viết. Phần đầu chỉ đổi khi xong một đoạn, nên mỗi token chỉ phải phân
 * tích lại phần đuôi.
 */
private fun splitStreamingMarkdown(text: String): Pair<String, String> {
    if (text.length < STREAM_SPLIT_MIN_CHARS) return "" to text
    var inFence = false
    var splitAt = -1
    var lineStart = 0
    var prevBlank = false
    while (lineStart < text.length) {
        val nl = text.indexOf('\n', lineStart)
        val lineEnd = if (nl < 0) text.length else nl
        val line = text.substring(lineStart, lineEnd).trim()
        val blank = line.isEmpty()
        // Dòng có chữ, không thụt lề (không phải phần tiếp của mục danh sách), ngay sau một dòng
        // trống ngoài khối mã: điểm tách an toàn.
        if (!blank && prevBlank && !inFence && !text[lineStart].isWhitespace()) splitAt = lineStart
        if (line.startsWith("```") || line.startsWith("~~~")) inFence = !inFence
        prevBlank = blank && !inFence
        if (nl < 0) break
        lineStart = nl + 1
    }
    if (splitAt <= 0) return "" to text
    return text.substring(0, splitAt).trimEnd() to text.substring(splitAt)
}

/**
 * Đường dẫn tuyệt đối cho một tham chiếu tệp trong câu trả lời: `~/` theo thư mục nhà của
 * phiên (suy từ cwd `/home/<user>/…`), đường dẫn tương đối theo cwd của phiên.
 */
private fun resolveFileRef(ref: String, cwd: String): String {
    val home = Regex("""^/home/[^/]+""").find(cwd)?.value ?: "/home/thanh"
    val base = cwd.trimEnd('/').ifEmpty { home }
    val joined = when {
        ref.startsWith("/") -> ref
        ref == "~" -> home
        ref.startsWith("~/") -> home + ref.substring(1)
        else -> "$base/$ref"
    }
    // Chuẩn hoá "." và ".." để tab Tệp nhận đúng một đường dẫn.
    val parts = ArrayList<String>()
    for (seg in joined.split('/')) {
        when (seg) {
            "", "." -> Unit
            ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.lastIndex)
            else -> parts.add(seg)
        }
    }
    return "/" + parts.joinToString("/")
}

/**
 * Nút chép nhanh cả tin nhắn: chạm một lần là chép, đổi thành dấu tích trong giây lát.
 * `iconOnly` dùng ở dòng đầu tin nhắn agent; dạng có chữ nằm dưới bong bóng người dùng.
 */
@Composable
private fun CopyMessageButton(text: String, iconOnly: Boolean = false) {
    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1600L)
            copied = false
        }
    }
    val onCopy = {
        copyTextToClipboard(context, text)
        copied = true
    }
    if (iconOnly) {
        AppIconButton(
            icon = if (copied) Ic.CHECK else Ic.COPY,
            onClick = onCopy,
            tint = if (copied) StatusGreen else TextMuted,
            size = 36.dp,
            iconSize = 15.dp,
            contentDescription = if (copied) "Đã chép" else "Chép tin nhắn",
        )
    } else {
        AppButton(
            label = if (copied) "Đã chép" else "Chép",
            onClick = onCopy,
            kind = ButtonKind.Ghost,
            compact = true,
            icon = if (copied) Ic.CHECK else Ic.COPY,
        )
    }
}

// ───────────────────────────── Bước công cụ: dạng một dòng, gộp nhóm ─────────────────────────────

/** Một hàng của LazyColumn: mục thường, hoặc một nhóm các bước công cụ liền nhau. */
sealed class TimelineDisplayRow {
    abstract val key: String

    data class Single(val item: TimelineItem) : TimelineDisplayRow() {
        override val key: String get() = item.id
    }

    data class ToolGroup(val steps: List<TimelineItem.ToolStep>) : TimelineDisplayRow() {
        // Khoá theo bước đầu tiên để trạng thái mở/đóng giữ nguyên khi nhóm dài thêm.
        override val key: String get() = "toolgroup-" + steps.first().id
    }
}

/** Gộp các bước công cụ đứng liền nhau thành một nhóm; TurnResult là dòng "Xong · …" kết lượt. */
fun buildTimelineDisplayRows(timeline: List<TimelineItem>): List<TimelineDisplayRow> {
    val rows = ArrayList<TimelineDisplayRow>(timeline.size)
    var run: ArrayList<TimelineItem.ToolStep>? = null
    for (item in timeline) {
        when (item) {
            is TimelineItem.ToolStep -> {
                val current = run ?: ArrayList<TimelineItem.ToolStep>().also { run = it }
                current.add(item)
            }
            else -> {
                run?.let { rows.add(TimelineDisplayRow.ToolGroup(it)) }
                run = null
                rows.add(TimelineDisplayRow.Single(item))
            }
        }
    }
    run?.let { rows.add(TimelineDisplayRow.ToolGroup(it)) }
    return rows
}

/** Số bước tối đa hiện ra khi nhóm đang thu gọn mà vẫn còn bước đang chạy. */
private const val TOOL_GROUP_COLLAPSE_FROM = 4

@Composable
private fun ToolStepGroup(steps: List<TimelineItem.ToolStep>) {
    // Nhóm ngắn: hiện thẳng từng dòng, không cần tiêu đề.
    if (steps.size < TOOL_GROUP_COLLAPSE_FROM) {
        Column(Modifier.fillMaxWidth()) {
            steps.forEach { step -> key(step.id) { ToolStepRow(step) } }
        }
        return
    }

    var expanded by rememberSaveable(steps.first().id) { mutableStateOf(false) }
    val running = steps.lastOrNull { !it.isDone }
    val errorCount = steps.count { it.isDone && !it.ok }
    val cardShape = RoundedCornerShape(Radius.md)
    val borderColor = if (running != null) ClaudeAmber.copy(alpha = 0.45f) else Hairline
    val lineColor = Hairline

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp)
            .clip(cardShape)
            .background(CardSurface)
            .border(1.dp, borderColor, cardShape)
            .padding(vertical = 2.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 40.dp)
                .clickable { expanded = !expanded }
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LineIcon(
                d = if (expanded) Ic.CHEVRON_DOWN else Ic.CHEVRON_RIGHT,
                color = TextMuted,
                size = 14.dp,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = "${steps.size} thao tác",
                color = TextPrimary,
                fontSize = TextSize.body,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = toolGroupBreakdown(steps),
                color = TextMuted,
                fontSize = TextSize.caption,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (errorCount > 0) {
                Spacer(Modifier.width(8.dp))
                Badge(text = "$errorCount lỗi", color = DangerRed)
            }
            if (running != null) {
                Spacer(Modifier.width(8.dp))
                SpinningRing(color = ClaudeAmber, size = 13.dp, stroke = 1.6.dp)
            } else if (errorCount == 0) {
                Spacer(Modifier.width(8.dp))
                LineIcon(d = Ic.CHECK, color = StatusGreen, size = 13.dp, stroke = 2.dp)
            }
        }

        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(animationSpec = tween(160)) + fadeIn(animationSpec = tween(140)),
            exit = shrinkVertically(animationSpec = tween(140)) + fadeOut(animationSpec = tween(120)),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 18.dp, end = 6.dp, bottom = 6.dp)
                    .drawBehind {
                        drawLine(
                            color = lineColor,
                            start = Offset(0f, 4.dp.toPx()),
                            end = Offset(0f, size.height - 4.dp.toPx()),
                            strokeWidth = 1.5.dp.toPx(),
                        )
                    }
                    .padding(start = 10.dp),
            ) {
                steps.forEach { step -> key(step.id) { ToolStepRow(step) } }
            }
        }
        if (!expanded && running != null) {
            // Đang thu gọn: chỉ để lại dòng của bước đang chạy kèm vạch timeline dọc.
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 18.dp, end = 6.dp, bottom = 6.dp)
                    .drawBehind {
                        drawLine(
                            color = lineColor,
                            start = Offset(0f, 4.dp.toPx()),
                            end = Offset(0f, size.height - 4.dp.toPx()),
                            strokeWidth = 1.5.dp.toPx(),
                        )
                    }
                    .padding(start = 10.dp),
            ) {
                key(running.id) { ToolStepRow(running) }
            }
        }
    }
}

/** Hai loại thao tác nhiều nhất trong nhóm, ví dụ "Lệnh bash ×3 · Chạm ×2". */
private fun toolGroupBreakdown(steps: List<TimelineItem.ToolStep>): String {
    val counts = LinkedHashMap<String, Int>()
    for (step in steps) {
        val badge = toolVisualFor(step.tool).badge.lowercase(Locale.ROOT).replaceFirstChar { it.titlecase(Locale.ROOT) }
        counts[badge] = (counts[badge] ?: 0) + 1
    }
    return counts.entries
        .sortedByDescending { it.value }
        .take(2)
        .joinToString(" · ") { (badge, n) -> if (n > 1) "$badge ×$n" else badge }
}

/** Các công cụ mà phần sau dấu hai chấm của mô tả là một lệnh shell. */
private val SHELL_TOOLS = setOf("Bash", "root_shell")

/** Mô tả một bước công cụ; với lệnh shell thì phần lệnh dùng phông đơn cách. */
private fun toolStepLabel(item: TimelineItem.ToolStep): AnnotatedString {
    val short = item.tool.removePrefix("mcp__android__")
    // Ưu tiên mô tả mà agent ghi kèm lệnh (trường "description"), dễ đọc hơn câu lệnh thô.
    val input = try {
        org.json.JSONObject(item.inputFormatted)
    } catch (_: Exception) {
        null
    }
    val description = input?.optString("description").orEmpty().trim()
    if (description.isNotEmpty()) return AnnotatedString(description)
    // Lệnh root không có mô tả: hiện nguyên lệnh (chữ đơn cách), dài thì xuống dòng.
    val command = input?.optString("command").orEmpty().trim()
    if (short in SHELL_TOOLS && command.isNotEmpty()) {
        return buildAnnotatedString {
            append(if (short == "root_shell") "Lệnh root: " else "Lệnh: ")
            withStyle(SpanStyle(fontFamily = MonoFont)) { append(command) }
        }
    }
    val summary = item.summary.ifEmpty { short }
    val split = summary.indexOf(": ")
    if (short !in SHELL_TOOLS || split < 0) return AnnotatedString(summary)
    return buildAnnotatedString {
        append(summary.substring(0, split + 2))
        withStyle(SpanStyle(fontFamily = MonoFont)) {
            append(summary.substring(split + 2))
        }
    }
}

@Composable
internal fun ToolStepRow(item: TimelineItem.ToolStep) {
    var expanded by rememberSaveable(item.id) { mutableStateOf(false) }
    val vis = remember(item.tool) { toolVisualFor(item.tool) }
    val label = remember(item.tool, item.summary, item.inputFormatted) { toolStepLabel(item) }
    // Bước lỗi: dòng đầu của thông báo lỗi hiện ngay dưới mô tả, không cần mở ra.
    val errorFirstLine = remember(item.isDone, item.ok, item.resultText) {
        if (item.isDone && !item.ok) {
            parseToolResultForDisplay(item.resultText).body.lineSequence()
                .map { it.trim() }
                .firstOrNull { it.isNotEmpty() }
                .orEmpty()
        } else {
            ""
        }
    }

    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 36.dp)
                .clip(RoundedCornerShape(Radius.md))
                .clickable { expanded = !expanded }
                .padding(horizontal = 6.dp, vertical = 8.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Box(Modifier.padding(top = 2.dp)) {
                LineIcon(d = vis.icon, color = TextMuted, size = 14.dp, stroke = 1.6.dp)
            }
            Spacer(Modifier.width(8.dp))
            // Hiện đầy đủ, dài thì xuống dòng. Lệnh thô (không có mô tả) giới hạn vài dòng;
            // bản đầy đủ nằm trong phần mở rộng.
            Column(Modifier.weight(1f)) {
                Text(
                    text = label,
                    color = TextSecondary,
                    fontSize = TextSize.body,
                    lineHeight = 19.sp,
                    maxLines = if (expanded) Int.MAX_VALUE else 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (errorFirstLine.isNotEmpty()) {
                    Text(
                        text = errorFirstLine,
                        color = TextSecondary,
                        fontSize = TextSize.caption,
                        lineHeight = 16.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (item.isDone && item.hasImage) {
                Spacer(Modifier.width(8.dp))
                Badge(text = "Ảnh")
            }
            Spacer(Modifier.width(8.dp))
            // Dấu mở/đóng cho thấy dòng này chạm được để xem tham số và kết quả.
            Box(Modifier.padding(top = 3.dp)) {
                LineIcon(
                    d = if (expanded) Ic.CHEVRON_DOWN else Ic.CHEVRON_RIGHT,
                    color = TextMuted,
                    size = 12.dp,
                    stroke = 1.8.dp,
                )
            }
            Spacer(Modifier.width(8.dp))
            when {
                !item.isDone -> {
                    ToolStepElapsed(item)
                    Box(Modifier.padding(top = 3.dp)) {
                        SpinningRing(color = ClaudeAmber, size = 12.dp, stroke = 1.6.dp)
                    }
                }
                item.ok -> Box(Modifier.padding(top = 3.dp)) {
                    LineIcon(d = Ic.CHECK, color = StatusGreen, size = 13.dp, stroke = 2.dp)
                }
                else -> Badge(text = "Lỗi", color = DangerRed)
            }
        }

        if (expanded) {
            // Chi tiết thụt vào thẳng hàng với phần mô tả, không bọc thêm thẻ.
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 28.dp, end = 6.dp, top = 2.dp, bottom = 8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "Tham số",
                        color = TextMuted,
                        fontSize = TextSize.caption,
                        fontWeight = FontWeight.Medium,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = item.tool.removePrefix("mcp__android__"),
                        color = TextMuted,
                        fontSize = TextSize.caption,
                        fontFamily = MonoFont,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    CopyMessageButton(text = item.inputFormatted.ifEmpty { "{}" })
                }
                Spacer(Modifier.height(4.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .surfaceCard(radius = Radius.md, bg = CodeSurface)
                        .padding(10.dp),
                ) {
                    SelectionContainer {
                        Text(
                            text = item.inputFormatted.ifEmpty { "{}" },
                            color = TextSecondary,
                            fontSize = TextSize.caption,
                            lineHeight = 17.sp,
                            fontFamily = MonoFont,
                        )
                    }
                }

                if (item.isDone && item.resultText.isNotEmpty()) {
                    val result = remember(item.resultText) { parseToolResultForDisplay(item.resultText) }
                    var showAll by rememberSaveable(item.id) { mutableStateOf(false) }
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = if (item.ok) "Kết quả" else "Lỗi",
                            color = TextMuted,
                            fontSize = TextSize.caption,
                            fontWeight = FontWeight.Medium,
                        )
                        if (result.exitCode != null) {
                            Spacer(Modifier.width(8.dp))
                            Badge(
                                text = "exit ${result.exitCode}",
                                color = if (result.exitCode == 0) StatusGreen else DangerRed,
                                mono = true,
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        if (result.body.isNotEmpty()) {
                            CopyMessageButton(text = result.body)
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .surfaceCard(
                                radius = Radius.md,
                                bg = CodeSurface,
                                borderColor = if (item.ok) Hairline else DangerRed.copy(alpha = 0.4f),
                            )
                            .padding(10.dp),
                    ) {
                        SelectionContainer {
                            Text(
                                text = result.body.ifEmpty { result.emptyNote },
                                color = if (result.body.isEmpty()) TextMuted else TextSecondary,
                                fontSize = TextSize.caption,
                                lineHeight = 17.sp,
                                fontFamily = if (result.body.isEmpty()) AppFont else MonoFont,
                                maxLines = if (showAll) Int.MAX_VALUE else TOOL_RESULT_PREVIEW_LINES,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (result.truncated || result.lineCount > TOOL_RESULT_PREVIEW_LINES) {
                        Spacer(Modifier.height(2.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (result.lineCount > TOOL_RESULT_PREVIEW_LINES) {
                                AppButton(
                                    label = if (showAll) "Thu gọn" else "Hiện tất cả ${result.lineCount} dòng",
                                    onClick = { showAll = !showAll },
                                    kind = ButtonKind.Ghost,
                                    compact = true,
                                )
                                Spacer(Modifier.width(8.dp))
                            }
                            if (result.truncated) {
                                Text(
                                    text = "Daemon chỉ gửi ${item.resultText.length} ký tự đầu của kết quả",
                                    color = TextMuted,
                                    fontSize = TextSize.caption,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Bước đang chạy quá 3 giây: hiện số giây đã chạy để lệnh dài không trông như bị treo. */
@Composable
private fun ToolStepElapsed(item: TimelineItem.ToolStep) {
    val startedAt = remember(item.id) {
        val fromTs = parseIsoMillis(item.ts)
        val now = System.currentTimeMillis()
        // Giờ của daemon lệch hoặc không đọc được: tính từ lúc dòng này hiện ra.
        if (fromTs == null || fromTs > now || now - fromTs > 6L * 3600_000L) now else fromTs
    }
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(item.id) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1000L)
        }
    }
    val sec = ((now - startedAt) / 1000L).coerceAtLeast(0L)
    if (sec >= 3L) {
        Text(
            text = formatDuration(sec * 1000L),
            color = TextMuted,
            fontSize = TextSize.caption,
            lineHeight = 16.sp,
            style = AppTextStyle.copy(fontFeatureSettings = "tnum"),
            maxLines = 1,
            modifier = Modifier.padding(top = 1.dp),
        )
        Spacer(Modifier.width(6.dp))
    }
}

/** Số dòng kết quả hiện ra trước khi phải bấm "Hiện tất cả". */
private const val TOOL_RESULT_PREVIEW_LINES = 14

/** Ngưỡng cắt hiện tại của daemon (adapters: text.slice(0, N)); dài đúng bằng ngưỡng nghĩa là đã bị cắt. */
private val DAEMON_RESULT_LIMITS = setOf(500, 8000)

data class ToolResultDisplay(
    val body: String,
    val exitCode: Int?,
    val truncated: Boolean,
    val emptyNote: String,
) {
    val lineCount: Int = if (body.isEmpty()) 0 else body.count { it == '\n' } + 1
}

/**
 * root_shell trả về "Đã chạy lệnh root (<lệnh>) [exit=N]:\n<đầu ra>": phần lệnh đã có ở mục tham số,
 * nên chỉ giữ mã thoát và đầu ra. Các công cụ khác giữ nguyên văn bản.
 */
fun parseToolResultForDisplay(raw: String): ToolResultDisplay {
    val truncated = raw.length in DAEMON_RESULT_LIMITS
    val prefix = "Đã chạy lệnh root ("
    if (!raw.startsWith(prefix)) {
        return ToolResultDisplay(raw.trim('\n'), null, truncated, "(không có đầu ra)")
    }
    val marker = ") [exit="
    val at = raw.lastIndexOf(marker)
    if (at < 0) {
        // Lệnh dài hơn ngưỡng cắt: daemon chỉ gửi lại chính câu lệnh, không còn đầu ra.
        return ToolResultDisplay(
            body = "",
            exitCode = null,
            truncated = truncated,
            emptyNote = "Lệnh quá dài nên phần kết quả daemon gửi về chỉ còn lại chính câu lệnh, không có đầu ra.",
        )
    }
    val afterMarker = raw.substring(at + marker.length)
    val close = afterMarker.indexOf(']')
    val exitCode = if (close > 0) afterMarker.substring(0, close).trim().toIntOrNull() else null
    val body = if (close >= 0) afterMarker.substring(close + 1).removePrefix(":").trim('\n') else ""
    return ToolResultDisplay(body, exitCode, truncated, "(lệnh không in ra gì)")
}

@Composable
private fun ApprovalNoticeRow(item: TimelineItem.ApprovalNotice) {
    val allowed = item.decision == "allow"
    val byPolicy = item.by == "policy"
    val label = when {
        allowed && byPolicy -> "Tự động cho phép"
        allowed -> "Đã cho phép"
        byPolicy -> "Tự động từ chối"
        else -> "Đã từ chối"
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 32.dp)
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LineIcon(
            d = if (allowed) Ic.CHECK else Ic.CLOSE,
            color = if (allowed) StatusGreen else DangerRed,
            size = 14.dp,
            stroke = 2.dp,
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = label,
            color = TextSecondary,
            fontSize = TextSize.body,
            maxLines = 1,
        )
        if (item.summary.isNotEmpty()) {
            Text(
                text = " · ${item.summary}",
                color = TextMuted,
                fontSize = TextSize.body,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun ErrorNoticeRow(item: TimelineItem.ErrorNotice, onResendLast: (() -> Unit)? = null) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .surfaceCard(
                radius = Radius.md,
                bg = CardSurface,
                borderColor = DangerRed.copy(alpha = 0.45f),
            )
            .padding(start = 14.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LineIcon(Ic.SHIELD_ALERT, DangerRed, size = 18.dp)
        Spacer(Modifier.width(10.dp))
        // Lỗi hay chứa đường dẫn hoặc lệnh: cho bôi đen để chép.
        SelectionContainer(Modifier.weight(1f).padding(vertical = 4.dp)) {
            Text(
                text = item.message,
                color = TextPrimary,
                fontSize = TextSize.body,
                lineHeight = 20.sp,
            )
        }
        if (onResendLast != null) {
            Spacer(Modifier.width(8.dp))
            AppButton(
                label = "Gửi lại",
                onClick = onResendLast,
                kind = ButtonKind.Ghost,
                compact = true,
                icon = Ic.REFRESH,
            )
        }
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
    // Thu nhỏ: không nổi gì trên nội dung; mở lại bằng nút điện thoại ở thanh trên.
    if (minimized) return

    val landscapeShot = bitmap != null && bitmap.width > bitmap.height
    val panelShape = RoundedCornerShape(Radius.lg)
    Column(
        modifier = modifier
            .width(if (landscapeShot) 260.dp else 132.dp)
            .clip(panelShape)
            .background(PanelBg)
            .border(1.dp, Hairline, panelShape)
            .padding(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Màn hình",
                color = TextSecondary,
                fontSize = TextSize.caption,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 2.dp),
            )
            AppIconButton(
                icon = Ic.REFRESH,
                onClick = onRefresh,
                tint = TextMuted,
                size = 36.dp,
                iconSize = 14.dp,
                contentDescription = "Chụp lại màn hình",
            )
            AppIconButton(
                icon = Ic.CLOSE,
                onClick = onToggleMinimize,
                tint = TextMuted,
                size = 36.dp,
                iconSize = 14.dp,
                contentDescription = "Ẩn màn hình thiết bị",
            )
        }

        Spacer(Modifier.height(2.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(if (landscapeShot) 152.dp else 168.dp)
                .surfaceCard(radius = Radius.md, bg = CodeSurface)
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
                        fontSize = TextSize.caption,
                    )
                }
            }

            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(5.dp)
                    .size(22.dp)
                    .clip(RoundedCornerShape(Radius.sm))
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
                fontSize = TextSize.caption,
                style = AppTextStyle.copy(fontFeatureSettings = "tnum"),
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
        }
    }
}

/** Nút dừng nổi trên nội dung nên cần nền đặc; nút `Danger` thường có nền trong suốt. */
@Composable
private fun FloatingStopButton(
    stopping: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val bg = DangerRed
    val fg = onColorFor(bg)
    Row(
        modifier = modifier
            .height(44.dp)
            .clip(RoundedCornerShape(Radius.md))
            .background(bg)
            .clickable(enabled = !stopping, onClick = onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (stopping) {
            SpinningRing(color = fg, size = 14.dp, stroke = 1.8.dp)
        } else {
            LineIcon(Ic.STOP, fg, size = 14.dp, fill = true)
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = if (stopping) "Đang dừng…" else "Dừng",
            color = fg,
            fontSize = TextSize.body,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageComposerBar(
    text: String,
    onTextChange: (String) -> Unit,
    sessionState: String,
    activeAgentId: String,
    popupKeyState: ComposerPopupKeyState? = null,
    /** Esc khi agent đang chạy (bàn phím rời). */
    onStop: (() -> Unit)? = null,
    /** ↑ trên ô nhập trống: sửa và gửi lại tin cuối (bàn phím rời). */
    onEditLast: (() -> Unit)? = null,
    /** Ctrl+Shift+P: tạm dừng / tiếp tục hàng đợi. */
    onToggleQueuePause: (() -> Unit)? = null,
    hasAttachments: Boolean = false,
    uploadingAttachments: Boolean = false,
    attachmentMenuExpanded: Boolean = false,
    queueModeEnabled: Boolean = false,
    autoQueueActive: Boolean = false,
    queuedCount: Int = 0,
    onToggleQueueMode: () -> Unit = {},
    onToggleAttachmentMenu: () -> Unit = {},
    onInsertAtSymbol: () -> Unit = {},
    onInsertSlashSymbol: () -> Unit = {},
    onSend: () -> Unit,
    onEnqueue: () -> Unit = onSend,
    contextUsage: SessionContextUsage? = null,
    autoCompactThresholdPercent: Int? = null,
    contextPopoverExpanded: Boolean = false,
    onOpenContextPopover: () -> Unit = {},
    onDismissContextPopover: () -> Unit = {},
    onCompactNow: () -> Unit = {},
    canCompact: Boolean = false,
    onOpenAutoCompactSettings: (() -> Unit)? = null,
    sessionChangesChip: @Composable () -> Unit = {},
) {
    val canSend = (text.trim().isNotEmpty() || hasAttachments) && !uploadingAttachments
    val isRunning = sessionState == "running" || sessionState == "stopping"
    val isStopping = sessionState == "stopping"
    val agentVis = agentVisualFor(activeAgentId)
    val configuration = LocalConfiguration.current
    val hasHardwareKeyboard = configuration.keyboard == Configuration.KEYBOARD_QWERTY &&
        configuration.hardKeyboardHidden == Configuration.HARDKEYBOARDHIDDEN_NO
    var composerFocused by remember { mutableStateOf(false) }
    val composerBorderColor by animateColorAsState(
        targetValue = if (composerFocused) ClaudeAmber else Hairline,
        animationSpec = tween(160),
        label = "composer-border",
    )
    val composerShape = RoundedCornerShape(20.dp)

    // Floating Elevated Composer kiểu Claude Desktop / Antigravity
    CenteredColumnBox(maxWidth = ChatColumnMax + ComposerOuterPadding * 2) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp)
                .clip(composerShape)
                .background(CardSurface)
                .border(1.dp, composerBorderColor, composerShape),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 6.dp)
                    // Prompt dài vẫn đọc lại được trước khi gửi; quá mức này thì cuộn bên trong.
                    .heightIn(min = 24.dp, max = 240.dp),
                contentAlignment = Alignment.TopStart,
            ) {
                if (text.isEmpty()) {
                    val placeholder = when {
                        autoQueueActive -> "Đang chạy — gõ để xếp hàng…"
                        queueModeEnabled -> "Thêm vào hàng đợi…"
                        sessionState == "running" -> "Nhắn tiếp…"
                        else -> "Nhắn cho ${agentVis.shortBadge}…"
                    }
                    Text(
                        text = placeholder,
                        color = TextMuted,
                        fontSize = TextSize.reading,
                        lineHeight = 24.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = text,
                    onValueChange = onTextChange,
                    textStyle = AppTextStyle.copy(
                        color = TextPrimary,
                        fontSize = TextSize.reading,
                        lineHeight = 24.sp,
                    ),
                    cursorBrush = SolidColor(ClaudeAmber),
                    // Phím Enter (bàn phím ảo lẫn bàn phím rời) xuống dòng; gửi bằng nút gửi.
                    // Bàn phím rời: Ctrl+Enter để gửi nhanh.
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences,
                        imeAction = ImeAction.None,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged { composerFocused = it.isFocused }
                        .onPreviewKeyEvent { ev ->
                            // Popup @ / / đang mở thì nó nhận phím trước (↑ ↓ Enter Tab Esc).
                            if (popupKeyState?.handleKeyEvent(ev) == true) return@onPreviewKeyEvent true
                            if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                            val plain = !ev.isCtrlPressed && !ev.isShiftPressed && !ev.isAltPressed && !ev.isMetaPressed
                            when {
                                ev.key == Key.Enter && ev.isAltPressed -> {
                                    if (canSend) onEnqueue()
                                    true
                                }
                                ev.key == Key.Enter && ev.isCtrlPressed -> {
                                    if (canSend) onSend()
                                    true
                                }
                                ev.key == Key.P && ev.isCtrlPressed && ev.isShiftPressed && onToggleQueuePause != null -> {
                                    onToggleQueuePause()
                                    true
                                }
                                ev.key == Key.Escape && plain && onStop != null -> {
                                    onStop()
                                    true
                                }
                                ev.key == Key.DirectionUp && plain && text.isEmpty() && onEditLast != null -> {
                                    onEditLast()
                                    true
                                }
                                else -> false
                            }
                        },
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 8.dp, end = 10.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Nút kẹp giấy mở menu chọn ảnh / tệp / camera (bỏ nút Camera trùng lặp)
                AppIconButton(
                    icon = Ic.PAPERCLIP,
                    onClick = onToggleAttachmentMenu,
                    selected = attachmentMenuExpanded || hasAttachments,
                    contentDescription = "Đính kèm",
                )
                // Chèn nhanh @ (tệp) và / (lệnh; chỉ khi ô nhập còn trống)
                AppIconButton(icon = Ic.AT_SIGN, onClick = onInsertAtSymbol, contentDescription = "Nhắc tới tệp")
                AppIconButton(
                    icon = Ic.SLASH,
                    onClick = onInsertSlashSymbol,
                    enabled = text.isEmpty(),
                    contentDescription = "Lệnh",
                )

                Spacer(Modifier.weight(1f))

                // Chip gọn số tệp đã sửa trong phiên (chạm mở /diff)
                sessionChangesChip()
                Spacer(Modifier.width(4.dp))

                // Đồng hồ ngữ cảnh 20dp + popover chi tiết (ẩn khi chưa có số liệu)
                ComposerContextMeter(
                    usage = contextUsage,
                    autoCompactThresholdPercent = autoCompactThresholdPercent,
                    popoverExpanded = contextPopoverExpanded,
                    onOpenPopover = onOpenContextPopover,
                    onDismissPopover = onDismissContextPopover,
                    onCompactNow = onCompactNow,
                    canCompact = canCompact,
                    compacting = sessionState == "compacting",
                    onOpenAutoCompactSettings = onOpenAutoCompactSettings,
                )
                if (contextUsage != null) {
                    Spacer(Modifier.width(4.dp))
                }

                // Nút chế độ Xếp hàng: chỉ hiện icon gọn khi trống/tắt; hiện số khi có mục hoặc đang bật.
                if (queuedCount > 0 || queueModeEnabled) {
                    AppButton(
                        label = if (queuedCount > 0) "$queuedCount" else "Xếp hàng",
                        onClick = onToggleQueueMode,
                        kind = if (queueModeEnabled) ButtonKind.Tonal else ButtonKind.Ghost,
                        compact = true,
                        icon = Ic.SORT,
                    )
                } else {
                    AppIconButton(
                        icon = Ic.SORT,
                        onClick = onToggleQueueMode,
                        tint = TextMuted,
                        contentDescription = "Chế độ xếp hàng",
                    )
                }

                Spacer(Modifier.width(8.dp))

                // Khi agent đang chạy và người dùng đang soạn tiếp: hiện nút Dừng tròn gọn cạnh nút Gửi.
                if (isRunning && onStop != null && canSend) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(DangerRed.copy(alpha = 0.16f))
                            .border(1.dp, DangerRed.copy(alpha = 0.55f), CircleShape)
                            .clickable(enabled = !isStopping, role = Role.Button, onClick = onStop)
                            .semantics { contentDescription = if (isStopping) "Đang dừng" else "Dừng" },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (isStopping) {
                            SpinningRing(color = DangerRed, size = 16.dp, stroke = 2.dp)
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(12.dp)
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(DangerRed),
                            )
                        }
                    }
                    Spacer(Modifier.width(6.dp))
                }

                // Nút hành động chính hình tròn:
                // - Đang chạy & ô trống → nút Dừng (Claude / Antigravity style)
                // - Còn lại → nút Gửi / Xếp hàng (chạm = gửi, nhấn giữ = xếp hàng)
                if (isRunning && onStop != null && !canSend) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .background(DangerRed)
                            .clickable(enabled = !isStopping, role = Role.Button, onClick = onStop)
                            .semantics { contentDescription = if (isStopping) "Đang dừng" else "Dừng" },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (isStopping) {
                            SpinningRing(color = onColorFor(DangerRed), size = 18.dp, stroke = 2.dp)
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(13.dp)
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(onColorFor(DangerRed)),
                            )
                        }
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .background(if (canSend) ClaudeAmber else ElevatedSurface)
                            .combinedClickable(
                                enabled = canSend,
                                role = Role.Button,
                                onClickLabel = if (queueModeEnabled) "Xếp hàng" else "Gửi",
                                onClick = onSend,
                                onLongClickLabel = "Xếp hàng",
                                onLongClick = onEnqueue,
                            )
                            .semantics {
                                contentDescription = when {
                                    uploadingAttachments -> "Đang tải tệp đính kèm"
                                    queueModeEnabled -> "Xếp hàng"
                                    else -> "Gửi"
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (uploadingAttachments) {
                            SpinningRing(color = TextMuted, size = 18.dp, stroke = 2.dp)
                        } else {
                            LineIcon(
                                d = if (queueModeEnabled) Ic.PLUS else Ic.SEND,
                                color = if (canSend) OnAccent else TextMuted,
                                size = 18.dp,
                                stroke = 2.dp,
                            )
                        }
                    }
                }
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
                .background(ObsidianBg),
        ) {
            ScreenTopBar(
                title = "Màn hình thiết bị",
                subtitle = if (updatedLabel.isNotEmpty()) "Cập nhật lúc $updatedLabel" else "",
                actions = {
                    AppButton(
                        label = "Tải lại",
                        onClick = onRefresh,
                        icon = Ic.REFRESH,
                        loading = loading,
                    )
                    Spacer(Modifier.width(4.dp))
                    AppIconButton(icon = Ic.CLOSE, onClick = onDismiss, contentDescription = "Đóng")
                },
            )

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, bottom = 16.dp)
                    .surfaceCard(radius = Radius.lg, bg = CodeSurface)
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
                        fontSize = TextSize.body,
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
    val isHighRisk = approval.risk.equals("high", ignoreCase = true)
    val riskColor = if (isHighRisk) DangerRed else StatusAmber
    val riskLabel = if (isHighRisk) "Rủi ro cao" else "Rủi ro trung bình"

    val effectiveModeId = approval.mode.trim().ifEmpty { fallbackMode.trim() }.ifEmpty { "auto" }.lowercase()
    val modeReasonText = when (effectiveModeId) {
        "auto" -> "Chế độ Tự động chỉ tự duyệt đọc/sửa tệp; lệnh bash hoặc thao tác có rủi ro vẫn hỏi xác nhận."
        "manual", "ask" -> "Chế độ Hỏi từng bước yêu cầu xác nhận trước mọi thao tác sửa tệp và chạy lệnh."
        "accept-edits" -> "Chế độ Tự sửa tệp tự động sửa tệp trong thư mục phiên; lệnh shell có tác dụng phụ vẫn hỏi xác nhận."
        "plan" -> "Chế độ Lập kế hoạch chỉ cho phép đọc/phân tích; mọi thao tác thực thi đều hỏi xác nhận."
        "bypass" -> "Yêu cầu này được gửi trước khi phiên chuyển sang chế độ Bỏ qua hỏi."
        else -> "Thao tác có rủi ro nên daemon yêu cầu bạn xác nhận trước khi thực thi."
    }
    var showBypassConfirm by remember { mutableStateOf(false) }
    // Vuốt xuống / chạm ra ngoài / Back: thu thành dải nhỏ để còn cuộn đọc lập luận của agent;
    // yêu cầu vẫn chờ, không bị huỷ. Cho phép / Từ chối chỉ có khi mở rộng.
    var collapsed by rememberSaveable(approval.approvalId) { mutableStateOf(false) }

    if (collapsed) {
        ApprovalPendingStrip(
            summary = approval.summary.ifBlank { approval.tool },
            totalPending = totalPending,
            riskColor = riskColor,
            onExpand = { collapsed = false },
        )
        return
    }

    // Tạo mới mỗi lần mở rộng để tấm lại trượt lên.
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = { collapsed = true },
        sheetState = sheetState,
        containerColor = PanelBg,
        scrimColor = Color.Black.copy(alpha = 0.72f),
        shape = RoundedCornerShape(topStart = Radius.lg, topEnd = Radius.lg),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "Agent xin phép chạy công cụ",
                    color = TextSecondary,
                    fontSize = TextSize.body,
                    modifier = Modifier.weight(1f),
                )
                if (totalPending > 1) {
                    Text(
                        text = "1 / $totalPending đang chờ",
                        color = TextMuted,
                        fontSize = TextSize.caption,
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            // Một thẻ duy nhất, viền theo mức rủi ro: việc được hỏi, lệnh đầy đủ, rồi hàng nút
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .surfaceCard(
                        radius = Radius.md,
                        bg = CardSurface,
                        borderColor = riskColor,
                    )
                    .padding(16.dp),
            ) {
                Row(verticalAlignment = Alignment.Top) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = approval.summary,
                            color = TextPrimary,
                            fontSize = TextSize.title,
                            lineHeight = 23.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = approval.tool,
                            color = TextMuted,
                            fontSize = TextSize.caption,
                            lineHeight = 16.sp,
                            fontFamily = MonoFont,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Badge(text = riskLabel, color = riskColor)
                }

                Spacer(Modifier.height(12.dp))

                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "Lệnh đầy đủ",
                        color = TextMuted,
                        fontSize = TextSize.caption,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f),
                    )
                    CopyMessageButton(text = approval.inputFormatted)
                }
                Spacer(Modifier.height(4.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 72.dp, max = 210.dp)
                        .surfaceCard(radius = Radius.md, bg = CodeSurface)
                        .verticalScroll(rememberScrollState())
                        .horizontalScroll(rememberScrollState())
                        .padding(12.dp),
                ) {
                    SelectionContainer {
                        Text(
                            text = approval.inputFormatted,
                            color = TextPrimary,
                            fontSize = TextSize.body,
                            lineHeight = 19.sp,
                            fontFamily = MonoFont,
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))

                // Vì sao bị hỏi ở chế độ quyền hiện tại
                Text(
                    text = modeReasonText,
                    color = TextMuted,
                    fontSize = TextSize.caption,
                    lineHeight = 17.sp,
                )

                Spacer(Modifier.height(16.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Chuyển nhanh sang Bỏ qua hỏi cho phiên này (có hộp xác nhận)
                    Box(Modifier.weight(1f)) {
                        if (effectiveModeId != "bypass") {
                            AppButton(
                                label = "Bỏ qua hỏi cho phiên này",
                                onClick = { showBypassConfirm = true },
                                kind = ButtonKind.Ghost,
                                compact = true,
                                icon = Ic.SHIELD_ALERT,
                                enabled = !submitting,
                            )
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    AppButton(
                        label = "Từ chối",
                        onClick = { onDecision("deny") },
                        kind = ButtonKind.Ghost,
                        enabled = !submitting,
                    )
                    Spacer(Modifier.width(8.dp))
                    AppButton(
                        label = "Cho phép",
                        onClick = { onDecision("allow") },
                        kind = ButtonKind.Primary,
                        icon = Ic.CHECK,
                        loading = submitting,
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


/** Dải "Agent đang chờ duyệt" nổi phía trên ô soạn tin khi tấm duyệt được thu lại. */
@Composable
private fun ApprovalPendingStrip(
    summary: String,
    totalPending: Int,
    riskColor: Color,
    onExpand: () -> Unit,
) {
    // Đặt ngay dưới TopBar để không bao giờ đè lên QueueStrip, tệp đính kèm hay Composer nhiều dòng ở đáy.
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Row(
            modifier = Modifier
                .padding(start = 16.dp, end = 16.dp, top = 66.dp)
                .widthIn(max = ChatColumnMax)
                .fillMaxWidth()
                .surfaceCard(radius = Radius.md, bg = PanelBg, borderColor = riskColor)
                .padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LineIcon(Ic.SHIELD_ALERT, riskColor, size = 16.dp)
            Spacer(Modifier.width(10.dp))
            Text(
                text = "Agent đang chờ duyệt · $summary",
                color = TextPrimary,
                fontSize = TextSize.body,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (totalPending > 1) {
                Spacer(Modifier.width(8.dp))
                Badge(text = "$totalPending yêu cầu")
            }
            Spacer(Modifier.width(8.dp))
            AppButton(
                label = "Xem",
                onClick = onExpand,
                kind = ButtonKind.Primary,
                compact = true,
            )
        }
    }
}

