package vn.trungthanh.turboandroid

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.delay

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

fun parseInlineMarkdownToAnnotated(
    text: String,
    isDark: Boolean = AppThemeState.palette.isDark,
    linkColor: Color = GeminiBlue,
    codeBg: Color = if (isDark) Color(0xFF1D2128) else Color(0xFFE3E7EF),
    codeFg: Color = if (isDark) Color(0xFF93C5FD) else Color(0xFF1D4ED8),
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
                    pushStyle(
                        SpanStyle(
                            color = codeFg,
                            background = codeBg,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Medium,
                        ),
                    )
                    append(text.substring(i + 1, close))
                    pop()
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
                        if (url.isNotEmpty()) {
                            pushStringAnnotation(tag = URL_ANNOTATION_TAG, annotation = url)
                            pushStyle(
                                SpanStyle(
                                    color = linkColor,
                                    textDecoration = TextDecoration.Underline,
                                    fontWeight = FontWeight.SemiBold,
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
                    pushStyle(SpanStyle(fontWeight = FontWeight.Bold, fontStyle = FontStyle.Italic))
                    append(parseInlineMarkdownToAnnotated(text.substring(i + 3, close), isDark, linkColor, codeBg, codeFg))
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
                    pushStyle(SpanStyle(fontWeight = FontWeight.Bold))
                    append(parseInlineMarkdownToAnnotated(text.substring(i + 2, close), isDark, linkColor, codeBg, codeFg))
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
                    append(parseInlineMarkdownToAnnotated(text.substring(i + 1, close), isDark, linkColor, codeBg, codeFg))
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

@Composable
fun MarkdownText(
    markdown: String,
    modifier: Modifier = Modifier,
    textColor: Color = TextPrimary,
    fontSize: TextUnit = 15.sp,
    lineHeight: TextUnit = 22.sp,
    onLongPress: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val isDark = AppThemeState.palette.isDark
    val blocks = remember(markdown) { parseMarkdownBlocks(markdown) }

    fun openUrlInBrowser(rawUrl: String) {
        val clean = rawUrl.trim()
        if (clean.isEmpty()) return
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
        }
    }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        blocks.forEach { block ->
            when (block) {
                is MdBlock.Heading -> {
                    val (hSize, hLine, hColor) = when (block.level) {
                        1 -> Triple(20.sp, 26.sp, TextPrimary)
                        2 -> Triple(17.5.sp, 24.sp, TextPrimary)
                        3 -> Triple(15.5.sp, 22.sp, ClaudeAmber)
                        else -> Triple(14.5.sp, 20.sp, TextSecondary)
                    }
                    Column {
                        MarkdownInlineText(
                            rawText = block.text,
                            isDark = isDark,
                            color = hColor,
                            fontSize = hSize,
                            lineHeight = hLine,
                            fontWeight = FontWeight.Bold,
                            onOpenUrl = ::openUrlInBrowser,
                            onLongPress = onLongPress,
                        )
                        if (block.level == 1) {
                            Spacer(Modifier.height(4.dp))
                            HDivider()
                        }
                    }
                }

                is MdBlock.Paragraph -> {
                    MarkdownInlineText(
                        rawText = block.text,
                        isDark = isDark,
                        color = textColor,
                        fontSize = fontSize,
                        lineHeight = lineHeight,
                        fontWeight = FontWeight.Normal,
                        onOpenUrl = ::openUrlInBrowser,
                        onLongPress = onLongPress,
                    )
                }

                is MdBlock.CodeBlock -> {
                    MarkdownCodeBlockCard(
                        language = block.language,
                        code = block.code,
                        isClosed = block.isClosed,
                        isDark = isDark,
                        onLongPress = onLongPress,
                    )
                }

                is MdBlock.BlockQuote -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Min)
                            .clip(RoundedCornerShape(9.dp))
                            .background(ElevatedSurface.copy(alpha = 0.65f))
                            .padding(horizontal = 11.dp, vertical = 9.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .width(3.dp)
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(2.dp))
                                .background(ClaudeAmber),
                        )
                        Spacer(Modifier.width(10.dp))
                        MarkdownInlineText(
                            rawText = block.text,
                            isDark = isDark,
                            color = TextSecondary,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                            fontStyle = FontStyle.Italic,
                            onOpenUrl = ::openUrlInBrowser,
                            onLongPress = onLongPress,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                is MdBlock.ListGroup -> {
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        block.items.forEach { item ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = (item.indentLevel * 14).dp),
                                verticalAlignment = Alignment.Top,
                            ) {
                                if (item.taskChecked != null) {
                                    val checked = item.taskChecked
                                    Box(
                                        modifier = Modifier
                                            .padding(top = 3.dp)
                                            .size(16.dp)
                                            .clip(RoundedCornerShape(4.dp))
                                            .background(if (checked) StatusGreen.copy(alpha = 0.18f) else CodeSurface)
                                            .border(
                                                1.dp,
                                                if (checked) StatusGreen else Hairline,
                                                RoundedCornerShape(4.dp),
                                            ),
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
                                        color = ClaudeAmber,
                                        fontSize = fontSize,
                                        lineHeight = lineHeight,
                                        fontFamily = if (item.ordered) FontFamily.Monospace else FontFamily.Default,
                                        fontWeight = FontWeight.Bold,
                                        style = TextStyle(fontFeatureSettings = "tnum"),
                                        modifier = Modifier.widthIn(min = if (item.ordered) 22.dp else 14.dp),
                                    )
                                    Spacer(Modifier.width(6.dp))
                                }
                                MarkdownInlineText(
                                    rawText = item.text,
                                    isDark = isDark,
                                    color = textColor,
                                    fontSize = fontSize,
                                    lineHeight = lineHeight,
                                    onOpenUrl = ::openUrlInBrowser,
                                    onLongPress = onLongPress,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }

                is MdBlock.Table -> {
                    MarkdownTableCard(
                        table = block,
                        isDark = isDark,
                        onOpenUrl = ::openUrlInBrowser,
                    )
                }

                MdBlock.HorizontalRule -> {
                    HDivider(Modifier.padding(vertical = 4.dp))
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
    onOpenUrl: (String) -> Unit,
    onLongPress: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val annotated = remember(rawText, isDark) {
        parseInlineMarkdownToAnnotated(text = rawText, isDark = isDark)
    }
    val hasLinks = remember(annotated) {
        annotated.getStringAnnotations(URL_ANNOTATION_TAG, 0, annotated.length).isNotEmpty()
    }
    var layoutResult by remember { mutableStateOf<TextLayoutResult?>(null) }

    val gestureModifier = if (hasLinks || onLongPress != null) {
        Modifier.pointerInput(annotated, onLongPress) {
            detectTapGestures(
                onLongPress = {
                    onLongPress?.invoke()
                },
                onTap = { pos ->
                    val layout = layoutResult ?: return@detectTapGestures
                    val offset = layout.getOffsetForPosition(pos)
                    val hit = annotated
                        .getStringAnnotations(URL_ANNOTATION_TAG, offset, offset)
                        .firstOrNull()
                    if (hit != null) {
                        onOpenUrl(hit.item)
                    }
                },
            )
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
        onTextLayout = { layoutResult = it },
        modifier = modifier.then(gestureModifier),
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MarkdownCodeBlockCard(
    language: String,
    code: String,
    isClosed: Boolean = true,
    isDark: Boolean = AppThemeState.palette.isDark,
    onLongPress: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1800L)
            copied = false
        }
    }

    val highlighted = remember(code, language, isDark) {
        highlightCodeSyntax(raw = code, extOrLanguage = language, isDark = isDark)
    }

    val langBadge = remember(language) {
        language.trim().uppercase().ifEmpty { "MÃ NGUỒN" }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .surfaceCard(
                radius = 11.dp,
                bg = CodeSurface,
                borderColor = Hairline,
            )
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
        // Thanh tiêu đề khối mã: Nhãn ngôn ngữ + nút Sao chép
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(PanelBg)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StatusDot(
                color = if (isClosed) ClaudeAmber else StatusAmber,
                size = 6.dp,
            )
            Spacer(Modifier.width(7.dp))
            Text(
                text = langBadge,
                color = ClaudeAmber,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.4.sp,
            )
            if (!isClosed) {
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "· đang stream…",
                    color = TextMuted,
                    fontSize = 10.5.sp,
                    fontFamily = FontFamily.Monospace,
                )
            }
            Spacer(Modifier.weight(1f))

            Row(
                modifier = Modifier
                    .height(26.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(if (copied) StatusGreen.copy(alpha = 0.16f) else CardSurface)
                    .border(
                        1.dp,
                        if (copied) StatusGreen.copy(alpha = 0.45f) else Hairline,
                        RoundedCornerShape(6.dp),
                    )
                    .clickable {
                        copyTextToClipboard(context, code, label = "code")
                        copied = true
                    }
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LineIcon(
                    d = if (copied) Ic.CHECK else Ic.COPY,
                    color = if (copied) StatusGreen else TextSecondary,
                    size = 12.dp,
                    stroke = 2.dp,
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    text = if (copied) "Đã chép" else "Sao chép",
                    color = if (copied) StatusGreen else TextSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }

        HDivider()

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            Text(
                text = highlighted,
                color = TextPrimary,
                fontSize = 13.sp,
                lineHeight = 19.sp,
                fontFamily = FontFamily.Monospace,
                style = TextStyle(fontFeatureSettings = "tnum"),
            )
        }
    }
}

@Composable
private fun MarkdownTableCard(
    table: MdBlock.Table,
    isDark: Boolean,
    onOpenUrl: (String) -> Unit,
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

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .surfaceCard(radius = 10.dp, bg = CodeSurface, borderColor = Hairline)
            .horizontalScroll(rememberScrollState()),
    ) {
        Column {
            // Header row
            Row(
                modifier = Modifier
                    .background(ElevatedSurface)
                    .padding(vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                table.headers.forEachIndexed { idx, header ->
                    val align = table.alignments.getOrElse(idx) { TextAlign.Start }
                    Box(
                        modifier = Modifier
                            .width(colWidths[idx])
                            .padding(horizontal = 10.dp),
                    ) {
                        Text(
                            text = parseInlineMarkdownToAnnotated(header, isDark),
                            color = TextPrimary,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = align,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
            HDivider()

            // Body rows
            table.rows.forEachIndexed { rowIdx, row ->
                if (rowIdx > 0) {
                    HDivider()
                }
                Row(
                    modifier = Modifier
                        .background(if (rowIdx % 2 == 0) CodeSurface else CardSurface.copy(alpha = 0.5f))
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    for (colIdx in 0 until colCount) {
                        val cellText = row.getOrNull(colIdx).orEmpty()
                        val align = table.alignments.getOrElse(colIdx) { TextAlign.Start }
                        Box(
                            modifier = Modifier
                                .width(colWidths[colIdx])
                                .padding(horizontal = 10.dp),
                        ) {
                            MarkdownInlineText(
                                rawText = cellText,
                                isDark = isDark,
                                color = TextSecondary,
                                fontSize = 12.5.sp,
                                lineHeight = 18.sp,
                                onOpenUrl = onOpenUrl,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        }
    }
}

// ───────────────────────────── Hộp thoại thao tác trên tin nhắn (Long-press) ─────────────────────────────

fun copyTextToClipboard(context: Context, text: String, label: String = "message") {
    try {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText(label, text))
    } catch (_: Exception) {
    }
}

@Composable
fun MessageActionsDialog(
    roleLabel: String,
    messagePreview: String,
    isLastUserMessage: Boolean,
    onCopy: () -> Unit,
    onSelectText: () -> Unit,
    onEditAndResend: (() -> Unit)? = null,
    onResend: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .surfaceCard(radius = 18.dp, bg = PanelBg)
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconTile(Ic.CHAT, ClaudeAmber, boxSize = 36.dp, radius = 10.dp, iconSize = 18.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "Thao tác tin nhắn · $roleLabel",
                        color = TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = messagePreview.replace("\n", " ").take(72),
                        color = TextMuted,
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Spacer(Modifier.height(4.dp))

            MessageActionMenuRow(
                icon = Ic.COPY,
                label = "Sao chép",
                subtitle = "Chép toàn bộ nội dung vào bộ nhớ tạm",
                tint = TextPrimary,
                onClick = {
                    onDismiss()
                    onCopy()
                },
            )

            MessageActionMenuRow(
                icon = Ic.TYPE,
                label = "Chọn văn bản",
                subtitle = "Mở khung bôi đen để chọn và chép từng đoạn",
                tint = GeminiBlue,
                onClick = {
                    onDismiss()
                    onSelectText()
                },
            )

            if (isLastUserMessage) {
                if (onEditAndResend != null) {
                    MessageActionMenuRow(
                        icon = Ic.EDIT,
                        label = "Sửa & gửi lại",
                        subtitle = "Chỉnh sửa nội dung tin nhắn cuối rồi gửi lại",
                        tint = ClaudeAmber,
                        onClick = {
                            onDismiss()
                            onEditAndResend()
                        },
                    )
                }
                if (onResend != null) {
                    MessageActionMenuRow(
                        icon = Ic.REFRESH,
                        label = "Gửi lại",
                        subtitle = "Gửi lại ngay tin nhắn này cho Agent",
                        tint = StatusGreen,
                        onClick = {
                            onDismiss()
                            onResend()
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun MessageActionMenuRow(
    icon: String,
    label: String,
    subtitle: String,
    tint: Color,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .surfaceCard(radius = 11.dp, bg = CardSurface)
            .clickable(onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconTile(icon, tint, boxSize = 32.dp, radius = 8.dp, iconSize = 16.dp)
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = label,
                color = tint,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = subtitle,
                color = TextMuted,
                fontSize = 11.5.sp,
            )
        }
    }
}

@Composable
fun SelectMessageTextDialog(
    title: String,
    text: String,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var copiedAll by remember { mutableStateOf(false) }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .surfaceCard(radius = 18.dp, bg = PanelBg)
                .padding(18.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconTile(Ic.TYPE, GeminiBlue, boxSize = 36.dp, radius = 10.dp, iconSize = 18.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "Chọn văn bản · $title",
                        color = TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "Nhấn giữ trên chữ để kéo thanh chọn từng phần",
                        color = TextMuted,
                        fontSize = 11.5.sp,
                    )
                }
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .surfaceCard(radius = 8.dp, bg = CardSurface)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    LineIcon(Ic.CLOSE, TextSecondary, size = 15.dp)
                }
            }

            Spacer(Modifier.height(12.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 140.dp, max = 380.dp)
                    .surfaceCard(radius = 12.dp, bg = CodeSurface)
                    .verticalScroll(rememberScrollState())
                    .padding(14.dp),
            ) {
                SelectionContainer {
                    Text(
                        text = text,
                        color = TextPrimary,
                        fontSize = 14.sp,
                        lineHeight = 21.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(40.dp)
                        .surfaceCard(radius = 10.dp, bg = CardSurface)
                        .clickable {
                            copyTextToClipboard(context, text)
                            copiedAll = true
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (copiedAll) "Đã chép toàn bộ ✓" else "Sao chép toàn bộ",
                        color = if (copiedAll) StatusGreen else TextPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Box(
                    modifier = Modifier
                        .height(40.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(ClaudeAmber)
                        .clickable(onClick = onDismiss)
                        .padding(horizontal = 18.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Đóng",
                        color = Color(0xFF0B0C0E),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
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

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .surfaceCard(radius = 18.dp, bg = PanelBg)
                .padding(18.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconTile(Ic.EDIT, ClaudeAmber, boxSize = 36.dp, radius = 10.dp, iconSize = 18.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "Sửa & gửi lại tin nhắn",
                        color = TextPrimary,
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "Chỉnh sửa nội dung bên dưới rồi bấm Gửi lại",
                        color = TextMuted,
                        fontSize = 11.5.sp,
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 110.dp, max = 260.dp)
                    .surfaceCard(
                        radius = 12.dp,
                        bg = CodeSurface,
                        borderColor = ClaudeAmber.copy(alpha = 0.5f),
                    )
                    .padding(12.dp),
            ) {
                BasicTextField(
                    value = editedText,
                    onValueChange = { editedText = it },
                    textStyle = TextStyle(
                        color = TextPrimary,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                    ),
                    cursorBrush = SolidColor(ClaudeAmber),
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Spacer(Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .height(40.dp)
                        .surfaceCard(radius = 10.dp, bg = CardSurface)
                        .clickable(onClick = onDismiss)
                        .padding(horizontal = 14.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Huỷ",
                        color = TextSecondary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }

                Box(
                    modifier = Modifier
                        .height(40.dp)
                        .surfaceCard(radius = 10.dp, bg = ElevatedSurface)
                        .clickable(enabled = canSend) {
                            onDismiss()
                            onMoveToComposer(editedText.trim())
                        }
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Đưa xuống ô nhập",
                        color = TextPrimary,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(40.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (canSend) ClaudeAmber else CardSurface)
                        .clickable(enabled = canSend) {
                            onDismiss()
                            onSendEdited(editedText.trim())
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Gửi lại",
                        color = if (canSend) Color(0xFF0B0C0E) else TextMuted,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }
}
