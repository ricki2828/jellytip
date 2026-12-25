package com.github.damontecres.wholphin.jellytip.search

import com.github.damontecres.wholphin.jellytip.discover.RequestState
import com.github.damontecres.wholphin.jellytip.iptv.IptvOnNow
import java.text.Normalizer
import java.util.Locale

/*
 * The Search page's groups (pure; tested in SearchPageTest). The server sends them ready made (`sections`, `best`, `canGet`); an older
 * server, or one with the switch off, does not: then the same groups are built here from `results`, `live` and `channels`. A later
 * answer for the same words is merged in without moving anything that is already on screen. Port of the web's lib/searchPage.ts.
 */

/** The groups in their usual order. */
enum class GroupType(
    val wire: String,
    val heading: String,
) {
    READY("ready", "Ready to watch"),
    LIVE("live", "Live and upcoming"),
    GET("get", "Get it"),
    PEOPLE("people", "People"),
    MORE("more", "Collections and lists"),
    ;

    companion object {
        fun of(wire: String?): GroupType? = entries.firstOrNull { it.wire == wire }
    }
}

/** An episode the words named (IPTV only): opens [showId] at [season]. */
data class SearchEpisode(
    val showId: String,
    val title: String,
    val show: String?,
    val season: Int,
    val episode: Int?,
    val poster: String?,
    /** "42 min"; null = not known (or an older server). */
    val length: String? = null,
)

/** One card. [key] is what the rows and Back know it by: it never changes once the card is on screen. */
sealed interface PageItem {
    val key: String

    /** A film or a series, wherever it is ([SearchResult.source]). */
    data class Title(
        val r: SearchResult,
        override val key: String = r.key,
    ) : PageItem

    /** Keyed by season and number: the server gives every episode its show's id. */
    data class Episode(
        val e: SearchEpisode,
        override val key: String = "episode:${e.showId}:${e.season}:${e.episode ?: e.title}",
    ) : PageItem

    data class Programme(
        val o: IptvOnNow,
        override val key: String = "programme:${o.channel.id}|${o.start}",
    ) : PageItem

    data class Channel(
        val c: SearchChannel,
        override val key: String = "channel:${c.channel.id}",
    ) : PageItem

    data class Person(
        val r: SearchResult,
        override val key: String = r.key,
    ) : PageItem

    data class Collection(
        val r: SearchResult,
        override val key: String = r.key,
    ) : PageItem

    data class Listed(
        val l: SearchList,
        override val key: String = "list:${l.slug}",
    ) : PageItem
}

data class PageGroup(
    val type: GroupType,
    val items: List<PageItem>,
)

data class SearchPage(
    val best: PageItem.Title? = null,
    val groups: List<PageGroup> = emptyList(),
    /** This person may use Get it. */
    val canGet: Boolean = false,
    /** "Showing results for …": the server corrected the words. */
    val fixed: String? = null,
    /** Filters the server read out of the words, removable. */
    val chips: List<SearchChip> = emptyList(),
    /** The words without the filters (what removing a chip needs). */
    val text: String = "",
    /** Close titles when nothing matched. */
    val nearMiss: List<SearchNearMiss> = emptyList(),
) {
    val isEmpty: Boolean get() = best == null && groups.all { it.items.isEmpty() }
}

/** What the person at the TV may see. */
data class SearchRights(
    /** Kids, a limited profile, or not known yet: never Get it, no live, no wider results. */
    val limited: Boolean,
    /** Today's rule for Get it, used only when the server does not say. */
    val admin: Boolean,
)

/** The library or IPTV holds it: it can be played now. */
val SearchResult.isPlayable: Boolean get() = isTitle && (source == "library" || source == "iptv")

/** An IPTV copy in another language than the title was made in. */
val SearchResult.isDub: Boolean get() = source == "iptv" && !lang.isNullOrBlank() && !lang.equals("en", ignoreCase = true) && originalLang != true

object SearchPages {
    /** An answer as the page. */
    fun toPage(
        a: SearchAnswer,
        words: String,
        rights: SearchRights,
    ): SearchPage {
        val canGet = !rights.limited && (if (a.sections != null) a.canGet == true else a.canGet ?: rights.admin)
        val (best, groups) = if (a.sections != null) a.best?.takeIf { it.isPlayable } to a.sections else build(a, words, rights.limited)
        val d = Draft(best?.takeUnless { rights.limited && it.via != null }?.let { PageItem.Title(it) })
        for (g in groups) {
            if (rights.limited && (g.type == GroupType.LIVE || g.type == GroupType.GET)) continue
            d.group(g.type) // the order given
            for (it in g.items) {
                if (!fits(g.type, it) || (rights.limited && it is PageItem.Title && it.r.via != null)) continue
                d.place(it, g.type)
            }
        }
        return SearchPage(
            canGet = canGet,
            fixed = SearchFix.fixedFor(words, a.qFixed),
            chips = a.chips,
            text = a.text,
            nearMiss = a.nearMiss,
        ).with(d)
    }

