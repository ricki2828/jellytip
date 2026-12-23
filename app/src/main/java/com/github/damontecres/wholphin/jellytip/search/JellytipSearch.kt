package com.github.damontecres.wholphin.jellytip.search

import com.github.damontecres.wholphin.jellytip.JellytipApi
import com.github.damontecres.wholphin.jellytip.cards.JellytipSourceMerge
import com.github.damontecres.wholphin.jellytip.cards.JellytipTech
import com.github.damontecres.wholphin.jellytip.discover.DiscoverTitle
import com.github.damontecres.wholphin.jellytip.iptv.IptvChannel
import com.github.damontecres.wholphin.jellytip.iptv.IptvOnNow
import com.github.damontecres.wholphin.jellytip.iptv.IptvParse
import com.github.damontecres.wholphin.jellytip.iptv.IptvSource
import com.github.damontecres.wholphin.jellytip.iptv.IptvVodParse
import com.github.damontecres.wholphin.jellytip.iptv.MatchParse
import org.jellyfin.sdk.model.serializer.toUUID
import org.json.JSONArray
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/*
 * 10x search (companion `GET /v1/search`, contract "Search API" in ~/ai/plans/jellytip-10x.md): fuzzy, plain-English
 * filters echoed back as removable chips, grouped results. A 404 means the server has no search: the app's own page.
 */

/** One parsed filter the user can remove ("1990s", "France", "Crime", "Under 2h", "With Al Pacino", "4K"). */
data class SearchChip(
    val kind: String,
    val label: String,
    /** The raw value, used to find the words that produced it. */
    val value: String,
)

data class SearchPerson(
    val personId: UUID,
    val name: String,
    val role: String,
    val imageTag: String?,
    val filmCount: Int,
)

data class SearchCollection(
    /** 0 for a TV collection (a Collections-hub row, [hubId]). */
    val tmdbId: Int,
    val name: String,
    val inLibrary: Int,
    val total: Int,
    /** TV collections are Collections-hub rows (web d0444d51 4d0ad94f): they open the hub row, not a TMDB page. */
    val hubId: String? = null,
)

data class SearchList(
    val slug: String,
    val name: String,
    val count: Int,
)

data class SearchIptv(
    val id: String,
    val name: String,
    val year: Int?,
    val kind: String,
    val tech: List<String>,
    /** Poster link (resolved to absolute by the service); null = title card. */
    val poster: String? = null,
    val backdrop: String? = null,
    val quality: List<String> = emptyList(),
    val tmdbId: Int? = null,
    val rating: Double? = null,
    val audio: String? = null,
    /** The library item this IPTV title is also in (`libraryId`); null = none or unknown. */
    val libraryId: String? = null,
    /** Every place the title can be played from (`sources`); empty = unknown. */
    val sources: List<IptvSource> = emptyList(),
    /** Phase 1b: ISO 639-1 lowercase language code (e.g. "de") for verified non-English fallback items; null otherwise. */
    val lang: String? = null,
    /** Phase 1b: true when [lang] matches TMDB original_language (optional alongside [lang]). */
    val originalLang: Boolean? = null,
)

/** Phase 1b submit-only trigram near-miss suggestion (`nearMiss[]`, max 2 when `results` is empty). */
data class SearchNearMiss(
    val title: String,
    val year: Int? = null,
    /** "film" | "series" */
    val kind: String = "film",
)

/**
 * One entry of the ranked `results` list (plan jellytip-search-10x "A2/A3"): [kind] film | series | person |
 * collection, [source] library | iptv | discover. Only the fields of its kind/source are set.
 */
data class SearchResult(
    val kind: String,
    val source: String,
    val title: String,
    val year: Int? = null,
    val tmdbId: Int? = null,
    val rating: Double? = null,
    /** Library film/series. */
    val id: UUID? = null,
    val seasons: Int? = null,
    val episodes: Int? = null,
    /** IPTV film/series. */
    val iptvId: String? = null,
    val poster: String? = null,
    val backdrop: String? = null,
    val quality: List<String> = emptyList(),
    val tech: List<String> = emptyList(),
    /** IPTV audio: atmos | 5.1 | stereo (optional). */
    val audio: String? = null,
    /** Discover (admins). */
    val posterUrl: String? = null,
    /** Person. */
    val personId: UUID? = null,
    val role: String? = null,
    val imageTag: String? = null,
    val filmCount: Int = 0,
    /** Collection. */
    val collectionId: Int? = null,
    val inLibrary: Int = 0,
    val total: Int = 0,
    /** A Collections-hub row (TV collections). */
    val hubId: String? = null,
    /** An IPTV result that is also in the library (`libraryId`, a Jellyfin id). */
    val libraryId: String? = null,
    /** `sources` (library first, then IPTV copies); empty = the server sent none. */
    val sources: List<IptvSource> = emptyList(),
    /** Phase 1b: ISO 639-1 lowercase language code on verified non-English IPTV fallback items; null otherwise. */
    val lang: String? = null,
    /** Phase 1b: optional flag when [lang] matches TMDB original_language. */
    val originalLang: Boolean? = null,
    /** Phase 1b: request status on Discover items ("requested" | "downloading" | "in_library" | null). */
    val requested: String? = null,
    /** How far a download has come (percent), with [requested]. */
    val progress: Int? = null,
    /** On a Discover item: what can be played of this title is a foreign dub, this is the original. */
    val original: Boolean = false,
    /** Found through a "person" or a "topic" instead of its own name; null = by name. */
    val via: String? = null,
) {
    val isTitle get() = kind == "film" || kind == "series"

    /** Same entry (the top hit is also first in results). */
    val key get() = "$kind:$source:${id ?: iptvId ?: personId ?: hubId ?: collectionId ?: tmdbId ?: title}"
}

