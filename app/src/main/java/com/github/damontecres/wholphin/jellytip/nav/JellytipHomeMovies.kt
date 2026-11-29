package com.github.damontecres.wholphin.jellytip.nav

import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.CollectionType

/**
 * Jellytip "Home Movies" (29-Nov): the server's home-videos library (CollectionType HOMEVIDEOS, picked up by type, never by id or
 * name) gets its own sidebar entry and browse page, and stays out of everything else (Home rows, Continue Watching).
 * Pure rules only, so they can be unit tested.
 */
object JellytipHomeMovies {
    fun isHomeVideos(type: CollectionType?): Boolean = type == CollectionType.HOMEVIDEOS

    /**
     * The sidebar label for a server library: the one home-videos library reads [homeMoviesLabel]; with two or more of them each
     * keeps its server name (so they can be told apart). Every other library keeps its server name.
     */
    fun drawerLabel(
        type: CollectionType?,
        serverName: String,
        homeVideoLibraries: Int,
        homeMoviesLabel: String,
    ): String = if (isHomeVideos(type) && homeVideoLibraries == 1) homeMoviesLabel else serverName

    /** Server libraries split for the default sidebar order (user-customised orders still win in NavDrawerService). */
    data class LibraryGroups<T>(
        /** Movies, then Shows: directly under Home. */
        val main: List<T>,
        /** Home-videos libraries: right after Live TV (or after Shows when there is no Live TV), before the built-in pages. */
        val homeVideos: List<T>,
        /** Everything else, in server order, after the built-in pages. */
        val others: List<T>,
    )

    fun <T> groupLibraries(
        libraries: List<T>,
        typeOf: (T) -> CollectionType?,
    ): LibraryGroups<T> {
        fun isMain(t: CollectionType?) = t == CollectionType.MOVIES || t == CollectionType.TVSHOWS
        return LibraryGroups(
            main = libraries.filter { isMain(typeOf(it)) }.sortedBy { if (typeOf(it) == CollectionType.MOVIES) 0 else 1 },
            homeVideos = libraries.filter { isHomeVideos(typeOf(it)) },
            others = libraries.filter { !isMain(typeOf(it)) && !isHomeVideos(typeOf(it)) },
        )
    }

    /**
     * includeItemTypes for a library / folder browse grid. Upstream's [com.github.damontecres.wholphin.ui.components.baseItemKinds]
     * gives only PHOTO_ALBUM for HOMEVIDEOS (three bare listOf lines, the last wins), so the page showed no videos or folders.
     * A non-recursive home-videos page lists every child (folders, videos, photos, albums); a recursive one the media only.
     * Kept apart from baseItemKinds on purpose: search, favourites and playlists build their type lists from that getter, and
     * widening it would pull home videos into them.
     */
    fun browseItemKinds(
        type: CollectionType?,
        recursive: Boolean,
        fallback: List<BaseItemKind>,
    ): List<BaseItemKind> =
        if (isHomeVideos(type)) {
            if (recursive) listOf(BaseItemKind.VIDEO, BaseItemKind.PHOTO) else emptyList()
        } else {
            fallback
        }

    /** Continue Watching: home videos are kind VIDEO (films are MOVIE, episodes EPISODE), so they are left out by kind. */
    fun resumeExcludedKinds(includeEpisodes: Boolean): List<BaseItemKind> =
        buildList {
            if (!includeEpisodes) add(BaseItemKind.EPISODE)
            add(BaseItemKind.VIDEO)
        }

    /** Default / web-config Home rows: no "Recently added in" row for a home-videos library. */
    fun showOnHome(type: CollectionType?): Boolean = !isHomeVideos(type)

    /**
     * What OK on an item of a home-videos page opens. Videos play straight away (from their resume point): a home video has no
     * TMDB data, so the film details page (reviews, "More like this", trailers) has nothing useful to show for it.
     */
    enum class Open { PLAY, SLIDESHOW, FOLDER, DEFAULT }

    fun openFor(kind: BaseItemKind): Open =
        when (kind) {
            BaseItemKind.VIDEO -> Open.PLAY
            BaseItemKind.PHOTO -> Open.SLIDESHOW
            BaseItemKind.FOLDER -> Open.FOLDER
            else -> Open.DEFAULT
        }

    /** The slideshow's own position for a photo, found by id in its (photos-only) list; the grid index is clamped as a fallback. */
    fun slideshowIndex(
        ids: List<Any>,
        startId: Any?,
        gridIndex: Int,
    ): Int {
        val at = if (startId == null) -1 else ids.indexOf(startId)
        if (at >= 0) return at
        return if (ids.isEmpty()) 0 else gridIndex.coerceIn(0, ids.size - 1)
    }
}
