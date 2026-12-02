package com.github.damontecres.wholphin.jellytip.tonight

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TonightCardWidthTest {
    @Test
    fun threeCardsAlwaysFitTheAvailableWidth() {
        for (avail in listOf(640f, 904f, 1000f, 1200f, 1700f)) {
            val w = tonightCardWidthDp(avail)
            assertTrue("avail=$avail w=$w", w * 3 + TONIGHT_CARD_GAP_DP * 2 <= avail + 0.01f)
        }
    }

    @Test
    fun wideScreensKeepTheOldCardWidth() {
        assertEquals(360f, tonightCardWidthDp(1136f), 0.01f)
        assertEquals(360f, tonightCardWidthDp(2000f), 0.01f)
    }

    @Test
    fun narrowWidthIsFloored() {
        assertEquals(150f, tonightCardWidthDp(100f), 0.01f)
    }
}
