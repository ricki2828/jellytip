package com.github.damontecres.wholphin.jellytip.home

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/**
 * Fix 9 (TV up1.jpg): the stage's Trailer button vanished after focus went down to Continue Watching and back. The hero's
 * heroTrailerFor follows the hero's item (the row's tile took it), so the stage reads the found-trailer memory instead.
 */
class StageTrailerButtonTest {
    @Test
    fun foundOnceForThePickItStaysWhenTheHeroMovesOn() {
        val pick = UUID(7, 1)
        val tile = UUID(7, 2)
        assertFalse(JellytipTrailerControl.stageHasTrailer(pick))
        JellytipTrailerControl.noteHeroTrailer(pick)
        assertTrue(JellytipTrailerControl.stageHasTrailer(pick))
        // Focus on a Continue Watching tile: the hero finds that tile's trailer
        JellytipTrailerControl.noteHeroTrailer(tile)
        assertTrue(JellytipTrailerControl.stageHasTrailer(pick))
        assertFalse(JellytipTrailerControl.stageHasTrailer(UUID(7, 3)))
    }
}
