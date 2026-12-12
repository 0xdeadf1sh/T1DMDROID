package com.polyphemus.core.design

import android.graphics.Typeface
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em

/** OFL faces from `res/font/`; their licences ship in `res/raw/ofl_*`. */
enum class PolyphemusFontId(val storageKey: String, val displayName: String) {
    POLYPHEMUS("polyphemus", "Polyphemus"),
    SYSTEM("system", "System default"),
    IBM_PLEX_MONO("ibm_plex_mono", "IBM Plex Mono"),
    SHARE_TECH_MONO("share_tech_mono", "Share Tech Mono"),
    SPLINE_SANS_MONO("spline_sans_mono", "Spline Sans Mono"),
    CRIMSON_TEXT("crimson_text", "Crimson Text");

    companion object {
        fun forKey(key: String?): PolyphemusFontId = entries.firstOrNull { it.storageKey == key } ?: SYSTEM
    }
}

/** Face names are proper nouns; only the system entry is a word. */
@Composable
fun PolyphemusFontId.label(): String =
    if (this == PolyphemusFontId.SYSTEM) stringResource(R.string.design_font_system) else displayName

@OptIn(ExperimentalTextApi::class)
private fun variableFont(res: Int, weight: FontWeight, vararg extra: FontVariation.Setting) =
    Font(res, weight, variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight), *extra))

/** The display face; the runner's HUD wears it under every theme. */
val OrbitronFamily: FontFamily by lazy {
    FontFamily(
        variableFont(R.font.orbitron, FontWeight.Medium),
        variableFont(R.font.orbitron, FontWeight.Bold),
    )
}

private val SplineSansMonoFamily: FontFamily by lazy { FontFamily(Font(R.font.spline_sans_mono)) }

private val ShareTechMonoFamily: FontFamily by lazy { FontFamily(Font(R.font.share_tech_mono)) }

private val IbmPlexMonoFamily: FontFamily by lazy { FontFamily(Font(R.font.ibm_plex_mono)) }

private val CrimsonTextFamily: FontFamily by lazy {
    FontFamily(
        Font(R.font.crimson_text, FontWeight.Normal),
        Font(R.font.crimson_text_bold, FontWeight.Bold),
    )
}

/** [text] for prose and canvas labels; [mono] where digits must align. */
data class PolyphemusFonts(val text: FontFamily, val mono: FontFamily)

val LocalPolyphemusFonts = staticCompositionLocalOf { fontsFor(PolyphemusFontId.POLYPHEMUS) }

fun fontsFor(id: PolyphemusFontId): PolyphemusFonts = when (id) {
    PolyphemusFontId.POLYPHEMUS -> PolyphemusFonts(ShareTechMonoFamily, ShareTechMonoFamily)
    PolyphemusFontId.SYSTEM -> PolyphemusFonts(FontFamily.Default, FontFamily.Monospace)
    PolyphemusFontId.IBM_PLEX_MONO -> PolyphemusFonts(IbmPlexMonoFamily, IbmPlexMonoFamily)
    PolyphemusFontId.SHARE_TECH_MONO -> PolyphemusFonts(ShareTechMonoFamily, ShareTechMonoFamily)
    PolyphemusFontId.SPLINE_SANS_MONO -> PolyphemusFonts(SplineSansMonoFamily, SplineSansMonoFamily)
    PolyphemusFontId.CRIMSON_TEXT -> PolyphemusFonts(CrimsonTextFamily, FontFamily.Monospace)
}

fun typographyFor(id: PolyphemusFontId): Typography =
    if (id == PolyphemusFontId.POLYPHEMUS) polyphemusTypography() else typographyWith(fontsFor(id).text)

/** Orbitron headings; Share Tech Mono elsewhere, untracked: a mono face is wide already. */
private fun polyphemusTypography(): Typography {
    val base = Typography()
    fun display(s: TextStyle) = s.copy(fontFamily = OrbitronFamily, fontWeight = FontWeight.Medium, letterSpacing = 0.04.em)
    fun text(s: TextStyle) = s.copy(fontFamily = ShareTechMonoFamily, letterSpacing = 0.em)
    return base.copy(
        displayLarge = display(base.displayLarge), displayMedium = display(base.displayMedium), displaySmall = display(base.displaySmall),
        headlineLarge = display(base.headlineLarge), headlineMedium = display(base.headlineMedium), headlineSmall = display(base.headlineSmall),
        titleLarge = text(base.titleLarge), titleMedium = text(base.titleMedium), titleSmall = text(base.titleSmall),
        bodyLarge = text(base.bodyLarge), bodyMedium = text(base.bodyMedium), bodySmall = text(base.bodySmall),
        labelLarge = text(base.labelLarge), labelMedium = text(base.labelMedium), labelSmall = text(base.labelSmall),
    )
}

/** The theme's [PolyphemusFonts.text] as a platform [Typeface], for `android.graphics.Paint`. */
@Composable
fun rememberThemeTypeface(): Typeface {
    val family = LocalPolyphemusFonts.current.text
    val resolver = LocalFontFamilyResolver.current
    return remember(family, resolver) { resolver.resolve(family).value as? Typeface ?: Typeface.DEFAULT }
}

fun typographyWith(family: FontFamily): Typography {
    val base = Typography()
    fun apply(s: TextStyle) = s.copy(fontFamily = family)
    return base.copy(
        displayLarge = apply(base.displayLarge), displayMedium = apply(base.displayMedium), displaySmall = apply(base.displaySmall),
        headlineLarge = apply(base.headlineLarge), headlineMedium = apply(base.headlineMedium), headlineSmall = apply(base.headlineSmall),
        titleLarge = apply(base.titleLarge), titleMedium = apply(base.titleMedium), titleSmall = apply(base.titleSmall),
        bodyLarge = apply(base.bodyLarge), bodyMedium = apply(base.bodyMedium), bodySmall = apply(base.bodySmall),
        labelLarge = apply(base.labelLarge), labelMedium = apply(base.labelMedium), labelSmall = apply(base.labelSmall),
    )
}

/** Unused; kept for a variable-font upgrade. */
internal val DefaultDisplayWeight = FontWeight.Normal
