package com.github.damontecres.wholphin.jellytip.movienight

import com.github.damontecres.wholphin.jellytip.household.HouseholdPerson
import com.github.damontecres.wholphin.jellytip.household.HouseholdPick
import com.github.damontecres.wholphin.jellytip.household.HouseholdPicks
import com.github.damontecres.wholphin.jellytip.household.HouseholdSeen
import com.github.damontecres.wholphin.jellytip.household.HouseholdWhy
import com.github.damontecres.wholphin.jellytip.household.HouseholdWhyKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.UUID

class QuickNightTest {
    private val zone = ZoneId.of("Pacific/Auckland")
    private val ana = HouseholdPerson("a".repeat(32), "Ana")
    private val bo = HouseholdPerson("b".repeat(32), "Bo")
    private val cy = HouseholdPerson("c".repeat(32), "Cy")
    private val dee = HouseholdPerson("d".repeat(32), "Dee")
    private val everybody = listOf(ana, bo, cy, dee)

    private fun at(
        h: Int,
        m: Int,
        day: Int = 25,
    ): Long = ZonedDateTime.of(2026, 12, day, h, m, 0, 0, zone).toInstant().toEpochMilli()

    private fun film(
        n: Int,
        minutes: Int = 100,
        rating: Float? = 7f,
        genres: List<String> = listOf("Drama"),
        mine: Boolean = false,
    ) = QuickFilm(
        id = n.toString().padStart(32, '0'),
        uuid = UUID(0, n.toLong()),
        name = "Film $n",
        year = 2000 + n,
        runMs = minutes * 60_000L,
        rating = rating,
        genres = genres,
        tmdb = 1000 + n,
        mine = mine,
    )

    private fun id(n: Int) = n.toString().padStart(32, '0')

    private fun answer(
        vararg by: Pair<HouseholdPerson, List<Int>>,
        tmdb: Map<String, Set<Int>> = emptyMap(),
    ) = HouseholdSeen(everybody, by.associate { (p, films) -> p.id to films.map { id(it) }.toSet() }, tmdb)

    private val grownUps = everybody.associate { it.id to QuickProfile.FULL }

    /** Friday 8:00 pm; everybody can be checked and nobody else has seen anything, unless said otherwise. */
    private fun page(
        films: List<QuickFilm>,
        seen: HouseholdSeen? = answer(ana to emptyList(), bo to emptyList(), cy to emptyList(), dee to emptyList()),
        profiles: Map<String, QuickProfile> = grownUps,
        now: Long = at(20, 0),
    ): QuickState {
        val open = QuickNight.withPeople(QuickNight.open(ana.id, now, zone), everybody)
        return QuickNight.withFilms(QuickNight.withSeen(open, seen, profiles), films)
    }

    private fun counts(q: QuickState) = QuickNight.countParts(q).joinToString("") { it.first }

    private val five = (1..5).map { film(it) }

    // ---- the clock ----

    @Test
    fun `finish times are two half hours with room for a film`() {
        assertEquals(listOf(at(22, 0), at(22, 30)), QuickNight.finishChoices(at(20, 0), zone))
        assertEquals(listOf(at(22, 0), at(22, 30)), QuickNight.finishChoices(at(20, 15), zone))
        assertEquals(listOf(at(22, 30), at(23, 0)), QuickNight.finishChoices(at(20, 16), zone))
    }

    @Test
    fun `finish times go over midnight`() {
        assertEquals(listOf(at(0, 0, 26), at(0, 30, 26)), QuickNight.finishChoices(at(22, 10), zone))
        assertEquals(listOf(at(1, 30, 26), at(2, 0, 26)), QuickNight.finishChoices(at(23, 40), zone))
        val q = QuickNight.finish(page(listOf(film(1, 100), film(2, 160)), now = at(22, 10)), at(0, 30, 26))
        assertEquals(listOf("Film 1"), q.shown.map { it.name })
        assertEquals("Ends at 11:50 pm", QuickNight.ends(q.shown[0], q))
        assertTrue(counts(q), counts(q).contains("1 finishes by 12:30 am"))
    }

    @Test
    fun `a film without a runtime is never said to end in time`() {
        val q = page(listOf(film(1, 0), film(2), film(3)))
        assertNull(q.finishBy)
        assertEquals(3, q.shown.size)
        assertNull(QuickNight.ends(q.films.first { it.name == "Film 1" }, q))
        assertNull(QuickNight.runtime(0))
        val by = QuickNight.finish(q, at(22, 30))
        assertEquals(setOf("Film 2", "Film 3"), by.shown.map { it.name }.toSet())
    }

    @Test
    fun `the page starts with a time only when three films end by then`() {
        assertEquals(at(22, 30), page(five).finishBy)
        assertNull(page(listOf(film(1), film(2), film(3, 200), film(4, 200))).finishBy)
    }

    @Test
    fun `a chosen time is not changed by choosing people`() {
        val any = QuickNight.finish(page(five), null)
        assertNull(QuickNight.toggle(any, bo.id).finishBy)
    }

    @Test
    fun `the time the page started with is not changed by choosing people or by a late answer`() {
        // Four films end by 10:30 pm, the long one does not; Bo has seen two of the four
        val films = five.take(4) + film(5, 200)
        val saw = answer(ana to emptyList(), bo to listOf(1, 2), cy to emptyList(), dee to emptyList())
        val q = page(films, saw)
        assertEquals(at(22, 30), q.finishBy)
        val two = QuickNight.toggle(q, bo.id)
        assertEquals(at(22, 30), two.finishBy)
        assertEquals(setOf("Film 3", "Film 4"), two.shown.map { it.name }.toSet())
        assertEquals(QuickAction.ANY_TIME, QuickNight.action(two))
        // A late answer that leaves two films in time
        val open = QuickNight.withFilms(QuickNight.withPeople(QuickNight.open(ana.id, at(20, 0), zone), everybody), films)
        assertEquals(at(22, 30), open.finishBy)
        assertEquals(at(22, 30), QuickNight.withSeen(open, answer(ana to listOf(1, 2)), grownUps).finishBy)
        // Any time at the start stays too
        val few = page(listOf(film(1), film(2), film(3, 200), film(4, mine = true)))
        assertNull(few.finishBy)
        assertNull(QuickNight.toggle(QuickNight.toggle(few, bo.id), ana.id).finishBy)
        // Without any film yet there was no start
        assertEquals(at(22, 30), QuickNight.withFilms(page(emptyList()), five).finishBy)
    }

