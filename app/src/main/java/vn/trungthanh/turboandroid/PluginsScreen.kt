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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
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
    // Đã tải thành công ít nhất một lần: phân biệt "chưa có dữ liệu" với "rỗng thật".
    var loaded by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var filterTab by rememberSaveable { mutableStateOf("all") } // "all" | "claude" | "codex" | "marketplace"
    var showInstallDialog by rememberSaveable { mutableStateOf(false) }
    var installing by remember { mutableStateOf(false) }
    var installError by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmUninstallKey by rememberSaveable { mutableStateOf<String?>(null) }
    var statusNotice by remember { mutableStateOf<String?>(null) }

    // Lỗi của từng hàng (bật/tắt, gỡ): hiện ngay dưới hàng đó, có "Thử lại".
    val rowErrors = remember { mutableStateMapOf<String, String>() }
    val rowRetries = remember { mutableStateMapOf<String, () -> Unit>() }

    LaunchedEffect(statusNotice) {
        val n = statusNotice ?: return@LaunchedEffect
        delay(4000)
        if (statusNotice == n) statusNotice = null
    }

    fun loadPlugins() {
        loading = true
        loadError = null
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.fetchPlugins(daemonUrl, daemonToken)
            }
            loading = false
            res.onSuccess { list ->
                plugins = list
                loaded = true
            }.onFailure { err ->
                loadError = "Không tải được danh sách plugin: ${err.message ?: "lỗi kết nối"}"
            }
        }
    }

    LaunchedEffect(daemonUrl, daemonToken, refreshTrigger) {
        loadPlugins()
    }

    fun clearRowError(key: String) {
        rowErrors.remove(key)
        rowRetries.remove(key)
    }

    fun togglePlugin(plugin: PluginItem, newEnabled: Boolean) {
        val key = pluginKey(plugin)
        val previous = plugin.enabled
        clearRowError(key)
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
                // Công tắc quay lại vị trí cũ; lỗi hiện ngay dưới hàng.
                plugins = plugins.map {
                    if (it.id == plugin.id && it.agent == plugin.agent) it.copy(enabled = previous) else it
                }
                rowErrors[key] =
                    "Không ${if (newEnabled) "bật" else "tắt"} được (${err.message ?: "lỗi kết nối"}). Đã trả lại trạng thái cũ."
                rowRetries[key] = {
                    plugins.firstOrNull { pluginKey(it) == key }?.let { togglePlugin(it, newEnabled) }
                }
            }
        }
    }

    fun runInstallPlugin(spec: String, agent: String, kind: String) {
        if (installing) return
        installing = true
        installError = null
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.installPlugin(daemonUrl, daemonToken, spec, agent = agent, kind = kind)
            }
            installing = false
            res.onSuccess { maybeJob ->
                showInstallDialog = false
                if (maybeJob != null) {
                    onOpenJob(maybeJob, "Cài đặt Plugin ($agent)")
                } else {
                    statusNotice = "Đã gửi lệnh cài đặt: $spec"
                    loadPlugins()
                }
            }.onFailure { err ->
                // Hộp vẫn mở, giữ những gì đã nhập; lỗi hiện trong hộp.
                installError = "Không cài được: ${err.message ?: "lỗi kết nối"}"
            }
        }
    }

    fun runUninstallPlugin(plugin: PluginItem) {
        val key = pluginKey(plugin)
        confirmUninstallKey = null
        clearRowError(key)
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.uninstallPlugin(daemonUrl, daemonToken, plugin)
            }
            res.onSuccess { maybeJob ->
                if (maybeJob != null) {
                    onOpenJob(maybeJob, "Gỡ cài đặt ${plugin.name}")
                } else {
                    statusNotice = "Đã gỡ ${plugin.name}"
                    loadPlugins()
                }
            }.onFailure { err ->
                rowErrors[key] = "Không gỡ được: ${err.message ?: "lỗi kết nối"}"
                rowRetries[key] = { runUninstallPlugin(plugin) }
            }
        }
    }

    fun openInstallDialog() {
        installError = null
        showInstallDialog = true
    }

    fun matchesTab(p: PluginItem, tab: String): Boolean = when (tab) {
        "claude" -> p.agent.equals("claude", ignoreCase = true) && !p.isMarketplace
        "codex" -> p.agent.equals("codex", ignoreCase = true)
        "marketplace" -> p.isMarketplace
        else -> true
    }

    val filteredPlugins = remember(plugins, filterTab) {
        plugins.filter { p -> matchesTab(p, filterTab) }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBg),
    ) {
        ScreenTopBar(
            title = "Plugin",
            modifier = Modifier.padding(horizontal = 12.dp),
            subtitle = if (plugins.isNotEmpty()) "${plugins.size} mục đã cài" else "",
            actions = {
                if (loading) {
                    Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                        SpinningRing(color = TextSecondary, size = 16.dp)
                    }
                } else {
                    AppIconButton(Ic.REFRESH, onClick = { loadPlugins() }, contentDescription = "Tải lại danh sách plugin")
                }
                Spacer(Modifier.width(8.dp))
                AppButton(
                    label = "Cài plugin",
                    onClick = { openInstallDialog() },
                    kind = ButtonKind.Primary,
                    icon = Ic.PLUS,
                    loading = installing,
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
                // Bộ lọc, kèm số mục mỗi nhóm
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    val tabs = listOf(
                        "all" to "Tất cả",
                        "claude" to "Claude Code",
                        "codex" to "Codex",
                        "marketplace" to "Marketplace",
                    )
                    tabs.forEach { (id, label) ->
                        val count = plugins.count { matchesTab(it, id) }
                        ChoiceChip(
                            label = if (loaded) "$label ($count)" else label,
                            selected = filterTab == id,
                            onClick = { filterTab = id },
                        )
                    }
                }

                val err = loadError
                val status = statusNotice
                if (err != null && plugins.isNotEmpty()) {
                    // Còn danh sách cũ: giữ nguyên, báo lỗi phía trên.
                    Spacer(Modifier.height(12.dp))
                    InlineNotice(
                        text = err,
                        kind = NoticeKind.Error,
                        onDismiss = { loadError = null },
                        action = {
                            AppButton(label = "Thử lại", onClick = { loadPlugins() }, kind = ButtonKind.Ghost, compact = true)
                        },
                    )
                }
                if (status != null) {
                    Spacer(Modifier.height(12.dp))
                    InlineNotice(text = status, kind = NoticeKind.Success)
                }

                Spacer(Modifier.height(8.dp))

                when {
                    err != null && plugins.isEmpty() -> EmptyState(
                        title = "Không tải được danh sách plugin",
                        hint = err.removePrefix("Không tải được danh sách plugin: "),
                        icon = Ic.INFO,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 32.dp),
                        action = {
                            AppButton(label = "Thử lại", onClick = { loadPlugins() }, kind = ButtonKind.Tonal, icon = Ic.REFRESH)
                        },
                    )

                    !loaded -> Unit

                    plugins.isEmpty() -> EmptyState(
                        title = "Cài plugin đầu tiên",
                        hint = "Plugin và marketplace dùng cho Claude Code hoặc Codex.",
                        icon = Ic.PUZZLE,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 32.dp),
                        action = {
                            AppButton(
                                label = "Cài plugin",
                                onClick = { openInstallDialog() },
                                kind = ButtonKind.Tonal,
                                icon = Ic.PLUS,
                            )
                        },
                    )

                    filteredPlugins.isEmpty() -> EmptyState(
                        title = "Mục này chưa có plugin",
                        icon = Ic.PUZZLE,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 32.dp),
                    )

                    else -> filteredPlugins.forEachIndexed { index, plugin ->
                        val key = pluginKey(plugin)
                        if (index > 0) HDivider()
                        PluginRow(
                            plugin = plugin,
                            rowError = rowErrors[key],
                            onRetryRowError = rowRetries[key],
                            onDismissRowError = { clearRowError(key) },
                            onToggleEnabled = { enabled -> togglePlugin(plugin, enabled) },
                            onUninstall = { confirmUninstallKey = key },
                        )
                    }
                }
            }
        }
    }

    if (showInstallDialog) {
        InstallPluginDialog(
            installing = installing,
            error = installError,
            onConfirm = { spec, agent, kind ->
                runInstallPlugin(spec, agent, kind)
            },
            onDismiss = {
                if (!installing) {
                    showInstallDialog = false
                    installError = null
                }
            },
        )
    }

    val uninstalling = confirmUninstallKey?.let { k -> plugins.firstOrNull { pluginKey(it) == k } }
    if (uninstalling != null) {
        ConfirmActionDialog(
            title = "Gỡ \"${uninstalling.name}\"?",
            message = "Plugin \"${uninstalling.name}\" (${uninstalling.agent}) sẽ được gỡ qua CLI.",
            confirmLabel = "Gỡ plugin",
            isDanger = true,
            onConfirm = { runUninstallPlugin(uninstalling) },
            onDismiss = { confirmUninstallKey = null },
        )
    }
}

