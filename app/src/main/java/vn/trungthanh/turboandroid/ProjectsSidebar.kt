package vn.trungthanh.turboandroid

import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ProjectsSidebar(
    daemonUrl: String,
    daemonToken: String,
    projects: List<ProjectItem>,
    activeSessionId: String?,
    activeSessionState: String,
    selectedProjectPath: String,
    selectedAgentId: String,
    agentDetails: List<AgentDetail>,
    searchResults: List<SessionSummary>?,
    searchingContent: Boolean,
    onSelectSession: (SessionSummary) -> Unit,
    onSelectProjectPath: (String) -> Unit,
    onCreateSession: (cwd: String, agentId: String, model: String) -> Unit,
    onAddProject: (path: String) -> Unit,
    onTogglePinProject: (ProjectItem) -> Unit,
    onRemoveProject: (ProjectItem) -> Unit,
    onRenameSession: (SessionSummary, String) -> Unit,
    onTogglePinSession: (SessionSummary) -> Unit,
    onDeleteSession: (SessionSummary) -> Unit,
    onCompactSession: (SessionSummary) -> Unit = {},
    onSearchContent: (String) -> Unit,
    onClearSearchContent: () -> Unit,
    onOpenTerminalAtProject: (path: String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var showSearchBox by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var sortBy by rememberSaveable { mutableStateOf("recent") } // "recent" | "name"

    var showAddProjectPicker by rememberSaveable { mutableStateOf(false) }
    var newSessionDialogProjectPath by rememberSaveable { mutableStateOf<String?>(null) }

    var menuProject by remember { mutableStateOf<ProjectItem?>(null) }
    var confirmRemoveProject by remember { mutableStateOf<ProjectItem?>(null) }

    var menuSession by remember { mutableStateOf<SessionSummary?>(null) }
    var renameTargetSession by remember { mutableStateOf<SessionSummary?>(null) }
    var confirmDeleteSession by remember { mutableStateOf<SessionSummary?>(null) }

    val collapsedProjects = remember { mutableStateMapOf<String, Boolean>() }
    val seeAllProjects = remember { mutableStateMapOf<String, Boolean>() }

    // Lọc và sắp xếp dự án
    val cleanQuery = searchQuery.trim()
    val sortedProjects = remember(projects, sortBy, cleanQuery) {
        val filtered = if (cleanQuery.isEmpty()) {
            projects
        } else {
            projects.mapNotNull { proj ->
                val projMatches = proj.name.contains(cleanQuery, ignoreCase = true) ||
                    proj.path.contains(cleanQuery, ignoreCase = true)
                val matchingSessions = proj.sessions.filter {
                    it.title.contains(cleanQuery, ignoreCase = true) ||
                        it.agent.contains(cleanQuery, ignoreCase = true)
                }
                when {
                    matchingSessions.isNotEmpty() -> proj.copy(sessions = matchingSessions)
                    projMatches -> proj
                    else -> null
                }
            }
        }

        filtered.sortedWith { a, b ->
            if (a.pinned != b.pinned) {
                if (a.pinned) -1 else 1
            } else if (sortBy == "name") {
                a.name.compareTo(b.name, ignoreCase = true)
            } else {
                val aLatest = a.sessions.maxOfOrNull { it.updatedAt.ifEmpty { it.createdAt } }.orEmpty()
                val bLatest = b.sessions.maxOfOrNull { it.updatedAt.ifEmpty { it.createdAt } }.orEmpty()
                bLatest.compareTo(aLatest)
            }
        }
    }

    val pinnedSessions = remember(projects, cleanQuery) {
        projects.flatMap { it.sessions }
            .filter { it.pinned }
            .filter {
                cleanQuery.isEmpty() ||
                    it.title.contains(cleanQuery, ignoreCase = true) ||
                    it.cwd.contains(cleanQuery, ignoreCase = true)
            }
            .distinctBy { it.id }
    }

    Column(
        modifier = modifier
            .background(PanelBg)
            .padding(horizontal = 12.dp, vertical = 12.dp),
    ) {
        // Header "Dự án" theo phong cách Antigravity: Search, Sort, + Dự án
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Dự án",
                color = TextPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )

            // Nút Tìm kiếm
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (showSearchBox) ClaudeAmber.copy(alpha = 0.16f) else Color.Transparent)
                    .clickable {
                        showSearchBox = !showSearchBox
                        if (!showSearchBox) {
                            searchQuery = ""
                            onClearSearchContent()
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                LineIcon(
                    d = Ic.SEARCH,
                    color = if (showSearchBox) ClaudeAmber else TextSecondary,
                    size = 16.dp,
                )
            }

            Spacer(Modifier.width(4.dp))

            // Nút Sắp xếp (Gần đây / Tên)
            Row(
                modifier = Modifier
                    .height(30.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(CardSurface)
                    .border(1.dp, Hairline, RoundedCornerShape(8.dp))
                    .clickable {
                        sortBy = if (sortBy == "recent") "name" else "recent"
                    }
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LineIcon(Ic.SORT, TextSecondary, size = 14.dp)
                Spacer(Modifier.width(4.dp))
                Text(
                    text = if (sortBy == "recent") "Mới" else "A-Z",
                    color = TextSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            Spacer(Modifier.width(4.dp))

            // Nút "+ Dự án" mở Folder Picker
            Row(
                modifier = Modifier
                    .height(30.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(ClaudeAmber.copy(alpha = 0.16f))
                    .border(1.dp, ClaudeAmber.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                    .clickable { showAddProjectPicker = true }
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LineIcon(Ic.FOLDER_PLUS, ClaudeAmber, size = 14.dp)
                Spacer(Modifier.width(4.dp))
                Text(
                    text = "+ Dự án",
                    color = ClaudeAmber,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        // Nút "Phiên mới" mở hộp thoại chọn thư mục dự án + agent + model
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(38.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(ClaudeAmber)
                .clickable {
                    newSessionDialogProjectPath = selectedProjectPath.ifEmpty {
                        projects.firstOrNull()?.path ?: "/home/thanh"
                    }
                }
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            LineIcon(Ic.PLUS, Color(0xFF0B0C0E), size = 15.dp, stroke = 2.2.dp)
            Spacer(Modifier.width(6.dp))
            Text(
                text = "Phiên mới",
                color = Color(0xFF0B0C0E),
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.width(6.dp))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(5.dp))
                    .background(Color(0xFF0B0C0E).copy(alpha = 0.16f))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            ) {
                Text(
                    text = agentVisualFor(selectedAgentId).shortBadge,
                    color = Color(0xFF0B0C0E),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }

        // Ô Tìm kiếm (lọc tiêu đề trực tiếp + Enter để tìm toàn văn GET /api/sessions?query=)
        if (showSearchBox) {
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(38.dp)
                    .surfaceCard(
                        radius = 10.dp,
                        bg = CodeSurface,
                        borderColor = if (cleanQuery.isNotEmpty()) ClaudeAmber.copy(alpha = 0.5f) else Hairline,
                    )
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LineIcon(Ic.SEARCH, TextMuted, size = 14.dp)
                Spacer(Modifier.width(7.dp))
                Box(Modifier.weight(1f)) {
                    if (searchQuery.isEmpty()) {
                        Text(
                            text = "Tìm phiên (Enter: tìm cả nội dung)",
                            color = TextMuted,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    BasicTextField(
                        value = searchQuery,
                        onValueChange = {
                            searchQuery = it
                            if (it.isBlank()) onClearSearchContent()
                        },
                        singleLine = true,
                        textStyle = TextStyle(
                            color = TextPrimary,
                            fontSize = 12.sp,
                        ),
                        cursorBrush = SolidColor(ClaudeAmber),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(
                            onSearch = {
                                if (cleanQuery.isNotEmpty()) {
                                    onSearchContent(cleanQuery)
                                }
                            },
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (searchQuery.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .size(20.dp)
                            .clip(CircleShape)
                            .clickable {
                                searchQuery = ""
                                onClearSearchContent()
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        LineIcon(Ic.CLOSE, TextMuted, size = 12.dp)
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        // Danh sách cuộn chính: Kết quả tìm nội dung (nếu có), Mục "Đã ghim", và Danh sách Dự án
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            // Kết quả tìm kiếm nội dung từ GET /api/sessions?query=
            if (searchingContent) {
                item(key = "searching-indicator") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SpinningRing(color = ClaudeAmber, size = 13.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Đang tìm trong nội dung hội thoại…",
                            color = TextSecondary,
                            fontSize = 12.sp,
                        )
                    }
                }
            } else if (searchResults != null) {
                item(key = "search-results-header") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "KẾT QUẢ TÌM NỘI DUNG (${searchResults.size})",
                            color = ClaudeAmber,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.5.sp,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = "Đóng",
                            color = TextMuted,
                            fontSize = 11.sp,
                            modifier = Modifier.clickable { onClearSearchContent() },
                        )
                    }
                }
                searchResults.forEach { session ->
                    item(key = "search-hit-${session.id}") {
                        AntigravitySessionRow(
                            session = session,
                            isSelected = session.id == activeSessionId,
                            effectiveState = if (session.id == activeSessionId) activeSessionState else session.state,
                            showFolderSubtitle = true,
                            onClick = { onSelectSession(session) },
                            onOpenMenu = { menuSession = session },
                        )
                    }
                }
                item(key = "search-divider") {
                    Spacer(Modifier.height(6.dp))
                    HDivider()
                    Spacer(Modifier.height(6.dp))
                }
            }

            // Mục "ĐÃ GHIM" đầu tiên
            val pinnedProjects = sortedProjects.filter { it.pinned }
            if (pinnedProjects.isNotEmpty() || pinnedSessions.isNotEmpty()) {
                item(key = "pinned-section-header") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LineIcon(Ic.PIN, ClaudeAmber, size = 12.dp)
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = "ĐÃ GHIM",
                            color = ClaudeAmber,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.6.sp,
                        )
                    }
                }

                // Các phiên đã ghim lẻ (truy cập nhanh 1 chạm)
                pinnedSessions.forEach { session ->
                    item(key = "pinned-session-${session.id}") {
                        AntigravitySessionRow(
                            session = session,
                            isSelected = session.id == activeSessionId,
                            effectiveState = if (session.id == activeSessionId) activeSessionState else session.state,
                            showFolderSubtitle = false,
                            onClick = { onSelectSession(session) },
                            onOpenMenu = { menuSession = session },
                        )
                    }
                }
            }

            // Danh sách từng dự án (ghim xếp trước, sau đó là các dự án khác)
            sortedProjects.forEach { project ->
                val isCollapsed = collapsedProjects[project.path] == true
                val isSeeAll = seeAllProjects[project.path] == true
                val isSelectedProj = project.path == selectedProjectPath

                item(key = "proj-header-${project.path}") {
                    ProjectFolderHeaderRow(
                        project = project,
                        isCollapsed = isCollapsed,
                        isSelectedProject = isSelectedProj,
                        onToggleCollapse = {
                            onSelectProjectPath(project.path)
                            collapsedProjects[project.path] = !isCollapsed
                        },
                        onQuickNewSession = {
                            onSelectProjectPath(project.path)
                            newSessionDialogProjectPath = project.path
                        },
                        onOpenMenu = {
                            menuProject = project
                        },
                    )
                }

                if (!isCollapsed) {
                    val orderedSessions = project.sessions.sortedWith { a, b ->
                        if (a.pinned != b.pinned) {
                            if (a.pinned) -1 else 1
                        } else {
                            val aTime = a.updatedAt.ifEmpty { a.createdAt }
                            val bTime = b.updatedAt.ifEmpty { b.createdAt }
                            bTime.compareTo(aTime)
                        }
                    }
                    val totalCount = orderedSessions.size
                    val visibleSessions = if (totalCount > 6 && !isSeeAll) {
                        orderedSessions.take(6)
                    } else {
                        orderedSessions
                    }

                    if (visibleSessions.isEmpty()) {
                        item(key = "proj-empty-${project.path}") {
                            Text(
                                text = "Chưa có phiên · Chạm + để mở phiên mới",
                                color = TextMuted,
                                fontSize = 11.sp,
                                modifier = Modifier.padding(start = 26.dp, top = 2.dp, bottom = 6.dp),
                            )
                        }
                    } else {
                        visibleSessions.forEach { session ->
                            item(key = "proj-${project.path}-sess-${session.id}") {
                                AntigravitySessionRow(
                                    session = session,
                                    isSelected = session.id == activeSessionId,
                                    effectiveState = if (session.id == activeSessionId) activeSessionState else session.state,
                                    showFolderSubtitle = false,
                                    onClick = {
                                        onSelectProjectPath(project.path)
                                        onSelectSession(session)
                                    },
                                    onOpenMenu = { menuSession = session },
                                    modifier = Modifier.padding(start = 10.dp),
                                )
                            }
                        }

                        if (totalCount > 6) {
                            item(key = "proj-seeall-${project.path}") {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 22.dp, top = 2.dp, bottom = 4.dp)
                                        .clip(RoundedCornerShape(7.dp))
                                        .clickable {
                                            seeAllProjects[project.path] = !isSeeAll
                                        }
                                        .padding(horizontal = 8.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = if (isSeeAll) "Thu gọn danh sách" else "Xem tất cả ($totalCount)",
                                        color = ClaudeAmber,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // ───────────────────────────── Các hộp thoại thao tác ─────────────────────────────

    if (showAddProjectPicker) {
        FolderPickerDialog(
            daemonUrl = daemonUrl,
            daemonToken = daemonToken,
            initialPath = selectedProjectPath.ifEmpty { "/home/thanh" },
            title = "Thêm thư mục dự án",
            confirmLabel = "Thêm dự án",
            onSelectPath = { chosenPath ->
                showAddProjectPicker = false
                onAddProject(chosenPath)
            },
            onDismiss = { showAddProjectPicker = false },
        )
    }

    if (newSessionDialogProjectPath != null) {
        NewSessionDialog(
            daemonUrl = daemonUrl,
            daemonToken = daemonToken,
            initialProjectPath = newSessionDialogProjectPath!!,
            projects = projects,
            initialAgentId = selectedAgentId,
            agentDetails = agentDetails,
            onConfirm = { cwd, agentId, model ->
                newSessionDialogProjectPath = null
                onCreateSession(cwd, agentId, model)
            },
            onDismiss = { newSessionDialogProjectPath = null },
        )
    }

    if (menuProject != null) {
        val proj = menuProject!!
        ProjectActionDialog(
            project = proj,
            onNewSessionHere = {
                menuProject = null
                newSessionDialogProjectPath = proj.path
            },
            onOpenTerminalHere = {
                menuProject = null
                onSelectProjectPath(proj.path)
                onOpenTerminalAtProject(proj.path)
            },
            onTogglePin = {
                menuProject = null
                onTogglePinProject(proj)
            },
            onRemoveFromList = {
                menuProject = null
                confirmRemoveProject = proj
            },
            onDismiss = { menuProject = null },
        )
    }

    if (confirmRemoveProject != null) {
        val proj = confirmRemoveProject!!
        ConfirmActionDialog(
            title = "Bỏ dự án khỏi danh sách?",
            message = "Thư mục \"${proj.path}\" sẽ được ẩn khỏi thanh bên. Toàn bộ tệp tin trên máy vẫn được giữ nguyên.",
            confirmLabel = "Bỏ khỏi danh sách",
            isDanger = true,
            onConfirm = {
                confirmRemoveProject = null
                onRemoveProject(proj)
            },
            onDismiss = { confirmRemoveProject = null },
        )
    }

    if (menuSession != null) {
        val sess = menuSession!!
        SessionActionDialog(
            session = sess,
            onCompactNow = {
                menuSession = null
                onCompactSession(sess)
            },
            onRename = {
                menuSession = null
                renameTargetSession = sess
            },
            onTogglePin = {
                menuSession = null
                onTogglePinSession(sess)
            },
            onDelete = {
                menuSession = null
                confirmDeleteSession = sess
            },
            onDismiss = { menuSession = null },
        )
    }

    if (renameTargetSession != null) {
        val sess = renameTargetSession!!
        TextPromptDialog(
            title = "Đổi tên phiên trò chuyện",
            subtitle = "${sess.cwd} · #${sess.id.take(6)}",
            initialValue = sess.title,
            placeholder = "Nhập tiêu đề phiên…",
            confirmLabel = "Lưu tên",
            onConfirm = { newTitle ->
                renameTargetSession = null
                onRenameSession(sess, newTitle)
            },
            onDismiss = { renameTargetSession = null },
        )
    }

    if (confirmDeleteSession != null) {
        val sess = confirmDeleteSession!!
        ConfirmActionDialog(
            title = "Xoá lịch sử phiên này?",
            message = "Phiên \"${sess.title}\" (#${sess.id.take(6)}) sẽ bị dừng nếu đang chạy và xoá tệp lịch sử phiên trong Turbo Android.",
            confirmLabel = "Xoá phiên",
            isDanger = true,
            onConfirm = {
                confirmDeleteSession = null
                onDeleteSession(sess)
            },
            onDismiss = { confirmDeleteSession = null },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ProjectFolderHeaderRow(
    project: ProjectItem,
    isCollapsed: Boolean,
    isSelectedProject: Boolean,
    onToggleCollapse: () -> Unit,
    onQuickNewSession: () -> Unit,
    onOpenMenu: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 42.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(if (isSelectedProject) CardSurface.copy(alpha = 0.65f) else Color.Transparent)
            .combinedClickable(
                onClick = onToggleCollapse,
                onLongClick = onOpenMenu,
            )
            .padding(horizontal = 6.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LineIcon(
            d = if (isCollapsed) Ic.CHEVRON_RIGHT else Ic.CHEVRON_DOWN,
            color = TextSecondary,
            size = 13.dp,
        )
        Spacer(Modifier.width(5.dp))
        LineIcon(
            d = Ic.FOLDER,
            color = if (project.pinned) ClaudeAmber else TextSecondary,
            size = 15.dp,
        )
        Spacer(Modifier.width(7.dp))
        Text(
            text = project.name.ifEmpty { project.path },
            color = TextPrimary,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (project.pinned) {
            Spacer(Modifier.width(4.dp))
            LineIcon(Ic.PIN, ClaudeAmber, size = 11.dp)
        }
        Spacer(Modifier.width(4.dp))
        Box(
            modifier = Modifier
                .size(30.dp)
                .clip(RoundedCornerShape(7.dp))
                .clickable(onClick = onQuickNewSession),
            contentAlignment = Alignment.Center,
        ) {
            LineIcon(Ic.PLUS, TextSecondary, size = 14.dp)
        }
        Box(
            modifier = Modifier
                .size(30.dp)
                .clip(RoundedCornerShape(7.dp))
                .clickable(onClick = onOpenMenu),
            contentAlignment = Alignment.Center,
        ) {
            LineIcon(Ic.MORE_VERT, TextSecondary, size = 14.dp, stroke = 2.4.dp)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AntigravitySessionRow(
    session: SessionSummary,
    isSelected: Boolean,
    effectiveState: String,
    showFolderSubtitle: Boolean,
    onClick: () -> Unit,
    onOpenMenu: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val vis = agentVisualFor(session.agent)
    val isRunning = effectiveState == "running" || effectiveState == "stopping"
    val ageLabel = remember(session.updatedAt, session.createdAt) {
        formatRelativeAge(session.updatedAt.ifEmpty { session.createdAt })
    }
    val rowBg = if (isSelected) ElevatedSurface else Color.Transparent
    val rowBorder = if (isSelected) vis.tint.copy(alpha = 0.45f) else Color.Transparent

    Column(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 40.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(rowBg)
            .border(1.dp, rowBorder, RoundedCornerShape(9.dp))
            .combinedClickable(
                onClick = onClick,
                onLongClick = onOpenMenu,
            )
            .padding(start = 10.dp, end = 4.dp, top = 5.dp, bottom = 5.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // Running dot / spinner + Agent colour dot
            if (isRunning) {
                SpinningRing(color = StatusGreen, size = 10.dp, stroke = 1.6.dp)
                Spacer(Modifier.width(5.dp))
            }
            StatusDot(color = vis.tint, size = 7.dp)
            Spacer(Modifier.width(7.dp))

            if (session.pinned) {
                LineIcon(Ic.PIN, ClaudeAmber, size = 11.dp)
                Spacer(Modifier.width(4.dp))
            }

            Text(
                text = session.title.ifEmpty { "Phiên ${session.id.take(6)}" },
                color = if (isSelected) TextPrimary else TextSecondary,
                fontSize = 12.5.sp,
                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )

            if (ageLabel.isNotEmpty()) {
                Spacer(Modifier.width(6.dp))
                Text(
                    text = ageLabel,
                    color = if (isRunning) StatusGreen else TextSecondary,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
            }

            Spacer(Modifier.width(2.dp))
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(onClick = onOpenMenu),
                contentAlignment = Alignment.Center,
            ) {
                LineIcon(Ic.MORE_VERT, TextSecondary, size = 13.dp, stroke = 2.3.dp)
            }
        }

        if (showFolderSubtitle) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = session.cwd,
                color = TextMuted,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 14.dp),
            )
        }
    }
}

@Composable
private fun ProjectActionDialog(
    project: ProjectItem,
    onNewSessionHere: () -> Unit,
    onOpenTerminalHere: () -> Unit,
    onTogglePin: () -> Unit,
    onRemoveFromList: () -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .surfaceCard(radius = 16.dp, bg = PanelBg)
                .verticalScroll(rememberScrollState())
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconTile(Ic.FOLDER, ClaudeAmber, boxSize = 34.dp, radius = 9.dp, iconSize = 17.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = project.name,
                        color = TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = project.path,
                        color = TextMuted,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Spacer(Modifier.height(4.dp))

            MenuActionItem(
                icon = Ic.PLUS,
                label = "Phiên mới ở đây",
                tint = ClaudeAmber,
                onClick = onNewSessionHere,
            )
            MenuActionItem(
                icon = Ic.TERMINAL,
                label = "Mở Terminal ở đây",
                tint = CodexGreen,
                onClick = onOpenTerminalHere,
            )
            MenuActionItem(
                icon = Ic.PIN,
                label = if (project.pinned) "Bỏ ghim dự án" else "Ghim dự án lên đầu",
                tint = TextPrimary,
                onClick = onTogglePin,
            )
            MenuActionItem(
                icon = Ic.TRASH,
                label = "Bỏ khỏi danh sách dự án",
                tint = DangerRed,
                onClick = onRemoveFromList,
            )
        }
    }
}

@Composable
internal fun SessionActionDialog(
    session: SessionSummary,
    onCompactNow: (() -> Unit)? = null,
    onRename: () -> Unit,
    onTogglePin: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    val vis = agentVisualFor(session.agent)
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .surfaceCard(radius = 16.dp, bg = PanelBg)
                .verticalScroll(rememberScrollState())
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusDot(vis.tint, size = 9.dp)
                Spacer(Modifier.width(9.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = session.title,
                        color = TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${vis.displayName} · ${session.cwd} · #${session.id.take(6)}",
                        color = TextMuted,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Spacer(Modifier.height(4.dp))

            if (onCompactNow != null) {
                MenuActionItem(
                    icon = Ic.SPARKLES,
                    label = "Thu gọn ngay",
                    tint = ClaudeAmber,
                    onClick = onCompactNow,
                )
            }
            MenuActionItem(
                icon = Ic.EDIT,
                label = "Đổi tên phiên",
                tint = TextPrimary,
                onClick = onRename,
            )
            MenuActionItem(
                icon = Ic.PIN,
                label = if (session.pinned) "Bỏ ghim phiên" else "Ghim phiên lên đầu",
                tint = ClaudeAmber,
                onClick = onTogglePin,
            )
            MenuActionItem(
                icon = Ic.TRASH,
                label = "Xoá phiên trò chuyện",
                tint = DangerRed,
                onClick = onDelete,
            )
        }
    }
}

@Composable
private fun MenuActionItem(
    icon: String,
    label: String,
    tint: Color,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .surfaceCard(radius = 11.dp, bg = CardSurface)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LineIcon(icon, tint, size = 17.dp)
        Spacer(Modifier.width(12.dp))
        Text(
            text = label,
            color = tint,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
fun NewSessionDialog(
    daemonUrl: String,
    daemonToken: String,
    initialProjectPath: String,
    projects: List<ProjectItem>,
    initialAgentId: String,
    agentDetails: List<AgentDetail>,
    onConfirm: (cwd: String, agentId: String, model: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var chosenPath by rememberSaveable(initialProjectPath) {
        mutableStateOf(initialProjectPath.ifEmpty { "/home/thanh" })
    }
    var chosenAgent by rememberSaveable(initialAgentId) {
        mutableStateOf(initialAgentId.ifEmpty { "claude" })
    }
    val currentAgentDetail = agentDetails.find { it.id.equals(chosenAgent, ignoreCase = true) }
        ?: DaemonApi.defaultAgentDetails.find { it.id.equals(chosenAgent, ignoreCase = true) }
    var chosenModel by rememberSaveable(chosenAgent, currentAgentDetail?.defaultModel) {
        mutableStateOf(currentAgentDetail?.defaultModel.orEmpty())
    }
    var showFolderPicker by rememberSaveable { mutableStateOf(false) }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .widthIn(max = 520.dp)
                .fillMaxWidth()
                .surfaceCard(radius = 18.dp, bg = PanelBg)
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconTile(Ic.PLUS, ClaudeAmber, boxSize = 36.dp, radius = 10.dp, iconSize = 18.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "Tạo phiên trò chuyện mới",
                        color = TextPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "Chọn thư mục dự án, tác nhân AI và model thực thi",
                        color = TextMuted,
                        fontSize = 12.sp,
                    )
                }
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    LineIcon(Ic.CLOSE, TextMuted, size = 16.dp)
                }
            }

            Spacer(Modifier.height(16.dp))

            // 1. Chọn thư mục dự án (cwd)
            Text(
                text = "THƯ MỤC DỰ ÁN (CWD)",
                color = TextMuted,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.5.sp,
            )
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .surfaceCard(radius = 11.dp, bg = CodeSurface)
                    .clickable { showFolderPicker = true }
                    .padding(horizontal = 13.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LineIcon(Ic.FOLDER, ClaudeAmber, size = 16.dp)
                Spacer(Modifier.width(9.dp))
                Text(
                    text = chosenPath,
                    color = TextPrimary,
                    fontSize = 13.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Đổi…",
                    color = ClaudeAmber,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                )
            }

            if (projects.size > 1) {
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    projects.forEach { proj ->
                        val active = proj.path == chosenPath
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (active) ClaudeAmber.copy(alpha = 0.16f) else CardSurface)
                                .border(
                                    1.dp,
                                    if (active) ClaudeAmber.copy(alpha = 0.5f) else Hairline,
                                    RoundedCornerShape(8.dp),
                                )
                                .clickable { chosenPath = proj.path }
                                .padding(horizontal = 9.dp, vertical = 5.dp),
                        ) {
                            Text(
                                text = proj.name,
                                color = if (active) ClaudeAmber else TextSecondary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            // 2. Chọn Agent
            Text(
                text = "TÁC NHÂN AI (AGENT)",
                color = TextMuted,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.5.sp,
            )
            Spacer(Modifier.height(6.dp))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val list = agentDetails.ifEmpty { DaemonApi.defaultAgentDetails }
                list.forEach { agent ->
                    val vis = agentVisualFor(agent.id)
                    val isSelected = agent.id.equals(chosenAgent, ignoreCase = true)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .surfaceCard(
                                radius = 11.dp,
                                bg = if (isSelected) ElevatedSurface else CardSurface,
                                borderColor = if (isSelected) vis.tint.copy(alpha = 0.6f) else Hairline,
                            )
                            .clickable(enabled = agent.installed) {
                                chosenAgent = agent.id
                                chosenModel = agent.defaultModel
                            }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        StatusDot(
                            color = if (agent.installed) vis.tint else TextMuted,
                            size = 8.dp,
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = agent.name,
                                    color = if (agent.installed) TextPrimary else TextMuted,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                if (agent.version.isNotEmpty()) {
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = "v${agent.version}",
                                        color = TextMuted,
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace,
                                    )
                                }
                            }
                            val statusText = when {
                                !agent.installed -> "Chưa cài đặt"
                                agent.authKind == "free" -> "Model miễn phí · Sẵn sàng"
                                agent.loggedIn -> "Đã đăng nhập · Sẵn sàng"
                                else -> "Chưa đăng nhập"
                            }
                            Text(
                                text = statusText,
                                color = if (agent.installed && (agent.loggedIn || agent.authKind == "free")) StatusGreen else StatusAmber,
                                fontSize = 11.sp,
                            )
                        }
                        if (isSelected) {
                            LineIcon(Ic.CHECK, vis.tint, size = 16.dp, stroke = 2.2.dp)
                        }
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            // 3. Chọn Model
            Text(
                text = "MODEL THỰC THI",
                color = TextMuted,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.5.sp,
            )
            Spacer(Modifier.height(6.dp))
            val availableModels = currentAgentDetail?.models.orEmpty()
            if (availableModels.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    availableModels.forEach { m ->
                        val active = m == chosenModel
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (active) ClaudeAmber.copy(alpha = 0.16f) else CardSurface)
                                .border(
                                    1.dp,
                                    if (active) ClaudeAmber.copy(alpha = 0.55f) else Hairline,
                                    RoundedCornerShape(8.dp),
                                )
                                .clickable { chosenModel = m }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                        ) {
                            Text(
                                text = m,
                                color = if (active) ClaudeAmber else TextSecondary,
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(40.dp)
                    .surfaceCard(radius = 10.dp, bg = CodeSurface)
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (chosenModel.isEmpty()) {
                    Text(
                        text = "Mặc định của CLI (hoặc nhập tên model)…",
                        color = TextMuted,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                }
                BasicTextField(
                    value = chosenModel,
                    onValueChange = { chosenModel = it },
                    singleLine = true,
                    textStyle = TextStyle(
                        color = TextPrimary,
                        fontSize = 12.5.sp,
                        fontFamily = FontFamily.Monospace,
                    ),
                    cursorBrush = SolidColor(ClaudeAmber),
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Spacer(Modifier.height(18.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(42.dp)
                        .surfaceCard(radius = 11.dp, bg = CardSurface)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Huỷ",
                        color = TextSecondary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(42.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(ClaudeAmber)
                        .clickable {
                            onConfirm(chosenPath.trim().ifEmpty { "/home/thanh" }, chosenAgent, chosenModel.trim())
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Bắt đầu phiên",
                        color = Color(0xFF0B0C0E),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }

    if (showFolderPicker) {
        FolderPickerDialog(
            daemonUrl = daemonUrl,
            daemonToken = daemonToken,
            initialPath = chosenPath,
            title = "Chọn thư mục cho phiên mới",
            confirmLabel = "Chọn thư mục",
            onSelectPath = { picked ->
                chosenPath = picked
                showFolderPicker = false
            },
            onDismiss = { showFolderPicker = false },
        )
    }
}
