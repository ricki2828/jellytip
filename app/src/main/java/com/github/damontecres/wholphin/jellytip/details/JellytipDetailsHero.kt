package com.github.damontecres.wholphin.jellytip.details

import androidx.compose.ui.text.AnnotatedString
import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.jellytip.JellytipExtras
import com.github.damontecres.wholphin.jellytip.cards.JellytipPageLabels
import com.github.damontecres.wholphin.jellytip.iptv.IptvVodDetail
import com.github.damontecres.wholphin.jellytip.scoreLine
import org.jellyfin.sdk.model.api.MediaStreamType
import org.jellyfin.sdk.model.api.PersonKind
import java.util.Locale
import java.util.UUID

/**
 * Everything the bottom-left text block of a details page draws, with no source (BaseItem, IPTV item) in it.
 * Build one with [heroOf] (library item) or [buildDetailsHero] (plain inputs), draw it with `JellytipDetailsBlockContent`.
 */
data class JellytipDetailsHero(
    /** Typeset when there is no [logoUrl] (or the logo fails / is tall and narrow). */
    val title: String?,
    val logoUrl: String? = null,
    /** Item ids the companion's per-item logo style is looked up by (own id, then series / logo owner). */
    val logoStyleIds: List<UUID> = emptyList(),
    /** Bold quiet line under the title ("Double feature with ..."). */
    val subtitle: String? = null,
    /** Quiet line under the subtitle ("3 seasons  ·  Next: S2 E4"). Library film leaves it null. */
    val statusLine: String? = null,
    /** "2019  ·  15  ·  2h 4m  ·  4K  ·  Drama, Thriller"; empty when nothing is known. */
    val infoText: String = "",
    /** A sentence that is read whole (why the page has nothing to show), so it wraps; the lines above are cut at one. */
    val note: String? = null,
    /** Quiet badges drawn after the info text: the picture size, or "Language unknown". Never a codec or where it plays from. */
    val badges: List<String> = emptyList(),
    /** "Directed by X  ·  Country" */
    val dimLine: String? = null,
    /** Admin-only "Requested by ..." line. */
    val audienceLine: String? = null,
    val overview: String? = null,
    /** "IMDb 8.1  ·  RT 95% ..." with its marks, ready to draw. */
    val scores: AnnotatedString? = null,
)

private const val SEP = "  ·  "

/**
 * Pure (unit tested): what `JellytipDetailsBlock` computed inline before the hero model existed - same strings, same
 * order, same conditions.
 *
 * @param premium full premium format names ("4K", "Dolby Vision", ...) from the companion; a "4K" file badge is dropped when it is in here
 * @param directedBy "Directed by %s" in the current language
 */
fun buildDetailsHero(
    title: String?,
    logoUrl: String? = null,
    logoStyleIds: List<UUID> = emptyList(),
    subtitle: String? = null,
    statusLine: String? = null,
    productionYear: Int? = null,
    officialRating: String? = null,
    runTimeTicks: Long? = null,
    /** An episode's length in the episode tiles' words; null = [runTimeTicks] in the film words. */
    episodeLength: String? = null,
    premium: List<String> = emptyList(),
    genres: List<String>? = null,
    fileBadges: List<String> = emptyList(),
    directors: List<String> = emptyList(),
    country: String? = null,
    directedBy: (String) -> String = { "Directed by $it" },
    audienceLine: String? = null,
    overview: String? = null,
    scores: AnnotatedString? = null,
): JellytipDetailsHero {
    val info =
        listOfNotNull(
            productionYear?.toString(),
            officialRating,
            episodeLength ?: runtimeText(runTimeTicks),
            premium.joinToString(SEP).takeIf { it.isNotEmpty() },
            genres?.take(3)?.joinToString(", ")?.takeIf { it.isNotBlank() },
        ).joinToString(SEP)
    val director = directors.filter { it.isNotBlank() }.joinToString(", ").takeIf { it.isNotBlank() }
    val dim = listOfNotNull(director?.let(directedBy), country).joinToString(SEP)
    return JellytipDetailsHero(
        title = title,
        logoUrl = logoUrl,
        logoStyleIds = logoStyleIds,
        subtitle = subtitle,
        statusLine = statusLine,
        infoText = info,
        badges = fileBadges.filterNot { JellytipPageLabels.isSize(it) && premium.any(JellytipPageLabels::isSize) },
        dimLine = dim.takeIf { it.isNotEmpty() },
        audienceLine = audienceLine,
        overview = overview?.takeIf { it.isNotBlank() },
        scores = scores,
    )
}

