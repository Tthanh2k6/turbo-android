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
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import kotlinx.coroutines.delay
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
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

/** Giới hạn dung lượng tệp mà daemon trả về cho trình xem. */
private const val MAX_VIEWER_FETCH_BYTES = 32L * 1024L * 1024L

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

/** Tên loại tệp hiện ở dòng phụ của thanh công cụ, cạnh dung lượng. */
private fun documentKindLabel(ext: String, fallback: String = "Tệp"): String {
    return when (ext.trim().lowercase()) {
        "pdf" -> "PDF"
        "docx" -> "Word"
        "odt" -> "ODT"
        "xlsx" -> "Excel"
        "ods" -> "ODS"
        "csv" -> "CSV"
        "tsv" -> "TSV"
        "pptx" -> "PowerPoint"
        "png" -> "PNG"
        "jpg", "jpeg" -> "JPEG"
        "webp" -> "WebP"
        "gif" -> "GIF"
        "bmp" -> "BMP"
        "svg" -> "SVG"
        "ico" -> "ICO"
        "heic", "heif" -> "HEIC"
        else -> fallback
    }
}

/** Chi tiết lỗi gốc để nối vào câu báo lỗi; rỗng nếu ngoại lệ không kèm thông điệp. */
private fun errorDetail(err: Throwable): String {
    val msg = err.message?.trim().orEmpty()
    return if (msg.isEmpty()) "" else " ($msg)"
}

/** Chú thích mờ trên thanh công cụ của trình xem: trang X/Y, kích thước, số dòng. */
@Composable
private fun ViewerCaption(text: String) {
    Text(
        text = text,
        color = TextMuted,
        fontSize = TextSize.caption,
        style = AppTextStyle.copy(fontFeatureSettings = "tnum"),
        maxLines = 1,
    )
}

/**
 * Mở tệp bằng ứng dụng khác. `null` khi app không khai báo FileProvider hoặc chưa có dữ liệu:
 * khi đó không gợi ý "mở bằng ứng dụng khác" ở bất kỳ đâu (DV-1).
 */
private class ExternalOpenAction(val open: () -> Unit)

@Composable
private fun rememberExternalOpenAction(
    fileName: String,
    extension: String,
    rawBytes: ByteArray?,
    onError: (String) -> Unit,
): ExternalOpenAction? {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val providerAuthority = remember(context) { findDeclaredFileProviderAuthority(context) }
    if (providerAuthority == null || rawBytes == null || rawBytes.isEmpty()) return null
    return ExternalOpenAction {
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
                onError("Không mở được bằng ứng dụng khác${errorDetail(err)}.")
            }
        }
    }
}

/** Câu gợi ý nối vào lỗi chỉ khi thật sự mở được bằng ứng dụng khác. */
private const val EXTERNAL_OPEN_HINT = "Thử mở bằng ứng dụng khác."

@Composable
fun DocumentViewerHeaderBar(
    fileName: String,
    fileSize: Long,
    badgeLabel: String,
    rawBytes: ByteArray?,
    extension: String,
    extraControls: @Composable () -> Unit = {},
) {
    var externalOpenError by remember { mutableStateOf<String?>(null) }
    val externalOpen = rememberExternalOpenAction(fileName, extension, rawBytes) { externalOpenError = it }
    val sizeLabel = formatByteSize(fileSize.takeIf { it > 0L } ?: (rawBytes?.size?.toLong() ?: 0L))

    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .padding(start = 16.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = fileName,
                    color = TextPrimary,
                    fontSize = TextSize.body,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = if (badgeLabel.isBlank()) sizeLabel else "$badgeLabel · $sizeLabel",
                    color = TextMuted,
                    fontSize = TextSize.caption,
                    lineHeight = 16.sp,
                    style = AppTextStyle.copy(fontFeatureSettings = "tnum"),
                    maxLines = 1,
                )
            }
            Spacer(Modifier.width(8.dp))

            extraControls()

            if (externalOpen != null) {
                Spacer(Modifier.width(4.dp))
                AppIconButton(
                    icon = Ic.EXTERNAL_LINK,
                    onClick = externalOpen.open,
                    contentDescription = "Mở bằng ứng dụng khác",
                )
            }
        }
        externalOpenError?.let { msg ->
            InlineNotice(
                text = msg,
                kind = NoticeKind.Error,
                onDismiss = { externalOpenError = null },
                modifier = Modifier.padding(start = 16.dp, end = 12.dp, bottom = 8.dp),
            )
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
    /**
     * Nút của màn chứa (ví dụ "Hỏi agent"), đặt cuối thanh công cụ của trình xem, trước nút
     * "Mở bằng ứng dụng khác". Khác `null` nghĩa là màn chứa đã bỏ thanh tiêu đề riêng, nên
     * trạng thái đang tải / lỗi cũng hiện thanh công cụ (tên, loại, dung lượng) để nút không mất.
     */
    extraControls: (@Composable () -> Unit)? = null,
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
            // Một nguyên nhân rõ ràng: vượt giới hạn dung lượng, hoặc mất kết nối
            loadError = if (tab.size > MAX_VIEWER_FETCH_BYTES) {
                "Tệp nặng ${formatByteSize(tab.size)}, vượt giới hạn 32 MB của trình xem."
            } else {
                "Kiểm tra kết nối tới daemon rồi tải lại."
            }
        }
    }

    // Thanh công cụ tối thiểu cho trạng thái đang tải / lỗi khi màn chứa không có tiêu đề riêng
    val stateHeader: @Composable () -> Unit = {
        if (extraControls != null) {
            DocumentViewerHeaderBar(
                fileName = tab.name,
                fileSize = tab.size,
                badgeLabel = documentKindLabel(ext, fallback = if (tab.isImage) "Ảnh" else "Tệp"),
                rawBytes = null,
                extension = ext,
                extraControls = extraControls,
            )
        }
    }

    when {
        loadingBytes && rawBytes == null && tab.imageBitmap == null -> {
            Column(Modifier.fillMaxSize().background(ObsidianBg)) {
                stateHeader()
                DocumentLoadingState(fileName = tab.name)
            }
        }
        loadError != null && rawBytes == null && tab.imageBitmap == null -> {
            Column(Modifier.fillMaxSize().background(ObsidianBg)) {
                stateHeader()
                DocumentErrorState(
                    title = "Không tải được ${tab.name}",
                    hint = loadError.orEmpty(),
                    onRetry = {
                        reloadNonce++
                        onReload()
                    },
                )
            }
        }
        ext in SupportedImageViewerExtensions -> {
            RichImageViewer(
                tab = tab,
                rawBytes = rawBytes,
                headerActions = extraControls,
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
                    headerActions = extraControls,
                )
            } else {
                Column(Modifier.fillMaxSize().background(ObsidianBg)) {
                    stateHeader()
                    DocumentLoadingState(fileName = tab.name)
                }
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
                    headerActions = extraControls,
                )
            } else {
                Column(Modifier.fillMaxSize().background(ObsidianBg)) {
                    stateHeader()
                    DocumentLoadingState(fileName = tab.name)
                }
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
                headerActions = extraControls,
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
                    headerActions = extraControls,
                )
            } else {
                Column(Modifier.fillMaxSize().background(ObsidianBg)) {
                    stateHeader()
                    DocumentLoadingState(fileName = tab.name)
                }
            }
        }
        else -> {
            Column(Modifier.fillMaxSize().background(ObsidianBg)) {
                stateHeader()
                DocumentErrorState(
                    title = "Chưa xem được tệp .$ext ở đây",
                    hint = "",
                    onRetry = onReload,
                )
            }
        }
    }
}

