package com.example.voice.neural

import android.util.Log
import java.io.File

/**
 * Disk cache for synthesized neural speech, keyed by
 * [EdgeProtocol.cacheKey] (voice + delivery + text).
 *
 * Deliberately separate from synthesis and playback: a cache hit never touches
 * the network, and the player never needs to know where the bytes came from.
 * The cache lives in `cacheDir`, so Android may clear it at any time — that is
 * treated as a miss, never an error.
 */
class NeuralAudioCache(
    context: android.content.Context,
    private val dir: File = File(context.cacheDir, "neural_tts"),
    private val maxBytes: Long = DEFAULT_MAX_BYTES
) {

    fun get(key: String): File? {
        return try {
            val file = File(dir, "$key.mp3")
            if (file.exists() && file.length() > 0) {
                file.setLastModified(System.currentTimeMillis())
                file
            } else null
        } catch (t: Throwable) {
            Log.w(TAG, "Cache lookup failed", t)
            null
        }
    }

    /** Writes [bytes] under [key]; returns the cached file, or null on failure. */
    fun put(key: String, bytes: ByteArray): File? {
        if (bytes.isEmpty()) return null
        return try {
            if (!dir.exists() && !dir.mkdirs()) return null
            val target = File(dir, "$key.mp3")
            val temp = File(dir, "$key.tmp")
            temp.writeBytes(bytes)
            if (target.exists()) target.delete()
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
            prune()
            target
        } catch (t: Throwable) {
            Log.w(TAG, "Cache write failed", t)
            null
        }
    }

    /** Oldest-first eviction until the cache is back under [maxBytes]. */
    fun prune() {
        try {
            if (!dir.exists()) return
            val files = dir.listFiles()?.filter { it.isFile } ?: return
            var total = files.sumOf { it.length() }
            if (total <= maxBytes) return
            files.sortedBy { it.lastModified() }.forEach { file ->
                if (total <= maxBytes) return
                val length = file.length()
                if (file.delete()) total -= length
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Cache prune failed", t)
        }
    }

    fun sizeBytes(): Long = try {
        dir.listFiles()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L
    } catch (t: Throwable) {
        0L
    }

    fun clear() {
        try {
            dir.listFiles()?.forEach { it.delete() }
        } catch (t: Throwable) {
            Log.w(TAG, "Cache clear failed", t)
        }
    }

    companion object {
        private const val TAG = "SurgeNeuralTts"

        /** ~4 minutes of 48 kbps audio; comfortable, and cheap to rebuild. */
        const val DEFAULT_MAX_BYTES: Long = 12L * 1024 * 1024
    }
}
