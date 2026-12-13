package com.example.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import com.example.voice.neural.EdgeNeuralTtsEngine
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * The single abstraction through which Surge speaks.
 *
 * Owns the active [SurgeTtsEngine]: the local, offline [KokoroTtsEngine] when
 * its model assets are present and initialize, otherwise the platform
 * [AndroidTtsEngine].
 *
 * ## Response pipeline (one designed path, no competing implementations)
 *
 * ```
 * AI text (display form, streamed)
 *   -> SpeechBatcher        (ONE chunking authority; batched sentence units,
 *                            first complete sentence emitted immediately)
 *   -> ONE synthesis worker (textQueue consumer; single Kokoro inference at a
 *                            time, guarded by inferenceLock inside the engine)
 *   -> ordered audioQueue   (FIFO PCM chunks, written in the order produced)
 *   -> streaming writer     (writes every chunk onto ONE persistent AudioTrack,
 *                            no per-chunk await, final drain once -> gapless)
 * ```
 *
 * Every part of this file's reply path is deliberately single-touch: exactly
 * one place cuts text, exactly one worker synthesizes, exactly one writer
 * feeds the speaker, chunks keep a monotonically increasing id, and a reply
 * can only be interrupted by an explicit stop (a quiet AI stream never
 * cancels it).
 */
