package com.github.damontecres.wholphin.jellytip.search

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.jellytip.cards.JellytipLibraryMenuHost
import com.github.damontecres.wholphin.jellytip.iptv.AlternatesMenu
import com.github.damontecres.wholphin.jellytip.iptv.IptvOnNow
import com.github.damontecres.wholphin.jellytip.iptv.IptvTileMenu
import com.github.damontecres.wholphin.jellytip.iptv.IptvUpcoming
import com.github.damontecres.wholphin.jellytip.iptv.IptvVodItem
import com.github.damontecres.wholphin.jellytip.iptv.JellytipMatchModal
import com.github.damontecres.wholphin.jellytip.iptv.JellytipUpcomingSportViewModel
import com.github.damontecres.wholphin.jellytip.iptv.UpcomingOverlays
import com.github.damontecres.wholphin.jellytip.iptv.matchInfoItem
import com.github.damontecres.wholphin.jellytip.iptv.nowSec
import com.github.damontecres.wholphin.jellytip.iptv.rememberSportMuteItems

/** The menu or overlay a card of the Search page has open. */
@Stable
internal class SearchMenus {
    /** Hold-OK on a library title. */
    var library by mutableStateOf<BaseItem?>(null)

    /** Hold-OK on an IPTV title. */
    var title by mutableStateOf<SearchResult?>(null)

    /** Hold-OK on a programme that is on: its other channels, Match info. */
    var live by mutableStateOf<IptvOnNow?>(null)
    var match by mutableStateOf<IptvOnNow?>(null)

    /** A programme that is not on yet: its channels, Match info, Remind me. */
    var upcoming by mutableStateOf<IptvUpcoming?>(null)

    fun ahead(o: IptvOnNow) {
        upcoming = o.toUpcoming()
    }
}

/** The same menus these titles and programmes have everywhere else in the app. */
@Composable
internal fun SearchMenusHost(
    menus: SearchMenus,
    viewModel: JellytipSearchViewModel,
) {
    menus.library?.let { item -> JellytipLibraryMenuHost(item, onDismiss = { menus.library = null }) }
    menus.title?.let { r -> r.toVodItem()?.let { item -> IptvTileMenu(item, onDismiss = { menus.title = null }) } }
    menus.match?.let { o ->
        o.match?.let { m ->
            JellytipMatchModal(m, onWatch = { ch ->
                menus.match = null
                viewModel.openLive(o, ch)
            }, onDismiss = { menus.match = null })
        }
    }
    menus.live?.let { o ->
        AlternatesMenu(
            o,
            onPick = { ch -> viewModel.openLive(o, ch) },
            onDismiss = { menus.live = null },
            extra = listOfNotNull(matchInfoItem(o.match) { menus.match = o }) + if (o.sport) rememberSportMuteItems(o.league, o.sportName) else emptyList(),
        )
    }
    if (menus.upcoming != null) UpcomingHost(menus)
}

@Composable
private fun UpcomingHost(
    menus: SearchMenus,
    upcoming: JellytipUpcomingSportViewModel = hiltViewModel(),
) {
    // Remind me shows once the reminders route has answered
    LaunchedEffect(Unit) { upcoming.reminders.start() }
    UpcomingOverlays(menus.upcoming, nowSec(), onDismiss = { menus.upcoming = null }, upcoming)
}

/** Not on yet: the upcoming overlay's model (channels, Match info, Remind me keyed on the fixture, else channel + start). */
private fun IptvOnNow.toUpcoming() =
    IptvUpcoming(
        key = match?.id ?: "${channel.id}:$start",
        title = displayTitle,
        league = league ?: match?.league,
        favourite = false,
        start = start,
        stop = stop,
        kind = kind,
        channel = channel,
        alternateChannels = alternates,
        recordable = false,
        recordingId = null,
        art = art,
        sportName = sportName,
        phase = phase,
        startsAt = startsAt,
        matchInfo = match,
    )

private fun SearchResult.toVodItem(): IptvVodItem? =
    iptvId?.let { id ->
        IptvVodItem(
            id = id,
            kind = if (kind == "series") "series" else "movie",
            tmdbId = tmdbId,
            title = title,
            year = year,
            quality = quality,
            poster = poster,
            backdrop = backdrop,
            overview = "",
            rating = rating,
            providerName = null,
            progress = null,
            tech = tech,
            audio = audio,
            libraryId = libraryId,
            sources = sources,
        )
    }
