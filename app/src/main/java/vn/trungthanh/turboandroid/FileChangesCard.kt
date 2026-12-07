package vn.trungthanh.turboandroid

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Thẻ "Đã sửa N tệp" thu gọn/mở rộng cho mỗi lượt chạy của Agent trong màn hình Chat (SPEC_V5 Mục 7).
 * Mỗi tệp một dòng với tổng +a −r và nút mở trong Tệp. Tệp một lượt sửa: chạm xem Unified Diff, "Bỏ sửa
 * này" ngay trên dòng. Tệp nhiều lượt sửa: chạm mở danh sách lượt, mỗi lượt có diff và "Bỏ sửa này"
 * riêng. Khi daemon trả 409 thì hiển thị diff hiện tại.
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
    // Gom các lượt sửa theo tệp (giữ thứ tự tệp xuất hiện đầu tiên, các lượt theo thứ tự cũ)
    val fileGroups = remember(item.changes, sessionCwd) {
        val base = sessionCwd.trim().trimEnd('/')
        item.changes
            .groupBy { change ->
                val clean = change.path.trim()
                if (base.isNotEmpty() && clean.startsWith("$base/")) clean.removePrefix("$base/") else clean
            }
            .map { (relPath, edits) -> FileEditGroup(relPath, edits) }
    }
    val distinctFileCount = fileGroups.size.coerceAtLeast(1)
    // Lượt sửa nhiều tệp (> 5) mở ở dạng thu gọn để không chiếm cả màn chat
    var expanded by rememberSaveable(item.id) { mutableStateOf(distinctFileCount <= 5) }
    // Tệp có nhiều lượt sửa đang mở danh sách lượt (đường dẫn nối bằng '\n' để Bundle giữ được)
    var expandedFilesKey by rememberSaveable(item.id) { mutableStateOf("") }
    val expandedFiles = remember(expandedFilesKey) {
        expandedFilesKey.split('\n').filter { it.isNotEmpty() }.toSet()
    }
    fun toggleFileExpanded(relPath: String) {
        val next = if (relPath in expandedFiles) expandedFiles - relPath else expandedFiles + relPath
        expandedFilesKey = next.joinToString("\n")
    }
    var activeDiffChange by remember { mutableStateOf<AgentFileChangeItem?>(null) }
    var revertingChangeId by remember { mutableStateOf<String?>(null) }
    var cardNotice by remember { mutableStateOf<String?>(null) }

    // Lưu diff hiện tại khi gặp xung đột 409 theo changeId
    val conflict409DiffByChange = remember { mutableStateMapOf<String, String>() }
    val conflict409MsgByChange = remember { mutableStateMapOf<String, String>() }
    // Lỗi hoàn tác theo changeId: hiện ngay dưới dòng tệp (và trong hộp diff), kèm "Thử lại"
    val revertErrorByChange = remember { mutableStateMapOf<String, String>() }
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
        revertErrorByChange.remove(change.changeId)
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
                        "Tệp đã có thay đổi mới sau lượt sửa này. Đang hiển thị diff hiện tại."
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
                    cardNotice = "Đã bỏ sửa trên $shortName"
                } else {
                    revertingChangeId = null
                    revertErrorByChange[change.changeId] = "Không bỏ sửa được: " +
                        revertRes.message.ifBlank { "máy chủ không xác nhận" }
                }
            }.onFailure { err ->
                revertingChangeId = null
                revertErrorByChange[change.changeId] = "Không bỏ sửa được: " +
                    (err.message?.takeIf { it.isNotBlank() } ?: "lỗi kết nối")
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .surfaceCard()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        // Đầu thẻ: "Đã sửa N tệp" + tổng +a / −r + mũi tên thu gọn/mở rộng
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(40.dp)
                .clip(RoundedCornerShape(Radius.md))
                .clickable { expanded = !expanded },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LineIcon(Ic.CODE, TextSecondary, size = 18.dp)
            Spacer(Modifier.width(10.dp))
            Text(
                text = "Đã sửa $distinctFileCount tệp",
                color = TextPrimary,
                fontSize = TextSize.body,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
            if (item.changes.size > distinctFileCount) {
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "${item.changes.size} lượt sửa",
                    color = TextMuted,
                    fontSize = TextSize.caption,
                    maxLines = 1,
                    style = AppTextStyle.copy(fontFeatureSettings = "tnum"),
                )
            }
            Spacer(Modifier.weight(1f))

            // Tổng +added / −removed của cả lượt
            DiffCounts(added = totalAdded, removed = totalRemoved)

            Spacer(Modifier.width(8.dp))
            LineIcon(
                d = if (expanded) Ic.CHEVRON_DOWN else Ic.CHEVRON_RIGHT,
                color = TextMuted,
                size = 16.dp,
            )
        }

        if (cardNotice != null) {
            InlineNotice(
                text = cardNotice.orEmpty(),
                kind = NoticeKind.Success,
                onDismiss = { cardNotice = null },
            )
        }

        if (expanded) {
            Spacer(Modifier.height(4.dp))
            HDivider()
            Spacer(Modifier.height(4.dp))

            fileGroups.forEach { group ->
                val relPath = group.relPath
                val fileName = relPath.substringAfterLast('/')
                val dirPrefix = relPath.substringBeforeLast('/', "")
                val (fileIcon, _) = fileIconAndTintFor(fileName, "file")
                // Một lượt sửa: dòng tệp làm như cũ (chạm xem diff, bỏ sửa ngay trên dòng).
                // Nhiều lượt: daemon chỉ bỏ được từng lượt (khôi phục ảnh chụp trước lượt đó, 409 nếu
                // tệp đã khác), nên bỏ sửa nằm ở từng lượt trong danh sách mở ra.
                val single = group.edits.singleOrNull()
                val fileExpanded = single == null && relPath in expandedFiles
                val allReverted = group.edits.all { it.reverted }
                val any409 = group.edits.any { conflict409DiffByChange.containsKey(it.changeId) }
                val fullPath = resolveFullFilePath(group.edits.first().path)

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 44.dp)
                        .clip(RoundedCornerShape(Radius.md))
                        .clickable(
                            onClickLabel = when {
                                single != null -> "Xem diff"
                                fileExpanded -> "Ẩn các lượt sửa"
                                else -> "Xem các lượt sửa"
                            },
                            role = Role.Button,
                        ) {
                            if (single != null) activeDiffChange = single else toggleFileExpanded(relPath)
                        }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LineIcon(fileIcon, if (allReverted) TextMuted else TextSecondary, size = 18.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = fileName,
                                color = if (allReverted) TextMuted else TextPrimary,
                                fontSize = TextSize.body,
                                lineHeight = 20.sp,
                                fontFamily = MonoFont,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            // Tên công cụ (Edit/Write) chỉ hiện trong hộp diff, không lặp ở mỗi dòng
                            if (allReverted) {
                                Badge(text = "Đã bỏ sửa")
                            } else if (any409) {
                                Badge(text = "Tệp đã đổi", color = StatusAmber)
                            }
                        }
                        if (dirPrefix.isNotEmpty() || single == null) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (dirPrefix.isNotEmpty()) {
                                    Text(
                                        text = dirPrefix,
                                        color = TextMuted,
                                        fontSize = TextSize.caption,
                                        lineHeight = 16.sp,
                                        fontFamily = MonoFont,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false),
                                    )
                                }
                                if (single == null) {
                                    Text(
                                        text = (if (dirPrefix.isNotEmpty()) " · " else "") +
                                            "${group.edits.size} lượt sửa",
                                        color = TextMuted,
                                        fontSize = TextSize.caption,
                                        lineHeight = 16.sp,
                                        maxLines = 1,
                                        style = AppTextStyle.copy(fontFeatureSettings = "tnum"),
                                    )
                                }
                            }
                        }
                    }

                    Spacer(Modifier.width(12.dp))
                    DiffCounts(added = group.added, removed = group.removed)
                    Spacer(Modifier.width(8.dp))

                    if (single != null && !single.reverted) {
                        // Hai chạm: lần đầu đổi thành "Xác nhận bỏ sửa" (4 giây), lần hai mới ghi đĩa
                        RevertConfirmButton(
                            reverting = revertingChangeId == single.changeId,
                            onConfirmed = { performRevert(single, openViewerOn409 = true) },
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                    AppIconButton(
                        icon = Ic.FOLDER,
                        onClick = { onOpenFileInExplorer(fullPath) },
                        size = 40.dp,
                        iconSize = 18.dp,
                        contentDescription = "Mở $fileName trong Tệp",
                    )
                    if (single == null) {
                        Spacer(Modifier.width(4.dp))
                        LineIcon(
                            d = if (fileExpanded) Ic.CHEVRON_DOWN else Ic.CHEVRON_RIGHT,
                            color = TextMuted,
                            size = 16.dp,
                        )
                    }
                }
                if (single != null) {
                    RevertErrorNotice(
                        error = revertErrorByChange[single.changeId],
                        reverting = revertingChangeId == single.changeId,
                        onDismiss = { revertErrorByChange.remove(single.changeId) },
                        onRetry = { performRevert(single, openViewerOn409 = true) },
                        startPadding = 28.dp,
                    )
                }

                if (fileExpanded) {
                    group.edits.forEachIndexed { index, change ->
                        val isReverting = revertingChangeId == change.changeId
                        val has409 = conflict409DiffByChange.containsKey(change.changeId)
                        val detail = remember(change.ts, change.tool) {
                            listOfNotNull(
                                formatEditClock(change.ts),
                                change.tool.removePrefix("mcp__android__").takeIf { it.isNotBlank() },
                            ).joinToString(" · ")
                        }
                        // Một lượt sửa: chạm cả dòng xem diff của lượt đó
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 28.dp)
                                .heightIn(min = 44.dp)
                                .clip(RoundedCornerShape(Radius.md))
                                .clickable(onClickLabel = "Xem diff", role = Role.Button) {
                                    activeDiffChange = change
                                }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = "Lượt sửa ${index + 1}",
                                        color = if (change.reverted) TextMuted else TextPrimary,
                                        fontSize = TextSize.body,
                                        lineHeight = 20.sp,
                                        maxLines = 1,
                                        style = AppTextStyle.copy(fontFeatureSettings = "tnum"),
                                    )
                                    if (change.reverted) {
                                        Badge(text = "Đã bỏ sửa")
                                    } else if (has409) {
                                        Badge(text = "Tệp đã đổi", color = StatusAmber)
                                    }
                                }
                                if (detail.isNotEmpty()) {
                                    Text(
                                        text = detail,
                                        color = TextMuted,
                                        fontSize = TextSize.caption,
                                        lineHeight = 16.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            Spacer(Modifier.width(12.dp))
                            DiffCounts(added = change.added, removed = change.removed)
                            if (!change.reverted) {
                                Spacer(Modifier.width(8.dp))
                                RevertConfirmButton(
                                    reverting = isReverting,
                                    onConfirmed = { performRevert(change, openViewerOn409 = true) },
                                )
                            }
                        }
                        RevertErrorNotice(
                            error = revertErrorByChange[change.changeId],
                            reverting = isReverting,
                            onDismiss = { revertErrorByChange.remove(change.changeId) },
                            onRetry = { performRevert(change, openViewerOn409 = true) },
                            startPadding = 28.dp,
                        )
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
            revertError = revertErrorByChange[currentViewing.changeId],
            onOpenInExplorer = {
                activeDiffChange = null
                onOpenFileInExplorer(resolveFullFilePath(currentViewing.path))
            },
            onDismiss = { activeDiffChange = null },
        )
    }
}

