package vn.trungthanh.turboandroid

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import androidx.compose.ui.window.Dialog
import kotlin.math.roundToInt

// ───────────────────────────── Section 2: Collapsible Sidebars & Activity Rail ─────────────────────────────

object SidebarLayoutPreferences {
    private const val PREFS_NAME = "turbo_android_prefs"
    private const val KEY_RAIL_HIDDEN = "v6_rail_hidden"
    private const val KEY_SIDEBAR_PREFIX = "v6_sidebar_collapsed_"

    val SupportedTabKeys = listOf("chat", "files", "git", "terminal", "usage", "preview", "settings")

    fun normalizeTabKey(screenId: String): String {
        val clean = screenId.trim().lowercase()
        return when (clean) {
            "settings", "agents", "mcp", "skills", "plugins", "github", "schedules" -> "settings"
            in SupportedTabKeys -> clean
            else -> "chat"
        }
    }

    fun isRailHidden(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_RAIL_HIDDEN, false)
    }

    fun setRailHidden(context: Context, hidden: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_RAIL_HIDDEN, hidden)
            .apply()
    }

    fun isTabSidebarCollapsed(
        context: Context,
        screenId: String,
        defaultCollapsed: Boolean = normalizeTabKey(screenId) in setOf("terminal", "usage", "preview"),
    ): Boolean {
        val key = normalizeTabKey(screenId)
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean("$KEY_SIDEBAR_PREFIX$key", defaultCollapsed)
    }

    fun setTabSidebarCollapsed(context: Context, screenId: String, collapsed: Boolean) {
        val key = normalizeTabKey(screenId)
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean("$KEY_SIDEBAR_PREFIX$key", collapsed)
            .apply()
    }

    fun loadAllTabCollapsedStates(context: Context): Map<String, Boolean> {
        return SupportedTabKeys.associateWith { key ->
            isTabSidebarCollapsed(context, key)
        }
    }
}

@Composable
fun HiddenRailEdgeHandle(
    onRestoreRail: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .width(6.dp)
            .fillMaxHeight()
            .background(PanelBg)
            .clickable(onClick = onRestoreRail),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .width(4.dp)
                .height(64.dp)
                .clip(CircleShape)
                .background(ClaudeAmber.copy(alpha = 0.75f)),
        )
    }
}

@Composable
fun HeaderSidebarToggleButton(
    isPanelVisible: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(36.dp)
            .surfaceCard(
                radius = 9.dp,
                bg = if (isPanelVisible) ClaudeAmber.copy(alpha = 0.16f) else CardSurface,
                borderColor = if (isPanelVisible) ClaudeAmber.copy(alpha = 0.45f) else Hairline,
            )
            .clickable(onClick = onToggle),
        contentAlignment = Alignment.Center,
    ) {
        LineIcon(
            d = Ic.SIDEBAR,
            color = if (isPanelVisible) ClaudeAmber else TextPrimary,
            size = 16.dp,
        )
    }
}


// ───────────────────────────── Section 3: Permission Modes ─────────────────────────────

data class PermissionModeSpec(
    val id: String,
    val label: String,
    val description: String,
    val icon: String,
    val isBypass: Boolean = false,
) {
    val tint: Color
        get() = if (isBypass) DangerRed else ClaudeAmber
}

val PermissionModeSpecs = listOf(
    PermissionModeSpec(
        id = "manual",
        label = "Hỏi từng bước",
        description = "Chỉ tự chạy thao tác đọc; mọi sửa đổi tệp và lệnh shell khác đều hỏi xác nhận.",
        icon = Ic.LOCK,
    ),
    PermissionModeSpec(
        id = "accept-edits",
        label = "Tự sửa tệp",
        description = "Tự động sửa tệp trong thư mục phiên; các lệnh shell vẫn hỏi trừ lệnh chỉ đọc.",
        icon = Ic.EDIT,
    ),
    PermissionModeSpec(
        id = "plan",
        label = "Lập kế hoạch",
        description = "Chỉ đọc mã nguồn và đề xuất kế hoạch, không sửa tệp hay chạy lệnh có tác dụng phụ.",
        icon = Ic.FILE,
    ),
    PermissionModeSpec(
        id = "auto",
        label = "Tự động",
        description = "Tự sửa tệp trong dự án và chạy lệnh an toàn (build/test/git cục bộ); chỉ hỏi thao tác rủi ro.",
        icon = Ic.SPARKLES,
    ),
    PermissionModeSpec(
        id = "bypass",
        label = "Bỏ qua hỏi",
        description = "Chạy không hỏi xác nhận, ngoại trừ các quy tắc an toàn cứng luôn bật.",
        icon = Ic.SHIELD_ALERT,
        isBypass = true,
    ),
)

fun permissionModeSpecFor(modeId: String?): PermissionModeSpec {
    val clean = modeId?.trim()?.lowercase().orEmpty()
    return PermissionModeSpecs.firstOrNull { it.id == clean }
        ?: PermissionModeSpecs.first { it.id == "auto" }
}

