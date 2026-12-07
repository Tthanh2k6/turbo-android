package vn.trungthanh.turboandroid

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SkillsScreen(
    daemonUrl: String,
    daemonToken: String,
    refreshTrigger: Int = 0,
    onOpenJob: (job: JobStatus, title: String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var skills by remember { mutableStateOf<List<SkillItem>>(emptyList()) }
    // Đã tải xong ít nhất một lần (thành công): phân biệt "chưa có dữ liệu" với "rỗng thật".
    var loaded by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var installing by remember { mutableStateOf(false) }
    var filterQuery by rememberSaveable { mutableStateOf("") }
    var filterAgent by rememberSaveable { mutableStateOf("all") }

    var showInstallDialog by rememberSaveable { mutableStateOf(false) }
    var installError by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmDeletePath by rememberSaveable { mutableStateOf<String?>(null) }
    var statusNotice by remember { mutableStateOf<String?>(null) }

    // Lỗi của từng hàng (bật/tắt, xoá): hiện ngay dưới hàng đó, có "Thử lại".
    val rowErrors = remember { mutableStateMapOf<String, String>() }
    val rowRetries = remember { mutableStateMapOf<String, () -> Unit>() }

    LaunchedEffect(statusNotice) {
        val n = statusNotice ?: return@LaunchedEffect
        delay(4000)
        if (statusNotice == n) statusNotice = null
    }

    fun loadSkills() {
        loading = true
        loadError = null
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.fetchSkills(daemonUrl, daemonToken)
            }
            loading = false
            res.onSuccess { list ->
                skills = list
                loaded = true
            }.onFailure { err ->
                loadError = "Không tải được danh sách skill: ${err.message ?: "lỗi kết nối"}"
            }
        }
    }

    LaunchedEffect(daemonUrl, daemonToken, refreshTrigger) {
        loadSkills()
    }

    fun clearRowError(path: String) {
        rowErrors.remove(path)
        rowRetries.remove(path)
    }

    fun toggleSkillEnabled(skill: SkillItem, newEnabled: Boolean) {
        val previous = skill.enabled
        clearRowError(skill.path)
        skills = skills.map {
            if (it.path == skill.path) it.copy(enabled = newEnabled) else it
        }
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.setSkillEnabled(daemonUrl, daemonToken, skill.path, newEnabled)
            }
            res.onSuccess {
                loadSkills()
            }.onFailure { err ->
                // Công tắc quay lại vị trí cũ; lỗi hiện ngay dưới hàng.
                skills = skills.map {
                    if (it.path == skill.path) it.copy(enabled = previous) else it
                }
                rowErrors[skill.path] =
                    "Không ${if (newEnabled) "bật" else "tắt"} được (${err.message ?: "lỗi kết nối"}). Đã trả lại trạng thái cũ."
                rowRetries[skill.path] = {
                    skills.firstOrNull { it.path == skill.path }?.let { toggleSkillEnabled(it, newEnabled) }
                }
            }
        }
    }

    fun installFromGitUrl(gitUrl: String) {
        val clean = gitUrl.trim()
        if (clean.isEmpty() || installing) return
        installing = true
        installError = null
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.installSkill(daemonUrl, daemonToken, clean)
            }
            installing = false
            res.onSuccess { job ->
                showInstallDialog = false
                onOpenJob(job, "Cài đặt Skill từ Git")
            }.onFailure { err ->
                // Hộp vẫn mở, giữ URL đã nhập; lỗi hiện trong hộp.
                installError = "Không cài được: ${err.message ?: "lỗi kết nối"}"
            }
        }
    }

    fun deleteSkillConfirmed(skill: SkillItem) {
        confirmDeletePath = null
        clearRowError(skill.path)
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.deleteSkill(daemonUrl, daemonToken, skill.path)
            }
            res.onSuccess {
                statusNotice = "Đã xoá skill ${skill.name}"
                loadSkills()
            }.onFailure { err ->
                rowErrors[skill.path] = "Không xoá được: ${err.message ?: "lỗi kết nối"}"
                rowRetries[skill.path] = { deleteSkillConfirmed(skill) }
            }
        }
    }

    fun openInstallDialog() {
        installError = null
        showInstallDialog = true
    }

    val filteredSkills = remember(skills, filterQuery, filterAgent) {
        val q = filterQuery.trim()
        skills.filter { s ->
            val agentMatch = filterAgent == "all" || s.agent.equals(filterAgent, ignoreCase = true)
            val textMatch = q.isEmpty() ||
                s.name.contains(q, ignoreCase = true) ||
                s.description.contains(q, ignoreCase = true) ||
                s.path.contains(q, ignoreCase = true)
            agentMatch && textMatch
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBg),
    ) {
        ScreenTopBar(
            title = "Skill",
            modifier = Modifier.padding(horizontal = 12.dp),
            subtitle = if (skills.isNotEmpty()) "${skills.size} skill đã cài" else "",
            actions = {
                if (loading) {
                    Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                        SpinningRing(color = TextSecondary, size = 16.dp)
                    }
                } else {
                    AppIconButton(Ic.REFRESH, onClick = { loadSkills() }, contentDescription = "Tải lại danh sách skill")
                }
                Spacer(Modifier.width(8.dp))
                AppButton(
                    label = "Cài từ Git",
                    onClick = { openInstallDialog() },
                    kind = ButtonKind.Primary,
                    icon = Ic.PLUS,
                    loading = installing,
                )
            },
        )
        HDivider()

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 20.dp),
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 760.dp)
                    .fillMaxWidth(),
            ) {
                // Ô tìm và bộ lọc theo agent
                AppTextField(
                    value = filterQuery,
                    onValueChange = { filterQuery = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = "Tìm theo tên, mô tả hoặc đường dẫn",
                    icon = Ic.SEARCH,
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    val filters = listOf(
                        "all" to "Tất cả",
                        "claude" to "Claude",
                        "codex" to "Codex",
                        "agy" to "Antigravity",
                        "turbo" to "Turbo Android",
                    )
                    filters.forEach { (id, label) ->
                        val count = if (id == "all") {
                            skills.size
                        } else {
                            skills.count { it.agent.equals(id, ignoreCase = true) }
                        }
                        ChoiceChip(
                            label = if (loaded) "$label ($count)" else label,
                            selected = filterAgent == id,
                            onClick = { filterAgent = id },
                        )
                    }
                }

                val err = loadError
                val status = statusNotice
                if (err != null && skills.isNotEmpty()) {
                    // Còn danh sách cũ: giữ nguyên, báo lỗi phía trên.
                    Spacer(Modifier.height(12.dp))
                    InlineNotice(
                        text = err,
                        kind = NoticeKind.Error,
                        onDismiss = { loadError = null },
                        action = {
                            AppButton(label = "Thử lại", onClick = { loadSkills() }, kind = ButtonKind.Ghost, compact = true)
                        },
                    )
                }
                if (status != null) {
                    Spacer(Modifier.height(12.dp))
                    InlineNotice(text = status, kind = NoticeKind.Success)
                }

                Spacer(Modifier.height(8.dp))

                when {
                    err != null && skills.isEmpty() -> EmptyState(
                        title = "Không tải được danh sách skill",
                        hint = err.removePrefix("Không tải được danh sách skill: "),
                        icon = Ic.INFO,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 32.dp),
                        action = {
                            AppButton(label = "Thử lại", onClick = { loadSkills() }, kind = ButtonKind.Tonal, icon = Ic.REFRESH)
                        },
                    )

                    !loaded -> Unit

                    skills.isEmpty() -> EmptyState(
                        title = "Cài skill đầu tiên từ Git",
                        hint = "Skill được clone vào ~/.claude/skills.",
                        icon = Ic.SPARKLES,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 32.dp),
                        action = {
                            AppButton(
                                label = "Cài từ Git",
                                onClick = { openInstallDialog() },
                                kind = ButtonKind.Tonal,
                                icon = Ic.PLUS,
                            )
                        },
                    )

                    filteredSkills.isEmpty() -> EmptyState(
                        title = "Không có skill khớp bộ lọc",
                        icon = Ic.SEARCH,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 32.dp),
                    )

                    else -> filteredSkills.forEachIndexed { index, skill ->
                        if (index > 0) HDivider()
                        SkillRow(
                            skill = skill,
                            rowError = rowErrors[skill.path],
                            onRetryRowError = rowRetries[skill.path],
                            onDismissRowError = { clearRowError(skill.path) },
                            onToggleEnabled = { enabled -> toggleSkillEnabled(skill, enabled) },
                            onDelete = { confirmDeletePath = skill.path },
                        )
                    }
                }
            }
        }
    }

    if (showInstallDialog) {
        InstallSkillDialog(
            installing = installing,
            error = installError,
            onInstall = { url -> installFromGitUrl(url) },
            onDismiss = {
                if (!installing) {
                    showInstallDialog = false
                    installError = null
                }
            },
        )
    }

    val deleting = confirmDeletePath?.let { p -> skills.firstOrNull { it.path == p } }
    if (deleting != null) {
        ConfirmActionDialog(
            title = "Xoá skill \"${deleting.name}\"?",
            message = "Thư mục \"${deleting.path}\" sẽ bị xoá vĩnh viễn khỏi thiết bị.",
            confirmLabel = "Xoá skill",
            isDanger = true,
            onConfirm = { deleteSkillConfirmed(deleting) },
            onDismiss = { confirmDeletePath = null },
        )
    }
}

