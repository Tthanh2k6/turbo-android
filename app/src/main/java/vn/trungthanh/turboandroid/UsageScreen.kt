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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** Kiểu chữ cho số: chữ số đều bề ngang để các cột số thẳng hàng. */
private val UsageTnum = AppTextStyle.copy(fontFeatureSettings = "tnum")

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
    var loading by remember { mutableStateOf(true) }
    // Lỗi tải dữ liệu (có "Thử lại"); tách khỏi lỗi thao tác (mở trình duyệt).
    var loadError by remember { mutableStateOf<String?>(null) }
    var actionError by remember { mutableStateOf<String?>(null) }
    var lastLoadedAtMs by remember { mutableStateOf<Long?>(null) }
    var customPortInput by rememberSaveable { mutableStateOf("5173") }

    var probingClaude by remember { mutableStateOf(false) }
    var probeError by remember { mutableStateOf<String?>(null) }
    var showSystemSource by rememberSaveable { mutableStateOf(false) }

    val scrollState = rememberScrollState()
    // Vị trí đầu mỗi phần trong cột cuộn, để bảng "Mục" bên trái nhảy tới đúng phần.
    val sectionOffsets = remember { mutableStateMapOf<String, Int>() }

    fun scrollToSection(key: String) {
        val y = sectionOffsets[key] ?: return
        scope.launch { scrollState.animateScrollTo(y) }
    }

    fun loadUsageData(range: String = selectedRange) {
        loading = true
        loadError = null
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
                lastLoadedAtMs = System.currentTimeMillis()
            }.onFailure { err ->
                loadError = err.message ?: "lỗi kết nối"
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
            actionError = "Không mở được trình duyệt cho cổng $port"
        }
    }

    // Đo hạn mức Claude: chạy 1 lượt Haiku rất ngắn để Claude Code tự báo % gói (5 giờ / 7 ngày).
    fun probeClaudeLimits() {
        if (loading || probingClaude) return
        probingClaude = true
        probeError = null
        scope.launch {
            val r = withContext(Dispatchers.IO) { DaemonApi.refreshClaudeLimits(daemonUrl, daemonToken) }
            probingClaude = false
            r.onFailure { probeError = "Không đo được hạn mức: ${it.message ?: "lỗi kết nối"}" }
            loadUsageData(selectedRange)
        }
    }

    // Chỉ hiện dữ liệu thật từ daemon; chưa có thì là trạng thái đang tải hoặc lỗi, không bịa thẻ "—".
    val agentCards = remember(usageResp) {
        // turbo-android:* cards only repeat the vendor totals; the open-session panel covers them.
        usageResp?.agents.orEmpty().filterNot { it.id.startsWith("turbo-android") }
    }

    val mergedSystem = remember(usageResp?.system, localSystemFallback) {
        mergeSystemStats(usageResp?.system, localSystemFallback)
    }

    val ports = usageResp?.ports.orEmpty()
    val hasData = usageResp != null
    val stale = hasData && loadError != null
    val dataTimeLabel = usageResp?.generatedAt?.takeIf { it.isNotEmpty() }?.let { formatTimeShort(it) }
        ?: lastLoadedAtMs?.let { SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(it)) }
        ?: ""

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBg),
    ) {
        // Thanh trên
        ScreenTopBar(
            title = "Thống kê",
            subtitle = when {
                stale -> "Dữ liệu lúc $dataTimeLabel"
                hasData && dataTimeLabel.isNotEmpty() -> "Cập nhật $dataTimeLabel"
                !hasData && loading -> "Đang tải…"
                !hasData -> "Chưa có dữ liệu"
                else -> "Chỉ đọc tệp log cục bộ"
            },
            leading = if (onToggleSidePanel != null) {
                {
                    AppIconButton(
                        icon = Ic.SIDEBAR,
                        onClick = onToggleSidePanel,
                        selected = !sidePanelCollapsed,
                        contentDescription = if (sidePanelCollapsed) "Hiện bảng mục" else "Ẩn bảng mục",
                    )
                }
            } else {
                null
            },
            actions = {
                // Bộ chọn khoảng thời gian: Hôm nay | 7 ngày | 30 ngày
                UsageRanges.forEach { (id, label) ->
                    ChoiceChip(
                        label = label,
                        selected = selectedRange == id,
                        onClick = { selectedRange = id },
                    )
                }

                Spacer(Modifier.width(8.dp))

                // Tải lại: ô vòng quay cùng cỡ nút 44dp để các nút bên cạnh không xê dịch.
                if (loading) {
                    Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                        SpinningRing(color = TextSecondary, size = 16.dp, stroke = 1.8.dp)
                    }
                } else {
                    AppIconButton(
                        icon = Ic.REFRESH,
                        onClick = { loadUsageData(selectedRange) },
                        contentDescription = "Tải lại thống kê",
                    )
                }
                AppIconButton(icon = Ic.SEARCH, onClick = onOpenCommandPalette, contentDescription = "Tìm lệnh")
            },
        )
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
                    ) {
                        val realTurns = sessionTurns.filter { it.numTurns > 0 || it.inputTokens > 0 || it.outputTokens > 0 }
                        val knownSessionCosts = realTurns.mapNotNull { it.costUsd }
                        val sessionSummary = if (knownSessionCosts.isEmpty()) {
                            "${realTurns.size} lượt"
                        } else {
                            "${realTurns.size} lượt · ${formatUsd(knownSessionCosts.sum())}"
                        }

                        // Mỗi mục nhảy tới phần tương ứng bên phải.
                        SectionHeader("Mục")
                        ListRow(
                            title = "Phiên đang mở",
                            subtitle = sessionSummary,
                            onClick = { scrollToSection(SECTION_SESSION) },
                        )
                        ListRow(
                            title = "Hạn mức theo agent",
                            subtitle = when {
                                hasData -> "${agentCards.size} agent"
                                loading -> "Đang tải…"
                                else -> "Chưa có dữ liệu"
                            },
                            onClick = { scrollToSection(SECTION_AGENTS) },
                        )
                        agentCards.forEach { c ->
                            val vis = agentVisualFor(c.id)
                            PanelAgentRow(
                                name = c.name.ifEmpty { vis.displayName },
                                value = c.costUsd?.let { formatUsd(it) } ?: "—",
                                dot = usageAgentDot(c.id),
                                onClick = { scrollToSection(SECTION_AGENTS) },
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        ListRow(
                            title = "Hệ thống và cổng",
                            subtitle = if (hasData) "${ports.size} cổng đang mở" else "",
                            onClick = { scrollToSection(SECTION_SYSTEM) },
                        )
                    }
                    VDivider()
                }
            }

            BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) {
                val twoColumnGrid = maxWidth >= 780.dp

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(scrollState)
                        .padding(horizontal = 24.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(24.dp),
                ) {
                    val err = loadError
                    if (err != null && hasData) {
                        // Còn dữ liệu cũ: giữ lại, ghi rõ thời điểm và khoảng của dữ liệu đó.
                        val oldRange = UsageRanges.firstOrNull { it.first == usageResp?.range }?.second
                        val rangeNote = if (oldRange != null && usageResp?.range != selectedRange) " ($oldRange)" else ""
                        InlineNotice(
                            text = "Không cập nhật được ($err). Đang hiện dữ liệu lúc $dataTimeLabel$rangeNote.",
                            kind = NoticeKind.Error,
                            onDismiss = { loadError = null },
                            onRetry = { loadUsageData(selectedRange) },
                        )
                    }
                    val actErr = actionError
                    if (actErr != null) {
                        InlineNotice(
                            text = actErr,
                            kind = NoticeKind.Error,
                            onDismiss = { actionError = null },
                        )
                    }

                    Box(Modifier.sectionAnchor(SECTION_SESSION, sectionOffsets)) {
                        SessionStatsPanel(
                            title = sessionTitle,
                            agentId = sessionAgent,
                            turns = sessionTurns,
                            autoCompactThresholdPercent = sessionAutoCompactThresholdPercent,
                        )
                    }

                    // ───────────────────────────── Hạn mức gói và token theo agent ─────────────────────────────
                    Column(
                        modifier = Modifier.sectionAnchor(SECTION_AGENTS, sectionOffsets),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        UsageSectionTitle("Hạn mức và token theo agent")

                        when {
                            !hasData && err != null -> EmptyState(
                                title = "Không tải được dữ liệu mức dùng",
                                hint = err,
                                icon = Ic.ALERT,
                                modifier = Modifier.fillMaxWidth(),
                                action = {
                                    AppButton(
                                        label = "Thử lại",
                                        onClick = { loadUsageData(selectedRange) },
                                        icon = Ic.REFRESH,
                                    )
                                },
                            )

                            !hasData -> UsageLoadingLine("Đang tải mức dùng từ daemon…")

                            agentCards.isEmpty() -> Text(
                                text = "Chưa có agent nào được ghi nhận trong khoảng này.",
                                color = TextSecondary,
                                fontSize = TextSize.body,
                                lineHeight = 20.sp,
                            )

                            else -> {
                                val cardFor: @Composable (AgentUsageCardData, Modifier) -> Unit = { card, mod ->
                                    val isClaude = card.id.equals("claude", ignoreCase = true)
                                    AgentUsageCard(
                                        card = card,
                                        modifier = mod,
                                        headerAction = if (isClaude) {
                                            {
                                                AppButton(
                                                    label = "Đo hạn mức",
                                                    onClick = { probeClaudeLimits() },
                                                    kind = ButtonKind.Ghost,
                                                    compact = true,
                                                    loading = probingClaude,
                                                    enabled = !loading || probingClaude,
                                                )
                                            }
                                        } else {
                                            null
                                        },
                                        error = if (isClaude) probeError else null,
                                        onDismissError = { probeError = null },
                                    )
                                }
                                if (twoColumnGrid) {
                                    agentCards.chunked(2).forEach { pair ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        ) {
                                            pair.forEach { card -> cardFor(card, Modifier.weight(1f)) }
                                            if (pair.size == 1) {
                                                Spacer(Modifier.weight(1f))
                                            }
                                        }
                                    }
                                } else {
                                    agentCards.forEach { card -> cardFor(card, Modifier.fillMaxWidth()) }
                                }
                            }
                        }
                    }

                    // ───────────────────────────── Hệ thống (CPU, RAM, bộ nhớ, pin) ─────────────────────────────
                    Column(
                        modifier = Modifier.sectionAnchor(SECTION_SYSTEM, sectionOffsets),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        UsageSectionTitle(
                            text = "Hệ thống",
                            trailing = if (mergedSystem != null) {
                                {
                                    AppIconButton(
                                        icon = Ic.INFO,
                                        onClick = { showSystemSource = !showSystemSource },
                                        size = 40.dp,
                                        iconSize = 16.dp,
                                        selected = showSystemSource,
                                        contentDescription = if (showSystemSource) "Ẩn nguồn dữ liệu" else "Xem nguồn dữ liệu",
                                    )
                                }
                            } else {
                                null
                            },
                        )

                        if (mergedSystem != null) {
                            SystemMiniPanelCard(stats = mergedSystem, showSource = showSystemSource)
                        } else if (loading) {
                            UsageLoadingLine("Đang đọc thông số máy…")
                        }
                    }

                    // ───────────────────────────── Cổng TCP đang lắng nghe ─────────────────────────────
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        UsageSectionTitle("Cổng đang mở")

                        PortPreviewPanelCard(
                            ports = ports,
                            portsKnown = hasData,
                            loading = loading,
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
}

private const val SECTION_SESSION = "session"
private const val SECTION_AGENTS = "agents"
private const val SECTION_SYSTEM = "system"

private val UsageRanges = listOf(
    "today" to "Hôm nay",
    "7d" to "7 ngày",
    "30d" to "30 ngày",
)

/** Ghi lại vị trí đầu phần trong cột cuộn (không tính độ cuộn) để nhảy tới. */
private fun Modifier.sectionAnchor(key: String, offsets: MutableMap<String, Int>): Modifier =
    onGloballyPositioned { offsets[key] = it.positionInParent().y.roundToInt() }

/** Dòng chờ tải: vòng quay nhỏ + chữ phụ, thay cho thẻ giả có "—". */
@Composable
private fun UsageLoadingLine(text: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SpinningRing(color = TextMuted, size = 14.dp, stroke = 1.8.dp)
        Spacer(Modifier.width(10.dp))
        Text(
            text = text,
            color = TextMuted,
            fontSize = TextSize.body,
            lineHeight = 20.sp,
        )
    }
}

