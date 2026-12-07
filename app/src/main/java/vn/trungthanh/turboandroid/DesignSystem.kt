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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import kotlinx.coroutines.delay
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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

/** Màu nhấn khi dùng làm chữ hoặc icon nhỏ cần đọc (link, nhãn): đạt 4.5:1 trên mọi bề mặt. */
val AccentText: Color
    get() = AppThemeState.palette.accentText.takeIf { it != Color.Unspecified } ?: AppThemeState.palette.accent

// Màu nhận diện agent. Bản sáng tối hơn để chấm/nhãn agent không chìm trên nền sáng.
val ClaudeAgentTint: Color get() = if (AppThemeState.palette.isDark) Color(0xFFE57C48) else Color(0xFFC2410C)
val CodexGreen: Color get() = if (AppThemeState.palette.isDark) Color(0xFF34D399) else Color(0xFF059669)
val GeminiBlue: Color get() = if (AppThemeState.palette.isDark) Color(0xFF60A5FA) else Color(0xFF2563EB)
val OpenCodeNeutral: Color get() = if (AppThemeState.palette.isDark) Color(0xFFA3ABB8) else Color(0xFF6B7280)

val TextPrimary: Color get() = AppThemeState.palette.textPrimary
val TextSecondary: Color get() = AppThemeState.palette.textSecondary
val TextMuted: Color get() = AppThemeState.palette.textMuted

val StatusGreen: Color get() = AppThemeState.palette.statusGreen
val StatusAmber: Color get() = AppThemeState.palette.statusAmber
val DangerRed: Color get() = AppThemeState.palette.dangerRed

/**
 * Màu tô cú pháp theo bộ màu đang dùng (thay cho mã hex cố định). Mọi màu đạt 4.5:1 trên
 * CodeSurface, CardSurface, nền và mục đang chọn ở cả 24 biến thể. Chú thích = TextMuted,
 * chuỗi = sắc StatusGreen, số = sắc StatusAmber, từ khoá = tím, thẻ/tiêu đề = lam.
 */
fun syntaxColors(palette: AppPalette = AppThemeState.palette): SyntaxColors {
    val s = palette.syntax
    if (s.keyword != Color.Unspecified) return s
    return SyntaxColors(
        plain = palette.textPrimary,
        keyword = palette.accent,
        string = palette.statusGreen,
        number = palette.statusAmber,
        comment = palette.textMuted,
        tag = palette.textSecondary,
    )
}

val SyntaxPlain: Color get() = syntaxColors().plain
val SyntaxKeyword: Color get() = syntaxColors().keyword
val SyntaxString: Color get() = syntaxColors().string
val SyntaxNumber: Color get() = syntaxColors().number
val SyntaxComment: Color get() = syntaxColors().comment
val SyntaxTag: Color get() = syntaxColors().tag

val CardRadius = Radius.md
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
            tint = ClaudeAgentTint,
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
    /** Lỗi (vòng tròn có dấu !): dùng cho mọi trạng thái lỗi. SHIELD_ALERT chỉ cho quyền/rủi ro. */
    const val ALERT = "M12 3a9 9 0 1 0 0 18 9 9 0 1 0 0-18z M12 7.5v5.5M12 16.5h.01"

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
fun HDivider(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(1.dp).background(Hairline))
}

@Composable
fun VDivider(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxHeight().width(1.dp).background(Hairline))
}

/**
 * Vòng quay báo đang chạy. Quay theo nấc khoảng 12 khung hình/giây thay vì theo tần số màn hình
 * (144 Hz), và vẽ trong lớp riêng để mỗi nấc chỉ vẽ lại chính nó, không vẽ lại cả màn hình chat.
 */
