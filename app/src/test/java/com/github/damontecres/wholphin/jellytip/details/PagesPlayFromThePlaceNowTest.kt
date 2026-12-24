package com.github.damontecres.wholphin.jellytip.details

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.requestFocus
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.data.model.Chapter
import com.github.damontecres.wholphin.data.model.LocalTrailer
import com.github.damontecres.wholphin.jellytip.JellytipAudience
import com.github.damontecres.wholphin.jellytip.JellytipDetailsSource
import com.github.damontecres.wholphin.jellytip.JellytipExtras
import com.github.damontecres.wholphin.jellytip.JellytipSettings
import com.github.damontecres.wholphin.jellytip.LocalJellytipDetailsSource
import com.github.damontecres.wholphin.jellytip.cache.ImagePick
import com.github.damontecres.wholphin.jellytip.iptv.IptvEpisode
import com.github.damontecres.wholphin.jellytip.iptv.IptvFilmStart
import com.github.damontecres.wholphin.jellytip.iptv.IptvProgress
import com.github.damontecres.wholphin.jellytip.iptv.IptvSeason
import com.github.damontecres.wholphin.jellytip.iptv.IptvSeasons
import com.github.damontecres.wholphin.jellytip.iptv.IptvVodDetail
import com.github.damontecres.wholphin.jellytip.iptv.IptvVodItem
import com.github.damontecres.wholphin.preferences.AppPreferences
import com.github.damontecres.wholphin.preferences.UserPreferences
import com.github.damontecres.wholphin.services.ImageUrlService
import com.github.damontecres.wholphin.ui.LocalImageUrlService
import com.github.damontecres.wholphin.ui.data.AddPlaylistViewModel
import com.github.damontecres.wholphin.ui.detail.PlaylistLoadingState
import com.github.damontecres.wholphin.ui.detail.movie.MovieDetails
import com.github.damontecres.wholphin.ui.detail.movie.MovieState
import com.github.damontecres.wholphin.ui.detail.movie.MovieViewModel
import com.github.damontecres.wholphin.ui.detail.series.SeriesDetails
import com.github.damontecres.wholphin.ui.detail.series.SeriesOverviewPosition
import com.github.damontecres.wholphin.ui.detail.series.SeriesState
import com.github.damontecres.wholphin.ui.detail.series.SeriesViewModel
import com.github.damontecres.wholphin.ui.nav.Destination
import com.github.damontecres.wholphin.ui.theme.colors.PurpleThemeColors
import com.github.damontecres.wholphin.util.DataLoadingState
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import okhttp3.OkHttpClient
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.imageApi
import org.jellyfin.sdk.api.operations.ImageApi
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.UserItemDataDto
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast
import java.util.UUID
import kotlin.time.Duration.Companion.minutes

/** The whole film page and series page, with only their view models replaced: what a press on them really starts. */
@OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-xhdpi")
class PagesPlayFromThePlaceNowTest {
    @get:Rule
    val compose = createComposeRule()

    private val went = mutableListOf<Destination>()
    private val prefs = UserPreferences(AppPreferences.getDefaultInstance(), null)
    private val realRead = IptvFilmStart.read
    private val playlists = mockk<AddPlaylistViewModel>(relaxed = true) { every { playlistState } returns MutableStateFlow(PlaylistLoadingState.Pending) }

    @Before
    fun setUp() {
        compose.mainClock.autoAdvance = false
    }

    @After
    fun tearDown() {
        IptvFilmStart.read = realRead
        unmockkObject(IptvSeasons)
    }

    private val images by lazy {
        val api = mockk<ApiClient>()
        every { api.baseUrl } returns "http://localhost"
        every { api.createUrl(any(), any(), any(), any()) } answers { callOriginal() }
        every { api.imageApi } returns ImageApi(api)
        ImageUrlService(api)
    }

    private object Source : JellytipDetailsSource {
        override val settings: Flow<JellytipSettings> = flowOf(JellytipSettings())
        override val httpClient: OkHttpClient = OkHttpClient()

        override suspend fun getExtras(item: BaseItem): JellytipExtras? = null

        override suspend fun getAudience(item: BaseItem): JellytipAudience? = null

