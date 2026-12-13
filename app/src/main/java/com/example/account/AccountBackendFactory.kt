package com.example.account

import android.util.Log
import com.example.data.AppDatabase

/**
 * Single source of truth for which concrete account/cloud backend the app uses.
 * Both the foreground stack (SurgeViewModel) and the background sync worker
 * build their backends through this factory so they always agree:
 *
 *  - When the publishable Supabase URL + anon key are configured (see .env /
 *    SupabaseConfig), the real hosted backend is built.
 *  - Otherwise the on-device development backend is used so the app stays fully
 *    local-first with no account and no credentials.
 *
 * Only publishable (non-secret) values are ever read; a service-role/secret
 * key is never accepted.
 */
object AccountBackendFactory {

    fun create(tokenStore: SessionTokenStore, db: AppDatabase): Pair<AuthProvider, CloudRepository> {
        val missing = SupabaseConfig.missingKeys
        if (missing.isEmpty()) {
            val http = SupabaseHttpClient(SupabaseConfig.url, SupabaseConfig.anonKey)
            return SupabaseAuthProvider(http, tokenStore) to SupabaseCloudRepository(http)
        }
        Log.w(
            "SurgeAccount",
            "Supabase cloud sync not configured. Missing: ${missing.joinToString()}. " +
                "Falling back to the local development backend (local-first)."
        )
        return LocalAuthBackend(db.authAccountDao(), db.accountSessionDao(), tokenStore) to
            LocalCloudBackend(db.cloudRecordDao())
    }

    /** Whether the real hosted cloud is active (vs. the local dev backend). */
    val isUsingSupabase: Boolean get() = SupabaseConfig.isConfigured
}