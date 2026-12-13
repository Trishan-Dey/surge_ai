package com.example.wake.audio

/**
 * The one audio format every wake-word option in this project takes: 16 kHz,
 * mono, signed 16-bit PCM — the same shape a 1280-sample `AudioRecord` read
 * produces in 80 ms.
 */
object WakeAudioFormat {
    const val SAMPLE_RATE = 16_000
    const val CHANNELS = 1
    const val BITS_PER_SAMPLE = 16

    /** 80 ms at 16 kHz. */
    const val SAMPLE_COUNT_PER_READ = 1_280
}

/**
 * Assembles fixed-size PCM frames from arbitrarily sized reads.
 *
 * `AudioRecord.read` is not guaranteed to return the requested count, and
 * callers may also feed trailing samples; this keeps the remainder between
 * calls so downstream stages always see exactly [frameSize] samples.
 *
 * Emitted arrays are copies that the caller owns.
 */
class PcmFramer(val frameSize: Int = WakeAudioFormat.SAMPLE_COUNT_PER_READ) {

    init {
        require(frameSize > 0) { "frameSize must be positive" }
    }

    private val pending = ShortArray(frameSize)
    private var filled = 0

    /** Samples buffered but not yet part of a complete frame. */
    val partialCount: Int get() = filled

    /** Emitted for every complete frame; [onFrame] receives a fresh array. */
    fun push(
        samples: ShortArray,
        offset: Int = 0,
        length: Int = samples.size,
        onFrame: (ShortArray) -> Unit
    ): Int {
        require(offset >= 0 && length >= 0 && offset + length <= samples.size) {
            "range $offset+$length outside ${samples.size}"
        }

        var pos = offset
        val end = offset + length
        var produced = 0

        while (pos < end) {
            val take = minOf(end - pos, frameSize - filled)
            System.arraycopy(samples, pos, pending, filled, take)
            filled += take
            pos += take
            if (filled == frameSize) {
                onFrame(pending.copyOf())
                produced++
                filled = 0
            }
        }
        return produced
    }

    fun reset() {
        filled = 0
    }
}
