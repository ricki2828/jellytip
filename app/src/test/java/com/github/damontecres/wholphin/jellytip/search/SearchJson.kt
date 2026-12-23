package com.github.damontecres.wholphin.jellytip.search

import org.json.JSONArray
import org.json.JSONObject

/** Answers of /v1/search in the server's own shape (contract-search.md), with invented titles and channels. */
internal object SearchJson {
    fun uuid(n: Int) = n.toString(16).padStart(32, '0')

    fun o(vararg p: Pair<String, Any?>) = JSONObject().apply { p.forEach { (k, v) -> put(k, v ?: JSONObject.NULL) } }

    fun library(
        n: Int,
        title: String,
        year: Int? = 2019,
        kind: String = "film",
        tmdb: Int? = n,
        via: String? = null,
    ) = o("kind" to kind, "source" to "library", "id" to uuid(n), "title" to title, "year" to year, "tmdbId" to tmdb).apply {
        if (kind == "series") put("seasons", 3)
        if (via != null) put("via", via)
    }

    fun iptv(
        n: Int,
        title: String,
        year: Int? = 2019,
        kind: String = "film",
        tmdb: Int? = n,
        lang: String? = null,
        originalLang: Boolean? = null,
    ) = o("kind" to kind, "source" to "iptv", "iptvId" to "p1:${if (kind == "film") "m" else "s"}:$n", "title" to title, "year" to year, "tmdbId" to tmdb, "poster" to null).apply {
        if (lang != null) put("lang", lang)
        if (originalLang != null) put("originalLang", originalLang)
    }

    fun discover(
        n: Int,
        title: String,
        year: Int? = 2019,
        kind: String = "film",
        requested: JSONObject? = null,
        original: Boolean = false,
    ) = o("kind" to kind, "source" to "discover", "tmdbId" to n, "title" to title, "year" to year, "posterUrl" to null, "requested" to requested).apply {
        if (original) put("original", true)
    }

    fun episode(
        show: Int,
        season: Int,
        episode: Int,
        title: String,
    ) = o("kind" to "episode", "source" to "iptv", "title" to title, "show" to "Salt Harbour", "season" to season, "episode" to episode, "tmdbId" to show, "iptvId" to "p1:s:$show", "poster" to null, "backdrop" to null)

    fun person(
        n: Int,
        name: String,
    ) = o("kind" to "person", "source" to "library", "personId" to uuid(n), "title" to name, "role" to "actor", "filmCount" to 4)

    fun collection(
        n: Int,
        name: String,
    ) = o("kind" to "collection", "source" to "library", "tmdbCollectionId" to n, "title" to name, "inLibrary" to 2, "total" to 3)

    fun list(
        slug: String,
        name: String,
    ) = o("kind" to "list", "slug" to slug, "name" to name, "count" to 12)

    fun channel(
        id: Int,
        name: String,
    ) = o("id" to "p1:$id", "name" to name, "num" to id, "logo" to null, "group" to "Sport")

    fun programme(
        channel: Int,
        title: String,
        startsInMin: Int,
        minutes: Int = 120,
        now: Long = System.currentTimeMillis() / 1000,
    ) = o("kind" to "programme", "title" to title, "start" to now + startsInMin * 60L, "stop" to now + (startsInMin + minutes) * 60L, "channel" to channel(channel, "Harbour Sport $channel"))

    fun channelItem(
        id: Int,
        name: String,
    ) = channel(id, name).put("kind", "channel")

    fun section(
        type: String,
        vararg items: JSONObject,
    ) = o("type" to type, "items" to JSONArray(items.toList()))

    /** The new server. */
    fun grouped(
        q: String,
        vararg sections: JSONObject,
        best: JSONObject? = null,
        canGet: Boolean = true,
        pending: List<String> = emptyList(),
    ): SearchAnswer =
        SearchParse.answer(
            o(
                "q" to q,
                "parsed" to o("text" to q, "filters" to JSONObject()),
                "groups" to JSONArray(),
                "results" to JSONArray(),
                "pending" to JSONArray(pending),
                "canGet" to canGet,
                "best" to best,
                "sections" to JSONArray(sections.toList()),
            ).toString(),
        )

    /** Today's server: `results`, `live` and `channels`, no groups made for the page. */
    fun today(
        q: String,
        results: List<JSONObject> = emptyList(),
        live: List<JSONObject> = emptyList(),
        channels: List<JSONObject> = emptyList(),
        pending: List<String> = emptyList(),
        liveFirst: Boolean? = null,
        extra: JSONObject.() -> Unit = {},
    ): SearchAnswer =
        SearchParse.answer(
            o(
                "q" to q,
                "parsed" to o("text" to q, "filters" to JSONObject()),
                "groups" to JSONArray(),
                "results" to JSONArray(results),
                "live" to JSONArray(live),
                "channels" to JSONArray(channels),
                "pending" to JSONArray(pending),
            ).apply {
                if (liveFirst != null) put("liveFirst", liveFirst)
                extra()
            }.toString(),
        )
}
