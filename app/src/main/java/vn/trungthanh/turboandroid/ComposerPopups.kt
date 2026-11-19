package vn.trungthanh.turboandroid

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

sealed class ComposerPopupTrigger {
    data class FileMention(
        val query: String,
        val tokenStart: Int,
        val tokenEnd: Int,
    ) : ComposerPopupTrigger()

    data class SlashCommand(
        val query: String,
        val tokenStart: Int,
        val tokenEnd: Int,
    ) : ComposerPopupTrigger()
}

private val TrailingAtTokenRegex = Regex("""(?:^|\s)@([^\s@]*)$""")
private val LeadingSlashTokenRegex = Regex("""^/([^\s]*)$""")

fun detectComposerPopupTrigger(draftText: String): ComposerPopupTrigger? {
    if (draftText.isEmpty()) return null

    // 1. Lệnh '/' ở đầu ô nhập (chưa có khoảng trắng)
    val slashMatch = LeadingSlashTokenRegex.find(draftText)
    if (slashMatch != null) {
        val q = slashMatch.groupValues[1]
        return ComposerPopupTrigger.SlashCommand(
            query = q,
            tokenStart = 0,
            tokenEnd = draftText.length,
        )
    }

    // 2. Nhắc tệp '@...' ở cuối chuỗi đang gõ
    val atMatch = TrailingAtTokenRegex.find(draftText)
    if (atMatch != null) {
        val q = atMatch.groupValues[1]
        val atPos = draftText.lastIndexOf('@')
        if (atPos >= 0) {
            return ComposerPopupTrigger.FileMention(
                query = q,
                tokenStart = atPos,
                tokenEnd = draftText.length,
            )
        }
    }

    return null
}

fun applyFileMentionToDraft(
    draftText: String,
    trigger: ComposerPopupTrigger.FileMention,
    rawFilePath: String,
    sessionCwd: String,
): String {
    val cleanCwd = sessionCwd.trim().trimEnd('/')
    val cleanFile = rawFilePath.trim()
    val relativePath = if (cleanCwd.isNotEmpty() && cleanFile.startsWith("$cleanCwd/")) {
        cleanFile.removePrefix("$cleanCwd/")
    } else {
        cleanFile
    }
    val prefix = draftText.substring(0, trigger.tokenStart.coerceIn(0, draftText.length))
    val suffix = draftText.substring(trigger.tokenEnd.coerceIn(0, draftText.length))
    return "$prefix@$relativePath ${suffix.trimStart()}"
}

// ───────────────────────────── 1. Popup chọn tệp '@' (Debounced File Search) ─────────────────────────────

