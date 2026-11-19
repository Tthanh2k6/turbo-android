package vn.trungthanh.turboandroid

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    var feedbackNotice by remember { mutableStateOf<String?>(null) }
    var notifiedFinish by remember(initialJob.id) { mutableStateOf(false) }
    val logListState = rememberLazyListState()

    // Poll GET /api/jobs/:id mỗi 900ms khi đang chạy
    LaunchedEffect(initialJob.id) {
        while (isActive) {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.fetchJob(daemonUrl, daemonToken, initialJob.id)
            }
            res.onSuccess { latest ->
                job = latest
                if (latest.state != "running" && !notifiedFinish) {
                    notifiedFinish = true
                    onJobFinished(latest)
                }
            }
            if (job.state != "running") {
                break
            }
            delay(900L)
        }
    }

    LaunchedEffect(job.lines.size) {
        if (job.lines.isNotEmpty()) {
            logListState.animateScrollToItem(job.lines.lastIndex)
        }
    }

    fun copyToClipboard(label: String, value: String) {
        try {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText(label, value))
            feedbackNotice = "Đã sao chép $label vào bộ nhớ tạm"
        } catch (_: Exception) {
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
            feedbackNotice = "Không mở được trình duyệt cho URL này"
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
                feedbackNotice = "Đã gửi mã vào tiến trình"
                val refreshed = withContext(Dispatchers.IO) {
                    DaemonApi.fetchJob(daemonUrl, daemonToken, job.id)
                }
                refreshed.onSuccess { job = it }
            }.onFailure { err ->
                feedbackNotice = "Không gửi được: ${err.message}"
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
            refreshed.onSuccess {
                job = it
                onJobFinished(it)
            }.onFailure {
                job = job.copy(state = "error", lines = job.lines + "[Đã huỷ tiến trình]")
                onJobFinished(job)
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 20.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 660.dp)
                    .fillMaxWidth()
                    .surfaceCard(radius = 20.dp, bg = PanelBg)
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconTile(
                        d = Ic.TERMINAL,
                        color = ClaudeAmber,
                        boxSize = 40.dp,
                        radius = 12.dp,
                        iconSize = 20.dp,
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = title,
                            color = TextPrimary,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = "${job.kind} · #${job.id.take(8)}",
                            color = TextMuted,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                    }

                    val (stateColor, stateLabel) = when (job.state) {
                        "running" -> ClaudeAmber to "Đang chạy"
                        "done" -> StatusGreen to "Hoàn tất"
                        else -> DangerRed to "Lỗi / Đã dừng"
                    }
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(stateColor.copy(alpha = 0.14f))
                            .border(1.dp, stateColor.copy(alpha = 0.4f), CircleShape)
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (job.state == "running") {
                            SpinningRing(color = stateColor, size = 12.dp, stroke = 1.8.dp)
                        } else {
                            StatusDot(stateColor, size = 7.dp)
                        }
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = stateLabel,
                            color = stateColor,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }

                    if (job.state == "running") {
                        Spacer(Modifier.width(8.dp))
                        Box(
                            modifier = Modifier
                                .height(32.dp)
                                .surfaceCard(
                                    radius = 9.dp,
                                    bg = DangerRed.copy(alpha = 0.14f),
                                    borderColor = DangerRed.copy(alpha = 0.45f),
                                )
                                .clickable(enabled = !stoppingJob) { killRunningJob() }
                                .padding(horizontal = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "Huỷ",
                                color = DangerRed,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }

                    Spacer(Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .clickable(onClick = onDismiss),
                        contentAlignment = Alignment.Center,
                    ) {
                        LineIcon(Ic.CLOSE, TextMuted, size = 17.dp)
                    }
                }

                // Mã xác thực / Device code lớn (nếu có)
                val distinctCodes = remember(job.codes) { job.codes.map { it.trim() }.filter { it.isNotEmpty() }.distinct() }
                if (distinctCodes.isNotEmpty()) {
                    Spacer(Modifier.height(14.dp))
                    distinctCodes.forEach { code ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .surfaceCard(
                                    radius = 14.dp,
                                    bg = ClaudeAmber.copy(alpha = 0.12f),
                                    borderColor = ClaudeAmber.copy(alpha = 0.5f),
                                )
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = "MÃ XÁC THỰC (DEVICE CODE)",
                                    color = ClaudeAmber,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 0.6.sp,
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = code,
                                    color = TextPrimary,
                                    fontSize = 22.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.Monospace,
                                    letterSpacing = 1.5.sp,
                                )
                            }
                            Row(
                                modifier = Modifier
                                    .height(38.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(ClaudeAmber)
                                    .clickable { copyToClipboard("mã $code", code) }
                                    .padding(horizontal = 13.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                LineIcon(Ic.COPY, Color(0xFF0B0C0E), size = 15.dp, stroke = 2.dp)
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = "Sao chép mã",
                                    color = Color(0xFF0B0C0E),
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                }

                // Các đường dẫn URL xác thực (nếu có)
                val distinctUrls = remember(job.urls) { job.urls.map { it.trim() }.filter { it.isNotEmpty() }.distinct() }
                if (distinctUrls.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    distinctUrls.forEach { url ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .surfaceCard(radius = 14.dp, bg = CardSurface)
                                .padding(13.dp),
                        ) {
                            Text(
                                text = url,
                                color = TextSecondary,
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(42.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(ClaudeAmber)
                                        .clickable { openExternalUrl(url) }
                                        .padding(horizontal = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center,
                                ) {
                                    LineIcon(Ic.EXTERNAL_LINK, Color(0xFF0B0C0E), size = 16.dp, stroke = 2.1.dp)
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = "Mở trình duyệt",
                                        color = Color(0xFF0B0C0E),
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                                Row(
                                    modifier = Modifier
                                        .height(42.dp)
                                        .surfaceCard(radius = 10.dp, bg = ElevatedSurface)
                                        .clickable { copyToClipboard("URL", url) }
                                        .padding(horizontal = 13.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    LineIcon(Ic.COPY, TextPrimary, size = 15.dp)
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = "Chép URL",
                                        color = TextPrimary,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                        }
                    }
                }

                // Ô "Dán mã" gửi tới stdin của job
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(42.dp)
                            .surfaceCard(
                                radius = 10.dp,
                                bg = CodeSurface,
                                borderColor = if (stdinInput.isNotEmpty()) ClaudeAmber.copy(alpha = 0.5f) else Hairline,
                            )
                            .padding(horizontal = 12.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (stdinInput.isEmpty()) {
                            Text(
                                text = "Dán mã xác thực / nhập vào stdin…",
                                color = TextMuted,
                                fontSize = 13.sp,
                                fontFamily = FontFamily.Monospace,
                            )
                        }
                        BasicTextField(
                            value = stdinInput,
                            onValueChange = { stdinInput = it },
                            singleLine = true,
                            textStyle = TextStyle(
                                color = TextPrimary,
                                fontSize = 13.sp,
                                fontFamily = FontFamily.Monospace,
                            ),
                            cursorBrush = SolidColor(ClaudeAmber),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(onSend = { submitStdinLine() }),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .height(42.dp)
                            .surfaceCard(radius = 10.dp, bg = CardSurface)
                            .clickable {
                                val clip = readFromClipboard()
                                if (clip.isNotEmpty()) {
                                    stdinInput = clip
                                }
                            }
                            .padding(horizontal = 11.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "Dán",
                            color = TextSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    val canSubmit = stdinInput.trim().isNotEmpty() && !sendingInput
                    Box(
                        modifier = Modifier
                            .height(42.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (canSubmit) ClaudeAmber else CardSurface)
                            .border(1.dp, if (canSubmit) ClaudeAmber else Hairline, RoundedCornerShape(10.dp))
                            .clickable(enabled = canSubmit) { submitStdinLine() }
                            .padding(horizontal = 14.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = if (sendingInput) "Đang gửi…" else "Gửi mã",
                            color = if (canSubmit) Color(0xFF0B0C0E) else TextMuted,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }

                if (feedbackNotice != null) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = feedbackNotice.orEmpty(),
                        color = StatusGreen,
                        fontSize = 12.sp,
                    )
                }

                Spacer(Modifier.height(12.dp))

                // Terminal Output Log
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "NHẬT KÝ ĐẦU RA (${job.lines.size} DÒNG)",
                        color = TextMuted,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.5.sp,
                        modifier = Modifier.weight(1f),
                    )
                    if (job.lines.isNotEmpty()) {
                        Text(
                            text = "Sao chép log",
                            color = ClaudeAmber,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(5.dp))
                                .clickable {
                                    copyToClipboard("log", job.lines.joinToString("\n"))
                                }
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 180.dp, max = 300.dp)
                        .surfaceCard(radius = 12.dp, bg = CodeSurface)
                        .padding(10.dp),
                ) {
                    if (job.lines.isEmpty()) {
                        Text(
                            text = if (job.state == "running") "Đang khởi chạy tiến trình…" else "(Không có dữ liệu đầu ra)",
                            color = TextMuted,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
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
                                    fontSize = 12.sp,
                                    lineHeight = 16.sp,
                                    fontFamily = FontFamily.Monospace,
                                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
