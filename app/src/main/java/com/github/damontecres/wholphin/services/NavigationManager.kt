package com.github.damontecres.wholphin.services

import android.os.Looper
import androidx.navigation3.runtime.NavBackStack
import com.github.damontecres.wholphin.ui.nav.Destination
import org.acra.ACRA
import timber.log.Timber
import javax.inject.Inject
import com.github.damontecres.wholphin.jellytip.debug.JellytipNavGate
import com.github.damontecres.wholphin.jellytip.debug.JellytipTrace
import javax.inject.Singleton

internal val BROWSE_KINDS =
    setOf(
        org.jellyfin.sdk.model.api.BaseItemKind.COLLECTION_FOLDER,
        org.jellyfin.sdk.model.api.BaseItemKind.USER_VIEW,
        org.jellyfin.sdk.model.api.BaseItemKind.FOLDER,
    )

/**
 * Manages navigating between pages and manages the app's back stack
 *
 * Jellytip (30-Oct P0): this MUST be a singleton. e4946624 slipped [BROWSE_KINDS] in between the `@Singleton`
 * annotation and the class, so Hilt gave every ViewModel its own NavigationManager with its own back stack: their
 * navigations were traced but went to a list the screen never showed (live sport audio over a frozen Home).
 */
@Singleton
class NavigationManager
    @Inject
    constructor() {
        init {
            val n = instances.incrementAndGet()
            shared = this
            if (n > 1) {
                // Never again silently: a second instance means navigations can go to a back stack nobody shows
                JellytipTrace.log("nav", "ERROR NavigationManager instance #$n (must be a singleton)")
                Timber.e("NavigationManager instance #%d: must be a singleton", n)
            }
        }

        var backStack: MutableList<Destination> = NavBackStack(Destination.Home())

        /**
         * Jellytip: the Play moment, set by the screen that draws it. A library film or episode opens through it: it calls what it
         * is given once, when its sheet covers the screen (at once when there is nothing to show). Null = open at once.
         */
        @Volatile
        var playMoment: ((open: () -> Unit) -> Unit)? = null

        /**
         * Go to the specified [com.github.damontecres.wholphin.ui.nav.Destination]
         */
        fun navigateTo(
            destination: Destination,
            /** Jellytip: why (key, timer, player...); traced with the call site. */
            reason: String? = null,
        ) {
            navigateToChecked(destination, reason)
        }

        /**
         * Jellytip: [navigateTo] that says whether it went. From a browse page, only an explicit OK opens a title (see
         * JellytipNavGate); a blocked one returns false, so a caller that would start playback for it must not.
         */
        fun navigateToChecked(
            requested: Destination,
            reason: String? = null,
        ): Boolean {
            // Jellytip: an IPTV title the library also has opens the library page (one page per title), wherever it came from
            val resolved = com.github.damontecres.wholphin.jellytip.cards.JellytipTitleOpen.resolve(requested)
            // Jellytip: each stack entry gets its own identity (saved state is per entry, not per title)
            val destination = com.github.damontecres.wholphin.jellytip.nav.JellytipEntryNonce.stamp(resolved)
            if (resolved !== requested) JellytipTrace.nav("library copy", requested, destination, reason)
            val from = backStack.lastOrNull()
            if (!JellytipNavGate.allow(isBrowsePage(from), opensTitle(destination))) {
                JellytipTrace.nav("BLOCKED", from, destination, reason)
                Timber.w("Blocked navigation without OK: %s -> %s", from, destination)
                // Never silent: a launch that didn't go says so
                JellytipNavGate.onBlocked?.invoke(reason ?: destination.toString())
                return false
            }
            JellytipTrace.nav("to", from, destination, reason)
            val open = {
                backStack.add(destination)
                log()
            }
            val moment = playMoment
            val fromPlayer = from is Destination.Playback || from is Destination.PlaybackList
            if (moment != null && destination is Destination.Playback && !fromPlayer && Looper.myLooper() == Looper.getMainLooper()) {
                moment(open)
            } else {
                open()
            }
            return true
        }

        private fun isBrowsePage(d: Destination?): Boolean =
            d is Destination.Home ||
                d is Destination.Favorites ||
                d is Destination.Discover ||
                d is Destination.JellytipLiveTv ||
                (d is Destination.MediaItem && d.type in BROWSE_KINDS)

        private fun opensTitle(d: Destination): Boolean =
            when (d) {
                is Destination.MediaItem -> d.type !in BROWSE_KINDS
                is Destination.SeriesOverview,
                is Destination.Playback,
                is Destination.PlaybackList,
                is Destination.JellytipCollection,
                is Destination.JellytipLiveTvPlayer,
                is Destination.JellytipIptvPlay,
                is Destination.JellytipIptvDetails,
                is Destination.JellytipDiscover,
                is Destination.DiscoveredItem,
                -> true

                else -> false
            }

        /**
         * Go to the specified [Destination], but reset the back stack to Home first
         */
        fun navigateToFromDrawer(destination: Destination) {
            JellytipTrace.nav("drawer", backStack.lastOrNull(), destination)
            goToHome()
            backStack.add(destination)
            log()
        }

        /**
         * Go to the previous page
         */
        fun goBack() {
            JellytipTrace.nav("back", backStack.lastOrNull(), backStack.getOrNull(backStack.size - 2))
            synchronized(this) {
                if (backStack.size > 1) {
                    backStack.removeLastOrNull()
                }
            }
            log()
        }

        /**
         * Go all the way back to the home page
         */
        fun goToHome() {
            while (backStack.size > 1) {
                backStack.removeLastOrNull()
            }
            if (backStack[0] !is Destination.Home) {
                backStack[0] = Destination.Home()
            }
            log()
        }

        /**
         * Go all the way back to the home page, and reload it from scratch
         */
        fun reloadHome() {
            goToHome()
            val id = (backStack[0] as Destination.Home).id + 1
            backStack[0] = Destination.Home(id)
            log()
        }

        /**
         * Resets the backstack to the specified destination
         */
        /** Jellytip: swap the top entry (player -> player for the companion's "closer game"; Back still goes to what was under it). */
        fun replaceTop(destination: Destination) {
            JellytipTrace.nav("replaceTop", backStack.lastOrNull(), destination)
            if (backStack.isEmpty()) backStack.add(destination) else backStack[backStack.lastIndex] = destination
            log()
        }

        fun replace(destination: Destination) {
            JellytipTrace.nav("replace", backStack.lastOrNull(), destination)
            while (backStack.size > 1) {
                backStack.removeLastOrNull()
            }
            if (backStack.isEmpty()) {
                backStack.add(0, destination)
            } else {
                backStack[0] = destination
            }
            log()
        }

        companion object {
            private val instances = java.util.concurrent.atomic.AtomicInteger(0)

            /** Jellytip: the singleton, for menus drawn from plain values (an IPTV tile's Play / Play from library). */
            @Volatile
            var shared: NavigationManager? = null
                private set
        }

        private fun log() {
            val dest = backStack.lastOrNull().toString()
            Timber.i("Current Destination: %s", dest)
            ACRA.errorReporter.putCustomData("destination", dest)
        }
    }