/** A result group in the server's order; only the list matching [type] is filled. */
data class SearchGroup(
    val type: String,
    val total: Int,
    val ids: List<UUID> = emptyList(),
    val people: List<SearchPerson> = emptyList(),
    val collections: List<SearchCollection> = emptyList(),
    val iptv: List<SearchIptv> = emptyList(),
    val discover: List<DiscoverTitle> = emptyList(),
    /** Discover request states by [DiscoverTitle.key] for groups-only answers ("requested" | "downloading" | "in_library"). */
    val discoverRequested: Map<String, String> = emptyMap(),
    val lists: List<SearchList> = emptyList(),
    /** `results` group: library ids (dashless) and IPTV ids in rank order. */
    val order: List<String> = emptyList(),
)

data class SearchAnswer(
    val q: String,
    val text: String,
    val chips: List<SearchChip>,
    val groups: List<SearchGroup>,
    /** Groups still coming (admins' discover): ask again with `types=<them>` ~300 ms later. */
    val pending: List<String>,
    /** The ranked list (newer servers); null = only [groups]. */
    val results: List<SearchResult>? = null,
    val top: SearchResult? = null,
    /** Programmes airing now or in the next 48 h (plan "E"): live first, then by start; replays carry kind "replay". */
    val live: List<IptvOnNow> = emptyList(),
    /** A pure sport / league / team query with live results: "Live & upcoming" goes first. */
    val liveFirst: Boolean = false,
    val channels: List<SearchChannel> = emptyList(),
    /** Phase 1b: true iff IPTV items came from verified non-English fallback (false when omitted by older servers). */
    val nonEnFallback: Boolean = false,
    /** Phase 1b: up to 2 trigram near-miss suggestions on submit when `results` is empty (empty when omitted). */
    val nearMiss: List<SearchNearMiss> = emptyList(),
    /** Search fix 2: the server's normalised words (voice garble rescued, "20-26" -> "2026"); null = none / older server. */
    val qFixed: String? = null,
    /** Search fix 2: nothing found, so ask Chat with this text by itself (submit only); null = none / older server. */
    val escalate: SearchEscalate? = null,
    /** The page's groups as the server made them, in its order; null = this server doesn't, they are built in the app. */
    val sections: List<PageGroup>? = null,
    /** With [sections]: the strong match that can be played. */
    val best: SearchResult? = null,
    /** This person may use Get it; null = the server doesn't say. */
    val canGet: Boolean? = null,
    /** Every film, series, person and collection of an answer, in rank order (what [sections] are built from when the server sends none). */
    val found: List<SearchResult> = emptyList(),
) {
    val isEmpty
        get() =
            live.isEmpty() && channels.isEmpty() &&
                (results == null || results.isEmpty()) &&
                groups.all { it.ids.isEmpty() && it.people.isEmpty() && it.collections.isEmpty() && it.iptv.isEmpty() && it.discover.isEmpty() && it.lists.isEmpty() }

    /**
     * What the page shows after the top hit when [results] exists: "In your library" and "On IPTV" rows (films and
     * shows, rank order, top hit left out), then people, collections, "not available" (discover), then the old
     * Letterboxd lists group if any.
     */
    val rankedGroups: List<SearchGroup>
        get() {
            val r = results ?: return emptyList()
            // One tile per title: the top hit's twin (library or IPTV copy) is not in the row again, and a title in both sources shows once
            val media = SearchRules.mergeResults(r.filter { it.isTitle && it.source != "discover" && it.key != top?.key }, top)
            val people = r.filter { it.kind == "person" && it.personId != null }
            val collections = r.filter { it.kind == "collection" && (it.collectionId != null || it.hubId != null) }
            val discover = r.filter { it.isTitle && it.source == "discover" && (it.tmdbId ?: 0) > 0 && it.key != top?.key }
            // ONE row, the server's rank order across both sources (no "In your library" / "On IPTV" split)
            val shown = media.filter { (it.source == "library" && it.id != null) || (it.source == "iptv" && it.iptvId != null) }
            return listOfNotNull(
                shown.takeIf { it.isNotEmpty() }?.let { m ->
                    SearchGroup(
                        type = "results",
                        total = m.size,
                        ids = m.filter { it.source == "library" }.mapNotNull { it.id },
                        iptv = m.filter { it.source == "iptv" }.map { it.toIptv() },
                        order = m.mapNotNull { if (it.source == "library") it.id?.toString()?.replace("-", "") else it.iptvId },
                    )
                },
                people.takeIf { it.isNotEmpty() }?.let { p ->
                    SearchGroup("people", p.size, people = p.map { SearchPerson(it.personId!!, it.title, it.role ?: "actor", it.imageTag, it.filmCount) })
                },
                collections.takeIf { it.isNotEmpty() }?.let { c ->
                    SearchGroup("collections", c.size, collections = c.map { SearchCollection(it.collectionId ?: 0, it.title, it.inLibrary, it.total, it.hubId) })
                },
                discover.takeIf { it.isNotEmpty() }?.let { d ->
                    SearchGroup(
                        "discover",
                        d.size,
                        discover = d.map { DiscoverTitle(tmdbId = it.tmdbId!!, mediaType = if (it.kind == "series") "tv" else "movie", title = it.title, year = it.year, posterUrl = it.posterUrl) },
                    )
                },
            ) + groups.filter { it.type == "lists" && it.lists.isNotEmpty() }
        }
}

fun SearchResult.toIptv() =
    SearchIptv(
        id = iptvId.orEmpty(),
        name = title,
        year = year,
        kind = if (kind == "series") "series" else "movie",
        tech = tech,
        poster = poster,
        backdrop = backdrop,
        quality = quality,
        tmdbId = tmdbId,
        rating = rating,
        audio = audio,
        libraryId = libraryId,
        sources = sources,
        lang = lang,
        originalLang = originalLang,
    )

/** A channel whose name matched (`channels`, plan jellytip-search-10x "E"): OK tunes it. */
data class SearchChannel(
    val channel: IptvChannel,
    /** What is on now, when the guide knows. */
    val nowTitle: String?,
    val nowPhase: String?,
)

data class SearchSuggest(
    val recent: List<String>,
    val suggested: List<String>,
)

object SearchParse {
    private fun JSONObject.str(key: String): String? = if (!has(key) || isNull(key)) null else optString(key).takeIf { it.isNotBlank() && it != "null" }

