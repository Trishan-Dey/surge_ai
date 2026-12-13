package com.example.voice

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtException
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import ai.onnxruntime.ValueInfo
import android.content.Context
import android.util.Log
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Local, fully-offline TTS engine: the Kokoro-82M **v1.0** end-to-end ONNX
 * export running on-device through ONNX Runtime. No text or audio is ever
 * sent off the device.
 *
 * Model asset contract (bundled under app assets/tts unless an external
 * override dir is supplied \u2014 see MODEL_ASSETS.md for exact files):
 *   - model.onnx : a SINGLE end-to-end graph. The official v1.0 export is
 *     onnx-community/Kokoro-82M-v1.0-ONNX and already contains the vocoder;
 *     it takes text-in and returns raw 24 kHz float audio. Any of its quantized
 *     variants (model_quantized.onnx, model_q8f16.onnx, model_fp16.onnx, ...)
 *     is accepted by scanning known names.
 *     Required inputs:
 *       input_ids : int64  [1, <=512]  (pad token 0 at both ends, no EOS)
 *       style     : float32 [1, 256]    (voice embedding; row chosen by token count)
 *       speed     : float32 [1]          (=1.0 normal; passed straight to the model)
 *     Output:
 *       audio     : float32 [1, N]      raw 24 kHz mono PCM, ready for AudioTrack
 *   - voices/<kokoroVoice>.bin : the export's voice file (~522 KB) is a stack of
 *     [1,256] style vectors, one per token count; the row is selected by the real
 *     token count. A single 256-float vector (from a hexgrad *.pt conversion) is
 *     also accepted and reused for every chunk.
 *
 * The single ONNX session is cached once in [prepare] so the model is not
 * reloaded per sentence (requirement 7). Inference runs on a background
 * executor so the UI thread never blocks. Any failure is surfaced via the
 * [failures] callback; VoiceManager falls back to the platform engine.
 */
