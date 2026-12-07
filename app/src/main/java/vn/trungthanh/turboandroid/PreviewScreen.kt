package vn.trungthanh.turboandroid

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

data class DetectedPreviewTarget(
    val port: Int,
    val path: String = "/",
    val rawUrl: String = "http://localhost:$port/",
    val label: String = "localhost:$port",
)

private val BlockedPreviewPorts = setOf(8765, 9222, 9224)

private val TerminalLocalUrlRegex = Regex(
    """https?://(?:localhost|127\.0\.0\.1|0\.0\.0\.0|\[::1]):(\d{2,5})(/[^\s"'\)\]\u001b]*)?""",
    RegexOption.IGNORE_CASE,
)

/**
 * Quét các dòng đầu ra Terminal (ví dụ: `Local: http://localhost:5173/`) để phát hiện cổng dev server
 * thuộc phạm vi hợp lệ (1024..65535, trừ các cổng hệ thống daemon 8765 và CDP 9222/9224).
 */
fun extractPreviewTargetsFromTerminalLines(lines: List<String>): List<DetectedPreviewTarget> {
    val found = LinkedHashMap<Int, DetectedPreviewTarget>()
    for (line in lines) {
        for (match in TerminalLocalUrlRegex.findAll(line)) {
            val port = match.groupValues[1].toIntOrNull() ?: continue
            if (port !in 1..65535 || port in BlockedPreviewPorts) continue
            val rawPath = match.groupValues.getOrNull(2)?.trim().orEmpty().ifEmpty { "/" }
            val cleanPath = if (rawPath.startsWith("/")) rawPath else "/$rawPath"
            found[port] = DetectedPreviewTarget(
                port = port,
                path = cleanPath,
                rawUrl = match.value,
                label = "localhost:$port$cleanPath",
            )
        }
    }
    return found.values.toList()
}

