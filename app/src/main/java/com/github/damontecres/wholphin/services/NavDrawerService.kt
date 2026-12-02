package com.github.damontecres.wholphin.services

import android.content.Context
import com.github.damontecres.wholphin.data.ServerPreferencesDao
import com.github.damontecres.wholphin.data.ServerRepository
import com.github.damontecres.wholphin.data.model.JellyfinUser
import com.github.damontecres.wholphin.data.model.NavPinType
import com.github.damontecres.wholphin.data.model.ServerUserConfig
import com.github.damontecres.wholphin.services.hilt.DefaultCoroutineScope
import com.github.damontecres.wholphin.ui.collectLatestIn
import com.github.damontecres.wholphin.ui.launchDefault
import com.github.damontecres.wholphin.ui.main.settings.Library
import com.github.damontecres.wholphin.ui.nav.Destination
import com.github.damontecres.wholphin.ui.nav.NavDrawerItem
import com.github.damontecres.wholphin.ui.nav.ServerNavDrawerItem
import com.github.damontecres.wholphin.ui.showToast
import com.github.damontecres.wholphin.util.WholphinDispatchers
import com.github.damontecres.wholphin.util.supportedCollectionTypes
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.exception.InvalidStatusException
import org.jellyfin.sdk.api.client.extensions.liveTvApi
import org.jellyfin.sdk.api.client.extensions.userViewsApi
import org.jellyfin.sdk.model.api.CollectionType
import org.jellyfin.sdk.model.api.UserDto
import timber.log.Timber
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration.Companion.hours

/**
 * Gets the items to show in the nav drawer
 */
