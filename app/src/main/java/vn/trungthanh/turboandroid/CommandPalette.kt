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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import java.text.Normalizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private data class PaletteEntry(
    val id: String,
    val category: String, // "in_app" | "command" | "file" | "project" | "session" | "settings"
    val categoryLabel: String,
    val title: String,
    val subtitle: String,
    val icon: String,
    val action: () -> Unit,
    /** Tiêu đề là lệnh (dùng phông đơn cách). */
    val titleMono: Boolean = false,
    /** Dòng phụ là đường dẫn hoặc câu lệnh. */
    val subtitleMono: Boolean = false,
    /** Chấm màu agent (chỉ cho phiên), thay cho icon. */
    val dot: Color? = null,
    /** Từ khoá để tìm, không hiển thị. */
    val keywords: String = "",
) {
    /** Lệnh Git chạy ngay (pull/push/fetch): Enter chỉ chạy khi khớp đủ mạnh. */
    val isGitCommand: Boolean get() = id.startsWith("cmd-git-")
}

@Composable
fun CommandPalette(
    daemonUrl: String,
    daemonToken: String,
    selectedProjectPath: String,
    projects: List<ProjectItem>,
    sessions: List<SessionSummary>,
    onNavigateScreen: (String) -> Unit,
    onJumpToFile: (filePath: String) -> Unit,
    onJumpToProject: (projectPath: String) -> Unit,
    onJumpToSession: (SessionSummary) -> Unit,
    onJumpToSettingsSection: (sectionId: String) -> Unit,
    onRunGitPull: () -> Unit,
    onRunGitPush: () -> Unit,
    onRunGitFetch: () -> Unit,
    onOpenTerminalAtProject: (cwd: String) -> Unit,
    onCreateNewChatSession: () -> Unit,
    onOpenPreview: (port: Int, path: String) -> Unit = { port, _ -> onNavigateScreen("preview") },
    onDismiss: () -> Unit,
    onOpenContextPopover: (() -> Unit)? = null,
    onCompactActiveSession: (() -> Unit)? = null,
    onOpenModelEffortPicker: (() -> Unit)? = null,
) {
    val focusRequester = remember { FocusRequester() }
    var query by rememberSaveable { mutableStateOf("") }
    var filterCategory by rememberSaveable { mutableStateOf("all") }
    var fileHits by remember { mutableStateOf<List<FileSearchHit>>(emptyList()) }
    var searchingFiles by remember { mutableStateOf(false) }

    val projectRoot = selectedProjectPath.trim().ifEmpty { "/home/thanh" }

    LaunchedEffect(Unit) {
        delay(80L)
        try {
            focusRequester.requestFocus()
        } catch (_: Exception) {
        }
    }

    // Tìm tệp trực tiếp khi người dùng gõ trong Command Palette
    LaunchedEffect(query, projectRoot, daemonUrl, daemonToken) {
        val q = query.trim()
        if (q.isEmpty()) {
            val treeRes = withContext(Dispatchers.IO) {
                DaemonApi.fetchFileTree(daemonUrl, daemonToken, root = projectRoot, path = projectRoot)
            }
            fileHits = treeRes.getOrNull()?.entries
                ?.filter { it.type != "dir" }
                ?.take(12)
                ?.map { FileSearchHit(path = it.path, name = it.name, type = it.type) }
                .orEmpty()
            searchingFiles = false
        } else {
            searchingFiles = true
            delay(180L)
            val res = withContext(Dispatchers.IO) {
                DaemonApi.searchFiles(daemonUrl, daemonToken, root = projectRoot, query = q, mode = "name")
            }
            searchingFiles = false
            fileHits = res.getOrNull()?.take(25).orEmpty()
        }
    }

    val allEntries: List<RankedEntry> = remember(
        query,
        filterCategory,
        fileHits,
        projects,
        sessions,
        projectRoot,
        onOpenContextPopover,
        onCompactActiveSession,
        onOpenModelEffortPicker,
    ) {
        val q = query.trim().lowercase()
        val list = mutableListOf<PaletteEntry>()

        // 0. Lệnh trong app (/context, /compact, /effort)
        if (onOpenContextPopover != null) {
            list.add(
                PaletteEntry(
                    id = "inapp-context",
                    category = "in_app",
                    categoryLabel = "Trong app",
                    title = "/context",
                    titleMono = true,
                    subtitle = "Xem ngữ cảnh đã dùng và ngưỡng tự thu gọn",
                    keywords = "ngữ cảnh context token tự thu gọn",
                    icon = Ic.CHART,
                    action = {
                        onDismiss()
                        onOpenContextPopover()
                    },
                ),
            )
        }
        if (onCompactActiveSession != null) {
            list.add(
                PaletteEntry(
                    id = "inapp-compact",
                    category = "in_app",
                    categoryLabel = "Trong app",
                    title = "/compact",
                    titleMono = true,
                    subtitle = "Thu gọn ngữ cảnh phiên đang mở",
                    keywords = "thu gọn ngữ cảnh compact token",
                    icon = ContextCompactIcon,
                    action = {
                        onDismiss()
                        onCompactActiveSession()
                    },
                ),
            )
        }
        if (onOpenModelEffortPicker != null) {
            list.add(
                PaletteEntry(
                    id = "inapp-effort",
                    category = "in_app",
                    categoryLabel = "Trong app",
                    title = "/effort",
                    titleMono = true,
                    subtitle = "Chọn model và mức suy nghĩ cho phiên",
                    keywords = "model effort mức suy nghĩ agent",
                    icon = Ic.SLIDERS,
                    action = {
                        onDismiss()
                        onOpenModelEffortPicker()
                    },
                ),
            )
        }

        // 1. Lệnh nhanh (Quick Commands: mở terminal, git pull, ...)
        val commands = listOf(
            PaletteEntry(
                id = "cmd-open-terminal",
                category = "command",
                categoryLabel = "Lệnh",
                title = "Mở terminal tại dự án hiện tại",
                subtitle = projectRoot,
                subtitleMono = true,
                keywords = "bash -l",
                icon = Ic.TERMINAL,
                action = {
                    onDismiss()
                    onOpenTerminalAtProject(projectRoot)
                },
            ),
            PaletteEntry(
                id = "cmd-git-pull",
                category = "command",
                categoryLabel = "Git",
                title = "Kéo thay đổi mới",
                subtitle = "git pull",
                subtitleMono = true,
                keywords = "git: đồng bộ nhánh hiện tại trong $projectRoot",
                icon = Ic.ARROW_DOWN,
                action = {
                    onDismiss()
                    onRunGitPull()
                },
            ),
            PaletteEntry(
                id = "cmd-git-push",
                category = "command",
                categoryLabel = "Git",
                title = "Đẩy commit lên remote",
                subtitle = "git push",
                subtitleMono = true,
                keywords = "git: đẩy nhánh hiện tại trong $projectRoot",
                icon = Ic.ARROW_UP,
                action = {
                    onDismiss()
                    onRunGitPush()
                },
            ),
            PaletteEntry(
                id = "cmd-git-fetch",
                category = "command",
                categoryLabel = "Git",
                title = "Cập nhật tham chiếu từ xa",
                subtitle = "git fetch",
                subtitleMono = true,
                keywords = "git: kiểm tra ahead/behind trong $projectRoot",
                icon = Ic.REFRESH,
                action = {
                    onDismiss()
                    onRunGitFetch()
                },
            ),
            PaletteEntry(
                id = "cmd-new-chat",
                category = "command",
                categoryLabel = "Chat",
                title = "Tạo phiên mới",
                subtitle = projectRoot,
                subtitleMono = true,
                keywords = "tạo phiên trò chuyện ai mới khởi tạo phiên mới trong",
                icon = Ic.PLUS,
                action = {
                    onDismiss()
                    onCreateNewChatSession()
                },
            ),
            PaletteEntry(
                id = "cmd-open-files",
                category = "command",
                categoryLabel = "Điều hướng",
                title = "Đi tới Tệp",
                subtitle = "Cây thư mục và trình sửa mã",
                keywords = "trình quản lý tệp (explorer) cây thư mục & trình sửa mã nguồn",
                icon = Ic.FOLDER,
                action = {
                    onDismiss()
                    onNavigateScreen("files")
                },
            ),
            PaletteEntry(
                id = "cmd-open-git",
                category = "command",
                categoryLabel = "Điều hướng",
                title = "Đi tới Git",
                subtitle = "Commit, diff, lịch sử và nhánh",
                keywords = "quản lý mã nguồn git stage, commit, xem diff, lịch sử & nhánh",
                icon = Ic.GIT_BRANCH,
                action = {
                    onDismiss()
                    onNavigateScreen("git")
                },
            ),
            PaletteEntry(
                id = "cmd-open-usage",
                category = "command",
                categoryLabel = "Điều hướng",
                title = "Đi tới Thống kê",
                subtitle = "Hạn mức agent, tài nguyên máy và cổng đang mở",
                keywords = "thống kê & cổng tcp hạn mức claude/codex/antigravity, ram/pin & port preview",
                icon = Ic.CHART,
                action = {
                    onDismiss()
                    onNavigateScreen("usage")
                },
            ),
            PaletteEntry(
                id = "cmd-open-preview",
                category = "command",
                categoryLabel = "Xem trước",
                title = "Đi tới Xem trước web",
                subtitle = "",
                keywords = "(live preview) android webview /api/preview/:port/* · 390/820/full",
                icon = Ic.EYE,
                action = {
                    onDismiss()
                    onNavigateScreen("preview")
                },
            ),
            PaletteEntry(
                id = "cmd-open-schedules",
                category = "command",
                categoryLabel = "Lịch chạy",
                title = "Đi tới Lịch chạy",
                subtitle = "Hẹn giờ, chạy mỗi đêm, chạy khi hạn mức đặt lại",
                keywords = "lịch chạy tự động (schedules) mỗi đêm 02:00, khi hạn mức reset",
                icon = Ic.CLOCK,
                action = {
                    onDismiss()
                    onJumpToSettingsSection("schedules")
                },
            ),
        )
        list.addAll(commands)

        val portDigits = Regex("""(?:localhost:|127\.0\.0\.1:|:|^)(\d{2,5})(?:/([^\s]*))?""").find(q)
        val parsedPort = portDigits?.groupValues?.getOrNull(1)?.toIntOrNull()
        if (parsedPort != null && parsedPort in 1..65535 && parsedPort !in setOf(8765, 9222, 9224)) {
            val subPath = "/" + portDigits.groupValues.getOrNull(2).orEmpty().trimStart('/')
            list.add(
                0,
                PaletteEntry(
                    id = "cmd-preview-port-$parsedPort",
                    category = "command",
                    categoryLabel = "Xem trước",
                    title = "Xem trước cổng :$parsedPort$subPath",
                    subtitle = "/api/preview/$parsedPort$subPath",
                    subtitleMono = true,
                    keywords = "trong ứng dụng · mở trang xem trước web",
                    icon = Ic.EYE,
                    action = {
                        onDismiss()
                        onOpenPreview(parsedPort, subPath)
                    },
                ),
            )
        }

        // 2. Tệp trong dự án (Files)
        fileHits.forEach { hit ->
            val rel = hit.path.removePrefix(projectRoot).trimStart('/').ifEmpty { hit.name }
            val (ic, _) = fileIconAndTintFor(hit.name, hit.type)
            list.add(
                PaletteEntry(
                    id = "file-${hit.path}",
                    category = "file",
                    categoryLabel = "Tệp",
                    title = hit.name,
                    subtitle = rel,
                    subtitleMono = true,
                    icon = ic,
                    action = {
                        onDismiss()
                        onJumpToFile(hit.path)
                    },
                ),
            )
        }

        // 3. Dự án (Projects)
        projects.forEach { proj ->
            list.add(
                PaletteEntry(
                    id = "proj-${proj.path}",
                    category = "project",
                    categoryLabel = if (proj.path == projectRoot) "Dự án đang mở" else "Dự án",
                    title = proj.name,
                    subtitle = proj.path,
                    subtitleMono = true,
                    icon = Ic.FOLDER,
                    action = {
                        onDismiss()
                        onJumpToProject(proj.path)
                    },
                ),
            )
        }

        // 4. Phiên trò chuyện (Sessions)
        sessions.take(30).forEach { sess ->
            val vis = agentVisualFor(sess.agent)
            list.add(
                PaletteEntry(
                    id = "sess-${sess.id}",
                    category = "session",
                    categoryLabel = "Phiên",
                    title = sess.title.ifEmpty { "Phiên ${sess.id.take(6)}" },
                    subtitle = "${sess.cwd} · #${sess.id.take(6)}",
                    subtitleMono = true,
                    keywords = "phiên · ${vis.shortBadge}",
                    icon = Ic.CHAT,
                    dot = vis.tint,
                    action = {
                        onDismiss()
                        onJumpToSession(sess)
                    },
                ),
            )
        }

        // 5. Các trang trong Trung tâm Cài đặt (Settings Hub)
        SettingsHubSections.forEach { sec ->
            list.add(
                PaletteEntry(
                    id = "settings-${sec.id}",
                    category = "settings",
                    categoryLabel = "Cài đặt",
                    title = sec.label,
                    subtitle = sec.subtitle,
                    keywords = "cài đặt: ${sec.label}",
                    icon = sec.icon,
                    action = {
                        onDismiss()
                        onJumpToSettingsSection(sec.id)
                    },
                ),
            )
        }

        val qFold = foldForSearch(q)
        list
            .filter { entry -> filterCategory == "all" || entry.category == filterCategory }
            .mapNotNull { entry ->
                val score = when {
                    qFold.isEmpty() -> 0.0
                    entry.id.startsWith("cmd-preview-port-") -> 4.0
                    else -> paletteScore(entry, qFold)
                }
                when {
                    qFold.isEmpty() -> RankedEntry(entry, score)
                    score > 0.0 -> RankedEntry(entry, score)
                    // Tệp do daemon tìm theo tên: giữ lại nhưng xếp cuối.
                    entry.category == "file" -> RankedEntry(entry, 0.25)
                    else -> null
                }
            }
            .let { ranked ->
                if (qFold.isEmpty()) {
                    ranked
                } else {
                    // Điểm cao trước; cùng điểm thì theo thứ tự nhóm (sortedWith giữ thứ tự gốc khi bằng nhau).
                    ranked.sortedWith(
                        compareByDescending<RankedEntry> { it.score }
                            .thenBy { PaletteCategoryOrder.indexOf(it.entry.category) },
                    )
                }
            }
    }

    val queryActive = query.isNotBlank()
    // Mục Enter sẽ chạy khi người dùng chưa tự chọn: bỏ qua lệnh Git khớp yếu (điểm < 2).
    val defaultIndex = remember(allEntries, queryActive) {
        if (!queryActive) {
            if (allEntries.isEmpty()) -1 else 0
        } else {
            allEntries.indexOfFirst { !(it.entry.isGitCommand && it.score < 2.0) }
        }
    }
    var userSelectedIndex by remember(allEntries) { mutableIntStateOf(-1) }
    val selectedIndex = if (userSelectedIndex in allEntries.indices) userSelectedIndex else defaultIndex

    // Có nhóm (tiêu đề mục) khi chưa gõ gì và đang xem "Tất cả".
    val grouped = !queryActive && filterCategory == "all"
    val displayRows = remember(allEntries, grouped) {
        buildList {
            var lastCategory: String? = null
            allEntries.forEachIndexed { i, ranked ->
                if (grouped && ranked.entry.category != lastCategory) {
                    lastCategory = ranked.entry.category
                    add(PaletteDisplayRow.Header(ranked.entry.category))
                }
                add(PaletteDisplayRow.Item(i, ranked.entry))
            }
        }
    }
    val listState = rememberLazyListState()
    LaunchedEffect(allEntries) {
        if (displayRows.isNotEmpty()) listState.scrollToItem(0)
    }
    LaunchedEffect(userSelectedIndex) {
        if (userSelectedIndex < 0) return@LaunchedEffect
        val lazyIndex = displayRows.indexOfFirst { it is PaletteDisplayRow.Item && it.entryIndex == userSelectedIndex }
        // Nhóm đầu: cuộn cả tiêu đề nhóm vào khung.
        val target = if (lazyIndex > 0 && displayRows[lazyIndex - 1] is PaletteDisplayRow.Header) lazyIndex - 1 else lazyIndex
        listState.ensureItemVisible(target)
        listState.ensureItemVisible(lazyIndex)
    }

    fun moveSelection(delta: Int) {
        if (allEntries.isEmpty()) return
        val from = when {
            selectedIndex >= 0 -> selectedIndex
            delta > 0 -> -1
            else -> allEntries.size
        }
        userSelectedIndex = (from + delta).mod(allEntries.size)
    }

    fun runSelected() {
        allEntries.getOrNull(selectedIndex)?.entry?.action?.invoke()
    }

    val panelShape = RoundedCornerShape(Radius.lg)
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 24.dp),
            contentAlignment = Alignment.TopCenter,
        ) {
            // Bảng nổi đè lên nội dung: cần viền mảnh để tách lớp
            Column(
                modifier = Modifier
                    .widthIn(max = 640.dp)
                    .fillMaxWidth()
                    .clip(panelShape)
                    .background(PanelBg)
                    .border(1.dp, Hairline, panelShape),
            ) {
                // Ô tìm kiếm Command Palette (Ctrl+K)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .padding(start = 18.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LineIcon(Ic.SEARCH, TextMuted, size = 18.dp)
                    Spacer(Modifier.width(12.dp))
                    Box(Modifier.weight(1f)) {
                        if (query.isEmpty()) {
                            Text(
                                text = "Tìm tệp, dự án, phiên, lệnh…",
                                color = TextMuted,
                                fontSize = TextSize.reading,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        BasicTextField(
                            value = query,
                            onValueChange = { query = it },
                            singleLine = true,
                            textStyle = AppTextStyle.copy(
                                color = TextPrimary,
                                fontSize = TextSize.reading,
                            ),
                            cursorBrush = SolidColor(ClaudeAmber),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                            keyboardActions = KeyboardActions(onGo = { runSelected() }),
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(focusRequester)
                                // Bàn phím rời: ↑ ↓ chọn mục, Enter chạy mục đang tô.
                                .onPreviewKeyEvent { ev ->
                                    if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                    when (ev.key) {
                                        Key.DirectionDown -> {
                                            moveSelection(1)
                                            true
                                        }
                                        Key.DirectionUp -> {
                                            moveSelection(-1)
                                            true
                                        }
                                        Key.Enter, Key.NumPadEnter -> {
                                            runSelected()
                                            true
                                        }
                                        else -> false
                                    }
                                },
                        )
                    }
                    if (searchingFiles) {
                        Spacer(Modifier.width(8.dp))
                        SpinningRing(color = TextMuted, size = 14.dp, stroke = 1.8.dp)
                    }
                    if (query.isNotEmpty()) {
                        Spacer(Modifier.width(4.dp))
                        AppIconButton(Ic.CLOSE, onClick = { query = "" }, size = 40.dp, iconSize = 16.dp, contentDescription = "Xoá ô tìm")
                    }
                    Spacer(Modifier.width(4.dp))
                    AppButton("Đóng", onClick = onDismiss, kind = ButtonKind.Ghost, compact = true)
                }
                HDivider()

                // Các chip lọc nhóm: Tất cả | Lệnh | Tệp | Dự án | Phiên | Cài đặt
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    val cats = listOf(
                        "all" to "Tất cả",
                        "in_app" to "Trong app",
                        "command" to "Lệnh",
                        "file" to "Tệp",
                        "project" to "Dự án",
                        "session" to "Phiên",
                        "settings" to "Cài đặt",
                    )
                    cats.forEach { (id, label) ->
                        ChoiceChip(
                            label = label,
                            selected = filterCategory == id,
                            onClick = { filterCategory = id },
                        )
                    }
                }

                if (allEntries.isEmpty()) {
                    EmptyState(
                        title = if (query.isBlank()) "Chưa có mục nào" else "Không có mục nào khớp \"${query.trim()}\"",
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 140.dp),
                    )
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 420.dp),
                        contentPadding = PaddingValues(start = 8.dp, end = 8.dp, bottom = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        // Hàng được tô là mục sẽ chạy khi nhấn Enter
                        items(
                            count = displayRows.size,
                            key = { i ->
                                when (val row = displayRows[i]) {
                                    is PaletteDisplayRow.Header -> "header-${row.category}"
                                    is PaletteDisplayRow.Item -> row.entry.id
                                }
                            },
                        ) { i ->
                            when (val row = displayRows[i]) {
                                is PaletteDisplayRow.Header -> SectionHeader(
                                    text = paletteGroupLabel(row.category),
                                    modifier = Modifier.padding(start = 10.dp, end = 10.dp, top = 6.dp),
                                )
                                is PaletteDisplayRow.Item -> PaletteRow(
                                    entry = row.entry,
                                    highlighted = row.entryIndex == selectedIndex,
                                    showCategory = !grouped,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PaletteRow(entry: PaletteEntry, highlighted: Boolean, showCategory: Boolean = true) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = if (entry.subtitle.isEmpty()) 40.dp else 52.dp)
            .clip(RoundedCornerShape(Radius.md))
            .background(if (highlighted) ElevatedSurface else Color.Transparent)
            .clickable { entry.action() }
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(18.dp), contentAlignment = Alignment.Center) {
            if (entry.dot != null) {
                StatusDot(entry.dot, size = 7.dp)
            } else {
                LineIcon(entry.icon, if (highlighted) TextPrimary else TextSecondary, size = 18.dp)
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = entry.title,
                color = TextPrimary,
                fontSize = TextSize.body,
                lineHeight = 20.sp,
                fontFamily = if (entry.titleMono) MonoFont else AppFont,
                fontWeight = if (highlighted) FontWeight.Medium else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (entry.subtitle.isNotEmpty()) {
                Text(
                    text = entry.subtitle,
                    color = TextMuted,
                    fontSize = TextSize.caption,
                    lineHeight = 16.sp,
                    fontFamily = if (entry.subtitleMono) MonoFont else AppFont,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (showCategory) {
            Spacer(Modifier.width(12.dp))
            Text(
                text = entry.categoryLabel,
                color = TextMuted,
                fontSize = TextSize.caption,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

private class RankedEntry(val entry: PaletteEntry, val score: Double)

private sealed class PaletteDisplayRow {
    class Header(val category: String) : PaletteDisplayRow()
    class Item(val entryIndex: Int, val entry: PaletteEntry) : PaletteDisplayRow()
}

private val PaletteCategoryOrder = listOf("in_app", "command", "file", "project", "session", "settings")

private fun paletteGroupLabel(category: String): String = when (category) {
    "in_app" -> "Trong app"
    "command" -> "Lệnh"
    "file" -> "Tệp"
    "project" -> "Dự án"
    "session" -> "Phiên gần đây"
    "settings" -> "Cài đặt"
    else -> category
}

private val CombiningMarks = Regex("\\p{Mn}+")

/** Chữ thường, bỏ dấu tiếng Việt (đ → d) để "day" cũng khớp "Đẩy". */
private fun foldForSearch(text: String): String {
    val lower = text.lowercase().replace('đ', 'd')
    return Normalizer.normalize(lower, Normalizer.Form.NFD).replace(CombiningMarks, "")
}

/** `query` xuất hiện ở đầu một từ của `text`. */
private fun startsAnyWord(text: String, query: String): Boolean {
    var i = text.indexOf(query)
    while (i >= 0) {
        if (i == 0 || !text[i - 1].isLetterOrDigit()) return true
        i = text.indexOf(query, i + 1)
    }
    return false
}

/**
 * Điểm liên quan (đầu vào đã qua [foldForSearch]): tiêu đề trùng/bắt đầu bằng q 3, q ở đầu một từ của
 * tiêu đề 2, tiêu đề chứa q 1; dòng phụ trùng hẳn 3, bắt đầu bằng q 1.5, đầu một từ 1.25, chứa 1;
 * chỉ khớp từ khoá/nhóm 0.5; truy vấn nhiều từ mà từ nào cũng có mặt 0.75.
 */
private fun paletteScore(entry: PaletteEntry, q: String): Double {
    val title = foldForSearch(entry.title)
    val subtitle = foldForSearch(entry.subtitle)
    val titleScore = when {
        title.startsWith(q) -> 3.0
        startsAnyWord(title, q) -> 2.0
        title.contains(q) -> 1.0
        else -> 0.0
    }
    val subtitleScore = when {
        subtitle.isEmpty() -> 0.0
        subtitle == q -> 3.0
        subtitle.startsWith(q) -> 1.5
        startsAnyWord(subtitle, q) -> 1.25
        subtitle.contains(q) -> 1.0
        else -> 0.0
    }
    val best = maxOf(titleScore, subtitleScore)
    if (best > 0.0) return best
    val extra = foldForSearch("${entry.keywords} ${entry.categoryLabel}")
    if (extra.contains(q)) return 0.5
    val tokens = q.split(' ').filter { it.isNotBlank() }
    if (tokens.size > 1) {
        val haystack = "$title $subtitle $extra"
        if (tokens.all { haystack.contains(it) }) return 0.75
    }
    return 0.0
}
