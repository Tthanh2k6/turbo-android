package vn.trungthanh.turboandroid

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.indication
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.TextUnit
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

// ───────────────────────────── Token ─────────────────────────────
// Quy ước đầy đủ nằm ở DESIGN.md (gốc repo). Mọi màn hình chỉ dùng các bậc dưới đây.

/**
 * Năm bậc cỡ chữ thật sự khác nhau: 12 / 14 / 16 / 18 / 24. Tên cũ giữ lại cho tương thích
 * (micro = caption, label = body) và sẽ bị bỏ. Không dùng cỡ lẻ ngoài bảng này; không chữ nào dưới 12.
 */
object TextSize {
    /** Bí danh cũ của [caption] (cùng 12sp, không nhỏ hơn). */
    @Deprecated("Cùng cỡ với caption (12sp)", ReplaceWith("TextSize.caption"))
    val micro = 12.sp
    /** Dòng phụ, chú thích, giờ, bộ đếm, huy hiệu. */
    val caption = 12.sp
    /** Bí danh cũ của [body] (cùng 14sp). */
    @Deprecated("Cùng cỡ với body (14sp)", ReplaceWith("TextSize.body"))
    val label = 14.sp
    /** Chữ giao diện mặc định. */
    val body = 14.sp
    /** Nội dung để đọc: tin nhắn chat, đoạn văn dài. */
    val reading = 16.sp
    /** Tiêu đề màn hình, tiêu đề hộp thoại. */
    val title = 18.sp
    /** Số liệu chính, tiêu đề lớn. */
    val display = 24.sp
}

/** Bốn mức bo góc. */
object Radius {
    /** Vạch, ô đánh dấu nhỏ. */
    val xs = 4.dp
    /** Huy hiệu, chip, nút nhỏ. */
    val sm = 6.dp
    /** Nút, ô nhập, hàng danh sách, thẻ. */
    val md = 10.dp
    /** Hộp thoại, bảng nổi. */
    val lg = 16.dp
}

/** Phông giao diện: Be Vietnam Pro (vẽ cho tiếng Việt, dấu không bị dính dòng). */
val AppFont = FontFamily(
    Font(R.font.be_vietnam_pro_regular, FontWeight.Normal),
    Font(R.font.be_vietnam_pro_medium, FontWeight.Medium),
    Font(R.font.be_vietnam_pro_semibold, FontWeight.SemiBold),
    Font(R.font.be_vietnam_pro_bold, FontWeight.Bold),
)

/** Phông đơn cách: chỉ cho mã, lệnh, đường dẫn, mã định danh và cột số. */
val MonoFont = FontFamily(
    Font(R.font.jetbrains_mono_regular, FontWeight.Normal),
    Font(R.font.jetbrains_mono_medium, FontWeight.Medium),
    Font(R.font.jetbrains_mono_bold, FontWeight.Bold),
)

/** Kiểu chữ gốc. Luôn dựng TextStyle bằng `AppTextStyle.copy(...)` để giữ đúng phông. */
val AppTextStyle = TextStyle(fontFamily = AppFont, letterSpacing = 0.sp)

/**
 * Màu chữ/icon đặt trên nền màu nhấn: đen hoặc trắng, chọn bên có tương phản cao hơn
 * (tương đương ngưỡng độ sáng accent > 0,179 thì dùng đen).
 */
val OnAccent: Color
    get() = onColorFor(AppThemeState.palette.accent)

/**
 * Chữ/icon trên một nền màu đặc bất kỳ (accent, DangerRed, màu agent): đen hoặc trắng,
 * bên nào tương phản cao hơn. Dùng thay cho logic tự chép trong từng màn.
 */
fun onColorFor(bg: Color): Color {
    val dark = Color(0xFF0B0C0E)
    return if (contrastOf(dark, bg) >= contrastOf(Color.White, bg)) dark else Color.White
}

/** Tỉ lệ tương phản WCAG 2 giữa hai màu đục. */
private fun contrastOf(a: Color, b: Color): Float {
    val la = a.luminance()
    val lb = b.luminance()
    return (maxOf(la, lb) + 0.05f) / (minOf(la, lb) + 0.05f)
}