/** Các lượt sửa của một tệp trong lượt chạy, theo thứ tự cũ. */
private data class FileEditGroup(
    val relPath: String,
    val edits: List<AgentFileChangeItem>,
) {
    val added: Int = edits.sumOf { it.added }
    val removed: Int = edits.sumOf { it.removed }
}

/** Giờ "HH:mm" của một lượt sửa; không đọc được thì null. */
private fun formatEditClock(ts: String): String? {
    if (ts.isBlank()) return null
    val ms = parseIsoMillis(ts.trim()) ?: return null
    return java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date(ms))
}

/** Lỗi bỏ sửa ngay dưới dòng, kèm "Thử lại". */
@Composable
private fun RevertErrorNotice(
    error: String?,
    reverting: Boolean,
    onDismiss: () -> Unit,
    onRetry: () -> Unit,
    startPadding: Dp,
) {
    if (error == null) return
    InlineNotice(
        text = error,
        kind = NoticeKind.Error,
        onDismiss = onDismiss,
        modifier = Modifier.padding(start = startPadding, bottom = 4.dp),
        action = {
            AppButton(
                label = "Thử lại",
                onClick = onRetry,
                kind = ButtonKind.Ghost,
                compact = true,
                loading = reverting,
            )
        },
    )
}

/** Số dòng thêm/xoá: chữ trần, xanh cho thêm, đỏ cho xoá. */
@Composable
private fun DiffCounts(
    added: Int,
    removed: Int,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = "+$added",
            color = StatusGreen,
            fontSize = TextSize.caption,
            fontFamily = MonoFont,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
        Text(
            text = "−$removed",
            color = DangerRed,
            fontSize = TextSize.caption,
            fontFamily = MonoFont,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
    }
}

