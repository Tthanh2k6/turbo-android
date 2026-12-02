package vn.trungthanh.turboandroid

import androidx.compose.ui.text.style.TextOverflow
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    var statusNotice by remember { mutableStateOf<String?>(null) }
    var errorNotice by remember { mutableStateOf<String?>(null) }
    var busyAgentId by remember { mutableStateOf<String?>(null) }
    var pickerTargetAgentId by rememberSaveable { mutableStateOf<String?>(null) }
    var refreshingAgentModels by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        onRefresh()
    }

    fun launchAgentJob(agent: AgentDetail, action: String) {
        if (busyAgentId != null) return
        busyAgentId = agent.id
        errorNotice = null
        statusNotice = null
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
                errorNotice = "Không khởi chạy được tác vụ (${agent.name}): ${err.message}"
            }
        }
    }

    fun saveDefaultModelAndEffort(agentId: String, newModel: String, newEffort: String) {
        val clean = newModel.trim()
        if (clean.isEmpty()) return
        val cleanEffort = newEffort.trim().lowercase()
        val agentName = agents.firstOrNull { it.id.equals(agentId, ignoreCase = true) }?.name ?: agentId
        errorNotice = null
        // Cập nhật lạc quan
        onAgentsUpdated(
            agents.map {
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
                statusNotice = "Đã đặt mặc định cho $agentName: $clean$effLabel"
                onRefresh()
            }.onFailure { err ->
                errorNotice = "Lưu model thất bại: ${err.message}"
            }
        }
    }

    fun patchAutoCompactSettings(
        newGlobal: AutoCompactConfig? = null,
        newByAgent: Map<String, AutoCompactConfig?>? = null,
    ) {
        val mergedByAgent = if (newByAgent != null) {
            val map = daemonSettings.autoCompactByAgent.toMutableMap()
            for ((k, v) in newByAgent) {
                if (v == null) map.remove(k) else map[k] = v
            }
            map
        } else {
            daemonSettings.autoCompactByAgent
        }
        val optimistic = daemonSettings.copy(
            autoCompact = newGlobal ?: daemonSettings.autoCompact,
            autoCompactByAgent = mergedByAgent,
        )
        onUpdateDaemonSettings?.invoke(optimistic)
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
                statusNotice = "Đã lưu cấu hình tự động thu gọn ngữ cảnh"
            }.onFailure { err ->
                errorNotice = "Không lưu được cài đặt tự thu gọn: ${err.message}"
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBg),
    ) {
        // Top Header Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(58.dp)
                .background(PanelBg)
                .padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconTile(Ic.BOT, ClaudeAmber, boxSize = 36.dp, radius = ControlRadius, iconSize = 18.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = "Quản lý Agent (AI Providers)",
                    color = TextPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "Cài đặt CLI, đăng nhập tài khoản và cấu hình model mặc định",
                    color = TextSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(
                modifier = Modifier
                    .height(34.dp)
                    .surfaceCard(radius = ControlRadius, bg = CardSurface)
                    .tactilePress(enabled = !loading, onClick = onRefresh)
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
        }
        HDivider()

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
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

            // v6 Section 5: Auto-compact card in Settings hub > Agent
            AutoCompactSettingsCard(
                globalConfig = daemonSettings.autoCompact,
                byAgentConfig = daemonSettings.autoCompactByAgent,
                onUpdateGlobal = { cfg -> patchAutoCompactSettings(newGlobal = cfg) },
                onUpdateByAgent = { map -> patchAutoCompactSettings(newByAgent = map) },
                modifier = Modifier.widthIn(max = 820.dp),
            )

            val displayAgents = agents.ifEmpty { DaemonApi.defaultAgentDetails }
            displayAgents.forEach { agent ->
                AgentProviderCard(
                    agent = agent,
                    allAgents = displayAgents,
                    isPreferredDefault = agent.id.equals(selectedDefaultAgentId, ignoreCase = true),
                    isBusy = busyAgentId == agent.id,
                    onInstall = { launchAgentJob(agent, "install") },
                    onUpdate = { launchAgentJob(agent, "update") },
                    onLogin = { launchAgentJob(agent, "login") },
                    onSelectModelAndEffort = { model, effort ->
                        saveDefaultModelAndEffort(agent.id, model, effort)
                    },
                    onOpenModelEffortPicker = {
                        pickerTargetAgentId = agent.id
                    },
                    onSetPreferredAgent = { onSelectDefaultAgent(agent.id) },
                    onStartSession = { onStartSessionWithAgent(agent.id, agent.defaultModel) },
                )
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
                    withContext(Dispatchers.IO) {
                        DaemonApi.refreshAgentModels(daemonUrl, daemonToken, agId)
                    }
                    refreshingAgentModels = false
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
private fun AgentProviderCard(
    agent: AgentDetail,
    allAgents: List<AgentDetail>,
    isPreferredDefault: Boolean,
    isBusy: Boolean,
    onInstall: () -> Unit,
    onUpdate: () -> Unit,
    onLogin: () -> Unit,
    onSelectModelAndEffort: (model: String, effort: String) -> Unit,
    onOpenModelEffortPicker: () -> Unit,
    onSetPreferredAgent: () -> Unit,
    onStartSession: () -> Unit,
) {
    val vis = agentVisualFor(agent.id)
    var customModelInput by rememberSaveable(agent.id, agent.defaultModel) {
        mutableStateOf(agent.defaultModel)
    }
    val npmPkg = when (agent.id) {
        "claude" -> "@anthropic-ai/claude-code"
        "codex" -> "@openai/codex"
        "agy" -> "agy update"
        "opencode" -> "opencode-ai"
        else -> agent.id
    }

    val (authLabel, authColor) = when (agent.authKind) {
        "subscription" -> "Gói đăng ký (Subscription)" to StatusGreen
        "free" -> "Miễn phí (Free Zen)" to GeminiBlue
        else -> "Chưa xác thực" to TextMuted
    }

    val (loginLabel, loginColor) = when {
        !agent.installed -> "Chưa cài CLI" to TextMuted
        agent.loggedIn -> "Đã đăng nhập" to StatusGreen
        agent.authKind == "free" -> "Sẵn sàng (Free)" to StatusGreen
        else -> "Chưa đăng nhập" to StatusAmber
    }

    Column(
        modifier = Modifier
            .widthIn(max = 820.dp)
            .fillMaxWidth()
            .surfaceCard(
                radius = CardRadius,
                bg = CardSurface,
                borderColor = if (isPreferredDefault) vis.tint.copy(alpha = 0.55f) else Hairline,
            )
            .padding(18.dp),
    ) {
        // Header row
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconTile(
                d = Ic.BOT,
                color = vis.tint,
                boxSize = 40.dp,
                radius = CardRadius,
                iconSize = 20.dp,
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = agent.name,
                        color = TextPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    if (agent.version.isNotEmpty()) {
                        Spacer(Modifier.width(8.dp))
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(ControlRadius))
                                .background(CodeSurface)
                                .border(1.dp, Hairline, RoundedCornerShape(ControlRadius))
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = "v${agent.version}",
                                color = TextSecondary,
                                fontSize = 11.sp,
                                style = TabularMonoStyle,
                            )
                        }
                    }
                    if (isPreferredDefault) {
                        Spacer(Modifier.width(8.dp))
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(ControlRadius))
                                .background(vis.tint.copy(alpha = 0.16f))
                                .border(1.dp, vis.tint.copy(alpha = 0.35f), RoundedCornerShape(ControlRadius))
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = "Agent mặc định",
                                color = vis.tint,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "npm: $npmPkg · ID: ${agent.id}",
                    color = TextMuted,
                    fontSize = 11.5.sp,
                    style = TabularMonoStyle,
                )
            }

            // Status pills
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(authColor.copy(alpha = 0.14f))
                        .border(1.dp, authColor.copy(alpha = 0.35f), CircleShape)
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = authLabel,
                        color = authColor,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(loginColor.copy(alpha = 0.14f))
                        .border(1.dp, loginColor.copy(alpha = 0.35f), CircleShape)
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StatusDot(loginColor, size = 6.dp)
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = loginLabel,
                        color = loginColor,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }

        Spacer(Modifier.height(14.dp))
        HDivider()
        Spacer(Modifier.height(12.dp))

        // Default model & thinking effort picker (v6 Section 4)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "MODEL & MỨC SUY NGHĨ MẶC ĐỊNH",
                color = TextMuted,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.5.sp,
                modifier = Modifier.weight(1f),
            )
            Row(
                modifier = Modifier
                    .height(34.dp)
                    .surfaceCard(
                        radius = ControlRadius,
                        bg = vis.tint.copy(alpha = 0.14f),
                        borderColor = vis.tint.copy(alpha = 0.5f),
                    )
                    .tactilePress(onClick = onOpenModelEffortPicker)
                    .padding(horizontal = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StatusDot(vis.tint, size = 6.dp)
                Spacer(Modifier.width(6.dp))
                Text(
                    text = formatAgentModelEffortChipText(
                        agentId = agent.id,
                        modelId = agent.defaultModel,
                        effort = agent.defaultEffort,
                        agentDetails = allAgents,
                    ),
                    color = vis.tint,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.width(6.dp))
                LineIcon(Ic.CHEVRON_DOWN, vis.tint, size = 13.dp)
            }
        }
        Spacer(Modifier.height(8.dp))

        if (agent.models.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                agent.models.forEach { modelName ->
                    val isSelected = modelName == agent.defaultModel
                    val opt = agent.modelOptions.firstOrNull { it.id == modelName }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(ControlRadius))
                            .background(if (isSelected) vis.tint.copy(alpha = 0.16f) else CodeSurface)
                            .border(
                                1.dp,
                                if (isSelected) vis.tint.copy(alpha = 0.55f) else Hairline,
                                RoundedCornerShape(ControlRadius),
                            )
                            .tactilePress {
                                customModelInput = modelName
                                val nextEffort = opt?.defaultEffort?.ifEmpty { agent.defaultEffort } ?: agent.defaultEffort
                                onSelectModelAndEffort(modelName, nextEffort)
                            }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Text(
                            text = opt?.label ?: modelName,
                            color = if (isSelected) vis.tint else TextSecondary,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }

        // Segmented effort row for the current default model if it supports efforts
        val currentDefaultOption = agent.modelOptions.firstOrNull { it.id == agent.defaultModel }
        val defaultSupportedEfforts = currentDefaultOption?.efforts.orEmpty()
        if (defaultSupportedEfforts.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Mức suy nghĩ:",
                    color = TextSecondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
                val ordered = CanonicalEffortOrder.filter { it in defaultSupportedEfforts } +
                    defaultSupportedEfforts.filterNot { it in CanonicalEffortOrder }
                ordered.forEach { eff ->
                    val active = agent.defaultEffort.equals(eff, ignoreCase = true)
                    Box(
                        modifier = Modifier
                            .height(30.dp)
                            .surfaceCard(
                                radius = ControlRadius,
                                bg = if (active) vis.tint.copy(alpha = 0.16f) else CodeSurface,
                                borderColor = if (active) vis.tint.copy(alpha = 0.55f) else Hairline,
                            )
                            .tactilePress {
                                onSelectModelAndEffort(agent.defaultModel, eff)
                            }
                            .padding(horizontal = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = effortLabelVi(eff),
                            color = if (active) vis.tint else TextSecondary,
                            fontSize = 11.5.sp,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }

        // Custom model field + Save button
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(36.dp)
                    .surfaceCard(radius = ControlRadius, bg = CodeSurface)
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (customModelInput.isEmpty()) {
                    Text(
                        text = "Nhập model mặc định…",
                        color = TextMuted,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                }
                BasicTextField(
                    value = customModelInput,
                    onValueChange = { customModelInput = it },
                    singleLine = true,
                    textStyle = TextStyle(
                        color = TextPrimary,
                        fontSize = 12.5.sp,
                        fontFamily = FontFamily.Monospace,
                        fontFeatureSettings = "tnum",
                    ),
                    cursorBrush = SolidColor(vis.tint),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(
                        onDone = {
                            if (customModelInput.trim().isNotEmpty()) {
                                onSelectModelAndEffort(customModelInput.trim(), agent.defaultEffort)
                            }
                        },
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(Modifier.width(8.dp))
            val modelChanged = customModelInput.trim().isNotEmpty() && customModelInput.trim() != agent.defaultModel
            Box(
                modifier = Modifier
                    .height(36.dp)
                    .clip(RoundedCornerShape(ControlRadius))
                    .background(if (modelChanged) vis.tint else ElevatedSurface)
                    .border(1.dp, if (modelChanged) vis.tint else Hairline, RoundedCornerShape(ControlRadius))
                    .tactilePress(enabled = customModelInput.trim().isNotEmpty()) {
                        onSelectModelAndEffort(customModelInput.trim(), agent.defaultEffort)
                    }
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "Lưu model",
                    color = if (modelChanged) Color(0xFF0B0C0E) else TextSecondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }

        Spacer(Modifier.height(14.dp))

        // Action Buttons: Cài / Cập nhật / Đăng nhập / Đặt mặc định / Mở phiên
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!agent.installed) {
                Row(
                    modifier = Modifier
                        .height(36.dp)
                        .clip(RoundedCornerShape(ControlRadius))
                        .background(ClaudeAmber)
                        .tactilePress(enabled = !isBusy, onClick = onInstall)
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (isBusy) {
                        SpinningRing(color = Color(0xFF0B0C0E), size = 14.dp)
                    } else {
                        LineIcon(Ic.PLUS, Color(0xFF0B0C0E), size = 15.dp, stroke = 2.1.dp)
                    }
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Cài đặt",
                        color = Color(0xFF0B0C0E),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            } else {
                Row(
                    modifier = Modifier
                        .height(36.dp)
                        .surfaceCard(radius = ControlRadius, bg = ElevatedSurface)
                        .tactilePress(enabled = !isBusy, onClick = onUpdate)
                        .padding(horizontal = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (isBusy) {
                        SpinningRing(color = ClaudeAmber, size = 14.dp)
                    } else {
                        LineIcon(Ic.REFRESH, TextPrimary, size = 14.dp)
                    }
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Cập nhật",
                        color = TextPrimary,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            // Nút Đăng nhập (mở Job Sheet với URL + mã + ô dán mã stdin)
            Row(
                modifier = Modifier
                    .height(36.dp)
                    .surfaceCard(
                        radius = ControlRadius,
                        bg = if (!agent.loggedIn && agent.installed) vis.tint.copy(alpha = 0.16f) else ElevatedSurface,
                        borderColor = if (!agent.loggedIn && agent.installed) vis.tint.copy(alpha = 0.55f) else Hairline,
                    )
                    .tactilePress(enabled = !isBusy, onClick = onLogin)
                    .padding(horizontal = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LineIcon(
                    d = Ic.KEY,
                    color = if (!agent.loggedIn && agent.installed) vis.tint else TextPrimary,
                    size = 15.dp,
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = if (agent.loggedIn) "Đăng nhập lại" else "Đăng nhập",
                    color = if (!agent.loggedIn && agent.installed) vis.tint else TextPrimary,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Bold,
                )
            }

            if (!isPreferredDefault && agent.installed) {
                Row(
                    modifier = Modifier
                        .height(36.dp)
                        .surfaceCard(radius = ControlRadius, bg = ElevatedSurface)
                        .tactilePress(onClick = onSetPreferredAgent)
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Chọn làm mặc định",
                        color = TextSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }

            if (agent.installed) {
                Row(
                    modifier = Modifier
                        .height(36.dp)
                        .clip(RoundedCornerShape(ControlRadius))
                        .background(vis.tint)
                        .tactilePress(onClick = onStartSession)
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LineIcon(Ic.CHAT, Color(0xFF0B0C0E), size = 14.dp, stroke = 2.dp)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Mở phiên mới",
                        color = Color(0xFF0B0C0E),
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }
}
