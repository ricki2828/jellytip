package com.github.damontecres.wholphin.ui.detail.series

import android.content.Context
import android.widget.Toast
import androidx.compose.runtime.mutableIntStateOf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.github.damontecres.wholphin.data.ChosenStreams
import com.github.damontecres.wholphin.data.ExtrasItem
import com.github.damontecres.wholphin.data.ItemPlaybackRepository
import com.github.damontecres.wholphin.data.ServerRepository
import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.data.model.DiscoverItem
import com.github.damontecres.wholphin.data.model.ItemPlayback
import com.github.damontecres.wholphin.data.model.Person
import com.github.damontecres.wholphin.data.model.Trailer
import com.github.damontecres.wholphin.jellytip.details.PlayCandidate
import com.github.damontecres.wholphin.jellytip.details.resolveSeriesPlay
import com.github.damontecres.wholphin.preferences.AppPreferences
import com.github.damontecres.wholphin.services.BackdropService
import com.github.damontecres.wholphin.services.ExtrasService
import com.github.damontecres.wholphin.services.FavoriteWatchManager
import com.github.damontecres.wholphin.services.MediaManagementService
import com.github.damontecres.wholphin.services.NavigationManager
import com.github.damontecres.wholphin.services.PeopleFavorites
import com.github.damontecres.wholphin.services.SeerrService
import com.github.damontecres.wholphin.services.ServerReportService
import com.github.damontecres.wholphin.services.StreamChoiceService
import com.github.damontecres.wholphin.services.ThemeSongPlayer
import com.github.damontecres.wholphin.services.TrailerService
import com.github.damontecres.wholphin.services.UserPreferencesService
import com.github.damontecres.wholphin.services.deleteItem
import com.github.damontecres.wholphin.ui.ItemRowFields
import com.github.damontecres.wholphin.ui.equalsNotNull
import com.github.damontecres.wholphin.ui.gt
import com.github.damontecres.wholphin.ui.launchDefault
import com.github.damontecres.wholphin.ui.launchIO
import com.github.damontecres.wholphin.ui.letNotEmpty
import com.github.damontecres.wholphin.ui.lt
import com.github.damontecres.wholphin.ui.nav.Destination
import com.github.damontecres.wholphin.ui.showToast
import com.github.damontecres.wholphin.util.ApiRequestPager
import com.github.damontecres.wholphin.util.BlockingList
import com.github.damontecres.wholphin.util.DataLoadingState
import com.github.damontecres.wholphin.util.ExceptionHandler
import com.github.damontecres.wholphin.util.GetEpisodesRequestHandler
import com.github.damontecres.wholphin.util.GetItemsRequestHandler
import com.github.damontecres.wholphin.util.WholphinDispatchers
import com.github.damontecres.wholphin.util.successValue
import com.google.common.cache.CacheBuilder
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.itemsApi
import org.jellyfin.sdk.api.client.extensions.libraryApi
import org.jellyfin.sdk.api.client.extensions.tvShowsApi
import org.jellyfin.sdk.api.client.extensions.userLibraryApi
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.ItemFields
import org.jellyfin.sdk.model.api.ItemSortBy
import org.jellyfin.sdk.model.api.MediaStreamType
import org.jellyfin.sdk.model.api.SortOrder
import org.jellyfin.sdk.model.api.request.GetEpisodesRequest
import org.jellyfin.sdk.model.api.request.GetItemsRequest
import org.jellyfin.sdk.model.api.request.GetResumeItemsRequest
import org.jellyfin.sdk.model.api.request.GetSimilarItemsRequest
import timber.log.Timber
import java.util.UUID

