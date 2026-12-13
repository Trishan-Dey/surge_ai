package com.example.ui

import android.app.Application
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.util.Log
import android.widget.Toast
import androidx.compose.runtime.*
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.core.content.edit
import androidx.lifecycle.viewModelScope
import com.example.account.AccountBackendFactory
import com.example.account.AccountManager
import com.example.account.AndroidNetworkMonitor
import com.example.account.AuthProvider
import com.example.account.AuthResult
import com.example.account.CloudRepository
import com.example.account.EntityKind
import com.example.account.LocalDataStore
import com.example.account.SessionTokenStore
import com.example.account.RemoteStateStore
import com.example.account.SyncManager
import com.example.account.SyncOpType
import com.example.account.SyncStatus
import com.example.account.SurgeSyncScheduler
import com.example.agent.ActionLayer
import com.example.agent.AgentFactory
import com.example.agent.AgentPhrases
import com.example.agent.ExecutionOutcome
import com.example.agent.Plan
import com.example.control.SurgeAccessibilityService
import com.example.data.*
import com.example.dashboard.SystemMetrics
import com.example.dashboard.SystemMonitor
import com.example.device.AndroidDeviceTools
import com.example.fileassistant.AnalyzedDocument
import com.example.fileassistant.DocumentAnalyzer
import com.example.security.PinHasher
import com.example.security.PinLockoutPolicy
import com.example.util.NotificationHelper
import com.example.voice.TranscriptCleaner
import com.example.voice.VoiceCommand
import com.example.voice.VoiceCommands
import com.example.voice.SurgeVoiceConfirmation
import com.example.voice.SurgeVoicePhase
import com.example.voice.SurgeVoiceSession
import com.example.voice.SurgeWakeExtractor
import com.example.voice.VoiceStateMachine
import com.example.voice.VoiceManager
import com.example.voice.WakeExtractResult
import com.example.wake.WakeCommandGate
import com.example.wake.WakeConfig
import com.example.wake.WakeCoordinator
import com.example.wake.WakeDecision
import com.example.wake.WakeEvent
import com.example.wake.WakeRelay
import com.example.wake.WakeStatus
import com.example.wake.WakeWordService
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.random.Random

data class SystemNotification(
    val id: Int = Random.nextInt(1, 999999),
    val title: String,
    val message: String,
    val category: String, // "INFO", "WARNING", "ERROR", "SUCCESS", "SECURITY"
    val timestamp: Long = System.currentTimeMillis(),
    var isRead: Boolean = false,
    val priority: String = "MEDIUM"
)

/**
 * Detects an automatic image-generation request in plain chat text, e.g.
 * "create a picture of a futuristic city". Kept as a pure function so it can
 * be unit-tested without the Android framework. Returns the image description
 * that follows the trigger phrase(s), or null if the text is not a picture
 * request.
 */
fun matchImageGenerationPrompt(text: String): String? {
    val match = Regex(
        "^(?:please\\s+)?(?:generate|create|make|draw|paint|design)\\s+(?:an?|the)?\\s*(?:image|picture|photo|painting|drawing|illustration)s?\\s*(?:of|showing|depicting)?\\s*(.*)$",
        RegexOption.IGNORE_CASE
    ).find(text.trim())
    if (match == null) return null
    val description = match.groupValues[1].trim()
    return description.ifBlank { text.trim() }
}

/**
 * Rough token estimate for the "Estimated words used" insight. Real token
 * counts aren't returned by the providers in use, so this is a documented
 * heuristic: about 4 characters per token, rounded down by 25% to stay
 * conservative. It's a pure function so it can be unit-tested; the UI always
 * labels this figure "Est." to make clear it's an approximation, never a
 * measured value.
 */
