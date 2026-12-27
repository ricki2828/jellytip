package com.github.damontecres.wholphin.jellytip.iptv

import com.github.damontecres.wholphin.services.DisplayMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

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
    private val memory = ChannelRateMemory()
    private val rate =
        LiveScreenRate({ now to modes }, { id ->
            asked += id
            now = all.firstOrNull { it.modeId == id } ?: uhd60
        }, memory)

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
        for (fps in listOf(59.94f, 60f, 29.97f, 30f, 23.976f, 24f)) {
            asked.clear()
            rate.enter("a")
            rate.measured("a", fps)
            assertEquals(listOf(0), asked)
            rate.leave("a")
        }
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
    fun rememberedFiftyAsksBeforeAnyMeasurement() {
        memory.put("ch-sport", LiveScreenRate.Kind.FIFTY)
        rate.enter("a", "ch-sport")
        assertEquals(listOf(uhd50.modeId), asked)
    }

    @Test
    fun confirmationAsksNothing() {
        memory.put("ch-sport", LiveScreenRate.Kind.FIFTY)
        rate.enter("a", "ch-sport")
        rate.measured("a", 50f)
        rate.measured("a", 25f)
        assertEquals(listOf(uhd50.modeId), asked)
    }

    @Test
    fun wrongMemoryIsCorrectedAndStored() {
        memory.put("ch-flip", LiveScreenRate.Kind.FIFTY)
        rate.enter("a", "ch-flip")
        assertEquals(listOf(uhd50.modeId), asked)
        rate.measured("a", 59.94f)
        assertEquals(listOf(uhd50.modeId, 0), asked)
        assertEquals(LiveScreenRate.Kind.OTHER, memory.get("ch-flip"))
        rate.leave("a")

        // Next visit uses the corrected rate and updates back if it becomes 50 again
        asked.clear()
        rate.enter("b", "ch-flip")
        assertEquals(listOf(0), asked)
        rate.measured("b", 50f)
        assertEquals(listOf(0, uhd50.modeId), asked)
        assertEquals(LiveScreenRate.Kind.FIFTY, memory.get("ch-flip"))
    }

    @Test
    fun channelAFiftyToBFiftyAsksNothing() {
        memory.put("ch-a", LiveScreenRate.Kind.FIFTY)
        memory.put("ch-b", LiveScreenRate.Kind.FIFTY)
        rate.enter("a", "ch-a")
        rate.channel("a", "ch-b")
        rate.measured("a", 50f)
        assertEquals(listOf(uhd50.modeId), asked)
    }

    @Test
    fun channelAFiftyToCSixtyGivesTheScreenBack() {
        memory.put("ch-a", LiveScreenRate.Kind.FIFTY)
        memory.put("ch-c", LiveScreenRate.Kind.OTHER)
        rate.enter("a", "ch-a")
        rate.channel("a", "ch-c")
        rate.measured("a", 59.94f)
        assertEquals(listOf(uhd50.modeId, 0), asked)
    }

    @Test
    fun reconnectOfTheSameChannelAsksNothing() {
        rate.enter("a", "ch-a")
        rate.measured("a", 50f)
        rate.channel("a", "ch-a")
        rate.measured("a", 50f)
        assertEquals(listOf(uhd50.modeId), asked)
    }

    @Test
    fun unknownChannelBehavesAsTodayAndIsRememberedNextTime() {
        rate.enter("a", "ch-new")
        assertEquals(emptyList<Int>(), asked)
        rate.measured("a", 50f)
        assertEquals(listOf(uhd50.modeId), asked)
        assertEquals(LiveScreenRate.Kind.FIFTY, memory.get("ch-new"))
        rate.leave("a")

        asked.clear()
        rate.enter("b", "ch-new")
        assertEquals(listOf(uhd50.modeId), asked)
        rate.measured("b", 50f)
        assertEquals(listOf(uhd50.modeId), asked)
    }

    @Test
    fun memoryCapsAtFourHundredAndEvictsLeastRecentlyUsed() {
        for (i in 0 until ChannelRateMemory.MAX_ENTRIES) {
            memory.put("ch-$i", LiveScreenRate.Kind.FIFTY)
        }
        assertEquals(400, memory.size)
        // Touch ch-0 so ch-1 becomes the least recently used
        assertEquals(LiveScreenRate.Kind.FIFTY, memory.get("ch-0"))
        memory.put("ch-400", LiveScreenRate.Kind.OTHER)
        assertEquals(400, memory.size)
        assertNull(memory.get("ch-1"))
        assertEquals(LiveScreenRate.Kind.FIFTY, memory.get("ch-0"))
        assertEquals(LiveScreenRate.Kind.OTHER, memory.get("ch-400"))
    }

    @Test
    fun strugglingRateIsNotStored() {
        rate.enter("a", "ch-bad")
        for (fps in listOf(16.7f, 33.3f, 12.5f, 40f)) rate.measured("a", fps)
        assertEquals(emptyList<Int>(), asked)
        assertNull(memory.get("ch-bad"))

        // Nor does a struggling rate overwrite an existing memory
        memory.put("ch-good", LiveScreenRate.Kind.FIFTY)
        rate.channel("a", "ch-good")
        rate.measured("a", 16.7f)
        assertEquals(LiveScreenRate.Kind.FIFTY, memory.get("ch-good"))
    }

    @Test
    fun catchUpUsesRememberedRateWithoutOverwritingMemory() {
        memory.put("ch-live", LiveScreenRate.Kind.FIFTY)
        rate.enter("a", "ch-live", remember = false)
        assertEquals(listOf(uhd50.modeId), asked)
        rate.measured("a", 59.94f)
        assertEquals(listOf(uhd50.modeId, 0), asked)
        assertEquals(LiveScreenRate.Kind.FIFTY, memory.get("ch-live"))
    }

    @Test
    fun memoryPersistsOrderAndMergesInSessionWritesBeforeLoad() {
        var saved: String? = null
        val first = ChannelRateMemory(maxEntries = 3, writeBacking = { saved = it })
        first.put("ch-1", LiveScreenRate.Kind.FIFTY)
        first.put("ch-2", LiveScreenRate.Kind.OTHER)
        first.put("ch-3", LiveScreenRate.Kind.FIFTY)

        val second = ChannelRateMemory(maxEntries = 3, readBacking = { saved }, writeBacking = { saved = it })
        assertFalse(second.loaded)
        // A measurement before disk load finishes stays in RAM without clobbering disk
        second.put("ch-2", LiveScreenRate.Kind.FIFTY)
        second.loadFromBacking()
        assertTrue(second.loaded)
        assertEquals(LiveScreenRate.Kind.FIFTY, second.get("ch-2"))
        assertEquals(LiveScreenRate.Kind.FIFTY, second.get("ch-1"))
        assertEquals(LiveScreenRate.Kind.FIFTY, second.get("ch-3"))
    }

    @Test
    fun brokenDiskTextGivesEmptyMemoryAndNextWriteIsGood() {
        var saved: String? = "not-a-rate\n99\tch-bad\n\tmissing-tag\n50\t   \n"
        val mem = ChannelRateMemory(readBacking = { saved }, writeBacking = { saved = it })
        mem.loadFromBacking()
        assertTrue(mem.loaded)
        assertEquals(0, mem.size)
        assertNull(mem.get("ch-bad"))
        assertEquals(emptyList<Pair<String, LiveScreenRate.Kind>>(), ChannelRateMemory.decode(saved))

        mem.put("ch-clean", LiveScreenRate.Kind.FIFTY)
        assertEquals(1, mem.size)
        assertEquals(LiveScreenRate.Kind.FIFTY, mem.get("ch-clean"))
        assertEquals("50\tch-clean", saved)

        val reloaded = ChannelRateMemory(readBacking = { saved })
        reloaded.loadFromBacking()
        assertEquals(1, reloaded.size)
        assertEquals(LiveScreenRate.Kind.FIFTY, reloaded.get("ch-clean"))
    }

    @Test
    fun diskWritesStayInOrderWhenLoadAndPutRace() {
        val saved = AtomicReference<String?>(null)
        val firstWrite = AtomicBoolean(true)
        val writerStarted = CountDownLatch(1)
        val writerDone = CountDownLatch(1)
        var racingThread: Thread? = null
        lateinit var mem: ChannelRateMemory
        mem =
            ChannelRateMemory(
                readBacking = { "o\tch-disk" },
                writeBacking = { encoded ->
                    if (firstWrite.compareAndSet(true, false)) {
                        racingThread =
                            Thread {
                                writerStarted.countDown()
                                mem.put("ch-2", LiveScreenRate.Kind.FIFTY)
                                writerDone.countDown()
                            }.apply { start() }
                        assertTrue(writerStarted.await(2, TimeUnit.SECONDS))
                        writerDone.await(150, TimeUnit.MILLISECONDS)
                    }
                    saved.set(encoded)
                },
            )
        mem.put("ch-1", LiveScreenRate.Kind.FIFTY)
        mem.loadFromBacking()
        racingThread?.join(2_000)
        assertTrue(writerDone.await(2, TimeUnit.SECONDS))

        val onDisk = ChannelRateMemory.decode(saved.get()).toMap()
        assertEquals(
            mapOf(
                "ch-disk" to LiveScreenRate.Kind.OTHER,
                "ch-1" to LiveScreenRate.Kind.FIFTY,
                "ch-2" to LiveScreenRate.Kind.FIFTY,
            ),
            onDisk,
        )
    }

    @Test
    fun theFullScreenLivePageUsesIt() {
        val page = File("src/main/java/com/github/damontecres/wholphin/jellytip/iptv/JellytipLiveTvPlayerPage.kt").readText()
        assertTrue(page.contains("LiveScreenRateEffect(playerOwner, playback.player, "))
    }
}
