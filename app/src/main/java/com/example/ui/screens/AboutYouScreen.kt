package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.SettingsRepository
import com.example.ui.SurgeViewModel
import com.example.ui.surgeSafeArea
import com.example.ui.components.GlassmorphicContainer
import com.example.ui.components.GlassScreenHeader
import com.example.ui.components.SurgeLogo
import com.example.ui.theme.SurgeTheme

/**
 * "Make it feel like a personal AI profile" \u2014 About You is now its own
 * sidebar destination (not a buried Settings form). Everything here is
 * optional; Surge only ever uses what the person fills in.
 *
 * The enumeration-style fields (communication style, learning style,
 * languages, interests) are offered as tap-to-fill suggestion chips so the
 * profile reads as an inviting personal card rather than a dense settings
 * list \u2014 chips fill the field and can be further edited in the text box.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutYouScreen(
    viewModel: SurgeViewModel,
    modifier: Modifier = Modifier
) {
    val tokens = SurgeTheme.tokens
    val accentColor = tokens.accent
    val settings by viewModel.settingsMap.collectAsState()
    val scrollState = rememberScrollState()

    val displayName = settings[SettingsRepository.KEY_USER_NAME]?.takeIf { it.isNotBlank() } ?: "the person I am chatting with"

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
            title = "About You",
            subtitle = "What Surge knows and remembers",
            onBack = { viewModel.goBack() }
        )

        // --- Profile header card ---
        GlassmorphicContainer(modifier = Modifier.fillMaxWidth(), borderColor = tokens.border) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                SurgeLogo(modifier = Modifier.height(64.dp), accentColor = accentColor)
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    "Hi, I'm Surge \u2014 nice to meet $displayName",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = tokens.textPrimary,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    "Everything is optional \u2014 and only used to make replies better.",
                    fontSize = 12.sp,
                    color = tokens.textMuted,
                    lineHeight = 17.sp,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
            }
        }

        // --- Basic: who the person is ---
        SectionLabel("Basic")
        GlassmorphicContainer(modifier = Modifier.fillMaxWidth(), borderColor = tokens.border) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ProfileField(
                    label = "Your name",
                    keyName = SettingsRepository.KEY_USER_NAME,
                    placeholder = "What should Surge call you?",
                    settings = settings,
                    viewModel = viewModel,
                    accentColor = accentColor,
                    tokens = tokens
                )
                ProfileField(
                    label = "Interests",
                    keyName = SettingsRepository.KEY_USER_INTERESTS,
                    placeholder = "e.g. hiking, sci-fi, Android dev",
                    settings = settings,
                    viewModel = viewModel,
                    accentColor = accentColor,
                    tokens = tokens
                )
                SuggestionChips(
                    suggestions = listOf("Technology", "Art & design", "Fitness & health", "Travel", "Gaming", "Science"),
                    current = settings[SettingsRepository.KEY_USER_INTERESTS] ?: "",
                    keyName = SettingsRepository.KEY_USER_INTERESTS,
                    viewModel = viewModel
                )
                ProfileField(
                    label = "Languages",
                    keyName = SettingsRepository.KEY_USER_LANGUAGES,
                    placeholder = "e.g. English, Hindi",
                    settings = settings,
                    viewModel = viewModel,
                    accentColor = accentColor,
                    tokens = tokens
                )
            }
        }

        // --- How Surge Responds: how answers should feel ---
        SectionLabel("How Surge Responds")
        GlassmorphicContainer(modifier = Modifier.fillMaxWidth(), borderColor = tokens.border) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ProfileField(
                    label = "Communication style",
                    keyName = SettingsRepository.KEY_USER_COMM_STYLE,
                    placeholder = "e.g. concise, casual, detailed",
                    settings = settings,
                    viewModel = viewModel,
                    accentColor = accentColor,
                    tokens = tokens
                )
                SuggestionChips(
                    suggestions = listOf("Concise", "Detailed", "Casual", "Friendly", "Professional"),
                    current = settings[SettingsRepository.KEY_USER_COMM_STYLE] ?: "",
                    keyName = SettingsRepository.KEY_USER_COMM_STYLE,
                    viewModel = viewModel
                )
                ProfileField(
                    label = "Learning style",
                    keyName = SettingsRepository.KEY_USER_LEARNING_STYLE,
                    placeholder = "e.g. step-by-step, examples first",
                    settings = settings,
                    viewModel = viewModel,
                    accentColor = accentColor,
                    tokens = tokens
                )
                SuggestionChips(
                    suggestions = listOf("Step-by-step", "Examples first", "High-level", "Hands-on"),
                    current = settings[SettingsRepository.KEY_USER_LEARNING_STYLE] ?: "",
                    keyName = SettingsRepository.KEY_USER_LEARNING_STYLE,
                    viewModel = viewModel
                )
            }
        }

        // --- Instructions: standing guidance for every reply ---
        SectionLabel("Instructions")
        GlassmorphicContainer(modifier = Modifier.fillMaxWidth(), borderColor = tokens.border) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ProfileField(
                    label = "Custom instructions",
                    keyName = SettingsRepository.KEY_USER_CUSTOM_INSTRUCTIONS,
                    placeholder = "Anything you always want me to keep in mind",
                    settings = settings,
                    viewModel = viewModel,
                    accentColor = accentColor,
                    tokens = tokens,
                    singleLine = false
                )
                ProfileField(
                    label = "Things to avoid",
                    keyName = SettingsRepository.KEY_USER_AVOID,
                    placeholder = "e.g. long intros, jargon",
                    settings = settings,
                    viewModel = viewModel,
                    accentColor = accentColor,
                    tokens = tokens
                )
            }
        }

        // --- Personalization: automatic learning toggle ---
        SectionLabel("Personalization")
        GlassmorphicContainer(modifier = Modifier.fillMaxWidth(), borderColor = tokens.border) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Let Surge learn automatically", fontSize = 14.sp, color = tokens.textPrimary)
                        Text("Remember useful details from chats without being asked", fontSize = 11.sp, color = tokens.textMuted)
                    }
                    Switch(
                        checked = settings[SettingsRepository.KEY_AUTO_LEARN_ENABLED] == "true",
                        onCheckedChange = { viewModel.saveAppSetting(SettingsRepository.KEY_AUTO_LEARN_ENABLED, it.toString()) }
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
        Text(
            "You can change any of this anytime \u2014 my memory of you updates instantly.",
            fontSize = 11.sp,
            color = tokens.textMuted,
            modifier = Modifier.fillMaxWidth(),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text.uppercase(java.util.Locale.ROOT),
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.8.sp,
        color = SurgeTheme.tokens.textMuted,
        modifier = Modifier.padding(start = 4.dp, bottom = 2.dp)
    )
}

/**
 * A single profile text field that saves on change. The `settings` map is
 * passed in so the remembered initial value tracks the stored one if a
 * suggestion chip updates the same key.
 */
