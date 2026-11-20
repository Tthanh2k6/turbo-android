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
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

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
    onShowAllSections: (() -> Unit)? = null,
    onUpdateThemeSettings: (AppThemeSettings) -> Unit,
    onUpdateDaemonSettings: (DaemonSettings) -> Unit,
    onOpenOverlayPermission: () -> Unit = {},
    onSaveAndCheckHealth: (url: String, token: String) -> Unit,
    onReloadFileToken: () -> String,
) {
    val scope = rememberCoroutineScope()
    var urlInput by rememberSaveable(initialUrl) { mutableStateOf(initialUrl) }
    var tokenInput by rememberSaveable(initialToken) { mutableStateOf(initialToken) }
    var showToken by rememberSaveable { mutableStateOf(false) }
    var localSavedNotice by remember { mutableStateOf<String?>(null) }
    var settingsError by remember { mutableStateOf<String?>(null) }
    var showDefaultCwdPicker by rememberSaveable { mutableStateOf(false) }
    var showAllOverride by rememberSaveable(selectedSection) { mutableStateOf(false) }
    var browserRefreshTick by remember { mutableIntStateOf(0) }

    val effectiveUrl = urlInput.ifBlank { initialUrl }
    val effectiveToken = tokenInput.ifBlank { initialToken }

    val effectiveSection = if (showAllOverride || selectedSection.isBlank()) "all" else selectedSection
    val showAppearance = effectiveSection == "all" || effectiveSection == "appearance"
    val showSafety = effectiveSection == "all" || effectiveSection == "safety"
    val showBrowser = effectiveSection == "all" || effectiveSection == "browser"
    val showNotifications = effectiveSection == "all" || effectiveSection == "notifications"
    val showConnection = effectiveSection == "all" || effectiveSection == "connection"
    val showAbout = effectiveSection == "all" || effectiveSection == "about"

    // Đồng bộ GET /api/settings khi mở trang Cài đặt
    LaunchedEffect(initialUrl, initialToken) {
        val res = withContext(Dispatchers.IO) {
            DaemonApi.fetchSettings(initialUrl, initialToken)
        }
        res.onSuccess { fetched ->
            onUpdateDaemonSettings(fetched)
        }
    }

    fun patchServerSettings(
        approvalLevel: String? = null,
        permissionMode: String? = null,
        browserEnabled: Boolean? = null,
        defaultAgent: String? = null,
        defaultCwd: String? = null,
        notifyOnDone: Boolean? = null,
        autoCompact: AutoCompactConfig? = null,
        autoCompactByAgent: Map<String, AutoCompactConfig?>? = null,
    ) {
        val mergedByAgent = if (autoCompactByAgent != null) {
            val next = daemonSettings.autoCompactByAgent.toMutableMap()
            for ((k, v) in autoCompactByAgent) {
                if (v == null) next.remove(k) else next[k] = v
            }
            next
        } else {
            daemonSettings.autoCompactByAgent
        }
        val optimistic = daemonSettings.copy(
            approvalLevel = approvalLevel ?: daemonSettings.approvalLevel,
            permissionMode = permissionMode ?: daemonSettings.permissionMode,
            browserEnabled = browserEnabled ?: daemonSettings.browserEnabled,
            defaultAgent = defaultAgent ?: daemonSettings.defaultAgent,
            defaultCwd = defaultCwd ?: daemonSettings.defaultCwd,
            notifyOnDone = notifyOnDone ?: daemonSettings.notifyOnDone,
            autoCompact = autoCompact ?: daemonSettings.autoCompact,
            autoCompactByAgent = mergedByAgent,
        )
        onUpdateDaemonSettings(optimistic)
        settingsError = null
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
                if (browserEnabled != null) {
                    browserRefreshTick++
                }
            }.onFailure { err ->
                settingsError = "Không lưu được cài đặt daemon: ${err.message}"
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBg),
    ) {
        // Top bar
        val (sectionTitle, sectionSubtitle) = when (effectiveSection) {
            "appearance" -> "Giao diện & Hiển thị" to "Chế độ nền tối/sáng, 6 màu nhấn chủ đạo, tỷ lệ cỡ chữ và mật độ thu gọn"
            "safety" -> "An toàn & Phê duyệt" to "5 chế độ phê duyệt, quy tắc cứng và nhật ký kiểm toán băm"
            "browser" -> "Điều khiển Trình duyệt" to "Cầu nối Chrome / Brave qua giao thức CDP (turbo-browser-mcp)"
            "notifications" -> "Thông báo & Hiển thị nổi" to "Thông báo khi hoàn tất lượt chạy và quyền nút DỪNG nổi trên ứng dụng khác"
            "connection" -> "Kết nối Daemon" to "Địa chỉ HTTP cục bộ và khoá xác thực Bearer token (/etc/turbo-android/token)"
            "about" -> "Giới thiệu & Phiên bản" to "Phiên bản APK, Daemon, Debian 13 chroot và các CLI tác nhân AI"
            else -> "Cài đặt hệ thống" to "Giao diện, 5 chế độ an toàn, trình duyệt, thông báo và kết nối daemon"
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(58.dp)
                .background(PanelBg)
                .padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconTile(Ic.SETTINGS, ClaudeAmber, boxSize = 36.dp, radius = 10.dp, iconSize = 18.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = sectionTitle,
                    color = TextPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = sectionSubtitle,
                    color = TextSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (selectedSection != "all" && selectedSection.isNotBlank()) {
                Spacer(Modifier.width(10.dp))
                Box(
                    modifier = Modifier
                        .height(36.dp)
                        .surfaceCard(
                            radius = 9.dp,
                            bg = if (showAllOverride) ClaudeAmber.copy(alpha = 0.16f) else CardSurface,
                            borderColor = if (showAllOverride) ClaudeAmber.copy(alpha = 0.5f) else Hairline,
                        )
                        .clickable {
                            showAllOverride = !showAllOverride
                            if (showAllOverride) onShowAllSections?.invoke()
                        }
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (showAllOverride) "Thu về 1 mục" else "Hiện tất cả 6 mục",
                        color = if (showAllOverride) ClaudeAmber else TextSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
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
            if (settingsError != null) {
                Box(
                    modifier = Modifier
                        .widthIn(max = 720.dp)
                        .fillMaxWidth()
                        .surfaceCard(
                            radius = 12.dp,
                            bg = DangerRed.copy(alpha = 0.12f),
                            borderColor = DangerRed.copy(alpha = 0.45f),
                        )
                        .padding(14.dp),
                ) {
                    Text(text = settingsError.orEmpty(), color = DangerRed, fontSize = 13.sp)
                }
            }

            // ───────────────────────────── 1. GIAO DIỆN (APPEARANCE) ─────────────────────────────
            if (showAppearance) Column(
                modifier = Modifier
                    .widthIn(max = 720.dp)
                    .fillMaxWidth()
                    .surfaceCard(radius = CardRadius, bg = CardSurface)
                    .padding(18.dp),
            ) {
                Text(
                    text = "1. GIAO DIỆN (ÁP DỤNG TOÀN ỨNG DỤNG)",
                    color = TextMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.6.sp,
                )
                Spacer(Modifier.height(12.dp))

                // Bảng màu (theme) phổ biến: Catppuccin, Tokyo Night, Nord, Rosé Pine, Gruvbox...
                Text(
                    text = "Bảng màu",
                    color = TextSecondary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                )
                Spacer(Modifier.height(8.dp))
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
                Spacer(Modifier.height(14.dp))

                // Chế độ màu: Tối / Sáng / Theo hệ thống
                Text(
                    text = "Chế độ nền",
                    color = TextSecondary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                )
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val modes = listOf(
                        "dark" to "Tối (Obsidian)",
                        "light" to "Sáng (Daylight)",
                        "system" to "Theo hệ thống",
                    )
                    modes.forEach { (modeId, label) ->
                        val active = themeSettings.themeMode == modeId
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(38.dp)
                                .surfaceCard(
                                    radius = 10.dp,
                                    bg = if (active) ClaudeAmber.copy(alpha = 0.16f) else CodeSurface,
                                    borderColor = if (active) ClaudeAmber.copy(alpha = 0.55f) else Hairline,
                                )
                                .clickable {
                                    onUpdateThemeSettings(themeSettings.copy(themeMode = modeId))
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = label,
                                color = if (active) ClaudeAmber else TextSecondary,
                                fontSize = 12.5.sp,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            )
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))

                // Màu nhấn (Accent colour - 6 swatches)
                Text(
                    text = "Màu nhấn (theo theme hoặc chọn riêng)",
                    color = TextSecondary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AccentSwatches.forEach { swatch ->
                        val selected = themeSettings.accentId == swatch.id
                        Row(
                            modifier = Modifier
                                .height(38.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (selected) swatch.color.copy(alpha = 0.16f) else CodeSurface)
                                .border(
                                    width = if (selected) 1.5.dp else 1.dp,
                                    color = if (selected) swatch.color else Hairline,
                                    shape = RoundedCornerShape(10.dp),
                                )
                                .clickable {
                                    onUpdateThemeSettings(themeSettings.copy(accentId = swatch.id))
                                }
                                .padding(horizontal = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(16.dp)
                                    .clip(CircleShape)
                                    .background(swatch.color),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (selected) {
                                    LineIcon(Ic.CHECK, Color(0xFF0B0C0E), size = 11.dp, stroke = 2.2.dp)
                                }
                            }
                            Spacer(Modifier.width(7.dp))
                            Text(
                                text = swatch.label,
                                color = if (selected) TextPrimary else TextSecondary,
                                fontSize = 12.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            )
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))

                // Cỡ chữ (Font scale 90% – 130%)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "Tỷ lệ cỡ chữ (90% – 130%)",
                        color = TextSecondary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = "${themeSettings.fontScalePercent}%",
                        color = ClaudeAmber,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                    )
                }
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(90, 95, 100, 110, 120, 130).forEach { pct ->
                        val active = themeSettings.fontScalePercent == pct
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(36.dp)
                                .surfaceCard(
                                    radius = 9.dp,
                                    bg = if (active) ClaudeAmber.copy(alpha = 0.16f) else CodeSurface,
                                    borderColor = if (active) ClaudeAmber.copy(alpha = 0.55f) else Hairline,
                                )
                                .clickable {
                                    onUpdateThemeSettings(themeSettings.copy(fontScalePercent = pct))
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "$pct%",
                                color = if (active) ClaudeAmber else TextSecondary,
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            )
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))

                // Mật độ thu gọn (Compact density)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .surfaceCard(radius = 11.dp, bg = CodeSurface)
                        .padding(horizontal = 14.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "Mật độ hiển thị thu gọn (Compact density)",
                            color = TextPrimary,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "Thu nhỏ khoảng đệm và hiển thị được nhiều dòng dự án/tin nhắn hơn trên màn hình",
                            color = TextMuted,
                            fontSize = 12.sp,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    AppSwitch(
                        checked = themeSettings.compactDensity,
                        onCheckedChange = { compact ->
                            onUpdateThemeSettings(themeSettings.copy(compactDensity = compact))
                        },
                    )
                }
            }

            // ───────────────────────────── 2. AN TOÀN (PERMISSION MODES & HARD RULES) ─────────────────────────────
            if (showSafety) {
                Column(
                    modifier = Modifier
                        .widthIn(max = 720.dp)
                        .fillMaxWidth()
                        .surfaceCard(radius = CardRadius, bg = CardSurface)
                        .padding(18.dp),
                ) {
                    Text(
                        text = "2. AN TOÀN & CHẾ ĐỘ PHÊ DUYỆT (/VAR/LIB/TURBO-ANDROID/SETTINGS.JSON)",
                        color = TextMuted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.6.sp,
                    )
                    Spacer(Modifier.height(12.dp))

                    SafetyPermissionModesSection(
                        selectedModeId = daemonSettings.permissionMode,
                        onSelectMode = { modeId ->
                            val legacyLevel = if (modeId == "manual") "strict" else "easy"
                            patchServerSettings(
                                permissionMode = modeId,
                                approvalLevel = legacyLevel,
                            )
                        },
                    )

                    Spacer(Modifier.height(14.dp))

                    // Thư mục làm việc mặc định (defaultCwd) & Agent mặc định (defaultAgent)
                    Text(
                        text = "Thư mục làm việc mặc định (defaultCwd)",
                        color = TextSecondary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .surfaceCard(radius = 10.dp, bg = CodeSurface)
                            .clickable { showDefaultCwdPicker = true }
                            .padding(horizontal = 13.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LineIcon(Ic.FOLDER, ClaudeAmber, size = 16.dp)
                        Spacer(Modifier.width(9.dp))
                        Text(
                            text = daemonSettings.defaultCwd,
                            color = TextPrimary,
                            fontSize = 13.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = "Chọn thư mục…",
                            color = ClaudeAmber,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }

                    Spacer(Modifier.height(12.dp))

                    Text(
                        text = "Agent mặc định khi tạo phiên mới",
                        color = TextSecondary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        listOf("claude", "codex", "agy", "opencode").forEach { ag ->
                            val vis = agentVisualFor(ag)
                            val active = daemonSettings.defaultAgent.equals(ag, ignoreCase = true)
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(36.dp)
                                    .surfaceCard(
                                        radius = 9.dp,
                                        bg = if (active) vis.tint.copy(alpha = 0.16f) else CodeSurface,
                                        borderColor = if (active) vis.tint.copy(alpha = 0.55f) else Hairline,
                                    )
                                    .clickable { patchServerSettings(defaultAgent = ag) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = vis.shortBadge,
                                    color = if (active) vis.tint else TextSecondary,
                                    fontSize = 12.sp,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                )
                            }
                        }
                    }
                }

                AuditHashChainCard(
                    daemonUrl = effectiveUrl,
                    daemonToken = effectiveToken,
                    modifier = Modifier
                        .widthIn(max = 720.dp)
                        .fillMaxWidth(),
                )
            }

            // ───────────────────────────── 3. TRÌNH DUYỆT (BROWSER CDP BRIDGE) ─────────────────────────────
            if (showBrowser) {
                BrowserCdpBridgeCard(
                    daemonUrl = effectiveUrl,
                    daemonToken = effectiveToken,
                    browserEnabled = daemonSettings.browserEnabled,
                    refreshTrigger = browserRefreshTick,
                    sectionEyebrow = "3. CẦU NỐI TRÌNH DUYỆT (TURBO-BROWSER-MCP)",
                    onToggleBrowserEnabled = { enabled ->
                        patchServerSettings(browserEnabled = enabled)
                    },
                    modifier = Modifier
                        .widthIn(max = 720.dp)
                        .fillMaxWidth(),
                )
            }

            // ───────────────────────────── 4. THÔNG BÁO & NÚT DỪNG NỔI ─────────────────────────────
            if (showNotifications) Column(
                modifier = Modifier
                    .widthIn(max = 720.dp)
                    .fillMaxWidth()
                    .surfaceCard(radius = CardRadius, bg = CardSurface)
                    .padding(18.dp),
            ) {
                Text(
                    text = "4. THÔNG BÁO & HIỂN THỊ NỔI",
                    color = TextMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.6.sp,
                )
                Spacer(Modifier.height(12.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .surfaceCard(radius = 11.dp, bg = CodeSurface)
                        .padding(horizontal = 14.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "Thông báo khi Agent hoàn tất lượt chạy (notifyOnDone)",
                            color = TextPrimary,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "Hiển thị thông báo hệ thống khi phiên chạy nền kết thúc hoặc cần phê duyệt",
                            color = TextMuted,
                            fontSize = 12.sp,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    AppSwitch(
                        checked = daemonSettings.notifyOnDone,
                        onCheckedChange = { notify ->
                            patchServerSettings(notifyOnDone = notify)
                        },
                    )
                }

                Spacer(Modifier.height(10.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .surfaceCard(
                            radius = 11.dp,
                            bg = if (canDrawOverlays) CodeSurface else StatusAmber.copy(alpha = 0.12f),
                            borderColor = if (canDrawOverlays) Hairline else StatusAmber.copy(alpha = 0.45f),
                        )
                        .padding(horizontal = 14.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StatusDot(if (canDrawOverlays) StatusGreen else StatusAmber, size = 8.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = if (canDrawOverlays) {
                                "Quyền nút DỪNG nổi trên ứng dụng khác: Đã bật"
                            } else {
                                "Quyền nút DỪNG nổi trên ứng dụng khác: Chưa cấp"
                            },
                            color = TextPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "Giúp ngắt khẩn cấp khi Agent đang điều khiển màn hình ứng dụng khác",
                            color = TextMuted,
                            fontSize = 11.5.sp,
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Box(
                        modifier = Modifier
                            .height(34.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .background(if (canDrawOverlays) ElevatedSurface else ClaudeAmber)
                            .clickable(onClick = onOpenOverlayPermission)
                            .padding(horizontal = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = if (canDrawOverlays) "Cài đặt quyền" else "Cấp quyền ngay",
                            color = if (canDrawOverlays) TextPrimary else Color(0xFF0B0C0E),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }

            // ───────────────────────────── 5. KẾT NỐI DAEMON ─────────────────────────────
            if (showConnection) Column(
                modifier = Modifier
                    .widthIn(max = 720.dp)
                    .fillMaxWidth()
                    .surfaceCard(radius = CardRadius, bg = CardSurface)
                    .padding(18.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "5. KẾT NỐI DAEMON (HTTP & BEARER TOKEN)",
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
                                .padding(horizontal = 10.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            StatusDot(badgeColor, size = 6.dp)
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = if (healthStatus.ok) "Đã nối · v${healthStatus.version}" else "Lỗi kết nối",
                                color = badgeColor,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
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
                        .height(44.dp)
                        .surfaceCard(radius = 10.dp, bg = CodeSurface)
                        .padding(horizontal = 14.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    BasicTextField(
                        value = urlInput,
                        onValueChange = { urlInput = it },
                        singleLine = true,
                        textStyle = TextStyle(
                            color = TextPrimary,
                            fontSize = 13.5.sp,
                            fontFamily = FontFamily.Monospace,
                        ),
                        cursorBrush = SolidColor(ClaudeAmber),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                Spacer(Modifier.height(12.dp))

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "Token xác thực (/etc/turbo-android/token)",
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
                        .height(44.dp)
                        .surfaceCard(radius = 10.dp, bg = CodeSurface)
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
                                fontSize = 13.5.sp,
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
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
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

                if (healthStatus?.error != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = healthStatus.error,
                        color = DangerRed,
                        fontSize = 12.5.sp,
                    )
                }

                Spacer(Modifier.height(14.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(ClaudeAmber)
                        .clickable(enabled = !checkingHealth) {
                            localSavedNotice = "Đã lưu cấu hình kết nối"
                            onSaveAndCheckHealth(urlInput, tokenInput)
                        },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    if (checkingHealth) {
                        SpinningRing(color = Color(0xFF0B0C0E), size = 16.dp, stroke = 2.2.dp)
                    } else {
                        LineIcon(Ic.REFRESH, Color(0xFF0B0C0E), size = 16.dp, stroke = 2.2.dp)
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (checkingHealth) "Đang kiểm tra kết nối…" else "Lưu & Kiểm tra kết nối",
                        color = Color(0xFF0B0C0E),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }

            // ───────────────────────────── 6. GIỚI THIỆU (VERSIONS) ─────────────────────────────
            if (showAbout) Column(
                modifier = Modifier
                    .widthIn(max = 720.dp)
                    .fillMaxWidth()
                    .surfaceCard(radius = CardRadius, bg = CardSurface)
                    .padding(18.dp),
            ) {
                Text(
                    text = "6. GIỚI THIỆU & PHIÊN BẢN HỆ THỐNG",
                    color = TextMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.6.sp,
                )
                Spacer(Modifier.height(12.dp))

                VersionInfoRow("Ứng dụng Turbo Android APK", "v0.3.0 (CloudCLI + VS Code Native)")
                VersionInfoRow("Turbo Android Daemon", "v${healthStatus?.version?.ifEmpty { "0.3.0" } ?: "0.3.0"}")
                VersionInfoRow("Môi trường thực thi", "Debian 13 (trixie) chroot · /home/thanh")

                val agentsList = agentDetails.ifEmpty { DaemonApi.defaultAgentDetails }
                agentsList.forEach { ag ->
                    val verLabel = when {
                        !ag.installed -> "Chưa cài đặt"
                        ag.version.isNotEmpty() -> "v${ag.version} (${ag.defaultModel.ifEmpty { "mặc định" }})"
                        else -> "Đã cài đặt"
                    }
                    VersionInfoRow(ag.name, verLabel)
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
                patchServerSettings(defaultCwd = picked)
            },
            onDismiss = { showDefaultCwdPicker = false },
        )
    }
}

@Composable
private fun VersionInfoRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            color = TextSecondary,
            fontSize = 13.sp,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            color = TextPrimary,
            fontSize = 12.5.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

private data class ThemeChoice(val id: String, val label: String, val description: String, val dark: AppPalette, val light: AppPalette)

@Composable
private fun ThemeFamilyPicker(selectedId: String, showDark: Boolean, onSelect: (String) -> Unit) {
    val choices = remember {
        listOf(
            ThemeChoice(
                "turbo", "Turbo (mặc định)", "Obsidian / Daylight · cam Claude",
                buildPalette(isDark = true, accent = Color(0xFFE57C48)),
                buildPalette(isDark = false, accent = Color(0xFFE57C48)),
            ),
        ) + ThemeFamilies.map { ThemeChoice(it.id, it.label, it.description, it.dark, it.light) }
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        choices.chunked(4).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                row.forEach { choice ->
                    val p = if (showDark) choice.dark else choice.light
                    val selected = choice.id == selectedId
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .border(
                                width = if (selected) 2.dp else 1.dp,
                                color = if (selected) ClaudeAmber else Hairline,
                                shape = RoundedCornerShape(12.dp),
                            )
                            .clickable { onSelect(choice.id) }
                            .padding(8.dp),
                    ) {
                        // Mini preview: background, a card, the accent bar and status dots
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(64.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(p.bg)
                                .padding(8.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Box(Modifier.fillMaxWidth(0.55f).height(7.dp).clip(RoundedCornerShape(4.dp)).background(p.textPrimary))
                            Box(Modifier.fillMaxWidth(0.8f).height(5.dp).clip(RoundedCornerShape(3.dp)).background(p.textMuted))
                            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.width(26.dp).height(9.dp).clip(RoundedCornerShape(4.dp)).background(p.accent))
                                Box(Modifier.size(9.dp).clip(CircleShape).background(p.statusGreen))
                                Box(Modifier.size(9.dp).clip(CircleShape).background(p.statusAmber))
                                Box(Modifier.size(9.dp).clip(CircleShape).background(p.dangerRed))
                                Spacer(Modifier.weight(1f))
                                Box(Modifier.width(22.dp).height(12.dp).clip(RoundedCornerShape(4.dp)).background(p.cardSurface))
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = choice.label,
                            color = if (selected) ClaudeAmber else TextPrimary,
                            fontSize = 12.5.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = choice.description,
                            color = TextMuted,
                            fontSize = 10.5.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
fun BrowserCdpBridgeCard(
    daemonUrl: String,
    daemonToken: String,
    browserEnabled: Boolean,
    refreshTrigger: Int = 0,
    sectionEyebrow: String = "CẦU NỐI TRÌNH DUYỆT (TURBO-BROWSER-MCP)",
    onToggleBrowserEnabled: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<BrowserBridgeStatus?>(null) }
    var loading by remember { mutableStateOf(false) }
    var actionBusy by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    fun fetchStatus(clearError: Boolean = true) {
        loading = true
        if (clearError) errorMsg = null
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.getBrowserStatus(daemonUrl, daemonToken)
            }
            loading = false
            res.onSuccess { st ->
                status = st
            }.onFailure { err ->
                errorMsg = "Không kiểm tra được cầu nối CDP: ${err.message}"
            }
        }
    }

    fun startBridge(pkg: String? = null, socket: String? = null) {
        if (actionBusy) return
        actionBusy = true
        errorMsg = null
        if (!browserEnabled) {
            onToggleBrowserEnabled(true)
        }
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.startBrowserBridge(daemonUrl, daemonToken, pkg = pkg, socket = socket)
            }
            actionBusy = false
            res.onSuccess { st ->
                status = st
            }.onFailure { err ->
                errorMsg = err.message ?: "Không khởi động được cầu nối CDP"
                fetchStatus(clearError = false)
            }
        }
    }

    fun stopBridge() {
        if (actionBusy) return
        actionBusy = true
        errorMsg = null
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.stopBrowserBridge(daemonUrl, daemonToken)
            }
            actionBusy = false
            res.onSuccess { st ->
                status = st
            }.onFailure { err ->
                errorMsg = err.message ?: "Không tắt được cầu nối CDP"
            }
        }
    }

    LaunchedEffect(daemonUrl, daemonToken, refreshTrigger) {
        fetchStatus()
    }

    val effectiveEnabled = status?.enabled ?: browserEnabled
    val isRunning = status?.running == true
    val browsers = status?.browsers.orEmpty()
    val (badgeText, badgeColor) = when {
        isRunning -> "Đang chạy cổng ${status?.port ?: 9333}" to StatusGreen
        !effectiveEnabled -> "Đã tắt" to TextMuted
        browsers.isEmpty() -> "Chưa mở Brave/Chrome" to StatusAmber
        else -> "Chưa kết nối" to StatusAmber
    }

    Column(
        modifier = modifier
            .surfaceCard(
                radius = CardRadius,
                bg = CardSurface,
                borderColor = if (isRunning) StatusGreen.copy(alpha = 0.4f) else Hairline,
            )
            .padding(18.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = sectionEyebrow,
                color = TextMuted,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.6.sp,
                modifier = Modifier.weight(1f),
            )
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(badgeColor.copy(alpha = 0.14f))
                    .border(1.dp, badgeColor.copy(alpha = 0.42f), CircleShape)
                    .padding(horizontal = 9.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StatusDot(badgeColor, size = 6.dp)
                Spacer(Modifier.width(5.dp))
                Text(
                    text = badgeText,
                    color = badgeColor,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }

        Spacer(Modifier.height(12.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .surfaceCard(radius = 11.dp, bg = CodeSurface)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconTile(
                d = Ic.GLOBE,
                color = if (isRunning) StatusGreen else ClaudeAmber,
                boxSize = 36.dp,
                radius = 10.dp,
                iconSize = 18.dp,
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = "Cho phép Agent điều khiển trình duyệt (turbo-browser)",
                    color = TextPrimary,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(3.dp))
                val detailText = when {
                    isRunning -> "Đã gắn ${status?.selectedSocket ?: "socket"} → 127.0.0.1:${status?.port ?: 9333} (token phiên cục bộ, không lộ ra ngoài)."
                    !effectiveEnabled -> "Bật công tắc để khởi chạy cầu nối CDP tới Chrome / Brave đang mở trên máy."
                    browsers.isEmpty() -> "Hãy mở Brave hoặc Chrome (bật DevTools) rồi bấm Làm mới hoặc Kết nối lại."
                    else -> "Phát hiện ${browsers.size} socket DevTools hợp lệ. Chọn trình duyệt bên dưới hoặc bấm Kết nối lại."
                }
                Text(
                    text = detailText,
                    color = TextSecondary,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                )
            }
            Spacer(Modifier.width(12.dp))
            AppSwitch(
                checked = browserEnabled,
                enabled = !actionBusy,
                onCheckedChange = { enabled ->
                    onToggleBrowserEnabled(enabled)
                    if (!enabled && isRunning) {
                        stopBridge()
                    }
                },
            )
        }

        Spacer(Modifier.height(12.dp))

        Text(
            text = "TRÌNH DUYỆT PHÁT HIỆN (${browsers.size})",
            color = TextMuted,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.5.sp,
        )
        Spacer(Modifier.height(6.dp))

        if (browsers.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .surfaceCard(radius = 10.dp, bg = CodeSurface)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                Text(
                    text = "Chưa phát hiện gói Brave hoặc Chrome nào đang mở DevTools socket.",
                    color = TextMuted,
                    fontSize = 12.sp,
                )
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                browsers.forEach { target ->
                    val isSelected = isRunning && status?.selectedSocket == target.socket
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .surfaceCard(
                                radius = 10.dp,
                                bg = if (isSelected) StatusGreen.copy(alpha = 0.09f) else CodeSurface,
                                borderColor = if (isSelected) StatusGreen.copy(alpha = 0.45f) else Hairline,
                            )
                            .clickable(enabled = !actionBusy) {
                                startBridge(
                                    pkg = if (target.socket.isEmpty()) target.pkg.ifEmpty { null } else null,
                                    socket = target.socket.ifEmpty { null },
                                )
                            }
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        StatusDot(if (isSelected) StatusGreen else GeminiBlue, size = 7.dp)
                        Spacer(Modifier.width(9.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = target.pkg.ifEmpty { "Trình duyệt DevTools" },
                                color = TextPrimary,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = buildString {
                                    append(target.socket.ifEmpty { "socket" })
                                    if (target.pid != null) append(" · PID ${target.pid}")
                                },
                                color = TextMuted,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(7.dp))
                                .background(
                                    if (isSelected) StatusGreen.copy(alpha = 0.16f) else ClaudeAmber.copy(alpha = 0.14f),
                                )
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                        ) {
                            Text(
                                text = if (isSelected) "Đang gắn" else "Gắn cầu",
                                color = if (isSelected) StatusGreen else ClaudeAmber,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
            }
        }

        val visibleError = errorMsg ?: status?.lastError
        if (!visibleError.isNullOrBlank()) {
            Spacer(Modifier.height(10.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .surfaceCard(
                        radius = 10.dp,
                        bg = DangerRed.copy(alpha = 0.12f),
                        borderColor = DangerRed.copy(alpha = 0.45f),
                    )
                    .padding(horizontal = 12.dp, vertical = 9.dp),
            ) {
                Text(
                    text = visibleError,
                    color = DangerRed,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                )
            }
        }

        Spacer(Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(38.dp)
                    .surfaceCard(radius = 10.dp, bg = ElevatedSurface)
                    .clickable(enabled = !loading && !actionBusy) { fetchStatus() },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                if (loading) {
                    SpinningRing(color = ClaudeAmber, size = 14.dp)
                } else {
                    LineIcon(Ic.REFRESH, TextPrimary, size = 14.dp)
                }
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "Làm mới",
                    color = TextPrimary,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(38.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(ClaudeAmber)
                    .clickable(enabled = !actionBusy) { startBridge() },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                if (actionBusy) {
                    SpinningRing(color = Color(0xFF0B0C0E), size = 14.dp)
                } else {
                    LineIcon(Ic.PLUG, Color(0xFF0B0C0E), size = 14.dp, stroke = 2.dp)
                }
                Spacer(Modifier.width(6.dp))
                Text(
                    text = if (actionBusy) "Đang nối…" else "Kết nối lại",
                    color = Color(0xFF0B0C0E),
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Bold,
                )
            }

            if (isRunning) {
                Box(
                    modifier = Modifier
                        .height(38.dp)
                        .surfaceCard(
                            radius = 10.dp,
                            bg = DangerRed.copy(alpha = 0.12f),
                            borderColor = DangerRed.copy(alpha = 0.4f),
                        )
                        .clickable(enabled = !actionBusy) { stopBridge() }
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Ngắt cầu",
                        color = DangerRed,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }
}

@Composable
fun AuditHashChainCard(
    daemonUrl: String,
    daemonToken: String,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var report by remember { mutableStateOf<AuditReport?>(null) }
    var loading by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var showAllEntries by remember { mutableStateOf(false) }

    fun verifyNow() {
        loading = true
        errorMsg = null
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.getAuditReport(
                    baseUrl = daemonUrl,
                    token = daemonToken,
                    limit = 50,
                    context = context,
                )
            }
            loading = false
            res.onSuccess { rep ->
                report = rep
            }.onFailure { err ->
                errorMsg = "Không đọc được nhật ký kiểm toán: ${err.message}"
            }
        }
    }

    LaunchedEffect(daemonUrl, daemonToken) {
        verifyNow()
    }

    val currentReport = report
    val isTampered = currentReport?.tamperDetected == true || (currentReport != null && !currentReport.valid)
    val (badgeText, badgeColor) = when {
        currentReport == null -> "Chưa kiểm tra" to TextMuted
        isTampered -> "Cảnh báo chuỗi băm" to DangerRed
        else -> "Chuỗi băm hợp lệ · ${currentReport.count} bản ghi" to StatusGreen
    }

    Column(
        modifier = modifier
            .surfaceCard(
                radius = CardRadius,
                bg = CardSurface,
                borderColor = if (isTampered) DangerRed.copy(alpha = 0.6f) else Hairline,
            )
            .padding(18.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "NHẬT KÝ KIỂM TOÁN BẢO MẬT (HASH-CHAIN)",
                color = TextMuted,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.6.sp,
                modifier = Modifier.weight(1f),
            )
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(badgeColor.copy(alpha = 0.14f))
                    .border(1.dp, badgeColor.copy(alpha = 0.42f), CircleShape)
                    .padding(horizontal = 9.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StatusDot(badgeColor, size = 6.dp)
                Spacer(Modifier.width(5.dp))
                Text(
                    text = badgeText,
                    color = badgeColor,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }

        Spacer(Modifier.height(12.dp))

        if (isTampered && currentReport != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .surfaceCard(
                        radius = 11.dp,
                        bg = DangerRed.copy(alpha = 0.14f),
                        borderColor = DangerRed.copy(alpha = 0.65f),
                    )
                    .padding(12.dp),
                verticalAlignment = Alignment.Top,
            ) {
                IconTile(Ic.SHIELD_ALERT, DangerRed, boxSize = 34.dp, radius = 9.dp, iconSize = 17.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "CẢNH BÁO TOÀN VẸN NHẬT KÝ BỊ XÂM PHẠM",
                        color = DangerRed,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = currentReport.tamperReason.ifEmpty {
                            "Chuỗi băm không hợp lệ hoặc không khớp mốc đã lưu."
                        },
                        color = TextPrimary,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Mốc máy: #${currentReport.savedHeadSeq} · Daemon: #${currentReport.headSeq}",
                        color = TextMuted,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
        }

        if (errorMsg != null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .surfaceCard(
                        radius = 10.dp,
                        bg = DangerRed.copy(alpha = 0.12f),
                        borderColor = DangerRed.copy(alpha = 0.45f),
                    )
                    .padding(horizontal = 12.dp, vertical = 9.dp),
            ) {
                Text(text = errorMsg.orEmpty(), color = DangerRed, fontSize = 12.sp)
            }
            Spacer(Modifier.height(10.dp))
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .surfaceCard(radius = 11.dp, bg = CodeSurface)
                .padding(horizontal = 13.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = if (currentReport != null) {
                        val shortHash = currentReport.headHash.ifEmpty { "000000000000" }.take(12)
                        "Đỉnh chuỗi: #${currentReport.headSeq} · SHA-256 $shortHash…"
                    } else {
                        "Đang tải chuỗi băm kiểm toán…"
                    },
                    color = TextPrimary,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "/var/log/turbo-android/audit.jsonl · Đối chiếu mốc cục bộ tự động",
                    color = TextMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(10.dp))
            Row(
                modifier = Modifier
                    .height(34.dp)
                    .surfaceCard(
                        radius = 9.dp,
                        bg = ElevatedSurface,
                        borderColor = ClaudeAmber.copy(alpha = 0.45f),
                    )
                    .clickable(enabled = !loading) { verifyNow() }
                    .padding(horizontal = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (loading) {
                    SpinningRing(color = ClaudeAmber, size = 13.dp)
                } else {
                    LineIcon(Ic.SHIELD_ALERT, ClaudeAmber, size = 14.dp)
                }
                Spacer(Modifier.width(6.dp))
                Text(
                    text = if (loading) "Đang kiểm…" else "Kiểm tra ngay",
                    color = TextPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }

        val entries = currentReport?.entries.orEmpty()
        Spacer(Modifier.height(12.dp))
        Text(
            text = "SỰ KIỆN NHẠY CẢM GẦN ĐÂY (${entries.size})",
            color = TextMuted,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.5.sp,
        )
        Spacer(Modifier.height(6.dp))

        if (entries.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .surfaceCard(radius = 10.dp, bg = CodeSurface)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                Text(
                    text = "Chưa có bản ghi kiểm toán nào.",
                    color = TextMuted,
                    fontSize = 12.sp,
                )
            }
        } else {
            val visibleEntries = if (showAllEntries) entries else entries.take(12)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                visibleEntries.forEach { entry ->
                    AuditEntryRow(entry = entry)
                }
            }
            if (entries.size > 12) {
                Spacer(Modifier.height(8.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(34.dp)
                        .surfaceCard(radius = 9.dp, bg = CodeSurface)
                        .clickable { showAllEntries = !showAllEntries },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (showAllEntries) "Thu gọn danh sách" else "Xem tất cả ${entries.size} bản ghi",
                        color = ClaudeAmber,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

@Composable
private fun AuditEntryRow(entry: AuditEntry) {
    val decLower = entry.decision.trim().lowercase()
    val (decLabel, decColor) = when (decLower) {
        "allow", "allowed", "ok", "pass" -> "CHO PHÉP" to StatusGreen
        "deny", "denied", "blocked", "block" -> "TỪ CHỐI" to DangerRed
        "error", "fail", "failed" -> "LỖI" to DangerRed
        "ask", "prompt", "pending" -> "HỎI DUYỆT" to StatusAmber
        else -> (entry.decision.ifEmpty { entry.type }.uppercase().take(10)) to TextSecondary
    }
    val toolOrEvent = entry.tool.ifEmpty { entry.type }.ifEmpty { "event" }
    val timeLabel = formatAuditTimestamp(entry.ts)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .surfaceCard(radius = 10.dp, bg = CodeSurface)
            .padding(horizontal = 12.dp, vertical = 9.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = timeLabel,
                color = TextMuted,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = toolOrEvent,
                color = TextPrimary,
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(decColor.copy(alpha = 0.14f))
                    .border(1.dp, decColor.copy(alpha = 0.4f), RoundedCornerShape(6.dp))
                    .padding(horizontal = 7.dp, vertical = 2.dp),
            ) {
                Text(
                    text = decLabel,
                    color = decColor,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        if (entry.summary.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = entry.summary,
                color = TextSecondary,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(3.dp))
        Text(
            text = buildString {
                append("#${entry.seq}")
                if (entry.type.isNotEmpty() && entry.type != toolOrEvent) append(" · ${entry.type}")
                if (entry.by.isNotEmpty()) append(" · bởi ${entry.by}")
            },
            color = TextMuted,
            fontSize = 10.5.sp,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun formatAuditTimestamp(rawTs: String): String {
    val ms = parseIsoMillis(rawTs) ?: return rawTs.take(8).ifEmpty { "--:--:--" }
    return try {
        SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(ms))
    } catch (_: Exception) {
        rawTs.take(8)
    }
}
