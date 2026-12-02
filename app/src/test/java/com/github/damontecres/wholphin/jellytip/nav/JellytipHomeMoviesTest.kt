package com.github.damontecres.wholphin.jellytip.nav

import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.CollectionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import com.github.damontecres.wholphin.ui.components.baseItemKinds
import kotlinx.coroutines.runBlocking
import org.junit.Test
import java.util.UUID

class JellytipHomeMoviesTest {
    private data class Lib(
        val name: String,
        val type: CollectionType?,
    )

    @Test
    fun labelOnlyTheOneHomeVideosLibrary() {
        assertEquals("Home Movies", JellytipHomeMovies.drawerLabel(CollectionType.HOMEVIDEOS, "Home Videos and Photos", 1, "Home Movies"))
        // two home-videos libraries keep their server names, so they can be told apart
        assertEquals("Family", JellytipHomeMovies.drawerLabel(CollectionType.HOMEVIDEOS, "Family", 2, "Home Movies"))
        // other libraries are never renamed, whatever they are called
        assertEquals("Movies", JellytipHomeMovies.drawerLabel(CollectionType.MOVIES, "Movies", 1, "Home Movies"))
        assertEquals("Home Videos", JellytipHomeMovies.drawerLabel(CollectionType.FOLDERS, "Home Videos", 1, "Home Movies"))
        assertEquals("Mixed", JellytipHomeMovies.drawerLabel(null, "Mixed", 1, "Home Movies"))
    }

    @Test
    fun groupsByTypeNotName() {
        val libs =
            listOf(
                Lib("Shows", CollectionType.TVSHOWS),
                Lib("Collections", CollectionType.BOXSETS),
                Lib("Home Videos and Photos", CollectionType.HOMEVIDEOS),
                Lib("Movies", CollectionType.MOVIES),
                Lib("Home Movies", CollectionType.FOLDERS),
                Lib("Music", CollectionType.MUSIC),
            )
        val g = JellytipHomeMovies.groupLibraries(libs) { it.type }
        assertEquals(listOf("Movies", "Shows"), g.main.map { it.name })
        assertEquals(listOf("Home Videos and Photos"), g.homeVideos.map { it.name })
        // server order kept for the rest; a folder library merely named "Home Movies" is not picked up
        assertEquals(listOf("Collections", "Home Movies", "Music"), g.others.map { it.name })
        assertEquals(libs.size, g.main.size + g.homeVideos.size + g.others.size)
    }

    @Test
    fun noHomeVideosLibraryNoEntry() {
        val g = JellytipHomeMovies.groupLibraries(listOf(Lib("Movies", CollectionType.MOVIES), Lib("Shows", CollectionType.TVSHOWS))) { it.type }
        assertTrue(g.homeVideos.isEmpty())
        assertTrue(g.others.isEmpty())
    }

    @Test
    fun browseKinds() {
        val fallback = listOf(BaseItemKind.MOVIE)
        // home-videos root: every child (folders, videos, photos, albums)
        assertEquals(emptyList<BaseItemKind>(), JellytipHomeMovies.browseItemKinds(CollectionType.HOMEVIDEOS, false, fallback))
        assertEquals(listOf(BaseItemKind.VIDEO, BaseItemKind.PHOTO), JellytipHomeMovies.browseItemKinds(CollectionType.HOMEVIDEOS, true, fallback))
        // everything else unchanged
        assertEquals(fallback, JellytipHomeMovies.browseItemKinds(CollectionType.MOVIES, false, fallback))
        assertEquals(fallback, JellytipHomeMovies.browseItemKinds(null, true, fallback))
    }

    @Test
    fun resumeLeavesOutHomeVideosByLibrary() {
        // (id, kind): a home video, a film, a DVR recording that is kind Video too, an episode
        val items = listOf("home1" to BaseItemKind.VIDEO, "film" to BaseItemKind.MOVIE, "dvr" to BaseItemKind.VIDEO, "ep" to BaseItemKind.EPISODE)
        val kept = JellytipHomeMovies.withoutHomeVideos(items, setOf("home1"), limit = 3) { it.first }
        assertEquals(listOf("film", "dvr", "ep"), kept.map { it.first })
        // the main query asked for limit + home ids: still capped at limit
        assertEquals(listOf("film", "dvr"), JellytipHomeMovies.withoutHomeVideos(items, setOf("home1"), limit = 2) { it.first }.map { it.first })
        // nothing to drop: unchanged (up to limit)
        assertEquals(items, JellytipHomeMovies.withoutHomeVideos(items, emptySet<String>(), limit = 10) { it.first })
    }

    @Test
    fun moreHomeVideosThanTheRowLimitNoneLeak() {
        // limit 10, 15 part-watched home videos: the ids lookup is capped at HOME_RESUME_CAP, not at the limit
        val limit = 10
        val home = (1..15).map { "home$it" }
        assertTrue(home.size <= JellytipHomeMovies.HOME_RESUME_CAP)
        val homeIds = home.take(JellytipHomeMovies.HOME_RESUME_CAP).toSet()
        // the main resume query asks for limit + homeIds.size, newest first: home videos interleaved with films
        val main = (home.take(8) + (1..6).map { "film$it" } + home.drop(8) + (7..12).map { "film$it" }).take(limit + homeIds.size)
        val kept = JellytipHomeMovies.withoutHomeVideos(main, homeIds, limit) { it }
        assertEquals(limit, kept.size)
        assertTrue(kept.none { it.startsWith("home") })
        // a lookup capped at the row limit (the old behaviour) would have let 5 through
        val capped = home.take(limit).toSet()
        assertEquals(5, JellytipHomeMovies.withoutHomeVideos(main, capped, main.size) { it }.count { it.startsWith("home") })
    }

