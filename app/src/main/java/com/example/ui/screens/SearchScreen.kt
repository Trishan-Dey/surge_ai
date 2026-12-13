package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.SurgeViewModel
import com.example.ui.surgeSafeArea
import com.example.ui.components.GlassPill
import com.example.ui.components.GlassScreenHeader
import com.example.ui.components.glassSurface
import com.example.ui.theme.SurgeTheme
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private val SUGGESTED_SEARCHES = listOf(
    "Recipe ideas",
    "What did we say about",
    "Travel plans",
    "How to manage time"
)

/**
 * THE unified Surge search. Every contextual entry point in the app opens
 * THIS screen \u2014 Sidebar -> Search (All), Library (Files/Images filter),
 * Memories (Memories filter), and "Search this conversation" (Chats filter +
 * scope) are all one-shot presets applied here and then cleared.
 */
private val SEARCH_FILTERS = listOf(
    "ALL" to "All",
    "CHATS" to "Chats",
    "FILES" to "Files",
    "IMAGES" to "Images",
    "MEMORIES" to "Memories",
    "SAVED" to "Saved"
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SearchScreen(
    viewModel: SurgeViewModel,
    modifier: Modifier = Modifier
) {
    val tokens = SurgeTheme.tokens
    val accentColor = tokens.accent
    val query = viewModel.chatSearchQuery
    var results by remember { mutableStateOf<List<SurgeViewModel.SearchResultItem>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var filter by remember { mutableStateOf("ALL") }
    var scopeConversationId by remember { mutableStateOf<Int?>(null) }
    var scopeTitle by remember { mutableStateOf<String?>(null) }

    // Consume a one-shot preset (filter + optional conversation scope) once.
    // After applying, clear it so a later manual search starts from scratch.
    LaunchedEffect(Unit) {
        val presetFilter = viewModel.searchPresetFilter
        val presetScopeId = viewModel.searchPresetScopeConversationId
        val presetScopeTitle = viewModel.searchPresetScopeTitle
        if (presetFilter != null) {
            filter = presetFilter
            viewModel.searchPresetFilter = null
        }
        if (presetScopeId != null) {
            scopeConversationId = presetScopeId
            viewModel.searchPresetScopeConversationId = null
        }
        if (presetScopeTitle != null) {
            scopeTitle = presetScopeTitle
            viewModel.searchPresetScopeTitle = null
        }
    }

    // Debounced cross-type search; scope changes refire it. Reading the VM-held
    // query keeps it intact across navigation (Search -> result -> Back -> Search).
    LaunchedEffect(query, scopeConversationId) {
        if (query.isBlank()) {
            results = emptyList()
            searching = false
        } else {
            searching = true
            delay(200)
            results = viewModel.searchEverything(query, scopeConversationId)
            searching = false
            if (results.isNotEmpty()) viewModel.recordRecentSearch(query)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(tokens.background)
            .surgeSafeArea()
            .padding(16.dp)
    ) {
        GlassScreenHeader(
            title = "Search",
            subtitle = "Everything you've saved and said",
            onBack = { viewModel.goBack() }
        )

        Spacer(modifier = Modifier.height(8.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .glassSurface(cornerRadius = 18.dp, accent = accentColor, shadowElevation = 10.dp)
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = { viewModel.chatSearchQuery = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text(if (scopeConversationId != null) "Search this conversation\u2026" else "Search everything\u2026", fontSize = 13.sp, color = tokens.textMuted) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(16.dp), tint = tokens.textMuted) },
                trailingIcon = {
                    if (query.isNotBlank()) {
                        IconButton(onClick = { viewModel.chatSearchQuery = "" }, modifier = Modifier.size(20.dp)) {
                            Icon(Icons.Default.Close, contentDescription = "Clear", modifier = Modifier.size(14.dp), tint = tokens.textMuted)
                        }
                    }
                },
                shape = RoundedCornerShape(18.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Color.Transparent,
                    unfocusedBorderColor = Color.Transparent,
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    cursorColor = accentColor
                ),
                singleLine = true
            )
        }

        // Scope chip ("In: <conversation>") when this search was launched as
        // "Search this conversation". Clears back to a global search.
        if (scopeConversationId != null && scopeTitle != null) {
            Spacer(modifier = Modifier.height(8.dp))
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = tokens.surfaceVariant,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                    scopeConversationId = null
                    scopeTitle = null
                    filter = "ALL"
                }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.ChatBubbleOutline, contentDescription = null, modifier = Modifier.size(12.dp), tint = tokens.textSecondary)
                    Spacer(Modifier.width(6.dp))
                    Text("In: $scopeTitle", fontSize = 11.sp, color = tokens.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.width(6.dp))
                    Icon(Icons.Default.Close, contentDescription = "Clear scope", modifier = Modifier.size(12.dp), tint = tokens.textMuted)
                }
            }
        }

        // Filters are part of the "middle" state: they only appear once
        // there's a query to filter. At rest the screen is just a field, so
        // nothing competes for attention before the user starts searching.
        if (query.isNotBlank()) {
            Spacer(modifier = Modifier.height(8.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(SEARCH_FILTERS) { (id, label) ->
                    GlassPill(
                        text = label,
                        selected = filter == id,
                        onClick = { filter = id }
                    )
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
        }

        val visible = remember(results, filter, scopeConversationId) {
            when (filter) {
                "CHATS" -> results.filter { it.type == "conversation" || it.type == "message" }
                "FILES" -> results.filter { it.type == "file" }
                "IMAGES" -> results.filter { it.hasImage }
                "MEMORIES" -> results.filter { it.type == "memory" }
                "SAVED" -> results.filter { it.type == "saved" }
                else -> results
            }
        }

        if (query.isBlank()) {
            Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                if (viewModel.recentSearches.isNotEmpty()) {
                    Text("Recent Searches", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = tokens.textMuted, modifier = Modifier.padding(top = 4.dp, bottom = 4.dp, start = 4.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        viewModel.recentSearches.forEach { recent ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = tokens.surfaceVariant,
                                modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable { viewModel.chatSearchQuery = recent }
                            ) {
                                Row(modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Default.History, contentDescription = null, modifier = Modifier.size(12.dp), tint = tokens.textSecondary)
                                    Spacer(Modifier.width(6.dp))
                                    Text(recent, fontSize = 11.sp, color = tokens.textSecondary, maxLines = 1)
                                    Spacer(Modifier.width(6.dp))
                                    Icon(
                                        Icons.Default.Close,
                                        contentDescription = "Remove",
                                        modifier = Modifier.size(12.dp).clip(CircleShape).clickable { viewModel.removeRecentSearch(recent) },
                                        tint = tokens.textMuted
                                    )
                                }
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(16.dp))
                Text("Suggested", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = tokens.textMuted, modifier = Modifier.padding(bottom = 4.dp, start = 4.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SUGGESTED_SEARCHES.forEach { suggested ->
                        GlassPill(
                            text = suggested,
                            onClick = { viewModel.chatSearchQuery = suggested }
                        )
                    }
                }
            }
        } else if (searching) {
            Box(modifier = Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp, color = accentColor)
            }
        } else if (visible.isEmpty()) {
            Box(modifier = Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                Text("No results for \u201c$query\u201d", fontSize = 13.sp, color = tokens.textMuted)
            }
        } else {
            // Results grouped under the active filter's label (Image matches are
            // surfaced through their generating prompt, filtered by hasImage).
            val sectionLabel = when (filter) {
                "CHATS" -> "Chats"
                "FILES" -> "Files"
                "IMAGES" -> "Images"
                "MEMORIES" -> "Memories"
                "SAVED" -> "Saved"
                else -> null
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (sectionLabel != null) {
                    item(key = "header_filter") {
                        Text(sectionLabel, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = tokens.textMuted, modifier = Modifier.padding(top = 4.dp, bottom = 4.dp, start = 4.dp))
                    }
                }
                if (sectionLabel == null) {
                    val grouped = visible.groupBy { it.type }
                    val order = listOf(
                        "conversation" to "Conversations",
                        "message" to "Messages",
                        "file" to "Files",
                        "memory" to "Memories",
                        "saved" to "Saved"
                    )
                    order.forEach { (type, label) ->
                        val items = grouped[type] ?: return@forEach
                        item(key = "header_$type") {
                            Text(label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = tokens.textMuted, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp, start = 4.dp))
                        }
                        items(items, key = { "${type}_${it.id}" }) { result ->
                            SearchResultRow(result = result, tokens = tokens, accentColor = accentColor) {
                                when {
                                    result.type == "memory" -> viewModel.openScreen("memories")
                                    result.type == "saved" && result.conversationId < 0 -> viewModel.openScreen("library")
                                    else -> {
                                        viewModel.selectConversation(result.conversationId)
                                        viewModel.openScreen("chat")
                                    }
                                }
                            }
                        }
                    }
                } else {
                    items(visible, key = { "${filter}_${it.id}" }) { result ->
                        SearchResultRow(result = result, tokens = tokens, accentColor = accentColor) {
                            if (result.type == "memory") {
                                viewModel.openScreen("memories")
                            } else {
                                viewModel.selectConversation(result.conversationId)
                                viewModel.openScreen("chat")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchResultRow(
    result: com.example.ui.SurgeViewModel.SearchResultItem,
    tokens: com.example.ui.theme.ThemePack,
    accentColor: androidx.compose.ui.graphics.Color,
    onClick: () -> Unit
) {
    val type = result.type
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .glassSurface(cornerRadius = 14.dp, accent = accentColor, shadowElevation = 0.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = when {
                result.hasImage -> Icons.Default.Image
                type == "file" -> Icons.Default.Description
                type == "memory" -> Icons.Default.Psychology
                type == "message" -> Icons.Default.ChatBubbleOutline
                else -> Icons.AutoMirrored.Filled.Chat
            },
            contentDescription = null,
            modifier = Modifier.size(16.dp),
            tint = accentColor
        )
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(result.snippet, fontSize = 13.sp, color = tokens.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            // Secondary line: where the match lives + when, "Chat · Yesterday" style.
            // Conversations skip the redundant source name and just show the date.
            val src = when {
                type == "conversation" -> null
                type == "memory" -> "Memory"
                type == "file" -> "File"
                type == "message" -> result.conversationTitle.ifBlank { "Message" }
                else -> result.conversationTitle
            }
            val whenPart = relativeDate(result.timestamp)
            val label = buildString {
                if (!src.isNullOrBlank()) append(src).append(" \u00b7 ")
                if (whenPart != null) append(whenPart)
            }
            if (type != "conversation" && type != "memory") {
                Text(result.conversationTitle, fontSize = 10.sp, color = tokens.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (label.isNotBlank()) {
                Text(label, fontSize = 10.sp, color = tokens.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** "Yesterday", "Aug 12", etc. for a result's timestamp. */
private fun relativeDate(ts: Long): String? {
    if (ts <= 0L) return null
    val cal = Calendar.getInstance()
    cal.add(Calendar.DAY_OF_YEAR, -1)
    val yesterdayStart = cal.timeInMillis
    if (ts >= yesterdayStart) return "Today"
    if (ts >= yesterdayStart - 86_400_000L) return "Yesterday"
    return SimpleDateFormat("MMM d", Locale.getDefault()).format(Date(ts))
}