    @Test
    fun `the clock moves the end times and leaves the cards alone`() {
        val q = page(five)
        val later = QuickNight.tick(q, at(20, 55))
        assertEquals(q.slots, later.slots)
        assertEquals(q.choices, later.choices)
        assertEquals("Ends at 10:35 pm", QuickNight.ends(later.shown[0], later))
        assertEquals("After 10:30 pm", QuickNight.late(later.shown[0], later))
        // The line does not count a film that is late now
        assertEquals("5 films Ana has not seen · 0 finish by 10:30 pm", counts(later))
        val over = QuickNight.tick(later, at(22, 30))
        assertNull(over.finishBy)
        assertEquals(QuickNight.finishChoices(at(22, 30), zone), over.choices)
        assertEquals(q.slots, over.slots)
    }

    @Test
    fun `a finish time that has gone by gives new times instead of an empty page`() {
        val q = QuickNight.tick(page(five), at(22, 10))
        assertEquals(at(22, 30), q.finishBy)
        val r = QuickNight.finish(q, at(22, 0))
        assertNull(r.finishBy)
        assertEquals(listOf(at(0, 0, 26), at(0, 30, 26)), r.choices)
        assertEquals(3, r.shown.size)
    }

    // ---- who ----

    @Test
    fun `a film somebody chosen has seen is left out, by library id and by TMDB id`() {
        val s = answer(ana to emptyList(), bo to listOf(1), cy to emptyList(), tmdb = mapOf(cy.id to setOf(1002)))
        val q = page(five, s)
        assertEquals(5, q.pool.size)
        val bo2 = QuickNight.toggle(q, bo.id)
        assertEquals(setOf("Film 2", "Film 3", "Film 4", "Film 5"), bo2.pool.map { it.name }.toSet())
        assertEquals(setOf("Film 3", "Film 4", "Film 5"), QuickNight.toggle(bo2, cy.id).pool.map { it.name }.toSet())
    }

    @Test
    fun `a film only the signed-in person saw or started counts again when they are not watching`() {
        val q = page(listOf(film(1, mine = true), film(2), film(3), film(4)))
        assertFalse(q.pool.any { it.name == "Film 1" })
        val without = QuickNight.toggle(QuickNight.toggle(q, bo.id), ana.id)
        assertEquals(setOf(bo.id), without.chosen)
        assertEquals(setOf("Film 1", "Film 2", "Film 3", "Film 4"), without.pool.map { it.name }.toSet())
        assertTrue(counts(without), counts(without).startsWith("4 films Bo has not seen"))
        // Ticked again, their marks count again
        assertFalse(QuickNight.toggle(without, ana.id).pool.any { it.name == "Film 1" })
        // The household knows it too (watched elsewhere), and the other person's own marks still count
        val both = page(listOf(film(1), film(2), film(3)), answer(ana to listOf(1), bo to listOf(2)))
        assertEquals(setOf("Film 1", "Film 3"), QuickNight.toggle(QuickNight.toggle(both, bo.id), ana.id).pool.map { it.name }.toSet())
    }

    @Test
    fun `the last person stays chosen`() {
        val q = page(five)
        assertEquals(setOf(ana.id), QuickNight.toggle(q, ana.id).chosen)
        // Also when that is somebody else than the signed-in person
        val onlyBo = QuickNight.toggle(QuickNight.toggle(q, bo.id), ana.id)
        assertEquals(setOf(bo.id), QuickNight.toggle(onlyBo, bo.id).chosen)
    }

    @Test
    fun `without an answer nobody else can be chosen and the page says who was checked`() {
        val q = page(five + film(6, mine = true), seen = null, profiles = emptyMap())
        assertEquals("Could not check Bo and 2 others", QuickNight.note(q))
        assertEquals(everybody, QuickNight.chips(q))
        assertEquals(listOf(true, false, false, false), everybody.map { QuickNight.canChoose(q, it.id) })
        assertEquals(q, QuickNight.toggle(q, bo.id))
        assertEquals(5, q.pool.size)
        assertEquals("5 films not marked as seen by Ana · 5 finish by 10:30 pm · Showing 3 of 5", counts(q))
        // The same with one profile on the TV
        assertTrue(counts(QuickNight.withPeople(q, listOf(ana))).startsWith("5 films not marked as seen by Ana"))
    }

    @Test
    fun `the signed-in person missing from the answer is still checked by their own marks`() {
        val q = page(five + film(6, mine = true), answer(bo to listOf(1)))
        assertEquals(5, q.pool.size)
        assertEquals("Could not check Ana and 2 others", QuickNight.note(q))
        val two = QuickNight.toggle(q, bo.id)
        assertEquals(4, two.pool.size)
        assertTrue(counts(two), counts(two).startsWith("4 films not marked as seen by Ana or Bo"))
        // Only Bo, who was checked
        assertTrue(counts(QuickNight.toggle(two, ana.id)).startsWith("5 films Bo has not seen"))
    }

    @Test
    fun `without an answer for the signed-in person nobody is said not to have seen it`() {
        val q = page(five, answer(bo to emptyList(), cy to emptyList(), dee to emptyList()))
        val three = QuickNight.toggle(QuickNight.toggle(q, bo.id), cy.id)
        assertTrue(counts(three), counts(three).startsWith("5 films not marked as seen by Ana, Bo or Cy"))
        val four = QuickNight.toggle(three, dee.id)
        assertTrue(counts(four), counts(four).startsWith("5 films not marked as seen by Ana, Bo or 2 others"))
        val nameless = QuickNight.withPeople(page(five, seen = null, profiles = emptyMap()), emptyList())
        assertTrue(counts(nameless), counts(nameless).startsWith("5 films not marked as seen by you"))
    }