    /** Server `/v1/search` Discover `requested` is an object `{"state":"requested"|"downloading"|"in_library","progress"?}` (or null); keep string fallback. */
    private fun JSONObject.requestedState(): String? {
        if (!has("requested") || isNull("requested")) return null
        optJSONObject("requested")?.let { obj ->
            return obj.str("state")
        }
        return str("requested")
    }

    /** A TV hub (collection row) or Discover ("Get it") title is never the Top match (web d0444d51, spec-1b §3.2). */
    private fun SearchResult.eligibleForTop(): Boolean = hubId == null && source != "discover"

    private fun JSONObject.objects(key: String): List<JSONObject> {
        val a = optJSONArray(key) ?: return emptyList()
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }
    }

    private fun strings(a: JSONArray?): List<String> = if (a == null) emptyList() else (0 until a.length()).mapNotNull { a.optString(it).takeIf { s -> s.isNotBlank() } }

    private fun uuid(s: String?): UUID? = s?.let { runCatching { it.toUUID() }.getOrNull() }

    fun chips(filters: JSONObject?): List<SearchChip> {
        filters ?: return emptyList()
        return buildList {
            filters.str("decade")?.toIntOrNull()?.let { add(SearchChip("decade", "${it}s", it.toString())) }
            filters.str("country")?.let { add(SearchChip("country", countryName(it), it)) }
            filters.str("language")?.let { add(SearchChip("language", languageName(it), it)) }
            filters.str("genre")?.let { add(SearchChip("genre", it, it)) }
            filters.str("runtimeMax")?.toIntOrNull()?.let { add(SearchChip("runtime", "Under ${runtimeText(it)}", it.toString())) }
            if (filters.optBoolean("unwatched", false)) add(SearchChip("unwatched", "Unwatched", "true"))
            val person = filters.optJSONObject("person")?.str("name") ?: filters.str("person")
            person?.let { add(SearchChip("person", "With $it", it)) }
            val tech = filters.optJSONArray("tech")?.let { strings(it) } ?: listOfNotNull(filters.str("tech"))
            tech.forEach { add(SearchChip("tech", it.uppercase(Locale.ROOT).replace("DOLBY VISION", "Dolby Vision"), it)) }
        }
    }

    private fun runtimeText(min: Int) = if (min % 60 == 0) "${min / 60}h" else "$min min"

    private fun countryName(code: String): String =
        if (code.length == 2) Locale("", code.uppercase(Locale.ROOT)).getDisplayCountry(Locale.ENGLISH).ifBlank { code } else code

    private fun languageName(code: String): String =
        if (code.length == 2) Locale(code.lowercase(Locale.ROOT)).getDisplayLanguage(Locale.ENGLISH).ifBlank { code } else code

    /** [resolve] turns relative companion paths (channel logos) into absolute links. */
    fun answer(
        json: String,
        resolve: (String) -> String? = { it },
    ): SearchAnswer {
        val root = JSONObject(json)
        val parsed = root.optJSONObject("parsed")
        com.github.damontecres.wholphin.jellytip.cards.JellytipTech.setAll(root.optJSONObject("techs"))
        com.github.damontecres.wholphin.jellytip.JellytipLogoTint.setStyles(root.optJSONObject("logoStyles"))
        com.github.damontecres.wholphin.jellytip.cards.JellytipThumbTitles.markUntitled(strings(root.optJSONArray("untitled")).mapNotNull(::uuid))
        val groups =
            root.objects("groups").mapNotNull { g ->
                val type = g.str("type") ?: return@mapNotNull null
                val items = g.objects("items")
                val total = g.optInt("total", items.size)
                when (type) {
                    "films", "shows" -> SearchGroup(type, total, ids = items.mapNotNull { uuid(it.str("id")) })
                    "people" ->
                        SearchGroup(
                            type,
                            total,
                            people =
                                items.mapNotNull {
                                    SearchPerson(
                                        uuid(it.str("personId")) ?: return@mapNotNull null,
                                        it.str("name").orEmpty(),
                                        it.str("role") ?: "actor",
                                        it.str("imageTag"),
                                        it.optInt("filmCount", 0),
                                    )
                                },
                        )
                    "collections" ->
                        SearchGroup(
                            type,
                            total,
                            collections =
                                items.mapNotNull {
                                    val id = it.optInt("tmdbCollectionId", 0).takeIf { n -> n > 0 }
                                    val hub = it.str("hubId")
                                    if (id == null && hub == null) return@mapNotNull null
                                    SearchCollection(id ?: 0, it.str("name").orEmpty(), it.optInt("inLibrary", 0), it.optInt("total", 0), hub)
                                },
                        )
                    "iptv" ->
                        SearchGroup(
                            type,
                            total,
                            iptv =
                                items.mapNotNull {
                                    SearchIptv(
                                        id = it.str("iptvId") ?: it.str("id") ?: return@mapNotNull null,
                                        name = it.str("name") ?: it.str("title").orEmpty(),
                                        year = it.optInt("year", 0).takeIf { y -> y > 0 },
                                        kind = it.str("kind") ?: "movie",
                                        tech = strings(it.optJSONArray("tech")),
                                        poster = it.str("poster") ?: it.str("posterUrl"),
                                        backdrop = it.str("backdrop"),
                                        quality = strings(it.optJSONArray("quality")),
                                        tmdbId = it.optInt("tmdbId", 0).takeIf { n -> n > 0 },
                                        rating = if (it.isNull("rating")) null else it.optDouble("rating").takeIf { d -> !d.isNaN() && d > 0 },
                                        lang = it.str("lang"),
                                        originalLang = it.opt("originalLang") as? Boolean,
                                    )
                                },
                        )
                    "discover" -> {
                        val reqMap = LinkedHashMap<String, String>()
                        val titles =
                            items.mapNotNull {
                                val t =
                                    DiscoverTitle(
                                        tmdbId = it.optInt("tmdbId", 0).takeIf { n -> n > 0 } ?: return@mapNotNull null,
                                        mediaType = it.str("mediaType") ?: "movie",
                                        title = it.str("title").orEmpty(),
                                        year = it.optInt("year", 0).takeIf { y -> y > 0 },
                                        posterUrl = it.str("posterUrl"),
                                    )
                                it.requestedState()?.let { st -> reqMap[t.key] = st }
                                t
                            }
                        SearchGroup(type, total, discover = titles, discoverRequested = reqMap)
                    }
                    "lists" ->
                        SearchGroup(
                            type,
                            total,
                            lists = items.mapNotNull { SearchList(it.str("slug") ?: return@mapNotNull null, it.str("name").orEmpty(), it.optInt("count", 0)) },
                        )
                    else -> null
                }
            }
        val results = root.optJSONArray("results")?.let { a -> (0 until a.length()).mapNotNull { result(a.optJSONObject(it)) } }
        return SearchAnswer(
            q = root.str("q").orEmpty(),
            text = parsed?.str("text").orEmpty(),
            chips = chips(parsed?.optJSONObject("filters")),
            groups = groups,
            pending = strings(root.optJSONArray("pending")),
            results = results,
            // A TV hub (collection row) or Discover ("Get it") title is never the Top match (web d0444d51, spec-1b §3.2)
            top = result(root.optJSONObject("top"))?.takeIf { it.eligibleForTop() } ?: results?.firstOrNull { it.eligibleForTop() },
            live = live(groupItems(root, "live") ?: root.optJSONArray("live"), resolve),
            liveFirst =
                if (root.has("liveFirst")) {
                    root.optBoolean("liveFirst", false)
                } else {
                    parsed?.optJSONObject("filters")?.let { it.str("sport") != null || it.str("league") != null } == true
                },
            channels = channels(groupItems(root, "channels") ?: root.optJSONArray("channels"), resolve),
            nonEnFallback = root.optBoolean("nonEnFallback", false),
            nearMiss =
                root.objects("nearMiss").mapNotNull { m ->
                    val title = m.str("title") ?: return@mapNotNull null
                    SearchNearMiss(
                        title = title,
                        year = m.optInt("year", 0).takeIf { y -> y > 0 },
                        kind = m.str("kind") ?: "film",
                    )
                }.take(2),
            qFixed = SearchFix.parseQFixed(root),
            escalate = SearchFix.parseEscalate(root),
            sections = sections(root, resolve),
            best = result(root.optJSONObject("best")),
            canGet = root.opt("canGet") as? Boolean,
            found = found(root, results),
        )
    }

    private fun sections(
        root: JSONObject,
        resolve: (String) -> String?,
    ): List<PageGroup>? {
        if (root.optJSONArray("sections") == null) return null
        return root.objects("sections").mapNotNull { s ->
            val type = GroupType.of(s.str("type")) ?: return@mapNotNull null
            PageGroup(type, s.objects("items").mapNotNull { pageItem(it, resolve) })
        }
    }

    /** One entry of a section; null when it lacks what it needs to open. */
    private fun pageItem(
        o: JSONObject,
        resolve: (String) -> String?,
    ): PageItem? =
        when (o.str("kind")) {
            "programme" -> live(JSONArray().put(o), resolve).firstOrNull()?.let { PageItem.Programme(it) }
            "channel" -> channels(JSONArray().put(o), resolve).firstOrNull()?.let { PageItem.Channel(it) }
            "list" -> o.str("slug")?.let { slug -> o.str("name")?.let { PageItem.Listed(SearchList(slug, it, o.optInt("count", 0))) } }
            "episode" -> episode(o)
            "person" -> result(o)?.let { PageItem.Person(it) }
            "collection" -> result(o)?.let { PageItem.Collection(it) }
            "film", "series" -> result(o)?.let { PageItem.Title(it) }
            else -> null
        }

    private fun episode(o: JSONObject): PageItem.Episode? {
        val showId = o.str("iptvId")?.takeIf { it.split(':').getOrNull(1) == "s" } ?: return null // the server finds episodes on IPTV only
        val season = o.optInt("season", -1).takeIf { it >= 0 } ?: return null
        return PageItem.Episode(
            SearchEpisode(
                showId = showId,
                title = o.str("title") ?: return null,
                show = o.str("show"),
                season = season,
                episode = o.optInt("episode", -1).takeIf { it >= 0 },
                poster = o.str("poster"),
            ),
        )
    }

    /** Titles that are not here come in a group of their own; before `results` there were only groups. */
    private fun found(
        root: JSONObject,
        results: List<SearchResult>?,
    ): List<SearchResult> {
        fun of(
            type: String,
            source: String,
            kind: (JSONObject) -> String,
        ): List<SearchResult> =
            root
                .objects("groups")
                .filter { it.str("type") == type }
                .flatMap { it.objects("items") }
                .mapNotNull { o ->
                    val x = JSONObject(o.toString()).put("source", source).put("kind", kind(o))
                    if (source == "iptv" && o.str("iptvId") == null) x.put("iptvId", o.str("id"))
                    result(x)
                }
        val more = of("discover", "discover") { if (it.str("mediaType") == "tv") "series" else "film" }
        if (results != null) return results + more
        return of("films", "library") { "film" } +
            of("shows", "library") { "series" } +
            of("iptv", "iptv") { if (it.str("kind") == "series") "series" else "film" } +
            of("people", "library") { "person" } +
            of("collections", "library") { "collection" } +
            more
    }

    /** `live` / `channels` are top-level arrays; an older build sent them as groups. */
    private fun groupItems(
        root: JSONObject,
        type: String,
    ): JSONArray? = root.objects("groups").firstOrNull { it.str("type") == type }?.optJSONArray("items")

    /** `live[]`: `{title, start, stop, phase?, startsAt?, matchInfo?, sportName?, league?, replay?, channel, alternateChannels?}`. */
    fun live(
        a: JSONArray?,
        resolve: (String) -> String?,
    ): List<IptvOnNow> {
        a ?: return emptyList()
        val now = System.currentTimeMillis() / 1000
        val seen = HashSet<String>()
        return (0 until a.length())
            .mapNotNull { i ->
                val o = a.optJSONObject(i) ?: return@mapNotNull null
                val ch = o.optJSONObject("channel")?.let { IptvParse.channel(it, resolve) } ?: return@mapNotNull null
                val title = o.str("title") ?: return@mapNotNull null
                val start = o.optLong("start", 0L).takeIf { it > 0 } ?: return@mapNotNull null
                val stop = o.optLong("stop", 0L).takeIf { it > start } ?: return@mapNotNull null
                if (!seen.add("${ch.id}|$start")) return@mapNotNull null
                val alts = o.objects("alternateChannels").mapNotNull { IptvParse.channel(it, resolve) }.filter { it.id != ch.id }
                val match = MatchParse.match(o.optJSONObject("matchInfo"), resolve)
                val phase = o.str("phase")
                IptvOnNow(
                    channel = ch,
                    title = title,
                    start = start,
                    stop = stop,
                    sport = match != null || o.str("sportName") != null || o.str("league") != null,
                    kind =
                        when {
                            o.optBoolean("replay", false) -> "replay"
                            now in start until stop -> "live"
                            else -> null
                        },
                    alternates = alts,
                    league = o.str("league") ?: match?.league,
                    sportName = o.str("sportName"),
                    // "live" | "upcoming" from search; "pre" (holding screen before the real start) keeps the pre-game pill
                    phase = phase?.takeIf { it == "pre" },
                    startsAt = IptvParse.isoSeconds(o.str("startsAt")),
                    match = match,
                )
            }.take(30)
    }

    /** `channels[]`: `{id, name, num, logo, group, quality?, now: {title, phase?}}`. */
    fun channels(
        a: JSONArray?,
        resolve: (String) -> String?,
    ): List<SearchChannel> {
        a ?: return emptyList()
        val seen = HashSet<String>()
        return (0 until a.length())
            .mapNotNull { i ->
                val o = a.optJSONObject(i) ?: return@mapNotNull null
                val ch = IptvParse.channel(o, resolve) ?: return@mapNotNull null
                if (!seen.add(ch.id)) return@mapNotNull null
                val now = o.optJSONObject("now")
                SearchChannel(ch, now?.str("title"), now?.str("phase"))
            }.take(20)
    }

    fun result(o: JSONObject?): SearchResult? {
        o ?: return null
        val kind = o.str("kind") ?: return null
        val title = o.str("title") ?: o.str("name") ?: return null
        val r =
            SearchResult(
                kind = kind,
                source = o.str("source") ?: "library",
                title = title,
                year = o.optInt("year", 0).takeIf { it > 0 },
                tmdbId = o.optInt("tmdbId", 0).takeIf { it > 0 },
                rating = if (o.isNull("rating")) null else o.optDouble("rating").takeIf { !it.isNaN() && it > 0 },
                id = uuid(o.str("id")),
                seasons = o.optInt("seasons", 0).takeIf { it > 0 },
                episodes = o.optInt("episodes", 0).takeIf { it > 0 },
                iptvId = o.str("iptvId"),
                poster = o.str("poster"),
                backdrop = o.str("backdrop"),
                quality = strings(o.optJSONArray("quality")),
                tech = strings(o.optJSONArray("tech")),
                audio = o.str("audio"),
                posterUrl = o.str("posterUrl"),
                personId = uuid(o.str("personId")),
                role = o.str("role"),
                imageTag = o.str("imageTag"),
                filmCount = o.optInt("filmCount", 0),
                collectionId = o.optInt("tmdbCollectionId", 0).takeIf { it > 0 },
                inLibrary = o.optInt("inLibrary", 0),
                total = o.optInt("total", 0),
                hubId = o.str("hubId"),
                libraryId = o.str("libraryId"),
                sources = IptvVodParse.sources(o.optJSONArray("sources")),
                lang = o.str("lang"),
                originalLang = o.opt("originalLang") as? Boolean,
                requested = o.requestedState(),
                progress = o.optJSONObject("requested")?.let { q -> if (q.isNull("progress")) null else q.optInt("progress", -1).takeIf { it in 0..100 } },
                original = o.optBoolean("original", false),
                via = o.str("via"),
            )
        // An entry the client can't open is dropped
        val openable =
            when {
                kind == "person" -> r.personId != null
                kind == "collection" -> r.collectionId != null || r.hubId != null
                r.source == "library" -> r.id != null
                r.source == "iptv" -> r.iptvId != null
                r.source == "discover" -> r.tmdbId != null
                else -> false
            }
        return r.takeIf { openable }
    }

    fun suggest(json: String): SearchSuggest {
        val root = JSONObject(json)
        return SearchSuggest(strings(root.optJSONArray("recent")), strings(root.optJSONArray("suggested")))
    }
}

