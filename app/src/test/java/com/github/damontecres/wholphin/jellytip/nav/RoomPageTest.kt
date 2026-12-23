package com.github.damontecres.wholphin.jellytip.nav

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performSemanticsAction
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.tv.material3.Text
import com.github.damontecres.wholphin.R
import com.github.damontecres.wholphin.jellytip.JellytipApi
import com.github.damontecres.wholphin.jellytip.home.JellytipHomeViewModel
import com.github.damontecres.wholphin.jellytip.nav.JellytipRooms.Tab
import com.github.damontecres.wholphin.preferences.AppPreferences
import com.github.damontecres.wholphin.preferences.UserPreferences
import com.github.damontecres.wholphin.services.BackdropResult
import com.github.damontecres.wholphin.services.BackdropService
import com.github.damontecres.wholphin.services.NavDrawerService
import com.github.damontecres.wholphin.services.NavigationManager
import com.github.damontecres.wholphin.services.UserPreferencesService
import com.github.damontecres.wholphin.ui.components.TabDetails
import com.github.damontecres.wholphin.ui.components.TabViewModel
import com.github.damontecres.wholphin.ui.nav.Destination
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.jellyfin.sdk.model.api.BaseItemKind
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

/**
 * The real Movies page wiring (JellytipRoomPage, its view models, the backdrop, the back stack) with the real Collections page in its
 * tab. Each page of the stack keeps its saved state under the same key as in the app (ApplicationContent). Only the server is made up.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-xhdpi")
class RoomPageTest {
    @get:Rule
    val compose = createComposeRule()

    private val nav = NavigationManager()
    private val movies = MenuStage.movies.destination as Destination.MediaItem
    private val film = Destination.MediaItem(UUID(0, 7), BaseItemKind.MOVIE)
    private val preferences = UserPreferences(AppPreferences.getDefaultInstance(), null)
    private val backdrop = BackdropService(mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true))
    private val picture = BackdropResult(itemId = "film", imageUrl = "http://localhost/film")
    private val own = listOf(R.string.recommended, R.string.library, R.string.jellytip_box_sets, R.string.genres).map { TabDetails(it) }

    private val userPreferences =
        mockk<UserPreferencesService>(relaxed = true) {
            every { flow } returns flowOf(preferences)
            coEvery { getCurrent() } returns preferences
        }
    private val drawer = mockk<NavDrawerService>(relaxed = true) { every { state } returns MutableStateFlow(MenuStage.full) }
    private val api = mockk<JellytipApi>(relaxed = true) { every { currentUserKey() } returns "u1" }

    /** The view models of each page of the stack live as long as its key does. */
    private val tabModels = HashMap<String, TabViewModel>()

    /** What the Collections page asks for: a model that only navigates. */
    private val owner =
        object : ViewModelStoreOwner {
            override val viewModelStore = ViewModelStore()
        }

    @Before
    fun server() {
        JellytipRoomStock.reset()
        Tab.entries.forEach { JellytipRoomStock.note("u1", it, JellytipRoomStock.Has.YES) }
        val hub = mockk<JellytipHomeViewModel>(relaxed = true)
        ViewModelProvider(
            owner,
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T = hub as T
            },
        )[JellytipHomeViewModel::class.java]
    }

    @After
    fun forget() = JellytipRoomStock.reset()

    @Composable
    private fun App() {
        val saved = rememberSaveableStateHolder()
        val top = nav.backStack.last()
        val key = "${top}_s_u"
        saved.SaveableStateProvider(key) {
            when {
                top is Destination.MediaItem && top.itemId == movies.itemId ->
                    JellytipRoomPage(
                        preferences = preferences,
                        libraryId = top.itemId,
                        own = own,
                        onShows = false,
                        showTabs = true,
                        onShowTabs = {},
                        modifier = Modifier.fillMaxSize(),
                        viewModel = tabModels.getOrPut(key) { TabViewModel(userPreferences, mockk(relaxed = true), backdrop, "$key-movies", own.size) },
                        room = androidx.compose.runtime.remember { JellytipRoomViewModel(drawer, mockk(relaxed = true), api, backdrop) },
                    ) { i, _ -> Text("own page $i") }
                top is Destination.Home -> Text("home")
                else -> Text("the film")
            }
        }
    }

    private fun sees(words: String) =
        compose.waitUntil(10_000) {
            compose.waitForIdle()
            compose.onAllNodes(hasText(words, substring = true)).fetchSemanticsNodes().isNotEmpty()
        }

    private fun noPicture() =
        compose.waitUntil(10_000) {
            compose.waitForIdle()
            backdrop.backdropFlow.value == BackdropResult.NONE
        }

    private fun go(what: () -> Unit) {
        compose.runOnIdle(what)
        compose.waitForIdle()
    }

    /** Movies from the menu, a picture behind it, then its Collections tab. */
    private fun openCollections() {
        compose.setContent { RemoteTv { CompositionLocalProvider(LocalViewModelStoreOwner provides owner) { App() } } }
        go { nav.navigateToFromDrawer(movies) }
        sees("own page 0")
        backdrop.backdropFlow.value = picture
        compose.onNode(hasText("Collections") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        sees("Start a journey")
        noPicture()
    }

    private fun openFilm() {
        go { nav.backStack.add(film) }
        sees("the film")
        backdrop.backdropFlow.value = picture
        compose.waitForIdle()
        assertEquals("the film's own picture", picture, backdrop.backdropFlow.value)
    }

    private fun onFirstTab() {
        sees("own page 0")
        assertEquals("the tab he left is closed", 0, compose.onAllNodes(hasText("Start a journey", substring = true)).fetchSemanticsNodes().size)
        assertEquals("Home, then Movies", listOf(true, true), nav.backStack.map { it is Destination.Home || (it as? Destination.MediaItem)?.itemId == movies.itemId })
    }

    @Test
    fun moviesInTheMenuOpensTheFirstTabFromAnotherTab() {
        openCollections()
        repeat(2) {
            go { nav.navigateToFromDrawer(movies) }
            onFirstTab()
            compose.onNode(hasText("Collections") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
            sees("Start a journey")
        }
    }

    @Test
    fun moviesInTheMenuOpensTheFirstTabFromAFilm() {
        openCollections()
        openFilm()
        go { nav.navigateToFromDrawer(movies) }
        onFirstTab()
    }

    @Test
    fun backFromAFilmIsTheSameTabWithoutTheFilmsPicture() {
        openCollections()
        openFilm()
        go { nav.goBack() }
        sees("Start a journey")
        noPicture()
    }
}
