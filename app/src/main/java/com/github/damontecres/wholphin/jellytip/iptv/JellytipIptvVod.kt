package com.github.damontecres.wholphin.jellytip.iptv

import com.github.damontecres.wholphin.jellytip.JellytipApi
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import javax.inject.Inject
import javax.inject.Singleton

/** Resume point from the companion (seconds). */
data class IptvProgress(
    val positionSecs: Double,
    val durationSecs: Double,
    val played: Boolean,
) {
    /** Worth resuming: started, not (nearly) finished. */
    val resumable get() = !played && positionSecs > 30 && (durationSecs <= 0 || positionSecs < durationSecs * 0.9)
}

/** An IPTV film or series (`source:"iptv"`): rows fill-ins, franchise gap-fill and the "via IPTV" details page. */
data class IptvVodItem(
    val id: String,
    /** "movie" | "series" */
    val kind: String,
    val tmdbId: Int?,
    val title: String,
    val year: Int?,
    /** e.g. ["4k", "hdr"]; best first. */
    val quality: List<String>,
    val poster: String?,
    val backdrop: String?,
    val overview: String,
    val rating: Double?,
    val providerName: String?,
    val progress: IptvProgress?,
    /** Premium formats from the title/category ("4K", "DV", "HDR10+", "HDR", "ATMOS", "DTSX"). */
    val tech: List<String> = emptyList(),
    /** In the person's My list (`favourite`, plan "My list"); false = not, or an older server. */
    val favourite: Boolean = false,
    /** Watched (progress reached 92%, plan "8h Block 1"); drawn as a tick. */
    val played: Boolean = false,
    /** atmos | 5.1 | 7.1 | stereo (plan live-sport §1b values); null = unknown. Atmos and surround get a badge. */
    val audio: String? = null,
    /** The server couldn't confirm this copy's audio is English (best copy, language unknown; web d897d21c). */
    val langUnknown: Boolean = false,
    /** TMDB title logo drawn over the art like a library tile's clearlogo; null = none / older server. */
    val logo: String? = null,
    /** A text-free backdrop (`textlessBackdrop`); null = none. */
    val textlessBackdrop: String? = null,
    /** The item's own [backdrop] has no text baked in (`backdropTextless`). */
    val backdropTextless: Boolean = false,
    /** Series: episodes not yet watched (`unplayedCount`), drawn in the library's corner pill; null = unknown. */
    val unplayedCount: Int? = null,
    /** Series: the next episode to watch (`nextUp`). Kept for later commits. */
    val nextUp: IptvNextUp? = null,
    /** The library item this title is also in (`libraryId`). Kept for later commits. */
    val libraryId: String? = null,
    /** Every place the title can be played from (`sources`). Kept for later commits. */
    val sources: List<IptvSource> = emptyList(),
    /** Continue Watching episodes: the episode number, drawn as the library's "E5" corner pill; null = not an episode tile. */
    val episodeNumber: Int? = null,
    /** Continue Watching / Next Up info line (set by [IptvResume.asTileItem]); null = none. */
    val infoLine: String? = null,
    /** Continue Watching / Next Up episodes: "42 min", in the corner pill after "E5"; null = not known. */
    val episodeLength: String? = null,
    /** TMDB genre ids (`genreIds`, list route): Ask checks moods / left-out genres against them; empty = unknown. */
    val genreIds: List<Int> = emptyList(),
) {
    /** "ATMOS" / "5.1" / "7.1"; nothing for stereo or unknown. */
    val audioLabel: String?
        get() =
            when (audio?.lowercase()) {
                "atmos" -> "ATMOS"
                "5.1", "7.1" -> audio
                else -> null
            }

    val isSeries get() = kind == "series"

    /** Short quality label for tiles: "4K", "HDR", "1080p"… */
    val qualityLabel: String?
        get() =
            quality.firstOrNull()?.let {
                when (it.lowercase()) {
                    "4k", "uhd" -> "4K"
                    "hdr" -> "HDR"
                    else -> it
                }
            }
}

/** `nextUp: {season, episode, id}` on a series. */
data class IptvNextUp(
    val season: Int,
    val episode: Int,
    val id: String,
)

/** One entry of `sources: [{type: "library" | "iptv", id, quality?, tech?, copies?}]`. */
data class IptvSource(
    val type: String,
    val id: String,
    val quality: List<String> = emptyList(),
    val tech: List<String> = emptyList(),
    val copies: Int? = null,
)

