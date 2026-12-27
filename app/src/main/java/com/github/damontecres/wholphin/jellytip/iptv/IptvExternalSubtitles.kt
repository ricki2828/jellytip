package com.github.damontecres.wholphin.jellytip.iptv

import androidx.datastore.core.DataStore
import com.github.damontecres.wholphin.data.ServerRepository
import com.github.damontecres.wholphin.preferences.AppPreferences
import com.github.damontecres.wholphin.preferences.UserPreferences
import com.github.damontecres.wholphin.services.getPreferredLanguage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jellyfin.sdk.model.api.MediaStreamType
import org.jellyfin.sdk.model.api.RemoteSubtitleInfo
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale

/*
 * IPTV external subtitles (step 6 of design.md, parity with web-iptvSubtitles.ts.txt):
 * Films and series episodes only (never live channels, catch-up, or recordings).
 * Drawn on JellytipIptvPlayPage's existing SubtitleView with zero stream reopen, zero seek, and one subtitle at a time.
 */

const val IPTV_SUB_NUDGE_DEBOUNCE_MS = 1_500L
const val IPTV_SUB_FILE_TIMEOUT_MS = 15_000L
const val IPTV_SUB_OFFSET_MIN_MS = -120_000L
const val IPTV_SUB_OFFSET_MAX_MS = 120_000L
const val IPTV_SUB_TIMEOUT_MESSAGE = "Subtitles took too long to load. Try again."

/** Eligible IPTV film or series episode for `/v1/iptv/subs/…`. */
data class IptvSubTarget(
    val item: String,
    val series: String? = null,
)

/** Remembered external subtitle embedded in `GET /v1/iptv/play` (`subtitle`). */
data class IptvPlaySubtitle(
    val subId: String,
    val label: String,
    val language: String,
    val offsetMs: Long,
    val url: String,
)

/** Parsed answer from `POST /v1/iptv/subs/get`. */
data class IptvSubGetResult(
    val subId: String,
    val language: String,
    val label: String,
    val url: String,
)

/** Classified error from `/v1/iptv/subs/…`. */
data class IptvSubErrorInfo(
    /** True when the server lacks the routes (404 without code:"not_found", or 501) or answers code:"unconfigured". */
    val unavailable: Boolean,
    val message: String,
)

/** One film's parsed cues kept in memory while playing (dropped on leaving or target switch). */
data class ActiveExtSub(
    val subId: String,
    val label: String,
    val language: String,
    val index: IptvCueIndex,
)

/** Current session state observed by the player page and the Audio | Subtitles menu. */
data class IptvSubSnapshot(
    val track: ActiveExtSub? = null,
    val active: Boolean = false,
    val restoring: Boolean = false,
    val offsetMs: Long = 0L,
    val busy: Boolean = false,
    val unavailable: Boolean = false,
) {
    /** True while a found subtitle is on or restoring from /play so embedded tracks stay off. */
    val holdsSubtitles: Boolean get() = active || restoring
}

/** Raw HTTP response for [IptvSubTransport]. Status 0 means unreachable / timed out. */
data class IptvSubHttp(
    val status: Int,
    val body: String?,
)

/**
 * Stacked dialog layers opened from the Audio & subtitles button.
 * Back closes ONLY the top layer and returns focus to the layer beneath it.
 */
enum class IptvSubLayer {
    NONE,
    MENU,
    SEARCH,
    TIMING,
    ;

    fun back(): IptvSubLayer =
        when (this) {
            TIMING -> MENU
            SEARCH -> MENU
            MENU -> NONE
            NONE -> NONE
        }
}

/** Session-wide memory that `/v1/iptv/subs/…` is unavailable on this server (cleared on user switch). */
object IptvSubAvailability {
    @Volatile
    var unavailable: Boolean = false
        private set

    fun markUnavailable() {
        unavailable = true
    }

    fun reset() {
        unavailable = false
    }
}

/** Pure path, body, target, clamping, and label rules matching `web-iptvSubtitles.ts.txt`. */
object IptvSubRules {
    private val SUB_ID_RE = Regex("^[0-9a-f]{16}$")
    private val FILE_PATH_RE = Regex("^/?(v1/iptv/subs/file/[0-9a-f]{16})$")