/**
 * One focusable card in the zero-result / fallback [RecoveryRow] (spec-1b §3.2 & §4.3).
 * Strict order: NonEnIptv -> AskChat -> NearMiss -> GetIt -> Clear (first focus NEVER lands on GetIt).
 */
sealed interface SearchRecoveryItem {
    val key: String

    data class NonEnIptv(
        val result: SearchResult,
    ) : SearchRecoveryItem {
        override val key: String get() = "recovery:iptv:${result.iptvId ?: result.title}"
    }

    data class AskChat(
        val query: String,
    ) : SearchRecoveryItem {
        override val key: String get() = "recovery:ask"
    }

    data class NearMiss(
        val item: SearchNearMiss,
    ) : SearchRecoveryItem {
        override val key: String get() = "recovery:near:${item.kind}:${item.title}:${item.year ?: 0}"
    }

    data class GetIt(
        val title: DiscoverTitle,
        val requested: String? = null,
    ) : SearchRecoveryItem {
        override val key: String get() = "recovery:getit:${title.key}"
    }

    data object Clear : SearchRecoveryItem {
        override val key: String get() = "recovery:clear"
    }
}

/** Removing a chip: drop the words that produced it from the query (pure; unit tested). */
object SearchRules {
    /** Build the `/v1/search` relative path; sets `submit=1` ONLY on submit fallback (never while typing). */
    fun searchPath(
        q: String,
        limit: Int,
        types: String? = null,
        submit: Boolean = false,
    ): String =
        "v1/search?q=${URLEncoder.encode(q, "UTF-8")}&limit=$limit" +
            (types?.let { "&types=$it" } ?: "") +
            (if (submit) "&submit=1" else "")

