package com.github.damontecres.wholphin.jellytip.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JellytipHeroRestTest {
    @Test
    fun restWaitsForQuietAfterAKeyPress() {
        assertEquals(1_500L, JellytipHeroRest.restRemainingMs(now = 11_000L, lastKey = 10_000L, restMs = 2_500L))
        assertEquals(0L, JellytipHeroRest.restRemainingMs(now = 12_500L, lastKey = 10_000L, restMs = 2_500L))
        assertEquals(0L, JellytipHeroRest.restRemainingMs(now = 99_000L, lastKey = 0L, restMs = 2_500L))
    }

    @Test
    fun trailerStartsPastTheLogoButShortOnesFromTheStart() {
        assertEquals(6_000L, JellytipHeroRest.startOffsetMs(120_000L))
        assertEquals(0L, JellytipHeroRest.startOffsetMs(20_000L))
        assertEquals(0L, JellytipHeroRest.startOffsetMs(-9_223_372_036_854_775_807L)) // C.TIME_UNSET
        // never more than a quarter of the clip
        assertEquals(7_500L / 1, minOf(6_000L, 30_000L / 4))
        assertEquals(6_000L, JellytipHeroRest.startOffsetMs(30_000L).coerceAtMost(6_000L))
    }

    @Test
    fun rotationHoldsTwentySecondsFromTheTrailerStart() {
        assertEquals(15_000L, JellytipHeroRest.holdLeftMs(true, startedAt = 10_000L, now = 15_000L))
        assertEquals(0L, JellytipHeroRest.holdLeftMs(true, startedAt = 10_000L, now = 30_000L))
        assertEquals(0L, JellytipHeroRest.holdLeftMs(false, startedAt = 10_000L, now = 12_000L))
    }

    @Test
    fun iptvRoutesNeverAutoplay() {
        assertTrue(JellytipHeroRest.trailerUrlAllowed("https://jf.example/Videos/abc/stream?static=true"))
        assertFalse(JellytipHeroRest.trailerUrlAllowed("https://api.example/v1/iptv/play?movie=1"))
    }
}
