package vn.trungthanh.turboandroid

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicReference

data class ParsedDiffLine(
    val index: Int,
    val raw: String,
    val kind: String, // "meta" | "hunk" | "add" | "del" | "ctx"
    val oldLineNum: Int?,
    val newLineNum: Int?,
)

@Composable
fun GitScreen(
    daemonUrl: String,
    daemonToken: String,
    selectedProjectPath: String,
    projects: List<ProjectItem>,
    selectedAgentId: String,
    refreshTrigger: Int = 0,
    onSelectProjectPath: (String) -> Unit,
    onOpenFileInExplorer: (filePath: String) -> Unit,
    onOpenJob: (job: JobStatus, title: String) -> Unit,
    onOpenCommandPalette: () -> Unit = {},
    sidePanelCollapsed: Boolean = false,
    onToggleSidePanel: (() -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    val projectRoot = selectedProjectPath.trim().ifEmpty { "/home/thanh" }

    var discoveredRepos by remember { mutableStateOf<List<GitRepoItem>>(emptyList()) }
    var activeRepoPath by rememberSaveable(projectRoot) { mutableStateOf(projectRoot) }

    var subTab by rememberSaveable { mutableStateOf("changes") } // "changes" | "log" | "branches" | "prs"
    var prRefreshCounter by remember { mutableStateOf(0) }
    var gitStatus by remember {
        mutableStateOf(
            GitStatusResponse(
                branch = "main",
                upstream = "",
                ahead = 0,
                behind = 0,
                staged = emptyList(),
                unstaged = emptyList(),
                untracked = emptyList(),
                conflicts = emptyList(),
                isRepo = true,
            ),
        )
    }
    var loadingStatus by remember { mutableStateOf(false) }
    var busyGitAction by remember { mutableStateOf(false) }
    var generatingCommitMsg by remember { mutableStateOf(false) }

    var commitMessage by rememberSaveable { mutableStateOf("") }

    // Diff viewer state
    var selectedDiffTitle by rememberSaveable { mutableStateOf("") }
    var selectedDiffFilePath by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedDiffIsStaged by rememberSaveable { mutableStateOf(false) }
    var selectedCommitEntry by remember { mutableStateOf<GitCommitEntry?>(null) }
    var diffText by remember { mutableStateOf("") }
    var loadingDiff by remember { mutableStateOf(false) }

    // Log & Branches state
    var commitLog by remember { mutableStateOf<List<GitCommitEntry>>(emptyList()) }
    var loadingLog by remember { mutableStateOf(false) }
    var branchesResp by remember {
        mutableStateOf(GitBranchesResponse(current = "", branches = emptyList()))
    }
    var loadingBranches by remember { mutableStateOf(false) }

    // UI dialogs & notices
    var statusNotice by remember { mutableStateOf<String?>(null) }
    var errorNotice by remember { mutableStateOf<String?>(null) }
    var showSyncMenu by rememberSaveable { mutableStateOf(false) }
    var showCreateBranchDialog by rememberSaveable { mutableStateOf(false) }
    var showProjectSwitcher by rememberSaveable { mutableStateOf(false) }
    var showFolderPicker by rememberSaveable { mutableStateOf(false) }
    var confirmDiscardPaths by remember { mutableStateOf<List<String>?>(null) }
    var showLeftOnCompact by rememberSaveable { mutableStateOf(true) }

    val collapsedSections = remember { mutableStateMapOf<String, Boolean>() }

    fun loadFileDiff(filePath: String, staged: Boolean) {
        selectedCommitEntry = null
        selectedDiffFilePath = filePath
        selectedDiffIsStaged = staged
        selectedDiffTitle = "$filePath (${if (staged) "Đã stage" else "Thay đổi"})"
        loadingDiff = true
        showLeftOnCompact = false
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.fetchGitDiff(daemonUrl, daemonToken, repo = activeRepoPath, path = filePath, staged = staged)
            }
            loadingDiff = false
            res.onSuccess { text ->
                diffText = text
            }.onFailure { err ->
                diffText = ""
                errorNotice = "Không tải được diff cho $filePath: ${err.message}"
            }
        }
    }

    fun loadCommitDiff(commit: GitCommitEntry) {
        selectedDiffFilePath = null
        selectedCommitEntry = commit
        selectedDiffTitle = "${commit.shortHash} · ${commit.subject}"
        loadingDiff = true
        showLeftOnCompact = false
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.fetchGitShow(daemonUrl, daemonToken, repo = activeRepoPath, hash = commit.hash)
            }
            loadingDiff = false
            res.onSuccess { text ->
                diffText = text
            }.onFailure { err ->
                diffText = ""
                errorNotice = "Không tải được chi tiết commit ${commit.shortHash}: ${err.message}"
            }
        }
    }

    fun loadGitStatus(autoSelectFirstDiff: Boolean = false) {
        loadingStatus = true
        errorNotice = null
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.fetchGitStatus(daemonUrl, daemonToken, repo = activeRepoPath)
            }
            loadingStatus = false
            res.onSuccess { st ->
                gitStatus = st
                if (autoSelectFirstDiff && selectedDiffFilePath == null && selectedCommitEntry == null) {
                    val firstStaged = st.staged.firstOrNull()
                    val firstUnstaged = st.unstaged.firstOrNull() ?: st.conflicts.firstOrNull()
                    if (firstStaged != null) {
                        loadFileDiff(firstStaged.path, staged = true)
                    } else if (firstUnstaged != null) {
                        loadFileDiff(firstUnstaged.path, staged = false)
                    }
                }
            }.onFailure { err ->
                gitStatus = gitStatus.copy(isRepo = false)
                errorNotice = "Thư mục \"$activeRepoPath\" chưa phải kho Git hoặc lỗi: ${err.message}"
            }
        }
    }

    fun loadGitLog() {
        loadingLog = true
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.fetchGitLog(daemonUrl, daemonToken, repo = activeRepoPath, limit = 50)
            }
            loadingLog = false
            res.onSuccess { list ->
                commitLog = list
                if (selectedCommitEntry == null && subTab == "log" && list.isNotEmpty()) {
                    loadCommitDiff(list.first())
                }
            }.onFailure { err ->
                errorNotice = "Không tải được lịch sử commit: ${err.message}"
            }
        }
    }

    fun loadGitBranches() {
        loadingBranches = true
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.fetchGitBranches(daemonUrl, daemonToken, repo = activeRepoPath)
            }
            loadingBranches = false
            res.onSuccess { br ->
                branchesResp = br
            }.onFailure { err ->
                errorNotice = "Không tải được danh sách nhánh: ${err.message}"
            }
        }
    }

    fun refreshAllGitData() {
        loadGitStatus(autoSelectFirstDiff = true)
        if (subTab == "log") loadGitLog()
        if (subTab == "branches") loadGitBranches()
        if (subTab == "prs") prRefreshCounter++
    }

    // Tìm các kho Git dưới projectRoot (tối đa độ sâu 2) rồi nạp trạng thái
    LaunchedEffect(projectRoot, daemonUrl, daemonToken, refreshTrigger) {
        val reposRes = withContext(Dispatchers.IO) {
            DaemonApi.fetchGitRepos(daemonUrl, daemonToken, root = projectRoot)
        }
        val list = reposRes.getOrNull().orEmpty()
        discoveredRepos = list
        val bestRepo = when {
            list.any { it.path == projectRoot } -> projectRoot
            list.isNotEmpty() -> list.first().path
            else -> projectRoot
        }
        activeRepoPath = bestRepo
        selectedDiffFilePath = null
        selectedCommitEntry = null
        diffText = ""
        loadGitStatus(autoSelectFirstDiff = true)
        loadGitLog()
        loadGitBranches()
    }

    fun performStage(paths: List<String>) {
        if (paths.isEmpty() || busyGitAction) return
        busyGitAction = true
        errorNotice = null
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.gitStage(daemonUrl, daemonToken, repo = activeRepoPath, paths = paths)
            }
            busyGitAction = false
            res.onSuccess {
                statusNotice = "Đã stage ${paths.size} tệp"
                loadGitStatus()
                if (selectedDiffFilePath in paths) {
                    loadFileDiff(selectedDiffFilePath!!, staged = true)
                }
            }.onFailure { err ->
                errorNotice = "Stage thất bại: ${err.message}"
            }
        }
    }

    fun performUnstage(paths: List<String>) {
        if (paths.isEmpty() || busyGitAction) return
        busyGitAction = true
        errorNotice = null
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.gitUnstage(daemonUrl, daemonToken, repo = activeRepoPath, paths = paths)
            }
            busyGitAction = false
            res.onSuccess {
                statusNotice = "Đã bỏ stage ${paths.size} tệp"
                loadGitStatus()
                if (selectedDiffFilePath in paths) {
                    loadFileDiff(selectedDiffFilePath!!, staged = false)
                }
            }.onFailure { err ->
                errorNotice = "Unstage thất bại: ${err.message}"
            }
        }
    }

    fun performDiscardConfirmed(paths: List<String>) {
        confirmDiscardPaths = null
        if (paths.isEmpty() || busyGitAction) return
        busyGitAction = true
        errorNotice = null
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.gitDiscard(daemonUrl, daemonToken, repo = activeRepoPath, paths = paths)
            }
            busyGitAction = false
            res.onSuccess {
                statusNotice = "Đã hoàn tác thay đổi ${paths.size} tệp"
                if (selectedDiffFilePath in paths) {
                    selectedDiffFilePath = null
                    diffText = ""
                }
                loadGitStatus(autoSelectFirstDiff = true)
            }.onFailure { err ->
                errorNotice = "Hoàn tác thất bại: ${err.message}"
            }
        }
    }

    fun performCommit() {
        val msg = commitMessage.trim()
        if (msg.isEmpty() || busyGitAction) return
        busyGitAction = true
        errorNotice = null
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.gitCommit(daemonUrl, daemonToken, repo = activeRepoPath, message = msg)
            }
            busyGitAction = false
            res.onSuccess {
                commitMessage = ""
                statusNotice = "Đã commit thành công: ${msg.lines().first().take(48)}"
                selectedDiffFilePath = null
                diffText = ""
                loadGitStatus()
                loadGitLog()
            }.onFailure { err ->
                errorNotice = "Commit thất bại: ${err.message}"
            }
        }
    }

    fun performCheckout(branchName: String, createNew: Boolean = false) {
        val clean = branchName.trim()
        if (clean.isEmpty() || busyGitAction) return
        busyGitAction = true
        errorNotice = null
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.gitCheckout(daemonUrl, daemonToken, repo = activeRepoPath, branch = clean, create = createNew)
            }
            busyGitAction = false
            res.onSuccess {
                statusNotice = if (createNew) "Đã tạo và chuyển sang nhánh $clean" else "Đã chuyển sang nhánh $clean"
                loadGitStatus()
                loadGitBranches()
                loadGitLog()
            }.onFailure { err ->
                errorNotice = "Checkout nhánh \"$clean\" thất bại: ${err.message}"
            }
        }
    }

    fun runRemoteSync(action: String) {
        showSyncMenu = false
        if (busyGitAction) return
        busyGitAction = true
        errorNotice = null
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                when (action) {
                    "fetch" -> DaemonApi.gitFetch(daemonUrl, daemonToken, repo = activeRepoPath)
                    "pull" -> DaemonApi.gitPull(daemonUrl, daemonToken, repo = activeRepoPath)
                    else -> DaemonApi.gitPush(daemonUrl, daemonToken, repo = activeRepoPath)
                }
            }
            busyGitAction = false
            res.onSuccess { maybeJob ->
                val title = when (action) {
                    "fetch" -> "Git Fetch ($activeRepoPath)"
                    "pull" -> "Git Pull ($activeRepoPath)"
                    else -> "Git Push ($activeRepoPath)"
                }
                if (maybeJob != null) {
                    onOpenJob(maybeJob, title)
                } else {
                    statusNotice = "Đã hoàn tất git $action"
                    refreshAllGitData()
                }
            }.onFailure { err ->
                errorNotice = "Git $action thất bại: ${err.message}"
            }
        }
    }

    // "Viết message bằng agent": gửi staged diff cho agent mặc định trong một phiên ẩn rồi điền vào ô commit
    fun generateCommitMessageWithAgent() {
        if (generatingCommitMsg) return
        val targetFiles = gitStatus.staged.ifEmpty { gitStatus.unstaged }
        if (targetFiles.isEmpty()) {
            errorNotice = "Chưa có thay đổi nào để tạo nội dung commit"
            return
        }
        generatingCommitMsg = true
        errorNotice = null
        statusNotice = "Đang nhờ ${agentVisualFor(selectedAgentId).displayName} soạn commit message…"

        scope.launch {
            val isStaged = gitStatus.staged.isNotEmpty()
            val rawDiff = withContext(Dispatchers.IO) {
                DaemonApi.fetchGitDiff(daemonUrl, daemonToken, repo = activeRepoPath, path = "", staged = isStaged)
                    .getOrNull().orEmpty()
            }
            val fileListSummary = targetFiles.joinToString(", ") { "${it.status}:${it.path}" }
            val fallbackMsg = buildFallbackCommitMessage(targetFiles)

            val createdId = withContext(Dispatchers.IO) {
                DaemonApi.createSession(
                    baseUrl = daemonUrl,
                    token = daemonToken,
                    agent = selectedAgentId.ifEmpty { "claude" },
                    cwd = activeRepoPath,
                ).getOrNull()
            }

            if (createdId == null) {
                commitMessage = fallbackMsg
                generatingCommitMsg = false
                statusNotice = "Đã điền gợi ý commit từ danh sách tệp thay đổi"
                return@launch
            }

            val collectedReply = AtomicReference("")
            var finished = false
            val stream = SseSessionStream(
                baseUrl = daemonUrl,
                token = daemonToken,
                sessionId = createdId,
                initialAfterSeq = 0,
                onConnectionState = { _, _ -> },
                onEvent = { json ->
                    when (json.optString("type")) {
                        "assistant_text" -> {
                            val txt = json.optString("text", "")
                            val partial = json.optBoolean("partial", false)
                            if (partial) {
                                collectedReply.set(collectedReply.get() + txt)
                            } else if (txt.isNotEmpty()) {
                                collectedReply.set(txt)
                            }
                        }
                        "result", "error" -> {
                            finished = true
                        }
                        "status" -> {
                            val st = json.optString("state")
                            if (st == "idle" && collectedReply.get().isNotBlank()) {
                                finished = true
                            }
                        }
                    }
                },
            )
            stream.start()
            try {
                val truncatedDiff = rawDiff.take(6000)
                val prompt = "Viết duy nhất 1 dòng git commit message ngắn gọn (Conventional Commits tiếng Việt hoặc tiếng Anh, không giải thích, không đặt trong dấu ngoặc kép hay markdown) cho các thay đổi sau ($fileListSummary):\n$truncatedDiff"

                val sendRes = withContext(Dispatchers.IO) {
                    DaemonApi.sendMessage(daemonUrl, daemonToken, createdId, prompt)
                }

                if (sendRes.isSuccess) {
                    var waitedMs = 0L
                    while (!finished && waitedMs < 18_000L) {
                        delay(400L)
                        waitedMs += 400L
                    }
                }
            } finally {
                stream.stop()
                withContext(NonCancellable + Dispatchers.IO) {
                    DaemonApi.deleteSession(daemonUrl, daemonToken, createdId)
                }
            }

            val reply = collectedReply.get()
                .trim()
                .removePrefix("```")
                .removeSuffix("```")
                .trim()
                .lines()
                .firstOrNull { it.isNotBlank() }
                ?.trim('"', '\'', '`', ' ')
                .orEmpty()

            commitMessage = reply.ifEmpty { fallbackMsg }
            generatingCommitMsg = false
            statusNotice = "Đã tạo gợi ý commit message"
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBg),
    ) {
        val isWide = maxWidth >= 680.dp
        val effectiveShowLeft = if (isWide) !sidePanelCollapsed else (showLeftOnCompact && !sidePanelCollapsed)

        Column(Modifier.fillMaxSize()) {
            // Top bar Git
            GitTopBar(
                activeRepoPath = activeRepoPath,
                discoveredRepos = discoveredRepos,
                gitStatus = gitStatus,
                subTab = subTab,
                showLeftPane = effectiveShowLeft,
                busy = busyGitAction || loadingStatus,
                statusNotice = statusNotice,
                onToggleLeftPane = {
                    if (isWide && onToggleSidePanel != null) {
                        onToggleSidePanel()
                    } else if (!isWide) {
                        if (sidePanelCollapsed && onToggleSidePanel != null) {
                            onToggleSidePanel()
                            showLeftOnCompact = true
                        } else {
                            showLeftOnCompact = !showLeftOnCompact
                        }
                    } else {
                        showLeftOnCompact = !showLeftOnCompact
                    }
                },
                onClickProjectOrRepo = { showProjectSwitcher = true },
                onSelectRepoPath = { repoPath ->
                    activeRepoPath = repoPath
                    refreshAllGitData()
                },
                onSelectSubTab = { tab ->
                    subTab = tab
                    showLeftOnCompact = true
                    if (tab == "log" && commitLog.isEmpty()) loadGitLog()
                    if (tab == "branches" && branchesResp.branches.isEmpty()) loadGitBranches()
                },
                onOpenSyncMenu = { showSyncMenu = !showSyncMenu },
                onRefresh = { refreshAllGitData() },
                onOpenCommandPalette = onOpenCommandPalette,
            )
            HDivider()

            // Thanh đồng bộ Fetch / Pull / Push mở rộng khi bấm Đồng bộ
            if (showSyncMenu) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(ElevatedSurface)
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = buildString {
                            append("Nhánh: ${gitStatus.branch}")
                            if (gitStatus.upstream.isNotEmpty()) append(" → ${gitStatus.upstream}")
                            append(" (↑${gitStatus.ahead} ↓${gitStatus.behind})")
                        },
                        color = TextSecondary,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                        modifier = Modifier.weight(1f),
                    )
                    GitSyncActionChip("Fetch", Ic.REFRESH, TextPrimary) { runRemoteSync("fetch") }
                    GitSyncActionChip("Pull (↓${gitStatus.behind})", Ic.ARROW_DOWN, GeminiBlue) { runRemoteSync("pull") }
                    GitSyncActionChip("Push (↑${gitStatus.ahead})", Ic.ARROW_UP, ClaudeAmber) { runRemoteSync("push") }
                }
                HDivider()
            }

            if (errorNotice != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(DangerRed.copy(alpha = 0.14f))
                        .padding(horizontal = 16.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LineIcon(Ic.SHIELD_ALERT, DangerRed, size = 15.dp)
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

            if (subTab == "prs") {
                PullRequestsWorkspacePane(
                    daemonUrl = daemonUrl,
                    daemonToken = daemonToken,
                    projectRoot = projectRoot,
                    activeRepoPath = activeRepoPath,
                    currentBranch = gitStatus.branch,
                    commitLog = commitLog,
                    branches = branchesResp.branches,
                    isWide = isWide,
                    showLeftOnCompact = effectiveShowLeft,
                    refreshTrigger = refreshTrigger + prRefreshCounter,
                    onRequestShowDetailOnCompact = { showLeftOnCompact = false },
                    onRequestShowListOnCompact = { showLeftOnCompact = true },
                    onOpenJob = onOpenJob,
                    onCheckedOutBranch = {
                        loadGitStatus()
                        loadGitBranches()
                        loadGitLog()
                    },
                    onStatusNotice = { msg -> statusNotice = msg },
                    onErrorNotice = { err -> errorNotice = err },
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
            } else {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .animateContentSize(animationSpec = tween(180)),
                ) {
                    AnimatedVisibility(
                        visible = effectiveShowLeft,
                        enter = expandHorizontally(animationSpec = tween(180)) + fadeIn(animationSpec = tween(180)),
                        exit = shrinkHorizontally(animationSpec = tween(180)) + fadeOut(animationSpec = tween(180)),
                    ) {
                        Row(Modifier.fillMaxHeight()) {
                            Box(
                                modifier = if (isWide) {
                                    Modifier.width(320.dp).fillMaxHeight()
                                } else {
                                    Modifier.fillMaxSize()
                                },
                            ) {
                                when (subTab) {
                                    "log" -> GitLogListPane(
                                        commits = commitLog,
                                        loading = loadingLog,
                                        selectedHash = selectedCommitEntry?.hash,
                                        onSelectCommit = { commit -> loadCommitDiff(commit) },
                                    )
                                    "branches" -> GitBranchesPane(
                                        branchesResp = branchesResp,
                                        loading = loadingBranches,
                                        busy = busyGitAction,
                                        onCheckout = { br -> performCheckout(br.name, createNew = false) },
                                        onOpenCreateBranch = { showCreateBranchDialog = true },
                                    )
                                    else -> GitChangesLeftPane(
                                        gitStatus = gitStatus,
                                        commitMessage = commitMessage,
                                        onCommitMessageChange = { commitMessage = it },
                                        busy = busyGitAction,
                                        generatingCommitMsg = generatingCommitMsg,
                                        selectedFilePath = selectedDiffFilePath,
                                        selectedIsStaged = selectedDiffIsStaged,
                                        collapsedSections = collapsedSections,
                                        onCommit = { performCommit() },
                                        onGenerateCommitMessage = { generateCommitMessageWithAgent() },
                                        onSelectFile = { file, staged -> loadFileDiff(file.path, staged) },
                                        onStageFiles = { paths -> performStage(paths) },
                                        onUnstageFiles = { paths -> performUnstage(paths) },
                                        onRequestDiscardFiles = { paths -> confirmDiscardPaths = paths },
                                    )
                                }
                            }
                            if (isWide) {
                                VDivider()
                            }
                        }
                    }

                    if (isWide || !effectiveShowLeft) {
                        GitDiffViewerPane(
                            repoPath = activeRepoPath,
                            title = selectedDiffTitle,
                            selectedFilePath = selectedDiffFilePath,
                            selectedIsStaged = selectedDiffIsStaged,
                            selectedCommit = selectedCommitEntry,
                            diffText = diffText,
                            loading = loadingDiff,
                            onStageSingle = { path -> performStage(listOf(path)) },
                            onUnstageSingle = { path -> performUnstage(listOf(path)) },
                            onDiscardSingle = { path -> confirmDiscardPaths = listOf(path) },
                            onOpenInExplorer = { relPath ->
                                val full = if (relPath.startsWith("/")) relPath else "${activeRepoPath.trimEnd('/')}/$relPath"
                                onOpenFileInExplorer(full)
                            },
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                        )
                    }
                }
            }
        }
    }

    if (confirmDiscardPaths != null) {
        val paths = confirmDiscardPaths!!
        val label = if (paths.size == 1) "\"${paths.first()}\"" else "${paths.size} tệp đã chọn"
        ConfirmActionDialog(
            title = "Hoàn tác thay đổi trong Git?",
            message = "Các sửa đổi chưa commit trong $label sẽ bị xoá và quay về trạng thái HEAD gần nhất. Thao tác này không thể khôi phục.",
            confirmLabel = "Hoàn tác (Discard)",
            isDanger = true,
            onConfirm = { performDiscardConfirmed(paths) },
            onDismiss = { confirmDiscardPaths = null },
        )
    }

    if (showCreateBranchDialog) {
        TextPromptDialog(
            title = "Tạo và chuyển sang nhánh mới",
            subtitle = "Từ nhánh hiện tại: ${gitStatus.branch}",
            initialValue = "",
            placeholder = "feat/ten-nhanh-moi",
            confirmLabel = "Tạo nhánh",
            monospace = true,
            onConfirm = { newBr ->
                showCreateBranchDialog = false
                performCheckout(newBr, createNew = true)
            },
            onDismiss = { showCreateBranchDialog = false },
        )
    }

    if (showProjectSwitcher) {
        ProjectQuickSwitchDialog(
            currentProjectPath = projectRoot,
            projects = projects,
            onSelectProject = { path ->
                showProjectSwitcher = false
                onSelectProjectPath(path)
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
            title = "Chọn thư mục kho Git / Dự án",
            confirmLabel = "Mở thư mục",
            onSelectPath = { chosen ->
                showFolderPicker = false
                onSelectProjectPath(chosen)
            },
            onDismiss = { showFolderPicker = false },
        )
    }
}

