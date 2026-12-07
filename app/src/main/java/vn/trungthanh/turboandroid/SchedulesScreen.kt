package vn.trungthanh.turboandroid

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Kiểu chữ cho ngày giờ và số: chữ số đều bề ngang. */
private val ScheduleTnum = AppTextStyle.copy(fontFeatureSettings = "tnum")

private val HoChiMinhZone: ZoneId = runCatching { ZoneId.of("Asia/Ho_Chi_Minh") }.getOrElse { ZoneId.systemDefault() }

/**
 * Thông báo sau thao tác. `scheduleId` != null thì hiện ngay dưới hàng lịch đó, còn lại ở đầu danh sách.
 * `retry` có thì kèm nút "Thử lại".
 */
private data class ScheduleNotice(
    val text: String,
    val kind: NoticeKind,
    val scheduleId: String? = null,
    val retry: (() -> Unit)? = null,
)

/**
 * Màn hình "Lịch chạy" (SPEC_V5 Mục 8), một mục của Trung tâm Cài đặt:
 * - Liệt kê các lịch hẹn giờ (ISO `at` hoặc `cron` 5 trường theo giờ Asia/Ho_Chi_Minh) thành các hàng phẳng.
 * - Tạo / Sửa lịch trong hộp biểu mẫu (lỗi hiện ngay trong hộp, dưới ô liên quan) với bộ chọn Ngày & Giờ
 *   và các mẫu nhanh: "Mỗi đêm 02:00" (`0 2 * * *`), "Khi hạn mức đặt lại" (giờ reset từ snapshot hạn mức
 *   + cổng `onlyIfLimitBelow`), "Mỗi sáng 08:00", "Sau 1 giờ".
 * - Bật / tắt (`enabled`), Chạy ngay (`POST /api/schedules/:id/run`), Xoá, kết quả lần chạy cuối kèm nút mở phiên.
 *
 * `onBackToChat` giữ trong chữ ký cho chỗ gọi cũ; điều hướng do hub cài đặt lo nên màn không có nút quay lại.
 */
