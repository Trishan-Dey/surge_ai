package com.example.voice.edge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Fixed vectors produced by `edge-tts` 7.4.2 `generate_sec_ms_gec_v2`.
 * If Microsoft changes the Sec-MS-GEC scheme these fail immediately.
 */
class EdgeTtsTokenTest {

    @Test
    fun matchesReferenceVectorAt2000() {
        assertEquals(
            "2CD23A2CA0B2595A-F3C846C370E05F9CC83ACC5F995C5F5D87A4D0F14CE8936A0F902E64099E38A2",
            EdgeTtsToken.generate(1_700_000_000L)
        )
    }

    @Test
    fun matchesReferenceVectorAtEpoch() {
        assertEquals(
            "52BC7A17B50DFEC9-28C4394775C8751CD2F6859C030C06DB1489ACAB3B3A7651831FC26895177ED6",
            EdgeTtsToken.generate(0L)
        )
    }

    @Test
    fun matchesReferenceVector2025() {
        assertEquals(
            "B538F7BBB3CD8361-E46801D7149FAB338E06D8EE425515989069F4E177D2D6E7B0E7B586BD9F1D86",
            EdgeTtsToken.generate(1_765_000_000L)
        )
    }

    @Test
    fun tokenIsStableInsideFiveMinuteWindow() {
        val a = EdgeTtsToken.generate(1_765_000_000L)
        val b = EdgeTtsToken.generate(1_765_000_123L)
        assertEquals(a, b)
    }

    @Test
    fun shapeIsSixteenDashSixtyFourUppercaseHex() {
        val token = EdgeTtsToken.generate(1_700_000_000L)
        val parts = token.split('-')
        assertEquals(2, parts.size)
        assertEquals(16, parts[0].length)
        assertEquals(64, parts[1].length)
        val hex = Regex("^[0-9A-F]+$")
        assertTrue(hex.matches(parts[0]))
        assertTrue(hex.matches(parts[1]))
    }
}
