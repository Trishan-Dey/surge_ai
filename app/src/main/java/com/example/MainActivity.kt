package com.example

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.Display
import android.view.WindowManager
import android.hardware.display.DisplayManager
import androidx.activity.ComponentActivity
import androidx.fragment.app.FragmentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.SettingsRepository
import com.example.device.DevicePermissionBridge
import com.example.security.BiometricAuthHelper
import com.example.ui.SurgeViewModel
import com.example.ui.components.SurgeLogo
import com.example.ui.screens.*
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.theme.SurgeMotion
import com.example.util.Haptics
import com.example.util.NotificationHelper
import kotlinx.coroutines.launch

class MainActivity : FragmentActivity() {
    private var globalViewModel: SurgeViewModel? = null
    private var pendingOpenConversationId by mutableStateOf<Int?>(null)

    companion object {
        const val EXTRA_OPEN_CONVERSATION_ID = "open_conversation_id"
    }

    // Android 13+ requires this to be requested at runtime, same as
    // mic/camera/storage elsewhere in the app. If denied, notifications
    // just quietly don't post \u2014 NotificationHelper checks this itself
    // before every post, so there's no crash risk either way.
    private val notificationPermissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { /* no-op */ }

    // Agent device tools (calendar, contacts) ask for their permission only
    // when a command needs it, through the bridge below.
    private val devicePermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { /* no-op */ }