@Composable
fun SchedulesScreen(
    daemonUrl: String,
    daemonToken: String,
    selectedProjectPath: String = "/home/thanh",
    selectedAgentId: String = "claude",
    activeSessionId: String? = null,
    sessions: List<SessionSummary> = emptyList(),
    projects: List<ProjectItem> = emptyList(),
    agentDetails: List<AgentDetail> = DaemonApi.defaultAgentDetails,
    onOpenSession: (sessionId: String) -> Unit = {},
    @Suppress("UNUSED_PARAMETER") onBackToChat: (() -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    val schedules = remember { mutableStateListOf<ScheduleItem>() }
    // Bắt đầu ở trạng thái đang tải để không nháy EmptyState trước lần tải đầu.
    var loading by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf<String?>(null) }
    val runningIds = remember { mutableStateListOf<String>() }
    val togglingIds = remember { mutableStateListOf<String>() }
    var notice by remember { mutableStateOf<ScheduleNotice?>(null) }

    // Hộp biểu mẫu và hộp xoá giữ qua xoay màn / đổi màn (chỉ lưu id, dữ liệu lấy lại từ danh sách).
    var showForm by rememberSaveable { mutableStateOf(false) }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmDeleteId by rememberSaveable { mutableStateOf<String?>(null) }

    // Lưu thông tin hạn mức & thời điểm reset mới nhất của từng agent (claude, codex) để phục vụ preset "Khi hạn mức reset"
    val agentLimitsMap = remember { mutableStateMapOf<String, List<UsageLimitBar>>() }

    fun loadSchedulesAndLimits() {
        loading = true
        loadError = null
        scope.launch {
            val schedRes = withContext(Dispatchers.IO) {
                DaemonApi.fetchSchedules(daemonUrl, daemonToken)
            }
            val usageRes = withContext(Dispatchers.IO) {
                DaemonApi.fetchUsage(daemonUrl, daemonToken, range = "today")
            }
            loading = false
            schedRes.onSuccess { list ->
                schedules.clear()
                schedules.addAll(list)
            }.onFailure { err ->
                loadError = "Không tải được danh sách lịch chạy: ${err.message}"
            }
            usageRes.onSuccess { usage ->
                usage.agents.forEach { card ->
                    if (card.limits.isNotEmpty()) {
                        agentLimitsMap[card.id.lowercase()] = card.limits
                    }
                }
            }
        }
    }

    LaunchedEffect(daemonUrl, daemonToken) {
        loadSchedulesAndLimits()
    }

    // Thông báo thành công tự ẩn sau 4 giây; lỗi ở lại tới khi đóng hoặc thử lại.
    LaunchedEffect(notice) {
        val shown = notice
        if (shown != null && shown.kind == NoticeKind.Success) {
            delay(4000)
            if (notice === shown) notice = null
        }
    }

    fun handleToggleEnabled(item: ScheduleItem, nextEnabled: Boolean) {
        if (item.id in togglingIds) return
        togglingIds.add(item.id)
        if (notice?.scheduleId == item.id) notice = null
        val idx = schedules.indexOfFirst { it.id == item.id }
        if (idx >= 0) {
            schedules[idx] = schedules[idx].copy(enabled = nextEnabled)
        }
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.updateSchedule(
                    baseUrl = daemonUrl,
                    token = daemonToken,
                    scheduleId = item.id,
                    enabled = nextEnabled,
                )
            }
            togglingIds.remove(item.id)
            res.onSuccess { updated ->
                val curIdx = schedules.indexOfFirst { it.id == item.id }
                if (curIdx >= 0) {
                    schedules[curIdx] = schedules[curIdx].copy(enabled = updated.enabled)
                }
            }.onFailure { err ->
                // Công tắc quay lại ngay, rồi tải lại để khớp với daemon.
                val curIdx = schedules.indexOfFirst { it.id == item.id }
                if (curIdx >= 0) {
                    schedules[curIdx] = schedules[curIdx].copy(enabled = !nextEnabled)
                }
                notice = ScheduleNotice(
                    text = if (nextEnabled) "Không bật được lịch: ${err.message}" else "Không tắt được lịch: ${err.message}",
                    kind = NoticeKind.Error,
                    scheduleId = item.id,
                    retry = { handleToggleEnabled(item, nextEnabled) },
                )
                loadSchedulesAndLimits()
            }
        }
    }

    fun handleRunNow(item: ScheduleItem) {
        if (item.id in runningIds) return
        runningIds.add(item.id)
        if (notice?.scheduleId == item.id) notice = null
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.runScheduleNow(daemonUrl, daemonToken, item.id)
            }
            runningIds.remove(item.id)
            res.onSuccess { runRes ->
                notice = ScheduleNotice(
                    text = buildString {
                        append("Đã chạy lịch")
                        if (runRes.message.isNotBlank()) append(" · ${runRes.message}")
                    },
                    kind = NoticeKind.Success,
                    scheduleId = item.id,
                )
                loadSchedulesAndLimits()
            }.onFailure { err ->
                notice = ScheduleNotice(
                    text = "Chạy lịch thất bại: ${err.message}",
                    kind = NoticeKind.Error,
                    scheduleId = item.id,
                    retry = { handleRunNow(item) },
                )
                loadSchedulesAndLimits()
            }
        }
    }

    fun handleDeleteConfirmed(item: ScheduleItem) {
        confirmDeleteId = null
        if (notice?.scheduleId == item.id) notice = null
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.deleteSchedule(daemonUrl, daemonToken, item.id)
            }
            res.onSuccess {
                schedules.removeAll { it.id == item.id }
                notice = ScheduleNotice(text = "Đã xoá lịch chạy", kind = NoticeKind.Success)
            }.onFailure { err ->
                notice = ScheduleNotice(
                    text = "Xoá lịch chạy thất bại: ${err.message}",
                    kind = NoticeKind.Error,
                    scheduleId = item.id,
                    retry = { handleDeleteConfirmed(item) },
                )
            }
        }
    }

    fun openCreateForm() {
        editingId = null
        showForm = true
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBg),
    ) {
        ScreenTopBar(
            title = "Lịch chạy",
            modifier = Modifier.padding(horizontal = 12.dp),
            subtitle = "Giờ Việt Nam (GMT+7)",
            actions = {
                // Ô cố định 44dp: vòng quay và nút làm mới cùng cỡ nên nút Primary không xê dịch.
                if (loading) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .semantics { contentDescription = "Đang tải lịch chạy" },
                        contentAlignment = Alignment.Center,
                    ) {
                        SpinningRing(color = TextSecondary, size = 16.dp, stroke = 1.8.dp)
                    }
                } else {
                    AppIconButton(
                        icon = Ic.REFRESH,
                        onClick = { loadSchedulesAndLimits() },
                        contentDescription = "Tải lại",
                    )
                }
                Spacer(Modifier.width(8.dp))
                AppButton(
                    label = "Tạo lịch",
                    onClick = { openCreateForm() },
                    kind = ButtonKind.Primary,
                    icon = Ic.PLUS,
                )
            },
        )
        HDivider()

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 20.dp),
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 760.dp)
                    .fillMaxWidth(),
            ) {
                val currentLoadError = loadError
                if (currentLoadError != null) {
                    InlineNotice(
                        text = currentLoadError,
                        kind = NoticeKind.Error,
                        onDismiss = { loadError = null },
                        onRetry = { loadSchedulesAndLimits() },
                    )
                    Spacer(Modifier.height(12.dp))
                }

                // Thông báo không gắn với hàng nào (hoặc hàng đã biến mất) hiện ở đầu danh sách.
                val topNotice = notice?.takeIf { n ->
                    n.scheduleId == null || schedules.none { it.id == n.scheduleId }
                }
                if (topNotice != null) {
                    ScheduleNoticeView(topNotice, onDismiss = { notice = null })
                    Spacer(Modifier.height(12.dp))
                }

                if (schedules.isEmpty()) {
                    if (!loading && currentLoadError == null) {
                        EmptyState(
                            title = "Tạo lịch chạy đầu tiên",
                            hint = "Agent tự chạy vào giờ đã hẹn hoặc khi hạn mức gói đặt lại.",
                            icon = Ic.CLOCK,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 48.dp),
                            action = {
                                AppButton(
                                    label = "Tạo lịch",
                                    onClick = { openCreateForm() },
                                    kind = ButtonKind.Tonal,
                                    icon = Ic.PLUS,
                                )
                            },
                        )
                    }
                } else {
                    schedules.forEachIndexed { index, item ->
                        key(item.id) {
                            if (index > 0) HDivider()
                            ScheduleRow(
                                item = item,
                                sessions = sessions,
                                isRunningNow = item.id in runningIds,
                                isToggling = item.id in togglingIds,
                                notice = notice?.takeIf { it.scheduleId == item.id },
                                onDismissNotice = { notice = null },
                                onToggleEnabled = { next -> handleToggleEnabled(item, next) },
                                onRunNow = { handleRunNow(item) },
                                onEdit = {
                                    editingId = item.id
                                    showForm = true
                                },
                                onDelete = { confirmDeleteId = item.id },
                                onOpenSession = onOpenSession,
                            )
                        }
                    }
                }
            }
        }
    }

    if (showForm) {
        val editing = editingId?.let { id -> schedules.firstOrNull { it.id == id } }
        // Sửa lịch sau khi xoay màn: chờ danh sách tải lại rồi mới dựng hộp (các ô vẫn giữ chữ đã nhập).
        if (editingId == null || editing != null) {
            ScheduleFormDialog(
                daemonUrl = daemonUrl,
                daemonToken = daemonToken,
                existing = editing,
                defaultProjectPath = selectedProjectPath,
                defaultAgentId = selectedAgentId,
                activeSessionId = activeSessionId,
                sessions = sessions,
                projects = projects,
                agentDetails = agentDetails,
                agentLimitsMap = agentLimitsMap,
                onSaved = { savedItem, isEdit ->
                    showForm = false
                    editingId = null
                    notice = ScheduleNotice(
                        text = if (isEdit) "Đã cập nhật lịch chạy" else "Đã tạo lịch chạy mới",
                        kind = NoticeKind.Success,
                        scheduleId = if (isEdit) savedItem.id else null,
                    )
                    loadSchedulesAndLimits()
                },
                onDismiss = {
                    showForm = false
                    editingId = null
                },
            )
        }
    }
    // Lịch đang sửa không còn trên daemon (bị xoá ở nơi khác): đóng hộp.
    LaunchedEffect(showForm, editingId, loading, schedules.size) {
        if (showForm && editingId != null && !loading && schedules.none { it.id == editingId }) {
            showForm = false
            editingId = null
        }
    }

    val deleteTarget = confirmDeleteId?.let { id -> schedules.firstOrNull { it.id == id } }
    if (deleteTarget != null) {
        ConfirmActionDialog(
            title = "Xoá lịch chạy?",
            message = "Lịch chạy \"${deleteTarget.text.take(80)}\" sẽ bị xoá khỏi daemon.",
            confirmLabel = "Xoá lịch",
            isDanger = true,
            onConfirm = { handleDeleteConfirmed(deleteTarget) },
            onDismiss = { confirmDeleteId = null },
        )
    }
}

