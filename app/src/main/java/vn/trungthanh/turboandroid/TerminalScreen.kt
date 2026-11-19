package vn.trungthanh.turboandroid

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val MAX_TERMINALS = 4
private const val MAX_SCROLLBACK_LINES = 5000

@Composable
fun TerminalScreen(
    daemonUrl: String,
    daemonToken: String,
    selectedProjectPath: String,
    projects: List<ProjectItem>,
    sidePanelCollapsed: Boolean = true,
    onToggleSidePanel: (() -> Unit)? = null,
    pendingTerminalCwd: String? = null,
    onConsumePendingTerminalCwd: () -> Unit = {},
    onSelectProjectPath: (String) -> Unit,
    onOpenPreview: (port: Int, path: String) -> Unit = { _, _ -> },
    onOpenCommandPalette: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val projectRoot = selectedProjectPath.trim().ifEmpty { "/home/thanh" }

    val terminals = remember { mutableStateListOf<TerminalSessionInfo>() }
    val emulators = remember { mutableStateMapOf<String, Vt100Emulator>() }
    val streams = remember { mutableStateMapOf<String, TerminalSseStream>() }
    val renderTickByTerm = remember { mutableStateMapOf<String, Int>() }

    var activeTerminalId by rememberSaveable { mutableStateOf<String?>(null) }
    var fontSizeSp by rememberSaveable { mutableIntStateOf(13) }
    var ctrlSticky by rememberSaveable { mutableStateOf(false) }
    var altSticky by rememberSaveable { mutableStateOf(false) }
    var commandLineInput by rememberSaveable { mutableStateOf("") }

    var spawning by remember { mutableStateOf(false) }
    var errorNotice by remember { mutableStateOf<String?>(null) }
    var showProjectSwitcher by rememberSaveable { mutableStateOf(false) }
    var showFolderPicker by rememberSaveable { mutableStateOf(false) }

    val listState = rememberLazyListState()

    fun attachStream(term: TerminalSessionInfo) {
        if (streams.containsKey(term.id)) return
        val emulator = emulators.getOrPut(term.id) {
            Vt100Emulator(cols = term.cols, rows = term.rows)
        }
        val stream = TerminalSseStream(
            baseUrl = daemonUrl,
            token = daemonToken,
            terminalId = term.id,
            initialSinceSeq = 0,
            onConnectionState = { _ -> },
            onOutput = { chunk, _ ->
                emulator.feed(chunk)
                val newTitle = emulator.windowTitle
                if (newTitle.isNotBlank()) {
                    val idx = terminals.indexOfFirst { it.id == term.id }
                    if (idx >= 0 && terminals[idx].title != newTitle) {
                        terminals[idx] = terminals[idx].copy(title = newTitle)
                    }
                }
                renderTickByTerm[term.id] = (renderTickByTerm[term.id] ?: 0) + 1
            },
            onExited = { code ->
                emulator.feed("\r\n\u001b[33m[Tiến trình shell đã kết thúc${code?.let { " (mã $it)" }.orEmpty()}]\u001b[0m\r\n")
                val idx = terminals.indexOfFirst { it.id == term.id }
                if (idx >= 0) {
                    terminals[idx] = terminals[idx].copy(alive = false)
                }
                renderTickByTerm[term.id] = (renderTickByTerm[term.id] ?: 0) + 1
            },
        )
        streams[term.id] = stream
        stream.start()
    }

    fun spawnNewTerminal(targetCwd: String = projectRoot) {
        if (spawning) return
        if (terminals.count { it.alive } >= MAX_TERMINALS) {
            errorNotice = "Đã đạt giới hạn tối đa $MAX_TERMINALS phiên Terminal đang mở. Hãy đóng bớt 1 tab."
            return
        }
        val cleanCwd = targetCwd.trim().ifEmpty { projectRoot }
        val cols = (96 * 13 / fontSizeSp.coerceAtLeast(10)).coerceIn(40, 180)
        val rows = (28 * 13 / fontSizeSp.coerceAtLeast(10)).coerceIn(12, 80)

        spawning = true
        errorNotice = null
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.createTerminal(daemonUrl, daemonToken, cwd = cleanCwd, cols = cols, rows = rows)
            }
            spawning = false
            res.onSuccess { created ->
                if (terminals.none { it.id == created.id }) {
                    terminals.add(created)
                }
                activeTerminalId = created.id
                attachStream(created)
            }.onFailure { err ->
                errorNotice = "Không mở được Terminal tại \"$cleanCwd\": ${err.message}"
            }
        }
    }

    fun closeTerminalTab(term: TerminalSessionInfo) {
        streams.remove(term.id)?.stop()
        emulators.remove(term.id)
        renderTickByTerm.remove(term.id)
        val idx = terminals.indexOfFirst { it.id == term.id }
        if (idx >= 0) {
            terminals.removeAt(idx)
            if (activeTerminalId == term.id) {
                activeTerminalId = terminals.getOrNull(idx.coerceAtMost(terminals.lastIndex))?.id
            }
        }
        scope.launch {
            withContext(Dispatchers.IO) {
                DaemonApi.killTerminal(daemonUrl, daemonToken, term.id)
            }
        }
    }

    fun sendRawInput(data: String) {
        val termId = activeTerminalId ?: return
        if (data.isEmpty()) return
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.sendTerminalInput(daemonUrl, daemonToken, termId, data)
            }
            res.onFailure { err ->
                errorNotice = "Gửi dữ liệu vào Terminal thất bại: ${err.message}"
            }
        }
    }

    fun sendTextWithStickyModifiers(rawText: String) {
        if (rawText.isEmpty()) return
        if (ctrlSticky && rawText.length == 1) {
            val ch = rawText[0].uppercaseChar()
            val payload = if (ch in 'A'..'Z') {
                (ch.code - 64).toChar().toString()
            } else {
                when (ch) {
                    '[' -> "\u001b"
                    '\\' -> "\u001c"
                    ']' -> "\u001d"
                    '^' -> "\u001e"
                    '_' -> "\u001f"
                    else -> rawText
                }
            }
            ctrlSticky = false
            sendRawInput(payload)
            return
        }
        if (altSticky) {
            altSticky = false
            sendRawInput("\u001b$rawText")
            return
        }
        sendRawInput(rawText)
    }

    fun adjustFontSize(newSizeSp: Int) {
        val clamped = newSizeSp.coerceIn(10, 22)
        if (clamped == fontSizeSp) return
        fontSizeSp = clamped
        val termId = activeTerminalId ?: return
        val cols = (96 * 13 / clamped).coerceIn(40, 200)
        val rows = (28 * 13 / clamped).coerceIn(12, 90)
        emulators[termId]?.resize(cols, rows)
        renderTickByTerm[termId] = (renderTickByTerm[termId] ?: 0) + 1
        scope.launch {
            withContext(Dispatchers.IO) {
                DaemonApi.resizeTerminal(daemonUrl, daemonToken, termId, cols, rows)
            }
        }
    }

    // Khởi tạo danh sách terminal từ GET /api/terminals
    LaunchedEffect(daemonUrl, daemonToken) {
        val res = withContext(Dispatchers.IO) {
            DaemonApi.fetchTerminals(daemonUrl, daemonToken)
        }
        val existing = res.getOrNull().orEmpty()
        if (existing.isNotEmpty()) {
            existing.forEach { t ->
                if (terminals.none { it.id == t.id }) {
                    terminals.add(t)
                }
                attachStream(t)
            }
            if (activeTerminalId == null || terminals.none { it.id == activeTerminalId }) {
                activeTerminalId = existing.first().id
            }
        } else if (terminals.isEmpty() && pendingTerminalCwd.isNullOrBlank()) {
            spawnNewTerminal(projectRoot)
        }
    }

    // Xử lý yêu cầu "Mở Terminal ở đây" từ Explorer hoặc ProjectsSidebar hoặc CommandPalette
    LaunchedEffect(pendingTerminalCwd) {
        val reqCwd = pendingTerminalCwd?.trim().orEmpty()
        if (reqCwd.isNotEmpty()) {
            onConsumePendingTerminalCwd()
            val matching = terminals.firstOrNull { it.cwd == reqCwd && it.alive }
            if (matching != null) {
                activeTerminalId = matching.id
            } else if (terminals.count { it.alive } < MAX_TERMINALS) {
                spawnNewTerminal(reqCwd)
            } else {
                // Nếu đã đủ 4 terminal thì gửi lệnh cd tới terminal đang mở
                val active = terminals.firstOrNull { it.id == activeTerminalId } ?: terminals.firstOrNull()
                if (active != null) {
                    activeTerminalId = active.id
                    val escaped = reqCwd.replace("'", "'\\''")
                    sendRawInput("cd '$escaped'\r")
                }
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            streams.values.forEach { it.stop() }
            streams.clear()
        }
    }

    val activeTerminal = terminals.firstOrNull { it.id == activeTerminalId } ?: terminals.firstOrNull()
    if (activeTerminal != null && activeTerminalId != activeTerminal.id) {
        activeTerminalId = activeTerminal.id
    }
    val activeTick = activeTerminal?.let { renderTickByTerm[it.id] ?: 0 } ?: 0
    val activeEmulator = activeTerminal?.let { emulators[it.id] }
    val renderedLines = remember(activeTerminal?.id, activeTick) {
        activeEmulator?.renderLines() ?: emptyList()
    }
    val detectedPreviewTargets = remember(activeTerminal?.id, activeTick, renderedLines.size) {
        extractPreviewTargetsFromTerminalLines(renderedLines.takeLast(250).map { it.text })
    }

    LaunchedEffect(activeTerminal?.id, renderedLines.size, activeTick) {
        if (renderedLines.isNotEmpty()) {
            listState.scrollToItem(renderedLines.lastIndex)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBg)
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown || activeTerminal == null) {
                    return@onPreviewKeyEvent false
                }
                if (event.isCtrlPressed) {
                    when (event.key) {
                        Key.C -> {
                            sendRawInput("\u0003")
                            return@onPreviewKeyEvent true
                        }
                        Key.D -> {
                            sendRawInput("\u0004")
                            return@onPreviewKeyEvent true
                        }
                        Key.Z -> {
                            sendRawInput("\u001a")
                            return@onPreviewKeyEvent true
                        }
                        Key.L -> {
                            sendRawInput("\u000c")
                            return@onPreviewKeyEvent true
                        }
                        else -> {}
                    }
                }
                when (event.key) {
                    Key.DirectionUp -> {
                        sendRawInput("\u001b[A")
                        true
                    }
                    Key.DirectionDown -> {
                        sendRawInput("\u001b[B")
                        true
                    }
                    Key.DirectionRight -> {
                        sendRawInput("\u001b[C")
                        true
                    }
                    Key.DirectionLeft -> {
                        sendRawInput("\u001b[D")
                        true
                    }
                    Key.Escape -> {
                        sendRawInput("\u001b")
                        true
                    }
                    Key.Tab -> {
                        sendRawInput("\t")
                        true
                    }
                    else -> false
                }
            },
    ) {
        // Thanh tiêu đề & Tab các phiên Terminal (Tối đa 4)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .background(PanelBg)
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onToggleSidePanel != null) {
                HeaderSidebarToggleButton(
                    isPanelVisible = !sidePanelCollapsed,
                    onToggle = onToggleSidePanel,
                )
                Spacer(Modifier.width(8.dp))
            }
            // Project Chip
            val projName = projectRoot.trimEnd('/').substringAfterLast('/').ifEmpty { projectRoot }
            Row(
                modifier = Modifier
                    .height(36.dp)
                    .widthIn(max = 200.dp)
                    .surfaceCard(radius = 10.dp, bg = CardSurface)
                    .clickable { showProjectSwitcher = true }
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LineIcon(Ic.FOLDER, ClaudeAmber, size = 14.dp)
                Spacer(Modifier.width(5.dp))
                Text(
                    text = projName,
                    color = TextPrimary,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(Modifier.width(4.dp))
                LineIcon(Ic.CHEVRON_DOWN, TextSecondary, size = 12.dp)
            }

            Spacer(Modifier.width(8.dp))

            // Danh sách Tab Terminal
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                terminals.forEachIndexed { index, term ->
                    val selected = term.id == activeTerminal?.id
                    Row(
                        modifier = Modifier
                            .height(36.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .background(if (selected) ElevatedSurface else CardSurface)
                            .border(
                                1.dp,
                                if (selected) ClaudeAmber.copy(alpha = 0.55f) else Hairline,
                                RoundedCornerShape(9.dp),
                            )
                            .clickable { activeTerminalId = term.id }
                            .padding(start = 10.dp, end = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        StatusDot(
                            color = if (term.alive) StatusGreen else TextMuted,
                            size = 6.dp,
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "#${index + 1} ${term.title}",
                            color = if (selected) TextPrimary else TextSecondary,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                        )
                        Spacer(Modifier.width(6.dp))
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .clickable { closeTerminalTab(term) },
                            contentAlignment = Alignment.Center,
                        ) {
                            LineIcon(Ic.CLOSE, TextSecondary, size = 12.dp)
                        }
                    }
                }

                // Nút "+ Terminal" (tối đa 4)
                val canAdd = terminals.count { it.alive } < MAX_TERMINALS && !spawning
                Row(
                    modifier = Modifier
                        .height(36.dp)
                        .surfaceCard(
                            radius = 9.dp,
                            bg = if (canAdd) ClaudeAmber.copy(alpha = 0.16f) else CardSurface,
                            borderColor = if (canAdd) ClaudeAmber.copy(alpha = 0.45f) else Hairline,
                        )
                        .clickable(enabled = canAdd) { spawnNewTerminal(projectRoot) }
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (spawning) {
                        SpinningRing(color = ClaudeAmber, size = 12.dp, stroke = 1.6.dp)
                    } else {
                        LineIcon(Ic.PLUS, if (canAdd) ClaudeAmber else TextMuted, size = 13.dp)
                    }
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "Mới (${terminals.count { it.alive }}/$MAX_TERMINALS)",
                        color = if (canAdd) ClaudeAmber else TextMuted,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                    )
                }
            }

            Spacer(Modifier.width(8.dp))

            // Điều chỉnh cỡ chữ (− / +)
            Row(
                modifier = Modifier
                    .height(36.dp)
                    .surfaceCard(radius = 9.dp, bg = CardSurface)
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { adjustFontSize(fontSizeSp - 1) },
                    contentAlignment = Alignment.Center,
                ) {
                    LineIcon(Ic.MINUS, TextSecondary, size = 13.dp)
                }
                Text(
                    text = "${fontSizeSp}sp",
                    color = TextPrimary,
                    fontSize = 11.5.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { adjustFontSize(fontSizeSp + 1) },
                    contentAlignment = Alignment.Center,
                ) {
                    LineIcon(Ic.PLUS, TextSecondary, size = 13.dp)
                }
            }

            Spacer(Modifier.width(6.dp))
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .surfaceCard(radius = 9.dp, bg = CardSurface)
                    .clickable(onClick = onOpenCommandPalette),
                contentAlignment = Alignment.Center,
            ) {
                LineIcon(Ic.SEARCH, TextSecondary, size = 15.dp)
            }
        }
        HDivider()

        if (errorNotice != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(DangerRed.copy(alpha = 0.14f))
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LineIcon(Ic.SHIELD_ALERT, DangerRed, size = 14.dp)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = errorNotice.orEmpty(),
                    color = DangerRed,
                    fontSize = 12.sp,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "Đóng",
                    color = TextSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.clickable { errorNotice = null },
                )
            }
            HDivider()
        }

        // Thanh phát hiện Dev Server cục bộ (vd: "Local: http://localhost:5173") để mở trực tiếp trong trang Xem trước
        if (detectedPreviewTargets.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(CodexGreen.copy(alpha = 0.12f))
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LineIcon(Ic.EYE, CodexGreen, size = 15.dp)
                Text(
                    text = "Phát hiện Web Server:",
                    color = TextPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                )
                detectedPreviewTargets.forEach { target ->
                    Row(
                        modifier = Modifier
                            .height(28.dp)
                            .clip(RoundedCornerShape(7.dp))
                            .background(ClaudeAmber)
                            .clickable { onOpenPreview(target.port, target.path) }
                            .padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LineIcon(Ic.EYE, Color(0xFF0B0C0E), size = 12.dp, stroke = 2.1.dp)
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = "Xem trước :${target.port}${if (target.path != "/") target.path else ""}",
                            color = Color(0xFF0B0C0E),
                            fontSize = 11.5.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                        )
                    }
                }
            }
            HDivider()
        }

        // Vùng hiển thị màn hình VT100 (hỗ trợ pinch-to-zoom cỡ chữ & cuộn ngược 5,000 dòng) + Bảng danh sách phiên bên trái
        Row(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            AnimatedVisibility(
                visible = !sidePanelCollapsed,
                enter = expandHorizontally(animationSpec = tween(180)) + fadeIn(animationSpec = tween(180)),
                exit = shrinkHorizontally(animationSpec = tween(180)) + fadeOut(animationSpec = tween(180)),
            ) {
                Row(Modifier.fillMaxHeight()) {
                    Column(
                        modifier = Modifier
                            .width(220.dp)
                            .fillMaxHeight()
                            .background(PanelBg)
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "PHIÊN TERMINAL",
                                color = TextMuted,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.7.sp,
                            )
                            Text(
                                text = "${terminals.count { it.alive }}/$MAX_TERMINALS",
                                color = TextSecondary,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                            )
                        }
                        terminals.forEachIndexed { idx, term ->
                            val selected = term.id == activeTerminal?.id
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .surfaceCard(
                                        radius = 8.dp,
                                        bg = if (selected) ClaudeAmber.copy(alpha = 0.14f) else CardSurface,
                                        borderColor = if (selected) ClaudeAmber.copy(alpha = 0.5f) else Hairline,
                                    )
                                    .clickable { activeTerminalId = term.id }
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                StatusDot(if (term.alive) StatusGreen else TextMuted, size = 7.dp)
                                Spacer(Modifier.width(7.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = "#${idx + 1} ${term.title}",
                                        color = if (selected) TextPrimary else TextSecondary,
                                        fontSize = 12.sp,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = term.cwd,
                                        color = TextMuted,
                                        fontSize = 10.5.sp,
                                        fontFamily = FontFamily.Monospace,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .size(22.dp)
                                        .clip(CircleShape)
                                        .clickable { closeTerminalTab(term) },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    LineIcon(Ic.CLOSE, TextMuted, size = 11.dp)
                                }
                            }
                        }
                        val canSpawn = terminals.count { it.alive } < MAX_TERMINALS && !spawning
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(36.dp)
                                .surfaceCard(
                                    radius = 8.dp,
                                    bg = if (canSpawn) ClaudeAmber.copy(alpha = 0.16f) else CardSurface,
                                    borderColor = if (canSpawn) ClaudeAmber.copy(alpha = 0.45f) else Hairline,
                                )
                                .clickable(enabled = canSpawn) { spawnNewTerminal(projectRoot) }
                                .padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            LineIcon(Ic.PLUS, if (canSpawn) ClaudeAmber else TextMuted, size = 13.dp)
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "Mở phiên mới",
                                color = if (canSpawn) ClaudeAmber else TextMuted,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                    VDivider()
                }
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .background(Color(0xFF090A0D))
                .pointerInput(Unit) {
                    var accumZoom = 1f
                    detectTransformGestures { _, _, zoom, _ ->
                        accumZoom *= zoom
                        if (accumZoom > 1.18f) {
                            accumZoom = 1f
                            adjustFontSize(fontSizeSp + 1)
                        } else if (accumZoom < 0.84f) {
                            accumZoom = 1f
                            adjustFontSize(fontSizeSp - 1)
                        }
                    }
                },
        ) {
            if (activeTerminal == null) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        IconTile(Ic.TERMINAL, ClaudeAmber, boxSize = 44.dp, radius = 12.dp, iconSize = 22.dp)
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = if (spawning) "Đang mở bash -l (user thanh)…" else "Chưa có phiên Terminal nào đang mở",
                            color = TextSecondary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.height(10.dp))
                        if (!spawning) {
                            Box(
                                modifier = Modifier
                                    .height(38.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(ClaudeAmber)
                                    .clickable { spawnNewTerminal(projectRoot) }
                                    .padding(horizontal = 16.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "Mở Terminal tại $projectRoot",
                                    color = Color(0xFF0B0C0E),
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    contentPadding = PaddingValues(bottom = 12.dp),
                ) {
                    itemsIndexed(renderedLines, key = { idx, _ -> idx }) { _, lineAnnotated ->
                        val lineTarget = remember(lineAnnotated.text) {
                            extractPreviewTargetsFromTerminalLines(listOf(lineAnnotated.text)).firstOrNull()
                        }
                        if (lineTarget != null) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(5.dp))
                                    .clickable { onOpenPreview(lineTarget.port, lineTarget.path) }
                                    .padding(vertical = 1.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = lineAnnotated,
                                    color = Color(0xFFE5E7EB),
                                    fontSize = fontSizeSp.sp,
                                    lineHeight = (fontSizeSp + 5).sp,
                                    fontFamily = FontFamily.Monospace,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                Spacer(Modifier.width(8.dp))
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(5.dp))
                                        .background(CodexGreen.copy(alpha = 0.2f))
                                        .border(1.dp, CodexGreen.copy(alpha = 0.5f), RoundedCornerShape(5.dp))
                                        .padding(horizontal = 7.dp, vertical = 2.dp),
                                ) {
                                    Text(
                                        text = "Xem trước :${lineTarget.port} →",
                                        color = CodexGreen,
                                        fontSize = 10.5.sp,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold,
                                        style = TextStyle(fontFeatureSettings = "tnum"),
                                    )
                                }
                            }
                        } else {
                            Text(
                                text = lineAnnotated,
                                color = Color(0xFFE5E7EB),
                                fontSize = fontSizeSp.sp,
                                lineHeight = (fontSizeSp + 5).sp,
                                fontFamily = FontFamily.Monospace,
                            )
                        }
                    }
                }
            }
        }
        }

        HDivider()

        // Hàng phím phụ chuyên dụng (Extra Key Row: Esc, Tab, Ctrl sticky, Alt, ↑ ↓ ← →, |, ~, /, -)
        TerminalExtraKeyRow(
            ctrlSticky = ctrlSticky,
            altSticky = altSticky,
            onToggleCtrl = { ctrlSticky = !ctrlSticky },
            onToggleAlt = { altSticky = !altSticky },
            onSendKey = { seq -> sendRawInput(seq) },
            onSendCharWithMods = { ch -> sendTextWithStickyModifiers(ch) },
            onPasteFromClipboard = {
                try {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    val text = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                    if (text.isNotEmpty()) {
                        sendRawInput(text)
                    }
                } catch (_: Exception) {
                }
            },
            onClearScreen = {
                activeTerminal?.let { emulators[it.id]?.clearAll() }
                sendRawInput("\u000c")
            },
        )

        HDivider()

        // Thanh nhập lệnh trực tiếp (hỗ trợ cả gõ từng phím hoặc nhập dòng lệnh hoàn chỉnh với bàn phím ảo)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(PanelBg)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (ctrlSticky) "CTRL+" else if (altSticky) "ALT+" else "thanh$",
                color = if (ctrlSticky || altSticky) ClaudeAmber else StatusGreen,
                fontSize = 13.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(38.dp)
                    .surfaceCard(
                        radius = 9.dp,
                        bg = CodeSurface,
                        borderColor = if (ctrlSticky || altSticky) ClaudeAmber else Hairline,
                    )
                    .padding(horizontal = 11.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (commandLineInput.isEmpty()) {
                    Text(
                        text = if (ctrlSticky) {
                            "Nhập chữ cái để gửi tổ hợp Ctrl (vd: c → ^C, d → ^D)…"
                        } else {
                            "Nhập lệnh bash rồi nhấn Enter (hoặc dùng bàn phím cứng trực tiếp)…"
                        },
                        color = TextMuted,
                        fontSize = 12.5.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = commandLineInput,
                    onValueChange = { updated ->
                        // Nếu Ctrl hoặc Alt sticky đang bật và người dùng vừa gõ 1 ký tự -> gửi tổ hợp ngay
                        if ((ctrlSticky || altSticky) && updated.length == commandLineInput.length + 1) {
                            val typedChar = updated.last().toString()
                            sendTextWithStickyModifiers(typedChar)
                        } else {
                            commandLineInput = updated
                        }
                    },
                    singleLine = true,
                    textStyle = TextStyle(
                        color = TextPrimary,
                        fontSize = 13.5.sp,
                        fontFamily = FontFamily.Monospace,
                    ),
                    cursorBrush = SolidColor(ClaudeAmber),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(
                        onSend = {
                            sendTextWithStickyModifiers(commandLineInput + "\r")
                            commandLineInput = ""
                        },
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .onPreviewKeyEvent { ev ->
                            if (ev.type == KeyEventType.KeyDown && commandLineInput.isEmpty()) {
                                when (ev.key) {
                                    Key.Backspace -> {
                                        sendRawInput("\u007f")
                                        true
                                    }
                                    Key.Enter, Key.NumPadEnter -> {
                                        sendRawInput("\r")
                                        true
                                    }
                                    else -> false
                                }
                            } else {
                                false
                            }
                        },
                )
            }

            Spacer(Modifier.width(8.dp))

            // Nút Enter
            Box(
                modifier = Modifier
                    .height(38.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(ClaudeAmber)
                    .clickable {
                        sendTextWithStickyModifiers(commandLineInput + "\r")
                        commandLineInput = ""
                    }
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "Enter ↵",
                    color = Color(0xFF0B0C0E),
                    fontSize = 12.5.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }

    if (showProjectSwitcher) {
        ProjectQuickSwitchDialog(
            currentProjectPath = projectRoot,
            projects = projects,
            onSelectProject = { path ->
                showProjectSwitcher = false
                onSelectProjectPath(path)
                spawnNewTerminal(path)
            },
            onBrowseFolder = {
                showProjectSwitcher = false
                showFolderPicker = true
            },
            onDismiss = { showProjectSwitcher = false },
        )
    }

    if (showFolderPicker) {
        FolderPickerDialog(
            daemonUrl = daemonUrl,
            daemonToken = daemonToken,
            initialPath = projectRoot,
            title = "Chọn thư mục mở Terminal",
            confirmLabel = "Mở Terminal tại đây",
            onSelectPath = { chosen ->
                showFolderPicker = false
                onSelectProjectPath(chosen)
                spawnNewTerminal(chosen)
            },
            onDismiss = { showFolderPicker = false },
        )
    }
}

@Composable
private fun TerminalExtraKeyRow(
    ctrlSticky: Boolean,
    altSticky: Boolean,
    onToggleCtrl: () -> Unit,
    onToggleAlt: () -> Unit,
    onSendKey: (String) -> Unit,
    onSendCharWithMods: (String) -> Unit,
    onPasteFromClipboard: () -> Unit,
    onClearScreen: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(CardSurface)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ExtraKeyButton("Esc", onClick = { onSendKey("\u001b") })
        ExtraKeyButton("Tab", onClick = { onSendKey("\t") })
        ExtraKeyButton(
            label = "Ctrl",
            active = ctrlSticky,
            onClick = onToggleCtrl,
        )
        ExtraKeyButton(
            label = "Alt",
            active = altSticky,
            onClick = onToggleAlt,
        )
        ExtraKeyButton("↑", onClick = { onSendKey("\u001b[A") })
        ExtraKeyButton("↓", onClick = { onSendKey("\u001b[B") })
        ExtraKeyButton("←", onClick = { onSendKey("\u001b[D") })
        ExtraKeyButton("→", onClick = { onSendKey("\u001b[C") })
        ExtraKeyButton("|", onClick = { onSendCharWithMods("|") })
        ExtraKeyButton("~", onClick = { onSendCharWithMods("~") })
        ExtraKeyButton("/", onClick = { onSendCharWithMods("/") })
        ExtraKeyButton("-", onClick = { onSendCharWithMods("-") })
        ExtraKeyButton("^C", tint = DangerRed, onClick = { onSendKey("\u0003") })
        ExtraKeyButton("^D", onClick = { onSendKey("\u0004") })
        ExtraKeyButton("Dán", onClick = onPasteFromClipboard)
        ExtraKeyButton("Xoá màn", onClick = onClearScreen)
    }
}

@Composable
private fun ExtraKeyButton(
    label: String,
    active: Boolean = false,
    tint: Color = TextPrimary,
    onClick: () -> Unit,
) {
    val bg = when {
        active -> ClaudeAmber
        else -> ElevatedSurface
    }
    val fg = when {
        active -> Color(0xFF0B0C0E)
        else -> tint
    }
    val border = if (active) ClaudeAmber else Hairline

    Box(
        modifier = Modifier
            .height(32.dp)
            .widthIn(min = 38.dp)
            .clip(RoundedCornerShape(7.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(7.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = fg,
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

// ───────────────────────────── Bộ giải mã VT100 & ANSI SGR (16 + 256 màu) ─────────────────────────────

private data class TermCell(
    val ch: Char = ' ',
    val fg: Color = Color.Unspecified,
    val bg: Color = Color.Unspecified,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
)

class Vt100Emulator(
    cols: Int = 96,
    rows: Int = 28,
) {
    var cols: Int = cols.coerceIn(20, 300)
        private set
    var rows: Int = rows.coerceIn(5, 150)
        private set

    var windowTitle: String = ""
        private set

    private val lines = ArrayList<ArrayList<TermCell>>(256)
    private var screenTopLine: Int = 0
    private var cursorRow: Int = 0
    private var cursorCol: Int = 0

    // Trạng thái SGR hiện tại
    private var curFg: Color = Color.Unspecified
    private var curBg: Color = Color.Unspecified
    private var curBold: Boolean = false
    private var curDim: Boolean = false
    private var curItalic: Boolean = false
    private var curUnderline: Boolean = false
    private var curInverse: Boolean = false

    // Máy trạng thái parser escape sequence
    private var parseState: Int = STATE_NORMAL
    private val escBuf = StringBuilder()

    init {
        lines.add(ArrayList())
    }

    @Synchronized
    fun resize(newCols: Int, newRows: Int) {
        cols = newCols.coerceIn(20, 300)
        rows = newRows.coerceIn(5, 150)
    }

    @Synchronized
    fun clearAll() {
        lines.clear()
        lines.add(ArrayList())
        screenTopLine = 0
        cursorRow = 0
        cursorCol = 0
    }

    @Synchronized
    fun feed(chunk: String) {
        for (i in chunk.indices) {
            val c = chunk[i]
            when (parseState) {
                STATE_NORMAL -> handleNormalChar(c)
                STATE_ESC -> handleEscChar(c)
                STATE_CSI -> handleCsiChar(c)
                STATE_OSC -> handleOscChar(c)
                STATE_OSC_ESC -> {
                    if (c == '\\') {
                        finishOsc()
                    }
                    parseState = STATE_NORMAL
                }
            }
        }
        trimScrollback()
    }

    private fun handleNormalChar(c: Char) {
        when (c) {
            '\u001b' -> {
                parseState = STATE_ESC
                escBuf.setLength(0)
            }
            '\r' -> {
                cursorCol = 0
            }
            '\n' -> {
                cursorRow++
                val absIdx = screenTopLine + cursorRow
                while (lines.size <= absIdx) {
                    lines.add(ArrayList())
                }
                if (cursorRow >= rows) {
                    screenTopLine = (lines.size - rows).coerceAtLeast(0)
                    cursorRow = lines.lastIndex - screenTopLine
                }
            }
            '\b', '\u007f' -> {
                if (cursorCol > 0) cursorCol--
            }
            '\t' -> {
                val nextTab = ((cursorCol / 8) + 1) * 8
                while (cursorCol < nextTab) {
                    putChar(' ')
                }
            }
            '\u0007' -> {
                // BEL: bỏ qua
            }
            else -> {
                if (c >= ' ') {
                    putChar(c)
                }
            }
        }
    }

    private fun handleEscChar(c: Char) {
        when (c) {
            '[' -> {
                parseState = STATE_CSI
                escBuf.setLength(0)
            }
            ']' -> {
                parseState = STATE_OSC
                escBuf.setLength(0)
            }
            'c' -> {
                // Full reset
                resetSgr()
                clearAll()
                parseState = STATE_NORMAL
            }
            '(', ')' -> {
                // Charset designation: bỏ qua ký tự kế
                parseState = STATE_NORMAL
            }
            else -> {
                parseState = STATE_NORMAL
            }
        }
    }

    private fun handleCsiChar(c: Char) {
        if (c.code in 0x40..0x7E) {
            val paramsStr = escBuf.toString()
            parseState = STATE_NORMAL
            executeCsi(paramsStr, c)
        } else {
            if (escBuf.length < 64) {
                escBuf.append(c)
            } else {
                parseState = STATE_NORMAL
            }
        }
    }

    private fun handleOscChar(c: Char) {
        when (c) {
            '\u0007' -> {
                finishOsc()
                parseState = STATE_NORMAL
            }
            '\u001b' -> {
                parseState = STATE_OSC_ESC
            }
            else -> {
                if (escBuf.length < 256) {
                    escBuf.append(c)
                }
            }
        }
    }

    private fun finishOsc() {
        val raw = escBuf.toString()
        val semi = raw.indexOf(';')
        if (semi > 0) {
            val cmd = raw.substring(0, semi)
            if (cmd == "0" || cmd == "2") {
                val title = raw.substring(semi + 1).trim()
                if (title.isNotEmpty()) {
                    windowTitle = title.take(36)
                }
            }
        }
        escBuf.setLength(0)
    }

    private fun executeCsi(rawParams: String, finalChar: Char) {
        val clean = rawParams.trimStart('?', '>', '!')
        val parts = if (clean.isEmpty()) emptyList() else clean.split(';')
        val nums = parts.map { it.toIntOrNull() ?: 0 }

        when (finalChar) {
            'm' -> applySgr(if (nums.isEmpty()) listOf(0) else nums)
            'A' -> { // Cursor Up
                val n = (nums.firstOrNull() ?: 1).coerceAtLeast(1)
                cursorRow = (cursorRow - n).coerceAtLeast(0)
            }
            'B' -> { // Cursor Down
                val n = (nums.firstOrNull() ?: 1).coerceAtLeast(1)
                cursorRow = (cursorRow + n).coerceAtMost(rows - 1)
                ensureCurrentLine()
            }
            'C' -> { // Cursor Forward (Right)
                val n = (nums.firstOrNull() ?: 1).coerceAtLeast(1)
                cursorCol = (cursorCol + n).coerceAtMost(cols * 2)
            }
            'D' -> { // Cursor Back (Left)
                val n = (nums.firstOrNull() ?: 1).coerceAtLeast(1)
                cursorCol = (cursorCol - n).coerceAtLeast(0)
            }
            'G', '`' -> { // Cursor Horizontal Absolute (1-based)
                val col1 = (nums.firstOrNull() ?: 1).coerceAtLeast(1)
                cursorCol = col1 - 1
            }
            'd' -> { // Line Position Absolute (1-based)
                val row1 = (nums.firstOrNull() ?: 1).coerceAtLeast(1)
                cursorRow = (row1 - 1).coerceIn(0, rows - 1)
                ensureCurrentLine()
            }
            'H', 'f' -> { // Cursor Position (row;col 1-based)
                val r = (nums.getOrNull(0) ?: 1).coerceAtLeast(1)
                val c = (nums.getOrNull(1) ?: 1).coerceAtLeast(1)
                cursorRow = (r - 1).coerceIn(0, rows - 1)
                cursorCol = (c - 1).coerceAtLeast(0)
                ensureCurrentLine()
            }
            'J' -> { // Erase in Display
                val mode = nums.firstOrNull() ?: 0
                when (mode) {
                    2, 3 -> {
                        // Clear screen
                        for (r in screenTopLine until lines.size) {
                            lines[r].clear()
                        }
                        cursorRow = 0
                        cursorCol = 0
                    }
                    0 -> {
                        // Clear from cursor to end of screen
                        val line = ensureCurrentLine()
                        if (cursorCol < line.size) {
                            line.subList(cursorCol, line.size).clear()
                        }
                        val absIdx = screenTopLine + cursorRow
                        for (r in (absIdx + 1) until lines.size) {
                            lines[r].clear()
                        }
                    }
                    1 -> {
                        // Clear from start of screen to cursor
                        val absIdx = screenTopLine + cursorRow
                        for (r in screenTopLine until absIdx.coerceAtMost(lines.size)) {
                            lines[r].clear()
                        }
                        val line = ensureCurrentLine()
                        for (c in 0 until minOf(cursorCol + 1, line.size)) {
                            line[c] = TermCell()
                        }
                    }
                }
            }
            'K' -> { // Erase in Line
                val mode = nums.firstOrNull() ?: 0
                val line = ensureCurrentLine()
                when (mode) {
                    0 -> {
                        if (cursorCol < line.size) {
                            line.subList(cursorCol, line.size).clear()
                        }
                    }
                    1 -> {
                        for (c in 0 until minOf(cursorCol + 1, line.size)) {
                            line[c] = TermCell()
                        }
                    }
                    2 -> {
                        line.clear()
                    }
                }
            }
            'P' -> { // Delete N characters
                val n = (nums.firstOrNull() ?: 1).coerceAtLeast(1)
                val line = ensureCurrentLine()
                if (cursorCol < line.size) {
                    val end = minOf(line.size, cursorCol + n)
                    line.subList(cursorCol, end).clear()
                }
            }
            '@' -> { // Insert N blank characters
                val n = (nums.firstOrNull() ?: 1).coerceAtLeast(1)
                val line = ensureCurrentLine()
                while (line.size < cursorCol) {
                    line.add(TermCell())
                }
                for (k in 0 until n) {
                    line.add(cursorCol, TermCell())
                }
            }
        }
    }

    private fun resetSgr() {
        curFg = Color.Unspecified
        curBg = Color.Unspecified
        curBold = false
        curDim = false
        curItalic = false
        curUnderline = false
        curInverse = false
    }

    private fun applySgr(codes: List<Int>) {
        var i = 0
        while (i < codes.size) {
            when (val code = codes[i]) {
                0 -> resetSgr()
                1 -> curBold = true
                2 -> curDim = true
                3 -> curItalic = true
                4 -> curUnderline = true
                7 -> curInverse = true
                22 -> {
                    curBold = false
                    curDim = false
                }
                23 -> curItalic = false
                24 -> curUnderline = false
                27 -> curInverse = false
                in 30..37 -> curFg = ansi16Color(code - 30)
                39 -> curFg = Color.Unspecified
                in 40..47 -> curBg = ansi16Color(code - 40)
                49 -> curBg = Color.Unspecified
                in 90..97 -> curFg = ansi16Color(code - 90 + 8)
                in 100..107 -> curBg = ansi16Color(code - 100 + 8)
                38, 48 -> {
                    val isFg = (code == 38)
                    val mode = codes.getOrNull(i + 1) ?: 0
                    if (mode == 5) {
                        val colorIdx = codes.getOrNull(i + 2) ?: 0
                        val c = ansi256Color(colorIdx)
                        if (isFg) curFg = c else curBg = c
                        i += 2
                    } else if (mode == 2) {
                        val r = (codes.getOrNull(i + 2) ?: 0).coerceIn(0, 255)
                        val g = (codes.getOrNull(i + 3) ?: 0).coerceIn(0, 255)
                        val b = (codes.getOrNull(i + 4) ?: 0).coerceIn(0, 255)
                        val c = Color(r, g, b)
                        if (isFg) curFg = c else curBg = c
                        i += 4
                    }
                }
            }
            i++
        }
    }

    private fun ensureCurrentLine(): ArrayList<TermCell> {
        val absIdx = (screenTopLine + cursorRow).coerceAtLeast(0)
        while (lines.size <= absIdx) {
            lines.add(ArrayList())
        }
        return lines[absIdx]
    }

    private fun putChar(c: Char) {
        val line = ensureCurrentLine()
        while (line.size <= cursorCol) {
            line.add(TermCell())
        }
        val effectiveFg = if (curInverse) {
            if (curBg != Color.Unspecified) curBg else Color(0xFF090A0D)
        } else {
            if (curDim && curFg != Color.Unspecified) curFg.copy(alpha = 0.68f) else curFg
        }
        val effectiveBg = if (curInverse) {
            if (curFg != Color.Unspecified) curFg else Color(0xFFE5E7EB)
        } else {
            curBg
        }
        line[cursorCol] = TermCell(
            ch = c,
            fg = effectiveFg,
            bg = effectiveBg,
            bold = curBold,
            italic = curItalic,
            underline = curUnderline,
        )
        cursorCol++
    }

    private fun trimScrollback() {
        val excess = lines.size - MAX_SCROLLBACK_LINES
        if (excess > 0) {
            lines.subList(0, excess).clear()
            screenTopLine = (screenTopLine - excess).coerceAtLeast(0)
        }
    }

    @Synchronized
    fun renderLines(): List<AnnotatedString> {
        val cursorAbsLine = screenTopLine + cursorRow
        val result = ArrayList<AnnotatedString>(lines.size)
        for (lineIdx in lines.indices) {
            val cells = lines[lineIdx]
            val isCursorLine = (lineIdx == cursorAbsLine)
            result.add(
                buildAnnotatedString {
                    var idx = 0
                    while (idx < cells.size) {
                        val cell = cells[idx]
                        var runEnd = idx + 1
                        while (
                            runEnd < cells.size &&
                            cells[runEnd].fg == cell.fg &&
                            cells[runEnd].bg == cell.bg &&
                            cells[runEnd].bold == cell.bold &&
                            cells[runEnd].italic == cell.italic &&
                            cells[runEnd].underline == cell.underline
                        ) {
                            runEnd++
                        }
                        val hasStyle = cell.fg != Color.Unspecified ||
                            cell.bg != Color.Unspecified ||
                            cell.bold ||
                            cell.italic ||
                            cell.underline
                        val startOffset = length
                        for (k in idx until runEnd) {
                            append(cells[k].ch)
                        }
                        if (hasStyle) {
                            addStyle(
                                SpanStyle(
                                    color = cell.fg,
                                    background = cell.bg,
                                    fontWeight = if (cell.bold) FontWeight.Bold else FontWeight.Normal,
                                    fontStyle = if (cell.italic) FontStyle.Italic else FontStyle.Normal,
                                    textDecoration = if (cell.underline) TextDecoration.Underline else TextDecoration.None,
                                ),
                                startOffset,
                                length,
                            )
                        }
                        idx = runEnd
                    }
                    if (isCursorLine) {
                        if (cursorCol >= cells.size) {
                            val pad = (cursorCol - cells.size).coerceAtMost(80)
                            if (pad > 0) append(" ".repeat(pad))
                            pushStyle(SpanStyle(color = Color(0xFFE57C48), fontWeight = FontWeight.Bold))
                            append("▋")
                            pop()
                        } else if (cursorCol in 0 until length) {
                            addStyle(
                                SpanStyle(
                                    background = Color(0xFFE57C48),
                                    color = Color(0xFF090A0D),
                                    fontWeight = FontWeight.Bold,
                                ),
                                cursorCol,
                                cursorCol + 1,
                            )
                        }
                    }
                },
            )
        }
        return result
    }

    companion object {
        private const val STATE_NORMAL = 0
        private const val STATE_ESC = 1
        private const val STATE_CSI = 2
        private const val STATE_OSC = 3
        private const val STATE_OSC_ESC = 4

        private val Ansi16Palette = arrayOf(
            Color(0xFF1F242D), // 0 Black
            Color(0xFFF87171), // 1 Red
            Color(0xFF34D399), // 2 Green
            Color(0xFFFBBF24), // 3 Yellow
            Color(0xFF60A5FA), // 4 Blue
            Color(0xFFC084FC), // 5 Magenta
            Color(0xFF22D3EE), // 6 Cyan
            Color(0xFFD1D5DB), // 7 White
            Color(0xFF6B7280), // 8 Bright Black (Gray)
            Color(0xFFEF4444), // 9 Bright Red
            Color(0xFF10B981), // 10 Bright Green
            Color(0xFFF59E0B), // 11 Bright Yellow
            Color(0xFF3B82F6), // 12 Bright Blue
            Color(0xFFA855F7), // 13 Bright Magenta
            Color(0xFF06B6D4), // 14 Bright Cyan
            Color(0xFFF9FAFB), // 15 Bright White
        )

        fun ansi16Color(index: Int): Color {
            return Ansi16Palette[index.coerceIn(0, 15)]
        }

        fun ansi256Color(index: Int): Color {
            val n = index.coerceIn(0, 255)
            if (n < 16) return ansi16Color(n)
            if (n in 16..231) {
                val cube = n - 16
                val rIdx = cube / 36
                val gIdx = (cube % 36) / 6
                val bIdx = cube % 6
                val levels = intArrayOf(0, 95, 135, 175, 215, 255)
                return Color(levels[rIdx], levels[gIdx], levels[bIdx])
            }
            val gray = 8 + (n - 232) * 10
            return Color(gray, gray, gray)
        }
    }
}
