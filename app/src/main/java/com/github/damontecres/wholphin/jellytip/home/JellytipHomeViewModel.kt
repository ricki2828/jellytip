package com.github.damontecres.wholphin.jellytip.home

import androidx.datastore.core.DataStore
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.jellytip.JellytipApi
import com.github.damontecres.wholphin.jellytip.JellytipExtras
import com.github.damontecres.wholphin.jellytip.JellytipSettings
import com.github.damontecres.wholphin.jellytip.cache.ImagePick
import com.github.damontecres.wholphin.jellytip.cache.JellytipImagePick
import com.github.damontecres.wholphin.jellytip.cache.jellytipBackdropUrl
import com.github.damontecres.wholphin.jellytip.cache.jellytipHeroItemId
import com.github.damontecres.wholphin.jellytip.specials.JellytipSpecialsService
import com.github.damontecres.wholphin.preferences.AppPreferences
import com.github.damontecres.wholphin.services.ImageUrlService
import com.github.damontecres.wholphin.services.NavigationManager
import com.github.damontecres.wholphin.services.TrailerService
import com.github.damontecres.wholphin.services.hilt.AuthOkHttpClient
import com.github.damontecres.wholphin.ui.launchDefault
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import okhttp3.OkHttpClient
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.userLibraryApi
import org.jellyfin.sdk.api.client.extensions.videosApi
import org.jellyfin.sdk.model.api.BaseItemKind
import timber.log.Timber
import java.util.UUID
import javax.inject.Inject

@HiltViewModel
class JellytipHomeViewModel
    @Inject
    constructor(
        private val api: ApiClient,
        private val jellytipApi: JellytipApi,
        private val trailerService: TrailerService,
        private val imageUrlService: ImageUrlService,
        preferences: DataStore<AppPreferences>,
        @param:AuthOkHttpClient val httpClient: OkHttpClient,
        /** Home "specials" (Trailer Break, Top 10, ...); a singleton so the day's answer survives leaving Home. */
        val specials: JellytipSpecialsService,
        /** Server-built rows (rows=1 manifest) and franchise pages. */
        val rows: com.github.damontecres.wholphin.jellytip.rows.JellytipRowsService,
        val navigationManager: NavigationManager,
        /** Built with Home so the inbox exists from the start (its look runs on Home; "Get it" records into it). */
        val inbox: com.github.damontecres.wholphin.jellytip.inbox.JellytipInboxService,
        /** Journeys v1: the active journey is one slide of the hero carousel. */
        val journeys: com.github.damontecres.wholphin.jellytip.journeys.JellytipJourneysV1Service,
        screensaverService: com.github.damontecres.wholphin.services.ScreensaverService,
        private val household: com.github.damontecres.wholphin.jellytip.household.JellytipHouseholdService,
        private val serverRepository: com.github.damontecres.wholphin.data.ServerRepository,
        private val setupNavigationManager: com.github.damontecres.wholphin.services.SetupNavigationManager,
        private val musicService: com.github.damontecres.wholphin.services.MusicService,
    ) : ViewModel() {
        /** The in-app screensaver (or its dim) is up: the hero trailer must not play behind it. */
        val screensaverUp: Flow<Boolean> = screensaverService.state.map { it.show || it.showDim }.distinctUntilChanged()

        val personId: String? get() = serverRepository.currentUser?.id?.toString()

        val personName: String? get() = serverRepository.currentUser?.name

        /** Who of this TV's profiles has seen what; null for anybody but an administrator and on a server without the route. */
        suspend fun seen() = household.seen()

        /** The app's own profile page (with its PIN), as the picture in the menu opens it. */
        fun switchProfile() {
            val server = serverRepository.currentServer ?: return
            com.github.damontecres.wholphin.jellytip.home.JellytipTrailerControl.stop()
            viewModelScope.launchDefault {
                musicService.stop()
                setupNavigationManager.navigateTo(com.github.damontecres.wholphin.services.SetupDestination.UserList(server))
            }
        }

        val settings: Flow<JellytipSettings> =
            preferences.data
                .map {
                    JellytipSettings(
                        trailerAutoplay = !it.jellytipDisableTrailerAutoplay,
                        trailerSound = it.jellytipTrailerSound,
                    )
                }.distinctUntilChanged()

        suspend fun getExtras(item: BaseItem): JellytipExtras? = jellytipApi.getExtras(item)

        /** Once home is up: schedule downloading the newest cold-start intro for tomorrow's launch on an app-lived scope. */
        fun scheduleRefreshIntro(
            dir: java.io.File,
            delayMs: Long = 15_000L,
        ) = jellytipApi.scheduleRefreshIntro(dir, delayMs)

        suspend fun refreshIntro(dir: java.io.File) = jellytipApi.refreshIntro(dir)

        /** Single Jellyfin backdrop capped at 1920 wide; episodes and seasons use their series' backdrop. */
        fun backdropUrl(
            item: BaseItem,
            heroIndex: Int? = null,
        ): String? = jellytipBackdropUrl(imageUrlService, item, heroIndex)

        /** Home hero image + focal point; [heroIndex] is the companion answer when known. */
        fun heroPick(
            item: BaseItem,
            heroIndex: Int?,
        ): ImagePick = JellytipImagePick.forHome(imageUrlService, item, heroIndex)

        /** Companion `heroIndex` for [item] (cached after the first answer); null while unknown or unreachable. */
        suspend fun heroIndex(item: BaseItem): Int? = jellytipApi.heroBackdropIndex(jellytipHeroItemId(item))

        private val trailerCache = java.util.concurrent.ConcurrentHashMap<UUID, List<Pair<String, UUID>>>() // empty list = checked, none

        /** Whose trailer plays for [item]: episodes and seasons (Continue Watching, Next Up, episode rows) play their series'. */
        private fun trailerTarget(item: BaseItem): UUID? =
            when (item.type) {
                BaseItemKind.MOVIE, BaseItemKind.SERIES -> item.id
                BaseItemKind.EPISODE, BaseItemKind.SEASON -> item.data.seriesId
                else -> null
            }

        /** Where that trailer starts and ends when it plays by itself (companion `trailerStartMs` / `trailerEndMs`); null = not known or too slow. */
        suspend fun trailerWindow(item: BaseItem): Pair<Long?, Long?>? =
            trailerTarget(item)?.let { id ->
                kotlinx.coroutines.withTimeoutOrNull(JellytipHeroRest.TRAILER_START_WAIT_MS) { jellytipApi.backdropInfo(id)?.let { it.trailerStartMs to it.trailerEndMs } }
            }

        /**
         * Stream URL + item id of the first local trailer, or null when there is none. Asks the server directly: list queries
         * never carry LocalTrailerCount, so gating on it (as before) meant the home hero never found a trailer.
         */
        suspend fun localTrailer(item: BaseItem): Pair<String, UUID>? {
            val target = trailerTarget(item) ?: return null
            trailerCache[target]?.let { return it.firstOrNull() }
            return try {
                val trailer =
                    api.userLibraryApi
                        .getLocalTrailers(target)
                        .content
                        .firstOrNull()
                val found = trailer?.let { api.videosApi.getVideoStreamUrl(itemId = it.id, static = true) to it.id }
                trailerCache[target] = listOfNotNull(found)
                found
            } catch (e: Exception) {
                Timber.w(e, "Home trailer lookup failed")
                null
            }
        }
    }
