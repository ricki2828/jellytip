package com.github.damontecres.wholphin.jellytip.journeys

import com.github.damontecres.wholphin.jellytip.household.HouseholdPerson
import com.github.damontecres.wholphin.jellytip.household.HouseholdSeen
import com.github.damontecres.wholphin.jellytip.iptv.IptvVodItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneOffset

/** The journey page's rules: which films stand where, every line it says, and where the focus goes next. Invented films. */
class JourneyChoiceTest {
    private fun film(
        id: Int,
        title: String = "Film $id",
        source: JvSource = JvSource.LIBRARY,
        seen: Boolean = false,
        skipped: Boolean = false,
        minutes: Int? = 100,
        rating: Double? = null,
        resume: Boolean = false,
        iptv: IptvVodItem? = null,
    ) = JvStep(id, id, title, 1990, minutes, rating, null, source, if (source == JvSource.LIBRARY) "%032x".format(id) else null, iptv, seen, false, skipped, null, null, resume)

    private fun journey(
        steps: List<JvStep>,
        kind: String = "curated",
        pick: String? = null,
    ) = JvJourney(JvSummary("cur:noir", kind, "Harbour Noir", true, "active", 0, steps.size, 0, null, null, null, null, null), null, null, steps, pick)

    /** The six films of the design. */
    private val noir =
        listOf(
            film(1, "Night Quay", seen = true, minutes = 110),
            film(2, "Copper Dusk", minutes = 132, rating = 8.3),
            film(3, "Iron Lighthouse", JvSource.GETTABLE, minutes = 116),
            film(4, "Signal Road", JvSource.IPTV, minutes = 124),
            film(5, "Amber Fog", seen = true, minutes = 104),
            film(6, "Glass Ferry", minutes = 108),
        )

    private fun groups(
        steps: List<JvStep>,
        saved: List<String>? = null,
    ) = JourneyChoice.groups(steps, saved)

    private fun titles(l: List<JvEntry>) = l.map { it.step.title }

    @Test
    fun `every film is in one group, and the counts add up`() {
        val g = groups(noir)
        assertEquals(listOf("Copper Dusk", "Signal Road", "Glass Ferry"), titles(g.ready))
        assertEquals(listOf("Night Quay", "Amber Fog"), titles(g.watched))
        assertEquals(listOf("Iron Lighthouse"), titles(g.missing))
        assertEquals("the server's place, for Request and Play", listOf(1, 3, 5), g.ready.map { it.orig })
        assertEquals("6 films · 3 unseen ready · 2 watched · 1 not in library", JourneyChoice.counts(g))
        // Seen elsewhere and not here: watched, never also missing
        val odd = groups(noir + film(7, source = JvSource.MISSING, seen = true) + film(8, source = JvSource.MISSING))
        assertEquals(8, odd.total)
        assertEquals("8 films · 3 unseen ready · 3 watched · 2 not in library", JourneyChoice.counts(odd))
        assertEquals("1 film · 1 watched", JourneyChoice.counts(groups(listOf(film(1, seen = true)))))
    }

    @Test
    fun `a skipped film is still ready, after the others`() {
        val steps = noir.map { if (it.title == "Copper Dusk") it.copy(skipped = true) else it }
        assertEquals(listOf("Signal Road", "Glass Ferry", "Copper Dusk"), titles(groups(steps).ready))
        assertEquals("6 films · 3 unseen ready · 2 watched · 1 not in library", JourneyChoice.counts(groups(steps)))
        assertEquals("his own order", listOf("Glass Ferry", "Signal Road", "Copper Dusk"), titles(groups(steps, listOf("tmdb:2", "tmdb:6", "tmdb:4")).ready))
    }

