package com.github.damontecres.wholphin.jellytip.nav

import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.CollectionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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
    fun resumeLeavesOutVideos() {
        assertEquals(listOf(BaseItemKind.VIDEO), JellytipHomeMovies.resumeExcludedKinds(includeEpisodes = true))
        assertEquals(listOf(BaseItemKind.EPISODE, BaseItemKind.VIDEO), JellytipHomeMovies.resumeExcludedKinds(includeEpisodes = false))
        assertFalse(BaseItemKind.MOVIE in JellytipHomeMovies.resumeExcludedKinds(includeEpisodes = false))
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

    @Test
    fun slideshowStartsOnThePhoto() {
        val a = UUID.randomUUID()
        val b = UUID.randomUUID()
        val c = UUID.randomUUID()
        val photos = listOf(a, b, c)
        // grid index 5 (after two folders and a video) is photo b, index 1 of the photos-only list
        assertEquals(1, JellytipHomeMovies.slideshowIndex(photos, b, 5))
        // not found: the grid index, clamped into the list
        assertEquals(2, JellytipHomeMovies.slideshowIndex(photos, UUID.randomUUID(), 5))
        assertEquals(0, JellytipHomeMovies.slideshowIndex(photos, null, -1))
        assertEquals(0, JellytipHomeMovies.slideshowIndex(emptyList(), a, 3))
    }
}
