package vn.trungthanh.turboandroid

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.LruCache
import android.util.Xml
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.File
import java.io.StringReader
import java.util.Locale
import java.util.zip.ZipInputStream
import kotlin.math.roundToInt

val SupportedImageViewerExtensions = setOf(
    "png", "jpg", "jpeg", "webp", "gif", "bmp", "svg", "ico", "heic", "heif",
)

val SupportedDocumentViewerExtensions = setOf(
    "pdf", "docx", "xlsx", "pptx", "odt", "ods", "csv", "tsv",
)

fun isSupportedRichViewerExtension(ext: String): Boolean {
    val clean = ext.trim().lowercase()
    return clean in SupportedImageViewerExtensions || clean in SupportedDocumentViewerExtensions
}

fun isSpreadsheetExtension(ext: String): Boolean {
    return ext.trim().lowercase() in setOf("xlsx", "ods", "csv", "tsv")
}

private const val MAX_SHEET_ROWS = 5000
private const val MAX_SHEET_COLS = 100

// ───────────────────────────── Kiểm tra FileProvider & Mở ứng dụng ngoài ─────────────────────────────

fun findDeclaredFileProviderAuthority(context: Context): String? {
    return try {
        val pkgInfo = context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.GET_PROVIDERS,
        )
        val providers = pkgInfo.providers ?: return null
        providers.firstOrNull { p ->
            !p.authority.isNullOrBlank() &&
                (p.name?.contains("FileProvider", ignoreCase = true) == true ||
                    p.authority.contains("fileprovider", ignoreCase = true))
        }?.authority
    } catch (_: Exception) {
        null
    }
}

private fun mimeTypeForExtension(ext: String): String {
    return when (ext.lowercase()) {
        "pdf" -> "application/pdf"
        "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
        "odt" -> "application/vnd.oasis.opendocument.text"
        "ods" -> "application/vnd.oasis.opendocument.spreadsheet"
        "csv" -> "text/csv"
        "tsv" -> "text/tab-separated-values"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        "bmp" -> "image/bmp"
        "svg" -> "image/svg+xml"
        "ico" -> "image/x-icon"
        "heic", "heif" -> "image/heic"
        else -> "application/octet-stream"
    }
}

private fun openBytesWithExternalApp(
    context: Context,
    authority: String,
    fileName: String,
    ext: String,
    bytes: ByteArray,
): Result<Unit> {
    return runCatching {
        val dir = File(context.cacheDir, "shared_viewers").apply { mkdirs() }
        val safeName = fileName.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifEmpty { "document.$ext" }
        val targetFile = File(dir, safeName)
        targetFile.writeBytes(bytes)
        val uri = FileProvider.getUriForFile(context, authority, targetFile)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mimeTypeForExtension(ext))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(Intent.createChooser(intent, "Mở $fileName"))
    }
}

// ───────────────────────────── Header chung cho mọi Trình xem tài liệu ─────────────────────────────