/** Hộp cài skill: giữ mở khi đang cài, lỗi hiện trong hộp, URL không mất khi lỗi. */
@Composable
private fun InstallSkillDialog(
    installing: Boolean,
    error: String?,
    onInstall: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var url by rememberSaveable { mutableStateOf("") }
    val canInstall = url.trim().isNotEmpty() && !installing
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        delay(80L)
        runCatching { focusRequester.requestFocus() }
    }
    AppDialog(
        title = "Cài skill từ Git",
        subtitle = "Chạy git clone vào ~/.claude/skills/<repo>.",
        onDismiss = onDismiss,
        maxWidth = 520.dp,
        dismissOnOutside = false,
        actions = {
            AppButton("Huỷ", onClick = onDismiss, kind = ButtonKind.Ghost, enabled = !installing)
            AppButton(
                label = "Cài đặt",
                onClick = { if (canInstall) onInstall(url.trim()) },
                kind = ButtonKind.Primary,
                enabled = url.trim().isNotEmpty(),
                loading = installing,
            )
        },
    ) {
        AppTextField(
            value = url,
            onValueChange = { url = it },
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(focusRequester),
            label = "URL Git",
            placeholder = "https://github.com/user/skill-repo.git",
            mono = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { if (canInstall) onInstall(url.trim()) }),
        )
        if (error != null) {
            Spacer(Modifier.height(12.dp))
            InlineNotice(text = error, kind = NoticeKind.Error)
        }
    }
}

