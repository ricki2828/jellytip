package com.github.damontecres.wholphin.ui.components

import android.content.Context
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.github.damontecres.wholphin.R
import com.github.damontecres.wholphin.data.ServerRepository
import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.data.model.HomeRowViewOptions
import com.github.damontecres.wholphin.jellytip.discover.jellytipDiscoverRows
import com.github.damontecres.wholphin.jellytip.discover.rememberJellytipDiscover
import com.github.damontecres.wholphin.jellytip.home.JellytipCarouselService
import com.github.damontecres.wholphin.jellytip.home.JellytipHomeHeader
import com.github.damontecres.wholphin.jellytip.JellytipInputGuard
import com.github.damontecres.wholphin.jellytip.home.JellytipHomeHero
import com.github.damontecres.wholphin.jellytip.home.JellytipTrailerControl
import com.github.damontecres.wholphin.jellytip.home.JellytipHomeTheme
import com.github.damontecres.wholphin.preferences.AppPreferences
import com.github.damontecres.wholphin.preferences.UserPreferences
import com.github.damontecres.wholphin.services.BackdropService
import com.github.damontecres.wholphin.services.FavoriteWatchManager
import com.github.damontecres.wholphin.services.MediaManagementService
import com.github.damontecres.wholphin.services.MusicService
import com.github.damontecres.wholphin.services.NavigationManager
import com.github.damontecres.wholphin.services.ServerReportService
import com.github.damontecres.wholphin.services.SuggestionService
import com.github.damontecres.wholphin.services.SuggestionsResource
import com.github.damontecres.wholphin.services.UserPreferencesService
import com.github.damontecres.wholphin.services.deleteItem
import com.github.damontecres.wholphin.ui.OneTimeLaunchedEffect
import com.github.damontecres.wholphin.ui.data.AddPlaylistViewModel
import com.github.damontecres.wholphin.ui.data.ItemDetailsDialog
import com.github.damontecres.wholphin.ui.data.ItemDetailsDialogInfo
import com.github.damontecres.wholphin.ui.data.RowColumn
import com.github.damontecres.wholphin.ui.detail.PlaylistDialog
import com.github.damontecres.wholphin.ui.detail.music.addToQueue
import com.github.damontecres.wholphin.ui.launchDefault
import com.github.damontecres.wholphin.ui.launchIO
import com.github.damontecres.wholphin.ui.main.HomePageContent
import com.github.damontecres.wholphin.ui.main.HomeTileAction
import com.github.damontecres.wholphin.ui.main.homeTileAction
import com.github.damontecres.wholphin.ui.main.homeTileHasDetailsItem
import com.github.damontecres.wholphin.ui.nav.Destination
import com.github.damontecres.wholphin.ui.rememberPosition
import com.github.damontecres.wholphin.ui.toBaseItems
import com.github.damontecres.wholphin.ui.util.ResStringProvider
import com.github.damontecres.wholphin.ui.util.StringStringProvider
import com.github.damontecres.wholphin.util.ApiRequestPager
import com.github.damontecres.wholphin.util.GetItemsRequestHandler
import com.github.damontecres.wholphin.util.HomeRowLoadingState
import com.github.damontecres.wholphin.util.LoadingState
import com.github.damontecres.wholphin.util.RequestHandler
import com.github.damontecres.wholphin.util.WholphinDispatchers
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.request.GetItemsRequest
import timber.log.Timber
import java.util.UUID

