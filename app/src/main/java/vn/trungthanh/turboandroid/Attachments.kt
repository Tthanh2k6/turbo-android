package vn.trungthanh.turboandroid

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Base64
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

const val MAX_ATTACHMENT_BYTES = 20L * 1024L * 1024L // 20 MB theo SPEC_V4

data class PendingAttachment(
    val localId: String,
    val name: String,
    val mime: String,
    val size: Long,
    val dataBase64: String,
    val thumbnail: ImageBitmap? = null,
    val uploadedPath: String? = null,
    val uploading: Boolean = false,
    val error: String? = null,
) {
    val isImage: Boolean
        get() = mime.lowercase().startsWith("image/") ||
            name.substringAfterLast('.', "").lowercase() in setOf("png", "jpg", "jpeg", "webp", "gif", "bmp")

    fun toMessageAttachment(): MessageAttachment {
        val finalPath = uploadedPath?.takeIf { it.isNotBlank() } ?: name
        if (thumbnail != null) {
            AttachmentThumbnailCache.put(finalPath, thumbnail)
            AttachmentThumbnailCache.put(name, thumbnail)
        }
        return MessageAttachment(
            path = finalPath,
            name = name,
            mime = mime,
            size = size,
            thumbnail = thumbnail,
        )
    }
}

object AttachmentThumbnailCache {
    private val map = ConcurrentHashMap<String, ImageBitmap>()

    fun get(key: String): ImageBitmap? {
        val clean = key.trim()
        if (clean.isEmpty()) return null
        return map[clean] ?: map[clean.substringAfterLast('/')]
    }

    fun put(key: String, bitmap: ImageBitmap) {
        val clean = key.trim()
        if (clean.isEmpty()) return
        if (map.size > 120) {
            map.clear()
        }
        map[clean] = bitmap
        val base = clean.substringAfterLast('/')
        if (base.isNotEmpty()) {
            map[base] = bitmap
        }
    }
}

fun guessMimeFromFilename(name: String): String {
    return when (name.substringAfterLast('.', "").lowercase()) {
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        "svg" -> "image/svg+xml"
        "pdf" -> "application/pdf"
        "json" -> "application/json"
        "md", "markdown" -> "text/markdown"
        "txt", "log", "csv" -> "text/plain"
        "kt", "java", "js", "mjs", "ts", "tsx", "py", "sh", "html", "css", "xml", "yml", "yaml" -> "text/plain"
        "zip" -> "application/zip"
        else -> "application/octet-stream"
    }
}

private fun decodeDownsampledThumbnail(bytes: ByteArray, maxSide: Int = 256): ImageBitmap? {
    if (bytes.isEmpty()) return null
    return try {
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, boundsOpts)
        val w = boundsOpts.outWidth
        val h = boundsOpts.outHeight
        if (w <= 0 || h <= 0) return null

        var sampleSize = 1
        while (w / sampleSize > maxSide * 2 || h / sampleSize > maxSide * 2) {
            sampleSize *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts) ?: return null
        bmp.asImageBitmap()
    } catch (_: Exception) {
        null
    }
}

