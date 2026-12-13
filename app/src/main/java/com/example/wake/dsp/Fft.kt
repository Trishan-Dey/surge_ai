package com.example.wake.dsp

import kotlin.math.cos
import kotlin.math.sin

/**
 * In-place radix-2 Cooley-Tukey FFT for a fixed power-of-two size.
 *
 * Written by hand rather than pulled in as a dependency: the wake-word
 * front-end needs exactly one transform size, no inverse, and no allocation
 * per frame, which is a poor match for a general FFT library.
 *
 * Tables (bit-reversal permutation, twiddles) are computed once at
 * construction so [forward] allocates nothing.
 */
internal class Fft(val size: Int) {

    private val levels: Int
    private val cosTable: FloatArray
    private val sinTable: FloatArray
    private val reverse: IntArray

    init {
        require(size > 1 && (size and (size - 1)) == 0) { "FFT size must be a power of two, was $size" }
        var bits = 0
        while ((1 shl bits) < size) bits++
        levels = bits

        cosTable = FloatArray(size / 2) { i -> cos(TWO_PI * i / size).toFloat() }
        sinTable = FloatArray(size / 2) { i -> sin(TWO_PI * i / size).toFloat() }

        reverse = IntArray(size) { value ->
            var x = value
            var r = 0
            repeat(levels) {
                r = (r shl 1) or (x and 1)
                x = x shr 1
            }
            r
        }
    }

    /** Forward transform, in place. Both arrays must be [size] long. */
    fun forward(re: FloatArray, im: FloatArray) {
        require(re.size == size && im.size == size) {
            "expected arrays of length $size, got ${re.size}/${im.size}"
        }

        for (i in 0 until size) {
            val j = reverse[i]
            if (j > i) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }

        var len = 2
        while (len <= size) {
            val half = len shr 1
            val step = size / len
            var block = 0
            while (block < size) {
                for (k in 0 until half) {
                    val t = k * step
                    val wr = cosTable[t]
                    val wi = -sinTable[t]
                    val a = block + k
                    val b = a + half
                    val xr = re[b] * wr - im[b] * wi
                    val xi = re[b] * wi + im[b] * wr
                    re[b] = re[a] - xr
                    im[b] = im[a] - xi
                    re[a] += xr
                    im[a] += xi
                }
                block += len
            }
            len = len shl 1
        }
    }

    private companion object {
        const val TWO_PI = 2.0 * Math.PI
    }
}
