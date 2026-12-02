package com.github.damontecres.wholphin.jellytip

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class JellytipScrimTest {
    @Test
    fun brightOrBusyArtAsksForTheMost() {
        assertEquals(0f, JellytipScrim.strengthOf(0.1f, 0.05f), 0.001f)
        assertEquals(1f, JellytipScrim.strengthOf(0.7f, 0.05f), 0.001f)
        assertEquals(1f, JellytipScrim.strengthOf(0.1f, 0.4f), 0.001f)
    }

    @Test
    fun bandIsTransparentAtTheTopAndDenserOnBrightArt() {
        assertEquals(0f, JellytipScrim.bandAlpha(0f, 1f), 0.0001f)
        assertTrue(JellytipScrim.bandAlpha(1f, 1f) > JellytipScrim.bandAlpha(1f, 0f))
        assertTrue(JellytipScrim.bandAlpha(1f, 1f) <= 1f)
        // rises monotonically down the band
        assertTrue(JellytipScrim.bandAlpha(0.5f, 0.5f) < JellytipScrim.bandAlpha(1f, 0.5f))
    }
}
