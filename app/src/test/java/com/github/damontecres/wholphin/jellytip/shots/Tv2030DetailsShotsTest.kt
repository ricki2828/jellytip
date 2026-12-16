package com.github.damontecres.wholphin.jellytip.shots

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.requestFocus
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.darkColorScheme
import com.github.damontecres.wholphin.jellytip.JellytipAdmin
import com.github.damontecres.wholphin.jellytip.JellytipCinemaSheet
import com.github.damontecres.wholphin.jellytip.JellytipCinemaSheetModel
import com.github.damontecres.wholphin.jellytip.JellytipCinemaSheetModel.Id
import com.github.damontecres.wholphin.jellytip.JellytipDetailsBlockContent
import com.github.damontecres.wholphin.jellytip.JellytipHeroActions
import com.github.damontecres.wholphin.jellytip.JellytipSheetRow
import com.github.damontecres.wholphin.jellytip.details.buildDetailsHero
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.junit.After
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
 * System 2030 details (slice 3): the hero action row (Play pill + My list / Trailer / More round icons) and the unified
 * CinemaSheet, for an admin and for a viewer. Synthetic title (no art): the dark page stands in for the backdrop.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-xhdpi")
class Tv2030DetailsShotsTest {
    @get:Rule
    val compose = createComposeRule()

    private var adminBefore = false

    @Before
    fun record() {
        System.setProperty("roborazzi.test.record", "true")
        adminBefore = JellytipAdmin.isAdmin
    }

    @After
    fun restore() = JellytipAdmin.set(adminBefore)

    private fun out(name: String) = "build/outputs/roborazzi/$name.png"

    private fun advance(ms: Long) {
        compose.mainClock.advanceTimeBy(ms)
        compose.waitForIdle()
    }