    /** Only films (`vodId`) and series episodes (`episodeId`); never live channels, catch-up, or recordings. */
    fun targetOf(target: IptvTarget?): IptvSubTarget? {
        if (target == null) return null
        if (target.recordingId != null || target.start != null || target.stop != null) return null
        val ep = target.episodeId?.takeIf { it.isNotBlank() }
        if (ep != null) return IptvSubTarget(item = ep, series = target.seriesId?.takeIf { it.isNotBlank() })
        val vod = target.vodId?.takeIf { it.isNotBlank() }
        if (vod != null) return IptvSubTarget(item = vod)
        return null
    }

    /** Normalizes a language tag (e.g. `"en"`, `"en-GB"`, `"eng"`) to a 3-letter ISO code (`"eng"` fallback). */
    fun normalizeLanguage(language: String?): String {
        val raw = language?.trim().orEmpty()
        if (raw.isEmpty()) return "eng"
        val primary = raw.replace('_', '-').substringBefore('-').lowercase(Locale.ROOT)
        if (primary.length == 3 && primary.all { it in 'a'..'z' }) return primary
        val iso3 =
            runCatching { Locale.forLanguageTag(raw.replace('_', '-')).isO3Language }
                .getOrNull()
                ?.lowercase(Locale.ROOT)
                ?.takeIf { it.length == 3 && it != "und" }
        return iso3 ?: primary.takeIf { it.length in 2..3 && it.all { c -> c in 'a'..'z' } } ?: "eng"
    }

    fun clampOffsetMs(ms: Long): Long = ms.coerceIn(IPTV_SUB_OFFSET_MIN_MS, IPTV_SUB_OFFSET_MAX_MS)

    /** Safe relative companion path (`v1/iptv/subs/file/<subId>?fmt=vtt`), or null if malformed/unsafe. */
    fun filePath(urlOrSubId: String?): String? {
        val s = urlOrSubId?.trim().orEmpty()
        if (s.isEmpty()) return null
        if (SUB_ID_RE.matches(s)) return "v1/iptv/subs/file/$s?fmt=vtt"
        val m = FILE_PATH_RE.matchEntire(s) ?: return null
        return "${m.groupValues[1]}?fmt=vtt"
    }

    /** `GET v1/iptv/subs/search?item=<item>[&series=<series>]&lang=<lang3>` */
    fun searchPath(
        target: IptvSubTarget,
        language: String,
    ): String {
        val lang = normalizeLanguage(language)
        fun enc(v: String) = URLEncoder.encode(v, "UTF-8")
        return buildString {
            append("v1/iptv/subs/search?item=").append(enc(target.item))
            target.series?.takeIf { it.isNotBlank() }?.let { append("&series=").append(enc(it)) }
            append("&lang=").append(enc(lang))
        }
    }

    /** `POST v1/iptv/subs/get` body: omits `remoteId` for one-press Get subtitles; includes it when picking from the list. */
    fun getBody(
        target: IptvSubTarget,
        language: String,
        remoteId: String? = null,
    ): String =
        JSONObject()
            .put("item", target.item)
            .apply { target.series?.takeIf { it.isNotBlank() }?.let { put("series", it) } }
            .put("language", normalizeLanguage(language))
            .apply { remoteId?.takeIf { it.isNotBlank() }?.let { put("remoteId", it) } }
            .toString()

    /**
     * `POST v1/iptv/subs/state` body.
     * When [subId] is null (Off / switched to embedded), writes explicit `"subId": null` so the server clears it.
     */
    fun stateBody(
        target: IptvSubTarget,
        subId: String?,
        language: String? = null,
        label: String? = null,
        offsetMs: Long = 0L,
    ): String {
        val o =
            JSONObject()
                .put("item", target.item)
                .apply { target.series?.takeIf { it.isNotBlank() }?.let { put("series", it) } }
        if (subId == null) {
            o.put("subId", JSONObject.NULL)
            o.put("offsetMs", 0)
            return o.toString()
        }
        o.put("subId", subId)
        language?.takeIf { it.isNotBlank() }?.let { o.put("language", normalizeLanguage(it)) }
        label?.takeIf { it.isNotBlank() }?.let { o.put("label", it.take(200)) }
        o.put("offsetMs", clampOffsetMs(offsetMs).toInt())
        return o.toString()
    }

