package com.example.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import com.example.util.LocalHapticsEnabled

/**
 * The active theme pack's full token set, available anywhere in the tree via
 * SurgeTheme.tokens — the same way MaterialTheme.colorScheme works, but with
 * the extra tokens (accentSoft, danger, etc.) that Material3's colorScheme
 * doesn't have a slot for.
 */
val LocalSurgeTokens = staticCompositionLocalOf { ThemePacks.default }

object SurgeTheme {
    val tokens: ThemePack
        @Composable get() = LocalSurgeTokens.current
}

/**
 * Only the accent and the accent-derived tint animate when the theme changes.
 * The five foundation colours are identical across every theme, so there is
 * nothing else to interpolate — which is also why a theme switch can never
 * wash the app through an in-between palette.
 */
@Composable
private fun animatedAccent(target: ThemePack, animations: Boolean): ThemePack {
    val spec = tween<Color>(if (animations) SurgeMotion.StandardMs else 0)
    val accent by animateColorAsState(target.accent, spec, label = "accent")
    val accentSoft by animateColorAsState(target.accentSoft, spec, label = "accentSoft")
    val border by animateColorAsState(target.border, spec, label = "border")
    return target.copy(accent = accent, accentSoft = accentSoft, border = border)
}

/**
 * Surge is a dark-first product. The five foundation colours never change, and
 * only the accent is selectable (the ten themes in [ThemePacks]).
 *
 * The [darkTheme], [amoled], [dynamic] parameters are kept for signature
 * compatibility with existing callers, but the permanent palette is always
 * used: wallpaper-derived Material You accents would break the ten-theme
 * contract, and an AMOLED override would replace Deep Forest Black.
 */
@Suppress("UNUSED_PARAMETER")
@Composable
fun MyApplicationTheme(
    darkTheme: Boolean = true,
    accent: String = "EMERALD",
    amoled: Boolean = false,
    animations: Boolean = true,
    dynamic: Boolean = false,
    /** Settings → Haptics. Provided once here so every screen honours it. */
    hapticsEnabled: Boolean = true,
    content: @Composable () -> Unit
) {
    val targetPack = ThemePacks.resolve(accent)
    val pack: ThemePack = if (animations) animatedAccent(targetPack, true) else targetPack

    val colorScheme = darkColorScheme(
        primary = pack.accent,
        primaryContainer = pack.accentSoft,
        secondary = pack.accent,
        secondaryContainer = pack.accentSoft,
        tertiary = pack.accent,
        background = pack.background,
        surface = pack.surface,
        surfaceVariant = pack.surfaceVariant,
        onPrimary = pack.onAccent,
        onSecondary = pack.onAccent,
        onTertiary = pack.onAccent,
        onPrimaryContainer = pack.textPrimary,
        onSecondaryContainer = pack.textPrimary,
        onBackground = pack.textPrimary,
        onSurface = pack.textPrimary,
        onSurfaceVariant = pack.textSecondary,
        outline = pack.border,
        outlineVariant = pack.border,
        error = pack.danger,
        onError = pack.textPrimary
    )

    CompositionLocalProvider(
        LocalSurgeTokens provides pack,
        LocalHapticsEnabled provides hapticsEnabled
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = Typography,
            content = content
        )
    }
}
