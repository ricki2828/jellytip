package com.github.damontecres.wholphin.jellytip.iptv

import com.github.damontecres.wholphin.jellytip.debug.JellytipNavGate
import com.github.damontecres.wholphin.services.NavigationManager
import com.github.damontecres.wholphin.test.episode
import com.github.damontecres.wholphin.ui.nav.Destination
import com.github.damontecres.wholphin.ui.successResponse
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.tvShowsApi
import org.jellyfin.sdk.api.operations.TvShowsApi
import org.jellyfin.sdk.model.UUID
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemDtoQueryResult
import org.jellyfin.sdk.model.api.UserItemDataDto
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** IPTV Continue Watching, the episode is in the library too: that copy plays, at the further of the two places. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ContinueLibraryCopyTest {
    private val series = UUID.randomUUID()
    private val copy = episode(seriesId = series, name = "Slack Tide").copy(parentIndexNumber = 1, indexNumber = 2)
    private val nav = NavigationManager()
    private val shows = mockk<TvShowsApi>()
    private val api = mockk<ApiClient> { every { tvShowsApi } returns shows }
    private val entry =
        IptvResume(
            kind = "episode",
            id = "p1:e:3",
            seriesId = "p1:s:9",
            title = "Slack Tide",
            seriesTitle = "Tidewater",
            season = 1,
            episode = 2,
            pos = 300.0,
            dur = 3_000.0,
            at = 0L,
            poster = null,
            backdrop = null,
            tech = emptyList(),
            seriesSources = listOf(IptvSource("library", series.toString())),
        )

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun opened(library: BaseItemDto): Destination {
        nav.backStack = mutableListOf(Destination.Home())
        coEvery {
            shows.getEpisodes(seriesId = series, season = any(), isMissing = any(), enableUserData = any(), limit = any())
        } returns successResponse(BaseItemDtoQueryResult(listOf(library), 1, 0))
        JellytipNavGate.markOk()
        JellytipIptvVodViewModel(mockk(relaxed = true), nav, api, mockk(relaxed = true), mockk(relaxed = true)).openResume(entry)
        return nav.backStack.last()
    }

    private fun at(ms: Long) = copy.copy(userData = UserItemDataDto(playbackPositionTicks = ms * 10_000, playCount = 0, isFavorite = false, played = false, key = "", itemId = copy.id))

    @Test
    fun `neither copy is moved back`() {
        for ((library, expected) in listOf(2_400_000L to 2_400_000L, 60_000L to 300_000L, 0L to 300_000L)) {
            val play = opened(at(library)) as Destination.Playback
            assertEquals(copy.id, play.itemId)
            assertEquals("library copy at $library", expected, play.positionMs)
        }
    }

    @Test
    fun `without the library copy's place the IPTV copy plays`() {
        val play = opened(copy.copy(userData = null)) as Destination.JellytipIptvPlay
        assertEquals(entry.id, play.episodeId)
        assertEquals(300_000L, play.resumeMs)
    }
}
