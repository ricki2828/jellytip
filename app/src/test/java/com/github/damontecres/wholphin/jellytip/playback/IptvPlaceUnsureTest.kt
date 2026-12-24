package com.github.damontecres.wholphin.jellytip.playback

import android.os.Looper
import androidx.compose.runtime.MutableState
import com.github.damontecres.wholphin.jellytip.iptv.IptvFilmStart
import com.github.damontecres.wholphin.jellytip.iptv.IptvPlayState
import com.github.damontecres.wholphin.jellytip.iptv.IptvTarget
import com.github.damontecres.wholphin.jellytip.iptv.JellytipIptvPlayback
import com.github.damontecres.wholphin.jellytip.iptv.JellytipIptvService
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** An IPTV episode that started without its saved place being known is not saved over that place. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class IptvPlaceUnsureTest {
    private val realRead = IptvFilmStart.read
    private val saved = mutableListOf<Double>()
    private val service =
        mockk<JellytipIptvService>(relaxed = true) {
            coEvery { saveProgress(any(), any(), any(), any()) } answers { saved += secondArg<Double>() }
        }
    private val playback = JellytipIptvPlayback(service, mockk(relaxed = true), mockk(relaxed = true))

    @After
    fun tearDown() {
        IptvFilmStart.read = realRead
    }

    private fun field(name: String) = JellytipIptvPlayback::class.java.getDeclaredField(name).apply { isAccessible = true }

    private fun saveAt(
        target: IptvTarget,
        ms: Long,
    ) {
        @Suppress("UNCHECKED_CAST")
        (field("player\$delegate").get(playback) as MutableState<Any?>).value = mockk<androidx.media3.exoplayer.ExoPlayer>(relaxed = true)
        @Suppress("UNCHECKED_CAST")
        (field("_state").get(playback) as MutableStateFlow<IptvPlayState>).value = IptvPlayState.Opening(target)
        field("pendingRemuxSeekMs").set(playback, ms)
        field("skipDurMs").set(playback, 3_000_000L)
        playback.saveProgress(target)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun target(unsure: Boolean) = IptvTarget("p1:e:3", "Slack Tide", seriesId = "p1:s:9", episodeId = "p1:e:3", placeUnsure = unsure)

    @Test
    fun `nothing is saved until the place is known and passed`() {
        val t = target(unsure = true)
        IptvFilmStart.read = { _, _ -> null }
        saveAt(t, 600_000L)
        IptvFilmStart.read = { id, ep -> IptvFilmStart.Place(1_500_000L).takeIf { id == "p1:s:9" && ep == "p1:e:3" } }
        saveAt(t, 660_000L)
        assertEquals(emptyList<Double>(), saved)
        saveAt(t, 1_560_000L)
        assertEquals(listOf(1_560.0), saved)
    }

    @Test
    fun `an episode whose place was read is saved as before`() {
        IptvFilmStart.read = { _, _ -> null }
        saveAt(target(unsure = false), 600_000L)
        assertEquals(listOf(600.0), saved)
    }
}
