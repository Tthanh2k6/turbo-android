package vn.trungthanh.turboandroid

import android.content.Context
import android.content.res.Configuration
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import kotlinx.coroutines.launch
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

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

/**
 * Tay kéo mép trái khi rail đang ẩn. Vạch nhìn thấy chỉ 4dp, nhưng cả dải 20dp cao hết màn đều
 * chạm/vuốt được; ở giữa màn, vùng chạm 24dp phía nội dung (MainActivity) nối liền nên vùng quanh
 * vạch rộng 44dp. Chạm (hoặc vuốt sang phải qua `modifier` của nơi gọi) để hiện lại rail.
 */
@Composable
fun HiddenRailEdgeHandle(
    onRestoreRail: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .width(20.dp)
            .fillMaxHeight()
            .background(PanelBg)
            .clickable(
                onClickLabel = "Hiện thanh điều hướng",
                role = Role.Button,
                onClick = onRestoreRail,
            )
            .semantics { contentDescription = "Hiện thanh điều hướng" },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .width(4.dp)
                .height(64.dp)
                .clip(RoundedCornerShape(Radius.xs))
                .background(TextMuted),
        )
    }
}

@Composable
fun HeaderSidebarToggleButton(
    isPanelVisible: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AppIconButton(
        icon = Ic.SIDEBAR,
        onClick = onToggle,
        modifier = modifier,
        tint = if (isPanelVisible) TextPrimary else TextSecondary,
        contentDescription = if (isPanelVisible) "Ẩn bảng bên" else "Hiện bảng bên",
    )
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
        icon = Ic.PLAY,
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
    AppDialog(
        title = "Bật chế độ Bỏ qua hỏi?",
        onDismiss = onDismiss,
        actions = {
            AppButton(label = "Huỷ", onClick = onDismiss, kind = ButtonKind.Ghost)
            AppButton(label = "Bật Bỏ qua hỏi", onClick = onConfirm, kind = ButtonKind.Danger)
        },
    ) {
        Text(
            "Agent sẽ sửa tệp và chạy mọi lệnh mà không hỏi anh. Chỉ các quy tắc an toàn cứng (app ngân hàng, ô mật khẩu, su/sudo, ghi ngoài $DEFAULT_HOME_DIR và /sdcard) vẫn chặn.",
            color = TextSecondary,
            fontSize = TextSize.body,
            lineHeight = 20.sp,
        )
    }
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

    // Icon theo chế độ (khoá, bút, tệp, chạy); khiên cảnh báo và màu đỏ chỉ dành cho Bỏ qua hỏi.
    PickerButton(
        label = spec.label,
        onClick = { showMenu = true },
        modifier = modifier,
        icon = spec.icon,
        color = if (spec.isBypass) DangerRed else null,
        pill = true,
    )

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

    AppDialog(
        title = "Chế độ quyền",
        onDismiss = onDismiss,
        subtitle = "Áp dụng cho phiên này · Shift+Tab để đổi nhanh",
        maxWidth = 520.dp,
    ) {
        Column(
            modifier = Modifier
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState()),
        ) {
            // Mục "Theo mặc định" xoá ghi đè của phiên
            PermissionModeOptionRow(
                label = "Theo mặc định",
                description = "Dùng chế độ đặt trong Cài đặt, hiện là ${defaultSpec.label}.",
                icon = Ic.SETTINGS,
                selected = sessionOverrideMode == null,
                onClick = { onSelectMode(null) },
            )

            HDivider(Modifier.padding(vertical = 8.dp))

            PermissionModeSpecs.forEach { spec ->
                PermissionModeOptionRow(
                    label = spec.label,
                    description = spec.description,
                    icon = spec.icon,
                    selected = sessionOverrideMode != null && effectiveMode == spec.id,
                    danger = spec.isBypass,
                    // Đang theo mặc định: chỉ rõ chế độ thật sự đang áp dụng
                    hint = if (sessionOverrideMode == null && spec.id == defaultSpec.id) "đang dùng" else "",
                    onClick = { onSelectMode(spec.id) },
                )
            }
        }
    }
}

