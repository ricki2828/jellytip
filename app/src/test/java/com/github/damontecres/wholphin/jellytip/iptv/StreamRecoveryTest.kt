package com.github.damontecres.wholphin.jellytip.iptv

import com.github.damontecres.wholphin.jellytip.iptv.StreamRecovery.Conn
import com.github.damontecres.wholphin.jellytip.iptv.StreamRecovery.Denied
import com.github.damontecres.wholphin.jellytip.iptv.StreamRecovery.Effect
import com.github.damontecres.wholphin.jellytip.iptv.StreamRecovery.Event
import com.github.damontecres.wholphin.jellytip.iptv.StreamRecovery.Phase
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
}