    @Test
    fun `a grown-up's profile that does not open every film is shown, cannot be chosen, and the reason is said`() {
        val rules = grownUps + (cy.id to QuickProfile.LIMITED)
        val q = page(five, profiles = rules)
        assertEquals(everybody, QuickNight.chips(q))
        assertFalse(QuickNight.canChoose(q, cy.id))
        assertEquals(q, QuickNight.toggle(q, cy.id))
        assertEquals("Cy can't open every film", QuickNight.note(q))
        val both = page(five, answer(ana to emptyList(), bo to emptyList(), cy to emptyList()), rules)
        assertEquals("Could not check Dee · Cy can't open every film", QuickNight.note(both))
        // Chosen when their rules change: taken off, with that reason only
        val late = QuickNight.withSeen(QuickNight.toggle(page(five), cy.id), answer(ana to emptyList(), bo to emptyList(), cy to emptyList(), dee to emptyList()), rules)
        assertEquals(setOf(ana.id), late.chosen)
        assertEquals("Cy can't open every film", QuickNight.note(late))
    }

    @Test
    fun `somebody the server could not read is named and cannot be chosen`() {
        val q = page(five, answer(ana to emptyList(), bo to emptyList(), dee to emptyList()))
        assertFalse(QuickNight.canChoose(q, cy.id))
        assertEquals("Could not check Cy", QuickNight.note(q))
        val chosen = QuickNight.toggle(q, bo.id)
        val gone = QuickNight.withSeen(chosen, answer(ana to emptyList()), grownUps)
        assertEquals(setOf(ana.id), gone.chosen)
        assertEquals("Could not check Bo", QuickNight.note(gone))
    }

    @Test
    fun `a kid's profile is not offered and one with unknown rules cannot be chosen`() {
        val q = page(five, profiles = mapOf(ana.id to QuickProfile.FULL, bo.id to QuickProfile.KID, cy.id to QuickProfile.FULL))
        assertEquals(listOf(ana, cy, dee), QuickNight.chips(q))
        assertFalse(QuickNight.canChoose(q, bo.id))
        assertFalse(QuickNight.canChoose(q, dee.id))
        assertEquals("Could not check Dee", QuickNight.note(q))
    }

    // ---- the cards ----

    @Test
    fun `genres the reason already names are not said twice`() {
        val genres = listOf("Crime", "Thriller", "Drama", "Mystery")
        assertEquals("Crime, Thriller, Drama", QuickNight.genreLine(genres, null))
        assertEquals("Crime, Thriller, Drama", QuickNight.genreLine(genres, "On Ana's list"))
        assertEquals("Crime, Thriller, Drama", QuickNight.genreLine(genres, "Ana: Christopher Montclair · Bo: Comedy"))
        assertNull(QuickNight.genreLine(genres, "Fits you both: Crime, Thriller"))
        assertNull(QuickNight.genreLine(genres, "Ana: Science Fiction · Bo: Drama"))
        assertNull(QuickNight.genreLine(emptyList(), null))
    }

    @Test
    fun `the order holds for a day and is another one on another day`() {
        val films = (1..40).map { film(it) }
        val today = QuickNight.rank(films, 100)
        assertEquals(today, QuickNight.rank(films.shuffled(), 100))
        assertNotEquals(today.map { it.id }, QuickNight.rank(films, 101).map { it.id })
        // The nudge never lifts a much weaker film over a good one
        val mixed = QuickNight.rank(listOf(film(1, rating = 6f), film(2, rating = 8f), film(3, rating = null)), 7)
        assertEquals("Film 2", mixed.first().name)
    }

    @Test
    fun `two library entries of one film are one, with the marks of both`() {
        val hd = film(1)
        val uhd = film(6).copy(tmdb = hd.tmdb)
        val q = page(listOf(uhd, hd, film(2), film(3)))
        assertEquals(setOf(id(1), id(2), id(3)), q.pool.map { it.id }.toSet())
        assertEquals(q.films, page(listOf(film(3), hd, film(2), uhd)).films)
        // Seen, or started, as the other one
        assertEquals(setOf(id(2), id(3)), page(listOf(hd, uhd.copy(mine = true), film(2), film(3))).pool.map { it.id }.toSet())
        val byCopy = QuickNight.toggle(page(listOf(hd, uhd, film(2), film(3)), answer(ana to emptyList(), bo to listOf(6))), bo.id)
        assertEquals(setOf(id(2), id(3)), byCopy.pool.map { it.id }.toSet())
        assertEquals(setOf(id(2), id(3)), QuickNight.withPlayed(q, id(6)).pool.map { it.id }.toSet())
        // Not known is not the same
        assertEquals(4, page(listOf(film(1).copy(tmdb = null), film(2).copy(tmdb = null), film(3).copy(tmdb = 0), film(4).copy(tmdb = 0))).films.size)
    }

    @Test
    fun `a film started from here stays away after start again, whoever is ticked`() {
        val q = QuickNight.withPlayed(page(five.take(3)), id(1))
        val none = QuickNight.pass(QuickNight.pass(q, q.slots.indexOf(id(2))), q.slots.indexOf(id(3)))
        assertEquals(QuickAction.AGAIN, QuickNight.action(none))
        val again = QuickNight.act(none, 0)
        assertEquals(setOf(id(2), id(3)), again.shown.map { it.id }.toSet())
        assertEquals(setOf(id(2), id(3)), QuickNight.toggle(QuickNight.toggle(again, bo.id), ana.id).pool.map { it.id }.toSet())
    }

    @Test
    fun `three films of three genres before two alike`() {
        val films =
            listOf(
                film(1, rating = 9.9f, genres = listOf("Crime", "Thriller")),
                film(2, rating = 9.8f, genres = listOf("Thriller")),
                film(3, rating = 7f, genres = listOf("Comedy")),
                film(4, rating = 5f, genres = listOf("Mystery")),
            )
        val q = page(films)
        assertEquals(3, q.shown.map { it.genres.first() }.toSet().size)
        assertEquals(setOf("Comedy", "Mystery"), q.shown.drop(1).map { it.genres.first() }.toSet())
    }

