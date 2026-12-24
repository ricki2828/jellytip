package com.github.damontecres.wholphin.jellytip.shots

import androidx.compose.animation.core.SnapSpec
import androidx.compose.animation.core.TweenSpec
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import com.github.damontecres.wholphin.jellytip.JellytipFocus
import com.github.damontecres.wholphin.jellytip.home.JellytipPalette
import com.github.damontecres.wholphin.jellytip.kit.JT_GALLERY_PAGE
import com.github.damontecres.wholphin.jellytip.kit.JtDipForm
import com.github.damontecres.wholphin.jellytip.kit.JtDipIcon
import com.github.damontecres.wholphin.jellytip.kit.JtDipMove
import com.github.damontecres.wholphin.jellytip.kit.JtDuration
import com.github.damontecres.wholphin.jellytip.kit.JtEase
import com.github.damontecres.wholphin.jellytip.kit.JtIcon
import com.github.damontecres.wholphin.jellytip.kit.JtIconData
import com.github.damontecres.wholphin.jellytip.kit.JtIcons
import com.github.damontecres.wholphin.jellytip.kit.JtKitGallery
import com.github.damontecres.wholphin.jellytip.kit.JtPartOverride
import com.github.damontecres.wholphin.jellytip.kit.isSpot
import com.github.damontecres.wholphin.jellytip.kit.jtTweenSpec
import com.github.damontecres.wholphin.jellytip.kit.planDip
import com.github.damontecres.wholphin.jellytip.kit.pressScale
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/*
 * Shots of the jtkit gallery (Roborazzi inside the CI Robolectric step): every icon, a page at a time, the spots and
 * tokens, what each part override does, and the dip motion frame by frame. Drawing an icon parses its path data, so a drawing Compose cannot read fails here.
 * Same harness as SweepUiShotsTest.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-xhdpi")
class JtKitShotsTest {
    @get:Rule
    val compose = createComposeRule()

    @Before
    fun record() {
        System.setProperty("roborazzi.test.record", "true")
    }

    private fun out(name: String) = "build/outputs/roborazzi/$name.png"

    @Composable
    private fun Tv(content: @Composable () -> Unit) {
        MaterialTheme(colorScheme = com.github.damontecres.wholphin.ui.theme.colors.PurpleThemeColors.darkScheme) {
            Surface(Modifier.fillMaxSize()) { Box(Modifier.fillMaxSize().background(JellytipPalette.Night)) { content() } }
        }
    }

    @Test
    fun icons() {
        val pages = JtIcons.All.filter { !it.isSpot }.chunked(JT_GALLERY_PAGE)
        var page by mutableStateOf(0)
        compose.setContent { Tv { JtKitGallery(icons = pages[page], showTokens = false) } }
        pages.indices.forEach { i ->
            page = i
            compose.waitForIdle()
            compose.onRoot().captureRoboImage(out("jtkit-icons-${i + 1}"))
        }
    }

    @Test
    fun spotsAndTokens() {
        compose.setContent { Tv { JtKitGallery(icons = JtIcons.All.filter { it.isSpot }) } }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(out("jtkit-tokens"))
    }

    /** Rows: as drawn, trim 0.25, alpha 0.3, moved 4 units down, scaled to half about the middle. */
    @Test
    fun partOverrides() {
        val rows: List<JtPartOverride.() -> Unit> =
            listOf(
                {},
                { trim = 0.25f },
                { alpha = 0.3f },
                { translateY = 4f },
                {
                    scaleX = 0.5f
                    scaleY = 0.5f
                },
            )
        compose.setContent {
            Tv {
                Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    rows.forEach { change -> OverrideRow(change) }
                }
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(out("jtkit-part-overrides"))
    }

    @Composable
    private fun OverrideRow(change: JtPartOverride.() -> Unit) {
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            JtIcons.All.take(8).forEach { icon: JtIconData ->
                JtIcon(icon, tint = JellytipPalette.Vanilla, size = 72.dp) {
                    icon.partNames.forEach { name -> part(name) { change() } }
                }
            }
        }
    }

    /**
     * One change on a row of icons (72 dp, then the small drawing at 18 dp, then heart on cream), shot before it, on its
     * first frame, at three steps on the way and settled. No frame may show the finished look early or a blank coat late.
     * The last heart on cream is a plain JtIcon given the same change: what it shows on "first frame" is what Compose had
     * drawn by then, so a move is late only if it is later than this one. [oldFirstFrame] keeps the sequence these shots
     * used at first (state set, one frame), which is taken before the change is composed.
     */
    private fun steps(
        name: String,
        fromOn: Boolean,
        toOn: Boolean,
        swapTo: JtIconData? = null,
        offAtOnce: Boolean = false,
        oldFirstFrame: Boolean = false,
    ) {
        val row = listOf(JtIcons.Heart, JtIcons.Pause, JtIcons.Watch, JtIcons.SkipForward, JtIcons.Add, JtIcons.Ask)
        var changed by mutableStateOf(false)
        var composed = false
        compose.mainClock.autoAdvance = false
        compose.setContent {
            val now = changed
            SideEffect { composed = now }
            Tv {
                Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    listOf(72.dp, 18.dp).forEach { size ->
                        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                            row.forEach { icon ->
                                JtDipIcon(
                                    icon = if (changed && swapTo != null) swapTo else icon,
                                    on = if (changed) toOn else fromOn,
                                    tint = JellytipPalette.Vanilla,
                                    size = size,
                                    offAtOnce = offAtOnce,
                                )
                            }
                        }
                    }
                    Row(Modifier.background(JellytipFocus.Cream), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                        JtDipIcon(
                            JtIcons.Heart,
                            on = if (changed) toOn else fromOn,
                            tint = JellytipPalette.Night,
                            size = 72.dp,
                            offAtOnce = offAtOnce,
                        )
                        JtIcon(JtIcons.Heart, on = if (changed) toOn else fromOn, tint = JellytipPalette.Night, size = 72.dp)
                    }
                }
            }
        }
        compose.mainClock.advanceTimeBy(200)

        fun shoot(step: String) = compose.onRoot().captureRoboImage(out("jtkit-$name-$step"))
        shoot("0-before")
        compose.runOnIdle {
            changed = true
            // With the test clock stopped nothing tells Compose about the write until the next capture, a frame too late
            if (!oldFirstFrame) Snapshot.sendApplyNotifications()
        }
        compose.mainClock.advanceTimeByFrame()
        if (!oldFirstFrame) {
            var frames = 1
            while (!composed && frames < 5) {
                compose.mainClock.advanceTimeByFrame()
                frames++
            }
            println("jtkit-$name: the change was composed on frame $frames")
            assertTrue("the change was never composed", composed)
        }
        shoot("1-first-frame")
        listOf("2" to 48L, "3" to 48L, "4" to 80L).forEach { (step, ms) ->
            compose.mainClock.advanceTimeBy(ms)
            shoot(step)
        }
        compose.mainClock.advanceTimeBy(400)
        shoot("5-settled")
    }

    @Test
    fun dipOn() = steps("dip-on", fromOn = false, toOn = true)

    @Test
    fun dipOff() = steps("dip-off", fromOn = true, toOn = false)

    @Test
    fun offAtOnce() = steps("dip-off-at-once", fromOn = true, toOn = false, offAtOnce = true)

    @Test
    fun offAtOnceOldFirstFrame() = steps("control-old-first-frame", fromOn = true, toOn = false, offAtOnce = true, oldFirstFrame = true)

    @Test
    fun arrivesOn() = steps("dip-arrives-on", fromOn = false, toOn = true, swapTo = JtIcons.Check)

    @Test
    fun dipPlan() {
        val form = JtDipForm(clip = "M0 0", rest = 15.6f, dip = 8.4f, phase = 0f)

        fun plan(
            on: Boolean,
            iconChanged: Boolean = false,
            offAtOnce: Boolean = false,
            reduced: Boolean = false,
            y: Float = 11.3f,
        ) = planDip(form, iconChanged, on, offAtOnce, reduced, y)

        fun check(
            move: JtDipMove?,
            from: Float,
            over: Float,
            end: Float,
            millis: Int,
        ) {
            requireNotNull(move)
            assertEquals(from, move.y(0f), 0.01f)
            assertEquals(over, move.y(0.72f), 0.01f)
            assertEquals(end, move.y(1f), 0.01f)
            assertEquals(millis, move.millis)
        }
        // from 11.3: an interrupted move carries on from where the wave is
        check(plan(on = true), 11.3f, 7.8f, 8.4f, 240)
        check(plan(on = false), 11.3f, 16.2f, 15.6f, 240)
        check(plan(on = true, iconChanged = true), 25f, 7.8f, 8.4f, 260)
        check(plan(on = false, iconChanged = true), 25f, 15f, 15.6f, 200)
        assertNull(plan(on = false, offAtOnce = true))
        assertNull(plan(on = false, reduced = true))
        assertNull(plan(on = true, iconChanged = true, reduced = true))
        val fade = requireNotNull(plan(on = true, reduced = true))
        assertTrue(fade.fade)
        assertEquals(120, fade.millis)
    }

    @Test
    fun pressGoesInOutAndBack() {
        val want = listOf(0f to 1f, 0.15f to 0.98f, 0.3f to 0.96f, 0.7f to 1.02f, 1f to 1f)
        want.forEach { (t, scale) -> assertEquals(scale, pressScale(1f, t), 0.001f) }
        assertEquals("a second press starts from the current size", 0.97f, pressScale(0.97f, 0f), 0.001f)
    }

    @Test
    fun reducedMotionLeavesOnlyAShortFade() {
        val normal = jtTweenSpec<Float>(JtDuration.FOCUS, JtEase.Cinema, reduced = false)
        assertEquals(JtDuration.FOCUS, (normal as TweenSpec<Float>).durationMillis)
        assertTrue(jtTweenSpec<Float>(JtDuration.FOCUS, JtEase.Cinema, reduced = true) is SnapSpec<Float>)
        val fade = jtTweenSpec<Float>(JtDuration.MOMENT, JtEase.Cinema, reduced = true, opacity = true)
        assertEquals(120, (fade as TweenSpec<Float>).durationMillis)
    }
}