@Composable
fun DocumentViewerHeaderBar(
    fileName: String,
    fileSize: Long,
    badgeLabel: String,
    rawBytes: ByteArray?,
    extension: String,
    extraControls: @Composable () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val providerAuthority = remember(context) { findDeclaredFileProviderAuthority(context) }
    var externalOpenError by remember { mutableStateOf<String?>(null) }

    Column(Modifier.fillMaxWidth().background(PanelBg)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .padding(horizontal = 14.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(ClaudeAmber.copy(alpha = 0.16f))
                    .border(1.dp, ClaudeAmber.copy(alpha = 0.45f), RoundedCornerShape(6.dp))
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            ) {
                Text(
                    text = badgeLabel,
                    color = ClaudeAmber,
                    fontSize = 10.5.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = fileName,
                    color = TextPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = formatByteSize(fileSize.takeIf { it > 0L } ?: (rawBytes?.size?.toLong() ?: 0L)),
                    color = TextMuted,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
            }

            extraControls()

            if (providerAuthority != null && rawBytes != null && rawBytes.isNotEmpty()) {
                Spacer(Modifier.width(8.dp))
                Row(
                    modifier = Modifier
                        .height(36.dp)
                        .surfaceCard(radius = 9.dp, bg = CardSurface)
                        .clickable {
                            scope.launch {
                                val res = withContext(Dispatchers.IO) {
                                    openBytesWithExternalApp(
                                        context = context,
                                        authority = providerAuthority,
                                        fileName = fileName,
                                        ext = extension,
                                        bytes = rawBytes,
                                    )
                                }
                                res.onFailure { err ->
                                    externalOpenError = "Không mở được ứng dụng ngoài: ${err.message}"
                                }
                            }
                        }
                        .padding(horizontal = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LineIcon(Ic.EXTERNAL_LINK, ClaudeAmber, size = 14.dp)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Mở bằng ứng dụng khác",
                        color = TextPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
        if (externalOpenError != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(DangerRed.copy(alpha = 0.14f))
                    .padding(horizontal = 14.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = externalOpenError.orEmpty(),
                    color = DangerRed,
                    fontSize = 11.5.sp,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "Đóng",
                    color = TextSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.clickable { externalOpenError = null },
                )
            }
        }
        HDivider()
    }
}

// ───────────────────────────── Trình điều phối DocumentViewerPane ─────────────────────────────

@Composable
fun DocumentViewerPane(
    daemonUrl: String,
    daemonToken: String,
    projectRoot: String,
    tab: OpenEditorTab,
    onReload: () -> Unit,
    onSwitchToTextEditor: (() -> Unit)? = null,
) {
    val ext = tab.extension.lowercase()
    var rawBytes by remember(tab.path, tab.mtime) { mutableStateOf<ByteArray?>(null) }
    var loadingBytes by remember(tab.path, tab.mtime) { mutableStateOf(false) }
    var loadError by remember(tab.path, tab.mtime) { mutableStateOf<String?>(null) }
    var reloadNonce by remember { mutableIntStateOf(0) }

    LaunchedEffect(tab.path, tab.mtime, reloadNonce, daemonUrl, daemonToken) {
        if (ext in SupportedImageViewerExtensions && tab.imageBitmap != null && rawBytes != null) {
            return@LaunchedEffect
        }
        loadingBytes = true
        loadError = null
        val fetched = withContext(Dispatchers.IO) {
            DaemonApi.fetchFileRawBytes(daemonUrl, daemonToken, tab.path, root = projectRoot)
        }
        loadingBytes = false
        if (fetched != null && fetched.isNotEmpty()) {
            rawBytes = fetched
        } else if ((ext == "csv" || ext == "tsv" || ext == "svg") && tab.currentText.isNotEmpty()) {
            rawBytes = tab.currentText.toByteArray(Charsets.UTF_8)
        } else if (!tab.isImage || tab.imageBitmap == null) {
            loadError = "Không tải được dữ liệu tệp (${tab.name}). Kiểm tra kết nối hoặc giới hạn 32 MB."
        }
    }

    when {
        loadingBytes && rawBytes == null && tab.imageBitmap == null -> {
            DocumentLoadingState(fileName = tab.name)
        }
        loadError != null && rawBytes == null && tab.imageBitmap == null -> {
            DocumentErrorState(
                fileName = tab.name,
                message = loadError.orEmpty(),
                onRetry = {
                    reloadNonce++
                    onReload()
                },
            )
        }
        ext in SupportedImageViewerExtensions -> {
            RichImageViewer(
                tab = tab,
                rawBytes = rawBytes,
            )
        }
        ext == "pdf" -> {
            val bytes = rawBytes
            if (bytes != null) {
                PdfDocumentViewer(
                    fileName = tab.name,
                    fileSize = tab.size.takeIf { it > 0L } ?: bytes.size.toLong(),
                    rawBytes = bytes,
                    onRetry = { reloadNonce++ },
                )
            } else {
                DocumentLoadingState(fileName = tab.name)
            }
        }
        ext == "docx" || ext == "odt" -> {
            val bytes = rawBytes
            if (bytes != null) {
                WordDocumentViewer(
                    fileName = tab.name,
                    fileSize = tab.size.takeIf { it > 0L } ?: bytes.size.toLong(),
                    extension = ext,
                    rawBytes = bytes,
                    onRetry = { reloadNonce++ },
                )
            } else {
                DocumentLoadingState(fileName = tab.name)
            }
        }
        ext in setOf("xlsx", "ods", "csv", "tsv") -> {
            val bytes = rawBytes ?: tab.currentText.toByteArray(Charsets.UTF_8)
            SpreadsheetDocumentViewer(
                fileName = tab.name,
                fileSize = tab.size.takeIf { it > 0L } ?: bytes.size.toLong(),
                extension = ext,
                rawBytes = bytes,
                onSwitchToTextEditor = onSwitchToTextEditor,
                onRetry = { reloadNonce++ },
            )
        }
        ext == "pptx" -> {
            val bytes = rawBytes
            if (bytes != null) {
                PresentationDocumentViewer(
                    fileName = tab.name,
                    fileSize = tab.size.takeIf { it > 0L } ?: bytes.size.toLong(),
                    rawBytes = bytes,
                    onRetry = { reloadNonce++ },
                )
            } else {
                DocumentLoadingState(fileName = tab.name)
            }
        }
        else -> {
            DocumentErrorState(
                fileName = tab.name,
                message = "Định dạng .$ext chưa được hỗ trợ xem trực tiếp.",
                onRetry = onReload,
            )
        }
    }
}

@Composable
private fun DocumentLoadingState(fileName: String, detail: String = "Đang phân tích nội dung…") {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(CodeSurface)
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 380.dp)
                .surfaceCard(bg = CardSurface)
                .padding(22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            SpinningRing(color = ClaudeAmber, size = 24.dp, stroke = 2.4.dp)
            Spacer(Modifier.height(12.dp))
            Text(
                text = "Đang mở $fileName",
                color = TextPrimary,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = detail,
                color = TextSecondary,
                fontSize = 12.5.sp,
            )
        }
    }
}

@Composable
private fun DocumentErrorState(
    fileName: String,
    message: String,
    onRetry: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(CodeSurface)
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 440.dp)
                .surfaceCard(bg = CardSurface, borderColor = DangerRed.copy(alpha = 0.45f))
                .padding(22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            IconTile(Ic.SHIELD_ALERT, DangerRed, boxSize = 44.dp, radius = 12.dp, iconSize = 22.dp)
            Spacer(Modifier.height(12.dp))
            Text(
                text = "Không đọc được $fileName",
                color = TextPrimary,
                fontSize = 15.5.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = message,
                color = TextSecondary,
                fontSize = 13.sp,
                lineHeight = 19.sp,
            )
            Spacer(Modifier.height(16.dp))
            Box(
                modifier = Modifier
                    .height(44.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(ClaudeAmber)
                    .clickable(onClick = onRetry)
                    .padding(horizontal = 18.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "Thử tải lại",
                    color = Color(0xFF0B0C0E),
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

// ───────────────────────────── 1. IMAGES VIEWER (Pinch Zoom + Pan + Vừa màn hình / 100%) ─────────────────────────────

@Composable
fun RichImageViewer(
    tab: OpenEditorTab,
    rawBytes: ByteArray?,
) {
    var fitScreenMode by rememberSaveable(tab.path) { mutableStateOf(true) }
    var scale by rememberSaveable(tab.path) { mutableFloatStateOf(1f) }
    var offsetX by remember(tab.path) { mutableFloatStateOf(0f) }
    var offsetY by remember(tab.path) { mutableFloatStateOf(0f) }

    val decodedBitmap = remember(tab.imageBitmap, rawBytes) {
        tab.imageBitmap ?: rawBytes?.let { bytes ->
            runCatching {
                android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
            }.getOrNull()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(CodeSurface),
    ) {
        DocumentViewerHeaderBar(
            fileName = tab.name,
            fileSize = tab.size,
            badgeLabel = tab.extension.uppercase().ifEmpty { "ẢNH" },
            rawBytes = rawBytes,
            extension = tab.extension,
            extraControls = {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    decodedBitmap?.let { bmp ->
                        Text(
                            text = "${bmp.width}×${bmp.height} · ${(scale * 100).roundToInt()}%",
                            color = TextMuted,
                            fontSize = 11.5.sp,
                            fontFamily = FontFamily.Monospace,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                        )
                    }
                    // Toggle "Vừa màn hình / 100%"
                    Row(
                        modifier = Modifier
                            .height(36.dp)
                            .surfaceCard(
                                radius = 9.dp,
                                bg = ClaudeAmber.copy(alpha = 0.16f),
                                borderColor = ClaudeAmber.copy(alpha = 0.5f),
                            )
                            .clickable {
                                if (fitScreenMode && scale == 1f) {
                                    fitScreenMode = false
                                    scale = 1f
                                    offsetX = 0f
                                    offsetY = 0f
                                } else {
                                    fitScreenMode = true
                                    scale = 1f
                                    offsetX = 0f
                                    offsetY = 0f
                                }
                            }
                            .padding(horizontal = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (fitScreenMode && scale == 1f) "Vừa màn hình" else "100%",
                            color = ClaudeAmber,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    if (scale != 1f || offsetX != 0f || offsetY != 0f) {
                        Box(
                            modifier = Modifier
                                .height(36.dp)
                                .surfaceCard(radius = 9.dp, bg = CardSurface)
                                .clickable {
                                    scale = 1f
                                    offsetX = 0f
                                    offsetY = 0f
                                }
                                .padding(horizontal = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "Đặt lại",
                                color = TextSecondary,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            },
        )

        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clipToBounds()
                .pointerInput(tab.path) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        val nextScale = (scale * zoom).coerceIn(0.4f, 6f)
                        scale = nextScale
                        if (nextScale > 1f || !fitScreenMode) {
                            offsetX += pan.x
                            offsetY += pan.y
                        } else {
                            offsetX = 0f
                            offsetY = 0f
                        }
                    }
                }
                .padding(16.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (decodedBitmap != null) {
                val density = LocalDensity.current
                val bmpWidthDp = with(density) { decodedBitmap.width.toDp() }
                val bmpHeightDp = with(density) { decodedBitmap.height.toDp() }

                Image(
                    bitmap = decodedBitmap,
                    contentDescription = tab.name,
                    contentScale = if (fitScreenMode) ContentScale.Fit else ContentScale.None,
                    modifier = (if (fitScreenMode) {
                        Modifier.fillMaxSize()
                    } else {
                        Modifier.size(bmpWidthDp, bmpHeightDp)
                    }).graphicsLayer(
                        scaleX = scale,
                        scaleY = scale,
                        translationX = offsetX,
                        translationY = offsetY,
                    ),
                )
            } else if (!tab.svgRawText.isNullOrBlank() || (tab.extension.equals("svg", true) && rawBytes != null)) {
                val svgContent = tab.svgRawText ?: rawBytes?.toString(Charsets.UTF_8).orEmpty()
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .surfaceCard(radius = 12.dp, bg = ObsidianBg)
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                ) {
                    Text(
                        text = "Mã nguồn vector SVG (${formatByteSize(tab.size)})",
                        color = ClaudeAmber,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = svgContent,
                        color = TextSecondary,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            } else {
                Text(
                    text = "Không giải mã được hình ảnh (${tab.name})",
                    color = TextMuted,
                    fontSize = 13.sp,
                )
            }
        }
    }
}

// ───────────────────────────── 2. PDF VIEWER (PdfRenderer + LazyColumn + Trang X/Y + Pinch Zoom) ─────────────────────────────

private class PdfRenderHandle(
    val file: File,
    val descriptor: ParcelFileDescriptor,
    val renderer: PdfRenderer,
) {
    val mutex = Mutex()
    val pageCount: Int get() = renderer.pageCount
    val cache = object : LruCache<String, ImageBitmap>(16) {}

    fun closeQuietly() {
        runCatching { renderer.close() }
        runCatching { descriptor.close() }
        runCatching { file.delete() }
    }
}

@Composable
fun PdfDocumentViewer(
    fileName: String,
    fileSize: Long,
    rawBytes: ByteArray,
    onRetry: () -> Unit,
) {
    val context = LocalContext.current
    var handle by remember(fileName, rawBytes) { mutableStateOf<PdfRenderHandle?>(null) }
    var initError by remember(fileName, rawBytes) { mutableStateOf<String?>(null) }
    var initializing by remember(fileName, rawBytes) { mutableStateOf(true) }

    var zoomScale by rememberSaveable(fileName) { mutableFloatStateOf(1f) }
    var panOffsetX by remember(fileName) { mutableFloatStateOf(0f) }
    val listState = rememberLazyListState()

    DisposableEffect(fileName, rawBytes) {
        onDispose {
            handle?.closeQuietly()
            handle = null
        }
    }

    LaunchedEffect(fileName, rawBytes) {
        initializing = true
        initError = null
        val res = withContext(Dispatchers.IO) {
            runCatching {
                val pdfDir = File(context.cacheDir, "pdf_viewer").apply { mkdirs() }
                val tempFile = File(pdfDir, "view_${System.currentTimeMillis()}_${fileName.hashCode()}.pdf")
                tempFile.writeBytes(rawBytes)
                val pfd = ParcelFileDescriptor.open(tempFile, ParcelFileDescriptor.MODE_READ_ONLY)
                val pdfRenderer = PdfRenderer(pfd)
                PdfRenderHandle(tempFile, pfd, pdfRenderer)
            }
        }
        initializing = false
        res.onSuccess { h ->
            handle = h
        }.onFailure { err ->
            initError = "Tệp PDF bị hỏng hoặc được bảo vệ bằng mật khẩu (${err.message})"
        }
    }

    val currentHandle = handle
    val totalPages = currentHandle?.pageCount ?: 0
    val currentPage by remember(totalPages) {
        derivedStateOf {
            if (totalPages <= 0) 0
            else (listState.firstVisibleItemIndex + 1).coerceIn(1, totalPages)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(CodeSurface),
    ) {
        DocumentViewerHeaderBar(
            fileName = fileName,
            fileSize = fileSize,
            badgeLabel = "PDF",
            rawBytes = rawBytes,
            extension = "pdf",
            extraControls = {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (totalPages > 0) {
                        Box(
                            modifier = Modifier
                                .height(34.dp)
                                .surfaceCard(
                                    radius = 8.dp,
                                    bg = ClaudeAmber.copy(alpha = 0.16f),
                                    borderColor = ClaudeAmber.copy(alpha = 0.45f),
                                )
                                .padding(horizontal = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "Trang $currentPage/$totalPages",
                                color = ClaudeAmber,
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                style = TextStyle(fontFeatureSettings = "tnum"),
                            )
                        }
                    }

                    Row(
                        modifier = Modifier
                            .height(34.dp)
                            .surfaceCard(radius = 8.dp, bg = CardSurface)
                            .padding(horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(26.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .clickable {
                                    zoomScale = (zoomScale - 0.25f).coerceIn(1f, 3.5f)
                                    if (zoomScale <= 1f) panOffsetX = 0f
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            LineIcon(Ic.MINUS, TextSecondary, size = 12.dp)
                        }
                        Text(
                            text = "${(zoomScale * 100).roundToInt()}%",
                            color = TextPrimary,
                            fontSize = 11.5.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                            modifier = Modifier
                                .clickable {
                                    zoomScale = 1f
                                    panOffsetX = 0f
                                }
                                .padding(horizontal = 6.dp),
                        )
                        Box(
                            modifier = Modifier
                                .size(26.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .clickable {
                                    zoomScale = (zoomScale + 0.25f).coerceIn(1f, 3.5f)
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            LineIcon(Ic.PLUS, TextSecondary, size = 12.dp)
                        }
                    }
                }
            },
        )

        when {
            initializing -> {
                DocumentLoadingState(fileName = fileName, detail = "Đang khởi tạo PdfRenderer…")
            }
            initError != null || currentHandle == null -> {
                DocumentErrorState(
                    fileName = fileName,
                    message = initError ?: "Không mở được tệp PDF",
                    onRetry = onRetry,
                )
            }
            totalPages == 0 -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("Tài liệu PDF không có trang nào", color = TextMuted, fontSize = 13.sp)
                }
            }
            else -> {
                BoxWithConstraints(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .clipToBounds()
                        .pointerInput(fileName) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                if (zoom != 1f) {
                                    zoomScale = (zoomScale * zoom).coerceIn(1f, 3.5f)
                                }
                                if (zoomScale > 1f) {
                                    val maxPan = (size.width * (zoomScale - 1f)) / 2f
                                    panOffsetX = (panOffsetX + pan.x).coerceIn(-maxPan, maxPan)
                                } else {
                                    panOffsetX = 0f
                                }
                            }
                        },
                ) {
                    val density = LocalDensity.current
                    val targetWidthPx = with(density) {
                        (maxWidth - 28.dp).coerceAtLeast(240.dp).roundToPx()
                    }

                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer(
                                scaleX = zoomScale,
                                scaleY = zoomScale,
                                translationX = panOffsetX,
                            ),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        items(count = totalPages, key = { pageIdx -> "pdf-page-$pageIdx" }) { pageIdx ->
                            PdfPageItem(
                                handle = currentHandle,
                                pageIndex = pageIdx,
                                totalPages = totalPages,
                                targetWidthPx = targetWidthPx,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PdfPageItem(
    handle: PdfRenderHandle,
    pageIndex: Int,
    totalPages: Int,
    targetWidthPx: Int,
) {
    val cacheKey = "$pageIndex@$targetWidthPx"
    var pageBitmap by remember(handle, cacheKey) {
        mutableStateOf(handle.cache.get(cacheKey))
    }
    var aspectRatio by remember(handle, pageIndex) { mutableFloatStateOf(1.414f) }

    LaunchedEffect(handle, cacheKey) {
        if (pageBitmap != null) return@LaunchedEffect
        val rendered = withContext(Dispatchers.IO) {
            handle.mutex.withLock {
                handle.cache.get(cacheKey)?.let { return@withLock it to (it.height.toFloat() / it.width.coerceAtLeast(1)) }
                runCatching {
                    handle.renderer.openPage(pageIndex).use { page ->
                        val w = targetWidthPx.coerceIn(320, 2048)
                        val ratio = page.height.toFloat() / page.width.coerceAtLeast(1).toFloat()
                        val h = (w * ratio).roundToInt().coerceAtLeast(200)
                        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        bmp.eraseColor(android.graphics.Color.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        val img = bmp.asImageBitmap()
                        handle.cache.put(cacheKey, img)
                        img to ratio
                    }
                }.getOrNull()
            }
        }
        if (rendered != null) {
            pageBitmap = rendered.first
            aspectRatio = rendered.second
        }
    }

    Column(
        modifier = Modifier
            .widthIn(max = 920.dp)
            .fillMaxWidth()
            .surfaceCard(radius = 10.dp, bg = CardSurface),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(PanelBg)
                .padding(horizontal = 12.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Trang ${pageIndex + 1} / $totalPages",
                color = TextMuted,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold,
                style = TextStyle(fontFeatureSettings = "tnum"),
            )
        }
        HDivider()
        val bmp = pageBitmap
        if (bmp != null) {
            Image(
                bitmap = bmp,
                contentDescription = "Trang ${pageIndex + 1}",
                contentScale = ContentScale.FillWidth,
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(360.dp)
                    .background(Color.White),
                contentAlignment = Alignment.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SpinningRing(color = ClaudeAmber, size = 18.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Đang kết xuất trang ${pageIndex + 1}…",
                        color = Color(0xFF4B5563),
                        fontSize = 12.5.sp,
                    )
                }
            }
        }
    }
}

// ───────────────────────────── 3. DOCX & ODT VIEWER (ZipInputStream + XmlPullParser) ─────────────────────────────

sealed class DocxBlock {
    data class Paragraph(
        val text: AnnotatedString,
        val headingLevel: Int? = null, // 0 = Title, 1..6 = Heading 1..6
        val listPrefix: String? = null,
        val listIndentLevel: Int = 0,
    ) : DocxBlock()

    data class Table(
        val rows: List<List<String>>,
    ) : DocxBlock()
}

private fun parseDocxOrOdtBytes(rawBytes: ByteArray, ext: String): List<DocxBlock> {
    if (ext == "odt") {
        var xmlBytes: ByteArray? = null
        ZipInputStream(ByteArrayInputStream(rawBytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory && entry.name.equals("content.xml", ignoreCase = true)) {
                    xmlBytes = zis.readBytes()
                    break
                }
                entry = zis.nextEntry
            }
        }
        val content = xmlBytes ?: throw IllegalStateException("Không tìm thấy content.xml trong tệp nén")
        return parseOdtContentXml(content)
    }

    var docXmlBytes: ByteArray? = null
    var numberingXmlBytes: ByteArray? = null
    var stylesXmlBytes: ByteArray? = null
    ZipInputStream(ByteArrayInputStream(rawBytes)).use { zis ->
        var entry = zis.nextEntry
        while (entry != null) {
            if (!entry.isDirectory) {
                when {
                    entry.name.equals("word/document.xml", ignoreCase = true) -> {
                        docXmlBytes = zis.readBytes()
                    }
                    entry.name.equals("word/numbering.xml", ignoreCase = true) -> {
                        numberingXmlBytes = zis.readBytes()
                    }
                    entry.name.equals("word/styles.xml", ignoreCase = true) -> {
                        stylesXmlBytes = zis.readBytes()
                    }
                }
            }
            entry = zis.nextEntry
        }
    }
    val content = docXmlBytes ?: throw IllegalStateException("Không tìm thấy word/document.xml trong tệp nén")
    return parseWordDocumentXml(
        xmlBytes = content,
        numberingXmlBytes = numberingXmlBytes,
        stylesXmlBytes = stylesXmlBytes,
    )
}

private data class WordStyleListInfo(
    val styleName: String = "",
    val numId: Int = 0,
    val ilvl: Int = 0,
)

private fun parseWordNumberingXml(xmlBytes: ByteArray?): Map<Pair<Int, Int>, String> {
    if (xmlBytes == null || xmlBytes.isEmpty()) return emptyMap()
    return runCatching {
        val abstractFmtMap = HashMap<Pair<Int, Int>, String>()
        val numToAbstractMap = HashMap<Int, Int>()
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(ByteArrayInputStream(xmlBytes), "UTF-8")

        fun localName(tag: String?): String = tag?.substringAfterLast(':').orEmpty()
        fun attrVal(name: String): String? =
            parser.getAttributeValue(null, "w:$name") ?: parser.getAttributeValue(null, name)

        var currentAbstractId: Int? = null
        var currentIlvl: Int? = null
        var currentNumId: Int? = null
        var eventType = parser.eventType
        while (eventType != XmlPullParser.END_DOCUMENT) {
            when (eventType) {
                XmlPullParser.START_TAG -> {
                    when (localName(parser.name)) {
                        "abstractNum" -> {
                            currentAbstractId = attrVal("abstractNumId")?.toIntOrNull()
                        }
                        "lvl" -> if (currentAbstractId != null) {
                            currentIlvl = attrVal("ilvl")?.toIntOrNull()?.coerceIn(0, 8) ?: 0
                        }
                        "numFmt" -> if (currentAbstractId != null && currentIlvl != null) {
                            val fmt = attrVal("val")?.trim()?.lowercase().orEmpty()
                            if (fmt.isNotEmpty()) {
                                abstractFmtMap[currentAbstractId!! to currentIlvl!!] = fmt
                            }
                        }
                        "num" -> {
                            currentNumId = attrVal("numId")?.toIntOrNull()
                        }
                        "abstractNumId" -> if (currentNumId != null) {
                            val absId = attrVal("val")?.toIntOrNull()
                            if (absId != null) {
                                numToAbstractMap[currentNumId!!] = absId
                            }
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    when (localName(parser.name)) {
                        "lvl" -> currentIlvl = null
                        "abstractNum" -> currentAbstractId = null
                        "num" -> currentNumId = null
                    }
                }
            }
            eventType = parser.next()
        }

        val resolved = HashMap<Pair<Int, Int>, String>()
        for ((numId, absId) in numToAbstractMap) {
            for (lvl in 0..8) {
                val fmt = abstractFmtMap[absId to lvl] ?: abstractFmtMap[absId to 0]
                if (fmt != null) {
                    resolved[numId to lvl] = fmt
                }
            }
        }
        resolved
    }.getOrDefault(emptyMap())
}

private fun parseWordStylesXml(xmlBytes: ByteArray?): Map<String, WordStyleListInfo> {
    if (xmlBytes == null || xmlBytes.isEmpty()) return emptyMap()
    return runCatching {
        val rawStyles = HashMap<String, WordStyleListInfo>()
        val basedOnMap = HashMap<String, String>()
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(ByteArrayInputStream(xmlBytes), "UTF-8")

        fun localName(tag: String?): String = tag?.substringAfterLast(':').orEmpty()
        fun attrVal(name: String): String? =
            parser.getAttributeValue(null, "w:$name") ?: parser.getAttributeValue(null, name)

        var currentStyleId: String? = null
        var currentStyleName = ""
        var currentNumId = 0
        var currentIlvl = 0
        var inNumPr = false

        var eventType = parser.eventType
        while (eventType != XmlPullParser.END_DOCUMENT) {
            when (eventType) {
                XmlPullParser.START_TAG -> {
                    when (localName(parser.name)) {
                        "style" -> {
                            currentStyleId = attrVal("styleId")?.trim()
                            currentStyleName = ""
                            currentNumId = 0
                            currentIlvl = 0
                            inNumPr = false
                        }
                        "name" -> if (currentStyleId != null) {
                            currentStyleName = attrVal("val")?.trim().orEmpty()
                        }
                        "basedOn" -> if (currentStyleId != null) {
                            val parent = attrVal("val")?.trim().orEmpty()
                            if (parent.isNotEmpty()) basedOnMap[currentStyleId!!] = parent
                        }
                        "numPr" -> if (currentStyleId != null) {
                            inNumPr = true
                        }
                        "numId" -> if (inNumPr) {
                            currentNumId = attrVal("val")?.toIntOrNull() ?: 0
                        }
                        "ilvl" -> if (inNumPr) {
                            currentIlvl = attrVal("val")?.toIntOrNull()?.coerceIn(0, 6) ?: 0
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    when (localName(parser.name)) {
                        "numPr" -> inNumPr = false
                        "style" -> {
                            val id = currentStyleId
                            if (!id.isNullOrEmpty()) {
                                rawStyles[id] = WordStyleListInfo(
                                    styleName = currentStyleName,
                                    numId = currentNumId,
                                    ilvl = currentIlvl,
                                )
                            }
                            currentStyleId = null
                        }
                    }
                }
            }
            eventType = parser.next()
        }

        val resolved = HashMap<String, WordStyleListInfo>()
        for ((id, info) in rawStyles) {
            var numId = info.numId
            var ilvl = info.ilvl
            var name = info.styleName
            var cur = basedOnMap[id]
            var depth = 0
            while (cur != null && depth < 6) {
                val parentInfo = rawStyles[cur]
                if (parentInfo != null) {
                    if (numId == 0 && parentInfo.numId != 0) {
                        numId = parentInfo.numId
                        ilvl = parentInfo.ilvl
                    }
                    if (name.isEmpty()) name = parentInfo.styleName
                }
                cur = basedOnMap[cur]
                depth++
            }
            resolved[id] = WordStyleListInfo(styleName = name, numId = numId, ilvl = ilvl)
        }
        resolved
    }.getOrDefault(emptyMap())
}

private fun detectWordStyleIndentLevel(styleToken: String): Int {
    val match = Regex("([2-9])$").find(styleToken.trim()) ?: return 0
    val n = match.groupValues[1].toIntOrNull() ?: return 0
    return (n - 1).coerceIn(0, 6)
}

private fun parseWordDocumentXml(
    xmlBytes: ByteArray,
    numberingXmlBytes: ByteArray? = null,
    stylesXmlBytes: ByteArray? = null,
): List<DocxBlock> {
    val numFmtByNumIdAndLvl = parseWordNumberingXml(numberingXmlBytes)
    val styleInfoById = parseWordStylesXml(stylesXmlBytes)

    val blocks = mutableListOf<DocxBlock>()
    val parser = Xml.newPullParser()
    parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
    parser.setInput(ByteArrayInputStream(xmlBytes), "UTF-8")

    data class StyledRun(val text: String, val bold: Boolean, val italic: Boolean)

    var inTable = false
    var currentTableRows = mutableListOf<List<String>>()
    var currentRowCells = mutableListOf<String>()
    var currentCellText = StringBuilder()

    var inParagraph = false
    var pStyleVal = ""
    var inNumPr = false
    var hasNumPr = false
    var hasExplicitIlvl = false
    var numIlvl = 0
    var numId = 0
    val listCounters = HashMap<Pair<Int, Int>, Int>()

    var inRun = false
    var inRunPr = false
    var runBold = false
    var runItalic = false
    val currentRuns = mutableListOf<StyledRun>()
    var runTextBuilder = StringBuilder()
    var inTextTag = false

    fun localName(tag: String?): String = tag?.substringAfterLast(':').orEmpty()

    var eventType = parser.eventType
    while (eventType != XmlPullParser.END_DOCUMENT) {
        when (eventType) {
            XmlPullParser.START_TAG -> {
                when (localName(parser.name)) {
                    "tbl" -> {
                        inTable = true
                        currentTableRows = mutableListOf()
                    }
                    "tr" -> if (inTable) {
                        currentRowCells = mutableListOf()
                    }
                    "tc" -> if (inTable) {
                        currentCellText = StringBuilder()
                    }
                    "p" -> {
                        inParagraph = true
                        pStyleVal = ""
                        inNumPr = false
                        hasNumPr = false
                        hasExplicitIlvl = false
                        numIlvl = 0
                        numId = 0
                        currentRuns.clear()
                    }
                    "pStyle" -> if (inParagraph) {
                        val v = parser.getAttributeValue(null, "w:val")
                            ?: parser.getAttributeValue(null, "val")
                            .orEmpty()
                        pStyleVal = v
                    }
                    "numPr" -> if (inParagraph) {
                        inNumPr = true
                        hasNumPr = true
                    }
                    "ilvl" -> if (inNumPr) {
                        val v = parser.getAttributeValue(null, "w:val")
                            ?: parser.getAttributeValue(null, "val")
                        numIlvl = v?.toIntOrNull()?.coerceIn(0, 6) ?: 0
                        hasExplicitIlvl = true
                    }
                    "numId" -> if (inNumPr) {
                        val v = parser.getAttributeValue(null, "w:val")
                            ?: parser.getAttributeValue(null, "val")
                        numId = v?.toIntOrNull() ?: 1
                    }
                    "r" -> if (inParagraph) {
                        inRun = true
                        runBold = false
                        runItalic = false
                        runTextBuilder = StringBuilder()
                    }
                    "rPr" -> if (inRun) {
                        inRunPr = true
                    }
                    "b", "bCs" -> if (inRunPr) {
                        val v = parser.getAttributeValue(null, "w:val")
                            ?: parser.getAttributeValue(null, "val")
                        runBold = v == null || (!v.equals("false", true) && v != "0")
                    }
                    "i", "iCs" -> if (inRunPr) {
                        val v = parser.getAttributeValue(null, "w:val")
                            ?: parser.getAttributeValue(null, "val")
                        runItalic = v == null || (!v.equals("false", true) && v != "0")
                    }
                    "t" -> if (inRun) {
                        inTextTag = true
                    }
                    "br", "cr" -> if (inRun) {
                        runTextBuilder.append("\n")
                    }
                    "tab" -> if (inRun) {
                        runTextBuilder.append("    ")
                    }
                    "drawing", "pict" -> if (inParagraph) {
                        currentRuns.add(StyledRun(" [ảnh] ", bold = false, italic = true))
                    }
                }
            }
            XmlPullParser.TEXT -> {
                if (inTextTag && inRun) {
                    runTextBuilder.append(parser.text.orEmpty())
                }
            }
            XmlPullParser.END_TAG -> {
                when (localName(parser.name)) {
                    "t" -> inTextTag = false
                    "rPr" -> inRunPr = false
                    "numPr" -> inNumPr = false
                    "r" -> if (inRun) {
                        if (runTextBuilder.isNotEmpty()) {
                            currentRuns.add(
                                StyledRun(
                                    text = runTextBuilder.toString(),
                                    bold = runBold,
                                    italic = runItalic,
                                ),
                            )
                        }
                        inRun = false
                    }
                    "p" -> if (inParagraph) {
                        inParagraph = false
                        if (inTable) {
                            val line = currentRuns.joinToString("") { it.text }.trim()
                            if (line.isNotEmpty()) {
                                if (currentCellText.isNotEmpty()) currentCellText.append("\n")
                                currentCellText.append(line)
                            }
                        } else {
                            val annotated = buildAnnotatedString {
                                currentRuns.forEach { r ->
                                    if (r.bold || r.italic) {
                                        withStyle(
                                            SpanStyle(
                                                fontWeight = if (r.bold) FontWeight.Bold else FontWeight.Normal,
                                                fontStyle = if (r.italic) FontStyle.Italic else FontStyle.Normal,
                                            ),
                                        ) {
                                            append(r.text)
                                        }
                                    } else {
                                        append(r.text)
                                    }
                                }
                            }
                            val headingLvl = parseWordHeadingLevel(pStyleVal)
                            val styleInfo = styleInfoById[pStyleVal]
                            val combinedStyle = "${pStyleVal.trim()} ${styleInfo?.styleName.orEmpty()}".lowercase(Locale.ROOT)
                            val isBulletStyle = combinedStyle.contains("listbullet") ||
                                combinedStyle.contains("list bullet") ||
                                combinedStyle.contains("bullet")
                            val isNumberStyle = combinedStyle.contains("listnumber") ||
                                combinedStyle.contains("list number") ||
                                combinedStyle.contains("numbered") ||
                                (combinedStyle.contains("number") && !combinedStyle.contains("page"))
                            val isListParagraphStyle = combinedStyle.contains("listparagraph") ||
                                combinedStyle.contains("list paragraph")

                            val effectiveNumId = when {
                                numId > 0 -> numId
                                (styleInfo?.numId ?: 0) > 0 -> styleInfo!!.numId
                                else -> 0
                            }
                            val effectiveIlvl = when {
                                hasExplicitIlvl -> numIlvl
                                (styleInfo?.ilvl ?: 0) > 0 -> styleInfo!!.ilvl
                                isBulletStyle || isNumberStyle -> detectWordStyleIndentLevel(pStyleVal)
                                else -> 0
                            }
                            val numFmt = if (effectiveNumId > 0) {
                                numFmtByNumIdAndLvl[effectiveNumId to effectiveIlvl]
                                    ?: numFmtByNumIdAndLvl[effectiveNumId to 0]
                            } else {
                                null
                            }

                            val isListParagraph = headingLvl == null && (
                                effectiveNumId > 0 ||
                                    hasNumPr ||
                                    isBulletStyle ||
                                    isNumberStyle ||
                                    (isListParagraphStyle && hasNumPr)
                                )

                            val listPrefix = if (isListParagraph) {
                                val isNumbered = when {
                                    numFmt != null -> numFmt != "bullet" && numFmt != "none"
                                    isNumberStyle -> true
                                    isBulletStyle -> false
                                    effectiveNumId > 0 -> effectiveNumId % 2 == 0
                                    else -> false
                                }
                                if (isNumbered) {
                                    val counterNumId = if (effectiveNumId > 0) effectiveNumId else -1
                                    val key = counterNumId to effectiveIlvl
                                    val nextNum = (listCounters[key] ?: 0) + 1
                                    listCounters[key] = nextNum
                                    "$nextNum."
                                } else {
                                    "•"
                                }
                            } else {
                                // Khi gặp đoạn văn thường (không phải danh sách), đặt lại bộ đếm cho kiểu ListNumber không gắn numId
                                if (annotated.text.isNotBlank()) {
                                    for (lvl in 0..6) {
                                        listCounters.remove(-1 to lvl)
                                    }
                                }
                                null
                            }
                            if (annotated.text.isNotBlank() || headingLvl != null) {
                                blocks.add(
                                    DocxBlock.Paragraph(
                                        text = annotated,
                                        headingLevel = headingLvl,
                                        listPrefix = listPrefix,
                                        listIndentLevel = effectiveIlvl,
                                    ),
                                )
                            }
                        }
                    }
                    "tc" -> if (inTable) {
                        currentRowCells.add(currentCellText.toString().trim())
                    }
                    "tr" -> if (inTable) {
                        if (currentRowCells.isNotEmpty()) {
                            currentTableRows.add(currentRowCells.toList())
                        }
                    }
                    "tbl" -> if (inTable) {
                        inTable = false
                        if (currentTableRows.isNotEmpty()) {
                            blocks.add(DocxBlock.Table(currentTableRows.toList()))
                        }
                    }
                }
            }
        }
        eventType = parser.next()
    }
    return blocks
}

private fun parseOdtContentXml(xmlBytes: ByteArray): List<DocxBlock> {
    val blocks = mutableListOf<DocxBlock>()
    val parser = Xml.newPullParser()
    parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
    parser.setInput(ByteArrayInputStream(xmlBytes), "UTF-8")

    var inTable = false
    var tableRows = mutableListOf<List<String>>()
    var rowCells = mutableListOf<String>()
    var cellBuilder = StringBuilder()

    var inPara = false
    var headingLevel: Int? = null
    var listDepth = 0
    var paraBuilder = StringBuilder()

    fun localName(tag: String?): String = tag?.substringAfterLast(':').orEmpty()

    var eventType = parser.eventType
    while (eventType != XmlPullParser.END_DOCUMENT) {
        when (eventType) {
            XmlPullParser.START_TAG -> {
                when (localName(parser.name)) {
                    "table" -> {
                        inTable = true
                        tableRows = mutableListOf()
                    }
                    "table-row" -> if (inTable) rowCells = mutableListOf()
                    "table-cell" -> if (inTable) cellBuilder = StringBuilder()
                    "list" -> listDepth++
                    "h" -> {
                        inPara = true
                        headingLevel = (parser.getAttributeValue(null, "text:outline-level")
                            ?: parser.getAttributeValue(null, "outline-level"))?.toIntOrNull()?.coerceIn(1, 6) ?: 1
                        paraBuilder = StringBuilder()
                    }
                    "p" -> {
                        inPara = true
                        headingLevel = null
                        paraBuilder = StringBuilder()
                    }
                    "line-break" -> if (inPara) paraBuilder.append("\n")
                    "image" -> if (inPara) paraBuilder.append(" [ảnh] ")
                }
            }
            XmlPullParser.TEXT -> {
                if (inPara) paraBuilder.append(parser.text.orEmpty())
            }
            XmlPullParser.END_TAG -> {
                when (localName(parser.name)) {
                    "list" -> listDepth = (listDepth - 1).coerceAtLeast(0)
                    "h", "p" -> if (inPara) {
                        inPara = false
                        val txt = paraBuilder.toString().trim()
                        if (inTable) {
                            if (txt.isNotEmpty()) {
                                if (cellBuilder.isNotEmpty()) cellBuilder.append("\n")
                                cellBuilder.append(txt)
                            }
                        } else if (txt.isNotEmpty()) {
                            blocks.add(
                                DocxBlock.Paragraph(
                                    text = AnnotatedString(txt),
                                    headingLevel = headingLevel,
                                    listPrefix = if (listDepth > 0) "•" else null,
                                    listIndentLevel = (listDepth - 1).coerceAtLeast(0),
                                ),
                            )
                        }
                    }
                    "table-cell" -> if (inTable) rowCells.add(cellBuilder.toString())
                    "table-row" -> if (inTable && rowCells.isNotEmpty()) tableRows.add(rowCells.toList())
                    "table" -> if (inTable) {
                        inTable = false
                        if (tableRows.isNotEmpty()) blocks.add(DocxBlock.Table(tableRows.toList()))
                    }
                }
            }
        }
        eventType = parser.next()
    }
    return blocks
}

private fun parseWordHeadingLevel(rawStyle: String): Int? {
    val clean = rawStyle.trim().lowercase()
    if (clean.isEmpty()) return null
    if (clean == "title" || clean == "subtitle") return 0
    val match = Regex("heading\\s*([1-6])|^h([1-6])$").find(clean) ?: return null
    val num = match.groupValues[1].ifEmpty { match.groupValues[2] }.toIntOrNull()
    return num?.coerceIn(1, 6)
}

@Composable
fun WordDocumentViewer(
    fileName: String,
    fileSize: Long,
    extension: String,
    rawBytes: ByteArray,
    onRetry: () -> Unit,
) {
    var blocks by remember(fileName, rawBytes) { mutableStateOf<List<DocxBlock>?>(null) }
    var parseError by remember(fileName, rawBytes) { mutableStateOf<String?>(null) }
    var loading by remember(fileName, rawBytes) { mutableStateOf(true) }

    LaunchedEffect(fileName, rawBytes) {
        loading = true
        parseError = null
        val res = withContext(Dispatchers.IO) {
            runCatching { parseDocxOrOdtBytes(rawBytes, extension) }
        }
        loading = false
        res.onSuccess { parsed ->
            blocks = parsed
        }.onFailure { err ->
            parseError = "Không giải nén hoặc đọc được tài liệu Word (${err.message})"
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBg),
    ) {
        DocumentViewerHeaderBar(
            fileName = fileName,
            fileSize = fileSize,
            badgeLabel = extension.uppercase(),
            rawBytes = rawBytes,
            extension = extension,
            extraControls = {
                blocks?.let { list ->
                    Text(
                        text = "${list.size} mục",
                        color = TextMuted,
                        fontSize = 11.5.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            },
        )

        when {
            loading -> DocumentLoadingState(fileName = fileName, detail = "Đang đọc cấu trúc văn bản…")
            parseError != null -> DocumentErrorState(fileName = fileName, message = parseError.orEmpty(), onRetry = onRetry)
            blocks.isNullOrEmpty() -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("Tài liệu trống", color = TextMuted, fontSize = 13.5.sp)
                }
            }
            else -> {
                val itemsList = blocks.orEmpty()
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    itemsIndexed(itemsList, key = { idx, _ -> "docx-block-$idx" }) { _, block ->
                        when (block) {
                            is DocxBlock.Paragraph -> WordParagraphRow(block)
                            is DocxBlock.Table -> WordTableGrid(block)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WordParagraphRow(block: DocxBlock.Paragraph) {
    val headingLvl = block.headingLevel
    val fontSize = when (headingLvl) {
        0 -> 22.sp
        1 -> 19.sp
        2 -> 17.sp
        3 -> 15.5.sp
        4, 5, 6 -> 14.5.sp
        else -> 14.5.sp
    }
    val lineHeight = when (headingLvl) {
        0 -> 28.sp
        1 -> 25.sp
        2 -> 23.sp
        else -> 21.sp
    }
    val textColor = when (headingLvl) {
        0, 1 -> ClaudeAmber
        2, 3 -> TextPrimary
        else -> TextPrimary
    }

    Row(
        modifier = Modifier
            .widthIn(max = 840.dp)
            .fillMaxWidth()
            .padding(
                start = (block.listIndentLevel * 18).dp,
                top = if (headingLvl != null) 6.dp else 0.dp,
            ),
        verticalAlignment = Alignment.Top,
    ) {
        if (block.listPrefix != null) {
            Text(
                text = block.listPrefix,
                color = ClaudeAmber,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.width(26.dp),
            )
        }
        Text(
            text = block.text,
            color = textColor,
            fontSize = fontSize,
            lineHeight = lineHeight,
            fontWeight = if (headingLvl != null) FontWeight.Bold else FontWeight.Normal,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun WordTableGrid(table: DocxBlock.Table) {
    val colCount = table.rows.maxOfOrNull { it.size }?.coerceAtLeast(1) ?: 1
    Column(
        modifier = Modifier
            .widthIn(max = 860.dp)
            .fillMaxWidth()
            .surfaceCard(radius = 10.dp, bg = CardSurface)
            .horizontalScroll(rememberScrollState()),
    ) {
        table.rows.forEachIndexed { rIdx, row ->
            val isHeader = rIdx == 0
            Row(
                modifier = Modifier
                    .background(if (isHeader) PanelBg else if (rIdx % 2 == 1) CodeSurface else CardSurface),
            ) {
                for (cIdx in 0 until colCount) {
                    val cellText = row.getOrNull(cIdx).orEmpty()
                    Box(
                        modifier = Modifier
                            .width(160.dp)
                            .border(0.5.dp, Hairline)
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                    ) {
                        Text(
                            text = cellText,
                            color = if (isHeader) ClaudeAmber else TextPrimary,
                            fontSize = 12.5.sp,
                            fontWeight = if (isHeader) FontWeight.Bold else FontWeight.Normal,
                        )
                    }
                }
            }
        }
    }
}

// ───────────────────────────── 4. XLSX / ODS / CSV / TSV VIEWER ─────────────────────────────

data class ParsedSheetData(
    val name: String,
    val rows: List<List<String>>,
    val columnCount: Int,
    val originalRowCount: Int,
    val originalColCount: Int,
    val wasTruncated: Boolean,
)

private fun columnIndexToLetter(colIndex: Int): String {
    var n = colIndex
    val sb = StringBuilder()
    while (n >= 0) {
        sb.insert(0, ('A'.code + (n % 26)).toChar())
        n = (n / 26) - 1
    }
    return sb.toString()
}

private fun cellRefToColumnIndex(cellRef: String): Int {
    var col = 0
    var hasLetters = false
    for (ch in cellRef) {
        if (ch in 'A'..'Z') {
            hasLetters = true
            col = col * 26 + (ch.code - 'A'.code + 1)
        } else if (ch in 'a'..'z') {
            hasLetters = true
            col = col * 26 + (ch.code - 'a'.code + 1)
        } else {
            break
        }
    }
    return if (hasLetters) col - 1 else -1
}

private fun parseSpreadsheetBytes(rawBytes: ByteArray, ext: String, fileName: String): List<ParsedSheetData> {
    return when (ext.lowercase()) {
        "xlsx" -> parseXlsxWorkbook(rawBytes)
        "ods" -> parseOdsWorkbook(rawBytes)
        "tsv" -> listOf(parseDelimitedTextSheet(rawBytes.toString(Charsets.UTF_8), '\t', fileName))
        else -> listOf(parseDelimitedTextSheet(rawBytes.toString(Charsets.UTF_8), ',', fileName))
    }
}

private fun parseXlsxWorkbook(rawBytes: ByteArray): List<ParsedSheetData> {
    val entries = HashMap<String, ByteArray>()
    ZipInputStream(ByteArrayInputStream(rawBytes)).use { zis ->
        var entry = zis.nextEntry
        while (entry != null) {
            if (!entry.isDirectory) {
                val n = entry.name.trimStart('/')
                if (n == "xl/workbook.xml" ||
                    n == "xl/_rels/workbook.xml.rels" ||
                    n == "xl/sharedStrings.xml" ||
                    n.startsWith("xl/worksheets/")
                ) {
                    entries[n] = zis.readBytes()
                }
            }
            entry = zis.nextEntry
        }
    }

    val sharedStrings = entries["xl/sharedStrings.xml"]?.let { parseXlsxSharedStrings(it) }.orEmpty()
    val relsTargetById = entries["xl/_rels/workbook.xml.rels"]?.let { parseXlsxWorkbookRels(it) }.orEmpty()
    val sheetInfos = entries["xl/workbook.xml"]?.let { parseXlsxWorkbookSheets(it) }.orEmpty()

    val resolvedSheets = mutableListOf<Pair<String, ByteArray>>()
    if (sheetInfos.isNotEmpty()) {
        sheetInfos.forEachIndexed { idx, (sheetName, rId, sheetId) ->
            val relTarget = relsTargetById[rId]?.trimStart('/')?.let {
                if (it.startsWith("xl/")) it else "xl/$it"
            }
            val xml = (if (relTarget != null) entries[relTarget] else null)
                ?: entries["xl/worksheets/sheet${idx + 1}.xml"]
                ?: entries["xl/worksheets/sheet$sheetId.xml"]
            if (xml != null) {
                resolvedSheets.add(sheetName to xml)
            }
        }
    }
    if (resolvedSheets.isEmpty()) {
        entries.keys
            .filter { it.startsWith("xl/worksheets/sheet") && it.endsWith(".xml") }
            .sortedBy { it.removePrefix("xl/worksheets/sheet").removeSuffix(".xml").toIntOrNull() ?: 999 }
            .forEachIndexed { idx, key ->
                entries[key]?.let { resolvedSheets.add("Sheet ${idx + 1}" to it) }
            }
    }

    return resolvedSheets.map { (name, sheetBytes) ->
        parseXlsxWorksheetXml(name, sheetBytes, sharedStrings)
    }
}

private fun parseXlsxSharedStrings(xmlBytes: ByteArray): List<String> {
    val result = mutableListOf<String>()
    val parser = Xml.newPullParser()
    parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
    parser.setInput(ByteArrayInputStream(xmlBytes), "UTF-8")

    var inSi = false
    var inT = false
    var sb = StringBuilder()

    fun localName(tag: String?): String = tag?.substringAfterLast(':').orEmpty()

    var eventType = parser.eventType
    while (eventType != XmlPullParser.END_DOCUMENT) {
        when (eventType) {
            XmlPullParser.START_TAG -> {
                when (localName(parser.name)) {
                    "si" -> {
                        inSi = true
                        sb = StringBuilder()
                    }
                    "t" -> if (inSi) inT = true
                }
            }
            XmlPullParser.TEXT -> if (inSi && inT) {
                sb.append(parser.text.orEmpty())
            }
            XmlPullParser.END_TAG -> {
                when (localName(parser.name)) {
                    "t" -> inT = false
                    "si" -> if (inSi) {
                        inSi = false
                        result.add(sb.toString())
                    }
                }
            }
        }
        eventType = parser.next()
    }
    return result
}

private fun parseXlsxWorkbookRels(xmlBytes: ByteArray): Map<String, String> {
    val map = HashMap<String, String>()
    val parser = Xml.newPullParser()
    parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
    parser.setInput(ByteArrayInputStream(xmlBytes), "UTF-8")

    var eventType = parser.eventType
    while (eventType != XmlPullParser.END_DOCUMENT) {
        if (eventType == XmlPullParser.START_TAG && parser.name.substringAfterLast(':') == "Relationship") {
            val id = parser.getAttributeValue(null, "Id").orEmpty()
            val target = parser.getAttributeValue(null, "Target").orEmpty()
            if (id.isNotEmpty() && target.isNotEmpty()) {
                map[id] = target
            }
        }
        eventType = parser.next()
    }
    return map
}

private fun parseXlsxWorkbookSheets(xmlBytes: ByteArray): List<Triple<String, String, String>> {
    val list = mutableListOf<Triple<String, String, String>>()
    val parser = Xml.newPullParser()
    parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
    parser.setInput(ByteArrayInputStream(xmlBytes), "UTF-8")

    var eventType = parser.eventType
    while (eventType != XmlPullParser.END_DOCUMENT) {
        if (eventType == XmlPullParser.START_TAG && parser.name.substringAfterLast(':') == "sheet") {
            val name = parser.getAttributeValue(null, "name").orEmpty().ifEmpty { "Sheet ${list.size + 1}" }
            val rId = parser.getAttributeValue(null, "r:id")
                ?: parser.getAttributeValue(null, "id")
                .orEmpty()
            val sheetId = parser.getAttributeValue(null, "sheetId").orEmpty()
            list.add(Triple(name, rId, sheetId))
        }
        eventType = parser.next()
    }
    return list
}

private fun parseXlsxWorksheetXml(
    sheetName: String,
    xmlBytes: ByteArray,
    sharedStrings: List<String>,
): ParsedSheetData {
    val rows = mutableListOf<List<String>>()
    var totalRowsSeen = 0
    var maxColsSeen = 0

    val parser = Xml.newPullParser()
    parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
    parser.setInput(ByteArrayInputStream(xmlBytes), "UTF-8")

    var inRow = false
    var currentRowCells = mutableListOf<String>()
    var inCell = false
    var cellType = ""
    var cellColIdx = -1
    var inValue = false
    var inInlineText = false
    var cellValueBuilder = StringBuilder()

    fun localName(tag: String?): String = tag?.substringAfterLast(':').orEmpty()

    var eventType = parser.eventType
    while (eventType != XmlPullParser.END_DOCUMENT) {
        when (eventType) {
            XmlPullParser.START_TAG -> {
                when (localName(parser.name)) {
                    "row" -> {
                        totalRowsSeen++
                        inRow = totalRowsSeen <= MAX_SHEET_ROWS
                        if (inRow) currentRowCells = mutableListOf()
                    }
                    "c" -> if (inRow) {
                        inCell = true
                        cellType = parser.getAttributeValue(null, "t").orEmpty()
                        val ref = parser.getAttributeValue(null, "r").orEmpty()
                        val parsedCol = cellRefToColumnIndex(ref)
                        cellColIdx = if (parsedCol >= 0) parsedCol else currentRowCells.size
                        if (cellColIdx + 1 > maxColsSeen) maxColsSeen = cellColIdx + 1
                        cellValueBuilder = StringBuilder()
                    }
                    "v" -> if (inCell) inValue = true
                    "t" -> if (inCell) inInlineText = true
                }
            }
            XmlPullParser.TEXT -> {
                if (inCell && (inValue || inInlineText)) {
                    cellValueBuilder.append(parser.text.orEmpty())
                }
            }
            XmlPullParser.END_TAG -> {
                when (localName(parser.name)) {
                    "v" -> inValue = false
                    "t" -> inInlineText = false
                    "c" -> if (inCell) {
                        inCell = false
                        val rawVal = cellValueBuilder.toString()
                        val displayVal = when (cellType) {
                            "s" -> {
                                val idx = rawVal.trim().toIntOrNull()
                                if (idx != null && idx in sharedStrings.indices) sharedStrings[idx] else rawVal
                            }
                            "b" -> if (rawVal.trim() == "1" || rawVal.trim().equals("true", true)) "TRUE" else "FALSE"
                            else -> rawVal
                        }
                        if (cellColIdx in 0 until MAX_SHEET_COLS) {
                            while (currentRowCells.size < cellColIdx) {
                                currentRowCells.add("")
                            }
                            if (currentRowCells.size == cellColIdx) {
                                currentRowCells.add(displayVal)
                            } else {
                                currentRowCells[cellColIdx] = displayVal
                            }
                        }
                    }
                    "row" -> if (inRow) {
                        inRow = false
                        rows.add(currentRowCells.toList())
                    }
                }
            }
        }
        eventType = parser.next()
    }

    val effectiveCols = maxColsSeen.coerceIn(1, MAX_SHEET_COLS)
    val truncated = totalRowsSeen > MAX_SHEET_ROWS || maxColsSeen > MAX_SHEET_COLS
    return ParsedSheetData(
        name = sheetName,
        rows = rows,
        columnCount = effectiveCols,
        originalRowCount = totalRowsSeen,
        originalColCount = maxColsSeen,
        wasTruncated = truncated,
    )
}

private fun parseOdsWorkbook(rawBytes: ByteArray): List<ParsedSheetData> {
    var xmlBytes: ByteArray? = null
    ZipInputStream(ByteArrayInputStream(rawBytes)).use { zis ->
        var entry = zis.nextEntry
        while (entry != null) {
            if (!entry.isDirectory && entry.name.equals("content.xml", ignoreCase = true)) {
                xmlBytes = zis.readBytes()
                break
            }
            entry = zis.nextEntry
        }
    }
    val content = xmlBytes ?: throw IllegalStateException("Không tìm thấy content.xml trong tệp ODS")
    val sheets = mutableListOf<ParsedSheetData>()
    val parser = Xml.newPullParser()
    parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
    parser.setInput(ByteArrayInputStream(content), "UTF-8")

    var inSheet = false
    var sheetName = ""
    var rows = mutableListOf<List<String>>()
    var totalRowsSeen = 0
    var maxColsSeen = 0

    var inRow = false
    var rowCells = mutableListOf<String>()
    var inCell = false
    var cellRepeat = 1
    var cellBuilder = StringBuilder()

    fun localName(tag: String?): String = tag?.substringAfterLast(':').orEmpty()

    var eventType = parser.eventType
    while (eventType != XmlPullParser.END_DOCUMENT) {
        when (eventType) {
            XmlPullParser.START_TAG -> {
                when (localName(parser.name)) {
                    "table" -> {
                        inSheet = true
                        sheetName = parser.getAttributeValue(null, "table:name")
                            ?: parser.getAttributeValue(null, "name")
                            ?: "Sheet ${sheets.size + 1}"
                        rows = mutableListOf()
                        totalRowsSeen = 0
                        maxColsSeen = 0
                    }
                    "table-row" -> if (inSheet) {
                        totalRowsSeen++
                        inRow = totalRowsSeen <= MAX_SHEET_ROWS
                        if (inRow) rowCells = mutableListOf()
                    }
                    "table-cell" -> if (inRow) {
                        inCell = true
                        cellRepeat = (parser.getAttributeValue(null, "table:number-columns-repeated")
                            ?: parser.getAttributeValue(null, "number-columns-repeated"))
                            ?.toIntOrNull()?.coerceIn(1, MAX_SHEET_COLS) ?: 1
                        cellBuilder = StringBuilder()
                    }
                }
            }
            XmlPullParser.TEXT -> if (inCell) {
                cellBuilder.append(parser.text.orEmpty())
            }
            XmlPullParser.END_TAG -> {
                when (localName(parser.name)) {
                    "table-cell" -> if (inCell) {
                        inCell = false
                        val txt = cellBuilder.toString().trim()
                        val count = if (txt.isEmpty()) cellRepeat.coerceAtMost(8) else cellRepeat
                        repeat(count) {
                            if (rowCells.size < MAX_SHEET_COLS) {
                                rowCells.add(txt)
                            }
                        }
                        if (rowCells.size > maxColsSeen) maxColsSeen = rowCells.size
                    }
                    "table-row" -> if (inRow) {
                        inRow = false
                        while (rowCells.isNotEmpty() && rowCells.last().isEmpty()) {
                            rowCells.removeAt(rowCells.lastIndex)
                        }
                        rows.add(rowCells.toList())
                    }
                    "table" -> if (inSheet) {
                        inSheet = false
                        val cols = maxColsSeen.coerceIn(1, MAX_SHEET_COLS)
                        sheets.add(
                            ParsedSheetData(
                                name = sheetName,
                                rows = rows.toList(),
                                columnCount = cols,
                                originalRowCount = totalRowsSeen,
                                originalColCount = maxColsSeen,
                                wasTruncated = totalRowsSeen > MAX_SHEET_ROWS || maxColsSeen > MAX_SHEET_COLS,
                            ),
                        )
                    }
                }
            }
        }
        eventType = parser.next()
    }
    return sheets
}

private fun parseDelimitedTextSheet(rawText: String, delimiter: Char, sheetName: String): ParsedSheetData {
    val rows = mutableListOf<List<String>>()
    var totalRowsSeen = 0
    var maxColsSeen = 0

    val reader = StringReader(rawText)
    val currentRow = mutableListOf<String>()
    val currentCell = StringBuilder()
    var inQuotes = false

    fun flushRow() {
        totalRowsSeen++
        if (currentRow.size > maxColsSeen) maxColsSeen = currentRow.size
        if (totalRowsSeen <= MAX_SHEET_ROWS) {
            rows.add(currentRow.take(MAX_SHEET_COLS))
        }
        currentRow.clear()
    }

    var chInt = reader.read()
    while (chInt != -1) {
        val ch = chInt.toChar()
        when {
            inQuotes -> {
                if (ch == '"') {
                    reader.mark(1)
                    val next = reader.read()
                    if (next == '"'.code) {
                        currentCell.append('"')
                    } else {
                        inQuotes = false
                        if (next != -1) {
                            val nextCh = next.toChar()
                            if (nextCh == delimiter) {
                                currentRow.add(currentCell.toString())
                                currentCell.clear()
                            } else if (nextCh == '\n') {
                                currentRow.add(currentCell.toString())
                                currentCell.clear()
                                flushRow()
                            } else if (nextCh != '\r') {
                                currentCell.append(nextCh)
                            }
                        }
                    }
                } else {
                    currentCell.append(ch)
                }
            }
            ch == '"' && currentCell.isEmpty() -> {
                inQuotes = true
            }
            ch == delimiter -> {
                currentRow.add(currentCell.toString())
                currentCell.clear()
            }
            ch == '\r' -> {}
            ch == '\n' -> {
                currentRow.add(currentCell.toString())
                currentCell.clear()
                flushRow()
            }
            else -> {
                currentCell.append(ch)
            }
        }
        chInt = reader.read()
    }
    if (currentCell.isNotEmpty() || currentRow.isNotEmpty()) {
        currentRow.add(currentCell.toString())
        flushRow()
    }

    return ParsedSheetData(
        name = sheetName,
        rows = rows,
        columnCount = maxColsSeen.coerceIn(1, MAX_SHEET_COLS),
        originalRowCount = totalRowsSeen,
        originalColCount = maxColsSeen,
        wasTruncated = totalRowsSeen > MAX_SHEET_ROWS || maxColsSeen > MAX_SHEET_COLS,
    )
}

@Composable
fun SpreadsheetDocumentViewer(
    fileName: String,
    fileSize: Long,
    extension: String,
    rawBytes: ByteArray,
    onSwitchToTextEditor: (() -> Unit)? = null,
    onRetry: () -> Unit,
) {
    var sheets by remember(fileName, rawBytes) { mutableStateOf<List<ParsedSheetData>?>(null) }
    var activeSheetIdx by rememberSaveable(fileName) { mutableIntStateOf(0) }
    var parseError by remember(fileName, rawBytes) { mutableStateOf<String?>(null) }
    var loading by remember(fileName, rawBytes) { mutableStateOf(true) }

    LaunchedEffect(fileName, rawBytes) {
        loading = true
        parseError = null
        val res = withContext(Dispatchers.IO) {
            runCatching { parseSpreadsheetBytes(rawBytes, extension, fileName) }
        }
        loading = false
        res.onSuccess { list ->
            sheets = list
            if (activeSheetIdx !in list.indices) activeSheetIdx = 0
        }.onFailure { err ->
            parseError = "Không đọc được bảng tính (${err.message})"
        }
    }

    val currentSheets = sheets.orEmpty()
    val activeSheet = currentSheets.getOrNull(activeSheetIdx) ?: currentSheets.firstOrNull()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBg),
    ) {
        DocumentViewerHeaderBar(
            fileName = fileName,
            fileSize = fileSize,
            badgeLabel = extension.uppercase(),
            rawBytes = rawBytes,
            extension = extension,
            extraControls = {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    activeSheet?.let { sh ->
                        Text(
                            text = "${sh.rows.size} dòng × ${sh.columnCount} cột",
                            color = TextMuted,
                            fontSize = 11.5.sp,
                            fontFamily = FontFamily.Monospace,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                        )
                    }
                    if (onSwitchToTextEditor != null && (extension == "csv" || extension == "tsv")) {
                        Row(
                            modifier = Modifier
                                .height(34.dp)
                                .surfaceCard(radius = 8.dp, bg = CardSurface)
                                .clickable(onClick = onSwitchToTextEditor)
                                .padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            LineIcon(Ic.EDIT, ClaudeAmber, size = 13.dp)
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = "Sửa văn bản",
                                color = TextPrimary,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            },
        )

        // Thanh tab chọn Sheet
        if (currentSheets.size > 1) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(PanelBg)
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                currentSheets.forEachIndexed { idx, sheet ->
                    val selected = idx == activeSheetIdx
                    Box(
                        modifier = Modifier
                            .height(34.dp)
                            .surfaceCard(
                                radius = 8.dp,
                                bg = if (selected) ClaudeAmber.copy(alpha = 0.16f) else CardSurface,
                                borderColor = if (selected) ClaudeAmber.copy(alpha = 0.55f) else Hairline,
                            )
                            .clickable { activeSheetIdx = idx }
                            .padding(horizontal = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = sheet.name,
                            color = if (selected) ClaudeAmber else TextSecondary,
                            fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        )
                    }
                }
            }
            HDivider()
        }

        // Thông báo khi bảng bị cắt ở giới hạn 5000 dòng × 100 cột
        if (activeSheet?.wasTruncated == true) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(StatusAmber.copy(alpha = 0.14f))
                    .padding(horizontal = 14.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LineIcon(Ic.INFO, StatusAmber, size = 15.dp)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Bảng tính lớn đã được cắt ở giới hạn 5.000 dòng × 100 cột (gốc: ${activeSheet.originalRowCount} dòng × ${activeSheet.originalColCount} cột).",
                    color = StatusAmber,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
            HDivider()
        }

        when {
            loading -> DocumentLoadingState(fileName = fileName, detail = "Đang đọc các trang tính…")
            parseError != null -> DocumentErrorState(fileName = fileName, message = parseError.orEmpty(), onRetry = onRetry)
            activeSheet == null || activeSheet.rows.isEmpty() -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("Trang tính trống", color = TextMuted, fontSize = 13.5.sp)
                }
            }
            else -> {
                val horizontalScroll = rememberScrollState()
                val colCount = activeSheet.columnCount.coerceIn(1, MAX_SHEET_COLS)
                val cellWidth = 128.dp
                val rowNumWidth = 56.dp

                Column(Modifier.fillMaxSize()) {
                    // Sticky Header Row (chữ cái cột A, B, C...)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(34.dp)
                            .background(PanelBg),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .width(rowNumWidth)
                                .fillMaxHeight()
                                .border(0.5.dp, Hairline),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "#",
                                color = TextMuted,
                                fontSize = 11.5.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .horizontalScroll(horizontalScroll),
                        ) {
                            for (c in 0 until colCount) {
                                Box(
                                    modifier = Modifier
                                        .width(cellWidth)
                                        .fillMaxHeight()
                                        .border(0.5.dp, Hairline)
                                        .padding(horizontal = 8.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = columnIndexToLetter(c),
                                        color = ClaudeAmber,
                                        fontSize = 11.5.sp,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }
                        }
                    }
                    HDivider()

                    // Danh sách dòng cuộn dọc + cuộn ngang đồng bộ
                    LazyColumn(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                    ) {
                        itemsIndexed(
                            items = activeSheet.rows,
                            key = { rIdx, _ -> "sheet-${activeSheet.name}-row-$rIdx" },
                        ) { rIdx, rowCells ->
                            val rowBg = if (rIdx == 0) {
                                ElevatedSurface.copy(alpha = 0.55f)
                            } else if (rIdx % 2 == 1) {
                                CodeSurface
                            } else {
                                CardSurface
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(34.dp)
                                    .background(rowBg),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                // Cột số thứ tự dòng cố định bên trái
                                Box(
                                    modifier = Modifier
                                        .width(rowNumWidth)
                                        .fillMaxHeight()
                                        .background(PanelBg)
                                        .border(0.5.dp, Hairline)
                                        .padding(horizontal = 6.dp),
                                    contentAlignment = Alignment.CenterEnd,
                                ) {
                                    Text(
                                        text = "${rIdx + 1}",
                                        color = TextMuted,
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace,
                                        style = TextStyle(fontFeatureSettings = "tnum"),
                                    )
                                }

                                // Các ô dữ liệu trong dòng
                                Row(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                        .horizontalScroll(horizontalScroll),
                                ) {
                                    for (c in 0 until colCount) {
                                        val valStr = rowCells.getOrNull(c).orEmpty()
                                        Box(
                                            modifier = Modifier
                                                .width(cellWidth)
                                                .fillMaxHeight()
                                                .border(0.5.dp, Hairline)
                                                .padding(horizontal = 8.dp),
                                            contentAlignment = Alignment.CenterStart,
                                        ) {
                                            Text(
                                                text = valStr,
                                                color = if (rIdx == 0) TextPrimary else TextSecondary,
                                                fontSize = 12.sp,
                                                fontFamily = FontFamily.Monospace,
                                                fontWeight = if (rIdx == 0) FontWeight.SemiBold else FontWeight.Normal,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// ───────────────────────────── 5. PPTX VIEWER (Danh sách thẻ Slide) ─────────────────────────────

data class PptxSlideCardData(
    val slideNumber: Int,
    val lines: List<String>,
)

private fun parsePptxBytes(rawBytes: ByteArray): List<PptxSlideCardData> {
    val slideEntries = mutableListOf<Pair<Int, ByteArray>>()
    val regex = Regex("^ppt/slides/slide(\\d+)\\.xml$", RegexOption.IGNORE_CASE)
    ZipInputStream(ByteArrayInputStream(rawBytes)).use { zis ->
        var entry = zis.nextEntry
        while (entry != null) {
            if (!entry.isDirectory) {
                val match = regex.find(entry.name.trimStart('/'))
                if (match != null) {
                    val num = match.groupValues[1].toIntOrNull() ?: (slideEntries.size + 1)
                    slideEntries.add(num to zis.readBytes())
                }
            }
            entry = zis.nextEntry
        }
    }
    return slideEntries
        .sortedBy { it.first }
        .map { (slideNum, xmlBytes) ->
            val lines = parsePptxSlideXml(xmlBytes)
            PptxSlideCardData(slideNumber = slideNum, lines = lines)
        }
}

private fun parsePptxSlideXml(xmlBytes: ByteArray): List<String> {
    val lines = mutableListOf<String>()
    val parser = Xml.newPullParser()
    parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
    parser.setInput(ByteArrayInputStream(xmlBytes), "UTF-8")

    var inParagraph = false
    var inText = false
    var paraBuilder = StringBuilder()

    fun localName(tag: String?): String = tag?.substringAfterLast(':').orEmpty()

    var eventType = parser.eventType
    while (eventType != XmlPullParser.END_DOCUMENT) {
        when (eventType) {
            XmlPullParser.START_TAG -> {
                when (localName(parser.name)) {
                    "p" -> {
                        inParagraph = true
                        paraBuilder = StringBuilder()
                    }
                    "t" -> if (inParagraph) inText = true
                }
            }
            XmlPullParser.TEXT -> if (inParagraph && inText) {
                paraBuilder.append(parser.text.orEmpty())
            }
            XmlPullParser.END_TAG -> {
                when (localName(parser.name)) {
                    "t" -> inText = false
                    "p" -> if (inParagraph) {
                        inParagraph = false
                        val txt = paraBuilder.toString().trim()
                        if (txt.isNotEmpty()) lines.add(txt)
                    }
                }
            }
        }
        eventType = parser.next()
    }
    return lines
}

@Composable
fun PresentationDocumentViewer(
    fileName: String,
    fileSize: Long,
    rawBytes: ByteArray,
    onRetry: () -> Unit,
) {
    var slides by remember(fileName, rawBytes) { mutableStateOf<List<PptxSlideCardData>?>(null) }
    var parseError by remember(fileName, rawBytes) { mutableStateOf<String?>(null) }
    var loading by remember(fileName, rawBytes) { mutableStateOf(true) }

    LaunchedEffect(fileName, rawBytes) {
        loading = true
        parseError = null
        val res = withContext(Dispatchers.IO) {
            runCatching { parsePptxBytes(rawBytes) }
        }
        loading = false
        res.onSuccess { list ->
            slides = list
        }.onFailure { err ->
            parseError = "Không giải nén được bài thuyết trình PPTX (${err.message})"
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBg),
    ) {
        DocumentViewerHeaderBar(
            fileName = fileName,
            fileSize = fileSize,
            badgeLabel = "PPTX",
            rawBytes = rawBytes,
            extension = "pptx",
            extraControls = {
                slides?.let { list ->
                    Text(
                        text = "${list.size} trang chiếu",
                        color = TextMuted,
                        fontSize = 11.5.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            },
        )

        when {
            loading -> DocumentLoadingState(fileName = fileName, detail = "Đang trích xuất các trang chiếu…")
            parseError != null -> DocumentErrorState(fileName = fileName, message = parseError.orEmpty(), onRetry = onRetry)
            slides.isNullOrEmpty() -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("Tệp PPTX không có trang chiếu nào", color = TextMuted, fontSize = 13.5.sp)
                }
            }
            else -> {
                val list = slides.orEmpty()
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(list, key = { "slide-${it.slideNumber}" }) { slide ->
                        val titleLine = slide.lines.firstOrNull()
                        val bodyLines = if (slide.lines.size > 1) slide.lines.drop(1) else emptyList()
                        Column(
                            modifier = Modifier
                                .widthIn(max = 820.dp)
                                .fillMaxWidth()
                                .surfaceCard(radius = CardRadius, bg = CardSurface)
                                .padding(16.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(ClaudeAmber.copy(alpha = 0.16f))
                                        .padding(horizontal = 8.dp, vertical = 3.dp),
                                ) {
                                    Text(
                                        text = "Slide ${slide.slideNumber}",
                                        color = ClaudeAmber,
                                        fontSize = 11.5.sp,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                                if (titleLine != null) {
                                    Spacer(Modifier.width(10.dp))
                                    Text(
                                        text = titleLine,
                                        color = TextPrimary,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            if (slide.lines.isEmpty()) {
                                Spacer(Modifier.height(10.dp))
                                Text(
                                    text = "(Trang chiếu không có văn bản)",
                                    color = TextSecondary,
                                    fontSize = 12.5.sp,
                                    fontStyle = FontStyle.Italic,
                                )
                            } else if (bodyLines.isNotEmpty()) {
                                Spacer(Modifier.height(10.dp))
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    bodyLines.forEach { line ->
                                        Text(
                                            text = "• $line",
                                            color = TextSecondary,
                                            fontSize = 13.5.sp,
                                            fontWeight = FontWeight.Normal,
                                            lineHeight = 20.sp,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
