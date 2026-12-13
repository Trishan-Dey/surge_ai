package com.example.devicecontrol

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Process-wide, observable state for the device-control layer.
 *
 * The accessibility service is the only writer; UI and the agent read the
 * snapshot. Everything stays on-device: only the compressed [ScreenContext] is
 * retained, never the raw accessibility tree.
 */
object DeviceControlState {

    data class Snapshot(
        val serviceBound: Boolean = false,
        val screen: ScreenContext? = null,
        val updatedAtMs: Long = 0L
    )

    private val _state = MutableStateFlow(Snapshot())
    val state: StateFlow<Snapshot> = _state.asStateFlow()

    fun updateServiceBound(bound: Boolean) {
        _state.update { it.copy(serviceBound = bound) }
    }

    fun updateScreen(screen: ScreenContext?) {
        _state.update {
            it.copy(screen = screen, updatedAtMs = System.currentTimeMillis())
        }
    }

    fun currentScreen(): ScreenContext? = _state.value.screen

    fun isServiceBound(): Boolean = _state.value.serviceBound

    fun clear() {
        _state.value = Snapshot()
    }
}
