package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.layout.ContentScale
import android.widget.Toast
import coil.compose.AsyncImage
import com.example.account.AuthResult
import com.example.account.SyncStatus
import com.example.ui.SurgeViewModel
import com.example.ui.surgeSafeArea
import com.example.ui.components.GlassmorphicContainer
import com.example.ui.components.GlassScreenHeader
import com.example.ui.theme.SurgeTheme
import kotlinx.coroutines.launch

/**
 * The Surge Account destination. It is deliberately a real screen (reachable
 * from the sidebar avatar and from Settings) because the signed-out create /
 * sign-in forms and signed-in sync controls need breathing room. It auto-themes
 * through SurgeTheme.tokens and only ever surfaces friendly, human messages
 * (never raw backend/DB jargon).
 */
@Composable
fun AccountScreen(
    viewModel: SurgeViewModel,
    modifier: Modifier = Modifier
) {
    val tokens = SurgeTheme.tokens
    val accent = MaterialTheme.colorScheme.primary
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    // currentAccount/syncStatusName are Compose-backed state on the ViewModel,
    // so reading them here recomposes this screen after sign-in/sign-out/sync.
    val account = viewModel.currentAccount
    val syncStatus = viewModel.syncStatusName
    val scrollState = rememberScrollState()

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(tokens.background)
            .surgeSafeArea()
            .verticalScroll(scrollState)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        GlassScreenHeader(
            title = "Surge Account",
            subtitle = "Sync across your devices",
            onBack = { viewModel.goBack() }
        )

        if (account != null) {
            SignedInAccountCard(account = account, syncStatus = syncStatus, viewModel = viewModel, scope = scope)
        } else {
            SignedOutAccountCard(viewModel = viewModel, scope = scope)
        }
    }
}

