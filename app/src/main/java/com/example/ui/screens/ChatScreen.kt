package com.example.ui.screens

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.net.toUri
import android.os.BatteryManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import coil.compose.AsyncImage
import com.example.data.ChatMessage
import com.example.data.Conversation
import com.example.data.SettingsRepository
import com.example.ui.SurgeViewModel
import com.example.ui.SystemNotification
import com.example.ui.surgeSafeArea
import com.example.math.MathTypesetter
import com.example.util.Haptics
import com.example.voice.VoiceManager
import com.example.ui.components.AmbientGlowBackground
import com.example.ui.components.AmbientLogoGlow
import com.example.ui.components.GlassCard
import com.example.ui.components.GlassIconButton
import com.example.ui.components.GlassLabel
import com.example.ui.components.GlassOverlaySheet
import com.example.ui.components.GlassPill
import com.example.ui.components.GlassToolTile
import com.example.ui.components.GlassmorphicContainer
import com.example.ui.components.SurgeCore
import com.example.ui.components.SurgeLogo
import com.example.ui.components.glassSurface
import com.example.ui.components.softGlow
import com.example.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONArray
import java.io.File 

@OptIn(ExperimentalAnimationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    viewModel: SurgeViewModel,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState()
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val conversations by viewModel.workspaceConversations.collectAsState()
    val activeMessages by viewModel.activeMessages.collectAsState()
    val currentConvId by viewModel.currentConversationId.collectAsState()
    val notifications by viewModel.notifications.collectAsState()
    val settings by viewModel.settingsMap.collectAsState()
    val modelLabel by viewModel.currentModelLabel.collectAsState()
    val memories by viewModel.memories.collectAsState()

    val clipboardManager = LocalClipboardManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val haptics = Haptics.remember()

    // Sidebar presented as a ModalNavigationDrawer: left-edge swipe opens it
    // and drags let it follow the finger, then it settles open/closed based on
    // how far/fast the swipe is (a short or slow swipe falls back closed).
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val sidebarExpanded = drawerState.isOpen
    var showRenameDialogForConv by remember { mutableStateOf<Conversation?>(null) }
    var renameInputText by remember { mutableStateOf("") }
    var showNotificationCenter by remember { mutableStateOf(false) }
    var showModelPicker by remember { mutableStateOf(false) }
    var showAttachmentSheet by remember { mutableStateOf(false) }
    var showImageGenSheet by remember { mutableStateOf(false) }
    var imageGenPrompt by remember { mutableStateOf("") }
    var showContextPanel by remember { mutableStateOf(false) }
    val currentMode = SurgeMode.fromResponseMode(settings[SettingsRepository.KEY_RESPONSE_MODE])
    val focusManager = LocalFocusManager.current
    val activeAccent = MaterialTheme.colorScheme.primary

    // Multi-select: long-press a message, pick "Select messages", then toggle
    // whole messages on/off for batch delete or bookmark. Local UI state \u2014
    // no ViewModel changes, no persistence; the batch ops themselves are one
    // ViewModel call each.
    val selectedMessageIds = remember { mutableStateListOf<Int>() }
    var confirmDeleteSelection by remember { mutableStateOf(false) }
    val selectionActive = selectedMessageIds.isNotEmpty()
    val allSelected = activeMessages.isNotEmpty() && selectedMessageIds.size == activeMessages.size
    val anySelectedNotBookmarked = activeMessages.any { it.id in selectedMessageIds && !it.isBookmarked }

    // RECORD_AUDIO is a dangerous permission on API 23+ and the manifest
    // declares it, but nothing in the app ever actually requested it at
    // runtime \u2014 real speech recognition will just fail with
    // ERROR_INSUFFICIENT_PERMISSIONS without this.
    val micPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) viewModel.startVoiceListening()
        else Toast.makeText(context, "Microphone permission is needed for voice input.", Toast.LENGTH_SHORT).show()
    }
    val onMicPress: () -> Unit = {
        haptics.tick()
        val hasPermission = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (hasPermission) viewModel.startVoiceListening() else micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
    }
    val onMicLongPress: () -> Unit = {
        haptics.tick()
        val hasPermission = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (hasPermission) viewModel.startVoiceListening(keepListening = true) else micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
    }

    // Unified attachment flow: camera, photos, and files all feed into the
    // normal chat instead of separate tabs. "After selecting something, show
    // a clean preview before sending" \u2014 the pending state lives on the
    // ViewModel so InputTray can render the preview chip.
    val photoLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let { viewModel.attachImageFromUri(it) }
    }
    val fileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let { viewModel.attachFileFromUri(it) }
    }
    var pendingCameraUri by remember { mutableStateOf<Uri?>(null) }
    val cameraLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        viewModel.onCameraCaptureResult(success)
    }
    val cameraPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            val uri = viewModel.createCameraCaptureUri()
            pendingCameraUri = uri
            cameraLauncher.launch(uri)
        } else {
            Toast.makeText(context, "Camera permission is needed to take a picture.", Toast.LENGTH_SHORT).show()
        }
    }
    val onPickCamera: () -> Unit = {
        val hasPermission = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        if (hasPermission) {
            val uri = viewModel.createCameraCaptureUri()
            pendingCameraUri = uri
            cameraLauncher.launch(uri)
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    // Download button on a generated picture in chat needs the same
    // version-safe save path: scoped storage on API 29+, legacy
    // WRITE_EXTERNAL_STORAGE permission on older versions.
    var pendingSaveFile by remember { mutableStateOf<File?>(null) }
    val storagePermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val target = pendingSaveFile
        pendingSaveFile = null
        if (granted && target != null) {
            // MediaStore insert + byte copy is real I/O; don't block Main.
            coroutineScope.launch(Dispatchers.IO) {
                val saved = com.example.util.ShareUtils.saveImageToGallery(context, target)
                coroutineScope.launch(Dispatchers.Main) {
                    Toast.makeText(context, if (saved) "Saved to your photos" else "Couldn't save this picture", Toast.LENGTH_SHORT).show()
                }
            }
        } else if (!granted) {
            Toast.makeText(context, "Storage permission is needed to save pictures on this Android version.", Toast.LENGTH_SHORT).show()
        }
    }
    val saveImage: (File) -> Unit = { file ->
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingSaveFile = file
            storagePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        } else {
            // MediaStore insert + byte copy is real I/O; don't block Main.
            coroutineScope.launch(Dispatchers.IO) {
                val saved = com.example.util.ShareUtils.saveImageToGallery(context, file)
                coroutineScope.launch(Dispatchers.Main) {
                    Toast.makeText(context, if (saved) "Saved to your photos" else "Couldn't save this picture", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    // Chat is "busy" during a normal reply AND during an inline picture
    // generation triggered from chat (e.g. "create a picture of..."), so the
    // loading indicator and input-disable state cover both.
    val isBusy = viewModel.isLoadingChat || viewModel.isGeneratingImage

    // "AI generation completion" is worth one soft confirmation pulse. This is
    // edge-triggered (busy -> idle only), so it fires exactly once per finished
    // reply and never on every streaming frame or on a recomposition.
    var wasBusy by remember { mutableStateOf(false) }
    LaunchedEffect(isBusy) {
        if (wasBusy && !isBusy) haptics.confirm()
        wasBusy = isBusy
    }

    // "Automatically keep the newest generated content visible [...] If the
    // user has intentionally scrolled upward, do not force them back to the
    // bottom." Previously every new message (or streaming update) force-
    // scrolled unconditionally, which would yank the screen back down even
    // if someone had deliberately scrolled up to reread something earlier.
    // ----- Smart auto-scroll -------------------------------------------------
    // Rule: "AI generating + user at bottom -> follow; user scrolling/reading ->
    // stop; user returns to bottom -> resume; generation finishes -> preserve
    // the user's scroll position." The near-bottom check below drives everything.
    //
    // bottomMarginPx lets a tiny pause just above the very bottom still count as
    // "near bottom" so we don't snap-scroll over a single pixel, while any real
    // scroll away (a visible gap below the last item) disables following.
    val bottomMarginPx = with(LocalDensity.current) { 64.dp.toPx() }
    val isNearBottom by remember(listState) {
        derivedStateOf {
            val layoutInfo = listState.layoutInfo
            val total = layoutInfo.totalItemsCount
            // Nothing to follow, or the list can't scroll any further: we are at
            // the true bottom, so the newest content is already in view.
            if (total == 0) true
            else if (!listState.canScrollForward) true
            else {
                // Near bottom only when the final item's bottom is at (or very
                // close to) the bottom edge of the viewport. For a tall streaming
                // item this means the newest text is actually on screen.
                val last = layoutInfo.visibleItemsInfo.lastOrNull { it.index == total - 1 }
                last != null &&
                    (last.offset + last.size) >= (layoutInfo.viewportEndOffset - bottomMarginPx)
            }
        }
    }

    // A brand-new message landed while the user is at the bottom: glide smoothly
    // to show it. Never yanks the viewport if the user is anywhere else.
    LaunchedEffect(activeMessages.size, isBusy) {
        if (activeMessages.isNotEmpty() && isNearBottom) {
            listState.animateScrollToItem(activeMessages.size - 1)
        }
    }

    // Streaming follow: as tokens arrive, keep following the response ONLY when
    // the user is at the bottom. We only re-anchor when the growing item's bottom
    // has actually fallen below the viewport (newest text no longer visible), so
    // idle frames don't kick off pointless animations and nothing flickers or
    // jumps. The instant the user scrolls away, isNearBottom flips false and
    // following stops; returning to the bottom naturally resumes it.
    LaunchedEffect(viewModel.streamingText) {
        if (viewModel.streamingMessageId == null) return@LaunchedEffect
        if (activeMessages.isEmpty() || !isNearBottom) return@LaunchedEffect
        val info = listState.layoutInfo
        val last = info.visibleItemsInfo.lastOrNull { it.index == info.totalItemsCount - 1 }
            ?: return@LaunchedEffect
        if ((last.offset + last.size) > info.viewportEndOffset) {
            listState.animateScrollToItem(info.totalItemsCount - 1)
        }
    }

    // "Keep the latest relevant content accessible" when the keyboard opens:
    // imePadding() above already resizes the layout so the input bar sits
    // above the keyboard, but without this the newest message could still
    // end up hidden behind the keyboard the instant it appears, before the
    // person types anything. WindowInsets.ime is the live, animated IME
    // height Compose exposes \u2014 comparing it against 0 is the standard way
    // to detect open/close without hardcoding a device-specific pixel value.
    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    LaunchedEffect(imeVisible) {
        if (imeVisible && activeMessages.isNotEmpty() && isNearBottom) {
            listState.animateScrollToItem(activeMessages.size - 1)
        }
    }

    var selectedMessageForAction by remember { mutableStateOf<ChatMessage?>(null) }
    var editingMessage by remember { mutableStateOf<ChatMessage?>(null) }
    var editText by remember { mutableStateOf("") }
    var fullscreenImageFile by remember { mutableStateOf<File?>(null) }

    // Back closes the sidebar without navigating away from the chat. This
    // handler is a descendant of MainActivity's tab-level handler, so it wins
    // (and only closes the drawer) while the sidebar is open. If a dialog is
    // also open above it, that dialog's own built-in back handling is composed
    // later and therefore takes priority, giving the expected overlap: dialog
    // first, then sidebar, then navigation.
    BackHandler(enabled = sidebarExpanded) {
        scope.launch { drawerState.close() }
    }

    // Opening the menu (by swipe or by the hamburger) dismisses the keyboard
    // so the drawer has the full screen to itself.
    LaunchedEffect(drawerState.isOpen) {
        if (drawerState.isOpen) keyboard?.hide()
    }

    // The sidebar used to live inside this Row as a flex sibling of the chat
    // column, so on phone-width screens its fixed width ate most of the
    // available space and squeezed all chat text into a narrow column. It's now
    // a ModalNavigationDrawer overlay drawn on top of full-width chat content,
    // like a standard nav drawer, so the chat column always keeps its full
    // width. The drawer gives us left-edge swipe-to-open, finger-following
    // drags, and settle/cancel on release out of the box.
    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ChatSidebarPanel(
                viewModel = viewModel,
                currentConvId = currentConvId,
                onSelectConv = { id ->
                    viewModel.selectConversation(id)
                    scope.launch { drawerState.close() }
                },
                onNewConv = { coroutineScope.launch { viewModel.createChatSession(); drawerState.close() } },
                onRenameConv = { conv ->
                    showRenameDialogForConv = conv
                    renameInputText = conv.title
                },
                onPinConv = { viewModel.togglePinChat(it) },
                onFavConv = { viewModel.toggleFavoriteChat(it) },
                onArchiveConv = { viewModel.archiveChat(it) },
                onDeleteConv = { viewModel.deleteChat(it) },
                onExportConv = { id, _ ->
                    coroutineScope.launch {
                        val text = viewModel.buildConversationExportText(id)
                        if (text != null) {
                            com.example.util.ShareUtils.shareText(context, text, "Share chat")
                        } else {
                            Toast.makeText(context, "Nothing to share \u2014 this chat is empty.", Toast.LENGTH_SHORT).show()
                        }
                    }
                },
                onMoveConvWorkspace = { conv, ws ->
                    viewModel.moveConversationToWorkspace(conv.id, ws)
                    Toast.makeText(context, "Moved \"${conv.title}\" to $ws", Toast.LENGTH_SHORT).show()
                },
                onOpenSettings = {
                    scope.launch { drawerState.close() }
                    viewModel.openScreen("settings")
                },
                onOpenMemories = {
                    scope.launch { drawerState.close() }
                    viewModel.openScreen("memories")
                },
                onOpenInsights = {
                    scope.launch { drawerState.close() }
                    viewModel.openScreen("dashboard")
                },
                onOpenLibrary = {
                    scope.launch { drawerState.close() }
                    viewModel.openScreen("library")
                },
                onOpenAboutYou = {
                    scope.launch { drawerState.close() }
                    viewModel.openScreen("aboutyou")
                },
                onOpenSearch = {
                    scope.launch { drawerState.close() }
                    viewModel.openSearch()
                },
                onOpenAccount = {
                    scope.launch { drawerState.close() }
                    viewModel.openScreen("account")
                },
                onCloseSidebar = { scope.launch { drawerState.close() } }
            )
        }
    ) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
        ) {
        // Ambient lighting: a faint accent wash near the top keeps the deep
        // (or pure-black AMOLED) canvas from reading as flat while staying
        // subtle enough to never distract from the actual conversation. It
        // fades in once on launch and gently breathes while Surge is thinking
        // or creating an image (the glow alone moves \u2014 never the background).
        AmbientGlowBackground(
            accentColor = MaterialTheme.colorScheme.primary,
            breathing = viewModel.isLoadingChat || viewModel.isGeneratingImage,
            modifier = Modifier.fillMaxSize()
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp)
                // enableEdgeToEdge() (set in MainActivity) means the window no
                // longer auto-resizes the traditional way even with
                // windowSoftInputMode="adjustResize" \u2014 without this, the
                // keyboard would just cover the input bar instead of pushing
                // it up. imePadding() reserves exactly the keyboard's height
                // at the bottom, and animates smoothly as the keyboard opens
                // and closes rather than jumping.
                //
                // Top/bottom insetting: the header and composer must sit at a
                // comfortable distance from the Android status bar and
                // gesture/navigation area rather than being glued to them.
                // surgeSafeArea() centrally reserves the status-bar inset (top)
                // and navigation-bar inset (bottom) for every screen, so the
                // header stays clear of the clock/battery and the composer
                // lifts clear of the gesture pill / 3-button nav bar. The small
                // fixed top padding after it creates the intentional breathing
                // room called out in the layout brief.
                .surgeSafeArea()
                .padding(top = 10.dp)
                .imePadding()
        ) {
            ChatControlHeader(
                sidebarOpen = sidebarExpanded,
                onToggleSidebar = {
                    haptics.tick()
                    scope.launch {
                        if (drawerState.isClosed) drawerState.open() else drawerState.close()
                    }
                },
                modelLabel = modelLabel,
                title = if (activeMessages.isNotEmpty() && currentConvId != null)
                    conversations.firstOrNull { it.id == currentConvId }?.title else null,
                onClearHistory = { viewModel.clearChatHistory() },
                hasNotifications = notifications.isNotEmpty(),
                onOpenNotifications = { showNotificationCenter = true },
                onOpenSearch = {
                    // Same unified Search screen as the sidebar, pre-scoped to
                    // the conversation currently on screen.
                    val scopeId = currentConvId
                    viewModel.openSearch(
                        filter = "CHATS",
                        conversationId = scopeId,
                        scopeTitle = if (scopeId != null) conversations.firstOrNull { it.id == scopeId }?.title else null
                    )
                }
            )

            // Tapping the conversation area (not a message/link/FAB, which
            // consume their own taps) dismisses the keyboard.
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .pointerInput(Unit) {
                        detectTapGestures(onTap = { keyboard?.hide() })
                    }
            ) {
                // "Opening chats / closing chats" \u2014 switching between
                // conversations now fades between them instead of the message
                // list abruptly snapping from one chat's content to another's.
                AnimatedContent(
                    targetState = currentConvId,
                    transitionSpec = { fadeIn(tween(SurgeMotion.FastMs, easing = SurgeMotion.EaseStandard)) togetherWith fadeOut(tween(SurgeMotion.MicroMs, easing = SurgeMotion.EaseStandard)) },
                    label = "conversation_switch"
                ) { _ ->
                    if (activeMessages.isEmpty()) {
                        EmptyChatState(
                            onStartPrompt = { prompt -> viewModel.sendMessage(prompt) },
                            accentColor = MaterialTheme.colorScheme.primary,
                            userName = settings[SettingsRepository.KEY_USER_NAME]?.trim()?.takeIf { it.isNotBlank() },
                            interests = settings[SettingsRepository.KEY_USER_INTERESTS]?.trim()?.takeIf { it.isNotBlank() },
                            memoriesCount = memories.size,
                            chatCount = conversations.size,
                            imageEnabled = settings[SettingsRepository.KEY_IMAGE_GENERATION_ENABLED] != "false",
                            webSearchOn = settings[SettingsRepository.KEY_WEB_SEARCH_ENABLED] == "true",
                            statusText = when {
                                viewModel.offlineNoticeVisible -> "You're offline — Surge will send when you reconnect."
                                viewModel.isListening -> "Listening…"
                                viewModel.voiceState.value == VoiceManager.VoiceState.TRANSCRIBING -> "Transcribing…"
                                isBusy -> "Surge is thinking…"
                                else -> null
                            }
                        )
                    } else {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize().padding(vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            itemsIndexed(activeMessages, key = { _, msg -> msg.id }) { index, rawMessage ->
                                // Typing animation now updates this in-memory
                                // state (see SurgeViewModel) instead of writing
                                // to the database on every word, so only the
                                // one row actually streaming substitutes its
                                // text here \u2014 every other row reads
                                // rawMessage.text directly and never
                                // recomposes because of someone else's reply
                                // typing out.
                                val message = if (rawMessage.id == viewModel.streamingMessageId) {
                                    rawMessage.copy(text = viewModel.streamingText)
                                } else rawMessage
                                val isImagePastOrFailed = message.role == "assistant" && (message.imagePath != null || message.text == SurgeViewModel.IMAGE_GEN_FAILURE_TEXT)
                                ChatMessageItem(
                                    modifier = Modifier.animateItem(),
                                    message = message,
                                    accentColor = MaterialTheme.colorScheme.primary,
                                    selectionMode = selectionActive,
                                    isSelected = message.id in selectedMessageIds,
                                    onToggleSelect = {
                                        if (message.id in selectedMessageIds) selectedMessageIds.remove(message.id)
                                        else selectedMessageIds.add(message.id)
                                    },
                                    onLongClick = {
                                        if (selectionActive) {
                                            if (message.id in selectedMessageIds) selectedMessageIds.remove(message.id)
                                            else selectedMessageIds.add(message.id)
                                        } else {
                                            selectedMessageForAction = message
                                        }
                                    },
                                    onRetryText = { viewModel.retryMessage(message.id) },
                                    onSpeak = { viewModel.speakMessage(message.text) },
                                    providerError = viewModel.lastProviderError,
                                    onSwitchProvider = {
                                        val all = listOf("Google Gemini", "OpenAI", "Anthropic Claude", "Groq", "OpenRouter")
                                        val cur = settings[SettingsRepository.KEY_PROVIDER] ?: "Google Gemini"
                                        val next = all[((all.indexOf(cur).takeIf { it >= 0 } ?: 0) + 1) % all.size]
                                        viewModel.saveAppSetting(SettingsRepository.KEY_PROVIDER, next)
                                        viewModel.retryMessage(message.id)
                                        Toast.makeText(context, "Switched to ${next.replace("Google ", "").replace("Anthropic ", "")}", Toast.LENGTH_SHORT).show()
                                    },
                                    onCopy = {
                                        clipboardManager.setText(AnnotatedString(message.text))
                                        Toast.makeText(context, "Copied to clipboard", Toast.LENGTH_SHORT).show()
                                    },
                                onShare = {
                                    com.example.util.ShareUtils.shareText(context, message.text)
                                },
                                onRegenerate = {
                                    if (message.role == "user") {
                                        // Preserve any image the original user message carried.
                                        viewModel.resendUserMessage(message.text, message.imagePath)
                                    } else {
                                        // Regenerating an assistant reply resends the user
                                        // prompt that produced it.
                                        val precedingUserMsg = activeMessages.take(index).lastOrNull { it.role == "user" }
                                        if (precedingUserMsg != null) {
                                            if (isImagePastOrFailed && currentConvId != null) {
                                                // A picture's user message is just the bare
                                                // description ("a futuristic city at night"),
                                                // not the original "create a picture of..."
                                                // phrasing, so the normal send path wouldn't
                                                // recognize it as an image request. Route
                                                // straight to image generation instead.
                                                viewModel.retryImageGeneration(precedingUserMsg.text, currentConvId!!)
                                            } else {
                                                viewModel.sendMessage(precedingUserMsg.text)
                                            }
                                        }
                                    }
                                },
                                onRetryImage = {
                                    val precedingUserMsg = activeMessages.take(index).lastOrNull { it.role == "user" }
                                    if (precedingUserMsg != null && currentConvId != null) {
                                        viewModel.retryImageGeneration(precedingUserMsg.text, currentConvId!!)
                                    }
                                },
                                onSaveImage = { file -> saveImage(file) },
                                onShareImage = { file -> com.example.util.ShareUtils.shareImageFile(context, file) },
                                onOpenImage = { file -> fullscreenImageFile = file }
                            )
                        }
                    }
                }
                }

                // "Jump to latest" only shows once the person has actually
                // scrolled away from the bottom \u2014 reuses the same
                // isNearBottom check the auto-scroll logic above uses, so
                // the two stay consistent (this appears exactly when
                // auto-follow has paused).
                androidx.compose.animation.AnimatedVisibility(
                    visible = !isNearBottom && activeMessages.isNotEmpty(),
                    enter = fadeIn() + scaleIn(),
                    exit = fadeOut() + scaleOut(),
                    modifier = Modifier.align(Alignment.BottomEnd).padding(bottom = 16.dp, end = 8.dp)
                ) {
                    FloatingActionButton(
                        onClick = { coroutineScope.launch { listState.animateScrollToItem(activeMessages.size - 1) } },
                        containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.8f),
                        contentColor = Color.Black,
                        modifier = Modifier.size(40.dp),
                        shape = CircleShape
                    ) {
                        Icon(Icons.Default.ArrowDownward, contentDescription = "Jump to latest", modifier = Modifier.size(20.dp))
                    }
                }
            }

            if (isBusy) {
                // A single, honest generation-state readout. While a reply is
                // being composed the Surge emblem "breathes" (its glow pulses)
                // and a status line reads back what's actually happening \u2014
                // thinking vs creating a picture \u2014 with a Stop control when
                // something can be cancelled.
                GenerationStatusBar(
                    isGeneratingImage = viewModel.isGeneratingImage,
                    webSearchOn = settings[SettingsRepository.KEY_WEB_SEARCH_ENABLED] == "true",
                    preparing = viewModel.generationState is SurgeViewModel.GenerationState.Preparing,
                    onStop = {
                        haptics.tick()
                        viewModel.stopGeneration()
                    }
                )
                LoaderSignalHorizontal(accentColor = MaterialTheme.colorScheme.primary)
            }

            // TTS auto-speaks replies when enabled in Settings, but there was
            // no real way to stop it mid-sentence \u2014 the only "stop" button
            // in the UI was actually wired to cancel voice *input*, not
            // playback. This shows only while speech is actually happening.
            if (viewModel.isSpeaking) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = { viewModel.stopSpeaking() },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary.copy(alpha = 0.2f), contentColor = MaterialTheme.colorScheme.secondary),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.height(32.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp)
                    ) {
                        Icon(Icons.AutoMirrored.Filled.VolumeOff, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Stop", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }

            // Multi-select replaces the composer while active: the composer is
            // ambiguous during selection (sending a "message" while others are
            // selected reads as an accident), so the selection bar takes the
            // same slot \u2014 and gives batch bookmark/delete a clear target.
            if (selectionActive) {
                MessageSelectionBar(
                    count = selectedMessageIds.size,
                    allSelected = allSelected,
                    onToggleSelectAll = {
                        if (allSelected) selectedMessageIds.clear()
                        else activeMessages.forEach { if (it.id !in selectedMessageIds) selectedMessageIds.add(it.id) }
                    },
                    onBookmark = {
                        viewModel.setBookmarked(selectedMessageIds.toList(), anySelectedNotBookmarked)
                        selectedMessageIds.clear()
                        Toast.makeText(context, if (anySelectedNotBookmarked) "Messages bookmarked" else "Bookmarks removed", Toast.LENGTH_SHORT).show()
                    },
                    onDelete = { confirmDeleteSelection = true },
                    onCancel = { selectedMessageIds.clear() },
                    accentColor = MaterialTheme.colorScheme.primary
                )
            } else {
            SurgeContextStrip(
                memoryEnabled = settings[SettingsRepository.KEY_MEMORY_ENABLED] == "true",
                memoryCount = memories.size,
                webSearchEnabled = settings[SettingsRepository.KEY_WEB_SEARCH_ENABLED] == "true",
                personalized = !settings[SettingsRepository.KEY_USER_NAME].isNullOrBlank() ||
                    !settings[SettingsRepository.KEY_USER_INTERESTS].isNullOrBlank(),
                accentColor = MaterialTheme.colorScheme.primary,
                onClick = { showContextPanel = true }
            )

            InputTray(
                inputState = viewModel.currentPromptInput,
                onInputChange = { viewModel.updateDraft(it) },
                onSend = {
                    haptics.confirm()
                    viewModel.sendMessage(viewModel.currentPromptInput)
                },
                onMicPress = onMicPress,
                onMicLongPress = onMicLongPress,
                onStopVoice = { viewModel.cancelVoiceListening() },
                isListening = viewModel.isListening,
                listeningText = viewModel.listeningText,
                keepListening = viewModel.isKeepListening,
                isLoading = isBusy,
                pendingImagePath = viewModel.pendingImagePath,
                pendingDocName = viewModel.pendingDocName,
                isPreparingAttachment = viewModel.isPreparingAttachment,
                onClearAttachment = { viewModel.clearPendingAttachment() },
                toolsOpen = showAttachmentSheet,
                onOpenTools = {
                    // Close the keyboard first, then open an overlay that does
                    // not participate in the chat layout. The old inline panel
                    // expanded the composer while the IME was up and collapsed
                    // the message list to nothing, which is what produced the
                    // black screen.
                    focusManager.clearFocus()
                    keyboard?.hide()
                    showAttachmentSheet = true
                },
                isTemporary = viewModel.isCurrentConversationTemporary,
                onTempToggle = { viewModel.setTemporaryChat(!viewModel.isCurrentConversationTemporary) },
                offlineNotice = if (viewModel.offlineNoticeVisible) "You\u2019re offline. Your message hasn\u2019t been sent." else null,
                onRetryOffline = { viewModel.retryOfflineSend() },
                isGeneratingImage = viewModel.isGeneratingImage,
                onStop = {
                    haptics.tick()
                    viewModel.stopGeneration()
                },
                onOpenModelPicker = {
                    haptics.tick()
                    showModelPicker = true
                },
                modelLabel = modelLabel,
                currentMode = currentMode
            )
            }

            if (showModelPicker) {
                SurgeIntelligenceSheet(
                    currentMode = currentMode,
                    webSearchEnabled = settings[SettingsRepository.KEY_WEB_SEARCH_ENABLED] == "true",
                    hasPendingImage = viewModel.pendingImagePath != null,
                    onCreateImage = { prompt -> viewModel.generateRasterImage(prompt) },
                    onPickPhoto = { photoLauncher.launch("image/*") },
                    aspectRatio = viewModel.imageAspectRatio,
                    onAspectChange = { viewModel.selectImageAspectRatio(it) },
                    onSelectMode = { mode ->
                        haptics.select()
                        when (mode) {
                            SurgeMode.WEB -> viewModel.saveAppSetting(SettingsRepository.KEY_WEB_SEARCH_ENABLED, (!(settings[SettingsRepository.KEY_WEB_SEARCH_ENABLED] == "true")).toString())
                            else -> viewModel.saveAppSetting(SettingsRepository.KEY_RESPONSE_MODE, mode.id)
                        }
                        showModelPicker = false
                    },
                    onDismiss = { showModelPicker = false }
                )
            }

            // A deliberate sliver of space below the composer so it reads as
            // anchored to the app's content rather than pasted onto the
            // gesture/navigation area (which the Column's surgeSafeArea
            // already clears). Kept small so it doesn't waste conversation room.
            Spacer(modifier = Modifier.height(10.dp))
        }

        // ------------------------------------------------------------------
        // Overlays live as siblings of the chat column, inside the same window.
        // Nothing here changes the column's measured height, so opening the
        // attachment menu can never squeeze the conversation out of view or
        // leave the screen showing only background.
        // ------------------------------------------------------------------
        val overlayTokens = SurgeTheme.tokens
        GlassOverlaySheet(
            visible = showAttachmentSheet,
            onDismiss = { showAttachmentSheet = false },
            accent = activeAccent
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Add to chat", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = overlayTokens.textPrimary)
                    Text(
                        "Attach something, create, or change how Surge works.",
                        fontSize = 11.sp,
                        color = overlayTokens.textMuted
                    )
                }
                GlassIconButton(
                    icon = Icons.Default.Close,
                    contentDescription = "Close menu",
                    onClick = { showAttachmentSheet = false },
                    size = 36.dp,
                    iconSize = 16.dp,
                    accent = activeAccent
                )
            }
            Spacer(modifier = Modifier.height(16.dp))

            GlassLabel("Attach")
            Spacer(modifier = Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlassToolTile(
                    icon = Icons.Default.PhotoCamera,
                    title = "Camera",
                    subtitle = "Take a photo",
                    accent = activeAccent
                ) { showAttachmentSheet = false; onPickCamera() }
                GlassToolTile(
                    icon = Icons.Default.Image,
                    title = "Gallery",
                    subtitle = "Use a photo",
                    accent = activeAccent
                ) { showAttachmentSheet = false; photoLauncher.launch("image/*") }
                GlassToolTile(
                    icon = Icons.Default.AttachFile,
                    title = "Files",
                    subtitle = "Document or text",
                    accent = activeAccent
                ) { showAttachmentSheet = false; fileLauncher.launch("*/*") }
            }

            Spacer(modifier = Modifier.height(14.dp))
            GlassLabel("Create & tools")
            Spacer(modifier = Modifier.height(8.dp))
            val webOn = settings[SettingsRepository.KEY_WEB_SEARCH_ENABLED] == "true"
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlassToolTile(
                    icon = Icons.Default.Palette,
                    title = "Create image",
                    subtitle = "Generate a picture",
                    accent = activeAccent
                ) {
                    showAttachmentSheet = false
                    imageGenPrompt = ""
                    showImageGenSheet = true
                }
                GlassToolTile(
                    icon = Icons.Default.Public,
                    title = "Web search",
                    subtitle = if (webOn) "On — tap to turn off" else "Off — tap to turn on",
                    accent = activeAccent,
                    active = webOn
                ) {
                    viewModel.saveAppSetting(SettingsRepository.KEY_WEB_SEARCH_ENABLED, (!webOn).toString())
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color.White.copy(alpha = 0.035f))
                    .border(1.dp, Color.White.copy(alpha = 0.07f), RoundedCornerShape(18.dp))
                    .clickable {
                        showAttachmentSheet = false
                        showModelPicker = true
                    }
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(activeAccent.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(currentMode.icon, contentDescription = null, tint = activeAccent, modifier = Modifier.size(17.dp))
                }
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text("Intelligence", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = overlayTokens.textMuted, letterSpacing = 0.8.sp)
                    Text(
                        "${currentMode.title}" + if (modelLabel.isNotBlank()) " · $modelLabel" else "",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = overlayTokens.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = overlayTokens.textMuted, modifier = Modifier.size(18.dp))
            }
        }

        if (showImageGenSheet) {
            Dialog(onDismissRequest = { showImageGenSheet = false }) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(overlayTokens.surface.copy(alpha = 0.92f), RoundedCornerShape(26.dp))
                        .glassSurface(cornerRadius = 26.dp, accent = activeAccent, strength = 1.2f)
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("Create a picture", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = overlayTokens.textPrimary)
                    Text(
                        "Describe what Surge should draw. This uses the built-in image generator.",
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        color = overlayTokens.textSecondary
                    )
                    OutlinedTextField(
                        value = imageGenPrompt,
                        onValueChange = { imageGenPrompt = it },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("A quiet cabin under northern lights", fontSize = 14.sp, color = overlayTokens.textMuted) },
                        shape = RoundedCornerShape(16.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = Color.White.copy(alpha = 0.04f),
                            unfocusedContainerColor = Color.White.copy(alpha = 0.03f),
                            focusedBorderColor = activeAccent,
                            unfocusedBorderColor = overlayTokens.border
                        ),
                        maxLines = 3
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(onClick = { showImageGenSheet = false }, modifier = Modifier.weight(1f)) {
                            Text("Cancel")
                        }
                        Button(
                            onClick = {
                                haptics.confirm()
                                val prompt = imageGenPrompt.trim()
                                showImageGenSheet = false
                                if (prompt.isNotBlank()) viewModel.generateRasterImage(prompt)
                            },
                            enabled = imageGenPrompt.isNotBlank(),
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(containerColor = activeAccent, contentColor = overlayTokens.onAccent)
                        ) {
                            Text("Generate")
                        }
                    }
                }
            }
        }
    }
    }

    if (showRenameDialogForConv != null) {
        AlertDialog(
            onDismissRequest = { showRenameDialogForConv = null },
            title = { Text("Rename chat", fontWeight = FontWeight.SemiBold) },
            text = {
                OutlinedTextField(value = renameInputText, onValueChange = { renameInputText = it }, modifier = Modifier.fillMaxWidth())
            },
            confirmButton = {
                TextButton(onClick = {
                    showRenameDialogForConv?.let { viewModel.renameChat(it.id, renameInputText) }
                    showRenameDialogForConv = null
                }) { Text("Rename") }
            },
            dismissButton = { TextButton(onClick = { showRenameDialogForConv = null }) { Text("Cancel") } }
        )
    }

    // Long-press a message: now that the action sheet actually renders, the
    // previously-dead selectedMessageForAction state finally does something.
    selectedMessageForAction?.let { msg ->
        val index = activeMessages.indexOfFirst { it.id == msg.id }
        val isImageFailure = msg.role == "assistant" && msg.text == SurgeViewModel.IMAGE_GEN_FAILURE_TEXT
        val isTextFailure = msg.role == "assistant" && msg.text == SurgeViewModel.TEXT_FAILURE_TEXT
        MessageActionSheet(
            message = msg,
            isImageFailure = isImageFailure,
            isTextFailure = isTextFailure,
            isBusy = isBusy,
            onDismiss = { selectedMessageForAction = null },
            onCopy = {
                clipboardManager.setText(AnnotatedString(msg.text))
                Toast.makeText(context, "Copied to clipboard", Toast.LENGTH_SHORT).show()
                selectedMessageForAction = null
            },
            onShare = {
                com.example.util.ShareUtils.shareText(context, msg.text)
                selectedMessageForAction = null
            },
            onRegenerate = {
                if (msg.role == "user") {
                    viewModel.resendUserMessage(msg.text, msg.imagePath)
                } else {
                    val precedingUserMsg = activeMessages.take(index).lastOrNull { it.role == "user" }
                    if (precedingUserMsg != null) {
                        if (isImageFailure && currentConvId != null) {
                            viewModel.retryImageGeneration(precedingUserMsg.text, currentConvId!!)
                        } else {
                            viewModel.sendMessage(precedingUserMsg.text)
                        }
                    }
                }
                selectedMessageForAction = null
            },
            onEdit = {
                editText = msg.text
                editingMessage = msg
                selectedMessageForAction = null
            },
            onBranch = {
                viewModel.branchConversationAt(msg.id)
                selectedMessageForAction = null
            },
            onRetryImage = {
                val precedingUserMsg = activeMessages.take(index).lastOrNull { it.role == "user" }
                if (precedingUserMsg != null && currentConvId != null) {
                    viewModel.retryImageGeneration(precedingUserMsg.text, currentConvId!!)
                }
                selectedMessageForAction = null
            },
            onRetryText = {
                viewModel.retryMessage(msg.id)
                selectedMessageForAction = null
            },
            onSelectMultiple = {
                selectedMessageForAction = null
                selectedMessageIds.clear()
                selectedMessageIds.add(msg.id)
            },
            onSaveToMemory = {
                viewModel.saveMessageAsMemory(msg.text, currentConvId)
                selectedMessageForAction = null
                Toast.makeText(context, "Saved to memory", Toast.LENGTH_SHORT).show()
            }
        )
    }

    editingMessage?.let { msg ->
        AlertDialog(
            onDismissRequest = { editingMessage = null },
            title = { Text("Edit message", fontWeight = FontWeight.SemiBold) },
            text = {
                OutlinedTextField(
                    value = editText,
                    onValueChange = { editText = it },
                    modifier = Modifier.fillMaxWidth(),
                    maxLines = 5
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.editMessageAndReply(msg.id, editText.trim())
                        editingMessage = null
                        Toast.makeText(context, "Resending edited message\u2026", Toast.LENGTH_SHORT).show()
                    },
                    enabled = editText.isNotBlank()
                ) { Text("Send") }
            },
            dismissButton = { TextButton(onClick = { editingMessage = null }) { Text("Cancel") } }
        )
    }

    if (confirmDeleteSelection) {
        AlertDialog(
            onDismissRequest = { confirmDeleteSelection = false },
            title = { Text("Delete ${selectedMessageIds.size} selected ${if (selectedMessageIds.size == 1) "message" else "messages"}?", fontWeight = FontWeight.SemiBold) },
            text = { Text("This can't be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    haptics.confirm()
                    viewModel.deleteMessages(selectedMessageIds.toList())
                    selectedMessageIds.clear()
                    confirmDeleteSelection = false
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDeleteSelection = false }) { Text("Cancel") } }
        )
    }

    // "Surge Context" panel \u2014 tapping the transparency strip above the
    // composer opens the full picture of what the next message will draw on.
    if (showContextPanel) {
        SurgeContextPanel(
            modelLabel = modelLabel,
            mode = currentMode,
            memoryEnabled = settings[SettingsRepository.KEY_MEMORY_ENABLED] == "true",
            memories = memories,
            webSearchEnabled = settings[SettingsRepository.KEY_WEB_SEARCH_ENABLED] == "true",
            personalized = !settings[SettingsRepository.KEY_USER_NAME].isNullOrBlank() ||
                !settings[SettingsRepository.KEY_USER_INTERESTS].isNullOrBlank(),
            userName = settings[SettingsRepository.KEY_USER_NAME],
            userInterests = settings[SettingsRepository.KEY_USER_INTERESTS],
            onDismiss = { showContextPanel = false }
        )
    }

    if (showNotificationCenter) {
        NotificationCenterDialog(notifications = notifications, onDismiss = { showNotificationCenter = false }, viewModel = viewModel)
    }

    fullscreenImageFile?.let { file ->
        FullScreenImageViewer(
            file = file,
            onSave = { onSaved -> saveImage(onSaved) },
            onShare = { onShared -> com.example.util.ShareUtils.shareImageFile(context, onShared) },
            onDismiss = { fullscreenImageFile = null },
            onRegenerate = {
                // The picture's user message holds the bare description the
                // image flow needs (the assistant caption does not).
                val imgMsg = activeMessages.firstOrNull { it.imagePath == file.absolutePath && it.role == "assistant" }
                val prompt = imgMsg?.let { m ->
                    val idx = activeMessages.indexOf(m)
                    activeMessages.take(idx).lastOrNull { it.role == "user" }?.text
                }
                if (prompt != null && currentConvId != null) {
                    fullscreenImageFile = null
                    viewModel.retryImageGeneration(prompt, currentConvId!!)
                }
            },
            onDelete = { f ->
                viewModel.deleteGeneratedPicture(f.absolutePath)
                fullscreenImageFile = null
            }
        )
    }
}