/**
 * Nút "Bỏ sửa này" hai chạm: chạm lần đầu đổi thành "Xác nhận bỏ sửa" (Danger) trong 4 giây,
 * chạm lần hai mới gọi [onConfirmed]. Hết 4 giây không chạm thì trở lại như cũ.
 */
@Composable
private fun RevertConfirmButton(
    reverting: Boolean,
    onConfirmed: () -> Unit,
    compact: Boolean = true,
) {
    var armed by remember { mutableStateOf(false) }
    LaunchedEffect(armed) {
        if (armed) {
            delay(4_000)
            armed = false
        }
    }
    LaunchedEffect(reverting) {
        if (reverting) armed = false
    }
    AppButton(
        label = if (armed) "Xác nhận bỏ sửa" else "Bỏ sửa này",
        onClick = {
            if (armed) {
                armed = false
                onConfirmed()
            } else {
                armed = true
            }
        },
        kind = if (armed) ButtonKind.Danger else ButtonKind.Ghost,
        icon = Ic.UNDO,
        compact = compact,
        loading = reverting,
    )
}

/**
 * Hộp thoại xem Unified Diff của tệp được Agent sửa (tái sử dụng bộ phân tích và hiển thị diff của GitScreen).
 * Có nút "Bỏ sửa này" và "Mở trong Tệp". Khi gặp lỗi 409 thì hiển thị ngay diff hiện tại.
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
    revertError: String? = null,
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

    AppDialog(
        title = relativePath.substringAfterLast('/'),
        onDismiss = onDismiss,
        maxWidth = 920.dp,
        actions = {
            AppButton(label = "Đóng", onClick = onDismiss, kind = ButtonKind.Ghost)
            AppButton(
                label = "Mở trong Tệp",
                onClick = onOpenInExplorer,
                kind = ButtonKind.Ghost,
                icon = Ic.FOLDER,
            )
            if (change.reverted) {
                AppButton(
                    label = "Đã bỏ sửa",
                    onClick = {},
                    kind = ButtonKind.Ghost,
                    icon = Ic.CHECK,
                    enabled = false,
                )
            } else {
                // Hai chạm như trên dòng tệp: "Bỏ sửa này" → "Xác nhận bỏ sửa" → ghi đĩa
                RevertConfirmButton(reverting = reverting, onConfirmed = onRevert, compact = false)
            }
        },
    ) {
        // Đường dẫn, công cụ đã sửa và số dòng thêm/xoá
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = relativePath,
                color = TextMuted,
                fontSize = TextSize.caption,
                fontFamily = MonoFont,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (change.tool.isNotBlank()) {
                Badge(text = change.tool.removePrefix("mcp__android__"), mono = true)
            }
            DiffCounts(added = addedCount, removed = removedCount)
        }

        if (revertError != null) {
            Spacer(Modifier.height(12.dp))
            InlineNotice(
                text = revertError,
                kind = NoticeKind.Error,
                action = {
                    AppButton(
                        label = "Thử lại",
                        onClick = onRevert,
                        kind = ButtonKind.Ghost,
                        compact = true,
                        loading = reverting,
                    )
                },
            )
        }

        // Cảnh báo xung đột 409 kèm lựa chọn xem diff hiện tại hay diff của lượt sửa
        if (has409) {
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LineIcon(Ic.SHIELD_ALERT, StatusAmber, size = 18.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "Không bỏ sửa được",
                        color = TextPrimary,
                        fontSize = TextSize.body,
                        lineHeight = 20.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = conflict409Message
                            ?: "Tệp đã đổi sau lượt sửa này. Bên dưới là diff hiện tại.",
                        color = TextSecondary,
                        fontSize = TextSize.caption,
                        lineHeight = 17.sp,
                    )
                }
                Spacer(Modifier.width(12.dp))
                ChoiceChip(
                    label = "Hiện tại",
                    selected = !showOriginalWhen409,
                    onClick = { showOriginalWhen409 = false },
                )
                ChoiceChip(
                    label = "Lượt sửa",
                    selected = showOriginalWhen409,
                    onClick = { showOriginalWhen409 = true },
                )
            }
        }

        Spacer(Modifier.height(12.dp))

        // Khung hiển thị Unified Diff (tái sử dụng bộ dựng dòng diff của GitScreen)
        UnifiedDiffLinesRenderer(
            parsedLines = parsedLines,
            emptyMessage = "Không có khác biệt",
            modifier = Modifier
                .weight(1f, fill = false)
                .fillMaxWidth()
                .heightIn(min = 120.dp)
                .surfaceCard(radius = Radius.md, bg = CodeSurface),
        )
    }
}

/**
 * Bộ hiển thị danh sách dòng Unified Diff dùng chung định dạng với GitScreen (cột số dòng cũ/mới,
 * xanh cho dòng thêm +, đỏ cho dòng xoá -, chữ mờ cho tiêu đề hunk @@ và dòng meta, cuộn ngang).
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
                fontSize = TextSize.body,
            )
        }
        return
    }

    // Cột số dòng rộng theo số lớn nhất (tối thiểu 3 chữ số) để số 5 chữ số không bị cắt
    val maxLineNum = remember(parsedLines) {
        parsedLines.maxOfOrNull { maxOf(it.oldLineNum ?: 0, it.newLineNum ?: 0) } ?: 0
    }
    val numStyle = TextStyle(
        fontFamily = MonoFont,
        fontSize = TextSize.caption,
        fontFeatureSettings = "tnum",
    )
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val numColWidth = remember(maxLineNum, density, measurer) {
        val digits = maxLineNum.toString().length.coerceAtLeast(3)
        val px = measurer.measure("0".repeat(digits), numStyle).size.width
        with(density) { px.toDp() } + 8.dp
    }

    val hScroll = rememberScrollState()
    val bodyMinWidth = rememberDiffMaxLineWidth(
        remember(parsedLines) { parsedLines.map { it.raw } },
        TextStyle(fontFamily = MonoFont, fontSize = TextSize.body),
    )
    // Chọn được chữ trong diff (số dòng và cột +/− không bị chép theo)
    SelectionContainer(modifier = modifier) {
        LazyColumn(
            modifier = Modifier.background(CodeSurface),
            contentPadding = PaddingValues(vertical = 8.dp),
        ) {
            itemsIndexed(parsedLines, key = { idx, _ -> idx }) { _, dLine ->
                // Nền pha nhẹ giữ cho dòng thêm/xoá; chữ luôn TextPrimary, màu trạng thái chỉ ở cột +/−
                val rowBg = when (dLine.kind) {
                    "add" -> StatusGreen.copy(alpha = 0.14f)
                    "del" -> DangerRed.copy(alpha = 0.14f)
                    else -> Color.Transparent
                }
                val textColor = when (dLine.kind) {
                    "hunk", "meta" -> TextMuted
                    else -> TextPrimary
                }
                val (gutter, gutterColor) = when (dLine.kind) {
                    "add" -> "+" to StatusGreen
                    "del" -> "−" to DangerRed
                    else -> " " to TextMuted
                }
                val stripsMarker = dLine.kind == "add" || dLine.kind == "del" || dLine.kind == "ctx"
                val body = if (stripsMarker && dLine.raw.firstOrNull()?.let { it in "+- " } == true) {
                    dLine.raw.drop(1)
                } else {
                    dLine.raw
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(rowBg)
                        .padding(vertical = 1.5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    DisableSelection {
                        Text(
                            text = dLine.oldLineNum?.toString().orEmpty(),
                            color = TextMuted,
                            style = numStyle,
                            textAlign = TextAlign.End,
                            maxLines = 1,
                            modifier = Modifier.width(numColWidth).padding(end = 4.dp),
                        )
                        Text(
                            text = dLine.newLineNum?.toString().orEmpty(),
                            color = TextMuted,
                            style = numStyle,
                            textAlign = TextAlign.End,
                            maxLines = 1,
                            modifier = Modifier.width(numColWidth).padding(end = 6.dp),
                        )
                        Box(
                            modifier = Modifier
                                .width(1.dp)
                                .height(20.dp)
                                .background(Hairline),
                        )
                        Text(
                            text = gutter,
                            color = gutterColor,
                            fontSize = TextSize.body,
                            lineHeight = 20.sp,
                            fontFamily = MonoFont,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(start = 6.dp),
                        )
                    }
                    Text(
                        text = body,
                        color = textColor,
                        fontSize = TextSize.body,
                        lineHeight = 20.sp,
                        fontFamily = MonoFont,
                        fontWeight = if (dLine.kind == "hunk") FontWeight.Medium else FontWeight.Normal,
                        softWrap = false,
                        modifier = Modifier
                            .weight(1f)
                            .horizontalScroll(hScroll)
                            .padding(start = 6.dp, end = 10.dp)
                            .widthIn(min = bodyMinWidth),
                    )
                }
            }
        }
    }
}

/**
 * Bề rộng dòng diff dài nhất. Mọi dòng dùng chung một ScrollState ngang, mà mỗi `horizontalScroll`
 * ghi `maxValue` theo độ tràn của chính dòng đó: dòng ngắn sẽ kẹp vị trí cuộn về 0. Cho mọi dòng
 * tối thiểu bề rộng này thì độ tràn như nhau. Chỉ đo vài dòng dài nhất (chữ đơn cách) cho rẻ.
 */
@Composable
internal fun rememberDiffMaxLineWidth(lines: List<String>, style: TextStyle): Dp {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    return remember(lines, style, density, measurer) {
        val maxMeasured = 4_000
        val px = lines
            .sortedByDescending { it.length + it.count { c -> c == '\t' } * 7 }
            .take(24)
            .maxOfOrNull { line ->
                val sample = if (line.length > maxMeasured) line.take(maxMeasured) else line
                val w = measurer.measure(sample, style, softWrap = false, maxLines = 1).size.width
                if (line.length > maxMeasured) (w.toLong() * line.length / maxMeasured).toInt() else w
            } ?: 0
        with(density) { px.toDp() }
    }
}
