package vn.trungthanh.turboandroid

import androidx.compose.foundation.layout.heightIn
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

data class OpenEditorTab(
    val path: String,
    val name: String,
    val extension: String,
    val isImage: Boolean,
    val isMarkdown: Boolean,
    val loading: Boolean = false,
    val encoding: String = "utf8", // "utf8" | "binary"
    val size: Long = 0L,
    val mtime: String = "",
    val rawMtime: Any? = null,
    val savedText: String = "",
    val currentText: String = "",
    val markdownPreview: Boolean = false,
    val forceTextEditor: Boolean = false,
    val imageBitmap: ImageBitmap? = null,
    val svgRawText: String? = null,
    val error: String? = null,
) {
    val isDirty: Boolean get() = encoding == "utf8" && !isImage && currentText != savedText
    val isRichDocument: Boolean
        get() = !forceTextEditor && (isImage || extension.lowercase() in SupportedDocumentViewerExtensions)
}

private data class FlatTreeNode(
    val entry: FileTreeEntry,
    val depth: Int,
    val isExpanded: Boolean,
    val isLoading: Boolean,
)

private val ImageExtensions = setOf("png", "jpg", "jpeg", "webp", "gif", "bmp", "svg", "ico", "heic", "heif")
private val MarkdownExtensions = setOf("md", "markdown", "mdx")

/**
 * Tổng số ký tự văn bản ghi vào trạng thái lưu của các tab (mỗi ký tự 2 byte). Bộ đệm binder 1 MB
 * dùng chung cho cả tiến trình nên giữ cả Bundle dưới ~500 KB: phần này chỉ ~80 KB.
 * Tab chưa lưu được ưu tiên; tab sạch vượt hạn mức sẽ tải lại từ đĩa khi quay lại màn Tệp.
 */
private const val TAB_TEXT_SAVE_BUDGET = 40_000

/**
 * Bản sửa chưa lưu quá lớn để nằm trong Bundle: giữ trong bộ nhớ tiến trình (sống qua đổi màn
 * và xoay máy, không sống qua khi hệ thống giết tiến trình). Khoá là đường dẫn tệp.
 */
private object ExplorerOversizeEdits {
    val byPath = HashMap<String, Pair<String, String>>() // path -> (savedText, currentText)
}

