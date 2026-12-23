package com.github.damontecres.wholphin.jellytip.shots

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.github.damontecres.wholphin.jellytip.JellytipFocus
import com.github.damontecres.wholphin.jellytip.home.JellytipPalette
import com.github.damontecres.wholphin.jellytip.kit.JtBadgeDip
import com.github.damontecres.wholphin.jellytip.kit.JtDipIcon
import com.github.damontecres.wholphin.jellytip.kit.JtIcon
import com.github.damontecres.wholphin.jellytip.kit.JtIconData
import com.github.damontecres.wholphin.jellytip.kit.JtIcons
import com.github.damontecres.wholphin.jellytip.kit.JtPlayLayer
import com.github.damontecres.wholphin.jellytip.kit.JtPlayMoment
import com.github.damontecres.wholphin.jellytip.kit.JtSpot
import com.github.damontecres.wholphin.jellytip.kit.JtTurnOn
import com.github.damontecres.wholphin.jellytip.kit.jtBadgeDip
import com.github.damontecres.wholphin.jellytip.kit.jtFocusFill
import com.github.damontecres.wholphin.jellytip.kit.rememberJtBadgeDip
import com.github.damontecres.wholphin.jellytip.kit.rememberJtPlayMoment
import com.github.damontecres.wholphin.ui.theme.JellytipFontFamily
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

