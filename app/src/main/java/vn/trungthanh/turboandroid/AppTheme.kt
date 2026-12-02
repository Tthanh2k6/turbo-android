package vn.trungthanh.turboandroid

import androidx.compose.foundation.layout.heightIn
import android.content.Context
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

data class AccentSwatch(
    val id: String,
    val label: String,
    val color: Color,
)

val AccentSwatches = listOf(
    AccentSwatch("theme", "Theo theme", Color(0xFF9CA3AF)),
    AccentSwatch("amber", "Đồng Claude", Color(0xFFF59E0B)),
    AccentSwatch("emerald", "Lục bảo Codex", Color(0xFF10B981)),
    AccentSwatch("blue", "Lam Cobalt", Color(0xFF3B82F6)),
    AccentSwatch("rose", "Đỏ Crimson", Color(0xFFEF4444)),
    AccentSwatch("cyan", "Xanh Cyan", Color(0xFF06B6D4)),
)

fun accentColorFor(accentId: String): Color {
    return AccentSwatches.firstOrNull { it.id == accentId }?.color ?: Color(0xFF3B82F6)
}

data class AppThemeSettings(
    val themeMode: String = "dark", // "dark" | "light" | "system"
    val accentId: String = "amber",
    val fontScalePercent: Int = 100, // 90..130
    val compactDensity: Boolean = false,
    val paletteId: String = "turbo", // "turbo" or a ThemeFamilies id
)

data class AppPalette(
    val isDark: Boolean,
    val bg: Color,
    val panelBg: Color,
    val cardSurface: Color,
    val elevatedSurface: Color,
    val codeSurface: Color,
    val hairline: Color,
    val accent: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val statusGreen: Color,
    val statusAmber: Color,
    val dangerRed: Color,
)

fun buildPalette(isDark: Boolean, accent: Color): AppPalette {
    return if (isDark) {
        AppPalette(
            isDark = true,
            bg = Color(0xFF0B0C0E),
            panelBg = Color(0xFF111316),
            cardSurface = Color(0xFF131518),
            elevatedSurface = Color(0xFF1C1F24),
            codeSurface = Color(0xFF0B0C0E),
            hairline = Color(0xFF252932),
            accent = accent,
            textPrimary = Color(0xFFF3F4F6),
            textSecondary = Color(0xFFC8CDD6),
            textMuted = Color(0xFF9CA3AF),
            statusGreen = Color(0xFF10B981),
            statusAmber = Color(0xFFF59E0B),
            dangerRed = Color(0xFFEF4444),
        )
    } else {
        AppPalette(
            isDark = false,
            bg = Color(0xFFF5F6F8),
            panelBg = Color(0xFFECEEF3),
            cardSurface = Color(0xFFFFFFFF),
            elevatedSurface = Color(0xFFE3E7EF),
            codeSurface = Color(0xFFF0F2F6),
            hairline = Color(0xFFD5DAE3),
            accent = accent,
            textPrimary = Color(0xFF11141A),
            textSecondary = Color(0xFF3A4150),
            textMuted = Color(0xFF5C6475),
            statusGreen = Color(0xFF059669),
            statusAmber = Color(0xFFD97706),
            dangerRed = Color(0xFFDC2626),
        )
    }
}

/** A colour theme family with a dark and a light variant (official palettes, mapped onto the app tokens). */
data class ThemeFamily(
    val id: String,
    val label: String,
    val description: String,
    val dark: AppPalette,
    val light: AppPalette,
)

