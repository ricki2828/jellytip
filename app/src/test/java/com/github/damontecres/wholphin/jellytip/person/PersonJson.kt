package com.github.damontecres.wholphin.jellytip.person

import com.github.damontecres.wholphin.jellytip.search.SearchJson.o
import org.json.JSONArray
import org.json.JSONObject

/** Answers of /v1/people/{id}/credits in the server's own shape (contract-person.md). Every title is made up. */
internal object PersonJson {
    fun iptv(
        n: Int,
        title: String,
        kind: String = "movie",
        tmdb: Int? = n,
    ) = o("id" to "p1:${if (kind == "series") "s" else "m"}:$n", "kind" to kind, "title" to title, "year" to 2014, "tmdbId" to tmdb)

    fun missing(
        n: Int,
        title: String,
        year: Int? = 2019,
        kind: String = "film",
        role: String? = "Actor",
        state: String? = null,
        progress: Int? = null,
    ) = o(
        "kind" to kind,
        "tmdbId" to n,
        "title" to title,
        "year" to year,
        "posterUrl" to "https://image.tmdb.org/t/p/w342/made-up-$n.jpg",
        "role" to role,
        "requested" to state?.let { o("state" to it, "progress" to progress) },
    )

    /** What every server sends. */
    fun old(
        vararg films: JSONObject,
        pending: Boolean = false,
    ) = o("iptv" to o("iptvItems" to JSONArray(films.toList())), "pending" to pending)

    /** A new server's answer to an adult; [missing] null = the key is absent. */
    fun new(
        films: List<JSONObject> = emptyList(),
        series: List<JSONObject> = emptyList(),
        missing: List<JSONObject>? = emptyList(),
        total: Any? = missing?.size,
        canGet: Any? = true,
        pending: Boolean = false,
    ): JSONObject =
        o("iptv" to o("iptvItems" to JSONArray(films), "seriesItems" to JSONArray(series)), "pending" to pending, "canGet" to canGet).apply {
            if (missing != null) put("missing", o("items" to JSONArray(missing), "total" to total))
        }

    fun JSONObject.credits(): PersonCredits = PersonCredits.parse(toString(), "http://localhost")
}
