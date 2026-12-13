package com.example.wake

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/** What the wake-word service currently thinks it is doing. */
sealed interface WakeStatus {
    data object Stopped : WakeStatus
    data class Listening(val phrase: String) : WakeStatus
    data class Unavailable(val reason: WakeUnavailableReason, val message: String) : WakeStatus
}

/** A model activation, relayed from the service to whatever UI is alive. */
data class WakeEvent(val score: Float, val at: Long = System.currentTimeMillis())

/**
 * The one channel between the foreground service and the app.
 *
 * The service owns audio and the notification; the ViewModel owns the policy
 * (TTS, cooldown, dedupe, app lock). Keeping them apart means detection keeps
 * working when the UI is gone, and the UI never needs the audio stack.
 */
object WakeRelay {
    private val _events = MutableSharedFlow<WakeEvent>(extraBufferCapacity = 4)
    val events: SharedFlow<WakeEvent> = _events.asSharedFlow()

    private val _status = MutableStateFlow<WakeStatus>(WakeStatus.Stopped)
    val status: StateFlow<WakeStatus> = _status.asStateFlow()

    fun publish(event: WakeEvent) {
        _status.value = WakeStatus.Listening("hey surge")
        _events.tryEmit(event)
    }

    fun publishStatus(status: WakeStatus) {
        _status.value = status
    }
}