@HiltViewModel(assistedFactory = SeriesViewModel.Factory::class)
class SeriesViewModel
    @AssistedInject
    constructor(
        private val api: ApiClient,
        @param:ApplicationContext val context: Context,
        val serverRepository: ServerRepository,
        private val navigationManager: NavigationManager,
        private val itemPlaybackRepository: ItemPlaybackRepository,
        private val themeSongPlayer: ThemeSongPlayer,
        private val favoriteWatchManager: FavoriteWatchManager,
        private val peopleFavorites: PeopleFavorites,
        private val trailerService: TrailerService,
        private val extrasService: ExtrasService,
        val streamChoiceService: StreamChoiceService,
        val serverReportService: ServerReportService,
        private val userPreferencesService: UserPreferencesService,
        private val backdropService: BackdropService,
        private val seerrService: SeerrService,
        private val mediaManagementService: MediaManagementService,
        @Assisted val seriesId: UUID,
        @Assisted val seasonEpisodeIds: SeasonEpisodeIds?,
        @Assisted val seriesPageType: SeriesPageType,
    ) : ViewModel() {
        @AssistedFactory
        interface Factory {
            fun create(
                seriesId: UUID,
                seasonEpisodeIds: SeasonEpisodeIds?,
                seriesPageType: SeriesPageType,
            ): SeriesViewModel
        }

        private val _state = MutableStateFlow(SeriesState())
        val state: StateFlow<SeriesState> = _state

        val position = MutableStateFlow(SeriesOverviewPosition(0, 0))

        private val _playTarget = MutableStateFlow<BaseItem?>(null)

        /**
         * The episode the series page's primary button plays (and names): the most recently played part-watched episode,
         * else Jellyfin's next up, else the first episode; null until known. See [refreshPlayTarget].
         */
        val playTarget: StateFlow<BaseItem?> = _playTarget

        /**
         * Every library episode of the series with its watched state (Jellytip split series: next up is worked out over the
         * library AND the IPTV episodes, see JellytipSplitNext); null until asked / when the ask failed.
         */
        private val _allEpisodes = MutableStateFlow<List<BaseItem>?>(null)
        val allEpisodes: StateFlow<List<BaseItem>?> = _allEpisodes
        private var allEpisodesJob: Job? = null

        /** Ask for [allEpisodes] (the page does, once it knows the series has an IPTV copy, and again after playback). */
        fun loadAllEpisodes() {
            allEpisodesJob?.cancel()
            allEpisodesJob =
                viewModelScope.launchIO {
                    try {
                        _allEpisodes.value =
                            api.tvShowsApi
                                .getEpisodes(seriesId, isMissing = false, enableUserData = true, limit = 2000)
                                .content.items
                                .map { BaseItem(it) }
                    } catch (ex: CancellationException) {
                        throw ex
                    } catch (ex: Exception) {
                        Timber.w(ex, "Could not fetch all episodes for %s", seriesId)
                    }
                }
        }

        @Volatile
        private var nextUp: BaseItemDto? = null

        /** Set when the series page opens an episode so Back lands on the episode row; also true when the page is opened at a season or episode (`Destination.MediaItem.openAt`). */
        @Volatile
        var returnToEpisodes = seasonEpisodeIds != null && seriesPageType == SeriesPageType.DETAILS

        /** The IPTV-only season picked and the IPTV episode last played on the page: Back from IPTV playback lands there. */
        @Volatile
        var iptvPosition = com.github.damontecres.wholphin.jellytip.details.IptvSeasonPosition()

        /** How often the page was shown. Kept here: the page itself is built again on Back from playback. */
        val shows = mutableIntStateOf(0)

        private val navPrefs by lazy { context.getSharedPreferences("jellytip_nav", Context.MODE_PRIVATE) }

        private fun rememberedSeason(): Int? = navPrefs.getInt("season_$seriesId", -1).takeIf { it >= 0 }


        private var loadJob: Job? = null

        init {
            addCloseable { themeSongPlayer.stop() }
            loadSeries()
        }

        /** The failed-load screen's Try again: back to Loading first (the screen leaves, its timer stops), then fetch. */
        fun retry() {
            if (_state.value.series !is DataLoadingState.Error) return
            _state.update { it.copy(series = DataLoadingState.Loading) }
            loadSeries()
        }

        /** Fetch the series once: never while a fetch runs or after it succeeded (its collectors live as long as the model). */
        fun loadSeries() {
            if (loadJob?.isActive == true || _state.value.series is DataLoadingState.Success) return
            loadJob = viewModelScope.launchIO {
                Timber.v("Start")
                val series =
                    try {
                        api.userLibraryApi
                            .getItem(seriesId)
                            .content
                            .let { BaseItem(it) }
                    } catch (ex: CancellationException) {
                        throw ex
                    } catch (ex: Exception) {
                        Timber.e(ex, "Error fetching series %s", seriesId)
                        _state.update { it.copy(series = DataLoadingState.Error(ex)) }
                        return@launchIO
                    }
                viewModelScope.launchDefault {
                    mediaManagementService.collectCanDelete(flowOf(series)) { canDelete ->
                        _state.update { it.copy(canDeleteSeries = canDelete) }
                    }
                }
                backdropService.submit(series)

                // What the primary button plays (part-watched, else next up, else first): the page also opens on its season and episode
                val nextUpDeferred = viewModelScope.async(WholphinDispatchers.IO) { resolvePlayDto() }
                val seasonsDeferred = getSeasons(series, seasonEpisodeIds?.seasonNumber)
                nextUp = nextUpDeferred.await()
                _playTarget.value = nextUp?.let { BaseItem(it) }

                // Opened without a season: last-viewed season for this series, else the one holding the next-up episode
                val resolvedIds =
                    if (seasonEpisodeIds == null) {
                        val all = seasonsDeferred.await().filterNotNull()
                        val remembered = rememberedSeason()
                        val target = remembered ?: nextUp?.parentIndexNumber
                        (all.firstOrNull { it.indexNumber == target } ?: all.firstOrNull())?.let {
                            SeasonEpisodeIds(it.id, it.indexNumber, null, null)
                        }
                    } else {
                        seasonEpisodeIds
                    }

                val episodeListDeferred =
                    run {
                        viewModelScope.async(WholphinDispatchers.IO) {
                            if (resolvedIds != null) {
                                loadEpisodesInternal(
                                    resolvedIds.seasonId,
                                    resolvedIds.seasonNumber,
                                    resolvedIds.episodeId,
                                    resolvedIds.episodeNumber,
                                )
                            } else {
                                EpisodeList.Error(message = "Could not determine season")
                            }
                        }
                    }
                val (seasons, episodes) =
                    try {
                        val seasons = seasonsDeferred.await()
                        val episodes = episodeListDeferred.await()
                        seasons to episodes
                    } catch (ex: CancellationException) {
                        throw ex
                    } catch (ex: Exception) {
                        Timber.e(ex, "Exception fetching seasons/episodes for series %s", seriesId)
                        _state.update { it.copy(series = DataLoadingState.Error(ex)) }
                        return@launchIO
                    }
                Timber.v("Done")

                if (resolvedIds != null) {
                    // Inline (not a second coroutine): a page opened at a season must have its season chip right when the first frame shows
                    val index =
                        try {
                            (seasons as? ApiRequestPager<*>)?.let {
                                findIndexByNumberOrIdFast(
                                    targetNum = resolvedIds.seasonNumber,
                                    targetId = resolvedIds.seasonId,
                                    list = it,
                                    parentId = null,
                                    parentIndex = null,
                                )
                            } ?: 0
                        } catch (ex: CancellationException) {
                            throw ex
                        } catch (ex: Exception) {
                            Timber.w(ex, "Could not find the initial season index for %s", seriesId)
                            0
                        }
                    Timber.v("Got initial season index: $index")
                    position.update {
                        it.copy(seasonTabIndex = index.coerceAtLeast(0))
                    }
                    if (seriesPageType == SeriesPageType.OVERVIEW) {
                        viewModelScope.launchIO {
                            val extras = extrasService.getExtras(resolvedIds.seasonId)
                            _state.update { it.copy(extras = extras) }
                        }
                    }
                }
                // Opened at one episode that is not in its season any more (deleted, never there): open the page normally, hero first
                val wantedEpisode = seasonEpisodeIds?.episodeId
                if (wantedEpisode != null && seriesPageType == SeriesPageType.DETAILS) {
                    val found =
                        try {
                            (episodes as? EpisodeList.Success)?.let { ok ->
                                ok.episodes.getBlocking(ok.initialEpisodeIndex)?.id == wantedEpisode
                            } ?: false
                        } catch (ex: CancellationException) {
                            throw ex
                        } catch (ex: Exception) {
                            false
                        }
                    if (!found) returnToEpisodes = false
                }
                val remoteTrailers = trailerService.getRemoteTrailers(series)
                this@SeriesViewModel.position.update {
                    it.copy(
                        episodeRowIndex =
                            (episodes as? EpisodeList.Success)?.initialEpisodeIndex ?: 0,
                    )
                }
                _state.update {
                    it.copy(
                        series = DataLoadingState.Success(series),
                        seasons = seasons,
                        episodes = episodes,
                        nextUpId = nextUp?.id,
                        trailers = remoteTrailers,
                    )
                }

                if (seriesPageType == SeriesPageType.DETAILS) {
                    viewModelScope.launchIO {
                        trailerService.getLocalTrailers(series).letNotEmpty { localTrailers ->
                            _state.update { it.copy(trailers = localTrailers + remoteTrailers) }
                        }
                    }
                    viewModelScope.launchIO {
                        val people = peopleFavorites.getPeopleFor(series)
                        _state.update { it.copy(people = people) }
                    }
                    viewModelScope.launchIO {
                        val extras = extrasService.getExtras(series.id)
                        _state.update { it.copy(extras = extras) }
                    }
                    if (state.value.similar.isEmpty()) {
                        viewModelScope.launchIO {
                            val similar =
                                api.libraryApi
                                    .getSimilarItems(
                                        GetSimilarItemsRequest(
                                            userId = serverRepository.currentUser?.id,
                                            itemId = seriesId,
                                            fields = ItemRowFields,
                                            limit = 25,
                                        ),
                                    ).content.items
                                    .map { BaseItem(it, true) }
                            _state.update { it.copy(similar = similar) }
                        }
                    }
                    viewModelScope.launchIO {
                        val results = seerrService.similar(series).orEmpty()
                        _state.update { it.copy(discovered = results) }
                    }
                    viewModelScope.launchIO {
                        seerrService.active.collectLatest { active ->
                            val tv =
                                if (active) {
                                    try {
                                        seerrService
                                            .getTvSeries(series)
                                            ?.let { seerrService.createDiscoverItem(it) }
                                    } catch (ex: Exception) {
                                        Timber.e(ex)
                                        null
                                    }
                                } else {
                                    null
                                }
                            _state.update { it.copy(discoverSeries = tv) }
                        }
                    }
                }
                mediaManagementService.deletedItemFlow
                    .onEach { deletedItem ->
                        if (deletedItem.item.data.seriesId == seriesId) {
                            Timber.d(
                                "Item %s deleted from series %s",
                                deletedItem.item.id,
                                seriesId,
                            )
                            val seasons = getSeasons(series, seasonEpisodeIds?.seasonNumber).await()
                            _state.update { it.copy(seasons = seasons) }
                        }
                    }.catch { ex ->
                        Timber.e(ex, "Error refreshing after deleted item")
                    }.launchIn(viewModelScope)
            }
        }

        fun onResumePage() {
            // Page resumed (first show, or back from playback): what the primary button plays may have moved
            if (seriesPageType == SeriesPageType.DETAILS) refreshPlayTarget()
            state.value.series.successValue?.let { item ->
                viewModelScope.launchDefault { backdropService.submit(item) }
                viewModelScope.launchDefault {
                    themeSongPlayer.playThemeFor(seriesId)
                }
            }
        }

        fun refresh() {
            state.value.series.successValue?.let { item ->
                viewModelScope.launchIO {
                    (state.value.seasons as? ApiRequestPager<*>)?.refresh()
                    // Progress and watched ticks on the episode tiles change while playing
                    ((state.value.episodes as? EpisodeList.Success)?.episodes)?.refresh()
                }
            }
        }

        fun release() {
            themeSongPlayer.stop()
        }

        /** Ask again which episode the primary button plays and publish it as [playTarget] (see [resolvePlayDto]). */
        fun refreshPlayTarget() {
            viewModelScope.launchIO {
                _playTarget.value = resolvePlayDto()?.let { BaseItem(it) }
            }
        }

        /**
         * Work out which episode the primary button plays. Three asks, all for this series only: Jellyfin resume items under
         * it (part-watched episodes), its next up, and its first episode. [resolveSeriesPlay] picks one; the label and the
         * action both come from that one item. It cannot know what was watched elsewhere until the server does, and a
         * failed ask counts as "none".
         */
        private suspend fun resolvePlayDto(): BaseItemDto? {
            val userId = serverRepository.currentUser?.id
            val resume =
                try {
                    api.itemsApi
                        .getResumeItems(
                            GetResumeItemsRequest(
                                userId = userId,
                                parentId = seriesId,
                                includeItemTypes = listOf(BaseItemKind.EPISODE),
                                enableUserData = true,
                                limit = 20,
                                enableTotalRecordCount = false,
                            ),
                        ).content.items
                        .filter { it.type == BaseItemKind.EPISODE && it.seriesId == seriesId }
                } catch (ex: CancellationException) {
                    throw ex
                } catch (ex: Exception) {
                    Timber.w(ex, "Could not fetch resume items for %s", seriesId)
                    emptyList()
                }
            val next =
                try {
                    api.tvShowsApi
                        .getNextUp(seriesId = seriesId)
                        .content.items
                        .firstOrNull()
                } catch (ex: CancellationException) {
                    throw ex
                } catch (ex: Exception) {
                    Timber.w(ex, "Could not fetch next up for %s", seriesId)
                    null
                }
            // The first episode is only needed when neither of the others answered
            val first =
                if (resume.any { (it.userData?.playbackPositionTicks ?: 0L) > 0L } || next != null) {
                    null
                } else {
                    try {
                        // (the first REAL episode: not a Specials entry, which sorts first as season 0)
                        api.tvShowsApi
                            .getEpisodes(seriesId, isMissing = false, limit = 10)
                            .content.items
                            .let { eps -> eps.firstOrNull { it.parentIndexNumber != 0 } ?: eps.firstOrNull() }
                    } catch (ex: CancellationException) {
                        throw ex
                    } catch (ex: Exception) {
                        Timber.w(ex, "Could not fetch first episode for %s", seriesId)
                        null
                    }
                }
            fun candidate(dto: BaseItemDto) =
                PlayCandidate(
                    id = dto.id,
                    season = dto.parentIndexNumber,
                    episode = dto.indexNumber,
                    positionTicks = dto.userData?.playbackPositionTicks ?: 0L,
                    lastPlayed = dto.userData?.lastPlayedDate,
                )
            val chosen =
                resolveSeriesPlay(
                    resume = resume.map(::candidate),
                    nextUp = next?.let(::candidate),
                    first = first?.let(::candidate),
                ) ?: return null
            return (resume + listOfNotNull(next, first)).firstOrNull { it.id == chosen.id }
        }

        private fun getSeasons(
            series: BaseItem,
            seasonNum: Int?,
        ): Deferred<List<BaseItem?>> =
            viewModelScope.async(WholphinDispatchers.IO) {
                Timber.v("getSeasons for %s", series.id)
                val request =
                    GetItemsRequest(
                        parentId = series.id,
                        recursive = false,
                        includeItemTypes = listOf(BaseItemKind.SEASON),
                        sortBy = listOf(ItemSortBy.INDEX_NUMBER),
                        sortOrder = listOf(SortOrder.ASCENDING),
                        enableUserData = seriesPageType == SeriesPageType.DETAILS,
                        fields =
                            if (seriesPageType == SeriesPageType.DETAILS) {
                                listOf(
                                    ItemFields.PRIMARY_IMAGE_ASPECT_RATIO,
                                    ItemFields.CAN_DELETE,
                                )
                            } else {
                                listOf(
                                    ItemFields.CAN_DELETE,
                                )
                            },
                    )
                val pager =
                    ApiRequestPager(
                        api,
                        request,
                        GetItemsRequestHandler,
                        viewModelScope,
                        pageSize = 20,
                    ).init(seasonNum ?: 0)
                pager
            }

        private suspend fun loadEpisodesInternal(
            seasonId: UUID,
            seasonNum: Int?,
            episodeId: UUID?,
            episodeNumber: Int?,
        ): EpisodeList {
            val request =
                GetEpisodesRequest(
                    seriesId = seriesId,
                    seasonId = seasonId,
                    sortBy = ItemSortBy.INDEX_NUMBER,
                    fields =
                        listOf(
                            ItemFields.MEDIA_SOURCES,
                            ItemFields.MEDIA_SOURCE_COUNT,
                            ItemFields.OVERVIEW,
                            ItemFields.CUSTOM_RATING,
                            ItemFields.PRIMARY_IMAGE_ASPECT_RATIO,
                            ItemFields.CAN_DELETE,
                            ItemFields.PARENT_ID,
                        ),
                )
            Timber.v(
                "loadEpisodesInternal: episodeId=%s, episodeNumber=%s",
                episodeId,
                episodeNumber,
            )
            if (seasonNum != null) {
                navPrefs.edit().putInt("season_$seriesId", seasonNum).apply()
            }
            // No explicit episode: land on the next-up one when it lives in this season
            val nextUpHere =
                nextUp?.takeIf { episodeId == null && episodeNumber == null && it.seasonId == seasonId }
            val pager = ApiRequestPager(api, request, GetEpisodesRequestHandler, viewModelScope)
            pager.init(episodeNumber ?: nextUpHere?.indexNumber ?: 0)
            val initialIndex =
                if (nextUpHere != null) {
                    findIndexByNumberOrIdFast(
                        targetNum = nextUpHere.indexNumber,
                        targetId = nextUpHere.id,
                        list = pager,
                        parentId = seasonId,
                        parentIndex = seasonNum,
                    ).coerceAtLeast(0)
                } else if (episodeId != null || episodeNumber != null) {
                    findIndexByNumberOrIdFast(
                        targetNum = episodeNumber,
                        targetId = episodeId,
                        list = pager,
                        parentId = seasonId,
                        parentIndex = seasonNum,
                    ).coerceAtLeast(0)
                } else {
                    // Force the first page to be fetched
                    if (pager.isNotEmpty()) {
                        pager.getBlocking(0)
                    }
                    0
                }
            Timber.v("Loaded ${pager.size} episodes for season $seasonId, initialIndex=$initialIndex")
            return EpisodeList.Success(seasonId, pager, initialIndex)
        }

        fun loadEpisodes(
            seasonId: UUID,
            seasonNum: Int?,
        ) {
            val currentEpisodes = (state.value.episodes as? EpisodeList.Success)
            val seasonChanged = currentEpisodes == null || currentEpisodes.seasonId != seasonId
            if (seasonChanged) {
                _state.update {
                    it.copy(
                        peopleInEpisode = PeopleInItem(),
                        episodes = EpisodeList.Loading,
                        extras = if (seriesPageType == SeriesPageType.OVERVIEW) emptyList() else it.extras,
                    )
                }
            }
            viewModelScope.launchIO(ExceptionHandler(true)) {
                val episodes =
                    try {
                        loadEpisodesInternal(seasonId, seasonNum, null, null)
                    } catch (e: Exception) {
                        Timber.e(e, "Error loading episodes for $seriesId for season $seasonId")
                        EpisodeList.Error(e)
                    }
                _state.update { it.copy(episodes = episodes) }
                (episodes as? EpisodeList.Success)?.takeIf { seasonChanged }?.let { ok ->
                    position.update { it.copy(episodeRowIndex = ok.initialEpisodeIndex) }
                }
            }
            if (seriesPageType == SeriesPageType.OVERVIEW) {
                viewModelScope.launchIO {
                    val extras = extrasService.getExtras(seasonId)
                    _state.update { it.copy(extras = extras) }
                }
            }
        }

        fun setWatched(
            itemId: UUID,
            played: Boolean,
            listIndex: Int?,
        ) = viewModelScope.launch(WholphinDispatchers.IO + ExceptionHandler()) {
            favoriteWatchManager.setWatched(itemId, played)
            listIndex?.let {
                refreshEpisode(itemId, listIndex)
            }
        }

        private fun updateSeries() {
            viewModelScope.launchIO {
                try {
                    val series =
                        api.userLibraryApi
                            .getItem(seriesId)
                            .content
                            .let(::BaseItem)
                    _state.update { it.copy(series = DataLoadingState.Success(series)) }
                    viewModelScope.launchIO {
                        val people = peopleFavorites.getPeopleFor(series)
                        _state.update { it.copy(people = people) }
                    }
                    viewModelScope.launchIO {
                        val seasons = getSeasons(series, null).await()
                        _state.update { it.copy(seasons = seasons) }
                    }
                } catch (ex: Exception) {
                    Timber.e(ex, "Error updating series")
                    showToast(context, "Error updating series")
                }
            }
        }

        fun setFavorite(
            itemId: UUID,
            favorite: Boolean,
            listIndex: Int?,
        ) = viewModelScope.launch(ExceptionHandler() + WholphinDispatchers.IO) {
            favoriteWatchManager.setFavorite(itemId, favorite)
            if (listIndex != null) {
                refreshEpisode(itemId, listIndex)
            } else {
                updateSeries()
            }
        }

        fun setSeasonWatched(
            seasonId: UUID,
            played: Boolean,
        ) = viewModelScope.launch(WholphinDispatchers.IO + ExceptionHandler()) {
            setWatched(seasonId, played, null)
            updateSeries()
        }

        fun setWatchedSeries(played: Boolean) =
            viewModelScope.launch(ExceptionHandler() + WholphinDispatchers.IO) {
                favoriteWatchManager.setWatched(seriesId, played)
                updateSeries()
            }

        fun refreshEpisode(
            itemId: UUID,
            listIndex: Int,
        ) = viewModelScope.launch(ExceptionHandler() + WholphinDispatchers.IO) {
            val eps = state.value.episodes
            if (eps is EpisodeList.Success) {
                eps.episodes.refreshItem(listIndex, itemId)
                _state.update { it.copy(episodes = eps) }
            }
            // Kind of hack to ensure the backdrop is reloaded if needed
            state.value.series.successValue
                ?.let { backdropService.submit(it) }
        }

        /**
         * Play whichever episode is next up for series or else the first episode
         */
        fun playNextUp() {
            viewModelScope.launch(ExceptionHandler() + WholphinDispatchers.IO) {
                val result by api.tvShowsApi.getNextUp(seriesId = seriesId)
                val nextUp =
                    result.items.firstOrNull() ?: api.tvShowsApi
                        .getEpisodes(
                            seriesId,
                            limit = 1,
                        ).content.items
                        .firstOrNull()
                if (nextUp != null) {
                    withContext(WholphinDispatchers.Main) {
                        navigateTo(Destination.Playback(BaseItem(nextUp)))
                    }
                } else {
                    showToast(
                        context,
                        "Could not find an episode to play",
                        Toast.LENGTH_SHORT,
                    )
                }
            }
        }

        fun navigateTo(destination: Destination) {
            release()
            navigationManager.navigateTo(destination)
        }

        private var chosenStreamsJob: Job? = null

        fun lookUpChosenTracks(
            itemId: UUID,
            item: BaseItem,
        ) {
            chosenStreamsJob?.cancel()
            chosenStreamsJob =
                viewModelScope.launchIO {
                    val result =
                        itemPlaybackRepository.getSelectedTracks(
                            itemId,
                            item,
                            userPreferencesService.getCurrent(),
                        )
                    _state.update { it.copy(chosenStreams = result) }
                }
        }

        fun savePlayVersion(
            item: BaseItem,
            sourceId: UUID,
        ) {
            viewModelScope.launchIO {
                val prefs = userPreferencesService.getCurrent()
                val result = itemPlaybackRepository.savePlayVersion(item.id, sourceId)
                val chosen =
                    result?.let {
                        itemPlaybackRepository.getChosenItemFromPlayback(item, result, prefs)
                    }
                _state.update { it.copy(chosenStreams = chosen) }
            }
        }

        fun saveTrackSelection(
            item: BaseItem,
            itemPlayback: ItemPlayback?,
            trackIndex: Int,
            type: MediaStreamType,
        ) {
            viewModelScope.launchIO {
                val prefs = userPreferencesService.getCurrent()
                val result =
                    itemPlaybackRepository.saveTrackSelection(
                        item = item,
                        itemPlayback = itemPlayback,
                        trackIndex = trackIndex,
                        type = type,
                    )
                val chosen = itemPlaybackRepository.getChosenItemFromPlayback(item, result, prefs)
                _state.update { it.copy(chosenStreams = chosen) }
            }
        }

        private var peopleInEpisodeJob: Job? = null
        private val peopleInEpisodeCache =
            CacheBuilder
                .newBuilder()
                .maximumSize(25)
                .build<UUID, Deferred<PeopleInItem>>()

        suspend fun lookupPeopleInEpisode(item: BaseItem) {
            peopleInEpisodeJob?.cancel()
            if (state.value.peopleInEpisode.itemId != item.id) {
                _state.update { it.copy(peopleInEpisode = PeopleInItem()) }
                val result =
                    peopleInEpisodeCache
                        .get(item.id) {
                            viewModelScope.async(WholphinDispatchers.IO) {
                                val list =
                                    api.userLibraryApi
                                        .getItem(item.id)
                                        .content.people
                                        ?.map { Person.fromDto(context, it, api) }
                                        .orEmpty()

                                PeopleInItem(item.id, list)
                            }
                        }
                peopleInEpisodeJob =
                    viewModelScope.launch(ExceptionHandler()) {
                        delay(250)
                        val peopleInEpisode = result.await()
                        _state.update { it.copy(peopleInEpisode = peopleInEpisode) }
                    }
            }
        }

        fun clearChosenStreams(
            item: BaseItem,
            chosenStreams: ChosenStreams?,
        ) {
            viewModelScope.launchIO {
                itemPlaybackRepository.deleteChosenStreams(chosenStreams)
                lookUpChosenTracks(item.id, item)
            }
        }

        fun deleteItem(item: BaseItem) {
            deleteItem(context, mediaManagementService, item) {
                viewModelScope.launchDefault {
                    if (item.type == BaseItemKind.SERIES) {
                        navigationManager.goBack()
                    } else if (seriesPageType == SeriesPageType.DETAILS) {
                        state.value.series.successValue?.let { series ->
                            val seasons = getSeasons(series, null).await()
                            if (seasons.isEmpty()) {
                                navigationManager.goBack()
                            } else {
                                _state.update { it.copy(seasons = seasons) }
                            }
                        }
                    } else {
                        position.value.let { (_, episodeIndex) ->
                            val eps = state.value.episodes as? EpisodeList.Success
                            if (eps != null) {
                                val pager = eps.episodes
                                val lastIndex = pager.lastIndex
                                pager.refreshPagesAfter(episodeIndex)
                                if (pager.isEmpty()) {
                                    navigationManager.goBack()
                                } else {
                                    if (episodeIndex == lastIndex) {
                                        // Deleted last episode, so need to move left
                                        _state.update {
                                            it.copy(
                                                episodes =
                                                    EpisodeList.Success(
                                                        eps.seasonId,
                                                        pager,
                                                        episodeIndex - 1,
                                                    ),
                                            )
                                        }
                                        position.update { it.copy(episodeRowIndex = episodeIndex - 1) }
                                    } else {
                                        _state.update {
                                            it.copy(
                                                episodes =
                                                    EpisodeList.Success(
                                                        eps.seasonId,
                                                        pager,
                                                        episodeIndex,
                                                    ),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        suspend fun canDelete(item: BaseItem): Boolean = mediaManagementService.canDelete(item)

        fun canDelete(
            item: BaseItem,
            appPreferences: AppPreferences,
        ): Boolean = mediaManagementService.canDelete(item, appPreferences)
    }

sealed interface EpisodeList {
    data object Loading : EpisodeList

    data class Error(
        val message: String? = null,
        val exception: Throwable? = null,
    ) : EpisodeList {
        constructor(exception: Throwable) : this(null, exception)
    }

    data class Success(
        val seasonId: UUID,
        val episodes: ApiRequestPager<GetEpisodesRequest>,
        val initialEpisodeIndex: Int,
    ) : EpisodeList
}

data class PeopleInItem(
    val itemId: UUID? = null,
    val people: List<Person> = listOf(),
)

enum class SeriesPageType {
    DETAILS,
    OVERVIEW,
}

private fun checkNumberOrId(
    targetNum: Int?,
    targetId: UUID?,
    indexNumber: Int?,
    id: UUID?,
): Boolean = equalsNotNull(targetId, id) || equalsNotNull(indexNumber, targetNum)

private fun checkParent(
    parentId: UUID?,
    parentIndex: Int?,
    item: BaseItem?,
) = if (parentId != null || parentIndex != null) {
    equalsNotNull(parentId, item?.data?.parentId) ||
        equalsNotNull(parentIndex, item?.data?.parentIndexNumber)
} else {
    true
}

/**
 * Find the index in the [list] where the item's `indexNumber`==[targetNum] or `id`==[targetId]
 *
 * If the list is smaller than its page size, then the entire dataset is cached and
 * [BlockingList.indexOfBlocking] is used, otherwise this function calls [findIndexByNumberOrId]
 */
suspend fun findIndexByNumberOrIdFast(
    targetNum: Int?,
    targetId: UUID?,
    list: ApiRequestPager<*>,
    parentId: UUID?,
    parentIndex: Int?,
): Int =
    if (list.size <= list.pageSize) {
        Timber.v("Using findIndexByNumberOrIdFast indexOfBlocking method")
        list.indexOfBlocking {
            checkNumberOrId(targetNum, targetId, it?.indexNumber, it?.id) &&
                checkParent(parentId, parentIndex, it)
        }
    } else {
        findIndexByNumberOrId(
            targetNum,
            targetId,
            list as BlockingList<BaseItem?>,
            parentId,
            parentIndex,
        )
    }

/**
 * Find the index in the [list] where the item's `indexNumber`==[targetNum] or `id`==[targetId]
 *
 * This is necessary in cases where items are missing. E.g. if looking for episode 4 but
 * episodes 2 & 3 is missing, then the index in the list for episode 4 will be `1`.
 *
 * @param targetNum the 1-index season or episode number
 * @param targetId the season or episode ID
 *
 * @return the index within [list] that matches, or zero if no match is found
 */
suspend fun findIndexByNumberOrId(
    targetNum: Int?,
    targetId: UUID?,
    list: BlockingList<BaseItem?>,
    parentId: UUID? = null,
    parentIndex: Int? = null,
): Int {
    Timber.v("Using findIndexByNumberOrId")
    // Adjust for 1-based numbers
    val listIndex = targetNum?.minus(1)?.coerceAtLeast(0)
    val index =
        if (targetId != null && (targetNum == null || listIndex !in list.indices)) {
            // No hint info, so have to check everything
            list
                .indexOfBlocking {
                    checkNumberOrId(targetNum, targetId, it?.indexNumber, it?.id)
                }.coerceAtLeast(0)
        } else if (listIndex != null && listIndex in list.indices) {
            searchList(listIndex, targetNum, targetId, list, parentId, parentIndex)
        } else {
            0
        }
    return index
}

private suspend fun searchList(
    listIndex: Int,
    targetNum: Int,
    targetId: UUID?,
    list: BlockingList<BaseItem?>,
    parentId: UUID?,
    parentIndex: Int?,
): Int {
    var index = listIndex
    var item = list.getBlocking(index)
    if ((parentId != null || parentIndex != null) && !checkParent(parentId, parentIndex, item)) {
        var leftIndex = listIndex - 1
        var rightIndex = listIndex + 1
        // Search before & after to find an episode with the right parent
        while (leftIndex in list.indices || rightIndex in list.indices) {
            if (leftIndex in list.indices) {
                val left = list.getBlocking(leftIndex)
                if (checkParent(parentId, parentIndex, left)) {
                    index = leftIndex
                    break
                }
            }
            if (rightIndex in list.indices) {
                val right = list.getBlocking(rightIndex)
                if (checkParent(parentId, parentIndex, right)) {
                    index = rightIndex
                    break
                }
            }
            leftIndex--
            rightIndex++
        }
        // Search for the right episode starting from this new one
        item = list.getBlocking(index)
    }
    val num = item?.indexNumber
    if (num.lt(targetNum)) {
        for (i in listIndex + 1 until list.size) {
            val item = list.getBlocking(i)
            if (checkNumberOrId(targetNum, targetId, item?.indexNumber, item?.id) &&
                checkParent(parentId, parentIndex, item)
            ) {
                return i
            }
        }
        return 0
    } else if (num.gt(targetNum)) {
        for (i in listIndex - 1 downTo 0) {
            val item = list.getBlocking(i)
            if (checkNumberOrId(targetNum, targetId, item?.indexNumber, item?.id) &&
                checkParent(parentId, parentIndex, item)
            ) {
                return i
            }
        }
        return 0
    } else if (checkNumberOrId(targetNum, targetId, item?.indexNumber, item?.id) &&
        checkParent(parentId, parentIndex, item)
    ) {
        return index
    } else {
        return list
            .indexOfBlocking {
                checkNumberOrId(targetNum, targetId, it?.indexNumber, it?.id) &&
                    checkParent(parentId, parentIndex, item)
            }.coerceAtLeast(0)
    }
}

data class SeriesState(
    val series: DataLoadingState<BaseItem> = DataLoadingState.Pending,
    val seasons: List<BaseItem?> = emptyList(),
    val episodes: EpisodeList = EpisodeList.Loading,
    val trailers: List<Trailer> = emptyList(),
    val extras: List<ExtrasItem> = emptyList(),
    val people: List<Person> = emptyList(),
    val similar: List<BaseItem> = emptyList(),
    val canDeleteSeries: Boolean = false,
    val peopleInEpisode: PeopleInItem = PeopleInItem(),
    val discovered: List<DiscoverItem> = emptyList(),
    val discoverSeries: DiscoverItem? = null,
    val chosenStreams: ChosenStreams? = null,
    val nextUpId: UUID? = null,
)
