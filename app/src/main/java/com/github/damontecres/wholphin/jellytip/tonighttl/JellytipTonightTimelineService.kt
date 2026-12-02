package com.github.damontecres.wholphin.jellytip.tonighttl

import com.github.damontecres.wholphin.jellytip.JellytipApi
import com.github.damontecres.wholphin.jellytip.journeys.JourneysV1
import com.github.damontecres.wholphin.jellytip.tonighttl.JellytipTonightTimelineRules as R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.URLEncoder
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

/*
 * Home "Tonight" row: one GET per Home visit (`v1/me/tonight/timeline?tz=<device zone>`), the person's own token
 * (JellytipApi.userCall, as JellytipRecapService). No worker, no polling. The person is read BEFORE the request and an answer for
 * someone else is dropped. Only a 404 is "missing"; a 503 / other failure keeps no row and is retried quietly (bounded) while the
 * visit lasts; nothing is cached as empty. [clear] runs on every user change (ServerRepository).
 */
@Singleton
class JellytipTonightTimelineService
    @Inject
    constructor(
        private val api: JellytipApi,
    ) {
        init {
            shared = this
        }

        /** An answer with the person it was loaded for and when. */
        data class Held(
            val user: String,
            val timeline: R.Timeline,
            val fetchedAtMs: Long,
        )

        private val _row = MutableStateFlow<Held?>(null)
        val row: StateFlow<Held?> = _row.asStateFlow()

        /** "Now" for the row (wall clock millis): moved by the one timer in the Home hook, and on every return to Home. */
        private val _tick = MutableStateFlow(System.currentTimeMillis())
        val tick: StateFlow<Long> = _tick.asStateFlow()

        fun touch() {
            _tick.value = System.currentTimeMillis()
        }

        fun clear() {
            _row.value = null
        }

        /** One visit: ask once; after a failure ask again a few times with the shared backoff (cancelled when Home leaves). */
        suspend fun visit() {
            val user = api.currentUserKey()
            if (user.isEmpty()) return
            // A return to Home within 10 minutes of the last answer does not ask again
            _row.value?.let { if (it.user == user && R.fresh(it.fetchedAtMs, System.currentTimeMillis())) return }
            val tz = URLEncoder.encode(ZoneId.systemDefault().id, "UTF-8")
            var attempt = 0
            while (true) {
                val r =
                    try {
                        api.userCall("v1/me/tonight/timeline?tz=$tz", timeoutMs = 15_000)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        null
                    }
                if (!R.stillSamePerson(user, api.currentUserKey())) return
                when (val load = R.parse(r?.first, r?.second)) {
                    is R.Load.Ok -> {
                        _row.value = Held(user, load.timeline, System.currentTimeMillis())
                        return
                    }
                    R.Load.NotFound -> {
                        _row.value = null
                        return
                    }
                    R.Load.Error -> {
                        if (++attempt >= R.MAX_TRIES) {
                            // A failed refresh keeps the row: it still hides by time (R.live), so it can never outstay its slots
                            return
                        }
                        delay(JourneysV1.backoffMs(attempt - 1))
                    }
                }
            }
        }

        companion object {
            @Volatile
            var shared: JellytipTonightTimelineService? = null
                private set
        }
    }
