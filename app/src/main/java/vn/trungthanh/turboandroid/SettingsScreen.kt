package vn.trungthanh.turboandroid

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val SettingsSectionIds = setOf("appearance", "safety", "browser", "notifications", "connection", "about")

@Composable
fun SettingsScreen(
    initialUrl: String,
    initialToken: String,
    tokenFilePath: String,
    healthStatus: HealthStatus?,
    agentDetails: List<AgentDetail>,
    checkingHealth: Boolean,
    canDrawOverlays: Boolean = true,
    themeSettings: AppThemeSettings,
    daemonSettings: DaemonSettings,
    selectedSection: String = "all",
    @Suppress("UNUSED_PARAMETER") onShowAllSections: (() -> Unit)? = null,
    onUpdateThemeSettings: (AppThemeSettings) -> Unit,
    onUpdateDaemonSettings: (DaemonSettings) -> Unit,
    onOpenOverlayPermission: () -> Unit = {},
    onSaveAndCheckHealth: (url: String, token: String) -> Unit,
    onReloadFileToken: () -> String,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var urlInput by rememberSaveable(initialUrl) { mutableStateOf(initialUrl) }
    var tokenInput by rememberSaveable(initialToken) { mutableStateOf(initialToken) }
    var showToken by rememberSaveable { mutableStateOf(false) }
    // Kết quả tại chỗ của khối Kết nối (nạp token từ tệp, kết quả kiểm tra sau khi lưu).
    var localNotice by remember { mutableStateOf<String?>(null) }
    var localNoticeIsError by remember { mutableStateOf(false) }
    // Đã bấm "Lưu và kiểm tra", đang chờ kết quả kiểm tra sức khoẻ để báo.
    var awaitingHealthResult by remember { mutableStateOf(false) }
    // Lỗi lưu một cài đặt daemon: hiện ngay dưới điều khiển vừa đổi (field), kèm "Thử lại".
    var settingsError by remember { mutableStateOf<String?>(null) }
    var settingsErrorField by remember { mutableStateOf<String?>(null) }
    var settingsRetry by remember { mutableStateOf<(() -> Unit)?>(null) }
    var fetchingSettings by remember { mutableStateOf(false) }
    var fetchError by remember { mutableStateOf<String?>(null) }
    var fetchAttempt by remember { mutableIntStateOf(0) }
    var showDefaultCwdPicker by rememberSaveable { mutableStateOf(false) }
    var browserStatus by remember { mutableStateOf<BrowserStatus?>(null) }
    var browserStatusError by remember { mutableStateOf<String?>(null) }
    var browserChecking by remember { mutableStateOf(false) }
    var browserCheckAttempt by remember { mutableIntStateOf(0) }
    val latestDaemonSettings by rememberUpdatedState(daemonSettings)

    val section = selectedSection.takeIf { it in SettingsSectionIds } ?: "appearance"

    // Đồng bộ GET /api/settings khi mở trang Cài đặt
    LaunchedEffect(initialUrl, initialToken, fetchAttempt) {
        fetchingSettings = true
        fetchError = null
        val res = withContext(Dispatchers.IO) {
            DaemonApi.fetchSettings(initialUrl, initialToken)
        }
        res.onSuccess { fetched ->
            onUpdateDaemonSettings(fetched)
        }.onFailure { err ->
            fetchError = "Không tải được cài đặt từ daemon: ${err.message ?: "lỗi kết nối"}. Đang hiện giá trị đã lưu trước đó."
        }
        fetchingSettings = false
    }

    // Trang Trình duyệt: hỏi daemon xem Chrome/Brave nào đang mở (GET /api/browser).
    LaunchedEffect(section, initialUrl, initialToken, browserCheckAttempt) {
        if (section != "browser") return@LaunchedEffect
        browserChecking = true
        val res = withContext(Dispatchers.IO) {
            DaemonApi.fetchBrowserStatus(initialUrl, initialToken)
        }
        res.onSuccess { fetched ->
            browserStatus = fetched
            browserStatusError = null
        }.onFailure { err ->
            browserStatusError = err.message ?: "lỗi kết nối"
        }
        browserChecking = false
    }

    // Báo kết quả "Lưu và kiểm tra" chỉ khi kiểm tra đã xong (không báo thành công trước).
    LaunchedEffect(checkingHealth, awaitingHealthResult) {
        if (!awaitingHealthResult || checkingHealth) return@LaunchedEffect
        awaitingHealthResult = false
        val h = healthStatus
        when {
            h?.ok == true -> {
                localNoticeIsError = false
                localNotice = if (h.version.isNotBlank()) "Đã kết nối · v${h.version}" else "Đã kết nối"
            }
            h?.error != null -> localNotice = null // lỗi đã hiện ở dòng healthError bên dưới
            else -> {
                localNoticeIsError = true
                localNotice = "Không kết nối được daemon. Kiểm tra địa chỉ và token rồi thử lại."
            }
        }
    }

    fun patchServerSettings(
        field: String,
        approvalLevel: String? = null,
        permissionMode: String? = null,
        browserEnabled: Boolean? = null,
        defaultAgent: String? = null,
        defaultCwd: String? = null,
        notifyOnDone: Boolean? = null,
        autoCompact: AutoCompactConfig? = null,
        autoCompactByAgent: Map<String, AutoCompactConfig?>? = null,
    ) {
        val base = latestDaemonSettings
        val previous = base
        val mergedByAgent = if (autoCompactByAgent != null) {
            val next = base.autoCompactByAgent.toMutableMap()
            for ((k, v) in autoCompactByAgent) {
                if (v == null) next.remove(k) else next[k] = v
            }
            next
        } else {
            base.autoCompactByAgent
        }
        val optimistic = base.copy(
            approvalLevel = approvalLevel ?: base.approvalLevel,
            permissionMode = permissionMode ?: base.permissionMode,
            browserEnabled = browserEnabled ?: base.browserEnabled,
            defaultAgent = defaultAgent ?: base.defaultAgent,
            defaultCwd = defaultCwd ?: base.defaultCwd,
            notifyOnDone = notifyOnDone ?: base.notifyOnDone,
            autoCompact = autoCompact ?: base.autoCompact,
            autoCompactByAgent = mergedByAgent,
        )
        onUpdateDaemonSettings(optimistic)
        settingsError = null
        settingsErrorField = null
        settingsRetry = null
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.updateSettings(
                    baseUrl = urlInput.ifBlank { initialUrl },
                    token = tokenInput.ifBlank { initialToken },
                    approvalLevel = approvalLevel,
                    permissionMode = permissionMode,
                    browserEnabled = browserEnabled,
                    defaultAgent = defaultAgent,
                    defaultCwd = defaultCwd,
                    notifyOnDone = notifyOnDone,
                    autoCompact = autoCompact,
                    autoCompactByAgent = autoCompactByAgent,
                )
            }
            res.onSuccess { updated ->
                onUpdateDaemonSettings(updated)
            }.onFailure { err ->
                // Trả lại đúng các trường vừa đổi về giá trị trước đó, giữ nguyên các thay đổi khác.
                val current = latestDaemonSettings
                onUpdateDaemonSettings(
                    current.copy(
                        approvalLevel = if (approvalLevel != null) previous.approvalLevel else current.approvalLevel,
                        permissionMode = if (permissionMode != null) previous.permissionMode else current.permissionMode,
                        browserEnabled = if (browserEnabled != null) previous.browserEnabled else current.browserEnabled,
                        defaultAgent = if (defaultAgent != null) previous.defaultAgent else current.defaultAgent,
                        defaultCwd = if (defaultCwd != null) previous.defaultCwd else current.defaultCwd,
                        notifyOnDone = if (notifyOnDone != null) previous.notifyOnDone else current.notifyOnDone,
                        autoCompact = if (autoCompact != null) previous.autoCompact else current.autoCompact,
                        autoCompactByAgent = if (autoCompactByAgent != null) {
                            previous.autoCompactByAgent
                        } else {
                            current.autoCompactByAgent
                        },
                    ),
                )
                settingsErrorField = field
                settingsError = "Không lưu được (${err.message ?: "lỗi kết nối"}). Đã trả lại lựa chọn cũ."
                settingsRetry = {
                    patchServerSettings(
                        field = field,
                        approvalLevel = approvalLevel,
                        permissionMode = permissionMode,
                        browserEnabled = browserEnabled,
                        defaultAgent = defaultAgent,
                        defaultCwd = defaultCwd,
                        notifyOnDone = notifyOnDone,
                        autoCompact = autoCompact,
                        autoCompactByAgent = autoCompactByAgent,
                    )
                }
            }
        }
    }

    @Composable
    fun FieldSaveError(field: String) {
        val text = settingsError
        if (settingsErrorField != field || text == null) return
        SettingsSaveError(
            text = text,
            onDismiss = {
                settingsError = null
                settingsErrorField = null
                settingsRetry = null
            },
            onRetry = settingsRetry,
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBg),
    ) {
        val sectionTitle = when (section) {
            "appearance" -> "Giao diện"
            "safety" -> "An toàn"
            "browser" -> "Trình duyệt"
            "notifications" -> "Thông báo"
            "connection" -> "Kết nối"
            "about" -> "Giới thiệu"
            else -> "Cài đặt"
        }
        ScreenTopBar(
            title = sectionTitle,
            modifier = Modifier.padding(horizontal = 12.dp),
            actions = if (fetchingSettings) {
                {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .semantics { contentDescription = "Đang tải cài đặt" },
                        contentAlignment = Alignment.Center,
                    ) {
                        SpinningRing(size = 16.dp)
                    }
                }
            } else {
                null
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
                val loadError = fetchError
                if (loadError != null && section != "appearance" && section != "about") {
                    InlineNotice(
                        text = loadError,
                        kind = NoticeKind.Error,
                        onDismiss = { fetchError = null },
                        onRetry = { fetchAttempt++ },
                    )
                    Spacer(Modifier.height(16.dp))
                }

                // ───────────────────────────── Giao diện ─────────────────────────────
                if (section == "appearance") {
                    // Bảng màu (theme) phổ biến: Catppuccin, Tokyo Night, Nord, Rosé Pine, Gruvbox...
                    SectionHeader("Bảng màu")
                    ThemeFamilyPicker(
                        selectedId = themeSettings.paletteId,
                        showDark = themeSettings.themeMode != "light",
                        onSelect = { id ->
                            val accent = when {
                                id != "turbo" -> "theme"
                                themeSettings.accentId == "theme" -> "amber"
                                else -> themeSettings.accentId
                            }
                            onUpdateThemeSettings(themeSettings.copy(paletteId = id, accentId = accent))
                        },
                    )

                    Spacer(Modifier.height(24.dp))
                    SectionHeader("Hiển thị")

                    // Chế độ màu: Tối / Sáng / Theo hệ thống
                    SettingsAdaptiveRow(title = "Chế độ nền") {
                        listOf(
                            "dark" to "Tối",
                            "light" to "Sáng",
                            "system" to "Theo hệ thống",
                        ).forEach { (modeId, label) ->
                            ChoiceChip(
                                label = label,
                                selected = themeSettings.themeMode == modeId,
                                onClick = { onUpdateThemeSettings(themeSettings.copy(themeMode = modeId)) },
                            )
                        }
                    }

                    // Màu nhấn: theo theme hoặc chọn riêng
                    SettingsAdaptiveRow(
                        title = "Màu nhấn",
                        hint = AccentSwatches.firstOrNull { it.id == themeSettings.accentId }?.label.orEmpty(),
                    ) {
                        AccentSwatches.forEach { swatch ->
                            AccentDot(
                                color = swatch.color,
                                label = swatch.label,
                                selected = themeSettings.accentId == swatch.id,
                                onClick = { onUpdateThemeSettings(themeSettings.copy(accentId = swatch.id)) },
                            )
                        }
                    }

                    // Cỡ chữ (100% – 130%): dưới 100% thì chữ 12sp xuống dưới sàn đọc được.
                    SettingsAdaptiveRow(title = "Cỡ chữ") {
                        val currentScale = themeSettings.fontScalePercent.coerceAtLeast(100)
                        listOf(100, 110, 120, 130).forEach { pct ->
                            ChoiceChip(
                                label = "$pct%",
                                selected = currentScale == pct,
                                onClick = { onUpdateThemeSettings(themeSettings.copy(fontScalePercent = pct)) },
                            )
                        }
                    }

                    // Mật độ thu gọn
                    SettingRow(
                        title = "Mật độ thu gọn",
                        hint = "Giảm khoảng đệm để hiện nhiều dòng hơn",
                        onClick = { onUpdateThemeSettings(themeSettings.copy(compactDensity = !themeSettings.compactDensity)) },
                    ) {
                        AppSwitch(
                            checked = themeSettings.compactDensity,
                            onCheckedChange = { compact ->
                                onUpdateThemeSettings(themeSettings.copy(compactDensity = compact))
                            },
                        )
                    }
                }

                // ───────────────────────────── An toàn (chế độ phê duyệt & quy tắc cứng) ─────────────────────────────
                if (section == "safety") {
                    SafetyPermissionModesSection(
                        selectedModeId = daemonSettings.permissionMode,
                        onSelectMode = { modeId ->
                            val legacyLevel = if (modeId == "manual") "strict" else "easy"
                            patchServerSettings(
                                field = "permission",
                                permissionMode = modeId,
                                approvalLevel = legacyLevel,
                            )
                        },
                    )
                    FieldSaveError("permission")

                    Spacer(Modifier.height(24.dp))

                    // Thư mục làm việc mặc định (defaultCwd) & Agent mặc định (defaultAgent)
                    SectionHeader("Phiên mới")
                    SettingsAdaptiveRow(title = "Thư mục làm việc") {
                        PickerButton(
                            label = daemonSettings.defaultCwd,
                            onClick = { showDefaultCwdPicker = true },
                            icon = Ic.FOLDER,
                            mono = true,
                        )
                    }
                    FieldSaveError("cwd")
                    SettingsAdaptiveRow(title = "Agent mặc định") {
                        listOf("claude", "codex", "agy", "opencode").forEach { ag ->
                            val vis = agentVisualFor(ag)
                            ChoiceChip(
                                label = vis.shortBadge,
                                selected = daemonSettings.defaultAgent.equals(ag, ignoreCase = true),
                                onClick = { patchServerSettings(field = "agent", defaultAgent = ag) },
                                dot = vis.tint,
                            )
                        }
                    }
                    FieldSaveError("agent")
                }

                // ───────────────────────────── Trình duyệt (cầu nối CDP) ─────────────────────────────
                if (section == "browser") {
                    SettingRow(
                        title = "Cho agent điều khiển trình duyệt",
                        hint = "Agent đọc và thao tác trang web trong Chrome hoặc Brave. " +
                            "Trang ngân hàng, ví điện tử và ô mật khẩu luôn bị chặn. " +
                            "Có hiệu lực từ phiên chat mới.",
                        onClick = {
                            patchServerSettings(field = "browser", browserEnabled = !daemonSettings.browserEnabled)
                        },
                    ) {
                        AppSwitch(
                            checked = daemonSettings.browserEnabled,
                            onCheckedChange = { enabled ->
                                patchServerSettings(field = "browser", browserEnabled = enabled)
                            },
                        )
                    }
                    FieldSaveError("browser")

                    val status = browserStatus
                    val found = status?.browsers.orEmpty()
                    SettingRow(
                        title = "Trình duyệt đang mở",
                        hint = when {
                            browserStatusError != null -> "Không hỏi được daemon: $browserStatusError"
                            status == null -> "Đang kiểm tra…"
                            found.isNotEmpty() -> found.joinToString("\n") { b ->
                                val app = when {
                                    b.packageName.contains("brave") -> "Brave"
                                    b.packageName.isNotEmpty() -> "Chrome"
                                    else -> "Trình duyệt"
                                }
                                "$app ${b.name.substringAfter('/').substringBefore('.')} · ${b.tabs} tab"
                            }
                            status.error != null -> "Thấy trình duyệt nhưng không nối được: ${status.error}"
                            else -> "Chưa thấy Chrome hoặc Brave đang chạy. Mở trình duyệt rồi bấm Kiểm tra."
                        },
                    ) {
                        if (status != null && browserStatusError == null) {
                            Badge(
                                if (found.isNotEmpty()) "Đã nối" else "Chưa nối",
                                color = if (found.isNotEmpty()) StatusGreen else StatusAmber,
                            )
                            Spacer(Modifier.width(12.dp))
                        }
                        AppButton(
                            label = "Kiểm tra",
                            onClick = { browserCheckAttempt++ },
                            kind = ButtonKind.Ghost,
                            compact = true,
                            loading = browserChecking,
                        )
                    }
                }

                // ───────────────────────────── Thông báo & nút Dừng nổi ─────────────────────────────
                if (section == "notifications") {
                    SettingRow(
                        title = "Báo khi agent chạy xong",
                        hint = "Thông báo hệ thống khi phiên chạy nền kết thúc hoặc cần duyệt",
                        onClick = {
                            patchServerSettings(field = "notify", notifyOnDone = !daemonSettings.notifyOnDone)
                        },
                    ) {
                        AppSwitch(
                            checked = daemonSettings.notifyOnDone,
                            onCheckedChange = { notify ->
                                patchServerSettings(field = "notify", notifyOnDone = notify)
                            },
                        )
                    }
                    FieldSaveError("notify")

                    SettingRow(
                        title = "Nút Dừng nổi",
                        hint = "Ngắt khẩn cấp khi agent đang điều khiển ứng dụng khác",
                    ) {
                        Badge(
                            text = if (canDrawOverlays) "Đã cấp quyền" else "Chưa cấp quyền",
                            color = if (canDrawOverlays) StatusGreen else StatusAmber,
                        )
                        Spacer(Modifier.width(12.dp))
                        AppButton(
                            label = if (canDrawOverlays) "Mở cài đặt" else "Cấp quyền",
                            onClick = onOpenOverlayPermission,
                            kind = if (canDrawOverlays) ButtonKind.Ghost else ButtonKind.Primary,
                            compact = true,
                        )
                    }
                }

                // ───────────────────────────── Kết nối daemon ─────────────────────────────
                if (section == "connection") {
                    SectionHeader(
                        text = "Daemon",
                        trailing = if (healthStatus != null) {
                            {
                                val connectedLabel = if (healthStatus.version.isNotBlank()) {
                                    "Đã kết nối · v${healthStatus.version}"
                                } else {
                                    "Đã kết nối"
                                }
                                Badge(
                                    text = if (healthStatus.ok) connectedLabel else "Lỗi kết nối",
                                    color = if (healthStatus.ok) StatusGreen else DangerRed,
                                )
                            }
                        } else {
                            null
                        },
                    )

                    AppTextField(
                        value = urlInput,
                        onValueChange = { urlInput = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = "Địa chỉ",
                        placeholder = "http://127.0.0.1:8765",
                        mono = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    )

                    Spacer(Modifier.height(16.dp))

                    AppTextField(
                        value = tokenInput,
                        onValueChange = { tokenInput = it.trim() },
                        modifier = Modifier.fillMaxWidth(),
                        label = "Token",
                        placeholder = "Dán nội dung tệp token",
                        mono = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        visualTransformation = if (showToken) {
                            VisualTransformation.None
                        } else {
                            PasswordVisualTransformation()
                        },
                        trailing = {
                            AppButton(
                                label = if (showToken) "Ẩn" else "Hiện",
                                onClick = { showToken = !showToken },
                                kind = ButtonKind.Ghost,
                                compact = true,
                            )
                        },
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = tokenFilePath,
                            color = TextMuted,
                            fontSize = TextSize.caption,
                            fontFamily = MonoFont,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(8.dp))
                        AppButton(
                            label = "Đọc lại tệp",
                            onClick = {
                                val fromFile = onReloadFileToken()
                                if (fromFile.isNotEmpty()) {
                                    tokenInput = fromFile
                                    localNoticeIsError = false
                                    localNotice = "Đã nạp token từ tệp (${fromFile.length} ký tự)"
                                } else {
                                    localNoticeIsError = true
                                    localNotice = "Không thấy tệp token hoặc tệp đang rỗng"
                                }
                            },
                            kind = ButtonKind.Ghost,
                            compact = true,
                        )
                    }

                    val notice = localNotice
                    if (notice != null) {
                        Spacer(Modifier.height(8.dp))
                        InlineNotice(
                            text = notice,
                            kind = if (localNoticeIsError) NoticeKind.Error else NoticeKind.Success,
                            onDismiss = if (localNoticeIsError) {
                                { localNotice = null }
                            } else {
                                null
                            },
                        )
                    }

                    val healthError = healthStatus?.error
                    if (healthError != null && !checkingHealth) {
                        Spacer(Modifier.height(8.dp))
                        InlineNotice(text = healthError, kind = NoticeKind.Error)
                    }

                    Spacer(Modifier.height(16.dp))

                    AppButton(
                        label = if (checkingHealth) "Đang kiểm tra…" else "Lưu và kiểm tra",
                        onClick = {
                            localNotice = null
                            awaitingHealthResult = true
                            onSaveAndCheckHealth(urlInput, tokenInput)
                        },
                        kind = ButtonKind.Primary,
                        loading = checkingHealth,
                    )
                }

                // ───────────────────────────── Giới thiệu (phiên bản) ─────────────────────────────
                if (section == "about") {
                    val appVersion = remember(context) {
                        runCatching {
                            @Suppress("DEPRECATION")
                            context.packageManager.getPackageInfo(context.packageName, 0).versionName
                        }.getOrNull()
                    }
                    SectionHeader("Phiên bản")
                    VersionInfoRow(
                        "Ứng dụng",
                        appVersion?.takeIf { it.isNotBlank() }?.let { "v$it" } ?: "Không rõ",
                        mono = appVersion != null,
                    )
                    val daemonVersion = healthStatus?.version?.takeIf { healthStatus.ok && it.isNotBlank() }
                    VersionInfoRow(
                        "Daemon",
                        daemonVersion?.let { "v$it" } ?: "Không rõ",
                        mono = daemonVersion != null,
                    )

                    val agentsList = agentDetails.ifEmpty { DaemonApi.defaultAgentDetails }
                    agentsList.forEach { ag ->
                        when {
                            !ag.installed -> VersionInfoRow(ag.name, "Chưa cài", mono = false)
                            ag.version.isNotEmpty() -> VersionInfoRow(
                                ag.name,
                                listOf("v${ag.version}", ag.defaultModel).filter { it.isNotEmpty() }.joinToString(" · "),
                            )
                            else -> VersionInfoRow(ag.name, "Đã cài", mono = false)
                        }
                    }
                }
            }
        }
    }

    if (showDefaultCwdPicker) {
        FolderPickerDialog(
            daemonUrl = urlInput.ifBlank { initialUrl },
            daemonToken = tokenInput.ifBlank { initialToken },
            initialPath = daemonSettings.defaultCwd,
            title = "Chọn thư mục làm việc mặc định",
            confirmLabel = "Lưu thư mục",
            onSelectPath = { picked ->
                showDefaultCwdPicker = false
                patchServerSettings(field = "cwd", defaultCwd = picked)
            },
            onDismiss = { showDefaultCwdPicker = false },
        )
    }
}