@Composable
private fun DocumentLoadingState(fileName: String) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBg),
        contentAlignment = Alignment.Center,
    ) {
        EmptyState(
            title = "Đang mở $fileName",
            action = { SpinningRing(color = TextMuted, size = 18.dp) },
        )
    }
}

/**
 * `title` nói việc gì hỏng, `hint` nói làm gì tiếp. Có `rawBytes` và app khai báo FileProvider
 * thì thêm câu gợi ý cùng nút "Mở bằng ứng dụng khác" (DV-1); không thì không nhắc tới.
 */
@Composable
private fun DocumentErrorState(
    title: String,
    hint: String,
    onRetry: () -> Unit,
    fileName: String = "",
    extension: String = "",
    rawBytes: ByteArray? = null,
    showRetry: Boolean = true,
) {
    var externalOpenError by remember { mutableStateOf<String?>(null) }
    val externalOpen = rememberExternalOpenAction(fileName, extension, rawBytes) { externalOpenError = it }
    val fullHint = if (externalOpen != null) "$hint $EXTERNAL_OPEN_HINT".trim() else hint
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBg),
        contentAlignment = Alignment.Center,
    ) {
        val hasActions = showRetry || externalOpen != null || externalOpenError != null
        EmptyState(
            title = title,
            hint = fullHint,
            icon = Ic.ALERT,
            action = if (!hasActions) null else ({
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (showRetry) {
                            AppButton(label = "Thử lại", onClick = onRetry, icon = Ic.REFRESH)
                        }
                        if (externalOpen != null) {
                            AppButton(
                                label = "Mở bằng ứng dụng khác",
                                onClick = externalOpen.open,
                                kind = ButtonKind.Ghost,
                                icon = Ic.EXTERNAL_LINK,
                            )
                        }
                    }
                    externalOpenError?.let { msg ->
                        Spacer(Modifier.height(12.dp))
                        InlineNotice(
                            text = msg,
                            kind = NoticeKind.Error,
                            onDismiss = { externalOpenError = null },
                            modifier = Modifier.widthIn(max = 420.dp),
                        )
                    }
                }
            }),
        )
    }
}

// ───────────────────────────── 1. IMAGES VIEWER (Pinch Zoom + Pan + Vừa màn hình / 100%) ─────────────────────────────

