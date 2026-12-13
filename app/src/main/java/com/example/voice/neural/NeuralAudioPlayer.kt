package com.example.voice.neural

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.util.Log
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Plays one cached neural-speech MP3 at a time through [MediaPlayer], holding
 * transient audio focus for the duration.
 *
 * This is the only component that touches audio hardware for neural voices.
 * The engine above it only ever asks "play this file, tell me when it ends".
 * Losing audio focus (a call, another player) stops playback instead of
 * talking over it, and every resource path is guarded so a broken device
 * codec can never crash the assistant.
 */
class NeuralAudioPlayer(private val context: Context) {

    private val audioManager: AudioManager? =
        context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    private val lock = Any()
    private var current: MediaPlayer? = null
    private var focusRequest: AudioFocusRequest? = null
    private var hasFocus = false

    // USAGE_ASSISTANT exists from API 26; on older devices the equivalent
    // media usage keeps the same routing/ducking behaviour.
    private val audioAttributes: AudioAttributes = AudioAttributes.Builder()
        .setUsage(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) AudioAttributes.USAGE_ASSISTANT
            else AudioAttributes.USAGE_MEDIA
        )
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> stop()
            else -> Unit
        }
    }

    /**
     * Plays [file] and suspends until playback finishes, fails, or [stop] is
     * called. Never throws: a playback failure is logged and returned as
     * `false` so the caller can fall back to another engine.
     */
    suspend fun play(file: File): Boolean {
        if (!file.exists() || file.length() == 0L) return false
        if (!requestFocus()) {
            Log.w(TAG, "Audio focus was not granted; skipping neural playback")
            return false
        }
        return try {
            suspendCancellableCoroutine { continuation ->
                val finished = AtomicBoolean(false)
                val player = MediaPlayer()

                fun finish(success: Boolean) {
                    if (!finished.compareAndSet(false, true)) return
                    synchronized(lock) {
                        if (current === player) current = null
                    }
                    runCatching { player.release() }
                    abandonFocus()
                    continuation.resume(success)
                }

                player.setAudioAttributes(audioAttributes)
                player.setDataSource(file.absolutePath)
                player.setOnCompletionListener { finish(true) }
                player.setOnErrorListener { _, what, extra ->
                    Log.w(TAG, "MediaPlayer error what=$what extra=$extra")
                    finish(false)
                    true
                }
                player.prepare()
                synchronized(lock) {
                    current?.let { runCatching { it.release() } }
                    current = player
                }
                player.start()

                continuation.invokeOnCancellation {
                    if (finished.compareAndSet(false, true)) {
                        synchronized(lock) { if (current === player) current = null }
                        runCatching { player.stop() }
                        runCatching { player.release() }
                        abandonFocus()
                    }
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Neural playback failed", t)
            stop()
            false
        }
    }

    /** Stops whatever is playing right now, if anything. */
    fun stop() {
        synchronized(lock) {
            current?.let { player ->
                runCatching { if (player.isPlaying) player.stop() }
                runCatching { player.release() }
            }
            current = null
        }
        abandonFocus()
    }

    fun release() {
        stop()
        focusRequest = null
    }

    private fun requestFocus(): Boolean {
        val manager = audioManager ?: return true
        return try {
            val granted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val request = focusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                    .setAudioAttributes(audioAttributes)
                    .setOnAudioFocusChangeListener(focusListener)
                    .build()
                    .also { focusRequest = it }
                manager.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            } else {
                @Suppress("DEPRECATION")
                manager.requestAudioFocus(
                    focusListener,
                    AudioManager.STREAM_MUSIC,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
                ) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            }
            hasFocus = granted
            granted
        } catch (t: Throwable) {
            Log.w(TAG, "Audio focus request failed", t)
            true // Still attempt playback: some devices refuse focus requests.
        }
    }

    private fun abandonFocus() {
        if (!hasFocus) return
        hasFocus = false
        val manager = audioManager ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                focusRequest?.let { manager.abandonAudioFocusRequest(it) }
            } else {
                @Suppress("DEPRECATION")
                manager.abandonAudioFocus(focusListener)
            }
        }
    }

    private companion object {
        const val TAG = "SurgeNeuralTts"
    }
}