    /** Human-readable English display name for an ISO 639-1 code ("de" -> "German"). */
    fun languageName(code: String): String {
        val c = code.trim().lowercase(Locale.ROOT)
        return if (c.length == 2) Locale(c).getDisplayLanguage(Locale.ENGLISH).ifBlank { c.uppercase(Locale.ROOT) } else c.uppercase(Locale.ROOT)
    }

    /** Subtitle for a verified non-English IPTV fallback card: never claims English subtitles. */
    fun nonEnIptvSubtitle(r: SearchResult): String {
        val langName = r.lang?.trim()?.takeIf { it.isNotEmpty() }?.let { languageName(it) }
        return when {
            langName != null && r.originalLang == true -> "On IPTV · $langName original"
            langName != null -> "On IPTV · $langName"
            else -> "On IPTV"
        }
    }

    /**
     * Single badge slot priority for search cards (spec-1b §4.3): Get it / Requested > language (DE) > IPTV > 4K.
     * Always returns at most ONE badge.
     */
    fun resultBadge(
        r: SearchResult,
        tech: Set<String> = emptySet(),
    ): String? =
        when (r.source) {
            "discover" ->
                when (r.requested) {
                    "requested" -> "Requested"
                    "downloading" -> "Downloading"
                    "in_library" -> "In library"
                    else -> "Get it"
                }

            "iptv" -> r.lang?.trim()?.takeIf { it.isNotEmpty() }?.uppercase(Locale.ROOT) ?: "IPTV"

            "library" -> {
                val is4k =
                    JellytipTech.UHD in tech ||
                        tech.any { it.equals("4k", ignoreCase = true) || it.equals("uhd", ignoreCase = true) || it.equals("2160p", ignoreCase = true) }
                if (is4k) "4K" else null
            }

            else -> null
        }