/**
 * Màn hình "Xem trước" (Live Preview · SPEC_V5 Mục 9):
 * - Đi vào từ danh sách cổng trong Thống kê (Usage), từ dòng `Local: http://localhost:5173` trong Terminal,
 *   hoặc từ Command Palette / thanh điều hướng.
 * - Android WebView kết nối qua reverse proxy `GET /api/preview/:port/...` của daemon (chỉ cho phép cổng của user thanh,
 *   chặn cổng root và 8765/9222/9224).
 * - Thanh địa chỉ gồm Cổng (Port) + Đường dẫn (Path), nút Tải lại (Reload), Mở trình duyệt ngoài,
 *   3 mức chiều rộng khung nhìn: Điện thoại (390), Máy tính bảng (820), Toàn màn hình (Full),
 *   và công tắc Tự tải lại (Auto-reload) khi Agent vừa hoàn tất một lượt có sửa tệp trong dự án.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun PreviewScreen(
    daemonUrl: String,
    daemonToken: String,
    initialPort: Int = 5173,
    initialPath: String = "/",
    pendingPreviewTarget: Pair<Int, String>? = null,
    onConsumePendingPreviewTarget: () -> Unit = {},
    fileChangeReloadTick: Int = 0,
    onOpenCommandPalette: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var portInput by rememberSaveable { mutableStateOf(initialPort.coerceIn(1, 65535).toString()) }
    var pathInput by rememberSaveable { mutableStateOf(initialPath.ifBlank { "/" }) }
    var activePort by rememberSaveable { mutableIntStateOf(initialPort.coerceIn(1, 65535)) }
    var activePath by rememberSaveable { mutableStateOf(initialPath.ifBlank { "/" }) }

    // Chế độ chiều rộng thiết bị: "phone" (390dp) | "tablet" (820dp) | "full"
    var widthPreset by rememberSaveable { mutableStateOf("full") }
    var autoReloadOnFileChange by rememberSaveable { mutableStateOf(true) }
    var useDaemonProxy by rememberSaveable { mutableStateOf(true) }

    var listeningPorts by remember { mutableStateOf<List<ListeningPortItem>>(emptyList()) }
    var loadingPorts by remember { mutableStateOf(false) }

    var webViewInstance by remember { mutableStateOf<WebView?>(null) }
    var pageLoading by remember { mutableStateOf(false) }
    var loadProgress by remember { mutableIntStateOf(0) }
    var pageTitle by remember { mutableStateOf("") }
    var canGoBack by remember { mutableStateOf(false) }
    var canGoForward by remember { mutableStateOf(false) }
    var lastErrorMsg by remember { mutableStateOf<String?>(null) }
    // Giờ tự tải lại gần nhất (HH:mm), hiện ở dòng phụ của thanh trên thay cho dải thông báo.
    var autoReloadedAt by rememberSaveable { mutableStateOf<String?>(null) }
    // Đã có cổng để mở (người dùng chọn, được chuyển tới, hoặc quét thấy cổng đang lắng nghe).
    // Chưa có thì không dựng WebView (tránh trang lỗi Chromium khi chưa có dev server nào).
    var targetChosen by rememberSaveable { mutableStateOf(false) }
    var portsScanned by remember { mutableStateOf(false) }

    // remember thường: bộ đếm của Activity không được lưu, nên khôi phục giá trị cũ sẽ chặn lần tải lại kế tiếp.
    var lastHandledReloadTick by remember { mutableIntStateOf(fileChangeReloadTick) }

    fun normalizePath(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return "/"
        return if (trimmed.startsWith("/")) trimmed else "/$trimmed"
    }

    fun buildTargetUrl(port: Int, path: String, viaProxy: Boolean = useDaemonProxy): String {
        val cleanPath = normalizePath(path)
        return if (viaProxy) {
            val cleanBase = daemonUrl.trim().trimEnd('/')
            "$cleanBase/api/preview/$port$cleanPath"
        } else {
            "http://127.0.0.1:$port$cleanPath"
        }
    }

    fun navigateWebView(port: Int = activePort, path: String = activePath, viaProxy: Boolean = useDaemonProxy) {
        val cleanPort = port.coerceIn(1, 65535)
        val cleanPath = normalizePath(path)
        activePort = cleanPort
        activePath = cleanPath
        portInput = cleanPort.toString()
        pathInput = cleanPath
        targetChosen = true
        if (cleanPort in BlockedPreviewPorts) {
            lastErrorMsg = "Cổng :$cleanPort dành cho hệ thống nên không xem trước được. Chọn cổng khác."
            webViewInstance?.stopLoading()
            return
        }
        lastErrorMsg = null
        val targetUrl = buildTargetUrl(cleanPort, cleanPath, viaProxy)
        val wv = webViewInstance ?: return
        val headers = if (viaProxy && daemonToken.isNotBlank()) {
            mapOf("Authorization" to "Bearer ${daemonToken.trim()}")
        } else {
            emptyMap()
        }
        if (headers.isNotEmpty()) {
            wv.loadUrl(targetUrl, headers)
        } else {
            wv.loadUrl(targetUrl)
        }
    }

    fun refreshListeningPorts(autoPickIfCurrentClosed: Boolean = false) {
        loadingPorts = true
        scope.launch {
            val list = withContext(Dispatchers.IO) {
                DaemonApi.fetchListeningPorts(daemonUrl, daemonToken)
            }.filterNot { it.port in BlockedPreviewPorts }
            loadingPorts = false
            portsScanned = true
            listeningPorts = list
            if (autoPickIfCurrentClosed && list.isNotEmpty()) {
                if (list.none { it.port == activePort }) {
                    navigateWebView(port = list.first().port, path = "/")
                } else if (!targetChosen) {
                    // Cổng đang nhớ vẫn mở: dựng WebView, factory sẽ tải activePort/activePath.
                    targetChosen = true
                }
            }
        }
    }

    LaunchedEffect(daemonUrl, daemonToken) {
        refreshListeningPorts(autoPickIfCurrentClosed = pendingPreviewTarget == null)
    }

    // Nhận yêu cầu nhảy tới cổng + đường dẫn từ Thống kê, Terminal hoặc Command Palette
    LaunchedEffect(pendingPreviewTarget) {
        val target = pendingPreviewTarget
        if (target != null) {
            val (reqPort, reqPath) = target
            onConsumePendingPreviewTarget()
            val cleanPort = reqPort.coerceIn(1, 65535)
            val cleanPath = normalizePath(reqPath)
            activePort = cleanPort
            activePath = cleanPath
            portInput = cleanPort.toString()
            pathInput = cleanPath
            navigateWebView(cleanPort, cleanPath)
        }
    }

    // Tự động tải lại WebView khi Agent kết thúc một lượt có thay đổi tệp
    LaunchedEffect(fileChangeReloadTick) {
        if (fileChangeReloadTick > lastHandledReloadTick) {
            lastHandledReloadTick = fileChangeReloadTick
            val wv = webViewInstance
            if (autoReloadOnFileChange && wv != null) {
                wv.reload()
                autoReloadedAt = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
            }
        }
    }

    fun openExternalBrowser() {
        val cleanPort = portInput.toIntOrNull()?.coerceIn(1, 65535) ?: activePort
        val cleanPath = normalizePath(pathInput)
        val extUrl = "http://127.0.0.1:$cleanPort$cleanPath"
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(extUrl)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (_: Exception) {
            lastErrorMsg = "Không mở được $extUrl trong trình duyệt."
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            try {
                webViewInstance?.stopLoading()
                webViewInstance?.destroy()
            } catch (_: Exception) {
            }
            webViewInstance = null
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBg),
    ) {
        // Hàng 1: tiêu đề + các cổng đang mở (GET /api/ports) + công tắc tự tải lại
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(60.dp)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.widthIn(max = 260.dp)) {
                Text(
                    text = "Xem trước",
                    color = TextPrimary,
                    fontSize = TextSize.title,
                    lineHeight = 23.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
                // Chưa có tiêu đề trang thì hiện địa chỉ đang mở; kèm giờ tự tải lại gần nhất
                val pageLabel = when {
                    !targetChosen -> "Chưa mở trang nào"
                    pageTitle.isNotBlank() -> pageTitle
                    else -> "localhost:$activePort$activePath"
                }
                val reloadedAt = autoReloadedAt
                Text(
                    text = if (reloadedAt != null && targetChosen) "$pageLabel · tự tải lại $reloadedAt" else pageLabel,
                    color = TextMuted,
                    fontSize = TextSize.caption,
                    lineHeight = 16.sp,
                    fontFamily = if (targetChosen && pageTitle.isBlank()) MonoFont else AppFont,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Spacer(Modifier.width(16.dp))

            // Các cổng TCP của user thanh đang lắng nghe
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (listeningPorts.isEmpty()) {
                    // Chưa mở trang nào thì khung chính đã nói chuyện này (trạng thái trống)
                    if (targetChosen) {
                        Text(
                            text = if (loadingPorts) "Đang quét cổng…" else "Chưa thấy cổng nào đang mở",
                            color = TextMuted,
                            fontSize = TextSize.caption,
                            maxLines = 1,
                        )
                    }
                } else {
                    listeningPorts.forEach { pItem ->
                        val process = pItem.process.trim().take(12)
                        ChoiceChip(
                            label = if (process.isEmpty()) ":${pItem.port}" else ":${pItem.port} · $process",
                            selected = targetChosen && pItem.port == activePort,
                            onClick = { navigateWebView(port = pItem.port, path = "/") },
                            mono = true,
                        )
                    }
                }
            }

            Spacer(Modifier.width(12.dp))

            // Công tắc tự tải lại khi agent sửa tệp: chạm cả chữ lẫn công tắc
            Row(
                modifier = Modifier
                    .height(44.dp)
                    .clip(RoundedCornerShape(Radius.md))
                    .toggleable(
                        value = autoReloadOnFileChange,
                        role = Role.Switch,
                        onValueChange = { autoReloadOnFileChange = it },
                    )
                    .padding(start = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Tự tải lại khi sửa tệp",
                    color = TextSecondary,
                    fontSize = TextSize.body,
                    maxLines = 1,
                )
                Spacer(Modifier.width(4.dp))
                AppSwitch(
                    checked = autoReloadOnFileChange,
                    onCheckedChange = { autoReloadOnFileChange = it },
                    modifier = Modifier.clearAndSetSemantics { },
                )
            }

            Spacer(Modifier.width(4.dp))
            AppIconButton(icon = Ic.SEARCH, onClick = onOpenCommandPalette, contentDescription = "Bảng lệnh")
        }
        HDivider()

        // Hàng 2: thanh địa chỉ (lùi, tới, cổng, đường dẫn, tải lại) + khung nhìn + cách kết nối + mở trình duyệt.
        // Đủ rộng thì ô đường dẫn giãn hết chỗ trống; hẹp thì cả hàng cuộn ngang.
        val addressScroll = rememberScrollState()
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val roomy = maxWidth >= 860.dp
            val goToInput = {
                val p = portInput.toIntOrNull() ?: activePort
                navigateWebView(port = p, path = pathInput)
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .let { if (roomy) it else it.horizontalScroll(addressScroll) }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AppIconButton(
                    icon = Ic.BACK,
                    onClick = { webViewInstance?.goBack() },
                    enabled = targetChosen && canGoBack,
                    contentDescription = "Trang trước",
                )
                AppIconButton(
                    icon = Ic.SEND,
                    onClick = { webViewInstance?.goForward() },
                    enabled = targetChosen && canGoForward,
                    contentDescription = "Trang sau",
                )

                // Ô nhập cổng
                AppTextField(
                    value = portInput,
                    onValueChange = { raw ->
                        portInput = raw.filter { it.isDigit() }.take(5)
                    },
                    modifier = Modifier.width(104.dp),
                    placeholder = "Cổng",
                    mono = true,
                    icon = Ic.PLUG,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        imeAction = ImeAction.Go,
                    ),
                    keyboardActions = KeyboardActions(onGo = { goToInput() }),
                )

                // Ô nhập đường dẫn
                AppTextField(
                    value = pathInput,
                    onValueChange = { pathInput = it },
                    modifier = if (roomy) Modifier.weight(1f) else Modifier.width(240.dp),
                    placeholder = "/",
                    mono = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { goToInput() }),
                    trailing = {
                        AppIconButton(
                            icon = Ic.CHEVRON_RIGHT,
                            onClick = { goToInput() },
                            iconSize = 16.dp,
                            contentDescription = "Mở địa chỉ",
                        )
                    },
                )

                // Tải lại (chưa mở trang nào thì chỉ quét lại cổng)
                AppIconButton(
                    icon = Ic.REFRESH,
                    onClick = {
                        if (!targetChosen) {
                            refreshListeningPorts(autoPickIfCurrentClosed = true)
                        } else {
                            refreshListeningPorts(autoPickIfCurrentClosed = false)
                            val p = portInput.toIntOrNull() ?: activePort
                            if (p != activePort || normalizePath(pathInput) != activePath) {
                                navigateWebView(port = p, path = pathInput)
                            } else {
                                webViewInstance?.reload()
                            }
                        }
                    },
                    contentDescription = if (targetChosen) "Tải lại" else "Quét lại cổng",
                )

                Spacer(Modifier.width(4.dp))
                VDivider(Modifier.height(24.dp))
                Spacer(Modifier.width(4.dp))

                // Chiều rộng khung nhìn; số dp thật hiện ở đầu khung
                listOf(
                    "phone" to "Điện thoại",
                    "tablet" to "Tablet",
                    "full" to "Toàn màn",
                ).forEach { (id, label) ->
                    ChoiceChip(
                        label = label,
                        selected = widthPreset == id,
                        onClick = { widthPreset = id },
                    )
                }

                Spacer(Modifier.width(4.dp))
                VDivider(Modifier.height(24.dp))
                Spacer(Modifier.width(4.dp))

                // Cách kết nối: proxy của daemon (/api/preview/:port) hay nối thẳng 127.0.0.1
                listOf(true to "Qua daemon", false to "Trực tiếp").forEach { (viaProxy, label) ->
                    ChoiceChip(
                        label = label,
                        selected = useDaemonProxy == viaProxy,
                        onClick = {
                            if (useDaemonProxy != viaProxy) {
                                useDaemonProxy = viaProxy
                                if (targetChosen) {
                                    navigateWebView(port = activePort, path = activePath, viaProxy = viaProxy)
                                }
                            }
                        },
                    )
                }

                // Mở trong trình duyệt ngoài
                AppIconButton(
                    icon = Ic.EXTERNAL_LINK,
                    onClick = { openExternalBrowser() },
                    contentDescription = "Mở trong trình duyệt",
                )
            }
        }
        HDivider()

        val errorText = lastErrorMsg
        if (errorText != null) {
            // Chỉ gợi ý đổi cách kết nối khi việc đó có thể giúp (cổng hệ thống thì không)
            val portBlocked = activePort in BlockedPreviewPorts
            val switchLabel = when {
                portBlocked -> null
                useDaemonProxy -> "Thử trực tiếp"
                else -> "Qua daemon"
            }
            InlineNotice(
                text = errorText,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                kind = NoticeKind.Error,
                onDismiss = { lastErrorMsg = null },
                action = if (switchLabel == null) null else {
                    {
                        AppButton(
                            label = switchLabel,
                            onClick = {
                                val nextProxy = !useDaemonProxy
                                useDaemonProxy = nextProxy
                                lastErrorMsg = null
                                navigateWebView(port = activePort, path = activePath, viaProxy = nextProxy)
                            },
                            kind = ButtonKind.Ghost,
                            compact = true,
                        )
                    }
                },
            )
        }

        // Khung chứa WebView theo preset chiều rộng (390dp | 820dp | Full), không rộng hơn chỗ thật có
        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(if (widthPreset == "full" || !targetChosen) 0.dp else 12.dp),
            contentAlignment = Alignment.TopCenter,
        ) {
            if (!targetChosen) {
                if (!portsScanned || loadingPorts) {
                    Row(
                        modifier = Modifier.align(Alignment.Center),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SpinningRing(size = 14.dp, stroke = 1.8.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = "Đang tìm dev server…",
                            color = TextSecondary,
                            fontSize = TextSize.body,
                        )
                    }
                } else {
                    EmptyState(
                        title = "Chưa có dev server nào đang chạy",
                        modifier = Modifier.align(Alignment.Center),
                        hint = "Chạy npm run dev trong Terminal, hoặc nhập cổng ở thanh địa chỉ",
                        icon = Ic.GLOBE,
                        action = {
                            AppButton(
                                label = "Quét lại",
                                onClick = { refreshListeningPorts(autoPickIfCurrentClosed = true) },
                                icon = Ic.REFRESH,
                                loading = loadingPorts,
                            )
                        },
                    )
                }
            } else {
                val presetWidth = when (widthPreset) {
                    "phone" -> 390.dp
                    "tablet" -> 820.dp
                    else -> null
                }
                val frameWidth = presetWidth?.let { minOf(it, maxWidth) }
                val frameShape = RoundedCornerShape(Radius.lg)
                val frameModifier = if (frameWidth == null) {
                    Modifier.fillMaxSize()
                } else {
                    Modifier
                        .width(frameWidth)
                        .fillMaxHeight()
                        .clip(frameShape)
                        .border(1.dp, Hairline, frameShape)
                }

                Column(modifier = frameModifier.background(Color.White)) {
                    if (frameWidth != null && presetWidth != null) {
                        val realDp = frameWidth.value.roundToInt()
                        val presetName = if (widthPreset == "phone") "Điện thoại" else "Tablet"
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(PanelBg)
                                .padding(horizontal = 12.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            Text(
                                text = if (frameWidth < presetWidth) {
                                    "$presetName · $realDp dp (hẹp hơn ${presetWidth.value.roundToInt()})"
                                } else {
                                    "$presetName · $realDp dp"
                                },
                                color = TextMuted,
                                fontSize = TextSize.caption,
                                style = AppTextStyle.copy(fontFeatureSettings = "tnum"),
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                    ) {
                        AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = { ctx ->
                                WebView(ctx).apply {
                                    layoutParams = ViewGroup.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                    )
                                    settings.apply {
                                        javaScriptEnabled = true
                                        domStorageEnabled = true
                                        databaseEnabled = true
                                        loadsImagesAutomatically = true
                                        useWideViewPort = true
                                        loadWithOverviewMode = true
                                        builtInZoomControls = true
                                        displayZoomControls = false
                                        mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                                        cacheMode = WebSettings.LOAD_DEFAULT
                                    }
                                    webChromeClient = object : WebChromeClient() {
                                        override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                            loadProgress = newProgress
                                        }

                                        override fun onReceivedTitle(view: WebView?, title: String?) {
                                            pageTitle = title.orEmpty()
                                        }
                                    }
                                    webViewClient = object : WebViewClient() {
                                        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                            pageLoading = true
                                            canGoBack = view?.canGoBack() == true
                                            canGoForward = view?.canGoForward() == true
                                        }

                                        override fun onPageFinished(view: WebView?, url: String?) {
                                            pageLoading = false
                                            canGoBack = view?.canGoBack() == true
                                            canGoForward = view?.canGoForward() == true
                                        }

                                        override fun onReceivedError(
                                            view: WebView?,
                                            request: WebResourceRequest?,
                                            error: WebResourceError?,
                                        ) {
                                            if (request?.isForMainFrame == true) {
                                                pageLoading = false
                                                val desc = error?.description?.toString().orEmpty()
                                                if (desc.isNotBlank()) {
                                                    lastErrorMsg = "Không tải được trang (:$activePort$activePath): $desc"
                                                }
                                            }
                                        }

                                        override fun shouldInterceptRequest(
                                            view: WebView?,
                                            request: WebResourceRequest?,
                                        ): WebResourceResponse? {
                                            val req = request ?: return null
                                            if (!req.method.equals("GET", ignoreCase = true)) return null
                                            val cleanBase = daemonUrl.trim().trimEnd('/')
                                            val reqUrl = req.url?.toString().orEmpty()
                                            if (!reqUrl.startsWith(cleanBase) || daemonToken.isBlank()) return null

                                            // Nếu tài nguyên con gọi đường dẫn tuyệt đối gốc (vd: /src/main.tsx của Vite),
                                            // ánh xạ về /api/preview/:activePort/... kèm Bearer token của daemon.
                                            val suffix = reqUrl.removePrefix(cleanBase)
                                            val effectiveUrl = when {
                                                suffix.startsWith("/api/preview/") -> reqUrl
                                                !suffix.startsWith("/api/") -> "$cleanBase/api/preview/$activePort${if (suffix.startsWith("/")) suffix else "/$suffix"}"
                                                else -> return null
                                            }

                                            var conn: HttpURLConnection? = null
                                            return try {
                                                conn = (URL(effectiveUrl).openConnection() as HttpURLConnection).apply {
                                                    requestMethod = "GET"
                                                    connectTimeout = 6000
                                                    readTimeout = 15000
                                                    setRequestProperty("Authorization", "Bearer ${daemonToken.trim()}")
                                                    req.requestHeaders["Accept"]?.let { setRequestProperty("Accept", it) }
                                                    req.requestHeaders["User-Agent"]?.let { setRequestProperty("User-Agent", it) }
                                                }
                                                val status = conn.responseCode
                                                val rawContentType = conn.contentType ?: "text/html; charset=utf-8"
                                                val mime = rawContentType.substringBefore(';').trim().ifEmpty { "text/plain" }
                                                val charset = rawContentType.substringAfter("charset=", "utf-8").substringBefore(';').trim().ifEmpty { "utf-8" }
                                                val stream = try {
                                                    if (status in 200..299) conn.inputStream else conn.errorStream
                                                } catch (_: Exception) {
                                                    conn.errorStream
                                                }
                                                val bytes = stream?.use { it.readBytes() } ?: ByteArray(0)
                                                val respHeaders = mutableMapOf<String, String>()
                                                conn.headerFields?.forEach { (k, v) ->
                                                    if (k != null && !v.isNullOrEmpty()) {
                                                        respHeaders[k] = v.joinToString(", ")
                                                    }
                                                }
                                                val reason = conn.responseMessage?.takeIf { it.isNotBlank() } ?: if (status in 200..299) "OK" else "Error"
                                                WebResourceResponse(
                                                    mime,
                                                    charset,
                                                    status,
                                                    reason,
                                                    respHeaders,
                                                    ByteArrayInputStream(bytes),
                                                )
                                            } catch (_: Exception) {
                                                null
                                            } finally {
                                                try {
                                                    conn?.disconnect()
                                                } catch (_: Exception) {
                                                }
                                            }
                                        }
                                    }

                                    webViewInstance = this
                                    // Cổng hệ thống: navigateWebView đã báo lỗi, không tải
                                    if (activePort !in BlockedPreviewPorts) {
                                        val initUrl = buildTargetUrl(activePort, activePath, useDaemonProxy)
                                        if (useDaemonProxy && daemonToken.isNotBlank()) {
                                            loadUrl(initUrl, mapOf("Authorization" to "Bearer ${daemonToken.trim()}"))
                                        } else {
                                            loadUrl(initUrl)
                                        }
                                    }
                                }
                            },
                        )
                        // Thanh tiến trình tải trang: nằm đè lên đầu khung, không đẩy trang xuống
                        if (pageLoading && loadProgress in 1..99) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .fillMaxWidth()
                                    .height(2.dp)
                                    .background(Hairline),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxHeight()
                                        .fillMaxWidth((loadProgress / 100f).coerceIn(0.05f, 1f))
                                        .background(ClaudeAmber),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