    @Test
    fun `the total time never counts an unknown film as nothing`() {
        assertEquals("3 unseen (6h 04m total)", JourneyChoice.readyLine(groups(noir).ready))
        assertEquals("1 unseen (1h 40m)", JourneyChoice.readyLine(groups(listOf(film(1))).ready))
        // One of four unknown: the average stands in for it, and the line says "about" (3 x 100 known, 400 in all)
        val four = (1..4).map { film(it, minutes = if (it == 2) null else 100) }
        assertEquals("4 unseen (about 7h total)", JourneyChoice.readyLine(groups(four).ready))
        // Too many unknown, or all: no time at all
        assertEquals("3 unseen", JourneyChoice.readyLine(groups((1..3).map { film(it, minutes = if (it == 2) null else 100) }).ready))
        assertEquals("2 unseen", JourneyChoice.readyLine(groups(listOf(film(1, minutes = null), film(2, minutes = 0))).ready))
        assertNull(JourneyChoice.readyLine(emptyList()))
    }

    @Test
    fun `a series of films says where to start, any other journey says pick any`() {
        assertEquals("Pick any unseen film", JourneyChoice.subtitle(journey(noir), groups(noir)))
        assertNull(JourneyChoice.orderNote(journey(noir)))
        val series = journey(noir, kind = "franchise")
        assertNull(JourneyChoice.subtitle(series, groups(noir)))
        assertEquals("These films follow each other: start with Copper Dusk", JourneyChoice.orderNote(series))
        // The first unseen one is not here: not silently the one after it
        val gap = noir.map { if (it.title == "Copper Dusk") it.copy(seen = true) else it }
        assertEquals("These films follow each other. Iron Lighthouse comes first, and it is not in the library.", JourneyChoice.orderNote(journey(gap, "franchise")))
        // One left, or none: no order to speak of
        assertNull(JourneyChoice.orderNote(journey(noir.map { it.copy(seen = it.title != "Glass Ferry") }, "franchise")))
        assertNull("one film is no choice", JourneyChoice.subtitle(journey(noir), groups(listOf(film(1)))))
    }

    @Test
    fun `the page opens on the film he came back from, else the offered one`() {
        val g = groups(noir)
        assertEquals("tmdb:6", JourneyChoice.startKey(journey(noir, pick = "tmdb:4"), g, "tmdb:6"))
        assertEquals("tmdb:4", JourneyChoice.startKey(journey(noir, pick = "tmdb:4"), g, null))
        assertEquals("came back from a watched one: the offered one is large", "tmdb:4", JourneyChoice.startKey(journey(noir, pick = "tmdb:4"), g, "tmdb:1"))
        assertEquals("tmdb:2", JourneyChoice.startKey(journey(noir), g, null))
        assertEquals("a series too: the film Home shows", "tmdb:6", JourneyChoice.startKey(journey(noir, "franchise", pick = "tmdb:6"), g, null))
        assertNull(JourneyChoice.startKey(journey(emptyList()), groups(emptyList()), null))
    }

    @Test
    fun `after a skip or a mark the neighbour is next`() {
        val r = groups(noir).ready
        assertEquals("tmdb:4", JourneyChoice.after(r, "tmdb:2"))
        assertEquals("tmdb:6", JourneyChoice.after(r, "tmdb:4"))
        assertEquals("the last one: the one before", "tmdb:4", JourneyChoice.after(r, "tmdb:6"))
        val oneSkipped = groups(noir.map { if (it.title == "Glass Ferry") it.copy(skipped = true) else it }).ready
        assertEquals("not a skipped one while there is another", "tmdb:2", JourneyChoice.after(oneSkipped, "tmdb:4"))
        assertEquals("tmdb:6", JourneyChoice.after(oneSkipped.drop(1), "tmdb:4"))
        assertNull(JourneyChoice.after(r.take(1), "tmdb:2"))
    }

