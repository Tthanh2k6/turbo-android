package vn.trungthanh.turboandroid

import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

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
    /** `onResult(null)` khi đã tạo xong, `onResult(lỗi)` khi không tạo được: hộp Phiên mới giữ mở và báo lỗi. */
    onCreateSession: (cwd: String, agentId: String, model: String, onResult: (error: String?) -> Unit) -> Unit,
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
    /** Lỗi của lần tìm nội dung gần nhất (null = không lỗi). Có lỗi thì hiện dòng lỗi + "Thử lại". */
    searchContentError: String? = null,
    /** Mở trang Cài đặt › Agent (nút "Đăng nhập" trong hộp Phiên mới). null = không hiện nút. */
    onOpenAgentsPage: (() -> Unit)? = null,
) {
    var showSearchBox by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var sortBy by rememberSaveable { mutableStateOf("recent") } // "recent" | "name"
    var showSortMenu by remember { mutableStateOf(false) }
    // Truy vấn đã gửi đi tìm nội dung, để ghi câu "không có kết quả" và để Thử lại
    var lastContentQuery by rememberSaveable { mutableStateOf("") }

    var showAddProjectPicker by rememberSaveable { mutableStateOf(false) }
    var newSessionDialogProjectPath by rememberSaveable { mutableStateOf<String?>(null) }

    // Menu ⋮ đang mở: khoá theo dự án / theo chỗ hiện của phiên (một phiên có thể hiện ở nhiều mục)
    var menuProjectPath by remember { mutableStateOf<String?>(null) }
    var confirmRemoveProject by remember { mutableStateOf<ProjectItem?>(null) }

    var menuSessionKey by remember { mutableStateOf<String?>(null) }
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

    // Các mục menu ⋮ của một phiên (dùng chung cho mọi chỗ hiện hàng phiên)
    val sessionMenu: @Composable ColumnScope.(SessionSummary) -> Unit = { sess ->
        SessionMenuItems(
            session = sess,
            onCompactNow = {
                menuSessionKey = null
                onCompactSession(sess)
            },
            onRename = {
                menuSessionKey = null
                renameTargetSession = sess
            },
            onTogglePin = {
                menuSessionKey = null
                onTogglePinSession(sess)
            },
            onDelete = {
                menuSessionKey = null
                confirmDeleteSession = sess
            },
        )
    }

    Column(
        modifier = modifier
            .background(PanelBg)
            .padding(12.dp),
    ) {
        // Đầu bảng: tên bảng + Tìm, Sắp xếp, Thêm dự án
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Dự án",
                color = TextPrimary,
                fontSize = TextSize.body,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                modifier = Modifier.weight(1f),
            )

            // Sắp xếp: chữ ghi rõ thứ tự đang dùng, chạm để chọn
            Box {
                PickerButton(
                    label = if (sortBy == "name") "Tên" else "Gần đây",
                    onClick = { showSortMenu = true },
                )
                AppMenu(expanded = showSortMenu, onDismiss = { showSortMenu = false }) {
                    MenuRow(
                        label = "Gần đây nhất",
                        onClick = { sortBy = "recent"; showSortMenu = false },
                        icon = Ic.CLOCK,
                        hint = if (sortBy == "recent") "Đang dùng" else "",
                    )
                    MenuRow(
                        label = "Theo tên",
                        onClick = { sortBy = "name"; showSortMenu = false },
                        icon = Ic.SORT,
                        hint = if (sortBy == "name") "Đang dùng" else "",
                    )
                }
            }

            // Tìm kiếm
            AppIconButton(
                icon = Ic.SEARCH,
                onClick = {
                    showSearchBox = !showSearchBox
                    if (!showSearchBox) {
                        searchQuery = ""
                        lastContentQuery = ""
                        onClearSearchContent()
                    }
                },
                selected = showSearchBox,
                contentDescription = if (showSearchBox) "Đóng tìm kiếm" else "Tìm phiên",
            )

            // Thêm dự án: mở Folder Picker
            AppIconButton(
                icon = Ic.FOLDER_PLUS,
                onClick = { showAddProjectPicker = true },
                contentDescription = "Thêm dự án",
            )
        }

        Spacer(Modifier.height(8.dp))

        // Nút "Phiên mới" thanh thoát kiểu Claude / Antigravity: bề mặt nổi + viền mảnh + chấm màu agent
        val defaultAgentVis = agentVisualFor(selectedAgentId)
        val newSessionShape = RoundedCornerShape(Radius.md)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 44.dp)
                .clip(newSessionShape)
                .background(CardSurface)
                .border(1.dp, Hairline, newSessionShape)
                .clickable {
                    newSessionDialogProjectPath = selectedProjectPath.ifEmpty {
                        projects.firstOrNull()?.path ?: DEFAULT_HOME_DIR
                    }
                }
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LineIcon(d = Ic.PLUS, color = TextPrimary, size = 16.dp, stroke = 2.dp)
            Spacer(Modifier.width(8.dp))
            Text(
                text = "Phiên mới",
                color = TextPrimary,
                fontSize = TextSize.body,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                modifier = Modifier.weight(1f),
            )
            StatusDot(defaultAgentVis.tint, size = 6.dp)
            Spacer(Modifier.width(6.dp))
            Text(
                text = defaultAgentVis.shortBadge,
                color = TextMuted,
                fontSize = TextSize.caption,
                maxLines = 1,
            )
        }

        // Ô Tìm kiếm (lọc tiêu đề trực tiếp + Enter để tìm toàn văn GET /api/sessions?query=)
        if (showSearchBox) {
            Spacer(Modifier.height(8.dp))
            AppTextField(
                value = searchQuery,
                onValueChange = {
                    searchQuery = it
                    if (it.isBlank()) onClearSearchContent()
                },
                modifier = Modifier.fillMaxWidth(),
                placeholder = "Tìm phiên, Enter để tìm nội dung",
                icon = Ic.SEARCH,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(
                    onSearch = {
                        if (cleanQuery.isNotEmpty()) {
                            lastContentQuery = cleanQuery
                            onSearchContent(cleanQuery)
                        }
                    },
                ),
                trailing = if (searchQuery.isNotEmpty()) {
                    {
                        AppIconButton(
                            icon = Ic.CLOSE,
                            onClick = {
                                searchQuery = ""
                                lastContentQuery = ""
                                onClearSearchContent()
                            },
                            size = 40.dp,
                            iconSize = 14.dp,
                            contentDescription = "Xoá tìm kiếm",
                        )
                    }
                } else {
                    null
                },
            )
        }

        Spacer(Modifier.height(8.dp))

        // Danh sách cuộn chính: Kết quả tìm nội dung (nếu có), Mục "Đã ghim", và Danh sách Dự án
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            // Kết quả tìm kiếm nội dung từ GET /api/sessions?query=
            if (searchingContent) {
                item(key = "searching-indicator") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 40.dp)
                            .padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SpinningRing(color = TextMuted, size = 13.dp, stroke = 1.8.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = "Đang tìm trong nội dung…",
                            color = TextMuted,
                            fontSize = TextSize.caption,
                        )
                    }
                }
            } else if (searchContentError != null && lastContentQuery.isNotEmpty()) {
                // Lỗi tìm kiếm tách khỏi "không có kết quả"
                item(key = "search-error") {
                    InlineNotice(
                        text = "Không tìm được trong nội dung: $searchContentError",
                        kind = NoticeKind.Error,
                        onDismiss = {
                            lastContentQuery = ""
                            onClearSearchContent()
                        },
                        action = {
                            AppButton(
                                label = "Thử lại",
                                onClick = { onSearchContent(lastContentQuery) },
                                kind = ButtonKind.Ghost,
                                compact = true,
                            )
                        },
                    )
                    Spacer(Modifier.height(8.dp))
                }
            } else if (searchResults != null) {
                item(key = "search-results-header") {
                    SectionHeader(
                        text = "Kết quả trong nội dung · ${searchResults.size}",
                        modifier = Modifier.padding(start = 10.dp),
                        trailing = {
                            AppButton(
                                label = "Đóng",
                                onClick = { onClearSearchContent() },
                                kind = ButtonKind.Ghost,
                                compact = true,
                            )
                        },
                    )
                }
                if (searchResults.isEmpty()) {
                    item(key = "search-no-results") {
                        Text(
                            text = lastContentQuery.ifEmpty { cleanQuery }.let { q ->
                                if (q.isNotEmpty()) "Không có phiên nào chứa “$q”" else "Không có phiên nào khớp"
                            },
                            color = TextMuted,
                            fontSize = TextSize.caption,
                            lineHeight = 18.sp,
                            modifier = Modifier.padding(start = 10.dp, end = 10.dp, bottom = 4.dp),
                        )
                    }
                }
                searchResults.forEach { session ->
                    item(key = "search-hit-${session.id}") {
                        val menuKey = "search-hit-${session.id}"
                        SessionRow(
                            session = session,
                            isSelected = session.id == activeSessionId,
                            effectiveState = if (session.id == activeSessionId) activeSessionState else session.state,
                            showFolderSubtitle = true,
                            onClick = { onSelectSession(session) },
                            menuOpen = menuSessionKey == menuKey,
                            onOpenMenu = { menuSessionKey = menuKey },
                            onDismissMenu = { if (menuSessionKey == menuKey) menuSessionKey = null },
                            menuContent = { sessionMenu(session) },
                        )
                    }
                }
                item(key = "search-divider") {
                    Spacer(Modifier.height(8.dp))
                    HDivider()
                    Spacer(Modifier.height(8.dp))
                }
            }

            // Mục "Đã ghim" đầu tiên
            val pinnedProjects = sortedProjects.filter { it.pinned }
            val hasPinnedSection = pinnedProjects.isNotEmpty() || pinnedSessions.isNotEmpty()
            // Phiên đã ghim chỉ hiện một lần (ở mục "Đã ghim"), không lặp lại trong dự án
            val pinnedSessionIds = pinnedSessions.mapTo(HashSet()) { it.id }
            if (hasPinnedSection) {
                item(key = "pinned-section-header") {
                    SectionHeader(text = "Đã ghim", modifier = Modifier.padding(start = 10.dp))
                }

                // Các phiên đã ghim lẻ (truy cập nhanh 1 chạm)
                pinnedSessions.forEach { session ->
                    item(key = "pinned-session-${session.id}") {
                        val menuKey = "pinned-session-${session.id}"
                        SessionRow(
                            session = session,
                            isSelected = session.id == activeSessionId,
                            effectiveState = if (session.id == activeSessionId) activeSessionState else session.state,
                            showFolderSubtitle = false,
                            onClick = { onSelectSession(session) },
                            menuOpen = menuSessionKey == menuKey,
                            onOpenMenu = { menuSessionKey = menuKey },
                            onDismissMenu = { if (menuSessionKey == menuKey) menuSessionKey = null },
                            menuContent = { sessionMenu(session) },
                        )
                    }
                }
            }

            // Danh sách từng dự án (ghim xếp trước, sau đó là các dự án khác)
            val firstUnpinnedPath = sortedProjects.firstOrNull { !it.pinned }?.path
            sortedProjects.forEach { project ->
                val isCollapsed = collapsedProjects[project.path] == true
                val isSeeAll = seeAllProjects[project.path] == true
                val isSelectedProj = project.path == selectedProjectPath

                if (hasPinnedSection && project.path == firstUnpinnedPath) {
                    item(key = "unpinned-section-header") {
                        SectionHeader(
                            text = if (pinnedProjects.isNotEmpty()) "Dự án khác" else "Tất cả dự án",
                            modifier = Modifier.padding(start = 10.dp, top = 8.dp),
                        )
                    }
                }

                item(key = "proj-header-${project.path}") {
                    ProjectFolderHeaderRow(
                        project = project,
                        isCollapsed = isCollapsed,
                        isSelectedProject = isSelectedProj,
                        // Mũi tên chỉ gập/mở; chạm tên chỉ chọn dự án (dự án đang gập thì mở ra)
                        onToggleCollapse = {
                            collapsedProjects[project.path] = !isCollapsed
                        },
                        onSelect = {
                            onSelectProjectPath(project.path)
                            if (isCollapsed) collapsedProjects[project.path] = false
                        },
                        onQuickNewSession = {
                            onSelectProjectPath(project.path)
                            newSessionDialogProjectPath = project.path
                        },
                        menuOpen = menuProjectPath == project.path,
                        onOpenMenu = { menuProjectPath = project.path },
                        onDismissMenu = { if (menuProjectPath == project.path) menuProjectPath = null },
                        menuContent = {
                            ProjectMenuItems(
                                project = project,
                                onNewSessionHere = {
                                    menuProjectPath = null
                                    newSessionDialogProjectPath = project.path
                                },
                                onOpenTerminalHere = {
                                    menuProjectPath = null
                                    onSelectProjectPath(project.path)
                                    onOpenTerminalAtProject(project.path)
                                },
                                onTogglePin = {
                                    menuProjectPath = null
                                    onTogglePinProject(project)
                                },
                                onRemoveFromList = {
                                    menuProjectPath = null
                                    confirmRemoveProject = project
                                },
                            )
                        },
                    )
                }

                if (!isCollapsed) {
                    val orderedSessions = project.sessions
                        .filterNot { it.id in pinnedSessionIds }
                        .sortedWith { a, b ->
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
                                text = if (project.sessions.isEmpty()) "Chưa có phiên" else "Các phiên đã ghim ở trên",
                                color = TextMuted,
                                fontSize = TextSize.caption,
                                modifier = Modifier.padding(start = SessionIndent + 32.dp, top = 2.dp, bottom = 8.dp),
                            )
                        }
                    } else {
                        visibleSessions.forEach { session ->
                            item(key = "proj-${project.path}-sess-${session.id}") {
                                val menuKey = "proj-${project.path}-sess-${session.id}"
                                SessionRow(
                                    session = session,
                                    isSelected = session.id == activeSessionId,
                                    effectiveState = if (session.id == activeSessionId) activeSessionState else session.state,
                                    showFolderSubtitle = false,
                                    onClick = {
                                        onSelectProjectPath(project.path)
                                        onSelectSession(session)
                                    },
                                    menuOpen = menuSessionKey == menuKey,
                                    onOpenMenu = { menuSessionKey = menuKey },
                                    onDismissMenu = { if (menuSessionKey == menuKey) menuSessionKey = null },
                                    menuContent = { sessionMenu(session) },
                                    modifier = Modifier.padding(start = SessionIndent),
                                )
                            }
                        }

                        if (totalCount > 6) {
                            item(key = "proj-seeall-${project.path}") {
                                AppButton(
                                    label = if (isSeeAll) "Thu gọn" else "Xem tất cả ($totalCount)",
                                    onClick = { seeAllProjects[project.path] = !isSeeAll },
                                    modifier = Modifier.padding(start = SessionIndent),
                                    kind = ButtonKind.Ghost,
                                    compact = true,
                                )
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
            initialPath = selectedProjectPath.ifEmpty { DEFAULT_HOME_DIR },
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
            onConfirm = { cwd, agentId, model, onResult ->
                onCreateSession(cwd, agentId, model) { err ->
                    if (err == null) newSessionDialogProjectPath = null
                    onResult(err)
                }
            },
            onDismiss = { newSessionDialogProjectPath = null },
            onLoginAgent = onOpenAgentsPage?.let { open ->
                { _: String ->
                    newSessionDialogProjectPath = null
                    open()
                }
            },
        )
    }

    if (confirmRemoveProject != null) {
        val proj = confirmRemoveProject!!
        ConfirmActionDialog(
            title = "Bỏ dự án khỏi danh sách?",
            message = "\"${proj.path}\" sẽ được ẩn khỏi bảng bên. Tệp trên máy vẫn giữ nguyên.",
            confirmLabel = "Bỏ khỏi danh sách",
            isDanger = true,
            onConfirm = {
                confirmRemoveProject = null
                onRemoveProject(proj)
            },
            onDismiss = { confirmRemoveProject = null },
        )
    }

    if (renameTargetSession != null) {
        val sess = renameTargetSession!!
        TextPromptDialog(
            title = "Đổi tên phiên",
            subtitle = "${sess.cwd} · #${sess.id.take(6)}",
            initialValue = sess.title,
            placeholder = "Tên phiên",
            confirmLabel = "Lưu",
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
            title = "Xoá phiên này?",
            message = "Phiên \"${sess.title}\" sẽ bị dừng nếu đang chạy, và lịch sử của phiên bị xoá khỏi Turbo Android.",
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

/** Thư mục gốc mặc định khi chưa chọn dự án (cùng gốc daemon cho phép ghi). */
internal const val DEFAULT_HOME_DIR = "/home/thanh"

/** Hai mũi tên chụm vào (thu gọn ngữ cảnh). */
private const val CompactContextIcon = "M4 14h6v6M20 10h-6V4M14 10l7-7M3 21l7-7"

/** Thụt lề của hàng phiên so với hàng dự án, để chấm agent nằm thẳng dưới icon thư mục. */
private val SessionIndent = 28.dp

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ProjectFolderHeaderRow(
    project: ProjectItem,
    isCollapsed: Boolean,
    isSelectedProject: Boolean,
    onToggleCollapse: () -> Unit,
    onSelect: () -> Unit,
    onQuickNewSession: () -> Unit,
    menuOpen: Boolean,
    onOpenMenu: () -> Unit,
    onDismissMenu: () -> Unit,
    menuContent: @Composable ColumnScope.() -> Unit,
) {
    CloseMenuWhenScrolledAway(menuOpen, onDismissMenu)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .clip(RoundedCornerShape(Radius.md))
            .combinedClickable(
                onClick = onSelect,
                onLongClick = onOpenMenu,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Mũi tên gập/mở có vùng chạm riêng 36dp, tách khỏi chọn dự án
        AppIconButton(
            icon = if (isCollapsed) Ic.CHEVRON_RIGHT else Ic.CHEVRON_DOWN,
            onClick = onToggleCollapse,
            tint = TextMuted,
            size = 36.dp,
            iconSize = 14.dp,
            contentDescription = if (isCollapsed) "Mở dự án" else "Gập dự án",
        )
        LineIcon(
            d = Ic.FOLDER,
            color = if (isSelectedProject) TextPrimary else TextSecondary,
            size = 16.dp,
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = project.name.ifEmpty { project.path },
            color = TextPrimary,
            fontSize = TextSize.body,
            fontWeight = if (isSelectedProject) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (project.pinned) {
            Spacer(Modifier.width(6.dp))
            LineIcon(Ic.PIN, TextMuted, size = 12.dp)
        }
        Spacer(Modifier.width(4.dp))
        AppIconButton(
            Ic.PLUS,
            onClick = onQuickNewSession,
            size = 36.dp,
            iconSize = 16.dp,
            contentDescription = "Phiên mới trong dự án",
        )
        Box {
            AppIconButton(
                Ic.MORE_VERT,
                onClick = onOpenMenu,
                size = 36.dp,
                iconSize = 16.dp,
                contentDescription = "Tuỳ chọn dự án",
            )
            AppMenu(expanded = menuOpen, onDismiss = onDismissMenu, content = menuContent)
        }
    }
}

/** Hàng có menu ⋮ cuộn khỏi màn khi menu đang mở: đóng menu, để khi cuộn lại không tự bật lên. */
@Composable
private fun CloseMenuWhenScrolledAway(menuOpen: Boolean, onDismissMenu: () -> Unit) {
    if (menuOpen) {
        val dismiss by rememberUpdatedState(onDismissMenu)
        DisposableEffect(Unit) { onDispose { dismiss() } }
    }
}

/**
 * Hàng phiên. Chấm đầu hàng mang màu agent; khi phiên đang chạy, chấm đổi thành vòng xoay cùng màu.
 * Dùng hàng riêng thay cho ListRow vì cần nhấn giữ để mở menu.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SessionRow(
    session: SessionSummary,
    isSelected: Boolean,
    effectiveState: String,
    showFolderSubtitle: Boolean,
    onClick: () -> Unit,
    menuOpen: Boolean,
    onOpenMenu: () -> Unit,
    onDismissMenu: () -> Unit,
    menuContent: @Composable ColumnScope.() -> Unit,
    modifier: Modifier = Modifier,
) {
    CloseMenuWhenScrolledAway(menuOpen, onDismissMenu)
    val vis = agentVisualFor(session.agent)
    val isRunning = effectiveState == "running" || effectiveState == "stopping"
    val isFailed = effectiveState == "error"
    val ageLabel = remember(session.updatedAt, session.createdAt) {
        formatRelativeAge(session.updatedAt.ifEmpty { session.createdAt })
    }

    val rowShape = RoundedCornerShape(Radius.md)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = if (showFolderSubtitle) 52.dp else 44.dp)
            .clip(rowShape)
            .background(if (isSelected) ElevatedSurface else Color.Transparent)
            .then(
                if (isSelected) Modifier.border(1.dp, Hairline.copy(alpha = 0.6f), rowShape) else Modifier
            )
            .combinedClickable(
                onClick = onClick,
                onLongClick = onOpenMenu,
            )
            .padding(start = if (isSelected) 4.dp else 10.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (isSelected) {
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height(20.dp)
                    .clip(CircleShape)
                    .background(ClaudeAmber),
            )
            Spacer(Modifier.width(5.dp))
        }
        Box(Modifier.size(12.dp), contentAlignment = Alignment.Center) {
            if (isRunning) {
                SpinningRing(color = vis.tint, size = 12.dp, stroke = 1.6.dp)
            } else if (isFailed) {
                // Lượt chạy cuối lỗi: chấm đỏ thay cho màu agent
                StatusDot(color = DangerRed, size = 7.dp)
            } else {
                StatusDot(color = vis.tint, size = 7.dp)
            }
        }
        Spacer(Modifier.width(10.dp))

        Column(Modifier.weight(1f)) {
            Text(
                text = session.title.ifEmpty { "Phiên ${session.id.take(6)}" },
                color = TextPrimary,
                fontSize = TextSize.body,
                lineHeight = 20.sp,
                fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (showFolderSubtitle) {
                Text(
                    text = session.cwd,
                    color = TextMuted,
                    fontSize = TextSize.caption,
                    lineHeight = 16.sp,
                    fontFamily = MonoFont,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (session.pinned) {
            Spacer(Modifier.width(6.dp))
            LineIcon(Ic.PIN, TextMuted, size = 12.dp)
        }
        if (ageLabel.isNotEmpty()) {
            Spacer(Modifier.width(8.dp))
            Text(
                text = ageLabel,
                color = TextMuted.copy(alpha = 0.72f),
                fontSize = TextSize.caption,
                style = AppTextStyle.copy(fontFeatureSettings = "tnum"),
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.padding(end = if (isSelected) 2.dp else 10.dp),
            )
        }
        // Chỉ hiện nút ⋮ trên phiên đang chọn để tên các phiên khác có thêm không gian; phiên khác nhấn giữ để mở menu.
        Box {
            if (isSelected) {
                AppIconButton(
                    Ic.MORE_VERT,
                    onClick = onOpenMenu,
                    size = 36.dp,
                    iconSize = 16.dp,
                    contentDescription = "Tuỳ chọn phiên",
                )
            }
            AppMenu(expanded = menuOpen, onDismiss = onDismissMenu, content = menuContent)
        }
    }
}

/** Các mục menu ⋮ của dự án, đặt trong `AppMenu` neo vào nút ⋮ của hàng dự án. */
@Composable
private fun ColumnScope.ProjectMenuItems(
    project: ProjectItem,
    onNewSessionHere: () -> Unit,
    onOpenTerminalHere: () -> Unit,
    onTogglePin: () -> Unit,
    onRemoveFromList: () -> Unit,
) {
    MenuRow(label = "Phiên mới ở đây", onClick = onNewSessionHere, icon = Ic.PLUS)
    MenuRow(label = "Mở terminal ở đây", onClick = onOpenTerminalHere, icon = Ic.TERMINAL)
    MenuRow(
        label = if (project.pinned) "Bỏ ghim dự án" else "Ghim dự án",
        onClick = onTogglePin,
        icon = Ic.PIN,
    )
    MenuRow(
        label = "Bỏ khỏi danh sách",
        onClick = onRemoveFromList,
        icon = Ic.TRASH,
        tint = DangerRed,
    )
}

/**
 * Các mục menu ⋮ của một phiên, đặt trong `AppMenu` neo vào nút ⋮ mở nó
 * (hàng phiên ở bảng bên, ⋮ trên thanh trên của Chat).
 */
@Composable
internal fun ColumnScope.SessionMenuItems(
    session: SessionSummary,
    onCompactNow: (() -> Unit)? = null,
    onRename: () -> Unit,
    onTogglePin: () -> Unit,
    onDelete: () -> Unit,
) {
    if (onCompactNow != null) {
        MenuRow(label = "Thu gọn ngữ cảnh", onClick = onCompactNow, icon = CompactContextIcon)
    }
    MenuRow(label = "Đổi tên phiên", onClick = onRename, icon = Ic.EDIT)
    MenuRow(
        label = if (session.pinned) "Bỏ ghim phiên" else "Ghim phiên",
        onClick = onTogglePin,
        icon = Ic.PIN,
    )
    MenuRow(
        label = "Xoá phiên",
        onClick = onDelete,
        icon = Ic.TRASH,
        tint = DangerRed,
    )
}

@Composable
fun NewSessionDialog(
    daemonUrl: String,
    daemonToken: String,
    initialProjectPath: String,
    projects: List<ProjectItem>,
    initialAgentId: String,
    agentDetails: List<AgentDetail>,
    /**
     * Tạo phiên. Hộp giữ mở (nút Tạo phiên quay) tới khi gọi `onResult`:
     * `null` = đã tạo (nơi gọi tự đóng hộp), chuỗi = lỗi, hiện trong hộp.
     */
    onConfirm: (cwd: String, agentId: String, model: String, onResult: (error: String?) -> Unit) -> Unit,
    onDismiss: () -> Unit,
    /** Có thì dòng cảnh báo "chưa đăng nhập" kèm nút "Đăng nhập" (nhận id agent). */
    onLoginAgent: ((agentId: String) -> Unit)? = null,
) {
    var chosenPath by rememberSaveable(initialProjectPath) {
        mutableStateOf(initialProjectPath.ifEmpty { DEFAULT_HOME_DIR })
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
    var creating by remember { mutableStateOf(false) }
    var createError by remember { mutableStateOf<String?>(null) }
    val formScroll = rememberScrollState()
    // Lỗi nằm cuối biểu mẫu, sát hàng nút: cuộn tới để thấy ngay
    LaunchedEffect(createError) {
        if (createError != null) {
            withFrameNanos { } // chờ một khung để maxValue tính cả dòng lỗi
            formScroll.animateScrollTo(formScroll.maxValue)
        }
    }

    // Chỉ cảnh báo khi đã có dữ liệu agent thật từ daemon (danh sách mặc định không biết trạng thái đăng nhập)
    val loadedChosenAgent = agentDetails.find { it.id.equals(chosenAgent, ignoreCase = true) }
    val chosenNotInstalled = loadedChosenAgent != null && !loadedChosenAgent.installed
    val chosenNotLoggedIn = loadedChosenAgent != null && loadedChosenAgent.installed &&
        !(loadedChosenAgent.loggedIn || loadedChosenAgent.authKind == "free")

    AppDialog(
        title = "Phiên mới",
        onDismiss = onDismiss,
        maxWidth = 520.dp,
        // Chạm ra ngoài không làm mất thư mục/agent/model đã chọn
        dismissOnOutside = false,
        actions = {
            AppButton("Huỷ", onClick = onDismiss, kind = ButtonKind.Ghost)
            AppButton(
                label = if (chosenNotLoggedIn) "Tạo phiên (chưa đăng nhập)" else "Tạo phiên",
                onClick = {
                    if (!creating) {
                        creating = true
                        createError = null
                        onConfirm(chosenPath.trim().ifEmpty { DEFAULT_HOME_DIR }, chosenAgent, chosenModel.trim()) { err ->
                            creating = false
                            createError = err
                        }
                    }
                },
                kind = ButtonKind.Primary,
                enabled = !chosenNotInstalled,
                loading = creating,
            )
        },
    ) {
        Column(
            modifier = Modifier
                .weight(1f, fill = false)
                .verticalScroll(formScroll),
        ) {
            // Thư mục dự án (cwd)
            SectionHeader("Thư mục")
            PickerButton(
                label = chosenPath,
                onClick = { showFolderPicker = true },
                icon = Ic.FOLDER,
                mono = true,
                maxWidth = 480.dp,
            )

            if (projects.size > 1) {
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    projects.forEach { proj ->
                        ChoiceChip(
                            label = proj.name,
                            selected = proj.path == chosenPath,
                            onClick = { chosenPath = proj.path },
                        )
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            // Agent
            SectionHeader("Agent")
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                val list = agentDetails.ifEmpty { DaemonApi.defaultAgentDetails }
                list.forEach { agent ->
                    val vis = agentVisualFor(agent.id)
                    val ready = agent.installed && (agent.loggedIn || agent.authKind == "free")
                    ListRow(
                        title = agent.name,
                        onClick = if (agent.installed) {
                            {
                                chosenAgent = agent.id
                                chosenModel = agent.defaultModel
                            }
                        } else {
                            null
                        },
                        subtitle = if (ready && agent.authKind == "free") "Model miễn phí" else "",
                        dot = if (agent.installed) vis.tint else TextMuted,
                        selected = agent.id.equals(chosenAgent, ignoreCase = true),
                        trailing = {
                            when {
                                !agent.installed -> Badge("Chưa cài đặt")
                                !ready -> Badge("Chưa đăng nhập", color = StatusAmber)
                                agent.version.isNotEmpty() -> Text(
                                    text = "v${agent.version}",
                                    color = TextMuted,
                                    fontSize = TextSize.caption,
                                    fontFamily = MonoFont,
                                    maxLines = 1,
                                )
                                else -> {}
                            }
                        },
                    )
                }
            }

            if (chosenNotLoggedIn || chosenNotInstalled) {
                val agentName = loadedChosenAgent?.name?.ifEmpty { null } ?: agentVisualFor(chosenAgent).displayName
                Spacer(Modifier.height(8.dp))
                InlineNotice(
                    text = if (chosenNotInstalled) {
                        "$agentName chưa được cài đặt. Chọn agent khác để tạo phiên."
                    } else {
                        "$agentName chưa đăng nhập, tin nhắn đầu tiên sẽ báo lỗi. Đăng nhập trong Cài đặt › Agent."
                    },
                    kind = NoticeKind.Error,
                    action = if (chosenNotLoggedIn && onLoginAgent != null) {
                        {
                            AppButton(
                                label = "Đăng nhập",
                                onClick = { onLoginAgent(chosenAgent) },
                                kind = ButtonKind.Ghost,
                                compact = true,
                            )
                        }
                    } else {
                        null
                    },
                )
            }

            Spacer(Modifier.height(16.dp))

            // Model
            SectionHeader("Model")
            // Tên gọn qua modelDisplay; bí danh và ID đầy đủ cùng tên chỉ hiện một chip
            val modelEntries = remember(currentAgentDetail) {
                val detail = currentAgentDetail
                val opts = detail?.modelOptions.orEmpty().ifEmpty {
                    detail?.models.orEmpty().map { AgentModelOption(id = it, label = it) }
                }
                if (detail == null) emptyList() else buildModelPickerGroups(detail.id, opts).flatMap { it.entries }
            }
            if (modelEntries.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    modelEntries.forEach { entry ->
                        ChoiceChip(
                            label = entry.display.name,
                            selected = entry.matches(chosenModel),
                            onClick = { if (!entry.matches(chosenModel)) chosenModel = entry.option.id },
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
            }

            AppTextField(
                value = chosenModel,
                onValueChange = { chosenModel = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = "Mặc định của CLI, hoặc nhập tên model",
                mono = chosenModel.isNotEmpty(),
            )

            if (createError != null) {
                Spacer(Modifier.height(12.dp))
                InlineNotice(
                    text = "Không tạo được phiên mới: ${createError}",
                    kind = NoticeKind.Error,
                    onDismiss = { createError = null },
                )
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
