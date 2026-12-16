package com.github.damontecres.wholphin.jellytip.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Whether the hero's ambient motion (Ken Burns drift, carousel auto-advance, muted autoplay trailer) may run: only while the
 * hero is on screen and uncovered. Weak TV GPUs pay 30-90 ms a frame for motion nobody can see.
 */
fun ambientAllowed(
    resumed: Boolean,
    windowFocused: Boolean,
    drawerOpen: Boolean,
    heroVisible: Boolean,
    reducedMotion: Boolean,
): Boolean = resumed && windowFocused && !drawerOpen && heroVisible && !reducedMotion

/** Shared cover signals, written by MainActivity (window focus), NavDrawer (drawer) and HomePage (hero in view). */
object JellytipAmbient {
    /** Another window (a Dialog such as the CinemaSheet, the notification shade) holds window focus: false. */
    var windowFocused by mutableStateOf(true)

    /** The nav drawer is open over the page. */
    var drawerOpen by mutableStateOf(false)

    /** Home's focus is on the hero's own row (hero buttons or the top entry), so the hero is in view. */
    var heroVisible by mutableStateOf(true)

    /** Something covers Home or the hero is scrolled away. */
    val covered: Boolean get() = !windowFocused || drawerOpen || !heroVisible

    fun allowed(
        resumed: Boolean,
        reducedMotion: Boolean = false,
    ): Boolean = ambientAllowed(resumed, windowFocused, drawerOpen, heroVisible, reducedMotion)
}
