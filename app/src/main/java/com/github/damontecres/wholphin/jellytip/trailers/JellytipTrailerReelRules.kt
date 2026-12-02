package com.github.damontecres.wholphin.jellytip.trailers

import java.util.Random

/*
 * "Trailers" (a lean-back reel of trailers for unwatched library films). Pure rules: the day's queue, stepping with skips,
 * the lines of text. Trailers themselves come from the library (see JellytipTrailerReelViewModel); nothing here knows a URL.
 */
object JellytipTrailerReelRules {
    /** At most this many films in a day's reel. */
    const val CAP = 30

    const val MENU_ENTRY = "Trailers"
    const val ADDED = "Added to My list"
    const val ALREADY = "Already in My list"
    const val ADD_FAILED = "Couldn't add to My list. Try again."
    const val EMPTY = "No trailers for unwatched films right now."
    const val LOAD_FAILED = "Couldn't load trailers. Try again."
    const val STILL_WATCHING = "Still watching? Press OK for more trailers."
    const val LOADING = "Finding trailers…"

    /** What the queue needs to know about a film (all from the library list; nothing about the trailer yet). */
    data class Cand(
        val id: String,
        val title: String,
        val played: Boolean,
        val year: Int? = null,
        val runtimeMin: Int? = null,
        val overview: String? = null,
    )

    /** A stable seed per person and calendar day: the same shuffle all day, another tomorrow, another for someone else. */
    fun daySeed(
        epochDay: Long,
        userKey: String,
    ): Long = epochDay * 1_000_003L + userKey.hashCode().toLong()

    /** Unwatched, de-duplicated, shuffled by [seed] (input order does not matter), capped at [cap]. */
    fun buildQueue(
        cands: List<Cand>,
        seed: Long,
        cap: Int = CAP,
    ): List<Cand> =
        cands
            .filter { !it.played && it.id.isNotBlank() && it.title.isNotBlank() }
            .distinctBy { it.id }
            .sortedBy { it.id }
            .shuffled(Random(seed))
            .take(cap)

    /**
     * The next index to try from [from] going [step] (+1 / -1) around the queue, skipping [failed] ids. Returns null when
     * every film is failed (or the queue is empty). [from] itself is tried last (a one-film reel replays it).
     */
    fun step(
        queue: List<Cand>,
        from: Int,
        step: Int,
        failed: Set<String>,
    ): Int? {
        if (queue.isEmpty()) return null
        val n = queue.size
        for (k in 1..n) {
            val i = (((from + step * k) % n) + n) % n
            if (queue[i].id !in failed) return i
        }
        return null
    }

    /** "1h 52m", "45m"; null for an unknown length. */
    fun runtimeText(min: Int?): String? =
        when {
            min == null || min <= 0 -> null
            min < 60 -> "${min}m"
            min % 60 == 0 -> "${min / 60}h"
            else -> "${min / 60}h ${min % 60}m"
        }

    /** "2019 · 1h 52m" (parts that are missing are left out). */
    fun metaLine(
        year: Int?,
        runtimeMin: Int?,
    ): String = listOfNotNull(year?.takeIf { it > 0 }?.toString(), runtimeText(runtimeMin)).joinToString(" · ")

    /** The first sentence of [text], at most [max] characters (cut at a word, with an ellipsis); "" when there is none. */
    fun oneLine(
        text: String?,
        max: Int = 140,
    ): String {
        val t = text?.trim().orEmpty().replace(Regex("\\s+"), " ")
        if (t.isEmpty()) return ""
        val dot = Regex("[.!?](\\s|$)").find(t)
        val first = if (dot != null) t.substring(0, dot.range.first + 1) else t
        if (first.length <= max) return first
        val cut = first.substring(0, max).substringBeforeLast(' ', first.substring(0, max)).trimEnd(',', ';', ':', ' ')
        return "$cut…"
    }

    /** What a long-press on OK says: it adds, unless the film is already in My list. */
    fun addMessage(alreadyIn: Boolean): String = if (alreadyIn) ALREADY else ADDED

    /** Nobody-watching stop: after this long without a key the reel pauses on [STILL_WATCHING]. */
    const val IDLE_MS = 30 * 60_000L

    /**
     * Checked when a trailer ends (no timer, no polling). [started] = trailers that began since the last key press (a key press
     * counts as watching and restarts it), [lastKeyAtMs] = the last key press: pause after a full pass of the queue played
     * without any key, or after [IDLE_MS] without a key.
     */
    fun needsConfirm(
        started: Int,
        queueSize: Int,
        lastKeyAtMs: Long,
        nowMs: Long,
    ): Boolean = queueSize > 0 && (started >= queueSize || nowMs - lastKeyAtMs >= IDLE_MS)

    /** What a failed lookup means: an empty trailer list is final for the session; an error (timeout, 5xx) is tried once more later. */
    enum class Lookup { FOUND, NONE, ERROR }

    /** After a lookup: whether the film is dropped for the session. [errorsBefore] = earlier errors for this film. */
    fun dropAfter(
        result: Lookup,
        errorsBefore: Int,
    ): Boolean =
        when (result) {
            Lookup.FOUND -> false
            Lookup.NONE -> true
            Lookup.ERROR -> errorsBefore >= 1
        }

    /** Long OK adds the film on screen: not while "Still watching?" or the load-failed line is up (no title is shown then). */
    fun canAdd(
        paused: Boolean,
        error: Boolean,
    ): Boolean = !paused && !error

    /** The reel is for adults only; any other rule, including "not known yet", means nothing at all. */
    fun allowed(adultRule: Boolean): Boolean = adultRule
}