/** The library item adapter over [buildDetailsHero]. */
fun heroOf(
    item: BaseItem,
    extras: JellytipExtras?,
    premium: List<String>,
    directedBy: (String) -> String,
    logoUrl: String?,
    subtitle: String? = null,
    statusLine: String? = null,
    audienceLine: String? = null,
): JellytipDetailsHero {
    val dto = item.data
    return buildDetailsHero(
        title = item.title,
        logoUrl = logoUrl,
        logoStyleIds = listOfNotNull(item.id, dto.seriesId, dto.parentLogoItemId),
        subtitle = subtitle,
        statusLine = statusLine,
        productionYear = dto.productionYear,
        officialRating = dto.officialRating,
        runTimeTicks = dto.runTimeTicks,
        episodeLength = com.github.damontecres.wholphin.jellytip.cards.JellytipEpisodeLength.of(item),
        premium = premium,
        genres = dto.genres,
        fileBadges = fileBadges(item),
        directors =
            dto.people
                ?.filter { it.type == PersonKind.DIRECTOR && !it.name.isNullOrBlank() }
                ?.map { it.name!! }
                .orEmpty(),
        country = dto.productionLocations?.firstOrNull(),
        directedBy = directedBy,
        audienceLine = audienceLine,
        overview = dto.overview,
        scores = scoreLine(extras),
    )
}

/** "TMDB 7.4": the one score an IPTV title has. */
fun iptvScoreText(rating: Double?): String? = rating?.takeIf { it > 0 }?.let { String.format(Locale.US, "TMDB %.1f", it) }

/**
 * The IPTV title adapter over [buildDetailsHero]: the same hero as a library page, drawn from what IPTV knows.
 *
 *  - info line: year, runtime (films only; a series says its seasons on the status line), the kept words of its quality
 *    tokens and premium formats ([JellytipPageLabels.words]), up to 3 genres - the library's order and separators
 *  - "Language unknown" is the only badge (neither IPTV nor the provider is named in the hero)
 *  - dim line: "Directed by X" (no cast text); score line: the single TMDB rating as plain text
 *  - [statusLine]: a series' "3 seasons  ·  Next: S2 E4" (built by the caller from [resolveIptvSeriesPlay])
 */
fun iptvHeroOf(
    d: IptvVodDetail,
    fallbackTitle: String,
    statusLine: String? = null,
    directedBy: (String) -> String = { "Directed by $it" },
): JellytipDetailsHero {
    val item = d.item
    return buildDetailsHero(
        title = item.title.ifBlank { fallbackTitle },
        logoUrl = d.logo,
        logoStyleIds = emptyList(),
        statusLine = statusLine,
        productionYear = item.year,
        runTimeTicks = if (item.isSeries) null else d.runtimeMin?.let { it * 600_000_000L },
        premium = JellytipPageLabels.words(item.quality, item.tech),
        genres = d.genres.ifEmpty { listOfNotNull(d.genre) },
        fileBadges = if (item.langUnknown) listOf("Language unknown") else emptyList(),
        directors = listOfNotNull(d.director),
        directedBy = directedBy,
        overview = item.overview,
        scores = iptvScoreText(item.rating)?.let { AnnotatedString(it) },
    )
}

internal fun runtimeText(ticks: Long?): String? {
    if (ticks == null || ticks <= 0) return null
    val minutes = (ticks / 600_000_000L).toInt()
    if (minutes <= 0) return null
    return if (minutes >= 60) "${minutes / 60}h ${minutes % 60}m" else "${minutes}m"
}

/** The picture size of the first media source, e.g. ["1080p"] (its codecs stay in Media information); empty when unknown. */
internal fun fileBadges(item: BaseItem): List<String> =
    listOfNotNull(
        item.data.mediaSources
            ?.firstOrNull()
            ?.mediaStreams
            ?.firstOrNull { it.type == MediaStreamType.VIDEO }
            ?.let { JellytipPageLabels.size(it.width, it.height) },
    )