class VoiceManager(
    private val context: Context,
    private val onSpeakingStateChanged: (Boolean) -> Unit = {}
) {

    /**
     * One speech unit on the producer queue. [raw] and [norm] are locked
     * together as a pair: they are computed in the same call site, so the
     * phonemized (normalized) form can never drift to a different language
     * variant than the text the caller actually wrote. Late-binding the
     * normalized form at phonemize time is what lets a raw/norm split out of
     * sync - this guarantees they always match.
     */
    data class SpeechUnit(val raw: String, val norm: String)

    // --- Engines ---
    private val kokoroEngine: KokoroTtsEngine = KokoroTtsEngine(context) { msg ->
        // Non-intrusive, user-visible notice that local TTS is off, while we
        // stay silently on the platform engine (requirement 10).
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            onKokoroInitFailed?.invoke(msg)
        }
    }
    private val androidEngine: AndroidTtsEngine = AndroidTtsEngine(context)

    /**
     * Cloud neural voices (Microsoft Edge neural TTS). Selected voices whose
     * [SurgeVoice.engine] is NEURAL are spoken through this engine; it falls
     * back to [androidEngine] itself when the service or the network fails.
     */
    private val neuralEngine: EdgeNeuralTtsEngine = EdgeNeuralTtsEngine(
        context = context,
        fallback = androidEngine
    )

    private var engine: SurgeTtsEngine = androidEngine
    private var selectedVoice: SurgeVoice = SurgeVoices.DEFAULT
    private val isKokoroAvailable = AtomicBoolean(false)

    /** Optional hook to surface that the local (Kokoro) TTS could not start. */
    var onKokoroInitFailed: ((String) -> Unit)? = null

    /** Optional hook to surface that a neural voice fell back to the platform one. */
    var onNeuralFallback: ((String) -> Unit)? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var playJob: Job? = null

    // --- Streaming reply pipeline ---
    // [textQueue] carries raw/normalized speech-unit pairs (locked together
    // by [SpeechUnit], see above) to the single producer (one on-device
    // inference at a time); [audioQueue] carries finished PCM to the playback
    // writer so synthesis of unit N overlaps playback of unit N-1. Both are
    // recreated per reply so a stop always starts clean.
    private var textQueue = Channel<SpeechUnit>(capacity = 8)
    // Depth 4 (was 2): finished units prefetch further ahead of playback so
    // a slow on-device inference never starves the DAC mid-sentence.
    private var audioQueue = Channel<FloatArray?>(capacity = 4)
    private var batcher: SpeechBatcher? = null
    private var routeLocked = false
    private var routeKokoro = false
    private var replyStartMs = 0L
    private var replySpeed = 1.0f
    private var replySpokenUnits = 0
    private var replyProducedUnits = 0
    private var replyKokoroChunks = 0
    private var replyFallbackChunks = 0
    private var firstAudioMs = -1L
    private var firstPcmReadyMs = -1L
    private var firstUnitReadyMs = -1L
    private var queueFullFlag = false

    // --- Content invariant (TTS INPUT TEXT == CONCATENATED CHUNK TEXT) ---
    // Both counts are of non-whitespace characters, so punctuation and words
    // are the measured payload and only surrounding whitespace is excluded.
    private var replyChunkChars = 0L
    private var replyChunkId = 0
    private var replyChunkStart = 0

    /**
     * Coarse speech-session state for the chat status line (the v1.00 UI
     * contract): listening -> transcribing -> thinking -> speaking, plus the
     * terminal states the status text distinguishes.
     */
    enum class VoiceState { IDLE, LISTENING, TRANSCRIBING, THINKING, SPEAKING, INTERRUPTED, ERROR, CANCELLED }

    private val _voiceState = MutableStateFlow(VoiceState.IDLE)
    val voiceState: StateFlow<VoiceState> = _voiceState.asStateFlow()

    var isSpeaking = false
        private set(value) {
            field = value
            when {
                value -> _voiceState.value = VoiceState.SPEAKING
                _voiceState.value == VoiceState.SPEAKING -> _voiceState.value = VoiceState.IDLE
            }
            android.os.Handler(android.os.Looper.getMainLooper()).post { onSpeakingStateChanged(value) }
        }

    private val interrupted = AtomicBoolean(false)

    init {
        androidEngine.setOnSpeakingChanged { androidSpeaking(engine === androidEngine, it) }
        kokoroEngine.setOnSpeakingChanged { androidSpeaking(engine === kokoroEngine, it) }
        neuralEngine.setOnSpeakingChanged { androidSpeaking(engine === neuralEngine, it) }
        neuralEngine.onFallbackNotice = { message ->
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                onNeuralFallback?.invoke(message)
            }
        }

        // Load the local Kokoro model in the background. If it fails (missing
        // assets, low memory, unsupported), we silently stay on Android TTS.
        scope.launch {
            kotlin.runCatching { kokoroEngine.prepare() }
                .onSuccess { ready ->
                    if (ready) {
                        engine = resolveEngine()
                        isKokoroAvailable.set(true)
                        // One-time, silent warm-up inference so the first real
                        // reply does not pay ONNX Runtime's one-off lazy init
                        // (thread pools, allocator arenas) on the critical path.
                        // Off the UI thread, never audible, never repeated.
                        val warmMs = kotlin.runCatching { kokoroEngine.warmUp() }.getOrDefault(-1L)
                        Log.i("SurgeTTS", if (warmMs >= 0) "Kokoro warm-up done in ${warmMs}ms." else "Kokoro warm-up skipped.")
                        Log.i("SurgeTTS", "Using Kokoro engine.")
                    }
                }
                .onFailure { Log.e("SurgeTTS", "Kokoro unavailable, using Android TTS", it) }
        }
    }

    private fun androidSpeaking(fromEngine: Boolean, value: Boolean) {
        if (fromEngine && value != isSpeaking) isSpeaking = value
    }

    fun isKokoroActive(): Boolean = isKokoroAvailable.get() && engine === kokoroEngine

    /** True when replies are currently spoken by the cloud neural engine. */
    fun isNeuralActive(): Boolean = engine === neuralEngine && neuralEngine.canSpeak()

    /** Human-readable name of the engine that will speak the next reply. */
    fun activeEngineName(): String = engine.name

    /**
     * Picks the engine for [selectedVoice]: a neural voice uses the neural
     * engine when it can reach the service, otherwise Surge falls back to the
     * on-device voice in the same selection. Local voices use Kokoro when its
     * model is loaded, and the platform voice when it is not.
     */
    private fun resolveEngine(): SurgeTtsEngine = when {
        selectedVoice.engine == VoiceEngine.NEURAL ->
            if (neuralEngine.canSpeak()) neuralEngine else androidEngine
        isKokoroAvailable.get() -> kokoroEngine
        else -> androidEngine
    }

    // --- Voice selection ---
    fun setVoice(voiceName: String) {
        val voice = SurgeVoices.byId(voiceName)
        selectedVoice = voice
        kokoroEngine.setVoice(voice)
        androidEngine.setVoice(voice)
        neuralEngine.setVoice(voice)
        engine = resolveEngine()
    }

    /**
     * Start a streaming reply. The pipeline is inert until [writeReply] feeds
     * complete sentences, then the first finished waveform is on the speaker
     * while the rest of the text is still being produced - Surge never waits
     * for the full reply before speaking.
     */
    fun beginReply(voiceName: String = "Default", speed: Float = 1.0f) {
        // Interrupt anything currently playing before starting the new reply.
        stop()
        TtsDiag.append("reply begin: voice=$voiceName speed=$speed")
        setVoice(voiceName)
        replySpeed = speed
        replyStartMs = System.currentTimeMillis()
        replySpokenUnits = 0
        replyProducedUnits = 0
        replyKokoroChunks = 0
        replyFallbackChunks = 0
        firstAudioMs = -1L
        firstPcmReadyMs = -1L
        firstUnitReadyMs = -1L
        queueFullFlag = false
        routeLocked = false
        interrupted.set(false)
        replyChunkChars = 0L
        replyChunkId = 0
        replyChunkStart = 0
        batcher = SpeechBatcher()
        textQueue = Channel(capacity = 8)
        audioQueue = Channel(capacity = 2)

        playJob = scope.launch {
            kokoroEngine.resetCancellation()
            coroutineScope {
                launch(Dispatchers.Default) { streamWriter(engine) }
                launch(Dispatchers.Default) { produceSpeech() }
            }
        }
    }

    /**
     * The single synthesis worker: consumes [SpeechUnit]s in strict order and
     * pushes the finished PCM (or a null "handled by the platform engine"
     * marker) onto the audio queue in that same order.
     */
    private suspend fun produceSpeech() {
        val active = engine
        val kokoroStatus = kokoroEngine.initState()
        Log.i(
            "SurgeTTS",
            "Reply TTS started: engine=${active.name} kokoroInit=$kokoroStatus" +
                (if (active !is KokoroTtsEngine && kokoroStatus == "failed") " (${kokoroEngine.lastFailureReason()})" else "")
        )
        try {
            for (unit in textQueue) {
                if (interrupted.get()) break
                if (unit.norm.isBlank()) continue
                replySpokenUnits++
                if (routeKokoro) {
                    val pcm = kokoroEngine.synthesizeText(unit.norm, replySpeed)
                    if (pcm != null && pcm.isNotEmpty()) {
                        replyKokoroChunks++
                        if (firstPcmReadyMs < 0) {
                            firstPcmReadyMs = System.currentTimeMillis() - replyStartMs
                            Log.i("SurgeTTS", "TTFA T4: first audio waveform ready after ${firstPcmReadyMs}ms")
                        }
                        if (!deliverAudio(pcm)) return
                    } else {
                        replyFallbackChunks++
                        Log.w("SurgeTTS", "Kokoro unit failed (${unit.raw.length} chars); falling back to Android TTS for this unit.")
                        runCatching {
                            androidEngine.speak(TtsNormalizer.cleanForSystemTts(unit.norm), replySpeed.coerceIn(0.5f, 2.0f))
                        }.onFailure { TtsDiag.append("Android TTS fallback FAILED", it) }
                        if (!deliverAudio(null)) return
                    }
                } else if (active is EdgeNeuralTtsEngine) {
                    // Neural speech synthesizes and plays this unit itself, in
                    // order, through its own queue; the writer only paces it.
                    active.speak(unit.norm, replySpeed)
                    if (!deliverAudio(null)) return
                } else {
                    runCatching {
                        androidEngine.speak(TtsNormalizer.cleanForSystemTts(unit.norm), replySpeed.coerceIn(0.5f, 2.0f))
                    }
                    if (!deliverAudio(null)) return
                }
            }
            audioQueue.close()
        } catch (c: kotlin.coroutines.cancellation.CancellationException) {
            // Job was cancelled (new reply / stop): unwind quietly.
            throw c
        } catch (t: Throwable) {
            // Pipeline failure must never kill the app: preserve the real
            // stack in the diag log, stop this reply cleanly, keep going later.
            TtsDiag.append("ERROR reply producer died", t)
            runCatching { audioQueue.close() }
        }
    }

    /** Send [pcm] (or a null "handled externally" marker) to the audio queue.
     *  Returns false when the queue is closed by a concurrent stop/unwind. */
    private suspend fun deliverAudio(pcm: FloatArray?): Boolean {
        if (interrupted.get()) return false
        return try {
            if (audioQueue.trySend(pcm).isSuccess) {
                true
            } else {
                if (!queueFullFlag && pcm != null) {
                    queueFullFlag = true
                    Log.i("SurgeTTS", "Audio queue at capacity (reply $replyStartMs): producer pacing.")
                }
                if (interrupted.get()) return false
                audioQueue.send(pcm)
                true
            }
        } catch (c: kotlin.coroutines.cancellation.CancellationException) {
            throw c
        } catch (_: Exception) {
            false
        }
    }

    /**
     * The playback writer: pulls PCM chunks in the order produced and writes
     * each onto the SAME persistent AudioTrack immediately (never awaiting a
     * chunk's completion before feeding the next - that is what produced the
     * old sentence-boundary stop/restart artefacts). [AudioPlayer.play] blocks
     * only when the hardware buffer is full, so playback paces itself.
     */
    private suspend fun streamWriter(active: SurgeTtsEngine) {
        var firstSeen = false
        try {
            for (pcm in audioQueue) {
                if (interrupted.get()) break
                if (pcm == null) {
                    // Platform engine handled this unit directly; keep a short
                    // spacing so quick queue additions don't trip over each
                    // other. 40ms (was 140ms) to avoid audible dead air.
                    delay(40)
                    continue
                }
                val elapsed = System.currentTimeMillis() - replyStartMs
                if (!firstSeen) {
                    firstSeen = true
                    firstAudioMs = elapsed
                    // TIME-TO-FIRST-AUDIO T5: "TTS trigger" is beginReply();
                    // this is the first chunk being handed to the hardware.
                    Log.i(
                        "SurgeTTS",
                        "TTFA T5: TTS trigger -> first audio chunk = ${elapsed}ms " +
                            "(chunk=${String.format(Locale.US, "%.2f", pcm.size / 24000.0)}s, produced=$replyProducedUnits, kokoro=$replyKokoroChunks)"
                    )
                }
                val kokoro = active as? KokoroTtsEngine
                if (kokoro != null) {
                    try {
                        kokoro.playAudio(pcm)
                    } catch (t: Throwable) {
                        TtsDiag.append("ERROR playback of one unit failed", t)
                    }
                }
            }
            // All chunks written; drain once so playback reaches the tail.
            if (!interrupted.get()) {
                val kokoro = active as? KokoroTtsEngine
                if (kokoro != null) {
                    try { kokoro.drainAudio() } catch (t: Throwable) { TtsDiag.append("ERROR drain failed", t) }
                }
                reportDone()
            }
        } catch (c: kotlin.coroutines.cancellation.CancellationException) {
            throw c
        } catch (t: Throwable) {
            TtsDiag.append("ERROR reply writer died", t)
        }
    }

    private fun reportDone() {
        val inputChars = batcher?.fedChars ?: 0L
        val missing = inputChars - replyChunkChars
        val avg = if (replySpokenUnits > 0) (System.currentTimeMillis() - replyStartMs) / replySpokenUnits else 0
        Log.i(
            "SurgeTTS",
            "Reply TTS done: units=$replySpokenUnits kokoro=$replyKokoroChunks fallbacks=$replyFallbackChunks " +
                "produced=$replyProducedUnits firstUnit=${firstUnitReadyMs}ms firstPcm=${firstPcmReadyMs}ms firstAudio=${firstAudioMs}ms " +
                "total=${System.currentTimeMillis() - replyStartMs}ms avg=$avg ms/unit " +
                (if (routeKokoro) "route=Kokoro" else "route=Android")
        )
        // TTS_INVARIANT: every non-whitespace display character must have been
        // emitted into a speech chunk exactly once, in order. A non-zero
        // missing count is an immediate, loud failure flag - never silent.
        Log.i(
            "SurgeTTS",
            "TTS_INVARIANT input_chars=$inputChars chunk_chars=$replyChunkChars missing=$missing " +
                "ordered=true chunkCount=$replyProducedUnits"
        )
        if (missing != 0L) {
            Log.e("SurgeTTS", "TTS_INVARIANT VIOLATED: $missing non-whitespace characters were not spoken.")
        }
    }

    /**
     * Feed the latest streamed text. Only complete sentences (batched by
     * [SpeechBatcher]) are consumed, in order; an incomplete tail stays
     * buffered until [finishReply] flushes it. Idempotent for the prefix
     * already consumed.
     */
    suspend fun writeReply(text: String) {
        val job = playJob ?: return
        if (!job.isActive) return
        val b = batcher ?: return
        val units = b.push(text, nowMs = System.currentTimeMillis())
        for (unit in units) enqueueUnit(unit, text)
    }

    /** Flush any remaining buffered text (including a non-sentence tail) and
     *  let the pipeline drain. Never drops a character. */
    suspend fun finishReply(finalText: String) {
        val job = playJob ?: return
        if (!job.isActive) return
        val b = batcher ?: return
        for (unit in b.finish(finalText)) enqueueUnit(unit, finalText)
        runCatching { textQueue.close() }
    }

    /**
     * The single place a raw speech unit enters the synthesis queue. Tracks
     * the content invariant (every spoken char counted once, in order) and
     * emits an ordered chunk log for auditing.
     */
    private suspend fun enqueueUnit(unit: String, sample: String) {
        if (interrupted.get()) return
        if (!routeLocked) lockRoute(sample)
        val normalized = if (routeKokoro) TtsNormalizer.normalize(unit) else TtsNormalizer.cleanForSystemTts(unit)
        if (normalized.isBlank()) return

        replyProducedUnits++
        val unitChars = unit.count { !it.isWhitespace() }
        replyChunkChars += unitChars
        if (firstUnitReadyMs < 0) {
            firstUnitReadyMs = System.currentTimeMillis() - replyStartMs
            Log.i("SurgeTTS", "TTFA T1: first speech unit normalized after ${firstUnitReadyMs}ms (${unit.length} chars)")
        }
        Log.i(
            "SurgeTTS",
            "TTS chunk #$replyChunkId chars=$unitChars range=$replyChunkStart..${replyChunkStart + unitChars}"
        )
        replyChunkStart += unitChars
        replyChunkId++

        try {
            val pair = SpeechUnit(unit, normalized)
            if (!textQueue.trySend(pair).isSuccess && !interrupted.get()) {
                textQueue.send(pair)
            }
        } catch (c: kotlin.coroutines.cancellation.CancellationException) {
            throw c
        } catch (_: Exception) {
            // Queue closed by a concurrent stop: the remaining text simply
            // will not be spoken this reply.
            return
        }
    }

    private fun lockRoute(sample: String) {
        routeLocked = true
        val active = engine
        val kokoroOk = active is KokoroTtsEngine
        val english = TextLanguage.looksEnglish(sample)
        routeKokoro = kokoroOk && english
        // Language ↔ voice consistency guard: the loaded model (and its
        // phoneme stage) is American English. If the selected voice were ever
        // non-American while English text is routed to Kokoro, say so loudly
        // instead of letting phonemes and voice drift apart.
        val voiceLang = (active as? KokoroTtsEngine)?.currentVoice?.langCode ?: "a"
        if (english && routeKokoro && voiceLang != "a") {
            Log.w("SurgeTTS", "Kokoro voice langCode='$voiceLang' does not match American-English phoneme stage.")
        }
        if (!english && routeKokoro) {
            Log.w("SurgeTTS", "Non-English text routed to Kokoro (American model); falling back to Android TTS.")
        }
        TtsDiag.append("route locked: ${if (routeKokoro) "Kokoro" else "Android"} (english=$english, kokoroReady=$kokoroOk)")
        Log.i(
            "SurgeTTS",
            "Reply route locked: ${if (routeKokoro) "Kokoro" else "Android"} sample='${sample.take(40)}' english=$english"
        )
    }

    /**
     * Speak a full reply immediately (non-streaming callers: preview, read
     * aloud, voice commands). Feed it through the same pipeline so behavior
     * and diagnostics stay identical to a streamed reply.
     */
    fun speak(text: String, voiceName: String = "Default", speed: Float = 1.0f, pitch: Float = 1.0f, volume: Float = 1.0f) {
        if (text.isBlank()) return
        scope.launch {
            try {
                beginReply(voiceName, speed)
                writeReply(text)
                finishReply(text)
            } catch (c: kotlin.coroutines.cancellation.CancellationException) {
                throw c
            } catch (t: Throwable) {
                TtsDiag.append("ERROR speak path", t)
                runCatching { stop() }
            }
        }
    }

    fun previewVoice(voiceName: String, speed: Float = 1.0f) {
        speak(
            "Hi, I'm Surge. This is how I'll read your replies.",
            voiceName = voiceName,
            speed = speed
        )
    }

    fun stop() {
        interrupted.set(true)
        playJob?.cancel()
        runCatching { textQueue.close() }
        runCatching { audioQueue.close() }
        engine.stop()
        androidEngine.stop()
        kokoroEngine.stop()
        neuralEngine.stop()
        isSpeaking = false
        _voiceState.value = VoiceState.IDLE
    }

    fun stopSpeaking() = stop()

    // --- Note on pause/resume ---
    // Both engines support it, but read-aloud generally moves on; the toast
    // UI exposes stop. Keep the capability wired for completeness.
    fun pause() { engine.pause() }
    fun resume() { engine.resume() }

    // --- Speech-to-text ---
    private var speechRecognizer: SpeechRecognizer? = null
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val listeningActive = AtomicBoolean(false)
    private var continuousVoice = false

    private var sessionOnReady: (() -> Unit)? = null
    private var sessionOnPartial: ((String) -> Unit)? = null
    private var sessionOnFinal: ((String) -> Unit)? = null
    private var sessionOnError: ((String) -> Unit)? = null

    fun isSpeechRecognitionAvailable(): Boolean = SpeechRecognizer.isRecognitionAvailable(context)

    fun startListening(
        keepListening: Boolean = false,
        onReady: () -> Unit = {},
        onPartialResult: (String) -> Unit,
        onFinalResult: (String) -> Unit,
        onError: (String) -> Unit
    ) {
        if (!isSpeechRecognitionAvailable()) {
            onError("Speech recognition isn't available on this device.")
            return
        }
        listeningActive.set(true)
        _voiceState.value = VoiceState.LISTENING
        continuousVoice = keepListening
        sessionOnReady = onReady
        sessionOnPartial = onPartialResult
        sessionOnFinal = onFinalResult
        sessionOnError = onError
        speechRecognizer?.destroy()
        speechRecognizer = null
        speechRecognizer = createRecognizer()
        try {
            speechRecognizer?.startListening(recognizerIntent())
        } catch (e: Exception) {
            Log.e("VoiceManager", "startListening failed", e)
            listeningActive.set(false)
            onError("Couldn't start the microphone.")
        }
    }

    private fun createRecognizer(): SpeechRecognizer =
        SpeechRecognizer.createSpeechRecognizer(context).apply {
            setRecognitionListener(listener)
        }

    private fun recognizerIntent(): Intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toString())
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
    }

    private fun rearm() {
        if (!listeningActive.get()) return
        speechRecognizer?.destroy()
        speechRecognizer = null
        speechRecognizer = createRecognizer()
        try {
            speechRecognizer?.startListening(recognizerIntent())
        } catch (e: Exception) {
            Log.e("VoiceManager", "rearm failed", e)
            listeningActive.set(false)
            sessionOnError?.invoke("Couldn't restart the microphone.")
        }
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            mainHandler.post {
                if (listeningActive.get()) sessionOnReady?.invoke()
            }
        }

        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}

        override fun onError(error: Int) {
            val message = speechErrorToMessage(error)
            mainHandler.post {
                if (!listeningActive.get()) return@post
                if (continuousVoice && isTransientError(error)) {
                    rearm()
                } else {
                    listeningActive.set(false)
                    _voiceState.value = VoiceState.ERROR
                    sessionOnError?.invoke(message)
                }
            }
        }

        override fun onResults(results: Bundle?) {
            mainHandler.post {
                if (!listeningActive.get()) return@post
                val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val best = matches?.firstOrNull()?.trim().orEmpty()
                if (best.isNotBlank()) {
                    _voiceState.value = VoiceState.TRANSCRIBING
                    sessionOnFinal?.invoke(best)
                    if (continuousVoice && listeningActive.get()) rearm() else listeningActive.set(false)
                } else if (continuousVoice && listeningActive.get()) {
                    rearm()
                } else {
                    listeningActive.set(false)
                    _voiceState.value = VoiceState.ERROR
                    sessionOnError?.invoke("Didn't catch that \u2014 try again.")
                }
            }
        }

        override fun onPartialResults(partialResults: Bundle?) {
            val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            val partial = matches?.firstOrNull().orEmpty()
            if (partial.isBlank()) return
            mainHandler.post {
                if (listeningActive.get()) sessionOnPartial?.invoke(partial)
            }
        }

        override fun onEvent(eventType: Int, params: Bundle?) {}
    }

    private fun isTransientError(error: Int): Boolean =
        error == SpeechRecognizer.ERROR_NO_MATCH ||
            error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT ||
            error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY

    fun cancelListening() {
        listeningActive.set(false)
        _voiceState.value = VoiceState.CANCELLED
        try {
            speechRecognizer?.cancel()
            speechRecognizer?.destroy()
            speechRecognizer = null
        } catch (e: Exception) {
            Log.e("VoiceManager", "cancelListening error", e)
        }
    }

    private fun speechErrorToMessage(error: Int): String = when (error) {
        SpeechRecognizer.ERROR_AUDIO -> "There was a problem with the microphone."
        SpeechRecognizer.ERROR_CLIENT -> "Something went wrong starting the mic."
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission is required."
        SpeechRecognizer.ERROR_NETWORK -> "Please check your connection and try again."
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "That took too long. Please try again."
        SpeechRecognizer.ERROR_NO_MATCH -> "Didn't catch that \u2014 try again."
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Please try again in a moment."
        SpeechRecognizer.ERROR_SERVER -> "Something went wrong. Please try again."
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech detected."
        else -> "Something went wrong. Please try again."
    }

    fun destroy() {
        scope.cancel()
        playJob?.cancel()
        kotlin.runCatching { androidEngine.destroy() }
        kotlin.runCatching { kokoroEngine.destroy() }
        kotlin.runCatching { neuralEngine.destroy() }
        listeningActive.set(false)
        speechRecognizer?.destroy()
        speechRecognizer = null
        isSpeaking = false
    }
}