/** Giữ danh sách tab qua đổi màn (SaveableStateHolder ở MainActivity) và tạo lại Activity. */
private val OpenTabsSaver: Saver<SnapshotStateList<OpenEditorTab>, Any> = listSaver(
    save = { tabs ->
        var budget = TAB_TEXT_SAVE_BUDGET
        val keepText = HashSet<String>()
        // Tab chưa lưu trước, rồi tới tab sạch, theo thứ tự đang mở.
        (tabs.filter { it.isDirty } + tabs.filter { !it.isDirty }).forEach { tab ->
            ExplorerOversizeEdits.byPath.remove(tab.path)
            if (tab.loading || tab.isImage || tab.encoding != "utf8") return@forEach
            val cost = if (tab.isDirty) tab.savedText.length + tab.currentText.length else tab.savedText.length
            if (cost <= budget) {
                budget -= cost
                keepText += tab.path
            } else if (tab.isDirty) {
                ExplorerOversizeEdits.byPath[tab.path] = tab.savedText to tab.currentText
            }
        }
        tabs.map { tab ->
            val kept = tab.path in keepText
            val mtime = tab.rawMtime.takeIf { it is Number || it is String }
            arrayListOf<Any?>(
                tab.path, tab.name, tab.extension, tab.isImage, tab.isMarkdown,
                tab.encoding, tab.size, tab.mtime, mtime,
                kept,
                if (kept) tab.savedText else "",
                if (kept && tab.isDirty) tab.currentText else null,
                tab.markdownPreview, tab.forceTextEditor, tab.error,
            )
        }
    },
    restore = { saved ->
        val list = saved.mapNotNull { item ->
            val f = item as? List<*> ?: return@mapNotNull null
            val path = f[0] as? String ?: return@mapNotNull null
            val kept = f[9] as? Boolean ?: false
            val savedText = f[10] as? String ?: ""
            val currentText = f[11] as? String ?: savedText
            val oversize = ExplorerOversizeEdits.byPath.remove(path)
            val encoding = f[5] as? String ?: "utf8"
            val isImage = f[3] as? Boolean ?: false
            val error = f[14] as? String
            val base = OpenEditorTab(
                path = path,
                name = f[1] as? String ?: path.substringAfterLast('/'),
                extension = f[2] as? String ?: "",
                isImage = isImage,
                isMarkdown = f[4] as? Boolean ?: false,
                encoding = encoding,
                size = (f[6] as? Number)?.toLong() ?: 0L,
                mtime = f[7] as? String ?: "",
                rawMtime = f[8],
                markdownPreview = f[12] as? Boolean ?: false,
                forceTextEditor = f[13] as? Boolean ?: false,
                error = error,
            )
            when {
                oversize != null -> base.copy(savedText = oversize.first, currentText = oversize.second)
                kept -> base.copy(savedText = savedText, currentText = currentText)
                // Tài liệu (pdf, docx…) tự tải byte; lỗi giữ nguyên. Còn lại tải lại từ đĩa.
                error != null || (!isImage && encoding != "utf8") -> base
                else -> base.copy(loading = true)
            }
        }
        mutableStateListOf<OpenEditorTab>().apply { addAll(list) }
    },
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ExplorerScreen(
    daemonUrl: String,
    daemonToken: String,
    selectedProjectPath: String,
    projects: List<ProjectItem>,
    pendingOpenFilePath: String? = null,
    onConsumePendingOpenFile: () -> Unit = {},
    onSelectProjectPath: (String) -> Unit,
    onOpenTerminalAt: (cwd: String) -> Unit,
    onAskAgentAboutFile: (filePath: String) -> Unit,
    onOpenCommandPalette: () -> Unit = {},
    sidePanelCollapsed: Boolean = false,
    onToggleSidePanel: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val projectRoot = selectedProjectPath.trim().ifEmpty { "/home/thanh" }
    val projectName = projectRoot.trimEnd('/').substringAfterLast('/').ifEmpty { projectRoot }

    // Trạng thái cây thư mục (lazy one-level-at-a-time)
    val childrenByDir = remember { mutableStateMapOf<String, List<FileTreeEntry>>() }
    val expandedDirs = remember { mutableStateMapOf<String, Boolean>() }
    val loadingDirs = remember { mutableStateMapOf<String, Boolean>() }

    // Trạng thái tìm kiếm
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var searchMode by rememberSaveable { mutableStateOf("name") } // "name" | "content"
    var searchHits by remember { mutableStateOf<List<FileSearchHit>?>(null) }
    var searching by remember { mutableStateOf(false) }

    // Trạng thái các tab đang mở: giữ qua đổi màn (cả nội dung đang sửa chưa lưu)
    val openTabs = rememberSaveable(saver = OpenTabsSaver) { mutableStateListOf<OpenEditorTab>() }
    var activeTabPath by rememberSaveable { mutableStateOf<String?>(null) }
    var savingTabPath by remember { mutableStateOf<String?>(null) }
    // Tab chưa lưu đang chờ xác nhận đóng
    var closeConfirmPath by rememberSaveable { mutableStateOf<String?>(null) }

    // Thông báo & hộp thoại
    val statusNoticeState = remember { TimedNotice() }
    var statusNotice by statusNoticeState
    var errorNotice by remember { mutableStateOf<String?>(null) }
    // Việc làm lại được của lỗi đang hiện (null: không có nút "Thử lại")
    var errorRetry by remember { mutableStateOf<(() -> Unit)?>(null) }
    var showTreeOnCompact by rememberSaveable { mutableStateOf(true) }
    var showProjectSwitcher by rememberSaveable { mutableStateOf(false) }
    var showFolderPicker by rememberSaveable { mutableStateOf(false) }

    // Menu ngữ cảnh (long-press trên tệp/thư mục)
    var contextMenuTarget by remember { mutableStateOf<FileTreeEntry?>(null) }
    var createDialogTargetDir by remember { mutableStateOf<String?>(null) }
    var createDialogType by remember { mutableStateOf("file") } // "file" | "dir"
    var renameTarget by remember { mutableStateOf<FileTreeEntry?>(null) }
    var deleteStep1Target by remember { mutableStateOf<FileTreeEntry?>(null) }
    var deleteStep2PermanentTarget by remember { mutableStateOf<FileTreeEntry?>(null) }

    // Hộp thoại xung đột 409 khi lưu tệp
    var conflict409Tab by remember { mutableStateOf<OpenEditorTab?>(null) }
    var conflict409ServerMtime by remember { mutableStateOf<Any?>(null) }

    fun showError(message: String, retry: (() -> Unit)? = null) {
        errorNotice = message
        errorRetry = retry
    }

    fun loadDirectory(dirPath: String, forceExpand: Boolean = true) {
        val clean = dirPath.trim().ifEmpty { projectRoot }
        if (forceExpand) {
            expandedDirs[clean] = true
        }
        loadingDirs[clean] = true
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.fetchFileTree(daemonUrl, daemonToken, root = projectRoot, path = clean)
            }
            loadingDirs[clean] = false
            res.onSuccess { listing ->
                errorNotice = null
                childrenByDir[clean] = listing.entries
                // Theo SPEC_V3: node_modules và .git luôn hiển thị ở trạng thái thu gọn
                listing.entries.forEach { entry ->
                    if (entry.type == "dir" && (entry.name == "node_modules" || entry.name == ".git")) {
                        if (!expandedDirs.containsKey(entry.path)) {
                            expandedDirs[entry.path] = false
                        }
                    }
                }
            }.onFailure { err ->
                showError("Không đọc được thư mục \"$clean\": ${err.message}") {
                    loadDirectory(clean, forceExpand = forceExpand)
                }
            }
        }
    }

    fun refreshExpandedTree() {
        errorNotice = null
        val toReload = expandedDirs.filterValues { it }.keys.toList().ifEmpty { listOf(projectRoot) }
        toReload.forEach { dir ->
            loadDirectory(dir, forceExpand = true)
        }
    }

    // Khi đổi dự án gốc -> xóa thông báo lỗi cũ và tải thư mục gốc mới
    LaunchedEffect(projectRoot, daemonUrl, daemonToken) {
        errorNotice = null
        statusNotice = null
        childrenByDir.clear()
        expandedDirs.clear()
        searchHits = null
        expandedDirs[projectRoot] = true
        loadDirectory(projectRoot, forceExpand = true)
    }

    fun openFileInTab(filePath: String, forceReload: Boolean = false) {
        val cleanPath = filePath.trim()
        if (cleanPath.isEmpty()) return
        val name = cleanPath.trimEnd('/').substringAfterLast('/').ifEmpty { cleanPath }
        val ext = name.substringAfterLast('.', "").lowercase()
        val isImg = ext in ImageExtensions
        val isMd = ext in MarkdownExtensions

        val existingIdx = openTabs.indexOfFirst { it.path == cleanPath }
        if (existingIdx >= 0 && !forceReload) {
            activeTabPath = cleanPath
            showTreeOnCompact = false
            return
        }

        val placeholder = if (existingIdx >= 0) {
            openTabs[existingIdx].copy(loading = true, error = null)
        } else {
            OpenEditorTab(
                path = cleanPath,
                name = name,
                extension = ext,
                isImage = isImg,
                isMarkdown = isMd,
                loading = true,
            )
        }

        if (existingIdx >= 0) {
            openTabs[existingIdx] = placeholder
        } else {
            openTabs.add(placeholder)
        }
        activeTabPath = cleanPath
        showTreeOnCompact = false

        scope.launch {
            if (isImg) {
                val bmp = withContext(Dispatchers.IO) {
                    DaemonApi.fetchFileRawBitmap(daemonUrl, daemonToken, cleanPath, root = projectRoot)
                }
                val svgText = if (ext == "svg" && bmp == null) {
                    withContext(Dispatchers.IO) {
                        DaemonApi.fetchFileContent(daemonUrl, daemonToken, cleanPath, root = projectRoot)
                            .getOrNull()?.text
                    }
                } else {
                    null
                }
                val metaRes = withContext(Dispatchers.IO) {
                    DaemonApi.fetchFileContent(daemonUrl, daemonToken, cleanPath, root = projectRoot).getOrNull()
                }
                val idx = openTabs.indexOfFirst { it.path == cleanPath }
                if (idx >= 0) {
                    openTabs[idx] = openTabs[idx].copy(
                        loading = false,
                        size = metaRes?.size ?: 0L,
                        mtime = metaRes?.mtime.orEmpty(),
                        rawMtime = metaRes?.rawMtime,
                        imageBitmap = bmp,
                        svgRawText = svgText,
                        currentText = svgText.orEmpty(),
                        savedText = svgText.orEmpty(),
                        error = if (bmp == null && svgText == null) "Không đọc được dữ liệu hình ảnh" else null,
                    )
                }
            } else {
                val isDocViewerExt = ext in SupportedDocumentViewerExtensions
                val res = withContext(Dispatchers.IO) {
                    DaemonApi.fetchFileContent(daemonUrl, daemonToken, cleanPath, root = projectRoot)
                }
                val idx = openTabs.indexOfFirst { it.path == cleanPath }
                if (idx >= 0) {
                    res.onSuccess { content ->
                        val text = content.text.orEmpty()
                        openTabs[idx] = openTabs[idx].copy(
                            loading = false,
                            encoding = content.encoding,
                            size = content.size,
                            mtime = content.mtime,
                            rawMtime = content.rawMtime,
                            savedText = text,
                            currentText = text,
                            error = null,
                        )
                    }.onFailure { err ->
                        if (isDocViewerExt) {
                            openTabs[idx] = openTabs[idx].copy(
                                loading = false,
                                encoding = "binary",
                                error = null,
                            )
                        } else {
                            openTabs[idx] = openTabs[idx].copy(
                                loading = false,
                                error = err.message ?: "Không đọc được tệp",
                            )
                        }
                    }
                }
            }
        }
    }

    // Quay lại màn Tệp: tab khôi phục chưa có nội dung (ảnh, tab sạch quá lớn, tab đang mở dở)
    // thì tải lại, giữ nguyên tab đang chọn.
    LaunchedEffect(Unit) {
        val pending = openTabs.filter { it.loading }.map { it.path }
        if (pending.isNotEmpty()) {
            val keepActive = activeTabPath
            val keepTree = showTreeOnCompact
            pending.forEach { openFileInTab(it, forceReload = true) }
            activeTabPath = keepActive
            showTreeOnCompact = keepTree
        }
    }

    // Nhận yêu cầu mở tệp từ CommandPalette hoặc GitScreen
    LaunchedEffect(pendingOpenFilePath) {
        if (!pendingOpenFilePath.isNullOrBlank()) {
            openFileInTab(pendingOpenFilePath)
            onConsumePendingOpenFile()
        }
    }

    fun closeTab(path: String) {
        val idx = openTabs.indexOfFirst { it.path == path }
        if (idx >= 0) {
            openTabs.removeAt(idx)
            ExplorerOversizeEdits.byPath.remove(path)
            if (activeTabPath == path) {
                activeTabPath = openTabs.getOrNull(idx.coerceAtMost(openTabs.lastIndex))?.path
            }
        }
    }

    fun saveTab(
        tab: OpenEditorTab,
        overrideMtime: Any? = tab.rawMtime,
        omitExpectedMtime: Boolean = false,
        onSaved: () -> Unit = {},
    ) {
        if (savingTabPath != null || tab.encoding != "utf8" || tab.isImage) return
        savingTabPath = tab.path
        errorNotice = null
        statusNotice = null
        scope.launch {
            val expected = if (omitExpectedMtime) null else overrideMtime
            val res = withContext(Dispatchers.IO) {
                DaemonApi.saveFileContent(
                    baseUrl = daemonUrl,
                    token = daemonToken,
                    path = tab.path,
                    text = tab.currentText,
                    expectedMtime = expected,
                    root = projectRoot,
                )
            }
            savingTabPath = null
            res.onSuccess { saveResult ->
                if (saveResult.conflict409) {
                    conflict409Tab = tab
                    conflict409ServerMtime = saveResult.newRawMtime
                } else if (saveResult.ok) {
                    val idx = openTabs.indexOfFirst { it.path == tab.path }
                    if (idx >= 0) {
                        val current = openTabs[idx]
                        openTabs[idx] = current.copy(
                            savedText = tab.currentText,
                            rawMtime = saveResult.newRawMtime ?: current.rawMtime,
                            mtime = saveResult.newMtime.ifEmpty { current.mtime },
                            size = tab.currentText.toByteArray(Charsets.UTF_8).size.toLong(),
                        )
                    }
                    statusNotice = "Đã lưu ${tab.name}"
                    refreshExpandedTree()
                    onSaved()
                }
            }.onFailure { err ->
                showError("Lưu tệp \"${tab.name}\" thất bại: ${err.message}") {
                    // Lưu lại bản mới nhất của tab (có thể đã sửa thêm sau lần lỗi)
                    openTabs.firstOrNull { it.path == tab.path }?.let { saveTab(it) }
                }
            }
        }
    }

    fun forceOverwriteConflictTab(tab: OpenEditorTab) {
        conflict409Tab = null
        scope.launch {
            // Lấy mtime mới nhất trên đĩa để vượt kiểm tra expectedMtime của daemon một cách an toàn
            val latestContent = withContext(Dispatchers.IO) {
                DaemonApi.fetchFileContent(daemonUrl, daemonToken, tab.path, root = projectRoot).getOrNull()
            }
            val latestMtime = latestContent?.rawMtime ?: conflict409ServerMtime
            saveTab(tab, overrideMtime = latestMtime, omitExpectedMtime = latestMtime == null)
        }
    }

    fun runSearch() {
        val q = searchQuery.trim()
        if (q.isEmpty()) {
            searchHits = null
            return
        }
        searching = true
        errorNotice = null
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.searchFiles(daemonUrl, daemonToken, root = projectRoot, query = q, mode = searchMode)
            }
            searching = false
            res.onSuccess { hits ->
                searchHits = hits
            }.onFailure { err ->
                showError("Tìm kiếm thất bại: ${err.message}") { runSearch() }
            }
        }
    }

    fun copyPathToClipboard(path: String) {
        try {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("path", path))
            statusNotice = "Đã chép đường dẫn"
        } catch (_: Exception) {
        }
    }

    // Thông báo "Đã lưu…", "Đã chép…" tự tắt sau 4 giây, trả chỗ cho đường dẫn dự án.
    // Khoá theo lần gán: chép đường dẫn hai lần vẫn đếm lại đủ 4 giây.
    LaunchedEffect(statusNoticeState.nonce) {
        if (statusNotice != null) {
            delay(4000L)
            statusNotice = null
        }
    }

    // Dựng danh sách phẳng các nút trong cây thư mục đang mở
    val flatNodes = remember(projectRoot, childrenByDir.toMap(), expandedDirs.toMap(), loadingDirs.toMap()) {
        val list = mutableListOf<FlatTreeNode>()
        fun walk(dirPath: String, depth: Int) {
            val children = childrenByDir[dirPath].orEmpty()
            for (entry in children) {
                val isDir = entry.type == "dir"
                val expanded = isDir && (expandedDirs[entry.path] == true)
                val loading = isDir && (loadingDirs[entry.path] == true)
                list.add(
                    FlatTreeNode(
                        entry = entry,
                        depth = depth,
                        isExpanded = expanded,
                        isLoading = loading,
                    ),
                )
                if (expanded) {
                    walk(entry.path, depth + 1)
                }
            }
        }
        walk(projectRoot, 0)
        list
    }

    val activeTab = openTabs.firstOrNull { it.path == activeTabPath } ?: openTabs.firstOrNull()
    if (activeTab != null && activeTabPath != activeTab.path) {
        activeTabPath = activeTab.path
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBg)
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && (event.isCtrlPressed || event.isMetaPressed)) {
                    if (event.key == Key.S && activeTab != null && activeTab.isDirty) {
                        saveTab(activeTab)
                        true
                    } else {
                        false
                    }
                } else {
                    false
                }
            },
    ) {
        val isWide = maxWidth >= 680.dp
        val effectiveShowTree = if (isWide) !sidePanelCollapsed else (showTreeOnCompact && !sidePanelCollapsed)

        Column(Modifier.fillMaxSize()) {
            // Top bar của màn Tệp
            ExplorerTopBar(
                projectName = projectName,
                projectRoot = projectRoot,
                isWide = isWide,
                showTreePane = effectiveShowTree,
                statusNotice = statusNotice,
                onToggleTreePane = {
                    if (isWide && onToggleSidePanel != null) {
                        onToggleSidePanel()
                    } else if (!isWide) {
                        if (sidePanelCollapsed && onToggleSidePanel != null) {
                            onToggleSidePanel()
                            showTreeOnCompact = true
                        } else {
                            showTreeOnCompact = !showTreeOnCompact
                        }
                    } else {
                        showTreeOnCompact = !showTreeOnCompact
                    }
                },
                onClickProjectChip = { showProjectSwitcher = true },
                onNewFileAtRoot = {
                    createDialogTargetDir = projectRoot
                    createDialogType = "file"
                },
                onNewFolderAtRoot = {
                    createDialogTargetDir = projectRoot
                    createDialogType = "dir"
                },
                onOpenTerminalAtRoot = { onOpenTerminalAt(projectRoot) },
                onRefreshTree = { refreshExpandedTree() },
                onOpenCommandPalette = onOpenCommandPalette,
            )
            HDivider()

            if (errorNotice != null) {
                InlineNotice(
                    text = errorNotice.orEmpty(),
                    kind = NoticeKind.Error,
                    onDismiss = { errorNotice = null },
                    onRetry = errorRetry?.let { retry ->
                        {
                            errorNotice = null
                            retry()
                        }
                    },
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }

            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .animateContentSize(animationSpec = tween(180)),
            ) {
                AnimatedVisibility(
                    visible = effectiveShowTree,
                    enter = expandHorizontally(animationSpec = tween(180)) + fadeIn(animationSpec = tween(180)),
                    exit = shrinkHorizontally(animationSpec = tween(180)) + fadeOut(animationSpec = tween(180)),
                ) {
                    Row(Modifier.fillMaxHeight()) {
                        ExplorerTreePane(
                            projectRoot = projectRoot,
                            flatNodes = flatNodes,
                            rootLoading = loadingDirs[projectRoot] == true,
                            activeFilePath = activeTab?.path,
                            searchQuery = searchQuery,
                            searchMode = searchMode,
                            searching = searching,
                            searchHits = searchHits,
                            onSearchQueryChange = {
                                searchQuery = it
                                if (it.isBlank()) searchHits = null
                            },
                            onSearchModeChange = { mode ->
                                searchMode = mode
                                if (searchQuery.isNotBlank()) runSearch()
                            },
                            onRunSearch = { runSearch() },
                            onClearSearch = {
                                searchQuery = ""
                                searchHits = null
                            },
                            onClickEntry = { entry ->
                                if (entry.type == "dir") {
                                    val nextExp = !(expandedDirs[entry.path] == true)
                                    expandedDirs[entry.path] = nextExp
                                    if (nextExp && !childrenByDir.containsKey(entry.path)) {
                                        loadDirectory(entry.path, forceExpand = true)
                                    }
                                } else {
                                    openFileInTab(entry.path)
                                }
                            },
                            menuOpenPath = contextMenuTarget?.path,
                            onOpenMenu = { entry ->
                                contextMenuTarget = entry
                            },
                            onDismissMenu = { entry ->
                                if (contextMenuTarget?.path == entry.path) contextMenuTarget = null
                            },
                            menuContent = { entry ->
                                val isDir = entry.type == "dir"
                                val baseDirForCreate = if (isDir) entry.path else entry.path.substringBeforeLast('/').ifEmpty { projectRoot }
                                FileContextMenuItems(
                                    entry = entry,
                                    onNewFile = {
                                        contextMenuTarget = null
                                        createDialogTargetDir = baseDirForCreate
                                        createDialogType = "file"
                                    },
                                    onNewFolder = {
                                        contextMenuTarget = null
                                        createDialogTargetDir = baseDirForCreate
                                        createDialogType = "dir"
                                    },
                                    onRename = {
                                        contextMenuTarget = null
                                        renameTarget = entry
                                    },
                                    onDelete = {
                                        contextMenuTarget = null
                                        deleteStep1Target = entry
                                    },
                                    onCopyPath = {
                                        contextMenuTarget = null
                                        copyPathToClipboard(entry.path)
                                    },
                                    onOpenInTerminal = {
                                        contextMenuTarget = null
                                        onOpenTerminalAt(baseDirForCreate)
                                    },
                                    onAskAgent = {
                                        contextMenuTarget = null
                                        onAskAgentAboutFile(entry.path)
                                    },
                                )
                            },
                            onClickSearchHit = { hit ->
                                if (hit.type == "dir") {
                                    loadDirectory(hit.path, forceExpand = true)
                                    searchHits = null
                                } else {
                                    openFileInTab(hit.path)
                                }
                            },
                            modifier = if (isWide) {
                                Modifier.width(288.dp).fillMaxHeight()
                            } else {
                                Modifier.fillMaxSize()
                            },
                        )
                        if (isWide) {
                            VDivider()
                        }
                    }
                }

                if (isWide || !effectiveShowTree) {
                    ExplorerEditorPane(
                        daemonUrl = daemonUrl,
                        daemonToken = daemonToken,
                        projectRoot = projectRoot,
                        openTabs = openTabs,
                        activeTab = activeTab,
                        savingTabPath = savingTabPath,
                        onSelectTab = { path -> activeTabPath = path },
                        onCloseTab = { tab ->
                            if (tab.isDirty) {
                                closeConfirmPath = tab.path
                            } else {
                                closeTab(tab.path)
                            }
                        },
                        onTextChanged = { tab, updatedText ->
                            val idx = openTabs.indexOfFirst { it.path == tab.path }
                            if (idx >= 0) {
                                openTabs[idx] = openTabs[idx].copy(currentText = updatedText)
                            }
                        },
                        onToggleMarkdownPreview = { tab ->
                            val idx = openTabs.indexOfFirst { it.path == tab.path }
                            if (idx >= 0) {
                                openTabs[idx] = openTabs[idx].copy(markdownPreview = !openTabs[idx].markdownPreview)
                            }
                        },
                        onToggleForceTextEditor = { tab ->
                            val idx = openTabs.indexOfFirst { it.path == tab.path }
                            if (idx >= 0) {
                                openTabs[idx] = openTabs[idx].copy(forceTextEditor = !openTabs[idx].forceTextEditor)
                            }
                        },
                        onSaveTab = { tab -> saveTab(tab) },
                        onReloadTab = { tab -> openFileInTab(tab.path, forceReload = true) },
                        onAskAgent = { tab -> onAskAgentAboutFile(tab.path) },
                        onOpenTerminalHere = { tab ->
                            val parentDir = tab.path.substringBeforeLast('/').ifEmpty { projectRoot }
                            onOpenTerminalAt(parentDir)
                        },
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                    )
                }
            }
        }
    }

    // ───────────────────────────── Hộp thoại chuyển dự án ─────────────────────────────
    if (showProjectSwitcher) {
        ProjectQuickSwitchDialog(
            currentProjectPath = projectRoot,
            projects = projects,
            onSelectProject = { path ->
                showProjectSwitcher = false
                onSelectProjectPath(path)
            },
            onBrowseFolder = {
                showProjectSwitcher = false
                showFolderPicker = true
            },
            onDismiss = { showProjectSwitcher = false },
        )
    }

    if (showFolderPicker) {
        FolderPickerDialog(
            daemonUrl = daemonUrl,
            daemonToken = daemonToken,
            initialPath = projectRoot,
            title = "Chọn thư mục dự án",
            confirmLabel = "Mở dự án",
            onSelectPath = { chosen ->
                showFolderPicker = false
                onSelectProjectPath(chosen)
            },
            onDismiss = { showFolderPicker = false },
        )
    }

    // Tạo tệp hoặc thư mục mới
    if (createDialogTargetDir != null) {
        val targetDir = createDialogTargetDir!!
        val isFolder = createDialogType == "dir"
        TextPromptDialog(
            title = if (isFolder) "Tạo thư mục" else "Tạo tệp",
            subtitle = "Trong $targetDir",
            initialValue = "",
            placeholder = if (isFolder) "ten-thu-muc" else "main.kt",
            confirmLabel = if (isFolder) "Tạo thư mục" else "Tạo tệp",
            monospace = true,
            onConfirm = { newName ->
                createDialogTargetDir = null
                val cleanName = newName.trim().trim('/')
                if (cleanName.isNotEmpty()) {
                    val fullPath = "${targetDir.trimEnd('/')}/$cleanName"
                    scope.launch {
                        val res = withContext(Dispatchers.IO) {
                            DaemonApi.createFileOrDir(daemonUrl, daemonToken, fullPath, createDialogType, root = projectRoot)
                        }
                        res.onSuccess {
                            statusNotice = "Đã tạo ${if (isFolder) "thư mục" else "tệp"} $cleanName"
                            loadDirectory(targetDir, forceExpand = true)
                            if (!isFolder) {
                                openFileInTab(fullPath, forceReload = true)
                            }
                        }.onFailure { err ->
                            showError("Không tạo được \"$cleanName\": ${err.message}")
                        }
                    }
                }
            },
            onDismiss = { createDialogTargetDir = null },
        )
    }

    // Đổi tên tệp / thư mục
    if (renameTarget != null) {
        val target = renameTarget!!
        val parentDir = target.path.substringBeforeLast('/').ifEmpty { projectRoot }
        TextPromptDialog(
            title = "Đổi tên ${if (target.type == "dir") "thư mục" else "tệp"}",
            subtitle = target.path,
            initialValue = target.name,
            placeholder = "Tên mới",
            confirmLabel = "Đổi tên",
            monospace = true,
            onConfirm = { newName ->
                renameTarget = null
                val cleanName = newName.trim().trim('/')
                if (cleanName.isNotEmpty() && cleanName != target.name) {
                    val toPath = if (cleanName.startsWith("/")) cleanName else "${parentDir.trimEnd('/')}/$cleanName"
                    scope.launch {
                        val res = withContext(Dispatchers.IO) {
                            DaemonApi.renameFileOrDir(daemonUrl, daemonToken, from = target.path, to = toPath, root = projectRoot)
                        }
                        res.onSuccess {
                            statusNotice = "Đã đổi tên thành $cleanName"
                            val tabIdx = openTabs.indexOfFirst { it.path == target.path }
                            if (tabIdx >= 0) {
                                val ext = cleanName.substringAfterLast('.', "").lowercase()
                                openTabs[tabIdx] = openTabs[tabIdx].copy(
                                    path = toPath,
                                    name = cleanName,
                                    extension = ext,
                                    isImage = ext in ImageExtensions,
                                    isMarkdown = ext in MarkdownExtensions,
                                )
                                if (activeTabPath == target.path) activeTabPath = toPath
                            }
                            loadDirectory(parentDir, forceExpand = true)
                        }.onFailure { err ->
                            showError("Đổi tên thất bại: ${err.message}")
                        }
                    }
                }
            },
            onDismiss = { renameTarget = null },
        )
    }

    // Xoá bước 1: Chuyển vào .turbo-trash hoặc chọn Xoá vĩnh viễn (sẽ hỏi lần 2)
    if (deleteStep1Target != null) {
        val target = deleteStep1Target!!
        val parentDir = target.path.substringBeforeLast('/').ifEmpty { projectRoot }
        DeleteFileStep1Dialog(
            entry = target,
            onMoveToTrash = {
                deleteStep1Target = null
                scope.launch {
                    val res = withContext(Dispatchers.IO) {
                        DaemonApi.deleteFileOrDir(daemonUrl, daemonToken, target.path, permanent = false, root = projectRoot)
                    }
                    res.onSuccess {
                        statusNotice = "Đã chuyển \"${target.name}\" vào thùng rác"
                        openTabs.removeAll { it.path == target.path || it.path.startsWith("${target.path}/") }
                        loadDirectory(parentDir, forceExpand = true)
                    }.onFailure { err ->
                        showError("Không xoá được \"${target.name}\": ${err.message}")
                    }
                }
            },
            onRequestPermanentDelete = {
                deleteStep1Target = null
                deleteStep2PermanentTarget = target
            },
            onDismiss = { deleteStep1Target = null },
        )
    }

    // Xoá bước 2 (hỏi lần 2 theo SPEC_V3 cho permanent=true)
    if (deleteStep2PermanentTarget != null) {
        val target = deleteStep2PermanentTarget!!
        val parentDir = target.path.substringBeforeLast('/').ifEmpty { projectRoot }
        ConfirmActionDialog(
            title = "Xoá vĩnh viễn \"${target.name}\"?",
            message = "${target.path} sẽ bị xoá hẳn, không qua thùng rác và không khôi phục được.",
            confirmLabel = "Xoá vĩnh viễn",
            isDanger = true,
            onConfirm = {
                deleteStep2PermanentTarget = null
                scope.launch {
                    val res = withContext(Dispatchers.IO) {
                        DaemonApi.deleteFileOrDir(daemonUrl, daemonToken, target.path, permanent = true, root = projectRoot)
                    }
                    res.onSuccess {
                        statusNotice = "Đã xoá vĩnh viễn \"${target.name}\""
                        openTabs.removeAll { it.path == target.path || it.path.startsWith("${target.path}/") }
                        loadDirectory(parentDir, forceExpand = true)
                    }.onFailure { err ->
                        showError("Xoá vĩnh viễn thất bại: ${err.message}")
                    }
                }
            },
            onDismiss = { deleteStep2PermanentTarget = null },
        )
    }

    // Đóng tab còn thay đổi chưa lưu: hỏi trước
    val closeConfirmTab = closeConfirmPath?.let { p -> openTabs.firstOrNull { it.path == p } }
    if (closeConfirmPath != null && closeConfirmTab == null) {
        closeConfirmPath = null
    }
    if (closeConfirmTab != null) {
        CloseDirtyTabDialog(
            tab = closeConfirmTab,
            saving = savingTabPath == closeConfirmTab.path,
            onSaveAndClose = {
                val path = closeConfirmTab.path
                closeConfirmPath = null
                saveTab(closeConfirmTab, onSaved = { closeTab(path) })
            },
            onDiscard = {
                closeConfirmPath = null
                closeTab(closeConfirmTab.path)
            },
            onDismiss = { closeConfirmPath = null },
        )
    }

    // Hộp thoại xung đột 409 khi lưu tệp
    if (conflict409Tab != null) {
        val tab = conflict409Tab!!
        FileConflict409Dialog(
            tab = tab,
            onReloadFromDisk = {
                conflict409Tab = null
                openFileInTab(tab.path, forceReload = true)
            },
            onForceOverwrite = {
                forceOverwriteConflictTab(tab)
            },
            onDismiss = { conflict409Tab = null },
        )
    }
}

