package com.github.damontecres.wholphin.jellytip.iptv

import android.content.Context
import android.widget.Toast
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.net.URLEncoder

/**
 * Play for an IPTV film copy, episode or recording whose saved place this screen does not know (a chat card, the library film's
 * menu, another copy than the one shown, a journey's step, a series tile) or read a while ago (a row on Home, a list). The player saves its position over the saved place every
 * 30 s, so starting at 0:00 without asking loses it: the place is read first, and when it can't be read nothing plays.
 */
internal object IptvFilmStart {
    /** For a page that stays when the place can't be read. */
    const val UNREADABLE = "Couldn't check where you stopped. Try again."

    /** Longest wait for the saved place after OK. */
    const val WAIT_MS = 3_000L

    /**
     * The saved place of one copy, ms; 0 = none worth resuming. A null instead of this = it could not be read.
     * [exactMs] = where it stopped, also when that is only seconds in or close to the end (0 = none, or watched): for a tile that
     * shows the title as in progress, which must not start over.
     */
    data class Place(
        val ms: Long,
        val exactMs: Long = ms,
    )

    /** Replaced in tests. */
    internal var read: suspend (id: String, episodeId: String?) -> Place? = { id, ep -> ask(id, ep) { JellytipApi.shared?.userCall(it, timeoutMs = WAIT_MS) } }

    /** The same for a recording. Replaced in tests. */
    internal var readRecording: suspend (id: String) -> Place? = { id ->
        JellytipApi.shared?.userCall("v1/iptv/recordings", timeoutMs = WAIT_MS)?.let { (code, body) -> parseRecording(code, body, id) }
    }

    // Outlives the menu (it closes on the click)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null
    private var waitingFor: String? = null
    private var waitingHere: () -> Boolean = { false }

    /** Counts what ends a wait (see [moved]). */
    private var moves = 0

    /** The page the last wait began on. */
    private var page: Any? = null

