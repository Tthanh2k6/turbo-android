package vn.trungthanh.turboandroid

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Thẻ "Đã sửa N tệp" thu gọn/mở rộng cho mỗi lượt chạy của Agent trong màn hình Chat (SPEC_V5 Mục 7).
 * Liệt kê từng tệp kèm +a −r, chạm để mở trình xem Unified Diff (tái sử dụng bộ phân tích diff của GitScreen),
 * kèm 2 nút "Hoàn tác thay đổi này" và "Mở trong Tệp". Khi daemon trả 409 thì hiển thị diff hiện tại.
 */
@Composable
fun FileChangesCard(
    item: TimelineItem.TurnFileChanges,
    sessionId: String,
    sessionCwd: String,
    daemonUrl: String,
    daemonToken: String,
    onChangeReverted: (changeId: String) -> Unit,
    onOpenFileInExplorer: (fullFilePath: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    var expanded by rememberSaveable(item.id) { mutableStateOf(true) }
    var activeDiffChange by remember { mutableStateOf<AgentFileChangeItem?>(null) }
    var revertingChangeId by remember { mutableStateOf<String?>(null) }
    var cardNotice by remember { mutableStateOf<String?>(null) }
    var cardError by remember { mutableStateOf<String?>(null) }

    // Lưu diff hiện tại khi gặp xung đột 409 theo changeId
    val conflict409DiffByChange = remember { mutableStateMapOf<String, String>() }
    val conflict409MsgByChange = remember { mutableStateMapOf<String, String>() }

    val distinctFileCount = remember(item.changes) {
        item.changes.map { it.path }.distinct().size.coerceAtLeast(1)
    }
    val totalAdded = remember(item.changes) { item.changes.sumOf { it.added } }
    val totalRemoved = remember(item.changes) { item.changes.sumOf { it.removed } }

    fun resolveFullFilePath(rawPath: String): String {
        val clean = rawPath.trim()
        val base = sessionCwd.trim().trimEnd('/').ifEmpty { "/home/thanh" }
        return if (clean.startsWith("/")) clean else "$base/${clean.trimStart('/')}"
    }

    fun resolveRelativeFilePath(rawPath: String): String {
        val clean = rawPath.trim()
        val base = sessionCwd.trim().trimEnd('/')
        return if (base.isNotEmpty() && clean.startsWith("$base/")) {
            clean.removePrefix("$base/")
        } else {
            clean
        }
    }

    fun performRevert(change: AgentFileChangeItem, openViewerOn409: Boolean = true) {
        if (revertingChangeId != null || change.reverted || sessionId.isBlank()) return
        revertingChangeId = change.changeId
        cardError = null
        cardNotice = null

        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.revertFileChange(
                    baseUrl = daemonUrl,
                    token = daemonToken,
                    sessionId = sessionId,
                    changeId = change.changeId,
                )
            }
            res.onSuccess { revertRes ->
                if (revertRes.conflict409) {
                    var currentDiff = revertRes.currentDiff
                    if (currentDiff.isBlank()) {
                        val rel = resolveRelativeFilePath(change.path)
                        currentDiff = withContext(Dispatchers.IO) {
                            DaemonApi.fetchGitDiff(
                                baseUrl = daemonUrl,
                                token = daemonToken,
                                repo = sessionCwd.ifBlank { "/home/thanh" },
                                path = rel,
                                staged = false,
                            ).getOrDefault("")
                        }
                    }
                    conflict409DiffByChange[change.changeId] = currentDiff.ifBlank { change.diff }
                    conflict409MsgByChange[change.changeId] = revertRes.message.ifBlank {
                        "Tệp đã có thay đổi mới sau lượt sửa này (HTTP 409). Đang hiển thị diff hiện tại."
                    }
                    revertingChangeId = null
                    if (openViewerOn409) {
                        activeDiffChange = change
                    }
                } else if (revertRes.ok) {
                    revertingChangeId = null
                    conflict409DiffByChange.remove(change.changeId)
                    conflict409MsgByChange.remove(change.changeId)
                    onChangeReverted(change.changeId)
                    if (activeDiffChange?.changeId == change.changeId) {
                        activeDiffChange = change.copy(reverted = true)
                    }
                    val shortName = change.path.substringAfterLast('/')
                    cardNotice = "Đã hoàn tác thay đổi trên $shortName"
                }
            }.onFailure { err ->
                revertingChangeId = null
                cardError = "Hoàn tác thất bại: ${err.message}"
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .surfaceCard(
                radius = CardRadius,
                bg = CardSurface,
                borderColor = ClaudeAmber.copy(alpha = 0.42f),
            )
            .padding(horizontal = 14.dp, vertical = 11.dp),
    ) {
        // Header: "Đã sửa N tệp" + tổng +a / -r + nút thu gọn/mở rộng
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable { expanded = !expanded }
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconTile(
                d = Ic.CODE,
                color = ClaudeAmber,
                boxSize = 32.dp,
                radius = 9.dp,
                iconSize = 16.dp,
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "Đã sửa $distinctFileCount tệp",
                        color = TextPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    if (item.changes.size > distinctFileCount) {
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "· ${item.changes.size} lượt sửa",
                            color = TextMuted,
                            fontSize = 11.5.sp,
                            fontFamily = FontFamily.Monospace,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                        )
                    }
                }
                Text(
                    text = "Chạm vào tệp để xem diff chi tiết hoặc hoàn tác về bản chụp trước khi sửa",
                    color = TextMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Spacer(Modifier.width(8.dp))

            // Tổng +added / −removed của cả lượt
            DiffStatPill(added = totalAdded, removed = totalRemoved)

            Spacer(Modifier.width(8.dp))
            LineIcon(
                d = if (expanded) Ic.CHEVRON_DOWN else Ic.CHEVRON_RIGHT,
                color = TextMuted,
                size = 15.dp,
            )
        }

        if (cardNotice != null) {
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .surfaceCard(
                        radius = 9.dp,
                        bg = StatusGreen.copy(alpha = 0.12f),
                        borderColor = StatusGreen.copy(alpha = 0.4f),
                    )
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LineIcon(Ic.CHECK, StatusGreen, size = 14.dp, stroke = 2.1.dp)
                Spacer(Modifier.width(7.dp))
                Text(
                    text = cardNotice.orEmpty(),
                    color = StatusGreen,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "Đóng",
                    color = TextSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.clickable { cardNotice = null },
                )
            }
        }

        if (cardError != null) {
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .surfaceCard(
                        radius = 9.dp,
                        bg = DangerRed.copy(alpha = 0.12f),
                        borderColor = DangerRed.copy(alpha = 0.4f),
                    )
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LineIcon(Ic.SHIELD_ALERT, DangerRed, size = 14.dp)
                Spacer(Modifier.width(7.dp))
                Text(
                    text = cardError.orEmpty(),
                    color = DangerRed,
                    fontSize = 12.sp,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "Đóng",
                    color = TextSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.clickable { cardError = null },
                )
            }
        }

        if (expanded) {
            Spacer(Modifier.height(9.dp))
            HDivider()
            Spacer(Modifier.height(8.dp))

            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                item.changes.forEach { change ->
                    val relPath = resolveRelativeFilePath(change.path)
                    val fileName = relPath.substringAfterLast('/')
                    val dirPrefix = relPath.substringBeforeLast('/', "")
                    val (fileIcon, fileTint) = fileIconAndTintFor(fileName, "file")
                    val isReverting = revertingChangeId == change.changeId
                    val has409 = conflict409DiffByChange.containsKey(change.changeId)

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .surfaceCard(
                                radius = 10.dp,
                                bg = CodeSurface,
                                borderColor = when {
                                    has409 -> StatusAmber.copy(alpha = 0.55f)
                                    change.reverted -> Hairline
                                    else -> Hairline
                                },
                            )
                            .clickable { activeDiffChange = change }
                            .padding(horizontal = 11.dp, vertical = 9.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            LineIcon(fileIcon, fileTint, size = 16.dp)
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = fileName,
                                        color = if (change.reverted) TextMuted else TextPrimary,
                                        fontSize = 13.sp,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (change.tool.isNotBlank()) {
                                        Spacer(Modifier.width(6.dp))
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(5.dp))
                                                .background(ElevatedSurface)
                                                .padding(horizontal = 6.dp, vertical = 1.dp),
                                        ) {
                                            Text(
                                                text = change.tool.removePrefix("mcp__android__"),
                                                color = TextSecondary,
                                                fontSize = 9.5.sp,
                                                fontFamily = FontFamily.Monospace,
                                                fontWeight = FontWeight.SemiBold,
                                            )
                                        }
                                    }
                                    if (change.reverted) {
                                        Spacer(Modifier.width(6.dp))
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(5.dp))
                                                .background(StatusAmber.copy(alpha = 0.16f))
                                                .padding(horizontal = 6.dp, vertical = 1.dp),
                                        ) {
                                            Text(
                                                text = "Đã hoàn tác",
                                                color = StatusAmber,
                                                fontSize = 9.5.sp,
                                                fontWeight = FontWeight.Bold,
                                            )
                                        }
                                    } else if (has409) {
                                        Spacer(Modifier.width(6.dp))
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(5.dp))
                                                .background(DangerRed.copy(alpha = 0.16f))
                                                .padding(horizontal = 6.dp, vertical = 1.dp),
                                        ) {
                                            Text(
                                                text = "409 · Có thay đổi mới",
                                                color = DangerRed,
                                                fontSize = 9.5.sp,
                                                fontWeight = FontWeight.Bold,
                                            )
                                        }
                                    }
                                }
                                if (dirPrefix.isNotEmpty()) {
                                    Text(
                                        text = dirPrefix,
                                        color = TextMuted,
                                        fontSize = 10.5.sp,
                                        fontFamily = FontFamily.Monospace,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }

                            Spacer(Modifier.width(8.dp))
                            DiffStatPill(added = change.added, removed = change.removed)
                        }

                        Spacer(Modifier.height(8.dp))

                        // Hàng nút thao tác trực tiếp trên từng tệp: Xem diff | Hoàn tác thay đổi này | Mở trong Tệp
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            FileChangeActionChip(
                                label = if (has409) "Xem diff hiện tại (409)" else "Xem diff",
                                icon = Ic.EYE,
                                tint = if (has409) StatusAmber else ClaudeAmber,
                                onClick = { activeDiffChange = change },
                            )

                            FileChangeActionChip(
                                label = when {
                                    change.reverted -> "Đã hoàn tác"
                                    isReverting -> "Đang hoàn tác…"
                                    else -> "Hoàn tác thay đổi này"
                                },
                                icon = Ic.UNDO,
                                tint = if (change.reverted) TextMuted else DangerRed,
                                enabled = !change.reverted && !isReverting,
                                loading = isReverting,
                                onClick = { performRevert(change, openViewerOn409 = true) },
                            )

                            FileChangeActionChip(
                                label = "Mở trong Tệp",
                                icon = Ic.FOLDER,
                                tint = GeminiBlue,
                                onClick = {
                                    onOpenFileInExplorer(resolveFullFilePath(change.path))
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    val currentViewing = activeDiffChange?.let { viewing ->
        item.changes.find { it.changeId == viewing.changeId } ?: viewing
    }
    if (currentViewing != null) {
        val conflictDiff = conflict409DiffByChange[currentViewing.changeId]
        val conflictMsg = conflict409MsgByChange[currentViewing.changeId]
        AgentFileChangeDiffDialog(
            change = currentViewing,
            relativePath = resolveRelativeFilePath(currentViewing.path),
            reverting = revertingChangeId == currentViewing.changeId,
            conflict409Diff = conflictDiff,
            conflict409Message = conflictMsg,
            onRevert = { performRevert(currentViewing, openViewerOn409 = true) },
            onOpenInExplorer = {
                activeDiffChange = null
                onOpenFileInExplorer(resolveFullFilePath(currentViewing.path))
            },
            onDismiss = { activeDiffChange = null },
        )
    }
}

@Composable
private fun DiffStatPill(
    added: Int,
    removed: Int,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(PanelBg)
            .border(1.dp, Hairline, RoundedCornerShape(6.dp))
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "+$added",
            color = StatusGreen,
            fontSize = 11.5.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            style = TextStyle(fontFeatureSettings = "tnum"),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = "−$removed",
            color = DangerRed,
            fontSize = 11.5.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            style = TextStyle(fontFeatureSettings = "tnum"),
        )
    }
}

