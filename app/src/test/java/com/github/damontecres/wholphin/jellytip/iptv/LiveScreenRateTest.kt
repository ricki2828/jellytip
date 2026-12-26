package com.github.damontecres.wholphin.jellytip.iptv

import com.github.damontecres.wholphin.services.DisplayMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** A 50 frames live channel gets a 50 Hz screen, and the screen goes back afterwards. */
class LiveScreenRateTest {
    private val uhd60 = DisplayMode(1, 3840, 2160, 59.94006f)
    private val uhd50 = DisplayMode(2, 3840, 2160, 50f)
    private val hd60 = DisplayMode(3, 1920, 1080, 59.94006f)
    private val hd50 = DisplayMode(4, 1920, 1080, 50f)
    private val uhd25 = DisplayMode(5, 3840, 2160, 25f)
    private val all = listOf(hd50, hd60, uhd25, uhd60, uhd50)

    private var now = uhd60
    private var modes = all
    private val asked = mutableListOf<Int>()
    private val rate =
        LiveScreenRate({ now to modes }) { id ->
            asked += id
            now = all.firstOrNull { it.modeId == id } ?: uhd60
        }

    private fun FrameRateMeter.feed(
        gapUs: Long,
        frames: Int,
        from: Long = 0,
    ): List<Float> = (0 until frames).mapNotNull { add(from + it * gapUs) }

    @Test
    fun aFiftyFramesChannelGetsFiftyHzAtTheSameResolution() {
        rate.enter("a")
        rate.measured("a", 50f)
        assertEquals(listOf(uhd50.modeId), asked)
    }

    @Test
    fun aTwentyFiveFramesChannelGetsFiftyHzToo() {
        now = hd60
        rate.enter("a")
        rate.measured("a", 25f)
        assertEquals(listOf(hd50.modeId), asked)
    }

    @Test
    fun otherRatesKeepTheScreensOwnChoice() {
        rate.enter("a")
        for (fps in listOf(59.94f, 60f, 29.97f, 30f, 23.976f, 24f)) rate.measured("a", fps)
        assertEquals(List(6) { 0 }, asked)
    }

    @Test
    fun aRateNoChannelHasChangesNothing() {
        rate.enter("a")
        rate.measured("a", 50f)
        for (fps in listOf(16.7f, 33.3f, 12.5f, 40f)) rate.measured("a", fps)
        assertEquals(listOf(uhd50.modeId), asked)
    }

    @Test
    fun aZapToASixtyFramesChannelGoesBack() {
        rate.enter("a")
        rate.measured("a", 50f)
        rate.measured("a", 59.94f)
        assertEquals(listOf(uhd50.modeId, 0), asked)
    }

    @Test
    fun leavingGoesBack() {
        rate.enter("a")
        rate.measured("a", 50f)
        rate.leave("a")
        assertEquals(listOf(uhd50.modeId, 0), asked)
    }

    @Test
    fun aPageSwappedInKeepsTheRateWhenTheOldOneGoes() {
        rate.enter("old")
        rate.measured("old", 50f)
        rate.enter("new")
        rate.leave("old")
        assertEquals(listOf(uhd50.modeId), asked)
        rate.leave("new")
        assertEquals(listOf(uhd50.modeId, 0), asked)
    }

    @Test
    fun aLateMeasurementAfterLeavingDoesNothing() {
        rate.enter("a")
        rate.leave("a")
        rate.measured("a", 50f)
        assertEquals(listOf(0), asked)
    }

    @Test
    fun aScreenAtFiftyKeepsItsMode() {
        // It may be going back to 60 at this moment (the page before just left), so it is asked for
        rate.enter("a")
        now = uhd50
        rate.measured("a", 50f)
        assertEquals(listOf(uhd50.modeId), asked)
    }

    @Test
    fun aScreenWithoutFiftyAtItsResolutionIsLeftAlone() {
        rate.enter("a")
        modes = listOf(uhd60, hd60, hd50)
        rate.measured("a", 50f)
        assertEquals(emptyList<Int>(), asked)
    }

    @Test
    fun theRateIsMeasuredFromTheFramesAndToldOnce() {
        val m = FrameRateMeter()
        val got = m.feed(20_000, 500)
        assertEquals(1, got.size)
        assertEquals(50f, got[0], 0.01f)
    }

    @Test
    fun aFewDroppedFramesStillReadAsFifty() {
        val m = FrameRateMeter()
        val got = (0L until 200).filter { it % 10 != 3L }.mapNotNull { m.add(it * 20_000) }
        assertEquals(1, got.size)
        assertEquals(50f, got[0], 0.01f)
    }

    @Test
    fun oneBadSecondIsNotANewRate() {
        val m = FrameRateMeter()
        m.feed(20_000, 200)
        val bad = m.feed(60_000, 61, from = 199 * 20_000L)
        val good = m.feed(20_000, 200, from = 199 * 20_000L + 60 * 60_000L)
        assertEquals(emptyList<Float>(), bad + good)
    }

    @Test
    fun theSameMomentTwiceIsOneFrame() {
        val m = FrameRateMeter()
        val got = (0L until 200).flatMap { listOf(it * 40_000, it * 40_000) }.mapNotNull { m.add(it) }
        assertEquals(1, got.size)
        assertEquals(25f, got[0], 0.01f)
    }

    @Test
    fun aZapStartsTheMeasuringAgain() {
        val m = FrameRateMeter()
        m.feed(20_000, 45)
        val got = m.feed(16_683, 2 * FrameRateMeter.WINDOW + 1, from = 90_000_000)
        assertEquals(1, got.size)
    }

    @Test
    fun aZapIsMeasuredAgain() {
        val m = FrameRateMeter()
        m.feed(20_000, 200)
        val got = m.feed(16_683, 200, from = 90_000_000)
        assertEquals(1, got.size)
        assertEquals(59.94f, got[0], 0.05f)
    }

    @Test
    fun theFullScreenLivePageUsesIt() {
        val page = File("src/main/java/com/github/damontecres/wholphin/jellytip/iptv/JellytipLiveTvPlayerPage.kt").readText()
        assertTrue(page.contains("LiveScreenRateEffect(playerOwner, playback.player)"))
    }
}
