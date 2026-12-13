package com.example.voice.edge

/**
 * Faithful Kotlin port of the `Sec-MS-GEC` v2 token used by Microsoft Edge's
 * neural read-aloud endpoint (the same algorithm shipped in `edge-tts` 7.4.x).
 *
 * The token is NOT a plain SHA-256: Microsoft derives it from a deliberately
 * scrambled SHA-256 variant plus a "CS64" mixing pass over the same input. It
 * is reproduced here exactly, with fixed test vectors, so a protocol change
 * fails loudly in unit tests instead of silently at runtime.
 *
 * Input string: `"<windows_ticks><TRUSTED_CLIENT_TOKEN>"`, where windows_ticks
 * is 100 ns units since 1601-01-01, floored to a 5-minute boundary.
 */
object EdgeTtsToken {

    const val TRUSTED_CLIENT_TOKEN = "6A5AA1D4EAFF4E9FB37E23D68491D6F4"

    /** Seconds between 1601-01-01 and 1970-01-01. */
    private const val WINDOWS_EPOCH_SECONDS = 11_644_473_600L

    /** 100 ns ticks per second (S_TO_NS / 100). */
    private const val TICKS_PER_SECOND = 10_000_000L

    private const val WINDOW_SECONDS = 300L
    private const val MASK = 0xFFFFFFFFL

    /**
     * Generate the token for [unixSeconds] (defaults to now). The clock is
     * floored to the 5-minute window required by the service.
     */
    fun generate(unixSeconds: Long = System.currentTimeMillis() / 1000L): String {
        val window = Math.floorDiv(
            unixSeconds + WINDOWS_EPOCH_SECONDS,
            WINDOW_SECONDS
        ) * WINDOW_SECONDS
        val ticks = window * TICKS_PER_SECOND
        return generateFromTicks(ticks)
    }

    /** Exposed for tests: build a token from raw 100 ns ticks. */
    fun generateFromTicks(ticks: Long): String {
        val input = "$ticks$TRUSTED_CLIENT_TOKEN".toByteArray(Charsets.US_ASCII)
        val digest = sha256Digest(input)
        val (low, high) = cs64Digest(input, digest)
        return "${hex16(low)}${hex16(high)}-${digest.toHexUpper()}"
    }

    // ------------------------------------------------------------------
    // SHA-256 variant
    // ------------------------------------------------------------------

    private val SHA256_INITIAL = longArrayOf(
        0x6A09E667L, 0xBB67AE85L, 0x3C6EF372L, 0xA54FF53AL,
        0x510E527FL, 0x9B05688CL, 0x1F83D9ABL, 0x5BE0CD19L
    )

    private val SHA256_STATE = longArrayOf(
        0xFD9FBEA2L, 0x91243CE7L, 0xBE499094L, 0xCD2E1E0AL,
        0x6C006F49L, 0x04BD35ABL, 0xFEB0A7E4L, 0x03EFFBD2L
    )

    private val SHA256_SCHEDULE = longArrayOf(
        0xEB24BF9EL, 0x1558691FL, 0xA0C09EE2L, 0x0CFA32BAL,
        0xA622EE8CL, 0xD1DD9491L, 0xC0DD25A0L, 0xF9E70AB6L,
        0xF0C31573L, 0x7058CE4EL, 0x7188E606L, 0x00E5AB33L,
        0xD258B060L, 0x72766564L
    )

    private val SHA256_ROUND_CONSTANTS = longArrayOf(
        0x428A2F98L, 0x71374491L, 0xB5C0FBCFL, 0xE9B5DBA5L,
        0x3956C25BL, 0x59F111F1L, 0x923F82A4L, 0xAB1C5ED5L,
        0xD807AA98L, 0x12835B01L, 0x243185BEL, 0x550C7DC3L,
        0x72BE5D74L, 0x80DEB1FEL, 0x9BDC06A7L, 0xC19BF174L,
        0xE49B69C1L, 0xEFBE4786L, 0x0FC19DC6L, 0x240CA1CCL,
        0x2DE92C6FL, 0x4A7484AAL, 0x5CB0A9DCL, 0x76F988DAL,
        0x983E5152L, 0xA831C66DL, 0xB00327C8L, 0xBF597FC7L,
        0xC6E00BF3L, 0xD5A79147L, 0x06CA6351L, 0x14292967L,
        0x27B70A85L, 0x2E1B2138L, 0x4D2C6DFCL, 0x53380D13L,
        0x650A7354L, 0x766A0ABBL, 0x81C2C92EL, 0x92722C85L,
        0xA2BFE8A1L, 0xA81A664BL, 0xC24B8B70L, 0xC76C51A3L,
        0xD192E819L, 0xD6990624L, 0xF40E3585L, 0x106AA070L,
        0x19A4C116L, 0x1E376C08L, 0x2748774CL, 0x34B0BCB5L,
        0x391C0CB3L, 0x4ED8AA4AL, 0x5B9CCA4FL, 0x682E6FF3L,
        0x748F82EEL, 0x78A5636FL, 0x84C87814L, 0x8CC70208L,
        0x90BEFFFAL, 0xA4506CEBL, 0xBEF9A3F7L, 0xC67178F2L
    )