@Composable
fun NotificationCenterDialog(
    notifications: List<SystemNotification>,
    onDismiss: () -> Unit,
    viewModel: SurgeViewModel
) {
    val tokens = SurgeTheme.tokens
    val haptics = Haptics.remember()
    Dialog(onDismissRequest = onDismiss) {
        GlassmorphicContainer(
            modifier = Modifier.fillMaxWidth().fillMaxHeight(0.7f).padding(16.dp),
            // A dialog must not show the chat through it: the surface carries
            // its own near-opaque body instead of leaning on the glass alphas.
            backgroundColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.98f),
            borderColor = MaterialTheme.colorScheme.primary
        ) {
            Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Notifications", fontWeight = FontWeight.SemiBold, color = tokens.textPrimary, fontSize = 16.sp)
                    if (notifications.isNotEmpty()) {
                        TextButton(onClick = {
                            haptics.confirm()
                            viewModel.clearAllNotifications()
                        }) { Text("Clear all", color = tokens.danger, fontSize = 12.sp) }
                    }
                }
                if (notifications.isEmpty()) {
                    Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text("Nothing here right now.", fontSize = 13.sp, color = tokens.textMuted)
                    }
                } else {
                    LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(notifications) { alert ->
                            NotificationAlertRow(alert = alert, onDismiss = { viewModel.dismissNotification(alert.id) })
                        }
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                Button(onClick = {
                    haptics.tick()
                    onDismiss()
                }, modifier = Modifier.fillMaxWidth()) { Text("Close") }
            }
        }
    }
}

