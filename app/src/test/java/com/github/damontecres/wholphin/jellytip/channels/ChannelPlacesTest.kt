package com.github.damontecres.wholphin.jellytip.channels

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

/** The saved place per channel and the guide's words. */
class ChannelPlacesTest {
    private val min = 60_000L
    private var clock = 0L
    private val kept = HashMap<String, String>()
    private val book = ChannelPlaceBook({ kept[it] }, { k, v -> if (v == null) kept.remove(k) else kept[k] = v }, { clock })
    private val run = 108 * min

    @Test
    fun `kept per person and channel, after a minute`() {
        book.tune("bo", "c1", "ferry")
        clock = 59_000
        assertFalse(book.note("ferry", 22 * min, run))
        assertNull(book.of("bo", "c1"))
        clock = 61_000
        assertTrue(book.note("ferry", 22 * min, run))
        assertEquals(ChannelPlace("ferry", 22 * min, run), book.of("bo", "c1"))
        assertNull(book.of("ana", "c1"))
        assertNull(book.of("bo", "c2"))
    }

    @Test
    fun `a short look does not lose the older place`() {
        kept["bo|c1"] = "${22 * min}|ferry"
        book.tune("bo", "c1", "dusk")
        clock = 30_000
        book.note("dusk", 40 * min, run)
        assertEquals("ferry", book.of("bo", "c1")?.itemId)
    }

    @Test
    fun `the end clears it, but only its own title's`() {
        kept["bo|c1"] = "${22 * min}|ferry"
        book.tune("bo", "c1", "dusk")
        clock = 5 * min
        assertFalse(book.note("dusk", run - 2 * min, run))
        assertEquals("ferry", book.of("bo", "c1")?.itemId)
        book.tune("bo", "c1", "ferry")
        assertTrue(book.note("ferry", run - 2 * min, run))
        assertNull(book.of("bo", "c1"))
    }

    @Test
    fun `the player left behind does not write on the new channel`() {
        book.tune("bo", "c1", "ferry")
        clock = 5 * min
        book.note("ferry", 22 * min, run)
        book.tune("bo", "c2", "dusk")
        clock = 5 * min + 5_000
        assertFalse(book.note("ferry", 23 * min, run))
        assertNull(book.of("bo", "c2"))
        assertEquals(22 * min, book.of("bo", "c1")?.posMs)
    }

    @Test
    fun `what follows by itself is still the channel, and gets its own minute`() {
        book.tune("bo", "c1", "ferry")
        clock = 5 * min
        assertFalse(book.note("dusk", 2 * min, run))
        clock = 7 * min
        assertTrue(book.note("dusk", 4 * min, run))
        assertEquals("dusk", book.of("bo", "c1")?.itemId)
    }

    /** Live on dusk for half a minute, back, Resume ferry; after ferry the channel goes on to dusk, now for real. */
    @Test
    fun `the title tuned before counts again when the channel comes to it`() {
        book.tune("bo", "c1", "dusk")
        clock = 30_000
        book.tune("bo", "c1", "ferry")
        clock = 31_000
        assertFalse(book.note("dusk", 1 * min, run)) // its player's last word
        clock = 60 * min
        book.note("ferry", 100 * min, run)
        clock = 61 * min
        assertFalse(book.note("dusk", 1 * min, run))
        clock = 61 * min + 5_000
        assertFalse(book.note("ferry", run - 1_000, run)) // and ferry's last word does not take the channel back
        clock = 70 * min
        assertTrue(book.note("dusk", 10 * min, run))
        assertEquals("dusk", book.of("bo", "c1")?.itemId)
    }

    /** A show goes on to its own next episode, which the channel's sample may not have. */
    @Test
    fun `the place keeps what its title was`() {
        val ep = ChanItem("e6", "High | Water", "Episode", seriesName = "Corner Shop", season = 2, episode = 6, seriesId = "s1", year = 2004, runTimeTicks = 25 * min * 10_000)
        book.tune("bo", "c1", "e5")
        clock = 5 * min
        book.note("e6", 1 * min, 25 * min, ep)
        clock = 9 * min
        assertTrue(book.note("e6", 5 * min, 25 * min, ep))
        assertEquals(ChannelPlace("e6", 5 * min, 25 * min, ep), book.of("bo", "c1"))
        val s = ChannelGuide.saved(book.of("bo", "c1"), listOf(ferry))!!
        assertEquals("Corner Shop · 5m in · 20m left", ChannelGuide.savedLine(s, ferry))
        assertEquals("e6", ChannelGuide.resumeTarget(s, slots).id)
        // An internet TV episode opens with its series
        val tv = ChannelGuide.saved(ChannelPlace("p:e:9", 5 * min, 25 * min, ChanItem("p:e:9", "Corner Shop S2 E9", seriesId = "p:s:1")), emptyList())!!
        assertEquals("p:s:1", ChannelGuide.resumeTarget(tv, slots).seriesId)
        assertEquals("Corner Shop S2 E9", ChannelGuide.resumeTarget(tv, slots).title)
    }

