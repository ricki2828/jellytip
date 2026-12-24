package com.github.damontecres.wholphin.jellytip.nav

import com.github.damontecres.wholphin.services.BROWSE_KINDS
import com.github.damontecres.wholphin.ui.nav.Destination
import org.jellyfin.sdk.model.api.CollectionType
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

    /**
     * Movies or Shows pressed in the side menu: a page of its own each time, so it opens on its first tab and not on the one he left.
     * Never a number that [stack] has already: the count starts again when Android restores the app, the pages keep theirs. Nor the
     * plain page, which may still be fading out. Everything else stays equal to what is there. (The lit entry goes by the library's id.)
     */
    fun fromMenu(
        d: Destination,
        stack: List<Destination>,
    ): Destination {
        if (d !is Destination.MediaItem || (d.collectionType != CollectionType.MOVIES && d.collectionType != CollectionType.TVSHOWS)) return d
        val used = stack.mapNotNull { (it as? Destination.MediaItem)?.entry }
        return d.copy(entry = generateSequence { nextNonce() }.first { it !in used })
    }
}
