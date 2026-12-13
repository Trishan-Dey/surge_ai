package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.example.ui.components.GlassIconButton
import com.example.ui.components.GlassLabel
import com.example.ui.components.SurgeCore
import com.example.ui.components.SurgeLogo
import com.example.ui.components.glassSurface
import com.example.ui.theme.SurgeTheme

/**
 * "Surge Intelligence" mode picker.
 *
 * These are curated interaction modes — not raw model ids. Each one maps
 * to real behavior in the messaging layer (see [SurgeMode] and how the
 * ViewModel consumes KEY_RESPONSE_MODE / KEY_WEB_SEARCH_ENABLED), so picking
 * a mode genuinely changes how Surge responds instead of being decorative.
 */
enum class SurgeMode(
    val id: String,
    val title: String,
    val subtitle: String,
    val icon: ImageVector
) {
    AUTO("BALANCED", "Auto", "Surge chooses the appropriate capability", Icons.Default.AutoAwesome),
    FAST("CONCISE", "Fast", "Quick responses for simple requests", Icons.Default.Bolt),
    DEEP("THOROUGH", "Deep", "More thorough analysis", Icons.Default.Psychology),
    VISION("VISION", "Vision", "Analyze images", Icons.Default.ImageSearch),
    IMAGE("IMAGE", "Create image", "Generate images", Icons.Default.Palette),
    WEB("WEB", "Web search", "Retrieve current information from the web", Icons.Default.Public);

    companion object {
        fun fromResponseMode(responseMode: String?): SurgeMode =
            entries.firstOrNull { it.id == responseMode } ?: AUTO
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SurgeIntelligenceSheet(
    currentMode: SurgeMode,
    webSearchEnabled: Boolean,
    hasPendingImage: Boolean,
    onCreateImage: (String) -> Unit,
    onPickPhoto: () -> Unit,
    onSelectMode: (SurgeMode) -> Unit,
    onDismiss: () -> Unit,
    aspectRatio: String = "1:1",
    onAspectChange: (String) -> Unit = {}
) {
    val tokens = SurgeTheme.tokens
    val accent = tokens.accent
    val scrollState = rememberScrollState()
    var showCreateDialog by remember { mutableStateOf(false) }
    var createPrompt by remember { mutableStateOf("") }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = tokens.background,
        contentColor = tokens.textPrimary,
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 10.dp, bottom = 6.dp)
                    .size(width = 38.dp, height = 4.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.18f))
            )
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(scrollState)
                .padding(start = 16.dp, end = 16.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SurgeCore(size = 46.dp, accent = accent, active = false) {
                    SurgeLogo(modifier = Modifier.width(40.dp), accentColor = accent)
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text("Intelligence", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = tokens.textPrimary)
                    Text(
                        "Choose how Surge should respond in this conversation.",
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        color = tokens.textMuted
                    )
                }
                GlassIconButton(
                    icon = Icons.Default.Close,
                    contentDescription = "Close",
                    onClick = onDismiss,
                    size = 36.dp,
                    iconSize = 16.dp,
                    accent = accent
                )
            }

            Spacer(Modifier.height(4.dp))
            GlassLabel("Response modes")
            SurgeMode.entries.filter { !it.isActionOnly() }.forEach { mode ->
                SurgeModeCard(
                    mode = mode,
                    active = currentMode == mode,
                    accent = accent
                ) { onSelectMode(mode) }
            }

            Spacer(Modifier.height(4.dp))
            GlassLabel("Capabilities")
            SurgeMode.entries.filter { it.isActionOnly() }.forEach { mode ->
                val isWeb = mode == SurgeMode.WEB
                SurgeModeCard(
                    mode = mode,
                    active = if (isWeb) webSearchEnabled else false,
                    accent = accent
                ) {
                    when (mode) {
                        SurgeMode.IMAGE -> showCreateDialog = true
                        SurgeMode.VISION -> {
                            onDismiss()
                            onPickPhoto()
                        }
                        else -> onSelectMode(mode)
                    }
                }
            }

            if (hasPendingImage) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .glassSurface(cornerRadius = 16.dp, accent = accent, shadowElevation = 6.dp)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.Image, contentDescription = null, tint = accent, modifier = Modifier.size(16.dp))
                    Text(
                        "A picture is attached — Vision can read it directly.",
                        fontSize = 11.sp,
                        color = tokens.textSecondary
                    )
                }
            }
        }
    }

    if (showCreateDialog) {
        Dialog(onDismissRequest = { showCreateDialog = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(tokens.surface.copy(alpha = 0.94f), RoundedCornerShape(26.dp))
                    .glassSurface(cornerRadius = 26.dp, accent = accent, strength = 1.2f)
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text("Create an image", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = tokens.textPrimary)
                Text(
                    "Describe what Surge should draw.",
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    color = tokens.textSecondary
                )
                OutlinedTextField(
                    value = createPrompt,
                    onValueChange = { createPrompt = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("A glass city at dusk", fontSize = 14.sp, color = tokens.textMuted) },
                    shape = RoundedCornerShape(16.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = Color.White.copy(alpha = 0.04f),
                        unfocusedContainerColor = Color.White.copy(alpha = 0.03f),
                        focusedBorderColor = accent,
                        unfocusedBorderColor = tokens.border
                    ),
                    maxLines = 3
                )
                // Aspect ratio is the one presentation control the backend
                // actually honors (width/height on the render request).
                Text("Aspect ratio", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = tokens.textSecondary)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    listOf("1:1", "16:9", "9:16").forEach { ratio ->
                        val sel = aspectRatio == ratio
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (sel) accent.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.035f))
                                .border(1.dp, if (sel) accent.copy(alpha = 0.5f) else Color.White.copy(alpha = 0.07f), RoundedCornerShape(12.dp))
                                .clickable { onAspectChange(ratio) }
                                .padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                ratio,
                                fontSize = 13.sp,
                                fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (sel) accent else tokens.textSecondary
                            )
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(onClick = { showCreateDialog = false }, modifier = Modifier.weight(1f)) {
                        Text("Cancel")
                    }
                    Button(
                        onClick = {
                            val p = createPrompt.trim()
                            showCreateDialog = false
                            onDismiss()
                            if (p.isNotBlank()) onCreateImage(p)
                        },
                        enabled = createPrompt.isNotBlank(),
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = tokens.onAccent)
                    ) {
                        Text("Create")
                    }
                }
            }
        }
    }
}

