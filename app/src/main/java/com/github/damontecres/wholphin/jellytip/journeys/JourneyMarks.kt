package com.github.damontecres.wholphin.jellytip.journeys

import android.os.SystemClock
import java.util.concurrent.ConcurrentHashMap

/**
 * Library films this app set to watched or unwatched a moment ago, per person. The server keeps the library's watched state for a
 * minute, so its first answers can still say the opposite: until it agrees, or the minute is over, his own word counts wherever a
 * journey is read (its page, Home, the Journeys list).
 */
object JourneyMarks {
    private class Mark(
        val played: Boolean,
        val until: Long,
    )

    private val marks = ConcurrentHashMap<String, Mark>()

    private fun key(
        user: String,
        itemId: String,
    ) = "$user|${itemId.replace("-", "").lowercase()}"

    fun note(
        user: String,
        itemId: String,
        played: Boolean,
    ) {
        marks[key(user, itemId)] = Mark(played, SystemClock.elapsedRealtime() + HOLDS_MS)
    }

    /** The server's [steps] with [user]'s own marks over them. */
    fun over(
        user: String,
        steps: List<JvStep>,
    ): List<JvStep> {
        val now = SystemClock.elapsedRealtime()
        marks.entries.removeAll { it.value.until <= now }
        if (marks.isEmpty()) return steps
        return steps.map { st ->
            val k = st.itemId?.let { key(user, it) } ?: return@map st
            val m = marks[k] ?: return@map st
            // The server knows by now: from here on it is the newer word
            if (m.played == st.seen) marks.remove(k, m)
            st.copy(seen = m.played)
        }
    }

    /** For tests: the store is one for the whole app. */
    internal fun clear() = marks.clear()

    /** Longer than the minute the server keeps the library's watched state. */
    const val HOLDS_MS = 90_000L
}
