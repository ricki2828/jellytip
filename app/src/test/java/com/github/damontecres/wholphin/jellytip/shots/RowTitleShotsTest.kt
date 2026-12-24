package com.github.damontecres.wholphin.jellytip.shots

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.Text
import com.github.damontecres.wholphin.jellytip.home.JellytipPalette
import com.github.damontecres.wholphin.jellytip.iptv.SectionHead
import com.github.damontecres.wholphin.ui.cards.ItemRowTitle
import com.github.damontecres.wholphin.ui.cards.itemRowTitleGap
import com.github.damontecres.wholphin.ui.theme.WholphinTheme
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
 * Row titles in normal letters: the real title composables in the TV's own theme over plain stand-in tiles. Every word is
 * invented. The picture is written before the asserts.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-xhdpi")
class RowTitleShotsTest {
    @get:Rule
    val compose = createComposeRule()

    @Before
    fun record() {
        System.setProperty("roborazzi.test.record", "true")
    }

    private fun page(content: @Composable () -> Unit) {
        compose.setContent {
            WholphinTheme {
                CompositionLocalProvider(LocalContentColor provides JellytipPalette.Vanilla) {
                    Box(Modifier.fillMaxSize().background(JellytipPalette.Night).padding(start = 88.dp, end = 16.dp, top = 28.dp)) { content() }
                }
            }
        }
        compose.waitForIdle()
    }

    @Composable
    private fun StandInRow(
        title: String,
        subtitle: String? = null,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(itemRowTitleGap(subtitle))) {
            ItemRowTitle(title, subtitle = subtitle)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(start = 8.dp)) {
                repeat(4) { i ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Box(Modifier.width(188.dp).height(70.dp).background(Color(0xFF26303A), RoundedCornerShape(8.dp)))
                        Text("Tile ${i + 1}", fontSize = 12.sp)
                    }
                }
            }
        }
    }

    private fun count(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().size

    @Test
    fun severalRowTitles() {
        val titles = listOf("Continue watching", "Because you like harbours", "People", "Films from NZ (12)")
        page {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                StandInRow(titles[0])
                StandInRow(titles[1], subtitle = "You watched Night Harbour")
                StandInRow(titles[2])
                StandInRow(titles[3])
            }
        }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/rowtitles-several.png")
        titles.forEach { t ->
            assertEquals("'$t' is drawn as written", 1, count(t))
            assertEquals("'$t' is not drawn in capitals", 0, count(t.uppercase()))
            // Home keeps a fixed space above the focused card for this line: it must not outgrow its 20 dp
            val h = compose.onNode(hasText(t)).fetchSemanticsNode().boundsInRoot.height / 2f
            println("rowtitles: '$t' height $h dp")
            assertTrue("'$t' takes $h dp", h <= 20.5f)
        }
    }

    /** Match info's headings are normal letters; the player's panels and scorecards keep the broadcast capitals. */
    @Test
    fun sectionHeads() {
        page {
            Column(verticalArrangement = Arrangement.spacedBy(24.dp), modifier = Modifier.fillMaxWidth(0.5f)) {
                SectionHead("Where to watch", caps = false)
                SectionHead("Fall of wickets")
            }
        }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/rowtitles-section-heads.png")
        assertEquals(1, count("Where to watch"))
        assertEquals(1, count("FALL OF WICKETS"))
    }
}
