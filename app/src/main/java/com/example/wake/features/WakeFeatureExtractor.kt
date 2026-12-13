package com.example.wake

/**
 * Streaming feature extraction matching contract `wake-lm-v1`.
 *
 * Pipeline: 16-bit PCM -> [com.example.wake.dsp.LogMel] (25 ms / 10 ms, 32
 * bands) -> ring buffer of the last N frames -> per-band CMVN across the stack
 * -> one float tensor laid out band-major, frame-minor (`[1, 1, nMels, frames]`).
 *
 * CMVN per band is what makes the model gain-invariant: a quiet room and a loud
 * one differ by roughly a constant in log-mel space, and subtracting each
 * band's own mean removes it. That is also why the trainer must use exactly
 * this normalisation — see `features.py`.
 *
 * [push] hands the callback a reused buffer; copy if you keep it.
 */
class WakeFeatureExtractor(
    private val features: WakeFeatureSpec = WakeFeatureSpec(),
    private val sampleRate: Int = WakeContract.SUPPORTED_SAMPLE_RATE
) {

    private val logMel = com.example.wake.dsp.LogMel(features.toLogMelConfig(sampleRate))
    private val nMels = features.nMels
    private val framesPerStack = features.framesPerStack
    private val stride = features.strideFrames

    /** Ring of log-mel frames, oldest at [ringHead]. */
    private val ring = FloatArray(framesPerStack * nMels)
    private var ringHead = 0
    private var ringCount = 0
    private var sinceLastStack = 0

    private val tensor = FloatArray(features.tensorElements)
    private val scratch = FloatArray(framesPerStack)

    /** Tensors emitted since construction or the last [reset]. */
    var stackIndex: Long = 0
        private set

    /** Samples of audio consumed since construction or the last [reset]. */
    var consumedSamples: Long = 0
        private set

    /** Frames currently buffered (saturates at [features.framesPerStack]). */
    val bufferedFrames: Int get() = ringCount

    fun reset() {
        logMel.reset()
        ringHead = 0
        ringCount = 0
        sinceLastStack = 0
        stackIndex = 0
        consumedSamples = 0
    }

    /**
     * Feeds PCM and calls [onTensor] for each completed stack. Returns how many
     * stacks were produced.
     */
    fun push(
        pcm: ShortArray,
        offset: Int = 0,
        length: Int = pcm.size,
        onTensor: (FloatArray) -> Unit
    ): Int {
        consumedSamples += length
        var produced = 0

        logMel.process(pcm, offset, length) { frame ->
            appendFrame(frame)
            sinceLastStack++
            if (ringCount == framesPerStack && sinceLastStack >= stride) {
                sinceLastStack = 0
                buildTensor()
                stackIndex++
                onTensor(tensor)
                produced++
            }
        }
        return produced
    }

    private fun appendFrame(frame: FloatArray) {
        val slot = ringHead
        for (m in 0 until nMels) ring[slot * nMels + m] = frame[m]
        ringHead = (ringHead + 1) % framesPerStack
        if (ringCount < framesPerStack) ringCount++
    }

    private fun buildTensor() {
        // Ring is full here, so ringHead is the oldest frame.
        for (m in 0 until nMels) {
            var mean = 0.0
            for (t in 0 until framesPerStack) {
                val value = ring[((ringHead + t) % framesPerStack) * nMels + m]
                scratch[t] = value
                mean += value
            }
            mean /= framesPerStack

            var variance = 0.0
            for (t in 0 until framesPerStack) {
                val d = scratch[t] - mean
                variance += d * d
            }
            val std = kotlin.math.sqrt((variance / framesPerStack).toFloat()).toDouble()
            // Flat (or near-flat) bands are zeroed instead of being amplified,
            // so a silent channel cannot dominate the tensor.
            val scale = if (std < features.cmvnEpsilon) 0.0 else 1.0 / std

            val base = m * framesPerStack
            for (t in 0 until framesPerStack) {
                tensor[base + t] = ((scratch[t] - mean) * scale).toFloat()
            }
        }
    }
}
