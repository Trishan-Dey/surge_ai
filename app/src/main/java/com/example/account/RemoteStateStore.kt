package com.example.account

import com.example.data.RemoteRecord
import com.example.data.RemoteRecordDao

/**
 * Persistent local mirror of the account's known remote state. The SyncManager
 * pulls only rows changed since the last cursor (incremental) and merges them
 * into this store, then feeds the full mirror to the merge engine. This keeps
 * last-write-wins/tombstone decisions correct without re-downloading the whole
 * dataset on every sync.
 *
 * Strictly per-user: every read/write is scoped to [userId].
 */
class RemoteStateStore(private val dao: RemoteRecordDao) {

    /** Overwrite/merge fetched remote rows into the user's mirror (upsert). */
    suspend fun ingest(userId: String, records: List<CloudRecordData>) {
        if (records.isEmpty()) return
        dao.upsertAll(records.map { it.toRemoteRecord(userId) })
    }

    /** The full known-remote view for [userId] (live rows + tombstones). */
    suspend fun snapshot(userId: String): List<CloudRecordData> =
        dao.getAllForUser(userId).map { it.toData() }

    suspend fun count(userId: String): Long = dao.countForUser(userId)

    suspend fun clear(userId: String) { dao.deleteAllForUser(userId) }

    suspend fun pruneTombstones(userId: String, entityType: String, since: Long) {
        dao.pruneTombstones(userId, entityType, since)
    }

    private fun CloudRecordData.toRemoteRecord(userId: String) = RemoteRecord(
        userId = userId,
        remoteId = remoteId,
        entityType = entityType,
        payloadJson = payloadJson,
        version = version,
        createdAt = createdAt,
        updatedAt = updatedAt,
        deleted = deleted
    )

    private fun RemoteRecord.toData() = CloudRecordData(
        remoteId = remoteId,
        entityType = entityType,
        payloadJson = payloadJson,
        version = version,
        createdAt = createdAt,
        updatedAt = updatedAt,
        deleted = deleted
    )
}