fun readUriToPendingAttachment(context: Context, uri: Uri): Result<PendingAttachment> {
    return runCatching {
        val resolver = context.contentResolver
        var displayName = ""
        var reportedSize = -1L

        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                    displayName = cursor.getString(nameIdx).orEmpty().trim()
                }
                if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                    reportedSize = cursor.getLong(sizeIdx)
                }
            }
        }

        if (reportedSize > MAX_ATTACHMENT_BYTES) {
            throw IllegalArgumentException(
                "Tệp \"${displayName.ifEmpty { "đã chọn" }}\" (${formatByteSize(reportedSize)}) vượt giới hạn 20 MB",
            )
        }

        if (displayName.isEmpty()) {
            displayName = uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
                ?: "tep-${System.currentTimeMillis()}"
        }

        val mime = resolver.getType(uri)?.trim()?.takeIf { it.isNotEmpty() }
            ?: guessMimeFromFilename(displayName)

        val bytes = resolver.openInputStream(uri)?.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            var total = 0L
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                total += read
                if (total > MAX_ATTACHMENT_BYTES) {
                    throw IllegalArgumentException("Tệp \"$displayName\" vượt giới hạn tối đa 20 MB")
                }
                out.write(buf, 0, read)
            }
            out.toByteArray()
        } ?: throw IllegalStateException("Không mở được dữ liệu tệp \"$displayName\"")

        val thumb = if (mime.lowercase().startsWith("image/") ||
            displayName.substringAfterLast('.', "").lowercase() in setOf("png", "jpg", "jpeg", "webp", "gif", "bmp")
        ) {
            decodeDownsampledThumbnail(bytes, maxSide = 256)
        } else {
            null
        }

        if (thumb != null) {
            AttachmentThumbnailCache.put(displayName, thumb)
        }

        val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
        PendingAttachment(
            localId = "att-${System.currentTimeMillis()}-${displayName.hashCode()}",
            name = displayName,
            mime = mime,
            size = bytes.size.toLong(),
            dataBase64 = b64,
            thumbnail = thumb,
        )
    }
}

fun bitmapToPendingAttachment(bitmap: Bitmap): Result<PendingAttachment> {
    return runCatching {
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out)
        val bytes = out.toByteArray()
        if (bytes.size > MAX_ATTACHMENT_BYTES) {
            throw IllegalArgumentException("Ảnh chụp vượt quá giới hạn 20 MB")
        }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val fileName = "camera-$stamp.jpg"
        val thumb = decodeDownsampledThumbnail(bytes, maxSide = 256) ?: bitmap.asImageBitmap()
        AttachmentThumbnailCache.put(fileName, thumb)

        PendingAttachment(
            localId = "cam-${System.currentTimeMillis()}",
            name = fileName,
            mime = "image/jpeg",
            size = bytes.size.toLong(),
            dataBase64 = Base64.encodeToString(bytes, Base64.NO_WRAP),
            thumbnail = thumb,
        )
    }
}

/**
 * Trích xuất các tệp đính kèm từ văn bản tin nhắn (@.turbo-uploads/...) khi tải lại lịch sử
 * nếu tin nhắn chưa có danh sách attachments tách riêng.
 */
private val InlineUploadPathRegex = Regex("""@?([^\s"'`]*\.turbo-uploads/[^\s"'`]+)""")

fun extractFallbackAttachmentsFromText(text: String): List<MessageAttachment> {
    if (!text.contains(".turbo-uploads/")) return emptyList()
    val results = ArrayList<MessageAttachment>()
    for (m in InlineUploadPathRegex.findAll(text)) {
        val path = m.groupValues[1].trim()
        if (path.isNotEmpty() && results.none { it.path == path }) {
            val name = path.substringAfterLast('/')
            val mime = guessMimeFromFilename(name)
            results.add(
                MessageAttachment(
                    path = path,
                    name = name,
                    mime = mime,
                    thumbnail = AttachmentThumbnailCache.get(path),
                ),
            )
        }
    }
    return results
}

// ───────────────────────────── Chip đính kèm phía trên ô nhập (Composer) ─────────────────────────────

