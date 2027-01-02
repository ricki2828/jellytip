package com.github.damontecres.wholphin.jellytip.playback

import android.media.AudioFocusRequest
import android.media.AudioManager
import androidx.media3.common.Player
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A film with sound stops the music of another app; a muted preview does not. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [30])
class JellytipSoundFocusTest {
    private val manager = mockk<AudioManager>(relaxed = true)
    private val focus = JellytipSoundFocus(manager)
    private val listeners = mutableMapOf<Player, Player.Listener>()
    private val player = player()

    private fun player(): Player {
        val heard = slot<Player.Listener>()
        return mockk<Player> { every { addListener(capture(heard)) } answers { listeners[this@mockk] = heard.captured } }
    }

    @Before
    fun setup() = focus.follow(player)

    private fun tell(
        state: Int = Player.STATE_READY,
        play: Boolean = true,
        volume: Float = 1f,
        player: Player = this.player,
    ) {
        every { player.playbackState } returns state
        every { player.playWhenReady } returns play
        every { player.volume } returns volume
        listeners.getValue(player).onEvents(player, mockk())
    }

    private fun asked(times: Int) = verify(exactly = times) { manager.requestAudioFocus(any<AudioFocusRequest>()) }

    @Test
    fun `asks once when sound begins, and again after a pause`() {
        tell(Player.STATE_BUFFERING)
        asked(0)
        tell()
        tell(Player.STATE_BUFFERING)
        tell()
        asked(1)
        tell(play = false)
        tell()
        asked(2)
    }

    @Test
    fun `a muted preview takes nothing until it is heard`() {
        tell(volume = 0f)
        asked(0)
        tell()
        asked(1)
    }

    @Test
    fun `gives it back when the player stops`() {
        tell()
        tell(play = false)
        givenBack(0)
        tell(Player.STATE_IDLE)
        tell(Player.STATE_IDLE)
        givenBack(1)
        tell()
        tell(Player.STATE_ENDED)
        givenBack(2)
    }

    @Test
    fun `gives it back when a player is released, but not while another one is heard`() {
        val next = player()
        focus.follow(next)
        tell()
        tell(player = next)
        focus.done(player)
        givenBack(0)
        focus.done(next)
        givenBack(1)
    }

    private fun givenBack(times: Int) = verify(exactly = times) { manager.abandonAudioFocusRequest(any()) }
}
