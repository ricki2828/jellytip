package com.github.damontecres.wholphin.jellytip.tvrow

import com.github.damontecres.wholphin.jellytip.kids.KidsRules
import com.github.damontecres.wholphin.jellytip.tvrow.JellytipTvRowRules.Gate
import com.github.damontecres.wholphin.jellytip.tvrow.JellytipTvRowRules.Game
import com.github.damontecres.wholphin.jellytip.tvrow.JellytipTvRowRules.Plan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JellytipTvRowRulesTest {
    private val r = JellytipTvRowRules

    @Test
    fun gate() {
        assertEquals(Gate.Publish, r.gate(KidsRules.Adult, "u1"))
        assertEquals(Gate.Clear, r.gate(KidsRules.Kids, "u1"))
        assertEquals(Gate.Hold, r.gate(KidsRules.Unknown, "u1"))
        assertEquals(Gate.Clear, r.gate(KidsRules.Adult, null))
        assertEquals(Gate.Clear, r.gate(KidsRules.Adult, ""))
        assertEquals(Gate.Clear, r.gate(KidsRules.Unknown, null))
    }

    @Test
    fun switchOffClearsAndDefaultIsCautious() {
        assertEquals(Gate.Clear, r.gate(KidsRules.Adult, "u1", enabled = false))
        assertEquals(Gate.Clear, r.gate(KidsRules.Unknown, "u1", enabled = false)) // off wins over hold
        assertTrue(r.enabled(null, kidsKnown = false)) // no kids profile known: ON
        assertFalse(r.enabled(null, kidsKnown = true)) // a kids profile known: OFF until the person turns it on
        assertTrue(r.enabled(true, kidsKnown = true))
        assertFalse(r.enabled(false, kidsKnown = false))
    }

    @Test
    fun onlyFilmsAndEpisodes() {
        assertTrue(r.allowedKind("Movie"))
        assertTrue(r.allowedKind("Episode"))
        assertFalse(r.allowedKind("Video")) // home videos
        assertFalse(r.allowedKind("Photo"))
        assertFalse(r.allowedKind("Series"))
        assertFalse(r.allowedKind(null))
    }

    @Test
    fun resumeNeedsTwoMinutes() {
        assertNull(r.resumeMs(null))
        assertNull(r.resumeMs(119_999))
        assertEquals(120_000L, r.resumeMs(120_000))
    }

    @Test
    fun cardOpensOnlyForTheAdultItWasPublishedFor() {
        assertTrue(r.mayOpenCard(KidsRules.Adult, "u1", "u1"))
        assertFalse(r.mayOpenCard(KidsRules.Adult, "u1", "u2")) // another profile signed in: never opened
        assertFalse(r.mayOpenCard(KidsRules.Adult, "u1", null)) // nobody signed in: picker / PIN
        assertFalse(r.mayOpenCard(KidsRules.Kids, "u1", "u1"))
        assertFalse(r.mayOpenCard(KidsRules.Unknown, "u1", "u1"))
        assertFalse(r.mayOpenCard(KidsRules.Adult, null, "u1"))
    }

    private fun g(
        fid: String,
        kick: Long,
        status: String = "pre",
        fav: Boolean = false,
        sig: Double = 0.0,
    ) = Game(fid, "A v B", null, kick, status, fav, sig)

    private val noon = 12 * 3600L // epoch day 0, UTC

    @Test
    fun oneGameTodayFavouriteFirst() {
        val games = listOf(g("a", noon + 3600, sig = 5.0), g("b", noon + 7200, fav = true, sig = 1.0), g("c", noon + 600, sig = 5.0))
        assertEquals("b", r.tonight(games, noon, 0)!!.fid)
        assertEquals("c", r.tonight(listOf(g("a", noon + 3600, sig = 5.0), g("c", noon + 600, sig = 5.0)), noon, 0)!!.fid) // tie: earliest
    }

    @Test
    fun noGameWhenNoneIsTodayOrAllFinishedOrOver() {
        assertNull(r.tonight(emptyList(), noon, 0))
        assertNull(r.tonight(listOf(g("a", noon + 86_400)), noon, 0)) // tomorrow
        assertNull(r.tonight(listOf(g("a", noon + 600, status = "post")), noon, 0))
        assertNull(r.tonight(listOf(g("a", noon - 4 * 3600)), noon, 0)) // started 4 h ago: window over
        assertEquals("a", r.tonight(listOf(g("a", noon - 3600, status = "in")), noon, 0)!!.fid) // live now
    }

    @Test
    fun todayIsTheDeviceZonesDay() {
        // 23:30 UTC is already tomorrow at UTC+2: a game at 00:30 local (22:30 UTC) is today there
        val now = 22 * 3600L + 1800 // 22:30 UTC day 0 = 00:30 day 1 local
        assertEquals("x", r.tonight(listOf(g("x", now + 600)), now, 2 * 3600)!!.fid)
        // the same instant at UTC-5 is still the evening of day 0: a game 10 min later is today there as well
        assertEquals("x", r.tonight(listOf(g("x", now + 600)), now, -5 * 3600)!!.fid)
    }

    @Test
    fun planKeepsReplacesAndExpiresButNeverClearsOnMissingData() {
        val now = noon
        val game = g("a", noon + 600)
        assertEquals(Plan.Replace(game), r.plan(null, game, now))
        assertEquals(Plan.Keep, r.plan(r.cardId(game), game, now))
        assertEquals(Plan.Replace(game), r.plan("tonight:old:1", game, now))
        // no fresh fixtures: a live card stays, an expired one goes
        assertEquals(Plan.Keep, r.plan(r.cardId(game), null, now, fixturesKnown = false))
        assertEquals(Plan.Remove, r.plan(r.cardId(game), null, noon + 600 + JellytipTvRowRules.GAME_LEN_S + 1, fixturesKnown = false))
        assertEquals(Plan.Keep, r.plan(null, null, now))
        assertEquals(Plan.Remove, r.plan("garbage", null, now, fixturesKnown = false)) // unreadable id counts as expired
        // fixtures known but no game tonight (it finished): the card goes at once
        assertEquals(Plan.Remove, r.plan(r.cardId(game), null, now, fixturesKnown = true))
        assertEquals(noon + 600, r.cardKickoff(r.cardId(game)))
    }

    @Test
    fun aWriteNeedsGateProfileAndGenerationToStillHold() {
        assertTrue(r.mayWrite(Gate.Publish, "u1", "u1", 3, 3))
        assertFalse(r.mayWrite(Gate.Clear, "u1", "u1", 3, 3)) // a kid signed in / switch off meanwhile
        assertFalse(r.mayWrite(Gate.Hold, "u1", "u1", 3, 3))
        assertFalse(r.mayWrite(Gate.Publish, null, "u1", 3, 3)) // signed out
        assertFalse(r.mayWrite(Gate.Publish, "u2", "u1", 3, 3)) // another profile
        assertFalse(r.mayWrite(Gate.Publish, "u1", "u1", 3, 4)) // a clear ran since the run started (even if an adult is back)
    }

    @Test
    fun finallyClearsAfterAnyWriteWhenNoLongerAllowed() {
        // after the Watch Next write, the Recently added write, or the Tonight write: a clear ran meanwhile -> clear again
        repeat(3) { assertTrue("write $it then a clear", JellytipTvRowRules.mustClear(wrote = true, canWrite = false)) }
        assertFalse("nothing written yet", JellytipTvRowRules.mustClear(wrote = false, canWrite = false))
        assertFalse("still allowed", JellytipTvRowRules.mustClear(wrote = true, canWrite = true))
    }
}