@Composable
fun ComposerAttachmentsChipRow(
    attachments: List<PendingAttachment>,
    onRemove: (PendingAttachment) -> Unit,
    onRetryUpload: (PendingAttachment) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (attachments.isEmpty()) return

    var previewTarget by remember { mutableStateOf<PendingAttachment?>(null) }
    val failed = attachments.filter { it.error != null }

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            attachments.forEach { item ->
                Row(
                    modifier = Modifier
                        .height(40.dp)
                        .clip(RoundedCornerShape(Radius.sm))
                        .background(ElevatedSurface)
                        .clickable(enabled = item.thumbnail != null) { previewTarget = item }
                        .padding(start = 8.dp, end = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (item.thumbnail != null) {
                        Image(
                            bitmap = item.thumbnail,
                            contentDescription = item.name,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(24.dp)
                                .clip(RoundedCornerShape(Radius.xs)),
                        )
                    } else {
                        val (ic, _) = fileIconAndTintFor(item.name, "file")
                        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                            LineIcon(ic, TextSecondary, size = 16.dp)
                        }
                    }

                    Spacer(Modifier.width(8.dp))

                    Text(
                        text = item.name,
                        color = TextPrimary,
                        fontSize = TextSize.body,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 160.dp),
                    )

                    Spacer(Modifier.width(8.dp))

                    when {
                        item.uploading -> SpinningRing(size = 12.dp, stroke = 1.5.dp)
                        item.error != null -> {
                            Badge(text = "Lỗi", color = DangerRed)
                            // Thử tải lên lại là một nút riêng, không ẩn trong chạm cả chip
                            AppIconButton(
                                icon = Ic.REFRESH,
                                onClick = { onRetryUpload(item) },
                                size = 36.dp,
                                iconSize = 16.dp,
                                contentDescription = "Tải lên lại ${item.name}",
                            )
                        }
                        else -> Text(
                            text = formatByteSize(item.size),
                            color = TextMuted,
                            fontSize = TextSize.caption,
                            maxLines = 1,
                        )
                    }

                    AppIconButton(
                        icon = Ic.CLOSE,
                        onClick = { onRemove(item) },
                        size = 36.dp,
                        iconSize = 14.dp,
                        contentDescription = "Bỏ ${item.name}",
                    )
                }
            }
        }

        // Nguyên nhân lỗi tải lên, mỗi tệp một dòng dưới hàng chip
        failed.forEach { item ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LineIcon(Ic.ALERT, DangerRed, size = 14.dp)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "${item.name}: ${item.error.orEmpty().ifBlank { "lỗi tải lên" }}",
                    color = TextSecondary,
                    fontSize = TextSize.caption,
                    lineHeight = 18.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }

    val target = previewTarget
    if (target?.thumbnail != null) {
        AttachmentImagePreviewDialog(
            title = target.name,
            subtitle = "${target.mime} · ${formatByteSize(target.size)}",
            bitmap = target.thumbnail,
            onDismiss = { previewTarget = null },
            // Giải mã lại từ dữ liệu gốc theo cỡ màn hình thay vì phóng thumbnail ~512px
            loadFullImage = if (target.dataBase64.isNotEmpty()) {
                {
                    withContext(Dispatchers.Default) {
                        runCatching { Base64.decode(target.dataBase64, Base64.NO_WRAP) }.getOrNull()
                            ?.let { decodeDownsampledThumbnail(it, maxSide = PREVIEW_MAX_SIDE) }
                    }
                }
            } else {
                null
            },
        )
    }
}

/** Ảnh xem trước giải mã tới khoảng 2× giá trị này mỗi cạnh (đủ nét trên màn 13"). */
private const val PREVIEW_MAX_SIDE = 1024

// ───────────────────────────── Menu chọn nguồn đính kèm (Kẹp giấy + Camera) ─────────────────────────────

@Composable
fun AttachmentPickerMenuBar(
    onPickImages: () -> Unit,
    onPickFiles: () -> Unit,
    onTakeCameraPhoto: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    onPickRecentImage: (Uri) -> Unit = {},
    onUnpickRecentImage: ((Uri) -> Unit)? = null,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        RecentImagesStrip(onPick = onPickRecentImage, onUnpick = onUnpickRecentImage)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 6.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AppButton(
                label = "Thư viện ảnh",
                onClick = {
                    onDismiss()
                    onPickImages()
                },
                kind = ButtonKind.Ghost,
                icon = Ic.IMAGE,
                compact = true,
            )
            AppButton(
                label = "Chụp ảnh",
                onClick = {
                    onDismiss()
                    onTakeCameraPhoto()
                },
                kind = ButtonKind.Ghost,
                icon = Ic.CAMERA,
                compact = true,
            )
            AppButton(
                label = "Tệp",
                onClick = {
                    onDismiss()
                    onPickFiles()
                },
                kind = ButtonKind.Ghost,
                icon = Ic.FILE_PLUS,
                compact = true,
            )

            Spacer(Modifier.weight(1f))

            AppIconButton(
                icon = Ic.CLOSE,
                onClick = onDismiss,
                size = 40.dp,
                iconSize = 16.dp,
                contentDescription = "Đóng menu đính kèm",
            )
        }
    }
}