    /** The file is longer than the list says: a place in the extra part still counts. */
    @Test
    fun `the player's own length wins`() = assertEquals(110 * min, ChannelGuide.saved(ChannelPlace("ferry", 110 * min, 120 * min), listOf(ferry))?.posMs)

    @Test
    fun `an internet TV id and an unknown length are fine`() {
        book.tune("bo", "c1", "p:m:77")
        clock = 2 * min
        assertTrue(book.note("p:m:77", 5 * min, -1))
        assertEquals("p:m:77", book.of("bo", "c1")?.itemId)
        kept["bo|c1"] = "garbage"
        assertNull(book.of("bo", "c1"))
    }

    // ---- the guide ----

    private val utc = ZoneId.of("UTC")
    private val at8 = 20 * 60 * min

    private fun film(
        id: String,
        name: String,
        year: Int,
        minutes: Long,
    ) = ChanItem(id = id, name = name, type = "Movie", year = year, runTimeTicks = minutes * 60 * TICKS_PER_SECOND)

    private val ferry = film("ferry", "Glass Ferry", 1996, 108)
    private val north = film("north", "Winterless North", 1998, 114)
    private val slots = listOf(Slot(ferry, at8 - 40 * min, at8 + 68 * min), Slot(north, at8 + 68 * min, at8 + 182 * min))

    @Test
    fun `resume opens the saved title at its place, then the next other title`() {
        val s = ChannelGuide.saved(ChannelPlace("ferry", 22 * min), listOf(ferry, north))!!
        val t = ChannelGuide.resumeTarget(s, slots)
        assertEquals("ferry", t.id)
        assertEquals(22 * 60L, t.startS)
        assertEquals("north", t.thenId)
        // The channel shows something else now
        val n = ChannelGuide.saved(ChannelPlace("north", 10 * min), listOf(ferry, north))!!
        assertEquals("ferry", ChannelGuide.resumeTarget(n, slots).thenId)
        assertEquals("Winterless North · 10m in · 1h 44m left", ChannelGuide.savedLine(n, ferry))
        assertEquals("22m in · 1h 26m left", ChannelGuide.savedLine(s, ferry))
    }

    @Test
    fun `a title that left the channel can not be resumed`() {
        assertNull(ChannelGuide.saved(ChannelPlace("gone", 22 * min), listOf(ferry)))
        assertNull(ChannelGuide.saved(ChannelPlace("ferry", 200 * min), listOf(ferry)))
        assertNull(ChannelGuide.saved(null, listOf(ferry)))
    }

    @Test
    fun `words of the guide`() {
        assertEquals("7:20 pm to 9:08 pm", ChannelGuide.span(slots[0], utc))
        assertEquals("1h 08m left", ChannelGuide.left(slots[0], at8))
        assertEquals("Ending", ChannelGuide.left(slots[0], at8 + 68 * min - 5_000))
        assertEquals("1996 · 1h 48m", ChannelGuide.facts(ferry))
        assertEquals("Next film · Until 11:02 pm", ChannelGuide.comingUp(slots.drop(1), ChanType.MOVIE, utc))
        assertEquals("Next 2 episodes · Until 11:02 pm", ChannelGuide.comingUp(slots, ChanType.EPISODE, utc))
        assertEquals("Resume · 1h 12m left", ChannelGuide.mark(north, ChannelMark(false, 42 * min)))
        assertEquals("Seen", ChannelGuide.mark(north, ChannelMark(true, 0)))
        // He may have watched it on internet TV: "Unseen" is never said
        assertNull(ChannelGuide.mark(north, ChannelMark(false, 0)))
        assertNull(ChannelGuide.mark(north, null))
    }
}
