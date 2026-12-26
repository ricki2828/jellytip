package com.github.damontecres.wholphin.jellytip.journeys

import com.github.damontecres.wholphin.jellytip.JellytipApi
import com.github.damontecres.wholphin.jellytip.debug.JellytipTrace
import com.github.damontecres.wholphin.jellytip.similar.JellytipSimilar
import com.github.damontecres.wholphin.services.FavoriteWatchManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import org.jellyfin.sdk.model.serializer.toUUID
import org.json.JSONObject
import java.net.URLEncoder
import javax.inject.Inject
import javax.inject.Singleton

/** A load: the answer, a real "not there" (404 only), a server without Journeys v1, or a failure (Retry, never cached). */
sealed interface JvLoad<out T> {
    data class Ok<T>(
        val value: T,
    ) : JvLoad<T>

    data object NotFound : JvLoad<Nothing>

    /** The list route is unknown to this server (Journeys v1 not deployed): the page falls back to the client-built journeys. */
    data object NoRoute : JvLoad<Nothing>

    data class Failed(
        val status: Int?,
    ) : JvLoad<Nothing>
}

/** "Get it" (admin): queued, or why not (the caps / disk floor text from /v1/request). */
sealed interface JvGet {
    data class Queued(
        val tmdbId: Int?,
    ) : JvGet

    data class Refused(
        val reason: String,
    ) : JvGet

    /** The ask did not get through (network / 5xx / 429): "Try again", not a refusal. */
    data class Failed(
        val reason: String,
    ) : JvGet
}

/*
 * Journeys v1 calls (spec ~/ai/state/fleet/jellytip-journeys-v1-spec.md): every route needs the person's own token (userCall).
 * Nothing is cached across people: [active] (the Home hero slide) is reset on a profile switch, and a page always loads fresh.
 */
