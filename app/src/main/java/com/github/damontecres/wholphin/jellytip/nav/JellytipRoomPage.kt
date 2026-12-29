package com.github.damontecres.wholphin.jellytip.nav

import android.os.SystemClock
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.github.damontecres.wholphin.R
import com.github.damontecres.wholphin.jellytip.JellytipApi
import com.github.damontecres.wholphin.jellytip.JellytipLayout
import com.github.damontecres.wholphin.jellytip.journeys.JellytipJourneysV1Page
import com.github.damontecres.wholphin.jellytip.journeys.JellytipJourneysV1Service
import com.github.damontecres.wholphin.jellytip.nav.JellytipRooms.Tab
import com.github.damontecres.wholphin.jellytip.rows.JellytipCollectionsHubPage
import com.github.damontecres.wholphin.jellytip.rows.loadSections
import com.github.damontecres.wholphin.jellytip.watchlist.JellytipWatchlistPage
import com.github.damontecres.wholphin.preferences.UserPreferences
import com.github.damontecres.wholphin.services.BackdropService
import com.github.damontecres.wholphin.services.NavDrawerService
import com.github.damontecres.wholphin.ui.components.TabDetails
import com.github.damontecres.wholphin.ui.components.TabViewModel
import com.github.damontecres.wholphin.ui.components.TabbedPage
import com.github.damontecres.wholphin.ui.components.UNSET
import com.github.damontecres.wholphin.ui.detail.FavoritesPage
import com.github.damontecres.wholphin.ui.launchIO
import com.github.damontecres.wholphin.ui.tryRequestFocus
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.UUID
import javax.inject.Inject

/*
 * The Movies and Shows pages (menu A, 23-Dec): the tabs they had, and after the first two of them Collections, Favorites and
 * Journeys, which used to be entries of the side menu. Those three show the pages the entries opened.
 */

@HiltViewModel
class JellytipRoomViewModel
    @Inject
    constructor(
        navDrawerService: NavDrawerService,
        private val journeys: JellytipJourneysV1Service,
        private val api: JellytipApi,
        private val backdropService: BackdropService,
    ) : ViewModel() {
        val drawer = navDrawerService.state

        fun user(): String = api.currentUserKey()

        /** Ask the server what it has for this person, at most every few minutes while there is nothing to show. */
        fun ask(tabs: List<Tab>) {
            val user = user()
            tabs.filter { JellytipRoomStock.due(user, it, SystemClock.elapsedRealtime()) }.forEach { tab ->
                viewModelScope.launchIO {
                    // Both note their answer in JellytipRoomStock
                    when (tab) {
                        Tab.COLLECTIONS -> loadSections()
                        Tab.JOURNEYS -> journeys.home()
                        Tab.FAVORITES -> Unit
                    }
                }
            }
        }

        fun clearBackdrop() {
            viewModelScope.launchIO { backdropService.clearBackdrop() }
        }
    }

/**
 * A film or show library's page. [own] are its tabs of today: their position in the list is what [TabViewModel] remembers, so it must
 * not change. [showTabs] false hides the strip (a page scrolled down its rows).
 */
@Composable
fun JellytipRoomPage(
    preferences: UserPreferences,
    libraryId: UUID,
    own: List<TabDetails>,
    onShows: Boolean,
    showTabs: Boolean,
    onShowTabs: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: TabViewModel =
        hiltViewModel<TabViewModel, TabViewModel.Factory>(
            key = "$libraryId-${own.size}",
            creationCallback = { it.create(libraryId.toString(), own.size) },
        ),
    room: JellytipRoomViewModel = hiltViewModel(),
    collections: @Composable () -> Unit = { JellytipCollectionsHubPage(onShows = onShows, underTabs = true) },
    ownContent: @Composable (Int, TabDetails) -> Unit,
) {
    val saved by viewModel.state.collectAsState()
    val isShowClock by viewModel.isShowClock.collectAsState(true)
    val drawer by room.drawer.collectAsState()
    val known by JellytipRoomStock.known.collectAsState()
    val tabs = remember(drawer.items, libraryId) { JellytipRooms.tabs(drawer.items, libraryId) }
    LaunchedEffect(tabs) { room.ask(tabs) }
    RoomTabs(
        own = own,
        saved = saved,
        extras = tabs.filter { JellytipRoomStock.shown(known, room.user(), it) },
        isShowClock = isShowClock,
        showTabs = showTabs,
        onOwn = {
            onShowTabs(true)
            viewModel.updateSelectedTabIndex(it)
        },
        onExtra = { onShowTabs(true) },
        modifier = modifier,
        extraContent = { tab ->
            // Each time the tab comes on screen, after Back from a film too: that film's picture must not stay behind it
            LaunchedEffect(tab) { room.clearBackdrop() }
            when (tab) {
                Tab.COLLECTIONS -> collections()
                Tab.FAVORITES ->
                    JellytipWatchlistPage(preferences = preferences, onFocusRow = { onShowTabs(it < 1) }) {
                        FavoritesPage(preferences = preferences)
                    }
                Tab.JOURNEYS -> JellytipJourneysV1Page(underTabs = true)
            }
        },
        ownContent = ownContent,
    )
}

