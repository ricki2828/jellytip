package com.github.damontecres.wholphin.jellytip.nav

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.tv.material3.DrawerValue
import com.github.damontecres.wholphin.R
import com.github.damontecres.wholphin.jellytip.nav.JellytipRooms.Tab
import com.github.damontecres.wholphin.jellytip.rows.HubCollection
import com.github.damontecres.wholphin.jellytip.rows.HubSection
import com.github.damontecres.wholphin.jellytip.rows.HubTabs
import com.github.damontecres.wholphin.jellytip.rows.JellytipCollectionsHubContent
import com.github.damontecres.wholphin.ui.components.TabDetails
import com.github.damontecres.wholphin.ui.nav.Destination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The tabs of the Movies and Shows pages with real key presses, inside the real drawer. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-xhdpi")
class RoomTabsTest {
    @get:Rule
    val compose = createComposeRule()

    private val own = listOf(R.string.recommended, R.string.library, R.string.jellytip_box_sets, R.string.genres).map { TabDetails(it) }
    private var saved by mutableIntStateOf(0)
    private var extras by mutableStateOf(Tab.entries.toList())
    private val picked = mutableListOf<Int>()
    private var built = 0
    private val stage = MenuStage(MenuStage.full, listOf(Destination.Home(), MenuStage.movies.destination))

    private fun hub(name: String) = HubCollection(id = name, title = name, poster = "x://$name", backdrop = null, total = 9, libCount = 9, iptvCount = 0, ranked = false, mediaType = "mixed")

    private val sections = listOf(HubSection("awards", "Awards", List(9) { hub("Prize $it") }), HubSection("decades", "Decades", List(3) { hub("Decade $it") }))

