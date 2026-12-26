package com.github.damontecres.wholphin.jellytip.shots

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import coil3.annotation.ExperimentalCoilApi
import coil3.asImage
import coil3.compose.AsyncImagePreviewHandler
import coil3.compose.LocalAsyncImagePreviewHandler
import com.github.damontecres.wholphin.jellytip.iptv.FailCause
import com.github.damontecres.wholphin.jellytip.iptv.HelpCopy
import com.github.damontecres.wholphin.jellytip.iptv.HelpTitle
import com.github.damontecres.wholphin.jellytip.iptv.IptvPlayState
import com.github.damontecres.wholphin.jellytip.iptv.IptvTarget
import com.github.damontecres.wholphin.jellytip.iptv.JellytipStreamHelpModel
import com.github.damontecres.wholphin.jellytip.iptv.JellytipStreamHelpScreen
import com.github.damontecres.wholphin.ui.theme.colors.PurpleThemeColors
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.ZoneId
import java.util.UUID

/** The failed-stream screen (made-up titles and art), 960x540 dp, keyboard input mode. */
@OptIn(ExperimentalCoilApi::class, ExperimentalTestApi::class, ExperimentalComposeUiApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-xhdpi")
class StreamHelpShotsTest {
    @get:Rule
    val compose = createComposeRule()

    @Before
    fun record() {
        System.setProperty("roborazzi.test.record", "true")
    }

    private val keyboardMode =
        object : InputModeManager {
            override val inputMode = InputMode.Keyboard

            override fun requestInputMode(inputMode: InputMode) = inputMode == InputMode.Keyboard
        }

    private val art by lazy {
        val b = Bitmap.createBitmap(640, 360, Bitmap.Config.ARGB_8888)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, 0f, 640f, 360f, 0xFF2B3A55.toInt(), 0xFFB5652B.toInt(), Shader.TileMode.CLAMP)
        Canvas(b).drawRect(0f, 0f, 640f, 360f, p)
        b.asImage()
    }

    private val min = 60_000L
    private val target = IptvTarget("p:m:1", "Signal Road", vodId = "p:m:1")
    private val own = HelpCopy(UUID(0, 1), 124 * min, 0, "English audio and subtitles", "https://x/a.jpg")
    private val titles =
        listOf(
            HelpTitle(UUID(0, 2), "Glass Ferry", true, 1996, 108 * min, 0, listOf("Thriller"), art = "https://x/b.jpg"),
            HelpTitle(UUID(0, 3), "Copper Dusk", true, 1994, 132 * min, 0, listOf("Mystery", "Noir"), art = "https://x/c.jpg"),
            HelpTitle(UUID(0, 4), "Winterless North", true, 1998, 114 * min, 42 * min, listOf("Thriller"), art = "https://x/d.jpg"),
        )

    private var found by mutableStateOf(JellytipStreamHelpModel.State(target))
    private val pressed = mutableListOf<String>()

    private var offlineNow by mutableStateOf(false)

    private fun show(
        name: String = "Signal Road",
        cause: FailCause = FailCause.GAVE_UP,
        message: String = "x",
        canRetry: Boolean = true,
        played: Boolean = false,
        offline: Boolean = false,
        artUrl: String? = "https://x/a.jpg",
        next: String? = null,
    ) {
        val failed = IptvPlayState.Failed(target, message, canRetry = canRetry, cause = cause)
        compose.setContent {
            CompositionLocalProvider(
                LocalInspectionMode provides true,
                LocalAsyncImagePreviewHandler provides AsyncImagePreviewHandler { art },
                LocalInputModeManager provides keyboardMode,
            ) {
                MaterialTheme(colorScheme = PurpleThemeColors.darkScheme) {
                    Surface(Modifier.fillMaxSize()) {
                        JellytipStreamHelpScreen(
                            name = name,
                            facts = listOf("2019", "Crime, Thriller"),
                            failed = failed,
                            played = played,
                            offline = offline || offlineNow,
                            found = found,
                            startMs = null,
                            me = "Bo",
                            myId = null,
                            art = artUrl,
                            onPlayOwn = { _, _ -> pressed += "own" },
                            onRetry = { pressed += "retry" },
                            onHome = { pressed += "home" },
                            next = next,
                            onNext = { pressed += "next" },
                            onTitle = { pressed += it.title },
                            clock = { 20 * 60 * min },
                            zone = ZoneId.of("UTC"),
                        )
                    }
                }
            }
        }
        settle()
    }

    private fun settle() {
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
    }

    private fun focused(label: String) = compose.onNode(hasText(label) and hasClickAction()).assertIsFocused()

    private fun press(key: Key) {
        compose.onRoot().performKeyInput { pressKey(key) }
        settle()
    }

    private fun shot(name: String) = compose.onRoot().captureRoboImage("build/outputs/roborazzi/stream-help-$name.png")

    @Test
    fun withTheLibraryCopy() {
        found = JellytipStreamHelpModel.State(target, looking = false, own = own, titles = titles)
        show()
        focused("Play from your library")
        shot("library-copy")
        press(Key.DirectionCenter)
        press(Key.DirectionRight)
        focused("Try internet TV again")
        press(Key.DirectionCenter)
        assertEquals(listOf("own", "retry"), pressed)
    }

    @Test
    fun withoutACopy() {
        found = JellytipStreamHelpModel.State(target, looking = false, ownKnown = true, titles = titles)
        show(cause = FailCause.BLOCKED, message = "All connections are in use right now.", played = true)
        focused("Try internet TV again")
        compose.onNode(hasText("Your library has no copy of this.")).assertExists()
        shot("no-copy")
        press(Key.DirectionDown)
        shot("no-copy-film-focused")
        press(Key.DirectionCenter)
        assertEquals(1, pressed.size)
        assertEquals(true, titles.any { it.title == pressed.single() })
    }

    @Test
    fun aCopyFoundLaterTakesTheFocus() {
        show()
        focused("Try internet TV again")
        found = found.copy(looking = false, own = own)
        settle()
        focused("Play from your library")
    }

    @Test
    fun butNotFromSomebodyWhoIsAlreadyChoosing() {
        show()
        press(Key.DirectionRight)
        focused("Back to Home")
        found = found.copy(looking = false, own = own)
        settle()
        focused("Back to Home")
    }

    @Test
    fun nothingButHome() {
        found = JellytipStreamHelpModel.State(target, looking = false)
        show(
            name = "The Extraordinarily Long Voyage of the Northern Lighthouse Keeper S2 E5",
            cause = FailCause.OTHER,
            message = "This file's format can't be played on the TV.",
            canRetry = false,
            artUrl = null,
        )
        focused("Back to Home")
        // The library could not be asked: nothing is said about it
        compose.onNode(hasText("Your library has no copy", substring = true)).assertDoesNotExist()
        shot("home-only-long-title")
    }

    /** Only without a library copy: that one goes on to the next episode by itself. */
    @Test
    fun theNextEpisodeStaysReachable() {
        found = JellytipStreamHelpModel.State(target, looking = false, ownKnown = true)
        show(name = "Harbour Watch S2 E5", next = "S2 E6")
        focused("Try internet TV again")
        shot("next-episode")
        press(Key.DirectionRight)
        focused("Next: S2 E6")
        press(Key.DirectionCenter)
        assertEquals(listOf("next"), pressed)
        found = found.copy(own = own)
        settle()
        compose.onNode(hasText("Next: S2 E6")).assertDoesNotExist()
        focused("Play from your library")
        press(Key.DirectionRight)
        focused("Try internet TV again")
    }

    /** The network drops while he stands on a film of the library: it goes, and the focus with it. */
    @Test
    fun theNetworkDropsUnderTheFocus() {
        found = JellytipStreamHelpModel.State(target, looking = false, own = own, titles = titles)
        show(played = true)
        press(Key.DirectionDown)
        offlineNow = true
        settle()
        focused("Try internet TV again")
    }

    @Test
    fun offlineOffersNoLibrary() {
        found = JellytipStreamHelpModel.State(target, looking = false, own = own, titles = titles)
        show(offline = true, played = true)
        focused("Try internet TV again")
        compose.onNode(hasText("Play from your library")).assertDoesNotExist()
        compose.onNode(hasText("Glass Ferry")).assertDoesNotExist()
        shot("offline")
    }

    /** The three buttons are shown whole (the third was cut to "Back to …" once). */
    @Test
    fun allThreeButtonsAreWhole() {
        found = JellytipStreamHelpModel.State(target, own = own, titles = titles)
        show()
        for (t in listOf("Play from your library", "Try internet TV again", "Back to Home")) {
            val out = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
            compose.onNode(hasText(t), useUnmergedTree = true).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult].action?.invoke(out)
            org.junit.Assert.assertFalse("$t is cut", out.single().isLineEllipsized(0))
        }
    }
}
