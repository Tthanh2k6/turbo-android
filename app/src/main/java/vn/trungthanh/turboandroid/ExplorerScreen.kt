package vn.trungthanh.turboandroid

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.Dispatchers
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
    val imageBitmap: ImageBitmap? = null,
    val svgRawText: String? = null,
    val error: String? = null,
) {
    val isDirty: Boolean get() = encoding == "utf8" && !isImage && currentText != savedText
}

private data class FlatTreeNode(
    val entry: FileTreeEntry,
    val depth: Int,
    val isExpanded: Boolean,
    val isLoading: Boolean,
)

private val ImageExtensions = setOf("png", "jpg", "jpeg", "webp", "gif", "bmp", "svg", "ico")
private val MarkdownExtensions = setOf("md", "markdown", "mdx")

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

    // Trạng thái các tab đang mở
    val openTabs = remember { mutableStateListOf<OpenEditorTab>() }
    var activeTabPath by rememberSaveable { mutableStateOf<String?>(null) }
    var savingTabPath by remember { mutableStateOf<String?>(null) }

    // Thông báo & hộp thoại
    var statusNotice by remember { mutableStateOf<String?>(null) }
    var errorNotice by remember { mutableStateOf<String?>(null) }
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
                errorNotice = "Không đọc được thư mục \"$clean\": ${err.message}"
            }
        }
    }

    fun refreshExpandedTree() {
        val toReload = expandedDirs.filterValues { it }.keys.toList().ifEmpty { listOf(projectRoot) }
        toReload.forEach { dir ->
            loadDirectory(dir, forceExpand = true)
        }
    }

    // Khi đổi dự án gốc -> tải thư mục gốc mới
    LaunchedEffect(projectRoot, daemonUrl, daemonToken) {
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
                        openTabs[idx] = openTabs[idx].copy(
                            loading = false,
                            error = err.message ?: "Không đọc được tệp",
                        )
                    }
                }
            }
        }
    }

    // Nhận yêu cầu mở tệp từ CommandPalette hoặc GitScreen
    LaunchedEffect(pendingOpenFilePath) {
        if (!pendingOpenFilePath.isNullOrBlank()) {
            openFileInTab(pendingOpenFilePath)
            onConsumePendingOpenFile()
        }
    }

    fun saveTab(tab: OpenEditorTab, overrideMtime: Any? = tab.rawMtime, omitExpectedMtime: Boolean = false) {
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
                }
            }.onFailure { err ->
                errorNotice = "Lưu tệp \"${tab.name}\" thất bại: ${err.message}"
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
                errorNotice = "Tìm kiếm thất bại: ${err.message}"
            }
        }
    }

    fun copyPathToClipboard(path: String) {
        try {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("path", path))
            statusNotice = "Đã sao chép đường dẫn: $path"
        } catch (_: Exception) {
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

        Column(Modifier.fillMaxSize()) {
            // Top bar của màn Tệp
            ExplorerTopBar(
                projectName = projectName,
                projectRoot = projectRoot,
                isWide = isWide,
                showTreeOnCompact = showTreeOnCompact,
                statusNotice = statusNotice,
                onToggleTreeOnCompact = { showTreeOnCompact = !showTreeOnCompact },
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
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(DangerRed.copy(alpha = 0.14f))
                        .padding(horizontal = 16.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LineIcon(Ic.SHIELD_ALERT, DangerRed, size = 15.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = errorNotice.orEmpty(),
                        color = DangerRed,
                        fontSize = 12.sp,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = "Đóng",
                        color = TextSecondary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.clickable { errorNotice = null },
                    )
                }
                HDivider()
            }

            Row(Modifier.weight(1f).fillMaxWidth()) {
                if (isWide || showTreeOnCompact) {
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
                        onLongPressEntry = { entry ->
                            contextMenuTarget = entry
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

                if (isWide || !showTreeOnCompact) {
                    ExplorerEditorPane(
                        projectRoot = projectRoot,
                        openTabs = openTabs,
                        activeTab = activeTab,
                        savingTabPath = savingTabPath,
                        onSelectTab = { path -> activeTabPath = path },
                        onCloseTab = { tab ->
                            val idx = openTabs.indexOfFirst { it.path == tab.path }
                            if (idx >= 0) {
                                openTabs.removeAt(idx)
                                if (activeTabPath == tab.path) {
                                    activeTabPath = openTabs.getOrNull(idx.coerceAtMost(openTabs.lastIndex))?.path
                                }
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
            title = "Chọn thư mục dự án làm việc",
            confirmLabel = "Mở dự án",
            onSelectPath = { chosen ->
                showFolderPicker = false
                onSelectProjectPath(chosen)
            },
            onDismiss = { showFolderPicker = false },
        )
    }

    // ───────────────────────────── Menu thao tác trên tệp / thư mục ─────────────────────────────
    if (contextMenuTarget != null) {
        val entry = contextMenuTarget!!
        val isDir = entry.type == "dir"
        val baseDirForCreate = if (isDir) entry.path else entry.path.substringBeforeLast('/').ifEmpty { projectRoot }

        FileContextMenuDialog(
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
            onDismiss = { contextMenuTarget = null },
        )
    }

    // Tạo tệp hoặc thư mục mới
    if (createDialogTargetDir != null) {
        val targetDir = createDialogTargetDir!!
        val isFolder = createDialogType == "dir"
        TextPromptDialog(
            title = if (isFolder) "Tạo thư mục mới" else "Tạo tệp mới",
            subtitle = "Trong thư mục: $targetDir",
            initialValue = "",
            placeholder = if (isFolder) "ten-thu-muc" else " main.kt hoặc notes.md",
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
                            errorNotice = "Không tạo được \"$cleanName\": ${err.message}"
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
            placeholder = "Nhập tên mới…",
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
                            errorNotice = "Đổi tên thất bại: ${err.message}"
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
                        statusNotice = "Đã chuyển \"${target.name}\" vào .turbo-trash"
                        openTabs.removeAll { it.path == target.path || it.path.startsWith("${target.path}/") }
                        loadDirectory(parentDir, forceExpand = true)
                    }.onFailure { err ->
                        errorNotice = "Không xoá được \"${target.name}\": ${err.message}"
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
            title = "Xác nhận lần 2: Xoá vĩnh viễn?",
            message = "Bạn đang yêu cầu xoá vĩnh viễn \"${target.path}\" (permanent=true). Thao tác này KHÔNG đi qua .turbo-trash và không thể khôi phục.",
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
                        errorNotice = "Xoá vĩnh viễn thất bại: ${err.message}"
                    }
                }
            },
            onDismiss = { deleteStep2PermanentTarget = null },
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
    showTreeOnCompact: Boolean,
    statusNotice: String?,
    onToggleTreeOnCompact: () -> Unit,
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
            .height(54.dp)
            .background(PanelBg)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!isWide) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .surfaceCard(
                        radius = 9.dp,
                        bg = if (showTreeOnCompact) ClaudeAmber.copy(alpha = 0.16f) else CardSurface,
                        borderColor = if (showTreeOnCompact) ClaudeAmber.copy(alpha = 0.45f) else Hairline,
                    )
                    .clickable(onClick = onToggleTreeOnCompact),
                contentAlignment = Alignment.Center,
            ) {
                LineIcon(Ic.SIDEBAR, if (showTreeOnCompact) ClaudeAmber else TextPrimary, size = 16.dp)
            }
            Spacer(Modifier.width(8.dp))
        }

        // Chip Dự án hiện tại (đồng bộ với Chat, Git, Terminal)
        Row(
            modifier = Modifier
                .height(34.dp)
                .surfaceCard(
                    radius = 9.dp,
                    bg = CardSurface,
                    borderColor = ClaudeAmber.copy(alpha = 0.45f),
                )
                .clickable(onClick = onClickProjectChip)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LineIcon(Ic.FOLDER, ClaudeAmber, size = 15.dp)
            Spacer(Modifier.width(6.dp))
            Text(
                text = projectName,
                color = TextPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
            Spacer(Modifier.width(5.dp))
            LineIcon(Ic.CHEVRON_DOWN, TextMuted, size = 13.dp)
        }

        Spacer(Modifier.width(10.dp))

        Text(
            text = statusNotice ?: projectRoot,
            color = if (statusNotice != null) StatusGreen else TextMuted,
            fontSize = 11.5.sp,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )

        Spacer(Modifier.width(8.dp))

        // Các nút công cụ nhanh: Mới tệp, Mới thư mục, Terminal, Làm mới, Ctrl+K
        TopBarIconButton(icon = Ic.FILE_PLUS, label = "Mới tệp", onClick = onNewFileAtRoot)
        Spacer(Modifier.width(6.dp))
        TopBarIconButton(icon = Ic.FOLDER_PLUS, label = "Mới thư mục", onClick = onNewFolderAtRoot)
        Spacer(Modifier.width(6.dp))
        TopBarIconButton(icon = Ic.TERMINAL, label = "Terminal", onClick = onOpenTerminalAtRoot)
        Spacer(Modifier.width(6.dp))
        Box(
            modifier = Modifier
                .size(32.dp)
                .surfaceCard(radius = 8.dp, bg = CardSurface)
                .clickable(onClick = onRefreshTree),
            contentAlignment = Alignment.Center,
        ) {
            LineIcon(Ic.REFRESH, TextSecondary, size = 15.dp)
        }
        Spacer(Modifier.width(6.dp))
        Box(
            modifier = Modifier
                .size(32.dp)
                .surfaceCard(radius = 8.dp, bg = CardSurface)
                .clickable(onClick = onOpenCommandPalette),
            contentAlignment = Alignment.Center,
        ) {
            LineIcon(Ic.SEARCH, TextSecondary, size = 15.dp)
        }
    }
}

@Composable
private fun TopBarIconButton(
    icon: String,
    label: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .height(32.dp)
            .surfaceCard(radius = 8.dp, bg = CardSurface)
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LineIcon(icon, ClaudeAmber, size = 14.dp)
        Spacer(Modifier.width(5.dp))
        Text(
            text = label,
            color = TextPrimary,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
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
    onLongPressEntry: (FileTreeEntry) -> Unit,
    onClickSearchHit: (FileSearchHit) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .background(PanelBg)
            .padding(horizontal = 10.dp, vertical = 10.dp),
    ) {
        // Ô tìm kiếm tệp (theo tên hoặc nội dung rg)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(36.dp)
                .surfaceCard(
                    radius = 9.dp,
                    bg = CodeSurface,
                    borderColor = if (searchQuery.isNotEmpty()) ClaudeAmber.copy(alpha = 0.5f) else Hairline,
                )
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LineIcon(Ic.SEARCH, TextMuted, size = 14.dp)
            Spacer(Modifier.width(7.dp))
            Box(Modifier.weight(1f)) {
                if (searchQuery.isEmpty()) {
                    Text(
                        text = if (searchMode == "name") "Tìm tên tệp (Enter)…" else "Tìm trong nội dung (rg)…",
                        color = TextMuted,
                        fontSize = 12.sp,
                        maxLines = 1,
                    )
                }
                BasicTextField(
                    value = searchQuery,
                    onValueChange = onSearchQueryChange,
                    singleLine = true,
                    textStyle = TextStyle(
                        color = TextPrimary,
                        fontSize = 12.5.sp,
                        fontFamily = FontFamily.Monospace,
                    ),
                    cursorBrush = SolidColor(ClaudeAmber),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { onRunSearch() }),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (searchQuery.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onClearSearch),
                    contentAlignment = Alignment.Center,
                ) {
                    LineIcon(Ic.CLOSE, TextMuted, size = 12.dp)
                }
            }
        }

        Spacer(Modifier.height(6.dp))

        // Chế độ tìm kiếm: Tên tệp vs Nội dung
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            listOf("name" to "Theo tên", "content" to "Theo nội dung").forEach { (modeId, label) ->
                val active = searchMode == modeId
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(28.dp)
                        .surfaceCard(
                            radius = 7.dp,
                            bg = if (active) ClaudeAmber.copy(alpha = 0.16f) else CardSurface,
                            borderColor = if (active) ClaudeAmber.copy(alpha = 0.45f) else Hairline,
                        )
                        .clickable { onSearchModeChange(modeId) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        color = if (active) ClaudeAmber else TextSecondary,
                        fontSize = 11.sp,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                    )
                }
            }
            Box(
                modifier = Modifier
                    .height(28.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(ClaudeAmber)
                    .clickable(onClick = onRunSearch)
                    .padding(horizontal = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "Tìm",
                    color = Color(0xFF0B0C0E),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }

        Spacer(Modifier.height(8.dp))
        HDivider()
        Spacer(Modifier.height(6.dp))

        if (searching) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SpinningRing(color = ClaudeAmber, size = 14.dp)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Đang tìm kiếm trong dự án…",
                    color = TextSecondary,
                    fontSize = 12.sp,
                )
            }
        } else if (searchHits != null) {
            val hits = searchHits
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "KẾT QUẢ TÌM (${hits.size})",
                    color = ClaudeAmber,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.5.sp,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "Quay lại cây tệp",
                    color = TextSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clickable(onClick = onClearSearch),
                )
            }
            if (hits.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 28.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Không tìm thấy kết quả phù hợp",
                        color = TextMuted,
                        fontSize = 12.sp,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    items(hits, key = { "${it.path}:${it.line ?: 0}:${it.column ?: 0}:${it.preview.take(20)}" }) { hit ->
                        val relPath = hit.path.removePrefix(projectRoot).trimStart('/').ifEmpty { hit.name }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .surfaceCard(radius = 8.dp, bg = CardSurface)
                                .clickable { onClickSearchHit(hit) }
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                val (ic, tint) = fileIconAndTintFor(hit.name, hit.type)
                                LineIcon(ic, tint, size = 14.dp)
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = relPath,
                                    color = TextPrimary,
                                    fontSize = 12.sp,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                if (hit.line != null) {
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = ":${hit.line}",
                                        color = ClaudeAmber,
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }
                            if (hit.preview.isNotEmpty()) {
                                Spacer(Modifier.height(3.dp))
                                Text(
                                    text = hit.preview,
                                    color = TextSecondary,
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        } else {
            if (rootLoading && flatNodes.isEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SpinningRing(color = ClaudeAmber, size = 15.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Đang tải cây thư mục…",
                        color = TextSecondary,
                        fontSize = 12.sp,
                    )
                }
            } else if (flatNodes.isEmpty()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Thư mục trống",
                        color = TextMuted,
                        fontSize = 12.sp,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    items(flatNodes, key = { it.entry.path }) { node ->
                        val entry = node.entry
                        val isSelected = entry.path == activeFilePath
                        val isHidden = entry.name.startsWith(".")
                        val (icon, tint) = fileIconAndTintFor(entry.name, entry.type)
                        val gitBadge = gitBadgeVisualFor(entry.gitStatus)

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (isSelected) ElevatedSurface else Color.Transparent)
                                .border(
                                    1.dp,
                                    if (isSelected) ClaudeAmber.copy(alpha = 0.45f) else Color.Transparent,
                                    RoundedCornerShape(8.dp),
                                )
                                .combinedClickable(
                                    onClick = { onClickEntry(entry) },
                                    onLongClick = { onLongPressEntry(entry) },
                                )
                                .padding(
                                    start = (6 + node.depth * 14).dp,
                                    end = 6.dp,
                                    top = 6.dp,
                                    bottom = 6.dp,
                                ),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (entry.type == "dir") {
                                if (node.isLoading) {
                                    SpinningRing(color = ClaudeAmber, size = 12.dp, stroke = 1.6.dp)
                                } else {
                                    LineIcon(
                                        d = if (node.isExpanded) Ic.CHEVRON_DOWN else Ic.CHEVRON_RIGHT,
                                        color = TextMuted,
                                        size = 12.dp,
                                    )
                                }
                                Spacer(Modifier.width(4.dp))
                            } else {
                                Spacer(Modifier.width(16.dp))
                            }

                            LineIcon(
                                d = icon,
                                color = if (isHidden && entry.type != "dir") TextMuted else tint,
                                size = 15.dp,
                            )
                            Spacer(Modifier.width(7.dp))

                            Text(
                                text = if (entry.type == "symlink") "${entry.name} →" else entry.name,
                                color = when {
                                    gitBadge != null -> gitBadge.second
                                    isSelected -> TextPrimary
                                    isHidden -> TextMuted
                                    else -> TextPrimary
                                },
                                fontSize = 12.5.sp,
                                fontWeight = if (entry.type == "dir" || isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )

                            if (gitBadge != null) {
                                Spacer(Modifier.width(6.dp))
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(5.dp))
                                        .background(gitBadge.second.copy(alpha = 0.16f))
                                        .padding(horizontal = 5.dp, vertical = 1.dp),
                                ) {
                                    Text(
                                        text = gitBadge.first,
                                        color = gitBadge.second,
                                        fontSize = 10.sp,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }

                            Spacer(Modifier.width(2.dp))
                            Box(
                                modifier = Modifier
                                    .size(20.dp)
                                    .clip(RoundedCornerShape(5.dp))
                                    .clickable { onLongPressEntry(entry) },
                                contentAlignment = Alignment.Center,
                            ) {
                                LineIcon(Ic.MORE_VERT, TextMuted, size = 12.dp, stroke = 2.2.dp)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ExplorerEditorPane(
    projectRoot: String,
    openTabs: List<OpenEditorTab>,
    activeTab: OpenEditorTab?,
    savingTabPath: String?,
    onSelectTab: (String) -> Unit,
    onCloseTab: (OpenEditorTab) -> Unit,
    onTextChanged: (OpenEditorTab, String) -> Unit,
    onToggleMarkdownPreview: (OpenEditorTab) -> Unit,
    onSaveTab: (OpenEditorTab) -> Unit,
    onReloadTab: (OpenEditorTab) -> Unit,
    onAskAgent: (OpenEditorTab) -> Unit,
    onOpenTerminalHere: (OpenEditorTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.background(ObsidianBg)) {
        if (openTabs.isEmpty() || activeTab == null) {
            Box(
                modifier = Modifier.fillMaxSize().padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    modifier = Modifier
                        .widthIn(max = 460.dp)
                        .surfaceCard(bg = CardSurface)
                        .padding(22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    IconTile(Ic.CODE, ClaudeAmber, boxSize = 44.dp, radius = 12.dp, iconSize = 22.dp)
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "Chọn một tệp từ cây thư mục bên trái",
                        color = TextPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "Hỗ trợ sửa mã nguồn có đánh số dòng & tô màu cú pháp, xem trước Markdown, xem ảnh trực tiếp, phát hiện xung đột 409 khi lưu, và chạm giữ tệp để hỏi trực tiếp Agent (@path).",
                        color = TextSecondary,
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp,
                    )
                }
            }
            return
        }

        // Thanh Tab các tệp đang mở
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(40.dp)
                .background(PanelBg)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            openTabs.forEach { tab ->
                val selected = tab.path == activeTab.path
                val (ic, tint) = fileIconAndTintFor(tab.name, "file")
                Row(
                    modifier = Modifier
                        .height(32.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (selected) ElevatedSurface else CardSurface)
                        .border(
                            1.dp,
                            if (selected) ClaudeAmber.copy(alpha = 0.5f) else Hairline,
                            RoundedCornerShape(8.dp),
                        )
                        .clickable { onSelectTab(tab.path) }
                        .padding(start = 10.dp, end = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LineIcon(ic, tint, size = 13.dp)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = tab.name,
                        color = if (selected) TextPrimary else TextSecondary,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1,
                    )
                    if (tab.isDirty) {
                        Spacer(Modifier.width(5.dp))
                        StatusDot(ClaudeAmber, size = 7.dp)
                    }
                    Spacer(Modifier.width(6.dp))
                    Box(
                        modifier = Modifier
                            .size(18.dp)
                            .clip(CircleShape)
                            .clickable { onCloseTab(tab) },
                        contentAlignment = Alignment.Center,
                    ) {
                        LineIcon(Ic.CLOSE, TextMuted, size = 11.dp)
                    }
                }
            }
        }
        HDivider()

        // Thanh hành động của tệp đang mở (Breadcrumb + Xem trước MD + Hỏi Agent + Lưu Ctrl+S)
        val relPath = activeTab.path.removePrefix(projectRoot).trimStart('/').ifEmpty { activeTab.path }
        val isSaving = savingTabPath == activeTab.path
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(CardSurface)
                .padding(horizontal = 14.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = relPath,
                color = TextSecondary,
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )

            Spacer(Modifier.width(8.dp))

            Text(
                text = formatByteSize(activeTab.size),
                color = TextMuted,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                style = TextStyle(fontFeatureSettings = "tnum"),
            )

            if (activeTab.isMarkdown && activeTab.encoding == "utf8") {
                Spacer(Modifier.width(8.dp))
                Row(
                    modifier = Modifier
                        .height(30.dp)
                        .surfaceCard(
                            radius = 8.dp,
                            bg = if (activeTab.markdownPreview) ClaudeAmber.copy(alpha = 0.16f) else PanelBg,
                            borderColor = if (activeTab.markdownPreview) ClaudeAmber.copy(alpha = 0.5f) else Hairline,
                        )
                        .clickable { onToggleMarkdownPreview(activeTab) }
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LineIcon(
                        d = if (activeTab.markdownPreview) Ic.EDIT else Ic.EYE,
                        color = if (activeTab.markdownPreview) ClaudeAmber else TextSecondary,
                        size = 14.dp,
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = if (activeTab.markdownPreview) "Sửa mã" else "Xem trước",
                        color = if (activeTab.markdownPreview) ClaudeAmber else TextPrimary,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            Spacer(Modifier.width(6.dp))
            Row(
                modifier = Modifier
                    .height(30.dp)
                    .surfaceCard(radius = 8.dp, bg = PanelBg)
                    .clickable { onAskAgent(activeTab) }
                    .padding(horizontal = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LineIcon(Ic.CHAT, ClaudeAmber, size = 13.dp)
                Spacer(Modifier.width(5.dp))
                Text(
                    text = "Hỏi Agent",
                    color = TextPrimary,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            if (activeTab.encoding == "utf8" && !activeTab.isImage) {
                Spacer(Modifier.width(6.dp))
                val canSave = activeTab.isDirty && !isSaving
                Row(
                    modifier = Modifier
                        .height(30.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (canSave) ClaudeAmber else PanelBg)
                        .border(1.dp, if (canSave) ClaudeAmber else Hairline, RoundedCornerShape(8.dp))
                        .clickable(enabled = canSave) { onSaveTab(activeTab) }
                        .padding(horizontal = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (isSaving) {
                        SpinningRing(color = Color(0xFF0B0C0E), size = 13.dp, stroke = 1.8.dp)
                    } else {
                        LineIcon(
                            d = Ic.SAVE,
                            color = if (canSave) Color(0xFF0B0C0E) else TextMuted,
                            size = 13.dp,
                        )
                    }
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = if (isSaving) "Đang lưu…" else "Lưu",
                        color = if (canSave) Color(0xFF0B0C0E) else TextMuted,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
        HDivider()

        // Nội dung Tab
        when {
            activeTab.loading -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SpinningRing(color = ClaudeAmber, size = 18.dp)
                        Spacer(Modifier.width(10.dp))
                        Text("Đang nạp ${activeTab.name}…", color = TextSecondary, fontSize = 13.sp)
                    }
                }
            }

            activeTab.error != null -> {
                Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    Column(
                        modifier = Modifier
                            .widthIn(max = 420.dp)
                            .surfaceCard(bg = CardSurface, borderColor = DangerRed.copy(alpha = 0.45f))
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        LineIcon(Ic.SHIELD_ALERT, DangerRed, size = 24.dp)
                        Spacer(Modifier.height(10.dp))
                        Text(activeTab.error, color = DangerRed, fontSize = 13.sp)
                        Spacer(Modifier.height(12.dp))
                        Box(
                            modifier = Modifier
                                .height(36.dp)
                                .clip(RoundedCornerShape(9.dp))
                                .background(ClaudeAmber)
                                .clickable { onReloadTab(activeTab) }
                                .padding(horizontal = 14.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("Thử tải lại", color = Color(0xFF0B0C0E), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            activeTab.isImage -> {
                ImageViewerContent(tab = activeTab)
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

    val syntaxVisualTransformation = remember(tab.extension, palette.isDark) {
        SimpleSyntaxVisualTransformation(tab.extension, palette.isDark)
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
                .background(PanelBg)
                .verticalScroll(verticalScroll)
                .padding(vertical = 12.dp, horizontal = 8.dp),
            contentAlignment = Alignment.TopEnd,
        ) {
            Text(
                text = lineNumbersString,
                color = TextMuted,
                fontSize = 13.sp,
                lineHeight = 20.sp,
                fontFamily = FontFamily.Monospace,
                style = TextStyle(fontFeatureSettings = "tnum"),
            )
        }

        VDivider()

        // Vùng soạn thảo mã nguồn
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .verticalScroll(verticalScroll)
                .horizontalScroll(horizontalScroll)
                .padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            BasicTextField(
                value = tab.currentText,
                onValueChange = onTextChanged,
                visualTransformation = syntaxVisualTransformation,
                textStyle = TextStyle(
                    color = TextPrimary,
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                    fontFamily = FontFamily.Monospace,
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
    val lines = remember(markdown) { markdown.lines() }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBg)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        var inCodeBlock = false
        val codeBlockBuffer = mutableListOf<String>()
        var codeBlockLang = ""

        lines.forEach { rawLine ->
            val trimmed = rawLine.trim()
            if (trimmed.startsWith("```")) {
                if (!inCodeBlock) {
                    inCodeBlock = true
                    codeBlockLang = trimmed.removePrefix("```").trim()
                    codeBlockBuffer.clear()
                } else {
                    val codeContent = codeBlockBuffer.joinToString("\n")
                    val langLabel = codeBlockLang
                    inCodeBlock = false
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .surfaceCard(radius = 10.dp, bg = CodeSurface)
                            .padding(12.dp),
                    ) {
                        if (langLabel.isNotEmpty()) {
                            Text(
                                text = langLabel.uppercase(),
                                color = ClaudeAmber,
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                            )
                            Spacer(Modifier.height(4.dp))
                        }
                        Text(
                            text = codeContent,
                            color = TextPrimary,
                            fontSize = 12.5.sp,
                            lineHeight = 18.sp,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                        )
                    }
                }
            } else if (inCodeBlock) {
                codeBlockBuffer.add(rawLine)
            } else {
                when {
                    trimmed.isEmpty() -> {
                        Spacer(Modifier.height(4.dp))
                    }
                    trimmed.startsWith("# ") -> {
                        Text(
                            text = trimmed.removePrefix("# "),
                            color = TextPrimary,
                            fontSize = 21.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        HDivider()
                    }
                    trimmed.startsWith("## ") -> {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = trimmed.removePrefix("## "),
                            color = TextPrimary,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    trimmed.startsWith("### ") -> {
                        Text(
                            text = trimmed.removePrefix("### "),
                            color = ClaudeAmber,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    trimmed == "---" || trimmed == "***" -> {
                        HDivider()
                    }
                    trimmed.startsWith("> ") -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(CardSurface)
                                .padding(10.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(3.dp)
                                    .height(20.dp)
                                    .background(ClaudeAmber),
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = formatInlineMarkdown(trimmed.removePrefix("> ")),
                                color = TextSecondary,
                                fontSize = 13.5.sp,
                                fontStyle = FontStyle.Italic,
                            )
                        }
                    }
                    trimmed.startsWith("- ") || trimmed.startsWith("* ") -> {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(start = 8.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Text(
                                text = "•",
                                color = ClaudeAmber,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = formatInlineMarkdown(trimmed.substring(2)),
                                color = TextPrimary,
                                fontSize = 14.sp,
                                lineHeight = 20.sp,
                            )
                        }
                    }
                    else -> {
                        Text(
                            text = formatInlineMarkdown(rawLine),
                            color = TextPrimary,
                            fontSize = 14.sp,
                            lineHeight = 21.sp,
                        )
                    }
                }
            }
        }
    }
}

private fun formatInlineMarkdown(line: String): AnnotatedString {
    return buildAnnotatedString {
        var i = 0
        while (i < line.length) {
            if (line[i] == '`') {
                val close = line.indexOf('`', i + 1)
                if (close > i) {
                    pushStyle(
                        SpanStyle(
                            color = Color(0xFF60A5FA),
                            fontFamily = FontFamily.Monospace,
                            background = Color(0xFF1D2128),
                        ),
                    )
                    append(line.substring(i + 1, close))
                    pop()
                    i = close + 1
                    continue
                }
            } else if (i + 1 < line.length && line[i] == '*' && line[i + 1] == '*') {
                val close = line.indexOf("**", i + 2)
                if (close > i) {
                    pushStyle(SpanStyle(fontWeight = FontWeight.Bold))
                    append(line.substring(i + 2, close))
                    pop()
                    i = close + 2
                    continue
                }
            }
            append(line[i])
            i++
        }
    }
}

@Composable
private fun ImageViewerContent(tab: OpenEditorTab) {
    var scaleFactor by rememberSaveable(tab.path) { mutableFloatStateOf(1f) }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(CodeSurface)
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            val dimLabel = tab.imageBitmap?.let { "${it.width} × ${it.height} px · " }.orEmpty() +
                formatByteSize(tab.size)
            Text(
                text = dimLabel,
                color = TextMuted,
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
            )

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(0.75f to "75%", 1f to "100%", 1.5f to "150%", 2f to "200%").forEach { (factor, label) ->
                    val active = scaleFactor == factor
                    Box(
                        modifier = Modifier
                            .height(28.dp)
                            .surfaceCard(
                                radius = 7.dp,
                                bg = if (active) ClaudeAmber.copy(alpha = 0.16f) else CardSurface,
                                borderColor = if (active) ClaudeAmber.copy(alpha = 0.5f) else Hairline,
                            )
                            .clickable { scaleFactor = factor }
                            .padding(horizontal = 9.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label,
                            color = if (active) ClaudeAmber else TextSecondary,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .surfaceCard(radius = 14.dp, bg = ObsidianBg)
                .padding(16.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (tab.imageBitmap != null) {
                val bmp = tab.imageBitmap
                Image(
                    bitmap = bmp,
                    contentDescription = tab.name,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .size(
                            width = (bmp.width.coerceAtLeast(120) * scaleFactor * 0.5f).dp,
                            height = (bmp.height.coerceAtLeast(120) * scaleFactor * 0.5f).dp,
                        ),
                )
            } else if (!tab.svgRawText.isNullOrBlank()) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text(
                        text = "Tệp vector SVG (${formatByteSize(tab.size)})",
                        color = ClaudeAmber,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = tab.svgRawText,
                        color = TextSecondary,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            } else {
                Text(
                    text = "Không hiển thị được ảnh (${tab.name})",
                    color = TextMuted,
                    fontSize = 13.sp,
                )
            }
        }
    }
}

@Composable
private fun BinaryFilePlaceholder(
    tab: OpenEditorTab,
    onOpenTerminalHere: () -> Unit,
    onAskAgent: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 440.dp)
                .surfaceCard(bg = CardSurface)
                .padding(22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            IconTile(Ic.FILE, StatusAmber, boxSize = 44.dp, radius = 12.dp, iconSize = 22.dp)
            Spacer(Modifier.height(12.dp))
            Text(
                text = "${tab.name} — không mở được",
                color = TextPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "Kích thước: ${formatByteSize(tab.size)} · Tệp nhị phân hoặc vượt quá giới hạn 2 MB cho trình soạn thảo văn bản.",
                color = TextSecondary,
                fontSize = 13.sp,
                lineHeight = 19.sp,
            )
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier
                        .height(38.dp)
                        .surfaceCard(radius = 10.dp, bg = ElevatedSurface)
                        .clickable(onClick = onOpenTerminalHere)
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LineIcon(Ic.TERMINAL, ClaudeAmber, size = 15.dp)
                    Spacer(Modifier.width(6.dp))
                    Text("Mở trong Terminal", color = TextPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                }
                Row(
                    modifier = Modifier
                        .height(38.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(ClaudeAmber)
                        .clickable(onClick = onAskAgent)
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LineIcon(Ic.CHAT, Color(0xFF0B0C0E), size = 15.dp)
                    Spacer(Modifier.width(6.dp))
                    Text("Hỏi Agent về tệp này", color = Color(0xFF0B0C0E), fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

// ───────────────────────────── Các hộp thoại của Tệp ─────────────────────────────

@Composable
private fun FileContextMenuDialog(
    entry: FileTreeEntry,
    onNewFile: () -> Unit,
    onNewFolder: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onCopyPath: () -> Unit,
    onOpenInTerminal: () -> Unit,
    onAskAgent: () -> Unit,
    onDismiss: () -> Unit,
) {
    val (ic, tint) = fileIconAndTintFor(entry.name, entry.type)
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .surfaceCard(radius = 18.dp, bg = PanelBg)
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconTile(ic, tint, boxSize = 36.dp, radius = 10.dp, iconSize = 18.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = entry.name,
                        color = TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = entry.path,
                        color = TextMuted,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Spacer(Modifier.height(4.dp))

            ExplorerContextRow(Ic.FILE_PLUS, "Mới tệp", ClaudeAmber, onNewFile)
            ExplorerContextRow(Ic.FOLDER_PLUS, "Mới thư mục", ClaudeAmber, onNewFolder)
            ExplorerContextRow(Ic.EDIT, "Đổi tên", TextPrimary, onRename)
            ExplorerContextRow(Ic.COPY, "Sao chép đường dẫn", TextPrimary, onCopyPath)
            ExplorerContextRow(Ic.TERMINAL, "Mở trong Terminal", CodexGreen, onOpenInTerminal)
            ExplorerContextRow(Ic.CHAT, "Hỏi agent về tệp này (@path)", GeminiBlue, onAskAgent)
            ExplorerContextRow(Ic.TRASH, "Xoá", DangerRed, onDelete)
        }
    }
}

@Composable
private fun ExplorerContextRow(
    icon: String,
    label: String,
    tint: Color,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .surfaceCard(radius = 10.dp, bg = CardSurface)
            .clickable(onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LineIcon(icon, tint, size = 16.dp)
        Spacer(Modifier.width(11.dp))
        Text(
            text = label,
            color = tint,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun DeleteFileStep1Dialog(
    entry: FileTreeEntry,
    onMoveToTrash: () -> Unit,
    onRequestPermanentDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .surfaceCard(radius = 18.dp, bg = PanelBg)
                .padding(20.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconTile(Ic.TRASH, DangerRed, boxSize = 36.dp, radius = 10.dp, iconSize = 18.dp)
                Spacer(Modifier.width(12.dp))
                Text(
                    text = "Xoá \"${entry.name}\"?",
                    color = TextPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(10.dp))
            Text(
                text = "Theo mặc định, tệp được chuyển an toàn vào thư mục <project>/.turbo-trash/. Bạn cũng có thể chọn xoá vĩnh viễn (sẽ yêu cầu xác nhận lần 2).",
                color = TextSecondary,
                fontSize = 13.sp,
                lineHeight = 19.sp,
            )
            Spacer(Modifier.height(16.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(42.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(ClaudeAmber)
                        .clickable(onClick = onMoveToTrash),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Chuyển vào thùng rác (.turbo-trash)",
                        color = Color(0xFF0B0C0E),
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(40.dp)
                        .surfaceCard(
                            radius = 11.dp,
                            bg = DangerRed.copy(alpha = 0.14f),
                            borderColor = DangerRed.copy(alpha = 0.45f),
                        )
                        .clickable(onClick = onRequestPermanentDelete),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Xoá vĩnh viễn (Hỏi xác nhận lần 2)…",
                        color = DangerRed,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(40.dp)
                        .surfaceCard(radius = 11.dp, bg = CardSurface)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Huỷ",
                        color = TextSecondary,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

@Composable
private fun FileConflict409Dialog(
    tab: OpenEditorTab,
    onReloadFromDisk: () -> Unit,
    onForceOverwrite: () -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .surfaceCard(radius = 18.dp, bg = PanelBg)
                .padding(20.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconTile(Ic.SHIELD_ALERT, StatusAmber, boxSize = 38.dp, radius = 10.dp, iconSize = 19.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "Xung đột tệp trên đĩa (HTTP 409)",
                        color = TextPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = tab.path,
                        color = TextMuted,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Text(
                text = "Tệp \"${tab.name}\" đã bị thay đổi trên đĩa (bởi Agent hoặc tiến trình khác) kể từ lúc bạn mở trong trình soạn thảo. Hãy chọn cách xử lý:",
                color = TextSecondary,
                fontSize = 13.sp,
                lineHeight = 19.sp,
            )
            Spacer(Modifier.height(16.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(42.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(ClaudeAmber)
                        .clickable(onClick = onReloadFromDisk),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Tải lại bản mới trên đĩa (Bỏ sửa đổi hiện tại)",
                        color = Color(0xFF0B0C0E),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(42.dp)
                        .surfaceCard(
                            radius = 11.dp,
                            bg = DangerRed.copy(alpha = 0.14f),
                            borderColor = DangerRed.copy(alpha = 0.45f),
                        )
                        .clickable(onClick = onForceOverwrite),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Ghi đè bản đang sửa lên đĩa",
                        color = DangerRed,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(40.dp)
                        .surfaceCard(radius = 11.dp, bg = CardSurface)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Huỷ (Giữ nguyên màn hình để sao chép)",
                        color = TextSecondary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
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
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .surfaceCard(radius = 18.dp, bg = PanelBg)
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconTile(Ic.FOLDER, ClaudeAmber, boxSize = 36.dp, radius = 10.dp, iconSize = 18.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "Chuyển dự án làm việc",
                        color = TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "Đồng bộ giữa Chat, Tệp, Git và Terminal",
                        color = TextMuted,
                        fontSize = 11.5.sp,
                    )
                }
            }

            Spacer(Modifier.height(4.dp))

            projects.forEach { proj ->
                val selected = proj.path == currentProjectPath
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .surfaceCard(
                            radius = 10.dp,
                            bg = if (selected) ClaudeAmber.copy(alpha = 0.16f) else CardSurface,
                            borderColor = if (selected) ClaudeAmber.copy(alpha = 0.5f) else Hairline,
                        )
                        .clickable { onSelectProject(proj.path) }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LineIcon(Ic.FOLDER, if (selected) ClaudeAmber else TextSecondary, size = 16.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = proj.name,
                            color = TextPrimary,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = proj.path,
                            color = TextMuted,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (selected) {
                        LineIcon(Ic.CHECK, ClaudeAmber, size = 16.dp, stroke = 2.2.dp)
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .surfaceCard(radius = 10.dp, bg = ElevatedSurface)
                    .clickable(onClick = onBrowseFolder)
                    .padding(horizontal = 12.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                LineIcon(Ic.FOLDER_PLUS, ClaudeAmber, size = 16.dp)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Duyệt chọn thư mục khác…",
                    color = ClaudeAmber,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

// ───────────────────────────── Tô màu cú pháp (Simple Syntax Highlighting) ─────────────────────────────

private class SimpleSyntaxVisualTransformation(
    private val ext: String,
    private val isDark: Boolean,
) : VisualTransformation {

    private val keywordColor = if (isDark) Color(0xFFC084FC) else Color(0xFF7C3AED)
    private val stringColor = if (isDark) Color(0xFF34D399) else Color(0xFF059669)
    private val commentColor = if (isDark) Color(0xFF6B7280) else Color(0xFF9CA3AF)
    private val numberColor = if (isDark) Color(0xFFFBBF24) else Color(0xFFD97706)
    private val headingOrTagColor = if (isDark) Color(0xFF60A5FA) else Color(0xFF2563EB)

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
        else -> emptySet()
    }

    override fun filter(text: AnnotatedString): TransformedText {
        val raw = text.text
        if (raw.isEmpty() || raw.length > 60_000) {
            return TransformedText(text, OffsetMapping.Identity)
        }

        val annotated = buildAnnotatedString {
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
        return TransformedText(annotated, OffsetMapping.Identity)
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
                addStyle(SpanStyle(color = headingOrTagColor, fontWeight = FontWeight.Bold), start, end)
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
                        fontWeight = if (isJsonKey) FontWeight.SemiBold else FontWeight.Normal,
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
                    addStyle(SpanStyle(color = keywordColor, fontWeight = FontWeight.SemiBold), wStart, i)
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
    if (type == "dir") return Ic.FOLDER to Color(0xFFE57C48)
    val ext = name.substringAfterLast('.', "").lowercase()
    return when (ext) {
        "kt", "kts" -> Ic.CODE to Color(0xFFA78BFA)
        "js", "mjs", "cjs", "ts", "tsx", "jsx" -> Ic.CODE to Color(0xFFFBBF24)
        "py" -> Ic.CODE to Color(0xFF60A5FA)
        "json", "yml", "yaml", "toml" -> Ic.FILE to Color(0xFF34D399)
        "md", "markdown", "txt" -> Ic.FILE to Color(0xFF93C5FD)
        "sh", "bash", "zsh" -> Ic.TERMINAL to Color(0xFF2FD159)
        "html", "htm", "css", "scss", "xml" -> Ic.CODE to Color(0xFFF43F5E)
        in ImageExtensions -> Ic.IMAGE to Color(0xFF06B6D4)
        else -> Ic.FILE to Color(0xFFC2C7D0)
    }
}

fun gitBadgeVisualFor(rawStatus: String): Pair<String, Color>? {
    val clean = rawStatus.trim().uppercase()
    if (clean.isEmpty()) return null
    return when {
        clean.contains("C") || clean.contains("!") || clean == "UU" -> "C" to Color(0xFFFF3B30)
        clean.contains("A") -> "A" to Color(0xFF2FD159)
        clean.contains("D") -> "D" to Color(0xFFFF3B30)
        clean.contains("U") || clean.contains("?") -> "U" to Color(0xFF60A5FA)
        clean.contains("R") -> "R" to Color(0xFFA78BFA)
        clean.contains("M") -> "M" to Color(0xFFFFB020)
        else -> clean.take(1) to Color(0xFFFFB020)
    }
}

fun formatByteSize(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    return when {
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        bytes < 1024L * 1024L * 1024L -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
        else -> String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
    }
}
