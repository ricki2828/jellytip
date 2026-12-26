package com.github.damontecres.wholphin.jellytip.nav

import androidx.compose.runtime.Composable
import com.github.damontecres.wholphin.jellytip.mylist.JellytipMyListRows
import com.github.damontecres.wholphin.jellytip.tonighttl.rememberJellytipDayPart
import com.github.damontecres.wholphin.ui.nav.Destination
import com.github.damontecres.wholphin.ui.nav.NavDrawerItem
import com.github.damontecres.wholphin.ui.nav.ServerNavDrawerItem
import org.jellyfin.sdk.model.api.CollectionType
import java.util.UUID

/*
 * The side menu (Ricki 23-Dec, menu A; web lib/navModel.ts): Tonight · Movies · Shows · Live · Search, then every other entry in the
 * drawer's own order. Pure: which entry sits where, which tabs the Movies and Shows pages carry, and which entry a page lights up.
 * Every entry keeps its index in the drawer's item list, so clicks work as before. Unpinned ("More") entries are never moved.
 * Tested in JellytipRoomsTest.
 */
object JellytipRooms {
    /** The Home entry: "Today", and "Tonight" from 5 pm to 5 am ([rememberJellytipDayPart]). */
    val TONIGHT: String
        @Composable get() = rememberJellytipDayPart()
    const val MOVIES = "Movies"
    const val SHOWS = "Shows"
    const val LIVE = "Live"
    const val SEARCH = "Search"

    /** Selected index of the entries that are not in the drawer's item list. */
    const val HOME_INDEX = -1
    const val SEARCH_INDEX = -2
    const val NOW_PLAYING_INDEX = -3
    const val INBOX_INDEX = -4

    /** Pages that are tabs inside Movies and Shows, in tab order. */
    enum class Tab { COLLECTIONS, FAVORITES, JOURNEYS }

    fun tabOf(item: NavDrawerItem): Tab? =
        when (item) {
            NavDrawerItem.Collections -> Tab.COLLECTIONS
            NavDrawerItem.Favorites -> Tab.FAVORITES
            NavDrawerItem.Journeys -> Tab.JOURNEYS
            else -> null
        }

    /** An entry's place in the Live list (lower first); null = not in it. */
    private fun liveOrder(item: NavDrawerItem): Int? =
        when (item) {
            NavDrawerItem.LiveTv -> 0
            NavDrawerItem.UpcomingSport -> 1
            NavDrawerItem.MyChannels -> 2
            NavDrawerItem.Recordings -> 3
            is ServerNavDrawerItem -> if (item.type == CollectionType.LIVETV) 4 else null
            else -> null
        }

    private fun isLibrary(
        item: NavDrawerItem,
        type: CollectionType,
    ) = item is ServerNavDrawerItem && item.type == type && item.destination is Destination.MediaItem

    data class Layout(
        /** The Movies entry: the first film library (a further one stays an entry of its own, in [others]). Null = none pinned. */
        val movies: IndexedValue<NavDrawerItem>?,
        val shows: IndexedValue<NavDrawerItem>?,
        /** The Live list (index in the drawer's items, entry); the first is what "Live" opens. Empty = no Live entry. */
        val live: List<IndexedValue<NavDrawerItem>>,
        /** Everything else, in the drawer's order. */
        val others: List<IndexedValue<NavDrawerItem>>,
    )

    fun layout(items: List<NavDrawerItem>): Layout {
        val indexed = items.withIndex().toList()
        val movies = indexed.firstOrNull { isLibrary(it.value, CollectionType.MOVIES) }
        val shows = indexed.firstOrNull { isLibrary(it.value, CollectionType.TVSHOWS) }
        val live =
            indexed
                .mapNotNull { iv -> liveOrder(iv.value)?.let { iv to it } }
                .sortedWith(compareBy({ it.second }, { it.first.index }))
                .map { it.first }
        // With neither Movies nor Shows to carry them, Collections, Favorites and Journeys stay entries of their own
        val tabs = if (movies == null && shows == null) emptyList() else indexed.filter { tabOf(it.value) != null }
        val placed = (listOfNotNull(movies, shows) + live + tabs).map { it.index }.toSet()
        return Layout(movies, shows, live, indexed.filter { it.index !in placed })
    }

    /** A room is lit when the selected drawer index is one of its entries. */
    fun selected(
        room: List<IndexedValue<NavDrawerItem>>,
        selectedIndex: Int,
    ): Boolean = room.any { it.index == selectedIndex }

    /**
     * The tabs the page of [libraryId] carries besides its own. Journeys is in Movies, or in Shows when there is no Movies entry.
     * An entry the person hid (it is under More) is no tab, and a further film or show library has none.
     */
    fun tabs(
        items: List<NavDrawerItem>,
        libraryId: UUID,
    ): List<Tab> {
        val l = layout(items)
        val pinned = items.mapNotNull { tabOf(it) }.toSet()

        fun IndexedValue<NavDrawerItem>?.isIt() = (this?.value as? ServerNavDrawerItem)?.itemId == libraryId
        return when {
            l.movies.isIt() -> Tab.entries.filter { it in pinned }
            l.shows.isIt() -> Tab.entries.filter { it in pinned && (it != Tab.JOURNEYS || l.movies == null) }
            else -> emptyList()
        }
    }

