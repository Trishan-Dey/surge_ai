package com.example.wake

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.annotation.SuppressLint
import android.content.res.AssetManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import java.nio.FloatBuffer
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Stage 2C detector: runs the own-trained ONNX classifier on device.
 *
 * - Refuses to open the microphone until a valid bundle AND a working ORT
 *   session exist (see [availability]).
 * - Streams 16 kHz PCM through [WakeFeatureExtractor] + ORT + [ScoreSmoother].
 * - All inference is on-device; nothing leaves the process.
 */
class OnnxWakeWordDetector(
    private val context: Context,
    private val assets: AssetManager = context.assets,
    private val env: OrtEnvironment = OrtEnvironment.getEnvironment()
) : WakeWordDetector {

    private val bundle = WakeModelBundle(assets)
    private var session: OrtSession? = null
    private var manifest: WakeModelManifest? = null
    private var inputName: String = "input"
    private var outputName: String = "score"

    private val running = AtomicBoolean(false)
    private var worker: Thread? = null
    private var audioRecord: AudioRecord? = null

    private val featureExtractor = WakeFeatureExtractor()

    override fun availability(): WakeAvailability {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return WakeAvailability.Unavailable(
                WakeUnavailableReason.PERMISSION_MISSING,
                "Microphone permission is needed before Hey Surge can listen."
            )
        }
        val found = bundle.lookup()
        if (found is WakeBundle.Missing) {
            return WakeAvailability.Unavailable(
                WakeUnavailableReason.MODEL_NOT_INSTALLED,
                "Hey Surge has no wake-word model installed yet. Add " +
                    found.expected.joinToString(", ") + "."
            )
        }
        if (found is WakeBundle.Invalid) {
            return WakeAvailability.Unavailable(
                WakeUnavailableReason.MODEL_NOT_INSTALLED,
                "${found.manifestPath} does not satisfy contract " +
                    "${WakeContract.CONTRACT_VERSION}: ${found.reason}"
            )
        }
        found as WakeBundle.Found
        // Lazily create the ORT session; failure keeps us honest.
        if (session == null) {
            try {
                val bytes = assets.open(found.modelPath).use { it.readBytes() }
                session = env.createSession(bytes)
                manifest = found.manifest
                inputName = found.manifest.model.inputName
                outputName = found.manifest.model.outputName
            } catch (t: Throwable) {
                session = null
                return WakeAvailability.Unavailable(
                    WakeUnavailableReason.RUNTIME_NOT_ENABLED,
                    "The model is installed but the on-device runtime could not load it: ${t.message}"
                )
            }
        }
        return WakeAvailability.Ready
    }

    @SuppressLint("MissingPermission") // permission is verified in availability() before any mic access
    override fun start(onDetected: (Float) -> Unit): WakeAvailability {
        val avail = availability()
        if (avail !is WakeAvailability.Ready) {
            running.set(false)
            return avail
        }
        if (running.getAndSet(true)) return WakeAvailability.Ready
        val m = manifest!!
        featureExtractor.reset()
        // smoother is lazy; reset via a fresh one by reflection-free reinit:
        // ScoreSmoother has no reset-of-config; recreate through a holder.
        val sm = ScoreSmoother(
            window = m.detection.smoothingWindow,
            minScore = m.detection.threshold,
            refractoryMs = m.detection.refractoryMs
        )
        smootherHolder = sm

        val record = try {
            AudioRecord(
                MediaRecorder.AudioSource.MIC,
                WakeContract.SUPPORTED_SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                AudioRecord.getMinBufferSize(
                    WakeContract.SUPPORTED_SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                ) * 2
            )
        } catch (t: Throwable) {
            running.set(false)
            return WakeAvailability.Unavailable(
                WakeUnavailableReason.RUNTIME_NOT_ENABLED,
                "Could not open the microphone: ${t.message}"
            )
        }
        audioRecord = record
        record.startRecording()

        worker = Thread {
            val buf = ShortArray(1280)
            while (running.get()) {
                val n = record.read(buf, 0, buf.size)
                if (n <= 0) continue
                val pcm = buf.copyOf(n)
                featureExtractor.push(pcm) { tensor ->
                    runInference(tensor, sm, onDetected)
                }
            }
        }.apply { isDaemon = true; start() }
        return WakeAvailability.Ready
    }

    private var smootherHolder: ScoreSmoother? = null

    private fun runInference(tensor: FloatArray, sm: ScoreSmoother, onDetected: (Float) -> Unit) {
        val s = session ?: return
        val m = manifest ?: return
        try {
            val shape = longArrayOf(1, 1, m.features.nMels.toLong(), m.features.framesPerStack.toLong())
            val fb = FloatBuffer.wrap(tensor)
            val input = OnnxTensor.createTensor(env, fb, shape)
            val result = s.run(mapOf(inputName to input))
            val out = result.get(outputName).orElse(null)
            val raw = out?.value
            val score = (raw as? Array<*>)?.let { arr ->
                // shape [1,1]
                val inner = arr[0]
                if (inner is FloatArray) inner[0]
                else if (inner is Array<*>) (inner[0] as? Number)?.toFloat() ?: 0f
                else (inner as? Number)?.toFloat() ?: 0f
            } ?: 0f
            input.close()
            result.close()
            val now = System.currentTimeMillis()
            val fired = sm.offer(score, now)
            if (fired != null) onDetected(fired)
        } catch (_: Throwable) {
            // Swallow per-stack errors; keep listening.
        }
    }

    override fun stop() {
        running.set(false)
        try { audioRecord?.stop() } catch (_: Throwable) {}
        worker?.join(500)
        worker = null
    }

    override fun release() {
        stop()
        try { audioRecord?.release() } catch (_: Throwable) {}
        audioRecord = null
        try { session?.close() } catch (_: Throwable) {}
        session = null
    }
}
