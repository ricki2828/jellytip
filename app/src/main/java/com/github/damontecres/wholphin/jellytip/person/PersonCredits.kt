package com.github.damontecres.wholphin.jellytip.person

import com.github.damontecres.wholphin.jellytip.JellytipBackoff
import com.github.damontecres.wholphin.jellytip.cards.JellytipTitleOpen
import com.github.damontecres.wholphin.jellytip.discover.RequestState
import com.github.damontecres.wholphin.jellytip.iptv.IptvVodItem
import com.github.damontecres.wholphin.jellytip.iptv.IptvVodParse
import com.github.damontecres.wholphin.jellytip.search.SearchParse
import com.github.damontecres.wholphin.jellytip.search.SearchResult
import com.github.damontecres.wholphin.jellytip.search.SearchWords
import com.github.damontecres.wholphin.util.RowLoadingState
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject

/*
 * What a person's page adds to the library's own rows: `GET /v1/people/{id}/credits`. Their titles on this person's IPTV that the
 * library lacks, and (new servers, adults only) the titles that are nowhere here. Pure, tested in PersonCreditsTest.
 */

data class PersonCredits(
    /** Films and shows without a library copy: `iptvItems`, then `moreItems`. */
    val iptv: List<IptvVodItem> = emptyList(),
    /** Not in the library and not on IPTV, best known first (the server sends at most 40). Always empty while [pending]. */
    val missing: List<SearchResult> = emptyList(),
    /** All of them, also those not sent. */
    val missingTotal: Int = 0,
    /** This person may use Get it. Only this answer says so. */
    val canGet: Boolean = false,
    /** The server is still looking titles up. */
    val pending: Boolean = false,
    /** The server sorts titles into available and not available. False (an older server, a kid): the page as it always was. */
    val sorted: Boolean = false,
) {
    /**
     * This answer after [before], which is on screen: what is there keeps its place, new titles join the end, and a title that is
     * shown as available is never called missing as well, unless what plays is only a foreign dub of it.
     */
    fun after(before: PersonCredits): PersonCredits {
        // An older server, a kid, or the rights changed meanwhile: just this answer, nothing of a fuller one stays
        if (!sorted) return this
        val now = iptv.associateBy { it.id }
        val old = before.iptv.mapTo(HashSet()) { it.id }
        val all = before.iptv.map { now[it.id] ?: it } + iptv.filter { it.id !in old }
        val here = all.filter { it.tmdbId != null }.map { sameAs(it.isSeries, it.tmdbId) }.toSet()
        val left = missing.filter { it.original || sameAs(it.kind == "series", it.tmdbId) !in here }
        return copy(iptv = all, missing = left, missingTotal = missingTotal - (missing.size - left.size))
    }

    companion object {
        /** A film and a series can have the same number. */
        private fun sameAs(
            series: Boolean,
            tmdbId: Int?,
        ): String = "$series:$tmdbId"

        /** Throws on a body that is not JSON. [base] = where relative IPTV pictures are. */
        fun parse(
            body: String,
            base: String,
        ): PersonCredits {
            val o = JSONObject(body)
            val iptv = o.optJSONObject("iptv")
            val pending = o.optBoolean("pending", false)
            val m = o.optJSONObject("missing").takeUnless { pending }
            val missing = titles(m?.optJSONArray("items"))
            return PersonCredits(
                iptv =
                    (IptvVodParse.items(iptv?.optJSONArray("iptvItems"), base) + IptvVodParse.items(iptv?.optJSONArray("moreItems"), base))
                        .distinctBy { it.id }
                        // Titles with a library copy are already in the filmography above
                        .filter { JellytipTitleOpen.libraryIdOf(it.libraryId, it.sources) == null },
                missing = missing,
                missingTotal = if (missing.isEmpty()) 0 else maxOf((m?.opt("total") as? Number)?.toInt() ?: 0, missing.size),
                canGet = o.opt("canGet") == true,
                pending = pending,
                sorted = o.has("canGet") || o.has("missing") || iptv?.has("moreItems") == true,
            )
        }

        /** The titles as Search knows them under "Get it", so its cards, words and page for them fit. */
        private fun titles(a: JSONArray?): List<SearchResult> {
            a ?: return emptyList()
            return (0 until a.length())
                .mapNotNull { i ->
                    val o = a.optJSONObject(i) ?: return@mapNotNull null
                    if (o.opt("kind") != "film" && o.opt("kind") != "series") return@mapNotNull null
                    val r = SearchParse.result(o.put("source", "discover")) ?: return@mapNotNull null
                    r.copy(posterUrl = r.posterUrl?.takeIf { it.startsWith("https://") })
                }.distinctBy { it.key }
        }
    }
}

object PersonWords {
    /**
     * Whether "Not available" (or "Still checking") is on the page. Only under a library that has loaded: before that, or when it
     * failed, the page doesn't show what is available.
     */
    fun show(
        c: PersonCredits,
        library: List<RowLoadingState>,
    ): Boolean = library.all { it is RowLoadingState.Success } && (c.missing.isNotEmpty() || (c.sorted && c.pending))

    const val AVAILABLE = "Available"
    const val CHECKING = "Still checking what else is available…"

    /** [shown] is less than [total] when the server sends only the best known. */
    fun missing(
        total: Int,
        shown: Int,
    ): String = if (shown < total) "Not available (the $shown best known of $total)" else "Not available ($total)"

    /** Under a title: "2019 · Film", and what this person did in it. */
    fun line(r: SearchResult): String = listOfNotNull(SearchWords.titleLine(r), r.role).joinToString("\n")

    /**
     * On a card that is not available: "Get it" ("Get the original" when only a dub plays here), or how far it has come
     * ([now] = the app's own newer answer). Without the right to get titles there is never an offer, only what the answer itself says is under way.
     */
    fun word(
        canGet: Boolean,
        r: SearchResult,
        now: RequestState?,
    ): String? = if (canGet) SearchWords.getWord(r, now) else r.requested?.let { RequestState(it, r.progress).label }
}

/**
 * Asks for one person's credits, and again while the server is still looking titles up: after 5, 10, 20 and 40 s, then no more
 * until he comes back to the page: once each time.
 * One instance is one person's page. Main thread (or one test thread) only.
 */
class PersonCreditsRun(
    private val ask: suspend () -> PersonCredits?,
) {
    private val _credits = MutableStateFlow(PersonCredits())
    val credits: StateFlow<PersonCredits> = _credits.asStateFlow()
    private var answered = false
    private var retries = 0
    private var gaveUp = false
    private var done = false

    /**
     * Runs while the page is on screen; leaving it cancels this, coming back goes on where it stopped. Once everything is known
     * nothing is asked again, so the page he comes back to is the one he left. After giving up, coming back asks once, at once.
     */
    suspend fun watch() {
        var atOnce = gaveUp
        while (!done) {
            if (answered && !atOnce) {
                if (retries >= RETRIES) {
                    // Still not sure: the unknown titles stay unnamed
                    _credits.update { it.copy(pending = false) }
                    gaveUp = true
                    return
                }
                delay(JellytipBackoff.delayMs(retries))
                retries++
            }
            atOnce = false
            val a = ask()
            currentCoroutineContext().ensureActive() // he left, even when the call itself could not be stopped
            if (a == null) {
                if (!answered) return
                continue
            }
            answered = true
            // The server fell back to the plain answer for this call: what it knew is asked for again
            val lost = _credits.value.sorted && !a.sorted
            _credits.value = a.after(_credits.value)
            done = !a.pending && !lost
        }
    }

    companion object {
        const val RETRIES = 4
    }
}
