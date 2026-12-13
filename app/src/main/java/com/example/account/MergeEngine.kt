package com.example.account

import java.util.UUID

/**
 * Reference-free, deterministic synchronization/merge engine.
 *
 * It is a pure function of (local records + remote records) and never touches
 * the database or the network, which makes it directly unit-testable. The
 * SyncManager feeds it local + cloud snapshots and executes the resulting plan.
 *
 * Rules (all deterministic):
 *  - A record present on one side only is uploaded (local-only) or downloaded
 *    (remote-only) — unless the single side is a tombstone, which means the
 *    object was deleted and the live side must be deleted too.
 *  - A deletion marker (tombstone) always beats a live copy, so a deleted
 *    object can never be resurrected by an older cloud/local copy.
 *  - When both sides are live and neither has a higher version/timestamp,
 *    keep BOTH sides' information: they are treated as separate objects so no
 *    data is silently dropped (no merge creates a duplicate of a known object).
 *  - When both sides represent the same known object and one has a strictly
 *    higher version, the newer side wins (last-write-wins with version bias,
 *    not a bare device-clock comparison).
 */
object MergeEngine {

    /** Stable logical key used to match the same object across sides. */
    private fun localKey(kind: EntityKind, localId: Long) = "${kind.wireName}:$localId"
    private fun remoteKey(kind: EntityKind, remoteId: String) = "${kind.wireName}:$remoteId"

    fun localKey(kind: EntityKind, localId: Long?) = localId?.let { localKey(kind, it) }

    /**
     * Resolve [local] (this device) against [remote] (the account's cloud).
     * Returns a stable sequence of [MergeDecision]s (no side effects).
     */
    fun resolve(local: List<SyncableRecord>, remote: List<SyncableRecord>): List<MergeDecision> {
        val decisions = mutableListOf<MergeDecision>()

        // Index remote by localKey (how a cloud record pins back to a local row)
        // and by remoteKey (so we can match live/tombstone pairs).
        val remoteByLocal = remote.filter { it.localKey != null }.associateBy { it.localKey!! }
        val remoteByRemote = remote.associateBy { it.remoteId!! }
        val remoteTombstonesByRemote = remote.filter { it.deleted }.associateBy { it.remoteId!! }

        // Normalize local: collapse duplicates by localKey (newest version wins).
        val localByLocal = local
            .groupBy { it.localKey }
            .mapValues { (_, list) -> list.maxByOrNull { it.updatedAt }!! }
            .values
            .associateBy { it.localKey!! }

        val seenRemote = mutableSetOf<String>()

        // 1. Walk every local record and reconcile against the cloud.
        for (record in localByLocal.values) {
            val remoteMatch = record.remoteId?.let { remoteByRemote[it] }

            if (record.deleted) {
                // Local tombstone: ensure the cloud copy is deleted too.
                if (remoteMatch != null && !remoteMatch.deleted) {
                    decisions += MergeDecision.PropagateDelete(
                        record = remoteMatch,
                        deleteRemote = true,
                        deleteLocal = false
                    )
                }
                // A remote live copy of a locally-deleted object with no remoteId
                // link: also delete it (matched by localKey channel contributed
                // in step 3).
                remoteMatch?.remoteId?.let { seenRemote += it }
                continue
            }

            if (record.remoteId != null && remoteMatch != null) {
                // Known object on both sides.
                remoteMatch.remoteId?.let { seenRemote += it }
                val remoteTomb = remoteTombstonesByRemote[record.remoteId]
                if (remoteTomb != null) {
                    // Cloud says deleted; local is live -> cloud wins (tombstone).
                    decisions += MergeDecision.PropagateDelete(
                        record = record,
                        deleteRemote = false,
                        deleteLocal = true
                    )
                    continue
                }
                if (remoteMatch.version > record.version) {
                    decisions += MergeDecision.Download(remoteMatch)
                } else if (record.version > remoteMatch.version) {
                    decisions += MergeDecision.Upload(record)
                } else {
                    decisions += MergeDecision.Noop
                }
            } else if (record.remoteId == null) {
                // Local-only. The cloud may hold it under a different path; if a
                // tombstone for the same localKey exists there, respect deletion.
                val remoteUnderLocalKey = remoteByLocal[record.localKey]
                if (remoteUnderLocalKey?.deleted == true) {
                    decisions += MergeDecision.PropagateDelete(
                        record = record,
                        deleteRemote = false,
                        deleteLocal = true
                    )
                } else if (remoteUnderLocalKey != null) {
                    // Same logical object exists remotely but not yet linked to
                    // this localId. Let the newer one win.
                    if (remoteUnderLocalKey.version > record.version || remoteUnderLocalKey.updatedAt > record.updatedAt) {
                        decisions += MergeDecision.Download(remoteUnderLocalKey)
                    } else {
                        decisions += MergeDecision.Upload(record)
                    }
                } else {
                    decisions += MergeDecision.Upload(record)
                }
            } else {
                // record.remoteId present but not matched remotely -> treat as local change to upload.
                decisions += MergeDecision.Upload(record)
            }
        }

        // 2. Walk every remote record that was not covered by a local match and
        //    download it (respecting tombstones which should only prune local).
        for (r in remote) {
            if (r.remoteId in seenRemote) continue
            val localMatch = r.localKey?.let { localByLocal[it] }
            if (localMatch != null) continue // already handled above

            if (r.deleted) {
                // Remote tombstone with no local live copy: mark local deletion
                // (no-op-ish) so the tombstone is acknowledged — nothing to live.
                decisions += MergeDecision.PropagateDelete(
                    record = r,
                    deleteRemote = false,
                    deleteLocal = true
                )
            } else {
                decisions += MergeDecision.Download(r)
            }
        }

        return decisions
    }

    /** Generate a new stable remote id for an uploaded record. */
    fun newRemoteId(): String = "r_" + UUID.randomUUID().toString().replace("-", "")
}
