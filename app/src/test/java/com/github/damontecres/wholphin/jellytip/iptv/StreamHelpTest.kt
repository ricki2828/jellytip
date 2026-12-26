package com.github.damontecres.wholphin.jellytip.iptv

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.util.UUID

/** The failed-stream screen's rules. */
@OptIn(ExperimentalCoroutinesApi::class)
class StreamHelpTest {
    private val utc = ZoneId.of("UTC")

    /** 8:00 pm. */
    private val now = 20 * 3_600_000L
    private val min = 60_000L

    private fun failed(t: IptvTarget) = IptvPlayState.Failed(t, "x", canRetry = true, cause = FailCause.GAVE_UP)

    private fun copy(
        run: Long? = 124 * min,
        place: Long = 0,
    ) = HelpCopy(UUID(0, 1), run, place, "English audio and subtitles")

    private fun film(
        run: Long?,
        place: Long = 0,
        genres: List<String> = listOf("Mystery", "Noir", "Drama"),
        film: Boolean = true,
    ) = HelpTitle(UUID(0, 2), "Copper Dusk", film, 1994, run, place, genres)

    @Test
    fun `only a chosen film or episode that failed for good`() {
        val movie = IptvTarget("p:m:1", "Signal Road", vodId = "p:m:1")
        assertTrue(StreamHelp.shows(failed(movie), movie))
        val ep = IptvTarget("e1", "Harbour Watch · Low Tide", seriesId = "p:s:1", episodeId = "e1")
        assertTrue(StreamHelp.shows(failed(ep), ep))
        // Another page's stream, still opening, live TV, a recording, My Channels
        assertFalse(StreamHelp.shows(failed(ep), movie))
        assertFalse(StreamHelp.shows(IptvPlayState.Opening(movie), movie))
        assertFalse(StreamHelp.shows(IptvPlayState.Full(movie, "busy"), movie))
        val live = IptvTarget("c1", "Channel One")
        assertFalse(StreamHelp.shows(failed(live), live))
        val rec = IptvTarget("r1", "Match", recordingId = "r1")
        assertFalse(StreamHelp.shows(failed(rec), rec))
        val chan = movie.copy(onChannel = true)
        assertFalse(StreamHelp.shows(failed(chan), chan))
    }

    @Test
    fun `the words say what happened and only offer what is there`() {
        val a = StreamHelp.text("Signal Road", FailCause.GAVE_UP, "This stream isn't responding. Try again or go back.", played = false, offline = false, ownCopy = true)
        assertEquals("Internet TV did not answer", a.kicker)
        assertEquals("Signal Road could not load from internet TV", a.title)
        assertEquals("The stream did not answer after several tries. Play your library copy instead.", a.why)
        val b = StreamHelp.text("Signal Road", FailCause.BLOCKED, "All connections are in use right now.", played = true, offline = false, ownCopy = false)
        assertEquals("Signal Road stopped playing", b.title)
        assertEquals("All connections are in use right now.", b.why)
        val c = StreamHelp.text("Signal Road", FailCause.GAVE_UP, "x", played = true, offline = true, ownCopy = true)
        assertEquals("No connection", c.kicker)
        assertFalse("library" in c.why)
    }

    @Test
    fun `the library copy goes on where the stream stopped`() {
        assertEquals(42 * min, StreamHelp.startAt(42 * min, 10 * min, true, copy(place = 5 * min)))
        // Never opened: where it was asked to start
        assertEquals(10 * min, StreamHelp.startAt(0, 10 * min, false, copy()))
        // Nothing reached: the library's own place
        // "Start from beginning" of something resumed at 40 min, failed after 20 s: not back to the 40 min that was asked for
        assertNull(StreamHelp.startAt(20_000, 40 * min, true, copy(place = 5 * min)))
        assertNull(StreamHelp.startAt(20_000, 0, true, copy(place = 5 * min)))
        // Past the end of a shorter copy
        assertNull(StreamHelp.startAt(130 * min, 0, true, copy()))
        assertEquals(130 * min, StreamHelp.startAt(130 * min, 0, true, copy(run = null)))
    }

    @Test
    fun `length, end and languages of the copy`() {
        assertEquals("2h 04m · Ends at 10:04 pm · English audio and subtitles", StreamHelp.copyLine(copy(), null, now, utc))
        assertEquals("2h 04m · From 42m · Ends at 9:22 pm · English audio and subtitles", StreamHelp.copyLine(copy(), 42 * min, now, utc))
        assertEquals("", StreamHelp.copyLine(HelpCopy(UUID(0, 1), null, 0, null), null, now, utc))
        assertEquals("English audio", StreamHelp.languages(listOf("fre", "eng"), listOf(null, "fre")))
        assertNull(StreamHelp.languages(listOf(null), listOf("eng")))
    }