@Composable
private fun ExplorerTopBar(
    projectName: String,
    projectRoot: String,
    isWide: Boolean,
    showTreePane: Boolean,
    statusNotice: String?,
    onToggleTreePane: () -> Unit,
    onClickProjectChip: () -> Unit,
    onNewFileAtRoot: () -> Unit,
    onNewFolderAtRoot: () -> Unit,
    onOpenTerminalAtRoot: () -> Unit,
    onRefreshTree: () -> Unit,
    onOpenCommandPalette: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp)
            .background(ObsidianBg)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIconButton(
            icon = Ic.SIDEBAR,
            onClick = onToggleTreePane,
            tint = if (showTreePane) TextPrimary else TextSecondary,
            contentDescription = if (showTreePane) "Ẩn cây tệp" else "Hiện cây tệp",
        )
        Spacer(Modifier.width(4.dp))

        // Dự án hiện tại (đồng bộ với Chat, Git, Terminal)
        PickerButton(
            label = projectName,
            onClick = onClickProjectChip,
            icon = Ic.FOLDER,
            maxWidth = if (isWide) 220.dp else 160.dp,
        )
        Spacer(Modifier.width(8.dp))

        // Thông báo vừa xong (đã lưu, đã tạo…) tạm thay cho đường dẫn dự án
        if (statusNotice != null) {
            LineIcon(Ic.CHECK, StatusGreen, size = 14.dp, stroke = 2.dp)
            Spacer(Modifier.width(6.dp))
            Text(
                text = statusNotice,
                color = TextSecondary,
                fontSize = TextSize.caption,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        } else if (isWide) {
            Text(
                text = projectRoot,
                color = TextMuted,
                fontSize = TextSize.caption,
                fontFamily = MonoFont,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        } else {
            Spacer(Modifier.weight(1f))
        }
        Spacer(Modifier.width(8.dp))

        // Thao tác nhanh ở gốc dự án: tệp mới, thư mục mới, Terminal, làm mới, tìm (Ctrl+K)
        AppIconButton(Ic.FILE_PLUS, onClick = onNewFileAtRoot, contentDescription = "Tạo tệp")
        AppIconButton(Ic.FOLDER_PLUS, onClick = onNewFolderAtRoot, contentDescription = "Tạo thư mục")
        AppIconButton(Ic.TERMINAL, onClick = onOpenTerminalAtRoot, contentDescription = "Mở Terminal ở gốc dự án")
        AppIconButton(Ic.REFRESH, onClick = onRefreshTree, contentDescription = "Tải lại cây tệp")
        AppIconButton(Ic.SEARCH, onClick = onOpenCommandPalette, contentDescription = "Tìm nhanh (Ctrl+K)")
    }
}