/**
 * Primary navigation button for opening the sidebar drawer. It's the only
 * navigation control on the chat screen now that the bottom nav is gone, so
 * it stays first and fixed in the header at all times. It gives a light
 * haptic tick on press plus a subtle scale-down while pressed for tactile,
 * responsive feedback, and a fixed 48dp touch target so it's always easy to
 * hit.
 */
@Composable
private fun SidebarToggleButton(isOpen: Boolean, onClick: () -> Unit) {
    val tokens = SurgeTheme.tokens
    val haptics = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.86f else 1f,
        animationSpec = tween(SurgeMotion.MicroMs, easing = SurgeMotion.EaseStandard),
        label = "sidebar_toggle_scale"
    )

    Box(
        modifier = Modifier
            .size(48.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(CircleShape)
            .background(tokens.surfaceVariant.copy(alpha = 0.6f))
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(color = tokens.accent.copy(alpha = 0.25f)),
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onClick()
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = if (isOpen) Icons.Default.CloseFullscreen else Icons.Default.Menu,
            contentDescription = if (isOpen) "Close sidebar" else "Open sidebar",
            tint = tokens.textPrimary,
            modifier = Modifier.size(22.dp)
        )
    }
}

@Composable
fun ChatControlHeader(
    sidebarOpen: Boolean,
    onToggleSidebar: () -> Unit,
    modelLabel: String,
    title: String? = null,
    onClearHistory: () -> Unit,
    hasNotifications: Boolean,
    onOpenNotifications: () -> Unit,
    onOpenSearch: () -> Unit
) {
    val tokens = SurgeTheme.tokens
    var moreOpen by remember { mutableStateOf(false) }

    // The header shows only what's essential right now: navigation (menu),
    // identity, one quiet status (model + battery), and a single "More"
    // overflow. Everything else — search, notifications, clear — lives in
    // that menu instead of competing with the title for attention. Voice
    // lives with the message controls (per-message Speak) and in Settings.
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Primary navigation control — a glass disc that stays first and
        // visible on every width. The sidebar is the app's only navigation
        // surface, so this never collapses into an overflow.
        GlassIconButton(
            icon = if (sidebarOpen) Icons.Default.CloseFullscreen else Icons.Default.Menu,
            contentDescription = if (sidebarOpen) "Close sidebar" else "Open sidebar",
            onClick = onToggleSidebar,
            size = 44.dp,
            tint = tokens.textPrimary
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 44.dp)
                .glassSurface(cornerRadius = 22.dp, accent = tokens.accent, shadowElevation = 8.dp)
                .padding(horizontal = 12.dp)
        ) {
            // Primary navigation control — always first, always visible. It
            // must never collapse into a secondary menu or drop out on narrow
            // screens, since the sidebar is the app's only navigation surface.
            if (title != null) {
                // Inside a conversation the chat's own title leads the header;
                // the Surge.AI identity drops to a compact mark so the content
                // (not the brand) gets the visual priority.
                SurgeLogo(modifier = Modifier.height(18.dp), accentColor = tokens.accent)
                Text(
                    title,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = tokens.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).widthIn(max = 200.dp)
                )
            } else {
                // Empty / brand-new chat \u2014 no title yet, so the identity
                // stands in for it and the header reads as the app home.
                SurgeLogo(modifier = Modifier.height(16.dp), accentColor = tokens.accent)
            }
            Spacer(modifier = Modifier.weight(1f))
            BatteryIndicator(tint = tokens.textMuted)
            // The single overflow entry point. A dot marks unread
            // notifications; the menu itself opens search, notifications,
            // the read-aloud toggle, and clear chat.
            Box {
                IconButton(onClick = { moreOpen = true }, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Default.MoreVert, contentDescription = "More", tint = tokens.textSecondary, modifier = Modifier.size(18.dp))
                }
                if (hasNotifications) {
                    Box(modifier = Modifier.align(Alignment.TopEnd).padding(top = 6.dp, end = 6.dp).size(6.dp).background(tokens.accent, CircleShape))
                }
                DropdownMenu(expanded = moreOpen, onDismissRequest = { moreOpen = false }) {
                    DropdownMenuItem(
                        text = { Text("Search this conversation", fontSize = 13.sp) },
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(17.dp)) },
                        onClick = { moreOpen = false; onOpenSearch() }
                    )
                    DropdownMenuItem(
                        text = { Text("Notifications", fontSize = 13.sp) },
                        leadingIcon = {
                            Icon(Icons.Default.Notifications, contentDescription = null, modifier = Modifier.size(17.dp), tint = if (hasNotifications) tokens.accent else Color.Unspecified)
                        },
                        onClick = { moreOpen = false; onOpenNotifications() }
                    )
                    HorizontalDivider(color = tokens.border.copy(alpha = 0.4f))
                    DropdownMenuItem(
                        text = { Text("Clear chat", fontSize = 13.sp, color = tokens.danger) },
                        leadingIcon = { Icon(Icons.Default.DeleteOutline, contentDescription = null, modifier = Modifier.size(17.dp), tint = tokens.danger) },
                        onClick = { moreOpen = false; onClearHistory() }
                    )
                }
            }
        }
    }
}

