package com.github.damontecres.wholphin.jellytip.stage

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.tv.material3.MaterialTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Back to Home requests the stage's requester: it sits on the button used last (gone = Play). */
@OptIn(ExperimentalComposeUiApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StageActionsFocusTest {
    @get:Rule
    val compose = createComposeRule()

    private val keyboardMode =
        object : InputModeManager {
            override val inputMode = InputMode.Keyboard

            override fun requestInputMode(inputMode: InputMode) = inputMode == InputMode.Keyboard
        }

    private fun focusAfterReturn(
        last: String,
        trailer: Boolean,
    ): String? {
        val requester = FocusRequester()
        var seen: String? = null
        compose.setContent {
            CompositionLocalProvider(LocalInputModeManager provides keyboardMode) {
                MaterialTheme {
                    JellytipStageActions(
                        playLabel = "Play",
                        onPlay = {},
                        onPlayLong = {},
                        myListOn = false,
                        onMyList = {},
                        onTrailer = if (trailer) ({}) else null,
                        onMore = {},
                        firstRequester = requester,
                        lastButton = last,
                        onButtonFocused = { seen = it },
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.runOnIdle { requester.requestFocus() }
        compose.waitForIdle()
        return seen
    }

    @Test
    fun returnsToTheButtonUsed() {
        assertEquals(STAGE_MORE, focusAfterReturn(STAGE_MORE, trailer = true))
    }

    @Test
    fun goneButtonFallsBackToPlay() {
        assertEquals(STAGE_PLAY, focusAfterReturn(STAGE_TRAILER, trailer = false))
    }
}
