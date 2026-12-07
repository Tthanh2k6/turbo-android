package vn.trungthanh.turboandroid

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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

/** Nháp commit dài hơn mức này chỉ ghi phần đầu vào Bundle; bản đủ giữ trong bộ nhớ tiến trình. */
private const val COMMIT_MESSAGE_SAVE_LIMIT = 8_000

/**
 * Nháp commit vượt `COMMIT_MESSAGE_SAVE_LIMIT`: bản đủ sống qua đổi màn và xoay máy (không sống
 * qua khi hệ thống giết tiến trình; lúc đó còn phần đầu đã ghi). Khoá là thư mục dự án.
 */
private object GitCommitDraftOverflow {
    val byProject = HashMap<String, String>()
}

private fun commitMessageSaver(projectKey: String): Saver<MutableState<String>, String> = Saver(
    save = { state ->
        val text = state.value
        if (text.length > COMMIT_MESSAGE_SAVE_LIMIT) {
            GitCommitDraftOverflow.byProject[projectKey] = text
            text.take(COMMIT_MESSAGE_SAVE_LIMIT)
        } else {
            GitCommitDraftOverflow.byProject.remove(projectKey)
            text
        }
    },
    restore = { saved ->
        val full = GitCommitDraftOverflow.byProject.remove(projectKey)?.takeIf { it.startsWith(saved) }
        mutableStateOf(full ?: saved)
    },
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
    // null = chưa đọc được trạng thái (đang tải hoặc lỗi); không bao giờ hiện dữ liệu giả
    var gitStatus by remember { mutableStateOf<GitStatusResponse?>(null) }
    var statusFailed by remember { mutableStateOf(false) }
    var loadingStatus by remember { mutableStateOf(false) }
    var busyGitAction by remember { mutableStateOf(false) }
    var generatingCommitMsg by remember { mutableStateOf(false) }

    // Nháp commit: rememberSaveable + SaveableStateHolder của MainActivity giữ chữ khi đổi màn.
    // Bundle chỉ nhận tối đa COMMIT_MESSAGE_SAVE_LIMIT ký tự, phần dài hơn giữ trong bộ nhớ.
    var commitMessage by rememberSaveable(saver = commitMessageSaver(projectRoot)) { mutableStateOf("") }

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
    var logError by remember { mutableStateOf<String?>(null) }
    var branchesResp by remember {
        mutableStateOf(GitBranchesResponse(current = "", branches = emptyList()))
    }
    var loadingBranches by remember { mutableStateOf(false) }
    var branchesError by remember { mutableStateOf<String?>(null) }

    // UI dialogs & notices
    val statusNoticeState = remember { TimedNotice() }
    var statusNotice by statusNoticeState
    var errorNotice by remember { mutableStateOf<String?>(null) }
    // Việc làm lại được của lỗi đang hiện (null: không có nút "Thử lại")
    var errorRetry by remember { mutableStateOf<(() -> Unit)?>(null) }
    var showSyncMenu by rememberSaveable { mutableStateOf(false) }
    var showCreateBranchDialog by rememberSaveable { mutableStateOf(false) }
    var showProjectSwitcher by rememberSaveable { mutableStateOf(false) }
    var showFolderPicker by rememberSaveable { mutableStateOf(false) }
    var confirmDiscardPaths by remember { mutableStateOf<List<String>?>(null) }
    var showLeftOnCompact by rememberSaveable { mutableStateOf(true) }

    val collapsedSections = remember { mutableStateMapOf<String, Boolean>() }

    // Thông báo thành công tự tắt sau 4s để không đọng lại thành tin cũ (khoá theo lần gán, không theo chữ)
    LaunchedEffect(statusNoticeState.nonce) {
        if (statusNotice != null) {
            delay(4_000L)
            statusNotice = null
        }
    }

    fun showError(message: String, retry: (() -> Unit)? = null) {
        errorNotice = message
        errorRetry = retry
    }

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
                showError("Không tải được diff cho $filePath: ${err.message}") { loadFileDiff(filePath, staged) }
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
                showError("Không tải được chi tiết commit ${commit.shortHash}: ${err.message}") { loadCommitDiff(commit) }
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
                statusFailed = false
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
                // Giữ dữ liệu cũ nếu đã có (lỗi tạm thời); chưa có thì khung trái hiện lỗi + Thử lại
                statusFailed = true
                showError("Thư mục \"$activeRepoPath\" chưa phải kho Git hoặc lỗi: ${err.message}") { loadGitStatus(autoSelectFirstDiff) }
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
                logError = null
                if (selectedCommitEntry == null && subTab == "log" && list.isNotEmpty()) {
                    loadCommitDiff(list.first())
                }
            }.onFailure { err ->
                // Lỗi hiện ngay trong khung Lịch sử (kèm Thử lại), không lẫn với "chưa có commit"
                logError = err.message ?: "lỗi không rõ"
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
                branchesError = null
            }.onFailure { err ->
                branchesError = err.message ?: "lỗi không rõ"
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
        if (bestRepo != activeRepoPath) {
            // Kho khác: bỏ trạng thái của kho cũ, hiện "đang tải" thay vì số liệu không còn đúng
            gitStatus = null
            statusFailed = false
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
                showError("Stage thất bại: ${err.message}") { performStage(paths) }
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
                showError("Bỏ stage thất bại: ${err.message}") { performUnstage(paths) }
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
                statusNotice = "Đã bỏ thay đổi ${paths.size} tệp"
                if (selectedDiffFilePath in paths) {
                    selectedDiffFilePath = null
                    diffText = ""
                }
                loadGitStatus(autoSelectFirstDiff = true)
            }.onFailure { err ->
                showError("Bỏ thay đổi thất bại: ${err.message}")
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
                statusNotice = "Đã commit: ${msg.lines().first().take(48)}"
                selectedDiffFilePath = null
                diffText = ""
                loadGitStatus()
                loadGitLog()
            }.onFailure { err ->
                showError("Commit thất bại: ${err.message}") { performCommit() }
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
                showError("Checkout nhánh \"$clean\" thất bại: ${err.message}") { performCheckout(clean, createNew) }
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
                showError("Git $action thất bại: ${err.message}") { runRemoteSync(action) }
            }
        }
    }

    // "Viết message bằng agent": gửi staged diff cho agent mặc định trong một phiên ẩn rồi điền vào ô commit
    fun generateCommitMessageWithAgent() {
        if (generatingCommitMsg) return
        val st = gitStatus ?: return
        val targetFiles = st.staged.ifEmpty { st.unstaged }
        if (targetFiles.isEmpty()) {
            showError("Chưa có thay đổi nào để tạo nội dung commit")
            return
        }
        generatingCommitMsg = true
        errorNotice = null
        statusNotice = null
        // Nội dung lúc bắt đầu: nếu người dùng gõ thêm trong lúc chờ thì không ghi đè
        val draftAtStart = commitMessage

        fun applySuggestion(text: String, notice: String) {
            generatingCommitMsg = false
            if (commitMessage != draftAtStart) {
                statusNotice = "Giữ nội dung bạn đã gõ, không điền gợi ý"
            } else {
                commitMessage = text
                statusNotice = notice
            }
        }

        scope.launch {
            val isStaged = st.staged.isNotEmpty()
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
                applySuggestion(fallbackMsg, "Không mở được phiên agent, đã điền gợi ý từ danh sách tệp")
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

            if (reply.isEmpty()) {
                applySuggestion(fallbackMsg, "Agent không trả lời, đã điền gợi ý từ danh sách tệp")
            } else {
                applySuggestion(reply, "Đã điền nội dung commit do agent viết")
            }
        }
    }

    fun selectSubTab(tab: String) {
        subTab = tab
        showLeftOnCompact = true
        if (tab == "log" && commitLog.isEmpty()) loadGitLog()
        if (tab == "branches" && branchesResp.branches.isEmpty()) loadGitBranches()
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
                projectRoot = projectRoot,
                activeRepoPath = activeRepoPath,
                discoveredRepos = discoveredRepos,
                gitStatus = gitStatus,
                busy = busyGitAction || loadingStatus,
                syncBarOpen = showSyncMenu,
                localBranches = branchesResp.branches.filter { !it.isRemote },
                onCheckoutBranch = { name -> performCheckout(name, createNew = false) },
                leftPaneVisible = effectiveShowLeft,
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
                    if (repoPath != activeRepoPath) {
                        gitStatus = null
                        statusFailed = false
                    }
                    activeRepoPath = repoPath
                    refreshAllGitData()
                },
                onOpenBranchesTab = { selectSubTab("branches") },
                onOpenSyncMenu = { showSyncMenu = !showSyncMenu },
                onRefresh = { refreshAllGitData() },
                onOpenCommandPalette = onOpenCommandPalette,
            )
            HDivider()

            // Thanh đồng bộ Fetch / Pull / Push mở rộng khi bấm Đồng bộ
            if (showSyncMenu) {
                GitSyncBar(gitStatus = gitStatus, onSync = { action -> runRemoteSync(action) })
                HDivider()
            }

            // 4 tab ở hàng riêng: không bị cuộn khuất khi có nhiều kho hoặc màn dọc
            GitTabRow(
                subTab = subTab,
                totalChanges = gitStatus?.let {
                    it.staged.size + it.unstaged.size + it.untracked.size + it.conflicts.size
                },
                statusNotice = statusNotice,
                onSelectSubTab = { tab -> selectSubTab(tab) },
            )
            HDivider()

            if (errorNotice != null) {
                InlineNotice(
                    text = errorNotice.orEmpty(),
                    kind = NoticeKind.Error,
                    onDismiss = { errorNotice = null },
                    onRetry = errorRetry?.let { retry ->
                        {
                            errorNotice = null
                            retry()
                        }
                    },
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }

            if (subTab == "prs") {
                PullRequestsWorkspacePane(
                    daemonUrl = daemonUrl,
                    daemonToken = daemonToken,
                    projectRoot = projectRoot,
                    activeRepoPath = activeRepoPath,
                    currentBranch = gitStatus?.branch.orEmpty(),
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
                    onErrorNotice = { err -> showError(err) },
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
                                        error = logError,
                                        onRetry = { loadGitLog() },
                                        selectedHash = selectedCommitEntry?.hash,
                                        onSelectCommit = { commit -> loadCommitDiff(commit) },
                                    )
                                    "branches" -> GitBranchesPane(
                                        branchesResp = branchesResp,
                                        loading = loadingBranches,
                                        error = branchesError,
                                        onRetry = { loadGitBranches() },
                                        busy = busyGitAction,
                                        onCheckout = { br -> performCheckout(br.name, createNew = false) },
                                        onOpenCreateBranch = { showCreateBranchDialog = true },
                                    )
                                    else -> GitChangesLeftPane(
                                        gitStatus = gitStatus,
                                        statusFailed = statusFailed,
                                        onRetryStatus = { loadGitStatus(autoSelectFirstDiff = true) },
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
                            selectedFilePath = selectedDiffFilePath,
                            selectedIsStaged = selectedDiffIsStaged,
                            selectedIsUntracked = gitStatus?.untracked?.any { it.path == selectedDiffFilePath } == true,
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
        val untrackedSet = gitStatus?.untracked?.map { it.path }?.toSet().orEmpty()
        DiscardChangesDialog(
            paths = paths,
            untrackedCount = paths.count { it in untrackedSet },
            onConfirm = { performDiscardConfirmed(paths) },
            onDismiss = { confirmDiscardPaths = null },
        )
    }

    if (showCreateBranchDialog) {
        TextPromptDialog(
            title = "Tạo nhánh",
            subtitle = gitStatus?.branch?.takeIf { it.isNotEmpty() }
                ?.let { "Tách từ nhánh $it và chuyển sang nhánh mới." }
                ?: "Tách từ HEAD hiện tại và chuyển sang nhánh mới.",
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
            title = "Chọn thư mục dự án",
            confirmLabel = "Mở thư mục",
            onSelectPath = { chosen ->
                showFolderPicker = false
                onSelectProjectPath(chosen)
            },
            onDismiss = { showFolderPicker = false },
        )
    }
}

// Mũi tên lên/xuống (đồng bộ hai chiều): khác hình với nút làm mới
private const val IC_SYNC = "M7 20V4M3 8l4-4 4 4M17 4v16M13 16l4 4 4-4"

@Composable
private fun GitTopBar(
    projectRoot: String,
    activeRepoPath: String,
    discoveredRepos: List<GitRepoItem>,
    gitStatus: GitStatusResponse?,
    busy: Boolean,
    syncBarOpen: Boolean,
    localBranches: List<GitBranchItem>,
    onCheckoutBranch: (String) -> Unit,
    leftPaneVisible: Boolean,
    onToggleLeftPane: () -> Unit,
    onClickProjectOrRepo: () -> Unit,
    onSelectRepoPath: (String) -> Unit,
    onOpenBranchesTab: () -> Unit,
    onOpenSyncMenu: () -> Unit,
    onRefresh: () -> Unit,
    onOpenCommandPalette: () -> Unit,
) {
    val repoName = activeRepoPath.trimEnd('/').substringAfterLast('/').ifEmpty { activeRepoPath }
    val projectName = projectRoot.trimEnd('/').substringAfterLast('/').ifEmpty { projectRoot }
    val hasSeveralRepos = discoveredRepos.size > 1
    var branchMenuOpen by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp)
            .background(ObsidianBg)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIconButton(
            Ic.SIDEBAR,
            onClick = onToggleLeftPane,
            tint = if (leftPaneVisible) TextPrimary else TextSecondary,
            contentDescription = if (leftPaneVisible) "Ẩn danh sách" else "Hiện danh sách",
        )
        Spacer(Modifier.width(4.dp))

        // Nhiều kho con thì nút chọn mang tên dự án, kho đang xem nằm ở dải chip bên cạnh
        PickerButton(
            label = if (hasSeveralRepos) projectName else repoName,
            onClick = onClickProjectOrRepo,
            icon = Ic.FOLDER,
            maxWidth = 210.dp,
        )

        // Kho con và nhánh cuộn chung một dải để các nút bên phải luôn còn chỗ
        Row(
            modifier = Modifier
                .weight(1f)
                .horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (hasSeveralRepos) {
                Spacer(Modifier.width(8.dp))
                discoveredRepos.forEach { r ->
                    ChoiceChip(
                        label = r.name,
                        selected = r.path == activeRepoPath,
                        onClick = { onSelectRepoPath(r.path) },
                        mono = true,
                    )
                }
            }

            Spacer(Modifier.width(8.dp))
            // Nút nhánh mở menu chọn nhánh cục bộ (đúng như mũi tên của nó hứa)
            Box {
                PickerButton(
                    label = gitStatus?.branch?.ifEmpty { "HEAD" } ?: "…",
                    onClick = { branchMenuOpen = true },
                    icon = Ic.GIT_BRANCH,
                    mono = true,
                    maxWidth = 220.dp,
                    enabled = gitStatus != null,
                )
                AppMenu(expanded = branchMenuOpen, onDismiss = { branchMenuOpen = false }) {
                    val current = gitStatus?.branch.orEmpty()
                    localBranches.take(12).forEach { br ->
                        val isCurrent = br.current || br.name == current
                        MenuRow(
                            label = br.name,
                            onClick = {
                                branchMenuOpen = false
                                if (!isCurrent && !busy) onCheckoutBranch(br.name)
                            },
                            icon = if (isCurrent) Ic.CHECK else Ic.GIT_BRANCH,
                            hint = if (isCurrent) "hiện tại" else "",
                        )
                    }
                    if (localBranches.isNotEmpty()) HDivider(Modifier.padding(vertical = 4.dp))
                    MenuRow(
                        label = "Tất cả nhánh…",
                        onClick = {
                            branchMenuOpen = false
                            onOpenBranchesTab()
                        },
                        icon = Ic.CHEVRON_RIGHT,
                    )
                }
            }
            if (gitStatus != null && (gitStatus.ahead > 0 || gitStatus.behind > 0 || gitStatus.upstream.isNotEmpty())) {
                Spacer(Modifier.width(2.dp))
                Text(
                    text = "↑${gitStatus.ahead} ↓${gitStatus.behind}",
                    color = TextMuted,
                    fontSize = TextSize.caption,
                    fontFamily = MonoFont,
                    maxLines = 1,
                    softWrap = false,
                )
            }
            Spacer(Modifier.width(8.dp))
        }

        if (busy) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(Radius.md))
                    .clickable(onClick = onRefresh),
                contentAlignment = Alignment.Center,
            ) {
                SpinningRing(color = TextMuted, size = 16.dp, stroke = 1.8.dp)
            }
        } else {
            AppIconButton(Ic.REFRESH, onClick = onRefresh, contentDescription = "Tải lại")
        }
        AppIconButton(Ic.SEARCH, onClick = onOpenCommandPalette, contentDescription = "Tìm lệnh")
        Spacer(Modifier.width(4.dp))

        // Đồng bộ mở/đóng dải Fetch / Pull / Push: nền xám khi dải đang mở
        AppButton(
            label = "Đồng bộ",
            onClick = onOpenSyncMenu,
            icon = if (syncBarOpen) Ic.CHEVRON_DOWN else IC_SYNC,
            kind = if (syncBarOpen) ButtonKind.Tonal else ButtonKind.Ghost,
        )
    }
}

