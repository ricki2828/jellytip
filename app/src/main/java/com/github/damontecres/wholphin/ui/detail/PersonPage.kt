package com.github.damontecres.wholphin.ui.detail

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import androidx.tv.material3.surfaceColorAtElevation
import coil3.compose.AsyncImage
import com.github.damontecres.wholphin.R
import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.data.model.DiscoverItem
import com.github.damontecres.wholphin.jellytip.cards.JellytipTitleOpen
import com.github.damontecres.wholphin.jellytip.discover.RequestState
import com.github.damontecres.wholphin.jellytip.iptv.IptvVodItem
import com.github.damontecres.wholphin.jellytip.iptv.JellytipPersonIptvRow
import com.github.damontecres.wholphin.jellytip.person.JellytipPersonMissing
import com.github.damontecres.wholphin.jellytip.person.JellytipPersonViewModel
import com.github.damontecres.wholphin.jellytip.person.PersonCredits
import com.github.damontecres.wholphin.jellytip.person.PersonSectionHeading
import com.github.damontecres.wholphin.jellytip.person.PersonWords
import com.github.damontecres.wholphin.jellytip.search.SearchResult
import com.github.damontecres.wholphin.jellytip.search.getPage
import com.github.damontecres.wholphin.preferences.UserPreferences
import com.github.damontecres.wholphin.services.FavoriteWatchManager
import com.github.damontecres.wholphin.services.NavigationManager
import com.github.damontecres.wholphin.services.SeerrService
import com.github.damontecres.wholphin.ui.AspectRatios
import com.github.damontecres.wholphin.ui.Cards
import com.github.damontecres.wholphin.ui.ItemRowFields
import com.github.damontecres.wholphin.ui.LocalImageUrlService
import com.github.damontecres.wholphin.ui.PreviewTvSpec
import com.github.damontecres.wholphin.ui.cards.SeasonCard
import com.github.damontecres.wholphin.ui.components.ErrorMessage
import com.github.damontecres.wholphin.ui.components.ExpandableFaButton
import com.github.damontecres.wholphin.ui.components.LoadingPage
import com.github.damontecres.wholphin.ui.components.LoadingRow
import com.github.damontecres.wholphin.ui.components.OverviewText
import com.github.damontecres.wholphin.ui.data.ItemDetailsDialog
import com.github.damontecres.wholphin.ui.data.ItemDetailsDialogInfo
import com.github.damontecres.wholphin.ui.data.RowColumn
import com.github.damontecres.wholphin.ui.discover.DiscoverRow
import com.github.damontecres.wholphin.ui.discover.DiscoverRowData
import com.github.damontecres.wholphin.ui.formatDate
import com.github.damontecres.wholphin.ui.ifElse
import com.github.damontecres.wholphin.ui.isNotNullOrBlank
import com.github.damontecres.wholphin.ui.launchIO
import com.github.damontecres.wholphin.ui.nav.Destination
import com.github.damontecres.wholphin.ui.rememberPosition
import com.github.damontecres.wholphin.ui.theme.WholphinTheme
import com.github.damontecres.wholphin.ui.tryRequestFocus
import com.github.damontecres.wholphin.ui.util.ResStringProvider
import com.github.damontecres.wholphin.util.ApiRequestPager
import com.github.damontecres.wholphin.util.DataLoadingState
import com.github.damontecres.wholphin.util.DiscoverRequestType
import com.github.damontecres.wholphin.util.GetItemsRequestHandler
import com.github.damontecres.wholphin.util.RowLoadingState
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.userLibraryApi
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.ImageType
import org.jellyfin.sdk.model.api.ItemSortBy
import org.jellyfin.sdk.model.api.SortOrder
import org.jellyfin.sdk.model.api.request.GetItemsRequest
import timber.log.Timber
import java.time.LocalDate
import java.util.UUID