@Composable
private fun FileChangeActionChip(
    label: String,
    icon: String,
    tint: Color,
    enabled: Boolean = true,
    loading: Boolean = false,
    onClick: () -> Unit,
) {
    val effectiveTint = if (enabled) tint else TextMuted
    Row(
        modifier = Modifier
            .height(28.dp)
            .surfaceCard(
                radius = 7.dp,
                bg = if (enabled) effectiveTint.copy(alpha = 0.13f) else PanelBg,
                borderColor = if (enabled) effectiveTint.copy(alpha = 0.42f) else Hairline,
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (loading) {
            SpinningRing(color = effectiveTint, size = 12.dp, stroke = 1.7.dp)
        } else {
            LineIcon(icon, effectiveTint, size = 12.dp)
        }
        Spacer(Modifier.width(5.dp))
        Text(
            text = label,
            color = effectiveTint,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

/**
 * Hộp thoại xem Unified Diff của tệp được Agent sửa (tái sử dụng bộ phân tích và hiển thị diff của GitScreen).
 * Có nút "Hoàn tác thay đổi này" và "Mở trong Tệp". Khi gặp lỗi 409 thì hiển thị ngay diff hiện tại.
 */
@Composable
fun AgentFileChangeDiffDialog(
    change: AgentFileChangeItem,
    relativePath: String,
    reverting: Boolean,
    conflict409Diff: String?,
    conflict409Message: String?,
    onRevert: () -> Unit,
    onOpenInExplorer: () -> Unit,
    onDismiss: () -> Unit,
) {
    val has409 = conflict409Diff != null
    var showOriginalWhen409 by rememberSaveable(change.changeId, has409) { mutableStateOf(false) }

    val activeDiffText = if (has409 && !showOriginalWhen409) {
        conflict409Diff.orEmpty()
    } else {
        change.diff
    }

    val parsedLines = remember(activeDiffText) { parseUnifiedDiff(activeDiffText) }
    val addedCount = remember(parsedLines, change.added, has409, showOriginalWhen409) {
        if (!has409 || showOriginalWhen409) {
            if (parsedLines.isNotEmpty()) parsedLines.count { it.kind == "add" } else change.added
        } else {
            parsedLines.count { it.kind == "add" }
        }
    }
    val removedCount = remember(parsedLines, change.removed, has409, showOriginalWhen409) {
        if (!has409 || showOriginalWhen409) {
            if (parsedLines.isNotEmpty()) parsedLines.count { it.kind == "del" } else change.removed
        } else {
            parsedLines.count { it.kind == "del" }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.72f))
                .padding(horizontal = 18.dp, vertical = 20.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 920.dp)
                    .fillMaxWidth()
                    .fillMaxHeight(0.92f)
                    .surfaceCard(
                        radius = 18.dp,
                        bg = PanelBg,
                        borderColor = if (has409) StatusAmber.copy(alpha = 0.6f) else ClaudeAmber.copy(alpha = 0.5f),
                    ),
            ) {
                // Thanh tiêu đề Diff Viewer
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(CardSurface)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconTile(
                        d = Ic.CODE,
                        color = if (has409) StatusAmber else ClaudeAmber,
                        boxSize = 36.dp,
                        radius = 10.dp,
                        iconSize = 18.dp,
                    )
                    Spacer(Modifier.width(11.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = relativePath,
                            color = TextPrimary,
                            fontSize = 14.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val subLabel = buildString {
                            if (change.tool.isNotBlank()) append("Công cụ: ${change.tool} · ")
                            append("Mã chụp: ${change.changeId.take(12)}")
                            if (change.reverted) append(" · Đã hoàn tác")
                        }
                        Text(
                            text = subLabel,
                            color = if (change.reverted) StatusAmber else TextMuted,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    Spacer(Modifier.width(8.dp))
                    DiffStatPill(added = addedCount, removed = removedCount)

                    Spacer(Modifier.width(10.dp))
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .surfaceCard(radius = 9.dp, bg = ElevatedSurface)
                            .clickable(onClick = onDismiss),
                        contentAlignment = Alignment.Center,
                    ) {
                        LineIcon(Ic.CLOSE, TextPrimary, size = 16.dp)
                    }
                }
                HDivider()

                // Thanh nút hành động: "Hoàn tác thay đổi này" và "Mở trong Tệp"
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(PanelBg)
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val canRevert = !change.reverted && !reverting
                    Row(
                        modifier = Modifier
                            .height(38.dp)
                            .surfaceCard(
                                radius = 10.dp,
                                bg = if (canRevert) DangerRed.copy(alpha = 0.15f) else CardSurface,
                                borderColor = if (canRevert) DangerRed.copy(alpha = 0.5f) else Hairline,
                            )
                            .clickable(enabled = canRevert, onClick = onRevert)
                            .padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (reverting) {
                            SpinningRing(color = DangerRed, size = 14.dp, stroke = 1.9.dp)
                        } else {
                            LineIcon(
                                d = if (change.reverted) Ic.CHECK else Ic.UNDO,
                                color = if (canRevert) DangerRed else StatusAmber,
                                size = 15.dp,
                                stroke = 2.1.dp,
                            )
                        }
                        Spacer(Modifier.width(7.dp))
                        Text(
                            text = when {
                                change.reverted -> "Đã hoàn tác thay đổi này"
                                reverting -> "Đang hoàn tác…"
                                else -> "Hoàn tác thay đổi này"
                            },
                            color = if (canRevert) DangerRed else TextSecondary,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }

                    Row(
                        modifier = Modifier
                            .height(38.dp)
                            .surfaceCard(
                                radius = 10.dp,
                                bg = ClaudeAmber.copy(alpha = 0.15f),
                                borderColor = ClaudeAmber.copy(alpha = 0.5f),
                            )
                            .clickable(onClick = onOpenInExplorer)
                            .padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LineIcon(Ic.FOLDER, ClaudeAmber, size = 15.dp)
                        Spacer(Modifier.width(7.dp))
                        Text(
                            text = "Mở trong Tệp",
                            color = ClaudeAmber,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }

                    if (has409) {
                        Row(
                            modifier = Modifier
                                .height(38.dp)
                                .surfaceCard(
                                    radius = 10.dp,
                                    bg = ElevatedSurface,
                                    borderColor = StatusAmber.copy(alpha = 0.5f),
                                )
                                .clickable { showOriginalWhen409 = !showOriginalWhen409 }
                                .padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            LineIcon(Ic.REFRESH, StatusAmber, size = 14.dp)
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = if (showOriginalWhen409) "Xem diff hiện tại (409)" else "Xem diff lượt sửa gốc",
                                color = StatusAmber,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
                HDivider()

                // Cảnh báo xung đột 409 kèm diff hiện tại
                if (has409) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(StatusAmber.copy(alpha = 0.14f))
                            .padding(horizontal = 16.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LineIcon(Ic.SHIELD_ALERT, StatusAmber, size = 16.dp)
                        Spacer(Modifier.width(9.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = "Không thể hoàn tác tự động (HTTP 409 — Tệp đã thay đổi sau bản chụp)",
                                color = StatusAmber,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = conflict409Message ?: "Tệp không còn khớp với nội dung ngay sau lượt sửa. Dưới đây là diff hiện tại của tệp.",
                                color = TextSecondary,
                                fontSize = 11.5.sp,
                            )
                        }
                    }
                    HDivider()
                }

                // Khung hiển thị Unified Diff (tái sử dụng bộ dựng dòng diff của GitScreen)
                UnifiedDiffLinesRenderer(
                    parsedLines = parsedLines,
                    emptyMessage = "Không có khác biệt văn bản hoặc diff trống.",
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
            }
        }
    }
}

/**
 * Bộ hiển thị danh sách dòng Unified Diff dùng chung định dạng với GitScreen (cột số dòng cũ/mới,
 * màu xanh cho dòng thêm +, màu đỏ cho dòng xoá -, màu xanh lam cho tiêu đề hunk @@, cuộn ngang).
 */
@Composable
fun UnifiedDiffLinesRenderer(
    parsedLines: List<ParsedDiffLine>,
    emptyMessage: String = "Không có khác biệt văn bản",
    modifier: Modifier = Modifier,
) {
    if (parsedLines.isEmpty()) {
        Box(
            modifier = modifier.background(CodeSurface),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = emptyMessage,
                color = TextMuted,
                fontSize = 13.sp,
            )
        }
        return
    }

    val hScroll = rememberScrollState()
    LazyColumn(
        modifier = modifier.background(CodeSurface),
        contentPadding = PaddingValues(vertical = 8.dp),
    ) {
        itemsIndexed(parsedLines, key = { idx, _ -> idx }) { _, dLine ->
            val rowBg = when (dLine.kind) {
                "add" -> StatusGreen.copy(alpha = 0.14f)
                "del" -> DangerRed.copy(alpha = 0.14f)
                "hunk" -> GeminiBlue.copy(alpha = 0.14f)
                "meta" -> PanelBg
                else -> Color.Transparent
            }
            val textColor = when (dLine.kind) {
                "add" -> StatusGreen
                "del" -> DangerRed
                "hunk" -> GeminiBlue
                "meta" -> TextMuted
                else -> TextPrimary
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(rowBg)
                    .padding(vertical = 1.5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = dLine.oldLineNum?.toString().orEmpty().padStart(4, ' '),
                    color = TextMuted,
                    fontSize = 11.5.sp,
                    fontFamily = FontFamily.Monospace,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                    modifier = Modifier.width(38.dp).padding(end = 4.dp),
                )
                Text(
                    text = dLine.newLineNum?.toString().orEmpty().padStart(4, ' '),
                    color = TextMuted,
                    fontSize = 11.5.sp,
                    fontFamily = FontFamily.Monospace,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                    modifier = Modifier.width(38.dp).padding(end = 6.dp),
                )
                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .height(18.dp)
                        .background(Hairline),
                )
                Text(
                    text = dLine.raw,
                    color = textColor,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = if (dLine.kind == "hunk") FontWeight.Bold else FontWeight.Normal,
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(hScroll)
                        .padding(horizontal = 10.dp),
                )
            }
        }
    }
}