@Composable
fun RichImageViewer(
    tab: OpenEditorTab,
    rawBytes: ByteArray?,
    headerActions: (@Composable () -> Unit)? = null,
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
            .background(ObsidianBg),
    ) {
        DocumentViewerHeaderBar(
            fileName = tab.name,
            fileSize = tab.size,
            badgeLabel = documentKindLabel(tab.extension, fallback = "Ảnh"),
            rawBytes = rawBytes,
            extension = tab.extension,
            extraControls = {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    decodedBitmap?.let { bmp ->
                        ViewerCaption("${bmp.width}×${bmp.height} · ${(scale * 100).roundToInt()}%")
                        Spacer(Modifier.width(4.dp))
                    }
                    // Chọn "Vừa màn hình" hoặc "Cỡ thật"; đổi chế độ thì về lại tỉ lệ gốc
                    ChoiceChip(
                        label = "Vừa màn hình",
                        selected = fitScreenMode,
                        onClick = {
                            fitScreenMode = true
                            scale = 1f
                            offsetX = 0f
                            offsetY = 0f
                        },
                    )
                    ChoiceChip(
                        label = "Cỡ thật",
                        selected = !fitScreenMode,
                        onClick = {
                            fitScreenMode = false
                            scale = 1f
                            offsetX = 0f
                            offsetY = 0f
                        },
                    )
                    // Luôn có mặt để các chip không xê dịch khi bắt đầu chụm (DV-6)
                    AppButton(
                        label = "Đặt lại",
                        onClick = {
                            scale = 1f
                            offsetX = 0f
                            offsetY = 0f
                        },
                        kind = ButtonKind.Ghost,
                        compact = true,
                        enabled = scale != 1f || offsetX != 0f || offsetY != 0f,
                    )
                    headerActions?.invoke()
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
                Column(Modifier.fillMaxSize()) {
                    Text(
                        text = "Mã nguồn SVG",
                        color = TextMuted,
                        fontSize = TextSize.caption,
                    )
                    Spacer(Modifier.height(8.dp))
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .surfaceCard(radius = Radius.md, bg = CodeSurface)
                            .verticalScroll(rememberScrollState())
                            .padding(12.dp),
                    ) {
                        Text(
                            text = svgContent,
                            color = TextSecondary,
                            fontSize = TextSize.caption,
                            lineHeight = 18.sp,
                            fontFamily = MonoFont,
                        )
                    }
                }
            } else {
                DocumentErrorState(
                    title = "Không hiển thị được ảnh này",
                    hint = "Định dạng hoặc dữ liệu ảnh không đọc được.",
                    onRetry = {},
                    fileName = tab.name,
                    extension = tab.extension,
                    rawBytes = rawBytes,
                    showRetry = false,
                )
            }
        }
    }
}

// ───────────────────────────── 2. PDF VIEWER (PdfRenderer + LazyColumn + Trang X/Y + Pinch Zoom) ─────────────────────────────

/** Trang phóng to tối đa (lần so với vừa khung). */
private const val PDF_MAX_ZOOM = 3.5f

/** Trần điểm ảnh mỗi trang render (≈ 48 MB ARGB), dưới giới hạn vẽ bitmap 100 MB của Canvas. */
private const val PDF_MAX_PAGE_PIXELS = 12_000_000L

/** Cạnh dài nhất của bitmap trang, để không vượt cỡ texture của GPU. */
private const val PDF_MAX_PAGE_EDGE = 4096

private class PdfRenderHandle(
    val file: File,
    val descriptor: ParcelFileDescriptor,
    val renderer: PdfRenderer,
) {
    val mutex = Mutex()
    val pageCount: Int get() = renderer.pageCount

    /** Đệm theo dung lượng (KB): trang render ở mức zoom cao nặng gấp nhiều lần trang 100%. */
    val cache = object : LruCache<String, ImageBitmap>(128 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap): Int =
            (value.width.toLong() * value.height * 4L / 1024L).toInt().coerceAtLeast(1)
    }

    /** Tỉ lệ cao/rộng của từng trang, biết sau lần render đầu; giữ chỗ đúng cỡ khi render lại. */
    val aspectRatios = java.util.concurrent.ConcurrentHashMap<Int, Float>()

    fun closeQuietly() {
        runCatching { cache.evictAll() }
        runCatching { renderer.close() }
        runCatching { descriptor.close() }
        runCatching { file.delete() }
    }
}

/**
 * PDF: trang render lại theo mức zoom (nét ở 2–3,5×) sau khi người dùng ngừng chụm; cuộn dọc
 * bằng LazyColumn, cuộn ngang bằng một ScrollState chung cho mọi trang (DV-2). Không phóng
 * bằng graphicsLayer nên đầu trang 1 và cuối trang cuối luôn tới được.
 */
