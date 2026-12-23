package com.github.damontecres.wholphin.jellytip.shots

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.DrawerValue
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.NavigationDrawerScope
import androidx.tv.material3.ProvideTextStyle
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import androidx.tv.material3.rememberDrawerState
import com.github.damontecres.wholphin.jellytip.home.JellytipPalette
import com.github.damontecres.wholphin.jellytip.inbox.Inbox
import com.github.damontecres.wholphin.jellytip.inbox.JellytipInboxNavItem
import com.github.damontecres.wholphin.jellytip.inbox.JellytipInboxService
import com.github.damontecres.wholphin.jellytip.kit.JtIcons
import com.github.damontecres.wholphin.jellytip.nav.JellytipRooms
import com.github.damontecres.wholphin.jellytip.rememberJellytipSizes
import com.github.damontecres.wholphin.ui.ifElse
import com.github.damontecres.wholphin.ui.nav.CollapsedDrawerItemWidth
import com.github.damontecres.wholphin.ui.nav.Destination
import com.github.damontecres.wholphin.ui.nav.IconNavItem
import com.github.damontecres.wholphin.ui.nav.ModalNavigationDrawer
import com.github.damontecres.wholphin.ui.nav.NavDrawerItem
import com.github.damontecres.wholphin.ui.nav.NavItem
import com.github.damontecres.wholphin.ui.nav.ServerNavDrawerItem
import com.github.damontecres.wholphin.ui.nav.roomItems
import com.github.damontecres.wholphin.ui.spacedByWithFooter
import com.github.damontecres.wholphin.ui.theme.colors.PurpleThemeColors
import com.github.takahirom.roborazzi.captureRoboImage
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.CollectionType
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

/*
 * The TV menu with the kit's icons and focus fill: the real drawer, rows, rooms and Inbox row, driven by the remote's keys.
 */
@OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-xhdpi")
class JtMenuShotsTest {
    @get:Rule
    val compose = createComposeRule()

    @Before
    fun record() {
        System.setProperty("roborazzi.test.record", "true")
    }

    private val keyboardMode =
        object : InputModeManager {
            override val inputMode = InputMode.Keyboard

            override fun requestInputMode(inputMode: InputMode) = inputMode == InputMode.Keyboard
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
            NavDrawerItem.Favorites,
            NavDrawerItem.Collections,
            NavDrawerItem.Journeys,
            NavDrawerItem.MyChannels,
            NavDrawerItem.MovieNight,
        )

    /** Tonight -1, Ask -2, Inbox -4, else an index in [items], as in NavDrawer. */
    private var selected by mutableIntStateOf(TONIGHT)
    private val clicked = mutableListOf<Int>()

    /** OK is noted but the page stays: opening another room moves the rows, and in the app the new page then takes focus. */
    private var stay = false

    private fun pick(index: Int) {
        clicked += index
        if (stay) return
        selected = index
    }

    private val inbox =
        mockk<JellytipInboxService>(relaxed = true) {
            val event = Inbox.Event(id = "e1", kind = "library", title = "Film", link = "home", at = System.currentTimeMillis())
            every { store } returns MutableStateFlow<Inbox.Store?>(Inbox.Store("u1", events = listOf(event, event.copy(id = "e2"))))
        }

