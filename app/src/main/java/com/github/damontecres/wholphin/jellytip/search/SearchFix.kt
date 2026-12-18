package com.github.damontecres.wholphin.jellytip.search

import org.json.JSONObject
import java.util.concurrent.atomic.AtomicInteger

/*
 * Search fixes 1-3 (contract ~/ai/plans/jellytip-searchfix-contract-20261218.md, TV section). Pure logic, unit tested:
 * typeahead debounce + stale-answer guard, the server's additive `qFixed` / `escalate` fields, the ask/chat `busy` answer and
 * `relaxedYears`. Every field is optional: a server without them behaves exactly as before.
 */

/** `"escalate": {"to":"ask","q":"..."}` on /v1/search and /v1/find: nothing found, so the client asks Chat with [q] by itself. */
data class SearchEscalate(
    val to: String,
    val q: String,
)

object SearchFix {
    /** Typeahead: wait this long after the last keystroke before searching. A submit (OK / Enter / final voice) skips it. */
    const val DEBOUNCE_MS = 250L

    /** [DEBOUNCE_MS] for typing, 0 for a submit or an immediate query (chip removed, initial query, retype). */
    fun debounceMs(
        immediate: Boolean,
        submit: Boolean,
    ): Long = if (immediate || submit) 0L else DEBOUNCE_MS

    /** `qFixed` -> the normalised words, or null when absent / blank / the literal "null". */
    fun parseQFixed(root: JSONObject): String? {
        if (!root.has("qFixed") || root.isNull("qFixed")) return null
        val s = root.optString("qFixed").trim()
        return if (s.isEmpty() || s == "null") null else s
    }

    /** What to show as "Showing results for": the fixed words only when they differ from what was typed. */
    fun fixedFor(
        typed: String,
        qFixed: String?,
    ): String? = qFixed?.takeIf { !it.equals(typed.trim(), ignoreCase = true) }

    /** `escalate` -> only `to == "ask"` with a non-blank q; anything else (older / newer server) is ignored. */
    fun parseEscalate(root: JSONObject): SearchEscalate? {
        val o = root.optJSONObject("escalate") ?: return null
        if (o.optString("to") != "ask") return null
        val q = o.optString("q").trim()
        if (q.isEmpty() || q == "null") return null
        return SearchEscalate("ask", q)
    }

    /**
     * Escalate only for a SUBMITTED search that found nothing (typing never spends a Chat turn per keystroke) and only when the
     * server said so. Returns the words to send to Chat, or null.
     */
    fun escalationFor(
        answer: SearchAnswer?,
        submit: Boolean,
    ): String? {
        if (answer == null || !submit) return null
        val e = answer.escalate ?: return null
        if (!answer.isEmpty) return null
        return e.q
    }

    /** The status line over the results: the server's fixed words win over what was typed. */
    fun statusLine(
        typed: String,
        qFixed: String?,
    ): String = if (qFixed != null) "Showing results for \"$qFixed\"" else "Showing matches for \"${typed.trim()}\""
}

/**
 * Request-id guard for typeahead: every request takes an id; only the newest id may write its answer. Together with cancelling the
 * previous request's coroutine (which now cancels the HTTP call) a late response for old words is never shown.
 */
class LatestRequest {
    private val counter = AtomicInteger(0)

    fun next(): Int = counter.incrementAndGet()

    fun isCurrent(id: Int): Boolean = counter.get() == id

    /** Drops everything in flight (query cleared). */
    fun invalidate() {
        counter.incrementAndGet()
    }
}

/** ask/chat `{"busy":true,"retryAfterMs":2000,...}`: wait, try the same turn again, at most [MAX_RETRIES] times, then say so. */
object ChatBusy {
    const val MAX_RETRIES = 3
    const val DEFAULT_RETRY_MS = 2_000L
    const val MIN_RETRY_MS = 500L
    const val MAX_RETRY_MS = 5_000L
    const val GIVE_UP_TEXT = "Chat is busy, try again."

    fun retryDelayMs(retryAfterMs: Int?): Long = (retryAfterMs?.toLong() ?: DEFAULT_RETRY_MS).coerceIn(MIN_RETRY_MS, MAX_RETRY_MS)

    /** [attempt] = how many busy answers this turn has had so far (1 for the first). */
    fun shouldRetry(attempt: Int): Boolean = attempt <= MAX_RETRIES
}

/** `"relaxedYears": {"from":[y1,y2],"to":[y1,y2]}`: the years asked for, and the wider ones the server searched instead. */
data class RelaxedYears(
    val from: Pair<Int, Int>,
    val to: Pair<Int, Int>,
) {
    val text: String get() = "No matches for ${span(from)}, so this looks at ${span(to)}."

    companion object {
        const val NOTE_CODE = "relaxed_years"

        private fun span(p: Pair<Int, Int>) = if (p.first == p.second) "${p.first}" else "${p.first}\u2013${p.second}"

        fun parse(root: JSONObject): RelaxedYears? {
            val o = root.optJSONObject("relaxedYears") ?: return null

            fun pair(key: String): Pair<Int, Int>? {
                val a = o.optJSONArray(key) ?: return null
                if (a.length() < 2) return null
                val x = a.optInt(0, -1)
                val y = a.optInt(1, -1)
                return if (x > 0 && y > 0) minOf(x, y) to maxOf(x, y) else null
            }
            return RelaxedYears(pair("from") ?: return null, pair("to") ?: return null)
        }
    }
}
