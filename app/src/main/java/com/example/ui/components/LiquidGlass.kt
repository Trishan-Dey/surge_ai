package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.SurgeMotion
import com.example.ui.theme.SurgeTheme

/**
 * ---------------------------------------------------------------------
 * Surge Liquid Glass.
 *
 * One material definition for the whole app: a dark, translucent pane that
 * catches a thin light edge on its top-left, holds a barely-there white
 * highlight across its face, and drops a soft accent-tinted shadow. It is
 * built from layered gradients rather than a live blur on purpose — a real
 * backdrop blur on a mid-range phone costs a render pass per frame, and this
 * product has to scroll a long conversation at 60fps. The result reads as
 * glass because of the light modelling (edge + sheen + depth), not because
 * it literally samples the wallpaper.
 * ---------------------------------------------------------------------
 */

/** Rounded corner radius shared by every primary glass surface. */
val GlassCorner: Dp = 24.dp

/**
 * The base glass treatment. Apply after sizing/click handling and before
 * padding so the pane fills the element's full bounds.
 */
fun Modifier.glassSurface(
    cornerRadius: Dp = GlassCorner,
    accent: Color = Color.Transparent,
    tint: Color = Color.White,
    strength: Float = 1f,
    shadowElevation: Dp = 16.dp,
    /**
     * Opaque-ish base laid down *under* the glass gradients. This is what keeps
     * foreground text legible: without it the pane is only white/black alphas,
     * so whatever sits behind it (chat text, list rows, wallpaper) shows
     * straight through and ghosts. In-flow cards want a light base; sheets,
     * menus and dialogs want a near-solid one.
     */
    base: Color = Color.Transparent
): Modifier {
    val shape = RoundedCornerShape(cornerRadius)
    return this
        .shadow(
            elevation = shadowElevation,
            shape = shape,
            clip = false,
            ambientColor = Color.Black.copy(alpha = 0.55f),
            spotColor = accent.copy(alpha = 0.16f * strength)
        )
        .clip(shape)
        .background(base)
        .background(
            Brush.verticalGradient(
                0f to tint.copy(alpha = 0.075f * strength),
                0.55f to tint.copy(alpha = 0.032f * strength),
                1f to tint.copy(alpha = 0.014f * strength)
            )
        )
        .background(
            Brush.linearGradient(
                0f to Color.Black.copy(alpha = 0.10f),
                1f to Color.Black.copy(alpha = 0.26f)
            )
        )
        .drawBehind {
            val corner = CornerRadius(cornerRadius.toPx(), cornerRadius.toPx())
            // Sheen: a soft diagonal pool of light across the upper-left face.
            drawRoundRect(
                brush = Brush.linearGradient(
                    0f to Color.White.copy(alpha = 0.055f * strength),
                    0.42f to Color.White.copy(alpha = 0.012f * strength),
                    1f to Color.Transparent,
                    start = Offset(0f, 0f),
                    end = Offset(size.width * 0.9f, size.height)
                ),
                cornerRadius = corner
            )
            // Edge: light top-left, near-invisible bottom-right. This is what
            // makes the pane feel like it has thickness.
            drawRoundRect(
                brush = Brush.linearGradient(
                    0f to Color.White.copy(alpha = 0.20f * strength),
                    0.35f to Color.White.copy(alpha = 0.07f * strength),
                    1f to Color.White.copy(alpha = 0.025f * strength),
                    start = Offset(0f, 0f),
                    end = Offset(size.width, size.height)
                ),
                cornerRadius = corner,
                style = Stroke(width = 1.dp.toPx())
            )
            // Top specular line: only the middle 60% so it tapers away from
            // the rounded corners instead of reading as a hard outline.
            drawLine(
                brush = Brush.horizontalGradient(
                    0f to Color.Transparent,
                    0.18f to Color.White.copy(alpha = 0.16f * strength),
                    0.5f to Color.White.copy(alpha = 0.22f * strength),
                    0.82f to Color.White.copy(alpha = 0.16f * strength),
                    1f to Color.Transparent
                ),
                start = Offset(cornerRadius.value * 2.4f, 1f),
                end = Offset(size.width - cornerRadius.value * 2.4f, 1f),
                strokeWidth = 1.dp.toPx()
            )
        }
}

/**
 * A glass pane. Use for grouped content (settings groups, message action
 * sheets, cards). [accent] only tints the ambient shadow, never the fill, so
 * content stays legible on every one of the ten themes.
 */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 20.dp,
    accent: Color = SurgeTheme.tokens.accent,
    contentPadding: Dp = 16.dp,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .glassSurface(
                cornerRadius = cornerRadius,
                accent = accent,
                // Cards hold real content, so they get a soft surface body:
                // enough to separate text from the canvas, still translucent.
                base = SurgeTheme.tokens.surface.copy(alpha = 0.62f)
            )
            .padding(contentPadding),
        content = content
    )
}

/**
 * Circular glass icon control with a tactile press scale. Used for navigation,
 * close, and any single-tap control that shouldn't become a text button.
 */
