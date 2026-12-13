package com.example.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.material3.MaterialTheme
import com.example.ui.theme.SurgeMotion

/**
 * The app-wide glass pane. Signature is kept for existing call sites; the
 * visual treatment now comes from [glassSurface] so every grouped surface
 * (settings, sheets, dialogs) shares one material. The `borderColor` is used
 * only as the ambient shadow tint — the pane's own edge is the light-modelled
 * gradient in [glassSurface], which stays legible on all ten accents.
 */
@Composable
fun GlassmorphicContainer(
    modifier: Modifier = Modifier,
    backgroundColor: Color = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
    borderColor: Color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f),
    borderWidth: Dp = 1.dp,
    shape: Shape = RoundedCornerShape(12.dp),
    shadowElevation: Dp = 0.dp,
    content: @Composable BoxScope.() -> Unit
) {
    val corner: Dp = 18.dp
    Box(
        modifier = modifier
            .glassSurface(
                cornerRadius = corner,
                accent = borderColor,
                shadowElevation = if (shadowElevation > 0.dp) shadowElevation else 14.dp,
                // The caller's surface colour now forms the pane's *body*
                // (laid under the gradients) at a legible opacity instead of
                // being painted over the top at 18% alpha. That earlier order
                // was why group backgrounds let the screen behind them show
                // through and text on one card collided with text on another.
                base = backgroundColor
            )
    ) {
        content()
    }
}

/**
 * Ambient lighting: a very soft radial wash of the accent color anchored near
 * the top of the screen. It's deliberately faint (tiny alpha, no hard edge)
 * so the app never looks neon \u2014 it just keeps a pure-black AMOLED canvas
 * from feeling flat. Rendered behind content; callers should lay it under
 * their Column/Box and let children draw on top.
 *
 * Two gentle, atmospheric animations:
 *  - Startup: the glow fades in from 0% to its normal intensity once, per
 *    composition entry (not on chat navigation), so the scene "comes alive".
 *  - Breathing: when [breathing] is true the glow slowly intensifies and
 *    relaxes in a smooth, organic cycle (~3s per breath) with no sharp jumps;
 *    setting it back to false eases smoothly back to the static intensity.
 * Only the glow's intensity moves \u2014 never the background behind it.
 */
@Composable
fun AmbientGlowBackground(
    accentColor: Color,
    modifier: Modifier = Modifier,
    brightness: Float = 0.14f,
    breathing: Boolean = false
) {
    val glow = premiumGlowColor(accentColor)

    // Startup fade-in: 0 -> 1 once, gentle ease in/out. Not tied to any
    // load state, so it never resembles a loading spinner; it just lets the
    // light settle in.
    val enter = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        enter.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = SurgeMotion.EntranceMs, easing = SurgeMotion.EaseStandard)
        )
    }

    // Breathing: oscillates a 1.0 base between a soft peak and trough. While
    // [breathing] the cycle runs continuously (~1.5s up + 1.5s down); when it
    // stops, the factor eases back to 1.0 so there is no snap back to static.
    val breath = remember { Animatable(1f) }
    LaunchedEffect(breathing) {
        if (breathing) {
            while (true) {
                breath.animateTo(1.28f, tween(SurgeMotion.AmbientMs * 3 / 2, easing = SurgeMotion.EaseAmbient))
                breath.animateTo(0.74f, tween(SurgeMotion.AmbientMs * 3 / 2, easing = SurgeMotion.EaseAmbient))
            }
        } else {
            breath.animateTo(1f, tween(SurgeMotion.StandardMs * 4, easing = SurgeMotion.EaseAmbient))
        }
    }

    val displayBrightness = brightness * enter.value * breath.value
    Box(
        modifier = modifier.background(
            Brush.radialGradient(
                colorStops = arrayOf(
                    0f to glow.copy(alpha = displayBrightness),
                    0.45f to glow.copy(alpha = displayBrightness * 0.55f),
                    1f to Color.Transparent
                ),
                center = Offset(0.5f, 0.0f),
                radius = 1400f
            )
        )
    )
}