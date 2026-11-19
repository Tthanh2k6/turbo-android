package vn.trungthanh.turboandroid

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Thanh Hàng đợi (Queue Strip) nằm ngay phía trên ô nhập tin nhắn trong màn hình Chat (SPEC_V5 Mục 8).
 * Hỗ trợ:
 * - Kéo thả (drag-to-reorder) hoặc bấm nút ↑ / ↓ để đổi thứ tự (`PATCH /api/sessions/:id/queue {order:[ids]}`)
 * - Xoá từng mục (`DELETE /api/sessions/:id/queue/:itemId`)
 * - Tạm dừng / Tiếp tục hàng đợi (Pause / Resume)
 * - Đưa mục về lại ô nhập nếu muốn sửa trước khi gửi.
 */
@Composable
fun QueueStrip(
    queueState: SessionQueueState,
    sessionState: String,
    queueModeEnabled: Boolean,
    busy: Boolean = false,
    onToggleQueueMode: (Boolean) -> Unit,
    onTogglePause: (paused: Boolean) -> Unit,
    onReorder: (orderedIds: List<String>) -> Unit,
    onRemoveItem: (itemId: String) -> Unit,
    onEditItemInComposer: ((QueuedPromptItem) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    if (queueState.items.isEmpty() && !queueState.paused && !queueModeEnabled) {
        return
    }

    var collapsed by rememberSaveable { mutableStateOf(false) }
    val localItems = remember { mutableStateListOf<QueuedPromptItem>() }
    var draggingItemId by remember { mutableStateOf<String?>(null) }
    var dragAccumPx by remember { mutableFloatStateOf(0f) }
    val rowStepPx = with(LocalDensity.current) { 44.dp.toPx() }

    LaunchedEffect(queueState.items) {
        if (draggingItemId == null) {
            localItems.clear()
            localItems.addAll(queueState.items)
        }
    }

    fun moveItem(fromIndex: Int, toIndex: Int, commitNow: Boolean) {
        if (fromIndex !in localItems.indices || toIndex !in localItems.indices || fromIndex == toIndex) return
        val moved = localItems.removeAt(fromIndex)
        localItems.add(toIndex, moved)
        if (commitNow) {
            onReorder(localItems.map { it.id })
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(PanelBg)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        // Thanh tiêu đề Hàng đợi
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(
                        if (queueState.paused) StatusAmber.copy(alpha = 0.16f)
                        else ClaudeAmber.copy(alpha = 0.16f),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                LineIcon(
                    d = Ic.SORT,
                    color = if (queueState.paused) StatusAmber else ClaudeAmber,
                    size = 14.dp,
                )
            }

            Spacer(Modifier.width(8.dp))

            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(7.dp))
                    .clickable(enabled = localItems.isNotEmpty()) { collapsed = !collapsed }
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Hàng đợi (${localItems.size})",
                    color = TextPrimary,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Bold,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
                Spacer(Modifier.width(7.dp))
                val statusLabel = when {
                    queueState.paused -> "Đang tạm dừng"
                    localItems.isEmpty() && queueModeEnabled -> "Chế độ xếp hàng đang bật"
                    sessionState == "running" -> "Tự chạy khi xong lượt"
                    else -> "Sẵn sàng chạy"
                }
                val statusTint = when {
                    queueState.paused -> StatusAmber
                    localItems.isEmpty() -> ClaudeAmber
                    else -> StatusGreen
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(5.dp))
                        .background(statusTint.copy(alpha = 0.14f))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = statusLabel,
                        color = statusTint,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                if (busy) {
                    Spacer(Modifier.width(6.dp))
                    SpinningRing(color = ClaudeAmber, size = 12.dp, stroke = 1.6.dp)
                }
            }

            // Nút bật/tắt chế độ "Xếp hàng" cho nút Gửi
            Row(
                modifier = Modifier
                    .height(27.dp)
                    .surfaceCard(
                        radius = 7.dp,
                        bg = if (queueModeEnabled) ClaudeAmber.copy(alpha = 0.18f) else CardSurface,
                        borderColor = if (queueModeEnabled) ClaudeAmber.copy(alpha = 0.55f) else Hairline,
                    )
                    .clickable { onToggleQueueMode(!queueModeEnabled) }
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StatusDot(
                    color = if (queueModeEnabled) ClaudeAmber else TextMuted,
                    size = 5.dp,
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    text = "Xếp hàng",
                    color = if (queueModeEnabled) ClaudeAmber else TextSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                )
            }

            Spacer(Modifier.width(6.dp))

            // Nút Tạm dừng / Tiếp tục hàng đợi
            Row(
                modifier = Modifier
                    .height(27.dp)
                    .surfaceCard(
                        radius = 7.dp,
                        bg = if (queueState.paused) StatusGreen.copy(alpha = 0.16f) else CardSurface,
                        borderColor = if (queueState.paused) StatusGreen.copy(alpha = 0.45f) else Hairline,
                    )
                    .clickable { onTogglePause(!queueState.paused) }
                    .padding(horizontal = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LineIcon(
                    d = if (queueState.paused) Ic.PLAY else Ic.STOP,
                    color = if (queueState.paused) StatusGreen else StatusAmber,
                    size = 11.dp,
                    fill = true,
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    text = if (queueState.paused) "Tiếp tục" else "Tạm dừng",
                    color = if (queueState.paused) StatusGreen else TextSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                )
            }

            if (localItems.isNotEmpty()) {
                Spacer(Modifier.width(6.dp))
                Box(
                    modifier = Modifier
                        .size(26.dp)
                        .surfaceCard(radius = 7.dp, bg = CardSurface)
                        .clickable { collapsed = !collapsed },
                    contentAlignment = Alignment.Center,
                ) {
                    LineIcon(
                        d = if (collapsed) Ic.CHEVRON_RIGHT else Ic.CHEVRON_DOWN,
                        color = TextSecondary,
                        size = 13.dp,
                    )
                }
            }
        }

        if (!collapsed && localItems.isNotEmpty()) {
            Spacer(Modifier.height(7.dp))
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 168.dp),
                contentPadding = PaddingValues(vertical = 2.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                itemsIndexed(localItems, key = { _, it -> it.id }) { index, item ->
                    val isDragging = draggingItemId == item.id
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .surfaceCard(
                                radius = 9.dp,
                                bg = if (isDragging) ElevatedSurface else CodeSurface,
                                borderColor = if (isDragging) ClaudeAmber else Hairline,
                            )
                            .padding(horizontal = 9.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // Tay nắm kéo-thả để sắp xếp thứ tự (drag handle)
                        Box(
                            modifier = Modifier
                                .size(26.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background( if (isDragging) ClaudeAmber.copy(alpha = 0.2f) else CardSurface)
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
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "⋮⋮",
                                color = if (isDragging) ClaudeAmber else TextMuted,
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                            )
                        }

                        Spacer(Modifier.width(7.dp))

                        // Số thứ tự #1, #2...
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(5.dp))
                                .background(ClaudeAmber.copy(alpha = 0.15f))
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = "#${index + 1}",
                                color = ClaudeAmber,
                                fontSize = 10.5.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                style = TextStyle(fontFeatureSettings = "tnum"),
                            )
                        }

                        Spacer(Modifier.width(8.dp))

                        // Nội dung tin nhắn trong hàng đợi (chạm để đưa xuống ô nhập nếu cần sửa)
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .let { mod ->
                                    if (onEditItemInComposer != null) {
                                        mod.clickable { onEditItemInComposer(item) }
                                    } else {
                                        mod
                                    }
                                },
                        ) {
                            Text(
                                text = item.text.ifBlank { "(Đính kèm ${item.attachments.size} tệp)" },
                                color = TextPrimary,
                                fontSize = 12.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (item.attachments.isNotEmpty()) {
                                Text(
                                    text = "Đính kèm: ${item.attachments.size} tệp (${item.attachments.first().substringAfterLast('/')})",
                                    color = TextMuted,
                                    fontSize = 10.5.sp,
                                    fontFamily = FontFamily.Monospace,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }

                        Spacer(Modifier.width(6.dp))

                        // Nút chuyển lên ↑
                        QueueMiniIconBtn(
                            icon = Ic.ARROW_UP,
                            tint = if (index > 0) TextSecondary else TextMuted.copy(alpha = 0.35f),
                            enabled = index > 0,
                            onClick = { moveItem(index, index - 1, commitNow = true) },
                        )

                        Spacer(Modifier.width(4.dp))

                        // Nút chuyển xuống ↓
                        QueueMiniIconBtn(
                            icon = Ic.ARROW_DOWN,
                            tint = if (index < localItems.lastIndex) TextSecondary else TextMuted.copy(alpha = 0.35f),
                            enabled = index < localItems.lastIndex,
                            onClick = { moveItem(index, index + 1, commitNow = true) },
                        )

                        Spacer(Modifier.width(4.dp))

                        // Nút xoá khỏi hàng đợi ×
                        QueueMiniIconBtn(
                            icon = Ic.CLOSE,
                            tint = DangerRed,
                            enabled = true,
                            onClick = { onRemoveItem(item.id) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun QueueMiniIconBtn(
    icon: String,
    tint: Color,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(24.dp)
            .clip(CircleShape)
            .background(CardSurface)
            .border(1.dp, Hairline, CircleShape)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        LineIcon(icon, tint, size = 12.dp, stroke = 2.dp)
    }
}
