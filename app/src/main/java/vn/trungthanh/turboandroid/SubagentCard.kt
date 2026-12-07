package vn.trungthanh.turboandroid

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/** Một agent phụ hoặc lệnh nền đang chạy cùng chỉ số hàng tương ứng trong danh sách hiển thị. */
data class RunningSubagentEntry(
    val task: TimelineItem.SubagentTask,
    val rowIndex: Int,
)

/** Tiêu đề hiển thị ngắn gọn cho thẻ Agent phụ / Lệnh nền. */
internal fun subagentDisplayTitle(item: TimelineItem.SubagentTask): String {
    if (item.description.isNotBlank()) return item.description.trim()
    if (item.isBackgroundBash) {
        val firstLine = item.prompt.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }
        if (!firstLine.isNullOrEmpty()) return firstLine
        return "Lệnh chạy nền"
    }
    return "Agent phụ"
}

/** Thời gian chạy (ms): tự đếm mỗi giây khi đang chạy, hoặc dùng thời lượng đã ghi nhận khi xong. */
@Composable
private fun rememberSubagentElapsedMs(
    itemKey: String,
    ts: String,
    reportedDurationMs: Long?,
    isRunning: Boolean,
): Long {
    val startedAt = remember(itemKey, ts) {
        val fromTs = parseIsoMillis(ts)
        val now = System.currentTimeMillis()
        if (fromTs == null || fromTs > now || now - fromTs > 12L * 3600_000L) now else fromTs
    }
    var now by remember(itemKey) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(itemKey, isRunning) {
        if (!isRunning) return@LaunchedEffect
        while (true) {
            now = System.currentTimeMillis()
            delay(1000L)
        }
    }
    val localElapsed = (now - startedAt).coerceAtLeast(0L)
    return when {
        isRunning -> maxOf(reportedDurationMs ?: 0L, localElapsed)
        reportedDurationMs != null && reportedDurationMs > 0L -> reportedDurationMs
        else -> 0L
    }
}

/** Nút Chép gọn dùng chung trong thẻ Agent phụ (vùng chạm 44dp theo AppButton compact). */
@Composable
private fun SubagentCopyButton(
    text: String,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var copied by remember(text) { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1600L)
            copied = false
        }
    }
    AppButton(
        label = if (copied) "Đã chép" else "Chép",
        onClick = {
            copyTextToClipboard(context, text)
            copied = true
        },
        kind = ButtonKind.Ghost,
        compact = true,
        icon = if (copied) Ic.CHECK else Ic.COPY,
        modifier = modifier,
    )
}