@Composable
fun ComposerAtFilePopup(
    daemonUrl: String,
    daemonToken: String,
    sessionCwd: String,
    query: String,
    onSelectFile: (FileSearchHit) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val rootDir = sessionCwd.trim().ifEmpty { "/home/thanh" }
    var hits by remember { mutableStateOf<List<FileSearchHit>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(daemonUrl, daemonToken, rootDir, query) {
        loading = true
        errorMsg = null
        if (query.isNotEmpty()) {
            delay(160L) // Debounce khi gõ phím
        }
        val res = withContext(Dispatchers.IO) {
            DaemonApi.searchFiles(
                baseUrl = daemonUrl,
                token = daemonToken,
                root = rootDir,
                query = query,
                mode = "name",
                allowEmptyQuery = true,
            )
        }
        loading = false
        res.onSuccess { list ->
            hits = list.take(60)
        }.onFailure { err ->
            errorMsg = err.message
            hits = emptyList()
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .surfaceCard(
                radius = 13.dp,
                bg = PanelBg,
                borderColor = ClaudeAmber.copy(alpha = 0.48f),
            ),
    ) {
        // Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(ElevatedSurface)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LineIcon(Ic.AT_SIGN, ClaudeAmber, size = 14.dp, stroke = 2.dp)
            Spacer(Modifier.width(7.dp))
            Text(
                text = if (query.isEmpty()) "Chèn tệp (@path) từ $rootDir" else "Tìm tệp khớp \"@$query\"",
                color = TextPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (loading) {
                SpinningRing(color = ClaudeAmber, size = 13.dp, stroke = 1.8.dp)
                Spacer(Modifier.width(8.dp))
            }
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(CardSurface)
                    .clickable(onClick = onDismiss),
                contentAlignment = Alignment.Center,
            ) {
                LineIcon(Ic.CLOSE, TextSecondary, size = 11.dp)
            }
        }
        HDivider()

        when {
            !loading && hits.isEmpty() -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 14.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(
                        text = if (errorMsg != null) {
                            "Không tìm được tệp: $errorMsg"
                        } else if (query.isNotEmpty()) {
                            "Không có tệp nào khớp với \"$query\" trong $rootDir"
                        } else {
                            "Thư mục dự án chưa có tệp nào"
                        },
                        color = TextMuted,
                        fontSize = 12.sp,
                    )
                }
            }

            else -> {
                val cleanRootPrefix = "${rootDir.trimEnd('/')}/"
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 220.dp),
                    contentPadding = PaddingValues(vertical = 4.dp, horizontal = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    items(hits, key = { it.path }) { hit ->
                        val relPath = hit.path.removePrefix(cleanRootPrefix)
                        val (ic, tint) = fileIconAndTintFor(hit.name, hit.type)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { onSelectFile(hit) }
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            LineIcon(ic, tint, size = 15.dp)
                            Spacer(Modifier.width(9.dp))
                            Text(
                                text = hit.name,
                                color = TextPrimary,
                                fontSize = 13.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = relPath,
                                color = TextMuted,
                                fontSize = 11.5.sp,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        }
    }
}

// ───────────────────────────── 2. Menu lệnh '/' (GET /api/commands) ─────────────────────────────

@Composable
fun ComposerSlashCommandPopup(
    daemonUrl: String,
    daemonToken: String,
    activeAgentId: String,
    sessionCwd: String,
    query: String,
    onSelectCommand: (SlashCommandItem) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cleanAgent = activeAgentId.trim().lowercase().ifEmpty { "claude" }
    val cleanCwd = sessionCwd.trim().ifEmpty { "/home/thanh" }
    var allCommands by remember(cleanAgent) {
        mutableStateOf(DaemonApi.builtInCommandsFor(cleanAgent))
    }
    var loading by remember { mutableStateOf(false) }

    LaunchedEffect(daemonUrl, daemonToken, cleanAgent, cleanCwd) {
        loading = true
        val res = withContext(Dispatchers.IO) {
            DaemonApi.fetchCommands(
                baseUrl = daemonUrl,
                token = daemonToken,
                agent = cleanAgent,
                cwd = cleanCwd,
            )
        }
        loading = false
        res.onSuccess { list ->
            if (list.isNotEmpty()) {
                allCommands = list
            }
        }
    }

    val filtered = remember(allCommands, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) {
            allCommands
        } else {
            allCommands.filter {
                it.name.lowercase().contains(q) || it.description.lowercase().contains(q)
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .surfaceCard(
                radius = 13.dp,
                bg = PanelBg,
                borderColor = ClaudeAmber.copy(alpha = 0.48f),
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(ElevatedSurface)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LineIcon(Ic.TERMINAL, ClaudeAmber, size = 14.dp, stroke = 2.dp)
            Spacer(Modifier.width(7.dp))
            Text(
                text = "Menu lệnh nhanh (/commands) · ${agentVisualFor(cleanAgent).displayName}",
                color = TextPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            if (loading) {
                SpinningRing(color = ClaudeAmber, size = 13.dp, stroke = 1.8.dp)
                Spacer(Modifier.width(8.dp))
            }
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(CardSurface)
                    .clickable(onClick = onDismiss),
                contentAlignment = Alignment.Center,
            ) {
                LineIcon(Ic.CLOSE, TextSecondary, size = 11.dp)
            }
        }
        HDivider()

        if (filtered.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 14.dp),
            ) {
                Text(
                    text = "Không có lệnh nào khớp với \"/$query\" (bạn vẫn có thể nhấn Gửi để truyền thẳng tới CLI)",
                    color = TextMuted,
                    fontSize = 12.sp,
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 230.dp),
                contentPadding = PaddingValues(vertical = 4.dp, horizontal = 6.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                items(filtered, key = { it.name }) { cmd ->
                    val badgeColor = if (cmd.isBuiltIn) ClaudeAmber else GeminiBlue
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onSelectCommand(cmd) }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(badgeColor.copy(alpha = 0.16f))
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                        ) {
                            Text(
                                text = cmd.displayCommand,
                                color = badgeColor,
                                fontSize = 12.5.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = cmd.description,
                                color = TextPrimary,
                                fontSize = 12.5.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (cmd.source.isNotEmpty()) {
                                Text(
                                    text = cmd.source,
                                    color = TextMuted,
                                    fontSize = 10.5.sp,
                                    fontFamily = FontFamily.Monospace,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(5.dp))
                                .background(CardSurface)
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = if (cmd.isBuiltIn) "Tích hợp" else "Tuỳ chỉnh",
                                color = TextMuted,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        }
    }
}

// ───────────────────────────── Hộp thoại cho lệnh /model và /status ─────────────────────────────

@Composable
fun SlashModelPickerDialog(
    activeAgentId: String,
    currentModel: String,
    agentDetails: List<AgentDetail>,
    onSelectModel: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val vis = agentVisualFor(activeAgentId)
    val detail = agentDetails.find { it.id.equals(activeAgentId, ignoreCase = true) }
        ?: DaemonApi.defaultAgentDetails.find { it.id.equals(activeAgentId, ignoreCase = true) }
    val models = detail?.models.orEmpty().ifEmpty {
        listOf("claude-sonnet-4-6", "claude-opus-4-6", "claude-haiku-4-5")
    }
    val activeModel = currentModel.ifEmpty { detail?.defaultModel.orEmpty() }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .surfaceCard(radius = 18.dp, bg = PanelBg)
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconTile(Ic.BOT, vis.tint, boxSize = 36.dp, radius = 10.dp, iconSize = 18.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "Chọn model (/model) · ${vis.displayName}",
                        color = TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "Áp dụng cho agent ${vis.displayName} và phiên mới",
                        color = TextMuted,
                        fontSize = 11.5.sp,
                    )
                }
            }

            Spacer(Modifier.height(4.dp))

            models.forEach { m ->
                val selected = m == activeModel
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .surfaceCard(
                            radius = 10.dp,
                            bg = if (selected) vis.tint.copy(alpha = 0.16f) else CardSurface,
                            borderColor = if (selected) vis.tint.copy(alpha = 0.5f) else Hairline,
                        )
                        .clickable {
                            onDismiss()
                            onSelectModel(m)
                        }
                        .padding(horizontal = 13.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StatusDot(if (selected) vis.tint else TextMuted, size = 7.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = m,
                        color = TextPrimary,
                        fontSize = 13.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        modifier = Modifier.weight(1f),
                    )
                    if (selected) {
                        LineIcon(Ic.CHECK, vis.tint, size = 16.dp, stroke = 2.2.dp)
                    }
                }
            }
        }
    }
}

@Composable
fun SlashStatusDialog(
    sessionId: String?,
    sessionTitle: String,
    sessionState: String,
    agentId: String,
    model: String,
    cwd: String,
    sseConnected: Boolean,
    healthOk: Boolean,
    messageCount: Int,
    onSendStatusToCli: () -> Unit,
    onDismiss: () -> Unit,
) {
    val vis = agentVisualFor(agentId)
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .surfaceCard(radius = 18.dp, bg = PanelBg)
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconTile(Ic.INFO, ClaudeAmber, boxSize = 36.dp, radius = 10.dp, iconSize = 18.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "Trạng thái phiên (/status)",
                        color = TextPrimary,
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = sessionTitle,
                        color = TextMuted,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .surfaceCard(radius = 12.dp, bg = CodeSurface)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                StatusKVRow("Agent", "${vis.displayName} ($agentId)")
                StatusKVRow("Model", model.ifEmpty { "(mặc định agent)" })
                StatusKVRow("Phiên ID", sessionId ?: "(chưa khởi tạo)")
                StatusKVRow("Trạng thái", sessionState.uppercase())
                StatusKVRow("Thư mục (cwd)", cwd)
                StatusKVRow("Số mục timeline", "$messageCount")
                StatusKVRow(
                    "Kết nối Daemon",
                    when {
                        sseConnected -> "SSE trực tuyến (Đã nối)"
                        healthOk -> "HTTP Sẵn sàng"
                        else -> "Mất kết nối"
                    },
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(38.dp)
                        .surfaceCard(radius = 10.dp, bg = CardSurface)
                        .clickable {
                            onDismiss()
                            onSendStatusToCli()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Gửi /status tới CLI",
                        color = TextPrimary,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Box(
                    modifier = Modifier
                        .height(38.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(ClaudeAmber)
                        .clickable(onClick = onDismiss)
                        .padding(horizontal = 16.dp),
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
private fun StatusKVRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            color = TextMuted,
            fontSize = 12.sp,
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = value,
            color = TextPrimary,
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