@Composable
private fun ProfileField(
    label: String,
    keyName: String,
    placeholder: String,
    settings: Map<String, String>,
    viewModel: SurgeViewModel,
    accentColor: Color,
    tokens: com.example.ui.theme.ThemePack,
    singleLine: Boolean = true
) {
    Text(label, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = tokens.textSecondary)
    var value by remember(keyName, settings) { mutableStateOf(settings[keyName] ?: "") }
    OutlinedTextField(
        value = value,
        onValueChange = {
            value = it
            viewModel.saveAppSetting(keyName, it)
        },
        modifier = Modifier.fillMaxWidth(),
        placeholder = { Text(placeholder, fontSize = 13.sp, color = tokens.textMuted) },
        singleLine = singleLine,
        shape = RoundedCornerShape(12.dp),
        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = accentColor, unfocusedBorderColor = tokens.border),
        textStyle = TextStyle(fontSize = 14.sp, color = tokens.textPrimary)
    )
}

/**
 * Tap-to-fill suggestion chips for the enumeration-style profile fields.
 * A chip either appends to the comma-separated value (if not already
 * present) or clears/adds it, which keeps multi-value fields natural.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun SuggestionChips(
    suggestions: List<String>,
    current: String,
    keyName: String,
    viewModel: SurgeViewModel
) {
    val tokens = SurgeTheme.tokens
    val accentColor = tokens.accent
    val existing = current.split(",").map { it.trim() }.filter { it.isNotBlank() }.toMutableSet()

    androidx.compose.foundation.layout.FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        suggestions.forEach { chip ->
            val selected = chip in existing
            Surface(
                shape = RoundedCornerShape(50),
                color = if (selected) accentColor.copy(alpha = 0.15f) else tokens.surfaceVariant,
                border = androidx.compose.foundation.BorderStroke(
                    1.dp,
                    if (selected) accentColor.copy(alpha = 0.5f) else tokens.border
                ),
                modifier = Modifier.clickable(onClick = {
                    val copy = existing.toMutableSet()
                    if (selected) copy.remove(chip) else copy.add(chip)
                    viewModel.saveAppSetting(keyName, copy.joinToString(", "))
                })
            ) {
                Text(
                    chip,
                    fontSize = 12.sp,
                    color = if (selected) accentColor else tokens.textSecondary,
                    fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                )
            }
        }
    }
}