    @Test
    fun `pass changes that one card and nothing comes back by itself`() {
        val q = page(five)
        val p = QuickNight.pass(q, 1)
        assertEquals(q.slots[0], p.slots[0])
        assertEquals(q.slots[2], p.slots[2])
        assertNotEquals(q.slots[1], p.slots[1])
        val again = QuickNight.pass(p, 1)
        assertFalse(again.slots[1] in setOf(q.slots[1], p.slots[1]))
        assertEquals(5, (again.shown.map { it.id } + again.passed).toSet().size)
        assertEquals("5 films Ana has not seen · 5 finish by 10:30 pm · Showing 3 of 5", counts(again))
        assertEquals("Own library", QuickNight.note(again))
    }

    @Test
    fun `when the films run out the same place offers to start again and is filled first`() {
        var q = page(five.take(3))
        q = QuickNight.pass(q, 2)
        assertNull(q.slots[2])
        assertEquals(2, q.shown.size)
        assertEquals(QuickAction.AGAIN, QuickNight.action(q))
        q = QuickNight.pass(QuickNight.pass(q, 0), 1)
        assertTrue(q.shown.isEmpty())
        assertEquals(1, q.anchor)
        assertEquals(QuickAction.AGAIN, QuickNight.action(q))
        val back = QuickNight.act(q, 1)
        assertEquals(3, back.shown.size)
        assertTrue(back.passed.isEmpty())
    }

    @Test
    fun `an empty place always gets a film from any time`() {
        val q = QuickNight.finish(page(listOf(film(1, 100), film(2, 200), film(3, 210))), at(22, 0))
        assertEquals(1, q.shown.size)
        assertEquals(QuickAction.ANY_TIME, QuickNight.action(q))
        assertEquals("Nothing else ends by 10:00 pm", QuickNight.emptyText(q).first)
        // One film more for two empty places: the place that was pressed gets it
        val one = q.copy(pool = q.pool.filter { it.name != "Film 3" })
        for (slot in q.slots.indices.filter { q.slots[it] == null }) {
            val two = QuickNight.act(one, slot)
            assertNull(two.finishBy)
            assertEquals("Film 2", two.film(slot)?.name)
        }
    }

    @Test
    fun `under 100m offers only shorter films and never one of unknown length`() {
        val q = QuickNight.short(page(listOf(film(1, 99), film(2, 100), film(3, 0), film(4, 80), film(5, 150))), true)
        assertEquals(setOf("Film 1", "Film 4"), q.shown.map { it.name }.toSet())
        assertEquals(2, QuickNight.fitting(q))
        assertEquals(setOf("Film 1", "Film 4"), QuickNight.shortlist(q).map { it.name }.toSet())
        assertEquals(QuickAction.ANY_LENGTH, QuickNight.action(q))
        assertEquals("Nothing else under 100m", QuickNight.emptyText(q).first)
        val any = QuickNight.finish(q, null)
        assertEquals("5 films Ana has not seen · 2 under 100m · Showing 2 of 2", counts(any))
        // Passed on and nothing short left: the same place starts again
        val passed = QuickNight.pass(q, q.slots.indexOfFirst { it == id(1) })
        assertEquals(QuickAction.AGAIN, QuickNight.action(passed))
    }

    @Test
    fun `any length fills the place that was pressed, also beside a finish time`() {
        val q = QuickNight.short(QuickNight.finish(page(listOf(film(1, 90), film(2, 110), film(3, 200))), at(22, 0)), true)
        assertEquals("3 films Ana has not seen · 1 under 100m finishes by 10:00 pm · Showing 1 of 1", counts(q))
        val slot = q.slots.indexOfLast { it == null }
        val more = QuickNight.act(q, slot)
        assertEquals(false, more.short)
        assertEquals("the finish time stays", at(22, 0), more.finishBy)
        assertEquals("Film 2", more.film(slot)?.name)
        // Too long and too late: first the length, then the time
        val none = QuickNight.short(QuickNight.finish(page(listOf(film(3, 200))), at(22, 0)), true)
        assertEquals(QuickAction.ANY_LENGTH, QuickNight.action(none))
        val late = QuickNight.act(none, 1)
        assertEquals(QuickAction.ANY_TIME, QuickNight.action(late))
        assertEquals(1, QuickNight.act(late, 1).shown.size)
    }

    @Test
    fun `a short film that ends too late leads to any time, and the length stays chosen`() {
        val q = QuickNight.short(QuickNight.finish(page(listOf(film(1, 95), film(2, 150))), at(21, 0)), true)
        assertEquals(QuickAction.ANY_TIME, QuickNight.action(q))
        val any = QuickNight.act(q, 0)
        assertEquals(true, any.short)
        assertEquals("Film 1", any.film(0)?.name)
    }

    @Test
    fun `a late film passed on still leaves a button in its place`() {
        val late = QuickNight.tick(QuickNight.finish(page(listOf(film(1))), at(22, 0)), at(20, 40))
        assertEquals(1, late.shown.size)
        val slot = late.slots.indexOfFirst { it != null }
        assertEquals(QuickAction.ANY_TIME, QuickNight.action(QuickNight.pass(late, slot)))
    }

    @Test
    fun `nothing for everybody leads to fewer people, nothing at all to another look`() {
        val q = QuickNight.toggle(page(five, answer(ana to emptyList(), bo to listOf(1, 2, 3, 4, 5))), bo.id)
        assertEquals(QuickAction.ONLY_ME, QuickNight.action(q))
        assertEquals("Only Ana", QuickNight.actionLabel(q, QuickAction.ONLY_ME))
        assertEquals("0 films neither has seen", counts(q).substringBefore(" ·"))
        assertEquals(setOf(ana.id), QuickNight.act(q, 0).chosen)
        assertEquals(3, QuickNight.act(q, 0).shown.size)
        assertEquals(QuickAction.RETRY, QuickNight.action(page(emptyList())))
    }