val ThemeFamilies: List<ThemeFamily> = listOf(
    ThemeFamily("catppuccin", "Catppuccin", "Mocha / Latte · pastel dịu, ít chói",
        dark = AppPalette(isDark = true, bg = Color(0xFF1E1E2E), panelBg = Color(0xFF181825), cardSurface = Color(0xFF313244), elevatedSurface = Color(0xFF45475A), codeSurface = Color(0xFF11111B), hairline = Color(0xFF45475A), accent = Color(0xFFCBA6F7), textPrimary = Color(0xFFCDD6F4), textSecondary = Color(0xFFBAC2DE), textMuted = Color(0xFF9399B2), statusGreen = Color(0xFFA6E3A1), statusAmber = Color(0xFFF9E2AF), dangerRed = Color(0xFFF38BA8)),
        light = AppPalette(isDark = false, bg = Color(0xFFEFF1F5), panelBg = Color(0xFFE6E9EF), cardSurface = Color(0xFFFFFFFF), elevatedSurface = Color(0xFFDCE0E8), codeSurface = Color(0xFFE6E9EF), hairline = Color(0xFFCCD0DA), accent = Color(0xFF8839EF), textPrimary = Color(0xFF4C4F69), textSecondary = Color(0xFF5C5F77), textMuted = Color(0xFF7C7F93), statusGreen = Color(0xFF40A02B), statusAmber = Color(0xFFDF8E1D), dangerRed = Color(0xFFD20F39))),
    ThemeFamily("tokyo-night", "Tokyo Night", "Night / Day · nền xanh đêm, neon dịu",
        dark = AppPalette(isDark = true, bg = Color(0xFF1A1B26), panelBg = Color(0xFF16161E), cardSurface = Color(0xFF1F2335), elevatedSurface = Color(0xFF292E42), codeSurface = Color(0xFF16161E), hairline = Color(0xFF292E42), accent = Color(0xFF7AA2F7), textPrimary = Color(0xFFC0CAF5), textSecondary = Color(0xFFA9B1D6), textMuted = Color(0xFF7882B6), statusGreen = Color(0xFF9ECE6A), statusAmber = Color(0xFFE0AF68), dangerRed = Color(0xFFF7768E)),
        light = AppPalette(isDark = false, bg = Color(0xFFE1E2E7), panelBg = Color(0xFFD0D5E3), cardSurface = Color(0xFFECEEF3), elevatedSurface = Color(0xFFC4C8DA), codeSurface = Color(0xFFD0D5E3), hairline = Color(0xFFC4C8DA), accent = Color(0xFF2E7DE9), textPrimary = Color(0xFF3760BF), textSecondary = Color(0xFF4F5E9B), textMuted = Color(0xFF6B749E), statusGreen = Color(0xFF587539), statusAmber = Color(0xFF8C6C3E), dangerRed = Color(0xFFF52A65))),
    ThemeFamily("nord", "Nord", "Polar Night / Snow Storm · xanh băng, tối giản",
        dark = AppPalette(isDark = true, bg = Color(0xFF2E3440), panelBg = Color(0xFF292E39), cardSurface = Color(0xFF3B4252), elevatedSurface = Color(0xFF434C5E), codeSurface = Color(0xFF272B34), hairline = Color(0xFF434C5E), accent = Color(0xFF88C0D0), textPrimary = Color(0xFFECEFF4), textSecondary = Color(0xFFD8DEE9), textMuted = Color(0xFF96A3BC), statusGreen = Color(0xFFA3BE8C), statusAmber = Color(0xFFEBCB8B), dangerRed = Color(0xFFBF616A)),
        light = AppPalette(isDark = false, bg = Color(0xFFECEFF4), panelBg = Color(0xFFE5E9F0), cardSurface = Color(0xFFF8F9FB), elevatedSurface = Color(0xFFD8DEE9), codeSurface = Color(0xFFE5E9F0), hairline = Color(0xFFD8DEE9), accent = Color(0xFF5E81AC), textPrimary = Color(0xFF2E3440), textSecondary = Color(0xFF3B4252), textMuted = Color(0xFF637087), statusGreen = Color(0xFF6F9A5B), statusAmber = Color(0xFFD08770), dangerRed = Color(0xFFBF616A))),
    ThemeFamily("rose-pine", "Rosé Pine", "Main / Dawn · ấm, độ bão hoà thấp",
        dark = AppPalette(isDark = true, bg = Color(0xFF191724), panelBg = Color(0xFF1F1D2E), cardSurface = Color(0xFF26233A), elevatedSurface = Color(0xFF403D52), codeSurface = Color(0xFF1F1D2E), hairline = Color(0xFF403D52), accent = Color(0xFFC4A7E7), textPrimary = Color(0xFFE0DEF4), textSecondary = Color(0xFFB4B0CC), textMuted = Color(0xFF8C87A6), statusGreen = Color(0xFF9CCFD8), statusAmber = Color(0xFFF6C177), dangerRed = Color(0xFFEB6F92)),
        light = AppPalette(isDark = false, bg = Color(0xFFFAF4ED), panelBg = Color(0xFFFFFAF3), cardSurface = Color(0xFFFFFAF3), elevatedSurface = Color(0xFFDFDAD9), codeSurface = Color(0xFFF2E9E1), hairline = Color(0xFFDFDAD9), accent = Color(0xFF907AA9), textPrimary = Color(0xFF575279), textSecondary = Color(0xFF6E6A86), textMuted = Color(0xFF797593), statusGreen = Color(0xFF56949F), statusAmber = Color(0xFFEA9D34), dangerRed = Color(0xFFB4637A))),
    ThemeFamily("gruvbox", "Gruvbox", "Dark / Light · tông đất cổ điển, dịu mắt khi làm lâu",
        dark = AppPalette(isDark = true, bg = Color(0xFF282828), panelBg = Color(0xFF1D2021), cardSurface = Color(0xFF32302F), elevatedSurface = Color(0xFF3C3836), codeSurface = Color(0xFF1D2021), hairline = Color(0xFF504945), accent = Color(0xFFFE8019), textPrimary = Color(0xFFEBDBB2), textSecondary = Color(0xFFD5C4A1), textMuted = Color(0xFFA89984), statusGreen = Color(0xFFB8BB26), statusAmber = Color(0xFFFABD2F), dangerRed = Color(0xFFFB4934)),
        light = AppPalette(isDark = false, bg = Color(0xFFFBF1C7), panelBg = Color(0xFFF2E5BC), cardSurface = Color(0xFFF9F5D7), elevatedSurface = Color(0xFFEBDBB2), codeSurface = Color(0xFFF2E5BC), hairline = Color(0xFFD5C4A1), accent = Color(0xFFAF3A03), textPrimary = Color(0xFF3C3836), textSecondary = Color(0xFF504945), textMuted = Color(0xFF7C6F64), statusGreen = Color(0xFF79740E), statusAmber = Color(0xFFB57614), dangerRed = Color(0xFF9D0006))),
    ThemeFamily("everforest", "Everforest", "Dark / Light · xanh rêu tự nhiên, hợp phòng tối",
        dark = AppPalette(isDark = true, bg = Color(0xFF2D353B), panelBg = Color(0xFF232A2E), cardSurface = Color(0xFF343F44), elevatedSurface = Color(0xFF3D484D), codeSurface = Color(0xFF232A2E), hairline = Color(0xFF475258), accent = Color(0xFFA7C080), textPrimary = Color(0xFFD3C6AA), textSecondary = Color(0xFFB8AE96), textMuted = Color(0xFF9DA9A0), statusGreen = Color(0xFFA7C080), statusAmber = Color(0xFFDBBC7F), dangerRed = Color(0xFFE67E80)),
        light = AppPalette(isDark = false, bg = Color(0xFFFDF6E3), panelBg = Color(0xFFF4F0D9), cardSurface = Color(0xFFFFFBEF), elevatedSurface = Color(0xFFEFEBD4), codeSurface = Color(0xFFF4F0D9), hairline = Color(0xFFE6E2CC), accent = Color(0xFF8DA101), textPrimary = Color(0xFF5C6A72), textSecondary = Color(0xFF708089), textMuted = Color(0xFF829181), statusGreen = Color(0xFF8DA101), statusAmber = Color(0xFFDFA000), dangerRed = Color(0xFFF85552))),
    ThemeFamily("solarized", "Solarized", "Dark / Light · tương phản được cân chỉnh khoa học",
        dark = AppPalette(isDark = true, bg = Color(0xFF002B36), panelBg = Color(0xFF00212B), cardSurface = Color(0xFF073642), elevatedSurface = Color(0xFF0A4554), codeSurface = Color(0xFF00212B), hairline = Color(0xFF0D4A58), accent = Color(0xFF268BD2), textPrimary = Color(0xFFB5C4C4), textSecondary = Color(0xFF93A1A1), textMuted = Color(0xFF738A91), statusGreen = Color(0xFF859900), statusAmber = Color(0xFFB58900), dangerRed = Color(0xFFDC322F)),
        light = AppPalette(isDark = false, bg = Color(0xFFFDF6E3), panelBg = Color(0xFFEEE8D5), cardSurface = Color(0xFFFFFBEE), elevatedSurface = Color(0xFFEEE8D5), codeSurface = Color(0xFFEEE8D5), hairline = Color(0xFFE0DAC6), accent = Color(0xFF268BD2), textPrimary = Color(0xFF475B62), textSecondary = Color(0xFF586E75), textMuted = Color(0xFF657B83), statusGreen = Color(0xFF859900), statusAmber = Color(0xFFB58900), dangerRed = Color(0xFFDC322F))),
    ThemeFamily("one-dark", "One Dark Pro", "Dark / Light · xám trung tính quen thuộc của VS Code",
        dark = AppPalette(isDark = true, bg = Color(0xFF282C34), panelBg = Color(0xFF21252B), cardSurface = Color(0xFF2C313A), elevatedSurface = Color(0xFF333842), codeSurface = Color(0xFF21252B), hairline = Color(0xFF3E4451), accent = Color(0xFF61AFEF), textPrimary = Color(0xFFD7DAE0), textSecondary = Color(0xFFABB2BF), textMuted = Color(0xFF848B98), statusGreen = Color(0xFF98C379), statusAmber = Color(0xFFE5C07B), dangerRed = Color(0xFFE06C75)),
        light = AppPalette(isDark = false, bg = Color(0xFFFAFAFA), panelBg = Color(0xFFF0F0F0), cardSurface = Color(0xFFFFFFFF), elevatedSurface = Color(0xFFE5E5E6), codeSurface = Color(0xFFF0F0F0), hairline = Color(0xFFDBDBDC), accent = Color(0xFF4078F2), textPrimary = Color(0xFF383A42), textSecondary = Color(0xFF4F525E), textMuted = Color(0xFF696C77), statusGreen = Color(0xFF50A14F), statusAmber = Color(0xFFC18401), dangerRed = Color(0xFFE45649))),
    ThemeFamily("github", "GitHub", "Dark Dimmed / Light · xám than mềm như web GitHub",
        dark = AppPalette(isDark = true, bg = Color(0xFF22272E), panelBg = Color(0xFF1C2128), cardSurface = Color(0xFF2D333B), elevatedSurface = Color(0xFF373E47), codeSurface = Color(0xFF1C2128), hairline = Color(0xFF444C56), accent = Color(0xFF539BF5), textPrimary = Color(0xFFCDD9E5), textSecondary = Color(0xFFADBAC7), textMuted = Color(0xFF8B98A5), statusGreen = Color(0xFF57AB5A), statusAmber = Color(0xFFC69026), dangerRed = Color(0xFFE5534B)),
        light = AppPalette(isDark = false, bg = Color(0xFFFFFFFF), panelBg = Color(0xFFF6F8FA), cardSurface = Color(0xFFFFFFFF), elevatedSurface = Color(0xFFEAEEF2), codeSurface = Color(0xFFF6F8FA), hairline = Color(0xFFD0D7DE), accent = Color(0xFF0969DA), textPrimary = Color(0xFF1F2328), textSecondary = Color(0xFF424A53), textMuted = Color(0xFF57606A), statusGreen = Color(0xFF1A7F37), statusAmber = Color(0xFF9A6700), dangerRed = Color(0xFFCF222E))),
    ThemeFamily("dracula", "Dracula", "Dracula / Alucard · tím đêm, chữ rõ nét",
        dark = AppPalette(isDark = true, bg = Color(0xFF282A36), panelBg = Color(0xFF21222C), cardSurface = Color(0xFF2F3240), elevatedSurface = Color(0xFF44475A), codeSurface = Color(0xFF21222C), hairline = Color(0xFF44475A), accent = Color(0xFFBD93F9), textPrimary = Color(0xFFF8F8F2), textSecondary = Color(0xFFD6D6D0), textMuted = Color(0xFF8896C7), statusGreen = Color(0xFF50FA7B), statusAmber = Color(0xFFFFB86C), dangerRed = Color(0xFFFF5555)),
        light = AppPalette(isDark = false, bg = Color(0xFFFFFBEB), panelBg = Color(0xFFF5F0D8), cardSurface = Color(0xFFFFFFFF), elevatedSurface = Color(0xFFDEDCCF), codeSurface = Color(0xFFF5F0D8), hairline = Color(0xFFCFCFDE), accent = Color(0xFF644AC9), textPrimary = Color(0xFF1F1F1F), textSecondary = Color(0xFF3C3C3C), textMuted = Color(0xFF635D97), statusGreen = Color(0xFF14710A), statusAmber = Color(0xFFA34D14), dangerRed = Color(0xFFCB3A2A)))
)

