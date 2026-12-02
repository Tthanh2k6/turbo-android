package vn.trungthanh.turboandroid

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

// ───────────────────────────── Color Token System (Dynamic via AppThemeState) ─────────────────────────────
val ObsidianBg: Color get() = AppThemeState.palette.bg
val PanelBg: Color get() = AppThemeState.palette.panelBg
val CardSurface: Color get() = AppThemeState.palette.cardSurface
val ElevatedSurface: Color get() = AppThemeState.palette.elevatedSurface
val CodeSurface: Color get() = AppThemeState.palette.codeSurface
val Hairline: Color get() = AppThemeState.palette.hairline

val ClaudeAmber: Color get() = AppThemeState.palette.accent
val CodexGreen = Color(0xFF10B981)
val GeminiBlue = Color(0xFF3B82F6)
val CobaltAccent = Color(0xFF3B82F6)
val OpenCodeNeutral = Color(0xFF9CA3AF)

val TextPrimary: Color get() = AppThemeState.palette.textPrimary
val TextSecondary: Color get() = AppThemeState.palette.textSecondary
val TextMuted: Color get() = AppThemeState.palette.textMuted

val StatusGreen: Color get() = AppThemeState.palette.statusGreen
val StatusAmber: Color get() = AppThemeState.palette.statusAmber
val DangerRed: Color get() = AppThemeState.palette.dangerRed

val CardRadius = 8.dp
val ControlRadius = 6.dp
val CardShape = RoundedCornerShape(CardRadius)

val PrecisionEaseOutQuint = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

val TabularNumStyle = TextStyle(fontFeatureSettings = "tnum")
val TabularMonoStyle = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontFeatureSettings = "tnum",
)

fun Modifier.tactilePress(
    enabled: Boolean = true,
    pressedScale: Float = 0.98f,
    onClick: () -> Unit,
): Modifier = composed {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed && enabled) pressedScale else 1f,
        animationSpec = tween(durationMillis = 140, easing = PrecisionEaseOutQuint),
        label = "tactilePressScale",
    )
    this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .clickable(
            interactionSource = interactionSource,
            indication = LocalIndication.current,
            enabled = enabled,
            onClick = onClick,
        )
}

data class AgentVisual(
    val id: String,
    val displayName: String,
    val shortBadge: String,
    val tint: Color,
    val loginCommand: String?,
)

fun agentVisualFor(agentId: String): AgentVisual {
    return when (agentId.trim().lowercase()) {
        "claude" -> AgentVisual(
            id = "claude",
            displayName = "Claude Code",
            shortBadge = "Claude",
            tint = Color(0xFFE57C48),
            loginCommand = "claude login",
        )
        "codex" -> AgentVisual(
            id = "codex",
            displayName = "Codex",
            shortBadge = "Codex",
            tint = CodexGreen,
            loginCommand = "codex login",
        )
        "agy" -> AgentVisual(
            id = "agy",
            displayName = "Antigravity (agy)",
            shortBadge = "Antigravity",
            tint = GeminiBlue,
            loginCommand = "agy",
        )
        "gemini" -> AgentVisual(
            id = "gemini",
            displayName = "Gemini CLI (ngừng)",
            shortBadge = "Gemini",
            tint = GeminiBlue,
            loginCommand = null,
        )
        "opencode" -> AgentVisual(
            id = "opencode",
            displayName = "OpenCode",
            shortBadge = "OpenCode",
            tint = OpenCodeNeutral,
            loginCommand = "opencode auth login",
        )
        else -> {
            val clean = agentId.trim().ifEmpty { "claude" }
            AgentVisual(
                id = clean,
                displayName = clean,
                shortBadge = clean.take(10),
                tint = OpenCodeNeutral,
                loginCommand = null,
            )
        }
    }
}

