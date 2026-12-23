package com.github.damontecres.wholphin.jellytip.search

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.focus.FocusRequester
import com.github.damontecres.wholphin.jellytip.discover.RequestState
import com.github.damontecres.wholphin.jellytip.iptv.IptvUpcoming
import com.github.damontecres.wholphin.ui.tryRequestFocus

/*
 * What the Search page draws, as one list of rows, and where the remote's focus is. No network here: the page's view model fills it in.
 */

/** The empty box: a block without data is left out. */
data class SearchIdle(
    val onNow: List<PageItem> = emptyList(),
    val fresh: List<PageItem> = emptyList(),
    val recent: List<String> = emptyList(),
)

/** The suggestions under the helper row. */
data class SearchHelp(
    val open: Boolean = false,
    val busy: Boolean = false,
    val reply: String = "",
    val cards: List<PageItem.Title> = emptyList(),
    /** Couldn't be asked: Try again asks once more. */
    val failed: String? = null,
    /** This server has no suggestions. */
    val off: Boolean = false,
)

data class SearchView(
    /** The words in the box, as typed. */
    val text: String = "",
    val run: RunState = RunState(),
    val idle: SearchIdle = SearchIdle(),
    val help: SearchHelp = SearchHelp(),
    val limited: Boolean = false,
    /** Live TV cards are only for people with IPTV. */
    val hasIptv: Boolean = true,
    /** The app's own, newer answers about requests ("movie:12", "tv:34"). */
    val requests: Map<String, RequestState> = emptyMap(),
    /** The best match whose Play is being looked up. */
    val starting: String? = null,
    /** Someone is speaking (or it went wrong): this line instead of the usual one. */
    val voiceLine: String? = null,
    /** The person's reminders; null = this server has none, or they are not loaded: no Remind me anywhere. */
    val reminders: List<IptvUpcoming>? = null,
    /** The programme card whose reminder is being set or removed. */
    val reminding: String? = null,
    /** Said for a few seconds: a reminder that could not be set. */
    val notice: String? = null,
    /** The remote's Search button can talk. */
    val canTalk: Boolean = true,
)

/** One row of the page. [keys] = what can be focused in it, in order. */
sealed interface SearchRow {
    val key: String
    val keys: List<String>

    data class Best(
        override val key: String,
        val item: PageItem.Title,
    ) : SearchRow {
        override val keys = listOf("$key/play", "$key/details")
    }

    data class Cards(
        override val key: String,
        val heading: String?,
        /** Small, beside the heading. */
        val aside: String?,
        val items: List<PageItem>,
    ) : SearchRow {
        override val keys = items.map { "$key/${it.key}" }
    }

    /** Words to press: recent searches, filters, close titles. */
    data class Words(
        override val key: String,
        val heading: String?,
        val words: List<Word>,
    ) : SearchRow {
        override val keys = words.map { "$key/${it.key}" }
    }

    data class Note(
        override val key: String,
        val text: String,
    ) : SearchRow {
        override val keys = emptyList<String>()
    }

    data class Helper(
        override val key: String,
    ) : SearchRow {
        override val keys = listOf(key)
    }
}

data class Word(
    val key: String,
    val label: String,
    val act: WordAct,
)

sealed interface WordAct {
    data class Search(
        val words: String,
    ) : WordAct

    data class DropFilter(
        val chip: SearchChip,
    ) : WordAct

    data object ClearRecent : WordAct

    data object AskAgain : WordAct
}

object SearchRows {
    const val BOX = "box"
    const val CLEAR = "clear"
    const val RETRY = "retry"
    const val HELPER = "helper"
    const val HELP_OFF = "Suggestions aren't available right now."

    /** The page, top to bottom. Row keys carry the words the answer is for: new words are new rows. */
    fun of(v: SearchView): List<SearchRow> {
        val page = v.run.page ?: return idle(v)
        val p = v.run.shown
        return buildList {
            page.best?.let { add(SearchRow.Best("$p|best", it)) }
            for (g in page.groups) {
                if (g.type == GroupType.LIVE && (!v.hasIptv || v.limited)) continue
                if (g.type == GroupType.GET && v.limited) continue
                add(SearchRow.Cards("$p|${g.type.wire}", g.type.heading, if (g.type == GroupType.GET) "not here yet" else null, g.items))
            }
            // Counted from what is shown: live TV alone is nothing for someone without it
            val nothing = isEmpty() && !v.run.busy && !v.run.failed && p == v.run.words
            if (nothing) add(SearchRow.Note("$p|nothing", SearchWords.nothing(v.run.words)))
            if (nothing && page.nearMiss.isNotEmpty()) {
                add(
                    SearchRow.Words(
                        "$p|near",
                        "Did you mean",
                        page.nearMiss.distinctBy { it.title }.map { Word(it.title, listOfNotNull(it.title, it.year?.toString()).joinToString(" · "), WordAct.Search(it.title)) },
                    ),
                )
            }
            if (page.chips.isNotEmpty()) {
                add(SearchRow.Words("$p|filters", "Searching with", page.chips.distinctBy { "${it.kind}:${it.value}" }.map { Word("${it.kind}:${it.value}", "${it.label}  ✕", WordAct.DropFilter(it)) }))
            }
            if (!v.limited) {
                add(SearchRow.Helper(HELPER))
                addAll(help(v.help))
            }
        }
    }

