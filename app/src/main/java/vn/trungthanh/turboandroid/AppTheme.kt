package vn.trungthanh.turboandroid

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
    AccentSwatch("amber", "Đồng Claude", Color(0xFFE57C48)),
    AccentSwatch("emerald", "Lục bảo Codex", Color(0xFF34D399)),
    AccentSwatch("blue", "Lam Gemini", Color(0xFF60A5FA)),
    AccentSwatch("violet", "Tím khói", Color(0xFFA78BFA)),
    AccentSwatch("rose", "Hồng ngọc", Color(0xFFF43F5E)),
    AccentSwatch("cyan", "Xanh ngọc", Color(0xFF06B6D4)),
)

fun accentColorFor(accentId: String): Color {
    return AccentSwatches.firstOrNull { it.id == accentId }?.color ?: Color(0xFFE57C48)
}

data class AppThemeSettings(
    val themeMode: String = "dark", // "dark" | "light" | "system"
    val accentId: String = "amber",
    val fontScalePercent: Int = 100, // 90..130
    val compactDensity: Boolean = false,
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
            panelBg = Color(0xFF111317),
            cardSurface = Color(0xFF16191E),
            elevatedSurface = Color(0xFF1D2128),
            codeSurface = Color(0xFF0D0F12),
            hairline = Color(0xFF252932),
            accent = accent,
            textPrimary = Color(0xFFF3F4F6),
            textSecondary = Color(0xFFC2C7D0),
            textMuted = Color(0xFF848B98),
            statusGreen = Color(0xFF2FD159),
            statusAmber = Color(0xFFFFB020),
            dangerRed = Color(0xFFFF3B30),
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
            textMuted = Color(0xFF687082),
            statusGreen = Color(0xFF15993B),
            statusAmber = Color(0xFFD97706),
            dangerRed = Color(0xFFDC2626),
        )
    }
}

object AppThemeState {
    private const val PREFS_NAME = "turbo_android_prefs"
    private const val KEY_THEME_MODE = "theme_mode"
    private const val KEY_ACCENT_ID = "accent_id"
    private const val KEY_FONT_SCALE = "font_scale_percent"
    private const val KEY_COMPACT_DENSITY = "compact_density"

    var settings by mutableStateOf(AppThemeSettings())
    var palette by mutableStateOf(buildPalette(isDark = true, accent = Color(0xFFE57C48)))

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
        val loaded = AppThemeSettings(
            themeMode = mode,
            accentId = accentId,
            fontScalePercent = fontScale,
            compactDensity = compact,
        )
        settings = loaded
        palette = buildPalette(
            isDark = mode != "light",
            accent = accentColorFor(accentId),
        )
        return loaded
    }

    fun save(context: Context, updated: AppThemeSettings) {
        val clean = updated.copy(
            themeMode = if (updated.themeMode in setOf("dark", "light", "system")) updated.themeMode else "dark",
            accentId = if (AccentSwatches.any { it.id == updated.accentId }) updated.accentId else "amber",
            fontScalePercent = updated.fontScalePercent.coerceIn(90, 130),
        )
        settings = clean
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(KEY_THEME_MODE, clean.themeMode)
            .putString(KEY_ACCENT_ID, clean.accentId)
            .putInt(KEY_FONT_SCALE, clean.fontScalePercent)
            .putBoolean(KEY_COMPACT_DENSITY, clean.compactDensity)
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
    val accent = accentColorFor(settings.accentId)
    val currentPalette = buildPalette(isDark = effectiveDark, accent = accent)

    // Cập nhật ngay trong quá trình composition để mọi token màu đọc từ AppThemeState.palette đều đồng bộ
    AppThemeState.palette = currentPalette
    SideEffect {
        onPaletteApplied?.invoke(currentPalette)
    }

    val colorScheme = if (effectiveDark) {
        darkColorScheme(
            primary = currentPalette.accent,
            background = currentPalette.bg,
            surface = currentPalette.cardSurface,
            onPrimary = Color(0xFF0B0C0E),
            onBackground = currentPalette.textPrimary,
            onSurface = currentPalette.textPrimary,
        )
    } else {
        lightColorScheme(
            primary = currentPalette.accent,
            background = currentPalette.bg,
            surface = currentPalette.cardSurface,
            onPrimary = Color(0xFF0B0C0E),
            onBackground = currentPalette.textPrimary,
            onSurface = currentPalette.textPrimary,
        )
    }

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
    NavDestination("usage", "Mức dùng", Ic.CHART),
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
)

@Composable
fun AppNavigationRail(
    currentScreen: String,
    healthOk: Boolean,
    runningCount: Int,
    onNavigate: (String) -> Unit,
    onOpenCommandPalette: (() -> Unit)? = null,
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
                    .size(38.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(ClaudeAmber.copy(alpha = 0.16f))
                    .border(1.dp, ClaudeAmber.copy(alpha = 0.4f), RoundedCornerShape(11.dp))
                    .clickable { onNavigate("chat") },
                contentAlignment = Alignment.Center,
            ) {
                LineIcon(Ic.TERMINAL, ClaudeAmber, size = 19.dp, stroke = 2.dp)
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(3.dp)
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(if (healthOk) StatusGreen else DangerRed),
                )
            }
            if (onOpenCommandPalette != null) {
                Spacer(Modifier.width(4.dp))
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(CardSurface)
                        .border(1.dp, Hairline, RoundedCornerShape(9.dp))
                        .clickable(onClick = onOpenCommandPalette),
                    contentAlignment = Alignment.Center,
                ) {
                    LineIcon(Ic.SEARCH, TextSecondary, size = 15.dp, stroke = 1.9.dp)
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
        )
    }
}

@Composable
private fun RailNavItem(
    dest: NavDestination,
    selected: Boolean,
    compact: Boolean,
    showRunningBadge: Boolean,
    onClick: () -> Unit,
) {
    val tint = if (selected) ClaudeAmber else TextSecondary
    val bg = if (selected) ClaudeAmber.copy(alpha = 0.15f) else Color.Transparent
    val border = if (selected) ClaudeAmber.copy(alpha = 0.42f) else Color.Transparent

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(11.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(11.dp))
            .clickable(onClick = onClick)
            .padding(vertical = if (compact) 6.dp else 8.dp, horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box {
            LineIcon(
                d = dest.icon,
                color = tint,
                size = 19.dp,
                stroke = if (selected) 2.1.dp else 1.75.dp,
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
            color = if (selected) TextPrimary else TextMuted,
            fontSize = if (compact) 10.sp else 10.5.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Clip,
        )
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
                    .clip(RoundedCornerShape(10.dp))
                    .background(CardSurface)
                    .border(1.dp, Hairline, RoundedCornerShape(10.dp))
                    .clickable(onClick = onOpenCommandPalette)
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
            val bg = if (selected) ClaudeAmber.copy(alpha = 0.15f) else Color.Transparent
            val border = if (selected) ClaudeAmber.copy(alpha = 0.42f) else Color.Transparent

            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(bg)
                    .border(1.dp, border, RoundedCornerShape(10.dp))
                    .clickable { onNavigate(dest.id) }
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