    /**
     * The entry that is lit for a back stack (last = the page on screen): the index in [items] + [more], one of the constants above,
     * or null. A page that has no entry (a film, a person, settings) keeps the one it was opened from. The only place that decides it.
     */
    fun lit(
        stack: List<Destination>,
        items: List<NavDrawerItem>,
        more: List<NavDrawerItem> = emptyList(),
    ): Int? = stack.indices.reversed().firstNotNullOfOrNull { place(stack, it, items, more) }

    private fun place(
        stack: List<Destination>,
        at: Int,
        items: List<NavDrawerItem>,
        more: List<NavDrawerItem>,
    ): Int? {
        val all = items + more

        fun own(item: NavDrawerItem) = all.indexOf(item).takeIf { it >= 0 }

        fun library(id: UUID) = all.indexOfFirst { it is ServerNavDrawerItem && it.itemId == id }.takeIf { it >= 0 }

        /** A page that is a tab: its own entry if the menu draws one (hidden under More, or nothing to carry it), else Movies or Shows. */
        fun tab(
            t: Tab,
            shows: Boolean = false,
        ): Int? {
            val l = layout(items)
            all.withIndex().firstOrNull { tabOf(it.value) == t }?.index?.let { i ->
                if (i >= items.size || l.others.any { it.index == i }) return i
            }
            if (t != Tab.JOURNEYS) {
                // Opened from Shows (or from a further library): that entry
                val from =
                    stack.subList(0, at).asReversed().firstNotNullOfOrNull { d ->
                        (d as? Destination.MediaItem)?.let { m ->
                            all.withIndex().firstOrNull { (_, e) ->
                                (isLibrary(e, CollectionType.MOVIES) || isLibrary(e, CollectionType.TVSHOWS)) && (e as ServerNavDrawerItem).itemId == m.itemId
                            }
                        }
                    }
                if (from != null) return from.index
                if (shows && l.shows != null) return l.shows.index
            }
            return (l.movies ?: l.shows)?.index
        }

        // No `else`: a new page does not compile until it is placed here
        return when (val d = stack[at]) {
            is Destination.Home -> HOME_INDEX
            is Destination.Search, Destination.JellytipAsk, Destination.JellytipAskChat -> SEARCH_INDEX
            Destination.NowPlaying -> NOW_PLAYING_INDEX
            Destination.JellytipInbox -> INBOX_INDEX
            is Destination.MediaItem -> library(d.itemId)
            is Destination.Recordings -> library(d.itemId)
            Destination.Discover -> own(NavDrawerItem.Discover)
            Destination.JellytipLiveTv -> own(NavDrawerItem.LiveTv)
            Destination.JellytipRecordings -> own(NavDrawerItem.Recordings)
            Destination.JellytipUpcomingSport -> own(NavDrawerItem.UpcomingSport)
            Destination.JellytipMovieNight -> own(NavDrawerItem.MovieNight)
            is Destination.JellytipMyChannels -> own(NavDrawerItem.MyChannels)
            Destination.JellytipCollections -> tab(Tab.COLLECTIONS)
            Destination.Favorites -> tab(Tab.FAVORITES)
            // One collection, as on the web; "My list: See all" is one too, of films or of shows
            is Destination.JellytipHubCollection ->
                when (JellytipMyListRows.pageKind(d.id)) {
                    null -> tab(Tab.COLLECTIONS)
                    "series" -> tab(Tab.FAVORITES, shows = true)
                    else -> tab(Tab.FAVORITES)
                }
            Destination.JellytipJourneys, is Destination.JellytipJourney -> tab(Tab.JOURNEYS)
            Destination.HomeSettings, is Destination.Settings, is Destination.SubtitleSettings, Destination.UserAppPreferences,
            is Destination.SeriesOverview, is Destination.Playback, is Destination.PlaybackList, is Destination.FilteredCollection,
            is Destination.ItemGrid<*>, is Destination.MoreHomeRow, is Destination.Slideshow, is Destination.DiscoveredItem,
            is Destination.DiscoverMoreResult, is Destination.JellytipDiscover, is Destination.JellytipList, Destination.JellytipTonight,
            Destination.JellytipRecap, Destination.JellytipMe, Destination.JellytipTaste, Destination.JellytipHomeEdit,
            Destination.JellytipSportSettings, Destination.JellytipFantasy, Destination.JellytipRemindersPage,
            is Destination.JellytipLiveTvPlayer, is Destination.JellytipIptvDetails, is Destination.JellytipIptvPlay,
            is Destination.JellytipCollection, Destination.UpdateApp, Destination.License, Destination.Debug,
            -> null
        }
    }
}
