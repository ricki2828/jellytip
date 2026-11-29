package com.github.damontecres.wholphin.jellytip.iptv

import org.junit.Assert.assertEquals
import org.junit.Test

/** Up / Down step on the full scorecard and box score sheets: ~80% of the visible area, floored at the old 260 px. */
class SheetScrollStepTest {
    @Test
    fun stepIsEightyPercentOfTheViewport() {
        assertEquals(680f, sheetScrollStep(850), 0.001f)
        assertEquals(800f, sheetScrollStep(1000), 0.001f)
    }

    @Test
    fun unmeasuredOrSmallViewportUsesTheMinimum() {
        assertEquals(SHEET_SCROLL_MIN_PX, sheetScrollStep(0), 0.001f)
        assertEquals(SHEET_SCROLL_MIN_PX, sheetScrollStep(200), 0.001f)
        assertEquals(SHEET_SCROLL_MIN_PX, sheetScrollStep(325), 0.001f)
    }

    @Test
    fun stepAlwaysLeavesSomeOfThePageOnScreen() {
        for (v in listOf(400, 720, 900, 2000)) assertEquals(true, sheetScrollStep(v) < v)
    }
}
