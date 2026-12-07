package vn.trungthanh.turboandroid

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Chuẩn hoá mã chế độ quyền kế hoạch về mã canonical của daemon/app. */
fun normalizePlanPermissionMode(rawMode: String?): String {
    return when (rawMode?.trim()) {
        "acceptEdits", "accept-edits" -> "accept-edits"
        "auto", "easy", "default" -> "auto"
        "manual", "strict" -> "manual"
        "plan" -> "plan"
        "bypass", "bypassPermissions" -> "bypass"
        else -> rawMode?.trim().orEmpty()
    }
}

/** Nhãn tiếng Việt cho chế độ quyền sau khi duyệt kế hoạch. */
fun planModeDisplayLabel(rawMode: String?): String {
    return when (normalizePlanPermissionMode(rawMode)) {
        "accept-edits" -> "Tự sửa tệp"
        "auto" -> "Tự động"
        "manual" -> "Hỏi từng bước"
        "plan" -> "Lập kế hoạch"
        "bypass" -> "Bỏ qua hỏi"
        else -> ""
    }
}

// ───────────────────────────── Thẻ "Agent hỏi" (D1) ─────────────────────────────

/**
 * Thẻ câu hỏi của agent trong timeline chat.
 * Khi đang chờ: hiện từng câu với lựa chọn radio/checkbox và ô "Khác…", nút Primary "Trả lời".
 * Khi đã trả lời hoặc đã huỷ (kể cả khi phát lại lịch sử): thu gọn thành trạng thái chỉ đọc.
 */
