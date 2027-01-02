package com.github.damontecres.wholphin.services

import android.app.SearchManager
import android.content.Intent
import androidx.annotation.VisibleForTesting
import com.github.damontecres.wholphin.data.CurrentUser
import com.github.damontecres.wholphin.data.RestoredSession
import com.github.damontecres.wholphin.data.ServerRepository
import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.data.model.JellyfinServer
import com.github.damontecres.wholphin.ui.detail.series.SeasonEpisodeIds
import com.github.damontecres.wholphin.ui.nav.Destination
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.userLibraryApi
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.serializer.toUUIDOrNull
import timber.log.Timber
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class IntentService
    @Inject
    constructor(
        private val api: ApiClient,
        private val serverRepository: ServerRepository,
        private val userPreferencesService: UserPreferencesService,
    ) {
        /** A link that waits for [user] to sign in: nobody else gets it. */
        private class Waiting(
            val intent: Intent,
            val server: UUID,
            val user: UUID,
            val since: Long,
        )

        private val waiting = AtomicReference<Waiting?>(null)

        /** Whose PIN was asked last. The profile list forgets the stored last person, and a second link still has to find them. */
        @Volatile
        private var asked: CurrentUser? = null

        @VisibleForTesting
        internal var now: () -> Long = { android.os.SystemClock.elapsedRealtime() }

        /**
         * Jellytip: what a link may open, in one place for every kind of link, our launcher cards and the screensaver. NoOp = the
         * normal app start, which asks for the PIN when the profile has one.
         */
        suspend fun parseIntent(intent: Intent): IntentResult {
            // The newest start counts: what waited for a PIN until now is forgotten
            waiting.set(null)
            // Jellytip: no link picks the profile, whatever it opens and however it is sent (else it could go from a kid to a
            // grown-up): normal app start. Nobody who sends us links names one.
            if (intent.getStringParam(INTENT_USER_ID) != null || intent.getStringParam(INTENT_SERVER_ID) != null) return IntentResult.NoOp
            // Behind a PIN nothing is read or opened yet: the profile list shows, and the link waits for this person's PIN
            val last = serverRepository.current.value ?: serverRepository.lastPerson() ?: asked
            if (last?.user?.isProtected == true && !intent.isPlainStart()) {
                waiting.set(Waiting(Intent(intent), last.server.id, last.user.id, now()))
                asked = last
                return IntentResult.Locked(last.server)
            }
            val result = parse(intent)
            return when {
                // Behind the profile list a profile with a PIN is still the current one: nothing opens in it without the PIN
                result is IntentResult.Target && serverRepository.current.value?.user?.isProtected == true -> IntentResult.NoOp

                // An error opens the profile list: never for a kid, or while it is not known yet who it is
                result is IntentResult.Error && com.github.damontecres.wholphin.jellytip.kids.JellytipKids.rulesFlow.value != com.github.damontecres.wholphin.jellytip.kids.KidsRules.Adult -> IntentResult.NoOp

                else -> result
            }
        }

        /**
         * The link that waited for [person], who has just signed in with the PIN or password. It is read only now, by the rules of
         * this person. Null = nothing waited, it was for somebody else, or it waited too long.
         */
        suspend fun openWaiting(person: CurrentUser): IntentResult.Target? {
            asked = null
            val link = waiting.getAndSet(null) ?: return null
            if (link.user != person.user.id || link.server != person.server.id || now() - link.since > KEEP_LINK_MS) return null
            val result =
                try {
                    withTimeoutOrNull(OPEN_LINK_MS) { parse(link.intent, signedIn = true) } ?: IntentResult.Error("The title did not answer in time")
                } catch (ex: CancellationException) {
                    throw ex
                } catch (ex: Exception) {
                    Timber.w(ex, "Error opening the link that waited for the PIN")
                    IntentResult.Error("Could not open the title")
                }
            if (serverRepository.current.value?.user?.id != person.user.id) return null
            return when (result) {
                is IntentResult.Target -> result
                is IntentResult.Error -> IntentResult.Target(emptyList(), toast = result.message)
                else -> null
            }
        }

        /** While a link waits for a PIN: where the profile list is, so that coming back to the app shows that list again. */
        fun waitingAt(): JellyfinServer? = waiting.get()?.takeIf { now() - it.since <= KEEP_LINK_MS }?.let { asked?.server }

        /** The app opened from its icon: no title, no address. */
        private fun Intent.isPlainStart() =
            (action.isNullOrBlank() || action == Intent.ACTION_MAIN) && data == null && getStringExtra(INTENT_ITEM_TYPE) == null &&
                getStringExtra(com.github.damontecres.wholphin.jellytip.tvrow.JellytipTvRows.EXTRA_USER) == null

        private suspend fun parse(
            intent: Intent,
            signedIn: Boolean = false,
        ): IntentResult {
            Timber.v("Parsing intent %s", intent)
            Timber.v("Intent extras: %s", intent.extras)
            Timber.v("Intent data: %s", intent.data)
            // Jellytip (t5n): the system screensaver's "OK to watch" on a favourite's game
            if (intent.action == com.github.damontecres.wholphin.jellytip.iptv.SportAmbientIntent.ACTION_WATCH) {
                val ch = intent.getStringExtra(com.github.damontecres.wholphin.jellytip.iptv.SportAmbientIntent.EXTRA_CHANNEL)
                val match = intent.getStringExtra(com.github.damontecres.wholphin.jellytip.iptv.SportAmbientIntent.EXTRA_MATCH)
                // Kids mode: a sport takeover never opens a live channel for a kid
                if (ch.isNullOrBlank() || (serverRepository.current.value == null && prepare() != null) || !knownAdult()) return IntentResult.NoOp
                return IntentResult.Target(listOf(Destination.JellytipLiveTvPlayer(ch, match)))
            }
            val action = intent.action ?: intent.data?.host
            val watchLink = action == ACTION_WATCH_LINK || action == "watch"
            // Goes on with an internet TV title
            val resumeLink = action == ACTION_RESUME_LINK || action == "resume"
            // Another app sends a search link as a plain link (VIEW), so its address counts, not its action
            val searchLink = intent.data?.scheme == "wholphin" && intent.data?.host == "search"
            // None of them carries the stamp of our own launcher cards. By the address too: sent as a plain link (VIEW) it is no such link
            val ownAddress = intent.data?.scheme == "wholphin" && intent.data?.host in setOf("watch", "resume", "search")
            val searchAction = action == Intent.ACTION_SEARCH || action == "search"
            if ((watchLink || resumeLink || searchAction || ownAddress) && intent.hasExtra(com.github.damontecres.wholphin.jellytip.tvrow.JellytipTvRows.EXTRA_USER)) return IntentResult.NoOp

            // Jellytip: an item card without a profile stamp is from before the kids / profile checks: normal app start, never the item
            if (intent.getStringExtra(INTENT_ITEM_TYPE) != null && intent.getStringExtra(com.github.damontecres.wholphin.jellytip.tvrow.JellytipTvRows.EXTRA_USER) == null) return IntentResult.NoOp
            // Jellytip: a card from our launcher rows (Watch Next / Recently added / Tonight)
            if (intent.getStringExtra(com.github.damontecres.wholphin.jellytip.tvrow.JellytipTvRows.EXTRA_USER) != null) return parseTvRowCard(intent)
            if (
                intent.getStringParam(INTENT_ITEM_TYPE) == null &&
                (action == Intent.ACTION_MAIN || action.isNullOrBlank())
            ) {
                // Normal app launch
                return IntentResult.NoOp
            }

            val result = if (signedIn) null else prepare()
            if (result != null) {
                return result
            }

            // Existence of this key implies launching from Play Next channel
            if (intent.getStringParam(INTENT_ITEM_TYPE) != null) {
                return getDestinationFromChannel(intent)?.let {
                    IntentResult.Target(
                        destinations = listOf(it),
                        addHomeToBackStack = false,
                    )
                } ?: IntentResult.Error("Invalid parameters")
            }

            // Jellytip: a live channel from another app on this TV. After prepare(), so a cold start is signed in and a PIN is never passed.
            if (watchLink) {
                // Kids mode: another app never opens a live channel for a kid (first: an error would open the profile list)
                if (!knownAdult()) return IntentResult.NoOp
                val channel = intent.data?.getQueryParameter("channel")?.takeIf { it.isNotBlank() } ?: return IntentResult.Error("No channel in the link")
                return IntentResult.Target(listOf(Destination.JellytipLiveTvPlayer(channel, intent.data?.getQueryParameter("match"))))
            }

            if (resumeLink) return parseResumeLink(intent)

            if (searchLink) {
                if (!knownAdult()) return IntentResult.NoOp
                return IntentResult.Target(listOf(Destination.Search(intent.data?.getQueryParameter(SearchManager.QUERY)?.trim().orEmpty())))
            }

            if (action == Intent.ACTION_SEARCH || action == "search") {
                val query = intent.getStringParam(SearchManager.QUERY)
                return IntentResult.Target(listOf(Destination.Search(query ?: "")))
            }

            val itemId = intent.getStringParam("itemId")?.toUUIDOrNull()
            val item =
                itemId?.let {
                    try {
                        api.userLibraryApi
                            .getItem(itemId)
                            .content
                            .let { BaseItem(it) }
                    } catch (ex: Exception) {
                        Timber.w(ex, "Error fetching item %s", itemId)
                        return IntentResult.Error("Could not fetch item $itemId")
                    }
                }
            val itemDestination = item?.destination()

            val destinations =
                when (action) {
                    Intent.ACTION_VIEW, "view" -> {
                        if (itemDestination != null) {
                            listOf(itemDestination)
                        } else {
                            // Will go to the home page
                            emptyList()
                        }
                    }

                    ACTION_PLAYBACK, "play" -> {
                        if (itemId == null || itemDestination == null) {
                            return IntentResult.Error("Cannot start playback with no itemId")
                        }
                        val position = intent.getLongParam("position")?.coerceAtLeast(0)
                        val shuffle = intent.getBooleanExtra("shuffle", false)

                        val playbackDestination =
                            Destination.Playback(
                                itemId = itemId,
                                positionMs = position ?: 0L,
                                shuffle = shuffle,
                                // No position given: the saved place
                                placeOf =
                                    item?.type?.takeIf { position == null }?.let {
                                        com.github.damontecres.wholphin.jellytip.playback.JellytipStartPlace
                                            .pageKind(it)
                                    },
                            )

                        if (itemDestination is Destination.Playback) {
                            listOf(playbackDestination)
                        } else {
                            listOf(
                                itemDestination,
                                playbackDestination,
                            )
                        }
                    }

                    else -> {
                        return IntentResult.Error("Invalid action: ${intent.action}")
                    }
                }

            return IntentResult.Target(destinations, true)
        }

        /**
         * Jellytip: goes on with an internet TV film, episode or recording from another app on this TV, as OK on its Continue
         * Watching tile does: at the place saved for the person signed in now. When that can't be read nothing plays, because the
         * player saves over it: the title's page opens. `kind=page` only opens that page. After prepare(), like a live channel
         * link, and only once the person is known to be a grown-up: right after a cold start that takes a moment.
         */
        private suspend fun parseResumeLink(intent: Intent): IntentResult {
            val kids = com.github.damontecres.wholphin.jellytip.kids.JellytipKids
            val unknown = com.github.damontecres.wholphin.jellytip.kids.KidsRules.Unknown
            val adult = com.github.damontecres.wholphin.jellytip.kids.KidsRules.Adult
            val person = serverRepository.current.value?.user?.id
            if (withTimeoutOrNull(RULES_WAIT_MS) { kids.rulesFlow.first { it != unknown } } != adult) return IntentResult.NoOp

            fun q(key: String) = intent.data?.getQueryParameter(key)?.takeIf { it.isNotBlank() }
            val start = com.github.damontecres.wholphin.jellytip.iptv.IptvFilmStart
            val id = q("id") ?: return IntentResult.NoOp
            val kind = q("kind")
            val series = q("series")
            val title = q("title").orEmpty()
            if (kind == "page") return IntentResult.Target(listOf(Destination.JellytipIptvDetails(id = id, title = title)))
            val place =
                when {
                    kind == "movie" -> start.placeOf(id)
                    kind == "episode" && series != null -> start.placeOf(series, id)
                    kind == "recording" -> start.placeOfRecording(id)
                    else -> return IntentResult.NoOp
                }
            // Another person may have signed in while the place was read: it is not theirs, and the player would save over theirs
            if (kids.rulesFlow.value != adult || serverRepository.current.value?.user?.id != person) return IntentResult.NoOp
            if (place == null) {
                val page = if (kind == "recording") null else Destination.JellytipIptvDetails(id = series ?: id, title = title, pick = true)
                return IntentResult.Target(listOfNotNull(page), toast = start.UNREADABLE)
            }
            // Shown as in progress: exactly where it stopped. Else the usual rule, so that a few seconds in is the beginning.
            val at = if (q("started") == "1") place.exactMs else place.ms
            return IntentResult.Target(
                listOf(
                    when (kind) {
                        "movie" -> Destination.JellytipIptvPlay(title = title, vodId = id, resumeMs = at)
                        "episode" -> Destination.JellytipIptvPlay(title = title, seriesId = series, episodeId = id, resumeMs = at)
                        else -> Destination.JellytipIptvPlay(title = title, recordingId = id, resumeMs = at)
                    },
                ),
            )
        }

        /**
         * A launcher card. Never bypasses the picker / PIN: if nobody is signed in and auto sign-in is off, the user is
         * protected, another profile is signed in, or the rules are not "Adult", the app just starts normally (NoOp). Tonight
         * opens Game Centre; an item opens its page, and a continue card also resumes (library file: no provider stream).
         */
        private suspend fun parseTvRowCard(intent: Intent): IntentResult {
            val cardUser = intent.getStringExtra(com.github.damontecres.wholphin.jellytip.tvrow.JellytipTvRows.EXTRA_USER)
            if (serverRepository.current.value == null && prepare() != null) return IntentResult.NoOp
            val current = serverRepository.current.value?.user?.id?.toString()
            if (!com.github.damontecres.wholphin.jellytip.tvrow.JellytipTvRowRules.mayOpenCard(
                    com.github.damontecres.wholphin.jellytip.kids.JellytipKids.rulesFlow.value,
                    cardUser,
                    current,
                )
            ) {
                return IntentResult.NoOp
            }
            if (intent.action == com.github.damontecres.wholphin.jellytip.tvrow.JellytipTvRows.ACTION_TONIGHT) {
                com.github.damontecres.wholphin.jellytip.iptv.SportBoardLink.set(intent.getStringExtra(com.github.damontecres.wholphin.jellytip.tvrow.JellytipTvRows.EXTRA_FID))
                return IntentResult.Target(listOf(Destination.JellytipUpcomingSport), addHomeToBackStack = true)
            }
            val dest = getDestinationFromChannel(intent) ?: return IntentResult.NoOp
            val itemId = intent.getStringExtra(INTENT_ITEM_ID)?.toUUIDOrNull()
            var realKind: String? = null // the type the SERVER says the item is (the intent's type is not trusted for resume)
            // Existence first (the details load's own request): a 404 goes Home with the not-found message and the card is removed;
            // any other error carries on (the page shows its retry screen) and never clears the card
            if (itemId != null) {
                val gone =
                    try {
                        realKind = api.userLibraryApi.getItem(itemId).content.type.serialName
                        false
                    } catch (ex: org.jellyfin.sdk.api.client.exception.InvalidStatusException) {
                        ex.status == 404
                    } catch (ex: Exception) {
                        false
                    }
                if (gone) return IntentResult.Target(emptyList(), addHomeToBackStack = true, toast = "It isn't on the server any more.", removeCardItemId = itemId.toString())
            }
            val pos = intent.getLongExtra(com.github.damontecres.wholphin.jellytip.tvrow.JellytipTvRows.EXTRA_POSITION_MS, -1L)
            // Resume only when the server's own type is a film or episode; any other type opens the details page
            return if (itemId != null && pos > 0 && com.github.damontecres.wholphin.jellytip.tvrow.JellytipTvRowRules.allowedKind(realKind)) {
                // The card was written a while ago: the place is the server's now
                val placeOf =
                    BaseItemKind.fromNameOrNull(realKind.orEmpty())?.let {
                        com.github.damontecres.wholphin.jellytip.playback.JellytipStartPlace
                            .pageKind(it)
                    }
                IntentResult.Target(listOf(dest, Destination.Playback(itemId = itemId, positionMs = pos, placeOf = placeOf)), addHomeToBackStack = false)
            } else {
                IntentResult.Target(listOf(dest), addHomeToBackStack = false)
            }
        }

        /** Another app's link works only for a grown-up, and right after a cold start the rules take a moment. */
        private suspend fun knownAdult(): Boolean {
            val kids = com.github.damontecres.wholphin.jellytip.kids.JellytipKids
            val rules = withTimeoutOrNull(RULES_WAIT_MS) { kids.rulesFlow.first { it != com.github.damontecres.wholphin.jellytip.kids.KidsRules.Unknown } }
            return rules == com.github.damontecres.wholphin.jellytip.kids.KidsRules.Adult
        }

        /** Signs the last person in again when that is allowed; null = go on. Never another one. */
        @VisibleForTesting
        internal suspend fun prepare(): IntentResult? {
            val appPrefs = userPreferencesService.flow.first().appPreferences

            return if (appPrefs.signInAutomatically) {
                Timber.v("No current user, so restoring last")
                val result = serverRepository.restoreLastSession()
                Timber.v("Restored result=%s", result)
                when (result) {
                    RestoredSession.None,
                    is RestoredSession.ServerOnly,
                    -> {
                        IntentResult.Error("Could not auto sign-in")
                    }

                    is RestoredSession.Success -> {
                        if (result.currentUser.user.isProtected) {
                            IntentResult.Error("Could not auto sign-in, user is protected")
                        } else {
                            null
                        }
                    }
                }
            } else {
                IntentResult.Error("Auto sign-in not enabled")
            }
        }

        private fun Intent.getStringParam(key: String) = getStringExtra(key) ?: data?.getQueryParameter(key)

        private fun Intent.getLongParam(key: String) =
            getLongExtra(key, -1).takeIf { it >= 0 } ?: data?.getQueryParameter(key)?.toLongOrNull()

        private fun getDestinationFromChannel(intent: Intent): Destination? =
            intent.let {
                val itemId =
                    it.getStringExtra(INTENT_ITEM_ID)?.toUUIDOrNull()
                val type =
                    it.getStringExtra(INTENT_ITEM_TYPE)?.let(BaseItemKind::fromNameOrNull)
                if (itemId != null && type != null) {
                    val seriesId = it.getStringExtra(INTENT_SERIES_ID)?.toUUIDOrNull()
                    val seasonId = it.getStringExtra(INTENT_SEASON_ID)?.toUUIDOrNull()
                    val episodeNumber = it.getIntExtra(INTENT_EPISODE_NUMBER, -1)
                    val seasonNumber = it.getIntExtra(INTENT_SEASON_NUMBER, -1)
                    if (seriesId != null && seasonId != null && episodeNumber >= 0 && seasonNumber >= 0) {
                        Destination.SeriesOverview(
                            itemId = seriesId,
                            type = BaseItemKind.SERIES,
                            seasonEpisode =
                                SeasonEpisodeIds(
                                    seasonId = seasonId,
                                    seasonNumber = seasonNumber,
                                    episodeId = itemId,
                                    episodeNumber = episodeNumber,
                                ),
                        )
                    } else {
                        Destination.MediaItem(itemId, type)
                    }
                } else {
                    null
                }
            }

        companion object {
            const val INTENT_ITEM_ID = "itemId"
            const val INTENT_ITEM_TYPE = "itemType"
            const val INTENT_SERIES_ID = "seriesId"
            const val INTENT_EPISODE_NUMBER = "epNum"
            const val INTENT_SEASON_NUMBER = "seaNum"
            const val INTENT_SEASON_ID = "seaId"
            const val INTENT_SERVER_ID = "serverId"
            const val INTENT_USER_ID = "userId"

            const val ACTION_PLAYBACK = "com.github.damontecres.wholphin.PLAYBACK"
            const val ACTION_WATCH_LINK = "com.github.damontecres.wholphin.WATCH"
            private const val RULES_WAIT_MS = 3_000L

            /** How long a link waits for the PIN. */
            @VisibleForTesting
            internal const val KEEP_LINK_MS = 5 * 60_000L
            private const val OPEN_LINK_MS = 10_000L
            const val ACTION_RESUME_LINK = "com.github.damontecres.wholphin.RESUME"
        }
    }

sealed interface IntentResult {
    data class Error(
        val message: String,
    ) : IntentResult

    data object NoOp : IntentResult

    /** The profile has a PIN: show the profile list of [server]. The link opens after the PIN ([IntentService.openWaiting]). */
    data class Locked(
        val server: JellyfinServer,
    ) : IntentResult

    data class Target(
        val destinations: List<Destination>,
        val addHomeToBackStack: Boolean = true,
        /** Jellytip launcher card whose item is gone: shown as a toast, and the card is removed right then. */
        val toast: String? = null,
        val removeCardItemId: String? = null,
    ) : IntentResult
}

/** Puts what a link opens on the page stack. The caller shows the app. */
internal fun NavigationManager.open(target: IntentResult.Target) {
    if (target.addHomeToBackStack) reloadHome() else backStack.clear()
    backStack.addAll(target.destinations)
}

/** What a link has to say besides opening. */
internal suspend fun IntentResult.Target.tell(context: android.content.Context) {
    removeCardItemId?.let { com.github.damontecres.wholphin.jellytip.tvrow.JellytipTvRows.removeItemCard(context, it) }
    toast?.let { com.github.damontecres.wholphin.ui.showToast(context, it) }
}
