package vn.trungthanh.turboandroid

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// Icon chỉ dùng trong thanh hàng đợi (chưa có trong Ic).
private const val IcPause = "M9 5v14M15 5v14"
private const val IcGrip = "M9 6v.5M9 12v.5M9 18v.5M15 6v.5M15 12v.5M15 18v.5"

/** Thời gian giữ hàng "Đã xoá · Hoàn tác" trước khi thật sự gọi xoá. */
private const val QueueUndoWindowMs = 5_000L

/**
 * Thanh Hàng đợi (Queue Strip) nằm ngay phía trên ô nhập tin nhắn trong màn hình Chat (SPEC_V5 Mục 8).
 * Hỗ trợ:
 * - Kéo tay nắm để đổi thứ tự; chạm tay nắm hoặc nhấn giữ hàng để hiện nút ↑ / ↓
 *   (`PATCH /api/sessions/:id/queue {order:[ids]}`)
 * - Xoá từng mục, có 5 giây "Hoàn tác" trước khi gọi `DELETE /api/sessions/:id/queue/:itemId`
 * - Tạm dừng / Tiếp tục hàng đợi (Pause / Resume)
 * - Nút "Sửa" đưa mục về ô nhập (chỉ khi người gọi truyền [onEditItemInComposer]).
 *
 * Bật/tắt chế độ xếp hàng nằm ở nút "Xếp hàng" của ô soạn; [onToggleQueueMode] giữ lại để không đổi chữ ký.
 */