    @Test
    fun `loading and failed have a button, and a failed reload keeps the films`() {
        val open = QuickNight.open(ana.id, at(20, 0), zone)
        assertEquals(QuickAction.WAIT, QuickNight.action(open))
        val failed = QuickNight.failed(open)
        assertEquals(QuickAction.RETRY, QuickNight.action(failed))
        assertEquals("Try again", QuickNight.actionLabel(failed, QuickAction.RETRY))
        assertEquals(QuickLoad.LOADING, QuickNight.act(failed, 0).load)
        assertEquals(3, QuickNight.failed(page(five)).shown.size)
    }

    @Test
    fun `a film played in between makes room and the others stay`() {
        val q = page(five)
        val gone = q.shown[0]
        val r = QuickNight.withFilms(q, five.map { if (it.id == gone.id) it.copy(mine = true) else it })
        assertFalse(r.slots.contains(gone.id))
        assertEquals(q.slots.drop(1), r.slots.drop(1))
        assertEquals(3, r.shown.size)
    }

    @Test
    fun `a late answer about the others changes only the cards it rules out`() {
        val open = QuickNight.withPeople(QuickNight.open(ana.id, at(20, 0), zone), everybody)
        // Passing and starting again leaves an order on screen that is not the ranking's
        var q = QuickNight.pass(QuickNight.withFilms(open, (1..8).map { film(it) }), 0)
        q = q.copy(passed = emptySet())
        val out = q.shown[1].tmdb!! - 1000
        val late = QuickNight.withSeen(q, answer(ana to listOf(out), bo to emptyList()), grownUps)
        assertEquals(q.slots[0], late.slots[0])
        assertEquals(q.slots[2], late.slots[2])
        assertNotEquals(q.slots[1], late.slots[1])
        assertEquals(3, late.shown.size)
    }

    // ---- the words ----

    @Test
    fun `the counts line for one, two and more people`() {
        var q = page((1..18).map { film(it, if (it <= 12) 100 else 200) })
        assertEquals("18 films Ana has not seen · 12 finish by 10:30 pm · Showing 3 of 12", counts(q))
        assertEquals("Own library · 9 more ready", QuickNight.note(q))
        q = QuickNight.toggle(q, bo.id)
        assertEquals("18 films neither has seen · 12 finish by 10:30 pm · Showing 3 of 12", counts(q))
        q = QuickNight.finish(QuickNight.toggle(q, cy.id), null)
        assertEquals("18 films Ana, Bo and Cy have not seen · Showing 3 of 18", counts(q))
        q = QuickNight.toggle(q, dee.id)
        assertEquals("18 films Ana, Bo and 2 others have not seen · Showing 3 of 18", counts(q))
        assertEquals("1 film Ana has not seen · Showing 1 of 1", counts(page(listOf(film(1)))))
    }

    @Test
    fun `runtime and rating`() {
        assertEquals("2h 4m", QuickNight.runtime(124 * 60_000L))
        assertEquals("48m", QuickNight.runtime(48 * 60_000L))
        assertEquals("8.0", QuickNight.rating(8f))
        assertNull(QuickNight.rating(null))
    }

    // ---- picks ----

    private fun pick(
        n: Int,
        score: Float,
        vararg why: HouseholdWhy,
    ) = HouseholdPick(id(n), 1000 + n, score, emptyMap(), why.toList())

    private fun why(
        kind: HouseholdWhyKind,
        name: String,
        vararg who: HouseholdPerson,
    ) = HouseholdWhy(kind, name, who.map { it.id }.toSet())

    @Test
    fun `picks order by score plus day nudge of at most 0_05, unscored films after in today's order`() {
        val films =
            listOf(
                film(1, rating = 9.9f, genres = listOf("Crime")),
                film(2, rating = 9.0f, genres = listOf("Comedy")),
                film(3, rating = 5.0f, genres = listOf("Drama")),
                film(4, rating = 5.2f, genres = listOf("Mystery")),
                film(5, rating = 8.0f, genres = listOf("Action")),
            )
        val today = page(films)
        assertNull(QuickNight.why(today.shown[0], today))
        // Film 3 and 4 have low ratings but are scored; film 1, 2, 5 are unscored
        val picks =
            HouseholdPicks(
                users = setOf(ana.id),
                unknown = emptySet(),
                films = listOf(pick(4, 0.90f), pick(3, 0.84f)),
            )
        val ranked = QuickNight.withPicks(today, picks)
        // Scored films come first (0.90 beats 0.84 even with max 0.05 nudge), then unscored in today's order
        val expectedUnscored = today.pool.filter { it.id !in setOf(id(3), id(4)) }.map { it.id }
        assertEquals(listOf(id(4), id(3)) + expectedUnscored, ranked.pool.map { it.id })
        // Close scores (same score across many films) vary from one day to another
        val equal = (1..25).map { film(it) }
        val equalPicks = HouseholdPicks(setOf(ana.id), emptySet(), (1..25).map { pick(it, 0.8f) })
        val d1 = QuickNight.withPicks(page(equal, now = at(20, 0, day = 25)), equalPicks).pool.map { it.id }
        val d2 = QuickNight.withPicks(page(equal, now = at(20, 0, day = 26)), equalPicks).pool.map { it.id }
        assertNotEquals(d1, d2)
    }

    @Test
    fun `picks for Ana, Bo and both give different cards`() {
        val genres = listOf("Crime", "Comedy", "Mystery", "Drama", "Sci-Fi", "Horror", "Action", "Western", "Fantasy")
        val films = (1..9).map { film(it, genres = listOf(genres[it - 1])) }
        val base = page(films)
        val picksAna = HouseholdPicks(setOf(ana.id), emptySet(), listOf(pick(1, 0.99f), pick(2, 0.90f), pick(3, 0.80f)))
        val picksBoth = HouseholdPicks(setOf(ana.id, bo.id), emptySet(), listOf(pick(4, 0.99f), pick(5, 0.90f), pick(6, 0.80f)))
        val picksBo = HouseholdPicks(setOf(bo.id), emptySet(), listOf(pick(7, 0.99f), pick(8, 0.90f), pick(9, 0.80f)))

        val forAna = QuickNight.withPicks(base, picksAna)
        assertEquals(setOf(id(1), id(2), id(3)), forAna.shown.map { it.id }.toSet())

        val forBoth = QuickNight.withPicks(QuickNight.toggle(forAna, bo.id), picksBoth)
        assertEquals(setOf(id(4), id(5), id(6)), forBoth.shown.map { it.id }.toSet())

        val forBo = QuickNight.withPicks(QuickNight.toggle(forBoth, ana.id), picksBo)
        assertEquals(setOf(id(7), id(8), id(9)), forBo.shown.map { it.id }.toSet())
    }