    @Test
    fun searchSkipsHomeVideosLibrary() {
        val libs = listOf(Lib("Movies", CollectionType.MOVIES), Lib("Home Videos and Photos", CollectionType.HOMEVIDEOS), Lib("Shows", CollectionType.TVSHOWS))
        assertEquals(listOf("Movies", "Shows"), JellytipHomeMovies.searchableLibraries(libs) { it.type }.map { it.name })
        // the types search then builds can no longer include the home-videos library's albums
        val kinds =
            JellytipHomeMovies
                .searchableLibraries(libs) { it.type }
                .flatMap { it.type?.baseItemKinds.orEmpty() }
        assertFalse(BaseItemKind.PHOTO_ALBUM in kinds)
        assertFalse(BaseItemKind.PHOTO in kinds)
        assertFalse(BaseItemKind.VIDEO in kinds)
        assertTrue(BaseItemKind.MOVIE in kinds)
    }

    @Test
    fun savedHomeVideosRowSkipped() {
        val home = UUID.randomUUID()
        val movies = UUID.randomUUID()
        assertTrue(JellytipHomeMovies.isHomeVideosRow(home, setOf(home)))
        assertFalse(JellytipHomeMovies.isHomeVideosRow(movies, setOf(home)))
        assertFalse(JellytipHomeMovies.isHomeVideosRow(null, setOf(home)))
        assertFalse(JellytipHomeMovies.isHomeVideosRow(home, emptySet()))
    }

    @Test
    fun askChatDropsHomeMedia() {
        assertTrue(JellytipHomeMovies.askChatKeeps(BaseItemKind.MOVIE))
        assertTrue(JellytipHomeMovies.askChatKeeps(BaseItemKind.SERIES))
        assertFalse(JellytipHomeMovies.askChatKeeps(BaseItemKind.VIDEO))
        assertFalse(JellytipHomeMovies.askChatKeeps(BaseItemKind.PHOTO))
        assertFalse(JellytipHomeMovies.askChatKeeps(BaseItemKind.PHOTO_ALBUM))
        assertFalse(JellytipHomeMovies.askChatKeeps(BaseItemKind.FOLDER))
    }

    @Test
    fun homeRows() {
        assertFalse(JellytipHomeMovies.showOnHome(CollectionType.HOMEVIDEOS))
        assertTrue(JellytipHomeMovies.showOnHome(CollectionType.MOVIES))
        assertTrue(JellytipHomeMovies.showOnHome(CollectionType.TVSHOWS))
        assertTrue(JellytipHomeMovies.showOnHome(null))
    }

    @Test
    fun okOpens() {
        assertEquals(JellytipHomeMovies.Open.PLAY, JellytipHomeMovies.openFor(BaseItemKind.VIDEO))
        assertEquals(JellytipHomeMovies.Open.SLIDESHOW, JellytipHomeMovies.openFor(BaseItemKind.PHOTO))
        assertEquals(JellytipHomeMovies.Open.FOLDER, JellytipHomeMovies.openFor(BaseItemKind.FOLDER))
        assertEquals(JellytipHomeMovies.Open.DEFAULT, JellytipHomeMovies.openFor(BaseItemKind.PHOTO_ALBUM))
        assertEquals(JellytipHomeMovies.Open.DEFAULT, JellytipHomeMovies.openFor(BaseItemKind.MOVIE))
    }

    /** A photos-only list of [n] ids, served in pages; records the starts asked for. */
    private class Pages(
        n: Int,
    ) {
        val ids = (0 until n).map { "p$it" }
        val starts = mutableListOf<Int>()

        suspend fun fetch(
            start: Int,
            limit: Int,
        ): List<String> {
            starts += start
            return ids.drop(start).take(limit)
        }
    }

    @Test
    fun slideshowStartsOnThePhoto() =
        runBlocking {
            // grid index 5 (after folders and a video) is photo p1
            val small = Pages(3)
            assertEquals(1, JellytipHomeMovies.slideshowIndex(5, pageSize = 2, fetch = small::fetch, isStart = { it == "p1" }))
            assertEquals(listOf(0), small.starts)
            // found on a later page: stops there, never reads past it
            val big = Pages(1200)
            assertEquals(1050, JellytipHomeMovies.slideshowIndex(0, pageSize = 500, fetch = big::fetch, isStart = { it == "p1050" }))
            assertEquals(listOf(0, 500, 1000), big.starts)
            // not found: the grid index clamped into what exists (never past the end, which drew a blank start)
            assertEquals(2, JellytipHomeMovies.slideshowIndex(5, pageSize = 2, fetch = Pages(3)::fetch, isStart = { false }))
            assertEquals(0, JellytipHomeMovies.slideshowIndex(4, fetch = Pages(0)::fetch, isStart = { false }))
            // capped: stops after maxItems
            val huge = Pages(10_000)
            JellytipHomeMovies.slideshowIndex(0, pageSize = 500, maxItems = 1000, fetch = huge::fetch, isStart = { false })
            assertEquals(listOf(0, 500), huge.starts)
            assertEquals(0, JellytipHomeMovies.clampIndex(-3, 4))
            assertEquals(3, JellytipHomeMovies.clampIndex(9, 4))
        }
}