@Composable
fun QueueStrip(
    queueState: SessionQueueState,
    sessionState: String,
    queueModeEnabled: Boolean,
    busy: Boolean = false,
    @Suppress("UNUSED_PARAMETER") onToggleQueueMode: (Boolean) -> Unit,
    onTogglePause: (paused: Boolean) -> Unit,
    onReorder: (orderedIds: List<String>) -> Unit,
    onRemoveItem: (itemId: String) -> Unit,
    onEditItemInComposer: ((QueuedPromptItem) -> Unit)? = null,
    modifier: Modifier = Modifier,
    /** Phiên của [queueState]: lệnh xoá đang chờ hoàn lại gắn với phiên lúc bấm ×. */
    sessionId: String? = null,
    /** Xoá theo đúng phiên đã bấm × (người dùng có thể đổi phiên trong 5 giây hoàn lại). */
    onRemoveItemInSession: ((sessionId: String, itemId: String) -> Unit)? = null,
) {
    if (queueState.items.isEmpty() && !queueState.paused && !queueModeEnabled) {
        return
    }

    var collapsed by rememberSaveable { mutableStateOf(false) }
    val localItems = remember { mutableStateListOf<QueuedPromptItem>() }
    var draggingItemId by remember { mutableStateOf<String?>(null) }
    var dragAccumPx by remember { mutableFloatStateOf(0f) }
    // Hàng đang hiện nút ↑ ↓ (mặc định ẩn: tay nắm kéo đã đủ để sắp xếp).
    var reorderRowId by remember { mutableStateOf<String?>(null) }
    val rowStepPx = with(LocalDensity.current) { 48.dp.toPx() }

    // Mục đã bấm × nhưng còn trong 5 giây hoàn lại.
    val scope = rememberCoroutineScope()
    // Khoá theo (phiên, id): QueueStrip sống qua đổi phiên, và id dự phòng theo chỉ số trùng giữa các phiên.
    val pendingRemovals = remember { mutableStateMapOf<PendingQueueRemoval, Job>() }
    val currentOnRemoveItem by rememberUpdatedState(onRemoveItem)
    val currentOnRemoveItemInSession by rememberUpdatedState(onRemoveItemInSession)
    val currentSessionId by rememberUpdatedState(sessionId)

    fun pendingKey(itemId: String) = PendingQueueRemoval(sessionId, itemId)

    fun performRemoval(key: PendingQueueRemoval) {
        val inSession = currentOnRemoveItemInSession
        when {
            inSession != null && key.sessionId != null -> inSession(key.sessionId, key.itemId)
            // Không xoá được theo phiên: chỉ xoá khi vẫn đúng phiên đang mở, không đụng mục của phiên khác.
            key.sessionId == currentSessionId -> currentOnRemoveItem(key.itemId)
        }
    }

    fun removeWithUndo(itemId: String) {
        val key = pendingKey(itemId)
        pendingRemovals.remove(key)?.cancel()
        if (reorderRowId == itemId) reorderRowId = null
        pendingRemovals[key] = scope.launch {
            delay(QueueUndoWindowMs)
            if (pendingRemovals.remove(key) != null) {
                performRemoval(key)
            }
        }
    }

    fun undoRemove(itemId: String) {
        pendingRemovals.remove(pendingKey(itemId))?.cancel()
    }

    // Rời màn hình khi còn mục chờ xoá: người dùng đã bấm ×, nên xoá luôn (theo phiên đã bấm).
    DisposableEffect(Unit) {
        onDispose {
            val keys = pendingRemovals.keys.toList()
            pendingRemovals.values.forEach { it.cancel() }
            pendingRemovals.clear()
            keys.forEach { performRemoval(it) }
        }
    }

    LaunchedEffect(queueState.items) {
        if (draggingItemId == null) {
            localItems.clear()
            localItems.addAll(queueState.items)
        }
        // Mục đã tự chạy hoặc bị xoá từ nơi khác: bỏ trạng thái chờ xoá của nó. Chỉ xét phiên đang mở;
        // lệnh chờ của phiên khác vẫn chạy đúng hẹn cho phiên của nó.
        val liveIds = queueState.items.mapTo(HashSet()) { it.id }
        pendingRemovals.keys
            .filter { it.sessionId == sessionId && it.itemId !in liveIds }
            .forEach { pendingRemovals.remove(it)?.cancel() }
        if (reorderRowId != null && reorderRowId !in liveIds) reorderRowId = null
    }

    fun moveItem(fromIndex: Int, toIndex: Int, commitNow: Boolean) {
        if (fromIndex !in localItems.indices || toIndex !in localItems.indices || fromIndex == toIndex) return
        val moved = localItems.removeAt(fromIndex)
        localItems.add(toIndex, moved)
        if (commitNow) {
            onReorder(localItems.map { it.id })
        }
    }

    val activeCount = localItems.count { pendingKey(it.id) !in pendingRemovals }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 4.dp),
    ) {
        // Thanh tiêu đề Hàng đợi
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Chạm vào tiêu đề để gập / mở danh sách
            Row(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 44.dp)
                    .clip(RoundedCornerShape(Radius.sm))
                    .clickable(enabled = localItems.isNotEmpty()) { collapsed = !collapsed },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (localItems.isNotEmpty()) {
                    LineIcon(
                        d = if (collapsed) Ic.CHEVRON_RIGHT else Ic.CHEVRON_DOWN,
                        color = TextMuted,
                        size = 14.dp,
                    )
                    Spacer(Modifier.width(6.dp))
                }
                Text(
                    text = "Hàng đợi",
                    color = TextPrimary,
                    fontSize = TextSize.body,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false,
                )
                if (activeCount > 0) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "$activeCount",
                        color = TextMuted,
                        fontSize = TextSize.caption,
                        style = AppTextStyle.copy(fontFeatureSettings = "tnum"),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                Spacer(Modifier.width(8.dp))
                if (queueState.paused) {
                    Badge(text = "Đang tạm dừng", color = StatusAmber)
                    Spacer(Modifier.width(8.dp))
                }
                // Trạng thái bằng chữ; nút bật/tắt chế độ xếp hàng chỉ nằm ở ô soạn.
                val statusParts = buildList {
                    if (!queueState.paused && activeCount > 0) {
                        add(if (sessionState == "running") "Tự chạy khi xong lượt" else "Sẵn sàng chạy")
                    }
                    if (queueModeEnabled) add("Gửi sẽ xếp hàng")
                }
                if (statusParts.isNotEmpty()) {
                    Text(
                        text = statusParts.joinToString(" · "),
                        color = TextMuted,
                        fontSize = TextSize.caption,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
                if (busy) {
                    Spacer(Modifier.width(8.dp))
                    SpinningRing(color = TextMuted, size = 12.dp, stroke = 1.6.dp)
                }
            }

            // Tạm dừng / Tiếp tục: chỉ khi có mục để dừng (hoặc đang dừng, để còn tiếp tục được)
            if (activeCount > 0 || queueState.paused) {
                Spacer(Modifier.width(4.dp))
                AppButton(
                    label = if (queueState.paused) "Tiếp tục" else "Tạm dừng",
                    onClick = { onTogglePause(!queueState.paused) },
                    kind = ButtonKind.Ghost,
                    icon = if (queueState.paused) Ic.PLAY else IcPause,
                    compact = true,
                )
            }
        }

        if (!collapsed && localItems.isNotEmpty()) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 196.dp),
                contentPadding = PaddingValues(bottom = 4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                itemsIndexed(localItems, key = { _, it -> it.id }) { index, item ->
                    val pendingRemoval = pendingKey(item.id) in pendingRemovals
                    if (pendingRemoval) {
                        QueueRemovedRow(item = item, onUndo = { undoRemove(item.id) })
                    } else {
                        QueueItemRow(
                            item = item,
                            index = index,
                            lastIndex = localItems.lastIndex,
                            isDragging = draggingItemId == item.id,
                            showReorderButtons = reorderRowId == item.id,
                            onToggleReorderButtons = {
                                reorderRowId = if (reorderRowId == item.id) null else item.id
                            },
                            dragHandleModifier = Modifier
                                .pointerInput(item.id) {
                                    detectTapGestures(
                                        onTap = {
                                            reorderRowId = if (reorderRowId == item.id) null else item.id
                                        },
                                    )
                                }
                                .pointerInput(item.id) {
                                    detectVerticalDragGestures(
                                        onDragStart = {
                                            draggingItemId = item.id
                                            dragAccumPx = 0f
                                        },
                                        onDragEnd = {
                                            if (draggingItemId != null) {
                                                draggingItemId = null
                                                dragAccumPx = 0f
                                                onReorder(localItems.map { it.id })
                                            }
                                        },
                                        onDragCancel = {
                                            if (draggingItemId != null) {
                                                draggingItemId = null
                                                dragAccumPx = 0f
                                                onReorder(localItems.map { it.id })
                                            }
                                        },
                                        onVerticalDrag = { change, dragAmount ->
                                            change.consume()
                                            dragAccumPx += dragAmount
                                            val curIdx = localItems.indexOfFirst { it.id == item.id }
                                            if (curIdx >= 0) {
                                                if (dragAccumPx > rowStepPx && curIdx < localItems.lastIndex) {
                                                    dragAccumPx -= rowStepPx
                                                    moveItem(curIdx, curIdx + 1, commitNow = false)
                                                } else if (dragAccumPx < -rowStepPx && curIdx > 0) {
                                                    dragAccumPx += rowStepPx
                                                    moveItem(curIdx, curIdx - 1, commitNow = false)
                                                }
                                            }
                                        },
                                    )
                                },
                            onMoveUp = { moveItem(index, index - 1, commitNow = true) },
                            onMoveDown = { moveItem(index, index + 1, commitNow = true) },
                            onEdit = onEditItemInComposer?.let { cb -> { cb(item) } },
                            onRemove = { removeWithUndo(item.id) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun QueueItemRow(
    item: QueuedPromptItem,
    index: Int,
    lastIndex: Int,
    isDragging: Boolean,
    showReorderButtons: Boolean,
    onToggleReorderButtons: () -> Unit,
    dragHandleModifier: Modifier,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onEdit: (() -> Unit)?,
    onRemove: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .clip(RoundedCornerShape(Radius.md))
            .background(if (isDragging || showReorderButtons) ElevatedSurface else Color.Transparent),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Tay nắm kéo-thả để sắp xếp thứ tự; chạm để hiện/ẩn ↑ ↓
        Box(
            modifier = Modifier
                .size(36.dp)
                .then(dragHandleModifier)
                .semantics { contentDescription = "Kéo để đổi thứ tự" },
            contentAlignment = Alignment.Center,
        ) {
            LineIcon(
                d = IcGrip,
                color = if (isDragging) TextPrimary else TextMuted,
                size = 16.dp,
                stroke = 2.2.dp,
            )
        }

        // Thứ tự chạy
        Text(
            text = "${index + 1}",
            color = TextMuted,
            fontSize = TextSize.caption,
            style = AppTextStyle.copy(fontFeatureSettings = "tnum"),
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.width(20.dp),
        )

        // Nội dung: chạm hoặc nhấn giữ chỉ để hiện nút ↑ ↓, không đụng tới ô nhập.
        val attachmentCount = item.attachments.size
        val firstAttachment = item.attachments.firstOrNull()?.substringAfterLast('/').orEmpty()
        Column(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 44.dp)
                .combinedClickable(
                    onClickLabel = if (showReorderButtons) "Ẩn nút đổi thứ tự" else "Hiện nút đổi thứ tự",
                    onLongClickLabel = "Đổi thứ tự",
                    onLongClick = onToggleReorderButtons,
                    onClick = onToggleReorderButtons,
                ),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = item.text.ifBlank { "$attachmentCount tệp đính kèm" },
                color = TextPrimary,
                fontSize = TextSize.body,
                lineHeight = 20.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (attachmentCount > 0) {
                Text(
                    text = if (item.text.isBlank()) {
                        firstAttachment
                    } else {
                        "$attachmentCount tệp đính kèm · $firstAttachment"
                    },
                    color = TextMuted,
                    fontSize = TextSize.caption,
                    lineHeight = 16.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Spacer(Modifier.width(4.dp))

        if (showReorderButtons) {
            AppIconButton(
                icon = Ic.ARROW_UP,
                onClick = onMoveUp,
                size = 36.dp,
                iconSize = 16.dp,
                enabled = index > 0,
                contentDescription = "Chuyển lên",
            )
            AppIconButton(
                icon = Ic.ARROW_DOWN,
                onClick = onMoveDown,
                size = 36.dp,
                iconSize = 16.dp,
                enabled = index < lastIndex,
                contentDescription = "Chuyển xuống",
            )
        }

        if (onEdit != null) {
            AppIconButton(
                icon = Ic.EDIT,
                onClick = onEdit,
                size = 36.dp,
                iconSize = 16.dp,
                contentDescription = "Sửa trong ô nhập",
            )
        }

        // Tách × khỏi các nút khác để tránh chạm nhầm
        Spacer(Modifier.width(8.dp))
        AppIconButton(
            icon = Ic.CLOSE,
            onClick = onRemove,
            size = 36.dp,
            iconSize = 16.dp,
            contentDescription = "Xoá khỏi hàng đợi",
        )
    }
}

/** Hàng đã bấm ×: làm mờ, còn 5 giây để hoàn lại. */
@Composable
private fun QueueRemovedRow(item: QueuedPromptItem, onUndo: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .padding(start = 56.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = item.text.ifBlank { "${item.attachments.size} tệp đính kèm" },
            color = TextMuted,
            fontSize = TextSize.body,
            lineHeight = 20.sp,
            textDecoration = TextDecoration.LineThrough,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = "Đã xoá",
            color = TextMuted,
            fontSize = TextSize.caption,
            maxLines = 1,
            softWrap = false,
        )
        Spacer(Modifier.width(4.dp))
        AppButton(
            label = "Hoàn tác",
            onClick = onUndo,
            kind = ButtonKind.Ghost,
            icon = Ic.UNDO,
            compact = true,
        )
    }
}

/** Lệnh xoá đang chờ hoàn lại: gắn với phiên lúc bấm ×. */
private data class PendingQueueRemoval(val sessionId: String?, val itemId: String)
