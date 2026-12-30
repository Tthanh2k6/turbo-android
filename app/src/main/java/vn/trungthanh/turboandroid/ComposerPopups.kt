package vn.trungthanh.turboandroid

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

sealed class ComposerPopupTrigger {
    data class FileMention(
        val query: String,
        val tokenStart: Int,
        val tokenEnd: Int,
    ) : ComposerPopupTrigger()

    data class SlashCommand(
        val query: String,
        val tokenStart: Int,
        val tokenEnd: Int,
    ) : ComposerPopupTrigger()
}

private val TrailingAtTokenRegex = Regex("""(?:^|\s)@([^\s@]*)$""")
private val LeadingSlashTokenRegex = Regex("""^/([^\s]*)$""")

fun detectComposerPopupTrigger(draftText: String): ComposerPopupTrigger? {
    if (draftText.isEmpty()) return null

    // 1. Lệnh '/' ở đầu ô nhập (chưa có khoảng trắng)
    val slashMatch = LeadingSlashTokenRegex.find(draftText)
    if (slashMatch != null) {
        val q = slashMatch.groupValues[1]
        return ComposerPopupTrigger.SlashCommand(
            query = q,
            tokenStart = 0,
            tokenEnd = draftText.length,
        )
    }

    // 2. Nhắc tệp '@...' ở cuối chuỗi đang gõ
    val atMatch = TrailingAtTokenRegex.find(draftText)
    if (atMatch != null) {
        val q = atMatch.groupValues[1]
        val atPos = draftText.lastIndexOf('@')
        if (atPos >= 0) {
            return ComposerPopupTrigger.FileMention(
                query = q,
                tokenStart = atPos,
                tokenEnd = draftText.length,
            )
        }
    }

    return null
}

fun applyFileMentionToDraft(
    draftText: String,
    trigger: ComposerPopupTrigger.FileMention,
    rawFilePath: String,
    sessionCwd: String,
): String {
    val cleanCwd = sessionCwd.trim().trimEnd('/')
    val cleanFile = rawFilePath.trim()
    val relativePath = if (cleanCwd.isNotEmpty() && cleanFile.startsWith("$cleanCwd/")) {
        cleanFile.removePrefix("$cleanCwd/")
    } else {
        cleanFile
    }
    val prefix = draftText.substring(0, trigger.tokenStart.coerceIn(0, draftText.length))
    val suffix = draftText.substring(trigger.tokenEnd.coerceIn(0, draftText.length))
    return "$prefix@$relativePath ${suffix.trimStart()}"
}

// ───────────────────────────── 0. Phím cứng cho popup @ và / ─────────────────────────────

/** Thân popup cao cố định khi mở, để bản chat phía trên không nhảy theo số kết quả mỗi lần gõ. */
private val PopupBodyHeight = 220.dp

/**
 * Trạng thái chọn bằng bàn phím rời cho popup @ (tệp) và / (lệnh).
 *
 * Popup đang hiện tự đăng ký số hàng, hàm chèn và hàm đóng vào đây. Ô soạn chỉ cần gọi
 * [handleKeyEvent] trong `onPreviewKeyEvent` của nó (trước mọi xử lý khác) và trả về kết quả:
 * ↑ ↓ di chuyển, Enter/Tab chèn hàng đang chọn, Esc đóng popup. Shift+Enter và Ctrl+Enter đi qua.
 * Khi không có popup nào hiện, [handleKeyEvent] luôn trả về false.
 */
@Stable
class ComposerPopupKeyState {
    /** Hàng đang được tô (mặc định hàng đầu). */
    var selectedIndex by mutableIntStateOf(0)

    internal var itemCount by mutableIntStateOf(0)
    internal var acceptHandler: ((Int) -> Unit)? = null
    internal var dismissHandler: (() -> Unit)? = null

    /** Có popup đang hiện và nhận phím. */
    val isActive: Boolean get() = dismissHandler != null

