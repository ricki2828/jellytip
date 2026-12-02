package com.github.damontecres.wholphin.jellytip.iptv

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SportAmbientKidsTest {
    @Test
    fun onlyAKnownAdultSeesTheAmbientScoreboard() {
        assertTrue(SportAmbient.allowedFor(kidsActive = false, policyKnown = true))
        assertFalse(SportAmbient.allowedFor(kidsActive = true, policyKnown = true))
        assertFalse(SportAmbient.allowedFor(kidsActive = false, policyKnown = false))
        assertFalse(SportAmbient.allowedFor(kidsActive = true, policyKnown = false))
    }
}
