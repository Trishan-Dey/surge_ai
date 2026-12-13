package com.example.account

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * The single public entry point the rest of the app uses for everything
 * account-related. It owns the source of truth for the signed-in account
 * (delegating to the AuthProvider's session) and for sync status (delegating to
 * the SyncManager). Screens must never keep their own separate "isLoggedIn"
 * boolean — they always observe [account] here.
 */
class AccountManager(
    private val authProvider: AuthProvider,
    private val syncManager: SyncManager,
    private val cloud: CloudRepository,
    private val scope: CoroutineScope
) {

    /** Single source of truth for the signed-in account. */
    val account: StateFlow<SurgeAccount?> = authProvider.session

    val syncStatus: StateFlow<SyncStatus> = syncManager.status
    val lastSyncedAt: StateFlow<Long?> = syncManager.lastSyncedAt
    val pendingCount: StateFlow<Int> = syncManager.pendingCount

    /** Restore an existing session on app start (non-blocking of local use). */
    suspend fun restoreSession() = authProvider.restoreSession()

    /**
     * A typical auth operation exposed to the UI completes as a human result.
     * The COPPA age gate is enforced here — once, at the single public entry
     * point — before any provider is contacted. The birth year is used only to
     * verify age and is never stored or transmitted.
     */
    suspend fun createAccount(email: String, password: String, displayName: String?, birthYear: Int?): AuthResult {
        AuthValidator.validateAgeGate(birthYear)?.let { return AuthResult.Failure(it) }
        val result = authProvider.createAccount(email, password, displayName)
        if (result is AuthResult.Success) {
            launchSyncAfterSignIn()
        }
        return result
    }

    suspend fun signIn(email: String, password: String): AuthResult {
        val result = authProvider.signIn(email, password)
        if (result is AuthResult.Success) {
            launchSyncAfterSignIn()
        }
        return result
    }

    private fun launchSyncAfterSignIn() {
        syncManager.startAutoSync()
        scope.launch { syncManager.requestSync() }
    }

    fun signOut() {
        syncManager.onSignOut()
        scope.launch { authProvider.signOut() }
    }

    /**
     * Deletes the account: the UI first asks for confirmation. The account's
     * cloud data is wiped, then the account is removed locally. Local device
     * data is left alone (it becomes unowned/device-local again).
     */
    suspend fun deleteAccount(): AuthResult {
        val accountProfile = account.value ?: return AuthResult.Failure(AuthError.SessionExpired)
        runCatching { cloud.wipeUser(accountProfile.userId) }
        syncManager.clearRemoteState(accountProfile.userId)
        syncManager.onSignOut()
        val result = authProvider.deleteAccount()
        if (result is AuthResult.Success) {
            syncManager.onSignOut()
        }
        return result
    }

    suspend fun updateProfile(displayName: String?, avatarUri: String?): AuthResult =
        authProvider.updateProfile(displayName, avatarUri)

    suspend fun syncNow() = syncManager.requestSync()

    fun startAutoSync() = syncManager.startAutoSync()

    suspend fun enqueue(kind: EntityKind, localId: Long, op: SyncOpType, remoteId: String? = null) =
        syncManager.enqueue(kind, localId, op, remoteId)
}
