package com.polyphemus.core.design

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RippleConfiguration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf

/** The glucose-band and grid roles Material's [ColorScheme] cannot express. */
val LocalPolyphemusSemantics = staticCompositionLocalOf { PolyphemusPalette }

val LocalAnimationsEnabled = staticCompositionLocalOf { true }

/** Biohacker mode: warning surfaces render nothing while it is on. */
val LocalBiohackerMode = staticCompositionLocalOf { false }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PolyphemusTheme(
    palette: AppPalette = PolyphemusPalette,
    font: PolyphemusFontId = PolyphemusFontId.POLYPHEMUS,
    animationsEnabled: Boolean = true,
    biohackerMode: Boolean = false,
    hapticStrength: HapticStrength = HapticStrength.DEFAULT,
    content: @Composable () -> Unit,
) {
    val scheme = palette.toColorScheme()
    // Built once here; a preview context has no vibrator, so previews stay mute.
    val haptics = rememberHapticsEngine(hapticStrength)
    // Pinned to ink, not accent: on an error/red-accent surface, ripple would tint alarm-red.
    val ripple = RippleConfiguration(color = palette.ink)
    CompositionLocalProvider(
        LocalPolyphemusSemantics provides palette,
        LocalAnimationsEnabled provides animationsEnabled,
        LocalBiohackerMode provides biohackerMode,
        LocalPolyphemusHaptics provides haptics,
        LocalPolyphemusFonts provides fontsFor(font),
        LocalRippleConfiguration provides ripple,
    ) {
        MaterialTheme(
            colorScheme = scheme,
            typography = typographyFor(font),
            content = content,
        )
    }
}