@Composable
fun GlassIconButton(
    icon: ImageVector,
    contentDescription: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    iconSize: Dp = 20.dp,
    active: Boolean = false,
    accent: Color = SurgeTheme.tokens.accent,
    tint: Color = SurgeTheme.tokens.textSecondary
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val haptics = com.example.util.Haptics.remember()
    val scale by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (pressed) 0.9f else 1f,
        animationSpec = tween(SurgeMotion.MicroMs, easing = SurgeMotion.EaseStandard),
        label = "glass_icon_press"
    )
    Box(
        modifier = modifier
            .size(size)
            .scale(scale)
            .glassSurface(cornerRadius = size / 2, accent = if (active) accent else Color.Transparent, shadowElevation = 8.dp)
            .then(
                if (active) Modifier.background(accent.copy(alpha = 0.16f))
                else Modifier
            )
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = {
                    haptics.tick()
                    onClick()
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (active) accent else tint,
            modifier = Modifier.size(iconSize)
        )
    }
}

/** Compact glass chip with a selected state, used for quick suggestions. */
@Composable
fun GlassPill(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    accent: Color = SurgeTheme.tokens.accent
) {
    val tokens = SurgeTheme.tokens
    val haptics = com.example.util.Haptics.remember()
    Box(
        modifier = modifier
            .clip(CircleShape)
            .background(if (selected) accent.copy(alpha = 0.16f) else Color.Transparent)
            .border(
                width = 1.dp,
                color = if (selected) accent.copy(alpha = 0.5f) else tokens.border.copy(alpha = 0.7f),
                shape = CircleShape
            )
            .clickable {
                haptics.select()
                onClick()
            }
            .padding(horizontal = 14.dp, vertical = 9.dp)
    ) {
        Text(
            text = text,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = if (selected) accent else tokens.textSecondary
        )
    }
}

/** Small uppercase section label used inside glass panels. */
@Composable
fun GlassLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text.uppercase(java.util.Locale.ROOT),
        fontSize = 10.sp,
        fontWeight = FontWeight.SemiBold,
        color = SurgeTheme.tokens.textMuted,
        letterSpacing = 1.sp,
        modifier = modifier
    )
}

/**
 * The Surge Core: a glass orb that holds the emblem. When [active] it slowly
 * turns its accent arc; otherwise the light sits still. Only the arc rotates,
 * so it is a single cheap canvas draw and never a per-child animation.
 */
@Composable
fun SurgeCore(
    size: Dp,
    accent: Color = SurgeTheme.tokens.accent,
    active: Boolean = false,
    content: @Composable BoxScope.() -> Unit
) {
    val rotation = if (active) {
        val transition = rememberInfiniteTransition(label = "surge_core")
        val value by transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(tween(8000, easing = LinearEasing), RepeatMode.Restart),
            label = "surge_core_rotation"
        )
        value
    } else 210f

    Box(modifier = Modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val radius = this.size.minDimension / 2f
            val stroke = 1.2.dp.toPx()
            // Glass body.
            drawCircle(
                brush = Brush.radialGradient(
                    0f to Color.White.copy(alpha = 0.10f),
                    0.62f to Color.White.copy(alpha = 0.025f),
                    1f to Color.Transparent,
                    center = center,
                    radius = radius
                ),
                radius = radius
            )
            // Inner rim.
            drawCircle(
                color = Color.White.copy(alpha = 0.10f),
                radius = radius - stroke,
                style = Stroke(width = stroke)
            )
            // Accent arc that turns while Surge is working.
            rotate(rotation) {
                drawArc(
                    brush = Brush.sweepGradient(
                        listOf(
                            Color.Transparent,
                            accent.copy(alpha = 0.65f),
                            Color.Transparent
                        ),
                        center
                    ),
                    startAngle = 0f,
                    sweepAngle = 120f,
                    useCenter = false,
                    topLeft = Offset(stroke, stroke),
                    size = Size(this.size.width - stroke * 2, this.size.height - stroke * 2),
                    style = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round)
                )
            }
            // Two faint satellite ticks to give the ring structure.
            rotate(rotation + 140f) {
                drawArc(
                    brush = Brush.sweepGradient(
                        listOf(Color.Transparent, accent.copy(alpha = 0.45f), Color.Transparent),
                        center
                    ),
                    startAngle = 0f,
                    sweepAngle = 26f,
                    useCenter = false,
                    topLeft = Offset(stroke, stroke),
                    size = Size(this.size.width - stroke * 2, this.size.height - stroke * 2),
                    style = Stroke(width = 1.2.dp.toPx(), cap = StrokeCap.Round)
                )
            }
        }
        content()
    }
}

/**
 * A full-width, bottom-anchored glass sheet rendered inside the current window
 * (not a separate Dialog window). Because it lives in the same composition it
 * cannot tear down the Activity or detach focus, and because it overlays rather
 * than expands the layout it can never push the composer off-screen — which is
 * exactly the failure mode the old inline attachment panel had.
 *
 * Outside tap and system Back both dismiss it. The caller decides whether to
 * hide the keyboard before showing it.
 */
