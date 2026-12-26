package com.github.damontecres.wholphin.jellytip.stage

import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.jellytip.household.Household
import com.github.damontecres.wholphin.jellytip.household.HouseholdSeen
import com.github.damontecres.wholphin.jellytip.iptv.IptvResume
import com.github.damontecres.wholphin.jellytip.iptv.ResumeTile
import org.jellyfin.sdk.model.api.BaseItemKind
import java.time.ZoneId

/** One title in Home's "Continue watching" panel, ready to draw (a missing part is left out). */
data class HomeStageEntry(
    val key: String,
    val title: String,
    /** "S1 E3 · The Salt Shed", "1998" or, for an internet TV film without a year, "Internet TV". */
    val line: String?,
    /** "18m left"; null without a length. */
    val left: String?,
    /** "Ends at 8:18 pm" if started now; null without a length. */
    val endsAt: String?,
    /** 0..1; null without a length. */
    val progress: Float?,
)

/** The words and choices of Home's full-screen stage. Pure (HomeStageRulesTest). */
object HomeStageRules {
    const val PLAY = "play"
    const val DETAILS = "details"
    const val MYLIST = "mylist"
    const val MORE = "more"
    const val TRAILER = "trailer"
    const val MOVIE_NIGHT = "movienight"
    const val SWITCH = "switch"
    private const val ENTRY = "entry:"

    fun entryButton(key: String) = ENTRY + key

    /** The panel entry a remembered button is, else null. */
    fun entryOf(button: String): String? = button.takeIf { it.startsWith(ENTRY) }?.removePrefix(ENTRY)

    /** Where Back lands: the button used last while it is still there, else Play. */
    fun backTo(
        last: String,
        shown: Collection<String>,
    ): String = last.takeIf { it in shown } ?: PLAY

    /** Only what has been started: a "next episode" stays in its row. */
    internal fun inProgress(tiles: List<ResumeTile>): List<ResumeTile> =
        tiles.filter {
            when (it) {
                is ResumeTile.Lib -> (it.item.data.userData?.playbackPositionTicks ?: 0L) > 0
                is ResumeTile.Iptv -> it.r.pos > 0
            }
        }

    internal fun entry(
        tile: ResumeTile,
        nowMs: Long,
        zone: ZoneId,
    ): HomeStageEntry =
        when (tile) {
            is ResumeTile.Lib -> library(tile.item, nowMs, zone)
            is ResumeTile.Iptv -> iptv(tile.r, nowMs, zone)
        }

    /** Jellyfin counts in ticks: 10,000 in a millisecond. */
    private fun library(
        item: BaseItem,
        nowMs: Long,
        zone: ZoneId,
    ): HomeStageEntry {
        val d = item.data
        val episode = item.type == BaseItemKind.EPISODE
        return build(
            key = "lib:" + item.id,
            title = item.title ?: item.name.orEmpty(),
            line = if (episode) episodeLine(d.parentIndexNumber, d.indexNumber, item.name) else d.productionYear?.takeIf { it > 0 }?.toString(),
            posMs = (d.userData?.playbackPositionTicks ?: 0L) / 10_000,
            durMs = (d.runTimeTicks ?: 0L) / 10_000,
            nowMs = nowMs,
            zone = zone,
        )
    }

    /** The companion counts in seconds. */
    private fun iptv(
        r: IptvResume,
        nowMs: Long,
        zone: ZoneId,
    ): HomeStageEntry {
        val episode = r.kind == "episode"
        val series = r.seriesTitle?.takeIf { episode }
        return build(
            key = r.key,
            title = series ?: r.title,
            line = if (episode) episodeLine(r.season, r.episode, r.title.takeIf { it != series }) else if (r.kind == "recording") "Recording" else "Internet TV",
            posMs = (r.pos * 1000).toLong(),
            durMs = (r.dur * 1000).toLong(),
            nowMs = nowMs,
            zone = zone,
        )
    }

    private fun episodeLine(
        season: Int?,
        episode: Int?,
        name: String?,
    ): String? =
        listOfNotNull(if (season != null && episode != null) "S$season E$episode" else null, name?.takeIf { it.isNotBlank() })
            .joinToString(" · ")
            .takeIf { it.isNotEmpty() }

    private fun build(
        key: String,
        title: String,
        line: String?,
        posMs: Long,
        durMs: Long,
        nowMs: Long,
        zone: ZoneId,
    ): HomeStageEntry {
        val leftMs = (durMs - posMs).takeIf { durMs > 0 && it > 0 }
        return HomeStageEntry(
            key = key,
            title = title,
            line = line,
            left = leftMs?.let { left(it) },
            endsAt = JellytipStageRules.endsAt(nowMs, leftMs, zone),
            progress = if (durMs > 0) (posMs.toFloat() / durMs).coerceIn(0f, 1f) else null,
        )
    }

    /** "18m left", "1h 12m left"; a part of a minute counts as one. */
    fun left(ms: Long): String {
        val m = maxOf(1L, (ms + 59_999) / 60_000)
        return if (m >= 60) "${m / 60}h ${m % 60}m left" else "${m}m left"
    }

    /** "Continue watching · 4 in progress"; null [count] = not loaded yet. */
    fun panelLine(count: Int?): String =
        when (count) {
            null -> "Continue watching"
            0 -> "Nothing in progress"
            else -> "Continue watching · $count in progress"
        }

    /**
     * "Ana saw it · Unseen for Bo" for a library film. Without an answer ([seen] null: an older server, not an administrator) or
     * for a series there is no line. The person's own mark is said only when it is known; internet TV views are not in that
     * data, so of an internet TV film only what others saw is said.
     */
    fun seenLine(
        seen: HouseholdSeen?,
        meId: String?,
        meName: String?,
        pick: JellytipStagePick,
    ): String? {
        seen ?: return null
        val item = pick.item
        if (item != null) {
            if (item.type != BaseItemKind.MOVIE) return null
            val id = item.id.toString()
            val tmdb = item.data.providerIds?.entries?.firstOrNull { it.key.equals("Tmdb", ignoreCase = true) }?.value?.toIntOrNull()
            val mine = meId?.let { seen.saw(Household.hex(it), id, tmdb) }
            return Household.line(seen.others(meId, id, tmdb), meName.takeIf { mine != null }, item.played || mine == true)
        }
        val v = pick.iptv?.takeIf { it.kind == "movie" } ?: return null
        return Household.line(seen.others(meId, null, v.tmdbId), null, false)
    }

    /**
     * The entries to draw. A fresh list waits while focus is on an entry it no longer has ([held]), so a title never vanishes
     * under the remote; it is taken as soon as focus moves on.
     */
    fun <T> keep(
        shown: List<T>,
        latest: List<T>,
        held: String?,
        key: (T) -> String,
    ): List<T> = if (held != null && shown.any { key(it) == held } && latest.none { key(it) == held }) shown else latest
}