@Composable
fun SpinningRing(
    color: Color = ClaudeAmber,
    size: Dp = 16.dp,
    stroke: Dp = 2.dp,
) {
    var angle by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(80L)
            angle = (angle + 30f) % 360f
        }
    }
    Canvas(Modifier.size(size).graphicsLayer()) {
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

/**
 * Bề mặt bo góc. Mặc định KHÔNG viền: phân tầng bằng sắc độ nền.
 * Có viền trong hai trường hợp: nền là "giếng" (CodeSurface: ô nhập, khối mã),
 * hoặc nơi gọi truyền một màu viền mang nghĩa trạng thái (khác Hairline).
 */
fun Modifier.surfaceCard(
    radius: Dp = CardRadius,
    bg: Color = CardSurface,
    borderColor: Color = Color.Unspecified,
): Modifier {
    val shape = RoundedCornerShape(radius)
    val neutral = borderColor == Color.Unspecified || borderColor == Hairline
    val base = this.clip(shape).background(bg)
    return when {
        !neutral -> base.border(1.dp, borderColor, shape)
        bg == CodeSurface -> base.border(1.dp, Hairline, shape)
        else -> base
    }
}

data class ToolVisual(
    val icon: String,
    val badge: String,
    val tint: Color,
)

fun toolVisualFor(tool: String): ToolVisual {
    val short = tool.removePrefix("mcp__android__")
    return when (short) {
        // Công cụ thường: xám. Màu trạng thái chỉ cho công cụ có rủi ro (phím cứng, shell, hệ thống).
        "tap" -> ToolVisual(Ic.TAP, "Chạm", TextSecondary)
        "swipe" -> ToolVisual(Ic.SWIPE, "Vuốt", TextSecondary)
        "ui_tree" -> ToolVisual(Ic.TREE, "Cây UI", TextSecondary)
        "screenshot" -> ToolVisual(Ic.CAMERA, "Chụp màn", TextSecondary)
        "open_app", "list_apps", "current_app" -> ToolVisual(Ic.APP, "Ứng dụng", TextSecondary)
        "type_text" -> ToolVisual(Ic.TYPE, "Nhập chữ", TextSecondary)
        "key" -> ToolVisual(Ic.KEY, "Phím cứng", StatusAmber)
        "wait" -> ToolVisual(Ic.CLOCK, "Chờ", TextSecondary)
        "root_shell" -> ToolVisual(Ic.SHIELD_ALERT, "Root shell", DangerRed)
        "settings_put" -> ToolVisual(Ic.SETTINGS, "Hệ thống", DangerRed)
        "Bash" -> ToolVisual(Ic.TERMINAL, "Lệnh Bash", StatusAmber)
        "Read", "Edit", "Write", "NotebookEdit", "LS" -> ToolVisual(Ic.FILE, short, TextSecondary)
        "Grep", "Glob", "WebSearch", "WebFetch" -> ToolVisual(Ic.SEARCH, short, TextSecondary)
        else -> ToolVisual(Ic.TERMINAL, short.take(14), TextSecondary)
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
    // Bật: track màu nhấn (đạt 3:1 với bề mặt) + thumb OnAccent. Tắt: track rỗng viền TextMuted,
    // để "tắt" không trông như "bị vô hiệu". Vô hiệu: mờ đi cả hai.
    val trackColor = if (checked) ClaudeAmber else Color.Transparent
    val borderColor = if (checked) ClaudeAmber else TextMuted
    val thumbColor = if (checked) OnAccent else TextMuted
    val alpha = if (enabled) 1f else 0.4f
    // Vùng chạm 48x44dp (cả khối), phần vẽ vẫn là track 44x26.
    Box(
        modifier = modifier
            .size(width = 48.dp, height = 44.dp)
            .clip(RoundedCornerShape(Radius.md))
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(width = 44.dp, height = 26.dp)
                .graphicsLayer { this.alpha = alpha }
                .clip(CircleShape)
                .background(trackColor)
                .border(1.5.dp, borderColor, CircleShape)
                .padding(horizontal = if (checked) 3.dp else 5.dp),
            contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart,
        ) {
            Box(
                modifier = Modifier
                    .size(if (checked) 20.dp else 16.dp)
                    .clip(CircleShape)
                    .background(thumbColor),
            )
        }
    }
}

/** Tên agent kèm chấm màu của agent đó. Màu agent chỉ dùng để nhận diện agent. */
@Composable
fun AgentTagChip(
    agentId: String,
    selected: Boolean = true,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val vis = agentVisualFor(agentId)
    if (onClick == null) {
        // Chỉ hiển thị: chấm màu + tên, không vùng chạm.
        Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
            StatusDot(if (selected) vis.tint else TextMuted, size = 6.dp)
            Spacer(Modifier.width(6.dp))
            Text(
                text = vis.shortBadge,
                color = if (selected) TextPrimary else TextMuted,
                fontSize = TextSize.caption,
                lineHeight = 16.sp,
                fontWeight = FontWeight.Medium,
            )
        }
        return
    }
    // Có thể chọn: vùng chạm cao 44dp, chip nhìn thấy cao 32dp nằm giữa. Đang chọn thì có dấu
    // check (không chỉ đổi màu chấm), và TalkBack đọc được trạng thái chọn.
    Box(
        modifier = modifier
            .heightIn(min = 44.dp)
            .clip(RoundedCornerShape(Radius.sm))
            .selectable(selected = selected, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = 32.dp)
                .clip(RoundedCornerShape(Radius.sm))
                .background(if (selected) ElevatedSurface else Color.Transparent)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(14.dp), contentAlignment = Alignment.Center) {
                if (selected) {
                    LineIcon(Ic.CHECK, TextPrimary, size = 14.dp, stroke = 1.8.dp)
                } else {
                    StatusDot(TextMuted, size = 6.dp)
                }
            }
            Spacer(Modifier.width(6.dp))
            Text(
                text = vis.shortBadge,
                color = if (selected) TextPrimary else TextSecondary,
                fontSize = TextSize.caption,
                lineHeight = 16.sp,
                fontWeight = FontWeight.Medium,
            )
        }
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
    AppDialog(
        title = title,
        onDismiss = onDismiss,
        actions = {
            AppButton("Huỷ", onClick = onDismiss, kind = ButtonKind.Ghost)
            AppButton(
                label = confirmLabel,
                onClick = onConfirm,
                kind = if (isDanger) ButtonKind.Danger else ButtonKind.Primary,
            )
        },
    ) {
        Text(
            text = message,
            color = TextSecondary,
            fontSize = TextSize.body,
            lineHeight = 21.sp,
        )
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
    label: String? = null,
    loading: Boolean = false,
    error: String? = null,
) {
    // `loading`/`error`: người gọi giữ hộp mở tới khi máy chủ trả lời; lỗi hiện dưới ô, giữ chữ.
    var text by rememberSaveable(initialValue) { mutableStateOf(initialValue) }
    val canSave = text.trim().isNotEmpty() && !loading
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        // Chờ hộp thoại gắn vào cửa sổ rồi mới đặt focus, để bàn phím mở ngay.
        delay(80L)
        runCatching { focusRequester.requestFocus() }
    }
    AppDialog(
        title = title,
        subtitle = subtitle,
        onDismiss = { if (!loading) onDismiss() },
        // Có ô nhập: chạm nhầm ra ngoài không làm mất chữ.
        dismissOnOutside = false,
        actions = {
            AppButton("Huỷ", onClick = onDismiss, kind = ButtonKind.Ghost, enabled = !loading)
            AppButton(
                label = confirmLabel,
                onClick = { onConfirm(text.trim()) },
                kind = ButtonKind.Primary,
                enabled = text.trim().isNotEmpty(),
                loading = loading,
            )
        },
    ) {
        AppTextField(
            value = text,
            onValueChange = { text = it },
            placeholder = placeholder,
            mono = monospace,
            minHeight = 44.dp,
            modifier = Modifier.fillMaxWidth(),
            label = label,
            error = error,
            focusRequester = focusRequester,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { if (canSave) onConfirm(text.trim()) }),
        )
    }
}

