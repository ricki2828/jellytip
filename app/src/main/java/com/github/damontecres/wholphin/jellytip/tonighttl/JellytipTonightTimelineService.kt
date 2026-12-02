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

        /** The row's answer with the person it was loaded for (null = none). */
        private val _row = MutableStateFlow<Pair<String, R.Timeline>?>(null)
        val row: StateFlow<Pair<String, R.Timeline>?> = _row.asStateFlow()

        fun clear() {
            _row.value = null
        }

        /** One visit: ask once; after a failure ask again a few times with the shared backoff (cancelled when Home leaves). */
        suspend fun visit() {
            val user = api.currentUserKey()
            if (user.isEmpty()) return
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
                        _row.value = user to load.timeline
                        return
                    }
                    R.Load.NotFound -> {
                        _row.value = null
                        return
                    }
                    R.Load.Error -> {
                        if (++attempt >= R.MAX_TRIES) {
                            _row.value = null // no row for a failure (a row from an earlier visit may be stale)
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
