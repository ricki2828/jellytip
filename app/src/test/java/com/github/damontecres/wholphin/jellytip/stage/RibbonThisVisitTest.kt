package com.github.damontecres.wholphin.jellytip.stage

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.test.junit4.createComposeRule
import com.github.damontecres.wholphin.data.model.HomeRowConfig
import com.github.damontecres.wholphin.jellytip.specials.JellytipHomeEntry
import com.github.damontecres.wholphin.jellytip.specials.JellytipSpecial
import com.github.damontecres.wholphin.jellytip.specials.jellytipHomeEntries
import com.github.damontecres.wholphin.ui.util.StringStringProvider
import com.github.damontecres.wholphin.util.HomeRowLoadingState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

/**
 * Fix 9 (TV 16-Dec): the ribbon is in Home this visit only if its data was there at Home's first composition. Late data is
 * never inserted mid-visit (the reveal left it invisible and Down skipped it); it shows on the next visit.
 */
@OptIn(ExperimentalComposeUiApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RibbonThisVisitTest {
    @get:Rule
    val compose = createComposeRule()

    private var now by mutableStateOf(false)
    private var onHome by mutableStateOf(true)
    private var shown: Boolean? = null

    private fun home() {
        compose.setContent {
            // Home leaves composition while another page is open (NavDisplay), as here
            if (onHome) shown = rememberNightRibbonThisVisit(now)
        }
        compose.waitForIdle()
    }

    private fun leaveAndReturn() {
        onHome = false
        compose.waitForIdle()
        shown = null
        onHome = true
        compose.waitForIdle()
    }

    @Test
    fun lateDataIsNotInsertedThisVisitAndShowsOnTheNext() {
        now = false
        home()
        assertEquals(false, shown)
        // The timeline / live games answer after Home was drawn
        now = true
        compose.waitForIdle()
        assertEquals(false, shown)
        leaveAndReturn()
        assertEquals(true, shown)
    }

    @Test
    fun dataAtTheStartIsShownAndGoingAwayTakesItOut() {
        now = true
        home()
        assertEquals(true, shown)
        now = false
        compose.waitForIdle()
        assertEquals(false, shown)
        // Back this visit: still not inserted mid-visit; the next visit has it
        now = true
        compose.waitForIdle()
        assertEquals(false, shown)
        leaveAndReturn()
        assertEquals(true, shown)
    }

    @Test
    fun entriesFollowTheVisitRule() {
        val cw = HomeRowLoadingState.Success(StringStringProvider("Continue watching"), listOf(null), rowType = HomeRowConfig.ContinueWatching())
        val films = HomeRowLoadingState.Success(StringStringProvider("Films"), listOf(null), rowType = null)
        val pick = JellytipSpecial.TonightsPick("pick", 0, "Tonight's pick", UUID(0, 1), "reason", "Tonight's pick", null)
        fun entries(ribbon: Boolean) = jellytipHomeEntries(listOf(cw, films), listOf(pick), leadingRows = 1, stagePickId = pick.id, ribbon = ribbon)
        // Late: not at the start, there now -> no ribbon this visit; next visit it is there at the start
        assertFalse(entries(JellytipStageRules.ribbonThisVisit(openSinceStart = false, now = true)).any { it is JellytipHomeEntry.NightRibbon })
        assertTrue(entries(JellytipStageRules.ribbonThisVisit(openSinceStart = true, now = true)).first() is JellytipHomeEntry.NightRibbon)
    }
}