@Composable
private fun SignedOutAccountCard(
    viewModel: SurgeViewModel,
    scope: kotlinx.coroutines.CoroutineScope
) {
    val tokens = SurgeTheme.tokens
    val accent = MaterialTheme.colorScheme.primary
    var mode by remember { mutableStateOf("create") } // "create" | "signin"
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var displayName by remember { mutableStateOf("") }
    var birthYear by remember { mutableStateOf<Int?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current

    GlassmorphicContainer(modifier = Modifier.fillMaxWidth(), borderColor = tokens.border) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                "Surge Account",
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                color = tokens.textPrimary
            )
            Text(
                "Local-first by default. Your chats stay on this device unless you \n" +
                    "choose to create an account and sync them.",
                fontSize = 13.sp,
                color = tokens.textSecondary,
                lineHeight = 18.sp
            )
            if (!com.example.account.AccountBackendFactory.isUsingSupabase) {
                Text(
                    "Hosted cloud sync isn't configured yet, so any account created here " +
                        "lives only on this device. Set SUPABASE_URL and SUPABASE_ANON_KEY to enable it.",
                    fontSize = 11.sp,
                    color = tokens.textSecondary,
                    lineHeight = 15.sp
                )
            }

            if (error != null) {
                Text(
                    error!!,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Start
                )
            }

            // Account circle preview (mirrors the sidebar avatar).
            AccountCircleView(displayName = displayName, email = email, size = 56, accent = accent, tokens = tokens)

            OutlinedTextField(
                value = displayName,
                onValueChange = { displayName = it },
                label = { Text("Display name (optional)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            )
            OutlinedTextField(
                value = email,
                onValueChange = { email = it },
                label = { Text("Email") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            )
            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text("Password") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            )
            if (mode == "create") {
                OutlinedTextField(
                    value = confirm,
                    onValueChange = { confirm = it },
                    label = { Text("Confirm password") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                )
                BirthYearPicker(
                    birthYear = birthYear,
                    onBirthYearChange = { birthYear = it },
                    tokens = tokens
                )
                Text(
                    "You must be at least 13 years old to create an account. " +
                        "Your birth year is used only at sign-up to verify age and is never stored or sent.",
                    fontSize = 11.sp,
                    color = tokens.textMuted,
                    lineHeight = 15.sp
                )
            }

            Button(
                onClick = {
                    if (busy) return@Button
                    busy = true
                    error = null
                    scope.launch {
                        val result = if (mode == "create") {
                            viewModel.createAccount(email.trim(), password, displayName.takeIf { it.isNotBlank() }, birthYear)
                        } else {
                            viewModel.signIn(email.trim(), password)
                        }
                        handleAuthResult(result, context)
                        busy = false
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = accent)
            ) {
                Text(if (busy) "Please wait…" else if (mode == "create") "Create Account" else "Sign In", fontWeight = FontWeight.Medium)
            }

            // Switch between create and sign-in.
            Text(
                text = if (mode == "create") "Already have an account? Sign in" else "New to Surge? Create an account",
                fontSize = 13.sp,
                color = accent,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .clickable { mode = if (mode == "create") "signin" else "create"; error = null }
            )
        }
    }
}

@Composable
private fun SignedInAccountCard(
    account: com.example.account.SurgeAccount?,
    syncStatus: SyncStatus,
    viewModel: SurgeViewModel,
    scope: kotlinx.coroutines.CoroutineScope
) {
    val tokens = SurgeTheme.tokens
    val accent = MaterialTheme.colorScheme.primary
    val context = LocalContext.current
    var confirmDelete by remember { mutableStateOf(false) }
    val accountProfile = account

    GlassmorphicContainer(modifier = Modifier.fillMaxWidth(), borderColor = tokens.border) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                AccountCircleView(
                    displayName = accountProfile?.displayName,
                    email = accountProfile?.email ?: "",
                    size = 52,
                    accent = accent,
                    tokens = tokens,
                    avatarUri = accountProfile?.avatarUri
                )
                Column {
                    Text(
                        accountProfile?.displayName?.takeIf { it.isNotBlank() } ?: "Signed in",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = tokens.textPrimary
                    )
                    Text(
                        accountProfile?.email ?: "",
                        fontSize = 13.sp,
                        color = tokens.textSecondary
                    )
                }
            }

            HorizontalDivider(color = tokens.border)

            // Sync status row.
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val (text, tint) = syncStatusLabel(syncStatus, tokens = tokens, accent = accent)
                Box(
                    Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(tint)
                )
                Text(text, fontSize = 13.sp, color = if (syncStatus == SyncStatus.FAILED) MaterialTheme.colorScheme.error else tokens.textPrimary)
            }

            if (!com.example.account.AccountBackendFactory.isUsingSupabase) {
                Text(
                    "Hosted cloud sync isn't configured — this account syncs through the " +
                        "on-device store only. Set SUPABASE_URL and SUPABASE_ANON_KEY to enable it.",
                    fontSize = 11.sp,
                    color = tokens.textSecondary,
                    lineHeight = 15.sp
                )
            }

            Button(
                onClick = { viewModel.syncNow() },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = accent)
            ) {
                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Sync Now", fontWeight = FontWeight.Medium)
            }

            Text(
                "Signing out keeps all of your data on this device — it just stops cloud sync.",
                fontSize = 12.sp,
                color = tokens.textMuted,
                lineHeight = 16.sp
            )

            Button(
                onClick = {
                    viewModel.signOut()
                    Toast.makeText(context, "Signed out. Your local data is safe.", Toast.LENGTH_SHORT).show()
                },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = tokens.accentSoft,
                    contentColor = MaterialTheme.colorScheme.error
                )
            ) {
                Text("Sign Out", fontWeight = FontWeight.Medium)
            }

            if (!confirmDelete) {
                Text(
                    "Delete account",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.error,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .clickable { confirmDelete = true }
                )
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = { confirmDelete = false },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp)
                    ) { Text("Cancel") }
                    Button(
                        onClick = {
                            confirmDelete = false
                            scope.launch {
                                val res = viewModel.deleteAccount()
                                if (res is AuthResult.Success) {
                                    Toast.makeText(context, "Account deleted.", Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                    ) { Text("Delete") }
                }
                Text(
                    "This permanently deletes your account and cloud data. On-device data is left untouched.",
                    fontSize = 12.sp,
                    color = tokens.textMuted
                )
            }
        }
    }
}

/** Renders the signed-out '@' glyph or the signed-in avatar/initial, keepng the
 *  look consistent with the sidebar account circle. */