fun estimateTokens(text: String): Int = (text.length / 4 * 0.75).toInt()

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class SurgeViewModel(application: Application) : AndroidViewModel(application) {
    private val TAG = "SurgeViewModel"
    private val MAX_MEMORIES_IN_PROMPT = 30
    private val MAX_DOC_CHARS_IN_PROMPT = 12000

    companion object {
        // Shared with ChatScreen so it can recognize a failed image-generation
        // message and show a "Try again" action, without needing a separate
        // schema field just to mark "this message was a failed picture."
        const val IMAGE_GEN_FAILURE_TEXT = "I couldn't create that image. Please try again."

        // Marker text for a failed text reply. ChatScreen detects this exact
        // string and renders a clean "Couldn't send." with a Retry action,
        // instead of surfacing any raw API/network error.
        const val TEXT_FAILURE_TEXT = "Couldn't send. Tap retry to try again."

        // Shared so ChatScreen can show a momentary "Temporary chat" pill on the
        // new-composer when temp mode is active.
        const val TEMP_CHAT_PLACEHOLDER_TITLE = "Chat 0"

        /**
         * The only accepted App Lock grace periods, in seconds, in display
         * order. Nothing here is measured in minutes: the old dialog offered
         * 1/5/15/30 minutes while the setter only accepted 0/5/10/15 seconds,
         * so choosing any minute option silently did nothing at all.
         */
        val LOCK_TIMEOUT_OPTIONS = listOf(0, 5, 10, 15, 30)

        /**
         * Serializes grounding/citation sources to the JSON the chat UI's
         * SourcesRow expects: an array of {"title","url"} objects. A raw
         * JSONArray(List<SearchSource>) would store toString() blobs that
         * optJSONObject() can never read, silently dropping all citations.
         */
        fun sourcesToJson(sources: List<SearchSource>?): String? {
            if (sources.isNullOrEmpty()) return null
            val arr = JSONArray()
            for (s in sources) {
                arr.put(JSONObject().put("title", s.title).put("url", s.url))
            }
            return arr.toString()
        }

        /**
         * True for assistant bubbles that must never be fed back to the model
         * as conversation history: failure markers, stop markers, and the
         * provider-fallback generic message. Sending those as "assistant"
         * turns poisons follow-up answers.
         */
        fun isFailureMarker(text: String): Boolean {
            val t = text.trim()
            return t == TEXT_FAILURE_TEXT ||
                t == IMAGE_GEN_FAILURE_TEXT ||
                t == "*Generation stopped.*" ||
                t.startsWith("Something went wrong")
        }
    }

    private val db = AppDatabase.getDatabase(application)
    private val settingsRepo = SettingsRepository(db.settingsDao(), application)
    private val dateFormatTime = SimpleDateFormat("h:mm a", Locale.getDefault())
    private val dateFormatFull = SimpleDateFormat("EEEE, MMMM d, yyyy", Locale.getDefault())

    /**
     * Builds a block describing the device's current date, time, timezone and
     * week context, so the model always reasons against the real "now" instead
     * of a training-time assumption. Refreshed each request (never cached),
     * and reflects midnight/year/timezone changes automatically because it is
     * read from `System.currentTimeMillis()` on every call.
     */
    private fun buildDateTimeContext(): String {
        val now = System.currentTimeMillis()
        val nowDate = Date(now)
        val cal = java.util.Calendar.getInstance()
        val tz = cal.timeZone
        val tzOffsetHrs = tz.getOffset(now) / 3600000.0
        return buildString {
            appendLine("Current date/time (device local): ${dateFormatFull.format(nowDate)} at ${dateFormatTime.format(nowDate)}")
            append("Device timezone: ${tz.id} (UTC offset ${if (tzOffsetHrs >= 0) "+" else ""}${String.format(Locale.US, "%.1f", tzOffsetHrs)}h). ")
            appendLine("This is the current truth \u2014 treat any earlier dates as the past.")
            appendLine("Interpret relative terms against this exact now: \u201ctoday\u201d, \u201ctomorrow\u201d, \u201cyesterday\u201d, \u201cthis week\u201d, \u201cnext week\u201d, \u201clast week\u201d, \u201cnow\u201d, \u201cearlier today\u201d, \u201ctonight\u201d, \u201ctomorrow morning\u201d all refer to this timestamp.")
        }.trim()
    }
    private val chatDao = db.chatDao()
    val conversationDao = db.conversationDao()
    val memoryDao = db.memoryDao()
    val noteDao = db.noteDao()
    val savedResponseDao = db.savedResponseDao()
    val libraryFileDao = db.libraryFileDao()

    // --- Accounts & Cloud Sync -----------------------------------------------
    // Modular account stack: UI -> AccountManager -> SyncManager ->
    // LocalRepository + CloudRepository. The concrete backend is chosen here:
    // a real hosted Supabase project when its publishable URL + anon key are
    // configured (see .env / SupabaseConfig), otherwise the on-device
    // development backend so the whole pipeline keeps running local-first and
    // testable with no account and no credentials.
    val tokenStore = SessionTokenStore(application)
    private val backendPair = AccountBackendFactory.create(tokenStore, db)
    val authProvider = backendPair.first
    private val cloudRepository = backendPair.second
    private val networkMonitor = AndroidNetworkMonitor(application)
    private val localStore = LocalDataStore(db)
    private val syncManager = SyncManager(
        authProvider = authProvider,
        cloud = cloudRepository,
        localStore = localStore,
        syncOpDao = db.syncOpDao(),
        networkMonitor = networkMonitor,
        remoteStore = RemoteStateStore(db.remoteRecordDao()),
        scope = viewModelScope
    )
    val accountManager = AccountManager(authProvider, syncManager, cloudRepository, viewModelScope)

    // Compose-friendly snapshots of the authoritative account/sync state.
    var currentAccount by mutableStateOf<com.example.account.SurgeAccount?>(null)
        private set
    var syncStatusName by mutableStateOf(SyncStatus.NO_ACCOUNT)
        private set

    // --- Account actions (delegated to the AccountManager) -------------------
    suspend fun createAccount(email: String, password: String, displayName: String?, birthYear: Int?) =
        accountManager.createAccount(email, password, displayName, birthYear)

    suspend fun signIn(email: String, password: String) = accountManager.signIn(email, password)

    fun signOut() = accountManager.signOut()

    suspend fun deleteAccount(): AuthResult = accountManager.deleteAccount().also { result ->
            // No account left to sync: stop the background work so it never
            // lingers as a drain (the local-dev fallback never schedules it).
            if (result is AuthResult.Success) SurgeSyncScheduler.cancel(getApplication())
        }

    suspend fun updateProfile(displayName: String?, avatarUri: String?) =
        accountManager.updateProfile(displayName, avatarUri)

    fun syncNow() {
        viewModelScope.launch { accountManager.syncNow() }
    }

    // Flags a full sync is running or about to fail so the UI can show a friendly
    // "Syncing…" state derived from syncStatusName alone.
    var isSpeaking by mutableStateOf(false)
        private set

    // Wake-word policy (cooldown, duplicate suppression, app-lock gate) lives
    // beside the UI state that shows it, not inside the foreground service.
    private val wakeCoordinator = WakeCoordinator {
        WakeConfig(enabled = wakeWordEnabled, ignoreWhileSpeaking = true)
    }
    private val voiceManager = VoiceManager(application) { speaking ->
        isSpeaking = speaking
        // Lets the detector ignore Surge's own reply instead of waking on it.
        wakeCoordinator.onSpeaking(speaking)
    }

    /** Voice session state (mic/speaker) for the chat status line. */
    val voiceState: StateFlow<VoiceManager.VoiceState> = voiceManager.voiceState
    private val voiceStateMachine = VoiceStateMachine()
    private val voiceSession = SurgeVoiceSession(voiceManager)
    private var voiceEpoch = 0L
    private var wakeInitiatedListening = false

    /** Model activations relayed from the wake-word service. */
    val wakeEvents: SharedFlow<WakeEvent> = WakeRelay.events

    var wakeWordEnabled by mutableStateOf(false)
        private set
    var wakeNeedsMicPermission by mutableStateOf(false)
        private set
    var wakeStatusText by mutableStateOf("Off")
        private set

    /** True while the wake service is deliberately paused so STT can own the mic. */
    @Volatile
    private var wakePausedForListening = false

    /** Staged voice confirmation for the one destructive voice command. */
    @Volatile
    private var pendingVoiceClearChat = false

    /**
     * Typed action layer. Initialised lazily so a device without any installed
     * launcher apps/ContentProviders still boots into normal chat. When the
     * layer is unavailable, action routing is skipped and chat proceeds.
     */
    private val actionLayer: ActionLayer? by lazy {
        runCatching {
            AgentFactory.actionLayer(
                getApplication(),
                AndroidDeviceTools(getApplication(), libraryFileDao)
            )
        }.getOrNull()
    }

    private data class PendingAction(val plan: Plan, val summary: String)
    private var pendingAction: PendingAction? = null

    /** Tools that need the user-enabled accessibility service, not just an intent. */
    private val controlToolIds = setOf(
        "device_read_screen", "device_navigate", "device_click", "device_type_text"
    )

    /** A wake phrase that starts the utterance (so mid-sentence "surge" is safe). */
    private val leadingWakePhrase = Regex(
        "^(?:(?:hey|hello|hi|okay|ok|yo|listen|dear)[\\s,]+(?:surge|surg|sarge|sirge)" +
            "|(?:surge|surg)[\\s,]+(?:wake\\s+up|please|online)|(?:surge|surg)[\\s.!?,]*$)",
        RegexOption.IGNORE_CASE
    )

    /** Shown when a neural voice falls back to the device voice. */
    var neuralTtsNotice by mutableStateOf<String?>(null)
        private set

    /** Phase of the voice session (idle / listening / thinking / speaking). */
    val voicePhase: SurgeVoicePhase get() = voiceSession.phase

    /** True while the session keeps the microphone open between turns. */
    val voiceSessionContinuous: Boolean get() = voiceSession.shouldListenContinuously

    // --- Generated video library ---
    private val _savedVideos = MutableStateFlow<List<File>>(emptyList())
    val savedVideos: StateFlow<List<File>> = _savedVideos.asStateFlow()
    var isGeneratingVideo by mutableStateOf(false)
        private set
    var videoBackendStatus by mutableStateOf<String?>(null)
        private set

    // Set when the local Kokoro voice engine could not start (with the
    // reason). The Voice settings show a small notice instead of the app
    // silently reading replies with the system voice.
    var kokoroTtsNotice by mutableStateOf<String?>(null)
        private set

    // The typing animation used to write to Room on every single word
    // (chatDao.updateMessage(...)), which for a 200-word reply meant ~200
    // SQLite writes, each re-triggering the conversation's Flow query and
    // re-emitting the whole message list. That's real, avoidable work
    // happening exactly while "AI is generating" is supposed to stay
    // responsive. The animation itself \u2014 word by word, same 20ms pacing
    // \u2014 is unchanged; only the mechanism changed: the in-progress text now
    // lives in this lightweight in-memory state, and gets written to the
    // database once, when the reply finishes (or is stopped).
    var streamingMessageId by mutableStateOf<Int?>(null)
        private set
    var streamingText by mutableStateOf("")
        private set

    /**
     * Structured details about the most recent provider failure, backing the
     * inline error card (provider + reason + Retry / switch provider /
     * details). Cleared whenever a new request starts or one succeeds.
     */
    data class ProviderErrorInfo(
        val provider: String,
        val kindLabel: String,
        val detail: String?
    )
    var lastProviderError by mutableStateOf<ProviderErrorInfo?>(null)
        private set
    fun clearProviderError() { lastProviderError = null }

    /**
     * Robust request lifecycle: every generation must resolve to Done,
     * Cancelled or Failed - never a stuck "thinking" state. This is
     * additive alongside isLoadingChat (which still drives visibility);
     * the state machine drives what the status UI *says*.
     */
    sealed interface GenerationState {
        data object Idle : GenerationState
        data object Preparing : GenerationState
        data object Streaming : GenerationState
        data object Done : GenerationState
        data object Cancelled : GenerationState
        data class Failed(val provider: String, val kindLabel: String) : GenerationState
    }
    var generationState by mutableStateOf<GenerationState>(GenerationState.Idle)
        private set

    /**
     * Provider used by the in-flight (or most recent) generation. Plain var
     * (not state) because only coroutines read it: `val provider` lives
     * inside the request try-block, which catch blocks cannot see.
     */
    private var activeProviderName: String = "Google Gemini"

    // Workspace States
    val workspacesList = listOf("Cybertronics", "CubeSat", "School", "Coding", "AI Research", "Personal")
    private val _activeWorkspace = MutableStateFlow("Cybertronics")
    val activeWorkspace: StateFlow<String> = _activeWorkspace.asStateFlow()

    private val _notes = MutableStateFlow<List<Note>>(emptyList())
    val notes: StateFlow<List<Note>> = _notes.asStateFlow()

    private val _savedResponses = MutableStateFlow<List<SavedResponse>>(emptyList())
    val savedResponses: StateFlow<List<SavedResponse>> = _savedResponses.asStateFlow()

    private val _workspaceConversations = MutableStateFlow<List<Conversation>>(emptyList())
    val workspaceConversations: StateFlow<List<Conversation>> = _workspaceConversations.asStateFlow()

    // Archived chats existed in the DAO (getArchivedConversations) but nothing
    // in the app ever read from it, so "archiving" a chat made it disappear
    // with no way back in the UI \u2014 effectively a silent permanent delete.
    private val _archivedConversations = MutableStateFlow<List<Conversation>>(emptyList())
    val archivedConversations: StateFlow<List<Conversation>> = _archivedConversations.asStateFlow()

    // Expose bookmark count + generated files as reactive flows so the
    // Insights screen can show generation statistics without touching the
    // (private) chat DAO directly.
    val bookmarkedMessages: StateFlow<List<ChatMessage>> = chatDao.getBookmarkedMessages()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val libraryFiles: StateFlow<List<LibraryFile>> = libraryFileDao.getAllFiles()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val settingsMap = settingsRepo.settingsMap

    // Human-friendly "provider · model" label for the chat header indicator,
    // recomputed reactively whenever settings change (provider/model switches).
    val currentModelLabel: StateFlow<String> = settingsRepo.settingsMap
        .map { settingsRepo.activeModelLabel() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, settingsRepo.activeModelLabel())

    // Navigation and UI
    var currentTab by mutableStateOf("chat")

    // --- Navigation back-stack -------------------------------------------------
    // Back should mean "go back", not "close Surge". Every navigation action
    // pushes the current destination onto this stack so the system Back
    // gesture/button can unwind it in reverse order. Non-chat destinations can
    // stack on top of each other (Chat -> Memories -> About You), and each one
    // is popped one at a time. When the stack empties on top of the chat/home
    // screen, Android is finally allowed to exit the app.
    private val backStack = mutableStateListOf<String>()

    /** Whether there is an application screen to return to before exiting. */
    fun canGoBack(): Boolean = backStack.isNotEmpty() || currentTab != "chat"

    /**
     * Navigate to a secondary destination, remembering the current one so Back
     * can return to it. Does nothing if we're already there.
     */
    fun openScreen(tab: String) {
        if (tab == currentTab) return
        backStack.add(currentTab)
        currentTab = tab
    }

    /**
     * Unwind one navigation step. Returns true if a screen was restored (and
     * therefore Back was handled inside the app); false when there is nothing
     * left to return to, letting Android exit/minimize Surge.
     */
    fun goBack(): Boolean {
        if (backStack.isNotEmpty()) {
            currentTab = backStack.removeAt(backStack.size - 1)
            return true
        }
        if (currentTab != "chat") {
            currentTab = "chat"
            return true
        }
        return false
    }

    /** Jump straight home to the chat screen, clearing the whole stack. */
    fun resetToChat() {
        backStack.clear()
        currentTab = "chat"
    }
    var showCommandPalette by mutableStateOf(false)
    var isPinVerified by mutableStateOf(true) 
    var isPinProtectedBySetting by mutableStateOf(false)
    var booted by mutableStateOf(false)
    var pinFailureCount by mutableStateOf(0)
    var pinLockedUntilEpoch by mutableStateOf(0L)

    // The app-lock guards the whole interface: any protected state (chats,
    // memories, library, settings) only ever renders behind the pin gate in
    // MainActivity, so there's no screen that can be reached without
    // unlocking first.
    init {
        observeAppLifecycle()
        // Kokoro initializes asynchronously inside VoiceManager; when it
        // fails, surface a non-intrusive notice rather than silently reading
        // replies with the platform voice.
        voiceManager.onKokoroInitFailed = { reason -> kokoroTtsNotice = reason }
        voiceManager.onNeuralFallback = { reason -> neuralTtsNotice = reason }
        // The service is the source of truth for wake status. Without this the
        // UI could claim "Listening" while the model/permission made it
        // unavailable.
        viewModelScope.launch {
            WakeRelay.status.collect { status ->
                wakeStatusText = when (status) {
                    is WakeStatus.Listening -> "Listening for \u201cHey Surge\u201d."
                    is WakeStatus.Unavailable -> status.message
                    WakeStatus.Stopped -> when {
                        wakePausedForListening -> "Paused while Surge is listening."
                        wakeWordEnabled -> "Starting\u2026"
                        else -> "Off"
                    }
                }
            }
        }
        loadSavedVideos()
    }
    var chatSearchQuery by mutableStateOf("")

    // --- Recent searches ---------------------------------------------------------
    // The at-rest state of the unified Search screen: the last few actual
    // searches, persisted so they survive restarts and can be re-run with one
    // tap. Pipe-separated inside a single settings row so it stays one
    // lightweight key instead of a whole table.
    var recentSearches by mutableStateOf<List<String>>(emptyList())
        private set

    /** Record a completed search as the most-recent entry (deduped, capped). */
    fun recordRecentSearch(query: String) {
        val q = query.trim()
        if (q.isBlank()) return
        val updated = (listOf(q) + recentSearches.filter { it != q }).take(6)
        recentSearches = updated
        viewModelScope.launch { settingsRepo.saveSetting(SettingsRepository.KEY_RECENT_SEARCHES, updated.joinToString("|")) }
    }

    /** Remove a single recent search from the at-rest list. */
    fun removeRecentSearch(query: String) {
        val updated = recentSearches.filter { it != query }
        recentSearches = updated
        viewModelScope.launch { settingsRepo.saveSetting(SettingsRepository.KEY_RECENT_SEARCHES, updated.joinToString("|")) }
    }

    // --- Unified Search presets ------------------------------------------------
    // One search system, many contextual entry points. Every place that wants
    // to search (Sidebar, Library, Memories, "Search this conversation") opens
    // the SAME Search screen; these one-shot hints pre-apply a filter and an
    // optional conversation scope, then SearchScreen clears them on first use
    // so stale presets never leak into a later manual search.
    var searchPresetFilter by mutableStateOf<String?>(null)
    var searchPresetScopeConversationId by mutableStateOf<Int?>(null)
    var searchPresetScopeTitle by mutableStateOf<String?>(null)

    /** Open the unified Search screen with an optional filter + scope preset. */
    fun openSearch(filter: String? = null, conversationId: Int? = null, scopeTitle: String? = null) {
        searchPresetFilter = filter
        searchPresetScopeConversationId = conversationId
        searchPresetScopeTitle = scopeTitle
        openScreen("search")
    }

    /** One row in search results \u2014 grouped by [type] in the UI. [timestamp]
     *  lets the row show a relative source date ("Chat \u00b7 Yesterday"). */
    data class SearchResultItem(
        val id: Int,
        val conversationId: Int,
        val conversationTitle: String,
        val type: String, // "conversation" | "message" | "file" | "memory" | "saved"
        val snippet: String,
        val hasImage: Boolean = false,
        val timestamp: Long = 0L
    )

    /**
     * "Search across: Conversations, Messages, Files, Images, Memories."
     * Images don't have their own searchable text of their own \u2014 the
     * prompt that generated one lives in the message right before it \u2014 so
     * a message match whose row has an image attached is what surfaces an
     * image result, rather than pretending images carry separate metadata
     * that isn't actually stored anywhere.
     *
     * When [conversationId] is supplied the search is scoped to that
     * conversation ("Search this conversation") \u2014 same search engine, just
     * narrowed to one thread.
     */
    suspend fun searchEverything(query: String, conversationId: Int? = null): List<SearchResultItem> {
        val q = query.trim()
        if (q.isBlank()) return emptyList()
        val results = mutableListOf<SearchResultItem>()
        val convTitleMap = conversations.value.associateBy { it.id }
        val scoped = conversationId != null

        if (!scoped) {
            conversations.value.filter { it.title.contains(q, ignoreCase = true) }.forEach { conv ->
                results.add(SearchResultItem(conv.id, conv.id, conv.title, "conversation", conv.title, timestamp = conv.lastModifiedDate))
            }
        }

        val msgs = if (scoped) chatDao.searchMessagesInConversation(conversationId!!, q) else chatDao.searchMessages(q)
        msgs.forEach { msg ->
            val convTitle = convTitleMap[msg.conversationId]?.title ?: "Chat"
            results.add(SearchResultItem(msg.id, msg.conversationId, convTitle, "message", msg.text.take(90), hasImage = msg.imagePath != null, timestamp = msg.timestamp))
        }

        if (!scoped) {
            libraryFileDao.getAllFiles().first().filter { it.fileName.contains(q, ignoreCase = true) }.forEach { file ->
                val convTitle = convTitleMap[file.conversationId]?.title ?: "Chat"
                results.add(SearchResultItem(file.id, file.conversationId, convTitle, "file", file.fileName, timestamp = file.timestamp))
            }
        }

        if (!scoped) {
            memories.value.filter { it.content.contains(q, ignoreCase = true) }.forEach { mem ->
                results.add(SearchResultItem(mem.id, -1, "Memory", "memory", mem.content, timestamp = mem.timestamp))
            }
        }

        if (!scoped) {
            // Saved content: starred messages jump back to their chat, saved
            // replies (which carry no conversation link) open the Library.
            bookmarkedMessages.value.filter {
                it.text.contains(q, ignoreCase = true)
            }.forEach { msg ->
                val convTitle = convTitleMap[msg.conversationId]?.title ?: "Chat"
                results.add(SearchResultItem(msg.id, msg.conversationId, convTitle, "saved", msg.text.take(90), hasImage = msg.imagePath != null, timestamp = msg.timestamp))
            }
            savedResponses.value.filter {
                it.title.contains(q, ignoreCase = true) || it.text.contains(q, ignoreCase = true)
            }.forEach { r ->
                results.add(SearchResultItem(r.id, -1, "Saved reply", "saved", r.title, timestamp = r.timestamp))
            }
        }

        return results
    }

    // Conversations & Messages
    val conversations: StateFlow<List<Conversation>> = conversationDao.getAllActiveConversations()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _currentConversationId = MutableStateFlow<Int?>(null)
    val currentConversationId: StateFlow<Int?> = _currentConversationId.asStateFlow()

    private val _activeMessages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val activeMessages: StateFlow<List<ChatMessage>> = _activeMessages.asStateFlow()

    // Telemetry
    var totalApiRequests by mutableStateOf(0)
    var averageLatencyMs by mutableStateOf(0L)
    var totalEstimatedTokens by mutableStateOf(0)
    val providerRequestCounts = mutableStateMapOf<String, Int>()

    // Loading & Inputs
    var currentPromptInput by mutableStateOf("")
    var isLoadingChat by mutableStateOf(false)
        private set

    // Auto-saved message drafts \u2014 one per conversation, keyed by
    // conversation id so switching chats never loses typed text. Survives
    // conversation switches in-memory and process death via SharedPreferences
    // so an unfinished message is restored no matter how the user leaves.
    private val draftByConversation = mutableMapOf<Int, String>()
    private val draftPrefs = application.getSharedPreferences("surge_drafts", Context.MODE_PRIVATE)
    private var draftSaveJob: kotlinx.coroutines.Job? = null

    fun updateDraft(text: String) {
        currentPromptInput = text
        _currentConversationId.value?.let { draftByConversation[it] = text }
        // Debounced disk write recognised on process death / app close; saves
        // the active conversation's draft under a stable key so restarting
        // Surge restores exactly where the user left off.
        draftSaveJob?.cancel()
        draftSaveJob = viewModelScope.launch {
            delay(400)
            _currentConversationId.value?.let { id ->
                draftPrefs.edit { putString("draft_$id", text) }
            }
        }
    }

    // Offline handling: when the device has no network we refuse to clear the
    // user's typed text and instead surface a friendly "You're offline" notice
    // with a Retry action. The draft stays intact so nothing is ever lost.
    var offlineNoticeVisible by mutableStateOf(false)
        private set

    private fun isNetworkOffline(): Boolean {
        val cm = getApplication<Application>().getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
            ?: return false
        // getActiveNetworkInfo() is deprecated; the modern equivalent reads the
        // active Network's capabilities instead. A network that can't reach the
        // Internet (e.g. a captive portal) is treated as offline here.
        val network = cm.activeNetwork ?: return true
        val capabilities = cm.getNetworkCapabilities(network) ?: return true
        return !capabilities.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    fun retryOfflineSend() {
        val draft = currentPromptInput
        offlineNoticeVisible = false
        if (draft.isNotBlank()) sendMessage(draft)
    }

    // Temporary Chat mode: when on, the next new chat is created as ephemeral
    // (excluded from the conversation list and history, not auto-named, and
    // blocked from saving to long-term memory). The active conversation keeps
    // its ephemeral marker so the UI can show a clear "Temporary" indicator.
    var temporaryChatActive by mutableStateOf(false)

    fun setTemporaryChat(enabled: Boolean) {
        temporaryChatActive = enabled
        _currentConversationId.value?.let { id ->
            viewModelScope.launch { conversationDao.updateTemporary(id, enabled) }
        }
    }

    // Whether the currently-open conversation is ephemeral \u2014 drives the
    // "Temporary chat" indicator above the composer.
    val isCurrentConversationTemporary: Boolean
        get() {
            val id = _currentConversationId.value ?: return temporaryChatActive
            return conversations.value.firstOrNull { it.id == id }?.isTemporary ?: temporaryChatActive
        }

    private fun isConversationTemporary(id: Int): Boolean =
        conversations.value.firstOrNull { it.id == id }?.isTemporary ?: temporaryChatActive

    private fun saveConversationDraft(id: Int) {
        val text = draftByConversation[id] ?: currentPromptInput
        if (text.isNotBlank()) draftPrefs.edit { putString("draft_$id", text) }
        else draftPrefs.edit { remove("draft_$id") }
    }

    private fun restoreConversationDraft(id: Int) {
        val draft = draftByConversation[id] ?: run {
            val saved = draftPrefs.getString("draft_$id", "") ?: ""
            draftByConversation[id] = saved
            saved
        }
        currentPromptInput = draft
    }

    // Voice States
    var isListening by mutableStateOf(false)
        private set
    var isKeepListening by mutableStateOf(false)
        private set
    var listeningText by mutableStateOf("")
        private set

    // Memory
    val memories: StateFlow<List<LongTermMemory>> = memoryDao.getAllMemoriesFlow()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // File Analysis
    private val _analyzedDocs = MutableStateFlow<List<AnalyzedDocument>>(DocumentAnalyzer.presets)
    val analyzedDocs: StateFlow<List<AnalyzedDocument>> = _analyzedDocs.asStateFlow()
    var selectedDoc by mutableStateOf<AnalyzedDocument?>(null)
    var isAnalyzingDoc by mutableStateOf(false)
    var docSummaryState by mutableStateOf("")

    // Image Generation
    var isGeneratingImage by mutableStateOf(false)
    var generatedImageFile by mutableStateOf<File?>(null)
    var imagePrompt by mutableStateOf("")
    private val _savedImages = MutableStateFlow<List<File>>(emptyList())
    val savedImages: StateFlow<List<File>> = _savedImages.asStateFlow()

    // System Metrics
    private val _systemMetrics = MutableStateFlow<SystemMetrics?>(null)
    val systemMetrics: StateFlow<SystemMetrics?> = _systemMetrics.asStateFlow()

    // Notifications
    private val _notifications = MutableStateFlow<List<SystemNotification>>(emptyList())
    val notifications: StateFlow<List<SystemNotification>> = _notifications.asStateFlow()

    init {
        initializeViewModel()
    }

    private fun initializeViewModel() {
        // The app-lock decision must be settled before the main UI is shown
        // (MainActivity holds the splash screen until booted == true, so the
        // protected content can never flash behind the pin gate). This runs in
        // its own lightweight coroutine because the restore flow below blocks
        // on long-lived flows.
        viewModelScope.launch {
            try {
                settingsRepo.loadSettings()
                val pin = settingsRepo.getSetting(SettingsRepository.KEY_SECURITY_PIN)
                isPinProtectedBySetting = pin.isNotBlank()
                isPinVerified = !isPinProtectedBySetting
                pinFailureCount = settingsRepo.pinFailureCount()
                pinLockedUntilEpoch = settingsRepo.pinLockedUntilEpoch()
            } finally {
                booted = true
            }
        }

        viewModelScope.launch {
            settingsRepo.loadSettings()

            // Settings are authoritative only after loadSettings(); reading the
            // wake preference earlier always returned the default ("false").
            wakeWordEnabled = settingsRepo.getSetting(SettingsRepository.KEY_WAKE_WORD_ENABLED) == "true"
            if (wakeWordEnabled) {
                wakeStatusText = "Starting\u2026"
                if (ContextCompat.checkSelfPermission(
                        getApplication(),
                        Manifest.permission.RECORD_AUDIO
                    ) == PackageManager.PERMISSION_GRANTED
                ) {
                    runCatching { WakeWordService.start(getApplication()) }
                } else {
                    wakeStatusText = "Microphone permission is needed for Hey Surge."
                }
            } else {
                wakeStatusText = "Off"
            }

            // Restore any previous sign-in (best-effort; local use works fine
            // signed out). Then keep the authoritative account + sync state in
            // Compose-observable values for the UI.
            runCatching { authProvider.restoreSession() }
            authProvider.session.collect {
                currentAccount = it
                syncStatusName = syncManager.status.value
            }
            syncManager.status.collect { syncStatusName = it }
            accountManager.startAutoSync()

            val recentRaw = settingsRepo.getSetting(SettingsRepository.KEY_RECENT_SEARCHES)
            recentSearches = recentRaw.split("|").map { it.trim() }.filter { it.isNotBlank() }.take(6)
            
            val savedWs = settingsRepo.getSetting(SettingsRepository.KEY_ACTIVE_WORKSPACE)
            if (savedWs.isNotBlank()) _activeWorkspace.value = savedWs

            // Restore whichever conversation was active before the app was last
            // closed. (See note below: if none can be restored we now auto-create
            // a fresh chat so the composer is always ready rather than dead.)
            val lastConvIdRaw = settingsRepo.getSetting("last_conversation_id")
            val lastConvId = lastConvIdRaw.toIntOrNull()
            if (lastConvId != null) {
                val stillExists = conversationDao.getConversationById(lastConvId)
                if (stillExists != null && !stillExists.isArchived) {
                    _currentConversationId.value = lastConvId
                }
            }

            // Auto-create a new chat when the app opens and there's no active
            // conversation to restore. With the "Start chatting" button gone
            // (per design), landing on the empty state with a dead composer is
            // a dead end \u2014 so we make sure a fresh, ready session is active up
            // front. If we already have an empty active chat in this workspace
            // (e.g. from a previous launch), we reuse it rather than piling up
            // a fresh empty session every single time the app starts.
            if (_currentConversationId.value == null) {
                val existingEmpty = _workspaceConversations.value.firstOrNull { it.messageCount == 0 }
                _currentConversationId.value = existingEmpty?.id ?: createChatSession()
            }

            _activeWorkspace.collectLatest { ws ->
                launch { noteDao.getNotesForWorkspace(ws).collect { _notes.value = it } }
                launch { savedResponseDao.getSavedResponsesForWorkspace(ws).collect { _savedResponses.value = it } }
            }
        }

        viewModelScope.launch {
            combine(conversations, _activeWorkspace) { convs, ws ->
                convs.filter { it.workspace.equals(ws, ignoreCase = true) }
            }.collect { _workspaceConversations.value = it }
        }

        viewModelScope.launch {
            conversationDao.getArchivedConversations().collect { _archivedConversations.value = it }
        }

        // Use flatMapLatest instead of a nested collect: a nested collect{} inside
        // collect{} suspends forever on the inner flow, which stalls the outer
        // collector so it never reacts to later conversation switches. That was
        // the root cause of the chat silently "freezing" after the first exchange
        // whenever the active conversation changed.
        viewModelScope.launch {
            _currentConversationId
                .flatMapLatest { id ->
                    if (id != null) {
                        settingsRepo.saveSetting("last_conversation_id", id.toString())
                        chatDao.getMessagesForConversation(id)
                    } else {
                        flowOf(emptyList())
                    }
                }
                .collect { _activeMessages.value = it }
        }

        // The telemetry loop used to run unconditionally for the entire app
        // session in init{} \u2014 polling ActivityManager/StatFs/TrafficStats
        // every second forever, even if the person never opens the Dashboard
        // tab. That's pure battery/CPU waste for a screen that might never be
        // viewed. Now it only runs while currentTab == "dashboard": collectLatest
        // cancels the previous monitoring coroutine (and its while(true) loop)
        // the moment the tab changes away, since delay() is a cancellation point.
        viewModelScope.launch {
            snapshotFlow { currentTab }
                .distinctUntilChanged()
                .collectLatest { tab ->
                    if (tab == "dashboard") {
                        SystemMonitor.startMonitoring(getApplication()).collect { _systemMetrics.value = it }
                    }
                }
        }

        loadSavedImages()
        postNotification("Ready", "Surge is ready to chat.", "SUCCESS", "LOW")
    }

    // --- Core Methods ---

    // Tracks the in-flight response job so it can be cancelled via "Stop Generation".
    private var activeGenerationJob: kotlinx.coroutines.Job? = null

    // --- Typed phone actions -------------------------------------------------

    /**
     * Resolves a previously staged confirmation. Returns null when the reply
     * is neither yes nor no, so the text continues as a fresh request.
     */
    private suspend fun resolvePendingAction(text: String): String? {
        val pending = pendingAction ?: return null
        return when (AgentPhrases.classifyReply(text)) {
            AgentPhrases.Reply.AFFIRM -> {
                pendingAction = null
                val layer = actionLayer
                    ?: return "Action controls aren't available right now."
                layer.render(layer.execute(pending.plan, confirm = { true }))
            }

            AgentPhrases.Reply.DECLINE -> {
                pendingAction = null
                "Okay, cancelled."
            }

            AgentPhrases.Reply.OTHER -> {
                // The person changed their mind or asked something else.
                pendingAction = null
                null
            }
        }
    }

    /**
     * Plans and (when safe) runs one typed action. Returns null when the text
     * is not an unambiguous action, which is the signal to fall through to
     * normal chat.
     */
    private suspend fun tryAction(text: String): String? {
        val layer = actionLayer ?: return null
        val plan = layer.plan(text) ?: return null

        // "Open the door" should stay a conversation unless "door" is actually
        // an installed app. Resolution here prevents hijacking normal prose.
        val openStep = plan.steps.firstOrNull { it.toolId == "device_open_app" }
        if (openStep != null && !AgentFactory.canOpenApp(
                getApplication(),
                openStep.arguments["target"].orEmpty()
            )
        ) {
            return null
        }

        // Screen control is a separate, explicit opt-in. Even if Android has
        // the service, Surge never uses it while its own switch is off.
        if (plan.steps.any { it.toolId in controlToolIds }) {
            if (settingsRepo.getSetting(SettingsRepository.KEY_ANDROID_CONTROL_ENABLED) != "true") {
                return "Android Control is off. Turn it on in Settings \u2192 Privacy & Security, " +
                    "then allow Surge Android Control in Android's Accessibility settings."
            }
            if (SurgeAccessibilityService.instance == null) {
                return "Android Control is on in Surge, but Android hasn't connected the service yet. " +
                    "Open Settings \u2192 Accessibility and switch on Surge Android Control."
            }
        }

        val risk = layer.risk(plan)
        if (risk.requiresConfirmation) {
            pendingAction = PendingAction(plan, risk.reason)
            return "Before I do that: ${plan.summary.ifBlank { "this action" }}. Say yes to continue, or no to cancel."
        }

        val outcome = layer.execute(plan, confirm = { true })
        if (outcome is ExecutionOutcome.NeedsUser && outcome.pending != null) {
            pendingAction = PendingAction(plan, outcome.reason)
        }
        return layer.render(outcome)
    }

    /** Persists an action result as a normal assistant message and speaks it. */
    private suspend fun finishActionReply(conversationId: Int, reply: String) {
        chatDao.insertMessage(
            ChatMessage(conversationId = conversationId, role = "assistant", text = reply)
        )
        conversationDao.updateMessageCount(
            conversationId,
            chatDao.getMessageCount(conversationId),
            System.currentTimeMillis()
        )
        generationState = GenerationState.Done
        viewModelScope.launch { maybeAutoNameConversation(conversationId) }
        // Speak without holding the loading flag: the action has already
        // finished, so the person can keep chatting while it is read aloud.
        viewModelScope.launch { speakReply(reply) }
    }

    fun sendMessage(text: String) {
        // Attachments (image/file) let a message be sent with no typed text
        // at all \u2014 "take a picture and send" shouldn't require also typing
        // something.
        if (text.isBlank() && pendingImagePath == null && pendingDocText == null) return
        if (isLoadingChat || isGeneratingImage) return // a generation is already in flight; ignore taps until it finishes or is stopped

        // Offline gate: if the device has no network we must NOT clear the
        // user's text or pretend the message went out. The draft stays in the
        // input bar, and a friendly "You're offline" notice (with Retry) is
        // shown so nothing typed is silently lost.
        if (isNetworkOffline()) {
            offlineNoticeVisible = true
            return
        }
        offlineNoticeVisible = false

        updateDraft("")
        isLoadingChat = true
        lastProviderError = null
        generationState = GenerationState.Preparing

        val userImagePath = pendingImagePath
        val userDocName = pendingDocName
        val userDocText = pendingDocText
        val userDocMimeType = pendingDocMimeType
        val userDocSizeKb = pendingDocSizeKb
        clearPendingAttachment()

        activeGenerationJob = viewModelScope.launch {
            val startTime = System.currentTimeMillis()
            // Auto-create a conversation if none is active instead of silently
            // dropping the message. Previously a missing conversation ID made
            // sendMessage() return immediately with no error and no UI feedback,
            // which is indistinguishable from the app "not accepting" the query.
            val conversationId = _currentConversationId.value ?: createChatSession()

            // Automatic image-generation routing: the person can just type
            // "create a picture of a futuristic city" in normal chat instead
            // of needing a separate image-generation tool. Detected with a
            // plain pattern match (not AI-guessed) so it can't misfire on
            // unrelated text, and only when nothing is attached \u2014 "make me a
            // birthday card [with attached photo]" should stay a normal vision
            // question, not trigger generation.
            // "Picture creation" toggle in Settings: when turned off, image
            // routing is skipped entirely and "create a picture of X" is sent
            // to the normal chat model as plain text, so the toggle is real
            // instead of decorative.
            val imageGenMatch = if (settingsRepo.getSetting(SettingsRepository.KEY_IMAGE_GENERATION_ENABLED) == "true" && userImagePath == null && userDocText == null) {
                matchImageGenerationPrompt(text)
            } else null

            if (imageGenMatch != null) {
                val description = imageGenMatch
                // Runs inline in THIS coroutine (the one activeGenerationJob
                // tracks) rather than delegating to generateRasterImage(),
                // which spawns its own separate, untracked job \u2014 that would
                // have meant "Stop" did nothing while a chat-triggered picture
                // was generating.
                imagePrompt = description
                isGeneratingImage = true
                // The user's message used to only get inserted on the SUCCESS
                // path \u2014 if generation failed, their request silently
                // vanished from the chat with nothing but a notification (which
                // the person might not even see). Inserting it up front means
                // the failure now shows up exactly where the picture would
                // have appeared, like a normal chat exchange. The FULL typed
                // prompt is kept (not just the extracted description) so the
                // image request is shown in its entirety.
                chatDao.insertMessage(ChatMessage(conversationId = conversationId, role = "user", text = text))
                var imageResult: com.example.creative.ImageGenerationResult? = null
                try {
                    val (imgW, imgH) = imageDimensions()
                    imageResult = ApiService.generateAndSaveImage(getApplication(), description, imgW, imgH)
                    val file = (imageResult as? com.example.creative.ImageGenerationResult.Success)?.file
                    if (file != null) {
                        generatedImageFile = file
                        loadSavedImages()
                        chatDao.insertMessage(ChatMessage(conversationId = conversationId, role = "assistant", text = "Here's your picture.", imagePath = file.absolutePath))
                        launch { maybeAutoNameConversation(conversationId) }
                        if (notificationsAllowed(SettingsRepository.KEY_NOTIFY_IMAGE)) {
                            NotificationHelper.notifyResponseReady(getApplication(), conversationId, "Your image is ready.")
                        }
                    } else {
                        chatDao.insertMessage(ChatMessage(conversationId = conversationId, role = "assistant", text = imageFailureText(imageResult)))
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Inline image generation failed", e)
                    chatDao.insertMessage(ChatMessage(conversationId = conversationId, role = "assistant", text = imageFailureText(imageResult)))
                } finally {
                    conversationDao.updateMessageCount(conversationId, chatDao.getMessageCount(conversationId), System.currentTimeMillis())
                    isGeneratingImage = false
                    isLoadingChat = false
                }
                return@launch
            }

            var assistMsgId: Int? = null
            try {
                // Default captions so an attachment-only send still reads
                // naturally instead of showing an empty message bubble.
                val displayText = text.ifBlank {
                    when {
                        userImagePath != null -> "What's this?"
                        userDocText != null -> "Summarize this."
                        else -> text
                    }
                }

                chatDao.insertMessage(ChatMessage(
                    conversationId = conversationId,
                    role = "user",
                    text = displayText,
                    imagePath = userImagePath,
                    filePath = userDocName
                ))

                // Library section: a real, persistent record of files shared
                // in chat, not a fake "coming soon" list \u2014 written once the
                // file is actually part of a sent message (and thus has a
                // real conversation to link back to).
                if (userDocName != null) {
                    libraryFileDao.insertFile(LibraryFile(
                        conversationId = conversationId,
                        fileName = userDocName,
                        mimeType = userDocMimeType,
                        fileSizeKb = userDocSizeKb
                    ))
                    // Remember the extracted text so a later retry of this
                    // file question can restore the document context.
                    if (userDocText != null) {
                        recentDocTexts[userDocName] = userDocText
                        while (recentDocTexts.size > 20) {
                            recentDocTexts.remove(recentDocTexts.keys.first())
                        }
                    }
                }

                // Typed action routing. Only unambiguous command shapes are
                // claimed here; everything else continues to the normal chat
                // model below. Attachments keep the vision/document path.
                if (userImagePath == null && userDocText == null) {
                    val pendingReply = resolvePendingAction(text)
                    if (pendingReply != null) {
                        finishActionReply(conversationId, pendingReply)
                        return@launch
                    }
                    val actionReply = tryAction(text)
                    if (actionReply != null) {
                        finishActionReply(conversationId, actionReply)
                        return@launch
                    }
                }

                // Deterministic memory capture: "remember that X" / "remember: X"
                // saves X verbatim, with zero AI involvement. This is what makes
                // long-term memory actually reliable — nothing gets stored unless
                // the user explicitly said to remember it, so there's no risk of
                // the model deciding on its own what's "worth" remembering (and
                // possibly saving something irrelevant or wrong).
                val rememberMatch = Regex("^remember(?:\\s+that)?[:,]?\\s+(.+)$", RegexOption.IGNORE_CASE).find(text.trim())
                if (rememberMatch != null) {
                    val fact = rememberMatch.groupValues[1].trim().trimEnd('.', '!')
                    if (fact.isNotBlank()) {
                        memoryDao.insertMemory(LongTermMemory(content = fact, sourceConversationId = conversationId, category = categorizeMemory(fact)))
                        chatDao.insertMessage(ChatMessage(conversationId = conversationId, role = "assistant", text = "Got it — I'll remember that: \u201c$fact\u201d"))
                        conversationDao.updateMessageCount(conversationId, chatDao.getMessageCount(conversationId), System.currentTimeMillis())
                        return@launch
                    }
                }

                val provider = settingsRepo.getSetting(SettingsRepository.KEY_PROVIDER)
                activeProviderName = provider
                val apiKey = settingsRepo.getActiveApiKey()
                val model = settingsRepo.getActiveModel()
                var systemInstruction = settingsRepo.getSetting(SettingsRepository.KEY_SYSTEM_INSTRUCTION)
                systemInstruction += "\n\n[CURRENT DATE/TIME CONTEXT \u2014 authoritative, do not override]\n" + buildDateTimeContext()
                // Everything here is context the person explicitly saved in
                // "About You" \u2014 never inferred. Blank fields are just
                // skipped rather than sent as empty instructions.
                val userName = settingsRepo.getSetting(SettingsRepository.KEY_USER_NAME).trim()
                if (userName.isNotBlank()) {
                    systemInstruction += "\nThe person you're talking to is named $userName. Use their name naturally where it fits, not in every single message."
                }
                val interests = settingsRepo.getSetting(SettingsRepository.KEY_USER_INTERESTS).trim()
                if (interests.isNotBlank()) systemInstruction += "\nTheir interests: $interests."
                val commStyle = settingsRepo.getSetting(SettingsRepository.KEY_USER_COMM_STYLE).trim()
                if (commStyle.isNotBlank()) systemInstruction += "\nTheir preferred communication style: $commStyle."
                val learningStyle = settingsRepo.getSetting(SettingsRepository.KEY_USER_LEARNING_STYLE).trim()
                if (learningStyle.isNotBlank()) systemInstruction += "\nTheir preferred learning style: $learningStyle."
                val languages = settingsRepo.getSetting(SettingsRepository.KEY_USER_LANGUAGES).trim()
                if (languages.isNotBlank()) systemInstruction += "\nLanguages they commonly use: $languages."
                val customInstructions = settingsRepo.getSetting(SettingsRepository.KEY_USER_CUSTOM_INSTRUCTIONS).trim()
                if (customInstructions.isNotBlank()) systemInstruction += "\nCustom instructions from the user: $customInstructions."
                val avoid = settingsRepo.getSetting(SettingsRepository.KEY_USER_AVOID).trim()
                if (avoid.isNotBlank()) systemInstruction += "\nThings to avoid: $avoid."
                val memoryEnabled = settingsRepo.getSetting(SettingsRepository.KEY_MEMORY_ENABLED) == "true"
                val webSearchEnabled = settingsRepo.getSetting(SettingsRepository.KEY_WEB_SEARCH_ENABLED) == "true"

                // "Surge Intelligence" modes from the composer picker. Each
                // mode writes a concrete instruction into the system prompt so
                // the choice actually changes behavior rather than being a
                // cosmetic label. BALANCED (Auto) adds nothing, keeping the
                // default untouched.
                when (settingsRepo.getSetting(SettingsRepository.KEY_RESPONSE_MODE)) {
                    "CONCISE" -> systemInstruction += "\nThe user chose Fast mode: give short, direct, concise answers. No fluff, no filler, minimal preamble."
                    "THOROUGH" -> systemInstruction += "\nThe user chose Deep mode: give thorough, well-reasoned, detailed answers with nuance and full context."
                    else -> { /* Auto/BALANCED \u2014 no extra directive */ }
                }

                var finalPrompt = displayText

                // An attached file's extracted text rides along as background
                // context, the same way memory does \u2014 clearly labeled and
                // separate from what the person actually typed, so "summarize
                // this" resolves against the real document content instead of
                // the AI having nothing to work with.
                if (userDocText != null) {
                    finalPrompt = "[ATTACHED FILE: $userDocName]\n${userDocText.take(MAX_DOC_CHARS_IN_PROMPT)}\n\n[CURRENT MESSAGE]\n$displayText"
                }

                if (memoryEnabled) {
                    // Cap what's injected so memory can't silently balloon the
                    // prompt over time, and clearly separate it from the live
                    // message and conversation history so the model (and anyone
                    // debugging output) can tell the difference between
                    // "saved fact" and "what the user just said."
                    val mems = memories.value.take(MAX_MEMORIES_IN_PROMPT).joinToString("\n") { "- ${it.content}" }
                    if (mems.isNotEmpty()) {
                        finalPrompt = "[LONG-TERM MEMORY \u2014 facts the user explicitly asked to be remembered across conversations. This is background context, not something the user just said.]\n$mems\n\n$finalPrompt"
                    }
                }

                // "Chat history" toggle in Settings: when off, prior messages in the
                // thread are not sent as context, so every message is treated
                // as a fresh, standalone query. The messages themselves are
                // still saved and visible in the sidebar — only the context
                // feeding the model is blanked. Failure/stop markers are
                // always stripped so a past error never poisons the next
                // answer as if the assistant had actually said it.
                val historyForRequest = if (settingsRepo.getSetting(SettingsRepository.KEY_CHAT_HISTORY_ENABLED) == "true") {
                    _activeMessages.value.filterNot { it.role == "assistant" && isFailureMarker(it.text) }
                } else emptyList()

                // TTS preference, captured once so the stream callbacks (which
                // run on the IO dispatcher) never re-read settings per token.
                val ttsEnabled = settingsRepo.getSetting(SettingsRepository.KEY_TTS_ENABLED) == "true"
                val ttsVoiceName = settingsRepo.getSetting(SettingsRepository.KEY_VOICE_NAME)
                val ttsSpeed = settingsRepo.getSetting(SettingsRepository.KEY_VOICE_SPEED).toFloatOrNull() ?: 1.0f

                // Create the assistant bubble ahead of the stream so live text
                // renders under it while tokens arrive (and TTS can hear the
                // first complete sentence before the reply finishes).
                val newMsgId = chatDao.insertMessage(ChatMessage(
                    conversationId = conversationId,
                    role = "assistant",
                    text = ""
                )).toInt()
                assistMsgId = newMsgId
                streamingMessageId = newMsgId
                streamingText = ""

                val streamed = StringBuilder()
                var firstTokenAt = -1L
                var ttsReplyStarted = false
                val response = ApiService.generateContentStream(
                    provider = provider,
                    prompt = finalPrompt,
                    systemInstruction = systemInstruction,
                    userApiKey = apiKey,
                    modelName = model,
                    history = historyForRequest,
                    webSearchEnabled = webSearchEnabled,
                    imagePath = userImagePath,
                    onFirstToken = {
                        if (firstTokenAt < 0) firstTokenAt = System.currentTimeMillis()
                        generationState = GenerationState.Streaming
                        // Warm the TTS pipeline the instant content arrives, so
                        // the first completed sentence is phonemized + inferred
                        // while the rest of the reply is still being generated.
                        if (ttsEnabled && !ttsReplyStarted) {
                            ttsReplyStarted = true
                            voiceManager.beginReply(ttsVoiceName, ttsSpeed)
                        }
                    },
                    onToken = { delta ->
                        streamed.append(delta)
                        streamingText = streamed.toString()
                        if (ttsReplyStarted) voiceManager.writeReply(streamingText)
                    }
                )

                val duration = System.currentTimeMillis() - startTime
                totalApiRequests++
                providerRequestCounts[provider] = (providerRequestCounts[provider] ?: 0) + 1
                averageLatencyMs = ((averageLatencyMs * 4) + duration) / 5
                totalEstimatedTokens += estimateTokens(response.text)

                val finalText = response.text.ifBlank { streamed.toString().trim() }
                // Provider-level failures arrive as successful responses with
                // generic text; normalize them to the retryable failure marker
                // so the bubble gets a working Retry action instead of being
                // a dead end the user must retype around.
                val persistText = if (isFailureMarker(finalText) && finalText != TEXT_FAILURE_TEXT) TEXT_FAILURE_TEXT else finalText
                chatDao.updateMessageTextAndSources(newMsgId, persistText, sourcesToJson(response.sources))
                conversationDao.updateMessageCount(conversationId, chatDao.getMessageCount(conversationId), System.currentTimeMillis())

                if (ttsReplyStarted) finishReplyForTts(persistText)
                generationState = GenerationState.Done

                Log.i(
                    "SurgeTTS",
                    "AI reply complete: generation=${duration}ms firstToken=${if (firstTokenAt > 0) firstTokenAt - startTime else -1}ms " +
                        "chars=${streamed.length} ttsStarted=$ttsReplyStarted"
                )

                // Fire-and-forget: renames "Chat 3"-style default titles to
                // something meaningful once there's an actual exchange to
                // name it from. Never blocks the visible reply.
                launch { maybeAutoNameConversation(conversationId) }

                // "If the user [...] leaves Surge in the background and
                // the AI finishes responding, send a simple device
                // notification." No-ops itself if the app is in the
                // foreground, so this is safe to call unconditionally.
                // Gated by the per-event preference so users can silence
                // text replies (or file-analysis replies) without turning
                // off notifications entirely.
                val replyWasFileContext = userDocText != null || userImagePath != null
                val notifyKey = if (replyWasFileContext) SettingsRepository.KEY_NOTIFY_FILE else SettingsRepository.KEY_NOTIFY_RESPONSE
                if (notificationsAllowed(notifyKey)) {
                    NotificationHelper.notifyResponseReady(getApplication(), conversationId, "Your answer is ready.")
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                generationState = GenerationState.Cancelled
                // User pressed "Stop Generation" — not an error, just rethrow so
                // structured concurrency can finish cancelling the job cleanly.
                // Cleanup must run in a NonCancellable context, since normal
                // suspend calls made after cancellation throw immediately.
                withContext(kotlinx.coroutines.NonCancellable) {
                    // Stop generation stops any partial streamed speech too.
                    voiceManager.stop()
                    // The streaming bubble was created up front, so whatever
                    // had been generated so far is written into it once here,
                    // or stopping mid-reply would leave it permanently empty.
                    val partialText = streamingText
                    val idToPersist = assistMsgId
                    if (idToPersist != null) {
                        chatDao.updateMessage(
                            idToPersist,
                            partialText.ifBlank { "*Generation stopped.*" }
                        )
                    } else {
                        chatDao.insertMessage(ChatMessage(conversationId = conversationId, role = "assistant", text = "*Generation stopped.*"))
                    }
                }
                throw e
            } catch (e: Exception) {
                // The technical reason (e.localizedMessage) is logged for
                // debugging but never shown to the person \u2014 just a plain,
                // friendly message, per the "never expose stack traces / raw
                // error text" rule.
                Log.e(TAG, "Send failed", e)
                // Persist the retryable marker (not a one-off sentence) so the
                // inline Retry action recognizes this bubble, and stash the
                // structured reason for the inline error card.
                val errorMsg = TEXT_FAILURE_TEXT
                lastProviderError = if (e is ApiService.ProviderException) {
                    ProviderErrorInfo(e.provider, e.kind.label, e.message)
                } else {
                    ProviderErrorInfo(activeProviderName, ApiService.ProviderErrorKind.UNKNOWN.label, e.localizedMessage)
                }
                val idToUpdate = assistMsgId
                if (idToUpdate != null) {
                    chatDao.updateMessage(idToUpdate, errorMsg)
                } else {
                    chatDao.insertMessage(ChatMessage(conversationId = conversationId, role = "assistant", text = errorMsg))
                }
                generationState = GenerationState.Failed(
                    lastProviderError?.provider ?: activeProviderName,
                    lastProviderError?.kindLabel ?: ApiService.ProviderErrorKind.UNKNOWN.label
                )
                postNotification("Message failed", errorMsg, "ERROR", "HIGH")
            } finally {
                streamingMessageId = null
                isLoadingChat = false
            }
        }
    }

    /**
     * Resends a previous user message. When the original carried an image,
     * re-attach that image (its file is still on disk in app-private storage)
     * so the "Regenerate / resend" action reproduces the exact same request
     * instead of silently dropping the picture and sending only the caption.
     */
    fun resendUserMessage(text: String, imagePath: String?) {
        if (imagePath == null) {
            sendMessage(text)
            return
        }
        clearPendingAttachment()
        pendingImagePath = imagePath
        sendMessage(text)
    }

    /**
     * Auto-names a conversation once there's a real exchange to name it
     * from. Only touches conversations that still have the default
     * "Chat N" placeholder title, so a person's own rename is never
     * overwritten. Failures here are silent and non-critical \u2014 worst case
     * the chat just keeps its placeholder title.
     */
    private suspend fun maybeAutoNameConversation(conversationId: Int) {
        try {
            val conv = conversationDao.getConversationById(conversationId) ?: return
            if (!Regex("^Chat \\d+$").matches(conv.title)) return

            val msgs = chatDao.getMessagesForConversation(conversationId).first()
            val firstUser = msgs.firstOrNull { it.role == "user" }?.text ?: return
            val firstAi = msgs.firstOrNull { it.role == "assistant" }?.text ?: ""
            if (firstAi.isBlank()) return

            val titlePrompt = "Conversation so far:\nUser: ${firstUser.take(300)}\nAssistant: ${firstAi.take(300)}\n\nRespond with ONLY a short chat title (2-5 words). No quotes, no punctuation at the end, no explanation \u2014 just the title text."
            val response = ApiService.generateContent(
                provider = settingsRepo.getSetting(SettingsRepository.KEY_PROVIDER),
                prompt = titlePrompt,
                systemInstruction = "You generate short chat titles only.",
                userApiKey = settingsRepo.getActiveApiKey(),
                modelName = settingsRepo.getActiveModel(),
                history = emptyList(),
                webSearchEnabled = false
            )
            val cleanTitle = response.text.trim().trim('"', '\'', '.', '\n', ' ').take(40)
            if (cleanTitle.isNotBlank() && cleanTitle.length in 2..40 && !cleanTitle.contains("\n")) {
                conversationDao.renameConversation(conversationId, cleanTitle, System.currentTimeMillis())
            }
        } catch (e: Exception) {
            Log.e(TAG, "Auto-naming failed (non-critical)", e)
        }
    }

    // --- Attachments (unified chat: camera, photos, files) ---
    // Previously image generation and file analysis were separate tabs the
    // person had to navigate to. Now an image or file can be attached
    // directly in the chat input; sendMessage() picks up whichever is
    // pending and folds it into the normal conversation.

    var pendingImagePath by mutableStateOf<String?>(null)
        private set
    var pendingDocName by mutableStateOf<String?>(null)
        private set
    private var pendingDocText: String? = null
    private var pendingDocMimeType: String = ""
    private var pendingDocSizeKb: Double = 0.0

    /**
     * Recently attached documents' extracted text, keyed by file name. The
     * extraction only exists transiently at attach time, so without this a
     * retry of a file question would resend the bare caption ("Summarize
     * this.") with no document. Capped to avoid unbounded growth; misses
     * only affect very old retries, which then behave as before.
     */
    private val recentDocTexts = LinkedHashMap<String, String>()
    var isPreparingAttachment by mutableStateOf(false)
        private set
    private var pendingCameraFile: File? = null
    private var attachmentRequestToken = 0

    fun clearPendingAttachment() {
        attachmentRequestToken++
        pendingImagePath = null
        pendingDocName = null
        pendingDocText = null
        pendingDocMimeType = ""
        pendingDocSizeKb = 0.0
    }

    /** Photos picked from the gallery, or any other image content:// URI. */
    fun attachImageFromUri(uri: Uri) {
        clearPendingAttachment()
        isPreparingAttachment = true
        val requestToken = ++attachmentRequestToken
        viewModelScope.launch {
            try {
                val saved = copyUriToFile(uri, "chat_attachments", ".jpg")
                if (requestToken != attachmentRequestToken) return@launch // superseded by a newer attachment pick
                if (saved != null) {
                    pendingImagePath = saved.absolutePath
                } else {
                    postNotification("Couldn't attach picture", "Please try again.", "ERROR", "LOW")
                }
            } finally {
                if (requestToken == attachmentRequestToken) isPreparingAttachment = false
            }
        }
    }

    /** Any document (pdf/docx/txt/csv/etc.) picked via the file browser. */
    fun attachFileFromUri(uri: Uri) {
        clearPendingAttachment()
        isPreparingAttachment = true
        val requestToken = ++attachmentRequestToken
        viewModelScope.launch {
            try {
                val analyzed = DocumentAnalyzer.analyzeUri(getApplication(), uri)
                if (requestToken != attachmentRequestToken) return@launch // superseded by a newer attachment pick
                pendingDocName = analyzed.fileName
                pendingDocText = analyzed.extractedText
                pendingDocMimeType = analyzed.mimeType
                pendingDocSizeKb = analyzed.fileSizeKb
            } catch (e: Exception) {
                Log.e(TAG, "Attach file failed", e)
                postNotification("Couldn't open file", "I couldn't read that file. Please try again.", "ERROR", "MEDIUM")
            } finally {
                if (requestToken == attachmentRequestToken) isPreparingAttachment = false
            }
        }
    }

    /**
     * Creates a destination file + content:// URI for the camera to write
     * into. Must be called before launching the camera intent, since
     * ActivityResultContracts.TakePicture() needs the target URI up front.
     */
    fun createCameraCaptureUri(): Uri {
        val app = getApplication<Application>()
        val dir = File(app.filesDir, "camera_captures").apply { if (!exists()) mkdirs() }
        val file = File(dir, "capture_${System.currentTimeMillis()}.jpg")
        pendingCameraFile = file
        return androidx.core.content.FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", file)
    }

    /** Called from the TakePicture() launcher's callback with the capture result. */
    fun onCameraCaptureResult(success: Boolean) {
        val file = pendingCameraFile
        pendingCameraFile = null
        if (success && file != null && file.exists()) {
            clearPendingAttachment()
            pendingImagePath = file.absolutePath
        }
    }

    private suspend fun copyUriToFile(uri: Uri, subDir: String, suffix: String): File? = withContext(Dispatchers.IO) {
        try {
            val app = getApplication<Application>()
            val dir = File(app.filesDir, subDir).apply { if (!exists()) mkdirs() }
            val dest = File(dir, "att_${System.currentTimeMillis()}$suffix")
            app.contentResolver.openInputStream(uri)?.use { input ->
                dest.outputStream().use { output -> input.copyTo(output) }
            }
            if (dest.exists() && dest.length() > 0) dest else null
        } catch (e: Exception) {
            Log.e(TAG, "copyUriToFile failed", e)
            null
        }
    }

    /** Cancels the current in-flight response. Wires up the "Stop Generation" button. */
    fun stopGeneration() {
        activeGenerationJob?.cancel()
        voiceManager.stop()
        voiceStateMachine.cancel(voiceEpoch)
        settleVoiceTurn()
        generationState = GenerationState.Cancelled
        isLoadingChat = false
    }

    // --- Wake word ("Hey Surge") ---

    /**
     * Turns hands-free listening on or off. Starting the foreground service is
     * the only thing that ever opens the microphone; it is never auto-started.
     */
    fun updateWakeWordEnabled(enabled: Boolean) {
        wakeWordEnabled = enabled
        saveAppSetting(SettingsRepository.KEY_WAKE_WORD_ENABLED, enabled.toString())
        if (!enabled) {
            WakeWordService.stop(getApplication())
            wakeStatusText = "Off"
            return
        }
        if (ContextCompat.checkSelfPermission(getApplication(), Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            wakeNeedsMicPermission = true
            return
        }
        // A live recogniser owns the microphone; wait until it ends instead of
        // starting a second capture client (which would fail on most devices).
        if (isListening) {
            wakePausedForListening = true
            return
        }
        runCatching { WakeWordService.start(getApplication()) }
    }

    /** Result of the microphone permission request the wake toggle triggers. */
    fun onWakePermissionResult(granted: Boolean) {
        wakeNeedsMicPermission = false
        if (!granted) {
            wakeWordEnabled = false
            saveAppSetting(SettingsRepository.KEY_WAKE_WORD_ENABLED, "false")
            wakeStatusText = "Microphone permission denied \u2014 Hey Surge stays off."
            return
        }
        if (wakeWordEnabled) runCatching { WakeWordService.start(getApplication()) }
    }

    /**
     * A model activation arrived. Policy (cooldown, TTS, app lock) is applied
     * here so the service never has to know about the UI.
     */
    fun onWakeWordDetected(score: Float) {
        if (wakeCoordinator.onDetected(score, System.currentTimeMillis()) != WakeDecision.ACCEPTED) return
        if (isPinProtectedBySetting && !isPinVerified) {
            Toast.makeText(getApplication(), "Unlock Surge to use Hey Surge.", Toast.LENGTH_SHORT).show()
            return
        }
        // The detector can hear Surge's own reply. Never wake on our own voice.
        if (isListening || voiceManager.isSpeaking || voiceSession.phase == SurgeVoicePhase.SPEAKING) return
        wakeInitiatedListening = true
        voiceSession.wake()
        startVoiceListening()
    }

    // --- Voice Features ---

    /**
     * Releases the microphone slot held by the wake service before STT opens it.
     *
     * Android gives the microphone to one capture client at a time: leaving the
     * detector running makes SpeechRecognizer fail with "busy" on most devices.
     * That was the reason a wake activation could silently never transcribe.
     */
    private fun pauseWakeForVoice() {
        if (!wakeWordEnabled) return
        wakePausedForListening = true
        WakeWordService.stop(getApplication())
    }

    /** Restarts the wake service once Surge is neither listening nor speaking. */
    private fun resumeWakeAfterVoice() {
        if (!wakePausedForListening) return
        wakePausedForListening = false
        if (!wakeWordEnabled) return
        viewModelScope.launch {
            var waited = 0
            while (isListening && waited < 5_000) {
                delay(100)
                waited += 100
            }
            if (isListening) return@launch
            // Wait out the spoken reply so the detector cannot hear Surge itself.
            waited = 0
            while (voiceManager.isSpeaking && waited < 60_000) {
                delay(200)
                waited += 200
            }
            if (isListening || !wakeWordEnabled) return@launch
            runCatching { WakeWordService.start(getApplication()) }
        }
    }

    fun startVoiceListening(keepListening: Boolean = false) {
        if (isListening) return
        isListening = true
        isKeepListening = keepListening
        voiceManager.stop()
        voiceEpoch = try {
            voiceStateMachine.beginTurn()
        } catch (e: IllegalArgumentException) {
            voiceStateMachine.cancel()
            voiceStateMachine.settle()
            voiceStateMachine.beginTurn()
        }
        voiceSession.setPhase(SurgeVoicePhase.LISTENING)
        voiceSession.shouldListenContinuously = keepListening
        listeningText = "Listening..."
        val contextTerms = TranscriptCleaner.extractContextTerms(_activeMessages.value.takeLast(24).map { it.text })

        // Stop the wake detector first, then give its AudioRecord a moment to
        // close before the recogniser asks for the same microphone.
        val wasDetecting = wakePausedForListening || wakeWordEnabled
        pauseWakeForVoice()

        viewModelScope.launch {
            if (wasDetecting) delay(350)
            if (!isListening) return@launch
            voiceManager.startListening(
                keepListening = keepListening,
                onReady = { listeningText = "Listening..." },
                onPartialResult = { partial ->
                    if (partial.isNotBlank()) listeningText = partial
                },
                onFinalResult = { raw -> handleVoiceFinal(raw, contextTerms) },
                onError = { message -> handleVoiceError(message) }
            )
        }
    }

    private fun handleVoiceError(message: String) {
        voiceManager.cancelListening()
        isListening = false
        isKeepListening = false
        listeningText = ""
        voiceSession.standDown()
        wakeInitiatedListening = false
        pendingVoiceClearChat = false
        resumeWakeAfterVoice()
        Toast.makeText(getApplication(), message, Toast.LENGTH_SHORT).show()
    }

    private fun handleVoiceFinal(raw: String, contextTerms: Set<String>) {
        voiceSession.setPhase(SurgeVoicePhase.THINKING)
        val cleanedRaw = TranscriptCleaner.clean(raw, contextTerms)
        val wakeInitiated = wakeInitiatedListening
        // Only strip when this really is a wake utterance. A manually tapped
        // dictation like "surge pricing is rising" must keep its whole sentence.
        val looksLikeWake = leadingWakePhrase.containsMatchIn(cleanedRaw)
        val wakeCommand = if (wakeInitiated || looksLikeWake) {
            SurgeWakeExtractor.commandFrom(cleanedRaw)
        } else {
            null
        }
        // Anything said after "Hey Surge" is the command, not part of it.
        val cleaned = when {
            wakeCommand == null -> cleanedRaw
            else -> wakeCommand.trim()
        }

        if (cleaned.isBlank()) {
            if (wakeInitiated) {
                // Bare wake phrase: acknowledge, keep the mic open for the command.
                listeningText = "Yes?"
                voiceSession.setPhase(SurgeVoicePhase.LISTENING)
                viewModelScope.launch { speakCommand("Yes?") }
                return
            }
            if (!isKeepListening) handleVoiceError("Didn't catch that \u2014 try again.")
            return
        }

        if (pendingVoiceClearChat) {
            pendingVoiceClearChat = false
            if (SurgeVoiceConfirmation.isAffirmative(cleaned)) {
                endVoicePrompt()
                clearChatHistory()
                Toast.makeText(getApplication(), "Chat cleared.", Toast.LENGTH_SHORT).show()
                return
            }
            if (SurgeVoiceConfirmation.isNegative(cleaned)) {
                endVoicePrompt()
                Toast.makeText(getApplication(), "Okay, kept your chats.", Toast.LENGTH_SHORT).show()
                return
            }
            // Not a yes/no: treat it as a fresh request instead.
        }

        when (val command = VoiceCommands.recognize(cleaned)) {
            is VoiceCommand.Cancel -> {
                endVoicePrompt()
                Toast.makeText(getApplication(), "Cancelled.", Toast.LENGTH_SHORT).show()
            }
            is VoiceCommand.StopSpeaking -> {
                endVoicePrompt()
                voiceManager.stop()
            }
            is VoiceCommand.OpenSettings -> {
                endVoicePrompt()
                openScreen("settings")
            }
            is VoiceCommand.ClearChat -> {
                // Deleting every conversation cannot be undone, so it is never
                // executed from a single spoken command.
                pendingVoiceClearChat = true
                listeningText = "Say yes to confirm"
                voiceSession.setPhase(SurgeVoicePhase.LISTENING)
                viewModelScope.launch {
                    speakCommand("This deletes every chat. Say yes to confirm, or no to keep them.")
                }
                if (!isKeepListening) {
                    // Re-open the recogniser for the yes/no turn.
                    isListening = false
                    startVoiceListening(keepListening = true)
                }
            }
            is VoiceCommand.ReadAloud -> {
                endVoicePrompt()
                val lastReply = _activeMessages.value.lastOrNull { it.role == "assistant" }?.text
                if (lastReply.isNullOrBlank()) {
                    Toast.makeText(getApplication(), "There's nothing to read aloud yet.", Toast.LENGTH_SHORT).show()
                } else {
                    viewModelScope.launch {
                        speakCommand(lastReply)
                    }
                }
            }
            is VoiceCommand.WebSearch -> {
                endVoicePrompt()
                saveAppSetting(SettingsRepository.KEY_WEB_SEARCH_ENABLED, "true")
                val query = command.query
                if (query.isBlank()) {
                    if (currentPromptInput.isNotBlank()) sendMessage(currentPromptInput)
                    else Toast.makeText(getApplication(), "Web search is on.", Toast.LENGTH_SHORT).show()
                } else {
                    sendMessage(query)
                }
            }
            is VoiceCommand.CreateImage -> {
                endVoicePrompt()
                generateRasterImage(command.prompt)
            }
            is VoiceCommand.AutoSend -> {
                endVoicePrompt()
                sendMessage(command.text)
            }
            is VoiceCommand.None -> {
                // A wake-initiated utterance (or one that literally began with
                // "Hey Surge") is a command, so it is sent immediately instead
                // of being parked in the draft field.
                if (wakeInitiated || wakeCommand != null) {
                    endVoicePrompt()
                    sendMessage(cleaned)
                } else {
                    val draft = currentPromptInput
                    val joined = if (draft.isBlank()) cleaned else draft.trimEnd() + " " + cleaned
                    updateDraft(joined)
                    if (isKeepListening) {
                        listeningText = "Listening..."
                    } else {
                        endVoicePrompt()
                    }
                }
            }
        }
    }

    private fun endVoicePrompt() {
        voiceManager.cancelListening()
        isListening = false
        isKeepListening = false
        listeningText = ""
        voiceSession.standDown()
        voiceSession.shouldListenContinuously = false
        wakeInitiatedListening = false
        resumeWakeAfterVoice()
    }

    fun cancelVoiceListening() {
        voiceManager.cancelListening()
        voiceStateMachine.cancel(voiceEpoch)
        settleVoiceTurn()
        isListening = false
        isKeepListening = false
        listeningText = ""
        voiceSession.standDown()
        voiceSession.shouldListenContinuously = false
        wakeInitiatedListening = false
        pendingVoiceClearChat = false
        resumeWakeAfterVoice()
    }

    /** Closes the current voice turn in the state machine. */
    private fun settleVoiceTurn() {
        voiceStateMachine.settle()
    }

    fun stopSpeaking() = voiceManager.stop()

    /**
     * "Preview voice" in Settings \u2014 speaks a short sample through the same
     * TTS engine replies are read aloud with. [voiceId] lets each voice card
     * preview itself; when null it uses the currently selected voice.
     */
    fun previewVoice(voiceId: String? = null) {
        viewModelScope.launch {
            val voiceName = voiceId ?: settingsRepo.getSetting(SettingsRepository.KEY_VOICE_NAME)
            val speed = settingsRepo.getSetting(SettingsRepository.KEY_VOICE_SPEED).toFloatOrNull() ?: 1.0f
            voiceManager.previewVoice(voiceName, speed)
        }
    }

    /** True when the local, offline Kokoro engine is the active speaker. */
    fun isKokoroVoiceActive(): Boolean = voiceManager.isKokoroActive()

    /** Human-readable name of the engine replies are currently read with. */
    fun activeVoiceEngineName(): String = voiceManager.activeEngineName()

    /**
     * Speak [text] with the currently selected voice settings. Single source
     * of the voice / speed / pitch / volume preferences so every speak path
     * stays consistent with what Settings shows.
     */
    private suspend fun speakWithSettings(text: String) {
        voiceManager.speak(
            text = text,
            voiceName = settingsRepo.getSetting(SettingsRepository.KEY_VOICE_NAME),
            speed = settingsRepo.getSetting(SettingsRepository.KEY_VOICE_SPEED).toFloatOrNull() ?: 1.0f,
            pitch = settingsRepo.getSetting(SettingsRepository.KEY_VOICE_PITCH).toFloatOrNull() ?: 1.0f,
            volume = settingsRepo.getSetting(SettingsRepository.KEY_VOICE_VOLUME).toFloatOrNull() ?: 1.0f
        )
    }

    /** Read a reply aloud; honors the "read replies aloud" toggle. */
    private suspend fun speakReply(text: String) {
        if (settingsRepo.getSetting(SettingsRepository.KEY_TTS_ENABLED) == "true") {
            voiceSession.pendingSpoken = text
            voiceSession.setPhase(SurgeVoicePhase.SPEAKING)
            try {
                speakWithSettings(text)
            } finally {
                voiceSession.lastSpoken = text
                voiceSession.setPhase(SurgeVoicePhase.IDLE)
            }
        }
    }

    /** Signal the streaming pipeline that the full reply text is complete. */
    private suspend fun finishReplyForTts(text: String) {
        voiceManager.finishReply(text)
    }

    /** Read [text] aloud on explicit user request, regardless of the toggle. */
    private suspend fun speakCommand(text: String) {
        speakWithSettings(text)
    }

    /**
     * Per-message "Speak" action: reads one reply aloud on demand, even when
     * automatic read-aloud is off. Voice lives with the message controls,
     * not buried in the overflow menu.
     */
    fun speakMessage(text: String) {
        if (text.isBlank()) return
        viewModelScope.launch { speakCommand(text) }
    }

    // --- Image Generation ---

    /**
     * Selected picture aspect ratio ("1:1", "16:9" or "9:16"), chosen in the
     * Create-a-picture dialog. Only ratios the image backend supports are
     * offered — no quality knobs that don't exist.
     */
    var imageAspectRatio by mutableStateOf("1:1")
        private set
    fun selectImageAspectRatio(ratio: String) {
        if (ratio == "1:1" || ratio == "16:9" || ratio == "9:16") imageAspectRatio = ratio
    }
    private fun imageDimensions(): Pair<Int, Int> = when (imageAspectRatio) {
        "16:9" -> 1344 to 768
        "9:16" -> 768 to 1344
        else -> 1024 to 1024
    }

    /** The specific reason an image failed, when the client gave one. */
    private fun imageFailureText(result: com.example.creative.ImageGenerationResult?): String =
        (result as? com.example.creative.ImageGenerationResult.Failure)?.message ?: IMAGE_GEN_FAILURE_TEXT

    fun generateRasterImage(prompt: String, targetConversationId: Int? = null) {
        if (prompt.isBlank() || isGeneratingImage) return
        imagePrompt = prompt
        isGeneratingImage = true
        viewModelScope.launch {
            val activeId = targetConversationId ?: _currentConversationId.value ?: createChatSession()
            // Insert the user's request before attempting generation, so a
            // failure still shows up as a normal exchange instead of the
            // request silently vanishing.
            chatDao.insertMessage(ChatMessage(conversationId = activeId, role = "user", text = prompt))
            var imageResult: com.example.creative.ImageGenerationResult? = null
            try {
                val (imgW, imgH) = imageDimensions()
                imageResult = ApiService.generateAndSaveImage(getApplication(), prompt, imgW, imgH)
                val file = (imageResult as? com.example.creative.ImageGenerationResult.Success)?.file
                if (file != null) {
                    generatedImageFile = file
                    loadSavedImages()
                    chatDao.insertMessage(ChatMessage(conversationId = activeId, role = "assistant", text = "Here's your picture.", imagePath = file.absolutePath))
                    launch { maybeAutoNameConversation(activeId) }
                    if (notificationsAllowed(SettingsRepository.KEY_NOTIFY_IMAGE)) {
                        NotificationHelper.notifyResponseReady(getApplication(), activeId, "Your image is ready.")
                    }
                } else {
                    // Previously a null file (download failed, non-2xx response,
                    // truncated/corrupt image bytes) was silently swallowed \u2014
                    // isGeneratingImage just went back to false with zero
                    // indication anything went wrong, and only a notification
                    // was shown instead of a message in the conversation.
                    chatDao.insertMessage(ChatMessage(conversationId = activeId, role = "assistant", text = imageFailureText(imageResult)))
                }
            } catch (e: Exception) {
                Log.e(TAG, "Image generation failed", e)
                chatDao.insertMessage(ChatMessage(conversationId = activeId, role = "assistant", text = imageFailureText(imageResult)))
            } finally {
                conversationDao.updateMessageCount(activeId, chatDao.getMessageCount(activeId), System.currentTimeMillis())
                isGeneratingImage = false
            }
        }
    }

    /**
     * Retries a picture that previously failed (or regenerates a successful
     * one), without inserting another copy of the user's request \u2014 that's
     * already visible above the failure/success message being retried.
     */
    fun retryImageGeneration(description: String, conversationId: Int) {
        if (description.isBlank() || isGeneratingImage) return
        imagePrompt = description
        isGeneratingImage = true
        isLoadingChat = true
        viewModelScope.launch {
            var imageResult: com.example.creative.ImageGenerationResult? = null
            try {
                val (imgW, imgH) = imageDimensions()
                imageResult = ApiService.generateAndSaveImage(getApplication(), description, imgW, imgH)
                val file = (imageResult as? com.example.creative.ImageGenerationResult.Success)?.file
                if (file != null) {
                    generatedImageFile = file
                    loadSavedImages()
                    chatDao.insertMessage(ChatMessage(conversationId = conversationId, role = "assistant", text = "Here's your picture.", imagePath = file.absolutePath))
                    if (notificationsAllowed(SettingsRepository.KEY_NOTIFY_IMAGE)) {
                        NotificationHelper.notifyResponseReady(getApplication(), conversationId, "Your image is ready.")
                    }
                } else {
                    chatDao.insertMessage(ChatMessage(conversationId = conversationId, role = "assistant", text = imageFailureText(imageResult)))
                }
            } catch (e: Exception) {
                Log.e(TAG, "Retry image generation failed", e)
                chatDao.insertMessage(ChatMessage(conversationId = conversationId, role = "assistant", text = imageFailureText(imageResult)))
            } finally {
                conversationDao.updateMessageCount(conversationId, chatDao.getMessageCount(conversationId), System.currentTimeMillis())
                isGeneratingImage = false
                isLoadingChat = false
            }
        }
    }

    /**
     * Retries a failed text reply (the one whose text is [TEXT_FAILURE_TEXT]).
     * Finds the last user message that produced it, removes the stale failure
     * bubble, and generates a fresh answer \u2014 without inserting a duplicate
     * copy of the user's message, since it is already sitting in the thread.
     */
    fun retryLastMessage() {
        val conversationId = _currentConversationId.value ?: return
        if (isLoadingChat || isGeneratingImage) return
        viewModelScope.launch {
            val msgs = chatDao.getMessagesForConversation(conversationId).first()
            val failureIndex = msgs.indexOfLast { it.role == "assistant" && it.text == TEXT_FAILURE_TEXT }
            val userMsg = if (failureIndex >= 0) {
                msgs.subList(0, failureIndex).lastOrNull { it.role == "user" }
            } else msgs.lastOrNull { it.role == "user" }
            // Remove only the single failure being retried (the one whose
            // question we're about to regenerate) so multiple stale failures
            // in a thread aren't wiped out with just one answer in their place.
            if (failureIndex >= 0) chatDao.deleteMessage(msgs[failureIndex].id)
            if (userMsg != null) {
                regenerateForText(
                    conversationId = conversationId,
                    prompt = userMsg.text,
                    userImagePath = userMsg.imagePath,
                    userDocName = userMsg.filePath,
                    userDocText = userMsg.filePath?.let { recentDocTexts[it] }
                )
            }
        }
    }

    /**
     * Retries a specific failed reply. The "Retry" button on a failed bubble
     * (whose text is [TEXT_FAILURE_TEXT]) calls this: it removes just that
     * stale failure, finds the user message that produced it, and regenerates
     * a fresh answer \u2014 unlike [retryLastMessage], this targets exactly the
     * tapped failure instead of the last one in the thread.
     */
    fun retryMessage(messageId: Int) {
        val conversationId = _currentConversationId.value ?: return
        if (isLoadingChat || isGeneratingImage) return
        viewModelScope.launch {
            val msgs = chatDao.getMessagesForConversation(conversationId).first()
            val index = msgs.indexOfFirst { it.id == messageId }
            if (index < 0 || msgs[index].role != "assistant" || msgs[index].text != TEXT_FAILURE_TEXT) return@launch
            val userMsg = msgs.subList(0, index).lastOrNull { it.role == "user" } ?: return@launch
            chatDao.deleteMessage(messageId)
            regenerateForText(
                conversationId = conversationId,
                prompt = userMsg.text,
                userImagePath = userMsg.imagePath,
                userDocName = userMsg.filePath,
                userDocText = userMsg.filePath?.let { recentDocTexts[it] }
            )
        }
    }

    /**
     * Regenerates an assistant reply for an existing user message without
     * inserting another copy of it. Rebuilds the same context (memory,
     * system instruction, history) as the normal send path so the retried
     * answer is as good as a fresh one.
     */
    fun regenerateForText(
        conversationId: Int,
        prompt: String,
        userImagePath: String? = null,
        userDocName: String? = null,
        userDocText: String? = null
    ) {
        val displayText = prompt.ifBlank { "Say that again" }
        isLoadingChat = true
        lastProviderError = null
        generationState = GenerationState.Preparing
        activeGenerationJob = viewModelScope.launch {
            val startTime = System.currentTimeMillis()
            var assistMsgId: Int? = null
            try {
                val provider = settingsRepo.getSetting(SettingsRepository.KEY_PROVIDER)
                activeProviderName = provider
                val apiKey = settingsRepo.getActiveApiKey()
                val model = settingsRepo.getActiveModel()
                var systemInstruction = settingsRepo.getSetting(SettingsRepository.KEY_SYSTEM_INSTRUCTION)
                systemInstruction += "\n\n[CURRENT DATE/TIME CONTEXT \u2014 authoritative, do not override]\n" + buildDateTimeContext()
                val userName = settingsRepo.getSetting(SettingsRepository.KEY_USER_NAME).trim()
                if (userName.isNotBlank()) systemInstruction += "\nThe person you're talking to is named $userName. Use their name naturally where it fits, not in every single message."
                val interests = settingsRepo.getSetting(SettingsRepository.KEY_USER_INTERESTS).trim()
                if (interests.isNotBlank()) systemInstruction += "\nTheir interests: $interests."
                val commStyle = settingsRepo.getSetting(SettingsRepository.KEY_USER_COMM_STYLE).trim()
                if (commStyle.isNotBlank()) systemInstruction += "\nTheir preferred communication style: $commStyle."
                val memoryEnabled = settingsRepo.getSetting(SettingsRepository.KEY_MEMORY_ENABLED) == "true"
                val webSearchEnabled = settingsRepo.getSetting(SettingsRepository.KEY_WEB_SEARCH_ENABLED) == "true"

                // "Surge Intelligence" modes from the composer picker. Each
                // mode writes a concrete instruction into the system prompt so
                // the choice actually changes behavior rather than being a
                // cosmetic label. BALANCED (Auto) adds nothing, keeping the
                // default untouched.
                when (settingsRepo.getSetting(SettingsRepository.KEY_RESPONSE_MODE)) {
                    "CONCISE" -> systemInstruction += "\nThe user chose Fast mode: give short, direct, concise answers. No fluff, no filler, minimal preamble."
                    "THOROUGH" -> systemInstruction += "\nThe user chose Deep mode: give thorough, well-reasoned, detailed answers with nuance and full context."
                    else -> { /* Auto/BALANCED \u2014 no extra directive */ }
                }

                var finalPrompt = displayText
                // Retries of file questions restore the attached document from
                // the recent-documents cache so the caption isn't sent bare.
                if (userDocText != null) {
                    finalPrompt = "[ATTACHED FILE: $userDocName]\n${userDocText.take(MAX_DOC_CHARS_IN_PROMPT)}\n\n[CURRENT MESSAGE]\n$displayText"
                }
                if (memoryEnabled) {
                    val mems = memories.value.take(MAX_MEMORIES_IN_PROMPT).joinToString("\n") { "- ${it.content}" }
                    if (mems.isNotEmpty()) {
                        finalPrompt = "[LONG-TERM MEMORY \u2014 facts the user explicitly asked to be remembered across conversations.]\n$mems\n\n$finalPrompt"
                    }
                }

                val historyForRequest = if (settingsRepo.getSetting(SettingsRepository.KEY_CHAT_HISTORY_ENABLED) == "true") {
                    _activeMessages.value.filterNot { it.role == "assistant" && isFailureMarker(it.text) }
                } else emptyList()

                // TTS preference, captured once so the stream callbacks never
                // re-read settings per token.
                val ttsEnabled = settingsRepo.getSetting(SettingsRepository.KEY_TTS_ENABLED) == "true"
                val ttsVoiceName = settingsRepo.getSetting(SettingsRepository.KEY_VOICE_NAME)
                val ttsSpeed = settingsRepo.getSetting(SettingsRepository.KEY_VOICE_SPEED).toFloatOrNull() ?: 1.0f

                val newMsgId = chatDao.insertMessage(ChatMessage(
                    conversationId = conversationId,
                    role = "assistant",
                    text = ""
                )).toInt()
                assistMsgId = newMsgId
                streamingMessageId = newMsgId
                streamingText = ""

                val streamed = StringBuilder()
                var firstTokenAt = -1L
                var ttsReplyStarted = false
                val response = ApiService.generateContentStream(
                    provider = provider,
                    prompt = finalPrompt,
                    systemInstruction = systemInstruction,
                    userApiKey = apiKey,
                    modelName = model,
                    history = historyForRequest,
                    webSearchEnabled = webSearchEnabled,
                    imagePath = userImagePath,
                    onFirstToken = {
                        if (firstTokenAt < 0) firstTokenAt = System.currentTimeMillis()
                        generationState = GenerationState.Streaming
                        if (ttsEnabled && !ttsReplyStarted) {
                            ttsReplyStarted = true
                            voiceManager.beginReply(ttsVoiceName, ttsSpeed)
                        }
                    },
                    onToken = { delta ->
                        streamed.append(delta)
                        streamingText = streamed.toString()
                        if (ttsReplyStarted) voiceManager.writeReply(streamingText)
                    }
                )

                val duration = System.currentTimeMillis() - startTime
                totalApiRequests++
                providerRequestCounts[provider] = (providerRequestCounts[provider] ?: 0) + 1
                averageLatencyMs = ((averageLatencyMs * 4) + duration) / 5
                totalEstimatedTokens += estimateTokens(response.text)

                val finalText = response.text.ifBlank { streamed.toString().trim() }
                val persistText = if (isFailureMarker(finalText) && finalText != TEXT_FAILURE_TEXT) TEXT_FAILURE_TEXT else finalText
                chatDao.updateMessageTextAndSources(newMsgId, persistText, sourcesToJson(response.sources))
                conversationDao.updateMessageCount(conversationId, chatDao.getMessageCount(conversationId), System.currentTimeMillis())

                if (ttsReplyStarted) finishReplyForTts(persistText)
                generationState = GenerationState.Done

                Log.i(
                    "SurgeTTS",
                    "Regenerate reply complete: generation=${duration}ms firstToken=${if (firstTokenAt > 0) firstTokenAt - startTime else -1}ms " +
                        "chars=${streamed.length} ttsStarted=$ttsReplyStarted"
                )
                val notifyKey = if (userImagePath != null || userDocName != null) SettingsRepository.KEY_NOTIFY_FILE else SettingsRepository.KEY_NOTIFY_RESPONSE
                if (notificationsAllowed(notifyKey)) {
                    NotificationHelper.notifyResponseReady(getApplication(), conversationId, "Your answer is ready.")
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                generationState = GenerationState.Cancelled
                withContext(kotlinx.coroutines.NonCancellable) {
                    voiceManager.stop()
                    val partialText = streamingText
                    val idToPersist = assistMsgId
                    if (idToPersist != null) {
                        chatDao.updateMessage(
                            idToPersist,
                            partialText.ifBlank { "*Generation stopped.*" }
                        )
                    } else {
                        chatDao.insertMessage(ChatMessage(conversationId = conversationId, role = "assistant", text = "*Generation stopped.*"))
                    }
                }
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Regenerate failed", e)
                lastProviderError = if (e is ApiService.ProviderException) {
                    ProviderErrorInfo(e.provider, e.kind.label, e.message)
                } else {
                    ProviderErrorInfo(activeProviderName, ApiService.ProviderErrorKind.UNKNOWN.label, e.localizedMessage)
                }
                generationState = GenerationState.Failed(
                    lastProviderError?.provider ?: activeProviderName,
                    lastProviderError?.kindLabel ?: ApiService.ProviderErrorKind.UNKNOWN.label
                )
                val idToUpdate = assistMsgId
                if (idToUpdate != null) {
                    chatDao.updateMessage(idToUpdate, TEXT_FAILURE_TEXT)
                } else {
                    chatDao.insertMessage(ChatMessage(conversationId = conversationId, role = "assistant", text = TEXT_FAILURE_TEXT))
                }
            } finally {
                streamingMessageId = null
                isLoadingChat = false
            }
        }
    }

    /** Selects a previously-generated image for viewing, without regenerating anything. */
    fun viewSavedImage(file: File) {
        generatedImageFile = file
    }

    /**
     * Maps each generated image's absolute path to the conversation it came
     * from, so the Library screen can show "From: [conversation]" and let
     * the person open that chat \u2014 without needing a separate metadata
     * table just to track something the messages table already records.
     */
    suspend fun getImageConversationMap(): Map<String, Pair<Int, String>> {
        val convTitleMap = conversations.value.associateBy { it.id }
        return chatDao.getAllImageMessages()
            .filter { it.imagePath != null }
            .associate { msg ->
                msg.imagePath!! to Pair(msg.conversationId, convTitleMap[msg.conversationId]?.title ?: "Chat")
            }
    }

    private fun loadSavedImages() {
        viewModelScope.launch {
            val dir = File(getApplication<Application>().filesDir, "generated_images")
            if (dir.exists()) {
                _savedImages.value = dir.listFiles { f -> f.isFile && f.extension == "png" }?.toList() ?: emptyList()
            }
        }
    }

    // --- Chat Management ---

    fun selectConversation(id: Int) {
        // Before switching away, stash the current draft under its own
        // conversation id, then restore the incoming conversation's saved
        // draft \u2014 so the user's unfinished message follows them between chats.
        _currentConversationId.value?.let { saveConversationDraft(it) }
        _currentConversationId.value = id
        restoreConversationDraft(id)
        // A confirmation belongs to the conversation it was asked in. Switching
        // away drops it so a later "yes" here can't trigger the old action.
        pendingAction = null
    }

    suspend fun createChatSession(title: String? = null): Int {
        val temporary = temporaryChatActive
        val newId = conversationDao.insertConversation(Conversation(
            title = title ?: if (temporary) "Temporary chat" else "Chat ${conversations.value.size + 1}",
            workspace = _activeWorkspace.value,
            aiProvider = settingsRepo.getSetting(SettingsRepository.KEY_PROVIDER),
            modelUsed = settingsRepo.getActiveModel(),
            isTemporary = temporary
        )).toInt()
        _currentConversationId.value?.let { saveConversationDraft(it) }
        _currentConversationId.value = newId
        restoreConversationDraft(newId)
        pendingAction = null
        if (!temporary) runCatching { accountManager.enqueue(EntityKind.CONVERSATION, newId.toLong(), SyncOpType.CREATE) }
        return newId
    }

    /**
     * Renames a conversation. Whitespace-only names are rejected rather than
     * leaving an invisible title, the value is length-capped, and the change
     * is queued for account sync so a later sign-in doesn't overwrite it.
     */
    fun renameChat(id: Int, newName: String) {
        val title = newName.trim().take(80)
        if (title.isBlank()) return
        viewModelScope.launch {
            conversationDao.renameConversation(id, title, System.currentTimeMillis())
            runCatching {
                accountManager.enqueue(EntityKind.CONVERSATION, id.toLong(), SyncOpType.UPDATE)
            }
        }
    }

    fun togglePinChat(id: Int) {
        viewModelScope.launch {
            val conv = conversations.value.find { it.id == id } ?: return@launch
            conversationDao.updatePinned(id, !conv.isPinned)
        }
    }

    fun toggleFavoriteChat(id: Int) {
        viewModelScope.launch {
            val conv = conversations.value.find { it.id == id } ?: return@launch
            conversationDao.updateFavorite(id, !conv.isFavorite)
        }
    }

    fun archiveChat(id: Int) {
        viewModelScope.launch {
            conversationDao.updateArchived(id, true)
            if (_currentConversationId.value == id) _currentConversationId.value = conversations.value.firstOrNull { !it.isArchived }?.id
        }
    }

    fun unarchiveChat(id: Int) {
        viewModelScope.launch { conversationDao.updateArchived(id, false) }
    }

    fun moveConversationToWorkspace(id: Int, workspace: String) {
        viewModelScope.launch { conversationDao.updateWorkspace(id, workspace) }
    }

    /// Deletes a chat entirely \u2014 messages, the conversation row, any Library
    /// files tied to it, and the referenced image files on disk \u2014 so nothing
    /// (not even search results) is left pointing at a removed conversation.
    fun deleteChat(id: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            val messages = chatDao.getMessagesForConversation(id).first()
            chatDao.clearHistoryForConversation(id)
            conversationDao.deleteConversation(id)
            libraryFileDao.deleteFilesForConversation(id)
            runCatching { accountManager.enqueue(EntityKind.CONVERSATION, id.toLong(), SyncOpType.DELETE) }
            messages.forEach { msg ->
                runCatching { accountManager.enqueue(EntityKind.MESSAGE, msg.id.toLong(), SyncOpType.DELETE) }
                deleteReferencedFile(msg.imagePath)
                deleteReferencedFile(msg.filePath)
            }
            if (_currentConversationId.value == id) _currentConversationId.value = conversations.value.firstOrNull()?.id
        }
    }

    private fun deleteReferencedFile(path: String?) {
        if (path.isNullOrBlank()) return
        try {
            val f = File(path)
            // Only remove files we actually generated (images/attachments live
            // under our own app storage) \u2014 never anything outside the sandbox.
            if (f.exists() && f.parentFile?.name?.equals("generated_images", ignoreCase = true) == true) f.delete()
        } catch (e: Exception) {
            Log.w(TAG, "Could not remove referenced file $path", e)
        }
    }

    /// Deletes a generated picture from the Library: removes the file from
    /// disk and deletes the chat message(s) that reference it, so it no longer
    /// surfaces in chat history or search results either.
    fun deleteGeneratedPicture(filePath: String) {
        viewModelScope.launch(Dispatchers.IO) {
            deleteReferencedFile(filePath)
            chatDao.deleteMessagesWithImage(filePath)
            loadSavedImages()
        }
    }

    fun clearChatHistory() {
        val id = _currentConversationId.value ?: return
        pendingAction = null
        viewModelScope.launch {
            chatDao.clearHistoryForConversation(id)
            conversationDao.updateMessageCount(id, 0, System.currentTimeMillis())
        }
    }
     /**
     * "Delete all chats" in Settings \u2014 a hard data wipe: every conversation
     * (active and archived) plus every message is removed, and the current
     * conversation selection is dropped so the chat screen starts fresh.
     */
    fun deleteAllChats() {
        viewModelScope.launch(Dispatchers.IO) {
            val all = conversationDao.getAllActiveConversations().first() + conversationDao.getArchivedConversations().first()
            all.forEach {
                val messages = chatDao.getMessagesForConversation(it.id).first()
                messages.forEach { msg ->
                    deleteReferencedFile(msg.imagePath)
                    deleteReferencedFile(msg.filePath)
                }
                chatDao.clearHistoryForConversation(it.id)
                libraryFileDao.deleteFilesForConversation(it.id)
            }
            conversationDao.deleteAllConversations()
            _currentConversationId.value = null
            pendingAction = null
        }
    }

    /**
     * Builds the plain-text export for a conversation and hands it back so the
     * caller can put it in front of the user (share sheet, clipboard, etc).
     *
     * This used to write a file into context.cacheDir and just report
     * "Export successful" — but nothing in the app ever surfaced that file
     * anywhere the person could actually open it, so "successful" meant
     * "invisible." It also always read activeMessages (the currently OPEN
     * conversation) regardless of which conversation's export button was
     * pressed, so exporting from the sidebar could silently export the wrong
     * chat. And the file write ran synchronously on the caller's thread.
     * This version fetches the right conversation's own messages and does no
     * disk I/O at all — the text goes straight to Android's share sheet.
     */
    suspend fun buildConversationExportText(id: Int): String? = withContext(Dispatchers.IO) {
        val conv = conversations.value.find { it.id == id } ?: return@withContext null
        val msgs = chatDao.getMessagesForConversation(id).first()
        if (msgs.isEmpty()) return@withContext null
        buildString {
            appendLine("Surge \u2014 ${conv.title}")
            appendLine("\u2014".repeat(24))
            msgs.forEach { m -> appendLine("${if (m.role == "user") "You" else "Surge"}: ${m.text}"); appendLine() }
        }.trim()
    }

    /**
     * Builds a combined summary of every conversation (title, workspace and
     * message count) for a "Data \u2192 Export all chats" action in Settings.
     */
    suspend fun buildAllChatsExportText(): String = withContext(Dispatchers.IO) {
        val all = conversationDao.getAllActiveConversations().first()
        buildString {
            appendLine("Surge \u2014 All chats")
            appendLine("\u2014".repeat(24))
            all.sortedByDescending { it.lastModifiedDate }.forEach { c ->
                appendLine("${c.title}  [${c.workspace}]  \u2014 ${c.messageCount} messages")
            }
        }.trim()
    }

    /**
     * "Export insights" in the Insights screen \u2014 a plain-text summary of the
     * same usage story shown on screen, handed straight to the share sheet.
     */
    fun buildInsightsExportText(): String = buildString {
        appendLine("Surge \u2014 Insights")
        appendLine("\u2014".repeat(24))
        appendLine("Requests sent: $totalApiRequests")
        appendLine("Average response time: ${averageLatencyMs}ms")
        appendLine("Estimated words used: $totalEstimatedTokens")
        appendLine()
        appendLine("Conversations: ${conversations.value.size}")
        appendLine("Archived: ${archivedConversations.value.size}")
        appendLine("Messages total: ${conversations.value.sumOf { it.messageCount }}")
        appendLine("Bookmarks: ${bookmarkedMessages.value.size}")
        appendLine()
        appendLine("Pictures: ${savedImages.value.size}")
        appendLine("Files: ${libraryFiles.value.size}")
        appendLine("Memories: ${memories.value.size}")
    }.trim()

    fun deleteMessage(id: Int) = viewModelScope.launch {
        chatDao.deleteMessage(id)
        runCatching { accountManager.enqueue(EntityKind.MESSAGE, id.toLong(), SyncOpType.DELETE) }
    }

    /** Batch-deletes every message selected in multi-select mode. */
    fun deleteMessages(ids: List<Int>) = viewModelScope.launch {
        if (ids.isEmpty()) return@launch
        chatDao.deleteMessages(ids)
        ids.forEach { runCatching { accountManager.enqueue(EntityKind.MESSAGE, it.toLong(), SyncOpType.DELETE) } }
    }

    /** Batch bookmarks/unbookmarks every message selected in multi-select mode. */
    fun setBookmarked(ids: List<Int>, isBookmarked: Boolean) = viewModelScope.launch {
        if (ids.isEmpty()) return@launch
        ids.forEach { id -> chatDao.updateBookmarked(id, isBookmarked) }
    }

    fun updateChatMessage(id: Int, text: String) = viewModelScope.launch { chatDao.updateMessage(id, text) }

    /**
     * "Edit message" from the long-press action sheet. The edited text replaces
     * the stored user message (so the thread reflects what was really said),
     * stale replies below it are removed, and a fresh answer is regenerated
     * in place \u2014 without inserting a second copy of the user message. Image
     * requests route back through image generation; file questions restore
     * their document context when still cached.
     */
    fun editMessageAndReply(messageId: Int, newText: String) {
        if (newText.isBlank()) return
        viewModelScope.launch {
            val convId = _currentConversationId.value ?: return@launch
            val msgs = chatDao.getMessagesForConversation(convId).first()
            val target = msgs.firstOrNull { it.id == messageId } ?: return@launch
            if (!target.isBookmarked) {
                chatDao.updateMessage(messageId, newText)
            }
            // Drop everything below the edited message so the regenerated
            // answer (or picture) never sits under a stale reply.
            val idx = msgs.indexOfFirst { it.id == messageId }
            msgs.drop(idx + 1).forEach { chatDao.deleteMessage(it.id) }
            // "Edit a create-a-picture request" still hits image generation
            // the same way a new message would.
            val imageDesc = matchImageGenerationPrompt(newText)
            if (imageDesc != null && target.imagePath == null) {
                retryImageGeneration(imageDesc, convId)
                return@launch
            }
            regenerateForText(
                conversationId = convId,
                prompt = newText,
                userImagePath = target.imagePath,
                userDocName = target.filePath,
                userDocText = target.filePath?.let { recentDocTexts[it] }
            )
        }
    }

    /**
     * "Continue from here" on a long-pressed message: forks the current
     * conversation into a brand-new chat that carries every message up to and
     * including the selected one, giving the person a branch to explore a
     * different direction without damaging the original thread.
     */
    fun branchConversationAt(chatMessageId: Int) {
        viewModelScope.launch {
            val sourceId = _currentConversationId.value ?: return@launch
            val sourceMessages = chatDao.getMessagesForConversation(sourceId).first()
            val targetIndex = sourceMessages.indexOfFirst { it.id == chatMessageId }
            if (targetIndex < 0) return@launch
            val thread = sourceMessages.take(targetIndex + 1)

            val sourceConv = conversations.value.firstOrNull { it.id == sourceId }
            val branchId = conversationDao.insertConversation(Conversation(
                title = "Branch of ${sourceConv?.title ?: "conversation"}",
                workspace = _activeWorkspace.value,
                aiProvider = settingsRepo.getSetting(SettingsRepository.KEY_PROVIDER),
                modelUsed = settingsRepo.getActiveModel(),
                isTemporary = false
            )).toInt()

            thread.forEach { src ->
                chatDao.insertMessage(ChatMessage(
                    conversationId = branchId,
                    role = src.role,
                    text = src.text,
                    timestamp = src.timestamp,
                    isOnlineModel = src.isOnlineModel,
                    filePath = src.filePath,
                    imagePath = src.imagePath,
                    sources = src.sources,
                    isBookmarked = src.isBookmarked
                ))
            }
            selectConversation(branchId)
        }
    }

    // --- File Assistant ---

    fun analyzeLocalDocument(doc: AnalyzedDocument) {
        selectedDoc = doc
        isAnalyzingDoc = true
        viewModelScope.launch {
            try {
                docSummaryState = DocumentAnalyzer.generateSummary(doc, settingsRepo.getSetting(SettingsRepository.KEY_PROVIDER), settingsRepo.getActiveApiKey(), settingsRepo.getActiveModel())
            } catch (e: Exception) {
                // Same crash risk as parseCustomFileUri had: an uncaught
                // exception here (bad network, bad key) would take down the
                // whole app instead of just failing this one summary. The
                // real reason is logged, not shown \u2014 the person just sees
                // a plain "try again" message.
                Log.e(TAG, "Preset summary generation failed", e)
                docSummaryState = "I couldn't summarize this file. Please try again."
            } finally {
                isAnalyzingDoc = false
            }
        }
    }

    fun parseCustomFileUri(uri: Uri) {
        isAnalyzingDoc = true
        viewModelScope.launch {
            try {
                val analyzed = DocumentAnalyzer.analyzeUri(getApplication(), uri)
                _analyzedDocs.value += analyzed
                selectedDoc = analyzed
                docSummaryState = try {
                    DocumentAnalyzer.generateSummary(analyzed, settingsRepo.getSetting(SettingsRepository.KEY_PROVIDER), settingsRepo.getActiveApiKey(), settingsRepo.getActiveModel())
                } catch (e: Exception) {
                    // File reading succeeded but the AI summary call failed
                    // (network, bad key, etc). Previously this exception was
                    // uncaught here and would crash the whole app instead of
                    // just showing an error for the summary step.
                    Log.e(TAG, "Summary generation failed", e)
                    "I couldn't summarize this file, but you can still ask questions about it."
                }
            } catch (e: Exception) {
                Log.e(TAG, "File analysis failed", e)
                postNotification("Couldn't open file", "I couldn't read that file. Please try again.", "ERROR", "MEDIUM")
            } finally {
                isAnalyzingDoc = false
            }
        }
    }

    fun askDocQuestion(question: String) {
        val doc = selectedDoc ?: return
        viewModelScope.launch {
            sendMessage("Regarding document ${doc.fileName}: $question")
        }
    }

    // --- Settings & Workspace ---

    fun saveAppSetting(key: String, value: String) {
        viewModelScope.launch { settingsRepo.saveSetting(key, value) }
    }

    /**
     * Master + per-event gate for completion notifications. The master switch
     * silences everything; otherwise each event type is individually gated.
     */
    suspend fun notificationsAllowed(eventKey: String): Boolean {
        if (settingsRepo.getSetting(SettingsRepository.KEY_NOTIFICATIONS_MASTER) != "true") return false
        return settingsRepo.getSetting(eventKey) == "true"
    }

    fun selectWorkspace(ws: String) {
        _activeWorkspace.value = ws
        saveAppSetting(SettingsRepository.KEY_ACTIVE_WORKSPACE, ws)
    }

    // --- Memory ---

    /**
     * Transparent keyword categorization for memory cards (Learning,
     * Projects, Preferences, General). Rule-based and explainable — no AI
     * involvement, so nothing surprising is ever asserted about the user.
     */
    fun categorizeMemory(content: String): String {
        val t = " $content ".lowercase()
        return when {
            listOf("project", "work on", "working on", "deadline", "meeting", "client", "code", "app ", "startup", "business").any { it in t } -> "Projects"
            listOf("prefer", "like", "love", "hate", "want", "detailed", "short answer", "explain", "style", "always", "never").any { it in t } -> "Preferences"
            listOf("learn", "study", "course", "exam", "language", "practice", "read about", "teach me").any { it in t } -> "Learning"
            else -> "General"
        }
    }

    fun addMemory(text: String) {
        viewModelScope.launch {
            if (text.isNotBlank()) {
                val id = memoryDao.insertMemory(LongTermMemory(content = text, category = categorizeMemory(text))).toInt()
                runCatching { accountManager.enqueue(EntityKind.MEMORY, id.toLong(), SyncOpType.CREATE) }
            }
        }
    }

    /// Saves a chat message as a long-term memory. Keeps the source
    /// conversation id so the "Why does Surge remember this?" view can point
    /// back to the actual chat it came from.
    fun saveMessageAsMemory(text: String, conversationId: Int?) {
        if (text.isBlank()) return
        viewModelScope.launch {
            memoryDao.insertMemory(LongTermMemory(content = text, sourceConversationId = conversationId?.takeIf { it > 0 }, category = categorizeMemory(text)))
        }
    }

    fun deleteMemory(id: Int) {
        viewModelScope.launch {
            memoryDao.deleteMemory(id)
            runCatching { accountManager.enqueue(EntityKind.MEMORY, id.toLong(), SyncOpType.DELETE) }
        }
    }

    fun editMemory(id: Int, newContent: String) {
        viewModelScope.launch { if (newContent.isNotBlank()) memoryDao.updateMemory(id, newContent) }
    }

    fun clearAllMemories() {
        viewModelScope.launch { memoryDao.clearAll() }
    }

    /**
     * Resolves the title of the conversation a memory was saved from, if any.
     * Used by the Memories screen to show "From: [conversation]" instead of
     * only a generic explanation.
     */
    suspend fun memorySourceTitle(sourceConversationId: Int?): String? {
        if (sourceConversationId == null) return null
        val conv = conversations.value.firstOrNull { it.id == sourceConversationId }
            ?: conversationDao.getConversationById(sourceConversationId)
            ?: return null
        return conv.title
    }

    // --- Security (app lock) ---

    private fun observeAppLifecycle() {
        runCatching {
            ProcessLifecycleOwner.get().lifecycle.addObserver(LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_STOP -> onAppBackgrounded()
                    Lifecycle.Event.ON_START -> onAppForegrounded()
                    else -> Unit
                }
            })
        }
    }

    private var backgroundedAtEpoch = 0L

    /** True when the device screen went dark while Surge was in the background. */
    private var screenLockedWhileAway = false

    fun onAppBackgrounded() {
        // Only start the timer when the lock is meaningful; otherwise ignore.
        backgroundedAtEpoch = if (isPinProtectedBySetting) System.currentTimeMillis() else 0L
    }

    /**
     * Device screen turned off (ACTION_SCREEN_OFF). "Lock when the screen turns
     * off" is honoured here rather than on return, so the unlocked session dies
     * with the display instead of lingering until the next foreground.
     */
    fun onDeviceScreenLocked() {
        if (!isPinProtectedBySetting) return
        screenLockedWhileAway = true
        if (lockOnScreenOff) isPinVerified = false
    }

    /**
     * Back in the foreground. The three lock triggers are resolved in one place,
     * in a fixed order, so they can never race or raise a second prompt:
     *
     *  1. "Lock every time"    -> any real leave-and-return locks, timeout or not.
     *  2. "Lock on screen off" -> the screen went dark while we were away.
     *  3. Otherwise the seconds-based grace timeout decides.
     */
    fun onAppForegrounded() {
        val lastBg = backgroundedAtEpoch
        val screenWasLocked = screenLockedWhileAway
        backgroundedAtEpoch = 0L
        screenLockedWhileAway = false
        if (!isPinProtectedBySetting) return
        val shouldRelock = when {
            // lastBg == 0L means we never actually left (cold start): there is
            // no session to protect and no prompt to raise.
            lastBg == 0L -> false
            lockEveryTime -> true
            lockOnScreenOff && screenWasLocked -> true
            else -> {
                val timeout = lockTimeoutSeconds
                timeout <= 0 || System.currentTimeMillis() - lastBg >= timeout * 1000L
            }
        }
        if (shouldRelock) isPinVerified = false
    }

    val lockTimeoutSeconds: Int get() = settingsRepo.lockTimeoutSeconds()
    val lockOnScreenOff: Boolean get() = settingsRepo.lockOnScreenOff()
    val lockEveryTime: Boolean get() = settingsRepo.lockEveryTime()

    /**
     * Grace period before the PIN is required again, in seconds. The options are
     * deliberately short — this is a "step away for a moment" allowance, not a
     * minutes-long window where someone else can read the conversation.
     */
    fun setLockTimeout(seconds: Int) {
        if (seconds in LOCK_TIMEOUT_OPTIONS) {
            saveAppSetting(SettingsRepository.KEY_LOCK_TIMEOUT, seconds.toString())
        }
    }

    fun setLockOnScreenOff(enabled: Boolean) {
        saveAppSetting(SettingsRepository.KEY_LOCK_ON_SCREEN_OFF, enabled.toString())
    }

    fun setLockEveryTime(enabled: Boolean) {
        saveAppSetting(SettingsRepository.KEY_LOCK_EVERY_TIME, enabled.toString())
    }



    /** Milliseconds remaining until a lockout expires (0 when not locked out). */
    fun pinLockedOutRemainingMillis(): Long {
        val remaining = pinLockedUntilEpoch - System.currentTimeMillis()
        return if (remaining > 0) remaining else 0L
    }

    /**
     * Verifies a candidate PIN. Counts consecutive failures and imposes the
     * increasing lockout delay from [PinLockoutPolicy]; the lock screen and
     * the change/remove dialogs all route through here so a wrong PIN is
     * punished once, everywhere.
     */
    fun verifySecurityPin(pin: String): Boolean {
        val now = System.currentTimeMillis()
        if (now < pinLockedUntilEpoch) return false
        if (settingsRepo.verifyPin(pin)) {
            pinFailureCount = 0
            pinLockedUntilEpoch = 0L
            settingsRepo.resetPinFailures()
            isPinVerified = true
            return true
        }
        val failures = (pinFailureCount + 1).coerceAtMost(999)
        val delay = PinLockoutPolicy.delayAfterFailedAttempt(failures.toLong())
        pinFailureCount = failures
        pinLockedUntilEpoch = if (delay > 0) now + delay else 0L
        settingsRepo.recordPinFailures(pinFailureCount, pinLockedUntilEpoch)
        return false
    }

    /** Enables the app lock, storing only the salted hash of the new PIN. */
    fun setSecurityPin(pin: String) {
        if (pin.length != 4 || pin.any { !it.isDigit() }) return
        viewModelScope.launch {
            val salt = PinHasher.newSalt()
            settingsRepo.savePin(PinHasher.hash(pin, salt), salt)
            isPinProtectedBySetting = true
            pinFailureCount = 0
            pinLockedUntilEpoch = 0L
        }
    }

    /** Disables the app lock, wiping the stored credential entirely. */
    fun clearSecurityPin() {
        viewModelScope.launch {
            settingsRepo.clearPin()
            isPinProtectedBySetting = false
            pinFailureCount = 0
            pinLockedUntilEpoch = 0L
        }
    }

    // --- Generated video library ---

    private fun loadSavedVideos() {
        viewModelScope.launch {
            val dir = File(getApplication<Application>().filesDir, "generated_videos")
            if (dir.exists()) {
                _savedVideos.value = dir.listFiles { f -> f.isFile && f.extension == "mp4" }?.toList()
                    ?: emptyList()
            }
        }
    }

    /** Which conversation (and its title) each saved video came from. */
    suspend fun getVideoConversationMap(): Map<String, Pair<Int, String>> {
        val convTitleMap = conversations.value.associateBy { it.id }
        return chatDao.getAllVideoMessages()
            .filter { it.videoPath != null }
            .associate { msg ->
                val path = msg.videoPath ?: ""
                path to (msg.conversationId to (convTitleMap[msg.conversationId]?.title ?: "Chat"))
            }
    }

    /** Deletes a generated clip, its chat references and refreshes the library. */
    fun deleteGeneratedVideo(filePath: String) {
        viewModelScope.launch(Dispatchers.IO) {
            deleteReferencedFile(filePath)
            chatDao.deleteMessagesWithVideo(filePath)
            loadSavedVideos()
        }
    }

    fun saveVideoBackendUrl(url: String) {
        videoBackendStatus = null
        saveAppSetting(SettingsRepository.KEY_VIDEO_BACKEND_URL, url.trim())
    }

    /** Pings the user's Agnes server so the setting reports real reachability. */
    fun testVideoBackend() {
        videoBackendStatus = "Checking\u2026"
        viewModelScope.launch {
            val base = settingsRepo.getSetting(SettingsRepository.KEY_VIDEO_BACKEND_URL).trim().trimEnd('/')
            if (base.isBlank()) {
                videoBackendStatus = "Enter the backend URL first."
                return@launch
            }
            val status = try {
                withContext(Dispatchers.IO) {
                    val request = okhttp3.Request.Builder()
                        .url("$base/api/config")
                        .get()
                        .header("User-Agent", "SurgeAI/1.0")
                        .build()
                    okhttp3.OkHttpClient.Builder()
                        .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
                        .readTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
                        .build()
                        .newCall(request)
                        .execute()
                        .use { response ->
                            if (!response.isSuccessful) {
                                "Server answered HTTP ${response.code}."
                            } else {
                                val apiKey = JSONObject(response.body?.string() ?: "{}").optString("api_key")
                                if (apiKey.isNotBlank()) {
                                    "Connected \u2014 an Agnes API key is set on the server."
                                } else {
                                    "Server reachable, but no Agnes API key is set. Open the server Web UI and add one."
                                }
                            }
                        }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                "Couldn't reach $base \u2014 is the server running?"
            }
            videoBackendStatus = status
        }
    }

    // --- App lock (biometric re-entry) ---

    /**
     * Called after the system biometric prompt succeeds: clears any lockout and
     * marks the session unlocked. The stored PIN is untouched.
     */
    fun unlockWithBiometric() {
        if (!isPinProtectedBySetting) return
        if (System.currentTimeMillis() < pinLockedUntilEpoch) return
        pinFailureCount = 0
        pinLockedUntilEpoch = 0L
        settingsRepo.resetPinFailures()
        isPinVerified = true
    }

    /** Drops the in-memory unlock (screen off / leaving the app). */
    fun relockNow() {
        if (isPinProtectedBySetting) isPinVerified = false
    }

    // --- Notifications ---

    fun postNotification(title: String, message: String, category: String, priority: String = "MEDIUM") {
        _notifications.value = listOf(SystemNotification(title = title, message = message, category = category, priority = priority)) + _notifications.value
    }

    fun dismissNotification(id: Int) {
        _notifications.value = _notifications.value.filter { it.id != id }
    }

    fun clearAllNotifications() { _notifications.value = emptyList() }

    override fun onCleared() {
        super.onCleared()
        // Persist the current conversation's draft before the ViewModel dies
        // so nothing typed is ever lost on exit.
        _currentConversationId.value?.let { saveConversationDraft(it) }
        draftSaveJob?.cancel()
        voiceManager.destroy()
    }
}
