package com.github.damontecres.wholphin.jellytip.specials

import android.os.Looper
import com.github.damontecres.wholphin.jellytip.iptv.IptvFilmStart
import com.github.damontecres.wholphin.jellytip.iptv.IptvVodItem
import com.github.damontecres.wholphin.services.NavigationManager
import com.github.damontecres.wholphin.ui.nav.Destination
import kotlinx.coroutines.CompletableDeferred
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.UUID

/** "Play both": the second film, when it is an IPTV one, starts where he left it (the player saves over that place). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlayBothPlaceTest {
    private val realRead = IptvFilmStart.read
    private val first = Destination.JellytipIptvDetails(id = "p1:m:1", title = "Slack Water")
    private val player = Destination.JellytipIptvPlay(title = "Slack Water", vodId = "p1:m:1")
    private val nav = NavigationManager()
    private val half =
        JellytipDoubleBill.IptvHalf(
            IptvVodItem(
                id = "p1:m:949",
                kind = "movie",
                tmdbId = null,
                title = "Night Harbour",
                year = 1981,
                quality = emptyList(),
                poster = null,
                backdrop = null,
                overview = "",
                rating = null,
                providerName = null,
                progress = null,
            ),
        )

    @Before
    fun setUp() {
        nav.backStack = mutableListOf(first, player)
    }

    @After
    fun tearDown() {
        IptvFilmStart.read = realRead
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun second(ms: Long) = Destination.JellytipIptvPlay(title = "Night Harbour", vodId = "p1:m:949", resumeMs = ms)

    @Test
    fun `the IPTV half starts at its saved place, over the first film's page`() {
        val asked = mutableListOf<String>()
        IptvFilmStart.read = { id, _ ->
            asked += id
            IptvFilmStart.Place(3_120_000L)
        }
        JellytipDoubleBill.startSecond(half, nav, "test")
        idle()
        assertEquals(listOf("p1:m:949"), asked)
        assertEquals(listOf(first, second(3_120_000L)), nav.backStack.toList())
    }

    @Test
    fun `a film never played starts at the beginning`() {
        IptvFilmStart.read = { _, _ -> IptvFilmStart.Place(0L) }
        JellytipDoubleBill.startSecond(half, nav, "test")
        idle()
        assertEquals(listOf(first, second(0L)), nav.backStack.toList())
    }

    @Test
    fun `a place that can't be read opens the film's page and plays nothing`() {
        IptvFilmStart.read = { _, _ -> null }
        JellytipDoubleBill.startSecond(half, nav, "test")
        idle()
        val top = nav.backStack.last() as Destination.JellytipIptvDetails
        assertEquals("p1:m:949", top.id)
        assertEquals(2, nav.backStack.size)
    }

    @Test
    fun `nothing starts when he goes somewhere else while the place is read`() {
        val answer = CompletableDeferred<IptvFilmStart.Place?>()
        IptvFilmStart.read = { _, _ -> answer.await() }
        JellytipDoubleBill.startSecond(half, nav, "test")
        idle()
        assertEquals("the first film's player is left at once", listOf(first), nav.backStack.toList())
        nav.backStack.add(Destination.Search())
        val there = nav.backStack.toList()
        answer.complete(IptvFilmStart.Place(3_120_000L))
        idle()
        assertEquals(there, nav.backStack.toList())
    }

    @Test
    fun `a library half starts as before`() {
        val id = UUID.randomUUID()
        JellytipDoubleBill.startSecond(JellytipDoubleBill.LibHalf(id, "Tidewater"), nav, "test")
        assertEquals(listOf(first, Destination.Playback(id, 0L)), nav.backStack.toList())
    }
}
