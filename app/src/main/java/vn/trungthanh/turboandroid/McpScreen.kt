package vn.trungthanh.turboandroid

import androidx.compose.foundation.background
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun McpScreen(
    daemonUrl: String,
    daemonToken: String,
) {
    val scope = rememberCoroutineScope()
    var servers by remember { mutableStateOf<List<McpServerItem>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var statusNotice by remember { mutableStateOf<String?>(null) }

    val testingMap = remember { mutableStateMapOf<String, Boolean>() }
    val testResults = remember { mutableStateMapOf<String, McpTestResult>() }
    // Lỗi của từng hàng (bật/tắt, xoá): hiện ngay dưới hàng đó, có "Thử lại".
    val rowErrors = remember { mutableStateMapOf<String, String>() }
    val rowRetries = remember { mutableStateMapOf<String, () -> Unit>() }

    // Biểu mẫu: giữ qua xoay màn và khi chuyển màn (chỉ lưu tên máy chủ đang sửa).
    var showAddDialog by rememberSaveable { mutableStateOf(false) }
    var editingServerName by rememberSaveable { mutableStateOf<String?>(null) }
    var deletingServerName by rememberSaveable { mutableStateOf<String?>(null) }
    var formSaving by remember { mutableStateOf(false) }
    var formError by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(statusNotice) {
        val n = statusNotice ?: return@LaunchedEffect
        delay(4000)
        if (statusNotice == n) statusNotice = null
    }

    fun loadServers() {
        loading = true
        loadError = null
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.fetchMcpServers(daemonUrl, daemonToken)
            }
            loading = false
            res.onSuccess { list ->
                servers = list
            }.onFailure { err ->
                loadError = "Không tải được danh sách MCP: ${err.message ?: "lỗi kết nối"}"
            }
        }
    }

    LaunchedEffect(daemonUrl, daemonToken) {
        loadServers()
    }

    fun clearRowError(name: String) {
        rowErrors.remove(name)
        rowRetries.remove(name)
    }

    fun toggleServerEnabled(server: McpServerItem, newEnabled: Boolean) {
        if (server.locked || server.readOnly) return
        val previousEnabled = server.enabled
        clearRowError(server.name)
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
                // Công tắc bật lại vị trí cũ; lỗi hiện ngay dưới hàng.
                servers = servers.map {
                    if (it.name == server.name && !it.readOnly) it.copy(enabled = previousEnabled) else it
                }
                rowErrors[server.name] =
                    "Không ${if (newEnabled) "bật" else "tắt"} được (${err.message ?: "lỗi kết nối"}). Đã trả lại trạng thái cũ."
                rowRetries[server.name] = {
                    servers.firstOrNull { it.name == server.name }?.let { toggleServerEnabled(it, newEnabled) }
                }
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
        deletingServerName = null
        clearRowError(server.name)
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.deleteMcpServer(daemonUrl, daemonToken, server.name)
            }
            res.onSuccess {
                statusNotice = "Đã xoá máy chủ MCP: ${server.name}"
                loadServers()
            }.onFailure { err ->
                rowErrors[server.name] = "Không xoá được: ${err.message ?: "lỗi kết nối"}"
                rowRetries[server.name] = { confirmDelete(server) }
            }
        }
    }

    fun openAddDialog() {
        editingServerName = null
        formError = null
        showAddDialog = true
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBg),
    ) {
        ScreenTopBar(
            title = "MCP",
            modifier = Modifier.padding(horizontal = 12.dp),
            subtitle = "/home/thanh/.turbo-android/mcp.json",
            subtitleMono = true,
            actions = {
                if (loading) {
                    Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                        SpinningRing(color = TextSecondary, size = 16.dp)
                    }
                } else {
                    AppIconButton(Ic.REFRESH, onClick = { loadServers() }, contentDescription = "Tải lại danh sách MCP")
                }
                Spacer(Modifier.width(8.dp))
                AppButton(
                    label = "Thêm máy chủ",
                    onClick = { openAddDialog() },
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
                .padding(horizontal = 24.dp, vertical = 12.dp),
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 760.dp)
                    .fillMaxWidth(),
            ) {
                val err = loadError
                if (err != null) {
                    Spacer(Modifier.height(8.dp))
                    InlineNotice(
                        text = err,
                        kind = NoticeKind.Error,
                        onDismiss = { loadError = null },
                        action = {
                            AppButton(label = "Thử lại", onClick = { loadServers() }, kind = ButtonKind.Ghost, compact = true)
                        },
                    )
                }
                val status = statusNotice
                if (status != null) {
                    Spacer(Modifier.height(8.dp))
                    InlineNotice(text = status, kind = NoticeKind.Success)
                }

                if (!loading && servers.isEmpty() && loadError == null) {
                    EmptyState(
                        title = "Thêm máy chủ MCP đầu tiên",
                        hint = "Máy chủ MCP cho agent dùng thêm công cụ bên ngoài.",
                        icon = Ic.PLUG,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 32.dp),
                        action = {
                            AppButton(
                                label = "Thêm máy chủ",
                                onClick = { openAddDialog() },
                                kind = ButtonKind.Tonal,
                                icon = Ic.PLUS,
                            )
                        },
                    )
                }

                servers.forEachIndexed { index, server ->
                    if (index > 0) HDivider()
                    McpServerRow(
                        server = server,
                        isTesting = testingMap[server.name] == true,
                        testResult = testResults[server.name],
                        rowError = rowErrors[server.name],
                        onRetryRowError = rowRetries[server.name],
                        onDismissRowError = { clearRowError(server.name) },
                        onToggleEnabled = { enabled -> toggleServerEnabled(server, enabled) },
                        onTest = { runServerTest(server) },
                        onEdit = {
                            formError = null
                            showAddDialog = false
                            editingServerName = server.name
                        },
                        onDelete = { deletingServerName = server.name },
                    )
                }
            }
        }
    }

    val currentEdit = editingServerName?.let { n -> servers.firstOrNull { it.name == n } }
    if (showAddDialog || currentEdit != null) {
        fun closeForm() {
            if (formSaving) return
            showAddDialog = false
            editingServerName = null
            formError = null
        }
        McpServerFormDialog(
            initialServer = currentEdit,
            saving = formSaving,
            saveError = formError,
            onSave = { name, cmd, args, env, url, enabled, agents ->
                if (!formSaving) {
                    formSaving = true
                    formError = null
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
                        formSaving = false
                        res.onSuccess {
                            // Chỉ đóng biểu mẫu khi daemon đã lưu xong.
                            showAddDialog = false
                            editingServerName = null
                            formError = null
                            statusNotice = if (currentEdit == null) {
                                "Đã thêm máy chủ MCP: $name"
                            } else {
                                "Đã cập nhật máy chủ MCP: ${currentEdit.name}"
                            }
                            loadServers()
                        }.onFailure { e ->
                            // Giữ nguyên biểu mẫu và chữ đã nhập; lỗi hiện trong hộp thoại.
                            formError = "Không lưu được: ${e.message ?: "lỗi kết nối"}"
                        }
                    }
                }
            },
            onDismiss = { closeForm() },
        )
    }

    val deleting = deletingServerName?.let { n -> servers.firstOrNull { it.name == n } }
    if (deleting != null) {
        ConfirmActionDialog(
            title = "Xoá máy chủ MCP \"${deleting.name}\"?",
            message = "Cấu hình máy chủ MCP \"${deleting.name}\" sẽ bị xoá khỏi /home/thanh/.turbo-android/mcp.json.",
            confirmLabel = "Xoá máy chủ",
            isDanger = true,
            onConfirm = { confirmDelete(deleting) },
            onDismiss = { deletingServerName = null },
        )
    }
}