// ───────────────────────────── Vector Line Icons (24x24) ─────────────────────────────
object Ic {
    const val TERMINAL = "M4 6l6 6-6 6M12 18h8"
    const val SEND = "M4 12h16M13 5l7 7-7 7"
    const val STOP = "M7 7h10v10H7z"
    const val PLUS = "M12 5v14M5 12h14"
    const val CHECK = "M5 12l5 5 9-10"
    const val CLOSE = "M6 6l12 12M18 6 6 18"
    const val CHEVRON_DOWN = "M6 9l6 6 6-6"
    const val CHEVRON_RIGHT = "M9 6l6 6-6 6"
    const val SIDEBAR = "M4 5h16a1 1 0 0 1 1 1v12a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1V6a1 1 0 0 1 1-1z M9 5v14"
    const val SETTINGS = "M12 8a4 4 0 1 0 0 8 4 4 0 1 0 0-8z M12 2v2M12 20v2M4.9 4.9l1.4 1.4M17.7 17.7l1.4 1.4M2 12h2M20 12h2M4.9 19.1l1.4-1.4M17.7 6.3l1.4-1.4"
    const val REFRESH = "M20 11a8 8 0 1 0-2.3 5.7M20 4v7h-7"
    const val EXPAND = "M15 3h6v6M9 21H3v-6M21 3l-7 7M3 21l7-7"
    const val SHIELD_ALERT = "M12 3 4 6v6c0 4.8 3.2 7.9 8 9 4.8-1.1 8-4.2 8-9V6z M12 8v5M12 16h.01"
    const val TAP = "M12 12m-3 0a3 3 0 1 0 6 0a3 3 0 1 0-6 0 M12 12m-7 0a7 7 0 1 0 14 0a7 7 0 1 0-14 0"
    const val SWIPE = "M5 12h14M14 7l5 5-5 5M5 7v10"
    const val TREE = "M4 5h6v4H4z M14 10h6v4h-6z M14 17h6v4h-6z M7 9v10h7M7 12h7"
    const val CAMERA = "M4 7h3l2-2h6l2 2h3a2 2 0 0 1 2 2v9a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V9a2 2 0 0 1 2-2z M12 10a3.5 3.5 0 1 0 0 7 3.5 3.5 0 1 0 0-7z"
    const val APP = "M4 4h6v6H4z M14 4h6v6h-6z M4 14h6v6H4z M14 14h6v6h-6z"
    const val KEY = "M7 14a4 4 0 1 1 3.8-5.2L21 9v4h-3v3h-3v2h-4.2A4 4 0 0 1 7 14z"
    const val TYPE = "M4 7V5h16v2M12 5v14M9 19h6"
    const val CLOCK = "M12 3a9 9 0 1 0 0 18 9 9 0 1 0 0-18z M12 7v5l3 2"
    const val FILE = "M6 3h8l4 4v14H6z M14 3v4h4M9 12h6M9 16h4"
    const val SEARCH = "M11 4a7 7 0 1 0 0 14 7 7 0 1 0 0-14z M20 20l-4.2-4.2"
    const val EYE = "M2 12s3.6-7 10-7 10 7 10 7-3.6 7-10 7-10-7-10-7z M12 9a3 3 0 1 0 0 6 3 3 0 1 0 0-6z"
    const val BACK = "M19 12H5M11 6l-6 6 6 6"
    const val PHONE = "M7 2h10a2 2 0 0 1 2 2v16a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2z M11 19h2"

