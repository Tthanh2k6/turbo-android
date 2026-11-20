package vn.trungthanh.turboandroid

import androidx.compose.foundation.layout.heightIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

data class SettingsHubSection(
    val id: String,
    val label: String,
    val subtitle: String,
    val icon: String,
    val group: String, // "workspace" | "system"
)

val SettingsHubSections = listOf(
    SettingsHubSection("agents", "Agent", "Claude, Codex, Antigravity, OpenCode", Ic.BOT, "workspace"),
    SettingsHubSection("schedules", "Lịch chạy", "Hẹn giờ chạy lệnh, cron & cổng hạn mức", Ic.CLOCK, "workspace"),
    SettingsHubSection("mcp", "MCP", "Máy chủ công cụ & tích hợp", Ic.PLUG, "workspace"),
    SettingsHubSection("skills", "Skill", "Kỹ năng chuyên biệt SKILL.md", Ic.SPARKLES, "workspace"),
    SettingsHubSection("plugins", "Plugin", "Tiện ích mở rộng & Marketplace", Ic.PUZZLE, "workspace"),
    SettingsHubSection("github", "GitHub", "Tài khoản gh CLI & định danh Git", Ic.GIT_BRANCH, "workspace"),
    SettingsHubSection("appearance", "Giao diện", "Chế độ nền, màu nhấn, cỡ chữ", Ic.SLIDERS, "system"),
    SettingsHubSection("safety", "An toàn", "5 chế độ phê duyệt & nhật ký băm", Ic.SHIELD_ALERT, "system"),
    SettingsHubSection("browser", "Trình duyệt", "Cầu nối Chrome / Brave CDP", Ic.GLOBE, "system"),
    SettingsHubSection("notifications", "Thông báo", "Báo hoàn tất & nút DỪNG nổi", Ic.PHONE, "system"),
    SettingsHubSection("connection", "Kết nối", "Địa chỉ Daemon HTTP & Token", Ic.KEY, "system"),
    SettingsHubSection("about", "Giới thiệu", "Phiên bản APK, Daemon & CLI", Ic.INFO, "system"),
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
                            healthOk = healthStatus?.ok == true,
                            onSelectSection = onSelectTab,
                            modifier = Modifier
                                .width(248.dp)
                                .fillMaxHeight(),
                        )
                        VDivider()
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
    healthOk: Boolean,
    onSelectSection: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val workspaceItems = SettingsHubSections.filter { it.group == "workspace" }
    val systemItems = SettingsHubSections.filter { it.group == "system" }

    Column(
        modifier = modifier
            .background(PanelBg)
            .padding(horizontal = 12.dp, vertical = 14.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconTile(Ic.SETTINGS, ClaudeAmber, boxSize = 34.dp, radius = 9.dp, iconSize = 17.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = "Trung tâm Cài đặt",
                    color = TextPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
                Text(
                    text = "Tác nhân, tích hợp & hệ thống",
                    color = TextMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                )
            }
        }

        Spacer(Modifier.height(12.dp))
        HDivider()
        Spacer(Modifier.height(10.dp))

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                text = "TÁC NHÂN & TÍCH HỢP",
                color = TextMuted,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.6.sp,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            )

            workspaceItems.forEach { sec ->
                SettingsHubNavRow(
                    section = sec,
                    selected = activeSectionId == sec.id,
                    statusDotColor = null,
                    onClick = { onSelectSection(sec.id) },
                )
            }

            Spacer(Modifier.height(10.dp))
            HDivider()
            Spacer(Modifier.height(8.dp))

            Text(
                text = "CÀI ĐẶT HỆ THỐNG",
                color = TextMuted,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.6.sp,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            )

            systemItems.forEach { sec ->
                val dot = if (sec.id == "connection") {
                    if (healthOk) StatusGreen else DangerRed
                } else {
                    null
                }
                SettingsHubNavRow(
                    section = sec,
                    selected = activeSectionId == sec.id,
                    statusDotColor = dot,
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
    statusDotColor: Color?,
    onClick: () -> Unit,
) {
    val bg = if (selected) ClaudeAmber.copy(alpha = 0.16f) else Color.Transparent
    val border = if (selected) ClaudeAmber.copy(alpha = 0.45f) else Color.Transparent
    val iconColor = if (selected) ClaudeAmber else TextSecondary

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LineIcon(
            d = section.icon,
            color = iconColor,
            size = 17.dp,
            stroke = if (selected) 2.1.dp else 1.75.dp,
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = section.label,
                color = if (selected) TextPrimary else TextSecondary,
                fontSize = 13.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
            )
            Text(
                text = section.subtitle,
                color = if (selected) TextSecondary else TextMuted,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (statusDotColor != null) {
            Spacer(Modifier.width(6.dp))
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(statusDotColor),
            )
        }
    }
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
            .padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SettingsHubSections.forEach { sec ->
            val selected = activeSectionId == sec.id
            Row(
                modifier = Modifier
                    .height(36.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(if (selected) ClaudeAmber.copy(alpha = 0.16f) else CardSurface)
                    .border(
                        1.dp,
                        if (selected) ClaudeAmber.copy(alpha = 0.5f) else Hairline,
                        RoundedCornerShape(9.dp),
                    )
                    .clickable { onSelectSection(sec.id) }
                    .padding(horizontal = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LineIcon(
                    d = sec.icon,
                    color = if (selected) ClaudeAmber else TextSecondary,
                    size = 14.dp,
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = sec.label,
                    color = if (selected) ClaudeAmber else TextSecondary,
                    fontSize = 12.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false,
                )
            }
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
            daemonSettings = daemonSettings,
            onUpdateDaemonSettings = onUpdateDaemonSettings,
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