fun themeFamilyFor(id: String): ThemeFamily? = ThemeFamilies.firstOrNull { it.id == id }

/** Palette for the chosen family ("turbo" = original Obsidian/Daylight); accentId "theme" keeps the family's own accent. */
fun resolvePalette(paletteId: String, isDark: Boolean, accentId: String): AppPalette {
    val family = themeFamilyFor(paletteId)
        ?: return buildPalette(isDark = isDark, accent = if (accentId == "theme") Color(0xFF3B82F6) else accentColorFor(accentId))
    val base = if (isDark) family.dark else family.light
    return if (accentId == "theme") base else base.copy(accent = accentColorFor(accentId))
}

object AppThemeState {
    private const val PREFS_NAME = "turbo_android_prefs"
    private const val KEY_THEME_MODE = "theme_mode"
    private const val KEY_ACCENT_ID = "accent_id"
    private const val KEY_FONT_SCALE = "font_scale_percent"
    private const val KEY_COMPACT_DENSITY = "compact_density"
    private const val KEY_PALETTE_ID = "palette_id"

    var settings by mutableStateOf(AppThemeSettings())
    var palette by mutableStateOf(buildPalette(isDark = true, accent = Color(0xFFF59E0B)))

    fun load(context: Context): AppThemeSettings {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val mode = prefs.getString(KEY_THEME_MODE, "dark")?.takeIf {
            it in setOf("dark", "light", "system")
        } ?: "dark"
        val accentId = prefs.getString(KEY_ACCENT_ID, "amber")?.takeIf { id ->
            AccentSwatches.any { it.id == id }
        } ?: "amber"
        val fontScale = prefs.getInt(KEY_FONT_SCALE, 100).coerceIn(90, 130)
        val compact = prefs.getBoolean(KEY_COMPACT_DENSITY, false)
        val paletteId = prefs.getString(KEY_PALETTE_ID, "turbo")?.takeIf { it == "turbo" || themeFamilyFor(it) != null } ?: "turbo"
        val loaded = AppThemeSettings(
            themeMode = mode,
            accentId = accentId,
            fontScalePercent = fontScale,
            compactDensity = compact,
            paletteId = paletteId,
        )
        settings = loaded
        palette = resolvePalette(paletteId, isDark = mode != "light", accentId = accentId)
        return loaded
    }

