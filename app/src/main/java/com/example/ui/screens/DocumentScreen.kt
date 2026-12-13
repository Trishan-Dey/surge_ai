package com.example.ui.screens

import android.content.Intent
import androidx.core.net.toUri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.PrivacyTip
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.SurgeViewModel
import com.example.ui.surgeSafeArea
import com.example.ui.components.GlassmorphicContainer
import com.example.ui.components.GlassScreenHeader
import com.example.ui.theme.SurgeTheme

/** The in-app contact address shared by documents and the Settings contact row. */
internal const val SUPPORT_EMAIL = "deytrishan2510@gmail.com"

/** The developer's name, used as the DMCA designated agent in the Terms. */
private const val DMCA_AGENT = "Trishan Dey"

/** A single section inside a bundled document: heading + body paragraphs. */
private data class DocSection(val heading: String, val body: List<String>)

/** A bullet list inside a document section. */
private data class DocBullets(val items: List<String>)

/** A single dedicated contact row (tappable, e.g. email). */
private data class DocContact(val label: String, val email: String)

/** One top-level block in a document, laid out sequentially. */
private sealed interface DocBlock {
    data class Section(val section: DocSection) : DocBlock
    data class Bullets(val bullets: DocBullets) : DocBlock
    data class Contact(val contact: DocContact) : DocBlock
}

/**
 * Locally bundled Terms & Conditions for Surge, described in plain,
 * honest terms that match what the app actually does. It deliberately does
 * not claim accounts, server-side storage, cloud sync, or telemetry because
 * none of those features exist.
 */
private val termsDocument: List<DocBlock> = listOf(
    DocBlock.Section(DocSection(
        "1. Acceptance of Terms",
        listOf(
            "By installing and using Surge (\"the App\"), you agree to these Terms & Conditions. If you do not agree, please do not use the App."
        )
    )),
    DocBlock.Section(DocSection(
        "2. The Service",
        listOf(
            "Surge is a local, on-device assistant that lets you have conversations, generate pictures, analyse files, and search your own content. Surge is local-first: it works fully on your device, without an account, and keeps your data on that device.",
            "When you request a response, Surge may send your prompt (and, where you choose, attached images or files) to a third-party AI provider that you select in Settings — Google Gemini, OpenAI, Anthropic Claude, Groq, or OpenRouter. The provider's own terms and privacy policy apply to that transmission.",
            "Signing in to a Surge account is optional. If you choose to sign in, Surge can synchronize your chats, memories, and saved content between your own devices. Your account data is scoped to you alone and is never shown to other users."
        )
    )),
    DocBlock.Section(DocSection(
        "3. Your Content & Cloud Sync",
        listOf(
            "Everything you type, generate, upload, bookmark, or save is stored on your device by default. Surge does not upload your chats, memories, files, or pictures to any Surge-operated cloud unless you choose to create an account and enable sync.",
            "When you sign in, the content you choose to sync is stored under your account so it can be restored on devices you sign in to. Synced content is associated with your account and is not shared with anyone else. Signing out keeps your on-device data intact — it simply stops sync. Deleting your account permanently removes your synced (cloud) data; content on the device itself is left untouched.",
            "You are responsible for the content you create and for making sure you have the right to use any files or images you upload."
        )
    )),
    DocBlock.Section(DocSection(
        "4. AI-Generated Content",
        listOf(
            "Replies and pictures are produced by third-party AI providers and are generated, not facts. Output may be inaccurate, outdated, or unsuitable for important decisions. You should independently verify any critical information and never rely on generated content alone for medical, legal, financial, or security decisions."
        )
    )),
    DocBlock.Section(DocSection(
        "5. Acceptable Use",
        listOf(
            "You agree not to use Surge to create or distribute unlawful content, content that infringes others' rights, or to engage in any activity prohibited by your AI provider's terms. Surge may refuse to present an AI provider's response in the App at any time."
        )
    )),
    DocBlock.Section(DocSection(
        "6. No Warranty",
        listOf(
            "Surge is provided \"as is\" and \"as available\" without warranties of any kind, express or implied, including accuracy, reliability, or fitness for a particular purpose. Use of the App and of third-party AI providers is at your sole risk."
        )
    )),
    DocBlock.Section(DocSection(
        "7. Limitation of Liability",
        listOf(
            "To the maximum extent permitted by law, Surge shall not be liable for any indirect, incidental, special, or consequential damages arising from your use of the App or reliance on AI-generated content."
        )
    )),
    DocBlock.Section(DocSection(
        "8. Changes to These Terms",
        listOf(
            "We may update these Terms from time to time. Material changes will be reflected within the App. Continued use of Surge after a change means you accept the updated Terms."
        )
    )),
    DocBlock.Section(DocSection(
        "9. Age Requirement & Children's Use",
        listOf(
            "Surge is intended for users who are at least 13 years old. Creating a Surge account requires you to select your birth year and confirm that you are 13 or older; the birth year is used only at sign-up to verify age and is never stored.",
            "In the United States, the Children's Online Privacy Protection Act (COPPA) regulates online services directed to children under 13. Surge is not directed to children under 13, and we do not knowingly collect personal information from children under 13. If you believe a child under 13 has provided us personal information, contact us below and we will delete it."
        )
    )),
    DocBlock.Section(DocSection(
        "10. Email & Communications",
        listOf(
            "Emails from Surge are transactional and service-related only — for example, to verify your email address when you create an account or to help you reset a forgotten password. We do not sell your email address or send spam (CAN-SPAM applies).",
            "Should Surge ever send promotional or marketing email, every such message will include a working unsubscribe link that takes effect promptly and will clearly identify Surge as the sender.",
            "Surge does not send marketing email today."
        )
    )),
    DocBlock.Section(DocSection(
        "11. Copyright & DMCA",
        listOf(
            "Surge respects intellectual property rights. You may only upload or generate content you have the right to use. If you believe content available through Surge infringes your copyright, you may send a written infringement notice (a DMCA takedown request) to the designated agent below. Your notice must include: (a) a description of the copyrighted work you claim is infringed; (b) a description of the allegedly infringing content and where it is located; (c) your contact information; (d) a statement that you have a good-faith belief the use is not authorized; and (e) a statement, under penalty of perjury, that the information in your notice is accurate and that you are the copyright owner or authorized to act on their behalf.",
            "Designated agent under 17 U.S.C. 512(c):"
        )
    )),
    DocBlock.Bullets(DocBullets(
        listOf(
            "Name: $DMCA_AGENT",
            "Email: $SUPPORT_EMAIL"
        )
    )),
    DocBlock.Section(DocSection(
        "12. Contact",
        listOf(
            "If you have questions about these Terms, you can reach the developer directly:"
        )
    )),
    DocBlock.Contact(DocContact("Email the developer", SUPPORT_EMAIL))
)

