package vn.trungthanh.turboandroid

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.BatteryManager
import android.os.Environment
import android.os.StatFs
import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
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
fun UsageScreen(
    daemonUrl: String,
    daemonToken: String,
    sessionTitle: String = "",
    sessionAgent: String = "",
    sessionTurns: List<TimelineItem.TurnResult> = emptyList(),
    sessionAutoCompactThresholdPercent: Int? = 75,
    sidePanelCollapsed: Boolean = true,
    onToggleSidePanel: (() -> Unit)? = null,
    onOpenPreview: (port: Int, path: String) -> Unit = { _, _ -> },
    onOpenCommandPalette: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var selectedRange by rememberSaveable { mutableStateOf("7d") } // "today" | "7d" | "30d"
    var usageResp by remember { mutableStateOf<UsageResponse?>(null) }
    var localSystemFallback by remember { mutableStateOf<SystemMiniStats?>(null) }
    var loading by remember { mutableStateOf(false) }
    var errorNotice by remember { mutableStateOf<String?>(null) }
    var customPortInput by rememberSaveable { mutableStateOf("5173") }

    var probingClaude by remember { mutableStateOf(false) }

    fun loadUsageData(range: String = selectedRange) {
        loading = true
        errorNotice = null
        scope.launch {
            val (localStats, res) = withContext(Dispatchers.IO) {
                val stats = readLocalAndroidSystemStats(context)
                val remote = DaemonApi.fetchUsage(daemonUrl, daemonToken, range = range)
                stats to remote
            }
            localSystemFallback = localStats
            loading = false
            res.onSuccess { data ->
                usageResp = data
            }.onFailure { err ->
                errorNotice = "Không tải được dữ liệu mức dùng từ daemon: ${err.message}"
            }
        }
    }

    LaunchedEffect(daemonUrl, daemonToken, selectedRange) {
        loadUsageData(selectedRange)
    }

    fun openLocalPortInBrowser(port: Int) {
        if (port !in 1..65535) return
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse("http://127.0.0.1:$port")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (_: Exception) {
            errorNotice = "Không mở được trình duyệt cho cổng $port"
        }
    }

    val agentCards = remember(usageResp) {
        // turbo-android:* cards only repeat the vendor totals; the open-session panel covers them.
        val fromServer = usageResp?.agents.orEmpty().filterNot { it.id.startsWith("turbo-android") }
        if (fromServer.isNotEmpty()) {
            fromServer
        } else {
            defaultFallbackUsageCards()
        }
    }

    val mergedSystem = remember(usageResp?.system, localSystemFallback) {
        mergeSystemStats(usageResp?.system, localSystemFallback)
    }

    val ports = usageResp?.ports.orEmpty()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBg),
    ) {
        // Top bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .background(PanelBg)
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onToggleSidePanel != null) {
                HeaderSidebarToggleButton(
                    isPanelVisible = !sidePanelCollapsed,
                    onToggle = onToggleSidePanel,
                )
                Spacer(Modifier.width(8.dp))
            }
            IconTile(Ic.CHART, ClaudeAmber, boxSize = 36.dp, radius = 10.dp, iconSize = 18.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = "Thống kê",
                    color = TextPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
                val genLabel = usageResp?.generatedAt?.takeIf { it.isNotEmpty() }?.let {
                    "Cập nhật: ${formatTimeShort(it)} · Bộ đệm 60s"
                } ?: "Chỉ đọc tệp log cục bộ · Không gửi thông tin xác thực"
                Text(
                    text = genLabel,
                    color = TextSecondary,
                    fontSize = 11.5.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            // Bộ chọn khoảng thời gian: Hôm nay | 7 ngày | 30 ngày
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                listOf(
                    "today" to "Hôm nay",
                    "7d" to "7 ngày",
                    "30d" to "30 ngày",
                ).forEach { (id, label) ->
                    val active = selectedRange == id
                    Box(
                        modifier = Modifier
                            .height(36.dp)
                            .surfaceCard(
                                radius = 9.dp,
                                bg = if (active) ClaudeAmber.copy(alpha = 0.16f) else CardSurface,
                                borderColor = if (active) ClaudeAmber.copy(alpha = 0.55f) else Hairline,
                            )
                            .clickable { selectedRange = id }
                            .padding(horizontal = 11.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label,
                            color = if (active) ClaudeAmber else TextSecondary,
                            fontSize = 12.sp,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        )
                    }
                }
            }

            Spacer(Modifier.width(8.dp))

            // Đo hạn mức Claude: chạy 1 lượt Haiku rất ngắn để Claude Code tự báo % gói (5 giờ / 7 ngày).
            Row(
                modifier = Modifier
                    .height(36.dp)
                    .surfaceCard(radius = 9.dp, bg = CardSurface)
                    .clickable(enabled = !loading && !probingClaude) {
                        probingClaude = true
                        scope.launch {
                            val r = withContext(Dispatchers.IO) { DaemonApi.refreshClaudeLimits(daemonUrl, daemonToken) }
                            probingClaude = false
                            r.onFailure { errorNotice = "Không đo được hạn mức Claude: ${it.message}" }
                            loadUsageData(selectedRange)
                        }
                    }
                    .padding(horizontal = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (probingClaude) SpinningRing(color = ClaudeAmber, size = 13.dp, stroke = 1.8.dp)
                else LineIcon(Ic.REFRESH, ClaudeAmber, size = 14.dp)
                Spacer(Modifier.width(5.dp))
                Text(text = "Đo hạn mức Claude", color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }

            Spacer(Modifier.width(6.dp))

            // Nút Làm mới
            Row(
                modifier = Modifier
                    .height(36.dp)
                    .surfaceCard(radius = 9.dp, bg = CardSurface)
                    .clickable(enabled = !loading) { loadUsageData(selectedRange) }
                    .padding(horizontal = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (loading) {
                    SpinningRing(color = ClaudeAmber, size = 13.dp, stroke = 1.8.dp)
                } else {
                    LineIcon(Ic.REFRESH, ClaudeAmber, size = 14.dp)
                }
                Spacer(Modifier.width(5.dp))
                Text(
                    text = "Làm mới",
                    color = TextPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            Spacer(Modifier.width(6.dp))
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .surfaceCard(radius = 9.dp, bg = CardSurface)
                    .clickable(onClick = onOpenCommandPalette),
                contentAlignment = Alignment.Center,
            ) {
                LineIcon(Ic.SEARCH, TextSecondary, size = 15.dp)
            }
        }
        HDivider()

        Row(Modifier.weight(1f).fillMaxWidth()) {
            AnimatedVisibility(
                visible = !sidePanelCollapsed,
                enter = expandHorizontally(animationSpec = tween(180)) + fadeIn(animationSpec = tween(180)),
                exit = shrinkHorizontally(animationSpec = tween(180)) + fadeOut(animationSpec = tween(180)),
            ) {
                Row(Modifier.fillMaxHeight()) {
                    Column(
                        modifier = Modifier
                            .width(230.dp)
                            .fillMaxHeight()
                            .background(PanelBg)
                            .verticalScroll(rememberScrollState())
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "MỤC THỐNG KÊ",
                            color = TextMuted,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.7.sp,
                        )
                        val realTurns = sessionTurns.filter { it.numTurns > 0 || it.inputTokens > 0 || it.outputTokens > 0 }
                        val knownSessionCosts = realTurns.mapNotNull { it.costUsd }
                        val sessionCostSummary = if (knownSessionCosts.isEmpty()) "—" else String.format(Locale.US, "$%.2f", knownSessionCosts.sum())
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .surfaceCard(radius = 9.dp, bg = CardSurface)
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text("1. Phiên đang mở", color = TextPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                            Text(
                                text = "${realTurns.size} lượt · Chi phí: $sessionCostSummary",
                                color = TextSecondary,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                            )
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .surfaceCard(radius = 9.dp, bg = CardSurface)
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text("2. Hạn mức theo Agent", color = TextPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                            agentCards.forEach { c ->
                                val vis = agentVisualFor(c.id)
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        StatusDot(vis.tint, size = 7.dp)
                                        Spacer(Modifier.width(6.dp))
                                        Text(c.name.ifEmpty { vis.displayName }, color = TextSecondary, fontSize = 11.5.sp, maxLines = 1)
                                    }
                                    Text(
                                        text = c.costUsd?.let { String.format(Locale.US, "$%.2f", it) } ?: "—",
                                        color = TextPrimary,
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace,
                                    )
                                }
                            }
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .surfaceCard(radius = 9.dp, bg = CardSurface)
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text("3. Hệ thống & Cổng", color = TextPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                            Text(
                                text = "${ports.size} cổng TCP đang mở",
                                color = TextSecondary,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                            )
                        }
                    }
                    VDivider()
                }
            }

            BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) {
                val twoColumnGrid = maxWidth >= 780.dp

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    if (errorNotice != null) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .surfaceCard(
                                    radius = 11.dp,
                                    bg = DangerRed.copy(alpha = 0.12f),
                                    borderColor = DangerRed.copy(alpha = 0.45f),
                                )
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            LineIcon(Ic.SHIELD_ALERT, DangerRed, size = 16.dp)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = errorNotice.orEmpty(),
                                color = DangerRed,
                                fontSize = 12.5.sp,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = "Đóng",
                                color = TextSecondary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.clickable { errorNotice = null },
                            )
                        }
                    }

                    SessionStatsPanel(
                        title = sessionTitle,
                        agentId = sessionAgent,
                        turns = sessionTurns,
                        autoCompactThresholdPercent = sessionAutoCompactThresholdPercent,
                    )

                // ───────────────────────────── 2. THẺ MỨC DÙNG TỪNG AGENT ─────────────────────────────
                Text(
                    text = "2. HẠN MỨC GÓI & TOKEN THEO AGENT",
                    color = TextMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.6.sp,
                )

                if (twoColumnGrid) {
                    val rows = agentCards.chunked(2)
                    rows.forEach { pair ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            pair.forEach { card ->
                                AgentUsageCard(
                                    card = card,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            if (pair.size == 1) {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                } else {
                    agentCards.forEach { card ->
                        AgentUsageCard(
                            card = card,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }

                // ───────────────────────────── 2. BẢNG MINI HỆ THỐNG (CPU, RAM, BỘ NHỚ, PIN) ─────────────────────────────
                Text(
                    text = "3. HỆ THỐNG",
                    color = TextMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.6.sp,
                )

                if (mergedSystem != null) {
                    SystemMiniPanelCard(stats = mergedSystem)
                }

                // ───────────────────────────── 3. CỔNG TCP ĐANG LẮNG NGHE (PORT PREVIEW) ─────────────────────────────
                Text(
                    text = "4. CỔNG ĐANG MỞ (DEV SERVER)",
                    color = TextMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.6.sp,
                )

                PortPreviewPanelCard(
                    ports = ports,
                    customPortInput = customPortInput,
                    onCustomPortChange = { customPortInput = it.filter { ch -> ch.isDigit() }.take(5) },
                    onPreviewPortInApp = { port -> onOpenPreview(port, "/") },
                    onOpenPort = { port -> openLocalPortInBrowser(port) },
                )
            }
        }
        }
    }
}

@Composable
private fun AgentUsageCard(
    card: AgentUsageCardData,
    modifier: Modifier = Modifier,
) {
    val vis = when (card.id.lowercase()) {
        "turbo-android", "turbo" -> AgentVisual(
            id = "turbo-android",
            displayName = "Turbo Android (Phiên nội bộ)",
            shortBadge = "Turbo",
            tint = Color(0xFFA78BFA),
            loginCommand = null,
        )
        else -> agentVisualFor(card.id)
    }

    Column(
        modifier = modifier
            .surfaceCard(
                radius = CardRadius,
                bg = CardSurface,
                borderColor = vis.tint.copy(alpha = 0.35f),
            )
            .padding(16.dp),
    ) {
        // Header: Agent dot + Name + Cost badge
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StatusDot(vis.tint, size = 9.dp)
            Spacer(Modifier.width(8.dp))
            Text(
                text = card.name.ifEmpty { vis.displayName },
                color = TextPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )

            if (card.tokens.turns > 0) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(CodeSurface)
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = "${card.tokens.turns} lượt",
                        color = TextSecondary,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                    )
                }
                Spacer(Modifier.width(6.dp))
            }

            val costStr = when {
                card.costUsd == null -> "—"
                card.costUsd == 0.0 && card.id.equals("opencode", ignoreCase = true) -> "$0.00 (Free)"
                else -> String.format(Locale.US, "$%.4f", card.costUsd)
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(if (card.costUsd != null) vis.tint.copy(alpha = 0.16f) else CodeSurface)
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            ) {
                Text(
                    text = costStr,
                    color = if (card.costUsd != null) vis.tint else TextMuted,
                    fontSize = 11.5.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
            }
        }

        Spacer(Modifier.height(12.dp))

        // Thanh hạn mức (Limit bars)
        if (card.limits.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                card.limits.forEach { lim ->
                    val pct = lim.usedPercent.coerceIn(0.0, 100.0)
                    val barColor = when {
                        pct >= 90.0 -> DangerRed
                        pct >= 70.0 -> StatusAmber
                        else -> StatusGreen
                    }
                    val resetDesc = formatResetTimeAndCountdown(lim.resetsAt)

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .surfaceCard(radius = 10.dp, bg = CodeSurface)
                            .padding(horizontal = 11.dp, vertical = 8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = lim.label,
                                color = TextSecondary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = String.format(Locale.US, "%.1f%% đã dùng", pct),
                                color = barColor,
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                style = TextStyle(fontFeatureSettings = "tnum"),
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(7.dp)
                                .clip(CircleShape)
                                .background(PanelBg),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .fillMaxWidth((pct / 100.0).toFloat().coerceIn(0.02f, 1f))
                                    .clip(CircleShape)
                                    .background(barColor),
                            )
                        }
                        if (resetDesc.isNotEmpty()) {
                            Spacer(Modifier.height(5.dp))
                            Text(
                                text = resetDesc,
                                color = TextMuted,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                style = TextStyle(fontFeatureSettings = "tnum"),
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
        }

        // Ghi chú (vd: Gói Max của Claude hoặc chưa có dữ liệu)
        if (card.note.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .surfaceCard(
                        radius = 9.dp,
                        bg = ElevatedSurface,
                        borderColor = Hairline,
                    )
                    .padding(horizontal = 11.dp, vertical = 8.dp),
            ) {
                Text(
                    text = card.note,
                    color = TextSecondary,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                )
            }
            Spacer(Modifier.height(10.dp))
        }

        // Tổng số Token (Input / Output / Cache)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TokenMetricTile(
                label = "Đầu vào (In)",
                value = formatTokenCount(card.tokens.input),
                rawValue = card.tokens.input,
                tint = vis.tint,
                modifier = Modifier.weight(1f),
            )
            TokenMetricTile(
                label = "Đầu ra (Out)",
                value = formatTokenCount(card.tokens.output),
                rawValue = card.tokens.output,
                tint = StatusGreen,
                modifier = Modifier.weight(1f),
            )
            TokenMetricTile(
                label = "Bộ đệm (Cache)",
                value = formatTokenCount(card.tokens.cache),
                rawValue = card.tokens.cache,
                tint = GeminiBlue,
                modifier = Modifier.weight(1f),
            )
        }

        // Biểu đồ cột 7 ngày (7-day bar chart)
        if (card.byDay.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            SevenDayBarChart(
                days = card.byDay.takeLast(7),
                barTint = vis.tint,
            )
        }

        Spacer(Modifier.height(10.dp))
        HDivider()
        Spacer(Modifier.height(7.dp))

        // Dòng nguồn dữ liệu (Source line) bằng chữ nhỏ theo đúng SPEC_V3
        Text(
            text = "Nguồn: ${card.source.ifEmpty { "chưa xác định" }}",
            color = TextMuted,
            fontSize = 10.5.sp,
            fontFamily = FontFamily.Monospace,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun TokenMetricTile(
    label: String,
    value: String,
    rawValue: Long,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .surfaceCard(radius = 9.dp, bg = CodeSurface)
            .padding(horizontal = 9.dp, vertical = 7.dp),
    ) {
        Text(
            text = label,
            color = TextMuted,
            fontSize = 10.5.sp,
            maxLines = 1,
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text = value,
            color = if (rawValue > 0L) tint else TextSecondary,
            fontSize = 14.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            style = TextStyle(fontFeatureSettings = "tnum"),
            maxLines = 1,
        )
    }
}