    fun save(context: Context, updated: AppThemeSettings) {
        val clean = updated.copy(
            themeMode = if (updated.themeMode in setOf("dark", "light", "system")) updated.themeMode else "dark",
            accentId = if (AccentSwatches.any { it.id == updated.accentId }) updated.accentId else "amber",
            fontScalePercent = updated.fontScalePercent.coerceIn(90, 130),
            paletteId = if (updated.paletteId == "turbo" || themeFamilyFor(updated.paletteId) != null) updated.paletteId else "turbo",
        )
        settings = clean
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(KEY_THEME_MODE, clean.themeMode)
            .putString(KEY_ACCENT_ID, clean.accentId)
            .putInt(KEY_FONT_SCALE, clean.fontScalePercent)
            .putBoolean(KEY_COMPACT_DENSITY, clean.compactDensity)
            .putString(KEY_PALETTE_ID, clean.paletteId)
            .apply()
    }
}

@Composable
fun AppTheme(
    settings: AppThemeSettings = AppThemeState.settings,
    onPaletteApplied: ((AppPalette) -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val systemDark = isSystemInDarkTheme()
    val effectiveDark = when (settings.themeMode) {
        "light" -> false
        "system" -> systemDark
        else -> true
    }
    val currentPalette = resolvePalette(settings.paletteId, isDark = effectiveDark, accentId = settings.accentId)

    // Cập nhật ngay trong quá trình composition để mọi token màu đọc từ AppThemeState.palette đều đồng bộ
    AppThemeState.palette = currentPalette
    SideEffect {
        onPaletteApplied?.invoke(currentPalette)
    }

    val colorScheme = if (effectiveDark) {
        darkColorScheme(
            primary = currentPalette.accent,
            onPrimary = Color(0xFF0B0C0E),
            primaryContainer = currentPalette.elevatedSurface,
            onPrimaryContainer = currentPalette.textPrimary,
            secondary = CobaltAccent,
            onSecondary = Color(0xFF0B0C0E),
            secondaryContainer = currentPalette.elevatedSurface,
            onSecondaryContainer = currentPalette.textPrimary,
            tertiary = currentPalette.statusGreen,
            onTertiary = Color(0xFF0B0C0E),
            background = currentPalette.bg,
            onBackground = currentPalette.textPrimary,
            surface = currentPalette.cardSurface,
            onSurface = currentPalette.textPrimary,
            surfaceVariant = currentPalette.elevatedSurface,
            onSurfaceVariant = currentPalette.textSecondary,
            outline = currentPalette.hairline,
            outlineVariant = currentPalette.hairline,
            error = currentPalette.dangerRed,
            onError = Color(0xFF0B0C0E),
        )
    } else {
        lightColorScheme(
            primary = currentPalette.accent,
            onPrimary = Color(0xFF0B0C0E),
            primaryContainer = currentPalette.elevatedSurface,
            onPrimaryContainer = currentPalette.textPrimary,
            secondary = CobaltAccent,
            onSecondary = Color.White,
            secondaryContainer = currentPalette.elevatedSurface,
            onSecondaryContainer = currentPalette.textPrimary,
            tertiary = currentPalette.statusGreen,
            onTertiary = Color.White,
            background = currentPalette.bg,
            onBackground = currentPalette.textPrimary,
            surface = currentPalette.cardSurface,
            onSurface = currentPalette.textPrimary,
            surfaceVariant = currentPalette.elevatedSurface,
            onSurfaceVariant = currentPalette.textSecondary,
            outline = currentPalette.hairline,
            outlineVariant = currentPalette.hairline,
            error = currentPalette.dangerRed,
            onError = Color.White,
        )
    }

    val baseTypography = Typography()
    val precisionTypography = Typography(
        displayLarge = baseTypography.displayLarge.copy(fontFeatureSettings = "tnum"),
        displayMedium = baseTypography.displayMedium.copy(fontFeatureSettings = "tnum"),
        displaySmall = baseTypography.displaySmall.copy(fontFeatureSettings = "tnum"),
        headlineLarge = baseTypography.headlineLarge.copy(fontFeatureSettings = "tnum"),
        headlineMedium = baseTypography.headlineMedium.copy(fontFeatureSettings = "tnum"),
        headlineSmall = baseTypography.headlineSmall.copy(fontFeatureSettings = "tnum"),
        titleLarge = baseTypography.titleLarge.copy(fontFeatureSettings = "tnum"),
        titleMedium = baseTypography.titleMedium.copy(fontFeatureSettings = "tnum"),
        titleSmall = baseTypography.titleSmall.copy(fontFeatureSettings = "tnum"),
        bodyLarge = baseTypography.bodyLarge.copy(fontFeatureSettings = "tnum"),
        bodyMedium = baseTypography.bodyMedium.copy(fontFeatureSettings = "tnum"),
        bodySmall = baseTypography.bodySmall.copy(fontFeatureSettings = "tnum"),
        labelLarge = baseTypography.labelLarge.copy(fontFeatureSettings = "tnum"),
        labelMedium = baseTypography.labelMedium.copy(fontFeatureSettings = "tnum"),
        labelSmall = baseTypography.labelSmall.copy(fontFeatureSettings = "tnum"),
    )

    val baseDensity = LocalDensity.current
    val densityMultiplier = if (settings.compactDensity) 0.90f else 1.0f
    val fontScaleMultiplier = (settings.fontScalePercent.coerceIn(90, 130) / 100f)
    val customDensity = Density(
        density = baseDensity.density * densityMultiplier,
        fontScale = baseDensity.fontScale * fontScaleMultiplier,
    )

    CompositionLocalProvider(LocalDensity provides customDensity) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = precisionTypography,
            content = content,
        )
    }
}