/** Đẩy `fg` dần về đen/trắng tới khi đạt `target` trên nền `bg`. Giữ nguyên nếu đã đủ. */
private fun readableOn(fg: Color, bg: Color, target: Float = 4.5f): Color {
    if (contrastOf(fg, bg) >= target) return fg
    val toward = if (bg.luminance() > 0.4f) Color.Black else Color.White
    for (i in 1..10) {
        val c = lerp(fg, toward, i / 10f)
        if (contrastOf(c, bg) >= target) return c
    }
    return toward
}

// ───────────────────────────── Nút ─────────────────────────────

enum class ButtonKind {
    /** Hành động chính của vùng. Mỗi vùng tối đa một nút. */
    Primary,
    /** Hành động thường: nền xám nhẹ, không viền. */
    Tonal,
    /** Hành động phụ: chỉ có chữ. */
    Ghost,
    /** Hành động phá huỷ. */
    Danger,
}

@Composable
fun AppButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    kind: ButtonKind = ButtonKind.Tonal,
    icon: String? = null,
    enabled: Boolean = true,
    compact: Boolean = false,
    loading: Boolean = false,
) {
    val bg = when {
        !enabled -> if (kind == ButtonKind.Ghost) Color.Transparent else ElevatedSurface.copy(alpha = 0.5f)
        kind == ButtonKind.Primary -> ClaudeAmber
        kind == ButtonKind.Tonal -> ElevatedSurface
        kind == ButtonKind.Danger -> DangerRed.copy(alpha = 0.14f)
        else -> Color.Transparent
    }
    val fg = when {
        !enabled -> TextMuted
        kind == ButtonKind.Primary -> OnAccent
        kind == ButtonKind.Tonal -> TextPrimary
        kind == ButtonKind.Danger -> DangerRed
        else -> TextSecondary
    }
    // compact: phần nhìn thấy cao 36dp, vùng chạm vẫn 44dp (4dp trong suốt trên/dưới).
    val interaction = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(if (compact) Radius.sm else Radius.md)
    val frame = if (compact) {
        modifier
            .heightIn(min = 44.dp)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled && !loading,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(vertical = 4.dp)
            .clip(shape)
            .background(bg)
            .indication(interaction, LocalIndication.current)
    } else {
        modifier
            .height(44.dp)
            .clip(shape)
            .background(bg)
            .clickable(enabled = enabled && !loading, role = Role.Button, onClick = onClick)
    }
    Row(
        modifier = frame.padding(horizontal = if (compact) 10.dp.spaced else 14.dp.spaced),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (loading) {
            SpinningRing(color = fg, size = 14.dp, stroke = 1.8.dp)
            Spacer(Modifier.width(8.dp))
        } else if (icon != null) {
            LineIcon(icon, fg, size = if (compact) 14.dp else 16.dp, stroke = 1.9.dp)
            Spacer(Modifier.width(if (compact) 6.dp else 8.dp))
        }
        Text(
            text = label,
            color = fg,
            fontSize = TextSize.body,
            fontWeight = if (kind == ButtonKind.Primary) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Nút chỉ có icon. Không viền, không nền; `selected` mới có nền xám.
 * `contentDescription`: tên đọc cho TalkBack và chữ gợi ý khi nhấn giữ. Luôn truyền cho nút mới.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppIconButton(
    icon: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = TextSecondary,
    size: Dp = 44.dp,
    iconSize: Dp = 20.dp,
    selected: Boolean = false,
    enabled: Boolean = true,
    contentDescription: String? = null,
) {
    val button = @Composable { outer: Modifier ->
        Box(
            modifier = outer
                .size(size)
                .clip(RoundedCornerShape(Radius.md))
                .background(if (selected) ElevatedSurface else Color.Transparent)
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                .semantics { if (contentDescription != null) this.contentDescription = contentDescription },
            contentAlignment = Alignment.Center,
        ) {
            LineIcon(
                d = icon,
                color = when {
                    !enabled -> TextMuted.copy(alpha = 0.5f)
                    selected && tint == TextSecondary -> TextPrimary
                    else -> tint
                },
                size = iconSize,
                stroke = 1.8.dp,
            )
        }
    }
    if (contentDescription.isNullOrEmpty()) {
        button(modifier)
    } else {
        TooltipBox(
            positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
            tooltip = {
                PlainTooltip(
                    containerColor = ElevatedSurface,
                    contentColor = TextPrimary,
                    shape = RoundedCornerShape(Radius.sm),
                ) {
                    Text(contentDescription, fontSize = TextSize.caption, color = TextPrimary)
                }
            },
            state = rememberTooltipState(),
            modifier = modifier,
            // Gợi ý khi nhấn giữ không giành focus: ô soạn giữ focus, bàn phím không đóng.
            focusable = false,
        ) {
            button(Modifier)
        }
    }
}

/**
 * Lựa chọn trong một nhóm (tab, bộ lọc, mức độ). Đang chọn: nền xám + chữ đậm.
 * Không chọn: chỉ có chữ. Không bao giờ có viền.
 */
@Composable
fun ChoiceChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: String? = null,
    dot: Color? = null,
    mono: Boolean = false,
    enabled: Boolean = true,
) {
    val fg = when {
        !enabled -> TextMuted.copy(alpha = 0.6f)
        selected -> TextPrimary
        else -> TextSecondary
    }
    Row(
        modifier = modifier
            .height(40.dp)
            .clip(RoundedCornerShape(Radius.sm))
            .background(if (selected) ElevatedSurface else Color.Transparent)
            .selectable(selected = selected, enabled = enabled, role = Role.Tab, onClick = onClick)
            .padding(horizontal = 12.dp.spaced),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (dot != null) {
            StatusDot(dot, size = 6.dp)
            Spacer(Modifier.width(8.dp))
        }
        if (icon != null) {
            LineIcon(icon, fg, size = 15.dp, stroke = 1.8.dp)
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text = label,
            color = fg,
            fontSize = TextSize.body,
            fontFamily = if (mono) MonoFont else AppFont,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Nút mở bộ chọn (dự án, nhánh, model, chế độ): chữ + mũi tên xuống, không viền, không nền.
 * `dot` là chấm màu nhận diện (ví dụ màu agent). `color` tô cả icon lẫn chữ, chỉ dùng cho
 * trạng thái mang nghĩa (ví dụ `DangerRed` cho chế độ quyền nguy hiểm).
 */
@Composable
fun PickerButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: String? = null,
    dot: Color? = null,
    mono: Boolean = false,
    enabled: Boolean = true,
    maxWidth: Dp = 280.dp,
    color: Color? = null,
    pill: Boolean = false,
) {
    val shape = if (pill) CircleShape else RoundedCornerShape(Radius.sm)
    val pillBg = if (pill) CardSurface else Color.Transparent
    val pillBorder = when {
        !pill -> null
        color != null -> color.copy(alpha = 0.45f)
        else -> Hairline
    }
    Row(
        modifier = modifier
            .height(if (pill) 36.dp else 40.dp)
            .widthIn(max = maxWidth)
            .clip(shape)
            .background(pillBg)
            .then(
                if (pillBorder != null) Modifier.border(1.dp, pillBorder, shape) else Modifier
            )
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(start = if (pill) 12.dp else 8.dp, end = if (pill) 10.dp else 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (dot != null) {
            StatusDot(dot, size = 7.dp)
            Spacer(Modifier.width(8.dp))
        }
        if (icon != null) {
            LineIcon(icon, if (enabled) color ?: TextSecondary else TextMuted, size = 16.dp, stroke = 1.8.dp)
            Spacer(Modifier.width(8.dp))
        }
        Text(
            text = label,
            color = if (enabled) color ?: TextPrimary else TextMuted,
            fontSize = TextSize.body,
            fontFamily = if (mono) MonoFont else AppFont,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        Spacer(Modifier.width(4.dp))
        LineIcon(Ic.CHEVRON_DOWN, TextMuted, size = 14.dp, stroke = 1.8.dp)
    }
}

/**
 * Nhãn trạng thái nhỏ: chữ màu trên nền cùng màu pha loãng, không viền.
 * Chữ tự đậm/nhạt thêm cho tới khi đạt 4,5:1 trên nền pha đó.
 */
@Composable
fun Badge(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = TextSecondary,
    mono: Boolean = false,
) {
    val tint = color.copy(alpha = 0.12f).compositeOver(CardSurface)
    Text(
        text = text,
        color = readableOn(color, tint),
        fontSize = TextSize.caption,
        fontFamily = if (mono) MonoFont else AppFont,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        softWrap = false,
        modifier = modifier
            .clip(RoundedCornerShape(Radius.xs))
            .background(color.copy(alpha = 0.12f))
            .padding(horizontal = 6.dp, vertical = 1.dp),
    )
}

// ───────────────────────────── Cấu trúc ─────────────────────────────

/** Tiêu đề một nhóm trong danh sách hay bảng: chữ thường, không in hoa, không giãn chữ. */
@Composable
fun SectionHeader(
    text: String,
    modifier: Modifier = Modifier,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 32.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            color = TextMuted,
            fontSize = TextSize.caption,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (trailing != null) trailing()
    }
}

/** Thanh trên cùng của một màn hình: tiêu đề bên trái, các hành động bên phải. */
@Composable
fun ScreenTopBar(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String = "",
    subtitleMono: Boolean = false,
    leading: (@Composable RowScope.() -> Unit)? = null,
    actions: (@Composable RowScope.() -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(if (LocalSpacing.current.scale < 1f) 52.dp else 60.dp)
            .padding(horizontal = 12.dp.spaced),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) {
            leading()
            Spacer(Modifier.width(8.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                color = TextPrimary,
                fontSize = TextSize.title,
                lineHeight = 23.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotEmpty()) {
                Text(
                    text = subtitle,
                    color = TextMuted,
                    fontSize = TextSize.caption,
                    lineHeight = 16.sp,
                    fontFamily = if (subtitleMono) MonoFont else AppFont,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (actions != null) {
            Spacer(Modifier.width(8.dp))
            actions()
        }
    }
}

/**
 * Một hàng trong danh sách. Đang chọn: nền xám. Không viền, không thẻ bao ngoài.
 * `trailing` cho giờ, huy hiệu hay nút ⋮.
 */
@Composable
fun ListRow(
    title: String,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    subtitle: String = "",
    icon: String? = null,
    iconTint: Color = TextSecondary,
    dot: Color? = null,
    selected: Boolean = false,
    mono: Boolean = false,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = if (subtitle.isEmpty()) 44.dp else 56.dp)
            .clip(RoundedCornerShape(Radius.md))
            .background(if (selected) ElevatedSurface else Color.Transparent)
            .let { if (onClick != null) it.clickable(role = Role.Button, onClick = onClick) else it }
            .padding(horizontal = 10.dp.spaced, vertical = 6.dp.spaced),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (dot != null) {
            StatusDot(dot, size = 7.dp)
            Spacer(Modifier.width(10.dp))
        }
        if (icon != null) {
            LineIcon(icon, if (selected && iconTint == TextSecondary) TextPrimary else iconTint, size = 18.dp, stroke = 1.8.dp)
            Spacer(Modifier.width(10.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                color = TextPrimary,
                fontSize = TextSize.body,
                lineHeight = 20.sp,
                fontFamily = if (mono) MonoFont else AppFont,
                fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotEmpty()) {
                Text(
                    text = subtitle,
                    color = TextMuted,
                    fontSize = TextSize.caption,
                    lineHeight = 16.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(8.dp))
            trailing()
        }
    }
}

/**
 * Một dòng cài đặt: tên (và một dòng giải thích nếu thật sự cần) bên trái, điều khiển bên phải.
 * Các dòng đứng liền nhau, ngăn bằng khoảng trống; không bọc mỗi dòng trong một thẻ.
 * `onClick`: chạm cả dòng (kể cả tên) làm cùng việc với điều khiển, ví dụ
 * `onClick = { onCheckedChange(!checked) }` cho dòng có `AppSwitch`.
 */
@Composable
fun SettingRow(
    title: String,
    modifier: Modifier = Modifier,
    hint: String = "",
    onClick: (() -> Unit)? = null,
    control: (@Composable RowScope.() -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .let {
                if (onClick != null) {
                    it.clip(RoundedCornerShape(Radius.md)).clickable(role = Role.Button, onClick = onClick)
                } else {
                    it
                }
            }
            .padding(vertical = 6.dp.spaced),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                color = TextPrimary,
                fontSize = TextSize.body,
                lineHeight = 20.sp,
            )
            if (hint.isNotEmpty()) {
                Text(
                    text = hint,
                    color = TextMuted,
                    fontSize = TextSize.caption,
                    lineHeight = 17.sp,
                )
            }
        }
        if (control != null) {
            Spacer(Modifier.width(16.dp))
            control()
        }
    }
}

/**
 * Đoạn mô tả kẹp [collapsedLines] dòng; chỉ khi chữ bị cắt mới có nút Ghost "Xem thêm" / "Thu gọn".
 * [stateKey] giữ trạng thái mở theo mục (vd đường dẫn skill) qua xoay màn và cuộn danh sách.
 */
@Composable
fun ExpandableText(
    text: String,
    modifier: Modifier = Modifier,
    stateKey: String = text,
    collapsedLines: Int = 2,
    color: Color = TextSecondary,
) {
    var expanded by rememberSaveable(stateKey) { mutableStateOf(false) }
    var overflows by remember(text) { mutableStateOf(false) }
    Column(modifier.fillMaxWidth()) {
        Text(
            text = text,
            color = color,
            fontSize = TextSize.body,
            lineHeight = 20.sp,
            maxLines = if (expanded) Int.MAX_VALUE else collapsedLines,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { if (!expanded) overflows = it.hasVisualOverflow },
        )
        if (expanded || overflows) {
            AppButton(
                label = if (expanded) "Thu gọn" else "Xem thêm",
                onClick = { expanded = !expanded },
                kind = ButtonKind.Ghost,
                compact = true,
                // Chữ nút thẳng mép chữ mô tả (bù lề trong của nút Ghost)
                modifier = Modifier.offset(x = -(10.dp.spaced)),
            )
        }
    }
}

/** Một số liệu: nhãn nhỏ ở trên, giá trị ở dưới. Đặt cạnh nhau trong Row, không đóng khung từng ô. */
@Composable
fun Metric(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    valueColor: Color = TextPrimary,
    hint: String = "",
) {
    Column(modifier) {
        Text(
            text = label,
            color = TextMuted,
            fontSize = TextSize.caption,
            lineHeight = 16.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = value,
            color = valueColor,
            fontSize = TextSize.title,
            lineHeight = 23.sp,
            fontWeight = FontWeight.SemiBold,
            style = AppTextStyle.copy(fontFeatureSettings = "tnum"),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (hint.isNotEmpty()) {
            Text(
                text = hint,
                color = TextMuted,
                fontSize = TextSize.caption,
                lineHeight = 15.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Một dòng trong menu hành động (menu ⋮, menu ngữ cảnh). */
@Composable
fun MenuRow(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: String? = null,
    tint: Color = TextPrimary,
    hint: String = "",
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(Radius.md))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp.spaced),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            LineIcon(icon, if (tint == TextPrimary) TextSecondary else tint, size = 18.dp, stroke = 1.8.dp)
            Spacer(Modifier.width(12.dp))
        }
        Text(
            text = label,
            color = tint,
            fontSize = TextSize.body,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (hint.isNotEmpty()) {
            Text(text = hint, color = TextMuted, fontSize = TextSize.caption, maxLines = 1)
        }
    }
}

/** Trạng thái trống: chữ nằm thẳng trên nền, không thẻ, không ô icon. */
@Composable
fun EmptyState(
    title: String,
    modifier: Modifier = Modifier,
    hint: String = "",
    icon: String? = null,
    action: (@Composable () -> Unit)? = null,
) {
    Column(
        modifier = modifier.padding(24.dp.spaced),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        if (icon != null) {
            LineIcon(icon, TextMuted, size = 28.dp, stroke = 1.5.dp)
            Spacer(Modifier.height(12.dp))
        }
        Text(
            text = title,
            color = TextSecondary,
            fontSize = TextSize.reading,
            lineHeight = 22.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
        )
        if (hint.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = hint,
                color = TextMuted,
                fontSize = TextSize.body,
                lineHeight = 19.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(max = 360.dp),
            )
        }
        if (action != null) {
            Spacer(Modifier.height(16.dp))
            action()
        }
    }
}


// ───────────────────────────── Ô nhập ─────────────────────────────

/**
 * Ô nhập chuẩn: nền "giếng" (CodeSurface) có viền mảnh; đang focus thì viền màu nhấn.
 * - `label`: nhãn hiện trên ô (bắt buộc với ô trong biểu mẫu; placeholder chỉ là ví dụ).
 * - `error`: dòng lỗi đỏ dưới ô, viền ô đỏ. `null` = không lỗi.
 * - `visualTransformation`: ví dụ `PasswordVisualTransformation()` cho token.
 * - `prefix`: chữ cố định trước nội dung, ví dụ `"http://127.0.0.1:"`.
 * - `enabled = false`: hiện như chữ thường (không giếng), dành cho dữ liệu chỉ đọc.
 * - `focusRequester`: gắn thẳng vào ô nhập bên trong (ví dụ focus ô đầu của biểu mẫu).
 * - `textSize`: cỡ chữ của nội dung/placeholder/prefix; `TextSize.reading` (16) cho ô sửa văn bản dài.
 * TalkBack đọc ô nhập bằng `label` (hoặc `placeholder` khi không có nhãn).
 */
@Composable
fun AppTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    singleLine: Boolean = true,
    mono: Boolean = false,
    icon: String? = null,
    minHeight: Dp = 44.dp,
    enabled: Boolean = true,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    label: String? = null,
    error: String? = null,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    prefix: String? = null,
    focusRequester: FocusRequester? = null,
    textSize: TextUnit = TextSize.body,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val family = if (mono) MonoFont else AppFont
    // 14sp → 20sp dòng (như cũ); cỡ lớn hơn giữ ≥ 1,5× cỡ chữ.
    val fieldLineHeight = if (textSize.value <= 14f) 20.sp else (textSize.value * 1.5f).sp
    val accessibleName = label?.takeIf { it.isNotEmpty() } ?: placeholder.takeIf { it.isNotEmpty() }
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val errorText = error?.takeIf { it.isNotEmpty() }
    val hasError = errorText != null
    val wellModifier = if (enabled) {
        Modifier.surfaceCard(
            radius = Radius.md,
            bg = CodeSurface,
            borderColor = when {
                hasError -> DangerRed
                focused -> ClaudeAmber
                else -> Color.Unspecified
            },
        )
    } else {
        Modifier
    }
    Column(modifier) {
        if (!label.isNullOrEmpty()) {
            Text(
                text = label,
                color = TextSecondary,
                fontSize = TextSize.body,
                lineHeight = 19.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                // Nhãn đã là tên của ô nhập bên dưới; ẩn khỏi TalkBack để không đọc hai lần.
                modifier = Modifier.clearAndSetSemantics { },
            )
            Spacer(Modifier.height(6.dp))
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = minHeight)
                .then(wellModifier)
                .padding(
                    horizontal = if (enabled) 12.dp else 0.dp,
                    vertical = if (singleLine) 0.dp else 10.dp,
                ),
            verticalAlignment = if (singleLine) Alignment.CenterVertically else Alignment.Top,
        ) {
            if (icon != null) {
                LineIcon(icon, TextMuted, size = 16.dp, stroke = 1.8.dp)
                Spacer(Modifier.width(8.dp))
            }
            if (!prefix.isNullOrEmpty()) {
                Text(
                    text = prefix,
                    color = TextMuted,
                    fontSize = textSize,
                    lineHeight = fieldLineHeight,
                    fontFamily = family,
                    maxLines = 1,
                    softWrap = false,
                )
            }
            Box(Modifier.weight(1f), contentAlignment = if (singleLine) Alignment.CenterStart else Alignment.TopStart) {
                if (value.isEmpty() && placeholder.isNotEmpty()) {
                    Text(
                        text = placeholder,
                        color = TextMuted,
                        fontSize = textSize,
                        lineHeight = fieldLineHeight,
                        fontFamily = family,
                        maxLines = if (singleLine) 1 else Int.MAX_VALUE,
                        overflow = TextOverflow.Ellipsis,
                        // Placeholder đã được đọc qua tên của ô nhập (khi không có nhãn).
                        modifier = Modifier.clearAndSetSemantics { },
                    )
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    singleLine = singleLine,
                    enabled = enabled,
                    textStyle = AppTextStyle.copy(
                        color = if (enabled) TextPrimary else TextSecondary,
                        fontSize = textSize,
                        lineHeight = fieldLineHeight,
                        fontFamily = family,
                    ),
                    cursorBrush = SolidColor(ClaudeAmber),
                    keyboardOptions = keyboardOptions,
                    keyboardActions = keyboardActions,
                    visualTransformation = visualTransformation,
                    interactionSource = interaction,
                    modifier = Modifier
                        .fillMaxWidth()
                        .let { if (focusRequester != null) it.focusRequester(focusRequester) else it }
                        .semantics {
                            if (accessibleName != null) this.contentDescription = accessibleName
                            if (errorText != null) this.error(errorText)
                        },
                )
            }
            if (trailing != null) {
                Spacer(Modifier.width(6.dp))
                trailing()
            }
        }
        if (hasError) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = errorText.orEmpty(),
                color = DangerRed,
                fontSize = TextSize.caption,
                lineHeight = 16.sp,
            )
        }
    }
}

/**
 * Ô đánh dấu 20dp trong vùng chạm 44dp. Có `label` thì cả dòng (ô + chữ) chạm được.
 * Dùng trong biểu mẫu áp dụng khi bấm Lưu; việc có hiệu lực ngay thì dùng `AppSwitch`.
 */
@Composable
fun AppCheckbox(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    hint: String = "",
    enabled: Boolean = true,
) {
    Row(
        modifier = modifier
            .heightIn(min = 44.dp)
            .clip(RoundedCornerShape(Radius.md))
            .toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = onCheckedChange)
            .padding(horizontal = if (label.isNullOrEmpty()) 12.dp else 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val boxColor = when {
            !enabled -> TextMuted.copy(alpha = 0.5f)
            checked -> ClaudeAmber
            else -> TextMuted
        }
        Box(
            modifier = Modifier
                .size(20.dp)
                .clip(RoundedCornerShape(Radius.xs))
                .background(if (checked) boxColor else Color.Transparent)
                .border(BorderStroke(1.5.dp, boxColor), RoundedCornerShape(Radius.xs)),
            contentAlignment = Alignment.Center,
        ) {
            if (checked) LineIcon(Ic.CHECK, OnAccent, size = 14.dp, stroke = 2.2.dp)
        }
        if (!label.isNullOrEmpty()) {
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f, fill = false)) {
                Text(
                    text = label,
                    color = if (enabled) TextPrimary else TextMuted,
                    fontSize = TextSize.body,
                    lineHeight = 20.sp,
                )
                if (hint.isNotEmpty()) {
                    Text(text = hint, color = TextMuted, fontSize = TextSize.caption, lineHeight = 16.sp)
                }
            }
        }
    }
}

// ───────────────────────────── Thông báo tại chỗ ─────────────────────────────

enum class NoticeKind {
    /** Lỗi: thẻ viền đỏ, chữ chính. Nên kèm `action` "Thử lại" khi làm lại được. */
    Error,
    /** Thành công: một dòng có dấu tích, không khung. */
    Success,
    /** Thông tin: thẻ nền nhẹ, không viền. */
    Info,
}

/**
 * Thông báo đặt ngay cạnh thứ vừa thay đổi (đầu form, đầu danh sách). Thay mọi bản
 * `XxxNotice` riêng trong các màn. `onDismiss` != null thì có nút đóng.
 * `onRetry` != null thì có sẵn nút Ghost "Thử lại" (đừng tự viết lại trong `action`);
 * `action` cho nút khác, đứng sau "Thử lại".
 */
@Composable
fun InlineNotice(
    text: String,
    modifier: Modifier = Modifier,
    kind: NoticeKind = NoticeKind.Info,
    onDismiss: (() -> Unit)? = null,
    onRetry: (() -> Unit)? = null,
    action: (@Composable RowScope.() -> Unit)? = null,
) {
    val boxed = kind != NoticeKind.Success
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = if (boxed) 44.dp else 32.dp)
            .let {
                when (kind) {
                    NoticeKind.Error -> it.surfaceCard(radius = Radius.md, borderColor = DangerRed)
                    NoticeKind.Info -> it.surfaceCard(radius = Radius.md)
                    NoticeKind.Success -> it
                }
            }
            .semantics { liveRegion = LiveRegionMode.Polite }
            // Hộp không đệm dọc: nút gọn (vùng chạm 44) vừa khít chiều cao tối thiểu 44.
            .padding(
                start = if (boxed) 12.dp.spaced else 0.dp,
                end = if (boxed) 4.dp else 0.dp,
                top = if (boxed) 0.dp else 4.dp,
                bottom = if (boxed) 0.dp else 4.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val (icon, iconTint) = when (kind) {
            NoticeKind.Error -> Ic.ALERT to DangerRed
            NoticeKind.Success -> Ic.CHECK to StatusGreen
            NoticeKind.Info -> Ic.INFO to TextSecondary
        }
        LineIcon(icon, iconTint, size = 16.dp, stroke = 1.8.dp)
        Spacer(Modifier.width(8.dp))
        Text(
            text = text,
            color = if (kind == NoticeKind.Success) TextSecondary else TextPrimary,
            fontSize = TextSize.body,
            lineHeight = 20.sp,
            modifier = Modifier.weight(1f).padding(vertical = 6.dp),
        )
        if (onRetry != null) {
            Spacer(Modifier.width(8.dp))
            AppButton("Thử lại", onClick = onRetry, kind = ButtonKind.Ghost, compact = true)
        }
        if (action != null) {
            Spacer(Modifier.width(8.dp))
            action()
        }
        if (onDismiss != null) {
            AppIconButton(Ic.CLOSE, onDismiss, size = 36.dp, iconSize = 16.dp, contentDescription = "Đóng thông báo")
        }
    }
}

