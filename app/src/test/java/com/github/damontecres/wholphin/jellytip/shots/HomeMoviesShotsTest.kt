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
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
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
import androidx.compose.ui.test.onRoot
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
import com.github.damontecres.wholphin.jellytip.nav.JellytipHomeMovies
import com.github.damontecres.wholphin.ui.nav.CollapsedDrawerItemWidth
import com.github.damontecres.wholphin.ui.nav.Destination
import com.github.damontecres.wholphin.ui.nav.IconNavItem
import com.github.damontecres.wholphin.ui.nav.ModalNavigationDrawer
import com.github.damontecres.wholphin.ui.nav.NavDrawerItem
import com.github.damontecres.wholphin.ui.nav.NavItem
import com.github.damontecres.wholphin.ui.nav.ServerNavDrawerItem
import com.github.damontecres.wholphin.ui.spacedByWithFooter
import com.github.takahirom.roborazzi.captureRoboImage
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.CollectionType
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
 * Home Movies (29-Nov): the sidebar with the server's home-videos library as its own "Home Movies" entry (fa_video), in the
 * place NavDrawerService puts it by default (after Movies / Shows / Live TV, before the built-in pages). The items are built with
 * the same JellytipHomeMovies rules NavDrawerService uses, from libraries as the server lists them. Harness as ChatButtonShotsTest.
 * The browse page itself is not shot: CollectionFolderPhotoAlbum builds its view model with hiltViewModel().
 */
@OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-xhdpi")
class HomeMoviesShotsTest {
    @get:Rule
    val compose = createComposeRule()

    @Before
    fun record() {
        System.setProperty("roborazzi.test.record", "true")
    }

    private fun out(name: String) = "build/outputs/roborazzi/$name.png"

    private fun uuid(seed: String) = UUID.nameUUIDFromBytes(seed.toByteArray())

    private val keyboardMode =
        object : InputModeManager {
            override val inputMode = InputMode.Keyboard

            override fun requestInputMode(inputMode: InputMode) = inputMode == InputMode.Keyboard
        }

    private fun advance(ms: Long) {
        compose.mainClock.advanceTimeBy(ms)
        compose.waitForIdle()
    }

    /** Libraries in server order, as /UserViews lists them (Collections is dropped by NavDrawerService, so not here). */
    private fun drawerItems(): List<NavDrawerItem> {
        data class Lib(
            val name: String,
            val type: CollectionType,
        )
        val server =
            listOf(
                Lib("Movies", CollectionType.MOVIES),
                Lib("Shows", CollectionType.TVSHOWS),
                Lib("Home Videos and Photos", CollectionType.HOMEVIDEOS),
            )
        val count = server.count { JellytipHomeMovies.isHomeVideos(it.type) }
        val libs =
            server.map {
                ServerNavDrawerItem(
                    itemId = uuid(it.name),
                    name = JellytipHomeMovies.drawerLabel(it.type, it.name, count, "Home Movies"),
                    destination = Destination.MediaItem(uuid(it.name), BaseItemKind.COLLECTION_FOLDER, it.type),
                    type = it.type,
                )
            }
        val g = JellytipHomeMovies.groupLibraries(libs) { it.type }
        return g.main + listOf(NavDrawerItem.LiveTv) + g.homeVideos + listOf(NavDrawerItem.Favorites, NavDrawerItem.Collections, NavDrawerItem.Journeys) + g.others
    }

    @Composable
    private fun NavigationDrawerScope.Rail(isOpen: Boolean) {
        val entries = drawerItems()
        ProvideTextStyle(MaterialTheme.typography.labelMedium.copy(fontSize = com.github.damontecres.wholphin.jellytip.rememberJellytipSizes().sp(24))) {
            Column(horizontalAlignment = Alignment.Start, verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxHeight()) {
                LazyColumn(
                    contentPadding = PaddingValues(0.dp),
                    horizontalAlignment = Alignment.Start,
                    verticalArrangement = Arrangement.spacedByWithFooter(4.dp),
                    modifier = Modifier.fillMaxHeight(),
                ) {
                    item { IconNavItem(text = stringResource(R.string.search), icon = Icons.Default.Search, selected = false, drawerOpen = isOpen, onClick = {}) }
                    item { IconNavItem(text = stringResource(R.string.home), icon = Icons.Default.Home, selected = false, drawerOpen = isOpen, onClick = {}) }
                    items(entries) { lib ->
                        val home = lib is ServerNavDrawerItem && lib.type == CollectionType.HOMEVIDEOS
                        NavItem(
                            library = lib,
                            selected = home,
                            moreExpanded = false,
                            drawerOpen = isOpen,
                            onClick = {},
                            modifier = if (home) Modifier.testTag("home-movies") else Modifier,
                        )
                    }
                    item { IconNavItem(text = stringResource(R.string.settings), icon = Icons.Default.Settings, selected = false, drawerOpen = isOpen, onClick = {}) }
                }
            }
        }
    }

    private fun shot(
        name: String,
        open: Boolean,
    ) {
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
                            ModalNavigationDrawer(modifier = Modifier.fillMaxSize(), drawerState = state, drawerContent = { v -> Rail(v == DrawerValue.Open) }) {
                                Box(Modifier.fillMaxSize().padding(start = CollapsedDrawerItemWidth + 8.dp, end = 16.dp))
                            }
                        }
                    }
                }
            }
        }
        advance(1200)
        if (open) {
            runCatching { compose.onAllNodes(hasTestTag("home-movies")).onFirst().requestFocus() }
                .onFailure { println("shot $name: focus not set (${it.message?.lineSequence()?.firstOrNull()})") }
        }
        advance(1500)
        if (open) {
            // the entry reads "Home Movies", never the server's library name
            assertTrue("$name: Home Movies entry", compose.onAllNodes(hasText("Home Movies"), useUnmergedTree = true).fetchSemanticsNodes().size >= 1)
            assertEquals("$name: server name hidden", 0, compose.onAllNodes(hasText("Home Videos and Photos"), useUnmergedTree = true).fetchSemanticsNodes().size)
        }
        compose.onRoot().captureRoboImage(out(name))
    }

    @Test
    fun drawerOpen() = shot("homemovies-1-drawer-open", open = true)

    @Test
    fun railClosed() = shot("homemovies-2-rail-closed", open = false)
}
