package com.github.damontecres.wholphin.jellytip.iptv

import android.os.Looper
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performSemanticsAction
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.jellytip.JellytipApi
import com.github.damontecres.wholphin.jellytip.askchat.ChatTitle
import com.github.damontecres.wholphin.jellytip.askchat.toVodItem
import com.github.damontecres.wholphin.jellytip.cards.JellytipTitleSources
import com.github.damontecres.wholphin.jellytip.journeys.JellytipJourneysV1Service
import com.github.damontecres.wholphin.jellytip.journeys.JvJourney
import com.github.damontecres.wholphin.jellytip.journeys.JvSource
import com.github.damontecres.wholphin.jellytip.journeys.JvStep
import com.github.damontecres.wholphin.jellytip.journeys.JvSummary
import com.github.damontecres.wholphin.jellytip.journeys.jvPlay
import com.github.damontecres.wholphin.services.NavigationManager
import com.github.damontecres.wholphin.ui.components.ContextMenu
import com.github.damontecres.wholphin.ui.components.ContextMenuActions
import com.github.damontecres.wholphin.ui.components.ContextMenuDialog
import com.github.damontecres.wholphin.ui.nav.Destination
import com.github.damontecres.wholphin.ui.theme.colors.PurpleThemeColors
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration
import java.util.UUID