    private const val SHA256_ADJUSTMENT = 0xC9DC06A7L
    private const val SHA256_SIGMA0_ADJUSTMENT = 0x059C0B80L
    private const val SHA256_SIGMA1_ADJUSTMENT = 0x000B92C0L

    private val SHA256_BLOCK_CONSTANTS: LongArray = LongArray(64) { index ->
        when {
            index < 14 -> SHA256_ROUND_CONSTANTS[index]
            index == 14 -> SHA256_ADJUSTMENT
            else -> SHA256_ROUND_CONSTANTS[index]
        }
    }

    private fun sha256Digest(data: ByteArray): ByteArray {
        require(data.size >= 7) { "Token salt must contain at least seven bytes" }
        val length = 57 + data.size
        val tail = data.copyOfRange(7, data.size)
        val zeroCount = ((55 - length) % 64 + 64) % 64
        val padded = ByteArray(tail.size + 1 + zeroCount + 8)
        tail.copyInto(padded, 0)
        padded[tail.size] = 0x80.toByte()
        val bitLength = length.toLong() * 8L
        for (i in 0 until 8) {
            padded[padded.size - 1 - i] = ((bitLength ushr (8 * i)) and 0xFF).toByte()
        }

        var state = sha256Init(data)
        var offset = 0
        while (offset < padded.size) {
            val words = LongArray(64)
            for (i in 0 until 16) {
                val p = offset + i * 4
                words[i] = ((padded[p].toLong() and 0xFF) shl 24) or
                    ((padded[p + 1].toLong() and 0xFF) shl 16) or
                    ((padded[p + 2].toLong() and 0xFF) shl 8) or
                    (padded[p + 3].toLong() and 0xFF)
            }
            expandSha256Schedule(words)
            val working = sha256Rounds(state, words, 0)
            state = LongArray(8) { (state[it] + working[it]) and MASK }
            offset += 64
        }

        val out = ByteArray(32)
        for (i in 0 until 8) {
            val v = state[i]
            out[i * 4] = ((v ushr 24) and 0xFF).toByte()
            out[i * 4 + 1] = ((v ushr 16) and 0xFF).toByte()
            out[i * 4 + 2] = ((v ushr 8) and 0xFF).toByte()
            out[i * 4 + 3] = (v and 0xFF).toByte()
        }
        return out
    }

    private fun sha256Init(data: ByteArray): LongArray {
        val words = LongArray(64)
        words[14] = ((data[0].toLong() and 0xFF) shl 16) or
            ((data[1].toLong() and 0xFF) shl 8) or
            (data[2].toLong() and 0xFF)
        words[15] = ((data[3].toLong() and 0xFF) shl 24) or
            ((data[4].toLong() and 0xFF) shl 16) or
            ((data[5].toLong() and 0xFF) shl 8) or
            (data[6].toLong() and 0xFF)
        for (index in 16..29) {
            var value = SHA256_SCHEDULE[index - 16]
            if (index - 2 >= 14) {
                val sigma = sigma1(words[index - 2])
                value += if (index == 16) sigma xor SHA256_SIGMA1_ADJUSTMENT else sigma
            }
            if (index - 7 >= 14) value += words[index - 7]
            if (index - 15 >= 14) {
                val sigma = sigma0(words[index - 15])
                value += if (index == 29) sigma xor SHA256_SIGMA0_ADJUSTMENT else sigma
            }
            words[index] = value and MASK
        }
        words[30] = (
            sigma1(words[28]) + words[23] + sigma0(words[15]) + words[14] +
                SHA256_ADJUSTMENT - SHA256_ROUND_CONSTANTS[14]
            ) and MASK
        expandSha256Schedule(words, 31)
        val working = sha256Rounds(SHA256_STATE, words, 14)
        return LongArray(8) { (SHA256_INITIAL[it] + working[it]) and MASK }
    }