fun cycleNextPermissionMode(currentModeId: String?): String {
    val current = permissionModeSpecFor(currentModeId).id
    val idx = PermissionModeSpecs.indexOfFirst { it.id == current }
    // Shift+Tab cycles the four asking modes only; "Bỏ qua hỏi" needs an explicit, confirmed choice.
    val cycle = PermissionModeSpecs.filter { !it.isBypass }
    val pos = cycle.indexOfFirst { it.id == current }
    return cycle[if (pos < 0) 0 else (pos + 1) % cycle.size].id
}

@Composable
fun BypassConfirmDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CardSurface,
        title = { Text("Bật chế độ Bỏ qua hỏi?", color = TextPrimary, fontWeight = FontWeight.SemiBold) },
        text = {
            Text(
                "Agent sẽ sửa tệp và chạy mọi lệnh mà không hỏi anh. Chỉ các quy tắc an toàn cứng (app ngân hàng, ô mật khẩu, su/sudo, ghi ngoài /home/thanh và /sdcard) vẫn chặn.",
                color = TextSecondary,
                fontSize = 14.sp,
            )
        },
        confirmButton = {
            androidx.compose.material3.TextButton(onClick = onConfirm) { Text("Bật Bỏ qua hỏi", color = DangerRed, fontWeight = FontWeight.SemiBold) }
        },
        dismissButton = {
            androidx.compose.material3.TextButton(onClick = onDismiss) { Text("Huỷ", color = TextPrimary) }
        },
    )
}

@Composable
fun ChatPermissionModeChip(
    sessionPermissionMode: String?,
    defaultPermissionMode: String,
    onSelectPermissionMode: (modeOrNull: String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    var showMenu by rememberSaveable { mutableStateOf(false) }
    var pendingBypass by remember { mutableStateOf(false) }
    val effectiveModeId = sessionPermissionMode?.takeIf { it.isNotBlank() } ?: defaultPermissionMode.ifBlank { "auto" }
    val spec = permissionModeSpecFor(effectiveModeId)
    val isBypass = spec.isBypass

    val chipBg = if (isBypass) DangerRed.copy(alpha = 0.18f) else CardSurface
    val chipBorder = if (isBypass) DangerRed.copy(alpha = 0.7f) else if (sessionPermissionMode != null) ClaudeAmber.copy(alpha = 0.5f) else Hairline
    val chipFg = if (isBypass) DangerRed else TextPrimary
    val iconTint = if (isBypass) DangerRed else ClaudeAmber

    Row(
        modifier = modifier
            .height(36.dp)
            .surfaceCard(
                radius = 10.dp,
                bg = chipBg,
                borderColor = chipBorder,
            )
            .clickable { showMenu = true }
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LineIcon(spec.icon, iconTint, size = 14.dp, stroke = 2.dp)
        Spacer(Modifier.width(6.dp))
        Text(
            text = spec.label,
            color = chipFg,
            fontSize = 12.sp,
            fontWeight = if (isBypass || sessionPermissionMode != null) FontWeight.Bold else FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false,
        )
        Spacer(Modifier.width(4.dp))
        LineIcon(Ic.CHEVRON_DOWN, if (isBypass) DangerRed else TextSecondary, size = 12.dp)
    }

    if (showMenu) {
        PermissionModeMenuDialog(
            sessionOverrideMode = sessionPermissionMode?.takeIf { it.isNotBlank() },
            defaultMode = defaultPermissionMode.ifBlank { "auto" },
            onSelectMode = { chosen ->
                showMenu = false
                if (chosen == "bypass") pendingBypass = true else onSelectPermissionMode(chosen)
            },
            onDismiss = { showMenu = false },
        )
    }
    if (pendingBypass) {
        BypassConfirmDialog(
            onConfirm = { pendingBypass = false; onSelectPermissionMode("bypass") },
            onDismiss = { pendingBypass = false },
        )
    }
}

@Composable
fun PermissionModeMenuDialog(
    sessionOverrideMode: String?,
    defaultMode: String,
    onSelectMode: (modeOrNull: String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val defaultSpec = permissionModeSpecFor(defaultMode)
    val effectiveMode = sessionOverrideMode ?: defaultSpec.id

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .widthIn(max = 520.dp)
                .fillMaxWidth()
                .surfaceCard(radius = 18.dp, bg = PanelBg)
                .verticalScroll(rememberScrollState())
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconTile(Ic.SHIELD_ALERT, ClaudeAmber, boxSize = 36.dp, radius = 10.dp, iconSize = 18.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "Chế độ phê duyệt công cụ",
                        color = TextPrimary,
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "Áp dụng cho phiên hiện tại · Phím tắt Shift+Tab để chuyển nhanh",
                        color = TextSecondary,
                        fontSize = 11.5.sp,
                    )
                }
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    LineIcon(Ic.CLOSE, TextSecondary, size = 15.dp)
                }
            }

            Spacer(Modifier.height(4.dp))

            // Mục "Theo mặc định" xoá ghi đè của phiên
            val isFollowingDefault = sessionOverrideMode == null
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .surfaceCard(
                        radius = 11.dp,
                        bg = if (isFollowingDefault) ClaudeAmber.copy(alpha = 0.14f) else CardSurface,
                        borderColor = if (isFollowingDefault) ClaudeAmber.copy(alpha = 0.55f) else Hairline,
                    )
                    .clickable { onSelectMode(null) }
                    .padding(horizontal = 13.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LineIcon(Ic.SETTINGS, if (isFollowingDefault) ClaudeAmber else TextSecondary, size = 16.dp)
                Spacer(Modifier.width(11.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "Theo mặc định (${defaultSpec.label})",
                        color = TextPrimary,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "Xoá ghi đè riêng của phiên và dùng chế độ mặc định trong Cài đặt > An toàn",
                        color = TextSecondary,
                        fontSize = 11.5.sp,
                    )
                }
                if (isFollowingDefault) {
                    Spacer(Modifier.width(8.dp))
                    LineIcon(Ic.CHECK, ClaudeAmber, size = 17.dp, stroke = 2.2.dp)
                }
            }

            HDivider()

            PermissionModeSpecs.forEach { spec ->
                val isCurrent = effectiveMode == spec.id
                val accent = if (spec.isBypass) DangerRed else ClaudeAmber
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .surfaceCard(
                            radius = 11.dp,
                            bg = if (isCurrent) accent.copy(alpha = 0.14f) else CardSurface,
                            borderColor = if (isCurrent) accent.copy(alpha = 0.6f) else Hairline,
                        )
                        .clickable { onSelectMode(spec.id) }
                        .padding(horizontal = 13.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconTile(
                        d = spec.icon,
                        color = if (isCurrent || spec.isBypass) accent else TextSecondary,
                        boxSize = 34.dp,
                        radius = 9.dp,
                        iconSize = 16.dp,
                    )
                    Spacer(Modifier.width(11.dp))
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = spec.label,
                                color = if (spec.isBypass) DangerRed else TextPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = spec.id,
                                color = TextMuted,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                            )
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = spec.description,
                            color = TextSecondary,
                            fontSize = 12.sp,
                            lineHeight = 16.5.sp,
                        )
                    }
                    if (isCurrent) {
                        Spacer(Modifier.width(8.dp))
                        LineIcon(Ic.CHECK, accent, size = 18.dp, stroke = 2.3.dp)
                    }
                }
            }
        }
    }
}

