package vn.trungthanh.turboandroid

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

// ───────────────────────────── Mô hình khối Markdown (Streaming-safe) ─────────────────────────────

sealed class MdBlock {
    data class Heading(val level: Int, val text: String) : MdBlock()
    data class Paragraph(val text: String) : MdBlock()
    data class CodeBlock(
        val language: String,
        val code: String,
        val isClosed: Boolean = true,
    ) : MdBlock()
    data class BlockQuote(val text: String) : MdBlock()
    data class ListGroup(val items: List<MdListItem>) : MdBlock()
    data class Table(
        val headers: List<String>,
        val alignments: List<TextAlign>,
        val rows: List<List<String>>,
    ) : MdBlock()
    data object HorizontalRule : MdBlock()
}

data class MdListItem(
    val ordered: Boolean,
    val markerLabel: String,
    val indentLevel: Int,
    val text: String,
    val taskChecked: Boolean? = null,
)

private val HeadingRegex = Regex("""^(#{1,6})\s+(.+)$""")
private val HrRegex = Regex("""^(?:---+|___+|\*\*\*+)\s*$""")
private val BulletItemRegex = Regex("""^(\s*)([-*+])\s+(.*)$""")
private val OrderedItemRegex = Regex("""^(\s*)(\d+)[.)]\s+(.*)$""")
private val TaskPrefixRegex = Regex("""^\[([ xX])]\s+(.*)$""")
private val TableSeparatorCellRegex = Regex("""^:?-{2,}:?$""")

