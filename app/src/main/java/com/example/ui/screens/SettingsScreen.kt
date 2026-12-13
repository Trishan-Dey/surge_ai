package com.example.ui.screens

import android.content.Intent
import androidx.core.net.toUri
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.SettingsRepository
import com.example.ui.SurgeViewModel
import com.example.ui.surgeSafeArea
import com.example.ui.components.GlassmorphicContainer
import com.example.ui.components.GlassScreenHeader
import com.example.ui.components.SurgeLogo
import com.example.ui.theme.*
import com.example.voice.SurgeVoices
import kotlinx.coroutines.launch

/**
 * Settings is a scannable page, not a catalogue. Everyday groups
 * (Appearance, Assistant, Voice) stay visible; rarely-changed controls
 * (provider key & model, voice sliders, features, notifications, privacy
 * & data) collapse behind labeled headers so the page reads top-down
 * instead of as a wall of switches. Nothing is removed \u2014 it's moved
 * one tap deeper on purpose.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    viewModel: SurgeViewModel,
    modifier: Modifier = Modifier
) {
    val settings by viewModel.settingsMap.collectAsState()
    val scrollState = rememberScrollState()
    val accentColor = MaterialTheme.colorScheme.primary
    val tokens = SurgeTheme.tokens
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptics = com.example.util.Haptics.remember()
    val notifications by viewModel.notifications.collectAsState()
    var showNotificationCenter by remember { mutableStateOf(false) }
    val hasPin = settings[SettingsRepository.KEY_SECURITY_PIN]?.isNotBlank() == true
    var showCreatePin by remember { mutableStateOf(false) }
    var showManagePin by remember { mutableStateOf(false) }
    var showChangePin by remember { mutableStateOf(false) }
    var showRemovePin by remember { mutableStateOf(false) }
    var showLockTimeout by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .surgeSafeArea()
            .verticalScroll(scrollState)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        GlassScreenHeader(
            title = "Settings",
            subtitle = "Make Surge yours",
            onBack = { viewModel.goBack() }
        )

        // "About You" and "What Surge remembers" moved to their own
        // first-class destinations in the sidebar \u2014 per the latest brief,
        // personalization "must NOT be hidden inside Settings," so it isn't
        // duplicated here anymore.

        // --- Appearance ---
        SettingsSectionHeader("Appearance")
        GlassmorphicContainer(modifier = Modifier.fillMaxWidth(), borderColor = tokens.border) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Theme", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = tokens.textSecondary)

        // A polished 2-column grid of preview cards. Each card shows the
        // pack's real accent on the shared deep-glass foundation (only the
        // accent changes between themes, by design) with an orb echoing the
        // Surge Core and a selected check badge. Selection recolours the whole
        // app immediately through MainActivity's theme wiring.
        val activeAccent = settings[SettingsRepository.KEY_THEME_ACCENT] ?: "EMERALD"
        val resolvedActive = ThemePacks.resolve(activeAccent)

        Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ThemePacks.all.chunked(2).forEach { row ->
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { pack ->
                        val isSelected = resolvedActive.id == pack.id
                        val borderWidth by animateDpAsState(
                            targetValue = if (isSelected) 2.dp else 1.dp,
                            animationSpec = tween(SurgeMotion.FastMs),
                            label = "theme_border"
                        )
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(16.dp))
                                .clickable {
                                    haptics.select()
                                    viewModel.saveAppSetting(SettingsRepository.KEY_THEME_ACCENT, pack.id)
                                }
                                .padding(2.dp)
                        ) {
                            // Mini preview: the pack's own background with a
                            // Core-like accent orb and text bars — a true
                            // representation rather than a bare swatch.
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(72.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(
                                        Brush.verticalGradient(
                                            listOf(
                                                pack.background.copy(alpha = 0.92f),
                                                pack.accent.copy(alpha = if (isSelected) 0.20f else 0.08f)
                                            )
                                        )
                                    )
                                    .border(borderWidth, if (isSelected) pack.accent else tokens.border, RoundedCornerShape(14.dp))
                            ) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.CenterEnd)
                                        .padding(end = 14.dp)
                                        .size(30.dp)
                                        .clip(CircleShape)
                                        .background(pack.accent.copy(alpha = 0.22f))
                                        .border(1.dp, pack.accent.copy(alpha = 0.6f), CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(12.dp)
                                            .clip(CircleShape)
                                            .background(pack.accent)
                                    )
                                }
                                Column(
                                    modifier = Modifier.align(Alignment.CenterStart).padding(horizontal = 12.dp),
                                    verticalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Box(modifier = Modifier.width(44.dp).height(6.dp).clip(CircleShape).background(pack.accent))
                                    Box(modifier = Modifier.width(30.dp).height(5.dp).clip(CircleShape).background(pack.accent.copy(alpha = 0.45f)))
                                    Box(modifier = Modifier.width(36.dp).height(4.dp).clip(CircleShape).background(pack.textSecondary.copy(alpha = 0.5f)))
                                }
                                if (isSelected) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(6.dp)
                                            .size(16.dp)
                                            .clip(CircleShape)
                                            .background(pack.accent),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            Icons.Default.Check,
                                            contentDescription = "Selected",
                                            tint = pack.onAccent,
                                            modifier = Modifier.size(11.dp)
                                        )
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                pack.displayName,
                                fontSize = 12.sp,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (isSelected) pack.accent else tokens.textSecondary,
                                maxLines = 1
                            )
                        }
                    }
                    // Keep the grid rectangular when the pack count is odd.
                    if (row.size == 1) Spacer(modifier = Modifier.weight(1f))
                }
            }
        }

                HorizontalDivider(color = tokens.border)

                // Dark mode is the selected appearance \u2014 no user toggle, per
                // the design (the deep/AMOLED look is Surge's identity).
                Text("Dark mode is always on for a consistent, low-glare experience.", fontSize = 12.sp, color = tokens.textMuted)
            }
        }

        // --- Intelligence: the everyday provider/model choice stays visible,
        // the config (key + model) collapses under a labeled group. ---
        SettingsSectionHeader("Intelligence")
        val providers = listOf("Google Gemini", "OpenAI", "Anthropic Claude", "Groq", "OpenRouter")
        val currentProvider = settings[SettingsRepository.KEY_PROVIDER] ?: "Google Gemini"

        GlassmorphicContainer(modifier = Modifier.fillMaxWidth(), borderColor = tokens.border) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("AI provider", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = tokens.textSecondary)
                FlowRow(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    providers.forEach { prov ->
                        val isSel = currentProvider == prov
                        Box(
                            modifier = Modifier
                                .padding(vertical = 4.dp)
                                .background(if (isSel) accentColor.copy(0.15f) else tokens.surfaceVariant, RoundedCornerShape(10.dp))
                                .clickable { viewModel.saveAppSetting(SettingsRepository.KEY_PROVIDER, prov) }
                                .padding(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Text(prov.replace("Google ", "").replace("Anthropic ", ""), fontSize = 12.sp, fontWeight = FontWeight.Medium, color = if (isSel) accentColor else tokens.textSecondary)
                        }
                    }
                }

                HorizontalDivider(color = tokens.border)

                // Quiet "what's active right now" line \u2014 the model itself stays
                // editable behind the advanced group below, but glanceability
                // belongs on the surface, not one tap deep.
                val summaryModelKey = when (currentProvider) {
                    "OpenAI" -> SettingsRepository.KEY_MODEL_OPENAI
                    "Anthropic Claude" -> SettingsRepository.KEY_MODEL_CLAUDE
                    "Groq" -> SettingsRepository.KEY_MODEL_GROQ
                    "OpenRouter" -> SettingsRepository.KEY_MODEL_OPENROUTER
                    else -> SettingsRepository.KEY_MODEL_GEMINI
                }
                val summaryModel = settings[summaryModelKey]?.takeIf { it.isNotBlank() } ?: "Default"
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Model", fontSize = 13.sp, color = tokens.textPrimary)
                    Text(summaryModel, fontSize = 13.sp, color = tokens.textSecondary, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 12.dp))
                }
                // Provider status: connected when the provider can actually be
                // called (Gemini ships a bundled fallback key), otherwise the
                // person is told a key is required — no silent dead ends.
                val providerKeyName = when (currentProvider) {
                    "OpenAI" -> SettingsRepository.KEY_API_KEY_OPENAI
                    "Anthropic Claude" -> SettingsRepository.KEY_API_KEY_CLAUDE
                    "Groq" -> SettingsRepository.KEY_API_KEY_GROQ
                    "OpenRouter" -> SettingsRepository.KEY_API_KEY_OPENROUTER
                    else -> SettingsRepository.KEY_API_KEY_GEMINI
                }
                val providerConnected = currentProvider == "Google Gemini" ||
                    !settings[providerKeyName].isNullOrBlank()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Status", fontSize = 13.sp, color = tokens.textPrimary)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier.size(8.dp).clip(CircleShape)
                                .background(if (providerConnected) accentColor else tokens.danger)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            if (providerConnected) "Connected" else "Authentication required",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (providerConnected) tokens.textSecondary else tokens.danger
                        )
                    }
                }
            }
        }

        SettingsGroup(title = "Advanced provider settings") {
            val (keyLabel, keySaveKey) = when (currentProvider) {
                "OpenAI" -> "OpenAI key" to SettingsRepository.KEY_API_KEY_OPENAI
                "Anthropic Claude" -> "Claude key" to SettingsRepository.KEY_API_KEY_CLAUDE
                "Groq" -> "Groq key" to SettingsRepository.KEY_API_KEY_GROQ
                "OpenRouter" -> "OpenRouter key" to SettingsRepository.KEY_API_KEY_OPENROUTER
                else -> "Gemini key" to SettingsRepository.KEY_API_KEY_GEMINI
            }

            Text(keyLabel, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = tokens.textSecondary)
            var keyValue by remember(keySaveKey, settings) { mutableStateOf(settings[keySaveKey] ?: "") }
            OutlinedTextField(
                value = keyValue,
                onValueChange = {
                    keyValue = it
                    viewModel.saveAppSetting(keySaveKey, it)
                },
                modifier = Modifier.fillMaxWidth(),
                visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = accentColor, unfocusedBorderColor = tokens.border),
                textStyle = TextStyle(fontSize = 13.sp, color = tokens.textPrimary)
            )

            val modelKey = when(currentProvider) {
                "OpenAI" -> SettingsRepository.KEY_MODEL_OPENAI
                "Anthropic Claude" -> SettingsRepository.KEY_MODEL_CLAUDE
                "Groq" -> SettingsRepository.KEY_MODEL_GROQ
                "OpenRouter" -> SettingsRepository.KEY_MODEL_OPENROUTER
                else -> SettingsRepository.KEY_MODEL_GEMINI
            }
            val currentModel = settings[modelKey] ?: ""
            Text("Model", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = tokens.textSecondary)
            // Keep the model name in local state (keyed by provider+settings)
            // instead of binding straight to the async StateFlow value, so
            // fast typing isn't clobbered by the save round-trip — matching
            // how the API-key field above behaves.
            var modelValue by remember(modelKey, settings) { mutableStateOf(currentModel) }
            OutlinedTextField(
                value = modelValue,
                onValueChange = {
                    modelValue = it
                    viewModel.saveAppSetting(modelKey, it)
                },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = accentColor, unfocusedBorderColor = tokens.border),
                textStyle = TextStyle(fontSize = 13.sp, color = tokens.textPrimary)
            )
        }

        // --- Voice ---
        // A curated set of local voices. Each card shows the name and a
        // description, marks the selected one, and has its own Preview button.
        SettingsSectionHeader("Voice & Speech")
        GlassmorphicContainer(modifier = Modifier.fillMaxWidth(), borderColor = tokens.border) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                FeatureToggle(label = "Read replies aloud", checked = settings[SettingsRepository.KEY_TTS_ENABLED] == "true") { viewModel.saveAppSetting(SettingsRepository.KEY_TTS_ENABLED, it.toString()) }

                HorizontalDivider(color = tokens.border)
                FeatureToggle(
                    label = "Hey Surge (hands-free wake word)",
                    checked = viewModel.wakeWordEnabled
                ) { viewModel.updateWakeWordEnabled(it) }
                Text(
                    if (viewModel.wakeWordEnabled) {
                        viewModel.wakeStatusText
                    } else {
                        "Off by default. When on, Android shows a foreground notification and the microphone stays open only for the \u201cHey Surge\u201d detector."
                    },
                    fontSize = 11.sp,
                    color = tokens.textMuted
                )

                val voicesEnabled = settings[SettingsRepository.KEY_TTS_ENABLED] == "true"
                val currentVoice = settings[SettingsRepository.KEY_VOICE_NAME] ?: SurgeVoices.DEFAULT.id

                Text("Voices come from Kokoro, Surge's offline voice engine \u2014 nothing is sent to the internet.", fontSize = 12.sp, color = tokens.textMuted)

                val kokoroNotice = viewModel.kokoroTtsNotice
                if (kokoroNotice != null) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Icon(
                            imageVector = Icons.Default.Info,
                            contentDescription = null,
                            tint = tokens.danger,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            "Local offline voice is unavailable (${kokoroNotice}) - replies use the system voice.",
                            fontSize = 12.sp,
                            color = tokens.danger
                        )
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SurgeVoices.ALL.forEach { voice ->
                        VoiceSelectCard(
                            voice = voice,
                            isSelected = currentVoice.equals(voice.id, ignoreCase = true),
                            enabled = voicesEnabled,
                            accentColor = accentColor,
                            onSelect = {
                                haptics.select()
                                viewModel.saveAppSetting(SettingsRepository.KEY_VOICE_NAME, voice.id)
                            },
                            onPreview = { viewModel.previewVoice(voice.id) }
                        )
                    }
                }

                Text("Replies are read at Surge's natural speaking pace.", fontSize = 12.sp, color = tokens.textMuted)
            }
        }

        // --- Notifications (collapsed; the center stays one tap away) ---
        SettingsSectionHeader("Notifications")
        SettingsGroup(title = "Notifications") {
            val masterOn = settings[SettingsRepository.KEY_NOTIFICATIONS_MASTER] != "false"
            FeatureToggle(label = "Notifications", checked = masterOn) {
                viewModel.saveAppSetting(SettingsRepository.KEY_NOTIFICATIONS_MASTER, it.toString())
            }
            Text("Master switch — off silences every completion notification below.", fontSize = 11.sp, color = tokens.textMuted)
            HorizontalDivider(color = tokens.border)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { showNotificationCenter = true }
                    .padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Notifications, contentDescription = null, modifier = Modifier.size(18.dp), tint = tokens.textSecondary)
                    Spacer(modifier = Modifier.width(10.dp))
                    Text("View activity", fontSize = 14.sp, color = tokens.textPrimary)
                    if (notifications.isNotEmpty()) {
                        Spacer(modifier = Modifier.width(8.dp))
                        Box(modifier = Modifier.size(6.dp).background(accentColor, CircleShape))
                    }
                }
                Icon(Icons.Default.ChevronRight, contentDescription = null, modifier = Modifier.size(18.dp), tint = tokens.textMuted)
            }
            HorizontalDivider(color = tokens.border)
            Text("Notify me when a … finishes", fontSize = 12.sp, color = tokens.textMuted)
            FeatureToggle(label = "Chat reply", checked = settings[SettingsRepository.KEY_NOTIFY_RESPONSE] == "true", enabled = masterOn) { viewModel.saveAppSetting(SettingsRepository.KEY_NOTIFY_RESPONSE, it.toString()) }
            FeatureToggle(label = "Picture is generated", checked = settings[SettingsRepository.KEY_NOTIFY_IMAGE] == "true", enabled = masterOn) { viewModel.saveAppSetting(SettingsRepository.KEY_NOTIFY_IMAGE, it.toString()) }
            FeatureToggle(label = "File analysis", checked = settings[SettingsRepository.KEY_NOTIFY_FILE] == "true", enabled = masterOn) { viewModel.saveAppSetting(SettingsRepository.KEY_NOTIFY_FILE, it.toString()) }
        }

        if (showNotificationCenter) {
            NotificationCenterDialog(notifications = notifications, onDismiss = { showNotificationCenter = false }, viewModel = viewModel)
        }

        if (showCreatePin) {
            CreatePinDialog(
                onConfirm = { pin ->
                    viewModel.setSecurityPin(pin)
                    showCreatePin = false
                    Toast.makeText(context, "App lock is on.", Toast.LENGTH_SHORT).show()
                },
                onDismiss = { showCreatePin = false }
            )
        }
        if (showManagePin) {
            ManagePinDialog(
                onChange = { showManagePin = false; showChangePin = true },
                onRemove = { showManagePin = false; showRemovePin = true },
                onDismiss = { showManagePin = false }
            )
        }
        if (showChangePin) {
            ChangePinDialog(
                viewModel = viewModel,
                onVerifyCurrent = { viewModel.verifySecurityPin(it) },
                onConfirm = { newPin ->
                    viewModel.setSecurityPin(newPin)
                    showChangePin = false
                    Toast.makeText(context, "PIN changed.", Toast.LENGTH_SHORT).show()
                },
                onDismiss = { showChangePin = false }
            )
        }
        if (showRemovePin) {
            RemovePinDialog(
                viewModel = viewModel,
                onVerifyCurrent = { viewModel.verifySecurityPin(it) },
                onConfirm = {
                    viewModel.clearSecurityPin()
                    showRemovePin = false
                    Toast.makeText(context, "App lock is off.", Toast.LENGTH_SHORT).show()
                },
                onDismiss = { showRemovePin = false }
            )
        }
        if (showLockTimeout && hasPin) {
            LockTimeoutDialog(
                current = settings[SettingsRepository.KEY_LOCK_TIMEOUT] ?: "0",
                onSelect = { viewModel.setLockTimeout(it) },
                onDismiss = { showLockTimeout = false }
            )
        }

        // --- Haptics (master switch; every feedback bucket respects it) ---
        SettingsSectionHeader("Feedback")
        SettingsGroup(title = "Feedback") {
            FeatureToggle(
                label = "Haptic feedback",
                checked = settings[SettingsRepository.KEY_HAPTICS_ENABLED] != "false"
            ) { viewModel.saveAppSetting(SettingsRepository.KEY_HAPTICS_ENABLED, it.toString()) }
            Text(
                "Subtle vibrations for taps, sends, confirmations and errors. Turning this off silences every haptic in Surge — chat, navigation and App Lock alike.",
                fontSize = 11.sp,
                color = tokens.textMuted
            )
        }

        // --- Privacy & Data (collapsed) ---
        SettingsSectionHeader("Privacy & Security")
        SettingsGroup(title = "Privacy & Security") {
            SettingsSubLabel("Privacy")
            Text(
                "Local-first by default: chats, memories, pictures and files stay on this device. Only the prompt you send (plus any attachment) goes to the AI provider you selected, under that provider's terms.",
                fontSize = 12.sp,
                color = tokens.textSecondary
            )

            HorizontalDivider(color = tokens.border)

            SettingsSubLabel("Security")
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { if (hasPin) showManagePin = true else showCreatePin = true }
                    .padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("App lock (PIN)", fontSize = 14.sp, color = tokens.textPrimary)
                    Text(
                        if (hasPin) "A PIN is protecting Surge." else "No PIN set yet. Tap to set one.",
                        fontSize = 11.sp,
                        color = tokens.textMuted
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (hasPin) accentColor.copy(0.15f) else tokens.surfaceVariant)
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Text(if (hasPin) "On" else "Off", fontSize = 11.sp, fontWeight = FontWeight.Medium, color = if (hasPin) accentColor else tokens.textSecondary)
                }
            }
            Text("Your PIN is stored as an encrypted salted hash and never leaves the device.", fontSize = 11.sp, color = tokens.textMuted)

            if (hasPin) {
                HorizontalDivider(color = tokens.border)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showLockTimeout = true }
                        .padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Lock timeout", fontSize = 14.sp, color = tokens.textPrimary)
                        Text(
                            lockTimeoutLabel(settings[SettingsRepository.KEY_LOCK_TIMEOUT] ?: "0"),
                            fontSize = 11.sp,
                            color = tokens.textMuted
                        )
                    }
                    Icon(Icons.Default.ChevronRight, contentDescription = null, modifier = Modifier.size(18.dp), tint = tokens.textMuted)
                }

                HorizontalDivider(color = tokens.border)
                FeatureToggle(
                    label = "Lock when the screen turns off",
                    checked = settings[SettingsRepository.KEY_LOCK_ON_SCREEN_OFF] != "false"
                ) { viewModel.setLockOnScreenOff(it) }
                Text(
                    "Surge locks the moment the device display goes dark, so the unlocked session dies with it.",
                    fontSize = 11.sp,
                    color = tokens.textMuted
                )

                HorizontalDivider(color = tokens.border)
                FeatureToggle(
                    label = "Lock every time",
                    checked = settings[SettingsRepository.KEY_LOCK_EVERY_TIME] == "true"
                ) { viewModel.setLockEveryTime(it) }
                Text(
                    "Ask for your PIN on every return — switching apps or leaving Surge — regardless of the timeout above.",
                    fontSize = 11.sp,
                    color = tokens.textMuted
                )
            }

            HorizontalDivider(color = tokens.border)
            SettingsSubLabel("Android Control")
            val controlOn = settings[SettingsRepository.KEY_ANDROID_CONTROL_ENABLED] == "true"
            FeatureToggle(
                label = "Let Surge read the screen and tap for me",
                checked = controlOn
            ) { enabled ->
                viewModel.saveAppSetting(
                    SettingsRepository.KEY_ANDROID_CONTROL_ENABLED,
                    enabled.toString()
                )
                if (enabled) {
                    // Android never lets an app switch accessibility on for
                    // itself. Opening system Settings is the only honest path.
                    Toast.makeText(
                        context,
                        "Now allow Surge Android Control in Accessibility settings.",
                        Toast.LENGTH_LONG
                    ).show()
                    runCatching {
                        context.startActivity(
                            Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }
                }
            }
            Text(
                "Surge can describe what's on screen and perform taps, scrolling and typing only after you allow it in Android's Accessibility settings. Surge never enables it for you, and taps that change data always ask first.",
                fontSize = 11.sp,
                color = tokens.textMuted
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        runCatching {
                            context.startActivity(
                                Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }
                    }
                    .padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Default.ChevronRight,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = tokens.textSecondary
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text("Open Android Accessibility settings", fontSize = 14.sp, color = tokens.textPrimary)
                }
                Icon(Icons.Default.ChevronRight, contentDescription = null, modifier = Modifier.size(18.dp), tint = tokens.textMuted)
            }
        }
        SettingsSectionHeader("Your Data")
        SettingsGroup(title = "Your Data") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        scope.launch {
                            val text = viewModel.buildAllChatsExportText()
                            if (text.isNotBlank()) {
                                com.example.util.ShareUtils.shareText(context, text, "Share all chats")
                            } else {
                                Toast.makeText(context, "No chats to export.", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                    .padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp), tint = tokens.textSecondary)
                    Spacer(modifier = Modifier.width(10.dp))
                    Text("Export all chats", fontSize = 14.sp, color = tokens.textPrimary)
                }
                Icon(Icons.Default.ChevronRight, contentDescription = null, modifier = Modifier.size(18.dp), tint = tokens.textMuted)
            }

            HorizontalDivider(color = tokens.border)

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { viewModel.openScreen("memories") }
                    .padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Psychology, contentDescription = null, modifier = Modifier.size(18.dp), tint = tokens.textSecondary)
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Text("Memories", fontSize = 14.sp, color = tokens.textPrimary)
                        Text("${viewModel.memories.value.size} saved", fontSize = 11.sp, color = tokens.textMuted)
                    }
                }
                Icon(Icons.Default.ChevronRight, contentDescription = null, modifier = Modifier.size(18.dp), tint = tokens.textMuted)
            }
            HorizontalDivider(color = tokens.border)

            SettingsSubLabel("Danger Zone")
// "Delete all chats" \u2014 a hard reset. Red to signal it's destructive;
            // requires confirmation before anything is actually removed.
            var showDeleteAllConfirm by remember { mutableStateOf(false) }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { showDeleteAllConfirm = true }
                    .padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error)
                    Spacer(modifier = Modifier.width(10.dp))
                    Text("Delete all chats", fontSize = 14.sp, color = MaterialTheme.colorScheme.error)
                }
                Icon(Icons.Default.ChevronRight, contentDescription = null, modifier = Modifier.size(18.dp), tint = tokens.textMuted)
            }
            Text("Your data stays on your device unless you send it to an AI provider.", fontSize = 11.sp, color = tokens.textMuted)

            if (showDeleteAllConfirm) {
                AlertDialog(
                    onDismissRequest = { showDeleteAllConfirm = false },
                    title = { Text("Delete all chats?") },
                    text = { Text("This permanently removes every conversation and message. This can\u2019t be undone.") },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                showDeleteAllConfirm = false
                                viewModel.deleteAllChats()
                            },
                            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                        ) {
                            Text("Delete", fontWeight = FontWeight.SemiBold)
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { showDeleteAllConfirm = false }) { Text("Cancel") }
                    }
                )
            }

        }
        SettingsSectionHeader("Storage")
        SettingsGroup(title = "Storage") {
Text("Storage", fontSize = 12.sp, color = tokens.textMuted)
            val convsCount = viewModel.conversations.value.size
            val imgsCount = viewModel.savedImages.value.size
            val filessCount = viewModel.libraryFiles.value.size
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Conversations", fontSize = 13.sp, color = tokens.textPrimary)
                Text("$convsCount", fontSize = 13.sp, color = tokens.textSecondary, fontWeight = FontWeight.Medium)
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Generated pictures", fontSize = 13.sp, color = tokens.textPrimary)
                Text("$imgsCount", fontSize = 13.sp, color = tokens.textSecondary, fontWeight = FontWeight.Medium)
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Files & documents", fontSize = 13.sp, color = tokens.textPrimary)
                Text("$filessCount", fontSize = 13.sp, color = tokens.textSecondary, fontWeight = FontWeight.Medium)
            }

        }
        SettingsSectionHeader("Diagnostics")
        SettingsGroup(title = "Diagnostics") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { viewModel.openScreen("diagnostics") }
                    .padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.MonitorHeart, contentDescription = null, modifier = Modifier.size(18.dp), tint = tokens.textSecondary)
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Text("Device diagnostics", fontSize = 14.sp, color = tokens.textPrimary)
                        Text("Battery, memory, storage, CPU, network", fontSize = 11.sp, color = tokens.textMuted)
                    }
                }
                Icon(Icons.Default.ChevronRight, contentDescription = null, modifier = Modifier.size(18.dp), tint = tokens.textMuted)
            }
        }
        SettingsSectionHeader("Legal")
        SettingsGroup(title = "Legal") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { viewModel.openScreen("terms") }
                    .padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Description, contentDescription = null, modifier = Modifier.size(18.dp), tint = tokens.textSecondary)
                    Spacer(modifier = Modifier.width(10.dp))
                    Text("Terms & Conditions", fontSize = 14.sp, color = tokens.textPrimary)
                }
                Icon(Icons.Default.ChevronRight, contentDescription = null, modifier = Modifier.size(18.dp), tint = tokens.textMuted)
            }

            HorizontalDivider(color = tokens.border)

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { viewModel.openScreen("privacy") }
                    .padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.PrivacyTip, contentDescription = null, modifier = Modifier.size(18.dp), tint = tokens.textSecondary)
                    Spacer(modifier = Modifier.width(10.dp))
                    Text("Privacy & Data README", fontSize = 14.sp, color = tokens.textPrimary)
                }
                Icon(Icons.Default.ChevronRight, contentDescription = null, modifier = Modifier.size(18.dp), tint = tokens.textMuted)
            }

            HorizontalDivider(color = tokens.border)

            // Copyright & DMCA lives as section 11 of the bundled Terms; the
            // row deep-links there rather than duplicating the document.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { viewModel.openScreen("terms") }
                    .padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Copyright, contentDescription = null, modifier = Modifier.size(18.dp), tint = tokens.textSecondary)
                    Spacer(modifier = Modifier.width(10.dp))
                    Text("Copyright & DMCA", fontSize = 14.sp, color = tokens.textPrimary)
                }
                Icon(Icons.Default.ChevronRight, contentDescription = null, modifier = Modifier.size(18.dp), tint = tokens.textMuted)
            }

            HorizontalDivider(color = tokens.border)

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        try {
                            context.startActivity(
                                Intent(
                                    Intent.ACTION_SENDTO,
                                    "mailto:${com.example.ui.screens.SUPPORT_EMAIL}".toUri()
                                )
                            )
                        } catch (_: Exception) {
                            Toast.makeText(context, "No email app found.", Toast.LENGTH_SHORT).show()
                        }
                    }
                    .padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.MailOutline, contentDescription = null, modifier = Modifier.size(18.dp), tint = tokens.textSecondary)
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Text("Contact", fontSize = 14.sp, color = tokens.textPrimary)
                        Text(com.example.ui.screens.SUPPORT_EMAIL, fontSize = 11.sp, color = tokens.textMuted)
                    }
                }
                Icon(Icons.Default.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp), tint = tokens.textMuted)
            }
        }

        // --- Account ---
        // Account is local-first and optional. The signed-in state, sync status
        // and the create / sign-in flows live in the Surge Account screen; here
        // we surface a compact summary and a manage link so Settings always
        // reflects the real account state (single source of truth).
        SettingsSectionHeader("Surge Account")
        Spacer(modifier = Modifier.height(2.dp))
        GlassmorphicContainer(modifier = Modifier.fillMaxWidth(), borderColor = tokens.border) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { viewModel.openScreen("account") }
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val account = viewModel.currentAccount
                val signedIn = account != null
                var avatarFailed by remember(account?.avatarUri) { mutableStateOf(false) }
                val avatarUri = account?.avatarUri?.takeIf { !avatarFailed }
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(if (signedIn) accentColor.copy(alpha = 0.85f) else tokens.surfaceVariant),
                    contentAlignment = Alignment.Center
                ) {
                    val initial = account?.initial
                    when {
                        avatarUri != null -> {
                            AsyncImage(
                                model = avatarUri,
                                contentDescription = "Profile picture",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                                onError = { avatarFailed = true }
                            )
                        }
                        signedIn && initial != null -> {
                            Text(initial.toString(), fontSize = 16.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimary)
                        }
                        else -> {
                            Text("@", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = accentColor)
                        }
                    }
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        if (signedIn) "Surge Account" else "Surge Account",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = tokens.textPrimary
                    )
                    Text(
                        if (signedIn) (account?.email ?: "Signed in") else "Local-first \u2014 sign in to sync",
                        fontSize = 12.sp,
                        color = tokens.textSecondary
                    )
                    if (signedIn && !com.example.account.AccountBackendFactory.isUsingSupabase) {
                        Text(
                            "On-device cloud (hosted sync not configured)",
                            fontSize = 11.sp,
                            color = tokens.textSecondary
                        )
                    }
                }
                Icon(
                    Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = tokens.textMuted
                )
            }
        }
        SettingsSectionHeader("About")
        Spacer(modifier = Modifier.height(2.dp))
        GlassmorphicContainer(modifier = Modifier.fillMaxWidth(), borderColor = tokens.border) {
            Column(modifier = Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SurgeLogo(modifier = Modifier.height(56.dp))
                Text("Designed by Trishan Dey", fontSize = 12.sp, color = tokens.textMuted)
                Text("Version ${com.example.BuildConfig.VERSION_NAME}", fontSize = 11.sp, color = tokens.textMuted.copy(alpha = 0.7f), modifier = Modifier.padding(top = 2.dp))
            }
        }
    }
}

@Composable
fun FeatureToggle(label: String, checked: Boolean, enabled: Boolean = true, onCheckedChange: (Boolean) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.45f), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 14.sp, color = SurgeTheme.tokens.textPrimary)
        Switch(checked = checked, enabled = enabled, onCheckedChange = onCheckedChange)
    }
}

/** One selectable voice in the Voice & Speech list: preview, select. */
@Composable
private fun VoiceSelectCard(
    voice: com.example.voice.SurgeVoice,
    isSelected: Boolean,
    enabled: Boolean,
    accentColor: Color,
    onSelect: () -> Unit,
    onPreview: () -> Unit
) {
    val tokens = SurgeTheme.tokens
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (isSelected) tokens.accentSoft else tokens.surfaceVariant.copy(alpha = 0.5f))
            .border(
                width = if (isSelected) 1.dp else 1.dp,
                color = if (isSelected) accentColor.copy(alpha = 0.7f) else tokens.border,
                shape = RoundedCornerShape(12.dp)
            )
            .clickable(enabled = enabled) { onSelect() }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(voice.displayName, fontSize = 14.sp, fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium, color = if (isSelected) accentColor else tokens.textPrimary)
                if (isSelected) {
                    Icon(Icons.Default.CheckCircle, contentDescription = "Selected", modifier = Modifier.size(14.dp), tint = accentColor)
                }
            }
            Text(voice.description, fontSize = 11.sp, color = tokens.textMuted)
        }
        TextButton(
            onClick = onPreview,
            enabled = enabled,
            colors = ButtonDefaults.textButtonColors(contentColor = accentColor)
        ) {
            Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("Preview", fontSize = 12.sp)
        }
    }
}