// ───────────────────────────── Dải ảnh gần nhất (chọn nhanh khi mở menu đính kèm) ─────────────────────────────

private const val RECENT_IMAGES_LIMIT = 40

data class RecentImage(val id: Long, val uri: Uri)

private fun recentImagesPermission(): String =
    if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES
    else Manifest.permission.READ_EXTERNAL_STORAGE

private fun hasRecentImagesAccess(context: Context): Boolean {
    if (context.checkSelfPermission(recentImagesPermission()) == PackageManager.PERMISSION_GRANTED) return true
    // Android 14+: người dùng có thể chỉ cho xem một số ảnh đã chọn.
    return Build.VERSION.SDK_INT >= 34 &&
        context.checkSelfPermission(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) ==
        PackageManager.PERMISSION_GRANTED
}

/** Ảnh mới nhất trong MediaStore (gồm cả ảnh chụp màn hình), mới nhất đứng đầu. */
fun queryRecentImages(context: Context, limit: Int = RECENT_IMAGES_LIMIT): List<RecentImage> {
    val out = ArrayList<RecentImage>(limit)
    val collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    try {
        context.contentResolver.query(
            collection,
            arrayOf(MediaStore.Images.Media._ID),
            null,
            null,
            "${MediaStore.Images.Media.DATE_ADDED} DESC",
        )?.use { cursor ->
            val idIdx = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
            while (cursor.moveToNext() && out.size < limit) {
                val id = cursor.getLong(idIdx)
                out.add(RecentImage(id, ContentUris.withAppendedId(collection, id)))
            }
        }
    } catch (_: Exception) {
        // Không có quyền hoặc MediaStore lỗi: trả về danh sách rỗng.
    }
    return out
}

private fun loadRecentImageThumbnail(context: Context, image: RecentImage, sidePx: Int): ImageBitmap? {
    val cacheKey = "recent-image-${image.id}"
    AttachmentThumbnailCache.get(cacheKey)?.let { return it }
    val bitmap: Bitmap? = try {
        if (Build.VERSION.SDK_INT >= 29) {
            context.contentResolver.loadThumbnail(image.uri, Size(sidePx, sidePx), null)
        } else {
            context.contentResolver.openInputStream(image.uri)?.use { input ->
                BitmapFactory.decodeStream(input, null, BitmapFactory.Options().apply { inSampleSize = 8 })
            }
        }
    } catch (_: Exception) {
        null
    }
    val result = bitmap?.asImageBitmap() ?: return null
    AttachmentThumbnailCache.put(cacheKey, result)
    return result
}

