package vn.trungthanh.turboandroid

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

data class SettingsHubSection(
    val id: String,
    val label: String,
    val subtitle: String,
    val icon: String,
    val group: String, // "workspace" | "system"
)

// Bảng màu (lucide "palette"): rõ nghĩa "Giao diện" hơn SLIDERS (đọc như bộ lọc).
private const val PaletteIcon =
    "M12 2a10 10 0 0 0 0 20c.93 0 1.65-.75 1.65-1.69 0-.44-.18-.84-.44-1.13-.29-.29-.44-.65-.44-1.13" +
        "a1.64 1.64 0 0 1 1.67-1.67h2c3.05 0 5.55-2.5 5.55-5.55C21.97 6.01 17.46 2 12 2z" +
        " M13.5 6.5h.01 M17.5 10.5h.01 M8.5 7.5h.01 M6.5 12.5h.01"

val SettingsHubSections = listOf(
    SettingsHubSection("agents", "Agent", "Claude, Codex, Antigravity, OpenCode", Ic.BOT, "workspace"),
    SettingsHubSection("schedules", "Lịch chạy", "Hẹn giờ, cron, cổng hạn mức", Ic.CLOCK, "workspace"),
    SettingsHubSection("mcp", "MCP", "Máy chủ công cụ", Ic.PLUG, "workspace"),
    SettingsHubSection("skills", "Skill", "Kỹ năng SKILL.md", Ic.SPARKLES, "workspace"),
    SettingsHubSection("plugins", "Plugin", "Tiện ích mở rộng, marketplace", Ic.PUZZLE, "workspace"),
    SettingsHubSection("github", "GitHub", "Tài khoản gh và định danh Git", Ic.GIT_BRANCH, "workspace"),
    SettingsHubSection("appearance", "Giao diện", "Bảng màu, màu nhấn, cỡ chữ", PaletteIcon, "system"),
    SettingsHubSection("safety", "An toàn", "Chế độ phê duyệt", Ic.SHIELD_ALERT, "system"),
    SettingsHubSection("browser", "Trình duyệt", "Agent điều khiển Chrome, Brave", Ic.GLOBE, "system"),
    SettingsHubSection("notifications", "Thông báo", "Báo hoàn tất, nút Dừng nổi", Ic.BELL, "system"),
    SettingsHubSection("connection", "Kết nối", "Daemon và token", Ic.KEY, "system"),
    SettingsHubSection("about", "Giới thiệu", "Phiên bản ứng dụng, daemon, CLI", Ic.INFO, "system"),
)