/**
 * Locally bundled Privacy & Data README for Surge. It is written to match
 * the implementation exactly: data lives on the device by default, the PIN is
 * stored with the Android Keystore, and an optional account can sync your own
 * content between your own devices (account data is scoped to you alone).
 */
private val privacyDocument: List<DocBlock> = listOf(
    DocBlock.Section(DocSection(
        "Where Your Data Lives",
        listOf(
            "Surge is local-first. Your chats, memories, saved responses, generated pictures, uploaded files, and settings are stored in a local database and in the App's private storage on your own device. Surge does not upload your data anywhere unless you choose to create an account and enable sync.",
            "No Surge account is required: the App works fully — and stores everything — on your device without one."
        )
    )),
    DocBlock.Section(DocSection(
        "Accounts & Cloud Sync",
        listOf(
            "Creating a Surge account is optional. If you sign in, Surge can synchronize the content you choose (your chats, messages, memories, and saved responses) across devices that are signed in to the same account so you can continue on another device.",
            "Content you sync is stored under your account and is scoped to you alone — it is never shown to other users. Sync keeps your local data on your device: Signing out stops sync without deleting anything on the device. Deleting your account permanently removes the content stored under your account in the cloud; data on your device is left untouched.",
            "Account-backed cloud sync is powered by a hosted cloud provider (Supabase). Only the content you choose to sync is transmitted to it, always under your own account, and your account data is protected by row-level access controls so only you can read or write it.",
            "Surge does not collect, sell, or share analytics, telemetry, or usage statistics with any third party. There is no background data collection."
        )
    )),
    DocBlock.Section(DocSection(
        "What Leaves Your Device",
        listOf(
            "Two things can leave your device, and both are under your control: (1) when you send a message or request to a third-party AI provider you select in Settings, your prompt — and any image or file you choose to attach — is sent to that provider to produce a response, governed by the provider's own terms and privacy policy; and (2) when you choose to sign in and sync, the content you sync is sent to the account-backed storage so it can be restored on your own devices.",
            "Surge does not operate its own model and does not sell your data."
        )
    )),
    DocBlock.Bullets(DocBullets(
        listOf(
            "Key and provider settings are stored locally on your device.",
            "Your App lock (PIN) is stored encrypted with the Android Keystore and never leaves the device.",
            "Conversations, memories, bookmarks, saved responses, generated pictures, and uploaded files are stored in the App's local database by default.",
            "Account passwords are never stored in plaintext, and account data is scoped to the account you sign in to.",
            "When you sync your Library, only the metadata of your library items (names, types, sizes) is synchronized — the generated pictures and files themselves stay on your device and are not uploaded to the cloud.",
            "Files you ask Surge to analyse are processed locally on your device and are not uploaded unless you choose to attach them to a provider request or sync them."
        )
    )),
    DocBlock.Section(DocSection(
        "Your Controls",
        listOf(
            "From Settings you can enable a device-side App lock (PIN), export your chats as plain text, delete all chats, and delete individual content. From the Surge Account screen you can sign in, sign out, or delete your account. Clearing a conversation, memory, picture, file, all chats, or your account removes that data; deletion is final and cannot be undone."
        )
    )),
    DocBlock.Section(DocSection(
        "Third Parties",
        listOf(
            "Depending on the provider you choose, Google Gemini, OpenAI, Anthropic Claude, Groq, or OpenRouter will receive and process your requests when you use them. Review their privacy policies before sending sensitive information."
        )
    )),
    DocBlock.Section(DocSection(
        "Children's Privacy (COPPA)",
        listOf(
            "Surge is not directed at children under 13, and the app blocks account creation for anyone under 13 at sign-up. Surge does not knowingly collect personal information from children under 13 in the United States, where the Children's Online Privacy Protection Act (COPPA) applies. Because the app is local-first and runs without an account, however, a minor may use the app on a device they control; parents and guardians should supervise that usage.",
            "If you believe a child under 13 may have provided Surge with personal information — for example, by creating an account or sending it in a conversation — contact the developer below and the information will be reviewed and deleted."
        )
    )),
    DocBlock.Section(DocSection(
        "Contact",
        listOf(
            "If you have any questions about how Surge handles your data, or would like to request that we review or delete data you believe we hold, contact the developer directly:"
        )
    )),
    DocBlock.Contact(DocContact("Email the developer", SUPPORT_EMAIL))
)

