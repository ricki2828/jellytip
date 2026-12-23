package com.github.damontecres.wholphin.jellytip.nav

import androidx.compose.runtime.Composable
import com.github.damontecres.wholphin.jellytip.tonighttl.rememberJellytipDayPart
import com.github.damontecres.wholphin.ui.nav.NavDrawerItem
import com.github.damontecres.wholphin.ui.nav.ServerNavDrawerItem
import org.jellyfin.sdk.model.api.CollectionType

/*
 * System 2030 5-Room drawer (web lib/navModel.ts "roomFor"): Tonight (Home) · Watch · Live · Journeys · Ask (Search).
 * Pure: which pinned drawer entries sit in the Watch / Live rooms and in which order. Every entry keeps its index in the
 * drawer's item list, so selection (NavDrawerViewModel.updateSelectedIndex) and clicks work exactly as before; entries in
 * no room stay below the rooms in their own order. Unpinned ("More") entries are never moved. Tested in JellytipRoomsTest.
 */
object JellytipRooms {
    enum class Room { WATCH, LIVE, JOURNEYS }

    /** The Home room: "Today", and "Tonight" from 5 pm to 5 am ([rememberJellytipDayPart]). */
    val TONIGHT: String
        @Composable get() = rememberJellytipDayPart()
    const val WATCH = "Watch"
    const val LIVE = "Live"
    const val ASK = "Ask"

    /** The room an entry belongs to, and its order inside the room (lower first); null = no room. */
    fun roomOf(item: NavDrawerItem): Pair<Room, Int>? =
        when (item) {
            is ServerNavDrawerItem ->
                when (item.type) {
                    CollectionType.MOVIES -> Room.WATCH to 0
                    CollectionType.TVSHOWS -> Room.WATCH to 1
                    CollectionType.LIVETV -> Room.LIVE to 4
                    else -> null
                }
            NavDrawerItem.Collections -> Room.WATCH to 2
            // My list = favourites on the TV (the tile menu's "My list" line sets the favourite)
            NavDrawerItem.Favorites -> Room.WATCH to 3
            NavDrawerItem.LiveTv -> Room.LIVE to 0
            NavDrawerItem.UpcomingSport -> Room.LIVE to 1
            NavDrawerItem.MyChannels -> Room.LIVE to 2
            NavDrawerItem.Recordings -> Room.LIVE to 3
            NavDrawerItem.Journeys -> Room.JOURNEYS to 0
            else -> null
        }

    data class Layout(
        /** Watch room entries (index in the drawer's items, entry); the first is what "Watch" opens. Empty = no Watch room. */
        val watch: List<IndexedValue<NavDrawerItem>>,
        val live: List<IndexedValue<NavDrawerItem>>,
        val journeys: IndexedValue<NavDrawerItem>?,
        /** Everything else, in the drawer's order. */
        val others: List<IndexedValue<NavDrawerItem>>,
    )

    fun layout(items: List<NavDrawerItem>): Layout {
        val indexed = items.withIndex().toList()
        fun room(r: Room) =
            indexed
                .mapNotNull { iv -> roomOf(iv.value)?.takeIf { it.first == r }?.let { iv to it.second } }
                .sortedWith(compareBy({ it.second }, { it.first.index }))
                .map { it.first }
        val watch = room(Room.WATCH)
        val live = room(Room.LIVE)
        val journeys = room(Room.JOURNEYS).firstOrNull()
        val inRooms = (watch + live + listOfNotNull(journeys)).map { it.index }.toSet()
        return Layout(watch, live, journeys, indexed.filter { it.index !in inRooms })
    }

    /** A room is lit when the selected drawer index is one of its entries. */
    fun selected(
        room: List<IndexedValue<NavDrawerItem>>,
        selectedIndex: Int,
    ): Boolean = room.any { it.index == selectedIndex }
}