/** Một lựa chọn chế độ quyền: tên, một câu giải thích; đang chọn thì nền xám và có dấu tích. */
@Composable
private fun PermissionModeOptionRow(
    label: String,
    description: String,
    icon: String,
    selected: Boolean,
    onClick: () -> Unit,
    danger: Boolean = false,
    badge: String = "",
    hint: String = "",
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(RoundedCornerShape(Radius.md))
            .background(if (selected) ElevatedSurface else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LineIcon(icon, if (danger) DangerRed else TextSecondary, size = 18.dp, stroke = 1.8.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = label,
                    color = if (danger) DangerRed else TextPrimary,
                    fontSize = TextSize.body,
                    lineHeight = 20.sp,
                    fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                )
                if (badge.isNotEmpty()) Badge(text = badge)
                if (hint.isNotEmpty()) {
                    Text(
                        text = hint,
                        color = TextMuted,
                        fontSize = TextSize.caption,
                        maxLines = 1,
                    )
                }
            }
            Text(
                text = description,
                color = TextMuted,
                fontSize = TextSize.caption,
                lineHeight = 17.sp,
            )
        }
        if (selected) {
            Spacer(Modifier.width(8.dp))
            LineIcon(Ic.CHECK, TextSecondary, size = 16.dp, stroke = 2.dp)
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
    Column {
        SectionHeader(text = "Chế độ quyền mặc định")

        PermissionModeSpecs.forEach { spec ->
            PermissionModeOptionRow(
                label = spec.label,
                description = spec.description,
                icon = spec.icon,
                selected = activeSpec.id == spec.id,
                danger = spec.isBypass,
                badge = if (spec.id == "auto") "Khuyên dùng" else "",
                onClick = {
                    if (spec.isBypass && !spec.id.equals(activeSpec.id)) pendingBypass = true else onSelectMode(spec.id)
                },
            )
        }

        Spacer(Modifier.height(24.dp))

        // Hard safety rules that ALWAYS stay on in every mode
        SectionHeader(text = "Quy tắc luôn bật ở mọi chế độ")
        val hardRules = listOf(
            "Ứng dụng nhạy cảm" to "Chặn điều khiển các ứng dụng ngân hàng, ví điện tử, VNeID, KernelSU / Magisk.",
            "Ô mật khẩu" to "Chặn tự động đọc hoặc nhập văn bản vào các ô mật khẩu trên màn hình.",
            "Lệnh hệ thống & Root phá huỷ" to "Chặn su, sudo, mount, reboot, rm -rf / và các quy tắc forbidden của Codex.",
            "Phạm vi ghi tệp" to "Chặn mọi thao tác ghi hoặc xoá tệp nằm ngoài $DEFAULT_HOME_DIR và /sdcard.",
        )
        Column(
            modifier = Modifier.padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            hardRules.forEach { (title, desc) ->
                Column(Modifier.fillMaxWidth()) {
                    Text(
                        text = title,
                        color = TextPrimary,
                        fontSize = TextSize.body,
                        lineHeight = 20.sp,
                    )
                    Text(
                        text = desc,
                        color = TextMuted,
                        fontSize = TextSize.caption,
                        lineHeight = 17.sp,
                    )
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

/** Một câu giải thích ngắn cho mức suy nghĩ đang chọn (hiện dưới thanh chọn mức). */
fun effortHintVi(effort: String): String {
    return when (effort.trim().lowercase()) {
        "minimal" -> "Trả lời gần như ngay, hầu như không suy nghĩ"
        "low" -> "Nhanh, hợp với việc đơn giản và sửa nhỏ"
        "medium" -> "Cân bằng giữa tốc độ và chất lượng"
        "high" -> "Suy nghĩ kỹ, hợp với đa số việc lập trình"
        "xhigh" -> "Suy nghĩ sâu cho việc khó, chậm và tốn token hơn"
        "max" -> "Suy nghĩ hết mức, chậm và tốn token nhất"
        else -> ""
    }
}

/**
 * Nhãn cho nút chọn model: "Opus 5.5 · Cao". Agent đã có chấm màu đứng trước nên không nhắc lại tên,
 * trừ khi chưa biết model lẫn mức suy nghĩ. Tên model đi qua `modelDisplay`.
 */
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

    val modelLabel = if (effectiveModelId.isNotEmpty()) {
        modelDisplay(agentId, effectiveModelId, matchedOpt?.label).name
    } else {
        ""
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

    return listOf(modelLabel, effortVi)
        .filter { it.isNotEmpty() }
        .joinToString(" · ")
        .ifEmpty { vis.shortBadge }
}

/** Danh sách model của agent; máy chủ cũ chỉ gửi ID thì dựng lựa chọn từ ID. */
private fun agentModelOptionsOf(agent: AgentDetail): List<AgentModelOption> =
    if (agent.modelOptions.isNotEmpty()) {
        agent.modelOptions
    } else {
        agent.models.map { mId ->
            val label = DaemonApi.prettifyModelLabel(mId)
            AgentModelOption(
                id = mId,
                label = label,
                efforts = listOf("low", "medium", "high", "xhigh", "max"),
                defaultEffort = "medium",
                isDefault = mId == agent.defaultModel,
                family = DaemonApi.inferModelFamily(agent.id, mId, label),
            )
        }
    }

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
    val allAgents = agentDetails.ifEmpty { DaemonApi.defaultAgentDetails }

    var selectedAgentId by rememberSaveable(initialAgentId) {
        mutableStateOf(initialAgentId.ifEmpty { "claude" })
    }
    val currentAgent = allAgents.firstOrNull { it.id.equals(selectedAgentId, ignoreCase = true) }
        ?: allAgents.first()

    val currentOptions = remember(currentAgent) { agentModelOptionsOf(currentAgent) }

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

    // Không tìm: gộp bí danh với ID đầy đủ cùng tên. Đang tìm: hiện mọi ID khớp để chọn được bản cố định.
    val modelGroups = remember(currentAgent.id, currentOptions, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) {
            buildModelPickerGroups(currentAgent.id, currentOptions)
        } else {
            val matched = currentOptions.filter { opt ->
                val d = modelDisplay(currentAgent.id, opt.id, opt.label)
                listOf(opt.id, opt.label, opt.family, opt.description, d.name, d.group, d.note)
                    .any { it.lowercase().contains(q) }
            }
            buildModelPickerGroups(currentAgent.id, matched, dedupe = false)
        }
    }

    // Model phiên đang chạy (chỉ khi mở từ phiên); "Mặc định" là model mặc định của agent
    val sessionModelId = if (showApplyToSessionButton && currentAgent.id.equals(initialAgentId, ignoreCase = true)) {
        initialModelId.trim()
    } else {
        ""
    }

    val effectiveOutEffort = if (supportedEfforts.isNotEmpty()) selectedEffort else ""

    AppDialog(
        title = "Model và mức suy nghĩ",
        onDismiss = onDismiss,
        subtitle = formatAgentModelEffortChipText(
            agentId = currentAgent.id,
            modelId = selectedModelId,
            effort = effectiveOutEffort,
            agentDetails = allAgents,
        ),
        maxWidth = 600.dp,
        actions = {
            AppButton(label = "Huỷ", onClick = onDismiss, kind = ButtonKind.Ghost)
            AppButton(
                label = "Đặt làm mặc định",
                onClick = {
                    onSetAsDefault(currentAgent.id, selectedModelId, effectiveOutEffort)
                    if (!showApplyToSessionButton) {
                        onDismiss()
                    }
                },
                kind = if (showApplyToSessionButton) ButtonKind.Ghost else ButtonKind.Primary,
                enabled = selectedModelId.isNotBlank(),
            )
            if (showApplyToSessionButton) {
                AppButton(
                    label = "Áp dụng cho phiên này",
                    onClick = {
                        onApplyToSession(currentAgent.id, selectedModelId, effectiveOutEffort)
                        onDismiss()
                    },
                    kind = ButtonKind.Primary,
                    enabled = selectedModelId.isNotBlank(),
                )
            }
        },
    ) {
        // Chọn agent (chấm màu nhận diện) + tải lại danh sách model
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                allAgents.forEach { agent ->
                    val agVis = agentVisualFor(agent.id)
                    ChoiceChip(
                        label = agVis.shortBadge,
                        selected = agent.id.equals(selectedAgentId, ignoreCase = true),
                        onClick = { selectedAgentId = agent.id },
                        dot = agVis.tint,
                    )
                }
            }
            if (onRefreshAgentModels != null) {
                Spacer(Modifier.width(8.dp))
                if (refreshingModels) {
                    Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                        SpinningRing(size = 14.dp, stroke = 1.8.dp)
                    }
                } else {
                    AppIconButton(
                        icon = Ic.REFRESH,
                        onClick = { onRefreshAgentModels(currentAgent.id) },
                        size = 44.dp,
                        iconSize = 16.dp,
                        contentDescription = "Tải lại danh sách model",
                    )
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        // Mức suy nghĩ (đổi thường xuyên hơn model) đặt trên danh sách để không bị bàn phím che;
        // chỉ hiện các mức model đang chọn hỗ trợ
        if (supportedEfforts.isNotEmpty()) {
            SectionHeader(text = "Mức suy nghĩ")
            val orderedSupported = CanonicalEffortOrder.filter { it in supportedEfforts } +
                supportedEfforts.filterNot { it in CanonicalEffortOrder }
            if (orderedSupported.size > 1) {
                EffortSegmentedControl(
                    levels = orderedSupported,
                    selected = selectedEffort,
                    onSelect = { selectedEffort = it },
                )
            }
            val hint = if (orderedSupported.size == 1) {
                "Model này chỉ có mức ${effortLabelVi(orderedSupported.first())}"
            } else {
                effortHintVi(selectedEffort)
            }
            if (hint.isNotEmpty()) {
                Text(
                    text = hint,
                    color = TextMuted,
                    fontSize = TextSize.caption,
                    lineHeight = 16.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 4.dp, top = 6.dp),
                )
            }
            Spacer(Modifier.height(12.dp))
        }

        // Ô tìm model (gõ ID lạ để dùng model tuỳ chỉnh)
        AppTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            placeholder = "Tìm model hoặc nhập ID tuỳ chỉnh",
            icon = Ic.SEARCH,
            modifier = Modifier.fillMaxWidth(),
            trailing = if (searchQuery.isNotEmpty()) {
                {
                    AppIconButton(
                        icon = Ic.CLOSE,
                        onClick = { searchQuery = "" },
                        size = 40.dp,
                        iconSize = 14.dp,
                        contentDescription = "Xoá tìm kiếm",
                    )
                }
            } else {
                null
            },
        )

        Spacer(Modifier.height(8.dp))

        val customCandidate = searchQuery.trim()
        val showCustomRow = customCandidate.isNotEmpty() &&
            currentOptions.none { it.id.equals(customCandidate, ignoreCase = true) }
        // Model đang chọn là ID lạ (không có trong danh sách): vẫn hiện để thấy đang dùng gì
        val orphanSelectedId = selectedModelId.trim().takeIf { sel ->
            customCandidate.isEmpty() && sel.isNotEmpty() &&
                currentOptions.none { it.id.equals(sel, ignoreCase = true) }
        }

        val onPickOption: (AgentModelOption) -> Unit = { opt ->
            selectedModelId = opt.id
            if (opt.efforts.isNotEmpty() && selectedEffort !in opt.efforts) {
                selectedEffort = opt.defaultEffort.ifEmpty {
                    opt.efforts.firstOrNull { it == "medium" } ?: opt.efforts.first()
                }
            }
        }

        // Mở bộ chọn hay đổi agent: cuộn tới model đang chọn
        val listState = remember(currentAgent.id) { LazyListState() }
        LaunchedEffect(currentAgent.id) {
            var index = if (orphanSelectedId != null) 2 else 0
            var target = -1
            for (g in modelGroups) {
                index++ // tiêu đề nhóm
                for (e in g.entries) {
                    if (target < 0 && e.matches(selectedModelId)) target = index
                    index++
                }
            }
            if (target > 2) listState.scrollToItem(target - 1)
        }

        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .heightIn(min = 160.dp, max = 420.dp)
                .selectableGroup(),
        ) {
            if (orphanSelectedId != null) {
                item(key = "orphan-header") {
                    SectionHeader(text = "ID tuỳ chỉnh", modifier = Modifier.padding(horizontal = 12.dp))
                }
                item(key = "orphan-$orphanSelectedId") {
                    ModelOptionRow(
                        name = modelDisplay(currentAgent.id, orphanSelectedId).name,
                        modelId = orphanSelectedId,
                        note = "",
                        tags = if (orphanSelectedId.equals(sessionModelId, ignoreCase = true)) {
                            listOf("Đang dùng" to StatusGreen)
                        } else {
                            emptyList()
                        },
                        selected = true,
                        onClick = {},
                    )
                }
            }

            modelGroups.forEach { group ->
                // Cả nhóm cùng miễn phí: ghi một lần ở tiêu đề thay vì lặp ở mọi hàng
                val groupFree = group.entries.size > 1 && group.entries.all { ModelTag.Free in it.display.tags }
                item(key = "group-${group.title}") {
                    SectionHeader(
                        text = group.title,
                        modifier = Modifier.padding(horizontal = 12.dp),
                        trailing = if (groupFree) {
                            { Badge(text = ModelTag.Free.label) }
                        } else {
                            null
                        },
                    )
                }
                items(group.entries, key = { "model-${it.option.id}" }) { entry ->
                    val pinnedChosen = entry.pinned?.id?.equals(selectedModelId, ignoreCase = true) == true
                    val shownOption = if (pinnedChosen) entry.pinned!! else entry.option
                    val shownDisplay = if (pinnedChosen) {
                        modelDisplay(currentAgent.id, shownOption.id, shownOption.label)
                    } else {
                        entry.display
                    }
                    val tags = buildList {
                        if (sessionModelId.isNotEmpty() && entry.matches(sessionModelId)) add("Đang dùng" to StatusGreen)
                        if (entry.option.isDefault || entry.pinned?.isDefault == true || entry.matches(currentAgent.defaultModel)) {
                            add("Mặc định" to null)
                        }
                        shownDisplay.tags
                            .filterNot { groupFree && it == ModelTag.Free }
                            .forEach { add(it.label to null) }
                    }
                    ModelOptionRow(
                        name = shownDisplay.name,
                        // Hàng gộp luôn hiện ID để biết đang dùng bí danh hay bản cố định
                        modelId = shownOption.id.takeIf { entry.pinned != null || shownDisplay.showId },
                        note = shownDisplay.note.ifEmpty { shownOption.description },
                        tags = tags,
                        selected = entry.matches(selectedModelId),
                        onClick = { if (!entry.matches(selectedModelId)) onPickOption(entry.option) },
                    )
                }
            }

            // Cho phép chọn ID model tuỳ chỉnh nếu gõ vào ô tìm kiếm
            if (showCustomRow) {
                item(key = "custom-model-input") {
                    if (modelGroups.isNotEmpty()) HDivider(Modifier.padding(vertical = 4.dp))
                    ModelOptionRow(
                        name = "Dùng ID tuỳ chỉnh",
                        modelId = customCandidate,
                        note = "",
                        tags = emptyList(),
                        selected = selectedModelId.equals(customCandidate, ignoreCase = true),
                        onClick = { selectedModelId = customCandidate },
                    )
                }
            }
        }
    }
}