@Composable
fun AgentQuestionCard(
    item: TimelineItem.AgentQuestion,
    sessionId: String,
    daemonUrl: String,
    daemonToken: String,
    onAnswered: (questionId: String, answerSummary: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (item.resolved) {
        val statusText = when {
            item.cancelled -> "Đã huỷ"
            item.answerSummary.isNotBlank() -> "Đã trả lời: ${item.answerSummary}"
            else -> "Đã trả lời"
        }
        Row(
            modifier = modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp)
                .surfaceCard(radius = Radius.md, bg = CardSurface)
                .padding(horizontal = 16.dp.spaced, vertical = 12.dp.spaced),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LineIcon(
                d = if (item.cancelled) Ic.CLOSE else Ic.CHECK,
                color = if (item.cancelled) TextMuted else StatusGreen,
                size = 16.dp,
                stroke = 1.8.dp,
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = "Agent hỏi",
                    color = TextMuted,
                    fontSize = TextSize.caption,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = statusText,
                    color = if (item.cancelled) TextMuted else TextSecondary,
                    fontSize = TextSize.body,
                    lineHeight = 20.sp,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        return
    }

    val scope = rememberCoroutineScope()
    // Trạng thái lựa chọn theo chỉ số câu hỏi trong thẻ.
    val singleSelections = remember(item.questionId) { mutableStateMapOf<Int, String>() }
    val multiSelections = remember(item.questionId) { mutableStateMapOf<Int, Set<String>>() }
    val customTexts = remember(item.questionId) { mutableStateMapOf<Int, String>() }
    var submitting by remember(item.questionId) { mutableStateOf(false) }
    var submitError by remember(item.questionId) { mutableStateOf<String?>(null) }

    // Đủ câu trả lời khi mọi câu hỏi con đều có ít nhất một lựa chọn hoặc chữ tự nhập.
    val canSubmit = item.questions.isNotEmpty() && item.questions.indices.all { idx ->
        val q = item.questions[idx]
        val custom = customTexts[idx].orEmpty().trim()
        if (q.multiSelect) {
            multiSelections[idx].orEmpty().isNotEmpty() || custom.isNotEmpty()
        } else {
            !singleSelections[idx].isNullOrBlank() || custom.isNotEmpty()
        }
    }

    fun submitAnswers() {
        if (submitting || !canSubmit) return
        if (sessionId.isBlank()) {
            submitError = "Không xác định được phiên hiện tại để gửi câu trả lời."
            return
        }
        val answersMap = LinkedHashMap<String, Any>()
        val summaryParts = ArrayList<String>()
        val duplicateQuestionTexts = item.questions
            .groupingBy { it.question }
            .eachCount()
            .filterValues { it > 1 }
            .keys

        item.questions.forEachIndexed { idx, q ->
            val key = when {
                q.question.isBlank() -> q.id.ifEmpty { "q_${idx + 1}" }
                q.question in duplicateQuestionTexts && q.id.isNotBlank() -> q.id
                else -> q.question
            }
            val custom = customTexts[idx].orEmpty().trim()
            if (q.multiSelect) {
                val chosenSet = multiSelections[idx].orEmpty()
                val ordered = ArrayList<String>()
                for (opt in q.options) {
                    if (opt.label in chosenSet) ordered.add(opt.label)
                }
                if (custom.isNotEmpty() && custom !in ordered) {
                    ordered.add(custom)
                }
                answersMap[key] = ordered
                if (ordered.isNotEmpty()) {
                    summaryParts.add(ordered.joinToString(", "))
                }
            } else {
                val chosen = singleSelections[idx]?.takeIf { it.isNotBlank() } ?: custom
                answersMap[key] = chosen
                if (chosen.isNotEmpty()) {
                    summaryParts.add(chosen)
                }
            }
        }

        val summary = summaryParts.joinToString("; ")
        submitting = true
        submitError = null
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.answerQuestion(
                    baseUrl = daemonUrl,
                    token = daemonToken,
                    sessionId = sessionId,
                    questionId = item.questionId,
                    answers = answersMap,
                )
            }
            submitting = false
            res.onSuccess {
                onAnswered(item.questionId, summary)
            }.onFailure { err ->
                submitError = "Không gửi được câu trả lời: ${err.message ?: "lỗi kết nối"}"
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .surfaceCard(radius = Radius.md, bg = CardSurface)
            .padding(16.dp.spaced),
    ) {
        Text(
            text = "Agent hỏi",
            color = TextMuted,
            fontSize = TextSize.caption,
            lineHeight = 16.sp,
            fontWeight = FontWeight.Medium,
        )
        Spacer(Modifier.height(8.dp.spaced))

        item.questions.forEachIndexed { idx, q ->
            if (idx > 0) {
                Spacer(Modifier.height(12.dp.spaced))
                HDivider()
                Spacer(Modifier.height(12.dp.spaced))
            }
            if (q.header.isNotEmpty() && q.header != q.question) {
                Text(
                    text = q.header,
                    color = TextMuted,
                    fontSize = TextSize.caption,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.Medium,
                )
                Spacer(Modifier.height(2.dp))
            }
            Text(
                text = q.question,
                color = TextPrimary,
                fontSize = TextSize.body,
                lineHeight = 20.sp,
                fontWeight = FontWeight.Medium,
            )
            Spacer(Modifier.height(8.dp.spaced))

            if (q.options.isNotEmpty()) {
                if (q.multiSelect) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        val chosenSet = multiSelections[idx].orEmpty()
                        q.options.forEach { opt ->
                            val isChecked = opt.label in chosenSet
                            AppCheckbox(
                                checked = isChecked,
                                onCheckedChange = { checked ->
                                    val next = if (checked) chosenSet + opt.label else chosenSet - opt.label
                                    multiSelections[idx] = next
                                    submitError = null
                                },
                                label = opt.label,
                                hint = opt.description,
                                enabled = !submitting,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectableGroup(),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        val currentSelected = singleSelections[idx]
                        q.options.forEach { opt ->
                            val isSelected = currentSelected == opt.label
                            QuestionRadioRow(
                                label = opt.label,
                                description = opt.description,
                                selected = isSelected,
                                enabled = !submitting,
                                onClick = {
                                    singleSelections[idx] = opt.label
                                    customTexts[idx] = ""
                                    submitError = null
                                },
                            )
                        }
                    }
                }
                Spacer(Modifier.height(8.dp.spaced))
            }

            AppTextField(
                value = customTexts[idx].orEmpty(),
                onValueChange = { text ->
                    customTexts[idx] = text
                    if (!q.multiSelect && text.isNotEmpty()) {
                        singleSelections.remove(idx)
                    }
                    submitError = null
                },
                placeholder = if (q.options.isNotEmpty()) "Khác…" else "Nhập câu trả lời…",
                singleLine = false,
                minHeight = 44.dp,
                enabled = !submitting,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        if (submitError != null) {
            Spacer(Modifier.height(12.dp.spaced))
            InlineNotice(
                text = submitError.orEmpty(),
                kind = NoticeKind.Error,
                onDismiss = { submitError = null },
            )
        }

        Spacer(Modifier.height(12.dp.spaced))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AppButton(
                label = "Trả lời",
                onClick = { submitAnswers() },
                kind = ButtonKind.Primary,
                enabled = canSubmit && !submitting,
                loading = submitting,
            )
        }
    }
}

/** Một hàng lựa chọn đơn (radio) cao tối thiểu 44dp, chạm cả dòng. */
@Composable
private fun QuestionRadioRow(
    label: String,
    description: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val ringColor = when {
        !enabled -> TextMuted.copy(alpha = 0.5f)
        selected -> ClaudeAmber
        else -> TextMuted
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .clip(RoundedCornerShape(Radius.md))
            .background(if (selected) ElevatedSurface else Color.Transparent)
            .selectable(
                selected = selected,
                enabled = enabled,
                role = Role.RadioButton,
                onClick = onClick,
            )
            .padding(horizontal = 10.dp.spaced, vertical = 8.dp.spaced),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(20.dp)
                .clip(CircleShape)
                .border(1.5.dp, ringColor, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(ringColor),
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = label,
                color = if (enabled) TextPrimary else TextMuted,
                fontSize = TextSize.body,
                lineHeight = 20.sp,
                fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            )
            if (description.isNotEmpty()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = description,
                    color = TextMuted,
                    fontSize = TextSize.caption,
                    lineHeight = 16.sp,
                )
            }
        }
    }
}

// ───────────────────────────── Thẻ "Kế hoạch đề xuất" (A1) ─────────────────────────────

/**
 * Thẻ kế hoạch đề xuất của agent trong timeline chat.
 * Có viền trái màu nhấn, nội dung Markdown và các nút duyệt/sửa/tiếp tục lập kế hoạch.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlanProposalCard(
    item: TimelineItem.PlanProposal,
    sessionId: String,
    daemonUrl: String,
    daemonToken: String,
    onDecided: (planId: String, decision: String, mode: String?) -> Unit,
    onOpenFile: ((path: String) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    // Daemon chấp nhận 'acceptEdits' (→ 'accept-edits') và 'auto'.
    var selectedMode by rememberSaveable(item.planId) { mutableStateOf("acceptEdits") }
    var showModeMenu by remember(item.planId) { mutableStateOf(false) }
    var showFeedbackBox by rememberSaveable(item.planId) { mutableStateOf(false) }
    var feedbackText by rememberSaveable(item.planId) { mutableStateOf("") }
    var submittingAction by remember(item.planId) { mutableStateOf<String?>(null) }
    var submitError by remember(item.planId) { mutableStateOf<String?>(null) }
    val feedbackFocusRequester = remember { FocusRequester() }
    val submitting = submittingAction != null

    LaunchedEffect(showFeedbackBox) {
        if (showFeedbackBox) {
            delay(80L)
            runCatching { feedbackFocusRequester.requestFocus() }
        }
    }

    fun submitDecision(
        decision: String,
        actionTag: String,
        mode: String? = null,
        feedback: String? = null,
    ) {
        if (submitting) return
        if (sessionId.isBlank()) {
            submitError = "Không xác định được phiên hiện tại để gửi quyết định."
            return
        }
        submittingAction = actionTag
        submitError = null
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                DaemonApi.decidePlan(
                    baseUrl = daemonUrl,
                    token = daemonToken,
                    sessionId = sessionId,
                    planId = item.planId,
                    decision = decision,
                    mode = mode,
                    feedback = feedback,
                )
            }
            submittingAction = null
            res.onSuccess { appliedMode ->
                showFeedbackBox = false
                val effectiveMode = if (decision == "approve") {
                    appliedMode?.ifEmpty { null } ?: normalizePlanPermissionMode(mode)
                } else {
                    null
                }
                onDecided(item.planId, decision, effectiveMode)
            }.onFailure { err ->
                submitError = "Không gửi được quyết định kế hoạch: ${err.message ?: "lỗi kết nối"}"
            }
        }
    }

    val accentStripeColor = if (item.resolved) ClaudeAmber.copy(alpha = 0.45f) else ClaudeAmber
    val showStepsBlock = remember(item.text, item.steps) {
        item.steps.isNotEmpty() && (
            item.text.isBlank() || item.steps.any { !item.text.contains(it.text, ignoreCase = true) }
        )
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .surfaceCard(radius = Radius.md, bg = CardSurface)
            .drawBehind {
                drawRect(
                    color = accentStripeColor,
                    topLeft = Offset.Zero,
                    size = Size(width = 3.dp.toPx(), height = size.height),
                )
            }
            .padding(
                start = 16.dp.spaced + 3.dp,
                end = 16.dp.spaced,
                top = 14.dp.spaced,
                bottom = 14.dp.spaced,
            ),
    ) {
        Text(
            text = "Kế hoạch đề xuất",
            color = TextPrimary,
            fontSize = TextSize.body,
            lineHeight = 20.sp,
            fontWeight = FontWeight.SemiBold,
        )

        if (item.text.isNotBlank()) {
            Spacer(Modifier.height(10.dp.spaced))
            SelectionContainer {
                MarkdownText(
                    markdown = item.text,
                    textColor = TextPrimary,
                    fontSize = TextSize.reading,
                    onOpenFile = onOpenFile,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        if (showStepsBlock) {
            Spacer(Modifier.height(10.dp.spaced))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                item.steps.forEachIndexed { idx, step ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Text(
                            text = "${idx + 1}.",
                            color = TextMuted,
                            fontSize = TextSize.body,
                            lineHeight = 20.sp,
                            style = AppTextStyle.copy(fontFeatureSettings = "tnum"),
                            modifier = Modifier.width(24.dp),
                        )
                        Text(
                            text = step.text,
                            color = TextPrimary,
                            fontSize = TextSize.body,
                            lineHeight = 20.sp,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(14.dp.spaced))
        HDivider()
        Spacer(Modifier.height(12.dp.spaced))

        if (item.resolved) {
            val (statusIcon, statusTint, statusLabel) = when {
                item.cancelled -> Triple(Ic.CLOSE, TextMuted, "Đã huỷ")
                item.decision == "approve" -> {
                    val modeLabel = planModeDisplayLabel(item.mode)
                    val label = if (modeLabel.isNotEmpty()) "Đã duyệt · $modeLabel" else "Đã duyệt"
                    Triple(Ic.CHECK, StatusGreen, label)
                }
                else -> Triple(Ic.EDIT, TextSecondary, "Đã yêu cầu sửa")
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LineIcon(d = statusIcon, color = statusTint, size = 16.dp, stroke = 1.8.dp)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = statusLabel,
                    color = if (item.cancelled) TextMuted else TextSecondary,
                    fontSize = TextSize.body,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        } else {
            if (submitError != null) {
                InlineNotice(
                    text = submitError.orEmpty(),
                    kind = NoticeKind.Error,
                    onDismiss = { submitError = null },
                )
                Spacer(Modifier.height(10.dp.spaced))
            }

            if (showFeedbackBox) {
                AppTextField(
                    value = feedbackText,
                    onValueChange = {
                        feedbackText = it
                        submitError = null
                    },
                    label = "Phản hồi sửa kế hoạch",
                    placeholder = "Nêu phần cần thay đổi hoặc bổ sung…",
                    singleLine = false,
                    minHeight = 76.dp,
                    enabled = !submitting,
                    focusRequester = feedbackFocusRequester,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(10.dp.spaced))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AppButton(
                        label = "Huỷ",
                        onClick = {
                            showFeedbackBox = false
                            submitError = null
                        },
                        kind = ButtonKind.Ghost,
                        enabled = !submitting,
                    )
                    AppButton(
                        label = "Gửi phản hồi",
                        onClick = {
                            submitDecision(
                                decision = "reject",
                                actionTag = "reject_feedback",
                                feedback = feedbackText.trim(),
                            )
                        },
                        kind = ButtonKind.Primary,
                        enabled = feedbackText.trim().isNotEmpty() && !submitting,
                        loading = submittingAction == "reject_feedback",
                    )
                }
            } else {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    // Nút duyệt chính kèm menu nhỏ chọn chế độ sau khi duyệt.
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AppButton(
                            label = "Làm theo kế hoạch",
                            onClick = {
                                submitDecision(
                                    decision = "approve",
                                    actionTag = "approve",
                                    mode = selectedMode,
                                )
                            },
                            kind = ButtonKind.Primary,
                            enabled = !submitting,
                            loading = submittingAction == "approve",
                        )
                        Box {
                            Row(
                                modifier = Modifier
                                    .height(44.dp)
                                    .clip(RoundedCornerShape(Radius.md))
                                    .background(if (submitting) ElevatedSurface.copy(alpha = 0.5f) else ElevatedSurface)
                                    .clickable(
                                        enabled = !submitting,
                                        role = Role.Button,
                                        onClick = { showModeMenu = true },
                                    )
                                    .padding(horizontal = 10.dp.spaced),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = planModeDisplayLabel(selectedMode),
                                    color = if (submitting) TextMuted else TextPrimary,
                                    fontSize = TextSize.body,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(Modifier.width(4.dp))
                                LineIcon(
                                    d = Ic.CHEVRON_DOWN,
                                    color = TextMuted,
                                    size = 14.dp,
                                    stroke = 1.8.dp,
                                )
                            }
                            AppMenu(
                                expanded = showModeMenu,
                                onDismiss = { showModeMenu = false },
                            ) {
                                MenuRow(
                                    label = "Tự sửa tệp",
                                    icon = if (selectedMode == "acceptEdits") Ic.CHECK else Ic.EDIT,
                                    onClick = {
                                        selectedMode = "acceptEdits"
                                        showModeMenu = false
                                    },
                                )
                                MenuRow(
                                    label = "Tự động",
                                    icon = if (selectedMode == "auto") Ic.CHECK else Ic.PLAY,
                                    onClick = {
                                        selectedMode = "auto"
                                        showModeMenu = false
                                    },
                                )
                            }
                        }
                    }

                    AppButton(
                        label = "Sửa kế hoạch",
                        onClick = {
                            submitError = null
                            showFeedbackBox = true
                        },
                        kind = ButtonKind.Ghost,
                        enabled = !submitting,
                    )

                    AppButton(
                        label = "Tiếp tục lập kế hoạch",
                        onClick = {
                            submitDecision(
                                decision = "reject",
                                actionTag = "reject_continue",
                                feedback = null,
                            )
                        },
                        kind = ButtonKind.Ghost,
                        enabled = !submitting,
                        loading = submittingAction == "reject_continue",
                    )
                }
            }
        }
    }
}