/*
 * The kit's moves frame by frame, as JtKitShotsTest shoots the dip: before, the first frame the change is composed on, on the
 * way, settled. In the icon shots the lower rows are plain JtIcons in the settled state: at the end upper and lower must match.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-xhdpi")
class JtMotionShotsTest {
    @get:Rule
    val compose = createComposeRule()

    @Before
    fun record() {
        System.setProperty("roborazzi.test.record", "true")
    }

    private fun shoot(name: String) = compose.onRoot().captureRoboImage("build/outputs/roborazzi/jtkit-$name.png")

    @Composable
    private fun Tv(content: @Composable () -> Unit) {
        MaterialTheme(colorScheme = com.github.damontecres.wholphin.ui.theme.colors.PurpleThemeColors.darkScheme) {
            Surface(Modifier.fillMaxSize()) { Box(Modifier.fillMaxSize().background(JellytipPalette.Night)) { content() } }
        }
    }

    /** Shoots [content] before the change, on the frame that first shows it, at each of [at] (ms after that) and settled. */
    private fun film(
        name: String,
        at: List<Long>,
        settleBy: Long,
        content: @Composable (changed: Boolean) -> Unit,
    ) {
        var changed by mutableStateOf(false)
        var composed = false
        compose.mainClock.autoAdvance = false
        compose.setContent {
            val now = changed
            SideEffect { composed = now }
            Tv { content(now) }
        }
        compose.mainClock.advanceTimeBy(200)
        shoot("$name-0-before")
        compose.runOnIdle {
            changed = true
            // With the test clock stopped nothing tells Compose about the write until the next capture, a frame too late
            Snapshot.sendApplyNotifications()
        }
        var frames = 0
        while (!composed && frames < 5) {
            compose.mainClock.advanceTimeByFrame()
            frames++
        }
        assertTrue("the change was never composed", composed)
        shoot("$name-1-first-frame")
        var now = 0L
        at.forEachIndexed { i, ms ->
            compose.mainClock.advanceTimeBy(ms - now)
            now = ms
            shoot("$name-${i + 2}-at-$ms")
        }
        compose.mainClock.advanceTimeBy(settleBy - now)
        shoot("$name-${at.size + 2}-settled")
    }

    private val row = listOf(JtIcons.Heart, JtIcons.Pause, JtIcons.Watch, JtIcons.SkipForward, JtIcons.Add, JtIcons.Ask, JtIcons.Mic)

    /** [row] at 72 and 18 dp with [moving], then the same drawn still, on or off,. */
    @Composable
    private fun Rows(
        settledOn: Boolean,
        tint: Color = JellytipPalette.Vanilla,
        moving: @Composable (icon: JtIconData, size: Dp) -> Unit,
    ) {
        listOf(72.dp, 18.dp).forEach { size ->
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) { row.forEach { moving(it, size) } }
            Row(
                horizontalArrangement = Arrangement.spacedBy(24.dp),
            ) { row.forEach { JtIcon(it, tint = tint, size = size, on = settledOn) } }
        }
    }

    /** Focus reaches a row: off icons above, on icons below, on the cream that arrives with it. */
    private fun surge(
        name: String,
        reduced: Boolean,
        at: List<Long>,
    ) = film(name, at, settleBy = 400) { focused ->
        val tint = if (focused) JellytipPalette.Night else JellytipPalette.Vanilla
        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
            listOf(false, true).forEach { on ->
                Column(
                    Modifier.jtFocusFill(focused, reduced = reduced).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Rows(settledOn = on, tint = tint) { icon, size ->
                        JtDipIcon(icon, on = on, tint = tint, size = size, focused = focused, reduced = reduced)
                    }
                }
            }
        }
    }

    @Test
    fun surge() = surge("surge", reduced = false, at = listOf(32, 80, 144))

    @Test
    fun surgeReduced() = surge("surge-reduced", reduced = true, at = listOf(32))

    private fun tick(
        name: String,
        reduced: Boolean,
        at: List<Long>,
    ) = film(name, at, settleBy = 700) { pressed ->
        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Rows(settledOn = false) { icon, size ->
                JtDipIcon(icon, on = false, tint = JellytipPalette.Vanilla, size = size, ticks = if (pressed) 1 else 0, reduced = reduced)
            }
        }
    }

    @Test
    fun tick() = tick("tick", reduced = false, at = listOf(48, 200, 300))

    @Test
    fun tickReduced() = tick("tick-reduced", reduced = true, at = listOf(150))

    private fun turnOn(
        name: String,
        how: JtTurnOn,
        at: List<Long>,
        settleBy: Long,
        reduced: Boolean = false,
    ) = film(name, at, settleBy) { on ->
        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Rows(settledOn = true) { icon, size ->
                JtDipIcon(icon, on = on, tint = JellytipPalette.Vanilla, size = size, turnOn = how, reduced = reduced)
            }
        }
    }

    @Test
    fun listening() = turnOn("listen", JtTurnOn.Listen, at = listOf(100, 250, 500, 750), settleBy = 1200)

    @Test
    fun turnOnReduced() = turnOn("turn-on-reduced", JtTurnOn.Listen, at = listOf(64), settleBy = 400, reduced = true)

    /** The badge on a poster: it goes down and back while the coat rises. The left one is still, to measure against. */
    @Test
    fun getIt() {
        var badge: JtBadgeDip? = null
        var pressed = false
        film("get-it", at = listOf(64, 136, 272), settleBy = 600) { requested ->
            val dip = rememberJtBadgeDip(reduced = false)
            badge = dip
            if (requested && !pressed) {
                SideEffect {
                    pressed = true
                    dip.play()
                }
            }
            Row(Modifier.padding(48.dp), horizontalArrangement = Arrangement.spacedBy(48.dp)) {
                listOf(false, true).forEach { moves ->
                    Box(Modifier.size(200.dp, 120.dp).background(Color(0xFF222229), RoundedCornerShape(14.dp)), Alignment.TopEnd) {
                        val place = if (moves) Modifier.padding(12.dp).jtBadgeDip(dip) else Modifier.padding(12.dp)
                        Box(place.size(48.dp).background(JellytipPalette.Night, RoundedCornerShape(24.dp)), Alignment.Center) {
                            if (moves) {
                                JtDipIcon(
                                    JtIcons.Get,
                                    on = requested,
                                    tint = JellytipPalette.Vanilla,
                                    turnOn = JtTurnOn.Get,
                                    reduced = false,
                                )
                            } else {
                                JtIcon(JtIcons.Get, on = requested, tint = JellytipPalette.Vanilla)
                            }
                        }
                    }
                }
            }
        }
        assertEquals(0f, requireNotNull(badge).offset, 0.001f)
    }

    /** Left: arriving. Right: the drawing at rest. */
    @Test
    fun spotArrives() =
        film("spot", at = listOf(220, 400, 560, 700), settleBy = 1100) { shown ->
            Row(Modifier.padding(48.dp), horizontalArrangement = Arrangement.spacedBy(48.dp)) {
                Box(Modifier.size(300.dp, 180.dp)) {
                    if (shown) JtSpot(tint = JellytipPalette.Vanilla, size = 180.dp, reduced = false)
                }
                JtIcon(JtIcons.Spot, tint = JellytipPalette.Vanilla, size = 180.dp)
            }
        }

    // --- the Play moment ---

    private var page by mutableStateOf("details")
    private var hosted by mutableStateOf(true)
    private var swaps = 0
    private var icon = Rect.Zero
    private lateinit var moment: JtPlayMoment

    /** A details page with a focused Play button that becomes a player, on a whole 960 x 540 screen. */
    private fun host(plainCut: Boolean = false) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            Tv {
                val details = page == "details"
                Box(Modifier.fillMaxSize().background(if (details) Color(0xFF18181D) else Color(0xFF17303A)))
                Text(
                    if (details) "THE LONG HARBOUR" else "PLAYER",
                    Modifier.offset(48.dp, if (details) 330.dp else 40.dp),
                    color = JellytipPalette.Vanilla,
                    fontSize = 40.sp,
                    fontFamily = JellytipFontFamily,
                )
                if (hosted) {
                    val play = rememberJtPlayMoment(plainCut = plainCut, reduced = false)
                    moment = play
                    if (details) {
                        Row(
                            Modifier
                                .offset(48.dp, 410.dp)
                                .background(JellytipFocus.Cream, RoundedCornerShape(24.dp))
                                .padding(horizontal = 20.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            JtIcon(
                                JtIcons.Play,
                                Modifier.onGloballyPositioned { icon = it.boundsInRoot() }.alpha(if (play.running) 0f else 1f),
                                tint = JellytipPalette.Night,
                            )
                            Text("Play", color = JellytipPalette.Night, fontSize = 18.sp, fontFamily = JellytipFontFamily)
                        }
                    }
                    JtPlayLayer(play)
                }
            }
        }
        compose.mainClock.advanceTimeBy(200)
    }

    private fun press() =
        compose.runOnIdle {
            val taken =
                moment.play(icon) {
                    swaps++
                    page = "player"
                }
            // With the test clock stopped nothing tells Compose about the write until the next capture, a frame too late
            Snapshot.sendApplyNotifications()
            taken
        }

    @Test
    fun playMoment() {
        host()
        shoot("play-0-before")
        press()
        var now = 0L
        listOf(150L, 280L, 360L, 570L, 830L, 960L).forEachIndexed { i, ms ->
            compose.mainClock.advanceTimeBy(ms - now)
            now = ms
            shoot("play-${i + 1}-at-$ms")
            if (ms < 500) assertEquals("no swap before the sheet covers", 0, swaps)
        }
        compose.mainClock.advanceTimeBy(500)
        shoot("play-7-settled")
        assertEquals(1, swaps)
        assertFalse(compose.runOnIdle { moment.running })
    }

    @Test
    fun playMomentPlainCut() {
        host(plainCut = true)
        assertTrue(press())
        assertEquals("in the press itself", 1, swaps)
        repeat(3) { compose.mainClock.advanceTimeByFrame() }
        shoot("play-cut-settled")
        assertFalse(compose.runOnIdle { moment.running })
    }

    @Test
    fun playMomentSwapsOnceWhenItsHostGoesAway() {
        host()
        press()
        compose.mainClock.advanceTimeBy(250)
        assertEquals(0, swaps)
        compose.runOnIdle { hosted = false }
        repeat(5) { compose.mainClock.advanceTimeByFrame() }
        assertEquals(1, swaps)
        assertFalse(moment.running)
        compose.mainClock.advanceTimeBy(1500)
        assertEquals(1, swaps)
        shoot("play-host-gone")
    }
}
