package com.github.damontecres.wholphin.jellytip.channels

import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.jellytip.JellytipClock
import com.github.damontecres.wholphin.jellytip.stage.JellytipStageRules
import org.jellyfin.sdk.model.api.BaseItemKind
import java.time.ZoneId

/** The person's own mark of a library title, from Jellyfin. */
data class ChannelMark(
    val played: Boolean,
    val resumeMs: Long,
)

/** A channel's saved place with the title it is in. */
data class SavedPlace(
    val item: ChanItem,
    val posMs: Long,
    /** The length the player measured; 0 = the schedule's own. */
    val playedMs: Long = 0,
) {
    val runMs: Long get() = if (playedMs > 0) playedMs else Channels.seconds(item) * 1000

    /** 0..1 on the title's own bar. */
    val fraction: Float get() = if (runMs > 0) (posMs.toFloat() / runMs).coerceIn(0f, 1f) else 0f
}

/** The words and choices of the My Channels guide. Pure (tested). */
object ChannelGuide {
    /** The current title and the three after it. */
    const val SLOTS = 4

    /** A library title as a channel keeps it. */
    fun itemOf(b: BaseItem): ChanItem =
        ChanItem(
            id = b.id.toString().replace("-", ""),
            name = b.data.name.orEmpty(),
            type = if (b.type == BaseItemKind.EPISODE) "Episode" else "Movie",
            seriesName = b.data.seriesName,
            season = b.data.parentIndexNumber.takeIf { b.type == BaseItemKind.EPISODE },
            episode = b.data.indexNumber.takeIf { b.type == BaseItemKind.EPISODE },
            year = b.data.productionYear,
            runTimeTicks = b.data.runTimeTicks,
        )

    /** The place in the channel's own title, or in the title as its player knew it; null when nothing says what it was. */
    fun saved(
        place: ChannelPlace?,
        pool: List<ChanItem>,
    ): SavedPlace? {
        place ?: return null
        val item = pool.firstOrNull { it.id == place.itemId } ?: place.item ?: return null
        val s = SavedPlace(item, place.posMs, place.runMs)
        return s.takeIf { it.runMs <= 0 || it.posMs < it.runMs }
    }

    /** Resume: the saved title at its place, then what the channel has next that is not the same title. */
    fun resumeTarget(
        saved: SavedPlace,
        slots: List<Slot>,
    ): Target = Channels.targetFor(saved.item, saved.posMs / 1000, slots.map { it.item }.firstOrNull { it.id != saved.item.id })

    fun length(ms: Long): String = JellytipStageRules.runtime((ms.coerceAtLeast(0) / 60_000L).toInt().coerceAtLeast(1))!!

    fun left(
        slot: Slot,
        nowMs: Long,
    ): String = if (slot.endMs - nowMs < 60_000L) "Ending" else "${length(slot.endMs - nowMs)} left"

    fun progress(
        slot: Slot,
        nowMs: Long,
    ): Float = ((nowMs - slot.startMs).toFloat() / (slot.endMs - slot.startMs).coerceAtLeast(1)).coerceIn(0f, 1f)

    fun span(
        slot: Slot,
        zone: ZoneId,
    ): String = "${JellytipClock.ofMs(slot.startMs, zone)} to ${JellytipClock.ofMs(slot.endMs, zone)}"

    /** "1996 · 1h 48m" for a film; an episode's own line already has its length. */
    fun facts(item: ChanItem): String {
        val sub = Channels.itemSub(item)
        val film = item.type != "Episode" && item.seriesName == null
        val run = Channels.seconds(item) * 1000
        return listOfNotNull(sub.takeIf { it.isNotEmpty() }, if (film && run > 0) length(run) else null).joinToString(" · ")
    }

    /** "22m in · 1h 26m left"; with the title's name in front when the channel is showing something else now. */
    fun savedLine(
        saved: SavedPlace,
        onNow: ChanItem?,
    ): String =
        listOfNotNull(
            Channels.itemTitle(saved.item).takeIf { saved.item.id != onNow?.id },
            "${length(saved.posMs)} in",
            if (saved.runMs > 0) "${length(saved.runMs - saved.posMs)} left" else null,
        ).joinToString(" · ")

    /** "Resume · 1h 12m left", "Seen"; null = nothing to say. Never "Unseen": the mark does not know of internet TV views. */
    fun mark(
        item: ChanItem,
        mark: ChannelMark?,
    ): String? {
        mark ?: return null
        val run = Channels.seconds(item) * 1000
        return when {
            mark.resumeMs >= 60_000L -> listOfNotNull("Resume", if (run > mark.resumeMs) "${length(run - mark.resumeMs)} left" else null).joinToString(" · ")
            mark.played -> "Seen"
            else -> null
        }
    }

    /** "Next 3 films · Until 2:18 am". */
    fun comingUp(
        next: List<Slot>,
        type: ChanType,
        zone: ZoneId,
    ): String {
        val what = if (type == ChanType.EPISODE) "episode" else "film"
        val n = if (next.size == 1) "Next $what" else "Next ${next.size} ${what}s"
        return listOfNotNull(n, next.lastOrNull()?.let { "Until ${JellytipClock.ofMs(it.endMs, zone)}" }).joinToString(" · ")
    }
}
