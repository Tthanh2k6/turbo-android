package vn.trungthanh.turboandroid

import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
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
    var status by remember {
        mutableStateOf(
            GitHubStatus(
                ghInstalled = true,
                loggedIn = false,
                user = "",
                gitName = "",
                gitEmail = "",
            ),
        )
    }
    var gitNameInput by rememberSaveable { mutableStateOf("") }
    var gitEmailInput by rememberSaveable { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var savingGit by remember { mutableStateOf(false) }
    var busyAuth by remember { mutableStateOf(false) }
    var showConfirmLogout by rememberSaveable { mutableStateOf(false) }
    var errorNotice by remember { mutableStateOf<String?>(null) }
    var statusNotice by remember { mutableStateOf<String?>(null) }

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
                gitNameInput = gh.gitName
                gitEmailInput = gh.gitEmail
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
                onOpenJob(job, "Đăng nhập GitHub (gh auth login)")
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
                statusNotice = "Đã đăng xuất tài khoản GitHub"
                loadGitHubStatus()
            }.onFailure { err ->
                errorNotice = "Đăng xuất thất bại: ${err.message}"
            }
        }
    }

    fun saveGitIdentity() {
        if (savingGit) return
        savingGit = true
        errorNotice = null
        statusNotice = null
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
                statusNotice = "Đã lưu cấu hình git config --global (user.name & user.email)"
                loadGitHubStatus()
            }.onFailure { err ->
                errorNotice = "Không lưu được cấu hình Git: ${err.message}"
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBg),
    ) {
        // Top Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(58.dp)
                .background(PanelBg)
                .padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconTile(Ic.GIT_BRANCH, ClaudeAmber, boxSize = 36.dp, radius = 10.dp, iconSize = 18.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = "GitHub & Định danh Git",
                    color = TextPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "Xác thực GitHub CLI (gh auth) và git config --global cho user thanh",
                    color = TextSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Row(
                modifier = Modifier
                    .height(36.dp)
                    .surfaceCard(radius = 10.dp, bg = CardSurface)
                    .clickable(enabled = !loading) { loadGitHubStatus() }
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (loading) {
                    SpinningRing(color = ClaudeAmber, size = 14.dp)
                } else {
                    LineIcon(Ic.REFRESH, TextPrimary, size = 15.dp)
                }
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "Làm mới",
                    color = TextPrimary,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        HDivider()

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (errorNotice != null) {
                Box(
                    modifier = Modifier
                        .widthIn(max = 680.dp)
                        .fillMaxWidth()
                        .surfaceCard(
                            radius = 12.dp,
                            bg = DangerRed.copy(alpha = 0.12f),
                            borderColor = DangerRed.copy(alpha = 0.45f),
                        )
                        .padding(14.dp),
                ) {
                    Text(text = errorNotice.orEmpty(), color = DangerRed, fontSize = 13.sp)
                }
            }

            if (statusNotice != null) {
                Box(
                    modifier = Modifier
                        .widthIn(max = 680.dp)
                        .fillMaxWidth()
                        .surfaceCard(
                            radius = 12.dp,
                            bg = StatusGreen.copy(alpha = 0.12f),
                            borderColor = StatusGreen.copy(alpha = 0.4f),
                        )
                        .padding(14.dp),
                ) {
                    Text(text = statusNotice.orEmpty(), color = StatusGreen, fontSize = 13.sp)
                }
            }

            // Card 1: Trạng thái xác thực GitHub CLI
            Column(
                modifier = Modifier
                    .widthIn(max = 680.dp)
                    .fillMaxWidth()
                    .surfaceCard(radius = CardRadius, bg = CardSurface)
                    .padding(18.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "TÀI KHOẢN GITHUB CLI (GH)",
                        color = TextMuted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.6.sp,
                        modifier = Modifier.weight(1f),
                    )
                    val (badgeColor, badgeLabel) = when {
                        !status.ghInstalled -> DangerRed to "Chưa cài gh CLI"
                        status.loggedIn -> StatusGreen to "Đã đăng nhập"
                        else -> StatusAmber to "Chưa đăng nhập"
                    }
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(badgeColor.copy(alpha = 0.14f))
                            .border(1.dp, badgeColor.copy(alpha = 0.35f), CircleShape)
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        StatusDot(badgeColor, size = 7.dp)
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = badgeLabel,
                            color = badgeColor,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }

                Spacer(Modifier.height(14.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .surfaceCard(radius = 12.dp, bg = CodeSurface)
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconTile(
                        d = Ic.USER,
                        color = if (status.loggedIn) StatusGreen else ClaudeAmber,
                        boxSize = 40.dp,
                        radius = 11.dp,
                        iconSize = 19.dp,
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = when {
                                status.loggedIn && status.user.isNotEmpty() -> "@${status.user}"
                                status.loggedIn -> "Đã xác thực trên github.com"
                                !status.ghInstalled -> "Không tìm thấy gói gh trong Debian chroot"
                                else -> "Chưa kết nối tài khoản GitHub"
                            },
                            color = TextPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = if (status.loggedIn) {
                                "Giao thức HTTPS · Sẵn sàng push/pull và tạo PR từ các Agent"
                            } else {
                                "Đăng nhập bằng mã thiết bị (device code) qua gh auth login --web"
                            },
                            color = TextMuted,
                            fontSize = 12.sp,
                        )
                    }
                }

                Spacer(Modifier.height(16.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
                            .clip(RoundedCornerShape(11.dp))
                            .background(ClaudeAmber)
                            .clickable(enabled = !busyAuth && status.ghInstalled) { startLoginJob() },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        if (busyAuth) {
                            SpinningRing(color = Color(0xFF0B0C0E), size = 16.dp)
                        } else {
                            LineIcon(Ic.KEY, Color(0xFF0B0C0E), size = 16.dp, stroke = 2.1.dp)
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (status.loggedIn) "Đăng nhập lại" else "Đăng nhập GitHub",
                            color = Color(0xFF0B0C0E),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }

                    if (status.loggedIn) {
                        Row(
                            modifier = Modifier
                                .height(44.dp)
                                .surfaceCard(
                                    radius = 11.dp,
                                    bg = DangerRed.copy(alpha = 0.12f),
                                    borderColor = DangerRed.copy(alpha = 0.45f),
                                )
                                .clickable(enabled = !busyAuth) { showConfirmLogout = true }
                                .padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            LineIcon(Ic.CLOSE, DangerRed, size = 15.dp, stroke = 2.1.dp)
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "Đăng xuất",
                                color = DangerRed,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
            }

            // Card 2: Cấu hình Git Global (gitName, gitEmail)
            Column(
                modifier = Modifier
                    .widthIn(max = 680.dp)
                    .fillMaxWidth()
                    .surfaceCard(radius = CardRadius, bg = CardSurface)
                    .padding(18.dp),
            ) {
                Text(
                    text = "ĐỊNH DANH GIT TOÀN CỤC (GIT CONFIG --GLOBAL)",
                    color = TextMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.6.sp,
                )
                Spacer(Modifier.height(12.dp))

                Text(
                    text = "Tên tác giả commit (user.name)",
                    color = TextSecondary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                )
                Spacer(Modifier.height(6.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp)
                        .surfaceCard(radius = 10.dp, bg = CodeSurface)
                        .padding(horizontal = 14.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (gitNameInput.isEmpty()) {
                        Text(
                            text = "vd: Trung Thanh",
                            color = TextMuted,
                            fontSize = 13.5.sp,
                        )
                    }
                    BasicTextField(
                        value = gitNameInput,
                        onValueChange = { gitNameInput = it },
                        singleLine = true,
                        textStyle = TextStyle(
                            color = TextPrimary,
                            fontSize = 14.sp,
                        ),
                        cursorBrush = SolidColor(ClaudeAmber),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                Spacer(Modifier.height(12.dp))

                Text(
                    text = "Địa chỉ email commit (user.email)",
                    color = TextSecondary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                )
                Spacer(Modifier.height(6.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp)
                        .surfaceCard(radius = 10.dp, bg = CodeSurface)
                        .padding(horizontal = 14.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (gitEmailInput.isEmpty()) {
                        Text(
                            text = "vd: thanh@example.com",
                            color = TextMuted,
                            fontSize = 13.5.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                    BasicTextField(
                        value = gitEmailInput,
                        onValueChange = { gitEmailInput = it },
                        singleLine = true,
                        textStyle = TextStyle(
                            color = TextPrimary,
                            fontSize = 14.sp,
                            fontFamily = FontFamily.Monospace,
                        ),
                        cursorBrush = SolidColor(ClaudeAmber),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                Spacer(Modifier.height(16.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(ClaudeAmber)
                        .clickable(enabled = !savingGit) { saveGitIdentity() },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    if (savingGit) {
                        SpinningRing(color = Color(0xFF0B0C0E), size = 16.dp)
                    } else {
                        LineIcon(Ic.CHECK, Color(0xFF0B0C0E), size = 16.dp, stroke = 2.2.dp)
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (savingGit) "Đang lưu…" else "Lưu cấu hình Git",
                        color = Color(0xFF0B0C0E),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }

    if (showConfirmLogout) {
        ConfirmActionDialog(
            title = "Đăng xuất khỏi GitHub?",
            message = "Lệnh gh auth logout sẽ xóa phiên đăng nhập GitHub hiện tại của user thanh.",
            confirmLabel = "Đăng xuất",
            isDanger = true,
            onConfirm = { performLogout() },
            onDismiss = { showConfirmLogout = false },
        )
    }
}
