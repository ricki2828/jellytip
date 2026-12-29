package com.github.damontecres.wholphin.jellytip.iptv

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Brings the samples of [StreamMeter] to the server, one request at a time, oldest first. What could not be delivered waits here for the
 * next [send], also after its stream has ended. Samples of another person than the one signed in are thrown away, never sent.
 * Main thread only. [post] returns the answer code, null = not reached.
 */
class StreamReporter(
    private val scope: CoroutineScope,
    private val userKey: () -> String,
    private val post: suspend (StreamMeter, List<StreamMeter.Sample>) -> Int?,
) {
    private val meters = ArrayDeque<StreamMeter>()
    private var job: Job? = null

    /** The server has no such address (an older version): nothing is measured until the app starts again. */
    var off = false
        private set

    val waiting get() = meters.sumOf { it.size }

    fun add(m: StreamMeter) {
        meters += m
        while (meters.size > MAX_METERS) meters.removeFirst()
    }

    fun send() {
        if (off || job?.isActive == true) return
        job =
            scope.launch {
                try {
                    while (!off) {
                        meters.removeAll { it.user != userKey() || (it.ended && it.size == 0) }
                        val m = meters.firstOrNull { it.size > 0 } ?: return@launch
                        val batch = m.pending()
                        when (post(m, batch)) {
                            200, 400, 413 -> m.delivered(batch) // (400 / 413: it will not be taken the next time either)
                            404, 405 -> {
                                off = true
                                meters.clear()
                            }
                            else -> return@launch
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // no figures this time
                }
            }
    }

    private companion object {
        const val MAX_METERS = 20
    }
}