@HiltViewModel(assistedFactory = PersonViewModel.Factory::class)
class PersonViewModel
    @AssistedInject
    constructor(
        private val api: ApiClient,
        val navigationManager: NavigationManager,
        private val favoriteWatchManager: FavoriteWatchManager,
        private val seerrService: SeerrService,
        @Assisted val itemId: UUID,
    ) : ViewModel() {
        @AssistedFactory
        interface Factory {
            fun create(itemId: UUID): PersonViewModel
        }

        private val _state = MutableStateFlow(PersonState())
        val state: StateFlow<PersonState> = _state

        private suspend fun updatePerson(): BaseItem {
            val person =
                api.userLibraryApi
                    .getItem(itemId)
                    .content
                    .let { BaseItem(it) }
            _state.update {
                it.copy(
                    person = DataLoadingState.Success(person),
                )
            }
            return person
        }

        init {
            viewModelScope.launchIO {
                try {
                    val person = updatePerson()
                    val dto = person.data
                    if ((dto.movieCount ?: 0) > 0) {
                        fetchRow(person.id, BaseItemKind.MOVIE) { state, row ->
                            state.copy(movies = row)
                        }
                    } else {
                        _state.update { it.copy(movies = RowLoadingState.Success(emptyList())) }
                    }
                    if ((dto.seriesCount ?: 0) > 0) {
                        fetchRow(person.id, BaseItemKind.SERIES) { state, row ->
                            state.copy(series = row)
                        }
                    } else {
                        _state.update { it.copy(series = RowLoadingState.Success(emptyList())) }
                    }
                    if ((dto.episodeCount ?: 0) > 0) {
                        fetchRow(person.id, BaseItemKind.EPISODE) { state, row ->
                            state.copy(episodes = row)
                        }
                    } else {
                        _state.update { it.copy(episodes = RowLoadingState.Success(emptyList())) }
                    }
                    viewModelScope.launchIO {
                        val results = seerrService.similar(person).orEmpty()
                        _state.update {
                            it.copy(
                                discovered = results,
                                discoverPerson = seerrService.discoverPerson(person),
                            )
                        }
                    }
                } catch (ex: Exception) {
                    Timber.e(ex, "Error fetching person %s", itemId)
                    _state.update { it.copy(person = DataLoadingState.Error(ex)) }
                }
            }
        }

        private fun fetchRow(
            itemId: UUID,
            type: BaseItemKind,
            update: (PersonState, RowLoadingState) -> PersonState,
        ) {
            viewModelScope.launchIO {
                _state.update {
                    update.invoke(it, RowLoadingState.Loading)
                }
                try {
                    val request =
                        GetItemsRequest(
                            personIds = listOf(itemId),
                            includeItemTypes = listOf(type),
                            fields = ItemRowFields,
                            recursive = true,
                            sortBy = listOf(ItemSortBy.PREMIERE_DATE, ItemSortBy.PRODUCTION_YEAR, ItemSortBy.SORT_NAME),
                            sortOrder = listOf(SortOrder.DESCENDING, SortOrder.DESCENDING, SortOrder.ASCENDING),
                        )
                    val pager =
                        ApiRequestPager(
                            api,
                            request,
                            GetItemsRequestHandler,
                            viewModelScope,
                            pageSize = 15,
                            useSeriesForPrimary = false,
                        ).init()
                    _state.update {
                        update.invoke(it, RowLoadingState.Success(pager))
                    }
                } catch (ex: Exception) {
                    Timber.e(ex, "Error fetching $type for $itemId")
                    _state.update {
                        update.invoke(it, RowLoadingState.Error(ex))
                    }
                }
            }
        }

        fun setFavorite(favorite: Boolean) {
            viewModelScope.launchIO {
                favoriteWatchManager.setFavorite(itemId, favorite)
                updatePerson()
            }
        }
    }

data class PersonState(
    val person: DataLoadingState<BaseItem> = DataLoadingState.Pending,
    val movies: RowLoadingState = RowLoadingState.Pending,
    val series: RowLoadingState = RowLoadingState.Pending,
    val episodes: RowLoadingState = RowLoadingState.Pending,
    val discovered: List<DiscoverItem> = emptyList(),
    val discoverPerson: DiscoverItem? = null,
)

