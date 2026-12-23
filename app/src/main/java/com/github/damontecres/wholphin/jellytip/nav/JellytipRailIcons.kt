package com.github.damontecres.wholphin.jellytip.nav

import com.github.damontecres.wholphin.jellytip.kit.JtIconData
import com.github.damontecres.wholphin.jellytip.kit.JtIcons
import com.github.damontecres.wholphin.ui.nav.NavDrawerItem
import com.github.damontecres.wholphin.ui.nav.ServerNavDrawerItem
import org.jellyfin.sdk.model.api.CollectionType

/** The kit drawing of a rail entry. Tonight, Ask, Inbox, Settings and Now playing are named where they are drawn. */
internal fun railIcon(item: NavDrawerItem): JtIconData =
    when (item) {
        // The page is My list, whose sign is the tick everywhere (the heart is a favourite team)
        NavDrawerItem.Favorites -> {
            JtIcons.Check
        }

        NavDrawerItem.More -> {
            JtIcons.More
        }

        NavDrawerItem.Discover -> {
            JtIcons.Discover
        }

        NavDrawerItem.LiveTv -> {
            JtIcons.Live
        }

        NavDrawerItem.Recordings -> {
            JtIcons.Recordings
        }

        NavDrawerItem.UpcomingSport -> {
            JtIcons.Sport
        }

        NavDrawerItem.Collections -> {
            JtIcons.Collections
        }

        NavDrawerItem.Journeys -> {
            JtIcons.Journeys
        }

        NavDrawerItem.MovieNight -> {
            JtIcons.MovieNight
        }

        NavDrawerItem.MyChannels -> {
            JtIcons.Channels
        }

        is ServerNavDrawerItem -> {
            when (item.type) {
                CollectionType.TVSHOWS -> JtIcons.Shows
                CollectionType.HOMEVIDEOS -> JtIcons.HomeVideos
                CollectionType.LIVETV -> JtIcons.Live
                CollectionType.MUSIC -> JtIcons.Music
                CollectionType.BOXSETS -> JtIcons.Collections
                CollectionType.PLAYLISTS -> JtIcons.Playlist
                else -> JtIcons.Movies
            }
        }
    }

/** A room's own drawing: its row opens its first page but stands for the whole room. Null for an entry in no room. */
internal fun roomIcon(first: NavDrawerItem): JtIconData? =
    when (JellytipRooms.roomOf(first)?.first) {
        JellytipRooms.Room.WATCH -> JtIcons.Watch
        JellytipRooms.Room.LIVE -> JtIcons.Live
        JellytipRooms.Room.JOURNEYS -> JtIcons.Journeys
        null -> null
    }
