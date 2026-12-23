package com.github.damontecres.wholphin.jellytip.nav

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import androidx.tv.material3.DrawerValue
import com.github.damontecres.wholphin.jellytip.search.JellytipSearchButton
import com.github.damontecres.wholphin.jellytip.tonighttl.JellytipDayPart
import com.github.damontecres.wholphin.services.NavDrawerItemState
import com.github.damontecres.wholphin.services.NavigationManager
import com.github.damontecres.wholphin.ui.nav.Destination
import com.github.damontecres.wholphin.ui.nav.NavDrawerItem
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The side menu with real key presses: the whole walk, held keys, OK, hold OK on Search, and rows that come late. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-xhdpi")
class MenuTest {
    @get:Rule
    val compose = createComposeRule()

    private fun at(hour: Int) {
        JellytipDayPart.clock = { java.time.LocalDate.of(2026, 12, 23).atTime(hour, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli() }
    }

    @Before
    fun evening() = at(20)

    @After
    fun realClock() {
        JellytipDayPart.clock = { System.currentTimeMillis() }
    }

    /** Opens the menu as he does: Left on the page's first card. */
    private fun open(stage: MenuStage) {
        compose.setContent {
            stage.Content {
                // Cards beside every row of the menu, so a key that leaks out of it lands on one
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    repeat(5) { r -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { repeat(3) { c -> Box(Modifier.size(160.dp, 98.dp).testTag("card$r$c").focusable()) } } }
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("card20").requestFocus()
        compose.waitForIdle()
        compose.key(Key.DirectionLeft, 600)
        assertEquals(DrawerValue.Open, stage.drawer.currentValue)
    }

    private fun toTheTop() {
        var last = ""
        repeat(40) {
            val now = compose.key(Key.DirectionUp)
            if (now == last) return
            last = now
        }
        error("Up never reached the top: $last")
    }

    /** Every row from here to the end in direction [key]. */
    private fun walk(key: Key): List<String> {
        val stops = mutableListOf(compose.onWhat())
        repeat(40) {
            val now = compose.key(key)
            if (now == stops.last()) return stops
            stops += now
        }
        error("no end: $stops")
    }

    private val everyRow =
        listOf(
            "Robin", "Now playing", "Tonight", "Movies", "Shows", "Live", "Search", "Inbox", "Home Movies", "Movie night", "Discover", "Films 4K", "Music",
            "More", "Concerts", "Playlists", "Settings",
        )

    @Test
    fun theWholeMenuDownAndUpWithEveryEntry() {
        val stage = MenuStage(MenuStage.full)
        stage.moreExpanded = true
        open(stage)
        assertEquals("opens on the page he is on", "Tonight", compose.onWhat())
        toTheTop()
        assertEquals(everyRow, walk(Key.DirectionDown))
        assertEquals(everyRow.reversed(), walk(Key.DirectionUp))
        assertEquals("still in the menu", DrawerValue.Open, stage.drawer.currentValue)
    }

    @Test
    fun theWholeMenuWithTheFewestEntries() {
        val rows = listOf("Robin", "Tonight", "Search", "Inbox", "Settings")
        val stage = MenuStage(NavDrawerItemState())
        open(stage)
        toTheTop()
        assertEquals(rows, walk(Key.DirectionDown))
        assertEquals(rows.reversed(), walk(Key.DirectionUp))
    }

    @Test
    fun aHeldKeyStopsAtTheEnds() {
        val stage = MenuStage(MenuStage.full)
        stage.moreExpanded = true
        open(stage)
        val down = compose.held(Key.DirectionDown, 6_000)
        assertEquals("$down", listOf("Settings", "Settings"), down.takeLast(2))
        val up = compose.held(Key.DirectionUp, 6_000)
        assertEquals("$up", listOf("Robin", "Robin"), up.takeLast(2))
        assertEquals(DrawerValue.Open, stage.drawer.currentValue)
    }

    /** OK opens each row's own page. No list opens under Movies or Shows, lit or not. */
    @Test
    fun okOpensEachRow() {
        val stage = MenuStage(MenuStage.full, listOf(Destination.Home(), MenuStage.movies.destination))
        open(stage)
        assertEquals("opens on Movies, the page he is on", "Movies", compose.onWhat())
        toTheTop()
        val rows = mutableListOf<String>()
        while (true) {
            compose.key(Key.DirectionCenter)
            val now = compose.onWhat()
            rows += now
            // OK on More opened its list; again closes it
            if (now == "More") compose.key(Key.DirectionCenter)
            if (compose.key(Key.DirectionDown) == now) break
        }
        assertEquals(everyRow - "Concerts" - "Playlists", rows)
        assertEquals(
            listOf(
                "profile", "now playing", "home", "Films", "Series", NavDrawerItem.LiveTv.id, "search", "inbox", "Home Movies", NavDrawerItem.MovieNight.id,
                NavDrawerItem.Discover.id, "Films 4K", "Music", NavDrawerItem.More.id, NavDrawerItem.More.id, "settings",
            ),
            stage.opened,
        )
    }

    @Test
    fun liveKeepsItsList() {
        val stage = MenuStage(MenuStage.full, listOf(Destination.Home(), Destination.JellytipLiveTv))
        open(stage)
        assertEquals("Live", compose.onWhat())
        // Left again, as when it is held, stays where it is
        assertEquals("Live", compose.key(Key.DirectionLeft, 300))
        toTheTop()
        assertEquals(
            listOf("Robin", "Now playing", "Tonight", "Movies", "Shows", "Live", "Live TV", "Game Centre", "My Channels", "Recordings", "Search"),
            walk(Key.DirectionDown).take(11),
        )
    }

    @Test
    fun hiddenMoviesLeavesNoGap() {
        val stage = MenuStage(MenuStage.full.copy(items = MenuStage.full.items.filter { it != MenuStage.movies && it.id != MenuStage.lib("Films 4K", org.jellyfin.sdk.model.api.CollectionType.MOVIES).id }))
        open(stage)
        toTheTop()
        assertEquals(listOf("Robin", "Now playing", "Tonight", "Shows", "Live", "Search"), walk(Key.DirectionDown).take(6))
    }

    @Test
    fun theFirstRowIsTodayUntilFive() {
        at(16)
        open(MenuStage(MenuStage.full))
        assertEquals("Today", compose.onWhat())
    }

    @Test
    fun rightGoesBackToTheCard() {
        val stage = MenuStage(MenuStage.full)
        open(stage)
        compose.key(Key.DirectionDown)
        compose.key(Key.DirectionRight, 1_000)
        assertEquals(DrawerValue.Closed, stage.drawer.currentValue)
        assertTrue(compose.onWhat(), compose.onWhat().startsWith("card"))
    }

    /** Live TV answers late: the row joins above the one he is on, which keeps the focus. */
    @Test
    fun aLateRowDoesNotMoveTheFocus() {
        val stage = MenuStage(MenuStage.full.copy(items = MenuStage.full.items - NavDrawerItem.LiveTv - NavDrawerItem.Recordings - NavDrawerItem.UpcomingSport - NavDrawerItem.MyChannels))
        open(stage)
        repeat(3) { compose.key(Key.DirectionDown) }
        assertEquals("Search", compose.onWhat())
        compose.runOnUiThread { stage.entries = MenuStage.full }
        compose.waitForIdle()
        assertEquals("Search", compose.onWhat())
        assertEquals("Live", compose.key(Key.DirectionUp))
        assertEquals("Shows", compose.key(Key.DirectionUp))
    }

    // ---- hold OK on Search ----

    @Test
    fun holdOnSearchSpeaksAndShortOpens() {
        val stage = MenuStage(MenuStage.full)
        open(stage)
        repeat(4) { compose.key(Key.DirectionDown) }
        assertEquals("Search", compose.onWhat())
        compose.onNode(isFocused()).performKeyInput {
            keyDown(Key.DirectionCenter)
            advanceEventTime(700)
            keyUp(Key.DirectionCenter)
        }
        compose.waitForIdle()
        assertEquals(listOf("search, listening"), stage.opened)
        compose.key(Key.DirectionCenter)
        assertEquals(listOf("search, listening", "search"), stage.opened)
    }

    /** What the hold does in the app: the Search page, already listening. */
    @Test
    fun theHoldOpensSearchListening() {
        val nav = NavigationManager()
        nav.navigateToFromDrawer(MenuStage.movies.destination)
        JellytipSearchButton.hold(nav, "test", fromDrawer = true)
        assertEquals(listOf(Destination.Home(), Destination.Search()), nav.backStack.toList())
        assertTrue("the page is told to listen", JellytipSearchButton.takeListen(JellytipSearchButton.listen.value))
    }
}
