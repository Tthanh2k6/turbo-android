package vn.trungthanh.turboandroid

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream

// Phát hiện URL dev server cục bộ trong output terminal để gợi ý mở tab Xem trước
private val LocalPreviewUrlRegex = Regex(
    """https?://(?:localhost|127\.0\.0\.1|0\.0\.0\.0):(\d{2,5})(/[^\s"'<>)]*)?""",
    RegexOption.IGNORE_CASE,
)

private val AnsiEscapeStripRegex = Regex("""\u001B\[[0-9;?]*[ -/]*[@-~]""")

private val IgnoredDaemonPorts = setOf(8765, 9222, 9224)

data class PreviewUrlTarget(
    val port: Int,
    val path: String,
    val displayUrl: String,
)

fun extractPreviewUrlTarget(rawText: String): PreviewUrlTarget? {
    val clean = rawText.replace(AnsiEscapeStripRegex, "")
    val matches = LocalPreviewUrlRegex.findAll(clean).toList()
    for (m in matches.asReversed()) {
        val port = m.groupValues[1].toIntOrNull() ?: continue
        if (port in 1..65535 && port !in IgnoredDaemonPorts) {
            val rawPath = m.groupValues.getOrNull(2)?.trim().orEmpty().ifEmpty { "/" }
            val path = if (rawPath.startsWith("/")) rawPath else "/$rawPath"
            return PreviewUrlTarget(
                port = port,
                path = path,
                displayUrl = "http://127.0.0.1:$port$path",
            )
        }
    }
    return null
}

fun normalizeTerminalCwd(rawCwd: String, fallback: String = "/home/thanh"): String {
    val trimmed = rawCwd.trim().trimEnd('/')
    return when {
        trimmed.isEmpty() && rawCwd.trim().startsWith("/") -> "/"
        trimmed.isEmpty() -> fallback.trim().trimEnd('/').ifEmpty { "/home/thanh" }
        else -> trimmed
    }
}

fun folderNameFromCwd(rawCwd: String): String {
    val norm = normalizeTerminalCwd(rawCwd)
    if (norm == "/") return "/"
    return norm.substringAfterLast('/').ifEmpty { norm }
}

private val GenericShellNames = setOf(
    "bash",
    "/bin/bash",
    "sh",
    "/bin/sh",
    "zsh",
    "/bin/zsh",
    "fish",
    "terminal",
    "turbo terminal",
)

fun formatTerminalTabTitle(
    term: TerminalSessionInfo,
    dynamicTitle: String?,
    duplicateIndex: Int = 0,
): String {
    val folder = folderNameFromCwd(term.cwd)
    val dyn = dynamicTitle?.trim().orEmpty()
    val rawTitle = term.title.trim()

    val baseLabel = when {
        dyn.isNotEmpty() && dyn.lowercase() !in GenericShellNames && !dyn.startsWith("bash · ", ignoreCase = true) -> {
            // Nếu title kiểu user@host:/path/to/dir thì lấy phần tên thư mục hoặc lệnh ngắn gọn
            if (dyn.contains(":/") || dyn.contains(":~")) {
                val afterColon = dyn.substringAfterLast(':')
                afterColon.trim().trimEnd('/').substringAfterLast('/').ifEmpty { folder }
            } else {
                dyn.take(24)
            }
        }
        rawTitle.isNotEmpty() && rawTitle.lowercase() !in GenericShellNames -> {
            val stripped = if (rawTitle.startsWith("bash · ", ignoreCase = true)) {
                rawTitle.removePrefix("bash · ").trim()
            } else {
                rawTitle
            }
            if (stripped.lowercase() in GenericShellNames || stripped.isEmpty()) folder else stripped
        }
        else -> folder
    }

    return if (duplicateIndex > 1) "$baseLabel #$duplicateIndex" else baseLabel
}

/**
 * Kho lưu trạng thái phiên Terminal được hoist ra ngoài vòng đời Composable để:
 * 1. Chuyển tab (Chat / Tệp / Git / Terminal) hoặc xoay màn hình không làm mất danh sách tab đang mở
 *    và không tự spawn thêm các tab bash trùng lặp.
 * 2. Lưu lịch sử chunk base64 (giới hạn dung lượng mỗi tab) để khi WebView tạo mới lại sau xoay màn
 *    hoặc quay lại tab Terminal thì phát lại tức thì toàn bộ nội dung terminal.
 */
object TerminalSessionStore {
    private val storeScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val spawnMutex = Mutex()

    private const val MAX_CHUNKS_PER_TERMINAL = 360
    private const val MAX_BASE64_CHARS_PER_TERMINAL = 520_000
    private const val MAX_TAIL_TEXT_CHARS = 4_000

    val terminals = mutableStateListOf<TerminalSessionInfo>()
    var activeTerminalId by mutableStateOf("")
    var fontSizeSp by mutableIntStateOf(13)
    var loadingTerminals by mutableStateOf(false)
    var spawning by mutableStateOf(false)
    var fetchError by mutableStateOf<String?>(null)
    var statusNotice by mutableStateOf<String?>(null)

    val streamConnectedByTerm = mutableStateMapOf<String, Boolean>()
    val lastSeqByTerm = mutableStateMapOf<String, Int>()
    val dynamicTitleByTerm = mutableStateMapOf<String, String>()
    val detectedPreviewByTerm = mutableStateMapOf<String, PreviewUrlTarget>()
    val dismissedPreviewByTerm = mutableStateMapOf<String, String>()
    val lastColsRowsByTerm = mutableStateMapOf<String, Pair<Int, Int>>()

    private val streams = mutableMapOf<String, TerminalSseStream>()
    private val base64HistoryByTerm = mutableMapOf<String, ArrayDeque<String>>()
    private val base64CharsCountByTerm = mutableMapOf<String, Int>()
    private val recentTextTailByTerm = mutableMapOf<String, StringBuilder>()
    private val liveChunkCallbacks = mutableMapOf<String, (String) -> Unit>()

    private var loadedForDaemonKey: String = ""
    private var initialSyncCompleted: Boolean = false

    fun runningTerminals(): List<TerminalSessionInfo> =
        terminals.filter { it.alive && it.state != "exited" }

    fun getHistorySnapshot(termId: String): List<String> {
        return base64HistoryByTerm[termId]?.toList().orEmpty()
    }

    fun getRecentPlainText(termId: String): String {
        return recentTextTailByTerm[termId]?.toString().orEmpty()
    }

    fun registerWebViewConsumer(termId: String, onBase64Chunk: (String) -> Unit) {
        liveChunkCallbacks[termId] = onBase64Chunk
    }

    fun unregisterWebViewConsumer(termId: String) {
        liveChunkCallbacks.remove(termId)
    }

    fun clearTerminalBuffer(termId: String) {
        base64HistoryByTerm[termId]?.clear()
        base64CharsCountByTerm[termId] = 0
        recentTextTailByTerm[termId]?.clear()
    }

    private fun recordBase64Chunk(termId: String, b64Chunk: String) {
        if (b64Chunk.isEmpty()) return
        val deque = base64HistoryByTerm.getOrPut(termId) { ArrayDeque() }
        deque.addLast(b64Chunk)
        var totalChars = (base64CharsCountByTerm[termId] ?: 0) + b64Chunk.length
        while (deque.size > MAX_CHUNKS_PER_TERMINAL || (totalChars > MAX_BASE64_CHARS_PER_TERMINAL && deque.size > 1)) {
            val removed = deque.removeFirst()
            totalChars = (totalChars - removed.length).coerceAtLeast(0)
        }
        base64CharsCountByTerm[termId] = totalChars
        liveChunkCallbacks[termId]?.invoke(b64Chunk)
    }

    private fun recordPlainTextForPreview(termId: String, textChunk: String) {
        if (textChunk.isEmpty()) return
        val sb = recentTextTailByTerm.getOrPut(termId) { StringBuilder() }
        sb.append(textChunk)
        if (sb.length > MAX_TAIL_TEXT_CHARS) {
            sb.delete(0, sb.length - MAX_TAIL_TEXT_CHARS)
        }
        val found = extractPreviewUrlTarget(sb.toString())
        if (found != null) {
            detectedPreviewByTerm[termId] = found
        }
    }

