package com.github.damontecres.wholphin.jellytip.me

import androidx.compose.runtime.mutableStateMapOf
import com.github.damontecres.wholphin.jellytip.JellytipApi
import com.github.damontecres.wholphin.jellytip.JellytipBackoff
import com.github.damontecres.wholphin.jellytip.debug.JellytipTrace
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.jellyfin.sdk.model.serializer.toUUID
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/*
 * Personalisation (companion `/v1/me/...`, contract "Personalisation API" in ~/ai/plans/jellytip-10x.md): prefs that
 * follow the person across TV/web/phone, reactions, follows, taste. The server applies the effects to
 * rows/specials/search; the app only renders. A 404 hides every personalisation feature.
 */

data class MePrefs(
    val pinned: List<String>,
    val hidden: List<String>,
    val order: List<String>,
    val specialsPerDay: Int?,
    val hideWatched: Boolean,
    val intro: Boolean,
    val trailerAutoplay: Boolean,
    val trailerSound: Boolean,
    val subtitleLangs: List<String>,
    val audioLangs: List<String>,
    val letterboxdUser: String?,
    /** none | pending | linked | error */
    val letterboxdStatus: String,
    val version: Int?,
    /** `sport.muted` (plan "Learn sport taste"): never shown in live sport, upcoming or reminders. */
    val sportMuted: SportMuted = SportMuted(),
    /** `sport.spoilers` (plan "Match info"): scores and live stats shown on replays too. Default off. */
    val sportSpoilers: Boolean = false,
    /** `sport.flipAlerts` (plan "Favourite-flip toast"): the market-flip toast while watching. Default on. */
    val sportFlipAlerts: Boolean = true,
    /** `fantasy.alerts` (plan "Fantasy live scoring"): scoring toasts while watching. Default on. */
    val fantasyAlerts: Boolean = true,
    /** `sport.panelStyle` (plan "In-match visual direction"): the live panel docked to the edge or floating. */
    val sportPanelStyle: String = "docked",
    /** Spoiler delay default (s) for channels never calibrated (`sport.delaySec`). */
    val sportDelaySec: Int = 30,
    /** Live alerts: key | all | off (`sport.alerts`). */
    val sportAlerts: String = "key",
    /** Followed team names (`sport.teams`: plain names, or the names of {name, teamId, leagueKey} entries). */
    val sportTeams: List<String> = emptyList(),
    /** Followed team catalogue ids (`sport.teams` objects + `sport.teamRefs`): teamId to leagueKey (null = any league). */
    val sportTeamRefs: List<Pair<String, String?>> = emptyList(),
    /** The whole sport block as the Live sport settings page edits it (teams + refs, leagues, sports, muted). */
    val sport: com.github.damontecres.wholphin.jellytip.iptv.SportSettings = com.github.damontecres.wholphin.jellytip.iptv.SportSettings(),
    /** `ui.heroSound` (plan "TV hero trailer: unmute"): the Home / Movies / Shows hero trailer plays with sound. Default off. */
    val heroSound: Boolean = false,
)

data class SportMuted(
    val sports: List<String> = emptyList(),
    val leagues: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
) {
    fun mutes(
        league: String?,
        sport: String?,
    ): Boolean =
        (league != null && leagues.any { it.equals(league, ignoreCase = true) }) ||
            (sport != null && sports.any { it.equals(sport, ignoreCase = true) })
}

data class MeFollow(
    val personId: UUID,
    val name: String,
    val imageTag: String?,
    val role: String?,
)

data class MeShare(
    val name: String,
    val share: Double,
)

data class MeTaste(
    val genres: List<MeShare>,
    val directors: List<MeShare>,
    val decades: List<MeShare>,
    val countries: List<MeShare>,
    val topRated: List<UUID>,
    val watchedCount: Int,
    val hours: Double,
)

object MeParse {
    private fun JSONObject.str(key: String): String? = if (!has(key) || isNull(key)) null else optString(key).takeIf { it.isNotBlank() && it != "null" }

    private fun strings(a: JSONArray?): List<String> = if (a == null) emptyList() else (0 until a.length()).mapNotNull { a.optString(it).takeIf { s -> s.isNotBlank() } }

