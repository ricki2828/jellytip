package com.github.damontecres.wholphin.jellytip.home

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JellytipAmbientTest {
    @Test
    fun runsOnlyWhenUncovered() {
        assertTrue(ambientAllowed(resumed = true, windowFocused = true, drawerOpen = false, reducedMotion = false))
    }

    @Test
    fun eachCoverPauses() {
        assertFalse(ambientAllowed(false, true, false, false))
        assertFalse(ambientAllowed(true, false, false, false)) // a dialog / sheet took window focus
        assertFalse(ambientAllowed(true, true, true, false)) // drawer open
        assertFalse(ambientAllowed(true, true, false, true)) // reduced motion
    }
}
