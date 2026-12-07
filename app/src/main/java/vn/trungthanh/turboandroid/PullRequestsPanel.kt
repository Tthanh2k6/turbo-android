package vn.trungthanh.turboandroid

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun PullRequestsWorkspacePane(
    daemonUrl: String,
    daemonToken: String,
    projectRoot: String,
    activeRepoPath: String,
    currentBranch: String,
    commitLog: List<GitCommitEntry>,
    branches: List<GitBranchItem>,
    isWide: Boolean,
    showLeftOnCompact: Boolean,
    refreshTrigger: Int = 0,
    onRequestShowDetailOnCompact: () -> Unit,
    onRequestShowListOnCompact: () -> Unit,
    onOpenJob: (job: JobStatus, title: String) -> Unit,
    onCheckedOutBranch: () -> Unit,
    onStatusNotice: (String) -> Unit,
    onErrorNotice: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var prList by remember(activeRepoPath) { mutableStateOf<List<GitHubPrSummary>>(emptyList()) }
    var loadingList by remember { mutableStateOf(false) }
    // Lỗi tải danh sách giữ riêng để không trùng với trạng thái "không có PR" (PR-1)
    var listError by remember(activeRepoPath) { mutableStateOf<String?>(null) }
    var filterOpenOnly by rememberSaveable { mutableStateOf(true) }

    // Nháp form Tạo PR: giữ ở cấp panel (rememberSaveable theo kho) nên còn nguyên khi chuyển
    // màn, khi về danh sách trên màn hẹp hoặc khi mở xem một PR khác. null = chưa sửa, theo giá trị gợi ý.
    // Bản lưu vào Bundle cắt ở PR_DRAFT_SAVE_LIMIT ký tự để không vượt giới hạn giao dịch Binder.
    var draftTitle by rememberSaveable(activeRepoPath, stateSaver = CappedDraftSaver) { mutableStateOf<String?>(null) }
    var draftBody by rememberSaveable(activeRepoPath, stateSaver = CappedDraftSaver) { mutableStateOf<String?>(null) }
    var draftBase by rememberSaveable(activeRepoPath, stateSaver = CappedDraftSaver) { mutableStateOf<String?>(null) }
    var draftIsDraft by rememberSaveable(activeRepoPath) { mutableStateOf(false) }

    fun clearCreateDraft() {
        draftTitle = null
        draftBody = null
        draftBase = null
        draftIsDraft = false
    }

    var selectedPrNumber by rememberSaveable(activeRepoPath) { mutableStateOf<Int?>(null) }
    var selectedPrDetail by remember { mutableStateOf<GitHubPrDetail?>(null) }
    var loadingDetail by remember { mutableStateOf(false) }

    var showCreateForm by rememberSaveable(activeRepoPath) { mutableStateOf(false) }
    var submittingPr by remember { mutableStateOf(false) }
    var checkingOutPr by remember { mutableStateOf(false) }
    var lastCommitSubjectFallback by remember { mutableStateOf("") }

    fun openExternalUrl(rawUrl: String) {
        val clean = rawUrl.trim()
        if (clean.isEmpty()) return
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(clean)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (_: Exception) {
            onErrorNotice("Không mở được trình duyệt cho URL: $clean")
        }
    }

    fun loadPrDetail(number: Int) {
        selectedPrNumber = number
        showCreateForm = false
        loadingDetail = true
        onRequestShowDetailOnCompact()
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.fetchGitHubPrDetail(
                    baseUrl = daemonUrl,
                    token = daemonToken,
                    root = projectRoot,
                    repo = activeRepoPath,
                    number = number,
                )
            }
            loadingDetail = false
            res.onSuccess { detail ->
                selectedPrDetail = detail
            }.onFailure { err ->
                onErrorNotice("Không tải được chi tiết PR #$number: ${err.message}")
            }
        }
    }

    fun loadPrList(autoSelectFirst: Boolean = false) {
        loadingList = true
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.fetchGitHubPrs(
                    baseUrl = daemonUrl,
                    token = daemonToken,
                    root = projectRoot,
                    repo = activeRepoPath,
                )
            }
            loadingList = false
            res.onSuccess { list ->
                prList = list
                listError = null
                val curNum = selectedPrNumber
                when {
                    curNum != null && list.any { it.number == curNum } -> {
                        loadPrDetail(curNum)
                    }
                    autoSelectFirst && !showCreateForm && list.isNotEmpty() -> {
                        loadPrDetail(list.first().number)
                    }
                }
            }.onFailure { err ->
                // Hiện tại chỗ trong cột danh sách (EmptyState hoặc InlineNotice kèm "Thử lại"),
                // không đẩy thêm lên thanh lỗi chung của màn Git để khỏi báo hai lần.
                listError = err.message?.trim().orEmpty().ifEmpty { "Lỗi không rõ" }
            }
        }
    }

    LaunchedEffect(daemonUrl, daemonToken, projectRoot, activeRepoPath, refreshTrigger) {
        loadPrList(autoSelectFirst = true)
        if (commitLog.isEmpty()) {
            val logRes = withContext(Dispatchers.IO) {
                DaemonApi.fetchGitLog(daemonUrl, daemonToken, repo = activeRepoPath, limit = 5).getOrNull()
            }
            lastCommitSubjectFallback = logRes?.firstOrNull()?.subject.orEmpty()
        } else {
            lastCommitSubjectFallback = commitLog.firstOrNull()?.subject.orEmpty()
        }
    }

    fun performCheckoutPr(number: Int) {
        if (checkingOutPr) return
        checkingOutPr = true
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.checkoutGitHubPr(
                    baseUrl = daemonUrl,
                    token = daemonToken,
                    root = projectRoot,
                    repo = activeRepoPath,
                    number = number,
                )
            }
            checkingOutPr = false
            res.onSuccess { maybeJob ->
                if (maybeJob != null) {
                    onOpenJob(maybeJob, "Checkout PR #$number")
                } else {
                    onStatusNotice("Đã checkout nhánh của PR #$number")
                    onCheckedOutBranch()
                }
            }.onFailure { err ->
                onErrorNotice("Checkout PR #$number thất bại: ${err.message}")
            }
        }
    }

    fun performCreatePr(
        title: String,
        body: String,
        baseBranch: String,
        isDraft: Boolean,
    ) {
        if (submittingPr || title.trim().isEmpty()) return
        submittingPr = true
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.createGitHubPr(
                    baseUrl = daemonUrl,
                    token = daemonToken,
                    root = projectRoot,
                    repo = activeRepoPath,
                    title = title.trim(),
                    body = body,
                    base = baseBranch.trim().ifEmpty { "main" },
                    draft = isDraft,
                )
            }
            submittingPr = false
            res.onSuccess { created ->
                showCreateForm = false
                clearCreateDraft()
                if (created.job != null) {
                    onOpenJob(created.job, "Tạo PR (${currentBranch.ifEmpty { "HEAD" }} → $baseBranch)")
                } else {
                    onStatusNotice("Đã tạo PR")
                    loadPrList(autoSelectFirst = true)
                    if (created.number != null) {
                        loadPrDetail(created.number)
                    }
                }
            }.onFailure { err ->
                onErrorNotice("Tạo PR thất bại: ${err.message}")
            }
        }
    }

    val prefillTitleFromLastCommit = commitLog.firstOrNull()?.subject?.takeIf { it.isNotBlank() }
        ?: lastCommitSubjectFallback

    val visiblePrs = remember(prList, filterOpenOnly) {
        if (filterOpenOnly) {
            prList.filter { it.state.equals("OPEN", ignoreCase = true) }
        } else {
            prList
        }
    }

    Row(modifier = modifier.fillMaxSize()) {
        if (isWide || showLeftOnCompact) {
            PullRequestsListLeftPane(
                prs = visiblePrs,
                loading = loadingList,
                listError = listError,
                filterOpenOnly = filterOpenOnly,
                selectedPrNumber = if (showCreateForm) null else selectedPrNumber,
                isCreatingPr = showCreateForm,
                onToggleFilterOpen = { filterOpenOnly = !filterOpenOnly },
                onRefresh = { loadPrList(autoSelectFirst = false) },
                onOpenCreatePrForm = {
                    showCreateForm = true
                    onRequestShowDetailOnCompact()
                },
                onSelectPr = { pr ->
                    loadPrDetail(pr.number)
                },
                modifier = if (isWide) {
                    Modifier.width(332.dp).fillMaxHeight()
                } else {
                    Modifier.fillMaxSize()
                },
            )
            if (isWide) {
                VDivider()
            }
        }

        if (isWide || !showLeftOnCompact) {
            Box(Modifier.weight(1f).fillMaxHeight()) {
                when {
                    showCreateForm -> {
                        CreatePullRequestPane(
                            currentBranch = currentBranch.ifEmpty { "HEAD" },
                            prefillTitle = prefillTitleFromLastCommit,
                            recentCommits = commitLog,
                            branches = branches,
                            submitting = submittingPr,
                            titleInput = draftTitle,
                            onTitleInputChange = { draftTitle = it },
                            bodyInput = draftBody,
                            onBodyInputChange = { draftBody = it },
                            baseInput = draftBase,
                            onBaseInputChange = { draftBase = it },
                            isDraft = draftIsDraft,
                            onIsDraftChange = { draftIsDraft = it },
                            onSubmit = { title, body, base, draft ->
                                performCreatePr(title, body, base, draft)
                            },
                            onCancel = {
                                clearCreateDraft()
                                showCreateForm = false
                                if (!isWide) onRequestShowListOnCompact()
                            },
                        )
                    }

                    selectedPrNumber != null -> {
                        val fallbackSummary = prList.find { it.number == selectedPrNumber }
                        PullRequestDetailRightPane(
                            summary = selectedPrDetail?.summary ?: fallbackSummary,
                            detail = selectedPrDetail?.takeIf { it.summary.number == selectedPrNumber },
                            loading = loadingDetail,
                            checkingOut = checkingOutPr,
                            showBackToList = !isWide,
                            onBackToList = onRequestShowListOnCompact,
                            onRefresh = { loadPrDetail(selectedPrNumber!!) },
                            onCheckoutPr = { performCheckoutPr(selectedPrNumber!!) },
                            onOpenUrl = ::openExternalUrl,
                        )
                    }

                    else -> {
                        EmptyPullRequestSelection(
                            onOpenCreatePr = {
                                showCreateForm = true
                                onRequestShowDetailOnCompact()
                            },
                        )
                    }
                }
            }
        }
    }
}

