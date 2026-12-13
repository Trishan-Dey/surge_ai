package com.example.account

import com.example.data.SyncOpDao
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Abstraction over device connectivity, so the SyncManager can be tested with a
 * stub. The app wires this to Android's ConnectivityManager.
 */
interface NetworkMonitor {
    fun isOnline(): Boolean
    fun onlineFlow(): kotlinx.coroutines.flow.Flow<Boolean>
}

/**
 * The single, centralized synchronization engine. Every screen talks to
 * [AccountManager] / creates local mutations via [enqueue]; nothing except this
 * class touches the cloud. Responsibilities:
 *
 *  - Full snapshot merge (local vs. cloud) driven by the pure [MergeEngine].
 *  - Deterministic conflict resolution and tombstone propagation.
 *  - A durable [com.example.data.SyncOp] queue so offline edits survive restart
 *    and rotation and are replayed when connectivity returns.
 *  - Retry with exponential backoff, guarded so duplicate sync jobs can never
 *    run concurrently.
 *  - Strict per-user isolation (every read/write is scoped to the signed-in
 *    user's id).
 *  - Signing out must never delete local data: it only stops sync.
 */
class SyncManager(
    private val authProvider: AuthProvider,
    private val cloud: CloudRepository,
    private val localStore: LocalDataStore,
    private val syncOpDao: SyncOpDao,
    private val networkMonitor: NetworkMonitor,
    private val remoteStore: RemoteStateStore,
    private val scope: CoroutineScope
) {

    private val _status = MutableStateFlow(SyncStatus.NO_ACCOUNT)
    val status: StateFlow<SyncStatus> = _status

    private val _lastSyncedAt = MutableStateFlow<Long?>(null)
    val lastSyncedAt: StateFlow<Long?> = _lastSyncedAt

    private val _pendingCount = MutableStateFlow(0)
    val pendingCount: StateFlow<Int> = _pendingCount

    private val mutex = Mutex()
    private val syncing = java.util.concurrent.atomic.AtomicBoolean(false)
    private var retryJob: Job? = null
    private var autoSyncJob: Job? = null

    /** How far back deleted tombstones are retained before pruning. */
    companion object {
        const val TOMBSTONE_RETENTION_MS: Long = 30L * 24 * 60 * 60 * 1000 // 30 days
        private const val BACKOFF_MS = 2_000L
    }

    /**
     * Records a durable local change. Safe to call from any screen at any time;
     * it never performs network I/O. A later sync cycle (or the coalesced
     * trigger here) reconciles it with the cloud.
     */
    suspend fun enqueue(kind: EntityKind, localId: Long, op: SyncOpType, remoteId: String? = null) {
        val user = authProvider.session.value ?: return
        syncOpDao.insertOp(
            com.example.data.SyncOp(
                userId = user.userId,
                entityType = kind.wireName,
                op = op.wireName,
                localId = localId,
                remoteId = remoteId
            )
        )
        refreshPending()
        requestSync()
    }

    suspend fun requestSync() {
        if (authProvider.session.value == null) {
            _status.value = SyncStatus.NO_ACCOUNT
            return
        }
        if (!networkMonitor.isOnline()) {
            _status.value = SyncStatus.OFFLINE
            return
        }
        scope.launch { syncNow() }
    }

    /** Starts background auto-sync: reacts to connectivity, restarts, and sign-in. */
    fun startAutoSync() {
        if (autoSyncJob?.isActive == true) return
        autoSyncJob = scope.launch {
            networkMonitor.onlineFlow().collectLatest { online ->
                if (online && authProvider.session.value != null) {
                    scope.launch { syncNow() }
                } else if (!online) {
                    _status.value = SyncStatus.OFFLINE
                }
            }
        }
    }

    /** Sign-out hook: stop syncing but never touch local data. */
    fun onSignOut() {
        retryJob?.cancel()
        _status.value = SyncStatus.PAUSED
        _pendingCount.value = 0
    }

    /** Drop the remote mirror for a permanently-deleted account. */
    suspend fun clearRemoteState(userId: String) {
        remoteStore.clear(userId)
    }

    suspend fun syncNow() {
        val user = authProvider.session.value ?: run {
            _status.value = SyncStatus.NO_ACCOUNT
            return
        }
        if (!networkMonitor.isOnline()) {
            _status.value = SyncStatus.OFFLINE
            return
        }
        if (!syncing.compareAndSet(false, true)) return // never run two jobs at once

        mutex.withLock {
            _status.value = SyncStatus.SYNCING
            try {
                val local = localStore.localSnapshot()

                // Incremental pull: the cursor is derived from the newest record
                // already mirrored locally, so repeated syncs only fetch rows
                // changed since the last pull (never a full download each start).
                val cursor = remoteStore.snapshot(user.userId).maxOfOrNull { it.updatedAt } ?: 0L
                val changed = cloud.fetchChanges(user.userId, cursor)
                remoteStore.ingest(user.userId, changed)
                val remote = remoteStore.snapshot(user.userId)

                val localRecords = local.map { it.record }
                val remoteRecords = remote.map { it.toSyncable() }
                val remoteByRemoteId = remote.associateBy { it.remoteId }

                val decisions = MergeEngine.resolve(localRecords, remoteRecords)

                for (d in decisions) {
                    executeDecision(d, user.userId, local, remoteByRemoteId)
                }

                // Durable queue for this user is now folded into the snapshot;
                // clear it so it doesn't grow unbounded.
                syncOpDao.deleteOpsForUser(user.userId)

                // Housekeeping: prune old tombstones to bound cloud growth (mirror
                // pruned in lockstep so a pruned tombstone can't linger forever).
                val cutoff = System.currentTimeMillis() - TOMBSTONE_RETENTION_MS
                EntityKind.entries.forEach { kind ->
                    runCatching { cloud.pruneTombstones(user.userId, kind.wireName, cutoff) }
                    runCatching { remoteStore.pruneTombstones(user.userId, kind.wireName, cutoff) }
                }

                _lastSyncedAt.value = System.currentTimeMillis()
                refreshPending()
                _status.value = SyncStatus.SYNCED
            } catch (e: Exception) {
                _status.value = SyncStatus.FAILED
                scheduleRetry()
            } finally {
                syncing.set(false)
            }
        }
    }

    private suspend fun executeDecision(
        decision: MergeDecision,
        userId: String,
        local: List<LocalRecord>,
        remoteByRemoteId: Map<String, CloudRecordData>
    ) {
        when (decision) {
            is MergeDecision.Upload -> {
                val kind = decision.record.kind
                val localKey = decision.record.localKey
                val localId = localKey?.substringAfter(":")?.toLongOrNull()
                val payload = local.firstOrNull { it.record.localKey == localKey }?.payloadJson ?: "{}"
                val remoteId = decision.record.remoteId ?: MergeEngine.newRemoteId()
                val now = System.currentTimeMillis()
                val proposed = CloudRecordData(
                    remoteId = remoteId,
                    entityType = kind.wireName,
                    payloadJson = payload,
                    version = decision.record.version,
                    createdAt = if (decision.record.createdAt == 0L) now else decision.record.createdAt,
                    updatedAt = decision.record.updatedAt,
                    deleted = false
                )
                val authoritative = cloud.put(userId, listOf(proposed))
                // Mirror the authoritative result (with server-assigned version)
                // so the merge stays correct even if the backend moved versions.
                remoteStore.ingest(userId, authoritative.ifEmpty { listOf(proposed) })
                localStore.writeOwnership(kind, localId, remoteId, userId)
            }

            is MergeDecision.Download -> {
                val cloudData = decision.record.remoteId?.let { remoteByRemoteId[it] }
                if (cloudData != null) {
                    val kind = EntityKind.fromWire(cloudData.entityType) ?: EntityKind.PREFERENCE
                    localStore.applyDownload(kind, cloudData, userId)
                }
            }

            is MergeDecision.PropagateDelete -> {
                val record = decision.record
                if (decision.deleteLocal) {
                    val localId = record.localKey?.substringAfter(":")?.toLongOrNull()
                    val kind = record.kind
                    if (localId != null) localStore.applyLocalDelete(kind, localId)
                }
                if (decision.deleteRemote) {
                    val remoteId = record.remoteId ?: return
                    val now = System.currentTimeMillis()
                    val tombstone = CloudRecordData(
                        remoteId = remoteId,
                        entityType = record.kind.wireName,
                        payloadJson = "{}",
                        version = now,
                        createdAt = now,
                        updatedAt = now,
                        deleted = true
                    )
                    cloud.put(userId, listOf(tombstone))
                    remoteStore.ingest(userId, listOf(tombstone))
                }
            }

            is MergeDecision.Noop -> Unit
            is MergeDecision.Conflict -> Unit // never surfaced by current engine; LWW already applied
        }
    }

    private fun scheduleRetry() {
        if (retryJob?.isActive == true) return
        retryJob = scope.launch {
            delay(BACKOFF_MS)
            syncNow()
        }
    }

    private suspend fun refreshPending() {
        val user = authProvider.session.value ?: return
        _pendingCount.value = syncOpDao.getOpsForUser(user.userId).size
    }
}

private fun CloudRecordData.toSyncable(): SyncableRecord = SyncableRecord(
    kind = EntityKind.fromWire(entityType) ?: EntityKind.PREFERENCE,
    remoteId = remoteId,
    localKey = null, // resolved per-device via ownership, not from cloud
    createdAt = createdAt,
    updatedAt = updatedAt,
    deleted = deleted,
    version = version
)