/**
 * Reads the battery level via a sticky ACTION_BATTERY_CHANGED broadcast
 * receiver \u2014 registering for it returns the current value immediately,
 * and afterwards it only fires again when the OS actually broadcasts a
 * change (roughly once per percentage point), so there's no polling loop
 * running in the background the way the old dashboard telemetry did before
 * that was fixed.
 */
@Composable
fun BatteryIndicator(tint: Color) {
    val context = LocalContext.current
    var percent by remember { mutableStateOf<Int?>(null) }

    DisposableEffect(Unit) {
        val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
                val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
                if (level >= 0 && scale > 0) {
                    percent = (level * 100) / scale
                }
            }
        }
        // ContextCompat.registerReceiver (not the raw Context method) is
        // required here: API 33+ throws a SecurityException at runtime if a
        // dynamically-registered receiver doesn't explicitly declare
        // exported/not-exported, and this app's targetSdk is well past that.
        val sticky = ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        // registerReceiver returns the last sticky broadcast immediately for
        // this action, so the value is available on first composition rather
        // than waiting for the next real battery change.
        sticky?.let { receiver.onReceive(context, it) }
        onDispose { context.unregisterReceiver(receiver) }
    }

    percent?.let {
        Text("$it%", fontSize = 12.sp, color = tint, fontWeight = FontWeight.Medium)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MessageActionSheet(
    message: ChatMessage,
    isImageFailure: Boolean,
    isTextFailure: Boolean,
    isBusy: Boolean,
    onDismiss: () -> Unit,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onRegenerate: () -> Unit,
    onEdit: () -> Unit,
    onBranch: () -> Unit,
    onRetryImage: () -> Unit,
    onRetryText: () -> Unit,
    onSelectMultiple: () -> Unit,
    onSaveToMemory: () -> Unit
) {
    val tokens = SurgeTheme.tokens
    val haptics = Haptics.remember()
    val isUser = message.role == "user"

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(tokens.surface)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                if (isUser) "Your message" else "Surge's reply",
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = tokens.textPrimary
            )
            Text(
                message.text,
                fontSize = 12.sp,
                color = tokens.textSecondary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(bottom = 6.dp)
            )
            HorizontalDivider(color = tokens.border)

            MessageSheetAction(Icons.Default.ContentCopy, "Copy", tokens) { haptics.tick(); onCopy() }
            MessageSheetAction(Icons.Default.Share, "Share", tokens) { haptics.tick(); onShare() }
            when {
                isImageFailure -> MessageSheetAction(Icons.Default.Refresh, "Try generating image again", tokens) { haptics.tick(); onRetryImage() }
                isTextFailure -> MessageSheetAction(Icons.Default.Refresh, "Retry reply", tokens) { haptics.tick(); onRetryText() }
                else -> MessageSheetAction(
                    Icons.Default.Refresh,
                    if (isUser) "Resend" else "Regenerate alternative",
                    tokens,
                    enabled = !isBusy
                ) { haptics.tick(); onRegenerate() }
            }
            if (isUser) {
                MessageSheetAction(Icons.Default.Edit, "Edit message", tokens, enabled = !isBusy) { haptics.tick(); onEdit() }
            }
            MessageSheetAction(Icons.AutoMirrored.Filled.CallSplit, "Continue from here", tokens, enabled = !isBusy) { haptics.tick(); onBranch() }
            MessageSheetAction(Icons.Default.CheckCircle, "Select messages", tokens) { haptics.tick(); onSelectMultiple() }
            MessageSheetAction(Icons.Default.BookmarkBorder, "Save to memory", tokens) { haptics.tick(); onSaveToMemory() }
        }
    }
}

@Composable
private fun MessageSheetAction(
    icon: ImageVector,
    label: String,
    tokens: com.example.ui.theme.ThemePack,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = if (enabled) tokens.textSecondary else tokens.textMuted, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(12.dp))
        Text(label, fontSize = 14.sp, color = if (enabled) tokens.textPrimary else tokens.textMuted)
        if (!enabled) {
            Spacer(Modifier.weight(1f))
            Text("Busy", fontSize = 11.sp, color = tokens.textMuted)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ChatMessageItem(
    message: ChatMessage,
    accentColor: Color,
    selectionMode: Boolean = false,
    isSelected: Boolean = false,
    onToggleSelect: () -> Unit = {},
    onLongClick: () -> Unit,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onRegenerate: () -> Unit,
    onSpeak: () -> Unit = {},
    providerError: SurgeViewModel.ProviderErrorInfo? = null,
    onSwitchProvider: () -> Unit = {},
    onRetryText: () -> Unit,
    onRetryImage: () -> Unit,
    onSaveImage: (File) -> Unit,
    onShareImage: (File) -> Unit,
    onOpenImage: (File) -> Unit,
    modifier: Modifier = Modifier
) {
    val isUser = message.role == "user"
    val alignment = if (isUser) Alignment.End else Alignment.Start
    val tokens = SurgeTheme.tokens
    val isImageFailure = !isUser && message.text == SurgeViewModel.IMAGE_GEN_FAILURE_TEXT
    val isTextFailure = !isUser && message.text == SurgeViewModel.TEXT_FAILURE_TEXT

    // Selection mode swaps the tap target from "do nothing" to "toggle this
    // message", and a leading checkmark/circle shows the current state for
    // both roles (leftmost, like every mainstream messenger).
    Row(
        modifier = modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.Top
    ) {
        if (selectionMode) {
            Box(modifier = Modifier.width(26.dp).padding(top = 12.dp), contentAlignment = Alignment.Center) {
                if (isSelected) {
                    Icon(Icons.Default.CheckCircle, contentDescription = "Deselect message", tint = accentColor, modifier = Modifier.size(18.dp))
                } else {
                    Icon(Icons.Outlined.RadioButtonUnchecked, contentDescription = "Select message", tint = tokens.textMuted, modifier = Modifier.size(18.dp))
                }
            }
            Spacer(modifier = Modifier.width(2.dp))
        }
        Column(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            horizontalAlignment = alignment
        ) {
            // Role labels ("OPERATOR"/"SURGE.AI") removed \u2014 the bubble/no-bubble
            // distinction below is enough to tell the two apart, the same way a
            // normal messaging app doesn't caption every bubble with "ME"/"THEM".
            if (isUser) {
                // User messages: a subtle, rounded bubble tinted with the active
                // theme pack \u2014 not a heavy neon-bordered box. While selected
                // the bubble tints deeper so the choice is visible at a glance.
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.85f)
                        .background(
                            if (selectionMode && isSelected) Brush.linearGradient(
                                listOf(
                                    accentColor.copy(alpha = 0.24f),
                                    accentColor.copy(alpha = 0.16f)
                                )
                            )
                            else Brush.linearGradient(
                                listOf(
                                    tokens.accent.copy(alpha = 0.16f),
                                    tokens.accent.copy(alpha = 0.055f)
                                )
                            ),
                            RoundedCornerShape(20.dp)
                        )
                        .glassSurface(
                            cornerRadius = 20.dp,
                            accent = if (selectionMode && isSelected) accentColor else Color.Transparent,
                            strength = 0.9f,
                            shadowElevation = 10.dp,
                            // Bubble body: the ambient glow and the messages
                            // behind can no longer show through the reply text.
                            base = tokens.surface.copy(alpha = 0.72f)
                        )
                        .combinedClickable(
                            onClick = { if (selectionMode) onToggleSelect() },
                            onLongClick = onLongClick
                        )
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    Column {
                        MarkdownText(text = message.text, textColor = tokens.textPrimary)
                        if (message.imagePath != null) {
                            Spacer(modifier = Modifier.height(8.dp))
                            val userImageFile = File(message.imagePath)
                            AsyncImage(
                                model = userImageFile,
                                contentDescription = null,
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onOpenImage(userImageFile) }
                            )
                        }
                        if (message.filePath != null) {
                            Spacer(modifier = Modifier.height(8.dp))
                            AttachedFileChip(fileName = message.filePath, tint = tokens.textPrimary)
                        }
                    }
                }
                MessageActionRow(isUser = true, onCopy = onCopy, onShare = onShare, onRegenerate = onRegenerate, tint = tokens.textMuted)
            } else {
                // AI messages: no surrounding box at all \u2014 open text directly on
                // the page background, like a modern chat assistant rather than a
                // walled-off "system output" panel.
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .combinedClickable(
                            onClick = { if (selectionMode) onToggleSelect() },
                            onLongClick = onLongClick
                        )
                        .padding(horizontal = 2.dp)
                ) {
                    MarkdownText(text = message.text, textColor = tokens.textPrimary)

                    // Failed text replies keep the message in place (never
                    // silently drop it) and offer an explicit Retry right where
                    // the answer is — matching the image-failure pattern below.
                    if (isTextFailure) {
                        Spacer(modifier = Modifier.height(6.dp))
                        TextButton(onClick = onRetryText, contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp)) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(14.dp), tint = accentColor)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Retry", fontSize = 13.sp, color = accentColor, fontWeight = FontWeight.Medium)
                        }
                        // Structured provider error: which provider failed and
                        // why, with retry / switch-provider / details actions.
                        // Stays collapsed to one compact card so failures never
                        // dominate the thread.
                        if (providerError != null) {
                            Spacer(modifier = Modifier.height(4.dp))
                            ProviderErrorCard(
                                error = providerError,
                                onRetry = onRetryText,
                                onSwitchProvider = onSwitchProvider,
                                accentColor = accentColor
                            )
                        }
                    }

                    // Image generation failures show up right where the picture
                    // would have appeared, with a plain "Try again" \u2014 not a
                    // notification, popup, or technical error screen.
                    if (isImageFailure) {
                        Spacer(modifier = Modifier.height(6.dp))
                        TextButton(onClick = onRetryImage, contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp)) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(14.dp), tint = accentColor)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Try again", fontSize = 13.sp, color = accentColor, fontWeight = FontWeight.Medium)
                        }
                    }

                    if (message.imagePath != null) {
                        Spacer(modifier = Modifier.height(8.dp))
                        val imageFile = File(message.imagePath)
                        AsyncImage(
                            model = imageFile,
                            contentDescription = null,
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onOpenImage(imageFile) }
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            IconButton(onClick = { onSaveImage(imageFile) }, modifier = Modifier.size(30.dp)) {
                                Icon(Icons.Default.Download, contentDescription = "Save picture", modifier = Modifier.size(16.dp), tint = tokens.textMuted)
                            }
                            IconButton(onClick = { onShareImage(imageFile) }, modifier = Modifier.size(30.dp)) {
                                Icon(Icons.Default.Share, contentDescription = "Share picture", modifier = Modifier.size(16.dp), tint = tokens.textMuted)
                            }
                        }
                    }

                    if (!message.sources.isNullOrBlank()) {
                        SourcesRow(sourcesJson = message.sources, accentColor = accentColor)
                    }

                    if (!isImageFailure && !isTextFailure) {
                        MessageActionRow(isUser = false, onCopy = onCopy, onShare = onShare, onRegenerate = onRegenerate, onSpeak = onSpeak, tint = tokens.textMuted)
                    }
                }
            }
        }
    }
}

@Composable
private fun MessageActionRow(isUser: Boolean,     onCopy: () -> Unit,
    onShare: () -> Unit,
    onRegenerate: () -> Unit,
    onSpeak: () -> Unit = {}, tint: Color) {
    // Inline actions stay to Copy (primary) and Regenerate. Everything else
    // \u2014 share, edit, branch, select \u2014 lives behind the long-press More
    // sheet, so the everyday actions don't compete with the reply itself.
    Row(
        modifier = Modifier.padding(top = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        IconButton(onClick = onCopy, modifier = Modifier.size(28.dp)) {
            Icon(Icons.Default.ContentCopy, contentDescription = "Copy", modifier = Modifier.size(14.dp), tint = tint)
        }
        IconButton(onClick = onRegenerate, modifier = Modifier.size(28.dp)) {
            Icon(Icons.Default.Refresh, contentDescription = if (isUser) "Resend" else "Regenerate", modifier = Modifier.size(14.dp), tint = tint)
        }
        if (!isUser) {
            IconButton(onClick = onSpeak, modifier = Modifier.size(28.dp)) {
                Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = "Read aloud", modifier = Modifier.size(14.dp), tint = tint)
            }
        }
    }
}

