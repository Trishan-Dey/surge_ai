package com.example.ui.screens

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.SurgeViewModel
import com.example.ui.surgeSafeArea
import com.example.ui.components.GlassmorphicContainer
import com.example.ui.components.GlassScreenHeader
import com.example.ui.theme.SurgeTheme
import java.util.Locale

/**
 * Rewritten for the clean/minimal redesign. The old version was a wall of
 * monospace jargon ("HARDWARE TELEMETRY GRID", "QUANTUM HARDENING NOMINAL",
 * "NEURAL GATEWAY TELEMETRY MATRIX") with a different hardcoded neon color
 * per metric and decorative grid-line backgrounds on the chart. The real
 * metrics underneath (CPU/RAM/battery/storage/network/API usage) are all
 * genuine and worth keeping \u2014 only the presentation changes here: plain
 * language, one consistent accent color from the active theme, no clutter.
 */
@Composable
fun DashboardScreen(
    viewModel: SurgeViewModel,
    modifier: Modifier = Modifier
) {
    val conversations by viewModel.conversations.collectAsState()
    val archivedConvs by viewModel.archivedConversations.collectAsState()
    val savedImages by viewModel.savedImages.collectAsState()
    val libraryFiles by viewModel.libraryFiles.collectAsState()
    val savedResponses by viewModel.savedResponses.collectAsState()
    val bookmarks by viewModel.bookmarkedMessages.collectAsState()
    val scrollState = rememberScrollState()
    val tokens = SurgeTheme.tokens
    val accentColor = tokens.accent
    val context = LocalContext.current

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(tokens.background)
            .surgeSafeArea()
            .verticalScroll(scrollState)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        // No persistent nav exists anymore (bottom bar/rail removed in favor
        // of the sidebar), so every screen reached from the sidebar needs
        // its own explicit way back to chat.
        GlassScreenHeader(
            title = "Insights",
            subtitle = "How you use Surge",
            onBack = { viewModel.goBack() }
        )

        // Insights is only about how the assistant is used (Usage, By model,
        // Conversations, Generated content). Device telemetry lives in
        // Settings -> Diagnostics instead, so this screen never reads like a
        // system-monitor app.

            Text(text = "Usage", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = tokens.textPrimary)

            GlassmorphicContainer(modifier = Modifier.fillMaxWidth(), borderColor = tokens.border) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    // No API activity yet: show an honest empty state instead of a
                    // row of zeros and a misleading "0ms" average response time.
                    // The counters below are only meaningful once a request has
                    // actually been sent.
                    if (viewModel.totalApiRequests == 0) {
                        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Icon(Icons.Default.Timeline, contentDescription = null, modifier = Modifier.size(28.dp), tint = tokens.textMuted)
                                Text("No usage data yet", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = tokens.textPrimary)
                                Text("Send your first message to start tracking requests, response time, and provider usage.", fontSize = 12.sp, color = tokens.textMuted, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                            }
                        }
                    } else {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Box(modifier = Modifier.weight(1f)) {
                                AnalyticsItem("Requests", "${viewModel.totalApiRequests}", "Total sent", accentColor)
                            }
                            Box(modifier = Modifier.weight(1f)) {
                                AnalyticsItem("Avg. time", "${viewModel.averageLatencyMs}ms", "Per response", accentColor)
                            }
                            Box(modifier = Modifier.weight(1f)) {
                                AnalyticsItem("Est. words", "${viewModel.totalEstimatedTokens}", "Used so far", accentColor)
                            }
                        }

                        HorizontalDivider(color = tokens.border)

                        Text("By provider", fontSize = 12.sp, color = tokens.textSecondary)

                        val providersList = listOf("Google Gemini", "OpenAI", "Anthropic Claude", "Groq", "OpenRouter")
                        providersList.forEach { prov ->
                            val count = viewModel.providerRequestCounts[prov] ?: 0
                            val maxCount = maxOf(1, viewModel.totalApiRequests)
                            val fraction = count.toFloat() / maxCount.toFloat()
                            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(prov.replace("Google ", "").replace("Anthropic ", ""), fontSize = 12.sp, color = tokens.textSecondary, modifier = Modifier.width(90.dp))
                                LinearProgressIndicator(
                                    progress = { fraction },
                                    modifier = Modifier.weight(1f).height(4.dp).padding(horizontal = 8.dp),
                                    color = accentColor,
                                    trackColor = tokens.surfaceVariant
                                )
                                Text("$count", fontSize = 12.sp, color = tokens.textPrimary, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                }
            }

            // --- Model-level usage breakdown ---
            Text(text = "By model", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = tokens.textPrimary)

            GlassmorphicContainer(modifier = Modifier.fillMaxWidth(), borderColor = tokens.border) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val usageByModel = buildMap<String, Int> {
                        savedResponses.forEach { r ->
                            val key = "${r.provider} \u00b7 ${r.modelUsed}"
                            put(key, (this[key] ?: 0) + 1)
                        }
                        // Every conversation counts as one model usage instance via
                        // the model it was last used with.
                        conversations.forEach { c ->
                            val key = "${c.aiProvider} \u00b7 ${c.modelUsed}"
                            put(key, (this[key] ?: 0) + 1)
                        }
                    }
                    val sorted = usageByModel.entries.sortedByDescending { it.value }.take(8)
                    val maxCount = maxOf(1, sorted.maxOfOrNull { it.value } ?: 1)
                    if (sorted.isEmpty()) {
                        Text("No model usage recorded yet.", fontSize = 12.sp, color = tokens.textMuted)
                    } else {
                        sorted.forEach { (model, count) ->
                            val fraction = count.toFloat() / maxCount.toFloat()
                            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(model, fontSize = 12.sp, color = tokens.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                LinearProgressIndicator(
                                    progress = { fraction },
                                    modifier = Modifier.weight(2f).height(4.dp).padding(horizontal = 8.dp),
                                    color = accentColor,
                                    trackColor = tokens.surfaceVariant
                                )
                                Text("$count", fontSize = 12.sp, color = tokens.textPrimary, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                }
            }

            // --- Conversation statistics ---
            Text(text = "Conversations", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = tokens.textPrimary)

            GlassmorphicContainer(modifier = Modifier.fillMaxWidth(), borderColor = tokens.border) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(modifier = Modifier.weight(1f)) { AnalyticsItem("Active", "${conversations.size}", "Chats", accentColor) }
                        Box(modifier = Modifier.weight(1f)) { AnalyticsItem("Archived", "${archivedConvs.size}", "Stored", accentColor) }
                        Box(modifier = Modifier.weight(1f)) { AnalyticsItem("Favorites", "${conversations.count { it.isFavorite }}", "Marked", accentColor) }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(modifier = Modifier.weight(1f)) { AnalyticsItem("Pinned", "${conversations.count { it.isPinned }}", "Chats", accentColor) }
                        Box(modifier = Modifier.weight(1f)) { AnalyticsItem("Total msgs", "${conversations.sumOf { it.messageCount }}", "All chats", accentColor) }
                        Box(modifier = Modifier.weight(1f)) { AnalyticsItem("Bookmarks", "${bookmarks.size}", "Saved msgs", accentColor) }
                    }
                }
            }

            // --- Generation statistics ---
            Text(text = "Generated content", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = tokens.textPrimary)

            GlassmorphicContainer(modifier = Modifier.fillMaxWidth(), borderColor = tokens.border) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(modifier = Modifier.weight(1f)) { AnalyticsItem("Pictures", "${savedImages.size}", "Generated", accentColor) }
                        Box(modifier = Modifier.weight(1f)) { AnalyticsItem("Files", "${libraryFiles.size}", "Uploaded", accentColor) }
                        Box(modifier = Modifier.weight(1f)) { AnalyticsItem("Memories", "${viewModel.memories.value.size}", "Saved", accentColor) }
                    }
                    Text("Saved responses: ${savedResponses.size}", fontSize = 12.sp, color = tokens.textSecondary)
                }
            }

            // "Export insights" hands the same story told on this screen to the
            // share sheet as plain text \u2014 the natural finishing action for a
            // page full of numbers.
            OutlinedButton(
                onClick = {
                    val text = viewModel.buildInsightsExportText()
                    if (text.isNotBlank()) {
                        com.example.util.ShareUtils.shareText(context, text, "Share insights")
                    } else {
                        Toast.makeText(context, "Nothing to export yet.", Toast.LENGTH_SHORT).show()
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, accentColor)
            ) {
                Icon(Icons.Default.IosShare, contentDescription = null, modifier = Modifier.size(16.dp), tint = accentColor)
                Spacer(Modifier.width(6.dp))
                Text("Export insights", fontSize = 13.sp, color = accentColor)
            }

    }
}

