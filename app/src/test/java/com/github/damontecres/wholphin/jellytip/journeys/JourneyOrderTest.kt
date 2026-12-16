package com.github.damontecres.wholphin.jellytip.journeys

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Journeys Monograph order + strip rules; mirrors web/test/journeyOrder.test.ts (1d90f720), gettable kept in the TV strip. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [30])
class JourneyOrderTest {
    private fun mk(
        title: String,
        source: JvSource,
        tmdbId: Int?,
        seen: Boolean = false,
        skipped: Boolean = false,
    ) = JvStep(
        n = tmdbId ?: 0,
        tmdbId = tmdbId,
        title = title,
        year = 1990,
        runtimeMin = 110,
        rating = 7.5,
        why = null,
        source = source,
        itemId = if (source == JvSource.LIBRARY) "%032x".format(tmdbId ?: 0) else null,
        iptv = null,
        seen = seen,
        rewatch = false,
        skipped = skipped,
        poster = null,
        backdrop = null,
    )

    private fun titles(l: List<JvEntry>) = l.map { it.step.title }

    @Test
    fun partitionKeepsLibraryIptvAndGettableInTheStripMissingOut() {
        val steps =
            listOf(
                mk("Le Samourai", JvSource.LIBRARY, 1),
                mk("Manhunter", JvSource.GETTABLE, 2),
                mk("Thief", JvSource.IPTV, 3),
                mk("Missing Film", JvSource.MISSING, 4),
                mk("Heat", JvSource.LIBRARY, 5),
            )
        val p = JourneyOrder.partition(steps, null)
        // Web leaves gettable out; the TV strip keeps it (Ricki: "only steps he has or can get")
        assertEquals(listOf("Le Samourai", "Manhunter", "Thief", "Heat"), titles(p.strip))
        assertEquals(listOf(0, 1, 2, 4), p.strip.map { it.orig })
        assertEquals(listOf("Missing Film"), titles(p.notAvailable))
        assertEquals(listOf(3), p.notAvailable.map { it.orig })
        assertEquals("2 not available", JourneyOrder.notAvailableLine(2))
        assertNull(JourneyOrder.notAvailableLine(0))
    }

    @Test
    fun applyRespectsSavedOrderIgnoresUnknownKeysAndAppendsNewSteps() {
        val steps = listOf(mk("A", JvSource.LIBRARY, 10), mk("B", JvSource.LIBRARY, 20), mk("C", JvSource.IPTV, 30))
        val p = JourneyOrder.partition(steps, listOf("tmdb:30", "tmdb:999", "tmdb:10"))
        assertEquals(listOf("C", "A", "B"), titles(p.strip))
        // A key twice in the saved order is used once
        assertEquals(listOf("C", "A", "B"), titles(JourneyOrder.partition(steps, listOf("tmdb:30", "tmdb:30", "tmdb:10")).strip))
        // Empty / no order = server order
        assertEquals(listOf("A", "B", "C"), titles(JourneyOrder.partition(steps, emptyList()).strip))
    }

    @Test
    fun moveShiftsOneStepAndReturnsNullAtTheEnds() {
        assertNull(JourneyOrder.move(listOf("a", "b", "c"), 0, -1))
        assertNull(JourneyOrder.move(listOf("a", "b", "c"), 2, 1))
        assertNull(JourneyOrder.move(listOf("a", "b", "c"), 5, -1))
        assertEquals(listOf("b", "a", "c"), JourneyOrder.move(listOf("a", "b", "c"), 1, -1))
        assertEquals(listOf("a", "c", "b"), JourneyOrder.move(listOf("a", "b", "c"), 1, 1))
    }

    @Test
    fun keysAreStableAndUnique() {
        val noIds = mk("Odd one", JvSource.GETTABLE, null)
        val steps = listOf(mk("A", JvSource.LIBRARY, 10), mk("A again", JvSource.IPTV, 10), noIds, mk("A third", JvSource.LIBRARY, 10))
        assertEquals(listOf("tmdb:10", "tmdb:10#2", "idx:2:Odd one", "tmdb:10#3"), JourneyOrder.keys(steps))
        // The repeat is not lost once an order is saved
        val p = JourneyOrder.partition(steps, listOf("tmdb:10#2", "tmdb:10"))
        assertEquals(listOf("A again", "A", "Odd one", "A third"), titles(p.strip))
    }