@Composable
private fun ScheduleNoticeView(
    notice: ScheduleNotice,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val retry = notice.retry
    InlineNotice(
        text = notice.text,
        modifier = modifier,
        kind = notice.kind,
        onDismiss = if (notice.kind == NoticeKind.Error) onDismiss else null,
        onRetry = if (retry != null) {
            {
                onDismiss()
                retry()
            }
        } else {
            null
        },
    )
}

/** Một lịch chạy: hàng phẳng (không thẻ), ngăn với hàng khác bằng HDivider ở nơi gọi. */
@Composable
private fun ScheduleRow(
    item: ScheduleItem,
    sessions: List<SessionSummary>,
    isRunningNow: Boolean,
    isToggling: Boolean,
    notice: ScheduleNotice?,
    onDismissNotice: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onRunNow: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onOpenSession: (String) -> Unit,
) {
    val matchedSession = sessions.find { it.id == item.sessionId }
    val targetAgentId = item.newSession?.agent?.ifEmpty { matchedSession?.agent.orEmpty() }
        ?: matchedSession?.agent ?: "claude"
    val agentVisual = agentVisualFor(targetAgentId.ifEmpty { "claude" })

    var menuOpen by remember(item.id) { mutableStateOf(false) }
    val last = item.lastRun
    // Phiên của lần chạy cuối; lịch gửi vào phiên có sẵn thì chính là phiên đích.
    val lastSessionId = if (last != null) last.sessionId.ifEmpty { item.sessionId } else ""

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(top = 2.dp),
            ) {
                Text(
                    text = item.text,
                    color = if (item.enabled) TextPrimary else TextSecondary,
                    fontSize = TextSize.body,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))

                // Thời điểm chạy + điều kiện hạn mức
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val timing = buildAnnotatedString {
                        if (item.cron.isNotBlank()) {
                            append(describeCronVietnamese(item.cron))
                            append(" · ")
                            withStyle(SpanStyle(fontFamily = MonoFont)) { append(item.cron) }
                        } else if (item.at.isNotBlank()) {
                            val zoned = parseToHoChiMinhZoned(item.at)
                            append("Một lần · ")
                            append(if (zoned != null) formatRunAtVietnamese(zoned) else item.at)
                        }
                    }
                    Text(
                        text = timing,
                        color = TextSecondary,
                        fontSize = TextSize.caption,
                        lineHeight = 16.sp,
                        style = ScheduleTnum,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    val gate = item.onlyIfLimitBelow
                    if (gate != null) {
                        Spacer(Modifier.width(8.dp))
                        Badge(text = "Hạn mức ${agentVisualFor(gate.agent).shortBadge} < ${gate.percent}%")
                    }
                }
                Spacer(Modifier.height(4.dp))

                // Đích chạy: chấm + tên agent (không chỉ dựa vào màu), rồi phiên.
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StatusDot(agentVisual.tint, size = 7.dp)
                    Spacer(Modifier.width(8.dp))
                    val targetDesc = buildAnnotatedString {
                        append(agentVisual.shortBadge)
                        append(" · ")
                        if (item.sessionId.isNotBlank()) {
                            append("Phiên ")
                            if (matchedSession != null && matchedSession.title.isNotBlank()) {
                                append(matchedSession.title)
                            } else {
                                withStyle(SpanStyle(fontFamily = MonoFont)) { append("#${item.sessionId.take(8)}") }
                            }
                        } else {
                            val ns = item.newSession
                            append("Phiên mới tại ")
                            withStyle(SpanStyle(fontFamily = MonoFont)) { append(ns?.cwd?.ifBlank { null } ?: "/home/thanh") }
                            if (!ns?.model.isNullOrBlank()) {
                                append(" (")
                                append(modelDisplay(ns?.agent.orEmpty(), ns?.model.orEmpty()).name)
                                append(")")
                            }
                        }
                    }
                    Text(
                        text = targetDesc,
                        color = TextMuted,
                        fontSize = TextSize.caption,
                        lineHeight = 16.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
                Spacer(Modifier.height(6.dp))

                // Kết quả lần chạy gần nhất
                Row(
                    modifier = Modifier.heightIn(min = 36.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (last != null) {
                        val statusLower = last.status.lowercase()
                        val (statusColor, statusLabel) = when {
                            statusLower.contains("skip") -> StatusAmber to "Bỏ qua vì hạn mức cao"
                            statusLower in setOf("error", "failed", "fail") -> DangerRed to "Lỗi"
                            statusLower == "running" -> TextSecondary to "Đang chạy"
                            else -> StatusGreen to "Thành công"
                        }
                        Text(
                            text = "Lần chạy cuối",
                            color = TextMuted,
                            fontSize = TextSize.caption,
                            lineHeight = 16.sp,
                        )
                        Spacer(Modifier.width(8.dp))
                        Badge(text = statusLabel, color = statusColor)
                        if (last.ranAt.isNotBlank()) {
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = formatScheduleIsoVietnamese(last.ranAt),
                                color = TextMuted,
                                fontSize = TextSize.caption,
                                lineHeight = 16.sp,
                                style = ScheduleTnum,
                                maxLines = 1,
                            )
                        }
                        if (lastSessionId.isNotBlank()) {
                            Spacer(Modifier.width(4.dp))
                            AppButton(
                                label = "Mở phiên",
                                onClick = { onOpenSession(lastSessionId) },
                                kind = ButtonKind.Ghost,
                                compact = true,
                            )
                        }
                    } else {
                        Text(
                            text = "Chưa chạy lần nào",
                            color = TextMuted,
                            fontSize = TextSize.caption,
                            lineHeight = 16.sp,
                        )
                    }
                }
                if (last != null && last.summary.isNotBlank()) {
                    Text(
                        text = last.summary,
                        color = TextSecondary,
                        fontSize = TextSize.caption,
                        lineHeight = 17.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Spacer(Modifier.width(12.dp))

            // Chạy ngay, công tắc bật/tắt (hiệu lực ngay), menu ⋮
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppButton(
                    label = if (isRunningNow) "Đang chạy…" else "Chạy ngay",
                    onClick = onRunNow,
                    kind = ButtonKind.Ghost,
                    icon = Ic.PLAY,
                    compact = true,
                    loading = isRunningNow,
                )
                Spacer(Modifier.width(4.dp))
                AppSwitch(
                    checked = item.enabled,
                    onCheckedChange = onToggleEnabled,
                    enabled = !isToggling,
                    modifier = Modifier.semantics {
                        contentDescription = if (item.enabled) "Tắt lịch" else "Bật lịch"
                    },
                )
                Box {
                    AppIconButton(
                        icon = Ic.MORE_VERT,
                        onClick = { menuOpen = true },
                        contentDescription = "Tuỳ chọn lịch",
                    )
                    AppMenu(expanded = menuOpen, onDismiss = { menuOpen = false }) {
                        if (item.sessionId.isNotBlank() && item.sessionId != lastSessionId) {
                            MenuRow(
                                label = "Mở phiên đích",
                                onClick = {
                                    menuOpen = false
                                    onOpenSession(item.sessionId)
                                },
                                icon = Ic.CHAT,
                            )
                        }
                        MenuRow(
                            label = "Sửa",
                            onClick = {
                                menuOpen = false
                                onEdit()
                            },
                            icon = Ic.EDIT,
                        )
                        MenuRow(
                            label = "Xoá",
                            onClick = {
                                menuOpen = false
                                onDelete()
                            },
                            icon = Ic.TRASH,
                            tint = DangerRed,
                        )
                    }
                }
            }
        }

        if (notice != null) {
            Spacer(Modifier.height(8.dp))
            ScheduleNoticeView(notice, onDismiss = onDismissNotice)
        }
    }
}

