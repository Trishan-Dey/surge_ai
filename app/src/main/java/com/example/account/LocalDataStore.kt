package com.example.account

import com.example.data.AppDatabase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

/**
 * A local record together with its serialized payload, as handed to the merge
 * engine and the cloud repository.
 */
data class LocalRecord(
    val record: SyncableRecord,
    val payloadJson: String
)

/**
 * Reads the app's real entities into sync snapshots and applies merge outcomes
 * (downloads and deletions) back into the app database. This is the only place
 * that knows how an entity's local row maps to a cloud record, via the
 * data_ownership table (localKey <-> (userId, remoteId)).
 *
 * Synchronization scope: conversations, chat messages, memories, saved
 * responses, and library-file metadata. Binary file contents are intentionally
 * never uploaded; only their metadata rows are shared.
 */
class LocalDataStore(private val db: AppDatabase) {

    /** Pending DELETE tombstones that originated locally (survive restart). */
    suspend fun pendingLocalDeletes(): List<Pair<EntityKind, Long>> {
        val dao = db.syncOpDao()
        // DELETE ops are durable proof that a local object was deleted.
        return dao.getAll().mapNotNull { op ->
            val kind = EntityKind.fromWire(op.entityType) ?: return@mapNotNull null
            if (op.op == "DELETE" && op.localId != null) kind to op.localId else null
        }
    }

    private fun ownershipKey(kind: EntityKind, localId: Long) = "${kind.wireName}:$localId"

    suspend fun remoteIdFor(kind: EntityKind, localId: Long): String? =
        db.dataOwnershipDao().getByKey(ownershipKey(kind, localId))?.remoteId

    suspend fun localIdForRemote(kind: EntityKind, remoteId: String): Long? {
        val candidate = db.dataOwnershipDao().getAll()
        return candidate.firstOrNull { it.remoteId == remoteId }?.let {
            it.key.removePrefix("${kind.wireName}:")?.toLongOrNull()
        }
    }

    suspend fun writeOwnership(kind: EntityKind, localId: Long?, remoteId: String?, userId: String? = null) {
        if (localId == null || remoteId == null) return
        db.dataOwnershipDao().upsert(
            com.example.data.DataOwnership(
                key = ownershipKey(kind, localId),
                userId = userId,
                remoteId = remoteId
            )
        )
    }

    /**
     * Full local snapshot of every synchronized entity as [LocalRecord]s.
     */
    suspend fun localSnapshot(): List<LocalRecord> {
        val out = mutableListOf<LocalRecord>()

        val conversations = db.conversationDao().getAllActiveConversations().firstSafely()
        conversations.filter { !it.isTemporary }.forEach {
            out += toLocalRecord(EntityKind.CONVERSATION, it.id.toLong(), it.lastModifiedDate)
        }

        val messages = db.chatDao().getChatHistory().firstSafely()
        messages.forEach {
            out += toLocalRecord(EntityKind.MESSAGE, it.id.toLong(), it.timestamp)
        }

        val memories = db.memoryDao().getAllMemoriesFlow().firstSafely()
        memories.forEach {
            out += toLocalRecord(EntityKind.MEMORY, it.id.toLong(), it.timestamp)
        }

        val saved = db.savedResponseDao().getSavedResponsesForWorkspace("Cybertronics").firstSafely()
        saved.forEach {
            out += toLocalRecord(EntityKind.SAVED_RESPONSE, it.id.toLong(), it.timestamp)
        }

        val files = db.libraryFileDao().getAllFiles().firstSafely()
        files.forEach {
            out += toLocalRecord(EntityKind.LIBRARY_FILE, it.id.toLong(), it.timestamp)
        }

        // Fold in local tombstones (deletions made on this device).
        for ((kind, localId) in pendingLocalDeletes()) {
            val key = ownershipKey(kind, localId)
            if (out.none { it.record.localKey == key }) {
                out += LocalRecord(
                    record = SyncableRecord(
                        kind = kind,
                        remoteId = null,
                        localKey = key,
                        createdAt = 0L,
                        updatedAt = System.currentTimeMillis(),
                        deleted = true,
                        version = 0L
                    ),
                    payloadJson = "{}"
                )
            }
        }
        return out
    }

    private suspend fun <T> Flow<List<T>>.firstSafely(): List<T> =
        try { this.first() } catch (e: Exception) { emptyList() }

    private suspend fun toLocalRecord(
        kind: EntityKind,
        localId: Long,
        updatedAt: Long
    ): LocalRecord {
        val remoteId = remoteIdFor(kind, localId)
        val payload = payloadFor(kind, localId)
        return LocalRecord(
            record = SyncableRecord(
                kind = kind,
                remoteId = remoteId,
                localKey = ownershipKey(kind, localId),
                createdAt = 0L,
                updatedAt = updatedAt,
                deleted = false,
                version = updatedAt
            ),
            payloadJson = payload
        )
    }

