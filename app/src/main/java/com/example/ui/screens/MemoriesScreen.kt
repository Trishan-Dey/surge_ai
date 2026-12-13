package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.SurgeViewModel
import com.example.ui.surgeSafeArea
import com.example.ui.components.GlassmorphicContainer
import com.example.ui.components.GlassIconButton
import com.example.ui.components.GlassScreenHeader
import com.example.ui.theme.SurgeTheme

/**
 * "Memories must be a first-class feature and must NOT be hidden inside
 * Settings." This is that dedicated destination \u2014 saved memories with
 * edit/forget/"why remembered". Explicit profile info is NOT duplicated here:
 * it's canonical in About You (a one-line pointer sits at the bottom), and
 * this screen is the canonical home for everything Surge has learned.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MemoriesScreen(
    viewModel: SurgeViewModel,
    modifier: Modifier = Modifier
) {
    val tokens = SurgeTheme.tokens
    val accentColor = tokens.accent
    val scrollState = rememberScrollState()
    val memories by viewModel.memories.collectAsState()
    val allConvs by viewModel.conversations.collectAsState()
    val convTitleMap = remember(allConvs) { allConvs.associateBy({ it.id }, { it.title }) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(tokens.background)
            .surgeSafeArea()
            .verticalScroll(scrollState)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        GlassScreenHeader(
            title = "Memories",
            subtitle = "What Surge has learned from you",
            onBack = { viewModel.goBack() }
        ) {
            // Same unified search, pre-filtered to Memories \u2014 matches the
            // Library / conversation-scoped presets.
            GlassIconButton(
                icon = Icons.Default.Search,
                contentDescription = "Search memories",
                onClick = { viewModel.openSearch("MEMORIES") },
                size = 40.dp,
                iconSize = 17.dp
            )
        }

        // --- Saved memories ---
        Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Recent memories", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = tokens.textSecondary, modifier = Modifier.padding(top = 4.dp, bottom = 4.dp))
            Text(
                "Things Surge has learned from your conversations.",
                fontSize = 12.sp,
                color = tokens.textMuted,
                modifier = Modifier.padding(bottom = 4.dp)
            )
            GlassmorphicContainer(modifier = Modifier.fillMaxWidth(), borderColor = tokens.border) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Saved when you add them here, or start a message with \u201cremember that\u2026\u201d. They're sent along with every message, so keep this list short and relevant.",
                    fontSize = 12.sp,
                    color = tokens.textMuted
                )

                var newMemoryText by remember { mutableStateOf("") }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = newMemoryText,
                        onValueChange = { newMemoryText = it },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text("e.g. I prefer short answers", fontSize = 13.sp, color = tokens.textMuted) },
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = accentColor, unfocusedBorderColor = tokens.border),
                        textStyle = TextStyle(fontSize = 13.sp, color = tokens.textPrimary),
                        singleLine = true
                    )
                    IconButton(onClick = {
                        val trimmed = newMemoryText.trim()
                        if (trimmed.isNotBlank()) {
                            viewModel.addMemory(trimmed)
                            newMemoryText = ""
                        }
                    }) {
                        Icon(Icons.Default.Add, contentDescription = "Add", tint = accentColor)
                    }
                }

                if (memories.isEmpty()) {
                    Text("Surge hasn't saved anything yet.", fontSize = 12.sp, color = tokens.textMuted)
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        memories.forEach { mem ->
                            var editing by remember(mem.id) { mutableStateOf(false) }
                            var showWhy by remember(mem.id) { mutableStateOf(false) }
                            var editText by remember(mem.id) { mutableStateOf(mem.content) }

                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(tokens.surfaceVariant, RoundedCornerShape(12.dp))
                                    .border(1.dp, tokens.border.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                                    .padding(horizontal = 12.dp, vertical = 10.dp)
                            ) {
                                if (editing) {
                                    OutlinedTextField(
                                        value = editText,
                                        onValueChange = { editText = it },
                                        modifier = Modifier.fillMaxWidth(),
                                        textStyle = TextStyle(fontSize = 13.sp, color = tokens.textPrimary),
                                        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = accentColor, unfocusedBorderColor = tokens.border)
                                    )
                                    Row(modifier = Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.End) {
                                        TextButton(onClick = { editing = false; editText = mem.content }) { Text("Cancel", fontSize = 12.sp) }
                                        TextButton(onClick = {
                                            val trimmed = editText.trim()
                                            if (trimmed.isNotBlank()) viewModel.editMemory(mem.id, trimmed)
                                            editing = false
                                        }) { Text("Save", fontSize = 12.sp, color = accentColor) }
                                    }
                                } else {
                                    val sourceTitle = mem.sourceConversationId?.let { convTitleMap[it] }
                                    val provenance = if (sourceTitle != null) {
                                        "Learned in \u201c$sourceTitle\u201d"
                                    } else {
                                        "Saved manually"
                                    }
                                    Row(horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                        Row(
                                            modifier = Modifier.weight(1f),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            // Category chip: Learning / Projects /
                                            // Preferences / General.
                                            Box(
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(50))
                                                    .background(accentColor.copy(alpha = 0.14f))
                                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                                            ) {
                                                Text(mem.category, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = accentColor)
                                            }
                                            Text(mem.content, fontSize = 13.sp, color = tokens.textPrimary, modifier = Modifier.weight(1f))
                                        }
                                        // One subtle overflow instead of a row of
                                        // icons on every memory; Edit / Forget /
                                        // Why are used rarely, so they stay one
                                        // tap away in a menu.
                                        Box {
                                            var moreMem by remember(mem.id) { mutableStateOf(false) }
                                            IconButton(onClick = { moreMem = true }, modifier = Modifier.size(28.dp)) {
                                                Icon(Icons.Default.MoreVert, contentDescription = "Memory options", modifier = Modifier.size(16.dp), tint = tokens.textMuted)
                                            }
                                            DropdownMenu(expanded = moreMem, onDismissRequest = { moreMem = false }) {
                                                DropdownMenuItem(
                                                    text = { Text("Why does Surge remember this?", fontSize = 13.sp) },
                                                    leadingIcon = { Icon(Icons.Default.Info, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                                    onClick = { moreMem = false; showWhy = !showWhy }
                                                )
                                                DropdownMenuItem(
                                                    text = { Text("Edit", fontSize = 13.sp) },
                                                    leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                                    onClick = { moreMem = false; editing = true }
                                                )
                                                DropdownMenuItem(
                                                    text = { Text("Forget", fontSize = 13.sp, color = tokens.danger) },
                                                    leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(16.dp), tint = tokens.danger) },
                                                    onClick = { moreMem = false; viewModel.deleteMemory(mem.id) }
                                                )
                                            }
                                        }
                                    }
                                    // Provenance stays visible under the content —
                                    // the person always knows where a memory
                                    // came from without opening a menu.
                                    Text(
                                        provenance,
                                        fontSize = 11.sp,
                                        color = tokens.textMuted,
                                        modifier = Modifier.padding(top = 6.dp)
                                    )
                                    if (showWhy) {
                                        Text(
                                            "You asked Surge to remember this — nothing is saved automatically without you saying so.",
                                            fontSize = 11.sp,
                                            color = tokens.textMuted,
                                            modifier = Modifier.padding(top = 2.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                    TextButton(onClick = { viewModel.clearAllMemories() }) {
                        Text("Clear all", color = tokens.danger, fontSize = 12.sp)
                    }
                }
            }
        }
        }

        // --- Profile pointer ---
        // Explicit info ("my name is\u2026") is canonical in About You; this is
        // nothing but a pointer. Learned facts ("remember that\u2026") live on
        // this screen. No control is duplicated across the two.
        GlassmorphicContainer(modifier = Modifier.fillMaxWidth(), borderColor = tokens.border) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { viewModel.openScreen("aboutyou") }
                    .padding(horizontal = 14.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Person, contentDescription = null, modifier = Modifier.size(18.dp), tint = tokens.textSecondary)
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Text("About You", fontSize = 14.sp, color = tokens.textPrimary)
                        Text("Edit who you tell Surge you are", fontSize = 11.sp, color = tokens.textMuted)
                    }
                }
                Icon(Icons.Default.ChevronRight, contentDescription = null, modifier = Modifier.size(18.dp), tint = tokens.textMuted)
            }
        }
    }
}
