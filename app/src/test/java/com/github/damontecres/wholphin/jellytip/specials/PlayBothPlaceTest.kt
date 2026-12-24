package com.github.damontecres.wholphin.jellytip.specials

import android.os.Looper
import com.github.damontecres.wholphin.jellytip.iptv.IptvFilmStart
import com.github.damontecres.wholphin.jellytip.iptv.IptvVodItem
import com.github.damontecres.wholphin.jellytip.sleep.JellytipSleepTimer
import com.github.damontecres.wholphin.services.NavigationManager
import com.github.damontecres.wholphin.ui.nav.Destination
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.jellyfin.sdk.model.api.BaseItemKind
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
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlayBothPlaceTest {
    private val realRead = IptvFilmStart.read
    private val realClock = JellytipDoubleBill.clock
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
        JellytipSleepTimer.reset()
        nav.backStack = mutableListOf(first, player)
    }

    @After
    fun tearDown() {
        IptvFilmStart.read = realRead
        JellytipDoubleBill.clock = realClock
        JellytipSleepTimer.reset()
    }

    // ---- read while the first film ends ----

    private var now = 0L

    /** The first film's page, [left] ms before its end. */
    private fun TestScope.firstFilm(left: () -> Long?) =
        launch {
            JellytipDoubleBill.clock = { now + this@firstFilm.currentTime }
            JellytipDoubleBill.keepPlaceReady({ half }, left)
        }

    private fun TestScope.pass(ms: Long) {
        advanceTimeBy(ms)
        runCurrent()
    }

    @Test
    fun `the place is read in the first film's last minute, and the second starts at once`() =
        runTest {
            var asked = 0
            var left = 200_000L
            IptvFilmStart.read = { _, _ ->
                asked++
                IptvFilmStart.Place(3_120_000L)
            }
            val page = firstFilm { left }
            pass(40_000)
            assertEquals("not before the last minute", 0, asked)
            left = 50_000L
            pass(15_000)
            assertEquals(1, asked)
            IptvFilmStart.read = { _, _ -> null }
            JellytipDoubleBill.startSecond(half, nav, "test")
            assertEquals("no wait between the films", listOf(first, second(3_120_000L)), nav.backStack.toList())
            page.cancel()
        }

    @Test
    fun `a place he moves meanwhile on another screen is the one used`() =
        runTest {
            var place = 3_120_000L
            IptvFilmStart.read = { _, _ -> IptvFilmStart.Place(place) }
            val page = firstFilm { 50_000L }
            pass(1_000)
            place = 4_000_000L
            pass(15_000)
            JellytipDoubleBill.startSecond(half, nav, "test")
            idle()
            assertEquals(listOf(first, second(4_000_000L)), nav.backStack.toList())
            page.cancel()
        }

    @Test
    fun `an old place is asked for again, never used`() =
        runTest {
            IptvFilmStart.read = { _, _ -> IptvFilmStart.Place(3_120_000L) }
            val page = firstFilm { 50_000L }
            pass(1_000)
            now += 25_000
            IptvFilmStart.read = { _, _ -> IptvFilmStart.Place(4_000_000L) }
            JellytipDoubleBill.startSecond(half, nav, "test")
            idle()
            assertEquals(listOf(first, second(4_000_000L)), nav.backStack.toList())
            page.cancel()
        }

    @Test
    fun `leaving the first film forgets the place`() =
        runTest {
            IptvFilmStart.read = { _, _ -> IptvFilmStart.Place(3_120_000L) }
            val page = firstFilm { 50_000L }
            pass(1_000)
            page.cancelAndJoin()
            IptvFilmStart.read = { _, _ -> IptvFilmStart.Place(4_000_000L) }
            JellytipDoubleBill.startSecond(half, nav, "test")
            idle()
            assertEquals(listOf(first, second(4_000_000L)), nav.backStack.toList())
        }

    // ---- the sleep timer ----

    @Test
    fun `the sleep timer runs on through a slow change of film`() {
        val answer = CompletableDeferred<IptvFilmStart.Place?>()
        IptvFilmStart.read = { _, _ -> answer.await() }
        JellytipSleepTimer.attach()
        JellytipSleepTimer.set(JellytipSleepTimer.Choice.Min(90))
        val armed = JellytipSleepTimer.state.value.mode
        JellytipDoubleBill.startSecond(half, nav, "test")
        JellytipSleepTimer.detach() // the first player's page is gone
        Thread.sleep(JellytipSleepTimer.GRACE_MS + 1_000) // the read, and a slow TV drawing the second player
        assertEquals(armed, JellytipSleepTimer.state.value.mode)
        JellytipSleepTimer.attach()
        Thread.sleep(200)
        assertEquals(armed, JellytipSleepTimer.state.value.mode)
        // Leaving the second film ends it, as always
        JellytipSleepTimer.detach()
        Thread.sleep(JellytipSleepTimer.GRACE_MS + 1_000)
        assertEquals(JellytipSleepTimer.Mode.Off, JellytipSleepTimer.state.value.mode)
    }

    @Test
    fun `a sleep timer that runs out between the films stops the second one`() {
        IptvFilmStart.read = { _, _ -> null }
        JellytipSleepTimer.attach()
        JellytipSleepTimer.set(JellytipSleepTimer.Choice.Min(30))
        val end = System.currentTimeMillis() + 30 * 60_000L + 1_000
        JellytipDoubleBill.startSecond(half, nav, "test")
        JellytipSleepTimer.detach()
        JellytipSleepTimer.attach(end)
        assertEquals(JellytipSleepTimer.Tick.Stop, JellytipSleepTimer.tick(JellytipSleepTimer.state.value.mode, end))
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
    fun `a library half starts at its saved place, which the player reads`() {
        val id = UUID.randomUUID()
        JellytipDoubleBill.startSecond(JellytipDoubleBill.LibHalf(id, "Tidewater"), nav, "test")
        assertEquals(listOf(first, Destination.Playback(id, 0L, placeOf = BaseItemKind.MOVIE)), nav.backStack.toList())
    }
}
