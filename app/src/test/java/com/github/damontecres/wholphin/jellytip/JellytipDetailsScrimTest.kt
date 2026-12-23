package com.github.damontecres.wholphin.jellytip

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.github.damontecres.wholphin.preferences.BackdropStyle
import com.github.damontecres.wholphin.services.BackdropResult
import com.github.damontecres.wholphin.ui.nav.Backdrop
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
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs

/** The details scrims as one bitmap look as the two live gradients did, and the hidden app-wide backdrop stops drawing. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-xhdpi")
class JellytipDetailsScrimTest {
    @get:Rule
    val compose = createComposeRule()

    @Before
    fun record() {
        System.setProperty("roborazzi.test.record", "true")
        while (JellytipBackdropCover.hidden) JellytipBackdropCover.remove()
    }

    private fun shot(name: String): java.awt.image.BufferedImage {
        compose.waitForIdle()
        val path = "build/outputs/roborazzi/$name.png"
        compose.onRoot().captureRoboImage(path)
        return ImageIO.read(File(path))
    }

    private fun worst(
        a: java.awt.image.BufferedImage,
        b: java.awt.image.BufferedImage,
    ): Int {
        assertEquals(a.width, b.width)
        assertEquals(a.height, b.height)
        var worst = 0
        for (y in 0 until a.height) {
            for (x in 0 until a.width) {
                val p = a.getRGB(x, y)
                val q = b.getRGB(x, y)
                for (sh in intArrayOf(0, 8, 16)) worst = maxOf(worst, abs(((p shr sh) and 255) - ((q shr sh) and 255)))
            }
        }
        return worst
    }

    @Test
    fun bakedScrimsMatchTheLiveGradients() {
        var live by mutableStateOf(true)
        var s by mutableFloatStateOf(0f)
        compose.setContent {
            // Mid grey-orange: shows a wrong alpha in every channel
            Box(Modifier.fillMaxSize().background(Color(0xFFE0A070))) {
                if (live) LiveScrims(s) else Box(Modifier.fillMaxSize().jellytipDetailsScrims { s })
            }
        }
        for (strength in listOf(0f, 0.4f, 1f)) {
            s = strength
            live = true
            val before = shot("details-scrim-live-$strength")
            live = false
            val after = shot("details-scrim-baked-$strength")
            assertTrue("the live picture has a scrim", (before.getRGB(4, before.height - 4) and 255) < 40)
            val d = worst(before, after)
            assertTrue("strength $strength: differs by $d of 255", d <= 4)
        }
    }

    @Test
    fun aCoveredBackdropDrawsNothingAndComesBack() {
        val colours =
            BackdropResult.NONE.copy(
                itemId = "x",
                primaryColor = Color(0xFF2040C0),
                secondaryColor = Color(0xFF20C040),
                tertiaryColor = Color(0xFFC04020),
            )
        compose.setContent {
            Box(Modifier.fillMaxSize().background(Color.Magenta)) {
                Backdrop(backdrop = colours, drawerIsOpen = false, backdropStyle = BackdropStyle.BACKDROP_DYNAMIC_COLOR)
            }
        }
        val magenta = 0xFFFF00FF.toInt()
        val first = shot("backdrop-open")
        assertFalse("the backdrop paints", first.getRGB(20, 20) == magenta)
        compose.runOnIdle { JellytipBackdropCover.add() }
        assertEquals("covered: nothing painted", magenta, shot("backdrop-covered").getRGB(20, 20))
        compose.runOnIdle { JellytipBackdropCover.remove() }
        assertEquals("uncovered: the same picture again", 0, worst(first, shot("backdrop-again")))
    }

    @Test
    fun onlyAFullWindowStillCountsAsCover() {
        // The page sits inside the closed menu's inset, as in the app; without the inset's exact size it would not cover
        var start by mutableStateOf(72.dp)
        var show by mutableStateOf(true)
        compose.setContent {
            if (show) {
                Box(Modifier.fillMaxSize().padding(start = start, end = 16.dp)) {
                    JellytipDetailsStill(url = null, focal = null, dimmed = false)
                }
            }
        }
        compose.waitForIdle()
        assertTrue("covers the window", JellytipBackdropCover.hidden)
        start = 100.dp
        compose.waitForIdle()
        assertFalse("a strip is left open", JellytipBackdropCover.hidden)
        start = 72.dp
        compose.waitForIdle()
        assertTrue(JellytipBackdropCover.hidden)
        show = false
        compose.waitForIdle()
        assertFalse("the page is gone", JellytipBackdropCover.hidden)
    }

    @Test
    fun goingDownAndUpDoesNotDrawTheScrimsAgain() {
        var dimmed by mutableStateOf(false)
        compose.setContent {
            Box(Modifier.fillMaxSize().padding(start = 72.dp, end = 16.dp)) {
                JellytipDetailsStill(url = null, focal = null, dimmed = dimmed)
            }
        }
        // Drawn for real, or nothing is baked at all
        shot("details-scrim-rest")
        val once = detailsScrimBakes
        assertTrue("the scrims were drawn", once > 0)
        for (down in listOf(true, false, true)) {
            dimmed = down
            shot("details-scrim-dim-$down")
        }
        assertEquals(once, detailsScrimBakes)
    }

    @Test
    fun aPageThatIsNotResumedIsNoCover() {
        // As while a page moves in or out, or a player lies over it
        val owner =
            object : LifecycleOwner {
                override val lifecycle = LifecycleRegistry.createUnsafe(this)
            }
        owner.lifecycle.currentState = Lifecycle.State.STARTED
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                Box(Modifier.fillMaxSize().padding(start = 72.dp, end = 16.dp)) {
                    JellytipDetailsStill(url = null, focal = null, dimmed = false)
                }
            }
        }
        compose.waitForIdle()
        assertFalse("still moving in", JellytipBackdropCover.hidden)
        for (round in 1..2) {
            compose.runOnUiThread { owner.lifecycle.currentState = Lifecycle.State.RESUMED }
            compose.waitForIdle()
            assertTrue("settled", JellytipBackdropCover.hidden)
            compose.runOnUiThread { owner.lifecycle.currentState = Lifecycle.State.STARTED }
            compose.waitForIdle()
            assertFalse("moving out", JellytipBackdropCover.hidden)
        }
    }

    /** The two gradients as the page drew them on every frame until 23-Dec-2026. */
    @androidx.compose.runtime.Composable
    private fun BoxScope.LiveScrims(s: Float) {
        val night = Color(0xFF08070C)
        Box(
            Modifier.fillMaxSize().drawBehind {
                val rx = size.width * JellytipScrim.lerp(1.2f, 1.6f, s)
                val k = size.height * JellytipScrim.lerp(0.95f, 1.2f, s) / rx
                val brush =
                    Brush.radialGradient(
                        0f to night.copy(alpha = JellytipScrim.lerp(0.88f, 0.95f, s)),
                        0.32f to night.copy(alpha = JellytipScrim.lerp(0.55f, 0.85f, s)),
                        0.62f to Color.Transparent,
                        center = Offset(0f, size.height),
                        radius = rx,
                    )
                withTransform({ scale(1f, k, pivot = Offset(0f, size.height)) }) {
                    drawRect(brush, topLeft = Offset(0f, size.height - size.height / k), size = Size(size.width, size.height / k))
                }
            },
        )
        Box(
            Modifier.fillMaxWidth().fillMaxHeight(JellytipScrim.BAND_HEIGHT_FRACTION).align(Alignment.BottomStart).drawBehind {
                drawRect(
                    Brush.verticalGradient(
                        0f to night.copy(alpha = JellytipScrim.bandAlpha(0f, s)),
                        0.5f to night.copy(alpha = JellytipScrim.bandAlpha(0.5f, s)),
                        1f to night.copy(alpha = JellytipScrim.bandAlpha(1f, s)),
                    ),
                )
            },
        )
    }
}
