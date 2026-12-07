package vn.trungthanh.turboandroid

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Số lần hỏi daemon lỗi liên tiếp trước khi báo mất kết nối. */
private const val JobPollFailureThreshold = 3

private val JobExitRegex = Regex("""Process exited:\s*(\S+)""")

/** Nhãn + màu trạng thái cuối: tách "Đã huỷ" khỏi "Thất bại (mã N)" theo dòng daemon ghi cuối log. */
private fun jobStateLabel(job: JobStatus, cancelledByUser: Boolean): Pair<Color, String> {
    return when (job.state) {
        "running" -> StatusAmber to "Đang chạy"
        "done" -> StatusGreen to "Hoàn tất"
        else -> {
            val tail = job.lines.takeLast(8)
            val cancelled = cancelledByUser || tail.any {
                val t = it.trim()
                t == "Cancelled" || t == "[Đã huỷ tiến trình]"
            }
            when {
                cancelled -> TextSecondary to "Đã huỷ"
                tail.any { it.contains("Job timed out") } -> DangerRed to "Quá thời gian"
                else -> {
                    val exit = tail.asReversed().firstNotNullOfOrNull { JobExitRegex.find(it)?.groupValues?.get(1) }
                    DangerRed to when {
                        exit == null -> "Thất bại"
                        exit.all { it.isDigit() || it == '-' } -> "Thất bại (mã $exit)"
                        else -> "Thất bại ($exit)"
                    }
                }
            }
        }
    }
}

/** Ô nhập stdin chỉ có nghĩa với việc đăng nhập/xác thực hoặc khi tiến trình đã in mã/liên kết. */
private fun jobAcceptsInput(job: JobStatus): Boolean {
    val kind = job.kind.lowercase()
    return job.codes.isNotEmpty() || job.urls.isNotEmpty() || "login" in kind || "auth" in kind
}