    /**
     * A later answer for the SAME words. What is on screen keeps its place; new cards join the end of their own group; a group that
     * comes late goes below the others; a best match that turns up late is one more thing to watch.
     */
    fun merge(
        cur: SearchPage,
        next: SearchPage,
    ): SearchPage {
        if (cur.isEmpty) {
            return next.copy(fixed = next.fixed ?: cur.fixed, chips = next.chips.ifEmpty { cur.chips }, nearMiss = next.nearMiss.ifEmpty { cur.nearMiss })
        }
        val d = Draft(cur.best)
        for (g in cur.groups) d.group(g.type).addAll(g.items)
        next.best?.let { d.place(it, GroupType.READY) }
        for (g in next.groups) for (it in g.items) d.place(it, g.type)
        return cur.copy(canGet = cur.canGet || next.canGet, fixed = cur.fixed ?: next.fixed, chips = cur.chips.ifEmpty { next.chips }).with(d)
    }

    /** The page being put together. */
    private class Draft(
        var best: PageItem.Title?,
    ) {
        val groups = ArrayList<Pair<GroupType, MutableList<PageItem>>>()

        fun group(type: GroupType): MutableList<PageItem> =
            groups.firstOrNull { it.first == type }?.second ?: ArrayList<PageItem>().also { groups += type to it }

        /** Over itself when it is on the page already, else at the end of its group (a new group goes last). */
        fun place(
            item: PageItem,
            type: GroupType,
        ) {
            val b = best
            if (b != null && same(b, item)) {
                best = refreshed(b, item) as PageItem.Title
                return
            }
            for ((_, list) in groups) {
                val i = list.indexOfFirst { same(it, item) }
                if (i >= 0) {
                    list[i] = refreshed(list[i], item)
                    return
                }
            }
            group(type) += item
        }

        /** What plays of a title is a foreign dub: the entry under Get it is the original (newer servers say so themselves). */
        fun markOriginals() {
            val here = (listOfNotNull(best) + groups.flatMap { it.second }).filterIsInstance<PageItem.Title>().map { it.r }.filter { it.isPlayable }
            for ((_, list) in groups) {
                list.forEachIndexed { i, it ->
                    if (it !is PageItem.Title || it.r.source != "discover" || it.r.original) return@forEachIndexed
                    val copies = here.filter { c -> c.kind == it.r.kind && c.tmdbId != null && c.tmdbId == it.r.tmdbId }
                    if (copies.isNotEmpty() && copies.all { c -> c.isDub }) list[i] = it.copy(r = it.r.copy(original = true))
                }
            }
        }
    }

    private fun SearchPage.with(d: Draft): SearchPage {
        d.markOriginals()
        return copy(
            best = d.best,
            groups = d.groups.filter { it.second.isNotEmpty() && (it.first != GroupType.GET || canGet) }.map { PageGroup(it.first, it.second.toList()) },
        )
    }

    /** A card only stands under a heading that is true of it. */
    private fun fits(
        type: GroupType,
        item: PageItem,
    ): Boolean =
        when (type) {
            GroupType.READY -> item is PageItem.Episode || (item is PageItem.Title && item.r.isPlayable)
            GroupType.GET -> item is PageItem.Title && item.r.source == "discover"
            GroupType.LIVE -> item is PageItem.Programme || item is PageItem.Channel
            GroupType.PEOPLE -> item is PageItem.Person
            GroupType.MORE -> item is PageItem.Collection || item is PageItem.Listed
        }

    private fun same(
        a: PageItem,
        b: PageItem,
    ): Boolean = a.key == b.key || (a is PageItem.Title && b is PageItem.Title && sameTitle(a.r, b.r))

    /** The same film or show, whatever holds it: by TMDB id, or by name and year when one side has no id. */
    fun sameTitle(
        a: SearchResult,
        b: SearchResult,
    ): Boolean {
        if (a.key == b.key) return true
        if (a.kind != b.kind || !a.isTitle) return false
        // What plays is a foreign dub: the original stands beside it
        if ((a.original && b.isPlayable) || (b.original && a.isPlayable)) return false
        if ((a.isDub && b.source == "discover") || (b.isDub && a.source == "discover")) return false
        if (SearchRules.sameTitle(a, b)) return true // the server's own links between copies
        if (a.tmdbId != null && b.tmdbId != null) return a.tmdbId == b.tmdbId
        return a.year != null && a.year == b.year && norm(a.title).isNotEmpty() && norm(a.title) == norm(b.title)
    }

    /** What stands where [old] stands once [now] is known: a title under Get it that turns out to be here becomes playable in place. */
    private fun refreshed(
        old: PageItem,
        now: PageItem,
    ): PageItem =
        when {
            old is PageItem.Title && now is PageItem.Title ->
                when {
                    old.r.source == "discover" && now.r.source == "discover" -> old.copy(r = now.r.copy(original = old.r.original || now.r.original))
                    old.r.key == now.r.key || (!old.r.isPlayable && now.r.isPlayable) -> old.copy(r = now.r)
                    else -> old
                }
            now.key == old.key -> now
            else -> old
        }

