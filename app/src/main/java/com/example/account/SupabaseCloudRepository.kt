package com.example.account

import org.json.JSONArray
import org.json.JSONObject

/**
 * Production cloud repository backed by a hosted Supabase project through its
 * PostgREST API. Implements the same CloudRepository contract as the local dev
 * backend, mapping the generic CloudRecordData onto typed, per-user tables:
 *
 *   conversation -> chats            message      -> messages
 *   memory       -> memories         saved_response-> saved_responses
 *   library_file -> library_items
 *
 * Ownership + authorization are enforced server-side by Row Level Security
 * (see supabase/migrations): every query is scoped by `user_id = auth.uid()` and
 * every insert is guarded by `WITH CHECK (user_id = auth.uid())`. Even if this
 * client sends `user_id = <someone else>` it can neither read nor write another
 * account's rows — the server is the real boundary. Only the user's own JWT
 * (never a service-role/secret key) is used to authorize.
 *
 * Records use their stable `id` as the primary key and are upserted on it, so
 * repeated syncs can never create duplicate messages. [fetchChanges] is truly
 * incremental: it requests only rows whose `updated_at` is newer than the last
 * cursor instead of downloading the whole dataset each time.
 */
class SupabaseCloudRepository(
    private val client: SupabaseHttpClient
) : CloudRepository {

    override suspend fun fetchAll(userId: String): List<CloudRecordData> {
        val out = mutableListOf<CloudRecordData>()
        for ((table, kind) in TABLE_BY_KIND.entries) {
            val res = client.select(table, "user_id=eq.${quote(userId)}&select=*&order=updated_at.asc", accessToken())
            if (res.isSuccess) res.bodyArray?.let { arr -> out += parseRows(table, arr) }
        }
        return out
    }

    override suspend fun fetchChanges(userId: String, since: Long): List<CloudRecordData> {
        val out = mutableListOf<CloudRecordData>()
        for ((table, kind) in TABLE_BY_KIND.entries) {
            val sinceFilter = if (since > 0) "&updated_at=gt.$since" else ""
            val res = client.select(
                table,
                "user_id=eq.${quote(userId)}&select=*&order=updated_at.asc$sinceFilter",
                accessToken()
            )
            if (res.isSuccess) res.bodyArray?.let { arr -> out += parseRows(table, arr) }
        }
        return out
    }

    override suspend fun put(
        userId: String,
        records: List<CloudRecordData>
    ): List<CloudRecordData> {
        if (records.isEmpty()) return emptyList()
        val byTable = records.groupBy { tableFor(it.entityType) ?: return@groupBy null }
        val authoritative = mutableListOf<CloudRecordData>()
        for ((table, group) in byTable) {
            if (table == null) continue
            val rows = JSONArray()
            for (r in group) rows.put(toRow(table, userId, r))
            val res = client.upsert(table, "id", rows.toString(), accessToken())
            val returned = res.bodyArray
            // Highest-version authoritative row per remoteId wins (LWW).
            val byId = HashMap<String, CloudRecordData>()
            if (res.isSuccess && returned != null) {
                for (i in 0 until returned.length()) {
                    val row = returned.getJSONObject(i)
                    val data = fromRow(table, row) ?: continue
                    val prev = byId[data.remoteId]
                    if (prev == null || data.version > prev.version) byId[data.remoteId] = data
                }
            }
            for (r in group) {
                authoritative += byId[r.remoteId] ?: r
            }
        }
        return authoritative
    }

    override suspend fun pruneTombstones(userId: String, entityType: String, before: Long) {
        val table = tableFor(entityType) ?: return
        client.delete(table, "user_id=eq.${quote(userId)}&deleted=is.true&updated_at=lt.$before", accessToken())
    }

    override suspend fun wipeUser(userId: String) {
        val token = accessToken()
        for (table in TABLE_BY_KIND.keys) {
            client.delete(table, "user_id=eq.${quote(userId)}", token)
        }
    }

    // --- mapping helpers -----------------------------------------------------

    private fun toRow(table: String, userId: String, r: CloudRecordData): JSONObject {
        val payload = runCatching { JSONObject(r.payloadJson) }.getOrElse { JSONObject() }
        val row = JSONObject()
            .put("id", r.remoteId)
            .put("user_id", userId)
            .put("payload", payload)
            .put("version", r.version)
            .put("created_at", r.createdAt)
            .put("updated_at", r.updatedAt)
            .put("deleted", r.deleted)
        when (table) {
            "messages" -> {
                row.put("chat_id", payload.optString("conversationId").ifBlank { null })
                row.put("position", r.version)
            }
            else -> row.put("title", titleFromPayload(table, payload))
        }
        return row
    }

    private fun titleFromPayload(table: String, payload: JSONObject): String? = when (table) {
        "chats" -> payload.optString("title").ifBlank { null }
        "memories" -> payload.optString("content").take(120).ifBlank { null }
        "saved_responses" -> payload.optString("title").ifBlank { null }
        "library_items" -> payload.optString("fileName").ifBlank { null }
        else -> null
    }

    private fun parseRows(table: String, arr: org.json.JSONArray): List<CloudRecordData> {
        val out = mutableListOf<CloudRecordData>()
        for (i in 0 until arr.length()) {
            fromRow(table, arr.getJSONObject(i))?.let { out += it }
        }
        return out
    }

    private fun fromRow(table: String, row: JSONObject): CloudRecordData? {
        val remoteId = row.optString("id").ifBlank { return null }
        val kind = kindForTable(table) ?: return null
        val payloadObj = row.optJSONObject("payload")
        val payload = payloadObj?.toString() ?: row.optString("payload", "{}")
        return CloudRecordData(
            remoteId = remoteId,
            entityType = kind.wireName,
            payloadJson = payload,
            version = row.optLong("version"),
            createdAt = row.optLong("created_at"),
            updatedAt = row.optLong("updated_at"),
            deleted = row.optBoolean("deleted")
        )
    }

    private fun tableFor(wireName: String): String? = TABLE_BY_KIND.entries
        .firstOrNull { it.value.wireName == wireName }?.key

    private fun kindForTable(table: String): EntityKind? = TABLE_BY_KIND[table]

    private fun accessToken(): String = SupabaseSessionProvider.current?.accessToken
        ?: throw IllegalStateException("No authenticated Supabase session")

    private fun quote(value: String): String = value.replace("'", "''")

    companion object {
        private val TABLE_BY_KIND = linkedMapOf(
            "chats" to EntityKind.CONVERSATION,
            "messages" to EntityKind.MESSAGE,
            "memories" to EntityKind.MEMORY,
            "saved_responses" to EntityKind.SAVED_RESPONSE,
            "library_items" to EntityKind.LIBRARY_FILE
        )
    }
}

/** Lets the cloud repository (and migrations/docs) know the current user token. */
object SupabaseSessionProvider {
    var current: SupabaseSession? = null
}
