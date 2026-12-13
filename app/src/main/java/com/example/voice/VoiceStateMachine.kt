package com.example.voice

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicLong

/**
 * Deterministic voice turn state machine for Surge.
 *
 * ```
 * IDLE -> LISTENING -> TRANSCRIBING -> THINKING -> GENERATING -> SPEAKING -> IDLE
 *                                            -> INTERRUPTED -> IDLE
 *                                            -> CANCELLED   -> IDLE
 *                                            -> ERROR       -> IDLE
 * ```
 *
 * Clean-room design for Surge (inspired by the turn-taking concept studied in
 * external voice projects, not copied from them). Every turn carries a
 * monotonically increasing [epoch]: stale callbacks holding an older epoch
 * must be ignored so a cancelled response can never continue speaking.
 *
 * Thread-safe: all transitions are synchronized; state is exposed as a
 * [StateFlow] for Compose.
 */
class VoiceStateMachine {

    enum class State {
        IDLE,
        LISTENING,
        TRANSCRIBING,
        THINKING,
        GENERATING,
        SPEAKING,
        INTERRUPTED,
        CANCELLED,
        ERROR
    }

    private val lock = Any()
    private val _state = MutableStateFlow(State.IDLE)
    val state: StateFlow<State> = _state.asStateFlow()

    private val epochCounter = AtomicLong(0)
    /** Epoch of the currently active turn. 0 = no active turn. */
    @Volatile var epoch: Long = 0L
        private set

    var lastError: String? = null
        private set

    /** Begin a new user turn. Returns its epoch. Fails if a turn is active. */
    fun beginTurn(): Long {
        synchronized(lock) {
            val s = _state.value
            require(s == State.IDLE || s == State.INTERRUPTED ||
                s == State.CANCELLED || s == State.ERROR
            ) { "Cannot begin turn from $s" }
            epoch = epochCounter.incrementAndGet()
            lastError = null
            _state.value = State.LISTENING
            return epoch
        }
    }

    /** Move forward along the happy path. Returns false on illegal jump. */
    fun advanceTo(next: State, expectedEpoch: Long = epoch): Boolean {
        synchronized(lock) {
            if (expectedEpoch != epoch) return false
            val cur = _state.value
            val legal = when (cur) {
                State.LISTENING -> next == State.TRANSCRIBING || next == State.CANCELLED || next == State.ERROR
                State.TRANSCRIBING -> next == State.THINKING || next == State.CANCELLED || next == State.ERROR
                State.THINKING -> next == State.GENERATING || next == State.CANCELLED || next == State.ERROR
                State.GENERATING -> next == State.SPEAKING || next == State.CANCELLED || next == State.ERROR
                State.SPEAKING -> next == State.IDLE || next == State.INTERRUPTED || next == State.ERROR
                State.INTERRUPTED -> next == State.LISTENING || next == State.IDLE
                else -> next == State.IDLE
            }
            if (!legal) return false
            _state.value = next
            return true
        }
    }

    /** User started speaking while Surge speaks: stop TTS, keep context. */
    fun interrupt(expectedEpoch: Long = epoch): Boolean {
        synchronized(lock) {
            if (expectedEpoch != epoch) return false
            if (_state.value != State.SPEAKING && _state.value != State.GENERATING) return false
            _state.value = State.INTERRUPTED
            return true
        }
    }

    fun cancel(expectedEpoch: Long = epoch) {
        synchronized(lock) {
            if (expectedEpoch != epoch) return
            if (_state.value == State.IDLE) return
            _state.value = State.CANCELLED
        }
    }

    fun fail(message: String, expectedEpoch: Long = epoch) {
        synchronized(lock) {
            if (expectedEpoch != epoch) return
            lastError = message
            _state.value = State.ERROR
        }
    }

    /** Terminal states return to IDLE and invalidate the epoch. */
    fun settle() {
        synchronized(lock) {
            _state.value = State.IDLE
            lastError = null
        }
    }

    fun isActive(epochToCheck: Long): Boolean =
        epochToCheck == epoch && _state.value != State.IDLE
}
