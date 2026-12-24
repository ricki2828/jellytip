package com.github.damontecres.wholphin.jellytip.playback

import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.jellytip.iptv.IptvFilmStart
import com.github.damontecres.wholphin.jellytip.iptv.NextEpisodeLoader
import com.github.damontecres.wholphin.jellytip.kids.JellytipKids
import com.github.damontecres.wholphin.services.NavigationManager
import com.github.damontecres.wholphin.ui.nav.Destination
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.userLibraryApi
import org.jellyfin.sdk.model.api.BaseItemKind
import java.util.UUID

/**
 * Where a title starts: at its saved place, however it is started, except "Play from start". The player saves its position over
 * the saved place, so starting at 0:00 without knowing it loses it. The place is Jellyfin's own (0 for a watched or almost
 * finished title), the one the normal Play button uses, asked for at that moment and never taken from an older list.
 */
internal object JellytipStartPlace {
    /** Play all and Shuffle use saved places too. False = every title of such a list starts at 0:00, as before. */
    const val LISTS_RESUME = true

    /** Longest wait for a place after Next / Previous; the title on screen plays on meanwhile. */
    const val WAIT_MS = 2_000L

    /** Longest that presses are ignored for a title that is loaded and doesn't start to play. */
    const val WAIT_FOR_PICTURE_MS = 5_000L
    const val READ_WHEN_LEFT_MS = 60_000L
    const val READ_EVERY_MS = 15_000L

    /** Kids profiles stay as they were. */
    fun follows(destination: Destination): Boolean = !JellytipKids.active && (LISTS_RESUME || destination !is Destination.PlaybackList)

    /** Where the first title of [destination] starts; [first] was just read from the server. */
    fun firstMs(
        destination: Destination,
        first: BaseItem,
    ): Long =
        when (destination) {
            is Destination.Playback -> if (destination.placeOf != null && follows(destination)) first.resumeMs else destination.positionMs
            else -> if (follows(destination)) first.resumeMs else 0L
        }

    /** The first title came from a list the server sent without places: ask for the title's own. */
    fun mustAsk(
        destination: Destination,
        first: BaseItem,
    ): Boolean = follows(destination) && first.data.userData == null && (destination as? Destination.Playback)?.let { it.placeOf != null && it.itemId != first.id } != false

    /** A library title's place, ms; 0 = none; null = it can't be read in time. */
    suspend fun read(
        api: ApiClient,
        id: UUID,
    ): Long? =
        try {
            withTimeoutOrNull(WAIT_MS) { BaseItem(api.userLibraryApi.getItem(id).content).resumeMs }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }

    /** An IPTV next episode's place; null = it can't be read in time. */
    suspend fun read(up: NextEpisodeLoader.UpNext): Long? {
        val series = up.iptvSeriesId ?: return null
        return withTimeoutOrNull(WAIT_MS) { IptvFilmStart.placeOf(series, up.ep.id)?.ms }
    }

    fun keyOf(up: NextEpisodeLoader.UpNext): String = "iptv ${up.ep.id}"

    /** Only a title that has a page of its own can open it when its place can't be read. */
    fun pageKind(type: BaseItemKind): BaseItemKind? =
        type.takeIf {
            it == BaseItemKind.MOVIE || it == BaseItemKind.EPISODE || it == BaseItemKind.SERIES || it == BaseItemKind.SEASON ||
                it == BaseItemKind.VIDEO || it == BaseItemKind.MUSIC_VIDEO || it == BaseItemKind.BOX_SET || it == BaseItemKind.PLAYLIST
        }

    /**
     * The title could not be read, so neither could its place: nothing plays, and its page takes the player's place.
     * False = this start never asked for a saved place (the player shows its error, as before).
     */
    fun openPageInstead(
        nav: NavigationManager,
        destination: Destination,
    ): Boolean {
        val d = destination as? Destination.Playback ?: return false
        val kind = d.placeOf?.takeIf { follows(d) } ?: return false
        if (nav.backStack.lastOrNull() != d) return true // he has left already
        val under = nav.backStack.getOrNull(nav.backStack.lastIndex - 1) as? Destination.MediaItem
        if (under != null && (under.itemId == d.itemId || under.openAt?.episodeId == d.itemId)) {
            nav.goBack()
        } else {
            nav.replaceTop(Destination.MediaItem(itemId = d.itemId, type = kind))
        }
        return true
    }

    /**
     * Runs on a player's page: in the last minute the next title's place is read, and again every 15 s, so it starts without a
     * wait and at the newest place.
     *
     * @param next the next title's key and how to read its place; null = none
     * @param leftMs what is left of this title; null = not known
     */
    suspend fun keepReady(
        ready: JellytipReadyPlace,
        next: () -> Pair<String, suspend () -> Long?>?,
        leftMs: () -> Long?,
    ) {
        while (true) {
            val left = leftMs()
            if (left != null && left <= READ_WHEN_LEFT_MS) {
                next()?.let { (key, read) -> ready.keep(key, read) }
            }
            delay(READ_EVERY_MS)
        }
    }
}

/** One title's place, read ahead. Not used once it is older than [FOR_MS]: he may have watched on elsewhere since. */
internal class JellytipReadyPlace(
    private val clock: () -> Long = { android.os.SystemClock.elapsedRealtime() },
) {
    private data class Known(
        val key: String,
        val ms: Long,
        val askedAt: Long,
    )

    @Volatile
    private var known: Known? = null

    @Volatile
    private var used = 0

    suspend fun keep(
        key: String,
        read: suspend () -> Long?,
    ) {
        val at = clock()
        val before = used
        // An answer that was on its way while a place was used is from before that title played
        read()?.let { if (used == before) known = Known(key, it, at) }
    }

    /** Good for one start: once the title plays, its place moves on. */
    fun take(key: String): Long? {
        val ms = known?.takeIf { it.key == key && clock() - it.askedAt <= FOR_MS }?.ms
        used++
        known = null
        return ms
    }

    companion object {
        const val FOR_MS = 20_000L
    }
}

/**
 * A title that had to start without its saved place being known: nothing is reported (Jellyfin would save over the place, and a
 * start report alone clears the watched mark) until the place is known and playback has reached it. No place = from then on.
 */
internal class JellytipSaveHold(
    private val ask: suspend () -> Long?,
) {
    @Volatile
    private var placeMs: Long? = null

    @Volatile
    var open = false
        private set

    /** True when what plays at [positionMs] may be saved. Asks again while the place is not known. */
    suspend fun mayWrite(positionMs: Long): Boolean {
        if (open) return true
        val place = placeMs ?: ask()?.also { placeMs = it } ?: return false
        if (positionMs >= place) open = true
        return open
    }
}