    // ---------- the same groups from an answer without `sections` ----------

    private fun build(
        a: SearchAnswer,
        words: String,
        limited: Boolean,
    ): Pair<SearchResult?, List<PageGroup>> {
        val titles = a.found.filter { it.isTitle }
        val live = a.live.map { PageItem.Programme(it) } + a.channels.map { PageItem.Channel(it) }
        val liveFirst = a.liveFirst && live.isNotEmpty() && !limited
        val texts = listOfNotNull(words, a.text, a.qFixed).filter { it.isNotBlank() }
        val best = titles.firstOrNull()?.takeIf { !liveFirst && it.isPlayable && strong(it.title, texts) }
        val lists = a.groups.filter { it.type == "lists" }.flatMap { it.lists }
        val by =
            listOf(
                PageGroup(GroupType.READY, titles.filter { it.isPlayable && it !== best }.map { PageItem.Title(it) }),
                PageGroup(GroupType.LIVE, live),
                PageGroup(GroupType.GET, titles.filter { it.source == "discover" }.map { PageItem.Title(it) }),
                PageGroup(GroupType.PEOPLE, a.found.filter { it.kind == "person" }.map { PageItem.Person(it) }),
                PageGroup(GroupType.MORE, a.found.filter { it.kind == "collection" }.map { PageItem.Collection(it) } + lists.map { PageItem.Listed(it) }),
            )
        return best to if (liveFirst) by.sortedBy { if (it.type == GroupType.LIVE) 0 else 1 } else by
    }

    /** Good enough to lead the page: the words are the title, or (from 4 letters on) its beginning. */
    fun strong(
        title: String,
        texts: List<String>,
    ): Boolean {
        val t = norm(title)
        return texts.any {
            val w = norm(it)
            w.isNotEmpty() && (t == w || (w.length >= 4 && t.startsWith(w)))
        }
    }

    private val marks = Regex("\\p{M}+")
    private val notWord = Regex("[^\\p{L}\\p{N}]+")

    fun norm(s: String): String =
        Normalizer
            .normalize(s, Normalizer.Form.NFD)
            .replace(marks, "")
            .lowercase(Locale.ROOT)
            .replace("&", " and ")
            .replace(notWord, " ")
            .trim()
            .removePrefix("the ")

    /** Where a card stands on the page, 1 = the first (for the click log); 0 = not on it. */
    fun positionOf(
        p: SearchPage,
        key: String,
    ): Int = (listOfNotNull(p.best) + p.groups.flatMap { it.items }).indexOfFirst { it.key == key } + 1
}

/** What the cards and buttons say. */
object SearchWords {
    const val HELPER = "Can't think of the name? Describe it and get suggestions here"
    const val FAILED = "Search isn't answering."
    const val PARTIAL = "Some results may be missing. Search isn't answering."
    const val RETRY = "Try again"

    fun nothing(words: String): String = "Nothing found for \"$words\"."

    private fun n(
        x: Int,
        one: String,
    ) = if (x == 1) "1 $one" else "$x ${one}s"

    /** Under a title: "2009 · Film", "2019 · 3 seasons". */
    fun titleLine(r: SearchResult): String =
        listOfNotNull(
            r.year?.toString(),
            when {
                r.kind == "film" -> "Film"
                r.seasons != null -> n(r.seasons, "season")
                else -> "Series"
            },
            // An IPTV copy in another language says so before it is played
            r.lang?.takeIf { r.source == "iptv" && !it.equals("en", ignoreCase = true) }?.let { SearchRules.languageName(it) },
        ).joinToString(" · ")

    fun episodeLine(e: SearchEpisode): String = listOfNotNull(e.show, "S${e.season}" + (e.episode?.let { " E$it" } ?: ""), e.length).joinToString(" · ")

    /** The button's word for something that can be played. */
    const val WATCH = "Watch"

    fun playWord(source: String): String = if (source == "library") "Play" else WATCH

    /** On a title that is not here: what OK leads to, or how far a request has come ([now] = the app's own newer answer). */
    fun getWord(
        r: SearchResult,
        now: RequestState? = null,
    ): String =
        now?.label
            ?: r.requested?.let { RequestState(it, r.progress).label }
            ?: if (r.original) "Get the original" else "Get it"

    fun collectionLine(r: SearchResult): String =
        when {
            r.hubId != null && r.total > 0 -> n(r.total, "title")
            r.total > 0 -> "${r.inLibrary} of ${r.total} in the library"
            else -> "Collection"
        }

    fun listLine(l: SearchList): String = if (l.count > 0) n(l.count, "film") else "List"

    fun personLine(r: SearchResult): String =
        listOfNotNull(r.role?.replaceFirstChar { it.uppercase() }, r.filmCount.takeIf { it > 0 }?.let { n(it, "film") }).joinToString(" · ").ifEmpty { "Person" }
}
