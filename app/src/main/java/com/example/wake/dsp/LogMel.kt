package com.example.wake.dsp

import kotlin.math.PI
import kotlin.math.cos

/**
 * Parameters of the acoustic front-end.
 *
 * These must match whatever trained the classifier: a model trained on 25 ms /
 * 10 ms / 32-band features will not work with anything else. [LogMel] therefore
 * takes them explicitly instead of hard-coding a guess, and
 * `assets/wake/wake.json` carries the same values once a model is added.
 */
data class LogMelConfig(
    val sampleRate: Int = 16_000,
    /** Analysis window. */
    val windowMs: Int = 25,
    /** Frame step. */
    val hopMs: Int = 10,
    val nMels: Int = 32,
    val fMinHz: Float = 20f,
    val fMaxHz: Float = 7_600f,
    /** Energy floor before the log, keeping silence finite. */
    val energyFloor: Float = 1e-8f
)

/**
 * Streaming log-mel front-end: 16-bit mono PCM in, one log-mel frame per hop.
 *
 * Everything is computed locally with plain arithmetic — no model, no native
 * library, no allocation per frame. Frames overlap and the tail of the last
 * window is retained between calls, so audio can be pushed in arbitrary chunks
 * (a real `AudioRecord` read is 1280 samples, not a whole second).
 *
 * [process] hands the callback a reused buffer; a consumer that keeps frames
 * must copy them.
 */
class LogMel(val config: LogMelConfig = LogMelConfig()) {

    val frameLength: Int = config.sampleRate * config.windowMs / 1000
    val hopLength: Int = config.sampleRate * config.hopMs / 1000
    val nMels: Int = config.nMels

    private val nFft: Int = nextPowerOfTwo(frameLength)
    private val fft = Fft(nFft)
    private val mel = MelFilterbank(
        nMels = config.nMels,
        nFft = nFft,
        sampleRate = config.sampleRate,
        fMinHz = config.fMinHz,
        fMaxHz = config.fMaxHz
    )

    // Periodic Hann window: the STFT analysis convention.
    private val window = FloatArray(frameLength) { i ->
        (0.5 - 0.5 * cos(2.0 * PI * i / frameLength)).toFloat()
    }

    private val buffer = FloatArray(frameLength)
    private val re = FloatArray(nFft)
    private val im = FloatArray(nFft)
    private val power = FloatArray(nFft / 2 + 1)
    private val melEnergy = FloatArray(config.nMels)
    private val frameOut = FloatArray(config.nMels)

    private var filled = 0

    /** Number of frames emitted since construction or the last [reset]. */
    var frameIndex: Long = 0
        private set

    init {
        require(frameLength > 0 && hopLength > 0) { "windowMs and hopMs must be positive" }
        require(hopLength <= frameLength) {
            "hop (${hopLength}) must not exceed window ($frameLength)"
        }
        require(config.fMaxHz <= config.sampleRate / 2f) { "fMaxHz must not exceed Nyquist" }
    }

    fun reset() {
        filled = 0
        frameIndex = 0
    }

    /**
     * Consumes [length] samples starting at [offset] (16-bit PCM), invoking
     * [onFrame] once per completed frame. Returns how many frames were emitted.
     */
    fun process(
        pcm: ShortArray,
        offset: Int = 0,
        length: Int = pcm.size,
        onFrame: (FloatArray) -> Unit
    ): Int {
        require(offset >= 0 && length >= 0 && offset + length <= pcm.size) {
            "range $offset+$length outside ${pcm.size}"
        }

        var pos = offset
        val end = offset + length
        var produced = 0

        while (pos < end) {
            val take = minOf(end - pos, frameLength - filled)
            for (i in 0 until take) {
                // 16-bit PCM -> [-1, 1). Dividing by 32768 keeps full-scale
                // negative samples at exactly -1.0 instead of overflowing.
                buffer[filled + i] = pcm[pos + i] / 32_768f
            }
            filled += take
            pos += take

            if (filled == frameLength) {
                computeFrame(buffer)
                frameIndex++
                onFrame(frameOut)
                produced++
                // Slide by one hop; the retained tail becomes the next overlap.
                System.arraycopy(buffer, hopLength, buffer, 0, frameLength - hopLength)
                filled = frameLength - hopLength
            }
        }
        return produced
    }

    /** Computes the log-mel frame for one exact-length window (tests, offline analysis). */
    fun frameFor(samples: FloatArray): FloatArray {
        require(samples.size == frameLength) { "expected $frameLength samples, got ${samples.size}" }
        computeFrame(samples)
        return frameOut.copyOf()
    }

    private fun computeFrame(input: FloatArray) {
        java.util.Arrays.fill(re, 0f)
        java.util.Arrays.fill(im, 0f)
        for (i in 0 until frameLength) re[i] = input[i] * window[i]
        fft.forward(re, im)

        // One-sided power spectrum, scaled by N so levels do not grow with
        // the transform size.
        val scale = 1f / nFft
        for (k in 0..nFft / 2) {
            power[k] = (re[k] * re[k] + im[k] * im[k]) * scale
        }

        mel.apply(power, melEnergy)
        for (m in 0 until nMels) {
            frameOut[m] = MelFilterbank.logWithFloor(melEnergy[m], config.energyFloor)
        }
    }

    private companion object {
        fun nextPowerOfTwo(n: Int): Int {
            var p = 1
            while (p < n) p = p shl 1
            return p
        }
    }
}