/** Màu chấm nhận diện agent; thẻ tổng hợp phiên nội bộ của app thì dùng chấm trung tính. */
private fun usageAgentDot(agentId: String): Color = when (agentId.lowercase()) {
    "turbo-android", "turbo" -> TextSecondary
    else -> agentVisualFor(agentId).tint
}

/** Tiêu đề một phần của trang thống kê. */
@Composable
private fun UsageSectionTitle(
    text: String,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = text,
            color = TextPrimary,
            fontSize = TextSize.title,
            lineHeight = 23.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        if (trailing != null) {
            Spacer(Modifier.width(4.dp))
            trailing()
        }
    }
}

/** Một agent trong bảng bên: chấm màu agent, tên, chi phí căn phải. Chạm để tới phần hạn mức. */
@Composable
private fun PanelAgentRow(
    name: String,
    value: String,
    dot: Color,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 40.dp)
            .clip(RoundedCornerShape(Radius.md))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StatusDot(dot, size = 7.dp)
        Spacer(Modifier.width(10.dp))
        Text(
            text = name,
            color = TextSecondary,
            fontSize = TextSize.caption,
            lineHeight = 16.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = value,
            color = TextPrimary,
            fontSize = TextSize.caption,
            lineHeight = 16.sp,
            style = UsageTnum,
            maxLines = 1,
        )
    }
}