// ───────────────────────────── Bộ chọn model của phiên (thả xuống) ─────────────────────────────

/** Một dòng trong bộ chọn thả xuống: tiêu đề nhóm hoặc một model chọn được. */
private sealed interface ModelDropItem {
    val key: String

    data class Header(override val key: String, val title: String, val free: Boolean) : ModelDropItem

    data class Model(
        override val key: String,
        val pickId: String,
        val option: AgentModelOption?,
        val name: String,
        val secondary: String,
        val secondaryMono: Boolean,
        val tags: List<Pair<String, Color?>>,
        val current: Boolean,
    ) : ModelDropItem
}

/** Mức suy nghĩ hợp lệ cho model: giữ mức muốn dùng nếu model hỗ trợ, không thì mức mặc định. */
private fun effortFor(option: AgentModelOption?, wanted: String, agentDefault: String): String {
    if (option == null) return ""
    val levels = option.efforts
    if (levels.isEmpty()) return ""
    val w = wanted.trim().lowercase()
    return when {
        w.isNotEmpty() && w in levels -> w
        option.defaultEffort.isNotBlank() -> option.defaultEffort
        agentDefault.isNotBlank() && agentDefault in levels -> agentDefault
        else -> levels.firstOrNull { it == "medium" } ?: levels.first()
    }
}