// Hàng tab: Thay đổi | Lịch sử | Nhánh | Pull request; thông báo thành công ở cuối hàng
@Composable
private fun GitTabRow(
    subTab: String,
    totalChanges: Int?,
    statusNotice: String?,
    onSelectSubTab: (String) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val tabs = listOf(
            "changes" to if (totalChanges != null && totalChanges > 0) "Thay đổi ($totalChanges)" else "Thay đổi",
            "log" to "Lịch sử",
            "branches" to "Nhánh",
            "prs" to "Pull request",
        )
        tabs.forEach { (id, label) ->
            ChoiceChip(
                label = label,
                selected = subTab == id,
                onClick = { onSelectSubTab(id) },
            )
        }
        Spacer(Modifier.weight(1f))
        if (statusNotice != null) {
            Row(
                modifier = Modifier
                    .widthIn(max = 420.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LineIcon(Ic.CHECK, StatusGreen, size = 16.dp, stroke = 1.8.dp)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = statusNotice,
                    color = TextSecondary,
                    fontSize = TextSize.body,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

// Dải Fetch / Pull / Push; việc đang cần làm (kéo về khi bị tụt, đẩy lên khi đi trước) mới có nền
@Composable
private fun GitSyncBar(
    gitStatus: GitStatusResponse?,
    onSync: (String) -> Unit,
) {
    val behind = gitStatus?.behind ?: 0
    val ahead = gitStatus?.ahead ?: 0
    val needsPull = behind > 0
    val needsPush = !needsPull && ahead > 0

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = when {
                gitStatus == null -> "…"
                gitStatus.upstream.isNotEmpty() -> "${gitStatus.branch} → ${gitStatus.upstream}"
                else -> gitStatus.branch
            },
            color = TextSecondary,
            fontSize = TextSize.caption,
            fontFamily = MonoFont,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        AppButton(
            label = "Fetch",
            onClick = { onSync("fetch") },
            kind = ButtonKind.Ghost,
            icon = Ic.REFRESH,
            compact = true,
        )
        AppButton(
            label = if (behind > 0) "Pull ($behind)" else "Pull",
            onClick = { onSync("pull") },
            kind = if (needsPull) ButtonKind.Tonal else ButtonKind.Ghost,
            icon = Ic.ARROW_DOWN,
            compact = true,
        )
        AppButton(
            label = if (ahead > 0) "Push ($ahead)" else "Push",
            onClick = { onSync("push") },
            kind = if (needsPush) ButtonKind.Tonal else ButtonKind.Ghost,
            icon = Ic.ARROW_UP,
            compact = true,
        )
    }
}

@Composable
private fun GitLoadingRow(text: String) {
    Row(
        modifier = Modifier.padding(horizontal = 10.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SpinningRing(color = TextMuted, size = 14.dp, stroke = 1.8.dp)
        Spacer(Modifier.width(10.dp))
        Text(text, color = TextMuted, fontSize = TextSize.body)
    }
}

// Xác nhận bỏ thay đổi: nói rõ khi tệp chưa theo dõi sẽ bị xoá khỏi đĩa
@Composable
private fun DiscardChangesDialog(
    paths: List<String>,
    untrackedCount: Int,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val trackedCount = paths.size - untrackedCount
    val single = paths.size == 1
    val name = paths.firstOrNull()?.substringAfterLast('/').orEmpty()
    val title = when {
        untrackedCount == paths.size -> if (single) "Xoá tệp $name?" else "Xoá $untrackedCount tệp chưa theo dõi?"
        else -> if (single) "Bỏ thay đổi trong $name?" else "Bỏ thay đổi ${paths.size} tệp?"
    }
    val lines = buildList {
        if (trackedCount > 0) {
            add(
                if (single) "Sửa đổi chưa commit trong tệp này sẽ mất."
                else "Sửa đổi chưa commit trong $trackedCount tệp sẽ mất.",
            )
        }
        if (untrackedCount > 0) {
            add(
                if (single) "Tệp chưa theo dõi này sẽ bị xoá khỏi đĩa."
                else "$untrackedCount tệp chưa theo dõi sẽ bị xoá khỏi đĩa.",
            )
        }
        add("Không hoàn tác được.")
    }
    AppDialog(
        title = title,
        onDismiss = onDismiss,
        actions = {
            AppButton("Huỷ", onClick = onDismiss, kind = ButtonKind.Ghost)
            AppButton(
                label = if (untrackedCount == paths.size) "Xoá tệp" else "Bỏ thay đổi",
                onClick = onConfirm,
                kind = ButtonKind.Danger,
            )
        },
    ) {
        Text(
            text = lines.joinToString(" "),
            color = TextSecondary,
            fontSize = TextSize.body,
            lineHeight = 21.sp,
        )
        if (!single) {
            Spacer(Modifier.height(12.dp))
            paths.take(6).forEach { p ->
                Text(
                    text = p,
                    color = TextPrimary,
                    fontSize = TextSize.caption,
                    lineHeight = 18.sp,
                    fontFamily = MonoFont,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (paths.size > 6) {
                Text(
                    text = "và ${paths.size - 6} tệp khác",
                    color = TextMuted,
                    fontSize = TextSize.caption,
                    lineHeight = 18.sp,
                )
            }
        } else {
            Spacer(Modifier.height(8.dp))
            Text(
                text = paths.first(),
                color = TextPrimary,
                fontSize = TextSize.caption,
                lineHeight = 18.sp,
                fontFamily = MonoFont,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun GitChangesLeftPane(
    gitStatus: GitStatusResponse?,
    statusFailed: Boolean,
    onRetryStatus: () -> Unit,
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
            .padding(12.dp),
    ) {
        // Ô nhập Commit Message + nút Viết bằng Agent + nút Commit
        AppTextField(
            value = commitMessage,
            onValueChange = onCommitMessageChange,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 112.dp),
            placeholder = "Nội dung commit",
            singleLine = false,
            minHeight = 64.dp,
        )

        Spacer(Modifier.height(8.dp))

        val commitStagedCount = gitStatus?.staged?.size ?: 0
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Nút "Viết message bằng agent"
            AppButton(
                label = if (generatingCommitMsg) "Đang viết…" else "Viết bằng Agent",
                onClick = onGenerateCommitMessage,
                kind = ButtonKind.Ghost,
                icon = Ic.SPARKLES,
                loading = generatingCommitMsg,
                enabled = gitStatus != null,
            )

            // Nút Commit: nhãn ngắn để không bị cắt; lý do khoá nằm ở dòng gợi ý bên dưới
            AppButton(
                label = if (commitStagedCount > 0) "Commit $commitStagedCount tệp" else "Commit",
                onClick = onCommit,
                modifier = Modifier.weight(1f),
                kind = ButtonKind.Primary,
                enabled = commitMessage.trim().isNotEmpty() && commitStagedCount > 0 && !busy,
            )
        }

        val commitBlockedReason = when {
            gitStatus == null -> null
            commitStagedCount == 0 -> "Chưa stage tệp nào"
            commitMessage.isBlank() -> "Nhập nội dung để commit"
            else -> null
        }
        if (commitBlockedReason != null) {
            Text(
                text = commitBlockedReason,
                style = AppTextStyle,
                fontSize = TextSize.caption,
                lineHeight = 16.sp,
                color = TextMuted,
                modifier = Modifier.padding(top = 4.dp),
            )
        }

        Spacer(Modifier.height(8.dp))

        if (gitStatus == null) {
            if (statusFailed) {
                EmptyState(
                    title = "Không đọc được trạng thái Git",
                    hint = "Thư mục chưa phải kho Git hoặc daemon lỗi.",
                    icon = Ic.INFO,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    action = { AppButton("Thử lại", onClick = onRetryStatus, icon = Ic.REFRESH) },
                )
            } else {
                GitLoadingRow("Đang đọc trạng thái…")
            }
            return@Column
        }

        val allEmpty = gitStatus.conflicts.isEmpty() &&
            gitStatus.staged.isEmpty() &&
            gitStatus.unstaged.isEmpty() &&
            gitStatus.untracked.isEmpty()

        if (allEmpty) {
            EmptyState(
                title = "Không có thay đổi",
                icon = Ic.CHECK,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            )
        } else {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                // 1. Xung đột (Conflicts)
                if (gitStatus.conflicts.isNotEmpty()) {
                    val secKey = "conflicts"
                    val collapsed = collapsedSections[secKey] == true
                    item(key = "header-conflicts") {
                        GitSectionHeader(
                            title = "Xung đột",
                            count = gitStatus.conflicts.size,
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
                        title = "Đã stage",
                        count = gitStatus.staged.size,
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
                        title = "Thay đổi",
                        count = gitStatus.unstaged.size,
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
                        title = "Chưa theo dõi",
                        count = gitStatus.untracked.size,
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
                        untracked = true,
                    )
                }
                if (!untrackedCollapsed) {
                    items(gitStatus.untracked, key = { "untracked-${it.path}" }) { item ->
                        GitChangeFileRow(
                            untracked = true,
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
    count: Int,
    collapsed: Boolean,
    onToggle: () -> Unit,
    onStageAll: (() -> Unit)?,
    onUnstageAll: (() -> Unit)?,
    onDiscardAll: (() -> Unit)?,
    untracked: Boolean = false,
) {
    var menuOpen by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
            .clip(RoundedCornerShape(Radius.sm))
            .clickable(onClick = onToggle)
            .padding(start = 10.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LineIcon(
            d = if (collapsed) Ic.CHEVRON_RIGHT else Ic.CHEVRON_DOWN,
            color = TextMuted,
            size = 12.dp,
        )
        Spacer(Modifier.width(6.dp))
        SectionHeader(
            text = "$title ($count)",
            modifier = Modifier.weight(1f),
        ) {
            // Bỏ thay đổi cả nhóm nằm trong menu ⋮, không đứng sát nút stage
            if (onDiscardAll != null) {
                Box {
                    AppIconButton(
                        Ic.MORE_VERT,
                        onClick = { menuOpen = true },
                        size = 40.dp,
                        iconSize = 18.dp,
                        contentDescription = "Thao tác khác cho nhóm $title",
                    )
                    AppMenu(expanded = menuOpen, onDismiss = { menuOpen = false }) {
                        MenuRow(
                            label = if (untracked) "Xoá $count tệp khỏi đĩa…" else "Bỏ thay đổi $count tệp…",
                            onClick = {
                                menuOpen = false
                                onDiscardAll()
                            },
                            icon = if (untracked) Ic.TRASH else Ic.UNDO,
                            tint = DangerRed,
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
            }
            if (onUnstageAll != null) {
                AppIconButton(
                    Ic.MINUS,
                    onClick = onUnstageAll,
                    size = 40.dp,
                    iconSize = 18.dp,
                    contentDescription = "Bỏ stage tất cả",
                )
            }
            if (onStageAll != null) {
                AppIconButton(
                    Ic.PLUS,
                    onClick = onStageAll,
                    size = 40.dp,
                    iconSize = 18.dp,
                    contentDescription = "Stage tất cả",
                )
            }
        }
    }
}

// Chữ cái trạng thái (M/A/D/U…) kèm màu token cho huy hiệu của một tệp thay đổi
private fun gitStatusBadgeFor(rawStatus: String): Pair<String, Color> {
    val letter = gitBadgeVisualFor(rawStatus)?.first ?: "M"
    val color = when (letter) {
        "M" -> StatusAmber
        "A" -> StatusGreen
        "D", "C" -> DangerRed
        else -> TextSecondary
    }
    return letter to color
}

// Hàng tệp: chỉ có nút stage/bỏ stage (40dp). Bỏ thay đổi ở nút trên đầu khung diff,
// hoặc nhấn giữ hàng để mở menu; luôn qua hộp xác nhận.
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GitChangeFileRow(
    item: GitFileChange,
    isSelected: Boolean,
    onClick: () -> Unit,
    onStage: (() -> Unit)?,
    onUnstage: (() -> Unit)?,
    onDiscard: (() -> Unit)?,
    untracked: Boolean = false,
) {
    val fileName = item.path.substringAfterLast('/')
    val dirPrefix = item.path.substringBeforeLast('/', "")
    val badge = gitStatusBadgeFor(item.status)
    var menuOpen by remember { mutableStateOf(false) }

    Box {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 44.dp)
                .clip(RoundedCornerShape(Radius.md))
                .background(if (isSelected) ElevatedSurface else Color.Transparent)
                .combinedClickable(
                    onClick = onClick,
                    onLongClick = { menuOpen = true },
                    onLongClickLabel = "Thao tác khác",
                )
                .padding(start = 10.dp, end = 2.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Badge(text = badge.first, color = badge.second, mono = true)

            Spacer(Modifier.width(10.dp))

            Column(Modifier.weight(1f)) {
                Text(
                    text = fileName,
                    color = TextPrimary,
                    fontSize = TextSize.body,
                    lineHeight = 20.sp,
                    fontFamily = MonoFont,
                    fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (dirPrefix.isNotEmpty()) {
                    Text(
                        text = dirPrefix,
                        color = TextMuted,
                        fontSize = TextSize.caption,
                        lineHeight = 16.sp,
                        fontFamily = MonoFont,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (onUnstage != null) {
                AppIconButton(
                    Ic.MINUS,
                    onClick = onUnstage,
                    size = 40.dp,
                    iconSize = 18.dp,
                    contentDescription = "Bỏ stage $fileName",
                )
            }
            if (onStage != null) {
                AppIconButton(
                    Ic.PLUS,
                    onClick = onStage,
                    size = 40.dp,
                    iconSize = 18.dp,
                    contentDescription = "Stage $fileName",
                )
            }
        }
        AppMenu(expanded = menuOpen, onDismiss = { menuOpen = false }) {
            MenuRow(
                label = "Xem diff",
                onClick = {
                    menuOpen = false
                    onClick()
                },
                icon = Ic.EYE,
            )
            if (onStage != null) {
                MenuRow(label = "Stage", onClick = { menuOpen = false; onStage() }, icon = Ic.PLUS)
            }
            if (onUnstage != null) {
                MenuRow(label = "Bỏ stage", onClick = { menuOpen = false; onUnstage() }, icon = Ic.MINUS)
            }
            if (onDiscard != null) {
                HDivider(Modifier.padding(vertical = 4.dp))
                MenuRow(
                    label = if (untracked) "Xoá tệp khỏi đĩa…" else "Bỏ thay đổi…",
                    onClick = {
                        menuOpen = false
                        onDiscard()
                    },
                    icon = if (untracked) Ic.TRASH else Ic.UNDO,
                    tint = DangerRed,
                )
            }
        }
    }
}

@Composable
private fun GitLogListPane(
    commits: List<GitCommitEntry>,
    loading: Boolean,
    error: String?,
    onRetry: () -> Unit,
    selectedHash: String?,
    onSelectCommit: (GitCommitEntry) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(PanelBg)
            .padding(horizontal = 12.dp),
    ) {
        if (loading && commits.isEmpty()) {
            GitLoadingRow("Đang tải lịch sử…")
        } else if (error != null && commits.isEmpty()) {
            EmptyState(
                title = "Không tải được lịch sử",
                hint = error,
                icon = Ic.INFO,
                modifier = Modifier.fillMaxSize(),
                action = { AppButton("Thử lại", onClick = onRetry, icon = Ic.REFRESH) },
            )
        } else if (commits.isEmpty()) {
            EmptyState(
                title = "Chưa có commit nào",
                icon = Ic.GIT_COMMIT,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(2.dp),
                contentPadding = PaddingValues(top = 4.dp, bottom = 16.dp),
            ) {
                if (error != null) {
                    item(key = "log-error") {
                        InlineNotice(
                            text = "Không tải lại được lịch sử, đang hiện bản cũ",
                            kind = NoticeKind.Error,
                            modifier = Modifier.padding(top = 4.dp),
                            onRetry = onRetry,
                        )
                    }
                }
                item(key = "log-header") {
                    SectionHeader("Commit gần đây", modifier = Modifier.padding(horizontal = 10.dp))
                }
                items(commits, key = { it.hash }) { commit ->
                    GitCommitRow(
                        commit = commit,
                        selected = commit.hash == selectedHash,
                        onClick = { onSelectCommit(commit) },
                    )
                }
            }
        }
    }
}

@Composable
private fun GitCommitRow(
    commit: GitCommitEntry,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val age = formatRelativeAge(commit.date).ifEmpty { commit.date.take(10) }
    val byline = listOf(commit.author, age).filter { it.isNotEmpty() }.joinToString(" · ")

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(RoundedCornerShape(Radius.md))
            .background(if (selected) ElevatedSurface else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = commit.subject,
                color = TextPrimary,
                fontSize = TextSize.body,
                lineHeight = 20.sp,
                fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (byline.isNotEmpty()) {
                Text(
                    text = byline,
                    color = TextMuted,
                    fontSize = TextSize.caption,
                    lineHeight = 16.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (commit.refs.isNotEmpty()) {
                Text(
                    text = commit.refs,
                    color = TextSecondary,
                    fontSize = TextSize.caption,
                    lineHeight = 16.sp,
                    fontFamily = MonoFont,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = commit.shortHash,
            color = TextMuted,
            fontSize = TextSize.caption,
            lineHeight = 20.sp,
            fontFamily = MonoFont,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun GitBranchesPane(
    branchesResp: GitBranchesResponse,
    loading: Boolean,
    error: String?,
    onRetry: () -> Unit,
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
            .padding(horizontal = 12.dp),
    ) {
        Spacer(Modifier.height(4.dp))
        SectionHeader(
            text = "Nhánh cục bộ (${localBranches.size})",
            modifier = Modifier.padding(start = 10.dp),
        ) {
            AppButton(
                label = "Tạo nhánh",
                onClick = onOpenCreateBranch,
                kind = ButtonKind.Ghost,
                icon = Ic.PLUS,
                enabled = !busy,
                compact = true,
            )
        }

        if (loading && branchesResp.branches.isEmpty()) {
            GitLoadingRow("Đang tải danh sách nhánh…")
        } else if (error != null && branchesResp.branches.isEmpty()) {
            EmptyState(
                title = "Không tải được danh sách nhánh",
                hint = error,
                icon = Ic.INFO,
                modifier = Modifier.fillMaxSize(),
                action = { AppButton("Thử lại", onClick = onRetry, icon = Ic.REFRESH) },
            )
        } else {
            if (error != null) {
                InlineNotice(
                    text = "Không tải lại được danh sách nhánh, đang hiện bản cũ",
                    kind = NoticeKind.Error,
                    modifier = Modifier.padding(vertical = 4.dp),
                    onRetry = onRetry,
                )
            }
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(2.dp),
                contentPadding = PaddingValues(bottom = 16.dp),
            ) {
                items(localBranches, key = { "local-${it.name}" }) { br ->
                    GitBranchRow(branch = br, busy = busy, onCheckout = { onCheckout(br) })
                }

                if (remoteBranches.isNotEmpty()) {
                    item(key = "remote-branches-header") {
                        SectionHeader(
                            text = "Nhánh từ xa (${remoteBranches.size})",
                            modifier = Modifier.padding(start = 10.dp, top = 16.dp),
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
    // Chạm cả hàng không checkout; chỉ nút "Chuyển" mới đổi nhánh
    ListRow(
        title = branch.name,
        subtitle = listOfNotNull(
            branch.upstream.takeIf { it.isNotEmpty() },
            branch.lastCommit.takeIf { it.isNotEmpty() },
        ).joinToString(" · "),
        icon = Ic.GIT_BRANCH,
        mono = true,
        trailing = {
            if (branch.current) {
                Badge("hiện tại")
            } else {
                AppButton(
                    label = "Chuyển",
                    onClick = onCheckout,
                    kind = ButtonKind.Ghost,
                    enabled = !busy,
                    compact = true,
                )
            }
        },
    )
}

@Composable
private fun GitDiffViewerPane(
    repoPath: String,
    selectedFilePath: String?,
    selectedIsStaged: Boolean,
    selectedIsUntracked: Boolean,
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
            EmptyState(
                title = "Chọn một tệp hoặc commit để xem diff",
                icon = Ic.GIT_BRANCH,
                modifier = Modifier.fillMaxSize(),
            )
            return
        }

        // Header Diff Viewer
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .padding(start = 16.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                if (selectedCommit != null) {
                    val age = formatRelativeAge(selectedCommit.date).ifEmpty { selectedCommit.date.take(10) }
                    val byline = listOf(selectedCommit.author, age).filter { it.isNotEmpty() }.joinToString(" · ")
                    Text(
                        text = selectedCommit.subject,
                        color = TextPrimary,
                        fontSize = TextSize.body,
                        lineHeight = 20.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (byline.isNotEmpty()) {
                            Text(
                                text = byline,
                                color = TextMuted,
                                fontSize = TextSize.caption,
                                lineHeight = 16.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            Spacer(Modifier.width(8.dp))
                        }
                        Text(
                            text = selectedCommit.shortHash,
                            color = TextMuted,
                            fontSize = TextSize.caption,
                            lineHeight = 16.sp,
                            fontFamily = MonoFont,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                } else if (selectedFilePath != null) {
                    Text(
                        text = selectedFilePath,
                        color = TextPrimary,
                        fontSize = TextSize.body,
                        lineHeight = 20.sp,
                        fontFamily = MonoFont,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = if (selectedIsStaged) "Đã stage" else "Chưa stage",
                        color = TextMuted,
                        fontSize = TextSize.caption,
                        lineHeight = 16.sp,
                    )
                }
            }

            Spacer(Modifier.width(12.dp))

            // Thống kê +X / −Y (ẩn khi đang tải để không hiện số của diff trước)
            if (!loading) {
                Text(
                    text = "+$addedCount",
                    color = StatusGreen,
                    fontSize = TextSize.caption,
                    fontFamily = MonoFont,
                    maxLines = 1,
                    softWrap = false,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "−$removedCount",
                    color = DangerRed,
                    fontSize = TextSize.caption,
                    fontFamily = MonoFont,
                    maxLines = 1,
                    softWrap = false,
                )
            }

            if (selectedFilePath != null) {
                Spacer(Modifier.width(8.dp))
                // Bỏ thay đổi đứng đầu, cách nút Stage bằng nút mở tệp và vạch ngăn
                if (!selectedIsStaged) {
                    AppIconButton(
                        icon = if (selectedIsUntracked) Ic.TRASH else Ic.UNDO,
                        onClick = { onDiscardSingle(selectedFilePath) },
                        tint = DangerRed,
                        size = 40.dp,
                        iconSize = 18.dp,
                        contentDescription = if (selectedIsUntracked) "Xoá tệp khỏi đĩa" else "Bỏ thay đổi",
                    )
                    Spacer(Modifier.width(8.dp))
                }
                AppIconButton(
                    Ic.FILE,
                    onClick = { onOpenInExplorer(selectedFilePath) },
                    size = 40.dp,
                    iconSize = 18.dp,
                    contentDescription = "Mở trong Tệp",
                )
                Spacer(Modifier.width(8.dp))
                VDivider(Modifier.height(24.dp))
                Spacer(Modifier.width(12.dp))
                if (selectedIsStaged) {
                    AppButton(
                        label = "Bỏ stage",
                        onClick = { onUnstageSingle(selectedFilePath) },
                        icon = Ic.MINUS,
                        compact = true,
                    )
                } else {
                    AppButton(
                        label = "Stage",
                        onClick = { onStageSingle(selectedFilePath) },
                        icon = Ic.PLUS,
                        compact = true,
                    )
                }
            }
        }
        HDivider()

        if (loading) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                GitLoadingRow("Đang tải diff…")
            }
        } else if (parsedLines.isEmpty()) {
            EmptyState(
                title = "Không có khác biệt dạng văn bản",
                hint = "Tệp trống, tệp nhị phân hoặc chưa sửa nội dung.",
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            val hScroll = rememberScrollState()
            val bodyMinWidth = rememberDiffMaxLineWidth(
                remember(parsedLines) { parsedLines.map { it.raw } },
                TextStyle(fontFamily = MonoFont, fontSize = TextSize.body),
            )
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
                        else -> Color.Transparent
                    }
                    val textColor = when (dLine.kind) {
                        "hunk", "meta" -> TextMuted
                        else -> TextPrimary
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = if (dLine.kind == "hunk") 8.dp else 0.dp)
                            .background(rowBg)
                            .padding(vertical = 1.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // Cột số dòng Cũ & Mới
                        Text(
                            text = dLine.oldLineNum?.toString().orEmpty(),
                            color = TextMuted,
                            fontSize = TextSize.caption,
                            fontFamily = MonoFont,
                            textAlign = TextAlign.End,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.width(44.dp),
                        )
                        Text(
                            text = dLine.newLineNum?.toString().orEmpty(),
                            color = TextMuted,
                            fontSize = TextSize.caption,
                            fontFamily = MonoFont,
                            textAlign = TextAlign.End,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.width(44.dp),
                        )
                        Text(
                            text = dLine.raw,
                            color = textColor,
                            fontSize = TextSize.body,
                            lineHeight = 19.sp,
                            fontFamily = MonoFont,
                            modifier = Modifier
                                .weight(1f)
                                .horizontalScroll(hScroll)
                                .padding(horizontal = 12.dp)
                                .widthIn(min = bodyMinWidth),
                        )
                    }
                }
            }
        }
    }
}

/**
 * Thông báo tự tắt sau vài giây. Mỗi lần gán (kể cả cùng một câu) tăng [nonce], nên hẹn giờ khoá theo
 * [nonce] chạy lại từ đầu thay vì để bộ đếm của lần trước tắt sớm thông báo mới.
 */
internal class TimedNotice {
    var text by mutableStateOf<String?>(null)
        private set
    var nonce by androidx.compose.runtime.mutableIntStateOf(0)
        private set

    operator fun getValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>): String? = text
    operator fun setValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>, value: String?) {
        text = value
        nonce++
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
