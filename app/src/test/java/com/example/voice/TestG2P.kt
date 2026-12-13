package com.example.voice

import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Shared setup for the JVM unit tests: loads the real lexicon asset into
 * [EnglishG2P] so the tests exercise the actual dictionary the device uses,
 * not only the rules fallback. Gradle runs local tests with the module dir
 * (app/) as the working directory, and the asset repository lives at
 * src/main/assets/tts/lexicon_us_en.txt there.
 */
object TestG2P {
    private val loaded = AtomicBoolean(false)

    fun ensureLoaded() {
        if (!loaded.compareAndSet(false, true)) return
        val f = File("src/main/assets/tts/lexicon_us_en.txt")
        if (f.isFile) {
            kotlin.runCatching { EnglishG2P.loadFrom(f.bufferedReader()) }
        }
    }
}