/**
 * Bộ chọn model của phiên dạng thả xuống, neo dưới nút model trên thanh trên (canh phải theo nút).
 * Đặt chung một `Box` với nút mở, như `AppMenu`. Agent của phiên không đổi được nên chỉ hiện model của
 * agent đó. Chọn model: áp dụng ngay rồi đóng. Đổi mức suy nghĩ: áp dụng ngay, vẫn mở
 * (`canApplyEffortNow = false` khi chưa có phiên: mức chỉ dùng cho lần chọn model sau).
 * Đóng khi chạm ra ngoài, Back, Esc. Phím ↑/↓ di chuyển, Enter chọn.
 */
@Composable
fun SessionModelDropdown(
    expanded: Boolean,
    onDismiss: () -> Unit,
    agentId: String,
    modelId: String,
    effort: String,
    agentDetails: List<AgentDetail>,
    onApply: (agentId: String, modelId: String, effort: String) -> Unit,
    onSetAsDefault: (agentId: String, modelId: String, effort: String) -> Unit,
    canApplyEffortNow: Boolean = true,
    refreshingModels: Boolean = false,
    onRefreshAgentModels: ((agentId: String) -> Unit)? = null,
    error: String? = null,
    onDismissError: (() -> Unit)? = null,
) {
    if (!expanded) return
    val density = LocalDensity.current
    val positionProvider = remember(density) {
        val gap = with(density) { 4.dp.roundToPx() }
        val margin = with(density) { 8.dp.roundToPx() }
        object : PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: IntRect,
                windowSize: IntSize,
                layoutDirection: LayoutDirection,
                popupContentSize: IntSize,
            ): IntOffset {
                val maxX = maxOf(margin, windowSize.width - popupContentSize.width - margin)
                val x = (anchorBounds.right - popupContentSize.width).coerceIn(margin, maxX)
                val below = anchorBounds.bottom + gap
                val y = if (below + popupContentSize.height <= windowSize.height - margin) {
                    below
                } else {
                    maxOf(margin, windowSize.height - margin - popupContentSize.height)
                }
                return IntOffset(x, y)
            }
        }
    }
    Popup(
        popupPositionProvider = positionProvider,
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true),
    ) {
        SessionModelDropdownContent(
            onDismiss = onDismiss,
            agentId = agentId,
            modelId = modelId,
            effort = effort,
            agentDetails = agentDetails,
            onApply = onApply,
            onSetAsDefault = onSetAsDefault,
            canApplyEffortNow = canApplyEffortNow,
            refreshingModels = refreshingModels,
            onRefreshAgentModels = onRefreshAgentModels,
            error = error,
            onDismissError = onDismissError,
        )
    }
}