data class IptvEpisode(
    val id: String,
    val episode: Int,
    val title: String,
    val runtimeMin: Int?,
    val overview: String?,
    val still: String?,
    val progress: IptvProgress?,
    /** Newest failure while newer than the last good play (failed-stream memory); null = none or an older server. */
    val lastFail: IptvLastFail? = null,
)

data class IptvSeason(
    val season: Int,
    val episodes: List<IptvEpisode>,
)

data class IptvVodDetail(
    val item: IptvVodItem,
    val runtimeMin: Int?,
    val genre: String?,
    val director: String?,
    /** Cast as plain text (older answers); [people] when the server sends the TMDB cast. */
    val cast: String?,
    val seasons: List<IptvSeason>,
    /** TMDB title logo (absolute, or the companion's signed proxy resolved); null = text title. */
    val logo: String? = null,
    val people: List<IptvCastMember> = emptyList(),
    val genres: List<String> = emptyList(),
    /** Trailer: the companion's mp4 (resolved), or a YouTube URL as a fallback; null = none. */
    val trailer: String? = null,
    /** Where [trailer] starts when it plays by itself (ms); null = not known. The Trailer button ignores it. */
    val trailerStartMs: Long? = null,
    /** Where its end cards begin (ms); null = plays to the end. The Trailer button ignores it. */
    val trailerEndMs: Long? = null,
    /** Every copy of the title the companion offers (own + shared providers), ranked best first; may be empty. */
    val copies: List<IptvCopy> = emptyList(),
) {
    /** The server ranked the copies (newer servers send `lang`); older ones send a short unranked list. */
    val copiesRanked: Boolean get() = copies.any { it.langLabel != null }
}

data class IptvCastMember(
    val name: String,
    val character: String?,
    val profile: String?,
)

/** Why a title's page has nothing to show, in one plain sentence. The place is on the server, whatever the provider does. */
enum class IptvDetailTrouble(
    val text: String,
) {
    /** `provider_error`: silent, unreachable, an error of its own, or an answer without episodes. The code is the same for all. */
    PROVIDER_DOWN("Your IPTV provider didn't send this title. Any place you had is kept. Try again in a minute."),

    /** `provider_empty`: the provider did answer, with a show without episodes or without the title. */
    NO_EPISODES("Your IPTV provider has no episodes for this show right now."),
    NOT_SENT("Your IPTV provider didn't send this title."),
    PROVIDER_AUTH("The provider refused your IPTV login. Any place you had is kept. Check the login in Settings › Live TV on the web."),

    /** The server says "no such item" for a title that went, one of a login not shared with this person, and one in a group that is off. */
    GONE("This title isn't on your IPTV."),

    /** No answer in time, or one that can't be read: it is not known who is at fault. */
    NOT_LOADED("This title couldn't be loaded right now. Any place you had is kept. Try again in a minute."),
}

/** What `GET /v1/iptv/vod/<id>` came to: a [detail], or the [trouble] that stands in its place. */
data class IptvDetailAnswer(
    val detail: IptvVodDetail?,
    val trouble: IptvDetailTrouble?,
)

object IptvVodParse {
    /** Companion base for relative image paths in payloads parsed without one (rows); updated once it is known. */
    @Volatile
    var imageBase: String = com.github.damontecres.wholphin.jellytip.JellytipPreferences.DEFAULT_API_URL

    private fun JSONObject.str(key: String): String? = if (isNull(key)) null else optString(key).takeIf { it.isNotBlank() && it != "null" }

    /** TMDB images are absolute https; provider images come as signed relative companion paths. */
    fun image(
        base: String,
        raw: String?,
    ): String? =
        when {
            raw.isNullOrBlank() -> null
            raw.startsWith("https://") || raw.startsWith("http://") -> raw
            Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:").containsMatchIn(raw) || raw.startsWith("//") -> null
            else -> "$base/${raw.trimStart('/')}"
        }

    /**
     * A trailer link: the companion's H.264 mp4 from the trailer cache (relative, resolved like images; pinned), or
     * as a fallback a full https YouTube URL.
     */
    fun trailer(
        base: String,
        raw: String?,
    ): String? = image(base, raw)

