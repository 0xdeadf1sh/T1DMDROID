package com.polyphemus.core.design

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

/** Semantic roles; chrome maps via toColorScheme, bands via LocalPolyphemusSemantics. */
data class AppPalette(
    val id: String,
    val displayName: String,
    val dark: Boolean,
    val background: Color,
    val surface: Color,
    val surfaceVariant: Color,
    val primary: Color,
    val onPrimary: Color,
    val secondary: Color,
    val onSecondary: Color,
    val ink: Color,
    val inkMuted: Color,
    val grid: Color,
    // Glucose bands, low→high.
    val urgentLow: Color,
    val low: Color,
    val inRange: Color,
    val high: Color,
    val urgentHigh: Color,
    // Curve-overlay inks: apart from each other, the bands, and primary (the exercise ink).
    val carb: Color,
    val insulin: Color,
) {
    /** Bands map where they read best: [urgentLow] onto `error`, [inRange] onto `tertiary`. */
    fun toColorScheme(): ColorScheme {
        val base = if (dark) darkColorScheme() else lightColorScheme()
        return base.copy(
            primary = primary,
            onPrimary = onPrimary,
            secondary = secondary,
            onSecondary = onSecondary,
            tertiary = inRange,
            onTertiary = if (dark) background else Color.White,
            background = background,
            onBackground = ink,
            surface = surface,
            onSurface = ink,
            surfaceVariant = surfaceVariant,
            onSurfaceVariant = inkMuted,
            surfaceContainer = surface,
            surfaceContainerHigh = surfaceVariant,
            surfaceContainerLow = background,
            error = urgentLow,
            onError = if (dark) Color.Black else Color.White,
            outline = grid,
            outlineVariant = grid,
        )
    }
}

/** The stable ids the selection persists as. */
object ThemeIds {
    const val POLYPHEMUS = "polyphemus"
    const val TRON = "tron"
    const val UMBRELLA = "umbrella"
    const val HELLO_KITTY = "hello_kitty"
    const val EINK = "eink"
    const val MATRIX = "matrix"
}

/** Dark only; orange leads, cyan accents, so it reads apart from Tron's cyan-led chrome. */
val PolyphemusPalette = AppPalette(
    id = ThemeIds.POLYPHEMUS,
    displayName = "Polyphemus",
    dark = true,
    background = Color(0xFF0F0E0E),
    surface = Color(0xFF1A1818),
    surfaceVariant = Color(0xFF252222),
    primary = Color(0xFFFF9E00),
    onPrimary = Color(0xFF1A1000),
    secondary = Color(0xFF00E0FF),
    onSecondary = Color(0xFF001418),
    ink = Color(0xFFE6F7FF),
    // Slate #4A4E69 lightened to ~6:1; at its own ~2.3:1 it is too faint for text.
    inkMuted = Color(0xFF8E92AD),
    grid = Color(0xFF6E4D18),
    urgentLow = Color(0xFFFF3860),
    // Yellow and magenta, not amber and orange: a button must never read as a band.
    low = Color(0xFFFFE600),
    inRange = Color(0xFF39FF88),
    high = Color(0xFFE040FB),
    urgentHigh = Color(0xFFFF2BD6),
    carb = Color(0xFF4DDBFF),
    insulin = Color(0xFF704DFF),
)

val TronPalette = AppPalette(
    id = ThemeIds.TRON,
    displayName = "Tron Legacy",
    dark = true,
    background = Color(0xFF060A12),
    surface = Color(0xFF0E1626),
    surfaceVariant = Color(0xFF152134),
    primary = Color(0xFF00E5FF),
    onPrimary = Color(0xFF04121A),
    secondary = Color(0xFFFFB300),
    onSecondary = Color(0xFF1A1200),
    ink = Color(0xFFDCEAF5),
    inkMuted = Color(0xFF8FA9BE),
    grid = Color(0xFF155A62),
    urgentLow = Color(0xFFFF2D55),
    low = Color(0xFFFFC142),
    inRange = Color(0xFF00E5A8),
    high = Color(0xFFFF9E2C),
    urgentHigh = Color(0xFFFF3B30),
    carb = Color(0xFFFF19D1),
    insulin = Color(0xFF195EFF),
)