/** Một máy chủ MCP: hàng phẳng, các hàng ngăn nhau bằng đường kẻ. */
@Composable
private fun McpServerRow(
    server: McpServerItem,
    isTesting: Boolean,
    testResult: McpTestResult?,
    rowError: String?,
    onRetryRowError: (() -> Unit)?,
    onDismissRowError: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onTest: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    var showAllTools by rememberSaveable(server.name) { mutableStateOf(false) }
    val editable = !server.locked && !server.readOnly

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = server.name,
                        color = TextPrimary,
                        fontSize = TextSize.body,
                        lineHeight = 20.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (server.locked) {
                        Spacer(Modifier.width(6.dp))
                        LineIcon(Ic.LOCK, TextMuted, size = 13.dp)
                    }
                    if (server.sourceLabel.isNotEmpty()) {
                        Spacer(Modifier.width(8.dp))
                        Badge(server.sourceLabel)
                    }
                }
                Spacer(Modifier.height(2.dp))
                val endpointSummary = when {
                    server.url.isNotEmpty() -> server.url
                    server.command.isNotEmpty() -> "${server.command} ${server.args.joinToString(" ")}".trim()
                    else -> ""
                }
                Text(
                    text = endpointSummary.ifEmpty { "Tích hợp sẵn" },
                    color = TextMuted,
                    fontSize = TextSize.caption,
                    lineHeight = 17.sp,
                    fontFamily = if (endpointSummary.isEmpty()) AppFont else MonoFont,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Spacer(Modifier.width(8.dp))

            // Kiểm tra kết nối (POST /api/mcp/:name/test): nút chữ, không dùng icon "chạy"
            AppButton(
                label = "Thử",
                onClick = onTest,
                kind = ButtonKind.Ghost,
                compact = true,
                loading = isTesting,
            )
            if (editable) {
                Box {
                    AppIconButton(
                        Ic.MORE_VERT,
                        onClick = { menuOpen = true },
                        contentDescription = "Thêm thao tác cho ${server.name}",
                    )
                    AppMenu(expanded = menuOpen, onDismiss = { menuOpen = false }) {
                        MenuRow(
                            label = "Sửa",
                            icon = Ic.EDIT,
                            onClick = {
                                menuOpen = false
                                onEdit()
                            },
                        )
                        MenuRow(
                            label = "Xoá",
                            icon = Ic.TRASH,
                            tint = DangerRed,
                            onClick = {
                                menuOpen = false
                                onDelete()
                            },
                        )
                    }
                }
            }
            Spacer(Modifier.width(8.dp))
            AppSwitch(
                checked = server.enabled,
                onCheckedChange = onToggleEnabled,
                enabled = editable,
            )
        }

        if (rowError != null) {
            Spacer(Modifier.height(8.dp))
            InlineNotice(
                text = rowError,
                kind = NoticeKind.Error,
                onDismiss = onDismissRowError,
                action = if (onRetryRowError != null) {
                    {
                        AppButton(label = "Thử lại", onClick = onRetryRowError, kind = ButtonKind.Ghost, compact = true)
                    }
                } else {
                    null
                },
            )
        }

        // Các agent được dùng máy chủ này + số biến môi trường
        if (server.agents.isNotEmpty() || server.env.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                server.agents.forEach { agentId ->
                    AgentTagChip(agentId = agentId, selected = server.enabled)
                }
                if (server.env.isNotEmpty()) {
                    Text(
                        text = "${server.env.size} biến môi trường",
                        color = TextMuted,
                        fontSize = TextSize.caption,
                    )
                }
            }
        }

        // Kết quả kiểm thử tools/list
        if (testResult != null) {
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                LineIcon(
                    if (testResult.ok) Ic.CHECK else Ic.INFO,
                    if (testResult.ok) StatusGreen else DangerRed,
                    size = 15.dp,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (testResult.ok) {
                        "Kết nối được · ${testResult.tools.size} công cụ"
                    } else {
                        "Không kết nối được"
                    },
                    color = TextPrimary,
                    fontSize = TextSize.body,
                )
            }
            if (testResult.error != null) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = testResult.error,
                    color = DangerRed,
                    fontSize = TextSize.caption,
                    lineHeight = 17.sp,
                    modifier = Modifier.padding(start = 23.dp),
                )
            } else if (testResult.tools.isNotEmpty()) {
                val limit = 8
                val hidden = testResult.tools.size - limit
                val shown = if (showAllTools || hidden <= 0) testResult.tools else testResult.tools.take(limit)
                Spacer(Modifier.height(4.dp))
                Text(
                    text = shown.joinToString(", "),
                    color = TextSecondary,
                    fontSize = TextSize.caption,
                    fontFamily = MonoFont,
                    lineHeight = 17.sp,
                    modifier = Modifier.padding(start = 23.dp),
                )
                if (hidden > 0) {
                    AppButton(
                        label = if (showAllTools) "Thu gọn" else "+$hidden công cụ",
                        onClick = { showAllTools = !showAllTools },
                        kind = ButtonKind.Ghost,
                        compact = true,
                        modifier = Modifier.padding(start = 11.dp),
                    )
                }
            }
        }
    }
}

