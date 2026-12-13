package com.example.wake.dsp

import com.example.wake.audio.PcmFramer
import com.example.wake.audio.WakeAudioFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.sin

/**
 * Tests for the offline acoustic front-end.
 *
 * The FFT is cross-checked against a naive DFT written independently in this
 * file, so a bug in the twiddle factors cannot hide: the two implementations
 * have no code in common. Everything else is an invariant that must hold for
 * any correct log-mel (silence is flat and finite, a tone lands in the band
 * containing its frequency, chunking does not change the result).
 */
class WakeDspTest {

    // ---------------------------------------------------------------- FFT

    @Test
    fun fftMatchesNaiveDft() {
        val size = 64
        val fft = Fft(size)
        val signal = FloatArray(size) { i -> sin(0.37f * i) + 0.5f * sin(1.9f * i) + 0.1f * i / size }

        val re = signal.copyOf()
        val im = FloatArray(size)
        fft.forward(re, im)

        val naiveRe = FloatArray(size)
        val naiveIm = FloatArray(size)
        for (k in 0 until size) {
            var sr = 0.0
            var si = 0.0
            for (n in 0 until size) {
                val angle = -2.0 * PI * k * n / size
                sr += signal[n] * kotlin.math.cos(angle)
                si += signal[n] * sin(angle)
            }
            naiveRe[k] = sr.toFloat()
            naiveIm[k] = si.toFloat()
        }

        for (k in 0 until size) {
            val got = kotlin.math.hypot(re[k], im[k])
            val want = kotlin.math.hypot(naiveRe[k], naiveIm[k])
            val tolerance = 1e-3f * maxOf(1f, want)
            assertTrue(
                "bin $k: fft=$got naive=$want",
                abs(got - want) <= tolerance
            )
        }
    }

    // ------------------------------------------------------- mel filterbank

    @Test
    fun melCentresIncreaseAndStayInBand() {
        val bank = MelFilterbank(nMels = 32, nFft = 512, sampleRate = 16_000, fMinHz = 20f, fMaxHz = 7_600f)
        for (m in 1 until bank.nMels) {
            assertTrue(
                "band centres must increase: ${bank.centerHz[m - 1]} -> ${bank.centerHz[m]}",
                bank.centerHz[m] > bank.centerHz[m - 1]
            )
        }
        assertTrue(bank.centerHz.first() > 20f)
        assertTrue(bank.centerHz.last() < 7_600f)
    }

    @Test
    fun everyFilterHasPositiveWeight() {
        val bank = MelFilterbank(nMels = 32, nFft = 512, sampleRate = 16_000, fMinHz = 20f, fMaxHz = 7_600f)
        val impulse = FloatArray(bank.binCount) { 1f }
        val out = FloatArray(bank.nMels)
        bank.apply(impulse, out)
        for (m in 0 until bank.nMels) {
            assertTrue("filter $m has no energy", out[m] > 0f)
        }
    }

    // -------------------------------------------------------------- log-mel

    @Test
    fun toneLandsInTheBandContainingItsFrequency() {
        val front = LogMel()
        val hz = 1_000f
        val samples = FloatArray(front.frameLength) { i ->
            sin(2.0 * PI * hz * i / front.config.sampleRate).toFloat()
        }

        val frame = front.frameFor(samples)
        val peak = frame.indices.maxBy { frame[it] }

        // Independent expectation: the band whose centre sits closest to 1 kHz.
        val bank = MelFilterbank(
            nMels = front.nMels, nFft = 512, sampleRate = 16_000, fMinHz = 20f, fMaxHz = 7_600f
        )
        var expected = 0
        for (m in bank.centerHz.indices) {
            if (abs(bank.centerHz[m] - hz) < abs(bank.centerHz[expected] - hz)) expected = m
        }

        // A Hann-windowed tone spreads across neighbouring bands; one band of
        // slack is the honest tolerance here.
        assertTrue(
            "peak band $peak (${bank.centerHz[peak]}Hz) should be near band $expected (${bank.centerHz[expected]}Hz)",
            abs(peak - expected) <= 1
        )
    }

    @Test
    fun silenceIsFiniteAndFlat() {
        val front = LogMel()
        val frame = front.frameFor(FloatArray(front.frameLength))
        val expected = ln(front.config.energyFloor)
        for (m in frame.indices) {
            assertTrue("frame[$m]=${frame[m]} is not finite", frame[m].isFinite())
            assertEquals("frame[$m]", expected, frame[m], 1e-4f)
        }
    }

