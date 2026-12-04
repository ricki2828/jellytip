package com.github.damontecres.wholphin.jellytip.journeys

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Home's journey slide pick (web journeysV1.test "hero journey"; owner 4-Dec: always the same journey and film). */
class JourneyHeroPickTest {
    private fun sum(
        id: String,
        status: String,
        nowIndex: Int?,
    ) = JvSummary(id, "list", id, false, status, 0, 3, 3, null, null, nowIndex, "Film $id", null)

    private fun home(
        active: String?,
        yours: List<String>,
        vararg s: JvSummary,
    ) = JvHome(active, s.associateBy { it.id }, yours, emptyList(), emptyList(), null)

    private val two = home("a", listOf("a", "p", "b", "n"), sum("a", "active", 1), sum("p", "paused", 0), sum("b", "active", 0), sum("n", "active", null))

    @Test
    fun everyActiveJourneyWithSomethingToPlayInTheServersOrder() {
        assertEquals(listOf("a", "b"), JourneyHeroPick.ids(two)) // paused and nothing-to-play are left out
        assertEquals(listOf("a", "b", "a", "b"), (0..3).map { JourneyHeroPick.at(JourneyHeroPick.ids(two), it) })
        // the server's active is offered even if "yours" lacks it, once
        assertEquals(listOf("a", "b"), JourneyHeroPick.ids(two.copy(yours = listOf("b"))))
        assertEquals(listOf("a", "b"), JourneyHeroPick.ids(two.copy(yours = listOf("a", "a", "b"))))
        assertEquals(emptyList<String>(), JourneyHeroPick.ids(null))
        assertNull(JourneyHeroPick.at(emptyList(), 3))
        assertEquals("c", JourneyHeroPick.at(listOf("a", "b", "c"), -1))
    }

    @Test
    fun thePickedOneStaysWhenTheOrderChangesGoneTheTurnPicksAgain() {
        assertEquals("b", JourneyHeroPick.keep(listOf("a", "b", "c", "d"), null, 1))
        // he played b: the server now lists it first; index 1 would be a
        assertEquals("b", JourneyHeroPick.keep(listOf("b", "a", "c", "d"), "b", 1))
        // b paused / removed / finished
        assertEquals("c", JourneyHeroPick.keep(listOf("a", "c", "d"), "b", 1))
        assertNull(JourneyHeroPick.keep(emptyList(), "b", 1))
    }

    @Test
    fun counterIsSaneAndWraps() {
        assertEquals(0, JourneyHeroPick.turnOf(null))
        assertEquals(0, JourneyHeroPick.turnOf(-4))
        assertEquals(7, JourneyHeroPick.turnOf(7))
        assertEquals(1, JourneyHeroPick.nextTurn(0))
        assertEquals(0, JourneyHeroPick.nextTurn(999_999))
    }

    @Test
    fun pinReadsAndIncrementsOncePerProcessPerPerson() {
        val store = HashMap<String, Int>()
        var reads = 0
        val pin = JourneyHeroPick.Pin({ reads++; store[it] }, { u, n -> store[u] = n })
        assertEquals("a", pin.pick("u1", two)) // turn 0
        assertEquals(1, store["u1"])
        // later refreshes: same pick, no more reads / writes
        assertEquals("a", pin.pick("u1", two))
        assertEquals(1, reads)
        assertEquals(1, store["u1"])
        // the order changed (a played, so b is first now): the pick stays
        assertEquals("a", pin.pick("u1", two.copy(yours = listOf("b", "a"))))
        // next app start: the next journey
        val next = JourneyHeroPick.Pin({ store[it] }, { u, n -> store[u] = n })
        assertEquals("b", next.pick("u1", two))
        // another person has their own counter
        assertEquals("a", next.pick("u2", two))
        assertEquals(1, store["u2"])
    }

    @Test
    fun switchingPersonAndBackKeepsTheirCounterAndPin() {
        val store = HashMap<String, Int>()
        val pin = JourneyHeroPick.Pin({ store[it] }, { u, n -> store[u] = n })
        assertEquals("a", pin.pick("u1", two))
        assertEquals("a", pin.pick("u2", two))
        assertEquals("a", pin.pick("u1", two.copy(yours = listOf("b", "a"))))
        assertEquals(1, store["u1"])
    }

    @Test
    fun noHomeYetMeansNoPickAndThePinIsKept() {
        val store = HashMap<String, Int>()
        val pin = JourneyHeroPick.Pin({ store[it] }, { u, n -> store[u] = n })
        assertNull(pin.pick("u1", null))
        assertEquals(null, store["u1"]) // counter not spent on nothing
        assertEquals("a", pin.pick("u1", two))
        assertNull(pin.pick("u1", null))
        // the pick survives a lull and a list that no longer offers anything, then returns
        assertEquals("a", pin.pick("u1", two.copy(yours = listOf("b", "a"))))
        // paused: the turn picks again (turn 0 -> index 0 of what is left)
        assertEquals("b", pin.pick("u1", home(null, listOf("b"), sum("b", "active", 0), sum("a", "paused", 0))))
        assertNull(pin.pick("u1", home(null, emptyList())))
    }
}