fun parseMarkdownBlocks(raw: String): List<MdBlock> {
    if (raw.isEmpty()) return emptyList()
    val lines = raw.replace("\r\n", "\n").lines()
    val blocks = ArrayList<MdBlock>()

    var i = 0
    while (i < lines.size) {
        val line = lines[i]
        val trimmedStart = line.trimStart()
        val trimmed = trimmedStart.trimEnd()

        // 1. Dòng trống
        if (trimmed.isEmpty()) {
            i++
            continue
        }

        // 2. Fenced code block (``` hoặc ~~~), hỗ trợ cả khối chưa đóng khi đang stream
        if (trimmedStart.startsWith("```") || trimmedStart.startsWith("~~~")) {
            val fenceMarker = if (trimmedStart.startsWith("```")) "```" else "~~~"
            val lang = trimmedStart.removePrefix(fenceMarker).trim()
            val codeBuf = StringBuilder()
            i++
            var closed = false
            while (i < lines.size) {
                val cl = lines[i]
                if (cl.trimStart().startsWith(fenceMarker)) {
                    closed = true
                    i++
                    break
                }
                if (codeBuf.isNotEmpty()) codeBuf.append('\n')
                codeBuf.append(cl)
                i++
            }
            blocks.add(
                MdBlock.CodeBlock(
                    language = lang,
                    code = codeBuf.toString(),
                    isClosed = closed,
                ),
            )
            continue
        }

        // 3. Heading (# .. ######)
        val headingMatch = HeadingRegex.find(trimmed)
        if (headingMatch != null) {
            val level = headingMatch.groupValues[1].length.coerceIn(1, 6)
            val text = headingMatch.groupValues[2].trimEnd('#', ' ')
            blocks.add(MdBlock.Heading(level = level, text = text))
            i++
            continue
        }

        // 4. Horizontal Rule (---, ***, ___)
        if (HrRegex.matches(trimmed)) {
            blocks.add(MdBlock.HorizontalRule)
            i++
            continue
        }

        // 5. Table (dòng hiện tại chứa '|' và dòng kế tiếp là dòng phân cách | --- | --- |)
        if (isPipeTableRow(trimmed) && i + 1 < lines.size && isPipeTableSeparator(lines[i + 1].trim())) {
            val headers = splitPipeTableCells(trimmed)
            val sepCells = splitPipeTableCells(lines[i + 1].trim())
            val alignments = headers.indices.map { colIdx ->
                val spec = sepCells.getOrNull(colIdx)?.trim().orEmpty()
                when {
                    spec.startsWith(":") && spec.endsWith(":") -> TextAlign.Center
                    spec.endsWith(":") -> TextAlign.End
                    else -> TextAlign.Start
                }
            }
            i += 2
            val tableRows = ArrayList<List<String>>()
            while (i < lines.size) {
                val rowTrimmed = lines[i].trim()
                if (rowTrimmed.isEmpty() || !isPipeTableRow(rowTrimmed)) break
                val cells = splitPipeTableCells(rowTrimmed)
                val normalized = List(headers.size) { colIdx -> cells.getOrNull(colIdx).orEmpty() }
                tableRows.add(normalized)
                i++
            }
            blocks.add(
                MdBlock.Table(
                    headers = headers,
                    alignments = alignments,
                    rows = tableRows,
                ),
            )
            continue
        }

        // 6. Blockquote (> ...)
        if (trimmedStart.startsWith(">")) {
            val quoteLines = ArrayList<String>()
            while (i < lines.size) {
                val ql = lines[i].trimStart()
                if (!ql.startsWith(">")) break
                quoteLines.add(ql.removePrefix(">").removePrefix(" "))
                i++
            }
            blocks.add(MdBlock.BlockQuote(quoteLines.joinToString("\n")))
            continue
        }

        // 7. Danh sách Bullet hoặc Numbered
        val bulletMatch = BulletItemRegex.find(line)
        val orderedMatch = if (bulletMatch == null) OrderedItemRegex.find(line) else null
        if (bulletMatch != null || orderedMatch != null) {
            val items = ArrayList<MdListItem>()
            while (i < lines.size) {
                val cur = lines[i]
                val bMatch = BulletItemRegex.find(cur)
                val oMatch = if (bMatch == null) OrderedItemRegex.find(cur) else null
                if (bMatch != null) {
                    val indent = (bMatch.groupValues[1].length / 2).coerceIn(0, 4)
                    val rawBody = bMatch.groupValues[3]
                    val taskMatch = TaskPrefixRegex.find(rawBody)
                    val (checked, cleanBody) = if (taskMatch != null) {
                        (taskMatch.groupValues[1].equals("x", ignoreCase = true)) to taskMatch.groupValues[2]
                    } else {
                        null to rawBody
                    }
                    items.add(
                        MdListItem(
                            ordered = false,
                            markerLabel = "•",
                            indentLevel = indent,
                            text = cleanBody,
                            taskChecked = checked,
                        ),
                    )
                    i++
                } else if (oMatch != null) {
                    val indent = (oMatch.groupValues[1].length / 2).coerceIn(0, 4)
                    val num = oMatch.groupValues[2]
                    val rawBody = oMatch.groupValues[3]
                    items.add(
                        MdListItem(
                            ordered = true,
                            markerLabel = "$num.",
                            indentLevel = indent,
                            text = rawBody,
                            taskChecked = null,
                        ),
                    )
                    i++
                } else if (cur.startsWith("  ") && items.isNotEmpty() && cur.trim().isNotEmpty() &&
                    !cur.trimStart().startsWith("```") && !cur.trimStart().startsWith(">")
                ) {
                    // Dòng nối tiếp thụt lề của mục danh sách liền trước
                    val last = items.removeAt(items.lastIndex)
                    items.add(last.copy(text = "${last.text}\n${cur.trim()}"))
                    i++
                } else {
                    break
                }
            }
            blocks.add(MdBlock.ListGroup(items))
            continue
        }

        // 8. Đoạn văn bản thường (gom các dòng liên tiếp không phải block đặc biệt)
        val paraBuf = StringBuilder(line)
        i++
        while (i < lines.size) {
            val nextLine = lines[i]
            val nextTrimStart = nextLine.trimStart()
            val nextTrim = nextTrimStart.trimEnd()
            if (nextTrim.isEmpty() ||
                nextTrimStart.startsWith("```") ||
                nextTrimStart.startsWith("~~~") ||
                nextTrimStart.startsWith(">") ||
                HeadingRegex.matches(nextTrim) ||
                HrRegex.matches(nextTrim) ||
                BulletItemRegex.matches(nextLine) ||
                OrderedItemRegex.matches(nextLine) ||
                (isPipeTableRow(nextTrim) && i + 1 < lines.size && isPipeTableSeparator(lines[i + 1].trim()))
            ) {
                break
            }
            paraBuf.append('\n').append(nextLine)
            i++
        }
        blocks.add(MdBlock.Paragraph(paraBuf.toString()))
    }

    return blocks
}

private fun isPipeTableRow(trimmed: String): Boolean {
    if (!trimmed.contains('|')) return false
    val inner = trimmed.trim('|').trim()
    return inner.isNotEmpty()
}

private fun isPipeTableSeparator(trimmed: String): Boolean {
    if (!trimmed.contains('|') || !trimmed.contains('-')) return false
    val cells = splitPipeTableCells(trimmed)
    return cells.isNotEmpty() && cells.all { TableSeparatorCellRegex.matches(it.trim()) }
}

private fun splitPipeTableCells(trimmed: String): List<String> {
    val clean = trimmed.removePrefix("|").removeSuffix("|")
    return clean.split('|').map { it.trim() }
}

// ───────────────────────────── Inline Markdown Parser ─────────────────────────────

internal const val URL_ANNOTATION_TAG = "URL"

/** Tiền tố đánh dấu chú thích là tham chiếu tệp (từ `inline code`), không phải URL. */
private const val FILE_REF_PREFIX = "file-ref:"