@Composable
private fun SessionModelDropdownContent(
    onDismiss: () -> Unit,
    agentId: String,
    modelId: String,
    effort: String,
    agentDetails: List<AgentDetail>,
    onApply: (agentId: String, modelId: String, effort: String) -> Unit,
    onSetAsDefault: (agentId: String, modelId: String, effort: String) -> Unit,
    canApplyEffortNow: Boolean,
    refreshingModels: Boolean,
    onRefreshAgentModels: ((agentId: String) -> Unit)?,
    error: String?,
    onDismissError: (() -> Unit)?,
) {
    val allAgents = agentDetails.ifEmpty { DaemonApi.defaultAgentDetails }
    val agent = allAgents.firstOrNull { it.id.equals(agentId, ignoreCase = true) }
        ?: DaemonApi.defaultAgentDetails.firstOrNull { it.id.equals(agentId, ignoreCase = true) }
        ?: allAgents.first()
    val agentName = agentVisualFor(agent.id).shortBadge
    val options = remember(agent) { agentModelOptionsOf(agent) }

    // Phiên chưa đặt model riêng thì đang chạy model mặc định của agent (giống nhãn trên nút)
    val currentModelId = modelId.trim().ifEmpty { agent.defaultModel }
    val currentOption = options.firstOrNull { it.id.equals(currentModelId, ignoreCase = true) }
    var selectedEffort by remember(agent.id, currentModelId, effort) {
        mutableStateOf(effortFor(currentOption, effort, agent.defaultEffort))
    }
    val supported = currentOption?.efforts.orEmpty()
    val levels = CanonicalEffortOrder.filter { it in supported } + supported.filterNot { it in CanonicalEffortOrder }

    val baseGroups = remember(agent.id, options) { buildModelPickerGroups(agent.id, options) }
    val showSearch = baseGroups.sumOf { it.entries.size } > 8
    var query by rememberSaveable { mutableStateOf("") }
    val q = if (showSearch) query.trim() else ""

    // Không tìm: gộp bí danh với ID đầy đủ cùng tên. Đang tìm: hiện mọi ID khớp để chọn được bản cố định.
    val items = remember(agent, options, baseGroups, q, currentModelId) {
        val groups = if (q.isEmpty()) {
            baseGroups
        } else {
            val ql = q.lowercase()
            val matched = options.filter { opt ->
                val d = modelDisplay(agent.id, opt.id, opt.label)
                listOf(opt.id, opt.label, opt.family, opt.description, d.name, d.group, d.note)
                    .any { it.lowercase().contains(ql) }
            }
            buildModelPickerGroups(agent.id, matched, dedupe = false)
        }
        buildList<ModelDropItem> {
            // Model đang dùng là ID lạ (không có trong danh sách): vẫn hiện để thấy đang dùng gì
            val orphan = currentModelId.takeIf { id ->
                q.isEmpty() && id.isNotEmpty() && options.none { it.id.equals(id, ignoreCase = true) }
            }
            if (orphan != null) {
                add(ModelDropItem.Header("h-orphan", "ID tuỳ chỉnh", free = false))
                add(
                    ModelDropItem.Model(
                        key = "m-orphan", pickId = orphan, option = null,
                        name = modelDisplay(agent.id, orphan).name, secondary = orphan, secondaryMono = true,
                        tags = listOf("Đang dùng" to StatusGreen), current = true,
                    ),
                )
            }
            groups.forEach { g ->
                // Cả nhóm cùng miễn phí: ghi một lần ở tiêu đề thay vì lặp ở mọi hàng
                val groupFree = g.entries.size > 1 && g.entries.all { ModelTag.Free in it.display.tags }
                add(ModelDropItem.Header("h-${g.title}", g.title, groupFree))
                g.entries.forEach { e ->
                    val pinnedChosen = e.pinned?.id?.equals(currentModelId, ignoreCase = true) == true
                    val shown = if (pinnedChosen) e.pinned!! else e.option
                    val d = if (pinnedChosen) modelDisplay(agent.id, shown.id, shown.label) else e.display
                    val isCurrent = currentModelId.isNotEmpty() && e.matches(currentModelId)
                    val tags = buildList {
                        if (isCurrent) add("Đang dùng" to StatusGreen)
                        if (e.option.isDefault || e.pinned?.isDefault == true || e.matches(agent.defaultModel)) {
                            add("Mặc định" to null)
                        }
                        d.tags.filterNot { groupFree && it == ModelTag.Free }.forEach { add(it.label to null) }
                    }
                    // Chỉ hiện mã mono khi tên trùng mã; bỏ mã khỏi model đã có tên đẹp
                    val showId = d.name.equals(shown.id, ignoreCase = true)
                    add(
                        ModelDropItem.Model(
                            key = "m-${e.option.id}", pickId = e.option.id, option = e.option,
                            name = d.name,
                            secondary = if (showId) shown.id else d.note.ifEmpty { shown.description },
                            secondaryMono = showId,
                            tags = tags,
                            current = isCurrent,
                        ),
                    )
                }
            }
            // Gõ ID lạ vào ô tìm: cho dùng làm model tuỳ chỉnh
            if (q.isNotEmpty() && options.none { it.id.equals(q, ignoreCase = true) }) {
                val isCurrent = q.equals(currentModelId, ignoreCase = true)
                add(
                    ModelDropItem.Model(
                        key = "m-custom", pickId = q, option = null,
                        name = "Dùng ID tuỳ chỉnh", secondary = q, secondaryMono = true,
                        tags = if (isCurrent) listOf("Đang dùng" to StatusGreen) else emptyList(),
                        current = isCurrent,
                    ),
                )
            }
        }
    }
    val pickable = remember(items) { items.indices.filter { items[it] is ModelDropItem.Model } }
    val currentIndex = items.indexOfFirst { it is ModelDropItem.Model && it.current }
    // Mục đang trỏ bằng bàn phím: mở ra là model đang dùng; đang tìm thì là kết quả đầu
    var highlight by remember(items) {
        mutableIntStateOf(if (q.isEmpty() && currentIndex >= 0) currentIndex else pickable.firstOrNull() ?: -1)
    }

    val pick: (ModelDropItem.Model) -> Unit = { m ->
        // Chọn lại model đang dùng chỉ đóng, trừ khi lần áp dụng trước lỗi (chọn lại = thử lại)
        if (!m.current || error != null) {
            val eff = effortFor(m.option, selectedEffort, agent.defaultEffort)
            onApply(agent.id, m.pickId, eff)
        }
        onDismiss()
    }

    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    LaunchedEffect(agent.id) {
        if (currentIndex > 1) listState.scrollToItem(currentIndex - 1)
    }
    fun reveal(index: Int) {
        scope.launch {
            val info = listState.layoutInfo
            val item = info.visibleItemsInfo.firstOrNull { it.index == index }
            if (item == null) {
                listState.scrollToItem(maxOf(0, index - 1))
            } else {
                val end = info.viewportEndOffset - info.afterContentPadding
                val start = info.viewportStartOffset + info.beforeContentPadding
                when {
                    item.offset + item.size > end -> listState.scrollBy((item.offset + item.size - end).toFloat())
                    item.offset < start -> listState.scrollBy((item.offset - start).toFloat())
                }
            }
        }
    }
    fun move(delta: Int) {
        if (pickable.isEmpty()) return
        val pos = pickable.indexOf(highlight)
        val next = if (pos < 0) {
            if (delta > 0) 0 else pickable.lastIndex
        } else {
            (pos + delta).coerceIn(0, pickable.lastIndex)
        }
        highlight = pickable[next]
        reveal(highlight)
    }

    val config = LocalConfiguration.current
    // Chỉ focus ô tìm khi có bàn phím rời, để bàn phím ảo không bật lên che danh sách mỗi lần mở
    val hasHardwareKeyboard = config.keyboard == Configuration.KEYBOARD_QWERTY &&
        config.hardKeyboardHidden == Configuration.HARDKEYBOARDHIDDEN_NO
    val rootFocus = remember { FocusRequester() }
    val searchFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        runCatching {
            if (showSearch && hasHardwareKeyboard) searchFocus.requestFocus() else rootFocus.requestFocus()
        }
    }

    val shape = RoundedCornerShape(Radius.md)
    val popupWidth = minOf(380.dp, config.screenWidthDp.dp - 16.dp)
    val maxHeight = config.screenHeightDp.dp * 0.65f

    Column(
        modifier = Modifier
            .width(popupWidth)
            .heightIn(max = maxHeight)
            .shadow(8.dp, shape)
            .clip(shape)
            .background(PanelBg)
            .border(1.dp, Hairline, shape)
            .onPreviewKeyEvent { ev ->
                if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (ev.key) {
                    Key.Escape -> {
                        onDismiss()
                        true
                    }
                    Key.DirectionDown -> {
                        move(1)
                        true
                    }
                    Key.DirectionUp -> {
                        move(-1)
                        true
                    }
                    Key.Enter, Key.NumPadEnter -> {
                        (items.getOrNull(highlight) as? ModelDropItem.Model)?.let(pick)
                        true
                    }
                    else -> false
                }
            }
            .focusRequester(rootFocus)
            .focusable()
            .padding(top = 8.dp),
    ) {
        if (showSearch) {
            AppTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = "Tìm model hoặc nhập ID",
                icon = Ic.SEARCH,
                focusRequester = searchFocus,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = {
                    (items.getOrNull(highlight) as? ModelDropItem.Model)?.let(pick)
                }),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp),
                trailing = if (query.isNotEmpty()) {
                    {
                        AppIconButton(
                            icon = Ic.CLOSE,
                            onClick = { query = "" },
                            size = 36.dp,
                            iconSize = 14.dp,
                            contentDescription = "Xoá tìm kiếm",
                        )
                    }
                } else {
                    null
                },
            )
            Spacer(Modifier.height(8.dp))
        }

        // Mức suy nghĩ của model đang dùng: đổi là áp dụng ngay
        if (levels.isNotEmpty()) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
                if (levels.size > 1) {
                    EffortSegmentedControl(
                        levels = levels,
                        selected = selectedEffort,
                        onSelect = { eff ->
                            if (!eff.equals(selectedEffort, ignoreCase = true) || error != null) {
                                selectedEffort = eff
                                if (canApplyEffortNow) onApply(agent.id, modelId.trim(), eff)
                            }
                        },
                        itemHeight = 36.dp,
                    )
                }
                val hint = if (levels.size == 1) {
                    "Model này chỉ có mức ${effortLabelVi(levels.first())}"
                } else {
                    effortHintVi(selectedEffort)
                }
                if (hint.isNotEmpty()) {
                    Text(
                        text = hint,
                        color = TextMuted,
                        fontSize = TextSize.caption,
                        lineHeight = 16.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 4.dp, top = 4.dp),
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
        }

        if (!error.isNullOrEmpty()) {
            InlineNotice(
                text = error,
                kind = NoticeKind.Error,
                onDismiss = onDismissError,
                modifier = Modifier.padding(start = 8.dp, end = 8.dp, bottom = 8.dp),
            )
        }

        HDivider()

        if (items.isEmpty()) {
            Text(
                text = "Chưa có danh sách model. Tải lại để lấy.",
                color = TextMuted,
                fontSize = TextSize.body,
                lineHeight = 19.sp,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
            )
        } else {
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .selectableGroup(),
            ) {
                itemsIndexed(items, key = { _, it -> it.key }) { index, item ->
                    when (item) {
                        is ModelDropItem.Header -> DropdownGroupHeader(item.title, item.free)
                        is ModelDropItem.Model -> DropdownModelRow(
                            item = item,
                            highlighted = index == highlight,
                            onClick = { pick(item) },
                        )
                    }
                }
            }
        }

        HDivider()

        // Đặt model + mức đang dùng làm mặc định của agent; tải lại danh sách model
        val isDefaultAlready = currentModelId.equals(agent.defaultModel, ignoreCase = true) &&
            (selectedEffort.isEmpty() || selectedEffort.equals(agent.defaultEffort, ignoreCase = true))
        val canSetDefault = !isDefaultAlready && currentModelId.isNotBlank()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 44.dp)
                    .clip(RoundedCornerShape(Radius.sm))
                    .clickable(enabled = canSetDefault, role = Role.Button) {
                        onSetAsDefault(agent.id, currentModelId, selectedEffort)
                        onDismiss()
                    }
                    .padding(horizontal = 8.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(
                    text = if (isDefaultAlready) "Đang là mặc định của $agentName" else "Đặt làm mặc định cho $agentName",
                    color = if (canSetDefault) TextSecondary else TextMuted,
                    fontSize = TextSize.body,
                    lineHeight = 19.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (onRefreshAgentModels != null) {
                Spacer(Modifier.width(8.dp))
                if (refreshingModels) {
                    Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                        SpinningRing(size = 14.dp, stroke = 1.8.dp)
                    }
                } else {
                    AppIconButton(
                        icon = Ic.REFRESH,
                        onClick = { onRefreshAgentModels(agent.id) },
                        size = 40.dp,
                        iconSize = 16.dp,
                        contentDescription = "Tải lại danh sách model",
                    )
                }
            }
        }
    }
}

