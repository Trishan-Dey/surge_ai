package com.example.wake

import android.content.res.AssetManager

/**
 * Locates and validates the wake-word model bundle in `assets/wake/`.
 *
 * Contract `wake-lm-v1` needs exactly two things: `wake.json` (the manifest,
 * see [WakeContract]) and the ONNX classifier it names. The mel front-end is
 * our own Kotlin code, so — unlike the abandoned openWakeWord bundle — there
 * are no third-party feature models to ship.
 *
 * Nothing here downloads, guesses, or substitutes a placeholder. A manifest
 * that fails validation is reported as invalid with the parser's reason; a
 * missing file is reported with the exact path that must be added.
 */
class WakeModelBundle(
    private val assets: AssetManager,
    private val root: String = DEFAULT_ROOT
) {

    fun lookup(): WakeBundle {
        val manifestPath = "$root/$MANIFEST"
        val text = runCatching {
            assets.open(manifestPath).bufferedReader().use { it.readText() }
        }.getOrNull() ?: return WakeBundle.Missing(listOf(manifestPath))

        return when (val parsed = WakeManifestParser.parse(text)) {
            is WakeParse.Invalid -> WakeBundle.Invalid(manifestPath, parsed.reason)
            is WakeParse.Ok -> {
                val modelPath = "$root/${parsed.manifest.model.file}"
                if (!exists(modelPath)) WakeBundle.Missing(listOf(modelPath))
                else {
                    // Verify the on-disk checksum matches the manifest before we
                    // let anyone treat this bundle as loadable.
                    val actual = sha256(modelPath)
                    if (actual == null || !actual.equals(parsed.manifest.model.sha256, ignoreCase = true)) {
                        WakeBundle.Invalid(
                            manifestPath,
                            "model sha256 mismatch: manifest=${parsed.manifest.model.sha256} actual=${actual ?: "<unreadable>"}"
                        )
                    } else {
                        WakeBundle.Found(parsed.manifest, root = root, modelPath = modelPath)
                    }
                }
            }
        }
    }

    /** Size of the model file in bytes, or -1 when it cannot be read. */
    fun modelSize(path: String): Long = runCatching {
        assets.openFd(path).use { it.length }
    }.getOrDefault(-1L)

    /** SHA-256 of the model file, or null when it cannot be read. */
    fun sha256(path: String): String? = runCatching {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        assets.open(path).use { input ->
            val buf = ByteArray(8192)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                digest.update(buf, 0, n)
            }
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    }.getOrNull()

    private fun exists(path: String): Boolean =
        runCatching { assets.open(path).use { true } }.getOrDefault(false)

    companion object {
        const val DEFAULT_ROOT = "wake"
        const val MANIFEST = "wake.json"
    }
}

sealed interface WakeBundle {
    data class Found(
        val manifest: WakeModelManifest,
        val root: String,
        val modelPath: String
    ) : WakeBundle

    /** One or more required files are absent; the paths are what to add. */
    data class Missing(val expected: List<String>) : WakeBundle

    /** `wake.json` exists but does not satisfy the contract. */
    data class Invalid(val manifestPath: String, val reason: String) : WakeBundle
}