    // Navigation & v2 Workspace Icons
    const val CHAT = "M4 5h16a2 2 0 0 1 2 2v9a2 2 0 0 1-2 2H9l-5 4V7a2 2 0 0 1 2-2z"
    const val BOT = "M12 3v3M5 8h14a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-8a2 2 0 0 1 2-2z M9 13v2M15 13v2M9 17h6"
    const val PLUG = "M9 3v5M15 3v5M6 8h12v4a6 6 0 0 1-12 0V8z M12 18v3"
    const val SPARKLES = "M12 3l2.2 5.8L20 11l-5.8 2.2L12 19l-2.2-5.8L4 11l5.8-2.2L12 3z"
    const val PUZZLE = "M5 7h5V5a2 2 0 1 1 4 0v2h5v5h-2a2 2 0 1 0 0 4h2v5H5v-5h2a2 2 0 1 0 0-4H5V7z"
    const val GIT_BRANCH = "M6 3v12M18 9a3 3 0 1 0 0-6 3 3 0 0 0 0 6z M6 21a3 3 0 1 0 0-6 3 3 0 0 0 0 6z M18 9a9 9 0 0 1-9 9"
    const val FOLDER = "M3 6a2 2 0 0 1 2-2h4l2 2h8a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V6z"
    const val FOLDER_PLUS = "M3 6a2 2 0 0 1 2-2h4l2 2h8a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V6z M12 10v6M9 13h6"
    const val PIN = "M9 4h6l-1 6 3 3v2H7v-2l3-3-1-6z M12 15v6"
    const val MORE_VERT = "M12 5v.5M12 12v.5M12 19v.5"
    const val TRASH = "M4 7h16M9 7V4h6v3M6 7l1 13h10l1-13M10 11v6M14 11v6"
    const val EDIT = "M16 3l5 5L8 21H3v-5L16 3z"
    const val SORT = "M4 7h10M4 12h7M4 17h4M17 6v12M14 15l3 3 3-3"
    const val COPY = "M9 9h11v11H9z M5 15H4V4h11v1"
    const val EXTERNAL_LINK = "M14 4h6v6M20 4l-9 9M18 14v6H4V6h6"
    const val LOCK = "M6 11h12v9H6z M8 11V7a4 4 0 0 1 8 0v4"
    const val GLOBE = "M12 3a9 9 0 1 0 0 18 9 9 0 1 0 0-18z M3.6 9h16.8M3.6 15h16.8M12 3a14 14 0 0 1 0 18M12 3a14 14 0 0 0 0 18"
    const val SLIDERS = "M4 6h16M4 12h16M4 18h16M8 4v4M16 10v4M10 16v4"
    const val ARROW_UP = "M12 19V5M6 11l6-6 6 6"
    const val ARROW_DOWN = "M12 5v14M6 13l6 6 6-6"
    const val PLAY = "M7 5l12 7-12 7V5z"
    const val USER = "M12 11a4 4 0 1 0 0-8 4 4 0 0 0 0 8z M5 20a7 7 0 0 1 14 0"

    // v3 Daily Workbench Icons
    const val CHART = "M4 20h16M7 16v-5M12 16V6M17 16v-8"
    const val SAVE = "M5 4h11l3 3v13H5z M8 4v5h7V4M8 14h8v6H8z"
    const val FILE_PLUS = "M6 3h8l4 4v14H6z M14 3v4h4M12 11v6M9 14h6"
    const val IMAGE = "M4 5h16v14H4z M8.5 10a1.5 1.5 0 1 0 0-3 1.5 1.5 0 0 0 0 3z M20 15l-4-4-7 7"
    const val CODE = "M8 8l-4 4 4 4M16 8l4 4-4 4M13.5 6l-3 12"
    const val GIT_COMMIT = "M12 15a3 3 0 1 0 0-6 3 3 0 0 0 0 6z M3 12h6M15 12h6"
    const val UNDO = "M9 7L4 12l5 5M4 12h11a4 4 0 0 1 0 8h-3"
    const val MINUS = "M5 12h14"
    const val CPU = "M7 7h10v10H7z M9 3v4M15 3v4M9 17v4M15 17v4M3 9h4M3 15h4M17 9h4M17 15h4"
    const val INFO = "M12 3a9 9 0 1 0 0 18 9 9 0 1 0 0-18z M12 11v5M12 8h.01"