/** Tiêu đề nhóm nhỏ trong bộ chọn thả xuống. */
@Composable
private fun DropdownGroupHeader(title: String, free: Boolean) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            color = TextMuted,
            fontSize = TextSize.caption,
            lineHeight = 16.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (free) Badge(text = ModelTag.Free.label)
    }
}

/**
 * Một model trong bộ chọn thả xuống, một dòng 44dp: tên, nhãn, chú thích hoặc mã (mờ, căn phải cố
 * định trước vùng dấu tích), dấu tích ở model đang dùng. Mục đang trỏ bằng bàn phím có nền nổi.
 */
@Composable
private fun DropdownModelRow(
    item: ModelDropItem.Model,
    highlighted: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .clip(RoundedCornerShape(Radius.sm))
            .background(if (highlighted) ElevatedSurface else Color.Transparent)
            .selectable(selected = item.current, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Cụm trái chiếm trọn khoảng trống còn lại để ghi chú/mã và dấu tích cố định sát mép phải
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = item.name,
                color = TextPrimary,
                fontSize = TextSize.body,
                lineHeight = 19.sp,
                fontWeight = if (item.current) FontWeight.Medium else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            item.tags.forEach { (tag, color) ->
                Spacer(Modifier.width(6.dp))
                if (color != null) Badge(text = tag, color = color) else Badge(text = tag)
            }
        }
        if (item.secondary.isNotEmpty()) {
            Spacer(Modifier.width(8.dp))
            Text(
                text = item.secondary,
                color = TextMuted,
                fontSize = TextSize.caption,
                lineHeight = 16.sp,
                fontFamily = if (item.secondaryMono) MonoFont else AppFont,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.End,
                modifier = Modifier.widthIn(max = 140.dp),
            )
        }
        Spacer(Modifier.width(8.dp))
        Box(Modifier.size(18.dp), contentAlignment = Alignment.Center) {
            if (item.current) LineIcon(Ic.CHECK, TextPrimary, size = 16.dp, stroke = 2.dp)
        }
    }
}