/**
 * Một dòng mức dùng: nhãn bên trái, giá trị bên phải, thanh mảnh bên dưới.
 * Vượt ngưỡng cảnh báo thì giá trị thành huy hiệu màu trạng thái; thanh luôn dùng màu nhấn.
 */
@Composable
private fun UsageBarRow(
    label: String,
    value: String,
    usedPercent: Double,
    warnAt: Double,
    dangerAt: Double,
    caption: String = "",
) {
    val pct = usedPercent.coerceIn(0.0, 100.0)
    val stateColor = when {
        pct >= dangerAt -> DangerRed
        pct >= warnAt -> StatusAmber
        else -> null
    }
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                color = TextSecondary,
                fontSize = TextSize.caption,
                lineHeight = 16.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            if (stateColor != null) {
                Badge(text = value, color = stateColor)
            } else {
                Text(
                    text = value,
                    color = TextPrimary,
                    fontSize = TextSize.caption,
                    lineHeight = 16.sp,
                    style = UsageTnum,
                    maxLines = 1,
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp)
                .clip(CircleShape)
                .background(ElevatedSurface),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth((pct / 100.0).toFloat().coerceIn(0.02f, 1f))
                    .clip(CircleShape)
                    .background(ClaudeAmber),
            )
        }
        if (caption.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = caption,
                color = TextMuted,
                fontSize = TextSize.caption,
                lineHeight = 16.sp,
                style = UsageTnum,
            )
        }
    }
}