    // v4 Daily-Driver Polish Icons
    const val PAPERCLIP = "M21.44 11.05l-9.19 9.19a6 6 0 0 1-8.49-8.49l9.19-9.19a4 4 0 0 1 5.66 5.66l-9.2 9.19a2 2 0 0 1-2.83-2.83l8.49-8.48"
    const val AT_SIGN = "M12 12m-4 0a4 4 0 1 0 8 0a4 4 0 1 0-8 0 M16 8v5a3 3 0 0 0 6 0v-1a10 10 0 1 0-3.92 7.94"
    const val SLASH = "M7 21L17 3"
    const val GIT_PR = "M18 21a3 3 0 1 0 0-6 3 3 0 0 0 0 6z M6 9a3 3 0 1 0 0-6 3 3 0 0 0 0 6z M6 21a3 3 0 1 0 0-6 3 3 0 0 0 0 6z M6 9v6 M18 15V9a3 3 0 0 0-3-3h-3 M14 4l-2 2 2 2"
    const val BELL = "M18 8A6 6 0 0 0 6 8c0 7-3 9-3 9h18s-3-2-3-9 M13.73 21a2 2 0 0 1-3.46 0"
}

@Composable
fun LineIcon(
    d: String,
    color: Color,
    size: Dp = 20.dp,
    stroke: Dp = 1.8.dp,
    fill: Boolean = false,
) {
    val path = remember(d) {
        try {
            PathParser().parsePathString(d).toPath()
        } catch (_: Exception) {
            Path()
        }
    }
    Canvas(Modifier.size(size)) {
        val s = this.size.minDimension / 24f
        scale(s, s, pivot = Offset.Zero) {
            drawPath(
                path = path,
                color = color,
                style = if (fill) Fill else Stroke(
                    width = stroke.toPx() / s,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                ),
            )
        }
    }
}

@Composable
fun IconTile(
    d: String,
    color: Color,
    boxSize: Dp = 32.dp,
    radius: Dp = ControlRadius,
    iconSize: Dp = 16.dp,
    alpha: Float = 0.14f,
    fill: Boolean = false,
) {
    Box(
        modifier = Modifier
            .size(boxSize)
            .clip(RoundedCornerShape(radius))
            .background(color.copy(alpha = alpha))
            .border(1.dp, color.copy(alpha = 0.24f), RoundedCornerShape(radius)),
        contentAlignment = Alignment.Center,
    ) {
        LineIcon(d = d, color = color, size = iconSize, fill = fill)
    }
}

@Composable
fun HDivider(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(1.dp).background(Hairline))
}

@Composable
fun VDivider(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxHeight().width(1.dp).background(Hairline))
}

@Composable
fun SpinningRing(
    color: Color = ClaudeAmber,
    size: Dp = 16.dp,
    stroke: Dp = 2.dp,
) {
    val transition = rememberInfiniteTransition(label = "spin")
    val angle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "angle",
    )
    Canvas(Modifier.size(size)) {
        val w = stroke.toPx()
        val r = (this.size.minDimension - w) / 2f
        val topLeft = Offset((this.size.width - r * 2) / 2f, (this.size.height - r * 2) / 2f)
        drawCircle(color = color.copy(alpha = 0.2f), radius = r, style = Stroke(w))
        drawArc(
            color = color,
            startAngle = angle,
            sweepAngle = 250f,
            useCenter = false,
            topLeft = topLeft,
            size = Size(r * 2, r * 2),
            style = Stroke(w, cap = StrokeCap.Round),
        )
    }
}

@Composable
fun StatusDot(color: Color, size: Dp = 8.dp) {
    Box(Modifier.size(size).clip(CircleShape).background(color))
}

fun Modifier.surfaceCard(
    radius: Dp = CardRadius,
    bg: Color = CardSurface,
    borderColor: Color = Hairline,
): Modifier = this
    .clip(RoundedCornerShape(radius))
    .background(bg)
    .border(1.dp, borderColor, RoundedCornerShape(radius))

data class ToolVisual(
    val icon: String,
    val badge: String,
    val tint: Color,
)

