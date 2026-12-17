package com.github.damontecres.wholphin.jellytip

import com.github.damontecres.wholphin.jellytip.JellytipCinemaSheetModel.Id
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The CinemaSheet's grouping (viewer / library admin) and hint words: pure, no Compose. */
class JellytipCinemaSheetModelTest {
    private fun row(id: String) = JellytipSheetRow(id = id, label = id, onClick = {})

    private val all =
        listOf(
            row(Id.PAGE),
            row(Id.PLAY),
            row(Id.PLAY_FROM_START),
            row(Id.WATCHED),
            row(Id.DELETE),
            row(Id.ADD_TO_PLAYLIST),
            row(Id.CHANGE_STILL),
            row(Id.FIND_SUBTITLES),
            row(Id.GO_TO_SERIES),
            row(Id.MEDIA_INFO),
            row(Id.SEASON_SUBTITLES),
            row(Id.SEND_MEDIA_INFO),
            row(Id.PLAY_WITH),
        )

    @Test
    fun adminIdsGoToLibraryAdmin() {
        listOf(Id.FIND_SUBTITLES, Id.SEASON_SUBTITLES, Id.CHANGE_STILL, Id.MEDIA_INFO, Id.SEND_MEDIA_INFO, Id.DELETE).forEach {
            assertEquals(it, JellytipSheetGroup.ADMIN, JellytipCinemaSheetModel.groupOf(it))
        }
        listOf(Id.PAGE, Id.PLAY, Id.PLAY_FROM_START, Id.MY_LIST, Id.WATCHED, Id.SHUFFLE, Id.AUDIO, Id.VERSION, Id.ADD_TO_PLAYLIST, Id.GO_TO_SERIES, Id.PLAY_WITH, Id.PLAY_DOUBLE, Id.PREV_EPISODE).forEach {
            assertEquals(it, JellytipSheetGroup.VIEWER, JellytipCinemaSheetModel.groupOf(it))
        }
        // an unknown id (a future page line) is a viewer line
        assertEquals(JellytipSheetGroup.VIEWER, JellytipCinemaSheetModel.groupOf("something-new"))
    }

    @Test
    fun adminSeesTwoSectionsInOrderWithDeleteLast() {
        val s = JellytipCinemaSheetModel.sections(all, isAdmin = true)
        assertEquals(listOf("Viewer actions", "Library admin"), s.map { it.title })
        assertEquals(
            listOf(Id.PAGE, Id.PLAY, Id.PLAY_FROM_START, Id.WATCHED, Id.ADD_TO_PLAYLIST, Id.GO_TO_SERIES, Id.PLAY_WITH),
            s[0].rows.map { it.id },
        )
        assertEquals(
            listOf(Id.CHANGE_STILL, Id.FIND_SUBTITLES, Id.MEDIA_INFO, Id.SEASON_SUBTITLES, Id.SEND_MEDIA_INFO, Id.DELETE),
            s[1].rows.map { it.id },
        )
    }

    @Test
    fun nonAdminGetsOneSectionAndLosesNoLine() {
        val s = JellytipCinemaSheetModel.sections(all, isAdmin = false)
        assertEquals(listOf("Viewer actions"), s.map { it.title })
        assertEquals(all.size, s[0].rows.size)
        assertEquals(all.map { it.id }.toSet(), s[0].rows.map { it.id }.toSet())
        assertEquals(Id.DELETE, s[0].rows.last().id)
    }

    @Test
    fun emptySectionsAreLeftOut() {
        val viewerOnly = listOf(row(Id.PLAY), row(Id.WATCHED))
        assertEquals(listOf("Viewer actions"), JellytipCinemaSheetModel.sections(viewerOnly, isAdmin = true).map { it.title })
        val adminOnly = listOf(row(Id.CHANGE_STILL))
        assertEquals(listOf("Library admin"), JellytipCinemaSheetModel.sections(adminOnly, isAdmin = true).map { it.title })
        assertEquals(emptyList<String>(), JellytipCinemaSheetModel.sections(emptyList(), isAdmin = true).map { it.title })
    }

    @Test
    fun clockHints() {
        assertEquals("0:00", JellytipCinemaSheetModel.clock(0))
        assertEquals("42:07", JellytipCinemaSheetModel.clock((42 * 60 + 7) * 1000L))
        assertEquals("1:02:03", JellytipCinemaSheetModel.clock((3600 + 2 * 60 + 3) * 1000L))
        assertEquals("0:00", JellytipCinemaSheetModel.clock(-5))
    }

    @Test
    fun titleMenuHints() {
        assertEquals("0:00", JellytipCinemaSheetModel.titleMenuHint(Id.PLAY_FROM_START, inProgress = true, positionMs = 99_000))
        assertEquals("1:39", JellytipCinemaSheetModel.titleMenuHint(Id.PLAY, inProgress = true, positionMs = 99_000))
        assertNull(JellytipCinemaSheetModel.titleMenuHint(Id.PLAY, inProgress = false, positionMs = 0))
        assertNull(JellytipCinemaSheetModel.titleMenuHint(Id.WATCHED, inProgress = true, positionMs = 99_000))
    }

    @Test
    fun sizeAndCountHints() {
        assertEquals("14.2 GB", JellytipCinemaSheetModel.fileSize(14_200_000_000L))
        assertEquals("820 MB", JellytipCinemaSheetModel.fileSize(820_000_000L))
        assertNull(JellytipCinemaSheetModel.fileSize(null))
        assertNull(JellytipCinemaSheetModel.fileSize(0L))
        assertEquals("3 versions", JellytipCinemaSheetModel.count(3, "version", "versions", min = 2))
        assertNull(JellytipCinemaSheetModel.count(1, "version", "versions", min = 2))
        assertEquals("1 track", JellytipCinemaSheetModel.count(1, "track", "tracks"))
    }

    @Test
    fun everyLineHasAGlyphAndDeleteHasTheBin() {
        assertEquals("\uf2ed", JellytipCinemaSheetModel.glyph(JellytipCinemaSheetModel.Id.DELETE))
        assertEquals("\uf164", JellytipCinemaSheetModel.glyph(JellytipCinemaSheetModel.Id.LIKE))
        assertEquals("\uf061", JellytipCinemaSheetModel.glyph(JellytipCinemaSheetModel.Id.PAGE))
        assertEquals("\uf061", JellytipCinemaSheetModel.glyph(JellytipCinemaSheetModel.Id.GO_TO_SERIES))
    }
}