@HiltViewModel(assistedFactory = RecommendedViewModel.Factory::class)
class RecommendedViewModel
    @AssistedInject
    constructor(
        @param:ApplicationContext private val context: Context,
        private val api: ApiClient,
        val serverRepository: ServerRepository,
        val navigationManager: NavigationManager,
        private val userPreferencesService: UserPreferencesService,
        private val favoriteWatchManager: FavoriteWatchManager,
        private val musicService: MusicService,
        private val backdropService: BackdropService,
        private val mediaManagementService: MediaManagementService,
        private val suggestionService: SuggestionService,
        val serverReportService: ServerReportService,
        private val jellytipCarousels: JellytipCarouselService,
        private val jellytipRows: com.github.damontecres.wholphin.jellytip.rows.JellytipRowsService,
        @Assisted private val parentId: UUID,
        @Assisted private val suggestionsType: BaseItemKind,
        @Assisted private val recommendedRows: List<RecommendedRow<*>>,
        @Assisted private val viewOptions: HomeRowViewOptions,
    ) : ViewModel() {
        @AssistedFactory
        interface Factory {
            fun create(
                parentId: UUID,
                suggestionsType: BaseItemKind,
                recommendedRows: List<RecommendedRow<*>>,
                viewOptions: HomeRowViewOptions,
            ): RecommendedViewModel
        }

        private val _state = MutableStateFlow(RecommendedState())
        val state: StateFlow<RecommendedState> = _state

        /** Jellytip: which companion specials this library page shows (`movies` / `shows`), or null for none. */
        val jellytipSpecialsPage: String?
            get() =
                when (suggestionsType) {
                    BaseItemKind.MOVIE -> "movies"
                    BaseItemKind.SERIES -> "shows"
                    else -> null
                }

        /** Continue Watching / Next Up rows at the top; specials count their position from the row after them. */
        val jellytipLeadingRows: Int
            get() = recommendedRows.takeWhile { it.title == R.string.continue_watching || it.title == R.string.next_up }.size

        fun init() {
            viewModelScope.launchDefault {
                val limit =
                    userPreferencesService.flow
                        .first()
                        .appPreferences.homePagePreferences.maxItemsPerRow
                _state.update {
                    it.copy(
                        loading = LoadingState.Loading,
                        rows =
                            recommendedRows.map { HomeRowLoadingState.Loading(ResStringProvider(it.title)) } +
                                listOf(HomeRowLoadingState.Loading(ResStringProvider(R.string.suggestions))),
                    )
                }
                val jobs =
                    recommendedRows.mapIndexed { index, row ->
                        val title = ResStringProvider(row.title)
                        viewModelScope.launchIO {
                            val result =
                                try {
                                    val items = execute(row, limit)
                                    HomeRowLoadingState.Success(
                                        title,
                                        items,
                                        viewOptions,
                                        showViewMore = items.size >= limit,
                                    )
                                } catch (ex: Exception) {
                                    Timber.e(ex, "Exception fetching %s", title)
                                    HomeRowLoadingState.Error(title, null, ex)
                                }
                            _state.update {
                                it.copy(
                                    rows =
                                        it.rows.toMutableList().apply {
                                            set(index, result)
                                        },
                                )
                            }
                        }
                    }
                fetchSuggestions()
                fetchCarousels(limit)
                jobs.forEachIndexed { index, job ->
                    job.join()
                    val row = state.value.rows[index]
                    if (row is HomeRowLoadingState.Success && row.items.isNotEmpty()) {
                        // Report loading success once the first non-empty row is ready
                        _state.update { it.copy(loading = LoadingState.Success) }
                    }
                }
            }
        }

        private suspend fun <T> execute(
            row: RecommendedRow<T>,
            limit: Int?,
        ): List<BaseItem?> =
            if (limit != null) {
                val request = row.handler.prepare(row.request, 0, limit, false)
                row.handler
                    .execute(api, request)
                    .toBaseItems(api, true)
            } else {
                ApiRequestPager(
                    api,
                    row.request,
                    row.handler,
                    viewModelScope,
                    useSeriesForPrimary = true,
                ).init()
            }

        /**
         * Jellytip: the companion's carousels for this library (Movies or Shows) as extra rows between the built-in
         * rows and Suggestions. Empty rows are left out; any failure just leaves the page as it was.
         */
        private fun fetchCarousels(limit: Int) {
            val mediaType =
                when (suggestionsType) {
                    BaseItemKind.MOVIE -> "movie"
                    BaseItemKind.SERIES -> "tv"
                    else -> return
                }
            viewModelScope.launchIO {
                try {
                    val userId = serverRepository.currentUser?.id ?: return@launchIO
                    // The companion's server rows (rows=1) replace these carousels on the page when it has them
                    jellytipSpecialsPage?.let { page -> if (jellytipRows.load(page) != null) return@launchIO }
                    val loaded =
                        jellytipCarousels.libraryRows(userId, mediaType).mapNotNull { carousel ->
                            try {
                                val request = GetItemsRequestHandler.prepare(carousel.request, 0, limit, false)
                                val items = GetItemsRequestHandler.execute(api, request).toBaseItems(api, true)
                                if (items.isEmpty()) {
                                    null
                                } else {
                                    HomeRowLoadingState.Success(
                                        StringStringProvider(carousel.title),
                                        items,
                                        viewOptions,
                                        showViewMore = false,
                                    )
                                }
                            } catch (ex: CancellationException) {
                                throw ex
                            } catch (ex: Exception) {
                                Timber.w(ex, "Carousel %s failed", carousel.title)
                                null
                            }
                        }
                    if (loaded.isEmpty()) return@launchIO
                    _state.update {
                        it.copy(
                            rows =
                                it.rows.toMutableList().apply {
                                    addAll((size - 1).coerceAtLeast(recommendedRows.size), loaded)
                                },
                        )
                    }
                } catch (ex: CancellationException) {
                    throw ex
                } catch (ex: Exception) {
                    Timber.w(ex, "Library carousels failed")
                }
            }
        }

        private fun fetchSuggestions() {
            viewModelScope.launch(WholphinDispatchers.IO) {
                val limit =
                    userPreferencesService
                        .getCurrent()
                        .appPreferences.homePagePreferences.maxItemsPerRow
                val title = ResStringProvider(R.string.suggestions)
                try {
                    suggestionService
                        .getSuggestionsFlow(parentId, suggestionsType)
                        .collect { resource ->
                            val result =
                                when (resource) {
                                    is SuggestionsResource.Loading -> {
                                        HomeRowLoadingState.Loading(title)
                                    }

                                    is SuggestionsResource.Success -> {
                                        HomeRowLoadingState.Success(
                                            title,
                                            resource.items,
                                            viewOptions,
                                            showViewMore = resource.items.size >= limit,
                                        )
                                    }

                                    is SuggestionsResource.Empty -> {
                                        HomeRowLoadingState.Success(
                                            title,
                                            emptyList(),
                                            viewOptions,
                                            showViewMore = false,
                                        )
                                    }
                                }
                            _state.update {
                                it.copy(
                                    rows =
                                        it.rows.toMutableList().apply {
                                            set(lastIndex, result)
                                        },
                                )
                            }
                        }
                } catch (_: CancellationException) {
                    // no-op
                } catch (ex: Exception) {
                    Timber.e(ex, "Failed to fetch suggestions")
                    _state.update {
                        it.copy(
                            rows =
                                it.rows.toMutableList().apply {
                                    set(lastIndex, HomeRowLoadingState.Error(title, null, ex))
                                },
                        )
                    }
                }
            }
        }

        fun refreshItem(
            position: RowColumn,
            itemId: UUID,
        ) {
            viewModelScope.launchIO {
                val row = state.value.rows.getOrNull(position.row)
                if (row is HomeRowLoadingState.Success) {
                    (row.items as? ApiRequestPager<*>)?.refreshItem(position.column, itemId)
                }
            }
        }

        fun setWatched(
            position: RowColumn,
            itemId: UUID,
            watched: Boolean,
        ) {
            viewModelScope.launchIO {
                favoriteWatchManager.setWatched(itemId, watched)
                refreshItem(position, itemId)
            }
        }

        fun setFavorite(
            position: RowColumn,
            itemId: UUID,
            watched: Boolean,
        ) {
            viewModelScope.launchIO {
                favoriteWatchManager.setFavorite(itemId, watched)
                refreshItem(position, itemId)
            }
        }

        /**
         * Jellytip: the hero panel draws the focused item's art itself, so the app backdrop is cleared rather than set.
         * Setting it left an older image behind the tab bar and the side margins around the inset hero (30-Oct, Ricki:
         * "top banner is stuck on old background"); clearing on every focus also drops what Library/Genres or a
         * details page left there.
         */
        @Suppress("UNUSED_PARAMETER")
        fun updateBackdrop(item: BaseItem) {
            viewModelScope.launchIO {
                backdropService.clearBackdrop()
            }
        }

        fun deleteItem(
            position: RowColumn,
            item: BaseItem,
        ) {
            deleteItem(context, mediaManagementService, item) {
                viewModelScope.launchDefault {
                    val row = state.value.rows.getOrNull(position.row)
                    if (row is HomeRowLoadingState.Success) {
                        (row.items as? ApiRequestPager<*>)?.refreshPagesAfter(position.column)
                    }
                }
            }
        }

        fun canDelete(
            item: BaseItem,
            appPreferences: AppPreferences,
        ): Boolean = mediaManagementService.canDelete(item, appPreferences)

        fun addToQueue(
            item: BaseItem,
            index: Int,
        ) = addToQueue(api, musicService, item, index)

        fun onClickViewMore(
            position: RowColumn,
            row: HomeRowLoadingState.Success,
        ) {
            if (position.row in recommendedRows.indices) {
                val recommendedRow = recommendedRows[position.row] as RecommendedRow<Any>
                navigationManager.navigateTo(
                    Destination.ItemGrid(
                        title = row.title,
                        request = recommendedRow.request,
                        requestHandler = recommendedRow.handler,
                        initialPosition = row.items.size,
                        viewOptions =
                            ViewOptions(
                                aspectRatio = viewOptions.aspectRatio,
                            ),
                    ),
                )
            } else {
                // Suggestions
                navigationManager.navigateTo(
                    Destination.ItemGrid(
                        title = row.title,
                        request =
                            GetItemsRequest(
                                ids = row.items.mapNotNull { it?.id },
                            ),
                        requestHandler = GetItemsRequestHandler,
                        initialPosition = row.items.size,
                        viewOptions =
                            ViewOptions(
                                aspectRatio = viewOptions.aspectRatio,
                            ),
                    ),
                )
            }
        }
    }