@Composable
fun SafetyPermissionModesSection(
    selectedModeId: String,
    onSelectMode: (String) -> Unit,
) {
    val activeSpec = permissionModeSpecFor(selectedModeId)
    var pendingBypass by remember { mutableStateOf(false) }
    if (pendingBypass) {
        BypassConfirmDialog(
            onConfirm = { pendingBypass = false; onSelectMode("bypass") },
            onDismiss = { pendingBypass = false },
        )
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = "Chế độ phê duyệt mặc định (permissionMode)",
            color = TextSecondary,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
        )

        PermissionModeSpecs.forEach { spec ->
            val selected = activeSpec.id == spec.id
            val accent = if (spec.isBypass) DangerRed else ClaudeAmber
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .surfaceCard(
                        radius = 12.dp,
                        bg = if (selected) accent.copy(alpha = 0.14f) else CodeSurface,
                        borderColor = if (selected) accent.copy(alpha = 0.65f) else Hairline,
                    )
                    .clickable { if (spec.isBypass && !spec.id.equals(activeSpec.id)) pendingBypass = true else onSelectMode(spec.id) }
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconTile(
                    d = spec.icon,
                    color = if (selected || spec.isBypass) accent else TextMuted,
                    boxSize = 36.dp,
                    radius = 10.dp,
                    iconSize = 18.dp,
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = spec.label,
                            color = if (spec.isBypass) DangerRed else TextPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Spacer(Modifier.width(8.dp))
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(5.dp))
                                .background(PanelBg)
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = spec.id,
                                color = if (spec.isBypass) DangerRed else TextMuted,
                                fontSize = 10.5.sp,
                                fontFamily = FontFamily.Monospace,
                            )
                        }
                        if (spec.id == "auto") {
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "Khuyên dùng",
                                color = StatusGreen,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = spec.description,
                        color = TextSecondary,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                    )
                }
                if (selected) {
                    Spacer(Modifier.width(10.dp))
                    LineIcon(Ic.CHECK, accent, size = 18.dp, stroke = 2.3.dp)
                }
            }
        }

        Spacer(Modifier.height(6.dp))

        // Hard safety rules that ALWAYS stay on in every mode
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .surfaceCard(
                    radius = 12.dp,
                    bg = CodeSurface,
                    borderColor = DangerRed.copy(alpha = 0.4f),
                )
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                LineIcon(Ic.SHIELD_ALERT, DangerRed, size = 16.dp)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "QUY TẮC CỨNG LUÔN BẬT (KHÔNG THỂ BỎ QUA Ở MỌI CHẾ ĐỘ)",
                    color = DangerRed,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.5.sp,
                )
            }
            val hardRules = listOf(
                "Ứng dụng nhạy cảm (Deny zones)" to "Chặn điều khiển các ứng dụng ngân hàng, ví điện tử, VNeID, KernelSU / Magisk.",
                "Trường mật khẩu (Password fields)" to "Chặn tự động đọc hoặc nhập văn bản vào các ô mật khẩu trên màn hình.",
                "Lệnh hệ thống & Root phá huỷ" to "Chặn su, sudo, mount, reboot, rm -rf / và các quy tắc forbidden của Codex.",
                "Giới hạn phạm vi ghi tệp" to "Chặn mọi thao tác ghi hoặc xoá tệp nằm ngoài /home/thanh và /sdcard.",
            )
            hardRules.forEach { (title, desc) ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                ) {
                    StatusDot(DangerRed, size = 6.dp)
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = title,
                            color = TextPrimary,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = desc,
                            color = TextSecondary,
                            fontSize = 11.5.sp,
                            lineHeight = 16.sp,
                        )
                    }
                }
            }
        }
    }
}