@Composable
fun JobSheet(
    daemonUrl: String,
    daemonToken: String,
    initialJob: JobStatus,
    title: String = "Tiến trình hệ thống",
    onJobFinished: (JobStatus) -> Unit = {},
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var job by remember(initialJob.id) { mutableStateOf(initialJob) }
    var stdinInput by rememberSaveable(initialJob.id) { mutableStateOf("") }
    var sendingInput by remember { mutableStateOf(false) }
    var stoppingJob by remember { mutableStateOf(false) }
    var cancelledByUser by remember(initialJob.id) { mutableStateOf(false) }
    var feedbackNotice by remember { mutableStateOf<String?>(null) }
    var feedbackIsError by remember { mutableStateOf(false) }
    var notifiedFinish by remember(initialJob.id) { mutableStateOf(false) }
    var pollFailures by remember(initialJob.id) { mutableIntStateOf(0) }
    val logListState = rememberLazyListState()
    // Số dòng log ở lần cuộn trước, để biết dòng cuối cũ có đang hiện không (JS-2).
    val lastSeenLineCount = remember(initialJob.id) { intArrayOf(0) }

    // Poll GET /api/jobs/:id mỗi 900ms khi đang chạy
    LaunchedEffect(initialJob.id) {
        while (isActive) {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.fetchJob(daemonUrl, daemonToken, initialJob.id)
            }
            res.onSuccess { latest ->
                pollFailures = 0
                job = latest
                if (latest.state != "running" && !notifiedFinish) {
                    notifiedFinish = true
                    onJobFinished(latest)
                }
            }.onFailure {
                pollFailures++
            }
            if (job.state != "running") {
                break
            }
            delay(900L)
        }
    }

    // Chỉ tự cuộn xuống khi dòng cuối (trước khi có dòng mới) đang hiện, để người dùng đọc lại log cũ được.
    LaunchedEffect(job.lines) {
        val count = job.lines.size
        val previous = lastSeenLineCount[0]
        lastSeenLineCount[0] = count
        if (count == 0) return@LaunchedEffect
        val lastVisible = logListState.layoutInfo.visibleItemsInfo.lastOrNull()?.index
        val wasAtBottom = previous == 0 || lastVisible == null || lastVisible >= previous - 1
        if (wasAtBottom) {
            logListState.animateScrollToItem(count - 1)
        }
    }

    // Thông báo thành công tự tắt sau 4s; lỗi giữ tới khi có thao tác mới.
    LaunchedEffect(feedbackNotice, feedbackIsError) {
        if (feedbackNotice != null && !feedbackIsError) {
            delay(4000L)
            feedbackNotice = null
        }
    }

    fun showFeedback(text: String, isError: Boolean = false) {
        feedbackIsError = isError
        feedbackNotice = text
    }

    fun copyToClipboard(label: String, value: String) {
        try {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText(label, value))
            showFeedback("Đã chép $label")
        } catch (_: Exception) {
            showFeedback("Không chép được $label", isError = true)
        }
    }

    fun readFromClipboard(): String {
        return try {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim().orEmpty()
        } catch (_: Exception) {
            ""
        }
    }

    fun openExternalUrl(url: String) {
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (_: Exception) {
            showFeedback("Không mở được trình duyệt cho liên kết này", isError = true)
        }
    }

    fun submitStdinLine() {
        val text = stdinInput.trim()
        if (text.isEmpty() || sendingInput) return
        sendingInput = true
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.sendJobInput(daemonUrl, daemonToken, job.id, text)
            }
            sendingInput = false
            res.onSuccess {
                stdinInput = ""
                showFeedback("Đã gửi mã vào tiến trình")
                val refreshed = withContext(Dispatchers.IO) {
                    DaemonApi.fetchJob(daemonUrl, daemonToken, job.id)
                }
                refreshed.onSuccess { job = it }
            }.onFailure { err ->
                showFeedback("Không gửi được mã: ${err.message ?: "lỗi không rõ"}", isError = true)
            }
        }
    }

    fun killRunningJob() {
        if (stoppingJob) return
        stoppingJob = true
        scope.launch {
            withContext(Dispatchers.IO) {
                DaemonApi.cancelJob(daemonUrl, daemonToken, job.id)
            }
            val refreshed = withContext(Dispatchers.IO) {
                DaemonApi.fetchJob(daemonUrl, daemonToken, job.id)
            }
            stoppingJob = false
            cancelledByUser = true
            refreshed.onSuccess {
                job = it
                onJobFinished(it)
            }.onFailure {
                job = job.copy(state = "error", lines = job.lines + "[Đã huỷ tiến trình]")
                onJobFinished(job)
            }
        }
    }

    val (stateColor, stateLabel) = jobStateLabel(job, cancelledByUser)
    val running = job.state == "running"
    val showInput = running && jobAcceptsInput(job)

    AppDialog(
        title = title,
        onDismiss = onDismiss,
        maxWidth = 640.dp,
        dismissOnOutside = stdinInput.isBlank(),
        scrollable = true,
        actions = {
            if (running) {
                AppButton("Đóng", onClick = onDismiss, kind = ButtonKind.Ghost)
                AppButton(
                    label = "Huỷ tiến trình",
                    onClick = { killRunningJob() },
                    kind = ButtonKind.Danger,
                    loading = stoppingJob,
                )
            } else {
                AppButton("Đóng", onClick = onDismiss, kind = ButtonKind.Ghost)
            }
        },
    ) {
        // Loại việc + mã việc, trạng thái
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "${job.kind} · #${job.id.take(8)}",
                color = TextMuted,
                fontSize = TextSize.caption,
                lineHeight = 16.sp,
                fontFamily = MonoFont,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(12.dp))
            if (running) {
                SpinningRing(color = stateColor, size = 14.dp, stroke = 1.8.dp)
                Spacer(Modifier.width(8.dp))
            }
            Badge(stateLabel, color = stateColor)
        }
        if (running && pollFailures >= JobPollFailureThreshold) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Mất kết nối tới daemon, đang thử lại",
                color = DangerRed,
                fontSize = TextSize.caption,
                lineHeight = 16.sp,
            )
        }

        // Mã xác thực / Device code lớn (nếu có)
        val distinctCodes = remember(job.codes) { job.codes.map { it.trim() }.filter { it.isNotEmpty() }.distinct() }
        if (distinctCodes.isNotEmpty()) {
            Spacer(Modifier.height(16.dp))
            SectionHeader("Mã xác thực")
            distinctCodes.forEach { code ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = code,
                        color = TextPrimary,
                        fontSize = TextSize.display,
                        lineHeight = 30.sp,
                        fontWeight = FontWeight.Medium,
                        fontFamily = MonoFont,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(12.dp))
                    AppButton(
                        label = "Chép mã",
                        onClick = { copyToClipboard("mã", code) },
                        icon = Ic.COPY,
                    )
                }
            }
        }

        // Các đường dẫn URL xác thực (nếu có)
        val distinctUrls = remember(job.urls) { job.urls.map { it.trim() }.filter { it.isNotEmpty() }.distinct() }
        if (distinctUrls.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            SectionHeader("Liên kết")
            distinctUrls.forEach { url ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = url,
                        color = TextSecondary,
                        fontSize = TextSize.caption,
                        lineHeight = 17.sp,
                        fontFamily = MonoFont,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    AppButton(
                        label = "Mở",
                        onClick = { openExternalUrl(url) },
                        kind = ButtonKind.Ghost,
                        icon = Ic.EXTERNAL_LINK,
                    )
                    AppButton(
                        label = "Chép",
                        onClick = { copyToClipboard("liên kết", url) },
                        kind = ButtonKind.Ghost,
                        icon = Ic.COPY,
                    )
                }
            }
        }

        // Ô "Dán mã" gửi tới stdin: chỉ cho việc đăng nhập/xác thực hoặc khi đã có mã/liên kết
        if (showInput) {
            Spacer(Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AppTextField(
                    value = stdinInput,
                    onValueChange = { stdinInput = it },
                    modifier = Modifier.weight(1f),
                    placeholder = "Dán mã xác thực hoặc nhập vào stdin",
                    mono = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { submitStdinLine() }),
                    trailing = {
                        AppButton(
                            label = "Dán",
                            onClick = {
                                val clip = readFromClipboard()
                                if (clip.isNotEmpty()) {
                                    stdinInput = clip
                                }
                            },
                            kind = ButtonKind.Ghost,
                            compact = true,
                        )
                    },
                )
                Spacer(Modifier.width(8.dp))
                AppButton(
                    label = "Gửi mã",
                    onClick = { submitStdinLine() },
                    kind = ButtonKind.Ghost,
                    enabled = stdinInput.trim().isNotEmpty(),
                    loading = sendingInput,
                )
            }
        }

        if (feedbackNotice != null) {
            Spacer(Modifier.height(8.dp))
            InlineNotice(
                text = feedbackNotice.orEmpty(),
                kind = if (feedbackIsError) NoticeKind.Error else NoticeKind.Success,
                onDismiss = if (feedbackIsError) ({ feedbackNotice = null }) else null,
            )
        }

        Spacer(Modifier.height(12.dp))

        // Terminal Output Log
        SectionHeader(
            text = if (job.lines.isEmpty()) "Log" else "Log · ${job.lines.size} dòng",
            trailing = {
                if (job.lines.isNotEmpty()) {
                    AppButton(
                        label = "Chép log",
                        onClick = { copyToClipboard("log", job.lines.joinToString("\n")) },
                        kind = ButtonKind.Ghost,
                        compact = true,
                    )
                }
            },
        )
        Spacer(Modifier.height(4.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 180.dp, max = 300.dp)
                .surfaceCard(radius = Radius.md, bg = CodeSurface)
                .padding(12.dp),
        ) {
            if (job.lines.isEmpty()) {
                Text(
                    text = if (running) "Đang khởi chạy tiến trình…" else "Không có đầu ra",
                    color = TextMuted,
                    fontSize = TextSize.caption,
                )
            } else {
                LazyColumn(
                    state = logListState,
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(vertical = 2.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    itemsIndexed(job.lines) { _, line ->
                        Text(
                            text = line,
                            color = TextSecondary,
                            fontSize = TextSize.caption,
                            lineHeight = 16.sp,
                            fontFamily = MonoFont,
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                        )
                    }
                }
            }
        }
    }
}
