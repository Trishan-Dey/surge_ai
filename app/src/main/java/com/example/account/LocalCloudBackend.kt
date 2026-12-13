package com.example.account

import com.example.data.CloudRecord
import com.example.data.CloudRecordDao

/**
 * The development cloud backend, stored locally so the full
 * upload/download/merge pipeline runs genuinely end-to-end on-device and is
 * testable. It is clearly labeled a dev backend: a production deployment points
 * the same CloudRepository contract at a real remote server (the production
 * URL is a config constant chosen in wiring, never a live remote here).
 *
 * It enforces per-user authorization at the "server" layer: every read/write is
 * scoped to [userId] and records are keyed by that userId, so no operation can
 * touch another account's data. It also enforces version monotonicity so the
 * client can never blindly overwrite newer remote data.
 */
class LocalCloudBackend(private val dao: CloudRecordDao) : CloudRepository {

    override suspend fun fetchAll(userId: String): List<CloudRecordData> =
        dao.getAllForUser(userId).map { it.toData() }

    private fun CloudRecord.toData() = CloudRecordData(
        remoteId = remoteId,
        entityType = entityType,
        payloadJson = payloadJson,
        version = version,
        createdAt = createdAt,
        updatedAt = updatedAt,
        deleted = kind == "tombstone"
    )

    override suspend fun put(userId: String, records: List<CloudRecordData>): List<CloudRecordData> {
        val authoritative = mutableListOf<CloudRecordData>()
        for (proposed in records) {
            val key = "$userId:${proposed.entityType}:${proposed.remoteId}"
            val existing = dao.getAllForUser(userId)
                .firstOrNull { it.remoteId == proposed.remoteId && it.entityType == proposed.entityType }

            val merged = when {
                existing == null -> proposed
                proposed.version > existing.version -> proposed
                else -> existing.toData() // keep newer server side; client re-merges
            }

            val kind = if (merged.deleted) "tombstone" else merged.entityType
            dao.upsert(
                CloudRecord(
                    key = key,
                    userId = userId,
                    entityType = merged.entityType,
                    remoteId = merged.remoteId,
                    kind = kind,
                    payloadJson = merged.payloadJson,
                    version = merged.version,
                    createdAt = merged.createdAt,
                    updatedAt = merged.updatedAt,
                    deletedAt = if (merged.deleted) merged.updatedAt else null
                )
            )
            authoritative += merged
        }
        return authoritative
    }

    override suspend fun pruneTombstones(userId: String, entityType: String, before: Long) {
        dao.pruneTombstones(userId, entityType, before)
    }

    override suspend fun wipeUser(userId: String) {
        dao.deleteAllForUser(userId)
    }
}