    fun trackLabel(
        label: String,
        language: String,
    ): String {
        val clean = label.trim()
        if (clean.isNotEmpty()) return clean
        val lang = language.trim()
        if (lang.isNotEmpty()) {
            val display = runCatching { Locale.forLanguageTag(lang).getDisplayLanguage(Locale.ENGLISH) }.getOrNull().orEmpty()
            if (display.isNotBlank()) return display
            return lang
        }
        return "Subtitles"
    }
}

/** Parsers and error classifier for `/v1/iptv/subs/…` and `/v1/iptv/play`'s `subtitle` object. */
object IptvSubParse {
    private val SUB_ID_RE = Regex("^[0-9a-f]{16}$")

    private fun JSONObject.str(key: String): String =
        if (!has(key) || isNull(key)) "" else optString(key).trim()

    /** Parse the optional `subtitle` object inside `GET /v1/iptv/play`. */
    fun playSubtitle(o: JSONObject?): IptvPlaySubtitle? {
        o ?: return null
        val subId = o.str("subId")
        if (!SUB_ID_RE.matches(subId)) return null
        val rawUrl = o.str("url").ifEmpty { "v1/iptv/subs/file/$subId" }
        if (IptvSubRules.filePath(rawUrl) == null) return null
        val off = if (!o.has("offsetMs") || o.isNull("offsetMs")) 0L else o.optLong("offsetMs", 0L)
        return IptvPlaySubtitle(
            subId = subId,
            label = o.str("label").ifEmpty { "Subtitles" },
            language = o.str("language"),
            offsetMs = IptvSubRules.clampOffsetMs(off),
            url = rawUrl,
        )
    }

    /** Parse `GET /v1/iptv/subs/search` into [RemoteSubtitleInfo] rows for `DownloadSubtitlesContent`, preserving server order. */
    fun searchResults(json: String): List<RemoteSubtitleInfo> {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return emptyList()
        val language = root.str("language").ifEmpty { "eng" }
        val arr = root.optJSONArray("results") ?: return emptyList()
        val out = ArrayList<RemoteSubtitleInfo>(arr.length())
        for (i in 0 until arr.length()) {
            val r = arr.optJSONObject(i) ?: continue
            val id = r.str("id")
            if (id.isEmpty()) continue
            val provider = r.str("provider").ifEmpty { null }
            val name = r.str("name").ifEmpty { provider ?: "Subtitle" }
            val downloads = if (r.has("downloads") && !r.isNull("downloads")) r.optInt("downloads") else null
            val rating =
                if (r.has("rating") && !r.isNull("rating")) {
                    r.optDouble("rating").takeIf { !it.isNaN() && it.isFinite() }?.toFloat()
                } else {
                    null
                }
            out.add(
                RemoteSubtitleInfo(
                    id = id,
                    name = name,
                    providerName = provider,
                    threeLetterIsoLanguageName = language,
                    forced = r.optBoolean("forced", false),
                    hearingImpaired = r.optBoolean("hearingImpaired", false),
                    isHashMatch = false,
                    communityRating = rating,
                    downloadCount = downloads,
                ),
            )
        }
        return out
    }

    /** Parse `POST /v1/iptv/subs/get`. */
    fun getResult(json: String): IptvSubGetResult? {
        val o = runCatching { JSONObject(json) }.getOrNull() ?: return null
        val subId = o.str("subId")
        if (!SUB_ID_RE.matches(subId)) return null
        val rawUrl = o.str("url").ifEmpty { "v1/iptv/subs/file/$subId" }
        if (IptvSubRules.filePath(rawUrl) == null) return null
        return IptvSubGetResult(
            subId = subId,
            language = o.str("language").ifEmpty { "eng" },
            label = o.str("label").ifEmpty { "Subtitles" },
            url = rawUrl,
        )
    }

