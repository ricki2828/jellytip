package com.github.damontecres.wholphin.jellytip.nav

import com.github.damontecres.wholphin.jellytip.nav.JellytipRooms.Tab
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/**
 * Whether the server has any collections or journeys for a person, so that a limited profile never gets a tab with nothing in it.
 * No answer yet: no tab. A failure shows the tab (its page says so and can try again) unless an earlier answer is known. Favorites
 * always shows: its page says when it is empty. Every answer the pages get is noted here too. Keyed by person.
 */
object JellytipRoomStock {
    enum class Has { YES, NO, FAILED }

    private val _known = MutableStateFlow<Map<Pair<String, Tab>, Has>>(emptyMap())
    val known: StateFlow<Map<Pair<String, Tab>, Has>> = _known

    private val asked = HashMap<Pair<String, Tab>, Long>()

    fun note(
        user: String,
        tab: Tab,
        has: Has,
    ) = _known.update { m -> if (has == Has.FAILED && (user to tab) in m) m else m + ((user to tab) to has) }

    fun shown(
        known: Map<Pair<String, Tab>, Has>,
        user: String,
        tab: Tab,
    ): Boolean = tab == Tab.FAVORITES || known[user to tab].let { it == Has.YES || it == Has.FAILED }

    /** True when it is time to ask the server: nothing to show yet, and not asked in the last [EVERY_MS]. Counts as asking. */
    @Synchronized
    fun due(
        user: String,
        tab: Tab,
        now: Long,
    ): Boolean {
        if (tab == Tab.FAVORITES || _known.value[user to tab] == Has.YES) return false
        val last = asked[user to tab]
        if (last != null && now - last < EVERY_MS) return false
        asked[user to tab] = now
        return true
    }

    @Synchronized
    internal fun reset() {
        asked.clear()
        _known.value = emptyMap()
    }

    const val EVERY_MS = 3 * 60_000L
}
