package com.github.damontecres.wholphin.jellytip.channels

import com.github.damontecres.wholphin.jellytip.iptv.NextEpisodeLoader
import com.github.damontecres.wholphin.ui.nav.Destination
import org.jellyfin.sdk.model.api.BaseItemKind
import java.util.UUID

/**
 * The next episode after a title My Channels showed. The rule of the library player: what follows by itself on a channel is
 * still the channel, so it starts at 0:00 and saves nothing; one the person picks (OK on the card, Next, skip credits) is
 * theirs from then on, at their own saved place.
 */
object ChannelNext {
    /** How a player says the next one started by itself (the countdown at an episode's end). */
    const val BY_ITSELF = "auto"

    fun stays(
        onChannel: Boolean,
        how: String,
    ): Boolean = onChannel && how == BY_ITSELF && how.isEmpty()

    fun iptv(
        up: NextEpisodeLoader.UpNext,
        ms: Long,
        unsure: Boolean = false,
        channel: Boolean = false,
    ) = Destination.JellytipIptvPlay(
        title = up.label,
        seriesId = up.iptvSeriesId,
        episodeId = up.ep.id,
        resumeMs = if (channel) 0L else ms,
        placeUnsure = unsure && !channel,
        channel = channel,
    )

    fun library(
        id: UUID,
        up: NextEpisodeLoader.UpNext,
        channel: Boolean,
    ) = if (channel) Destination.Playback(id, 0L, channel = true) else Destination.Playback(id, up.ep.resumeMs, placeOf = BaseItemKind.EPISODE)
}
