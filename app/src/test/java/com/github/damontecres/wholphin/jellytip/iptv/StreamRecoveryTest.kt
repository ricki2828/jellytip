package com.github.damontecres.wholphin.jellytip.iptv

import com.github.damontecres.wholphin.jellytip.iptv.StreamRecovery.Conn
import com.github.damontecres.wholphin.jellytip.iptv.StreamRecovery.Denied
import com.github.damontecres.wholphin.jellytip.iptv.StreamRecovery.Effect
import com.github.damontecres.wholphin.jellytip.iptv.StreamRecovery.Event
import com.github.damontecres.wholphin.jellytip.iptv.StreamRecovery.Phase
import com.github.damontecres.wholphin.jellytip.iptv.StreamRecovery.StallWatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamRecoveryTest {
    private fun run(
        s: StreamRecovery.State,
        vararg es: Event,
    ): Pair<StreamRecovery.State, List<Effect>> {
        var st = s
        val all = ArrayList<Effect>()
        for (e in es) {
            val r = StreamRecovery.step(st, e)
            st = r.state
            all += r.effects
        }
        return st to all
    }

    private val live = StreamRecovery.State(live = true)

    @Test
    fun faultReleasesBeforeOpening() {
        val (s, fx) = run(live, Event.Fault(0, canHls = true))
        assertEquals(Phase.RECONNECTING, s.phase)
        assertEquals(1, s.attempt)
        assertEquals(Conn.RELEASING, s.conn)
        assertEquals(listOf(Effect.Release), fx)
        // the open only comes once the release is confirmed, after the backoff (never under the grace gap)
        val (s2, fx2) = run(s, Event.Released)
        assertEquals(Conn.OPENING, s2.conn)
        assertEquals(listOf(Effect.Open(StreamRecovery.backoffMs(1), null, "ts")), fx2)
    }

    @Test
    fun backoffThenHlsSwitchThenFail() {
        assertEquals(1_000, StreamRecovery.backoffMs(1))
        assertEquals(8_000, StreamRecovery.backoffMs(4))
        assertEquals(8_000, StreamRecovery.backoffMs(9))
        var s = run(live, Event.Fault(0, true), Event.Released, Event.Opened).first
        repeat(3) { s = run(s, Event.Fault(0, true), Event.Released, Event.Opened).first }
        assertEquals(4, s.attempt)
        s = run(s, Event.Fault(0, true)).first
        assertEquals(Phase.SWITCHED, s.phase)
        assertEquals("m3u8", s.format)
        val (s2, fx) = run(s, Event.Released)
        assertEquals(Effect.Open(StreamRecovery.GRACE_MS, null, "m3u8"), fx.single())
        s = run(s2, Event.Opened, Event.Fault(0, true), Event.Released, Event.Opened, Event.Fault(0, true)).first
        assertEquals(Phase.FAILED, s.phase)
        assertEquals("This channel isn't responding. Try another channel or retry.", StreamRecovery.copy(s))
    }

    @Test
    fun vodResumesAtPositionAndNeverSwitches() {
        val vod = StreamRecovery.State(live = false)
        val (s, _) = run(vod, Event.Fault(1234, canHls = true), Event.Released)
        assertEquals(1234L, s.resumeAt)
        var st = s
        repeat(4) { st = run(st, Event.Opened, Event.Fault(1300, true), Event.Released).first }
        assertEquals(Phase.FAILED, st.phase)
        assertFalse(st.switched)
    }

    @Test
    fun recoveredIsForgivenOnlyWhenStable() {
        var s = run(live, Event.Fault(0, true), Event.Released, Event.Opened, Event.Recovered).first
        assertEquals(Phase.PLAYING, s.phase)
        assertTrue(s.unstable)
        // a new fault before stable keeps counting
        s = run(s, Event.Fault(0, true)).first
        assertEquals(2, s.attempt)
        s = run(s, Event.Released, Event.Opened, Event.Recovered, Event.Stable).first
        assertEquals(0, s.attempt)
        assertFalse(s.unstable)
    }

    @Test
    fun busyOnceThenBlocked() {
        var s = run(live, Event.Fault(0, true), Event.Released).first
        val (s2, fx) = run(s, Event.Busy)
        assertTrue(s2.busyRetried)
        assertTrue(fx.contains(Effect.Release))
        s = run(s2, Event.Released, Event.Busy).first
        assertEquals(Phase.BLOCKED, s.phase)
        // Retry still works from "all connections are in use"
        val (r, rfx) = run(s, Event.Released, Event.RetryNow(0, 50_000))
        assertEquals(Phase.RECONNECTING, r.phase)
        assertTrue(rfx.any { it is Effect.Open })
    }

    @Test
    fun fatalDeniesAndRetryNowDebounces() {
        val (s, fx) = run(live, Event.Fatal(Denied.AUTH))
        assertEquals(Phase.DENIED, s.phase)
        assertTrue(fx.contains(Effect.Release))
        assertTrue(StreamRecovery.copy(s)!!.contains("login"))
        val (r, rfx) = run(s, Event.Released, Event.RetryNow(0, 10_000))
        assertEquals(Phase.RECONNECTING, r.phase)
        assertTrue(rfx.any { it is Effect.Open })
        // mashing Retry while it opens does nothing
        assertEquals(r, StreamRecovery.step(r, Event.RetryNow(0, 10_500)).state)
    }

    @Test
    fun offlineWaitsWithoutSpendingAttempts() {
        var s = run(live, Event.Offline, Event.Fault(0, true)).first
        assertEquals(1, s.attempt)
        val (s2, fx) = run(s, Event.Released)
        assertTrue(fx.isEmpty()) // no open while offline
        s = s2
        val (s3, fx3) = run(s, Event.Online)
        assertEquals(Effect.Open(StreamRecovery.GRACE_MS, null, "ts"), fx3.single())
        assertEquals(1, s3.attempt)
    }

    @Test
    fun staleReleaseNeverClosesAHeldStream() {
        val (s, fx) = run(live, Event.Released)
        assertEquals(Conn.HELD, s.conn)
        assertTrue(fx.isEmpty())
    }

    @Test
    fun cancelEnds() {
        val (s, fx) = run(live, Event.Cancel)
        assertEquals(Phase.ENDED, s.phase)
        assertTrue(fx.contains(Effect.Exit))
        assertEquals(s, StreamRecovery.step(s, Event.Fault(0, true)).state)
    }

    @Test
    fun permanentReasons() {
        assertEquals(Denied.AUTH, StreamRecovery.permanentReason(403, "provider_auth"))
        assertEquals(Denied.LINK, StreamRecovery.permanentReason(410, null))
        assertEquals(Denied.RATE, StreamRecovery.permanentReason(429, null))
        assertEquals(Denied.MISSING, StreamRecovery.permanentReason(404, null))
        assertNull(StreamRecovery.permanentReason(500, null))
        assertNull(StreamRecovery.permanentReason(0, "network"))
        assertNull(StreamRecovery.deniedFailReason(Denied.DENIED))
        assertEquals("open_failed", StreamRecovery.deniedFailReason(Denied.MISSING))
        assertNull(StreamRecovery.deniedFailReason(Denied.AUTH))
    }

    @Test
    fun liveEndedDecisionRecoversOnlyLivePlayingStreams() {
        fun decide(
            isLive: Boolean = true,
            isActiveState: Boolean = true,
            holdsTarget: Boolean = true,
            isRecoveryTarget: Boolean = true,
            playWhenReady: Boolean = true,
            ended: Boolean = true,
            phase: Phase = Phase.PLAYING,
            conn: Conn = Conn.HELD,
            sleepHeld: Boolean = false,
            hasOwner: Boolean = true,
        ) = StreamRecovery.shouldRecoverLiveEnded(
            isLive = isLive,
            isActiveState = isActiveState,
            holdsTarget = holdsTarget,
            isRecoveryTarget = isRecoveryTarget,
            playWhenReady = playWhenReady,
            ended = ended,
            phase = phase,
            conn = conn,
            sleepHeld = sleepHeld,
            hasOwner = hasOwner,
        )

        assertTrue(decide())
        assertTrue(decide(phase = Phase.STALLED))
        assertTrue(decide(phase = Phase.RECONNECTING, conn = Conn.HELD))
        assertTrue(decide(phase = Phase.SWITCHED, conn = Conn.HELD))

        // Films, episodes, recordings, catch-up and "from kick-off" windows are not live and may end normally
        assertTrue(IptvTarget("p1:ch:7", "Harbour News").isLive)
        assertFalse(decide(isLive = IptvTarget("p1:m:1", "Night Harbour", vodId = "p1:m:1").isLive))
        assertFalse(decide(isLive = IptvTarget("p1:e:3", "Tidewater", seriesId = "p1:s:9", episodeId = "p1:e:3").isLive))
        assertFalse(decide(isLive = IptvTarget("rec-4", "Harbour Match", recordingId = "rec-4").isLive))
        assertFalse(decide(isLive = IptvTarget("p1:ch:7", "Morning Show", start = 1_000L, stop = 4_600L).isLive))
        assertFalse(decide(isLive = IptvTarget("p1:ch:7", "Kick-off Match", start = 1_700_000_000L, stop = 1_700_007_200L).isLive))

        // Paused, another target's stream, channel change, release/backoff/in-flight open, terminal phases, sleep timer, leaving
        assertFalse(decide(playWhenReady = false))
        assertFalse(decide(holdsTarget = false))
        assertFalse(decide(isActiveState = false))
        assertFalse(decide(isRecoveryTarget = false))
        assertFalse(decide(ended = false))
        assertFalse(decide(phase = Phase.RECONNECTING, conn = Conn.RELEASING))
        assertFalse(decide(phase = Phase.RECONNECTING, conn = Conn.CLOSED))
        assertFalse(decide(phase = Phase.RECONNECTING, conn = Conn.OPENING))
        assertFalse(decide(phase = Phase.SWITCHED, conn = Conn.OPENING))
        assertFalse(decide(phase = Phase.FAILED))
        assertFalse(decide(phase = Phase.DENIED))
        assertFalse(decide(phase = Phase.BLOCKED))
        assertFalse(decide(phase = Phase.ENDED))
        assertFalse(decide(sleepHeld = true))
        assertFalse(decide(hasOwner = false))
    }

    @Test
    fun shortLivedDropsBeforeStableHitAttemptsLimitAndFail() {
        // Provider closes every new connection after a few seconds (< STABLE_MS): Recovered runs, Stable never does
        var s = live
        repeat(StreamRecovery.MAX_ATTEMPTS) { i ->
            val (afterFault, fx) = run(s, Event.Fault(0, canHls = s.format == "ts"))
            assertEquals(Phase.RECONNECTING, afterFault.phase)
            assertEquals(i + 1, afterFault.attempt)
            assertEquals("ts", afterFault.format)
            assertEquals(listOf(Effect.Release), fx)
            s = run(afterFault, Event.Released, Event.Opened, Event.Recovered).first
            assertEquals(Phase.PLAYING, s.phase)
            assertTrue(s.unstable)
        }
        // TS attempts spent: switches to HLS for SWITCH_ATTEMPTS short-lived tries
        repeat(StreamRecovery.SWITCH_ATTEMPTS) { i ->
            val (afterFault, fx) = run(s, Event.Fault(0, canHls = s.format == "ts"))
            assertEquals(Phase.SWITCHED, afterFault.phase)
            assertEquals(i + 1, afterFault.attempt)
            assertEquals("m3u8", afterFault.format)
            assertTrue(afterFault.switched)
            assertEquals(listOf(Effect.Release), fx)
            s = run(afterFault, Event.Released, Event.Opened, Event.Recovered).first
            assertEquals(Phase.PLAYING, s.phase)
            assertTrue(s.unstable)
        }
        // Next short-lived drop hits the attempts limit and stops on the failure screen (never loops)
        val (failed, fx) = run(s, Event.Fault(0, canHls = s.format == "ts"))
        assertEquals(Phase.FAILED, failed.phase)
        assertTrue(fx.contains(Effect.CancelTimers))
        assertTrue(fx.contains(Effect.Release))
        assertFalse(fx.any { it is Effect.Open })
        assertEquals("This channel isn't responding. Try another channel or retry.", StreamRecovery.copy(failed))
    }

    @Test
    fun vodGrowingSlowlyUnder90sNeverReconnectsAndReportsOnce() {
        // Starts at fake clock 0 ms to verify zero timestamp is handled safely
        var w = StallWatch()
        var shownAt: Long? = null
        var reportedCount = 0
        var faults = 0
        var buf = 120_000L
        for (sec in 0..89) {
            val now = sec * 1_000L
            buf += 200L // ~0.2x arrival: slow but steadily growing
            val d =
                StreamRecovery.watchStall(
                    prev = w,
                    nowMs = now,
                    live = false,
                    buffering = true,
                    positionMs = 120_000L,
                    bufferedMs = buf,
                    bytesLoaded = 0L,
                )
            w = d.state
            if (d.showStall) {
                assertNull("buffering notice shown only once", shownAt)
                shownAt = now
            }
            if (d.reportStall) reportedCount++
            if (d.fault) faults++
        }
        assertEquals(StreamRecovery.VOD_STALL_MS, shownAt)
        assertEquals(1, reportedCount)
        assertEquals(0, faults)

        // Resuming playback clears the calm buffering notice
        val resumed =
            StreamRecovery.watchStall(
                prev = w,
                nowMs = 90_000L,
                live = false,
                buffering = false,
                positionMs = 121_000L,
                bufferedMs = buf,
                bytesLoaded = 0L,
            )
        assertTrue(resumed.clearStall)
        assertFalse(resumed.fault)

        // Growing via bytesLoaded alone (bufferedPosition temporarily flat) prevents idle reconnect under 90 s
        var wb = StallWatch()
        var byteFaults = 0
        var byteReports = 0
        for (sec in 0..89) {
            val d =
                StreamRecovery.watchStall(
                    prev = wb,
                    nowMs = 1_000_000L + sec * 1_000L,
                    live = false,
                    buffering = true,
                    positionMs = 60_000L,
                    bufferedMs = 60_000L,
                    bytesLoaded = sec * 65_536L,
                )
            wb = d.state
            if (d.reportStall) byteReports++
            if (d.fault) byteFaults++
        }
        assertEquals(1, byteReports)
        assertEquals(0, byteFaults)
    }

    @Test
    fun vodTrickleCapFaultsAt90sAndSeekOrPauseStartsNewCount() {
        val t0 = 600_000L
        var w = StallWatch()
        var reports = 0
        var faultAt: Long? = null
        // 100 B/s trickle keeps idle < 30 s, but absolute VOD_MAX_BUFFER_MS (90 s) forces a reconnect
        for (sec in 0..90) {
            val now = t0 + sec * 1_000L
            val d =
                StreamRecovery.watchStall(
                    prev = w,
                    nowMs = now,
                    live = false,
                    buffering = true,
                    positionMs = 120_000L,
                    bufferedMs = 120_000L,
                    bytesLoaded = sec * 100L,
                )
            w = d.state
            if (d.reportStall) reports++
            if (d.fault) faultAt = now - t0
        }
        assertEquals(1, reports)
        assertEquals(StreamRecovery.VOD_MAX_BUFFER_MS, faultAt)
        assertNull("state resets after 90 s trickle fault", w.sinceMs)

        // Pause at 80 s of a trickle starts a fresh 90 s count after unpause
        var wp = StallWatch()
        for (sec in 0..80) {
            val d = StreamRecovery.watchStall(wp, t0 + sec * 1_000L, live = false, buffering = true, positionMs = 120_000L, bufferedMs = 120_000L, bytesLoaded = sec * 100L)
            wp = d.state
            assertFalse(d.fault)
        }
        val paused = StreamRecovery.watchStall(wp, t0 + 81_000L, live = false, buffering = false, positionMs = 120_000L, bufferedMs = 120_000L, bytesLoaded = 8_100L)
        assertTrue(paused.clearStall)
        wp = paused.state
        for (sec in 85..174) {
            val d = StreamRecovery.watchStall(wp, t0 + sec * 1_000L, live = false, buffering = true, positionMs = 120_000L, bufferedMs = 120_000L, bytesLoaded = sec * 100L)
            wp = d.state
            assertFalse("pause must start a new 90 s count (sec=$sec)", d.fault)
        }
        val faultAfterPause = StreamRecovery.watchStall(wp, t0 + 175_000L, live = false, buffering = true, positionMs = 120_000L, bufferedMs = 120_000L, bytesLoaded = 17_500L)
        assertTrue(faultAfterPause.fault)

        // Seek at 80 s of a trickle also starts a fresh 90 s count
        var ws = StallWatch()
        for (sec in 0..80) {
            val d = StreamRecovery.watchStall(ws, t0 + sec * 1_000L, live = false, buffering = true, positionMs = 120_000L, bufferedMs = 120_000L, bytesLoaded = sec * 100L)
            ws = d.state
            assertFalse(d.fault)
        }
        val sought = StreamRecovery.watchStall(ws, t0 + 81_000L, live = false, buffering = true, positionMs = 300_000L, bufferedMs = 300_000L, bytesLoaded = 8_100L)
        assertTrue(sought.clearStall)
        assertFalse(sought.fault)
        ws = sought.state
        for (sec in 82..170) {
            val d = StreamRecovery.watchStall(ws, t0 + sec * 1_000L, live = false, buffering = true, positionMs = 300_000L, bufferedMs = 300_000L, bytesLoaded = sec * 100L)
            ws = d.state
            assertFalse("seek must start a new 90 s count (sec=$sec)", d.fault)
        }
        val faultAfterSeek = StreamRecovery.watchStall(ws, t0 + 171_000L, live = false, buffering = true, positionMs = 300_000L, bufferedMs = 300_000L, bytesLoaded = 17_100L)
        assertTrue(faultAfterSeek.fault)
    }

    @Test
    fun vodNoGrowthFor30sShowsLineAt10sAndReconnectsAt30s() {
        val t0 = 500_000L
        var w = StallWatch()
        var shownAt: Long? = null
        var reportedAt: Long? = null
        var faultAt: Long? = null
        for (sec in 0..30) {
            val now = t0 + sec * 1_000L
            val d =
                StreamRecovery.watchStall(
                    prev = w,
                    nowMs = now,
                    live = false,
                    buffering = true,
                    positionMs = 300_000L,
                    bufferedMs = 300_000L,
                    bytesLoaded = 4_000_000L,
                )
            w = d.state
            if (d.showStall) shownAt = now - t0
            if (d.reportStall) reportedAt = now - t0
            if (d.fault) faultAt = now - t0
        }
        assertEquals(StreamRecovery.VOD_STALL_MS, shownAt)
        assertEquals(StreamRecovery.VOD_IDLE_MS, reportedAt)
        assertEquals(StreamRecovery.VOD_IDLE_MS, faultAt)
        assertNull("state resets after fault", w.sinceMs)
    }

    @Test
    fun vodGrowthThenStopReconnects30sAfterLastGrowthWithSingleReport() {
        val t0 = 1_000_000L
        var w = StallWatch()
        var buf = 60_000L
        var reports = 0
        var faultAtSec: Int? = null
        for (sec in 0..55) {
            if (sec in 1..20) buf += 500L // grows for 20 s, then stops completely
            val d =
                StreamRecovery.watchStall(
                    prev = w,
                    nowMs = t0 + sec * 1_000L,
                    live = false,
                    buffering = true,
                    positionMs = 60_000L,
                    bufferedMs = buf,
                    bytesLoaded = 10_000L,
                )
            w = d.state
            if (d.reportStall) reports++
            if (d.fault) {
                faultAtSec = sec
                break
            }
        }
        assertEquals(50, faultAtSec)
        assertEquals("server stall reported once for the whole freeze", 1, reports)
    }

    @Test
    fun vodPauseDuringBufferingClearsNoticeAndResetsTimers() {
        val t0 = 2_000_000L
        var w = StallWatch()
        // Buffer with no growth for 25 s (past the 10 s notice, before the 30 s fault)
        for (sec in 0..25) {
            val d = StreamRecovery.watchStall(w, t0 + sec * 1_000L, live = false, buffering = true, positionMs = 90_000L, bufferedMs = 90_000L, bytesLoaded = 0L)
            w = d.state
            assertFalse(d.fault)
        }
        assertTrue(w.stallShown)

        // Pause for 60 s (playWhenReady = false -> buffering = false)
        val paused = StreamRecovery.watchStall(w, t0 + 26_000L, live = false, buffering = false, positionMs = 90_000L, bufferedMs = 90_000L, bytesLoaded = 0L)
        assertTrue(paused.clearStall)
        assertFalse(paused.fault)
        assertFalse(paused.reportStall)
        w = paused.state
        for (sec in 27..86) {
            val d = StreamRecovery.watchStall(w, t0 + sec * 1_000L, live = false, buffering = false, positionMs = 90_000L, bufferedMs = 90_000L, bytesLoaded = 0L)
            w = d.state
            assertFalse(d.fault)
            assertFalse(d.reportStall)
        }

        // Unpause: gets a fresh 30 s idle window rather than faulting immediately
        for (sec in 87..116) {
            val d = StreamRecovery.watchStall(w, t0 + sec * 1_000L, live = false, buffering = true, positionMs = 90_000L, bufferedMs = 90_000L, bytesLoaded = 0L)
            w = d.state
            assertFalse("must not fault before 30 s after unpause (sec=$sec)", d.fault)
        }
        val fault = StreamRecovery.watchStall(w, t0 + 117_000L, live = false, buffering = true, positionMs = 90_000L, bufferedMs = 90_000L, bytesLoaded = 0L)
        assertTrue(fault.fault)
        assertTrue(fault.reportStall)
    }

    @Test
    fun vodSeekDuringBufferingResetsTimersAndClearsOldNotice() {
        val t0 = 3_000_000L
        var w = StallWatch()
        for (sec in 0..25) {
            val d = StreamRecovery.watchStall(w, t0 + sec * 1_000L, live = false, buffering = true, positionMs = 600_000L, bufferedMs = 600_000L, bytesLoaded = 0L)
            w = d.state
            assertFalse(d.fault)
        }
        assertTrue(w.stallShown)

        // Seek backwards during buffering: clears old notice and starts a fresh 10 s / 30 s window
        val seeked = StreamRecovery.watchStall(w, t0 + 26_000L, live = false, buffering = true, positionMs = 120_000L, bufferedMs = 120_000L, bytesLoaded = 0L)
        assertTrue(seeked.clearStall)
        assertFalse(seeked.fault)
        assertFalse(seeked.showStall)
        w = seeked.state

        for (sec in 27..55) {
            val d = StreamRecovery.watchStall(w, t0 + sec * 1_000L, live = false, buffering = true, positionMs = 120_000L, bufferedMs = 120_000L, bytesLoaded = 0L)
            w = d.state
            assertFalse("must not fault at old 30 s deadline (sec=$sec)", d.fault)
            if (sec == 36) assertTrue("fresh buffering notice 10 s after seek", d.showStall)
        }
        val fault = StreamRecovery.watchStall(w, t0 + 56_000L, live = false, buffering = true, positionMs = 120_000L, bufferedMs = 120_000L, bytesLoaded = 0L)
        assertTrue(fault.fault)

        // Forward seek during buffering also clears old notice and starts a fresh 10 s / 30 s window
        var wf = StallWatch()
        for (sec in 0..25) {
            val d = StreamRecovery.watchStall(wf, t0 + sec * 1_000L, live = false, buffering = true, positionMs = 600_000L, bufferedMs = 600_000L, bytesLoaded = 0L)
            wf = d.state
            assertFalse(d.fault)
        }
        assertTrue(wf.stallShown)
        val forward = StreamRecovery.watchStall(wf, t0 + 26_000L, live = false, buffering = true, positionMs = 900_000L, bufferedMs = 900_000L, bytesLoaded = 0L)
        assertTrue(forward.clearStall)
        assertFalse(forward.fault)
        assertFalse(forward.showStall)
        wf = forward.state
        for (sec in 27..55) {
            val d = StreamRecovery.watchStall(wf, t0 + sec * 1_000L, live = false, buffering = true, positionMs = 900_000L, bufferedMs = 900_000L, bytesLoaded = 0L)
            wf = d.state
            assertFalse("must not fault at old 30 s deadline after forward seek (sec=$sec)", d.fault)
            if (sec == 36) assertTrue("fresh buffering notice 10 s after forward seek", d.showStall)
        }
        val forwardFault = StreamRecovery.watchStall(wf, t0 + 56_000L, live = false, buffering = true, positionMs = 900_000L, bufferedMs = 900_000L, bytesLoaded = 0L)
        assertTrue(forwardFault.fault)
    }

    @Test
    fun vodBufferedPositionJumpingBackAfterSeekStillCountsSubsequentGrowth() {
        val t0 = 4_000_000L
        // Position already reflects the seek target (120 s), while bufferedPosition initially still reports pre-seek 620 s
        var w = StreamRecovery.watchStall(StallWatch(), t0, live = false, buffering = true, positionMs = 120_000L, bufferedMs = 620_000L, bytesLoaded = 0L).state
        // Player flushes old buffer: bufferedPosition jumps back to 120 s
        w = StreamRecovery.watchStall(w, t0 + 2_000L, live = false, buffering = true, positionMs = 120_000L, bufferedMs = 120_000L, bytesLoaded = 0L).state

        // Slow growth from 120 s (still far below old 620 s) must count as progress and never reconnect
        var buf = 120_000L
        for (sec in 3..60) {
            buf += 500L
            val d = StreamRecovery.watchStall(w, t0 + sec * 1_000L, live = false, buffering = true, positionMs = 120_000L, bufferedMs = buf, bytesLoaded = 0L)
            w = d.state
            assertFalse("growth after backward jump must not fault (sec=$sec)", d.fault)
        }

        // A backward jump with NO subsequent growth still reconnects 30 s after last real progress
        var stuck = StreamRecovery.watchStall(StallWatch(), t0, live = false, buffering = true, positionMs = 120_000L, bufferedMs = 620_000L, bytesLoaded = 0L).state
        stuck = StreamRecovery.watchStall(stuck, t0 + 2_000L, live = false, buffering = true, positionMs = 120_000L, bufferedMs = 120_000L, bytesLoaded = 0L).state
        for (sec in 3..29) {
            val d = StreamRecovery.watchStall(stuck, t0 + sec * 1_000L, live = false, buffering = true, positionMs = 120_000L, bufferedMs = 120_000L, bytesLoaded = 0L)
            stuck = d.state
            assertFalse(d.fault)
        }
        val fault = StreamRecovery.watchStall(stuck, t0 + 30_000L, live = false, buffering = true, positionMs = 120_000L, bufferedMs = 120_000L, bytesLoaded = 0L)
        assertTrue(fault.fault)
    }

    @Test
    fun liveWatchStallIsUnchangedAt10And15s() {
        val t0 = 5_000_000L
        var w = StallWatch()
        var shownAt: Long? = null
        var faultAt: Long? = null
        var reportedAt: Long? = null
        for (sec in 0..15) {
            val now = t0 + sec * 1_000L
            // Even if bufferedMs and bytesLoaded grow, live stays on the exact 10 s / 15 s schedule
            val d =
                StreamRecovery.watchStall(
                    prev = w,
                    nowMs = now,
                    live = true,
                    buffering = true,
                    positionMs = 10_000L,
                    bufferedMs = 10_000L + sec * 500L,
                    bytesLoaded = sec * 50_000L,
                )
            w = d.state
            if (d.showStall) shownAt = now - t0
            if (d.reportStall) reportedAt = now - t0
            if (d.fault) faultAt = now - t0
        }
        assertEquals(StreamRecovery.LIVE_STALL_MS, shownAt)
        assertEquals(StreamRecovery.LIVE_FAULT_MS, reportedAt)
        assertEquals(StreamRecovery.LIVE_FAULT_MS, faultAt)

        // Recovering after 10 s clears the stall notice
        var w2 = StallWatch()
        for (sec in 0..10) {
            w2 = StreamRecovery.watchStall(w2, t0 + sec * 1_000L, live = true, buffering = true, positionMs = 0L, bufferedMs = 0L, bytesLoaded = 0L).state
        }
        val cleared = StreamRecovery.watchStall(w2, t0 + 12_000L, live = true, buffering = false, positionMs = 0L, bufferedMs = 0L, bytesLoaded = 0L)
        assertTrue(cleared.clearStall)
        assertFalse(cleared.fault)
    }

    @Test
    fun vodStallReusesCalmBufferingCopyAndRecoversCleanly() {
        val vod = StreamRecovery.State(live = false)
        val (stalled, fx1) = run(vod, Event.Stall(120))
        assertEquals(Phase.STALLED, stalled.phase)
        assertTrue(fx1.isEmpty())
        assertEquals("Stream is buffering…", StreamRecovery.copy(stalled))

        val (playing, fx2) = run(stalled, Event.Recovered)
        assertEquals(Phase.PLAYING, playing.phase)
        assertEquals(0, playing.attempt)
        assertFalse(playing.unstable)
        assertNull(StreamRecovery.copy(playing))
        assertTrue(fx2.isEmpty())
    }

    @Test
    fun unstableStallKeepsCountingOnFaultAndStaysUnstableOnRecovered() {
        val vod = StreamRecovery.State(live = false)
        val unstable = run(vod, Event.Fault(120, false), Event.Released, Event.Opened, Event.Recovered).first
        assertEquals(Phase.PLAYING, unstable.phase)
        assertEquals(1, unstable.attempt)
        assertTrue(unstable.unstable)

        val (stalled, fx) = run(unstable, Event.Stall(135))
        assertEquals(Phase.STALLED, stalled.phase)
        assertEquals(1, stalled.attempt)
        assertTrue(stalled.unstable)
        assertTrue(fx.isEmpty())

        // Event.Stable while STALLED is dropped (does not forgive attempts mid-freeze)
        val stillStalled = run(stalled, Event.Stable).first
        assertEquals(Phase.STALLED, stillStalled.phase)
        assertEquals(1, stillStalled.attempt)
        assertTrue(stillStalled.unstable)

        // Fault from STALLED + unstable keeps counting attempts (1 -> 2)
        val faulted = run(stillStalled, Event.Fault(135, false)).first
        assertEquals(Phase.RECONNECTING, faulted.phase)
        assertEquals(2, faulted.attempt)

        // Recovered from STALLED + unstable stays unstable until Stable fires while PLAYING
        val recovered = run(stillStalled, Event.Recovered).first
        assertEquals(Phase.PLAYING, recovered.phase)
        assertEquals(1, recovered.attempt)
        assertTrue(recovered.unstable)
        val stable = run(recovered, Event.Stable).first
        assertEquals(0, stable.attempt)
        assertFalse(stable.unstable)
    }

    @Test
    fun vodRemuxOpeningIdleLimitWaitsUntilMaxBuffer() {
        val t0 = 6_000_000L
        var w = StallWatch()
        for (sec in 0..89) {
            val d =
                StreamRecovery.watchStall(
                    prev = w,
                    nowMs = t0 + sec * 1_000L,
                    live = false,
                    buffering = true,
                    positionMs = 0L,
                    bufferedMs = 0L,
                    bytesLoaded = 0L,
                    idleMs = StreamRecovery.VOD_MAX_BUFFER_MS,
                )
            w = d.state
            assertFalse("remux open must not fault before 90 s (sec=$sec)", d.fault)
        }
        val fault =
            StreamRecovery.watchStall(
                prev = w,
                nowMs = t0 + 90_000L,
                live = false,
                buffering = true,
                positionMs = 0L,
                bufferedMs = 0L,
                bytesLoaded = 0L,
                idleMs = StreamRecovery.VOD_MAX_BUFFER_MS,
            )
        assertTrue(fault.fault)
    }
}