/** Nhãn trên một nhóm điều khiển trong biểu mẫu, cùng kiểu với nhãn của `AppTextField`. */
@Composable
private fun ScheduleFieldLabel(text: String) {
    Text(
        text = text,
        color = TextSecondary,
        fontSize = TextSize.body,
        lineHeight = 19.sp,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
    Spacer(Modifier.height(6.dp))
}

@Composable
private fun ScheduleFieldError(text: String?) {
    if (text.isNullOrEmpty()) return
    Spacer(Modifier.height(4.dp))
    Text(
        text = text,
        color = DangerRed,
        fontSize = TextSize.caption,
        lineHeight = 16.sp,
    )
}

private fun parseDateInput(raw: String): LocalDate? =
    runCatching { LocalDate.parse(raw.trim()) }.getOrNull()

private fun parseTimeInput(raw: String): LocalTime? {
    val match = Regex("""^(\d{1,2}):(\d{2})$""").matchEntire(raw.trim()) ?: return null
    val h = match.groupValues[1].toIntOrNull() ?: return null
    val m = match.groupValues[2].toIntOrNull() ?: return null
    if (h !in 0..23 || m !in 0..59) return null
    return LocalTime.of(h, m)
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun ScheduleFormDialog(
    daemonUrl: String,
    daemonToken: String,
    existing: ScheduleItem?,
    defaultProjectPath: String,
    defaultAgentId: String,
    activeSessionId: String?,
    sessions: List<SessionSummary>,
    projects: List<ProjectItem>,
    agentDetails: List<AgentDetail>,
    agentLimitsMap: Map<String, List<UsageLimitBar>>,
    onSaved: (ScheduleItem, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isEdit = existing != null

    val nowZoned = remember { ZonedDateTime.now(HoChiMinhZone).plusHours(1).withSecond(0).withNano(0) }
    val existingZoned = remember(existing?.at) {
        parseToHoChiMinhZoned(existing?.at.orEmpty()) ?: nowZoned
    }

    // Nháp dài: Bundle chỉ giữ 8k ký tự đầu, phần đủ ở bộ nhớ tiến trình
    var promptText by rememberSaveableDraft(existing?.id) { existing?.text.orEmpty() }
    var timingMode by rememberSaveable(existing?.id) {
        mutableStateOf(
            when {
                existing != null && existing.cron.isNotBlank() -> "cron"
                existing != null && existing.at.isNotBlank() -> "at"
                else -> "cron"
            },
        )
    }
    var cronInput by rememberSaveable(existing?.id) {
        mutableStateOf(
            when {
                existing != null && existing.cron.isNotBlank() -> existing.cron
                else -> "0 2 * * *"
            },
        )
    }
    var dateInput by rememberSaveable(existing?.id) {
        mutableStateOf(existingZoned.toLocalDate().format(DateTimeFormatter.ISO_LOCAL_DATE))
    }
    var timeInput by rememberSaveable(existing?.id) {
        mutableStateOf(String.format(Locale.US, "%02d:%02d", existingZoned.hour, existingZoned.minute))
    }

    var targetMode by rememberSaveable(existing?.id) {
        mutableStateOf(if (existing != null && existing.sessionId.isNotBlank()) "session" else "new")
    }
    var chosenSessionId by rememberSaveable(existing?.id) {
        mutableStateOf(existing?.sessionId?.ifEmpty { activeSessionId.orEmpty() } ?: activeSessionId.orEmpty())
    }
    var chosenAgent by rememberSaveable(existing?.id) {
        mutableStateOf(existing?.newSession?.agent?.ifEmpty { defaultAgentId } ?: defaultAgentId.ifEmpty { "claude" })
    }
    var chosenCwd by rememberSaveable(existing?.id) {
        mutableStateOf(existing?.newSession?.cwd?.ifEmpty { defaultProjectPath } ?: defaultProjectPath.ifEmpty { "/home/thanh" })
    }
    val currentAgentDetail = agentDetails.find { it.id.equals(chosenAgent, ignoreCase = true) }
        ?: DaemonApi.defaultAgentDetails.find { it.id.equals(chosenAgent, ignoreCase = true) }
    var chosenModel by rememberSaveable(existing?.id, chosenAgent) {
        mutableStateOf(existing?.newSession?.model?.ifEmpty { currentAgentDetail?.defaultModel.orEmpty() } ?: currentAgentDetail?.defaultModel.orEmpty())
    }

    var limitGateEnabled by rememberSaveable(existing?.id) {
        mutableStateOf(existing?.onlyIfLimitBelow != null)
    }
    var limitGateAgent by rememberSaveable(existing?.id) {
        mutableStateOf(
            existing?.onlyIfLimitBelow?.agent
                ?: if (chosenAgent.lowercase() in setOf("claude", "codex")) chosenAgent.lowercase() else "claude",
        )
    }
    var limitGatePercentInput by rememberSaveable(existing?.id) {
        mutableStateOf((existing?.onlyIfLimitBelow?.percent ?: 50).toString())
    }
    var enabledFlag by rememberSaveable(existing?.id) {
        mutableStateOf(existing?.enabled ?: true)
    }

    // Lỗi kiểm tra và lỗi lưu hiện ngay trong hộp, dưới ô liên quan.
    var dateError by rememberSaveable(existing?.id) { mutableStateOf<String?>(null) }
    var timeError by rememberSaveable(existing?.id) { mutableStateOf<String?>(null) }
    var cronError by rememberSaveable(existing?.id) { mutableStateOf<String?>(null) }
    var sessionError by rememberSaveable(existing?.id) { mutableStateOf<String?>(null) }
    var gateError by rememberSaveable(existing?.id) { mutableStateOf<String?>(null) }
    var saveError by rememberSaveable(existing?.id) { mutableStateOf<String?>(null) }

    var showFolderPicker by rememberSaveable { mutableStateOf(false) }
    var showSessionPicker by rememberSaveable { mutableStateOf(false) }
    var cwdMenuOpen by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var presetHint by rememberSaveable(existing?.id) { mutableStateOf<String?>(null) }

    val timingRequester = remember { BringIntoViewRequester() }
    val targetRequester = remember { BringIntoViewRequester() }
    val gateRequester = remember { BringIntoViewRequester() }

    fun clearTimingErrors() {
        dateError = null
        timeError = null
        cronError = null
    }

    fun applyNightly2AmPreset() {
        clearTimingErrors()
        timingMode = "cron"
        cronInput = "0 2 * * *"
        presetHint = "Đã đặt: chạy mỗi đêm lúc 02:00."
    }

    fun applyWhenLimitResetsPreset() {
        clearTimingErrors()
        gateError = null
        val gateAg = if (chosenAgent.lowercase() in setOf("claude", "codex")) chosenAgent.lowercase() else "claude"
        limitGateEnabled = true
        limitGateAgent = gateAg
        val bars = agentLimitsMap[gateAg].orEmpty().ifEmpty {
            agentLimitsMap["claude"].orEmpty().ifEmpty { agentLimitsMap["codex"].orEmpty() }
        }
        val earliestResetZoned = bars
            .mapNotNull { parseToHoChiMinhZoned(it.resetsAt) }
            .filter { it.isAfter(ZonedDateTime.now(HoChiMinhZone)) }
            .minOrNull()

        if (earliestResetZoned != null) {
            val targetZoned = earliestResetZoned.plusMinutes(1)
            timingMode = "at"
            dateInput = targetZoned.toLocalDate().format(DateTimeFormatter.ISO_LOCAL_DATE)
            timeInput = String.format(Locale.US, "%02d:%02d", targetZoned.hour, targetZoned.minute)
            limitGatePercentInput = "50"
            presetHint = "Đã đặt: chạy lúc ${formatRunAtVietnamese(targetZoned)}, ngay sau khi hạn mức " +
                "${agentVisualFor(gateAg).shortBadge} đặt lại, chỉ khi hạn mức dưới 50%."
        } else {
            timingMode = "cron"
            cronInput = "5 * * * *"
            limitGatePercentInput = "25"
            presetHint = "Chưa biết giờ đặt lại hạn mức: đã đặt kiểm tra mỗi giờ (phút 05), chỉ chạy khi hạn mức " +
                "${agentVisualFor(gateAg).shortBadge} dưới 25%."
        }
    }

    fun openAndroidDatePicker() {
        val parsedDate = parseDateInput(dateInput) ?: LocalDate.now(HoChiMinhZone)
        try {
            DatePickerDialog(
                context,
                { _, year, monthZeroBased, dayOfMonth ->
                    dateInput = String.format(Locale.US, "%04d-%02d-%02d", year, monthZeroBased + 1, dayOfMonth)
                    dateError = null
                },
                parsedDate.year,
                parsedDate.monthValue - 1,
                parsedDate.dayOfMonth,
            ).show()
        } catch (_: Exception) {
        }
    }

    fun openAndroidTimePicker() {
        val parsed = parseTimeInput(timeInput)
        try {
            TimePickerDialog(
                context,
                { _, pickedHour, pickedMinute ->
                    timeInput = String.format(Locale.US, "%02d:%02d", pickedHour, pickedMinute)
                    timeError = null
                },
                parsed?.hour ?: 2,
                parsed?.minute ?: 0,
                true,
            ).show()
        } catch (_: Exception) {
        }
    }

    fun buildAtZoned(): ZonedDateTime? {
        val d = parseDateInput(dateInput) ?: return null
        val t = parseTimeInput(timeInput) ?: return null
        return ZonedDateTime.of(LocalDateTime.of(d, t), HoChiMinhZone)
    }

    fun submitForm() {
        val cleanText = promptText.trim()
        if (cleanText.isEmpty() || saving) return
        saveError = null

        // Kiểm tra từng ô; lỗi nằm dưới đúng ô, hộp giữ nguyên chữ đã nhập.
        val cronVal = if (timingMode == "cron") cronInput.trim() else null
        if (timingMode == "at") {
            dateError = if (parseDateInput(dateInput) == null) "Ngày cần dạng YYYY-MM-DD, ví dụ 2026-12-06" else null
            timeError = if (parseTimeInput(timeInput) == null) "Giờ cần dạng HH:mm, ví dụ 02:00" else null
            cronError = null
        } else {
            cronError = if (cronVal.isNullOrBlank() || cronVal.split(Regex("\\s+")).size != 5) {
                "Cron cần đúng 5 trường: phút giờ ngày tháng thứ, ví dụ 0 2 * * *"
            } else {
                null
            }
            dateError = null
            timeError = null
        }
        sessionError = if (targetMode == "session" && chosenSessionId.isBlank()) {
            "Chọn một phiên, hoặc chuyển sang Phiên mới"
        } else {
            null
        }
        val gatePct = limitGatePercentInput.trim().toIntOrNull()
        gateError = if (limitGateEnabled && (gatePct == null || gatePct !in 1..100)) "Nhập số từ 1 đến 100" else null

        val firstInvalid = when {
            dateError != null || timeError != null || cronError != null -> timingRequester
            sessionError != null -> targetRequester
            gateError != null -> gateRequester
            else -> null
        }
        if (firstInvalid != null) {
            scope.launch { firstInvalid.bringIntoView() }
            return
        }

        val atVal = if (timingMode == "at") buildAtZoned()?.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME) else null
        val sessionIdVal = if (targetMode == "session") chosenSessionId.trim().takeIf { it.isNotEmpty() } else null
        val newSessionVal = if (targetMode == "new" || sessionIdVal == null) {
            ScheduleNewSessionSpec(
                agent = chosenAgent.trim().ifEmpty { "claude" },
                cwd = chosenCwd.trim().ifEmpty { "/home/thanh" },
                model = chosenModel.trim(),
            )
        } else {
            null
        }

        val limitGateVal = if (limitGateEnabled) {
            ScheduleLimitGate(agent = limitGateAgent.trim().ifEmpty { "claude" }, percent = (gatePct ?: 50).coerceIn(1, 100))
        } else {
            null
        }

        saving = true
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                if (existing != null) {
                    DaemonApi.updateSchedule(
                        baseUrl = daemonUrl,
                        token = daemonToken,
                        scheduleId = existing.id,
                        text = cleanText,
                        at = atVal ?: "",
                        cron = cronVal ?: "",
                        enabled = enabledFlag,
                        sessionId = sessionIdVal ?: "",
                        newSession = newSessionVal,
                        onlyIfLimitBelow = limitGateVal,
                        clearLimitGate = !limitGateEnabled,
                    )
                } else {
                    DaemonApi.createSchedule(
                        baseUrl = daemonUrl,
                        token = daemonToken,
                        text = cleanText,
                        at = atVal,
                        cron = cronVal,
                        enabled = enabledFlag,
                        sessionId = sessionIdVal,
                        newSession = newSessionVal,
                        onlyIfLimitBelow = limitGateVal,
                    )
                }
            }
            saving = false
            res.onSuccess { item ->
                onSaved(item, isEdit)
            }.onFailure { err ->
                saveError = "Không lưu được lịch chạy: ${err.message}"
            }
        }
    }

    AppDialog(
        title = if (isEdit) "Sửa lịch chạy" else "Tạo lịch chạy",
        onDismiss = onDismiss,
        subtitle = "Giờ Việt Nam (GMT+7)",
        maxWidth = 600.dp,
        dismissOnOutside = false,
        actions = {
            AppButton(label = "Huỷ", onClick = onDismiss, kind = ButtonKind.Ghost)
            AppButton(
                label = if (isEdit) "Lưu thay đổi" else "Tạo lịch",
                onClick = { submitForm() },
                kind = ButtonKind.Primary,
                enabled = promptText.trim().isNotEmpty(),
                loading = saving,
            )
        },
    ) {
        Column(
            modifier = Modifier
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState()),
        ) {
            // Nội dung yêu cầu
            AppTextField(
                value = promptText,
                onValueChange = {
                    promptText = it
                    saveError = null
                },
                modifier = Modifier.fillMaxWidth(),
                label = "Yêu cầu gửi cho agent",
                placeholder = "Ví dụ: Chạy bộ kiểm thử, kiểm tra lỗi và tóm tắt báo cáo",
                singleLine = false,
                minHeight = 88.dp,
            )

            Spacer(Modifier.height(20.dp))

            // Mẫu nhanh: là hành động, kết quả hiện ở các ô bên dưới.
            SectionHeader("Mẫu nhanh")
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                AppButton(
                    label = "Mỗi đêm 02:00",
                    onClick = { applyNightly2AmPreset() },
                    kind = ButtonKind.Ghost,
                    icon = Ic.CLOCK,
                    compact = true,
                )
                AppButton(
                    label = "Khi hạn mức đặt lại",
                    onClick = { applyWhenLimitResetsPreset() },
                    kind = ButtonKind.Ghost,
                    icon = Ic.CHART,
                    compact = true,
                )
                AppButton(
                    label = "Mỗi sáng 08:00",
                    onClick = {
                        clearTimingErrors()
                        timingMode = "cron"
                        cronInput = "0 8 * * *"
                        presetHint = "Đã đặt: chạy mỗi sáng lúc 08:00."
                    },
                    kind = ButtonKind.Ghost,
                    icon = Ic.CLOCK,
                    compact = true,
                )
                AppButton(
                    label = "Sau 1 giờ",
                    onClick = {
                        clearTimingErrors()
                        val t = ZonedDateTime.now(HoChiMinhZone).plusHours(1).withSecond(0).withNano(0)
                        timingMode = "at"
                        dateInput = t.toLocalDate().format(DateTimeFormatter.ISO_LOCAL_DATE)
                        timeInput = String.format(Locale.US, "%02d:%02d", t.hour, t.minute)
                        presetHint = "Đã đặt: chạy một lần lúc ${formatRunAtVietnamese(t)}."
                    },
                    kind = ButtonKind.Ghost,
                    icon = Ic.PLAY,
                    compact = true,
                )
            }
            val hint = presetHint
            if (hint != null) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = hint,
                    color = TextSecondary,
                    fontSize = TextSize.caption,
                    lineHeight = 17.sp,
                )
            }

            Spacer(Modifier.height(20.dp))

            // Thời điểm chạy: bộ chọn ngày giờ hoặc cron 5 trường
            Column(Modifier.bringIntoViewRequester(timingRequester)) {
                SectionHeader("Thời điểm chạy")
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(
                        "cron" to "Lặp lại theo cron",
                        "at" to "Hẹn giờ một lần",
                    ).forEach { (modeId, label) ->
                        ChoiceChip(
                            label = label,
                            selected = timingMode == modeId,
                            onClick = {
                                timingMode = modeId
                                clearTimingErrors()
                            },
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))

                if (timingMode == "at") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        AppTextField(
                            value = dateInput,
                            onValueChange = {
                                dateInput = it
                                dateError = null
                            },
                            modifier = Modifier.weight(1.1f),
                            label = "Ngày",
                            placeholder = "YYYY-MM-DD",
                            error = dateError,
                            trailing = {
                                AppButton(
                                    label = "Chọn ngày",
                                    onClick = { openAndroidDatePicker() },
                                    kind = ButtonKind.Ghost,
                                    compact = true,
                                )
                            },
                        )
                        AppTextField(
                            value = timeInput,
                            onValueChange = {
                                timeInput = it
                                timeError = null
                            },
                            modifier = Modifier.weight(0.9f),
                            label = "Giờ",
                            placeholder = "HH:mm",
                            error = timeError,
                            trailing = {
                                AppButton(
                                    label = "Chọn giờ",
                                    onClick = { openAndroidTimePicker() },
                                    kind = ButtonKind.Ghost,
                                    compact = true,
                                )
                            },
                        )
                    }
                    val preview = buildAtZoned()
                    if (preview != null) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "Chạy lúc ${formatRunAtVietnamese(preview)}",
                            color = TextSecondary,
                            fontSize = TextSize.caption,
                            lineHeight = 16.sp,
                            style = ScheduleTnum,
                        )
                    }
                } else {
                    AppTextField(
                        value = cronInput,
                        onValueChange = {
                            cronInput = it
                            cronError = null
                        },
                        modifier = Modifier.fillMaxWidth(),
                        label = "Biểu thức cron",
                        placeholder = "0 2 * * *",
                        mono = true,
                        error = cronError,
                    )
                    if (cronError == null) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = describeCronVietnamese(cronInput),
                            color = TextSecondary,
                            fontSize = TextSize.caption,
                            lineHeight = 16.sp,
                        )
                    }
                }
            }

            Spacer(Modifier.height(20.dp))

            // Đích chạy: phiên mới hoặc phiên có sẵn
            Column(Modifier.bringIntoViewRequester(targetRequester)) {
                SectionHeader("Đích chạy")
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    ChoiceChip(
                        label = "Phiên mới",
                        selected = targetMode == "new",
                        onClick = {
                            targetMode = "new"
                            sessionError = null
                        },
                    )
                    ChoiceChip(
                        label = "Phiên có sẵn",
                        selected = targetMode == "session",
                        onClick = { targetMode = "session" },
                        // Không có phiên nào để chọn thì khoá, trừ khi lịch đang sửa đã gắn phiên.
                        enabled = sessions.isNotEmpty() || targetMode == "session",
                    )
                }

                Spacer(Modifier.height(12.dp))

                if (targetMode == "session") {
                    val matched = sessions.find { it.id == chosenSessionId }
                    ScheduleFieldLabel("Phiên")
                    PickerButton(
                        label = when {
                            matched != null -> matched.title.ifBlank { "Phiên #${matched.id.take(8)}" }
                            chosenSessionId.isNotBlank() -> "Phiên #${chosenSessionId.take(8)}"
                            else -> "Chọn phiên…"
                        },
                        onClick = { showSessionPicker = true },
                        icon = if (matched == null) Ic.CHAT else null,
                        dot = matched?.let { agentVisualFor(it.agent).tint },
                        maxWidth = 520.dp,
                        enabled = sessions.isNotEmpty(),
                    )
                    if (matched != null) {
                        Text(
                            text = "${agentVisualFor(matched.agent).shortBadge} · ${matched.cwd}",
                            color = TextMuted,
                            fontSize = TextSize.caption,
                            lineHeight = 16.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    }
                    ScheduleFieldError(sessionError)
                } else {
                    ScheduleFieldLabel("Agent")
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        val agList = agentDetails.ifEmpty { DaemonApi.defaultAgentDetails }
                        agList.forEach { ag ->
                            val visual = agentVisualFor(ag.id)
                            ChoiceChip(
                                label = visual.displayName,
                                selected = ag.id.equals(chosenAgent, ignoreCase = true),
                                onClick = {
                                    chosenAgent = ag.id
                                    chosenModel = ag.defaultModel
                                },
                                dot = visual.tint,
                            )
                        }
                    }

                    Spacer(Modifier.height(12.dp))
                    ScheduleFieldLabel("Thư mục làm việc")
                    Box {
                        PickerButton(
                            label = chosenCwd,
                            onClick = {
                                if (projects.isEmpty()) showFolderPicker = true else cwdMenuOpen = true
                            },
                            icon = Ic.FOLDER,
                            mono = true,
                            maxWidth = 520.dp,
                        )
                        AppMenu(expanded = cwdMenuOpen, onDismiss = { cwdMenuOpen = false }) {
                            projects.forEach { p ->
                                MenuRow(
                                    label = p.name,
                                    onClick = {
                                        chosenCwd = p.path
                                        cwdMenuOpen = false
                                    },
                                    icon = if (p.path == chosenCwd) Ic.CHECK else Ic.FOLDER,
                                )
                            }
                            HDivider(Modifier.padding(vertical = 4.dp))
                            MenuRow(
                                label = "Chọn thư mục khác…",
                                onClick = {
                                    cwdMenuOpen = false
                                    showFolderPicker = true
                                },
                                icon = Ic.FOLDER_PLUS,
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(20.dp))
            HDivider()
            Spacer(Modifier.height(12.dp))

            // Điều kiện hạn mức (onlyIfLimitBelow): chỉ áp dụng khi bấm lưu nên dùng ô đánh dấu.
            Column(Modifier.bringIntoViewRequester(gateRequester)) {
                AppCheckbox(
                    checked = limitGateEnabled,
                    onCheckedChange = {
                        limitGateEnabled = it
                        gateError = null
                    },
                    label = "Chỉ chạy khi hạn mức dưới ngưỡng",
                    hint = "Bỏ qua lượt chạy nếu hạn mức Claude hoặc Codex đã dùng vượt ngưỡng.",
                )

                if (limitGateEnabled) {
                    Column(Modifier.padding(start = 36.dp, top = 8.dp)) {
                        ScheduleFieldLabel("Theo hạn mức của")
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            listOf("claude", "codex").forEach { ag ->
                                val visual = agentVisualFor(ag)
                                ChoiceChip(
                                    label = visual.shortBadge,
                                    selected = limitGateAgent.equals(ag, ignoreCase = true),
                                    onClick = { limitGateAgent = ag },
                                    dot = visual.tint,
                                )
                            }
                        }

                        Spacer(Modifier.height(12.dp))
                        ScheduleFieldLabel("Ngưỡng hạn mức đã dùng")
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            AppTextField(
                                value = limitGatePercentInput,
                                onValueChange = { raw ->
                                    limitGatePercentInput = raw.filter { it.isDigit() }.take(3)
                                    gateError = null
                                },
                                modifier = Modifier.width(104.dp),
                                prefix = "< ",
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                trailing = {
                                    Text("%", color = TextSecondary, fontSize = TextSize.body)
                                },
                            )
                            Spacer(Modifier.width(8.dp))
                            FlowRow(
                                modifier = Modifier.weight(1f),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                listOf(20, 35, 50, 75, 90).forEach { pct ->
                                    ChoiceChip(
                                        label = "$pct%",
                                        selected = limitGatePercentInput == pct.toString(),
                                        onClick = {
                                            limitGatePercentInput = pct.toString()
                                            gateError = null
                                        },
                                    )
                                }
                            }
                        }
                        ScheduleFieldError(gateError)
                    }
                }
            }
        }

        // Lỗi lưu: hiện ngay trên hàng nút, hộp giữ nguyên chữ đã nhập.
        val currentSaveError = saveError
        if (currentSaveError != null) {
            Spacer(Modifier.height(12.dp))
            InlineNotice(
                text = currentSaveError,
                kind = NoticeKind.Error,
                onDismiss = { saveError = null },
                onRetry = { submitForm() },
            )
        }
    }

    if (showFolderPicker) {
        FolderPickerDialog(
            daemonUrl = daemonUrl,
            daemonToken = daemonToken,
            initialPath = chosenCwd,
            title = "Chọn thư mục dự án cho lịch chạy",
            confirmLabel = "Chọn thư mục",
            onSelectPath = { picked ->
                chosenCwd = picked
                showFolderPicker = false
            },
            onDismiss = { showFolderPicker = false },
        )
    }

    if (showSessionPicker) {
        ScheduleSessionPickerDialog(
            sessions = sessions,
            selectedId = chosenSessionId,
            onPick = { id ->
                chosenSessionId = id
                sessionError = null
                showSessionPicker = false
            },
            onDismiss = { showSessionPicker = false },
        )
    }
}