private val ShortAgeRegex = Regex("""(\d+)\s*(s|sec|m|min|h|hr|d|w|mo|y)""", RegexOption.IGNORE_CASE)
private val ClockRegex = Regex("""(\d{1,2}):(\d{2})(?::(\d{2}))?""")

/**
 * Tuổi tương đối tiếng Việt: "vừa xong", "5 phút", "3 giờ", "2 ngày", "4 tháng".
 * Nhận ISO 8601, "yyyy-MM-dd HH:mm:ss[ Z]", epoch (giây hoặc mili giây), "HH:mm[:ss]" (hiểu là
 * giờ hôm nay, nếu muộn hơn bây giờ thì là hôm qua) và nhãn ngắn kiểu "8h", "2d", "5m".
 * Không hiểu được thì trả "" (người gọi tự dùng ngày gốc).
 */
fun formatRelativeAge(isoTimestamp: String): String {
    val raw = isoTimestamp.trim()
    if (raw.isEmpty()) return ""

    ShortAgeRegex.matchEntire(raw)?.let { m ->
        val n = m.groupValues[1].toLongOrNull() ?: return ""
        return when (m.groupValues[2].lowercase()) {
            "s", "sec" -> if (n < 60L) "vừa xong" else "${n / 60L} phút"
            "m", "min" -> if (n == 0L) "vừa xong" else "$n phút"
            "h", "hr" -> "$n giờ"
            "d" -> "$n ngày"
            "w" -> "$n tuần"
            "mo" -> "$n tháng"
            "y" -> "$n năm"
            else -> ""
        }
    }

    val now = System.currentTimeMillis()
    val millis = ClockRegex.matchEntire(raw)?.let { m ->
        val h = m.groupValues[1].toInt()
        val min = m.groupValues[2].toInt()
        val sec = m.groupValues[3].toIntOrNull() ?: 0
        if (h > 23 || min > 59 || sec > 59) return ""
        val cal = java.util.Calendar.getInstance().apply {
            timeInMillis = now
            set(java.util.Calendar.HOUR_OF_DAY, h)
            set(java.util.Calendar.MINUTE, min)
            set(java.util.Calendar.SECOND, sec)
            set(java.util.Calendar.MILLISECOND, 0)
        }
        // Giờ muộn hơn hiện tại (quá 1 phút) là của hôm qua.
        if (cal.timeInMillis > now + 60_000L) cal.add(java.util.Calendar.DAY_OF_MONTH, -1)
        cal.timeInMillis
    } ?: run {
        val parsed = parseIsoMillis(raw) ?: return ""
        // Epoch tính bằng giây (10 chữ số) thì đổi ra mili giây.
        if (raw.all { it.isDigit() } && parsed in 1L until 100_000_000_000L) parsed * 1000L else parsed
    }

    val diffSec = ((now - millis) / 1000L).coerceAtLeast(0L)
    return when {
        diffSec < 60L -> "vừa xong"
        diffSec < 3600L -> "${diffSec / 60L} phút"
        diffSec < 86400L * 2 -> "${diffSec / 3600L} giờ"
        diffSec < 86400L * 60 -> "${diffSec / 86400L} ngày"
        diffSec < 86400L * 730 -> "${diffSec / (86400L * 30)} tháng"
        else -> "${diffSec / (86400L * 365)} năm"
    }
}