// ───────────────────────────── Section 4: Model + Thinking Effort Picker ─────────────────────────────

val CanonicalEffortOrder = listOf("minimal", "low", "medium", "high", "xhigh", "max")

fun effortLabelVi(effort: String): String {
    return when (effort.trim().lowercase()) {
        "minimal" -> "Tối thiểu"
        "low" -> "Thấp"
        "medium" -> "Vừa"
        "high" -> "Cao"
        "xhigh" -> "Rất cao"
        "max" -> "Tối đa"
        else -> effort.trim()
    }
}

fun formatAgentModelEffortChipText(
    agentId: String,
    modelId: String,
    effort: String,
    agentDetails: List<AgentDetail>,
): String {
    val vis = agentVisualFor(agentId)
    val detail = agentDetails.firstOrNull { it.id.equals(agentId, ignoreCase = true) }
        ?: DaemonApi.defaultAgentDetails.firstOrNull { it.id.equals(agentId, ignoreCase = true) }

    val effectiveModelId = modelId.trim().ifEmpty { detail?.defaultModel.orEmpty() }
    val matchedOpt = detail?.modelOptions?.firstOrNull { it.id.equals(effectiveModelId, ignoreCase = true) }

    val modelLabel = when {
        matchedOpt != null -> matchedOpt.label.removePrefix("Claude ").removeSuffix(" (ID đầy đủ)").trim()
        effectiveModelId.isNotEmpty() -> DaemonApi.prettifyModelLabel(effectiveModelId)
        else -> ""
    }

    val effectiveEffort = effort.trim().ifEmpty {
        matchedOpt?.defaultEffort?.ifEmpty { detail?.defaultEffort.orEmpty() }.orEmpty()
    }
    val effortSupported = matchedOpt == null || matchedOpt.efforts.isEmpty() ||
        matchedOpt.efforts.any { it.equals(effectiveEffort, ignoreCase = true) }
    val effortVi = if (effectiveEffort.isNotEmpty() && (matchedOpt == null || matchedOpt.efforts.isNotEmpty()) && effortSupported) {
        effortLabelVi(effectiveEffort)
    } else {
        ""
    }

    return buildString {
        append(vis.shortBadge)
        if (modelLabel.isNotEmpty()) {
            append(" · ")
            append(modelLabel)
        }
        if (effortVi.isNotEmpty()) {
            append(" · ")
            append(effortVi)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelEffortPickerSheet(
    initialAgentId: String,
    initialModelId: String,
    initialEffort: String,
    agentDetails: List<AgentDetail>,
    showApplyToSessionButton: Boolean = true,
    refreshingModels: Boolean = false,
    onRefreshAgentModels: ((agentId: String) -> Unit)? = null,
    onApplyToSession: (agentId: String, modelId: String, effort: String) -> Unit,
    onSetAsDefault: (agentId: String, modelId: String, effort: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val allAgents = agentDetails.ifEmpty { DaemonApi.defaultAgentDetails }

    var selectedAgentId by rememberSaveable(initialAgentId) {
        mutableStateOf(initialAgentId.ifEmpty { "claude" })
    }
    val currentAgent = allAgents.firstOrNull { it.id.equals(selectedAgentId, ignoreCase = true) }
        ?: allAgents.first()

    val currentOptions = remember(currentAgent) {
        if (currentAgent.modelOptions.isNotEmpty()) {
            currentAgent.modelOptions
        } else {
            currentAgent.models.map { mId ->
                val label = DaemonApi.prettifyModelLabel(mId)
                AgentModelOption(
                    id = mId,
                    label = label,
                    efforts = listOf("low", "medium", "high", "xhigh", "max"),
                    defaultEffort = "medium",
                    isDefault = mId == currentAgent.defaultModel,
                    family = DaemonApi.inferModelFamily(currentAgent.id, mId, label),
                )
            }
        }
    }

    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedModelId by rememberSaveable(selectedAgentId, initialModelId, currentAgent.defaultModel) {
        val startModel = if (selectedAgentId.equals(initialAgentId, ignoreCase = true) && initialModelId.isNotBlank()) {
            initialModelId
        } else {
            currentAgent.defaultModel.ifEmpty { currentOptions.firstOrNull()?.id.orEmpty() }
        }
        mutableStateOf(startModel)
    }

    val selectedModelOption = currentOptions.firstOrNull { it.id.equals(selectedModelId, ignoreCase = true) }
    val supportedEfforts = remember(selectedModelOption, currentAgent.id) {
        selectedModelOption?.efforts.orEmpty()
    }

    var selectedEffort by rememberSaveable(selectedAgentId, selectedModelId, initialEffort) {
        val candidate = when {
            selectedAgentId.equals(initialAgentId, ignoreCase = true) &&
                initialEffort.isNotBlank() &&
                (supportedEfforts.isEmpty() || initialEffort.lowercase() in supportedEfforts) -> initialEffort.lowercase()
            selectedModelOption != null && selectedModelOption.defaultEffort.isNotBlank() -> selectedModelOption.defaultEffort
            currentAgent.defaultEffort.isNotBlank() && currentAgent.defaultEffort in supportedEfforts -> currentAgent.defaultEffort
            else -> supportedEfforts.firstOrNull { it == "medium" } ?: supportedEfforts.firstOrNull().orEmpty()
        }
        mutableStateOf(candidate)
    }

    val filteredOptions = remember(currentOptions, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) {
            currentOptions
        } else {
            currentOptions.filter {
                it.id.lowercase().contains(q) ||
                    it.label.lowercase().contains(q) ||
                    it.family.lowercase().contains(q) ||
                    it.description.lowercase().contains(q)
            }
        }
    }

    val groupedByFamily = remember(filteredOptions) {
        filteredOptions.groupBy { it.family.ifEmpty { "Model" } }
    }

    val vis = agentVisualFor(currentAgent.id)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = PanelBg,
        scrimColor = Color.Black.copy(alpha = 0.72f),
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 22.dp),
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconTile(Ic.BOT, vis.tint, boxSize = 38.dp, radius = 10.dp, iconSize = 19.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "Chọn Model & Mức suy nghĩ",
                        color = TextPrimary,
                        fontSize = 16.5.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = formatAgentModelEffortChipText(
                            agentId = currentAgent.id,
                            modelId = selectedModelId,
                            effort = if (supportedEfforts.isNotEmpty()) selectedEffort else "",
                            agentDetails = allAgents,
                        ),
                        color = vis.tint,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                if (onRefreshAgentModels != null) {
                    Row(
                        modifier = Modifier
                            .height(36.dp)
                            .surfaceCard(radius = 9.dp, bg = CardSurface)
                            .clickable(enabled = !refreshingModels) {
                                onRefreshAgentModels(currentAgent.id)
                            }
                            .padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (refreshingModels) {
                            SpinningRing(color = vis.tint, size = 13.dp, stroke = 1.8.dp)
                        } else {
                            LineIcon(Ic.REFRESH, TextSecondary, size = 14.dp)
                        }
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = "Làm mới",
                            color = TextSecondary,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            // 1. Agent Tabs
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                allAgents.forEach { agent ->
                    val agVis = agentVisualFor(agent.id)
                    val selected = agent.id.equals(selectedAgentId, ignoreCase = true)
                    Row(
                        modifier = Modifier
                            .height(40.dp)
                            .surfaceCard(
                                radius = 10.dp,
                                bg = if (selected) agVis.tint.copy(alpha = 0.18f) else CardSurface,
                                borderColor = if (selected) agVis.tint.copy(alpha = 0.65f) else Hairline,
                            )
                            .clickable {
                                selectedAgentId = agent.id
                            }
                            .padding(horizontal = 13.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        StatusDot(agVis.tint, size = 7.dp)
                        Spacer(Modifier.width(7.dp))
                        Text(
                            text = agVis.shortBadge,
                            color = if (selected) agVis.tint else TextSecondary,
                            fontSize = 13.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            // 2. Search box
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .surfaceCard(
                        radius = 11.dp,
                        bg = CodeSurface,
                        borderColor = if (searchQuery.isNotEmpty()) vis.tint.copy(alpha = 0.55f) else Hairline,
                    )
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LineIcon(Ic.SEARCH, TextMuted, size = 15.dp)
                Spacer(Modifier.width(8.dp))
                Box(Modifier.weight(1f)) {
                    if (searchQuery.isEmpty()) {
                        Text(
                            text = "Tìm model theo tên, họ hoặc nhập ID tuỳ chỉnh…",
                            color = TextMuted,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    BasicTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        singleLine = true,
                        textStyle = TextStyle(
                            color = TextPrimary,
                            fontSize = 13.5.sp,
                            fontFamily = FontFamily.Monospace,
                        ),
                        cursorBrush = SolidColor(vis.tint),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (searchQuery.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .clickable { searchQuery = "" },
                        contentAlignment = Alignment.Center,
                    ) {
                        LineIcon(Ic.CLOSE, TextSecondary, size = 14.dp)
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            // 3. Model list grouped by family
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 160.dp, max = 310.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(vertical = 4.dp),
            ) {
                groupedByFamily.forEach { (familyName, modelsInFamily) ->
                    item(key = "family-$familyName") {
                        Text(
                            text = familyName.uppercase(),
                            color = TextMuted,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.6.sp,
                            modifier = Modifier.padding(top = 6.dp, bottom = 2.dp, start = 4.dp),
                        )
                    }
                    items(modelsInFamily, key = { "model-${it.id}" }) { opt ->
                        val isSelected = opt.id.equals(selectedModelId, ignoreCase = true)
                        val isAgentDefault = opt.isDefault || opt.id.equals(currentAgent.defaultModel, ignoreCase = true)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .surfaceCard(
                                    radius = 11.dp,
                                    bg = if (isSelected) vis.tint.copy(alpha = 0.15f) else CardSurface,
                                    borderColor = if (isSelected) vis.tint.copy(alpha = 0.65f) else Hairline,
                                )
                                .clickable {
                                    selectedModelId = opt.id
                                    if (opt.efforts.isNotEmpty() && selectedEffort !in opt.efforts) {
                                        selectedEffort = opt.defaultEffort.ifEmpty {
                                            opt.efforts.firstOrNull { it == "medium" } ?: opt.efforts.first()
                                        }
                                    }
                                }
                                .padding(horizontal = 13.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = opt.label,
                                        color = TextPrimary,
                                        fontSize = 13.5.sp,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
                                    )
                                    if (isAgentDefault) {
                                        Spacer(Modifier.width(8.dp))
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(5.dp))
                                                .background(vis.tint.copy(alpha = 0.18f))
                                                .padding(horizontal = 6.dp, vertical = 2.dp),
                                        ) {
                                            Text(
                                                text = "Mặc định",
                                                color = vis.tint,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                            )
                                        }
                                    }
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = opt.id,
                                        color = TextMuted,
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace,
                                    )
                                    if (opt.efforts.isNotEmpty()) {
                                        Text(
                                            text = " · ${opt.efforts.joinToString("/") { effortLabelVi(it) }}",
                                            color = TextSecondary,
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                            if (isSelected) {
                                Spacer(Modifier.width(8.dp))
                                LineIcon(Ic.CHECK, vis.tint, size = 18.dp, stroke = 2.3.dp)
                            }
                        }
                    }
                }

                // Cho phép chọn ID model tuỳ chỉnh nếu gõ vào ô tìm kiếm
                val customCandidate = searchQuery.trim()
                if (customCandidate.isNotEmpty() && currentOptions.none { it.id.equals(customCandidate, ignoreCase = true) }) {
                    item(key = "custom-model-input") {
                        val isSelected = selectedModelId.equals(customCandidate, ignoreCase = true)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .surfaceCard(
                                    radius = 11.dp,
                                    bg = if (isSelected) vis.tint.copy(alpha = 0.16f) else CardSurface,
                                    borderColor = if (isSelected) vis.tint else Hairline,
                                )
                                .clickable { selectedModelId = customCandidate }
                                .padding(horizontal = 13.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            LineIcon(Ic.PLUS, vis.tint, size = 16.dp)
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = "Dùng ID model tuỳ chỉnh: $customCandidate",
                                    color = TextPrimary,
                                    fontSize = 13.sp,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                            if (isSelected) {
                                LineIcon(Ic.CHECK, vis.tint, size = 17.dp, stroke = 2.2.dp)
                            }
                        }
                    }
                }
            }

            // 4. Segmented control of efforts (showing only those the selected model supports)
            if (supportedEfforts.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "MỨC SUY NGHĨ (THINKING EFFORT)",
                    color = TextMuted,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.6.sp,
                )
                Spacer(Modifier.height(6.dp))
                val orderedSupported = CanonicalEffortOrder.filter { it in supportedEfforts } +
                    supportedEfforts.filterNot { it in CanonicalEffortOrder }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    orderedSupported.forEach { eff ->
                        val active = selectedEffort.equals(eff, ignoreCase = true)
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp)
                                .surfaceCard(
                                    radius = 10.dp,
                                    bg = if (active) vis.tint.copy(alpha = 0.18f) else CodeSurface,
                                    borderColor = if (active) vis.tint.copy(alpha = 0.7f) else Hairline,
                                )
                                .clickable { selectedEffort = eff }
                                .padding(horizontal = 4.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = effortLabelVi(eff),
                                color = if (active) vis.tint else TextSecondary,
                                fontSize = 12.5.sp,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            // 5. Action Buttons: "Áp dụng cho phiên này" & "Đặt làm mặc định"
            val effectiveOutEffort = if (supportedEfforts.isNotEmpty()) selectedEffort else ""
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .surfaceCard(
                            radius = 12.dp,
                            bg = ElevatedSurface,
                            borderColor = vis.tint.copy(alpha = 0.45f),
                        )
                        .clickable(enabled = selectedModelId.isNotBlank()) {
                            onSetAsDefault(currentAgent.id, selectedModelId, effectiveOutEffort)
                            if (!showApplyToSessionButton) {
                                onDismiss()
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Đặt làm mặc định",
                        color = TextPrimary,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }

                if (showApplyToSessionButton) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(vis.tint)
                            .clickable(enabled = selectedModelId.isNotBlank()) {
                                onApplyToSession(currentAgent.id, selectedModelId, effectiveOutEffort)
                                onDismiss()
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "Áp dụng cho phiên này",
                            color = Color(0xFF0B0C0E),
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        }
    }
}

// ───────────────────────────── Section 5: Auto-Compact Settings Card & Chat Divider ─────────────────────────────

@Composable
fun AutoCompactSettingsCard(
    globalConfig: AutoCompactConfig,
    byAgentConfig: Map<String, AutoCompactConfig>,
    onUpdateGlobal: (AutoCompactConfig) -> Unit,
    onUpdateByAgent: (Map<String, AutoCompactConfig?>) -> Unit,
    modifier: Modifier = Modifier,
) {
    var showPerAgentOverrides by rememberSaveable { mutableStateOf(byAgentConfig.isNotEmpty()) }
    val snappedStopIdx = AutoCompactStops.indexOf(snapToAutoCompactStop(globalConfig.percent)).coerceAtLeast(0)
    var sliderIdx by remember(snappedStopIdx) { mutableIntStateOf(snappedStopIdx) }
    val currentStopPercent = AutoCompactStops.getOrElse(sliderIdx) { 75 }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .surfaceCard(radius = CardRadius, bg = CardSurface)
            .padding(18.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconTile(Ic.SPARKLES, ClaudeAmber, boxSize = 38.dp, radius = 10.dp, iconSize = 19.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "Tự động thu gọn ngữ cảnh (Auto-compact)",
                        color = TextPrimary,
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (globalConfig.enabled) ClaudeAmber.copy(alpha = 0.16f) else CodeSurface)
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = if (globalConfig.enabled) "$currentStopPercent%" else "Đang tắt",
                            color = if (globalConfig.enabled) ClaudeAmber else TextMuted,
                            fontSize = 11.5.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
                Spacer(Modifier.height(3.dp))
                Text(
                    text = "Khi ngữ cảnh đạt mức này, agent tự thu gọn hội thoại để giảm chi phí mỗi lượt",
                    color = TextSecondary,
                    fontSize = 12.5.sp,
                    lineHeight = 17.5.sp,
                )
            }
            Spacer(Modifier.width(12.dp))
            AppSwitch(
                checked = globalConfig.enabled,
                onCheckedChange = { enabled ->
                    onUpdateGlobal(globalConfig.copy(enabled = enabled, percent = currentStopPercent))
                },
            )
        }

        Spacer(Modifier.height(14.dp))

        // Stepped Slider with stops 50, 60, 70, 75, 80, 85, 90, 95 %
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .surfaceCard(radius = 11.dp, bg = CodeSurface)
                .padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Ngưỡng thu gọn tự động",
                    color = TextSecondary,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "$currentStopPercent% cửa sổ ngữ cảnh",
                    color = if (globalConfig.enabled) ClaudeAmber else TextMuted,
                    fontSize = 12.5.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
            }

            Slider(
                value = sliderIdx.toFloat(),
                onValueChange = { raw ->
                    sliderIdx = raw.roundToInt().coerceIn(0, AutoCompactStops.lastIndex)
                },
                onValueChangeFinished = {
                    val chosen = AutoCompactStops.getOrElse(sliderIdx) { 75 }
                    if (chosen != globalConfig.percent) {
                        onUpdateGlobal(globalConfig.copy(percent = chosen))
                    }
                },
                enabled = globalConfig.enabled,
                valueRange = 0f..AutoCompactStops.lastIndex.toFloat(),
                steps = AutoCompactStops.size - 2,
                colors = SliderDefaults.colors(
                    thumbColor = ClaudeAmber,
                    activeTrackColor = ClaudeAmber,
                    inactiveTrackColor = Hairline,
                ),
                modifier = Modifier.fillMaxWidth(),
            )

            // Tick labels: 50, 60, 70, 75, 80, 85, 90, 95 %
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                AutoCompactStops.forEachIndexed { idx, stopPct ->
                    val isSelected = idx == sliderIdx
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(32.dp)
                            .clip(RoundedCornerShape(7.dp))
                            .background(if (isSelected) ClaudeAmber.copy(alpha = 0.18f) else Color.Transparent)
                            .border(
                                1.dp,
                                if (isSelected) ClaudeAmber.copy(alpha = 0.55f) else Color.Transparent,
                                RoundedCornerShape(7.dp),
                            )
                            .clickable(enabled = globalConfig.enabled) {
                                sliderIdx = idx
                                onUpdateGlobal(globalConfig.copy(percent = stopPct))
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "$stopPct%",
                            color = if (isSelected) ClaudeAmber else TextMuted,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        // Optional per-agent overrides in an expandable section
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(9.dp))
                .clickable { showPerAgentOverrides = !showPerAgentOverrides }
                .padding(vertical = 6.dp, horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LineIcon(
                d = if (showPerAgentOverrides) Ic.CHEVRON_DOWN else Ic.CHEVRON_RIGHT,
                color = TextMuted,
                size = 14.dp,
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = "Tuỳ chỉnh riêng theo từng Agent",
                color = TextSecondary,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            if (byAgentConfig.isNotEmpty()) {
                Text(
                    text = "${byAgentConfig.size} ghi đè",
                    color = ClaudeAmber,
                    fontSize = 11.5.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                )
            }
        }

        AnimatedVisibility(
            visible = showPerAgentOverrides,
            enter = expandVertically(tween(180)) + fadeIn(tween(180)),
            exit = shrinkVertically(tween(180)) + fadeOut(tween(180)),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf("claude", "codex", "agy", "opencode").forEach { agId ->
                    val vis = agentVisualFor(agId)
                    val overrideCfg = byAgentConfig[agId]
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .surfaceCard(radius = 10.dp, bg = CodeSurface)
                            .padding(12.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            StatusDot(vis.tint, size = 7.dp)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = vis.displayName,
                                color = TextPrimary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f),
                            )
                            if (overrideCfg == null) {
                                Text(
                                    text = "Mặc định (${if (globalConfig.enabled) "${globalConfig.percent}%" else "Tắt"})",
                                    color = TextMuted,
                                    fontSize = 11.5.sp,
                                    fontFamily = FontFamily.Monospace,
                                )
                                Spacer(Modifier.width(8.dp))
                                Box(
                                    modifier = Modifier
                                        .height(30.dp)
                                        .surfaceCard(radius = 7.dp, bg = CardSurface)
                                        .clickable {
                                            val updated = byAgentConfig.mapValues<String, AutoCompactConfig, AutoCompactConfig?> { it.value }.toMutableMap()
                                            updated[agId] = AutoCompactConfig(
                                                enabled = globalConfig.enabled,
                                                percent = globalConfig.percent,
                                            )
                                            onUpdateByAgent(updated)
                                        }
                                        .padding(horizontal = 9.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text("Đặt riêng", color = ClaudeAmber, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                            } else {
                                AppSwitch(
                                    checked = overrideCfg.enabled,
                                    onCheckedChange = { en ->
                                        val updated = byAgentConfig.mapValues<String, AutoCompactConfig, AutoCompactConfig?> { it.value }.toMutableMap()
                                        updated[agId] = overrideCfg.copy(enabled = en)
                                        onUpdateByAgent(updated)
                                    },
                                )
                                Spacer(Modifier.width(8.dp))
                                Box(
                                    modifier = Modifier
                                        .height(28.dp)
                                        .surfaceCard(radius = 7.dp, bg = CardSurface)
                                        .clickable {
                                            val updated = byAgentConfig.mapValues<String, AutoCompactConfig, AutoCompactConfig?> { it.value }.toMutableMap()
                                            updated[agId] = null
                                            onUpdateByAgent(updated)
                                        }
                                        .padding(horizontal = 8.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text("Theo chung", color = TextSecondary, fontSize = 11.sp)
                                }
                            }
                        }

                        if (overrideCfg != null) {
                            Spacer(Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                AutoCompactStops.forEach { stopPct ->
                                    val active = overrideCfg.percent == stopPct
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(30.dp)
                                            .surfaceCard(
                                                radius = 7.dp,
                                                bg = if (active) vis.tint.copy(alpha = 0.18f) else CardSurface,
                                                borderColor = if (active) vis.tint.copy(alpha = 0.6f) else Hairline,
                                            )
                                            .clickable(enabled = overrideCfg.enabled) {
                                                val updated = byAgentConfig.mapValues<String, AutoCompactConfig, AutoCompactConfig?> { it.value }.toMutableMap()
                                                updated[agId] = overrideCfg.copy(percent = stopPct)
                                                onUpdateByAgent(updated)
                                            },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = "$stopPct%",
                                            color = if (active) vis.tint else TextMuted,
                                            fontSize = 10.5.sp,
                                            fontFamily = FontFamily.Monospace,
                                            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun CompactedContextDividerRow(item: TimelineItem.CompactedNotice) {
    val tokenNote = when {
        item.beforeTokens > 0L && item.afterTokens > 0L ->
            " (${compactTokens(item.beforeTokens)} → ${compactTokens(item.afterTokens)})"
        item.beforeTokens > 0L ->
            " (${compactTokens(item.beforeTokens)})"
        item.detail.isNotBlank() ->
            " · ${item.detail}"
        else -> ""
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f).height(1.dp).background(Hairline))
        Row(
            modifier = Modifier
                .padding(horizontal = 10.dp)
                .clip(CircleShape)
                .background(PanelBg)
                .border(1.dp, ClaudeAmber.copy(alpha = 0.35f), CircleShape)
                .padding(horizontal = 11.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LineIcon(Ic.SPARKLES, ClaudeAmber, size = 12.dp)
            Spacer(Modifier.width(6.dp))
            Text(
                text = "Đã thu gọn ngữ cảnh$tokenNote",
                color = TextSecondary,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Box(Modifier.weight(1f).height(1.dp).background(Hairline))
    }
}