    /**
     * True when the search answer has no normal library / English IPTV / live hits and should render the focusable
     * [RecoveryRow] (empty, non-English IPTV fallback only, or discover-only so first focus never lands on Get it).
     */
    fun isRecoveryAnswer(a: SearchAnswer): Boolean {
        if (a.isEmpty) return a.pending.isEmpty()
        if (a.live.isNotEmpty() || a.channels.isNotEmpty()) return false
        val r = a.results
        if (r != null) {
            if (a.nonEnFallback && r.none { it.source == "library" }) return true
            return r.all { it.source == "discover" }
        }
        val nonEmpty = a.groups.filter { it.ids.isNotEmpty() || it.people.isNotEmpty() || it.collections.isNotEmpty() || it.iptv.isNotEmpty() || it.discover.isNotEmpty() || it.lists.isNotEmpty() }
        if (a.nonEnFallback && nonEmpty.none { it.type in setOf("films", "shows", "people", "collections", "lists") }) return true
        return nonEmpty.isNotEmpty() && nonEmpty.all { it.type == "discover" }
    }

    /**
     * Focusable recovery items in strict spec-1b §4.3 order:
     * non-EN IPTV -> Ask Chat -> nearMiss -> Get it -> Clear.
     * First item is ALWAYS NonEnIptv or AskChat, NEVER GetIt.
     */
    fun recoveryItems(
        a: SearchAnswer,
        query: String,
    ): List<SearchRecoveryItem> {
        val q = query.trim().ifBlank { a.q }
        val nonEnIptv: List<SearchResult> =
            if (a.results != null) {
                a.results.filter { it.source == "iptv" && !it.lang.isNullOrBlank() }
            } else {
                a.groups
                    .filter { it.type == "iptv" }
                    .flatMap { it.iptv }
                    .filter { !it.lang.isNullOrBlank() }
                    .map { i ->
                        SearchResult(
                            kind = if (i.kind == "series") "series" else "film",
                            source = "iptv",
                            title = i.name,
                            year = i.year,
                            tmdbId = i.tmdbId,
                            rating = i.rating,
                            iptvId = i.id,
                            poster = i.poster,
                            backdrop = i.backdrop,
                            quality = i.quality,
                            tech = i.tech,
                            audio = i.audio,
                            libraryId = i.libraryId,
                            sources = i.sources,
                            lang = i.lang,
                            originalLang = i.originalLang,
                        )
                    }
            }
        val discoverItems: List<SearchRecoveryItem.GetIt> =
            if (a.results != null) {
                a.results
                    .filter { it.source == "discover" && (it.tmdbId ?: 0) > 0 }
                    .map { r ->
                        SearchRecoveryItem.GetIt(
                            title =
                                DiscoverTitle(
                                    tmdbId = r.tmdbId!!,
                                    mediaType = if (r.kind == "series") "tv" else "movie",
                                    title = r.title,
                                    year = r.year,
                                    rating = r.rating,
                                    posterUrl = r.posterUrl,
                                ),
                            requested = r.requested,
                        )
                    }
            } else {
                a.groups
                    .filter { it.type == "discover" }
                    .flatMap { g -> g.discover.map { SearchRecoveryItem.GetIt(title = it, requested = g.discoverRequested[it.key]) } }
            }
        return buildList {
            nonEnIptv.forEach { add(SearchRecoveryItem.NonEnIptv(it)) }
            add(SearchRecoveryItem.AskChat(q))
            a.nearMiss.forEach { add(SearchRecoveryItem.NearMiss(it)) }
            discoverItems.forEach { add(it) }
            add(SearchRecoveryItem.Clear)
        }
    }