    @Test
    fun `when the films change under the focus`() {
        val old = groups(noir)

        fun with(change: (JvStep) -> JvStep) = groups(noir.map(change))
        // Watched to the end in the player: the neighbour, not the back of the page
        assertEquals("tmdb:4", JourneyChoice.landing(old, with { if (it.n == 2) it.copy(seen = true) else it }, "tmdb:2"))
        // It was the only one: follow it
        val one = groups(noir.map { it.copy(seen = it.n != 2) })
        assertEquals("tmdb:2", JourneyChoice.landing(one, groups(noir.map { it.copy(seen = true) }), "tmdb:2"))
        // A mark that failed, a request that arrived: the film itself
        assertEquals("tmdb:1", JourneyChoice.landing(old, with { if (it.n == 1) it.copy(seen = false) else it }, "tmdb:1"))
        assertEquals("tmdb:3", JourneyChoice.landing(old, with { if (it.n == 3) it.copy(source = JvSource.LIBRARY) else it }, "tmdb:3"))
        // Gone from the journey: a neighbour of its group, else any film, else nothing
        assertEquals("tmdb:1", JourneyChoice.landing(old, groups(noir.filter { it.n != 5 }), "tmdb:5"))
        assertEquals("tmdb:2", JourneyChoice.landing(old, groups(noir.filter { it.n != 3 }), "tmdb:3"))
        assertNull(JourneyChoice.landing(old, groups(emptyList()), "tmdb:3"))
    }

    @Test
    fun `three films stand on the screen, the large one between its neighbours`() {
        assertEquals(listOf(0, 0, 0), (0..2).map { JourneyChoice.firstShown(it, 3) })
        assertEquals(listOf(0, 0, 1, 2, 3, 3), (0..5).map { JourneyChoice.firstShown(it, 6) })
        assertEquals(0, JourneyChoice.firstShown(0, 1))
        assertEquals(0, JourneyChoice.firstShown(-1, 0))
        assertEquals(180 - 1 - 1, JourneyChoice.firstShown(179, 181))
    }

    @Test
    fun `the page scrolls as little as it can`() {
        assertEquals("in view", 0, JourneyChoice.scrollFor(300, 100, 0, 420))
        assertEquals("below", 80, JourneyChoice.scrollFor(400, 100, 0, 420))
        assertEquals("above", 300, JourneyChoice.scrollFor(300, 100, 350, 420))
        assertEquals("taller than the page: its top", 300, JourneyChoice.scrollFor(300, 900, 0, 420))
    }

    @Test
    fun `many watched films get a line of their own`() {
        assertTrue(JourneyChoice.sideBySide(groups(noir)))
        assertFalse(JourneyChoice.sideBySide(groups(noir + film(7, seen = true))))
        assertFalse(JourneyChoice.sideBySide(groups(noir.filter { !it.seen })))
        assertFalse(JourneyChoice.sideBySide(groups(noir.filter { it.source.playable })))
    }

    @Test
    fun `moving a ready film leaves the others in their places`() {
        // Order: 1 seen, 2 ready, 3 not here, 4 ready, 5 seen, 6 ready. 6 goes first
        val saved = JourneyChoice.orderAfterMove(noir, null, listOf("tmdb:6", "tmdb:2", "tmdb:4"))
        assertEquals(listOf("tmdb:6", "tmdb:3", "tmdb:2", "tmdb:4", "tmdb:1", "tmdb:5"), saved)
        assertEquals(listOf("Glass Ferry", "Copper Dusk", "Signal Road"), titles(groups(noir, saved).ready))
        assertEquals("nothing lost", noir.size, groups(noir, saved).total)
        // Moved back: the journey's own order, nothing to keep
        assertNull(JourneyChoice.orderAfterMove(noir, saved, listOf("tmdb:2", "tmdb:4", "tmdb:6")))
        // A film that is not here keeps the place he gave it, also when the ready ones are back in theirs
        val own = JourneyOrder.partition(noir, listOf("tmdb:3", "tmdb:6", "tmdb:2", "tmdb:4")).strip.map { it.key }
        assertEquals("tmdb:3", JourneyChoice.orderAfterMove(noir, own, listOf("tmdb:2", "tmdb:4", "tmdb:6"))?.first())
        val ready = groups(noir.map { if (it.n == 6) it.copy(skipped = true) else it }).ready
        assertTrue(JourneyChoice.skippedStayLast(listOf("tmdb:4", "tmdb:2", "tmdb:6"), ready))
        assertFalse(JourneyChoice.skippedStayLast(listOf("tmdb:2", "tmdb:6", "tmdb:4"), ready))
    }