fun toolVisualFor(tool: String): ToolVisual {
    val short = tool.removePrefix("mcp__android__")
    return when (short) {
        "tap" -> ToolVisual(Ic.TAP, "CHẠM", ClaudeAmber)
        "swipe" -> ToolVisual(Ic.SWIPE, "VUỐT", ClaudeAmber)
        "ui_tree" -> ToolVisual(Ic.TREE, "CÂY UI", StatusGreen)
        "screenshot" -> ToolVisual(Ic.CAMERA, "CHỤP MÀN", StatusGreen)
        "open_app", "list_apps", "current_app" -> ToolVisual(Ic.APP, "ỨNG DỤNG", ClaudeAmber)
        "type_text" -> ToolVisual(Ic.TYPE, "NHẬP CHỮ", ClaudeAmber)
        "key" -> ToolVisual(Ic.KEY, "PHÍM CỨNG", StatusAmber)
        "wait" -> ToolVisual(Ic.CLOCK, "CHỜ", TextSecondary)
        "root_shell" -> ToolVisual(Ic.SHIELD_ALERT, "ROOT SHELL", DangerRed)
        "settings_put" -> ToolVisual(Ic.SETTINGS, "HỆ THỐNG", DangerRed)
        "Bash" -> ToolVisual(Ic.TERMINAL, "LỆNH BASH", StatusAmber)
        "Read", "Edit", "Write", "NotebookEdit", "LS" -> ToolVisual(Ic.FILE, short.uppercase(), TextSecondary)
        "Grep", "Glob", "WebSearch", "WebFetch" -> ToolVisual(Ic.SEARCH, short.uppercase(), TextSecondary)
        else -> ToolVisual(Ic.TERMINAL, short.uppercase().take(12), ClaudeAmber)
    }
}

// ───────────────────────────── Shared UI Controls ─────────────────────────────

@Composable
fun AppSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val trackColor = when {
        !enabled -> Hairline.copy(alpha = 0.5f)
        checked -> ClaudeAmber
        else -> CodeSurface
    }
    val borderColor = when {
        !enabled -> Hairline
        checked -> ClaudeAmber
        else -> Hairline
    }
    val thumbColor = when {
        !enabled -> TextMuted
        checked -> Color(0xFF0B0C0E)
        else -> TextSecondary
    }
    Box(
        modifier = modifier
            .width(44.dp)
            .height(25.dp)
            .clip(CircleShape)
            .background(trackColor)
            .border(1.dp, borderColor, CircleShape)
            .clickable(enabled = enabled) { onCheckedChange(!checked) }
            .padding(horizontal = 3.dp),
        contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Box(
            modifier = Modifier
                .size(19.dp)
                .clip(CircleShape)
                .background(thumbColor),
        )
    }
}

