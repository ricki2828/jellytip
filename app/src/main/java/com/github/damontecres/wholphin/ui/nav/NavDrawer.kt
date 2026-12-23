package com.github.damontecres.wholphin.ui.nav

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.findViewTreeViewModelStoreOwner
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.DrawerState
import androidx.tv.material3.DrawerValue
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.NavigationDrawerScope
import androidx.tv.material3.ProvideTextStyle
import androidx.tv.material3.Text
import com.github.damontecres.wholphin.R
import com.github.damontecres.wholphin.data.model.JellyfinServer
import com.github.damontecres.wholphin.data.model.JellyfinUser
import com.github.damontecres.wholphin.jellytip.JellytipApi
import com.github.damontecres.wholphin.jellytip.inbox.JellytipInboxNavItem
import com.github.damontecres.wholphin.jellytip.nav.rememberJellytipStorage
import com.github.damontecres.wholphin.jellytip.rememberJellytipSizes
import com.github.damontecres.wholphin.jellytip.search.JellytipSearchButton
import com.github.damontecres.wholphin.jellytip.search.jellytipPressHold
import com.github.damontecres.wholphin.preferences.UserPreferences
import com.github.damontecres.wholphin.services.BackdropService
import com.github.damontecres.wholphin.services.MusicService
import com.github.damontecres.wholphin.services.NavDrawerService
import com.github.damontecres.wholphin.services.NavigationManager
import com.github.damontecres.wholphin.services.SetupDestination
import com.github.damontecres.wholphin.services.SetupNavigationManager
import com.github.damontecres.wholphin.ui.FontAwesome
import com.github.damontecres.wholphin.ui.components.TimeDisplay
import com.github.damontecres.wholphin.ui.ifElse
import com.github.damontecres.wholphin.ui.launchDefault
import com.github.damontecres.wholphin.ui.preferences.PreferenceScreenOption
import com.github.damontecres.wholphin.ui.setup.UserIconCardImage
import com.github.damontecres.wholphin.ui.spacedByWithFooter
import com.github.damontecres.wholphin.ui.toServerString
import com.github.damontecres.wholphin.ui.tryRequestFocus
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.imageApi
import org.jellyfin.sdk.model.api.CollectionType
import timber.log.Timber
import java.util.UUID
import javax.inject.Inject

