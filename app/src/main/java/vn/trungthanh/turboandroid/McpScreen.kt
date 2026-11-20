package vn.trungthanh.turboandroid

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun McpScreen(
    daemonUrl: String,
    daemonToken: String,
    daemonSettings: DaemonSettings? = null,
    onUpdateDaemonSettings: ((DaemonSettings) -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    var servers by remember { mutableStateOf<List<McpServerItem>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var errorNotice by remember { mutableStateOf<String?>(null) }
    var statusNotice by remember { mutableStateOf<String?>(null) }
    var fallbackSettings by remember { mutableStateOf(DaemonSettings()) }
    var browserRefreshTick by remember { mutableIntStateOf(0) }

    val effectiveSettings = daemonSettings ?: fallbackSettings

    val testingMap = remember { mutableStateMapOf<String, Boolean>() }
    val testResults = remember { mutableStateMapOf<String, McpTestResult>() }

    var showAddDialog by rememberSaveable { mutableStateOf(false) }
    var editingServer by remember { mutableStateOf<McpServerItem?>(null) }
    var deletingServer by remember { mutableStateOf<McpServerItem?>(null) }

    fun loadServers() {
        loading = true
        errorNotice = null
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.fetchMcpServers(daemonUrl, daemonToken)
            }
            loading = false
            res.onSuccess { list ->
                servers = list
            }.onFailure { err ->
                errorNotice = "Không tải được danh sách MCP: ${err.message}"
            }
        }
    }

    LaunchedEffect(daemonUrl, daemonToken) {
        loadServers()
        if (daemonSettings == null) {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.fetchSettings(daemonUrl, daemonToken)
            }
            res.onSuccess { fallbackSettings = it }
        }
    }

    fun toggleBrowserBridgeEnabled(newEnabled: Boolean) {
        val optimistic = effectiveSettings.copy(browserEnabled = newEnabled)
        fallbackSettings = optimistic
        onUpdateDaemonSettings?.invoke(optimistic)
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.updateSettings(
                    baseUrl = daemonUrl,
                    token = daemonToken,
                    browserEnabled = newEnabled,
                )
            }
            res.onSuccess { updated ->
                fallbackSettings = updated
                onUpdateDaemonSettings?.invoke(updated)
                browserRefreshTick++
            }.onFailure { err ->
                errorNotice = "Không cập nhật được trạng thái cầu nối trình duyệt: ${err.message}"
            }
        }
    }

    fun toggleServerEnabled(server: McpServerItem, newEnabled: Boolean) {
        if (server.locked || server.readOnly) return
        servers = servers.map {
            if (it.name == server.name && !it.readOnly) it.copy(enabled = newEnabled) else it
        }
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.updateMcpServer(
                    baseUrl = daemonUrl,
                    token = daemonToken,
                    name = server.name,
                    enabled = newEnabled,
                )
            }
            res.onFailure { err ->
                errorNotice = "Không cập nhật được trạng thái ${server.name}: ${err.message}"
                loadServers()
            }
        }
    }

    fun runServerTest(server: McpServerItem) {
        if (testingMap[server.name] == true) return
        testingMap[server.name] = true
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.testMcpServer(daemonUrl, daemonToken, server.name)
            }
            testingMap[server.name] = false
            res.onSuccess { result ->
                testResults[server.name] = result
            }.onFailure { err ->
                testResults[server.name] = McpTestResult(
                    ok = false,
                    tools = emptyList(),
                    error = err.message ?: "Lỗi kết nối máy chủ MCP",
                )
            }
        }
    }

    fun confirmDelete(server: McpServerItem) {
        deletingServer = null
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.deleteMcpServer(daemonUrl, daemonToken, server.name)
            }
            res.onSuccess {
                statusNotice = "Đã xoá máy chủ MCP: ${server.name}"
                loadServers()
            }.onFailure { err ->
                errorNotice = "Xoá thất bại: ${err.message}"
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBg),
    ) {
        // Top Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(58.dp)
                .background(PanelBg)
                .padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconTile(Ic.PLUG, ClaudeAmber, boxSize = 36.dp, radius = 10.dp, iconSize = 18.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = "Máy chủ MCP (Model Context Protocol)",
                    color = TextPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "/home/thanh/.turbo-android/mcp.json · Dùng chung cho các Agent",
                    color = TextSecondary,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Row(
                modifier = Modifier
                    .height(36.dp)
                    .surfaceCard(radius = 10.dp, bg = CardSurface)
                    .clickable(enabled = !loading) { loadServers() }
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (loading) {
                    SpinningRing(color = ClaudeAmber, size = 14.dp)
                } else {
                    LineIcon(Ic.REFRESH, TextPrimary, size = 15.dp)
                }
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "Làm mới",
                    color = TextPrimary,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            Spacer(Modifier.width(8.dp))

            Row(
                modifier = Modifier
                    .height(36.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(ClaudeAmber)
                    .clickable { showAddDialog = true }
                    .padding(horizontal = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LineIcon(Ic.PLUS, Color(0xFF0B0C0E), size = 15.dp, stroke = 2.2.dp)
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "Thêm MCP",
                    color = Color(0xFF0B0C0E),
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        HDivider()

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (errorNotice != null) {
                Box(
                    modifier = Modifier
                        .widthIn(max = 820.dp)
                        .fillMaxWidth()
                        .surfaceCard(
                            radius = 12.dp,
                            bg = DangerRed.copy(alpha = 0.12f),
                            borderColor = DangerRed.copy(alpha = 0.45f),
                        )
                        .padding(14.dp),
                ) {
                    Text(text = errorNotice.orEmpty(), color = DangerRed, fontSize = 13.sp)
                }
            }
            if (statusNotice != null) {
                Box(
                    modifier = Modifier
                        .widthIn(max = 820.dp)
                        .fillMaxWidth()
                        .surfaceCard(
                            radius = 12.dp,
                            bg = StatusGreen.copy(alpha = 0.12f),
                            borderColor = StatusGreen.copy(alpha = 0.4f),
                        )
                        .padding(14.dp),
                ) {
                    Text(text = statusNotice.orEmpty(), color = StatusGreen, fontSize = 13.sp)
                }
            }

            BrowserCdpBridgeCard(
                daemonUrl = daemonUrl,
                daemonToken = daemonToken,
                browserEnabled = effectiveSettings.browserEnabled,
                refreshTrigger = browserRefreshTick,
                sectionEyebrow = "TURBO-BROWSER-MCP (CẦU NỐI TRÌNH DUYỆT CDP)",
                onToggleBrowserEnabled = { enabled -> toggleBrowserBridgeEnabled(enabled) },
                modifier = Modifier
                    .widthIn(max = 820.dp)
                    .fillMaxWidth(),
            )

            servers.forEach { server ->
                McpServerCard(
                    server = server,
                    isTesting = testingMap[server.name] == true,
                    testResult = testResults[server.name],
                    onToggleEnabled = { enabled -> toggleServerEnabled(server, enabled) },
                    onTest = { runServerTest(server) },
                    onEdit = { editingServer = server },
                    onDelete = { deletingServer = server },
                )
            }
        }
    }

    if (showAddDialog || editingServer != null) {
        val currentEdit = editingServer
        McpServerFormDialog(
            initialServer = currentEdit,
            onSave = { name, cmd, args, env, url, enabled, agents ->
                showAddDialog = false
                editingServer = null
                scope.launch {
                    val res = withContext(Dispatchers.IO) {
                        if (currentEdit == null) {
                            DaemonApi.addMcpServer(
                                baseUrl = daemonUrl,
                                token = daemonToken,
                                name = name,
                                command = cmd,
                                args = args,
                                env = env,
                                url = url,
                                enabled = enabled,
                                agents = agents,
                            )
                        } else {
                            DaemonApi.updateMcpServer(
                                baseUrl = daemonUrl,
                                token = daemonToken,
                                name = currentEdit.name,
                                command = cmd,
                                args = args,
                                env = env,
                                url = url,
                                enabled = enabled,
                                agents = agents,
                            )
                        }
                    }
                    res.onSuccess {
                        statusNotice = if (currentEdit == null) {
                            "Đã thêm máy chủ MCP: $name"
                        } else {
                            "Đã cập nhật máy chủ MCP: ${currentEdit.name}"
                        }
                        loadServers()
                    }.onFailure { err ->
                        errorNotice = "Lưu máy chủ MCP thất bại: ${err.message}"
                    }
                }
            },
            onDismiss = {
                showAddDialog = false
                editingServer = null
            },
        )
    }

    if (deletingServer != null) {
        val target = deletingServer!!
        ConfirmActionDialog(
            title = "Xoá máy chủ MCP \"${target.name}\"?",
            message = "Cấu hình máy chủ MCP \"${target.name}\" sẽ bị xoá khỏi /home/thanh/.turbo-android/mcp.json.",
            confirmLabel = "Xoá MCP",
            isDanger = true,
            onConfirm = { confirmDelete(target) },
            onDismiss = { deletingServer = null },
        )
    }
}

@Composable
private fun McpServerCard(
    server: McpServerItem,
    isTesting: Boolean,
    testResult: McpTestResult?,
    onToggleEnabled: (Boolean) -> Unit,
    onTest: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    Column(
        modifier = Modifier
            .widthIn(max = 820.dp)
            .fillMaxWidth()
            .surfaceCard(
                radius = CardRadius,
                bg = CardSurface,
                borderColor = if (server.locked) ClaudeAmber.copy(alpha = 0.45f) else Hairline,
            )
            .padding(16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconTile(
                d = if (server.locked) Ic.LOCK else Ic.PLUG,
                color = if (server.enabled) ClaudeAmber else TextMuted,
                boxSize = 38.dp,
                radius = 10.dp,
                iconSize = 18.dp,
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = server.name,
                        color = TextPrimary,
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                    )
                    if (server.sourceLabel.isNotEmpty()) {
                        Spacer(Modifier.width(8.dp))
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(
                                    if (server.locked) ClaudeAmber.copy(alpha = 0.16f) else CodeSurface,
                                )
                                .border(
                                    1.dp,
                                    if (server.locked) ClaudeAmber.copy(alpha = 0.45f) else Hairline,
                                    RoundedCornerShape(6.dp),
                                )
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = server.sourceLabel,
                                color = if (server.locked) ClaudeAmber else TextMuted,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(3.dp))
                val endpointSummary = when {
                    server.url.isNotEmpty() -> "URL: ${server.url}"
                    server.command.isNotEmpty() -> {
                        val argsText = server.args.joinToString(" ")
                        "$ ${server.command} $argsText".trim()
                    }
                    else -> "Tích hợp nội bộ (Built-in Android MCP)"
                }
                Text(
                    text = endpointSummary,
                    color = TextSecondary,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Spacer(Modifier.width(10.dp))
            AppSwitch(
                checked = server.enabled,
                onCheckedChange = onToggleEnabled,
                enabled = !server.locked && !server.readOnly,
            )
        }

        Spacer(Modifier.height(12.dp))

        // Agents chips + Action buttons ("Thử", "Sửa", "Xoá")
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                server.agents.forEach { agentId ->
                    AgentTagChip(agentId = agentId, selected = server.enabled)
                }
                if (server.env.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(CodeSurface)
                            .border(1.dp, Hairline, RoundedCornerShape(6.dp))
                            .padding(horizontal = 7.dp, vertical = 3.dp),
                    ) {
                        Text(
                            text = "${server.env.size} ENV",
                            color = TextMuted,
                            fontSize = 10.5.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                }
            }

            Spacer(Modifier.width(8.dp))

            // Nút "Thử" (POST /api/mcp/:name/test)
            Row(
                modifier = Modifier
                    .height(34.dp)
                    .surfaceCard(
                        radius = 9.dp,
                        bg = ElevatedSurface,
                        borderColor = ClaudeAmber.copy(alpha = 0.45f),
                    )
                    .clickable(enabled = !isTesting, onClick = onTest)
                    .padding(horizontal = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (isTesting) {
                    SpinningRing(color = ClaudeAmber, size = 13.dp)
                } else {
                    LineIcon(Ic.PLAY, ClaudeAmber, size = 13.dp)
                }
                Spacer(Modifier.width(5.dp))
                Text(
                    text = if (isTesting) "Đang thử…" else "Thử",
                    color = TextPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            if (!server.locked && !server.readOnly) {
                Spacer(Modifier.width(6.dp))
                Box(
                    modifier = Modifier
                        .height(34.dp)
                        .surfaceCard(radius = 9.dp, bg = ElevatedSurface)
                        .clickable(onClick = onEdit)
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    LineIcon(Ic.EDIT, TextSecondary, size = 14.dp)
                }
                Spacer(Modifier.width(6.dp))
                Box(
                    modifier = Modifier
                        .height(34.dp)
                        .surfaceCard(
                            radius = 9.dp,
                            bg = DangerRed.copy(alpha = 0.12f),
                            borderColor = DangerRed.copy(alpha = 0.35f),
                        )
                        .clickable(onClick = onDelete)
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    LineIcon(Ic.TRASH, DangerRed, size = 14.dp)
                }
            }
        }

        // Kết quả kiểm thử tools/list
        if (testResult != null) {
            Spacer(Modifier.height(10.dp))
            val resColor = if (testResult.ok) StatusGreen else DangerRed
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .surfaceCard(
                        radius = 10.dp,
                        bg = resColor.copy(alpha = 0.1f),
                        borderColor = resColor.copy(alpha = 0.38f),
                    )
                    .padding(11.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StatusDot(resColor, size = 7.dp)
                    Spacer(Modifier.width(7.dp))
                    Text(
                        text = if (testResult.ok) {
                            "Kết nối thành công · ${testResult.tools.size} công cụ (tools/list)"
                        } else {
                            "Kiểm thử thất bại"
                        },
                        color = resColor,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                if (testResult.error != null) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = testResult.error,
                        color = DangerRed,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                } else if (testResult.tools.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = testResult.tools.joinToString(", "),
                        color = TextPrimary,
                        fontSize = 11.5.sp,
                        fontFamily = FontFamily.Monospace,
                        lineHeight = 17.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun McpServerFormDialog(
    initialServer: McpServerItem?,
    onSave: (
        name: String,
        command: String,
        args: List<String>,
        env: Map<String, String>,
        url: String,
        enabled: Boolean,
        agents: List<String>,
    ) -> Unit,
    onDismiss: () -> Unit,
) {
    val isEdit = initialServer != null
    var name by rememberSaveable(initialServer?.name) {
        mutableStateOf(initialServer?.name.orEmpty())
    }
    var useUrlMode by rememberSaveable(initialServer?.name) {
        mutableStateOf(initialServer?.url?.isNotEmpty() == true && initialServer.command.isEmpty())
    }
    var command by rememberSaveable(initialServer?.name) {
        mutableStateOf(initialServer?.command.orEmpty())
    }
    var argsText by rememberSaveable(initialServer?.name) {
        mutableStateOf(initialServer?.args?.joinToString("\n").orEmpty())
    }
    var envText by rememberSaveable(initialServer?.name) {
        mutableStateOf(
            initialServer?.env?.entries?.joinToString("\n") { "${it.key}=${it.value}" }.orEmpty(),
        )
    }
    var url by rememberSaveable(initialServer?.name) {
        mutableStateOf(initialServer?.url.orEmpty())
    }
    var enabled by rememberSaveable(initialServer?.name) {
        mutableStateOf(initialServer?.enabled ?: true)
    }
    var selectedAgents by remember(initialServer?.name) {
        mutableStateOf(
            initialServer?.agents?.toSet() ?: setOf("claude", "codex", "agy", "opencode"),
        )
    }

    val allAgents = listOf("claude", "codex", "agy", "opencode")

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .surfaceCard(radius = 18.dp, bg = PanelBg)
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconTile(Ic.PLUG, ClaudeAmber, boxSize = 36.dp, radius = 10.dp, iconSize = 18.dp)
                Spacer(Modifier.width(10.dp))
                Text(
                    text = if (isEdit) "Sửa máy chủ MCP: ${initialServer?.name}" else "Thêm máy chủ MCP mới",
                    color = TextPrimary,
                    fontSize = 16.sp,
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

            Spacer(Modifier.height(14.dp))

            // Tên máy chủ
            Text(
                text = "TÊN ĐỊNH DANH (NAME)",
                color = TextMuted,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(5.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(42.dp)
                    .surfaceCard(radius = 10.dp, bg = CodeSurface)
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (name.isEmpty()) {
                    Text(
                        text = "vd: filesystem, sqlite, github…",
                        color = TextMuted,
                        fontSize = 13.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                }
                BasicTextField(
                    value = name,
                    onValueChange = { if (!isEdit) name = it },
                    enabled = !isEdit,
                    singleLine = true,
                    textStyle = TextStyle(
                        color = if (isEdit) TextMuted else TextPrimary,
                        fontSize = 13.5.sp,
                        fontFamily = FontFamily.Monospace,
                    ),
                    cursorBrush = SolidColor(ClaudeAmber),
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Spacer(Modifier.height(12.dp))

            // Chế độ kết nối: Command vs URL
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val cmdActive = !useUrlMode
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(36.dp)
                        .surfaceCard(
                            radius = 9.dp,
                            bg = if (cmdActive) ClaudeAmber.copy(alpha = 0.16f) else CardSurface,
                            borderColor = if (cmdActive) ClaudeAmber.copy(alpha = 0.55f) else Hairline,
                        )
                        .clickable { useUrlMode = false },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Lệnh Stdio (Command)",
                        color = if (cmdActive) ClaudeAmber else TextSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                val urlActive = useUrlMode
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(36.dp)
                        .surfaceCard(
                            radius = 9.dp,
                            bg = if (urlActive) ClaudeAmber.copy(alpha = 0.16f) else CardSurface,
                            borderColor = if (urlActive) ClaudeAmber.copy(alpha = 0.55f) else Hairline,
                        )
                        .clickable { useUrlMode = true },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Đường dẫn URL (HTTP/SSE)",
                        color = if (urlActive) ClaudeAmber else TextSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            if (!useUrlMode) {
                Text(
                    text = "LỆNH THỰC THI (COMMAND)",
                    color = TextMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(5.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(42.dp)
                        .surfaceCard(radius = 10.dp, bg = CodeSurface)
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (command.isEmpty()) {
                        Text(
                            text = "vd: npx, node, python3…",
                            color = TextMuted,
                            fontSize = 13.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                    BasicTextField(
                        value = command,
                        onValueChange = { command = it },
                        singleLine = true,
                        textStyle = TextStyle(
                            color = TextPrimary,
                            fontSize = 13.sp,
                            fontFamily = FontFamily.Monospace,
                        ),
                        cursorBrush = SolidColor(ClaudeAmber),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                Spacer(Modifier.height(10.dp))

                Text(
                    text = "THAM SỐ (ARGS — MỖI DÒNG 1 THAM SỐ)",
                    color = TextMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(5.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 68.dp, max = 120.dp)
                        .surfaceCard(radius = 10.dp, bg = CodeSurface)
                        .padding(12.dp),
                    contentAlignment = Alignment.TopStart,
                ) {
                    if (argsText.isEmpty()) {
                        Text(
                            text = "-y\n@modelcontextprotocol/server-filesystem\n/home/thanh",
                            color = TextMuted,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                    BasicTextField(
                        value = argsText,
                        onValueChange = { argsText = it },
                        textStyle = TextStyle(
                            color = TextPrimary,
                            fontSize = 12.5.sp,
                            lineHeight = 18.sp,
                            fontFamily = FontFamily.Monospace,
                        ),
                        cursorBrush = SolidColor(ClaudeAmber),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                Spacer(Modifier.height(10.dp))

                Text(
                    text = "BIẾN MÔI TRƯỜNG (ENV — KEY=VALUE MỖI DÒNG)",
                    color = TextMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(5.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 58.dp, max = 110.dp)
                        .surfaceCard(radius = 10.dp, bg = CodeSurface)
                        .padding(12.dp),
                    contentAlignment = Alignment.TopStart,
                ) {
                    if (envText.isEmpty()) {
                        Text(
                            text = "API_KEY=xxx\nDEBUG=true",
                            color = TextMuted,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                    BasicTextField(
                        value = envText,
                        onValueChange = { envText = it },
                        textStyle = TextStyle(
                            color = TextPrimary,
                            fontSize = 12.5.sp,
                            lineHeight = 18.sp,
                            fontFamily = FontFamily.Monospace,
                        ),
                        cursorBrush = SolidColor(ClaudeAmber),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            } else {
                Text(
                    text = "ĐỊA CHỈ URL MÁY CHỦ MCP",
                    color = TextMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(5.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(42.dp)
                        .surfaceCard(radius = 10.dp, bg = CodeSurface)
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (url.isEmpty()) {
                        Text(
                            text = "http://127.0.0.1:3001/sse",
                            color = TextMuted,
                            fontSize = 13.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                    BasicTextField(
                        value = url,
                        onValueChange = { url = it },
                        singleLine = true,
                        textStyle = TextStyle(
                            color = TextPrimary,
                            fontSize = 13.sp,
                            fontFamily = FontFamily.Monospace,
                        ),
                        cursorBrush = SolidColor(ClaudeAmber),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            // Chọn các Agent áp dụng
            Text(
                text = "ÁP DỤNG CHO AGENT",
                color = TextMuted,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                allAgents.forEach { ag ->
                    val checked = ag in selectedAgents
                    AgentTagChip(
                        agentId = ag,
                        selected = checked,
                        onClick = {
                            selectedAgents = if (checked && selectedAgents.size > 1) {
                                selectedAgents - ag
                            } else {
                                selectedAgents + ag
                            }
                        },
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Kích hoạt máy chủ này ngay",
                    color = TextPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f),
                )
                AppSwitch(
                    checked = enabled,
                    onCheckedChange = { enabled = it },
                )
            }

            Spacer(Modifier.height(18.dp))

            val canSave = name.trim().isNotEmpty() &&
                ((!useUrlMode && command.trim().isNotEmpty()) || (useUrlMode && url.trim().isNotEmpty()))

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
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(42.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(if (canSave) ClaudeAmber else CardSurface)
                        .clickable(enabled = canSave) {
                            val parsedArgs = if (useUrlMode) {
                                emptyList()
                            } else {
                                argsText.lines().map { it.trim() }.filter { it.isNotEmpty() }
                            }
                            val parsedEnv = linkedMapOf<String, String>()
                            if (!useUrlMode) {
                                envText.lines().forEach { line ->
                                    val clean = line.trim()
                                    val eq = clean.indexOf('=')
                                    if (eq > 0) {
                                        val k = clean.substring(0, eq).trim()
                                        val v = clean.substring(eq + 1).trim()
                                        if (k.isNotEmpty()) parsedEnv[k] = v
                                    }
                                }
                            }
                            onSave(
                                name.trim(),
                                if (useUrlMode) "" else command.trim(),
                                parsedArgs,
                                parsedEnv,
                                if (useUrlMode) url.trim() else "",
                                enabled,
                                allAgents.filter { it in selectedAgents },
                            )
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Lưu cấu hình",
                        color = if (canSave) Color(0xFF0B0C0E) else TextMuted,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }
}
