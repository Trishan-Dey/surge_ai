package com.example.wake

import com.example.wake.dsp.LogMelConfig
import org.json.JSONObject

/**
 * Stage 2A: the wake-model contract.
 *
 * Everything here is deliberately explicit and versioned, because the Android
 * front-end and the Python trainer must agree exactly. A silent mismatch (an
 * off-by-one in frame count, a different normalisation, channels-first vs
 * channels-last) produces a model that runs without error and simply never
 * fires — the worst possible failure mode. So the manifest states the shapes
 * and the parser *validates* them against the feature spec instead of trusting
 * them.
 *
 * Contract `wake-lm-v1`:
 *  - audio:   16 kHz, mono, signed 16-bit PCM, reads of [WakeAudioSpec.chunkSamples]
 *  - features: log-mel, power spectrum, natural log with floor
 *  - stacking: [framesPerStack] consecutive frames, emitted every [strideFrames]
 *  - norm:     per-band mean/std across the stack (CMVN), epsilon [cmvnEpsilon]
 *  - tensor:   float32 [1, 1, nMels, framesPerStack], band-major, frame-minor
 *  - output:   float32 [1, 1] sigmoid probability of the phrase in this stack
 */
object WakeContract {
    /** Bumped when the *manifest* schema changes incompatibly. */
    const val FORMAT = 2

    /** Bumped when the *feature/tensor* definition changes incompatibly. */
    const val CONTRACT_VERSION = "wake-lm-v1"

    const val SUPPORTED_SAMPLE_RATE = 16_000
}

data class WakeAudioSpec(
    val sampleRate: Int = WakeContract.SUPPORTED_SAMPLE_RATE,
    /** Size of one microphone read, i.e. the streaming granularity. */
    val chunkSamples: Int = 1_280
)

data class WakeFeatureSpec(
    val windowMs: Int = 25,
    val hopMs: Int = 10,
    val nMels: Int = 32,
    val fMinHz: Float = 20f,
    val fMaxHz: Float = 7_600f,
    val logFloor: Float = 1e-8f,
    /** Context in frames: 32 frames x 10 ms = 320 ms of audio per inference. */
    val framesPerStack: Int = 32,
    /** Emit a stack every N frames: 8 frames = 80 ms between inferences. */
    val strideFrames: Int = 8,
    val cmvnEpsilon: Float = 1e-5f
) {
    fun toLogMelConfig(sampleRate: Int) = LogMelConfig(
        sampleRate = sampleRate,
        windowMs = windowMs,
        hopMs = hopMs,
        nMels = nMels,
        fMinHz = fMinHz,
        fMaxHz = fMaxHz,
        energyFloor = logFloor
    )

    /** Flat element count of one input tensor. */
    val tensorElements: Int get() = nMels * framesPerStack

    /** Analysis window in samples. */
    fun frameLength(sampleRate: Int): Int = sampleRate * windowMs / 1000

    /** Frame hop in samples. */
    fun hopLength(sampleRate: Int): Int = sampleRate * hopMs / 1000
}

data class WakeModelSpec(
    val file: String,
    val inputName: String,
    val outputName: String,
    val inputShape: List<Int>,
    val outputShape: List<Int>,
    /** SHA-256 of the model file, verified before it is loaded. */
    val sha256: String,
    val opset: Int
)

data class WakeDetectionSpec(
    /** Minimum score for a stack to count as a candidate. */
    val threshold: Float = 0.5f,
    /** Consecutive candidate stacks required before firing (smoothing). */
    val smoothingWindow: Int = 3,
    /** Hard block on re-firing, on top of WakeCoordinator's cooldown. */
    val refractoryMs: Long = 1_500L
)

data class WakeProvenance(
    val trainedAt: String = "",
    val trainer: String = "",
    val dataSources: List<String> = emptyList(),
    val notes: String = ""
)

data class WakeModelManifest(
    val format: Int,
    val contractVersion: String,
    val phrase: String,
    val license: String,
    val provenance: WakeProvenance,
    val audio: WakeAudioSpec,
    val features: WakeFeatureSpec,
    val model: WakeModelSpec,
    val detection: WakeDetectionSpec
) {
    /** One line for Settings, never inventing facts the manifest does not state. */
    fun summary(): String = buildString {
        append(phrase)
        append(" · ").append(contractVersion)
        append(" · ").append(license)
        if (provenance.trainedAt.isNotBlank()) append(" · trained ").append(provenance.trainedAt)
    }
}

sealed interface WakeParse {
    data class Ok(val manifest: WakeModelManifest) : WakeParse
    data class Invalid(val reason: String) : WakeParse
}

/**
 * Strict manifest parser.
 *
 * Rejects rather than repairs. A manifest that claims a tensor shape the
 * feature extractor cannot produce, an unsupported sample rate, or a missing
 * checksum is an error the caller must surface — quietly guessing would make
 * "the model is installed" a lie.
 */
object WakeManifestParser {

    fun parse(text: String): WakeParse = runCatching { parseOrThrow(text) }
        .fold({ WakeParse.Ok(it) }, { WakeParse.Invalid(it.message ?: it::class.java.simpleName) })