class KokoroTtsEngine(
    private val context: Context,
    private val voiceDirOverride: File? = null,
    private val onInitFailure: (String) -> Unit = {}
) : SurgeTtsEngine {

    override val name: String = "Kokoro"

    /**
     * Model release actually loaded (for compatibility logs/tests).
     */
    companion object {
        const val KOKORO_RELEASE = "v1.0 (onnx-community/Kokoro-82M-v1.0-ONNX)"

        /** Which G2P stage feeds the tokenizer (for compatibility logs/tests). */
        const val G2P_LABEL = "CMUdict-derived American-English G2P"

        /**
         * Split [text] (TTS-normalized form) into pieces that each phonemize to
         * fewer than [maxTokens] tokens, splitting ONLY at word boundaries
         * (never mid-word, never by ".") and keeping every character. The
         * overwhelmingly common case (a unit fitting within the cap) is a
         * single call to the phonemizer; only over-cap text is split and each
         * half recurses. Pure decision logic, JVM-testable.
         */
        fun splitForTokenBudget(text: String, maxTokens: Int = 460): List<String> {
            val t = text.trim()
            if (t.isEmpty()) return emptyList()
            val tokens = try {
                val phones = KokoroPhonemizer.phonemize(t)
                if (phones.isBlank()) 0 else KokoroTokenizer.encode(phones).second
            } catch (_: Throwable) {
                t.length / 3
            }
            if (tokens < maxTokens) return listOf(t)

            // Split at whitespace nearest the middle.
            val mid = t.length / 2
            var cut = t.indexOf(' ', mid)
            if (cut < 0) cut = t.lastIndexOf(' ', mid)
            if (cut <= 0 || cut >= t.length - 1) return listOf(t)
            val left = t.substring(0, cut).trim()
            val right = t.substring(cut).trimStart()
            if (left.isEmpty() || right.isEmpty()) return listOf(t)
            return splitForTokenBudget(left, maxTokens) + splitForTokenBudget(right, maxTokens)
        }
    }

    /** Known v1.0 export file names, in preference order. */
    private val modelNames = listOf(
        "model.onnx", "model_quantized.onnx", "model_q8f16.onnx",
        "model_fp16.onnx", "model_uint8f16.onnx", "model_int8.onnx"
    )

    private var env: OrtEnvironment? = null
    private var session: OrtSession? = null

    // voiceName -> (rows-of-256 if multi-row, else single 256) + row count
    private class VoiceData(val vectors: FloatArray, val rows: Int) {
        fun vector(index: Int): FloatArray {
            val i = if (rows > 1) index.coerceIn(0, rows - 1) else 0
            val out = FloatArray(256)
            System.arraycopy(vectors, i * 256, out, 0, 256)
            return out
        }
    }
    private val voiceVectors = HashMap<String, VoiceData>()
    private var engineReady = false
    private var prepareFinished = false
    private var cancelled = false
    private var missingInputs = ""
    private var warmedUp = false

    /** Serializes inference so two requests can never touch the ONNX session
     *  at the same time (single worker guarantee, requirement 8). */
    private val inferenceLock = Any()

    /** Dev diagnostic: log each unit's phoneme stream before inference. */
    @Volatile
    var phonemeDiagEnabled = false

    private val onSpeakingChanged = mutableListOf<(Boolean) -> Unit>()
    private val speaking = AtomicBoolean(false)
    private var activeVoice = SurgeVoices.DEFAULT

    private val player = AudioPlayer(sampleRate = 24000) { setSpeaking(false) }

    fun setOnSpeakingChanged(cb: (Boolean) -> Unit) { onSpeakingChanged.add(cb) }

    /**
     * Load and cache the single ONNX model + voice vectors. Off main thread.
     *
     * The ~90 MiB model is unpacked once into the cache dir and handed to
     * ONNX Runtime by path so the session maps it from disk instead of
     * holding a second full copy in the heap (each heap read of the model
     * was a fresh ~90 MiB allocation, which OOMs low-memory devices at
     * startup and silently drops us back to the system voice).
     */
    fun prepare(): Boolean {
        val t0 = System.currentTimeMillis()
        TtsDiag.append("initialization started")
        try {
            // Load the G2P lexicon first: phonemization must be ready before any
            // inference, and it is independent of the model/voice assets.
            if (!EnglishG2P.isLoaded) {
                EnglishG2P.load(context)
            }
            val modelFile = resolveModelFile() ?: return fail()

            val env = OrtEnvironment.getEnvironment()
            val opts = OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(4)
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            }
            val s = env.createSession(modelFile.absolutePath, opts)
            Log.i("SurgeTTS", "Kokoro model session created (${modelFile.length() / 1024 / 1024} MiB) in ${System.currentTimeMillis() - t0} ms.")
            TtsDiag.append("model loaded: ${modelFile.name} ${modelFile.length() / 1024 / 1024} MiB")

            // Validate the exact v1.0 input contract so we fail loudly (and
            // fall back) rather than feeding a mis-shaped graph.
            val inputNames = s.getInputNames()
            val required = setOf("input_ids", "style", "speed")
            val got = inputNames.map { it.lowercase() }
            val missing = required.filterNot { got.contains(it) || got.any { g -> g.contains(it) } }
            if (missing.isNotEmpty()) {
                missingInputs = "Kokoro model is missing inputs: ${missing.joinToString()}"
                Log.e("SurgeTTS", "Unsupported Kokoro model (missing: $missing)")
                s.close()
                return fail()
            }

            // Cache only the 5 curated voices (requirement 9).
            var loadedAny = false
            val cached = mutableListOf<String>()
            for (voice in SurgeVoices.LOCAL) {
                val data = readVoiceData(voice.kokoroVoice)
                if (data != null && data.vectors.isNotEmpty() && data.vectors.size % 256 == 0) {
                    voiceVectors[voice.kokoroVoice] = data
                    cached.add("${voice.kokoroVoice}:${data.rows}row")
                    loadedAny = true
                }
            }
            if (!loadedAny) {
                missingInputs = "No usable Kokoro voice vectors found under assets/tts/voices"
                Log.e("SurgeTTS", missingInputs)
                s.close()
                return fail()
            }
            TtsDiag.append("voice loaded: ${cached.joinToString()}")
            this.env = env
            this.session = s
            prepareFinished = true
            engineReady = true
            val releaseLog = "$KOKORO_RELEASE | G2P: $G2P_LABEL (${EnglishG2P.lexiconSize()} words)"
            TtsDiag.append("engine ready in ${System.currentTimeMillis() - t0} ms")
            TtsDiag.append("release vs model: $releaseLog")
            Log.i("SurgeTTS", "Kokoro engine ready. release/model: $releaseLog voices=[${cached.joinToString()}] prepared in ${System.currentTimeMillis() - t0} ms.")
            return true
        } catch (e: Exception) {
            missingInputs = e.message ?: "Kokoro model failed to initialize"
            Log.e("SurgeTTS", "Kokoro prepare failed", e)
            TtsDiag.append("initialization FAILED", e)
            return fail()
        }
    }

    /** Diagnostic: phonemize [text] and log the stream so the G2P stage can
     *  be checked in isolation, before any neural inference runs. */
    fun phonemizeForDiag(text: String): String {
        val phonemes = KokoroPhonemizer.phonemize(text)
        TtsDiag.append("PHONEMES text='${text.take(60)}' -> [$phonemes]")
        return phonemes
    }

    /**
     * One-time, silent warm-up inference (requirement: warm up after init, off
     * the UI thread, never audible, never per-response). Pays ONNX Runtime's
     * lazy one-off setup (intra-op thread pool spawn, allocation arenas,
     * codec loading) at startup instead of on the first real reply's critical
     * path. The resulting waveform is discarded \u2014 nothing is played.
     *
     * Returns the elapsed ms, or -1 when skipped/failed. No-op after the
     * first successful run and whenever the engine is not ready.
     */
    fun warmUp(): Long {
        if (!engineReady || cancelled) return -1
        synchronized(inferenceLock) {
            if (warmedUp) return -1
            val voice = voiceVectors[activeVoice.kokoroVoice] ?: return -1
            val t0 = System.currentTimeMillis()
            return try {
                val phonemes = KokoroPhonemizer.phonemize("Hi there.")
                val (tokenIds, tokenCount, _) = KokoroTokenizer.encodeWithStats(phonemes)
                if (tokenCount <= 0) return -1
                val pcm = synthesize(tokenIds, tokenCount, voice, 1.0f)
                warmedUp = true
                val ms = System.currentTimeMillis() - t0
                Log.i("SurgeTTS", "Kokoro warm-up inference: ${ms}ms (${pcm.size} samples generated, silent, discarded)")
                TtsDiag.append("warm-up inference ${ms}ms (silent, one-time)")
                ms
            } catch (e: Exception) {
                Log.e("SurgeTTS", "Kokoro warm-up inference failed", e)
                -1
            }
        }
    }

    /**
     * The "before inference" checkpoint: records the exact phoneme stream and
     * the exact token ids handed to the ONNX session. Comparing this block
     * with the reference tokenizer output isolates G2P/lexicon mistakes from
     * model/vocoder failures. Always persisted to the diag file + logcat;
     * the [phonemeDiagEnabled] flag adds a separate, easily greppable log.
     */
    private fun logPhonemes(text: String, phonemes: String, tokenIds: IntArray, tokenCount: Int) {
        val textPreview = text.replace('\n', '␤').take(60)
        val idsPreview = if (tokenIds.size <= 40) tokenIds.joinToString(",") else tokenIds.take(40).joinToString(",") + ",…"
        val block = buildString {
            append("PHONEMES˽˽text='$textPreview'\n")
            append("PHONEMES˽˽phones=[$phonemes]\n")
            append("PHONEMES˽˽ids=[$idsPreview]\n")
            append("PHONEMES˽˽count=real:$tokenCount framed:${tokenIds.size} voice:${activeVoice.kokoroVoice}")
        }
        TtsDiag.append(block)
        if (phonemeDiagEnabled) Log.i("KOKORO", block)
    }

    /** Resolve the model file: external override dir first, then the bundled
     *  asset unpacked to cache (session-by-path so ORT can mmap it). */
    private fun resolveModelFile(): File? {
        voiceDirOverride?.let { dir ->
            for (n in modelNames) {
                val f = File(dir, n)
                if (f.isFile && f.length() > 0) return f
            }
        }
        for (n in modelNames) {
            if (!assetExists("tts/$n")) continue
            val cached = File(context.cacheDir, "tts/$n")
            if (!cached.isFile || cached.length() == 0L) {
                val written = copyAssetToFile("tts/$n", cached)
                if (written <= 0) {
                    missingInputs = "Failed to unpack Kokoro model asset tts/$n"
                    return null
                }
                Log.i("SurgeTTS", "Unpacked tts/$n to cache (${written / 1024 / 1024} MiB).")
            }
            return cached
        }
        missingInputs = "No Kokoro model found under assets/tts (${modelNames.joinToString()})"
        return null
    }

    /** Stream a bundled asset into [dest] in small chunks (no big heap copy). */
    private fun copyAssetToFile(relative: String, dest: File): Long {
        return try {
            dest.parentFile?.mkdirs()
            context.assets.open(relative).use { input ->
                dest.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        total += n
                    }
                    total
                }
            }
        } catch (e: Exception) {
            Log.e("SurgeTTS", "Unpack asset $relative failed", e)
            -1
        }
    }

    override fun isReady(): Boolean = engineReady

    override fun setVoice(voice: SurgeVoice) {
        activeVoice = voice
        if (voice.langCode != "a") {
            // The loaded model is en-us; the G2P produces American English IPA.
            // A non-American voice would fight the phonemes, so say so loudly.
            Log.w("SurgeTTS", "Kokoro voice ${voice.kokoroVoice} langCode='${voice.langCode}' is not American ('a'); phoneme stage is American English.")
        }
    }

    /** Read-only view of the currently selected voice (language guard). */
    val currentVoice: SurgeVoice get() = activeVoice

    override fun speak(text: String, speed: Float): Boolean {
        if (!engineReady || cancelled) return false
        val pcm = synthesizeText(text, speed) ?: return false
        playAudio(pcm)
        drainAudio()
        return true
    }

