package com.github.damontecres.wholphin.jellytip.movienight

import com.github.damontecres.wholphin.jellytip.household.HouseholdPerson
import com.github.damontecres.wholphin.jellytip.household.HouseholdSeen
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

    private val grownUps = everybody.associate { it.id to true }

    /** Friday 8:00 pm; everybody can be checked and nobody else has seen anything, unless said otherwise. */
    private fun page(
        films: List<QuickFilm>,
        seen: HouseholdSeen? = answer(ana to emptyList(), bo to emptyList(), cy to emptyList(), dee to emptyList()),
        adults: Map<String, Boolean> = grownUps,
        now: Long = at(20, 0),
    ): QuickState {
        val open = QuickNight.withPeople(QuickNight.open(ana.id, now, zone), everybody)
        return QuickNight.withFilms(QuickNight.withSeen(open, seen, adults), films)
    }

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
        assertTrue(QuickNight.counts(q), QuickNight.counts(q).contains("1 finishes by 12:30 am"))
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
    fun `the clock moves the end times and leaves the cards alone`() {
        val q = page(five)
        val later = QuickNight.tick(q, at(20, 55))
        assertEquals(q.slots, later.slots)
        assertEquals(q.choices, later.choices)
        assertEquals("Ends at 10:35 pm", QuickNight.ends(later.shown[0], later))
        assertEquals("After 10:30 pm", QuickNight.late(later.shown[0], later))
        // The line does not count a film that is late now
        assertEquals("5 films Ana has not seen · 0 finish by 10:30 pm", QuickNight.counts(later))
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
        assertTrue(QuickNight.counts(without), QuickNight.counts(without).startsWith("4 films Bo has not seen"))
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
        val q = page(five + film(6, mine = true), seen = null, adults = emptyMap())
        assertEquals("Only checked for Ana", QuickNight.note(q))
        assertEquals(everybody, QuickNight.chips(q))
        assertEquals(listOf(true, false, false, false), everybody.map { QuickNight.canChoose(q, it.id) })
        assertEquals(q, QuickNight.toggle(q, bo.id))
        assertEquals(5, q.pool.size)
        assertEquals("5 films Ana has not seen · 5 finish by 10:30 pm · Showing 3 of 5", QuickNight.counts(q))
    }

    @Test
    fun `the signed-in person missing from the answer is still checked by their own marks`() {
        val q = page(five + film(6, mine = true), answer(bo to listOf(1)))
        assertEquals(5, q.pool.size)
        assertEquals(4, QuickNight.toggle(q, bo.id).pool.size)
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
        val q = page(five, adults = mapOf(ana.id to true, bo.id to false, cy.id to true))
        assertEquals(listOf(ana, cy, dee), QuickNight.chips(q))
        assertFalse(QuickNight.canChoose(q, bo.id))
        assertFalse(QuickNight.canChoose(q, dee.id))
        assertEquals("Could not check Dee", QuickNight.note(q))
    }

    // ---- the cards ----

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
        assertEquals("5 films Ana has not seen · 5 finish by 10:30 pm · Showing 3 of 5", QuickNight.counts(again))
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
        assertEquals("0 films neither has seen", QuickNight.counts(q).substringBefore(" ·"))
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
        assertEquals("18 films Ana has not seen · 12 finish by 10:30 pm · Showing 3 of 12", QuickNight.counts(q))
        assertEquals("Own library · 9 more ready", QuickNight.note(q))
        q = QuickNight.toggle(q, bo.id)
        assertEquals("18 films neither has seen · 12 finish by 10:30 pm · Showing 3 of 12", QuickNight.counts(q))
        q = QuickNight.finish(QuickNight.toggle(q, cy.id), null)
        assertEquals("18 films Ana, Bo and Cy have not seen · Showing 3 of 18", QuickNight.counts(q))
        q = QuickNight.toggle(q, dee.id)
        assertEquals("18 films Ana, Bo and 2 others have not seen · Showing 3 of 18", QuickNight.counts(q))
        assertEquals("1 film Ana has not seen · Showing 1 of 1", QuickNight.counts(page(listOf(film(1)))))
    }

    @Test
    fun `runtime and rating`() {
        assertEquals("2h 04m", QuickNight.runtime(124 * 60_000L))
        assertEquals("48m", QuickNight.runtime(48 * 60_000L))
        assertEquals("8.0", QuickNight.rating(8f))
        assertNull(QuickNight.rating(null))
    }
}
