package com.example.creative

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/**
 * OkHttp with real Stop support. Plain `execute()` blocks the thread and
 * ignores coroutine cancellation, so pressing Stop mid-download would leave
 * the socket running in the background. The abort hook below
 * ([invokeOnCancellation][kotlinx.coroutines.CancellableContinuation.invokeOnCancellation])
 * fires on the cancelling thread even while `execute()` is blocked, so the
 * socket dies immediately. Only stable coroutines APIs are used.
 */
internal suspend fun OkHttpClient.executeCancellable(request: Request): Response {
    currentCoroutineContext().ensureActive()
    return suspendCancellableCoroutine { cont ->
        val call = newCall(request)
        cont.invokeOnCancellation { call.cancel() }
        try {
            val response = call.execute()
            // Cancelled while the bytes were in flight: drop the body so no
            // connection leaks, and let the cancellation surface.
            if (!cont.isActive) response.close()
            cont.resume(response) {}
        } catch (e: Throwable) {
            call.cancel()
            // Deliver the real error; if we were the ones cancelled,
            // callers convert it via [rethrowIfCancelled].
            cont.resumeWith(Result.failure(e))
        }
    }
}

/**
 * Call at the top of a generic `catch (e: Exception)` that would otherwise
 * swallow an [java.io.IOException] caused by our own [executeCancellable]
 * abort ("Canceled"). Rethrows as cancellation so Stop stays silent instead
 * of surfacing a failure message for a request the user deliberately killed.
 */
internal suspend fun rethrowIfCancelled() = currentCoroutineContext().ensureActive()
