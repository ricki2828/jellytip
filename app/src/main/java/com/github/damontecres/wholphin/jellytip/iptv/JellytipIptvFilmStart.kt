package com.github.damontecres.wholphin.jellytip.iptv

import com.github.damontecres.wholphin.jellytip.JellytipApi
import com.github.damontecres.wholphin.jellytip.debug.JellytipNavGate
import com.github.damontecres.wholphin.jellytip.debug.JellytipTrace
import com.github.damontecres.wholphin.services.NavigationManager
import com.github.damontecres.wholphin.ui.nav.Destination
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.net.URLEncoder

/**
 * Play for an IPTV film copy or episode whose saved place this screen does not know (a chat card, the library film's menu,
 * another copy than the one shown, a journey's step, a series tile). The player saves its position over the saved place every
 * 30 s, so starting at 0:00 without asking loses it: the place is read first, and when it can't be read nothing plays.
 */
internal object IptvFilmStart {
    /** For a page that stays when the place can't be read. */
    const val UNREADABLE = "Couldn't check where you stopped. Try again."

    /** Longest wait for the saved place after OK. */
    const val WAIT_MS = 3_000L

    /** The saved place of one copy, ms; 0 = none worth resuming. A null instead of this = it could not be read. */
    data class Place(
        val ms: Long,
    )

    /** Replaced in tests. */
    internal var read: suspend (id: String, episodeId: String?) -> Place? = { id, ep -> ask(id, ep) { JellytipApi.shared?.userCall(it, timeoutMs = WAIT_MS) } }

    // Outlives the menu (it closes on the click)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null

    /** [id] = the film copy, or the series of [episodeId]. */
    internal suspend fun ask(
        id: String,
        episodeId: String?,
        get: suspend (String) -> Pair<Int, String>?,
    ): Place? {
        val (code, body) = get("v1/iptv/vod/${URLEncoder.encode(id, "UTF-8")}") ?: return null
        return parse(code, body, episodeId)
    }

    /** The place, or null when it can't be read in time. */
    suspend fun placeOf(
        id: String,
        episodeId: String? = null,
    ): Place? =
        try {
            withTimeoutOrNull(WAIT_MS) { read(id, episodeId) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }

    /** The title's own answer. The server always sends `progress` (null = never played): without it nothing is known. */
    fun parse(
        code: Int,
        body: String,
        episodeId: String? = null,
    ): Place? {
        if (code != 200) return null
        return runCatching {
            val o = JSONObject(body).let { if (episodeId == null) it else episode(it, episodeId) ?: return null }
            when {
                !o.has("progress") -> null
                o.isNull("progress") -> Place(0L)
                else -> IptvVodParse.progress(o.getJSONObject("progress"))?.let { p -> Place(if (p.resumable) (p.positionSecs * 1000).toLong() else 0L) }
            }
        }.getOrNull()
    }

    private fun episode(
        o: JSONObject,
        id: String,
    ): JSONObject? {
        val seasons = o.optJSONArray("seasons") ?: return null
        for (i in 0 until seasons.length()) {
            val eps = seasons.optJSONObject(i)?.optJSONArray("episodes") ?: continue
            for (j in 0 until eps.length()) eps.optJSONObject(j)?.takeIf { it.optString("id") == id }?.let { return it }
        }
        return null
    }

    /**
     * Read [copyId]'s place, then [go] to the player. [shownMs] = the place the screen shows for the copy it stands on: the
     * film starts at the further of the two, so neither is moved back. [unreadable] runs instead when the place can't be read.
     */
    fun play(
        title: String,
        copyId: String,
        shownMs: Long = 0L,
        go: (Destination) -> Unit,
        unreadable: () -> Unit = { go(Destination.JellytipIptvDetails(id = copyId, title = title, pick = true)) },
    ) = start("vod $copyId", { placeOf(copyId) }, unreadable) { place ->
        JellytipTrace.log("iptv", "saved place=${place.ms} shown=$shownMs")
        go(Destination.JellytipIptvPlay(title = title, vodId = copyId, resumeMs = maxOf(shownMs, place.ms)))
    }

    /** The same for one episode. [unreadable] runs when its place can't be read: the series' page opens, unless said otherwise. */
    fun playEpisode(
        title: String,
        seriesId: String,
        episodeId: String,
        go: (Destination) -> Unit,
        unreadable: () -> Unit = { go(Destination.JellytipIptvDetails(id = seriesId, title = title, pick = true)) },
    ) = start("episode $episodeId", { placeOf(seriesId, episodeId) }, unreadable) { place ->
        go(Destination.JellytipIptvPlay(title = title, seriesId = seriesId, episodeId = episodeId, resumeMs = place.ms))
    }

    /** True while the same person is still on the page they pressed Play on. */
    fun stillHere(): () -> Boolean {
        val from = NavigationManager.shared?.backStack?.lastOrNull()
        val user = JellytipApi.shared?.currentUserKey()
        return { NavigationManager.shared?.backStack?.lastOrNull() == from && JellytipApi.shared?.currentUserKey() == user }
    }

    private fun start(
        what: String,
        ask: suspend () -> Place?,
        unreadable: () -> Unit,
        play: (Place) -> Unit,
    ) {
        val here = stillHere()
        job?.cancel()
        job =
            scope.launch {
                val place = ask()
                // The person went somewhere else meanwhile: a film must not start over that
                if (!here()) return@launch
                if (place == null) JellytipTrace.log("iptv", "play $what: saved place not readable")
                // The gate's window (a jump into a player needs a recent OK) starts at the navigation, not before the wait
                JellytipNavGate.markOk()
                if (place == null) unreadable() else play(place)
            }
    }
}
