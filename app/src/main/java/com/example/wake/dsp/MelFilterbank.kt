package com.example.wake.dsp

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow

/**
 * Triangular mel filterbank over a one-sided power spectrum.
 *
 * This replaces the `melspectrogram.onnx` model that openWakeWord ships: a mel
 * filterbank has no learned weights at all, so computing it here removes a
 * third-party binary from the app entirely (and, with it, the unresolved
 * question of that file's licence) while producing the same kind of features.
 *
 * Filters are stored as the non-zero slice of each triangle rather than a
 * dense matrix, so applying the bank is one pass over each band's bins.
 */
class MelFilterbank(
    val nMels: Int,
    val nFft: Int,
    val sampleRate: Int,
    val fMinHz: Float,
    val fMaxHz: Float
) {

    val binCount: Int = nFft / 2 + 1

    /** Centre frequency of each band, in Hz — diagnostics and tests. */
    val centerHz: FloatArray = FloatArray(nMels)

    private val startBin = IntArray(nMels)
    private val weights = arrayOfNulls<FloatArray>(nMels)

    init {
        require(nMels > 0) { "nMels must be positive" }
        require(fMaxHz > fMinHz) { "fMaxHz (${fMaxHz}) must exceed fMinHz (${fMinHz})" }
        require(fMaxHz <= sampleRate / 2f) {
            "fMaxHz (${fMaxHz}) must not exceed Nyquist (${sampleRate / 2f})"
        }

        // nMels + 2 equally spaced points in mel space: left, centre, right of each triangle.
        val melMin = hzToMel(fMinHz)
        val melMax = hzToMel(fMaxHz)
        val points = FloatArray(nMels + 2) { i ->
            melToHz(melMin + (melMax - melMin) * i / (nMels + 1))
        }

        val binHz = sampleRate.toFloat() / nFft
        for (m in 0 until nMels) {
            val left = points[m]
            val center = points[m + 1]
            val right = points[m + 2]
            centerHz[m] = center

            val from = maxOf(0, floor(left / binHz).toInt())
            val to = minOf(binCount - 1, ceil(right / binHz).toInt())
            startBin[m] = from
            val w = FloatArray(to - from + 1)
            for (k in from..to) {
                val f = k * binHz
                w[k - from] = when {
                    f <= left || f >= right -> 0f
                    f <= center -> (f - left) / (center - left)
                    else -> (right - f) / (right - center)
                }
            }
            weights[m] = w
        }
    }

    /** Writes one energy per mel band into [out] (length >= nMels). */
    fun apply(power: FloatArray, out: FloatArray) {
        require(power.size >= binCount) { "power spectrum too short: ${power.size} < $binCount" }
        require(out.size >= nMels) { "output too short: ${out.size} < $nMels" }
        for (m in 0 until nMels) {
            val w = weights[m] ?: continue
            val base = startBin[m]
            var acc = 0f
            for (i in w.indices) acc += power[base + i] * w[i]
            out[m] = acc
        }
    }

    companion object {
        /** HTK mel scale. */
        fun hzToMel(hz: Float): Float = (2595.0 * log10(1.0 + hz / 700.0)).toFloat()

        fun melToHz(mel: Float): Float = (700.0 * (10.0.pow(mel / 2595.0) - 1.0)).toFloat()

        /** Natural log with a floor, so silence is a finite constant, not -Infinity. */
        fun logWithFloor(energy: Float, floor: Float): Float = ln(maxOf(energy, floor))
    }
}