/** Chip trạng thái bên phải đầu thẻ: đang chạy (tự đếm giây), xong, lỗi, hoặc đã dừng. */
@Composable
private fun SubagentStatusChip(
    status: String,
    elapsedMs: Long,
    modifier: Modifier = Modifier,
) {
    val isRunning = status == "running"
    val roundedRunningMs = (elapsedMs / 1000L) * 1000L
    val doneDurationText = if (elapsedMs > 0L) formatDuration(elapsedMs) else ""

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(Radius.sm))
            .background(ElevatedSurface)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when (status) {
            "running" -> {
                SpinningRing(color = ClaudeAmber, size = 12.dp, stroke = 1.6.dp)
                Spacer(Modifier.width(6.dp))
                Text(
                    text = if (roundedRunningMs >= 1000L) {
                        "Đang chạy · ${formatDuration(roundedRunningMs)}"
                    } else {
                        "Đang chạy"
                    },
                    color = TextPrimary,
                    fontSize = TextSize.caption,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.Medium,
                    style = AppTextStyle.copy(fontFeatureSettings = "tnum"),
                    maxLines = 1,
                    softWrap = false,
                )
            }
            "backgrounded" -> {
                Text(
                    text = "Đã chạy nền",
                    color = TextSecondary,
                    fontSize = TextSize.caption,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false,
                )
            }
            "completed" -> {
                LineIcon(d = Ic.CHECK, color = StatusGreen, size = 13.dp, stroke = 2.dp)
                Spacer(Modifier.width(5.dp))
                Text(
                    text = if (doneDurationText.isNotEmpty()) "Xong · $doneDurationText" else "Xong",
                    color = StatusGreen,
                    fontSize = TextSize.caption,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.Medium,
                    style = AppTextStyle.copy(fontFeatureSettings = "tnum"),
                    maxLines = 1,
                    softWrap = false,
                )
            }
            "failed" -> {
                LineIcon(d = Ic.CLOSE, color = DangerRed, size = 13.dp, stroke = 2.dp)
                Spacer(Modifier.width(5.dp))
                Text(
                    text = if (doneDurationText.isNotEmpty()) "Lỗi · $doneDurationText" else "Lỗi",
                    color = DangerRed,
                    fontSize = TextSize.caption,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.Medium,
                    style = AppTextStyle.copy(fontFeatureSettings = "tnum"),
                    maxLines = 1,
                    softWrap = false,
                )
            }
            else -> {
                LineIcon(d = Ic.STOP, color = TextMuted, size = 11.dp, stroke = 1.8.dp)
                Spacer(Modifier.width(5.dp))
                Text(
                    text = "Đã dừng",
                    color = TextSecondary,
                    fontSize = TextSize.caption,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

/**
 * Thẻ "Agent phụ" (Agent/Task) và "Lệnh nền" (Bash chạy nền) trong timeline chat.
 * Thay cho dòng bước công cụ thường, đứng riêng khỏi nhóm "N thao tác".
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SubagentCard(
    item: TimelineItem.SubagentTask,
    onOpenFile: ((path: String) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    var expanded by rememberSaveable(item.id) { mutableStateOf(false) }
    val effectiveStatus = if (item.background && !item.hasTaskEvents && item.status == "running") {
        "backgrounded"
    } else {
        item.status
    }
    val isRunning = effectiveStatus == "running"
    val isFailed = effectiveStatus == "failed"

    val elapsedMs = rememberSubagentElapsedMs(
        itemKey = item.id,
        ts = item.ts,
        reportedDurationMs = item.durationMs,
        isRunning = isRunning,
    )

    val titleText = remember(item.description, item.isBackgroundBash, item.prompt) {
        subagentDisplayTitle(item)
    }
    val titleIsRawCommand = item.isBackgroundBash && item.description.isBlank() && item.prompt.isNotBlank()
    val modelBadgeLabel = remember(item.model) {
        val raw = item.model.trim()
        if (raw.isEmpty()) "" else modelDisplay("", raw).name
    }

    val effectiveToolUses = remember(item.toolUses, item.childItems) {
        item.toolUses ?: item.childItems.count { it is TimelineItem.ToolStep }.takeIf { it > 0 }
    }
    val activeToolName = remember(isRunning, item.lastTool, item.childItems) {
        if (!isRunning) {
            ""
        } else {
            item.lastTool.ifEmpty {
                (item.childItems.lastOrNull { it is TimelineItem.ToolStep && !it.isDone } as? TimelineItem.ToolStep)
                    ?.tool?.removePrefix("mcp__android__").orEmpty()
            }
        }
    }
    val metricsText = remember(effectiveToolUses, item.tokens, activeToolName) {
        buildList {
            if (effectiveToolUses != null && effectiveToolUses > 0) add("$effectiveToolUses công cụ")
            if (item.tokens != null && item.tokens > 0L) add("${formatTokenCount(item.tokens)} token")
            if (activeToolName.isNotEmpty()) add("đang dùng $activeToolName")
        }.joinToString(" · ")
    }

    val promptText = remember(item.prompt, item.inputFormatted) {
        item.prompt.ifEmpty { item.inputFormatted }
    }
    val resultMarkdown = remember(item.summary, item.resultText) {
        item.summary.trim().ifEmpty { item.resultText.trim() }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .surfaceCard(
                radius = Radius.md,
                bg = CardSurface,
                borderColor = if (isFailed) DangerRed.copy(alpha = 0.45f) else Color.Unspecified,
            ),
    ) {
        // Đầu thẻ: chạm toàn bộ đầu thẻ để mở/thu gọn (vùng chạm ≥ 44dp).
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 44.dp)
                .clip(RoundedCornerShape(Radius.md))
                .clickable(role = Role.Button) { expanded = !expanded }
                .padding(horizontal = 16.dp.spaced, vertical = 12.dp.spaced),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
            ) {
                Box(Modifier.padding(top = 2.dp)) {
                    LineIcon(
                        d = if (item.isBackgroundBash) Ic.TERMINAL else Ic.BOT,
                        color = TextSecondary,
                        size = 18.dp,
                        stroke = 1.8.dp,
                    )
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (item.isBackgroundBash) "Lệnh nền" else "Agent phụ",
                            color = TextMuted,
                            fontSize = TextSize.caption,
                            lineHeight = 16.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                        )
                        if (item.subagentType.isNotEmpty()) {
                            Badge(text = item.subagentType, color = TextSecondary)
                        }
                        if (modelBadgeLabel.isNotEmpty()) {
                            Badge(text = modelBadgeLabel, color = TextSecondary)
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = titleText,
                        color = TextPrimary,
                        fontSize = TextSize.body,
                        lineHeight = 20.sp,
                        fontFamily = if (titleIsRawCommand) MonoFont else AppFont,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(10.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SubagentStatusChip(status = effectiveStatus, elapsedMs = elapsedMs)
                    LineIcon(
                        d = if (expanded) Ic.CHEVRON_DOWN else Ic.CHEVRON_RIGHT,
                        color = TextMuted,
                        size = 14.dp,
                        stroke = 1.8.dp,
                    )
                }
            }

            val showBackgroundBadge = item.background && effectiveStatus != "backgrounded"
            if (metricsText.isNotEmpty() || showBackgroundBadge) {
                Spacer(Modifier.height(8.dp.spaced))
                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 28.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    if (metricsText.isNotEmpty()) {
                        Text(
                            text = metricsText,
                            color = TextMuted,
                            fontSize = TextSize.caption,
                            lineHeight = 16.sp,
                            style = AppTextStyle.copy(fontFeatureSettings = "tnum"),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (showBackgroundBadge) {
                        Badge(text = "Chạy nền", color = TextSecondary)
                    }
                }
            }
        }

        if (expanded) {
            HDivider()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp.spaced, vertical = 12.dp.spaced),
                verticalArrangement = Arrangement.spacedBy(12.dp.spaced),
            ) {
                val hasPrompt = promptText.isNotEmpty()
                val hasChildren = item.childItems.isNotEmpty()
                val hasResult = resultMarkdown.isNotEmpty()

                if (hasPrompt) {
                    if (item.isBackgroundBash) {
                        // Lệnh nền: mở thẻ là thấy ngay lệnh (trong giếng mã, có nút Chép).
                        Column(Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "Lệnh",
                                    color = TextMuted,
                                    fontSize = TextSize.caption,
                                    lineHeight = 16.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.weight(1f),
                                )
                                SubagentCopyButton(text = promptText)
                            }
                            Spacer(Modifier.height(4.dp))
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .surfaceCard(radius = Radius.md, bg = CodeSurface)
                                    .padding(12.dp),
                            ) {
                                SelectionContainer {
                                    Text(
                                        text = promptText,
                                        color = TextPrimary,
                                        fontSize = TextSize.caption,
                                        lineHeight = 18.sp,
                                        fontFamily = MonoFont,
                                    )
                                }
                            }
                        }
                    } else {
                        // Agent phụ: mục "Đề bài" gập sẵn, chạm để mở Markdown, kèm nút Chép.
                        var promptExpanded by rememberSaveable("${item.id}:prompt") { mutableStateOf(false) }
                        Column(Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 44.dp)
                                    .clip(RoundedCornerShape(Radius.md))
                                    .clickable(role = Role.Button) { promptExpanded = !promptExpanded }
                                    .padding(start = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                LineIcon(
                                    d = if (promptExpanded) Ic.CHEVRON_DOWN else Ic.CHEVRON_RIGHT,
                                    color = TextMuted,
                                    size = 14.dp,
                                    stroke = 1.8.dp,
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "Đề bài",
                                    color = TextSecondary,
                                    fontSize = TextSize.body,
                                    lineHeight = 20.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.weight(1f),
                                )
                                SubagentCopyButton(text = promptText)
                            }
                            if (promptExpanded) {
                                Spacer(Modifier.height(6.dp))
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 22.dp),
                                ) {
                                    SelectionContainer {
                                        MarkdownText(
                                            markdown = promptText,
                                            textColor = TextPrimary,
                                            fontSize = TextSize.body,
                                            onOpenFile = onOpenFile,
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                if (hasChildren) {
                    if (hasPrompt) HDivider()
                    Column(Modifier.fillMaxWidth()) {
                        Text(
                            text = "Các bước (${item.childItems.size})",
                            color = TextMuted,
                            fontSize = TextSize.caption,
                            lineHeight = 16.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Spacer(Modifier.height(8.dp))
                        // Các bước con thụt 16dp, có viền trái màu nhấn.
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 16.dp)
                                .drawBehind {
                                    drawRect(
                                        color = ClaudeAmber,
                                        topLeft = Offset.Zero,
                                        size = Size(width = 2.dp.toPx(), height = size.height),
                                    )
                                }
                                .padding(start = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            item.childItems.forEach { child ->
                                key(child.id) {
                                    when (child) {
                                        is TimelineItem.ToolStep -> ToolStepRow(child)
                                        is TimelineItem.AssistantMessage -> {
                                            if (child.text.isNotBlank()) {
                                                Box(Modifier.padding(vertical = 4.dp)) {
                                                    SelectionContainer {
                                                        MarkdownText(
                                                            markdown = child.text,
                                                            textColor = TextSecondary,
                                                            fontSize = TextSize.body,
                                                            onOpenFile = onOpenFile,
                                                            modifier = Modifier.fillMaxWidth(),
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                        else -> Unit
                                    }
                                }
                            }
                        }
                    }
                }

                if (hasResult) {
                    if (hasPrompt || hasChildren) HDivider()
                    Column(Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = if (isFailed) "Lỗi" else "Kết quả",
                                color = if (isFailed) DangerRed else TextMuted,
                                fontSize = TextSize.caption,
                                lineHeight = 16.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.weight(1f),
                            )
                            SubagentCopyButton(text = resultMarkdown)
                        }
                        Spacer(Modifier.height(4.dp))
                        SelectionContainer {
                            MarkdownText(
                                markdown = resultMarkdown,
                                textColor = TextPrimary,
                                fontSize = TextSize.body,
                                onOpenFile = onOpenFile,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }

                if (!hasPrompt && !hasChildren && !hasResult) {
                    Text(
                        text = when (effectiveStatus) {
                            "running" -> "Đang chờ chi tiết từ agent phụ…"
                            "backgrounded" -> "Đang chạy nền; chưa có cập nhật trạng thái từ daemon."
                            else -> "Không có thêm chi tiết."
                        },
                        color = TextMuted,
                        fontSize = TextSize.caption,
                        lineHeight = 16.sp,
                    )
                }
            }
        }
    }
}

/**
 * Chip "N agent phụ đang chạy" trên thanh trên chat (chỉ hiện khi N > 0).
 * Chạm mở danh sách thả xuống liệt kê mô tả, thời gian chạy và trạng thái; chạm dòng để cuộn tới thẻ.
 */
@Composable
fun RunningSubagentsChip(
    entries: List<RunningSubagentEntry>,
    onJumpToRow: (Int) -> Unit,
    compact: Boolean = false,
    modifier: Modifier = Modifier,
) {
    if (entries.isEmpty()) return
    var expanded by remember { mutableStateOf(false) }
    val countText = "${entries.size} agent phụ đang chạy"

    Box(modifier = modifier) {
        // Vùng chạm ≥44dp, phần chip nhìn thấy cao 36dp nằm giữa (đúng quy tắc DESIGN.md §2).
        Box(
            modifier = Modifier
                .heightIn(min = 44.dp)
                .widthIn(min = 44.dp)
                .clip(RoundedCornerShape(Radius.sm))
                .clickable(role = Role.Button) { expanded = true }
                .semantics { contentDescription = countText },
            contentAlignment = Alignment.Center,
        ) {
            Row(
                modifier = Modifier
                    .height(36.dp)
                    .widthIn(max = if (compact) 72.dp else 232.dp)
                    .clip(RoundedCornerShape(Radius.sm))
                    .background(ElevatedSurface)
                    .padding(horizontal = if (compact) 8.dp else 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SpinningRing(color = ClaudeAmber, size = 12.dp, stroke = 1.6.dp)
                Spacer(Modifier.width(if (compact) 5.dp else 6.dp))
                Text(
                    text = if (compact) "${entries.size}" else countText,
                    color = TextPrimary,
                    fontSize = TextSize.body,
                    fontWeight = FontWeight.Medium,
                    style = AppTextStyle.copy(fontFeatureSettings = "tnum"),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (!compact) {
                    Spacer(Modifier.width(4.dp))
                    LineIcon(d = Ic.CHEVRON_DOWN, color = TextMuted, size = 14.dp, stroke = 1.8.dp)
                }
            }
        }

        AppMenu(
            expanded = expanded,
            onDismiss = { expanded = false },
            modifier = Modifier.widthIn(min = 260.dp),
        ) {
            Text(
                text = "Agent phụ đang chạy",
                color = TextMuted,
                fontSize = TextSize.caption,
                lineHeight = 16.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            )
            entries.forEach { entry ->
                key(entry.task.id) {
                    RunningSubagentDropdownRow(
                        entry = entry,
                        onClick = {
                            expanded = false
                            onJumpToRow(entry.rowIndex)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun RunningSubagentDropdownRow(
    entry: RunningSubagentEntry,
    onClick: () -> Unit,
) {
    val task = entry.task
    val isRunning = task.status == "running"
    val elapsedMs = rememberSubagentElapsedMs(
        itemKey = "menu:${task.id}",
        ts = task.ts,
        reportedDurationMs = task.durationMs,
        isRunning = isRunning,
    )
    val roundedSecMs = (elapsedMs / 1000L) * 1000L
    val statusLine = when (task.status) {
        "running" -> if (roundedSecMs >= 1000L) "Đang chạy · ${formatDuration(roundedSecMs)}" else "Đang chạy"
        "backgrounded" -> "Đã chạy nền"
        "completed" -> if (elapsedMs > 0L) "Xong · ${formatDuration(elapsedMs)}" else "Xong"
        "failed" -> "Lỗi"
        else -> "Đã dừng"
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(Radius.md))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp.spaced, vertical = 8.dp.spaced),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LineIcon(
            d = if (task.isBackgroundBash) Ic.TERMINAL else Ic.BOT,
            color = TextSecondary,
            size = 16.dp,
            stroke = 1.8.dp,
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = subagentDisplayTitle(task),
                color = TextPrimary,
                fontSize = TextSize.body,
                lineHeight = 20.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = statusLine,
                color = TextMuted,
                fontSize = TextSize.caption,
                lineHeight = 16.sp,
                style = AppTextStyle.copy(fontFeatureSettings = "tnum"),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        when (task.status) {
            "running" -> SpinningRing(color = ClaudeAmber, size = 12.dp, stroke = 1.6.dp)
            "backgrounded" -> Unit
            "completed" -> LineIcon(d = Ic.CHECK, color = StatusGreen, size = 14.dp, stroke = 2.dp)
            "failed" -> LineIcon(d = Ic.CLOSE, color = DangerRed, size = 14.dp, stroke = 2.dp)
            else -> LineIcon(d = Ic.STOP, color = TextMuted, size = 12.dp, stroke = 1.8.dp)
        }
    }
}