    fun isYouTube(url: String) = Regex("^https?://(www\\.|m\\.)?(youtube\\.com|youtu\\.be)/", RegexOption.IGNORE_CASE).containsMatchIn(url)

    fun progress(o: JSONObject?): IptvProgress? {
        o ?: return null
        if (o.isNull("position")) return null
        return IptvProgress(o.optDouble("position", 0.0), o.optDouble("duration", 0.0), o.optBoolean("played", false))
    }

    fun item(
        o: JSONObject?,
        base: String,
    ): IptvVodItem? {
        o ?: return null
        val id = o.str("id") ?: return null
        val q = o.optJSONArray("quality") ?: JSONArray()
        return IptvVodItem(
            id = id,
            kind = o.str("kind") ?: if (id.contains(":s:")) "series" else "movie",
            tmdbId = o.optInt("tmdbId", 0).takeIf { it > 0 },
            title = o.str("title") ?: "Untitled",
            year = o.optInt("year", 0).takeIf { it > 0 },
            quality = (0 until q.length()).mapNotNull { q.optString(it).takeIf { s -> s.isNotBlank() } },
            poster = image(base, o.str("poster")),
            backdrop = image(base, o.str("backdrop")),
            overview = o.str("overview").orEmpty(),
            rating = if (o.isNull("rating")) null else o.optDouble("rating").takeIf { !it.isNaN() && it > 0 },
            providerName = o.str("providerName"),
            progress = progress(o.optJSONObject("progress")),
            tech = o.optJSONArray("tech")?.let { t -> (0 until t.length()).mapNotNull { t.optString(it).takeIf { s -> s.isNotBlank() } } }.orEmpty(),
            favourite = o.optBoolean("favourite", false),
            played = o.optBoolean("played", false) || o.optJSONObject("progress")?.optBoolean("played", false) == true,
            audio = o.str("audio") ?: o.optJSONObject("quality")?.str("audio"),
            langUnknown = o.opt("langUnknown") == true,
            logo = image(base, strictString(o, "logo")),
            textlessBackdrop = image(base, strictString(o, "textlessBackdrop")),
            backdropTextless = o.opt("backdropTextless") == true,
            unplayedCount = (o.opt("unplayedCount") as? Number)?.toInt()?.takeIf { it >= 0 },
            nextUp = nextUp(o.optJSONObject("nextUp")),
            libraryId = o.str("libraryId"),
            sources = sources(o.optJSONArray("sources")),
            genreIds = o.optJSONArray("genreIds")?.let { g -> (0 until g.length()).mapNotNull { (g.opt(it) as? Number)?.toInt() } }.orEmpty(),
        ).also {
            // One page per title: a later open of this IPTV title (from anywhere) lands on its library page
            com.github.damontecres.wholphin.jellytip.cards.JellytipTitleOpen.rememberFrom(it.id, it.kind, it.libraryId, it.sources)
        }
    }

    /** A value that is a JSON string (a number or object under an expected URL key is malformed, not "42"); blank / "null" = null. */
    fun strictString(
        o: JSONObject,
        key: String,
    ): String? = (o.opt(key) as? String)?.takeIf { it.isNotBlank() && it != "null" }

    /** `nextUp`: all three of season, episode (numbers) and id (string) or nothing. */
    fun nextUp(o: JSONObject?): IptvNextUp? {
        o ?: return null
        val season = (o.opt("season") as? Number)?.toInt() ?: return null
        val episode = (o.opt("episode") as? Number)?.toInt() ?: return null
        val id = o.str("id") ?: return null
        return IptvNextUp(season, episode, id)
    }

    private fun strings(v: Any?): List<String> =
        when (v) {
            is String -> listOf(v).filter { it.isNotBlank() }
            is JSONArray -> (0 until v.length()).mapNotNull { (v.opt(it) as? String)?.takeIf { s -> s.isNotBlank() } }
            else -> emptyList()
        }

    /** `sources`: entries of type library | iptv with an id; anything else is dropped. */
    fun sources(a: JSONArray?): List<IptvSource> {
        a ?: return emptyList()
        return (0 until a.length()).mapNotNull { i ->
            val c = a.optJSONObject(i) ?: return@mapNotNull null
            val type = c.str("type")?.lowercase()?.takeIf { it == "library" || it == "iptv" } ?: return@mapNotNull null
            val id = c.str("id") ?: return@mapNotNull null
            IptvSource(
                type = type,
                id = id,
                quality = strings(c.opt("quality")),
                tech = strings(c.opt("tech")),
                copies = (c.opt("copies") as? Number)?.toInt()?.takeIf { it > 0 },
            )
        }
    }

