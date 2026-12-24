package com.github.damontecres.wholphin.jellytip.iptv

import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.github.damontecres.wholphin.data.ServerRepository
import com.github.damontecres.wholphin.jellytip.debug.JellytipNavGate
import com.github.damontecres.wholphin.jellytip.kids.KidsKind
import com.github.damontecres.wholphin.jellytip.kids.KidsPlayer
import com.github.damontecres.wholphin.jellytip.kids.KidsTile
import com.github.damontecres.wholphin.jellytip.tonight.JellytipTonightViewModel
import com.github.damontecres.wholphin.jellytip.tonight.Tonight
import com.github.damontecres.wholphin.services.NavigationManager
import com.github.damontecres.wholphin.ui.nav.Destination
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

/**
 * A row or list says 10 min; he watched on to 40 min on another TV since. OK starts at 40 min (the server's place at the press),
 * and nothing starts when that can't be read: the player would save 10 min over 40.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RowsPlayFromThePlaceNowTest {
    private val nav = NavigationManager()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val realRead = IptvFilmStart.read
    private val realRecording = IptvFilmStart.readRecording
    private val now = 2_400_000L
    private val said = mutableListOf<String>()

    @Before
    fun setUp() {
        nav.backStack = mutableListOf(Destination.Home())
        place(IptvFilmStart.Place(now))
        ShadowToast.reset()
    }

    @After
    fun tearDown() {
        IptvFilmStart.moved()
        IptvFilmStart.read = realRead
        IptvFilmStart.readRecording = realRecording
    }

    private fun place(p: IptvFilmStart.Place?) {
        IptvFilmStart.read = { _, _ -> p }
        IptvFilmStart.readRecording = { p }
    }

    private fun entry(
        kind: String,
        pos: Double = 600.0,
    ) = IptvResume(
        kind = kind, id = "p1:x:3", seriesId = "p1:s:9".takeIf { kind == "episode" }, title = "Slack Tide", seriesTitle = null, season = null, episode = null,
        pos = pos, dur = 3_000.0, at = 0L, poster = null, backdrop = null, tech = emptyList(),
    )

    private val recording =
        IptvRecording(
            id = "0a1b2c3d4e5f", channelId = "p1:7", channel = "Harbour One", title = "Night Harbour", desc = null, start = 0L, stop = 3_000L, state = "done",
            bytes = 1L, error = null, watched = false, playable = true, positionSecs = 600.0, durationSecs = 3_000.0,
        )

    /** Presses, and returns what opened over Home (null = nothing). */
    private fun press(block: () -> Unit): Destination.JellytipIptvPlay? {
        nav.backStack = mutableListOf(Destination.Home())
        JellytipNavGate.markOk()
        block()
        shadowOf(Looper.getMainLooper()).idle()
        return nav.backStack.drop(1).singleOrNull() as Destination.JellytipIptvPlay?
    }

    private fun continueWatching(r: IptvResume) =
        press {
            JellytipIptvVodViewModel(mockk(relaxed = true), nav, mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true))
                .openResume(r) { said += "unreadable" }
        }

    private fun tonight(r: IptvResume) =
        press {
            // Nobody signed in: the page's own list stays empty
            val people = mockk<ServerRepository> { every { currentUser } returns null }
            JellytipTonightViewModel(mockk(relaxed = true), people, mockk(relaxed = true), nav, context)
                .play(Tonight.Cand("iptv:${r.key}", 0, r.title, null, "", "Resume", null, 0, iptv = r))
        }

    private fun homeRecording() = press { JellytipRecordingsHomeViewModel(mockk(relaxed = true), nav).play(recording) { said += "unreadable" } }

    private fun listRecording() =
        press {
            // No channels: the page's own guide stays empty
            val service = mockk<JellytipIptvService>(relaxed = true) { coEvery { groups() } returns null }
            JellytipLiveTvViewModel(service, mockk(relaxed = true), nav).playRecording(recording) { said += "unreadable" }
        }

    private fun kid(block: suspend KidsPlayer.() -> Unit) =
        press {
            val player = KidsPlayer(nav, mockk(relaxed = true), context)
            CoroutineScope(Dispatchers.Main).launch { player.block() }
        }

    private val kidsFilm = KidsTile("p1:x:3", "iptv", KidsKind.MOVIE, "Slack Tide", resumeMs = 600_000L)

    @Test
    fun `Continue Watching starts a film, an episode and a recording at the place now`() {
        for (kind in listOf("movie", "episode", "recording")) assertEquals(kind, now, continueWatching(entry(kind))?.resumeMs)
    }

    @Test
    fun `Continue Watching starts nothing when the place can't be read`() {
        place(null)
        for (kind in listOf("movie", "episode", "recording")) assertNull(kind, continueWatching(entry(kind)))
        assertEquals(List(3) { "unreadable" }, said)
    }

    @Test
    fun `an entry seconds in or near the end does not start over, a next episode does`() {
        place(IptvFilmStart.Place(0L, exactMs = 2_730_000L))
        assertEquals(2_730_000L, continueWatching(entry("movie"))?.resumeMs)
        assertEquals(0L, continueWatching(entry("episode", pos = 0.0))?.resumeMs)
    }

    @Test
    fun `Start from beginning is exactly 0`() {
        for (kind in listOf("movie", "episode", "recording")) assertEquals(kind, 0L, entry(kind).fromStart().resumeMs)
    }

    @Test
    fun `Pick for tonight starts at the place now, or says why not`() {
        assertEquals(now, tonight(entry("movie"))?.resumeMs)
        assertEquals(now, tonight(entry("episode"))?.resumeMs)
        place(null)
        assertNull(tonight(entry("movie")))
        assertEquals("Couldn't check where you stopped. Try again.", ShadowToast.getTextOfLatestToast())
    }

    @Test
    fun `a recording on Home starts at the place now, or not at all`() {
        assertEquals(now, homeRecording()?.resumeMs)
        place(null)
        assertNull(homeRecording())
        assertEquals(listOf("unreadable"), said)
    }

    @Test
    fun `a recording in the Live TV list starts at the place now, or not at all`() {
        assertEquals(now, listRecording()?.resumeMs)
        place(null)
        assertNull(listRecording())
        assertEquals(listOf("unreadable"), said)
    }

    @Test
    fun `a kid's film starts at the place now, from its tile and from the big Play`() {
        assertEquals(now, kid { open(kidsFilm) }?.resumeMs)
        assertEquals(now, kid { play(kidsFilm) }?.resumeMs)
        place(IptvFilmStart.Place(0L, exactMs = 2_730_000L))
        assertEquals("shown as in progress", 2_730_000L, kid { open(kidsFilm) }?.resumeMs)
    }

    @Test
    fun `a kid's film whose place can't be read says so and stays`() {
        place(null)
        assertNull(kid { open(kidsFilm) })
        assertEquals("Couldn't check where you stopped. Try again.", ShadowToast.getTextOfLatestToast())
    }

    /** Recorded from 1000 s on, planned for 180 min. Saved at [pos] min of [length], [at] min after the start. */
    private fun recordingPlace(
        pos: Int,
        length: Int,
        at: Int,
        endedAfter: Int? = null,
        played: Boolean = false,
    ): Long? {
        val times = """"start":1000,"stop":${1_000 + 180 * 60},"began":1000,"ended":${endedAfter?.let { 1_000 + it * 60 }}"""
        val progress = """{"position":${pos * 60},"duration":${length * 60},"played":$played,"at":${1_000 + at * 60}}"""
        val state = if (endedAfter == null) "recording" else "done"
        return IptvFilmStart.parseRecording(200, """{"recordings":[{"id":"r1","state":"$state",$times,"progress":$progress}]}""", "r1")?.ms?.div(60_000)
    }

    @Test
    fun `a recording stopped close to what was recorded so far is not finished`() {
        assertEquals("still running", 95L, recordingPlace(95, 100, at = 100))
        assertEquals("the server calls it played from 92 % on", 95L, recordingPlace(95, 100, at = 100, played = true))
        assertEquals("the whole recording is there now", 95L, recordingPlace(95, 100, at = 100, endedAfter = 180, played = true))
    }

    @Test
    fun `a recording watched to its end starts over`() {
        assertEquals("while it runs", 0L, recordingPlace(178, 179, at = 179, played = true))
        assertEquals("finished", 0L, recordingPlace(178, 180, at = 400, endedAfter = 180, played = true))
        assertEquals("ended early", 0L, recordingPlace(98, 100, at = 400, endedAfter = 100, played = true))
        assertEquals("the file has a gap: its own length counts", 0L, recordingPlace(118, 120, at = 400, endedAfter = 180, played = true))
    }

    @Test
    fun `a recording's place is read from the list's answer`() {
        fun read(
            progress: String,
            code: Int = 200,
        ) = IptvFilmStart.parseRecording(code, """{"space":{},"recordings":[{"id":"other","progress":null},{"id":"r1"$progress}]}""", "r1")
        assertEquals(IptvFilmStart.Place(900_000L), read(""","progress":{"position":900,"duration":2800,"played":false}"""))
        assertEquals("seconds in", IptvFilmStart.Place(12_000L), read(""","progress":{"position":12,"duration":2800,"played":false}"""))
        assertEquals("near the end", IptvFilmStart.Place(0L, 2_600_000L), read(""","progress":{"position":2600,"duration":2800,"played":false}"""))
        assertEquals("never played", IptvFilmStart.Place(0L), read(""","progress":null"""))
        assertNull("no progress in the answer", read(""))
        assertNull("not in the list", IptvFilmStart.parseRecording(200, """{"recordings":[]}""", "r1"))
        assertNull("HTTP 500", read(""","progress":null""", code = 500))
        assertNull("not JSON", IptvFilmStart.parseRecording(200, "<html>", "r1"))
    }
}
