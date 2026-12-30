package vn.trungthanh.turboandroid

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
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

// Icon chỉ dùng trong thanh hàng đợi.
private const val IcPause = "M9 5v14M15 5v14"
private const val IcGrip = "M9 6v.5M9 12v.5M9 18v.5M15 6v.5M15 12v.5M15 18v.5"
private const val IcMoveTop = "M12 19V7M6 13l6-6 6 6M5 4h14"

/** Thời gian giữ hàng "Đã xoá · Hoàn tác" trước khi thật sự gọi xoá. */
private const val QueueUndoWindowMs = 5_000L

/**
 * Banner báo đang sửa một mục hàng đợi trong ô nhập, giúp tránh bấm nhầm Gửi hoặc rơi tệp đính kèm.
 */
@Composable
fun QueueEditBanner(
    itemIndex: Int,
    attachmentCount: Int,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(Radius.md)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(shape)
            .background(CardSurface)
            .border(1.dp, ClaudeAmber.copy(alpha = 0.55f), shape)
            .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LineIcon(d = Ic.EDIT, color = AccentText, size = 14.dp, stroke = 1.8.dp)
        Spacer(Modifier.width(8.dp))
        Text(
            text = buildString {
                append("Đang sửa mục #${itemIndex + 1} trong hàng đợi")
                if (attachmentCount > 0) append(" · $attachmentCount tệp đính kèm")
            },
            color = TextPrimary,
            fontSize = TextSize.caption,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        AppButton(
            label = "Huỷ sửa",
            onClick = onCancel,
            kind = ButtonKind.Ghost,
            compact = true,
        )
    }
}

/**
 * Thanh Hàng đợi 2.0 (Queue Strip) nằm ngay phía trên ô nhập tin nhắn trong màn hình Chat.
 * Hỗ trợ:
 * - Chạm vào mục để mở rộng xem đầy đủ nội dung & tệp đính kèm + thanh hành động nhanh
 * - Kéo tay nắm (có haptic) hoặc bấm Lên đầu / ↑ / ↓ để đổi thứ tự
 * - Chạy ngay (dequeue & gửi luôn), Sửa tại chỗ (giữ tệp đính kèm), Xoá có thanh đếm ngược Hoàn tác 5s
 * - Tạm dừng / Tiếp tục và Xoá hết toàn bộ hàng đợi
 */