/** Dòng nguồn dữ liệu ở cuối thẻ. */
@Composable
private fun UsageSourceLine(source: String) {
    Row(Modifier.fillMaxWidth()) {
        Text(
            text = "Nguồn",
            color = TextMuted,
            fontSize = TextSize.caption,
            lineHeight = 16.sp,
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = source,
            color = TextMuted,
            fontSize = TextSize.caption,
            lineHeight = 16.sp,
            fontFamily = MonoFont,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AgentUsageCard(
    card: AgentUsageCardData,
    modifier: Modifier = Modifier,
    headerAction: (@Composable () -> Unit)? = null,
    error: String? = null,
    onDismissError: () -> Unit = {},
) {
    var showSource by rememberSaveable(card.id) { mutableStateOf(false) }
    val vis = agentVisualFor(card.id)
    val isInternal = card.id.lowercase() in setOf("turbo-android", "turbo")
    val isFree = card.costUsd == 0.0 && card.id.equals("opencode", ignoreCase = true)

    Column(
        modifier = modifier
            .surfaceCard()
            .padding(16.dp),
    ) {
        // Đầu thẻ: chấm màu agent + tên + huy hiệu
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StatusDot(usageAgentDot(card.id), size = 8.dp)
            Spacer(Modifier.width(8.dp))
            Text(
                text = card.name.ifEmpty { if (isInternal) "Turbo Android" else vis.displayName },
                color = TextPrimary,
                fontSize = TextSize.body,
                lineHeight = 20.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (isFree) {
                Spacer(Modifier.width(8.dp))
                Badge(text = "Miễn phí")
            }
            if (headerAction != null) {
                Spacer(Modifier.width(4.dp))
                headerAction()
            }
            // Nguồn dữ liệu (đường dẫn log) chỉ hiện khi cần, không chiếm chỗ trên mọi thẻ.
            AppIconButton(
                icon = Ic.INFO,
                onClick = { showSource = !showSource },
                size = 40.dp,
                iconSize = 16.dp,
                selected = showSource,
                contentDescription = if (showSource) "Ẩn nguồn dữ liệu" else "Xem nguồn dữ liệu",
            )
        }

        if (error != null) {
            Spacer(Modifier.height(8.dp))
            InlineNotice(text = error, kind = NoticeKind.Error, onDismiss = onDismissError)
        }

        Spacer(Modifier.height(12.dp))

        // Chi phí, số lượt và tổng token (đầu vào / đầu ra / bộ đệm)
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val costStr = card.costUsd?.let { formatUsd(it) } ?: "—"
            Metric(label = "Chi phí", value = costStr)
            if (card.tokens.turns > 0) {
                Metric(label = "Số lượt", value = card.tokens.turns.toString())
            }
            Metric(label = "Đầu vào", value = formatTokenCount(card.tokens.input))
            Metric(label = "Đầu ra", value = formatTokenCount(card.tokens.output))
            Metric(label = "Bộ đệm", value = formatTokenCount(card.tokens.cache))
        }

        // Thanh hạn mức
        if (card.limits.isNotEmpty()) {
            Spacer(Modifier.height(16.dp))
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                card.limits.forEach { lim ->
                    val pct = lim.usedPercent.coerceIn(0.0, 100.0)
                    UsageBarRow(
                        label = lim.label,
                        value = "${formatDecimalVi(pct)}% đã dùng",
                        usedPercent = pct,
                        warnAt = 70.0,
                        dangerAt = 90.0,
                        caption = formatResetTimeAndCountdown(lim.resetsAt),
                    )
                }
            }
        }

        // Biểu đồ cột 7 ngày
        if (card.byDay.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            SevenDayBarChart(days = card.byDay.takeLast(7))
        }

        // Ghi chú (vd: Gói Max của Claude hoặc chưa có dữ liệu)
        if (card.note.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Text(
                text = card.note,
                color = TextSecondary,
                fontSize = TextSize.caption,
                lineHeight = 17.sp,
            )
        }

        if (showSource) {
            Spacer(Modifier.height(12.dp))
            UsageSourceLine(card.source.ifEmpty { "chưa xác định" })
        }
    }
}

@Composable
private fun SevenDayBarChart(
    days: List<UsageDayPoint>,
) {
    val maxTokens = remember(days) {
        (days.maxOfOrNull { it.total } ?: 0L).coerceAtLeast(1L)
    }

    Column(Modifier.fillMaxWidth()) {
        SectionHeader(
            text = "Token 7 ngày gần nhất",
            trailing = {
                Text(
                    text = "Đỉnh ${formatTokenCount(days.maxOfOrNull { it.total } ?: 0L)}",
                    color = TextMuted,
                    fontSize = TextSize.caption,
                    style = UsageTnum,
                )
            },
        )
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
                        fontSize = TextSize.caption,
                        style = UsageTnum,
                        maxLines = 1,
                    )
                    Spacer(Modifier.height(3.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.72f)
                            .height(barHeightDp)
                            .clip(RoundedCornerShape(topStart = Radius.xs, topEnd = Radius.xs))
                            .background(if (pt.total > 0L) ClaudeAmber else ElevatedSurface),
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = pt.label,
                        color = TextMuted,
                        fontSize = TextSize.caption,
                        style = UsageTnum,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SystemMiniPanelCard(stats: SystemMiniStats, showSource: Boolean = false) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .surfaceCard()
            .padding(16.dp),
    ) {
        // CPU, pin, nhiệt độ, thời gian chạy
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val cpuLabel = when {
                stats.cpuPercent != null -> "${formatDecimalVi(stats.cpuPercent)}%"
                stats.loadAvg.isNotEmpty() -> "Tải ${stats.loadAvg}"
                else -> "${stats.cpuCores.coerceAtLeast(1)} nhân hoạt động"
            }
            Metric(
                label = "CPU${if (stats.cpuCores > 0) " (${stats.cpuCores} nhân)" else ""}",
                value = cpuLabel,
                hint = if (stats.loadAvg.isNotEmpty() && stats.cpuPercent != null) "Tải trung bình ${stats.loadAvg}" else "",
            )
            Metric(
                label = "Pin",
                value = stats.batteryPercent?.let { "$it%" } ?: "—",
                hint = if (stats.batteryCharging) "Đang sạc" else "",
            )
            if (stats.temperatureC != null) {
                Metric(
                    label = "Nhiệt độ",
                    value = "${formatDecimalVi(stats.temperatureC)}°C",
                )
            }
            if (stats.uptimeSeconds > 0L) {
                Metric(
                    label = "Thời gian chạy",
                    value = formatUptimeVietnamese(stats.uptimeSeconds),
                )
            }
        }

        // RAM, /data, /sdcard
        val hasRam = stats.ramTotalBytes > 0L
        if (hasRam || stats.dataStorage != null || stats.sdcardStorage != null) {
            Spacer(Modifier.height(16.dp))
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (hasRam) {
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

        if (showSource) {
            Spacer(Modifier.height(12.dp))
            UsageSourceLine(stats.source)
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
    UsageBarRow(
        label = label,
        value = "$detail (${formatDecimalVi(pct, 0)}%)",
        usedPercent = pct,
        warnAt = 75.0,
        dangerAt = 90.0,
    )
}

@Composable
private fun PortPreviewPanelCard(
    ports: List<ListeningPortItem>,
    portsKnown: Boolean,
    loading: Boolean,
    customPortInput: String,
    onCustomPortChange: (String) -> Unit,
    onPreviewPortInApp: (Int) -> Unit,
    onOpenPort: (Int) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .surfaceCard()
            .padding(6.dp),
    ) {
        if (!portsKnown) {
            Text(
                text = if (loading) "Đang đọc danh sách cổng…" else "Chưa đọc được danh sách cổng từ daemon. Nhập số cổng bên dưới để xem trước.",
                color = TextSecondary,
                fontSize = TextSize.body,
                lineHeight = 20.sp,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            )
        } else if (ports.isEmpty()) {
            Text(
                text = "Không có cổng TCP nào đang mở. Nhập số cổng bên dưới để xem trước.",
                color = TextSecondary,
                fontSize = TextSize.body,
                lineHeight = 20.sp,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            )
        } else {
            ports.forEach { item ->
                val procDetail = buildString {
                    if (item.process.isNotEmpty()) append(item.process)
                    if (item.pid > 0) {
                        if (isNotEmpty()) append(" · ")
                        append("PID ${item.pid}")
                    }
                }
                // Chạm hàng = xem trước trong app; icon bên phải = mở trình duyệt ngoài.
                ListRow(
                    title = "127.0.0.1:${item.port}",
                    subtitle = procDetail,
                    mono = true,
                    onClick = { onPreviewPortInApp(item.port) },
                    trailing = {
                        if (item.address.isNotEmpty() && item.address != "127.0.0.1") {
                            Badge(text = item.address, mono = true)
                            Spacer(Modifier.width(8.dp))
                        }
                        AppIconButton(
                            icon = Ic.EXTERNAL_LINK,
                            onClick = { onOpenPort(item.port) },
                            iconSize = 18.dp,
                            contentDescription = "Mở cổng ${item.port} trong trình duyệt",
                        )
                    },
                )
            }
        }

        HDivider(Modifier.padding(horizontal = 10.dp, vertical = 6.dp))

        // Ô mở nhanh cổng tuỳ chọn
        val parsedCustomPort = customPortInput.toIntOrNull()
        val canOpenCustom = parsedCustomPort != null && parsedCustomPort in 1..65535
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 10.dp, end = 10.dp, top = 4.dp, bottom = 6.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            AppTextField(
                value = customPortInput,
                onValueChange = onCustomPortChange,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .widthIn(max = 280.dp),
                label = "Cổng khác",
                prefix = "http://127.0.0.1:",
                mono = true,
                error = if (customPortInput.isNotEmpty() && !canOpenCustom) "Cổng từ 1 đến 65535" else null,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number,
                    imeAction = ImeAction.Go,
                ),
                keyboardActions = KeyboardActions(
                    onGo = { if (canOpenCustom) parsedCustomPort?.let(onPreviewPortInApp) },
                ),
            )
            Spacer(Modifier.width(8.dp))
            AppButton(
                label = "Xem trước",
                onClick = { parsedCustomPort?.let(onPreviewPortInApp) },
                icon = Ic.EYE,
                enabled = canOpenCustom,
            )
            Spacer(Modifier.width(4.dp))
            AppIconButton(
                icon = Ic.EXTERNAL_LINK,
                onClick = { parsedCustomPort?.let(onOpenPort) },
                enabled = canOpenCustom,
                iconSize = 18.dp,
                contentDescription = "Mở cổng trong trình duyệt",
            )
        }
    }
}

// ───────────────────────────── Helpers định dạng thời gian, token & hệ thống ─────────────────────────────

/**
 * Số tiền USD cho mọi chỗ trong trang: "$0.00", số rất nhỏ (dưới 1 cent) là "<$0.01".
 */
private fun formatUsd(amount: Double): String = when {
    amount <= 0.0 -> "$0.00"
    amount < 0.01 -> "<$0.01"
    else -> String.format(Locale.US, "$%.2f", amount)
}

/** Số token gọn, dùng chung cho cả app: 950, 12,3K, 1,25M (dấu phẩy thập phân kiểu Việt). */
fun formatTokenCount(tokens: Long): String {
    if (tokens <= 0L) return "0"
    return when {
        tokens < 1_000L -> tokens.toString()
        // 999 950 làm tròn thành "1000,0K": chuyển sang M luôn
        tokens < 999_950L -> "${formatDecimalVi(tokens / 1_000.0)}K"
        else -> "${formatDecimalVi(tokens / 1_000_000.0, 2)}M"
    }
}

fun formatTimeShort(raw: String): String {
    val ms = parseIsoMillis(raw) ?: return raw
    return SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ms))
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
        days > 0L -> "$days ngày $hours giờ"
        hours > 0L -> "$hours giờ $mins phút"
        else -> "${mins.coerceAtLeast(1L)} phút"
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

