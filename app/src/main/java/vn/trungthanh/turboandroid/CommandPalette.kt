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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private data class PaletteEntry(
    val id: String,
    val category: String, // "command" | "file" | "project" | "session" | "settings"
    val categoryBadge: String,
    val title: String,
    val subtitle: String,
    val icon: String,
    val tint: Color,
    val action: () -> Unit,
)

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

    val allEntries = remember(query, filterCategory, fileHits, projects, sessions, projectRoot) {
        val q = query.trim().lowercase()
        val list = mutableListOf<PaletteEntry>()

        // 1. Lệnh nhanh (Quick Commands: mở terminal, git pull, ...)
        val commands = listOf(
            PaletteEntry(
                id = "cmd-open-terminal",
                category = "command",
                categoryBadge = "LỆNH",
                title = "Mở Terminal tại dự án hiện tại",
                subtitle = "mở terminal · bash -l trong $projectRoot",
                icon = Ic.TERMINAL,
                tint = CodexGreen,
                action = {
                    onDismiss()
                    onOpenTerminalAtProject(projectRoot)
                },
            ),
            PaletteEntry(
                id = "cmd-git-pull",
                category = "command",
                categoryBadge = "GIT",
                title = "Git: Kéo thay đổi mới (git pull)",
                subtitle = "git pull · Đồng bộ nhánh hiện tại trong $projectRoot",
                icon = Ic.ARROW_DOWN,
                tint = GeminiBlue,
                action = {
                    onDismiss()
                    onRunGitPull()
                },
            ),
            PaletteEntry(
                id = "cmd-git-push",
                category = "command",
                categoryBadge = "GIT",
                title = "Git: Đẩy commit lên remote (git push)",
                subtitle = "git push · Đẩy nhánh hiện tại trong $projectRoot",
                icon = Ic.ARROW_UP,
                tint = ClaudeAmber,
                action = {
                    onDismiss()
                    onRunGitPush()
                },
            ),
            PaletteEntry(
                id = "cmd-git-fetch",
                category = "command",
                categoryBadge = "GIT",
                title = "Git: Cập nhật tham chiếu từ xa (git fetch)",
                subtitle = "git fetch · Kiểm tra ahead/behind trong $projectRoot",
                icon = Ic.REFRESH,
                tint = StatusGreen,
                action = {
                    onDismiss()
                    onRunGitFetch()
                },
            ),
            PaletteEntry(
                id = "cmd-new-chat",
                category = "command",
                categoryBadge = "CHAT",
                title = "Tạo phiên trò chuyện AI mới",
                subtitle = "Khởi tạo phiên mới trong $projectRoot",
                icon = Ic.PLUS,
                tint = ClaudeAmber,
                action = {
                    onDismiss()
                    onCreateNewChatSession()
                },
            ),
            PaletteEntry(
                id = "cmd-open-files",
                category = "command",
                categoryBadge = "ĐIỀU HƯỚNG",
                title = "Đi tới Trình quản lý Tệp (Explorer)",
                subtitle = "Cây thư mục & trình sửa mã nguồn",
                icon = Ic.FOLDER,
                tint = ClaudeAmber,
                action = {
                    onDismiss()
                    onNavigateScreen("files")
                },
            ),
            PaletteEntry(
                id = "cmd-open-git",
                category = "command",
                categoryBadge = "ĐIỀU HƯỚNG",
                title = "Đi tới Quản lý mã nguồn Git",
                subtitle = "Stage, commit, xem diff, lịch sử & nhánh",
                icon = Ic.GIT_BRANCH,
                tint = ClaudeAmber,
                action = {
                    onDismiss()
                    onNavigateScreen("git")
                },
            ),
            PaletteEntry(
                id = "cmd-open-usage",
                category = "command",
                categoryBadge = "ĐIỀU HƯỚNG",
                title = "Đi tới Thống kê & Cổng TCP",
                subtitle = "Hạn mức Claude/Codex/Antigravity, RAM/Pin & Port Preview",
                icon = Ic.CHART,
                tint = ClaudeAmber,
                action = {
                    onDismiss()
                    onNavigateScreen("usage")
                },
            ),
            PaletteEntry(
                id = "cmd-open-preview",
                category = "command",
                categoryBadge = "XEM TRƯỚC",
                title = "Đi tới Xem trước Web (Live Preview)",
                subtitle = "xem trước · Android WebView /api/preview/:port/* · 390/820/Full",
                icon = Ic.EYE,
                tint = CodexGreen,
                action = {
                    onDismiss()
                    onNavigateScreen("preview")
                },
            ),
            PaletteEntry(
                id = "cmd-open-schedules",
                category = "command",
                categoryBadge = "LỊCH CHẠY",
                title = "Đi tới Lịch chạy tự động (Schedules)",
                subtitle = "lịch chạy · Hẹn giờ, Mỗi đêm 02:00, Khi hạn mức reset",
                icon = Ic.CLOCK,
                tint = ClaudeAmber,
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
                    categoryBadge = "XEM TRƯỚC",
                    title = "Xem trước cổng :$parsedPort$subPath trong ứng dụng",
                    subtitle = "/api/preview/$parsedPort$subPath · Mở trang Xem trước Web",
                    icon = Ic.EYE,
                    tint = CodexGreen,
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
            val (ic, tint) = fileIconAndTintFor(hit.name, hit.type)
            list.add(
                PaletteEntry(
                    id = "file-${hit.path}",
                    category = "file",
                    categoryBadge = "TỆP",
                    title = hit.name,
                    subtitle = rel,
                    icon = ic,
                    tint = tint,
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
                    categoryBadge = "DỰ ÁN",
                    title = proj.name,
                    subtitle = proj.path,
                    icon = Ic.FOLDER,
                    tint = if (proj.path == projectRoot) ClaudeAmber else TextSecondary,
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
                    categoryBadge = "PHIÊN · ${vis.shortBadge.uppercase()}",
                    title = sess.title,
                    subtitle = "${sess.cwd} · #${sess.id.take(6)}",
                    icon = Ic.CHAT,
                    tint = vis.tint,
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
                    categoryBadge = "CÀI ĐẶT",
                    title = "Cài đặt: ${sec.label}",
                    subtitle = sec.subtitle,
                    icon = sec.icon,
                    tint = ClaudeAmber,
                    action = {
                        onDismiss()
                        onJumpToSettingsSection(sec.id)
                    },
                ),
            )
        }

        list.filter { entry ->
            val catMatch = filterCategory == "all" || entry.category == filterCategory
            val textMatch = q.isEmpty() ||
                entry.category == "file" ||
                entry.title.lowercase().contains(q) ||
                entry.subtitle.lowercase().contains(q) ||
                entry.categoryBadge.lowercase().contains(q)
            catMatch && textMatch
        }
    }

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
            Column(
                modifier = Modifier
                    .widthIn(max = 640.dp)
                    .fillMaxWidth()
                    .surfaceCard(
                        radius = CardRadius,
                        bg = PanelBg,
                        borderColor = Hairline,
                    )
                    .padding(14.dp),
            ) {
                // Ô tìm kiếm Command Palette (Ctrl+K)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp)
                        .surfaceCard(
                            radius = ControlRadius,
                            bg = CodeSurface,
                            borderColor = ClaudeAmber.copy(alpha = 0.5f),
                        )
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LineIcon(Ic.SEARCH, ClaudeAmber, size = 17.dp, stroke = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Box(Modifier.weight(1f)) {
                        if (query.isEmpty()) {
                            Text(
                                text = "Tìm tệp, dự án, phiên, cài đặt hoặc gõ \"git pull\", \"mở terminal\"…",
                                color = TextMuted,
                                fontSize = 13.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        BasicTextField(
                            value = query,
                            onValueChange = { query = it },
                            singleLine = true,
                            textStyle = TextStyle(
                                color = TextPrimary,
                                fontSize = 14.sp,
                                fontFamily = FontFamily.Monospace,
                                fontFeatureSettings = "tnum",
                            ),
                            cursorBrush = SolidColor(ClaudeAmber),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                            keyboardActions = KeyboardActions(
                                onGo = {
                                    allEntries.firstOrNull()?.action?.invoke()
                                },
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(focusRequester),
                        )
                    }
                    if (searchingFiles) {
                        Spacer(Modifier.width(8.dp))
                        SpinningRing(color = ClaudeAmber, size = 14.dp, stroke = 1.8.dp)
                    }
                    if (query.isNotEmpty()) {
                        Spacer(Modifier.width(6.dp))
                        Box(
                            modifier = Modifier
                                .size(26.dp)
                                .clip(RoundedCornerShape(ControlRadius))
                                .tactilePress { query = "" },
                            contentAlignment = Alignment.Center,
                        ) {
                            LineIcon(Ic.CLOSE, TextSecondary, size = 14.dp)
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(ControlRadius))
                            .background(CardSurface)
                            .border(1.dp, Hairline, RoundedCornerShape(ControlRadius))
                            .tactilePress(onClick = onDismiss)
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = "ESC",
                            color = TextSecondary,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            style = TabularMonoStyle,
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))

                // Các chip lọc nhóm: Tất cả | Lệnh | Tệp | Dự án | Phiên | Cài đặt
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val cats = listOf(
                        "all" to "Tất cả",
                        "command" to "Lệnh nhanh",
                        "file" to "Tệp",
                        "project" to "Dự án",
                        "session" to "Phiên chat",
                        "settings" to "Cài đặt",
                    )
                    cats.forEach { (id, label) ->
                        val active = filterCategory == id
                        Box(
                            modifier = Modifier
                                .height(30.dp)
                                .surfaceCard(
                                    radius = ControlRadius,
                                    bg = if (active) ElevatedSurface else CardSurface,
                                    borderColor = if (active) ClaudeAmber.copy(alpha = 0.55f) else Hairline,
                                )
                                .tactilePress { filterCategory = id }
                                .padding(horizontal = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = label,
                                color = if (active) ClaudeAmber else TextSecondary,
                                fontSize = 12.sp,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            )
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))
                HDivider()
                Spacer(Modifier.height(6.dp))

                if (allEntries.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(140.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "Không có mục nào khớp với \"$query\"",
                            color = TextSecondary,
                            fontSize = 13.sp,
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 380.dp),
                        contentPadding = PaddingValues(vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        items(allEntries, key = { it.id }) { entry ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 46.dp)
                                    .surfaceCard(radius = ControlRadius, bg = CardSurface)
                                    .tactilePress { entry.action() }
                                    .padding(horizontal = 11.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                IconTile(
                                    d = entry.icon,
                                    color = entry.tint,
                                    boxSize = 30.dp,
                                    radius = ControlRadius,
                                    iconSize = 15.dp,
                                )
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = entry.title,
                                        color = TextPrimary,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = entry.subtitle,
                                        color = TextSecondary,
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace,
                                        style = TabularMonoStyle,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(entry.tint.copy(alpha = 0.14f))
                                        .border(1.dp, entry.tint.copy(alpha = 0.25f), RoundedCornerShape(4.dp))
                                        .padding(horizontal = 7.dp, vertical = 2.dp),
                                ) {
                                    Text(
                                        text = entry.categoryBadge,
                                        color = entry.tint,
                                        fontSize = 9.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        letterSpacing = 0.4.sp,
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
