package com.github.damontecres.wholphin.ui.main

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.withFrameNanos
import com.github.damontecres.wholphin.jellytip.JellytipSession
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.github.damontecres.wholphin.R
import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.data.model.HomeRowConfig
import com.github.damontecres.wholphin.data.model.HomeRowViewOptions
import com.github.damontecres.wholphin.data.model.QuickDetailsData
import com.github.damontecres.wholphin.jellytip.home.JellytipHomeHeader
import com.github.damontecres.wholphin.jellytip.JellytipInputGuard
import com.github.damontecres.wholphin.jellytip.home.JellytipHomeHero
import com.github.damontecres.wholphin.jellytip.specials.JellytipHomeEntry
import com.github.damontecres.wholphin.jellytip.specials.JellytipSpecialFocus
import com.github.damontecres.wholphin.jellytip.specials.JellytipSpecialRow
import com.github.damontecres.wholphin.jellytip.specials.jellytipHomeEntries
import com.github.damontecres.wholphin.jellytip.specials.rememberJellytipSpecials
import com.github.damontecres.wholphin.jellytip.specials.rememberJellytipRows
import com.github.damontecres.wholphin.jellytip.rows.JellytipServerRowView
import com.github.damontecres.wholphin.jellytip.home.JellytipCarouselRows
import com.github.damontecres.wholphin.jellytip.debug.JellytipTrace
import com.github.damontecres.wholphin.ui.cards.ItemRowTitle
import com.github.damontecres.wholphin.jellytip.fillFullBleed
import com.github.damontecres.wholphin.jellytip.home.JellytipTrailerControl
import com.github.damontecres.wholphin.jellytip.home.JellytipHomeTheme
import com.github.damontecres.wholphin.jellytip.home.JellytipHomeTokens
import com.github.damontecres.wholphin.jellytip.home.LocalJellytipHome
import com.github.damontecres.wholphin.jellytip.home.jellytipRowOptions
import com.github.damontecres.wholphin.jellytip.rememberJellytipSizes
import com.github.damontecres.wholphin.preferences.UserPreferences
import com.github.damontecres.wholphin.ui.Cards
import com.github.damontecres.wholphin.ui.cards.BannerCard
import com.github.damontecres.wholphin.ui.cards.BannerCardWithTitle
import com.github.damontecres.wholphin.ui.cards.GenreCard
import com.github.damontecres.wholphin.ui.cards.ItemRow
import com.github.damontecres.wholphin.ui.cards.StudioCard
import com.github.damontecres.wholphin.ui.cards.ViewMoreCard
import com.github.damontecres.wholphin.ui.components.CircularProgress
import com.github.damontecres.wholphin.ui.components.ContextMenu
import com.github.damontecres.wholphin.ui.components.ContextMenuActions
import com.github.damontecres.wholphin.ui.components.ContextMenuDialog
import com.github.damontecres.wholphin.ui.components.EpisodeName
import com.github.damontecres.wholphin.ui.components.FocusableItemRow
import com.github.damontecres.wholphin.ui.components.HeaderUtils
import com.github.damontecres.wholphin.ui.components.LoadingPage
import com.github.damontecres.wholphin.ui.components.QuickDetails
import com.github.damontecres.wholphin.ui.components.TitleOrLogo
import com.github.damontecres.wholphin.ui.components.ViewOptionImageType
import com.github.damontecres.wholphin.ui.components.rememberLogoUrl
import com.github.damontecres.wholphin.ui.data.AddPlaylistViewModel
import com.github.damontecres.wholphin.ui.data.ItemDetailsDialog
import com.github.damontecres.wholphin.ui.data.ItemDetailsDialogInfo
import com.github.damontecres.wholphin.ui.data.RowColumn
import com.github.damontecres.wholphin.ui.detail.PlaylistDialog
import com.github.damontecres.wholphin.ui.indexOfFirstOrNull
import com.github.damontecres.wholphin.ui.isNotNullOrBlank
import com.github.damontecres.wholphin.ui.nav.Destination
import com.github.damontecres.wholphin.ui.playback.isPlayKeyUp
import com.github.damontecres.wholphin.ui.playback.playable
import com.github.damontecres.wholphin.ui.playback.scale
import com.github.damontecres.wholphin.ui.rememberPosition
import com.github.damontecres.wholphin.ui.tryRequestFocus
import com.github.damontecres.wholphin.ui.util.ScrollToTopBringIntoViewSpec
import com.github.damontecres.wholphin.util.HomeRowLoadingState
import com.github.damontecres.wholphin.util.LoadingState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import org.jellyfin.sdk.model.DateTime
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.ImageType
import timber.log.Timber
import java.util.UUID
import kotlin.time.Duration

