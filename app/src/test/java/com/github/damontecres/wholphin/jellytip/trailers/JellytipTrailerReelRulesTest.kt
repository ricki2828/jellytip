package com.github.damontecres.wholphin.jellytip.trailers

import com.github.damontecres.wholphin.jellytip.trailers.JellytipTrailerReelRules as R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JellytipTrailerReelRulesTest {
    private fun c(
        id: String,
        played: Boolean = false,
    ) = R.Cand(id, "Film $id", played)

    @Test
    fun queueIsUnwatchedUniqueCappedAndStablePerDay() {
        val all = (1..80).map { c("f$it", played = it % 10 == 0) } + c("f1")
        val q = R.buildQueue(all, seed = 7)
        assertEquals(R.CAP, q.size)
        assertTrue(q.none { it.played })
        assertEquals(q.size, q.map { it.id }.distinct().size)
        assertEquals("same seed, same order whatever the input order", q, R.buildQueue(all.reversed(), seed = 7))
        assertFalse("another day, another order", q == R.buildQueue(all, seed = 8))
    }

    @Test
    fun seedDiffersPerDayAndPerson() {
        assertEquals(R.daySeed(100, "a"), R.daySeed(100, "a"))
        assertFalse(R.daySeed(100, "a") == R.daySeed(101, "a"))
        assertFalse(R.daySeed(100, "a") == R.daySeed(100, "b"))
    }

    @Test
    fun blankAndEmptyAreDropped() {
        assertTrue(R.buildQueue(listOf(R.Cand("", "x", false), R.Cand("a", " ", false)), 1).isEmpty())
        assertTrue(R.buildQueue(emptyList(), 1).isEmpty())
    }

    @Test
    fun stepSkipsFailedAndWraps() {
        val q = listOf(c("a"), c("b"), c("c"))
        assertEquals(1, R.step(q, 0, 1, emptySet()))
        assertEquals(2, R.step(q, 0, -1, emptySet()))
        assertEquals("b failed: a -> c", 2, R.step(q, 0, 1, setOf("b")))
        assertEquals("c failed going back from a: b", 1, R.step(q, 0, -1, setOf("c")))
        assertEquals("one film left replays itself", 0, R.step(q, 0, 1, setOf("b", "c")))
        assertNull("all failed", R.step(q, 0, 1, setOf("a", "b", "c")))
        assertNull("empty", R.step(emptyList(), 0, 1, emptySet()))
    }

    @Test
    fun lines() {
        assertEquals("2019 · 1h 52m", R.metaLine(2019, 112))
        assertEquals("2019", R.metaLine(2019, null))
        assertEquals("45m", R.metaLine(null, 45))
        assertEquals("2h", R.runtimeText(120))
        assertEquals("", R.metaLine(null, 0))
        assertEquals("A man walks.", R.oneLine("A man walks. Then he runs."))
        assertEquals("", R.oneLine("  "))
        assertEquals("", R.oneLine(null))
        val long = "word ".repeat(60).trim()
        val cut = R.oneLine(long, 40)
        assertTrue(cut.endsWith("…") && cut.length <= 41)
    }

    @Test
    fun textsAndGate() {
        assertEquals("Added to My list", R.addMessage(false))
        assertEquals("Already in My list", R.addMessage(true))
        assertTrue(R.allowed(true))
        assertFalse("unknown or kids rule: nothing", R.allowed(false))
    }

    @Test
    fun nobodyWatchingStop() {
        assertFalse(R.needsConfirm(started = 5, queueSize = 30, lastKeyAtMs = 0, nowMs = 60_000))
        assertTrue("one full pass", R.needsConfirm(30, 30, 0, 60_000))
        assertTrue("30 minutes without a key", R.needsConfirm(2, 30, 0, R.IDLE_MS))
        assertFalse(R.needsConfirm(2, 30, 1, R.IDLE_MS))
        assertFalse("empty queue never asks", R.needsConfirm(0, 0, 0, R.IDLE_MS * 2))
        assertEquals("Still watching? Press OK for more trailers.", R.STILL_WATCHING)
        assertEquals("Couldn't load trailers. Try again.", R.LOAD_FAILED)
    }

    @Test
    fun noTrailerIsFinalButAnErrorGetsAnotherTry() {
        assertTrue(R.dropAfter(R.Lookup.NONE, 0))
        assertFalse("first error: retry later in the pass", R.dropAfter(R.Lookup.ERROR, 0))
        assertTrue("second error: drop", R.dropAfter(R.Lookup.ERROR, 1))
        assertFalse(R.dropAfter(R.Lookup.FOUND, 0))
    }

    @Test
    fun longOkAddsOnlyWhenATitleIsShown() {
        assertTrue(R.canAdd(paused = false, error = false))
        assertFalse(R.canAdd(paused = true, error = false))
        assertFalse(R.canAdd(paused = false, error = true))
    }
}