@HiltViewModel
class NavDrawerViewModel
    @Inject
    constructor(
        private val api: ApiClient,
        private val navDrawerService: NavDrawerService,
        val navigationManager: NavigationManager,
        val setupNavigationManager: SetupNavigationManager,
        val backdropService: BackdropService,
        private val musicService: MusicService,
        val jellytipApi: JellytipApi,
        /** Jellytip lane B: built here so the rail's unread badge has a store from the first frame. */
        val inbox: com.github.damontecres.wholphin.jellytip.inbox.JellytipInboxService,
        /** Built here so their `shared` handle exists before any page asks for it (Recommend buttons, the Home recap card). */
        val recommend: com.github.damontecres.wholphin.jellytip.recommend.JellytipRecommendService,
        val recap: com.github.damontecres.wholphin.jellytip.recap.JellytipRecapService,
        val tonightTimeline: com.github.damontecres.wholphin.jellytip.tonighttl.JellytipTonightTimelineService,
    ) : ViewModel() {
        val serviceState = navDrawerService.state

        private val _state = MutableStateFlow(NavDrawerState())
        val state: StateFlow<NavDrawerState> = _state

        fun onClickDrawerItem(
            index: Int,
            item: NavDrawerItem,
        ) {
            when (item) {
                NavDrawerItem.Favorites -> {
                    setIndex(index)
                    navigationManager.navigateToFromDrawer(
                        Destination.Favorites,
                    )
                }

                NavDrawerItem.More -> {
                    setShowMore(!state.value.moreExpanded)
                }

                NavDrawerItem.Discover -> {
                    setIndex(index)
                    navigationManager.navigateToFromDrawer(
                        Destination.Discover,
                    )
                }

                NavDrawerItem.LiveTv -> {
                    setIndex(index)
                    navigationManager.navigateToFromDrawer(Destination.JellytipLiveTv)
                }

                NavDrawerItem.Recordings -> {
                    setIndex(index)
                    navigationManager.navigateToFromDrawer(Destination.JellytipRecordings)
                }

                NavDrawerItem.UpcomingSport -> {
                    setIndex(index)
                    navigationManager.navigateToFromDrawer(Destination.JellytipUpcomingSport)
                }

                NavDrawerItem.Collections -> {
                    setIndex(index)
                    navigationManager.navigateToFromDrawer(Destination.JellytipCollections)
                }

                NavDrawerItem.Journeys -> {
                    setIndex(index)
                    navigationManager.navigateToFromDrawer(Destination.JellytipJourneys)
                }

                // ---- t5n wow extras (21-Nov) ----
                NavDrawerItem.MovieNight -> {
                    setIndex(index)
                    navigationManager.navigateToFromDrawer(Destination.JellytipMovieNight)
                }

                NavDrawerItem.MyChannels -> {
                    setIndex(index)
                    navigationManager.navigateToFromDrawer(Destination.JellytipMyChannels)
                }
                // ---- end t5n ----

                is ServerNavDrawerItem -> {
                    setIndex(index)
                    navigationManager.navigateToFromDrawer(item.destination)
                }
            }
        }

        fun setIndex(index: Int) {
            _state.update { it.copy(selectedIndex = index) }
        }

        fun setShowMore(value: Boolean) {
            _state.update { it.copy(moreExpanded = value) }
        }

        fun getUserImage(user: JellyfinUser): String = api.imageApi.getUserImageUrl(user.id)

        /**
         * Determine which nav drawer item should be highlighted as currently selected
         */
        fun updateSelectedIndex() {
            viewModelScope.launchDefault {
                val asDestinations =
                    buildList {
                        addAll(serviceState.value.items)
                        addAll(serviceState.value.moreItems)
                    }.map {
                        when (it) {
                            is ServerNavDrawerItem -> it.destination
                            is NavDrawerItem.Favorites -> Destination.Favorites
                            is NavDrawerItem.Discover -> Destination.Discover
                            is NavDrawerItem.LiveTv -> Destination.JellytipLiveTv
                            is NavDrawerItem.Recordings -> Destination.JellytipRecordings
                            is NavDrawerItem.UpcomingSport -> Destination.JellytipUpcomingSport
                            is NavDrawerItem.Collections -> Destination.JellytipCollections
                            is NavDrawerItem.Journeys -> Destination.JellytipJourneys
                            is NavDrawerItem.MovieNight -> Destination.JellytipMovieNight // t5n
                            is NavDrawerItem.MyChannels -> Destination.JellytipMyChannels // t5n
                            else -> null
                        }
                    }

                val backstack = navigationManager.backStack.toList().reversed()
                for (i in 0..<backstack.size) {
                    val key = backstack[i]
                    val index =
                        if (key is Destination.Home) {
                            HOME_INDEX
                        } else if (key is Destination.Search) {
                            SEARCH_INDEX
                        } else if (key is Destination.NowPlaying) {
                            NOW_PLAYING_INDEX
                        } else if (key is Destination.JellytipInbox) {
                            INBOX_INDEX
                        } else {
                            val idx = asDestinations.indexOf(key)
                            if (idx >= 0) {
                                idx
                            } else {
                                null
                            }
                        }
                    Timber.v("Found $index => $key")
                    if (index != null) {
                        _state.update { it.copy(selectedIndex = index) }
                        break
                    }
                }
            }
        }

        fun navigateToSetup(userList: SetupDestination) {
            viewModelScope.launchDefault {
                musicService.stop()
                setupNavigationManager.navigateTo(userList)
            }
        }
    }

data class NavDrawerState(
    val selectedIndex: Int = -1,
    val moreExpanded: Boolean = false,
)

/**
 * An item that can be shown in the nav drawer
 *
 * Some are built-in such as Favorites. Others are created dynamically for libraries.
 */
sealed interface NavDrawerItem {
    val id: String

    fun name(context: Context): String

    object Favorites : NavDrawerItem {
        override val id: String
            get() = "a_favorites"

        override fun name(context: Context): String = context.getString(R.string.favorites)
    }

    object More : NavDrawerItem {
        override val id: String
            get() = "a_more"

        override fun name(context: Context): String = context.getString(R.string.more)
    }