@Composable
fun HomePage(
    preferences: UserPreferences,
    modifier: Modifier = Modifier,
    viewModel: HomeViewModel = hiltViewModel(),
    playlistViewModel: AddPlaylistViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    LifecycleStartEffect(Unit) {
        viewModel.init()
        // A return after a long time away is a new visit: the journeys offer another film
        com.github.damontecres.wholphin.jellytip.journeys.JellytipJourneysV1Service.shared?.picks?.homeShown()
        onStopOrDispose {
            viewModel.onHomeStopped()
            com.github.damontecres.wholphin.jellytip.journeys.JellytipJourneysV1Service.shared?.picks?.homeLeft()
        }
    }
    val state by viewModel.state.collectAsState()
    val loading = state.loadingState
    val refreshing = state.refreshState
    val homeRows = state.homeRows
    // The click lambdas below are remembered once: they must read the rows as they are NOW (rows load after the page first
    // composes; a stale list would class a Continue Watching tile as an ordinary one)
    val currentHomeRows by rememberUpdatedState(homeRows)
    val homeSettings = state.settings
    val rowConfigs = remember(homeSettings) { homeSettings.rows.map { it.config } }

    when (val state = loading) {
        is LoadingState.Error -> {
            com.github.damontecres.wholphin.jellytip.loadfail.JellytipLoadFailed(
                what = "Home",
                error = state.exception,
                retryKey = "home",
                onRetry = { viewModel.init(force = true) },
                modifier = modifier,
            )
        }

        LoadingState.Loading,
        LoadingState.Pending,
        -> {
            LoadingPage(modifier)
        }

        LoadingState.Success -> {
            androidx.compose.runtime.LaunchedEffect(Unit) { com.github.damontecres.wholphin.jellytip.loadfail.JellytipLoadFail.shared.reset("home") }
            var showContextMenu by remember { mutableStateOf<ContextMenu?>(null) }
            var showPlaylistDialog by remember { mutableStateOf<UUID?>(null) }
            var overviewDialog by remember { mutableStateOf<ItemDetailsDialogInfo?>(null) }

            val playlistState by playlistViewModel.playlistState.collectAsState()
            // The D-pad position is read inside HomePageContent (positionState), not here: a key press must not
            // recompose this whole function (27-Nov perf batch)
            val positionState = rememberPosition()
            var position by positionState
            val positionNow = remember(positionState) { { positionState.value } }
            // A held refresh that re-ordered the focused row: move the saved column with the item
            LaunchedEffect(viewModel) { viewModel.positionFixes.collect { positionState.value = it } }

            val onFocusPosition =
                remember {
                    { it: RowColumn ->
                        position = it
                        viewModel.onFocusPosition(it)
                    }
                }
            val currentHomePrefs by rememberUpdatedState(preferences.appPreferences.homePagePreferences)
            val onClickItem =
                remember {
                    { clickedPosition: RowColumn, item: BaseItem ->
                        // row -1 = hero buttons / a server-row tile: keep the remembered row position, so Back lands on the tile
                        if (clickedPosition.row >= 0) {
                            position = clickedPosition
                            viewModel.recordOpen(clickedPosition)
                        }
                        // OK always opens the item. Free the hero player/decoder before the main player or details page starts
                        JellytipTrailerControl.stop()
                        // Episodes and films in Continue Watching / Next Up play (resume); other tiles follow the click-to-play setting
                        if (homeTileAction(
                                inContinueOrNextUpRow = currentHomeRows.getOrNull(clickedPosition.row)?.isContinueWatchingNextUp == true,
                                type = item.type,
                                clickToPlay = currentHomePrefs.clickToPlay,
                            ) == HomeTileAction.PLAY
                        ) {
                            viewModel.navigationManager.navigateTo(Destination.Playback(item), "home OK (continue / next up row)")
                        } else {
                            viewModel.navigationManager.navigateTo(item.destination(), "home OK")
                        }
                    }
                }
            val onLongClickItem =
                remember {
                    longClick@{ clickedPosition: RowColumn, item: BaseItem ->
                        // row -1 = a server-row tile: keep the remembered row position as it is
                        if (clickedPosition.row >= 0) position = clickedPosition
                        val row =
                            (currentHomeRows.getOrNull(clickedPosition.row) as? HomeRowLoadingState.Success)
                        val canRemoveContinueWatching =
                            row?.rowType is HomeRowConfig.ContinueWatching || row?.rowType is HomeRowConfig.ContinueWatchingCombined
                        val canRemoveNextUp =
                            row?.rowType is HomeRowConfig.NextUp || row?.rowType is HomeRowConfig.ContinueWatchingCombined
                        // "Details" and the stock "Go To" open the same page: one "Details" line, drawn by the shared title menu
                        // (JellytipTitleMenu) in the same place as on an IPTV tile's menu
                        val menu =
                            ContextMenu.ForBaseItem(
                                fromLongClick = true,
                                item = item,
                                chosenStreams = null,
                                showGoTo = true,
                                showStreamChoices = false,
                                canDelete =
                                    viewModel.canDelete(
                                        item,
                                        preferences.appPreferences,
                                    ),
                                canRemoveContinueWatching = canRemoveContinueWatching,
                                canRemoveNextUp = canRemoveNextUp,
                                actions =
                                    ContextMenuActions(
                                        navigateTo = { destination ->
                                            JellytipTrailerControl.stop()
                                            viewModel.navigationManager.navigateTo(destination)
                                        },
                                        onClickWatch = viewModel::setWatched,
                                        onClickFavorite = viewModel::setFavorite,
                                        onClickAddPlaylist = { itemId ->
                                            playlistViewModel.loadPlaylists()
                                            showPlaylistDialog = itemId
                                        },
                                        onSendMediaInfo = viewModel.serverReportService::sendMediaReportFor,
                                        onDeleteItem = {
                                            viewModel.deleteItem(clickedPosition, it)
                                        },
                                        onChooseVersion = { _, _ ->
                                            // Not supported on this page
                                        },
                                        onChooseTracks = {
                                            // Not supported on this page
                                        },
                                        onShowOverview = {
                                            overviewDialog = ItemDetailsDialogInfo(it)
                                        },
                                        onClearChosenStreams = {},
                                        onClickRemoveFromNextUp = viewModel::removeFromNextUp,
                                    ),
                            )
                        // Open only after OK is released so the key-up cannot land on the menu's first entry
                        JellytipInputGuard.afterRelease { showContextMenu = menu }
                    }
                }
            val onClickPlay =
                remember {
                    { _: RowColumn, item: BaseItem ->
                        JellytipTrailerControl.stop()
                        viewModel.navigationManager.navigateTo(Destination.Playback(item), "home Play key")
                    }
                }
            val onClickViewMore =
                remember {
                    { _: RowColumn, row: HomeRowLoadingState.Success ->
                        JellytipTrailerControl.stop()
                        viewModel.navigationManager.navigateTo(
                            Destination.MoreHomeRow(row.title, row.rowType!!, row.items.size),
                        )
                    }
                }

            // Jellytip: the hero owns the art; keep the app backdrop clear (nothing stale behind the tab bar or margins)
            LaunchedEffect(Unit) { viewModel.clearBackdrop() }
            val noBackdropUpdate = remember(viewModel) { { _: BaseItem -> viewModel.clearBackdrop() } }
            val showLogos = preferences.appPreferences.interfacePreferences.showLogos
            JellytipHomeTheme {
                Box(Modifier.fillMaxSize()) {
                HomePageContent(
                    homeRows = homeRows,
                    position = RowColumn(-1, -1),
                    positionProvider = positionNow,
                    onFocusPosition = onFocusPosition,
                    onClickItem = onClickItem,
                    onLongClickItem = onLongClickItem,
                    onClickPlay = onClickPlay,
                    loadingState = refreshing,
                    showClock = preferences.appPreferences.interfacePreferences.showClock,
                    onUpdateBackdrop = noBackdropUpdate,
                    showLogo = showLogos,
                    showViewMore = true,
                    onClickViewMore = onClickViewMore,
                    modifier = modifier,
                    heroComposable = { focusedItem, hasFocus ->
                        JellytipHomeHero(item = focusedItem, hasFocus = hasFocus)
                    },
                    headerComposable = { focusedItem ->
                        JellytipHomeHeader(item = focusedItem, showLogo = showLogos)
                    },
                    specialsPage = "home",
                    rowConfigs = rowConfigs,
                    // My list = favourite, as the tile menu's "My list" line (onClickFavorite)
                    onToggleMyList = { item, on -> viewModel.setFavorite(item.id, on) },
                    onLongClickExtraItem = { item -> onLongClickItem(RowColumn(-1, -1), item) },
                )
                // IPTV login notice: a quiet, unfocusable line (once a day per state; known adults only), never over the hero
                com.github.damontecres.wholphin.jellytip.iptv.JellytipLoginNotice(Modifier.align(Alignment.BottomStart).padding(start = 96.dp, bottom = 12.dp))
                }
            }
            overviewDialog?.let { info ->
                ItemDetailsDialog(
                    info = info,
                    showFilePath = false,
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
            showPlaylistDialog?.let { itemId ->
                PlaylistDialog(
                    title = stringResource(R.string.add_to_playlist),
                    state = playlistState,
                    onDismissRequest = { showPlaylistDialog = null },
                    onClick = {
                        playlistViewModel.addToPlaylist(it.id, itemId)
                        showPlaylistDialog = null
                    },
                    createEnabled = true,
                    onCreatePlaylist = {
                        playlistViewModel.createPlaylistAndAddItem(it, itemId)
                        showPlaylistDialog = null
                    },
                    onSearch = playlistViewModel::loadPlaylists,
                    elevation = 3.dp,
                )
            }
        }
    }
}

/** Row tile identity for lazy keys (ItemRowKeys adds the duplicate suffix). */
private val baseItemTileKey: (BaseItem) -> String = { it.id.toString() }

/** Column reported for a focused IPTV tile in a library row: past any library item (no hero item, no prefetch). */
private const val IPTV_TILE_COLUMN = 100_000

val HomeRowLoadingState?.isContinueWatchingNextUp: Boolean
    get() =
        (this as? HomeRowLoadingState.Success).let { row ->
            row?.rowType is HomeRowConfig.ContinueWatching ||
                row?.rowType is HomeRowConfig.NextUp ||
                row?.rowType is HomeRowConfig.ContinueWatchingCombined
        }

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HomePageContent(
    homeRows: List<HomeRowLoadingState>,
    position: RowColumn,
    onFocusPosition: (RowColumn) -> Unit,
    onClickItem: (RowColumn, BaseItem) -> Unit,
    onLongClickItem: (RowColumn, BaseItem) -> Unit,
    onClickPlay: (RowColumn, BaseItem) -> Unit,
    showClock: Boolean,
    onUpdateBackdrop: (BaseItem) -> Unit,
    showLogo: Boolean,
    showViewMore: Boolean,
    /** Jellytip: when set, read the D-pad position here (inside this composable) so the caller does not recompose per key press; [position] is then ignored. */
    positionProvider: (() -> RowColumn)? = null,
    modifier: Modifier = Modifier,
    loadingState: LoadingState? = null,
    listState: LazyListState = rememberLazyListState(),
    takeFocus: Boolean = true,
    showEmptyRows: Boolean = false,
    headerComposable: @Composable (focusedItem: BaseItem?) -> Unit = { focusedItem ->
        HomePageHeader(
            item = focusedItem,
            showLogo = showLogo,
            modifier = HeaderUtils.modifier,
        )
    },
    onClickViewMore: (RowColumn, HomeRowLoadingState.Success) -> Unit = { _, _ -> },
    heroComposable: (@Composable (focusedItem: BaseItem?, hasFocus: Boolean) -> Unit)? = null,
    extraRows: (LazyListScope.() -> Unit)? = null,
    /** Jellytip: companion page (`home`, `movies`, `shows`) for server rows and specials; null = none. */
    specialsPage: String? = null,
    /** Rows before the first "normal" row (Continue Watching / Next Up); null = detect from the row types. */
    specialsLeadingRows: Int? = null,
    /** The configs behind [homeRows] (Home): rows the app added from the old manifest are hidden once server rows arrive. */
    rowConfigs: List<HomeRowConfig>? = null,
    /** Long press on a server-row tile (context menu); null = open details. */
    onLongClickExtraItem: ((BaseItem) -> Unit)? = null,
    /** Jellytip watchlist: row index -> IPTV-only titles drawn in that row after its library tiles (one tile per title). */
    iptvAppended: Map<Int, List<com.github.damontecres.wholphin.jellytip.iptv.IptvVodItem>> = emptyMap(),
    /** System 2030 stage: the + (My list) button on a library pick; null hides it. */
    onToggleMyList: ((BaseItem, Boolean) -> Unit)? = null,
) {
    val pos = positionProvider?.invoke() ?: position
    var hasFocus by remember { mutableStateOf(false) }
    val rowFocusedItem =
        remember(homeRows, pos) {
            (homeRows.getOrNull(pos.row) as? HomeRowLoadingState.Success)?.items?.getOrNull(
                pos.column,
            )
        }
    // Jellytip specials: rows of their own between the normal rows; a focused special tile drives the hero instead
    val liveSpecials = specialsPage?.let { rememberJellytipSpecials(it) }
    // Server rows (rows=1 manifest) replace the old carousel rows; old manifest / unavailable = today's rows
    val liveServerRows = specialsPage?.let { rememberJellytipRows(it) }
    // What is on screen. Starts with today's cached copies (disk), so specials/rows are in place on the first frame;
    // a late answer is taken only if it does not move the focused row, otherwise it waits for the next visit.
    var specials by remember { mutableStateOf(liveSpecials) }
    var serverRows by remember { mutableStateOf(liveServerRows) }
    // Cold-start marks (traced once per process): first Home frame, then the server rows on screen
    if (specialsPage == "home") {
        LaunchedEffect(Unit) {
            androidx.compose.runtime.withFrameNanos { }
            com.github.damontecres.wholphin.jellytip.debug.JellytipPerf.mark("home-first-frame")
        }
        LaunchedEffect(serverRows != null) {
            if (serverRows != null) com.github.damontecres.wholphin.jellytip.debug.JellytipPerf.mark("rows-shown")
        }
    }
    // Jellytip IPTV: "Live sport on now" on Home only (people with a provider and 2+ live sport channels)
    val liveSportNow = if (specialsPage == "home") com.github.damontecres.wholphin.jellytip.iptv.rememberLiveSportOnNow() else null
    var liveSport by remember { mutableStateOf(liveSportNow) }
    // Jellytip IPTV: "Recordings" right after Continue Watching whenever the person has any (Home only)
    val recordingsNow = if (specialsPage == "home") com.github.damontecres.wholphin.jellytip.iptv.rememberHomeRecordings() else null
    var recordings by remember { mutableStateOf(recordingsNow) }
    // Jellytip IPTV: "Coming up in sport" after live sport (Home only; nothing when the route is missing)
    val upcomingNow = if (specialsPage == "home") com.github.damontecres.wholphin.jellytip.iptv.rememberUpcomingSport() else null
    var upcoming by remember { mutableStateOf(upcomingNow) }
    // Jellytip IPTV: "Your reminders" first after Continue Watching (Home only; nothing on 404)
    val remindersNow = if (specialsPage == "home") com.github.damontecres.wholphin.jellytip.iptv.rememberReminders() else null
    var reminders by remember { mutableStateOf(remindersNow) }
    // Jellytip IPTV: the sport board. Null = today's three sport rows above; else one Sport row in their place (their reads stay:
    // the reminders one also runs the banner's check)
    val sportNow = if (specialsPage == "home") com.github.damontecres.wholphin.jellytip.iptv.rememberHomeSportBoard() else null
    var sport by remember { mutableStateOf(sportNow) }
    // Jellytip: "My Channels" directly under Continue Watching (Ricki 23-Nov; Home only, when at least one channel is viable)
    val myChannelsNow = specialsPage == "home" && com.github.damontecres.wholphin.jellytip.channels.rememberHomeMyChannels()
    var myChannels by remember { mutableStateOf(myChannelsNow) }
    // Jellytip: "Your <month> on Jellytip" card, first days of a month only (Home only; none for kids or on a 404). Same late-arrival rule as the rows.
    val recapNow = specialsPage == "home" && com.github.damontecres.wholphin.jellytip.recap.rememberHomeRecap()
    var recap by remember { mutableStateOf(recapNow) }
    // System 2030 Tonight's Stage (Home only): Tonight's pick is drawn as the stage (hero text + actions), not as a row, and the
    // Living Night Ribbon is the first entry under it. Ribbon: adults only, one request per visit; late arrival deferred like the rows.
    val stageHome = specialsPage == "home" && heroComposable != null && LocalJellytipHome.current
    // Jellytip: his live games (starred teams / followed leagues only) lead the hero carousel (Ricki 22-Nov: a slide, not a takeover row)
    val liveHeroNow = if (specialsPage == "home") com.github.damontecres.wholphin.jellytip.iptv.rememberHomeLiveHero() else null
    // Blank-text-after-wake hunt (22-Nov): Home leaves a text measurement in the trace on every resume
    if (specialsPage == "home") com.github.damontecres.wholphin.jellytip.debug.JellytipTextProbeOnResume("home")
    // Jellytip IPTV (8h Block 1): IPTV-only Continue Watching / Next Up rows when Jellyfin has none here (Home only),
    // decided once every row has loaded so the layout doesn't jump
    val iptvResumeCont by com.github.damontecres.wholphin.jellytip.iptv.JellytipIptvResumeStore.continueItems.collectAsState()
    val iptvResumeNext by com.github.damontecres.wholphin.jellytip.iptv.JellytipIptvResumeStore.nextItems.collectAsState()
    if (specialsPage == "home") LaunchedEffect(Unit) { com.github.damontecres.wholphin.jellytip.iptv.JellytipIptvResumeStore.refresh() }
    // Jellytip inbox: look again on Home (at most every 15 min; the first look only seeds)
    if (specialsPage == "home") LaunchedEffect(Unit) { com.github.damontecres.wholphin.jellytip.inbox.JellytipInboxService.shared?.refresh() }
    val rowsSettled = homeRows.none { it is HomeRowLoadingState.Loading || it is HomeRowLoadingState.Pending }
    val hasContinueRow = homeRows.any { (it as? HomeRowLoadingState.Success)?.rowType.let { t -> t is HomeRowConfig.ContinueWatching || t is HomeRowConfig.ContinueWatchingCombined } }
    val hasNextRow = homeRows.any { (it as? HomeRowLoadingState.Success)?.rowType.let { t -> t is HomeRowConfig.NextUp || t is HomeRowConfig.ContinueWatchingCombined } }
    val iptvOnlyContinue = specialsPage == "home" && rowsSettled && !hasContinueRow && iptvResumeCont.isNotEmpty()
    val iptvOnlyNext = specialsPage == "home" && rowsSettled && !hasNextRow && iptvResumeNext.isNotEmpty()
    val hiddenRows =
        remember(serverRows, rowConfigs) {
            val shown = serverRows
            if (shown == null || rowConfigs == null) {
                emptySet()
            } else {
                rowConfigs.indices.filter { JellytipCarouselRows.isAppRow(rowConfigs[it], shown.carouselIds) }.toSet()
            }
        }
    val leadingRows =
        specialsLeadingRows
            ?: rowConfigs?.let { c -> c.indexOfFirst { !JellytipCarouselRows.isLeadingRow(it) }.let { if (it < 0) c.size else it } }
    var specialFocus by remember { mutableStateOf<JellytipSpecialFocus?>(null) }
    var savedSpecialId by rememberSaveable { mutableStateOf<String?>(null) }
    val specialRequesters = remember { mutableMapOf<String, FocusRequester>() }
    // Specials whose requester is attached now (a saved special can be scrolled out of the lazy list)
    val composedSpecials = remember { HashMap<String, Int>() }
    // System 2030 stage: today's Tonight's pick (library item loaded, or IPTV-only); null = no stage, the pick stays a row
    // From the newest answer: a late pick must not wait behind the row deferral (it moves no row, it is the header)
    val stagePick = if (stageHome) remember(liveSpecials, specials) { com.github.damontecres.wholphin.jellytip.stage.jellytipStagePick(liveSpecials, specials) } else null
    val stagePickId = stagePick?.key
    // With a stage the hero carousel is off; what it showed as slides goes into the ribbon (owner 16-Dec): his live games
    // (LIVE NOW, OK = the slide's Watch) and the active journey ("CONTINUE · <journey>", only while a slot is free). The
    // featured mix is dropped. Without a stage the carousel shows them, so the ribbon does not.
    val homeVm = if (stageHome) androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel<com.github.damontecres.wholphin.jellytip.home.JellytipHomeViewModel>() else null
    val stageMatchActions = if (stagePick != null) com.github.damontecres.wholphin.jellytip.iptv.rememberHomeMatchActions() else null
    val stageJourneys = if (stagePick != null) homeVm?.journeys else null
    val stageJourney = stageJourneys?.let { com.github.damontecres.wholphin.jellytip.journeys.rememberJellytipJourneySlide(it) }
    val ribbonLive: List<com.github.damontecres.wholphin.jellytip.stage.JellytipStageRules.LiveGame> =
        remember(liveHeroNow, stagePick != null) {
            if (stagePick == null) {
                emptyList()
            } else if (liveHeroNow == null) {
                // Not known yet this visit: the last visit's answer (recent only), so a live game can be there at first composition
                com.github.damontecres.wholphin.jellytip.stage.NightRibbonLiveMemory.recall(com.github.damontecres.wholphin.jellytip.JellytipApi.shared?.currentUserKey().orEmpty(), System.currentTimeMillis())
            } else {
                liveHeroNow.map {
                    com.github.damontecres.wholphin.jellytip.stage.JellytipStageRules.LiveGame(it.fid, it.home, it.away, it.homeShort, it.awayShort, it.kickoff, it.league)
                }
            }
        }
    LaunchedEffect(ribbonLive, liveHeroNow != null) {
        if (liveHeroNow != null && stagePick != null) {
            val user = com.github.damontecres.wholphin.jellytip.JellytipApi.shared?.currentUserKey().orEmpty()
            com.github.damontecres.wholphin.jellytip.stage.NightRibbonLiveMemory.keep(user, ribbonLive, System.currentTimeMillis())
        }
    }
    val ribbonJourney =
        remember(stageJourney) {
            stageJourney?.let {
                com.github.damontecres.wholphin.jellytip.stage.JellytipStageRules.ActiveJourney(it.id, it.title, it.nowTitle.orEmpty(), it.done, it.total)
            }
        }
    val ribbonSlots: List<com.github.damontecres.wholphin.jellytip.stage.JellytipStageRules.Slot> = if (stageHome) com.github.damontecres.wholphin.jellytip.stage.rememberHomeNightRibbon(ribbonLive, ribbonJourney, withGames = sport == null) else emptyList()
    // No stage, no ribbon (the entries enforce it too); this keeps the ribbon's own visit / deferral state in step
    val ribbonNow = stagePick != null && ribbonSlots.isNotEmpty()
    // A pick that arrives after first focus (cold launch at the day's rollover) is the case that broke once on the TV
    LaunchedEffect(stagePickId) {
        JellytipTrace.layout(
            "home stage pick=" + (stagePickId ?: "none") + " live=" + (liveSpecials?.specials?.size ?: -1) + " shown=" + (specials?.specials?.size ?: -1) +
                " stageHome=" + stageHome,
        )
    }
    // Deterministic (lead 16-Dec): the ribbon is in this visit only if its data was there at Home's first composition; late
    // data waits for the next visit (no mid-visit insert, so no reveal / animate-in). Going away still takes it out.
    val ribbonWanted = com.github.damontecres.wholphin.jellytip.stage.rememberNightRibbonThisVisit(ribbonNow)
    var ribbon by remember { mutableStateOf(ribbonWanted) }
    LaunchedEffect(ribbonNow, ribbon) { JellytipTrace.layout("home ribbon now=$ribbonNow visit=$ribbonWanted shown=$ribbon slots=${ribbonSlots.size}") }
    val ribbonShownGames = remember { HashSet<String>() }
    val openRibbonMatch: (String) -> Unit = { fid ->
        val f = liveHeroNow?.firstOrNull { it.fid == fid }
        // The old slide's OK: its first button (Watch on the best channel; More = Game Centre when no channel)
        val act = if (f != null) stageMatchActions?.buttons(f, System.currentTimeMillis() / 1000)?.firstOrNull()?.second else null
        if (act != null) {
            JellytipTrace.focus("night ribbon match $fid")
            act()
        } else {
            homeVm?.navigationManager?.navigateTo(com.github.damontecres.wholphin.ui.nav.Destination.JellytipUpcomingSport, "night ribbon match (gone)")
        }
    }
    val entries =
        remember(homeRows, specials, leadingRows, serverRows, hiddenRows, liveSport, recordings, upcoming, reminders, iptvOnlyContinue, iptvOnlyNext, myChannels, recap, stagePickId, ribbon, sport) {
            jellytipHomeEntries(homeRows, specials?.specials.orEmpty(), leadingRows, serverRows?.rows.orEmpty(), hiddenRows, liveSport, recordings, upcoming, reminders, iptvOnlyContinue, iptvOnlyNext, myChannels, recap = recap, stagePickId = stagePickId, ribbon = ribbon, sport = sport)
        }
    val focusedEntry =
        remember(entries, specialFocus?.id, pos.row) {
            val sid = specialFocus?.id
            (if (sid != null) entries.indexOfFirst { it.key == sid } else -1).takeIf { it >= 0 }
                ?: entries.indexOfFirst { it is JellytipHomeEntry.Row && it.index == pos.row }
        }
    val focusedItem = if (specialFocus != null) specialFocus?.item else rowFocusedItem
    val headerItem = if (specialFocus?.showHeader == false) null else focusedItem

    val currentEntries by rememberUpdatedState(entries)
    LaunchedEffect(entries) { JellytipTrace.layout("home entries " + entries.joinToString(",") { it.key }) }
    val currentFocusedEntry by rememberUpdatedState(focusedEntry)
    // An empty ribbon left at entry 0 by a deferred removal is not a place to stand: the first row is the top then
    val topEntry = com.github.damontecres.wholphin.jellytip.specials.homeTopEntry(entries, ribbonSlots.isEmpty())
    val currentTopEntry by rememberUpdatedState(topEntry)
    val focusedKey = entries.getOrNull(focusedEntry)?.key
    val currentFocusedKey by rememberUpdatedState(focusedKey)
    val currentHasFocus by rememberUpdatedState(hasFocus)
    LaunchedEffect(liveSportNow) {
        if (liveSportNow == liveSport) return@LaunchedEffect
        // A late live-sport answer is taken only if it does not move the focused row (else next visit)
        val key = currentFocusedKey
        val candidate =
            jellytipHomeEntries(homeRows, specials?.specials.orEmpty(), leadingRows, serverRows?.rows.orEmpty(), hiddenRows, liveSportNow, recordings, upcoming, reminders, iptvOnlyContinue, iptvOnlyNext, myChannels, recap = recap, stagePickId = stagePickId, ribbon = ribbon, sport = sport)
        val moves = com.github.damontecres.wholphin.jellytip.home.HomeRefreshPolicy.focusWouldMove(currentHasFocus, key, entries.map { it.key }, candidate.map { it.key })
        if (moves) {
            JellytipTrace.layout("deferred live sport row: would move focused $key")
        } else {
            liveSport = liveSportNow
        }
    }
    LaunchedEffect(sportNow, focusedKey, hasFocus) {
        if (sportNow == sport) return@LaunchedEffect
        // Same rule, looked at again on every focus move (as the specials below): the old rows are swapped for the Sport row as
        // soon as that does not move or remove the focused row
        val key = currentFocusedKey
        val candidate =
            jellytipHomeEntries(homeRows, specials?.specials.orEmpty(), leadingRows, serverRows?.rows.orEmpty(), hiddenRows, liveSport, recordings, upcoming, reminders, iptvOnlyContinue, iptvOnlyNext, myChannels, recap = recap, stagePickId = stagePickId, ribbon = ribbon, sport = sportNow)
        val moves = com.github.damontecres.wholphin.jellytip.home.HomeRefreshPolicy.focusWouldMove(currentHasFocus, key, entries.map { it.key }, candidate.map { it.key })
        if (moves) {
            JellytipTrace.layout("deferred sport board row: would move focused $key")
        } else {
            sport = sportNow
        }
    }
    LaunchedEffect(myChannelsNow) {
        if (myChannelsNow == myChannels) return@LaunchedEffect
        // Same rule as the IPTV rows: a late answer that would move the focused row waits for the next visit
        val key = currentFocusedKey
        val candidate =
            jellytipHomeEntries(homeRows, specials?.specials.orEmpty(), leadingRows, serverRows?.rows.orEmpty(), hiddenRows, liveSport, recordings, upcoming, reminders, iptvOnlyContinue, iptvOnlyNext, myChannelsNow, recap = recap, stagePickId = stagePickId, ribbon = ribbon, sport = sport)
        val moves = com.github.damontecres.wholphin.jellytip.home.HomeRefreshPolicy.focusWouldMove(currentHasFocus, key, entries.map { it.key }, candidate.map { it.key })
        if (moves) {
            JellytipTrace.layout("deferred my channels row: would move focused $key")
        } else {
            myChannels = myChannelsNow
        }
    }
    LaunchedEffect(recapNow) {
        if (recapNow == recap) return@LaunchedEffect
        // A late recap card that would move the focused row waits for the next visit (it never takes focus itself)
        val key = currentFocusedKey
        val candidate =
            jellytipHomeEntries(homeRows, specials?.specials.orEmpty(), leadingRows, serverRows?.rows.orEmpty(), hiddenRows, liveSport, recordings, upcoming, reminders, iptvOnlyContinue, iptvOnlyNext, myChannels, recap = recapNow, stagePickId = stagePickId, ribbon = ribbon, sport = sport)
        val moves = com.github.damontecres.wholphin.jellytip.home.HomeRefreshPolicy.focusWouldMove(currentHasFocus, key, entries.map { it.key }, candidate.map { it.key })
        if (moves) {
            JellytipTrace.layout("deferred recap card: would move focused $key")
        } else {
            recap = recapNow
        }
    }
    LaunchedEffect(recordingsNow) {
        if (recordingsNow == recordings) return@LaunchedEffect
        // Same rule as live sport: a late answer that would move the focused row waits for the next visit
        val key = currentFocusedKey
        val candidate =
            jellytipHomeEntries(homeRows, specials?.specials.orEmpty(), leadingRows, serverRows?.rows.orEmpty(), hiddenRows, liveSport, recordingsNow, upcoming, reminders, iptvOnlyContinue, iptvOnlyNext, myChannels, recap = recap, stagePickId = stagePickId, ribbon = ribbon, sport = sport)
        val moves = com.github.damontecres.wholphin.jellytip.home.HomeRefreshPolicy.focusWouldMove(currentHasFocus, key, entries.map { it.key }, candidate.map { it.key })
        if (moves) {
            JellytipTrace.layout("deferred recordings row: would move focused $key")
        } else {
            recordings = recordingsNow
        }
    }
    LaunchedEffect(upcomingNow) {
        if (upcomingNow == upcoming) return@LaunchedEffect
        val key = currentFocusedKey
        val candidate =
            jellytipHomeEntries(homeRows, specials?.specials.orEmpty(), leadingRows, serverRows?.rows.orEmpty(), hiddenRows, liveSport, recordings, upcomingNow, reminders, iptvOnlyContinue, iptvOnlyNext, myChannels, recap = recap, stagePickId = stagePickId, ribbon = ribbon, sport = sport)
        val moves = com.github.damontecres.wholphin.jellytip.home.HomeRefreshPolicy.focusWouldMove(currentHasFocus, key, entries.map { it.key }, candidate.map { it.key })
        if (moves) {
            JellytipTrace.layout("deferred upcoming sport row: would move focused $key")
        } else {
            upcoming = upcomingNow
        }
    }
    LaunchedEffect(remindersNow) {
        if (remindersNow == reminders) return@LaunchedEffect
        val key = currentFocusedKey
        val candidate =
            jellytipHomeEntries(homeRows, specials?.specials.orEmpty(), leadingRows, serverRows?.rows.orEmpty(), hiddenRows, liveSport, recordings, upcoming, remindersNow, iptvOnlyContinue, iptvOnlyNext, myChannels, recap = recap, stagePickId = stagePickId, ribbon = ribbon, sport = sport)
        val moves = com.github.damontecres.wholphin.jellytip.home.HomeRefreshPolicy.focusWouldMove(currentHasFocus, key, entries.map { it.key }, candidate.map { it.key })
        if (moves) {
            JellytipTrace.layout("deferred reminders row: would move focused $key")
        } else {
            reminders = remindersNow
        }
    }
    // Re-checked on every focus move too: a fresh answer deferred because it would move the focused row is taken as soon
    // as focus is somewhere it doesn't move (before, it waited for the next fetch, so Home could keep a stale copy all day)
    LaunchedEffect(liveSpecials, liveServerRows, focusedKey) {
        if (liveSpecials === specials && liveServerRows === serverRows) return@LaunchedEffect
        val key = currentFocusedKey
        val candidate =
            jellytipHomeEntries(
                homeRows,
                liveSpecials?.specials.orEmpty(),
                leadingRows,
                liveServerRows?.rows.orEmpty(),
                if (liveServerRows == null || rowConfigs == null) {
                    emptySet()
                } else {
                    rowConfigs.indices.filter { JellytipCarouselRows.isAppRow(rowConfigs[it], liveServerRows.carouselIds) }.toSet()
                },
                liveSport,
                recordings,
                upcoming,
                reminders,
                iptvOnlyContinue,
                iptvOnlyNext,
                myChannels,
                recap = recap,
                stagePickId = if (stageHome) com.github.damontecres.wholphin.jellytip.stage.jellytipStagePick(liveSpecials)?.key else null,
                ribbon = ribbon,
                sport = sport,
            )
        val moves = com.github.damontecres.wholphin.jellytip.home.HomeRefreshPolicy.focusWouldMove(currentHasFocus, key, entries.map { it.key }, candidate.map { it.key })
        if (moves) {
            JellytipTrace.layout("deferred late specials/rows: would move focused $key (stage pick ${stagePickId ?: "none"} taken now)")
        } else {
            specials = liveSpecials
            serverRows = liveServerRows
        }
    }
    // Trace any list change that moves the focused entry (index and px), to find "jumping around" while browsing
    var lastFocusedIndex by remember { mutableStateOf<Pair<String, Int>?>(null) }
    LaunchedEffect(entries) {
        val key = currentFocusedKey ?: return@LaunchedEffect
        val index = entries.indexOfFirst { it.key == key }
        val before = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }?.offset
        val previous = lastFocusedIndex
        if (previous != null && previous.first == key && previous.second != index) {
            withFrameNanos { }
            val after = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }?.offset
            JellytipTrace.layout("focused $key moved ${previous.second}->$index px ${before ?: "?"}->${after ?: "?"} entries=${entries.size}")
        }
        lastFocusedIndex = key to index
    }
    // Jellytip: while the hero's own buttons have focus the hero holds still (no focus follow)
    var heroButtonsFocused by remember { mutableStateOf(false) }
    val stageModel = stagePick?.let { com.github.damontecres.wholphin.jellytip.stage.rememberJellytipStageModel(it) }
    // Focus was on the stage's actions when Home was left: Back lands there again (Ricki: Back returns to the same place)
    var stageFocusSaved by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(heroButtonsFocused, hasFocus, stagePick != null) {
        if (hasFocus && stagePick != null) stageFocusSaved = heroButtonsFocused
    }
    // The stage shows on the top entry (the ribbon / first row) and its own actions, and while Home waits to put focus back on it
    val stageActive = stagePick != null && (focusedEntry <= topEntry || heroButtonsFocused || (stageFocusSaved && !hasFocus))
    // Local My list state for the stage's + button (the pick's item comes from the day's specials answer, which is not refreshed)
    var stageMyList by remember(stagePick?.key) { mutableStateOf<Boolean?>(null) }
    // The stage button focus was on (Back from My list / trailer / ⋯ lands there again, not on Play)
    var stageButton by rememberSaveable(stagePick?.key) { mutableStateOf("play") }
    LaunchedEffect(ribbonWanted, heroButtonsFocused, focusedKey) {
        if (ribbonWanted == ribbon) return@LaunchedEffect
        // Only a removal gets here now (ribbonWanted never turns true mid-visit). Focus on the stage's actions: it goes
        if (heroButtonsFocused) {
            ribbon = ribbonWanted
            return@LaunchedEffect
        }
        // Otherwise a vanishing ribbon that would move the focused row waits until focus is somewhere it doesn't
        val key = currentFocusedKey
        val candidate =
            jellytipHomeEntries(homeRows, specials?.specials.orEmpty(), leadingRows, serverRows?.rows.orEmpty(), hiddenRows, liveSport, recordings, upcoming, reminders, iptvOnlyContinue, iptvOnlyNext, myChannels, recap = recap, stagePickId = stagePickId, ribbon = ribbonWanted, sport = sport)
        val moves = com.github.damontecres.wholphin.jellytip.home.HomeRefreshPolicy.focusWouldMove(currentHasFocus, key, entries.map { it.key }, candidate.map { it.key })
        if (moves) {
            JellytipTrace.layout("deferred night ribbon: would move focused $key")
        } else {
            ribbon = ribbonWanted
        }
    }
    // Jellytip hero carousel (Ricki 22-Nov): on the top row / the hero buttons the hero rotates through his live games and
    // a featured mix; Left on the first button / Right on the last steps. Lower rows: the hero follows the focused tile.
    // With a stage the carousel is off: its live games and journey are ribbon slots (see ribbonSlots), the mix is dropped
    val carouselOn = specialsPage == "home" && heroComposable != null && LocalJellytipHome.current && stagePick == null
    val heroMix = if (carouselOn) com.github.damontecres.wholphin.jellytip.home.rememberJellytipHeroMix(homeRows, specials, serverRows) else emptyList()
    // Journeys v1: the active journey is one slide (after the live game, before the mix)
    val journeysVm = if (carouselOn) androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel<com.github.damontecres.wholphin.jellytip.home.JellytipHomeViewModel>() else null
    val journeysService = journeysVm?.journeys
    var slideKey by rememberSaveable { mutableStateOf<String?>(null) }
    val heroJourney =
        journeysService?.let {
            com.github.damontecres.wholphin.jellytip.journeys.rememberJellytipJourneySlide(it, held = heroButtonsFocused && slideKey?.startsWith("j:") == true)
        }
    val heroSlides = remember(liveHeroNow, heroMix, heroJourney) { com.github.damontecres.wholphin.jellytip.home.JellytipHeroCarousel.slides(liveHeroNow.orEmpty(), heroMix, heroJourney) }
    var slideIndex by rememberSaveable { mutableStateOf(0) }
    // A rebuild (game starts / ends, rows refresh) keeps the slide on screen by key
    LaunchedEffect(heroSlides) {
        // Back on Home: the slides start empty and the games arrive later; don't lose a saved game slide meanwhile
        if (heroSlides.isEmpty()) return@LaunchedEffect
        if (liveHeroNow == null && slideKey?.startsWith("m:") == true && heroSlides.none { it.key == slideKey }) return@LaunchedEffect
        // Same for the journey slide: it loads after the mix on the way back to Home
        if (heroJourney == null && slideKey?.startsWith("j:") == true && heroSlides.none { it.key == slideKey }) return@LaunchedEffect
        slideIndex = com.github.damontecres.wholphin.jellytip.home.JellytipHeroCarousel.keep(heroSlides, slideKey, slideIndex)
        slideKey = heroSlides.getOrNull(slideIndex)?.key
    }
    val slide = heroSlides.getOrNull(slideIndex.coerceIn(0, (heroSlides.size - 1).coerceAtLeast(0)))
    val carouselActive = carouselOn && slide != null && (focusedEntry <= 0 || heroButtonsFocused)
    val goSlide: (Int, String) -> Unit = { i, why ->
        slideIndex = i
        slideKey = heroSlides.getOrNull(i)?.key
        JellytipTrace.focus("hero carousel " + why + " -> " + (i + 1) + "/" + heroSlides.size + " " + (slideKey ?: "-"))
    }
    var heroButtonsHeld by remember { mutableStateOf(false) }
    LaunchedEffect(heroButtonsFocused) {
        heroButtonsHeld = false
        if (heroButtonsFocused) {
            delay(com.github.damontecres.wholphin.jellytip.home.JellytipHeroCarousel.BUTTON_HOLD_MS)
            heroButtonsHeld = true
        }
    }
    var homeResumed by remember { mutableStateOf(true) }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        homeResumed = true
        onPauseOrDispose { homeResumed = false }
    }
    val carouselPaused =
        com.github.damontecres.wholphin.jellytip.home.JellytipHeroCarousel.paused(
            buttonsHeld = heroButtonsHeld,
            trailerWithSound = JellytipTrailerControl.isHeroPlaying && JellytipTrailerControl.sound,
            resumed = com.github.damontecres.wholphin.jellytip.home.JellytipAmbient.allowed(homeResumed),
            pageFocused = hasFocus,
        )
    val latestGoSlide by rememberUpdatedState(goSlide)
    val latestSlides by rememberUpdatedState(heroSlides)
    // Restarts on every step and when the buttons take focus (a full slide before anything moves under him)
    LaunchedEffect(carouselActive, carouselPaused, slideIndex, heroSlides.size, heroButtonsFocused) {
        if (!carouselActive || carouselPaused || heroSlides.size < 2) return@LaunchedEffect
        delay(com.github.damontecres.wholphin.jellytip.home.JellytipHeroCarousel.SLIDE_MS)
        // A hero trailer playing for this slide holds the turn for 20 s from its start (owner 2-Dec), then rotation goes on
        val slideItemId = (slide as? com.github.damontecres.wholphin.jellytip.home.HeroSlide.Title)?.item?.id
        val playingForSlide = {
            JellytipTrailerControl.isHeroPlaying && slideItemId != null && JellytipTrailerControl.itemId == slideItemId
        }
        while (playingForSlide()) {
            val left =
                com.github.damontecres.wholphin.jellytip.home.JellytipHeroRest.holdLeftMs(
                    true,
                    JellytipTrailerControl.startedAt,
                    android.os.SystemClock.uptimeMillis(),
                )
            if (left <= 0L) break
            // The hold ends early when the trailer does (ended, stopped, another item): rotation goes on at once
            kotlinx.coroutines.withTimeoutOrNull(left) {
                androidx.compose.runtime.snapshotFlow { playingForSlide() }.first { !it }
            }
        }
        latestGoSlide(com.github.damontecres.wholphin.jellytip.home.JellytipHeroCarousel.step(slideIndex, latestSlides.size, 1), "auto")
    }
    val onHeroEdge: ((Boolean) -> Boolean)? =
        if (carouselActive && heroSlides.size > 1) {
            { right ->
                val to = com.github.damontecres.wholphin.jellytip.home.JellytipHeroCarousel.arrow(slideIndex, heroSlides.size, right)
                if (to != null) goSlide(to, if (right) "right" else "left")
                to != null
            }
        } else {
            null
        }
    val heroPager = if (carouselActive && heroSlides.size > 1) "\u2039  " + (slideIndex + 1) + " / " + heroSlides.size + "  \u203A" else null
    val slideTitle = (slide as? com.github.damontecres.wholphin.jellytip.home.HeroSlide.Title)?.item
    val slideMatch = (slide as? com.github.damontecres.wholphin.jellytip.home.HeroSlide.Match)?.f
    val slideJourney = (slide as? com.github.damontecres.wholphin.jellytip.home.HeroSlide.Journey)?.s
    // The hero shows the slide on the top row / its buttons, else the focused tile (specials drive it through specialFocus)
    val heroTarget = if (stageActive) stagePick?.item else if (carouselActive) slideTitle else focusedItem
    val heroHeaderTarget = if (stageActive) stagePick?.item else if (carouselActive) slideTitle else headerItem
    val heroMatchTarget = if (carouselActive) slideMatch else null
    val heroJourneyTarget = if (carouselActive) slideJourney else null
    // The hero/text block follow focus 150 ms behind, so fast scrolling does not reload the hero on every tile
    var heroItem by remember { mutableStateOf(heroTarget) }
    var heroHeaderItem by remember { mutableStateOf(heroHeaderTarget) }
    var heroMatch by remember { mutableStateOf(heroMatchTarget) }
    var heroJourneyShown by remember { mutableStateOf(heroJourneyTarget) }
    var heroStage by remember { mutableStateOf(stageActive) }
    val latestStageActive by rememberUpdatedState(stageActive)
    // Keyed on ids, not the items: a refreshed row hands out equal-id copies of the focused tile, and keying on the
    // objects restarted this effect (debounce + trace) with focus not having moved at all
    val latestHeroTarget by rememberUpdatedState(heroTarget)
    val latestHeaderTarget by rememberUpdatedState(heroHeaderTarget)
    val latestMatchTarget by rememberUpdatedState(heroMatchTarget)
    val latestJourneyTarget by rememberUpdatedState(heroJourneyTarget)
    LaunchedEffect(heroTarget?.id, heroHeaderTarget?.id, heroMatchTarget?.fid, heroJourneyTarget?.id, heroButtonsFocused, stageActive) {
        // Buttons focused: the hero holds still, except for the carousel's own steps (and the stage arriving or leaving)
        if (heroButtonsFocused && !carouselActive && heroStage == stageActive) return@LaunchedEffect
        delay(HERO_DEBOUNCE_MS)
        heroItem = latestHeroTarget
        heroHeaderItem = latestHeaderTarget
        heroMatch = latestMatchTarget
        heroJourneyShown = latestJourneyTarget
        heroStage = latestStageActive
        JellytipTrace.focus("${focusedKey ?: "-"} ${focusedItem?.name ?: "-"}")
    }
    // Same tile, fresher copy (watched state, progress): take it at once, no debounce, no trace
    LaunchedEffect(heroTarget, heroHeaderTarget, heroMatchTarget, heroJourneyTarget) {
        if (heroButtonsFocused && !carouselActive) return@LaunchedEffect
        if (heroItem?.id == heroTarget?.id) heroItem = heroTarget
        if (heroHeaderItem?.id == heroHeaderTarget?.id) heroHeaderItem = heroHeaderTarget
        if (heroMatch?.fid == heroMatchTarget?.fid) heroMatch = heroMatchTarget
        if (heroJourneyShown?.id == heroJourneyTarget?.id) heroJourneyShown = heroJourneyTarget
    }

    val heroButtonsRequester = remember { FocusRequester() }
    // The stage's Play, always: first focus, the intro and Up from the ribbon / first row land here; heroButtonsRequester
    // follows the button last used and is only for coming Back to the stage
    val stagePlayRequester = remember { FocusRequester() }
    // Back from the hero buttons returns to the tile focus came from (the row's focusRestorer remembers it), not the nav rail
    DisposableEffect(heroButtonsFocused) {
        JellytipTrailerControl.heroButtonsFocused = heroButtonsFocused
        onDispose { JellytipTrailerControl.heroButtonsFocused = false }
    }
    val rowFocusRequesters = remember(homeRows.size) { List(homeRows.size) { FocusRequester() } }
    // Jellytip (25-Nov): rows whose requester is attached right now. A saved position can point at a row that is not drawn
    // (emptied, or scrolled out of the lazy list): Down / Back from the hero buttons and entering the page then asked a
    // requester with no node, so focus stayed trapped on the hero buttons. Those now go to the nearest drawn row.
    val composedRows = remember { HashMap<Int, Int>() }
    val homeRowRequester: (Int) -> FocusRequester? = { row ->
        homeNearestComposedRow(row, composedRows.keys, rowFocusRequesters.size)?.let { rowFocusRequesters[it] }
    }
    var firstFocused by remember { mutableStateOf(false) }
    val firstFocusRuns = remember { intArrayOf(0) } // effect runs that failed to land row focus; no recomposition needed
    var firstFocusGaveUp by remember { mutableStateOf(false) }

    val currentPosition by rememberUpdatedState(pos)
    val currentOnFocusPosition by rememberUpdatedState(onFocusPosition)
    val currentOnClickPlay by rememberUpdatedState(onClickPlay)
    // On the stage the actions are the top of Home, not a detour from a row: Back there does what Back on Home does
    BackHandler(enabled = heroButtonsFocused && stagePick == null) {
        val special = (specialFocus?.id ?: savedSpecialId)?.let { specialRequesters[it] }
        if (special == null || !special.tryRequestFocus()) homeRowRequester(currentPosition.row)?.tryRequestFocus()
    }

    val currentStagePick by rememberUpdatedState(stagePick)
    val currentStageFocusSaved by rememberUpdatedState(stageFocusSaved)
    if (takeFocus) {
        LaunchedEffect(homeRows) {
            // System 2030 stage: first focus on Home is Play; back on Home after leaving from the stage's actions, focus them again
            if (!firstFocused && currentStagePick != null && (currentStageFocusSaved || (savedSpecialId == null && currentPosition.row < 0))) {
                withFrameNanos { }
                val stageTarget = if (currentStageFocusSaved) heroButtonsRequester else stagePlayRequester
                if (stageTarget.tryRequestFocus("home-stage")) {
                    withFrameNanos { }
                    if (currentHasFocus) firstFocused = true
                }
                if (!firstFocused) JellytipTrace.focus("home: first focus on the stage failed")
            }
            // Back on Home after opening something from a special: focus that special again
            val special = savedSpecialId?.let { specialRequesters[it] }
            if (!firstFocused && special != null) {
                withFrameNanos { }
                if (special.tryRequestFocus()) firstFocused = true
            }
            if (!firstFocused && !firstFocusGaveUp && homeRows.isNotEmpty()) {
                val row =
                    if (pos.row >= 0) {
                        pos.row.coerceIn(0, rowFocusRequesters.lastIndex)
                    } else {
                        // Waiting for the first home row to load, then focus on it
                        homeRows.indexOfFirstOrNull { it is HomeRowLoadingState.Success && it.items.isNotEmpty() }
                    }
                if (row != null) {
                    // Jellytip: rows sit among specials/server rows, so scroll by the merged entry index (not the
                    // homeRows index) and only count focus as taken once it actually lands. A failed request (row not
                    // composed yet) retries a few frames, then on later homeRows changes, capped so a user who has
                    // moved to the nav rail meanwhile isn't pulled back indefinitely.
                    withFrameNanos { } // let the list measure so restored scroll state is visible before we judge it
                    for (attempt in 1..3) {
                        if (attempt > 1) delay(100) // slow TV boxes need time to compose a row after scrollToItem
                        if (firstFocused) break
                        if (currentHasFocus) {
                            firstFocused = true // something on Home already holds focus (restored or another effect)
                            break
                        }
                        val target =
                            currentEntries.indexOfFirst { it is JellytipHomeEntry.Row && it.index == row }.takeIf { it >= 0 }
                                ?.let { it to row }
                                ?: currentEntries.withIndex().firstOrNull { it.value is JellytipHomeEntry.Row }
                                    ?.let { it.index to (it.value as JellytipHomeEntry.Row).index }
                                ?: break
                        val (entryIndex, targetRow) = target
                        val layout = listState.layoutInfo
                        if (layout.totalItemsCount > 0 && layout.visibleItemsInfo.none { it.index == entryIndex }) {
                            listState.scrollToItem(entryIndex)
                        }
                        withFrameNanos { }
                        if (rowFocusRequesters.getOrNull(targetRow)?.tryRequestFocus("home-first") == true) {
                            withFrameNanos { }
                            if (currentHasFocus) firstFocused = true
                        }
                        if (!firstFocused) JellytipTrace.focus("home: first focus on row $targetRow (entry $entryIndex) failed, attempt $attempt")
                    }
                    // Give up after 3 runs and leave focus where it is (firstFocused stays false: it means focused, not done)
                    if (!firstFocused && ++firstFocusRuns[0] >= 3) firstFocusGaveUp = true
                }
            }
        }
    }
    // Jellytip: no library row to land on (only server rows/specials, or the Watchlist with only IPTV favourites in
    // extraRows): focus the first row of any kind once nothing is still loading
    val anyRowFocus = remember { FocusRequester() }
    if (takeFocus) {
        LaunchedEffect(homeRows, entries.size, extraRows != null) {
            if (firstFocused) return@LaunchedEffect
            val pending = homeRows.any { it is HomeRowLoadingState.Loading || it is HomeRowLoadingState.Pending }
            val libraryRow = homeRows.any { it is HomeRowLoadingState.Success && it.items.isNotEmpty() }
            if (pending || libraryRow || (entries.isEmpty() && extraRows == null)) return@LaunchedEffect
            withFrameNanos { }
            delay(100) // let the first entries compose
            if (firstFocused || currentHasFocus) return@LaunchedEffect
            anyRowFocus.tryRequestFocus()
            withFrameNanos { }
            if (currentHasFocus) {
                firstFocused = true
                JellytipTrace.focus("home: first row of any kind (no library row)")
            }
        }
    }
    // After the cold-start intro, make sure the first home row (not the nav rail) holds focus
    val introTick by JellytipSession.introDoneTick.collectAsState()
    LaunchedEffect(introTick, homeRows) {
        // One-shot: consumed only once a real row exists, so later visits to Home keep their restored focus
        if (introTick > 0 && takeFocus && JellytipSession.introFocusPending) {
            withFrameNanos { }
            val row = homeRows.indexOfFirstOrNull { it is HomeRowLoadingState.Success && it.items.isNotEmpty() }
            if (row != null) {
                JellytipSession.introFocusPending = false
                // With a stage, Home starts on its Play button
                if (currentStagePick == null || !stagePlayRequester.tryRequestFocus("intro-stage")) rowFocusRequesters.getOrNull(row)?.tryRequestFocus()
            }
        }
    }
    LaunchedEffect(onUpdateBackdrop, focusedItem) {
        focusedItem?.let { onUpdateBackdrop.invoke(it) }
    }
    Box(
        modifier =
            modifier
                .onPreviewKeyEvent {
                    // Any key press: Home is not at rest (the hero trailer waits for quiet); never consumed here
                    com.github.damontecres.wholphin.jellytip.home.JellytipHeroRest.touch()
                    false
                }.onFocusChanged { hasFocus = it.hasFocus },
    ) {
        // Owner 2-Dec: the trailer no longer waits for the buttons; it plays muted at rest, and the carousel holds 20 s for it
        // (the rotation effect above). holdAutoplay now only marks "the carousel is turning by itself" for the muted preview.
        val holdAutoplay = carouselActive && heroSlides.size > 1 && !heroButtonsHeld
        DisposableEffect(holdAutoplay) {
            com.github.damontecres.wholphin.jellytip.home.JellytipHeroCarousel.holdAutoplay = holdAutoplay
            onDispose { com.github.damontecres.wholphin.jellytip.home.JellytipHeroCarousel.holdAutoplay = false }
        }
        heroComposable?.invoke(heroItem, hasFocus)
        // System 2030 stage over the film hero (trailer / stills): the left scrim keeps its text readable on any frame
        val stageScrimAlpha by animateFloatAsState(if (heroStage && stagePick != null) 1f else 0f, tween(300), label = "jellytip-stage-scrim")
        if (stageScrimAlpha > 0f) {
            Box(Modifier.fillMaxSize().fillFullBleed()) {
                com.github.damontecres.wholphin.jellytip.stage.JellytipStageScrim(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .fillMaxHeight(com.github.damontecres.wholphin.jellytip.home.JellytipHomeTokens.HERO_HEIGHT_FRACTION)
                            .graphicsLayer { alpha = stageScrimAlpha },
                )
            }
        }
        // Jellytip: a live-game slide of the hero carousel (the film hero skips its still underneath)
        val shownMatch = heroMatch
        val shownJourney = heroJourneyShown.takeIf { shownMatch == null }
        val shownGames = remember { HashSet<String>() }
        // System 2030 stage with an IPTV-only pick: its own art covers the film hero (there is no library item to draw)
        val stageIptv = if (heroStage) stagePick?.iptv else null
        DisposableEffect(shownMatch != null || shownJourney != null || stageIptv != null) {
            // A game or a journey slide covers the film hero (it skips its still underneath)
            com.github.damontecres.wholphin.jellytip.home.JellytipHeroCarousel.matchCovers = shownMatch != null || shownJourney != null || stageIptv != null
            onDispose { com.github.damontecres.wholphin.jellytip.home.JellytipHeroCarousel.matchCovers = false }
        }
        if (shownMatch != null) {
            Box(
                Modifier
                    .fillMaxSize()
                    .fillFullBleed(),
            ) {
                com.github.damontecres.wholphin.jellytip.iptv.HeroMatchBackdrop(
                    f = shownMatch,
                    motion = !com.github.damontecres.wholphin.jellytip.rememberReducedMotion(),
                    modifier = Modifier.fillMaxWidth().fillMaxHeight(com.github.damontecres.wholphin.jellytip.home.JellytipHomeTokens.HERO_HEIGHT_FRACTION),
                    onShown = {
                        // Once per game per visit: the slide comes round every cycle
                        if (shownGames.add(shownMatch.fid)) {
                            com.github.damontecres.wholphin.jellytip.iptv.JellytipSportEvents.log(
                                com.github.damontecres.wholphin.jellytip.iptv.SportEventRules.SHOWN,
                                shownMatch,
                                com.github.damontecres.wholphin.jellytip.iptv.SportEventRules.HOME_HERO,
                                pos = heroSlides.indexOfFirst { it.key == "m:" + shownMatch.fid }.takeIf { it >= 0 }?.plus(1),
                            )
                        }
                    },
                )
            }
        }
        if (shownJourney != null) {
            Box(Modifier.fillMaxSize().fillFullBleed()) {
                com.github.damontecres.wholphin.jellytip.journeys.JourneyHeroBackdrop(
                    shownJourney,
                    modifier = Modifier.fillMaxWidth().fillMaxHeight(com.github.damontecres.wholphin.jellytip.home.JellytipHomeTokens.HERO_HEIGHT_FRACTION),
                )
            }
        }
        if (stageIptv != null) {
            Box(Modifier.fillMaxSize().fillFullBleed()) {
                com.github.damontecres.wholphin.jellytip.stage.JellytipStageBackdrop(
                    url = stageIptv.backdrop ?: stageIptv.poster,
                    modifier = Modifier.fillMaxWidth().fillMaxHeight(com.github.damontecres.wholphin.jellytip.home.JellytipHomeTokens.HERO_HEIGHT_FRACTION),
                )
            }
        }
        // The ribbon's live games log through the same events (OK = launchFixture), so flush with a stage too
        if (carouselOn || stagePick != null) com.github.damontecres.wholphin.jellytip.iptv.SportEventsFlushOnLeave()
        Column(
            modifier =
                Modifier
                    .focusProperties {
                        onEnter = {
                            // Entering Home (e.g. Right from the nav drawer) after leaving from the stage: back to its actions
                            if (!(stagePick != null && stageFocusSaved && heroButtonsRequester.tryRequestFocus())) {
                                val special = (specialFocus?.id ?: savedSpecialId)?.let { specialRequesters[it] }
                                if (special == null || !special.tryRequestFocus()) {
                                    homeRowRequester(currentPosition.row)?.tryRequestFocus()
                                }
                            }
                        }
                    }.fillMaxSize()
                    // Header text, row titles and first tiles share one left line at 96 dp (72 inset + 16 + 8)
                    .padding(start = com.github.damontecres.wholphin.jellytip.JellytipLayout.RowPageStart),
        ) {
            Box(
                modifier =
                    Modifier.layout { measurable, constraints ->
                        // Under a tab bar (Movies/Shows) the page is shorter than Home: the header gives way so the
                        // special / poster rows below keep the room they need (Tonight's pick was cut off at the bottom)
                        val cap = (constraints.maxHeight - HOME_ROWS_MIN_HEIGHT.roundToPx()).coerceAtLeast(0)
                        val placeable = measurable.measure(constraints.copy(minHeight = 0, maxHeight = minOf(constraints.maxHeight, cap)))
                        layout(placeable.width, placeable.height) { placeable.placeRelative(0, 0) }
                    },
            ) {
                val headerMatch = heroMatch
                val headerJourney = heroJourneyShown.takeIf { headerMatch == null }
                val nowSec by androidx.compose.runtime.produceState(System.currentTimeMillis() / 1000) {
                    while (true) {
                        delay(30_000)
                        value = System.currentTimeMillis() / 1000
                    }
                }
                // With the hero buttons on their own line below, the text block sits that much higher (same size, never under the buttons)
                val matchActions = if (carouselOn) com.github.damontecres.wholphin.jellytip.iptv.rememberHomeMatchActions() else null
                // Jellytip: the hero item can be played from Home (Up from the first row lands on these buttons)
                val heroPlayItem = heroHeaderItem
                val journeyScope = androidx.compose.runtime.rememberCoroutineScope()
                // System 2030: the stage's text and actions replace the hero header and buttons while the stage is shown
                val stageShown = heroStage && stagePick != null && stageModel != null
                // One predicate for "the button row is drawn": the text lifts exactly when it is
                val heroButtonsDrawn =
                    LocalJellytipHome.current && heroComposable != null &&
                        (stageShown || heroPlayItem != null || (headerMatch != null && matchActions != null) || (headerJourney != null && journeysService != null))
                val liftPx = with(LocalDensity.current) { com.github.damontecres.wholphin.jellytip.home.JellytipHomeTokens.HERO_BUTTONS_LIFT_DP.dp.roundToPx() }
                Box(
                    modifier =
                        if (heroButtonsDrawn) {
                            Modifier.layout { measurable, constraints ->
                                // The text block shrinks into the room above the button line (never drawn outside its box); the box
                                // keeps its size, so the rows below do not move
                                val room = if (constraints.hasBoundedHeight) (constraints.maxHeight - liftPx).coerceAtLeast(0) else constraints.maxHeight
                                val placeable = measurable.measure(constraints.copy(minHeight = 0, maxHeight = room))
                                layout(placeable.width, placeable.height + if (constraints.hasBoundedHeight) liftPx else 0) { placeable.placeRelative(0, 0) }
                            }
                        } else {
                            Modifier
                        },
                ) {
                    if (stageShown && stageModel != null) {
                        val screenHeight = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp
                        Box(
                            modifier = Modifier.fillMaxWidth().height((screenHeight * com.github.damontecres.wholphin.jellytip.home.JellytipHomeTokens.HEADER_HEIGHT_FRACTION).dp),
                            contentAlignment = Alignment.BottomStart,
                        ) {
                            com.github.damontecres.wholphin.jellytip.stage.JellytipStageText(
                                model = stageModel,
                                modifier =
                                    Modifier.padding(
                                        start = with(LocalDensity.current) { com.github.damontecres.wholphin.jellytip.home.JellytipHomeTokens.START_PAD_PX.toDp() },
                                        bottom = with(LocalDensity.current) { com.github.damontecres.wholphin.jellytip.home.JellytipHomeTokens.BOTTOM_PAD_PX.toDp() },
                                    ),
                            )
                        }
                    } else if (headerMatch != null) {
                        com.github.damontecres.wholphin.jellytip.iptv.HeroMatchHeader(headerMatch, nowSec)
                    } else if (headerJourney != null) {
                        com.github.damontecres.wholphin.jellytip.journeys.JourneyHeroHeader(headerJourney)
                    } else {
                        headerComposable.invoke(heroHeaderItem)
                    }
                }
                if (heroButtonsDrawn) {
                    // Only on the top row (or while they hold focus); fades out once focus is on a lower row
                    val heroButtonsAlpha by animateFloatAsState(
                        if (heroButtonsFocused || focusedEntry <= topEntry || stageActive) 1f else 0f,
                        tween(150),
                        label = "jellytip-hero-buttons",
                    )
                    // One button row for every slide (same call site, keyed buttons): stepping between a film and a
                    // live game keeps focus on the button it was on
                    val heroButtonList =
                        if (headerMatch != null && matchActions != null) {
                            matchActions.buttons(headerMatch, nowSec)
                        } else if (headerJourney != null) {
                            com.github.damontecres.wholphin.jellytip.journeys.journeyHeroButtons(
                                headerJourney,
                                journeyScope,
                                journeysVm!!.navigationManager,
                            )
                        } else if (heroPlayItem != null) {
                            com.github.damontecres.wholphin.jellytip.home.heroPlayButtons(
                                item = heroPlayItem,
                                onPlay = {
                                    com.github.damontecres.wholphin.jellytip.home.JellytipTrailerControl.stop()
                                    JellytipTrace.focus("hero play ${heroPlayItem.name}")
                                    if (heroPlayItem.type.playable) {
                                        currentOnClickPlay(RowColumn(-1, -1), heroPlayItem)
                                    } else {
                                        onClickItem(RowColumn(-1, -1), heroPlayItem)
                                    }
                                },
                                onInfo = {
                                    // Stopped first, so OK opens the page instead of unmuting the trailer
                                    com.github.damontecres.wholphin.jellytip.home.JellytipTrailerControl.stop()
                                    onClickItem(RowColumn(-1, -1), heroPlayItem)
                                },
                                // OK on the trailer = sound (Ricki 22-Nov; the preview behind stays muted)
                                onTrailer =
                                    if (JellytipTrailerControl.heroTrailerFor == heroPlayItem.id) {
                                        { JellytipTrailerControl.heroTrailerOk(heroPlayItem.id) }
                                    } else {
                                        null
                                    },
                            )
                        } else {
                            emptyList()
                        }
                    val heroButtonsModifier =
                        Modifier
                            .align(Alignment.BottomStart)
                            .padding(
                                start = with(LocalDensity.current) { com.github.damontecres.wholphin.jellytip.home.JellytipHomeTokens.START_PAD_PX.toDp() },
                                bottom = with(LocalDensity.current) { com.github.damontecres.wholphin.jellytip.home.JellytipHomeTokens.BOTTOM_PAD_PX.toDp() },
                            )
                            .graphicsLayer { alpha = heroButtonsAlpha }
                            .onFocusChanged { heroButtonsFocused = it.hasFocus }
                            .focusGroup()
                            .focusProperties {
                                // Stage: Down goes to the Living Night Ribbon when it is there (it sits right under the actions)
                                val ribbonKey = JellytipHomeEntry.NightRibbon.key
                                val ribbonDown =
                                    if (stagePick != null && topEntry == 0 && entries.firstOrNull() is JellytipHomeEntry.NightRibbon && ribbonKey in composedSpecials) specialRequesters[ribbonKey] else null
                                // Down returns to the row (or special) focus came from
                                down = ribbonDown
                                    ?: (specialFocus?.id ?: savedSpecialId)?.takeIf { it in composedSpecials }?.let { specialRequesters[it] }
                                    ?: homeRowRequester(currentPosition.row) ?: FocusRequester.Default
                            }
                    if (stageShown && stagePick != null) {
                        val pick = stagePick
                        val pickItem = pick.item
                        val pickIptv = pick.iptv
                        val openPickDetails = {
                            JellytipTrailerControl.stop()
                            com.github.damontecres.wholphin.jellytip.specials.JellytipDoubleBill.pair = null
                            com.github.damontecres.wholphin.jellytip.specials.JellytipDoubleBill.then = null
                            JellytipTrace.focus("stage details ${pickItem?.name ?: pickIptv?.title}")
                            if (pickItem != null) {
                                homeVm?.navigationManager?.navigateTo(pickItem.destination(), "stage info")
                            } else if (pickIptv != null) {
                                homeVm?.navigationManager?.navigateTo(com.github.damontecres.wholphin.jellytip.cards.JellytipTitleOpen.detailsFor(pickIptv), "stage info (iptv)")
                            }
                            Unit
                        }
                        com.github.damontecres.wholphin.jellytip.stage.JellytipStageActions(
                            playLabel =
                                if (pickItem != null) {
                                    com.github.damontecres.wholphin.jellytip.stage.JellytipStageRules.playLabel(pickItem.type.playable, pickItem.resumeMs)
                                } else {
                                    "Play"
                                },
                            onPlay = {
                                if (pickItem != null) {
                                    // As the hero's Play: plays (resumes) a film; a series opens its page
                                    JellytipTrailerControl.stop()
                                    com.github.damontecres.wholphin.jellytip.specials.JellytipDoubleBill.pair = null
                                    com.github.damontecres.wholphin.jellytip.specials.JellytipDoubleBill.then = null
                                    JellytipTrace.focus("stage play ${pickItem.name}")
                                    if (pickItem.type.playable) {
                                        currentOnClickPlay(RowColumn(-1, -1), pickItem)
                                    } else {
                                        onClickItem(RowColumn(-1, -1), pickItem)
                                    }
                                } else {
                                    // IPTV-only pick: its details page, exactly as the old pick card did
                                    openPickDetails()
                                }
                            },
                            onPlayLong = { openPickDetails() },
                            myListOn =
                                if (pickItem != null) {
                                    if (onToggleMyList != null) stageMyList ?: pickItem.favorite else null
                                } else if (pickIptv != null) {
                                    com.github.damontecres.wholphin.jellytip.iptv.IptvMyList.isOn(pickIptv)
                                } else {
                                    null
                                },
                            onMyList = {
                                if (pickItem != null) {
                                    val on = !(stageMyList ?: pickItem.favorite)
                                    stageMyList = on
                                    onToggleMyList?.invoke(pickItem, on)
                                } else if (pickIptv != null) {
                                    com.github.damontecres.wholphin.jellytip.iptv.IptvMyList.toggle(pickIptv.id, !com.github.damontecres.wholphin.jellytip.iptv.IptvMyList.isOn(pickIptv)) { }
                                }
                            },
                            // OK on the trailer = sound for the muted hero trailer (as the hero's Trailer button). Found once for the pick, it stays
                            // (the hero's own heroTrailerFor moves to a lower row's tile and came back only after the rest delay: up1.jpg)
                            onTrailer =
                                if (pickItem != null && JellytipTrailerControl.stageHasTrailer(pickItem.id)) {
                                    { JellytipTrailerControl.heroTrailerOk(pickItem.id) }
                                } else {
                                    null
                                },
                            // "More picks for tonight" (the old pick row's after-card)
                            onMore = {
                                JellytipTrailerControl.stop()
                                homeVm?.navigationManager?.navigateTo(Destination.JellytipTonight, "stage more picks")
                            },
                            firstRequester = heroButtonsRequester,
                            playRequester = stagePlayRequester,
                            focusable = heroButtonsFocused || focusedEntry <= topEntry || stageActive,
                            lastButton = stageButton,
                            onButtonFocused = { stageButton = it },
                            modifier = heroButtonsModifier,
                        )
                    } else {
                        com.github.damontecres.wholphin.jellytip.home.JellytipHeroActionButtons(
                            buttons = heroButtonList,
                            onEdge = onHeroEdge,
                            pager = heroPager,
                            // Sound for the hero trailer that is playing now; the next tile starts muted again (unless ui.heroSound)
                            // Always offered (Ricki 21-Nov: no easy way to turn the sound on): the playing trailer, else the next ones
                            soundOn = JellytipTrailerControl.heroSoundShown(),
                            onSound = { JellytipTrailerControl.toggleHeroSound() },
                            // Focus goes to the Play button itself; invisible buttons never take focus (Ricki 21-Nov: Up
                            // reached the row group, not a button, so the buttons couldn't be used)
                            firstRequester = heroButtonsRequester,
                            focusable = heroButtonsFocused || focusedEntry <= topEntry,
                            modifier = heroButtonsModifier,
                        )
                    }
                }
            }

            val heroButtonsShown = LocalJellytipHome.current && heroComposable != null && (heroHeaderItem != null || heroMatch != null || heroJourneyShown != null || (heroStage && stagePick != null))
            val density = LocalDensity.current
            val spaceAbovePx =
                remember(density) {
                    with(density) {
                        // The size of the row titles & spacing
                        50.dp.toPx()
                    }
                }
            // A row taller than the space under the hero (poster rows) scrolls up until its focused card fits, focus zoom included
            val bottomMarginPx = remember(density) { with(density) { 14.dp.toPx() } }
            val titleSpacePx = remember(density) { with(density) { 30.dp.toPx() } }
            val platformBringIntoViewSpec = LocalBringIntoViewSpec.current
            // Rows bleed through the drawer's page padding: their scroll rule works on the visible part only
            val bleed =
                com.github.damontecres.wholphin.jellytip.JellytipRowBleed(
                    // The page's 72 dp inset plus the 16 dp the rows and header are shifted by (JellytipLayout.RowPageStart):
                    // title 72 + 16 + 8 = 96, first tile 88 + 8 = 96
                    com.github.damontecres.wholphin.ui.nav.CollapsedDrawerItemWidth + 8.dp + com.github.damontecres.wholphin.jellytip.JellytipLayout.RowPageStart,
                    16.dp,
                )
            val defaultBringIntoViewSpec =
                remember(platformBringIntoViewSpec, density, bleed) {
                    with(density) {
                        // A focused tile comes to rest on the left line (the row's own 8 dp inset past the bleed), like the first tile
                        com.github.damontecres.wholphin.jellytip.JellytipBleedBringIntoViewSpec(
                            platformBringIntoViewSpec,
                            (bleed.start + com.github.damontecres.wholphin.jellytip.JellytipLayout.RowInset).toPx(),
                            bleed.end.toPx(),
                        )
                    }
                }
            CompositionLocalProvider(
                LocalBringIntoViewSpec provides ScrollToTopBringIntoViewSpec(spaceAbovePx, bottomMarginPx, titleSpacePx),
                // Rows draw through the nav drawer's page padding to the screen edge (30-Oct: rows cut off on the LHS)
                com.github.damontecres.wholphin.jellytip.LocalJellytipRowBleed provides bleed,
            ) {
                LazyColumn(
                    state = listState,
                    verticalArrangement = Arrangement.spacedBy(0.dp),
                    contentPadding =
                        PaddingValues(
                            bottom = Cards.height2x3,
                        ),
                    modifier =
                        Modifier
                            .onPreviewKeyEvent { event ->
                                // Up from the top row goes to the hero buttons (not left into the nav rail); the rows' own
                                // focus groups would otherwise decide by geometry
                                heroButtonsShown && currentFocusedEntry <= currentTopEntry &&
                                    event.type == KeyEventType.KeyDown && event.key == Key.DirectionUp &&
                                    (stagePlayRequester.tryRequestFocus() || heroButtonsRequester.tryRequestFocus())
                            }.focusRequester(anyRowFocus)
                            .focusRestorer(),
                ) {
                    items(count = entries.size, key = { entries[it].key }) { entryIndex ->
                        val entry = entries[entryIndex]
                        // Jellytip: rows above the focused one fade out completely so no clipped sliver is left at the top
                        // The ribbon is never "above focus" while the stage holds it: focusedEntry still names the saved row
                        // (Continue Watching = entry 1), which faded the ribbon to nothing and left its height as a dead gap
                        val aboveFocus = LocalJellytipHome.current && entryIndex < focusedEntry && !(entry is JellytipHomeEntry.NightRibbon && stageActive)
                        val rowAlpha by animateFloatAsState(if (aboveFocus) 0f else 1f, tween(150), label = "jellytip-row-above")
                        val rowModifier =
                            Modifier
                                .animateItem(placementSpec = null)
                                .graphicsLayer { alpha = rowAlpha }
                                .padding(bottom = 8.dp)
                        if (entry is JellytipHomeEntry.UpcomingSport) {
                            val id = entry.key
                            CompositionLocalProvider(LocalBringIntoViewSpec provides defaultBringIntoViewSpec) {
                                com.github.damontecres.wholphin.jellytip.iptv.JellytipUpcomingSportRow(
                                    items = entry.items,
                                    onFocus = {
                                        specialFocus = JellytipSpecialFocus(id, null, false)
                                        savedSpecialId = id
                                    },
                                    modifier =
                                        rowModifier
                                            .focusGroup()
                                            .focusRequester(specialRequesters.getOrPut(id) { FocusRequester() })
                                            .then(HomeAttachedElement(id, composedSpecials)),
                                )
                            }
                            return@items
                        }
                        if (entry is JellytipHomeEntry.IptvResumeOnly) {
                            val id = entry.key
                            com.github.damontecres.wholphin.jellytip.iptv.JellytipResumeRow(
                                title = stringResource(if (entry.continueRow) R.string.continue_watching else R.string.next_up),
                                library = emptyList(),
                                iptv = if (entry.continueRow) iptvResumeCont else iptvResumeNext.filter { n -> iptvResumeCont.none { it.key == n.key } || !iptvOnlyContinue },
                                viewOptions = jellytipRowOptions(HomeRowViewOptions()),
                                onClickLibrary = { _, _ -> },
                                onLongClickLibrary = { _, _ -> },
                                onFocusLibrary = { },
                                onFocusIptv = {
                                    specialFocus = JellytipSpecialFocus(id, null, false)
                                    savedSpecialId = id
                                },
                                modifier =
                                    rowModifier
                                        .fillMaxWidth()
                                        .focusGroup()
                                        .focusRequester(specialRequesters.getOrPut(id) { FocusRequester() })
                                            .then(HomeAttachedElement(id, composedSpecials)),
                            )
                            return@items
                        }
                        if (entry is JellytipHomeEntry.SportBoard) {
                            val id = entry.key
                            CompositionLocalProvider(LocalBringIntoViewSpec provides defaultBringIntoViewSpec) {
                                com.github.damontecres.wholphin.jellytip.iptv.JellytipSportBoardRow(
                                    onFocus = {
                                        specialFocus = JellytipSpecialFocus(id, null, false)
                                        savedSpecialId = id
                                    },
                                    modifier =
                                        rowModifier
                                            .focusGroup()
                                            .focusRequester(specialRequesters.getOrPut(id) { FocusRequester() })
                                            .then(HomeAttachedElement(id, composedSpecials)),
                                )
                            }
                            return@items
                        }
                        if (entry is JellytipHomeEntry.MyChannels) {
                            val id = entry.key
                            CompositionLocalProvider(LocalBringIntoViewSpec provides defaultBringIntoViewSpec) {
                                com.github.damontecres.wholphin.jellytip.channels.JellytipMyChannelsRow(
                                    onFocus = {
                                        specialFocus = JellytipSpecialFocus(id, null, false)
                                        savedSpecialId = id
                                    },
                                    modifier =
                                        rowModifier
                                            .focusGroup()
                                            .focusRequester(specialRequesters.getOrPut(id) { FocusRequester() })
                                            .then(HomeAttachedElement(id, composedSpecials)),
                                )
                            }
                            return@items
                        }
                        if (entry is JellytipHomeEntry.NightRibbon) {
                            val id = entry.key
                            // Live-game impressions as the carousel logged them: SHOWN, home_hero, once per game per visit
                            // (pos = the slot), while the ribbon is on screen
                            // Keyed on the live answer too: slots recalled from the last visit equal the fresh ones, and SHOWN
                            // waits for the fresh answer (liveHeroNow) to name the games
                            LaunchedEffect(ribbonSlots, liveHeroNow != null) {
                                ribbonSlots.forEachIndexed { i, slot ->
                                    val fid = (slot.target as? com.github.damontecres.wholphin.jellytip.stage.JellytipStageRules.Target.Match)?.fid
                                    val f = fid?.let { k -> liveHeroNow?.firstOrNull { it.fid == k } }
                                    if (f != null && ribbonShownGames.add(f.fid)) {
                                        com.github.damontecres.wholphin.jellytip.iptv.JellytipSportEvents.log(
                                            com.github.damontecres.wholphin.jellytip.iptv.SportEventRules.SHOWN,
                                            f,
                                            com.github.damontecres.wholphin.jellytip.iptv.SportEventRules.HOME_HERO,
                                            pos = i + 1,
                                        )
                                    }
                                }
                            }
                            CompositionLocalProvider(LocalBringIntoViewSpec provides defaultBringIntoViewSpec) {
                                com.github.damontecres.wholphin.jellytip.stage.JellytipNightRibbon(
                                    slots = ribbonSlots,
                                    onOpenMatch = openRibbonMatch,
                                    onFocus = {
                                        specialFocus = JellytipSpecialFocus(id, null, false)
                                        savedSpecialId = id
                                    },
                                    modifier =
                                        rowModifier
                                            // On the stage's left line, under its actions
                                            .padding(start = with(LocalDensity.current) { com.github.damontecres.wholphin.jellytip.home.JellytipHomeTokens.START_PAD_PX.toDp() })
                                            .focusGroup()
                                            .focusRequester(specialRequesters.getOrPut(id) { FocusRequester() })
                                            .then(HomeAttachedElement(id, composedSpecials)),
                                )
                            }
                            return@items
                        }
                        if (entry is JellytipHomeEntry.Recap) {
                            val id = entry.key
                            CompositionLocalProvider(LocalBringIntoViewSpec provides defaultBringIntoViewSpec) {
                                com.github.damontecres.wholphin.jellytip.recap.JellytipRecapHomeCard(
                                    onFocus = {
                                        specialFocus = JellytipSpecialFocus(id, null, false)
                                        savedSpecialId = id
                                    },
                                    modifier =
                                        rowModifier
                                            .focusGroup()
                                            .focusRequester(specialRequesters.getOrPut(id) { FocusRequester() })
                                            .then(HomeAttachedElement(id, composedSpecials)),
                                )
                            }
                            return@items
                        }
                        if (entry is JellytipHomeEntry.Reminders) {
                            val id = entry.key
                            CompositionLocalProvider(LocalBringIntoViewSpec provides defaultBringIntoViewSpec) {
                                com.github.damontecres.wholphin.jellytip.iptv.JellytipRemindersRow(
                                    items = entry.items,
                                    onFocus = {
                                        specialFocus = JellytipSpecialFocus(id, null, false)
                                        savedSpecialId = id
                                    },
                                    modifier =
                                        rowModifier
                                            .focusGroup()
                                            .focusRequester(specialRequesters.getOrPut(id) { FocusRequester() })
                                            .then(HomeAttachedElement(id, composedSpecials)),
                                )
                            }
                            return@items
                        }
                        if (entry is JellytipHomeEntry.Recordings) {
                            val id = entry.key
                            CompositionLocalProvider(LocalBringIntoViewSpec provides defaultBringIntoViewSpec) {
                                com.github.damontecres.wholphin.jellytip.iptv.JellytipRecordingsRow(
                                    items = entry.items,
                                    onFocus = {
                                        specialFocus = JellytipSpecialFocus(id, null, false)
                                        savedSpecialId = id
                                    },
                                    modifier =
                                        rowModifier
                                            .focusGroup()
                                            .focusRequester(specialRequesters.getOrPut(id) { FocusRequester() })
                                            .then(HomeAttachedElement(id, composedSpecials)),
                                )
                            }
                            return@items
                        }
                        if (entry is JellytipHomeEntry.LiveSport) {
                            val id = entry.key
                            CompositionLocalProvider(LocalBringIntoViewSpec provides defaultBringIntoViewSpec) {
                                com.github.damontecres.wholphin.jellytip.iptv.JellytipLiveSportRow(
                                    items = entry.items,
                                    onFocus = {
                                        specialFocus = JellytipSpecialFocus(id, null, false)
                                        savedSpecialId = id
                                    },
                                    modifier =
                                        rowModifier
                                            .focusGroup()
                                            .focusRequester(specialRequesters.getOrPut(id) { FocusRequester() })
                                            .then(HomeAttachedElement(id, composedSpecials)),
                                )
                            }
                            return@items
                        }
                        if (entry is JellytipHomeEntry.Server) {
                            val id = entry.key
                            CompositionLocalProvider(LocalBringIntoViewSpec provides defaultBringIntoViewSpec) {
                                JellytipServerRowView(
                                    row = entry.row,
                                    onFocusItem = { item, showHeader ->
                                        specialFocus = JellytipSpecialFocus(id, item, showHeader)
                                        savedSpecialId = id
                                    },
                                    onLongClickItem = onLongClickExtraItem,
                                    focusModifier =
                                        Modifier
                                            .focusGroup()
                                            .focusRequester(specialRequesters.getOrPut(id) { FocusRequester() })
                                            .then(HomeAttachedElement(id, composedSpecials)),
                                    modifier = rowModifier,
                                )
                            }
                            return@items
                        }
                        if (entry is JellytipHomeEntry.Special) {
                            val page = specials ?: return@items
                            val id = entry.key
                            CompositionLocalProvider(LocalBringIntoViewSpec provides defaultBringIntoViewSpec) {
                                JellytipSpecialRow(
                                    special = entry.special,
                                    page = page,
                                    onFocusItem = { item, showHeader ->
                                        specialFocus = JellytipSpecialFocus(id, item, showHeader)
                                        savedSpecialId = id
                                    },
                                    focusModifier =
                                        Modifier
                                            .focusGroup()
                                            .focusRequester(specialRequesters.getOrPut(id) { FocusRequester() })
                                            .then(HomeAttachedElement(id, composedSpecials)),
                                    modifier = rowModifier,
                                )
                            }
                            return@items
                        }
                        val rowIndex = (entry as JellytipHomeEntry.Row).index
                        val row = homeRows[rowIndex]
                        CompositionLocalProvider(
                            LocalBringIntoViewSpec provides defaultBringIntoViewSpec,
                        ) {
                            when (val r = row) {
                                is HomeRowLoadingState.Loading,
                                is HomeRowLoadingState.Pending,
                                -> {
                                    if (LocalJellytipHome.current) {
                                        // Jellytip: reserve the loaded row's height so nothing below moves when it fills in
                                        Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = rowModifier) {
                                            ItemRowTitle(r.title.getString())
                                            Spacer(Modifier.height(jellytipRowOptions(HomeRowViewOptions()).heightDp.dp + 16.dp))
                                        }
                                    } else {
                                        FocusableItemRow(
                                            title = r.title.getString(),
                                            subtitle = stringResource(R.string.loading),
                                            modifier = rowModifier,
                                        )
                                    }
                                }

                                is HomeRowLoadingState.Error -> {
                                    FocusableItemRow(
                                        title = r.title.getString(),
                                        subtitle = r.localizedMessage,
                                        isError = true,
                                        modifier = rowModifier,
                                    )
                                }

                                is HomeRowLoadingState.Success -> {
                                    // Jellytip: IPTV in Continue Watching / Next Up (Block 1), merged by last played
                                    val iptvResume =
                                        if (LocalJellytipHome.current) {
                                            com.github.damontecres.wholphin.jellytip.iptv.rememberIptvResume(
                                                continueRow = row.rowType is HomeRowConfig.ContinueWatching || row.rowType is HomeRowConfig.ContinueWatchingCombined,
                                                nextUpRow = row.rowType is HomeRowConfig.NextUp || row.rowType is HomeRowConfig.ContinueWatchingCombined,
                                            )
                                        } else {
                                            emptyList()
                                        }
                                    // Split series: Jellyfin's next-up episode the server's merged next disagrees with is left out
                                    // (null keeps every other item's index for the click / focus positions)
                                    val claims by com.github.damontecres.wholphin.jellytip.iptv.JellytipIptvResumeStore.seriesNext.collectAsState()
                                    val library =
                                        if (!LocalJellytipHome.current || claims.isEmpty() || !(row.rowType is HomeRowConfig.NextUp || row.rowType is HomeRowConfig.ContinueWatchingCombined)) {
                                            row.items
                                        } else {
                                            row.items.map { it ->
                                                it?.takeIf { item ->
                                                    item.type != org.jellyfin.sdk.model.api.BaseItemKind.EPISODE ||
                                                        com.github.damontecres.wholphin.jellytip.details.SplitNextFilter.keepLibraryNext(
                                                            item.data.seriesId,
                                                            item.id,
                                                            item.data.userData?.playbackPositionTicks ?: 0L,
                                                            claims,
                                                        )
                                                }
                                            }
                                        }
                                    // A hidden entry routes the row through the merged row even without IPTV entries (the plain row draws nulls as placeholders)
                                    val hidesSome = library.indices.any { library[it] == null && row.items.getOrNull(it) != null }
                                    if (hidesSome && iptvResume.isEmpty() && library.all { it == null }) {
                                        // Everything in it was a next-up the merged next replaced, and nothing IPTV: no empty row
                                    } else if (iptvResume.isNotEmpty() || hidesSome) {
                                        com.github.damontecres.wholphin.jellytip.iptv.JellytipResumeRow(
                                            title = row.title.getString(),
                                            library = library,
                                            iptv = iptvResume,
                                            viewOptions = jellytipRowOptions(row.viewOptions),
                                            onClickLibrary = { index, item -> onClickItem.invoke(RowColumn(rowIndex, index), item) },
                                            onLongClickLibrary = { index, item -> onLongClickItem.invoke(RowColumn(rowIndex, index), item) },
                                            onFocusLibrary = { index ->
                                                specialFocus = null
                                                savedSpecialId = null
                                                currentOnFocusPosition(RowColumn(rowIndex, index))
                                            },
                                            onFocusIptv = {
                                                // This row is the focused one (rows above fade); no library item, so the hero keeps the last one
                                                currentOnFocusPosition(RowColumn(rowIndex, IPTV_TILE_COLUMN))
                                                specialFocus = JellytipSpecialFocus("iptv-resume-$rowIndex", null, false)
                                            },
                                            modifier =
                                                rowModifier
                                                    .fillMaxWidth()
                                                    .focusGroup()
                                                    .focusRequester(rowFocusRequesters[rowIndex])
                                                    .then(HomeAttachedElement(rowIndex, composedRows)),
                                        )
                                    } else if (row.items.isNotEmpty() && iptvAppended[rowIndex].orEmpty().isNotEmpty()) {
                                        com.github.damontecres.wholphin.jellytip.watchlist.JellytipWatchlistMixedRow(
                                            title = row.title.getString(),
                                            library = row.items,
                                            iptv = iptvAppended[rowIndex].orEmpty(),
                                            viewOptions = jellytipRowOptions(row.viewOptions),
                                            onClickLibrary = { index, item -> onClickItem.invoke(RowColumn(rowIndex, index), item) },
                                            onLongClickLibrary = { index, item -> onLongClickItem.invoke(RowColumn(rowIndex, index), item) },
                                            onFocusLibrary = { index ->
                                                specialFocus = null
                                                savedSpecialId = null
                                                currentOnFocusPosition(RowColumn(rowIndex, index))
                                            },
                                            onFocusIptv = {
                                                currentOnFocusPosition(RowColumn(rowIndex, IPTV_TILE_COLUMN))
                                                specialFocus = JellytipSpecialFocus("iptv-resume-$rowIndex", null, false)
                                            },
                                            modifier =
                                                rowModifier
                                                    .fillMaxWidth()
                                                    .focusGroup()
                                                    .focusRequester(rowFocusRequesters[rowIndex])
                                                    .then(HomeAttachedElement(rowIndex, composedRows)),
                                            onPlay = { item -> currentOnClickPlay(currentPosition, item) },
                                            rowIndex = rowIndex,
                                        )
                                    } else if (row.items.isNotEmpty()) {
                                        val viewOptions =
                                            if (LocalJellytipHome.current) {
                                                jellytipRowOptions(row.viewOptions)
                                            } else {
                                                row.viewOptions
                                            }
                                        // Continue Watching / Next Up (no IPTV entries): the same info line as the merged row, library tiles only here
                                        CompositionLocalProvider(
                                            com.github.damontecres.wholphin.jellytip.cards.LocalJellytipTileInfo provides
                                                (if (LocalJellytipHome.current && row.rowType.let { t -> t is HomeRowConfig.ContinueWatching || t is HomeRowConfig.NextUp || t is HomeRowConfig.ContinueWatchingCombined }) {
                                                    com.github.damontecres.wholphin.jellytip.cards.JellytipContinueInfo::forLibrary
                                                } else {
                                                    null
                                                }),
                                        ) {
                                        ItemRow(
                                            title = row.title.getString(),
                                            items = row.items,
                                            // Not for a paged list (Favourites): mapping it would fetch every page
                                            itemKey = if (row.items is com.github.damontecres.wholphin.util.ApiRequestPager<*>) null else baseItemTileKey,
                                            onClickItem =
                                                remember(rowIndex, onClickItem) {
                                                    { index, item ->
                                                        onClickItem.invoke(
                                                            RowColumn(
                                                                rowIndex,
                                                                index,
                                                            ),
                                                            item,
                                                        )
                                                    }
                                                },
                                            onLongClickItem =
                                                remember(rowIndex, onLongClickItem) {
                                                    { index, item ->
                                                        onLongClickItem.invoke(
                                                            RowColumn(rowIndex, index),
                                                            item,
                                                        )
                                                    }
                                                },
                                            modifier =
                                                rowModifier
                                                    .fillMaxWidth()
                                                    .focusGroup()
                                                    .focusRequester(rowFocusRequesters[rowIndex])
                                                    .then(HomeAttachedElement(rowIndex, composedRows)),
                                            horizontalPadding = viewOptions.spacing.dp,
                                            cardContent = { index, item, cardModifier, onClick, onLongClick ->
                                                val onFocus =
                                                    remember(rowIndex, index) {
                                                        { isFocused: Boolean ->
                                                            if (isFocused) {
                                                                specialFocus = null
                                                                savedSpecialId = null
                                                                currentOnFocusPosition(
                                                                    RowColumn(
                                                                        rowIndex,
                                                                        index,
                                                                    ),
                                                                )
                                                            }
                                                        }
                                                    }
                                                val onKey =
                                                    remember(item) {
                                                        { event: KeyEvent ->
                                                            if (isPlayKeyUp(event) && item?.type?.playable == true) {
                                                                Timber.v("Clicked play on ${item.id}")
                                                                currentOnClickPlay(
                                                                    currentPosition,
                                                                    item,
                                                                )
                                                                true
                                                            } else {
                                                                false
                                                            }
                                                        }
                                                    }
                                                HomePageCardContent(
                                                    index = index,
                                                    item = item,
                                                    onClick = onClick,
                                                    onLongClick = onLongClick,
                                                    viewOptions = viewOptions,
                                                    modifier =
                                                        cardModifier
                                                            // (test hook: shots assert the first tile's left edge)
                                                            .then(if (index == 0) Modifier.testTag("row-$rowIndex-tile0") else Modifier)
                                                            .onFocusChanged { onFocus(it.isFocused) }
                                                            .onKeyEvent { onKey(it) },
                                                )
                                            },
                                            showViewMore = showViewMore && row.showViewMore,
                                            viewMoreCardContent = { mod ->
                                                HomePageViewMoreCard(
                                                    isEpisode = row.items.last()?.type == BaseItemKind.EPISODE,
                                                    onClick = {
                                                        onClickViewMore.invoke(
                                                            RowColumn(
                                                                rowIndex,
                                                                r.items.size,
                                                            ),
                                                            r,
                                                        )
                                                    },
                                                    onLongClick = {},
                                                    viewOptions = viewOptions,
                                                    modifier =
                                                        mod.onFocusChanged {
                                                            if (it.isFocused) {
                                                                specialFocus = null
                                                                savedSpecialId = null
                                                                currentOnFocusPosition.invoke(
                                                                    RowColumn(
                                                                        rowIndex,
                                                                        r.items.size,
                                                                    ),
                                                                )
                                                            }
                                                        },
                                                )
                                            },
                                        )
                                        }
                                    } else if (showEmptyRows) {
                                        FocusableItemRow(
                                            title = r.title.getString(),
                                            subtitle = stringResource(R.string.no_results),
                                            modifier = rowModifier,
                                        )
                                    }
                                }
                            }
                        }
                    }
                    extraRows?.invoke(this)
                }
            }
        }
        when (loadingState) {
            LoadingState.Pending,
            LoadingState.Loading,
            -> {
                Box(
                    modifier =
                        Modifier
                            .padding(if (showClock) 40.dp else 20.dp)
                            .size(40.dp)
                            .align(Alignment.TopEnd),
                ) {
                    CircularProgress(Modifier.fillMaxSize())
                }
            }

            else -> {}
        }
    }
}