    /**
     * Classify a non-200 answer from `/v1/iptv/subs/…` (exact parity with `web-iptvSubtitles.ts.txt`):
     * - `code == "unconfigured"` -> unavailable + server sentence (or plain fallback)
     * - `status == 404` without `code == "not_found"`, or `status == 501` -> unavailable + plain sentence
     * - `code == "timeout"` -> retryable timeout message
     * - `status == 0` -> unreachable message
     * - every other error -> server's `error` sentence (or plain fallback)
     */
    fun classifyError(
        status: Int,
        body: String?,
    ): IptvSubErrorInfo {
        val o = body?.let { runCatching { JSONObject(it) }.getOrNull() }
        val code = o?.str("code").orEmpty()
        val err = o?.str("error").orEmpty()
        if (code == "unconfigured") {
            return IptvSubErrorInfo(
                unavailable = true,
                message = err.ifEmpty { "Subtitles for IPTV aren't set up yet." },
            )
        }
        if ((status == 404 && code != "not_found") || status == 501) {
            return IptvSubErrorInfo(
                unavailable = true,
                message = "Subtitles for IPTV aren't available on this server yet.",
            )
        }
        if (code == "timeout") {
            return IptvSubErrorInfo(
                unavailable = false,
                message = if (status > 0 && err.isNotEmpty()) err else IPTV_SUB_TIMEOUT_MESSAGE,
            )
        }
        if (status == 0) {
            return IptvSubErrorInfo(
                unavailable = false,
                message = "Couldn't reach the server for subtitles. Check your connection and try again.",
            )
        }
        val fallback =
            if (status == 404) "No subtitles found for this title." else "Couldn't load subtitles right now."
        return IptvSubErrorInfo(
            unavailable = false,
            message = err.ifEmpty { fallback },
        )
    }
}

/**
 * Single-subtitle rule (the ONE pure function governing embedded vs found-subtitle exclusivity):
 * At most one subtitle may be on at any time, in every arrival order — including embedded text tracks that appear late.
 */
object IptvSubExclusivity {
    enum class ActiveSource {
        NONE,
        EMBEDDED,
        EXTERNAL,
    }

    data class Decision(
        /** Which subtitle source may draw on SubtitleView right now. */
        val render: ActiveSource,
        /** True when ExoPlayer's own text tracks must be disabled via `IptvTracks.subtitlesOff`. */
        val disableEmbedded: Boolean,
        /** True when the found subtitle must be deactivated (user chose Off or an embedded track). */
        val deactivateExternal: Boolean = false,
    )

    fun resolve(
        externalActive: Boolean,
        externalRestoring: Boolean,
        embeddedSelected: Boolean,
        userPickedEmbedded: Boolean = false,
        userPickedOff: Boolean = false,
    ): Decision {
        if (userPickedOff) {
            return Decision(
                render = ActiveSource.NONE,
                disableEmbedded = true,
                deactivateExternal = externalActive || externalRestoring,
            )
        }
        if (userPickedEmbedded) {
            return Decision(
                render = ActiveSource.EMBEDDED,
                disableEmbedded = false,
                deactivateExternal = externalActive || externalRestoring,
            )
        }
        if (externalActive) {
            return Decision(
                render = ActiveSource.EXTERNAL,
                disableEmbedded = embeddedSelected,
                deactivateExternal = false,
            )
        }
        if (externalRestoring) {
            // While a remembered found subtitle is loading, hold embedded off so a late track never adds a second one
            return Decision(
                render = ActiveSource.NONE,
                disableEmbedded = embeddedSelected,
                deactivateExternal = false,
            )
        }
        return Decision(
            render = if (embeddedSelected) ActiveSource.EMBEDDED else ActiveSource.NONE,
            disableEmbedded = false,
            deactivateExternal = false,
        )
    }
}

/** Network transport for [IptvSubSession] (faked in unit tests; wired to [JellytipIptvService] in production). */
interface IptvSubTransport {
    suspend fun search(path: String): IptvSubHttp

    suspend fun get(body: String): IptvSubHttp

    suspend fun fetchVtt(path: String): IptvSubHttp

    suspend fun saveState(body: String)
}

/**
 * Per-player session controller for IPTV external subtitles (mirrors `IptvSubSession` in `web-iptvSubtitles.ts.txt`):
 * - restores from `/v1/iptv/play`'s `subtitle` once per title (surviving remux seeks and recovery reconnects),
 * - guards every async reply against episode changes (`gen` + item match),
 * - enforces at-most-one subtitle via `onDisableEmbedded`,
 * - parses WebVTT off the main thread (`parseDispatcher`),
 * - saves picks and Off immediately, and debounces timing shifts 1.5 s after the last press (flushed once on leave).
 */