/** Chọn phiên đích: tìm theo tên, thư mục hoặc mã phiên; danh sách đầy đủ (không cắt 15 mục). */
@Composable
private fun ScheduleSessionPickerDialog(
    sessions: List<SessionSummary>,
    selectedId: String,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val filtered = remember(sessions, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) {
            sessions
        } else {
            sessions.filter {
                it.title.lowercase().contains(q) || it.cwd.lowercase().contains(q) || it.id.lowercase().startsWith(q)
            }
        }
    }
    AppDialog(
        title = "Chọn phiên",
        onDismiss = onDismiss,
        maxWidth = 520.dp,
        actions = {
            AppButton(label = "Huỷ", onClick = onDismiss, kind = ButtonKind.Ghost)
        },
    ) {
        AppTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth(),
            placeholder = "Tìm theo tên, thư mục hoặc mã phiên",
            icon = Ic.SEARCH,
        )
        Spacer(Modifier.height(8.dp))
        if (filtered.isEmpty()) {
            Text(
                text = if (sessions.isEmpty()) "Chưa có phiên nào" else "Không có phiên khớp \"${query.trim()}\"",
                color = TextMuted,
                fontSize = TextSize.body,
                lineHeight = 20.sp,
                modifier = Modifier.padding(vertical = 12.dp, horizontal = 10.dp),
            )
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp),
            ) {
                items(filtered, key = { it.id }) { sess ->
                    val visual = agentVisualFor(sess.agent)
                    val age = formatRelativeAge(sess.updatedAt.ifBlank { sess.createdAt })
                    ListRow(
                        title = sess.title.ifBlank { "Phiên #${sess.id.take(8)}" },
                        subtitle = listOf(visual.shortBadge, sess.cwd, age).filter { it.isNotBlank() }.take(2).joinToString(" · "),
                        dot = visual.tint,
                        selected = sess.id == selectedId,
                        onClick = { onPick(sess.id) },
                    )
                }
            }
        }
    }
}