    private fun parseOrThrow(text: String): WakeModelManifest {
        val json = JSONObject(text)

        val format = json.optInt("format", -1)
        require(format == WakeContract.FORMAT) {
            "Unsupported manifest format $format (this build reads format ${WakeContract.FORMAT})"
        }

        val contract = json.optString("contractVersion")
        require(contract == WakeContract.CONTRACT_VERSION) {
            "Unsupported feature contract \"$contract\" (this build implements \"${WakeContract.CONTRACT_VERSION}\")"
        }

        val audio = json.optJSONObject("audio")
        val audioSpec = WakeAudioSpec(
            sampleRate = audio?.optInt("sampleRate", 0) ?: 0,
            chunkSamples = audio?.optInt("chunkSamples", 0) ?: 0
        )
        require(audioSpec.sampleRate == WakeContract.SUPPORTED_SAMPLE_RATE) {
            "sampleRate ${audioSpec.sampleRate} unsupported; ${WakeContract.SUPPORTED_SAMPLE_RATE} is required"
        }
        require(audioSpec.chunkSamples > 0) { "audio.chunkSamples must be positive" }

        val f = json.optJSONObject("features") ?: error("missing features block")
        val features = WakeFeatureSpec(
            windowMs = f.optInt("windowMs", 25),
            hopMs = f.optInt("hopMs", 10),
            nMels = f.optInt("nMels", 32),
            fMinHz = f.optDouble("fMinHz", 20.0).toFloat(),
            fMaxHz = f.optDouble("fMaxHz", 7_600.0).toFloat(),
            logFloor = f.optDouble("logFloor", 1e-8).toFloat(),
            framesPerStack = f.optInt("framesPerStack", 32),
            strideFrames = f.optInt("strideFrames", 8),
            cmvnEpsilon = f.optDouble("cmvnEpsilon", 1e-5).toFloat()
        )
        require(features.framesPerStack > 0 && features.nMels > 0) {
            "features.framesPerStack and features.nMels must be positive"
        }
        require(features.strideFrames in 1..features.framesPerStack) {
            "features.strideFrames must be within 1..${features.framesPerStack}"
        }
        require(features.fMaxHz > features.fMinHz) { "features.fMaxHz must exceed fMinHz" }
        require(features.fMaxHz <= audioSpec.sampleRate / 2f) {
            "features.fMaxHz ${features.fMaxHz} exceeds Nyquist ${audioSpec.sampleRate / 2f}"
        }

        val m = json.optJSONObject("model") ?: error("missing model block")
        val model = WakeModelSpec(
            file = m.optString("file"),
            inputName = m.optString("inputName", "input"),
            outputName = m.optString("outputName", "score"),
            inputShape = m.optJSONArray("inputShape")?.let { array ->
                List(array.length()) { array.getInt(it) }
            } ?: emptyList(),
            outputShape = m.optJSONArray("outputShape")?.let { array ->
                List(array.length()) { array.getInt(it) }
            } ?: emptyList(),
            sha256 = m.optString("sha256").lowercase(),
            opset = m.optInt("opset", 17)
        )
        require(model.file.isNotBlank()) { "model.file is required" }
        require(model.inputName.isNotBlank() && model.outputName.isNotBlank()) {
            "model.inputName and model.outputName are required"
        }
        require(model.inputShape == expectedInputShape(features)) {
            "model.inputShape ${model.inputShape} does not match contract ${expectedInputShape(features)}"
        }
        require(model.outputShape == listOf(1, 1)) {
            "model.outputShape ${model.outputShape} must be [1, 1]"
        }
        require(model.sha256.matches(Regex("[0-9a-f]{64}"))) {
            "model.sha256 must be 64 lowercase hex characters"
        }
        require(model.opset in 7..21) { "model.opset ${model.opset} is not supported" }

        val d = json.optJSONObject("detection")
        val detection = WakeDetectionSpec(
            threshold = d?.optDouble("threshold", 0.5)?.toFloat() ?: 0.5f,
            smoothingWindow = d?.optInt("smoothingWindow", 3) ?: 3,
            refractoryMs = d?.optLong("refractoryMs", 1_500L) ?: 1_500L
        )
        require(detection.threshold > 0f && detection.threshold < 1f) {
            "detection.threshold must be between 0 and 1 exclusive"
        }
        require(detection.smoothingWindow in 1..20) {
            "detection.smoothingWindow must be within 1..20"
        }
        require(detection.refractoryMs in 0..60_000) {
            "detection.refractoryMs must be within 0..60000"
        }

        val p = json.optJSONObject("provenance")
        val provenance = WakeProvenance(
            trainedAt = p?.optString("trainedAt").orEmpty(),
            trainer = p?.optString("trainer").orEmpty(),
            dataSources = p?.optJSONArray("dataSources")?.let { array ->
                List(array.length()) { array.getString(it) }
            } ?: emptyList(),
            notes = p?.optString("notes").orEmpty()
        )

        return WakeModelManifest(
            format = format,
            contractVersion = contract,
            phrase = json.optString("phrase").ifBlank { "hey surge" },
            license = json.optString("license").ifBlank { "unspecified" },
            provenance = provenance,
            audio = audioSpec,
            features = features,
            model = model,
            detection = detection
        )
    }

    /** `[1, 1, nMels, framesPerStack]` — the one shape this contract ever means. */
    fun expectedInputShape(features: WakeFeatureSpec): List<Int> =
        listOf(1, 1, features.nMels, features.framesPerStack)
}
