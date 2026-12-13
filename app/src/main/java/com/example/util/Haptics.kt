package com.example.util

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback

/**
 * Whether application haptics are switched on (Settings → Haptics).
 *
 * Provided once, high in the tree (MainActivity), so every screen and overlay
 * reads the same value. Defaults to true so a screen previewed or tested in
 * isolation still feels right; the real value always comes from the setting.
 */
val LocalHapticsEnabled: ProvidableCompositionLocal<Boolean> = staticCompositionLocalOf { true }

/**
 * Context-aware haptics — the one place the app decides how a touch feels.
 *
 * Haptic feedback on Android is a deliberate design decision, not decoration.
 * Four buckets are enough and each maps to a distinct physical sensation:
 *
 *  - tick:      a barely-perceptible tap for lightweight, reversible actions
 *               (opening a sheet, moving between tabs, picking a chip).
 *  - select:    the same weight as tick, used for choosing an option in a list
 *               so selection and plain taps stay distinguishable in intent.
 *  - confirm:   a firmer pulse for something that actually changed (a message
 *               sent, a model applied, a PIN accepted).
 *  - error:     a short, unmistakable buzz for a rejected or failed action.
 *
 * We route these through the platform's own [HapticFeedback] types rather than
 * a raw Vibrator: they respect the system's haptic strength setting, they cost
 * nothing on devices without a motor (the call is a silent no-op), and they
 * need no permission. Nothing here loops or fires from recomposition — callers
 * invoke a bucket inside an event handler only.
 *
 * The master switch is honoured here, once, so no screen can forget it.
 */
object Haptics {
    /**
     * Returns a tiny wrapper exposing context-aware feedback. Grab it once per
     * composable with `val haptics = Haptics.remember()` and call the buckets
     * inline in onClick handlers — no Context or View needs threading through.
     */
    @Composable
    fun remember(): HapticsController {
        val feedback = LocalHapticFeedback.current
        val enabled = LocalHapticsEnabled.current
        return remember(feedback, enabled) {
            HapticsController(
                enabled = enabled,
                tick = { feedback.performHapticFeedback(HapticFeedbackType.TextHandleMove) },
                select = { feedback.performHapticFeedback(HapticFeedbackType.TextHandleMove) },
                confirm = { feedback.performHapticFeedback(HapticFeedbackType.LongPress) },
                error = { feedback.performHapticFeedback(HapticFeedbackType.LongPress) }
            )
        }
    }
}

/**
 * The feedback buckets. Each is a no-op when the master switch is off, so
 * call sites never need to check the setting themselves.
 */
class HapticsController(
    val enabled: Boolean,
    private val tick: () -> Unit,
    private val select: () -> Unit,
    private val confirm: () -> Unit,
    private val error: () -> Unit
) {
    fun tick() {
        if (enabled) tick.invoke()
    }

    fun select() {
        if (enabled) select.invoke()
    }

    fun confirm() {
        if (enabled) confirm.invoke()
    }

    fun error() {
        if (enabled) error.invoke()
    }
}
