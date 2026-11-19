package vn.trungthanh.turboandroid

import android.content.Intent
import android.net.Uri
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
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

    var prList by remember { mutableStateOf<List<GitHubPrSummary>>(emptyList()) }
    var loadingList by remember { mutableStateOf(false) }
    var filterOpenOnly by rememberSaveable { mutableStateOf(true) }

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
                onErrorNotice("Không tải được danh sách Pull Request: ${err.message}")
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
                if (created.job != null) {
                    onOpenJob(created.job, "Tạo Pull Request (${currentBranch.ifEmpty { "HEAD" }} → $baseBranch)")
                } else {
                    onStatusNotice("Đã tạo Pull Request thành công")
                    loadPrList(autoSelectFirst = true)
                    if (created.number != null) {
                        loadPrDetail(created.number)
                    }
                }
            }.onFailure { err ->
                onErrorNotice("Tạo Pull Request thất bại: ${err.message}")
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
                totalCount = prList.size,
                loading = loadingList,
                filterOpenOnly = filterOpenOnly,
                currentBranch = currentBranch,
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
                            onSubmit = { title, body, base, draft ->
                                performCreatePr(title, body, base, draft)
                            },
                            onCancel = {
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
                        EmptyPullRequestSelectionCard(
                            currentBranch = currentBranch.ifEmpty { "HEAD" },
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
    totalCount: Int,
    loading: Boolean,
    filterOpenOnly: Boolean,
    currentBranch: String,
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
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        // Nút Tạo PR từ nhánh hiện tại
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(38.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(if (isCreatingPr) ElevatedSurface else ClaudeAmber)
                .border(
                    1.dp,
                    ClaudeAmber,
                    RoundedCornerShape(10.dp),
                )
                .clickable(onClick = onOpenCreatePrForm)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            LineIcon(
                d = Ic.PLUS,
                color = if (isCreatingPr) ClaudeAmber else Color(0xFF0B0C0E),
                size = 14.dp,
                stroke = 2.2.dp,
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = "Tạo PR từ nhánh ${currentBranch.ifEmpty { "hiện tại" }}",
                color = if (isCreatingPr) ClaudeAmber else Color(0xFF0B0C0E),
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Spacer(Modifier.height(10.dp))

        // Thanh lọc Mở / Tất cả + nút Làm mới
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "PULL REQUEST (${prs.size}/$totalCount)",
                color = TextMuted,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.5.sp,
                style = TextStyle(fontFeatureSettings = "tnum"),
                modifier = Modifier.weight(1f),
            )

            Row(
                modifier = Modifier
                    .height(26.dp)
                    .surfaceCard(
                        radius = 7.dp,
                        bg = if (filterOpenOnly) ClaudeAmber.copy(alpha = 0.16f) else CardSurface,
                        borderColor = if (filterOpenOnly) ClaudeAmber.copy(alpha = 0.45f) else Hairline,
                    )
                    .clickable(onClick = onToggleFilterOpen)
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (filterOpenOnly) "Đang mở" else "Tất cả",
                    color = if (filterOpenOnly) ClaudeAmber else TextSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            Spacer(Modifier.width(6.dp))

            Box(
                modifier = Modifier
                    .size(26.dp)
                    .surfaceCard(radius = 7.dp, bg = CardSurface)
                    .clickable(onClick = onRefresh),
                contentAlignment = Alignment.Center,
            ) {
                if (loading) {
                    SpinningRing(color = ClaudeAmber, size = 12.dp, stroke = 1.6.dp)
                } else {
                    LineIcon(Ic.REFRESH, TextSecondary, size = 13.dp)
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        if (loading && prs.isEmpty()) {
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                SpinningRing(color = ClaudeAmber, size = 15.dp)
                Spacer(Modifier.width(8.dp))
                Text("Đang tải danh sách PR từ GitHub…", color = TextSecondary, fontSize = 12.sp)
            }
        } else if (prs.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(16.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    LineIcon(Ic.GIT_PR, TextMuted, size = 24.dp)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = if (filterOpenOnly) "Chưa có Pull Request nào đang mở" else "Không tìm thấy Pull Request nào",
                        color = TextSecondary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Bấm nút Tạo PR ở trên để mở Pull Request từ nhánh $currentBranch.",
                        color = TextMuted,
                        fontSize = 11.5.sp,
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(bottom = 12.dp),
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
private fun PullRequestListRow(
    pr: GitHubPrSummary,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val (checkColor, checkLabel) = prCheckVisual(pr)
    val (stateColor, stateLabel) = prStateVisual(pr.state, pr.isDraft)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .surfaceCard(
                radius = 11.dp,
                bg = if (selected) ElevatedSurface else CardSurface,
                borderColor = if (selected) ClaudeAmber.copy(alpha = 0.55f) else Hairline,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 9.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // Số PR (#42)
            Text(
                text = "#${pr.number}",
                color = ClaudeAmber,
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                style = TextStyle(fontFeatureSettings = "tnum"),
            )

            Spacer(Modifier.width(7.dp))

            // Nhãn trạng thái Mở / Nháp / Đã gộp / Đã đóng
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(5.dp))
                    .background(stateColor.copy(alpha = 0.15f))
                    .padding(horizontal = 6.dp, vertical = 1.5.dp),
            ) {
                Text(
                    text = stateLabel,
                    color = stateColor,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                )
            }

            Spacer(Modifier.width(8.dp))

            // Chấm trạng thái CI Check (Check status dot theo SPEC_V4)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(5.dp))
                    .background(CodeSurface)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            ) {
                StatusDot(color = checkColor, size = 7.dp)
                Spacer(Modifier.width(5.dp))
                Text(
                    text = checkLabel,
                    color = checkColor,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
            }

            Spacer(Modifier.weight(1f))

            Text(
                text = formatRelativeAge(pr.updatedAt).ifEmpty { pr.updatedAt.take(10) },
                color = TextMuted,
                fontSize = 10.5.sp,
                fontFamily = FontFamily.Monospace,
            )
        }

        Spacer(Modifier.height(5.dp))

        Text(
            text = pr.title,
            color = TextPrimary,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )

        if (pr.headRefName.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                LineIcon(Ic.GIT_BRANCH, TextMuted, size = 12.dp)
                Spacer(Modifier.width(4.dp))
                Text(
                    text = buildString {
                        append(pr.headRefName)
                        if (pr.baseRefName.isNotEmpty()) append(" → ${pr.baseRefName}")
                        if (pr.author.isNotEmpty()) append(" · @${pr.author}")
                    },
                    color = TextMuted,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private fun prCheckVisual(pr: GitHubPrSummary): Pair<Color, String> {
    return when (pr.checkState) {
        "success" -> {
            val lbl = if (pr.checksTotal > 0) "${pr.checksPassed}/${pr.checksTotal} đạt" else "CI đạt"
            StatusGreen to lbl
        }
        "failure" -> {
            val lbl = if (pr.checksFailed > 0) "${pr.checksFailed} lỗi" else "CI lỗi"
            DangerRed to lbl
        }
        "pending" -> {
            val lbl = if (pr.checksPending > 0) "${pr.checksPending} chờ" else "Đang chạy"
            StatusAmber to lbl
        }
        else -> TextMuted to "Không check"
    }
}

private fun prStateVisual(state: String, isDraft: Boolean): Pair<Color, String> {
    if (isDraft) return TextSecondary to "Nháp"
    return when (state.uppercase()) {
        "OPEN" -> StatusGreen to "Mở"
        "MERGED" -> Color(0xFFA78BFA) to "Đã gộp"
        "CLOSED" -> DangerRed to "Đã đóng"
        else -> ClaudeAmber to state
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
            Row(verticalAlignment = Alignment.CenterVertically) {
                SpinningRing(color = ClaudeAmber, size = 18.dp)
                Spacer(Modifier.width(10.dp))
                Text("Đang tải chi tiết Pull Request…", color = TextSecondary, fontSize = 13.sp)
            }
        }
        return
    }

    val pr = detail?.summary ?: summary ?: return
    val (stateColor, stateLabel) = prStateVisual(pr.state, pr.isDraft)
    val (checkColor, checkLabel) = prCheckVisual(pr)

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
                .background(CardSurface)
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (showBackToList) {
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .surfaceCard(radius = 8.dp, bg = PanelBg)
                            .clickable(onClick = onBackToList),
                        contentAlignment = Alignment.Center,
                    ) {
                        LineIcon(Ic.BACK, TextPrimary, size = 15.dp)
                    }
                    Spacer(Modifier.width(8.dp))
                }

                Text(
                    text = "#${pr.number}",
                    color = ClaudeAmber,
                    fontSize = 16.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(stateColor.copy(alpha = 0.16f))
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = stateLabel,
                        color = stateColor,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(CodeSurface)
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                ) {
                    StatusDot(checkColor, size = 7.dp)
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = checkLabel,
                        color = checkColor,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                    )
                }

                Spacer(Modifier.weight(1f))

                // Nút Checkout PR
                Row(
                    modifier = Modifier
                        .height(32.dp)
                        .surfaceCard(radius = 8.dp, bg = PanelBg)
                        .clickable(enabled = !checkingOut, onClick = onCheckoutPr)
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (checkingOut) {
                        SpinningRing(color = ClaudeAmber, size = 13.dp, stroke = 1.8.dp)
                    } else {
                        LineIcon(Ic.GIT_BRANCH, ClaudeAmber, size = 14.dp)
                    }
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = "Checkout PR",
                        color = TextPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }

                Spacer(Modifier.width(6.dp))

                // Nút "Mở trên GitHub" (theo SPEC_V4)
                if (pr.url.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .height(32.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(ClaudeAmber)
                            .clickable { onOpenUrl(pr.url) }
                            .padding(horizontal = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LineIcon(Ic.EXTERNAL_LINK, Color(0xFF0B0C0E), size = 13.dp, stroke = 2.1.dp)
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = "Mở trên GitHub",
                            color = Color(0xFF0B0C0E),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                }

                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .surfaceCard(radius = 8.dp, bg = PanelBg)
                        .clickable(onClick = onRefresh),
                    contentAlignment = Alignment.Center,
                ) {
                    if (loading) {
                        SpinningRing(color = ClaudeAmber, size = 13.dp)
                    } else {
                        LineIcon(Ic.REFRESH, TextSecondary, size = 14.dp)
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            Text(
                text = pr.title,
                color = TextPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
            )

            Spacer(Modifier.height(4.dp))

            Text(
                text = buildString {
                    if (pr.headRefName.isNotEmpty()) append("Nhánh: ${pr.headRefName}")
                    if (pr.baseRefName.isNotEmpty()) append(" → ${pr.baseRefName}")
                    if (pr.author.isNotEmpty()) append(" · Tác giả: @${pr.author}")
                    if (pr.updatedAt.isNotEmpty()) append(" · Cập nhật: ${formatRelativeAge(pr.updatedAt)}")
                },
                color = TextMuted,
                fontSize = 11.5.sp,
                fontFamily = FontFamily.Monospace,
            )

            Spacer(Modifier.height(10.dp))

            // Các tab con trong PR Detail
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val reviewAndCommentCount = reviews.size + comments.size
                val tabs = listOf(
                    "overview" to "Tổng quan & Mô tả",
                    "checks" to "Kiểm tra CI (${checks.size})",
                    "reviews" to "Đánh giá & Bình luận ($reviewAndCommentCount)",
                    "files" to "Tệp thay đổi (${files.size})",
                )
                tabs.forEach { (id, label) ->
                    val active = detailTab == id
                    Box(
                        modifier = Modifier
                            .height(30.dp)
                            .surfaceCard(
                                radius = 8.dp,
                                bg = if (active) ClaudeAmber.copy(alpha = 0.16f) else PanelBg,
                                borderColor = if (active) ClaudeAmber.copy(alpha = 0.5f) else Hairline,
                            )
                            .clickable { detailTab = id }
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
        }
        HDivider()

        // Nội dung chi tiết PR
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (detailTab == "overview" || detailTab == " description") {
                // 1. Mô tả PR (Markdown)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .surfaceCard(radius = 13.dp, bg = CardSurface)
                        .padding(16.dp),
                ) {
                    Text(
                        text = "MÔ TẢ PULL REQUEST",
                        color = TextMuted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.5.sp,
                    )
                    Spacer(Modifier.height(8.dp))
                    if (bodyText.isBlank()) {
                        Text(
                            text = "(Pull Request này không có nội dung mô tả)",
                            color = TextMuted,
                            fontSize = 13.sp,
                        )
                    } else {
                        MarkdownText(
                            markdown = bodyText,
                            fontSize = 14.sp,
                            lineHeight = 21.sp,
                        )
                    }
                }

                // Hiển thị tóm tắt nhanh Checks và Reviews ngay trong Tổng quan
                if (checks.isNotEmpty()) {
                    PrChecksSectionCard(checks = checks, onOpenUrl = onOpenUrl)
                }
                if (reviews.isNotEmpty() || comments.isNotEmpty()) {
                    PrReviewsAndCommentsSectionCard(reviews = reviews, comments = comments)
                }
            } else if (detailTab == "checks") {
                PrChecksSectionCard(checks = checks, onOpenUrl = onOpenUrl)
            } else if (detailTab == "reviews") {
                PrReviewsAndCommentsSectionCard(reviews = reviews, comments = comments)
            } else if (detailTab == "files") {
                PrChangedFilesSectionCard(files = files)
            }
        }
    }
}

@Composable
private fun PrChecksSectionCard(
    checks: List<GitHubPrCheckItem>,
    onOpenUrl: (String) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .surfaceCard(radius = 13.dp, bg = CardSurface)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = "KIỂM TRA CI / STATUS CHECKS (${checks.size})",
            color = TextMuted,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.5.sp,
        )

        if (checks.isEmpty()) {
            Text(
                text = "Chưa có status check hoặc workflow CI nào trên PR này.",
                color = TextMuted,
                fontSize = 13.sp,
            )
        } else {
            checks.forEach { ch ->
                val (dotColor, badgeText) = when (ch.stateKind) {
                    "success" -> StatusGreen to "ĐẠT"
                    "failure" -> DangerRed to "THẤT BẠI"
                    "pending" -> StatusAmber to "ĐANG CHẠY"
                    else -> TextMuted to (ch.conclusion.ifEmpty { "BỎ QUA" })
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .surfaceCard(radius = 10.dp, bg = CodeSurface)
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StatusDot(dotColor, size = 8.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = if (ch.workflow.isNotEmpty()) "${ch.workflow} / ${ch.name}" else ch.name,
                            color = TextPrimary,
                            fontSize = 13.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                        )
                        if (ch.description.isNotEmpty()) {
                            Text(
                                text = ch.description,
                                color = TextMuted,
                                fontSize = 11.5.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(5.dp))
                            .background(dotColor.copy(alpha = 0.16f))
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = badgeText,
                            color = dotColor,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    if (ch.url.isNotEmpty()) {
                        Spacer(Modifier.width(8.dp))
                        Box(
                            modifier = Modifier
                                .height(26.dp)
                                .surfaceCard(radius = 6.dp, bg = CardSurface)
                                .clickable { onOpenUrl(ch.url) }
                                .padding(horizontal = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "Chi tiết ↗",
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

@Composable
private fun PrReviewsAndCommentsSectionCard(
    reviews: List<GitHubPrReviewItem>,
    comments: List<GitHubPrCommentItem>,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .surfaceCard(radius = 13.dp, bg = CardSurface)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = "ĐÁNH GIÁ & BÌNH LUẬN (${reviews.size + comments.size})",
            color = TextMuted,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.5.sp,
        )

        if (reviews.isEmpty() && comments.isEmpty()) {
            Text(
                text = "Chưa có đánh giá (review) hoặc bình luận nào trên PR này.",
                color = TextMuted,
                fontSize = 13.sp,
            )
        }

        reviews.forEach { rev ->
            val (revColor, revLabel) = when (rev.state.uppercase()) {
                "APPROVED" -> StatusGreen to "ĐÃ DUYỆT"
                "CHANGES_REQUESTED" -> DangerRed to "YÊU CẦU SỬA"
                "PENDING" -> StatusAmber to "ĐANG SOẠN"
                else -> ClaudeAmber to "ĐÁNH GIÁ"
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .surfaceCard(
                        radius = 10.dp,
                        bg = CodeSurface,
                        borderColor = revColor.copy(alpha = 0.4f),
                    )
                    .padding(12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LineIcon(Ic.USER, revColor, size = 14.dp)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "@${rev.author}",
                        color = TextPrimary,
                        fontSize = 12.5.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(5.dp))
                            .background(revColor.copy(alpha = 0.16f))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = revLabel,
                            color = revColor,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = formatRelativeAge(rev.submittedAt).ifEmpty { rev.submittedAt.take(10) },
                        color = TextMuted,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                }
                if (rev.body.isNotBlank()) {
                    Spacer(Modifier.height(7.dp))
                    MarkdownText(
                        markdown = rev.body,
                        fontSize = 13.5.sp,
                        lineHeight = 20.sp,
                    )
                }
            }
        }

        comments.forEach { c ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .surfaceCard(radius = 10.dp, bg = CodeSurface)
                    .padding(12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LineIcon(Ic.CHAT, GeminiBlue, size = 14.dp)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "@${c.author}",
                        color = TextPrimary,
                        fontSize = 12.5.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                    )
                    if (c.path.isNotEmpty()) {
                        Spacer(Modifier.width(8.dp))
                        val loc = if (c.line != null) "${c.path}:${c.line}" else c.path
                        Text(
                            text = loc,
                            color = ClaudeAmber,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    } else {
                        Spacer(Modifier.weight(1f))
                    }
                    Text(
                        text = formatRelativeAge(c.createdAt).ifEmpty { c.createdAt.take(10) },
                        color = TextMuted,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                }
                Spacer(Modifier.height(7.dp))
                MarkdownText(
                    markdown = c.body,
                    fontSize = 13.5.sp,
                    lineHeight = 20.sp,
                )
            }
        }
    }
}

@Composable
private fun PrChangedFilesSectionCard(files: List<GitHubPrFileItem>) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .surfaceCard(radius = 13.dp, bg = CardSurface)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = "TỆP THAY ĐỔI TRONG PR (${files.size})",
            color = TextMuted,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.5.sp,
        )

        if (files.isEmpty()) {
            Text(
                text = "Không có danh sách tệp thay đổi.",
                color = TextMuted,
                fontSize = 13.sp,
            )
        } else {
            files.forEach { f ->
                val (ic, tint) = fileIconAndTintFor(f.path.substringAfterLast('/'), "file")
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .surfaceCard(radius = 9.dp, bg = CodeSurface)
                        .padding(horizontal = 11.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LineIcon(ic, tint, size = 14.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = f.path,
                        color = TextPrimary,
                        fontSize = 12.5.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "+${f.additions}",
                        color = StatusGreen,
                        fontSize = 11.5.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "-${f.deletions}",
                        color = DangerRed,
                        fontSize = 11.5.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        style = TextStyle(fontFeatureSettings = "tnum"),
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
    onSubmit: (title: String, body: String, base: String, draft: Boolean) -> Unit,
    onCancel: () -> Unit,
) {
    var title by rememberSaveable(currentBranch, prefillTitle) {
        mutableStateOf(prefillTitle.ifEmpty { "feat: cập nhật trên nhánh $currentBranch" })
    }
    var baseBranch by rememberSaveable { mutableStateOf("main") }
    var body by rememberSaveable(currentBranch) {
        mutableStateOf(
            if (recentCommits.size > 1) {
                recentCommits.take(5).joinToString("\n") { "- ${it.subject} (${it.shortHash})" }
            } else {
                ""
            },
        )
    }
    var isDraft by rememberSaveable { mutableStateOf(false) }

    val candidateBaseBranches = remember(branches, currentBranch) {
        val names = branches
            .map { it.name.removePrefix("origin/").removePrefix("remotes/origin/") }
            .filter { it.isNotBlank() && it != currentBranch && !it.contains("HEAD") }
            .distinct()
        (listOf("main", "master", "develop") + names).distinct().take(6)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBg)
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 640.dp)
                .surfaceCard(radius = 16.dp, bg = CardSurface)
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconTile(Ic.GIT_PR, ClaudeAmber, boxSize = 40.dp, radius = 11.dp, iconSize = 20.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "Tạo Pull Request mới",
                        color = TextPrimary,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "Nhánh hiện tại (head): $currentBranch → Nhánh đích (base): $baseBranch",
                        color = ClaudeAmber,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            }

            HDivider()

            // 1. Nhánh đích (Base branch)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "NHÁNH ĐÍCH (BASE BRANCH)",
                    color = TextMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.5.sp,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .width(180.dp)
                            .height(40.dp)
                            .surfaceCard(radius = 10.dp, bg = CodeSurface)
                            .padding(horizontal = 12.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        BasicTextField(
                            value = baseBranch,
                            onValueChange = { baseBranch = it },
                            singleLine = true,
                            textStyle = TextStyle(
                                color = TextPrimary,
                                fontSize = 13.5.sp,
                                fontFamily = FontFamily.Monospace,
                            ),
                            cursorBrush = SolidColor(ClaudeAmber),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        candidateBaseBranches.forEach { brName ->
                            val selected = baseBranch == brName
                            Box(
                                modifier = Modifier
                                    .height(30.dp)
                                    .surfaceCard(
                                        radius = 8.dp,
                                        bg = if (selected) ClaudeAmber.copy(alpha = 0.16f) else PanelBg,
                                        borderColor = if (selected) ClaudeAmber.copy(alpha = 0.5f) else Hairline,
                                    )
                                    .clickable { baseBranch = brName }
                                    .padding(horizontal = 9.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = brName,
                                    color = if (selected) ClaudeAmber else TextSecondary,
                                    fontSize = 11.5.sp,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                }
            }

            // 2. Tiêu đề PR (điền sẵn từ commit cuối theo SPEC_V4)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "TIÊU ĐỀ PULL REQUEST (ĐIỀN SẴN TỪ COMMIT CUỐI)",
                        color = TextMuted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.5.sp,
                        modifier = Modifier.weight(1f),
                    )
                    if (prefillTitle.isNotEmpty() && title != prefillTitle) {
                        Text(
                            text = "Lấy lại tiêu đề commit cuối",
                            color = ClaudeAmber,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.clickable { title = prefillTitle },
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp)
                        .surfaceCard(
                            radius = 10.dp,
                            bg = CodeSurface,
                            borderColor = if (title.isNotBlank()) ClaudeAmber.copy(alpha = 0.45f) else Hairline,
                        )
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (title.isEmpty()) {
                        Text(
                            text = "Nhập tiêu đề Pull Request…",
                            color = TextMuted,
                            fontSize = 13.5.sp,
                        )
                    }
                    BasicTextField(
                        value = title,
                        onValueChange = { title = it },
                        singleLine = true,
                        textStyle = TextStyle(
                            color = TextPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                        ),
                        cursorBrush = SolidColor(ClaudeAmber),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            // 3. Mô tả PR (Body)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "MÔ TẢ CHI TIẾT (MARKDOWN)",
                        color = TextMuted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.5.sp,
                        modifier = Modifier.weight(1f),
                    )
                    if (recentCommits.isNotEmpty()) {
                        Text(
                            text = "+ Chèn danh sách commit",
                            color = ClaudeAmber,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.clickable {
                                val summaryLines = recentCommits.take(6).joinToString("\n") { "- ${it.subject} (${it.shortHash})" }
                                body = if (body.isBlank()) summaryLines else "$body\n\n$summaryLines"
                            },
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 120.dp, max = 240.dp)
                        .surfaceCard(radius = 10.dp, bg = CodeSurface)
                        .padding(12.dp),
                ) {
                    if (body.isEmpty()) {
                        Text(
                            text = "Tóm tắt các thay đổi chính trong Pull Request này…",
                            color = TextMuted,
                            fontSize = 13.sp,
                        )
                    }
                    BasicTextField(
                        value = body,
                        onValueChange = { body = it },
                        textStyle = TextStyle(
                            color = TextPrimary,
                            fontSize = 13.5.sp,
                            lineHeight = 19.sp,
                            fontFamily = FontFamily.Monospace,
                        ),
                        cursorBrush = SolidColor(ClaudeAmber),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            // 4. Tuỳ chọn Draft PR
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .surfaceCard(radius = 10.dp, bg = PanelBg)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "Bản nháp (Draft Pull Request)",
                        color = TextPrimary,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "Đánh dấu PR chưa sẵn sàng để gộp ngay",
                        color = TextMuted,
                        fontSize = 11.5.sp,
                    )
                }
                AppSwitch(
                    checked = isDraft,
                    onCheckedChange = { isDraft = it },
                )
            }

            // 5. Nút Huỷ & Tạo Pull Request
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .height(42.dp)
                        .surfaceCard(radius = 11.dp, bg = PanelBg)
                        .clickable(onClick = onCancel)
                        .padding(horizontal = 18.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Huỷ",
                        color = TextSecondary,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }

                val canCreate = title.trim().isNotEmpty() && baseBranch.trim().isNotEmpty() && !submitting
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(42.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(if (canCreate) ClaudeAmber else PanelBg)
                        .clickable(enabled = canCreate) {
                            onSubmit(title.trim(), body, baseBranch.trim(), isDraft)
                        },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    if (submitting) {
                        SpinningRing(color = Color(0xFF0B0C0E), size = 15.dp, stroke = 2.dp)
                        Spacer(Modifier.width(8.dp))
                    } else {
                        LineIcon(
                            d = Ic.GIT_PR,
                            color = if (canCreate) Color(0xFF0B0C0E) else TextMuted,
                            size = 16.dp,
                        )
                        Spacer(Modifier.width(7.dp))
                    }
                    Text(
                        text = if (submitting) "Đang tạo PR…" else "Tạo Pull Request",
                        color = if (canCreate) Color(0xFF0B0C0E) else TextMuted,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptyPullRequestSelectionCard(
    currentBranch: String,
    onOpenCreatePr: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 440.dp)
                .surfaceCard(bg = CardSurface)
                .padding(22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            IconTile(Ic.GIT_PR, ClaudeAmber, boxSize = 44.dp, radius = 12.dp, iconSize = 22.dp)
            Spacer(Modifier.height(12.dp))
            Text(
                text = "Chọn một Pull Request hoặc tạo mới",
                color = TextPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "Xem mô tả Markdown, trạng thái CI check, đánh giá review, checkout nhánh PR hoặc tạo Pull Request trực tiếp từ nhánh $currentBranch.",
                color = TextSecondary,
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
            )
            Spacer(Modifier.height(14.dp))
            Row(
                modifier = Modifier
                    .height(38.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(ClaudeAmber)
                    .clickable(onClick = onOpenCreatePr)
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LineIcon(Ic.PLUS, Color(0xFF0B0C0E), size = 14.dp, stroke = 2.2.dp)
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "Tạo Pull Request từ nhánh $currentBranch",
                    color = Color(0xFF0B0C0E),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}
