package com.github.damontecres.wholphin.jellytip.shots

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import androidx.tv.material3.DrawerValue
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.NavigationDrawerScope
import androidx.tv.material3.ProvideTextStyle
import androidx.tv.material3.Surface
import androidx.tv.material3.rememberDrawerState
import com.github.damontecres.wholphin.R
import com.github.damontecres.wholphin.jellytip.home.JellytipPalette
import com.github.damontecres.wholphin.jellytip.nav.JellytipRooms
import com.github.damontecres.wholphin.ui.nav.CollapsedDrawerItemWidth
import com.github.damontecres.wholphin.ui.nav.Destination
import com.github.damontecres.wholphin.ui.nav.IconNavItem
import com.github.damontecres.wholphin.ui.nav.ModalNavigationDrawer
import com.github.damontecres.wholphin.ui.nav.NavDrawerItem
import com.github.damontecres.wholphin.ui.nav.NavItem
import com.github.damontecres.wholphin.ui.nav.ServerNavDrawerItem
import com.github.damontecres.wholphin.ui.nav.roomItems
import com.github.damontecres.wholphin.ui.spacedByWithFooter
import com.github.takahirom.roborazzi.captureRoboImage
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.CollectionType
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

/*
 * System 2030 5-Room drawer: Tonight · Watch (Movies, Shows, Collections, Favorites under it) · Live (Live TV, Game Centre,
 * My Channels, Recordings) · Journeys · Ask, then the entries in no room and Settings. The rooms are the REAL roomItems() over
 * JellytipRooms.layout(); Tonight / Ask / Settings are the real IconNavItem (Inbox's badge item needs its service: not drawn here).
 * Harness as HomeMoviesShotsTest.
 */
@OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-xhdpi")
class Tv2030DrawerShotsTest {
    @get:Rule
    val compose = createComposeRule()

    @Before
    fun record() {
        System.setProperty("roborazzi.test.record", "true")
    }

    private fun out(name: String) = "build/outputs/roborazzi/$name.png"

    private val keyboardMode =
        object : InputModeManager {
            override val inputMode = InputMode.Keyboard

            override fun requestInputMode(inputMode: InputMode) = inputMode == InputMode.Keyboard
        }

    private fun advance(ms: Long) {
        compose.mainClock.advanceTimeBy(ms)
        compose.waitForIdle()
    }

    private fun lib(
        name: String,
        type: CollectionType,
    ): ServerNavDrawerItem {
        val id = UUID.nameUUIDFromBytes(name.toByteArray())
        return ServerNavDrawerItem(id, name, Destination.MediaItem(id, BaseItemKind.COLLECTION_FOLDER, type), type)
    }

    private val items: List<NavDrawerItem> =
        listOf(
            lib("Movies", CollectionType.MOVIES),
            lib("Shows", CollectionType.TVSHOWS),
            NavDrawerItem.LiveTv,
            NavDrawerItem.Recordings,
            NavDrawerItem.UpcomingSport,
            lib("Home Movies", CollectionType.HOMEVIDEOS),
            NavDrawerItem.Favorites,
            NavDrawerItem.Collections,
            NavDrawerItem.Journeys,
            NavDrawerItem.MyChannels,
            NavDrawerItem.MovieNight,
        )

    @Composable
    private fun NavigationDrawerScope.Rail(
        isOpen: Boolean,
        selectedIndex: Int,
    ) {
        val drawerScope: NavigationDrawerScope = this
        val rooms = remember { JellytipRooms.layout(items) }
        val selectedRequester = remember { FocusRequester() }
        ProvideTextStyle(MaterialTheme.typography.labelMedium.copy(fontSize = com.github.damontecres.wholphin.jellytip.rememberJellytipSizes().sp(24))) {
            Column(horizontalAlignment = Alignment.Start, verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxHeight()) {
                LazyColumn(
                    contentPadding = PaddingValues(0.dp),
                    horizontalAlignment = Alignment.Start,
                    verticalArrangement = Arrangement.spacedByWithFooter(4.dp),
                    modifier = Modifier.fillMaxHeight().testTag("rail"),
                ) {
                    item { IconNavItem(text = JellytipRooms.TONIGHT, icon = Icons.Default.Home, selected = selectedIndex == -1, drawerOpen = isOpen, onClick = {}) }
                    roomItems(drawerScope, rooms.watch, JellytipRooms.WATCH, selectedIndex, false, isOpen, selectedRequester) { _, _ -> }
                    roomItems(drawerScope, rooms.live, JellytipRooms.LIVE, selectedIndex, false, isOpen, selectedRequester) { _, _ -> }
                    rooms.journeys?.let { (index, j) ->
                        item { NavItem(library = j, selected = selectedIndex == index, moreExpanded = false, drawerOpen = isOpen, onClick = {}) }
                    }
                    item { IconNavItem(text = JellytipRooms.ASK, icon = Icons.Default.Search, selected = selectedIndex == -2, drawerOpen = isOpen, onClick = {}) }
                    items(rooms.others) { (index, it) ->
                        NavItem(library = it, selected = selectedIndex == index, moreExpanded = false, drawerOpen = isOpen, onClick = {})
                    }
                    item { IconNavItem(text = stringResource(R.string.settings), icon = Icons.Default.Settings, selected = false, drawerOpen = isOpen, onClick = {}, modifier = Modifier.testTag("settings")) }
                }
            }
        }
    }

