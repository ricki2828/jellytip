package com.github.damontecres.wholphin.jellytip

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JellytipBackoffTest {
    @Test
    fun doublesFromFiveSecondsAndCapsAtFiveMinutes() {
        assertEquals(listOf(5_000L, 10_000L, 20_000L, 40_000L, 80_000L, 160_000L, 300_000L), (0..6).map { JellytipBackoff.delayMs(it) })
        assertEquals(300_000L, JellytipBackoff.delayMs(500))
        assertEquals(5_000L, JellytipBackoff.delayMs(-3))
    }

    @Test
    fun latchHoldsOnlyForTheSamePersonUntilReprobe() {
        var t = 1_000L
        val latch = NoIptvLatch { t }
        assertFalse(latch.latched("a"))
        latch.refused("a")
        assertTrue(latch.latched("a"))
        assertFalse(latch.latched("b"))
        t += 5_000L
        assertFalse(latch.latched("a"))
    }

    @Test
    fun repeatedRefusalWaitsLongerAndClearForgets() {
        var t = 0L
        val latch = NoIptvLatch { t }
        latch.refused("a")
        t += 5_000L
        latch.refused("a")
        t += 9_999L
        assertTrue(latch.latched("a"))
        t += 1L
        assertFalse(latch.latched("a"))
        latch.refused("a")
        latch.clear("a")
        assertFalse(latch.latched("a"))
    }

    @Test
    fun burstOfRefusalsCountsOnceAndLateAnswersForOthersAreIgnored() {
        var t = 0L
        val latch = NoIptvLatch { t }
        repeat(5) { latch.refused("a") } // one window: still 5 s
        t = 4_999L
        assertTrue(latch.latched("a"))
        t = 5_000L
        assertFalse(latch.latched("a"))
        latch.refused("a") // second refusal: 10 s, until 15 000
        t = 14_999L
        assertTrue(latch.latched("a"))
        t = 15_000L
        assertFalse(latch.latched("a"))
        latch.refused("a") // third: 20 s, until 35 000
        t = 34_999L
        assertTrue(latch.latched("a"))
        latch.clear("b") // a late 200 for someone else
        assertTrue(latch.latched("a"))
    }
}