@Composable
private fun SevenDayBarChart(
    days: List<UsageDayPoint>,
    barTint: Color,
) {
    val maxTokens = remember(days) {
        (days.maxOfOrNull { it.total } ?: 0L).coerceAtLeast(1L)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .surfaceCard(radius = 10.dp, bg = CodeSurface)
            .padding(horizontal = 10.dp, vertical = 9.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "BIỂU ĐỒ TOKEN 7 NGÀY GẦN NHẤT",
                color = TextMuted,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.5.sp,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "Đỉnh: ${formatTokenCount(days.maxOfOrNull { it.total } ?: 0L)}",
                color = TextSecondary,
                fontSize = 10.5.sp,
                fontFamily = FontFamily.Monospace,
                style = TextStyle(fontFeatureSettings = "tnum"),
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(74.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            days.forEach { pt ->
                val ratio = (pt.total.toFloat() / maxTokens.toFloat()).coerceIn(0f, 1f)
                val barHeightDp = if (pt.total > 0L) (8f + ratio * 38f).dp else 3.dp
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Bottom,
                ) {
                    Text(
                        text = if (pt.total > 0L) formatTokenCount(pt.total) else "0",
                        color = if (pt.total > 0L) TextSecondary else TextMuted,
                        fontSize = 9.5.sp,
                        fontFamily = FontFamily.Monospace,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                        maxLines = 1,
                    )
                    Spacer(Modifier.height(3.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.72f)
                            .height(barHeightDp)
                            .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))
                            .background(if (pt.total > 0L) barTint else Hairline),
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = pt.label,
                        color = TextMuted,
                        fontSize = 9.5.sp,
                        fontFamily = FontFamily.Monospace,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun SystemMiniPanelCard(stats: SystemMiniStats) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .surfaceCard(radius = CardRadius, bg = CardSurface)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconTile(Ic.CPU, ClaudeAmber, boxSize = 34.dp, radius = 9.dp, iconSize = 17.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = "Tài nguyên Thiết bị & Chroot",
                    color = TextPrimary,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "Nguồn: ${stats.source}",
                    color = TextMuted,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                )
            }
            if (stats.uptimeSeconds > 0L) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(7.dp))
                        .background(CodeSurface)
                        .padding(horizontal = 9.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = "Uptime: ${formatUptimeVietnamese(stats.uptimeSeconds)}",
                        color = StatusGreen,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                    )
                }
            }
        }

        // Hàng 1: CPU & Pin + Nhiệt độ
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // CPU Tile
            Column(
                modifier = Modifier
                    .weight(1f)
                    .surfaceCard(radius = 10.dp, bg = CodeSurface)
                    .padding(12.dp),
            ) {
                Text(
                    text = "CPU${if (stats.cpuCores > 0) " (${stats.cpuCores} nhân)" else ""}",
                    color = TextMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(4.dp))
                val cpuLabel = when {
                    stats.cpuPercent != null -> String.format(Locale.US, "%.1f%%", stats.cpuPercent)
                    stats.loadAvg.isNotEmpty() -> "Load ${stats.loadAvg}"
                    else -> "${stats.cpuCores.coerceAtLeast(1)} nhân hoạt động"
                }
                Text(
                    text = cpuLabel,
                    color = ClaudeAmber,
                    fontSize = 16.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
                if (stats.loadAvg.isNotEmpty() && stats.cpuPercent != null) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "Load avg: ${stats.loadAvg}",
                        color = TextSecondary,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            }

            // Battery & Temperature Tile
            Column(
                modifier = Modifier
                    .weight(1f)
                    .surfaceCard(radius = 10.dp, bg = CodeSurface)
                    .padding(12.dp),
            ) {
                Text(
                    text = "PIN & NHIỆT ĐỘ",
                    color = TextMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(4.dp))
                val batStr = stats.batteryPercent?.let { "$it%" } ?: "—"
                val chargeStr = if (stats.batteryCharging) " (Đang sạc)" else ""
                val tempStr = stats.temperatureC?.let { String.format(Locale.US, " · %.1f°C", it) }.orEmpty()
                Text(
                    text = "$batStr$chargeStr$tempStr",
                    color = StatusGreen,
                    fontSize = 16.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
            }
        }

        // Hàng 2: Thanh RAM, /data, /sdcard
        if (stats.ramTotalBytes > 0L) {
            val ramPct = (stats.ramUsedBytes.toDouble() / stats.ramTotalBytes.toDouble() * 100.0).coerceIn(0.0, 100.0)
            SystemStorageBarRow(
                label = "RAM hệ thống",
                detail = "${formatByteSize(stats.ramUsedBytes)} / ${formatByteSize(stats.ramTotalBytes)}",
                usedPercent = ramPct,
            )
        }
        if (stats.dataStorage != null) {
            val d = stats.dataStorage
            SystemStorageBarRow(
                label = "Bộ nhớ /data",
                detail = "${formatByteSize(d.usedBytes)} / ${formatByteSize(d.totalBytes)}",
                usedPercent = d.usedPercent,
            )
        }
        if (stats.sdcardStorage != null) {
            val s = stats.sdcardStorage
            SystemStorageBarRow(
                label = "Bộ nhớ /sdcard",
                detail = "${formatByteSize(s.usedBytes)} / ${formatByteSize(s.totalBytes)}",
                usedPercent = s.usedPercent,
            )
        }
    }
}