@Composable
fun HomePageHeader(
    item: BaseItem?,
    showLogo: Boolean,
    modifier: Modifier = Modifier,
) {
    val isEpisode = item?.type == BaseItemKind.EPISODE
    val title =
        remember(item?.id) {
            when (item?.type) {
                BaseItemKind.EPISODE,
                BaseItemKind.SEASON,
                -> item.data.seriesName

                else -> item?.title
            }
        }
    val subtitle =
        remember(item?.id) {
            when (item?.type) {
                BaseItemKind.SEASON,
                BaseItemKind.EPISODE,
                -> item.name

                else -> null
            }
        }
    HomePageHeader(
        title = title,
        subtitle = subtitle,
        overview = item?.data?.overview,
        overviewTwoLines = isEpisode,
        quickDetails = item?.ui?.quickDetails,
        timeRemaining = item?.timeRemainingOrRuntime,
        endsAt = item?.data?.endDate,
        showLogo = showLogo,
        logoImageUrl = rememberLogoUrl(item),
        modifier = modifier,
    )
}

@Composable
fun HomePageHeader(
    title: String?,
    subtitle: String?,
    overview: String?,
    overviewTwoLines: Boolean,
    quickDetails: QuickDetailsData?,
    timeRemaining: Duration?,
    endsAt: DateTime?,
    showLogo: Boolean,
    logoImageUrl: String?,
    modifier: Modifier = Modifier,
) {
    // Jellytip: the shared small header block (22 px text, logo within 380x150, one-line overview)
    val sizes = rememberJellytipSizes()
    val textSize = sizes.sp(JellytipHomeTokens.TEXT_PX)
    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = modifier,
    ) {
        TitleOrLogo(
            title = title,
            logoImageUrl = logoImageUrl,
            showLogo = showLogo,
            modifier =
                Modifier
                    .widthIn(max = sizes.px(JellytipHomeTokens.LOGO_MAX_W_PX))
                    .heightIn(max = sizes.px(JellytipHomeTokens.LOGO_MAX_H_PX)),
        )
        Column(
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.width(sizes.px(JellytipHomeTokens.TEXT_BLOCK_W_PX)),
        ) {
            if (subtitle != null) {
                EpisodeName(subtitle)
            }
            QuickDetails(
                quickDetails,
                timeRemaining,
                endsAt = endsAt,
                textStyle = MaterialTheme.typography.titleSmall.copy(fontSize = textSize),
            )
            if (overview.isNotNullOrBlank()) {
                Text(
                    text = overview,
                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = textSize),
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
fun HomePageCardContent(
    index: Int,
    item: BaseItem?,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    viewOptions: HomeRowViewOptions,
    modifier: Modifier,
) {
    when (item?.type) {
        BaseItemKind.GENRE -> {
            GenreCard(
                genreId = item.id,
                name = item.name,
                imageUrl = item.imageUrlOverride,
                onClick = onClick,
                onLongClick = onLongClick,
                modifier = modifier.height(viewOptions.heightDp.dp),
            )
        }

        BaseItemKind.STUDIO -> {
            StudioCard(
                studioId = item.id,
                name = item.name,
                imageUrl = item.imageUrlOverride,
                onClick = onClick,
                onLongClick = onLongClick,
                modifier = modifier.height(viewOptions.heightDp.dp),
            )
        }

        else -> {
            val jellytipHome = LocalJellytipHome.current
            val imageType =
                remember(item, viewOptions, jellytipHome) {
                    if (item?.type == BaseItemKind.EPISODE) {
                        viewOptions.episodeImageType.imageType
                    } else if (jellytipHome && viewOptions.imageType == ViewOptionImageType.THUMB) {
                        ImageType.BACKDROP
                    } else {
                        viewOptions.imageType.imageType
                    }
                }
            val ratio =
                remember(item, viewOptions) {
                    if (item?.type == BaseItemKind.EPISODE) {
                        viewOptions.episodeAspectRatio.ratio
                    } else {
                        viewOptions.aspectRatio.ratio
                    }
                }
            val scale =
                remember(item, viewOptions) {
                    if (item?.type == BaseItemKind.EPISODE) {
                        viewOptions.episodeContentScale.scale
                    } else {
                        viewOptions.contentScale.scale
                    }
                }
            if (viewOptions.showTitles) {
                BannerCardWithTitle(
                    title = item?.title,
                    subtitle = item?.subtitle,
                    item = item,
                    aspectRatio = ratio,
                    imageType = imageType,
                    imageContentScale = scale,
                    cornerText = item?.ui?.episodeUnplayedCornerText,
                    played = item?.data?.userData?.played ?: false,
                    favorite = item?.favorite ?: false,
                    playPercent =
                        item?.data?.userData?.playedPercentage
                            ?: 0.0,
                    onClick = onClick,
                    onLongClick = onLongClick,
                    modifier = modifier,
                    cardHeight = viewOptions.heightDp.dp,
                    useSeriesForPrimary = viewOptions.useSeries,
                )
            } else {
                BannerCard(
                    name = item?.data?.seriesName ?: item?.name,
                    item = item,
                    aspectRatio = ratio,
                    imageType = imageType,
                    imageContentScale = scale,
                    cornerText = item?.ui?.episodeUnplayedCornerText,
                    played = item?.data?.userData?.played ?: false,
                    favorite = item?.favorite ?: false,
                    playPercent =
                        item?.data?.userData?.playedPercentage
                            ?: 0.0,
                    onClick = onClick,
                    onLongClick = onLongClick,
                    modifier = modifier,
                    interactionSource = null,
                    cardHeight = viewOptions.heightDp.dp,
                    useSeriesForPrimary = viewOptions.useSeries,
                )
            }
        }
    }
}

@Composable
fun HomePageViewMoreCard(
    isEpisode: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    viewOptions: HomeRowViewOptions,
    modifier: Modifier,
) {
    val aspectRatio =
        remember(isEpisode, viewOptions) {
            if (isEpisode) {
                viewOptions.episodeAspectRatio
            } else {
                viewOptions.aspectRatio
            }
        }
    ViewMoreCard(
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = modifier,
        aspectRatio = aspectRatio,
        size = DpSize(height = viewOptions.heightDp.dp, width = Dp.Unspecified),
        showTitle = viewOptions.showTitles,
    )
}

/** Jellytip: hero/text block lag behind focus by this much (fast scrolling skips the tiles in between). */
private const val HERO_DEBOUNCE_MS = 150L

/**
 * The row Down / Back from the hero (and entering Home) should focus: [row] when it is drawn, else the nearest drawn row
 * (ties go down, the way Down points), else null. [composed] = rows whose requester is attached now.
 */
internal fun homeNearestComposedRow(
    row: Int,
    composed: Collection<Int>,
    size: Int,
): Int? {
    if (row in composed && row in 0 until size) return row
    return composed.filter { it in 0 until size }.minByOrNull { kotlin.math.abs(it - row) * 2 + (if (it < row) 1 else 0) }
}

/** Counts in [counts] the attached nodes holding [key]'s focus requester (a key is "drawn" while its count is > 0). */
private class HomeAttachedElement<K : Any>(
    val key: K,
    val counts: MutableMap<K, Int>,
) : androidx.compose.ui.node.ModifierNodeElement<HomeAttachedNode<K>>() {
    override fun create() = HomeAttachedNode(key, counts)

    // identity of the map (its contents change as rows attach)
    override fun equals(other: Any?) = other is HomeAttachedElement<*> && other.key == key && other.counts === counts

    override fun hashCode() = 31 * key.hashCode() + System.identityHashCode(counts)

    override fun update(node: HomeAttachedNode<K>) {
        if (node.isAttached) node.drop()
        node.key = key
        node.counts = counts
        if (node.isAttached) node.add()
    }
}

private class HomeAttachedNode<K : Any>(
    var key: K,
    var counts: MutableMap<K, Int>,
) : Modifier.Node() {
    fun add() {
        counts[key] = (counts[key] ?: 0) + 1
    }

    fun drop() {
        val n = (counts[key] ?: 0) - 1
        if (n > 0) counts[key] = n else counts.remove(key)
    }

    override fun onAttach() = add()

    override fun onDetach() = drop()
}

/** Room the rows under the hero need (title + the tallest special card + focus zoom + spacing); the Home layout leaves exactly this. */
private val HOME_ROWS_MIN_HEIGHT = 238.dp
