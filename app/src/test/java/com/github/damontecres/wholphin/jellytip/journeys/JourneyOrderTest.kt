package com.github.damontecres.wholphin.jellytip.journeys

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
    fun skippedIsItsOwnMarkBelowSeenAndTonight() {
        val steps =
            listOf(
                mk("Seen and skipped", JvSource.LIBRARY, 1, seen = true, skipped = true),
                mk("Passed over", JvSource.LIBRARY, 2, skipped = true),
                mk("Tonight", JvSource.LIBRARY, 3),
                mk("Skipped gettable", JvSource.GETTABLE, 4, skipped = true),
            )
        val strip = JourneyOrder.partition(steps, null).strip
        val t = JourneyOrder.tonight(strip)
        assertEquals(listOf(JvMark.SKIPPED, JvMark.TONIGHT, JvMark.SKIPPED, JvMark.SEEN), strip.mapIndexed { i, e -> JourneyOrder.mark(e, i, t) })
        // Every playable step skipped: tonight falls back to the first skipped one, and TONIGHT wins over Skipped
        val allSkipped = JourneyOrder.partition(listOf(mk("A", JvSource.LIBRARY, 1, skipped = true), mk("B", JvSource.LIBRARY, 2, skipped = true)), null).strip
        val t2 = JourneyOrder.tonight(allSkipped)
        assertEquals(listOf(JvMark.TONIGHT, JvMark.SKIPPED), allSkipped.mapIndexed { i, e -> JourneyOrder.mark(e, i, t2) })
    }

    @Test
    fun seenFilmsGoToTheBack() {
        val steps =
            listOf(
                mk("Seen A", JvSource.LIBRARY, 1, seen = true),
                mk("Thief", JvSource.LIBRARY, 2),
                mk("Seen B", JvSource.IPTV, 3, seen = true),
                mk("Get", JvSource.GETTABLE, 4),
                mk("Heat", JvSource.LIBRARY, 5),
            )
        // Stable: each group keeps the server's order; nothing is dropped
        assertEquals(listOf("Thief", "Get", "Heat", "Seen A", "Seen B"), titles(JourneyOrder.partition(steps, null).strip))
        assertEquals(listOf("Thief", "Get", "Heat", "Seen A", "Seen B"), titles(JourneyOrder.partition(steps, emptyList()).strip))
        // His own order is kept among each group, but watched films still go to the back (Ricki 17-Dec)
        assertEquals(listOf("Heat", "Thief", "Get", "Seen B", "Seen A"), titles(JourneyOrder.partition(steps, listOf("tmdb:5", "tmdb:3", "tmdb:2", "tmdb:1")).strip))
        assertEquals(listOf(1, 3, 4, 0, 2), JourneyOrder.seenLast(steps.map { it }))
        // In progress (not seen) stays up front; tonight is the first unseen playable
        val strip = JourneyOrder.partition(steps, null).strip
        assertEquals("Thief", strip[JourneyOrder.tonight(strip)!!].step.title)
        // Replaying a seen film at the back passes nothing over: no skip of tonight
        assertEquals(listOf(JourneysV1.Signal.Play(1)), JourneyOrder.playSignals("active", strip, 3))
        // Playing an unseen later one still skips tonight
        assertEquals(listOf(JourneysV1.Signal.Skip(2), JourneysV1.Signal.Play(5)), JourneyOrder.playSignals("active", strip, 2))
    }

    @Test
    fun aMoveAcrossTheSeenLineIsRefused() {
        val items = JourneyOrder.partition(listOf(mk("A", JvSource.LIBRARY, 1), mk("B", JvSource.LIBRARY, 2), mk("S", JvSource.LIBRARY, 3, seen = true)), null).strip
        val keys = items.map { it.key }
        assertTrue(JourneyOrder.seenStayLast(JourneyOrder.move(keys, 0, 1)!!, items))
        assertFalse(JourneyOrder.seenStayLast(JourneyOrder.move(keys, 1, 1)!!, items))
        assertFalse(JourneyOrder.seenStayLast(JourneyOrder.move(keys, 2, -1)!!, items))
    }

    @Test
    fun getMarkSaysGetOnlyToAnAdmin() {
        assertEquals("+ Get", JourneyOrder.getMarkLabel(true, null))
        assertEquals("On its way", JourneyOrder.getMarkLabel(true, JvAsk(JvAskState.QUEUED)))
        assertEquals("To get", JourneyOrder.getMarkLabel(false, null))
        assertEquals("To get", JourneyOrder.getMarkLabel(false, JvAsk(JvAskState.QUEUED)))
        // The Get button: a "+" only while asking would do something new
        assertEquals("+ Get it", JourneyOrder.getPillLabel(null))
        assertEquals("Blocked", JourneyOrder.getPillLabel(JvAsk(JvAskState.BLOCKED, "Not enough free disk space")))
        assertEquals("On its way", JourneyOrder.getPillLabel(JvAsk(JvAskState.QUEUED)))
        assertEquals("Try again", JourneyOrder.getPillLabel(JvAsk(JvAskState.ERROR)))
    }

    @Test
    fun onlyOneMarkPerTile() {
        val steps = listOf(mk("Seen", JvSource.LIBRARY, 1, seen = true), mk("Thief", JvSource.LIBRARY, 2), mk("Get", JvSource.GETTABLE, 3), mk("Heat", JvSource.IPTV, 4))
        val strip = JourneyOrder.partition(steps, null).strip
        val t = JourneyOrder.tonight(strip)
        assertEquals(listOf(JvMark.TONIGHT, JvMark.GET, JvMark.NONE, JvMark.SEEN), strip.mapIndexed { i, e -> JourneyOrder.mark(e, i, t) })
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
        val strip =
            JourneyOrder.partition(
                listOf(
                    mk("Seen", JvSource.LIBRARY, 1, seen = true),
                    mk("Seen too", JvSource.IPTV, 2, seen = true),
                    mk("Thief", JvSource.LIBRARY, 3),
                    mk("Get", JvSource.GETTABLE, 4),
                    mk("Heat", JvSource.IPTV, 5),
                    mk("Gone", JvSource.MISSING, 6),
                ),
                null,
            ).strip
        // Counted on the strip (5 tiles, the missing one isn't), so the header agrees with "CHAPTER n OF 05"
        assertEquals("2 of 5 watched · 2 ready to play", JourneyOrder.counts(strip))
        assertEquals("0 of 1 watched", JourneyOrder.counts(JourneyOrder.partition(listOf(mk("Get", JvSource.GETTABLE, 4)), null).strip))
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

    // ---------- his order on the list hero and Home slide (P2-1) ----------

    private val sum = JvSummary("j", "list", "J", false, "active", 1, 5, 3, null, null, 1, "Thief", null)

    private val five =
        listOf(
            mk("Seen", JvSource.LIBRARY, 1, seen = true),
            mk("Thief", JvSource.LIBRARY, 3),
            mk("Missing", JvSource.MISSING, 5),
            mk("Get me", JvSource.GETTABLE, 2),
            mk("Heat", JvSource.LIBRARY, 4),
        )

    @Test
    fun withoutAnOrderEverySurfaceMatchesTheServer() {
        val j = JvJourney(sum, null, null, five)
        assertEquals(JourneysV1.nowIndex(five), JourneyOrder.tonightOrig(five, null))
        val (pj, pos) = JourneyOrder.tonightPlay(j, null)!!
        assertEquals("Thief", pj.steps[pos].title)
        assertEquals(JourneysV1.playSignals("active", five, 1), JourneysV1.playSignals("active", pj.steps, pos))
        assertEquals(sum, JourneyOrder.slideSummary(sum, j, null))
    }

    @Test
    fun hisOrderMovesTonightOnTheListHeroAndHome() {
        val j = JvJourney(sum, null, null, five)
        val mine = listOf("tmdb:4", "tmdb:1", "tmdb:3", "tmdb:2")
        // List hero: tonight is Heat, at its server index
        assertEquals(4, JourneyOrder.tonightOrig(five, mine))
        // Home Play: Heat, with no skip of Thief
        val (pj, pos) = JourneyOrder.tonightPlay(j, mine)!!
        assertEquals("Heat", pj.steps[pos].title)
        assertEquals(listOf(JourneysV1.Signal.Play(4)), JourneysV1.playSignals("active", pj.steps, pos))
        // Playing a server index (list hero) in his order: Thief after Heat skips Heat, not the other way round
        val (pj2, pos2) = JourneyOrder.playOrig(j, 1, mine)
        assertEquals("Thief", pj2.steps[pos2].title)
        assertEquals(listOf(JourneysV1.Signal.Skip(4), JourneysV1.Signal.Play(3)), JourneysV1.playSignals("active", pj2.steps, pos2))
        // A step outside the strip plays as before
        assertEquals(j to 2, JourneyOrder.playOrig(j, 2, mine))
        // Home slide: Heat, chapter 1 of the 4-tile strip, 1 seen
        val slide = JourneyOrder.slideSummary(sum, j, mine)
        assertEquals("Heat", slide.nowTitle)
        assertEquals(0, slide.nowIndex)
        assertEquals(4, slide.total)
        assertEquals(1, slide.done)
        // Nothing left to play: no slide
        val done = JvJourney(sum, null, null, five.map { it.copy(seen = true) })
        assertNull(JourneyOrder.slideSummary(sum, done, mine).nowIndex)
        assertNull(JourneyOrder.tonightPlay(done, mine))
    }

    @Test
    fun theStoreIsPerPersonAndNeverSavesWithoutOne() {
        val prefs = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().getSharedPreferences("jv-order-test", android.content.Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        var user: String? = "u1"
        val store = JourneyOrderPrefs(prefs) { user }
        assertTrue(store.write("cur:heat", listOf("tmdb:4", "tmdb:3")))
        assertEquals(listOf("tmdb:4", "tmdb:3"), store.read("cur:heat"))
        assertEquals(listOf("tmdb:4", "tmdb:3"), JourneyOrder.decode(prefs.getString("order.u1.cur:heat", null)))
        assertNull(store.read("cur:other"))
        // Another person has their own
        user = "u2"
        assertNull(store.read("cur:heat"))
        // Nobody signed in: nothing read, nothing saved (never a shared "none" order)
        user = null
        assertNull(store.read("cur:heat"))
        assertFalse(store.write("cur:heat", listOf("tmdb:9")))
        assertEquals(setOf("order.u1.cur:heat"), prefs.all.keys)
        // Reset removes it
        user = "u1"
        assertTrue(store.write("cur:heat", null))
        assertNull(store.read("cur:heat"))
        assertTrue(prefs.all.isEmpty())
    }

    @Test
    fun homeSlideCacheKeepsOnFailureAndForgetsOnResetOrRewrite() =
        kotlinx.coroutines.runBlocking {
            JourneySlideCache.clear()
            val j = JvJourney(sum, null, null, five)
            val mine = listOf("tmdb:4", "tmdb:1", "tmdb:3", "tmdb:2")
            // His order, fetched: Heat
            val first = JourneySlideCache.refresh("u1", sum, mine) { j }
            assertEquals("Heat", first?.nowTitle)
            assertEquals("Heat", JourneySlideCache["u1", "j"]?.nowTitle)
            // A failed refetch keeps the last result (title and Play agree)
            assertEquals("Heat", JourneySlideCache.refresh("u1", sum, mine) { null }?.nowTitle)
            // Another person never sees it
            assertNull(JourneySlideCache["u2", "j"])
            // Reset (no saved order): dropped, the server's summary shows
            assertNull(JourneySlideCache.refresh("u1", sum, null) { j })
            assertNull(JourneySlideCache["u1", "j"])
            // Writing a new order forgets the old result, so a failed refetch can't bring back the old tonight
            JourneySlideCache.refresh("u1", sum, mine) { j }
            val prefs = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().getSharedPreferences("jv-slide-test", android.content.Context.MODE_PRIVATE)
            assertTrue(JourneyOrderPrefs(prefs) { "u1" }.write("j", listOf("tmdb:3", "tmdb:4")))
            assertNull(JourneySlideCache["u1", "j"])
            assertNull(JourneySlideCache.refresh("u1", sum, listOf("tmdb:3", "tmdb:4")) { null })
            // ...and the next good fetch follows the new order
            assertEquals("Thief", JourneySlideCache.refresh("u1", sum, listOf("tmdb:3", "tmdb:4")) { j }?.nowTitle)
        }
}