    fun items(
        a: JSONArray?,
        base: String,
    ): List<IptvVodItem> = if (a == null) emptyList() else (0 until a.length()).mapNotNull { item(a.optJSONObject(it), base) }

    fun detail(
        json: String,
        base: String,
    ): IptvVodDetail? {
        val o = JSONObject(json)
        val item = item(o, base) ?: return null
        val seasons =
            o.optJSONArray("seasons")?.let { sa ->
                (0 until sa.length()).mapNotNull { i ->
                    val s = sa.optJSONObject(i) ?: return@mapNotNull null
                    val ea = s.optJSONArray("episodes") ?: JSONArray()
                    IptvSeason(
                        s.optInt("season", i + 1),
                        (0 until ea.length()).mapNotNull { j ->
                            val e = ea.optJSONObject(j) ?: return@mapNotNull null
                            IptvEpisode(
                                id = e.str("id") ?: return@mapNotNull null,
                                episode = e.optInt("episode", j + 1),
                                title = e.str("title") ?: "Episode ${e.optInt("episode", j + 1)}",
                                runtimeMin = e.optInt("runtime", 0).takeIf { it > 0 },
                                overview = e.str("overview"),
                                still = image(base, e.str("still")),
                                progress = progress(e.optJSONObject("progress")),
                                lastFail = IptvStreamFail.parse(e.optJSONObject("lastFail")),
                            )
                        },
                    )
                }
            }.orEmpty()
        val castArray = o.optJSONArray("cast")
        val people =
            castArray?.let { a ->
                (0 until a.length()).mapNotNull { i ->
                    val c = a.optJSONObject(i) ?: return@mapNotNull null
                    IptvCastMember(c.str("name") ?: return@mapNotNull null, c.str("character"), image(base, c.str("profile")))
                }
            }.orEmpty()
        val genres =
            o.optJSONArray("genres")?.let { a ->
                (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.str("name") ?: a.optString(i).takeIf { it.isNotBlank() && !it.startsWith("{") } }
            }.orEmpty()
        return IptvVodDetail(
            item = item,
            runtimeMin = o.optInt("runtime", 0).takeIf { it > 0 },
            genre = o.str("genre"),
            director = o.str("director"),
            cast = if (castArray == null) o.str("cast") else null,
            seasons = seasons,
            logo = image(base, o.str("logo")),
            people = people,
            genres = genres,
            trailer = trailer(base, o.str("trailer")),
            trailerStartMs = if (o.isNull("trailerStartMs")) null else o.optLong("trailerStartMs", -1L).takeIf { it >= 0L },
            trailerEndMs = if (o.isNull("trailerEndMs")) null else o.optLong("trailerEndMs", -1L).takeIf { it > 0L },
            copies = copies(o.optJSONArray("copies")),
        )
    }

    /**
     * [res] = (HTTP code, body), null when nothing came in time. A server that knows the title without its provider answers
     * 200 with an extra `info` key: that is a normal page, and Play works from its saved place.
     */
    fun answer(
        res: Pair<Int, String>?,
        base: String,
        series: Boolean = false,
    ): IptvDetailAnswer {
        val (code, body) = res ?: return IptvDetailAnswer(null, IptvDetailTrouble.NOT_LOADED)
        if (code == 200) {
            val d = runCatching { detail(body, base) }.getOrNull()
            return IptvDetailAnswer(d, if (d == null) IptvDetailTrouble.NOT_LOADED else null)
        }
        val o = runCatching { JSONObject(body) }.getOrNull()
        val why = o?.str("code")
        return IptvDetailAnswer(
            null,
            when {
                why == "provider_auth" -> IptvDetailTrouble.PROVIDER_AUTH
                why == "provider_empty" -> if (series) IptvDetailTrouble.NO_EPISODES else IptvDetailTrouble.NOT_SENT
                why == "provider_error" -> IptvDetailTrouble.PROVIDER_DOWN
                // Only the server's own words: a 404 from something in between says nothing about the title
                code == 404 && o?.str("error") == "no such item" -> IptvDetailTrouble.GONE
                else -> IptvDetailTrouble.NOT_LOADED
            },
        )
    }

