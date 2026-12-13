package com.example.account

/**
 * The kind of user-owned entity the sync engine can synchronize.
 */
enum class EntityKind(val wireName: String) {
    CONVERSATION("conversation"),
    MESSAGE("message"),
    MEMORY("memory"),
    SAVED_RESPONSE("saved_response"),
    PREFERENCE("preference"),
    LIBRARY_FILE("library_file");

    companion object {
        fun fromWire(value: String): EntityKind? = entries.firstOrNull { it.wireName == value }
    }
}

/**
 * Coarse, non-technical sync state (the UI should always localize these into
 * friendly words like "Synced" / "Syncing" / "Offline"). Technical names are
 * kept here only for logging and tests.
 */
enum class SyncState {
    LOCAL_ONLY,
    SYNC_PENDING,
    SYNCING,
    SYNCED,
    SYNC_FAILED,
    REMOTE_ONLY,
    CONFLICT
}

/**
 * The operation an item needs propagated to the cloud.
 */
enum class SyncOpType(val wireName: String) {
    CREATE("CREATE"),
    UPDATE("UPDATE"),
    DELETE("DELETE")
}

/**
 * A user-facing, human-readable sync outcome (never raw DB/backend jargon).
 */
enum class SyncStatus {
    NO_ACCOUNT,      // signed out — nothing to sync
    SYNCED,          // everything in sync
    SYNCING,         // a sync job is in progress
    OFFLINE,         // not signed-in connected / no network
    PAUSED,          // sync intentionally paused (e.g. signing out)
    FAILED,          // last sync attempt failed; retry available
    UNAVAILABLE      // sync is not available (no signed-in account)
}

/**
 * A single typed record the merge engine reasons about. It abstracts over
 * "the same logical object seen from the local side and from the cloud side".
 */
data class SyncableRecord(
    val kind: EntityKind,
    val remoteId: String?,   // null when the record is local-only
    val localKey: String?,   // "kind:localId", null when remote-only
    val createdAt: Long,
    val updatedAt: Long,
    val deleted: Boolean,
    val version: Long
)

/**
 * What the merge engine decided should happen for one logical object.
 */
sealed class MergeDecision {
    /** Upload the local record (cloud has nothing / this is newer). */
    data class Upload(val record: SyncableRecord) : MergeDecision()

    /** Download / apply the remote record into local storage. */
    data class Download(val record: SyncableRecord) : MergeDecision()

    /** Both sides agree (identical enough) — nothing to do. */
    object Noop : MergeDecision()

    /** The object was deleted on the winning side — propagate the deletion. */
    data class PropagateDelete(
        val record: SyncableRecord,
        val deleteRemote: Boolean,
        val deleteLocal: Boolean
    ) : MergeDecision()

    /** A genuine content conflict that can't be auto-merged safely. */
    data class Conflict(val local: SyncableRecord, val remote: SyncableRecord) : MergeDecision()
}
