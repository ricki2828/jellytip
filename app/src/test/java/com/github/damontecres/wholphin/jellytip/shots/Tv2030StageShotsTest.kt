package com.github.damontecres.wholphin.jellytip.shots

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.darkColorScheme
import coil3.annotation.ExperimentalCoilApi
import coil3.asImage
import coil3.compose.AsyncImagePreviewHandler
import coil3.compose.LocalAsyncImagePreviewHandler
import com.github.damontecres.wholphin.jellytip.home.JellytipPalette
import com.github.damontecres.wholphin.jellytip.stage.JellytipNightRibbonView
import com.github.damontecres.wholphin.jellytip.stage.JellytipStageActions
import com.github.damontecres.wholphin.jellytip.stage.JellytipStageBackdrop
import com.github.damontecres.wholphin.jellytip.stage.JellytipStageRules
import com.github.damontecres.wholphin.jellytip.stage.JellytipStageRules.Slot
import com.github.damontecres.wholphin.jellytip.stage.JellytipStageRules.SlotKind
import com.github.damontecres.wholphin.jellytip.stage.JellytipStageRules.Target
import com.github.damontecres.wholphin.jellytip.stage.JellytipStageText
import com.github.damontecres.wholphin.jellytip.stage.StageModel
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/*
 * System 2030 "Tonight's Stage" on Home: the Evening Director hero (text + actions over fixture art), the Living Night
 * Ribbon (3 slots / 1 slot / a live game) — the real stage composables with synthetic data and art. For eyes.
 */
