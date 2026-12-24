package com.github.damontecres.wholphin.jellytip.shots

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.github.damontecres.wholphin.jellytip.home.JellytipPalette
import com.github.damontecres.wholphin.jellytip.nav.MenuStage
import com.github.damontecres.wholphin.jellytip.nav.onWhat
import com.github.damontecres.wholphin.jellytip.tonighttl.JellytipDayPart
import com.github.damontecres.wholphin.ui.nav.Destination
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The TV menu with the kit's icons and focus fill, frame by frame while the remote's keys move it. Its walk is in MenuTest. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-xhdpi")
class JtMenuShotsTest {
    @get:Rule
    val compose = createComposeRule()

    private val stage = MenuStage(MenuStage.full.copy(nowPlayingEnabled = false))

    @Before
    fun record() {
        System.setProperty("roborazzi.test.record", "true")
        JellytipDayPart.clock = { java.time.LocalDate.of(2026, 12, 23).atTime(20, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli() }
    }

    @After
    fun realClock() {
        JellytipDayPart.clock = { System.currentTimeMillis() }
    }

    private fun setMenu(open: Boolean = true) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            stage.Content(startOpen = open) {
                Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFF35506B), Color(0xFF1B2433), JellytipPalette.Night)))) {
                    Column(Modifier.padding(start = 24.dp, top = 330.dp).testTag("page").focusable().size(400.dp, 120.dp)) {
                        Text("THE LONG HARBOUR", color = JellytipPalette.Vanilla, fontSize = 34.sp)
                        Text("2 h 4 min", color = JellytipPalette.Vanilla, fontSize = 16.sp)
                    }
                }
            }
        }
        advance(1200)
        if (open) compose.onNode(hasText("Tonight")).requestFocus() else compose.onNodeWithTag("page").requestFocus()
        advance(1200)
    }

    private fun advance(ms: Long) {
        compose.mainClock.advanceTimeBy(ms)
        compose.waitForIdle()
    }

    /** One key of the remote. With the test clock stopped nothing else tells Compose about the write in time for the next frame. */
    private fun press(key: Key) {
        compose.onNode(isFocused()).performKeyInput { pressKey(key) }
        compose.runOnIdle { Snapshot.sendApplyNotifications() }
        advance(400)
    }

    /** As [press], with [watch] run from the moment the key goes down: pressKey alone takes 50 ms, and the first frames with it. */
    private fun press(
        key: Key,
        watch: () -> Unit,
    ) {
        compose.onNode(isFocused()).performKeyInput { keyDown(key) }
        compose.runOnIdle { Snapshot.sendApplyNotifications() }
        watch()
        compose.onNode(isFocused()).performKeyInput { keyUp(key) }
    }

    private fun shoot(name: String) = compose.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")

    /** Before the key, the first frame focus is on the next row, on the way, settled; then OK, and the row is the page he is on. */
    @Test
    fun focusMovesThenOk() {
        stage.stay = false
        setMenu()
        shoot("jtmenu-0-tonight")
        press(Key.DirectionDown) {
            repeat(2) {
                compose.mainClock.advanceTimeByFrame()
                shoot("jtmenu-1-down-frame-${it + 1}")
            }
            compose.mainClock.advanceTimeBy(64)
            shoot("jtmenu-2-down-later")
        }
        advance(400)
        assertEquals("Movies", compose.onWhat())
        shoot("jtmenu-3-movies-settled")
        repeat(2) { press(Key.DirectionDown) }
        assertEquals("Live", compose.onWhat())
        press(Key.DirectionCenter)
        advance(600)
        shoot("jtmenu-5-live-settled")
        repeat(20) { press(Key.DirectionDown) }
        assertEquals("Settings", compose.onWhat())
        shoot("jtmenu-7-settings")
    }

    /** Right goes back to the page: the cream goes at once, with no other block in its place. */
    @Test
    fun rightLeavesTheMenu() {
        setMenu()
        press(Key.DirectionDown)
        press(Key.DirectionRight) {
            repeat(5) {
                compose.mainClock.advanceTimeByFrame()
                shoot("jtmenu-9-right-frame-${it + 1}")
            }
        }
        advance(600)
        compose.onNodeWithTag("page").assertIsFocused()
        shoot("jtmenu-9-right-settled")
    }

    @Test
    fun closedShowsThePageHeIsOn() {
        stage.stack = listOf(Destination.Home(), Destination.JellytipLiveTv)
        setMenu(open = false)
        shoot("jtmenu-8-closed")
    }
}
