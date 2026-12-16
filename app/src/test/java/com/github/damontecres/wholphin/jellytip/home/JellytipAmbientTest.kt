package com.github.damontecres.wholphin.jellytip.home

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JellytipAmbientTest {
    @Test
    fun runsOnlyWhenVisibleAndUncovered() {
        assertTrue(ambientAllowed(resumed = true, windowFocused = true, drawerOpen = false, heroVisible = true, reducedMotion = false))
    }

    @Test
    fun eachCoverPauses() {
        assertFalse(ambientAllowed(false, true, false, true, false))
        assertFalse(ambientAllowed(true, false, false, true, false)) // a dialog / sheet took window focus
        assertFalse(ambientAllowed(true, true, true, true, false)) // drawer open
        assertFalse(ambientAllowed(true, true, false, false, false)) // hero scrolled away
        assertFalse(ambientAllowed(true, true, false, true, true)) // reduced motion
    }
}
