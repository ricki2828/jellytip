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
 * Play for an IPTV film copy whose saved place this screen does not know (a chat card, the library film's menu, another copy
 * than the one shown). The player saves its position over the copy's saved place every 30 s, so starting at 0:00 without
 * asking loses it: the place is read first, and when it can't be read nothing plays.
 */
internal object IptvFilmStart {
    /** Longest wait for the saved place after OK. */
    const val WAIT_MS = 3_000L

    /** The saved place of one copy, ms; 0 = none worth resuming. A null instead of this = it could not be read. */
    data class Place(
        val ms: Long,
    )

    /** Replaced in tests. */
    internal var read: suspend (String) -> Place? = ::ask

    // Outlives the menu (it closes on the click)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null

    private suspend fun ask(copyId: String): Place? {
        val api = JellytipApi.shared ?: return null
        val (code, body) = api.userCall("v1/iptv/vod/${URLEncoder.encode(copyId, "UTF-8")}", timeoutMs = WAIT_MS) ?: return null
        return parse(code, body)
    }

    /** The film's own answer. The server always sends `progress` (null = never played): without it nothing is known. */
    fun parse(
        code: Int,
        body: String,
    ): Place? {
        if (code != 200) return null
        return runCatching {
            val o = JSONObject(body)
            when {
                !o.has("progress") -> null
                o.isNull("progress") -> Place(0L)
                else -> IptvVodParse.progress(o.getJSONObject("progress"))?.let { p -> Place(if (p.resumable) (p.positionSecs * 1000).toLong() else 0L) }
            }
        }.getOrNull()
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
    ) {
        val from = NavigationManager.shared?.backStack?.lastOrNull()
        job?.cancel()
        job =
            scope.launch {
                val place =
                    try {
                        withTimeoutOrNull(WAIT_MS) { read(copyId) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        null
                    }
                // The person went somewhere else meanwhile: a film must not start over that
                if (NavigationManager.shared?.backStack?.lastOrNull() != from) return@launch
                JellytipTrace.log("iptv", "play vod $copyId saved place=${place?.ms ?: "not readable"} shown=$shownMs")
                // The gate's window (a jump into a player needs a recent OK) starts at the navigation, not before the wait
                JellytipNavGate.markOk()
                if (place == null) unreadable() else go(Destination.JellytipIptvPlay(title = title, vodId = copyId, resumeMs = maxOf(shownMs, place.ms)))
            }
    }
}
