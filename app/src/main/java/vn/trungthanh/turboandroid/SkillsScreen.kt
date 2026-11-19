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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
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
    var loading by remember { mutableStateOf(false) }
    var installing by remember { mutableStateOf(false) }
    var filterQuery by rememberSaveable { mutableStateOf("") }
    var filterAgent by rememberSaveable { mutableStateOf("all") }

    var showInstallDialog by rememberSaveable { mutableStateOf(false) }
    var confirmDeleteSkill by remember { mutableStateOf<SkillItem?>(null) }
    var errorNotice by remember { mutableStateOf<String?>(null) }
    var statusNotice by remember { mutableStateOf<String?>(null) }

    fun loadSkills() {
        loading = true
        errorNotice = null
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.fetchSkills(daemonUrl, daemonToken)
            }
            loading = false
            res.onSuccess { list ->
                skills = list
            }.onFailure { err ->
                errorNotice = "Không tải được danh sách Skill: ${err.message}"
            }
        }
    }

    LaunchedEffect(daemonUrl, daemonToken, refreshTrigger) {
        loadSkills()
    }

    fun toggleSkillEnabled(skill: SkillItem, newEnabled: Boolean) {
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
                errorNotice = "Không đổi được trạng thái ${skill.name}: ${err.message}"
                loadSkills()
            }
        }
    }

    fun installFromGitUrl(gitUrl: String) {
        val clean = gitUrl.trim()
        if (clean.isEmpty() || installing) return
        installing = true
        errorNotice = null
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.installSkill(daemonUrl, daemonToken, clean)
            }
            installing = false
            res.onSuccess { job ->
                onOpenJob(job, "Cài đặt Skill từ Git")
            }.onFailure { err ->
                errorNotice = "Không thể cài Skill từ URL: ${err.message}"
            }
        }
    }

    fun deleteSkillConfirmed(skill: SkillItem) {
        confirmDeleteSkill = null
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.deleteSkill(daemonUrl, daemonToken, skill.path)
            }
            res.onSuccess {
                statusNotice = "Đã xoá Skill: ${skill.name}"
                loadSkills()
            }.onFailure { err ->
                errorNotice = "Xoá Skill thất bại: ${err.message}"
            }
        }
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
        // Top Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(58.dp)
                .background(PanelBg)
                .padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconTile(Ic.SPARKLES, ClaudeAmber, boxSize = 36.dp, radius = 10.dp, iconSize = 18.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = "Thư viện Skill (${skills.size})",
                    color = TextPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "~/.claude/skills · ~/.codex/skills · ~/.gemini/antigravity-cli · ~/.turbo-android/skills",
                    color = TextSecondary,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Row(
                modifier = Modifier
                    .height(36.dp)
                    .surfaceCard(radius = 10.dp, bg = CardSurface)
                    .clickable(enabled = !loading) { loadSkills() }
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (loading) {
                    SpinningRing(color = ClaudeAmber, size = 14.dp)
                } else {
                    LineIcon(Ic.REFRESH, TextPrimary, size = 15.dp)
                }
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "Làm mới",
                    color = TextPrimary,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            Spacer(Modifier.width(8.dp))

            Row(
                modifier = Modifier
                    .height(36.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(ClaudeAmber)
                    .clickable(enabled = !installing) { showInstallDialog = true }
                    .padding(horizontal = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LineIcon(Ic.PLUS, Color(0xFF0B0C0E), size = 15.dp, stroke = 2.2.dp)
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "Cài từ Git URL",
                    color = Color(0xFF0B0C0E),
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        HDivider()

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Search & Filter bar
            Row(
                modifier = Modifier
                    .widthIn(max = 820.dp)
                    .fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(40.dp)
                        .surfaceCard(radius = 10.dp, bg = CardSurface)
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LineIcon(Ic.SEARCH, TextMuted, size = 15.dp)
                    Spacer(Modifier.width(8.dp))
                    Box(Modifier.weight(1f)) {
                        if (filterQuery.isEmpty()) {
                            Text(
                                text = "Lọc theo tên, mô tả hoặc đường dẫn SKILL.md…",
                                color = TextMuted,
                                fontSize = 13.sp,
                            )
                        }
                        BasicTextField(
                            value = filterQuery,
                            onValueChange = { filterQuery = it },
                            singleLine = true,
                            textStyle = TextStyle(color = TextPrimary, fontSize = 13.sp),
                            cursorBrush = SolidColor(ClaudeAmber),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }

                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val filters = listOf("all" to "Tất cả", "claude" to "Claude", "codex" to "Codex", "agy" to "Antigravity", "turbo" to "Turbo")
                    filters.forEach { (id, label) ->
                        val active = filterAgent == id
                        Box(
                            modifier = Modifier
                                .height(40.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (active) ClaudeAmber.copy(alpha = 0.16f) else CardSurface)
                                .border(
                                    1.dp,
                                    if (active) ClaudeAmber.copy(alpha = 0.5f) else Hairline,
                                    RoundedCornerShape(10.dp),
                                )
                                .clickable { filterAgent = id }
                                .padding(horizontal = 12.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = label,
                                color = if (active) ClaudeAmber else TextSecondary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }

            if (errorNotice != null) {
                Box(
                    modifier = Modifier
                        .widthIn(max = 820.dp)
                        .fillMaxWidth()
                        .surfaceCard(
                            radius = 12.dp,
                            bg = DangerRed.copy(alpha = 0.12f),
                            borderColor = DangerRed.copy(alpha = 0.45f),
                        )
                        .padding(14.dp),
                ) {
                    Text(text = errorNotice.orEmpty(), color = DangerRed, fontSize = 13.sp)
                }
            }

            if (statusNotice != null) {
                Box(
                    modifier = Modifier
                        .widthIn(max = 820.dp)
                        .fillMaxWidth()
                        .surfaceCard(
                            radius = 12.dp,
                            bg = StatusGreen.copy(alpha = 0.12f),
                            borderColor = StatusGreen.copy(alpha = 0.4f),
                        )
                        .padding(14.dp),
                ) {
                    Text(text = statusNotice.orEmpty(), color = StatusGreen, fontSize = 13.sp)
                }
            }

            if (!loading && filteredSkills.isEmpty()) {
                Column(
                    modifier = Modifier
                        .widthIn(max = 820.dp)
                        .fillMaxWidth()
                        .surfaceCard(radius = CardRadius, bg = CardSurface)
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    IconTile(Ic.SPARKLES, ClaudeAmber, boxSize = 44.dp, radius = 12.dp, iconSize = 22.dp)
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = if (skills.isEmpty()) "Chưa có Skill nào được cài đặt" else "Không tìm thấy Skill khớp bộ lọc",
                        color = TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Nhấn \"Cài từ Git URL\" để clone bộ kỹ năng mới vào ~/.claude/skills.",
                        color = TextMuted,
                        fontSize = 12.5.sp,
                    )
                }
            } else {
                filteredSkills.forEach { skill ->
                    SkillCard(
                        skill = skill,
                        onToggleEnabled = { enabled -> toggleSkillEnabled(skill, enabled) },
                        onDelete = { confirmDeleteSkill = skill },
                    )
                }
            }
        }
    }

    if (showInstallDialog) {
        TextPromptDialog(
            title = "Cài đặt Skill từ Git URL",
            subtitle = "Sẽ chạy git clone với quyền user thanh vào ~/.claude/skills/<repo>",
            initialValue = "",
            placeholder = "https://github.com/user/skill-repo.git",
            confirmLabel = "Cài đặt",
            monospace = true,
            onConfirm = { url ->
                showInstallDialog = false
                installFromGitUrl(url)
            },
            onDismiss = { showInstallDialog = false },
        )
    }

    if (confirmDeleteSkill != null) {
        val target = confirmDeleteSkill!!
        ConfirmActionDialog(
            title = "Xoá Skill \"${target.name}\"?",
            message = "Thư mục \"${target.path}\" sẽ bị xoá vĩnh viễn khỏi thiết bị.",
            confirmLabel = "Xoá Skill",
            isDanger = true,
            onConfirm = { deleteSkillConfirmed(target) },
            onDismiss = { confirmDeleteSkill = null },
        )
    }
}

@Composable
private fun SkillCard(
    skill: SkillItem,
    onToggleEnabled: (Boolean) -> Unit,
    onDelete: () -> Unit,
) {
    Column(
        modifier = Modifier
            .widthIn(max = 820.dp)
            .fillMaxWidth()
            .surfaceCard(radius = CardRadius, bg = CardSurface)
            .padding(16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconTile(
                d = Ic.SPARKLES,
                color = if (skill.enabled) ClaudeAmber else TextMuted,
                boxSize = 36.dp,
                radius = 10.dp,
                iconSize = 17.dp,
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = skill.name,
                        color = if (skill.enabled) TextPrimary else TextMuted,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.width(8.dp))
                    AgentTagChip(agentId = skill.agent, selected = skill.enabled)
                    if (!skill.enabled) {
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "(.disabled)",
                            color = TextMuted,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                }
                Spacer(Modifier.height(3.dp))
                Text(
                    text = skill.path,
                    color = TextMuted,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(10.dp))
            if (skill.readOnly) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(CodeSurface)
                        .border(1.dp, Hairline, RoundedCornerShape(6.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = "Chỉ đọc",
                        color = TextMuted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            } else {
                AppSwitch(
                    checked = skill.enabled,
                    onCheckedChange = onToggleEnabled,
                )
                Spacer(Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .surfaceCard(
                            radius = 9.dp,
                            bg = DangerRed.copy(alpha = 0.12f),
                            borderColor = DangerRed.copy(alpha = 0.35f),
                        )
                        .clickable(onClick = onDelete),
                    contentAlignment = Alignment.Center,
                ) {
                    LineIcon(Ic.TRASH, DangerRed, size = 15.dp)
                }
            }
        }

        if (skill.description.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text(
                text = skill.description,
                color = TextSecondary,
                fontSize = 13.sp,
                lineHeight = 19.sp,
            )
        }
    }
}