/** Dòng "đang làm gì đó": vòng quay nhỏ + một câu ngắn. */
@Composable
private fun InlineProgress(text: String, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SpinningRing(size = 14.dp, stroke = 1.8.dp)
        Spacer(Modifier.width(10.dp))
        Text(
            text = text,
            color = TextSecondary,
            fontSize = TextSize.body,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ExplorerTreePane(
    projectRoot: String,
    flatNodes: List<FlatTreeNode>,
    rootLoading: Boolean,
    activeFilePath: String?,
    searchQuery: String,
    searchMode: String,
    searching: Boolean,
    searchHits: List<FileSearchHit>?,
    onSearchQueryChange: (String) -> Unit,
    onSearchModeChange: (String) -> Unit,
    onRunSearch: () -> Unit,
    onClearSearch: () -> Unit,
    onClickEntry: (FileTreeEntry) -> Unit,
    menuOpenPath: String?,
    onOpenMenu: (FileTreeEntry) -> Unit,
    onDismissMenu: (FileTreeEntry) -> Unit,
    menuContent: @Composable ColumnScope.(FileTreeEntry) -> Unit,
    onClickSearchHit: (FileSearchHit) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .background(PanelBg)
            .padding(12.dp),
    ) {
        // Ô tìm kiếm tệp (theo tên hoặc nội dung rg)
        AppTextField(
            value = searchQuery,
            onValueChange = onSearchQueryChange,
            placeholder = if (searchMode == "name") "Tìm theo tên tệp" else "Tìm trong nội dung",
            icon = Ic.SEARCH,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onRunSearch() }),
            trailing = {
                if (searchQuery.isNotEmpty()) {
                    AppIconButton(
                        icon = Ic.CLOSE,
                        onClick = onClearSearch,
                        tint = TextMuted,
                        size = 40.dp,
                        iconSize = 14.dp,
                        contentDescription = "Xoá ô tìm",
                    )
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )

        Spacer(Modifier.height(8.dp))

        // Chế độ tìm kiếm: Tên tệp vs Nội dung
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ChoiceChip(
                label = "Theo tên",
                selected = searchMode == "name",
                onClick = { onSearchModeChange("name") },
            )
            Spacer(Modifier.width(4.dp))
            ChoiceChip(
                label = "Theo nội dung",
                selected = searchMode == "content",
                onClick = { onSearchModeChange("content") },
            )
            Spacer(Modifier.weight(1f))
            AppButton(label = "Tìm", onClick = onRunSearch, compact = true)
        }

        Spacer(Modifier.height(8.dp))

        if (searching) {
            InlineProgress("Đang tìm…")
        } else if (searchHits != null) {
            val hits = searchHits
            SectionHeader(
                text = "${hits.size} kết quả",
                modifier = Modifier.padding(start = 10.dp),
                trailing = {
                    AppButton(
                        label = "Về cây tệp",
                        onClick = onClearSearch,
                        kind = ButtonKind.Ghost,
                        compact = true,
                    )
                },
            )
            if (hits.isEmpty()) {
                EmptyState(
                    title = "Không tìm thấy kết quả",
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    action = {
                        val other = if (searchMode == "name") "content" else "name"
                        AppButton(
                            label = if (other == "content") "Tìm theo nội dung" else "Tìm theo tên",
                            onClick = { onSearchModeChange(other) },
                            kind = ButtonKind.Ghost,
                        )
                    },
                )
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(bottom = 12.dp),
                ) {
                    items(hits, key = { "${it.path}:${it.line ?: 0}:${it.column ?: 0}:${it.preview.take(20)}" }) { hit ->
                        SearchHitRow(
                            hit = hit,
                            relPath = hit.path.removePrefix(projectRoot).trimStart('/').ifEmpty { hit.name },
                            onClick = { onClickSearchHit(hit) },
                        )
                    }
                }
            }
        } else {
            if (rootLoading && flatNodes.isEmpty()) {
                InlineProgress("Đang tải cây thư mục…")
            } else if (flatNodes.isEmpty()) {
                EmptyState(
                    title = "Thư mục trống",
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(bottom = 12.dp),
                ) {
                    items(flatNodes, key = { it.entry.path }) { node ->
                        TreeRow(
                            node = node,
                            selected = node.entry.path == activeFilePath,
                            onClick = { onClickEntry(node.entry) },
                            menuOpen = node.entry.path == menuOpenPath,
                            onOpenMenu = { onOpenMenu(node.entry) },
                            onDismissMenu = { onDismissMenu(node.entry) },
                            menuContent = { menuContent(node.entry) },
                        )
                    }
                }
            }
        }
    }
}

