package com.github.damontecres.wholphin.jellytip.channels

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/*
 * Where a person was on each of My Channels (design "channels", 26-Dec). A channel play never writes the person's own place in
 * a title, so this is a second, separate place: one per person and channel, on this TV only. An external player reports none.
 */

/**
 * [itemId] is the schedule's id (dashless hex, or an IPTV id). [item] is the title as its player knew it: a channel plays more
 * than its own sample (a show goes on to its own next episode), and the place must still be shown and resumed then.
 */
data class ChannelPlace(
    val itemId: String,
    val posMs: Long,
    /** The length the player measured, ms; 0 = not known. */
    val runMs: Long = 0,
    val item: ChanItem? = null,
)

/** The rules, without Android (tested). One title per channel: the last one watched there. */
class ChannelPlaceBook(
    private val read: (String) -> String?,
    private val write: (String, String?) -> Unit,
    private val clock: () -> Long,
) {
    private class Tuned(
        val user: String,
        val channel: String,
        val item: String,
        val atMs: Long,
        /** The title of the play before: its player may still report once while this one opens. */
        val late: String?,
    )

    private var tuned: Tuned? = null

    private fun key(
        user: String,
        channel: String,
    ) = "$user|$channel"

    @Synchronized
    fun tune(
        user: String,
        channel: String,
        itemId: String,
    ) {
        tuned = Tuned(user, channel, itemId, clock(), late = tuned?.item?.takeIf { it != itemId })
    }

    /**
     * A player reports where a channel play is. Kept once the title has been on for [MIN_WATCH_MS] (a short look at the
     * channel does not lose the older place); at its end the place goes. True when something changed.
     */
    @Synchronized
    fun note(
        itemId: String,
        posMs: Long,
        runMs: Long,
        item: ChanItem? = null,
    ): Boolean {
        var t = tuned ?: return false
        if (itemId != t.item) {
            // Only just after the change: the channel can go on to that very title later
            if (itemId == t.late && clock() - t.atMs < MIN_WATCH_MS) return false
            // The channel went on to its next title by itself
            t = Tuned(t.user, t.channel, itemId, clock(), late = t.item)
            tuned = t
        }
        val key = key(t.user, t.channel)
        if (runMs > 0 && posMs >= runMs - minOf(END_MS, runMs / 20)) {
            if (parse(read(key))?.itemId != itemId) return false
            write(key, null)
            return true
        }
        if (clock() - t.atMs < MIN_WATCH_MS || posMs < MIN_WATCH_MS) return false
        write(key, text(ChannelPlace(itemId, posMs, runMs.coerceAtLeast(0), item)))
        return true
    }

    @Synchronized
    fun of(
        user: String,
        channel: String,
    ): ChannelPlace? = parse(read(key(user, channel)))

    private fun parse(s: String?): ChannelPlace? {
        val pos = s?.substringBefore('|', "")?.toLongOrNull()?.takeIf { it > 0 } ?: return null
        val f = s.substringAfter('|').split(SEP)
        val id = f[0].takeIf { it.isNotEmpty() } ?: return null

        fun at(i: Int): String? = f.getOrNull(i)?.takeIf { it.isNotEmpty() }
        val run = at(1)?.toLongOrNull() ?: 0L
        val item =
            at(2)?.let { name ->
                ChanItem(
                    id = id,
                    name = name,
                    type = at(3),
                    seriesName = at(4),
                    seriesId = at(5),
                    season = at(6)?.toIntOrNull(),
                    episode = at(7)?.toIntOrNull(),
                    year = at(8)?.toIntOrNull(),
                    runTimeTicks = run * TICKS_PER_MS,
                )
            }
        return ChannelPlace(id, pos, run, item)
    }

    private fun text(p: ChannelPlace): String {
        val i = p.item
        val fields = listOf(p.itemId, p.runMs, i?.name, i?.type, i?.seriesName, i?.seriesId, i?.season, i?.episode, i?.year)
        return "${p.posMs}|" + fields.joinToString(SEP) { it?.toString().orEmpty().replace(SEP, " ") }
    }

    companion object {
        const val MIN_WATCH_MS = 60_000L
        const val END_MS = 5 * 60_000L
        private const val SEP = "\u001F"
        private const val TICKS_PER_MS = 10_000L
    }
}

/** The app's one [ChannelPlaceBook]; both players report here. */
object JellytipChannelPlaces {
    private var prefs: android.content.SharedPreferences? = null
    private val memory = java.util.concurrent.ConcurrentHashMap<String, String>()

    private val book =
        ChannelPlaceBook(
            read = { k -> prefs?.getString(k, null) ?: memory[k] },
            write = { k, v ->
                val p = prefs
                when {
                    p != null -> p.edit { if (v == null) remove(k) else putString(k, v) }
                    v == null -> memory.remove(k)
                    else -> memory[k] = v
                }
            },
            clock = { android.os.SystemClock.elapsedRealtime() },
        )

    private val _version = MutableStateFlow(0)

    /** Goes up with every change: the guide reads the places again. */
    val version: StateFlow<Int> = _version

    fun open(context: Context) {
        prefs = context.getSharedPreferences("jellytip_channel_places", Context.MODE_PRIVATE)
    }

    fun tune(
        user: String,
        channel: String,
        itemId: String,
    ) = book.tune(user, channel, itemId)

    fun note(
        itemId: String,
        posMs: Long,
        runMs: Long,
        item: ChanItem? = null,
    ) {
        if (book.note(itemId, posMs, runMs, item)) _version.value++
    }

    fun of(
        user: String,
        channel: String,
    ): ChannelPlace? = book.of(user, channel)
}