@Composable
fun TelemetryMiniCard(
    title: String,
    value: String,
    subtext: String,
    icon: ImageVector,
    accentColor: Color,
    percentage: Float
) {
    val tokens = SurgeTheme.tokens
    GlassmorphicContainer(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp), borderColor = tokens.border) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(text = title, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = tokens.textSecondary)
                Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(16.dp), tint = accentColor)
            }
            Text(text = value, fontSize = 26.sp, fontWeight = FontWeight.SemiBold, color = tokens.textPrimary)
            LinearProgressIndicator(
                progress = { percentage.coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().height(3.dp),
                color = accentColor,
                trackColor = tokens.surfaceVariant
            )
            Text(text = subtext, fontSize = 11.sp, color = tokens.textMuted)
        }
    }
}

@Composable
fun CompactStat(
    label: String,
    value: String,
    icon: ImageVector,
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    val tokens = SurgeTheme.tokens
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(16.dp), tint = accentColor)
        Column {
            Text(label, fontSize = 11.sp, color = tokens.textSecondary)
            Text(value, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = tokens.textPrimary)
        }
    }
}

@Composable
fun TelemetryChartSection(cpuHistory: List<Float>, ramHistory: List<Float>, accentColor: Color) {
    val tokens = SurgeTheme.tokens
    GlassmorphicContainer(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp), borderColor = tokens.border) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(text = "Surge activity", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = tokens.textSecondary)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    LegendDot(color = accentColor, label = "CPU")
                    LegendDot(color = tokens.textMuted, label = "Memory")
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            val ramPath = remember { Path() }
            val ramFillPath = remember { Path() }
            val cpuPath = remember { Path() }
            val cpuFillPath = remember { Path() }

            Box(modifier = Modifier.fillMaxWidth().height(140.dp)) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val width = size.width
                    val height = size.height

                    if (ramHistory.size > 1) {
                        ramPath.reset()
                        val stepX = width / (ramHistory.size - 1)
                        ramHistory.forEachIndexed { idx, value ->
                            val x = idx * stepX
                            val y = (1f - (value / 100f)) * height
                            if (idx == 0) ramPath.moveTo(x, y) else ramPath.lineTo(x, y)
                        }
                        ramFillPath.apply { reset(); addPath(ramPath); lineTo(width, height); lineTo(0f, height); close() }
                        drawPath(path = ramFillPath, brush = Brush.verticalGradient(listOf(tokens.textMuted.copy(alpha = 0.10f), Color.Transparent), 0f, height))
                        drawPath(path = ramPath, color = tokens.textMuted.copy(alpha = 0.7f), style = Stroke(width = 2.dp.toPx()))
                    }

                    if (cpuHistory.size > 1) {
                        cpuPath.reset()
                        val stepX = width / (cpuHistory.size - 1)
                        cpuHistory.forEachIndexed { idx, value ->
                            val x = idx * stepX
                            val y = (1f - (value / 100f)) * height
                            if (idx == 0) cpuPath.moveTo(x, y) else cpuPath.lineTo(x, y)
                        }
                        cpuFillPath.apply { reset(); addPath(cpuPath); lineTo(width, height); lineTo(0f, height); close() }
                        drawPath(path = cpuFillPath, brush = Brush.verticalGradient(listOf(accentColor.copy(alpha = 0.16f), Color.Transparent), 0f, height))
                        drawPath(path = cpuPath, color = accentColor, style = Stroke(width = 2.5.dp.toPx()))
                    }
                }
            }
        }
    }
}

@Composable
private fun LegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(modifier = Modifier.size(6.dp).background(color, RoundedCornerShape(3.dp)))
        Text(label, fontSize = 11.sp, color = SurgeTheme.tokens.textMuted)
    }
}

@Composable
fun AnalyticsItem(title: String, value: String, subtext: String, accentColor: Color) {
    val tokens = SurgeTheme.tokens
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(tokens.surfaceVariant, RoundedCornerShape(10.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(text = title, fontSize = 10.sp, color = tokens.textMuted, fontWeight = FontWeight.Medium)
        Text(text = value, fontSize = 16.sp, color = tokens.textPrimary, fontWeight = FontWeight.SemiBold)
        Text(text = subtext, fontSize = 10.sp, color = tokens.textMuted)
    }
}