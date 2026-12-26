package com.github.damontecres.wholphin.jellytip.household

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HouseholdTest {
    private val ana = HouseholdPerson("a".repeat(32), "Ana")
    private val bo = HouseholdPerson("b".repeat(32), "Bo")
    private val cy = HouseholdPerson("c".repeat(32), "Cy")
    private val film = "0f".repeat(16)
    private val dashed = "0F0F0F0F-0F0F-0F0F-0F0F-0F0F0F0F0F0F"

    private fun answer(people: String) = Household.parse("""{"people":[$people],"failed":["${cy.id}"],"plex":true}""", listOf(bo, ana, cy))!!

    private val seen = answer("""{"id":"${ana.id}","items":["$film"],"tmdb":[101]},{"id":"${bo.id}","items":[],"tmdb":[]}""")

    @Test
    fun `a film is seen by its library id or by its TMDB id`() {
        assertEquals(true, seen.saw(ana.id, dashed, null))
        assertEquals(true, seen.saw(ana.id, null, 101))
        assertEquals(false, seen.saw(ana.id, "1".repeat(32), 7))
        assertEquals(listOf("Ana"), seen.others(bo.id, dashed, null))
        assertEquals(emptyList<String>(), seen.others(ana.id, dashed, null))
    }

    @Test
    fun `a person the server could not read is unknown, never unseen`() {
        assertNull(seen.saw(cy.id, film, 101))
        assertTrue(seen.unseenByAll(listOf(ana.id, bo.id), "1".repeat(32), 7))
        assertFalse(seen.unseenByAll(listOf(ana.id, bo.id, cy.id), "1".repeat(32), 7))
        assertFalse(seen.unseenByAll(listOf(ana.id, bo.id), film, null))
        assertFalse(seen.unseenByAll(emptyList(), film, null))
        // No list of films in the answer is not an empty list
        assertFalse(answer("""{"id":"${ana.id}"}""").known(ana.id))
    }

    @Test
    fun `somebody who was not asked for is dropped`() {
        val r = answer("""{"id":"${"d".repeat(32)}","items":["$film"],"tmdb":[]}""")
        assertTrue(r.items.isEmpty())
    }

    @Test
    fun `anything else is no answer`() {
        listOf(null, "", "[]", """{"error":"admin only"}""").forEach { assertNull(Household.parse(it, listOf(ana))) }
    }

    @Test
    fun `the words`() {
        assertEquals("Ana saw it · Unseen for Bo", Household.line(listOf("Ana"), "Bo", false))
        assertEquals("Ana and Cy saw it · Seen by Bo", Household.line(listOf("Ana", "Cy"), "Bo", true))
        assertEquals("Ana and 2 others saw it", Household.line(listOf("Ana", "Cy", "Dee"), null, false))
        assertEquals("Unseen for Bo", Household.line(emptyList(), "Bo", false))
        assertNull(Household.line(emptyList(), " ", false))
    }
}