@Composable
fun SettingsSectionHeader(text: String) {
    val tokens = SurgeTheme.tokens
    Row(
        modifier = Modifier.padding(top = 10.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .size(width = 3.dp, height = 14.dp)
                .clip(CircleShape)
                .background(tokens.accent)
        )
        Text(
            text = text.uppercase(java.util.Locale.ROOT),
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            color = tokens.textSecondary,
            letterSpacing = 1.2.sp
        )
    }
}

@Composable
private fun SettingsSubLabel(text: String) {
    Text(
        text = text.uppercase(java.util.Locale.ROOT),
        fontSize = 10.sp,
        fontWeight = FontWeight.SemiBold,
        color = SurgeTheme.tokens.textMuted,
        letterSpacing = 0.8.sp,
        modifier = Modifier.padding(top = 4.dp, bottom = 2.dp)
    )
}

/**
 * A labeled, collapsed-by-default group \u2014 the core of Settings'
 * progressive disclosure. The header stays visible as the heading; the
 * body expands only when tapped, so rarely-changed controls never crowd
 * the everyday settings at once.
 */
@Composable
private fun SettingsGroup(
    title: String,
    initiallyExpanded: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    val tokens = SurgeTheme.tokens
    var expanded by remember { mutableStateOf(initiallyExpanded) }
    GlassmorphicContainer(modifier = Modifier.fillMaxWidth(), borderColor = tokens.border) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 14.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(title, fontSize = 14.sp, color = tokens.textPrimary)
                Icon(
                    Icons.Default.KeyboardArrowDown,
                    contentDescription = if (expanded) "Collapse" else "Expand",
                    modifier = Modifier.size(18.dp).graphicsLayer { rotationZ = if (expanded) 0f else -90f },
                    tint = tokens.textMuted
                )
            }
            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(tween(SurgeMotion.StandardMs, easing = SurgeMotion.EaseStandard)) + fadeIn(tween(SurgeMotion.StandardMs, easing = SurgeMotion.EaseStandard)),
                exit = shrinkVertically(tween(SurgeMotion.FastMs, easing = SurgeMotion.EaseStandard)) + fadeOut(tween(SurgeMotion.FastMs, easing = SurgeMotion.EaseStandard))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, end = 14.dp)
                        .padding(bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    content = content
                )
            }
        }
    }
}