class IptvSubSession(
    private val transport: IptvSubTransport,
    private val sessionScope: CoroutineScope,
    private val persistScope: CoroutineScope = sessionScope,
    private val parseDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val onDisableEmbedded: () -> Unit,
    private val onNote: (String) -> Unit,
    private val onUnavailable: () -> Unit = {},
    initialUnavailable: Boolean = false,
    initialTarget: IptvTarget? = null,
) {
    private data class PendingNudge(
        val target: IptvSubTarget,
        val subId: String,
        val language: String,
        val label: String,
        val offsetMs: Long,
    )

    private var target: IptvSubTarget? = IptvSubRules.targetOf(initialTarget)
    private var track: ActiveExtSub? = null
    private var active: Boolean = false
    private var restoring: Boolean = false
    private var restored: Boolean = false
    private var offsetMs: Long = 0L
    private var busy: Boolean = false
    private var unavailable: Boolean = initialUnavailable
    private var gen: Long = 0L
    private var inFlightJob: Job? = null
    private var nudgeJob: Job? = null
    private var pendingNudge: PendingNudge? = null

    private val _state = MutableStateFlow(snapshot())
    val state: StateFlow<IptvSubSnapshot> = _state

    val currentTarget: IptvSubTarget? get() = target

    private fun snapshot(): IptvSubSnapshot =
        IptvSubSnapshot(
            track = track,
            active = active,
            restoring = restoring,
            offsetMs = offsetMs,
            busy = busy,
            unavailable = unavailable,
        )

    private fun emit() {
        _state.value = snapshot()
    }

    private fun cancelInFlight() {
        inFlightJob?.cancel()
        inFlightJob = null
    }

    private fun clearNudge() {
        nudgeJob?.cancel()
        nudgeJob = null
        pendingNudge = null
    }

    private fun markUnavailable() {
        if (!unavailable) {
            unavailable = true
            onUnavailable()
        }
    }

    private fun persistState(body: String) {
        persistScope.launch {
            runCatching { transport.saveState(body) }
        }
    }

    /** Switch to a new target (or null). Same film/episode is a no-op so remux seeks keep in-session state. */
    fun setTarget(t: IptvTarget?) {
        val next = IptvSubRules.targetOf(t)
        if (next == target) return
        // Flush any pending nudge under the OLD episode before switching
        flushNudge()
        cancelInFlight()
        gen++
        target = next
        track = null
        active = false
        restoring = false
        restored = false
        offsetMs = 0L
        busy = false
        emit()
    }

    /** Restore the remembered subtitle from `/v1/iptv/play` once per title (never overwrites user picks or remux seeks). */
    fun restoreFromPlay(subtitle: IptvPlaySubtitle?) {
        val myTarget = target ?: return
        if (restored) return
        restored = true
        if (subtitle == null) return
        val filePath = IptvSubRules.filePath(subtitle.url) ?: return
        cancelInFlight()
        val myGen = ++gen
        restoring = true
        emit()
        inFlightJob =
            sessionScope.launch {
                try {
                    val vtt = transport.fetchVtt(filePath)
                    if (myGen != gen || target?.item != myTarget.item) return@launch
                    if (vtt.status != 200 || vtt.body == null) {
                        restoring = false
                        emit()
                        return@launch
                    }
                    val index = withContext(parseDispatcher) { IptvCueIndex(IptvVttParser.parse(vtt.body)) }
                    if (myGen != gen || target?.item != myTarget.item) return@launch
                    restoring = false
                    track = ActiveExtSub(subtitle.subId, subtitle.label, subtitle.language, index)
                    active = true
                    offsetMs = IptvSubRules.clampOffsetMs(subtitle.offsetMs)
                    onDisableEmbedded()
                    emit()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    if (myGen == gen) {
                        restoring = false
                        emit()
                    }
                }
            }
    }

    /** One-press "Get subtitles": immediate note, film keeps playing, cannot be started twice. */
    fun quickGet(language: String) {
        val myTarget = target ?: return
        if (busy) return
        if (unavailable) {
            onNote("Subtitles for IPTV aren't available on this server yet.")
            return
        }
        clearNudge()
        cancelInFlight()
        val myGen = ++gen
        restored = true
        restoring = false
        busy = true
        emit()
        onNote("Searching for subtitles…")
        inFlightJob =
            sessionScope.launch {
                try {
                    val res = transport.get(IptvSubRules.getBody(myTarget, language))
                    if (myGen != gen || target?.item != myTarget.item) return@launch
                    if (res.status != 200) {
                        busy = false
                        val err = IptvSubParse.classifyError(res.status, res.body)
                        if (err.unavailable) markUnavailable()
                        emit()
                        onNote(err.message)
                        return@launch
                    }
                    val got = res.body?.let { IptvSubParse.getResult(it) }
                    val filePath = got?.let { IptvSubRules.filePath(it.url) }
                    if (got == null || filePath == null) {
                        busy = false
                        emit()
                        onNote("Couldn't load subtitles right now.")
                        return@launch
                    }
                    val vtt = transport.fetchVtt(filePath)
                    if (myGen != gen || target?.item != myTarget.item) return@launch
                    if (vtt.status != 200 || vtt.body == null) {
                        busy = false
                        emit()
                        val err = IptvSubParse.classifyError(vtt.status, vtt.body)
                        val msg =
                            if (vtt.status == 0 || err.message == IPTV_SUB_TIMEOUT_MESSAGE) {
                                IPTV_SUB_TIMEOUT_MESSAGE
                            } else {
                                "Couldn't load subtitle text."
                            }
                        onNote(msg)
                        return@launch
                    }
                    val index = withContext(parseDispatcher) { IptvCueIndex(IptvVttParser.parse(vtt.body)) }
                    if (myGen != gen || target?.item != myTarget.item) return@launch
                    busy = false
                    track = ActiveExtSub(got.subId, got.label, got.language, index)
                    active = true
                    offsetMs = 0L
                    onDisableEmbedded()
                    emit()
                    persistState(IptvSubRules.stateBody(myTarget, got.subId, got.language, got.label, 0L))
                    onNote("Subtitles: ${IptvSubRules.trackLabel(got.label, got.language)}")
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    if (myGen != gen || target?.item != myTarget.item) return@launch
                    busy = false
                    emit()
                    onNote("Couldn't reach the server for subtitles. Check your connection and try again.")
                }
            }
    }

    /** "More subtitles…" search: returns `(results, null)` on 200, `(null, error)` on failure, `(null, null)` if stale. */
    suspend fun search(language: String): Pair<List<RemoteSubtitleInfo>?, IptvSubErrorInfo?> {
        val myTarget = target ?: return null to IptvSubErrorInfo(false, "Subtitles are only available for films and episodes.")
        val myGen = gen
        val res =
            try {
                transport.search(IptvSubRules.searchPath(myTarget, language))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                IptvSubHttp(0, null)
            }
        if (myGen != gen || target?.item != myTarget.item) return null to null
        if (res.status != 200) {
            val err = IptvSubParse.classifyError(res.status, res.body)
            if (err.unavailable) {
                markUnavailable()
                emit()
            }
            return null to err
        }
        return IptvSubParse.searchResults(res.body.orEmpty()) to null
    }

    /**
     * "More subtitles…" pick: downloads and activates the chosen candidate without reopening the stream.
     * Returns `null` on success or stale target; returns [IptvSubErrorInfo] on failure.
     */
    suspend fun pickRemote(
        picked: RemoteSubtitleInfo,
        language: String,
    ): IptvSubErrorInfo? {
        val myTarget = target ?: return IptvSubErrorInfo(false, "Subtitles are only available for films and episodes.")
        val remoteId = picked.id?.takeIf { it.isNotBlank() } ?: return IptvSubErrorInfo(false, "Couldn't load subtitles right now.")
        clearNudge()
        cancelInFlight()
        val myGen = ++gen
        restored = true
        restoring = false
        busy = false
        emit()
        val res =
            try {
                transport.get(IptvSubRules.getBody(myTarget, language, remoteId))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                IptvSubHttp(0, null)
            }
        if (myGen != gen || target?.item != myTarget.item) return null
        if (res.status != 200) {
            val err = IptvSubParse.classifyError(res.status, res.body)
            if (err.unavailable) {
                markUnavailable()
                emit()
            }
            return err
        }
        val got = res.body?.let { IptvSubParse.getResult(it) }
        val filePath = got?.let { IptvSubRules.filePath(it.url) }
        if (got == null || filePath == null) return IptvSubErrorInfo(false, "Couldn't load subtitles right now.")
        val vtt =
            try {
                transport.fetchVtt(filePath)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                IptvSubHttp(0, null)
            }
        if (myGen != gen || target?.item != myTarget.item) return null
        if (vtt.status != 200 || vtt.body == null) {
            val err = IptvSubParse.classifyError(vtt.status, vtt.body)
            val msg =
                if (vtt.status == 0 || err.message == IPTV_SUB_TIMEOUT_MESSAGE) {
                    IPTV_SUB_TIMEOUT_MESSAGE
                } else {
                    "Couldn't load subtitle text."
                }
            return IptvSubErrorInfo(false, msg)
        }
        val index = withContext(parseDispatcher) { IptvCueIndex(IptvVttParser.parse(vtt.body)) }
        if (myGen != gen || target?.item != myTarget.item) return null
        track = ActiveExtSub(got.subId, got.label, got.language, index)
        active = true
        offsetMs = 0L
        onDisableEmbedded()
        emit()
        persistState(IptvSubRules.stateBody(myTarget, got.subId, got.language, got.label, 0L))
        onNote("Subtitles: ${IptvSubRules.trackLabel(got.label, got.language)}")
        return null
    }

    /** User picked Off: turn external off, cancel in-flight restores/fetches, remember Off on the server. */
    fun pickOff() {
        val myTarget = target
        clearNudge()
        cancelInFlight()
        gen++
        restored = true
        restoring = false
        active = false
        busy = false
        emit()
        if (myTarget != null && !unavailable) {
            persistState(IptvSubRules.stateBody(myTarget, subId = null, offsetMs = 0L))
        }
    }

    /** User picked an embedded stream subtitle: switch external off and clear remembered external sub on server. */
    fun pickEmbedded() {
        val myTarget = target
        val hadExt = active || track != null || restoring
        clearNudge()
        cancelInFlight()
        gen++
        restored = true
        restoring = false
        active = false
        busy = false
        emit()
        if (myTarget != null && !unavailable && hadExt) {
            persistState(IptvSubRules.stateBody(myTarget, subId = null, offsetMs = 0L))
        }
    }

    /** User re-selected the loaded found subtitle: turn embedded off and save state. */
    fun pickExternal() {
        val myTarget = target ?: return
        val tr = track ?: return
        clearNudge()
        cancelInFlight()
        gen++
        restored = true
        restoring = false
        active = true
        onDisableEmbedded()
        emit()
        if (!unavailable) {
            persistState(IptvSubRules.stateBody(myTarget, tr.subId, tr.language, tr.label, offsetMs))
        }
    }

    /** Adjust timing by [deltaMs] (e.g. from `SubtitleDelay`); saves 1.5 s after the last press or on leaving. */
    fun shiftBy(deltaMs: Long) {
        setOffsetMs(offsetMs + deltaMs)
    }

    /** Reset timing shift back to 0 ms (debounced save). */
    fun resetOffset() {
        setOffsetMs(0L)
    }

    fun setOffsetMs(nextMs: Long) {
        val myTarget = target ?: return
        val tr = track ?: return
        if (!active) return
        val clamped = IptvSubRules.clampOffsetMs(nextMs)
        if (clamped == offsetMs && pendingNudge == null) return
        offsetMs = clamped
        emit()
        if (unavailable) return
        nudgeJob?.cancel()
        pendingNudge = PendingNudge(myTarget, tr.subId, tr.language, tr.label, clamped)
        nudgeJob =
            sessionScope.launch {
                delay(IPTV_SUB_NUDGE_DEBOUNCE_MS)
                flushNudge()
            }
    }

    /** Flush any pending debounced timing save immediately, at most once. */
    fun flushNudge() {
        val p = pendingNudge
        clearNudge()
        if (p == null || unavailable) return
        persistState(IptvSubRules.stateBody(p.target, p.subId, p.language, p.label, p.offsetMs))
    }

    /** Leaving the player: flush pending nudge once, cancel in-flight work, and drop cues from RAM. */
    fun leave() {
        flushNudge()
        cancelInFlight()
        gen++
        track = null
        active = false
        restoring = false
        busy = false
        emit()
    }
}

/** Same subtitle language choice the library player's quick button (`QuickSubtitles.kt`) uses. */
suspend fun preferredIptvSubtitleLanguage(
    appPreferences: DataStore<AppPreferences>,
    serverRepository: ServerRepository,
): String {
    val prefs =
        runCatching {
            UserPreferences(
                appPreferences = appPreferences.data.first(),
                userPreferences = serverRepository.currentUserFlow.first()?.appPreferences,
            )
        }.getOrNull()
    val raw =
        if (prefs != null) {
            getPreferredLanguage(
                MediaStreamType.SUBTITLE,
                prefs,
                serverRepository.currentUserDto?.configuration,
            )
        } else {
            serverRepository.currentUserDto?.configuration?.subtitleLanguagePreference
        }
    return IptvSubRules.normalizeLanguage(raw)
}
