package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items as lazyColumnItems
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.data.LibraryFile
import com.example.ui.SurgeViewModel
import com.example.ui.surgeSafeArea
import com.example.ui.components.GlassIconButton
import com.example.ui.components.GlassPill
import com.example.ui.components.GlassScreenHeader
import com.example.ui.components.glassSurface
import com.example.ui.theme.SurgeTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * "Create a dedicated Library for: Generated images, Generated documents,
 * Generated files, Uploaded files. Each item can optionally show: From:
 * [conversation]." Persistent files (via the new LibraryFile table) and
 * generated images (via the existing saved-images folder, cross-referenced
 * against message history for their source conversation) are both real,
 * not placeholders.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun LibraryScreen(
    viewModel: SurgeViewModel,
    modifier: Modifier = Modifier
) {
    val tokens = SurgeTheme.tokens
    val savedImages by viewModel.savedImages.collectAsState()
    var selectedSection by remember { mutableStateOf("all") }
    var sortMode by remember { mutableStateOf("recent") }
    var sortMenuOpen by remember { mutableStateOf(false) }
    var imageSourceMap by remember { mutableStateOf<Map<String, Pair<Int, String>>>(emptyMap()) }
    var libraryFiles by remember { mutableStateOf<List<LibraryFile>>(emptyList()) }
    var fullscreenImageFile by remember { mutableStateOf<java.io.File?>(null) }
    val context = LocalContext.current
    val dateFormat = remember { SimpleDateFormat("MMM d, yyyy", Locale.getDefault()) }
    val bookmarked by viewModel.bookmarkedMessages.collectAsState()

    LaunchedEffect(Unit) {
        imageSourceMap = viewModel.getImageConversationMap()
    }
    LaunchedEffect(Unit) {
        viewModel.libraryFileDao.getAllFiles().collect { libraryFiles = it }
    }

    val convTitles by viewModel.conversations.collectAsState()
    val convTitleMap = remember(convTitles) { convTitles.associateBy({ it.id }, { it.title }) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(tokens.background)
            .surgeSafeArea()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        GlassScreenHeader(
            title = "Library",
            subtitle = "Pictures, files and saved answers",
            onBack = { viewModel.goBack() }
        ) {
            // Sort menu \u2014 Recent / Oldest / Name / Type for the files list.
            Box {
                GlassIconButton(
                    icon = Icons.Default.Sort,
                    contentDescription = "Sort",
                    onClick = { sortMenuOpen = true },
                    size = 40.dp,
                    iconSize = 17.dp
                )
                DropdownMenu(expanded = sortMenuOpen, onDismissRequest = { sortMenuOpen = false }) {
                    listOf("recent" to "Recent", "oldest" to "Oldest", "name" to "Name", "type" to "Type").forEach { (id, label) ->
                        DropdownMenuItem(
                            text = { Text(label, fontSize = 13.sp) },
                            onClick = { sortMode = id; sortMenuOpen = false },
                            trailingIcon = { if (sortMode == id) Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp), tint = tokens.accent) }
                        )
                    }
                }
            }
            // Search is the same unified system; it just opens pre-filtered to
            // the tab the user is currently browsing (Pictures / Files).
            GlassIconButton(
                icon = Icons.Default.Search,
                contentDescription = "Search ${if (selectedSection == "images") "pictures" else "files"}",
                onClick = {
                    viewModel.openSearch(if (selectedSection == "images") "IMAGES" else "FILES")
                },
                size = 40.dp,
                iconSize = 17.dp
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            GlassPill(text = "All", selected = selectedSection == "all", onClick = { selectedSection = "all" })
            GlassPill(text = "Pictures (${savedImages.size})", selected = selectedSection == "images", onClick = { selectedSection = "images" })
            GlassPill(text = "Files (${libraryFiles.size})", selected = selectedSection == "files", onClick = { selectedSection = "files" })
            GlassPill(text = "Saved (${bookmarked.size + viewModel.savedResponses.value.size})", selected = selectedSection == "saved", onClick = { selectedSection = "saved" })
        }


    @Composable
    fun PicturesGrid() {

            if (savedImages.isEmpty()) {
                EmptyLibraryState(
                    message = "Pictures you create in chat will show up here.",
                    actionLabel = "Add picture",
                    onAction = { viewModel.openScreen("chat") },
                    tokens = tokens
                )
            } else {
                val sortedImages = when (sortMode) {
                    "oldest" -> savedImages.sortedBy { it.lastModified() }
                    "name" -> savedImages.sortedBy { it.name.lowercase() }
                    "type" -> savedImages.sortedBy { it.extension }
                    else -> savedImages.sortedByDescending { it.lastModified() }
                }
                LazyVerticalGrid(columns = GridCells.Fixed(2), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(sortedImages) { file ->
                        val source = imageSourceMap[file.absolutePath]
                        Column(
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(tokens.surface)
                                .combinedClickable(
                                    onClick = {
                                        source?.let {
                                            viewModel.selectConversation(it.first)
                                            viewModel.openScreen("chat")
                                        }
                                    },
                                    onLongClick = { fullscreenImageFile = file }
                                )
                        ) {
                            Box(modifier = Modifier.fillMaxWidth().aspectRatio(1f)) {
                                AsyncImage(
                                    model = file,
                                    contentDescription = "Generated picture",
                                    modifier = Modifier.fillMaxWidth().aspectRatio(1f),
                                    contentScale = ContentScale.Crop
                                )
                                IconButton(
                                    onClick = { viewModel.deleteGeneratedPicture(file.absolutePath) },
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .size(30.dp)
                                        .background(Color.Black.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                                ) {
                                    Icon(Icons.Default.Delete, contentDescription = "Delete picture", modifier = Modifier.size(16.dp), tint = Color.White)
                                }
                            }
                            if (source != null) {
                                Text(
                                    "From: ${source.second} \u00b7 ${dateFormat.format(Date(file.lastModified()))}",
                                    fontSize = 10.sp,
                                    color = tokens.textMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                                )
                            } else {
                                Text(
                                    dateFormat.format(Date(file.lastModified())),
                                    fontSize = 10.sp,
                                    color = tokens.textMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
                }
            }
    }

    @Composable
    fun FilesList() {
            if (libraryFiles.isEmpty()) {
                EmptyLibraryState(
                    message = "Files you share in chat will show up here.",
                    actionLabel = "Add file",
                    onAction = { viewModel.openScreen("chat") },
                    tokens = tokens
                )
            } else {
                val sortedFiles = when (sortMode) {
                    "oldest" -> libraryFiles.sortedBy { it.timestamp }
                    "name" -> libraryFiles.sortedBy { it.fileName.lowercase() }
                    "type" -> libraryFiles.sortedBy { it.mimeType }
                    else -> libraryFiles.sortedByDescending { it.timestamp }
                }
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    lazyColumnItems(sortedFiles, key = { it.id }) { file ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .glassSurface(cornerRadius = 14.dp, accent = tokens.accent, shadowElevation = 0.dp)
                                .clickable {
                                    viewModel.selectConversation(file.conversationId)
                                    viewModel.openScreen("chat")
                                }
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.Description, contentDescription = null, modifier = Modifier.size(20.dp), tint = tokens.accent)
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(file.fileName, fontSize = 13.sp, color = tokens.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    "From: ${convTitleMap[file.conversationId] ?: "Chat"} \u00b7 ${dateFormat.format(Date(file.timestamp))}" + if (file.fileSizeKb > 0) " \u00b7 ${String.format(Locale.US, "%.1f", file.fileSizeKb)} KB" else "",
                                    fontSize = 11.sp,
                                    color = tokens.textMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
    }

    @Composable
    fun SavedList() {
        val saved = bookmarked
        val responses = viewModel.savedResponses.value
        if (saved.isEmpty() && responses.isEmpty()) {
            EmptyLibraryState(
                message = "Starred messages and saved replies will show up here.",
                actionLabel = "Go to chat",
                onAction = { viewModel.openScreen("chat") },
                tokens = tokens
            )
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (saved.isNotEmpty()) {
                    item {
                        Text("Starred", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = tokens.textSecondary)
                    }
                    lazyColumnItems(saved, key = { "b${it.id}" }) { msg ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .glassSurface(cornerRadius = 14.dp, accent = tokens.accent, shadowElevation = 0.dp)
                                .clickable {
                                    viewModel.selectConversation(msg.conversationId)
                                    viewModel.openScreen("chat")
                                }
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.Bookmark, contentDescription = null, modifier = Modifier.size(20.dp), tint = tokens.accent)
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(msg.text.take(140), fontSize = 13.sp, color = tokens.textPrimary, maxLines = 3, overflow = TextOverflow.Ellipsis)
                                Text(
                                    "From: ${convTitleMap[msg.conversationId] ?: "Chat"} \u00b7 ${dateFormat.format(Date(msg.timestamp))}",
                                    fontSize = 11.sp,
                                    color = tokens.textMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
                if (responses.isNotEmpty()) {
                    item {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text("Saved replies", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = tokens.textSecondary)
                    }
                    lazyColumnItems(responses, key = { "s${it.id}" }) { r ->
                        var expanded by remember(r.id) { mutableStateOf(false) }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .glassSurface(cornerRadius = 14.dp, accent = tokens.accent, shadowElevation = 0.dp)
                                .clickable { expanded = !expanded }
                                .padding(12.dp)
                        ) {
                            Text(r.title, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = tokens.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                if (expanded) r.text else r.text.take(140),
                                fontSize = 12.sp,
                                color = tokens.textSecondary,
                                maxLines = if (expanded) Int.MAX_VALUE else 3,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                "${r.provider} \u00b7 ${dateFormat.format(Date(r.timestamp))}",
                                fontSize = 11.sp,
                                color = tokens.textMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }

        when (selectedSection) {
            "images" -> PicturesGrid()
            "files" -> FilesList()
            "saved" -> SavedList()
            else -> {
                PicturesGrid()
                Spacer(modifier = Modifier.height(8.dp))
                FilesList()
            }
        }

    }

    fullscreenImageFile?.let { file ->
        FullScreenImageViewer(
            file = file,
            onSave = { f -> com.example.util.ShareUtils.saveImageToGallery(context, f) },
            onShare = { f -> com.example.util.ShareUtils.shareImageFile(context, f) },
            onDismiss = { fullscreenImageFile = null },
            onDelete = { f ->
                viewModel.deleteGeneratedPicture(f.absolutePath)
                fullscreenImageFile = null
            }
        )
    }
}

@Composable
private fun EmptyLibraryState(
    message: String,
    actionLabel: String,
    onAction: () -> Unit,
    tokens: com.example.ui.theme.ThemePack
) {
    Surface(
        modifier = Modifier.fillMaxSize().clickable(onClick = onAction),
        color = Color.Transparent
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(28.dp), tint = tokens.textMuted)
            Spacer(modifier = Modifier.height(8.dp))
            Text(message, fontSize = 13.sp, color = tokens.textSecondary, textAlign = TextAlign.Center)
            Spacer(modifier = Modifier.height(12.dp))
            Button(
                onClick = onAction,
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(containerColor = tokens.accent, contentColor = tokens.onAccent)
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(actionLabel, fontSize = 13.sp)
            }
        }
    }
}
