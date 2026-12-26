package com.github.damontecres.wholphin.jellytip.channels

import android.content.Context
import androidx.media3.common.Player
import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.data.model.Playlist
import com.github.damontecres.wholphin.data.model.SeriesTrackChoiceType
import com.github.damontecres.wholphin.jellytip.home.HomeStaleSignal
import com.github.damontecres.wholphin.preferences.AppPreferences
import com.github.damontecres.wholphin.preferences.UserPreferences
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
import com.github.damontecres.wholphin.util.PlaybackItemState
import com.github.damontecres.wholphin.util.TrackActivityPlaybackListener
import com.github.damontecres.wholphin.util.WholphinDispatchers
import com.github.damontecres.wholphin.util.configure
import com.github.damontecres.wholphin.util.reset
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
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
import org.jellyfin.sdk.model.api.MediaSegmentDtoQueryResult
import org.jellyfin.sdk.model.api.PlayMethod
import org.jellyfin.sdk.model.api.PlaybackInfoResponse
import org.jellyfin.sdk.model.api.PlaybackProgressInfo
import org.jellyfin.sdk.model.api.PlaybackStartInfo
import org.jellyfin.sdk.model.api.PlaybackStopInfo
import org.jellyfin.sdk.model.api.SessionInfoDto
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A library film or episode My Channels shows: nothing about it goes into the person's Jellyfin history (a start report alone
 * counts a play and clears the watched mark). Everything he opens himself is reported as before. Each test drives the listener
 * the player really got, from the page's own destination.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LibraryChannelKeepsPlaceTest {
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
    private val listeners = mutableListOf<Player.Listener>()
    private val player =
        mockk<Player>(relaxed = true) {
            every { addListener(capture(listeners)) } returns Unit
            every { currentPosition } returns 600_000L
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
        listOf(film, film2, e1, e2, e3).forEach { coEvery { library.getItem(it.id, any()) } returns successResponse(it) }
        coEvery { choices.chooseSource(any(), any()) } returns direct
        coEvery { choices.getSeriesTrackChoices(any<BaseItemDto>(), any<SeriesTrackChoiceType>()) } returns emptyList()
        coEvery { choices.chooseAudioStream(any(), any(), any(), any(), any()) } returns null
        coEvery { choices.chooseSubtitleStream(any(), any(), any(), any(), any(), any()) } returns null
        // An episode brings the ones after it; a film nothing
        coEvery { playlists.createFrom(any(), any(), any(), any(), any(), any()) } answers {
            val item = firstArg<BaseItemDto>()
            val all = listOf(e1, e2, e3)
            PlaylistCreationResult.Success(Playlist.fromMedia(all.dropWhile { it.id != item.id }.map { BaseItem(it) }))
        }
        serverPlays(transcode = false)
    }

    @After
    fun tearDown() = WholphinDispatchers.reset()

    private fun serverPlays(transcode: Boolean) {
        val source = if (transcode) direct.copy(supportsDirectPlay = false, supportsDirectStream = false, transcodingUrl = "/master.m3u8") else direct
        coEvery { mediaInfo.getPostedPlaybackInfo(any(), any()) } returns successResponse(PlaybackInfoResponse(mediaSources = listOf(source), playSessionId = "play-1"))
    }

    // ---- My Channels, as the page opens it ----

    private fun hex(item: BaseItemDto) = item.id.toString().replace("-", "")

    private fun tuned(
        items: List<BaseItemDto>,
        fromStart: Boolean = false,
    ): Destination.Playback {
        val nav = mockk<NavigationManager>(relaxed = true)
        val went = mutableListOf<Destination>()
        every { nav.navigateTo(any(), any()) } answers { went += firstArg<Destination>() }
        val vm = JellytipMyChannelsViewModel(mockk(relaxed = true), mockk(relaxed = true), nav)
        val def = ChannelDef(id = "cinema", name = "Cinema", blurb = "", type = ChanType.MOVIE)
        val pool = items.map { ChanItem(id = hex(it), name = it.name!!, type = if (it.seriesId == null) "Movie" else "Episode", runTimeTicks = 54_000_000_000L) }
        val state = vm.javaClass.getDeclaredField("_state").apply { isAccessible = true }.get(vm)
        @Suppress("UNCHECKED_CAST")
        (state as MutableStateFlow<JellytipMyChannelsViewModel.State>).value =
            JellytipMyChannelsViewModel.State(loading = false, defs = listOf(def), pools = mapOf(def.id to pool))
        vm.tune(vm.rows(System.currentTimeMillis()).single(), fromStart)
        return went.single() as Destination.Playback
    }

    /** The channel's next slot is not a library title, so nothing is queued and the show's own next episode follows. */
    private fun tunedAlone(item: BaseItemDto) = tuned(listOf(item)).copy(jellytipThenItemId = null)

    // ---- the library player ----

    private suspend fun TestScope.open(destination: Destination): PlaybackViewModel {
        val prefs = mockk<UserPreferencesService> { coEvery { getCurrent() } returns UserPreferences(AppPreferences.getDefaultInstance(), null) }
        val factory =
            mockk<PlayerFactory> {
                coEvery { createVideoPlayer(any(), any()) } returns PlayerCreation(player)
                every { createMediaSession(any()) } returns mockk(relaxed = true)
            }
        val vm =
            PlaybackViewModel(
                context = mockk<Context>(relaxed = true),
                api = api,
                navigationManager = mockk(relaxed = true),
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

    private fun history(item: BaseItemDto) = listOf("start ${item.name}", "progress ${item.name} 600", "progress ${item.name} 5400", "stop ${item.name} 600")

    // ---- opened by the person: as before ----

    @Test
    fun `a film he opens is reported from start to stop`() =
        runTest(dispatcher) {
            val before = HomeStaleSignal.version
            val vm = open(Destination.Playback(film.id, 600_000L))
            watch()
            leave(vm)
            assertEquals(history(film), sent)
            assertNotEquals("Home reloads its rows", before, HomeStaleSignal.version)
        }

    @Test
    fun `a transcoded film he opens is reported, and the stop report ends the transcode`() =
        runTest(dispatcher) {
            serverPlays(transcode = true)
            val vm = open(Destination.Playback(film.id, 600_000L))
            watch()
            leave(vm)
            assertEquals(history(film), sent)
        }

    @Test
    fun `an episode he opens and the next one are both reported`() =
        runTest(dispatcher) {
            val vm = open(Destination.Playback(e1.id, 600_000L))
            watch()
            vm.playNextUp()
            testScheduler.advanceUntilIdle()
            watch()
            leave(vm)
            assertEquals(history(e1) + history(e2), sent)
        }

    // ---- a channel ----

    @Test
    fun `My Channels says it is a channel, for a film and an episode, joined or from the start`() {
        for (fromStart in listOf(false, true)) {
            for (item in listOf(film, e1)) tuned(listOf(item), fromStart).let { assertTrue(it.itemId == item.id && it.channel) }
        }
    }

    @Test
    fun `a channel's film sends nothing at all`() =
        runTest(dispatcher) {
            val before = HomeStaleSignal.version
            val vm = open(tuned(listOf(film)))
            watch()
            leave(vm)
            assertEquals(emptyList<String>(), sent)
            assertEquals("nothing on Home changed", before, HomeStaleSignal.version)
        }

    @Test
    fun `a channel's transcode is kept running and ended, and nothing is reported`() =
        runTest(dispatcher) {
            serverPlays(transcode = true)
            val vm = open(tuned(listOf(film)))
            watch()
            leave(vm)
            assertEquals(listOf("ping play-1", "ping play-1", "end transcode tv-1 play-1"), sent)
        }

    @Test
    fun `a new stream of the same title is still the channel`() =
        runTest(dispatcher) {
            val vm = open(tuned(listOf(film)))
            watch()
            serverPlays(transcode = true)
            vm.changeStreams(item = BaseItem(film), sourceId = null, audioIndex = 1, subtitleIndex = null, positionMs = 600_000L, enableDirectPlay = false, enableDirectStream = false)
            testScheduler.advanceUntilIdle()
            watch()
            leave(vm)
            assertEquals(listOf("ping play-1", "ping play-1", "end transcode tv-1 play-1"), sent)
        }

    @Test
    fun `the episode that follows by itself on a channel is not reported`() =
        runTest(dispatcher) {
            val vm = open(tunedAlone(e1))
            watch()
            vm.playNextUp()
            testScheduler.advanceUntilIdle()
            assertEquals(e2.id, vm.itemId)
            watch()
            leave(vm)
            assertEquals(emptyList<String>(), sent)
        }

    @Test
    fun `an episode he picks on a channel is his, and so is what follows it`() =
        runTest(dispatcher) {
            val vm = open(tunedAlone(e1))
            watch()
            vm.playNextUp(byHand = true)
            testScheduler.advanceUntilIdle()
            watch()
            vm.playNextUp()
            testScheduler.advanceUntilIdle()
            watch()
            leave(vm)
            assertEquals(history(e2) + history(e3), sent)
        }

    @Test
    fun `an episode he picks from the queue of a channel is his`() =
        runTest(dispatcher) {
            val vm = open(tunedAlone(e1))
            watch()
            vm.playItemInPlaylist(BaseItem(e3))
            testScheduler.advanceUntilIdle()
            watch()
            leave(vm)
            assertEquals(history(e3), sent)
        }

    @Test
    fun `the film the channel queued is the channel's, also when he skips to it`() {
        for (byHand in listOf(false, true)) {
            runTest(dispatcher) {
                val to = tuned(listOf(film, film2))
                val vm = open(to)
                watch()
                vm.playNextUp(byHand)
                testScheduler.advanceUntilIdle()
                assertEquals(to.jellytipThenItemId, vm.itemId.toString())
                watch()
                leave(vm)
                assertEquals(emptyList<String>(), sent)
            }
        }
    }

    @Test
    fun `only a transcode with an id is ever ended`() {
        // Jellyfin ends every transcode of the device when the id is blank
        val id = film.id
        assertEquals("play-1", PlaybackItemState(id, PlayMethod.TRANSCODE, playSessionId = "play-1").transcodeSession())
        assertEquals("play-1", PlaybackItemState(id, PlayMethod.DIRECT_STREAM, playSessionId = "play-1").transcodeSession())
        assertNull(PlaybackItemState(id, PlayMethod.DIRECT_PLAY, playSessionId = "play-1").transcodeSession())
        assertNull(PlaybackItemState(id, PlayMethod.TRANSCODE, playSessionId = "").transcodeSession())
        assertNull(PlaybackItemState(id, PlayMethod.TRANSCODE).transcodeSession())
    }

    // ---- the channel's own place (this TV only) ----

    @Test
    fun `leaving a film on a channel keeps the channel's place, its end clears it, and nothing is reported`() =
        runTest(dispatcher) {
            val vm = open(tuned(listOf(film)))
            tracker().onIsPlayingChanged(true)
            testScheduler.advanceUntilIdle()
            org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMinutes(2))
            leave(vm)
            val kept = JellytipChannelPlaces.of("", "cinema")!!
            assertEquals(hex(film) to 600_000L, kept.itemId to kept.posMs)
            assertEquals(film.name, kept.item?.name)
            val again = open(tuned(listOf(film)))
            watch()
            assertEquals(null, JellytipChannelPlaces.of("", "cinema"))
            leave(again)
            assertEquals(emptyList<String>(), sent)
        }
}