/**
 * Thanh chọn mức suy nghĩ: các mức chia đều một rãnh nền thẻ; mức đang chọn nền nổi, chữ đậm.
 * Mỗi ô cao 44dp (bản gọn trong bộ chọn thả xuống: 36dp).
 */
@Composable
private fun EffortSegmentedControl(
    levels: List<String>,
    selected: String,
    onSelect: (String) -> Unit,
    itemHeight: Dp = 44.dp,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .surfaceCard(radius = Radius.md, bg = CardSurface)
            .padding(4.dp)
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        levels.forEach { eff ->
            val isSelected = selected.equals(eff, ignoreCase = true)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(itemHeight)
                    .clip(RoundedCornerShape(Radius.sm))
                    .background(if (isSelected) ElevatedSurface else Color.Transparent)
                    .selectable(selected = isSelected, role = Role.RadioButton, onClick = { onSelect(eff) }),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = effortLabelVi(eff),
                    color = if (isSelected) TextPrimary else TextSecondary,
                    // Sáu mức trong khung hẹp: chữ nhỏ một bậc cho vừa ("Tối thiểu")
                    fontSize = if (itemHeight < 44.dp && levels.size > 5) TextSize.caption else TextSize.body,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = if (itemHeight < 44.dp) 4.dp else 8.dp),
                )
            }
        }
    }
}

/**
 * Một model trong danh sách: tên gọn + các nhãn trên dòng đầu; chú thích và ID (mono, chỉ khi khác tên)
 * ở dòng dưới. Đang chọn: nền nổi và dấu tích; chỗ dấu tích luôn giữ để tên không xê dịch.
 */
