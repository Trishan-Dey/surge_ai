package com.example.voice

/**
 * The SINGLE chunking authority for the TTS pipeline.
 *
 * All streamed reply text passes through here; nothing else decides what text
 * becomes which speech unit, so there is exactly one place a sentence can be
 * cut (or not cut). It replaces the previous two-layer scheme where
 * [VoiceManager.writeReply] cut complete sentences and then fed each one to
 * [VoiceChunker.sentences] a second time - that double pass meant every "."
 * was both a streaming boundary and an inference boundary, doubling the
 * model's own end-of-sentence silence.
 *
 * Behaviour:
 *  - units are emitted strictly in input order, partitioning the fed text:
 *      concat(all units) == fed text with only surrounding whitespace removed;
 *  - the FIRST complete sentence is emitted immediately (low time-to-first
 *    audio), then sentences are BATCHED into units of roughly
 *    [targetTokens] tokens (never exceeding [maxTokens]) so punctuation pauses
 *    inside a unit are the model's own, not chunk-edge artefacts;
 *  - a batch is never cut mid-spoken: only complete sentences (via
 *    [VoiceChunker.findSentenceCut]) join a unit;
 *  - a held batch is never allowed to go silent waiting for [targetTokens]:
 *    [flushAfterMs] after a sentence entered the batch, it is flushed anyway,
 *    so streaming speech keeps flowing without holding the tail hostage until
 *    [finish];
 *  - any remnant that is not a complete sentence is buffered and flushed by
 *    [finish].
 *
 * Token budget is measured on the NORMALIZED, phonemized form of the candidate
 * text - the same number the model will actually see - so batching cannot
 * accidentally feed an over-long unit to a fixed 510-token input. The
 * [KokoroTtsEngine] splitter remains as the final safety net for the rare
 * sentence that alone overflows the cap.
 *
 * Pure Kotlin, unit-testable (phonemizer + tokenizer both run on the JVM).
 */
class SpeechBatcher(
    private val targetTokens: Int = 180,
    private val maxTokens: Int = 470,
    /** First unit is emitted alone unless it is this short and the next
     *  sentence is already available, in which case both speak together. */
    private val tinyFirstThreshold: Int = 24,
    /** A pending batch of complete sentences is flushed automatically once it
     *  has been held this long, so speech never stalls mid-reply waiting for
     *  the batch to reach [targetTokens] (or for [finish]). */
    private val flushAfterMs: Long = 750
) {

    private var consumed = 0
    private var pending = mutableListOf<String>()
    private var pendingTokens = 0
    private var firstEmitted = false
    private var pendingSinceMs = Long.MAX_VALUE

    /** Total non-whitespace display characters fed so far (invariant input). */
    var fedChars: Long = 0L
        private set

    /**
     * Feed newly accumulated streamed text (always the full, growing prefix,
     * exactly as the AI stream delivers it). Returns the raw units ready to be
     * enqueued now, in order. Idempotent for already-consumed prefixes.
     *
     * `fedChars` is the non-whitespace size of the longest text seen so far
     * (a fully-covering growing prefix is monotone, so this is exactly the
     * reply's content size and cannot double-count). `consumed` advances only
     * past EMITTED sentence text; a non-sentence remnant stays un-emitted (but
     * counted) until [finish] speaks it, so nothing is ever dropped or repeated.
     */
    fun push(text: String, nowMs: Long = System.currentTimeMillis()): List<String> {
        fedChars = fedChars.coerceAtLeast(text.count { !it.isWhitespace() }.toLong())
        // Time-based flush: complete sentences that have been held in the
        // pending batch long enough are spoken now, even if no new sentence
        // completed this push, so a slow stream never goes silent.
        val staleFlush = if (pending.isNotEmpty() && nowMs - pendingSinceMs >= flushAfterMs) {
            flushPending()
        } else emptyList()
        if (text.length <= consumed) return staleFlush
        var leftover = text.substring(consumed)
        val sentences = mutableListOf<String>()
        while (true) {
            val cut = VoiceChunker.findSentenceCut(leftover) ?: break
            val sentence = leftover.substring(0, cut).trim()
            leftover = leftover.substring(cut)
            consumed = text.length - leftover.length
            if (sentence.isNotEmpty()) sentences.add(sentence)
        }
        if (sentences.isEmpty()) return staleFlush
        return staleFlush + batchSentences(sentences, nowMs)
    }

    /**
     * Flush every remaining buffered sentence plus the untruncated tail of
     * [finalText] (the non-sentence remnant is still spoken - never dropped).
     * Returns the final raw unit(s), in order.
     */
    fun finish(finalText: String): List<String> {
        fedChars = fedChars.coerceAtLeast(finalText.count { !it.isWhitespace() }.toLong())
        if (finalText.length > consumed) {
            var leftover = finalText.substring(consumed)
            val sentences = mutableListOf<String>()
            while (true) {
                val cut = VoiceChunker.findSentenceCut(leftover) ?: break
                val sentence = leftover.substring(0, cut).trim()
                leftover = leftover.substring(cut)
                if (sentence.isNotEmpty()) sentences.add(sentence)
            }
            val tail = leftover.trim()
            if (tail.isNotEmpty()) sentences.add(tail)
            consumed = finalText.length
            if (sentences.isNotEmpty()) {
                return batchSentences(sentences, System.currentTimeMillis()) + flushPending()
            }
        }
        return flushPending()
    }

    /**
     * Group complete sentences into speech units: first sentence alone (unless
     * tiny and a second is handily available), then batches up to the token
     * budget. Emits any accumulated pending batch first. A batch that starts
     * now stamps [pendingSinceMs] so the caller's time-based flush can release
     * it after [flushAfterMs] instead of holding it until [targetTokens].
     */
    private fun batchSentences(sentences: List<String>, nowMs: Long): List<String> {
        val out = mutableListOf<String>()
        val pre = flushPending()
        if (pre.isNotEmpty()) out += pre

        var i = 0
        while (i < sentences.size) {
            val firstForReply = !firstEmitted
            if (firstForReply) {
                firstEmitted = true
                val tok = estimate(sentences[i])
                val canJoin = tok < tinyFirstThreshold && i + 1 < sentences.size
                if (canJoin) {
                    val joined = "${sentences[i]} ${sentences[i + 1]}"
                    if (estimate(joined) <= maxTokens) {
                        out.add(joined)
                        i += 2
                        continue
                    }
                }
                out.add(sentences[i])
                i++
                continue
            }
            val tok = estimate(sentences[i])
            if (pending.isEmpty()) {
                pending.add(sentences[i])
                pendingTokens = tok
                pendingSinceMs = nowMs
            } else if (pendingTokens + tok <= maxTokens) {
                pending.add(sentences[i])
                pendingTokens += tok
            } else {
                out += flushPending()
                pending.add(sentences[i])
                pendingTokens = tok
                pendingSinceMs = nowMs
            }
            if (pendingTokens >= targetTokens) out += flushPending()
            i++
        }
        return out
    }

    private fun flushPending(): List<String> {
        if (pending.isEmpty()) return emptyList()
        val out = listOf(pending.joinToString(" ").trim())
        pending = mutableListOf()
        pendingTokens = 0
        return out
    }

    /** Token estimate of the normalized + phonemized text the model sees. */
    internal fun estimate(text: String): Int =
        try {
            val norm = TtsNormalizer.normalize(text)
            val phones = KokoroPhonemizer.phonemize(norm)
            if (phones.isBlank()) 0 else KokoroTokenizer.encode(phones).second
        } catch (_: Throwable) {
            text.length / 3
        }
}