        override suspend fun detailsPick(item: BaseItem): ImagePick? = null

        override fun cachedDetailsPick(item: BaseItem): ImagePick? = null

        override fun stillChoice(id: UUID): Flow<Int> = flowOf(0)

        override fun stillUrls(
            item: BaseItem,
            extras: JellytipExtras?,
        ): List<String> = emptyList()

        override fun trailerUrl(trailer: LocalTrailer): String? = null
    }

    private val keyboard =
        object : InputModeManager {
            override val inputMode = InputMode.Keyboard

            override fun requestInputMode(inputMode: InputMode) = inputMode == InputMode.Keyboard
        }

    private fun show(content: @Composable () -> Unit) {
        compose.setContent {
            CompositionLocalProvider(
                LocalInspectionMode provides true,
                LocalImageUrlService provides images,
                LocalJellytipDetailsSource provides Source,
                LocalInputModeManager provides keyboard,
            ) {
                MaterialTheme(colorScheme = PurpleThemeColors.darkScheme) { Surface(Modifier.fillMaxSize()) { content() } }
            }
        }
        advance(1_500)
    }

    private fun advance(ms: Long) {
        compose.mainClock.advanceTimeBy(ms)
        compose.waitForIdle()
    }

    private fun button(label: String) = compose.onAllNodes(hasClickAction() and (hasText(label) or hasAnyDescendant(hasText(label)))).onFirst()

    private fun ok(label: String) {
        button(label).performSemanticsAction(SemanticsActions.OnClick)
        advance(500)
    }

    private fun item(
        kind: BaseItemKind,
        name: String,
        placeMs: Long = 0L,
    ): BaseItem {
        val id = UUID.nameUUIDFromBytes(name.toByteArray())
        return BaseItem(
            BaseItemDto(
                id = id,
                type = kind,
                name = name,
                productionYear = 1981,
                userData = UserItemDataDto(playbackPositionTicks = placeMs * 10_000, playCount = 0, isFavorite = false, played = false, key = "", itemId = id),
            ),
        )
    }

    // ---- the film page ----

    @Test
    fun `Play on the film page asks for the place, a chapter starts where the chapter is`() {
        val film = item(BaseItemKind.MOVIE, "Night Harbour", placeMs = 600_000L)
        val chapters = listOf("The Pier" to 0.minutes, "Low Tide" to 42.minutes).mapIndexed { i, (name, at) -> Chapter(film.id, name, at, null, i) }
        val vm =
            mockk<MovieViewModel>(relaxed = true) {
                every { state } returns MutableStateFlow(MovieState(loading = DataLoadingState.Success(film), chapters = chapters))
                every { serverRepository } returns mockk(relaxed = true) { every { currentUserDtoFlow } returns MutableStateFlow(null) }
                every { navigateTo(any()) } answers { went += firstArg<Destination>() }
            }
        show {
            MovieDetails(prefs, Destination.MediaItem(film.id, BaseItemKind.MOVIE), viewModel = vm, playlistViewModel = playlists, jellytipViewModel = mockk(relaxed = true))
        }
        ok("Resume")
        assertEquals("the server is asked", listOf<Destination>(Destination.Playback(film)), went)
        assertEquals(BaseItemKind.MOVIE, (went.single() as Destination.Playback).placeOf)
        went.clear()

        button("Resume").requestFocus()
        compose.onRoot().performKeyInput {
            keyDown(Key.DirectionDown)
            keyUp(Key.DirectionDown)
        }
        advance(1_500)
        ok("Low Tide")
        ok("The Pier")
        assertEquals(listOf<Destination>(Destination.Playback(film.id, 2_520_000L), Destination.Playback(film.id, 0L)), went)
        assertTrue("and nothing is asked", went.all { (it as Destination.Playback).placeOf == null })
    }

    // ---- an IPTV episode on the series page ----

    private val copy = "p1:s:42"
    private val episode = "p1:e:7"
    private val series = item(BaseItemKind.SERIES, "Tidewater")
    private val back = mutableListOf<Boolean>()
    private val asked = mutableListOf<Boolean>()

