package com.github.damontecres.wholphin.jellytip.playback

import android.content.Context
import androidx.media3.common.Player
import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.data.model.Playlist
import com.github.damontecres.wholphin.data.model.SeriesTrackChoiceType
import com.github.damontecres.wholphin.jellytip.iptv.IptvFilmStart
import com.github.damontecres.wholphin.jellytip.iptv.NextEpisode
import com.github.damontecres.wholphin.jellytip.iptv.NextEpisodeLoader
import com.github.damontecres.wholphin.jellytip.iptv.jellytipSkipToIptvNext
import com.github.damontecres.wholphin.jellytip.kids.JellytipKids
import com.github.damontecres.wholphin.preferences.AppPreferences
import com.github.damontecres.wholphin.preferences.UserPreferences
import com.github.damontecres.wholphin.preferences.updatePlaybackPreferences
import com.github.damontecres.wholphin.services.NavigationManager
import com.github.damontecres.wholphin.services.PlayerCreation
import com.github.damontecres.wholphin.services.PlayerFactory
import com.github.damontecres.wholphin.services.PlaylistCreationResult
import com.github.damontecres.wholphin.services.PlaylistCreator
import com.github.damontecres.wholphin.services.StreamChoiceService
import com.github.damontecres.wholphin.services.UserPreferencesService
import com.github.damontecres.wholphin.test.TestTracks
import com.github.damontecres.wholphin.test.episode
import com.github.damontecres.wholphin.test.movie
import com.github.damontecres.wholphin.ui.nav.Destination
import com.github.damontecres.wholphin.ui.playback.PlaybackViewModel
import com.github.damontecres.wholphin.ui.successResponse
import com.github.damontecres.wholphin.util.TrackActivityPlaybackListener
import com.github.damontecres.wholphin.util.WholphinDispatchers
import com.github.damontecres.wholphin.util.configure
import com.github.damontecres.wholphin.util.reset
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.hlsSegmentApi
import org.jellyfin.sdk.api.client.extensions.mediaInfoApi
import org.jellyfin.sdk.api.client.extensions.mediaSegmentsApi
import org.jellyfin.sdk.api.client.extensions.playStateApi
import org.jellyfin.sdk.api.client.extensions.sessionApi
import org.jellyfin.sdk.api.client.extensions.userLibraryApi
import org.jellyfin.sdk.api.client.extensions.videosApi
import org.jellyfin.sdk.api.operations.HlsSegmentApi
import org.jellyfin.sdk.api.operations.MediaInfoApi
import org.jellyfin.sdk.api.operations.MediaSegmentsApi
import org.jellyfin.sdk.api.operations.PlayStateApi
import org.jellyfin.sdk.api.operations.SessionApi
import org.jellyfin.sdk.api.operations.UserLibraryApi
import org.jellyfin.sdk.api.operations.VideosApi
import org.jellyfin.sdk.model.DeviceInfo
import org.jellyfin.sdk.model.UUID
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemDtoQueryResult
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.MediaSegmentDtoQueryResult
import org.jellyfin.sdk.model.api.PlaybackInfoResponse
import org.jellyfin.sdk.model.api.PlaybackProgressInfo
import org.jellyfin.sdk.model.api.PlaybackStartInfo
import org.jellyfin.sdk.model.api.PlaybackStopInfo
import org.jellyfin.sdk.model.api.SessionInfoDto
import org.jellyfin.sdk.model.api.UserItemDataDto
import org.jellyfin.sdk.model.api.UserPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Every way on to a library title starts it at its saved place, as the server has it at that moment, and never saves over a
 * place it could not read. Each test drives the real player and the listener it really got.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StartsAtSavedPlaceTest {
    private val dispatcher = StandardTestDispatcher()

    /** What Jellyfin was sent, in order. */
    private val sent = mutableListOf<String>()

    private val film = movie(name = "Night Harbour")
    private val film2 = movie(name = "Slack Water")
    private val show = UUID.randomUUID()
    private val e1 = episode(seriesId = show, name = "Tidewater 1")
    private val e2 = episode(seriesId = show, name = "Tidewater 2")
    private val e3 = episode(seriesId = show, name = "Tidewater 3")
    private val names = listOf(film, film2, e1, e2, e3).associate { it.id to it.name!! }

    private val playState =
        mockk<PlayStateApi> {
            coEvery { reportPlaybackStart(any()) } answers {
                sent += "start ${names[firstArg<PlaybackStartInfo>().itemId]}"
                successResponse(Unit)
            }
            coEvery { reportPlaybackProgress(any()) } answers {
                val p = firstArg<PlaybackProgressInfo>()
                sent += "progress ${names[p.itemId]} ${p.positionTicks!! / 10_000_000}"
                successResponse(Unit)
            }
            coEvery { reportPlaybackStopped(any()) } answers {
                val p = firstArg<PlaybackStopInfo>()
                sent += "stop ${names[p.itemId]} ${p.positionTicks!! / 10_000_000}"
                successResponse(Unit)
            }
            coEvery { pingPlaybackSession(any()) } answers {
                sent += "ping ${firstArg<String>()}"
                successResponse(Unit)
            }
        }
    private val hls =
        mockk<HlsSegmentApi> {
            coEvery { stopEncodingProcess(any(), any()) } answers {
                sent += "end transcode ${firstArg<String>()} ${secondArg<String>()}"
                successResponse(Unit)
            }
        }
    /** Where the player was told to start, in order; and where it is. */
    private val starts = mutableListOf<Long>()
    private var position = 600_000L

    /** What the server says now: a title's place in ms (0 = none, watched or almost finished); null = it does not answer. */
    private val places = mutableMapOf<UUID, Long?>()
    private var slow = 0L
    private var asked = 0
    private val nav = NavigationManager()
    private val realRead = IptvFilmStart.read
    private val listeners = mutableListOf<Player.Listener>()
    private val player =
        mockk<Player>(relaxed = true) {
            every { addListener(capture(listeners)) } returns Unit
            every { currentPosition } answers { position }
            every { setMediaItem(any(), any<Long>()) } answers { starts += maxOf(0L, secondArg<Long>()) }
            every { duration } returns 5_400_000L
            every { isPlaying } returns true
        }
    private val library = mockk<UserLibraryApi>()
    private val mediaInfo = mockk<MediaInfoApi>()
    private val videos = mockk<VideosApi>()
    private val segments = mockk<MediaSegmentsApi>()
    private val sessions = mockk<SessionApi>()
    private val api = mockk<ApiClient>(relaxed = true)
    private val playlists = mockk<PlaylistCreator>()
    private val choices = mockk<StreamChoiceService>(relaxed = true)
    private val direct =
        TestTracks
            .Builder()
            .addVideo()
            .addAudio()
            .buildMediaSourceInfo()

    @Before
    fun setUp() {
        WholphinDispatchers.configure(dispatcher)
        every { api.playStateApi } returns playState
        every { api.hlsSegmentApi } returns hls
        every { api.userLibraryApi } returns library
        every { api.mediaInfoApi } returns mediaInfo
        every { api.videosApi } returns videos
        every { api.mediaSegmentsApi } returns segments
        every { api.sessionApi } returns sessions
        every { api.deviceInfo } returns DeviceInfo("tv-1", "Test TV")
        every { api.createUrl(any(), any(), any(), any()) } returns "http://localhost/master.m3u8"
        // A transcode's details are asked for until the server has them
        val session = mockk<SessionInfoDto> { every { transcodingInfo } returns mockk(relaxed = true) }
        coEvery { sessions.getSessions(any(), any(), any()) } returns successResponse(listOf(session))
        coEvery { segments.getItemSegments(any(), any()) } returns successResponse(MediaSegmentDtoQueryResult(emptyList(), 0, 0))
        every {
            videos.getVideoStreamUrl(itemId = any(), mediaSourceId = any(), static = true, tag = any(), playSessionId = any())
        } returns "http://localhost/stream"
        listOf(film, film2, e1, e2, e3).forEach { item ->
            coEvery { library.getItem(item.id, any()) } coAnswers {
                asked++
                delay(slow)
                successResponse(item.at(if (item.id in places) checkNotNull(places[item.id]) { "no answer" } else 0L))
            }
        }
        coEvery { choices.chooseSource(any(), any()) } returns direct
        coEvery { choices.getSeriesTrackChoices(any<BaseItemDto>(), any<SeriesTrackChoiceType>()) } returns emptyList()
        coEvery { choices.chooseAudioStream(any(), any(), any(), any(), any()) } returns null
        coEvery { choices.chooseSubtitleStream(any(), any(), any(), any(), any(), any()) } returns null
        // An episode brings the ones after it; a film nothing
        coEvery { playlists.createFrom(any(), any(), any(), any(), any(), any()) } answers {
            val item = firstArg<BaseItemDto>()
            val all = listOf(e1, e2, e3)
            PlaylistCreationResult.Success(Playlist.fromMedia(all.dropWhile { it.id != item.id && item.id in all.map { e -> e.id } }.map { BaseItem(it.at(OLD)) }))
        }
        serverPlays(transcode = false)
    }

    @After
    fun tearDown() {
        JellytipKids.clear()
        IptvFilmStart.read = realRead
        WholphinDispatchers.reset()
    }

    private fun serverPlays(transcode: Boolean) {
        val source = if (transcode) direct.copy(supportsDirectPlay = false, supportsDirectStream = false, transcodingUrl = "/master.m3u8") else direct
        coEvery { mediaInfo.getPostedPlaybackInfo(any(), any()) } returns successResponse(PlaybackInfoResponse(mediaSources = listOf(source), playSessionId = "play-1"))
    }

    // ---- the library player ----

    private suspend fun TestScope.open(
        destination: Destination,
        cinema: Boolean = false,
    ): PlaybackViewModel {
        nav.backStack = mutableListOf(Destination.Home(), destination)
        val prefs = mockk<UserPreferencesService> { coEvery { getCurrent() } returns UserPreferences(AppPreferences.getDefaultInstance().updatePlaybackPreferences { cinemaMode = cinema }, null) }
        val factory =
            mockk<PlayerFactory> {
                coEvery { createVideoPlayer(any(), any()) } returns PlayerCreation(player)
                every { createMediaSession(any()) } returns mockk(relaxed = true)
            }
        val vm =
            PlaybackViewModel(
                context = mockk<Context>(relaxed = true),
                api = api,
                navigationManager = nav,
                playlistCreator = playlists,
                itemPlaybackDao = mockk(relaxed = true),
                serverRepository = mockk(relaxed = true) { every { currentUser } returns null },
                itemPlaybackRepository = mockk(relaxed = true),
                playerFactory = factory,
                datePlayedService = mockk(relaxed = true),
                deviceInfo = DeviceInfo("tv-1", "Test TV"),
                deviceProfileService = mockk(relaxed = true),
                refreshRateService = mockk(relaxed = true),
                streamChoiceService = choices,
                userPreferencesService = prefs,
                imageUrlService = mockk(relaxed = true),
                screensaverService = mockk(relaxed = true),
                musicService = mockk(relaxed = true),
                destination = destination,
            )
        // The taste-signal ticker is an endless 1 s loop: never started here (see PlaybackViewModelTests)
        vm.jellytipWatchJob = Job().also { it.cancel() }
        testScheduler.advanceUntilIdle()
        vm.initJob.join()
        return vm
    }

    private fun tracker() = listeners.last { it is TrackActivityPlaybackListener }

    /** The title starts, is paused and played on, and ends. */
    private fun TestScope.watch() {
        val t = tracker()
        t.onIsPlayingChanged(true)
        testScheduler.advanceUntilIdle()
        t.onIsPlayingChanged(false)
        testScheduler.advanceUntilIdle()
        t.onPlaybackStateChanged(Player.STATE_ENDED)
        testScheduler.advanceUntilIdle()
    }

    private fun TestScope.leave(vm: PlaybackViewModel) {
        vm.release()
        testScheduler.advanceUntilIdle()
    }

    private fun BaseItemDto.at(ms: Long) =
        copy(userData = UserItemDataDto(playbackPositionTicks = ms * 10_000, playCount = 0, isFavorite = false, played = false, key = "", itemId = id))

    private fun from(item: BaseItemDto) = Destination.Playback(item.id, 0L)

    private fun TestScope.go(press: () -> Unit) {
        press()
        testScheduler.advanceUntilIdle()
    }

    // ---- Next, Previous, the queue, the end ----

    @Test
    fun `the next episode starts at the place the server has now, not the list's old one`() {
        for (byHand in listOf(false, true)) {
            starts.clear()
            runTest(dispatcher) {
                val vm = open(from(e1))
                places[e2.id] = 2_400_000L // moved on another screen after this list was read
                go { vm.playNextUp(byHand) }
                assertEquals(e2.id, vm.itemId)
                assertEquals(listOf(0L, 2_400_000L), starts)
                leave(vm)
            }
        }
    }

    @Test
    fun `an episode he finished, or almost, starts at the beginning and does not run on into the next`() =
        runTest(dispatcher) {
            val vm = open(from(e1))
            places[e2.id] = 0L // the server's own rule: watched or almost finished = no place, whatever the old list says
            go { vm.playNextUp() }
            assertEquals(listOf(0L, 0L), starts)
            assertEquals(e2.id, vm.itemId)
            leave(vm)
        }

    @Test
    fun `Previous and the queue start at the saved place`() =
        runTest(dispatcher) {
            val vm = open(from(e1))
            places[e1.id] = 1_200_000L
            places[e3.id] = 1_800_000L
            go { vm.playItemInPlaylist(BaseItem(e3)) }
            go { vm.playPrevious() }
            go { vm.playPrevious() }
            assertEquals(listOf(0L, 1_800_000L, 0L, 1_200_000L), starts)
            leave(vm)
        }

    @Test
    fun `Previous to the episode that just ended starts it again, before the server knows it ended`() =
        runTest(dispatcher) {
            val vm = open(from(e1))
            places[e1.id] = 3_000_000L
            go { vm.onPlaybackStateChanged(Player.STATE_ENDED) }
            go { vm.playNextUp() }
            assertEquals("not the one just finished", e2.id, vm.itemId)
            go { vm.playPrevious() }
            assertEquals(listOf(0L, 0L, 0L), starts)
            leave(vm)
        }

    @Test
    fun `Play both, the second film starts at its saved place`() =
        runTest(dispatcher) {
            val vm = open(Destination.Playback(film.id, 0L, jellytipThenItemId = film2.id.toString()))
            places[film2.id] = 2_400_000L
            go { vm.playNextUp() }
            assertEquals(film2.id, vm.itemId)
            assertEquals(2_400_000L, starts.last())
            leave(vm)
        }

    // ---- while the place is read ----

    @Test
    fun `the current title plays on while the place is read, he sees which one is coming, and a second press is not a second title`() =
        runTest(dispatcher) {
            val vm = open(from(e1))
            slow = 1_000L
            places[e2.id] = 2_400_000L
            vm.playNextUp(byHand = true)
            advanceTimeBy(500)
            runCurrent()
            assertEquals(e1.id, vm.itemId)
            assertEquals(e2.name, vm.jellytipOpening.value)
            vm.playNextUp(byHand = true)
            vm.onPlaybackStateChanged(Player.STATE_ENDED)
            testScheduler.advanceUntilIdle()
            assertEquals(e2.id, vm.itemId)
            assertEquals(listOf(0L, 2_400_000L), starts)
            assertNull(vm.jellytipOpening.value)
            slow = 0L
            go { vm.playNextUp(byHand = true) }
            assertEquals("a later press works", e3.id, vm.itemId)
            leave(vm)
        }

    @Test
    fun `nothing starts when he leaves while the place is read`() =
        runTest(dispatcher) {
            val vm = open(from(e1))
            slow = 1_000L
            vm.playNextUp(byHand = true)
            advanceTimeBy(500)
            leave(vm)
            assertEquals(listOf(0L), starts)
        }

    @Test
    fun `the place is read in the last minute, so the next one starts without asking`() =
        runTest(dispatcher) {
            val vm = open(from(e1))
            places[e2.id] = 2_400_000L
            asked = 0
            val page = launch { vm.jellytipKeepNextReady() }
            runCurrent()
            assertEquals("not before the last minute", 0, asked)
            position = 5_350_000L
            advanceTimeBy(15_000)
            runCurrent()
            assertEquals(1, asked)
            page.cancel()
            slow = 60_000L
            vm.playNextUp()
            runCurrent()
            assertEquals(listOf(0L, 2_400_000L), starts)
            leave(vm)
        }

    @Test
    fun `a place read ahead is not used once it is old`() =
        runTest(dispatcher) {
            var now = 0L
            val ready = JellytipReadyPlace { now }
            ready.keep("a") { 5_000L }
            now = 20_000L
            assertEquals(5_000L, ready.get("a"))
            assertNull(ready.get("b"))
            now = 20_001L
            assertNull(ready.get("a"))
        }

    // ---- the place can't be read ----

    @Test
    fun `a place that never becomes known is never saved over, nor is the title marked watched`() =
        runTest(dispatcher) {
            val vm = open(from(e1))
            places[e2.id] = null
            go { vm.playNextUp() }
            assertEquals("it still plays", listOf(0L, 0L), starts)
            sent.clear()
            watch()
            leave(vm)
            assertEquals(emptyList<String>(), sent)
        }

    @Test
    fun `a slow place counts as not known after two seconds`() =
        runTest(dispatcher) {
            val vm = open(from(e1))
            slow = 60_000L
            places[e2.id] = 2_400_000L
            vm.playNextUp()
            advanceTimeBy(2_500)
            runCurrent()
            assertEquals(listOf(0L, 0L), starts)
            slow = 0L
            leave(vm)
        }

    @Test
    fun `once the place is known, saving starts when playback has passed it`() =
        runTest(dispatcher) {
            val vm = open(from(e1))
            places[e2.id] = null
            go { vm.playNextUp() }
            sent.clear()
            go { tracker().onIsPlayingChanged(true) }
            places[e2.id] = 2_400_000L
            go { tracker().onIsPlayingChanged(true) }
            assertEquals("10 minutes in, his place is at 40", emptyList<String>(), sent)
            position = 2_460_000L
            go { tracker().onIsPlayingChanged(true) }
            assertEquals(listOf("start ${e2.name}", "progress ${e2.name} 2460"), sent)
            leave(vm)
            assertEquals("stop ${e2.name} 2460", sent.last())
        }

    @Test
    fun `leaving before the place is passed saves nothing`() =
        runTest(dispatcher) {
            val vm = open(from(e1))
            places[e2.id] = null
            go { vm.playNextUp() }
            sent.clear()
            places[e2.id] = 2_400_000L
            go { tracker().onIsPlayingChanged(true) }
            leave(vm)
            assertEquals(emptyList<String>(), sent)
        }

    @Test
    fun `a title that turns out to have no place is saved from then on`() =
        runTest(dispatcher) {
            val vm = open(from(e1))
            places[e2.id] = null
            go { vm.playNextUp() }
            sent.clear()
            go { tracker().onIsPlayingChanged(true) }
            places[e2.id] = 0L
            go { tracker().onIsPlayingChanged(true) }
            assertEquals(listOf("start ${e2.name}", "progress ${e2.name} 600"), sent)
            leave(vm)
        }

    // ---- opening the player ----

    @Test
    fun `a start at the saved place reads it from the server`() =
        runTest(dispatcher) {
            places[film.id] = 2_400_000L
            val vm = open(Destination.Playback(BaseItem(film.at(OLD))))
            assertEquals(listOf(2_400_000L), starts)
            leave(vm)
        }

    @Test
    fun `Play from start stays at the beginning, also after the intros`() =
        runTest(dispatcher) {
            places[film.id] = 2_400_000L
            coEvery { library.getIntros(any(), any()) } returns successResponse(BaseItemDtoQueryResult(listOf(film2), 1, 0))
            coEvery { playlists.createFrom(any(), any(), any(), any(), any(), any()) } answers {
                PlaylistCreationResult.Success(Playlist.fromMedia(listOf(BaseItem(firstArg<BaseItemDto>()))))
            }
            val vm = open(from(film), cinema = true)
            assertEquals("the intro", film2.id, vm.itemId)
            go { vm.playNextUp() }
            assertEquals(film.id, vm.itemId)
            assertEquals(listOf(0L, 0L), starts)
            leave(vm)
        }

    @Test
    fun `Play all, Shuffle and a series start their first title at its saved place`() {
        val series = e1.copy(id = UUID.randomUUID(), type = BaseItemKind.SERIES)
        coEvery { library.getItem(series.id, any()) } returns successResponse(series)
        for (to in listOf(Destination.PlaybackList(series.id), Destination.PlaybackList(series.id, shuffle = true), Destination.Playback(BaseItem(series)))) {
            starts.clear()
            runTest(dispatcher) {
                val vm = open(to)
                assertEquals(e1.id, vm.itemId)
                assertEquals("$to", listOf(OLD), starts)
                leave(vm)
            }
        }
    }

    @Test
    fun `a film that can't be read opens its page, and nothing plays`() =
        runTest(dispatcher) {
            places[film.id] = null
            val to = Destination.Playback(film.id, 0L, placeOf = BaseItemKind.MOVIE)
            open(to)
            assertEquals(emptyList<Long>(), starts)
            assertEquals(listOf(Destination.Home(), Destination.MediaItem(film.id, BaseItemKind.MOVIE)), nav.backStack.toList())
        }

    @Test
    fun `a film that can't be read goes back to its page when he came from there`() {
        val to = Destination.Playback(film.id, 0L, placeOf = BaseItemKind.MOVIE)
        val page = Destination.MediaItem(film.id, BaseItemKind.MOVIE)
        nav.backStack = mutableListOf(Destination.Home(), page, to)
        assertTrue(JellytipStartPlace.openPageInstead(nav, to))
        assertEquals(listOf(Destination.Home(), page), nav.backStack.toList())
        assertFalse("Play from start never asked for a place", JellytipStartPlace.openPageInstead(nav, from(film)))
    }

    @Test
    fun `a list the server sent without places asks for its first title's, and does not save over one it can't read`() {
        coEvery { library.getItem(show, any()) } returns successResponse(e1.copy(id = show, type = BaseItemKind.SERIES))
        coEvery { playlists.createFrom(any(), any(), any(), any(), any(), any()) } returns PlaylistCreationResult.Success(Playlist.fromMedia(listOf(BaseItem(e1))))
        for ((place, expected) in listOf(2_400_000L to 2_400_000L, null to 0L)) {
            starts.clear()
            sent.clear()
            places[e1.id] = place
            runTest(dispatcher) {
                val vm = open(Destination.PlaybackList(show))
                assertEquals(listOf(expected), starts)
                watch()
                leave(vm)
                assertEquals(place == null, sent.isEmpty())
            }
        }
    }

    // ---- unchanged ----

    @Test
    fun `a channel asks for no place and starts the next episode at its beginning`() =
        runTest(dispatcher) {
            val vm = open(Destination.Playback(e1.id, 600_000L, channel = true))
            places[e2.id] = 2_400_000L
            asked = 0
            go { vm.playNextUp() }
            assertEquals(listOf(600_000L, 0L), starts)
            assertEquals(0, asked)
            leave(vm)
        }

    @Test
    fun `a kids profile is as it was`() =
        runTest(dispatcher) {
            JellytipKids.set(mockk<UserPolicy>(relaxed = true) { every { maxParentalRating } returns 7 })
            assertTrue(JellytipKids.active)
            val vm = open(Destination.Playback(e1.id, 600_000L))
            places[e2.id] = 2_400_000L
            places[e1.id] = 2_400_000L
            asked = 0
            go { vm.playNextUp() }
            vm.playPrevious()
            assertNull("no notice", vm.jellytipOpening.value)
            testScheduler.advanceUntilIdle()
            assertEquals(listOf(600_000L, 0L, 0L), starts)
            assertEquals(0, asked)
            leave(vm)
        }

    // ---- an IPTV episode next ----

    @Test
    fun `Next to an IPTV episode starts at its place now, once, and at the older one when it can't be read`() {
        val up =
            NextEpisodeLoader.UpNext(
                ep = NextEpisode.Ep(source = NextEpisode.Source.IPTV, id = "p1:e:3", season = 1, episode = 2, title = "Slack Tide"),
                seriesTitle = "Tidewater",
                iptvSeriesId = "p1:s:9",
                resumeMs = OLD,
            )
        for ((answer, expected) in listOf(IptvFilmStart.Place(1_500_000L) to 1_500_000L, null to OLD)) {
            runTest(dispatcher) {
                val vm = open(from(e1))
                IptvFilmStart.read = { _, _ ->
                    delay(500)
                    answer
                }
                vm.jellytipIptvPending = up
                assertTrue(vm.jellytipSkipToIptvNext())
                assertEquals(up.ep.title, vm.jellytipOpening.value)
                vm.playNextUp(byHand = true) // pressed again
                testScheduler.advanceUntilIdle()
                assertEquals(
                    listOf(Destination.Home(), Destination.JellytipIptvPlay(title = up.label, seriesId = "p1:s:9", episodeId = "p1:e:3", resumeMs = expected, placeUnsure = answer == null)),
                    nav.backStack.toList(),
                )
                assertEquals("no library episode started", e1.id, vm.itemId)
                leave(vm)
            }
        }
    }

    // ---- every caller ----

    /** A start written as 0:00 without asking for the saved place is one of these, or a new one that needs a decision. */
    @Test
    fun `only these screens start a title at 0-00 on purpose`() {
        val root = File("src/main/java/com/github/damontecres/wholphin")
        val found = sortedMapOf<String, Int>()
        root.walkTopDown().filter { it.extension == "kt" }.forEach { file ->
            val text = file.readText()
            Regex("""(Playback|JellytipIptvPlay)\(""").findAll(text).forEach { m ->
                var depth = 0
                val end = (m.range.last until text.length).first { i ->
                    if (text[i] == '(') depth++
                    if (text[i] == ')') depth--
                    depth == 0
                }
                val call = text.substring(m.range.first, end)
                val zero = Regex("""(,\s*0L?\s*(,|$)|(positionMs|resumeMs) = 0L?\b)""").containsMatchIn(call)
                if (zero && "placeOf" !in call) found.merge(file.name, 1, Int::plus)
            }
        }
        assertEquals(
            sortedMapOf(
                "BaseItem.kt" to 3, // a trailer or extra; live channels
                "ContextMenu.kt" to 1, // Play from start
                "DvrSchedule.kt" to 1, // a live channel
                "JellytipIptvVodUi.kt" to 2, // Play from start
                "SearchPage.kt" to 1, // a live channel
                "TrailerService.kt" to 1,
                "TvGuideGrid.kt" to 3, // live channels
            ).toMap(),
            found.toMap(),
        )
        val double = File(root, "jellytip/iptv/JellytipIptvVodUi.kt").readText()
        assertEquals("Play both asks for the place", 1, Regex("""playMovie\(fromStart = true""").findAll(double).count())
    }

    private companion object {
        /** What the list said when it was read. */
        const val OLD = 300_000L
    }
}