/** Nháp dài hơn mức này chỉ ghi phần đầu vào Bundle (giới hạn giao dịch Binder). */
const val DRAFT_SAVE_LIMIT = 8_000

/**
 * Bản đủ của các nháp vượt [DRAFT_SAVE_LIMIT]: sống qua đổi màn và xoay máy, không sống qua khi
 * hệ thống giết tiến trình (lúc đó còn phần đầu đã ghi). Khoá là mã ô do [rememberSaveableDraft] cấp.
 */
private object DraftOverflow {
    val bySlot = HashMap<String, String>()
}

/**
 * Như `rememberSaveable { mutableStateOf(init()) }` cho ô nhập văn bản dài (prompt, env): ghi
 * tối đa [DRAFT_SAVE_LIMIT] ký tự vào Bundle, phần đủ giữ trong bộ nhớ tiến trình rồi ghép lại khi
 * khôi phục. [inputs] như khoá của `rememberSaveable`.
 */
@Composable
fun rememberSaveableDraft(vararg inputs: Any?, init: () -> String): MutableState<String> {
    val slot = rememberSaveable(*inputs) { java.util.UUID.randomUUID().toString() }
    val saver = remember(slot) {
        Saver<String, String>(
            save = { text ->
                if (text.length > DRAFT_SAVE_LIMIT) {
                    synchronized(DraftOverflow) { DraftOverflow.bySlot[slot] = text }
                    text.take(DRAFT_SAVE_LIMIT)
                } else {
                    synchronized(DraftOverflow) { DraftOverflow.bySlot.remove(slot) }
                    text
                }
            },
            restore = { saved ->
                val full = synchronized(DraftOverflow) { DraftOverflow.bySlot.remove(slot) }
                full?.takeIf { it.startsWith(saved) } ?: saved
            },
        )
    }
    return rememberSaveable(*inputs, stateSaver = saver) { mutableStateOf(init()) }
}

/**
 * Số thập phân kiểu Việt dùng chung: dấu phẩy thập phân, không nhóm hàng nghìn
 * (`formatDecimalVi(1.7)` = "1,7", `formatDecimalVi(45.25, 2)` = "45,25"). Dùng cho thời lượng,
 * phần trăm, token, nhiệt độ. Tiền USD giữ dấu chấm ("$2.04", DESIGN §6).
 */
