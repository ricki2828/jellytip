package com.github.damontecres.wholphin.ui.playback

import android.view.Gravity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import com.github.damontecres.wholphin.data.model.TrackIndex
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Jellytip (23-Dec, Ricki on the TV): the player's subtitle menu never let the D-pad reach its top rows (Get subtitles, Auto-match
 * timing, Subtitle timing). Up on "None" jumped to the end of the list, and Down on the last row came back to "None".
 */
@OptIn(ExperimentalTestApi::class, ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-xhdpi")
class SubtitleMenuFocusTest {
    @get:Rule
    val compose = createComposeRule()

    private val top = listOf("Get subtitles", "Auto-match timing", "Subtitle timing")

    /** Opened as in the player: the page is up first, then the menu is switched on. */
    private fun open(
        tracks: Int,
        current: Int?,
    ) {
        var shown by mutableStateOf(false)
        compose.setContent {
            if (!shown) return@setContent
            SubtitleChoiceBottomDialog(
                choices = List(tracks) { SimpleMediaStream(index = it + 2, streamTitle = null, displayTitle = "Track ${it + 1}") },
                currentChoice = current,
                hasDownloadPermission = true,
                onDismissRequest = {},
                onSelectChoice = {},
                onSelectSearch = {},
                onSelectAutoMatch = {},
                onSelectTiming = {},
                timingText = "0.0 s",
                gravity = Gravity.END,
            )
        }
        compose.waitForIdle()
        compose.runOnIdle { shown = true }
        compose.waitForIdle()
    }

    private fun focused(): String =
        compose
            .onNode(isFocused())
            .fetchSemanticsNode()
            .config
            .getOrNull(SemanticsProperties.Text)
            ?.firstOrNull()
            ?.text
            .orEmpty()

    private fun press(key: Key): String {
        compose.onNode(isFocused()).performKeyInput { pressKey(key) }
        compose.waitForIdle()
        return focused()
    }

    private fun start(row: String) {
        compose.onNode(hasText(row)).requestFocus()
        compose.waitForIdle()
        assertEquals(row, focused())
    }

    /** The focused row every 100 ms while [key] is held for 3 s: a jump past the end shows up even if focus comes back round. */
    private fun hold(key: Key): List<String> {
        compose.onNode(isFocused()).performKeyInput { keyDown(key) }
        compose.waitForIdle()
        val seen =
            List(30) {
                compose.onNode(isFocused()).performKeyInput { advanceEventTime(100) }
                compose.waitForIdle()
                focused()
            }
        compose.onNode(isFocused()).performKeyInput { keyUp(key) }
        return seen
    }

    private fun assertStaysAtEnd(
        seen: List<String>,
        end: String,
    ) {
        assertEquals("reaches the end: $seen", true, end in seen)
        assertEquals("never leaves it: $seen", setOf(end), seen.dropWhile { it != end }.toSet())
    }

    @Test
    fun `Up from None walks through every top row, then wraps to the end`() {
        open(tracks = 3, current = 3)
        start("None")
        val seen = List(4) { press(Key.DirectionUp) }
        assertEquals(top.reversed() + "More subtitles…", seen)
    }

    @Test
    fun `Up from a track far down a long list reaches the first row`() {
        open(tracks = 14, current = 11)
        start("Track 10")
        val seen = List(14) { press(Key.DirectionUp) }
        assertEquals((9 downTo 1).map { "Track $it" } + listOf("Only Forced Subtitles", "None") + top.reversed(), seen)
    }

    @Test
    fun `Down on the last row wraps to the first row`() {
        open(tracks = 3, current = 3)
        start("More subtitles…")
        assertEquals(top.first(), press(Key.DirectionDown))
        assertEquals(top[1], press(Key.DirectionDown))
    }

    @Test
    fun `Holding Up stops at the first row`() {
        open(tracks = 3, current = 3)
        start("Track 2")
        assertStaysAtEnd(hold(Key.DirectionUp), top.first())
    }

    @Test
    fun `Holding Down stops at the last row`() {
        open(tracks = 3, current = 3)
        start("Track 2")
        assertStaysAtEnd(hold(Key.DirectionDown), "More subtitles…")
    }

    /** The far end is not drawn yet when the jump starts. */
    @Test
    fun `Both jumps work on a list longer than the screen`() {
        open(tracks = 14, current = TrackIndex.DISABLED)
        start("None")
        repeat(2) { press(Key.DirectionUp) }
        assertEquals("Get subtitles", focused())
        assertEquals("More subtitles…", press(Key.DirectionUp))
        assertEquals("Get subtitles", press(Key.DirectionDown))
    }

    @Test
    fun `Opens on the track that is on`() {
        open(tracks = 14, current = 11)
        assertEquals("Track 10", focused())
    }

    @Test
    fun `Opens on None with no subtitle on`() {
        open(tracks = 3, current = TrackIndex.DISABLED)
        assertEquals("None", focused())
    }

    /** With no subtitle on there is nothing to auto-match: two top rows. */
    @Test
    fun `No subtitle on, the two top rows are reachable`() {
        open(tracks = 2, current = TrackIndex.DISABLED)
        start("None")
        assertEquals(listOf("Subtitle timing", "Get subtitles"), List(2) { press(Key.DirectionUp) })
    }

    /** For eyes: the same single press (Up on "None") before and after the fix. */
    @Test
    fun `shot, one Up from None`() {
        open(tracks = 3, current = 3)
        start("None")
        press(Key.DirectionUp)
        captureScreenRoboImage("build/outputs/roborazzi/subtitle-menu-up-from-none.png")
    }
}