@OptIn(ExperimentalCoilApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-xhdpi")
class Tv2030StageShotsTest {
    @get:Rule
    val compose = createComposeRule()

    @Before
    fun record() {
        System.setProperty("roborazzi.test.record", "true")
    }

    private fun out(name: String) = "build/outputs/roborazzi/$name.png"

    /** A night city: dark blue sky, warm lights low on the right (the stage's left side must stay legible). */
    private val photo by lazy {
        val b = Bitmap.createBitmap(960, 540, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, 0f, 0f, 540f, 0xFF0E1A2E.toInt(), 0xFF2A2230.toInt(), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, 960f, 540f, p)
        p.shader = null
        for (i in 0 until 40) {
            p.color = if (i % 3 == 0) 0xFFFFC870.toInt() else 0xFF9FB8E0.toInt()
            val x = 420f + (i * 37) % 520
            val y = 160f + (i * 53) % 260
            c.drawRect(x, y, x + 6f, y + 10f, p)
        }
        b.asImage()
    }

    /** A white title card (a distributor ident, a bright frame): the stage's text must stay readable on it. */
    private val white by lazy {
        val b = Bitmap.createBitmap(960, 540, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(0xFFFFFFFF.toInt())
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = 0xFFDADADA.toInt()
        c.drawRect(180f, 200f, 760f, 300f, p)
        b.asImage()
    }

    private var bright = false

    @Composable
    private fun Tv(content: @Composable () -> Unit) {
        val handler = AsyncImagePreviewHandler { if (bright) white else photo }
        CompositionLocalProvider(LocalInspectionMode provides true, LocalAsyncImagePreviewHandler provides handler) {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Box(Modifier.fillMaxSize().background(JellytipPalette.Night)) { content() }
            }
        }
    }

    private fun shot(
        name: String,
        focusTag: String? = null,
        content: @Composable () -> Unit,
    ) {
        compose.setContent { Tv(content) }
        compose.waitForIdle()
        if (focusTag != null) runCatching { compose.onNodeWithTag(focusTag).requestFocus() }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(700)
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(out(name))
    }

    private val model =
        StageModel(
            eyebrow = "TONIGHT'S PICK",
            title = "Night Harbour",
            meta = listOf("1981", "2h 02m", "Ends at 11:58 pm"),
            chips = listOf("4K DV", "ATMOS"),
            scores = listOf(JellytipStageRules.Score("IMDB", "7.4"), JellytipStageRules.Score("RT", "96%"), JellytipStageRules.Score("LB", "4.1"), JellytipStageRules.Score("MC", "78")),
            mine = "★ 4.5 You",
            reason = "The same lonely professional, fourteen years earlier: wet asphalt and a synth score turned into pure tension.",
            quote = "Every frame hums with a safe-cracker's patience.",
            quoteSource = "Letterboxd",
        )

    private val game = Slot("g:1", SlotKind.LIVE_NOW, JellytipStageRules.label(SlotKind.LIVE_NOW), "8:15 – 10:05 pm", "Panthers v Warriors", null, Target.Game("Panthers v Warriors", null))
    private val fits = Slot("f:1", SlotKind.FITS, JellytipStageRules.label(SlotKind.FITS), "until 11:58 pm", "Night Harbour (1981)", "2h 02m", Target.Film("1"))
    private val alt = Slot("f:2", SlotKind.ALTERNATE, JellytipStageRules.label(SlotKind.ALTERNATE), "until 11:52 pm", "In the Mood (2000)", "1h 38m", Target.Film("2"))
    private val later = Slot("g:2", SlotKind.LATER, JellytipStageRules.label(SlotKind.LATER), "9:40 – 11:30 pm", "Storm v Titans", "Kick-off 9:40 pm", Target.Game("Storm v Titans", null))

    @Composable
    private fun Stage(
        slots: List<Slot>,
        myListOn: Boolean? = false,
        trailer: Boolean = true,
    ) {
        Box(Modifier.fillMaxSize()) {
            JellytipStageBackdrop("https://image.tmdb.org/t/p/w1280/fixture.jpg", Modifier.fillMaxSize())
            Column(
                verticalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.align(Alignment.BottomStart).padding(start = 96.dp, bottom = 28.dp),
            ) {
                JellytipStageText(model)
                JellytipStageActions(
                    playLabel = "Play",
                    onPlay = {},
                    onPlayLong = {},
                    myListOn = myListOn,
                    onMyList = {},
                    onTrailer = if (trailer) ({}) else null,
                    onMore = {},
                    firstRequester = remember { FocusRequester() },
                )
                JellytipNightRibbonView(slots, restoreKey = null, onFocusSlot = {}, onOpen = {})
            }
        }
    }

    @Test
    fun stagePlayFocused() = shot("tv2030-stage-play", "stage-play") { Stage(listOf(game, fits, alt)) }

    @Test
    fun stageNoRibbonNoTrailer() {
        shot("tv2030-stage-noribbon", "stage-more") { Stage(emptyList(), myListOn = true, trailer = false) }
        // No trailer: the button is left out, so D-pad cannot stop on a dead control
        assertEquals(0, compose.onAllNodesWithTag("stage-trailer", useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    @Test
    fun ribbonThreeSlots() = shot("tv2030-ribbon-3", "ribbon-f:1") { Stage(listOf(game, fits, alt)) }

    @Test
    fun ribbonOneSlot() =
        shot("tv2030-ribbon-1", "ribbon-f:1") {
            Box(Modifier.fillMaxSize().padding(48.dp)) { JellytipNightRibbonView(listOf(fits), restoreKey = null, onFocusSlot = {}, onOpen = {}) }
        }

    @Test
    fun ribbonLiveGameFocused() =
        shot("tv2030-ribbon-live", "ribbon-g:1") {
            Box(Modifier.fillMaxSize().padding(48.dp)) { JellytipNightRibbonView(listOf(game, fits, later), restoreKey = null, onFocusSlot = {}, onOpen = {}) }
        }

    private fun layoutOf(tag: String): TextLayoutResult {
        val node = compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
        val out = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(out)
        return out.single()
    }

    /** The three longest labels and the longest time range (across am/pm) are shown whole, never cut with "…". */
    @Test
    fun ribbonLabelsFit() {
        val longTime = later.copy(key = "g:3", time = "11:30 am – 1:05 pm")
        // The three longest labels: UP NEXT · FITS BEDTIME, CONTINUE JOURNEY, LATER TONIGHT
        val journey = JellytipStageRules.journeySlot(JellytipStageRules.ActiveJourney("jv1", "The 21st Century's 100 Greatest Films", "Inside Llewyn Davis", step = 11, total = 102))
        val slots = listOf(fits, journey, longTime)
        shot("tv2030-ribbon-labels", "ribbon-f:1") {
            Box(Modifier.fillMaxSize().padding(48.dp)) { JellytipNightRibbonView(slots, restoreKey = null, onFocusSlot = {}, onOpen = {}) }
        }
        for (s in slots) {
            for (tag in listOf("ribbon-label-" + s.key, "ribbon-time-" + s.key)) {
                val r = layoutOf(tag)
                assertFalse("$tag cut: ${r.layoutInput.text}", r.isLineEllipsized(0))
                assertFalse("$tag overflows: ${r.layoutInput.text}", r.hasVisualOverflow)
            }
        }
    }

    /** Stage with the carousel's slides kept (owner 16-Dec): his live game (playable), tonight's film, his journey. */
    @Test
    fun ribbonKeepsCarouselSlides() {
        val zone = java.time.ZoneId.of("Pacific/Auckland")
        val kick = java.time.OffsetDateTime.parse("2026-12-02T19:40:00+13:00").toEpochSecond()
        val match = JellytipStageRules.liveSlot(JellytipStageRules.LiveGame("fx1", "Panthers", "Warriors", kickoffSec = kick, league = "NRL"), zone)
        val journey = JellytipStageRules.journeySlot(JellytipStageRules.ActiveJourney("jv1", "The Road to Heat", "Thief (1981)", step = 3, total = 6))
        shot("tv2030-ribbon-kept", "ribbon-m:fx1") {
            Box(Modifier.fillMaxSize().padding(48.dp)) { JellytipNightRibbonView(listOf(match, fits, journey), restoreKey = null, onFocusSlot = {}, onOpen = {}) }
        }
    }

    /** Text over a white backdrop: the 2030 left scrim (obsidian 0.92 over the text column) keeps it readable. */
    @Test
    fun stageOverWhiteBackdrop() {
        bright = true
        shot("tv2030-stage-white", "stage-play") { Stage(listOf(fits)) }
    }
}