/**
 * Một dòng trong cây tệp: thụt theo độ sâu, mũi tên cho thư mục. Chạm giữ hoặc ⋮ mở cùng một
 * `AppMenu` neo vào nút ⋮ của dòng.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TreeRow(
    node: FlatTreeNode,
    selected: Boolean,
    onClick: () -> Unit,
    menuOpen: Boolean,
    onOpenMenu: () -> Unit,
    onDismissMenu: () -> Unit,
    menuContent: @Composable ColumnScope.() -> Unit,
) {
    // Dòng cuộn khỏi màn khi menu đang mở: đóng menu, để khi cuộn lại không tự bật lên
    if (menuOpen) {
        val dismiss by rememberUpdatedState(onDismissMenu)
        DisposableEffect(Unit) { onDispose { dismiss() } }
    }
    val entry = node.entry
    val isDir = entry.type == "dir"
    val isHidden = entry.name.startsWith(".")
    val (icon, _) = fileIconAndTintFor(entry.name, entry.type)
    val gitBadge = gitBadgeVisualFor(entry.gitStatus)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .clip(RoundedCornerShape(Radius.md))
            .background(if (selected) ElevatedSurface else Color.Transparent)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onOpenMenu,
            )
            .padding(start = (6 + node.depth * 14).dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(16.dp), contentAlignment = Alignment.Center) {
            if (isDir) {
                if (node.isLoading) {
                    SpinningRing(size = 12.dp, stroke = 1.6.dp)
                } else {
                    LineIcon(
                        d = if (node.isExpanded) Ic.CHEVRON_DOWN else Ic.CHEVRON_RIGHT,
                        color = TextMuted,
                        size = 14.dp,
                    )
                }
            }
        }
        Spacer(Modifier.width(4.dp))

        LineIcon(
            d = icon,
            color = when {
                selected -> TextPrimary
                isHidden -> TextMuted
                else -> TextSecondary
            },
            size = 16.dp,
        )
        Spacer(Modifier.width(8.dp))

        Text(
            text = if (entry.type == "symlink") "${entry.name} →" else entry.name,
            color = if (isHidden && !selected) TextSecondary else TextPrimary,
            fontSize = TextSize.body,
            lineHeight = 20.sp,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )

        if (gitBadge != null) {
            Spacer(Modifier.width(6.dp))
            Badge(text = gitBadge.first, color = gitBadge.second, mono = true)
        }

        Box {
            AppIconButton(
                icon = Ic.MORE_VERT,
                onClick = onOpenMenu,
                tint = TextMuted,
                size = 40.dp,
                iconSize = 16.dp,
                contentDescription = "Thao tác với ${entry.name}",
            )
            AppMenu(expanded = menuOpen, onDismiss = onDismissMenu, content = menuContent)
        }
    }
}

/** Một kết quả tìm: tên tệp, đường dẫn tương đối, và dòng khớp nếu tìm theo nội dung. */
@Composable
private fun SearchHitRow(
    hit: FileSearchHit,
    relPath: String,
    onClick: () -> Unit,
) {
    val (icon, _) = fileIconAndTintFor(hit.name, hit.type)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 40.dp)
            .clip(RoundedCornerShape(Radius.md))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Box(Modifier.height(20.dp), contentAlignment = Alignment.Center) {
            LineIcon(icon, TextSecondary, size = 16.dp)
        }
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = hit.name,
                    color = TextPrimary,
                    fontSize = TextSize.body,
                    lineHeight = 20.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (hit.line != null) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = ":${hit.line}",
                        color = TextMuted,
                        fontSize = TextSize.caption,
                        fontFamily = MonoFont,
                        maxLines = 1,
                    )
                }
            }
            if (relPath != hit.name) {
                Text(
                    text = relPath,
                    color = TextMuted,
                    fontSize = TextSize.caption,
                    lineHeight = 16.sp,
                    fontFamily = MonoFont,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (hit.preview.isNotEmpty()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = hit.preview,
                    color = TextSecondary,
                    fontSize = TextSize.caption,
                    lineHeight = 17.sp,
                    fontFamily = MonoFont,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun ExplorerEditorPane(
    daemonUrl: String,
    daemonToken: String,
    projectRoot: String,
    openTabs: List<OpenEditorTab>,
    activeTab: OpenEditorTab?,
    savingTabPath: String?,
    onSelectTab: (String) -> Unit,
    onCloseTab: (OpenEditorTab) -> Unit,
    onTextChanged: (OpenEditorTab, String) -> Unit,
    onToggleMarkdownPreview: (OpenEditorTab) -> Unit,
    onToggleForceTextEditor: (OpenEditorTab) -> Unit,
    onSaveTab: (OpenEditorTab) -> Unit,
    onReloadTab: (OpenEditorTab) -> Unit,
    onAskAgent: (OpenEditorTab) -> Unit,
    onOpenTerminalHere: (OpenEditorTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.background(ObsidianBg)) {
        if (openTabs.isEmpty() || activeTab == null) {
            EmptyState(
                title = "Chọn một tệp để xem",
                icon = Ic.FILE,
                modifier = Modifier.fillMaxSize(),
            )
            return
        }

        // Thanh Tab các tệp đang mở
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            openTabs.forEach { tab ->
                EditorTabChip(
                    name = tab.name,
                    selected = tab.path == activeTab.path,
                    dirty = tab.isDirty,
                    onSelect = { onSelectTab(tab.path) },
                    onClose = { onCloseTab(tab) },
                )
            }
        }

        // Tài liệu rich đã tải: thanh công cụ của trình xem thay cho đầu tệp (nút "Hỏi agent" qua extraControls)
        if (!activeTab.isRichDocument || activeTab.loading || activeTab.error != null) {
            // Đầu tệp đang mở: tên + đường dẫn, xem trước MD, hỏi agent, Lưu (Ctrl+S)
            val relPath = activeTab.path.removePrefix(projectRoot).trimStart('/').ifEmpty { activeTab.path }
            val isSaving = savingTabPath == activeTab.path
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 12.dp, top = 2.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = activeTab.name,
                            color = TextPrimary,
                            fontSize = TextSize.body,
                            lineHeight = 20.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (activeTab.isDirty) {
                            Spacer(Modifier.width(8.dp))
                            Badge(text = "Chưa lưu", color = StatusAmber)
                        }
                    }
                    Text(
                        text = "$relPath · ${formatByteSize(activeTab.size)}",
                        color = TextMuted,
                        fontSize = TextSize.caption,
                        lineHeight = 16.sp,
                        fontFamily = MonoFont,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Spacer(Modifier.width(8.dp))

                if ((activeTab.extension == "csv" || activeTab.extension == "tsv") && activeTab.forceTextEditor) {
                    AppButton(
                        label = "Xem dạng bảng",
                        onClick = { onToggleForceTextEditor(activeTab) },
                        kind = ButtonKind.Ghost,
                        compact = true,
                    )
                }

                if (activeTab.isMarkdown && activeTab.encoding == "utf8") {
                    AppIconButton(
                        icon = Ic.EYE,
                        onClick = { onToggleMarkdownPreview(activeTab) },
                        size = 40.dp,
                        selected = activeTab.markdownPreview,
                        contentDescription = if (activeTab.markdownPreview) "Sửa Markdown" else "Xem trước Markdown",
                    )
                }

                AppButton(
                    label = "Hỏi agent",
                    onClick = { onAskAgent(activeTab) },
                    kind = ButtonKind.Ghost,
                    icon = Ic.CHAT,
                    compact = true,
                )

                if (activeTab.encoding == "utf8" && !activeTab.isImage && !activeTab.isRichDocument) {
                    Spacer(Modifier.width(6.dp))
                    AppButton(
                        label = "Lưu",
                        onClick = { onSaveTab(activeTab) },
                        kind = ButtonKind.Primary,
                        enabled = activeTab.isDirty,
                        compact = true,
                        loading = isSaving,
                    )
                }
            }
            HDivider()
        }

        // Nội dung Tab
        when {
            activeTab.loading -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    InlineProgress("Đang mở ${activeTab.name}…")
                }
            }

            activeTab.error != null -> {
                EmptyState(
                    title = "Không mở được ${activeTab.name}",
                    hint = activeTab.error,
                    icon = Ic.ALERT,
                    modifier = Modifier.fillMaxSize(),
                    action = {
                        AppButton(
                            label = "Thử lại",
                            onClick = { onReloadTab(activeTab) },
                            icon = Ic.REFRESH,
                        )
                    },
                )
            }

            activeTab.isRichDocument -> {
                DocumentViewerPane(
                    daemonUrl = daemonUrl,
                    daemonToken = daemonToken,
                    projectRoot = projectRoot,
                    tab = activeTab,
                    onReload = { onReloadTab(activeTab) },
                    onSwitchToTextEditor = if (activeTab.extension in setOf("csv", "tsv")) {
                        { onToggleForceTextEditor(activeTab) }
                    } else {
                        null
                    },
                    extraControls = {
                        AppButton(
                            label = "Hỏi agent",
                            onClick = { onAskAgent(activeTab) },
                            kind = ButtonKind.Ghost,
                            icon = Ic.CHAT,
                            compact = true,
                        )
                    },
                )
            }

            activeTab.encoding == "binary" -> {
                BinaryFilePlaceholder(
                    tab = activeTab,
                    onOpenTerminalHere = { onOpenTerminalHere(activeTab) },
                    onAskAgent = { onAskAgent(activeTab) },
                )
            }

            activeTab.isMarkdown && activeTab.markdownPreview -> {
                MarkdownPreviewContent(markdown = activeTab.currentText)
            }

            else -> {
                MonospaceCodeEditor(
                    tab = activeTab,
                    onTextChanged = { updated -> onTextChanged(activeTab, updated) },
                )
            }
        }
    }
}