private val FileLikeExtensions = setOf(
    "md", "markdown", "txt", "log", "json", "jsonl", "yaml", "yml", "toml", "ini", "conf", "env",
    "kt", "kts", "java", "gradle", "xml", "js", "mjs", "cjs", "ts", "tsx", "jsx", "py", "sh", "bash", "zsh",
    "rs", "go", "c", "h", "cpp", "hpp", "cs", "rb", "php", "swift", "lua", "sql", "html", "htm", "css", "scss",
    "png", "jpg", "jpeg", "gif", "webp", "bmp", "svg", "ico", "heic",
    "pdf", "docx", "doc", "xlsx", "xls", "csv", "tsv", "pptx", "ppt", "zip", "apk", "mp4", "mp3", "wav",
)

private val UrlLikeHosts = Regex("""^(www\.)?[a-z0-9-]+(\.[a-z0-9-]+)*\.(com|net|org|io|dev|vn|ai|app|co|me|info|edu|gov|so|sh|gg|tv|xyz)(/|$)""", RegexOption.IGNORE_CASE)

/** Bỏ hậu tố vị trí dòng: `a.kt:12`, `a.kt:12:5`, `a.md#L12`. */
private fun stripLineSuffix(raw: String): String =
    raw.replace(Regex("""#L\d+(-L?\d+)?$"""), "").replace(Regex(""":\d+(:\d+)?$"""), "")

/**
 * Chuỗi có giống đường dẫn tệp cục bộ không. Đủ chặt để không biến tên hàm hay lệnh trong
 * `inline code` thành liên kết: phải không có khoảng trắng và hoặc bắt đầu như một đường dẫn,
 * hoặc kết thúc bằng một đuôi tệp quen thuộc.
 */
internal fun looksLikeFilePath(raw: String): Boolean {
    val s = raw.trim()
    if (s.isEmpty() || s.length > 400 || s.any { it.isWhitespace() }) return false
    if (s.contains("://") || s.startsWith("mailto:", ignoreCase = true)) {
        return s.startsWith("file://", ignoreCase = true) && s.length > "file://".length + 1
    }
    if (UrlLikeHosts.containsMatchIn(s)) return false
    val path = stripLineSuffix(s)
    if (path.startsWith("/") || path.startsWith("~/") || path.startsWith("./") || path.startsWith("../")) {
        return path.length > 1 && !path.contains("*")
    }
    val ext = path.substringAfterLast('/').substringAfterLast('.', "").lowercase()
    return ext in FileLikeExtensions && !path.contains("*") && !path.contains("(")
}

/** Đường dẫn tệp sạch (bỏ `file://`, bỏ số dòng) từ một liên kết hoặc tham chiếu tệp. */
internal fun cleanFileRef(raw: String): String {
    var s = raw.trim().removePrefix(FILE_REF_PREFIX)
    if (s.startsWith("file://", ignoreCase = true)) s = s.substring(7)
    return stripLineSuffix(Uri.decode(s))
}

/**
 * Chuyển markdown nội dòng thành [AnnotatedString]. Liên kết và tham chiếu tệp được đánh dấu bằng
 * string annotation [URL_ANNOTATION_TAG]; `MarkdownInlineText` đổi chúng thành `LinkAnnotation`
 * để chạm mở được mà không chặn nhấn giữ chọn chữ.
 *
 * [fileRefsAsLinks] = false khi không có nơi mở tệp: đường dẫn hiện như mã thường, không giả làm liên kết.
 */