    object Discover : NavDrawerItem {
        override val id: String
            get() = "a_discover"

        override fun name(context: Context): String = context.getString(R.string.discover)
    }

    /** Jellytip: the companion's IPTV guide, only for people with opted-in channels. */
    object LiveTv : NavDrawerItem {
        override val id: String
            get() = "a_jellytip_live_tv"

        override fun name(context: Context): String = context.getString(R.string.jellytip_live_tv)
    }

    /** Jellytip: IPTV recordings (the Live TV page on its Recordings tab), right under Live TV once any exist. */
    object Recordings : NavDrawerItem {
        override val id: String
            get() = "a_jellytip_recordings"

        override fun name(context: Context): String = context.getString(R.string.jellytip_recordings)
    }

    /** Jellytip: the Collections hub (search-10x plan "C"): collections, top lists, franchises, countries, decades… */
    object Collections : NavDrawerItem {
        override val id: String
            get() = "a_jellytip_collections"

        override fun name(context: Context): String = context.getString(R.string.jellytip_collections)
    }

    /** Jellytip: Journeys (23-Nov, Journeys v1): its own item, right under Collections. */
    object Journeys : NavDrawerItem {
        override val id: String
            get() = "a_jellytip_journeys"

        override fun name(context: Context): String = context.getString(R.string.jellytip_journeys)
    }

    /** Jellytip: upcoming sport (next 3 days), under Live TV for people with IPTV. */
    object UpcomingSport : NavDrawerItem {
        override val id: String
            get() = "a_jellytip_upcoming_sport"

        override fun name(context: Context): String = com.github.damontecres.wholphin.jellytip.iptv.SportBoardName.page(context.getString(R.string.jellytip_upcoming_sport))
    }

    // ---- t5n wow extras (21-Nov) ----

    /** Jellytip: movie night host screen (round 3 item 6). */
    object MovieNight : NavDrawerItem {
        override val id: String
            get() = "a_jellytip_movie_night"

        override fun name(context: Context): String = context.getString(R.string.jellytip_movie_night)
    }

    /** Jellytip: My Channels (round 3 item 10). */
    object MyChannels : NavDrawerItem {
        override val id: String
            get() = "a_jellytip_my_channels"

        override fun name(context: Context): String = context.getString(R.string.jellytip_my_channels)
    }
    // ---- end t5n ----
}

/**
 * A server provided nav drawer item, typically a library
 */
data class ServerNavDrawerItem(
    val itemId: UUID,
    val name: String,
    val destination: Destination,
    val type: CollectionType,
) : NavDrawerItem {
    override val id: String = getId(itemId)

    override fun name(context: Context): String = name

    companion object {
        fun getId(itemId: UUID) = "s_" + itemId.toServerString()
    }
}

private const val HOME_INDEX = -1
private const val SEARCH_INDEX = -2
private const val NOW_PLAYING_INDEX = -3
private const val INBOX_INDEX = -4 // Jellytip lane B: Inbox in the rail

/**
 * Display the left side navigation drawer with [DestinationContent] on the right
 */
