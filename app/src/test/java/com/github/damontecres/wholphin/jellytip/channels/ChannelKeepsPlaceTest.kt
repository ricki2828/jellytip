package com.github.damontecres.wholphin.jellytip.channels

import android.os.Looper
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import com.github.damontecres.wholphin.jellytip.JellytipApi
import com.github.damontecres.wholphin.jellytip.iptv.IptvPlayState
import com.github.damontecres.wholphin.jellytip.iptv.IptvTarget
import com.github.damontecres.wholphin.jellytip.iptv.JellytipIptvPlayback
import com.github.damontecres.wholphin.jellytip.iptv.JellytipIptvService
import com.github.damontecres.wholphin.services.NavigationManager
import com.github.damontecres.wholphin.ui.nav.Destination
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * A film or episode My Channels shows follows the channel's clock. Its position must not replace the place the person had
 * reached; everything opened any other way saves as before. The save also keeps a Direct play's hold on the provider's one
 * connection, so a channel sends the server's keep-alive at the same moments.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChannelKeepsPlaceTest {
    private val film = "0a1b2c3d:m:949"
    private val episode = "0a1b2c3d:e:77"
    private val show = "0a1b2c3d:s:42"

    /** What the server was sent, in order. */
    private val sent = mutableListOf<Pair<String, Map<String, Any>>>()
    private var online = true

    private val api =
        mockk<JellytipApi>(relaxed = true) {
            coEvery { userCall(any(), any(), any(), any(), any()) } answers {
                val body = JSONObject(secondArg<String>())
                sent += firstArg<String>() to body.keys().asSequence().associateWith { body.get(it) }
                if (online) 200 to "{}" else null
            }
        }

    private fun playback(
        target: IptvTarget,
        atMs: Long,
        durationMs: Long = 7_800_000L,
        state: IptvPlayState = IptvPlayState.Playing(target),
    ): JellytipIptvPlayback {
        val exo =
            mockk<ExoPlayer>(relaxed = true) {
                every { currentPosition } returns atMs
                every { duration } returns durationMs
            }
        val p = JellytipIptvPlayback(JellytipIptvService(api, ApplicationProvider.getApplicationContext()), ApplicationProvider.getApplicationContext(), mockk(relaxed = true))
        p.set("loadedTarget", target)
        @Suppress("UNCHECKED_CAST")
        (p.get("player\$delegate") as androidx.compose.runtime.MutableState<ExoPlayer?>).value = exo
        @Suppress("UNCHECKED_CAST")
        (p.get("_state") as MutableStateFlow<IptvPlayState>).value = state
        sent.clear()
        return p
    }

    private fun Any.get(name: String): Any? = javaClass.getDeclaredField(name).apply { isAccessible = true }.get(this)

    private fun Any.set(
        name: String,
        value: Any?,
    ) = javaClass.getDeclaredField(name).apply { isAccessible = true }.set(this, value)

    private fun JellytipIptvPlayback.save(target: IptvTarget) {
        saveProgress(target)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun filmTarget(channel: Boolean) = IptvTarget.of(Destination.JellytipIptvPlay(title = "Night Harbour", vodId = film, resumeMs = 5_000L, channel = channel))

    private fun episodeTarget(channel: Boolean) = IptvTarget.of(Destination.JellytipIptvPlay(title = "Tidewater", seriesId = show, episodeId = episode, resumeMs = 5_000L, channel = channel))

    private fun saved(
        item: String,
        position: Double,
        duration: Double,
        series: String? = null,
    ) = "v1/iptv/progress" to (mapOf<String, Any>("item" to item, "position" to position, "duration" to duration) + (series?.let { mapOf("series" to it) } ?: emptyMap()))

    private fun held(item: String) = "v1/iptv/direct/ping" to mapOf<String, Any>("id" to item)

    /** Numbers as doubles: JSON gives 3120.0 back as an int. */
    private fun numbers(x: List<Pair<String, Map<String, Any>>>) = x.map { (path, body) -> path to body.mapValues { (_, v) -> (v as? Number)?.toDouble() ?: v } }

    private fun assertSent(vararg want: Pair<String, Map<String, Any>>) = assertEquals(numbers(want.toList()), numbers(sent))

    // ---- everything but a channel: as before ----

    @Test
    fun `a film saves its place`() {
        val t = filmTarget(false)
        playback(t, 3_120_000L).save(t)
        assertSent(saved(film, 3120.0, 7800.0))
    }

    @Test
    fun `a film at its end saves the end, which is what marks it watched`() {
        val t = filmTarget(false)
        playback(t, 7_750_000L).save(t)
        assertSent(saved(film, 7750.0, 7800.0))
    }

    @Test
    fun `an episode saves its place and names its series`() {
        val t = episodeTarget(false)
        playback(t, 900_000L, 2_800_000L).save(t)
        assertSent(saved(episode, 900.0, 2800.0, show))
    }

    @Test
    fun `a recording saves its place`() {
        val t = IptvTarget.of(Destination.JellytipIptvPlay(title = "Match", recordingId = "abc123"))
        playback(t, 60_000L, 5_400_000L).save(t)
        assertSent(saved("rec:abc123", 60.0, 5400.0))
    }

    @Test
    fun `leaving in the middle of a skip saves where the skip was going`() {
        val t = filmTarget(false)
        val p = playback(t, 60_000L)
        p.set("pendingRemuxSeekMs", 1_880_000L)
        p.set("skipDurMs", 7_800_000L)
        p.save(t)
        assertSent(saved(film, 1880.0, 7800.0))
    }

    @Test
    fun `opened any other way, it is not a channel`() {
        val d = Destination.JellytipIptvPlay(title = "Night Harbour", vodId = film, resumeMs = 600_000L)
        assertEquals(IptvTarget(channelId = film, label = "Night Harbour", vodId = film, resumeMs = 600_000L), IptvTarget.of(d))
    }

    // ---- a channel ----

    @Test
    fun `a channel's film saves nothing and keeps its connection`() {
        val t = filmTarget(true)
        playback(t, 3_120_000L).save(t)
        assertSent(held(film))
    }

    @Test
    fun `a channel's episode saves nothing, at its end either`() {
        val t = episodeTarget(true)
        playback(t, 2_790_000L, 2_800_000L).save(t)
        assertSent(held(episode))
    }

    @Test
    fun `leaving a channel in the middle of a skip saves nothing`() {
        val t = filmTarget(true)
        val p = playback(t, 60_000L)
        p.set("pendingRemuxSeekMs", 1_880_000L)
        p.set("skipDurMs", 7_800_000L)
        p.save(t)
        assertSent(held(film))
    }

    @Test
    fun `the keep-alive goes only when a save would have gone`() {
        // Opening, failed, or another title already playing (he left or changed channel): nothing is sent, so the hold runs out
        for (channel in listOf(false, true)) {
            val t = filmTarget(channel)
            playback(t, 60_000L, state = IptvPlayState.Opening(t)).save(t)
            assertSent()
            playback(episodeTarget(channel), 60_000L).save(t)
            assertSent()
        }
    }

    @Test
    fun `a dropped network neither breaks nor queues the keep-alive`() {
        val t = filmTarget(true)
        val p = playback(t, 60_000L)
        online = false
        p.save(t)
        online = true
        p.save(t)
        assertSent(held(film), held(film))
    }

    // ---- My Channels itself ----

    private fun tuned(
        item: ChanItem,
        fromStart: Boolean,
    ): Destination.JellytipIptvPlay {
        val nav = mockk<NavigationManager>(relaxed = true)
        val went = mutableListOf<Destination>()
        every { nav.navigateTo(any(), any()) } answers { went += firstArg<Destination>() }
        val vm = JellytipMyChannelsViewModel(mockk(relaxed = true), mockk(relaxed = true), nav)
        val def = ChannelDef(id = "cinema", name = "Cinema", blurb = "", type = ChanType.MOVIE)
        @Suppress("UNCHECKED_CAST")
        (vm.get("_state") as MutableStateFlow<JellytipMyChannelsViewModel.State>).value =
            JellytipMyChannelsViewModel.State(loading = false, defs = listOf(def), pools = mapOf(def.id to listOf(item)))
        vm.tune(vm.rows(System.currentTimeMillis()).single(), fromStart)
        return went.single() as Destination.JellytipIptvPlay
    }

    @Test
    fun `My Channels says it is a channel, for a film and an episode, joined or from the start`() {
        val f = ChanItem(id = film, name = "Night Harbour", runTimeTicks = 78_000_000_000L)
        val e = ChanItem(id = episode, name = "Slack Water", type = "Episode", seriesId = show, runTimeTicks = 28_000_000_000L)
        for (fromStart in listOf(false, true)) {
            assertTrue(tuned(f, fromStart).let { it.vodId == film && it.channel })
            assertTrue(tuned(e, fromStart).let { it.episodeId == episode && it.channel })
        }
    }

    // ---- the channel's own place (this TV only) ----

    @Test
    fun `a film and an episode on a channel keep the channel's place, and nothing is sent about it`() {
        for ((item, target) in listOf(ChanItem(id = film, name = "Night Harbour", runTimeTicks = 78_000_000_000L) to filmTarget(true), ChanItem(id = episode, name = "Slack Water", type = "Episode", seriesId = show, runTimeTicks = 28_000_000_000L) to episodeTarget(true))) {
            tuned(item, fromStart = true)
            org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMinutes(2))
            playback(target, 1_320_000L).save(target)
            val kept = JellytipChannelPlaces.of("", "cinema")!!
            assertEquals(item.id to 1_320_000L, kept.itemId to kept.posMs)
            assertEquals(target.label to target.seriesId, kept.item?.name to kept.item?.seriesId)
            assertSent(held(item.id))
        }
    }

    @Test
    fun `a film he opens himself never moves the channel's place`() {
        tuned(ChanItem(id = film, name = "Night Harbour", runTimeTicks = 78_000_000_000L), fromStart = true)
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMinutes(2))
        playback(filmTarget(true), 1_320_000L).save(filmTarget(true))
        playback(filmTarget(false), 3_120_000L).save(filmTarget(false))
        assertEquals(1_320_000L, JellytipChannelPlaces.of("", "cinema")?.posMs)
    }
}
