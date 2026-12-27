package com.github.damontecres.wholphin.jellytip.sleep

import com.github.damontecres.wholphin.jellytip.sleep.JellytipSleepTimer.Choice
import com.github.damontecres.wholphin.jellytip.sleep.JellytipSleepTimer.Mode
import com.github.damontecres.wholphin.jellytip.sleep.JellytipSleepTimer.Tick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test

class JellytipSleepTimerTest {
    private val t = JellytipSleepTimer

    @Before
    fun clean() = t.reset()

    @After
    fun cleanUp() = t.reset() // cancels any grace job a test started

    @Test
    fun choicesPerAudience() {
        assertEquals(listOf("Off", "30 minutes", "60 minutes", "90 minutes", "End of this episode"), t.choices(false, false, false).map { it.label })
        assertEquals(listOf("Off", "30 minutes", "60 minutes", "90 minutes", "End of this film"), t.choices(false, false, true).map { it.label })
        assertEquals(listOf("Off", "30 minutes", "60 minutes", "90 minutes"), t.choices(false, true, false).map { it.label })
        assertEquals(listOf("Off", "2 more episodes", "End of this episode"), t.choices(true, false, false).map { it.label })
        assertEquals(listOf("Off", "End of this film"), t.choices(true, false, true).map { it.label })
        assertEquals(listOf("Off"), t.choices(true, true, false).map { it.label })
    }

    @Test
    fun minutesCountDownAndNoticeAtSixtySeconds() {
        val m = t.arm(Choice.Min(30), 1_000)
        val end = 1_000 + 30 * 60_000L
        // The notice appears AT 60 s remaining and counts 60 down to 1; never 61, never 0 (0 is the stop)
        assertEquals(Tick.None, t.tick(m, end - 60_001))
        assertEquals(Tick.Notice(60), t.tick(m, end - 60_000))
        assertEquals(Tick.Notice(60), t.tick(m, end - 59_999))
        assertEquals(Tick.Notice(59), t.tick(m, end - 59_000))
        assertEquals(Tick.Notice(1), t.tick(m, end - 1))
        assertEquals(Tick.Stop, t.tick(m, end))
        assertEquals(Tick.Stop, t.tick(m, end + 1))
        assertEquals(Tick.None, t.tick(Mode.Off, 5))
        assertEquals(Tick.None, t.tick(Mode.EndOfItem, 5))
    }

    @Test
    fun okExtendsBySameAmount() {
        val m = t.arm(Choice.Min(60), 0)
        val at = 60 * 60_000L - 30_000
        val e = t.extend(m, at) as Mode.Minutes
        assertEquals(at + 60 * 60_000L, e.deadlineMs)
        assertEquals(Tick.None, t.tick(e, at + 1))
        assertEquals(Mode.EndOfItem, t.extend(Mode.EndOfItem, 0))
    }

    @Test
    fun statusLines() {
        assertEquals("Off", t.status(Mode.Off, 0, false))
        assertEquals("30 min left", t.status(t.arm(Choice.Min(30), 0), 0, false))
        assertEquals("Less than a minute left", t.status(t.arm(Choice.Min(30), 0), 30 * 60_000L - 30_000, false))
        assertEquals("End of this film", t.status(Mode.EndOfItem, 0, true))
        assertEquals("2 more episodes", t.status(Mode.Episodes(2), 0, false))
        assertEquals("1 more episode", t.status(Mode.Episodes(1), 0, false))
    }

    @Test
    fun noticeWording() {
        assertEquals("Stopping in 1 minute. Press OK to keep watching.", t.noticeText(60))
        assertEquals("Stopping in 20 seconds. Press OK to keep watching.", t.noticeText(20))
    }

    @Test
    fun endOfItemStopsAndSuppressesAutoNext() {
        assertTrue(t.suppressAutoNext(Mode.EndOfItem))
        assertFalse(t.suppressAutoNext(Mode.Off))
        assertFalse(t.suppressAutoNext(t.arm(Choice.Min(30), 0)))
        assertEquals(Mode.Off to true, t.itemEnded(Mode.EndOfItem))
    }

    @Test
    fun kidsEpisodesCountSurvivesAutoAdvanceThenStops() {
        var m: Mode = t.arm(Choice.MoreEpisodes(), 0)
        assertFalse(t.suppressAutoNext(m))
        var r = t.itemEnded(m); m = r.first; assertFalse(r.second); assertEquals(Mode.Episodes(1), m)
        r = t.itemEnded(m); m = r.first; assertFalse(r.second); assertEquals(Mode.Episodes(0), m)
        assertTrue(t.suppressAutoNext(m))
        r = t.itemEnded(m); assertTrue(r.second); assertEquals(Mode.Off, r.first)
    }

    @Test
    fun minutesTimerContinuesAcrossAutoAdvance() {
        val m = t.arm(Choice.Min(60), 0)
        assertEquals(m to false, t.itemEnded(m))
    }

    @Test
    fun handOverOrderNewAttachBeforeOldDetachKeepsTheTimer() {
        val h = JellytipSleepTimer.HostCount()
        h.attach() // old page
        h.attach() // new page attaches first
        assertFalse(h.detach()) // old page's dispose runs after: not the last host, no grace timer
        assertFalse(h.cancelAfterGrace())
    }