data class RecommendedState(
    val loading: LoadingState = LoadingState.Pending,
    val rows: List<HomeRowLoadingState> = emptyList(),
)

data class RecommendedRow<T>(
    val title: Int,
    val handler: RequestHandler<T>,
    val request: T,
)

@Composable
fun RecommendedContent(
    preferences: UserPreferences,
    viewModel: RecommendedViewModel,
    modifier: Modifier = Modifier,
    playlistViewModel: AddPlaylistViewModel = hiltViewModel(),
    onFocusPosition: ((RowColumn) -> Unit)? = null,
    discoverLibrary: String? = null,
) {
    var showContextMenu by remember { mutableStateOf<ContextMenu?>(null) }
    var overviewDialog by remember { mutableStateOf<ItemDetailsDialogInfo?>(null) }
    var showPlaylistDialog by remember { mutableStateOf<Optional<UUID>>(Optional.absent()) }
    val playlistState by playlistViewModel.playlistState.collectAsState()

    OneTimeLaunchedEffect {
        viewModel.init()
    }
    val state by viewModel.state.collectAsState()

    when (val st = state.loading) {
        is LoadingState.Error -> {
            ErrorMessage(st, modifier, pageLevel = true)
        }

        LoadingState.Loading,
        LoadingState.Pending,
        -> {
            LoadingPage(modifier)
        }

        LoadingState.Success -> {
            var position by rememberPosition()
            val contextActions =
                remember {
                    ContextMenuActions(
                        navigateTo = viewModel.navigationManager::navigateTo,
                        onClickWatch = { itemId, watched ->
                            viewModel.setWatched(position, itemId, watched)
                        },
                        onClickFavorite = { itemId, favorite ->
                            viewModel.setFavorite(position, itemId, favorite)
                        },
                        onClickAddPlaylist = { itemId ->
                            playlistViewModel.loadPlaylists()
                            showPlaylistDialog.makePresent(itemId)
                        },
                        onSendMediaInfo = viewModel.serverReportService::sendMediaReportFor,
                        onDeleteItem = { viewModel.deleteItem(position, it) },
                        onShowOverview = { overviewDialog = ItemDetailsDialogInfo(it) },
                        onChooseVersion = { _, _ ->
                            // Not supported on this page
                        },
                        onChooseTracks = { result ->
                            // Not supported on this page
                        },
                        onClearChosenStreams = {
                            // Not supported on this page
                        },
                    )
                }

            val discover = discoverLibrary?.let { rememberJellytipDiscover(it) }
            val discoverRows: (LazyListScope.() -> Unit)? =
                if (discover == null || discover.first.isEmpty()) {
                    null
                } else {
                    {
                        jellytipDiscoverRows(discover.first, discover.second) {
                            viewModel.navigationManager.navigateTo(Destination.JellytipDiscover(it))
                        }
                    }
                }
            JellytipHomeTheme {
                HomePageContent(
                    extraRows = discoverRows,
                    homeRows = state.rows,
                    position = position,
                    onClickItem = { clicked, item ->
                        JellytipTrailerControl.stop()
                        // The leading Continue Watching / Next Up rows: an episode or film there plays (resume), like on Home
                        val inResumeRow = clicked.row in 0 until viewModel.jellytipLeadingRows
                        if (homeTileAction(inResumeRow, item.type, clickToPlay = false) == HomeTileAction.PLAY) {
                            viewModel.navigationManager.navigateTo(Destination.Playback(item), "recommended OK (continue / next up row)")
                        } else {
                            viewModel.navigationManager.navigateTo(item.destination())
                        }
                    },
                    onLongClickItem = longClick@{ position, item ->
                        // "Details" and the stock "Go To" open the same page: show only one
                        val hasDetails = homeTileHasDetailsItem(position.row in 0 until viewModel.jellytipLeadingRows, item.type)
                        val menu =
                            ContextMenu.ForBaseItem(
                                fromLongClick = true,
                                item = item,
                                chosenStreams = null,
                                showGoTo = !hasDetails,
                                showStreamChoices = false,
                                canDelete = viewModel.canDelete(item, preferences.appPreferences),
                                canRemoveContinueWatching = false,
                                canRemoveNextUp = false,
                                leadingItems =
                                    if (hasDetails) {
                                        listOf(
                                            DialogItem("Details", dismissOnClick = true) {
                                                viewModel.navigationManager.navigateTo(item.destination())
                                            },
                                        )
                                    } else {
                                        emptyList()
                                    },
                                actions = contextActions,
                            )
                        JellytipInputGuard.afterRelease { showContextMenu = menu }
                    },
                    onClickPlay = { _, item ->
                        viewModel.navigationManager.navigateTo(Destination.Playback(item))
                    },
                    onFocusPosition = {
                        position = it
                        val nonEmptyRowBefore =
                            state.rows
                                .subList(0, it.row)
                                .count {
                                    it is HomeRowLoadingState.Success && it.items.isEmpty()
                                }
                        onFocusPosition?.invoke(
                            RowColumn(
                                it.row - nonEmptyRowBefore,
                                it.column,
                            ),
                        )
                    },
                    showClock = preferences.appPreferences.interfacePreferences.showClock,
                    onUpdateBackdrop = viewModel::updateBackdrop,
                    showLogo = preferences.appPreferences.interfacePreferences.showLogos,
                    showViewMore = true,
                    onClickViewMore = viewModel::onClickViewMore,
                    modifier = modifier,
                    heroComposable = { focusedItem, hasFocus ->
                        JellytipHomeHero(item = focusedItem, hasFocus = hasFocus)
                    },
                    headerComposable = { focusedItem ->
                        JellytipHomeHeader(
                            item = focusedItem,
                            showLogo = preferences.appPreferences.interfacePreferences.showLogos,
                        )
                    },
                    specialsPage = viewModel.jellytipSpecialsPage,
                    specialsLeadingRows = viewModel.jellytipLeadingRows,
                )
            }
        }
    }
    overviewDialog?.let { info ->
        ItemDetailsDialog(
            info = info,
            showFilePath =
                viewModel.serverRepository.currentUserDto
                    ?.policy
                    ?.isAdministrator == true,
            onDismissRequest = { overviewDialog = null },
        )
    }
    showContextMenu?.let { contextMenu ->
        ContextMenuDialog(
            onDismissRequest = { showContextMenu = null },
            getMediaSource = null,
            contextMenu = contextMenu,
            preferredSubtitleLanguage = null,
        )
    }
    showPlaylistDialog.compose { itemId ->
        PlaylistDialog(
            title = stringResource(R.string.add_to_playlist),
            state = playlistState,
            onDismissRequest = { showPlaylistDialog.makeAbsent() },
            onClick = {
                playlistViewModel.addToPlaylist(it.id, itemId)
                showPlaylistDialog.makeAbsent()
            },
            createEnabled = true,
            onCreatePlaylist = {
                playlistViewModel.createPlaylistAndAddItem(it, itemId)
                showPlaylistDialog.makeAbsent()
            },
            onSearch = playlistViewModel::loadPlaylists,
            elevation = 3.dp,
        )
    }
}