/**
 * Play on an IPTV film where the screen does not know the saved place. Starting at 0:00 there also saved over it: each route
 * must start at the saved place, and must not start at all when it can't be read. (The details page: DetailsShotsTest.)
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-xhdpi")
class IptvFilmStartTest {
    @get:Rule
    val compose = createComposeRule()

    private val went = mutableListOf<Destination>()
    private val asked = mutableListOf<String>()
    private val realRead = IptvFilmStart.read
    private val best = "p1:m:949"
    private val other = "p2:m:77"

    @Before
    fun setUp() = saved(IptvFilmStart.Place(3_120_000L))

    @After
    fun tearDown() {
        IptvFilmStart.read = realRead
        JellytipTitleSources.clear()
        IptvStreamFail.forgetLocal(best)
    }

    private fun saved(place: IptvFilmStart.Place?) {
        IptvFilmStart.read = { id, ep ->
            asked += listOfNotNull(id, ep).joinToString(" ")
            place
        }
    }

    private fun play(
        id: String,
        ms: Long,
    ) = listOf(Destination.JellytipIptvPlay(title = "Night Harbour", vodId = id, resumeMs = ms))

    private fun page(id: String) = listOf(Destination.JellytipIptvDetails(id = id, title = "Night Harbour", pick = true))

    private fun show(content: @Composable () -> Unit) {
        compose.setContent {
            CompositionLocalProvider(LocalInspectionMode provides true) {
                MaterialTheme(colorScheme = PurpleThemeColors.darkScheme) { Surface(Modifier.fillMaxSize()) { content() } }
            }
        }
        // A long-press menu's lines are disabled for the first second
        compose.mainClock.advanceTimeBy(1_500)
        compose.waitForIdle()
    }

    private fun ok(label: String) {
        val line = hasClickAction() and (hasText(label) or hasAnyDescendant(hasText(label)))
        compose.onAllNodes(line).onFirst().performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    // ---- hold OK on a chat answer card, then Play ----

    private fun chatCard() =
        ChatTitle
            .Iptv(
                kind = "film",
                iptvId = best,
                title = "Night Harbour",
                year = 1981,
                tmdbId = 949,
                rating = null,
                poster = null,
                backdrop = null,
                quality = emptyList(),
                tech = emptyList(),
                catalog = false,
                certification = null,
                runtime = null,
                audio = null,
            )
            .toVodItem()

    private fun tileMenu(item: IptvVodItem) = show { IptvTileMenu(item = item, onDismiss = {}, onOpen = {}, onNavigate = { d, _ -> went += d }) }

    @Test
    fun `a chat card plays from the saved place`() {
        tileMenu(chatCard())
        ok("Play")
        assertEquals(play(best, 3_120_000L), went)
    }

    @Test
    fun `a chat card whose saved place can't be read opens the film's page`() {
        saved(null)
        tileMenu(chatCard())
        ok("Play")
        assertEquals(page(best), went)
    }

    @Test
    fun `a chat card never played before starts at the beginning`() {
        saved(IptvFilmStart.Place(0L))
        tileMenu(chatCard())
        ok("Play")
        assertEquals(play(best, 0L), went)
    }

    @Test
    fun `a tile's place is as old as its row - Resume asks, and Play from start still starts at 0`() {
        val item = chatCard().copy(progress = IptvProgress(600.0, 7800.0, false))
        tileMenu(item)
        ok("Resume")
        assertEquals(listOf(best), asked)
        ok("Play from start")
        assertEquals(play(best, 3_120_000L) + play(best, 0L), went)
        assertEquals("Play from start asks nothing", listOf(best), asked)
    }

    @Test
    fun `a tile that is further than the place now does not win`() {
        saved(IptvFilmStart.Place(60_000L))
        tileMenu(chatCard().copy(progress = IptvProgress(600.0, 7800.0, false)))
        ok("Resume")
        assertEquals(play(best, 60_000L), went)
    }

    @Test
    fun `a tile whose copy failed plays the other copy from its own place`() {
        IptvStreamFail.rememberLocal(best, "open_failed", System.currentTimeMillis() / 1000)
        tileMenu(chatCard().copy(progress = IptvProgress(600.0, 7800.0, false), sources = listOf(IptvSource("iptv", other))))
        ok("Resume")
        assertEquals(listOf(other), asked)
        assertEquals(play(other, 3_120_000L), went)
    }

    // ---- hold OK on a series tile, then Play: the next episode ----

    private val show = "p1:s:42"
    private val episode = "p1:e:7"

    private fun seriesTile() =
        chatCard().copy(id = show, kind = "series", nextUp = IptvNextUp(1, 3, episode), progress = null)

    @Test
    fun `a series tile plays its next episode from that episode's place`() {
        tileMenu(seriesTile())
        ok("Play")
        assertEquals(listOf("$show $episode"), asked)
        assertEquals(listOf(Destination.JellytipIptvPlay(title = "Night Harbour", seriesId = show, episodeId = episode, resumeMs = 3_120_000L)), went)
    }

    @Test
    fun `a series tile whose episode's place can't be read opens the show's page`() {
        saved(null)
        tileMenu(seriesTile())
        ok("Play")
        assertEquals(page(show), went)
    }

    // ---- a film step in a journey ----

    private val toasts = mutableListOf<String>()
    private val library = "%032x".format(949)

    private fun playStep(
        source: JvSource = JvSource.IPTV,
        libraryPlace: Long? = 0L,
    ): List<String> {
        val step =
            JvStep(
                n = 1, tmdbId = 949, title = "Night Harbour", year = 1981, runtimeMin = null, rating = null, why = null, source = source,
                itemId = library, iptv = chatCard(), seen = false, rewatch = false, skipped = false, poster = null, backdrop = null,
            )
        val summary =
            JvSummary(
                id = "cur:harbour", kind = "curated", title = "Harbours", curated = true, status = "active", done = 0, total = 1, playable = 1,
                poster = null, backdrop = null, nowIndex = 0, nowTitle = null, touchedAt = null,
            )
        val nav = mockk<NavigationManager>(relaxed = true)
        every { nav.navigateToChecked(any(), any()) } answers {
            went += firstArg<Destination>()
            true
        }
        val said = mutableListOf<String>()
        val service = mockk<JellytipJourneysV1Service>(relaxed = true)
        every { service.signals(any(), any()) } answers { said += firstArg<String>() }
        every { service.toast(any()) } answers { toasts += firstArg<String>() }
        val api = mockk<JellytipApi>(relaxed = true)
        coEvery { api.libraryResumeMsOrNull(any()) } returns libraryPlace
        jvPlay(CoroutineScope(Dispatchers.Unconfined), service, api, nav, JvJourney(summary, null, null, listOf(step)), 0)
        return said
    }

    @Test
    fun `a journey's film plays from the saved place`() {
        assertEquals("the journey hears of the play", listOf("cur:harbour"), playStep())
        assertEquals(play(best, 3_120_000L), went)
        assertEquals(emptyList<String>(), toasts)
    }

    @Test
    fun `a journey's film whose place can't be read opens its page and says why, and the journey hears of no play`() {
        saved(null)
        assertEquals(emptyList<String>(), playStep())
        assertEquals(page(best), went)
        assertEquals(listOf("Couldn't check where you stopped. Try again."), toasts)
    }

    @Test
    fun `the same for a journey's library film`() {
        assertEquals(emptyList<String>(), playStep(JvSource.LIBRARY, libraryPlace = null))
        assertEquals(listOf<Destination>(Destination.MediaItem(UUID(0, 949), BaseItemKind.MOVIE)), went)
        assertEquals(listOf("Couldn't check where you stopped. Try again."), toasts)
    }

    // ---- a library film's menu, Play from IPTV ----

    private fun libraryMenu() {
        val id = UUID.nameUUIDFromBytes("night-harbour".toByteArray())
        JellytipTitleSources.put(id.toString(), listOf(IptvSource("iptv", best, listOf("4k"))))
        val menu =
            ContextMenu.ForBaseItem(
                fromLongClick = true,
                item = BaseItem(BaseItemDto(id = id, type = BaseItemKind.MOVIE, name = "Night Harbour"), false),
                chosenStreams = null,
                showGoTo = true,
                showStreamChoices = false,
                canDelete = false,
                canRemoveContinueWatching = false,
                canRemoveNextUp = false,
                actions =
                    ContextMenuActions(
                        navigateTo = { went += it },
                        onShowOverview = {},
                        onClickWatch = { _, _ -> },
                        onClickFavorite = { _, _ -> },
                        onClickAddPlaylist = {},
                        onSendMediaInfo = {},
                        onDeleteItem = {},
                        onChooseVersion = { _, _ -> },
                        onChooseTracks = {},
                        onClearChosenStreams = {},
                    ),
            )
        show { ContextMenuDialog(onDismissRequest = {}, getMediaSource = null, contextMenu = menu, preferredSubtitleLanguage = null) }
    }

    @Test
    fun `a library film's IPTV copy plays from the saved place`() {
        libraryMenu()
        ok("Play from IPTV \u00B7 4K")
        assertEquals(play(best, 3_120_000L), went)
    }

    @Test
    fun `a library film's IPTV copy whose place can't be read opens its page`() {
        saved(null)
        libraryMenu()
        ok("Play from IPTV \u00B7 4K")
        assertEquals(page(best), went)
    }

    // ---- reading the place ----

    @Test
    fun `no answer in time opens the film's page, and only then`() {
        IptvFilmStart.read = { _, _ -> awaitCancellation() }
        IptvFilmStart.play("Night Harbour", best, go = { went += it })
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(IptvFilmStart.WAIT_MS - 100))
        assertEquals(emptyList<Destination>(), went)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))
        assertEquals(page(best), went)
    }

    @Test
    fun `a film does not start over another page he went to while it was asked for`() {
        val nav = NavigationManager()
        nav.backStack = mutableListOf(Destination.Search())
        val answer = CompletableDeferred<IptvFilmStart.Place?>()
        IptvFilmStart.read = { _, _ -> answer.await() }
        IptvFilmStart.play("Night Harbour", best, go = { went += it })
        nav.backStack.add(Destination.JellytipIptvDetails(id = other, title = "Another film"))
        answer.complete(IptvFilmStart.Place(3_120_000L))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(emptyList<Destination>(), went)
        // Still on the page: it starts
        IptvFilmStart.play("Night Harbour", best, go = { went += it })
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(play(best, 3_120_000L), went)
    }

    @Test
    fun `a second press while waiting starts one film, the last one`() {
        val answers = mapOf(best to CompletableDeferred<IptvFilmStart.Place?>(), other to CompletableDeferred<IptvFilmStart.Place?>())
        IptvFilmStart.read = { id, _ -> answers.getValue(id).await() }
        IptvFilmStart.play("Night Harbour", best, go = { went += it })
        IptvFilmStart.play("Night Harbour", other, go = { went += it })
        answers.values.forEach { it.complete(IptvFilmStart.Place(600_000L)) }
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(play(other, 600_000L), went)
    }

    @Test
    fun `OK again on the same title while waiting does not start the wait over`() {
        var asks = 0
        IptvFilmStart.read = { _, _ ->
            asks++
            awaitCancellation()
        }
        IptvFilmStart.play("Night Harbour", best, go = { went += it })
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(IptvFilmStart.WAIT_MS - 500))
        IptvFilmStart.play("Night Harbour", best, go = { went += it })
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(600))
        assertEquals("3 s after the first OK", page(best), went)
        assertEquals(1, asks)
    }

    @Test
    fun `a film does not start on its own page left and opened again, and OK there asks anew`() {
        fun filmPage() = Destination.JellytipIptvDetails(id = best, title = "Night Harbour")
        val nav = NavigationManager()
        nav.backStack = mutableListOf(Destination.Search(), filmPage())
        val answers = List(2) { CompletableDeferred<IptvFilmStart.Place?>() }
        var asks = 0
        IptvFilmStart.read = { _, _ -> answers[asks++].await() }
        IptvFilmStart.play("Night Harbour", best, go = { went += it })
        nav.backStack.removeAt(1)
        nav.backStack.add(filmPage())
        answers[0].complete(IptvFilmStart.Place(3_120_000L))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(emptyList<Destination>(), went)
        IptvFilmStart.play("Night Harbour", best, go = { went += it })
        answers[1].complete(IptvFilmStart.Place(3_120_000L))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(play(best, 3_120_000L), went)
    }

    @Test
    fun `the place is asked for on the title's own route`() =
        runBlocking {
            val paths = mutableListOf<String>()
            val body = """{"id":"$show","progress":null,"seasons":[{"season":1,"episodes":[{"id":"p1:e:6","progress":null},{"id":"$episode","progress":{"position":900,"duration":2800,"played":false}}]}]}"""
            val get: suspend (String) -> Pair<Int, String>? = { path ->
                paths += path
                200 to body
            }
            assertEquals(IptvFilmStart.Place(900_000L), IptvFilmStart.ask(show, episode, get))
            assertEquals(IptvFilmStart.Place(0L), IptvFilmStart.ask(show, null, get))
            assertNull("an episode the answer does not have", IptvFilmStart.ask(show, "p1:e:8", get))
            assertNull("the server can't be reached", IptvFilmStart.ask(show, null) { null })
            assertEquals(List(3) { "v1/iptv/vod/p1%3As%3A42" }, paths)
        }

    @Test
    fun `only a real answer counts as read`() {
        assertEquals(IptvFilmStart.Place(3_120_000L), IptvFilmStart.parse(200, """{"id":"$best","progress":{"position":3120,"duration":7800,"played":false}}"""))
        assertEquals("never played", IptvFilmStart.Place(0L), IptvFilmStart.parse(200, """{"id":"$best","progress":null}"""))
        assertEquals("seconds in: a page starts it over, a row that shows it does not", IptvFilmStart.Place(0L, exactMs = 12_000L), IptvFilmStart.parse(200, """{"id":"$best","progress":{"position":12,"duration":7800,"played":false}}"""))
        assertEquals("watched to the end", IptvFilmStart.Place(0L), IptvFilmStart.parse(200, """{"id":"$best","progress":{"position":7700,"duration":7800,"played":true}}"""))
        assertNull("no progress in the answer", IptvFilmStart.parse(200, """{"id":"$best"}"""))
        assertNull("a place without a position", IptvFilmStart.parse(200, """{"id":"$best","progress":{"duration":7800}}"""))
        assertNull("not JSON", IptvFilmStart.parse(200, "<html>"))
        listOf(0, 401, 404, 500, 503).forEach { assertNull("HTTP $it", IptvFilmStart.parse(it, """{"progress":null}""")) }
    }
}
