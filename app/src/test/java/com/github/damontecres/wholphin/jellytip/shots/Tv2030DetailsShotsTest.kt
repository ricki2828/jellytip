package com.github.damontecres.wholphin.jellytip.shots

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.test.ExperimentalTestApi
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

    /** The lines a library film's sheet has (as buildContextMenuItems makes them), in builder order. */
    private fun filmRows(): List<JellytipSheetRow> =
        listOf(
            JellytipSheetRow(Id.PLAY, "Resume", hint = JellytipCinemaSheetModel.clock(42 * 60_000L)) {},
            JellytipSheetRow(Id.PLAY_FROM_START, "Play from start", hint = JellytipCinemaSheetModel.clock(0L)) {},
            JellytipSheetRow(Id.WATCHED, "Mark as watched") {},
            JellytipSheetRow(Id.NOT_INTERESTED, "Not interested (hide from rows)") {},
            JellytipSheetRow(Id.SUBTITLE_TRACK, "Choose Subtitles", hint = "12 tracks") {},
            JellytipSheetRow(Id.ADD_TO_PLAYLIST, "Add to playlist") {},
            JellytipSheetRow(Id.PLAY_WITH, "Play with") {},
            JellytipSheetRow(Id.PAGE, "Recommend to…") {},
            JellytipSheetRow(Id.DELETE, "Delete", hint = JellytipCinemaSheetModel.fileSize(14_200_000_000L), destructive = true, dismissOnClick = false) {},
            JellytipSheetRow(Id.FIND_SUBTITLES, "Subtitles…") {},
            JellytipSheetRow(Id.CHANGE_STILL, "Change still") {},
            JellytipSheetRow(Id.MEDIA_INFO, "Media information") {},
        )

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
    ) {
        JellytipAdmin.set(admin)
        compose.setContent {
            Tv {
                Page()
                JellytipCinemaSheet(title = "Night Harbour (1981)", rows = filmRows(), onDismissRequest = {})
            }
        }
        compose.waitForIdle()
        advance(700)
        val titles = listOf("VIEWER ACTIONS", "LIBRARY ADMIN")
        val shown = titles.filter { compose.onAllNodes(androidx.compose.ui.test.hasText(it)).fetchSemanticsNodes().isNotEmpty() }
        println("shot $name: sections=$shown")
        assertEquals(if (admin) titles else listOf("VIEWER ACTIONS"), shown)
        // No line is lost for a viewer: every row is drawn once
        filmRows().forEach { r -> assertEquals("$name: '${r.label}'", 1, compose.onAllNodes(androidx.compose.ui.test.hasText(r.label)).fetchSemanticsNodes().size) }
        captureScreenRoboImage(out(name))
    }

    @Test
    fun sheetAdmin() = sheetShot("tv2030-cinemasheet-admin", admin = true)

    @Test
    fun sheetViewer() = sheetShot("tv2030-cinemasheet-viewer", admin = false)

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithTagCount(tag: String): Int =
        onAllNodes(androidx.compose.ui.test.hasTestTag(tag)).fetchSemanticsNodes().size
}
