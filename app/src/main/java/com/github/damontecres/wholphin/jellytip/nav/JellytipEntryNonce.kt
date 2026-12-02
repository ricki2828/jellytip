package com.github.damontecres.wholphin.jellytip.nav

import com.github.damontecres.wholphin.services.BROWSE_KINDS
import com.github.damontecres.wholphin.ui.nav.Destination
import java.util.concurrent.atomic.AtomicInteger

/**
 * Every title page pushed on the back stack gets its own identity, so the same title twice in one stack
 * (A -> More like this -> B -> A) keeps separate saved state (the nav entry's saved-state key is the destination).
 */
object JellytipEntryNonce {
    private val next = AtomicInteger(0)

    fun nextNonce(): Int = next.incrementAndGet()

    fun stamp(d: Destination): Destination =
        when (d) {
            // Library/browse pages stay as they are: the nav drawer finds its highlight by destination equality
            is Destination.MediaItem -> if (d.entry == 0 && d.type !in BROWSE_KINDS) d.copy(entry = nextNonce()) else d
            is Destination.SeriesOverview -> if (d.entry == 0) d.copy(entry = nextNonce()) else d
            else -> d
        }
}
