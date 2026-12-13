package com.example.account

/**
 * A single object as the cloud stores it (generic over entity type).
 */
data class CloudRecordData(
    val remoteId: String,
    val entityType: String,   // EntityKind.wireName
    val payloadJson: String,
    val version: Long,
    val createdAt: Long,
    val updatedAt: Long,
    val deleted: Boolean = false
)

/**
 * The remote side of synchronization. The SyncManager talks only to this
 * contract; swapping the implementation moves Surge from the on-device
 * development backend to a real hosted deployment without touching the sync
 * engine. A production URL is a config constant chosen when wiring this up.
 *
 * Every method is scoped by [userId] and the implementation MUST enforce
 * per-user authorization — no operation may read or write another account's
 * data.
 */
interface CloudRepository {

    /** Pull every record (live + tombstones) that belongs to [userId]. */
    suspend fun fetchAll(userId: String): List<CloudRecordData>

    /**
     * Pull only the records belonging to [userId] whose [CloudRecordData.updatedAt]
     * is newer than [since] (incremental). [since] <= 0 means "everything".
     * Defaults to [fetchAll] so simpler/development backends opt out of
     * incremental tracking; production backends implement the filtered call to
     * avoid downloading the whole dataset on every sync.
     */
    suspend fun fetchChanges(userId: String, since: Long): List<CloudRecordData> =
        if (since <= 0) fetchAll(userId)
        else fetchAll(userId).filter { it.updatedAt > since }

    /**
     * Push a batch of proposed records for [userId]. The backend keeps the
     * higher-version copy (it never blindly overwrites newer remote data) and
     * returns the resulting authoritative records (with server-assigned
     * versions/ids filled in).
     */
    suspend fun put(userId: String, records: List<CloudRecordData>): List<CloudRecordData>

    /** Remove deleted tombstones older than [before] for a kind (housekeeping). */
    suspend fun pruneTombstones(userId: String, entityType: String, before: Long)

    /** Permanently wipe a user's cloud data (used by account deletion). */
    suspend fun wipeUser(userId: String)
}