@Composable
private fun PinField(
    value: String,
    label: String,
    onValueChange: (String) -> Unit
) {
    OutlinedTextField(
        value = value,
        onValueChange = { onValueChange(it.filter(Char::isDigit).take(4)) },
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
        visualTransformation = PasswordVisualTransformation(),
        textStyle = TextStyle(fontSize = 18.sp, fontFamily = FontFamily.Monospace, letterSpacing = 4.sp),
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun CreatePinDialog(
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var pin by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Set a PIN") },
        text = {
            Column {
                Text("Choose a 4-digit PIN. Surge will ask for it every time the app opens.", fontSize = 13.sp)
                Spacer(modifier = Modifier.height(12.dp))
                PinField(value = pin, label = "New PIN", onValueChange = { pin = it })
                Spacer(modifier = Modifier.height(8.dp))
                PinField(value = confirm, label = "Confirm PIN", onValueChange = { confirm = it })
                error?.let {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                when {
                    pin.length != 4 || confirm.length != 4 ->
                        error = "Enter a 4-digit PIN in both fields."
                    pin != confirm ->
                        error = "PINs don't match."
                    else -> onConfirm(pin)
                }
            }) { Text("Turn on") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun ManagePinDialog(
    onChange: () -> Unit,
    onRemove: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("App lock (PIN)") },
        text = {
            Column {
                Text("A PIN is protecting Surge. You can change it or turn the app lock off.", fontSize = 13.sp)
                Spacer(modifier = Modifier.height(8.dp))
                TextButton(onClick = { onChange() }, modifier = Modifier.fillMaxWidth()) { Text("Change PIN") }
                TextButton(onClick = { onRemove() }, modifier = Modifier.fillMaxWidth()) { Text("Remove PIN", color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun ChangePinDialog(
    viewModel: SurgeViewModel,
    onVerifyCurrent: (String) -> Boolean,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var current by remember { mutableStateOf("") }
    var newPin by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Change PIN") },
        text = {
            Column {
                Text("Enter your current PIN, then choose a new 4-digit PIN.", fontSize = 13.sp)
                Spacer(modifier = Modifier.height(12.dp))
                PinField(value = current, label = "Current PIN", onValueChange = { current = it })
                Spacer(modifier = Modifier.height(8.dp))
                PinField(value = newPin, label = "New PIN", onValueChange = { newPin = it })
                Spacer(modifier = Modifier.height(8.dp))
                PinField(value = confirm, label = "Confirm new PIN", onValueChange = { confirm = it })
                error?.let {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                when {
                    current.length != 4 ->
                        error = "Enter your current 4-digit PIN."
                    !onVerifyCurrent(current) ->
                        error = if (viewModel.pinLockedOutRemainingMillis() > 0) {
                            "Too many incorrect PINs. Try again in a moment."
                        } else {
                            "That PIN doesn't match."
                        }
                    newPin.length != 4 || confirm.length != 4 ->
                        error = "Enter a 4-digit PIN in the new fields."
                    newPin != confirm ->
                        error = "New PINs don't match."
                    else -> onConfirm(newPin)
                }
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun RemovePinDialog(
    viewModel: SurgeViewModel,
    onVerifyCurrent: (String) -> Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    var current by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Remove app lock") },
        text = {
            Column {
                Text("Enter your PIN to turn off the App lock.", fontSize = 13.sp)
                Spacer(modifier = Modifier.height(12.dp))
                PinField(value = current, label = "Current PIN", onValueChange = { current = it })
                error?.let {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (current.length != 4) {
                    error = "Enter your current 4-digit PIN."
                } else if (!onVerifyCurrent(current)) {
                    error = if (viewModel.pinLockedOutRemainingMillis() > 0) {
                        "Too many incorrect PINs. Try again in a moment."
                    } else {
                        "That PIN doesn't match."
                    }
                } else {
                    onConfirm()
                }
            }) { Text("Remove") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

/**
 * Human label for the stored grace period. Everything is seconds now, and the
 * values match [SurgeViewModel.LOCK_TIMEOUT_OPTIONS], so a label can never
 * describe a timeout the app refuses to store.
 */
private fun lockTimeoutLabel(value: String): String = when (value) {
    "0" -> "Immediately"
    "5" -> "After 5 seconds"
    "10" -> "After 10 seconds"
    "15" -> "After 15 seconds"
    "30" -> "After 30 seconds"
    else -> "After ${value.toIntOrNull() ?: 0} seconds"
}

@Composable
private fun LockTimeoutDialog(
    current: String,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    // Seconds only — short, practical intervals. The old dialog listed
    // 1/5/15/30 minutes while the setter accepted seconds, so every minute
    // option was silently rejected and the timeout never actually changed.
    val options = listOf(
        0 to "Immediately",
        5 to "After 5 seconds",
        10 to "After 10 seconds",
        15 to "After 15 seconds",
        30 to "After 30 seconds"
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Lock timeout") },
        text = {
            Column {
                Text("How long Surge can be away before it asks for your PIN again.", fontSize = 13.sp)
                Spacer(modifier = Modifier.height(8.dp))
                options.forEach { (seconds, label) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                onSelect(seconds)
                                onDismiss()
                            }
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = label,
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        if (current == seconds.toString()) {
                            Icon(Icons.Default.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } }
    )
}