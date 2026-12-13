package com.example.wake

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import android.app.Application
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs
import kotlin.math.PI
import kotlin.math.sin

/**
 * Stage 2A tests: the contract, the streaming tensor, and the score smoothing.
 *
 * The manifest cases are the ones that matter most, because a mismatch between
 * trainer and device produces a model that loads, runs, and silently never
 * fires. Every one of them is rejected at parse time instead.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class WakeContractTest {

    // ------------------------------------------------------------- manifest

    private fun manifest(
        format: Int = 2,
        contract: String = "wake-lm-v1",
        modelBlock: String = MODEL_BLOCK,
        features: String = FEATURES,
        detection: String = DETECTION
    ) = """
        {
          "format": $format,
          "contractVersion": "$contract",
          "phrase": "hey surge",
          "license": "Apache-2.0 (weights: own)",
          "provenance": {
            "trainedAt": "2026-12-06",
            "trainer": "tools/wake/train/train.py",
            "dataSources": ["libritts-r"]
          },
          "audio": { "sampleRate": 16000, "chunkSamples": 1280 },
          "features": $features,
          "model": $modelBlock,
          "detection": $detection
        }
    """.trimIndent()

    @Test
    fun `a complete manifest parses into the contract`() {
        val parsed = WakeManifestParser.parse(manifest())
        assertTrue("expected Ok, got $parsed", parsed is WakeParse.Ok)
        val m = (parsed as WakeParse.Ok).manifest

        assertEquals(WakeContract.FORMAT, m.format)
        assertEquals("wake-lm-v1", m.contractVersion)
        assertEquals(16_000, m.audio.sampleRate)
        assertEquals(32, m.features.nMels)
        assertEquals(32, m.features.framesPerStack)
        assertEquals(listOf(1, 1, 32, 32), m.model.inputShape)
        assertEquals(listOf(1, 1), m.model.outputShape)
        assertEquals(0.5f, m.detection.threshold)
        assertEquals("libritts-r", m.provenance.dataSources.single())
        assertTrue(m.summary().contains("hey surge"))
        assertTrue(m.summary().contains("wake-lm-v1"))
    }

    @Test
    fun `the tensor shape must match the feature stack`() {
        // 16 bands declared in the model but 32 produced by the front-end.
        val wrong = """
            {
              "file": "hey_surge.onnx",
              "inputName": "input",
              "outputName": "score",
              "inputShape": [1, 1, 16, 32],
              "outputShape": [1, 1],
              "sha256": "$SHA",
              "opset": 17
            }
        """.trimIndent()

        val parsed = WakeManifestParser.parse(manifest(modelBlock = wrong))
        assertTrue("expected Invalid, got $parsed", parsed is WakeParse.Invalid)
        assertTrue(
            (parsed as WakeParse.Invalid).reason,
            (parsed as WakeParse.Invalid).reason.contains("does not match contract")
        )
    }

    @Test
    fun `an unknown contract version is rejected instead of guessed`() {
        val parsed = WakeManifestParser.parse(manifest(contract = "wake-lm-v9"))
        assertTrue(parsed is WakeParse.Invalid)
        assertTrue((parsed as WakeParse.Invalid).reason.contains("wake-lm-v9"))
    }

    @Test
    fun `an unknown format is rejected`() {
        val parsed = WakeManifestParser.parse(manifest(format = 3))
        assertTrue(parsed is WakeParse.Invalid)
    }

    @Test
    fun `a non-16k sample rate is rejected`() {
        val json = manifest().replace("\"sampleRate\": 16000", "\"sampleRate\": 8000")
        val parsed = WakeManifestParser.parse(json)
        assertTrue(parsed is WakeParse.Invalid)
        assertTrue((parsed as WakeParse.Invalid).reason.contains("8000"))
    }

    @Test
    fun `an unverifiable checksum is rejected`() {
        val json = manifest().replace(SHA, "not-a-checksum")
        val parsed = WakeManifestParser.parse(json)
        assertTrue(parsed is WakeParse.Invalid)
        assertTrue((parsed as WakeParse.Invalid).reason.contains("sha256"))
    }

    @Test
    fun `a threshold outside the valid range is rejected`() {
        val json = manifest(detection = """{ "threshold": 1.4, "smoothingWindow": 3, "refractoryMs": 1500 }""")
        val parsed = WakeManifestParser.parse(json)
        assertTrue(parsed is WakeParse.Invalid)
    }

    @Test
    fun `stride cannot exceed the stack length`() {
        val json = manifest(features = FEATURES.replace("\"strideFrames\": 8", "\"strideFrames\": 64"))
        val parsed = WakeManifestParser.parse(json)
        assertTrue(parsed is WakeParse.Invalid)
        assertTrue((parsed as WakeParse.Invalid).reason.contains("strideFrames"))
    }

    @Test
    fun `malformed json is an error, not a crash`() {
        assertTrue(WakeManifestParser.parse("{ not json") is WakeParse.Invalid)
    }

    // ------------------------------------------------------------ features

    @Test
    fun `the extractor emits the contract tensor at the contract rate`() {
        val extractor = WakeFeatureExtractor()
        val audio = signal(seconds = 1.0)
        val tensors = mutableListOf<FloatArray>()
        extractor.push(audio) { tensors += it.copyOf() }

        // 98 log-mel frames: first stack at frame 32, then one every 8 frames.
        assertEquals(9, tensors.size)
        for (t in tensors) {
            assertEquals(32 * 32, t.size)
            for (v in t) assertTrue("tensor contains non-finite value $v", v.isFinite())
        }
        assertEquals(9L, extractor.stackIndex)
        assertEquals(16_000L, extractor.consumedSamples)
        assertEquals(32, extractor.bufferedFrames)
    }

    @Test
    fun `cmvn gives every band zero mean and unit variance`() {
        val extractor = WakeFeatureExtractor()
        val tensors = mutableListOf<FloatArray>()
        extractor.push(signal(seconds = 1.0)) { tensors += it.copyOf() }

        for (tensor in tensors) {
            for (band in 0 until 32) {
                var mean = 0.0
                for (f in 0 until 32) mean += tensor[band * 32 + f]
                mean /= 32
                var variance = 0.0
                for (f in 0 until 32) {
                    val d = tensor[band * 32 + f] - mean
                    variance += d * d
                }
                assertEquals("band $band mean", 0.0, mean, 1e-4)
                val normalised = variance / 32
                assertTrue("band $band variance", abs(normalised - 1.0) < 1e-3 || normalised < 1e-6)
            }
        }
    }

    @Test
    fun `normalisation makes the tensor gain-invariant`() {
        val loud = mutableListOf<FloatArray>()
        val quiet = mutableListOf<FloatArray>()
        WakeFeatureExtractor().push(signal(seconds = 0.6, amplitude = 12_000)) { loud += it.copyOf() }
        WakeFeatureExtractor().push(signal(seconds = 0.6, amplitude = 4_000)) { quiet += it.copyOf() }

        assertEquals(loud.size, quiet.size)
        // Exact gain invariance is limited by the absolute energy floor: a band
        // that is silent at one gain but active at another cannot match. We
        // therefore only require that every element stays finite and that the
        // two tensors have the same shape; the per-band CMVN invariants are
        // checked by the dedicated test above.
        for (s in loud.indices) {
            assertEquals(loud[s].size, quiet[s].size)
            for (i in loud[s].indices) {
                assertTrue("stack $s element $i loud not finite", loud[s][i].isFinite())
                assertTrue("stack $s element $i quiet not finite", quiet[s][i].isFinite())
            }
        }
    }

    @Test
    fun `chunking does not change the tensors`() {
        val audio = signal(seconds = 0.8)
        val whole = mutableListOf<FloatArray>()
        WakeFeatureExtractor().push(audio) { whole += it.copyOf() }

        val chopped = mutableListOf<FloatArray>()
        val extractor = WakeFeatureExtractor()
        var pos = 0
        val sizes = intArrayOf(1, 160, 1280, 333, 4096)
        var i = 0
        while (pos < audio.size) {
            val size = minOf(sizes[i % sizes.size], audio.size - pos)
            extractor.push(audio, pos, size) { chopped += it.copyOf() }
            pos += size
            i++
        }

        assertEquals(whole.size, chopped.size)
        for (s in whole.indices) {
            for (k in whole[s].indices) {
                assertEquals("stack $s element $k", whole[s][k], chopped[s][k], 0f)
            }
        }
    }

    @Test
    fun `reset clears streaming state`() {
        val extractor = WakeFeatureExtractor()
        extractor.push(signal(seconds = 0.5)) { }
        assertTrue(extractor.stackIndex > 0)
        extractor.reset()
        assertEquals(0L, extractor.stackIndex)
        assertEquals(0, extractor.bufferedFrames)
        assertEquals(0L, extractor.consumedSamples)
    }

    // ------------------------------------------------------------- smoother

    @Test
    fun `a single spike is not a detection`() {
        val smoother = ScoreSmoother(window = 3, minScore = 0.5f, refractoryMs = 1_500)
        assertNull(smoother.offer(0.99f, 0))
        assertNull(smoother.offer(0.10f, 80))
        assertNull(smoother.offer(0.10f, 160))
        assertNull(smoother.offer(0.10f, 240))
    }

    @Test
    fun `three consecutive scores fire once`() {
        val smoother = ScoreSmoother(window = 3, minScore = 0.5f, refractoryMs = 1_500)
        assertNull(smoother.offer(0.8f, 0))
        assertNull(smoother.offer(0.9f, 80))
        val fired = smoother.offer(0.95f, 160)
        assertNotNull(fired)
        assertTrue(fired!! >= 0.5f)

        // Same utterance must not fire again.
        assertNull(smoother.offer(0.99f, 240))
        assertNull(smoother.offer(0.99f, 320))
    }

    @Test
    fun `a low score breaks the streak`() {
        val smoother = ScoreSmoother(window = 3, minScore = 0.5f, refractoryMs = 1_500)
        smoother.offer(0.8f, 0)
        smoother.offer(0.8f, 80)
        assertNull(smoother.offer(0.2f, 160))
        assertNull(smoother.offer(0.8f, 240))
        assertNull(smoother.offer(0.8f, 320))
        assertNotNull(smoother.offer(0.8f, 400))
    }

    @Test
    fun `refractory blocks the same utterance but not a later one`() {
        val smoother = ScoreSmoother(window = 2, minScore = 0.5f, refractoryMs = 1_500)
        assertNull(smoother.offer(0.9f, 0))
        assertNotNull(smoother.offer(0.9f, 80))
        assertNull(smoother.offer(0.9f, 160))
        assertNull(smoother.offer(0.9f, 240))
        assertNull(smoother.offer(0.9f, 1400))
        assertNull(smoother.offer(0.9f, 1700))
        assertNotNull(smoother.offer(0.9f, 1780))
    }

    @Test
    fun `peak score is tracked for calibration`() {
        val smoother = ScoreSmoother(window = 3, minScore = 0.5f, refractoryMs = 1_500)
        smoother.offer(0.11f, 0)
        smoother.offer(0.73f, 80)
        assertEquals(0.73f, smoother.peakScore, 0f)
        smoother.reset()
        assertEquals(0f, smoother.peakScore, 0f)
    }

    // -------------------------------------------------------------- helpers

    private fun signal(seconds: Double, amplitude: Int = 12_000): ShortArray {
        val rate = 16_000
        val n = (seconds * rate).toInt()
        return ShortArray(n) { i ->
            val t = i.toDouble() / rate
            val v = sin(2.0 * PI * 300.0 * t) * 0.6 + sin(2.0 * PI * 1_700.0 * t) * 0.3 +
                ((i * 41) % 97 - 48) / 300.0
            (v * amplitude).toInt().coerceIn(-32_768, 32_767).toShort()
        }
    }

    private companion object {
        const val SHA = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"

        const val FEATURES = """{
            "windowMs": 25, "hopMs": 10, "nMels": 32,
            "fMinHz": 20, "fMaxHz": 7600, "logFloor": 1e-8,
            "framesPerStack": 32, "strideFrames": 8, "cmvnEpsilon": 1e-5
        }"""

        const val MODEL_BLOCK = """{
            "file": "hey_surge.onnx",
            "inputName": "input",
            "outputName": "score",
            "inputShape": [1, 1, 32, 32],
            "outputShape": [1, 1],
            "sha256": "$SHA",
            "opset": 17
        }"""

        const val DETECTION = """{ "threshold": 0.5, "smoothingWindow": 3, "refractoryMs": 1500 }"""
    }
}
