package com.example.util

import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner

/**
 * "Do not send a notification when the user is actively viewing Surge and
 * the response is already visible." This is the single source of truth for
 * that check \u2014 ProcessLifecycleOwner (registered from SurgeApplication)
 * fires onStart/onStop for the whole app process, not per-Activity, so
 * navigating between Surge's own screens never falsely counts as leaving
 * the app.
 */
object AppForegroundTracker : DefaultLifecycleObserver {
    @Volatile
    var isInForeground: Boolean = false
        private set

    override fun onStart(owner: LifecycleOwner) {
        isInForeground = true
    }

    override fun onStop(owner: LifecycleOwner) {
        isInForeground = false
    }
}