@Composable
fun AgentTagChip(
    agentId: String,
    selected: Boolean = true,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val vis = agentVisualFor(agentId)
    val bg = if (selected) vis.tint.copy(alpha = 0.16f) else CodeSurface
    val border = if (selected) vis.tint.copy(alpha = 0.45f) else Hairline
    val fg = if (selected) vis.tint else TextMuted

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(ControlRadius))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(ControlRadius))
            .let { if (onClick != null) it.tactilePress(onClick = onClick) else it }
            .padding(horizontal = 7.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StatusDot(fg, size = 5.dp)
        Spacer(Modifier.width(5.dp))
        Text(
            text = vis.shortBadge,
            color = fg,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
fun ConfirmActionDialog(
    title: String,
    message: String,
    confirmLabel: String = "Xoá",
    isDanger: Boolean = true,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val accent = if (isDanger) DangerRed else ClaudeAmber
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .surfaceCard(radius = CardRadius, bg = PanelBg)
                .padding(20.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconTile(
                    d = if (isDanger) Ic.TRASH else Ic.SHIELD_ALERT,
                    color = accent,
                    boxSize = 36.dp,
                    radius = ControlRadius,
                    iconSize = 18.dp,
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    text = title,
                    color = TextPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(12.dp))
            Text(
                text = message,
                color = TextSecondary,
                fontSize = 13.sp,
                lineHeight = 19.sp,
            )
            Spacer(Modifier.height(18.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp)
                        .surfaceCard(radius = ControlRadius, bg = CardSurface)
                        .tactilePress(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Huỷ",
                        color = TextSecondary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp)
                        .clip(RoundedCornerShape(ControlRadius))
                        .background(accent)
                        .tactilePress {
                            onConfirm()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = confirmLabel,
                        color = if (isDanger) Color.White else Color(0xFF0B0C0E),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }
}

@Composable
fun TextPromptDialog(
    title: String,
    subtitle: String = "",
    initialValue: String = "",
    placeholder: String = "",
    confirmLabel: String = "Lưu",
    monospace: Boolean = false,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by rememberSaveable(initialValue) { mutableStateOf(initialValue) }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .surfaceCard(radius = CardRadius, bg = PanelBg)
                .padding(20.dp),
        ) {
            Text(
                text = title,
                color = TextPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
            )
            if (subtitle.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = subtitle,
                    color = TextSecondary,
                    fontSize = 12.sp,
                )
            }
            Spacer(Modifier.height(12.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp)
                    .surfaceCard(radius = ControlRadius, bg = CodeSurface)
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (text.isEmpty() && placeholder.isNotEmpty()) {
                    Text(
                        text = placeholder,
                        color = TextMuted,
                        fontSize = 13.sp,
                        fontFamily = if (monospace) FontFamily.Monospace else FontFamily.Default,
                    )
                }
                BasicTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    textStyle = TextStyle(
                        color = TextPrimary,
                        fontSize = 14.sp,
                        fontFamily = if (monospace) FontFamily.Monospace else FontFamily.Default,
                        fontFeatureSettings = "tnum",
                    ),
                    cursorBrush = SolidColor(ClaudeAmber),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(Modifier.height(18.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp)
                        .surfaceCard(radius = ControlRadius, bg = CardSurface)
                        .tactilePress(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Huỷ",
                        color = TextSecondary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                val canSave = text.trim().isNotEmpty()
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp)
                        .clip(RoundedCornerShape(ControlRadius))
                        .background(if (canSave) ClaudeAmber else CardSurface)
                        .tactilePress(enabled = canSave) {
                            onConfirm(text.trim())
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = confirmLabel,
                        color = if (canSave) Color(0xFF0B0C0E) else TextMuted,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }
}

fun formatRelativeAge(isoTimestamp: String): String {
    val raw = isoTimestamp.trim()
    if (raw.isEmpty()) return ""
    // Nếu chuỗi đã là nhãn ngắn như "8h", "2d" hoặc "HH:mm:ss" thì xử lý thông minh
    if (raw.length <= 4) return raw
    if (raw.matches(Regex("\\d{2}:\\d{2}(:\\d{2})?"))) return "vừa xong"

    val millis = parseIsoMillis(raw) ?: return ""
    val diffSec = ((System.currentTimeMillis() - millis) / 1000L).coerceAtLeast(0L)
    return when {
        diffSec < 60L -> "1m"
        diffSec < 3600L -> "${diffSec / 60L}m"
        diffSec < 86400L * 2 -> "${diffSec / 3600L}h"
        diffSec < 86400L * 60 -> "${diffSec / 86400L}d"
        else -> "${diffSec / (86400L * 30)}mo"
    }
}

fun parseIsoMillis(raw: String): Long? {
    val patterns = listOf(
        "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
        "yyyy-MM-dd'T'HH:mm:ss'Z'",
        "yyyy-MM-dd'T'HH:mm:ssXXX",
        "yyyy-MM-dd HH:mm:ss",
    )
    for (p in patterns) {
        try {
            val sdf = SimpleDateFormat(p, Locale.US)
            if (p.endsWith("'Z'")) {
                sdf.timeZone = TimeZone.getTimeZone("UTC")
            }
            val d = sdf.parse(raw)
            if (d != null) return d.time
        } catch (_: Exception) {
        }
    }
    return raw.toLongOrNull()
}