@Composable
fun NavDrawer(
    destination: Destination,
    preferences: UserPreferences,
    user: JellyfinUser,
    server: JellyfinServer,
    drawerState: DrawerState,
    navDrawerListState: LazyListState,
    onClearBackdrop: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: NavDrawerViewModel =
        hiltViewModel(
            LocalView.current.findViewTreeViewModelStoreOwner()!!,
            key = "${server.id}_${user.id}", // Keyed to the server & user to ensure its reset when switching either
        ),
) {
    LaunchedEffect(Unit) { viewModel.updateSelectedIndex() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val density = LocalDensity.current

    val focusRequester = remember { FocusRequester() }
    // Hero ambient motion pauses while the drawer is open over Home
    val drawerOpenNow = drawerState.currentValue == DrawerValue.Open
    DisposableEffect(drawerOpenNow) {
        com.github.damontecres.wholphin.jellytip.home.JellytipAmbient.drawerOpen = drawerOpenNow
        onDispose { com.github.damontecres.wholphin.jellytip.home.JellytipAmbient.drawerOpen = false }
    }

    // If the user presses back while on the home page, open the nav drawer; Back with it open closes it again
    // (ModalNavigationDrawer, 25-Nov: it used to quit the app)
    BackHandler(enabled = (drawerState.currentValue == DrawerValue.Closed && destination is Destination.Home)) {
        drawerState.setValue(DrawerValue.Open)
        focusRequester.requestFocus()
    }
    val serviceState by viewModel.serviceState.collectAsState()
    val state by viewModel.state.collectAsState()
    val moreExpanded = state.moreExpanded
    // A negative index is a built-in page, >=0 is a library
    val selectedIndex = state.selectedIndex

    BackHandler(enabled = moreExpanded && drawerState.currentValue == DrawerValue.Open) {
        viewModel.setShowMore(false)
    }

    val closedDrawerWidth = CollapsedDrawerItemWidth

    ModalNavigationDrawer(
        modifier = modifier,
        drawerState = drawerState,
        // Back with the drawer open closes it (never quits the app); an expanded "More" takes Back first
        backCloses = !moreExpanded,
        drawerContent = { drawerValue ->
            val drawerScope: NavigationDrawerScope = this
            val isOpen = drawerValue.isOpen
            val spacedBy = 4.dp
            val searchFocusRequester = remember { FocusRequester() }
            // System 2030 5-Room drawer: Tonight is the first entry (Down from the profile lands there)
            val topFocusRequester = remember { FocusRequester() }
            val rooms = remember(serviceState.items) { com.github.damontecres.wholphin.jellytip.nav.JellytipRooms.layout(serviceState.items) }

            ProvideTextStyle(MaterialTheme.typography.labelMedium.copy(fontSize = rememberJellytipSizes().sp(24))) {
                Column(
                    horizontalAlignment = Alignment.Start,
                    verticalArrangement = Arrangement.spacedBy(spacedBy),
                    modifier = Modifier.fillMaxHeight(),
                ) {
                    // Even though some must be clicked, focusing on it should clear other focused items
                    val interactionSource = remember { MutableInteractionSource() }
                    val userImageUrl = remember(user) { viewModel.getUserImage(user) }
                    ProfileIcon(
                        user = user,
                        imageUrl = userImageUrl,
                        serverName = server.name ?: server.url,
                        drawerOpen = isOpen,
                        interactionSource = interactionSource,
                        onClick = {
                            viewModel.navigateToSetup(
                                SetupDestination.UserList(server),
                            )
                        },
                        modifier = Modifier,
                    )
                    AnimatedVisibility(
                        visible = serviceState.nowPlayingEnabled,
                        enter = expandVertically(expandFrom = Alignment.Top),
                        exit = shrinkVertically(shrinkTowards = Alignment.Top),
                    ) {
                        val interactionSource = remember { MutableInteractionSource() }
                        IconNavItem(
                            text = stringResource(R.string.now_playing),
                            subtext = serviceState.nowPlayingTitle,
                            icon = Icons.Default.PlayArrow,
                            selected = selectedIndex == NOW_PLAYING_INDEX,
                            drawerOpen = isOpen,
                            interactionSource = interactionSource,
                            onClick = {
                                viewModel.setIndex(NOW_PLAYING_INDEX)
                                viewModel.navigationManager.navigateTo(Destination.NowPlaying)
                            },
                            modifier =
                                Modifier
                                    .ifElse(
                                        selectedIndex == NOW_PLAYING_INDEX,
                                        Modifier.focusRequester(focusRequester),
                                    ),
                        )
                    }
                    LazyColumn(
                        state = navDrawerListState,
                        contentPadding = PaddingValues(0.dp),
                        horizontalAlignment = Alignment.Start,
                        verticalArrangement = Arrangement.spacedByWithFooter(spacedBy),
                        modifier =
                            Modifier
                                .focusGroup()
                                .focusProperties {
                                    onEnter = {
                                        if (requestedFocusDirection == FocusDirection.Down) {
                                            topFocusRequester.tryRequestFocus()
                                        } else {
                                            focusRequester.tryRequestFocus()
                                        }
                                    }
                                }.fillMaxHeight(),
                    ) {
                        item {
                            val interactionSource = remember { MutableInteractionSource() }
                            IconNavItem(
                                // Tonight = Home (System 2030 room)
                                text = com.github.damontecres.wholphin.jellytip.nav.JellytipRooms.TONIGHT,
                                icon = Icons.Default.Home,
                                selected = selectedIndex == HOME_INDEX,
                                drawerOpen = isOpen,
                                interactionSource = interactionSource,
                                onClick = {
                                    viewModel.setIndex(HOME_INDEX)
                                    if (destination is Destination.Home) {
                                        viewModel.navigationManager.reloadHome()
                                        onClearBackdrop.invoke()
                                    } else {
                                        viewModel.navigationManager.goToHome()
                                    }
                                },
                                modifier =
                                    Modifier
                                        .focusRequester(topFocusRequester)
                                        .ifElse(
                                            selectedIndex == HOME_INDEX,
                                            Modifier.focusRequester(focusRequester),
                                        ),
                            )
                        }
                        // Watch: opens its first page (Movies); its pages sit under it while the drawer is open
                        roomItems(
                            scope = drawerScope,
                            room = rooms.watch,
                            label = com.github.damontecres.wholphin.jellytip.nav.JellytipRooms.WATCH,
                            selectedIndex = selectedIndex,
                            moreExpanded = moreExpanded,
                            isOpen = isOpen,
                            focusRequester = focusRequester,
                            onClick = { index, item -> viewModel.onClickDrawerItem(index, item) },
                        )
                        // Live: Live TV (or the first live page there is), Game Centre, My Channels, Recordings under it
                        roomItems(
                            scope = drawerScope,
                            room = rooms.live,
                            label = com.github.damontecres.wholphin.jellytip.nav.JellytipRooms.LIVE,
                            selectedIndex = selectedIndex,
                            moreExpanded = moreExpanded,
                            isOpen = isOpen,
                            focusRequester = focusRequester,
                            onClick = { index, item -> viewModel.onClickDrawerItem(index, item) },
                        )
                        rooms.journeys?.let { (index, it) ->
                            item(key = "room-journeys") {
                                val interactionSource = remember { MutableInteractionSource() }
                                NavItem(
                                    library = it,
                                    selected = selectedIndex == index,
                                    moreExpanded = moreExpanded,
                                    drawerOpen = isOpen,
                                    interactionSource = interactionSource,
                                    onClick = { viewModel.onClickDrawerItem(index, it) },
                                    modifier = Modifier.ifElse(selectedIndex == index, Modifier.focusRequester(focusRequester)),
                                )
                            }
                        }
                        item {
                            val interactionSource = remember { MutableInteractionSource() }
                            IconNavItem(
                                // Ask = Search (OK) / Chat (hold), System 2030 room
                                text = com.github.damontecres.wholphin.jellytip.nav.JellytipRooms.ASK,
                                icon = Icons.Default.Search,
                                selected = selectedIndex == SEARCH_INDEX,
                                drawerOpen = isOpen,
                                interactionSource = interactionSource,
                                onClick = {
                                    viewModel.setIndex(SEARCH_INDEX)
                                    viewModel.navigationManager.navigateToFromDrawer(Destination.Search())
                                },
                                modifier =
                                    Modifier
                                        // Jellytip (23-Nov): OK = Search, hold OK = Chat (listening); replaces the separate Ask page
                                        .jellytipPressHold(
                                            onShort = {
                                                viewModel.setIndex(SEARCH_INDEX)
                                                JellytipSearchButton.short(viewModel.navigationManager, "rail", fromDrawer = true)
                                            },
                                            onHold = {
                                                viewModel.setIndex(SEARCH_INDEX)
                                                JellytipSearchButton.hold(viewModel.navigationManager, "rail", fromDrawer = true)
                                            },
                                        ).focusRequester(searchFocusRequester)
                                        .ifElse(
                                            selectedIndex == SEARCH_INDEX,
                                            Modifier.focusRequester(focusRequester),
                                        ),
                            )
                        }
                        // Jellytip lane B: Inbox with its unread badge (web Nav.tsx), right under Home
                        item {
                            val interactionSource = remember { MutableInteractionSource() }
                            JellytipInboxNavItem(
                                service = viewModel.inbox,
                                userId = user.id.toString(),
                                selected = selectedIndex == INBOX_INDEX,
                                drawerOpen = isOpen,
                                interactionSource = interactionSource,
                                onClick = {
                                    viewModel.setIndex(INBOX_INDEX)
                                    viewModel.navigationManager.navigateToFromDrawer(Destination.JellytipInbox)
                                },
                                modifier =
                                    Modifier.ifElse(
                                        selectedIndex == INBOX_INDEX,
                                        Modifier.focusRequester(focusRequester),
                                    ),
                            )
                        }
                        // Everything in no room (Home Movies, Movie Night, Discover, other libraries), in the drawer's order
                        items(rooms.others, key = { "other-" + it.index }) { (index, it) ->
                            val interactionSource = remember { MutableInteractionSource() }
                            NavItem(
                                library = it,
                                selected = selectedIndex == index,
                                moreExpanded = moreExpanded,
                                drawerOpen = isOpen,
                                interactionSource = interactionSource,
                                onClick = {
                                    viewModel.onClickDrawerItem(index, it)
                                },
                                modifier =
                                    Modifier
                                        .ifElse(
                                            selectedIndex == index,
                                            Modifier.focusRequester(focusRequester),
                                        ),
                            )
                        }
                        if (serviceState.moreItems.isNotEmpty()) {
                            item {
                                val index = serviceState.items.size
                                val interactionSource = remember { MutableInteractionSource() }
                                NavItem(
                                    library = NavDrawerItem.More,
                                    selected = false,
                                    moreExpanded = moreExpanded,
                                    drawerOpen = isOpen,
                                    interactionSource = interactionSource,
                                    onClick = {
                                        viewModel.onClickDrawerItem(index, NavDrawerItem.More)
                                    },
                                    modifier =
                                        Modifier
                                            .ifElse(
                                                selectedIndex == index,
                                                Modifier.focusRequester(focusRequester),
                                            ),
                                )
                            }
                        }
                        if (moreExpanded) {
                            itemsIndexed(serviceState.moreItems) { index, it ->
                                val adjustedIndex =
                                    remember(serviceState) { (index + serviceState.items.size) }
                                val interactionSource = remember { MutableInteractionSource() }
                                NavItem(
                                    library = it,
                                    selected = selectedIndex == adjustedIndex,
                                    moreExpanded = moreExpanded,
                                    drawerOpen = isOpen,
                                    onClick = {
                                        viewModel.onClickDrawerItem(
                                            adjustedIndex,
                                            it,
                                        )
                                    },
                                    interactionSource = interactionSource,
                                    modifier =
                                        Modifier
                                            .ifElse(
                                                selectedIndex == adjustedIndex,
                                                Modifier.focusRequester(focusRequester),
                                            ),
                                )
                            }
                        }
                        item {
                            val interactionSource = remember { MutableInteractionSource() }
                            // Admin-only free space rides on the Settings row (no extra list item: the footer arrangement
                            // pins the last visible item, so extra rows can push the list out of place)
                            val storage = rememberJellytipStorage(viewModel.jellytipApi, isOpen)
                            IconNavItem(
                                subtext = storage?.let { if (it.low) it.label() + " (low)" else it.label() },
                                text = stringResource(R.string.settings),
                                icon = Icons.Default.Settings,
                                selected = false,
                                drawerOpen = isOpen,
                                interactionSource = interactionSource,
                                onClick = {
                                    viewModel.navigationManager.navigateTo(
                                        Destination.Settings(
                                            PreferenceScreenOption.BASIC,
                                        ),
                                    )
                                },
                                modifier = Modifier,
                            )
                        }
                    }
                }
            }
        },
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
        ) {
            // Drawer content
            DestinationContent(
                destination = destination,
                preferences = preferences,
                onClearBackdrop = onClearBackdrop,
                modifier =
                    Modifier
                        .fillMaxSize()
                        // The open drawer overlays the page (ModalNavigationDrawer draws a scrim between them): no offset
                        .padding(start = closedDrawerWidth + 8.dp, end = 16.dp),
            )
            if (preferences.appPreferences.interfacePreferences.showClock) {
                TimeDisplay()
            }
        }
    }
}