/**
 * A locally bundled, vertically scrollable, in-app document view. It is
 * fully theme-aware (background, accent, borders and text all come from the
 * active pack) and has a clear back arrow so the user can return to Settings.
 */
@Composable
fun DocumentScreen(
    viewModel: SurgeViewModel,
    document: String,
    modifier: Modifier = Modifier
) {
    val tokens = SurgeTheme.tokens
    val accentColor = tokens.accent
    val context = LocalContext.current

    val title: String
    val icon: ImageVector
    val blocks: List<DocBlock>
    when (document) {
        "privacy" -> {
            title = "Privacy & Data README"
            icon = Icons.Default.PrivacyTip
            blocks = privacyDocument
        }
        else -> {
            title = "Terms & Conditions"
            icon = Icons.Default.Description
            blocks = termsDocument
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(tokens.background)
            .surgeSafeArea()
    ) {
        GlassScreenHeader(
            title = title,
            icon = icon,
            onBack = { viewModel.goBack() },
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
        )

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            contentPadding = PaddingValues(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                Text(
                    text = "Surge",
                    fontSize = 22.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = tokens.textPrimary,
                    modifier = Modifier.padding(vertical = 4.dp)
                )
                Text(
                    text = title,
                    fontSize = 13.sp,
                    fontFamily = FontFamily.Monospace,
                    color = accentColor,
                    modifier = Modifier.padding(bottom = 4.dp)
                )
                HorizontalDivider(color = tokens.border)
            }

            items(blocks) { block ->
                when (block) {
                    is DocBlock.Section -> DocSectionView(block.section, accentColor, tokens)
                    is DocBlock.Bullets -> DocBulletsView(block.bullets, tokens)
                    is DocBlock.Contact -> DocContactView(block.contact, accentColor, tokens, onTap = {
                        val intent = Intent(Intent.ACTION_SENDTO, "mailto:${block.contact.email}".toUri())
                        context.startActivity(Intent.createChooser(intent, "Contact the developer"))
                    })
                }
            }
        }
    }
}

@Composable
private fun DocSectionView(section: DocSection, accentColor: Color, tokens: com.example.ui.theme.ThemePack) {
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = section.heading,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            color = tokens.textPrimary
        )
        section.body.forEach { paragraph ->
            Text(
                text = paragraph,
                fontSize = 13.sp,
                lineHeight = 19.sp,
                color = tokens.textSecondary
            )
        }
    }
}

@Composable
private fun DocBulletsView(bullets: DocBullets, tokens: com.example.ui.theme.ThemePack) {
    Column(modifier = Modifier
        .fillMaxWidth()
        .background(tokens.surfaceVariant, RoundedCornerShape(12.dp))
        .padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        bullets.items.forEach { item ->
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    modifier = Modifier
                        .padding(top = 6.dp)
                        .size(5.dp)
                        .background(tokens.accent, RoundedCornerShape(2.dp))
                )
                Text(
                    text = item,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    color = tokens.textSecondary,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun DocContactView(
    contact: DocContact,
    accentColor: Color,
    tokens: com.example.ui.theme.ThemePack,
    onTap: () -> Unit
) {
    GlassmorphicContainer(modifier = Modifier.fillMaxWidth(), borderColor = tokens.border) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Shield, contentDescription = null, modifier = Modifier.size(18.dp), tint = accentColor)
                Spacer(modifier = Modifier.width(8.dp))
                Text(contact.label, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = tokens.textPrimary)
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onTap)
                    .background(accentColor.copy(alpha = 0.12f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = contact.email,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = accentColor,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f)
                )
                Icon(Icons.Default.ChevronRight, contentDescription = null, modifier = Modifier.size(18.dp), tint = accentColor)
            }
        }
    }
}