/**
 * Structured provider-failure card shown under a failed reply: which provider
 * failed and why, with Retry, Try-another-provider, and collapsible technical
 * details. Compact by default so failures inform without dominating.
 */
@Composable
private fun ProviderErrorCard(
    error: SurgeViewModel.ProviderErrorInfo,
    onRetry: () -> Unit,
    onSwitchProvider: () -> Unit,
    accentColor: Color
) {
    val tokens = SurgeTheme.tokens
    var detailsOpen by remember { mutableStateOf(false) }
    val shortProvider = error.provider.replace("Google ", "").replace("Anthropic ", "")
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(tokens.surfaceVariant)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.CloudOff, contentDescription = null, modifier = Modifier.size(16.dp), tint = tokens.textSecondary)
            Spacer(modifier = Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text("Surge couldn't complete this request.", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = tokens.textPrimary)
                Text("$shortProvider — ${error.kindLabel}", fontSize = 12.sp, color = tokens.textSecondary)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = onRetry, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(14.dp), tint = accentColor)
                Spacer(modifier = Modifier.width(4.dp))
                Text("Retry", fontSize = 13.sp, color = accentColor, fontWeight = FontWeight.Medium)
            }
            TextButton(onClick = onSwitchProvider, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
                Icon(Icons.Default.SwapHoriz, contentDescription = null, modifier = Modifier.size(14.dp), tint = accentColor)
                Spacer(modifier = Modifier.width(4.dp))
                Text("Try another provider", fontSize = 13.sp, color = accentColor, fontWeight = FontWeight.Medium)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val clipboardManager = LocalClipboardManager.current
            val context = LocalContext.current
            TextButton(
                onClick = {
                    clipboardManager.setText(
                        AnnotatedString("$shortProvider \u00b7 ${error.kindLabel}${error.detail?.let { ": $it" } ?: ""}")
                    )
                    Toast.makeText(context, "Error details copied", Toast.LENGTH_SHORT).show()
                },
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
            ) {
                Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(13.dp), tint = tokens.textMuted)
                Spacer(modifier = Modifier.width(4.dp))
                Text("Copy error details", fontSize = 12.sp, color = tokens.textMuted)
            }
        }
        if (!error.detail.isNullOrBlank()) {
            TextButton(onClick = { detailsOpen = !detailsOpen }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                Text(if (detailsOpen) "Hide details" else "View details", fontSize = 12.sp, color = tokens.textMuted)
            }
            if (detailsOpen) {
                Text(error.detail, fontSize = 12.sp, color = tokens.textMuted, fontFamily = FontFamily.Monospace)
            }
        }
    }
}

@Composable
fun AttachedFileChip(fileName: String, tint: Color) {
    val tokens = SurgeTheme.tokens
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(tokens.surfaceVariant)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Default.Description, contentDescription = null, modifier = Modifier.size(16.dp), tint = tokens.accent)
        Spacer(modifier = Modifier.width(8.dp))
        Text(fileName, fontSize = 12.sp, color = tint, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun SourcesRow(sourcesJson: String, accentColor: Color) {
    val context = LocalContext.current
    val parsedSources = remember(sourcesJson) {
        try {
            val arr = JSONArray(sourcesJson)
            (0 until arr.length()).mapNotNull { i ->
                val obj = arr.optJSONObject(i) ?: return@mapNotNull null
                val url = obj.optString("url", "")
                if (url.isBlank()) null else Pair(obj.optString("title", url), url)
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    if (parsedSources.isEmpty()) return

    Column(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Text("Sources", fontSize = 11.sp, fontWeight = FontWeight.Medium, color = accentColor.copy(0.8f))
        Spacer(modifier = Modifier.height(4.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(parsedSources) { (title, url) ->
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(accentColor.copy(alpha = 0.08f))
                        .border(1.dp, accentColor.copy(alpha = 0.25f), RoundedCornerShape(8.dp))
                        .clickable { openExternalLink(context, url) }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.Link, contentDescription = null, modifier = Modifier.size(12.dp), tint = accentColor)
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(title, fontSize = 10.sp, color = SurgeTheme.tokens.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 160.dp))
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun InputTray(
    inputState: String,
    onInputChange: (String) -> Unit,
    onSend: () -> Unit,
    onMicPress: () -> Unit,
    onMicLongPress: () -> Unit = {},
    onStopVoice: () -> Unit,
    isListening: Boolean,
    listeningText: String,
    keepListening: Boolean = false,
    isLoading: Boolean,
    pendingImagePath: String?,
    pendingDocName: String?,
    isPreparingAttachment: Boolean,
    onClearAttachment: () -> Unit,
    toolsOpen: Boolean = false,
    onOpenTools: () -> Unit = {},
    isTemporary: Boolean = false,
    onTempToggle: () -> Unit = {},
    offlineNotice: String? = null,
    onRetryOffline: () -> Unit = {},
    isGeneratingImage: Boolean = false,
    onStop: () -> Unit = {},
    onOpenModelPicker: () -> Unit = {},
    modelLabel: String = "",
    currentMode: SurgeMode = SurgeMode.AUTO
) {
    val tokens = SurgeTheme.tokens
    val haptics = Haptics.remember()
    val hasAttachment = pendingImagePath != null || pendingDocName != null || isPreparingAttachment
    val busy = isLoading || isGeneratingImage
    var composerFocused by remember { mutableStateOf(false) }

    if (isListening) {
        ListeningRadarOverlay(
            text = listeningText,
            keepListening = keepListening,
            onStop = onStopVoice
        )
        return
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        // A single honest status line while a picture is being made. It sits
        // in its own glass chip above the composer so it never moves the
        // composer itself.
        AnimatedVisibility(visible = isGeneratingImage, enter = fadeIn(), exit = fadeOut()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
                    .glassSurface(cornerRadius = 16.dp, accent = tokens.accent, shadowElevation = 6.dp)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 1.8.dp, color = tokens.accent)
                Spacer(Modifier.width(10.dp))
                Text("Creating your picture…", fontSize = 12.sp, color = tokens.accent, modifier = Modifier.weight(1f))
                IconButton(onClick = onStop, modifier = Modifier.size(26.dp)) {
                    Icon(Icons.Default.Stop, contentDescription = "Stop creating picture", tint = tokens.accent, modifier = Modifier.size(16.dp))
                }
            }
        }

        if (offlineNotice != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
                    .glassSurface(cornerRadius = 16.dp, accent = tokens.danger, shadowElevation = 6.dp)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(tokens.danger))
                Spacer(Modifier.width(9.dp))
                Text(offlineNotice, fontSize = 12.sp, color = tokens.textSecondary, modifier = Modifier.weight(1f))
                TextButton(onClick = onRetryOffline, contentPadding = PaddingValues(horizontal = 8.dp)) {
                    Text("Retry", fontSize = 12.sp, color = tokens.accent, fontWeight = FontWeight.Medium)
                }
            }
        }

        // Attachment preview. Stays a compact glass chip; once the message is
        // sent the attachment renders naturally inside the user bubble.
        if (hasAttachment) {
            Row(
                modifier = Modifier
                    .padding(bottom = 8.dp)
                    .glassSurface(cornerRadius = 16.dp, accent = tokens.accent, shadowElevation = 6.dp)
                    .padding(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (isPreparingAttachment) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 1.8.dp, color = tokens.accent)
                    Text("Preparing…", fontSize = 12.sp, color = tokens.textSecondary)
                } else if (pendingImagePath != null) {
                    AsyncImage(
                        model = File(pendingImagePath),
                        contentDescription = "Attached picture",
                        modifier = Modifier.size(38.dp).clip(RoundedCornerShape(10.dp)),
                        contentScale = ContentScale.Crop
                    )
                    Text("Picture attached", fontSize = 12.sp, color = tokens.textSecondary)
                } else if (pendingDocName != null) {
                    Box(
                        modifier = Modifier.size(30.dp).clip(RoundedCornerShape(9.dp)).background(tokens.accent.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.Description, contentDescription = null, modifier = Modifier.size(16.dp), tint = tokens.accent)
                    }
                    Text(pendingDocName, fontSize = 12.sp, color = tokens.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 190.dp))
                }
                Spacer(Modifier.weight(1f))
                IconButton(onClick = onClearAttachment, modifier = Modifier.size(24.dp)) {
                    Icon(Icons.Default.Close, contentDescription = "Remove attachment", modifier = Modifier.size(14.dp), tint = tokens.textMuted)
                }
            }
        }

        // The composer: one floating glass capsule between two circular
        // controls. Tapping [+] opens an overlay sheet (see ChatScreen), not an
        // inline expansion — so the keyboard's presence can never collapse the
        // conversation into a blank screen.
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 6.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            GlassIconButton(
                icon = if (toolsOpen) Icons.Default.Close else Icons.Default.Add,
                contentDescription = if (toolsOpen) "Close menu" else "Attach, create and tools",
                onClick = { haptics.tick(); onOpenTools() },
                size = 46.dp,
                active = toolsOpen,
                accent = tokens.accent
            )

            Box(
                modifier = Modifier
                    .weight(1f)
                    .then(
                        if (composerFocused)
                            Modifier.softGlow(tokens.accent, brightness = 0.13f, radiusFactor = 1.35f)
                        else Modifier
                    )
                    .glassSurface(cornerRadius = 26.dp, accent = tokens.accent, shadowElevation = 14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .clickable { onOpenModelPicker() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = currentMode.icon,
                            contentDescription = "Surge Intelligence",
                            tint = if (composerFocused) tokens.accent else tokens.textMuted,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                    Spacer(Modifier.width(2.dp))
                    OutlinedTextField(
                        value = inputState,
                        onValueChange = onInputChange,
                        modifier = Modifier
                            .weight(1f)
                            .onFocusChanged { composerFocused = it.isFocused },
                        placeholder = { Text("Message Surge", fontSize = 14.sp, color = tokens.textMuted) },
                        shape = RoundedCornerShape(24.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                            disabledContainerColor = Color.Transparent,
                            focusedBorderColor = Color.Transparent,
                            unfocusedBorderColor = Color.Transparent,
                            disabledBorderColor = Color.Transparent,
                            cursorColor = tokens.accent
                        ),
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = tokens.textPrimary),
                        maxLines = 4
                    )
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .combinedClickable(
                                onClick = { haptics.tick(); onMicPress() },
                                onLongClick = { haptics.confirm(); onMicLongPress() }
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Default.Mic,
                            contentDescription = "Voice",
                            tint = if (isTemporary) tokens.accent else tokens.textSecondary,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }
            }

            if (busy) {
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(CircleShape)
                        .background(tokens.danger.copy(alpha = 0.92f))
                        .clickable { haptics.confirm(); onStop() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.Stop, contentDescription = "Stop generating", tint = Color.White, modifier = Modifier.size(20.dp))
                }
            } else {
                val canSend = (inputState.isNotBlank() || hasAttachment) && !isPreparingAttachment
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(CircleShape)
                        .background(
                            if (canSend) {
                                Brush.linearGradient(listOf(tokens.accent, tokens.accent.copy(alpha = 0.72f)))
                            } else {
                                Brush.linearGradient(
                                    listOf(Color.White.copy(alpha = 0.055f), Color.White.copy(alpha = 0.02f))
                                )
                            }
                        )
                        .border(
                            1.dp,
                            if (canSend) Color.White.copy(alpha = 0.18f) else Color.White.copy(alpha = 0.06f),
                            CircleShape
                        )
                        .clickable(enabled = canSend) { haptics.confirm(); onSend() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.Send,
                        contentDescription = "Send",
                        tint = if (canSend) tokens.onAccent else tokens.textMuted,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        // Temporary-chat indicator: a quiet pill so the state is visible, and
        // tappable to leave it.
        if (isTemporary) {
            Row(
                modifier = Modifier
                    .padding(bottom = 4.dp)
                    .clip(CircleShape)
                    .background(tokens.accent.copy(alpha = 0.12f))
                    .border(1.dp, tokens.accent.copy(alpha = 0.28f), CircleShape)
                    .clickable { onTempToggle() }
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(Icons.Default.VisibilityOff, contentDescription = null, tint = tokens.accent, modifier = Modifier.size(12.dp))
                Text("Temporary chat — not saved", fontSize = 10.sp, fontWeight = FontWeight.Medium, color = tokens.accent)
            }
        }
    }
}

@Composable
private fun TrayAction(
    accent: Color,
    textPrimary: Color,
    textSecondary: Color,
    icon: ImageVector,
    label: String,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(6.dp)
    ) {
        Box(modifier = Modifier.size(40.dp).clip(CircleShape).background(accent), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = label, tint = textPrimary, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.height(4.dp))
        Text(label, fontSize = 11.sp, color = textSecondary)
    }
}

@Composable
private fun ToolGroupHeader(label: String) {
    Text(label.uppercase(), fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = SurgeTheme.tokens.textMuted, letterSpacing = 0.4.sp)
}

/**
 * Compact tool tile for the Tools panel's Create / Search / Voice group. Reads
 * as a single "compound" unit \u2014 soft-tinted square, title, supporting
 * action label \u2014 instead of another plain circle, so the grouped panel
 * scans quickly. `active` tints the tile (used by the canonical Web Search
 * toggle whose full-width twin in the Intelligence selector drives the same
 * switch).
 */
@Composable
private fun RowScope.MiniToolTile(
    accent: Color,
    textPrimary: Color,
    textSecondary: Color,
    icon: ImageVector,
    label: String,
    onClick: () -> Unit
) {
    val tokens = SurgeTheme.tokens
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .weight(1f)
            .clip(RoundedCornerShape(10.dp))
            .background(tokens.surface)
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp)
    ) {
        Box(modifier = Modifier.size(30.dp).clip(CircleShape).background(tokens.surfaceVariant), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = label, tint = textSecondary, modifier = Modifier.size(16.dp))
        }
        Spacer(Modifier.height(4.dp))
        Text(label, fontSize = 9.sp, color = textPrimary, maxLines = 1)
    }
}

/**
 * A real markdown renderer, replacing the previous version that only handled
 * "#" headings (crudely stripped, not styled) and printed everything else as
 * literal text \u2014 so **bold**, *italic*, lists, links, code, quotes, and
 * tables all showed up as raw markdown characters instead of being rendered.
 *
 * Block-level constructs (headings, lists, code fences, quotes, tables) are
 * parsed line-by-line; inline formatting (bold/italic/code/links) is handled
 * per line via buildAnnotatedString.
 *
 * The regexes below are hoisted to top-level constants rather than allocated
 * inside the composable: while a reply is streaming, this function reruns on
 * every word (every ~20ms) for the one message that's typing, and recompiling
 * the same five regex patterns on every one of those frames was pure wasted
 * work at exactly the moment the UI needs to stay responsive.
 */