@Composable
fun NavigationDrawerScope.ProfileIcon(
    user: JellyfinUser,
    imageUrl: String?,
    serverName: String,
    drawerOpen: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
) {
    NavigationDrawerItem(
        modifier = modifier,
        selected = false,
        onClick = onClick,
        leadingContent = {
            UserIconCardImage(
                id = user.id,
                name = user.name,
                imageUrl = imageUrl,
                alpha = if (drawerOpen) 1f else .5f,
                modifier = Modifier.size(rememberJellytipSizes().px(JELLYTIP_RAIL_ICON_PX)),
            )
        },
        supportingContent = {
            Text(
                text = serverName,
                maxLines = 1,
                overflow = drawerTextOverflow(drawerOpen),
            )
        },
        interactionSource = interactionSource,
    ) {
        Text(
            modifier = Modifier,
            text = user.name ?: user.id.toString(),
            maxLines = 1,
            overflow = drawerTextOverflow(drawerOpen),
        )
    }
}

@Composable
fun NavigationDrawerScope.IconNavItem(
    text: String,
    icon: ImageVector,
    onClick: () -> Unit,
    selected: Boolean,
    drawerOpen: Boolean,
    modifier: Modifier = Modifier,
    subtext: String? = null,
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
) {
    val focused by interactionSource.collectIsFocusedAsState()
    NavigationDrawerItem(
        modifier = modifier.jellytipSelectedBar(selected),
        selected = false,
        onClick = onClick,
        leadingContent = {
            val color = navItemColor(selected, focused, drawerOpen)
            Icon(
                icon,
                contentDescription = null,
                tint = color,
                modifier = Modifier.size(rememberJellytipSizes().px(JELLYTIP_RAIL_ICON_PX)),
            )
        },
        supportingContent =
            subtext?.let {
                {
                    Text(
                        text = it,
                        maxLines = 1,
                        overflow = drawerTextOverflow(drawerOpen),
                    )
                }
            },
        interactionSource = interactionSource,
    ) {
        Text(
            modifier = Modifier,
            text = text,
            color = navItemColor(selected, focused, drawerOpen),
            maxLines = 1,
            overflow = drawerTextOverflow(drawerOpen),
        )
    }
}

