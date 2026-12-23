package com.github.damontecres.wholphin.jellytip.search

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/*
 * When Search asks and what it keeps (pure; tested in SearchRunTest). One route only, /v1/search: while typing, then the same words with
 * submit=1 once typing has rested (wider lookups). Answers for older words are dropped; answers for the same words are merged without
 * moving anything (SearchPages.merge). A failure keeps what is on screen. Port of the web's lib/searchRun.ts.
 */

sealed interface Asked {
    data class Ok(
        val answer: SearchAnswer,
    ) : Asked

    /** This server has no /v1/search. */
    data object Missing : Asked

    data object Failed : Asked
}

fun interface SearchAsk {
    suspend fun ask(
        q: String,
        types: String?,
        submit: Boolean,
    ): Asked
}

data class RunState(
    /** The words in the box, tidied. */
    val words: String = "",
    /** The words the page on screen answers (older ones while a new search is out, or after it failed). */
    val shown: String = "",
    val page: SearchPage? = null,
    /** Something is still being asked for these words (the wider lookup included). */
    val busy: Boolean = false,
    /** Nothing could be found out about these words. */
    val failed: Boolean = false,
    /** The full search failed, but the quick one did find something: that stands, and more may be missing. */
    val partial: Boolean = false,
    /** The server has no search of its own: the app's older page takes over. */
    val missing: Boolean = false,
) {
    /** Nothing was found and nothing more is coming. */
    val nothing: Boolean get() = !busy && !failed && shown == words && page?.isEmpty == true
}

/** Main thread (or one test thread) only. */
class SearchRun(
    private val scope: CoroutineScope,
    private val ask: SearchAsk,
    private val rights: () -> SearchRights,
) {
    private val _state = MutableStateFlow(RunState())
    val state: StateFlow<RunState> = _state.asStateFlow()
    private var job: Job? = null

    /** The words in the box changed. The same words again (a space at the end) ask nothing. [now] = said or picked, not typed. */
    fun setWords(
        text: String,
        now: Boolean = false,
    ) {
        val words = tidy(text)
        if (words == _state.value.words) return
        job?.cancel()
        if (words.length < MIN_LETTERS) {
            _state.value = RunState(words = words)
            return
        }
        _state.update { it.copy(words = words, busy = true, failed = false, partial = false) }
        start(words, if (now) 0L else SearchFix.DEBOUNCE_MS)
    }

    /** "Try again": the full search at once. What is on screen, the button included, stays until something comes. */
    fun retry() {
        val words = _state.value.words
        if (words.length < MIN_LETTERS) return
        job?.cancel()
        _state.update { it.copy(busy = true) }
        start(words, null)
    }

    /** Another person, or their limits became known: nothing found under the old rights stays. */
    fun rightsChanged() {
        val words = _state.value.words
        job?.cancel()
        _state.value = RunState()
        setWords(words, now = true)
    }

    /** [typedMs]: when the quick search goes (null: only the full one, now). */
    private fun start(
        words: String,
        typedMs: Long?,
    ) {
        val limited = rights().limited
        job =
            scope.launch {
                val a = Attempt(words, limited, quickLost = typedMs == null && !limited)
                coroutineScope {
                    if (limited) {
                        // No wider lookups for a kid: the plain search is all there is
                        launch {
                            delay(typedMs ?: 0L)
                            a.go(this@coroutineScope, submit = false, full = true)
                        }
                    } else {
                        if (typedMs != null) {
                            launch {
                                delay(typedMs)
                                a.go(this@coroutineScope, submit = false, full = false)
                            }
                        }
                        launch {
                            delay(if (typedMs == null) 0L else typedMs + REST_MS - SearchFix.DEBOUNCE_MS)
                            a.go(this@coroutineScope, submit = true, full = true)
                        }
                    }
                }
                a.settle()
            }
    }

    private enum class Full { OUT, OK, FAILED }

    /** Everything asked for one set of words. */
    private inner class Attempt(
        private val words: String,
        private val limited: Boolean,
        /** The server names a slow IPTV part once per words: that answer may be the one that was lost. */
        private var quickLost: Boolean,
    ) {
        private var full = Full.OUT
        private val pending = LinkedHashSet<String>()
        private val asked = HashSet<String>()

        suspend fun go(
            all: CoroutineScope,
            submit: Boolean,
            full: Boolean,
        ) {
            val r = askOnce(if (limited) LIMITED_TYPES else null, submit)
            if (r is Asked.Missing) {
                _state.update { it.copy(missing = true, busy = false) }
                job?.cancel()
                return
            }
            val ok = r is Asked.Ok
            when {
                full -> this.full = if (ok) Full.OK else Full.FAILED
                !ok -> quickLost = true
            }
            if (r is Asked.Ok) {
                pending += r.answer.pending
                show(r.answer)
                if (submit && WIDER in r.answer.pending) all.launch { again(null, submit = true, WIDER_MS) }
            }
            followUp(all)
        }

        /** Each part an answer named is asked for once more: after the full search, which often brings it itself. */
        private fun followUp(all: CoroutineScope) {
            if (full == Full.OUT) return
            if (quickLost && full == Full.OK) pending += "iptv"
            for ((part, how) in LATE) {
                if (part !in pending || (limited && part != "iptv") || !asked.add(part)) continue
                all.launch { again(how.first, submit = false, how.second) }
            }
        }

        /** The server is still at work on this: asked for once more. A failure here changes nothing. */
        private suspend fun again(
            types: String?,
            submit: Boolean,
            ms: Long,
        ) {
            delay(ms)
            (askOnce(types, submit) as? Asked.Ok)?.let { show(it.answer) }
        }

        private suspend fun askOnce(
            types: String?,
            submit: Boolean,
        ): Asked {
            val r = withTimeoutOrNull(TIMEOUT_MS) { ask.ask(words, types, submit) } ?: Asked.Failed
            currentCoroutineContext().ensureActive() // older words, even when the call itself could not be stopped
            return r
        }

        private fun show(a: SearchAnswer) {
            val next = SearchPages.toPage(a, words, rights())
            _state.update { s ->
                val page = s.page
                s.copy(page = if (page != null && s.shown == words) SearchPages.merge(page, next) else next, shown = words, failed = false, partial = false)
            }
        }

        /** The last request is done: now it is known whether anything is missing. */
        fun settle() {
            _state.update { s ->
                val some = s.shown == words && s.page?.isEmpty == false
                s.copy(busy = false, failed = full == Full.FAILED && !some, partial = full == Full.FAILED && some)
            }
        }
    }

    companion object {
        /** Typing has rested: the wider lookup goes out. */
        const val REST_MS = 600L

        /** A search that takes longer than this has failed (never a hang). */
        const val TIMEOUT_MS = 10_000L

        /** `pending: wider` on a submit answer: the same submit call once more after this. */
        const val WIDER_MS = 1_500L
        const val MIN_LETTERS = 2
        private const val WIDER = "wider"

        /** `pending`: what to ask for once more, and after how long. */
        val LATE: Map<String, Pair<String, Long>> =
            linkedMapOf(
                "discover" to ("discover" to 300L),
                "iptv" to ("iptv" to 1_000L),
                "live" to ("live,channels" to 1_500L),
            )

        /** All a kid's search ever asks for. */
        const val LIMITED_TYPES = "films,shows,people,collections,lists,iptv"

        private val spaces = Regex("\\s+")

        fun tidy(t: String): String = t.replace(spaces, " ").trim()
    }
}