    @Composable
    private fun NavigationDrawerScope.Rail(isOpen: Boolean) {
        val drawerScope = this
        val rooms = remember { JellytipRooms.layout(items) }
        val here = remember { FocusRequester() }

        fun at(index: Int) = Modifier.ifElse(selected == index, Modifier.focusRequester(here))
        ProvideTextStyle(MaterialTheme.typography.labelMedium.copy(fontSize = rememberJellytipSizes().sp(24))) {
            Column(
                horizontalAlignment = Alignment.Start,
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.fillMaxHeight(),
            ) {
                LazyColumn(
                    contentPadding = PaddingValues(0.dp),
                    horizontalAlignment = Alignment.Start,
                    verticalArrangement = Arrangement.spacedByWithFooter(4.dp),
                    modifier = Modifier.fillMaxHeight().testTag("rail"),
                ) {
                    item {
                        IconNavItem(
                            text = JellytipRooms.TONIGHT,
                            icon = JtIcons.Tonight,
                            selected = selected == TONIGHT,
                            drawerOpen = isOpen,
                            onClick = { pick(TONIGHT) },
                            modifier = at(TONIGHT).testTag("tonight"),
                        )
                    }
                    roomItems(drawerScope, rooms.watch, JellytipRooms.WATCH, selected, false, isOpen, here) { i, _ -> pick(i) }
                    roomItems(drawerScope, rooms.live, JellytipRooms.LIVE, selected, false, isOpen, here) { i, _ -> pick(i) }
                    rooms.journeys?.let { (i, j) ->
                        item {
                            NavItem(
                                library = j,
                                selected = selected == i,
                                moreExpanded = false,
                                drawerOpen = isOpen,
                                onClick = { pick(i) },
                                modifier = at(i),
                            )
                        }
                    }
                    item {
                        IconNavItem(
                            text = JellytipRooms.ASK,
                            icon = JtIcons.Ask,
                            selected = selected == ASK,
                            drawerOpen = isOpen,
                            onClick = { pick(ASK) },
                            modifier = at(ASK),
                        )
                    }
                    item {
                        JellytipInboxNavItem(service = inbox, userId = "u1", selected = selected == INBOX, drawerOpen = isOpen, onClick = {
                            pick(INBOX)
                        }, modifier = at(INBOX))
                    }
                    items(rooms.others) { (i, it) ->
                        NavItem(
                            library = it,
                            selected = selected == i,
                            moreExpanded = false,
                            drawerOpen = isOpen,
                            onClick = { pick(i) },
                            modifier = at(i),
                        )
                    }
                    item {
                        NavItem(library = NavDrawerItem.More, selected = false, moreExpanded = false, drawerOpen = isOpen, onClick = {
                            clicked +=
                                MORE
                        })
                    }
                    item {
                        IconNavItem(
                            text = "Settings",
                            subtext = "325 GB free",
                            icon = JtIcons.Settings,
                            selected = false,
                            drawerOpen = isOpen,
                            onClick = { clicked += SETTINGS },
                        )
                    }
                }
            }
        }
    }