    @Composable
    private fun Cards(name: String) {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(start = 24.dp).focusRestorer()) {
            items(3) { r ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.focusRestorer().focusGroup()) {
                    repeat(4) { c -> Box(Modifier.size(150.dp, 90.dp).testTag("$name$r$c").focusable()) }
                }
            }
        }
    }

    @Composable
    private fun Page() {
        RoomTabs(
            own = own,
            saved = saved,
            extras = extras,
            isShowClock = true,
            showTabs = true,
            onOwn = {
                picked += it
                saved = it
            },
            onExtra = {},
            extraContent = { tab ->
                if (tab == Tab.COLLECTIONS) {
                    JellytipCollectionsHubContent(sections = sections, failed = false, onJourneys = {}, onOpen = {}, underTabs = true)
                } else {
                    Cards(tab.name)
                }
            },
        ) { i, _ ->
            remember { built++ }
            Cards("own$i-")
        }
    }

    private fun start() {
        compose.setContent { stage.Content { Page() } }
        compose.waitForIdle()
    }

    private fun focusTab(name: String) {
        // Twice: coming from the page the strip first sends the focus to the open tab
        repeat(2) {
            compose.onNode(hasText(name) and hasClickAction() and hasAnyAncestor(hasTestTag("drawer-list")).not()).requestFocus()
            compose.waitForIdle()
        }
    }

    private fun openTab(name: String) {
        focusTab(name)
        compose.key(Key.DirectionCenter, 500)
    }

    /** From the first tab to the last, with Right. */
    private fun strip(): List<String> {
        focusTab("Recommended")
        val seen = mutableListOf(compose.onWhat())
        repeat(12) {
            val now = compose.key(Key.DirectionRight, 300)
            if (now == seen.last()) return seen
            seen += now
        }
        error("no end: $seen")
    }

    @Test
    fun moviesTabsInOrder() {
        start()
        assertEquals(listOf("Recommended", "Library", "Collections", "Favorites", "Journeys", "Box sets", "Genres"), strip())
    }

    @Test
    fun nothingEmptyForALimitedProfile() {
        extras = listOf(Tab.FAVORITES)
        start()
        assertEquals(listOf("Recommended", "Library", "Favorites", "Box sets", "Genres"), strip())
    }

    /** The tab remembered for a library is a number: it still means the same tab. */
    @Test
    fun rememberedNumbersMeanTheSameTabs() {
        start()
        openTab("Box sets")
        openTab("Genres")
        openTab("Library")
        assertEquals(listOf(2, 3, 1), picked)
        compose.onNodeWithTag("own1-00").assertExists()
        openTab("Journeys")
        compose.onNodeWithTag("JOURNEYS00").assertExists()
        assertEquals("the new tabs are not remembered", listOf(2, 3, 1), picked)
    }

    @Test
    fun backToThePageKeepsTheOpenTab() {
        val again = StateRestorationTester(compose)
        again.setContent { stage.Content { Page() } }
        compose.waitForIdle()
        openTab("Favorites")
        extras = emptyList()
        again.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        compose.onNodeWithTag("FAVORITES00").assertExists()
        compose.onNode(hasText("Favorites") and hasClickAction()).assertExists()
    }

    @Test
    fun aLateTabDoesNotMoveTheFocusOrRebuildThePage() {
        extras = listOf(Tab.FAVORITES)
        start()
        focusTab("Favorites")
        val before = built
        compose.runOnUiThread { extras = Tab.entries.toList() }
        compose.waitForIdle()
        assertEquals("Favorites", compose.onWhat())
        assertEquals("the open page was not built again", before, built)
        assertEquals("Collections", compose.key(Key.DirectionLeft, 300))
        assertEquals("Favorites", compose.key(Key.DirectionRight, 300))
        assertEquals("Journeys", compose.key(Key.DirectionRight, 300))
        // An answer that takes a tab away waits for the next visit
        compose.runOnUiThread { extras = listOf(Tab.FAVORITES) }
        compose.waitForIdle()
        assertEquals("Journeys", compose.onWhat())
    }

    @Test
    fun upFromTheFirstRowReachesTheTabs() {
        start()
        compose.onNodeWithTag("own0-02").requestFocus()
        assertEquals("Recommended", compose.key(Key.DirectionUp, 300))
        openTab("Collections")
        compose.onNodeWithTag("hub-tile1").requestFocus()
        compose.waitForIdle()
        val up = List(5) { compose.key(Key.DirectionUp, 300) }
        assertTrue("$up", up.any { it == "Collections" })
        assertEquals("stays there", "Collections", up.last())
    }

    @Test
    fun aHeldKeyStopsAtTheLastTab() {
        start()
        focusTab("Recommended")
        val seen = compose.held(Key.DirectionRight, 3_000)
        assertEquals("$seen", "Genres", seen.last())
        assertEquals(DrawerValue.Closed, stage.drawer.currentValue)
    }

    /** Left to the menu, Down a few, Right: the same card, not the tabs. On a plain page and on Collections. */
    @Test
    fun rightFromTheMenuReturnsToTheCard() {
        start()

        fun thereAndBack(card: String) {
            compose.onNode(hasTestTag(card) or (hasText(card) and hasClickAction())).requestFocus()
            compose.waitForIdle()
            compose.key(Key.DirectionLeft, 600)
            assertEquals("one Left opens the menu from $card; on ${compose.onWhat()}", DrawerValue.Open, stage.drawer.currentValue)
            // (A card near the top opens the menu on the row beside it, as before)
            assertTrue(compose.onWhat(), compose.onWhat() in listOf("Movies", "Now playing", "Robin"))
            compose.key(Key.DirectionDown)
            compose.key(Key.DirectionRight, 1_000)
            assertEquals(DrawerValue.Closed, stage.drawer.currentValue)
            assertEquals(org.robolectric.shadows.ShadowLog.getLogs().map { it.msg }.filter { "page" in it }.joinToString(" / "), card, compose.onWhat())
        }
        thereAndBack("own0-10")
        openTab("Collections")
        // (The other tabs and the pages' own content: TvMenuShotsTest)
        thereAndBack("hub-tile0")
        thereAndBack("Start a journey  ›")
        // The strip has scrolled along: its first tab is further left than the card
        openTab("Genres")
        thereAndBack("own3-00")
    }

    @Test
    fun collectionsStartsOnShowsUnderShowsAndRemembersApart() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        assertEquals(HubTabs.MOVIE, HubTabs.load(context))
        assertEquals(HubTabs.TV, HubTabs.load(context, onShows = true))
        HubTabs.save(context, HubTabs.ALL, onShows = true)
        assertEquals(HubTabs.MOVIE, HubTabs.load(context))
        assertEquals(HubTabs.ALL, HubTabs.load(context, onShows = true))
    }
}