    fun attachStreamIfNeeded(
        daemonUrl: String,
        daemonToken: String,
        term: TerminalSessionInfo,
    ) {
        if (daemonUrl.isBlank() || !term.alive || term.state == "exited") return
        if (streams.containsKey(term.id)) return
        val since = lastSeqByTerm[term.id] ?: 0

        val stream = TerminalSseStream(
            baseUrl = daemonUrl,
            token = daemonToken,
            terminalId = term.id,
            initialSinceSeq = since,
            onConnectionState = { connected ->
                streamConnectedByTerm[term.id] = connected
            },
            onOutput = { chunkText, seq ->
                if (seq > (lastSeqByTerm[term.id] ?: 0)) {
                    lastSeqByTerm[term.id] = seq
                }
                recordPlainTextForPreview(term.id, chunkText)
            },
            onOutputBase64 = { b64Chunk, seq ->
                if (seq > (lastSeqByTerm[term.id] ?: 0)) {
                    lastSeqByTerm[term.id] = seq
                }
                recordBase64Chunk(term.id, b64Chunk)
            },
            onExited = { code ->
                streamConnectedByTerm[term.id] = false
                streams.remove(term.id)?.stop()
                val exitMsg = "\r\n\u001B[33m[Tiến trình đã kết thúc${if (code != null) " (mã $code)" else ""}]\u001B[0m\r\n"
                val exitB64 = Base64.encodeToString(exitMsg.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                recordBase64Chunk(term.id, exitB64)
                val idx = terminals.indexOfFirst { it.id == term.id }
                if (idx >= 0) {
                    terminals[idx] = terminals[idx].copy(alive = false, state = "exited")
                }
            },
        )
        streams[term.id] = stream
        stream.start()
    }

    private fun mergeFetchedRunningTerminals(
        daemonUrl: String,
        daemonToken: String,
        remoteRunning: List<TerminalSessionInfo>,
    ) {
        val uniqueRemote = remoteRunning
            .filter { it.alive && it.state != "exited" }
            .distinctBy { it.id }

        val remoteIds = uniqueRemote.map { it.id }.toSet()

        // Giữ lại các tab đang chạy trên daemon; bỏ các tab đã exited từ phiên cũ để tránh dồn ứ tab bash
        val toRemoveIds = terminals
            .filter { it.id !in remoteIds }
            .map { it.id }

        toRemoveIds.forEach { oldId ->
            streams.remove(oldId)?.stop()
            streamConnectedByTerm.remove(oldId)
            liveChunkCallbacks.remove(oldId)
            terminals.removeAll { it.id == oldId }
        }

        uniqueRemote.forEach { info ->
            val existingIdx = terminals.indexOfFirst { it.id == info.id }
            if (existingIdx >= 0) {
                terminals[existingIdx] = info
            } else {
                terminals.add(info)
            }
            attachStreamIfNeeded(daemonUrl, daemonToken, info)
        }

        if (activeTerminalId.isEmpty() || terminals.none { it.id == activeTerminalId }) {
            activeTerminalId = terminals.firstOrNull { it.alive && it.state != "exited" }?.id
                ?: terminals.firstOrNull()?.id.orEmpty()
        }
    }

    fun ensureInitialized(
        daemonUrl: String,
        daemonToken: String,
        defaultCwd: String,
        requestedCwd: String?,
        defaultCols: Int = 96,
        defaultRows: Int = 28,
    ) {
        if (daemonUrl.isBlank()) return
        val daemonKey = "${daemonUrl.trim()}|${daemonToken.trim()}"

        storeScope.launch {
            spawnMutex.withLock {
                if (loadedForDaemonKey != daemonKey) {
                    // Đổi địa chỉ daemon: dọn sạch kết nối cũ
                    streams.values.forEach { it.stop() }
                    streams.clear()
                    terminals.clear()
                    base64HistoryByTerm.clear()
                    base64CharsCountByTerm.clear()
                    recentTextTailByTerm.clear()
                    streamConnectedByTerm.clear()
                    lastSeqByTerm.clear()
                    dynamicTitleByTerm.clear()
                    detectedPreviewByTerm.clear()
                    dismissedPreviewByTerm.clear()
                    lastColsRowsByTerm.clear()
                    activeTerminalId = ""
                    loadedForDaemonKey = daemonKey
                    initialSyncCompleted = false
                }

                // Nếu người dùng vừa yêu cầu mở Terminal tại một thư mục cụ thể (từ Explorer/Dự án)
                val targetRequestCwd = requestedCwd?.trim()?.takeIf { it.isNotEmpty() }
                if (targetRequestCwd != null) {
                    focusOrSpawnLocked(
                        daemonUrl = daemonUrl,
                        daemonToken = daemonToken,
                        cwd = targetRequestCwd,
                        forceNew = false,
                        cols = defaultCols,
                        rows = defaultRows,
                    )
                    initialSyncCompleted = true
                    return@withLock
                }

                // Nếu đã đồng bộ và đang có ít nhất 1 terminal sống thì chỉ cần nối lại stream nếu thiếu
                val localAlive = runningTerminals()
                if (initialSyncCompleted && localAlive.isNotEmpty()) {
                    localAlive.forEach { attachStreamIfNeeded(daemonUrl, daemonToken, it) }
                    if (activeTerminalId.isEmpty() || terminals.none { it.id == activeTerminalId }) {
                        activeTerminalId = localAlive.first().id
                    }
                    return@withLock
                }

                // Đồng bộ danh sách terminal đang chạy từ GET /api/terminals
                loadingTerminals = true
                fetchError = null
                val res = withContext(Dispatchers.IO) {
                    DaemonApi.fetchTerminals(daemonUrl, daemonToken, includeExited = false)
                }
                loadingTerminals = false

                res.onSuccess { remoteList ->
                    initialSyncCompleted = true
                    mergeFetchedRunningTerminals(daemonUrl, daemonToken, remoteList)
                    val aliveNow = runningTerminals()
                    if (aliveNow.isEmpty()) {
                        // Chỉ auto-spawn đúng 1 terminal khi GET /api/terminals THÀNH CÔNG và danh sách đang trống
                        val startCwd = normalizeTerminalCwd(defaultCwd)
                        spawnLocked(
                            daemonUrl = daemonUrl,
                            daemonToken = daemonToken,
                            cwd = startCwd,
                            cols = defaultCols,
                            rows = defaultRows,
                        )
                    } else {
                        val normDefault = normalizeTerminalCwd(defaultCwd)
                        val matchingProjectTerm = aliveNow.firstOrNull {
                            normalizeTerminalCwd(it.cwd) == normDefault
                        }
                        if (activeTerminalId.isEmpty() || terminals.none { it.id == activeTerminalId }) {
                            activeTerminalId = (matchingProjectTerm ?: aliveNow.first()).id
                        }
                    }
                }.onFailure { err ->
                    // Tuyệt đối KHÔNG tự spawn terminal mới khi GET /api/terminals thất bại / timeout
                    fetchError = err.message ?: "Không kết nối được tới daemon để tải danh sách Terminal."
                }
            }
        }
    }

    fun retryFetchTerminals(
        daemonUrl: String,
        daemonToken: String,
        defaultCwd: String,
        defaultCols: Int = 96,
        defaultRows: Int = 28,
    ) {
        if (daemonUrl.isBlank()) return
        storeScope.launch {
            spawnMutex.withLock {
                loadingTerminals = true
                fetchError = null
                val res = withContext(Dispatchers.IO) {
                    DaemonApi.fetchTerminals(daemonUrl, daemonToken, includeExited = false)
                }
                loadingTerminals = false

                res.onSuccess { remoteList ->
                    initialSyncCompleted = true
                    mergeFetchedRunningTerminals(daemonUrl, daemonToken, remoteList)
                    if (runningTerminals().isEmpty()) {
                        spawnLocked(
                            daemonUrl = daemonUrl,
                            daemonToken = daemonToken,
                            cwd = normalizeTerminalCwd(defaultCwd),
                            cols = defaultCols,
                            rows = defaultRows,
                        )
                    }
                }.onFailure { err ->
                    fetchError = err.message ?: "Không tải được danh sách Terminal từ daemon."
                }
            }
        }
    }

    fun focusOrSpawnForCwd(
        daemonUrl: String,
        daemonToken: String,
        cwd: String,
        forceNew: Boolean = false,
        cols: Int = 96,
        rows: Int = 28,
    ) {
        if (daemonUrl.isBlank()) return
        storeScope.launch {
            spawnMutex.withLock {
                focusOrSpawnLocked(
                    daemonUrl = daemonUrl,
                    daemonToken = daemonToken,
                    cwd = cwd,
                    forceNew = forceNew,
                    cols = cols,
                    rows = rows,
                )
            }
        }
    }

    private suspend fun focusOrSpawnLocked(
        daemonUrl: String,
        daemonToken: String,
        cwd: String,
        forceNew: Boolean,
        cols: Int,
        rows: Int,
    ) {
        val normTarget = normalizeTerminalCwd(cwd)

        if (!forceNew) {
            val localMatch = runningTerminals().firstOrNull {
                normalizeTerminalCwd(it.cwd) == normTarget
            }
            if (localMatch != null) {
                activeTerminalId = localMatch.id
                attachStreamIfNeeded(daemonUrl, daemonToken, localMatch)
                return
            }
        }

        // Luôn đối chiếu với GET /api/terminals trước khi POST tạo mới để chống trùng lặp
        val remoteRes = withContext(Dispatchers.IO) {
            DaemonApi.fetchTerminals(daemonUrl, daemonToken, includeExited = false)
        }
        remoteRes.onSuccess { remoteList ->
            fetchError = null
            initialSyncCompleted = true
            mergeFetchedRunningTerminals(daemonUrl, daemonToken, remoteList)
        }.onFailure { err ->
            if (!forceNew && runningTerminals().isEmpty()) {
                fetchError = err.message ?: "Không kiểm tra được danh sách Terminal hiện có."
                return
            }
        }

        if (!forceNew) {
            val matchedAfterSync = runningTerminals().firstOrNull {
                normalizeTerminalCwd(it.cwd) == normTarget
            }
            if (matchedAfterSync != null) {
                activeTerminalId = matchedAfterSync.id
                attachStreamIfNeeded(daemonUrl, daemonToken, matchedAfterSync)
                return
            }
        }

        spawnLocked(
            daemonUrl = daemonUrl,
            daemonToken = daemonToken,
            cwd = normTarget,
            cols = cols,
            rows = rows,
        )
    }

    private suspend fun spawnLocked(
        daemonUrl: String,
        daemonToken: String,
        cwd: String,
        cols: Int,
        rows: Int,
    ) {
        if (spawning) return
        spawning = true
        statusNotice = null
        val cleanCwd = normalizeTerminalCwd(cwd)
        val res = withContext(Dispatchers.IO) {
            DaemonApi.createTerminal(
                baseUrl = daemonUrl,
                token = daemonToken,
                cwd = cleanCwd,
                cols = cols,
                rows = rows,
            )
        }
        spawning = false
        res.onSuccess { info ->
            fetchError = null
            val existingIdx = terminals.indexOfFirst { it.id == info.id }
            if (existingIdx >= 0) {
                terminals[existingIdx] = info
            } else {
                terminals.add(info)
            }
            activeTerminalId = info.id
            attachStreamIfNeeded(daemonUrl, daemonToken, info)
        }.onFailure { err ->
            statusNotice = "Không mở được Terminal: ${err.message}"
        }
    }

    fun closeTerminalTab(
        daemonUrl: String,
        daemonToken: String,
        termId: String,
    ) {
        streams.remove(termId)?.stop()
        streamConnectedByTerm.remove(termId)
        lastSeqByTerm.remove(termId)
        dynamicTitleByTerm.remove(termId)
        detectedPreviewByTerm.remove(termId)
        dismissedPreviewByTerm.remove(termId)
        lastColsRowsByTerm.remove(termId)
        base64HistoryByTerm.remove(termId)
        base64CharsCountByTerm.remove(termId)
        recentTextTailByTerm.remove(termId)
        liveChunkCallbacks.remove(termId)

        val idx = terminals.indexOfFirst { it.id == termId }
        if (idx >= 0) {
            terminals.removeAt(idx)
        }
        if (activeTerminalId == termId) {
            activeTerminalId = runningTerminals().lastOrNull()?.id
                ?: terminals.lastOrNull()?.id.orEmpty()
        }
        storeScope.launch(Dispatchers.IO) {
            DaemonApi.killTerminal(daemonUrl, daemonToken, termId)
        }
    }
}

private fun colorToCssHex(color: Color): String {
    val argb = color.toArgb()
    val r = (argb shr 16) and 0xFF
    val g = (argb shr 8) and 0xFF
    val b = argb and 0xFF
    return String.format("#%02X%02X%02X", r, g, b)
}

private fun buildXtermThemeJson(): String {
    val palette = AppThemeState.palette
    val isLight = !palette.isDark
    val bgHex = colorToCssHex(CodeSurface)
    val fgHex = colorToCssHex(TextPrimary)
    val accentHex = colorToCssHex(ClaudeAmber)
    val selectionCss = if (isLight) "rgba(59, 130, 246, 0.24)" else "rgba(59, 130, 246, 0.30)"

    return JSONObject().apply {
        put("background", bgHex)
        put("foreground", fgHex)
        put("cursor", accentHex)
        put("cursorAccent", bgHex)
        put("selectionBackground", selectionCss)
        if (isLight) {
            put("black", "#18181A")
            put("red", "#DC2626")
            put("green", "#059669")
            put("yellow", "#D97706")
            put("blue", "#2563EB")
            put("magenta", "#7C3AED")
            put("cyan", "#0891B2")
            put("white", "#F4F2ED")
            put("brightBlack", "#575653")
            put("brightRed", "#EF4444")
            put("brightGreen", "#10B981")
            put("brightYellow", "#F59E0B")
            put("brightBlue", "#3B82F6")
            put("brightMagenta", "#A78BFA")
            put("brightCyan", "#06B6D4")
            put("brightWhite", "#18181A")
        } else {
            put("black", "#131518")
            put("red", "#EF4444")
            put("green", "#10B981")
            put("yellow", "#F59E0B")
            put("blue", "#3B82F6")
            put("magenta", "#A78BFA")
            put("cyan", "#06B6D4")
            put("white", "#E5E7EB")
            put("brightBlack", "#6B7280")
            put("brightRed", "#F87171")
            put("brightGreen", "#34D399")
            put("brightYellow", "#FBBF24")
            put("brightBlue", "#60A5FA")
            put("brightMagenta", "#C4B5FD")
            put("brightCyan", "#22D3EE")
            put("brightWhite", "#FFFFFF")
        }
    }.toString()
}

private class TerminalJsBridge(
    private val mainHandler: Handler,
    private val onReadyCallback: (cols: Int, rows: Int) -> Unit,
    private val onDataCallback: (data: String) -> Unit,
    private val onResizeCallback: (cols: Int, rows: Int) -> Unit,
    private val onTitleCallback: (title: String) -> Unit,
    private val onLinkCallback: (url: String) -> Unit,
    private val onPinchZoomCallback: (stepDelta: Int) -> Unit,
) {
    @JavascriptInterface
    fun onReady(cols: Int, rows: Int) {
        val safeCols = cols.coerceIn(20, 300)
        val safeRows = rows.coerceIn(5, 150)
        mainHandler.post {
            onReadyCallback(safeCols, safeRows)
        }
    }

    @JavascriptInterface
    fun onData(str: String?) {
        if (str.isNullOrEmpty()) return
        mainHandler.post {
            onDataCallback(str)
        }
    }

    @JavascriptInterface
    fun onResize(cols: Int, rows: Int) {
        val safeCols = cols.coerceIn(20, 300)
        val safeRows = rows.coerceIn(5, 150)
        mainHandler.post {
            onResizeCallback(safeCols, safeRows)
        }
    }

    @JavascriptInterface
    fun onTitle(title: String?) {
        val clean = title?.trim().orEmpty()
        mainHandler.post {
            onTitleCallback(clean)
        }
    }

    @JavascriptInterface
    fun onLink(url: String?) {
        val clean = url?.trim().orEmpty()
        if (clean.isEmpty()) return
        mainHandler.post {
            onLinkCallback(clean)
        }
    }

    @JavascriptInterface
    fun onPinchZoom(stepDelta: Int) {
        if (stepDelta == 0) return
        mainHandler.post {
            onPinchZoomCallback(stepDelta)
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
private fun createConfiguredXtermWebView(
    context: Context,
    bridge: TerminalJsBridge,
): WebView {
    return WebView(context).apply {
        layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
        setBackgroundColor(AndroidColor.parseColor(colorToCssHex(CodeSurface)))
        isFocusable = true
        isFocusableInTouchMode = true
        overScrollMode = View.OVER_SCROLL_NEVER
        isVerticalScrollBarEnabled = false
        isHorizontalScrollBarEnabled = false

        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = false
            databaseEnabled = false
            allowFileAccess = false
            allowContentAccess = false
            @Suppress("DEPRECATION")
            allowFileAccessFromFileURLs = false
            @Suppress("DEPRECATION")
            allowUniversalAccessFromFileURLs = false
            blockNetworkLoads = true
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            cacheMode = WebSettings.LOAD_NO_CACHE
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
            mediaPlaybackRequiresUserGesture = true
            textZoom = 100
        }

        addJavascriptInterface(bridge, "AndroidBridge")

        webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?,
            ): WebResourceResponse? {
                val url = request?.url?.toString().orEmpty()
                // The page itself is loaded with loadDataWithBaseURL, so its main-frame request is a data: URL.
                if (url.startsWith("data:") || url.startsWith("about:") || url.startsWith("blob:")) return null
                val prefix = "file:///android_asset/xterm/"
                if (url.startsWith(prefix)) {
                    val relPath = url
                        .removePrefix("file:///android_asset/")
                        .substringBefore('?')
                        .substringBefore('#')
                    if (!relPath.contains("..") && relPath.startsWith("xterm/")) {
                        val mime = when {
                            relPath.endsWith(".html", ignoreCase = true) -> "text/html"
                            relPath.endsWith(".css", ignoreCase = true) -> "text/css"
                            relPath.endsWith(".js", ignoreCase = true) -> "application/javascript"
                            else -> "application/octet-stream"
                        }
                        return try {
                            val stream = context.assets.open(relPath)
                            WebResourceResponse(mime, "UTF-8", stream)
                        } catch (_: Exception) {
                            WebResourceResponse(
                                "text/plain",
                                "UTF-8",
                                404,
                                "Not Found",
                                emptyMap(),
                                ByteArrayInputStream(ByteArray(0)),
                            )
                        }
                    }
                }
                return WebResourceResponse(
                    "text/plain",
                    "UTF-8",
                    403,
                    "Forbidden",
                    emptyMap(),
                    ByteArrayInputStream(ByteArray(0)),
                )
            }

            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?,
            ): Boolean {
                val targetUrl = request?.url?.toString().orEmpty()
                if (targetUrl.startsWith("file:///android_asset/xterm/")) {
                    return false
                }
                if (targetUrl.startsWith("http://") || targetUrl.startsWith("https://")) {
                    bridge.onLink(targetUrl)
                }
                return true
            }
        }

        val htmlContent = try {
            context.assets.open("xterm/terminal.html").bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (_: Exception) {
            "<html><body style='background:#0B0C0E;color:#EF4444;font-family:monospace;padding:16px'>Không nạp được xterm/terminal.html</body></html>"
        }

        loadDataWithBaseURL(
            "file:///android_asset/xterm/terminal.html",
            htmlContent,
            "text/html",
            "UTF-8",
            null,
        )
    }
}

@Composable
fun TerminalScreen(
    daemonUrl: String,
    daemonToken: String,
    selectedProjectPath: String = "/home/thanh",
    projectRoot: String = selectedProjectPath,
    projects: List<ProjectItem> = emptyList(),
    sidePanelCollapsed: Boolean = true,
    onToggleSidePanel: (() -> Unit)? = null,
    pendingTerminalCwd: String? = null,
    onConsumePendingTerminalCwd: () -> Unit = {},
    onSelectProjectPath: (path: String) -> Unit = {},
    onOpenPreview: (port: Int, path: String) -> Unit = { _, _ -> },
    onOpenCommandPalette: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val effectiveProjectRoot = projectRoot.trim().ifEmpty { selectedProjectPath.trim() }.ifEmpty { "/home/thanh" }

    val terminals = TerminalSessionStore.terminals
    val activeTerminalId = TerminalSessionStore.activeTerminalId
    val fontSizeSp = TerminalSessionStore.fontSizeSp
    val loadingTerminals = TerminalSessionStore.loadingTerminals
    val spawning = TerminalSessionStore.spawning
    val fetchError = TerminalSessionStore.fetchError
    val statusNotice = TerminalSessionStore.statusNotice

    var ctrlLocked by remember { mutableStateOf(false) }
    var altLocked by remember { mutableStateOf(false) }
    var showFolderPicker by remember { mutableStateOf(false) }
    var showProjectSwitcher by remember { mutableStateOf(false) }
    var pendingPreviewConfirm by remember { mutableStateOf<PreviewUrlTarget?>(null) }

    // Quản lý 1 WebView cho mỗi tab đang mở trong FrameLayout container
    val webViewsByTermId = remember { mutableMapOf<String, WebView>() }
    val readyTermIds = remember { mutableStateMapOf<String, Boolean>() }
    var containerFrame by remember { mutableStateOf<FrameLayout?>(null) }

    val activeTerm = terminals.firstOrNull { it.id == activeTerminalId }
        ?: terminals.firstOrNull { it.alive && it.state != "exited" }
        ?: terminals.firstOrNull()

    fun sendInputToTerminal(termId: String, rawData: String) {
        if (termId.isEmpty() || rawData.isEmpty()) return
        scope.launch(Dispatchers.IO) {
            DaemonApi.sendTerminalInput(daemonUrl, daemonToken, termId, rawData)
        }
    }

    fun dispatchUserInputWithModifiers(termId: String, rawData: String) {
        if (termId.isEmpty() || rawData.isEmpty()) return
        var payload = rawData
        if (ctrlLocked && payload.length == 1) {
            val ch = payload[0]
            val code = ch.uppercaseChar().code
            payload = when {
                code in 64..95 -> (code and 0x1F).toChar().toString()
                ch == ' ' -> "\u0000"
                else -> payload
            }
            ctrlLocked = false
        }
        if (altLocked) {
            payload = "\u001B$payload"
            altLocked = false
        }
        sendInputToTerminal(termId, payload)
    }

    fun sendResizeToDaemon(termId: String, cols: Int, rows: Int) {
        if (termId.isEmpty() || cols < 20 || rows < 5) return
        val prev = TerminalSessionStore.lastColsRowsByTerm[termId]
        if (prev != null && prev.first == cols && prev.second == rows) return
        TerminalSessionStore.lastColsRowsByTerm[termId] = cols to rows
        scope.launch(Dispatchers.IO) {
            DaemonApi.resizeTerminal(daemonUrl, daemonToken, termId, cols, rows)
        }
    }

    fun focusActiveWebView() {
        val currentId = activeTerm?.id ?: return
        val wv = webViewsByTermId[currentId] ?: return
        wv.requestFocus()
        if (readyTermIds[currentId] == true) {
            wv.evaluateJavascript("window.focus && window.focus();", null)
        }
    }

    fun handleTappedUrl(termId: String, url: String) {
        val previewTarget = extractPreviewUrlTarget(url)
        if (previewTarget != null) {
            TerminalSessionStore.detectedPreviewByTerm[termId] = previewTarget
            TerminalSessionStore.dismissedPreviewByTerm.remove(termId)
            pendingPreviewConfirm = previewTarget
            return
        }
        if (url.startsWith("http://") || url.startsWith("https://")) {
            try {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
            } catch (_: Exception) {
                TerminalSessionStore.statusNotice = "Không mở được liên kết: $url"
            }
        }
    }

    fun pasteFromClipboard() {
        val term = activeTerm ?: return
        try {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            val clipText = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
            if (clipText.isNotEmpty()) {
                val wv = webViewsByTermId[term.id]
                if (wv != null && readyTermIds[term.id] == true) {
                    val quoted = JSONObject.quote(clipText)
                    wv.evaluateJavascript("window.paste($quoted);", null)
                } else {
                    sendInputToTerminal(term.id, clipText)
                }
            } else {
                TerminalSessionStore.statusNotice = "Bộ nhớ tạm đang trống"
            }
        } catch (_: Exception) {
            TerminalSessionStore.statusNotice = "Không đọc được bộ nhớ tạm"
        }
    }

    fun copyScreenText() {
        val term = activeTerm ?: return
        val wv = webViewsByTermId[term.id]
        if (wv != null && readyTermIds[term.id] == true) {
            wv.evaluateJavascript("(window.getSelectionOrBuffer && window.getSelectionOrBuffer()) || ''") { rawJsonResult ->
                val extracted = try {
                    if (!rawJsonResult.isNullOrBlank() && rawJsonResult != "null") {
                        JSONArray("[$rawJsonResult]").optString(0, "")
                    } else {
                        ""
                    }
                } catch (_: Exception) {
                    ""
                }.ifBlank {
                    TerminalSessionStore.getRecentPlainText(term.id)
                }

                if (extracted.isNotBlank()) {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("Terminal Output", extracted))
                    TerminalSessionStore.statusNotice = "Đã chép nội dung Terminal vào bộ nhớ tạm"
                } else {
                    TerminalSessionStore.statusNotice = "Chưa có nội dung để sao chép"
                }
            }
        } else {
            val fallback = TerminalSessionStore.getRecentPlainText(term.id)
            if (fallback.isNotBlank()) {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("Terminal Output", fallback))
                TerminalSessionStore.statusNotice = "Đã chép nội dung Terminal vào bộ nhớ tạm"
            }
        }
    }

    fun clearActiveTerminalDisplay() {
        val term = activeTerm ?: return
        TerminalSessionStore.clearTerminalBuffer(term.id)
        val wv = webViewsByTermId[term.id]
        if (wv != null && readyTermIds[term.id] == true) {
            wv.evaluateJavascript("window.reset && window.reset();", null)
        }
        sendInputToTerminal(term.id, "\u000C")
    }

    fun updateFontSize(newSizeSp: Int) {
        val clamped = newSizeSp.coerceIn(9, 24)
        if (TerminalSessionStore.fontSizeSp == clamped) return
        TerminalSessionStore.fontSizeSp = clamped
        webViewsByTermId.forEach { (termId, wv) ->
            if (readyTermIds[termId] == true) {
                wv.evaluateJavascript("window.setFontSize($clamped);", null)
            }
        }
    }

    // Khởi tạo hoặc đồng bộ danh sách terminal khi vào màn hình
    LaunchedEffect(daemonUrl, daemonToken) {
        val reqCwd = pendingTerminalCwd?.trim()?.takeIf { it.isNotEmpty() }
        if (reqCwd != null) {
            onConsumePendingTerminalCwd()
        }
        TerminalSessionStore.ensureInitialized(
            daemonUrl = daemonUrl,
            daemonToken = daemonToken,
            defaultCwd = effectiveProjectRoot,
            requestedCwd = reqCwd,
        )
    }

    // Xử lý yêu cầu "Mở Terminal tại đây" khi đã ở sẵn trong màn hình Terminal
    LaunchedEffect(pendingTerminalCwd) {
        val targetCwd = pendingTerminalCwd?.trim().orEmpty()
        if (targetCwd.isNotEmpty() && daemonUrl.isNotBlank()) {
            onConsumePendingTerminalCwd()
            TerminalSessionStore.focusOrSpawnForCwd(
                daemonUrl = daemonUrl,
                daemonToken = daemonToken,
                cwd = targetCwd,
                forceNew = false,
            )
        }
    }

    // Cập nhật bảng màu xterm khi người dùng chuyển giao diện Sáng / Tối hoặc đổi bảng màu
    val currentPalette = AppThemeState.palette
    LaunchedEffect(currentPalette) {
        val themeJsonQuoted = JSONObject.quote(buildXtermThemeJson())
        val bgInt = AndroidColor.parseColor(colorToCssHex(CodeSurface))
        webViewsByTermId.forEach { (termId, wv) ->
            wv.setBackgroundColor(bgInt)
            if (readyTermIds[termId] == true) {
                wv.evaluateJavascript("window.setTheme($themeJsonQuoted);", null)
            }
        }
    }

    // Đồng bộ danh sách WebView con theo các tab đang mở và tab đang chọn
    val openTermIds = terminals.map { it.id }
    LaunchedEffect(openTermIds, activeTerm?.id, containerFrame) {
        val frame = containerFrame ?: return@LaunchedEffect
        val openSet = openTermIds.toSet()

        // Huỷ các WebView của những tab đã đóng
        val obsoleteIds = webViewsByTermId.keys.filter { it !in openSet }
        obsoleteIds.forEach { closedId ->
            TerminalSessionStore.unregisterWebViewConsumer(closedId)
            readyTermIds.remove(closedId)
            webViewsByTermId.remove(closedId)?.let { oldWv ->
                try {
                    frame.removeView(oldWv)
                    oldWv.stopLoading()
                    oldWv.removeJavascriptInterface("AndroidBridge")
                    oldWv.destroy()
                } catch (_: Exception) {
                }
            }
        }

        // Tạo WebView cho các tab mới và bật hiển thị cho tab đang chọn
        val currentActiveId = activeTerm?.id.orEmpty()
        terminals.forEach { term ->
            val termId = term.id
            var wv = webViewsByTermId[termId]
            if (wv == null) {
                val bridge = TerminalJsBridge(
                    mainHandler = mainHandler,
                    onReadyCallback = { cols, rows ->
                        val targetWv = webViewsByTermId[termId] ?: return@TerminalJsBridge
                        readyTermIds[termId] = true
                        val themeJsonQuoted = JSONObject.quote(buildXtermThemeJson())
                        val curFontSize = TerminalSessionStore.fontSizeSp
                        targetWv.evaluateJavascript(
                            "window.setTheme($themeJsonQuoted); window.setFontSize($curFontSize);",
                            null,
                        )
                        // Phát lại toàn bộ lịch sử base64 đã lưu của tab này
                        val snapshot = TerminalSessionStore.getHistorySnapshot(termId)
                        if (snapshot.isNotEmpty()) {
                            val jsonArr = JSONArray(snapshot).toString()
                            targetWv.evaluateJavascript("window.writeBatch($jsonArr);", null)
                        }
                        // Đăng ký nhận các chunk base64 tiếp theo theo thời gian thực
                        TerminalSessionStore.registerWebViewConsumer(termId) { b64Chunk ->
                            val liveWv = webViewsByTermId[termId]
                            if (liveWv != null && readyTermIds[termId] == true) {
                                liveWv.evaluateJavascript("window.write('$b64Chunk');", null)
                            }
                        }
                        sendResizeToDaemon(termId, cols, rows)
                        if (termId == TerminalSessionStore.activeTerminalId) {
                            targetWv.requestFocus()
                            targetWv.evaluateJavascript("window.focus && window.focus();", null)
                        }
                    },
                    onDataCallback = { data ->
                        dispatchUserInputWithModifiers(termId, data)
                    },
                    onResizeCallback = { cols, rows ->
                        sendResizeToDaemon(termId, cols, rows)
                    },
                    onTitleCallback = { title ->
                        if (title.isNotEmpty()) {
                            TerminalSessionStore.dynamicTitleByTerm[termId] = title
                        }
                    },
                    onLinkCallback = { url ->
                        handleTappedUrl(termId, url)
                    },
                    onPinchZoomCallback = { stepDelta ->
                        updateFontSize(TerminalSessionStore.fontSizeSp + stepDelta)
                    },
                )
                wv = createConfiguredXtermWebView(context, bridge)
                webViewsByTermId[termId] = wv
                frame.addView(wv)
            }

            val isSelected = termId == currentActiveId
            wv.visibility = if (isSelected) View.VISIBLE else View.INVISIBLE
            if (isSelected && readyTermIds[termId] == true) {
                wv.requestFocus()
                wv.evaluateJavascript("window.fit && window.fit(); window.focus && window.focus();", null)
            }
        }
    }

    // Khi rời màn hình Terminal hoặc xoay màn hình, giải phóng các WebView gắn với Activity Context cũ
    // trong khi vẫn giữ nguyên các phiên PTY và luồng SSE trong TerminalSessionStore
    DisposableEffect(Unit) {
        onDispose {
            val frame = containerFrame
            webViewsByTermId.forEach { (termId, wv) ->
                TerminalSessionStore.unregisterWebViewConsumer(termId)
                try {
                    frame?.removeView(wv)
                    wv.stopLoading()
                    wv.removeJavascriptInterface("AndroidBridge")
                    wv.destroy()
                } catch (_: Exception) {
                }
            }
            webViewsByTermId.clear()
            readyTermIds.clear()
            containerFrame = null
        }
    }

    // Tính số thứ tự cho các tab trùng tên thư mục để người dùng dễ phân biệt
    val tabLabelsById = remember(
        terminals.toList(),
        TerminalSessionStore.dynamicTitleByTerm.toMap(),
    ) {
        val countsByBase = mutableMapOf<String, Int>()
        val totalsByBase = mutableMapOf<String, Int>()
        terminals.forEach { t ->
            val base = formatTerminalTabTitle(t, TerminalSessionStore.dynamicTitleByTerm[t.id], 0)
            totalsByBase[base] = (totalsByBase[base] ?: 0) + 1
        }
        val result = mutableMapOf<String, String>()
        terminals.forEach { t ->
            val base = formatTerminalTabTitle(t, TerminalSessionStore.dynamicTitleByTerm[t.id], 0)
            val total = totalsByBase[base] ?: 1
            if (total > 1) {
                val idx = (countsByBase[base] ?: 0) + 1
                countsByBase[base] = idx
                result[t.id] = formatTerminalTabTitle(t, TerminalSessionStore.dynamicTitleByTerm[t.id], idx)
            } else {
                result[t.id] = base
            }
        }
        result
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBg)
            .imePadding(),
    ) {
        // ───────────────────────────── Thanh Tab Terminal + Thư mục + Cỡ chữ ─────────────────────────────
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(PanelBg)
                .padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onToggleSidePanel != null) {
                HeaderSidebarToggleButton(
                    isPanelVisible = !sidePanelCollapsed,
                    onToggle = onToggleSidePanel,
                )
                Spacer(Modifier.width(8.dp))
            }

            // Nút chuyển nhanh Dự án hoặc chọn thư mục mở Terminal
            val activeFolderName = folderNameFromCwd(activeTerm?.cwd ?: effectiveProjectRoot)
            Row(
                modifier = Modifier
                    .height(32.dp)
                    .surfaceCard(
                        radius = 8.dp,
                        bg = ClaudeAmber.copy(alpha = 0.14f),
                        borderColor = ClaudeAmber.copy(alpha = 0.45f),
                    )
                    .clickable {
                        if (projects.isNotEmpty()) {
                            showProjectSwitcher = true
                        } else {
                            showFolderPicker = true
                        }
                    }
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LineIcon(Ic.FOLDER, ClaudeAmber, size = 14.dp)
                Spacer(Modifier.width(5.dp))
                Text(
                    text = activeFolderName,
                    color = TextPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 120.dp),
                )
                Spacer(Modifier.width(4.dp))
                LineIcon(Ic.CHEVRON_DOWN, ClaudeAmber, size = 12.dp)
            }

            Spacer(Modifier.width(6.dp))

            // Nút Duyệt thư mục tuỳ ý
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .surfaceCard(radius = 8.dp, bg = CardSurface)
                    .clickable { showFolderPicker = true },
                contentAlignment = Alignment.Center,
            ) {
                LineIcon(Ic.FOLDER_PLUS, TextSecondary, size = 14.dp)
            }

            Spacer(Modifier.width(8.dp))

            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                terminals.forEach { term ->
                    val isSelected = term.id == activeTerm?.id
                    val isConnected = TerminalSessionStore.streamConnectedByTerm[term.id] == true
                    val isExited = !term.alive || term.state == "exited"
                    val dotColor = when {
                        isExited -> TextMuted
                        isConnected -> StatusGreen
                        else -> ClaudeAmber
                    }
                    val tabLabel = tabLabelsById[term.id] ?: folderNameFromCwd(term.cwd)

                    Row(
                        modifier = Modifier
                            .height(32.dp)
                            .surfaceCard(
                                radius = 8.dp,
                                bg = if (isSelected) ClaudeAmber.copy(alpha = 0.16f) else CardSurface,
                                borderColor = if (isSelected) ClaudeAmber else Hairline,
                            )
                            .clickable {
                                TerminalSessionStore.activeTerminalId = term.id
                                TerminalSessionStore.attachStreamIfNeeded(daemonUrl, daemonToken, term)
                            }
                            .padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        StatusDot(dotColor, size = 6.dp)
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = tabLabel,
                            color = if (isSelected) ClaudeAmber else TextPrimary,
                            fontSize = 12.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (isExited) {
                            Spacer(Modifier.width(5.dp))
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(DangerRed.copy(alpha = 0.16f))
                                    .padding(horizontal = 4.dp, vertical = 1.dp),
                            ) {
                                Text(
                                    text = "Đã thoát",
                                    color = DangerRed,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        Box(
                            modifier = Modifier
                                .size(18.dp)
                                .clip(CircleShape)
                                .clickable {
                                    TerminalSessionStore.closeTerminalTab(daemonUrl, daemonToken, term.id)
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            LineIcon(Ic.CLOSE, TextMuted, size = 11.dp)
                        }
                    }
                }

                // Nút + Tạo tab Terminal mới
                Row(
                    modifier = Modifier
                        .height(32.dp)
                        .surfaceCard(
                            radius = 8.dp,
                            bg = CardSurface,
                            borderColor = ClaudeAmber.copy(alpha = 0.45f),
                        )
                        .clickable(enabled = !spawning) {
                            val targetCwd = activeTerm?.cwd?.ifBlank { effectiveProjectRoot } ?: effectiveProjectRoot
                            TerminalSessionStore.focusOrSpawnForCwd(
                                daemonUrl = daemonUrl,
                                daemonToken = daemonToken,
                                cwd = targetCwd,
                                forceNew = true,
                            )
                        }
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (spawning) {
                        SpinningRing(color = ClaudeAmber, size = 13.dp)
                    } else {
                        LineIcon(Ic.PLUS, ClaudeAmber, size = 14.dp)
                    }
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "Mới",
                        color = ClaudeAmber,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            Spacer(Modifier.width(8.dp))

            // Điều chỉnh cỡ chữ A- / A+
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .surfaceCard(radius = 7.dp, bg = CardSurface)
                        .clickable { updateFontSize(fontSizeSp - 1) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text("A-", color = TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
                Text(
                    text = "${fontSizeSp}sp",
                    color = TextMuted,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                )
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .surfaceCard(radius = 7.dp, bg = CardSurface)
                        .clickable { updateFontSize(fontSizeSp + 1) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text("A+", color = TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }

            Spacer(Modifier.width(6.dp))

            // Nút mở nhanh Command Palette (Ctrl+K)
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .surfaceCard(radius = 8.dp, bg = CardSurface)
                    .clickable(onClick = onOpenCommandPalette),
                contentAlignment = Alignment.Center,
            ) {
                LineIcon(Ic.SEARCH, TextSecondary, size = 14.dp)
            }
        }

        HDivider()

        // Thanh thông báo lỗi kết nối kèm nút "Thử lại" (không tự động spawn khi lỗi)
        if (fetchError != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(DangerRed.copy(alpha = 0.14f))
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LineIcon(Ic.SHIELD_ALERT, DangerRed, size = 15.dp)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = fetchError,
                    color = DangerRed,
                    fontSize = 12.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(10.dp))
                Row(
                    modifier = Modifier
                        .height(28.dp)
                        .clip(RoundedCornerShape(7.dp))
                        .background(ClaudeAmber)
                        .clickable(enabled = !loadingTerminals) {
                            TerminalSessionStore.retryFetchTerminals(
                                daemonUrl = daemonUrl,
                                daemonToken = daemonToken,
                                defaultCwd = effectiveProjectRoot,
                            )
                        }
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LineIcon(Ic.REFRESH, Color(0xFF0B0C0E), size = 12.dp, stroke = 2.1.dp)
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = "Thử lại",
                        color = Color(0xFF0B0C0E),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
            HDivider()
        }

        // Thanh thông báo nhanh
        if (statusNotice != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ClaudeAmber.copy(alpha = 0.12f))
                    .padding(horizontal = 14.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = statusNotice,
                    color = ClaudeAmber,
                    fontSize = 12.sp,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "Đóng",
                    color = TextSecondary,
                    fontSize = 11.sp,
                    modifier = Modifier.clickable { TerminalSessionStore.statusNotice = null },
                )
            }
            HDivider()
        }

        // Banner gợi ý mở tab Xem trước khi phát hiện URL localhost:<port> trong đầu ra Terminal
        val activeDetectedPreview = activeTerm?.id?.let { TerminalSessionStore.detectedPreviewByTerm[it] }
        val activeDismissedUrl = activeTerm?.id?.let { TerminalSessionStore.dismissedPreviewByTerm[it] }
        if (activeTerm != null && activeDetectedPreview != null && activeDetectedPreview.displayUrl != activeDismissedUrl) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(StatusGreen.copy(alpha = 0.14f))
                    .padding(horizontal = 14.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconTile(
                    d = Ic.GLOBE,
                    color = StatusGreen,
                    boxSize = 26.dp,
                    radius = 7.dp,
                    iconSize = 14.dp,
                )
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "Phát hiện máy chủ web: ${activeDetectedPreview.displayUrl}",
                        color = TextPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Row(
                    modifier = Modifier
                        .height(28.dp)
                        .clip(RoundedCornerShape(7.dp))
                        .background(ClaudeAmber)
                        .clickable {
                            onOpenPreview(activeDetectedPreview.port, activeDetectedPreview.path)
                        }
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LineIcon(Ic.EXTERNAL_LINK, Color(0xFF0B0C0E), size = 12.dp, stroke = 2.dp)
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = "Mở Xem trước",
                        color = Color(0xFF0B0C0E),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .clickable {
                            TerminalSessionStore.dismissedPreviewByTerm[activeTerm.id] =
                                activeDetectedPreview.displayUrl
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    LineIcon(Ic.CLOSE, TextSecondary, size = 12.dp)
                }
            }
            HDivider()
        }

        // ───────────────────────────── Thanh bên thu gọn + Khung hiển thị xterm.js WebView ─────────────────────────────
        Row(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            AnimatedVisibility(
                visible = !sidePanelCollapsed,
                enter = expandHorizontally(animationSpec = tween(180)) + fadeIn(animationSpec = tween(180)),
                exit = shrinkHorizontally(animationSpec = tween(180)) + fadeOut(animationSpec = tween(180)),
            ) {
                Row(Modifier.fillMaxHeight()) {
                    Column(
                        modifier = Modifier
                            .width(220.dp)
                            .fillMaxHeight()
                            .background(PanelBg)
                            .verticalScroll(rememberScrollState())
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "PHIÊN TERMINAL (${terminals.size})",
                            color = TextMuted,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.6.sp,
                        )
                        terminals.forEach { term ->
                            val isSelected = term.id == activeTerm?.id
                            val isConnected = TerminalSessionStore.streamConnectedByTerm[term.id] == true
                            val isExited = !term.alive || term.state == "exited"
                            val dotColor = when {
                                isExited -> TextMuted
                                isConnected -> StatusGreen
                                else -> ClaudeAmber
                            }
                            val tabLabel = tabLabelsById[term.id] ?: folderNameFromCwd(term.cwd)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .surfaceCard(
                                        radius = 9.dp,
                                        bg = if (isSelected) ClaudeAmber.copy(alpha = 0.16f) else CardSurface,
                                        borderColor = if (isSelected) ClaudeAmber else Hairline,
                                    )
                                    .clickable {
                                        TerminalSessionStore.activeTerminalId = term.id
                                        TerminalSessionStore.attachStreamIfNeeded(daemonUrl, daemonToken, term)
                                    }
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                StatusDot(dotColor, size = 6.dp)
                                Spacer(Modifier.width(7.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = tabLabel,
                                        color = if (isSelected) ClaudeAmber else TextPrimary,
                                        fontSize = 12.sp,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
                                        fontFamily = FontFamily.Monospace,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = term.cwd,
                                        color = TextMuted,
                                        fontSize = 10.sp,
                                        fontFamily = FontFamily.Monospace,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .size(20.dp)
                                        .clip(CircleShape)
                                        .clickable {
                                            TerminalSessionStore.closeTerminalTab(daemonUrl, daemonToken, term.id)
                                        },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    LineIcon(Ic.CLOSE, TextMuted, size = 11.dp)
                                }
                            }
                        }

                        if (projects.isNotEmpty()) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "MỞ THEO DỰ ÁN",
                                color = TextMuted,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.6.sp,
                            )
                            projects.forEach { proj ->
                                val isCurrentProj = normalizeTerminalCwd(proj.path) ==
                                    normalizeTerminalCwd(activeTerm?.cwd ?: effectiveProjectRoot)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .surfaceCard(
                                            radius = 8.dp,
                                            bg = if (isCurrentProj) ClaudeAmber.copy(alpha = 0.12f) else CardSurface,
                                            borderColor = if (isCurrentProj) ClaudeAmber.copy(alpha = 0.45f) else Hairline,
                                        )
                                        .clickable {
                                            onSelectProjectPath(proj.path)
                                            TerminalSessionStore.focusOrSpawnForCwd(
                                                daemonUrl = daemonUrl,
                                                daemonToken = daemonToken,
                                                cwd = proj.path,
                                                forceNew = false,
                                            )
                                        }
                                        .padding(horizontal = 10.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    LineIcon(Ic.FOLDER, if (isCurrentProj) ClaudeAmber else TextSecondary, size = 14.dp)
                                    Spacer(Modifier.width(7.dp))
                                    Text(
                                        text = proj.name,
                                        color = TextPrimary,
                                        fontSize = 12.sp,
                                        fontWeight = if (isCurrentProj) FontWeight.Bold else FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                    VDivider()
                }
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .background(CodeSurface),
            ) {
                AndroidView(
                    factory = { ctx ->
                        FrameLayout(ctx).apply {
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT,
                            )
                            setBackgroundColor(AndroidColor.parseColor(colorToCssHex(CodeSurface)))
                            containerFrame = this
                        }
                    },
                    update = { frame ->
                        frame.setBackgroundColor(AndroidColor.parseColor(colorToCssHex(CodeSurface)))
                        if (containerFrame !== frame) {
                            containerFrame = frame
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )

                if (activeTerm == null) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(CodeSurface),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (loadingTerminals || spawning) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                SpinningRing(color = ClaudeAmber, size = 18.dp)
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = "Đang khởi tạo phiên Terminal (PTY)…",
                                    color = TextSecondary,
                                    fontSize = 14.sp,
                                )
                            }
                        } else if (fetchError != null) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.padding(24.dp),
                            ) {
                                IconTile(
                                    d = Ic.SHIELD_ALERT,
                                    color = DangerRed,
                                    boxSize = 48.dp,
                                    radius = 14.dp,
                                    iconSize = 24.dp,
                                )
                                Spacer(Modifier.height(12.dp))
                                Text(
                                    text = "Không tải được danh sách Terminal",
                                    color = TextPrimary,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = fetchError,
                                    color = TextSecondary,
                                    fontSize = 12.5.sp,
                                )
                                Spacer(Modifier.height(14.dp))
                                Row(
                                    modifier = Modifier
                                        .height(38.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(ClaudeAmber)
                                        .clickable {
                                            TerminalSessionStore.retryFetchTerminals(
                                                daemonUrl = daemonUrl,
                                                daemonToken = daemonToken,
                                                defaultCwd = effectiveProjectRoot,
                                            )
                                        }
                                        .padding(horizontal = 16.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    LineIcon(Ic.REFRESH, Color(0xFF0B0C0E), size = 15.dp, stroke = 2.1.dp)
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = "Thử lại kết nối",
                                        color = Color(0xFF0B0C0E),
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }
                        } else {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    text = "Chưa có phiên Terminal nào đang mở",
                                    color = TextSecondary,
                                    fontSize = 14.sp,
                                )
                                Spacer(Modifier.height(10.dp))
                                Row(
                                    modifier = Modifier
                                        .height(36.dp)
                                        .clip(RoundedCornerShape(9.dp))
                                        .background(ClaudeAmber)
                                        .clickable {
                                            TerminalSessionStore.focusOrSpawnForCwd(
                                                daemonUrl = daemonUrl,
                                                daemonToken = daemonToken,
                                                cwd = effectiveProjectRoot,
                                                forceNew = true,
                                            )
                                        }
                                        .padding(horizontal = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    LineIcon(Ic.PLUS, Color(0xFF0B0C0E), size = 14.dp, stroke = 2.1.dp)
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = "Mở Terminal mới",
                                        color = Color(0xFF0B0C0E),
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }
                        }
                    }
                } else {
                    val colsRows = TerminalSessionStore.lastColsRowsByTerm[activeTerm.id]
                        ?: (activeTerm.cols to activeTerm.rows)
                    // Góc dưới bên phải: hiển thị cwd + kích thước cột x dòng
                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(10.dp)
                            .clip(RoundedCornerShape(7.dp))
                            .background(PanelBg.copy(alpha = 0.85f))
                            .border(1.dp, Hairline, RoundedCornerShape(7.dp))
                            .padding(horizontal = 9.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "${activeTerm.cwd} · ${colsRows.first}×${colsRows.second}",
                            color = TextMuted,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                }
            }
        }

        HDivider()

        // ───────────────────────────── Thanh Phím Phụ (Extra Keys Row) ─────────────────────────────
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(PanelBg)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 10.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val activeId = activeTerm?.id.orEmpty()

            ExtraKeyButton("Esc") {
                sendInputToTerminal(activeId, "\u001B")
                focusActiveWebView()
            }
            ExtraKeyButton("Tab") {
                sendInputToTerminal(activeId, "\t")
                focusActiveWebView()
            }
            ExtraKeyButton("Ctrl", active = ctrlLocked) {
                ctrlLocked = !ctrlLocked
                focusActiveWebView()
            }
            ExtraKeyButton("Alt", active = altLocked) {
                altLocked = !altLocked
                focusActiveWebView()
            }

            ExtraKeyButton("↑") {
                sendInputToTerminal(activeId, "\u001B[A")
                focusActiveWebView()
            }
            ExtraKeyButton("↓") {
                sendInputToTerminal(activeId, "\u001B[B")
                focusActiveWebView()
            }
            ExtraKeyButton("←") {
                sendInputToTerminal(activeId, "\u001B[D")
                focusActiveWebView()
            }
            ExtraKeyButton("→") {
                sendInputToTerminal(activeId, "\u001B[C")
                focusActiveWebView()
            }

            ExtraKeyButton("Home") {
                sendInputToTerminal(activeId, "\u001B[H")
                focusActiveWebView()
            }
            ExtraKeyButton("End") {
                sendInputToTerminal(activeId, "\u001B[F")
                focusActiveWebView()
            }
            ExtraKeyButton("PgUp") {
                sendInputToTerminal(activeId, "\u001B[5~")
                focusActiveWebView()
            }
            ExtraKeyButton("PgDn") {
                sendInputToTerminal(activeId, "\u001B[6~")
                focusActiveWebView()
            }

            ExtraKeyButton("-") {
                dispatchUserInputWithModifiers(activeId, "-")
                focusActiveWebView()
            }
            ExtraKeyButton("/") {
                dispatchUserInputWithModifiers(activeId, "/")
                focusActiveWebView()
            }
            ExtraKeyButton("|") {
                dispatchUserInputWithModifiers(activeId, "|")
                focusActiveWebView()
            }
            ExtraKeyButton("~") {
                dispatchUserInputWithModifiers(activeId, "~")
                focusActiveWebView()
            }

            ExtraKeyButton("^C", danger = true) {
                ctrlLocked = false
                sendInputToTerminal(activeId, "\u0003")
                focusActiveWebView()
            }
            ExtraKeyButton("^D") {
                ctrlLocked = false
                sendInputToTerminal(activeId, "\u0004")
                focusActiveWebView()
            }
            ExtraKeyButton("Chép", accent = true) {
                copyScreenText()
            }
            ExtraKeyButton("Dán", accent = true) {
                pasteFromClipboard()
                focusActiveWebView()
            }
            ExtraKeyButton("Xoá màn") {
                clearActiveTerminalDisplay()
                focusActiveWebView()
            }
        }
    }

    // Hộp thoại xác nhận mở URL localhost trong tab Xem trước khi chạm link trong xterm
    if (pendingPreviewConfirm != null) {
        val target = pendingPreviewConfirm!!
        ConfirmActionDialog(
            title = "Mở trong Xem trước?",
            message = "Bạn vừa chạm vào địa chỉ máy chủ cục bộ ${target.displayUrl}. Mở trực tiếp trong tab Xem trước của Turbo Android?",
            confirmLabel = "Mở Xem trước",
            isDanger = false,
            onConfirm = {
                pendingPreviewConfirm = null
                onOpenPreview(target.port, target.path)
            },
            onDismiss = {
                pendingPreviewConfirm = null
            },
        )
    }

    // Hộp thoại chuyển nhanh dự án để mở hoặc chuyển tới tab Terminal tương ứng
    if (showProjectSwitcher) {
        ProjectQuickSwitchDialog(
            currentProjectPath = activeTerm?.cwd ?: effectiveProjectRoot,
            projects = projects,
            onSelectProject = { path ->
                showProjectSwitcher = false
                onSelectProjectPath(path)
                TerminalSessionStore.focusOrSpawnForCwd(
                    daemonUrl = daemonUrl,
                    daemonToken = daemonToken,
                    cwd = path,
                    forceNew = false,
                )
            },
            onBrowseFolder = {
                showProjectSwitcher = false
                showFolderPicker = true
            },
            onDismiss = { showProjectSwitcher = false },
        )
    }

    // Hộp thoại duyệt thư mục tuỳ ý để mở hoặc chuyển tới tab Terminal tại đó
    if (showFolderPicker) {
        FolderPickerDialog(
            daemonUrl = daemonUrl,
            daemonToken = daemonToken,
            initialPath = activeTerm?.cwd ?: effectiveProjectRoot,
            title = "Mở Terminal tại thư mục",
            confirmLabel = "Mở Terminal tại đây",
            onSelectPath = { chosenPath ->
                showFolderPicker = false
                onSelectProjectPath(chosenPath)
                TerminalSessionStore.focusOrSpawnForCwd(
                    daemonUrl = daemonUrl,
                    daemonToken = daemonToken,
                    cwd = chosenPath,
                    forceNew = false,
                )
            },
            onDismiss = { showFolderPicker = false },
        )
    }
}

@Composable
private fun ExtraKeyButton(
    label: String,
    active: Boolean = false,
    danger: Boolean = false,
    accent: Boolean = false,
    onClick: () -> Unit,
) {
    val bg = when {
        active -> ClaudeAmber
        danger -> DangerRed.copy(alpha = 0.14f)
        accent -> ClaudeAmber.copy(alpha = 0.14f)
        else -> CardSurface
    }
    val border = when {
        active -> ClaudeAmber
        danger -> DangerRed.copy(alpha = 0.4f)
        accent -> ClaudeAmber.copy(alpha = 0.45f)
        else -> Hairline
    }
    val fg = when {
        active -> Color(0xFF0B0C0E)
        danger -> DangerRed
        accent -> ClaudeAmber
        else -> TextPrimary
    }

    Box(
        modifier = Modifier
            .height(32.dp)
            .clip(RoundedCornerShape(7.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(7.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = fg,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = FontFamily.Monospace,
        )
    }
}