/** Một skill: hàng phẳng, các hàng ngăn nhau bằng đường kẻ. */
@Composable
private fun SkillRow(
    skill: SkillItem,
    rowError: String?,
    onRetryRowError: (() -> Unit)?,
    onDismissRowError: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onDelete: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = skill.name,
                        color = if (skill.enabled) TextPrimary else TextMuted,
                        fontSize = TextSize.body,
                        lineHeight = 20.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Spacer(Modifier.width(10.dp))
                    AgentTagChip(agentId = skill.agent, selected = skill.enabled)
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = skill.path,
                    color = TextMuted,
                    fontSize = TextSize.caption,
                    lineHeight = 17.sp,
                    fontFamily = MonoFont,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(12.dp))
            if (skill.readOnly) {
                Badge("Chỉ đọc")
            } else {
                // Nút xoá 44dp, cách công tắc 16dp để khỏi chạm nhầm.
                AppIconButton(
                    Ic.TRASH,
                    onClick = onDelete,
                    iconSize = 18.dp,
                    contentDescription = "Xoá skill ${skill.name}",
                )
                Spacer(Modifier.width(16.dp))
                AppSwitch(
                    checked = skill.enabled,
                    onCheckedChange = onToggleEnabled,
                )
            }
        }

        if (rowError != null) {
            Spacer(Modifier.height(8.dp))
            InlineNotice(
                text = rowError,
                kind = NoticeKind.Error,
                onDismiss = onDismissRowError,
                action = if (onRetryRowError != null) {
                    {
                        AppButton(label = "Thử lại", onClick = onRetryRowError, kind = ButtonKind.Ghost, compact = true)
                    }
                } else {
                    null
                },
            )
        }

        if (skill.description.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            ExpandableText(text = skill.description, stateKey = skill.path)
        }
    }
}

