package vn.trungthanh.turboandroid

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun FolderPickerDialog(
    daemonUrl: String,
    daemonToken: String,
    initialPath: String = "/home/thanh",
    title: String = "Chọn thư mục dự án",
    confirmLabel: String = "OK",
    onSelectPath: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val startPath = initialPath.trim().ifEmpty { "/home/thanh" }
    var currentPath by rememberSaveable { mutableStateOf(startPath) }
    var pathInput by rememberSaveable { mutableStateOf(startPath) }
    var parentPath by remember { mutableStateOf<String?>(null) }
    var dirs by remember { mutableStateOf<List<FsDirEntry>>(emptyList()) }
    var roots by remember { mutableStateOf(listOf("/home/thanh", "/sdcard", "/")) }
    var loading by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    fun loadDirectory(targetPath: String) {
        val clean = targetPath.trim().ifEmpty { "/home/thanh" }
        loading = true
        errorMsg = null
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.fetchFsDirs(daemonUrl, daemonToken, clean)
            }
            loading = false
            res.onSuccess { listing ->
                currentPath = listing.path
                pathInput = listing.path
                parentPath = listing.parent
                dirs = listing.dirs
                if (listing.roots.isNotEmpty()) {
                    roots = listing.roots
                }
            }.onFailure { err ->
                errorMsg = err.message ?: "Không đọc được danh sách thư mục"
            }
        }
    }

    LaunchedEffect(Unit) {
        loadDirectory(currentPath)
    }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .surfaceCard(radius = 18.dp, bg = PanelBg)
                .padding(18.dp),
        ) {
            // Header
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconTile(
                    d = Ic.FOLDER,
                    color = ClaudeAmber,
                    boxSize = 36.dp,
                    radius = 10.dp,
                    iconSize = 18.dp,
                )
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = title,
                        color = TextPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "Quyền truy cập: user thanh (Debian 13 chroot)",
                        color = TextMuted,
                        fontSize = 11.sp,
                    )
                }
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    LineIcon(Ic.CLOSE, TextMuted, size = 16.dp)
                }
            }

            Spacer(Modifier.height(12.dp))

            // Editable path input + Go button
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(42.dp)
                        .surfaceCard(
                            radius = 10.dp,
                            bg = CodeSurface,
                            borderColor = ClaudeAmber.copy(alpha = 0.45f),
                        )
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (pathInput.isEmpty()) {
                        Text(
                            text = "/home/thanh/...",
                            color = TextMuted,
                            fontSize = 13.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                    BasicTextField(
                        value = pathInput,
                        onValueChange = { pathInput = it },
                        singleLine = true,
                        textStyle = TextStyle(
                            color = TextPrimary,
                            fontSize = 13.sp,
                            fontFamily = FontFamily.Monospace,
                        ),
                        cursorBrush = SolidColor(ClaudeAmber),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(
                            onGo = { loadDirectory(pathInput) },
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Spacer(Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .height(42.dp)
                        .surfaceCard(radius = 10.dp, bg = CardSurface)
                        .clickable { loadDirectory(pathInput) }
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Đi tới",
                        color = TextPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            // Roots chips (/home/thanh, /sdcard, /)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Gốc:",
                    color = TextMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                roots.forEach { rootPath ->
                    val isCurrentRoot = currentPath == rootPath
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (isCurrentRoot) ClaudeAmber.copy(alpha = 0.16f) else CardSurface)
                            .border(
                                1.dp,
                                if (isCurrentRoot) ClaudeAmber.copy(alpha = 0.5f) else Hairline,
                                RoundedCornerShape(8.dp),
                            )
                            .clickable { loadDirectory(rootPath) }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    ) {
                        Text(
                            text = rootPath,
                            color = if (isCurrentRoot) ClaudeAmber else TextSecondary,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }

            if (errorMsg != null) {
                Spacer(Modifier.height(8.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .surfaceCard(
                            radius = 9.dp,
                            bg = DangerRed.copy(alpha = 0.12f),
                            borderColor = DangerRed.copy(alpha = 0.4f),
                        )
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                ) {
                    Text(
                        text = errorMsg.orEmpty(),
                        color = DangerRed,
                        fontSize = 12.sp,
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            // Folder list container
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 220.dp, max = 330.dp)
                    .surfaceCard(radius = 12.dp, bg = CodeSurface)
                    .padding(6.dp),
            ) {
                // "↑ .." parent directory row
                val resolvedParent = parentPath ?: if (currentPath != "/" && currentPath.contains("/")) {
                    currentPath.trimEnd('/').substringBeforeLast('/').ifEmpty { "/" }
                } else {
                    null
                }
                if (resolvedParent != null && currentPath != "/") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(CardSurface)
                            .clickable { loadDirectory(resolvedParent) }
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LineIcon(Ic.ARROW_UP, ClaudeAmber, size = 15.dp, stroke = 2.dp)
                        Spacer(Modifier.width(9.dp))
                        Text(
                            text = "↑ ..",
                            color = TextPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = resolvedParent,
                            color = TextMuted,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                }

                if (loading) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(180.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            SpinningRing(color = ClaudeAmber, size = 18.dp)
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = "Đang đọc thư mục…",
                                color = TextSecondary,
                                fontSize = 13.sp,
                            )
                        }
                    }
                } else if (dirs.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(160.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "Không có thư mục con trong $currentPath",
                            color = TextMuted,
                            fontSize = 12.sp,
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        items(dirs, key = { it.path }) { entry ->
                            val isHidden = entry.name.startsWith(".")
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { loadDirectory(entry.path) }
                                    .padding(horizontal = 12.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                LineIcon(
                                    d = Ic.FOLDER,
                                    color = if (isHidden) TextMuted else ClaudeAmber,
                                    size = 16.dp,
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = entry.name,
                                    color = if (isHidden) TextMuted else TextPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = if (isHidden) FontWeight.Normal else FontWeight.Medium,
                                    fontFamily = FontFamily.Monospace,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                LineIcon(Ic.CHEVRON_RIGHT, TextMuted, size = 14.dp)
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            // Footer buttons: Huỷ & OK
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(42.dp)
                        .surfaceCard(radius = 11.dp, bg = CardSurface)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Huỷ",
                        color = TextSecondary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                val finalChosen = pathInput.trim().ifEmpty { currentPath }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(42.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(ClaudeAmber)
                        .clickable {
                            onSelectPath(finalChosen)
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = confirmLabel,
                        color = Color(0xFF0B0C0E),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }
}