// ───────────────────────────── Cột trái: Danh sách Pull Request ─────────────────────────────

@Composable
private fun PullRequestsListLeftPane(
    prs: List<GitHubPrSummary>,
    loading: Boolean,
    listError: String?,
    filterOpenOnly: Boolean,
    selectedPrNumber: Int?,
    isCreatingPr: Boolean,
    onToggleFilterOpen: () -> Unit,
    onRefresh: () -> Unit,
    onOpenCreatePrForm: () -> Unit,
    onSelectPr: (GitHubPrSummary) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .background(PanelBg)
            .padding(12.dp),
    ) {
        // Lọc Đang mở / Tất cả, nút Tải lại và nút Tạo PR từ nhánh hiện tại
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ChoiceChip(
                label = "Đang mở",
                selected = filterOpenOnly,
                onClick = { if (!filterOpenOnly) onToggleFilterOpen() },
            )
            ChoiceChip(
                label = "Tất cả",
                selected = !filterOpenOnly,
                onClick = { if (filterOpenOnly) onToggleFilterOpen() },
            )

            Spacer(Modifier.weight(1f))

            if (loading) {
                Box(
                    modifier = Modifier.size(44.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    SpinningRing(color = TextMuted, size = 16.dp, stroke = 1.8.dp)
                }
            } else {
                AppIconButton(Ic.REFRESH, onClick = onRefresh, contentDescription = "Tải lại danh sách PR")
            }
            Spacer(Modifier.width(4.dp))
            AppButton(
                label = "Tạo PR",
                onClick = onOpenCreatePrForm,
                kind = if (isCreatingPr) ButtonKind.Tonal else ButtonKind.Primary,
                icon = Ic.PLUS,
                compact = true,
            )
        }

        Spacer(Modifier.height(8.dp))

        if (loading && prs.isEmpty()) {
            PrLoadingRow("Đang tải danh sách PR…", Modifier.padding(horizontal = 10.dp, vertical = 12.dp))
        } else if (listError != null && prs.isEmpty()) {
            // Lỗi tải khác hẳn danh sách trống: nói rõ lý do và cho thử lại
            EmptyState(
                title = "Không tải được PR",
                hint = prListErrorHint(listError),
                icon = Ic.ALERT,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                action = {
                    AppButton("Thử lại", onClick = onRefresh, kind = ButtonKind.Tonal, icon = Ic.REFRESH)
                },
            )
        } else if (prs.isEmpty()) {
            EmptyState(
                title = if (filterOpenOnly) "Không có PR nào đang mở" else "Chưa có PR nào",
                icon = Ic.GIT_PR,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            )
        } else {
            if (listError != null) {
                // Còn danh sách cũ: giữ lại, báo lỗi tải lại ngay trên đầu
                InlineNotice(
                    text = "Không tải lại được danh sách PR. ${prListErrorHint(listError)}",
                    kind = NoticeKind.Error,
                    onRetry = onRefresh,
                )
                Spacer(Modifier.height(8.dp))
            }
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(2.dp),
                contentPadding = PaddingValues(bottom = 16.dp),
            ) {
                items(prs, key = { it.number }) { pr ->
                    PullRequestListRow(
                        pr = pr,
                        selected = pr.number == selectedPrNumber,
                        onClick = { onSelectPr(pr) },
                    )
                }
            }
        }
    }
}