    fun handleKeyEvent(event: KeyEvent): Boolean {
        if (event.type != KeyEventType.KeyDown) return false
        val dismiss = dismissHandler ?: return false
        if (event.isCtrlPressed || event.isAltPressed || event.isMetaPressed) return false
        val count = itemCount
        return when (event.key) {
            Key.DirectionDown -> {
                if (count <= 0) return false
                selectedIndex = (selectedIndex.coerceIn(0, count - 1) + 1) % count
                true
            }
            Key.DirectionUp -> {
                if (count <= 0) return false
                selectedIndex = (selectedIndex.coerceIn(0, count - 1) - 1 + count) % count
                true
            }
            Key.Enter, Key.NumPadEnter, Key.Tab -> {
                val accept = acceptHandler
                if (event.isShiftPressed || count <= 0 || accept == null) {
                    false
                } else {
                    accept(selectedIndex.coerceIn(0, count - 1))
                    true
                }
            }
            Key.Escape -> {
                dismiss()
                true
            }
            else -> false
        }
    }
}

@Composable
fun rememberComposerPopupKeyState(): ComposerPopupKeyState = remember { ComposerPopupKeyState() }

/** Popup đang hiện gắn số hàng + hàm chèn/đóng vào [keyState]; tự gỡ khi rời màn. */
@Composable
private fun RegisterPopupKeys(
    keyState: ComposerPopupKeyState,
    itemCount: Int,
    onAccept: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val currentAccept by rememberUpdatedState(onAccept)
    val currentDismiss by rememberUpdatedState(onDismiss)
    SideEffect { keyState.itemCount = itemCount }
    DisposableEffect(keyState) {
        val accept: (Int) -> Unit = { currentAccept(it) }
        val dismiss: () -> Unit = { currentDismiss() }
        keyState.acceptHandler = accept
        keyState.dismissHandler = dismiss
        onDispose {
            // Popup khác có thể đã đăng ký thay (đổi từ @ sang /): chỉ gỡ phần của mình.
            if (keyState.acceptHandler === accept) keyState.acceptHandler = null
            if (keyState.dismissHandler === dismiss) {
                keyState.dismissHandler = null
                keyState.itemCount = 0
                keyState.selectedIndex = 0
            }
        }
    }
}

/** Cuộn ít nhất có thể để hàng [index] nằm trọn trong khung. */
internal suspend fun LazyListState.ensureItemVisible(index: Int) {
    if (index < 0) return
    val info = layoutInfo
    val item = info.visibleItemsInfo.firstOrNull { it.index == index }
    if (item == null) {
        scrollToItem(index)
        return
    }
    val end = info.viewportEndOffset - info.afterContentPadding
    when {
        item.offset < 0 -> scrollBy(item.offset.toFloat())
        item.offset + item.size > end -> scrollBy((item.offset + item.size - end).toFloat())
    }
}

// ───────────────────────────── 1. Popup chọn tệp '@' (Debounced File Search) ─────────────────────────────