    /** The title whose place is being asked for; null = none. */
    val opening = MutableStateFlow<String?>(null)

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
    ): Place? = inTime { read(id, episodeId) }

    /** The same for a recording. */
    suspend fun placeOfRecording(id: String): Place? = inTime { readRecording(id) }

    private suspend fun inTime(read: suspend () -> Place?): Place? =
        try {
            withTimeoutOrNull(WAIT_MS) { read() }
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
                else -> IptvVodParse.progress(o.getJSONObject("progress"))?.let { p -> place(p) }
            }
        }.getOrNull()
    }

    private fun place(p: IptvProgress): Place {
        val exact = (p.positionSecs * 1000).toLong()
        return Place(if (p.resumable) exact else 0L, if (p.played) 0L else exact)
    }

    /** One recording's place in the list's answer (each has `progress`, null = never played). From 90 % of the whole recording on it starts over. */
    fun parseRecording(
        code: Int,
        body: String,
        id: String,
    ): Place? {
        if (code != 200) return null
        return runCatching {
            val all = JSONObject(body).getJSONArray("recordings")
            val o = (0 until all.length()).map { all.getJSONObject(it) }.firstOrNull { it.optString("id") == id }
            when {
                o == null || !o.has("progress") -> null
                o.isNull("progress") -> Place(0L)
                else ->
                    IptvVodParse.progress(o.getJSONObject("progress"))?.let { p ->
                        val exact = (p.positionSecs * 1000).toLong()
                        val done = watchedToTheEnd(o, p)
                        // `played` alone says nothing here: near the end of what was recorded so far sets it too
                        Place(if (done) 0L else exact, if (done && p.played) 0L else exact)
                    }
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
     * While a recording runs, the length saved with the place is only what was recorded by then: its own times decide. The saved
     * length counts when it was saved after the end (it is then the file's), or when the times are not known.
     */
    private fun watchedToTheEnd(
        o: JSONObject,
        p: IptvProgress,
    ): Boolean {
        fun near(length: Double) = length > 0 && p.positionSecs >= length * 0.9
        val r = IptvParse.recording(o) ?: return near(p.durationSecs)
        if (r.state == "recording") return near(((r.stopPadded ?: r.stop) - (r.began ?: r.start)).toDouble())
        val began = r.began
        val ended = r.ended
        if (began == null || ended == null || ended <= began) return near(p.durationSecs)
        return near((ended - began).toDouble()) || (o.getJSONObject("progress").optLong("at") > ended && near(p.durationSecs))
    }

    /**
     * Read [copyId]'s place, then [go] to the player. [shownMs] = the place the screen shows for the copy it stands on: the
     * film starts at the further of the two, so neither is moved back. [unreadable] runs instead when the place can't be read.
     */
    fun play(
        title: String,
        copyId: String,
        shownMs: Long = 0L,
        /** The tile shows it as in progress: [Place.exactMs]. */
        exact: Boolean = false,
        go: (Destination) -> Unit,
        unreadable: () -> Unit = { go(Destination.JellytipIptvDetails(id = copyId, title = title, pick = true)) },
    ) = start("vod $copyId", title, { placeOf(copyId) }, unreadable) { place ->
        JellytipTrace.log("iptv", "saved place=${place.exactMs} shown=$shownMs")
        go(Destination.JellytipIptvPlay(title = title, vodId = copyId, resumeMs = maxOf(shownMs, if (exact) place.exactMs else place.ms)))
    }

    /** The same for one episode. [unreadable] runs when its place can't be read: the series' page opens, unless said otherwise. */
    fun playEpisode(
        title: String,
        seriesId: String,
        episodeId: String,
        exact: Boolean = false,
        go: (Destination) -> Unit,
        unreadable: () -> Unit = { go(Destination.JellytipIptvDetails(id = seriesId, title = title, pick = true)) },
    ) = start("episode $episodeId", title, { placeOf(seriesId, episodeId) }, unreadable) { place ->
        go(Destination.JellytipIptvPlay(title = title, seriesId = seriesId, episodeId = episodeId, resumeMs = if (exact) place.exactMs else place.ms))
    }

    /** The same for a recording, which has no page of its own. */
    fun playRecording(
        title: String,
        id: String,
        exact: Boolean = false,
        go: (Destination) -> Unit,
        unreadable: () -> Unit,
    ) = start("recording $id", title, { placeOfRecording(id) }, unreadable) { place ->
        go(Destination.JellytipIptvPlay(title = title, recordingId = id, resumeMs = if (exact) place.exactMs else place.ms))
    }

    /** OK on an entry of Continue Watching / Next Up, whose own position is as old as the row. */
    fun resume(
        r: IptvResume,
        go: (Destination) -> Unit,
        unreadable: () -> Unit,
    ) {
        val exact = r.pos > 0
        when (r.kind) {
            "recording" -> playRecording(r.label, r.id, exact, go, unreadable)
            "episode" -> r.seriesId?.let { playEpisode(r.label, it, r.id, exact, go, unreadable) } ?: unreadable()
            else -> play(r.label, r.id, exact = exact, go = go, unreadable = unreadable)
        }
    }

    /** Says why nothing plays, on a page that stays. */
    fun sayUnreadable(context: Context) = Toast.makeText(context, UNREADABLE, Toast.LENGTH_SHORT).show()

    /** True while the same person is still on the page they pressed Play on, and did nothing else there ([moved]). */
    fun stillHere(): () -> Boolean {
        val from = NavigationManager.shared?.backStack?.lastOrNull()
        page = from
        val user = JellytipApi.shared?.currentUserKey()
        val at = moves
        // The same page opened again is equal to the one that was left, but not the same one
        return { moves == at && NavigationManager.shared?.backStack?.lastOrNull() === from && JellytipApi.shared?.currentUserKey() == user }
    }

    /**
     * [top] is the page on screen now. A start that first goes back to the page below (the second film of "Play both") hears of
     * its own going back here: that page is the one it waits on, so the wait goes on.
     */
    fun pageChanged(top: Any?) {
        if (top !== page) moved()
    }

    /** The person opened a menu or trailer, chose another copy, went to another page or left the app: what was waiting must not start. */
    fun moved() {
        moves++
        job?.cancel()
        opening.value = null
    }

    private fun start(
        what: String,
        title: String,
        ask: suspend () -> Place?,
        unreadable: () -> Unit,
        play: (Place) -> Unit,
    ) {
        // A second OK on the same title: its place is already being asked for
        if (job?.isActive == true && waitingFor == what && waitingHere()) return
        val here = stillHere()
        job?.cancel()
        waitingFor = what
        waitingHere = here
        opening.value = title
        job =
            scope.launch {
                val place = ask()
                opening.value = null
                // The person went somewhere else meanwhile: a film must not start over that
                if (!here()) return@launch
                if (place == null) JellytipTrace.log("iptv", "play $what: saved place not readable")
                // The gate's window (a jump into a player needs a recent OK) starts at the navigation, not before the wait
                JellytipNavGate.markOk()
                if (place == null) unreadable() else play(place)
            }
    }
}