fun formatDecimalVi(value: Double, decimals: Int = 1): String =
    String.format(Locale.US, "%.${decimals.coerceIn(0, 6)}f", value).replace('.', ',')

/**
 * Thời lượng tiếng Việt, bộ định dạng duy nhất của app: "4,2 giây" (dưới 10 giây, chỉ khi có
 * phần lẻ), "45 giây", "3 phút 5 giây", "2 giờ 4 phút", "2 ngày 3 giờ". Bỏ phần bằng 0 ở cuối
 * ("3 phút", "2 giờ").
 */
fun formatDuration(ms: Long): String {
    val safe = ms.coerceAtLeast(0L)
    val s = safe / 1000L
    return when {
        s < 10L && safe % 1000L != 0L -> "${formatDecimalVi(safe / 1000.0)} giây"
        s < 60L -> "$s giây"
        s < 3600L -> if (s % 60L == 0L) "${s / 60L} phút" else "${s / 60L} phút ${s % 60L} giây"
        s < 86400L -> {
            val m = (s % 3600L) / 60L
            if (m == 0L) "${s / 3600L} giờ" else "${s / 3600L} giờ $m phút"
        }
        else -> {
            val h = (s % 86400L) / 3600L
            if (h == 0L) "${s / 86400L} ngày" else "${s / 86400L} ngày $h giờ"
        }
    }
}