    private fun setMenu(open: Boolean = true) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            CompositionLocalProvider(LocalInspectionMode provides true, LocalInputModeManager provides keyboardMode) {
                MaterialTheme(colorScheme = PurpleThemeColors.darkScheme) {
                    Surface(Modifier.fillMaxSize()) {
                        Box(
                            Modifier.fillMaxSize().background(
                                Brush.linearGradient(listOf(Color(0xFF35506B), Color(0xFF1B2433), JellytipPalette.Night)),
                            ),
                        ) {
                            val state = rememberDrawerState(if (open) DrawerValue.Open else DrawerValue.Closed)
                            ModalNavigationDrawer(modifier = Modifier.fillMaxSize(), drawerState = state, drawerContent = { v ->
                                Rail(v == DrawerValue.Open)
                            }) {
                                Box(Modifier.fillMaxSize().padding(start = CollapsedDrawerItemWidth + 32.dp, top = 330.dp)) {
                                    Column(Modifier.testTag("page").focusable().size(400.dp, 120.dp)) {
                                        Text("THE LONG HARBOUR", color = JellytipPalette.Vanilla, fontSize = 34.sp)
                                        Text("2 h 4 min", color = JellytipPalette.Vanilla, fontSize = 16.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        advance(1200)
        if (open) {
            compose.onNodeWithTag("tonight").requestFocus()
        } else {
            compose.onNodeWithTag("page").requestFocus()
        }
        advance(1200)
    }

    private fun advance(ms: Long) {
        compose.mainClock.advanceTimeBy(ms)
        compose.waitForIdle()
    }

    /** One key of the remote. With the test clock stopped nothing else tells Compose about the write in time for the next frame. */
    private fun press(key: Key) {
        compose.onNode(isFocused()).performKeyInput { pressKey(key) }
        compose.runOnIdle { Snapshot.sendApplyNotifications() }
    }

    /** As [press], with [watch] run from the moment the key goes down: pressKey alone takes 50 ms, and the first frames with it. */
    private fun press(
        key: Key,
        watch: () -> Unit,
    ) {
        compose.onNode(isFocused()).performKeyInput { keyDown(key) }
        compose.runOnIdle { Snapshot.sendApplyNotifications() }
        watch()
        compose.onNode(isFocused()).performKeyInput { keyUp(key) }
    }

    private fun shoot(name: String) = compose.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")

    private fun focusedLabel(): String {
        val config = compose.onNode(isFocused()).fetchSemanticsNode().config
        // Inbox's badge is a text of its own, before the label
        return config
            .getOrNull(SemanticsProperties.Text)
            ?.map { it.text }
            ?.firstOrNull { t -> t.any { it.isLetter() } }
            .orEmpty()
    }

    /** Down from Tonight to the end: every row it stops on. OK on each: what it opens. */
    private fun walk(): List<Pair<String, Int>> {
        stay = true
        val stops = mutableListOf<Pair<String, Int>>()
        while (stops.size < 30) {
            val label = focusedLabel()
            if (stops.lastOrNull()?.first == label) break
            press(Key.DirectionCenter)
            stops += label to clicked.last()
            advance(400)
            press(Key.DirectionDown)
            advance(400)
        }
        return stops
    }

    @Test
    fun downVisitsEveryRowInOrderAndOkOpensIt() {
        setMenu()
        assertEquals(
            listOf("tonight" to TONIGHT, "watch" to 0, "live" to 2) + AFTER_LIVE,
            walk().map { it.first.lowercase() to it.second },
        )
    }

    /** On a Live page: the room's pages are stops too, right under it. */
    @Test
    fun downVisitsTheOpenRoomsPages() {
        selected = 2
        setMenu()
        assertEquals(
            listOf(
                "tonight" to TONIGHT,
                "watch" to 0,
                "live" to 2,
                "live tv" to 2,
                "game centre" to 4,
                "my channels" to 8,
                "recordings" to 3,
            ) +
                AFTER_LIVE,
            walk().map { it.first.lowercase() to it.second },
        )
    }

    /** Before the key, the first frame focus is on the next row, on the way, settled; then OK, and the row is the page he is on. */
    @Test
    fun focusMovesThenOk() {
        setMenu()
        shoot("jtmenu-0-tonight")
        press(Key.DirectionDown) {
            repeat(2) {
                compose.mainClock.advanceTimeByFrame()
                shoot("jtmenu-1-down-frame-${it + 1}")
            }
            compose.mainClock.advanceTimeBy(64)
            shoot("jtmenu-2-down-later")
        }
        advance(400)
        shoot("jtmenu-3-watch-settled")
        press(Key.DirectionDown)
        advance(400)
        press(Key.DirectionCenter)
        repeat(6) { compose.mainClock.advanceTimeByFrame() }
        shoot("jtmenu-4-ok-on-live")
        advance(600)
        shoot("jtmenu-5-live-settled")
        repeat(7) {
            press(Key.DirectionDown)
            advance(400)
        }
        shoot("jtmenu-6-inbox")
        repeat(3) {
            press(Key.DirectionDown)
            advance(400)
        }
        shoot("jtmenu-7-settings")
    }

    /** Right goes back to the page: the cream goes at once, with no other block in its place. */
    @Test
    fun rightLeavesTheMenu() {
        setMenu()
        press(Key.DirectionDown)
        advance(400)
        press(Key.DirectionRight) {
            repeat(5) {
                compose.mainClock.advanceTimeByFrame()
                shoot("jtmenu-9-right-frame-${it + 1}")
            }
        }
        advance(600)
        compose.onNodeWithTag("page").assertIsFocused()
        shoot("jtmenu-9-right-settled")
    }

    @Test
    fun closedShowsThePageHeIsOn() {
        selected = 2
        setMenu(open = false)
        shoot("jtmenu-8-closed")
    }

    private companion object {
        const val TONIGHT = -1
        const val ASK = -2
        const val INBOX = -4
        const val MORE = -8
        const val SETTINGS = -9
        val AFTER_LIVE =
            listOf(
                "journeys" to 7,
                "ask" to ASK,
                "inbox" to INBOX,
                "movie night" to 9,
                "more" to MORE,
                "settings" to SETTINGS,
            )
    }
}