private val TABLE_SEPARATOR_REGEX = Regex("[-:| ]")
private val ORDERED_LIST_REGEX = Regex("^\\d+\\.\\s")
private val ORDERED_LIST_MARKER_REGEX = Regex("^\\d+\\.")
// Inline math: an opening $ must not be followed by a digit, so prices like
// $5 never start a math span (the closing $ still just needs a partner).
// Strikethrough (~~) lives last so existing group indices stay stable.
private val INLINE_FORMAT_REGEX = Regex("(\\*\\*(.+?)\\*\\*)|(__(.+?)__)|(\\*(.+?)\\*)|(_(.+?)_)|(`(.+?)`)|(\\[(.+?)\\]\\((.+?)\\))|(\\$(?!\\$)(?!\\d)([^\\n$]+?)\\$(?!\\$))|(~~(.+?)~~)")

// Block math: a whole line wrapped as $$...$$
private val BLOCK_MATH_REGEX = Regex("^\\$\\$(.+?)\\$\\$$")

// Horizontal rule: a line of only dashes.
private val HR_REGEX = Regex("^-{3,}$")

/** Centered serif math block shared by single-line and multi-line $$ equations. */
@Composable
private fun MathBlock(mathContent: String, accent: Color, onLink: (String) -> Unit) {
    val tokens = SurgeTheme.tokens
    Box(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(tokens.surfaceVariant).padding(10.dp)
    ) {
        Text(
            text = MathTypesetter.format(mathContent),
            color = tokens.textPrimary,
            fontFamily = FontFamily.Serif,
            fontStyle = FontStyle.Italic,
            fontSize = 15.sp,
            lineHeight = 22.sp,
            modifier = Modifier.fillMaxWidth(),
            textAlign = TextAlign.Center
        )
    }
}

/** Opens a URL in the system browser, with a quiet fallback if nothing can
 * handle it (no browser, no intent resolver, malformed link). */
private fun openExternalLink(context: Context, url: String) {
    val uri = try {
        url.toUri()
    } catch (e: Exception) {
        null
    }
    if (uri == null) {
        Toast.makeText(context, "Couldn't open link", Toast.LENGTH_SHORT).show()
        return
    }
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, uri))
    } catch (e: Exception) {
        Toast.makeText(context, "Couldn't open link", Toast.LENGTH_SHORT).show()
    }
}

@Composable
fun MarkdownText(text: String, textColor: Color) {
    val tokens = SurgeTheme.tokens
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    val accent = tokens.accent
    val openLink: (String) -> Unit = { url -> openExternalLink(context, url) }
    val lines = remember(text) { text.split("\n") }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        var i = 0
        var listIndex = 0
        while (i < lines.size) {
            val line = lines[i]
            val trimmed = line.trim()

            when {
                // Fenced code block: ```lang ... ``` — language label when the
                // fence names one, copy button, horizontal scroll for long lines.
                trimmed.startsWith("```") -> {
                    val language = trimmed.removePrefix("```").trim().takeIf { it.isNotBlank() }
                    val codeLines = mutableListOf<String>()
                    i++
                    while (i < lines.size && !lines[i].trim().startsWith("```")) {
                        codeLines.add(lines[i])
                        i++
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(tokens.surfaceVariant)
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = language ?: "code",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = tokens.textMuted
                            )
                            IconButton(
                                onClick = {
                                    clipboardManager.setText(AnnotatedString(codeLines.joinToString("\n")))
                                    Toast.makeText(context, "Code copied", Toast.LENGTH_SHORT).show()
                                },
                                modifier = Modifier.size(24.dp)
                            ) {
                                Icon(Icons.Default.ContentCopy, contentDescription = "Copy code", modifier = Modifier.size(13.dp), tint = tokens.textMuted)
                            }
                        }
                        Text(
                            text = codeLines.joinToString("\n"),
                            color = tokens.textPrimary,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 13.sp,
                            lineHeight = 19.sp,
                            softWrap = false,
                            modifier = Modifier.horizontalScroll(rememberScrollState())
                        )
                    }
                }

                // LaTeX / math block: a line (or short range) wrapped in
                // $$...$$ is rendered as a distinct, centered math block rather
                // than showing the literal dollar delimiters.
                // Display math. Three shapes are accepted, all rendered through
                // MathTypesetter so nothing reaches the screen as raw LaTeX:
                //   $$\frac{a}{b}$$            (one line)
                //   $$  ...opening          $$
                //   ...equation lines...    $$   (delimiters on their own lines)
                // While a response streams, the closing $$ may not have arrived
                // yet. Collecting to end-of-message and typesetting what we have
                // keeps the equation readable on every frame instead of briefly
                // painting dollar signs and backslashes; the completed text
                // re-renders identically once the closing delimiter lands.
                trimmed.startsWith("$$") -> {
                    val singleLine = BLOCK_MATH_REGEX.find(trimmed)
                    if (singleLine != null) {
                        MathBlock(singleLine.groupValues[1], accent, openLink)
                    } else {
                        val collected = mutableListOf<String>()
                        val opening = trimmed.removePrefix("$$")
                        if (opening.isNotBlank() && !opening.endsWith("$$")) collected.add(opening)
                        var j = i + 1
                        var closed = false
                        while (j < lines.size) {
                            val candidate = lines[j].trim()
                            if (candidate.endsWith("$$")) {
                                val tail = candidate.removeSuffix("$$").trim()
                                if (tail.isNotEmpty()) collected.add(tail)
                                closed = true
                                j++
                                break
                            }
                            collected.add(lines[j])
                            j++
                        }
                        MathBlock(collected.joinToString("\n"), accent, openLink)
                        // Unclosed (still streaming): the rest of the message is
                        // this equation, so consume it rather than re-parsing
                        // equation lines as prose on the next pass.
                        i = if (closed) j - 1 else lines.size
                    }
                }

                // Headings: #, ##, ###
                trimmed.startsWith("#") -> {
                    val level = trimmed.takeWhile { it == '#' }.length.coerceIn(1, 3)
                    val headingText = trimmed.trimStart('#').trim()
                    Text(
                        text = renderInline(headingText, textColor, accent, openLink),
                        color = textColor,
                        fontSize = when (level) { 1 -> 20.sp; 2 -> 18.sp; else -> 16.sp },
                        fontWeight = FontWeight.SemiBold,
                        lineHeight = when (level) { 1 -> 26.sp; 2 -> 24.sp; else -> 22.sp }
                    )
                }

                // Blockquote: > text
                trimmed.startsWith(">") -> {
                    val quoteLines = mutableListOf(trimmed.removePrefix(">").trim())
                    i++
                    while (i < lines.size && lines[i].trim().startsWith(">")) {
                        quoteLines.add(lines[i].trim().removePrefix(">").trim())
                        i++
                    }
                    i-- // compensate for the outer i++ below
                    Row(modifier = Modifier.fillMaxWidth()) {
                        Box(modifier = Modifier.width(3.dp).background(tokens.border))
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = renderInline(quoteLines.joinToString(" "), tokens.textSecondary, accent, openLink),
                            color = tokens.textSecondary,
                            fontSize = 14.sp,
                            lineHeight = 20.sp
                        )
                    }
                }

                // Simple pipe table: header row, separator row, data rows
                trimmed.startsWith("|") && i + 1 < lines.size && lines[i + 1].trim().let { it.startsWith("|") && TABLE_SEPARATOR_REGEX.replace(it, "").isEmpty() } -> {
                    val headerCells = trimmed.trim('|').split("|").map { it.trim() }
                    i += 2 // skip header + separator
                    val rows = mutableListOf<List<String>>()
                    while (i < lines.size && lines[i].trim().startsWith("|")) {
                        rows.add(lines[i].trim().trim('|').split("|").map { it.trim() })
                        i++
                    }
                    i-- // compensate for outer i++
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .border(1.dp, tokens.border, RoundedCornerShape(8.dp))
                    ) {
                        Row(modifier = Modifier.fillMaxWidth().background(tokens.surfaceVariant).padding(8.dp)) {
                            headerCells.forEach { cell ->
                                Text(
                                    text = renderInline(cell, textColor, accent, openLink),
                                    color = textColor,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 12.sp,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                        rows.forEach { row ->
                            Row(modifier = Modifier.fillMaxWidth().padding(8.dp)) {
                                row.forEach { cell ->
                                    Text(
                                        text = renderInline(cell, tokens.textSecondary, accent, openLink),
                                        color = tokens.textSecondary,
                                        fontSize = 12.sp,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }
                }

                // Horizontal rule: a line of only dashes.
                HR_REGEX.matches(trimmed) -> {
                    HorizontalDivider(
                        color = tokens.border,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                    )
                }

                // Checklist: - [ ] / - [x] render with a box glyph; the state
                // letter itself is display, not an interactive toggle.
                (trimmed.startsWith("- [ ] ") || trimmed.startsWith("- [x] ") || trimmed.startsWith("- [X] ")) -> {
                    val checked = trimmed[3] == 'x' || trimmed[3] == 'X'
                    val itemText = trimmed.drop(6)
                    Row(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            if (checked) "☑" else "☐",
                            color = if (checked) accent else tokens.textSecondary,
                            fontSize = 14.sp,
                            modifier = Modifier.padding(end = 8.dp)
                        )
                        Text(text = renderInline(itemText, textColor, accent, openLink), color = textColor, fontSize = 14.sp, lineHeight = 20.sp)
                    }
                }

                // Bullet list: - item / * item
                trimmed.startsWith("- ") || trimmed.startsWith("* ") -> {
                    Row(modifier = Modifier.fillMaxWidth()) {
                        Text("\u2022", color = tokens.textSecondary, fontSize = 14.sp, modifier = Modifier.padding(end = 8.dp))
                        Text(text = renderInline(trimmed.drop(2), textColor, accent, openLink), color = textColor, fontSize = 14.sp, lineHeight = 20.sp)
                    }
                }

                // Numbered list: 1. item
                ORDERED_LIST_REGEX.containsMatchIn(trimmed) -> {
                    val marker = ORDERED_LIST_MARKER_REGEX.find(trimmed)?.value ?: "\u2022"
                    val rest = trimmed.replaceFirst(ORDERED_LIST_REGEX, "")
                    Row(modifier = Modifier.fillMaxWidth()) {
                        Text(marker, color = tokens.textSecondary, fontSize = 14.sp, modifier = Modifier.padding(end = 8.dp))
                        Text(text = renderInline(rest, textColor, accent, openLink), color = textColor, fontSize = 14.sp, lineHeight = 20.sp)
                    }
                }

                trimmed.isBlank() -> { /* blank line just adds the spacing already applied via Arrangement.spacedBy */ }

                else -> {
                    Text(text = renderInline(line, textColor, accent, openLink), color = textColor, fontSize = 15.sp, lineHeight = 22.sp)
                }
            }
            i++
        }
    }
}

/** Inline formatting: **bold**, *italic*, `code`, [text](url). Links are
 * rendered in the accent color and are tappable \u2014 tapping opens the URL in
 * the system browser. */
@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
/**
 * `\( ... \)` is MathJax's other inline delimiter and models emit it freely.
 * Rewriting the two-char delimiters lets the existing inline-math token handle
 * it, so both styles share one code path and one typesetter.
 */
private fun normalizeInlineMath(raw: String): String =
    if (!raw.contains("\\(") && !raw.contains("\\)")) raw
    else raw.replace("\\(", "$").replace("\\)", "$")

private fun renderInline(raw: String, baseColor: Color, accent: Color, onLink: (String) -> Unit): AnnotatedString = buildAnnotatedString {
    val builder = this
    // Token regex covers, in priority order: bold, italic, inline code, links.
    val pattern = INLINE_FORMAT_REGEX
    var lastEnd = 0
    val source = normalizeInlineMath(raw)
    for (match in pattern.findAll(source)) {
        if (match.range.first > lastEnd) append(source.substring(lastEnd, match.range.first))
        when {
            match.groupValues[1].isNotEmpty() -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(match.groupValues[2]) }
            match.groupValues[3].isNotEmpty() -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(match.groupValues[4]) }
            match.groupValues[5].isNotEmpty() -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(match.groupValues[6]) }
            match.groupValues[7].isNotEmpty() -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(match.groupValues[8]) }
            match.groupValues[9].isNotEmpty() -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = baseColor.copy(alpha = 0.12f))) { append(match.groupValues[10]) }
            match.groupValues[11].isNotEmpty() -> {
                val linkText = match.groupValues[12]
                val url = match.groupValues[13]
                val start = length
                append(linkText)
                val end = length
                builder.addLink(
                    LinkAnnotation.Clickable(
                        tag = url,
                        styles = TextLinkStyles(
                            SpanStyle(color = accent, textDecoration = TextDecoration.Underline),
                            SpanStyle(color = accent.copy(alpha = 0.7f))
                        ),
                        linkInteractionListener = { onLink(url) }
                    ),
                    start,
                    end
                )
            }
            match.groupValues[14].isNotEmpty() -> withStyle(
                SpanStyle(
                    fontFamily = FontFamily.Serif,
                    fontStyle = FontStyle.Italic,
                    color = accent
                )
            ) { append(MathTypesetter.format(match.groupValues[15])) }
            match.groupValues[16].isNotEmpty() -> withStyle(
                SpanStyle(textDecoration = TextDecoration.LineThrough)
            ) { append(match.groupValues[17]) }
        }
        lastEnd = match.range.last + 1
    }
    if (lastEnd < source.length) append(source.substring(lastEnd))
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ChatSidebarPanel(
    viewModel: SurgeViewModel,
    currentConvId: Int?,
    onSelectConv: (Int) -> Unit,
    onNewConv: () -> Unit,
    onRenameConv: (Conversation) -> Unit,
    onPinConv: (Int) -> Unit,
    onFavConv: (Int) -> Unit,
    onArchiveConv: (Int) -> Unit,
    onDeleteConv: (Int) -> Unit,
    onExportConv: (Int, String) -> Unit,
    onMoveConvWorkspace: (Conversation, String) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenMemories: () -> Unit,
    onOpenInsights: () -> Unit,
    onOpenLibrary: () -> Unit,
    onOpenAboutYou: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenAccount: () -> Unit,
    onCloseSidebar: () -> Unit
) {
    val conversations by viewModel.workspaceConversations.collectAsState()
    val tokens = SurgeTheme.tokens
    val haptics = LocalHapticFeedback.current

    Column(
        modifier = Modifier
            .width(304.dp)
            .fillMaxHeight()
            // The sidebar is drawn edge-to-edge behind the system bars, so
            // without this the logo/account row sat under the clock and the
            // avatar looked "too high". Reserving the status-bar (and cutout)
            // inset puts the header below the system icons on every device.
            .statusBarsPadding()
            .clip(RoundedCornerShape(topEnd = 28.dp, bottomEnd = 28.dp))
            .background(
                Brush.horizontalGradient(
                    listOf(tokens.background, tokens.background.copy(alpha = 0.965f))
                )
            )
            .navigationBarsPadding()
            .padding(16.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            SurgeLogo(
                modifier = Modifier.height(20.dp),
                accentColor = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.weight(1f))
            AccountSidebarAvatar(viewModel = viewModel)
            Spacer(modifier = Modifier.width(6.dp))
            GlassIconButton(
                icon = Icons.Default.Close,
                contentDescription = "Close sidebar",
                onClick = onCloseSidebar,
                size = 32.dp,
                iconSize = 15.dp
            )
        }
        Spacer(modifier = Modifier.height(16.dp))

        // NEW CHAT is the single filled element in the drawer, so it reads
        // unmistakably as the primary action rather than another nav row.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 50.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(
                    Brush.horizontalGradient(
                        listOf(tokens.accent, tokens.accent.copy(alpha = 0.78f))
                    )
                )
                .clickable {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onNewConv()
                }
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Default.Add, contentDescription = null, tint = tokens.onAccent, modifier = Modifier.size(20.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text("New chat", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = tokens.onAccent)
        }
        // Breathing room between the primary action and navigation.
        Spacer(modifier = Modifier.height(14.dp))
        SidebarNavRow(icon = Icons.Default.Search, label = "Search", haptic = haptics, onClick = onOpenSearch)

        HorizontalDivider(color = tokens.border, modifier = Modifier.padding(vertical = 8.dp))
        SidebarSectionLabel("Chats")

        var showArchived by remember { mutableStateOf(false) }
        val archived by viewModel.archivedConversations.collectAsState()

        if (showArchived) {
            Row(
                modifier = Modifier.fillMaxWidth().clickable { showArchived = false }.padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, modifier = Modifier.size(14.dp), tint = tokens.textMuted)
                Spacer(modifier = Modifier.width(6.dp))
                Text("Back", fontSize = 12.sp, color = tokens.textSecondary, fontWeight = FontWeight.Medium)
            }
            Spacer(modifier = Modifier.height(8.dp))

            LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (archived.isEmpty()) {
                    item {
                        Text("No archived chats.", fontSize = 12.sp, color = tokens.textMuted, modifier = Modifier.padding(12.dp))
                    }
                }
                items(archived, key = { it.id }) { conv ->
                    Row(
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(SurgeTheme.tokens.surfaceVariant).padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(conv.title, fontSize = 12.sp, color = SurgeTheme.tokens.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        TextButton(onClick = { viewModel.unarchiveChat(conv.id) }) {
                            Text("Restore", fontSize = 12.sp)
                        }
                    }
                }
            }
        } else {
            // "Recent"/"Older" grouping is intentionally not a heavyweight
            // date-bucketed system \u2014 pinned chats simply float to the top
            // (list is already ordered isPinned DESC, lastModified DESC by the
            // DAO query), which reads the same as "Pinned" / "Recent" without
            // adding a whole new grouping model. (The "Chats" group label sits
            // above the archived toggle, shared by both branches.)
            LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                items(conversations, key = { it.id }) { conv ->
                    val isSelected = conv.id == currentConvId
                    var showMenu by remember { mutableStateOf(false) }
                    var showDeleteConfirm by remember { mutableStateOf(false) }
                    var showMoveWorkspace by remember { mutableStateOf(false) }

                    Box {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (isSelected) SurgeTheme.tokens.accentSoft else Color.Transparent)
                                .combinedClickable(
                                    onClick = { onSelectConv(conv.id); onCloseSidebar() },
                                    onLongClick = {
                                        // "Long-press interaction [...] subtle
                                        // haptic feedback" \u2014 this is the
                                        // primary way to reach per-chat actions
                                        // now, instead of a small overflow icon.
                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                        showMenu = true
                                    }
                                )
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(imageVector = if (conv.isPinned) Icons.Default.PushPin else Icons.AutoMirrored.Filled.Chat, contentDescription = null, tint = if (isSelected) SurgeTheme.tokens.accent else SurgeTheme.tokens.textMuted, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(text = conv.title, fontSize = 13.sp, color = if (isSelected) SurgeTheme.tokens.textPrimary else SurgeTheme.tokens.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            if (conv.isFavorite) {
                                Icon(Icons.Default.Star, contentDescription = "Important", tint = SurgeTheme.tokens.accent, modifier = Modifier.size(13.dp))
                            }
                        }

                        // A native-feeling scale+fade contextual menu instead
                        // of a generic abrupt popup.
                        androidx.compose.animation.AnimatedVisibility(
                            visible = showMenu,
                            enter = fadeIn(tween(SurgeMotion.FastMs, easing = SurgeMotion.EaseStandard)) + scaleIn(tween(SurgeMotion.FastMs, easing = SurgeMotion.EaseStandard), initialScale = 0.9f, transformOrigin = TransformOrigin(0.15f, 0f)),
                            exit = fadeOut(tween(SurgeMotion.MicroMs, easing = SurgeMotion.EaseStandard)) + scaleOut(tween(SurgeMotion.MicroMs, easing = SurgeMotion.EaseStandard), targetScale = 0.9f, transformOrigin = TransformOrigin(0.15f, 0f))
                        ) {
                            DropdownMenu(expanded = true, onDismissRequest = { showMenu = false }) {
                                DropdownMenuItem(text = { Text(if (conv.isPinned) "Unpin" else "Pin") }, leadingIcon = { Icon(Icons.Default.PushPin, contentDescription = null) }, onClick = { onPinConv(conv.id); showMenu = false })
                                DropdownMenuItem(text = { Text(if (conv.isFavorite) "Unmark important" else "Mark important") }, leadingIcon = { Icon(Icons.Default.Star, contentDescription = null) }, onClick = { onFavConv(conv.id); showMenu = false })
                                DropdownMenuItem(text = { Text("Rename") }, leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null) }, onClick = { onRenameConv(conv); showMenu = false })
                                DropdownMenuItem(text = { Text("Share") }, leadingIcon = { Icon(Icons.Default.Share, contentDescription = null) }, onClick = { onExportConv(conv.id, "txt"); showMenu = false })
                                DropdownMenuItem(text = { Text("Archive") }, leadingIcon = { Icon(Icons.Default.Archive, contentDescription = null) }, onClick = { onArchiveConv(conv.id); showMenu = false })
                                DropdownMenuItem(text = { Text("Move to workspace") }, leadingIcon = { Icon(Icons.Default.Folder, contentDescription = null) }, onClick = { showMenu = false; showMoveWorkspace = true })
                                DropdownMenuItem(text = { Text("Delete", color = SurgeTheme.tokens.danger) }, leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null, tint = SurgeTheme.tokens.danger) }, onClick = { showMenu = false; showDeleteConfirm = true })
                            }
                        }
                    }

                    if (showDeleteConfirm) {
                        AlertDialog(
                            onDismissRequest = { showDeleteConfirm = false },
                            title = { Text("Delete this chat?") },
                            text = { Text("\"${conv.title}\" and all its messages will be permanently deleted. This can't be undone.") },
                            confirmButton = {
                                TextButton(onClick = { haptics.performHapticFeedback(HapticFeedbackType.LongPress); onDeleteConv(conv.id); showDeleteConfirm = false }) { Text("Delete", color = SurgeTheme.tokens.danger) }
                            },
                            dismissButton = {
                                TextButton(onClick = { showDeleteConfirm = false }) { Text("Cancel") }
                            }
                        )
                    }

                    if (showMoveWorkspace) {
                        val activeWs by viewModel.activeWorkspace.collectAsState()
                        AlertDialog(
                            onDismissRequest = { showMoveWorkspace = false },
                            title = { Text("Move to workspace") },
                            text = {
                                Column {
                                    Text("\"${conv.title}\" isn't here yet \u2014 pick where to move it.", fontSize = 13.sp)
                                    Spacer(modifier = Modifier.height(10.dp))
                                    viewModel.workspacesList.filter { !it.equals(conv.workspace, ignoreCase = true) }.forEach { ws ->
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(8.dp))
                                                .clickable {
                                                    onMoveConvWorkspace(conv, ws)
                                                    if (activeWs.equals(conv.workspace, ignoreCase = true)) {
                                                        // If we just moved the active conversation out of the
                                                        // current workspace, clear the selection so the sidebar
                                                        // doesn't point at a conversation no longer shown here.
                                                        viewModel.selectConversation(-1)
                                                    }
                                                    showMoveWorkspace = false
                                                }
                                                .padding(horizontal = 10.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Icon(Icons.Default.Folder, contentDescription = null, modifier = Modifier.size(16.dp), tint = tokens.accent)
                                            Text(ws, fontSize = 14.sp, color = tokens.textPrimary)
                                        }
                                    }
                                }
                            },
                            confirmButton = {},
                            dismissButton = { TextButton(onClick = { showMoveWorkspace = false }) { Text("Cancel") } }
                        )
                    }
                }
            }

            if (archived.isNotEmpty()) {
                Spacer(modifier = Modifier.height(4.dp))
                TextButton(onClick = { showArchived = true }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.Archive, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Archived (${archived.size})", fontSize = 12.sp)
                }
            }
        }

        // --- Personal / Workspace / System \u2014 the sidebar's the sole
        // navigation surface now that bottom nav is gone. Memories is a
        // first-class destination here, not buried inside Settings. Search
        // itself lives in the SURGE group above next to New chat.
        //
        // The footer rides in a small vertical scroll so that on short screens
        // (or tall 3-button nav bars) the Settings row can always be lifted
        // comfortably above the system navigation bar. On normal-height
        // screens the footer fits and stays pinned exactly as before \u2014 no
        // empty area is introduced for gesture-navigation users.
        Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
            HorizontalDivider(color = tokens.border, modifier = Modifier.padding(vertical = 8.dp))

            Spacer(modifier = Modifier.height(4.dp))
            SidebarSectionLabel("Personal")
            SidebarNavRow(icon = Icons.Default.Person, label = "About You", haptic = haptics, onClick = onOpenAboutYou)
            SidebarNavRow(icon = Icons.Default.Psychology, label = "Memories", haptic = haptics, onClick = onOpenMemories)

            Spacer(modifier = Modifier.height(4.dp))
            SidebarSectionLabel("Workspace")
            SidebarNavRow(icon = Icons.Default.Analytics, label = "Insights", haptic = haptics, onClick = onOpenInsights)
            SidebarNavRow(icon = Icons.Default.PermMedia, label = "Library", haptic = haptics, onClick = onOpenLibrary)

            // ACCOUNT lives in its own section, far below New Chat, so the
            // two can never appear as adjacent or merged actions.
            Spacer(modifier = Modifier.height(4.dp))
            SidebarSectionLabel("Account")
            SidebarNavRow(icon = Icons.Default.ManageAccounts, label = "Surge Account", haptic = haptics, onClick = onOpenAccount)

            Spacer(modifier = Modifier.height(4.dp))
            SidebarSectionLabel("System")
            SidebarNavRow(icon = Icons.Default.Settings, label = "Settings", haptic = haptics, onClick = onOpenSettings)
        }
    }
}

