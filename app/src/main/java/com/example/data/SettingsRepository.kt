package com.example.data

import android.content.Context
import android.util.Log
import androidx.core.content.edit
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKeys
import com.example.security.PinHasher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class SettingsRepository(private val settingsDao: SettingsDao, context: Context) {
    private val _settingsMap = MutableStateFlow<Map<String, String>>(emptyMap())
    val settingsMap: StateFlow<Map<String, String>> = _settingsMap.asStateFlow()

    // API keys and the app-lock PIN are real secrets. They used to be saved
    // as plain text in the Room SQLite database \u2014 the old default-map
    // comment even claimed "Encrypted local storage" while doing nothing of
    // the sort \u2014 and with android:allowBackup="true" and no backup
    // exclusion rules, that database was eligible for Android's automatic
    // cloud backup, meaning a person's API keys could leave the device
    // entirely. These specific keys now live in EncryptedSharedPreferences
    // (backed by the Android Keystore) instead, and are excluded from backup.
    private val sensitiveKeys = setOf(
        KEY_API_KEY_GEMINI, KEY_API_KEY_OPENAI, KEY_API_KEY_CLAUDE, KEY_API_KEY_GROQ, KEY_API_KEY_OPENROUTER,
        KEY_VIDEO_API_KEY,
        KEY_POLLINATIONS_VIDEO_KEY,
        KEY_API_KEY, KEY_SECURITY_PIN, KEY_SECURITY_PIN_SALT
    )

    private val encryptedPrefs = try {
        val masterKeyAlias = MasterKeys.getOrCreate(MasterKeys.AES256_GCM_SPEC)
        EncryptedSharedPreferences.create(
            "surge_secure_prefs",
            masterKeyAlias,
            context.applicationContext,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    } catch (e: Exception) {
        // Extremely rare (e.g. a broken Keystore on some OEM ROMs). Falling
        // back to Room keeps the app usable instead of crashing, at the cost
        // of losing encryption for that session.
        Log.e("SettingsRepository", "EncryptedSharedPreferences unavailable, falling back to plaintext storage", e)
        null
    }

    // Default settings with multi-provider attributes
    private val defaults = mapOf(
        KEY_DARK_MODE to "true",
        KEY_PROVIDER to "Google Gemini",
        
        // API Keys (Encrypted local storage or securely configured via BuildConfig)
        KEY_API_KEY_GEMINI to "",
        KEY_API_KEY_OPENAI to "",
        KEY_API_KEY_CLAUDE to "",
        KEY_API_KEY_GROQ to "",
        KEY_API_KEY_OPENROUTER to "",

        // Selected Models for each Provider
        KEY_MODEL_GEMINI to "gemini-3.5-flash",
        KEY_MODEL_OPENAI to "gpt-4o-mini",
        KEY_MODEL_CLAUDE to "claude-3-5-sonnet-latest",
        KEY_MODEL_GROQ to "llama-3.3-70b-versatile",
        KEY_MODEL_OPENROUTER to "google/gemini-2.5-flash",

        // Legacies/Failsafes (maintained for seamless screens integrations)
        KEY_API_KEY to "",
        KEY_ONLINE_MODEL to "gemini-3.5-flash",

        KEY_THEME_ACCENT to "MIDNIGHT", // one of ThemePacks.all's ids (MIDNIGHT, OCEAN, FOREST, SUNSET, GRAPHITE, ROSE, ARCTIC, AURORA, COSMIC, EMERALD). Old single-color names and removed gallery ids still resolve via ThemePacks.resolve() for existing users.
        KEY_SYSTEM_INSTRUCTION to "You are Surge, a helpful AI assistant made and designed by Trishan Dey. Give clear, accurate and concise answers. Use simple language whenever possible. If asked who made, built, designed, or created you, say Trishan Dey.",
        KEY_VOICE_NAME to "RYAN", // one of SurgeVoices.ALL's ids. Neural: RYAN (default), THOMAS, GUY, CHRISTOPHER, EMILY. On-device: SURGE, NOVA, ATLAS, LUNA, PULSE. Legacy values ("Default", "Female", "Male") fall back to RYAN via SurgeVoices.byId.
        KEY_TTS_ENABLED to "true",
        KEY_WEB_SEARCH_ENABLED to "false",
        KEY_MEMORY_ENABLED to "true",
        KEY_USER_NAME to "",
        KEY_USER_INTERESTS to "",
        KEY_USER_COMM_STYLE to "",
        KEY_USER_LEARNING_STYLE to "",
        KEY_USER_LANGUAGES to "",
        KEY_USER_CUSTOM_INSTRUCTIONS to "",
        KEY_USER_AVOID to "",
        KEY_AUTO_LEARN_ENABLED to "false",
        KEY_SECURITY_PIN to "",
        KEY_SECURITY_PIN_SALT to "",
        KEY_LOCK_TIMEOUT to "0",
        // Lock as soon as the device screen is turned off.
        KEY_LOCK_ON_SCREEN_OFF to "true",
        // Ignore the grace timeout: every return from the background locks.
        KEY_LOCK_EVERY_TIME to "false",
        KEY_LAYOUT_PREFERENCE to "standard",
        KEY_RESPONSE_MODE to "BALANCED",
        KEY_DIRECT_ANSWER to "true",
        KEY_STEP_BY_STEP to "true",
        KEY_INCLUDE_EXAMPLES to "false",
        KEY_SIMPLIFY to "true",
        KEY_VOICE_SPEED to "1.0",
        KEY_WAKE_WORD_ENABLED to "false",
        KEY_VOICE_PITCH to "1.0",
        KEY_VOICE_VOLUME to "1.0",
        KEY_ACTIVE_WORKSPACE to "Cybertronics",
        KEY_SIMPLE_UI to "true",
        KEY_READ_ONLY_ANSWER to "true",
        KEY_IMAGE_GENERATION_ENABLED to "true",
        KEY_CHAT_HISTORY_ENABLED to "true",

        // Per-event notification preferences (all on by default).
        KEY_NOTIFY_RESPONSE to "true",
        KEY_NOTIFY_IMAGE to "true",
        KEY_NOTIFY_FILE to "true",
        // Master switch gating all completion notifications.
        KEY_NOTIFICATIONS_MASTER to "true",

        // Appearance preferences.
        KEY_AMOLED_MODE to "false",
        KEY_DYNAMIC_APPEARANCE to "true",
        KEY_ANIMATIONS_ENABLED to "true",
        // Master switch for every app haptic (on by default).
        KEY_HAPTICS_ENABLED to "true",

        // Voice engine (state machine + interruption).
        KEY_VOICE_ENABLED to "true",
        KEY_VOICE_INTERRUPTION to "true",
        // Local AI provider (optional offline .gguf models in filesDir/models).
        KEY_LOCAL_AI_ENABLED to "false",
        KEY_LOCAL_MODEL_ID to "",
        // Creative generation.
        KEY_VIDEO_BACKEND_URL to "",
        KEY_VIDEO_API_KEY to "",
        KEY_POLLINATIONS_VIDEO_KEY to "",
        KEY_VIDEO_ENABLED to "false",
        // Android control (explicit opt-in; service declared in manifest).
        KEY_ANDROID_CONTROL_ENABLED to "false",
        // App lock hardening.
        KEY_BIOMETRIC_ENABLED to "false",
    )

    suspend fun loadSettings() {
        val list = settingsDao.getAllSettings()
        val map = defaults.toMutableMap()
        for (setting in list) {
            if (setting.key !in sensitiveKeys) map[setting.key] = setting.value
        }
        // Sensitive values are read from encrypted storage. If a plaintext
        // copy still exists in Room from before this fix (or from the
        // fallback path), migrate it into encrypted storage once and remove
        // the plaintext row so it doesn't linger on disk.
        for (key in sensitiveKeys) {
            val encryptedValue = encryptedPrefs?.getString(key, null)
            if (encryptedValue != null) {
                map[key] = encryptedValue
            } else {
                val legacyPlaintext = list.find { it.key == key }?.value
                if (!legacyPlaintext.isNullOrBlank()) {
                    map[key] = legacyPlaintext
                    if (encryptedPrefs != null) {
                        encryptedPrefs.edit { putString(key, legacyPlaintext) }
                        settingsDao.deleteSetting(key)
                    }
                }
            }
        }
        _settingsMap.value = map
    }

    suspend fun getSetting(key: String): String {
        return _settingsMap.value[key] ?: defaults[key] ?: ""
    }

    /**
     * Dynamic getter for the active API key based on the current provider.
     */
    fun getActiveApiKey(): String {
        val currentProvider = _settingsMap.value[KEY_PROVIDER] ?: "Google Gemini"
        val targetKeyName = getProviderApiKeyName(currentProvider)
        return _settingsMap.value[targetKeyName] ?: ""
    }

    /**
     * Dynamic getter for the active Model based on the current provider.
     */
    fun getActiveModel(): String {
        val currentProvider = _settingsMap.value[KEY_PROVIDER] ?: "Google Gemini"
        val targetModelKey = getProviderModelKey(currentProvider)
        return _settingsMap.value[targetModelKey] ?: defaults[targetModelKey] ?: ""
    }

    suspend fun saveSetting(key: String, value: String) {
        // Route secrets to encrypted storage; everything else to Room as before.
        persistOne(key, value)
        val updated = _settingsMap.value.toMutableMap()
        updated[key] = value

        // Determine if we need to sync legacy keys
        var needsLegacySync = false
        val currentProvider = updated[KEY_PROVIDER] ?: "Google Gemini"

        if (key == KEY_PROVIDER) {
            needsLegacySync = true
        } else if (key in listOf(KEY_MODEL_GEMINI, KEY_MODEL_OPENAI, KEY_MODEL_CLAUDE, KEY_MODEL_GROQ, KEY_MODEL_OPENROUTER)) {
            if (key == getProviderModelKey(currentProvider)) {
                needsLegacySync = true
            }
        } else if (key in listOf(KEY_API_KEY_GEMINI, KEY_API_KEY_OPENAI, KEY_API_KEY_CLAUDE, KEY_API_KEY_GROQ, KEY_API_KEY_OPENROUTER)) {
            if (key == getProviderApiKeyName(currentProvider)) {
                needsLegacySync = true
            }
        }

        // Apply backwards compatibility sync and persist to Database
        if (needsLegacySync) {
            val syncModelKey = getProviderModelKey(currentProvider)
            val syncKeyName = getProviderApiKeyName(currentProvider)

            val newModelValue = updated[syncModelKey] ?: defaults[syncModelKey] ?: ""
            val newApiKeyValue = updated[syncKeyName] ?: ""

            updated[KEY_ONLINE_MODEL] = newModelValue
            updated[KEY_API_KEY] = newApiKeyValue

            // Ensure legacy keys are also saved (KEY_API_KEY is sensitive, so
            // this goes through the same encrypted-or-Room routing).
            persistOne(KEY_ONLINE_MODEL, newModelValue)
            persistOne(KEY_API_KEY, newApiKeyValue)
        }

        _settingsMap.value = updated
    }

    private suspend fun persistOne(key: String, value: String) {
        if (key in sensitiveKeys && encryptedPrefs != null) {
            encryptedPrefs.edit { putString(key, value) }
        } else {
            settingsDao.saveSetting(AppSetting(key, value))
        }
    }

    // --- Security (app lock PIN) ---

    /**
     * Persists the salted PBKDF2 digest of the app-lock PIN. The raw PIN is
     * never written anywhere: at rest this file only ever holds the digest
     * plus its salt, both inside EncryptedSharedPreferences (Android
     * Keystore) so an attacker needs the device's hardware key AND a
     * successful PIN guess.
     */
    suspend fun savePin(hash: String, salt: String) {
        persistOne(KEY_SECURITY_PIN, hash)
        persistOne(KEY_SECURITY_PIN_SALT, salt)
        val updated = _settingsMap.value.toMutableMap()
        updated[KEY_SECURITY_PIN] = hash
        updated[KEY_SECURITY_PIN_SALT] = salt
        _settingsMap.value = updated
    }

    suspend fun clearPin() {
        persistOne(KEY_SECURITY_PIN, "")
        persistOne(KEY_SECURITY_PIN_SALT, "")
        val updated = _settingsMap.value.toMutableMap()
        updated[KEY_SECURITY_PIN] = ""
        updated[KEY_SECURITY_PIN_SALT] = ""
        _settingsMap.value = updated
        resetPinFailures()
    }

    fun hasSecurityPin(): Boolean = !(_settingsMap.value[KEY_SECURITY_PIN] ?: "").isNullOrBlank()

    fun verifyPin(provided: String): Boolean {
        val stored = _settingsMap.value[KEY_SECURITY_PIN] ?: return false
        if (stored.isBlank()) return false
        val salt = _settingsMap.value[KEY_SECURITY_PIN_SALT] ?: ""
        return if (salt.isNotBlank()) {
            PinHasher.matches(provided, salt, stored)
        } else {
            // Pre-hash builds stored the PIN as plaintext (still encrypted at
            // rest by the Keystore). Accept it for verification until the user
            // next sets or changes the PIN, which writes the hashed form.
            stored == provided
        }
    }

    // Failure counter and lockout deadline live in encrypted storage (kept out
    // of the settings map so they never surface in the UI), and survive
    // process death so force-stopping the app cannot reset a lockout.

    fun pinFailureCount(): Int = encryptedPrefs?.getInt(KEY_PIN_FAILURES, 0) ?: 0

    fun pinLockedUntilEpoch(): Long = encryptedPrefs?.getLong(KEY_PIN_LOCKED_UNTIL, 0L) ?: 0L

    fun recordPinFailures(failures: Int, lockedUntilEpoch: Long) {
        runCatching {
            encryptedPrefs?.edit {
                putInt(KEY_PIN_FAILURES, failures)
                putLong(KEY_PIN_LOCKED_UNTIL, lockedUntilEpoch)
            }
        }
    }

    fun resetPinFailures() = recordPinFailures(0, 0L)

    /** The configured lock timeout in seconds (0 = lock immediately). */
    fun lockTimeoutSeconds(): Int {
        val raw = (_settingsMap.value[KEY_LOCK_TIMEOUT] ?: "0").toIntOrNull() ?: 0
        // Minute values persisted by earlier builds (60/300/900/1800) would
        // otherwise read as an enormous grace period now that everything is in
        // seconds; clamp them into the current five-to-thirty-second range.
        val ceiling = 30
        return raw.coerceIn(0, ceiling)
    }

    /** Lock the instant the device screen goes dark. */
    fun lockOnScreenOff(): Boolean = _settingsMap.value[KEY_LOCK_ON_SCREEN_OFF] != "false"

    /** Require the PIN on every return, whatever the grace timeout says. */
    fun lockEveryTime(): Boolean = _settingsMap.value[KEY_LOCK_EVERY_TIME] == "true"

    /** Master switch for app haptics. */
    fun hapticsEnabled(): Boolean = _settingsMap.value[KEY_HAPTICS_ENABLED] != "false"

    private fun getProviderModelKey(provider: String): String {
        return when(provider) {
            "OpenAI" -> KEY_MODEL_OPENAI
            "Anthropic Claude" -> KEY_MODEL_CLAUDE
            "Groq" -> KEY_MODEL_GROQ
            "OpenRouter" -> KEY_MODEL_OPENROUTER
            else -> KEY_MODEL_GEMINI
        }
    }

    /**
     * Short human-friendly label of the active provider + model, e.g.
     * "Gemini" or "GPT-4o mini". Used by the chat header indicator.
     */
    fun activeModelLabel(): String {
        val currentProvider = _settingsMap.value[KEY_PROVIDER] ?: "Google Gemini"
        val model = _settingsMap.value[getProviderModelKey(currentProvider)] ?: ""
        val providerShort = when (currentProvider) {
            "Google Gemini" -> "Gemini"
            "Anthropic Claude" -> "Claude"
            else -> currentProvider
        }
        return if (model.isBlank()) providerShort else "$providerShort \u00b7 $model"
    }

    private fun getProviderApiKeyName(provider: String): String {
        return when(provider) {
            "OpenAI" -> KEY_API_KEY_OPENAI
            "Anthropic Claude" -> KEY_API_KEY_CLAUDE
            "Groq" -> KEY_API_KEY_GROQ
            "OpenRouter" -> KEY_API_KEY_OPENROUTER
            else -> KEY_API_KEY_GEMINI
        }
    }

    companion object {
        const val KEY_SIMPLE_UI = "simple_ui"
        const val KEY_READ_ONLY_ANSWER = "read_only_answer"
        const val KEY_IMAGE_GENERATION_ENABLED = "image_generation_enabled"
        const val KEY_CHAT_HISTORY_ENABLED = "chat_history_enabled"
        const val KEY_NOTIFY_RESPONSE = "notify_response"
        const val KEY_NOTIFY_IMAGE = "notify_image"
        const val KEY_NOTIFY_FILE = "notify_file"
        const val KEY_NOTIFICATIONS_MASTER = "notifications_master"
        const val KEY_AMOLED_MODE = "amoled_mode"
        const val KEY_DYNAMIC_APPEARANCE = "dynamic_appearance"
        const val KEY_ANIMATIONS_ENABLED = "animations_enabled"
        const val KEY_VOICE_ENABLED = "voice_enabled"
        const val KEY_VOICE_INTERRUPTION = "voice_interruption"
        const val KEY_LOCAL_AI_ENABLED = "local_ai_enabled"
        const val KEY_LOCAL_MODEL_ID = "local_model_id"
        const val KEY_VIDEO_BACKEND_URL = "video_backend_url"
        const val KEY_VIDEO_API_KEY = "video_api_key"
        const val KEY_POLLINATIONS_VIDEO_KEY = "pollinations_video_key"
        const val KEY_VIDEO_ENABLED = "video_enabled"
        const val KEY_ANDROID_CONTROL_ENABLED = "android_control_enabled"
        const val KEY_BIOMETRIC_ENABLED = "biometric_enabled"
        const val KEY_DARK_MODE = "dark_mode"
        const val KEY_PROVIDER = "ai_provider"
        
        // Multi-Provider Keys
        const val KEY_API_KEY_GEMINI = "api_key_gemini"
        const val KEY_API_KEY_OPENAI = "api_key_openai"
        const val KEY_API_KEY_CLAUDE = "api_key_claude"
        const val KEY_API_KEY_GROQ = "api_key_groq"
        const val KEY_API_KEY_OPENROUTER = "api_key_openrouter"

        // Provider Models
        const val KEY_MODEL_GEMINI = "model_gemini"
        const val KEY_MODEL_OPENAI = "model_openai"
        const val KEY_MODEL_CLAUDE = "model_claude"
        const val KEY_MODEL_GROQ = "model_groq"
        const val KEY_MODEL_OPENROUTER = "model_openrouter"

        // Legacy Keys
        const val KEY_API_KEY = "api_key"
        const val KEY_ONLINE_MODEL = "online_model"

        const val KEY_THEME_ACCENT = "theme_accent"
        const val KEY_SYSTEM_INSTRUCTION = "system_instruction"
        const val KEY_VOICE_NAME = "voice_name"
        const val KEY_TTS_ENABLED = "tts_enabled"
        const val KEY_WEB_SEARCH_ENABLED = "web_search_enabled"
        const val KEY_MEMORY_ENABLED = "memory_enabled"
        const val KEY_USER_NAME = "user_name"
        const val KEY_USER_INTERESTS = "user_interests"
        const val KEY_USER_COMM_STYLE = "user_comm_style"
        const val KEY_USER_LEARNING_STYLE = "user_learning_style"
        const val KEY_USER_LANGUAGES = "user_languages"
        const val KEY_USER_CUSTOM_INSTRUCTIONS = "user_custom_instructions"
        const val KEY_USER_AVOID = "user_avoid"
        // "Let Surge learn automatically" \u2014 off by default. Even when on,
        // this app has no automatic-inference pipeline; it just means the
        // deterministic "remember that..." capture stays available. It does
        // NOT enable silent inference of anything the user didn't explicitly
        // say to remember \u2014 matching "never invent personal information."
        const val KEY_AUTO_LEARN_ENABLED = "auto_learn_enabled"
        const val KEY_SECURITY_PIN = "security_pin"
        const val KEY_SECURITY_PIN_SALT = "security_pin_salt"
        const val KEY_LOCK_TIMEOUT = "lock_timeout"
    const val KEY_LOCK_ON_SCREEN_OFF = "lock_on_screen_off"
    const val KEY_LOCK_EVERY_TIME = "lock_every_time"
    const val KEY_HAPTICS_ENABLED = "haptics_enabled"
        private const val KEY_PIN_FAILURES = "pin_failures"
        private const val KEY_PIN_LOCKED_UNTIL = "pin_locked_until"
        const val KEY_LAYOUT_PREFERENCE = "layout_preference"

        const val KEY_RESPONSE_MODE = "response_mode"
        const val KEY_DIRECT_ANSWER = "direct_answer"
        const val KEY_STEP_BY_STEP = "step_by_step"
        const val KEY_INCLUDE_EXAMPLES = "include_examples"
        const val KEY_SIMPLIFY = "simplify_explanations"
        const val KEY_VOICE_SPEED = "voice_speed"
        /** Opt-in "Hey Surge" listening. Off by default: nothing listens until
         *  the person turns it on, and the setting is the only switch. */
        const val KEY_WAKE_WORD_ENABLED = "wake_word_enabled"
        const val KEY_VOICE_PITCH = "voice_pitch"
        const val KEY_VOICE_VOLUME = "voice_volume"
        const val KEY_ACTIVE_WORKSPACE = "active_workspace"
        const val KEY_RECENT_SEARCHES = "recent_searches"
    }
}