@Singleton
class JellytipJourneysV1Service
    @Inject
    constructor(
        private val api: JellytipApi,
        @param:dagger.hilt.android.qualifiers.ApplicationContext private val context: android.content.Context,
        /** His order of each journey's strip (journey page, list hero, Home slide all read it). */
        val orders: JellytipJourneyOrderStore,
        private val images: com.github.damontecres.wholphin.services.ImageUrlService,
        private val watch: FavoriteWatchManager,
    ) {
        init {
            shared = this
        }

        /** The film each journey offers this visit: every place that shows or plays "tonight's" reads this. */
        val picks get() = orders.picks

        /** A short confirmation (start / remove / drop), on the main thread. */
        fun toast(text: String) {
            scope.launch { runCatching { com.github.damontecres.wholphin.ui.showToast(context, text, android.widget.Toast.LENGTH_SHORT) } }
        }

        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        /** The active journey for the Home hero slide, with the person it was loaded for. */
        private val _active = MutableStateFlow<Pair<String, JvSummary>?>(null)
        val active: StateFlow<Pair<String, JvSummary>?> = _active.asStateFlow()

        /** The active journey's summary if it belongs to whoever is signed in now. */
        fun activeFor(user: String): JvSummary? = _active.value?.takeIf { it.first == user }?.second

        private fun enc(id: String) = URLEncoder.encode(id, "UTF-8")

        suspend fun home(): JvLoad<JvHome> {
            val user = api.currentUserKey()
            val r = fetchHome(user)
            // The Movies page has a Journeys tab only when there are any (a server without this route has the older page)
            com.github.damontecres.wholphin.jellytip.nav.JellytipRoomStock.note(
                user,
                com.github.damontecres.wholphin.jellytip.nav.JellytipRooms.Tab.JOURNEYS,
                when {
                    r is JvLoad.Ok -> if (r.value.isEmpty) com.github.damontecres.wholphin.jellytip.nav.JellytipRoomStock.Has.NO else com.github.damontecres.wholphin.jellytip.nav.JellytipRoomStock.Has.YES
                    r is JvLoad.Failed -> com.github.damontecres.wholphin.jellytip.nav.JellytipRoomStock.Has.FAILED
                    else -> com.github.damontecres.wholphin.jellytip.nav.JellytipRoomStock.Has.YES
                },
            )
            return r
        }

        private suspend fun fetchHome(user: String): JvLoad<JvHome> {
            val r = api.userCall("v1/journeys", timeoutMs = 12_000) ?: return JvLoad.Failed(null)
            if (JourneysV1.isRouteMissing(r.first, r.second)) return JvLoad.NoRoute
            if (r.first != 200) {
                JellytipTrace.log("journeys", "list ${r.first}")
                return JvLoad.Failed(r.first)
            }
            val h = JourneysV1.home(r.second, api.companionBase()) ?: return JvLoad.Failed(r.first)
            if (user == api.currentUserKey()) _active.value = h.activeSummary?.let { user to it }
            return JvLoad.Ok(h)
        }

        /** One journey with its steps and the film it offers this visit ([JvJourney.pick]). */
        suspend fun journey(id: String): JvLoad<JvJourney> {
            val user = picks.user()
            val who = api.currentUserKey()
            val r = api.userCall("v1/journeys/${enc(id)}", timeoutMs = 12_000) ?: return JvLoad.Failed(null)
            if (JourneysV1.isNotFound(r.first)) return JvLoad.NotFound
            if (r.first != 200) return JvLoad.Failed(r.first)
            val j = JourneysV1.journey(r.second, api.companionBase()) ?: return JvLoad.Failed(r.first)
            // Another profile took over meanwhile: this answer is not theirs (asked again, for them)
            if (picks.user() != user || api.currentUserKey() != who) return JvLoad.Failed(null)
            return JvLoad.Ok(picks.offer(user, j.copy(steps = JourneyMarks.over(who, j.steps).map(::withOwnArt)), orders.read(id)))
        }

        /** A library film without TMDB art: its own backdrop from the library (never another film's; not asked for until it is drawn). */
        private fun withOwnArt(st: JvStep): JvStep {
            if (st.backdrop != null || st.source != JvSource.LIBRARY) return st
            val uuid = st.itemId?.let { runCatching { it.toUUID() }.getOrNull() } ?: return st
            return st.copy(backdrop = images.getItemImageUrl(uuid, org.jellyfin.sdk.model.api.ImageType.BACKDROP, maxWidth = 1920))
        }

        /** [j] after his order changed to [order] (null = reset): the film it offers now. */
        fun reordered(
            j: JvJourney,
            order: List<String>?,
        ): JvJourney = picks.offer(picks.user(), j, order)

        /** Home: refresh the hero slide's journey (quietly; a failure keeps what was there for this person). */
        suspend fun refreshActive(): JvLoad<JvHome> {
            val user = api.currentUserKey()
            if (_active.value?.first != user) _active.value = null
            return try {
                home()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                JvLoad.Failed(null)
            }
        }

        /** Skip a film of the journey: true when the server took it. Sent to the end also when he leaves the page meanwhile. */
        suspend fun skip(
            id: String,
            tmdbId: Int,
        ): Boolean {
            JellytipTrace.log("journeys", "skip $id $tmdbId")
            return scope
                .async {
                    val r = runCatching { api.userCall("v1/journeys/${enc(id)}/event", body = eventBody("skip", tmdbId)) }.getOrNull()
                    r != null && r.first in 200..299
                }.await()
        }

        /**
         * A film of a journey seen without playing it here ([JourneyChoice.canMarkWatched]): a library film as everywhere else in the
         * app, an IPTV film by the route its own page uses. True when the server took it. Sent to the end also when he leaves the page.
         */
        suspend fun markWatched(st: JvStep): Boolean {
            JellytipTrace.log("journeys", "mark watched ${st.source} ${st.tmdbId}")
            return scope
                .async {
                    runCatching {
                        when (st.source) {
                            JvSource.LIBRARY -> {
                                watch.setWatched(requireNotNull(st.itemId).toUUID(), true)
                                true
                            }
                            JvSource.IPTV -> {
                                val body = JSONObject().put("id", requireNotNull(st.iptv).id).put("played", true).toString()
                                val r = api.userCall("v1/iptv/played", body = body)
                                val ok = r != null && r.first in 200..299
                                if (ok) JellytipSimilar.invalidate()
                                ok
                            }
                            else -> false
                        }
                    }.getOrDefault(false)
                }.await()
        }

        /** start | pause | drop: true when the server took it (2xx). The caller rolls back and says so on false (web api:243-256). */
        suspend fun act(
            id: String,
            what: String,
        ): Boolean {
            JellytipTrace.log("journeys", "$what $id")
            val r =
                try {
                    api.userCall("v1/journeys/${enc(id)}/$what", body = "{}")
                } catch (e: CancellationException) {
                    throw e // Back before the answer: no rollback, no toast; the next load shows the truth
                } catch (e: Exception) {
                    null
                }
            return r != null && r.first in 200..299
        }

        /** start / play of one play, strictly in order. */
        fun signals(
            id: String,
            list: List<JourneysV1.Signal>,
        ) {
            if (list.isEmpty()) return
            JellytipTrace.log("journeys", "signals $id ${list.size}")
            scope.launch {
                for (sig in list) {
                    val r =
                        runCatching {
                            when (sig) {
                                JourneysV1.Signal.Start -> api.userCall("v1/journeys/${enc(id)}/start", body = "{}")
                                is JourneysV1.Signal.Play -> api.userCall("v1/journeys/${enc(id)}/event", body = eventBody("play", sig.tmdbId))
                            }
                        }.also { res -> res.exceptionOrNull()?.let { if (it is CancellationException) throw it } }.getOrNull()
                    // "Added to your journeys" only once the server took the start
                    if (sig == JourneysV1.Signal.Start && r != null && r.first in 200..299) toast(JourneysV1.TOAST_ADDED)
                }
            }
        }

        private fun eventBody(
            type: String,
            tmdbId: Int,
        ) = JSONObject().put("type", type).put("tmdbId", tmdbId).toString()

        /** Get it: [body] {} = the next missing step; {"index", "tmdbId"} = that step ([JourneysV1.getBody]). */
        suspend fun get(
            id: String,
            body: String = "{}",
        ): JvGet {
            val r = api.userCall("v1/journeys/${enc(id)}/get", body = body, timeoutMs = 20_000) ?: return JvGet.Failed("Couldn't reach the server. Try again.")
            val o = runCatching { JSONObject(r.second) }.getOrNull()
            return when (r.first) {
                200 -> JvGet.Queued(o?.optInt("tmdbId", 0)?.takeIf { it > 0 })
                401 -> JvGet.Refused("You're signed out. Sign in again to get films.")
                403 -> JvGet.Refused("Only an admin can get films.")
                409 -> JvGet.Refused(o?.optString("reason")?.takeIf { it.isNotBlank() } ?: "Can't get it right now.")
                404 -> JvGet.Refused("That step isn't in this journey any more. Go back and open it again.")
                else -> JvGet.Failed("Couldn't ask for it (${r.first}). Try again.")
            }
        }

        companion object {
            /** Set when Hilt builds the singleton (Home reaches it without plumbing, as JellytipApi.shared). */
            @Volatile
            var shared: JellytipJourneysV1Service? = null
                private set
        }
    }