@Composable
fun BoxScope.GlassOverlaySheet(
    visible: Boolean,
    onDismiss: () -> Unit,
    accent: Color = SurgeTheme.tokens.accent,
    content: @Composable ColumnScope.() -> Unit
) {
    val sheetTokens = SurgeTheme.tokens
    BackHandler(enabled = visible) { onDismiss() }
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(SurgeMotion.FastMs)),
        exit = fadeOut(tween(SurgeMotion.MicroMs)),
        modifier = Modifier.matchParentSize()
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            // Capture the available height here: nested layout scopes carry
            // their own DSL markers, which hide this receiver further in.
            val sheetMaxHeight = (maxHeight * 0.86f).coerceAtMost(560.dp)
            // Scrim. Clicking anywhere outside the sheet dismisses it.
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.68f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onDismiss
                    )
            )
            AnimatedVisibility(
                visible = visible,
                enter = slideInVertically(tween(SurgeMotion.StandardMs, easing = SurgeMotion.EaseStandard)) { it / 3 } +
                    scaleIn(tween(SurgeMotion.StandardMs, easing = SurgeMotion.EaseStandard), initialScale = 0.96f) +
                    fadeIn(tween(SurgeMotion.FastMs)),
                exit = slideOutVertically(tween(SurgeMotion.FastMs, easing = SurgeMotion.EaseStandard)) { it / 4 } +
                    fadeOut(tween(SurgeMotion.MicroMs)),
                modifier = Modifier.align(Alignment.BottomCenter)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp)
                        .padding(bottom = 10.dp)
                        .navigationBarsPadding()
                        .glassSurface(
                            cornerRadius = 28.dp,
                            accent = accent,
                            strength = 1.25f,
                            shadowElevation = 28.dp,
                            // A sheet floats over live content: it needs its own
                            // near-opaque body so the conversation underneath
                            // can never be read through the sheet's text.
                            base = sheetTokens.surface.copy(alpha = 0.97f)
                        )
                        .padding(horizontal = 16.dp, vertical = 18.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = sheetMaxHeight)
                            .verticalScroll(rememberScrollState())
                    ) {
                        content()
                    }
                }
            }
        }
    }
}

/**
 * One capability inside the attachment sheet: an accent-tinted glass tile with
 * an icon, a title and a one-line explanation. 72dp minimum height keeps the
 * whole row comfortably touchable without turning the sheet into a wall.
 */
@Composable
fun RowScope.GlassToolTile(
    icon: ImageVector,
    title: String,
    subtitle: String,
    accent: Color = SurgeTheme.tokens.accent,
    active: Boolean = false,
    onClick: () -> Unit
) {
    val tokens = SurgeTheme.tokens
    val haptics = com.example.util.Haptics.remember()
    Column(
        modifier = Modifier
            .weight(1f)
            .heightIn(min = 84.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(if (active) accent.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.06f))
            .border(
                1.dp,
                if (active) accent.copy(alpha = 0.45f) else Color.White.copy(alpha = 0.10f),
                RoundedCornerShape(18.dp)
            )
            .clickable {
                haptics.tick()
                onClick()
            }
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(if (active) accent.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.06f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = if (active) accent else tokens.textPrimary, modifier = Modifier.size(17.dp))
        }
        Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = tokens.textPrimary, maxLines = 1)
        Text(subtitle, fontSize = 10.sp, lineHeight = 13.sp, color = tokens.textMuted, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
}

/** A calm, centered empty-state message for a glass list or screen. */
@Composable
fun GlassEmptyState(title: String, body: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxWidth().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = SurgeTheme.tokens.textPrimary, textAlign = TextAlign.Center)
        Text(body, fontSize = 12.sp, lineHeight = 18.sp, color = SurgeTheme.tokens.textMuted, textAlign = TextAlign.Center)
    }
}

/**
 * The header shared by every secondary screen (Settings, Library, Memories,
 * Insights, Account, Search, Documents). A glass back disc keeps the
 * navigation affordance identical and comfortably touchable everywhere; the
 * title/subtitle pair carries the page identity; [trailing] holds page-level
 * controls such as sort or search.
 */
@Composable
fun GlassScreenHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null,
    onBack: (() -> Unit)? = null,
    accent: Color = SurgeTheme.tokens.accent,
    trailing: @Composable RowScope.() -> Unit = {}
) {
    val tokens = SurgeTheme.tokens
    Row(
        modifier = modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (onBack != null) {
            GlassIconButton(
                icon = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = "Back",
                onClick = onBack,
                size = 42.dp,
                iconSize = 19.dp,
                accent = accent
            )
        }
        if (icon != null) {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(16.dp))
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                title,
                fontSize = 20.sp,
                fontWeight = FontWeight.SemiBold,
                color = tokens.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (subtitle != null) {
                Text(
                    subtitle,
                    fontSize = 11.sp,
                    color = tokens.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        trailing()
    }
}