/** Lỗi lưu một cài đặt, đặt ngay dưới điều khiển vừa đổi. */
@Composable
private fun SettingsSaveError(text: String, onDismiss: () -> Unit, onRetry: (() -> Unit)?) {
    Spacer(Modifier.height(8.dp))
    InlineNotice(
        text = text,
        kind = NoticeKind.Error,
        onDismiss = onDismiss,
        onRetry = onRetry,
    )
    Spacer(Modifier.height(8.dp))
}

/**
 * Dòng cài đặt có điều khiển rộng (dãy chip, nút chọn đường dẫn). Đủ chỗ thì nhãn trái,
 * điều khiển phải; màn hẹp thì điều khiển xuống dòng dưới và cuộn ngang được.
 */
@Composable
private fun SettingsAdaptiveRow(
    title: String,
    hint: String = "",
    control: @Composable RowScope.() -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth >= 520.dp) {
            SettingRow(title = title, hint = hint) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    content = control,
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 6.dp),
            ) {
                Text(text = title, color = TextPrimary, fontSize = TextSize.body, lineHeight = 20.sp)
                if (hint.isNotEmpty()) {
                    Text(text = hint, color = TextMuted, fontSize = TextSize.caption, lineHeight = 19.sp)
                }
                Spacer(Modifier.height(4.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    content = control,
                )
            }
        }
    }
}

