package vn.trungthanh.turboandroid

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Chip nhỏ gọn trên thanh công cụ Composer báo số tệp đã sửa trong phiên (+a −r), chạm mở /diff.
 * Chỉ hiện khi có ít nhất 1 tệp chưa bị hoàn tác — không chiếm thêm dòng dọc phía trên Composer.
 */
@Composable
fun SessionChangesCompactChip(
    timeline: List<TimelineItem>,
    onOpenSheet: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val activeChanges = remember(timeline) {
        timeline.filterIsInstance<TimelineItem.TurnFileChanges>()
            .flatMap { it.changes }
            .filter { !it.reverted }
    }
    val uniqueFiles = remember(activeChanges) { activeChanges.map { it.path }.distinct().size }
    if (uniqueFiles == 0) return

    val totalAdded = activeChanges.sumOf { it.added }
    val totalRemoved = activeChanges.sumOf { it.removed }
    val shape = RoundedCornerShape(Radius.sm)

    Row(
        modifier = modifier
            .heightIn(min = 36.dp)
            .clip(shape)
            .background(ElevatedSurface)
            .clickable(onClick = onOpenSheet)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LineIcon(d = Ic.FILE, color = TextSecondary, size = 13.dp, stroke = 1.7.dp)
        Spacer(Modifier.width(4.dp))
        Text(
            text = "$uniqueFiles",
            color = TextPrimary,
            fontSize = TextSize.caption,
            fontWeight = FontWeight.Medium,
            style = AppTextStyle.copy(fontFeatureSettings = "tnum"),
            maxLines = 1,
        )
        if (totalAdded > 0) {
            Spacer(Modifier.width(5.dp))
            Text(
                text = "+$totalAdded",
                color = StatusGreen,
                fontSize = TextSize.caption,
                fontFamily = MonoFont,
                maxLines = 1,
            )
        }
        if (totalRemoved > 0) {
            Spacer(Modifier.width(4.dp))
            Text(
                text = "−$totalRemoved",
                color = DangerRed,
                fontSize = TextSize.caption,
                fontFamily = MonoFont,
                maxLines = 1,
            )
        }
    }
}

/**
 * Hộp thoại tổng hợp toàn bộ tệp đã thay đổi trong phiên (mở từ SessionChangesStrip hoặc lệnh /diff).
 */
@Composable
fun SessionChangesDialog(
    timeline: List<TimelineItem>,
    sessionId: String,
    sessionCwd: String,
    daemonUrl: String,
    daemonToken: String,
    onChangeReverted: (changeId: String) -> Unit,
    onOpenFileInExplorer: (filePath: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val allChanges = remember(timeline) {
        timeline.filterIsInstance<TimelineItem.TurnFileChanges>()
            .flatMap { it.changes }
            .reversed()
    }
    var onlyActive by remember { mutableStateOf(true) }
    var revertingId by remember { mutableStateOf<String?>(null) }
    var revertError by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    val filtered = remember(allChanges, onlyActive) {
        if (onlyActive) allChanges.filter { !it.reverted } else allChanges
    }
    val activeCount = allChanges.count { !it.reverted }

    AppDialog(
        title = "Thay đổi trong phiên",
        subtitle = "${allChanges.map { it.path }.distinct().size} tệp · $activeCount thay đổi đang áp dụng",
        onDismiss = onDismiss,
        maxWidth = 760.dp,
        actions = {
            AppButton(label = "Đóng", onClick = onDismiss, kind = ButtonKind.Ghost)
        },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ChoiceChip(
                label = "Chưa bỏ sửa ($activeCount)",
                selected = onlyActive,
                onClick = { onlyActive = true },
            )
            ChoiceChip(
                label = "Tất cả (${allChanges.size})",
                selected = !onlyActive,
                onClick = { onlyActive = false },
            )
        }

        if (revertError != null) {
            Spacer(Modifier.height(8.dp))
            InlineNotice(
                text = revertError.orEmpty(),
                kind = NoticeKind.Error,
                onDismiss = { revertError = null },
            )
        }

        Spacer(Modifier.height(10.dp))

        if (filtered.isEmpty()) {
            EmptyState(
                title = "Không có thay đổi nào",
                hint = if (onlyActive) "Tất cả thay đổi trong phiên đã được bỏ sửa." else "Agent chưa sửa tệp nào trong phiên này.",
                icon = Ic.FILE,
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                filtered.forEach { ch ->
                    val displayPath = if (sessionCwd.isNotEmpty() && ch.path.startsWith(sessionCwd.trimEnd('/') + "/")) {
                        ch.path.removePrefix(sessionCwd.trimEnd('/') + "/")
                    } else {
                        ch.path
                    }
                    val shape = RoundedCornerShape(Radius.md)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(shape)
                            .background(CardSurface)
                            .border(1.dp, Hairline, shape)
                            .clickable {
                                onDismiss()
                                onOpenFileInExplorer(ch.path)
                            }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = displayPath,
                                color = if (ch.reverted) TextMuted else TextPrimary,
                                fontSize = TextSize.body,
                                fontFamily = MonoFont,
                                textDecoration = if (ch.reverted) TextDecoration.LineThrough else TextDecoration.None,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(2.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = "+${ch.added}",
                                    color = StatusGreen,
                                    fontSize = TextSize.caption,
                                    fontFamily = MonoFont,
                                )
                                Text(
                                    text = "−${ch.removed}",
                                    color = DangerRed,
                                    fontSize = TextSize.caption,
                                    fontFamily = MonoFont,
                                )
                                if (ch.reverted) {
                                    Badge(text = "Đã bỏ sửa")
                                }
                            }
                        }

                        if (!ch.reverted && sessionId.isNotBlank() && ch.changeId.isNotBlank()) {
                            Spacer(Modifier.width(8.dp))
                            AppButton(
                                label = "Bỏ sửa",
                                onClick = {
                                    if (revertingId != null) return@AppButton
                                    revertingId = ch.changeId
                                    revertError = null
                                    scope.launch {
                                        val res = withContext(Dispatchers.IO) {
                                            DaemonApi.revertFileChange(
                                                baseUrl = daemonUrl,
                                                token = daemonToken,
                                                sessionId = sessionId,
                                                changeId = ch.changeId,
                                            )
                                        }
                                        revertingId = null
                                        res.onSuccess {
                                            onChangeReverted(ch.changeId)
                                        }.onFailure { err ->
                                            revertError = "Không bỏ sửa được $displayPath: ${err.message}"
                                        }
                                    }
                                },
                                kind = ButtonKind.Ghost,
                                icon = Ic.UNDO,
                                compact = true,
                                loading = revertingId == ch.changeId,
                            )
                        }
                    }
                }
            }
        }
    }
}