@Composable
fun ComposerAtFilePopup(
    daemonUrl: String,
    daemonToken: String,
    sessionCwd: String,
    query: String,
    onSelectFile: (FileSearchHit) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    keyState: ComposerPopupKeyState = rememberComposerPopupKeyState(),
) {
    val rootDir = sessionCwd.trim().ifEmpty { "/home/thanh" }
    var hits by remember { mutableStateOf<List<FileSearchHit>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    LaunchedEffect(daemonUrl, daemonToken, rootDir, query) {
        loading = true
        failed = false
        if (query.isNotEmpty()) {
            delay(160L) // Debounce khi gõ phím
        }
        val res = withContext(Dispatchers.IO) {
            DaemonApi.searchFiles(
                baseUrl = daemonUrl,
                token = daemonToken,
                root = rootDir,
                query = query,
                mode = "name",
                allowEmptyQuery = true,
            )
        }
        loading = false
        res.onSuccess { list ->
            hits = list.take(60)
        }.onFailure {
            failed = true
            hits = emptyList()
        }
    }

    RegisterPopupKeys(
        keyState = keyState,
        itemCount = hits.size,
        onAccept = { i -> hits.getOrNull(i)?.let(onSelectFile) },
        onDismiss = onDismiss,
    )
    // Kết quả mới: về hàng đầu.
    LaunchedEffect(hits) {
        keyState.selectedIndex = 0
        if (hits.isNotEmpty()) listState.scrollToItem(0)
    }
    LaunchedEffect(keyState.selectedIndex) {
        if (keyState.selectedIndex in hits.indices) listState.ensureItemVisible(keyState.selectedIndex)
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .popupPanel(),
    ) {
        PopupHeader(
            title = "Chèn tệp",
            detail = rootDir,
            detailMono = true,
            loading = loading,
            onDismiss = onDismiss,
        )
        HDivider()

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(PopupBodyHeight),
        ) {
            when {
                !loading && hits.isEmpty() -> {
                    PopupNotice(
                        text = if (failed) {
                            "Không đọc được thư mục. Kiểm tra kết nối daemon."
                        } else if (query.isNotEmpty()) {
                            "Không có tệp nào khớp \"$query\""
                        } else {
                            "Thư mục này chưa có tệp"
                        },
                    )
                }

                else -> {
                    val cleanRootPrefix = "${rootDir.trimEnd('/')}/"
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(6.dp),
                    ) {
                        itemsIndexed(hits, key = { _, it -> it.path }) { index, hit ->
                            val parentDir = hit.path.removePrefix(cleanRootPrefix).substringBeforeLast('/', "")
                            val (ic, _) = fileIconAndTintFor(hit.name, hit.type)
                            val selected = index == keyState.selectedIndex
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 44.dp)
                                    .clip(RoundedCornerShape(Radius.md))
                                    .background(if (selected) ElevatedSurface else Color.Transparent)
                                    .clickable { onSelectFile(hit) }
                                    .padding(horizontal = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                LineIcon(ic, if (selected) TextPrimary else TextSecondary, size = 16.dp)
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = hit.name,
                                    color = TextPrimary,
                                    fontSize = TextSize.body,
                                    fontFamily = MonoFont,
                                    fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = parentDir,
                                    color = TextMuted,
                                    fontSize = TextSize.caption,
                                    fontFamily = MonoFont,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

// ───────────────────────────── 2. Menu lệnh '/' (GET /api/commands) ─────────────────────────────

private const val InAppCommandSource = "Trong app"
private val InAppCommandNames = setOf("context", "compact", "effort", "clear", "model", "status", "diff")

private sealed class SlashDisplayRow {
    class Header(val title: String) : SlashDisplayRow()
    class Item(val commandIndex: Int, val command: SlashCommandItem) : SlashDisplayRow()
}

/** Các lệnh trong app luôn sẵn sàng cho mọi agent (không phụ thuộc CLI). */
private fun inAppSlashCommands(agentId: String): List<SlashCommandItem> = listOf(
    SlashCommandItem(
        name = "context",
        description = "Xem ngữ cảnh đã dùng và ngưỡng tự thu gọn",
        isBuiltIn = true,
        agent = agentId,
        source = InAppCommandSource,
    ),
    SlashCommandItem(
        name = "compact",
        description = "Thu gọn ngữ cảnh phiên đang mở",
        isBuiltIn = true,
        agent = agentId,
        source = InAppCommandSource,
    ),
    SlashCommandItem(
        name = "effort",
        description = "Chọn model và mức suy nghĩ cho phiên",
        isBuiltIn = true,
        agent = agentId,
        source = InAppCommandSource,
    ),
    SlashCommandItem(
        name = "diff",
        description = "Xem tổng hợp tất cả tệp đã sửa trong phiên",
        isBuiltIn = true,
        agent = agentId,
        source = InAppCommandSource,
    ),
)

@Composable
fun ComposerSlashCommandPopup(
    daemonUrl: String,
    daemonToken: String,
    activeAgentId: String,
    sessionCwd: String,
    query: String,
    onSelectCommand: (SlashCommandItem) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    keyState: ComposerPopupKeyState = rememberComposerPopupKeyState(),
) {
    val cleanAgent = activeAgentId.trim().lowercase().ifEmpty { "claude" }
    val cleanCwd = sessionCwd.trim().ifEmpty { "/home/thanh" }
    var fetchedCommands by remember(cleanAgent) {
        mutableStateOf(DaemonApi.builtInCommandsFor(cleanAgent))
    }
    var loading by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    LaunchedEffect(daemonUrl, daemonToken, cleanAgent, cleanCwd) {
        loading = true
        val res = withContext(Dispatchers.IO) {
            DaemonApi.fetchCommands(
                baseUrl = daemonUrl,
                token = daemonToken,
                agent = cleanAgent,
                cwd = cleanCwd,
            )
        }
        loading = false
        res.onSuccess { list ->
            if (list.isNotEmpty()) {
                fetchedCommands = list
            }
        }
    }

    // Gộp lệnh "Trong app" (/context, /compact, /effort) với lệnh có sẵn/tuỳ chỉnh, bỏ trùng tên.
    val allCommands = remember(cleanAgent, fetchedCommands) {
        val merged = LinkedHashMap<String, SlashCommandItem>()
        for (cmd in inAppSlashCommands(cleanAgent)) {
            merged[cmd.name.lowercase()] = cmd
        }
        for (cmd in fetchedCommands) {
            val key = cmd.name.lowercase()
            if (key !in merged) {
                merged[key] = cmd
            }
        }
        merged.values.toList()
    }

    val (orderedCommands, displayRows) = remember(allCommands, query) {
        val q = query.trim().lowercase()
        val matched = if (q.isEmpty()) {
            allCommands
        } else {
            // Tên bắt đầu bằng q lên trước, rồi tên chứa q, rồi mô tả chứa q.
            allCommands
                .mapNotNull { cmd ->
                    val name = cmd.name.lowercase()
                    val rank = when {
                        name.startsWith(q) -> 0
                        name.contains(q) -> 1
                        cmd.description.lowercase().contains(q) -> 2
                        else -> return@mapNotNull null
                    }
                    rank to cmd
                }
                .sortedBy { it.first }
                .map { it.second }
        }
        val (inApp, others) = matched.partition { it.name.lowercase() in InAppCommandNames }
        val ordered = inApp + others
        val rows = buildList {
            var idx = 0
            if (inApp.isNotEmpty()) {
                add(SlashDisplayRow.Header(InAppCommandSource))
                inApp.forEach { cmd ->
                    add(SlashDisplayRow.Item(idx++, cmd))
                }
            }
            if (others.isNotEmpty()) {
                add(SlashDisplayRow.Header("Tuỳ chỉnh"))
                others.forEach { cmd ->
                    add(SlashDisplayRow.Item(idx++, cmd))
                }
            }
        }
        ordered to rows
    }

    RegisterPopupKeys(
        keyState = keyState,
        itemCount = orderedCommands.size,
        onAccept = { i -> orderedCommands.getOrNull(i)?.let(onSelectCommand) },
        onDismiss = onDismiss,
    )
    LaunchedEffect(orderedCommands) {
        keyState.selectedIndex = 0
        if (displayRows.isNotEmpty()) listState.scrollToItem(0)
    }
    LaunchedEffect(keyState.selectedIndex, displayRows) {
        val target = displayRows.indexOfFirst {
            it is SlashDisplayRow.Item && it.commandIndex == keyState.selectedIndex
        }
        if (target >= 0) {
            val headerIndex = if (target > 0 && displayRows[target - 1] is SlashDisplayRow.Header) target - 1 else target
            listState.ensureItemVisible(headerIndex)
            listState.ensureItemVisible(target)
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .popupPanel(),
    ) {
        val agentVis = agentVisualFor(cleanAgent)
        PopupHeader(
            title = "Lệnh",
            detail = agentVis.displayName,
            dot = agentVis.tint,
            loading = loading,
            onDismiss = onDismiss,
        )
        HDivider()

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(PopupBodyHeight),
        ) {
            if (orderedCommands.isEmpty()) {
                PopupNotice(text = "Không có lệnh nào khớp \"/$query\". Nhấn Gửi để chuyển thẳng tới CLI.")
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(6.dp),
                ) {
                    itemsIndexed(
                        items = displayRows,
                        key = { _, row ->
                            when (row) {
                                is SlashDisplayRow.Header -> "header-${row.title}"
                                is SlashDisplayRow.Item -> "cmd-${row.command.name}"
                            }
                        },
                    ) { _, row ->
                        when (row) {
                            is SlashDisplayRow.Header -> SectionHeader(
                                text = row.title,
                                modifier = Modifier.padding(horizontal = 10.dp),
                            )
                            is SlashDisplayRow.Item -> {
                                val cmd = row.command
                                val selected = row.commandIndex == keyState.selectedIndex
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 44.dp)
                                        .clip(RoundedCornerShape(Radius.md))
                                        .background(if (selected) ElevatedSurface else Color.Transparent)
                                        .clickable { onSelectCommand(cmd) }
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = cmd.displayCommand,
                                        color = TextPrimary,
                                        fontSize = TextSize.body,
                                        fontFamily = MonoFont,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.widthIn(min = 96.dp, max = 200.dp),
                                    )
                                    Spacer(Modifier.width(12.dp))
                                    Text(
                                        text = cmd.description,
                                        color = TextSecondary,
                                        fontSize = TextSize.body,
                                        lineHeight = 20.sp,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (!cmd.isBuiltIn) {
                                        Spacer(Modifier.width(10.dp))
                                        Text(
                                            text = cmd.source.ifEmpty { "Tuỳ chỉnh" },
                                            color = TextMuted,
                                            fontSize = TextSize.caption,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.widthIn(max = 140.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Khung bảng nổi trên ô nhập: nằm đè lên nội dung nên cần viền mảnh để tách lớp. */
private fun Modifier.popupPanel(): Modifier {
    val shape = RoundedCornerShape(Radius.lg)
    return this
        .clip(shape)
        .background(PanelBg)
        .border(1.dp, Hairline, shape)
}

@Composable
private fun PopupHeader(
    title: String,
    detail: String,
    loading: Boolean,
    onDismiss: () -> Unit,
    detailMono: Boolean = false,
    dot: Color? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(44.dp)
            .padding(start = 16.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            color = TextSecondary,
            fontSize = TextSize.caption,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
        )
        Spacer(Modifier.width(10.dp))
        if (dot != null) {
            StatusDot(dot, size = 6.dp)
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text = detail,
            color = TextMuted,
            fontSize = TextSize.caption,
            fontFamily = if (detailMono) MonoFont else AppFont,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (loading) {
            Spacer(Modifier.width(8.dp))
            SpinningRing(color = TextMuted, size = 13.dp, stroke = 1.8.dp)
            Spacer(Modifier.width(4.dp))
        }
        AppIconButton(Ic.CLOSE, onClick = onDismiss, size = 40.dp, iconSize = 16.dp, contentDescription = "Đóng")
    }
}

@Composable
private fun PopupNotice(text: String) {
    Text(
        text = text,
        color = TextMuted,
        fontSize = TextSize.body,
        lineHeight = 20.sp,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
    )
}

// ───────────────────────────── Hộp thoại cho lệnh /status ─────────────────────────────

@Composable
fun SlashStatusDialog(
    sessionId: String?,
    sessionTitle: String,
    sessionState: String,
    agentId: String,
    model: String,
    cwd: String,
    sseConnected: Boolean,
    healthOk: Boolean,
    messageCount: Int,
    onSendStatusToCli: () -> Unit,
    onDismiss: () -> Unit,
) {
    val vis = agentVisualFor(agentId)
    AppDialog(
        title = "Trạng thái phiên",
        onDismiss = onDismiss,
        subtitle = sessionTitle,
        actions = {
            AppButton("Đóng", onClick = onDismiss, kind = ButtonKind.Ghost)
            AppButton(
                label = "Gửi /status tới CLI",
                onClick = {
                    onDismiss()
                    onSendStatusToCli()
                },
                kind = ButtonKind.Primary,
            )
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            StatusKVRow("Agent", vis.displayName, dot = vis.tint)
            StatusKVRow("Model", model.ifEmpty { "Mặc định của agent" }, mono = model.isNotEmpty())
            StatusKVRow("Mã phiên", sessionId ?: "Chưa khởi tạo", mono = sessionId != null)
            StatusKVRow("Trạng thái", sessionStateLabel(sessionState))
            StatusKVRow("Thư mục", cwd, mono = true)
            StatusKVRow("Số mục hội thoại", "$messageCount")
            StatusKVRow(
                label = "Kết nối daemon",
                value = when {
                    sseConnected -> "Đã nối"
                    healthOk -> "Sẵn sàng, chưa nối luồng"
                    else -> "Mất kết nối"
                },
                dot = when {
                    sseConnected -> StatusGreen
                    healthOk -> StatusAmber
                    else -> DangerRed
                },
            )
        }
    }
}

private fun sessionStateLabel(state: String): String = when (state.trim().lowercase()) {
    "running" -> "Đang chạy"
    "stopping" -> "Đang dừng"
    "compacting" -> "Đang thu gọn ngữ cảnh"
    "error" -> "Có lỗi"
    "idle" -> "Đang rảnh"
    "" -> "Chưa rõ"
    else -> state
}

@Composable
private fun StatusKVRow(
    label: String,
    value: String,
    mono: Boolean = false,
    dot: Color? = null,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            color = TextMuted,
            fontSize = TextSize.body,
            maxLines = 1,
            softWrap = false,
        )
        Spacer(Modifier.width(16.dp))
        Row(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (dot != null) {
                StatusDot(dot, size = 7.dp)
                Spacer(Modifier.width(7.dp))
            }
            Text(
                text = value,
                color = TextPrimary,
                fontSize = TextSize.body,
                fontFamily = if (mono) MonoFont else AppFont,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
