package com.github.damontecres.wholphin.jellytip.playback

import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.data.model.Playlist
import com.github.damontecres.wholphin.data.model.SeriesTrackChoiceType
import com.github.damontecres.wholphin.jellytip.channels.ChannelNext
import com.github.damontecres.wholphin.jellytip.iptv.IptvFilmStart
import com.github.damontecres.wholphin.jellytip.iptv.NextEpisode
import com.github.damontecres.wholphin.jellytip.iptv.NextEpisodeLoader
import com.github.damontecres.wholphin.jellytip.iptv.jellytipPlayIptvNext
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
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast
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

    /** How long the server takes to say how a title is played, and whether it answers at all. */
    private var slowInfo = 0L
    private var infoFails = false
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
        coEvery { mediaInfo.getPostedPlaybackInfo(any(), any()) } coAnswers {
            delay(slowInfo)
            check(!infoFails) { "no answer" }
            successResponse(PlaybackInfoResponse(mediaSources = listOf(source), playSessionId = "play-1"))
        }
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
                context = RuntimeEnvironment.getApplication(), // a mock makes every toast throw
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
            assertEquals(5_000L, ready.take("a"))
            assertNull("good for one start", ready.take("a"))
            ready.keep("a") { 5_000L }
            assertNull(ready.take("b"))
            ready.keep("a") { 5_000L }
            now = 40_001L
            assertNull(ready.take("a"))
            ready.keep("a") {
                ready.take("a") // the title starts while its place is still being read
                5_000L
            }
            assertNull(ready.take("a"))
        }

    @Test
    fun `a place read ahead is used once, he may have watched on since`() =
        runTest(dispatcher) {
            val vm = open(from(e1))
            vm.jellytipReady.keep(e2.id.toString()) { 0L }
            go { vm.playNextUp() }
            places[e2.id] = 2_400_000L // he went on to 40 minutes, back to the one before, and Next again
            go { vm.playPrevious() }
            go { vm.playNextUp() }
            assertEquals(listOf(0L, 0L, 0L, 2_400_000L), starts)
            leave(vm)
        }

    // ---- the end of a title ----

    @Test
    fun `a title that ends while the next one is being opened does not count as the next one's end`() =
        runTest(dispatcher) {
            val vm = open(from(e1))
            places[e2.id] = 1_200_000L
            slowInfo = 1_000L
            vm.playNextUp(byHand = true)
            advanceTimeBy(500)
            runCurrent()
            assertEquals("the next one is being opened", e2.id, vm.itemId)
            assertEquals("and the first is still on screen", 1, starts.size)
            vm.onPlaybackStateChanged(Player.STATE_ENDED)
            testScheduler.advanceUntilIdle()
            assertEquals(listOf(0L, 1_200_000L), starts)
            slowInfo = 0L
            places[e2.id] = 1_500_000L // he watched on
            places[e1.id] = 900_000L // the server doesn't know yet that this one ended
            go { vm.playNextUp(byHand = true) }
            go { vm.playPrevious() }
            assertEquals(e2.id, vm.itemId)
            assertEquals(1_500_000L, starts.last())
            go { vm.playPrevious() }
            assertEquals("the one that did end starts again", 0L, starts.last())
            leave(vm)
        }

    @Test
    fun `a title he went back in after its end starts at its place when he returns to it`() =
        runTest(dispatcher) {
            val vm = open(from(e1))
            go { vm.onPlaybackStateChanged(Player.STATE_ENDED) }
            go { vm.onPlaybackStateChanged(Player.STATE_READY) } // back to 10:00, and watched on
            places[e1.id] = 1_200_000L
            go { vm.playNextUp(byHand = true) }
            go { vm.playPrevious() }
            assertEquals(e1.id, vm.itemId)
            assertEquals(1_200_000L, starts.last())
            leave(vm)
        }

    @Test
    fun `a title that ended on a channel keeps his own place`() =
        runTest(dispatcher) {
            places[e1.id] = 2_400_000L
            val vm = open(Destination.Playback(e1.id, 600_000L, channel = true))
            go { vm.onPlaybackStateChanged(Player.STATE_ENDED) }
            go { vm.playNextUp(byHand = true) } // OK on the card: his own viewing from here
            go { vm.playPrevious() }
            assertEquals(e1.id, vm.itemId)
            assertEquals(2_400_000L, starts.last())
            leave(vm)
        }

    @Test
    fun `when Next fails after the title ended, the player is left, not frozen on the last picture`() {
        for (unreachable in listOf(true, false)) {
            starts.clear()
            runTest(dispatcher) {
                val vm = open(from(e2))
                slow = 1_000L
                infoFails = unreachable
                coEvery { choices.chooseSource(match { it.id == e3.id }, any()) } returns direct.takeIf { unreachable }
                vm.playNextUp(byHand = true)
                advanceTimeBy(500)
                runCurrent()
                vm.onPlaybackStateChanged(Player.STATE_ENDED)
                assertEquals(2, nav.backStack.size)
                testScheduler.advanceUntilIdle()
                assertEquals("unreachable=$unreachable", listOf<Destination>(Destination.Home()), nav.backStack.toList())
                assertEquals("skipped, not failed", !unreachable, ShadowToast.getTextOfLatestToast()?.startsWith("Item has no media sources") == true)
                assertFalse(vm.jellytipMoving)
                assertEquals("the next one never played", 1, starts.size)
                slow = 0L
                infoFails = false
                leave(vm)
            }
        }
    }

    @Test
    fun `when the title has ended and the next one can't be opened, the player is left`() {
        for (unreachable in listOf(true, false)) {
            starts.clear()
            runTest(dispatcher) {
                val vm = open(from(e2))
                go { vm.onPlaybackStateChanged(Player.STATE_ENDED) }
                assertEquals("its card is up", e3.id, vm.state.value.nextUp?.id)
                go { vm.playPreviousAtTheFirst() }
                infoFails = unreachable
                coEvery { choices.chooseSource(match { it.id == e3.id }, any()) } returns direct.takeIf { unreachable }
                go { vm.playNextUp() } // the card's countdown ran out
                assertEquals("unreachable=$unreachable", listOf<Destination>(Destination.Home()), nav.backStack.toList())
                assertFalse(vm.jellytipMoving)
                infoFails = false
                leave(vm)
            }
        }
    }

    private fun unplayable(item: BaseItemDto) = coEvery { choices.chooseSource(match { it.id == item.id }, any()) } returns null

    @Test
    fun `when the title ends while the last one of the queue is being opened, and that one can't be played, the player is left`() =
        runTest(dispatcher) {
            val vm = open(from(e2))
            unplayable(e3)
            slow = 1_000 // its place is being read
            vm.playItemInPlaylist(BaseItem(e3))
            testScheduler.advanceTimeBy(500)
            assertTrue(vm.jellytipMoving)
            vm.onPlaybackStateChanged(Player.STATE_ENDED)
            testScheduler.advanceUntilIdle()
            assertEquals(listOf<Destination>(Destination.Home()), nav.backStack.toList())
            assertFalse(vm.jellytipMoving)
            leave(vm)
        }

    @Test
    fun `an unplayable pick from the queue in the middle of a title doesn't close the player, and the one after it is next`() {
        for (last in listOf(true, false)) {
            starts.clear()
            runTest(dispatcher) {
                val pick = if (last) e3 else e2
                val vm = open(from(e1))
                unplayable(pick)
                go { vm.playItemInPlaylist(BaseItem(pick)) }
                assertEquals("still in the player", 2, nav.backStack.size)
                assertEquals("last=$last", if (last) 1 else 2, starts.size)
                if (!last) assertEquals(e3.id, vm.itemId)
                assertFalse(vm.jellytipMoving)
                coEvery { choices.chooseSource(any(), any()) } returns direct
                leave(vm)
            }
        }
    }

    /** Nothing before it: the press does nothing, also at the end of the title. */
    private fun PlaybackViewModel.playPreviousAtTheFirst() {
        assertFalse(state.value.hasPrevious)
        playPrevious()
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals("still in the player", 2, nav.backStack.size)
    }

    @Test
    fun `when Next fails in the middle of a title, it plays on`() =
        runTest(dispatcher) {
            val vm = open(from(e2))
            go { vm.onPlaybackStateChanged(Player.STATE_ENDED) }
            go { vm.onPlaybackStateChanged(Player.STATE_READY) } // he went back in it
            infoFails = true
            go { vm.playNextUp(byHand = true) }
            assertEquals("still in the player", 2, nav.backStack.size)
            assertFalse(vm.jellytipMoving)
            infoFails = false
            leave(vm)
        }

    @Test
    fun `a title that is over as soon as it opens has ended itself`() =
        runTest(dispatcher) {
            val vm = open(from(e1))
            vm.playNextUp(byHand = true)
            advanceTimeBy(1_000)
            runCurrent()
            vm.onPlaybackStateChanged(Player.STATE_ENDED)
            advanceTimeBy(1_000)
            runCurrent()
            assertEquals("the one after it is offered", e3.id, vm.state.value.nextUp?.id)
            leave(vm)
        }

    // ---- presses until it plays ----

    @Test
    fun `an Error while the next title is opened does not block the keys`() =
        runTest(dispatcher) {
            val vm = open(from(e1))
            coEvery { choices.chooseSource(match { it.id == e2.id }, any()) } throws NoClassDefFoundError("no such library")
            go { vm.playNextUp(byHand = true) }
            assertFalse(vm.jellytipMoving)
            assertNull(vm.jellytipOpening.value)
            leave(vm)
        }

    @Test
    fun `presses count again once the title is ready to play, or after five seconds`() {
        for (ready in listOf(true, false)) {
            starts.clear()
            runTest(dispatcher) {
                val vm = open(from(e1))
                vm.playNextUp(byHand = true)
                advanceTimeBy(1_000)
                runCurrent()
                assertEquals("loaded, not playing yet", 2, starts.size)
                assertEquals(e2.name, vm.jellytipOpening.value)
                vm.playNextUp(byHand = true)
                advanceTimeBy(1_000)
                runCurrent()
                assertEquals("not a second title", e2.id, vm.itemId)
                if (ready) vm.onPlaybackStateChanged(Player.STATE_READY) else advanceTimeBy(3_100)
                runCurrent()
                assertNull(vm.jellytipOpening.value)
                vm.playNextUp(byHand = true)
                advanceTimeBy(1_000)
                runCurrent()
                assertEquals("ready=$ready", e3.id, vm.itemId)
                // The timer of the one before (still running after a quick start) must not let go of this one
                advanceTimeBy(2_500)
                runCurrent()
                assertTrue(vm.jellytipMoving)
                leave(vm)
            }
        }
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

    /** What was sent about the title itself; keeping the server's stream alive and closing it is not that. */
    private fun written() = sent.filter { !it.startsWith("ping") && !it.startsWith("end transcode") }

    @Test
    fun `not saved stays not saved after another audio track or quality`() =
        runTest(dispatcher) {
            val vm = open(from(e1))
            places[e2.id] = null
            go { vm.playNextUp() }
            sent.clear()
            val before = tracker()
            serverPlays(transcode = true)
            vm.changeStreams(item = BaseItem(e2), sourceId = null, audioIndex = 1, subtitleIndex = null, positionMs = 600_000L, enableDirectPlay = false)
            assertTrue("a new reporter", tracker() !== before)
            watch()
            leave(vm)
            assertEquals(emptyList<String>(), written())
            assertTrue("$sent", "ping play-1" in sent)
        }

    @Test
    fun `not saved stays not saved when the player falls back to a transcode`() =
        runTest(dispatcher) {
            val vm = open(from(e1))
            places[e2.id] = null
            go { vm.playNextUp() }
            sent.clear()
            val before = tracker()
            serverPlays(transcode = true)
            go { vm.onPlayerError(mockk<PlaybackException>(relaxed = true)) }
            assertTrue("a new reporter", tracker() !== before)
            assertEquals("goes on where it was", 600_000L, starts.last())
            watch()
            leave(vm)
            assertEquals(emptyList<String>(), written())
            assertTrue("$sent", "ping play-1" in sent)
            assertEquals("end transcode tv-1 play-1", sent.last())
        }

    @Test
    fun `nothing is reported when he leaves while the place is asked for`() =
        runTest(dispatcher) {
            val vm = open(from(e1))
            places[e2.id] = null
            go { vm.playNextUp() }
            sent.clear()
            places[e2.id] = 0L
            slow = 1_000L
            tracker().onIsPlayingChanged(true)
            advanceTimeBy(500)
            runCurrent()
            leave(vm)
            assertEquals(emptyList<String>(), sent)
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
    fun `intros don't make an unread place count as the beginning`() {
        coEvery { library.getItem(show, any()) } returns successResponse(e1.copy(id = show, type = BaseItemKind.SERIES))
        coEvery { library.getIntros(any(), any()) } returns successResponse(BaseItemDtoQueryResult(listOf(film2), 1, 0))
        coEvery { playlists.createFrom(any(), any(), any(), any(), any(), any()) } returns PlaylistCreationResult.Success(Playlist.fromMedia(listOf(BaseItem(e1))))
        for (later in listOf(2_400_000L, null)) {
            starts.clear()
            places[e1.id] = null
            runTest(dispatcher) {
                val vm = open(Destination.PlaybackList(show), cinema = true)
                assertEquals("the intro", film2.id, vm.itemId)
                places[e1.id] = later
                go { vm.playNextUp() }
                assertEquals(e1.id, vm.itemId)
                assertEquals(listOf(0L, later ?: 0L), starts)
                sent.clear()
                watch()
                leave(vm)
                assertEquals("saved only when the place was read", later == null, sent.isEmpty())
            }
        }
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

    private val up =
        NextEpisodeLoader.UpNext(
            ep = NextEpisode.Ep(source = NextEpisode.Source.IPTV, id = "p1:e:3", season = 1, episode = 2, title = "Slack Tide"),
            seriesTitle = "Tidewater",
            iptvSeriesId = "p1:s:9",
            resumeMs = OLD,
        )

    @Test
    fun `the end card's IPTV episode starts at its place now, he sees it is opening, and at the older one when it can't be read`() {
        for ((answer, expected) in listOf(IptvFilmStart.Place(1_500_000L) to 1_500_000L, null to OLD)) {
            runTest(dispatcher) {
                val vm = open(from(e1))
                IptvFilmStart.read = { _, _ ->
                    delay(1_000)
                    answer
                }
                vm.jellytipIptvPending = up
                go { vm.onPlaybackStateChanged(Player.STATE_ENDED) }
                assertEquals("the card is up", up, vm.jellytipIptvNext.value)
                vm.jellytipPlayIptvNext(up, "card ok")
                advanceTimeBy(500)
                runCurrent()
                assertEquals(up.ep.title, vm.jellytipOpening.value)
                assertEquals("the card stays meanwhile", up, vm.jellytipIptvNext.value)
                testScheduler.advanceUntilIdle()
                assertNull(vm.jellytipOpening.value)
                assertEquals(
                    listOf(Destination.Home(), Destination.JellytipIptvPlay(title = up.label, seriesId = "p1:s:9", episodeId = "p1:e:3", resumeMs = expected, placeUnsure = answer == null)),
                    nav.backStack.toList(),
                )
                leave(vm)
            }
        }
    }

    @Test
    fun `on a channel the IPTV episode that follows by itself is still the channel's, one he picks is his`() {
        for ((how, expected) in listOf(
            ChannelNext.BY_ITSELF to Destination.JellytipIptvPlay(title = up.label, seriesId = "p1:s:9", episodeId = "p1:e:3", resumeMs = 0L, channel = true),
            "card ok" to Destination.JellytipIptvPlay(title = up.label, seriesId = "p1:s:9", episodeId = "p1:e:3", resumeMs = 1_500_000L),
        )) {
            runTest(dispatcher) {
                val vm = open(Destination.Playback(e1.id, 600_000L, channel = true))
                IptvFilmStart.read = { _, _ -> IptvFilmStart.Place(1_500_000L) }
                vm.jellytipIptvPending = up
                go { vm.onPlaybackStateChanged(Player.STATE_ENDED) }
                vm.jellytipPlayIptvNext(up, how)
                testScheduler.advanceUntilIdle()
                assertEquals(how, listOf(Destination.Home(), expected), nav.backStack.toList())
                leave(vm)
            }
        }
    }

    @Test
    fun `Next to an IPTV episode starts at its place now, once, and at the older one when it can't be read`() {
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

    /** A start at 0:00 without asking for the saved place is one of these, or a new one that needs a decision. */
    @Test
    fun `only these screens start a title at 0-00 on purpose, or when their page has no place for it`() {
        val root = File("src/main/java/com/github/damontecres/wholphin")
        val fixed = sortedMapOf<String, Int>()
        val fallback = sortedMapOf<String, Int>()
        root.walkTopDown().filter { it.extension == "kt" }.forEach { file ->
            val text = file.readText()
            Regex("""Destination\s*\.(Playback|JellytipIptvPlay)\(""").findAll(text).forEach { m ->
                val call = text.substring(m.range.last + 1, closing(text, m.range.last))
                if ("placeOf" !in call) {
                    when {
                        Regex("""(,\s*0L?\s*(,|$)|(positionMs|resumeMs) = 0L?\b)""").containsMatchIn(call) -> fixed.merge(file.name, 1, Int::plus)
                        fallsBackToZero(call, text.substring(0, m.range.first)) -> fallback.merge(file.name, 1, Int::plus)
                    }
                }
            }
        }
        assertEquals(
            sortedMapOf(
                "BaseItem.kt" to 3, // a trailer or extra; live channels
                "ChannelNext.kt" to 1, // My Channels goes on by itself: nothing is saved
                "ContextMenu.kt" to 1, // Play from start
                "DvrSchedule.kt" to 1, // a live channel
                "JellytipIptvResume.kt" to 3, // Start from beginning
                "JellytipIptvVodUi.kt" to 4, // Play from start
                "SearchPage.kt" to 1, // a live channel
                "TrailerService.kt" to 1,
                "TvGuideGrid.kt" to 3, // live channels
            ).toMap(),
            fixed.toMap(),
        )
        // Pages and lists that were loaded with the title's own place: 0 there means it has none
        assertEquals(
            sortedMapOf(
                "JellytipSearchPage.kt" to 2,
            ).toMap(),
            fallback.toMap(),
        )
        val double = File(root, "jellytip/iptv/JellytipIptvVodUi.kt").readText()
        assertEquals("Play both asks for the place", 1, Regex("""playMovie\(fromStart = true""").findAll(double).count())
    }

    /** A place a page or list was loaded with may be old: he may have watched on elsewhere while it was open. */
    @Test
    fun `only these screens start a library title at a place they bring themselves`() {
        val brings = sortedMapOf<String, Int>()
        File("src/main/java/com/github/damontecres/wholphin").walkTopDown().filter { it.extension == "kt" }.forEach { file ->
            val text = file.readText()
            Regex("""Destination\s*\.Playback\(""").findAll(text).forEach { m ->
                val call = text.substring(m.range.last + 1, closing(text, m.range.last)).trim().trimEnd(',')
                val atZero = Regex("""(,\s*0L?\s*(,|$)|positionMs = 0L?\b)""").containsMatchIn(call)
                if ("," in call && "placeOf" !in call && !atZero) brings.merge(file.name, 1, Int::plus)
            }
        }
        assertEquals(
            sortedMapOf(
                "JellytipIptvPlayPage.kt" to 1, // the place reached in the stream that just failed
                "JellytipIptvVodUi.kt" to 1, // the further place of two, just read
                "JellytipJourneysV1Page.kt" to 1, // just read
                "JellytipMyChannelsPage.kt" to 1, // the channel's clock
                "JellytipSearchPage.kt" to 2,
                "KidsShell.kt" to 4,
                "MovieDetails.kt" to 1, // a chapter
            ).toMap(),
            brings.toMap(),
        )
    }

    /** The same for IPTV titles, whose player saves over the place too. */
    @Test
    fun `only these screens start an IPTV title at a place they bring themselves`() {
        val brings = sortedMapOf<String, Int>()
        File("src/main/java/com/github/damontecres/wholphin").walkTopDown().filter { it.extension == "kt" }.forEach { file ->
            val text = file.readText()
            Regex("""Destination\s*\.JellytipIptvPlay\(""").findAll(text).forEach { m ->
                val call = text.substring(m.range.last + 1, closing(text, m.range.last))
                val place = Regex("""resumeMs = ([^,]+)""").find(call)?.groupValues?.get(1)?.trim()
                if (place != null && place != "0L") brings.merge(file.name, 1, Int::plus)
            }
        }
        assertEquals(
            sortedMapOf(
                // Just read
                "JellytipIptvFilmStart.kt" to 3,
                "IntentService.kt" to 3, // another app's resume link: read for the person signed in, or nothing plays
                "ChannelNext.kt" to 1, // the next episode, for both players: see its callers below
                "JellytipJourneysV1Page.kt" to 1,
                "JellytipSearchPage.kt" to 2,
                "JellytipSpecialsUi.kt" to 1,
                // The channel's clock
                "JellytipMyChannelsPage.kt" to 2,
            ).toMap(),
            brings.toMap(),
        )
    }

    /** [ChannelNext.iptv] takes the place it is given: each of these callers has just read it. */
    @Test
    fun `only these screens open the next episode through the channel rule`() {
        val calls = sortedMapOf<String, Int>()
        File("src/main/java/com/github/damontecres/wholphin").walkTopDown().filter { it.extension == "kt" }.forEach { file ->
            val n = Regex("""ChannelNext\s*\.iptv\(""").findAll(file.readText()).count()
            if (n > 0) calls[file.name] = n
        }
        assertEquals(sortedMapOf("JellytipIptvPlayPage.kt" to 1, "JellytipLibraryNextIptv.kt" to 2).toMap(), calls.toMap())
    }

    /** Where the bracket at [open] closes. */
    private fun closing(
        text: String,
        open: Int,
    ): Int {
        var depth = 0
        return (open until text.length).first { i ->
            if (text[i] == '(') depth++
            if (text[i] == ')') depth--
            depth == 0
        }
    }

    /** The place in [call] is "x ?: 0", written there or in the variable it names (the last one of that name in [before]). */
    private fun fallsBackToZero(
        call: String,
        before: String,
    ): Boolean {
        val zero = Regex("""\?: 0L?\b""")
        if (zero.containsMatchIn(call)) return true
        val name = Regex("""(?:positionMs|resumeMs) = (\w+)\s*(?:,|$)""").find(call) ?: Regex("""^[^,=]*,\s*(\w+)\s*(?:,|$)""").find(call) ?: return false
        val at = Regex("""\b(?:val|var) ${name.groupValues[1]}\b[^=\n]*=""").findAll(before).lastOrNull() ?: return false
        val lines = before.substring(at.range.last + 1).lines()
        var depth = 0
        val value = StringBuilder()
        for ((i, line) in lines.withIndex()) {
            value.append(line).append('\n')
            depth += line.count { it in "([{" } - line.count { it in ")]}" }
            val next = lines.getOrNull(i + 1)?.trim().orEmpty()
            if (depth <= 0 && line.isNotBlank() && !next.startsWith("?:") && !next.startsWith(".") && !next.startsWith("?.")) break
        }
        return zero.containsMatchIn(value)
    }

    private companion object {
        /** What the list said when it was read. */
        const val OLD = 300_000L
    }
}