    /**
     * Display order (Ricki 30-Oct: "iptv content should be in search below standard stuff"): library groups in the
     * server's order, then "On your IPTV", then "Not in the library". Stable, so server order holds within a band.
     */
    fun displayOrder(groups: List<SearchGroup>): List<SearchGroup> =
        groups.sortedBy {
            when (it.type) {
                "iptv" -> 1
                "discover" -> 2
                else -> 0
            }
        }

    /** A title result as the merge sees it: library (Jellyfin id) or IPTV; anything else is not mergeable (null). */
    private fun SearchResult.mergeEntry(): JellytipSourceMerge.Entry<SearchResult>? {
        val k =
            when (kind) {
                "film" -> "movie"
                "series" -> "series"
                else -> null
            }
        return when {
            source == "library" && id != null -> JellytipSourceMerge.Entry(this, lib = JellytipSourceMerge.LibRef(id.toString(), k, tmdbId))
            source == "iptv" && iptvId != null ->
                JellytipSourceMerge.Entry(this, iptv = JellytipSourceMerge.IptvRef(iptvId, k, tmdbId, libraryId, sources, quality, tech))
            else -> null
        }
    }

    /** True when [a] and [b] are the same title in two sources (or two IPTV copies): merging the pair drops one of them. */
    fun sameTitle(
        a: SearchResult,
        b: SearchResult,
    ): Boolean {
        val ea = a.mergeEntry() ?: return false
        val eb = b.mergeEntry() ?: return false
        return JellytipSourceMerge.merge(listOf(ea, eb)).entries.size == 1
    }

    /**
     * The title results of the ranked list ([media], rank order, top hit already removed by key) without the [top] hit's
     * twins (the same title in either source). Library <-> IPTV twins inside the row are NOT dropped here: the row's merge does
     * that against the library items that actually loaded, so a failed library load never hides an IPTV title.
     */
    fun mergeResults(
        media: List<SearchResult>,
        top: SearchResult? = null,
    ): List<SearchResult> {
        return if (top == null) media else media.filterNot { sameTitle(top, it) }
    }

    private val decadeWords = Regex("""\b(?:19|20)?\d0'?s\b""", RegexOption.IGNORE_CASE)
    private val techWords = Regex("""\b(?:4k|uhd|dolby atmos|atmos|dolby vision|dv|hdr10\+?|hdr|imax)\b""", RegexOption.IGNORE_CASE)
    private val runtimeWords = Regex("""\b(?:under|less than|shorter than)\s+\d+\s*(?:h|hrs?|hours?|m|mins?|minutes?)\b|\bshort\b""", RegexOption.IGNORE_CASE)
    private val unwatchedWords = Regex("""\b(?:unwatched|new to me|not seen)\b""", RegexOption.IGNORE_CASE)

    fun removeChip(
        q: String,
        text: String,
        chip: SearchChip,
        all: List<SearchChip>,
    ): String {
        val out =
            when (chip.kind) {
                "decade" -> q.replace(decadeWords, " ")
                "tech" -> q.replace(Regex("""(?<![\w])""" + Regex.escape(chip.value) + """(?![\w])""", RegexOption.IGNORE_CASE), " ")
                "runtime" -> q.replace(runtimeWords, " ")
                "unwatched" -> q.replace(unwatchedWords, " ")
                "person" -> q.replace(Regex("""\b(?:with|starring|directed by|by)?\s*""" + Regex.escape(chip.value), RegexOption.IGNORE_CASE), " ")
                "genre" -> q.replace(Regex("""\b""" + Regex.escape(chip.value.lowercase(Locale.ROOT).take(5)) + """\w*""", RegexOption.IGNORE_CASE), " ")
                else -> leftover(q, text, all.filter { it != chip && it.kind !in setOf("country", "language") })
            }
        val tidy = tidy(out)
        // Nothing matched: rebuild from the plain text and the chips that stay
        return if (tidy.equals(tidy(q), ignoreCase = true)) {
            tidy((listOf(text) + all.filter { it != chip }.map { it.label.lowercase(Locale.ROOT) }).joinToString(" "))
        } else {
            tidy
        }
    }

    /** Country/language chips: the words that are neither the plain text nor another filter's words. */
    private fun leftover(
        q: String,
        text: String,
        others: List<SearchChip>,
    ): String {
        val keep = text.lowercase(Locale.ROOT).split(Regex("""\s+""")).filter { it.isNotBlank() }.toSet()
        val otherWords =
            Regex("""\b(?:with|starring|directed|by|under|less|than|short|unwatched|new|to|me)\b""", RegexOption.IGNORE_CASE)
        return q
            .split(Regex("""\s+"""))
            .filter { w ->
                val lw = w.lowercase(Locale.ROOT)
                lw in keep || decadeWords.matches(w) || techWords.matches(w) || otherWords.matches(w) || w.any { it.isDigit() } ||
                    others.any { lw.isNotEmpty() && it.label.lowercase(Locale.ROOT).contains(lw) }
            }.joinToString(" ")
    }

    private fun tidy(s: String) = s.replace(Regex("""\s+"""), " ").trim()
}