// ───────────────────────────── Thanh Điều Hướng Trái (Left Rail) ─────────────────────────────

data class NavDestination(
    val id: String,
    val label: String,
    val icon: String,
)

val AppPrimaryDestinations = listOf(
    NavDestination("chat", "Chat", Ic.CHAT),
    NavDestination("files", "Tệp", Ic.FOLDER),
    NavDestination("git", "Git", Ic.GIT_BRANCH),
    NavDestination("terminal", "Terminal", Ic.TERMINAL),
    NavDestination("usage", "Thống kê", Ic.CHART),
    NavDestination("preview", "Xem trước", Ic.EYE),
)

val AppSettingsDestination = NavDestination("settings", "Cài đặt", Ic.SETTINGS)

val AppDestinations = AppPrimaryDestinations + AppSettingsDestination

private val SettingsScreenIds = setOf(
    "settings",
    "agents",
    "mcp",
    "skills",
    "plugins",
    "github",
    "schedules",
)

@Composable
fun AppNavigationRail(
    currentScreen: String,
    healthOk: Boolean,
    runningCount: Int,
    onNavigate: (String) -> Unit,
    onOpenCommandPalette: (() -> Unit)? = null,
    onLongPressActiveItem: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val compact = AppThemeState.settings.compactDensity
    val railWidth = if (compact) 78.dp else 86.dp

    Column(
        modifier = modifier
            .width(railWidth)
            .fillMaxHeight()
            .background(PanelBg)
            .padding(vertical = 10.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Logo / Brand Mark + Command Palette Quick Trigger
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(CardSurface)
                    .border(1.dp, ClaudeAmber.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                    .tactilePress { onNavigate("chat") },
                contentAlignment = Alignment.Center,
            ) {
                LineIcon(Ic.TERMINAL, ClaudeAmber, size = 18.dp, stroke = 2.dp)
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(3.dp)
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(if (healthOk) StatusGreen else DangerRed),
                )
            }
            if (onOpenCommandPalette != null) {
                Spacer(Modifier.width(4.dp))
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(CardSurface)
                        .border(1.dp, Hairline, RoundedCornerShape(6.dp))
                        .tactilePress(onClick = onOpenCommandPalette),
                    contentAlignment = Alignment.Center,
                ) {
                    LineIcon(Ic.SEARCH, TextSecondary, size = 14.dp, stroke = 1.9.dp)
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        HDivider()
        Spacer(Modifier.height(8.dp))

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 6.dp),
        ) {
            AppPrimaryDestinations.forEach { dest ->
                val selected = currentScreen == dest.id
                RailNavItem(
                    dest = dest,
                    selected = selected,
                    compact = compact,
                    showRunningBadge = dest.id == "chat" && runningCount > 0,
                    onClick = { onNavigate(dest.id) },
                    onLongClick = {
                        if (selected) {
                            onLongPressActiveItem?.invoke()
                        }
                    },
                )
            }
        }

        Spacer(Modifier.height(6.dp))
        HDivider()
        Spacer(Modifier.height(6.dp))

        val settingsSelected = currentScreen in SettingsScreenIds
        RailNavItem(
            dest = AppSettingsDestination,
            selected = settingsSelected,
            compact = compact,
            showRunningBadge = false,
            onClick = { onNavigate(AppSettingsDestination.id) },
            onLongClick = {
                if (settingsSelected) {
                    onLongPressActiveItem?.invoke()
                }
            },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RailNavItem(
    dest: NavDestination,
    selected: Boolean,
    compact: Boolean,
    showRunningBadge: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
) {
    val tint = if (selected) ClaudeAmber else TextSecondary
    val bg = if (selected) ElevatedSurface else Color.Transparent
    val border = if (selected) ClaudeAmber.copy(alpha = 0.55f) else Color.Transparent

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = if (compact) 46.dp else 52.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(8.dp))
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .padding(vertical = if (compact) 6.dp else 7.dp, horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box {
            LineIcon(
                d = dest.icon,
                color = tint,
                size = 19.dp,
                stroke = if (selected) 2.25.dp else 1.85.dp,
            )
            if (showRunningBadge) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(StatusGreen),
                )
            }
        }
        Spacer(Modifier.height(3.dp))
        Text(
            text = dest.label,
            color = if (selected) TextPrimary else TextSecondary,
            fontSize = if (compact) 10.5.sp else 11.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
        if (selected) {
            Spacer(Modifier.height(3.dp))
            Box(
                modifier = Modifier
                    .width(18.dp)
                    .height(2.5.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(ClaudeAmber),
            )
        }
    }
}

@Composable
fun AppCompactNavigationBar(
    currentScreen: String,
    runningCount: Int,
    onNavigate: (String) -> Unit,
    onOpenCommandPalette: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(PanelBg)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onOpenCommandPalette != null) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(CardSurface)
                    .border(1.dp, Hairline, RoundedCornerShape(6.dp))
                    .tactilePress(onClick = onOpenCommandPalette)
                    .padding(horizontal = 9.dp, vertical = 7.dp),
                contentAlignment = Alignment.Center,
            ) {
                LineIcon(Ic.SEARCH, TextSecondary, size = 15.dp, stroke = 1.9.dp)
            }
        }
        AppDestinations.forEach { dest ->
            val selected = if (dest.id == "settings") {
                currentScreen in SettingsScreenIds
            } else {
                currentScreen == dest.id
            }
            val tint = if (selected) ClaudeAmber else TextSecondary
            val bg = if (selected) ElevatedSurface else Color.Transparent
            val border = if (selected) ClaudeAmber.copy(alpha = 0.45f) else Color.Transparent

            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(bg)
                    .border(1.dp, border, RoundedCornerShape(6.dp))
                    .tactilePress { onNavigate(dest.id) }
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LineIcon(
                    d = dest.icon,
                    color = tint,
                    size = 16.dp,
                    stroke = if (selected) 2.1.dp else 1.75.dp,
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = dest.label,
                    color = if (selected) TextPrimary else TextSecondary,
                    fontSize = 12.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false,
                )
                if (dest.id == "chat" && runningCount > 0) {
                    Spacer(Modifier.width(5.dp))
                    StatusDot(StatusGreen, size = 6.dp)
                }
            }
        }
    }
}
