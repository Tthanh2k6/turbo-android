package vn.trungthanh.turboandroid

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.util.Locale

private val DEMO_PROMPTS = listOf(
    "Mở Cài đặt rồi vào mục Wi-Fi",
    "Kiểm tra ứng dụng đang mở và đọc cây giao diện màn hình",
    "Liệt kê các ứng dụng bên thứ ba đã cài trên máy",
)

// ───────────────────────────── 01 — Màn hình Chat chính ─────────────────────────────

@Composable
fun ChatWorkspaceScreen(
    sessions: List<SessionSummary>,
    activeSessionId: String?,
    activeSessionTitle: String,
    activeSessionAgentId: String,
    selectedAgentId: String,
    sessionState: String,
    sessionStatusDetail: String,
    timeline: List<TimelineItem>,
    listState: LazyListState,
    agents: List<AgentInfo>,
    sseConnected: Boolean,
    sseReconnecting: Boolean,
    healthOk: Boolean,
    screenThumb: ImageBitmap?,
    screenFull: ImageBitmap?,
    screenLoading: Boolean,
    screenUpdatedLabel: String,
    onSelectSession: (String) -> Unit,
    onSelectAgent: (String) -> Unit,
    onCreateSession: () -> Unit,
    onSendMessage: (String) -> Unit,
    onStopSession: () -> Unit,
    onRefreshScreen: (Boolean) -> Unit,
    onOpenSettings: () -> Unit,
) {
    var draftText by rememberSaveable { mutableStateOf("") }
    var showDrawer by rememberSaveable { mutableStateOf(false) }
    var showAgentPicker by rememberSaveable { mutableStateOf(false) }
    var showFullScreenModal by rememberSaveable { mutableStateOf(false) }
    var thumbMinimized by rememberSaveable { mutableStateOf(false) }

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
            .background(ObsidianBg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        val isWideTablet = maxWidth >= 680.dp

        Row(Modifier.fillMaxSize()) {
            if (isWideTablet) {
                SessionSidebar(
                    sessions = sessions,
                    activeSessionId = activeSessionId,
                    selectedAgentId = selectedAgentId,
                    sessionState = sessionState,
                    onSelectSession = onSelectSession,
                    onCreateSession = onCreateSession,
                    onOpenSettings = onOpenSettings,
                    modifier = Modifier.width(268.dp).fillMaxHeight(),
                )
                VDivider()
            }

            Column(Modifier.weight(1f).fillMaxHeight()) {
                ChatTopBar(
                    showMenuButton = !isWideTablet,
                    activeSessionTitle = activeSessionTitle,
                    activeSessionAgentId = activeSessionAgentId,
                    sessionState = sessionState,
                    sessionStatusDetail = sessionStatusDetail,
                    sseConnected = sseConnected,
                    sseReconnecting = sseReconnecting,
                    healthOk = healthOk,
                    agents = agents,
                    onToggleDrawer = { showDrawer = !showDrawer },
                    onOpenAgentPicker = { showAgentPicker = true },
                    onOpenSettings = onOpenSettings,
                )
                HDivider()

                if (sseReconnecting) {
                    ReconnectBanner()
                }

                if (unauthAgentForHint != null) {
                    AgentLoginHintBanner(
                        agent = unauthAgentForHint,
                        isForNextSession = !unauthAgentForHint.id.equals(activeSessionAgentId, ignoreCase = true),
                    )
                }

                // Vùng nội dung chính: Timeline + Live Screen Thumbnail + Floating STOP
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    if (timeline.isEmpty()) {
                        EmptyChatCockpit(
                            agentName = agents.firstOrNull { it.id.equals(activeSessionAgentId, ignoreCase = true) }?.name
                                ?: "Claude Code",
                            onQuickPrompt = { prompt ->
                                draftText = prompt
                            },
                            onSendPromptImmediate = { prompt ->
                                onSendMessage(prompt)
                            },
                        )
                    } else {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(
                                start = 20.dp,
                                end = if (isWideTablet && !thumbMinimized) 156.dp else 20.dp,
                                top = 16.dp,
                                bottom = 96.dp,
                            ),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            items(timeline, key = { it.id }) { item ->
                                TimelineRow(item, activeSessionAgentId)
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

                HDivider()
                MessageComposerBar(
                    text = draftText,
                    onTextChange = { draftText = it },
                    sessionState = sessionState,
                    activeAgentId = activeSessionAgentId,
                    onSend = {
                        val clean = draftText.trim()
                        if (clean.isNotEmpty()) {
                            draftText = ""
                            onSendMessage(clean)
                        }
                    },
                )
            }
        }

        // Ngăn kéo danh sách phiên trên màn hình hẹp hoặc chia đôi màn hình
        if (!isWideTablet && showDrawer) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.65f))
                    .clickable { showDrawer = false },
            ) {
                Row(
                    modifier = Modifier
                        .width(288.dp)
                        .fillMaxHeight()
                        .clickable(enabled = false) {},
                ) {
                    SessionSidebar(
                        sessions = sessions,
                        activeSessionId = activeSessionId,
                        selectedAgentId = selectedAgentId,
                        sessionState = sessionState,
                        onSelectSession = { id ->
                            showDrawer = false
                            onSelectSession(id)
                        },
                        onCreateSession = {
                            showDrawer = false
                            onCreateSession()
                        },
                        onOpenSettings = {
                            showDrawer = false
                            onOpenSettings()
                        },
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                    )
                    VDivider()
                }
            }
        }
    }

    if (showAgentPicker) {
        AgentPickerDialog(
            agents = agents,
            selectedAgentId = selectedAgentId,
            activeSessionAgentId = activeSessionAgentId,
            onSelectAgent = { pickedId ->
                onSelectAgent(pickedId)
                showAgentPicker = false
            },
            onDismiss = { showAgentPicker = false },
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
}

@Composable
private fun AgentBadge(
    agentId: String,
    modifier: Modifier = Modifier,
) {
    val vis = agentVisualFor(agentId)
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(5.dp))
            .background(vis.tint.copy(alpha = 0.15f))
            .border(1.dp, vis.tint.copy(alpha = 0.38f), RoundedCornerShape(5.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = vis.shortBadge,
            color = vis.tint,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.2.sp,
        )
    }
}