@Composable
private fun GitTopBar(
    activeRepoPath: String,
    discoveredRepos: List<GitRepoItem>,
    gitStatus: GitStatusResponse,
    subTab: String,
    showLeftPane: Boolean,
    busy: Boolean,
    statusNotice: String?,
    onToggleLeftPane: () -> Unit,
    onClickProjectOrRepo: () -> Unit,
    onSelectRepoPath: (String) -> Unit,
    onSelectSubTab: (String) -> Unit,
    onOpenSyncMenu: () -> Unit,
    onRefresh: () -> Unit,
    onOpenCommandPalette: () -> Unit,
) {
    val repoName = activeRepoPath.trimEnd('/').substringAfterLast('/').ifEmpty { activeRepoPath }
    val totalChanges = gitStatus.staged.size + gitStatus.unstaged.size + gitStatus.untracked.size + gitStatus.conflicts.size

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp)
            .background(PanelBg)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HeaderSidebarToggleButton(
            isPanelVisible = showLeftPane,
            onToggle = onToggleLeftPane,
        )
        Spacer(Modifier.width(8.dp))

        // Repo / Project Picker Chip
        Row(
            modifier = Modifier
                .height(36.dp)
                .widthIn(max = 210.dp)
                .surfaceCard(radius = 10.dp, bg = CardSurface)
                .clickable(onClick = onClickProjectOrRepo)
                .padding(horizontal = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LineIcon(Ic.FOLDER, ClaudeAmber, size = 14.dp)
            Spacer(Modifier.width(6.dp))
            Text(
                text = repoName,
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

        if (discoveredRepos.size > 1) {
            Spacer(Modifier.width(6.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                discoveredRepos.forEach { r ->
                    val active = r.path == activeRepoPath
                    Box(
                        modifier = Modifier
                            .height(32.dp)
                            .surfaceCard(
                                radius = 8.dp,
                                bg = if (active) ClaudeAmber.copy(alpha = 0.16f) else CodeSurface,
                                borderColor = if (active) ClaudeAmber.copy(alpha = 0.5f) else Hairline,
                            )
                            .clickable { onSelectRepoPath(r.path) }
                            .padding(horizontal = 9.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = r.name,
                            color = if (active) ClaudeAmber else TextSecondary,
                            fontSize = 11.5.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }

        Spacer(Modifier.width(8.dp))

        // Branch + Ahead/Behind Chip
        Row(
            modifier = Modifier
                .height(36.dp)
                .surfaceCard(
                    radius = 10.dp,
                    bg = ClaudeAmber.copy(alpha = 0.14f),
                    borderColor = ClaudeAmber.copy(alpha = 0.45f),
                )
                .clickable { onSelectSubTab("branches") }
                .padding(horizontal = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LineIcon(Ic.GIT_BRANCH, ClaudeAmber, size = 14.dp)
            Spacer(Modifier.width(5.dp))
            Text(
                text = gitStatus.branch.ifEmpty { "HEAD" },
                color = TextPrimary,
                fontSize = 12.5.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
            if (gitStatus.ahead > 0 || gitStatus.behind > 0 || gitStatus.upstream.isNotEmpty()) {
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "↑${gitStatus.ahead} ↓${gitStatus.behind}",
                    color = ClaudeAmber,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
            }
        }

        Spacer(Modifier.width(10.dp))

        // 4 Sub-tabs: Thay đổi | Lịch sử | Nhánh | Pull request
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            val tabs = listOf(
                "changes" to "Thay đổi ($totalChanges)",
                "log" to "Lịch sử",
                "branches" to "Nhánh",
                "prs" to "Pull request",
            )
            tabs.forEach { (id, label) ->
                val selected = subTab == id
                Box(
                    modifier = Modifier
                        .height(36.dp)
                        .surfaceCard(
                            radius = 9.dp,
                            bg = if (selected) ElevatedSurface else CardSurface,
                            borderColor = if (selected) ClaudeAmber.copy(alpha = 0.5f) else Hairline,
                        )
                        .clickable { onSelectSubTab(id) }
                        .padding(horizontal = 11.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        color = if (selected) ClaudeAmber else TextSecondary,
                        fontSize = 12.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1,
                    )
                }
            }
        }

        Spacer(Modifier.weight(1f))

        if (statusNotice != null) {
            Text(
                text = statusNotice,
                color = StatusGreen,
                fontSize = 11.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 220.dp),
            )
            Spacer(Modifier.width(8.dp))
        }

        // Nút Đồng bộ (Fetch / Pull / Push)
        Row(
            modifier = Modifier
                .height(36.dp)
                .surfaceCard(radius = 9.dp, bg = CardSurface)
                .clickable(onClick = onOpenSyncMenu)
                .padding(horizontal = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (busy) {
                SpinningRing(color = ClaudeAmber, size = 13.dp, stroke = 1.8.dp)
            } else {
                LineIcon(Ic.REFRESH, ClaudeAmber, size = 14.dp)
            }
            Spacer(Modifier.width(6.dp))
            Text(
                text = "Đồng bộ ▾",
                color = TextPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }

        Spacer(Modifier.width(6.dp))
        Box(
            modifier = Modifier
                .size(36.dp)
                .surfaceCard(radius = 9.dp, bg = CardSurface)
                .clickable(onClick = onRefresh),
            contentAlignment = Alignment.Center,
        ) {
            LineIcon(Ic.REFRESH, TextSecondary, size = 15.dp)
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
}

@Composable
private fun GitSyncActionChip(
    label: String,
    icon: String,
    tint: Color,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .height(30.dp)
            .surfaceCard(
                radius = 8.dp,
                bg = tint.copy(alpha = 0.14f),
                borderColor = tint.copy(alpha = 0.45f),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LineIcon(icon, tint, size = 13.dp)
        Spacer(Modifier.width(5.dp))
        Text(
            text = label,
            color = tint,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Bold,
            style = TextStyle(fontFeatureSettings = "tnum"),
        )
    }
}

@Composable
private fun GitChangesLeftPane(
    gitStatus: GitStatusResponse,
    commitMessage: String,
    onCommitMessageChange: (String) -> Unit,
    busy: Boolean,
    generatingCommitMsg: Boolean,
    selectedFilePath: String?,
    selectedIsStaged: Boolean,
    collapsedSections: MutableMap<String, Boolean>,
    onCommit: () -> Unit,
    onGenerateCommitMessage: () -> Unit,
    onSelectFile: (GitFileChange, Boolean) -> Unit,
    onStageFiles: (List<String>) -> Unit,
    onUnstageFiles: (List<String>) -> Unit,
    onRequestDiscardFiles: (List<String>) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(PanelBg)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        // Ô nhập Commit Message + nút Viết bằng Agent + nút Commit
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 64.dp, max = 110.dp)
                .surfaceCard(
                    radius = 10.dp,
                    bg = CodeSurface,
                    borderColor = if (commitMessage.isNotEmpty()) ClaudeAmber.copy(alpha = 0.5f) else Hairline,
                )
                .padding(horizontal = 11.dp, vertical = 9.dp),
        ) {
            if (commitMessage.isEmpty()) {
                Text(
                    text = "Nhập nội dung commit (trên nhánh ${gitStatus.branch})…",
                    color = TextMuted,
                    fontSize = 12.5.sp,
                )
            }
            BasicTextField(
                value = commitMessage,
                onValueChange = onCommitMessageChange,
                textStyle = TextStyle(
                    color = TextPrimary,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                    fontFamily = FontFamily.Monospace,
                ),
                cursorBrush = SolidColor(ClaudeAmber),
                modifier = Modifier.fillMaxWidth(),
            )
        }

        Spacer(Modifier.height(7.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Nút "Viết message bằng agent"
            Row(
                modifier = Modifier
                    .height(34.dp)
                    .surfaceCard(radius = 9.dp, bg = CardSurface)
                    .clickable(enabled = !generatingCommitMsg) { onGenerateCommitMessage() }
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (generatingCommitMsg) {
                    SpinningRing(color = ClaudeAmber, size = 13.dp, stroke = 1.8.dp)
                } else {
                    LineIcon(Ic.SPARKLES, ClaudeAmber, size = 14.dp)
                }
                Spacer(Modifier.width(6.dp))
                Text(
                    text = if (generatingCommitMsg) "Đang viết…" else "Viết bằng Agent",
                    color = ClaudeAmber,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold,
                )
            }

            // Nút Commit
            val canCommit = commitMessage.trim().isNotEmpty() && gitStatus.staged.isNotEmpty() && !busy
            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(34.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(if (canCommit) ClaudeAmber else CardSurface)
                    .border(1.dp, if (canCommit) ClaudeAmber else Hairline, RoundedCornerShape(9.dp))
                    .clickable(enabled = canCommit) { onCommit() }
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                LineIcon(
                    d = Ic.CHECK,
                    color = if (canCommit) Color(0xFF0B0C0E) else TextMuted,
                    size = 14.dp,
                    stroke = 2.2.dp,
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    text = "Commit (${gitStatus.staged.size})",
                    color = if (canCommit) Color(0xFF0B0C0E) else TextMuted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
            }
        }

        Spacer(Modifier.height(10.dp))
        HDivider()
        Spacer(Modifier.height(6.dp))

        val allEmpty = gitStatus.conflicts.isEmpty() &&
            gitStatus.staged.isEmpty() &&
            gitStatus.unstaged.isEmpty() &&
            gitStatus.untracked.isEmpty()

        if (allEmpty) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    LineIcon(Ic.CHECK, StatusGreen, size = 24.dp, stroke = 2.2.dp)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "Cây làm việc sạch (Working tree clean)",
                        color = TextSecondary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "Không có tệp thay đổi nào chưa commit",
                        color = TextMuted,
                        fontSize = 11.5.sp,
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(bottom = 14.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                // 1. Xung đột (Conflicts)
                if (gitStatus.conflicts.isNotEmpty()) {
                    val secKey = "conflicts"
                    val collapsed = collapsedSections[secKey] == true
                    item(key = "header-conflicts") {
                        GitSectionHeader(
                            title = "XUNG ĐỘT (${gitStatus.conflicts.size})",
                            accentColor = DangerRed,
                            collapsed = collapsed,
                            onToggle = { collapsedSections[secKey] = !collapsed },
                            onStageAll = { onStageFiles(gitStatus.conflicts.map { it.path }) },
                            onUnstageAll = null,
                            onDiscardAll = { onRequestDiscardFiles(gitStatus.conflicts.map { it.path }) },
                        )
                    }
                    if (!collapsed) {
                        items(gitStatus.conflicts, key = { "conflict-${it.path}" }) { item ->
                            GitChangeFileRow(
                                item = item,
                                isSelected = selectedFilePath == item.path && !selectedIsStaged,
                                onClick = { onSelectFile(item, false) },
                                onStage = { onStageFiles(listOf(item.path)) },
                                onUnstage = null,
                                onDiscard = { onRequestDiscardFiles(listOf(item.path)) },
                            )
                        }
                    }
                }

                // 2. Đã stage (Staged)
                val stagedCollapsed = collapsedSections["staged"] == true
                item(key = "header-staged") {
                    GitSectionHeader(
                        title = "ĐÃ STAGE (${gitStatus.staged.size})",
                        accentColor = StatusGreen,
                        collapsed = stagedCollapsed,
                        onToggle = { collapsedSections["staged"] = !stagedCollapsed },
                        onStageAll = null,
                        onUnstageAll = if (gitStatus.staged.isNotEmpty()) {
                            { onUnstageFiles(gitStatus.staged.map { it.path }) }
                        } else {
                            null
                        },
                        onDiscardAll = null,
                    )
                }
                if (!stagedCollapsed) {
                    items(gitStatus.staged, key = { "staged-${it.path}" }) { item ->
                        GitChangeFileRow(
                            item = item,
                            isSelected = selectedFilePath == item.path && selectedIsStaged,
                            onClick = { onSelectFile(item, true) },
                            onStage = null,
                            onUnstage = { onUnstageFiles(listOf(item.path)) },
                            onDiscard = null,
                        )
                    }
                }

                // 3. Thay đổi (Unstaged)
                val unstagedCollapsed = collapsedSections["unstaged"] == true
                item(key = "header-unstaged") {
                    GitSectionHeader(
                        title = "THAY ĐỔI (${gitStatus.unstaged.size})",
                        accentColor = StatusAmber,
                        collapsed = unstagedCollapsed,
                        onToggle = { collapsedSections["unstaged"] = !unstagedCollapsed },
                        onStageAll = if (gitStatus.unstaged.isNotEmpty()) {
                            { onStageFiles(gitStatus.unstaged.map { it.path }) }
                        } else {
                            null
                        },
                        onUnstageAll = null,
                        onDiscardAll = if (gitStatus.unstaged.isNotEmpty()) {
                            { onRequestDiscardFiles(gitStatus.unstaged.map { it.path }) }
                        } else {
                            null
                        },
                    )
                }
                if (!unstagedCollapsed) {
                    items(gitStatus.unstaged, key = { "unstaged-${it.path}" }) { item ->
                        GitChangeFileRow(
                            item = item,
                            isSelected = selectedFilePath == item.path && !selectedIsStaged,
                            onClick = { onSelectFile(item, false) },
                            onStage = { onStageFiles(listOf(item.path)) },
                            onUnstage = null,
                            onDiscard = { onRequestDiscardFiles(listOf(item.path)) },
                        )
                    }
                }

                // 4. Chưa theo dõi (Untracked)
                val untrackedCollapsed = collapsedSections["untracked"] == true
                item(key = "header-untracked") {
                    GitSectionHeader(
                        title = "CHƯA THEO DÕI (${gitStatus.untracked.size})",
                        accentColor = GeminiBlue,
                        collapsed = untrackedCollapsed,
                        onToggle = { collapsedSections["untracked"] = !untrackedCollapsed },
                        onStageAll = if (gitStatus.untracked.isNotEmpty()) {
                            { onStageFiles(gitStatus.untracked.map { it.path }) }
                        } else {
                            null
                        },
                        onUnstageAll = null,
                        onDiscardAll = if (gitStatus.untracked.isNotEmpty()) {
                            { onRequestDiscardFiles(gitStatus.untracked.map { it.path }) }
                        } else {
                            null
                        },
                    )
                }
                if (!untrackedCollapsed) {
                    items(gitStatus.untracked, key = { "untracked-${it.path}" }) { item ->
                        GitChangeFileRow(
                            item = item,
                            isSelected = selectedFilePath == item.path && !selectedIsStaged,
                            onClick = { onSelectFile(item, false) },
                            onStage = { onStageFiles(listOf(item.path)) },
                            onUnstage = null,
                            onDiscard = { onRequestDiscardFiles(listOf(item.path)) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun GitSectionHeader(
    title: String,
    accentColor: Color,
    collapsed: Boolean,
    onToggle: () -> Unit,
    onStageAll: (() -> Unit)?,
    onUnstageAll: (() -> Unit)?,
    onDiscardAll: (() -> Unit)?,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp, bottom = 2.dp)
            .clip(RoundedCornerShape(7.dp))
            .clickable(onClick = onToggle)
            .padding(horizontal = 6.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LineIcon(
            d = if (collapsed) Ic.CHEVRON_RIGHT else Ic.CHEVRON_DOWN,
            color = TextMuted,
            size = 12.dp,
        )
        Spacer(Modifier.width(5.dp))
        Text(
            text = title,
            color = accentColor,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.5.sp,
            style = TextStyle(fontFeatureSettings = "tnum"),
            modifier = Modifier.weight(1f),
        )

        if (onDiscardAll != null) {
            GitInlineIconBtn(icon = Ic.UNDO, tint = DangerRed, onClick = onDiscardAll)
            Spacer(Modifier.width(4.dp))
        }
        if (onUnstageAll != null) {
            GitInlineIconBtn(icon = Ic.MINUS, tint = StatusAmber, onClick = onUnstageAll)
            Spacer(Modifier.width(4.dp))
        }
        if (onStageAll != null) {
            GitInlineIconBtn(icon = Ic.PLUS, tint = StatusGreen, onClick = onStageAll)
        }
    }
}

@Composable
private fun GitChangeFileRow(
    item: GitFileChange,
    isSelected: Boolean,
    onClick: () -> Unit,
    onStage: (() -> Unit)?,
    onUnstage: (() -> Unit)?,
    onDiscard: (() -> Unit)?,
) {
    val fileName = item.path.substringAfterLast('/')
    val dirPrefix = item.path.substringBeforeLast('/', "")
    val badge = gitBadgeVisualFor(item.status) ?: ("M" to StatusAmber)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(if (isSelected) ElevatedSurface else Color.Transparent)
            .border(
                1.dp,
                if (isSelected) ClaudeAmber.copy(alpha = 0.45f) else Color.Transparent,
                RoundedCornerShape(8.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(5.dp))
                .background(badge.second.copy(alpha = 0.16f))
                .padding(horizontal = 5.dp, vertical = 1.dp),
        ) {
            Text(
                text = badge.first,
                color = badge.second,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
            )
        }

        Spacer(Modifier.width(7.dp))

        Column(Modifier.weight(1f)) {
            Text(
                text = fileName,
                color = if (isSelected) TextPrimary else TextSecondary,
                fontSize = 12.5.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (dirPrefix.isNotEmpty()) {
                Text(
                    text = dirPrefix,
                    color = TextMuted,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (onDiscard != null) {
            Spacer(Modifier.width(4.dp))
            GitInlineIconBtn(icon = Ic.UNDO, tint = DangerRed, onClick = onDiscard)
        }
        if (onUnstage != null) {
            Spacer(Modifier.width(4.dp))
            GitInlineIconBtn(icon = Ic.MINUS, tint = StatusAmber, onClick = onUnstage)
        }
        if (onStage != null) {
            Spacer(Modifier.width(4.dp))
            GitInlineIconBtn(icon = Ic.PLUS, tint = StatusGreen, onClick = onStage)
        }
    }
}

@Composable
private fun GitInlineIconBtn(
    icon: String,
    tint: Color,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(24.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(CardSurface)
            .border(1.dp, Hairline, RoundedCornerShape(6.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        LineIcon(icon, tint, size = 13.dp, stroke = 2.1.dp)
    }
}

@Composable
private fun GitLogListPane(
    commits: List<GitCommitEntry>,
    loading: Boolean,
    selectedHash: String?,
    onSelectCommit: (GitCommitEntry) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(PanelBg)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text(
            text = "LỊCH SỬ COMMIT (${commits.size})",
            color = TextMuted,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.5.sp,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
        )
        Spacer(Modifier.height(6.dp))

        if (loading && commits.isEmpty()) {
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                SpinningRing(color = ClaudeAmber, size = 15.dp)
                Spacer(Modifier.width(8.dp))
                Text("Đang tải lịch sử Git…", color = TextSecondary, fontSize = 12.sp)
            }
        } else if (commits.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Chưa có commit nào trong kho", color = TextMuted, fontSize = 12.5.sp)
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(bottom = 12.dp),
            ) {
                items(commits, key = { it.hash }) { commit ->
                    val selected = commit.hash == selectedHash
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .surfaceCard(
                                radius = 10.dp,
                                bg = if (selected) ElevatedSurface else CardSurface,
                                borderColor = if (selected) ClaudeAmber.copy(alpha = 0.5f) else Hairline,
                            )
                            .clickable { onSelectCommit(commit) }
                            .padding(horizontal = 11.dp, vertical = 9.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(5.dp))
                                    .background(ClaudeAmber.copy(alpha = 0.16f))
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                            ) {
                                Text(
                                    text = commit.shortHash,
                                    color = ClaudeAmber,
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                            if (commit.refs.isNotEmpty()) {
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = commit.refs,
                                    color = StatusGreen,
                                    fontSize = 10.5.sp,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                            } else {
                                Spacer(Modifier.weight(1f))
                            }
                            Text(
                                text = formatRelativeAge(commit.date).ifEmpty { commit.date.take(10) },
                                color = TextMuted,
                                fontSize = 10.5.sp,
                                fontFamily = FontFamily.Monospace,
                            )
                        }
                        Spacer(Modifier.height(5.dp))
                        Text(
                            text = commit.subject,
                            color = TextPrimary,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (commit.author.isNotEmpty()) {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = commit.author,
                                color = TextMuted,
                                fontSize = 11.sp,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GitBranchesPane(
    branchesResp: GitBranchesResponse,
    loading: Boolean,
    busy: Boolean,
    onCheckout: (GitBranchItem) -> Unit,
    onOpenCreateBranch: () -> Unit,
) {
    val localBranches = remember(branchesResp.branches) { branchesResp.branches.filter { !it.isRemote } }
    val remoteBranches = remember(branchesResp.branches) { branchesResp.branches.filter { it.isRemote } }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(PanelBg)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(36.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(ClaudeAmber)
                .clickable(enabled = !busy, onClick = onOpenCreateBranch)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            LineIcon(Ic.PLUS, Color(0xFF0B0C0E), size = 14.dp, stroke = 2.2.dp)
            Spacer(Modifier.width(6.dp))
            Text(
                text = "+ Tạo nhánh mới",
                color = Color(0xFF0B0C0E),
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Bold,
            )
        }

        Spacer(Modifier.height(10.dp))

        if (loading && branchesResp.branches.isEmpty()) {
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                SpinningRing(color = ClaudeAmber, size = 15.dp)
                Spacer(Modifier.width(8.dp))
                Text("Đang tải danh sách nhánh…", color = TextSecondary, fontSize = 12.sp)
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(5.dp),
                contentPadding = PaddingValues(bottom = 12.dp),
            ) {
                item(key = "local-branches-header") {
                    Text(
                        text = "NHÁNH CỤC BỘ (${localBranches.size})",
                        color = ClaudeAmber,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.5.sp,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 3.dp),
                    )
                }

                items(localBranches, key = { "local-${it.name}" }) { br ->
                    GitBranchRow(branch = br, busy = busy, onCheckout = { onCheckout(br) })
                }

                if (remoteBranches.isNotEmpty()) {
                    item(key = "remote-branches-header") {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "NHÁNH TỪ XA (${remoteBranches.size})",
                            color = TextMuted,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.5.sp,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 3.dp),
                        )
                    }
                    items(remoteBranches, key = { "remote-${it.name}" }) { br ->
                        GitBranchRow(branch = br, busy = busy, onCheckout = { onCheckout(br) })
                    }
                }
            }
        }
    }
}

@Composable
private fun GitBranchRow(
    branch: GitBranchItem,
    busy: Boolean,
    onCheckout: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .surfaceCard(
                radius = 10.dp,
                bg = if (branch.current) ClaudeAmber.copy(alpha = 0.14f) else CardSurface,
                borderColor = if (branch.current) ClaudeAmber.copy(alpha = 0.5f) else Hairline,
            )
            .clickable(enabled = !branch.current && !busy, onClick = onCheckout)
            .padding(horizontal = 11.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LineIcon(
            d = Ic.GIT_BRANCH,
            color = if (branch.current) ClaudeAmber else TextSecondary,
            size = 15.dp,
        )
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = branch.name,
                color = TextPrimary,
                fontSize = 13.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = if (branch.current) FontWeight.Bold else FontWeight.Medium,
            )
            if (branch.upstream.isNotEmpty() || branch.lastCommit.isNotEmpty()) {
                Text(
                    text = listOfNotNull(
                        branch.upstream.takeIf { it.isNotEmpty() },
                        branch.lastCommit.takeIf { it.isNotEmpty() },
                    ).joinToString(" · "),
                    color = TextMuted,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (branch.current) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(StatusGreen.copy(alpha = 0.16f))
                    .padding(horizontal = 7.dp, vertical = 2.dp),
            ) {
                Text(
                    text = "Hiện tại",
                    color = StatusGreen,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        } else {
            Text(
                text = "Chuyển",
                color = ClaudeAmber,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
private fun GitDiffViewerPane(
    repoPath: String,
    title: String,
    selectedFilePath: String?,
    selectedIsStaged: Boolean,
    selectedCommit: GitCommitEntry?,
    diffText: String,
    loading: Boolean,
    onStageSingle: (String) -> Unit,
    onUnstageSingle: (String) -> Unit,
    onDiscardSingle: (String) -> Unit,
    onOpenInExplorer: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val parsedLines = remember(diffText) { parseUnifiedDiff(diffText) }
    val addedCount = remember(parsedLines) { parsedLines.count { it.kind == "add" } }
    val removedCount = remember(parsedLines) { parsedLines.count { it.kind == "del" } }

    Column(modifier = modifier.background(ObsidianBg)) {
        if (selectedFilePath == null && selectedCommit == null) {
            Box(
                modifier = Modifier.fillMaxSize().padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    modifier = Modifier
                        .widthIn(max = 440.dp)
                        .surfaceCard(bg = CardSurface)
                        .padding(22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    IconTile(Ic.GIT_BRANCH, ClaudeAmber, boxSize = 44.dp, radius = 12.dp, iconSize = 22.dp)
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "Chọn một tệp thay đổi hoặc một commit để xem Diff",
                        color = TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "Trình xem Unified Diff hiển thị dòng thêm (+) màu xanh, dòng xoá (−) màu đỏ, đánh số dòng cũ/mới và hỗ trợ cuộn ngang cho dòng dài.",
                        color = TextSecondary,
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp,
                    )
                }
            }
            return
        }

        // Header Diff Viewer
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(CardSurface)
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = title,
                    color = TextPrimary,
                    fontSize = 13.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (selectedCommit != null) {
                    Text(
                        text = "${selectedCommit.author} · ${selectedCommit.date} · ${selectedCommit.hash.take(12)}",
                        color = TextMuted,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                    )
                }
            }

            Spacer(Modifier.width(8.dp))

            // Thống kê +X / -Y
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(CodeSurface)
                    .padding(horizontal = 8.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "+$addedCount",
                    color = StatusGreen,
                    fontSize = 11.5.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "-$removedCount",
                    color = DangerRed,
                    fontSize = 11.5.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
            }

            if (selectedFilePath != null) {
                Spacer(Modifier.width(8.dp))
                if (selectedIsStaged) {
                    GitDiffHeaderButton("Bỏ stage", Ic.MINUS, StatusAmber) {
                        onUnstageSingle(selectedFilePath)
                    }
                } else {
                    GitDiffHeaderButton("Stage", Ic.PLUS, StatusGreen) {
                        onStageSingle(selectedFilePath)
                    }
                    Spacer(Modifier.width(6.dp))
                    GitDiffHeaderButton("Hoàn tác", Ic.UNDO, DangerRed) {
                        onDiscardSingle(selectedFilePath)
                    }
                }
                Spacer(Modifier.width(6.dp))
                GitDiffHeaderButton("Mở tệp", Ic.FILE, ClaudeAmber) {
                    onOpenInExplorer(selectedFilePath)
                }
            }
        }
        HDivider()

        if (loading) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SpinningRing(color = ClaudeAmber, size = 18.dp)
                    Spacer(Modifier.width(10.dp))
                    Text("Đang tải unified diff…", color = TextSecondary, fontSize = 13.sp)
                }
            }
        } else if (parsedLines.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = "Không có khác biệt văn bản (tệp mới trống, tệp nhị phân hoặc chưa sửa nội dung)",
                    color = TextMuted,
                    fontSize = 13.sp,
                )
            }
        } else {
            val hScroll = rememberScrollState()
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .background(CodeSurface),
                contentPadding = PaddingValues(vertical = 8.dp),
            ) {
                itemsIndexed(parsedLines, key = { idx, _ -> idx }) { _, dLine ->
                    val rowBg = when (dLine.kind) {
                        "add" -> StatusGreen.copy(alpha = 0.14f)
                        "del" -> DangerRed.copy(alpha = 0.14f)
                        "hunk" -> GeminiBlue.copy(alpha = 0.14f)
                        "meta" -> PanelBg
                        else -> Color.Transparent
                    }
                    val textColor = when (dLine.kind) {
                        "add" -> StatusGreen
                        "del" -> DangerRed
                        "hunk" -> GeminiBlue
                        "meta" -> TextMuted
                        else -> TextPrimary
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(rowBg)
                            .padding(vertical = 1.5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // Cột số dòng Cũ & Mới
                        Text(
                            text = dLine.oldLineNum?.toString().orEmpty().padStart(4, ' '),
                            color = TextMuted,
                            fontSize = 11.5.sp,
                            fontFamily = FontFamily.Monospace,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                            modifier = Modifier.width(38.dp).padding(end = 4.dp),
                        )
                        Text(
                            text = dLine.newLineNum?.toString().orEmpty().padStart(4, ' '),
                            color = TextMuted,
                            fontSize = 11.5.sp,
                            fontFamily = FontFamily.Monospace,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                            modifier = Modifier.width(38.dp).padding(end = 6.dp),
                        )
                        Box(
                            modifier = Modifier
                                .width(1.dp)
                                .height(18.dp)
                                .background(Hairline),
                        )
                        Text(
                            text = dLine.raw,
                            color = textColor,
                            fontSize = 12.5.sp,
                            lineHeight = 18.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = if (dLine.kind == "hunk") FontWeight.Bold else FontWeight.Normal,
                            modifier = Modifier
                                .weight(1f)
                                .horizontalScroll(hScroll)
                                .padding(horizontal = 10.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun GitDiffHeaderButton(
    label: String,
    icon: String,
    tint: Color,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .height(28.dp)
            .surfaceCard(
                radius = 7.dp,
                bg = tint.copy(alpha = 0.14f),
                borderColor = tint.copy(alpha = 0.4f),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LineIcon(icon, tint, size = 12.dp)
        Spacer(Modifier.width(4.dp))
        Text(
            text = label,
            color = tint,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

private val HunkHeaderRegex = Regex("""^@@\s+-(\d+)(?:,\d+)?\s+\+(\d+)(?:,\d+)?\s+@@""")

fun parseUnifiedDiff(rawDiff: String): List<ParsedDiffLine> {
    if (rawDiff.isBlank()) return emptyList()
    val lines = rawDiff.lines()
    val result = ArrayList<ParsedDiffLine>(lines.size)
    var oldLine = 0
    var newLine = 0
    var inHunk = false

    lines.forEachIndexed { idx, line ->
        when {
            line.startsWith("@@") -> {
                val m = HunkHeaderRegex.find(line)
                if (m != null) {
                    oldLine = m.groupValues[1].toIntOrNull() ?: 1
                    newLine = m.groupValues[2].toIntOrNull() ?: 1
                    inHunk = true
                }
                result.add(ParsedDiffLine(idx, line, "hunk", null, null))
            }
            line.startsWith("diff --git") ||
                line.startsWith("index ") ||
                line.startsWith("--- ") ||
                line.startsWith("+++ ") ||
                line.startsWith("new file") ||
                line.startsWith("deleted file") -> {
                result.add(ParsedDiffLine(idx, line, "meta", null, null))
            }
            inHunk && line.startsWith("+") -> {
                result.add(ParsedDiffLine(idx, line, "add", null, newLine))
                newLine++
            }
            inHunk && line.startsWith("-") -> {
                result.add(ParsedDiffLine(idx, line, "del", oldLine, null))
                oldLine++
            }
            inHunk -> {
                result.add(ParsedDiffLine(idx, line, "ctx", oldLine, newLine))
                oldLine++
                newLine++
            }
            else -> {
                result.add(ParsedDiffLine(idx, line, "meta", null, null))
            }
        }
    }
    return result
}

private fun buildFallbackCommitMessage(changes: List<GitFileChange>): String {
    if (changes.isEmpty()) return "chore: cập nhật dự án"
    val first = changes.first()
    val actionPrefix = when {
        changes.all { it.status.contains("A") || it.status.contains("U") } -> "feat"
        changes.all { it.status.contains("D") } -> "chore"
        else -> "update"
    }
    val names = changes.take(3).map { it.path.substringAfterLast('/') }.joinToString(", ")
    val extra = if (changes.size > 3) " (+${changes.size - 3} tệp)" else ""
    return "$actionPrefix: cập nhật $names$extra"
}
