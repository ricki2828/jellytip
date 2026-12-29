package com.github.damontecres.wholphin.jellytip.shots

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import androidx.tv.material3.LocalContentColor
import com.github.damontecres.wholphin.data.model.Person
import com.github.damontecres.wholphin.jellytip.JellytipSurfaceFocus
import com.github.damontecres.wholphin.jellytip.home.JellytipPalette
import com.github.damontecres.wholphin.jellytip.iptv.IptvVodItem
import com.github.damontecres.wholphin.jellytip.iptv.LibraryWaysRow
import com.github.damontecres.wholphin.jellytip.nav.JellytipBreadcrumb
import com.github.damontecres.wholphin.jellytip.nav.JellytipCrumb
import com.github.damontecres.wholphin.jellytip.nav.JellytipSeasonChips
import com.github.damontecres.wholphin.ui.cards.PersonRow
import com.github.damontecres.wholphin.ui.theme.WholphinTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.jellyfin.sdk.model.api.PersonKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.UUID
import kotlin.math.abs

/*
 * A library film page's lower rows on one left line, and the season chips / breadcrumb with the app's shared focus fill.
 * The real composables in the TV's own theme; every title and name is invented. Pictures are written before the asserts.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-xhdpi")
class DetailsLineShotsTest {
    @get:Rule
    val compose = createComposeRule()

    @Before
    fun record() {
        System.setProperty("roborazzi.test.record", "true")
    }

    /** A TV is never in touch mode; Robolectric starts in it. */
    private val keyboardMode =
        object : InputModeManager {
            override val inputMode = InputMode.Keyboard

            override fun requestInputMode(inputMode: InputMode) = inputMode == InputMode.Keyboard
        }

    /** Page content starts 72 dp in and ends 16 dp from the right, like beside the closed menu. */
    private fun page(content: @Composable () -> Unit) {
        compose.setContent {
            CompositionLocalProvider(LocalInputModeManager provides keyboardMode) {
                WholphinTheme {
                    CompositionLocalProvider(LocalContentColor provides JellytipPalette.Vanilla) {
                        Box(Modifier.fillMaxSize().background(JellytipPalette.Night).padding(start = 72.dp, end = 16.dp, top = 80.dp)) { content() }
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun picture(name: String): Bitmap {
        compose.waitForIdle()
        val file = File("build/outputs/roborazzi/$name.png")
        compose.onRoot().captureRoboImage(file)
        return requireNotNull(BitmapFactory.decodeFile(file.path)) { "no picture at $file" }
    }

    private fun bounds(matcher: SemanticsMatcher): Rect = compose.onNode(matcher).fetchSemanticsNode().boundsInRoot

    private fun near(
        pixel: Int,
        color: Color,
    ): Boolean {
        val c = color.toArgb()
        return listOf(16, 8, 0).all { abs(((pixel shr it) and 0xFF) - ((c shr it) and 0xFF)) <= 4 }
    }

    private fun Bitmap.has(
        area: Rect,
        color: Color,
    ): Boolean = (area.top.toInt() until area.bottom.toInt()).any { y -> (area.left.toInt() until area.right.toInt()).any { x -> near(getPixel(x, y), color) } }

    /** Shared pastel behind, dark text on it. The fill is read just inside the left edge, before the text starts. */
    private fun assertSharedFocus(
        shot: Bitmap,
        area: Rect,
    ) {
        val fill = shot.getPixel(area.left.toInt() + 4, area.center.y.toInt())
        assertTrue("focus fill is #${Integer.toHexString(fill)}, not the shared pastel", near(fill, JellytipSurfaceFocus.Pastel))
        assertTrue("no dark text on the pastel", shot.has(area.deflate(6f), JellytipSurfaceFocus.Ink))
    }

    // ---- Ways to watch ----

    private fun copy(
        id: String,
        provider: String,
        quality: List<String>,
    ) = IptvVodItem(
        id = id,
        kind = "movie",
        tmdbId = 1,
        title = "Night Harbour",
        year = 1981,
        quality = quality,
        poster = null,
        backdrop = null,
        overview = "",
        rating = null,
        providerName = provider,
        progress = null,
    )

    @Test
    fun waysToWatchStartsOnThePeopleLine() {
        page {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                LibraryWaysRow(
                    libraryLine = "Play",
                    copies = listOf(copy("a", "Provider A", listOf("4k", "hdr")), copy("b", "Provider A", listOf("4k"))),
                    onPlayLibrary = {},
                    onCopy = {},
                    modifier = Modifier.padding(bottom = 8.dp),
                )
                PersonRow(
                    people =
                        listOf("Ada Quayside", "Ben Longtide", "Cora Lowlight").map {
                            Person(UUID.nameUUIDFromBytes(it.toByteArray()), it, "Harbour master", PersonKind.ACTOR, null, false)
                        },
                    onClick = {},
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        picture("detailsline-film-rows")
        // Two copies from one provider that differ only in HDR are told apart
        listOf("4K  ·  HDR", "4K").forEach { assertEquals("copies saying '$it'", 1, compose.onAllNodes(hasText(it)).fetchSemanticsNodes().size) }
        val people = bounds(hasText("People", ignoreCase = true)).left
        val heading = bounds(hasText("Ways to watch", ignoreCase = true)).left
        val tile = bounds(hasText("In your library")).left
        println("detailsline: people=$people heading=$heading tile=$tile px")
        assertEquals("left edges in px (heading, first tile) against People", listOf(people, people), listOf(heading, tile))
    }

    // ---- season chips and breadcrumb ----

    private fun chipShot(
        name: String,
        focusIndex: Int,
    ) {
        page {
            JellytipSeasonChips(
                labels = listOf("Season 1", "Season 2", "Season 3", "Specials"),
                selectedIndex = 1,
                onSelect = {},
                selectedRequester = remember { FocusRequester() },
            )
        }
        val chips = (0..3).map { hasTestTag("jellytip-season-chip-$it") }
        val rest = chips.map(::bounds)
        // Entering the row lands on the selected season (focusRestorer); from there focus moves along it
        compose.onNode(chips[1]).requestFocus()
        compose.waitForIdle()
        if (focusIndex != 1) compose.onNode(chips[focusIndex]).requestFocus()
        val shot = picture(name)
        compose.onNode(chips[focusIndex]).assertIsFocused()
        assertEquals("focus moves nothing", rest, chips.map(::bounds))
        assertSharedFocus(shot, rest[focusIndex])
        // With focus the ivory fill says it; the red line marks the selected season while focus is elsewhere
        assertEquals("the red line is under the selected season", focusIndex != 1, shot.has(rest[1], JellytipPalette.Jelly))
    }

    @Test
    fun focusOnTheSelectedSeason() = chipShot("detailsline-chips-selected", 1)

    @Test
    fun focusOnAnotherSeason() = chipShot("detailsline-chips-other", 2)

    @Test
    fun focusOnABreadcrumb() {
        page {
            JellytipBreadcrumb(listOf(JellytipCrumb("Harbour Watch", {}), JellytipCrumb("Season 1", {}), JellytipCrumb("E3 · The Long Tide", {})))
        }
        val crumb = hasText("Season 1")
        val rest = bounds(crumb)
        compose.onNode(crumb).requestFocus()
        val shot = picture("detailsline-breadcrumb")
        compose.onNode(crumb).assertIsFocused()
        assertEquals("focus moves nothing", rest, bounds(crumb))
        assertSharedFocus(shot, rest)
    }
}