@Composable
fun PersonPage(
    preferences: UserPreferences,
    destination: Destination.MediaItem,
    modifier: Modifier = Modifier,
    viewModel: PersonViewModel =
        hiltViewModel<PersonViewModel, PersonViewModel.Factory>(
            creationCallback = { it.create(destination.itemId) },
        ),
    // Jellytip: their titles on IPTV, and those that are not available
    creditsViewModel: JellytipPersonViewModel =
        hiltViewModel<JellytipPersonViewModel, JellytipPersonViewModel.Factory>(
            creationCallback = { it.create(destination.itemId) },
        ),
) {
    val state by viewModel.state.collectAsState()
    val credits by creditsViewModel.credits.collectAsState()
    val requests by creditsViewModel.requests.collectAsState()
    LaunchedEffect(creditsViewModel) { creditsViewModel.watch() }
    when (val st = state.person) {
        is DataLoadingState.Error -> {
            ErrorMessage(st, modifier, pageLevel = true)
        }

        DataLoadingState.Loading,
        DataLoadingState.Pending,
        -> {
            LoadingPage(modifier)
        }

        is DataLoadingState.Success<BaseItem> -> {
            val person = st.data
            var showOverviewDialog by remember { mutableStateOf(false) }
            val name = remember(person) { person.name ?: person.id.toString() }
            val imageUrlService = LocalImageUrlService.current
            val imageUrl =
                remember {
                    imageUrlService.getItemImageUrl(
                        itemId = person.id,
                        imageType = ImageType.PRIMARY,
                        tag = person.data.imageTags?.get(ImageType.PRIMARY),
                    )
                }
            // A long filmography is hard to navigate as a row, so it is cut at the same
            // limit as the home page rows and the rest is left to the full grid
            val maxItems = preferences.appPreferences.homePagePreferences.maxItemsPerRow
            val discovered =
                remember(state.discovered, maxItems) { state.discovered.take(maxItems) }

            PersonPageContent(
                preferences = preferences,
                personId = person.id,
                name = name,
                overview = person.data.overview,
                imageUrl = imageUrl,
                birthdate = person.data.premiereDate?.toLocalDate(),
                deathdate = person.data.endDate?.toLocalDate(),
                birthPlace = person.data.productionLocations?.firstOrNull(),
                favorite = person.favorite,
                movies = state.movies,
                series = state.series,
                episodes = state.episodes,
                onClickItem = { index, item ->
                    viewModel.navigationManager.navigateTo(item.destination())
                },
                overviewOnClick = { showOverviewDialog = true },
                favoriteOnClick = {
                    viewModel.setFavorite(!person.favorite)
                },
                discovered = discovered,
                onClickDiscover = { index, item ->
                    viewModel.navigationManager.navigateTo(item.destination)
                },
                onClickViewMoreDiscover = {
                    state.discoverPerson?.let {
                        viewModel.navigationManager.navigateTo(
                            Destination.DiscoveredItem(it, maxItems),
                        )
                    }
                },
                enableViewMoreDiscover = state.discovered.size > discovered.size,
                modifier = modifier,
                credits = credits,
                requests = requests,
                onOpenIptv = { viewModel.navigationManager.navigateTo(JellytipTitleOpen.detailsFor(it), "person iptv OK") },
                onOpenMissing = { r -> r.getPage()?.let { viewModel.navigationManager.navigateTo(it, "person get OK") } },
            )
            AnimatedVisibility(showOverviewDialog) {
                ItemDetailsDialog(
                    info =
                        ItemDetailsDialogInfo(
                            title = name,
                            overview = person.data.overview,
                            genres = listOf(),
                            files = listOf(),
                        ),
                    showFilePath = false,
                    onDismissRequest = { showOverviewDialog = false },
                )
            }
        }
    }
}

private const val HEADER_ROW = 0
private const val MOVIE_ROW = 1
private const val SERIES_ROW = 2
private const val EPISODE_ROW = 3
private const val DISCOVER_ROW = EPISODE_ROW + 1

// Jellytip: names for "where was he", not an order
private const val IPTV_ROW = DISCOVER_ROW + 1
private const val MISSING_ROW = IPTV_ROW + 1
private const val RETURN_FRAMES = 30