@Composable
fun PdfDocumentViewer(
    fileName: String,
    fileSize: Long,
    rawBytes: ByteArray,
    onRetry: () -> Unit,
    headerActions: (@Composable () -> Unit)? = null,
) {
    val context = LocalContext.current
    var handle by remember(fileName, rawBytes) { mutableStateOf<PdfRenderHandle?>(null) }
    var initError by remember(fileName, rawBytes) { mutableStateOf<String?>(null) }
    var initializing by remember(fileName, rawBytes) { mutableStateOf(true) }

    var zoomScale by rememberSaveable(fileName) { mutableFloatStateOf(1f) }
    // Mức zoom dùng để render trang; chỉ theo kịp zoomScale khi người dùng ngừng chụm
    var renderZoom by remember(fileName) { mutableFloatStateOf(zoomScale) }
    val listState = rememberLazyListState()
    val hScroll = rememberScrollState()
    var viewportWidthPx by remember { mutableIntStateOf(0) }
    // Điểm neo khi đổi zoom: vị trí tương đối trên bề ngang nội dung + toạ độ trên khung nhìn
    var zoomAnchorFraction by remember { mutableFloatStateOf(0.5f) }
    var zoomAnchorViewportX by remember { mutableFloatStateOf(Float.NaN) }

    fun setZoom(next: Float, focusX: Float? = null) {
        val clamped = next.coerceIn(1f, PDF_MAX_ZOOM)
        if (clamped == zoomScale) return
        val vw = viewportWidthPx.toFloat()
        val fx = focusX ?: (vw / 2f)
        val content = (hScroll.maxValue + vw).coerceAtLeast(1f)
        zoomAnchorFraction = ((hScroll.value + fx) / content).coerceIn(0f, 1f)
        zoomAnchorViewportX = fx
        zoomScale = clamped
    }

    LaunchedEffect(zoomScale) {
        // Chờ một khung hình để bố cục theo zoom mới (maxValue cập nhật) rồi giữ điểm neo
        withFrameNanos { }
        val vw = viewportWidthPx.toFloat()
        val fx = if (zoomAnchorViewportX.isNaN()) vw / 2f else zoomAnchorViewportX
        val content = hScroll.maxValue + vw
        val target = (zoomAnchorFraction * content - fx).roundToInt().coerceIn(0, hScroll.maxValue)
        hScroll.scrollTo(target)
        delay(220)
        renderZoom = zoomScale
    }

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
            initError = "Tệp có thể bị hỏng hoặc đặt mật khẩu${errorDetail(err)}."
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
            .background(ObsidianBg),
    ) {
        DocumentViewerHeaderBar(
            fileName = fileName,
            fileSize = fileSize,
            badgeLabel = documentKindLabel("pdf"),
            rawBytes = rawBytes,
            extension = "pdf",
            extraControls = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (totalPages > 0) {
                        ViewerCaption("Trang $currentPage/$totalPages")
                        Spacer(Modifier.width(8.dp))
                    }
                    AppIconButton(
                        icon = Ic.MINUS,
                        onClick = { setZoom(zoomScale - 0.25f) },
                        enabled = zoomScale > 1f,
                        contentDescription = "Thu nhỏ",
                    )
                    // Chạm vào số phần trăm để về 100%
                    AppButton(
                        label = "${(zoomScale * 100).roundToInt()}%",
                        onClick = { setZoom(1f) },
                        kind = ButtonKind.Ghost,
                        compact = true,
                    )
                    AppIconButton(
                        icon = Ic.PLUS,
                        onClick = { setZoom(zoomScale + 0.25f) },
                        enabled = zoomScale < PDF_MAX_ZOOM,
                        contentDescription = "Phóng to",
                    )
                    headerActions?.invoke()
                }
            },
        )

        when {
            initializing -> {
                DocumentLoadingState(fileName = fileName)
            }
            initError != null || currentHandle == null -> {
                DocumentErrorState(
                    title = "Không mở được $fileName",
                    hint = initError.orEmpty(),
                    onRetry = onRetry,
                    fileName = fileName,
                    extension = "pdf",
                    rawBytes = rawBytes,
                )
            }
            totalPages == 0 -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    EmptyState(title = "PDF này không có trang nào", icon = Ic.FILE)
                }
            }
            else -> {
                BoxWithConstraints(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .clipToBounds()
                        .onSizeChanged { viewportWidthPx = it.width }
                        // Chụm hai ngón: bắt ở pass Initial để danh sách không cuộn theo;
                        // một ngón thì để LazyColumn / cuộn ngang xử lý như thường
                        .pointerInput(fileName) {
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                do {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    if (event.changes.count { it.pressed } >= 2) {
                                        val zoom = event.calculateZoom()
                                        if (zoom != 1f) {
                                            setZoom(zoomScale * zoom, event.calculateCentroid(useCurrent = true).x)
                                        }
                                        event.changes.forEach { if (it.positionChanged()) it.consume() }
                                    }
                                } while (event.changes.any { it.pressed })
                            }
                        },
                ) {
                    val density = LocalDensity.current
                    val sidePad = 14.dp
                    val basePageWidth = (maxWidth - sidePad * 2).coerceIn(240.dp, 920.dp)
                    val pageWidth = basePageWidth * zoomScale
                    val rowWidth = maxOf(maxWidth, pageWidth + sidePad * 2)
                    val renderWidthPx = with(density) { (basePageWidth * renderZoom).roundToPx() }

                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        items(count = totalPages, key = { pageIdx -> "pdf-page-$pageIdx" }) { pageIdx ->
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(hScroll),
                            ) {
                                Box(Modifier.width(rowWidth), contentAlignment = Alignment.TopCenter) {
                                    PdfPageItem(
                                        handle = currentHandle,
                                        pageIndex = pageIdx,
                                        renderWidthPx = renderWidthPx,
                                        modifier = Modifier.width(pageWidth),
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

@Composable
private fun PdfPageItem(
    handle: PdfRenderHandle,
    pageIndex: Int,
    renderWidthPx: Int,
    modifier: Modifier = Modifier,
) {
    val cacheKey = "$pageIndex@$renderWidthPx"
    // Giữ bitmap cũ trong lúc render bản nét hơn, để trang không nháy hay đổi chiều cao
    var pageBitmap by remember(handle, pageIndex) { mutableStateOf(handle.cache.get(cacheKey)) }
    var pageRatio by remember(handle, pageIndex) {
        mutableFloatStateOf(handle.aspectRatios[pageIndex] ?: 1.414f)
    }

    LaunchedEffect(handle, cacheKey) {
        handle.cache.get(cacheKey)?.let { cached ->
            pageBitmap = cached
            return@LaunchedEffect
        }
        val rendered = withContext(Dispatchers.IO) {
            handle.mutex.withLock {
                handle.cache.get(cacheKey)?.let { return@withLock it }
                runCatching {
                    handle.renderer.openPage(pageIndex).use { page ->
                        val ratio = page.height.toFloat() / page.width.coerceAtLeast(1).toFloat()
                        handle.aspectRatios[pageIndex] = ratio
                        var w = renderWidthPx.coerceIn(320, PDF_MAX_PAGE_EDGE)
                        var h = (w * ratio).roundToInt().coerceAtLeast(1)
                        val pixels = w.toLong() * h
                        if (pixels > PDF_MAX_PAGE_PIXELS || h > PDF_MAX_PAGE_EDGE * 2) {
                            val f = minOf(
                                kotlin.math.sqrt(PDF_MAX_PAGE_PIXELS.toDouble() / pixels),
                                (PDF_MAX_PAGE_EDGE * 2).toDouble() / h,
                            )
                            w = (w * f).toInt().coerceAtLeast(1)
                            h = (h * f).toInt().coerceAtLeast(1)
                        }
                        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        bmp.eraseColor(android.graphics.Color.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        val img = bmp.asImageBitmap()
                        handle.cache.put(cacheKey, img)
                        img
                    }
                }.getOrNull()
            }
        }
        if (rendered != null) {
            pageBitmap = rendered
            pageRatio = handle.aspectRatios[pageIndex] ?: (rendered.height.toFloat() / rendered.width.coerceAtLeast(1))
        }
    }

    // Trang nằm thẳng trên nền; viền mảnh để trang trắng không lẫn vào nền của theme sáng
    val pageShape = RoundedCornerShape(Radius.xs)
    Box(
        modifier = modifier
            .aspectRatio(1f / pageRatio.coerceAtLeast(0.05f))
            .clip(pageShape)
            .background(CardSurface)
            .border(1.dp, Hairline, pageShape),
        contentAlignment = Alignment.Center,
    ) {
        val bmp = pageBitmap
        if (bmp != null) {
            Image(
                bitmap = bmp,
                contentDescription = "Trang ${pageIndex + 1}",
                contentScale = ContentScale.FillBounds,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            SpinningRing(color = TextMuted, size = 18.dp)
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
                                                fontWeight = if (r.bold) FontWeight.SemiBold else FontWeight.Normal,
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
    headerActions: (@Composable () -> Unit)? = null,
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
            parseError = "Tệp có thể bị hỏng${errorDetail(err)}."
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
            badgeLabel = documentKindLabel(extension),
            rawBytes = rawBytes,
            extension = extension,
            extraControls = {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Số khối phân tích không có nghĩa với người đọc; chỉ báo số bảng khi có (DV-7)
                    val tableCount = blocks?.count { it is DocxBlock.Table } ?: 0
                    if (tableCount > 0) ViewerCaption("$tableCount bảng")
                    headerActions?.invoke()
                }
            },
        )

        when {
            loading -> DocumentLoadingState(fileName = fileName)
            parseError != null -> DocumentErrorState(
                title = "Không đọc được $fileName",
                hint = parseError.orEmpty(),
                onRetry = onRetry,
                fileName = fileName,
                extension = extension,
                rawBytes = rawBytes,
            )
            blocks.isNullOrEmpty() -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    EmptyState(title = "Tài liệu trống", icon = Ic.FILE)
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
        0 -> TextSize.display
        1 -> TextSize.title
        2 -> TextSize.title
        3 -> TextSize.reading
        4, 5, 6 -> TextSize.reading
        else -> TextSize.reading
    }
    // Tối thiểu theo DESIGN §2: display 30, title 23, reading 22; đoạn văn thường 24 (1,5×) cho dễ đọc.
    val lineHeight = when (headingLvl) {
        0 -> 30.sp
        1 -> 25.sp
        2 -> 23.sp
        null -> 24.sp
        else -> 22.sp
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
                color = TextMuted,
                fontSize = TextSize.reading,
                lineHeight = lineHeight,
                style = AppTextStyle.copy(fontFeatureSettings = "tnum"),
                modifier = Modifier.width(26.dp),
            )
        }
        Text(
            text = block.text,
            color = TextPrimary,
            fontSize = fontSize,
            lineHeight = lineHeight,
            fontWeight = if (headingLvl != null) FontWeight.SemiBold else FontWeight.Normal,
            modifier = Modifier.weight(1f),
        )
    }
}

/** Bảng Word: ≤ 4 cột thì chia đều bề ngang; nhiều cột hơn thì 160dp mỗi cột và cuộn ngang (DV-9). */
@Composable
private fun WordTableGrid(table: DocxBlock.Table) {
    val colCount = table.rows.maxOfOrNull { it.size }?.coerceAtLeast(1) ?: 1
    val numericCols = remember(table) { detectNumericColumns(table.rows, colCount) }
    val fitColumns = colCount <= 4
    val cellWidth = 160.dp
    Column(
        modifier = Modifier
            .widthIn(max = 860.dp)
            .fillMaxWidth()
            .then(if (fitColumns) Modifier else Modifier.horizontalScroll(rememberScrollState())),
    ) {
        table.rows.forEachIndexed { rIdx, row ->
            val isHeader = rIdx == 0
            if (rIdx > 0) {
                HDivider(if (fitColumns) Modifier.fillMaxWidth() else Modifier.width(cellWidth * colCount))
            }
            Row(if (fitColumns) Modifier.fillMaxWidth() else Modifier) {
                for (cIdx in 0 until colCount) {
                    val cellText = row.getOrNull(cIdx).orEmpty()
                    val numericCol = numericCols[cIdx]
                    Text(
                        text = cellText,
                        color = if (isHeader) TextMuted else TextPrimary,
                        fontSize = if (isHeader) TextSize.caption else TextSize.body,
                        lineHeight = 19.sp,
                        fontFamily = if (numericCol && !isHeader) MonoFont else AppFont,
                        fontWeight = if (isHeader) FontWeight.Medium else FontWeight.Normal,
                        textAlign = if (numericCol) TextAlign.End else TextAlign.Start,
                        modifier = (if (fitColumns) Modifier.weight(1f) else Modifier.width(cellWidth))
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                    )
                }
            }
        }
    }
}

/** Ô chỉ gồm chữ số, dấu phân cách, dấu âm, phần trăm hoặc ký hiệu tiền tệ. */
private fun isNumericCell(text: String): Boolean {
    val t = text.trim()
    if (t.isEmpty() || t.length > 24) return false
    var digits = 0
    for (ch in t) {
        when {
            ch.isDigit() -> digits++
            ch in ".,-+%()  " -> {}
            Character.getType(ch) == Character.CURRENCY_SYMBOL.toInt() -> {}
            else -> return false
        }
    }
    return digits > 0
}

/**
 * Xác định cột số của một bảng: mọi ô có dữ liệu trong cột (bỏ dòng tiêu đề, xét tối đa
 * `sampleRows` dòng đầu) đều là số. Cột số được căn phải và dùng phông đơn cách.
 */
private fun detectNumericColumns(
    rows: List<List<String>>,
    colCount: Int,
    sampleRows: Int = 200,
): BooleanArray {
    val seen = BooleanArray(colCount)
    val numeric = BooleanArray(colCount) { true }
    val last = minOf(rows.size - 1, sampleRows)
    for (r in 1..last) {
        val row = rows[r]
        for (c in 0 until minOf(colCount, row.size)) {
            val cell = row[c]
            if (cell.isBlank()) continue
            seen[c] = true
            if (numeric[c] && !isNumericCell(cell)) numeric[c] = false
        }
    }
    return BooleanArray(colCount) { seen[it] && numeric[it] }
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

/** Bề rộng cột theo giá trị dài nhất trong 50 dòng đầu, trong khoảng 96–320dp (DV-3). */
private fun estimateSheetColumnWidths(
    rows: List<List<String>>,
    colCount: Int,
    numericCols: BooleanArray,
): List<Dp> {
    val sample = rows.take(50)
    return List(colCount) { c ->
        val longest = sample.maxOfOrNull { row -> row.getOrNull(c)?.length ?: 0 } ?: 0
        val perChar = if (numericCols[c]) 8.4f else 7.6f
        (longest.coerceAtMost(60) * perChar + 20f).coerceIn(96f, 320f).dp
    }
}

/** Dòng đầu là tiêu đề chữ (phần lớn ô không phải số) thì ghim nó khi cuộn (DV-5). */
private fun isTextHeaderRow(rows: List<List<String>>): Boolean {
    if (rows.size < 2) return false
    val cells = rows[0].filter { it.isNotBlank() }
    if (cells.isEmpty()) return false
    val textCells = cells.count { !isNumericCell(it) }
    return textCells * 2 > cells.size
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SpreadsheetDocumentViewer(
    fileName: String,
    fileSize: Long,
    extension: String,
    rawBytes: ByteArray,
    onSwitchToTextEditor: (() -> Unit)? = null,
    onRetry: () -> Unit,
    headerActions: (@Composable () -> Unit)? = null,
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
            parseError = "Tệp có thể bị hỏng${errorDetail(err)}."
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
            badgeLabel = documentKindLabel(extension),
            rawBytes = rawBytes,
            extension = extension,
            extraControls = {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    activeSheet?.let { sh ->
                        ViewerCaption("${sh.rows.size} dòng × ${sh.columnCount} cột")
                    }
                    if (onSwitchToTextEditor != null && (extension == "csv" || extension == "tsv")) {
                        AppButton(
                            label = "Sửa văn bản",
                            onClick = onSwitchToTextEditor,
                            icon = Ic.EDIT,
                            compact = true,
                        )
                    }
                    headerActions?.invoke()
                }
            },
        )

        // Thanh tab chọn Sheet
        if (currentSheets.size > 1) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                currentSheets.forEachIndexed { idx, sheet ->
                    ChoiceChip(
                        label = sheet.name,
                        selected = idx == activeSheetIdx,
                        onClick = { activeSheetIdx = idx },
                    )
                }
            }
            HDivider()
        }

        // Thông báo khi bảng bị cắt ở giới hạn 5000 dòng × 100 cột
        if (activeSheet?.wasTruncated == true) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LineIcon(Ic.INFO, StatusAmber, size = 16.dp)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Chỉ hiện 5.000 dòng × 100 cột đầu. Tệp gốc có ${activeSheet.originalRowCount} dòng × ${activeSheet.originalColCount} cột.",
                    color = TextSecondary,
                    fontSize = TextSize.caption,
                    lineHeight = 17.sp,
                    style = AppTextStyle.copy(fontFeatureSettings = "tnum"),
                )
            }
            HDivider()
        }

        when {
            loading -> DocumentLoadingState(fileName = fileName)
            parseError != null -> DocumentErrorState(
                title = "Không đọc được $fileName",
                hint = parseError.orEmpty(),
                onRetry = onRetry,
                fileName = fileName,
                extension = extension,
                rawBytes = rawBytes,
            )
            activeSheet == null || activeSheet.rows.isEmpty() -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    EmptyState(title = "Trang tính trống", icon = Ic.FILE)
                }
            }
            else -> {
                val horizontalScroll = rememberScrollState()
                val colCount = activeSheet.columnCount.coerceIn(1, MAX_SHEET_COLS)
                val rowNumWidth = 56.dp
                val numericCols = remember(activeSheet, colCount) {
                    detectNumericColumns(activeSheet.rows, colCount)
                }
                val colWidths = remember(activeSheet, colCount) {
                    estimateSheetColumnWidths(activeSheet.rows, colCount, numericCols)
                }
                val density = LocalDensity.current
                // Mép trái của từng cột (px) để đổi vị trí chạm thành cột
                val colStartsPx = remember(colWidths, density) {
                    val starts = IntArray(colCount + 1)
                    for (c in 0 until colCount) {
                        starts[c + 1] = starts[c] + with(density) { colWidths[c].roundToPx() }
                    }
                    starts
                }
                val pinHeader = remember(activeSheet) { isTextHeaderRow(activeSheet.rows) }
                var selectedCell by remember(activeSheet) { mutableStateOf<Pair<Int, Int>?>(null) }

                fun columnAt(contentX: Float): Int? {
                    val x = contentX.roundToInt()
                    if (x < 0 || x >= colStartsPx[colCount]) return null
                    var lo = 0
                    var hi = colCount - 1
                    while (lo < hi) {
                        val mid = (lo + hi + 1) / 2
                        if (colStartsPx[mid] <= x) lo = mid else hi = mid - 1
                    }
                    return lo
                }

                // Một dòng của bảng; dùng cho cả dòng tiêu đề ghim và các dòng dữ liệu
                val sheetRow: @Composable (Int, List<String>) -> Unit = { rIdx, rowCells ->
                    Column(Modifier.background(ObsidianBg)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(36.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            // Cột số thứ tự dòng cố định bên trái
                            Box(
                                modifier = Modifier
                                    .width(rowNumWidth)
                                    .fillMaxHeight()
                                    .padding(horizontal = 8.dp),
                                contentAlignment = Alignment.CenterEnd,
                            ) {
                                Text(
                                    text = "${rIdx + 1}",
                                    color = TextMuted,
                                    fontSize = TextSize.caption,
                                    fontFamily = MonoFont,
                                )
                            }
                            VDivider()

                            // Các ô dữ liệu; cột số căn phải, phông đơn cách. Chạm ô để xem đầy đủ
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .pointerInput(rIdx, colStartsPx) {
                                        detectTapGestures { offset ->
                                            columnAt(offset.x + horizontalScroll.value)?.let { c ->
                                                selectedCell = rIdx to c
                                            }
                                        }
                                    }
                                    .horizontalScroll(horizontalScroll),
                            ) {
                                for (c in 0 until colCount) {
                                    val valStr = rowCells.getOrNull(c).orEmpty()
                                    val numericCol = numericCols[c]
                                    val selected = selectedCell?.let { it.first == rIdx && it.second == c } == true
                                    Box(
                                        modifier = Modifier
                                            .width(colWidths[c])
                                            .fillMaxHeight()
                                            .background(if (selected) ElevatedSurface else Color.Transparent)
                                            .padding(horizontal = 8.dp),
                                        contentAlignment = if (numericCol) Alignment.CenterEnd else Alignment.CenterStart,
                                    ) {
                                        Text(
                                            text = valStr,
                                            color = TextPrimary,
                                            fontSize = TextSize.body,
                                            fontFamily = if (numericCol && (rIdx > 0 || isNumericCell(valStr))) MonoFont else AppFont,
                                            fontWeight = if (rIdx == 0) FontWeight.Medium else FontWeight.Normal,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                        HDivider()
                    }
                }

                Column(Modifier.fillMaxSize()) {
                    // Thanh xem ô: tham chiếu + giá trị đầy đủ của ô vừa chạm; luôn chiếm chỗ để bảng không nhảy
                    val sel = selectedCell
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 40.dp, max = 96.dp)
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (sel == null) {
                            Text(
                                text = "Chạm một ô để xem đầy đủ",
                                color = TextMuted,
                                fontSize = TextSize.caption,
                            )
                        } else {
                            val (sr, sc) = sel
                            val value = activeSheet.rows.getOrNull(sr)?.getOrNull(sc).orEmpty()
                            Text(
                                text = "${columnIndexToLetter(sc)}${sr + 1}",
                                color = TextMuted,
                                fontSize = TextSize.caption,
                                fontFamily = MonoFont,
                                modifier = Modifier.widthIn(min = 48.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            if (value.isEmpty()) {
                                Text(
                                    text = "Ô trống",
                                    color = TextMuted,
                                    fontSize = TextSize.body,
                                    modifier = Modifier.weight(1f),
                                )
                            } else {
                                SelectionContainer(
                                    Modifier
                                        .weight(1f)
                                        .verticalScroll(rememberScrollState()),
                                ) {
                                    Text(
                                        text = value,
                                        color = TextPrimary,
                                        fontSize = TextSize.body,
                                        lineHeight = 20.sp,
                                        fontFamily = if (isNumericCell(value)) MonoFont else AppFont,
                                    )
                                }
                            }
                            AppIconButton(
                                icon = Ic.CLOSE,
                                onClick = { selectedCell = null },
                                size = 36.dp,
                                iconSize = 16.dp,
                                contentDescription = "Bỏ chọn ô",
                            )
                        }
                    }
                    HDivider()

                    // Hàng chữ cái cột A, B, C... cố định
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(32.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .width(rowNumWidth)
                                .fillMaxHeight()
                                .padding(horizontal = 8.dp),
                            contentAlignment = Alignment.CenterEnd,
                        ) {
                            Text(
                                text = "#",
                                color = TextMuted,
                                fontSize = TextSize.caption,
                            )
                        }
                        VDivider()
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .horizontalScroll(horizontalScroll),
                        ) {
                            for (c in 0 until colCount) {
                                Box(
                                    modifier = Modifier
                                        .width(colWidths[c])
                                        .fillMaxHeight()
                                        .padding(horizontal = 8.dp),
                                    contentAlignment = if (numericCols[c]) Alignment.CenterEnd else Alignment.CenterStart,
                                ) {
                                    Text(
                                        text = columnIndexToLetter(c),
                                        color = TextMuted,
                                        fontSize = TextSize.caption,
                                        fontWeight = FontWeight.Medium,
                                    )
                                }
                            }
                        }
                    }
                    HDivider()

                    // Danh sách dòng cuộn dọc + cuộn ngang đồng bộ; dòng tiêu đề chữ ghim ở trên
                    val firstDataRow = if (pinHeader) 1 else 0
                    LazyColumn(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                    ) {
                        if (pinHeader) {
                            stickyHeader(key = "sheet-${activeSheet.name}-header") {
                                sheetRow(0, activeSheet.rows[0])
                            }
                        }
                        items(
                            count = activeSheet.rows.size - firstDataRow,
                            key = { i -> "sheet-${activeSheet.name}-row-${i + firstDataRow}" },
                        ) { i ->
                            val rIdx = i + firstDataRow
                            sheetRow(rIdx, activeSheet.rows[rIdx])
                        }
                    }
                }
            }
        }
    }
}