@Composable
private fun ModelOptionRow(
    name: String,
    modelId: String?,
    note: String,
    tags: List<Pair<String, Color?>>,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(RoundedCornerShape(Radius.md))
            .background(if (selected) ElevatedSurface else Color.Transparent)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = name,
                    color = TextPrimary,
                    fontSize = TextSize.body,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                tags.forEach { (text, color) ->
                    if (color != null) Badge(text = text, color = color) else Badge(text = text)
                }
            }
            if (note.isNotEmpty() || !modelId.isNullOrEmpty()) {
                Row(
                    modifier = Modifier.padding(top = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (note.isNotEmpty()) {
                        Text(
                            text = note,
                            color = TextMuted,
                            fontSize = TextSize.caption,
                            lineHeight = 16.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }
                    if (note.isNotEmpty() && !modelId.isNullOrEmpty()) {
                        Text(text = " · ", color = TextMuted, fontSize = TextSize.caption, lineHeight = 16.sp)
                    }
                    if (!modelId.isNullOrEmpty()) {
                        Text(
                            text = modelId,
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
        }
        Spacer(Modifier.width(8.dp))
        Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
            if (selected) LineIcon(Ic.CHECK, TextPrimary, size = 18.dp, stroke = 2.dp)
        }
    }
}

// ───────────────────────────── Section 5: Auto-Compact Settings & Chat Divider ─────────────────────────────

/**
 * Mục cài đặt tự thu gọn ngữ cảnh: hàng phẳng trên nền màn, không thẻ (tiêu đề mục do nơi gọi đặt).
 * Ngưỡng chọn bằng một dãy nấc 50…95 % (một điều khiển cho một giá trị).
 */
@Composable
fun AutoCompactSettingsCard(
    globalConfig: AutoCompactConfig,
    byAgentConfig: Map<String, AutoCompactConfig>,
    onUpdateGlobal: (AutoCompactConfig) -> Unit,
    onUpdateByAgent: (Map<String, AutoCompactConfig?>) -> Unit,
    modifier: Modifier = Modifier,
) {
    var showPerAgentOverrides by rememberSaveable { mutableStateOf(byAgentConfig.isNotEmpty()) }
    val currentStopPercent = snapToAutoCompactStop(globalConfig.percent)

    fun updatedOverrides(agId: String, cfg: AutoCompactConfig?): Map<String, AutoCompactConfig?> {
        val updated = byAgentConfig.mapValues<String, AutoCompactConfig, AutoCompactConfig?> { it.value }.toMutableMap()
        updated[agId] = cfg
        return updated
    }

    Column(modifier = modifier.fillMaxWidth()) {
        SettingRow(
            title = "Tự thu gọn ngữ cảnh",
            hint = "Khi ngữ cảnh đạt ngưỡng, agent tự thu gọn hội thoại để giảm chi phí mỗi lượt.",
            control = {
                AppSwitch(
                    checked = globalConfig.enabled,
                    onCheckedChange = { enabled ->
                        onUpdateGlobal(globalConfig.copy(enabled = enabled, percent = currentStopPercent))
                    },
                )
            },
        )

        SettingRow(
            title = "Ngưỡng thu gọn",
            hint = if (globalConfig.enabled) {
                "Phần trăm cửa sổ ngữ cảnh đã dùng thì bắt đầu thu gọn."
            } else {
                "Đang tắt. Bật Tự thu gọn ngữ cảnh để dùng ngưỡng này."
            },
        )
        AutoCompactStopChips(
            selectedPercent = currentStopPercent,
            enabled = globalConfig.enabled,
            onSelect = { pct ->
                if (pct != globalConfig.percent) onUpdateGlobal(globalConfig.copy(percent = pct))
            },
        )

        Spacer(Modifier.height(8.dp))

        // Ghi đè riêng theo từng agent, gập lại được
        SettingRow(
            title = "Đặt riêng theo agent",
            hint = if (byAgentConfig.isNotEmpty()) "${byAgentConfig.size} agent có ngưỡng riêng" else "",
            onClick = { showPerAgentOverrides = !showPerAgentOverrides },
            control = {
                LineIcon(
                    d = if (showPerAgentOverrides) Ic.CHEVRON_DOWN else Ic.CHEVRON_RIGHT,
                    color = TextMuted,
                    size = 16.dp,
                )
            },
        )

        AnimatedVisibility(
            visible = showPerAgentOverrides,
            enter = expandVertically(tween(180)) + fadeIn(tween(180)),
            exit = shrinkVertically(tween(180)) + fadeOut(tween(180)),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                listOf("claude", "codex", "agy", "opencode").forEach { agId ->
                    val vis = agentVisualFor(agId)
                    val overrideCfg = byAgentConfig[agId]
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        StatusDot(vis.tint, size = 7.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = vis.displayName,
                            color = TextPrimary,
                            fontSize = TextSize.body,
                            lineHeight = 20.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (overrideCfg == null) {
                            Text(
                                text = "Theo chung · ${if (globalConfig.enabled) "$currentStopPercent%" else "tắt"}",
                                color = TextMuted,
                                fontSize = TextSize.caption,
                                style = AppTextStyle.copy(fontFeatureSettings = "tnum"),
                            )
                            Spacer(Modifier.width(8.dp))
                            AppButton(
                                label = "Đặt riêng",
                                onClick = {
                                    onUpdateByAgent(
                                        updatedOverrides(
                                            agId,
                                            AutoCompactConfig(enabled = globalConfig.enabled, percent = globalConfig.percent),
                                        ),
                                    )
                                },
                                kind = ButtonKind.Ghost,
                                compact = true,
                            )
                        } else {
                            AppButton(
                                label = "Theo chung",
                                onClick = { onUpdateByAgent(updatedOverrides(agId, null)) },
                                kind = ButtonKind.Ghost,
                                compact = true,
                            )
                            Spacer(Modifier.width(8.dp))
                            AppSwitch(
                                checked = overrideCfg.enabled,
                                onCheckedChange = { en ->
                                    onUpdateByAgent(updatedOverrides(agId, overrideCfg.copy(enabled = en)))
                                },
                            )
                        }
                    }

                    if (overrideCfg != null) {
                        AutoCompactStopChips(
                            selectedPercent = snapToAutoCompactStop(overrideCfg.percent),
                            enabled = overrideCfg.enabled,
                            onSelect = { pct ->
                                onUpdateByAgent(updatedOverrides(agId, overrideCfg.copy(percent = pct)))
                            },
                            modifier = Modifier.padding(start = 17.dp, bottom = 8.dp),
                        )
                    }
                }
            }
        }
    }
}

/** Dãy nấc ngưỡng 50, 60, 70, 75, 80, 85, 90, 95 %: ChoiceChip 40dp, số dùng chữ số đều cột. */
@Composable
private fun AutoCompactStopChips(
    selectedPercent: Int,
    enabled: Boolean,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        AutoCompactStops.forEach { stopPct ->
            ChoiceChip(
                label = "$stopPct%",
                selected = stopPct == selectedPercent,
                onClick = { onSelect(stopPct) },
                enabled = enabled,
            )
        }
    }
}

@Composable
fun CompactedContextDividerRow(item: TimelineItem.CompactedNotice) {
    val tokenNote = when {
        item.beforeTokens > 0L && item.afterTokens > 0L ->
            " · ${formatTokenCount(item.beforeTokens)} → ${formatTokenCount(item.afterTokens)}"
        item.beforeTokens > 0L ->
            " · ${formatTokenCount(item.beforeTokens)}"
        item.detail.isNotBlank() ->
            " · ${item.detail}"
        else -> ""
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f).height(1.dp).background(Hairline))
        Text(
            text = "Đã thu gọn ngữ cảnh$tokenNote",
            color = TextMuted,
            fontSize = TextSize.caption,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 12.dp),
            style = AppTextStyle.copy(fontFeatureSettings = "tnum"),
        )
        Box(Modifier.weight(1f).height(1.dp).background(Hairline))
    }
}
