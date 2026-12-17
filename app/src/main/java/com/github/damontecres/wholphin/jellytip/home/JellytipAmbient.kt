package com.github.damontecres.wholphin.jellytip.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Whether the hero's ambient motion (Ken Burns drift, carousel auto-advance, muted autoplay trailer) may run: only while the
 * hero is uncovered (the hero art stays visible behind lower rows). Weak TV GPUs pay 30-90 ms a frame for motion nobody can see.
 */
fun ambientAllowed(
    resumed: Boolean,
    windowFocused: Boolean,
    drawerOpen: Boolean,
    reducedMotion: Boolean,
): Boolean = resumed && windowFocused && !drawerOpen && !reducedMotion

/** Shared cover signals, written by MainActivity (window focus) and NavDrawer (drawer). */
object JellytipAmbient {
    /** Another window (a Dialog such as the CinemaSheet, the notification shade) holds window focus: false. */
    var windowFocused by mutableStateOf(true)

    /** The nav drawer is open over the page. */
    var drawerOpen by mutableStateOf(false)

    /** Something covers Home. */
    val covered: Boolean get() = !windowFocused || drawerOpen

    fun allowed(
        resumed: Boolean,
        reducedMotion: Boolean = false,
    ): Boolean = ambientAllowed(resumed, windowFocused, drawerOpen, reducedMotion)
}