// ───────────────────────────── Menu ─────────────────────────────

/**
 * Menu thả xuống neo vào nút mở nó (⋮, chọn nhanh). Đặt `AppIconButton` và `AppMenu` chung
 * một `Box` để menu neo đúng chỗ; bên trong là các `MenuRow`. Không dùng `AppDialog` làm menu.
 */
@Composable
fun AppMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        modifier = modifier.widthIn(min = 200.dp, max = 320.dp),
        shape = RoundedCornerShape(Radius.md),
        containerColor = PanelBg,
        tonalElevation = 0.dp,
        shadowElevation = 8.dp,
        border = BorderStroke(1.dp, Hairline),
    ) {
        Column(Modifier.padding(horizontal = 4.dp), content = content)
    }
}

// ───────────────────────────── Hộp thoại ─────────────────────────────

/**
 * Khung hộp thoại chuẩn. Chỉ dùng khi việc đó thật sự cần chặn màn hình
 * (xác nhận xoá, biểu mẫu). Nội dung đặt thẳng trên nền hộp, không lồng thẻ.
 * - `dismissOnOutside`: hộp có ô nhập truyền `false` để chạm nhầm ra ngoài không mất chữ.
 * - Hộp cao tối đa 85% màn hình; hàng nút luôn hiện. `scrollable = true` cho nội dung
 *   tự cuộn (đừng bật khi nội dung đã có `LazyColumn`/`verticalScroll` riêng).
 */