@Composable
private fun SessionSidebar(
    sessions: List<SessionSummary>,
    activeSessionId: String?,
    selectedAgentId: String,
    sessionState: String,
    onSelectSession: (String) -> Unit,
    onCreateSession: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val selectedVis = agentVisualFor(selectedAgentId)

    Column(
        modifier = modifier
            .background(PanelBg)
            .padding(horizontal = 14.dp, vertical = 14.dp),
    ) {
        // Brand header
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconTile(
                d = Ic.TERMINAL,
                color = ClaudeAmber,
                boxSize = 36.dp,
                radius = 10.dp,
                iconSize = 18.dp,
                alpha = 0.16f,
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = "Turbo Android",
                    color = TextPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.2).sp,
                )
                Text(
                    text = "Debian 13 · Root Studio",
                    color = TextMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }

        Spacer(Modifier.height(14.dp))

        // Nút "Phiên mới" (tạo với agent đang chọn)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(42.dp)
                .clip(CardShape)
                .background(ClaudeAmber)
                .clickable(onClick = onCreateSession)
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            LineIcon(Ic.PLUS, Color(0xFF0B0C0E), size = 16.dp, stroke = 2.2.dp)
            Spacer(Modifier.width(8.dp))
            Text(
                text = "Phiên mới",
                color = Color(0xFF0B0C0E),
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color(0xFF0B0C0E).copy(alpha = 0.18f))
                    .padding(horizontal = 7.dp, vertical = 2.dp),
            ) {
                Text(
                    text = selectedVis.shortBadge,
                    color = Color(0xFF0B0C0E),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }

        Spacer(Modifier.height(16.dp))
        Text(
            text = "DANH SÁCH PHIÊN (${sessions.size})",
            color = TextMuted,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.6.sp,
            modifier = Modifier.padding(horizontal = 6.dp),
        )
        Spacer(Modifier.height(8.dp))

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(sessions, key = { it.id }) { session ->
                val isSelected = session.id == activeSessionId
                val effectiveState = if (isSelected) sessionState else session.state
                val sessionVis = agentVisualFor(session.agent)
                val stateColor = when (effectiveState) {
                    "running", "stopping" -> sessionVis.tint
                    "error" -> DangerRed
                    else -> StatusGreen
                }
                val bg = if (isSelected) ElevatedSurface else Color.Transparent
                val border = if (isSelected) sessionVis.tint.copy(alpha = 0.45f) else Color.Transparent

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(CardShape)
                        .background(bg)
                        .border(1.dp, border, CardShape)
                        .clickable { onSelectSession(session.id) }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (effectiveState == "running" || effectiveState == "stopping") {
                            SpinningRing(color = sessionVis.tint, size = 10.dp, stroke = 1.6.dp)
                        } else {
                            StatusDot(color = stateColor, size = 7.dp)
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = session.title.ifEmpty { "Phiên ${session.id.take(6)}" },
                            color = if (isSelected) TextPrimary else TextSecondary,
                            fontSize = 13.sp,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(6.dp))
                        AgentBadge(agentId = session.agent)
                    }
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = "${session.cwd} · #${session.id.take(6)}",
                        color = TextMuted,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        HDivider()
        Spacer(Modifier.height(10.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(42.dp)
                .surfaceCard(bg = CardSurface)
                .clickable(onClick = onOpenSettings)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LineIcon(Ic.SETTINGS, TextSecondary, size = 17.dp)
            Spacer(Modifier.width(10.dp))
            Text(
                text = "Cài đặt & Kết nối",
                color = TextPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            LineIcon(Ic.CHEVRON_RIGHT, TextMuted, size = 15.dp)
        }
    }
}

@Composable
private fun ChatTopBar(
    showMenuButton: Boolean,
    activeSessionTitle: String,
    activeSessionAgentId: String,
    sessionState: String,
    sessionStatusDetail: String,
    sseConnected: Boolean,
    sseReconnecting: Boolean,
    healthOk: Boolean,
    agents: List<AgentInfo>,
    onToggleDrawer: () -> Unit,
    onOpenAgentPicker: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val activeVis = agentVisualFor(activeSessionAgentId)
    val matchedAgent = agents.find { it.id.equals(activeSessionAgentId, ignoreCase = true) }
    val displayName = matchedAgent?.name?.ifEmpty { activeVis.displayName } ?: activeVis.displayName
    val versionTag = matchedAgent?.version?.takeIf { it.isNotEmpty() }?.let { "v$it" }.orEmpty()

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(58.dp)
            .background(PanelBg)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showMenuButton) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .surfaceCard(radius = 10.dp, bg = CardSurface)
                    .clickable(onClick = onToggleDrawer),
                contentAlignment = Alignment.Center,
            ) {
                LineIcon(Ic.SIDEBAR, TextPrimary, size = 18.dp)
            }
            Spacer(Modifier.width(10.dp))
        }

        // Agent picker chip (hiển thị agent của phiên đang mở)
        Row(
            modifier = Modifier
                .height(36.dp)
                .surfaceCard(
                    radius = 10.dp,
                    bg = CardSurface,
                    borderColor = activeVis.tint.copy(alpha = 0.45f),
                )
                .clickable(onClick = onOpenAgentPicker)
                .padding(horizontal = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StatusDot(activeVis.tint, size = 7.dp)
            Spacer(Modifier.width(7.dp))
            Text(
                text = displayName,
                color = TextPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
            )
            if (versionTag.isNotEmpty()) {
                Spacer(Modifier.width(5.dp))
                Text(
                    text = versionTag,
                    color = TextMuted,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                )
            }
            Spacer(Modifier.width(6.dp))
            LineIcon(Ic.CHEVRON_DOWN, TextMuted, size = 14.dp)
        }

        Spacer(Modifier.width(12.dp))

        // Session title & running state
        Column(Modifier.weight(1f)) {
            Text(
                text = activeSessionTitle,
                color = TextPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val stateText = when (sessionState) {
                "running" -> sessionStatusDetail.ifEmpty { "Đang thực thi trên máy tính bảng…" }
                "stopping" -> sessionStatusDetail.ifEmpty { "Đang gửi tín hiệu dừng…" }
                "error" -> sessionStatusDetail.ifEmpty { "Có lỗi trong lượt chạy" }
                else -> "Sẵn sàng nhận lệnh · /home/thanh"
            }
            Text(
                text = stateText,
                color = if (sessionState == "running") activeVis.tint else TextMuted,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Spacer(Modifier.width(10.dp))

        // Connection dot & pill
        val (connColor, connText) = when {
            sseConnected -> StatusGreen to "Đã nối"
            sseReconnecting -> StatusAmber to "Đang nối lại"
            healthOk -> StatusGreen to "Sẵn sàng"
            else -> DangerRed to "Chưa nối"
        }
        Row(
            modifier = Modifier
                .height(32.dp)
                .clip(CircleShape)
                .background(connColor.copy(alpha = 0.14f))
                .border(1.dp, connColor.copy(alpha = 0.35f), CircleShape)
                .clickable(onClick = onOpenSettings)
                .padding(horizontal = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StatusDot(connColor, size = 7.dp)
            Spacer(Modifier.width(6.dp))
            Text(
                text = connText,
                color = connColor,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }

        Spacer(Modifier.width(8.dp))

        Box(
            modifier = Modifier
                .size(36.dp)
                .surfaceCard(radius = 10.dp, bg = CardSurface)
                .clickable(onClick = onOpenSettings),
            contentAlignment = Alignment.Center,
        ) {
            LineIcon(Ic.SETTINGS, TextSecondary, size = 17.dp)
        }
    }
}

@Composable
private fun AgentLoginHintBanner(
    agent: AgentInfo,
    isForNextSession: Boolean,
) {
    val vis = agentVisualFor(agent.id)
    val cmd = vis.loginCommand ?: agent.id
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
                    "Đã chọn ${agent.name} cho phiên tiếp theo · Chưa đăng nhập · chạy với user thanh:"
                } else {
                    "${agent.name}: Chưa đăng nhập · chạy với user thanh:"
                },
                color = TextSecondary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )
            Spacer(Modifier.width(6.dp))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(5.dp))
                    .background(CodeSurface)
                    .border(1.dp, StatusAmber.copy(alpha = 0.35f), RoundedCornerShape(5.dp))
                    .padding(horizontal = 7.dp, vertical = 2.dp),
            ) {
                Text(
                    text = cmd,
                    color = StatusAmber,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = FontFamily.Monospace,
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
                        text = "Chạy trong Debian 13 chroot · Kết nối MCP Android trên máy",
                        color = TextMuted,
                        fontSize = 12.sp,
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
            Text(
                text = "Nhập yêu cầu bằng tiếng Việt ở khung bên dưới hoặc chạm vào một mẫu lệnh để $agentName tự đọc cây giao diện và thao tác từng bước.",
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
private fun TimelineRow(item: TimelineItem, activeAgentId: String) {
    when (item) {
        is TimelineItem.UserMessage -> UserBubble(item)
        is TimelineItem.AssistantMessage -> AssistantBubble(item, activeAgentId)
        is TimelineItem.ToolStep -> ToolStepRow(item)
        is TimelineItem.ApprovalNotice -> ApprovalNoticeRow(item)
        is TimelineItem.TurnResult -> TurnResultRow(item)
        is TimelineItem.ErrorNotice -> ErrorNoticeRow(item)
    }
}

@Composable
private fun UserBubble(item: TimelineItem.UserMessage) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 520.dp)
                .surfaceCard(
                    radius = CardRadius,
                    bg = ClaudeAmber.copy(alpha = 0.16f),
                    borderColor = ClaudeAmber.copy(alpha = 0.42f),
                )
                .padding(horizontal = 15.dp, vertical = 11.dp),
        ) {
            Text(
                text = item.text,
                color = TextPrimary,
                fontSize = 15.sp,
                lineHeight = 21.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

@Composable
private fun AssistantBubble(item: TimelineItem.AssistantMessage, activeAgentId: String) {
    val vis = agentVisualFor(activeAgentId)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Start,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 640.dp)
                .surfaceCard(radius = CardRadius, bg = CardSurface)
                .padding(horizontal = 16.dp, vertical = 12.dp),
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
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = item.text,
                color = TextPrimary,
                fontSize = 15.sp,
                lineHeight = 22.sp,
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
            .widthIn(max = 640.dp)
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
    val cost = String.format(Locale.US, "$%.4f", item.costUsd)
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
            text = "Hoàn tất lượt · $sec · ${item.numTurns} bước · ${item.inputTokens}→${item.outputTokens} tok · $cost",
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
            .widthIn(max = 620.dp)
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

    // The tablet is mostly used in landscape: size the card from the real screenshot orientation.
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

        // Khung ảnh tỷ lệ máy tính bảng dọc (1840x2944 ~ 10:16)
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

            // Nút phóng to nhỏ ở góc dưới phải của thumbnail
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(5.dp)
                    .size(22.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color.Black.copy(alpha = 0.65f)),
                contentAlignment = Alignment.Center,
            ) {
                LineIcon(Ic.EXPAND, TextPrimary, size = 11.dp)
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

@Composable
private fun MessageComposerBar(
    text: String,
    onTextChange: (String) -> Unit,
    sessionState: String,
    activeAgentId: String,
    onSend: () -> Unit,
) {
    val canSend = text.trim().isNotEmpty()
    val agentVis = agentVisualFor(activeAgentId)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(PanelBg)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 46.dp, max = 120.dp)
                .surfaceCard(
                    radius = CardRadius,
                    bg = CardSurface,
                    borderColor = if (text.isNotEmpty()) ClaudeAmber.copy(alpha = 0.5f) else Hairline,
                )
                .padding(horizontal = 14.dp, vertical = 12.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (text.isEmpty()) {
                Text(
                    text = if (sessionState == "running") {
                        "Nhập tin nhắn tiếp theo cho ${agentVis.displayName}…"
                    } else {
                        "Nhập yêu cầu (vd: Mở Cài đặt rồi vào mục Wi-Fi)…"
                    },
                    color = TextMuted,
                    fontSize = 14.sp,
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

        Spacer(Modifier.width(10.dp))

        Box(
            modifier = Modifier
                .size(46.dp)
                .clip(CardShape)
                .background(if (canSend) ClaudeAmber else CardSurface)
                .border(1.dp, if (canSend) ClaudeAmber else Hairline, CardShape)
                .clickable(enabled = canSend, onClick = onSend),
            contentAlignment = Alignment.Center,
        ) {
            LineIcon(
                d = Ic.SEND,
                color = if (canSend) Color(0xFF0B0C0E) else TextMuted,
                size = 19.dp,
                stroke = 2.2.dp,
            )
        }
    }
}

// ───────────────────────────── Dialog Chọn Agent & Phóng to Màn hình ─────────────────────────────

@Composable
private fun AgentPickerDialog(
    agents: List<AgentInfo>,
    selectedAgentId: String,
    activeSessionAgentId: String?,
    onSelectAgent: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .surfaceCard(radius = 18.dp, bg = PanelBg)
                .padding(20.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "Chọn tác nhân AI (Agent)",
                    color = TextPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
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
            Spacer(Modifier.height(6.dp))
            Text(
                text = "Áp dụng cho \"Phiên mới\" trong Debian 13 (/home/thanh) · Đã nhớ lựa chọn:",
                color = TextMuted,
                fontSize = 12.sp,
            )
            Spacer(Modifier.height(14.dp))

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                agents.forEach { agent ->
                    val vis = agentVisualFor(agent.id)
                    val isSelected = agent.id.equals(selectedAgentId, ignoreCase = true)
                    val isCurrentSession = activeSessionAgentId != null &&
                        agent.id.equals(activeSessionAgentId, ignoreCase = true)
                    val isReady = agent.available && agent.loggedIn
                    val isNotLoggedIn = agent.available && !agent.loggedIn
                    val loginCmd = vis.loginCommand ?: agent.id

                    val cardBg = when {
                        isSelected -> ElevatedSurface
                        agent.available -> CardSurface
                        else -> CardSurface.copy(alpha = 0.55f)
                    }
                    val cardBorder = when {
                        isSelected -> vis.tint.copy(alpha = 0.65f)
                        isNotLoggedIn -> StatusAmber.copy(alpha = 0.3f)
                        else -> Hairline
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .surfaceCard(
                                radius = 12.dp,
                                bg = cardBg,
                                borderColor = cardBorder,
                            )
                            .clickable(enabled = agent.available) {
                                onSelectAgent(agent.id)
                            }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        StatusDot(
                            color = when {
                                isReady -> vis.tint
                                isNotLoggedIn -> StatusAmber
                                else -> TextMuted.copy(alpha = 0.4f)
                            },
                            size = 8.dp,
                        )
                        Spacer(Modifier.width(11.dp))
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = agent.name,
                                    color = if (agent.available) TextPrimary else TextMuted,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                if (agent.version.isNotEmpty()) {
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = "v${agent.version}",
                                        color = TextMuted,
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace,
                                    )
                                }
                                if (isCurrentSession) {
                                    Spacer(Modifier.width(6.dp))
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(5.dp))
                                            .background(vis.tint.copy(alpha = 0.14f))
                                            .padding(horizontal = 6.dp, vertical = 2.dp),
                                    ) {
                                        Text(
                                            text = "Phiên đang mở",
                                            color = vis.tint,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }
                            }
                            Spacer(Modifier.height(3.dp))
                            when {
                                isReady -> {
                                    Text(
                                        text = "Sẵn sàng",
                                        color = StatusGreen,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                    )
                                }
                                isNotLoggedIn -> {
                                    Text(
                                        text = "Chưa đăng nhập",
                                        color = StatusAmber,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    Row(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(CodeSurface)
                                            .border(1.dp, StatusAmber.copy(alpha = 0.32f), RoundedCornerShape(6.dp))
                                            .padding(horizontal = 8.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = "user thanh: ",
                                            color = TextMuted,
                                            fontSize = 11.sp,
                                            fontFamily = FontFamily.Monospace,
                                        )
                                        Text(
                                            text = loginCmd,
                                            color = StatusAmber,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            fontFamily = FontFamily.Monospace,
                                        )
                                    }
                                }
                                else -> {
                                    Text(
                                        text = "Chưa cài",
                                        color = TextMuted,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        when {
                            isSelected -> {
                                LineIcon(Ic.CHECK, vis.tint, size = 18.dp, stroke = 2.2.dp)
                            }
                            !agent.available -> {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(Hairline)
                                        .padding(horizontal = 8.dp, vertical = 3.dp),
                                ) {
                                    Text(
                                        text = "Chưa cài",
                                        color = TextMuted,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium,
                                    )
                                }
                            }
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
                        color = TextPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = if (updatedLabel.isNotEmpty()) "Cập nhật lúc $updatedLabel · /api/screen.png?max=720" else "/api/screen.png?max=720",
                        color = TextMuted,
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
    onDecision: (decision: String) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val isHighRisk = approval.risk.equals("high", ignoreCase = true)
    val riskColor = if (isHighRisk) DangerRed else StatusAmber
    val riskLabel = if (isHighRisk) "RỦI RO CAO" else "RỦI RO TRUNG BÌNH"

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
                        text = "Claude Code xin phép thực thi công cụ",
                        color = TextSecondary,
                        fontSize = 13.sp,
                    )
                }
            }

            Spacer(Modifier.height(16.dp))

            // Tên công cụ + Tóm tắt tiếng Việt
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

            // Hai nút lớn: Từ chối / Cho phép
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
}

// ───────────────────────────── 03 — Màn hình Cài đặt ─────────────────────────────

@Composable
fun SettingsScreen(
    initialUrl: String,
    initialToken: String,
    tokenFilePath: String,
    healthStatus: HealthStatus?,
    checkingHealth: Boolean,
    canDrawOverlays: Boolean = true,
    onOpenOverlayPermission: () -> Unit = {},
    onSaveAndCheckHealth: (url: String, token: String) -> Unit,
    onReloadFileToken: () -> String,
    onBack: () -> Unit,
) {
    var urlInput by rememberSaveable(initialUrl) { mutableStateOf(initialUrl) }
    var tokenInput by rememberSaveable(initialToken) { mutableStateOf(initialToken) }
    var showToken by rememberSaveable { mutableStateOf(false) }
    var localSavedNotice by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        // Top bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(58.dp)
                .background(PanelBg)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .surfaceCard(radius = 10.dp, bg = CardSurface)
                    .clickable(onClick = onBack),
                contentAlignment = Alignment.Center,
            ) {
                LineIcon(Ic.BACK, TextPrimary, size = 18.dp)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = "Cài đặt & Kết nối",
                    color = TextPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "Daemon chroot Debian 13 · Xác thực Bearer token",
                    color = TextMuted,
                    fontSize = 12.sp,
                )
            }
        }
        HDivider()

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (!canDrawOverlays) {
                Row(
                    modifier = Modifier
                        .widthIn(max = 680.dp)
                        .fillMaxWidth()
                        .surfaceCard(
                            radius = CardRadius,
                            bg = StatusAmber.copy(alpha = 0.12f),
                            borderColor = StatusAmber.copy(alpha = 0.45f),
                        )
                        .padding(horizontal = 16.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StatusDot(StatusAmber, size = 8.dp)
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = "Bật 'Hiển thị trên ứng dụng khác' để có nút DỪNG khi agent điều khiển app khác",
                        color = TextPrimary,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(12.dp))
                    Box(
                        modifier = Modifier
                            .height(36.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .background(ClaudeAmber)
                            .clickable(onClick = onOpenOverlayPermission)
                            .padding(horizontal = 13.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "Mở cài đặt",
                            color = Color(0xFF0B0C0E),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }

            // Card 1: Cấu hình Daemon URL & Token
            Column(
                modifier = Modifier
                    .widthIn(max = 680.dp)
                    .surfaceCard(radius = CardRadius, bg = CardSurface)
                    .padding(18.dp),
            ) {
                Text(
                    text = "KẾT NỐI DAEMON",
                    color = TextMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.6.sp,
                )
                Spacer(Modifier.height(12.dp))

                Text(
                    text = "Địa chỉ Daemon HTTP (mặc định http://127.0.0.1:8765)",
                    color = TextSecondary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                )
                Spacer(Modifier.height(6.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp)
                        .surfaceCard(radius = 11.dp, bg = CodeSurface)
                        .padding(horizontal = 14.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    BasicTextField(
                        value = urlInput,
                        onValueChange = { urlInput = it },
                        singleLine = true,
                        textStyle = TextStyle(
                            color = TextPrimary,
                            fontSize = 14.sp,
                            fontFamily = FontFamily.Monospace,
                        ),
                        cursorBrush = SolidColor(ClaudeAmber),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                Spacer(Modifier.height(14.dp))

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "Token xác thực (32 ký tự hex)",
                        color = TextSecondary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = if (showToken) "Ẩn token" else "Hiện token",
                        color = ClaudeAmber,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { showToken = !showToken }
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp)
                        .surfaceCard(radius = 11.dp, bg = CodeSurface)
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.weight(1f)) {
                        if (tokenInput.isEmpty()) {
                            Text(
                                text = "Dán token từ /etc/turbo-android/token…",
                                color = TextMuted,
                                fontSize = 13.sp,
                                fontFamily = FontFamily.Monospace,
                            )
                        }
                        BasicTextField(
                            value = tokenInput,
                            onValueChange = { tokenInput = it.trim() },
                            singleLine = true,
                            visualTransformation = if (showToken) {
                                VisualTransformation.None
                            } else {
                                PasswordVisualTransformation()
                            },
                            textStyle = TextStyle(
                                color = TextPrimary,
                                fontSize = 14.sp,
                                fontFamily = FontFamily.Monospace,
                            ),
                            cursorBrush = SolidColor(ClaudeAmber),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "Tệp tự động đọc: $tokenFilePath",
                        color = TextMuted,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = "Đọc lại tệp",
                        color = ClaudeAmber,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable {
                                val fromFile = onReloadFileToken()
                                if (fromFile.isNotEmpty()) {
                                    tokenInput = fromFile
                                    localSavedNotice = "Đã nạp token từ filesDir/token (${fromFile.length} ký tự)"
                                } else {
                                    localSavedNotice = "Chưa tìm thấy tệp filesDir/token hoặc tệp đang rỗng"
                                }
                            }
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }

                if (localSavedNotice != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = localSavedNotice.orEmpty(),
                        color = StatusGreen,
                        fontSize = 12.sp,
                    )
                }

                Spacer(Modifier.height(16.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .clip(CardShape)
                        .background(ClaudeAmber)
                        .clickable(enabled = !checkingHealth) {
                            localSavedNotice = "Đã lưu cấu hình kết nối"
                            onSaveAndCheckHealth(urlInput, tokenInput)
                        },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    if (checkingHealth) {
                        SpinningRing(color = Color(0xFF0B0C0E), size = 18.dp, stroke = 2.2.dp)
                    } else {
                        LineIcon(Ic.REFRESH, Color(0xFF0B0C0E), size = 17.dp, stroke = 2.2.dp)
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (checkingHealth) "Đang kiểm tra kết nối…" else "Kiểm tra kết nối",
                        color = Color(0xFF0B0C0E),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }

            // Card 2: Kết quả GET /api/health & Danh sách Agent
            Column(
                modifier = Modifier
                    .widthIn(max = 680.dp)
                    .surfaceCard(radius = CardRadius, bg = CardSurface)
                    .padding(18.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "TRẠNG THÁI DAEMON & AGENT",
                        color = TextMuted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.6.sp,
                        modifier = Modifier.weight(1f),
                    )
                    if (healthStatus != null) {
                        val badgeColor = if (healthStatus.ok) StatusGreen else DangerRed
                        Row(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(badgeColor.copy(alpha = 0.14f))
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            StatusDot(badgeColor, size = 7.dp)
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = if (healthStatus.ok) {
                                    "Kết nối tốt · v${healthStatus.version}"
                                } else {
                                    "Lỗi kết nối"
                                },
                                color = badgeColor,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }

                if (healthStatus?.error != null) {
                    Spacer(Modifier.height(10.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .surfaceCard(
                                radius = 10.dp,
                                bg = DangerRed.copy(alpha = 0.12f),
                                borderColor = DangerRed.copy(alpha = 0.4f),
                            )
                            .padding(12.dp),
                    ) {
                        Text(
                            text = healthStatus.error,
                            color = DangerRed,
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))

                val agents = healthStatus?.agents ?: DaemonApi.defaultAgents
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    agents.forEach { agent ->
                        val vis = agentVisualFor(agent.id)
                        val isReady = agent.available && agent.loggedIn
                        val isNotLoggedIn = agent.available && !agent.loggedIn
                        val loginCmd = vis.loginCommand ?: agent.id

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .surfaceCard(radius = 11.dp, bg = CodeSurface)
                                .padding(horizontal = 14.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            StatusDot(
                                color = when {
                                    isReady -> vis.tint
                                    isNotLoggedIn -> StatusAmber
                                    else -> TextMuted.copy(alpha = 0.4f)
                                },
                                size = 8.dp,
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = agent.name,
                                        color = if (agent.available) TextPrimary else TextMuted,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    if (agent.version.isNotEmpty()) {
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            text = "v${agent.version}",
                                            color = TextMuted,
                                            fontSize = 11.sp,
                                            fontFamily = FontFamily.Monospace,
                                        )
                                    }
                                }
                                Text(
                                    text = if (isNotLoggedIn) {
                                        "Chưa đăng nhập · user thanh: $loginCmd"
                                    } else {
                                        "ID: ${agent.id}"
                                    },
                                    color = if (isNotLoggedIn) StatusAmber else TextMuted,
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                )
                            }
                            when {
                                isReady -> {
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(7.dp))
                                            .background(StatusGreen.copy(alpha = 0.14f))
                                            .padding(horizontal = 9.dp, vertical = 4.dp),
                                    ) {
                                        Text(
                                            text = "Sẵn sàng",
                                            color = StatusGreen,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }
                                isNotLoggedIn -> {
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(7.dp))
                                            .background(StatusAmber.copy(alpha = 0.14f))
                                            .padding(horizontal = 9.dp, vertical = 4.dp),
                                    ) {
                                        Text(
                                            text = "Chưa đăng nhập",
                                            color = StatusAmber,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }
                                else -> {
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(7.dp))
                                            .background(Hairline)
                                            .padding(horizontal = 9.dp, vertical = 4.dp),
                                    ) {
                                        Text(
                                            text = "Chưa cài",
                                            color = TextMuted,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Card 3: Chính sách phê duyệt
            Column(
                modifier = Modifier
                    .widthIn(max = 680.dp)
                    .surfaceCard(radius = CardRadius, bg = CardSurface)
                    .padding(18.dp),
            ) {
                Text(
                    text = "MỨC ĐỘ PHÊ DUYỆT",
                    color = TextMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.6.sp,
                )
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .surfaceCard(
                            radius = 12.dp,
                            bg = ElevatedSurface,
                            borderColor = ClaudeAmber.copy(alpha = 0.45f),
                        )
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconTile(Ic.SHIELD_ALERT, ClaudeAmber, boxSize = 38.dp, radius = 10.dp, iconSize = 19.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "Dễ (chỉ hỏi việc nguy hiểm)",
                            color = TextPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = "Tự động cho phép đọc cây giao diện, chụp màn hình, chạm/vuốt, mở ứng dụng thường và lệnh đọc. Luôn hỏi xác nhận khi chạy root_shell, settings_put hoặc lệnh hệ thống rủi ro cao.",
                            color = TextSecondary,
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                        )
                    }
                }
            }
        }
    }
}