@Composable
fun SettingsHubScreen(
    selectedTabId: String,
    onSelectTab: (String) -> Unit,
    daemonUrl: String,
    daemonToken: String,
    tokenFilePath: String,
    healthStatus: HealthStatus?,
    agentDetails: List<AgentDetail>,
    loadingAgents: Boolean,
    selectedDefaultAgentId: String,
    checkingHealth: Boolean,
    canDrawOverlays: Boolean,
    themeSettings: AppThemeSettings,
    daemonSettings: DaemonSettings,
    jobRefreshCounter: Int,
    selectedProjectPath: String = "/home/thanh",
    activeSessionId: String? = null,
    sessions: List<SessionSummary> = emptyList(),
    projects: List<ProjectItem> = emptyList(),
    onOpenSession: (String) -> Unit = {},
    onBackToChat: (() -> Unit)? = null,
    onRefreshAgents: () -> Unit,
    onAgentsUpdated: (List<AgentDetail>) -> Unit,
    onSelectDefaultAgent: (String) -> Unit,
    onStartSessionWithAgent: (agentId: String, model: String) -> Unit,
    onOpenJob: (job: JobStatus, title: String) -> Unit,
    onUpdateThemeSettings: (AppThemeSettings) -> Unit,
    onUpdateDaemonSettings: (DaemonSettings) -> Unit,
    onOpenOverlayPermission: () -> Unit,
    onSaveAndCheckHealth: (url: String, token: String) -> Unit,
    onReloadFileToken: () -> String,
    sidePanelCollapsed: Boolean = false,
    onToggleSidePanel: (() -> Unit)? = null,
) {
    val activeSectionId = SettingsHubSections.firstOrNull { it.id == selectedTabId }?.id ?: "agents"

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBg),
    ) {
        val isWide = maxWidth >= 660.dp

        if (isWide) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .animateContentSize(animationSpec = tween(180)),
            ) {
                AnimatedVisibility(
                    visible = !sidePanelCollapsed,
                    enter = expandHorizontally(animationSpec = tween(180)) + fadeIn(animationSpec = tween(180)),
                    exit = shrinkHorizontally(animationSpec = tween(180)) + fadeOut(animationSpec = tween(180)),
                ) {
                    Row(Modifier.fillMaxHeight()) {
                        SettingsHubSidebar(
                            activeSectionId = activeSectionId,
                            connectionLost = healthStatus != null && !healthStatus.ok,
                            onSelectSection = onSelectTab,
                            modifier = Modifier
                                .width(248.dp)
                                .fillMaxHeight(),
                        )
                        VDivider()
                    }
                }
                // Bảng bên đang thu: giữ một cột hẹp có nút mở lại ngay cạnh trang chi tiết.
                if (sidePanelCollapsed && onToggleSidePanel != null) {
                    Box(
                        modifier = Modifier
                            .width(52.dp)
                            .height(60.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        AppIconButton(
                            icon = Ic.SIDEBAR,
                            onClick = onToggleSidePanel,
                            contentDescription = "Hiện danh sách cài đặt",
                        )
                    }
                }
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    SettingsHubDetailPane(
                        activeSectionId = activeSectionId,
                        daemonUrl = daemonUrl,
                        daemonToken = daemonToken,
                        tokenFilePath = tokenFilePath,
                        healthStatus = healthStatus,
                        agentDetails = agentDetails,
                        loadingAgents = loadingAgents,
                        selectedDefaultAgentId = selectedDefaultAgentId,
                        checkingHealth = checkingHealth,
                        canDrawOverlays = canDrawOverlays,
                        themeSettings = themeSettings,
                        daemonSettings = daemonSettings,
                        jobRefreshCounter = jobRefreshCounter,
                        selectedProjectPath = selectedProjectPath,
                        activeSessionId = activeSessionId,
                        sessions = sessions,
                        projects = projects,
                        onOpenSession = onOpenSession,
                        onBackToChat = onBackToChat,
                        onRefreshAgents = onRefreshAgents,
                        onAgentsUpdated = onAgentsUpdated,
                        onSelectDefaultAgent = onSelectDefaultAgent,
                        onStartSessionWithAgent = onStartSessionWithAgent,
                        onOpenJob = onOpenJob,
                        onUpdateThemeSettings = onUpdateThemeSettings,
                        onUpdateDaemonSettings = onUpdateDaemonSettings,
                        onOpenOverlayPermission = onOpenOverlayPermission,
                        onSaveAndCheckHealth = onSaveAndCheckHealth,
                        onReloadFileToken = onReloadFileToken,
                    )
                }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                SettingsHubCompactTopTabs(
                    activeSectionId = activeSectionId,
                    onSelectSection = onSelectTab,
                )
                HDivider()
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    SettingsHubDetailPane(
                        activeSectionId = activeSectionId,
                        daemonUrl = daemonUrl,
                        daemonToken = daemonToken,
                        tokenFilePath = tokenFilePath,
                        healthStatus = healthStatus,
                        agentDetails = agentDetails,
                        loadingAgents = loadingAgents,
                        selectedDefaultAgentId = selectedDefaultAgentId,
                        checkingHealth = checkingHealth,
                        canDrawOverlays = canDrawOverlays,
                        themeSettings = themeSettings,
                        daemonSettings = daemonSettings,
                        jobRefreshCounter = jobRefreshCounter,
                        selectedProjectPath = selectedProjectPath,
                        activeSessionId = activeSessionId,
                        sessions = sessions,
                        projects = projects,
                        onOpenSession = onOpenSession,
                        onBackToChat = onBackToChat,
                        onRefreshAgents = onRefreshAgents,
                        onAgentsUpdated = onAgentsUpdated,
                        onSelectDefaultAgent = onSelectDefaultAgent,
                        onStartSessionWithAgent = onStartSessionWithAgent,
                        onOpenJob = onOpenJob,
                        onUpdateThemeSettings = onUpdateThemeSettings,
                        onUpdateDaemonSettings = onUpdateDaemonSettings,
                        onOpenOverlayPermission = onOpenOverlayPermission,
                        onSaveAndCheckHealth = onSaveAndCheckHealth,
                        onReloadFileToken = onReloadFileToken,
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsHubSidebar(
    activeSectionId: String,
    connectionLost: Boolean,
    onSelectSection: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val workspaceItems = SettingsHubSections.filter { it.group == "workspace" }
    val systemItems = SettingsHubSections.filter { it.group == "system" }

    Column(
        modifier = modifier
            .background(PanelBg)
            .padding(horizontal = 12.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(60.dp)
                .padding(horizontal = 10.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Text(
                text = "Cài đặt",
                color = TextPrimary,
                fontSize = TextSize.body,
                lineHeight = 20.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            SectionHeader("Agent và tích hợp", Modifier.padding(horizontal = 10.dp))
            workspaceItems.forEach { sec ->
                SettingsHubNavRow(
                    section = sec,
                    selected = activeSectionId == sec.id,
                    statusBadge = null,
                    onClick = { onSelectSection(sec.id) },
                )
            }

            Spacer(Modifier.height(12.dp))

            SectionHeader("Hệ thống", Modifier.padding(horizontal = 10.dp))
            systemItems.forEach { sec ->
                SettingsHubNavRow(
                    section = sec,
                    selected = activeSectionId == sec.id,
                    statusBadge = if (sec.id == "connection" && connectionLost) "Mất kết nối" else null,
                    onClick = { onSelectSection(sec.id) },
                )
            }
        }
    }
}

@Composable
private fun SettingsHubNavRow(
    section: SettingsHubSection,
    selected: Boolean,
    statusBadge: String?,
    onClick: () -> Unit,
) {
    ListRow(
        title = section.label,
        onClick = onClick,
        icon = section.icon,
        selected = selected,
        trailing = if (statusBadge != null) {
            { Badge(statusBadge, color = DangerRed) }
        } else {
            null
        },
    )
}

@Composable
private fun SettingsHubCompactTopTabs(
    activeSectionId: String,
    onSelectSection: (String) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(PanelBg)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 8.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SettingsHubSections.forEach { sec ->
            ChoiceChip(
                label = sec.label,
                selected = activeSectionId == sec.id,
                onClick = { onSelectSection(sec.id) },
                icon = sec.icon,
            )
        }
    }
}

@Composable
private fun SettingsHubDetailPane(
    activeSectionId: String,
    daemonUrl: String,
    daemonToken: String,
    tokenFilePath: String,
    healthStatus: HealthStatus?,
    agentDetails: List<AgentDetail>,
    loadingAgents: Boolean,
    selectedDefaultAgentId: String,
    checkingHealth: Boolean,
    canDrawOverlays: Boolean,
    themeSettings: AppThemeSettings,
    daemonSettings: DaemonSettings,
    jobRefreshCounter: Int,
    selectedProjectPath: String = "/home/thanh",
    activeSessionId: String? = null,
    sessions: List<SessionSummary> = emptyList(),
    projects: List<ProjectItem> = emptyList(),
    onOpenSession: (String) -> Unit = {},
    onBackToChat: (() -> Unit)? = null,
    onRefreshAgents: () -> Unit,
    onAgentsUpdated: (List<AgentDetail>) -> Unit,
    onSelectDefaultAgent: (String) -> Unit,
    onStartSessionWithAgent: (agentId: String, model: String) -> Unit,
    onOpenJob: (job: JobStatus, title: String) -> Unit,
    onUpdateThemeSettings: (AppThemeSettings) -> Unit,
    onUpdateDaemonSettings: (DaemonSettings) -> Unit,
    onOpenOverlayPermission: () -> Unit,
    onSaveAndCheckHealth: (url: String, token: String) -> Unit,
    onReloadFileToken: () -> String,
) {
    // Đổi mục trong hub vẫn giữ trạng thái rememberSaveable của từng mục (bộ lọc, ô đang nhập).
    val sectionStateHolder = rememberSaveableStateHolder()
    sectionStateHolder.SaveableStateProvider(activeSectionId) {
    when (activeSectionId) {
        "agents" -> AgentsScreen(
            daemonUrl = daemonUrl,
            daemonToken = daemonToken,
            agents = agentDetails,
            loading = loadingAgents,
            selectedDefaultAgentId = selectedDefaultAgentId,
            daemonSettings = daemonSettings,
            onUpdateDaemonSettings = onUpdateDaemonSettings,
            onRefresh = onRefreshAgents,
            onAgentsUpdated = onAgentsUpdated,
            onSelectDefaultAgent = onSelectDefaultAgent,
            onStartSessionWithAgent = onStartSessionWithAgent,
            onOpenJob = onOpenJob,
        )

        "schedules" -> SchedulesScreen(
            daemonUrl = daemonUrl,
            daemonToken = daemonToken,
            selectedProjectPath = selectedProjectPath,
            selectedAgentId = selectedDefaultAgentId,
            activeSessionId = activeSessionId,
            sessions = sessions,
            projects = projects,
            agentDetails = agentDetails,
            onOpenSession = onOpenSession,
            onBackToChat = onBackToChat,
        )

        "mcp" -> McpScreen(
            daemonUrl = daemonUrl,
            daemonToken = daemonToken,
        )

        "skills" -> SkillsScreen(
            daemonUrl = daemonUrl,
            daemonToken = daemonToken,
            refreshTrigger = jobRefreshCounter,
            onOpenJob = onOpenJob,
        )

        "plugins" -> PluginsScreen(
            daemonUrl = daemonUrl,
            daemonToken = daemonToken,
            refreshTrigger = jobRefreshCounter,
            onOpenJob = onOpenJob,
        )

        "github" -> GitHubScreen(
            daemonUrl = daemonUrl,
            daemonToken = daemonToken,
            refreshTrigger = jobRefreshCounter,
            onOpenJob = onOpenJob,
        )

        else -> SettingsScreen(
            initialUrl = daemonUrl,
            initialToken = daemonToken,
            tokenFilePath = tokenFilePath,
            healthStatus = healthStatus,
            agentDetails = agentDetails,
            checkingHealth = checkingHealth,
            canDrawOverlays = canDrawOverlays,
            themeSettings = themeSettings,
            daemonSettings = daemonSettings,
            selectedSection = activeSectionId,
            onUpdateThemeSettings = onUpdateThemeSettings,
            onUpdateDaemonSettings = onUpdateDaemonSettings,
            onOpenOverlayPermission = onOpenOverlayPermission,
            onSaveAndCheckHealth = onSaveAndCheckHealth,
            onReloadFileToken = onReloadFileToken,
        )
    }
    }
}
