package com.github.damontecres.wholphin.jellytip.search

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber

/**
 * Play on the best match (tested in SearchPlayTest): where it stopped last time, or which episode is next, is looked up first. A lookup
 * that fails or is slow opens the title's own page instead, so the button never does nothing. When the person has left the page or changed
 * the words by the time it is known, nothing opens.
 */
class SearchPlay<T : Any>(
    private val scope: CoroutineScope,
    /** The page on screen (by identity). */
    private val here: () -> Any?,
    private val open: (T) -> Unit,
) {
    private var job: Job? = null
    private val _starting = MutableStateFlow<String?>(null)

    /** The card being looked up; null = none. */
    val starting: StateFlow<String?> = _starting.asStateFlow()

    fun play(
        key: String,
        otherwise: T,
        lookup: suspend () -> T?,
    ) {
        if (_starting.value == key) return // a second OK on the same button
        cancel()
        val from = here()
        _starting.value = key
        job =
            scope.launch {
                val found =
                    try {
                        withTimeoutOrNull(LOOKUP_MS) { lookup() }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Timber.w(e, "Search play lookup")
                        null
                    }
                _starting.value = null
                if (here() === from) open(found ?: otherwise)
            }
    }

    /** The words changed, or the page was left. */
    fun cancel() {
        job?.cancel()
        job = null
        _starting.value = null
    }

    companion object {
        /** Well inside the 3 s in which an OK may still open a title (JellytipNavGate). */
        const val LOOKUP_MS = 2_000L
    }
}