// ───────────────────────────── 5. PPTX VIEWER (Danh sách trang chiếu) ─────────────────────────────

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
    headerActions: (@Composable () -> Unit)? = null,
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
            parseError = "Tệp có thể bị hỏng${errorDetail(err)}."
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
            badgeLabel = documentKindLabel("pptx"),
            rawBytes = rawBytes,
            extension = "pptx",
            extraControls = {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    slides?.let { list ->
                        ViewerCaption("${list.size} trang chiếu")
                    }
                    headerActions?.invoke()
                }
            },
        )

        when {
            loading -> DocumentLoadingState(fileName = fileName)
            parseError != null -> DocumentErrorState(
                title = "Không đọc được $fileName",
                hint = parseError.orEmpty(),
                onRetry = onRetry,
                fileName = fileName,
                extension = "pptx",
                rawBytes = rawBytes,
            )
            slides.isNullOrEmpty() -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    EmptyState(title = "Bài thuyết trình không có trang chiếu nào", icon = Ic.FILE)
                }
            }
            else -> {
                val list = slides.orEmpty()
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
                ) {
                    itemsIndexed(list, key = { _, slide -> "slide-${slide.slideNumber}" }) { idx, slide ->
                        val titleLine = slide.lines.firstOrNull()
                        val bodyLines = if (slide.lines.size > 1) slide.lines.drop(1) else emptyList()
                        Column(
                            modifier = Modifier
                                .widthIn(max = 820.dp)
                                .fillMaxWidth(),
                        ) {
                            if (idx > 0) {
                                Spacer(Modifier.height(16.dp))
                                HDivider()
                                Spacer(Modifier.height(16.dp))
                            }
                            Text(
                                text = "Trang chiếu ${slide.slideNumber}",
                                color = TextMuted,
                                fontSize = TextSize.caption,
                                lineHeight = 16.sp,
                                style = AppTextStyle.copy(fontFeatureSettings = "tnum"),
                            )
                            if (titleLine != null) {
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = titleLine,
                                    color = TextPrimary,
                                    fontSize = TextSize.reading,
                                    lineHeight = 22.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (slide.lines.isEmpty()) {
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = "Không có văn bản",
                                    color = TextMuted,
                                    fontSize = TextSize.body,
                                )
                            } else if (bodyLines.isNotEmpty()) {
                                Spacer(Modifier.height(8.dp))
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    bodyLines.forEach { line ->
                                        Text(
                                            text = "• $line",
                                            color = TextSecondary,
                                            fontSize = TextSize.body,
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
