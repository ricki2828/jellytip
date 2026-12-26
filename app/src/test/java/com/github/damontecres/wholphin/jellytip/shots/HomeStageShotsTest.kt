package com.github.damontecres.wholphin.jellytip.shots

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.darkColorScheme
import coil3.annotation.ExperimentalCoilApi
import coil3.asImage
import coil3.compose.AsyncImagePreviewHandler
import coil3.compose.LocalAsyncImagePreviewHandler
import com.github.damontecres.wholphin.jellytip.stage.HomeStageActions
import com.github.damontecres.wholphin.jellytip.stage.HomeStageEntry
import com.github.damontecres.wholphin.jellytip.stage.HomeStageModel
import com.github.damontecres.wholphin.jellytip.stage.JellytipHomeStage
import com.github.damontecres.wholphin.jellytip.stage.JellytipHomeStageScrim
import com.github.damontecres.wholphin.jellytip.stage.JellytipStageBackdrop
import com.github.damontecres.wholphin.jellytip.stage.StageModel
import com.github.damontecres.wholphin.jellytip.stage.homeStagePlace
import com.github.damontecres.wholphin.ui.components.TimeDisplay
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Home's full-screen stage (made-up titles and art) over rows that stay behind it, as Home has them: pictures and the ways of
 * the remote. The real Home cannot be drawn here (it needs the companion), so this has its box, its rows and its Up rule.
 */
