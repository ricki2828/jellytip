package com.github.damontecres.wholphin.jellytip.channels

import com.github.damontecres.wholphin.jellytip.JellytipClock
import com.github.damontecres.wholphin.jellytip.stage.JellytipStageRules
import java.time.ZoneId

/** The person's own mark of a library title, from Jellyfin. */
data class ChannelMark(
    val played: Boolean,
    val resumeMs: Long,
)

/** A channel's saved place with the title it is in, as long as the channel still has that title. */
data class SavedPlace(
    val item: ChanItem,
    val posMs: Long,
) {
    val runMs: Long get() = Channels.seconds(item) * 1000

    /** 0..1 on the title's own bar. */
    val fraction: Float get() = if (runMs > 0) (posMs.toFloat() / runMs).coerceIn(0f, 1f) else 0f
}

/** The words and choices of the My Channels guide. Pure (tested). */
object ChannelGuide {
    /** The current title and the three after it. */
    const val SLOTS = 4

    /** The place when its title is still one of the channel's; a title that left the library or the provider can't be resumed. */
    fun saved(
        place: ChannelPlace?,
        pool: List<ChanItem>,
    ): SavedPlace? {
        place ?: return null
        val item = pool.firstOrNull { it.id == place.itemId } ?: return null
        val s = SavedPlace(item, place.posMs)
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

    /** "Resume · 1h 12m left", "Seen", "Unseen"; null = not known (internet TV titles, or not read yet). */
    fun mark(
        item: ChanItem,
        mark: ChannelMark?,
    ): String? {
        mark ?: return null
        val run = Channels.seconds(item) * 1000
        return when {
            mark.resumeMs >= 60_000L -> listOfNotNull("Resume", if (run > mark.resumeMs) "${length(run - mark.resumeMs)} left" else null).joinToString(" · ")
            mark.played -> "Seen"
            else -> "Unseen"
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
