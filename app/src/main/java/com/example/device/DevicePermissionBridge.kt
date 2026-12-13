package com.example.device

/**
 * Lets the (non-UI) device tools ask the foreground activity to show the
 * system permission prompt. Registered by MainActivity; when no activity is
 * attached the request is reported as failed and the tool tells the user how
 * to grant the permission themselves.
 */
object DevicePermissionBridge {

    @Volatile
    private var requester: ((List<String>) -> Unit)? = null

    fun attach(block: (List<String>) -> Unit) {
        requester = block
    }

    fun detach() {
        requester = null
    }

    /** Returns true when an activity accepted the request. */
    fun request(permissions: List<String>): Boolean {
        val block = requester ?: return false
        if (permissions.isEmpty()) return true
        block(permissions)
        return true
    }
}
