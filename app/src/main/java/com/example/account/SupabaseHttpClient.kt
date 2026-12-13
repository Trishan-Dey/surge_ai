package com.example.account

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Thin, provider-specific HTTP layer talking to a real Supabase project through
 * its documented REST surfaces:
 *
 *   - /auth/v1  — GoTrue (Supabase Auth): register, log in, refresh, sign out.
 *   - /rest/v1  — PostgREST (user data) and RPCs; per-user authorization is
 *                 enforced server-side by Row Level Security using the
 *                 signed-in user's JWT (auth.uid()). These calls never
 *                 carry a service-role/secret key — only the publishable
 *                 anon key is sent as the apikey header, and the user's
 *                 access token as "Authorization: Bearer".
 *
 * This class is intentionally backend-specific and holds no credentials beyond
 * the publishable anon key. It returns raw HTTP status + body so callers can map
 * results to domain types; it never logs tokens, passwords, or keys.
 */
class SupabaseHttpClient(
    val baseUrl: String,
    val anonKey: String
) {
    private val jsonType = "application/json; charset=utf-8".toMediaType()
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    /**
     * Installed by the auth provider: called when an authorized request comes
     * back `401` so the access token can be rotated and the request retried.
     * Implementations must return a fresh session (or null when refresh failed).
     */
    fun interface TokenRefresher {
        suspend fun refresh(): SupabaseSession?
    }

    var tokenRefresher: TokenRefresher? = null

    /** A raw HTTP outcome — status code plus raw body (callers parse as needed). */
    class Result(val status: Int, val rawBody: String) {
        val isSuccess: Boolean get() = status in 200..299
        val bodyObject: JSONObject?
            get() = try { if (rawBody.isBlank()) null else JSONObject(rawBody) } catch (e: Exception) { null }
        val bodyArray: org.json.JSONArray?
            get() = try { if (rawBody.isBlank()) null else org.json.JSONArray(rawBody) } catch (e: Exception) { null }
    }

    // --- Auth (GoTrue) -------------------------------------------------------

    suspend fun signUp(email: String, password: String, displayName: String?): Result =
        post(
            path = "/auth/v1/signup",
            body = JSONObject()
                .put("email", email)
                .put("password", password)
                .put("data", JSONObject().apply { put("display_name", displayName ?: JSONObject.NULL) })
        )

    suspend fun signInPassword(email: String, password: String): Result =
        post(
            path = "/auth/v1/token?grant_type=password",
            body = JSONObject().put("email", email).put("password", password)
        )

    suspend fun signInRefresh(refreshToken: String): Result =
        post(
            path = "/auth/v1/token?grant_type=refresh_token",
            body = JSONObject().put("refresh_token", refreshToken)
        )

    suspend fun currentUser(accessToken: String): Result =
        get(path = "/auth/v1/user", accessToken = accessToken)

    suspend fun signOut(accessToken: String): Result =
        post(path = "/auth/v1/logout", body = JSONObject(), accessToken = accessToken)

    // --- PostgREST (user data) -----------------------------------------------

    /** Filter expression is a raw PostgREST query string (e.g. `updated_at=gt.1`). */
    suspend fun select(table: String, query: String, accessToken: String): Result =
        get(path = "/rest/v1/$table?$query", accessToken = accessToken)

    /**
     * Upsert a JSON array of rows keyed on [primaryKey]; records that already
     * exist are merged (never duplicate). Returns the authoritative rows.
     */
    suspend fun upsert(table: String, primaryKey: String, rowsJson: String, accessToken: String): Result {
        val url = "$baseUrl/rest/v1/$table?on_conflict=$primaryKey"
        val request = Request.Builder()
            .url(url)
            .addHeader("apikey", anonKey)
            .addHeader("Authorization", "Bearer $accessToken")
            .addHeader("Content-Type", "application/json")
            .addHeader("Prefer", "resolution=merge-duplicates,return=representation")
            .post(rowsJson.toRequestBody(jsonType))
            .build()
        return execute(request)
    }

    suspend fun delete(table: String, filterQuery: String, accessToken: String): Result =
        withContext(Dispatchers.IO) {
            val request = Request.Builder()
                .url("$baseUrl/rest/v1/$table?$filterQuery")
                .addHeader("apikey", anonKey)
                .addHeader("Authorization", "Bearer $accessToken")
                .delete()
                .build()
            execute(request)
        }

    suspend fun rpc(name: String, body: JSONObject, accessToken: String): Result =
        post(path = "/rest/v1/rpc/$name", body = body, accessToken = accessToken, rpc = true)

    // --- Low-level helpers ---------------------------------------------------

    private suspend fun get(
        path: String,
        accessToken: String? = null
    ): Result = withContext(Dispatchers.IO) {
        val b = Request.Builder().url("$baseUrl$path").addHeader("apikey", anonKey)
        if (accessToken != null) b.addHeader("Authorization", "Bearer $accessToken")
        b.get()
        execute(b.build())
    }

    private suspend fun post(
        path: String,
        body: JSONObject,
        accessToken: String? = null,
        rpc: Boolean = false
    ): Result = withContext(Dispatchers.IO) {
        val b = Request.Builder()
            .url("$baseUrl$path")
            .addHeader("apikey", anonKey)
            .addHeader("Content-Type", "application/json")
        if (accessToken != null) b.addHeader("Authorization", "Bearer $accessToken")
        b.post(body.toString().toRequestBody(jsonType))
        execute(b.build())
    }

    private suspend fun execute(request: Request): Result = withContext(Dispatchers.IO) {
        var current = request
        var result: Result? = null
        var rounds = 0
        // One automatic retry: an expired access token returns 401; rotate it
        // via the refresh token once and retry the exact same request. Auth
        // endpoints never have an Authorization header so they can never loop.
        while (result == null && rounds < 2) {
            rounds++
            try {
                client.newCall(current).execute().use { resp ->
                    if (rounds == 1 && resp.code == 401 && current.header("Authorization") != null) {
                        val refreshed = tokenRefresher?.refresh()
                        if (refreshed != null) {
                            current = current.newBuilder()
                                .header("Authorization", "Bearer ${refreshed.accessToken}")
                                .build()
                            return@use // loop again with the rotated token
                        }
                    }
                    result = toResult(resp)
                }
            } catch (e: Exception) {
                // Network / timeout / DNS — the caller maps this to a friendly error.
                result = Result(-1, "")
            }
        }
        result ?: Result(-1, "")
    }

    private fun toResult(resp: Response): Result =
        Result(resp.code, resp.body?.string() ?: "")
}

/** Parsed Supabase Auth session, containing no passwords — only tokens and profile. */
data class SupabaseSession(
    val accessToken: String,
    val refreshToken: String,
    val expiresAt: Long,
    val uid: String,
    val email: String,
    val displayName: String?
) {
    companion object {
        /** Parses a GoTrue token response, tolerating absent optional fields. */
        fun parse(raw: String): SupabaseSession? {
            val obj = try { JSONObject(raw) } catch (e: Exception) { return null }
            val access = obj.optString("access_token")
            if (access.isBlank()) return null
            val user = obj.optJSONObject("user")
            val uid = user?.optString("id") ?: return null
            val email = user?.optString("email") ?: ""
            val display = user?.optJSONObject("user_metadata")?.optString("display_name")?.ifBlank { null }
            val expiresIn = obj.optLong("expires_in")
            val expiresAt = if (obj.has("expires_at")) obj.optLong("expires_at")
            else if (expiresIn > 0) System.currentTimeMillis() / 1000 + expiresIn else 0L
            return SupabaseSession(
                accessToken = access,
                refreshToken = obj.optString("refresh_token"),
                expiresAt = expiresAt,
                uid = uid,
                email = email,
                displayName = display
            )
        }
    }
}