@Singleton
class JellytipSearchService
    @Inject
    constructor(
        private val api: JellytipApi,
    ) {
        /** null = not asked yet; false = the server has no search (404): the app's own search page. */
        @Volatile
        var available: Boolean? = null
            private set

        private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

        /** Recent + suggested; also decides [available]. Null when unavailable. */
        suspend fun suggest(): SearchSuggest? {
            val res = api.userCall("v1/search/suggest", timeoutMs = 5_000)
            // Unreachable is not "no search": [available] stays as it was, so the next visit asks again (only a 404 means missing)
            if (res == null) return null
            if (res.first == 404) {
                available = false
                return null
            }
            if (res.first != 200) return null
            available = true
            return runCatching { SearchParse.suggest(res.second) }.getOrNull()
        }

        /** Null = failed; marks [available] false on 404. [submit]=true ONLY on submit fallback (never while typing). */
        suspend fun search(
            q: String,
            types: String? = null,
            submit: Boolean = false,
        ): SearchAnswer? {
            val path = SearchRules.searchPath(q, LIMIT, types, submit)
            val (code, body) = api.userCall(path, timeoutMs = 8_000) ?: return null
            if (code == 404) {
                available = false
                return null
            }
            if (code != 200) return null
            // Channel logos are relative companion paths (provider URLs are refused, as in the guide)
            val base = runCatching { api.companionBase() }.getOrNull()
            val logo: (String) -> String? = { rel ->
                if (base == null || Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:").containsMatchIn(rel) || rel.startsWith("//")) null else "$base/${rel.trimStart('/')}"
            }
            val a = runCatching { SearchParse.answer(body, logo) }.getOrNull() ?: return null
            suspend fun img(u: String?) = u?.let { api.resolveUrl(it) }
            suspend fun SearchResult.resolved() = if (source == "iptv" || kind == "collection") copy(poster = img(poster), backdrop = img(backdrop)) else this
            return a.copy(
                groups =
                    a.groups.map { g ->
                        if (g.iptv.none { it.poster != null }) g else g.copy(iptv = g.iptv.map { it.copy(poster = img(it.poster)) })
                    },
                results = a.results?.map { it.resolved() },
                top = a.top?.resolved(),
                best = a.best?.resolved(),
                found = a.found.map { it.resolved() },
                sections =
                    a.sections?.map { g ->
                        g.copy(
                            items =
                                g.items.map { it ->
                                    when (it) {
                                        is PageItem.Title -> it.copy(r = it.r.resolved())
                                        is PageItem.Collection -> it.copy(r = it.r.resolved())
                                        is PageItem.Episode -> it.copy(e = it.e.copy(poster = img(it.e.poster)))
                                        else -> it
                                    }
                                },
                        )
                    },
            )
        }

        /** [search] as the Search page's run asks it (SearchRun). */
        suspend fun ask(
            q: String,
            types: String?,
            submit: Boolean,
        ): Asked {
            val a = search(q, types, submit)
            return when {
                a != null -> Asked.Ok(a)
                available == false -> Asked.Missing
                else -> Asked.Failed
            }
        }

        /** One box: false once /v1/find answered 404 (an older server): submits then search plainly. */
        @Volatile
        var findAvailable: Boolean? = null

        @Volatile
        private var findAbsentAt = 0L
        private val FIND_RETRY_MS = 15 * 60_000L

        /**
         * One box (FindFlow): the server's search / chat / both decision for a submitted [q], with the search body resolved like
         * [search]. Null = no route (404, remembered) or a failure; the caller searches plainly. Only a 404 means "absent".
         */
        suspend fun find(q: String): FindDecision? {
            // A 404 is remembered for 15 min (not for the life of the app): a server upgrade is picked up without a restart
            if (findAvailable == false && android.os.SystemClock.elapsedRealtime() - findAbsentAt < FIND_RETRY_MS) return null
            val (code, body) = api.userCall("v1/find?q=${enc(q)}&limit=$LIMIT", timeoutMs = 8_000) ?: return null
            if (code == 404) {
                findAvailable = false
                findAbsentAt = android.os.SystemClock.elapsedRealtime()
                return null
            }
            if (code != 200) return null
            findAvailable = true
            val base = runCatching { api.companionBase() }.getOrNull()
            val logo: (String) -> String? = { rel ->
                if (base == null || Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:").containsMatchIn(rel) || rel.startsWith("//")) null else "$base/${rel.trimStart('/')}"
            }
            val d = FindParse.decision(body) { runCatching { SearchParse.answer(it, logo) }.getOrNull() } ?: return null
            val a = d.search ?: return d
            suspend fun img(u: String?) = u?.let { api.resolveUrl(it) }
            suspend fun SearchResult.resolved() = if (source == "iptv" || kind == "collection") copy(poster = img(poster), backdrop = img(backdrop)) else this
            return d.copy(
                search =
                    a.copy(
                        groups = a.groups.map { g -> if (g.iptv.none { it.poster != null }) g else g.copy(iptv = g.iptv.map { it.copy(poster = img(it.poster)) }) },
                        results = a.results?.map { it.resolved() },
                        top = a.top?.resolved(),
                    ),
            )
        }

        /** Best effort, once per decision id (FindFlow decides when). */
        fun findFeedback(
            id: String,
            switched: FindSwitch,
        ) {
            clickScope.launch {
                val res = runCatching { api.userCall("v1/find/feedback", JSONObject().put("id", id).put("switched", switched.wire).toString(), timeoutMs = 5_000) }.getOrNull()
                com.github.damontecres.wholphin.jellytip.debug.JellytipTrace.log("search", "find feedback ${switched.wire} -> ${res?.first}")
            }
        }

        private val clickScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)

        /**
         * Click log (plan jellytip-search-10x, "Click log"): `POST v1/search/click {q, kind, id, pos, source?, tmdbId?}`,
         * [pos] 1-based in `results` (the top hit = 1). Fire-and-forget: never awaited, failures ignored.
         */
        fun logClick(
            q: String,
            r: SearchResult,
            pos: Int,
        ) {
            val id = r.id?.toString() ?: r.iptvId ?: r.personId?.toString() ?: r.collectionId?.toString() ?: r.tmdbId?.toString() ?: return
            val body =
                JSONObject()
                    .put("q", q)
                    .put("kind", r.kind)
                    .put("id", id)
                    .put("pos", pos)
                    .put("source", r.source)
                    .apply { r.tmdbId?.let { put("tmdbId", it) } }
                    .toString()
            clickScope.launch {
                val res = runCatching { api.userCall("v1/search/click", body, timeoutMs = 5_000) }.getOrNull()
                com.github.damontecres.wholphin.jellytip.debug.JellytipTrace.log("search", "click ${r.kind} pos=$pos -> ${res?.first}")
            }
        }

        suspend fun recordRecent(q: String) {
            if (q.isBlank()) return
            api.userCall("v1/search/recent", JSONObject().put("q", q).toString())
        }

        suspend fun clearRecent() {
            api.userCall("v1/search/recent", JSONObject().put("clear", true).toString())
        }

        companion object {
            private const val LIMIT = 12
        }
    }
