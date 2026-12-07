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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Thông báo gắn với một chỗ trên trang (ngay dưới điều khiển vừa thao tác). */
private data class AgentsInlineNotice(
    val text: String,
    val isError: Boolean,
    val retry: (() -> Unit)? = null,
)

/** Vị trí đặt thông báo trong thẻ agent: dưới hàng model hoặc dưới hàng nút hành động. */
private enum class AgentNoticeSlot { Model, Actions }

@Composable
fun AgentsScreen(
    daemonUrl: String,
    daemonToken: String,
    agents: List<AgentDetail>,
    loading: Boolean,
    selectedDefaultAgentId: String,
    daemonSettings: DaemonSettings = DaemonSettings(),
    onUpdateDaemonSettings: ((DaemonSettings) -> Unit)? = null,
    onRefresh: () -> Unit,
    onAgentsUpdated: (List<AgentDetail>) -> Unit,
    onSelectDefaultAgent: (String) -> Unit,
    onStartSessionWithAgent: (agentId: String, model: String) -> Unit,
    onOpenJob: (job: JobStatus, title: String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val latestAgents by rememberUpdatedState(agents)
    val latestDaemonSettings by rememberUpdatedState(daemonSettings)

    var busyAgentId by remember { mutableStateOf<String?>(null) }
    var pickerTargetAgentId by rememberSaveable { mutableStateOf<String?>(null) }
    var refreshingAgentModels by remember { mutableStateOf(false) }

    // Thông báo của khối tự thu gọn (hiện ngay dưới khối đó).
    var autoCompactNotice by remember { mutableStateOf<AgentsInlineNotice?>(null) }
    // Thông báo của một thẻ agent (một thông báo tại một thời điểm; thao tác mới xoá thông báo cũ).
    var cardNoticeAgentId by remember { mutableStateOf<String?>(null) }
    var cardNoticeSlot by remember { mutableStateOf(AgentNoticeSlot.Actions) }
    var cardNotice by remember { mutableStateOf<AgentsInlineNotice?>(null) }

    // Lần tải đầu: chưa có dữ liệu thì hiện hàng "Đang tải", không hiện dữ liệu mặc định như thật.
    var sawLoading by remember { mutableStateOf(false) }
    var firstLoadSettled by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        onRefresh()
    }
    LaunchedEffect(loading) {
        if (loading) {
            sawLoading = true
        } else {
            // Chưa thấy cờ `loading` bật lần nào: chờ một nhịp rồi mới kết luận là không tải được.
            if (!sawLoading) delay(1500)
            firstLoadSettled = true
        }
    }

    // Thông báo thành công tự ẩn sau 4 giây; lỗi giữ tới khi đóng hoặc thao tác tiếp.
    LaunchedEffect(autoCompactNotice) {
        val n = autoCompactNotice
        if (n != null && !n.isError) {
            delay(4000)
            if (autoCompactNotice === n) autoCompactNotice = null
        }
    }
    LaunchedEffect(cardNotice) {
        val n = cardNotice
        if (n != null && !n.isError) {
            delay(4000)
            if (cardNotice === n) cardNotice = null
        }
    }

    fun showCardNotice(agentId: String, slot: AgentNoticeSlot, notice: AgentsInlineNotice?) {
        cardNoticeAgentId = agentId
        cardNoticeSlot = slot
        cardNotice = notice
    }

    fun launchAgentJob(agent: AgentDetail, action: String) {
        if (busyAgentId != null) return
        busyAgentId = agent.id
        showCardNotice(agent.id, AgentNoticeSlot.Actions, null)
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                when (action) {
                    "install" -> DaemonApi.installAgent(daemonUrl, daemonToken, agent.id)
                    "update" -> DaemonApi.updateAgent(daemonUrl, daemonToken, agent.id)
                    else -> DaemonApi.loginAgent(daemonUrl, daemonToken, agent.id)
                }
            }
            busyAgentId = null
            res.onSuccess { job ->
                val title = when (action) {
                    "install" -> "Cài đặt ${agent.name}"
                    "update" -> "Cập nhật ${agent.name}"
                    else -> "Đăng nhập ${agent.name}"
                }
                onOpenJob(job, title)
            }.onFailure { err ->
                val what = when (action) {
                    "install" -> "cài đặt"
                    "update" -> "cập nhật"
                    else -> "đăng nhập"
                }
                showCardNotice(
                    agent.id,
                    AgentNoticeSlot.Actions,
                    AgentsInlineNotice(
                        text = "Không bắt đầu $what được: ${err.message ?: "lỗi kết nối"}",
                        isError = true,
                        retry = { launchAgentJob(agent, action) },
                    ),
                )
            }
        }
    }

    fun saveDefaultModelAndEffort(agentId: String, newModel: String, newEffort: String) {
        val clean = newModel.trim()
        if (clean.isEmpty()) return
        val cleanEffort = newEffort.trim().lowercase()
        val previous = latestAgents.firstOrNull { it.id.equals(agentId, ignoreCase = true) }
        val agentName = previous?.name ?: agentId
        showCardNotice(agentId, AgentNoticeSlot.Model, null)
        // Cập nhật lạc quan; lỗi thì trả lại model/mức suy nghĩ cũ của đúng agent này.
        onAgentsUpdated(
            latestAgents.map {
                if (it.id.equals(agentId, ignoreCase = true)) {
                    val mergedModels = if (clean in it.models) it.models else (listOf(clean) + it.models)
                    it.copy(
                        defaultModel = clean,
                        defaultEffort = cleanEffort.ifEmpty { it.defaultEffort },
                        models = mergedModels,
                    )
                } else {
                    it
                }
            },
        )
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.updateAgentDefaultModel(
                    baseUrl = daemonUrl,
                    token = daemonToken,
                    agentId = agentId,
                    defaultModel = clean,
                    defaultEffort = cleanEffort.takeIf { it.isNotEmpty() },
                )
            }
            res.onSuccess {
                val effLabel = if (cleanEffort.isNotEmpty()) " · ${effortLabelVi(cleanEffort)}" else ""
                showCardNotice(
                    agentId,
                    AgentNoticeSlot.Model,
                    AgentsInlineNotice(text = "Đã đặt mặc định cho $agentName: $clean$effLabel", isError = false),
                )
                onRefresh()
            }.onFailure { err ->
                if (previous != null) {
                    onAgentsUpdated(
                        latestAgents.map {
                            if (it.id.equals(agentId, ignoreCase = true)) {
                                it.copy(
                                    defaultModel = previous.defaultModel,
                                    defaultEffort = previous.defaultEffort,
                                    models = previous.models,
                                )
                            } else {
                                it
                            }
                        },
                    )
                }
                showCardNotice(
                    agentId,
                    AgentNoticeSlot.Model,
                    AgentsInlineNotice(
                        text = "Không lưu được model (${err.message ?: "lỗi kết nối"}). Đã trả lại lựa chọn cũ.",
                        isError = true,
                        retry = { saveDefaultModelAndEffort(agentId, clean, cleanEffort) },
                    ),
                )
            }
        }
    }

    fun patchAutoCompactSettings(
        newGlobal: AutoCompactConfig? = null,
        newByAgent: Map<String, AutoCompactConfig?>? = null,
    ) {
        val previous = latestDaemonSettings
        val mergedByAgent = if (newByAgent != null) {
            val map = previous.autoCompactByAgent.toMutableMap()
            for ((k, v) in newByAgent) {
                if (v == null) map.remove(k) else map[k] = v
            }
            map
        } else {
            previous.autoCompactByAgent
        }
        val optimistic = previous.copy(
            autoCompact = newGlobal ?: previous.autoCompact,
            autoCompactByAgent = mergedByAgent,
        )
        onUpdateDaemonSettings?.invoke(optimistic)
        autoCompactNotice = null
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.updateSettings(
                    baseUrl = daemonUrl,
                    token = daemonToken,
                    autoCompact = newGlobal,
                    autoCompactByAgent = newByAgent,
                )
            }
            res.onSuccess { updated ->
                onUpdateDaemonSettings?.invoke(updated)
                autoCompactNotice = AgentsInlineNotice(text = "Đã lưu cài đặt Tự thu gọn ngữ cảnh", isError = false)
            }.onFailure { err ->
                // Trả lại đúng phần vừa đổi (công tắc/thanh trượt bật lại vị trí cũ), giữ thay đổi khác.
                val current = latestDaemonSettings
                onUpdateDaemonSettings?.invoke(
                    current.copy(
                        autoCompact = if (newGlobal != null) previous.autoCompact else current.autoCompact,
                        autoCompactByAgent = if (newByAgent != null) {
                            previous.autoCompactByAgent
                        } else {
                            current.autoCompactByAgent
                        },
                    ),
                )
                autoCompactNotice = AgentsInlineNotice(
                    text = "Không lưu được (${err.message ?: "lỗi kết nối"}). Đã trả lại lựa chọn cũ.",
                    isError = true,
                    retry = { patchAutoCompactSettings(newGlobal = newGlobal, newByAgent = newByAgent) },
                )
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBg),
    ) {
        ScreenTopBar(
            title = "Agent",
            modifier = Modifier.padding(horizontal = 12.dp),
            actions = {
                if (loading) {
                    Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                        SpinningRing(color = TextSecondary, size = 16.dp)
                    }
                } else {
                    AppIconButton(Ic.REFRESH, onClick = onRefresh, contentDescription = "Tải lại danh sách agent")
                }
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
                SectionHeader("Tự thu gọn ngữ cảnh")
                Spacer(Modifier.height(8.dp))
                AutoCompactSettingsCard(
                    globalConfig = daemonSettings.autoCompact,
                    byAgentConfig = daemonSettings.autoCompactByAgent,
                    onUpdateGlobal = { cfg -> patchAutoCompactSettings(newGlobal = cfg) },
                    onUpdateByAgent = { map -> patchAutoCompactSettings(newByAgent = map) },
                )
                autoCompactNotice?.let { n ->
                    Spacer(Modifier.height(8.dp))
                    AgentsNoticeView(notice = n, onDismiss = { autoCompactNotice = null })
                }

                Spacer(Modifier.height(24.dp))
                SectionHeader("Agent")
                Spacer(Modifier.height(8.dp))

                when {
                    agents.isNotEmpty() -> {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            agents.forEach { agent ->
                                val noticeHere = if (cardNoticeAgentId.equals(agent.id, ignoreCase = true)) {
                                    cardNotice
                                } else {
                                    null
                                }
                                AgentProviderCard(
                                    agent = agent,
                                    allAgents = agents,
                                    isPreferredDefault = agent.id.equals(selectedDefaultAgentId, ignoreCase = true),
                                    isBusy = busyAgentId == agent.id,
                                    anyBusy = busyAgentId != null,
                                    modelNotice = noticeHere.takeIf { cardNoticeSlot == AgentNoticeSlot.Model },
                                    actionsNotice = noticeHere.takeIf { cardNoticeSlot == AgentNoticeSlot.Actions },
                                    onDismissNotice = { cardNotice = null },
                                    onInstall = { launchAgentJob(agent, "install") },
                                    onUpdate = { launchAgentJob(agent, "update") },
                                    onLogin = { launchAgentJob(agent, "login") },
                                    onOpenModelEffortPicker = {
                                        pickerTargetAgentId = agent.id
                                    },
                                    onSetPreferredAgent = { onSelectDefaultAgent(agent.id) },
                                    onStartSession = { onStartSessionWithAgent(agent.id, agent.defaultModel) },
                                )
                            }
                        }
                    }
                    loading || !firstLoadSettled -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            SpinningRing(color = TextSecondary, size = 16.dp)
                            Spacer(Modifier.width(12.dp))
                            Text(
                                text = "Đang tải agent…",
                                color = TextSecondary,
                                fontSize = TextSize.body,
                            )
                        }
                    }
                    else -> {
                        EmptyState(
                            title = "Không tải được danh sách agent",
                            hint = "Kiểm tra kết nối tới daemon rồi thử lại.",
                            icon = Ic.ALERT,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 16.dp),
                            action = {
                                AppButton(label = "Thử lại", onClick = onRefresh, kind = ButtonKind.Tonal)
                            },
                        )
                    }
                }
            }
        }
    }

    val targetAgentId = pickerTargetAgentId
    if (targetAgentId != null) {
        val targetAgent = agents.firstOrNull { it.id.equals(targetAgentId, ignoreCase = true) }
            ?: DaemonApi.defaultAgentDetails.firstOrNull { it.id.equals(targetAgentId, ignoreCase = true) }
        ModelEffortPickerSheet(
            initialAgentId = targetAgentId,
            initialModelId = targetAgent?.defaultModel.orEmpty(),
            initialEffort = targetAgent?.defaultEffort.orEmpty(),
            agentDetails = agents.ifEmpty { DaemonApi.defaultAgentDetails },
            showApplyToSessionButton = false,
            refreshingModels = refreshingAgentModels,
            onRefreshAgentModels = { agId ->
                refreshingAgentModels = true
                scope.launch {
                    val res = withContext(Dispatchers.IO) {
                        DaemonApi.refreshAgentModels(daemonUrl, daemonToken, agId)
                    }
                    refreshingAgentModels = false
                    res.onFailure { err ->
                        showCardNotice(
                            agId,
                            AgentNoticeSlot.Model,
                            AgentsInlineNotice(
                                text = "Không làm mới được danh sách model: ${err.message ?: "lỗi kết nối"}",
                                isError = true,
                            ),
                        )
                    }
                    onRefresh()
                }
            },
            onApplyToSession = { agId, modId, eff ->
                saveDefaultModelAndEffort(agId, modId, eff)
            },
            onSetAsDefault = { agId, modId, eff ->
                saveDefaultModelAndEffort(agId, modId, eff)
            },
            onDismiss = { pickerTargetAgentId = null },
        )
    }
}