fun parseInlineMarkdownToAnnotated(
    text: String,
    isDark: Boolean = AppThemeState.palette.isDark,
    linkColor: Color = ClaudeAmber,
    codeBg: Color = ElevatedSurface,
    codeFg: Color = TextPrimary,
    fileRefsAsLinks: Boolean = true,
): AnnotatedString {
    if (text.isEmpty()) return AnnotatedString("")
    return buildAnnotatedString {
        var i = 0
        val n = text.length
        while (i < n) {
            val ch = text[i]

            // 1. Inline code `...`
            if (ch == '`') {
                val close = text.indexOf('`', i + 1)
                if (close > i) {
                    val code = text.substring(i + 1, close)
                    val isPath = fileRefsAsLinks && looksLikeFilePath(code)
                    if (isPath) {
                        pushStringAnnotation(tag = URL_ANNOTATION_TAG, annotation = FILE_REF_PREFIX + code)
                    }
                    pushStyle(
                        SpanStyle(
                            color = if (isPath) linkColor else codeFg,
                            background = codeBg,
                            fontFamily = MonoFont,
                            fontWeight = FontWeight.Medium,
                            // Tham chiếu tệp mở được: gạch chân như liên kết.
                            textDecoration = if (isPath) TextDecoration.Underline else null,
                        ),
                    )
                    append(code)
                    pop()
                    if (isPath) pop()
                    i = close + 1
                    continue
                }
            }

            // 2. Link [label](url)
            if (ch == '[') {
                val closeBracket = text.indexOf(']', i + 1)
                if (closeBracket > i && closeBracket + 1 < n && text[closeBracket + 1] == '(') {
                    val closeParen = text.indexOf(')', closeBracket + 2)
                    if (closeParen > closeBracket + 1) {
                        val label = text.substring(i + 1, closeBracket)
                        val url = text.substring(closeBracket + 2, closeParen).trim()
                        if (url.isNotEmpty() && !fileRefsAsLinks && looksLikeFilePath(url)) {
                            // Liên kết tới tệp nhưng không có nơi mở: chỉ giữ nhãn.
                            append(parseInlineMarkdownToAnnotated(label.ifEmpty { url }, isDark, linkColor, codeBg, codeFg, false))
                            i = closeParen + 1
                            continue
                        }
                        if (url.isNotEmpty()) {
                            pushStringAnnotation(tag = URL_ANNOTATION_TAG, annotation = url)
                            pushStyle(
                                SpanStyle(
                                    color = linkColor,
                                    textDecoration = TextDecoration.Underline,
                                    fontWeight = FontWeight.Medium,
                                ),
                            )
                            append(label.ifEmpty { url })
                            pop()
                            pop()
                            i = closeParen + 1
                            continue
                        }
                    }
                }
            }

            // 3. Bare URL https://... hoặc http://...
            if ((ch == 'h' || ch == 'H') &&
                (text.startsWith("https://", i, ignoreCase = true) || text.startsWith("http://", i, ignoreCase = true))
            ) {
                var end = i
                while (end < n && !text[end].isWhitespace() && text[end] !in charArrayOf(')', ']', '>', '"', '\'')) {
                    end++
                }
                while (end > i && text[end - 1] in charArrayOf('.', ',', ';', ':')) {
                    end--
                }
                if (end > i + 8) {
                    val url = text.substring(i, end)
                    pushStringAnnotation(tag = URL_ANNOTATION_TAG, annotation = url)
                    pushStyle(
                        SpanStyle(
                            color = linkColor,
                            textDecoration = TextDecoration.Underline,
                        ),
                    )
                    append(url)
                    pop()
                    pop()
                    i = end
                    continue
                }
            }

            // 4. Bold + Italic ***text***
            if (i + 2 < n && ch == '*' && text[i + 1] == '*' && text[i + 2] == '*') {
                val close = text.indexOf("***", i + 3)
                if (close > i + 2) {
                    pushStyle(SpanStyle(fontWeight = FontWeight.SemiBold, fontStyle = FontStyle.Italic))
                    append(parseInlineMarkdownToAnnotated(text.substring(i + 3, close), isDark, linkColor, codeBg, codeFg, fileRefsAsLinks))
                    pop()
                    i = close + 3
                    continue
                }
            }

            // 5. Bold **text** hoặc __text__
            if (i + 1 < n && ((ch == '*' && text[i + 1] == '*') || (ch == '_' && text[i + 1] == '_'))) {
                val delim = if (ch == '*') "**" else "__"
                val close = text.indexOf(delim, i + 2)
                if (close > i + 1) {
                    pushStyle(SpanStyle(fontWeight = FontWeight.SemiBold))
                    append(parseInlineMarkdownToAnnotated(text.substring(i + 2, close), isDark, linkColor, codeBg, codeFg, fileRefsAsLinks))
                    pop()
                    i = close + 2
                    continue
                }
            }

            // 6. Strikethrough ~~text~~
            if (i + 1 < n && ch == '~' && text[i + 1] == '~') {
                val close = text.indexOf("~~", i + 2)
                if (close > i + 1) {
                    pushStyle(SpanStyle(textDecoration = TextDecoration.LineThrough, color = TextMuted))
                    append(text.substring(i + 2, close))
                    pop()
                    i = close + 2
                    continue
                }
            }

            // 7. Italic *text* hoặc _text_ (không cắt giữa snake_case)
            val prevIsWord = i > 0 && text[i - 1].isLetterOrDigit()
            if ((ch == '*' || (ch == '_' && !prevIsWord)) && i + 1 < n && !text[i + 1].isWhitespace()) {
                val close = findSingleDelimiterClose(text, ch, i + 1)
                if (close > i + 1) {
                    pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
                    append(parseInlineMarkdownToAnnotated(text.substring(i + 1, close), isDark, linkColor, codeBg, codeFg, fileRefsAsLinks))
                    pop()
                    i = close + 1
                    continue
                }
            }

            append(ch)
            i++
        }
    }
}