/**
 * The strip and the open tab (pure: the tests and shots draw it with fixtures). [saved] = the open tab of [own]. The open one of the
 * other three is kept with the page (Back from a film comes back to it) but not between visits: Movies always opens on films. A tab
 * may join late; it never goes while the page is up, so nobody loses the one they are on.
 */
@Composable
internal fun RoomTabs(
    own: List<TabDetails>,
    saved: Int,
    extras: List<Tab>,
    isShowClock: Boolean,
    showTabs: Boolean,
    onOwn: (Int) -> Unit,
    onExtra: (Tab) -> Unit,
    extraContent: @Composable (Tab) -> Unit,
    modifier: Modifier = Modifier,
    ownContent: @Composable (Int, TabDetails) -> Unit,
) {
    var openName by rememberSaveable { mutableStateOf<String?>(null) }
    val open = openName?.let { n -> Tab.entries.firstOrNull { it.name == n } }
    val details = remember { Tab.entries.associateWith { TabDetails(it.label) } }
    // Grows only: a plain set, read in the same composition that adds to it
    val seen = remember { HashSet<Tab>() }
    seen += extras
    open?.let { seen += it }
    val slots = own.indices.take(OWN_FIRST).map { Slot(own = it) } + Tab.entries.filter { it in seen }.map { Slot(extra = it) } + own.indices.drop(OWN_FIRST).map { Slot(own = it) }
    val selected = slots.indexOfFirst { if (open != null) it.extra == open else it.own == saved }
    val content = remember { FocusRequester() }
    val inContent = remember { booleanArrayOf(false) }
    // Left from a first card opens the menu: a strip scrolled along has tabs further left than the card, and they would take it
    val goingLeft = remember { booleanArrayOf(false) }
    TabbedPage(
        selectedTabIndex = if (selected >= 0) selected else UNSET,
        tabs = slots.map { s -> s.own?.let { own[it] } ?: details.getValue(s.extra!!) },
        tabKey = { slots[it].toString() },
        tabsCanFocus = { !goingLeft[0] },
        updateSelectedTabIndex = { i ->
            val slot = slots[i]
            if (slot.extra != null) {
                openName = slot.extra.name
                onExtra(slot.extra)
            } else if (slot.own != null) {
                openName = null
                onOwn(slot.own)
            }
        },
        isShowClock = isShowClock,
        modifier = modifier.returnsToFocus(content) { inContent[0] },
        showTabs = showTabs,
        // The first tab's label (+16 dp of its own) lands on the 96 dp left line
        tabsStartPadding = JellytipLayout.PageStart - 16.dp,
        clockRoom = CLOCK_ROOM,
    ) { i, tab ->
        val slot = slots[i]
        Box(
            Modifier
                .focusRequester(content)
                .onFocusChanged {
                    inContent[0] = it.hasFocus
                    if (!it.hasFocus) goingLeft[0] = false
                }.onPreviewKeyEvent {
                    goingLeft[0] = it.key == Key.DirectionLeft && it.type == KeyEventType.KeyDown
                    false
                },
        ) {
            if (slot.extra != null) extraContent(slot.extra) else ownContent(slot.own!!, tab)
        }
    }
}

/** Recommended and Library come first, then the three new tabs, then the rest. */
private const val OWN_FIRST = 2

/** The page ends 16 dp from the screen's edge, the clock starts about 110 dp from it at its widest: all seven tabs fit beside it. */
private val CLOCK_ROOM = 132.dp

private data class Slot(
    val own: Int? = null,
    val extra: Tab? = null,
)

private val Tab.label: Int
    get() =
        when (this) {
            Tab.COLLECTIONS -> R.string.jellytip_collections
            Tab.FAVORITES -> R.string.jellytip_my_list
            Tab.JOURNEYS -> R.string.jellytip_journeys
        }

/**
 * Right from the side menu comes back to the part of the page he left, not to the tabs above it (each part then finds its own card).
 * A part that keeps no card of its own is entered as the page alone would be ([content]). Unlike focusRestorer this forgets when the
 * page is built again: after Back from a film the page picks its own card.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun Modifier.returnsToFocus(
    content: FocusRequester,
    inContent: () -> Boolean,
): Modifier {
    val here = remember { FocusRequester() }
    val left = remember { Left() }
    return this
        .focusProperties {
            onExit = {
                left.saved = here.saveFocusedChild()
                left.inContent = inContent()
            }
            onEnter = {
                val was = left.copy()
                left.saved = false
                left.inContent = false
                val back = was.saved && here.restoreFocusedChild()
                if (!back && was.inContent) content.tryRequestFocus()
            }
        }.focusRequester(here)
        .focusGroup()
}

private data class Left(
    var saved: Boolean = false,
    var inContent: Boolean = false,
)