@Composable
private fun SystemStorageBarRow(
    label: String,
    detail: String,
    usedPercent: Double,
) {
    val pct = usedPercent.coerceIn(0.0, 100.0)
    val barColor = when {
        pct >= 90.0 -> DangerRed
        pct >= 75.0 -> StatusAmber
        else -> GeminiBlue
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .surfaceCard(radius = 10.dp, bg = CodeSurface)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                color = TextSecondary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "$detail (${String.format(Locale.US, "%.0f%%", pct)})",
                color = TextPrimary,
                fontSize = 11.5.sp,
                fontFamily = FontFamily.Monospace,
                style = TextStyle(fontFeatureSettings = "tnum"),
            )
        }
        Spacer(Modifier.height(5.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(CircleShape)
                .background(PanelBg),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth((pct / 100.0).toFloat().coerceIn(0.02f, 1f))
                    .clip(CircleShape)
                    .background(barColor),
            )
        }
    }
}

@Composable
private fun PortPreviewPanelCard(
    ports: List<ListeningPortItem>,
    customPortInput: String,
    onCustomPortChange: (String) -> Unit,
    onPreviewPortInApp: (Int) -> Unit,
    onOpenPort: (Int) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .surfaceCard(radius = CardRadius, bg = CardSurface)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconTile(Ic.GLOBE, CodexGreen, boxSize = 34.dp, radius = 9.dp, iconSize = 17.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = "Xem trước Cổng Cục bộ (Port Preview · /api/preview/:port/*)",
                    color = TextPrimary,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "Danh sách cổng TCP đang lắng nghe bởi user thanh (ss -ltnp) — chạm Xem trước để mở ngay trong ứng dụng",
                    color = TextMuted,
                    fontSize = 11.5.sp,
                )
            }
        }

        if (ports.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .surfaceCard(radius = 10.dp, bg = CodeSurface)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                Text(
                    text = "Hiện không có cổng TCP nào của user thanh đang mở (hoặc bạn có thể nhập số cổng bên dưới để mở trong Xem trước Web).",
                    color = TextSecondary,
                    fontSize = 12.sp,
                )
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                ports.forEach { item ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .surfaceCard(radius = 10.dp, bg = CodeSurface)
                            .clickable { onPreviewPortInApp(item.port) }
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(CodexGreen.copy(alpha = 0.16f))
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                        ) {
                            Text(
                                text = ":${item.port}",
                                color = CodexGreen,
                                fontSize = 13.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                style = TextStyle(fontFeatureSettings = "tnum"),
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = "http://127.0.0.1:${item.port}",
                                color = TextPrimary,
                                fontSize = 12.5.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.SemiBold,
                            )
                            val procDetail = buildString {
                                if (item.process.isNotEmpty()) append(item.process)
                                if (item.pid > 0) append(" (PID ${item.pid})")
                                if (item.address.isNotEmpty() && item.address != "127.0.0.1") append(" · ${item.address}")
                            }
                            if (procDetail.isNotEmpty()) {
                                Text(
                                    text = procDetail,
                                    color = TextMuted,
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                )
                            }
                        }
                        Row(
                            modifier = Modifier
                                .height(32.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(ClaudeAmber)
                                .clickable { onPreviewPortInApp(item.port) }
                                .padding(horizontal = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            LineIcon(Ic.EYE, Color(0xFF0B0C0E), size = 13.dp, stroke = 2.1.dp)
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = "Xem trước",
                                color = Color(0xFF0B0C0E),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        Spacer(Modifier.width(6.dp))
                        Row(
                            modifier = Modifier
                                .height(32.dp)
                                .surfaceCard(radius = 8.dp, bg = CardSurface)
                                .clickable { onOpenPort(item.port) }
                                .padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            LineIcon(Ic.EXTERNAL_LINK, TextSecondary, size = 13.dp)
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = "Trình duyệt",
                                color = TextSecondary,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        }

        // Ô mở nhanh cổng tuỳ chọn
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(38.dp)
                    .surfaceCard(radius = 9.dp, bg = CodeSurface)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "http://127.0.0.1:",
                    color = TextMuted,
                    fontSize = 12.5.sp,
                    fontFamily = FontFamily.Monospace,
                )
                BasicTextField(
                    value = customPortInput,
                    onValueChange = onCustomPortChange,
                    singleLine = true,
                    textStyle = TextStyle(
                        color = TextPrimary,
                        fontSize = 13.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                    ),
                    cursorBrush = SolidColor(ClaudeAmber),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        imeAction = ImeAction.Go,
                    ),
                    keyboardActions = KeyboardActions(
                        onGo = {
                            customPortInput.toIntOrNull()?.let(onPreviewPortInApp)
                        },
                    ),
                    modifier = Modifier.weight(1f),
                )
            }
            val parsedCustomPort = customPortInput.toIntOrNull()
            val canOpenCustom = parsedCustomPort != null && parsedCustomPort in 1..65535
            Row(
                modifier = Modifier
                    .height(38.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(if (canOpenCustom) ClaudeAmber else CardSurface)
                    .clickable(enabled = canOpenCustom) {
                        parsedCustomPort?.let(onPreviewPortInApp)
                    }
                    .padding(horizontal = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LineIcon(Ic.EYE, if (canOpenCustom) Color(0xFF0B0C0E) else TextMuted, size = 14.dp)
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "Xem trước",
                    color = if (canOpenCustom) Color(0xFF0B0C0E) else TextMuted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            Row(
                modifier = Modifier
                    .height(38.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(if (canOpenCustom) ElevatedSurface else CardSurface)
                    .border(1.dp, if (canOpenCustom) ClaudeAmber.copy(alpha = 0.5f) else Hairline, RoundedCornerShape(9.dp))
                    .clickable(enabled = canOpenCustom) {
                        parsedCustomPort?.let(onOpenPort)
                    }
                    .padding(horizontal = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LineIcon(Ic.EXTERNAL_LINK, if (canOpenCustom) ClaudeAmber else TextMuted, size = 13.dp)
                Spacer(Modifier.width(5.dp))
                Text(
                    text = "Trình duyệt",
                    color = if (canOpenCustom) ClaudeAmber else TextMuted,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

// ───────────────────────────── Helpers định dạng thời gian, token & hệ thống ─────────────────────────────

fun formatTokenCount(tokens: Long): String {
    if (tokens <= 0L) return "0"
    return when {
        tokens < 1_000L -> tokens.toString()
        tokens < 1_000_000L -> String.format(Locale.US, "%.1fK", tokens / 1_000.0)
        else -> String.format(Locale.US, "%.2fM", tokens / 1_000_000.0)
    }
}

fun formatTimeShort(raw: String): String {
    val ms = parseIsoMillis(raw) ?: return raw
    return SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(ms))
}

fun formatResetTimeAndCountdown(rawResetsAt: String): String {
    val clean = rawResetsAt.trim()
    if (clean.isEmpty()) return ""
    val targetMs = clean.toLongOrNull()?.let { num ->
        if (num < 10_000_000_000L) num * 1000L else num
    } ?: parseIsoMillis(clean) ?: return "Đặt lại: $clean"

    val localClock = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(targetMs))
    val diffSec = ((targetMs - System.currentTimeMillis()) / 1000L)
    if (diffSec <= 0L) {
        return "Đặt lại lúc $localClock (đã đến hạn đặt lại)"
    }
    val hours = diffSec / 3600L
    val mins = (diffSec % 3600L) / 60L
    val days = hours / 24L
    val remHours = hours % 24L
    val countdown = when {
        days > 0L -> "còn $days ngày $remHours giờ"
        hours > 0L -> "còn $hours giờ $mins phút"
        else -> "còn ${mins.coerceAtLeast(1L)} phút"
    }
    return "Đặt lại lúc $localClock · $countdown"
}

fun formatUptimeVietnamese(seconds: Long): String {
    if (seconds <= 0L) return "0 phút"
    val days = seconds / 86400L
    val hours = (seconds % 86400L) / 3600L
    val mins = (seconds % 3600L) / 60L
    return when {
        days > 0L -> "${days}d ${hours}h ${mins}m"
        hours > 0L -> "${hours}h ${mins}m"
        else -> "${mins}m"
    }
}

private fun readLocalAndroidSystemStats(context: Context): SystemMiniStats {
    var ramUsed = 0L
    var ramTotal = 0L
    try {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        if (am != null) {
            val memInfo = ActivityManager.MemoryInfo()
            am.getMemoryInfo(memInfo)
            ramTotal = memInfo.totalMem
            ramUsed = (memInfo.totalMem - memInfo.availMem).coerceAtLeast(0L)
        }
    } catch (_: Exception) {
    }

    fun readMount(path: String, label: String): StorageMountStat? {
        return try {
            val stat = StatFs(path)
            val total = stat.totalBytes
            val avail = stat.availableBytes
            val used = (total - avail).coerceAtLeast(0L)
            val pct = if (total > 0L) (used.toDouble() / total.toDouble()) * 100.0 else 0.0
            StorageMountStat(mount = label, usedBytes = used, totalBytes = total, usedPercent = pct)
        } catch (_: Exception) {
            null
        }
    }

    val dataMount = readMount(Environment.getDataDirectory().absolutePath, "/data")
    val sdMount = readMount(Environment.getExternalStorageDirectory().absolutePath, "/sdcard")

    var batPct: Int? = null
    var batCharging = false
    var tempC: Double? = null
    try {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        if (intent != null) {
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            if (level >= 0 && scale > 0) {
                batPct = (level * 100) / scale
            }
            val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            batCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL
            val rawTemp = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1)
            if (rawTemp > 0) {
                tempC = rawTemp / 10.0
            }
        }
    } catch (_: Exception) {
    }

    val uptimeSec = SystemClock.elapsedRealtime() / 1000L
    val cores = Runtime.getRuntime().availableProcessors()

    return SystemMiniStats(
        cpuPercent = null,
        cpuCores = cores,
        loadAvg = "",
        ramUsedBytes = ramUsed,
        ramTotalBytes = ramTotal,
        dataStorage = dataMount,
        sdcardStorage = sdMount,
        batteryPercent = batPct,
        batteryCharging = batCharging,
        temperatureC = tempC,
        uptimeSeconds = uptimeSec,
        source = "/proc & Android BatteryManager / StatFs",
    )
}

private fun mergeSystemStats(daemonStats: SystemMiniStats?, localStats: SystemMiniStats?): SystemMiniStats? {
    if (daemonStats == null) return localStats
    if (localStats == null) return daemonStats
    return SystemMiniStats(
        cpuPercent = daemonStats.cpuPercent ?: localStats.cpuPercent,
        cpuCores = if (daemonStats.cpuCores > 0) daemonStats.cpuCores else localStats.cpuCores,
        loadAvg = daemonStats.loadAvg.ifEmpty { localStats.loadAvg },
        ramUsedBytes = if (daemonStats.ramTotalBytes > 0L) daemonStats.ramUsedBytes else localStats.ramUsedBytes,
        ramTotalBytes = if (daemonStats.ramTotalBytes > 0L) daemonStats.ramTotalBytes else localStats.ramTotalBytes,
        dataStorage = daemonStats.dataStorage ?: localStats.dataStorage,
        sdcardStorage = daemonStats.sdcardStorage ?: localStats.sdcardStorage,
        batteryPercent = daemonStats.batteryPercent ?: localStats.batteryPercent,
        batteryCharging = daemonStats.batteryCharging || localStats.batteryCharging,
        temperatureC = daemonStats.temperatureC ?: localStats.temperatureC,
        uptimeSeconds = if (daemonStats.uptimeSeconds > 0L) daemonStats.uptimeSeconds else localStats.uptimeSeconds,
        source = daemonStats.source,
    )
}

private fun defaultFallbackUsageCards(): List<AgentUsageCardData> {
    return listOf(
        AgentUsageCardData(
            id = "codex",
            name = "Codex",
            source = "~/.codex/sessions/**/rollout-*.jsonl (token_count.rate_limits)",
            limits = emptyList(),
            tokens = UsageTokenTotals(),
            costUsd = null,
            byDay = emptyList(),
            note = "Chưa có dữ liệu phiên Codex cục bộ hoặc đang nạp từ daemon.",
        ),
        AgentUsageCardData(
            id = "claude",
            name = "Claude Code",
            source = "~/.claude/projects/**/*.jsonl",
            limits = emptyList(),
            tokens = UsageTokenTotals(),
            costUsd = null,
            byDay = emptyList(),
            note = "Gói Max: giới hạn không đọc được từ máy, xem trên claude.ai",
        ),
        AgentUsageCardData(
            id = "agy",
            name = "Antigravity (agy)",
            source = "turbo-android session JSONL",
            limits = emptyList(),
            tokens = UsageTokenTotals(),
            costUsd = null,
            byDay = emptyList(),
            note = "Token từ lịch sử phiên Turbo Android; không có % hạn mức gói",
        ),
        AgentUsageCardData(
            id = "opencode",
            name = "OpenCode",
            source = "opencode stats / ~/.local/share/opencode",
            limits = emptyList(),
            tokens = UsageTokenTotals(),
            costUsd = 0.0,
            byDay = emptyList(),
            note = "Model miễn phí hiển thị $0.00",
        ),
        AgentUsageCardData(
            id = "turbo-android",
            name = "Turbo Android (Phiên nội bộ)",
            source = "/var/lib/turbo-android/sessions/*.jsonl",
            limits = emptyList(),
            tokens = UsageTokenTotals(),
            costUsd = 0.0,
            byDay = emptyList(),
            note = "Tổng hợp số lượt, token và chi phí từ các phiên chạy trên thiết bị.",
        ),
    )
}

// ───────────────────────────── 1. PHIÊN ĐANG MỞ ─────────────────────────────

private fun fmtDuration(ms: Long): String {
    val sec = ms / 1000.0
    return when {
        sec < 60 -> String.format("%.1f s", sec)
        sec < 3600 -> "${(sec / 60).toInt()} ph ${(sec % 60).toInt()} s"
        else -> "${(sec / 3600).toInt()} giờ ${((sec % 3600) / 60).toInt()} ph"
    }
}

private fun fmtTokens(n: Long): String = when {
    n >= 1_000_000 -> String.format("%.2fM", n / 1_000_000.0)
    n >= 1_000 -> String.format("%.1fk", n / 1_000.0)
    else -> n.toString()
}

@Composable
private fun SessionStatsPanel(
    title: String,
    agentId: String,
    turns: List<TimelineItem.TurnResult>,
    autoCompactThresholdPercent: Int? = 75,
) {
    // Bỏ các "lượt" rỗng (0 bước, 0 token) mà CLI báo khi mở lại phiên.
    val real = turns.filter { it.numTurns > 0 || it.inputTokens > 0 || it.outputTokens > 0 }
    Text(
        text = "1. PHIÊN ĐANG MỞ" + if (title.isNotBlank()) " · ${title.uppercase()}" else "",
        color = TextMuted,
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.6.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .surfaceCard(radius = CardRadius, bg = CardSurface)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (real.isEmpty()) {
            Text(
                text = if (title.isBlank()) "Chưa mở phiên nào. Mở một phiên ở tab Chat để xem thống kê từng lượt."
                else "Phiên này chưa có lượt nào hoàn tất từ khi mở app.",
                color = TextSecondary,
                fontSize = 13.sp,
            )
            return@Column
        }
        val last = real.last()
        val totalMs = real.sumOf { it.durationMs }
        val steps = real.sumOf { it.numTurns }
        val tin = real.sumOf { it.inputTokens.toLong() }
        val tout = real.sumOf { it.outputTokens.toLong() }
        val knownCosts = real.mapNotNull { it.costUsd }
        val costText = if (knownCosts.isEmpty()) {
            "—"
        } else {
            val totalCost = knownCosts.sum()
            if (totalCost > 0.0 && totalCost < 0.01) String.format(Locale.US, "$%.4f", totalCost)
            else String.format(Locale.US, "$%.2f", totalCost)
        }
        val tiles = listOf(
            "Số lượt" to real.size.toString(),
            "Tổng thời gian" to fmtDuration(totalMs),
            "Số bước" to steps.toString(),
            "Token vào → ra" to "${fmtTokens(tin)} → ${fmtTokens(tout)}",
            "Chi phí quy đổi" to costText,
            "Ngữ cảnh hiện tại" to if (last.contextWindow > 0) "${fmtTokens(last.contextTokens)}/${fmtTokens(last.contextWindow)} (${last.contextTokens * 100 / last.contextWindow}%)" else "—",
        )
        tiles.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                row.forEach { (label, value) ->
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .surfaceCard(radius = 10.dp, bg = CodeSurface)
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        Text(label, color = TextMuted, fontSize = 11.sp)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            value,
                            color = TextPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        if (last.contextWindow > 0) {
            val frac = (last.contextTokens.toFloat() / last.contextWindow).coerceIn(0f, 1f)
            val thresholdPct = autoCompactThresholdPercent?.takeIf { it in 50..95 }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                BoxWithConstraints(
                    modifier = Modifier.fillMaxWidth().height(12.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    val barWidth = maxWidth
                    Box(
                        Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(Hairline),
                    ) {
                        Box(
                            Modifier.fillMaxWidth(frac).height(6.dp).clip(RoundedCornerShape(3.dp))
                                .background(if (frac > 0.8f) DangerRed else if (frac > 0.5f) StatusAmber else ClaudeAmber),
                        )
                    }
                    if (thresholdPct != null) {
                        val tickOffset = (barWidth * (thresholdPct / 100f) - 1.dp).coerceAtLeast(0.dp)
                        Box(
                            Modifier
                                .padding(start = tickOffset)
                                .width(2.dp)
                                .height(12.dp)
                                .clip(RoundedCornerShape(1.dp))
                                .background(TextPrimary),
                        )
                    }
                }
                if (thresholdPct != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "Đã dùng ${(frac * 100).toInt()}% ngữ cảnh",
                            color = TextMuted,
                            fontSize = 10.5.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                        Text(
                            text = "Mốc tự thu gọn: $thresholdPct%",
                            color = ClaudeAmber,
                            fontSize = 10.5.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
        Text("Các lượt gần nhất", color = TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        val header = listOf("Lúc", "Thời gian", "Bước", "Token vào → ra", "Chi phí", "Ngữ cảnh")
        Row(Modifier.fillMaxWidth()) {
            header.forEach { Text(it, color = TextMuted, fontSize = 11.sp, modifier = Modifier.weight(1f)) }
        }
        real.takeLast(12).reversed().forEach { t ->
            val at = runCatching {
                java.time.Instant.parse(t.ts).atZone(java.time.ZoneId.systemDefault()).toLocalTime().toString().take(5)
            }.getOrElse { t.ts.substringAfter('T').take(5).ifEmpty { "—" } }
            val turnCostStr = t.costUsd?.let { String.format(Locale.US, "$%.3f", it) } ?: "—"
            val cells = listOf(
                at,
                fmtDuration(t.durationMs),
                t.numTurns.toString(),
                "${fmtTokens(t.inputTokens.toLong())} → ${fmtTokens(t.outputTokens.toLong())}",
                turnCostStr,
                if (t.contextWindow > 0) "${fmtTokens(t.contextTokens)} (${t.contextTokens * 100 / t.contextWindow}%)" else "—",
            )
            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                cells.forEach {
                    Text(
                        it,
                        color = TextPrimary,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                    )
                }
            }
        }
        Text(
            text = "Chi phí là giá API quy đổi do CLI báo; dùng gói thuê bao thì không bị tính thêm tiền.",
            color = TextMuted,
            fontSize = 10.5.sp,
        )
    }
}
