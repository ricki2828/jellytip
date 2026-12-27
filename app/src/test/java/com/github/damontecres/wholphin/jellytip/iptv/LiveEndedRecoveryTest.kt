package com.github.damontecres.wholphin.jellytip.iptv

import android.os.Looper
import androidx.compose.runtime.MutableState
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import com.github.damontecres.wholphin.jellytip.sleep.JellytipSleepTimer
import com.github.damontecres.wholphin.services.ScreensaverService
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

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

    private data class Harness(
        val playback: JellytipIptvPlayback,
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
        val exo =
            mockk<ExoPlayer>(relaxed = true) {
                every { currentPosition } returns 12_000L
            }
        val playback =
            JellytipIptvPlayback(
                mockk<JellytipIptvService>(relaxed = true),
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
        val h = Harness(playback, exo, screenCalls, Player.STATE_READY, playWhenReady)
        every { exo.playbackState } answers { h.state }
        every { exo.playWhenReady } answers { h.playWhenReady }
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

        // Recovery already running
        val recovering =
            harness(
                live,
                recState = StreamRecovery.State(live = true, phase = StreamRecovery.Phase.RECONNECTING, attempt = 1),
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
}