/** Tab của một tệp đang mở: tên, chấm báo chưa lưu (TalkBack đọc "Chưa lưu"), nút đóng. */
@Composable
private fun EditorTabChip(
    name: String,
    selected: Boolean,
    dirty: Boolean,
    onSelect: () -> Unit,
    onClose: () -> Unit,
) {
    Row(
        modifier = Modifier
            .height(40.dp)
            .clip(RoundedCornerShape(Radius.sm))
            .background(if (selected) ElevatedSurface else Color.Transparent)
            .clickable(onClick = onSelect)
            // Chấm vàng chỉ là hình: TalkBack đọc thêm "Chưa lưu"
            .semantics { if (dirty) stateDescription = "Chưa lưu" }
            .padding(start = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = name,
            color = if (selected) TextPrimary else TextSecondary,
            fontSize = TextSize.body,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            maxLines = 1,
            softWrap = false,
        )
        if (dirty) {
            Spacer(Modifier.width(6.dp))
            StatusDot(StatusAmber, size = 6.dp)
        }
        AppIconButton(
            icon = Ic.CLOSE,
            onClick = onClose,
            tint = TextMuted,
            size = 40.dp,
            iconSize = 14.dp,
            contentDescription = if (dirty) "Đóng $name (chưa lưu)" else "Đóng $name",
        )
    }
}

@Composable
private fun MonospaceCodeEditor(
    tab: OpenEditorTab,
    onTextChanged: (String) -> Unit,
) {
    val verticalScroll = rememberScrollState()
    val horizontalScroll = rememberScrollState()
    val palette = AppThemeState.palette

    val lineCount = remember(tab.currentText) {
        var count = 1
        val text = tab.currentText
        for (i in text.indices) {
            if (text[i] == '\n') count++
        }
        count
    }

    val lineNumbersString = remember(lineCount) {
        val sb = StringBuilder(lineCount * 4)
        for (i in 1..lineCount) {
            sb.append(i)
            if (i < lineCount) sb.append('\n')
        }
        sb.toString()
    }

    // Màu cú pháp theo bộ màu đang dùng; tô trực tiếp khi gõ chỉ tới 20k ký tự để gõ không giật.
    val syntax = syntaxColors(palette)
    val syntaxVisualTransformation = remember(tab.extension, syntax) {
        SimpleSyntaxVisualTransformation(
            ext = tab.extension,
            isDark = palette.isDark,
            colors = syntax,
            maxChars = LIVE_HIGHLIGHT_MAX_CHARS,
        )
    }

    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(CodeSurface),
    ) {
        // Cột số dòng (Line Numbers Gutter) cuộn đồng bộ với vùng soạn thảo
        Box(
            modifier = Modifier
                .width(52.dp)
                .fillMaxHeight()
                .verticalScroll(verticalScroll)
                .padding(vertical = 12.dp, horizontal = 8.dp),
            contentAlignment = Alignment.TopEnd,
        ) {
            Text(
                text = lineNumbersString,
                color = TextMuted,
                fontSize = TextSize.body,
                lineHeight = 20.sp,
                fontFamily = MonoFont,
                style = AppTextStyle.copy(fontFeatureSettings = "tnum"),
            )
        }

        // Vùng soạn thảo mã nguồn
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .verticalScroll(verticalScroll)
                .horizontalScroll(horizontalScroll)
                .padding(start = 8.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
        ) {
            BasicTextField(
                value = tab.currentText,
                onValueChange = onTextChanged,
                visualTransformation = syntaxVisualTransformation,
                textStyle = AppTextStyle.copy(
                    color = TextPrimary,
                    fontSize = TextSize.body,
                    lineHeight = 20.sp,
                    fontFamily = MonoFont,
                ),
                cursorBrush = SolidColor(ClaudeAmber),
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(min = 600.dp),
            )
        }
    }
}

@Composable
private fun MarkdownPreviewContent(markdown: String) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBg)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 16.dp),
    ) {
        MarkdownText(
            markdown = markdown,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun BinaryFilePlaceholder(
    tab: OpenEditorTab,
    onOpenTerminalHere: () -> Unit,
    onAskAgent: () -> Unit,
) {
    EmptyState(
        title = "Không xem được ${tab.name}",
        hint = "Tệp nhị phân hoặc lớn hơn 2 MB · ${formatByteSize(tab.size)}",
        icon = Ic.FILE,
        modifier = Modifier.fillMaxSize(),
        action = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppButton(
                    label = "Mở trong Terminal",
                    onClick = onOpenTerminalHere,
                    kind = ButtonKind.Ghost,
                )
                AppButton(
                    label = "Hỏi agent",
                    onClick = onAskAgent,
                    icon = Ic.CHAT,
                )
            }
        },
    )
}

