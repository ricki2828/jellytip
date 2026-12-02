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
        // 30 s is the shortest clip that is offset; 29.999 s plays from the start
        assertEquals(6_000L, JellytipHeroRest.startOffsetMs(30_000L))
        assertEquals(0L, JellytipHeroRest.startOffsetMs(29_999L))
        assertEquals(0L, JellytipHeroRest.startOffsetMs(0L))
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

    @Test
    fun idleHomeStopsAfterThreeAtRestTrailersAndNeverUnderTheScreensaver() {
        assertTrue(JellytipHeroRest.mayAutoplay(0, screensaverUp = false))
        assertTrue(JellytipHeroRest.mayAutoplay(JellytipHeroRest.MAX_REST_TRAILERS - 1, screensaverUp = false))
        assertFalse(JellytipHeroRest.mayAutoplay(JellytipHeroRest.MAX_REST_TRAILERS, screensaverUp = false))
        assertFalse(JellytipHeroRest.mayAutoplay(0, screensaverUp = true))
    }

    @Test
    fun aKeyPressResetsTheRestTrailerCount() {
        JellytipHeroRest.noteRestTrailer()
        JellytipHeroRest.noteRestTrailer()
        assertTrue(JellytipHeroRest.restTrailers >= 2)
        JellytipHeroRest.touch(now = 1L)
        assertEquals(0, JellytipHeroRest.restTrailers)
    }
}
