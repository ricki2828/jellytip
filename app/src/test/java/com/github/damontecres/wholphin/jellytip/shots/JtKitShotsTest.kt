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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import com.github.damontecres.wholphin.jellytip.home.JellytipPalette
import com.github.damontecres.wholphin.jellytip.kit.JT_GALLERY_PAGE
import com.github.damontecres.wholphin.jellytip.kit.JtDuration
import com.github.damontecres.wholphin.jellytip.kit.JtEase
import com.github.damontecres.wholphin.jellytip.kit.JtIcon
import com.github.damontecres.wholphin.jellytip.kit.JtIconData
import com.github.damontecres.wholphin.jellytip.kit.JtIcons
import com.github.damontecres.wholphin.jellytip.kit.JtKitGallery
import com.github.damontecres.wholphin.jellytip.kit.JtPartOverride
import com.github.damontecres.wholphin.jellytip.kit.jtTweenSpec
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/*
 * Shots of the jtkit gallery (Roborazzi inside the CI Robolectric step): every icon, a page at a time, the tokens, and
 * what each part override does. Drawing an icon parses its path data, so a drawing Compose cannot read fails here.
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
        val pages = JtIcons.All.chunked(JT_GALLERY_PAGE)
        var page by mutableStateOf(0)
        compose.setContent { Tv { JtKitGallery(icons = pages[page], showTokens = false) } }
        pages.indices.forEach { i ->
            page = i
            compose.waitForIdle()
            compose.onRoot().captureRoboImage(out("jtkit-icons-${i + 1}"))
        }
    }

    @Test
    fun tokens() {
        compose.setContent { Tv { JtKitGallery(icons = emptyList()) } }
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

    @Test
    fun reducedMotionLeavesOnlyAShortFade() {
        val normal = jtTweenSpec<Float>(JtDuration.FOCUS, JtEase.Cinema, reduced = false)
        assertEquals(JtDuration.FOCUS, (normal as TweenSpec<Float>).durationMillis)
        assertTrue(jtTweenSpec<Float>(JtDuration.FOCUS, JtEase.Cinema, reduced = true) is SnapSpec<Float>)
        val fade = jtTweenSpec<Float>(JtDuration.MOMENT, JtEase.Cinema, reduced = true, opacity = true)
        assertEquals(120, (fade as TweenSpec<Float>).durationMillis)
    }
}
