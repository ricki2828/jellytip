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

    /**
     * Continue Watching: drop the items found by a resume query scoped to the home-videos libraries, then cap at [limit]
     * (the main query asks for limit + that many, so the row stays full). By library, not by kind: DVR recordings, extras
     * and videos in other libraries are kind Video too and must stay.
     */
    fun <T, K> withoutHomeVideos(
        items: List<T>,
        homeVideoIds: Set<K>,
        limit: Int,
        idOf: (T) -> K,
    ): List<T> = items.filterNot { idOf(it) in homeVideoIds }.take(limit)

    /**
     * Home-videos resume ids are fetched up to this many per library (ids only), NOT the row's limit: with limit 10 and 15
     * part-watched home videos, a limit-capped lookup let 5 of them through.
     */
    const val HOME_RESUME_CAP = 500

    /** Search: library item types come from every library except home-videos ones. */
    fun <T> searchableLibraries(
        libraries: List<T>,
        typeOf: (T) -> CollectionType?,
    ): List<T> = libraries.filterNot { isHomeVideos(typeOf(it)) }

    /** A saved Home row that belongs to a home-videos library ("Recently added in Home Videos and Photos"): skipped on Home. */
    fun isHomeVideosRow(
        parentId: Any?,
        homeVideoLibraryIds: Set<Any>,
    ): Boolean = parentId != null && parentId in homeVideoLibraryIds

    /** Ask chat: the companion's picks are films and shows; never show a home video / photo / folder it might hand back. */
    fun askChatKeeps(kind: BaseItemKind): Boolean =
        kind != BaseItemKind.VIDEO && kind != BaseItemKind.PHOTO && kind != BaseItemKind.PHOTO_ALBUM && kind != BaseItemKind.FOLDER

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

    const val SLIDESHOW_PAGE = 500
    const val SLIDESHOW_MAX = 20_000

    /**
     * The slideshow's own position for a photo: paged through its (photos-only) list by id, stopping at the page that has it, at
     * the end of the list, or after [maxItems]. Not found: [gridIndex] clamped into what was seen (0 when nothing was).
     */
    suspend fun <T> slideshowIndex(
        gridIndex: Int,
        pageSize: Int = SLIDESHOW_PAGE,
        maxItems: Int = SLIDESHOW_MAX,
        fetch: suspend (start: Int, limit: Int) -> List<T>,
        isStart: (T) -> Boolean,
    ): Int {
        var start = 0
        while (start < maxItems) {
            val page = fetch(start, pageSize)
            val at = page.indexOfFirst(isStart)
            if (at >= 0) return start + at
            start += page.size
            if (page.size < pageSize) break
        }
        return clampIndex(gridIndex, start)
    }

    fun clampIndex(
        index: Int,
        size: Int,
    ): Int = if (size <= 0) 0 else index.coerceIn(0, size - 1)
}