    fun prefs(json: String): MePrefs {
        val o = JSONObject(json)
        val home = o.optJSONObject("home") ?: JSONObject()
        val pb = o.optJSONObject("playback") ?: JSONObject()
        val lb = o.optJSONObject("letterboxd") ?: JSONObject()
        return MePrefs(
            pinned = strings(home.optJSONArray("pinned")),
            hidden = strings(home.optJSONArray("hidden")),
            order = strings(home.optJSONArray("order")),
            specialsPerDay = if (home.has("specialsPerDay") && !home.isNull("specialsPerDay")) home.optInt("specialsPerDay") else null,
            hideWatched = o.optBoolean("hideWatched", false),
            intro = pb.optBoolean("intro", true),
            trailerAutoplay = pb.optBoolean("trailerAutoplay", true),
            trailerSound = pb.optBoolean("trailerSound", false),
            subtitleLangs = strings(pb.optJSONArray("subtitleLangs")),
            audioLangs = strings(pb.optJSONArray("audioLangs")),
            letterboxdUser = lb.str("username"),
            letterboxdStatus = lb.str("status") ?: "none",
            version = if (o.has("version") && !o.isNull("version")) o.optInt("version") else null,
            sportMuted =
                o.optJSONObject("sport")?.optJSONObject("muted")?.let { m ->
                    SportMuted(strings(m.optJSONArray("sports")), strings(m.optJSONArray("leagues")), strings(m.optJSONArray("tags")))
                } ?: SportMuted(),
            sportSpoilers = o.optJSONObject("sport")?.optBoolean("spoilers", false) == true,
            sportFlipAlerts = o.optJSONObject("sport")?.optBoolean("flipAlerts", true) != false,
            fantasyAlerts = o.optJSONObject("fantasy")?.optBoolean("alerts", true) != false,
            sportPanelStyle = o.optJSONObject("sport")?.optString("panelStyle")?.takeIf { it == "floating" } ?: "docked",
            sportDelaySec = o.optJSONObject("sport")?.takeIf { it.has("delaySec") && !it.isNull("delaySec") }?.optDouble("delaySec")?.let { com.github.damontecres.wholphin.jellytip.iptv.DelayMath.clampDelay(it) } ?: 30,
            sportAlerts = o.optJSONObject("sport")?.optString("alerts")?.takeIf { it == "all" || it == "off" } ?: "key",
            sportTeams = com.github.damontecres.wholphin.jellytip.iptv.TeamAware.teamNames(o.optJSONObject("sport")),
            sportTeamRefs = com.github.damontecres.wholphin.jellytip.iptv.TeamAware.teamRefs(o.optJSONObject("sport")),
            sport = com.github.damontecres.wholphin.jellytip.iptv.SportPrefs.parse(o.optJSONObject("sport")),
            heroSound = o.optJSONObject("ui")?.optBoolean("heroSound", false) == true,
        )
    }

    fun follows(json: String): List<MeFollow> {
        val a = JSONObject(json).optJSONArray("follows") ?: return emptyList()
        return (0 until a.length()).mapNotNull { i ->
            val f = a.optJSONObject(i) ?: return@mapNotNull null
            val id = runCatching { f.str("personId")?.toUUID() }.getOrNull() ?: return@mapNotNull null
            MeFollow(id, f.str("name").orEmpty(), f.str("imageTag"), f.str("role"))
        }
    }

    private fun shares(a: JSONArray?): List<MeShare> =
        if (a == null) {
            emptyList()
        } else {
            (0 until a.length()).mapNotNull { i ->
                val s = a.optJSONObject(i) ?: return@mapNotNull null
                MeShare(s.str("name") ?: return@mapNotNull null, s.optDouble("share", 0.0))
            }
        }

    fun taste(json: String): MeTaste {
        val o = JSONObject(json)
        return MeTaste(
            genres = shares(o.optJSONArray("genres")),
            directors = shares(o.optJSONArray("directors")),
            decades = shares(o.optJSONArray("decades")),
            countries = shares(o.optJSONArray("countries")),
            topRated = strings(o.optJSONArray("topRated")).mapNotNull { runCatching { it.toUUID() }.getOrNull() },
            watchedCount = o.optInt("watchedCount", 0),
            hours = o.optDouble("hours", 0.0),
        )
    }
}

/**
 * The signed-in person's personalisation, process-wide (the long-press menu and person pages read it without plumbing).
 * [available] stays false until `/v1/me/prefs` answers 200, so a server without it shows none of these features.
 */
object JellytipMe {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val api get() = JellytipApi.shared