private fun findSingleDelimiterClose(text: String, delim: Char, startFrom: Int): Int {
    var idx = startFrom
    while (idx < text.length) {
        val found = text.indexOf(delim, idx)
        if (found < 0) return -1
        val nl = text.indexOf('\n', startFrom)
        if (nl in startFrom until found) return -1
        val prevSpace = found > startFrom && text[found - 1].isWhitespace()
        val nextSame = found + 1 < text.length && text[found + 1] == delim
        val nextWordForUnderscore = delim == '_' && found + 1 < text.length && text[found + 1].isLetterOrDigit()
        if (!prevSpace && !nextSame && !nextWordForUnderscore) {
            return found
        }
        idx = found + 1
    }
    return -1
}

// ───────────────────────────── Composable Hiển thị Markdown ─────────────────────────────

/**
 * Hiển thị markdown để đọc. Liên kết và đường dẫn tệp dùng `LinkAnnotation` nên chạm để mở
 * (URL ra trình duyệt, đường dẫn sang tab Tệp qua [onOpenFile]) mà nhấn giữ vẫn chọn chữ được
 * khi đặt trong `SelectionContainer`.
 *
 * [lineHeight] dưới 1,5 lần [fontSize] được nâng lên 1,5 lần (16sp → 24sp) để đoạn dài dễ đọc.
 * [onLongPress] chỉ nên truyền khi không cần chọn chữ: nó chiếm cử chỉ nhấn giữ.
 *
 * [proseMaxWidth]: khi đặt (vd 720dp), chữ thường (đoạn, tiêu đề, danh sách, trích dẫn) giữ trong cột
 * rộng tối đa chừng đó, căn giữa; khối mã có dòng dài và bảng rộng hơn cột được tràn hết bề rộng
 * [modifier] cho (người gọi giới hạn, vd 960dp). Mặc định: mọi khối theo bề rộng của [modifier].
 */
