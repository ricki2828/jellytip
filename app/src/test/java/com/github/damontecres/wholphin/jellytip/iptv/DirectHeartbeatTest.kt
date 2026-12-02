package com.github.damontecres.wholphin.jellytip.iptv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DirectHeartbeatTest {
    private val live = DirectHold("aaaaaaaa:12", HoldRenew.PING)
    private val film = DirectHold("aaaaaaaa:m:7", HoldRenew.PROGRESS)

    @Test
    fun liveBeginsWithAPingThenPingsEveryTick() {
        val hb = DirectHeartbeat()
        assertEquals(listOf(HeartbeatAction.Ping(live.id)), hb.begun(live))
        assertEquals(listOf(HeartbeatAction.Ping(live.id)), hb.tick())
        assertEquals(listOf(HeartbeatAction.Ping(live.id)), hb.tick())
    }

    @Test
    fun filmsNeverPingTheyRenewThroughProgress() {
        val hb = DirectHeartbeat()
        assertEquals(emptyList<HeartbeatAction>(), hb.begun(film))
        assertEquals(emptyList<HeartbeatAction>(), hb.tick())
        assertEquals(listOf(HeartbeatAction.Stop(film.id)), hb.ended())
    }

    @Test
    fun endStopsOnceAndTicksGoQuiet() {
        val hb = DirectHeartbeat()
        hb.begun(live)
        assertEquals(listOf(HeartbeatAction.Stop(live.id)), hb.ended())
        assertEquals(emptyList<HeartbeatAction>(), hb.ended())
        assertEquals(emptyList<HeartbeatAction>(), hb.tick())
        assertNull(hb.current)
    }

    @Test
    fun noHoldNothingToSend() {
        val hb = DirectHeartbeat()
        assertEquals(emptyList<HeartbeatAction>(), hb.ended())
        assertEquals(emptyList<HeartbeatAction>(), hb.tick())
        assertEquals(emptyList<HeartbeatAction>(), hb.opening("x"))
    }

    @Test
    fun zapStopsTheOldOneWhenTheNewOpenStarts() {
        val hb = DirectHeartbeat()
        hb.begun(live)
        assertEquals(listOf(HeartbeatAction.Stop(live.id)), hb.opening("aaaaaaaa:99"))
        assertEquals(emptyList<HeartbeatAction>(), hb.tick())
        val next = DirectHold("aaaaaaaa:99", HoldRenew.PING)
        assertEquals(listOf(HeartbeatAction.Ping(next.id)), hb.begun(next))
    }

    @Test
    fun answerForAnotherItemStopsTheOldIfOpeningMissedIt() {
        val hb = DirectHeartbeat()
        hb.begun(live)
        val next = DirectHold("aaaaaaaa:99", HoldRenew.PING)
        assertEquals(listOf(HeartbeatAction.Stop(live.id), HeartbeatAction.Ping(next.id)), hb.begun(next))
    }

    @Test
    fun reopenOfTheSameItemKeepsTheHold() {
        val hb = DirectHeartbeat()
        hb.begun(live)
        assertEquals(emptyList<HeartbeatAction>(), hb.opening(live.id))
        assertEquals(live, hb.current)
    }

    @Test
    fun openingForANonHoldableItemStopsTheOld() {
        val hb = DirectHeartbeat()
        hb.begun(live)
        assertEquals(listOf(HeartbeatAction.Stop(live.id)), hb.opening(null))
    }

    @Test
    fun idsFollowTheServerKeys() {
        assertEquals("p:1", DirectHeartbeatRules.holdId(IptvTarget("p:1", "x")))
        assertEquals("p:1", DirectHeartbeatRules.holdId(IptvTarget("p:1", "x", start = 1, stop = 2)))
        assertEquals("p:m:2", DirectHeartbeatRules.holdId(IptvTarget("p:m:2", "x", vodId = "p:m:2")))
        assertEquals("p:e:3", DirectHeartbeatRules.holdId(IptvTarget("p:e:3", "x", seriesId = "p:s:1", episodeId = "p:e:3")))
        assertNull(DirectHeartbeatRules.holdId(IptvTarget("rec", "x", recordingId = "abc")))
    }

    @Test
    fun renewFollowsTheServerThenTheTargetKind() {
        val ch = IptvTarget("p:1", "x")
        val vod = IptvTarget("p:m:2", "x", vodId = "p:m:2")
        assertEquals(HoldRenew.PING, HoldRenew.of("ping", vod))
        assertEquals(HoldRenew.PROGRESS, HoldRenew.of("progress", ch))
        assertEquals(HoldRenew.PING, HoldRenew.of(null, ch))
        assertEquals(HoldRenew.PROGRESS, HoldRenew.of(null, vod))
    }

    @Test
    fun sameItemReopenKeepsTheHoldAndSendsNoStop() {
        val hb = DirectHeartbeat()
        hb.begun(live)
        assertEquals(emptyList<HeartbeatAction>(), hb.ended(keep = true))
        assertEquals(emptyList<HeartbeatAction>(), hb.opening(live.id))
        assertEquals(live, hb.current)
        assertEquals(false, hb.mustWaitFor(live.id))
    }

    @Test
    fun zapBackToTheOldItemWaitsForItsStop() {
        val hb = DirectHeartbeat()
        hb.begun(live)
        hb.opening("aaaaaaaa:99")
        assertEquals(true, hb.mustWaitFor(live.id))
        assertEquals(false, hb.mustWaitFor("aaaaaaaa:99"))
        hb.stopDone(live.id)
        assertEquals(false, hb.mustWaitFor(live.id))
    }

    @Test
    fun twoStopsOfOneItemBothHaveToFinish() {
        val hb = DirectHeartbeat()
        hb.begun(live)
        hb.ended()
        hb.begun(live)
        hb.ended()
        hb.stopDone(live.id)
        assertEquals(true, hb.mustWaitFor(live.id))
        hb.stopDone(live.id)
        assertEquals(false, hb.mustWaitFor(live.id))
    }

    @Test
    fun differentItemNeverWaits() {
        val hb = DirectHeartbeat()
        hb.begun(live)
        hb.ended()
        assertEquals(false, hb.mustWaitFor("aaaaaaaa:5"))
        assertEquals(false, hb.mustWaitFor(null))
    }

    @Test
    fun releaseThenGiveUpSendsOneStopAndNoMorePings() {
        val hb = DirectHeartbeat()
        hb.begun(live)
        assertEquals(emptyList<HeartbeatAction>(), hb.ended(keep = true))
        assertEquals(listOf(HeartbeatAction.Ping(live.id)), hb.tick()) // (still held while recovery tries)
        assertEquals(listOf(HeartbeatAction.Stop(live.id)), hb.ended()) // terminal phase
        assertEquals(emptyList<HeartbeatAction>(), hb.tick())
        assertEquals(emptyList<HeartbeatAction>(), hb.ended())
    }

    @Test
    fun releaseThenSuccessfulReopenSendsNoStopAndPingsContinue() {
        val hb = DirectHeartbeat()
        hb.begun(live)
        assertEquals(emptyList<HeartbeatAction>(), hb.ended(keep = true))
        assertEquals(emptyList<HeartbeatAction>(), hb.opening(live.id))
        assertEquals(listOf(HeartbeatAction.Ping(live.id)), hb.begun(live))
        assertEquals(listOf(HeartbeatAction.Ping(live.id)), hb.tick())
    }
}
