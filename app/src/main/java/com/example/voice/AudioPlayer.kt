package com.example.voice

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Plays float PCM audio (from the local Kokoro engine) out of the device
 * speaker via [AudioTrack], with reliable pause / resume / stop and a
 * completion callback.
 *
 * This is the only component that touches real audio hardware; everything
 * above it (VoiceManager, engines) only sees playback commands.
 *
 * The streamed pipeline synthesizes each sentence as its own audio chunk, so
 * sentence boundaries are chunk boundaries too. To avoid stacking an extra
 * device-level gap on top of the model's own pause at each period, this
 * player keeps ONE persistent `MODE_STREAM` AudioTrack for the whole reply:
 * every subsequent chunk is appended to the same track and played with no
 * re-init, so the only silence between two sentences is the natural pause the
 * model itself produced. [play] appends; [awaitCompletion] waits for all
 * written frames to be consumed.
 *
 * Every AudioTrack call is guarded: a stopped/released track raises
 * IllegalStateException, and this layer must never leak that out of the
 * pipeline where it would crash the app.
 */
class AudioPlayer(
    private val sampleRate: Int = 24000,
    private val onFinished: () -> Unit = {}
) {

    private var track: AudioTrack? = null
    private var paused: Boolean = false

    /** Total bytes appended this reply; the completion check compares the
     *  playback head against this. Reset on [stop]. */
    private var totalWrittenBytes: Long = 0L
    private val active = AtomicBoolean(false)

    @Synchronized
    fun play(pcm: FloatArray) {
        try {
            val bytes = FloatArrayToPcm16(pcm)
            if (bytes.isEmpty()) { onFinished(); return }
            val firstOfReply = !active.get()
            val t0 = System.nanoTime()
            var t = ensureTrack()
            // Start the mixer BEFORE the first write. A blocking write() on a
            // MODE_STREAM track that is not yet PLAYING hangs forever once its
            // fixed-size buffer fills (nothing drains it), so a first sentence
            // longer than the buffer would stall the whole reply and no audio
            // would ever be heard. Starting the track first also lowers
            // time-to-first-audio: the head is already consuming as data lands.
            if (!paused && t.playState != AudioTrack.PLAYSTATE_PLAYING) {
                t.play()
            }
            var written = writeBytes(t, bytes)
            if (written <= 0) {
                // Track was stopped/released under us; rebuild once and retry.
                releaseTrack()
                t = ensureTrack()
                if (!paused && t.playState != AudioTrack.PLAYSTATE_PLAYING) {
                    t.play()
                }
                written = writeBytes(t, bytes)
            }
            if (written <= 0) { onFinished(); return }
            totalWrittenBytes += written
            if (firstOfReply) {
                val tookMs = (System.nanoTime() - t0) / 1_000_000
                Log.i("KOKORO", "AudioTrack playback started after ${tookMs}ms (first chunk, ${bytes.size / 2} samples)")
            }
            active.set(true)
        } catch (e: Exception) {
            // Preserve the real reason for diagnosis; a mid-playback track
            // failure must not crash the pipeline.
            Log.e("KOKORO", "AudioTrack play failed", e)
            releaseTrack()
            active.set(false)
            onFinished()
        }
    }

    /** True when this reply's first chunk has been handed to the hardware. */
    fun hasStarted(): Boolean = active.get()

    @Synchronized
    fun pause() {
        if (paused) return
        val t = track ?: return
        try {
            if (t.playState == AudioTrack.PLAYSTATE_PLAYING) {
                t.pause()
                paused = true
            }
        } catch (e: Exception) {
            Log.e("KOKORO", "AudioTrack pause failed", e)
        }
    }

    @Synchronized
    fun resume() {
        if (!paused) return
        val t = track ?: return
        try {
            t.play()
            paused = false
        } catch (e: Exception) {
            Log.e("KOKORO", "AudioTrack resume failed", e)
        }
    }

    @Synchronized
    fun stop() {
        releaseTrack()
        paused = false
        totalWrittenBytes = 0L
        active.set(false)
    }

    /** Get (creating lazily) the single long-lived stream track for a reply. */
    private fun ensureTrack(): AudioTrack {
        track?.let { return it }
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        // ~600 ms of mono PCM16 headroom (was ~300 ms) so consecutive chunks
        // can be queued without the DAC ever underrunning while the next
        // chunk synthesizes on-device.
        val capacity = maxOf(minBuf * 2, (sampleRate * 2 * 6) / 10)
        val newTrack = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(sampleRate)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(capacity)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        track = newTrack
        return newTrack
    }

    private fun writeBytes(t: AudioTrack, bytes: ByteArray): Int =
        try {
            t.write(bytes, 0, bytes.size)
        } catch (e: IllegalStateException) {
            -1
        }

    @Synchronized
    private fun releaseTrack() {
        val t = track
        track = null
        if (t == null) return
        try { t.stop() } catch (_: Exception) {}
        try { t.release() } catch (_: Exception) {}
    }

    /**
     * Block until all frames appended so far have been consumed (or [stop] is
     * called). Called ONCE at the end of a reply: between chunks the writer
     * must keep streaming into the same track without awaiting, so playback is
     * gapless and the track is never stopped/restarted at a sentence edge.
     */
    fun drain() {
        var lastHeadBytes = -1L
        var stalls = 0
        while (active.get()) {
            val done = synchronized(this) {
                if (paused) return@synchronized false
                val t = track ?: return@synchronized true
                if (totalWrittenBytes <= 0) return@synchronized true
                val headBytes = try { t.playbackHeadPosition * 2L } catch (_: Exception) { -1L }
                val state = try { t.playState } catch (_: Exception) { AudioTrack.PLAYSTATE_STOPPED }
                val drained = headBytes >= totalWrittenBytes - 120L  // within ~60 ms of the tail
                if (drained || state == AudioTrack.PLAYSTATE_STOPPED) {
                    true
                } else if (headBytes == lastHeadBytes) {
                    // Head frozen well before the end while not paused: the
                    // track drained (position stalls at the last consumed
                    // frame); don't wait forever.
                    stalls++
                    stalls > 40
                } else {
                    stalls = 0
                    false
                }.also { lastHeadBytes = headBytes }
            }
            if (done) {
                active.set(false)
                break
            }
            Thread.sleep(16)
        }
        onFinished()
    }

    fun isActive(): Boolean = active.get()
    fun isPaused(): Boolean = paused

    /** Total PCM bytes handed to the track this reply (diagnostics). */
    fun writtenBytes(): Long = totalWrittenBytes

    private fun FloatArrayToPcm16(input: FloatArray): ByteArray {
        val out = ByteArray(input.size * 2)
        for (i in input.indices) {
            val s = (input[i] * 32767f).coerceIn(-32768f, 32767f).toInt()
            out[i * 2] = (s and 0xFF).toByte()
            out[i * 2 + 1] = ((s shr 8) and 0xFF).toByte()
        }
        return out
    }
}