    private val VOD_ID_RE = Regex("^[A-Za-z0-9_-]{1,40}:[ms]:[A-Za-z0-9_.-]{1,64}$")

    /** A film or series id (`pid:m:sid` / `pid:s:sid`), not an episode or a recording. */
    fun isTitleId(id: String) = VOD_ID_RE.matches(id)

    /** `copies: [{id, providerName|providerTitle, quality, res, lang, langLabel, opted, current, lastFail}]`. */
    fun copies(a: JSONArray?): List<IptvCopy> {
        a ?: return emptyList()
        val seen = HashSet<String>()
        return (0 until a.length()).mapNotNull { i ->
            val c = a.optJSONObject(i) ?: return@mapNotNull null
            val id = c.str("id")?.takeIf { VOD_ID_RE.matches(it) } ?: return@mapNotNull null
            if (!seen.add(id)) return@mapNotNull null
            IptvCopy(
                id = id,
                providerName = c.str("providerName") ?: c.str("providerTitle"),
                quality = c.optJSONArray("quality")?.let { q -> (0 until q.length()).mapNotNull { q.optString(it).takeIf { s -> s.isNotBlank() } } }.orEmpty(),
                res = c.str("res"),
                langLabel = c.str("langLabel"),
                opted = if (c.has("opted") && !c.isNull("opted")) c.optBoolean("opted") else null,
                current = c.optBoolean("current", false),
                lastFail = IptvStreamFail.parse(c.optJSONObject("lastFail")),
            )
        }
    }
}

/** IPTV films / series from the companion; images and ids exactly as the contract gives them. */
@Singleton
class JellytipIptvVodService
    @Inject
    constructor(
        private val api: JellytipApi,
    ) {
        @Volatile
        private var base: String? = null

        suspend fun base(): String =
            base ?: api.companionBase().also {
                base = it
                IptvVodParse.imageBase = it
            }

        /** Base already known (rows parse after the first companion call); null before that. */
        fun baseOrNull(): String? = base

        /**
         * My list on/off for an IPTV title (`POST /v1/iptv/vod/{id}/favourite {on}`). Returns the server's state, or null
         * when it could not be changed (route not deployed yet = 404, offline).
         */
        suspend fun setFavourite(
            id: String,
            on: Boolean,
        ): Boolean? {
            val (code, body) =
                api.userCall("v1/iptv/vod/${URLEncoder.encode(id, "UTF-8")}/favourite", body = """{"on":$on}""") ?: return null
            if (code !in 200..299) {
                com.github.damontecres.wholphin.jellytip.debug.JellytipTrace
                    .log("iptv", "favourite $id on=$on failed: $code")
                return null
            }
            return runCatching { org.json.JSONObject(body).optBoolean("favourite", on) }.getOrDefault(on)
        }

        /** GET v1/iptv/chapters for a film or an episode (parity §5); null = not a film / episode, an older server, offline. */
        suspend fun chapters(t: IptvTarget): IptvChapters? {
            val enc = { v: String -> URLEncoder.encode(v, "UTF-8") }
            val q =
                when {
                    t.vodId != null -> "vod=${enc(t.vodId)}"
                    t.episodeId != null && t.seriesId != null -> "episode=${enc(t.episodeId)}&series=${enc(t.seriesId)}"
                    else -> return null
                }
            val (code, body) = api.userCall("v1/iptv/chapters?$q") ?: return null
            return if (code == 200) IptvChapterSkip.parse(body) else null
        }

        suspend fun detail(id: String): IptvVodDetail? = answer(id, 10_000L).detail

        /** [detail], and when there is none, why. */
        suspend fun answer(
            id: String,
            timeoutMs: Long = PAGE_WAIT_MS,
        ): IptvDetailAnswer {
            val b = base()
            return IptvVodParse.answer(api.userCall("v1/iptv/vod/${URLEncoder.encode(id, "UTF-8")}", timeoutMs = timeoutMs), b, series = ":s:" in id)
        }

        companion object {
            /** The title's page waits this long: the server itself may wait 12 s for a show it has never read, then says why. */
            const val PAGE_WAIT_MS = 15_000L
        }
    }