    @Test
    fun `lines of a similar title`() {
        assertEquals("2h 12m · Ends at 10:12 pm", StreamHelp.timeLine(film(132 * min), now, utc))
        assertEquals("1h 12m left · Ends at 9:12 pm", StreamHelp.timeLine(film(114 * min, 42 * min), now, utc))
        assertEquals("", StreamHelp.timeLine(film(null), now, utc))
        assertEquals("Series", StreamHelp.timeLine(film(50 * min, film = false), now, utc))
        assertEquals("Mystery, Noir · Unseen for Bo", StreamHelp.factLine(film(132 * min), "Bo", emptyList()))
        assertEquals("Mystery, Noir · Seen by Bo", StreamHelp.factLine(film(132 * min), "Bo", emptyList(), watched = true))
        assertEquals("Mystery, Noir · Ana saw it · Unseen for Bo", StreamHelp.factLine(film(132 * min), "Bo", listOf("Ana")))
        assertEquals("Resume from 42m · Mystery, Noir", StreamHelp.factLine(film(114 * min, 42 * min), "Bo", listOf("Ana")))
        assertEquals("Mystery, Noir", StreamHelp.factLine(film(null, film = false), "Bo", emptyList()))
    }

    @Test
    fun `all finish by the next half hour`() {
        assertEquals("All finish by 10:30 pm", StreamHelp.allFinishBy(listOf(film(108 * min), film(132 * min), film(114 * min, 42 * min)), now, utc))
        assertEquals("All finish by 10:00 pm", StreamHelp.allFinishBy(listOf(film(108 * min), film(120 * min)), now, utc))
        assertEquals("All finish by 12:30 am", StreamHelp.allFinishBy(listOf(film(108 * min), film(245 * min)), now, utc))
        // One length is not known, one is a series: nothing is claimed
        assertNull(StreamHelp.allFinishBy(listOf(film(108 * min), film(null)), now, utc))
        assertNull(StreamHelp.allFinishBy(listOf(film(108 * min), film(50 * min, film = false)), now, utc))
    }

    @Test
    fun `the same episode in the library`() {
        fun ep(
            s: Int,
            e: Int,
            missing: Boolean = false,
        ) = NextEpisode.Ep(NextEpisode.Source.LIBRARY, "$s-$e", s, e, "x", missing = missing)
        val current = NextEpisode.Ep(NextEpisode.Source.IPTV, "i", 2, 5, "Low Tide")
        assertEquals("2-5", NextEpisode.sameEpisode(current, listOf(ep(1, 5), ep(2, 4), ep(2, 5)))?.id)
        assertNull(NextEpisode.sameEpisode(current, listOf(ep(2, 4), ep(2, 5, missing = true))))
    }

    /** The network was down at the first question: the next time it is asked again, and an answer is never asked twice. */
    @Test
    fun `a question that failed is asked again, an answered one is not`() =
        runTest {
            var asked = 0
            val gate = CompletableDeferred<Unit>()
            val q =
                UntilAnswered(this) {
                    asked++
                    if (asked == 1) gate.await()
                    asked > 2
                }
            q.ask()
            runCurrent()
            q.ask() // while the first is still out: once more when that one fails
            q.ask()
            assertEquals(1, asked)
            gate.complete(Unit)
            runCurrent()
            assertEquals(2, asked)
            q.ask()
            runCurrent()
            assertEquals(3, asked)
            q.ask()
            runCurrent()
            assertEquals(3, asked)
        }

    @Test
    fun `the screen stays when the player is stopped, and goes when something opens`() {
        val t = IptvTarget("1", "Signal Road", vodId = "1")
        val failed = IptvPlayState.Failed(t, "x")
        assertEquals(failed, StreamHelp.standing(null, failed, t))
        assertEquals(failed, StreamHelp.standing(failed, IptvPlayState.Idle, t))
        assertNull(StreamHelp.standing(null, IptvPlayState.Idle, t))
        assertNull(StreamHelp.standing(failed, IptvPlayState.Opening(t), t))
        assertNull(StreamHelp.standing(failed, IptvPlayState.Idle, t.copy(vodId = "2")))
    }

    @Test
    fun `an episode inside a double file is not called missing`() {
        fun ep(
            e: Int,
            through: Int?,
            missing: Boolean = false,
        ) = NextEpisode.Ep(NextEpisode.Source.LIBRARY, "$e", 2, e, "x", missing = missing, through = through)
        val current = NextEpisode.Ep(NextEpisode.Source.IPTV, "i", 2, 6, "Low Tide")
        assertTrue(NextEpisode.insideAnother(current, listOf(ep(5, 6))))
        assertFalse(NextEpisode.insideAnother(current, listOf(ep(5, null))))
        assertFalse(NextEpisode.insideAnother(current, listOf(ep(5, 6, missing = true))))
        assertFalse(NextEpisode.insideAnother(current.copy(season = 1), listOf(ep(5, 6))))
    }
}
