package com.example.ui.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.example.R
import com.example.ui.theme.SurgeMotion

/**
 * The complete Surge.AI logo — the brain-and-lightning emblem together with the
 * "Surge.AI" wordmark, supplied as a single vector artwork.
 *
 * Master source: `surge_logo.svg` (project root). Android resource:
 * `res/drawable-nodpi/surge_logo.xml`. The artwork is one vector path
 * (emblem + wordmark, no text nodes, no separate logo-colour settings) — a
 * single monochromatic mark that is tinted in its entirety by the active theme
 * accent.
 *
 * A single [ColorFilter.tint] is applied over the whole painter, so the emblem,
 * circuit detail, lightning bolt and wordmark all change together with one
 * accent colour. There is no per-section colouring, no preserved navy fills, and
 * no independent wordmark composable — the wordmark is part of the artwork and
 * tints with it.
 *
 * The vector's native aspect ratio is 772:316 (a wide lockup). The component
 * locks that ratio so the mark and wordmark keep their proportions at every
 * size. Size the logo by height (`Modifier.height(...)`) or by width
 * (`Modifier.width(...)`) — never by `Modifier.size(...)`, which is a square
 * and would fight the ratio.
 *
 * The breathing pulse is shared with the rest of the app's ambience (same clock
 * as `SurgeMotion.AmbientMs`), so the logo gently "comes alive" on the same
 * rhythm everywhere.
 */
@Composable
fun SurgeLogo(
    modifier: Modifier = Modifier,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    pulseGlow: Boolean = true,
    contentDescription: String? = null
) {
    val infiniteTransition = rememberInfiniteTransition(label = "surge_logo_pulse")
    val glow by infiniteTransition.animateFloat(
        initialValue = 0.86f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(SurgeMotion.AmbientMs * 2, easing = SurgeMotion.EaseAmbient),
            repeatMode = RepeatMode.Reverse
        ),
        label = "surge_logo_pulse_alpha"
    )

    val alpha = if (pulseGlow) glow else 1f

    val semantics = if (contentDescription != null) {
        Modifier.semantics { this.contentDescription = contentDescription }
    } else Modifier

    Image(
        painter = painterResource(R.drawable.surge_logo),
        contentDescription = null,
        modifier = modifier
            .then(semantics)
            .alpha(alpha)
            .aspectRatio(772f / 316f),
        contentScale = ContentScale.Fit,
        colorFilter = ColorFilter.tint(accentColor)
    )
}