    private fun expandSha256Schedule(words: LongArray, firstWord: Int = 16) {
        for (index in firstWord until 64) {
            val x = words[index - 2]
            val y = words[index - 15]
            val s1 = (x ushr 17) xor (x shl 15) xor (x ushr 19) xor
                (x shl 13) xor (x ushr 10)
            val s0 = (y ushr 7) xor (y shl 25) xor (y ushr 18) xor
                (y shl 14) xor (y ushr 3)
            words[index] = (s1 + words[index - 7] + s0 + words[index - 16]) and MASK
        }
    }

    private fun sha256Rounds(state: LongArray, words: LongArray, firstRound: Int): LongArray {
        var a = state[0]
        var b = state[1]
        var c = state[2]
        var d = state[3]
        var e = state[4]
        var f = state[5]
        var g = state[6]
        var h = state[7]
        val constants = if (firstRound == 14) SHA256_BLOCK_CONSTANTS else SHA256_ROUND_CONSTANTS

        for (index in firstRound until 64) {
            val s1 = rotr(e, 6) xor rotr(e, 11) xor rotr(e, 25)
            val ch = g xor (e and (f xor g))
            val t1 = (h + s1 + ch + constants[index] + words[index]) and MASK
            val s0 = rotr(a, 2) xor rotr(a, 13) xor rotr(a, 22)
            val maj = (a and b) or (c and (a or b))
            val t2 = (s0 + maj) and MASK
            h = g
            g = f
            f = e
            e = (d + t1) and MASK
            d = c
            c = b
            b = a
            a = (t1 + t2) and MASK
        }
        return longArrayOf(a, b, c, d, e, f, g, h)
    }

    private fun sigma0(value: Long): Long =
        ((value ushr 7) xor (value shl 25) xor (value ushr 18) xor
            (value shl 14) xor (value ushr 3)) and MASK

    private fun sigma1(value: Long): Long =
        ((value ushr 17) xor (value shl 15) xor (value ushr 19) xor
            (value shl 13) xor (value ushr 10)) and MASK

    private fun rotr(value: Long, bits: Int): Long =
        ((value ushr bits) or (value shl (32 - bits))) and MASK

    // ------------------------------------------------------------------
    // CS64 mixing pass
    // ------------------------------------------------------------------

    private val CS64_COEFFICIENTS = longArrayOf(
        0xE82E91B1L, 0xB32700D0L,
        0x44DE24C6L, 0x88DFF51DL,
        0x3BEB65BCL, 0x29514038L,
        0xC89C5933L, 0xB328CBDFL,
        0x8D1EC211L, 0xD405B4D5L,
        0x314EF5D5L, 0x26E55F3CL,
        0xE92491B1L, 0x607801C6L,
        0xF0A5B9D5L, 0x82B2C1FBL,
        0x06064CF3L, 0xFA51A3DAL,
        0xDA79FA60L, 0x207CC464L,
        0xBED20560L, 0x3C3C74F3L,
        0x89F9C9F8L, 0xD2D14B61L,
        0x35FA38C6L, 0xBB04A2C1L,
        0xCB49E3C6L, 0xC5626167L
    )

    private const val CS64_FACTOR = 0x82893933L
    private const val CS64_ADJUSTMENT0 = 0xF2F90B1AL
    private const val CS64_ADJUSTMENT1 = 0x0B1A0000L