@Composable
private fun PrLoadingRow(text: String, modifier: Modifier = Modifier) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        SpinningRing(color = TextMuted, size = 14.dp, stroke = 1.8.dp)
        Spacer(Modifier.width(10.dp))
        Text(text, color = TextMuted, fontSize = TextSize.body)
    }
}

/** Một câu gợi ý bước tiếp theo khi tải danh sách PR lỗi: chưa đăng nhập gh hay lỗi mạng/khác. */
private fun prListErrorHint(error: String): String {
    val lower = error.lowercase()
    val authLike = listOf("auth", "login", "logged", "401", "credential", "token", "đăng nhập")
        .any { lower.contains(it) }
    return if (authLike) {
        "Chưa đăng nhập GitHub. Đăng nhập trong Cài đặt › GitHub rồi thử lại."
    } else {
        "Kiểm tra mạng và đăng nhập GitHub (Cài đặt › GitHub). Chi tiết: ${error.take(140)}"
    }
}

@Composable
private fun PullRequestListRow(
    pr: GitHubPrSummary,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val check = prCheckVisual(pr)
    val (stateColor, stateLabel) = prStateVisual(pr.state, pr.isDraft)
    val age = formatRelativeAge(pr.updatedAt).ifEmpty { pr.updatedAt.take(10) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.md))
            .background(if (selected) ElevatedSurface else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = pr.title,
                color = TextPrimary,
                fontSize = TextSize.body,
                lineHeight = 20.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            // Dòng phụ: #số · nhánh nguồn · thời gian cập nhật
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (pr.headRefName.isNotEmpty()) "#${pr.number} · " else "#${pr.number}",
                    color = TextMuted,
                    fontSize = TextSize.caption,
                    lineHeight = 16.sp,
                    maxLines = 1,
                    softWrap = false,
                )
                if (pr.headRefName.isNotEmpty()) {
                    Text(
                        text = pr.headRefName,
                        color = TextMuted,
                        fontSize = TextSize.caption,
                        lineHeight = 16.sp,
                        fontFamily = MonoFont,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
                if (age.isNotEmpty()) {
                    Text(
                        text = " · $age",
                        color = TextMuted,
                        fontSize = TextSize.caption,
                        lineHeight = 16.sp,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }

        Spacer(Modifier.width(8.dp))

        // Icon trạng thái CI + nhãn Mở / Nháp / Đã gộp / Đã đóng
        Row(
            modifier = Modifier.height(20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (check.icon != null) {
                LineIcon(check.icon, check.color, size = 14.dp, stroke = 2.dp)
                // Lỗi/đang chạy kèm chữ ngắn, không chỉ dựa vào màu icon (PR-6)
                if (pr.checkState == "failure" || pr.checkState == "pending") {
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = check.label,
                        color = TextSecondary,
                        fontSize = TextSize.caption,
                        lineHeight = 16.sp,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                Spacer(Modifier.width(6.dp))
            }
            Badge(stateLabel, color = stateColor)
        }
    }
}

private data class PrCheckVisual(
    val icon: String?,
    val color: Color,
    val label: String,
)

private fun prCheckVisual(pr: GitHubPrSummary): PrCheckVisual {
    return when (pr.checkState) {
        "success" -> PrCheckVisual(
            icon = Ic.CHECK,
            color = StatusGreen,
            label = if (pr.checksTotal > 0) "${pr.checksPassed}/${pr.checksTotal} đạt" else "CI đạt",
        )
        "failure" -> PrCheckVisual(
            icon = Ic.CLOSE,
            color = DangerRed,
            label = if (pr.checksFailed > 0) "${pr.checksFailed} lỗi" else "CI lỗi",
        )
        "pending" -> PrCheckVisual(
            icon = Ic.CLOCK,
            color = StatusAmber,
            label = if (pr.checksPending > 0) "${pr.checksPending} chờ" else "CI đang chạy",
        )
        else -> PrCheckVisual(icon = null, color = TextMuted, label = "")
    }
}

private fun prStateVisual(state: String, isDraft: Boolean): Pair<Color, String> {
    if (isDraft) return TextSecondary to "Nháp"
    return when (state.lowercase()) {
        "open" -> StatusGreen to "Mở"
        // Đã gộp là trạng thái kết thúc trung tính; accent chỉ dành cho hành động chính
        "merged" -> TextSecondary to "Đã gộp"
        "closed" -> DangerRed to "Đã đóng"
        else -> TextSecondary to state.lowercase()
    }
}

// ───────────────────────────── Cột phải: Chi tiết Pull Request ─────────────────────────────

@Composable
private fun PullRequestDetailRightPane(
    summary: GitHubPrSummary?,
    detail: GitHubPrDetail?,
    loading: Boolean,
    checkingOut: Boolean,
    showBackToList: Boolean,
    onBackToList: () -> Unit,
    onRefresh: () -> Unit,
    onCheckoutPr: () -> Unit,
    onOpenUrl: (String) -> Unit,
) {
    if (summary == null && loading) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            PrLoadingRow("Đang tải PR…")
        }
        return
    }

    val pr = detail?.summary ?: summary ?: return
    val (stateColor, stateLabel) = prStateVisual(pr.state, pr.isDraft)
    val check = prCheckVisual(pr)

    var detailTab by rememberSaveable(pr.number) { mutableStateOf("overview") } // "overview" | "checks" | "reviews" | "files"

    val checks = detail?.checks.orEmpty()
    val reviews = detail?.reviews.orEmpty()
    val comments = detail?.comments.orEmpty()
    val files = detail?.files.orEmpty()
    val bodyText = detail?.body.orEmpty()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBg),
    ) {
        // Thanh tiêu đề PR Detail
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 12.dp, top = 10.dp, bottom = 8.dp),
        ) {
            Row(verticalAlignment = Alignment.Top) {
                if (showBackToList) {
                    AppIconButton(Ic.BACK, onClick = onBackToList, contentDescription = "Về danh sách PR")
                    Spacer(Modifier.width(4.dp))
                }

                Text(
                    text = pr.title,
                    color = TextPrimary,
                    fontSize = TextSize.title,
                    lineHeight = 23.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(top = 10.dp),
                )

                Spacer(Modifier.width(8.dp))

                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (loading) {
                        Box(
                            modifier = Modifier.size(44.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            SpinningRing(color = TextMuted, size = 16.dp, stroke = 1.8.dp)
                        }
                    } else {
                        AppIconButton(Ic.REFRESH, onClick = onRefresh, contentDescription = "Tải lại PR")
                    }

                    // Nút "Mở trên GitHub" (theo SPEC_V4)
                    if (pr.url.isNotEmpty()) {
                        AppIconButton(Ic.EXTERNAL_LINK, onClick = { onOpenUrl(pr.url) }, contentDescription = "Mở trên GitHub")
                    }

                    Spacer(Modifier.width(4.dp))

                    // Nút Checkout PR
                    AppButton(
                        label = "Checkout",
                        onClick = onCheckoutPr,
                        icon = Ic.GIT_BRANCH,
                        loading = checkingOut,
                        compact = true,
                    )
                }
            }

            Spacer(Modifier.height(6.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                Badge(stateLabel, color = stateColor)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "#${pr.number}",
                    color = TextMuted,
                    fontSize = TextSize.caption,
                    maxLines = 1,
                    softWrap = false,
                )
                if (pr.headRefName.isNotEmpty()) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (pr.baseRefName.isNotEmpty()) "${pr.headRefName} → ${pr.baseRefName}" else pr.headRefName,
                        color = TextSecondary,
                        fontSize = TextSize.caption,
                        fontFamily = MonoFont,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
            }

            val byline = listOf(pr.author, formatRelativeAge(pr.updatedAt))
                .filter { it.isNotEmpty() }
                .joinToString(" · ")
            if (byline.isNotEmpty() || check.icon != null) {
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (byline.isNotEmpty()) {
                        Text(
                            text = byline,
                            color = TextMuted,
                            fontSize = TextSize.caption,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }
                    if (check.icon != null) {
                        if (byline.isNotEmpty()) Spacer(Modifier.width(12.dp))
                        LineIcon(check.icon, check.color, size = 14.dp, stroke = 2.dp)
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = check.label,
                            color = TextSecondary,
                            fontSize = TextSize.caption,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            // Các tab con trong PR Detail
            Row(modifier = Modifier.horizontalScroll(rememberScrollState())) {
                val reviewAndCommentCount = reviews.size + comments.size
                val tabs = listOf(
                    "overview" to "Tổng quan",
                    "checks" to prTabLabel("Kiểm tra CI", checks.size),
                    "reviews" to prTabLabel("Thảo luận", reviewAndCommentCount),
                    "files" to prTabLabel("Tệp thay đổi", files.size),
                )
                tabs.forEach { (id, label) ->
                    ChoiceChip(
                        label = label,
                        selected = detailTab == id,
                        onClick = { detailTab = id },
                    )
                }
            }
        }
        HDivider()

        // Nội dung chi tiết PR
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 760.dp)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                when (detailTab) {
                    "checks" -> PrChecksSection(checks = checks, onOpenUrl = onOpenUrl)
                    "reviews" -> PrReviewsAndCommentsSection(reviews = reviews, comments = comments)
                    "files" -> PrChangedFilesSection(files = files)
                    else -> {
                        // Mô tả PR (Markdown), kèm tóm tắt Checks và Reviews ngay trong Tổng quan
                        Column(Modifier.fillMaxWidth()) {
                            SectionHeader("Mô tả")
                            if (bodyText.isBlank()) {
                                Text(
                                    text = "PR này chưa có mô tả.",
                                    color = TextMuted,
                                    fontSize = TextSize.body,
                                )
                            } else {
                                MarkdownText(markdown = bodyText)
                            }
                        }
                        if (checks.isNotEmpty()) {
                            PrChecksSection(checks = checks, onOpenUrl = onOpenUrl)
                        }
                        if (reviews.isNotEmpty() || comments.isNotEmpty()) {
                            PrReviewsAndCommentsSection(reviews = reviews, comments = comments)
                        }
                    }
                }
            }
        }
    }
}

