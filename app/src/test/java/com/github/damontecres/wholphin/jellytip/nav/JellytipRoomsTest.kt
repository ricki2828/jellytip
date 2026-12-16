package com.github.damontecres.wholphin.jellytip.nav

import com.github.damontecres.wholphin.ui.nav.Destination
import com.github.damontecres.wholphin.ui.nav.NavDrawerItem
import com.github.damontecres.wholphin.ui.nav.ServerNavDrawerItem
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.CollectionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/** System 2030 5-Room drawer: Watch / Live / Journeys grouping keeps every entry and its drawer index. */
class JellytipRoomsTest {
    private fun lib(
        name: String,
        type: CollectionType,
    ): ServerNavDrawerItem {
        val id = UUID.nameUUIDFromBytes(name.toByteArray())
        return ServerNavDrawerItem(id, name, Destination.MediaItem(id, BaseItemKind.COLLECTION_FOLDER, type), type)
    }

    private val movies = lib("Movies", CollectionType.MOVIES)
    private val shows = lib("Shows", CollectionType.TVSHOWS)
    private val homeVideos = lib("Home Movies", CollectionType.HOMEVIDEOS)
    private val music = lib("Music", CollectionType.MUSIC)

    // NavDrawerService's default order (Live TV, then Recordings / Game Centre after it)
    private val items =
        listOf(
            movies,
            shows,
            NavDrawerItem.LiveTv,
            NavDrawerItem.Recordings,
            NavDrawerItem.UpcomingSport,
            homeVideos,
            NavDrawerItem.Favorites,
            NavDrawerItem.Collections,
            NavDrawerItem.Journeys,
            NavDrawerItem.MyChannels,
            NavDrawerItem.MovieNight,
            NavDrawerItem.Discover,
            music,
        )

    @Test
    fun roomsInOrderWithTheirDrawerIndexes() {
        val l = JellytipRooms.layout(items)
        assertEquals(listOf(movies, shows, NavDrawerItem.Collections, NavDrawerItem.Favorites), l.watch.map { it.value })
        assertEquals(listOf(0, 1, 7, 6), l.watch.map { it.index })
        assertEquals(listOf(NavDrawerItem.LiveTv, NavDrawerItem.UpcomingSport, NavDrawerItem.MyChannels, NavDrawerItem.Recordings), l.live.map { it.value })
        assertEquals(listOf(2, 4, 9, 3), l.live.map { it.index })
        assertEquals(NavDrawerItem.Journeys, l.journeys?.value)
        assertEquals(8, l.journeys?.index)
        assertEquals(listOf(homeVideos, NavDrawerItem.MovieNight, NavDrawerItem.Discover, music), l.others.map { it.value })
    }

    @Test
    fun nothingLostNothingTwice() {
        val l = JellytipRooms.layout(items)
        val all = (l.watch + l.live + listOfNotNull(l.journeys) + l.others).map { it.index }.sorted()
        assertEquals(items.indices.toList(), all)
    }

    @Test
    fun noIptvLiveIsMyChannelsOnly() {
        val l = JellytipRooms.layout(listOf(movies, NavDrawerItem.MyChannels, NavDrawerItem.Journeys))
        assertEquals(listOf(NavDrawerItem.MyChannels), l.live.map { it.value })
    }

    @Test
    fun emptyRoomsAndUnpinnedJourneys() {
        val l = JellytipRooms.layout(listOf(music, homeVideos))
        assertTrue(l.watch.isEmpty())
        assertTrue(l.live.isEmpty())
        assertNull(l.journeys)
        assertEquals(2, l.others.size)
    }

    @Test
    fun roomLitBySelectedIndex() {
        val l = JellytipRooms.layout(items)
        assertTrue(JellytipRooms.selected(l.watch, 7))
        assertTrue(JellytipRooms.selected(l.live, 9))
        assertFalse(JellytipRooms.selected(l.watch, -1))
        assertFalse(JellytipRooms.selected(l.live, 7))
    }
}