    private fun shot(
        name: String,
        open: Boolean,
        selectedIndex: Int,
        hour: Int = 20,
    ) {
        // The Home room's name follows the clock: 8 pm unless asked, so it reads the same whenever CI runs
        com.github.damontecres.wholphin.jellytip.tonighttl.JellytipDayPart.clock = { java.time.LocalDate.of(2026, 12, 23).atTime(hour, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli() }
        compose.mainClock.autoAdvance = false
        compose.setContent {
            CompositionLocalProvider(
                LocalInspectionMode provides true,
                LocalInputModeManager provides keyboardMode,
            ) {
                MaterialTheme(colorScheme = com.github.damontecres.wholphin.ui.theme.colors.PurpleThemeColors.darkScheme) {
                    Surface(Modifier.fillMaxSize()) {
                        Box(Modifier.fillMaxSize().background(JellytipPalette.Night)) {
                            val state = rememberDrawerState(if (open) DrawerValue.Open else DrawerValue.Closed)
                            ModalNavigationDrawer(modifier = Modifier.fillMaxSize(), drawerState = state, drawerContent = { v -> Rail(v == DrawerValue.Open, selectedIndex) }) {
                                Box(Modifier.fillMaxSize().padding(start = CollapsedDrawerItemWidth + 8.dp, end = 16.dp))
                            }
                        }
                    }
                }
            }
        }
        advance(1200)
        if (open) {
            runCatching { compose.onAllNodes(hasText("Live", substring = false), useUnmergedTree = true).onFirst().requestFocus() }
                .onFailure { println("shot $name: focus not set (${it.message?.lineSequence()?.firstOrNull()})") }
        }
        advance(1500)
        if (open) {
            // All five rooms on the first screen (no scrolling): the lit room's pages must not push Journeys / Ask below the fold
            for (room in listOf(if (hour in 5..16) "Today" else "Tonight", "Watch", "Live", "Journeys", "Ask")) {
                assertTrue("$name: room $room", compose.onAllNodes(hasText(room), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
            }
            // Only the lit room (Live) lists its pages: Game Centre shows, Watch's Collections does not
            assertTrue("$name: Live pages", compose.onAllNodes(hasText("Game Centre"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
            assertEquals("$name: Watch pages collapsed", 0, compose.onAllNodes(hasText("Collections"), useUnmergedTree = true).fetchSemanticsNodes().size)
        }
        compose.onRoot().captureRoboImage(out(name))
        if (open) {
            // Settings stays reachable (scrolled into view: the list may run past one screen). One ScrollToIndex to the last
            // item, not performScrollToNode: that one loops on scrollBy until the node appears, and with the paused test clock
            // the list never moves, so it spun until the heap ran out (CI 49827050851)
            val r = JellytipRooms.layout(items)
            val lit = { room: List<IndexedValue<NavDrawerItem>> -> if (JellytipRooms.selected(room, selectedIndex)) room.size else 0 }
            val count =
                1 + (if (r.watch.isEmpty()) 0 else 1 + lit(r.watch)) + (if (r.live.isEmpty()) 0 else 1 + lit(r.live)) +
                    (if (r.journeys != null) 1 else 0) + 1 + r.others.size + 1
            compose.onNodeWithTag("rail").performScrollToIndex(count - 1)
            advance(500)
            assertTrue("$name: Settings reachable", compose.onAllNodes(hasTestTag("settings"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        }
    }

    /** Game Centre (index 4) selected: the Live room is lit, its page highlighted under it. */
    @Test
    fun drawerOpenLive() = shot("tv2030-drawer-open", open = true, selectedIndex = 4)

    /** The same menu at 10 am: the Home room reads "Today". */
    @Test
    fun drawerOpenMorning() = shot("tv2030-drawer-open-morning", open = true, selectedIndex = 4, hour = 10)

    @After
    fun realClock() {
        com.github.damontecres.wholphin.jellytip.tonighttl.JellytipDayPart.clock = { System.currentTimeMillis() }
    }

    @Test
    fun railClosed() = shot("tv2030-drawer-closed", open = false, selectedIndex = -1)
}
