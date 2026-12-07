package vn.trungthanh.turboandroid

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun FolderPickerDialog(
    daemonUrl: String,
    daemonToken: String,
    initialPath: String = "/home/thanh",
    title: String = "Chọn thư mục dự án",
    confirmLabel: String = "Chọn thư mục",
    onSelectPath: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val startPath = initialPath.trim().ifEmpty { DEFAULT_HOME_DIR }
    var currentPath by rememberSaveable { mutableStateOf(startPath) }
    var pathInput by rememberSaveable { mutableStateOf(startPath) }
    var parentPath by remember { mutableStateOf<String?>(null) }
    var dirs by remember { mutableStateOf<List<FsDirEntry>>(emptyList()) }
    var roots by remember { mutableStateOf(listOf(DEFAULT_HOME_DIR, "/sdcard", "/")) }
    var loading by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    // Đường dẫn daemon đã đọc được thật (null khi chưa lần nào thành công); chỉ đường dẫn này mới được chọn.
    var loadedPath by remember { mutableStateOf<String?>(null) }
    var lastAttemptedPath by remember { mutableStateOf(startPath) }
    var confirming by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun loadDirectory(targetPath: String, onLoaded: ((String) -> Unit)? = null) {
        val clean = targetPath.trim().ifEmpty { DEFAULT_HOME_DIR }
        lastAttemptedPath = clean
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
                loadedPath = listing.path
                if (listing.roots.isNotEmpty()) {
                    roots = listing.roots
                }
                onLoaded?.invoke(listing.path)
            }.onFailure { err ->
                val reason = err.message?.takeIf { it.isNotBlank() } ?: "không rõ lý do"
                errorMsg = "Không đọc được thư mục $clean: $reason"
            }
            if (onLoaded != null) confirming = false
        }
    }

    // Chỉ trả về đường dẫn đã đọc được. Đường dẫn gõ tay chưa đọc thì đọc trước, thành công mới chọn.
    fun confirmSelection() {
        if (confirming || loading) return
        val typed = pathInput.trim()
        val loaded = loadedPath
        if (loaded != null && (typed.isEmpty() || typed.trimEnd('/') == loaded.trimEnd('/'))) {
            onSelectPath(loaded)
            return
        }
        confirming = true
        loadDirectory(typed.ifEmpty { currentPath }) { path -> onSelectPath(path) }
    }

    LaunchedEffect(Unit) {
        loadDirectory(currentPath)
    }

    AppDialog(
        title = title,
        onDismiss = onDismiss,
        maxWidth = 560.dp,
        actions = {
            AppButton("Huỷ", onClick = onDismiss, kind = ButtonKind.Ghost)
            AppButton(
                label = confirmLabel,
                onClick = { confirmSelection() },
                kind = ButtonKind.Primary,
                enabled = !loading || confirming,
                loading = confirming,
            )
        },
    ) {
        // Đường dẫn sửa tay được + nút đi tới
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AppTextField(
                value = pathInput,
                onValueChange = { pathInput = it },
                placeholder = "$DEFAULT_HOME_DIR/…",
                mono = true,
                icon = Ic.FOLDER,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(
                    onGo = { loadDirectory(pathInput) },
                ),
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            AppButton(label = "Đi tới", onClick = { loadDirectory(pathInput) })
        }

        Spacer(Modifier.height(8.dp))

        // Các gốc đi nhanh (/home/thanh, /sdcard, /)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            roots.forEach { rootPath ->
                ChoiceChip(
                    label = rootPath,
                    selected = currentPath == rootPath,
                    onClick = { loadDirectory(rootPath) },
                    mono = true,
                )
            }
        }

        if (errorMsg != null) {
            Spacer(Modifier.height(8.dp))
            InlineNotice(
                text = errorMsg.orEmpty(),
                kind = NoticeKind.Error,
                action = {
                    AppButton(
                        label = "Thử lại",
                        onClick = { loadDirectory(lastAttemptedPath) },
                        kind = ButtonKind.Ghost,
                        compact = true,
                    )
                },
            )
        }

        Spacer(Modifier.height(8.dp))

        // Danh sách thư mục con: cao cố định để hộp không nhảy giữa lúc tải và lúc có danh sách
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .height(330.dp),
        ) {
            val resolvedParent = parentPath ?: if (currentPath != "/" && currentPath.contains("/")) {
                currentPath.trimEnd('/').substringBeforeLast('/').ifEmpty { "/" }
            } else {
                null
            }
            if (resolvedParent != null && currentPath != "/") {
                ListRow(
                    title = "Lên thư mục cha",
                    onClick = { loadDirectory(resolvedParent) },
                    icon = Ic.ARROW_UP,
                )
            }

            if (loading) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SpinningRing(size = 14.dp, stroke = 1.8.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = "Đang đọc thư mục…",
                            color = TextSecondary,
                            fontSize = TextSize.body,
                        )
                    }
                }
            } else if (dirs.isEmpty()) {
                // Lỗi tải đã hiện ở trên; chỉ báo "trống" khi đọc thành công mà thật sự không có thư mục con
                if (errorMsg == null && loadedPath != null) {
                    EmptyState(
                        title = "Không có thư mục con",
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                    )
                }
            } else {
                LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f)) {
                    items(dirs, key = { it.path }) { entry ->
                        ListRow(
                            title = entry.name,
                            onClick = { loadDirectory(entry.path) },
                            icon = Ic.FOLDER,
                            iconTint = if (entry.name.startsWith(".")) TextMuted else TextSecondary,
                            trailing = {
                                LineIcon(Ic.CHEVRON_RIGHT, TextMuted, size = 14.dp)
                            },
                        )
                    }
                }
            }
        }
    }
}