    @Test
    fun `wrong-set, failed and late picks answers`() {
        val genres = listOf("Crime", "Comedy", "Mystery", "Drama", "Sci-Fi", "Horror")
        val films = (1..6).map { film(it, rating = 9f - it * 0.5f, genres = listOf(genres[it - 1])) }
        val base = page(films)
        val picksBoth = HouseholdPicks(setOf(ana.id, bo.id), emptySet(), listOf(pick(6, 0.99f), pick(5, 0.90f), pick(4, 0.80f)))
        val picksAna = HouseholdPicks(setOf(ana.id), emptySet(), listOf(pick(6, 0.99f)))

        // Wrong-set answer is ignored
        assertEquals(base, QuickNight.withPicks(base, picksBoth))

        // While picking for Ana and Bo, an answer for Ana alone is ignored and loading stays
        val waiting = QuickNight.startPicking(QuickNight.toggle(base, bo.id))
        assertTrue(waiting.picking)
        assertEquals(QuickAction.WAIT, QuickNight.action(waiting))
        assertEquals("Finding films for Ana and Bo", QuickNight.pickingText(waiting))
        assertEquals(waiting, QuickNight.withPicks(waiting, picksAna))

        // Failed answer (null) shows today's order with no why line
        val failed = QuickNight.withPicks(waiting, null)
        assertFalse(failed.picking)
        assertNull(failed.picks)
        assertEquals(3, failed.shown.size)
        assertNull(QuickNight.why(failed.shown[0], failed))

        // Timed out after 4 s: shows today's order; a late answer does not move cards
        val timedOut = QuickNight.picksTimedOut(waiting)
        assertFalse(timedOut.picking)
        assertTrue(timedOut.picksTimedOut)
        val fallbackSlots = timedOut.slots
        val afterLate = QuickNight.withPicks(timedOut, picksBoth)
        assertEquals(fallbackSlots, afterLate.slots)
        assertNull(afterLate.picks)

        // Next change resets timeout so the kept answer applies immediately
        val again = QuickNight.withPicks(QuickNight.toggle(QuickNight.toggle(afterLate, bo.id), bo.id), picksBoth)
        assertEquals(setOf(id(4), id(5), id(6)), again.shown.map { it.id }.toSet())
    }

    @Test
    fun `passed and played films stay out and chosen finish time stays across picks changes`() {
        val genres = listOf("Crime", "Comedy", "Mystery", "Drama", "Sci-Fi", "Horror")
        val films = (1..6).map { film(it, minutes = if (it == 6) 200 else 100, genres = listOf(genres[it - 1])) }
        var q = QuickNight.finish(page(films), at(22, 0))
        val passedId = q.shown[0].id
        q = QuickNight.pass(q, 0)
        val playedId = q.shown[1].id
        q = QuickNight.withPlayed(q, playedId)

        val picksBoth =
            HouseholdPicks(
                users = setOf(ana.id, bo.id),
                unknown = emptySet(),
                films = listOf(pick(passedId.toInt(), 0.99f), pick(playedId.toInt(), 0.98f), pick(6, 0.97f)),
            )
        val changed = QuickNight.withPicks(QuickNight.toggle(q, bo.id), picksBoth)
        assertEquals(at(22, 0), changed.finishBy)
        assertFalse(passedId in changed.slots)
        assertFalse(playedId in changed.slots)
        assertFalse(changed.pool.any { it.id == playedId })
        // Film 6 does not finish by 10:00 pm
        assertFalse(id(6) in changed.slots)
    }

