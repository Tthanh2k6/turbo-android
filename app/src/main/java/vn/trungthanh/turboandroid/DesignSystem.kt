package vn.trungthanh.turboandroid

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// ───────────────────────────── Color Token System ─────────────────────────────
// Calm, dark macOS-inspired hardware control cockpit with one warm copper accent.
val ObsidianBg = Color(0xFF0B0C0E)
val PanelBg = Color(0xFF111317)
val CardSurface = Color(0xFF16191E)
val ElevatedSurface = Color(0xFF1D2128)
val CodeSurface = Color(0xFF0D0F12)
val Hairline = Color(0xFF252932)

val ClaudeAmber = Color(0xFFE57C48)
val CodexGreen = Color(0xFF34D399)
val GeminiBlue = Color(0xFF60A5FA)
val OpenCodeNeutral = Color(0xFFA3ABB8)

val TextPrimary = Color(0xFFF3F4F6)
val TextSecondary = Color(0xFFC2C7D0)
val TextMuted = Color(0xFF848B98)

val StatusGreen = Color(0xFF2FD159)
val StatusAmber = Color(0xFFFFB020)
val DangerRed = Color(0xFFFF3B30)

val CardRadius = 14.dp
val CardShape = RoundedCornerShape(CardRadius)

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
            tint = ClaudeAmber,
            loginCommand = "claude login",
        )
        "codex" -> AgentVisual(
            id = "codex",
            displayName = "Codex",
            shortBadge = "Codex",
            tint = CodexGreen,
            loginCommand = "codex login",
        )
        "gemini" -> AgentVisual(
            id = "gemini",
            displayName = "Gemini CLI",
            shortBadge = "Gemini",
            tint = GeminiBlue,
            loginCommand = "gemini",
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
}

@Composable
fun LineIcon(
    d: String,
    color: Color,
    size: Dp = 20.dp,
    stroke: Dp = 1.8.dp,
    fill: Boolean = false,
) {
    val path = remember(d) { PathParser().parsePathString(d).toPath() }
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
    radius: Dp = 9.dp,
    iconSize: Dp = 16.dp,
    alpha: Float = 0.14f,
    fill: Boolean = false,
) {
    Box(
        modifier = Modifier
            .size(boxSize)
            .clip(RoundedCornerShape(radius))
            .background(color.copy(alpha = alpha)),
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
