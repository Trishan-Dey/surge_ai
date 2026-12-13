package com.example.account

import com.example.BuildConfig

/**
 * Non-secret Supabase connectivity configuration.
 *
 * Surge is local-first: the app is fully usable with no account. Real cloud
 * sync only activates when both of these NON-SECRET values are supplied via the
 * Secrets Gradle Plugin (`.env`):
 *
 *   SUPABASE_URL      — the Supabase project URL,   e.g. https://xyz.supabase.co
 *   SUPABASE_ANON_KEY — the publishable "anon" key (public by design)
 *
 * These are publishable, safe-to-ship values. A service-role/secret key, the
 * database password, or any admin credential must NEVER be placed here; the
 * server boundary + RLS alone hold the real authorization authority.
 *
 * If either value is missing it is reported via [missingKeys] and the app
 * degrades gracefully to the local development backend, staying fully
 * functional as local-first.
 */
object SupabaseConfig {

    val url: String = BuildConfig.SUPABASE_URL
    val anonKey: String = BuildConfig.SUPABASE_ANON_KEY

    /** True only when both publishable values are present and real. */
    val isConfigured: Boolean
        get() = missingKeysFor(url, anonKey).isEmpty()

    /**
     * The exact list of non-secret values still required for Supabase cloud
     * sync to activate. When non-empty the app stays local-first and this list
     * is what should be reported to the user/operator.
     */
    val missingKeys: List<String>
        get() = missingKeysFor(url, anonKey)

    /**
     * Pure classifier so the placeholder/missing detection is unit-testable
     * without touching BuildConfig: returns the keys whose values are blank,
     * known placeholders, or obvious template junk.
     */
    fun missingKeysFor(url: String, anonKey: String): List<String> = buildList {
        if (!looksReal(url, "MY_SUPABASE_PROJECT_URL")) add("SUPABASE_URL")
        if (!looksReal(anonKey, "MY_SUPABASE_ANON_PUBLISHABLE_KEY")) add("SUPABASE_ANON_KEY")
    }

    /** Treats empty, known placeholders, and obvious template junk as "missing". */
    private fun looksReal(value: String, placeholder: String): Boolean {
        if (value.isBlank()) return false
        if (value == placeholder) return false
        if (value.startsWith("MY_") || value.startsWith("YOUR_")) return false
        if (value.contains("YOUR_") || value.contains("SUPABASE_PROJECT_URL")) return false
        if (value.startsWith("SUPABASE")) return false
        return true
    }
}
