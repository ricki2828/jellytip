package com.github.damontecres.wholphin.jellytip.journeys

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The order of a journey's films; mirrors web/test/journeyOrder.test.ts (1d90f720), gettable kept in the TV strip. */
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

    /** Tonight in the strip for someone who follows [saved] (null = the journey's own order). */
    private fun tonight(
        steps: List<JvStep>,
        saved: List<String>? = null,
    ): Int? {
        val pick = JourneyPick.choose(steps, saved ?: JourneyOrder.keys(steps), null, emptyList(), kotlin.random.Random(1))
        return JourneyOrder.partition(steps, saved).strip.indexOfFirst { it.key == pick }.takeIf { it >= 0 }
    }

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
        assertEquals("Thief", server.strip[tonight(steps)!!].step.title)
        val his = listOf("tmdb:4", "tmdb:1", "tmdb:2", "tmdb:3")
        val mine = JourneyOrder.partition(steps, his)
        val t = tonight(steps, his)!!
        assertEquals(0, t)
        assertEquals("Heat", mine.strip[t].step.title)
        // Skipped steps are passed over in his order too
        val passed = steps.map { if (it.title == "Heat") it.copy(skipped = true) else it }
        val skipped = JourneyOrder.partition(passed, listOf("tmdb:4", "tmdb:3"))
        assertEquals("Thief", skipped.strip[tonight(passed, listOf("tmdb:4", "tmdb:3"))!!].step.title)
        // Nothing playable unseen: no tonight
        assertNull(tonight(listOf(mk("G", JvSource.GETTABLE, 9))))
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
        assertEquals("Thief", strip[tonight(steps)!!].step.title)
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
}