/** Một màu nhấn: chấm tròn trong vùng chạm 44dp, mục đang chọn có thêm vòng bao. */
@Composable
private fun AccentDot(color: Color, label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(CircleShape)
            .selectable(selected = selected, onClick = onClick, role = Role.RadioButton)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Box(Modifier.size(28.dp).border(2.dp, TextPrimary, CircleShape))
        }
        Box(Modifier.size(18.dp).clip(CircleShape).background(color))
    }
}

@Composable
private fun VersionInfoRow(label: String, value: String, mono: Boolean = true) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 36.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            color = TextPrimary,
            fontSize = TextSize.body,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(16.dp))
        Text(
            text = value,
            color = TextSecondary,
            fontSize = TextSize.body,
            fontFamily = if (mono) MonoFont else AppFont,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private data class ThemeChoice(val id: String, val label: String, val dark: AppPalette, val light: AppPalette)

/** Lưới các bảng màu: mỗi ô là một hàng chọn được gồm mẫu màu và tên. */
@Composable
private fun ThemeFamilyPicker(selectedId: String, showDark: Boolean, onSelect: (String) -> Unit) {
    val choices = remember {
        // Màu nhấn mặc định của Turbo lấy từ bảng màu nhấn trong AppTheme, không viết cứng.
        val turboAccent = accentColorFor(AppThemeSettings().accentId)
        listOf(
            ThemeChoice(
                "turbo", "Turbo (mặc định)",
                buildPalette(isDark = true, accent = turboAccent),
                buildPalette(isDark = false, accent = turboAccent),
            ),
        ) + ThemeFamilies.map { ThemeChoice(it.id, it.label, it.dark, it.light) }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = when {
            maxWidth >= 640.dp -> 3
            maxWidth >= 400.dp -> 2
            else -> 1
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            choices.chunked(columns).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    row.forEach { choice ->
                        val selected = choice.id == selectedId
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(Radius.md))
                                .background(if (selected) ElevatedSurface else Color.Transparent)
                                .clickable { onSelect(choice.id) }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ThemeSwatch(if (showDark) choice.dark else choice.light)
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = choice.label,
                                color = TextPrimary,
                                fontSize = TextSize.body,
                                fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (selected) {
                                Spacer(Modifier.width(6.dp))
                                LineIcon(Ic.CHECK, TextPrimary, size = 16.dp)
                            }
                        }
                    }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

/** Mẫu xem trước một bảng màu: nền, màu nhấn và hai dòng chữ, vẽ bằng chính màu của bảng đó. */
@Composable
private fun ThemeSwatch(p: AppPalette) {
    Row(
        modifier = Modifier
            .size(width = 52.dp, height = 32.dp)
            .clip(RoundedCornerShape(Radius.sm))
            .background(p.bg)
            .border(1.dp, p.hairline, RoundedCornerShape(Radius.sm))
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(p.accent))
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Box(Modifier.width(20.dp).height(3.dp).clip(RoundedCornerShape(Radius.xs)).background(p.textPrimary))
            Box(Modifier.width(13.dp).height(3.dp).clip(RoundedCornerShape(Radius.xs)).background(p.textMuted))
        }
    }
}
