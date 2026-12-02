package com.github.damontecres.wholphin.jellytip

/** Retry schedule for anything that is not a definite answer: 5 s, doubling, capped at 5 min. */
object JellytipBackoff {
    const val BASE_MS = 5_000L
    const val CAP_MS = 5 * 60_000L

    /** Wait before try number [attempt] (0 = first retry): 5 s, 10 s, 20 s ... 300 s. */
    fun delayMs(attempt: Int): Long = minOf(CAP_MS, BASE_MS shl attempt.coerceIn(0, 20))
}

/**
 * "This person has no IPTV" (a 403), remembered for one person only and only until the next re-probe is due: the
 * wait grows with each repeated refusal (JellytipBackoff) and a user change or a good answer clears it.
 */
class NoIptvLatch(
    private val now: () -> Long = { System.currentTimeMillis() },
) {
    private var userKey: String? = null
    private var until = 0L
    private var refusals = 0

    /** True while [user] is latched as having no IPTV and the re-probe is not yet due. */
    @Synchronized
    fun latched(user: String): Boolean = userKey == user && now() < until

    /** A 403 for [user]: latch, with a longer wait on each repeat for the same person. */
    @Synchronized
    fun refused(user: String) {
        refusals = if (userKey == user) refusals + 1 else 1
        userKey = user
        until = now() + JellytipBackoff.delayMs(refusals - 1)
    }

    /** Any non-403 answer, or a different person: forget it. */
    @Synchronized
    fun clear() {
        userKey = null
        until = 0L
        refusals = 0
    }
}