@Composable
private fun AgentsNoticeView(notice: AgentsInlineNotice, onDismiss: () -> Unit) {
    val retry = notice.retry
    InlineNotice(
        text = notice.text,
        kind = if (notice.isError) NoticeKind.Error else NoticeKind.Success,
        onDismiss = if (notice.isError) onDismiss else null,
        onRetry = if (notice.isError) retry else null,
    )
}

/** Gói npm để cài agent; agent không cài qua npm thì không hiện dòng này. */
private fun agentNpmPackage(agentId: String): String? = when (agentId.lowercase()) {
    "claude" -> "@anthropic-ai/claude-code"
    "codex" -> "@openai/codex"
    "opencode" -> "opencode-ai"
    else -> null
}

@Composable
private fun AgentProviderCard(
    agent: AgentDetail,
    allAgents: List<AgentDetail>,
    isPreferredDefault: Boolean,
    isBusy: Boolean,
    anyBusy: Boolean,
    modelNotice: AgentsInlineNotice?,
    actionsNotice: AgentsInlineNotice?,
    onDismissNotice: () -> Unit,
    onInstall: () -> Unit,
    onUpdate: () -> Unit,
    onLogin: () -> Unit,
    onOpenModelEffortPicker: () -> Unit,
    onSetPreferredAgent: () -> Unit,
    onStartSession: () -> Unit,
) {
    val vis = agentVisualFor(agent.id)
    val npmPkg = agentNpmPackage(agent.id)
    var menuOpen by remember { mutableStateOf(false) }

    val planLabel = when (agent.authKind) {
        "subscription" -> "Gói đăng ký"
        "free" -> "Miễn phí"
        else -> ""
    }

    val (loginLabel, loginColor) = when {
        !agent.installed -> "Chưa cài" to TextMuted
        agent.loggedIn -> "Đã đăng nhập" to StatusGreen
        agent.authKind == "free" -> "Sẵn sàng" to StatusGreen
        else -> "Chưa đăng nhập" to StatusAmber
    }
    // Nút "Đăng nhập" chỉ đứng ngoài khi thật sự cần; các trường hợp khác nằm trong menu ⋮.
    val needsLogin = agent.installed && !agent.loggedIn && agent.authKind != "free"

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .surfaceCard()
            .padding(16.dp),
    ) {
        // Dòng đầu: chấm màu agent, tên, phiên bản, trạng thái
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StatusDot(vis.tint, size = 8.dp)
            Spacer(Modifier.width(10.dp))
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = agent.name,
                    color = TextPrimary,
                    fontSize = TextSize.body,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (agent.version.isNotEmpty()) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "v${agent.version}",
                        color = TextMuted,
                        fontSize = TextSize.caption,
                        fontFamily = MonoFont,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (isPreferredDefault) Badge("Mặc định")
                if (planLabel.isNotEmpty()) Badge(planLabel)
                Badge(loginLabel, color = loginColor)
            }
        }
        if (npmPkg != null) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = "npm: $npmPkg",
                color = TextMuted,
                fontSize = TextSize.caption,
                fontFamily = MonoFont,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 18.dp),
            )
        }

        Spacer(Modifier.height(12.dp))
        HDivider()
        Spacer(Modifier.height(6.dp))

        // Model và mức suy nghĩ mặc định: một nút chọn duy nhất. Bảng chọn đã có mức suy nghĩ,
        // làm mới danh sách và ô gõ ID model tuỳ chỉnh (gõ vào ô tìm kiếm).
        SettingRow(title = "Model mặc định") {
            PickerButton(
                label = formatAgentModelEffortChipText(
                    agentId = agent.id,
                    modelId = agent.defaultModel,
                    effort = agent.defaultEffort,
                    agentDetails = allAgents,
                ).removePrefix("${vis.shortBadge} · "),
                onClick = onOpenModelEffortPicker,
                maxWidth = 240.dp,
            )
        }
        if (modelNotice != null) {
            Spacer(Modifier.height(4.dp))
            AgentsNoticeView(notice = modelNotice, onDismiss = onDismissNotice)
        }

        Spacer(Modifier.height(12.dp))

        // Hành động: một nút chính + nút phụ cần thiết; việc ít dùng nằm trong menu ⋮
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (agent.installed) {
                    AppButton(
                        label = "Mở phiên mới",
                        onClick = onStartSession,
                        kind = ButtonKind.Tonal,
                    )
                } else {
                    AppButton(
                        label = "Cài đặt",
                        onClick = onInstall,
                        kind = ButtonKind.Primary,
                        loading = isBusy,
                        enabled = !anyBusy || isBusy,
                    )
                }

                if (needsLogin) {
                    AppButton(
                        label = "Đăng nhập",
                        onClick = onLogin,
                        kind = ButtonKind.Tonal,
                        enabled = !anyBusy,
                    )
                }

                if (!isPreferredDefault && agent.installed) {
                    AppButton(
                        label = "Chọn làm mặc định",
                        onClick = onSetPreferredAgent,
                        kind = ButtonKind.Ghost,
                    )
                }
            }

            if (agent.installed) {
                Spacer(Modifier.width(8.dp))
                if (isBusy) {
                    Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                        SpinningRing(color = TextSecondary, size = 16.dp)
                    }
                } else {
                    Box {
                        AppIconButton(
                            Ic.MORE_VERT,
                            onClick = { menuOpen = true },
                            enabled = !anyBusy,
                            contentDescription = "Thêm thao tác cho ${agent.name}",
                        )
                        AppMenu(expanded = menuOpen, onDismiss = { menuOpen = false }) {
                            MenuRow(
                                label = "Cập nhật",
                                onClick = {
                                    menuOpen = false
                                    onUpdate()
                                },
                            )
                            if (!needsLogin) {
                                MenuRow(
                                    label = if (agent.loggedIn) "Đăng nhập lại" else "Đăng nhập",
                                    onClick = {
                                        menuOpen = false
                                        onLogin()
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
        if (actionsNotice != null) {
            Spacer(Modifier.height(8.dp))
            AgentsNoticeView(notice = actionsNotice, onDismiss = onDismissNotice)
        }
    }
}
