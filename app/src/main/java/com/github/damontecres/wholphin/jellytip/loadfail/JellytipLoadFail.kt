package com.github.damontecres.wholphin.jellytip.loadfail

import com.github.damontecres.wholphin.jellytip.JellytipBackoff
import org.jellyfin.sdk.api.client.exception.InvalidStatusException

/** Pure rules of the one "couldn't load" screen. */
object JellytipLoadFail {
    enum class Kind {
        /** A definite 404: the thing is not there. No retry. */
        NotFound,

        /** Anything else (5xx, 4xx other than 404, no network, timeout): ask again, quietly, with backoff. */
        Retryable,
    }

    /** The HTTP status carried by [error] (or its cause chain), null when there is none (network, timeout...). */
    fun statusOf(error: Throwable?): Int? {
        var e = error
        var hops = 0
        while (e != null && hops < 8) {
            if (e is InvalidStatusException) return e.status
            e = e.cause
            hops++
        }
        return null
    }

    fun kindOf(status: Int?): Kind = if (status == 404) Kind.NotFound else Kind.Retryable

    fun kindOf(error: Throwable?): Kind = kindOf(statusOf(error))

    /** Heading: "Couldn't load this title" / "Not found: this title". [what] names the thing ("this title", "the guide"); null = "this page". */
    fun heading(
        kind: Kind,
        what: String? = null,
    ): String =
        if (kind == Kind.NotFound) {
            if (what == null) "Not found" else "Not found: $what"
        } else {
            "Couldn't load ${what ?: "this page"}"
        }

    /** A server or network failure: an HTTP status, or an I/O failure (offline, timeout, DNS) anywhere in the cause chain. */
    fun isServerFailure(error: Throwable?): Boolean {
        if (statusOf(error) != null) return true
        var e = error
        var hops = 0
        while (e != null && hops < 8) {
            if (e is java.io.IOException) return true
            e = e.cause
            hops++
        }
        return false
    }

    /** The sentence for [error]: server wording only for a server/network failure, else a neutral one. */
    fun sentence(
        error: Throwable?,
        status: Int? = statusOf(error),
    ): String {
        if (error != null && !isServerFailure(error)) return "Something went wrong."
        return message(kindOf(status), status)
    }

    /** One plain sentence for the person; never an exception name or a status dump. */
    fun message(
        kind: Kind,
        status: Int?,
    ): String =
        when {
            kind == Kind.NotFound -> "It isn't on the server any more."
            status != null && status >= 500 -> "The server is busy."
            status == 401 || status == 403 -> "The server said no. You may need to sign in again."
            else -> "The server isn't answering."
        }

    /** The quiet auto-retry line, "Trying again in 5 s..." (no retry line for a 404). */
    fun retryLine(
        kind: Kind,
        secondsLeft: Int,
    ): String? = if (kind == Kind.NotFound) null else "Trying again in $secondsLeft s..."

    /** Seconds until the automatic retry number [attempt] (0 = first): the shared 5 s doubling to 5 min. */
    fun retryInSeconds(attempt: Int): Int = (JellytipBackoff.delayMs(attempt) / 1000L).toInt()

    /**
     * Failure counts per screen key, so that a retry that fails again waits longer (the failed screen is re-created for each
     * try). A key that has been quiet for [FORGET_MS] starts over, as does [reset] (a success).
     */
    class Attempts(
        private val now: () -> Long = { System.currentTimeMillis() },
    ) {
        private val counts = HashMap<String, Int>()
        private val last = HashMap<String, Long>()

        /** The attempt index for this failure of [key] (0 for the first). */
        @Synchronized
        fun next(key: String): Int {
            val t = now()
            if (t - (last[key] ?: Long.MIN_VALUE / 2) > FORGET_MS) counts.remove(key)
            val n = counts[key] ?: 0
            counts[key] = n + 1
            last[key] = t
            return n
        }

        @Synchronized
        fun reset(key: String) {
            counts.remove(key)
            last.remove(key)
        }
    }

    /** One Try again at a time: a second press inside [minGapMs] of the last accepted one is ignored. */
    class Gate(
        private val minGapMs: Long = 1_500L,
        private val now: () -> Long = { System.currentTimeMillis() },
    ) {
        private var last = Long.MIN_VALUE / 2

        @Synchronized
        fun allow(): Boolean {
            val t = now()
            if (t - last < minGapMs) return false
            last = t
            return true
        }
    }

    const val FORGET_MS = 10 * 60_000L

    val shared = Attempts()
}
