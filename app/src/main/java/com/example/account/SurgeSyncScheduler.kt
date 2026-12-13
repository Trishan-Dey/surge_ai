package com.example.account

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.data.AppDatabase
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/**
 * Process-wide guard so a background sync run can never overlap a foreground or
 * connectivity-triggered sync that is already running in the same process.
 * (The SyncManager's own guard only protects a single instance; the worker and
 * the ViewModel build separate stacks, so they share this lock instead.)
 */
object SyncProcessLock {
    private val inFlight = AtomicBoolean(false)
    fun tryAcquire(): Boolean = inFlight.compareAndSet(false, true)
    fun release() { inFlight.set(false) }
}

/**
 * Background cloud sync, scheduled by [SurgeSyncScheduler] instead of a
 * permanent service. WorkManager only runs this when the OS decides the device
 * is in a good state (network present, battery not low) and never when the app
 * is being heavily used against the battery.
 *
 * Deliberately separate from the AI generation work, which stays in-process. If
 * hosted sync is not configured the worker exits instantly (local-first; no
 * credentials, no network calls, no work to do).
 */
class SurgeSyncWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        // Only the real hosted cloud needs a background scheduler. The local
        // development backend is a foreground tool and never runs here.
        if (!AccountBackendFactory.isUsingSupabase) return Result.success()

        // Never overlap a sync already running in this process.
        if (!SyncProcessLock.tryAcquire()) return Result.retry()
        val scope = CoroutineScope(SupervisorJob() + coroutineContext)
        try {
            val context = applicationContext
            val db = AppDatabase.getDatabase(context)
            val (authProvider, cloud) = AccountBackendFactory.create(SessionTokenStore(context), db)
            val manager = SyncManager(
                authProvider = authProvider,
                cloud = cloud,
                localStore = LocalDataStore(db),
                syncOpDao = db.syncOpDao(),
                networkMonitor = AndroidNetworkMonitor(context),
                remoteStore = RemoteStateStore(db.remoteRecordDao()),
                scope = scope
            )
            // Offline-safe: keeps the cached session on transient network loss.
            authProvider.restoreSession()
            manager.syncNow()
            return Result.success()
        } catch (e: Exception) {
            // Survival policy: retry later instead of dropping the periodic chain.
            return Result.retry()
        } finally {
            SyncProcessLock.release()
            scope.cancel()
        }
    }
}

/**
 * Schedules the constraint-aware periodic cloud sync. Cancelled when hosted
 * sync shouldn't run (e.g. after an account is deleted), so the work never
 * lingers as a permanent background drain.
 */
object SurgeSyncScheduler {
    private const val UNIQUE_WORK_NAME = "surge-account-cloud-sync"

    fun schedule(context: Context) {
        if (!AccountBackendFactory.isUsingSupabase) return
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .setRequiresBatteryNotLow(true)
            .build()
        val request = PeriodicWorkRequestBuilder<SurgeSyncWorker>(15, TimeUnit.MINUTES)
            .setConstraints(constraints)
            .build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniquePeriodicWork(UNIQUE_WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    fun cancel(context: Context) {
        WorkManager.getInstance(context.applicationContext).cancelUniqueWork(UNIQUE_WORK_NAME)
    }
}