    @Composable
    private fun Tv(content: @Composable () -> Unit) {
        CompositionLocalProvider(LocalInspectionMode provides true) {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Box(Modifier.fillMaxSize().background(Color(0xFF08080A))) { content() }
            }
        }
    }

    private val hero =
        buildDetailsHero(
            title = "Night Harbour",
            productionYear = 1981,
            officialRating = "R",
            runTimeTicks = 122 * 600_000_000L,
            genres = listOf("Crime", "Thriller"),
            fileBadges = listOf("1080p", "HEVC", "EAC3 5.1"),
            directors = listOf("A. Director"),
            overview = "A safecracker wants out after one last job; the people he works for have other plans.",
        )

    @Composable
    private fun Page() {
        JellytipDetailsBlockContent(
            hero = hero,
            actions =
                JellytipHeroActions(
                    playLabel = "Play",
                    onPlay = {},
                    myListOn = false,
                    onMyList = {},
                    onTrailer = {},
                    onMore = {},
                ),
            trailers = emptyList(),
            onTrailer = {},
            onOverview = {},
            buttonRowModifier = Modifier,
            modifier = Modifier.fillMaxSize(),
        )
    }

    /**
     * The lines a library film's ⋯ sheet has (as buildContextMenuItems makes them with fromHero = true: no Resume / My list,
     * which the hero has), in builder order: a typical admin film (not started, taste service on, subtitles, can delete).
     */
    private fun filmRows(): List<JellytipSheetRow> =
        listOf(
            JellytipSheetRow(Id.WATCHED, "Mark as watched") {},
            JellytipSheetRow(Id.LIKE, "I like this") {},
            JellytipSheetRow(Id.NOT_FOR_ME, "Not for me") {},
            JellytipSheetRow(Id.NOT_INTERESTED, "Not interested (hide from rows)") {},
            JellytipSheetRow(Id.SUBTITLE_TRACK, "Choose Subtitles", hint = "12 tracks") {},
            JellytipSheetRow(Id.ADD_TO_PLAYLIST, "Add to playlist") {},
            JellytipSheetRow(Id.PLAY_WITH, "Play with") {},
            JellytipSheetRow(Id.PAGE, "Recommend to…") {},
            JellytipSheetRow(Id.FIND_SUBTITLES, "Subtitles…") {},
            JellytipSheetRow(Id.CHANGE_STILL, "Change still") {},
            JellytipSheetRow(Id.MEDIA_INFO, "Media information") {},
            JellytipSheetRow(Id.SEND_MEDIA_INFO, "Send media info log") {},
            JellytipSheetRow(Id.DELETE, "Delete", hint = JellytipCinemaSheetModel.fileSize(14_200_000_000L), destructive = true, dismissOnClick = false) {},
        )

    /** A non-admin with delete rights: the same film without the admin-only lines (Change still). */
    private fun viewerRows(): List<JellytipSheetRow> = filmRows().filterNot { it.id == Id.CHANGE_STILL }

    @Test
    fun detailsActions() {
        val name = "tv2030-details-actions"
        compose.setContent { Tv { Page() } }
        compose.waitForIdle()
        advance(700)
        runCatching { compose.onNodeWithTag("hero-play").requestFocus() }.onFailure { println("shot $name: focus not set (${it.message})") }
        advance(700)
        // Play + exactly three round icons (My list, Trailer, More)
        assertEquals(1, compose.onAllNodesWithTagCount("hero-play"))
        assertEquals(1, compose.onAllNodesWithTagCount("hero-mylist"))
        assertEquals(1, compose.onAllNodesWithTagCount("hero-trailer"))
        assertEquals(1, compose.onAllNodesWithTagCount("hero-more"))
        compose.onRoot().captureRoboImage(out(name))
    }

    private fun sheetShot(
        name: String,
        admin: Boolean,
        focusDelete: Boolean,
    ) {
        JellytipAdmin.set(admin)
        assertEquals("$name: the fixture's admin flag", admin, JellytipAdmin.isAdmin)
        val rows = if (admin) filmRows() else viewerRows()
        compose.setContent {
            Tv {
                Page()
                JellytipCinemaSheet(title = "Night Harbour (1981)", rows = rows, onDismissRequest = {})
            }
        }
        compose.waitForIdle()
        advance(700)
        val titles = listOf("VIEWER ACTIONS", "LIBRARY ADMIN")
        val shown = titles.filter { compose.onAllNodes(hasText(it)).fetchSemanticsNodes().isNotEmpty() }
        println("shot $name: sections=$shown")
        assertEquals(if (admin) titles else listOf("VIEWER ACTIONS"), shown)
        // No line is lost: every row is drawn once
        rows.forEach { r -> assertEquals("$name: '${r.label}'", 1, compose.onAllNodes(hasText(r.label)).fetchSemanticsNodes().size) }
        assertLabelsWhole(name, rows)
        // Density: both sections and the red Delete fit on one 540 dp screen without scrolling
        val screen = compose.onAllNodes(hasTestTag("cinemasheet-body")).fetchSemanticsNodes().first().boundsInRoot
        val delete = compose.onAllNodes(hasTestTag("cinemasheet-row-delete")).fetchSemanticsNodes().first().boundsInRoot
        println("shot $name: delete row $delete, screen $screen")
        assertTrue("$name: Delete is on screen without scrolling ($delete in $screen)", delete.bottom <= screen.bottom && delete.top >= screen.top)
        if (focusDelete) {
            compose.onNodeWithTag("cinemasheet-row-delete").requestFocus()
            advance(400)
            compose.onNodeWithTag("cinemasheet-row-delete").assertIsFocused()
        }
        captureScreenRoboImage(out(name))
    }

    @Test
    fun sheetAdmin() = sheetShot("tv2030-cinemasheet-admin", admin = true, focusDelete = false)

    @Test
    fun sheetViewer() = sheetShot("tv2030-cinemasheet-viewer", admin = false, focusDelete = false)

    @Test
    fun sheetAdminDelete() = sheetShot("tv2030-cinemasheet-admin-delete", admin = true, focusDelete = true)

    /** A non-admin who may delete (canDelete): Delete stays, red and last, in the one Viewer section. */
    @Test
    fun sheetViewerDelete() = sheetShot("tv2030-cinemasheet-viewer-delete", admin = false, focusDelete = true)

    /**
     * Every line's label is a real word and is drawn whole: not blank, not "...", and its text is not ellipsized (a long
     * hint once squeezed "Go to series" down to "..." on the TV).
     */
    private fun assertLabelsWhole(
        name: String,
        rows: List<JellytipSheetRow>,
    ) {
        rows.forEach { r ->
            val label = r.label.trim()
            assertTrue("$name: a blank or '...' label ($r)", label.isNotEmpty() && label != "..." && label != "\u2026")
            val node = compose.onAllNodes(hasText(r.label), useUnmergedTree = true).fetchSemanticsNodes().first()
            val layouts = mutableListOf<TextLayoutResult>()
            node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
            val layout = layouts.firstOrNull()
            assertTrue("$name: '${r.label}' has a text layout", layout != null)
            assertFalse("$name: '${r.label}' is ellipsized", layout!!.isLineEllipsized(0) || layout.hasVisualOverflow)
        }
    }

    /** A long hint (the series name) beside "Go to series": the label stays whole, the hint gives way. */
    @Test
    fun sheetLongHintKeepsLabel() {
        val name = "tv2030-cinemasheet-long-hint"
        JellytipAdmin.set(true)
        val rows =
            listOf(
                JellytipSheetRow(Id.REMOVE_NEXT_UP, "Remove series from next up") {},
                JellytipSheetRow(Id.GO_TO_SERIES, "Go to series", hint = "Eli Manning Presents: The Undercovers") {},
                JellytipSheetRow(Id.PLAY_WITH, "Play with") {},
                JellytipSheetRow(Id.SEASON_SUBTITLES, "Get subtitles for whole season") {},
                JellytipSheetRow(Id.DELETE, "Delete", hint = JellytipCinemaSheetModel.fileSize(1_400_000_000L), destructive = true, dismissOnClick = false) {},
            )
        compose.setContent {
            Tv {
                Page()
                JellytipCinemaSheet(title = "Eli Manning Presents: The Undercovers", rows = rows, onDismissRequest = {})
            }
        }
        compose.waitForIdle()
        advance(700)
        assertLabelsWhole(name, rows)
        captureScreenRoboImage(out(name))
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithTagCount(tag: String): Int =
        onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().size
}
