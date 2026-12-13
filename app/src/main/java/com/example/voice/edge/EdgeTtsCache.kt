package com.example.voice.edge

import java.io.File
import java.security.MessageDigest

/**
 * Small disk cache for synthesized Edge audio.
 *
 * Neural TTS is metered and network-bound; replaying a common sentence (UI
 * confirmations, "I'm listening", previews) should be instant. The cache is
 * bounded and evicts least-recently-used files. It stores only generated audio,
 * never user text.
 */
class EdgeTtsCache(
    private val directory: File,
    private val maxBytes: Long = 24L * 1024L * 1024L
) {
    private val lock = Any()

    init {
        runCatching { directory.mkdirs() }
    }

    fun key(
        text: String,
        voice: String,
        speed: Float,
        pitch: Float,
        volume: Float
    ): String {
        val payload = "$voice|$speed|$pitch|$volume|$text"
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(payload.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun get(key: String): ByteArray? = synchronized(lock) {
        val file = fileFor(key)
        if (!file.exists()) return null
        if (file.length() == 0L) {
            file.delete()
            return null
        }
        runCatching {
            file.setLastModified(System.currentTimeMillis())
            file.readBytes()
        }.getOrNull()
    }

    fun put(key: String, audio: ByteArray) {
        if (audio.isEmpty()) return
        synchronized(lock) {
            val file = fileFor(key)
            val temp = File(directory, "${file.name}.tmp")
            runCatching {
                temp.writeBytes(audio)
                if (file.exists()) file.delete()
                temp.renameTo(file)
            }
            trim()
        }
    }

    fun sizeBytes(): Long = synchronized(lock) {
        directory.listFiles()?.sumOf { it.length() } ?: 0L
    }

    fun clear() {
        synchronized(lock) {
            directory.listFiles()?.forEach { it.delete() }
        }
    }

    private fun fileFor(key: String): File = File(directory, "$key.mp3")

    private fun trim() {
        val files = directory.listFiles()?.filter { it.isFile } ?: return
        var total = files.sumOf { it.length() }
        if (total <= maxBytes) return
        files.sortedBy { it.lastModified() }.forEach { oldest ->
            if (total <= maxBytes) return
            total -= oldest.length()
            oldest.delete()
        }
    }
}
