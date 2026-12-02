package com.github.damontecres.wholphin.jellytip.iptv

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NudgeKeyGuardTest {
    private val ok = 23
    private val back = 4

    @Test
    fun upWithoutDownNeverActs() {
        val g = NudgeKeyGuard()
        assertFalse(g.up(ok))
    }

    @Test
    fun downThenUpActsOnce() {
        val g = NudgeKeyGuard()
        g.down(ok, 0)
        assertTrue(g.up(ok))
        assertFalse(g.up(ok))
    }

    @Test
    fun heldKeyRepeatsFromBeforeTheBannerDoNotCount() {
        val g = NudgeKeyGuard()
        assertFalse(g.down(ok, 3))
        assertFalse(g.down(ok, 4))
        assertFalse(g.up(ok))
    }

    @Test
    fun upOfAnotherKeyDoesNotAct() {
        val g = NudgeKeyGuard()
        g.down(ok, 0)
        assertFalse(g.up(back))
    }

    @Test
    fun resetForgetsAPressSeenBeforeANewBanner() {
        val g = NudgeKeyGuard()
        g.down(ok, 0)
        g.reset()
        assertFalse(g.up(ok))
    }

    @Test
    fun ownedPressIsConsumedIncludingItsRepeats() {
        val g = NudgeKeyGuard()
        assertTrue(g.down(ok, 0))
        assertTrue(g.down(ok, 1))
        assertTrue(g.up(ok))
    }

    @Test
    fun duplicateRepeatZeroDownOfAHeldKeyIsPassedAsARepeat() {
        // JellytipReminders passes repeat 1 when JellytipInputGuard.duplicateDown is set
        val g = NudgeKeyGuard()
        assertFalse(g.down(ok, 1))
        assertFalse(g.up(ok))
    }
}