@Composable
fun PersonPageContent(
    preferences: UserPreferences,
    name: String,
    /** Jellytip: shows Follow when the server has personalisation. */
    personId: java.util.UUID? = null,
    overview: String?,
    imageUrl: String?,
    birthdate: LocalDate?,
    deathdate: LocalDate?,
    birthPlace: String?,
    favorite: Boolean,
    movies: RowLoadingState,
    series: RowLoadingState,
    episodes: RowLoadingState,
    discovered: List<DiscoverItem>,
    onClickItem: (Int, BaseItem) -> Unit,
    overviewOnClick: () -> Unit,
    favoriteOnClick: () -> Unit,
    onClickDiscover: (Int, DiscoverItem) -> Unit,
    onClickViewMoreDiscover: () -> Unit,
    enableViewMoreDiscover: Boolean,
    modifier: Modifier = Modifier,
    credits: PersonCredits = PersonCredits(),
    requests: Map<String, RequestState> = emptyMap(),
    onOpenIptv: (IptvVodItem) -> Unit = {},
    onOpenMissing: (SearchResult) -> Unit = {},
) {
    val focusRequester = remember { FocusRequester() }
    // Jellytip: the card of the IPTV or "Not available" row that a page was opened from (Discover's row holds the other one always)
    val openedFocusRequester = remember { FocusRequester() }
    val openedRowFocused = remember { booleanArrayOf(false) }
    val pageFocused = remember { booleanArrayOf(false) }
    val keyPressed = remember { booleanArrayOf(false) }
    val headerFocusRequester = remember { FocusRequester() }
    var position by rememberPosition()
    LaunchedEffect(Unit) {
        if (position.row == IPTV_ROW || position.row == MISSING_ROW) {
            // A card that is not laid out yet can't take the focus: ask until it has it (whatever got the focus meanwhile), or he presses a key
            var frames = 0
            while (!openedRowFocused[0] && !keyPressed[0] && frames++ < RETURN_FRAMES) {
                openedFocusRequester.tryRequestFocus()
                withFrameNanos { }
            }
            if (!pageFocused[0]) headerFocusRequester.tryRequestFocus()
        } else if (position.row > HEADER_ROW) {
            focusRequester.tryRequestFocus()
        } else {
            headerFocusRequester.tryRequestFocus()
        }
    }
    var focusedOnHeader by remember { mutableStateOf(true) }
    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(16.dp),
        userScrollEnabled = !focusedOnHeader,
        modifier =
            modifier
                .onFocusChanged { pageFocused[0] = it.hasFocus }
                .onPreviewKeyEvent {
                    if (it.type == KeyEventType.KeyDown) keyPressed[0] = true
                    false
                },
    ) {
        item {
            Box(Modifier.fillMaxWidth()) {
                PersonHeader(
                    name = name,
                    personId = personId,
                    overview = overview,
                    imageUrl = imageUrl,
                    birthdate = birthdate,
                    birthPlace = birthPlace,
                    deathdate = deathdate,
                    favorite = favorite,
                    overviewOnClick = overviewOnClick,
                    favoriteOnClick = favoriteOnClick,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .heightIn(max = 480.dp)
                            .padding(top = 16.dp, bottom = 40.dp)
                            .focusRequester(headerFocusRequester)
                            .onFocusChanged {
                                focusedOnHeader = it.hasFocus
                            },
                )
                // Jellytip: in the space the header leaves under itself, so the rows don't move when the answer brings it
                if (credits.sorted && (credits.iptv.isNotEmpty() || listOf(movies, series, episodes).any { it is RowLoadingState.Success && it.items.isNotEmpty() })) {
                    PersonSectionHeading(PersonWords.AVAILABLE, Modifier.align(Alignment.BottomStart).padding(bottom = 4.dp))
                }
            }
        }
        item {
            LoadingRow(
                title = rowTitle(stringResource(R.string.movies_title), movies),
                state = movies,
                rowIndex = MOVIE_ROW,
                position = position,
                focusRequester = focusRequester,
                onClickItem = onClickItem,
                onClickPosition = { position = it },
                showIfEmpty = false,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        item {
            LoadingRow(
                title = rowTitle(stringResource(R.string.tv_shows_title), series),
                state = series,
                rowIndex = SERIES_ROW,
                position = position,
                focusRequester = focusRequester,
                onClickItem = onClickItem,
                onClickPosition = { position = it },
                showIfEmpty = false,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        item {
            LoadingRow(
                title = rowTitle(stringResource(R.string.episodes), episodes),
                state = episodes,
                rowIndex = EPISODE_ROW,
                position = position,
                focusRequester = focusRequester,
                onClickItem = onClickItem,
                onClickPosition = { position = it },
                showIfEmpty = false,
                horizontalPadding = 24.dp,
                modifier = Modifier.fillMaxWidth(),
                cardContent = { index, item, mod, onClick, onLongClick ->
                    SeasonCard(
                        item = item,
                        onClick = {
                            position = RowColumn(EPISODE_ROW, index)
                            onClick.invoke()
                        },
                        onLongClick = onLongClick,
                        imageHeight = Cards.heightEpisode,
                        aspectRatio = item?.aspectRatio ?: AspectRatios.FOUR_THREE,
                        modifier =
                            mod
                                .ifElse(
                                    position.row == EPISODE_ROW && position.column == index,
                                    Modifier.focusRequester(focusRequester),
                                ),
                    )
                },
            )
        }
        // Jellytip (search-10x "D"): their titles on IPTV that the library lacks; hidden when empty
        if (personId != null) {
            item {
                JellytipPersonIptvRow(
                    items = credits.iptv,
                    opened = position.column.takeIf { position.row == IPTV_ROW },
                    focus = openedFocusRequester,
                    onOpen = { index, item ->
                        position = RowColumn(IPTV_ROW, index)
                        onOpenIptv.invoke(item)
                    },
                    modifier = Modifier.fillMaxWidth().onFocusChanged { if (position.row == IPTV_ROW) openedRowFocused[0] = it.hasFocus },
                )
            }
        }
        if (discovered.isNotEmpty()) {
            item {
                DiscoverRow(
                    row =
                        DiscoverRowData(
                            ResStringProvider(R.string.discover),
                            DataLoadingState.Success(discovered),
                            DiscoverRequestType.UNKNOWN,
                        ),
                    onClickItem = { index: Int, item: DiscoverItem ->
                        position = RowColumn(DISCOVER_ROW, index)
                        onClickDiscover.invoke(index, item)
                    },
                    onLongClickItem = { _, _ -> },
                    onCardFocus = {},
                    focusRequester = focusRequester,
                    enableViewMore = enableViewMoreDiscover,
                    onClickViewMore = {
                        position = RowColumn(DISCOVER_ROW, discovered.size)
                        onClickViewMoreDiscover.invoke()
                    },
                )
            }
        }
        // Jellytip: their titles that are nowhere here, or a line while the server is still looking. Last, so that
        // it moves nothing when it comes; keyed, because the Discover row can come after it
        if (PersonWords.show(credits, listOf(movies, series, episodes))) {
            item(key = "jellytip-missing") {
                JellytipPersonMissing(
                    credits = credits,
                    requests = requests,
                    opened = position.column.takeIf { position.row == MISSING_ROW },
                    focus = openedFocusRequester,
                    onOpen = { index, item ->
                        position = RowColumn(MISSING_ROW, index)
                        onOpenMissing.invoke(item)
                    },
                    modifier = Modifier.fillMaxWidth().onFocusChanged { if (position.row == MISSING_ROW) openedRowFocused[0] = it.hasFocus },
                )
            }
        }
    }
}

fun rowTitle(
    prefix: String,
    state: RowLoadingState,
): String =
    if (state is RowLoadingState.Success) {
        "$prefix (${state.items.size})"
    } else {
        prefix
    }

@Composable
fun PersonHeader(
    name: String,
    personId: java.util.UUID? = null,
    overview: String?,
    imageUrl: String?,
    birthdate: LocalDate?,
    deathdate: LocalDate?,
    birthPlace: String?,
    favorite: Boolean,
    overviewOnClick: () -> Unit,
    favoriteOnClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val bringIntoViewRequester = remember { BringIntoViewRequester() }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(32.dp),
        modifier = modifier.bringIntoViewRequester(bringIntoViewRequester),
    ) {
        AsyncImage(
            model = imageUrl,
            contentDescription = name,
            modifier =
                Modifier
//                    .fillMaxWidth(.25f)
                    .weight(1f)
                    .clip(RoundedCornerShape(10)),
        )
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier =
                Modifier
//                    .fillMaxWidth(.7f)
                    .weight(3f)
                    .padding(top = 16.dp, end = 32.dp)
                    .background(
                        MaterialTheme.colorScheme.surfaceColorAtElevation(1.dp),
                        RoundedCornerShape(10),
                    ).padding(16.dp),
        ) {
            Text(
                text = name,
                color = MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.displaySmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(bottom = 8.dp),
            )
            birthdate?.let {
                val age = if (deathdate == null) birthdate.until(LocalDate.now())?.years else null
                val text =
                    if (age != null) {
                        stringResource(R.string.born) + ": ${formatDate(it)} (${
                            pluralStringResource(
                                R.plurals.years_old,
                                age,
                                age,
                            )
                        })"
                    } else {
                        stringResource(R.string.born) + ": ${formatDate(it)}"
                    }
                Text(
                    text = text,
                    color = MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (birthPlace.isNotNullOrBlank()) {
                Text(
                    text = stringResource(R.string.birthplace) + ": $birthPlace",
                    color = MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            deathdate?.let {
                val age = birthdate?.until(it)?.years
                val text =
                    if (age != null) {
                        stringResource(R.string.died) + ": ${formatDate(it)} (${
                            pluralStringResource(
                                R.plurals.years_old,
                                age,
                                age,
                            )
                        })"
                    } else {
                        stringResource(R.string.died) + ": ${formatDate(it)}"
                    }
                Text(
                    text = text,
                    color = MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val interactionSource = remember { MutableInteractionSource() }
            val buttonInteractionSource = remember { MutableInteractionSource() }
            val focused =
                interactionSource.collectIsFocusedAsState().value ||
                    buttonInteractionSource.collectIsFocusedAsState().value
            LaunchedEffect(focused) {
                if (focused) {
                    bringIntoViewRequester.bringIntoView()
                }
            }
            OverviewText(
                overview = overview ?: "",
                maxLines = 3,
                onClick = overviewOnClick,
                interactionSource = interactionSource,
                modifier = Modifier.padding(top = 8.dp),
            )
            androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ExpandableFaButton(
                    title = if (favorite) R.string.remove_favorite else R.string.add_favorite,
                    iconStringRes = R.string.fa_heart,
                    onClick = favoriteOnClick,
                    iconColor = if (favorite) Color.Red else Color.Unspecified,
                    interactionSource = buttonInteractionSource,
                    modifier = Modifier,
                )
                // Jellytip: Follow (followed people get priority in person rows and the spotlight)
                val meAvailable by com.github.damontecres.wholphin.jellytip.me.JellytipMe.available.collectAsState()
                if (personId != null && meAvailable) {
                    val following = com.github.damontecres.wholphin.jellytip.me.JellytipMe.isFollowing(personId)
                    ExpandableFaButton(
                        title = if (following) R.string.jellytip_unfollow else R.string.jellytip_follow,
                        iconStringRes = if (following) R.string.fa_check else R.string.fa_user,
                        onClick = { com.github.damontecres.wholphin.jellytip.me.JellytipMe.follow(personId, name, !following) },
                        modifier = Modifier,
                    )
                }
            }
        }
    }
}

@PreviewTvSpec
@Composable
private fun PersonPreview() {
    WholphinTheme {
        PersonHeader(
            name = "John Smith",
            overview = "John Smith is an actor",
            imageUrl = null,
            birthdate = LocalDate.of(1975, 3, 22),
            birthPlace = "Phoenix, Arizona, USA",
            deathdate = LocalDate.of(2025, 2, 1),
            overviewOnClick = {},
            favorite = true,
            favoriteOnClick = {},
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
