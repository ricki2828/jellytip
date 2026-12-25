package com.github.damontecres.wholphin.jellytip.cards

import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.jellytip.iptv.IptvEpisode
import org.jellyfin.sdk.model.api.BaseItemKind
import kotlin.math.roundToInt

/**
 * How long an episode is, in the words every episode tile, row and page uses (web lib/epLength.ts): "42 min", "1h 5m".
 * One rule, so an unknown length (missing, zero, a stub under half a minute) says nothing anywhere, never "0 min". Pure.
 */
object JellytipEpisodeLength {
    private const val TICKS_PER_SEC = 10_000_000.0

    /** Seconds -> "42 min" / "1h 5m" / "2h"; null when the length is not known. */
    fun text(seconds: Double?): String? {
        if (seconds == null || seconds.isNaN() || seconds.isInfinite()) return null
        val m = (seconds / 60.0).roundToInt()
        return when {
            m <= 0 -> null
            m < 60 -> "$m min"
            m % 60 == 0 -> "${m / 60}h"
            else -> "${m / 60}h ${m % 60}m"
        }
    }

    fun ofTicks(ticks: Long?): String? = text(ticks?.let { it / TICKS_PER_SEC })

    /** A library episode's length; null for anything that is not an episode (films keep their own info line). */
    fun of(item: BaseItem?): String? = item?.takeIf { it.type == BaseItemKind.EPISODE }?.let { ofTicks(it.data.runTimeTicks) }

    /** An IPTV episode's length: the provider's, else the one the player measured when it was watched. */
    fun of(e: IptvEpisode): String? = text(e.runtimeMin?.let { it * 60.0 }) ?: text(e.progress?.durationSecs)

    /** "S1:E2 - Pilot" + "42 min" = "S1:E2 - Pilot · 42 min"; whichever part is missing is left out. */
    fun join(
        text: String?,
        length: String?,
    ): String? = listOfNotNull(text?.takeIf { it.isNotBlank() }, length).joinToString(" · ").ifBlank { null }

    /** Continue Watching / Next Up tiles: "E5" + "42 min" = "E5 · 42 min" in the corner; the line below has no room beside a logo. */
    fun corner(
        cornerText: String?,
        length: String?,
    ): String? = join(cornerText, length)

    /** Under a tile: the length first, because the line is cut at its end and may be a whole description. */
    fun under(
        item: BaseItem?,
        subtitle: String?,
    ): String = listOfNotNull(of(item), subtitle?.takeIf { it.isNotBlank() }).joinToString(" · ")
}