    suspend fun payloadFor(kind: EntityKind, localId: Long): String = when (kind) {
        EntityKind.CONVERSATION ->
            EntityPayloads.encodeConversation(db.conversationDao().getConversationById(localId.toInt())!!)
        EntityKind.MESSAGE ->
            db.chatDao().getChatHistory().firstSafely()
                .firstOrNull { it.id.toLong() == localId }?.let { EntityPayloads.encodeMessage(it) }
                ?: "{}"
        EntityKind.MEMORY ->
            db.memoryDao().getMemoryById(localId.toInt())?.let { EntityPayloads.encodeMemory(it) } ?: "{}"
        EntityKind.SAVED_RESPONSE ->
            db.savedResponseDao().getSavedResponsesForWorkspace("Cybertronics").firstSafely()
                .firstOrNull { it.id.toLong() == localId }?.let { EntityPayloads.encodeSavedResponse(it) }
                ?: "{}"
        EntityKind.LIBRARY_FILE ->
            db.libraryFileDao().getAllFiles().firstSafely()
                .firstOrNull { it.id.toLong() == localId }?.let { EntityPayloads.encodeLibraryFile(it) }
                ?: "{}"
        EntityKind.PREFERENCE -> "{}"
    }

    /**
     * Bring a remote record into local storage. Returns true if a local change
     * was made (insert or update).
     */
    suspend fun applyDownload(kind: EntityKind, remote: CloudRecordData, userId: String): Boolean {
        when (kind) {
            EntityKind.CONVERSATION -> {
                val conv = EntityPayloads.decodeConversation(0, remote.payloadJson)
                val existingId = localIdForRemote(kind, remote.remoteId)
                val id = existingId ?: (db.conversationDao().insertConversation(conv).toInt())
                if (existingId != null) {
                    // update existing by re-insert with its id
                    db.conversationDao().insertConversation(conv.copy(id = existingId.toInt()))
                    return true
                }
                writeOwnership(kind, id.toLong(), remote.remoteId, userId)
                return true
            }
            EntityKind.MESSAGE -> {
                val msg = EntityPayloads.decodeMessage(0, remote.payloadJson)
                val existingId = localIdForRemote(kind, remote.remoteId)
                if (existingId != null) {
                    db.chatDao().insertMessage(msg.copy(id = existingId.toInt()))
                    return true
                }
                val id = db.chatDao().insertMessage(msg).toInt()
                writeOwnership(kind, id.toLong(), remote.remoteId, userId)
                return true
            }
            EntityKind.MEMORY -> {
                val mem = EntityPayloads.decodeMemory(0, remote.payloadJson)
                val existingId = localIdForRemote(kind, remote.remoteId)
                if (existingId != null) {
                    db.memoryDao().insertMemory(mem.copy(id = existingId.toInt()))
                    return true
                }
                val id = db.memoryDao().insertMemory(mem).toInt()
                writeOwnership(kind, id.toLong(), remote.remoteId, userId)
                return true
            }
            EntityKind.SAVED_RESPONSE -> {
                val r = EntityPayloads.decodeSavedResponse(0, remote.payloadJson)
                val existingId = localIdForRemote(kind, remote.remoteId)
                if (existingId != null) {
                    db.savedResponseDao().insertSavedResponse(r.copy(id = existingId.toInt()))
                    return true
                }
                val id = db.savedResponseDao().insertSavedResponse(r).toInt()
                writeOwnership(kind, id.toLong(), remote.remoteId, userId)
                return true
            }
            EntityKind.LIBRARY_FILE -> {
                val f = EntityPayloads.decodeLibraryFile(0, remote.payloadJson)
                val existingId = localIdForRemote(kind, remote.remoteId)
                if (existingId != null) {
                    // Library files have no update DAO; re-insert if metadata differs.
                    return false
                }
                val id = db.libraryFileDao().insertFile(f).toInt()
                writeOwnership(kind, id.toLong(), remote.remoteId, userId)
                return true
            }
            EntityKind.PREFERENCE -> return false
        }
        return false
    }

    /** Apply a local deletion (used when a tombstone wins). */
    suspend fun applyLocalDelete(kind: EntityKind, localId: Long) {
        when (kind) {
            EntityKind.CONVERSATION -> db.conversationDao().deleteConversation(localId.toInt())
            EntityKind.MESSAGE -> db.chatDao().deleteMessage(localId.toInt())
            EntityKind.MEMORY -> db.memoryDao().deleteMemory(localId.toInt())
            EntityKind.SAVED_RESPONSE -> db.savedResponseDao().deleteSavedResponse(localId.toInt())
            EntityKind.LIBRARY_FILE -> db.libraryFileDao().deleteFile(localId.toInt())
            EntityKind.PREFERENCE -> {}
        }
        // clear local ownership for this row
        db.dataOwnershipDao().deleteKey(ownershipKey(kind, localId))
    }
}