/** Nhãn cho nhóm điều khiển không phải ô nhập (chip, ô đánh dấu); cùng kiểu nhãn của AppTextField. */
@Composable
private fun McpFormLabel(text: String) {
    Text(
        text = text,
        color = TextSecondary,
        fontSize = TextSize.body,
        lineHeight = 19.sp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier.padding(bottom = 6.dp),
    )
}

private val McpAllAgents = listOf("claude", "codex", "agy", "opencode")

@Composable
private fun McpServerFormDialog(
    initialServer: McpServerItem?,
    saving: Boolean,
    saveError: String?,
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
    // Nháp dài: Bundle chỉ giữ 8k ký tự đầu, phần đủ ở bộ nhớ tiến trình
    var envText by rememberSaveableDraft(initialServer?.name) {
        initialServer?.env?.entries?.joinToString("\n") { "${it.key}=${it.value}" }.orEmpty()
    }
    var url by rememberSaveable(initialServer?.name) {
        mutableStateOf(initialServer?.url.orEmpty())
    }
    var enabled by rememberSaveable(initialServer?.name) {
        mutableStateOf(initialServer?.enabled ?: true)
    }
    // Lưu dạng chuỗi "a,b" để Bundle giữ được khi xoay màn / chuyển màn.
    var selectedAgentsCsv by rememberSaveable(initialServer?.name) {
        mutableStateOf((initialServer?.agents ?: McpAllAgents).joinToString(","))
    }
    val selectedAgents = selectedAgentsCsv.split(',').filter { it.isNotEmpty() }.toSet()

    val canSave = !saving &&
        name.trim().isNotEmpty() &&
        selectedAgents.isNotEmpty() &&
        ((!useUrlMode && command.trim().isNotEmpty()) || (useUrlMode && url.trim().isNotEmpty()))

    AppDialog(
        title = if (isEdit) "Sửa máy chủ MCP" else "Thêm máy chủ MCP",
        onDismiss = onDismiss,
        maxWidth = 560.dp,
        dismissOnOutside = false,
        actions = {
            AppButton("Huỷ", onClick = onDismiss, kind = ButtonKind.Ghost, enabled = !saving)
            AppButton(
                label = "Lưu",
                onClick = {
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
                        McpAllAgents.filter { it in selectedAgents } +
                            selectedAgents.filterNot { it in McpAllAgents },
                    )
                },
                kind = ButtonKind.Primary,
                enabled = canSave,
                loading = saving,
            )
        },
    ) {
        Column(
            modifier = Modifier
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState()),
        ) {
            // Tên máy chủ: khi sửa thì chỉ đọc, hiện dạng chữ thường (không giống ô nhập)
            if (isEdit) {
                McpFormLabel("Tên")
                Text(
                    text = name,
                    color = TextPrimary,
                    fontSize = TextSize.body,
                    fontFamily = MonoFont,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                AppTextField(
                    value = name,
                    onValueChange = { name = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = "Tên",
                    placeholder = "filesystem",
                    mono = true,
                    enabled = !saving,
                )
            }

            Spacer(Modifier.height(16.dp))

            // Chế độ kết nối: lệnh stdio hay URL
            McpFormLabel("Kiểu kết nối")
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                ChoiceChip(label = "Chạy lệnh", selected = !useUrlMode, onClick = { useUrlMode = false })
                ChoiceChip(label = "URL", selected = useUrlMode, onClick = { useUrlMode = true })
            }

            Spacer(Modifier.height(16.dp))

            if (!useUrlMode) {
                AppTextField(
                    value = command,
                    onValueChange = { command = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = "Lệnh",
                    placeholder = "npx",
                    mono = true,
                )

                Spacer(Modifier.height(16.dp))

                AppTextField(
                    value = argsText,
                    onValueChange = { argsText = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 150.dp),
                    label = "Tham số, mỗi dòng một tham số",
                    placeholder = "-y\n@modelcontextprotocol/server-filesystem\n/home/thanh",
                    singleLine = false,
                    mono = true,
                    minHeight = 68.dp,
                )

                Spacer(Modifier.height(16.dp))

                AppTextField(
                    value = envText,
                    onValueChange = { envText = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 140.dp),
                    label = "Biến môi trường, mỗi dòng KEY=VALUE",
                    placeholder = "API_KEY=xxx\nDEBUG=true",
                    singleLine = false,
                    mono = true,
                    minHeight = 60.dp,
                )
            } else {
                AppTextField(
                    value = url,
                    onValueChange = { url = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = "URL máy chủ",
                    placeholder = "http://127.0.0.1:3001/sse",
                    mono = true,
                )
            }

            Spacer(Modifier.height(16.dp))

            // Chọn các agent áp dụng (chọn nhiều, có dấu tích)
            McpFormLabel("Dùng cho agent")
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                McpAllAgents.forEach { ag ->
                    val checked = ag in selectedAgents
                    val vis = agentVisualFor(ag)
                    ChoiceChip(
                        label = vis.shortBadge,
                        selected = checked,
                        dot = vis.tint,
                        icon = if (checked) Ic.CHECK else null,
                        onClick = {
                            val next = if (checked) selectedAgents - ag else selectedAgents + ag
                            selectedAgentsCsv = (McpAllAgents.filter { it in next } + next.filterNot { it in McpAllAgents })
                                .joinToString(",")
                        },
                    )
                }
            }
            Text(
                text = "Chọn ít nhất một agent",
                color = if (selectedAgents.isEmpty()) DangerRed else TextMuted,
                fontSize = TextSize.caption,
                lineHeight = 16.sp,
                modifier = Modifier.padding(top = 4.dp),
            )

            Spacer(Modifier.height(8.dp))

            // Chỉ có hiệu lực khi bấm Lưu nên dùng ô đánh dấu, không dùng công tắc
            AppCheckbox(
                checked = enabled,
                onCheckedChange = { enabled = it },
                label = "Bật máy chủ này",
            )
        }

        if (saveError != null) {
            Spacer(Modifier.height(12.dp))
            InlineNotice(text = saveError, kind = NoticeKind.Error)
        }
    }
}