/** Khoá nhận diện một plugin trong danh sách (cùng id có thể có ở cả Claude và Codex). */
private fun pluginKey(p: PluginItem): String = "${p.agent}:${p.id}"

/** Một plugin hoặc marketplace: hàng phẳng, các hàng ngăn nhau bằng đường kẻ. */
@Composable
private fun PluginRow(
    plugin: PluginItem,
    rowError: String?,
    onRetryRowError: (() -> Unit)?,
    onDismissRowError: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onUninstall: () -> Unit,
) {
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
                        text = plugin.name,
                        color = if (plugin.enabled) TextPrimary else TextMuted,
                        fontSize = TextSize.body,
                        lineHeight = 20.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (plugin.version.isNotEmpty()) {
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "v${plugin.version}",
                            color = TextMuted,
                            fontSize = TextSize.caption,
                            fontFamily = MonoFont,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    AgentTagChip(agentId = plugin.agent, selected = plugin.enabled)
                    if (plugin.isMarketplace) {
                        Spacer(Modifier.width(8.dp))
                        Badge("Marketplace")
                    }
                }
                val meta = listOfNotNull(
                    plugin.marketplace.takeIf { it.isNotEmpty() },
                    plugin.path.takeIf { it.isNotEmpty() },
                ).joinToString(" · ")
                if (meta.isNotEmpty()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = meta,
                        color = TextMuted,
                        fontSize = TextSize.caption,
                        lineHeight = 17.sp,
                        fontFamily = MonoFont,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Spacer(Modifier.width(12.dp))
            // Nút gỡ 44dp, cách công tắc 16dp để khỏi chạm nhầm.
            AppIconButton(
                Ic.TRASH,
                onClick = onUninstall,
                iconSize = 18.dp,
                contentDescription = "Gỡ ${plugin.name}",
            )
            if (!plugin.isMarketplace) {
                Spacer(Modifier.width(16.dp))
                AppSwitch(
                    checked = plugin.enabled,
                    onCheckedChange = onToggleEnabled,
                )
            }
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

        if (plugin.description.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            ExpandableText(text = plugin.description, stateKey = pluginKey(plugin))
        }
    }
}

