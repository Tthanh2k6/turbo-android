package vn.trungthanh.turboandroid

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Dải "Việc cần làm" (Todos) ghim phía trên Composer (học từ Claude Code / OpenCode).
 * Mặc định thu gọn 1 dòng hiển thị tiến độ (VD: "Việc cần làm · 3/7 · đang làm: ..."), chạm để mở checklist.
 */
@Composable
fun TodoStrip(
    todos: List<TodoItem>,
    modifier: Modifier = Modifier,
) {
    if (todos.isEmpty()) return

    var expanded by rememberSaveable { mutableStateOf(false) }
    val doneCount = todos.count { it.status == "completed" }
    val totalCount = todos.size
    val activeItem = todos.firstOrNull { it.status == "in_progress" }
    val allDone = doneCount == totalCount
    // Khi tất cả việc đã hoàn tất thì tự ẩn để không chiếm diện tích dọc phía trên Composer.
    if (allDone) return
    val shape = RoundedCornerShape(Radius.md)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(shape)
            .background(CardSurface)
            .border(1.dp, if (activeItem != null) ClaudeAmber.copy(alpha = 0.4f) else Hairline, shape)
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 40.dp)
                .clip(RoundedCornerShape(Radius.sm))
                .clickable { expanded = !expanded }
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LineIcon(
                d = if (expanded) Ic.CHEVRON_DOWN else Ic.CHEVRON_RIGHT,
                color = TextMuted,
                size = 14.dp,
            )
            Spacer(Modifier.width(6.dp))
            if (activeItem != null) {
                SpinningRing(color = ClaudeAmber, size = 12.dp, stroke = 1.6.dp)
                Spacer(Modifier.width(8.dp))
            } else if (allDone) {
                LineIcon(d = Ic.CHECK, color = StatusGreen, size = 14.dp, stroke = 2.dp)
                Spacer(Modifier.width(6.dp))
            }
            Text(
                text = "Việc cần làm",
                color = TextPrimary,
                fontSize = TextSize.body,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                softWrap = false,
            )
            Spacer(Modifier.width(6.dp))
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(ElevatedSurface)
                    .padding(horizontal = 7.dp, vertical = 1.dp),
            ) {
                Text(
                    text = "$doneCount/$totalCount",
                    color = if (allDone) StatusGreen else TextSecondary,
                    fontSize = TextSize.caption,
                    fontWeight = FontWeight.Medium,
                    style = AppTextStyle.copy(fontFeatureSettings = "tnum"),
                    maxLines = 1,
                )
            }
            if (!expanded && activeItem != null) {
                Spacer(Modifier.width(8.dp))
                Text(
                    text = activeItem.text,
                    color = TextMuted,
                    fontSize = TextSize.caption,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(animationSpec = tween(150)) + fadeIn(animationSpec = tween(120)),
            exit = shrinkVertically(animationSpec = tween(130)) + fadeOut(animationSpec = tween(100)),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 200.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(start = 8.dp, end = 6.dp, top = 2.dp, bottom = 6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                todos.forEach { todo ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Box(
                            modifier = Modifier
                                .padding(top = 3.dp)
                                .size(14.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            when (todo.status) {
                                "completed" -> LineIcon(d = Ic.CHECK, color = StatusGreen, size = 13.dp, stroke = 2.dp)
                                "in_progress" -> SpinningRing(color = ClaudeAmber, size = 12.dp, stroke = 1.6.dp)
                                "cancelled" -> LineIcon(d = Ic.CLOSE, color = TextMuted, size = 12.dp, stroke = 1.8.dp)
                                else -> Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .border(1.4.dp, TextMuted, CircleShape),
                                )
                            }
                        }
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = todo.text,
                            color = when (todo.status) {
                                "completed", "cancelled" -> TextMuted
                                "in_progress" -> TextPrimary
                                else -> TextSecondary
                            },
                            fontSize = TextSize.body,
                            lineHeight = 19.sp,
                            fontWeight = if (todo.status == "in_progress") FontWeight.Medium else FontWeight.Normal,
                            textDecoration = if (todo.status == "completed" || todo.status == "cancelled") {
                                TextDecoration.LineThrough
                            } else {
                                TextDecoration.None
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}
