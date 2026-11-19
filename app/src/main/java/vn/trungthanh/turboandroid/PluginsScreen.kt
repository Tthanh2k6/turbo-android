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
fun PluginsScreen(
    daemonUrl: String,
    daemonToken: String,
    refreshTrigger: Int = 0,
    onOpenJob: (job: JobStatus, title: String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var plugins by remember { mutableStateOf<List<PluginItem>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var filterTab by rememberSaveable { mutableStateOf("all") } // "all" | "claude" | "codex" | "marketplace"
    var showInstallDialog by rememberSaveable { mutableStateOf(false) }
    var confirmUninstall by remember { mutableStateOf<PluginItem?>(null) }
    var errorNotice by remember { mutableStateOf<String?>(null) }
    var statusNotice by remember { mutableStateOf<String?>(null) }

    fun loadPlugins() {
        loading = true
        errorNotice = null
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.fetchPlugins(daemonUrl, daemonToken)
            }
            loading = false
            res.onSuccess { list ->
                plugins = list
            }.onFailure { err ->
                errorNotice = "Không tải được danh sách Plugin: ${err.message}"
            }
        }
    }

    LaunchedEffect(daemonUrl, daemonToken, refreshTrigger) {
        loadPlugins()
    }

    fun togglePlugin(plugin: PluginItem, newEnabled: Boolean) {
        plugins = plugins.map {
            if (it.id == plugin.id && it.agent == plugin.agent) it.copy(enabled = newEnabled) else it
        }
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.setPluginEnabled(daemonUrl, daemonToken, plugin, newEnabled)
            }
            res.onSuccess { maybeJob ->
                if (maybeJob != null) {
                    onOpenJob(
                        maybeJob,
                        if (newEnabled) "Bật plugin ${plugin.name}" else "Tắt plugin ${plugin.name}",
                    )
                } else {
                    loadPlugins()
                }
            }.onFailure { err ->
                errorNotice = "Không đổi được trạng thái ${plugin.name}: ${err.message}"
                loadPlugins()
            }
        }
    }

    fun runInstallPlugin(spec: String, agent: String, kind: String) {
        showInstallDialog = false
        errorNotice = null
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.installPlugin(daemonUrl, daemonToken, spec, agent = agent, kind = kind)
            }
            res.onSuccess { maybeJob ->
                if (maybeJob != null) {
                    onOpenJob(maybeJob, "Cài đặt Plugin ($agent)")
                } else {
                    statusNotice = "Đã gửi lệnh cài đặt: $spec"
                    loadPlugins()
                }
            }.onFailure { err ->
                errorNotice = "Cài đặt Plugin thất bại: ${err.message}"
            }
        }
    }

    fun runUninstallPlugin(plugin: PluginItem) {
        confirmUninstall = null
        errorNotice = null
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.uninstallPlugin(daemonUrl, daemonToken, plugin)
            }
            res.onSuccess { maybeJob ->
                if (maybeJob != null) {
                    onOpenJob(maybeJob, "Gỡ cài đặt ${plugin.name}")
                } else {
                    statusNotice = "Đã gỡ cài đặt: ${plugin.name}"
                    loadPlugins()
                }
            }.onFailure { err ->
                errorNotice = "Gỡ cài đặt thất bại: ${err.message}"
            }
        }
    }

    val filteredPlugins = remember(plugins, filterTab) {
        plugins.filter { p ->
            when (filterTab) {
                "claude" -> p.agent.equals("claude", ignoreCase = true) && !p.isMarketplace
                "codex" -> p.agent.equals("codex", ignoreCase = true)
                "marketplace" -> p.isMarketplace
                else -> true
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBg),
    ) {
        // Top Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(58.dp)
                .background(PanelBg)
                .padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconTile(Ic.PUZZLE, ClaudeAmber, boxSize = 36.dp, radius = 10.dp, iconSize = 18.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = "Plugin & Marketplace (${plugins.size})",
                    color = TextPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "Quản lý tiện ích mở rộng qua claude plugin và codex plugin",
                    color = TextSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Row(
                modifier = Modifier
                    .height(36.dp)
                    .surfaceCard(radius = 10.dp, bg = CardSurface)
                    .clickable(enabled = !loading) { loadPlugins() }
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
                    .clickable { showInstallDialog = true }
                    .padding(horizontal = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LineIcon(Ic.PLUS, Color(0xFF0B0C0E), size = 15.dp, stroke = 2.2.dp)
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "Cài Plugin",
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
            // Filter chips
            Row(
                modifier = Modifier
                    .widthIn(max = 820.dp)
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val tabs = listOf(
                    "all" to "Tất cả (${plugins.size})",
                    "claude" to "Claude Code",
                    "codex" to "Codex",
                    "marketplace" to "Marketplaces",
                )
                tabs.forEach { (id, label) ->
                    val active = filterTab == id
                    Box(
                        modifier = Modifier
                            .height(36.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (active) ClaudeAmber.copy(alpha = 0.16f) else CardSurface)
                            .border(
                                1.dp,
                                if (active) ClaudeAmber.copy(alpha = 0.5f) else Hairline,
                                RoundedCornerShape(10.dp),
                            )
                            .clickable { filterTab = id }
                            .padding(horizontal = 14.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label,
                            color = if (active) ClaudeAmber else TextSecondary,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }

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

            if (!loading && filteredPlugins.isEmpty()) {
                Column(
                    modifier = Modifier
                        .widthIn(max = 820.dp)
                        .fillMaxWidth()
                        .surfaceCard(radius = CardRadius, bg = CardSurface)
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    IconTile(Ic.PUZZLE, ClaudeAmber, boxSize = 44.dp, radius = 12.dp, iconSize = 22.dp)
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "Chưa có Plugin nào trong mục này",
                        color = TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Nhấn \"Cài Plugin\" để thêm plugin hoặc marketplace cho Claude Code / Codex.",
                        color = TextMuted,
                        fontSize = 12.5.sp,
                    )
                }
            } else {
                filteredPlugins.forEach { plugin ->
                    PluginCard(
                        plugin = plugin,
                        onToggleEnabled = { enabled -> togglePlugin(plugin, enabled) },
                        onUninstall = { confirmUninstall = plugin },
                    )
                }
            }
        }
    }

    if (showInstallDialog) {
        InstallPluginDialog(
            onConfirm = { spec, agent, kind ->
                runInstallPlugin(spec, agent, kind)
            },
            onDismiss = { showInstallDialog = false },
        )
    }

    if (confirmUninstall != null) {
        val target = confirmUninstall!!
        ConfirmActionDialog(
            title = "Gỡ cài đặt \"${target.name}\"?",
            message = "Plugin \"${target.name}\" (${target.agent}) sẽ được gỡ thông qua CLI.",
            confirmLabel = "Gỡ cài đặt",
            isDanger = true,
            onConfirm = { runUninstallPlugin(target) },
            onDismiss = { confirmUninstall = null },
        )
    }
}

@Composable
private fun PluginCard(
    plugin: PluginItem,
    onToggleEnabled: (Boolean) -> Unit,
    onUninstall: () -> Unit,
) {
    Column(
        modifier = Modifier
            .widthIn(max = 820.dp)
            .fillMaxWidth()
            .surfaceCard(radius = CardRadius, bg = CardSurface)
            .padding(16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconTile(
                d = Ic.PUZZLE,
                color = if (plugin.enabled) ClaudeAmber else TextMuted,
                boxSize = 36.dp,
                radius = 10.dp,
                iconSize = 17.dp,
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = plugin.name,
                        color = if (plugin.enabled) TextPrimary else TextMuted,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    if (plugin.version.isNotEmpty()) {
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "v${plugin.version}",
                            color = TextMuted,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    AgentTagChip(agentId = plugin.agent, selected = plugin.enabled)
                    if (plugin.isMarketplace) {
                        Spacer(Modifier.width(6.dp))
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(5.dp))
                                .background(ClaudeAmber.copy(alpha = 0.15f))
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = "Marketplace",
                                color = ClaudeAmber,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
                val meta = listOfNotNull(
                    plugin.marketplace.takeIf { it.isNotEmpty() },
                    plugin.path.takeIf { it.isNotEmpty() },
                ).joinToString(" · ")
                if (meta.isNotEmpty()) {
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = meta,
                        color = TextMuted,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (!plugin.isMarketplace) {
                Spacer(Modifier.width(10.dp))
                AppSwitch(
                    checked = plugin.enabled,
                    onCheckedChange = onToggleEnabled,
                )
            }

            Spacer(Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .surfaceCard(
                        radius = 9.dp,
                        bg = DangerRed.copy(alpha = 0.12f),
                        borderColor = DangerRed.copy(alpha = 0.35f),
                    )
                    .clickable(onClick = onUninstall),
                contentAlignment = Alignment.Center,
            ) {
                LineIcon(Ic.TRASH, DangerRed, size = 15.dp)
            }
        }

        if (plugin.description.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text(
                text = plugin.description,
                color = TextSecondary,
                fontSize = 13.sp,
                lineHeight = 19.sp,
            )
        }
    }
}

@Composable
private fun InstallPluginDialog(
    onConfirm: (spec: String, agent: String, kind: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var chosenAgent by rememberSaveable { mutableStateOf("claude") }
    var chosenKind by rememberSaveable { mutableStateOf("plugin") } // "plugin" | "marketplace"
    var specInput by rememberSaveable { mutableStateOf("") }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .widthIn(max = 520.dp)
                .fillMaxWidth()
                .surfaceCard(radius = 18.dp, bg = PanelBg)
                .padding(20.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconTile(Ic.PUZZLE, ClaudeAmber, boxSize = 36.dp, radius = 10.dp, iconSize = 18.dp)
                Spacer(Modifier.width(10.dp))
                Text(
                    text = "Cài đặt Plugin / Marketplace",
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

            Text(
                text = "CHỌN AGENT",
                color = TextMuted,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("claude" to "Claude Code", "codex" to "Codex").forEach { (id, label) ->
                    val active = chosenAgent == id
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(38.dp)
                            .surfaceCard(
                                radius = 10.dp,
                                bg = if (active) ClaudeAmber.copy(alpha = 0.16f) else CardSurface,
                                borderColor = if (active) ClaudeAmber.copy(alpha = 0.55f) else Hairline,
                            )
                            .clickable {
                                chosenAgent = id
                                if (id == "codex") chosenKind = "plugin"
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label,
                            color = if (active) ClaudeAmber else TextSecondary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }

            if (chosenAgent == "claude") {
                Spacer(Modifier.height(12.dp))
                Text(
                    text = "LOẠI GÓI",
                    color = TextMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("plugin" to "Plugin", "marketplace" to "Marketplace").forEach { (k, label) ->
                        val active = chosenKind == k
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(36.dp)
                                .surfaceCard(
                                    radius = 9.dp,
                                    bg = if (active) ElevatedSurface else CardSurface,
                                    borderColor = if (active) ClaudeAmber.copy(alpha = 0.5f) else Hairline,
                                )
                                .clickable { chosenKind = k },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = label,
                                color = if (active) TextPrimary else TextSecondary,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            Text(
                text = "TÊN GÓI HOẶC ĐƯỜNG DẪN GIT URL",
                color = TextMuted,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(5.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .surfaceCard(radius = 10.dp, bg = CodeSurface)
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (specInput.isEmpty()) {
                    Text(
                        text = if (chosenKind == "marketplace") {
                            "https://github.com/owner/claude-marketplace.git"
                        } else {
                            "tên-plugin hoặc https://github.com/owner/plugin.git"
                        },
                        color = TextMuted,
                        fontSize = 12.5.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                }
                BasicTextField(
                    value = specInput,
                    onValueChange = { specInput = it },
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

            Spacer(Modifier.height(18.dp))

            val canInstall = specInput.trim().isNotEmpty()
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
                        .background(if (canInstall) ClaudeAmber else CardSurface)
                        .clickable(enabled = canInstall) {
                            onConfirm(specInput.trim(), chosenAgent, chosenKind)
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Cài đặt",
                        color = if (canInstall) Color(0xFF0B0C0E) else TextMuted,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }
}