    // "Hey Surge" needs the microphone; asked only when the person turns the
    // feature on, never at startup.
    private val wakePermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            globalViewModel?.onWakePermissionResult(granted)
        }

    // Screen off is routed through the ViewModel so the "Lock when the screen
    // turns off" setting decides whether the verified session is dropped.
    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                globalViewModel?.onDeviceScreenLocked()
            }
        }
    }
    private var screenOffRegistered = false

    private fun handleIntentExtras(intent: Intent?) {
        val id = intent?.getIntExtra(EXTRA_OPEN_CONVERSATION_ID, -1) ?: -1
        if (id != -1) pendingOpenConversationId = id
    }

    override fun onResume() {
        super.onResume()
        requestPeakRefreshRate()
    }

    /**
     * Requests the display's fastest supported mode (e.g. 120Hz) so the whole
     * UI renders at up to 120 fps instead of the default 60. This is a hint —
     * the surface flinger still decides; if the panel only supports 60Hz
     * nothing changes. Call once at startup and again on resume so a mode
     * switch by the system (or another fullscreen app) is re-asserted.
     */
    private fun requestPeakRefreshRate() {
        try {
            val manager = getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager ?: return
            val display = manager.getDisplay(Display.DEFAULT_DISPLAY) ?: return
            val current = display.mode
            // Same resolution is required: the fast mode usually matches the
            // current pixel grid; picking a different-resolution mode would
            // change the aspect ratio / UI scale, which is worse than 60Hz.
            val best = display.supportedModes
                .filter { it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight }
                .maxByOrNull { it.refreshRate }
                ?: return
            if (best.modeId == current.modeId) return
            val lp = window.attributes
            lp.preferredDisplayModeId = best.modeId
            window.attributes = lp
            Log.i("SurgeRefresh", "Requested ${best.refreshRate}Hz display mode ${best.modeId}")
        } catch (_: Exception) {
            // Prefer silently skipping over crashing the app on odd devices.
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // The person tapped a notification (or the app was already running
        // and got relaunched) \u2014 whichever conversation finished is about
        // to be shown, so clear any pending alerts for it.
        NotificationHelper.clearAll(this)
        handleIntentExtras(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        DevicePermissionBridge.attach { permissions ->
            runCatching { devicePermissionLauncher.launch(permissions.toTypedArray()) }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        NotificationHelper.clearAll(this)
        handleIntentExtras(intent)

        requestPeakRefreshRate()
        if (!screenOffRegistered) {
            runCatching {
                registerReceiver(screenOffReceiver, IntentFilter(Intent.ACTION_SCREEN_OFF))
                screenOffRegistered = true
            }
        }

        setContent {
            val surgeViewModel: SurgeViewModel = viewModel()
            globalViewModel = surgeViewModel
            val settingsState by surgeViewModel.settingsMap.collectAsState()

            // Wake word: the service relays activations; the ViewModel applies
            // cooldown/TTS/app-lock policy before anything starts listening.
            LaunchedEffect(Unit) {
                surgeViewModel.wakeEvents.collect { event ->
                    surgeViewModel.onWakeWordDetected(event.score)
                }
            }
            LaunchedEffect(surgeViewModel.wakeNeedsMicPermission) {
                if (surgeViewModel.wakeNeedsMicPermission) {
                    wakePermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                }
            }

            // Tapping a "your answer is ready" notification should open
            // straight into that conversation with the finished reply
            // already visible \u2014 it's already in the database by the time
            // the notification exists, so selecting it is all that's needed.
            LaunchedEffect(pendingOpenConversationId) {
                pendingOpenConversationId?.let { id ->
                    surgeViewModel.selectConversation(id)
                    surgeViewModel.resetToChat()
                    pendingOpenConversationId = null
                }
            }

            // Screen security follows the lock: while the app lock is engaged
            // (PIN set but not yet verified), the window is FLAG_SECURE so the
            // system recents thumbnail and screenshots stay blank. Once
            // unlocked the flag is cleared so you can screenshot your own
            // chats normally.
            val lockEngaged = surgeViewModel.isPinProtectedBySetting && !surgeViewModel.isPinVerified
            LaunchedEffect(lockEngaged) {
                if (lockEngaged) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
            }

            // Dark mode is Surge's selected appearance (always on, dark-first
            // by design). AMOLED, animations, and Material You dynamics follow
            // the stored appearance preferences instead of being hard-coded.
            val isDark = true
            val accent = if (settingsState.isNotEmpty()) {
                settingsState[SettingsRepository.KEY_THEME_ACCENT] ?: "MIDNIGHT"
            } else {
                "MIDNIGHT"
            }
            val amoled = settingsState[SettingsRepository.KEY_AMOLED_MODE] == "true"
            val animations = settingsState[SettingsRepository.KEY_ANIMATIONS_ENABLED] != "false"
            val dynamicAppearance = settingsState[SettingsRepository.KEY_DYNAMIC_APPEARANCE] == "true"

            MyApplicationTheme(
                darkTheme = isDark,
                accent = accent,
                amoled = amoled,
                animations = animations,
                dynamic = dynamicAppearance,
                hapticsEnabled = settingsState[SettingsRepository.KEY_HAPTICS_ENABLED] != "false"
            ) {
                val currentAccentColor = MaterialTheme.colorScheme.primary
                
                // Cinematic Splash Screen controller
                var showSplashScreen by remember { mutableStateOf(true) }

                if (showSplashScreen || !surgeViewModel.booted) {
                    StartupSplashScreen(
                        accentColor = currentAccentColor,
                        onFinish = { showSplashScreen = false }
                    )
                } else if (!surgeViewModel.isPinVerified) {
                    PinLockScreen(
                        viewModel = surgeViewModel,
                        accentColor = currentAccentColor
                    )
                } else {
                    if (surgeViewModel.showCommandPalette) {
                        CommandPaletteDialog(
                            viewModel = surgeViewModel,
                            onDismiss = { surgeViewModel.showCommandPalette = false }
                        )
                    }

                    // "REMOVE THE ENTIRE BOTTOM NAVIGATION BAR [...] Do not
                    // replace it with [...] a replacement navigation bar."
                    // Sidebar = navigation & organization now, for both
                    // portrait and landscape \u2014 so the landscape
                    // NavigationRail is gone too, rather than leaving a second
                    // persistent navigation surface alongside the sidebar.
                    // "Back should mean 'go back', not 'close Surge'." This is the
                    // single tab-level back handler: it unwinds the navigation
                    // stack one destination at a time whenever there is a screen
                    // left to return to. Overlay handlers inside screens (sidebar,
                    // dialogs, menus) are composed as descendants, so they take
                    // priority and close the overlay first \u2014 navigation only
                    // happens here once no overlay wants the back press. When
                    // there is genuinely nothing left to return to (chat + empty
                    // stack) this handler is disabled and Android handles exit.
                    BackHandler(enabled = surgeViewModel.canGoBack()) {
                        surgeViewModel.goBack()
                    }

                    // Scroll position is hoisted above the screen transition so a
                    // user's place in a long conversation is preserved when they
                    // open a destination (e.g. Settings) and come back \u2014 back
                    // navigation must not lose where they were reading.
                    val chatListState = remember { LazyListState() }

                    Box(modifier = Modifier.fillMaxSize()) {
                        AnimatedContent(
                            targetState = surgeViewModel.currentTab,
                            transitionSpec = {
                                if (targetState == "chat") {
                                    (slideInHorizontally { width -> -width } + fadeIn(animationSpec = tween(SurgeMotion.ScreenMs, easing = SurgeMotion.EaseStandard))) togetherWith
                                            (slideOutHorizontally { width -> width } + fadeOut(animationSpec = tween(SurgeMotion.ScreenMs, easing = SurgeMotion.EaseStandard)))
                                } else {
                                    (slideInHorizontally { width -> width } + fadeIn(animationSpec = tween(SurgeMotion.ScreenMs, easing = SurgeMotion.EaseStandard))) togetherWith
                                            (slideOutHorizontally { width -> -width } + fadeOut(animationSpec = tween(SurgeMotion.ScreenMs, easing = SurgeMotion.EaseStandard)))
                                }
                            },
                            label = "ScreenTransition"
                        ) { tab ->
                            when (tab) {
                                "chat" -> ChatScreen(viewModel = surgeViewModel, listState = chatListState)
                                "settings" -> SettingsScreen(viewModel = surgeViewModel)
                                "dashboard" -> DashboardScreen(viewModel = surgeViewModel)
                                "diagnostics" -> DiagnosticsScreen(viewModel = surgeViewModel)
                                "memories" -> MemoriesScreen(viewModel = surgeViewModel)
                                "aboutyou" -> AboutYouScreen(viewModel = surgeViewModel)
                                "search" -> SearchScreen(viewModel = surgeViewModel)
                                "library" -> LibraryScreen(viewModel = surgeViewModel)
                                "terms" -> DocumentScreen(viewModel = surgeViewModel, document = "terms")
                                "privacy" -> DocumentScreen(viewModel = surgeViewModel, document = "privacy")
                                "account" -> AccountScreen(viewModel = surgeViewModel)
                                else -> ChatScreen(viewModel = surgeViewModel, listState = chatListState)
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        if (screenOffRegistered) {
            runCatching { unregisterReceiver(screenOffReceiver) }
            screenOffRegistered = false
        }
        DevicePermissionBridge.detach()
        super.onDestroy()
    }

    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent?): Boolean {
        if (keyCode == android.view.KeyEvent.KEYCODE_P && event?.isShiftPressed == true && event.isCtrlPressed == true) {
            globalViewModel?.let { vm ->
                vm.showCommandPalette = !vm.showCommandPalette
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }
}

@Composable
fun PinLockScreen(
    viewModel: SurgeViewModel,
    accentColor: Color
) {
    var pinText by remember { mutableStateOf("") }
    var errorMessage by remember { mutableStateOf("") }
    val haptics = Haptics.remember()

    // Back does not close the lock screen: there's nothing to back out to,
    // and finishing the activity wouldn't bypass anything — the very next
    // open is locked again. Swallow it so the user stays on the PIN pad.
    BackHandler { }

    // Live countdown while a repeated-failure lockout is active.
    val remainingLockoutMillis by produceState(
        initialValue = 0L,
        key1 = viewModel.pinLockedUntilEpoch
    ) {
        if (viewModel.pinLockedUntilEpoch == 0L) return@produceState
        while (viewModel.pinLockedOutRemainingMillis() > 0) {
            value = viewModel.pinLockedOutRemainingMillis()
            kotlinx.coroutines.delay(250)
        }
        value = 0L
    }
    val lockedOut = remainingLockoutMillis > 0
    val lockoutSeconds = ((remainingLockoutMillis + 999) / 1000)

    fun attemptUnlock() {
        if (viewModel.verifySecurityPin(pinText)) {
            // A correct PIN is the one unlock worth feeling.
            haptics.confirm()
            return // gate swaps to content
        }
        haptics.error()
        pinText = ""
        errorMessage = if (viewModel.pinLockedOutRemainingMillis() > 0) {
            "Incorrect PIN. Too many attempts."
        } else {
            "Incorrect PIN. Try again."
        }
    }

    fun pressDigit(digit: String) {
        if (lockedOut) return
        haptics.tick()
        if (errorMessage.isNotEmpty()) errorMessage = ""
        if (pinText.length < 4) pinText += digit
        if (pinText.length == 4) attemptUnlock()
    }

    fun pressBackspace() {
        if (lockedOut) return
        if (pinText.isNotEmpty()) pinText = pinText.dropLast(1)
        if (errorMessage.isNotEmpty()) errorMessage = ""
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF020208))
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        SurgeLogo(
            modifier = Modifier.height(80.dp),
            accentColor = accentColor,
            pulseGlow = false
        )

        Spacer(modifier = Modifier.height(16.dp))

        Text(
            text = "Enter PIN",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = Color.White
        )
        Text(
            text = "Surge is locked. Enter your PIN to continue.",
            style = MaterialTheme.typography.bodySmall,
            color = Color.White.copy(alpha = 0.6f),
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 24.dp)
        )

        Spacer(modifier = Modifier.height(24.dp))

        Row(
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            repeat(4) { idx ->
                val filled = idx < pinText.length
                Box(
                    modifier = Modifier
                        .size(16.dp)
                        .background(
                            if (filled) accentColor else Color.Transparent,
                            CircleShape
                        )
                        .border(1.5.dp, if (filled) accentColor else Color.White.copy(alpha = 0.3f), CircleShape)
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        if (lockedOut) {
            Text(
                text = "Too many attempts. Try again in $lockoutSeconds s.",
                color = MaterialTheme.colorScheme.error,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center
            )
        } else if (errorMessage.isNotEmpty()) {
            Text(
                text = errorMessage,
                color = MaterialTheme.colorScheme.error,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center
            )
        }

        Spacer(modifier = Modifier.height(24.dp))

        val keyRows = listOf(
            listOf("1", "2", "3"),
            listOf("4", "5", "6"),
            listOf("7", "8", "9"),
            listOf("BS", "0", "OK")
        )

        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            keyRows.forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { key ->
                        val isAction = key == "BS" || key == "OK"
                        val enabled = if (isAction) {
                            if (key == "OK") pinText.length == 4 && !lockedOut else !lockedOut
                        } else {
                            !lockedOut
                        }
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .background(Color(0xFF090915), CircleShape)
                                .border(1.dp, Color(0xFF1E1E3F), CircleShape)
                                .clickable(enabled = enabled) {
                                    when (key) {
                                        "BS" -> pressBackspace()
                                        "OK" -> if (pinText.length == 4) attemptUnlock()
                                        else -> pressDigit(key)
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = when (key) {
                                    "BS" -> "\u232B"
                                    else -> key
                                },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = when {
                                    lockedOut && !isAction -> Color.White.copy(alpha = 0.35f)
                                    key == "OK" -> accentColor
                                    key == "BS" -> Color.Red
                                    else -> Color.White
                                },
                                fontFamily = if (key == "BS") FontFamily.SansSerif else FontFamily.Monospace
                            )
                        }
                    }
                }
            }
        }

        // Biometric convenience unlock: offered only when the user enabled it
        // in Settings, the device can do it, and no lockout is active. The
        // system prompt is shown once automatically; the button re-offers it
        // if dismissed. PIN stays the primary credential.
        val settings by viewModel.settingsMap.collectAsState()
        val biometricOptIn = settings[SettingsRepository.KEY_BIOMETRIC_ENABLED] == "true"
        val activity = LocalActivity.current as? FragmentActivity
        var biometricAutoTried by remember { mutableStateOf(false) }
        var biometricMessage by remember { mutableStateOf("") }
        val canUseBiometric = biometricOptIn && !lockedOut && activity != null &&
            (activity?.let { BiometricAuthHelper.canAuthenticate(it) } == true)
        fun launchBiometric() {
            val act = activity ?: return
            BiometricAuthHelper.authenticate(
                activity = act,
                onSuccess = { viewModel.unlockWithBiometric() },
                onFailure = { msg -> biometricMessage = msg }
            )
        }
        LaunchedEffect(canUseBiometric) {
            if (canUseBiometric && !biometricAutoTried) {
                biometricAutoTried = true
                launchBiometric()
            }
        }
        if (canUseBiometric) {
            Spacer(modifier = Modifier.height(16.dp))
            OutlinedButton(
                onClick = { launchBiometric() },
                shape = RoundedCornerShape(12.dp)
            ) {
                Text("Use biometric", fontSize = 13.sp, color = accentColor)
            }
        }
        if (biometricMessage.isNotBlank()) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = biometricMessage,
                color = Color.White.copy(alpha = 0.6f),
                fontSize = 12.sp,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
fun CommandPaletteDialog(
    viewModel: SurgeViewModel,
    onDismiss: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    val accentColor = MaterialTheme.colorScheme.primary
    val coroutineScope = rememberCoroutineScope()

    val commands = listOf(
        CommandItem("New chat", "Start a new conversation", Icons.AutoMirrored.Filled.Chat) {
            coroutineScope.launch { viewModel.createChatSession() }
            viewModel.resetToChat()
        },
        CommandItem("Settings", "AI provider, voice, and other settings", Icons.Default.Settings) {
            viewModel.openScreen("settings")
        },
        CommandItem("Create a picture", "Describe a picture and Surge will make it", Icons.Default.Image) {
            viewModel.resetToChat()
            viewModel.currentPromptInput = "Create a picture of "
        },
        CommandItem("Use voice", "Talk to Surge instead of typing", Icons.Default.Mic) {
            viewModel.resetToChat()
            viewModel.startVoiceListening()
        },
        CommandItem("Switch to Gemini", "Use Google Gemini for replies", Icons.Default.AutoAwesome) {
            viewModel.saveAppSetting(SettingsRepository.KEY_PROVIDER, "Google Gemini")
        },
        CommandItem("Switch to OpenAI", "Use OpenAI for replies", Icons.Default.Terminal) {
            viewModel.saveAppSetting(SettingsRepository.KEY_PROVIDER, "OpenAI")
        },
        CommandItem("Switch to Claude", "Use Anthropic Claude for replies", Icons.Default.Hub) {
            viewModel.saveAppSetting(SettingsRepository.KEY_PROVIDER, "Anthropic Claude")
        },
        CommandItem("Switch to Groq", "Use Groq for replies", Icons.Default.Bolt) {
            viewModel.saveAppSetting(SettingsRepository.KEY_PROVIDER, "Groq")
        },
        CommandItem("Switch to OpenRouter", "Use OpenRouter for replies", Icons.Default.Public) {
            viewModel.saveAppSetting(SettingsRepository.KEY_PROVIDER, "OpenRouter")
        },
        CommandItem("Clear this chat", "Remove all messages in the current chat", Icons.Default.Delete) {
            viewModel.clearChatHistory()
        },
        CommandItem("Clear all memories", "Forget everything Surge has remembered", Icons.Default.LockReset) {
            viewModel.clearAllMemories()
        }
    )

    val filtered = commands.filter { it.title.contains(query, ignoreCase = true) || it.sub.contains(query, ignoreCase = true) }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp)
                .heightIn(max = 480.dp)
                .border(1.dp, accentColor, RoundedCornerShape(12.dp)),
            shape = RoundedCornerShape(12.dp),
            color = Color(0xFF07070F)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "NEURAL PALETTE // SHIFT+CTRL+P",
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        color = accentColor
                    )
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(24.dp)
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = Color.White, modifier = Modifier.size(16.dp))
                    }
                }

                // Input Search Field
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = {
                        Text("Search action matrix...", fontSize = 12.sp, color = Color.White.copy(alpha = 0.5f))
                    },
                    leadingIcon = {
                        Icon(Icons.Default.Search, contentDescription = null, tint = accentColor, modifier = Modifier.size(16.dp))
                    },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = accentColor,
                        unfocusedBorderColor = Color(0xFF1E1E3F),
                        focusedContainerColor = Color(0xFF030309),
                        unfocusedContainerColor = Color(0xFF030309)
                    ),
                    shape = RoundedCornerShape(8.dp),
                    textStyle = TextStyle(fontSize = 13.sp, color = Color.White)
                )

                // Actions List
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (filtered.isEmpty()) {
                        item {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 24.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text("No terminal actions match query.", fontSize = 11.sp, color = Color.White.copy(alpha = 0.5f))
                            }
                        }
                    } else {
                        items(filtered) { cmd ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(Color(0xFF030309), RoundedCornerShape(8.dp))
                                    .border(1.dp, Color(0xFF111129), RoundedCornerShape(8.dp))
                                    .clickable {
                                        cmd.action()
                                        onDismiss()
                                    }
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(
                                    imageVector = cmd.icon,
                                    contentDescription = null,
                                    tint = accentColor,
                                    modifier = Modifier.size(18.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = cmd.title,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White
                                    )
                                    Text(
                                        text = cmd.sub,
                                        fontSize = 9.sp,
                                        color = Color.White.copy(alpha = 0.5f),
                                        lineHeight = 12.sp
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

data class CommandItem(
    val title: String,
    val sub: String,
    val icon: ImageVector,
    val action: () -> Unit
)

@Composable
fun StartupSplashScreen(
    accentColor: Color,
    onFinish: () -> Unit
) {
    var startAnimation by remember { mutableStateOf(false) }
    val alphaAnim by animateFloatAsState(
        targetValue = if (startAnimation) 1f else 0f,
        animationSpec = tween(SurgeMotion.EntranceMs, easing = SurgeMotion.EaseStandard),
        label = "fade_alpha"
    )
    val scaleAnim by animateFloatAsState(
        targetValue = if (startAnimation) 1.05f else 0.85f,
        animationSpec = tween(SurgeMotion.EntranceMs, easing = SurgeMotion.EasePop),
        label = "scale_factor"
    )

    LaunchedEffect(Unit) {
        startAnimation = true
        kotlinx.coroutines.delay(2000)
        onFinish()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF030309)) // Deep premium cosmic background
            .statusBarsPadding(),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.graphicsLayer(
                alpha = alphaAnim,
                scaleX = scaleAnim,
                scaleY = scaleAnim
            )
        ) {
            // Sleek large centered brain & lightning emblem with glowing pulsars
            SurgeLogo(
                modifier = Modifier.height(80.dp),
                accentColor = accentColor,
                pulseGlow = true
            )

            Spacer(modifier = Modifier.height(24.dp))

            Text(
                text = "Think. Build. Evolve.",
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = Color.White.copy(alpha = 0.5f)
            )
            
            Spacer(modifier = Modifier.height(24.dp))
            
            // Subtly loaded state signaling loader
            CircularProgressIndicator(
                color = accentColor,
                strokeWidth = 2.dp,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}