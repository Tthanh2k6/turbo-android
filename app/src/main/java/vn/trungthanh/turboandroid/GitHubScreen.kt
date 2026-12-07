package vn.trungthanh.turboandroid

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun GitHubScreen(
    daemonUrl: String,
    daemonToken: String,
    refreshTrigger: Int = 0,
    onOpenJob: (job: JobStatus, title: String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    // null = chưa biết (đang kiểm tra lần đầu hoặc lần đầu lỗi): không vẽ trạng thái giả (GH-1)
    var status by remember { mutableStateOf<GitHubStatus?>(null) }
    // null = chưa sửa, hiện giá trị đang lưu; khác null = người dùng đã gõ, tải lại không ghi đè
    var gitNameEdit by rememberSaveable { mutableStateOf<String?>(null) }
    var gitEmailEdit by rememberSaveable { mutableStateOf<String?>(null) }
    var emailFocused by remember { mutableStateOf(false) }
    var emailTouched by rememberSaveable { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var savingGit by remember { mutableStateOf(false) }
    var busyAuth by remember { mutableStateOf(false) }
    var showConfirmLogout by rememberSaveable { mutableStateOf(false) }
    var errorNotice by remember { mutableStateOf<String?>(null) }
    var statusNotice by remember { mutableStateOf<String?>(null) }
    var savedNotice by remember { mutableStateOf<String?>(null) }
    // Tăng mỗi lần đặt thông báo: hai thông báo trùng chữ vẫn chạy lại bộ đếm 4 giây
    var statusNoticeSeq by remember { mutableIntStateOf(0) }
    var savedNoticeSeq by remember { mutableIntStateOf(0) }

    fun loadGitHubStatus() {
        loading = true
        errorNotice = null
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.fetchGitHub(daemonUrl, daemonToken)
            }
            loading = false
            res.onSuccess { gh ->
                status = gh
                // Ô đã sửa trùng giá trị mới thì coi như chưa sửa
                if (gitNameEdit == gh.gitName) gitNameEdit = null
                if (gitEmailEdit == gh.gitEmail) gitEmailEdit = null
            }.onFailure { err ->
                errorNotice = "Không tải được trạng thái GitHub: ${err.message}"
            }
        }
    }

    LaunchedEffect(daemonUrl, daemonToken, refreshTrigger) {
        loadGitHubStatus()
    }

    fun startLoginJob() {
        if (busyAuth) return
        busyAuth = true
        errorNotice = null
        statusNotice = null
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.loginGitHub(daemonUrl, daemonToken)
            }
            busyAuth = false
            res.onSuccess { job ->
                onOpenJob(job, "Đăng nhập GitHub")
            }.onFailure { err ->
                errorNotice = "Không khởi chạy được đăng nhập GitHub: ${err.message}"
            }
        }
    }

    fun performLogout() {
        showConfirmLogout = false
        busyAuth = true
        errorNotice = null
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.logoutGitHub(daemonUrl, daemonToken)
            }
            busyAuth = false
            res.onSuccess {
                statusNotice = "Đã đăng xuất GitHub"
                statusNoticeSeq++
                loadGitHubStatus()
            }.onFailure { err ->
                errorNotice = "Đăng xuất thất bại: ${err.message}"
            }
        }
    }

    val gitNameInput = gitNameEdit ?: status?.gitName.orEmpty()
    val gitEmailInput = gitEmailEdit ?: status?.gitEmail.orEmpty()
    val emailValid = gitEmailInput.isBlank() || GIT_EMAIL_REGEX.matches(gitEmailInput.trim())
    val identityChanged = status != null && (
        gitNameInput.trim() != status?.gitName.orEmpty() ||
            gitEmailInput.trim() != status?.gitEmail.orEmpty()
        )
    // Kiểm tra email khi rời ô (không báo lỗi trong lúc đang gõ)
    val emailError = if (!emailValid && emailTouched && !emailFocused) "Email chưa đúng dạng, ví dụ ten@example.com" else null

    // Thông báo thành công tự tắt sau 4 giây (GH-3)
    LaunchedEffect(statusNoticeSeq) {
        if (statusNotice != null) {
            delay(4000)
            statusNotice = null
        }
    }
    LaunchedEffect(savedNoticeSeq) {
        if (savedNotice != null) {
            delay(4000)
            savedNotice = null
        }
    }

    fun saveGitIdentity() {
        if (savingGit || !emailValid) return
        savingGit = true
        errorNotice = null
        savedNotice = null
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.updateGitHubConfig(
                    baseUrl = daemonUrl,
                    token = daemonToken,
                    gitName = gitNameInput.trim(),
                    gitEmail = gitEmailInput.trim(),
                )
            }
            savingGit = false
            res.onSuccess {
                savedNotice = "Đã lưu định danh Git"
                savedNoticeSeq++
                gitNameEdit = null
                gitEmailEdit = null
                emailTouched = false
                status = status?.copy(gitName = gitNameInput.trim(), gitEmail = gitEmailInput.trim())
                loadGitHubStatus()
            }.onFailure { err ->
                errorNotice = "Không lưu được định danh Git: ${err.message}"
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBg),
    ) {
        // Top Header
        ScreenTopBar(
            title = "GitHub",
            actions = {
                if (loading) {
                    Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                        SpinningRing(color = TextMuted, size = 16.dp, stroke = 1.8.dp)
                    }
                } else {
                    AppIconButton(Ic.REFRESH, onClick = { loadGitHubStatus() }, contentDescription = "Kiểm tra lại trạng thái GitHub")
                }
            },
        )
        HDivider()

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 16.dp),
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 760.dp)
                    .fillMaxWidth(),
            ) {
                if (errorNotice != null) {
                    // Lỗi kèm bước tiếp theo: thử lại hoặc đóng (GH-2)
                    InlineNotice(
                        text = errorNotice.orEmpty(),
                        kind = NoticeKind.Error,
                        onDismiss = { errorNotice = null },
                        action = {
                            AppButton(
                                label = "Thử lại",
                                onClick = { loadGitHubStatus() },
                                kind = ButtonKind.Ghost,
                                compact = true,
                                enabled = !loading,
                            )
                        },
                    )
                    Spacer(Modifier.height(16.dp))
                }

                // Nhóm 1: Trạng thái xác thực GitHub CLI
                SectionHeader("Tài khoản GitHub")
                val gh = status
                val loggedIn = gh?.loggedIn == true
                SettingRow(
                    title = if (loggedIn) gh?.user.orEmpty().ifEmpty { "github.com" } else "Tài khoản",
                    hint = when {
                        gh == null && loading -> "Đang kiểm tra…"
                        gh == null -> "Chưa kiểm tra được trạng thái đăng nhập."
                        !gh.ghInstalled -> "Chưa tìm thấy GitHub CLI (gh) trong Debian."
                        gh.loggedIn -> "Agent có thể push, pull và tạo PR."
                        else -> "Đăng nhập bằng mã thiết bị trên trình duyệt."
                    },
                ) {
                    if (gh == null) {
                        if (loading) SpinningRing(color = TextMuted, size = 16.dp, stroke = 1.8.dp)
                    } else {
                        val (badgeColor, badgeLabel) = when {
                            !gh.ghInstalled -> DangerRed to "Chưa cài gh"
                            gh.loggedIn -> StatusGreen to "Đã đăng nhập"
                            else -> StatusAmber to "Chưa đăng nhập"
                        }
                        Badge(badgeLabel, color = badgeColor)
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Đã đăng nhập thì nút chính của trang nhường cho "Lưu" ở nhóm dưới
                    AppButton(
                        label = if (loggedIn) "Đăng nhập lại" else "Đăng nhập GitHub",
                        onClick = { startLoginJob() },
                        kind = if (loggedIn || gh == null) ButtonKind.Tonal else ButtonKind.Primary,
                        icon = Ic.KEY,
                        // Chưa biết trạng thái thì chưa cho bấm
                        enabled = gh?.ghInstalled == true,
                        loading = busyAuth,
                    )
                    if (loggedIn) {
                        AppButton(
                            label = "Đăng xuất",
                            onClick = { showConfirmLogout = true },
                            kind = ButtonKind.Danger,
                            enabled = !busyAuth,
                        )
                    }
                }

                if (statusNotice != null) {
                    Spacer(Modifier.height(8.dp))
                    InlineNotice(text = statusNotice.orEmpty(), kind = NoticeKind.Success)
                }

                Spacer(Modifier.height(24.dp))
                HDivider()
                Spacer(Modifier.height(16.dp))

                // Nhóm 2: Cấu hình Git Global (gitName, gitEmail)
                SectionHeader("Định danh Git")
                SettingRow(title = "Tên tác giả") {
                    AppTextField(
                        value = gitNameInput,
                        onValueChange = { gitNameEdit = it },
                        modifier = Modifier.width(300.dp),
                        placeholder = "vd: Trung Thanh",
                        enabled = status != null,
                    )
                }
                SettingRow(title = "Email") {
                    AppTextField(
                        value = gitEmailInput,
                        onValueChange = { gitEmailEdit = it },
                        modifier = Modifier
                            .width(300.dp)
                            .onFocusChanged { state ->
                                if (emailFocused && !state.hasFocus) emailTouched = true
                                emailFocused = state.hasFocus
                            },
                        placeholder = "vd: thanh@example.com",
                        enabled = status != null,
                        error = emailError,
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (savedNotice != null) {
                        // Báo đã lưu ngay cạnh nút Lưu, tự tắt sau 4 giây
                        InlineNotice(
                            text = savedNotice.orEmpty(),
                            kind = NoticeKind.Success,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    AppButton(
                        label = if (savingGit) "Đang lưu…" else "Lưu",
                        onClick = { saveGitIdentity() },
                        kind = if (loggedIn) ButtonKind.Primary else ButtonKind.Tonal,
                        // Chỉ lưu khi có thay đổi và email hợp lệ (GH-3)
                        enabled = identityChanged && emailValid,
                        loading = savingGit,
                    )
                }
            }
        }
    }

    if (showConfirmLogout) {
        ConfirmActionDialog(
            title = "Đăng xuất khỏi GitHub?",
            message = "Phiên đăng nhập GitHub trên máy này sẽ bị xoá.",
            confirmLabel = "Đăng xuất",
            isDanger = true,
            onConfirm = { performLogout() },
            onDismiss = { showConfirmLogout = false },
        )
    }
}

/** Kiểm tra dạng email đơn giản cho user.email của git: có @ và tên miền có dấu chấm. */
private val GIT_EMAIL_REGEX = Regex("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")