@OptIn(ExperimentalCoilApi::class, ExperimentalTestApi::class, ExperimentalComposeUiApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-xhdpi")
class HomeStageShotsTest {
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

    private var white = false
    private val art by lazy {
        val b = Bitmap.createBitmap(960, 540, Bitmap.Config.ARGB_8888)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        if (white) p.color = 0xFFFFFFFF.toInt() else p.shader = LinearGradient(0f, 0f, 960f, 540f, 0xFF24506B.toInt(), 0xFFB5652B.toInt(), Shader.TileMode.CLAMP)
        Canvas(b).drawRect(0f, 0f, 960f, 540f, p)
        b.asImage()
    }

    private val pick =
        StageModel(
            eyebrow = "TONIGHT'S PICK",
            title = "Harbour Fog",
            meta = listOf("2023", "1h 58m", "Ends at 9:58 pm"),
            overview = "A ferry mechanic traces a missing cargo manifest across three winter crossings before the port closes for good.",
            genres = listOf("Mystery", "Thriller", "Drama"),
            source = "Own library",
        )
    private val six =
        listOf(
            HomeStageEntry("a", "Low Tide", "S1 E3 · The Salt Shed", "18m left", "Ends at 8:18 pm", 0.6f),
            HomeStageEntry("b", "Winterless North", "1998", "1h 12m left", "Ends at 9:12 pm", 0.35f),
            HomeStageEntry("c", "Bramwell Station", "S2 E4 · Night Shift", "26m left", "Ends at 8:26 pm", 0.5f),
            HomeStageEntry("d", "The Long Crossing", "Internet TV", "34m left", "Ends at 8:34 pm", 0.7f),
            HomeStageEntry("e", "Copper Dusk", "1994", "1h 41m left", "Ends at 9:41 pm", 0.1f),
            HomeStageEntry("f", "A Title Far Too Long For The Width Of This Panel", "S11 E24 · An Equally Long Name", "1h 59m left", "Ends at 12:59 am", 0.2f),
        )
    private val full = HomeStageModel(pick, seen = "Ana saw it · Seen by Bo", myListOn = false, hasTrailer = true, person = "Bo", entries = six, pictures = six.associate { it.key to "https://x/${it.key}.jpg" })

    private var model by mutableStateOf(full)
    private var stageFocused by mutableStateOf(false)
    private var pageFocused by mutableStateOf(false)
    private var leftFromStage by mutableStateOf(true)

    /** HomePageContent's stageFull: he is on it, or nothing has focus and it is what he came from (or the first look). */
    private val onStage get() = stageFocused || (!pageFocused && leftFromStage)
    private var last by mutableStateOf("play")
    private var there by mutableStateOf(true)
    private val pressed = mutableListOf<String>()
    private val play = FocusRequester()
    private val back = FocusRequester()

    private fun show() {
        compose.setContent {
            CompositionLocalProvider(
                LocalInspectionMode provides true,
                LocalAsyncImagePreviewHandler provides AsyncImagePreviewHandler { art },
                LocalInputModeManager provides keyboardMode,
            ) {
                MaterialTheme(colorScheme = darkColorScheme()) {
                    if (there) Home()
                }
            }
        }
        settle()
        compose.runOnIdle { back.requestFocus() }
        settle()
    }

    @androidx.compose.runtime.Composable
    private fun Home() {
        val opening = remember { booleanArrayOf(false) }
        val row = remember { FocusRequester() }
        Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color(0xFF08080A)).onFocusChanged { pageFocused = it.hasFocus }) {
            JellytipStageBackdrop("https://x/a.jpg", Modifier.fillMaxWidth().height(378.dp), scrim = false)
            if (onStage) JellytipHomeStageScrim()
            Column(Modifier.fillMaxSize().padding(start = 88.dp, end = 16.dp)) {
                Box(Modifier.fillMaxWidth().height(302.dp)) {
                    JellytipHomeStage(
                        model = model,
                        actions =
                            HomeStageActions(
                                onPlay = { pressed += "play" },
                                onDetails = { pressed += "details" },
                                onMyList = { pressed += "mylist" },
                                onMore = { pressed += "more" },
                                onTrailer = { pressed += "trailer" },
                                onMovieNight = { pressed += "movienight" },
                                onSwitch = { pressed += "switch" },
                                onEntry = { pressed += "entry $it" },
                            ),
                        backRequester = back,
                        playRequester = play,
                        lastButton = last,
                        onButtonFocused = { last = it },
                        mayFocus = { onStage || opening[0] },
                        rowsDown = { row },
                        start = 8.dp,
                        end = 32.dp,
                        modifier =
                            Modifier
                                .homeStagePlace(540.dp)
                                .graphicsLayer { alpha = if (onStage) 1f else 0f }
                                .onFocusChanged {
                                    stageFocused = it.hasFocus
                                    if (it.hasFocus) leftFromStage = true
                                }
                                .focusGroup(),
                    )
                }
                LazyColumn(
                    Modifier.onFocusChanged { if (it.hasFocus) leftFromStage = false }.fillMaxWidth().height(238.dp).graphicsLayer { alpha = if (onStage) 0f else 1f }.onPreviewKeyEvent {
                        if (it.type == KeyEventType.KeyDown && it.key == Key.DirectionUp) {
                            opening[0] = true
                            play.requestFocus()
                            opening[0] = false
                            true
                        } else {
                            false
                        }
                    },
                ) {
                    items(listOf("r0", "r1")) { r ->
                        LazyRow(Modifier.then(if (r == "r0") Modifier.focusRequester(row) else Modifier).focusGroup()) {
                            items((0..5).toList()) { i -> Box(Modifier.testTag("$r-$i").padding(8.dp).width(180.dp).height(100.dp).background(androidx.compose.ui.graphics.Color.DarkGray).focusable()) }
                        }
                    }
                }
            }
            CompositionLocalProvider(com.github.damontecres.wholphin.ui.util.LocalClock provides com.github.damontecres.wholphin.ui.util.Clock(timeString = mutableStateOf("8:00 pm"))) { TimeDisplay() }
        }
    }

    private fun settle() {
        compose.mainClock.advanceTimeBy(600)
        compose.waitForIdle()
    }

    private fun press(keys: List<Key>) =
        keys.forEach {
            compose.onRoot().performKeyInput { pressKey(it) }
            settle()
        }

    private fun on(id: String) = compose.onNodeWithTag(if (id.startsWith("r")) id else "home-stage-$id").assertIsFocused()

    private fun shot(name: String) = compose.onRoot().captureRoboImage("build/outputs/roborazzi/home-stage-$name.png")

    @Test
    fun firstLook() {
        show()
        on("play")
        shot("play")
        press(listOf(Key.DirectionCenter))
        assertEquals(listOf("play"), pressed)
    }

    /** Who is watching and when each title ends are what the panel is for: never cut. */
    @Test
    fun theNameAndTheEndTimesAreWhole() {
        show()
        press(listOf(Key.DirectionUp, Key.DirectionRight, Key.DirectionDown))
        val seen = mutableSetOf<String>()

        fun look() {
            for (n in compose.onAllNodes(hasText("Ends at", substring = true) or hasText("Watching as", substring = true), useUnmergedTree = true).fetchSemanticsNodes()) {
                val out = mutableListOf<TextLayoutResult>()
                n.config[SemanticsActions.GetTextLayoutResult].action?.invoke(out)
                val text = out.single().layoutInput.text.text
                assertFalse("$text is cut", out.single().isLineEllipsized(0))
                seen += text
            }
        }
        look()
        repeat(5) {
            press(listOf(Key.DirectionDown))
            look()
        }
        assertTrue("Watching as Bo" in seen)
        assertEquals(6, seen.count { " left · Ends at " in it })
    }

    /** Every button is reached and does its own thing; nothing behind the screen is ever found on the way. */
    @Test
    fun allButtonsAreReached() {
        show()
        for (id in listOf("details", "mylist", "more", "trailer")) {
            press(listOf(Key.DirectionRight))
            on(id)
            press(listOf(Key.DirectionCenter))
        }
        press(listOf(Key.DirectionRight))
        on("entry:a")
        press(listOf(Key.DirectionUp))
        on("switch")
        press(listOf(Key.DirectionCenter, Key.DirectionLeft))
        on("movienight")
        press(listOf(Key.DirectionCenter, Key.DirectionUp))
        on("movienight")
        press(listOf(Key.DirectionDown))
        on("play")
        assertEquals(listOf("details", "mylist", "more", "trailer", "switch", "movienight"), pressed)
    }

    /** All six are there, not only the four that fit. */
    @Test
    fun thePanelScrollsToItsLastEntryThenTheRows() {
        show()
        press(listOf(Key.DirectionUp, Key.DirectionRight, Key.DirectionDown))
        for (id in listOf("a", "b", "c", "d", "e")) {
            on("entry:$id")
            press(listOf(Key.DirectionDown))
        }
        on("entry:f")
        shot("panel-end")
        press(listOf(Key.DirectionRight))
        on("entry:f")
        press(listOf(Key.DirectionCenter))
        assertEquals(listOf("entry f"), pressed)
        press(listOf(Key.DirectionDown))
        on("r0-0")
    }

    @Test
    fun downToTheRowsAndUpToPlay() {
        show()
        press(listOf(Key.DirectionRight, Key.DirectionDown))
        on("r0-0")
        shot("rows")
        // The hidden panel stands where Right looks: it takes no focus
        repeat(5) { press(listOf(Key.DirectionRight)) }
        on("r0-5")
        press(listOf(Key.DirectionRight))
        on("r0-5")
        press(listOf(Key.DirectionUp))
        on("play")
    }

    /** From the rows only Up opens the screen: whatever else asks for focus there (a search to the side, a late list) gets none. */
    @Test
    fun theHiddenScreenTakesNoFocus() {
        show()
        press(listOf(Key.DirectionDown))
        on("r0-0")
        for (id in listOf("entry:a", "switch", "movienight", "details")) {
            compose.onNodeWithTag("home-stage-$id").performSemanticsAction(SemanticsActions.RequestFocus)
            settle()
            on("r0-0")
        }
    }

    @Test
    fun backLandsOnTheEntryThatWasOpened() {
        show()
        press(listOf(Key.DirectionUp, Key.DirectionRight, Key.DirectionDown, Key.DirectionDown, Key.DirectionDown, Key.DirectionDown, Key.DirectionDown))
        on("entry:e")
        there = false
        settle()
        there = true
        settle()
        compose.runOnIdle { back.requestFocus() }
        settle()
        on("entry:e")
    }

    /** A title that was finished elsewhere stays while the remote is on it, and goes when it moves on. */
    @Test
    fun anEntryDoesNotVanishUnderTheRemote() {
        show()
        press(listOf(Key.DirectionUp, Key.DirectionRight, Key.DirectionDown))
        on("entry:a")
        model = full.copy(entries = six.drop(1))
        settle()
        on("entry:a")
        press(listOf(Key.DirectionDown))
        on("entry:b")
        compose.onNodeWithTag("home-stage-entry:a").assertDoesNotExist()
        press(listOf(Key.DirectionUp))
        on("switch")
    }

    /** The first entry has scrolled away: Right and Down still find the list. */
    @Test
    fun theScrolledPanelIsReachedAgain() {
        show()
        press(listOf(Key.DirectionUp, Key.DirectionRight) + List(6) { Key.DirectionDown })
        on("entry:f")
        compose.onNodeWithTag("home-stage-entry:a").assertDoesNotExist()
        press(listOf(Key.DirectionLeft))
        on("trailer")
        press(listOf(Key.DirectionRight))
        assertTrue(last.startsWith("entry:"))
        on(last)
        press(listOf(Key.DirectionLeft, Key.DirectionUp, Key.DirectionRight))
        on("switch")
        press(listOf(Key.DirectionDown))
        assertTrue(last.startsWith("entry:"))
        on(last)
    }

    /** What he just watched is sorted first in the fresh list: it stays under the remote and in the picture. */
    @Test
    fun theWatchedEntryStaysInViewWhenItMovesUp() {
        show()
        press(listOf(Key.DirectionUp, Key.DirectionRight) + List(6) { Key.DirectionDown })
        on("entry:f")
        model = full.copy(entries = listOf(six[5]) + six.take(5))
        settle()
        on("entry:f")
        compose.onNodeWithTag("home-stage-entry:f").assertIsDisplayed()
    }

    /** A list that has not answered is not counted. */
    @Test
    fun anUnfinishedCountIsNotSaid() {
        model = full.copy(counted = false)
        show()
        compose.onAllNodes(hasText("in progress", substring = true)).assertCountEquals(0)
        model = full
        settle()
        compose.onAllNodes(hasText("6 in progress", substring = true)).assertCountEquals(1)
    }

    /** An older server, internet TV only, nothing started, no trailer, no name. */
    @Test
    fun theLeast() {
        white = true
        model = HomeStageModel(StageModel("TONIGHT'S PICK", "The Extraordinarily Long Voyage of the Northern Lighthouse Keeper", meta = listOf("2019"), source = "Internet TV"), entries = emptyList())
        show()
        on("play")
        shot("least-on-white")
        press(listOf(Key.DirectionRight, Key.DirectionRight))
        on("more")
        press(listOf(Key.DirectionRight))
        on("switch")
        press(listOf(Key.DirectionDown))
        on("r0-0")
    }
}