@Composable
fun AppDialog(
    title: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String = "",
    maxWidth: Dp = 460.dp,
    dismissOnOutside: Boolean = true,
    scrollable: Boolean = false,
    actions: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val maxHeight = LocalConfiguration.current.screenHeightDp.dp * 0.85f
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnClickOutside = dismissOnOutside,
        ),
    ) {
        Column(
            modifier = modifier
                .padding(24.dp)
                .widthIn(max = maxWidth)
                .heightIn(max = maxHeight)
                .fillMaxWidth()
                .clip(RoundedCornerShape(Radius.lg))
                .background(PanelBg)
                .border(1.dp, Hairline, RoundedCornerShape(Radius.lg))
                .padding(20.dp.spaced),
        ) {
            Text(
                text = title,
                color = TextPrimary,
                fontSize = TextSize.title,
                lineHeight = 23.sp,
                fontWeight = FontWeight.SemiBold,
            )
            if (subtitle.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = subtitle,
                    color = TextSecondary,
                    fontSize = TextSize.body,
                    lineHeight = 19.sp,
                )
            }
            Spacer(Modifier.height(16.dp.spaced))
            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .let { if (scrollable) it.verticalScroll(rememberScrollState()) else it },
                content = content,
            )
            if (actions != null) {
                Spacer(Modifier.height(20.dp.spaced))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                    content = actions,
                )
            }
        }
    }
}