// ───────────────────────────── Các hộp thoại của Tệp ─────────────────────────────

/**
 * Đường dẫn nằm sát dưới tiêu đề hộp thoại. AppDialog để sẵn 16dp sau tiêu đề,
 * nên dòng này tự kéo lên 12dp; `badge` là nhãn trạng thái đứng trước đường dẫn.
 */
@Composable
private fun DialogPathLine(
    path: String,
    badge: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints)
                val lift = 12.dp.roundToPx()
                layout(placeable.width, (placeable.height - lift).coerceAtLeast(0)) {
                    placeable.place(0, -lift)
                }
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (badge != null) {
            badge()
            Spacer(Modifier.width(8.dp))
        }
        Text(
            text = path,
            color = TextMuted,
            fontSize = TextSize.caption,
            lineHeight = 16.sp,
            fontFamily = MonoFont,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

/** Các mục trong menu ⋮ của một tệp/thư mục (nằm trong `AppMenu` của `TreeRow`). */
@Composable
private fun FileContextMenuItems(
    entry: FileTreeEntry,
    onNewFile: () -> Unit,
    onNewFolder: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onCopyPath: () -> Unit,
    onOpenInTerminal: () -> Unit,
    onAskAgent: () -> Unit,
) {
    MenuRow("Tạo tệp", onClick = onNewFile, icon = Ic.FILE_PLUS)
    MenuRow("Tạo thư mục", onClick = onNewFolder, icon = Ic.FOLDER_PLUS)
    MenuRow("Đổi tên", onClick = onRename, icon = Ic.EDIT)
    MenuRow("Chép đường dẫn", onClick = onCopyPath, icon = Ic.COPY)
    MenuRow("Mở trong Terminal", onClick = onOpenInTerminal, icon = Ic.TERMINAL)
    MenuRow(
        label = if (entry.type == "dir") "Hỏi agent về thư mục này" else "Hỏi agent về tệp này",
        onClick = onAskAgent,
        icon = Ic.CHAT,
    )
    MenuRow("Xoá", onClick = onDelete, icon = Ic.TRASH, tint = DangerRed)
}

@Composable
private fun DeleteFileStep1Dialog(
    entry: FileTreeEntry,
    onMoveToTrash: () -> Unit,
    onRequestPermanentDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    AppDialog(
        title = "Xoá \"${entry.name}\"?",
        onDismiss = onDismiss,
        actions = {
            AppButton("Huỷ", onClick = onDismiss, kind = ButtonKind.Ghost)
            AppButton("Chuyển vào thùng rác", onClick = onMoveToTrash, kind = ButtonKind.Primary)
        },
    ) {
        DialogPathLine(entry.path)
        Spacer(Modifier.height(12.dp))
        Text(
            text = "Thùng rác là thư mục .turbo-trash của dự án, có thể lấy lại từ đó.",
            color = TextSecondary,
            fontSize = TextSize.body,
            lineHeight = 21.sp,
        )
        Spacer(Modifier.height(8.dp))
        // Đường xoá hẳn: nút chữ phụ, tách khỏi hàng nút chính (vẫn hỏi lại lần nữa)
        AppButton(
            label = "Xoá vĩnh viễn…",
            onClick = onRequestPermanentDelete,
            kind = ButtonKind.Ghost,
            compact = true,
        )
    }
}

@Composable
private fun CloseDirtyTabDialog(
    tab: OpenEditorTab,
    saving: Boolean,
    onSaveAndClose: () -> Unit,
    onDiscard: () -> Unit,
    onDismiss: () -> Unit,
) {
    AppDialog(
        title = "Đóng \"${tab.name}\" khi chưa lưu?",
        onDismiss = onDismiss,
        actions = {
            AppButton("Huỷ", onClick = onDismiss, kind = ButtonKind.Ghost)
            AppButton("Bỏ thay đổi", onClick = onDiscard, kind = ButtonKind.Danger)
            AppButton("Lưu rồi đóng", onClick = onSaveAndClose, kind = ButtonKind.Primary, loading = saving)
        },
    ) {
        DialogPathLine(tab.path, badge = { Badge(text = "Chưa lưu", color = StatusAmber) })
        Spacer(Modifier.height(12.dp))
        Text(
            text = "Bỏ thay đổi sẽ mất phần bạn vừa sửa trong tệp này.",
            color = TextSecondary,
            fontSize = TextSize.body,
            lineHeight = 21.sp,
        )
    }
}

@Composable
private fun FileConflict409Dialog(
    tab: OpenEditorTab,
    onReloadFromDisk: () -> Unit,
    onForceOverwrite: () -> Unit,
    onDismiss: () -> Unit,
) {
    AppDialog(
        title = "Tệp đã đổi trên đĩa",
        onDismiss = onDismiss,
        actions = {
            AppButton("Huỷ", onClick = onDismiss, kind = ButtonKind.Ghost)
            AppButton("Ghi đè", onClick = onForceOverwrite, kind = ButtonKind.Danger)
            AppButton("Tải lại từ đĩa", onClick = onReloadFromDisk, kind = ButtonKind.Primary)
        },
    ) {
        DialogPathLine(tab.path, badge = { Badge(text = "Xung đột", color = StatusAmber) })
        Spacer(Modifier.height(12.dp))
        Text(
            text = "\"${tab.name}\" đã bị agent hoặc tiến trình khác sửa sau khi bạn mở. " +
                "Tải lại sẽ bỏ phần bạn đang sửa; ghi đè sẽ thay bản trên đĩa bằng bản đang sửa.",
            color = TextSecondary,
            fontSize = TextSize.body,
            lineHeight = 21.sp,
        )
    }
}

@Composable
fun ProjectQuickSwitchDialog(
    currentProjectPath: String,
    projects: List<ProjectItem>,
    onSelectProject: (String) -> Unit,
    onBrowseFolder: () -> Unit,
    onDismiss: () -> Unit,
) {
    AppDialog(
        title = "Chuyển dự án",
        onDismiss = onDismiss,
        subtitle = "Áp dụng cho Chat, Tệp, Git và Terminal",
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 364.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            if (projects.isEmpty()) {
                Text(
                    text = "Chưa có dự án đã lưu",
                    color = TextMuted,
                    fontSize = TextSize.body,
                    lineHeight = 20.sp,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                )
            }
            projects.forEach { proj ->
                ProjectPathRow(
                    name = proj.name,
                    path = proj.path,
                    selected = proj.path == currentProjectPath,
                    onClick = { onSelectProject(proj.path) },
                )
            }
        }
        ListRow(
            title = "Chọn thư mục khác…",
            onClick = onBrowseFolder,
            icon = Ic.FOLDER_PLUS,
        )
    }
}

