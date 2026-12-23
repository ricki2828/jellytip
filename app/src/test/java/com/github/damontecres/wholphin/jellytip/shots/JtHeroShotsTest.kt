package com.github.damontecres.wholphin.jellytip.shots

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.darkColorScheme
import com.github.damontecres.wholphin.jellytip.JellytipDetailsBlockContent
import com.github.damontecres.wholphin.jellytip.JellytipHeroActions
import com.github.damontecres.wholphin.jellytip.details.buildDetailsHero
import com.github.damontecres.wholphin.jellytip.rows.JellytipCollection
import com.github.damontecres.wholphin.jellytip.rows.MissingPoster
import com.github.damontecres.wholphin.jellytip.specials.SpecialTokens
import com.github.damontecres.wholphin.jellytip.stage.JellytipStageActions
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/*
 * The hero's action buttons, driven by the remote's keys: the real details row and the real Home stage row. What each key does
 * is asserted; the pictures are for eyes.
 */
@OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-xhdpi")
class JtHeroShotsTest {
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

    private val clicked = mutableListOf<String>()
    private var inList by mutableStateOf(false)

    private fun toggleList() {
        clicked += "mylist"
        inList = !inList
    }

    @Composable
    private fun Tv(content: @Composable () -> Unit) {
        CompositionLocalProvider(LocalInspectionMode provides true, LocalInputModeManager provides keyboardMode) {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.linearGradient(listOf(Color(0xFF08080A), Color(0xFF1B2433), Color(0xFF35506B))),
                    ),
                ) { content() }
            }
        }
    }

    private val hero =
        buildDetailsHero(
            title = "The Long Harbour",
            productionYear = 2024,
            officialRating = null,
            runTimeTicks = 112 * 600_000_000L,
            genres = listOf("Drama"),
            fileBadges = emptyList(),
            directors = emptyList(),
            overview = "A ferry pilot takes one last night crossing.",
        )

    @Composable
    private fun Details() {
        JellytipDetailsBlockContent(
            hero = hero,
            actions =
                JellytipHeroActions(
                    playLabel = "Play",
                    onPlay = { clicked += "play" },
                    myListOn = inList,
                    onMyList = ::toggleList,
                    onTrailer = { clicked += "trailer" },
                    onMore = { clicked += "more" },
                ),
            trailers = emptyList(),
            onTrailer = {},
            onOverview = {},
            buttonRowModifier = Modifier,
            modifier = Modifier.fillMaxSize(),
        )
    }

    @Composable
    private fun Stage() {
        Box(Modifier.fillMaxSize()) {
            JellytipStageActions(
                playLabel = "Play",
                onPlay = { clicked += "play" },
                onPlayLong = { clicked += "play-long" },
                myListOn = inList,
                onMyList = ::toggleList,
                onTrailer = { clicked += "trailer" },
                onMore = { clicked += "more" },
                firstRequester = remember { FocusRequester() },
                modifier = Modifier.align(Alignment.BottomStart).padding(start = 96.dp, bottom = 60.dp),
            )
        }
    }

    private fun advance(ms: Long) {
        compose.mainClock.advanceTimeBy(ms)
        compose.waitForIdle()
    }

    private fun set(
        first: String,
        content: @Composable () -> Unit,
    ) {
        compose.mainClock.autoAdvance = false
        compose.setContent { Tv(content) }
        advance(1200)
        compose.onNodeWithTag(first).requestFocus()
        advance(1200)
    }

    private fun press(key: Key) {
        compose.onNode(isFocused()).performKeyInput { pressKey(key) }
        compose.runOnIdle { Snapshot.sendApplyNotifications() }
        advance(500)
    }

    private fun focusedTag(): String = compose.onNode(isFocused()).fetchSemanticsNode().config.getOrNull(SemanticsProperties.TestTag).orEmpty()

    /** Right to the end, then Left back: every stop. OK once on each on the way out. */
    private fun walk(): List<String> {
        val stops = mutableListOf(focusedTag())
        press(Key.DirectionCenter)
        for (key in listOf(Key.DirectionRight, Key.DirectionLeft)) {
            while (stops.size < 20) {
                press(key)
                val now = focusedTag()
                if (now == stops.last()) break
                stops += now
                if (key == Key.DirectionRight) press(Key.DirectionCenter)
            }
        }
        return stops
    }

    @Test
    fun detailsKeysGoWhereTheyDid() {
        set("hero-play") { Details() }
        assertEquals(
            listOf("hero-play", "hero-mylist", "hero-trailer", "hero-more", "hero-trailer", "hero-mylist", "hero-play"),
            walk(),
        )
        assertEquals(listOf("play", "mylist", "trailer", "more"), clicked)
    }

    @Test
    fun stageKeysGoWhereTheyDid() {
        set("stage-play") { Stage() }
        assertEquals(
            listOf("stage-play", "stage-mylist", "stage-more", "stage-trailer", "stage-more", "stage-mylist", "stage-play"),
            walk(),
        )
        assertEquals(listOf("play", "mylist", "more", "trailer"), clicked)
    }

    /** Up from Trailer leaves the row and Down comes back to it, on More: what the buttons did before the kit (run 51225355655). */
    @Test
    fun upAndDownGoWhereTheyDid() {
        set("hero-play") { Details() }
        press(Key.DirectionRight)
        press(Key.DirectionRight)
        assertEquals("hero-trailer", focusedTag())
        press(Key.DirectionUp)
        val above = focusedTag()
        press(Key.DirectionDown)
        assertEquals("up went to '$above'", "hero-more", focusedTag())
    }

    /** OK on My list keeps focus on it, both ways, and says what OK would do next. */
    @Test
    fun myListKeepsFocus() {
        set("hero-play") { Details() }
        press(Key.DirectionRight)

        fun label() =
            compose
                .onNode(isFocused())
                .fetchSemanticsNode()
                .config
                .getOrNull(SemanticsProperties.ContentDescription)
                ?.joinToString()
        assertEquals("Add to My list", label())
        press(Key.DirectionCenter)
        assertEquals("hero-mylist", focusedTag())
        assertEquals("Remove from My list", label())
        press(Key.DirectionCenter)
        assertEquals("hero-mylist", focusedTag())
        assertEquals("Add to My list", label())
    }

    /** Film for eyes: right to My list, OK, right, right. Frame by frame from the moment each key goes down. */
    @Test
    fun film() {
        set("hero-play") { Details() }
        var n = 0

        fun shoot(count: Int) =
            repeat(count) {
                compose.onRoot().captureRoboImage("build/outputs/roborazzi/jthero-film-%03d.png".format(n++))
                compose.mainClock.advanceTimeByFrame()
            }

        fun key(
            key: Key,
            frames: Int,
        ) {
            compose.onNode(isFocused()).performKeyInput { keyDown(key) }
            compose.runOnIdle { Snapshot.sendApplyNotifications() }
            shoot(3)
            compose.onNode(isFocused()).performKeyInput { keyUp(key) }
            compose.runOnIdle { Snapshot.sendApplyNotifications() }
            shoot(frames - 3)
        }
        shoot(1)
        key(Key.DirectionRight, 20)
        key(Key.DirectionCenter, 24)
        key(Key.DirectionRight, 20)
        key(Key.DirectionRight, 20)
    }

    @Test
    fun stagePicture() {
        inList = true
        set("stage-mylist") { Stage() }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/jthero-stage.png")
    }

    @Test
    fun getItBadge() {
        val part = JellytipCollection.Missing(tmdbId = 1, title = "Low Tide", year = 2021, posterUrl = null, released = true)
        compose.setContent {
            Tv {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.padding(96.dp)) {
                    Box(Modifier.size(SpecialTokens.POSTER_W, SpecialTokens.POSTER_H).background(Color(0xFF141414))) { MissingPoster(part, showGetIt = true) }
                    Box(Modifier.size(SpecialTokens.POSTER_W, SpecialTokens.POSTER_H).background(Color(0xFF141414))) { MissingPoster(part, showGetIt = false) }
                }
            }
        }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/jthero-getit.png")
    }
}
