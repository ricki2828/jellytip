package com.github.damontecres.wholphin.jellytip.stage

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import com.github.damontecres.wholphin.data.model.HomeRowConfig
import com.github.damontecres.wholphin.jellytip.specials.JellytipHomeEntry
import com.github.damontecres.wholphin.jellytip.specials.JellytipSpecial
import com.github.damontecres.wholphin.jellytip.specials.jellytipHomeEntries
import com.github.damontecres.wholphin.ui.util.StringStringProvider
import com.github.damontecres.wholphin.util.HomeRowLoadingState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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

    private val keyboardMode =
        object : InputModeManager {
            override val inputMode = InputMode.Keyboard

            override fun requestInputMode(inputMode: InputMode) = inputMode == InputMode.Keyboard
        }

    @Test
    fun downFromPlayReachesARibbonPresentAtTheStart() {
        val slot =
            JellytipStageRules.Slot(
                key = "film-1",
                kind = JellytipStageRules.SlotKind.FITS,
                label = "FITS TONIGHT",
                time = "8:15 – 10:05 pm",
                title = "A film",
                sub = null,
                target = JellytipStageRules.Target.Film("1"),
            )
        val play = FocusRequester()
        val ribbonRequester = FocusRequester()
        lateinit var focus: FocusManager
        var ribbonSlot: String? = null
        var rowFocused = false
        var button: String? = null
        compose.setContent {
            focus = LocalFocusManager.current
            CompositionLocalProvider(LocalInputModeManager provides keyboardMode) {
                MaterialTheme {
                    Column {
                        // As Home: the stage's actions are one group whose Down goes to the ribbon when it is entry 0
                        JellytipStageActions(
                            playLabel = "Play",
                            onPlay = {},
                            onPlayLong = {},
                            myListOn = false,
                            onMyList = {},
                            onTrailer = {},
                            onMore = {},
                            modifier = Modifier.focusGroup().focusProperties { down = ribbonRequester },
                            playRequester = play,
                            onButtonFocused = { button = it },
                        )
                        LazyColumn(Modifier.height(400.dp)) {
                            items(listOf("night-ribbon", "row-0"), key = { it }) { key ->
                                if (key == "night-ribbon") {
                                    JellytipNightRibbonView(
                                        slots = listOf(slot),
                                        restoreKey = null,
                                        onFocusSlot = { ribbonSlot = it },
                                        onOpen = {},
                                        modifier = Modifier.focusGroup().focusRequester(ribbonRequester),
                                    )
                                } else {
                                    Box(Modifier.fillMaxWidth().height(100.dp).onFocusChanged { rowFocused = it.isFocused }.focusable())
                                }
                            }
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.runOnIdle { play.requestFocus() }
        compose.waitForIdle()
        assertEquals(STAGE_PLAY, button)
        assertNull(ribbonSlot)
        compose.runOnIdle { focus.moveFocus(FocusDirection.Down) }
        compose.waitForIdle()
        assertEquals("film-1", ribbonSlot)
        assertFalse(rowFocused)
    }
}