@Composable
fun NavigationDrawerScope.NavItem(
    library: NavDrawerItem,
    onClick: () -> Unit,
    selected: Boolean,
    moreExpanded: Boolean,
    drawerOpen: Boolean,
    modifier: Modifier = Modifier,
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
    containerColor: Color = Color.Unspecified,
    /** System 2030 rooms: the room's name in place of the entry's own (the room opens this entry). */
    label: String? = null,
    /** A page under its room (drawn indented). */
    indent: Boolean = false,
) {
    val context = LocalContext.current
    val useFont = library !is NavDrawerItem.LiveTv && (library !is ServerNavDrawerItem || library.type != CollectionType.LIVETV)
    val icon =
        remember(library) {
            when (library) {
                NavDrawerItem.Favorites -> {
                    R.string.fa_heart
                }

                NavDrawerItem.More -> {
                    R.string.fa_ellipsis
                }

                NavDrawerItem.Discover -> {
                    R.string.fa_magnifying_glass_plus
                }

                NavDrawerItem.LiveTv -> {
                    R.drawable.gf_dvr
                }

                NavDrawerItem.Recordings -> {
                    R.string.fa_video
                }

                NavDrawerItem.UpcomingSport -> {
                    R.string.fa_clock
                }

                NavDrawerItem.Collections -> {
                    R.string.fa_open_folder
                }

                NavDrawerItem.MovieNight -> R.string.fa_circle_play // t5n

                NavDrawerItem.Journeys -> R.string.fa_compass

                NavDrawerItem.MyChannels -> R.string.fa_tv // t5n

                is ServerNavDrawerItem -> {
                    when (library.type) {
                        CollectionType.MOVIES -> R.string.fa_film
                        CollectionType.TVSHOWS -> R.string.fa_tv
                        CollectionType.HOMEVIDEOS -> R.string.fa_video
                        CollectionType.LIVETV -> R.drawable.gf_dvr
                        CollectionType.MUSIC -> R.string.fa_music
                        CollectionType.BOXSETS -> R.string.fa_open_folder
                        CollectionType.PLAYLISTS -> R.string.fa_list_ul
                        else -> R.string.fa_film
                    }
                }
            }
        }
    val focused by interactionSource.collectIsFocusedAsState()
    NavigationDrawerItem(
        modifier = modifier.ifElse(indent, Modifier.padding(start = ROOM_INDENT)).jellytipSelectedBar(selected),
        selected = false,
        onClick = onClick,
        leadingContent = {
            val color = navItemColor(selected, focused, drawerOpen)
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                if (useFont) {
                    Text(
                        text = stringResource(icon),
                        textAlign = TextAlign.Center,
                        fontSize = rememberJellytipSizes().sp(JELLYTIP_RAIL_ICON_PX),
                        fontFamily = FontAwesome,
                        color = color,
                        modifier = Modifier,
                    )
                } else {
                    Icon(
                        painter = painterResource(icon),
                        contentDescription = null,
                        tint = color,
                        modifier = Modifier.size(rememberJellytipSizes().px(JELLYTIP_RAIL_ICON_PX)),
                    )
                }
            }
        },
        trailingContent =
            if (library is NavDrawerItem.More) {
                {
                    Icon(
                        imageVector = if (moreExpanded) Icons.Default.ArrowDropDown else Icons.Default.KeyboardArrowLeft,
                        contentDescription = null,
                    )
                }
            } else {
                null
            },
        interactionSource = interactionSource,
    ) {
        Text(
            modifier = Modifier,
            text = label ?: library.name(context),
            color = navItemColor(selected, focused, drawerOpen),
            maxLines = 1,
            overflow = drawerTextOverflow(drawerOpen),
        )
    }
}

