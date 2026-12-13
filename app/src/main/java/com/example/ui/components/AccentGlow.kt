package com.example.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.ui.theme.SurgeMotion
import com.example.ui.theme.SurgeTheme

/**
 * Turns a raw accent into the tone actually used for the ambient glow.
 * Warm, high-saturation hues (red / orange / gold) are gently deepened toward
 * a richer, premium tone so the glow never reads as bright neon red or
 * fluorescent yellow — it stays a deep, atmospheric red and a warm gold. Cool
 * accents (blue, green, violet) already read elegantly and are used as-is.
 */
internal fun premiumGlowColor(accent: Color): Color {
    val r = accent.red
    val g = accent.green
    val b = accent.blue
    val max = maxOf(r, g, b)
    val min = minOf(r, g, b)
    val delta = max - min
    if (delta <= 0f) return accent
    var hue = when (max) {
        r -> ((g - b) / delta) % 6f
        g -> (b - r) / delta + 2f
        else -> (r - g) / delta + 4f
    } * 60f
    if (hue < 0f) hue += 360f
    val warm = hue <= 65f || hue >= 315f
    if (!warm) return accent
    // Blend warm accents toward black for a deeper, more refined glow.
    return lerp(accent, Color.Black, 0.18f)
}

/**
 * Soft, layered, theme-aware ambient light behind the box's content.
 *
 * The glow is drawn as a multi-stop radial gradient (a warmer core that fades
 * out to transparent) plus a second, wider and fainter halo for a broad,
 * diffused falloff with no visible edge or ring. It defaults to
 * [SurgeTheme.tokens.accent], so the selected theme drives the colour
 * automatically; [premiumGlowColor] keeps warm themes (red/gold) elegant.
 *
 * AMOLED safe: the alpha stays restrained, so genuinely dark backgrounds keep
 * their depth while the accent provides only faint illumination. It is also
 * visible enough to read as a subtle ambience on lighter backgrounds.
 *
 * Performance: the gradients are painted once and only repainted when the box
 * size or accent colour changes — no continuous per-frame rendering.
 */
fun Modifier.softGlow(
    accentColor: Color,
    brightness: Float = 0.16f,
    radiusFactor: Float = 1.4f
): Modifier = this.drawBehind {
    val glow = premiumGlowColor(accentColor)
    val maxDim = size.maxDimension.coerceAtLeast(1f)
    val center = Offset(size.width / 2f, size.height / 2f)

    // Core: warm near the centre, fading out in stages for a gentle falloff.
    val coreRadius = maxDim * radiusFactor
    drawCircle(
        brush = Brush.radialGradient(
            colorStops = arrayOf(
                0f to glow.copy(alpha = brightness),
                0.45f to glow.copy(alpha = brightness * 0.55f),
                1f to glow.copy(alpha = 0f)
            ),
            center = center,
            radius = coreRadius
        ),
        radius = coreRadius,
        center = center
    )

    // Halo: a wider, very faint layer that spreads the light without adding a
    // bright hotspot, giving a more atmospheric, diffused ambience.
    val haloRadius = maxDim * (radiusFactor + 0.6f)
    drawCircle(
        brush = Brush.radialGradient(
            colorStops = arrayOf(
                0f to glow.copy(alpha = brightness * 0.22f),
                1f to glow.copy(alpha = 0f)
            ),
            center = center,
            radius = haloRadius
        ),
        radius = haloRadius,
        center = center
    )
}

/**
 * Centers [content] (typically the Surge logo) over a soft, gently breathing
 * accent glow. The breathing stays slow and low in amplitude so it reads as
 * almost static — visible ambient light, never pulsing or flashing. Pass
 * [breathe]=false for a perfectly static glow.
 */
@Composable
fun AmbientLogoGlow(
    modifier: Modifier = Modifier,
    accentColor: Color = SurgeTheme.tokens.accent,
    glowSize: Dp = 200.dp,
    radiusFactor: Float = 1.3f,
    breathe: Boolean = true,
    content: @Composable BoxScope.() -> Unit
) {
    val transition = rememberInfiniteTransition(label = "logo_glow_breathe")
    val breath by transition.animateFloat(
        initialValue = 0.11f,
        targetValue = 0.17f,
        animationSpec = infiniteRepeatable(
            animation = tween(SurgeMotion.AmbientMs * 2, easing = SurgeMotion.EaseAmbient),
            repeatMode = RepeatMode.Reverse
        ),
        label = "logo_glow_alpha"
    )

    // Startup fade-in: the glow settles in from 0% once per composition entry
    // (not on chat navigation), so the logo's light quietly "comes alive".
    val enter = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        enter.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = SurgeMotion.EntranceMs, easing = SurgeMotion.EaseStandard)
        )
    }

    val brightness = (if (breathe) breath else 0.16f) * enter.value

    Box(
        modifier = modifier
            .size(glowSize)
            .softGlow(
                accentColor = accentColor,
                brightness = brightness,
                radiusFactor = radiusFactor
            ),
        contentAlignment = Alignment.Center
    ) {
        content()
    }
}