@Singleton
class NavDrawerService
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
        @param:DefaultCoroutineScope private val coroutineScope: CoroutineScope,
        private val api: ApiClient,
        private val serverRepository: ServerRepository,
        private val serverPreferencesDao: ServerPreferencesDao,
        private val seerrServerRepository: SeerrServerRepository,
        private val musicService: MusicService,
        private val jellytipIptv: com.github.damontecres.wholphin.jellytip.iptv.JellytipIptvService,
    ) {
        private val _state = MutableStateFlow(NavDrawerItemState())
        val state: StateFlow<NavDrawerItemState> = _state

        init {
            // Handle updating the nav drawer when the user changes
            combine(
                serverRepository.currentUserFlow,
                serverRepository.currentUserDtoFlow,
                seerrServerRepository.active,
            ) { user, userDto, discoverActive ->
                Triple(user, userDto, discoverActive)
            }.collectLatestIn(coroutineScope) { (user, userDto, discoverActive) ->
                Timber.d(
                    "User updated: user=%s, userDto=%s, discoverActive=%s",
                    user?.id,
                    userDto?.id,
                    discoverActive,
                )
                try {
                    if (user != null && userDto != null && user.id == userDto.id) {
                        updateNavDrawer(user, userDto, discoverActive)
                    } else {
                        jellytipIptv.switchUser(null)
                        _state.update { NavDrawerItemState() }
                    }
                } catch (ex: CancellationException) {
                    throw ex
                } catch (ex: Exception) {
                    Timber.e(ex, "Error updating nav drawer")
                    showToast(context, "Error fetching user's views")
                }
            }

            // Jellytip: "Recordings" under Live TV once the person has any (the flag follows every recordings answer)
            coroutineScope.launchDefault {
                jellytipIptv.hasRecordings.collectLatest { applyRecordings(it) }
            }

            // Handle when music is actively playing or not
            coroutineScope.launchDefault {
                musicService.state.collectLatest { music ->
                    Timber.v("MusicService updated")
                    when (music.status) {
                        NowPlayingStatus.PLAYING -> {
                            _state.update {
                                it.copy(
                                    nowPlayingEnabled = true,
                                    nowPlayingTitle = music.currentItemTitle,
                                )
                            }
                        }

                        NowPlayingStatus.IDLE -> {
                            _state.update {
                                it.copy(
                                    nowPlayingEnabled = false,
                                    nowPlayingTitle = null,
                                )
                            }
                        }

                        NowPlayingStatus.PAUSED -> {
                            delay(2.hours)
                            _state.update {
                                it.copy(
                                    nowPlayingEnabled = false,
                                    nowPlayingTitle = null,
                                )
                            }
                        }
                    }
                }
            }
        }

        /**
         * Get all the libraries the user has access to
         */
        suspend fun getAllUserLibraries(
            userId: UUID,
            tvAccess: Boolean,
        ): List<Library> {
            val userViews =
                api.userViewsApi
                    .getUserViews(userId = userId)
                    .content.items
            val recordingFolders =
                if (tvAccess) {
                    try {
                        api.liveTvApi
                            .getRecordingFolders(userId = userId)
                            .content.items
                            .map { it.id }
                            .toSet()
                    } catch (ex: InvalidStatusException) {
                        if (ex.status == 401 || ex.status == 403) {
                            Timber.w("Got HTTP %s querying for recording folders", ex.status)
                            emptySet()
                        } else {
                            throw ex
                        }
                    }
                } else {
                    emptySet()
                }
            val libraries =
                userViews
                    .filter { it.collectionType in supportedCollectionTypes || it.id in recordingFolders }
                    .map {
                        Library(
                            itemId = it.id,
                            name = it.name ?: "",
                            type = it.type,
                            collectionType = it.collectionType ?: CollectionType.UNKNOWN,
                            isRecordingFolder = it.id in recordingFolders,
                        )
                    }
            return libraries
        }

        /**
         * Get the libraries that the user has not "pinned". These will show in the More section.
         */
        suspend fun getFilteredUserLibraries(
            user: JellyfinUser,
            tvAccess: Boolean,
        ): List<Library> {
            val pins =
                serverPreferencesDao
                    .getNavDrawerPinnedItems(user)
                    .associateBy { it.itemId }
            val libraries =
                getAllUserLibraries(user.id, tvAccess)
                    .filterNot { pins[ServerNavDrawerItem.getId(it.itemId)]?.type == NavPinType.UNPINNED }
            return libraries
        }

        /**
         * Update the current state of the nav drawer items
         */
        suspend fun updateNavDrawer(
            user: JellyfinUser,
            userDto: ServerUserConfig,
            discoverActive: Boolean,
            knownLiveTv: Boolean? = null,
        ) {
            val builtins =
                buildList {
                    add(NavDrawerItem.Favorites)
                    add(NavDrawerItem.Collections)
                    add(NavDrawerItem.Journeys) // Journeys v1: every profile (kids see only what their policy allows)
                    add(NavDrawerItem.MyChannels) // t5n wow extras
                    add(NavDrawerItem.MovieNight) // t5n wow extras
                    add(NavDrawerItem.Trailers) // trailer reel (adults only: the page itself refuses any other rule)
                    // Jellytip: Discover is the companion's TMDB browse + Get it, admin only (never shown to anyone else)
                    if (userDto.policy?.isAdministrator == true) add(NavDrawerItem.Discover)
                }
            // Jellytip: "Live TV" right after Movies/Shows, only when the person has opted-in IPTV channels
            // Unknown (check slower than LIVE_TV_CHECK_MS) = the last answer saved for this person, else hidden; the
            // check then finishes below and rebuilds the drawer once if it differs
            jellytipIptv.switchUser(user.id.toString())
            val checked = knownLiveTv ?: kotlinx.coroutines.withTimeoutOrNull(LIVE_TV_CHECK_MS) { jellytipIptv.hasLiveTv() }
            val liveTv = checked ?: (com.github.damontecres.wholphin.jellytip.iptv.JellytipIptvState.hasIptv.value == true)
            val allLibraries = getAllUserLibraries(user.id, userDto.tvAccess)
            // Jellytip Home Movies (29-Nov): the one home-videos library reads "Home Movies" (picked by type, never by id or name)
            val homeVideoLibraries = allLibraries.count { com.github.damontecres.wholphin.jellytip.nav.JellytipHomeMovies.isHomeVideos(it.collectionType) }
            val homeMoviesLabel = context.getString(com.github.damontecres.wholphin.R.string.jellytip_home_movies)
            val libraries =
                allLibraries
                    // Jellyfin's own box-sets view is the old "Collections"; the Jellytip hub replaces it in the drawer
                    .filter { it.collectionType != CollectionType.BOXSETS }
                    .map {
                        val destination =
                            if (it.isRecordingFolder) {
                                Destination.Recordings(it.itemId)
                            } else {
                                Destination.MediaItem(
                                    it.itemId,
                                    it.type,
                                    it.collectionType,
                                )
                            }
                        ServerNavDrawerItem(
                            itemId = it.itemId,
                            name = com.github.damontecres.wholphin.jellytip.nav.JellytipHomeMovies.drawerLabel(it.collectionType, it.name, homeVideoLibraries, homeMoviesLabel),
                            destination = destination,
                            type = it.collectionType,
                        )
                    }
            // Default order: Movies/Shows directly under Home, then Favorites etc., then other libraries.
            // (User-customised orders are stored per item and still win in the sort below.)
            // Jellytip Home Movies: right after Live TV (its Recordings / Game Centre go in after Live TV), before the built-in pages
            val groups = com.github.damontecres.wholphin.jellytip.nav.JellytipHomeMovies.groupLibraries(libraries) { it.type }
            val allItems =
                groups.main +
                    (if (liveTv) listOf(NavDrawerItem.LiveTv) else emptyList()) + groups.homeVideos + builtins + groups.others

            val navDrawerPins =
                withContext(WholphinDispatchers.IO) {
                    serverPreferencesDao.getNavDrawerPinnedItems(user).associateBy { it.itemId }
                }

            val items = mutableListOf<NavDrawerItem>()
            val moreItems = mutableListOf<NavDrawerItem>()
            allItems
                // Sort by order if non-default, existing items before customize will have -1 value
                // New items from the server will get Int.MAX_VALUE
                // Items the user doesn't have access to anymore will be skipped
                .sortedBy { navDrawerPins[it.id]?.order?.takeIf { it >= 0 } ?: Int.MAX_VALUE }
                .forEach {
                    // Assume pinned if unknown
                    val pinned = navDrawerPins[it.id]?.type ?: NavPinType.PINNED
                    if (pinned == NavPinType.PINNED) {
                        items.add(it)
                    } else {
                        moreItems.add(it)
                    }
                }

            // Never leave the drawer without items (e.g. every entry unpinned)
            if (items.isEmpty() && moreItems.isNotEmpty()) {
                items.addAll(moreItems)
                moreItems.clear()
            }

            _state.update {
                it.copy(
                    items = items,
                    moreItems = moreItems,
                    allLibraries = allLibraries,
                )
            }
            applyRecordings(jellytipIptv.hasRecordings.value)
            // Ask once so the entry appears without visiting Live TV or Home first
            if (liveTv) coroutineScope.launchDefault { runCatching { jellytipIptv.recordings() } }
            // Slow check: finish it here (in the per-user collection, so a user switch cancels it), rebuild if it changed
            if (checked == null) {
                val fresh = runCatching { jellytipIptv.hasLiveTv(force = true) }.getOrNull()
                if (fresh != null && fresh != liveTv) updateNavDrawer(user, userDto, discoverActive, knownLiveTv = fresh)
            }
        }

        /** Put "Recordings" right after "Live TV" (in whichever list Live TV is), or take it out. */
        private fun applyRecordings(has: Boolean) {
            _state.update { st ->
                fun place(list: List<NavDrawerItem>): List<NavDrawerItem> {
                    val without = list.filter { it !is NavDrawerItem.Recordings && it !is NavDrawerItem.UpcomingSport }
                    val at = without.indexOfFirst { it is NavDrawerItem.LiveTv }
                    if (at < 0) return without
                    // Live TV, then Recordings (once any exist), then Upcoming sport (everyone with Live TV)
                    val extra = listOfNotNull(NavDrawerItem.Recordings.takeIf { has }, NavDrawerItem.UpcomingSport)
                    return without.subList(0, at + 1) + extra + without.subList(at + 1, without.size)
                }
                val items = place(st.items)
                val more = place(st.moreItems)
                if (items == st.items && more == st.moreItems) st else st.copy(items = items, moreItems = more)
            }
        }
    }

data class NavDrawerItemState(
    val items: List<NavDrawerItem> = emptyList(),
    val moreItems: List<NavDrawerItem> = emptyList(),
    val nowPlayingEnabled: Boolean = false,
    val nowPlayingTitle: String? = null,
    val allLibraries: List<Library> = emptyList(),
)

val UserDto.tvAccess: Boolean get() = policy?.enableLiveTvAccess == true

private const val LIVE_TV_CHECK_MS = 4_000L