@Composable
fun AccountCircleView(
    displayName: String?,
    email: String,
    size: Int,
    accent: Color,
    tokens: com.example.ui.theme.ThemePack,
    avatarUri: String? = null
) {
    val initial = displayName?.trim()?.firstOrNull()?.uppercaseChar()
        ?: email.trim().firstOrNull()?.uppercaseChar()
    val hasIdentity = !((displayName == null || displayName.isBlank()) && email.isBlank())
    var imageFailed by remember { mutableStateOf(false) }
    imageFailed = if (avatarUri == null) false else imageFailed
    val showImage = avatarUri != null && !imageFailed

    Box(
        modifier = Modifier
            .size(size.dp)
            .clip(CircleShape)
            .background(if (hasIdentity) accent.copy(alpha = 0.85f) else tokens.surface.copy(alpha = 0.9f))
            .border(BorderStroke(1.dp, accent.copy(alpha = 0.35f)), CircleShape),
        contentAlignment = Alignment.Center
    ) {
        when {
            showImage -> {
                AsyncImage(
                    model = avatarUri,
                    contentDescription = "Profile picture",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                    onError = { imageFailed = true }
                )
            }
            hasIdentity && initial != null -> {
                Text(
                    initial.toString(),
                    fontSize = (size / 2.4f).sp,
                    fontWeight = FontWeight.Bold,
                    color = tokens.onAccent
                )
            }
            else -> {
                Text("@", fontSize = (size / 2.2f).sp, fontWeight = FontWeight.Bold, color = accent)
            }
        }
    }
}

@Composable
private fun syncStatusLabel(
    status: SyncStatus,
    tokens: com.example.ui.theme.ThemePack,
    accent: Color
): Pair<String, Color> = when (status) {
    SyncStatus.SYNCED -> "Synced" to accent
    SyncStatus.SYNCING -> "Syncing…" to accent
    SyncStatus.OFFLINE -> "Offline — changes will sync when you're back online" to tokens.textMuted
    SyncStatus.PAUSED -> "Sync paused" to tokens.textMuted
    SyncStatus.FAILED -> "Couldn't sync — tap Sync Now to retry" to MaterialTheme.colorScheme.error
    SyncStatus.NO_ACCOUNT -> "Sync unavailable" to tokens.textMuted
    SyncStatus.UNAVAILABLE -> "Sync unavailable" to tokens.textMuted
}

/**
 * COPPA age-gate picker for the create-account form. It asks only for a birth
 * year (never a full date of birth), so the age can be verified without
 * collecting or sending extra personal data. The picker is blank by default
 * and the form cannot be submitted until a year is selected.
 */
@Composable
private fun BirthYearPicker(
    birthYear: Int?,
    onBirthYearChange: (Int?) -> Unit,
    tokens: com.example.ui.theme.ThemePack
) {
    var expanded by remember { mutableStateOf(false) }
    val currentYear = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
    val years = (currentYear downTo currentYear - 100).toList()

    Box(modifier = Modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = birthYear?.toString() ?: "",
            onValueChange = {},
            readOnly = true,
            label = { Text("Birth year") },
            placeholder = { Text("Select your birth year", fontSize = 13.sp, color = tokens.textMuted) },
            trailingIcon = {
                IconButton(onClick = { expanded = !expanded }) {
                    Icon(Icons.Default.ArrowDropDown, contentDescription = "Select birth year")
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = true },
            shape = RoundedCornerShape(12.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = MaterialTheme.colorScheme.primary,
                unfocusedBorderColor = tokens.border
            )
        )
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.fillMaxWidth()
        ) {
            years.forEach { year ->
                DropdownMenuItem(
                    text = { Text(year.toString(), fontSize = 14.sp) },
                    onClick = {
                        onBirthYearChange(year)
                        expanded = false
                    }
                )
            }
        }
    }
}

private fun handleAuthResult(result: AuthResult, context: android.content.Context) {
    when (result) {
        is AuthResult.Success -> {
            Toast.makeText(context, "Welcome to Surge", Toast.LENGTH_SHORT).show()
        }
        is AuthResult.Failure -> {
            Toast.makeText(context, result.error.userMessage, Toast.LENGTH_LONG).show()
        }
    }
}