    @Test
    fun `why line and unknown history note follow the contract`() {
        val films = (1..5).map { film(it) }
        val base = page(films)

        // One person: genre and list
        val p1 =
            HouseholdPicks(
                setOf(ana.id),
                emptySet(),
                listOf(
                    pick(1, 0.9f, why(HouseholdWhyKind.GENRE, "Crime", ana), why(HouseholdWhyKind.PERSON, "Maren Sol", ana)),
                    pick(2, 0.8f, why(HouseholdWhyKind.LIST, "", ana), why(HouseholdWhyKind.GENRE, "Drama", ana)),
                    pick(3, 0.7f),
                ),
            )
        val q1 = QuickNight.withPicks(base, p1)
        assertEquals("For Ana: Crime, Maren Sol", QuickNight.why(films[0], q1))
        assertEquals("On Ana's list", QuickNight.why(films[1], q1))
        assertNull(QuickNight.why(films[2], q1))
        assertNull(QuickNight.why(films[3], q1))

        // Two people: common, nothing in common, list, both lists
        val two = QuickNight.toggle(base, bo.id)
        val p2 =
            HouseholdPicks(
                setOf(ana.id, bo.id),
                emptySet(),
                listOf(
                    pick(1, 0.9f, why(HouseholdWhyKind.GENRE, "Crime", ana, bo), why(HouseholdWhyKind.GENRE, "Mystery", ana, bo)),
                    pick(2, 0.8f, why(HouseholdWhyKind.GENRE, "Crime", ana), why(HouseholdWhyKind.GENRE, "Comedy", bo)),
                    pick(3, 0.7f, why(HouseholdWhyKind.LIST, "", ana)),
                    pick(4, 0.6f, why(HouseholdWhyKind.LIST, "", ana), why(HouseholdWhyKind.GENRE, "Comedy", bo)),
                    pick(5, 0.5f, why(HouseholdWhyKind.LIST, "", ana, bo)),
                ),
            )
        val q2 = QuickNight.withPicks(two, p2)
        assertEquals("Fits you both: Crime, Mystery", QuickNight.why(films[0], q2))
        assertEquals("Ana: Crime · Bo: Comedy", QuickNight.why(films[1], q2))
        assertEquals("On Ana's list", QuickNight.why(films[2], q2))
        assertEquals("On Ana's list · Bo: Comedy", QuickNight.why(films[3], q2))
        assertEquals("On both lists", QuickNight.why(films[4], q2))

        // A reason for one only, or none: high for both is said, from the fit; not when one of them is lower
        fun fit(
            n: Int,
            a: Float,
            b: Float,
            vararg w: HouseholdWhy,
        ) = pick(n, 0.9f, *w).copy(fit = mapOf(ana.id to a, bo.id to b))
        val crime = why(HouseholdWhyKind.GENRE, "Crime", ana)
        val strong =
            QuickNight.withPicks(
                two,
                HouseholdPicks(
                    setOf(ana.id, bo.id),
                    emptySet(),
                    listOf(
                        fit(1, 0.95f, 0.8f, crime),
                        fit(2, 0.95f, 0.79f, crime),
                        fit(3, 0.9f, 0.9f),
                        fit(4, 0.9f, 0.9f, crime, why(HouseholdWhyKind.GENRE, "Comedy", bo)),
                        fit(5, 0.9f, 0.9f, why(HouseholdWhyKind.LIST, "", ana)),
                    ),
                ),
            )
        assertEquals("Strong match for you both", QuickNight.why(films[0], strong))
        assertEquals("Ana: Crime", QuickNight.why(films[1], strong))
        assertEquals("Strong match for you both", QuickNight.why(films[2], strong))
        assertEquals("Ana: Crime · Bo: Comedy", QuickNight.why(films[3], strong))
        assertEquals("On Ana's list", QuickNight.why(films[4], strong))

        // Three and four people
        val three = QuickNight.toggle(two, cy.id)
        val q3 = QuickNight.withPicks(three, HouseholdPicks(setOf(ana.id, bo.id, cy.id), emptySet(), listOf(pick(1, 0.9f, why(HouseholdWhyKind.GENRE, "Crime", ana, bo, cy)))))
        assertEquals("Fits all three: Crime", QuickNight.why(films[0], q3))
        val four = QuickNight.toggle(three, dee.id)
        val q4 = QuickNight.withPicks(four, HouseholdPicks(setOf(ana.id, bo.id, cy.id, dee.id), emptySet(), listOf(pick(1, 0.9f, why(HouseholdWhyKind.GENRE, "Crime", ana, bo, cy, dee)))))
        assertEquals("Fits everyone: Crime", QuickNight.why(films[0], q4))

        // Unknown person among the chosen: note line says so, why speaks only for known people
        val qUnk =
            QuickNight.withPicks(
                three,
                HouseholdPicks(
                    setOf(ana.id, bo.id, cy.id),
                    setOf(cy.id),
                    listOf(pick(1, 0.9f, why(HouseholdWhyKind.GENRE, "Crime", ana, bo))),
                ),
            )
        assertEquals("Not enough history for Cy yet", QuickNight.note(qUnk))
        assertEquals("Fits Ana and Bo: Crime", QuickNight.why(films[0], qUnk))
    }

    @Test
    fun `picking text names one, two, three and more people`() {
        val base = page(five)
        assertEquals("Finding films for Ana", QuickNight.pickingText(base))
        val two = QuickNight.toggle(base, bo.id)
        assertEquals("Finding films for Ana and Bo", QuickNight.pickingText(two))
        val three = QuickNight.toggle(two, cy.id)
        assertEquals("Finding films for Ana, Bo and Cy", QuickNight.pickingText(three))
        val four = QuickNight.toggle(three, dee.id)
        assertEquals("Finding films for Ana, Bo and 2 others", QuickNight.pickingText(four))
    }

    @Test
    fun `vote shortlist starts with shown cards then next fitting films in chosen order`() {
        val genres = listOf("Crime", "Comedy", "Mystery", "Drama", "Sci-Fi", "Horror", "Action")
        val films = (1..7).map { film(it, minutes = if (it == 4) 200 else 100, genres = listOf(genres[it - 1])) }
        val picks =
            HouseholdPicks(
                setOf(ana.id, bo.id),
                emptySet(),
                listOf(pick(7, 0.99f), pick(6, 0.90f), pick(5, 0.80f), pick(4, 0.70f), pick(3, 0.60f), pick(2, 0.50f), pick(1, 0.40f)),
            )
        var q = QuickNight.withPicks(QuickNight.toggle(page(films), bo.id), picks)
        // Pass film 5 (in slot 2), play film 3; film 4 is too long for 10:30 pm
        q = QuickNight.withPlayed(QuickNight.pass(q, 2), id(3))
        val list = QuickNight.shortlist(q, MovieNight.TV_SHORTLIST).map { it.id }
        assertEquals(q.shown.map { it.id }, list.take(3))
        // Film 7, 6, 2 are shown; next fitting unpassed/unplayed is film 1 (film 5 passed, film 4 too long, film 3 played)
        assertEquals(listOf(id(7), id(6), id(2), id(1)), list)
    }

    @Test
    fun `failed load clears picking and restores cards`() {
        val waiting = QuickNight.startPicking(page(five))
        assertTrue(waiting.picking)
        assertTrue(waiting.shown.isEmpty())
        val after = QuickNight.failed(waiting)
        assertFalse(after.picking)
        assertEquals(QuickLoad.READY, after.load)
        assertEquals(3, after.shown.size)
    }