    private fun help(h: SearchHelp): List<SearchRow> =
        buildList {
            if (!h.open) return@buildList
            when {
                h.off -> add(SearchRow.Note("help-note", HELP_OFF))
                h.failed != null -> {
                    add(SearchRow.Note("help-note", h.failed))
                    add(SearchRow.Words("help-again", null, listOf(Word("again", SearchWords.RETRY, WordAct.AskAgain))))
                }
                h.cards.isEmpty() -> add(SearchRow.Note("help-note", if (h.busy) "Looking for suggestions…" else h.reply.ifBlank { "No suggestions for this. Try describing it another way." }))
                else -> {
                    if (h.reply.isNotBlank()) add(SearchRow.Note("help-note", h.reply))
                    add(SearchRow.Cards("help-cards", "Suggestions", null, h.cards.distinctBy { it.key }))
                }
            }
        }

    private fun idle(v: SearchView): List<SearchRow> =
        buildList {
            // Words are in the box and nothing is known yet: nothing from the empty box belongs under them
            if (v.run.words.length >= SearchRun.MIN_LETTERS) {
                if (!v.limited && !v.run.busy) {
                    add(SearchRow.Helper(HELPER))
                    addAll(help(v.help))
                }
                return@buildList
            }
            if (v.idle.onNow.isNotEmpty() && v.hasIptv && !v.limited) add(SearchRow.Cards("idle|now", "On now", null, v.idle.onNow.distinctBy { it.key }))
            if (v.idle.fresh.isNotEmpty()) add(SearchRow.Cards("idle|new", "New to watch", null, v.idle.fresh.distinctBy { it.key }))
            val recent = v.idle.recent.distinct()
            if (recent.isNotEmpty()) {
                add(SearchRow.Words("idle|recent", "Recent", recent.map { Word("q:$it", it, WordAct.Search(it)) } + Word("clear", "Clear recent", WordAct.ClearRecent)))
            }
        }

    /** The line under the box: it always has its own room, so nothing below it moves. */
    fun status(v: SearchView): String =
        when {
            v.voiceLine != null -> v.voiceLine
            v.notice != null -> v.notice
            v.run.failed -> SearchWords.FAILED
            v.run.partial -> SearchWords.PARTIAL
            v.run.busy && (v.run.shown != v.run.words || v.run.page?.isEmpty != false) -> "Searching…"
            v.run.shown == v.run.words && v.run.page?.fixed != null -> "Showing results for \"${v.run.page.fixed}\""
            v.text.isBlank() && v.canTalk -> "Hold Search to talk"
            else -> ""
        }

    /** After a failure the last results stay: whose they are. */
    fun olderWords(v: SearchView): String? = if (v.run.failed && v.run.shown != v.run.words && v.run.page?.isEmpty == false) "These are for \"${v.run.shown}\"." else null

    fun canRetry(v: SearchView): Boolean = v.voiceLine == null && (v.run.failed || v.run.partial)
}

/** Where the remote is, and how to send it somewhere: every card is known by one key. */
@Stable
internal class SearchFocus {
    val list = LazyListState()
    private val rows = HashMap<String, LazyListState>()
    private val requesters = HashMap<String, FocusRequester>()

    /** What has the focus now; null = nothing on this page. Not observable on purpose. */
    var current: String? = null
        private set

    fun row(key: String): LazyListState = rows.getOrPut(key) { LazyListState() }

    fun requester(key: String): FocusRequester = requesters.getOrPut(key) { FocusRequester() }

    fun changed(
        key: String,
        focused: Boolean,
    ) {
        if (focused) {
            current = key
        } else if (current == key) {
            current = null
        }
    }

    /** The focused row was pushed below the screen by rows above it: just far enough down to see it again. */
    suspend fun keepInView(page: List<SearchRow>) {
        val r = page.indexOfFirst { current in it.keys }
        if (r < 0) return
        withFrameNanos { }
        val info = list.layoutInfo
        val seen = info.visibleItemsInfo.firstOrNull { it.index == r }
        if (seen != null && seen.offset + seen.size <= info.viewportEndOffset) return
        val room = info.viewportEndOffset - info.afterContentPadding - (seen?.size ?: 0)
        if (seen != null) list.scrollToItem(r, -room.coerceAtLeast(0)) else list.scrollToItem(r)
    }

    /** Focus asked for before the card is laid out is lost: bring it into the page first, then ask until it is there. */
    suspend fun go(
        page: List<SearchRow>,
        key: String,
    ): Boolean {
        val r = page.indexOfFirst { key in it.keys }
        if (r >= 0 && list.layoutInfo.visibleItemsInfo.none { it.index == r }) list.scrollToItem(r)
        val i = if (r >= 0) page[r].keys.indexOf(key) else 0
        repeat(TRIES) {
            // The first card too: a row he left from a far card is still scrolled along
            if (r >= 0 && i >= 0) {
                val state = rows[page[r].key]
                val seen = state?.layoutInfo?.visibleItemsInfo.orEmpty()
                if (state != null && seen.isNotEmpty() && seen.none { it.index == i }) state.scrollToItem(i)
            }
            requester(key).tryRequestFocus()
            if (current == key) return true
            withFrameNanos { }
        }
        return current == key
    }

    private companion object {
        const val TRIES = 40
    }
}
