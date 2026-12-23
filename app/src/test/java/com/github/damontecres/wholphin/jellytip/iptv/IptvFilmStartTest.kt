package com.github.damontecres.wholphin.jellytip.iptv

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
import com.github.damontecres.wholphin.jellytip.askchat.ChatTitle
import com.github.damontecres.wholphin.jellytip.askchat.toVodItem
import com.github.damontecres.wholphin.jellytip.cards.JellytipTitleSources
import com.github.damontecres.wholphin.ui.components.ContextMenu
import com.github.damontecres.wholphin.ui.components.ContextMenuActions
import com.github.damontecres.wholphin.ui.components.ContextMenuDialog
import com.github.damontecres.wholphin.ui.nav.Destination
import com.github.damontecres.wholphin.ui.theme.colors.PurpleThemeColors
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
import org.robolectric.annotation.Config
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
        IptvFilmStart.read = { id ->
            asked += id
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
    fun `a tile that knows its place plays at once, and Play from start still starts at 0`() {
        val item = chatCard().copy(progress = IptvProgress(600.0, 7800.0, false))
        tileMenu(item)
        ok("Resume")
        ok("Play from start")
        assertEquals(play(best, 600_000L) + play(best, 0L), went)
        assertEquals("nothing to ask", emptyList<String>(), asked)
    }

    @Test
    fun `a tile whose copy failed plays the other copy from its own place`() {
        IptvStreamFail.rememberLocal(best, "open_failed", System.currentTimeMillis() / 1000)
        tileMenu(chatCard().copy(progress = IptvProgress(600.0, 7800.0, false), sources = listOf(IptvSource("iptv", other))))
        ok("Resume")
        assertEquals(listOf(other), asked)
        assertEquals(play(other, 3_120_000L), went)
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
    fun `only a real answer counts as read`() {
        assertEquals(IptvFilmStart.Place(3_120_000L), IptvFilmStart.parse(200, """{"id":"$best","progress":{"position":3120,"duration":7800,"played":false}}"""))
        assertEquals("never played", IptvFilmStart.Place(0L), IptvFilmStart.parse(200, """{"id":"$best","progress":null}"""))
        assertEquals("watched to the end", IptvFilmStart.Place(0L), IptvFilmStart.parse(200, """{"id":"$best","progress":{"position":7700,"duration":7800,"played":true}}"""))
        assertNull("no progress in the answer", IptvFilmStart.parse(200, """{"id":"$best"}"""))
        assertNull("a place without a position", IptvFilmStart.parse(200, """{"id":"$best","progress":{"duration":7800}}"""))
        assertNull("not JSON", IptvFilmStart.parse(200, "<html>"))
        listOf(0, 401, 404, 500, 503).forEach { assertNull("HTTP $it", IptvFilmStart.parse(it, """{"progress":null}""")) }
    }
}