@OptIn(ExperimentalFoundationApi::class)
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
    onRunNow: ((QueuedPromptItem) -> Unit)? = null,
    onClearAll: (() -> Unit)? = null,
    editingItemId: String? = null,
    modifier: Modifier = Modifier,
    /** Phiên của [queueState]: lệnh xoá đang chờ hoàn lại gắn với phiên lúc bấm ×. */
    sessionId: String? = null,
    /** Xoá theo đúng phiên đã bấm × (người dùng có thể đổi phiên trong 5 giây hoàn lại). */
    onRemoveItemInSession: ((sessionId: String, itemId: String) -> Unit)? = null,
) {
    // Không chiếm chỗ khi hàng đợi rỗng và không tạm dừng.
    if (queueState.items.isEmpty() && !queueState.paused) {
        return
    }

    var collapsed by rememberSaveable { mutableStateOf(false) }
    val localItems = remember { mutableStateListOf<QueuedPromptItem>() }
    var draggingItemId by remember { mutableStateOf<String?>(null) }
    var dragAccumPx by remember { mutableFloatStateOf(0f) }
    var expandedRowId by remember { mutableStateOf<String?>(null) }
    val rowStepPx = with(LocalDensity.current) { 52.dp.toPx() }
    val haptic = LocalHapticFeedback.current

    val scope = rememberCoroutineScope()
    val pendingRemovals = remember { mutableStateMapOf<PendingQueueRemoval, Job>() }
    val currentOnRemoveItem by rememberUpdatedState(onRemoveItem)
    val currentOnRemoveItemInSession by rememberUpdatedState(onRemoveItemInSession)
    val currentSessionId by rememberUpdatedState(sessionId)

    fun pendingKey(itemId: String) = PendingQueueRemoval(sessionId, itemId)

    fun performRemoval(key: PendingQueueRemoval) {
        val inSession = currentOnRemoveItemInSession
        when {
            inSession != null && key.sessionId != null -> inSession(key.sessionId, key.itemId)
            key.sessionId == currentSessionId -> currentOnRemoveItem(key.itemId)
        }
    }

    fun removeWithUndo(itemId: String) {
        val key = pendingKey(itemId)
        pendingRemovals.remove(key)?.cancel()
        if (expandedRowId == itemId) expandedRowId = null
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
        val liveIds = queueState.items.mapTo(HashSet()) { it.id }
        pendingRemovals.keys
            .filter { it.sessionId == sessionId && it.itemId !in liveIds }
            .forEach { pendingRemovals.remove(it)?.cancel() }
        if (expandedRowId != null && expandedRowId !in liveIds) expandedRowId = null
    }

    fun moveItem(fromIndex: Int, toIndex: Int, commitNow: Boolean) {
        if (fromIndex !in localItems.indices || toIndex !in localItems.indices || fromIndex == toIndex) return
        val moved = localItems.removeAt(fromIndex)
        localItems.add(toIndex, moved)
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        if (commitNow) {
            onReorder(localItems.map { it.id })
        }
    }

    val activeCount = localItems.count { pendingKey(it.id) !in pendingRemovals }
    val cardShape = RoundedCornerShape(Radius.md)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(cardShape)
            .background(CardSurface)
            .border(1.dp, Hairline, cardShape)
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        // Thanh tiêu đề Hàng đợi
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 40.dp)
                    .clip(RoundedCornerShape(Radius.sm))
                    .clickable(enabled = localItems.isNotEmpty()) { collapsed = !collapsed }
                    .padding(horizontal = 4.dp),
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
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(ElevatedSurface)
                            .padding(horizontal = 7.dp, vertical = 1.dp),
                    ) {
                        Text(
                            text = "$activeCount",
                            color = TextSecondary,
                            fontSize = TextSize.caption,
                            fontWeight = FontWeight.Medium,
                            style = AppTextStyle.copy(fontFeatureSettings = "tnum"),
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                if (queueState.paused) {
                    Badge(text = "Tạm dừng", color = StatusAmber)
                    Spacer(Modifier.width(6.dp))
                }
                if (busy) {
                    Spacer(Modifier.width(8.dp))
                    SpinningRing(color = TextMuted, size = 12.dp, stroke = 1.6.dp)
                }
            }

            if (activeCount > 1 && onClearAll != null) {
                AppButton(
                    label = "Xoá hết",
                    onClick = onClearAll,
                    kind = ButtonKind.Ghost,
                    compact = true,
                )
            }

            if (activeCount > 0 || queueState.paused) {
                Spacer(Modifier.width(2.dp))
                AppButton(
                    label = if (queueState.paused) "Tiếp tục" else "Tạm dừng",
                    onClick = { onTogglePause(!queueState.paused) },
                    kind = ButtonKind.Ghost,
                    icon = if (queueState.paused) Ic.PLAY else IcPause,
                    compact = true,
                )
            }
        }

        AnimatedVisibility(
            visible = !collapsed && localItems.isNotEmpty(),
            enter = expandVertically(animationSpec = tween(150)) + fadeIn(animationSpec = tween(120)),
            exit = shrinkVertically(animationSpec = tween(130)) + fadeOut(animationSpec = tween(100)),
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 220.dp),
                contentPadding = PaddingValues(top = 2.dp, bottom = 4.dp),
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
                            isExpanded = expandedRowId == item.id,
                            isBeingEdited = editingItemId == item.id,
                            onToggleExpanded = {
                                expandedRowId = if (expandedRowId == item.id) null else item.id
                            },
                            dragHandleModifier = Modifier
                                .pointerInput(item.id) {
                                    detectTapGestures(
                                        onTap = {
                                            expandedRowId = if (expandedRowId == item.id) null else item.id
                                        },
                                    )
                                }
                                .pointerInput(item.id) {
                                    detectVerticalDragGestures(
                                        onDragStart = {
                                            draggingItemId = item.id
                                            dragAccumPx = 0f
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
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
                            onMoveToTop = { moveItem(index, 0, commitNow = true) },
                            onMoveUp = { moveItem(index, index - 1, commitNow = true) },
                            onMoveDown = { moveItem(index, index + 1, commitNow = true) },
                            onRunNow = onRunNow?.let { cb -> { cb(item) } },
                            onEdit = onEditItemInComposer?.let { cb -> { cb(item) } },
                            onRemove = { removeWithUndo(item.id) },
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun QueueItemRow(
    item: QueuedPromptItem,
    index: Int,
    lastIndex: Int,
    isDragging: Boolean,
    isExpanded: Boolean,
    isBeingEdited: Boolean,
    onToggleExpanded: () -> Unit,
    dragHandleModifier: Modifier,
    onMoveToTop: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onRunNow: (() -> Unit)?,
    onEdit: (() -> Unit)?,
    onRemove: () -> Unit,
) {
    val rowShape = RoundedCornerShape(Radius.sm)
    val bg = when {
        isDragging -> ElevatedSurface
        isBeingEdited -> ElevatedSurface
        isExpanded -> ElevatedSurface.copy(alpha = 0.7f)
        else -> Color.Transparent
    }
    val borderColor = when {
        isBeingEdited -> ClaudeAmber.copy(alpha = 0.6f)
        isDragging -> ClaudeAmber.copy(alpha = 0.45f)
        else -> Color.Transparent
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(rowShape)
            .background(bg)
            .then(
                if (borderColor != Color.Transparent) Modifier.border(1.dp, borderColor, rowShape) else Modifier
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 44.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .then(dragHandleModifier)
                    .semantics { contentDescription = "Kéo để đổi thứ tự" },
                contentAlignment = Alignment.Center,
            ) {
                LineIcon(
                    d = IcGrip,
                    color = if (isDragging) ClaudeAmber else TextMuted,
                    size = 16.dp,
                    stroke = 2.2.dp,
                )
            }

            Text(
                text = "${index + 1}",
                color = if (isBeingEdited) AccentText else TextMuted,
                fontSize = TextSize.caption,
                fontWeight = if (isBeingEdited) FontWeight.SemiBold else FontWeight.Normal,
                style = AppTextStyle.copy(fontFeatureSettings = "tnum"),
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.width(20.dp),
            )

            val attachmentCount = item.attachments.size
            val firstAttachment = item.attachments.firstOrNull()?.substringAfterLast('/').orEmpty()
            Column(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 44.dp)
                    .combinedClickable(
                        onClickLabel = if (isExpanded) "Thu gọn mục hàng đợi" else "Xem đầy đủ và tuỳ chọn",
                        onLongClickLabel = "Tuỳ chọn sắp xếp",
                        onLongClick = onToggleExpanded,
                        onClick = onToggleExpanded,
                    )
                    .padding(vertical = 6.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = item.text.ifBlank { "$attachmentCount tệp đính kèm" },
                    color = TextPrimary,
                    fontSize = TextSize.body,
                    lineHeight = 20.sp,
                    maxLines = if (isExpanded) Int.MAX_VALUE else 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (attachmentCount > 0) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = if (isExpanded) {
                            item.attachments.joinToString(" · ") { it.substringAfterLast('/') }
                        } else if (item.text.isBlank()) {
                            firstAttachment
                        } else {
                            "$attachmentCount tệp · $firstAttachment"
                        },
                        color = TextMuted,
                        fontSize = TextSize.caption,
                        lineHeight = 16.sp,
                        maxLines = if (isExpanded) 3 else 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Spacer(Modifier.width(4.dp))

            if (onEdit != null) {
                AppIconButton(
                    icon = Ic.EDIT,
                    onClick = onEdit,
                    tint = if (isBeingEdited) AccentText else TextMuted,
                    size = 36.dp,
                    iconSize = 15.dp,
                    contentDescription = "Sửa trong ô nhập",
                )
            }

            AppIconButton(
                icon = Ic.CLOSE,
                onClick = onRemove,
                tint = TextMuted,
                size = 36.dp,
                iconSize = 15.dp,
                contentDescription = "Xoá khỏi hàng đợi",
            )
        }

        // Thanh hành động mở rộng: Chạy ngay, Lên đầu, ↑, ↓
        AnimatedVisibility(
            visible = isExpanded,
            enter = expandVertically(animationSpec = tween(140)) + fadeIn(animationSpec = tween(120)),
            exit = shrinkVertically(animationSpec = tween(120)) + fadeOut(animationSpec = tween(100)),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 52.dp, end = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (onRunNow != null) {
                    AppButton(
                        label = "Chạy ngay",
                        onClick = onRunNow,
                        kind = ButtonKind.Tonal,
                        icon = Ic.PLAY,
                        compact = true,
                    )
                }
                if (index > 0) {
                    AppIconButton(
                        icon = IcMoveTop,
                        onClick = onMoveToTop,
                        size = 36.dp,
                        iconSize = 15.dp,
                        contentDescription = "Đưa lên đầu",
                    )
                }
                AppIconButton(
                    icon = Ic.ARROW_UP,
                    onClick = onMoveUp,
                    size = 36.dp,
                    iconSize = 15.dp,
                    enabled = index > 0,
                    contentDescription = "Chuyển lên",
                )
                AppIconButton(
                    icon = Ic.ARROW_DOWN,
                    onClick = onMoveDown,
                    size = 36.dp,
                    iconSize = 15.dp,
                    enabled = index < lastIndex,
                    contentDescription = "Chuyển xuống",
                )
            }
        }
    }
}

/** Hàng đã bấm ×: làm mờ, có thanh đếm ngược 5 giây để hoàn tác. */
@Composable
private fun QueueRemovedRow(item: QueuedPromptItem, onUndo: () -> Unit) {
    val progress = remember(item.id) { Animatable(1f) }
    LaunchedEffect(item.id) {
        progress.animateTo(
            targetValue = 0f,
            animationSpec = tween(durationMillis = QueueUndoWindowMs.toInt(), easing = LinearEasing),
        )
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 4.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 40.dp),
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
            AppButton(
                label = "Hoàn tác",
                onClick = onUndo,
                kind = ButtonKind.Ghost,
                icon = Ic.UNDO,
                compact = true,
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(2.dp)
                .clip(CircleShape)
                .background(Hairline),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(progress.value.coerceIn(0f, 1f))
                    .height(2.dp)
                    .background(ClaudeAmber),
            )
        }
    }
}

/** Lệnh xoá đang chờ hoàn lại: gắn với phiên lúc bấm ×. */
private data class PendingQueueRemoval(val sessionId: String?, val itemId: String)