    @Test
    fun `loaded keeps qualifying shown cards and fills only empty places from new picks`() {
        val genres = listOf("Crime", "Comedy", "Mystery", "Drama", "Sci-Fi", "Horror", "Action")
        val films = (1..7).map { film(it, genres = listOf(genres[it - 1])) }
        val base = page(films)
        val keep0 = base.slots[0]!!
        val gone1 = base.slots[1]!!
        val keep2 = base.slots[2]!!
        val topPick = (1..7).first { id(it) !in base.slots }
        val newPicks = HouseholdPicks(setOf(ana.id), emptySet(), listOf(pick(topPick, 0.99f)))
        val updated = films.map { if (it.id == gone1) it.copy(mine = true) else it }
        val reloaded = QuickNight.loaded(base, updated, picksFor = setOf(ana.id), picks = newPicks)
        assertEquals(keep0, reloaded.slots[0])
        assertEquals(id(topPick), reloaded.slots[1])
        assertEquals(keep2, reloaded.slots[2])
        assertEquals(newPicks, reloaded.picks)
    }

    @Test
    fun `an unreadable account is not also called not enough history`() {
        val twoPeople = listOf(ana, bo)
        val open = QuickNight.withPeople(QuickNight.open(ana.id, at(20, 0), zone), twoPeople)
        val seen = HouseholdSeen(twoPeople, mapOf(bo.id to emptySet()), emptyMap())
        val profiles = mapOf(ana.id to QuickProfile.FULL, bo.id to QuickProfile.FULL)
        val q = QuickNight.withFilms(QuickNight.withSeen(open, seen, profiles), five)
        val onlyMe = QuickNight.withPicks(q, HouseholdPicks(setOf(ana.id), setOf(ana.id), emptyList()))
        assertEquals("Could not check Ana", QuickNight.note(onlyMe))
        val both = QuickNight.withPicks(QuickNight.toggle(q, bo.id), HouseholdPicks(setOf(ana.id, bo.id), setOf(ana.id, bo.id), emptyList()))
        assertEquals("Could not check Ana · Not enough history for Bo yet", QuickNight.note(both))
    }

    @Test
    fun `a person in picks failed is named as could not check once and left out of card reasons`() {
        val films = (1..5).map { film(it) }
        val base = page(films)
        val three = QuickNight.toggle(QuickNight.toggle(base, bo.id), cy.id)

        // Cy is known in seen, but failed in picks: named as "Could not check Cy" and treated like unknown in reasons
        val qFailed =
            QuickNight.withPicks(
                three,
                HouseholdPicks(
                    users = setOf(ana.id, bo.id, cy.id),
                    unknown = emptySet(),
                    films =
                        listOf(
                            pick(1, 0.9f, why(HouseholdWhyKind.GENRE, "Crime", ana, bo)),
                            pick(2, 0.8f, why(HouseholdWhyKind.LIST, "", ana, bo)),
                        ),
                    failed = setOf(cy.id),
                ),
            )
        assertEquals("Could not check Cy", QuickNight.note(qFailed))
        assertEquals("Fits Ana and Bo: Crime", QuickNight.why(films[0], qFailed))
        assertEquals("On Ana's and Bo's lists", QuickNight.why(films[1], qFailed))

        // Failed and unknown together
        val qMixed =
            QuickNight.withPicks(
                three,
                HouseholdPicks(
                    users = setOf(ana.id, bo.id, cy.id),
                    unknown = setOf(bo.id),
                    films = listOf(pick(1, 0.9f, why(HouseholdWhyKind.GENRE, "Crime", ana))),
                    failed = setOf(cy.id),
                ),
            )
        assertEquals("Could not check Cy · Not enough history for Bo yet", QuickNight.note(qMixed))
        assertEquals("For Ana: Crime", QuickNight.why(films[0], qMixed))

        // Unreadable in both seen and picks failed: named once
        val twoPeople = listOf(ana, bo)
        val open = QuickNight.withPeople(QuickNight.open(ana.id, at(20, 0), zone), twoPeople)
        val seen = HouseholdSeen(twoPeople, mapOf(bo.id to emptySet()), emptyMap())
        val profiles = mapOf(ana.id to QuickProfile.FULL, bo.id to QuickProfile.FULL)
        val qMe = QuickNight.withFilms(QuickNight.withSeen(open, seen, profiles), five)
        val qMeFailed = QuickNight.withPicks(qMe, HouseholdPicks(setOf(ana.id), emptySet(), emptyList(), failed = setOf(ana.id)))
        assertEquals("Could not check Ana", QuickNight.note(qMeFailed))

        // Only chosen person failed: no card reason
        val qOnly =
            QuickNight.withPicks(
                base,
                HouseholdPicks(setOf(ana.id), emptySet(), listOf(pick(1, 0.9f, why(HouseholdWhyKind.GENRE, "Crime", ana))), failed = setOf(ana.id)),
            )
        assertEquals("Could not check Ana", QuickNight.note(qOnly))
        assertNull(QuickNight.why(films[0], qOnly))
    }

    @Test
    fun `list reason says on everyone's list for three or more chosen people`() {
        val films = (1..5).map { film(it) }
        val base = page(films)
        val three = QuickNight.toggle(QuickNight.toggle(base, bo.id), cy.id)
        val q3 =
            QuickNight.withPicks(
                three,
                HouseholdPicks(setOf(ana.id, bo.id, cy.id), emptySet(), listOf(pick(1, 0.9f, why(HouseholdWhyKind.LIST, "", ana, bo, cy)))),
            )
        assertEquals("On everyone's list", QuickNight.why(films[0], q3))

        val four = QuickNight.toggle(three, dee.id)
        val q4 =
            QuickNight.withPicks(
                four,
                HouseholdPicks(setOf(ana.id, bo.id, cy.id, dee.id), emptySet(), listOf(pick(1, 0.9f, why(HouseholdWhyKind.LIST, "", ana, bo, cy, dee)))),
            )
        assertEquals("On everyone's list", QuickNight.why(films[0], q4))

        val q4Unk =
            QuickNight.withPicks(
                four,
                HouseholdPicks(setOf(ana.id, bo.id, cy.id, dee.id), setOf(dee.id), listOf(pick(1, 0.9f, why(HouseholdWhyKind.LIST, "", ana, bo, cy)))),
            )
        assertEquals("On Ana's and 2 others' lists", QuickNight.why(films[0], q4Unk))
    }
}