    /** Returns the two CS64 words that are packed little-endian into hex. */
    private fun cs64Digest(data: ByteArray, digest: ByteArray): Pair<Long, Long> {
        var keyA = littleEndianU32(digest, 0) or 1L
        var keyB = littleEndianU32(digest, 4) or 1L
        val factors = longArrayOf(
            (keyA * CS64_FACTOR) and MASK,
            (keyB * CS64_FACTOR) and MASK
        )

        val terms = ArrayList<Long>()
        val offsets = ArrayList<Long>()
        for (i in CS64_COEFFICIENTS.indices step 2) {
            terms.add((CS64_COEFFICIENTS[i] * factors[(i / 2) % 2]) and MASK)
            offsets.add(CS64_COEFFICIENTS[i + 1])
        }

        val mixed = ByteArray(data.size + 1)
        data.copyInto(mixed, 1)
        val words = wordsLe4Even(mixed)
        for (index in words.indices) {
            val word = words[index]
            var term = word * (if (index % 2 == 0) keyA else keyB)
            var offset = rol16(word) *
                (if (index % 2 == 0) 0xEF0569FBL else 0xC31713DBL)
            if (index == 0) {
                term += CS64_ADJUSTMENT0 * factors[0]
                offset += CS64_ADJUSTMENT1
            }
            terms.add(term and MASK)
            offsets.add(offset and MASK)
        }

        var swapAcc = 0L
        var swapLast = 0L
        var state = 0L
        var acc = 0L
        var index = 0
        while (index < terms.size - 1) {
            val x = terms[index]
            val y = terms[index + 1]

            var t = rol16((offsets[index] + x) and MASK)
            var q = (t * 0x76F50F34L) and MASK
            swapAcc += (rol16(q) * 0xC3EFEA97L + q) and MASK

            t = rol16((offsets[index + 1] + y) and MASK)
            q = (t * 0x1881CE3CL) and MASK
            swapLast = (rol16(q) * 0x35BD1EC9L + q) and MASK
            swapAcc = (swapAcc + swapLast) and MASK

            state = (state * keyA + x) and MASK
            state = (rol16(state) * 0xCF98B111L) and MASK
            state = (rol16(state) * 0x87085B9FL) and MASK
            state = (rol16(state) * 0x12CEB96DL) and MASK
            state = (rol16(state) * 0x257E1D83L) and MASK
            acc += state

            t = (state * keyB + y) and MASK
            t = (rol16(t) * 0xA27416F5L) and MASK
            t = (rol16(t) * 0xD38396FFL) and MASK
            state = (rol16((rol16(t) * 0x7C932B89L) and MASK) * 0xBFA49F69L) and MASK
            acc = (acc + state) and MASK

            index += 2
        }
        return ((swapLast xor state) and MASK) to ((swapAcc xor acc) and MASK)
    }

    private fun wordsLe4Even(data: ByteArray): LongArray {
        val paddedSize = (data.size + 3) / 4 * 4
        var count = paddedSize / 4
        if (count % 2 == 1) count++
        val out = LongArray(count)
        for (i in 0 until paddedSize / 4) {
            val p = i * 4
            val b0 = if (p < data.size) data[p].toLong() and 0xFF else 0L
            val b1 = if (p + 1 < data.size) data[p + 1].toLong() and 0xFF else 0L
            val b2 = if (p + 2 < data.size) data[p + 2].toLong() and 0xFF else 0L
            val b3 = if (p + 3 < data.size) data[p + 3].toLong() and 0xFF else 0L
            out[i] = b0 or (b1 shl 8) or (b2 shl 16) or (b3 shl 24)
        }
        return out
    }

    private fun littleEndianU32(bytes: ByteArray, offset: Int): Long =
        (bytes[offset].toLong() and 0xFF) or
            ((bytes[offset + 1].toLong() and 0xFF) shl 8) or
            ((bytes[offset + 2].toLong() and 0xFF) shl 16) or
            ((bytes[offset + 3].toLong() and 0xFF) shl 24)

    private fun rol16(value: Long): Long {
        val v = value and MASK
        return ((v shl 16) or (v ushr 16)) and MASK
    }

    private fun hex16(value: Long): String {
        val v = value and MASK
        val bytes = byteArrayOf(
            (v and 0xFF).toByte(),
            ((v ushr 8) and 0xFF).toByte(),
            ((v ushr 16) and 0xFF).toByte(),
            ((v ushr 24) and 0xFF).toByte()
        )
        return bytes.toHexUpper()
    }

    private fun ByteArray.toHexUpper(): String {
        val digits = "0123456789ABCDEF"
        val out = StringBuilder(size * 2)
        for (b in this) {
            val v = b.toInt() and 0xFF
            out.append(digits[v ushr 4]).append(digits[v and 0x0F])
        }
        return out.toString()
    }
}