private fun prTabLabel(name: String, count: Int): String = if (count > 0) "$name ($count)" else name

@Composable
private fun PrChecksSection(
    checks: List<GitHubPrCheckItem>,
    onOpenUrl: (String) -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        SectionHeader(prTabLabel("Kiểm tra CI", checks.size))

        if (checks.isEmpty()) {
            Text(
                text = "Chưa có kiểm tra nào chạy trên PR này.",
                color = TextMuted,
                fontSize = TextSize.body,
            )
        } else {
            checks.forEach { ch ->
                val (icon, tint, stateLabel) = when (ch.stateKind) {
                    "success" -> Triple(Ic.CHECK, StatusGreen, "Đạt")
                    "failure" -> Triple(Ic.CLOSE, DangerRed, "Thất bại")
                    "pending" -> Triple(Ic.CLOCK, StatusAmber, "Đang chạy")
                    else -> Triple(Ic.MINUS, TextMuted, ch.conclusion.lowercase().ifEmpty { "bỏ qua" })
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 40.dp)
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LineIcon(icon, tint, size = 16.dp, stroke = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = if (ch.workflow.isNotEmpty()) "${ch.workflow} / ${ch.name}" else ch.name,
                            color = TextPrimary,
                            fontSize = TextSize.body,
                            lineHeight = 20.sp,
                        )
                        if (ch.description.isNotEmpty()) {
                            Text(
                                text = ch.description,
                                color = TextMuted,
                                fontSize = TextSize.caption,
                                lineHeight = 16.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = stateLabel,
                        color = TextMuted,
                        fontSize = TextSize.caption,
                        maxLines = 1,
                        softWrap = false,
                    )
                    if (ch.url.isNotEmpty()) {
                        AppIconButton(
                            icon = Ic.EXTERNAL_LINK,
                            onClick = { onOpenUrl(ch.url) },
                            iconSize = 16.dp,
                            contentDescription = "Mở kết quả kiểm tra ${ch.name}",
                        )
                    } else {
                        Spacer(Modifier.width(44.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun PrReviewsAndCommentsSection(
    reviews: List<GitHubPrReviewItem>,
    comments: List<GitHubPrCommentItem>,
) {
    Column(Modifier.fillMaxWidth()) {
        SectionHeader(prTabLabel("Thảo luận", reviews.size + comments.size))

        if (reviews.isEmpty() && comments.isEmpty()) {
            Text(
                text = "Chưa có đánh giá hay bình luận nào.",
                color = TextMuted,
                fontSize = TextSize.body,
            )
        }

        reviews.forEachIndexed { index, rev ->
            if (index > 0) HDivider(Modifier.padding(vertical = 12.dp))
            PrDiscussionBlock(
                author = rev.author,
                time = formatRelativeAge(rev.submittedAt).ifEmpty { rev.submittedAt.take(10) },
                body = rev.body,
                badge = when (rev.state.lowercase()) {
                    "approved" -> "Đã duyệt" to StatusGreen
                    "changes_requested" -> "Yêu cầu sửa" to DangerRed
                    "pending" -> "Đang soạn" to StatusAmber
                    else -> null
                },
            )
        }

        comments.forEachIndexed { index, c ->
            if (index > 0 || reviews.isNotEmpty()) HDivider(Modifier.padding(vertical = 12.dp))
            PrDiscussionBlock(
                author = c.author,
                time = formatRelativeAge(c.createdAt).ifEmpty { c.createdAt.take(10) },
                body = c.body,
                location = when {
                    c.path.isEmpty() -> ""
                    c.line != null -> "${c.path}:${c.line}"
                    else -> c.path
                },
            )
        }
    }
}

// Một đánh giá hoặc bình luận: tác giả + giờ ở trên, nội dung Markdown bên dưới, không khung
@Composable
private fun PrDiscussionBlock(
    author: String,
    time: String,
    body: String,
    badge: Pair<String, Color>? = null,
    location: String = "",
) {
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = author,
                color = TextPrimary,
                fontSize = TextSize.body,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (badge != null) {
                Spacer(Modifier.width(8.dp))
                Badge(badge.first, color = badge.second)
            }
            Spacer(Modifier.weight(1f))
            Text(
                text = time,
                color = TextMuted,
                fontSize = TextSize.caption,
                maxLines = 1,
                softWrap = false,
            )
        }
        if (location.isNotEmpty()) {
            Text(
                text = location,
                color = TextMuted,
                fontSize = TextSize.caption,
                lineHeight = 16.sp,
                fontFamily = MonoFont,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (body.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            MarkdownText(markdown = body)
        }
    }
}

@Composable
private fun PrChangedFilesSection(files: List<GitHubPrFileItem>) {
    Column(Modifier.fillMaxWidth()) {
        SectionHeader(prTabLabel("Tệp thay đổi", files.size))

        if (files.isEmpty()) {
            Text(
                text = "Không có tệp thay đổi.",
                color = TextMuted,
                fontSize = TextSize.body,
            )
        } else {
            files.forEach { f ->
                val icon = fileIconAndTintFor(f.path.substringAfterLast('/'), "file").first
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 36.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LineIcon(icon, TextSecondary, size = 16.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = f.path,
                        color = TextPrimary,
                        fontSize = TextSize.body,
                        fontFamily = MonoFont,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = "+${f.additions}",
                        color = StatusGreen,
                        fontSize = TextSize.caption,
                        fontFamily = MonoFont,
                        textAlign = TextAlign.End,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.widthIn(min = 40.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "−${f.deletions}",
                        color = DangerRed,
                        fontSize = TextSize.caption,
                        fontFamily = MonoFont,
                        textAlign = TextAlign.End,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.widthIn(min = 40.dp),
                    )
                }
            }
        }
    }
}

// ───────────────────────────── Form Tạo Pull Request từ nhánh hiện tại ─────────────────────────────

@Composable
private fun CreatePullRequestPane(
    currentBranch: String,
    prefillTitle: String,
    recentCommits: List<GitCommitEntry>,
    branches: List<GitBranchItem>,
    submitting: Boolean,
    // Nháp do panel giữ (rememberSaveable theo kho). null = người dùng chưa sửa, hiện giá trị gợi ý.
    titleInput: String?,
    onTitleInputChange: (String?) -> Unit,
    bodyInput: String?,
    onBodyInputChange: (String?) -> Unit,
    baseInput: String?,
    onBaseInputChange: (String?) -> Unit,
    isDraft: Boolean,
    onIsDraftChange: (Boolean) -> Unit,
    onSubmit: (title: String, body: String, base: String, draft: Boolean) -> Unit,
    onCancel: () -> Unit,
) {
    // Giá trị gợi ý tính lại theo dữ liệu mới tải; ô chưa sửa thì đi theo gợi ý,
    // ô đã sửa thì không bao giờ bị ghi đè (trước đây đổi prefill là mất tiêu đề đang gõ).
    val suggestedTitle = prefillTitle.ifEmpty { "feat: cập nhật trên nhánh $currentBranch" }
    val suggestedBody = remember(recentCommits) {
        if (recentCommits.size > 1) {
            recentCommits.take(5).joinToString("\n") { "- ${it.subject} (${it.shortHash})" }
        } else {
            ""
        }
    }
    val title = titleInput ?: suggestedTitle
    val body = bodyInput ?: suggestedBody

    // Nhánh đích chỉ lấy từ các nhánh có thật (PR-2); mặc định là nhánh remote mặc định
    // (origin/HEAD) hoặc main/master nếu có.
    val baseOptions = remember(branches, currentBranch) { prBaseBranchOptions(branches, currentBranch) }
    val baseBranch = baseInput ?: baseOptions.defaultBase
    val baseUnknown = baseOptions.known.isNotEmpty() &&
        baseBranch.trim().isNotEmpty() &&
        baseBranch.trim() !in baseOptions.known

    // Huỷ chỉ hỏi lại khi người dùng đã sửa tiêu đề hoặc mô tả so với gợi ý (PR-3)
    val hasEdits = (titleInput != null && titleInput != suggestedTitle) ||
        (bodyInput != null && bodyInput != suggestedBody)
    var showDiscardConfirm by rememberSaveable { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBg)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 20.dp),
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 760.dp)
                .fillMaxWidth(),
        ) {
            Text(
                text = "Tạo PR",
                color = TextPrimary,
                fontSize = TextSize.title,
                lineHeight = 23.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = "$currentBranch → ${baseBranch.ifBlank { "?" }}",
                color = TextMuted,
                fontSize = TextSize.caption,
                fontFamily = MonoFont,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            Spacer(Modifier.height(16.dp))

            // 1. Nhánh đích (Base branch)
            Row(
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AppTextField(
                    value = baseBranch,
                    onValueChange = { onBaseInputChange(it) },
                    modifier = Modifier.width(220.dp),
                    mono = true,
                    label = "Nhánh đích",
                    placeholder = "main",
                    error = if (baseUnknown) "Không thấy nhánh này trong kho" else null,
                )

                if (baseOptions.chips.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .padding(top = 25.dp) // ngang hàng ô nhập, dưới nhãn (19sp + 6dp)
                            .heightIn(min = 44.dp)
                            .horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        baseOptions.chips.forEach { brName ->
                            ChoiceChip(
                                label = brName,
                                selected = baseBranch.trim() == brName,
                                onClick = { onBaseInputChange(brName) },
                                mono = true,
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            // 2. Tiêu đề PR (điền sẵn từ commit cuối theo SPEC_V4)
            AppTextField(
                value = title,
                onValueChange = { onTitleInputChange(it) },
                modifier = Modifier.fillMaxWidth(),
                label = "Tiêu đề",
                placeholder = "Tiêu đề PR",
            )
            if (prefillTitle.isNotEmpty() && title != prefillTitle) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    AppButton(
                        label = "Dùng tiêu đề commit cuối",
                        onClick = { onTitleInputChange(prefillTitle) },
                        kind = ButtonKind.Ghost,
                        compact = true,
                    )
                }
            }

            Spacer(Modifier.height(16.dp))

            // 3. Mô tả PR (Body)
            AppTextField(
                value = body,
                onValueChange = { onBodyInputChange(it) },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 270.dp),
                label = "Mô tả",
                placeholder = "Tóm tắt các thay đổi chính",
                singleLine = false,
                minHeight = 120.dp,
            )
            if (recentCommits.isNotEmpty()) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    AppButton(
                        label = "Chèn danh sách commit",
                        onClick = {
                            val summaryLines = recentCommits.take(6).joinToString("\n") { "- ${it.subject} (${it.shortHash})" }
                            onBodyInputChange(if (body.isBlank()) summaryLines else "$body\n\n$summaryLines")
                        },
                        kind = ButtonKind.Ghost,
                        icon = Ic.PLUS,
                        compact = true,
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            // 4. Tuỳ chọn Draft PR: biểu mẫu áp dụng khi bấm Tạo nên dùng ô đánh dấu, không dùng công tắc
            AppCheckbox(
                checked = isDraft,
                onCheckedChange = onIsDraftChange,
                label = "Tạo dưới dạng bản nháp",
                hint = "PR chưa sẵn sàng để gộp.",
            )

            Spacer(Modifier.height(16.dp))

            // 5. Nút Huỷ & Tạo Pull Request
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AppButton(
                    label = "Huỷ",
                    onClick = { if (hasEdits) showDiscardConfirm = true else onCancel() },
                    kind = ButtonKind.Ghost,
                    enabled = !submitting,
                )
                AppButton(
                    label = if (submitting) "Đang tạo PR…" else "Tạo PR",
                    onClick = { onSubmit(title.trim(), body, baseBranch.trim(), isDraft) },
                    kind = ButtonKind.Primary,
                    icon = Ic.GIT_PR,
                    enabled = title.trim().isNotEmpty() && baseBranch.trim().isNotEmpty(),
                    loading = submitting,
                )
            }
        }
    }

    if (showDiscardConfirm) {
        ConfirmActionDialog(
            title = "Bỏ PR đang soạn?",
            message = "Tiêu đề và mô tả bạn vừa sửa sẽ mất.",
            confirmLabel = "Bỏ nháp",
            isDanger = true,
            onConfirm = {
                showDiscardConfirm = false
                onCancel()
            },
            onDismiss = { showDiscardConfirm = false },
        )
    }
}

private data class PrBaseBranchOptions(
    /** Tên nhánh có thật (đã bỏ tiền tố origin/), để kiểm tra ô nhập. */
    val known: Set<String>,
    /** Tối đa 6 chip, nhánh mặc định đứng đầu. */
    val chips: List<String>,
    val defaultBase: String,
)

private fun prBaseBranchOptions(branches: List<GitBranchItem>, currentBranch: String): PrBaseBranchOptions {
    fun clean(name: String): String = name.trim()
        .removePrefix("* ")
        .removePrefix("remotes/")
        .removePrefix("origin/")

    // `git branch -a` có dòng "origin/HEAD -> origin/main": đó là nhánh mặc định của remote
    val remoteDefault = branches
        .map { it.name }
        .firstOrNull { it.contains("HEAD") && it.contains("->") }
        ?.substringAfter("->")
        ?.let { clean(it) }
        ?.takeIf { it.isNotBlank() }

    val names = branches
        .map { clean(it.name) }
        .filter { it.isNotBlank() && !it.contains("HEAD") && !it.contains(" ") }
        .distinct()
    val known = (names + listOfNotNull(remoteDefault)).toSet()
    val candidates = names.filter { it != currentBranch }

    val defaultBase = remoteDefault?.takeIf { it != currentBranch }
        ?: listOf("main", "master", "develop").firstOrNull { it in candidates }
        ?: candidates.firstOrNull()
        // Chưa có danh sách nhánh (đang tải): đoán "main" như trước, ô nhập vẫn sửa được
        ?: if (known.isEmpty()) "main" else ""

    val preferred = listOfNotNull(defaultBase.takeIf { it.isNotEmpty() && it in candidates }) +
        listOf("main", "master", "develop").filter { it in candidates }
    val chips = (preferred + candidates).distinct().take(6)
    return PrBaseBranchOptions(known = known, chips = chips, defaultBase = defaultBase)
}

@Composable
private fun EmptyPullRequestSelection(onOpenCreatePr: () -> Unit) {
    EmptyState(
        title = "Chọn một PR để xem",
        icon = Ic.GIT_PR,
        modifier = Modifier.fillMaxSize(),
        action = {
            AppButton("Tạo PR", onClick = onOpenCreatePr, icon = Ic.PLUS)
        },
    )
}

/** Giới hạn ký tự mỗi ô nháp PR khi ghi vào Bundle (rememberSaveable); bản trong bộ nhớ không bị cắt. */
private const val PR_DRAFT_SAVE_LIMIT = 8_000

private val CappedDraftSaver: Saver<String?, String> = Saver(
    save = { it?.take(PR_DRAFT_SAVE_LIMIT) },
    restore = { it },
)
