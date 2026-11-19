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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
        browserEnabled: Boolean? = null,
        defaultAgent: String? = null,
        defaultCwd: String? = null,
        notifyOnDone: Boolean? = null,
    ) {
        val optimistic = daemonSettings.copy(
            approvalLevel = approvalLevel ?: daemonSettings.approvalLevel,
            browserEnabled = browserEnabled ?: daemonSettings.browserEnabled,
            defaultAgent = defaultAgent ?: daemonSettings.defaultAgent,
            defaultCwd = defaultCwd ?: daemonSettings.defaultCwd,
            notifyOnDone = notifyOnDone ?: daemonSettings.notifyOnDone,
        )
        onUpdateDaemonSettings(optimistic)
        settingsError = null
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.updateSettings(
                    baseUrl = urlInput.ifBlank { initialUrl },
                    token = tokenInput.ifBlank { initialToken },
                    approvalLevel = approvalLevel,
                    browserEnabled = browserEnabled,
                    defaultAgent = defaultAgent,
                    defaultCwd = defaultCwd,
                    notifyOnDone = notifyOnDone,
                )
            }
            res.onSuccess { updated ->
                onUpdateDaemonSettings(updated)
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
            "safety" -> "An toàn & Phê duyệt" to "Chính sách phê duyệt công cụ (easy / strict), thư mục và agent mặc định"
            "browser" -> "Điều khiển Trình duyệt" to "Cầu nối Chrome / Brave qua giao thức CDP (cờ browserEnabled)"
            "notifications" -> "Thông báo & Hiển thị nổi" to "Thông báo khi hoàn tất lượt chạy và quyền nút DỪNG nổi trên ứng dụng khác"
            "connection" -> "Kết nối Daemon" to "Địa chỉ HTTP cục bộ và khoá xác thực Bearer token (/etc/turbo-android/token)"
            "about" -> "Giới thiệu & Phiên bản" to "Phiên bản APK, Daemon, Debian 13 chroot và các CLI tác nhân AI"
            else -> "Cài đặt hệ thống" to "Giao diện, chính sách an toàn, trình duyệt, thông báo và kết nối daemon"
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
                )
                Text(
                    text = sectionSubtitle,
                    color = TextMuted,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (selectedSection != "all" && selectedSection.isNotBlank()) {
                Spacer(Modifier.width(10.dp))
                Box(
                    modifier = Modifier
                        .height(32.dp)
                        .surfaceCard(
                            radius = 9.dp,
                            bg = if (showAllOverride) ClaudeAmber.copy(alpha = 0.16f) else CardSurface,
                            borderColor = if (showAllOverride) ClaudeAmber.copy(alpha = 0.5f) else Hairline,
                        )
                        .clickable {
                            showAllOverride = !showAllOverride
                            if (showAllOverride) onShowAllSections?.invoke()
                        }
                        .padding(horizontal = 11.dp),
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

            // ───────────────────────────── 2. AN TOÀN (APPROVAL LEVEL & DEFAULTS) ─────────────────────────────
            if (showSafety) Column(
                modifier = Modifier
                    .widthIn(max = 720.dp)
                    .fillMaxWidth()
                    .surfaceCard(radius = CardRadius, bg = CardSurface)
                    .padding(18.dp),
            ) {
                Text(
                    text = "2. AN TOÀN & MỨC ĐỘ PHÊ DUYỆT (/VAR/LIB/TURBO-ANDROID/SETTINGS.JSON)",
                    color = TextMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.6.sp,
                )
                Spacer(Modifier.height(12.dp))

                val isEasy = daemonSettings.approvalLevel != "strict"
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    // Option 1: Easy
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .surfaceCard(
                                radius = 12.dp,
                                bg = if (isEasy) ElevatedSurface else CodeSurface,
                                borderColor = if (isEasy) ClaudeAmber.copy(alpha = 0.55f) else Hairline,
                            )
                            .clickable { patchServerSettings(approvalLevel = "easy") }
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconTile(
                            d = Ic.SHIELD_ALERT,
                            color = if (isEasy) ClaudeAmber else TextMuted,
                            boxSize = 36.dp,
                            radius = 10.dp,
                            iconSize = 18.dp,
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = "Dễ — Chỉ hỏi thao tác rủi ro cao (easy)",
                                color = TextPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = "Tự động cho phép đọc cây giao diện, chụp màn hình, chạm/vuốt thường. Luôn hỏi xác nhận khi chạy root_shell, settings_put hoặc lệnh hệ thống nguy hiểm.",
                                color = TextSecondary,
                                fontSize = 12.sp,
                                lineHeight = 17.sp,
                            )
                        }
                        if (isEasy) {
                            Spacer(Modifier.width(8.dp))
                            LineIcon(Ic.CHECK, ClaudeAmber, size = 18.dp, stroke = 2.2.dp)
                        }
                    }

                    // Option 2: Strict
                    val isStrict = !isEasy
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .surfaceCard(
                                radius = 12.dp,
                                bg = if (isStrict) ElevatedSurface else CodeSurface,
                                borderColor = if (isStrict) ClaudeAmber.copy(alpha = 0.55f) else Hairline,
                            )
                            .clickable { patchServerSettings(approvalLevel = "strict") }
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconTile(
                            d = Ic.LOCK,
                            color = if (isStrict) ClaudeAmber else TextMuted,
                            boxSize = 36.dp,
                            radius = 10.dp,
                            iconSize = 18.dp,
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = "Nghiêm ngặt — Hỏi trước mọi thao tác điều khiển (strict)",
                                color = TextPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = "Yêu cầu bạn bấm Cho phép trên hộp thoại phê duyệt trước khi Agent chạm, nhập chữ, mở ứng dụng hoặc chạy lệnh hệ thống.",
                                color = TextSecondary,
                                fontSize = 12.sp,
                                lineHeight = 17.sp,
                            )
                        }
                        if (isStrict) {
                            Spacer(Modifier.width(8.dp))
                            LineIcon(Ic.CHECK, ClaudeAmber, size = 18.dp, stroke = 2.2.dp)
                        }
                    }
                }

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
                    listOf("claude", "codex", "gemini", "opencode").forEach { ag ->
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

            // ───────────────────────────── 3. TRÌNH DUYỆT (BROWSER CDP BRIDGE) ─────────────────────────────
            if (showBrowser) Column(
                modifier = Modifier
                    .widthIn(max = 720.dp)
                    .fillMaxWidth()
                    .surfaceCard(radius = CardRadius, bg = CardSurface)
                    .padding(18.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "3. ĐIỀU KHIỂN TRÌNH DUYỆT (BROWSER)",
                        color = TextMuted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.6.sp,
                        modifier = Modifier.weight(1f),
                    )
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(StatusAmber.copy(alpha = 0.16f))
                            .border(1.dp, StatusAmber.copy(alpha = 0.45f), RoundedCornerShape(6.dp))
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = "SẮP CÓ",
                            color = StatusAmber,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.5.sp,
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
                    IconTile(Ic.GLOBE, ClaudeAmber, boxSize = 36.dp, radius = 10.dp, iconSize = 18.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "Cho phép Agent kết nối trình duyệt (browserEnabled)",
                            color = TextPrimary,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = "Sắp có: Cờ cấu hình đã được lưu vào settings.json. Cầu nối Chrome / Brave qua giao thức CDP đang được hoàn thiện cho đợt cập nhật tiếp theo.",
                            color = TextSecondary,
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    AppSwitch(
                        checked = daemonSettings.browserEnabled,
                        onCheckedChange = { enabled ->
                            patchServerSettings(browserEnabled = enabled)
                        },
                    )
                }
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