@Composable
private fun SidebarSectionLabel(text: String) {
    Text(text.uppercase(java.util.Locale.ROOT), fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = SurgeTheme.tokens.textMuted, letterSpacing = 0.8.sp, modifier = Modifier.padding(top = 4.dp, bottom = 4.dp, start = 4.dp))
}

@Composable
private fun SidebarNavRow(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit, haptic: androidx.compose.ui.hapticfeedback.HapticFeedback? = null) {
    val tokens = SurgeTheme.tokens
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable {
                haptic?.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp), tint = tokens.textSecondary)
        Spacer(modifier = Modifier.width(10.dp))
        Text(label, fontSize = 13.sp, color = tokens.textSecondary, fontWeight = FontWeight.Medium)
    }
}

@Composable
fun ListeningRadarOverlay(
    text: String,
    keepListening: Boolean = false,
    onStop: () -> Unit
) {
    val tokens = SurgeTheme.tokens
    val pulse = rememberInfiniteTransition(label = "listen_pulse")
    val ringAlpha by pulse.animateFloat(
        initialValue = 0.45f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(tween(SurgeMotion.AmbientMs, easing = SurgeMotion.EaseAmbient), RepeatMode.Restart),
        label = "listen_ring_alpha"
    )
    val ringScale by pulse.animateFloat(
        initialValue = 1f,
        targetValue = 1.7f,
        animationSpec = infiniteRepeatable(tween(SurgeMotion.AmbientMs, easing = SurgeMotion.EaseAmbient), RepeatMode.Restart),
        label = "listen_ring_scale"
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 62.dp)
            .glassSurface(cornerRadius = 24.dp, accent = tokens.accent, strength = 1.15f, shadowElevation = 16.dp)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(modifier = Modifier.size(42.dp), contentAlignment = Alignment.Center) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .scale(ringScale)
                        .background(tokens.accent.copy(alpha = ringAlpha * 0.3f), CircleShape)
                )
                SurgeCore(size = 38.dp, accent = tokens.accent, active = true) {
                    Icon(Icons.Default.Mic, contentDescription = null, tint = tokens.accent, modifier = Modifier.size(16.dp))
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    text = text,
                    color = tokens.textPrimary,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (keepListening) {
                    Text("Keep listening \u2014 tap Stop when done", color = tokens.accent, fontSize = 10.sp)
                }
            }
        }
        TextButton(onClick = onStop) { Text("Stop", color = tokens.danger) }
    }
}

@Composable
fun SurgeContextStrip(
    memoryEnabled: Boolean,
    memoryCount: Int,
    webSearchEnabled: Boolean,
    personalized: Boolean,
    accentColor: Color,
    onClick: (() -> Unit)? = null
) {
    val tokens = SurgeTheme.tokens
    val chips = buildList {
        if (memoryEnabled && memoryCount > 0) {
            add(Icons.Default.Memory to "$memoryCount memory ${if (memoryCount == 1) "fact" else "facts"}")
        }
        if (webSearchEnabled) {
            add(Icons.Default.Public to "Web search on")
        }
        if (personalized) {
            add(Icons.Default.Person to "Personalized")
        }
    }
    if (chips.isEmpty()) return

    // "Surge Context" \u2014 a quiet transparency row above the composer that
    // states what context the next message will draw on (memory, web search,
    // personalization). Nothing is guessed here: each chip is a direct,
    // deterministic reflection of the user's own settings. Tapping it opens
    // the full SurgeContextPanel with every detail.
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 4.dp)
            .then(
                if (onClick != null) {
                    Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(4.dp)
                } else Modifier
            ),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("Surge context", fontSize = 10.sp, color = tokens.textMuted)
        chips.forEach { (icon, label) ->
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(accentColor.copy(alpha = 0.12f))
                    .padding(horizontal = 8.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(11.dp), tint = accentColor)
                Spacer(Modifier.width(4.dp))
                Text(label, fontSize = 10.sp, color = tokens.textSecondary)
            }
        }
        if (onClick != null) {
            Spacer(Modifier.weight(1f))
            Icon(Icons.Default.Info, contentDescription = "View full Surge context", modifier = Modifier.size(12.dp), tint = tokens.textMuted)
        }
    }
}

/**
 * Batch selection bar that replaces the composer while messages are
 * selected: count, select-all, bookmark, delete, and cancel. Its layout is
 * deliberately minimal \u2014 one row, unambiguous actions, no hidden menus.
 */