    private fun detail(progress: IptvProgress?) =
        IptvVodDetail(
            item =
                IptvVodItem(
                    id = copy, kind = "series", tmdbId = null, title = "Tidewater", year = 1981, quality = emptyList(), poster = null, backdrop = null,
                    overview = "", rating = null, providerName = null, progress = null, audio = null,
                ),
            runtimeMin = null,
            genre = null,
            director = null,
            cast = null,
            seasons = listOf(IptvSeason(1, listOf(IptvEpisode(id = episode, episode = 1, title = "Slack Tide", runtimeMin = 46, overview = null, still = null, progress = progress)))),
        )

    /** The page's copy says he never played it; asked again it says 6 minutes. */
    private fun seriesPage(onEpisodes: Boolean): SeriesViewModel {
        mockkObject(IptvSeasons)
        every { IptvSeasons.cachedDetail(any()) } returns detail(null)
        coEvery { IptvSeasons.detailFor(any(), any()) } answers {
            val fresh = secondArg<Boolean>()
            asked += fresh
            detail(if (fresh) IptvProgress(360.0, 2_800.0, false) else null)
        }
        val shown = mutableIntStateOf(0)
        return mockk(relaxed = true) {
            every { state } returns MutableStateFlow(SeriesState(series = DataLoadingState.Success(series)))
            every { position } returns MutableStateFlow(SeriesOverviewPosition(0, 0))
            every { playTarget } returns MutableStateFlow(null)
            every { allEpisodes } returns MutableStateFlow(emptyList())
            every { shows } returns shown
            every { iptvPosition } returns IptvSeasonPosition(1, null)
            every { returnToEpisodes } returns onEpisodes
            every { returnToEpisodes = any() } answers { back += firstArg<Boolean>() }
            every { navigateTo(any()) } answers { went += firstArg<Destination>() }
        }
    }

    @Composable
    private fun Page(vm: SeriesViewModel) =
        SeriesDetails(prefs, Destination.MediaItem(series.id, BaseItemKind.SERIES), viewModel = vm, playlistViewModel = playlists, jellytipViewModel = mockk(relaxed = true))

    private fun started(ms: Long) = listOf<Destination>(Destination.JellytipIptvPlay(title = "Tidewater \u00B7 Slack Tide", seriesId = copy, episodeId = episode, resumeMs = ms))

    @Test
    fun `the series page's Play starts an IPTV episode at its place now, and the page shows it after Back`() {
        val vm = seriesPage(onEpisodes = false)
        IptvFilmStart.read = { id, ep -> IptvFilmStart.Place(360_000L).takeIf { id == copy && ep == episode } }
        var open by mutableStateOf(true)
        show { if (open) Page(vm) }
        ok("Play S1 E1")
        assertEquals("not the page's 0:00", started(360_000L), went)
        assertTrue("Back lands on the episodes", back.last())
        assertEquals("the first time, the cached copy will do", emptyList<Boolean>(), asked.filter { it })

        // The page is not there while the player is
        open = false
        Snapshot.sendApplyNotifications()
        advance(500)
        assertEquals(0, compose.onAllNodes(hasText("Play S1 E1")).fetchSemanticsNodes().size)
        open = true
        Snapshot.sendApplyNotifications()
        advance(1_500)
        assertTrue("asked again after Back", asked.last())
        button("Resume S1 E1").assertExists()
    }

    @Test
    fun `an IPTV episode's tile starts at its place now, and he stays on the page when it can't be read`() {
        val vm = seriesPage(onEpisodes = true)
        var place: IptvFilmStart.Place? = null
        IptvFilmStart.read = { _, _ -> place }
        show { Page(vm) }
        back.clear()

        fun tile() {
            compose.onNodeWithTag("jellytip-episode-tile-1").performSemanticsAction(SemanticsActions.OnClick)
            advance(500)
        }
        tile()
        assertEquals(emptyList<Destination>(), went)
        assertEquals("nothing to come back from", emptyList<Boolean>(), back)
        assertEquals(IptvFilmStart.UNREADABLE, ShadowToast.getTextOfLatestToast())

        place = IptvFilmStart.Place(360_000L)
        tile()
        assertEquals(started(360_000L), went)
        assertTrue(back.last())
    }
}