val UmbrellaPalette = AppPalette(
    id = ThemeIds.UMBRELLA,
    displayName = "Umbrella Corp",
    dark = true,
    background = Color(0xFF080405),
    surface = Color(0xFF17090C),
    surfaceVariant = Color(0xFF230F13),
    primary = Color(0xFFE4002B),
    onPrimary = Color(0xFF150000),
    secondary = Color(0xFFB7C0C7),
    onSecondary = Color(0xFF10171B),
    ink = Color(0xFFEADFE0),
    inkMuted = Color(0xFFA98F92),
    grid = Color(0xFF972137),
    urgentLow = Color(0xFFFF375F),
    low = Color(0xFFFF8A50),
    inRange = Color(0xFF7ED957),
    high = Color(0xFFFFAA33),
    urgentHigh = Color(0xFFD50000),
    carb = Color(0xFF16C5D9),
    insulin = Color(0xFFE819FF),
)

val HelloKittyPalette = AppPalette(
    id = ThemeIds.HELLO_KITTY,
    displayName = "Hello Kitty",
    dark = false,
    background = Color(0xFFFFF2F8),
    surface = Color(0xFFFFFFFF),
    surfaceVariant = Color(0xFFFFE1EE),
    primary = Color(0xFFFF4FA3),
    onPrimary = Color(0xFFFFFFFF),
    secondary = Color(0xFF7EC8E3),
    onSecondary = Color(0xFF06222B),
    ink = Color(0xFF4A2C3A),
    inkMuted = Color(0xFF9C7080),
    grid = Color(0xFFE27BAC),
    urgentLow = Color(0xFFE5397D),
    low = Color(0xFFFF8FB3),
    inRange = Color(0xFF57B85F),
    high = Color(0xFFFFA05C),
    urgentHigh = Color(0xFFFF2D6E),
    carb = Color(0xFF8C660E),
    insulin = Color(0xFF1414CC),
)

/** Grayscale: bands separate by lightness only; low=high, urgentLow=urgentHigh by design. */
val EInkPalette = AppPalette(
    id = ThemeIds.EINK,
    displayName = "E-Ink",
    dark = true,
    background = Color(0xFF0B0B0A),
    surface = Color(0xFF141412),
    surfaceVariant = Color(0xFF1E1E1B),
    primary = Color(0xFFF2EDE3),
    onPrimary = Color(0xFF0B0B0A),
    secondary = Color(0xFFC9C2B6),
    onSecondary = Color(0xFF0B0B0A),
    ink = Color(0xFFF2EDE3),
    inkMuted = Color(0xFFA8A29A),
    grid = Color(0xFF525252),
    urgentLow = Color(0xFFF2EDE3),
    low = Color(0xFFC9C2B6),
    inRange = Color(0xFF8A867E),
    high = Color(0xFFC9C2B6),
    urgentHigh = Color(0xFFF2EDE3),
    carb = Color(0xFFE3DDD2),
    insulin = Color(0xFF77736B),
)

/** Pure black; every role but the grid clears AA on surfaceVariant. */
val MatrixPalette = AppPalette(
    id = ThemeIds.MATRIX,
    displayName = "Matrix",
    dark = true,
    background = Color(0xFF000000),
    surface = Color(0xFF04120A),
    surfaceVariant = Color(0xFF0A2412),
    primary = Color(0xFF00FF41),
    onPrimary = Color(0xFF000000),
    secondary = Color(0xFFE6FFEA),
    onSecondary = Color(0xFF000000),
    ink = Color(0xFFC8FFD4),
    inkMuted = Color(0xFF66CC80),
    grid = Color(0xFF145A26),
    urgentLow = Color(0xFFFF4D6A),
    low = Color(0xFFFFD000),
    inRange = Color(0xFF00FF41),
    high = Color(0xFFFF9100),
    urgentHigh = Color(0xFFFF5040),
    carb = Color(0xFF16C5D9),
    insulin = Color(0xFFFF19FF),
)

/** In selector order, Polyphemus first as the default. */
val BundledPalettes: List<AppPalette> = listOf(
    PolyphemusPalette, TronPalette, UmbrellaPalette, HelloKittyPalette, EInkPalette, MatrixPalette,
)

fun paletteForId(id: String?): AppPalette = BundledPalettes.firstOrNull { it.id == id } ?: PolyphemusPalette

fun isKnownThemeId(id: String?): Boolean = BundledPalettes.any { it.id == id }

/** Retired theme ids survive in kv rows/exports/aliases; caller can notice and rewrite it. */
fun normalizeThemeId(id: String?): String = if (isKnownThemeId(id)) id!! else ThemeIds.POLYPHEMUS

fun resolvePalette(themeId: String?): AppPalette = paletteForId(themeId)