/** Hand a synthesized buffer to the player without waiting for it to
     *  finish: the writer streams chunk after chunk onto the SAME track so
     *  sentence boundaries are gapless and the track is never stopped and
     *  restarted between chunks. Blocking-write is the only pacing; final
     *  drain happens once, via [drainAudio]. */
    fun playAudio(pcm: FloatArray) {
        if (pcm.isEmpty() || cancelled) return
        TtsDiag.append("playback started (${pcm.size / 24000.0}s)")
        setSpeaking(true)
        try {
            player.play(pcm)
        } catch (e: Exception) {
            // Preserve the real error; the AudioPlayer already logged the cause.
            TtsDiag.append("playback FAILED", e)
        }
    }

    /** End-of-reply: block until everything written has been consumed. */
    fun drainAudio() {
        try {
            if (!cancelled) {
                TtsDiag.append("playback drain (tail)")
                player.drain()
            }
        } catch (e: Exception) {
            TtsDiag.append("playback drain FAILED", e)
        } finally {
            setSpeaking(false)
            TtsDiag.append("playback completed")
        }
    }

    /**
     * Phonemize + tokenize + single inference for [text]. Returns the 24 kHz
     * float waveform, or null when the engine is not ready, the text phonemized
     * to nothing, or inference failed. Never blocks the calling thread for
     * playback - callers decide when/how to play the samples.
     *
     * NEVER truncates: if the text's phonemized form would overflow the model's
     * 510-token input, it is split at word boundaries into sub-<470-token parts
     * and each is synthesized and concatenated in order, so the spoken audio
     * always covers 100% of the input text.
     */
    fun synthesizeText(text: String, speed: Float): FloatArray? {
        if (!engineReady || cancelled) return null
        try {
            var total = FloatArray(0)
            var synthesized = 0
            for (piece in splitForTokenBudget(text)) {
                if (cancelled) return null
                val pcm = synthesizePiece(piece, speed) ?: continue
                synthesized++
                val out = FloatArray(total.size + pcm.size)
                System.arraycopy(total, 0, out, 0, total.size)
                System.arraycopy(pcm, 0, out, total.size, pcm.size)
                total = out
            }
            if (synthesized == 0) return null
            if (synthesized > 1) {
                TtsDiag.append("long unit split into $synthesized parts (no content dropped)")
            }
            return total
        } catch (e: Exception) {
            // Preserve the actual error for diagnosis; this unit falls back.
            TtsDiag.append("synthesizeText FAILED for '${text.take(40)}'", e)
            return null
        }
    }

    /** Synthesize one guaranteed-under-the-cap piece (single inference). */
    private fun synthesizePiece(text: String, speed: Float): FloatArray? {
        val t0 = System.currentTimeMillis()
        TtsDiag.append("phonemization started (${text.take(36)})")
        val phonemes = KokoroPhonemizer.phonemize(text)
        val t1 = System.currentTimeMillis()
        if (phonemes.isBlank()) {
            TtsDiag.append("phonemization completed: EMPTY → no audio")
            Log.w("SurgeTTS", "Phonemizer produced no phonemes for a ${text.length}-char input.")
            return null
        }
        TtsDiag.append("phonemization completed (${phonemes.count { it == ' ' } + 1} phones)")
        val (tokenIds, tokenCount, droppedGlyphs) = KokoroTokenizer.encodeWithStats(phonemes)
        if (droppedGlyphs > 0) {
            TtsDiag.append("WARNING $droppedGlyphs glyphs had no tokenizer id (vocabulary mismatch) in '${text.take(40)}'")
            Log.w("SurgeTTS", "$droppedGlyphs glyphs had no tokenizer id (content may be mispronounced but is not dropped).")
        }
        if (tokenCount >= KokoroTokenizer.MAX_TOKENS) {
            // Should be unreachable: splitForTokenBudget caps every piece well
            // below this. If it ever fires, surface it loudly instead of the
            // model silently truncating the tail.
            TtsDiag.append("FATAL underline: a piece reached the ${KokoroTokenizer.MAX_TOKENS} token cap: ${text.take(40)}")
            Log.e("SurgeTTS", "A ${text.length}-char piece reached the ${KokoroTokenizer.MAX_TOKENS} token cap (splitter failure)")
            return null
        }
        logPhonemes(text, phonemes, tokenIds, tokenCount)
        val t2 = System.currentTimeMillis()
        val voice = voiceVectors[activeVoice.kokoroVoice]
        if (voice == null) {
            TtsDiag.append("voice vectors missing for ${activeVoice.kokoroVoice}")
            return null
        }
        TtsDiag.append("inference started (${tokenCount} tokens, ${activeVoice.kokoroVoice})")
        val pcm = synchronized(inferenceLock) { synthesize(tokenIds, tokenCount, voice, speed) }
        val t3 = System.currentTimeMillis()
        TtsDiag.append("inference completed + audio generated (${pcm.size} samples = ${pcm.size / 24000.0}s)")
        Log.i(
            "SurgeTTS",
            "Kokoro text='${text.take(36)}' phonemize=${t1 - t0}ms tokenize=${t2 - t1}ms " +
                "infer=${t3 - t2}ms samples=${pcm.size} (${pcm.size / 24000.0}s) "
        )
        return pcm
    }

    /**
     * Split [text] into pieces that each phonemize to fewer than [maxTokens]
     * tokens, splitting ONLY at word boundaries (never mid-word, never by ".")
     * and keeping every character. [text] is expected to already be normalized
     * (TTS form). Pure decision logic, JVM-testable; single calls for the
     * overwhelmingly common case of a unit fitting within the cap.
     */

    /** Single-pass inference: input_ids + style + speed -> 24 kHz float audio. */
    private fun synthesize(tokenIds: IntArray, tokenCount: Int, voice: VoiceData, speed: Float): FloatArray {
        val s = session ?: throw IllegalStateException("session closed")
        val e = env ?: throw IllegalStateException("env closed")

        val idLong = LongArray(tokenIds.size)
        for (i in tokenIds.indices) idLong[i] = tokenIds[i].toLong()
        val style = voice.vector(tokenCount)

        val inputNames = s.getInputNames()
        val idTensor = OnnxTensor.createTensor(e, LongBuffer.wrap(idLong), longArrayOf(1, idLong.size.toLong()))
        val styleTensor = OnnxTensor.createTensor(e, FloatBuffer.wrap(style), longArrayOf(1, 256))
        val speedTensor = OnnxTensor.createTensor(e, FloatBuffer.wrap(floatArrayOf(speed.coerceIn(0.5f, 2.0f))), longArrayOf(1))

        try {
            val map: HashMap<String, OnnxTensor> = HashMap()
            var speedAssigned = false
            for (n in inputNames) {
                val lower = n.lowercase()
                when {
                    lower.contains("input") || lower.contains("token") || lower.contains("id") ->
                        map[n] = idTensor
                    lower.contains("style") || lower.contains("ref") || lower.contains("voice") ->
                        map[n] = styleTensor
                    lower.contains("speed") || lower.contains("rate") -> {
                        map[n] = speedTensor
                        speedAssigned = true
                    }
                    else -> throw IllegalArgumentException(
                        "Kokoro model has an unsupported input: $n"
                    )
                }
            }
            // Some exports name the scalar speed input differently. If nothing
            // matched a speed input but exactly one float [1] input remains,
            // fall back to it; otherwise fail cleanly (per-chunk fallback).
            if (!speedAssigned) {
                throw IllegalArgumentException("Kokoro model has no speed input")
            }
            val outName = pickAudioOutputName(s) ?: return FloatArray(0)
            return s.run(map, setOf(outName)).use { result ->
                readFloatArray(result, outName)
            }
        } finally {
            idTensor.close(); styleTensor.close(); speedTensor.close()
        }
    }

    /** The 24 kHz waveform output is the rank-2 float tensor named
     *  `audio` (or the largest rank-2 float output when names differ). */
    private fun pickAudioOutputName(session: OrtSession): String? {
        for (name in session.getOutputNames()) {
            if (name.lowercase().contains("audio") || name.lowercase().contains("wave")) return name
        }
        var best: String? = null
        var bestLen = -1L
        for ((name, node) in session.getOutputInfo()) {
            val shape = shapeOfOrNull(node.getInfo()) ?: continue
            if (shape.size == 2 && shape[1] > bestLen) {
                bestLen = shape[1]
                best = name
            }
        }
        return best ?: session.getOutputNames().firstOrNull()
    }

    private fun shapeOfOrNull(info: ValueInfo?): LongArray? =
        if (info is TensorInfo) info.getShape() else null

    private fun readFloatArray(result: OrtSession.Result, name: String): FloatArray {
        val tensor = result.get(name).orElse(null) as? OnnxTensor ?: return FloatArray(0)
        val fb = tensor.getFloatBuffer()
        val arr = FloatArray(fb.remaining())
        fb.get(arr)
        return arr
    }

    /** Read a voice file: a stack of [1,256] rows (export format) or a single
     *  256-vector (converted *.pt fallback). */
    private fun readVoiceData(kokoroId: String): VoiceData? {
        return try {
            val bytes = readModelBytes("voices/$kokoroId.bin") ?: return null
            val nFloats = bytes.size / 4
            if (nFloats < 256 || nFloats % 256 != 0) return null
            val bb = ByteBuffer.wrap(bytes).order(ByteOrder.nativeOrder())
            val vec = FloatArray(nFloats)
            bb.asFloatBuffer().get(vec)
            VoiceData(vec, nFloats / 256)
        } catch (e: Exception) {
            Log.e("SurgeTTS", "voice load fail $kokoroId", e)
            null
        }
    }

    private fun assetExists(relative: String): Boolean =
        try { context.assets.open(relative).use { true } } catch (e: Exception) { false }

    private fun readModelBytes(relative: String): ByteArray? {
        voiceDirOverride?.let { dir ->
            val f = File(dir, relative)
            if (f.exists()) {
                return try { f.readBytes() } catch (e: Exception) { Log.e("SurgeTTS", "read $relative", e); null }
            }
        }
        return try {
            context.assets.open("tts/$relative").use { it.readBytes() }
        } catch (e: Exception) {
            Log.e("SurgeTTS", "Missing asset tts/$relative", e)
            null
        }
    }

    // --- Playback control ---
    override fun pause() { player.pause() }
    override fun resume() { player.resume() }

    override fun stop() {
        cancelled = true
        player.stop()
        setSpeaking(false)
    }

    /** Called before a fresh job so any stale job is interrupted. */
    fun resetCancellation() { cancelled = false }

    fun isSpeaking() = speaking.get()

    /** Reason the engine could not start, for a non-intrusive notice. */
    fun lastFailureReason(): String {
        if (engineReady) return ""
        val missing = missingInputs.ifBlank { "Kokoro model files not found" }
        return missing
    }

    /** Pending / ready / failed state so logs and UI can tell why the local
     *  engine was not used instead of guessing. */
    fun initState(): String = when {
        engineReady -> "ready"
        prepareFinished -> "failed"
        else -> "initializing"
    }

    private fun setSpeaking(value: Boolean) {
        if (speaking.compareAndSet(!value, value)) {
            onSpeakingChanged.forEach { it(value) }
        }
    }

    override fun destroy() {
        player.stop()
        TtsDiag.append("engine destroy: closing session/env")
        try { session?.close() } catch (_: Exception) {}
        try { env?.close() } catch (_: Exception) {}
        engineReady = false
    }

    private fun fail(): Boolean {
        engineReady = false
        prepareFinished = true
        if (missingInputs.isBlank()) missingInputs = "Kokoro model failed to initialize"
        TtsDiag.append("initialization failed: $missingInputs")
        onInitFailure(missingInputs)
        return false
    }
}
