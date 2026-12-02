package com.github.damontecres.wholphin.jellytip.tonight

import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Test

class TonightMetaLineTest {
    // 2026-12-02 20:00:00 UTC
    private val now = 1_796_241_600_000L

    @Test
    fun runtimeText() {
        assertEquals("52m", tonightRuntimeText(52))
        assertEquals("2h", tonightRuntimeText(120))
        assertEquals("2h 2m", tonightRuntimeText(122))
    }

    @Test
    fun metaLineHasRuntimeEndAndReason() {
        assertEquals(
            "2h 2m  ·  ends 10:02 pm  ·  new to the library",
            tonightMetaLine(122, false, "new to the library", now, ZoneOffset.UTC),
        )
    }

    @Test
    fun resumeCountsTimeLeftAndUnknownLengthIsLeftOut() {
        assertEquals("30m left  ·  ends 8:30 pm  ·  next up", tonightMetaLine(30, true, "next up", now, ZoneOffset.UTC))
        assertEquals("on your list", tonightMetaLine(null, false, "on your list", now, ZoneOffset.UTC))
        assertEquals("", tonightMetaLine(0, false, "", now, ZoneOffset.UTC))
    }

    @Test
    fun subLineLeadsSoASeriesPickSaysWhatItPlays() {
        assertEquals("S1 E3  ·  52m  ·  ends 8:52 pm  ·  next up", tonightMetaLine(52, false, "next up", now, ZoneOffset.UTC, sub = "S1 E3"))
    }
}