    private val _available = MutableStateFlow(false)
    val available: StateFlow<Boolean> get() = _available

    private val _prefs = MutableStateFlow<MePrefs?>(null)
    val prefs: StateFlow<MePrefs?> get() = _prefs

    /** itemId -> 1 | -1 */
    val thumbs = mutableStateMapOf<String, Int>()

    /** "<itemId>" or "tmdb:<id>" -> true */
    val notInterested = mutableStateMapOf<String, Boolean>()
    val follows = mutableStateMapOf<UUID, MeFollow>()

    private var refreshJob: Job? = null

    /**
     * After sign-in: ask the server. 200 switches the features on; 404 (no such route) is the only "missing" answer.
     * Anything else (timeout, 5xx, 401...) is not an answer: ask again with backoff (5 s up to 5 min) until [reset].
     */
    @Synchronized
    fun refresh() {
        refreshJob?.cancel()
        refreshJob =
            scope.launch {
                var attempt = 0
                var answer: String? = null
                while (answer == null) {
                    val res = api?.userCall("v1/me/prefs", timeoutMs = 6_000)
                    if (res != null && res.first == 200) {
                        answer = res.second
                        break
                    }
                    if (res != null && res.first == 404) {
                        _available.value = false
                        JellytipTrace.log("me", "prefs route missing (404)")
                        return@launch
                    }
                    JellytipTrace.log("me", "prefs unavailable (${res?.first}), retrying")
                    delay(JellytipBackoff.delayMs(attempt++))
                }
                applyPrefsAnswer(answer ?: return@launch)
            }
    }