@Composable
fun RecentImagesStrip(
    onPick: (Uri) -> Unit,
    modifier: Modifier = Modifier,
    /** Có thì chạm lần hai vào ảnh đã chọn sẽ bỏ chọn (gỡ khỏi danh sách đính kèm). */
    onUnpick: ((Uri) -> Unit)? = null,
) {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(hasRecentImagesAccess(context)) }
    var images by remember { mutableStateOf<List<RecentImage>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    val picked = remember { mutableStateListOf<Long>() }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        granted = hasRecentImagesAccess(context)
    }

    LaunchedEffect(granted) {
        if (granted) {
            images = withContext(Dispatchers.IO) { queryRecentImages(context) }
            loaded = true
        }
    }

    if (!granted) {
        Row(
            modifier = modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 8.dp, top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Cho phép xem ảnh để chọn nhanh ảnh gần đây",
                color = TextMuted,
                fontSize = TextSize.caption,
                modifier = Modifier.weight(1f),
            )
            AppButton(
                label = "Cho phép",
                onClick = {
                    val wanted = if (Build.VERSION.SDK_INT >= 34) {
                        arrayOf(
                            Manifest.permission.READ_MEDIA_IMAGES,
                            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
                        )
                    } else {
                        arrayOf(recentImagesPermission())
                    }
                    permissionLauncher.launch(wanted)
                },
                compact = true,
            )
        }
        return
    }

    if (loaded && images.isEmpty()) {
        Text(
            text = "Chưa có ảnh nào trong máy",
            color = TextMuted,
            fontSize = TextSize.caption,
            modifier = modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp),
        )
        return
    }

    val thumbSide = 76.dp
    val thumbPx = with(LocalDensity.current) { thumbSide.roundToPx() }
    LazyRow(
        modifier = modifier.fillMaxWidth().padding(top = 8.dp),
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(images, key = { it.id }) { image ->
            var thumb by remember(image.id) { mutableStateOf<ImageBitmap?>(null) }
            LaunchedEffect(image.id) {
                thumb = withContext(Dispatchers.IO) { loadRecentImageThumbnail(context, image, thumbPx) }
            }
            val isPicked = image.id in picked
            Box(
                modifier = Modifier
                    .size(thumbSide)
                    .clip(RoundedCornerShape(Radius.md))
                    .background(ElevatedSurface)
                    .clickable(
                        enabled = !isPicked || onUnpick != null,
                        onClickLabel = if (isPicked) "Bỏ chọn ảnh" else "Chọn ảnh",
                    ) {
                        if (isPicked) {
                            picked.remove(image.id)
                            onUnpick?.invoke(image.uri)
                        } else {
                            picked.add(image.id)
                            onPick(image.uri)
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                val bmp = thumb
                if (bmp != null) {
                    // Ảnh đã chọn thì làm mờ, kèm dấu tích ở góc
                    Image(
                        bitmap = bmp,
                        contentDescription = if (isPicked) "Ảnh gần đây, đã chọn" else "Ảnh gần đây",
                        contentScale = ContentScale.Crop,
                        alpha = if (isPicked) 0.45f else 1f,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                if (isPicked) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(4.dp)
                            .size(18.dp)
                            .clip(CircleShape)
                            .background(ClaudeAmber),
                        contentAlignment = Alignment.Center,
                    ) {
                        LineIcon(Ic.CHECK, OnAccent, size = 11.dp, stroke = 2.2.dp)
                    }
                }
            }
        }
    }
}

// ───────────────────────────── Hiển thị Thumbnail trong tin nhắn đã gửi ─────────────────────────────

@Composable
fun SentMessageAttachmentsRow(
    attachments: List<MessageAttachment>,
    daemonUrl: String,
    daemonToken: String,
    sessionCwd: String,
    modifier: Modifier = Modifier,
    /** Có thì chạm tệp không phải ảnh sẽ mở nó trong màn Tệp (nhận đường dẫn tuyệt đối). */
    onOpenFileInExplorer: ((fullFilePath: String) -> Unit)? = null,
) {
    if (attachments.isEmpty()) return

    var previewItem by remember { mutableStateOf<Pair<MessageAttachment, ImageBitmap>?>(null) }

    Row(
        modifier = modifier
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        attachments.forEach { att ->
            var loadedBitmap by remember(att.path, att.thumbnail) {
                mutableStateOf(att.thumbnail ?: AttachmentThumbnailCache.get(att.path) ?: AttachmentThumbnailCache.get(att.name))
            }

            LaunchedEffect(att.path, daemonUrl, daemonToken, sessionCwd) {
                if (loadedBitmap == null && att.isImage && daemonUrl.isNotBlank()) {
                    val bmp = withContext(Dispatchers.IO) {
                        DaemonApi.fetchAttachmentBitmap(
                            baseUrl = daemonUrl,
                            token = daemonToken,
                            rawPath = att.path,
                            sessionCwd = sessionCwd,
                        )
                    }
                    if (bmp != null) {
                        AttachmentThumbnailCache.put(att.path, bmp)
                        loadedBitmap = bmp
                    }
                }
            }

            val displayName = att.name.ifEmpty { att.path.substringAfterLast('/') }
            if (att.isImage && loadedBitmap != null) {
                // Ảnh: thumbnail trần, tên tệp nằm dưới; nằm trong bong bóng nên không có nền riêng
                val bmp = loadedBitmap!!
                Column(
                    modifier = Modifier
                        .width(116.dp)
                        .clip(RoundedCornerShape(Radius.md))
                        .clickable { previewItem = att to bmp },
                ) {
                    Image(
                        bitmap = bmp,
                        contentDescription = att.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(76.dp)
                            .clip(RoundedCornerShape(Radius.md)),
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = displayName,
                        color = TextMuted,
                        fontSize = TextSize.caption,
                        lineHeight = 16.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else {
                val (ic, _) = fileIconAndTintFor(att.name.ifEmpty { att.path }, "file")
                val openFile = onOpenFileInExplorer
                Row(
                    modifier = Modifier
                        .height(40.dp)
                        .clip(RoundedCornerShape(Radius.md))
                        .let {
                            if (openFile != null) {
                                it.clickable(onClickLabel = "Mở trong Tệp") {
                                    openFile(resolveAttachmentFullPath(att.path, sessionCwd))
                                }
                            } else {
                                it
                            }
                        }
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LineIcon(ic, TextSecondary, size = 16.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = displayName,
                        color = TextPrimary,
                        fontSize = TextSize.body,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 180.dp),
                    )
                }
            }
        }
    }

    if (previewItem != null) {
        val (att, bmp) = previewItem!!
        AttachmentImagePreviewDialog(
            title = att.name.ifEmpty { att.path.substringAfterLast('/') },
            subtitle = att.path,
            bitmap = bmp,
            onDismiss = { previewItem = null },
            // Bitmap trong bong bóng có thể chỉ là thumbnail ~512px: tải bản gốc khi mở xem
            loadFullImage = if (daemonUrl.isNotBlank() && maxOf(bmp.width, bmp.height) < PREVIEW_MAX_SIDE) {
                {
                    withContext(Dispatchers.IO) {
                        DaemonApi.fetchAttachmentBitmap(
                            baseUrl = daemonUrl,
                            token = daemonToken,
                            rawPath = att.path,
                            sessionCwd = sessionCwd,
                        )
                    }
                }
            } else {
                null
            },
        )
    }
}

private fun resolveAttachmentFullPath(rawPath: String, sessionCwd: String): String {
    val clean = rawPath.trim().removePrefix("@")
    val base = sessionCwd.trim().trimEnd('/').ifEmpty { "/home/thanh" }
    return if (clean.startsWith("/")) clean else "$base/${clean.trimStart('/')}"
}

@Composable
fun AttachmentImagePreviewDialog(
    title: String,
    subtitle: String,
    bitmap: ImageBitmap,
    onDismiss: () -> Unit,
    /** Tải ảnh nét hơn (bản gốc theo cỡ màn hình); trong lúc chờ vẫn hiện [bitmap]. */
    loadFullImage: (suspend () -> ImageBitmap?)? = null,
) {
    var fullBitmap by remember(title, bitmap) { mutableStateOf<ImageBitmap?>(null) }
    var loadingFull by remember(title, bitmap) { mutableStateOf(loadFullImage != null) }
    LaunchedEffect(title, bitmap) {
        if (loadFullImage != null) {
            fullBitmap = runCatching { loadFullImage() }.getOrNull()
            loadingFull = false
        }
    }
    val shown = fullBitmap ?: bitmap

    AppDialog(
        title = title,
        onDismiss = onDismiss,
        maxWidth = 760.dp,
        actions = {
            AppButton(label = "Đóng", onClick = onDismiss, kind = ButtonKind.Ghost)
        },
    ) {
        // Dòng phụ là đường dẫn hoặc loại tệp · dung lượng
        if (subtitle.isNotEmpty() || loadingFull) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = subtitle,
                    color = TextMuted,
                    fontSize = TextSize.caption,
                    fontFamily = MonoFont,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (loadingFull) {
                    Spacer(Modifier.width(8.dp))
                    SpinningRing(size = 12.dp, stroke = 1.5.dp)
                }
            }
            Spacer(Modifier.height(12.dp))
        }
        Image(
            bitmap = shown,
            contentDescription = title,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .clip(RoundedCornerShape(Radius.md)),
        )
    }
}