// ───────────────────────────── Phiên đang mở ─────────────────────────────

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SessionStatsPanel(
    title: String,
    agentId: String,
    turns: List<TimelineItem.TurnResult>,
    autoCompactThresholdPercent: Int? = 75,
) {
    // Bỏ các "lượt" rỗng (0 bước, 0 token) mà CLI báo khi mở lại phiên.
    val real = turns.filter { it.numTurns > 0 || it.inputTokens > 0 || it.outputTokens > 0 }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column {
            UsageSectionTitle("Phiên đang mở")
            if (title.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (agentId.isNotBlank()) {
                        StatusDot(agentVisualFor(agentId).tint, size = 7.dp)
                        Spacer(Modifier.width(7.dp))
                    }
                    Text(
                        text = title,
                        color = TextMuted,
                        fontSize = TextSize.caption,
                        lineHeight = 16.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        if (real.isEmpty()) {
            Text(
                text = if (title.isBlank()) "Chưa mở phiên nào. Mở một phiên ở tab Chat để xem thống kê từng lượt."
                else "Phiên này chưa có lượt nào hoàn tất từ khi mở app.",
                color = TextSecondary,
                fontSize = TextSize.body,
                lineHeight = 20.sp,
            )
            return@Column
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .surfaceCard()
                .padding(16.dp),
        ) {
            val last = real.last()
            val totalMs = real.sumOf { it.durationMs }
            val steps = real.sumOf { it.numTurns }
            val tin = real.sumOf { it.inputTokens.toLong() }
            val tout = real.sumOf { it.outputTokens.toLong() }
            val knownCosts = real.mapNotNull { it.costUsd }
            val costText = if (knownCosts.isEmpty()) "—" else formatUsd(knownCosts.sum())
            val contextFrac = if (last.contextWindow > 0) {
                (last.contextTokens.toFloat() / last.contextWindow).coerceIn(0f, 1f)
            } else {
                0f
            }

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(32.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Metric(label = "Số lượt", value = real.size.toString())
                Metric(label = "Tổng thời gian", value = formatDuration(totalMs))
                Metric(label = "Số bước", value = steps.toString())
                Metric(label = "Token vào → ra", value = "${formatTokenCount(tin)} → ${formatTokenCount(tout)}")
                Metric(label = "Chi phí quy đổi", value = costText)
                Metric(
                    label = "Ngữ cảnh hiện tại",
                    value = if (last.contextWindow > 0) "${formatTokenCount(last.contextTokens)}/${formatTokenCount(last.contextWindow)} (${last.contextTokens * 100 / last.contextWindow}%)" else "—",
                    valueColor = if (contextFrac > 0.8f) DangerRed else if (contextFrac > 0.5f) StatusAmber else TextPrimary,
                )
            }

            // Thanh ngữ cảnh, có vạch đánh dấu mốc tự thu gọn
            if (last.contextWindow > 0) {
                val thresholdPct = autoCompactThresholdPercent?.takeIf { it in 50..95 }
                Spacer(Modifier.height(14.dp))
                BoxWithConstraints(
                    modifier = Modifier.fillMaxWidth().height(12.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    val barWidth = maxWidth
                    Box(
                        Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(ElevatedSurface),
                    ) {
                        Box(
                            Modifier.fillMaxWidth(contextFrac).fillMaxHeight().clip(CircleShape).background(ClaudeAmber),
                        )
                    }
                    if (thresholdPct != null) {
                        val tickOffset = (barWidth * (thresholdPct / 100f) - 1.dp).coerceAtLeast(0.dp)
                        Box(
                            Modifier
                                .padding(start = tickOffset)
                                .width(2.dp)
                                .height(12.dp)
                                .clip(CircleShape)
                                .background(TextSecondary),
                        )
                    }
                }
                if (thresholdPct != null) {
                    Spacer(Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "Đã dùng ${(contextFrac * 100).toInt()}% ngữ cảnh",
                            color = TextMuted,
                            fontSize = TextSize.caption,
                            lineHeight = 16.sp,
                            style = UsageTnum,
                        )
                        Text(
                            text = "Mốc tự thu gọn ngữ cảnh: $thresholdPct%",
                            color = TextMuted,
                            fontSize = TextSize.caption,
                            lineHeight = 16.sp,
                            style = UsageTnum,
                        )
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            HDivider()
            Spacer(Modifier.height(8.dp))

            // Bảng các lượt gần nhất: cột giờ căn trái, các cột số căn phải
            SectionHeader("Các lượt gần nhất")
            val header = listOf("Lúc", "Thời gian", "Bước", "Token vào → ra", "Chi phí", "Ngữ cảnh")
            val weights = listOf(0.7f, 1f, 0.6f, 1.3f, 0.8f, 1.2f)
            Row(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
                header.forEachIndexed { i, label ->
                    Text(
                        text = label,
                        color = TextMuted,
                        fontSize = TextSize.caption,
                        lineHeight = 16.sp,
                        textAlign = if (i == 0) TextAlign.Start else TextAlign.End,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(weights[i]),
                    )
                }
            }
            real.takeLast(12).reversed().forEach { t ->
                val at = runCatching {
                    java.time.Instant.parse(t.ts).atZone(java.time.ZoneId.systemDefault()).toLocalTime().toString().take(5)
                }.getOrElse { t.ts.substringAfter('T').take(5).ifEmpty { "—" } }
                val turnCostStr = t.costUsd?.let { formatUsd(it) } ?: "—"
                val cells = listOf(
                    at,
                    formatDuration(t.durationMs),
                    t.numTurns.toString(),
                    "${formatTokenCount(t.inputTokens.toLong())} → ${formatTokenCount(t.outputTokens.toLong())}",
                    turnCostStr,
                    if (t.contextWindow > 0) "${formatTokenCount(t.contextTokens)} (${t.contextTokens * 100 / t.contextWindow}%)" else "—",
                )
                HDivider()
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                    cells.forEachIndexed { i, cell ->
                        Text(
                            text = cell,
                            color = if (i == 0) TextSecondary else TextPrimary,
                            fontSize = TextSize.body,
                            lineHeight = 20.sp,
                            style = UsageTnum,
                            textAlign = if (i == 0) TextAlign.Start else TextAlign.End,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(weights[i]),
                        )
                    }
                }
            }
            HDivider()
            Spacer(Modifier.height(10.dp))
            Text(
                text = "Chi phí là giá API quy đổi do CLI báo; dùng gói thuê bao thì không bị tính thêm tiền.",
                color = TextMuted,
                fontSize = TextSize.caption,
                lineHeight = 17.sp,
            )
        }
    }
}