/** Một dự án trong danh sách chuyển nhanh: tên ở trên, đường dẫn (mono) ở dưới. */
@Composable
private fun ProjectPathRow(
    name: String,
    path: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(RoundedCornerShape(Radius.md))
            .background(if (selected) ElevatedSurface else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LineIcon(Ic.FOLDER, if (selected) TextPrimary else TextSecondary, size = 18.dp, stroke = 1.8.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = name,
                color = TextPrimary,
                fontSize = TextSize.body,
                lineHeight = 20.sp,
                fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = path,
                color = TextMuted,
                fontSize = TextSize.caption,
                lineHeight = 16.sp,
                fontFamily = MonoFont,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

// ───────────────────────────── Tô màu cú pháp (Simple Syntax Highlighting) ─────────────────────────────

fun normalizeSyntaxExtension(rawLangOrExt: String): String {
    val clean = rawLangOrExt.trim().lowercase()
        .removePrefix(".")
        .substringBefore(' ')
        .substringBefore(':')
    return when (clean) {
        "kotlin", "kt", "kts" -> "kt"
        "java" -> "java"
        "javascript", "js", "mjs", "cjs", "node" -> "js"
        "typescript", "ts" -> "ts"
        "tsx" -> "tsx"
        "jsx" -> "jsx"
        "python", "py", "python3" -> "py"
        "shell", "sh", "bash", "zsh", "console", "terminal" -> "sh"
        "json", "jsonc", "jsonl" -> "json"
        "markdown", "md", "mdx" -> "md"
        "html", "htm" -> "html"
        "xml", "svg" -> "xml"
        "css", "scss", "less" -> "css"
        "yaml", "yml" -> "yml"
        "toml", "ini" -> "toml"
        "rust", "rs" -> "rs"
        "golang", "go" -> "go"
        "c", "h" -> "c"
        "cpp", "c++", "cc", "hpp" -> "cpp"
        else -> clean
    }
}

/** Giới hạn tô màu trực tiếp trong trình sửa (mỗi phím gõ tô lại cả tệp). Khối mã tĩnh trong chat dùng 60k. */
private const val LIVE_HIGHLIGHT_MAX_CHARS = 20_000
private const val STATIC_HIGHLIGHT_MAX_CHARS = 60_000

/**
 * Tô màu khối mã (chat, xem trước). Màu lấy từ `syntaxColors()` của bộ màu đang dùng;
 * `isDark` giữ lại cho tương thích, không còn quyết định màu.
 */
fun highlightCodeSyntax(
    raw: String,
    extOrLanguage: String,
    isDark: Boolean = AppThemeState.palette.isDark,
): AnnotatedString {
    if (raw.isEmpty() || raw.length > STATIC_HIGHLIGHT_MAX_CHARS) {
        return AnnotatedString(raw)
    }
    val ext = normalizeSyntaxExtension(extOrLanguage)
    return SimpleSyntaxVisualTransformation(ext, isDark).highlightToAnnotatedString(raw)
}

/**
 * Tô màu cú pháp đơn giản theo dòng. `colors` mặc định theo bộ màu hiện tại (đạt 4.5:1 trên
 * CodeSurface ở mọi biến thể). Văn bản dài hơn `maxChars` để chữ trơn.
 */
internal class SimpleSyntaxVisualTransformation(
    private val ext: String,
    @Suppress("unused") private val isDark: Boolean,
    colors: SyntaxColors = syntaxColors(),
    private val maxChars: Int = STATIC_HIGHLIGHT_MAX_CHARS,
) : VisualTransformation {

    private val keywordColor = colors.keyword
    private val stringColor = colors.string
    private val commentColor = colors.comment
    private val numberColor = colors.number
    private val headingOrTagColor = colors.tag

    private val keywords: Set<String> = when (ext) {
        "kt", "kts", "java" -> setOf(
            "package", "import", "class", "interface", "object", "fun", "val", "var",
            "if", "else", "when", "for", "while", "do", "return", "break", "continue",
            "true", "false", "null", "private", "public", "internal", "protected",
            "override", "data", "sealed", "enum", "companion", "suspend", "inline",
            "try", "catch", "finally", "throw", "is", "in", "as", "by", "init",
        )
        "js", "mjs", "cjs", "ts", "tsx", "jsx" -> setOf(
            "import", "export", "from", "default", "function", "const", "let", "var",
            "if", "else", "switch", "case", "for", "while", "do", "return", "break",
            "continue", "true", "false", "null", "undefined", "async", "await",
            "class", "extends", "new", "this", "try", "catch", "finally", "throw",
            "typeof", "instanceof", "interface", "type", "enum",
        )
        "py" -> setOf(
            "def", "class", "import", "from", "as", "if", "elif", "else", "for",
            "while", "return", "yield", "break", "continue", "pass", "True", "False",
            "None", "and", "or", "not", "in", "is", "try", "except", "finally",
            "raise", "with", "async", "await", "lambda", "self",
        )
        "sh", "bash", "zsh" -> setOf(
            "if", "then", "else", "elif", "fi", "for", "in", "do", "done", "while",
            "case", "esac", "function", "return", "exit", "local", "export", "set",
            "echo", "cd", "pwd", "sudo", "true", "false",
        )
        "css", "scss" -> setOf(
            "color", "background", "display", "flex", "grid", "padding", "margin",
            "border", "width", "height", "font-size", "font-weight", "position",
            "top", "left", "right", "bottom", "important",
        )
        "rs", "go", "c", "cpp" -> setOf(
            "fn", "func", "let", "mut", "const", "var", "struct", "enum", "impl",
            "trait", "interface", "type", "pub", "use", "package", "import", "return",
            "if", "else", "match", "switch", "case", "for", "while", "loop", "break",
            "continue", "true", "false", "nil", "null", "void", "int", "float", "double",
            "char", "bool", "string", "defer", "go", "async", "await",
        )
        else -> emptySet()
    }

    fun highlightToAnnotatedString(raw: String): AnnotatedString {
        return buildAnnotatedString {
            append(raw)

            val useHashComment = ext in setOf("py", "sh", "bash", "zsh", "yml", "yaml", "toml")
            val useSlashComment = ext in setOf("kt", "kts", "java", "js", "mjs", "cjs", "ts", "tsx", "jsx", "css", "scss", "c", "cpp", "rs", "go")
            val isMd = ext in MarkdownExtensions
            val isHtml = ext in setOf("html", "htm", "xml", "svg")
            val isJson = ext == "json"

            var lineStart = 0
            while (lineStart < raw.length) {
                val nl = raw.indexOf('\n', lineStart)
                val lineEnd = if (nl >= 0) nl else raw.length
                highlightSingleLine(
                    raw = raw,
                    start = lineStart,
                    end = lineEnd,
                    useHashComment = useHashComment,
                    useSlashComment = useSlashComment,
                    isMd = isMd,
                    isHtml = isHtml,
                    isJson = isJson,
                )
                lineStart = lineEnd + 1
            }
        }
    }

    override fun filter(text: AnnotatedString): TransformedText {
        val raw = text.text
        if (raw.isEmpty() || raw.length > maxChars) {
            return TransformedText(text, OffsetMapping.Identity)
        }
        return TransformedText(highlightToAnnotatedString(raw), OffsetMapping.Identity)
    }

    private fun AnnotatedString.Builder.highlightSingleLine(
        raw: String,
        start: Int,
        end: Int,
        useHashComment: Boolean,
        useSlashComment: Boolean,
        isMd: Boolean,
        isHtml: Boolean,
        isJson: Boolean,
    ) {
        if (start >= end) return

        if (isMd) {
            var firstNonSpace = start
            while (firstNonSpace < end && raw[firstNonSpace] == ' ') firstNonSpace++
            if (firstNonSpace < end && raw[firstNonSpace] == '#') {
                addStyle(SpanStyle(color = headingOrTagColor, fontWeight = FontWeight.SemiBold), start, end)
                return
            }
        }

        var commentStart = -1
        var i = start
        var inQuoteChar = '\u0000'
        while (i < end) {
            val ch = raw[i]
            if (inQuoteChar != '\u0000') {
                if (ch == '\\' && i + 1 < end) {
                    i += 2
                    continue
                }
                if (ch == inQuoteChar) {
                    inQuoteChar = '\u0000'
                }
                i++
                continue
            }

            if (ch == '"' || ch == '\'' || ch == '`') {
                val q = ch
                val qStart = i
                i++
                while (i < end) {
                    if (raw[i] == '\\' && i + 1 < end) {
                        i += 2
                        continue
                    }
                    if (raw[i] == q) {
                        i++
                        break
                    }
                    i++
                }
                val isJsonKey = isJson && i < end && raw.substring(i, end).trimStart().startsWith(":")
                addStyle(
                    SpanStyle(
                        color = if (isJsonKey) headingOrTagColor else stringColor,
                        fontWeight = if (isJsonKey) FontWeight.Medium else FontWeight.Normal,
                    ),
                    qStart,
                    i,
                )
                continue
            }

            if (useHashComment && ch == '#') {
                commentStart = i
                break
            }
            if (useSlashComment && ch == '/' && i + 1 < end && raw[i + 1] == '/') {
                commentStart = i
                break
            }
            if (isHtml && ch == '<') {
                val closeTag = raw.indexOf('>', i + 1)
                if (closeTag in (i + 1) until end) {
                    addStyle(SpanStyle(color = headingOrTagColor), i, closeTag + 1)
                    i = closeTag + 1
                    continue
                }
            }

            if (ch.isLetter() || ch == '_' || ch == '@') {
                val wStart = i
                i++
                while (i < end && (raw[i].isLetterOrDigit() || raw[i] == '_' || raw[i] == '-')) {
                    i++
                }
                val word = raw.substring(wStart, i)
                if (word.startsWith("@")) {
                    addStyle(SpanStyle(color = numberColor), wStart, i)
                } else if (word in keywords || (isJson && word in setOf("true", "false", "null"))) {
                    addStyle(SpanStyle(color = keywordColor, fontWeight = FontWeight.Medium), wStart, i)
                }
                continue
            }

            if (ch.isDigit()) {
                val nStart = i
                i++
                while (i < end && (raw[i].isDigit() || raw[i] == '.' || raw[i] == 'x' || raw[i] == 'L' || raw[i] == 'f')) {
                    i++
                }
                addStyle(SpanStyle(color = numberColor), nStart, i)
                continue
            }

            i++
        }

        if (commentStart >= start) {
            addStyle(
                SpanStyle(color = commentColor, fontStyle = FontStyle.Italic),
                commentStart,
                end,
            )
        }
    }
}

fun fileIconAndTintFor(name: String, type: String): Pair<String, Color> {
    // Loại tệp phân biệt bằng hình icon; màu luôn là TextSecondary (icon đứng trần, không tô màu).
    if (type == "dir") return Ic.FOLDER to TextSecondary
    val ext = name.substringAfterLast('.', "").lowercase()
    val icon = when (ext) {
        "kt", "kts", "js", "mjs", "cjs", "ts", "tsx", "jsx", "py",
        "html", "htm", "css", "scss", "xml" -> Ic.CODE
        "sh", "bash", "zsh" -> Ic.TERMINAL
        in ImageExtensions -> Ic.IMAGE
        else -> Ic.FILE
    }
    return icon to TextSecondary
}

fun gitBadgeVisualFor(rawStatus: String): Pair<String, Color>? {
    val clean = rawStatus.trim().uppercase()
    if (clean.isEmpty()) return null
    return when {
        clean.contains("C") || clean.contains("!") || clean == "UU" -> "C" to DangerRed
        clean.contains("A") -> "A" to StatusGreen
        clean.contains("D") -> "D" to DangerRed
        clean.contains("U") || clean.contains("?") -> "U" to StatusGreen
        clean.contains("R") -> "R" to TextSecondary
        clean.contains("M") -> "M" to StatusAmber
        else -> clean.take(1) to StatusAmber
    }
}

fun formatByteSize(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    return when {
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> "${formatDecimalVi(bytes / 1024.0, 1)} KB"
        bytes < 1024L * 1024L * 1024L -> "${formatDecimalVi(bytes / (1024.0 * 1024.0), 2)} MB"
        else -> "${formatDecimalVi(bytes / (1024.0 * 1024.0 * 1024.0), 2)} GB"
    }
}