    @Test
    fun chunkingDoesNotChangeFrames() {
        val audio = testSignal(seconds = 1.0)

        val whole = collectChunks(audio, chunkSizes = intArrayOf(audio.size))
        val chopped = collectChunks(audio, chunkSizes = intArrayOf(1, 7, 160, 1280, 4096, 333))

        assertEquals("frame count differs", whole.size, chopped.size)
        for (f in whole.indices) {
            for (m in whole[f].indices) {
                assertEquals("frame $f band $m", whole[f][m], chopped[f][m], 0f)
            }
        }
    }

    @Test
    fun frameCountFollowsHop() {
        val front = LogMel()
        val audio = testSignal(seconds = 1.0)
        var frames = 0
        front.process(audio) { frames++ }
        // (16000 - 400) / 160 + 1 = 98 overlapping frames in one second.
        assertEquals(98, frames)
        assertEquals(98L, front.frameIndex)
    }

    @Test
    fun resetRestartsState() {
        val front = LogMel()
        front.process(testSignal(seconds = 0.5)) { }
        val before = front.frameIndex
        front.reset()
        assertEquals(0L, front.frameIndex)
        assertTrue(before > 0)
    }

    // ------------------------------------------------------------- framing

    @Test
    fun framerEmitExactReadsFromOddChunks() {
        val framer = PcmFramer()
        val frameSize = WakeAudioFormat.SAMPLE_COUNT_PER_READ
        val frames = mutableListOf<ShortArray>()
        val total = frameSize * 3 + 17

        var written = 0
        for (chunk in intArrayOf(11, 1, 2047, 512, 4096)) {
            val remaining = total - written
            if (remaining <= 0) break
            val size = minOf(chunk, remaining)
            val block = ShortArray(size) { i -> (written + i).toShort() }
            framer.push(block) { frames += it }
            written += size
        }

        assertEquals(3, frames.size)
        assertEquals(frameSize, frames[0].size)
        // Content must be contiguous and in order.
        for ((index, frame) in frames.withIndex()) {
            for (i in 0 until frameSize) {
                assertEquals(
                    "frame $index sample $i",
                    (index * frameSize + i).toShort(),
                    frame[i]
                )
            }
        }
        assertEquals(total - 3 * frameSize, framer.partialCount)
    }

    // ----------------------------------------------------------- benchmark

    /**
     * Not a pass/fail performance test in the usual sense: it prints what the
     * front-end actually costs on this JVM and asserts only a loose floor so a
     * regression of an order of magnitude fails the build. Device numbers must
     * be measured on a device.
     */
    @Test
    fun benchmarkFrontEndThroughput() {
        val front = LogMel()
        val audio = testSignal(seconds = 10.0)

        // Warm-up: JIT, class loading, table construction.
        front.process(testSignal(seconds = 2.0)) { }
        front.reset()

        var frames = 0
        val start = System.nanoTime()
        front.process(audio) { frames++ }
        val elapsedNs = System.nanoTime() - start

        val audioSeconds = audio.size.toDouble() / front.config.sampleRate
        val usPerFrame = elapsedNs / 1000.0 / frames
        val realtimeFactor = audioSeconds / (elapsedNs / 1e9)

        println(
            "FRONTEND_BENCH frames=$frames audio_s=%.2f total_ms=%.1f us_per_frame=%.1f realtime_x=%.1f"
                .format(audioSeconds, elapsedNs / 1e6, usPerFrame, realtimeFactor)
        )

        assertTrue("front-end slower than 5x realtime: ${realtimeFactor}x", realtimeFactor > 5.0)
    }

    // ------------------------------------------------------------- helpers

    private fun testSignal(seconds: Double): ShortArray {
        val rate = 16_000
        val n = (seconds * rate).toInt()
        return ShortArray(n) { i ->
            val t = i.toDouble() / rate
            val tone = sin(2.0 * PI * 440.0 * t) * 0.3 + sin(2.0 * PI * 1_200.0 * t) * 0.15
            val noise = ((i * 37) % 101 - 50) / 500.0
            ((tone + noise) * 12_000).toInt().coerceIn(-32_768, 32_767).toShort()
        }
    }

    private fun collectChunks(audio: ShortArray, chunkSizes: IntArray): List<FloatArray> {
        val front = LogMel()
        val frames = mutableListOf<FloatArray>()
        var pos = 0
        var index = 0
        while (pos < audio.size) {
            val size = minOf(chunkSizes[index % chunkSizes.size], audio.size - pos)
            front.process(audio, pos, size) { frames += it.copyOf() }
            pos += size
            index++
        }
        return frames
    }
}