/** "02:00, thứ Bảy 06/12" (thêm năm nếu khác năm nay), theo giờ Asia/Ho_Chi_Minh. */
private fun formatRunAtVietnamese(zdt: ZonedDateTime): String {
    val local = zdt.withZoneSameInstant(HoChiMinhZone)
    val dow = when (local.dayOfWeek) {
        DayOfWeek.MONDAY -> "thứ Hai"
        DayOfWeek.TUESDAY -> "thứ Ba"
        DayOfWeek.WEDNESDAY -> "thứ Tư"
        DayOfWeek.THURSDAY -> "thứ Năm"
        DayOfWeek.FRIDAY -> "thứ Sáu"
        DayOfWeek.SATURDAY -> "thứ Bảy"
        else -> "Chủ nhật"
    }
    val sameYear = local.year == ZonedDateTime.now(HoChiMinhZone).year
    val date = if (sameYear) {
        String.format(Locale.US, "%02d/%02d", local.dayOfMonth, local.monthValue)
    } else {
        String.format(Locale.US, "%02d/%02d/%04d", local.dayOfMonth, local.monthValue, local.year)
    }
    return String.format(Locale.US, "%02d:%02d, %s %s", local.hour, local.minute, dow, date)
}

fun describeCronVietnamese(rawCron: String): String {
    val clean = rawCron.trim()
    val parts = clean.split(Regex("\\s+"))
    if (parts.size != 5) return "Cần đủ 5 trường: phút giờ ngày tháng thứ"
    val (min, hour, dom, mon, dow) = parts
    return when {
        clean == "0 2 * * *" -> "Mỗi đêm lúc 02:00"
        clean == "0 8 * * *" -> "Mỗi sáng lúc 08:00"
        dom == "*" && mon == "*" && dow == "*" && hour == "*" && min.all { it.isDigit() } ->
            "Mỗi giờ tại phút ${min.padStart(2, '0')}"
        dom == "*" && mon == "*" && dow == "*" && min.all { it.isDigit() } && hour.all { it.isDigit() } ->
            "Mỗi ngày lúc ${hour.padStart(2, '0')}:${min.padStart(2, '0')}"
        else -> "Lịch cron tuỳ chỉnh"
    }
}

fun parseToHoChiMinhZoned(raw: String): ZonedDateTime? {
    val clean = raw.trim()
    if (clean.isEmpty()) return null
    val epochNum = clean.toLongOrNull()
    if (epochNum != null) {
        val ms = if (epochNum < 10_000_000_000L) epochNum * 1000L else epochNum
        return runCatching { Instant.ofEpochMilli(ms).atZone(HoChiMinhZone) }.getOrNull()
    }
    return runCatching {
        Instant.parse(clean).atZone(HoChiMinhZone)
    }.recoverCatching {
        ZonedDateTime.parse(clean).withZoneSameInstant(HoChiMinhZone)
    }.recoverCatching {
        val ms = parseIsoMillis(clean) ?: throw IllegalArgumentException("unparseable")
        Instant.ofEpochMilli(ms).atZone(HoChiMinhZone)
    }.getOrNull()
}

fun formatScheduleIsoVietnamese(raw: String): String {
    val zdt = parseToHoChiMinhZoned(raw) ?: return raw
    return zdt.format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm", Locale.getDefault()))
}
