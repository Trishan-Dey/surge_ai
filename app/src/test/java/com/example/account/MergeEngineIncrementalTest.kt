package com.example.account

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Validates the incremental-sync design used by SyncManager + RemoteStateStore:
 * the app pulls ONLY rows changed since the last cursor, ingests them into the
 * local remote mirror, then feeds the FULL mirror to the MergeEngine. These
 * tests prove that feeding the full (already-downloaded) mirror is merge-safe:
 * unchanged rows resolve to no-op, changed / remote-only rows download, and
 * remote tombstones still delete local copies — with no spurious re-uploads and
 * no resurrection.
 */
class MergeEngineIncrementalTest {

    private fun live(
        kind: EntityKind,
        remoteId: String?,
        localId: Long?,
        updatedAt: Long,
        version: Long = updatedAt
    ) = SyncableRecord(
        kind = kind,
        remoteId = remoteId,
        localKey = MergeEngine.localKey(kind, localId),
        createdAt = 0L,
        updatedAt = updatedAt,
        deleted = false,
        version = version
    )

    private fun tomb(kind: EntityKind, remoteId: String?, localId: Long?, updatedAt: Long) = SyncableRecord(
        kind = kind,
        remoteId = remoteId,
        localKey = MergeEngine.localKey(kind, localId),
        createdAt = 0L,
        updatedAt = updatedAt,
        deleted = true,
        version = updatedAt
    )

    @Test
    fun unchangedRows_inMirrorResolveToNoop_notReuploaded() {
        // Mirror (from earlier pulls) already knows r1@300. Incremental fetch
        // returns nothing new; full mirror is fed to the engine.
        val local = listOf(live(EntityKind.MESSAGE, "r1", 1L, 300))
        val mirror = listOf(live(EntityKind.MESSAGE, "r1", null, 300))
        val decisions = MergeEngine.resolve(local, mirror)
        assertEquals(1, decisions.size)
        assertTrue("unchanged row must be Noop, got $decisions", decisions[0] is MergeDecision.Noop)
    }

    @Test
    fun changedRemoteRow_downloadsAfterIncrementalIngest() {
        // Local r2@100; another device edited it to @500. Incremental fetch
        // returns the newer row; mirror merges it in (replace) -> Download.
        val local = listOf(live(EntityKind.MEMORY, "r2", 2L, 100))
        val mirrorAfterIngest = listOf(live(EntityKind.MEMORY, "r2", null, 500))
        val decisions = MergeEngine.resolve(local, mirrorAfterIngest)
        assertTrue("expected Download, got $decisions", decisions.any { it is MergeDecision.Download })
    }

    @Test
    fun remoteOnlyRow_downloadsNotUploaded() {
        // A row created on another device never existed locally; it must arrive
        // via incremental fetch and be downloaded, not uploaded back.
        val local = emptyList<SyncableRecord>()
        val mirrorAfterIngest = listOf(live(EntityKind.CONVERSATION, "rNew", null, 777))
        val decisions = MergeEngine.resolve(local, mirrorAfterIngest)
        assertTrue(decisions.any { it is MergeDecision.Download })
        assertEquals(0, decisions.count { it is MergeDecision.Upload })
    }

    @Test
    fun remoteTombstoneSeenViaIncremental_deletesLocal_noResurrect() {
        // Another device deleted r9; the tombstone arrives via incremental fetch
        // (updated_at changed), mirror now holds the tombstone, engine deletes
        // the stale local copy even though local is newer.
        val local = listOf(live(EntityKind.MESSAGE, "r9", 9L, 9000))
        val mirrorAfterIngest = listOf(tomb(EntityKind.MESSAGE, "r9", null, 9500))
        val decisions = MergeEngine.resolve(local, mirrorAfterIngest)
        val del = decisions.firstOrNull { it is MergeDecision.PropagateDelete } as? MergeDecision.PropagateDelete
        assertTrue("expected a delete, got $decisions", del != null)
        assertTrue(del!!.deleteLocal)
        assertEquals(0, decisions.count { it is MergeDecision.Upload })
    }

    @Test
    fun mixedMirror_noSpuriousUploadsForSyncedRows() {
        // Three local rows: A synced & unchanged, B edited remotely (mirror has
        // newer), C local-only brand new. Feeding the full mirror must NOT
        // upload A (unchanged) and must not upload B (remote wins).
        val local = listOf(
            live(EntityKind.CONVERSATION, "A", 1L, 100),
            live(EntityKind.CONVERSATION, "B", 2L, 100),
            live(EntityKind.CONVERSATION, null, 3L, 200)
        )
        val mirror = listOf(
            live(EntityKind.CONVERSATION, "A", null, 100),
            live(EntityKind.CONVERSATION, "B", null, 400)
        )
        val decisions = MergeEngine.resolve(local, mirror)
        val uploads = decisions.filterIsInstance<MergeDecision.Upload>()
        val downloads = decisions.filterIsInstance<MergeDecision.Download>()
        // Only C (local-only) may upload; A is Noop.
        assertEquals("only the local-only row should upload", 1, uploads.size)
        assertEquals("B should download the newer remote copy", 1, downloads.size)
    }
}