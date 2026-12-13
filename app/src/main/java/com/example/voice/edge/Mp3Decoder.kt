package com.example.voice.edge

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import kotlin.math.roundToInt

/**
 * Decodes Edge's `audio-24khz-48kbitrate-mono-mp3` stream into float PCM for
 * Surge's existing single playback pipeline ([com.example.voice.AudioPlayer]).
 *
 * MP3 has no in-memory extractor on Android, so each sentence is written to a
 * short-lived cache file. Files are removed in a `finally` block even on
 * failure.
 */
object Mp3Decoder {

    private const val TIMEOUT_US = 20_000L

    fun decodeToPcm16(
        mp3: ByteArray,
        cacheDir: File,
        targetSampleRate: Int = 24_000
    ): FloatArray {
        if (mp3.isEmpty()) return FloatArray(0)
        val file = File.createTempFile("edge_tts_", ".mp3", cacheDir)
        return try {
            file.writeBytes(mp3)
            decodeFile(file, targetSampleRate)
        } finally {
            runCatching { file.delete() }
        }
    }

    private fun decodeFile(file: File, targetSampleRate: Int): FloatArray {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(file.absolutePath)
            var trackIndex = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val candidate = extractor.getTrackFormat(i)
                val mime = candidate.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    trackIndex = i
                    format = candidate
                    break
                }
            }
            require(trackIndex >= 0 && format != null) { "No audio track in Edge response" }
            extractor.selectTrack(trackIndex)

            val mime = format.getString(MediaFormat.KEY_MIME)!!
            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            var sourceRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            } else 24_000
            val samples = ArrayList<ShortArray>(32)
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false

            while (!outputDone) {
                if (!inputDone) {
                    val inIndex = codec.dequeueInputBuffer(TIMEOUT_US)
                    if (inIndex >= 0) {
                        val buffer = codec.getInputBuffer(inIndex)
                        if (buffer == null) {
                            inputDone = true
                        } else {
                            val size = extractor.readSampleData(buffer, 0)
                            if (size < 0) {
                                codec.queueInputBuffer(
                                    inIndex, 0, 0, 0,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                )
                                inputDone = true
                            } else {
                                codec.queueInputBuffer(
                                    inIndex, 0, size, extractor.sampleTime, 0
                                )
                                extractor.advance()
                            }
                        }
                    }
                }

                val outIndex = codec.dequeueOutputBuffer(info, TIMEOUT_US)
                when {
                    outIndex >= 0 -> {
                        if (info.size > 0) {
                            val out = codec.getOutputBuffer(outIndex)
                            if (out != null) {
                                out.position(info.offset)
                                out.limit(info.offset + info.size)
                                val shorts = ShortArray(info.size / 2)
                                out.asShortBuffer().get(shorts)
                                samples.add(shorts)
                            }
                        }
                        codec.releaseOutputBuffer(outIndex, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                            outputDone = true
                        }
                    }

                    outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outFormat = codec.outputFormat
                        if (outFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            sourceRate = outFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        }
                    }

                    outIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                        if (inputDone) {
                            // Give the decoder a few more chances, then stop.
                        }
                    }
                }
            }

            val total = samples.sumOf { it.size }
            if (total == 0) return FloatArray(0)
            val pcm = ShortArray(total)
            var offset = 0
            for (chunk in samples) {
                chunk.copyInto(pcm, offset)
                offset += chunk.size
            }
            val asFloat = FloatArray(pcm.size) { (pcm[it] / 32768f) }
            return if (sourceRate == targetSampleRate) {
                asFloat
            } else {
                resample(asFloat, sourceRate, targetSampleRate)
            }
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    /** Linear resampler; output rate differs only on unusual OEM decoders. */
    private fun resample(input: FloatArray, from: Int, to: Int): FloatArray {
        if (input.isEmpty() || from <= 0 || to <= 0) return input
        val outSize = (input.size.toLong() * to / from).toInt().coerceAtLeast(1)
        val output = FloatArray(outSize)
        val step = from.toDouble() / to.toDouble()
        for (i in 0 until outSize) {
            val position = i * step
            val left = position.toInt().coerceIn(0, input.size - 1)
            val right = (left + 1).coerceAtMost(input.size - 1)
            val fraction = position - left
            output[i] = (input[left] * (1 - fraction) + input[right] * fraction).toFloat()
        }
        return output
    }
}