@Composable
fun MarkdownText(
    markdown: String,
    modifier: Modifier = Modifier,
    textColor: Color = TextPrimary,
    fontSize: TextUnit = TextSize.reading,
    lineHeight: TextUnit = 24.sp,
    onLongPress: (() -> Unit)? = null,
    onOpenFile: ((path: String) -> Unit)? = null,
    proseMaxWidth: Dp = Dp.Unspecified,
) {
    val context = LocalContext.current
    val isDark = AppThemeState.palette.isDark
    val blocks = remember(markdown) { parseMarkdownBlocks(markdown) }
    val canOpenFiles = onOpenFile != null
    val columnLimited = proseMaxWidth.isSpecified
    val proseMod = if (columnLimited) Modifier.widthIn(max = proseMaxWidth).fillMaxWidth() else Modifier

    // Thang chữ đọc: thân 16/24, tiêu đề không bao giờ nhỏ hơn thân.
    val bodyLine = if (lineHeight.isSp && fontSize.isSp && lineHeight.value < fontSize.value * 1.5f) {
        (fontSize.value * 1.5f).roundToInt().sp
    } else {
        lineHeight
    }
    val h1Size = if (fontSize.isSp && fontSize.value < TextSize.title.value) TextSize.title else fontSize
    val h1Line = if (h1Size.isSp) (h1Size.value * 1.45f).roundToInt().sp else bodyLine

    fun openUrlInBrowser(rawUrl: String) {
        val clean = rawUrl.trim()
        if (clean.isEmpty()) return
        // Tham chiếu tệp (liên kết tới đường dẫn cục bộ hoặc `đường/dẫn` trong inline code):
        // mở trong tab Tệp thay vì trình duyệt.
        if (clean.startsWith(FILE_REF_PREFIX) || looksLikeFilePath(clean)) {
            if (onOpenFile != null) {
                onOpenFile(cleanFileRef(clean))
            } else {
                Toast.makeText(context, "Không mở được tệp ở đây", Toast.LENGTH_SHORT).show()
            }
            return
        }
        val normalized = if (clean.startsWith("http://", ignoreCase = true) ||
            clean.startsWith("https://", ignoreCase = true) ||
            clean.startsWith("mailto:", ignoreCase = true)
        ) {
            clean
        } else {
            "https://$clean"
        }
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(normalized)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(context, "Không mở được liên kết", Toast.LENGTH_SHORT).show()
        }
    }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = if (columnLimited) Alignment.CenterHorizontally else Alignment.Start,
    ) {
        blocks.forEachIndexed { blockIdx, block ->
            when (block) {
                is MdBlock.Heading -> {
                    val (hSize, hLine) = if (block.level == 1) h1Size to h1Line else fontSize to bodyLine
                    MarkdownInlineText(
                        rawText = block.text,
                        isDark = isDark,
                        color = TextPrimary,
                        fontSize = hSize,
                        lineHeight = hLine,
                        fontWeight = if (block.level <= 2) FontWeight.SemiBold else FontWeight.Medium,
                        onOpenUrl = ::openUrlInBrowser,
                        canOpenFiles = canOpenFiles,
                        onLongPress = onLongPress,
                        modifier = if (blockIdx > 0) proseMod.padding(top = 8.dp) else proseMod,
                    )
                }

                is MdBlock.Paragraph -> {
                    MarkdownInlineText(
                        rawText = block.text,
                        isDark = isDark,
                        color = textColor,
                        fontSize = fontSize,
                        lineHeight = bodyLine,
                        fontWeight = FontWeight.Normal,
                        onOpenUrl = ::openUrlInBrowser,
                        canOpenFiles = canOpenFiles,
                        onLongPress = onLongPress,
                        modifier = proseMod,
                    )
                }

                is MdBlock.CodeBlock -> {
                    // Chỉ khối có dòng dài mới tràn khỏi cột chữ.
                    val wide = columnLimited && remember(block.code) { codeHasLongLines(block.code) }
                    MarkdownCodeBlockCard(
                        language = block.language,
                        code = block.code,
                        isClosed = block.isClosed,
                        isDark = isDark,
                        onLongPress = onLongPress,
                        modifier = if (wide) Modifier else proseMod,
                    )
                }

                is MdBlock.BlockQuote -> {
                    Row(
                        modifier = proseMod
                            .fillMaxWidth()
                            .height(IntrinsicSize.Min),
                    ) {
                        Box(
                            modifier = Modifier
                                .width(2.dp)
                                .fillMaxHeight()
                                .background(Hairline),
                        )
                        Spacer(Modifier.width(12.dp))
                        MarkdownInlineText(
                            rawText = block.text,
                            isDark = isDark,
                            color = TextSecondary,
                            fontSize = fontSize,
                            lineHeight = bodyLine,
                            onOpenUrl = ::openUrlInBrowser,
                            canOpenFiles = canOpenFiles,
                            onLongPress = onLongPress,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                is MdBlock.ListGroup -> {
                    Column(proseMod, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        block.items.forEach { item ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = (item.indentLevel * 16).dp),
                                verticalAlignment = Alignment.Top,
                            ) {
                                if (item.taskChecked != null) {
                                    val checked = item.taskChecked
                                    Box(
                                        modifier = Modifier
                                            .padding(top = ((bodyLine.value - 16f) / 2f).coerceAtLeast(0f).dp)
                                            .size(16.dp)
                                            .clip(RoundedCornerShape(Radius.xs))
                                            .background(CodeSurface)
                                            .border(1.dp, Hairline, RoundedCornerShape(Radius.xs)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        if (checked) {
                                            LineIcon(Ic.CHECK, StatusGreen, size = 11.dp, stroke = 2.2.dp)
                                        }
                                    }
                                    Spacer(Modifier.width(8.dp))
                                } else {
                                    Text(
                                        text = item.markerLabel,
                                        color = TextMuted,
                                        fontSize = fontSize,
                                        lineHeight = bodyLine,
                                        style = AppTextStyle.copy(fontFeatureSettings = "tnum"),
                                        modifier = Modifier.widthIn(min = if (item.ordered) 22.dp else 14.dp),
                                    )
                                    Spacer(Modifier.width(6.dp))
                                }
                                MarkdownInlineText(
                                    rawText = item.text,
                                    isDark = isDark,
                                    color = textColor,
                                    fontSize = fontSize,
                                    lineHeight = bodyLine,
                                    onOpenUrl = ::openUrlInBrowser,
                                    canOpenFiles = canOpenFiles,
                                    onLongPress = onLongPress,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }

                is MdBlock.Table -> {
                    MarkdownTable(
                        table = block,
                        isDark = isDark,
                        textColor = textColor,
                        onOpenUrl = ::openUrlInBrowser,
                        canOpenFiles = canOpenFiles,
                        proseMaxWidth = proseMaxWidth,
                    )
                }

                MdBlock.HorizontalRule -> {
                    HDivider(proseMod.padding(vertical = 4.dp))
                }
            }
        }
    }
}

@Composable
private fun MarkdownInlineText(
    rawText: String,
    isDark: Boolean,
    color: Color,
    fontSize: TextUnit,
    lineHeight: TextUnit,
    fontWeight: FontWeight = FontWeight.Normal,
    fontStyle: FontStyle = FontStyle.Normal,
    textAlign: TextAlign? = null,
    onOpenUrl: (String) -> Unit,
    canOpenFiles: Boolean = true,
    onLongPress: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val linkColor = ClaudeAmber
    val codeBg = ElevatedSurface
    val codeFg = TextPrimary
    // Chuỗi được nhớ theo nội dung; handler có thể đổi giữa các lần recompose nên đọc qua state.
    val currentOnOpenUrl by rememberUpdatedState(onOpenUrl)
    val annotated = remember(rawText, isDark, linkColor, codeBg, codeFg, canOpenFiles) {
        val parsed = parseInlineMarkdownToAnnotated(
            text = rawText,
            isDark = isDark,
            linkColor = linkColor,
            codeBg = codeBg,
            codeFg = codeFg,
            fileRefsAsLinks = canOpenFiles,
        )
        withClickableLinks(parsed) { target -> currentOnOpenUrl(target) }
    }

    // Không gắn pointerInput nào khi không có onLongPress: liên kết do LinkAnnotation xử lý
    // nên nhấn giữ đi thẳng tới SelectionContainer để chọn chữ.
    val gestureModifier = if (onLongPress != null) {
        Modifier.pointerInput(onLongPress) {
            detectTapGestures(onLongPress = { onLongPress() })
        }
    } else {
        Modifier
    }

    Text(
        text = annotated,
        color = color,
        fontSize = fontSize,
        lineHeight = lineHeight,
        fontWeight = fontWeight,
        fontStyle = fontStyle,
        textAlign = textAlign,
        modifier = modifier.then(gestureModifier),
    )
}

/** Gắn `LinkAnnotation.Clickable` lên mỗi vùng có chú thích [URL_ANNOTATION_TAG]. */
private fun withClickableLinks(text: AnnotatedString, onOpen: (String) -> Unit): AnnotatedString {
    val targets = text.getStringAnnotations(URL_ANNOTATION_TAG, 0, text.length)
    if (targets.isEmpty()) return text
    return AnnotatedString.Builder(text).apply {
        targets.forEach { range ->
            addLink(
                LinkAnnotation.Clickable(tag = range.item) { onOpen(range.item) },
                range.start,
                range.end,
            )
        }
    }.toAnnotatedString()
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MarkdownCodeBlockCard(
    language: String,
    code: String,
    isClosed: Boolean = true,
    isDark: Boolean = AppThemeState.palette.isDark,
    onLongPress: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1800L)
            copied = false
        }
    }

    // Khoá theo bộ màu cú pháp: đổi palette cùng độ sáng cũng tô lại.
    val syntax = syntaxColors()
    val highlighted = remember(code, language, isDark, syntax) {
        highlightCodeSyntax(raw = code, extOrLanguage = language, isDark = isDark)
    }

    val langLabel = remember(language) { language.trim() }
    // Dòng mã dài: cho phép xuống dòng thay vì cuộn ngang (cuộn ngang tranh cử chỉ với tay cầm chọn chữ).
    val hasLongLines = remember(code) { codeHasLongLines(code) }
    var wrapLines by rememberSaveable { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .surfaceCard(radius = Radius.md, bg = CodeSurface)
            .let { mod ->
                if (onLongPress != null) {
                    mod.combinedClickable(
                        onClick = {},
                        onLongClick = onLongPress,
                    )
                } else {
                    mod
                }
            },
    ) {
        // Thanh tiêu đề khối mã: tên ngôn ngữ + nút chép, chung nền với phần mã
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (langLabel.isNotEmpty()) {
                Text(
                    text = langLabel,
                    color = TextMuted,
                    fontSize = TextSize.caption,
                    fontFamily = MonoFont,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
            }
            if (!isClosed) {
                if (langLabel.isNotEmpty()) Spacer(Modifier.width(8.dp))
                Text(
                    text = "Đang viết…",
                    color = TextMuted,
                    fontSize = TextSize.caption,
                    maxLines = 1,
                )
            }
            Spacer(Modifier.weight(1f))
            if (hasLongLines) {
                AppButton(
                    label = "Xuống dòng",
                    onClick = { wrapLines = !wrapLines },
                    kind = if (wrapLines) ButtonKind.Tonal else ButtonKind.Ghost,
                    compact = true,
                )
                Spacer(Modifier.width(4.dp))
            }
            AppButton(
                label = if (copied) "Đã chép" else "Chép",
                onClick = {
                    copyTextToClipboard(context, code, label = "code")
                    copied = true
                },
                kind = ButtonKind.Ghost,
                icon = if (copied) Ic.CHECK else Ic.COPY,
                compact = true,
            )
        }

        HDivider()

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .let { if (wrapLines) it else it.horizontalScroll(rememberScrollState()) }
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            Text(
                text = highlighted,
                color = TextPrimary,
                fontSize = TextSize.body,
                lineHeight = 20.sp,
                fontFamily = MonoFont,
                style = AppTextStyle.copy(fontFeatureSettings = "tnum"),
            )
        }
    }
}

/** Khối mã có dòng dài hơn ~72 ký tự: hiện nút "Xuống dòng" và được tràn khỏi cột chữ. */
private fun codeHasLongLines(code: String): Boolean = code.lineSequence().any { it.length > 72 }

@Composable
private fun MarkdownTable(
    table: MdBlock.Table,
    isDark: Boolean,
    textColor: Color,
    onOpenUrl: (String) -> Unit,
    canOpenFiles: Boolean,
    proseMaxWidth: Dp = Dp.Unspecified,
) {
    val colCount = table.headers.size.coerceAtLeast(1)
    val colWidths = remember(table) {
        List(colCount) { colIdx ->
            var maxChars = table.headers.getOrNull(colIdx)?.length ?: 6
            for (r in table.rows) {
                val len = r.getOrNull(colIdx)?.length ?: 0
                if (len > maxChars) maxChars = len
            }
            (maxChars.coerceIn(8, 38) * 8.5f + 24f).dp
        }
    }
    // Bề rộng cố định để đường kẻ ngang chạy hết bảng khi cuộn ngang
    val tableWidth = remember(colWidths) { colWidths.fold(0.dp) { acc, w -> acc + w } }
    // Bảng vừa cột chữ thì ở trong cột; rộng hơn thì tràn ra hết bề rộng cha cho phép.
    val fitsColumn = !proseMaxWidth.isSpecified || tableWidth <= proseMaxWidth

    Box(
        modifier = (if (fitsColumn) Modifier.widthIn(max = proseMaxWidth) else Modifier)
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
    ) {
        Column(Modifier.width(tableWidth)) {
            // Hàng tiêu đề
            Row(
                modifier = Modifier.padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                table.headers.forEachIndexed { idx, header ->
                    val align = table.alignments.getOrElse(idx) { TextAlign.Start }
                    Box(
                        modifier = Modifier
                            .width(colWidths[idx])
                            .padding(end = 16.dp),
                    ) {
                        val headerText = remember(header, isDark, ClaudeAmber, ElevatedSurface, TextPrimary) {
                            parseInlineMarkdownToAnnotated(header, isDark, fileRefsAsLinks = false)
                        }
                        Text(
                            text = headerText,
                            color = TextMuted,
                            fontSize = TextSize.caption,
                            lineHeight = 16.sp,
                            fontWeight = FontWeight.Medium,
                            textAlign = align,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
            HDivider()

            // Các hàng dữ liệu
            table.rows.forEachIndexed { rowIdx, row ->
                if (rowIdx > 0) {
                    HDivider()
                }
                Row(
                    modifier = Modifier.padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    for (colIdx in 0 until colCount) {
                        val cellText = row.getOrNull(colIdx).orEmpty()
                        val align = table.alignments.getOrElse(colIdx) { TextAlign.Start }
                        Box(
                            modifier = Modifier
                                .width(colWidths[colIdx])
                                .padding(end = 16.dp),
                        ) {
                            MarkdownInlineText(
                                rawText = cellText,
                                isDark = isDark,
                                color = textColor,
                                fontSize = TextSize.body,
                                lineHeight = 20.sp,
                                textAlign = align,
                                onOpenUrl = onOpenUrl,
                                canOpenFiles = canOpenFiles,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        }
    }
}

// ───────────────────────────── Hộp thoại thao tác trên tin nhắn ─────────────────────────────

fun copyTextToClipboard(context: Context, text: String, label: String = "message") {
    try {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText(label, text))
    } catch (_: Exception) {
    }
}

@Composable
fun EditAndResendMessageDialog(
    initialText: String,
    onSendEdited: (String) -> Unit,
    onMoveToComposer: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var editedText by rememberSaveable(initialText) { mutableStateOf(initialText) }
    val canSend = editedText.trim().isNotEmpty()

    AppDialog(
        title = "Sửa & gửi lại",
        onDismiss = onDismiss,
        maxWidth = 560.dp,
        // Chạm ra ngoài không được làm mất bản đang sửa; đóng bằng "Huỷ" hoặc nút Back.
        dismissOnOutside = false,
        actions = {
            AppButton(label = "Huỷ", onClick = onDismiss, kind = ButtonKind.Ghost)
            AppButton(
                label = "Đưa xuống ô nhập",
                onClick = {
                    onDismiss()
                    onMoveToComposer(editedText.trim())
                },
                kind = ButtonKind.Ghost,
                enabled = canSend,
            )
            AppButton(
                label = "Gửi lại",
                onClick = {
                    onDismiss()
                    onSendEdited(editedText.trim())
                },
                kind = ButtonKind.Primary,
                enabled = canSend,
            )
        },
    ) {
        AppTextField(
            value = editedText,
            onValueChange = { editedText = it },
            singleLine = false,
            minHeight = 110.dp,
            label = "Nội dung tin nhắn",
            textSize = TextSize.reading,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 300.dp),
        )
    }
}
