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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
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
    var autoReloadBanner by remember { mutableStateOf<String?>(null) }

    var lastHandledReloadTick by rememberSaveable { mutableIntStateOf(fileChangeReloadTick) }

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
        if (cleanPort in BlockedPreviewPorts) {
            lastErrorMsg = "Cổng :$cleanPort thuộc hệ thống daemon/CDP (8765, 9222, 9224) nên bị chặn bởi quy tắc bảo mật."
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
            listeningPorts = list
            if (autoPickIfCurrentClosed && list.isNotEmpty() && list.none { it.port == activePort }) {
                val firstPort = list.first().port
                navigateWebView(port = firstPort, path = "/")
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
            if (autoReloadOnFileChange) {
                webViewInstance?.reload()
                autoReloadBanner = "Đã tự động tải lại sau khi Agent sửa tệp trong dự án"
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
            lastErrorMsg = "Không mở được trình duyệt ngoài cho $extUrl"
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
        // Hàng 1: Tiêu đề Xem trước + Các cổng đang mở (GET /api/ports) + Auto-reload toggle
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .background(PanelBg)
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconTile(Ic.EYE, ClaudeAmber, boxSize = 36.dp, radius = 10.dp, iconSize = 18.dp)
            Spacer(Modifier.width(10.dp))
            Column {
                Text(
                    text = "Xem trước Web",
                    color = TextPrimary,
                    fontSize = 15.5.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
                Text(
                    text = pageTitle.ifBlank {
                        if (useDaemonProxy) "/api/preview/$activePort$activePath"
                        else "http://127.0.0.1:$activePort$activePath"
                    },
                    color = TextSecondary,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.width(190.dp),
                )
            }

            Spacer(Modifier.width(10.dp))

            // Dải chip các cổng TCP của user thanh đang lắng nghe
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (listeningPorts.isEmpty()) {
                    Text(
                        text = if (loadingPorts) "Đang quét cổng…" else "Chưa phát hiện cổng mở · Nhập cổng bên dưới",
                        color = TextSecondary,
                        fontSize = 11.5.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                } else {
                    listeningPorts.forEach { pItem ->
                        val selected = pItem.port == activePort
                        Row(
                            modifier = Modifier
                                .height(34.dp)
                                .surfaceCard(
                                    radius = 9.dp,
                                    bg = if (selected) CodexGreen.copy(alpha = 0.16f) else CardSurface,
                                    borderColor = if (selected) CodexGreen.copy(alpha = 0.55f) else Hairline,
                                )
                                .clickable {
                                    navigateWebView(port = pItem.port, path = "/")
                                }
                                .padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            StatusDot(if (selected) CodexGreen else TextMuted, size = 6.dp)
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = ":${pItem.port}",
                                color = if (selected) CodexGreen else TextPrimary,
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                style = TextStyle(fontFeatureSettings = "tnum"),
                            )
                            if (pItem.process.isNotBlank()) {
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = pItem.process.take(12),
                                    color = TextSecondary,
                                    fontSize = 10.5.sp,
                                    fontFamily = FontFamily.Monospace,
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.width(8.dp))

            // Công tắc Tự tải lại khi Agent sửa tệp
            Row(
                modifier = Modifier
                    .height(36.dp)
                    .surfaceCard(
                        radius = 9.dp,
                        bg = if (autoReloadOnFileChange) ClaudeAmber.copy(alpha = 0.15f) else CardSurface,
                        borderColor = if (autoReloadOnFileChange) ClaudeAmber.copy(alpha = 0.5f) else Hairline,
                    )
                    .clickable { autoReloadOnFileChange = !autoReloadOnFileChange }
                    .padding(horizontal = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StatusDot(
                    color = if (autoReloadOnFileChange) StatusGreen else TextMuted,
                    size = 6.dp,
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "Tự tải lại khi sửa tệp",
                    color = if (autoReloadOnFileChange) TextPrimary else TextSecondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                )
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
        HDivider()

        // Hàng 2: Thanh địa chỉ (Back, Forward, Cổng :Port, Đường dẫn /Path, Tải lại, Mở trình duyệt) + Khung nhìn (390 | 820 | Full)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(CardSurface)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Back
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .surfaceCard(radius = 8.dp, bg = CodeSurface)
                    .clickable(enabled = canGoBack) { webViewInstance?.goBack() },
                contentAlignment = Alignment.Center,
            ) {
                LineIcon(
                    d = Ic.BACK,
                    color = if (canGoBack) TextPrimary else TextMuted.copy(alpha = 0.4f),
                    size = 15.dp,
                )
            }

            // Ô nhập Cổng (Port)
            Row(
                modifier = Modifier
                    .height(36.dp)
                    .surfaceCard(
                        radius = 9.dp,
                        bg = CodeSurface,
                        borderColor = ClaudeAmber.copy(alpha = 0.45f),
                    )
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Cổng :",
                    color = TextMuted,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                )
                BasicTextField(
                    value = portInput,
                    onValueChange = { raw ->
                        portInput = raw.filter { it.isDigit() }.take(5)
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        imeAction = ImeAction.Go,
                    ),
                    keyboardActions = KeyboardActions(
                        onGo = {
                            val p = portInput.toIntOrNull() ?: activePort
                            navigateWebView(port = p, path = pathInput)
                        },
                    ),
                    textStyle = TextStyle(
                        color = ClaudeAmber,
                        fontSize = 13.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        fontFeatureSettings = "tnum",
                    ),
                    cursorBrush = SolidColor(ClaudeAmber),
                    modifier = Modifier.width(54.dp),
                )
            }

            // Ô nhập Đường dẫn (Path)
            Row(
                modifier = Modifier
                    .width(240.dp)
                    .height(36.dp)
                    .surfaceCard(radius = 9.dp, bg = CodeSurface)
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BasicTextField(
                    value = pathInput,
                    onValueChange = { pathInput = it },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(
                        onGo = {
                            val p = portInput.toIntOrNull() ?: activePort
                            navigateWebView(port = p, path = pathInput)
                        },
                    ),
                    textStyle = TextStyle(
                        color = TextPrimary,
                        fontSize = 13.sp,
                        fontFamily = FontFamily.Monospace,
                    ),
                    cursorBrush = SolidColor(ClaudeAmber),
                    modifier = Modifier.weight(1f),
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(ClaudeAmber)
                        .clickable {
                            val p = portInput.toIntOrNull() ?: activePort
                            navigateWebView(port = p, path = pathInput)
                        }
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                ) {
                    Text(
                        text = "Đi",
                        color = Color(0xFF0B0C0E),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }

            // Nút Tải lại (Reload)
            Row(
                modifier = Modifier
                    .height(36.dp)
                    .surfaceCard(radius = 9.dp, bg = ElevatedSurface)
                    .clickable {
                        autoReloadBanner = null
                        refreshListeningPorts(autoPickIfCurrentClosed = false)
                        val p = portInput.toIntOrNull() ?: activePort
                        if (p != activePort || normalizePath(pathInput) != activePath) {
                            navigateWebView(port = p, path = pathInput)
                        } else {
                            webViewInstance?.reload()
                        }
                    }
                    .padding(horizontal = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (pageLoading) {
                    SpinningRing(color = ClaudeAmber, size = 14.dp, stroke = 1.8.dp)
                } else {
                    LineIcon(Ic.REFRESH, ClaudeAmber, size = 14.dp)
                }
                Spacer(Modifier.width(5.dp))
                Text(
                    text = "Tải lại",
                    color = TextPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            // Bộ chọn kích thước khung nhìn (Phone 390 | Tablet 820 | Full)
            Row(
                modifier = Modifier
                    .height(36.dp)
                    .surfaceCard(radius = 9.dp, bg = CodeSurface)
                    .padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                listOf(
                    "phone" to "Điện thoại 390",
                    "tablet" to "Tablet 820",
                    "full" to "Toàn màn",
                ).forEach { (id, label) ->
                    val active = widthPreset == id
                    Box(
                        modifier = Modifier
                            .height(28.dp)
                            .clip(RoundedCornerShape(7.dp))
                            .background(if (active) ClaudeAmber else Color.Transparent)
                            .clickable { widthPreset = id }
                            .padding(horizontal = 9.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label,
                            color = if (active) Color(0xFF0B0C0E) else TextSecondary,
                            fontSize = 11.5.sp,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                        )
                    }
                }
            }

            // Chuyển đổi Proxy Daemon (/api/preview/:port) vs Trực tiếp (127.0.0.1)
            Box(
                modifier = Modifier
                    .height(36.dp)
                    .surfaceCard(
                        radius = 9.dp,
                        bg = if (useDaemonProxy) CodeSurface else ElevatedSurface,
                    )
                    .clickable {
                        val nextProxy = !useDaemonProxy
                        useDaemonProxy = nextProxy
                        navigateWebView(port = activePort, path = activePath, viaProxy = nextProxy)
                    }
                    .padding(horizontal = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (useDaemonProxy) "Proxy /api/preview" else "Trực tiếp 127.0.0.1",
                    color = if (useDaemonProxy) CodexGreen else GeminiBlue,
                    fontSize = 11.5.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                )
            }

            // Mở trong trình duyệt ngoài
            Row(
                modifier = Modifier
                    .height(36.dp)
                    .surfaceCard(
                        radius = 9.dp,
                        bg = ClaudeAmber.copy(alpha = 0.15f),
                        borderColor = ClaudeAmber.copy(alpha = 0.45f),
                    )
                    .clickable { openExternalBrowser() }
                    .padding(horizontal = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LineIcon(Ic.EXTERNAL_LINK, ClaudeAmber, size = 14.dp)
                Spacer(Modifier.width(5.dp))
                Text(
                    text = "Mở trình duyệt",
                    color = ClaudeAmber,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        HDivider()

        // Thanh tiến trình tải trang mỏng
        if (pageLoading && loadProgress in 1..99) {
            Box(
                modifier = Modifier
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

        if (autoReloadBanner != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(StatusGreen.copy(alpha = 0.14f))
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StatusDot(StatusGreen, size = 6.dp)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = autoReloadBanner.orEmpty(),
                    color = StatusGreen,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "Đóng",
                    color = TextSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.clickable { autoReloadBanner = null },
                )
            }
            HDivider()
        }

        if (lastErrorMsg != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(DangerRed.copy(alpha = 0.14f))
                    .padding(horizontal = 14.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LineIcon(Ic.SHIELD_ALERT, DangerRed, size = 15.dp)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = lastErrorMsg.orEmpty(),
                    color = DangerRed,
                    fontSize = 12.sp,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "Thử trực tiếp 127.0.0.1",
                    color = ClaudeAmber,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.clickable {
                        useDaemonProxy = false
                        lastErrorMsg = null
                        navigateWebView(port = activePort, path = activePath, viaProxy = false)
                    },
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = "Đóng",
                    color = TextSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.clickable { lastErrorMsg = null },
                )
            }
            HDivider()
        }

        // Khung chứa WebView theo preset chiều rộng (390dp | 820dp | Full)
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(CodeSurface)
                .padding(
                    horizontal = if (widthPreset == "full") 0.dp else 12.dp,
                    vertical = if (widthPreset == "full") 0.dp else 10.dp,
                ),
            contentAlignment = Alignment.TopCenter,
        ) {
            val frameModifier = when (widthPreset) {
                "phone" -> Modifier
                    .width(390.dp)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(14.dp))
                    .border(1.5.dp, ClaudeAmber.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                "tablet" -> Modifier
                    .width(820.dp)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(14.dp))
                    .border(1.5.dp, GeminiBlue.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                else -> Modifier.fillMaxSize()
            }

            Column(modifier = frameModifier.background(Color.White)) {
                if (widthPreset != "full") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(PanelBg)
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(width = 36.dp, height = 4.dp)
                                .clip(CircleShape)
                                .background(Hairline),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (widthPreset == "phone") "Khung Điện thoại · 390 dp" else "Khung Máy tính bảng · 820 dp",
                            color = TextMuted,
                            fontSize = 10.5.sp,
                            fontFamily = FontFamily.Monospace,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                        )
                    }
                }

                AndroidView(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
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
                            val initUrl = buildTargetUrl(activePort, activePath, useDaemonProxy)
                            if (useDaemonProxy && daemonToken.isNotBlank()) {
                                loadUrl(initUrl, mapOf("Authorization" to "Bearer ${daemonToken.trim()}"))
                            } else {
                                loadUrl(initUrl)
                            }
                        }
                    },
                )
            }
        }
    }
}