    private suspend fun applyPrefsAnswer(body: String) {
        val p = runCatching { MeParse.prefs(body) }.getOrNull()
        // A cancelled refresh (sign-out / new person) must not write the old person's answer
        currentCoroutineContext().ensureActive()
        p?.let { _prefs.value = it }
        _available.value = true
        // Intro / trailer settings follow the person: write them into this device's settings
        p?.let {
            try {
                api?.applyPlaybackPrefs(it.intro, it.trailerAutoplay, it.trailerSound)
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (e: Exception) {
                JellytipTrace.log("me", "device settings not applied: ${e.message}")
            }
            JellytipTrace.log("me", "device settings from prefs: intro=${it.intro} trailers=${it.trailerAutoplay} sound=${it.trailerSound}")
        }
        loadReactions()
        loadFollows()
    }

    @Synchronized
    fun reset() {
        refreshJob?.cancel()
        refreshJob = null
        _available.value = false
        _prefs.value = null
        thumbs.clear()
        notInterested.clear()
        follows.clear()
    }

    private suspend fun loadReactions() {
        val res = api?.userCall("v1/me/reactions") ?: return
        applyReactions(res)
    }

    /** `GET /reactions` and every thumbs / not-interested change answer `{thumbs, notInterested}`: the server's truth. */
    private fun applyReactions(res: Pair<Int, String>?) {
        if (res == null || res.first != 200) return
        runCatching {
            val o = JSONObject(res.second)
            if (!o.has("thumbs") && !o.has("notInterested")) return
            val t = o.optJSONObject("thumbs")
            thumbs.clear()
            t?.keys()?.forEach { k -> thumbs[k] = t.optInt(k) }
            notInterested.clear()
            val n = o.optJSONArray("notInterested")
            if (n != null) for (i in 0 until n.length()) notInterested[n.optString(i)] = true
        }
    }

    suspend fun loadFollows() {
        val res = api?.userCall("v1/me/follows") ?: return
        if (res.first != 200) return
        val list = runCatching { MeParse.follows(res.second) }.getOrNull() ?: return
        follows.clear()
        list.forEach { follows[it.personId] = it }
    }

    /** Deep-merged PATCH; returns (http code, error code) and keeps [prefs] in step with the answer. */
    suspend fun patch(body: JSONObject): Pair<Int, String?> {
        val v = _prefs.value?.version
        val res =
            api?.userCall("v1/me/prefs", body.toString(), method = "PATCH", headers = if (v != null) mapOf("If-Match" to v.toString()) else emptyMap())
                ?: return 0 to "network"
        JellytipTrace.log("me", "patch ${body.keys().asSequence().toList()} -> ${res.first}")
        if (res.first == 200) {
            runCatching { MeParse.prefs(res.second) }.getOrNull()?.let { _prefs.value = it }
            return 200 to null
        }
        if (res.first == 409) {
            // Changed elsewhere: the answer carries the server's copy ({code:"version", prefs}); the caller can try again
            runCatching { JSONObject(res.second).optJSONObject("prefs")?.toString()?.let(MeParse::prefs) }.getOrNull()?.let { _prefs.value = it }
        }
        val err = runCatching { JSONObject(res.second).optString("error").ifBlank { JSONObject(res.second).optString("code") } }.getOrNull()
        return res.first to err
    }

    /**
     * "Not interested in ‹league›" / "‹sport›" (`sport.muted.leagues` / `.sports`): add or remove [value], PATCHed as the
     * whole list (arrays replace). One retry after a 409 (the answer carried the server's copy). [onDone] gets success.
     */
    fun setSportMuted(
        kind: String,
        value: String,
        on: Boolean,
        onDone: (Boolean) -> Unit = {},
    ) {
        scope.launch {
            var ok = false
            for (attempt in 0..1) {
                val m = _prefs.value?.sportMuted ?: SportMuted()
                val current = if (kind == "sports") m.sports else m.leagues
                val next = if (on) (current.filterNot { it.equals(value, true) } + value) else current.filterNot { it.equals(value, true) }
                val body = JSONObject().put("sport", JSONObject().put("muted", JSONObject().put(kind, JSONArray(next))))
                val (code, _) = patch(body)
                if (code == 200) {
                    ok = true
                    break
                }
                if (code != 409) break
            }
            JellytipTrace.log("me", "sport muted $kind '$value' on=$on ok=$ok")
            withContext(Dispatchers.Main) { onDone(ok) }
        }
    }

    /** Live panel style (`sport.panelStyle`: docked | floating); one retry after a 409. Shown at once, saved behind. */
    fun setPanelStyle(style: String) {
        _prefs.value?.let { _prefs.value = it.copy(sportPanelStyle = style) }
        scope.launch {
            for (attempt in 0..1) {
                val (code, _) = patch(JSONObject().put("sport", JSONObject().put("panelStyle", style)))
                if (code != 409) break
            }
            JellytipTrace.log("me", "sport panelStyle $style")
        }
    }

    /** 1 = like, -1 = not for me, 0 = clear. */
    fun thumb(
        itemId: UUID,
        value: Int,
    ) {
        val key = itemId.toString()
        if (value == 0) thumbs.remove(key) else thumbs[key] = value
        scope.launch {
            val r = api?.userCall("v1/me/thumbs", JSONObject().put("itemId", key).put("value", value).toString())
            JellytipTrace.log("me", "thumbs $key=$value -> ${r?.first}")
            applyReactions(r)
        }
    }

    fun thumbOf(itemId: UUID): Int = thumbs[itemId.toString()] ?: 0

    /**
     * Key the server stores (and /reactions returns) for an IPTV title (web 6d8398bd): the TMDB id when known (one
     * rating across copies and the library copy), else the IPTV id.
     */
    fun iptvTasteKey(
        id: String,
        kind: String,
        tmdbId: Int?,
    ): String = if (tmdbId != null && tmdbId > 0) (if (kind == "series") "tmdb:tv:$tmdbId" else "tmdb:$tmdbId") else "iptv:$id"

    fun thumbOfKey(key: String): Int = thumbs[key] ?: 0

    /** Thumb on an IPTV film / series (1 up, -1 down, 0 clear); [onDone] gets an error text or null. */
    fun thumbIptv(
        id: String,
        kind: String,
        tmdbId: Int?,
        value: Int,
        onDone: (String?) -> Unit = {},
    ) {
        val key = iptvTasteKey(id, kind, tmdbId)
        val before = thumbs[key]
        if (value != 0) {
            com.github.damontecres.wholphin.jellytip.signals.JellytipSignals.emit(
                com.github.damontecres.wholphin.jellytip.signals.TasteRules.event(
                    com.github.damontecres.wholphin.jellytip.signals.TasteTarget(if (kind == "series") "series" else "movie", tmdbId, iptvId = id),
                    if (value > 0) "thumbUp" else "thumbDown",
                    System.currentTimeMillis(),
                ),
            )
        }
        if (value == 0) thumbs.remove(key) else thumbs[key] = value
        scope.launch {
            val body = JSONObject().put("iptvId", id).put("kind", kind).put("value", value)
            if (tmdbId != null && tmdbId > 0) body.put("tmdbId", tmdbId)
            val r = api?.userCall("v1/me/thumbs", body.toString())
            JellytipTrace.log("me", "iptv thumbs $key=$value -> ${r?.first}")
            val ok = r != null && r.first in 200..204
            if (ok) {
                applyReactions(r)
                com.github.damontecres.wholphin.jellytip.similar.JellytipSimilar.invalidate()
            } else {
                if (before == null) thumbs.remove(key) else thumbs[key] = before
            }
            withContext(Dispatchers.Main) { onDone(if (ok) null else if (r == null) "The server can't be reached." else "Server said ${r.first}") }
        }
    }

    fun isNotInterestedKey(key: String): Boolean = notInterested[key] == true

    /** "Not interested" on an IPTV title (web 6d8398bd): hidden from rows and picks; same reactions as the library. */
    fun setIptvNotInterested(
        id: String,
        kind: String,
        tmdbId: Int?,
        on: Boolean,
        onDone: (String?) -> Unit = {},
    ) {
        val key = iptvTasteKey(id, kind, tmdbId)
        if (on) notInterested[key] = true else notInterested.remove(key)
        scope.launch {
            val body = JSONObject().put("iptvId", id).put("kind", kind)
            if (tmdbId != null && tmdbId > 0) body.put("tmdbId", tmdbId)
            val r = api?.userCall("v1/me/not-interested", body.toString(), method = if (on) "POST" else "DELETE")
            JellytipTrace.log("me", "iptv not-interested $key on=$on -> ${r?.first}")
            val ok = r != null && r.first in 200..204
            if (ok) applyReactions(r) else if (on) notInterested.remove(key) else notInterested[key] = true
            withContext(Dispatchers.Main) { onDone(if (ok) null else if (r == null) "The server can't be reached." else "Server said ${r.first}") }
        }
    }

    /** Watched / not watched for an IPTV film or whole series (`POST v1/iptv/played`); [onDone] gets an error text or null. */
    fun setIptvPlayed(
        id: String,
        played: Boolean,
        onDone: (String?) -> Unit = {},
    ) {
        scope.launch {
            val r = api?.userCall("v1/iptv/played", JSONObject().put("id", id).put("played", played).toString())
            JellytipTrace.log("me", "iptv played $id=$played -> ${r?.first}")
            val ok = r != null && r.first in 200..204
            if (ok) com.github.damontecres.wholphin.jellytip.similar.JellytipSimilar.invalidate()
            val err =
                when {
                    ok -> null
                    r == null -> "The server can't be reached."
                    r.first == 409 -> "Open the show once so its episodes are known, then try again."
                    else -> "Server said ${r.first}"
                }
            withContext(Dispatchers.Main) { onDone(err) }
        }
    }

    fun isNotInterested(itemId: UUID): Boolean = notInterested[itemId.toString()] == true

    fun setNotInterested(
        itemId: UUID,
        on: Boolean,
    ) {
        val key = itemId.toString()
        if (on) notInterested[key] = true else notInterested.remove(key)
        scope.launch {
            val body = JSONObject().put("itemId", key).toString()
            val r = api?.userCall("v1/me/not-interested", body, method = if (on) "POST" else "DELETE")
            JellytipTrace.log("me", "not-interested $key on=$on -> ${r?.first}")
            applyReactions(r)
        }
    }

    fun isFollowing(personId: UUID): Boolean = follows.containsKey(personId)

    fun follow(
        personId: UUID,
        name: String,
        on: Boolean,
    ) {
        if (on) follows[personId] = MeFollow(personId, name, null, null) else follows.remove(personId)
        scope.launch {
            val body = JSONObject().put("personId", personId.toString()).toString()
            val r = api?.userCall("v1/me/follow", body, method = if (on) "POST" else "DELETE")
            JellytipTrace.log("me", "follow $personId on=$on -> ${r?.first}")
            // The answer is {follows}: the server's list
            if (r?.first == 200) runCatching { MeParse.follows(r.second) }.getOrNull()?.let { list -> follows.clear(); list.forEach { follows[it.personId] = it } }
        }
    }

    suspend fun taste(): MeTaste? {
        val res = api?.userCall("v1/me/taste") ?: return null
        if (res.first != 200) return null
        return runCatching { MeParse.taste(res.second) }.getOrNull()
    }
}
