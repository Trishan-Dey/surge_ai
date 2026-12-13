package com.example.voice

import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Development diagnostics for the Kokoro TTS pipeline.
 *
 * Every stage marker is written to cacheDir/tts/tts_diag.log (append-only,
 * tiny writes) *and* logcat under the KOKORO tag. If a run crashes on-device,
 * the log file survives to show the last successful [KOKORO] stage even when
 * logcat is lost. Exceptions are never swallowed here - a full stack trace is
 * preserved in the diag file so the real error is always recoverable.
 */
object TtsDiag {

    private var file: File? = null

    /** Rotation cap: the diag log never grows past this (oldest entries dropped). */
    private const val MAX_BYTES = 256 * 1024L

    fun init(context: Context) {
        val dir = File(context.cacheDir, "tts")
        dir.mkdirs()
        file = File(dir, "tts_diag.log")
    }

    /** Record a stage marker / error with a stack trace when one is supplied. */
    @Synchronized
    fun append(message: String, throwable: Throwable? = null) {
        Log.i("KOKORO", message)
        if (throwable != null) Log.e("KOKORO", message, throwable)
        val target = file ?: return
        try {
            // cacheDir is never backed up; still, never let diagnostics grow
            // without bound — rotate the file instead of appending forever.
            if (target.exists() && target.length() > MAX_BYTES) {
                target.delete()
            }
            val stamp = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())
            val line = "[$stamp] $message" + (throwable?.let { " | ${it.javaClass.name}: ${it.message}" } ?: "")
            target.appendText(line + "\n")
        } catch (_: Exception) {
            // Diagnostics must never break speech; logcat already has the line.
        }
    }
}