/** Nhãn cho nhóm lựa chọn (chip) trong biểu mẫu; ô nhập dùng `AppTextField(label)`. */
@Composable
private fun PluginsFormLabel(text: String) {
    Text(
        text = text,
        color = TextSecondary,
        fontSize = TextSize.body,
        lineHeight = 19.sp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier.padding(bottom = 6.dp),
    )
}

/** Hộp cài plugin: giữ mở khi đang cài, lỗi hiện trong hộp, chữ đã nhập không mất khi lỗi. */
@Composable
private fun InstallPluginDialog(
    installing: Boolean,
    error: String?,
    onConfirm: (spec: String, agent: String, kind: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var chosenAgent by rememberSaveable { mutableStateOf("claude") }
    var chosenKind by rememberSaveable { mutableStateOf("plugin") } // "plugin" | "marketplace"
    var specInput by rememberSaveable { mutableStateOf("") }
    val canInstall = specInput.trim().isNotEmpty() && !installing

    AppDialog(
        title = "Cài plugin",
        onDismiss = onDismiss,
        maxWidth = 520.dp,
        dismissOnOutside = false,
        actions = {
            AppButton("Huỷ", onClick = onDismiss, kind = ButtonKind.Ghost, enabled = !installing)
            AppButton(
                label = "Cài đặt",
                onClick = { if (canInstall) onConfirm(specInput.trim(), chosenAgent, chosenKind) },
                kind = ButtonKind.Primary,
                enabled = specInput.trim().isNotEmpty(),
                loading = installing,
            )
        },
    ) {
        PluginsFormLabel("Agent")
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            listOf("claude" to "Claude Code", "codex" to "Codex").forEach { (id, label) ->
                ChoiceChip(
                    label = label,
                    selected = chosenAgent == id,
                    onClick = {
                        chosenAgent = id
                        if (id == "codex") chosenKind = "plugin"
                    },
                    dot = agentVisualFor(id).tint,
                    enabled = !installing,
                )
            }
        }

        if (chosenAgent == "claude") {
            Spacer(Modifier.height(16.dp))
            PluginsFormLabel("Loại")
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                listOf("plugin" to "Plugin", "marketplace" to "Marketplace").forEach { (k, label) ->
                    ChoiceChip(
                        label = label,
                        selected = chosenKind == k,
                        onClick = { chosenKind = k },
                        enabled = !installing,
                    )
                }
            }
        }

        Spacer(Modifier.height(16.dp))

        AppTextField(
            value = specInput,
            onValueChange = { specInput = it },
            modifier = Modifier.fillMaxWidth(),
            label = "Tên gói hoặc URL Git",
            placeholder = if (chosenKind == "marketplace") {
                "https://github.com/owner/claude-marketplace.git"
            } else {
                "https://github.com/owner/plugin.git"
            },
            mono = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(
                onGo = { if (canInstall) onConfirm(specInput.trim(), chosenAgent, chosenKind) },
            ),
        )

        if (error != null) {
            Spacer(Modifier.height(12.dp))
            InlineNotice(text = error, kind = NoticeKind.Error)
        }
    }
}