    @Test
    fun tonightFollowsHisOrder() {
        val steps =
            listOf(
                mk("Seen", JvSource.LIBRARY, 1, seen = true),
                mk("Get me", JvSource.GETTABLE, 2),
                mk("Thief", JvSource.LIBRARY, 3),
                mk("Heat", JvSource.LIBRARY, 4),
            )
        val server = JourneyOrder.partition(steps, null)
        assertEquals("Thief", server.strip[JourneyOrder.tonight(server.strip)!!].step.title)
        // Same answer as the server rule when there is no custom order
        assertEquals(JourneysV1.nowIndex(steps), server.strip[JourneyOrder.tonight(server.strip)!!].orig)
        val mine = JourneyOrder.partition(steps, listOf("tmdb:4", "tmdb:1", "tmdb:2", "tmdb:3"))
        val t = JourneyOrder.tonight(mine.strip)!!
        assertEquals(0, t)
        assertEquals("Heat", mine.strip[t].step.title)
        // Skipped steps are passed over in his order too
        val skipped = JourneyOrder.partition(steps.map { if (it.title == "Heat") it.copy(skipped = true) else it }, listOf("tmdb:4", "tmdb:3"))
        assertEquals("Thief", skipped.strip[JourneyOrder.tonight(skipped.strip)!!].step.title)
        // Nothing playable unseen: no tonight
        assertNull(JourneyOrder.tonight(JourneyOrder.partition(listOf(mk("G", JvSource.GETTABLE, 9)), null).strip))
    }

    @Test
    fun onlyOneMarkPerTile() {
        val steps = listOf(mk("Seen", JvSource.LIBRARY, 1, seen = true), mk("Thief", JvSource.LIBRARY, 2), mk("Get", JvSource.GETTABLE, 3), mk("Heat", JvSource.IPTV, 4))
        val strip = JourneyOrder.partition(steps, null).strip
        val t = JourneyOrder.tonight(strip)
        assertEquals(listOf(JvMark.SEEN, JvMark.TONIGHT, JvMark.GET, JvMark.NONE), strip.mapIndexed { i, e -> JourneyOrder.mark(e, i, t) })
    }

    @Test
    fun playingAMovedFilmNeverSkipsTheServersTonight() {
        val steps = listOf(mk("Thief", JvSource.LIBRARY, 3), mk("Heat", JvSource.LIBRARY, 4))
        // Server order: playing Heat passes over Thief (a skip), as JourneysV1.playSignals does
        val server = JourneyOrder.partition(steps, null).strip
        assertEquals(
            listOf(JourneysV1.Signal.Skip(3), JourneysV1.Signal.Play(4)),
            JourneyOrder.playSignals("active", server, 1),
        )
        assertEquals(JourneysV1.playSignals("active", steps, 1), JourneyOrder.playSignals("active", server, 1))
        // He moved Heat first: playing it is tonight's, no skip of Thief
        val mine = JourneyOrder.partition(steps, listOf("tmdb:4", "tmdb:3")).strip
        assertEquals(listOf(JourneysV1.Signal.Play(4)), JourneyOrder.playSignals("active", mine, 0))
        assertEquals(listOf(JourneysV1.Signal.Start, JourneysV1.Signal.Play(4)), JourneyOrder.playSignals("none", mine, 0))
        // asPlayed hands jvPlay the strip in his order
        val j = JvJourney(JvSummary("x", "list", "X", false, "active", 0, 2, 2, null, null, 0, "Thief", null), null, null, steps)
        assertEquals(listOf("Heat", "Thief"), JourneyOrder.asPlayed(j, mine).steps.map { it.title })
    }

    @Test
    fun labels() {
        assertEquals("CHAPTER 03 OF 06 · TONIGHT'S SELECTION", JourneyOrder.eyebrow(2, 6, 2, false))
        assertEquals("CHAPTER 01 OF 06 · SEEN", JourneyOrder.eyebrow(0, 6, 2, true))
        assertEquals("CHAPTER 04 OF 06", JourneyOrder.eyebrow(3, 6, 2, false))
        assertEquals("1981 · 2h 02m", JourneyOrder.tileMeta(mk("Thief", JvSource.LIBRARY, 3).copy(year = 1981, runtimeMin = 122)))
        assertEquals("1981", JourneyOrder.tileMeta(mk("Thief", JvSource.LIBRARY, 3).copy(year = 1981, runtimeMin = null)))
        val s = JvSummary("x", "list", "X", false, "active", 2, 6, 5, null, null, 2, "Thief", null)
        assertEquals("2 of 6 watched · 5 ready to play", JourneyOrder.counts(s))
        assertEquals("0 of 6 watched", JourneyOrder.counts(s.copy(done = 0, playable = 0)))
    }

    @Test
    fun storageRoundTripsAndRejectsJunk() {
        val keys = listOf("tmdb:1", "jf:abc", "idx:2:Odd, \"quoted\"")
        assertEquals(keys, JourneyOrder.decode(JourneyOrder.encode(keys)))
        assertNull(JourneyOrder.decode(null))
        assertNull(JourneyOrder.decode(""))
        assertNull(JourneyOrder.decode("not json"))
        assertNull(JourneyOrder.decode("[]"))
        assertEquals(listOf("a"), JourneyOrder.decode("[\"a\", 3, null]"))
        assertEquals("order.u1.cur:road-to-heat", JourneyOrder.storeKey("u1", "cur:road-to-heat"))
    }
}
