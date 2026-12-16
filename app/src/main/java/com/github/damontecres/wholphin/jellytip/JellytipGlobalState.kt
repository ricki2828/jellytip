package com.github.damontecres.wholphin.jellytip

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Write app-wide snapshot state (the per-item registries: logo styles, tech badges, textless thumbs, scrims)
 * in the global snapshot, never in a composition's snapshot.
 *
 * 30-Oct P0: rows/specials payloads are parsed both during composition (the disk-cached answer read on the first
 * frame) and on IO threads (the fresh answer). A write from the composition and one from outside to the same map made
 * Compose throw "Unsupported concurrent change during composition" and the app crashed during the intro.
 */
inline fun <T> jellytipGlobalWrite(crossinline block: () -> T): T = Snapshot.global { block() }

/**
 * Per-key snapshot state for the app-wide registries. A `mutableStateMapOf` invalidates every reader on any write, so
 * each companion answer for one item (a tile's /backdrops call writes its tech, logo style, thumb kind) recomposed
 * every tile on screen: N tiles loading = N x N recompositions. Here a reader of one key only hears about that key.
 *
 * [get] lazily creates a per-key [MutableState] holder in the caller's snapshot so each reader subscribes ONLY to its
 * own key (O(1) recompositions) and never to a global insert counter. Writes that create a brand-new key from outside
 * composition allocate the holder inside [Snapshot.withMutableSnapshot] (nested under the global snapshot) so Compose
 * attaches a pre-existing baseline record readable by any already-open composition snapshot without throwing
 * "Reading a state that was created after the snapshot was taken".
 *
 * A bounded size cap ([maxEntries]) prevents unbounded memory growth across multi-day TV sessions, and [clear]
 * notifies active readers cleanly via [clearGeneration] (which only increments on [clear], never on key inserts).
 */
class JellytipKeyedState<K : Any, V : Any>(
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
) {
    private val holders = ConcurrentHashMap<K, MutableState<V?>>()
    private val evicting = AtomicBoolean(false)

    /** Bumped (globally) ONLY on [clear], never on individual key inserts. */
    private val clearGeneration: MutableState<Int> = jellytipGlobalWrite { mutableStateOf(0) }

    /** Observed read: recomposes ONLY when this key changes (or when [clear] is called). */
    operator fun get(key: K): V? {
        readOrNull(clearGeneration)
        val h =
            holders[key] ?: run {
                evictIfNeeded()
                holders.computeIfAbsent(key) { mutableStateOf(null) }
            }
        return try {
            h.value
        } catch (_: IllegalStateException) {
            null
        }
    }

    /** Unobserved check (callbacks, parsers): does [key] hold a value? */
    fun has(key: K): Boolean = holders[key]?.let { Snapshot.withoutReadObservation { readOrNull(it) } } != null

    /** Write only when the value changes (null = forget). */
    operator fun set(
        key: K,
        value: V?,
    ) {
        val existing = holders[key]
        if (existing == null) {
            if (value == null) return
            evictIfNeeded()
            val fresh = jellytipGlobalWrite { Snapshot.withMutableSnapshot { mutableStateOf<V?>(value) } }
            val raced = holders.putIfAbsent(key, fresh) ?: return
            writeHolder(raced, value)
            return
        }
        writeHolder(existing, value)
    }

    /** Drop all cached entries and notify active readers to re-read. */
    fun clear() {
        holders.clear()
        jellytipGlobalWrite {
            clearGeneration.value = (readOrNull(clearGeneration) ?: 0) + 1
        }
    }

    private fun writeHolder(
        h: MutableState<V?>,
        value: V?,
    ) {
        jellytipGlobalWrite {
            val current = Snapshot.withoutReadObservation { readOrNull(h) }
            if (current != value) h.value = value
        }
    }

    private fun evictIfNeeded() {
        if (holders.size < maxEntries) return
        if (!evicting.compareAndSet(false, true)) return
        try {
            val target = (maxEntries * 3) / 4
            var toRemove = holders.size - target
            // First pass: drop empty (null) holders from scrolled-past items that never had data.
            val nullIter = holders.entries.iterator()
            while (toRemove > 0 && nullIter.hasNext()) {
                val entry = nullIter.next()
                val v = Snapshot.withoutReadObservation { readOrNull(entry.value) }
                if (v == null) {
                    nullIter.remove()
                    toRemove--
                }
            }
            // Second pass: trim remaining entries down to target if still over cap.
            if (toRemove > 0) {
                val anyIter = holders.entries.iterator()
                while (toRemove > 0 && anyIter.hasNext()) {
                    anyIter.next()
                    anyIter.remove()
                    toRemove--
                }
            }
        } finally {
            evicting.set(false)
        }
    }

    private fun <T> readOrNull(s: MutableState<T>): T? =
        try {
            s.value
        } catch (_: IllegalStateException) {
            null
        }

    companion object {
        const val DEFAULT_MAX_ENTRIES = 2_000
    }
}

/**
 * Create the app-wide registries' snapshot state on the main thread before the first composition (called from
 * Application.onCreate), so no composition can start before their state exists. Belt and braces for the guarded reads
 * in [JellytipKeyedState]; objects with plain `mutableStateOf` fields have no such guard.
 */
fun jellytipInitGlobalState() {
    val touched =
        listOf<Any>(
            JellytipScrim,
            JellytipLogoTint,
            com.github.damontecres.wholphin.jellytip.cards.JellytipThumbTitles,
            com.github.damontecres.wholphin.jellytip.cards.JellytipTech,
            com.github.damontecres.wholphin.jellytip.me.JellytipMe,
            com.github.damontecres.wholphin.jellytip.home.JellytipTrailerControl,
            com.github.damontecres.wholphin.jellytip.library.JellytipSizes,
        )
    timber.log.Timber.d("jellytip global state ready (%d registries)", touched.size)
}