    @Test
    fun lastHostGoneStartsGraceAndCancelsOnlyIfNobodyCameBack() {
        val h = JellytipSleepTimer.HostCount()
        h.attach()
        assertTrue(h.detach())
        assertTrue(h.cancelAfterGrace())
        h.attach() // a page came back inside the grace
        assertFalse(h.cancelAfterGrace())
        assertTrue(h.detach()) // last one again
        assertEquals(0, h.count)
        assertEquals(0, JellytipSleepTimer.HostCount().also { it.detach() }.count) // never negative
    }

    @Test
    fun staleDeadlineIsDroppedWhenAPlayerOpens() {
        t.set(Choice.Min(30), 0)
        t.attach(31 * 60_000L) // opened long after the deadline
        assertEquals(Mode.Off, t.state.value.mode)
        t.set(Choice.End(false), 0)
        t.attach(99 * 60_000L) // end-of-item has no deadline: kept
        assertEquals(Mode.EndOfItem, t.state.value.mode)
        assertTrue(t.stale(t.arm(Choice.Min(30), 0), 30 * 60_000L))
        assertFalse(t.stale(Mode.EndOfItem, 10))
    }

    @Test
    fun offIsAlwaysPossible() {
        t.set(Choice.End(false), 0)
        t.set(Choice.Off, 0)
        assertEquals(Mode.Off, t.state.value.mode)
    }

    @Test
    fun holderEndedFlow() {
        t.set(Choice.End(false), 0)
        assertTrue(t.onItemEnded())
        assertTrue(t.suppressAutoNext()) // still suppressing until the page's stop path calls off()
        t.off()
        assertEquals(Mode.Off, t.state.value.mode)
        assertFalse(t.onItemEnded())
    }

    @Test
    fun manualNextCountsForKidsAndStopsAtTheLimit() {
        assertEquals(Mode.Episodes(1) to false, t.manualNext(Mode.Episodes(2)))
        assertEquals(Mode.Episodes(0) to false, t.manualNext(Mode.Episodes(1)))
        assertEquals(Mode.Off to true, t.manualNext(Mode.Episodes(0)))
        assertEquals(Mode.EndOfItem to false, t.manualNext(Mode.EndOfItem))
        val m = t.arm(Choice.Min(30), 0)
        assertEquals(m to false, t.manualNext(m))
        t.set(Choice.MoreEpisodes(), 0)
        assertFalse(t.onManualNext())
        assertEquals(Mode.Episodes(1), t.state.value.mode)
    }

    @Test
    fun liveRowStepsThroughMinutesAndBackToOff() {
        var m: Mode = Mode.Off
        val seen = ArrayList<String>()
        repeat(4) {
            val c = t.nextLiveChoice(m)
            seen += c.label
            m = t.arm(c, 0)
        }
        assertEquals(listOf("30 minutes", "60 minutes", "90 minutes", "Off"), seen)
    }

    @Test
    fun streamHoldBlocksUntilTheFirstKey() {
        val h = JellytipSleepTimer.StreamHold()
        assertFalse(h.held)
        assertFalse(h.onKey()) // a key with nothing held releases nothing
        h.arm()
        assertTrue(h.held)
        assertTrue(h.onKey())
        assertFalse(h.held)
        assertFalse(h.onKey())
    }

    @Test
    fun holdFlowTurnsFalseOnKeyOrUserLaunch() {
        t.stoppedBySleep()
        assertTrue(t.held.value)
        t.userLaunched()
        assertFalse(t.held.value)
        assertFalse(t.streamsHeld)
        t.stoppedBySleep()
        t.userKey()
        assertFalse(t.held.value)
    }

    @Test
    fun afterAKeyClearsTheHoldNothingIsQueuedOrReplayed() {
        t.stoppedBySleep()
        t.userKey()
        assertFalse(t.streamsHeld)
        // A later key (volume, CEC, the remote picked up) finds nothing to release and nothing to replay
        t.userKey()
        t.userLaunched()
        assertFalse(t.streamsHeld)
        assertFalse(t.held.value)
    }

    @Test
    fun holderStopThenKey() {
        t.stoppedBySleep()
        assertTrue(t.streamsHeld)
        t.userKey()
        assertFalse(t.streamsHeld)
    }

    @Test
    fun resetZeroesTheHostCount() {
        t.attach(0)
        t.attach(0)
        t.reset()
        t.set(Choice.Min(30), 0)
        t.attach(0)
        t.detach() // the only host: grace starts (a leaked count would not)
        assertTrue(t.state.value.mode is Mode.Minutes)
    }

    @Test
    fun shiftPushesMinutesDeadlineForwardWithoutAffectingOtherModes() {
        val m = t.arm(Choice.Min(30), 0) as Mode.Minutes
        val shifted = t.shift(m, 45_000L) as Mode.Minutes
        assertEquals(m.deadlineMs + 45_000L, shifted.deadlineMs)
        assertEquals(m, t.shift(m, 0L))
        assertEquals(m, t.shift(m, -5_000L))
        assertEquals(Mode.Off, t.shift(Mode.Off, 45_000L))
        assertEquals(Mode.EndOfItem, t.shift(Mode.EndOfItem, 45_000L))
        assertEquals(Mode.Episodes(2), t.shift(Mode.Episodes(2), 45_000L))

        t.set(Choice.Min(30), 0)
        t.shiftBy(45_000L)
        assertEquals(30 * 60_000L + 45_000L, (t.state.value.mode as Mode.Minutes).deadlineMs)
    }
}