    @Test
    fun `what one film says`() {
        val at8 = LocalDateTime.of(2026, 12, 25, 20, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val dusk = noir[1]
        assertEquals("1990 · 2h 12m", JourneyChoice.yearAndLength(dusk))
        assertEquals("Ends at 10:12 pm", JourneyChoice.endsAt(dusk, at8, ZoneOffset.UTC))
        assertEquals("8.3", JourneyChoice.rating(dusk))
        assertEquals("Own library", JourneyChoice.source(dusk))
        assertEquals("Play Copper Dusk", JourneyChoice.playLabel(dusk))
        assertNull("no length", JourneyChoice.endsAt(dusk.copy(runtimeMin = null), at8, ZoneOffset.UTC))
        assertNull("part-way: how much is left is not known", JourneyChoice.endsAt(dusk.copy(resume = true), at8, ZoneOffset.UTC))
        val show = film(9, "Tide Tables", JvSource.IPTV, iptv = IptvVodItem(id = "p1:s:9", kind = "series", tmdbId = 9, title = "Tide Tables", year = 1990, quality = emptyList(), poster = null, backdrop = null, overview = "", rating = null, providerName = null, progress = null))
        assertNull(JourneyChoice.endsAt(show, at8, ZoneOffset.UTC))
        assertEquals("Open Tide Tables", JourneyChoice.playLabel(show))
        assertFalse(JourneyChoice.canMarkWatched(show))
        assertTrue(JourneyChoice.canMarkWatched(dusk))
    }

    @Test
    fun `who has seen it, only what is known`() {
        val bo = HouseholdPerson("b0", "Bo")
        val eli = HouseholdPerson("e1", "Eli")
        val cy = HouseholdPerson("c2", "Cy")
        val seen = HouseholdSeen(listOf(bo, eli, cy), mapOf("b0" to emptySet(), "e1" to setOf("%032x".format(2)), "c2" to emptySet()), mapOf("c2" to setOf(4)))
        val people = JvPeople("b0", "Bo", seen)
        assertEquals("Unseen for Bo", JourneyChoice.unseenFor(people))
        assertEquals("Unseen", JourneyChoice.unseenFor(null))
        assertEquals("Eli watched", JourneyChoice.others(noir[1], people))
        // An IPTV film has no library id: by its TMDB id
        assertEquals("Cy watched", JourneyChoice.othersShort(noir[3], people))
        assertNull(JourneyChoice.others(noir[5], people))
        assertEquals("Unseen by all", JourneyChoice.othersShort(noir[5], people))
        // One of them could not be read: not "by all"
        val partly = people.copy(seen = seen.copy(items = seen.items - "c2"))
        assertNull(JourneyChoice.othersShort(noir[5], partly))
        assertNull("not known", JourneyChoice.othersShort(noir[5], JvPeople("b0", "Bo", null)))
        assertEquals("Eli and Cy watched", JourneyChoice.watchedBy(listOf("Eli", "Cy")))
        assertEquals("Eli and 2 others watched", JourneyChoice.watchedBy(listOf("Eli", "Cy", "Ana")))
    }

    @Test
    fun `the words of a request`() {
        assertEquals("Request for library", JourneyChoice.requestLabel(null))
        assertEquals("On its way", JourneyChoice.requestLabel(JvAsk(JvAskState.QUEUED)))
        assertEquals("Not in library", JourneyChoice.noRequest(noir[2], isAdmin = false))
        assertEquals("Can't be fetched", JourneyChoice.noRequest(film(9, source = JvSource.MISSING), isAdmin = true))
        assertEquals("You have watched every film here", JourneyChoice.nothingReady(groups(noir.filter { it.seen }), true).first)
        assertTrue("Request" in JourneyChoice.nothingReady(groups(noir.filter { it.n == 3 }), true).second)
        assertFalse("Request" in JourneyChoice.nothingReady(groups(noir.filter { it.n == 3 }), false).second)
    }
}
