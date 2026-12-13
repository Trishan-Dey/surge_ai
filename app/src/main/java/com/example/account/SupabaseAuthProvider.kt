package com.example.account

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject

/**
 * Real-auth backend backed by a hosted Supabase project (GoTrue) behind the
 * same [AuthProvider] contract as the local development backend. The app code
 * never changes when switching between them — only this wiring.
 *
 * Authorization is enforced on the server by Supabase Auth + Row Level Security
 * using the signed-in user's JWT; this provider never holds or forwards a
 * service-role/secret key. The access/refresh tokens live only in the encrypted
 * [SessionTokenStore] and are never logged.
 *
 * Local data is never touched by sign-out or sign-in; sync simply stops or
 * starts.
 */
class SupabaseAuthProvider(
    private val client: SupabaseHttpClient,
    private val store: SessionTokenStore
) : AuthProvider {

    private val _session = MutableStateFlow<SurgeAccount?>(null)
    override val session: StateFlow<SurgeAccount?> = _session

    init {
        // Automatic one-shot token rotation: any data request that comes back
        // 401 (expired access token) is retried once with a freshly refreshed
        // session, so long-running sync never silently breaks after ~1h.
        client.tokenRefresher = SupabaseHttpClient.TokenRefresher { refreshSession() }
    }

    override suspend fun createAccount(
        email: String,
        password: String,
        displayName: String?
    ): AuthResult {
        val cleaned = email.trim()
        val validation = AuthValidator.validateCreate(cleaned, password, password)
        if (validation != null) return AuthResult.Failure(validation)

        val signup = client.signUp(cleaned, password, displayName?.trim()?.ifBlank { null })
        when {
            signup.status == -1 -> return AuthResult.Failure(AuthError.Network)
            signup.status == 429 -> return AuthResult.Failure(AuthError.Server)
            mapSignupFailure(signup) != null -> return AuthResult.Failure(mapSignupFailure(signup)!!)
            signup.status in 200..299 -> {
                // GoTrue may return a session immediately, or (if email confirmation
                // is required) no token — in that case sign in to obtain one.
                val session = SupabaseSession.parse(signup.rawBody)
                    ?: return signIn(cleaned, password)
                return completeAuth(session)
            }
            else -> return AuthResult.Failure(AuthError.Server)
        }
    }

    override suspend fun signIn(email: String, password: String): AuthResult {
        val cleaned = email.trim()
        val validation = AuthValidator.validateSignIn(cleaned, password)
        if (validation != null) return AuthResult.Failure(validation)

        val res = client.signInPassword(cleaned, password)
        when {
            res.status == -1 -> return AuthResult.Failure(AuthError.Network)
            res.status == 429 -> return AuthResult.Failure(AuthError.Server)
            res.status in 200..299 -> {
                val session = SupabaseSession.parse(res.rawBody)
                    ?: return AuthResult.Failure(AuthError.Server)
                return completeAuth(session)
            }
            mapSignInFailure(res) != null -> return AuthResult.Failure(mapSignInFailure(res)!!)
            else -> return AuthResult.Failure(AuthError.Server)
        }
    }

    override suspend fun restoreSession(): SurgeAccount? {
        val stored = store.loadRemoteSession() ?: return null
        val obj = try { JSONObject(stored) } catch (e: Exception) { return null }
        val uid = obj.optString("uid")
        val email = obj.optString("email")
        if (uid.isBlank() || email.isBlank()) return null

        var access = obj.optString("access_token")
        var refresh = obj.optString("refresh_token")

        // Best-effort cached account, used if the device is offline at startup so
        // a transient network blip never destroys the stored session.
        val cached = SurgeAccount(
            userId = uid,
            email = email,
            displayName = obj.optString("display_name").ifBlank { null },
            avatarUri = obj.optString("avatar_url").ifBlank { null },
            signedInAt = System.currentTimeMillis()
        )

        val userRes = client.currentUser(access)
        if (userRes.status == -1) {
            // offline — keep the cached session (and its tokens) so a transient
            // network blip never destroys the stored identity or blocks sync
            _session.value = cached
            setProviderSession(access, refresh, cached)
            return cached
        }
        if (!userRes.isSuccess) {
            // Session is expired/invalid — try to refresh once.
            if (refresh.isBlank()) { store.clearRemoteSession(); return null }
            val refreshed = client.signInRefresh(refresh)
            if (refreshed.status == -1) {
                _session.value = cached
                setProviderSession(access, refresh, cached)
                return cached
            } // offline — keep cached
            if (!refreshed.isSuccess) { store.clearRemoteSession(); return null }
            val newSession = SupabaseSession.parse(refreshed.rawBody)
                ?: run { store.clearRemoteSession(); return null }
            access = newSession.accessToken
            refresh = newSession.refreshToken
            if (newSession.uid != uid) { store.clearRemoteSession(); return null }
        }

        val profile = loadProfile(uid, access)
        val displayName = profile.first ?: cached.displayName
        val avatarUri = profile.second ?: cached.avatarUri
        val account = SurgeAccount(
            userId = uid,
            email = email,
            displayName = displayName,
            avatarUri = avatarUri,
            signedInAt = System.currentTimeMillis()
        )
        persistSession(access, refresh, account)
        return account
    }

    override suspend fun signOut() {
        val accessToken = store.loadRemoteSession()?.let { runCatching { JSONObject(it).optString("access_token") }.getOrNull() }
        if (!accessToken.isNullOrBlank()) runCatching { client.signOut(accessToken) }
        store.clearRemoteSession()
        SupabaseSessionProvider.current = null
        _session.value = null
    }

    override suspend fun deleteAccount(): AuthResult {
        val current = _session.value ?: return AuthResult.Failure(AuthError.SessionExpired)
        val accessToken = store.loadRemoteSession()?.let { runCatching { JSONObject(it).optString("access_token") }.getOrNull() }
            ?: return AuthResult.Failure(AuthError.SessionExpired)

        val res = client.rpc("delete_user_account", JSONObject(), accessToken)
        if (!res.isSuccess) {
            return when (res.status) {
                -1 -> AuthResult.Failure(AuthError.Network)
                401, 403 -> AuthResult.Failure(AuthError.SessionExpired)
                else -> AuthResult.Failure(AuthError.Server)
            }
        }
        store.clearRemoteSession()
        SupabaseSessionProvider.current = null
        _session.value = null
        return AuthResult.Success(SurgeAccount(current.userId, current.email, null, null, 0L))
    }

    override suspend fun updateProfile(displayName: String?, avatarUri: String?): AuthResult {
        val current = _session.value ?: return AuthResult.Failure(AuthError.SessionExpired)
        val accessToken = store.loadRemoteSession()?.let { runCatching { JSONObject(it).optString("access_token") }.getOrNull() }
            ?: return AuthResult.Failure(AuthError.SessionExpired)

        val display = displayName?.trim()?.ifBlank { null }
        val payload = JSONObject()
            .put("id", current.userId)
            .put("display_name", display ?: JSONObject.NULL)
            .put("avatar_url", avatarUri ?: JSONObject.NULL)
        val upsert = client.upsert("profiles", "id", "[$payload]", accessToken)
        if (upsert.status == -1) return AuthResult.Failure(AuthError.Network)
        if (upsert.status in 200..299) {
            val updated = current.copy(displayName = display, avatarUri = avatarUri)
            _session.value = updated
            store.loadRemoteSession()?.let { json ->
                runCatching {
                    val obj = JSONObject(json)
                        .put("display_name", display ?: JSONObject.NULL)
                        .put("avatar_url", avatarUri ?: JSONObject.NULL)
                    store.saveRemoteSession(obj.toString())
                }
            }
            return AuthResult.Success(updated)
        }
        return AuthResult.Failure(AuthError.Server)
    }

    // --- internal ------------------------------------------------------------

    private suspend fun completeAuth(session: SupabaseSession): AuthResult {
        val profile = loadProfile(session.uid, session.accessToken)
        val account = SurgeAccount(
            userId = session.uid,
            email = session.email,
            displayName = profile.first ?: session.displayName,
            avatarUri = profile.second,
            signedInAt = System.currentTimeMillis()
        )
        persistSession(session.accessToken, session.refreshToken, account)
        return AuthResult.Success(account)
    }

    private fun persistSession(access: String, refresh: String, account: SurgeAccount) {
        val json = JSONObject()
            .put("access_token", access)
            .put("refresh_token", refresh)
            .put("uid", account.userId)
            .put("email", account.email)
            .put("display_name", account.displayName ?: JSONObject.NULL)
            .put("avatar_url", account.avatarUri ?: JSONObject.NULL)
        store.saveRemoteSession(json.toString())
        SupabaseSessionProvider.current = SupabaseSession(
            accessToken = access,
            refreshToken = refresh,
            expiresAt = 0L,
            uid = account.userId,
            email = account.email,
            displayName = account.displayName
        )
        _session.value = account
    }

    /** Fetches the user's own profile row; returns (displayName, avatarUrl). */
    private suspend fun loadProfile(uid: String, accessToken: String): Pair<String?, String?> {
        val query = "id=eq.${quote(uid)}&select=display_name,avatar_url&limit=1"
        val res = client.select("profiles", query, accessToken)
        val arr = res.bodyArray ?: return null to null
        if (res.isSuccess && arr.length() > 0) {
            val row = arr.getJSONObject(0)
            return row.optString("display_name").ifBlank { null } to
                row.optString("avatar_url").ifBlank { null }
        }
        return null to null
    }

    private fun mapSignupFailure(res: SupabaseHttpClient.Result): AuthError? {
        val msg = res.bodyObject?.optString("message")?.lowercase()
            ?: res.bodyObject?.optString("error_description")?.lowercase()
            ?: return null
        return when {
            msg.contains("already registered") || msg.contains("already been registered") ->
                AuthError.AccountExists
            msg.contains("password") -> AuthError.WeakPassword
            msg.contains("email") -> AuthError.InvalidEmail
            else -> AuthError.Server
        }
    }

    private fun mapSignInFailure(res: SupabaseHttpClient.Result): AuthError? {
        val body = res.bodyObject ?: return null
        val error = body.optString("error").lowercase()
        val desc = body.optString("error_description").lowercase()
        val msg = "$error $desc"
        return when {
            msg.contains("user not found") || msg.contains("no user found") -> AuthError.NoAccount
            msg.contains("invalid_credentials") || msg.contains("invalid_grant") ||
                msg.contains("wrong password") || msg.contains("incorrect password") ->
                AuthError.InvalidCredentials
            msg.contains("too many") -> AuthError.Server
            else -> AuthError.Server
        }
    }

    /**
     * Rotates an expired access token via the refresh grant. Only called from
     * the client's 401-interceptor. Keeps the same identity and reuses the
     * cached profile so the UI and the mirror agree on who is signed in.
     */
    private suspend fun refreshSession(): SupabaseSession? {
        val stored = store.loadRemoteSession() ?: return null
        val obj = runCatching { JSONObject(stored) }.getOrNull() ?: return null
        val refresh = obj.optString("refresh_token")
        if (refresh.isBlank()) return null
        val res = client.signInRefresh(refresh)
        if (!res.isSuccess) return null
        val session = SupabaseSession.parse(res.rawBody) ?: return null
        val uid = obj.optString("uid")
        if (session.uid != uid) return null

        val account = SurgeAccount(
            userId = uid,
            email = session.email.ifBlank { obj.optString("email") },
            displayName = obj.optString("display_name").ifBlank { null },
            avatarUri = obj.optString("avatar_url").ifBlank { null },
            signedInAt = System.currentTimeMillis()
        )
        persistSession(session.accessToken, session.refreshToken, account)
        return session
    }

    private fun setProviderSession(access: String, refresh: String, account: SurgeAccount) {
        SupabaseSessionProvider.current = SupabaseSession(
            accessToken = access,
            refreshToken = refresh,
            expiresAt = 0L,
            uid = account.userId,
            email = account.email,
            displayName = account.displayName
        )
    }

    private fun quote(value: String): String = value.replace("'", "''")
}