@Composable
fun MessageSelectionBar(
    count: Int,
    allSelected: Boolean,
    onToggleSelectAll: () -> Unit,
    onBookmark: () -> Unit,
    onDelete: () -> Unit,
    onCancel: () -> Unit,
    accentColor: Color
) {
    val tokens = SurgeTheme.tokens
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(tokens.surfaceVariant)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            "$count selected",
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = accentColor,
            modifier = Modifier.weight(1f)
        )
        IconButton(onClick = onToggleSelectAll, modifier = Modifier.size(38.dp)) {
            Icon(Icons.Default.SelectAll, contentDescription = if (allSelected) "Deselect all" else "Select all", modifier = Modifier.size(18.dp), tint = tokens.textSecondary)
        }
        IconButton(onClick = onBookmark, modifier = Modifier.size(38.dp)) {
            Icon(Icons.Default.BookmarkAdd, contentDescription = "Bookmark", modifier = Modifier.size(18.dp), tint = tokens.textSecondary)
        }
        IconButton(onClick = onDelete, modifier = Modifier.size(38.dp)) {
            Icon(Icons.Default.Delete, contentDescription = "Delete selected", modifier = Modifier.size(18.dp), tint = tokens.danger)
        }
        IconButton(onClick = onCancel, modifier = Modifier.size(38.dp)) {
            Icon(Icons.Default.Close, contentDescription = "Cancel selection", modifier = Modifier.size(18.dp), tint = tokens.textMuted)
        }
    }
}

/**
 * Full "Surge Context" transparency dialog, opened by tapping the strip above
 * the composer. Unlike the strip, this shows every active context source
 * (memory details, mode semantics, personalization name/interests) so nothing
 * about what the next message will draw on is hidden.
 */
@Composable
fun SurgeContextPanel(
    modelLabel: String,
    mode: SurgeMode,
    memoryEnabled: Boolean,
    memories: List<com.example.data.LongTermMemory>,
    webSearchEnabled: Boolean,
    personalized: Boolean,
    userName: String?,
    userInterests: String?,
    onDismiss: () -> Unit
) {
    val tokens = SurgeTheme.tokens
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .glassSurface(cornerRadius = 24.dp, accent = tokens.accent, shadowElevation = 24.dp)
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Visibility, contentDescription = null, tint = tokens.accent)
                Spacer(Modifier.width(8.dp))
                Text("Surge context", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = tokens.textPrimary)
                Spacer(Modifier.weight(1f))
                GlassIconButton(
                    icon = Icons.Default.Close,
                    contentDescription = "Close",
                    onClick = onDismiss,
                    size = 34.dp,
                    iconSize = 15.dp
                )
            }
            Text("What the next message will draw on \u2014 nothing hidden.", fontSize = 12.sp, color = tokens.textSecondary)

            HorizontalDivider(color = tokens.border)

            ContextRow(Icons.Default.Person, "Mode", "${mode.title} \u2014 ${mode.subtitle}", tokens)
            if (modelLabel.isNotBlank()) {
                ContextRow(Icons.Default.Settings, "Model", modelLabel, tokens)
            }
            ContextRow(
                Icons.Default.Memory,
                "Memory",
                if (memoryEnabled) "${memories.size} saved ${if (memories.size == 1) "fact" else "facts"}" else "Off",
                tokens
            )
            ContextRow(
                Icons.Default.Public,
                "Web search",
                if (webSearchEnabled) "On \u2014 fresh results can be pulled" else "Off",
                tokens
            )
            ContextRow(
                Icons.Default.Favorite,
                "Personalization",
                if (personalized && !userName.isNullOrBlank()) "Knows you as \"$userName\"" else if (personalized) "Uses your interests" else "Off",
                tokens
            )

            if (memoryEnabled && memories.isNotEmpty()) {
                HorizontalDivider(color = tokens.border)
                Text("Recent memories", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = tokens.textPrimary)
                memories.take(3).forEach { mem ->
                    Text(
                        mem.content,
                        fontSize = 11.sp,
                        color = tokens.textSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )
                }
            }

            if (!userInterests.isNullOrBlank()) {
                HorizontalDivider(color = tokens.border)
                Text("Interests", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = tokens.textPrimary)
                Text(userInterests, fontSize = 11.sp, color = tokens.textSecondary)
            }
        }
    }
}

@Composable
private fun ContextRow(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, value: String, tokens: com.example.ui.theme.ThemePack) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = tokens.accent, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(10.dp))
        Text(label, fontSize = 13.sp, color = tokens.textPrimary, modifier = Modifier.width(110.dp))
        Text(value, fontSize = 12.sp, color = tokens.textSecondary, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun GenerationStatusBar(
    isGeneratingImage: Boolean,
    webSearchOn: Boolean = false,
    preparing: Boolean = false,
    onStop: () -> Unit
) {
    val tokens = SurgeTheme.tokens
    val statusText = when {
        preparing -> "Surge is preparing\u2026"
        isGeneratingImage -> "Surge is creating your picture\u2026"
        webSearchOn -> "Surge is searching\u2026"
        else -> "Surge is thinking\u2026"
    }

    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        // The emblem's glow pulses (breathes) while a reply is generating \u2014
        // a living, honest "working" signal instead of a frozen spinner.
        SurgeLogo(
            modifier = Modifier.height(22.dp),
            accentColor = tokens.accent,
            pulseGlow = true,
            contentDescription = statusText
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(statusText, fontSize = 12.sp, color = tokens.textSecondary)
        Spacer(modifier = Modifier.width(6.dp))
        IconButton(
            onClick = onStop,
            modifier = Modifier.size(28.dp),
        ) {
            Icon(Icons.Default.Stop, contentDescription = "Stop generating", modifier = Modifier.size(16.dp), tint = tokens.danger)
        }
    }
}

@Composable
fun LoaderSignalHorizontal(accentColor: Color) {
    LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(2.dp), color = accentColor, trackColor = accentColor.copy(0.1f))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EmptyChatState(
    onStartPrompt: (String) -> Unit,
    accentColor: Color,
    userName: String? = null,
    interests: String? = null,
    memoriesCount: Int = 0,
    chatCount: Int = 0,
    imageEnabled: Boolean = true,
    webSearchOn: Boolean = false,
    statusText: String? = null
) {
    val tokens = SurgeTheme.tokens
    val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
    val dayPart = when (hour) {
        in 5..11 -> "morning"
        in 12..16 -> "afternoon"
        in 17..21 -> "evening"
        else -> "night"
    }
    val greeting = if (userName != null) "Good $dayPart, $userName." else "Good $dayPart."

    // Dynamic starter pool: interests the person saved, what Surge already
    // knows, and capabilities actually switched on — rotated by day so the
    // home screen never feels frozen on one fixed set.
    val pool = remember(interests, memoriesCount, chatCount, imageEnabled, webSearchOn) {
        buildList {
            interests?.split(',', ';')?.map { it.trim() }?.filter { it.isNotBlank() }?.take(2)?.forEach {
                add("Teach me about $it")
            }
            if (memoriesCount > 0) add("What do you remember about me?")
            if (imageEnabled) add("Create a picture of a cozy cabin")
            if (webSearchOn) add("Catch me up on today's tech news")
            add("Tell me a fun fact about space")
            add("Help me plan my week")
            if (chatCount == 0) add("What can you do?")
            else add("Help me think through a hard problem")
        }
    }
    val daySeed = java.util.Calendar.getInstance().get(java.util.Calendar.DAY_OF_YEAR)
    val starters = remember(pool, daySeed) {
        if (pool.size <= 4) pool
        else {
            val rot = daySeed % pool.size
            (pool.drop(rot) + pool.take(rot)).take(4)
        }
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        // The Surge Core: a glass ring around the emblem that quietly turns
        // while Surge has something in flight. It replaces the flat logo
        // treatment with the one visual motif the whole product shares.
        AmbientLogoGlow(accentColor = accentColor, glowSize = 230.dp) {
            SurgeCore(
                size = 124.dp,
                accent = accentColor,
                active = statusText != null
            ) {
                SurgeLogo(modifier = Modifier.width(110.dp), accentColor = accentColor)
            }
        }
        Spacer(modifier = Modifier.height(24.dp))
        Text(
            "Think. Build. Evolve.",
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = tokens.textSecondary,
            textAlign = TextAlign.Center,
            letterSpacing = 2.2.sp
        )
        Spacer(modifier = Modifier.height(18.dp))

        // Greeting sits on a single glass line rather than floating as loose
        // text, so the home state reads as a composed surface.
        Row(
            modifier = Modifier
                .glassSurface(cornerRadius = 18.dp, accent = accentColor, shadowElevation = 8.dp)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(accentColor.copy(alpha = if (statusText != null) 0.95f else 0.6f))
            )
            Text(
                text = statusText ?: "$greeting What shall we work on?",
                fontSize = 12.sp,
                fontWeight = if (statusText != null) FontWeight.Medium else FontWeight.Normal,
                color = if (statusText != null) tokens.textSecondary else tokens.textMuted,
                textAlign = TextAlign.Center
            )
        }

        Spacer(modifier = Modifier.height(26.dp))
        GlassLabel("Start here")
        Spacer(modifier = Modifier.height(10.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            starters.forEach { starter ->
                GlassPill(
                    text = starter,
                    onClick = { onStartPrompt(starter) },
                    accent = accentColor
                )
            }
        }
    }
}

/**
 * Full-screen viewer for a generated/shared picture. Shows the image fitted
 * to the screen on a near-black canvas; tapping anywhere (or the close
 * button) dismisses it, and Save / Share are available without leaving the
 * viewer. Kept deliberately bare so the picture is the whole attention focus.
 */
@Composable
fun FullScreenImageViewer(
    file: File,
    onSave: (File) -> Unit,
    onShare: (File) -> Unit,
    onDismiss: () -> Unit,
    onRegenerate: (() -> Unit)? = null,
    onDelete: ((File) -> Unit)? = null
) {
    val tokens = SurgeTheme.tokens
    var showDeleteConfirm by remember { mutableStateOf(false) }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .clickable(
                    indication = null,
                    interactionSource = remember { MutableInteractionSource() }
                ) { onDismiss() }
        ) {
            // The image fills as much of the screen as its aspect ratio allows.
            AsyncImage(
                model = file,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp)
                    .clip(RoundedCornerShape(8.dp))
            )

            // Top bar: close button (with a subtle scrim-free, always-on-dark
            // tint so it reads on any image).
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(color = Color.Black.copy(alpha = 0.45f), shape = CircleShape) {
                    IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = Color.White)
                    }
                }
            }

            // Bottom bar: Regenerate / Delete (when supported) + Share / Save,
            // always-on-dark chips with the image as the primary element.
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (onRegenerate != null || onDelete != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (onRegenerate != null) {
                            Surface(color = Color.Black.copy(alpha = 0.45f), shape = RoundedCornerShape(20.dp), modifier = Modifier.weight(1f)) {
                                Row(
                                    modifier = Modifier.clickable { onRegenerate() }.padding(vertical = 10.dp).fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center
                                ) {
                                    Icon(Icons.Default.Refresh, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Regenerate", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                }
                            }
                        }
                        if (onDelete != null) {
                            Surface(color = Color.Black.copy(alpha = 0.45f), shape = RoundedCornerShape(20.dp), modifier = Modifier.weight(1f)) {
                                Row(
                                    modifier = Modifier.clickable { showDeleteConfirm = true }.padding(vertical = 10.dp).fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center
                                ) {
                                    Icon(Icons.Default.Delete, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Delete", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                }
                            }
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Surface(color = Color.Black.copy(alpha = 0.45f), shape = RoundedCornerShape(20.dp), modifier = Modifier.weight(1f)) {
                        Row(
                            modifier = Modifier.clickable { onShare(file) }.padding(vertical = 10.dp).fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(Icons.Default.Share, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Share", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                    Surface(color = Color.Black.copy(alpha = 0.45f), shape = RoundedCornerShape(20.dp), modifier = Modifier.weight(1f)) {
                        Row(
                            modifier = Modifier.clickable { onSave(file) }.padding(vertical = 10.dp).fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(Icons.Default.Download, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Save", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }

            if (showDeleteConfirm && onDelete != null) {
                AlertDialog(
                    onDismissRequest = { showDeleteConfirm = false },
                    title = { Text("Delete this picture?") },
                    text = { Text("The image file will be permanently removed.") },
                    confirmButton = {
                        TextButton(onClick = { showDeleteConfirm = false; onDelete(file) }) {
                            Text("Delete", color = MaterialTheme.colorScheme.error)
                        }
                    },
                    dismissButton = { TextButton(onClick = { showDeleteConfirm = false }) { Text("Cancel") } }
                )
            }
        }
    }
}

@Composable
fun NotificationAlertRow(alert: SystemNotification, onDismiss: () -> Unit) {
    val tokens = SurgeTheme.tokens
    Row(modifier = Modifier.fillMaxWidth().background(tokens.surfaceVariant, RoundedCornerShape(8.dp)).padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Column(modifier = Modifier.weight(1f)) {
            Text(alert.title, fontWeight = FontWeight.Bold, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
            Text(alert.message, fontSize = 11.sp, color = tokens.textSecondary)
        }
        IconButton(onClick = onDismiss, modifier = Modifier.size(24.dp)) { Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(14.dp), tint = tokens.textMuted) }
    }
}

/**
 * The small circular account badge placed right beside the Surge AI logo in the
 * sidebar. It observes the real account state (surged through
 * [SurgeViewModel.currentAccount]) — never a separate "isLoggedIn" boolean:
 *  - signed out   -> "@"
 *  - signed in    -> the user's initial (profile pictures render here when an
 *                    avatarUri is set)
 * Tapping it opens the Surge Account screen. Small, subtle, theme-aware, and
 * deliberately not neon or pulsing.
 */
@Composable
private fun AccountSidebarAvatar(viewModel: SurgeViewModel) {
    // Read the state directly (no remember snapshot) so sign-in/out
    // recomposes the badge; imageFailed resets whenever the avatar changes.
    val account = viewModel.currentAccount
    val tokens = SurgeTheme.tokens
    val accent = MaterialTheme.colorScheme.primary
    val haptics = LocalHapticFeedback.current
    val initial = account?.initial
    var imageFailed by remember(account?.avatarUri) { mutableStateOf(false) }
    val avatarUri = account?.avatarUri?.takeIf { !imageFailed }

    Box(
        modifier = Modifier
            .size(28.dp)
            .clip(CircleShape)
            .background(
                if (account != null) accent.copy(alpha = 0.85f)
                else tokens.surfaceVariant.copy(alpha = 0.9f)
            )
            .border(1.dp, accent.copy(alpha = 0.35f), CircleShape)
            .clickable {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                viewModel.openScreen("account")
            },
        contentAlignment = Alignment.Center
    ) {
        when {
            avatarUri != null -> {
                AsyncImage(
                    model = avatarUri,
                    contentDescription = "Profile picture",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                    onError = { imageFailed = true }
                )
            }
            account != null && initial != null -> {
                Text(initial, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimary)
            }
            else -> {
                Icon(
                    Icons.Default.AccountCircle,
                    contentDescription = "Surge Account",
                    modifier = Modifier.size(18.dp),
                    tint = accent
                )
            }
        }
    }
}

