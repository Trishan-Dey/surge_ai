package com.example.account

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MergeEngineTest {

    private fun liveRecord(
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

    private fun tombstone(
        kind: EntityKind,
        remoteId: String?,
        localId: Long?,
        updatedAt: Long
    ) = SyncableRecord(
        kind = kind,
        remoteId = remoteId,
        localKey = MergeEngine.localKey(kind, localId),
        createdAt = 0L,
        updatedAt = updatedAt,
        deleted = true,
        version = updatedAt
    )

    @Test
    fun localOnly_recordIsUploaded() {
        val local = listOf(liveRecord(EntityKind.CONVERSATION, null, 1L, 100))
        val remote = emptyList<SyncableRecord>()
        val decisions = MergeEngine.resolve(local, remote)
        assertEquals(1, decisions.size)
        assertTrue(decisions[0] is MergeDecision.Upload)
    }

    @Test
    fun remoteOnly_recordIsDownloaded() {
        val remote = listOf(liveRecord(EntityKind.CONVERSATION, "r1", null, 100))
        val decisions = MergeEngine.resolve(emptyList(), remote)
        assertEquals(1, decisions.size)
        assertTrue(decisions[0] is MergeDecision.Download)
    }

    @Test
    fun identicalVersions_isNoop() {
        val local = listOf(liveRecord(EntityKind.CONVERSATION, "r1", 1L, 100))
        val remote = listOf(liveRecord(EntityKind.CONVERSATION, "r1", null, 100))
        val decisions = MergeEngine.resolve(local, remote)
        // one local path -> Noop for the matched pair
        assertEquals(1, decisions.size)
        assertTrue(decisions[0] is MergeDecision.Noop)
    }

    @Test
    fun newerLocalWinsAgainstOlderRemote() {
        val local = listOf(liveRecord(EntityKind.MEMORY, "r1", 1L, 200))
        val remote = listOf(liveRecord(EntityKind.MEMORY, "r1", null, 100))
        val decisions = MergeEngine.resolve(local, remote)
        assertTrue(decisions.size == 1 && decisions[0] is MergeDecision.Upload)
    }

    @Test
    fun newerRemoteWinsAgainstOlderLocal() {
        val local = listOf(liveRecord(EntityKind.MEMORY, "r1", 1L, 100))
        val remote = listOf(liveRecord(EntityKind.MEMORY, "r1", null, 300))
        val decisions = MergeEngine.resolve(local, remote)
        val decision = decisions.firstOrNull { it is MergeDecision.Download }
        assertTrue("expected a Download decision but got $decisions", decision != null)
    }

    @Test
    fun localDeletionPropagatesToCloud() {
        // Local tombstone beats a live remote copy (no resurrection).
        val local = listOf(tombstone(EntityKind.MESSAGE, "m1", 1L, 500))
        val remote = listOf(liveRecord(EntityKind.MESSAGE, "m1", null, 400))
        val decisions = MergeEngine.resolve(local, remote)
        val del = decisions.firstOrNull { it is MergeDecision.PropagateDelete } as? MergeDecision.PropagateDelete
        assertTrue("expected a PropagateDelete, got $decisions", del != null)
        assertTrue(del!!.deleteRemote)
        assertEquals("m1", del.record.remoteId)
    }

    @Test
    fun remoteDeletionDeletesLocal() {
        // Cloud tombstone wins over a stale live local copy.
        val local = listOf(liveRecord(EntityKind.MESSAGE, "m1", 1L, 100))
        val remote = listOf(tombstone(EntityKind.MESSAGE, "m1", null, 500))
        val decisions = MergeEngine.resolve(local, remote)
        val del = decisions.firstOrNull { it is MergeDecision.PropagateDelete } as? MergeDecision.PropagateDelete
        assertTrue("expected a PropagateDelete, got $decisions", del != null)
        assertTrue(del!!.deleteLocal)
        assertEquals(1L, del.record.localKey?.substringAfter(":")?.toLong())
    }

    @Test
    fun deletedRecordNeverResurrects() {
        // A tombstone on the cloud must beat a NEWER local live copy.
        val local = listOf(liveRecord(EntityKind.MEMORY, "x1", 1L, 9000))
        val remote = listOf(tombstone(EntityKind.MEMORY, "x1", null, 500))
        val decisions = MergeEngine.resolve(local, remote)
        val del = decisions.firstOrNull { it is MergeDecision.PropagateDelete }
        assertTrue("tombstone must win even against newer local (got $decisions)", del != null)
    }

    @Test
    fun mixedAddsAndDeletesAreAllResolved() {
        val local = listOf(
            liveRecord(EntityKind.CONVERSATION, null, 10L, 100),
            tombstone(EntityKind.MESSAGE, "gone", 5L, 600),
            liveRecord(EntityKind.MESSAGE, "shared", 7L, 300)
        )
        val remote = listOf(
            liveRecord(EntityKind.MESSAGE, "gone", null, 200), // should be deleted remotely
            liveRecord(EntityKind.MESSAGE, "shared", null, 300), // same version -> noop
            liveRecord(EntityKind.CONVERSATION, "remoteOnly", null, 100) // download
        )
        val decisions = MergeEngine.resolve(local, remote)
        val uploads = decisions.count { it is MergeDecision.Upload }
        val downloads = decisions.count { it is MergeDecision.Download }
        val propagations = decisions.count { it is MergeDecision.PropagateDelete }
        assertTrue("expected >=1 upload, got $uploads", uploads >= 1)
        assertTrue("expected >=1 download (remote-only), got $downloads", downloads >= 1)
        assertTrue("expected a delete propagation for 'gone', got $propagations", propagations >= 1)
    }
}