private const val JELLYTIP_RAIL_ICON_PX = 28

private val ROOM_INDENT = 14.dp

/**
 * System 2030 room (Watch / Live): one primary entry named after the room that opens its first page, then (drawer open, and
 * only for the room holding the current page) every page of the room indented under it. Indexes are the drawer's own, so selection and clicks are unchanged. The
 * selected-item focus requester sits on the primary while the drawer is closed (the pages are not drawn then) and on the
 * selected page once it is open. Nothing is drawn for an empty room.
 */
internal fun LazyListScope.roomItems(
    scope: NavigationDrawerScope,
    room: List<IndexedValue<NavDrawerItem>>,
    label: String,
    selectedIndex: Int,
    moreExpanded: Boolean,
    isOpen: Boolean,
    focusRequester: FocusRequester,
    onClick: (Int, NavDrawerItem) -> Unit,
) {
    val first = room.firstOrNull() ?: return
    val lit = com.github.damontecres.wholphin.jellytip.nav.JellytipRooms.selected(room, selectedIndex)
    item(key = "room-$label") {
        val interactionSource = remember { MutableInteractionSource() }
        with(scope) {
            NavItem(
                library = first.value,
                label = label,
                selected = lit,
                moreExpanded = moreExpanded,
                drawerOpen = isOpen,
                interactionSource = interactionSource,
                onClick = { onClick(first.index, first.value) },
                modifier = Modifier.ifElse(lit && !isOpen, Modifier.focusRequester(focusRequester)),
            )
        }
    }
    // Only the room holding the current page lists its pages: with every room expanded the open drawer ran past one
    // screen and Journeys / Ask fell below the fold. Another room's pages are one step away (open the room, then pick).
    if (isOpen && lit) {
        items(room, key = { "room-$label-" + it.index }) { (index, page) ->
            val interactionSource = remember { MutableInteractionSource() }
            with(scope) {
                NavItem(
                    library = page,
                    indent = true,
                    selected = selectedIndex == index,
                    moreExpanded = moreExpanded,
                    drawerOpen = isOpen,
                    interactionSource = interactionSource,
                    onClick = { onClick(index, page) },
                    modifier = Modifier.ifElse(selectedIndex == index, Modifier.focusRequester(focusRequester)),
                )
            }
        }
    }
}

/** Mubi-style: focused = white, selected = off-white, everything else quiet. */
fun navItemColor(
    selected: Boolean,
    focused: Boolean,
    drawerOpen: Boolean,
): Color =
    when {
        focused -> Color.White
        selected -> JellytipDrawerText
        drawerOpen -> JellytipDrawerText.copy(alpha = .65f)
        else -> JellytipDrawerText.copy(alpha = .6f)
    }

val DrawerState.isOpen: Boolean get() = this.currentValue.isOpen

val DrawerValue.isOpen: Boolean get() = this == DrawerValue.Open
