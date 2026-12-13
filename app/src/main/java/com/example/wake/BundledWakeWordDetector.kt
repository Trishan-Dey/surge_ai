package com.example.wake

import android.Manifest
import android.content.pm.PackageManager
import android.content.res.AssetManager
import androidx.core.content.ContextCompat
import android.content.Context

/**
 * Detector backed by an on-device model bundle in `assets/wake/`.
 *
 * It never opens the microphone until a complete bundle exists **and** an
 * inference runtime for it is wired. Today no runtime is wired, so this reports
 * exactly that instead of pretending to listen — the same honesty rule used by
 * the on-device TTS engines, which say when their model is missing rather than
 * silently falling back.
 */
class BundledWakeWordDetector(
    private val context: Context,
    private val assets: AssetManager = context.assets
) : WakeWordDetector {

    private val bundle = WakeModelBundle(assets)
    private var listening = false

    override fun availability(): WakeAvailability {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return WakeAvailability.Unavailable(
                WakeUnavailableReason.PERMISSION_MISSING,
                "Microphone permission is needed before Hey Surge can listen."
            )
        }
        return when (val found = bundle.lookup()) {
            is WakeBundle.Missing -> WakeAvailability.Unavailable(
                WakeUnavailableReason.MODEL_NOT_INSTALLED,
                "Hey Surge has no wake-word model installed yet. Add " +
                    found.expected.joinToString(", ") + "."
            )
            is WakeBundle.Invalid -> WakeAvailability.Unavailable(
                WakeUnavailableReason.MODEL_NOT_INSTALLED,
                "${found.manifestPath} does not satisfy contract " +
                    "${WakeContract.CONTRACT_VERSION}: ${found.reason}"
            )
            is WakeBundle.Found -> WakeAvailability.Unavailable(
                WakeUnavailableReason.RUNTIME_NOT_ENABLED,
                "The \"${found.manifest.phrase}\" model " +
                    "(${found.manifest.license}, ${found.manifest.contractVersion}) is " +
                    "installed, but this build has no on-device inference runtime " +
                    "wired for it yet, so it is not listening."
            )
        }
    }

    override fun start(onDetected: (Float) -> Unit): WakeAvailability {
        val availability = availability()
        listening = availability is WakeAvailability.Ready
        return availability
    }

    override fun stop() {
        listening = false
    }

    override fun release() {
        listening = false
    }

    /** True only when a real model and runtime are actually running. */
    fun isListening(): Boolean = listening
}
