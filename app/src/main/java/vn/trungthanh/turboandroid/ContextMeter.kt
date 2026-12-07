package vn.trungthanh.turboandroid

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Icon thu gọn ngữ cảnh dùng chung cho popover ngữ cảnh và bảng lệnh. */
internal const val ContextCompactIcon = "M4 14h6v6M20 10h-6V4M14 10l7-7M3 21l7-7"

/** Số liệu ngữ cảnh hiện tại của phiên đang mở. */
data class SessionContextUsage(
    val usedTokens: Long,
    val windowTokens: Long,
    val autoCompactThresholdPercent: Int? = null,
) {
    val fraction: Float
        get() = if (windowTokens > 0L) (usedTokens.toFloat() / windowTokens.toFloat()).coerceIn(0f, 1f) else 0f

    val percent: Int
        get() = if (windowTokens > 0L) ((usedTokens * 100L) / windowTokens).toInt().coerceIn(0, 100) else 0
}

/**
 * Lấy số liệu ngữ cảnh gần nhất từ dòng sự kiện phiên đang mở (cùng nguồn với màn Thống kê).
 * Trả null khi chưa có số liệu để ẩn đồng hồ ngữ cảnh.
 */
fun resolveSessionContextUsage(
    timeline: List<TimelineItem>,
    autoCompactThresholdPercent: Int?,
): SessionContextUsage? {
    var lastTurnIndex = -1
    var lastTurn: TimelineItem.TurnResult? = null
    for (i in timeline.indices.reversed()) {
        val item = timeline[i]
        if (item is TimelineItem.TurnResult && item.contextWindow > 0L) {
            if (item.contextTokens > 0L || item.numTurns > 0 || item.inputTokens > 0 || item.outputTokens > 0) {
                lastTurnIndex = i
                lastTurn = item
                break
            }
        }
    }
    val turn = lastTurn ?: return null
    var used = turn.contextTokens.coerceAtLeast(0L)
    // Nếu đã thu gọn sau lượt cuối và có số token sau thu gọn thì cập nhật ngay.
    for (i in (lastTurnIndex + 1) until timeline.size) {
        val item = timeline[i]
        if (item is TimelineItem.CompactedNotice && item.afterTokens > 0L) {
            used = item.afterTokens
        }
    }
    return SessionContextUsage(
        usedTokens = used,
        windowTokens = turn.contextWindow,
        autoCompactThresholdPercent = autoCompactThresholdPercent?.takeIf { it in 50..95 },
    )
}

/**
 * Đồng hồ ngữ cảnh 20dp + phần trăm và popover chi tiết neo trực tiếp vào nút.
 * Khi [usage] là null, nút đồng hồ được ẩn; popover vẫn mở được qua lệnh `/context`.
 */
@Composable
fun ComposerContextMeter(
    usage: SessionContextUsage?,
    autoCompactThresholdPercent: Int?,
    popoverExpanded: Boolean,
    onOpenPopover: () -> Unit,
    onDismissPopover: () -> Unit,
    onCompactNow: () -> Unit,
    canCompact: Boolean = true,
    compacting: Boolean = false,
    onOpenAutoCompactSettings: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier) {
        if (usage != null) {
            val tint = contextMeterColor(usage)
            Row(
                modifier = Modifier
                    .heightIn(min = 44.dp)
                    .widthIn(min = 44.dp)
                    .clip(RoundedCornerShape(Radius.sm))
                    .clickable(role = Role.Button, onClick = onOpenPopover)
                    .semantics { contentDescription = "Ngữ cảnh đã dùng ${usage.percent}%" }
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                ContextRing(
                    fraction = usage.fraction,
                    ringColor = tint,
                    size = 20.dp,
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "${usage.percent}%",
                    color = tint,
                    fontSize = TextSize.caption,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.Medium,
                    style = AppTextStyle.copy(fontFeatureSettings = "tnum"),
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.clearAndSetSemantics { },
                )
            }
        }

        AppMenu(
            expanded = popoverExpanded,
            onDismiss = onDismissPopover,
        ) {
            val threshold = usage?.autoCompactThresholdPercent ?: autoCompactThresholdPercent?.takeIf { it in 50..95 }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                Text(
                    text = if (usage != null) {
                        "Ngữ cảnh: ${formatTokenCount(usage.usedTokens)} / ${formatTokenCount(usage.windowTokens)}"
                    } else {
                        "Ngữ cảnh: chưa có số liệu"
                    },
                    color = if (usage != null) TextPrimary else TextSecondary,
                    fontSize = TextSize.body,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.Medium,
                    style = AppTextStyle.copy(fontFeatureSettings = "tnum"),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = if (threshold != null) "Tự thu gọn ở ${threshold}%" else "Tự thu gọn đang tắt",
                    color = TextMuted,
                    fontSize = TextSize.caption,
                    lineHeight = 16.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            HDivider(Modifier.padding(vertical = 4.dp))
            AppButton(
                label = "Thu gọn ngữ cảnh",
                onClick = {
                    onDismissPopover()
                    onCompactNow()
                },
                kind = ButtonKind.Tonal,
                icon = ContextCompactIcon,
                enabled = canCompact && !compacting,
                loading = compacting,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
            if (onOpenAutoCompactSettings != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 44.dp)
                        .clip(RoundedCornerShape(Radius.md))
                        .clickable(role = Role.Button) {
                            onDismissPopover()
                            onOpenAutoCompactSettings()
                        }
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Tuỳ chỉnh tự thu gọn",
                        color = AccentText,
                        fontSize = TextSize.body,
                        lineHeight = 20.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** Màu vòng và chữ theo khoảng cách tới ngưỡng tự thu gọn: mờ -> vàng (≤10 điểm %) -> đỏ (vượt ngưỡng). */
private fun contextMeterColor(usage: SessionContextUsage): Color {
    val pct = usage.percent
    val threshold = usage.autoCompactThresholdPercent ?: 85
    return when {
        pct >= threshold -> DangerRed
        pct >= threshold - 10 -> StatusAmber
        else -> TextMuted
    }
}

@Composable
private fun ContextRing(
    fraction: Float,
    ringColor: Color,
    size: Dp = 20.dp,
    stroke: Dp = 2.2.dp,
) {
    val trackColor = Hairline
    val clamped = fraction.coerceIn(0f, 1f)
    Canvas(Modifier.size(size)) {
        val w = stroke.toPx()
        val r = (this.size.minDimension - w) / 2f
        val topLeft = Offset((this.size.width - r * 2f) / 2f, (this.size.height - r * 2f) / 2f)
        drawCircle(color = trackColor, radius = r, style = Stroke(w))
        if (clamped > 0f) {
            drawArc(
                color = ringColor,
                startAngle = -90f,
                sweepAngle = (360f * clamped).coerceAtLeast(12f),
                useCenter = false,
                topLeft = topLeft,
                size = Size(r * 2f, r * 2f),
                style = Stroke(w, cap = StrokeCap.Round),
            )
        }
    }
}
