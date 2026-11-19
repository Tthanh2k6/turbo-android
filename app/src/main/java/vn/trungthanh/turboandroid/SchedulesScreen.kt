package vn.trungthanh.turboandroid

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private val HoChiMinhZone: ZoneId = runCatching { ZoneId.of("Asia/Ho_Chi_Minh") }.getOrElse { ZoneId.systemDefault() }

/**
 * Màn hình "Lịch chạy" (SPEC_V5 Mục 8):
 * - Mở từ Trung tâm Cài đặt (Settings Hub) hoặc biểu tượng đồng hồ trên thanh tiêu đề Chat.
 * - Liệt kê các lịch hẹn giờ (ISO `at` hoặc `cron` 5 trường theo giờ Asia/Ho_Chi_Minh).
 * - Tạo / Sửa lịch với bộ chọn Ngày & Giờ (DatePicker / TimePicker) và các mẫu nhanh:
 *   "Mỗi đêm 02:00" (`0 2 * * *`) và "Khi hạn mức reset" (tự lấy giờ reset từ snapshot hạn mức + cổng `onlyIfLimitBelow`).
 * - Bật / tắt (`enabled`), Chạy ngay (`POST /api/schedules/:id/run`), Xoá, và xem Kết quả lần chạy cuối kèm liên kết mở phiên.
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
    onBackToChat: (() -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    val schedules = remember { mutableStateListOf<ScheduleItem>() }
    var loading by remember { mutableStateOf(false) }
    var runningScheduleId by remember { mutableStateOf<String?>(null) }
    var togglingScheduleId by remember { mutableStateOf<String?>(null) }
    var statusNotice by remember { mutableStateOf<String?>(null) }
    var errorNotice by remember { mutableStateOf<String?>(null) }

    var showCreateDialog by rememberSaveable { mutableStateOf(false) }
    var initialPresetForDialog by rememberSaveable { mutableStateOf("") } // "" | "nightly_2am" | "on_limit_reset"
    var editingSchedule by remember { mutableStateOf<ScheduleItem?>(null) }
    var confirmDeleteTarget by remember { mutableStateOf<ScheduleItem?>(null) }

    // Lưu thông tin hạn mức & thời điểm reset mới nhất của từng agent (claude, codex) để phục vụ preset "Khi hạn mức reset"
    val agentLimitsMap = remember { mutableStateMapOf<String, List<UsageLimitBar>>() }

    fun loadSchedulesAndLimits() {
        loading = true
        errorNotice = null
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
                errorNotice = "Không tải được danh sách lịch chạy: ${err.message}"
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

    fun handleToggleEnabled(item: ScheduleItem, nextEnabled: Boolean) {
        if (togglingScheduleId != null) return
        togglingScheduleId = item.id
        errorNotice = null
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
            togglingScheduleId = null
            res.onSuccess { updated ->
                val curIdx = schedules.indexOfFirst { it.id == item.id }
                if (curIdx >= 0) {
                    schedules[curIdx] = schedules[curIdx].copy(enabled = updated.enabled)
                }
                statusNotice = if (nextEnabled) "Đã bật lịch chạy" else "Đã tạm tắt lịch chạy"
            }.onFailure { err ->
                errorNotice = "Cập nhật lịch chạy thất bại: ${err.message}"
                loadSchedulesAndLimits()
            }
        }
    }

    fun handleRunNow(item: ScheduleItem) {
        if (runningScheduleId != null) return
        runningScheduleId = item.id
        errorNotice = null
        statusNotice = "Đang kích hoạt chạy ngay lịch \"${item.text.take(36)}\"…"
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.runScheduleNow(daemonUrl, daemonToken, item.id)
            }
            runningScheduleId = null
            res.onSuccess { runRes ->
                statusNotice = buildString {
                    append("Đã chạy lịch thành công")
                    if (runRes.message.isNotBlank()) append(" · ${runRes.message}")
                }
                loadSchedulesAndLimits()
            }.onFailure { err ->
                errorNotice = "Chạy lịch thất bại: ${err.message}"
                loadSchedulesAndLimits()
            }
        }
    }

    fun handleDeleteConfirmed(item: ScheduleItem) {
        confirmDeleteTarget = null
        errorNotice = null
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.deleteSchedule(daemonUrl, daemonToken, item.id)
            }
            res.onSuccess {
                schedules.removeAll { it.id == item.id }
                statusNotice = "Đã xoá lịch chạy"
            }.onFailure { err ->
                errorNotice = "Xoá lịch chạy thất bại: ${err.message}"
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBg),
    ) {
        // Thanh tiêu đề Lịch chạy
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(58.dp)
                .background(PanelBg)
                .padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onBackToChat != null) {
                Row(
                    modifier = Modifier
                        .height(36.dp)
                        .surfaceCard(radius = 9.dp, bg = CardSurface)
                        .clickable(onClick = onBackToChat)
                        .padding(horizontal = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LineIcon(Ic.BACK, TextPrimary, size = 15.dp)
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = "Chat",
                        color = TextPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Spacer(Modifier.width(10.dp))
            }

            IconTile(Ic.CLOCK, ClaudeAmber, boxSize = 36.dp, radius = 10.dp, iconSize = 18.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = "Lịch chạy tự động",
                    color = TextPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
                Text(
                    text = "Hẹn giờ hoặc Cron 5 trường (Asia/Ho_Chi_Minh) · Kiểm tra hạn mức gói",
                    color = TextSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Spacer(Modifier.width(8.dp))

            // Nút Làm mới
            Row(
                modifier = Modifier
                    .height(36.dp)
                    .surfaceCard(radius = 9.dp, bg = CardSurface)
                    .clickable(enabled = !loading) { loadSchedulesAndLimits() }
                    .padding(horizontal = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (loading) {
                    SpinningRing(color = ClaudeAmber, size = 13.dp, stroke = 1.8.dp)
                } else {
                    LineIcon(Ic.REFRESH, ClaudeAmber, size = 14.dp)
                }
                Spacer(Modifier.width(5.dp))
                Text(
                    text = "Làm mới",
                    color = TextPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            Spacer(Modifier.width(8.dp))

            // Nút + Tạo lịch chạy
            Row(
                modifier = Modifier
                    .height(36.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(ClaudeAmber)
                    .clickable {
                        editingSchedule = null
                        initialPresetForDialog = ""
                        showCreateDialog = true
                    }
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LineIcon(Ic.PLUS, Color(0xFF0B0C0E), size = 14.dp, stroke = 2.2.dp)
                Spacer(Modifier.width(5.dp))
                Text(
                    text = "Tạo lịch chạy",
                    color = Color(0xFF0B0C0E),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        HDivider()

        // Dải mẫu nhanh (Presets: "Mỗi đêm 02:00" & "Khi hạn mức reset")
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(CardSurface)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 9.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "MẪU NHANH:",
                color = TextMuted,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.5.sp,
            )

            SchedulePresetQuickButton(
                title = "Mỗi đêm 02:00",
                subtitle = "cron 0 2 * * *",
                icon = Ic.CLOCK,
                tint = ClaudeAmber,
                onClick = {
                    editingSchedule = null
                    initialPresetForDialog = "nightly_2am"
                    showCreateDialog = true
                },
            )

            SchedulePresetQuickButton(
                title = "Khi hạn mức reset",
                subtitle = "Theo giờ đặt lại gói / < %",
                icon = Ic.CHART,
                tint = CodexGreen,
                onClick = {
                    editingSchedule = null
                    initialPresetForDialog = "on_limit_reset"
                    showCreateDialog = true
                },
            )
        }
        HDivider()

        if (statusNotice != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(StatusGreen.copy(alpha = 0.13f))
                    .padding(horizontal = 18.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LineIcon(Ic.CHECK, StatusGreen, size = 15.dp, stroke = 2.1.dp)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = statusNotice.orEmpty(),
                    color = StatusGreen,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "Đóng",
                    color = TextSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.clickable { statusNotice = null },
                )
            }
            HDivider()
        }

        if (errorNotice != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(DangerRed.copy(alpha = 0.14f))
                    .padding(horizontal = 18.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LineIcon(Ic.SHIELD_ALERT, DangerRed, size = 15.dp)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = errorNotice.orEmpty(),
                    color = DangerRed,
                    fontSize = 12.5.sp,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "Đóng",
                    color = TextSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.clickable { errorNotice = null },
                )
            }
            HDivider()
        }

        if (schedules.isEmpty() && !loading) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    modifier = Modifier
                        .widthIn(max = 480.dp)
                        .surfaceCard(bg = CardSurface)
                        .padding(22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    IconTile(Ic.CLOCK, ClaudeAmber, boxSize = 46.dp, radius = 13.dp, iconSize = 22.dp)
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "Chưa có lịch chạy tự động nào",
                        color = TextPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "Đặt lịch cho Agent tự chạy lệnh vào ban đêm (02:00 sáng) hoặc ngay khi hạn mức gói 5 giờ / tuần vừa đặt lại. Lịch được lưu bền vững trên daemon qua các lần khởi động lại.",
                        color = TextSecondary,
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                    )
                    Spacer(Modifier.height(16.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            modifier = Modifier
                                .height(38.dp)
                                .surfaceCard(
                                    radius = 10.dp,
                                    bg = ClaudeAmber.copy(alpha = 0.16f),
                                    borderColor = ClaudeAmber.copy(alpha = 0.5f),
                                )
                                .clickable {
                                    editingSchedule = null
                                    initialPresetForDialog = "nightly_2am"
                                    showCreateDialog = true
                                }
                                .padding(horizontal = 13.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            LineIcon(Ic.CLOCK, ClaudeAmber, size = 14.dp)
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "Mỗi đêm 02:00",
                                color = ClaudeAmber,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }

                        Row(
                            modifier = Modifier
                                .height(38.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(ClaudeAmber)
                                .clickable {
                                    editingSchedule = null
                                    initialPresetForDialog = ""
                                    showCreateDialog = true
                                }
                                .padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            LineIcon(Ic.PLUS, Color(0xFF0B0C0E), size = 14.dp, stroke = 2.2.dp)
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "Tạo lịch mới",
                                color = Color(0xFF0B0C0E),
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(schedules, key = { it.id }) { item ->
                    ScheduleItemCard(
                        item = item,
                        sessions = sessions,
                        isRunningNow = runningScheduleId == item.id,
                        isToggling = togglingScheduleId == item.id,
                        onToggleEnabled = { next -> handleToggleEnabled(item, next) },
                        onRunNow = { handleRunNow(item) },
                        onEdit = {
                            editingSchedule = item
                            initialPresetForDialog = ""
                            showCreateDialog = true
                        },
                        onDelete = { confirmDeleteTarget = item },
                        onOpenSession = onOpenSession,
                    )
                }
            }
        }
    }

    if (showCreateDialog) {
        ScheduleFormDialog(
            daemonUrl = daemonUrl,
            daemonToken = daemonToken,
            existing = editingSchedule,
            initialPreset = initialPresetForDialog,
            defaultProjectPath = selectedProjectPath,
            defaultAgentId = selectedAgentId,
            activeSessionId = activeSessionId,
            sessions = sessions,
            projects = projects,
            agentDetails = agentDetails,
            agentLimitsMap = agentLimitsMap,
            onSaved = { savedItem, isEdit ->
                showCreateDialog = false
                editingSchedule = null
                statusNotice = if (isEdit) "Đã cập nhật lịch chạy" else "Đã tạo lịch chạy mới"
                loadSchedulesAndLimits()
            },
            onError = { errMsg ->
                errorNotice = errMsg
            },
            onDismiss = {
                showCreateDialog = false
                editingSchedule = null
            },
        )
    }

    if (confirmDeleteTarget != null) {
        val target = confirmDeleteTarget!!
        ConfirmActionDialog(
            title = "Xoá lịch chạy tự động?",
            message = "Lịch chạy \"${target.text.take(80)}\" sẽ bị xoá khỏi daemon.",
            confirmLabel = "Xoá lịch",
            isDanger = true,
            onConfirm = { handleDeleteConfirmed(target) },
            onDismiss = { confirmDeleteTarget = null },
        )
    }
}

@Composable
private fun SchedulePresetQuickButton(
    title: String,
    subtitle: String,
    icon: String,
    tint: Color,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .height(34.dp)
            .surfaceCard(
                radius = 9.dp,
                bg = tint.copy(alpha = 0.13f),
                borderColor = tint.copy(alpha = 0.42f),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LineIcon(icon, tint, size = 14.dp)
        Spacer(Modifier.width(7.dp))
        Text(
            text = title,
            color = TextPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = "· $subtitle",
            color = tint,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
        )
    }
}

@Composable
private fun ScheduleItemCard(
    item: ScheduleItem,
    sessions: List<SessionSummary>,
    isRunningNow: Boolean,
    isToggling: Boolean,
    onToggleEnabled: (Boolean) -> Unit,
    onRunNow: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onOpenSession: (String) -> Unit,
) {
    val targetAgentId = item.newSession?.agent?.ifEmpty {
        sessions.find { it.id == item.sessionId }?.agent.orEmpty()
    } ?: sessions.find { it.id == item.sessionId }?.agent ?: "claude"
    val vis = agentVisualFor(targetAgentId)

    val timingBadgeText = remember(item.cron, item.at) {
        when {
            item.cron.isNotBlank() -> "CRON · ${item.cron} (${describeCronVietnamese(item.cron)})"
            item.at.isNotBlank() -> "HẸN GIỜ · ${formatScheduleIsoVietnamese(item.at)}"
            else -> "LỊCH CHẠY"
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .surfaceCard(
                radius = CardRadius,
                bg = CardSurface,
                borderColor = if (item.enabled) vis.tint.copy(alpha = 0.4f) else Hairline,
            )
            .padding(15.dp),
    ) {
        // Hàng 1: Nhãn thời gian + Cổng hạn mức + Công tắc Bật/Tắt
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(7.dp))
                    .background(if (item.enabled) ClaudeAmber.copy(alpha = 0.16f) else CodeSurface)
                    .border(
                        1.dp,
                        if (item.enabled) ClaudeAmber.copy(alpha = 0.45f) else Hairline,
                        RoundedCornerShape(7.dp),
                    )
                    .padding(horizontal = 9.dp, vertical = 4.dp),
            ) {
                Text(
                    text = timingBadgeText,
                    color = if (item.enabled) ClaudeAmber else TextMuted,
                    fontSize = 11.5.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
            }

            if (item.onlyIfLimitBelow != null) {
                Spacer(Modifier.width(7.dp))
                val gate = item.onlyIfLimitBelow
                val gateVis = agentVisualFor(gate.agent)
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(7.dp))
                        .background(gateVis.tint.copy(alpha = 0.14f))
                        .border(1.dp, gateVis.tint.copy(alpha = 0.4f), RoundedCornerShape(7.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = "Hạn mức ${gateVis.shortBadge} < ${gate.percent}%",
                        color = gateVis.tint,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                    )
                }
            }

            Spacer(Modifier.weight(1f))

            Text(
                text = if (item.enabled) "Đang bật" else "Tắt",
                color = if (item.enabled) StatusGreen else TextMuted,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.width(8.dp))
            AppSwitch(
                checked = item.enabled,
                onCheckedChange = onToggleEnabled,
                enabled = !isToggling,
            )
        }

        Spacer(Modifier.height(10.dp))

        // Nội dung câu lệnh (Prompt)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .surfaceCard(radius = 10.dp, bg = CodeSurface)
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            Text(
                text = item.text,
                color = if (item.enabled) TextPrimary else TextSecondary,
                fontSize = 13.5.sp,
                lineHeight = 19.sp,
                fontWeight = FontWeight.Medium,
            )
        }

        Spacer(Modifier.height(9.dp))

        // Đích chạy: Phiên có sẵn hoặc Phiên mới (agent + cwd + model)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AgentTagChip(agentId = targetAgentId, selected = item.enabled)
            Spacer(Modifier.width(8.dp))
            val targetDesc = if (item.sessionId.isNotBlank()) {
                val matched = sessions.find { it.id == item.sessionId }
                "Phiên có sẵn: ${matched?.title ?: "#${item.sessionId.take(8)}"}"
            } else {
                val ns = item.newSession
                buildString {
                    append("Phiên mới tại ${ns?.cwd ?: "/home/thanh"}")
                    if (!ns?.model.isNullOrBlank()) append(" · ${ns?.model}")
                }
            }
            Text(
                text = targetDesc,
                color = TextSecondary,
                fontSize = 11.5.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }

        // Kết quả lần chạy gần nhất (Last Result) kèm nút mở phiên
        val last = item.lastRun
        if (last != null) {
            Spacer(Modifier.height(10.dp))
            val statusLower = last.status.lowercase()
            val (statusColor, statusLabel) = when {
                statusLower.contains("skip") -> StatusAmber to "Đã bỏ qua (Hạn mức cao)"
                statusLower in setOf("error", "failed", "fail") -> DangerRed to "Lỗi khi chạy"
                statusLower == "running" -> ClaudeAmber to "Đang chạy"
                else -> StatusGreen to "Thành công"
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .surfaceCard(
                        radius = 10.dp,
                        bg = statusColor.copy(alpha = 0.11f),
                        borderColor = statusColor.copy(alpha = 0.38f),
                    )
                    .padding(horizontal = 11.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StatusDot(statusColor, size = 7.dp)
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "Lần chạy cuối: $statusLabel",
                            color = statusColor,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        if (last.ranAt.isNotBlank()) {
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "· ${formatScheduleIsoVietnamese(last.ranAt)}",
                                color = TextMuted,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                style = TextStyle(fontFeatureSettings = "tnum"),
                            )
                        }
                    }
                    if (last.summary.isNotBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = last.summary,
                            color = TextSecondary,
                            fontSize = 11.5.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                val linkSessionId = last.sessionId.ifEmpty { item.sessionId }
                if (linkSessionId.isNotBlank()) {
                    Spacer(Modifier.width(8.dp))
                    Row(
                        modifier = Modifier
                            .height(28.dp)
                            .clip(RoundedCornerShape(7.dp))
                            .background(ClaudeAmber.copy(alpha = 0.18f))
                            .border(1.dp, ClaudeAmber.copy(alpha = 0.5f), RoundedCornerShape(7.dp))
                            .clickable { onOpenSession(linkSessionId) }
                            .padding(horizontal = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Mở phiên →",
                            color = ClaudeAmber,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        HDivider()
        Spacer(Modifier.height(8.dp))

        // Hàng nút thao tác: Chạy ngay | Sửa | Xoá
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .height(34.dp)
                    .surfaceCard(
                        radius = 9.dp,
                        bg = StatusGreen.copy(alpha = 0.15f),
                        borderColor = StatusGreen.copy(alpha = 0.45f),
                    )
                    .clickable(enabled = !isRunningNow, onClick = onRunNow)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (isRunningNow) {
                    SpinningRing(color = StatusGreen, size = 13.dp, stroke = 1.8.dp)
                } else {
                    LineIcon(Ic.PLAY, StatusGreen, size = 13.dp, fill = true)
                }
                Spacer(Modifier.width(6.dp))
                Text(
                    text = if (isRunningNow) "Đang chạy…" else "Chạy ngay",
                    color = StatusGreen,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                )
            }

            if (item.sessionId.isNotBlank()) {
                Row(
                    modifier = Modifier
                        .height(34.dp)
                        .surfaceCard(radius = 9.dp, bg = ElevatedSurface)
                        .clickable { onOpenSession(item.sessionId) }
                        .padding(horizontal = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LineIcon(Ic.CHAT, ClaudeAmber, size = 13.dp)
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = "Tới phiên #${item.sessionId.take(6)}",
                        color = TextPrimary,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            Spacer(Modifier.weight(1f))

            Row(
                modifier = Modifier
                    .height(34.dp)
                    .surfaceCard(radius = 9.dp, bg = CardSurface)
                    .clickable(onClick = onEdit)
                    .padding(horizontal = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LineIcon(Ic.EDIT, TextSecondary, size = 13.dp)
                Spacer(Modifier.width(5.dp))
                Text(
                    text = "Sửa",
                    color = TextSecondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            Row(
                modifier = Modifier
                    .height(34.dp)
                    .surfaceCard(
                        radius = 9.dp,
                        bg = DangerRed.copy(alpha = 0.12f),
                        borderColor = DangerRed.copy(alpha = 0.38f),
                    )
                    .clickable(onClick = onDelete)
                    .padding(horizontal = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LineIcon(Ic.TRASH, DangerRed, size = 13.dp)
                Spacer(Modifier.width(5.dp))
                Text(
                    text = "Xoá",
                    color = DangerRed,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

@Composable
private fun ScheduleFormDialog(
    daemonUrl: String,
    daemonToken: String,
    existing: ScheduleItem?,
    initialPreset: String,
    defaultProjectPath: String,
    defaultAgentId: String,
    activeSessionId: String?,
    sessions: List<SessionSummary>,
    projects: List<ProjectItem>,
    agentDetails: List<AgentDetail>,
    agentLimitsMap: Map<String, List<UsageLimitBar>>,
    onSaved: (ScheduleItem, Boolean) -> Unit,
    onError: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isEdit = existing != null

    val nowZoned = remember { ZonedDateTime.now(HoChiMinhZone).plusHours(1).withSecond(0).withNano(0) }
    val existingZoned = remember(existing?.at) {
        parseToHoChiMinhZoned(existing?.at.orEmpty()) ?: nowZoned
    }

    var promptText by rememberSaveable(existing?.id) {
        mutableStateOf(existing?.text.orEmpty())
    }
    var timingMode by rememberSaveable(existing?.id, initialPreset) {
        mutableStateOf(
            when {
                initialPreset == "nightly_2am" -> "cron"
                existing != null && existing.cron.isNotBlank() -> "cron"
                existing != null && existing.at.isNotBlank() -> "at"
                else -> "cron"
            },
        )
    }
    var cronInput by rememberSaveable(existing?.id, initialPreset) {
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

    var limitGateEnabled by rememberSaveable(existing?.id, initialPreset) {
        mutableStateOf(existing?.onlyIfLimitBelow != null || initialPreset == "on_limit_reset")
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

    var showFolderPicker by rememberSaveable { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var presetHint by remember { mutableStateOf<String?>(null) }

    fun applyNightly2AmPreset() {
        timingMode = "cron"
        cronInput = "0 2 * * *"
        presetHint = "Đã áp dụng mẫu: Chạy mỗi đêm lúc 02:00 sáng (giờ Asia/Ho_Chi_Minh)."
    }

    fun applyWhenLimitResetsPreset() {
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
            presetHint = "Đã lấy giờ đặt lại hạn mức của ${agentVisualFor(gateAg).displayName} (${dateInput} ${timeInput}) kèm điều kiện hạn mức < 50%."
        } else {
            timingMode = "cron"
            cronInput = "5 * * * *"
            limitGatePercentInput = "25"
            presetHint = "Đã bật kiểm tra mỗi giờ (phút 05) và chỉ chạy khi hạn mức ${agentVisualFor(gateAg).displayName} đã reset xuống < 25%."
        }
    }

    LaunchedEffect(initialPreset) {
        when (initialPreset) {
            "nightly_2am" -> applyNightly2AmPreset()
            "on_limit_reset" -> applyWhenLimitResetsPreset()
        }
    }

    fun openAndroidDatePicker() {
        val parsedDate = runCatching { LocalDate.parse(dateInput.trim()) }.getOrElse { LocalDate.now(HoChiMinhZone) }
        try {
            DatePickerDialog(
                context,
                { _, year, monthZeroBased, dayOfMonth ->
                    dateInput = String.format(Locale.US, "%04d-%02d-%02d", year, monthZeroBased + 1, dayOfMonth)
                },
                parsedDate.year,
                parsedDate.monthValue - 1,
                parsedDate.dayOfMonth,
            ).show()
        } catch (_: Exception) {
        }
    }

    fun openAndroidTimePicker() {
        val parts = timeInput.trim().split(":")
        val hour = parts.getOrNull(0)?.toIntOrNull()?.coerceIn(0, 23) ?: 2
        val minute = parts.getOrNull(1)?.toIntOrNull()?.coerceIn(0, 59) ?: 0
        try {
            TimePickerDialog(
                context,
                { _, pickedHour, pickedMinute ->
                    timeInput = String.format(Locale.US, "%02d:%02d", pickedHour, pickedMinute)
                },
                hour,
                minute,
                true,
            ).show()
        } catch (_: Exception) {
        }
    }

    fun buildIsoAtString(): String? {
        return try {
            val d = LocalDate.parse(dateInput.trim())
            val parts = timeInput.trim().split(":")
            val h = (parts.getOrNull(0)?.toIntOrNull() ?: 0).coerceIn(0, 23)
            val m = (parts.getOrNull(1)?.toIntOrNull() ?: 0).coerceIn(0, 59)
            val zdt = ZonedDateTime.of(LocalDateTime.of(d, LocalTime.of(h, m)), HoChiMinhZone)
            zdt.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
        } catch (_: Exception) {
            null
        }
    }

    fun submitForm() {
        val cleanText = promptText.trim()
        if (cleanText.isEmpty() || saving) return

        val atVal = if (timingMode == "at") buildIsoAtString() else null
        val cronVal = if (timingMode == "cron") cronInput.trim() else null

        if (timingMode == "at" && atVal == null) {
            onError("Ngày hoặc giờ không hợp lệ (định dạng YYYY-MM-DD và HH:mm)")
            return
        }
        if (timingMode == "cron" && (cronVal.isNullOrBlank() || cronVal.split(Regex("\\s+")).size != 5)) {
            onError("Biểu thức Cron phải gồm đúng 5 trường (phút giờ ngày tháng thứ, vd: 0 2 * * *)")
            return
        }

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

        val gatePct = limitGatePercentInput.trim().toIntOrNull()?.coerceIn(1, 100) ?: 50
        val limitGateVal = if (limitGateEnabled) {
            ScheduleLimitGate(agent = limitGateAgent.trim().ifEmpty { "claude" }, percent = gatePct)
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
                onError("Lưu lịch chạy thất bại: ${err.message}")
            }
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .widthIn(max = 580.dp)
                .fillMaxWidth()
                .surfaceCard(radius = 18.dp, bg = PanelBg)
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
        ) {
            // Header hộp thoại
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconTile(Ic.CLOCK, ClaudeAmber, boxSize = 36.dp, radius = 10.dp, iconSize = 18.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = if (isEdit) "Chỉnh sửa lịch chạy" else "Tạo lịch chạy mới",
                        color = TextPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "Múi giờ máy chủ: Asia/Ho_Chi_Minh (GMT+7)",
                        color = TextMuted,
                        fontSize = 11.5.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                }
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    LineIcon(Ic.CLOSE, TextMuted, size = 16.dp)
                }
            }

            Spacer(Modifier.height(14.dp))

            // 1. Mẫu cài đặt nhanh (Presets)
            Text(
                text = "1. MẪU NHANH (PRESETS)",
                color = TextMuted,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.5.sp,
            )
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                PresetChip(
                    label = "Mỗi đêm 02:00",
                    active = timingMode == "cron" && cronInput.trim() == "0 2 * * *",
                    tint = ClaudeAmber,
                    onClick = { applyNightly2AmPreset() },
                )
                PresetChip(
                    label = "Khi hạn mức reset",
                    active = limitGateEnabled,
                    tint = CodexGreen,
                    onClick = { applyWhenLimitResetsPreset() },
                )
                PresetChip(
                    label = "Mỗi sáng 08:00",
                    active = timingMode == "cron" && cronInput.trim() == "0 8 * * *",
                    tint = GeminiBlue,
                    onClick = {
                        timingMode = "cron"
                        cronInput = "0 8 * * *"
                        presetHint = "Đã đặt Cron 0 8 * * * (08:00 sáng mỗi ngày)."
                    },
                )
                PresetChip(
                    label = "Sau 1 giờ",
                    active = false,
                    tint = TextSecondary,
                    onClick = {
                        val t = ZonedDateTime.now(HoChiMinhZone).plusHours(1)
                        timingMode = "at"
                        dateInput = t.toLocalDate().format(DateTimeFormatter.ISO_LOCAL_DATE)
                        timeInput = String.format(Locale.US, "%02d:%02d", t.hour, t.minute)
                        presetHint = "Đã đặt hẹn giờ 1 lần lúc $dateInput $timeInput."
                    },
                )
            }

            if (presetHint != null) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = presetHint.orEmpty(),
                    color = ClaudeAmber,
                    fontSize = 11.5.sp,
                )
            }

            Spacer(Modifier.height(14.dp))

            // 2. Nội dung câu lệnh (Prompt)
            Text(
                text = "2. YÊU CẦU GỬI CHO AGENT (PROMPT)",
                color = TextMuted,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.5.sp,
            )
            Spacer(Modifier.height(6.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 82.dp, max = 160.dp)
                    .surfaceCard(
                        radius = 11.dp,
                        bg = CodeSurface,
                        borderColor = if (promptText.isNotBlank()) ClaudeAmber.copy(alpha = 0.5f) else Hairline,
                    )
                    .padding(12.dp),
            ) {
                if (promptText.isEmpty()) {
                    Text(
                        text = "Nhập yêu cầu sẽ tự động chạy (vd: Chạy bộ kiểm thử, kiểm tra lỗi và tóm tắt báo cáo)…",
                        color = TextMuted,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                    )
                }
                BasicTextField(
                    value = promptText,
                    onValueChange = { promptText = it },
                    textStyle = TextStyle(
                        color = TextPrimary,
                        fontSize = 13.5.sp,
                        lineHeight = 19.sp,
                    ),
                    cursorBrush = SolidColor(ClaudeAmber),
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Spacer(Modifier.height(14.dp))

            // 3. Thời điểm thực thi (Date/Time Picker hoặc Cron 5 trường)
            Text(
                text = "3. THỜI ĐIỂM CHẠY (HẸN GIỜ NGÀY/GIỜ HOẶC CRON)",
                color = TextMuted,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.5.sp,
            )
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf(
                    "cron" to "Lặp lại (Cron 5 trường)",
                    "at" to "Hẹn giờ 1 lần (Ngày & Giờ)",
                ).forEach { (modeId, label) ->
                    val active = timingMode == modeId
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(36.dp)
                            .surfaceCard(
                                radius = 9.dp,
                                bg = if (active) ClaudeAmber.copy(alpha = 0.16f) else CardSurface,
                                borderColor = if (active) ClaudeAmber.copy(alpha = 0.55f) else Hairline,
                            )
                            .clickable { timingMode = modeId },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label,
                            color = if (active) ClaudeAmber else TextSecondary,
                            fontSize = 12.sp,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        )
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            if (timingMode == "at") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Ô Ngày + nút mở DatePickerDialog
                    Column(Modifier.weight(1.2f)) {
                        Text("Ngày (YYYY-MM-DD)", color = TextMuted, fontSize = 11.sp)
                        Spacer(Modifier.height(4.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(40.dp)
                                .surfaceCard(radius = 9.dp, bg = CodeSurface)
                                .padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            BasicTextField(
                                value = dateInput,
                                onValueChange = { dateInput = it },
                                singleLine = true,
                                textStyle = TextStyle(
                                    color = TextPrimary,
                                    fontSize = 13.sp,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                ),
                                cursorBrush = SolidColor(ClaudeAmber),
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = "Chọn lịch",
                                color = ClaudeAmber,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.clickable { openAndroidDatePicker() },
                            )
                        }
                    }

                    // Ô Giờ + nút mở TimePickerDialog
                    Column(Modifier.weight(0.9f)) {
                        Text("Giờ (HH:mm)", color = TextMuted, fontSize = 11.sp)
                        Spacer(Modifier.height(4.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(40.dp)
                                .surfaceCard(radius = 9.dp, bg = CodeSurface)
                                .padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            BasicTextField(
                                value = timeInput,
                                onValueChange = { timeInput = it },
                                singleLine = true,
                                textStyle = TextStyle(
                                    color = TextPrimary,
                                    fontSize = 13.sp,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                ),
                                cursorBrush = SolidColor(ClaudeAmber),
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = "Chọn giờ",
                                color = ClaudeAmber,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.clickable { openAndroidTimePicker() },
                            )
                        }
                    }
                }
                val previewIso = buildIsoAtString()
                if (previewIso != null) {
                    Spacer(Modifier.height(5.dp))
                    Text(
                        text = "ISO gửi lên daemon: $previewIso",
                        color = TextMuted,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            } else {
                // Ô nhập Cron 5 trường
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(42.dp)
                        .surfaceCard(radius = 10.dp, bg = CodeSurface)
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (cronInput.isEmpty()) {
                        Text(
                            text = "0 2 * * * (phút giờ ngày tháng thứ)",
                            color = TextMuted,
                            fontSize = 12.5.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                    BasicTextField(
                        value = cronInput,
                        onValueChange = { cronInput = it },
                        singleLine = true,
                        textStyle = TextStyle(
                            color = TextPrimary,
                            fontSize = 13.5.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                        ),
                        cursorBrush = SolidColor(ClaudeAmber),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Diễn giải: ${describeCronVietnamese(cronInput)}",
                    color = ClaudeAmber,
                    fontSize = 11.5.sp,
                )
            }

            Spacer(Modifier.height(14.dp))

            // 4. Chọn Phiên đích (Tạo phiên mới vs Phiên có sẵn)
            Text(
                text = "4. ĐÍCH CHẠY (PHIÊN MỚI HOẶC PHIÊN HIỆN CÓ)",
                color = TextMuted,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.5.sp,
            )
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf(
                    "new" to "Tạo phiên mới",
                    "session" to "Gửi vào phiên có sẵn",
                ).forEach { (id, label) ->
                    val active = targetMode == id
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(35.dp)
                            .surfaceCard(
                                radius = 9.dp,
                                bg = if (active) ClaudeAmber.copy(alpha = 0.16f) else CardSurface,
                                borderColor = if (active) ClaudeAmber.copy(alpha = 0.55f) else Hairline,
                            )
                            .clickable { targetMode = id },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label,
                            color = if (active) ClaudeAmber else TextSecondary,
                            fontSize = 12.sp,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        )
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            if (targetMode == "session" && sessions.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    sessions.take(15).forEach { sess ->
                        val active = sess.id == chosenSessionId
                        val vis = agentVisualFor(sess.agent)
                        Row(
                            modifier = Modifier
                                .height(32.dp)
                                .surfaceCard(
                                    radius = 8.dp,
                                    bg = if (active) vis.tint.copy(alpha = 0.16f) else CardSurface,
                                    borderColor = if (active) vis.tint.copy(alpha = 0.55f) else Hairline,
                                )
                                .clickable { chosenSessionId = sess.id }
                                .padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            StatusDot(vis.tint, size = 6.dp)
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "${sess.title.take(24)} (#${sess.id.take(5)})",
                                color = if (active) TextPrimary else TextSecondary,
                                fontSize = 11.5.sp,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            )
                        }
                    }
                }
            } else {
                // Cấu hình newSession: {agent, cwd, model}
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val agList = agentDetails.ifEmpty { DaemonApi.defaultAgentDetails }
                    agList.forEach { ag ->
                        val active = ag.id.equals(chosenAgent, ignoreCase = true)
                        AgentTagChip(
                            agentId = ag.id,
                            selected = active,
                            onClick = {
                                chosenAgent = ag.id
                                chosenModel = ag.defaultModel
                            },
                        )
                    }
                }
                Spacer(Modifier.height(7.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .surfaceCard(radius = 10.dp, bg = CodeSurface)
                        .clickable { showFolderPicker = true }
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LineIcon(Ic.FOLDER, ClaudeAmber, size = 15.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = chosenCwd,
                        color = TextPrimary,
                        fontSize = 12.5.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = "Chọn thư mục…",
                        color = ClaudeAmber,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                if (projects.size > 1) {
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        projects.forEach { p ->
                            val active = p.path == chosenCwd
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(7.dp))
                                    .background(if (active) ClaudeAmber.copy(alpha = 0.16f) else CardSurface)
                                    .border(1.dp, if (active) ClaudeAmber.copy(alpha = 0.5f) else Hairline, RoundedCornerShape(7.dp))
                                    .clickable { chosenCwd = p.path }
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                            ) {
                                Text(
                                    text = p.name,
                                    color = if (active) ClaudeAmber else TextSecondary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            // 5. Điều kiện hạn mức (onlyIfLimitBelow)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .surfaceCard(radius = 11.dp, bg = CardSurface)
                    .padding(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "Chỉ chạy khi hạn mức dưới ngưỡng (onlyIfLimitBelow)",
                            color = TextPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = "Tự động bỏ qua lượt chạy nếu snapshot hạn mức Claude/Codex vượt ngưỡng %",
                            color = TextMuted,
                            fontSize = 11.sp,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    AppSwitch(
                        checked = limitGateEnabled,
                        onCheckedChange = { limitGateEnabled = it },
                    )
                }

                if (limitGateEnabled) {
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        listOf("claude", "codex").forEach { ag ->
                            AgentTagChip(
                                agentId = ag,
                                selected = limitGateAgent.equals(ag, ignoreCase = true),
                                onClick = { limitGateAgent = ag },
                            )
                        }
                        Spacer(Modifier.width(4.dp))
                        Text("Dưới:", color = TextSecondary, fontSize = 12.sp)
                        Box(
                            modifier = Modifier
                                .width(64.dp)
                                .height(34.dp)
                                .surfaceCard(radius = 8.dp, bg = CodeSurface)
                                .padding(horizontal = 8.dp),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            BasicTextField(
                                value = limitGatePercentInput,
                                onValueChange = { raw ->
                                    limitGatePercentInput = raw.filter { it.isDigit() }.take(3)
                                },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                textStyle = TextStyle(
                                    color = ClaudeAmber,
                                    fontSize = 13.sp,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                ),
                                cursorBrush = SolidColor(ClaudeAmber),
                            )
                        }
                        Text("%", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }

                    Spacer(Modifier.height(7.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        listOf(20, 35, 50, 75, 90).forEach { pct ->
                            val active = limitGatePercentInput == pct.toString()
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(if (active) ClaudeAmber.copy(alpha = 0.16f) else CodeSurface)
                                    .border(1.dp, if (active) ClaudeAmber else Hairline, RoundedCornerShape(6.dp))
                                    .clickable { limitGatePercentInput = pct.toString() }
                                    .padding(horizontal = 8.dp, vertical = 3.dp),
                            ) {
                                Text(
                                    text = "< $pct%",
                                    color = if (active) ClaudeAmber else TextSecondary,
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            // Nút Huỷ / Lưu lịch chạy
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(42.dp)
                        .surfaceCard(radius = 11.dp, bg = CardSurface)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Huỷ",
                        color = TextSecondary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }

                val canSubmit = promptText.trim().isNotEmpty() && !saving
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(42.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(if (canSubmit) ClaudeAmber else CardSurface)
                        .clickable(enabled = canSubmit) { submitForm() },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    if (saving) {
                        SpinningRing(color = Color(0xFF0B0C0E), size = 15.dp, stroke = 2.dp)
                        Spacer(Modifier.width(7.dp))
                    }
                    Text(
                        text = if (isEdit) "Lưu thay đổi" else "Tạo lịch chạy",
                        color = if (canSubmit) Color(0xFF0B0C0E) else TextMuted,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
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
}

@Composable
private fun PresetChip(
    label: String,
    active: Boolean,
    tint: Color,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .height(32.dp)
            .surfaceCard(
                radius = 8.dp,
                bg = if (active) tint.copy(alpha = 0.16f) else CardSurface,
                borderColor = if (active) tint.copy(alpha = 0.55f) else Hairline,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            color = if (active) tint else TextPrimary,
            fontSize = 12.sp,
            fontWeight = if (active) FontWeight.Bold else FontWeight.SemiBold,
        )
    }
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
        else -> "phút=$min, giờ=$hour, ngày=$dom, tháng=$mon, thứ=$dow"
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