fun parseIsoMillis(raw: String): Long? {
    val patterns = listOf(
        "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
        "yyyy-MM-dd'T'HH:mm:ss'Z'",
        "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
        "yyyy-MM-dd'T'HH:mm:ssXXX",
        "yyyy-MM-dd HH:mm:ss Z",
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

// ───────────────────────────── Tên model ─────────────────────────────

/** Nhãn phụ của một model. Hiện bằng `Badge`, không nhét vào tên. */
enum class ModelTag(val label: String) {
    Recommended("Khuyên dùng"),
    Latest("Mới nhất"),
    Fast("Nhanh"),
    Free("Miễn phí"),
}

/**
 * Cách hiện một model cho người đọc. `name` là tên gọn ("Opus 5.5", "DeepSeek V4.1 Flash");
 * `group` là tiêu đề nhóm trong bộ chọn ("Claude", "Gemini", "Claude qua Antigravity");
 * `provider` là nơi phục vụ lấy từ tiền tố ID ("OpenCode"); `note` là chú thích của máy chủ
 * ("3D / Suy luận sâu"); `isAlias` = ID không có số phiên bản, luôn trỏ bản mới nhất;
 * `showId` = ID khác tên đáng kể nên đáng hiện (mono, mờ) dưới tên.
 */
data class ModelDisplay(
    val name: String,
    val group: String,
    val provider: String,
    val tags: List<ModelTag>,
    val note: String,
    val isAlias: Boolean,
    val version: List<Int>,
    val showId: Boolean,
)

/** Tiêu đề nhóm của các lựa chọn tự động ("default"). */
const val ModelGroupAuto = "Tự động"

private val ModelWordCase = mapOf(
    "gpt" to "GPT", "oss" to "OSS", "glm" to "GLM", "deepseek" to "DeepSeek", "gemini" to "Gemini",
    "gemma" to "Gemma", "qwen" to "Qwen", "qwq" to "QwQ", "kimi" to "Kimi", "mimo" to "MiMo",
    "grok" to "Grok", "llama" to "Llama", "mistral" to "Mistral", "codestral" to "Codestral",
    "claude" to "Claude", "minimax" to "MiniMax", "openai" to "OpenAI", "opencode" to "OpenCode",
    "openrouter" to "OpenRouter", "anthropic" to "Anthropic", "google" to "Google", "xai" to "xAI",
    "cli" to "CLI", "ai" to "AI", "vl" to "VL", "moe" to "MoE", "hy" to "HY", "zen" to "Zen",
)
private val ClaudeFamilyWords = setOf("opus", "sonnet", "haiku", "fable")
private val VersionToken = Regex("^[vV]?\\d+(\\.\\d+)*$")
private val SizeToken = Regex("^\\d+(\\.\\d+)?[bkmBKM]$")
private val ShortCodeToken = Regex("^[a-z]{1,3}\\d+(\\.\\d+)*$")
private val WordDigitsToken = Regex("^([a-z]+)(\\d.*)$")
private val ParenPart = Regex("\\(([^)]*)\\)")

private fun prettyModelWord(raw: String): String {
    val lower = raw.lowercase(Locale.US)
    ModelWordCase[lower]?.let { return it }
    return when {
        lower.matches(Regex("^o\\d.*")) -> lower // o3, o4-mini: kiểu viết của OpenAI
        lower.matches(Regex("^v\\d+(\\.\\d+)*$")) -> "V" + lower.drop(1)
        lower.matches(SizeToken) -> lower.uppercase(Locale.US)
        WordDigitsToken.matchEntire(lower)?.let { ModelWordCase.containsKey(it.groupValues[1]) } == true ->
            WordDigitsToken.matchEntire(lower)!!.let { m -> ModelWordCase.getValue(m.groupValues[1]) + m.groupValues[2] }
        lower.matches(ShortCodeToken) -> lower.uppercase(Locale.US)
        raw.any { it.isUpperCase() } -> raw
        else -> raw.replaceFirstChar { it.titlecase(Locale.US) }
    }
}

/** Tách ID thành các từ, ghép các số liền nhau thành phiên bản ("opus-5-5" → opus, 5.5). */
private fun modelIdWords(tail: String): List<String> {
    val raw = tail.split('-', '_', ' ', ':').filter { it.isNotEmpty() }
    val out = mutableListOf<String>()
    for (t in raw) {
        val prev = out.lastOrNull()
        if (prev != null && t.all { it.isDigit() } && prev.all { it.isDigit() || it == '.' } && prev.first().isDigit()) {
            out[out.size - 1] = "$prev.$t"
        } else {
            out += t
        }
    }
    return out
}

private fun normModelKey(s: String) = s.lowercase(Locale.US).filter { it.isLetterOrDigit() }

/**
 * Bộ định dạng tên model duy nhất của app (bộ chọn model, nút model trên thanh trên, cài đặt agent,
 * phiên mới, lịch). Ưu tiên tên máy chủ gửi khi tên đó đã đẹp (khác ID); bỏ ngoặc trong tên thành
 * nhãn ("(Khuyên dùng)", "(Nhanh)", "(Free)") hoặc chú thích; bỏ "Claude " trước Opus/Sonnet/Haiku/Fable;
 * nếu không có tên thì dựng từ ID: bỏ tiền tố nhà cung cấp ("opencode/"), đuôi "-free" thành nhãn
 * "Miễn phí", ghép số phiên bản ("5-5" → "5.5") và viết hoa theo bảng từ đã biết.
 */
fun modelDisplay(agentId: String, modelId: String, knownName: String? = null): ModelDisplay {
    val id = modelId.trim()
    val lowerId = id.lowercase(Locale.US)
    val label = knownName?.trim().orEmpty()
    val parens = ParenPart.findAll(label).map { it.groupValues[1].trim() }.filter { it.isNotEmpty() }.toList()

    if (id.isEmpty() || lowerId == "default") {
        val note = parens.firstOrNull()?.replaceFirstChar { it.titlecase(Locale.US) }.orEmpty()
        return ModelDisplay(
            name = if (id.isEmpty()) "Mặc định" else "Mặc định CLI",
            group = ModelGroupAuto, provider = "", tags = emptyList(), note = note,
            isAlias = false, version = emptyList(), showId = false,
        )
    }

    val providerRaw = if ('/' in id) id.substringBeforeLast('/') else ""
    var tail = id.substringAfterLast('/')
    val tags = linkedSetOf<ModelTag>()
    Regex("[-:_]free$", RegexOption.IGNORE_CASE).find(tail)?.let {
        tags += ModelTag.Free
        tail = tail.removeRange(it.range)
    }
    val words = modelIdWords(tail)
    val lowerWords = words.map { it.lowercase(Locale.US) }
    val isClaudeFamily = lowerWords.any { it in ClaudeFamilyWords } || lowerWords.firstOrNull() == "claude"

    // Tên máy chủ chỉ dùng khi nó là tên thật, không phải ID nhắc lại
    val labelIsPretty = label.isNotEmpty() &&
        !label.equals(id, ignoreCase = true) && !label.equals(tail, ignoreCase = true) &&
        '/' !in label && !(' ' !in label && ('-' in label || '_' in label) && label.none { it.isUpperCase() })

    var note = ""
    var name: String
    if (labelIsPretty) {
        val extra = mutableListOf<String>()
        for (p in parens) {
            val pl = p.lowercase(Locale.US)
            when {
                pl == "khuyên dùng" || pl == "recommended" -> tags += ModelTag.Recommended
                pl == "nhanh" || pl == "fast" -> tags += ModelTag.Fast
                pl == "free" || pl == "miễn phí" -> tags += ModelTag.Free
                pl == "id đầy đủ" || pl.startsWith("qua ") || pl == "antigravity" || pl == "agy" -> Unit
                ' ' !in p && p.all { it.isLetterOrDigit() || it == '.' } -> extra += p
                note.isEmpty() -> note = p
            }
        }
        name = (ParenPart.replace(label, " ").trim().split(Regex("\\s+")) + extra)
            .filter { it.isNotEmpty() }
            .joinToString(" ")
            .replace(Regex("\\bv(\\d)"), "V$1")
        val first = name.substringBefore(' ')
        if (first.equals("Claude", ignoreCase = true) &&
            name.substringAfter(' ').substringBefore(' ').lowercase(Locale.US) in ClaudeFamilyWords
        ) {
            name = name.substringAfter(' ')
        }
    } else {
        val kept = if (lowerWords.size > 1 && lowerWords[0] == "claude" && lowerWords[1] in ClaudeFamilyWords) words.drop(1) else words
        val parts = mutableListOf<String>()
        var i = 0
        while (i < kept.size) {
            val w = kept[i]
            val next = kept.getOrNull(i + 1)
            if (w.equals("gpt", ignoreCase = true) && next != null &&
                (next.first().isDigit() || next.equals("oss", ignoreCase = true))
            ) {
                parts += "GPT-" + prettyModelWord(next)
                i += 2
            } else {
                parts += prettyModelWord(w)
                i += 1
            }
        }
        name = parts.joinToString(" ").ifEmpty { id }
    }

    val nameWords = name.split(' ')
    val versionWord = nameWords.firstOrNull { VersionToken.matches(it.substringAfter("GPT-")) && !SizeToken.matches(it) }
    val version = versionWord?.substringAfter("GPT-")?.trimStart('V', 'v')
        ?.split('.')?.mapNotNull { it.toIntOrNull() }.orEmpty()

    // Bí danh: ID không có số nhưng tên có phiên bản ("opus" → "Opus 5.5")
    val isAlias = tail.none { it.isDigit() } && version.isNotEmpty() &&
        normModelKey(name).contains(normModelKey(tail))
    if (isAlias) tags += ModelTag.Latest

    val firstLower = lowerWords.firstOrNull().orEmpty()
    val vendor = when {
        isClaudeFamily -> "Claude"
        firstLower.startsWith("gemini") || firstLower.startsWith("gemma") -> "Gemini"
        firstLower == "gpt" || firstLower.startsWith("gpt") || firstLower.matches(Regex("^o\\d.*")) ||
            firstLower == "codex" -> "OpenAI"
        else -> prettyModelWord(WordDigitsToken.matchEntire(firstLower)?.groupValues?.get(1) ?: firstLower)
            .ifEmpty { "Model" }
    }
    val onAgy = agentId.equals("agy", ignoreCase = true)
    val group = if (onAgy && vendor != "Gemini") "$vendor qua Antigravity" else vendor
    val provider = when {
        providerRaw.isNotEmpty() -> providerRaw.split('/').joinToString(" ") { prettyModelWord(it) }
        onAgy -> "Antigravity"
        else -> ""
    }

    val idKey = normModelKey(tail)
    val nameKey = normModelKey(name)
    val showId = idKey != nameKey && idKey != "claude$nameKey"

    val orderedTags = ModelTag.values().filter { it in tags }
    return ModelDisplay(
        name = name, group = group, provider = provider, tags = orderedTags, note = note,
        isAlias = isAlias, version = version, showId = showId,
    )
}

/** Một hàng trong bộ chọn model. `pinned` là ID đầy đủ đã gộp vào hàng bí danh cùng tên. */
data class ModelPickerEntry(
    val option: AgentModelOption,
    val display: ModelDisplay,
    val pinned: AgentModelOption? = null,
) {
    fun matches(modelId: String): Boolean =
        option.id.equals(modelId, ignoreCase = true) || pinned?.id?.equals(modelId, ignoreCase = true) == true
}

data class ModelPickerGroup(val title: String, val entries: List<ModelPickerEntry>)

private fun compareVersionsDesc(a: List<Int>, b: List<Int>): Int {
    if (a.isEmpty() || b.isEmpty()) return (if (a.isEmpty()) 1 else 0) - (if (b.isEmpty()) 1 else 0)
    for (i in 0 until maxOf(a.size, b.size)) {
        val d = (b.getOrElse(i) { 0 }).compareTo(a.getOrElse(i) { 0 })
        if (d != 0) return d
    }
    return 0
}

/**
 * Tên cho nhóm gom các model lẻ khi đứng cạnh nhóm nhiều model. Ưu tiên nhà cung cấp chung nếu nhóm
 * kia không cùng nhà cung cấp đó ("OpenCode Zen"); không thì kể tên các hãng khi ít ("Grok, Kimi, GLM",
 * "Claude, OpenAI qua Antigravity"); "Model khác" chỉ khi không đặt tên được.
 */
private fun pooledGroupTitle(
    vendors: List<String>,
    pooled: List<ModelPickerEntry>,
    others: List<ModelPickerEntry>,
): String {
    val provider = pooled.map { it.display.provider }.distinct().singleOrNull().orEmpty()
    if (provider.isNotEmpty() && others.any { it.display.provider != provider }) return provider
    if (vendors.size <= 3) {
        val suffix = vendors.firstOrNull()?.let { v -> Regex(" qua .+$").find(v)?.value }.orEmpty()
        val sharedSuffix = suffix.isNotEmpty() && vendors.all { it.endsWith(suffix) }
        val names = if (sharedSuffix) vendors.map { it.removeSuffix(suffix) } else vendors
        val joined = names.filter { it.isNotBlank() && it != "Model" }.distinct()
        if (joined.size == names.size && joined.isNotEmpty()) {
            val title = joined.joinToString(", ") + if (sharedSuffix) suffix else ""
            if (title.length <= 40) return title
        }
    }
    return "Model khác"
}

/**
 * Chia danh sách model của một agent thành nhóm cho bộ chọn. `dedupe`: bí danh ("opus") và ID đầy đủ
 * cùng tên ("claude-opus-5-5") gộp một hàng. Nhóm "Tự động" đứng đầu; các nhóm khác theo thứ tự máy
 * chủ gửi; trong nhóm, bản mới hơn đứng trước. Nhiều nhóm chỉ có một model thì gom lại một nhóm.
 */
fun buildModelPickerGroups(
    agentId: String,
    options: List<AgentModelOption>,
    dedupe: Boolean = true,
): List<ModelPickerGroup> {
    val all = options.map { ModelPickerEntry(it, modelDisplay(agentId, it.id, it.label)) }
    val entries = if (!dedupe) all else {
        val consumed = mutableSetOf<String>()
        val merged = all.map { e ->
            if (!e.display.isAlias) return@map e
            val twin = all.firstOrNull { o ->
                !o.display.isAlias && o.option.id !in consumed &&
                    o.display.name.equals(e.display.name, ignoreCase = true) && o.display.group == e.display.group
            }
            if (twin != null) {
                consumed += twin.option.id
                e.copy(pinned = twin.option)
            } else e
        }
        merged.filter { it.option.id !in consumed || it.display.isAlias }
    }

    val byGroup = LinkedHashMap<String, MutableList<ModelPickerEntry>>()
    entries.forEach { byGroup.getOrPut(it.display.group) { mutableListOf() }.add(it) }
    val auto = byGroup.remove(ModelGroupAuto)
    val sorted = byGroup.mapValues { (_, list) ->
        list.sortedWith { a, b -> compareVersionsDesc(a.display.version, b.display.version) }
    }
    val singles = sorted.filterValues { it.size == 1 }
    val multis = sorted.filterValues { it.size > 1 }

    val result = mutableListOf<ModelPickerGroup>()
    if (auto != null) result += ModelPickerGroup(ModelGroupAuto, auto)
    if (singles.size >= 2) {
        multis.forEach { (t, l) -> result += ModelPickerGroup(t, l) }
        val pooled = singles.values.flatten()
        val title = if (multis.isEmpty()) {
            pooled.first().display.provider.ifEmpty { agentVisualFor(agentId).shortBadge }
        } else {
            pooledGroupTitle(singles.keys.toList(), pooled, multis.values.flatten())
        }
        result += ModelPickerGroup(title, pooled)
    } else {
        sorted.forEach { (t, l) -> result += ModelPickerGroup(t, l) }
    }
    return result
}
