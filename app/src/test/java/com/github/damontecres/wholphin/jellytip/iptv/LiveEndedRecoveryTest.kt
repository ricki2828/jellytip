@file:OptIn(markerClass = [UnstableApi::class])

package com.github.damontecres.wholphin.jellytip.iptv

import android.net.Uri
import android.os.Looper
import androidx.compose.runtime.MutableState
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import com.github.damontecres.wholphin.jellytip.sleep.JellytipSleepTimer
import com.github.damontecres.wholphin.services.ScreensaverService
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/**
 * A live IPTV channel reaching STATE_ENDED while playing (provider closed the connection) must enter stream recovery
 * right away, report the fault, and keep sound and screen on during reconnect; non-live targets, paused/stale players,
 * active recovery, sleep stops and leaving must stay untouched.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LiveEndedRecoveryTest {
    private val live = IptvTarget("p1:ch:7", "Harbour News")
    private val otherLive = IptvTarget("p1:ch:8", "Harbour Sport")
    private val active = mutableListOf<JellytipIptvPlayback>()

    @After
    fun tearDown() {
        active.forEach { it.stop("test cleanup") }
        active.clear()
        IptvStreamFail.forgetLocal(live.channelId)
        IptvStreamFail.forgetLocal(otherLive.channelId)
        IptvStreamFail.forgetLocal("p1:m:1")
        IptvStreamFail.forgetLocal("p1:e:3")
        JellytipSleepTimer.reset()
    }

    private fun Any.get(name: String): Any? = javaClass.getDeclaredField(name).apply { isAccessible = true }.get(this)

    private fun Any.set(
        name: String,
        value: Any?,
    ) = javaClass.getDeclaredField(name).apply { isAccessible = true }.set(this, value)

    private fun JellytipIptvPlayback.updateKeepScreenOn(p: Player?) {
        javaClass
            .getDeclaredMethod("updateKeepScreenOn", Player::class.java)
            .apply { isAccessible = true }
            .invoke(this, p)
    }

    private fun JellytipIptvPlayback.playerListener(): Player.Listener = get("listener") as Player.Listener

    private fun okAnswer(format: String = "ts") =
        IptvPlayResult.Ok(
            IptvPlayAnswer(
                url = "/v1/iptv/stream/harbour.$format",
                mime = if (format == "ts") "video/mp2t" else "application/vnd.apple.mpegurl",
                kind = "live",
                expires = null,
                growing = false,
            ),
        )

    private fun httpError(code: Int): PlaybackException {
        val http =
            HttpDataSource.InvalidResponseCodeException(
                code,
                null,
                null,
                emptyMap(),
                DataSpec(Uri.parse("http://example.invalid/live.ts")),
                ByteArray(0),
            )
        return mockk(relaxed = true) { every { cause } returns http }
    }

    private data class Harness(
        val playback: JellytipIptvPlayback,
        val service: JellytipIptvService,
        val exo: ExoPlayer,
        val screenCalls: MutableList<Boolean>,
        var state: Int,
        var playWhenReady: Boolean,
    )

    private fun harness(
        target: IptvTarget,
        playState: IptvPlayState = IptvPlayState.Playing(target),
        loaded: IptvTarget? = target,
        recTarget: IptvTarget? = target,
        recState: StreamRecovery.State = StreamRecovery.State(live = target.isLive),
        playWhenReady: Boolean = true,
    ): Harness {
        val screenCalls = mutableListOf<Boolean>()
        val screensaver =
            mockk<ScreensaverService>(relaxed = true) {
                every { keepScreenOn(any()) } answers { screenCalls += firstArg<Boolean>() }
            }
        val service =
            mockk<JellytipIptvService>(relaxed = true) {
                coEvery { playItem(any(), any(), any(), any()) } answers { okAnswer(secondArg<String>()) }
                coEvery { streamUrl(any()) } answers { "http://example.invalid${firstArg<String>()}" }
            }
        val exo =
            mockk<ExoPlayer>(relaxed = true) {
                every { currentPosition } returns 12_000L
            }
        val playback =
            JellytipIptvPlayback(
                service,
                ApplicationProvider.getApplicationContext(),
                screensaver,
            ).also { active += it }
        playback.attach("full#1")
        @Suppress("UNCHECKED_CAST")
        (playback.get("player\$delegate") as MutableState<ExoPlayer?>).value = exo
        @Suppress("UNCHECKED_CAST")
        (playback.get("_state") as MutableStateFlow<IptvPlayState>).value = playState
        playback.set("loadedTarget", loaded)
        playback.set("recTarget", recTarget)
        playback.set("rec", recState)
        val h = Harness(playback, service, exo, screenCalls, Player.STATE_READY, playWhenReady)
        every { exo.playbackState } answers { h.state }
        every { exo.playWhenReady } answers { h.playWhenReady }
        every { exo.playWhenReady = any() } answers { h.playWhenReady = firstArg<Boolean>() }
        every { exo.stop() } answers { h.state = Player.STATE_IDLE }
        every { exo.prepare() } answers { h.state = Player.STATE_BUFFERING }
        return h
    }

    @Test
    fun liveStreamEndedWhilePlayingStartsRecoveryAndKeepsScreenAndSoundOn() {
        val h = harness(live)
        h.playback.updateKeepScreenOn(h.exo)
        assertEquals(listOf(true), h.screenCalls)

        h.state = Player.STATE_ENDED
        h.playback.playerListener().onPlaybackStateChanged(Player.STATE_ENDED)
        h.playback.updateKeepScreenOn(h.exo)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(IptvPlayState.Opening(live), h.playback.state.value)
        assertEquals("Reconnecting… (1 of 4)", h.playback.note.value)
        assertEquals("stall", IptvStreamFail.failOf(live.channelId, null)?.reason)
        assertEquals(listOf(true), h.screenCalls)
        assertEquals(1f, h.playback.get("volume") as Float, 0f)
        verify { h.exo.stop() }
    }

    @Test
    fun nonLiveTargetsIgnoreStateEnded() {
        val targets =
            listOf(
                IptvTarget("p1:m:1", "Night Harbour", vodId = "p1:m:1"),
                IptvTarget("p1:e:3", "Tidewater", seriesId = "p1:s:9", episodeId = "p1:e:3"),
                IptvTarget("rec-4", "Harbour Match", recordingId = "rec-4"),
                IptvTarget("p1:ch:7", "Morning Show", start = 1_000L, stop = 4_600L),
                IptvTarget("p1:ch:7", "Kick-off Match", start = 1_700_000_000L, stop = 1_700_007_200L),
            )
        for (t in targets) {
            val h = harness(t)
            h.playback.updateKeepScreenOn(h.exo)
            h.state = Player.STATE_ENDED
            h.playback.playerListener().onPlaybackStateChanged(Player.STATE_ENDED)
            h.playback.updateKeepScreenOn(h.exo)
            shadowOf(Looper.getMainLooper()).idle()

            assertEquals(IptvPlayState.Playing(t), h.playback.state.value)
            assertNull(h.playback.note.value)
            assertEquals(listOf(true, false), h.screenCalls)
        }
    }

    @Test
    fun pausedStaleRecoveringSleepAndLeavingIgnoreStateEnded() {
        // Paused player
        val paused = harness(live, playWhenReady = false)
        paused.state = Player.STATE_ENDED
        paused.playback.playerListener().onPlaybackStateChanged(Player.STATE_ENDED)
        assertEquals(IptvPlayState.Playing(live), paused.playback.state.value)
        assertNull(paused.playback.note.value)

        // Player holds another target's stream
        val wrongLoaded = harness(live, loaded = otherLive)
        wrongLoaded.state = Player.STATE_ENDED
        wrongLoaded.playback.playerListener().onPlaybackStateChanged(Player.STATE_ENDED)
        assertEquals(IptvPlayState.Playing(live), wrongLoaded.playback.state.value)
        assertNull(wrongLoaded.playback.note.value)

        // Old stream's ENDED during a channel change (Opening new target)
        val zapping = harness(live, playState = IptvPlayState.Opening(live), loaded = otherLive)
        zapping.state = Player.STATE_ENDED
        zapping.playback.playerListener().onPlaybackStateChanged(Player.STATE_ENDED)
        assertEquals(IptvPlayState.Opening(live), zapping.playback.state.value)
        assertNull(zapping.playback.note.value)

        // Recovery already releasing / opening (no stream held yet; a late ENDED must not count as a second attempt)
        val recovering =
            harness(
                live,
                playState = IptvPlayState.Opening(live),
                loaded = null,
                recState = StreamRecovery.State(live = true, phase = StreamRecovery.Phase.RECONNECTING, attempt = 1, conn = StreamRecovery.Conn.OPENING),
            )
        recovering.state = Player.STATE_ENDED
        recovering.playback.playerListener().onPlaybackStateChanged(Player.STATE_ENDED)
        assertEquals(1, (recovering.playback.get("rec") as StreamRecovery.State).attempt)
        assertNull(IptvStreamFail.failOf(live.channelId, null))

        // Stopped by sleep timer
        JellytipSleepTimer.stoppedBySleep()
        val sleeping = harness(live)
        sleeping.state = Player.STATE_ENDED
        sleeping.playback.playerListener().onPlaybackStateChanged(Player.STATE_ENDED)
        assertEquals(IptvPlayState.Playing(live), sleeping.playback.state.value)
        assertNull(sleeping.playback.note.value)
        JellytipSleepTimer.reset()

        // Leaving Live TV (detached, inside handover window before stop)
        val leaving = harness(live)
        leaving.playback.detach("full#1")
        leaving.state = Player.STATE_ENDED
        leaving.playback.playerListener().onPlaybackStateChanged(Player.STATE_ENDED)
        assertEquals(IptvPlayState.Playing(live), leaving.playback.state.value)
        assertNull(leaving.playback.note.value)
        assertNull(IptvStreamFail.failOf(live.channelId, null))
    }

    @Test
    fun keepScreenOnTurnsOffWhenRecoveryGivesUp() {
        val lastHls =
            StreamRecovery.State(
                live = true,
                phase = StreamRecovery.Phase.PLAYING,
                attempt = StreamRecovery.SWITCH_ATTEMPTS,
                max = StreamRecovery.SWITCH_ATTEMPTS,
                format = "m3u8",
                switched = true,
                unstable = true,
            )
        val h = harness(live, recState = lastHls)
        h.playback.updateKeepScreenOn(h.exo)
        assertEquals(listOf(true), h.screenCalls)

        h.state = Player.STATE_ENDED
        h.playback.playerListener().onPlaybackStateChanged(Player.STATE_ENDED)
        h.playback.updateKeepScreenOn(h.exo)
        shadowOf(Looper.getMainLooper()).idle()

        val failed = h.playback.state.value as IptvPlayState.Failed
        assertEquals(FailCause.GAVE_UP, failed.cause)
        assertTrue(failed.canRetry)
        assertEquals(listOf(true, false), h.screenCalls)
    }

    @Test
    fun liveStreamEndedWhileOpeningAtFirstOpenStartsRecoveryOnce() {
        val h = harness(live, playState = IptvPlayState.Idle, loaded = null, recTarget = null)
        h.playback.play(live, "tune")
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(IptvPlayState.Opening(live), h.playback.state.value)
        assertTrue(h.playback.holds(live))

        h.state = Player.STATE_ENDED
        h.playback.playerListener().onPlaybackStateChanged(Player.STATE_ENDED)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(IptvPlayState.Opening(live), h.playback.state.value)
        assertEquals("Reconnecting… (1 of 4)", h.playback.note.value)
        val rec = h.playback.get("rec") as StreamRecovery.State
        assertEquals(StreamRecovery.Phase.RECONNECTING, rec.phase)
        assertEquals(1, rec.attempt)
        assertEquals(StreamRecovery.Conn.OPENING, rec.conn)
        assertFalse(h.playback.holds(live))
        assertEquals(listOf(true), h.screenCalls)

        // A duplicate ENDED for the same drop never counts as a second attempt
        h.state = Player.STATE_ENDED
        h.playback.playerListener().onPlaybackStateChanged(Player.STATE_ENDED)
        assertEquals(1, (h.playback.get("rec") as StreamRecovery.State).attempt)
    }

    @Test
    fun anEndBeforeThePageIsThereIsSeenWhenItComes() {
        val h = harness(live, playState = IptvPlayState.Opening(live))
        h.playback.detach("full#1")
        h.state = Player.STATE_ENDED
        h.playback.playerListener().onPlaybackStateChanged(Player.STATE_ENDED)
        assertNull(h.playback.note.value)

        h.playback.attach("full#2")
        assertEquals("Reconnecting… (1 of 4)", h.playback.note.value)
    }

    @Test
    fun aChannelChangeDoesNotLetTheScreenGoInBetween() {
        val h = harness(live)
        h.playback.updateKeepScreenOn(h.exo)
        // The real player answers a new item with a state event at once
        every { h.exo.setMediaItem(any()) } answers {
            h.state = Player.STATE_BUFFERING
            h.playback.updateKeepScreenOn(h.exo)
        }
        h.playback.play(otherLive, "zap")
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(h.playback.holds(otherLive))
        assertEquals(listOf(true), h.screenCalls)
    }

    @Test
    fun aRenewedLinkGoesOnWhereTheFilmWas() {
        val film = IptvTarget("p1:m:1", "Night Harbour", vodId = "p1:m:1")
        val h = harness(film)
        // As the real player: stopped and emptied it has no position
        every { h.exo.currentPosition } answers { if (h.state == Player.STATE_IDLE) 0L else 1_200_000L }
        h.playback.playerListener().onPlayerError(httpError(410))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1_200_000L, h.playback.get("openStartMs"))
    }

    @Test
    fun liveStreamEndedWhileOpeningAtRecoveryReopenAdvancesToFailureScreen() {
        val h = harness(live, playState = IptvPlayState.Idle, loaded = null, recTarget = null)
        h.playback.play(live, "tune")
        shadowOf(Looper.getMainLooper()).idle()

        // First open ends before first picture -> TS attempt 1 of 4
        h.state = Player.STATE_ENDED
        h.playback.playerListener().onPlaybackStateChanged(Player.STATE_ENDED)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("Reconnecting… (1 of 4)", h.playback.note.value)

        // TS attempts 1..4 then HLS attempts 1..2 all end while Opening before first picture
        val delays =
            listOf(
                StreamRecovery.backoffMs(1),
                StreamRecovery.backoffMs(2),
                StreamRecovery.backoffMs(3),
                StreamRecovery.backoffMs(4),
                StreamRecovery.GRACE_MS,
                StreamRecovery.backoffMs(2),
            )
        delays.forEachIndexed { idx, delayMs ->
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(delayMs + 50L))
            assertTrue(h.playback.holds(live))
            assertEquals(StreamRecovery.Conn.HELD, (h.playback.get("rec") as StreamRecovery.State).conn)

            h.state = Player.STATE_ENDED
            h.playback.playerListener().onPlaybackStateChanged(Player.STATE_ENDED)
            shadowOf(Looper.getMainLooper()).idle()

            val rec = h.playback.get("rec") as StreamRecovery.State
            when {
                idx < 3 -> {
                    assertEquals(StreamRecovery.Phase.RECONNECTING, rec.phase)
                    assertEquals(idx + 2, rec.attempt)
                    assertEquals("ts", rec.format)
                }
                idx == 3 -> {
                    assertEquals(StreamRecovery.Phase.SWITCHED, rec.phase)
                    assertEquals(1, rec.attempt)
                    assertEquals("m3u8", rec.format)
                }
                idx == 4 -> {
                    assertEquals(StreamRecovery.Phase.SWITCHED, rec.phase)
                    assertEquals(2, rec.attempt)
                    assertEquals("m3u8", rec.format)
                }
                else -> assertEquals(StreamRecovery.Phase.FAILED, rec.phase)
            }
        }

        val failed = h.playback.state.value as IptvPlayState.Failed
        assertEquals(FailCause.GAVE_UP, failed.cause)
        assertTrue(failed.canRetry)
        assertNull(h.playback.note.value)
        assertEquals(listOf(true, false), h.screenCalls)
    }

    @Test
    fun recoveryReopenReadyInsidePrepareClearsReconnecting() {
        val h = harness(live)
        h.state = Player.STATE_ENDED
        h.playback.playerListener().onPlaybackStateChanged(Player.STATE_ENDED)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("Reconnecting… (1 of 4)", h.playback.note.value)

        // Event.Opened before p.prepare() lets a synchronous STATE_READY dispatch Recovered and clear "Reconnecting…"
        every { h.exo.prepare() } answers {
            h.state = Player.STATE_READY
            h.playback.playerListener().onPlaybackStateChanged(Player.STATE_READY)
        }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(StreamRecovery.backoffMs(1) + 50L))

        assertEquals(IptvPlayState.Playing(live), h.playback.state.value)
        assertNull(h.playback.note.value)
        val rec = h.playback.get("rec") as StreamRecovery.State
        assertEquals(StreamRecovery.Phase.PLAYING, rec.phase)
        assertEquals(StreamRecovery.Conn.HELD, rec.conn)
        assertTrue(rec.unstable)
    }

    @Test
    fun staleEndedDuringZapAndRenewIsIgnoredThenRealOpeningEndedRecovers() {
        // Zap: otherLive is held while live's /play is in flight
        val h = harness(otherLive)
        val pendingZap = CompletableDeferred<IptvPlayResult>()
        coEvery { h.service.playItem(live, any(), any(), any()) } coAnswers { pendingZap.await() }

        h.playback.play(live, "zap")
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(IptvPlayState.Opening(live), h.playback.state.value)
        assertTrue(h.playback.holds(otherLive))

        h.state = Player.STATE_ENDED
        h.playback.playerListener().onPlaybackStateChanged(Player.STATE_ENDED)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(IptvPlayState.Opening(live), h.playback.state.value)
        assertNull(h.playback.note.value)
        assertEquals(0, (h.playback.get("rec") as StreamRecovery.State).attempt)
        assertNull(IptvStreamFail.failOf(live.channelId, null))

        // Once live's /play finishes, an ENDED on live itself starts recovery
        pendingZap.complete(okAnswer("ts"))
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(h.playback.holds(live))
        h.state = Player.STATE_ENDED
        h.playback.playerListener().onPlaybackStateChanged(Player.STATE_ENDED)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("Reconnecting… (1 of 4)", h.playback.note.value)
        assertEquals(1, (h.playback.get("rec") as StreamRecovery.State).attempt)

        // Renew: 410 stops the old stream before /play returns, so a stale ENDED during renew is ignored
        val r = harness(live)
        val pendingRenew = CompletableDeferred<IptvPlayResult>()
        coEvery { r.service.playItem(live, any(), any(), any()) } coAnswers { pendingRenew.await() }
        r.playback.playerListener().onPlayerError(httpError(410))
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(r.playback.holds(live))

        r.state = Player.STATE_ENDED
        r.playback.playerListener().onPlaybackStateChanged(Player.STATE_ENDED)
        shadowOf(Looper.getMainLooper()).idle()
        assertNull(r.playback.note.value)
        assertEquals(0, (r.playback.get("rec") as StreamRecovery.State).attempt)
    }

    @Test
    fun keepScreenOnTurnsOffAfterBlockedAndFailedReachedMidRecovery() {
        // Blocked mid-recovery: HTTP 409 on the stream after Event.Opened -> renew returns Full -> busy retry -> BLOCKED
        val blocked =
            harness(
                live,
                playState = IptvPlayState.Opening(live),
                loaded = live,
                recTarget = live,
                recState = StreamRecovery.State(live = true, phase = StreamRecovery.Phase.RECONNECTING, attempt = 1, conn = StreamRecovery.Conn.HELD),
            )
        blocked.playback.updateKeepScreenOn(blocked.exo)
        assertEquals(listOf(true), blocked.screenCalls)
        coEvery { blocked.service.playItem(any(), any(), any(), any()) } returns IptvPlayResult.Full("Alex watching Harbour Sport", emptyList())

        blocked.playback.playerListener().onPlayerError(httpError(409))
        shadowOf(Looper.getMainLooper()).idle()
        // Stays on during the one busy retry
        assertEquals(listOf(true), blocked.screenCalls)

        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(StreamRecovery.BUSY_RETRY_MS + 100L))
        val blockedState = blocked.playback.state.value as IptvPlayState.Failed
        assertEquals(FailCause.BLOCKED, blockedState.cause)
        assertEquals(listOf(true, false), blocked.screenCalls)

        // Failed mid-recovery: /play returns an unusable url -> fail() clears recovery and turns keep-screen-on off
        val failed = harness(live)
        failed.playback.updateKeepScreenOn(failed.exo)
        assertEquals(listOf(true), failed.screenCalls)
        coEvery { failed.service.streamUrl(any()) } returns null

        failed.state = Player.STATE_ENDED
        failed.playback.playerListener().onPlaybackStateChanged(Player.STATE_ENDED)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf(true), failed.screenCalls)

        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(StreamRecovery.backoffMs(1) + 100L))
        assertTrue(failed.playback.state.value is IptvPlayState.Failed)
        assertEquals(listOf(true, false), failed.screenCalls)

        // Trying again from an end screen still opens the channel
        coEvery { failed.service.streamUrl(any()) } returns "http://example.invalid/again.ts"
        failed.playback.retry()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(IptvPlayState.Opening(live), failed.playback.state.value)
        assertTrue(failed.playback.holds(live))

        // Denied mid-recovery (401 refusal) also turns keep-screen-on off
        val denied = harness(live)
        denied.playback.updateKeepScreenOn(denied.exo)
        coEvery { denied.service.playItem(any(), any(), any(), any()) } returns IptvPlayResult.Failed("denied", "Denied", status = 401)
        denied.state = Player.STATE_ENDED
        denied.playback.playerListener().onPlaybackStateChanged(Player.STATE_ENDED)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(StreamRecovery.backoffMs(1) + 100L))
        assertEquals(FailCause.DENIED, (denied.playback.state.value as IptvPlayState.Failed).cause)
        assertEquals(listOf(true, false), denied.screenCalls)

        // All connections in use (non-recovering Full) and leaving during reconnect both turn keep-screen-on off
        val full = harness(live)
        full.playback.updateKeepScreenOn(full.exo)
        coEvery { full.service.playItem(any(), any(), any(), any()) } returns IptvPlayResult.Full("Alex watching Harbour Sport", emptyList())
        full.playback.playerListener().onPlayerError(httpError(409))
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(full.playback.state.value is IptvPlayState.Full)
        assertEquals(listOf(true, false), full.screenCalls)

        val left = harness(live)
        left.playback.updateKeepScreenOn(left.exo)
        left.state = Player.STATE_ENDED
        left.playback.playerListener().onPlaybackStateChanged(Player.STATE_ENDED)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf(true), left.screenCalls)
        left.playback.stop("left Live TV")
        assertEquals(IptvPlayState.Idle, left.playback.state.value)
        assertEquals(listOf(true, false), left.screenCalls)
    }

    @Test
    fun severalShortDropsNeverForgiveAttemptsAndHitLimit() {
        val h = harness(live)
        h.playback.updateKeepScreenOn(h.exo)
        assertEquals(listOf(true), h.screenCalls)

        val delays =
            listOf(
                StreamRecovery.backoffMs(1),
                StreamRecovery.backoffMs(2),
                StreamRecovery.backoffMs(3),
                StreamRecovery.backoffMs(4),
                StreamRecovery.GRACE_MS,
                StreamRecovery.backoffMs(2),
            )
        var prevStableJob: Job? = null
        delays.forEachIndexed { idx, delayMs ->
            h.state = Player.STATE_ENDED
            h.playback.playerListener().onPlaybackStateChanged(Player.STATE_ENDED)
            shadowOf(Looper.getMainLooper()).idle()
            prevStableJob?.let { assertTrue(it.isCancelled) }

            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(delayMs + 50L))
            h.state = Player.STATE_READY
            h.playback.playerListener().onPlaybackStateChanged(Player.STATE_READY)
            shadowOf(Looper.getMainLooper()).idle()

            assertEquals(IptvPlayState.Playing(live), h.playback.state.value)
            assertNull(h.playback.note.value)
            val rec = h.playback.get("rec") as StreamRecovery.State
            assertTrue(rec.unstable)
            assertEquals(if (idx < 4) idx + 1 else idx - 3, rec.attempt)
            val stableJob = h.playback.get("stableJob") as Job
            assertTrue(stableJob.isActive)
            prevStableJob = stableJob

            // Plays only 5 s (< STABLE_MS = 20 s) before the next drop; cumulative time exceeds 20 s
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(5_000L))
            assertTrue((h.playback.get("rec") as StreamRecovery.State).unstable)
        }

        h.state = Player.STATE_ENDED
        h.playback.playerListener().onPlaybackStateChanged(Player.STATE_ENDED)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(prevStableJob!!.isCancelled)

        val failed = h.playback.state.value as IptvPlayState.Failed
        assertEquals(FailCause.GAVE_UP, failed.cause)
        assertEquals(listOf(true, false), h.screenCalls)
    }
}
