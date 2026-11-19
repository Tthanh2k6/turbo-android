package vn.trungthanh.turboandroid

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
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

    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        attachments.forEach { item ->
            val borderColor = when {
                item.error != null -> DangerRed.copy(alpha = 0.6f)
                item.uploadedPath != null -> StatusGreen.copy(alpha = 0.45f)
                else -> ClaudeAmber.copy(alpha = 0.45f)
            }

            Row(
                modifier = Modifier
                    .height(44.dp)
                    .surfaceCard(
                        radius = 11.dp,
                        bg = CardSurface,
                        borderColor = borderColor,
                    )
                    .clickable {
                        if (item.error != null) {
                            onRetryUpload(item)
                        } else if (item.thumbnail != null) {
                            previewTarget = item
                        }
                    }
                    .padding(start = 6.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (item.thumbnail != null) {
                    Image(
                        bitmap = item.thumbnail,
                        contentDescription = item.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(7.dp))
                            .border(1.dp, Hairline, RoundedCornerShape(7.dp)),
                    )
                } else {
                    val (ic, tint) = fileIconAndTintFor(item.name, "file")
                    IconTile(ic, tint, boxSize = 32.dp, radius = 7.dp, iconSize = 16.dp)
                }

                Spacer(Modifier.width(8.dp))

                Column(modifier = Modifier.widthIn(max = 156.dp)) {
                    Text(
                        text = item.name,
                        color = TextPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        when {
                            item.uploading -> {
                                SpinningRing(color = ClaudeAmber, size = 10.dp, stroke = 1.5.dp)
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = "Đang tải lên…",
                                    color = ClaudeAmber,
                                    fontSize = 10.sp,
                                )
                            }
                            item.error != null -> {
                                Text(
                                    text = "Lỗi · chạm thử lại",
                                    color = DangerRed,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                            item.uploadedPath != null -> {
                                StatusDot(StatusGreen, size = 5.dp)
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = formatByteSize(item.size),
                                    color = TextMuted,
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                )
                            }
                            else -> {
                                Text(
                                    text = formatByteSize(item.size),
                                    color = TextMuted,
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.width(8.dp))

                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(ElevatedSurface)
                        .clickable { onRemove(item) },
                    contentAlignment = Alignment.Center,
                ) {
                    LineIcon(Ic.CLOSE, TextSecondary, size = 11.dp, stroke = 2.dp)
                }
            }
        }
    }

    if (previewTarget?.thumbnail != null) {
        val target = previewTarget!!
        AttachmentImagePreviewDialog(
            title = target.name,
            subtitle = "${target.mime} · ${formatByteSize(target.size)}",
            bitmap = target.thumbnail!!,
            onDismiss = { previewTarget = null },
        )
    }
}

// ───────────────────────────── Menu chọn nguồn đính kèm (Kẹp giấy + Camera) ─────────────────────────────

@Composable
fun AttachmentPickerMenuBar(
    onPickImages: () -> Unit,
    onPickFiles: () -> Unit,
    onTakeCameraPhoto: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(ElevatedSurface)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = "Đính kèm:",
            color = TextMuted,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
        )

        AttachmentMenuChip(
            icon = Ic.IMAGE,
            label = "Ảnh / Thư viện",
            tint = ClaudeAmber,
            onClick = {
                onDismiss()
                onPickImages()
            },
        )

        AttachmentMenuChip(
            icon = Ic.CAMERA,
            label = "Chụp ảnh",
            tint = StatusGreen,
            onClick = {
                onDismiss()
                onTakeCameraPhoto()
            },
        )

        AttachmentMenuChip(
            icon = Ic.FILE_PLUS,
            label = "Tệp bất kỳ",
            tint = GeminiBlue,
            onClick = {
                onDismiss()
                onPickFiles()
            },
        )

        Spacer(Modifier.weight(1f))

        Box(
            modifier = Modifier
                .size(26.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(CardSurface)
                .clickable(onClick = onDismiss),
            contentAlignment = Alignment.Center,
        ) {
            LineIcon(Ic.CLOSE, TextSecondary, size = 12.dp)
        }
    }
}

@Composable
private fun AttachmentMenuChip(
    icon: String,
    label: String,
    tint: Color,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .height(32.dp)
            .surfaceCard(
                radius = 9.dp,
                bg = CardSurface,
                borderColor = tint.copy(alpha = 0.45f),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LineIcon(icon, tint, size = 14.dp)
        Spacer(Modifier.width(6.dp))
        Text(
            text = label,
            color = TextPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
        )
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
) {
    if (attachments.isEmpty()) return

    var previewItem by remember { mutableStateOf<Pair<MessageAttachment, ImageBitmap>?>(null) }

    Row(
        modifier = modifier
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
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

            if (att.isImage && loadedBitmap != null) {
                val bmp = loadedBitmap!!
                Column(
                    modifier = Modifier
                        .width(116.dp)
                        .surfaceCard(
                            radius = 10.dp,
                            bg = CodeSurface,
                            borderColor = ClaudeAmber.copy(alpha = 0.45f),
                        )
                        .clickable { previewItem = att to bmp }
                        .padding(5.dp),
                ) {
                    Image(
                        bitmap = bmp,
                        contentDescription = att.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(74.dp)
                            .clip(RoundedCornerShape(7.dp)),
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = att.name.ifEmpty { att.path.substringAfterLast('/') },
                        color = TextSecondary,
                        fontSize = 10.5.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else {
                val (ic, tint) = fileIconAndTintFor(att.name.ifEmpty { att.path }, "file")
                Row(
                    modifier = Modifier
                        .height(36.dp)
                        .surfaceCard(
                            radius = 9.dp,
                            bg = CodeSurface,
                            borderColor = Hairline,
                        )
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LineIcon(ic, tint, size = 14.dp)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = att.name.ifEmpty { att.path.substringAfterLast('/') },
                        color = TextPrimary,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Medium,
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
        )
    }
}

@Composable
fun AttachmentImagePreviewDialog(
    title: String,
    subtitle: String,
    bitmap: ImageBitmap,
    onDismiss: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.92f))
                .padding(20.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconTile(Ic.IMAGE, ClaudeAmber, boxSize = 36.dp, radius = 10.dp, iconSize = 18.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = title,
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (subtitle.isNotEmpty()) {
                        Text(
                            text = subtitle,
                            color = Color(0xFF9CA3AF),
                            fontSize = 11.5.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .surfaceCard(radius = 10.dp, bg = CardSurface)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    LineIcon(Ic.CLOSE, TextPrimary, size = 17.dp)
                }
            }

            Spacer(Modifier.height(14.dp))

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .surfaceCard(radius = 16.dp, bg = CodeSurface)
                    .padding(12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    bitmap = bitmap,
                    contentDescription = title,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}