/**
 * A mode as a glass row: icon in an accent-tinted well, name + explanation,
 * and a clear selected state. Tapping anywhere on the row selects it.
 */
@Composable
private fun SurgeModeCard(
    mode: SurgeMode,
    active: Boolean,
    accent: Color,
    onClick: () -> Unit
) {
    val tokens = SurgeTheme.tokens
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(if (active) accent.copy(alpha = 0.13f) else Color.White.copy(alpha = 0.032f))
            .border(
                1.dp,
                if (active) accent.copy(alpha = 0.42f) else Color.White.copy(alpha = 0.065f),
                RoundedCornerShape(18.dp)
            )
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(if (active) accent.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.055f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                mode.icon,
                contentDescription = null,
                tint = if (active) accent else tokens.textSecondary,
                modifier = Modifier.size(18.dp)
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                mode.title,
                fontSize = 14.sp,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                color = if (active) accent else tokens.textPrimary
            )
            Text(
                mode.subtitle,
                fontSize = 11.sp,
                lineHeight = 15.sp,
                color = tokens.textMuted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (active) {
            Icon(Icons.Default.CheckCircle, contentDescription = "Selected", tint = accent, modifier = Modifier.size(19.dp))
        } else {
            Icon(Icons.Default.ChevronRight, contentDescription = null, tint = tokens.textMuted, modifier = Modifier.size(18.dp))
        }
    }
}

private fun SurgeMode.isActionOnly(): Boolean = this == SurgeMode.VISION || this == SurgeMode.IMAGE || this == SurgeMode.WEB
