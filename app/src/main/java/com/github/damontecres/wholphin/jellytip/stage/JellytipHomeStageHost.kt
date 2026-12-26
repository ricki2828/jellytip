package com.github.damontecres.wholphin.jellytip.stage

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.data.model.HomeRowConfig
import com.github.damontecres.wholphin.jellytip.JellytipApi
import com.github.damontecres.wholphin.jellytip.JellytipLayout
import com.github.damontecres.wholphin.jellytip.cards.JellytipTitleOpen
import com.github.damontecres.wholphin.jellytip.debug.JellytipTrace
import com.github.damontecres.wholphin.jellytip.home.JellytipHomeViewModel
import com.github.damontecres.wholphin.jellytip.home.JellytipTrailerControl
import com.github.damontecres.wholphin.jellytip.household.HouseholdSeen
import com.github.damontecres.wholphin.jellytip.iptv.IptvContinueRules
import com.github.damontecres.wholphin.jellytip.iptv.IptvFilmStart
import com.github.damontecres.wholphin.jellytip.iptv.IptvMyList
import com.github.damontecres.wholphin.jellytip.iptv.IptvResume
import com.github.damontecres.wholphin.jellytip.iptv.JellytipIptvVodViewModel
import com.github.damontecres.wholphin.jellytip.iptv.JellytipResumeMenu
import com.github.damontecres.wholphin.jellytip.iptv.ResumeTile
import com.github.damontecres.wholphin.jellytip.iptv.rememberIptvResume
import com.github.damontecres.wholphin.jellytip.iptv.resumeShownIptv
import com.github.damontecres.wholphin.jellytip.iptv.resumeTiles
import com.github.damontecres.wholphin.jellytip.specials.JellytipDoubleBill
import com.github.damontecres.wholphin.ui.data.RowColumn
import com.github.damontecres.wholphin.ui.nav.Destination
import com.github.damontecres.wholphin.jellytip.iptv.JellytipIptvResumeStore
import com.github.damontecres.wholphin.jellytip.rememberIsJellytipAdmin
import com.github.damontecres.wholphin.ui.tryRequestFocus
import com.github.damontecres.wholphin.util.HomeRowLoadingState
import com.github.damontecres.wholphin.ui.playback.playable
import kotlinx.coroutines.delay
import java.time.ZoneId

/**
 * The full-screen stage takes the whole height of the TV from where Home's header starts, and no room there: the header and the
 * rows under it stay where they are.
 */
internal fun Modifier.homeStagePlace(height: Dp): Modifier =
    layout { measurable, constraints ->
        val p = measurable.measure(Constraints.fixed(constraints.maxWidth, height.roundToPx()))
        layout(0, 0) { p.place(0, 0) }
    }

/** Home's full-screen stage with the app behind it: the pick, whose Home this is and everything this person has started. */
@Composable
internal fun JellytipHomeStageHost(
    pick: JellytipStagePick,
    text: StageModel,
    homeRows: List<HomeRowLoadingState>,
    homeVm: JellytipHomeViewModel,
    /** The library pick is in My list. */
    myListOn: Boolean?,
    onToggleMyList: ((BaseItem, Boolean) -> Unit)?,
    /** Plays at the title's own place. */
    onPlayItem: (BaseItem) -> Unit,
    onOpenItem: (BaseItem) -> Unit,
    /** The Continue Watching row's own menu for a title of it. */
    onLongClickRowItem: (RowColumn, BaseItem) -> Unit,
    backRequester: FocusRequester,
    playRequester: FocusRequester,
    lastButton: String,
    onButtonFocused: (String) -> Unit,
    mayFocus: () -> Boolean,
    rowsDown: () -> FocusRequester,
    modifier: Modifier = Modifier,
    iptvVm: JellytipIptvVodViewModel = hiltViewModel(),
) {
    val ctx = LocalContext.current
    val item = pick.item
    val iptv = pick.iptv

    // The Continue Watching row's own titles and rules: the panel and the row say the same
    val rowIndex =
        homeRows.indexOfFirst { r ->
            (r as? HomeRowLoadingState.Success)?.rowType.let { it is HomeRowConfig.ContinueWatching || it is HomeRowConfig.ContinueWatchingCombined }
        }
    val library = (homeRows.getOrNull(rowIndex) as? HomeRowLoadingState.Success)?.items.orEmpty()
    // "Nothing in progress" only when both lists have answered: a row that failed says nothing about this person
    val iptvKnown by JellytipIptvResumeStore.known.collectAsState()
    val counted = iptvKnown && homeRows.none { it is HomeRowLoadingState.Loading || it is HomeRowLoadingState.Pending } && (rowIndex >= 0 || homeRows.none { it is HomeRowLoadingState.Error })
    val resume = rememberIptvResume(continueRow = true, nextUpRow = false)
    val hides by IptvContinueRules.hides.collectAsState()
    val user = JellytipApi.shared?.currentUserKey().orEmpty()
    val tiles =
        remember(library, resume, hides, user) {
            HomeStageRules.inProgress(resumeTiles(library, resumeShownIptv(library, resume) { IptvContinueRules.hiddenAt(ctx, user, it) }))
        }
    val nowMs by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(30_000)
            value = System.currentTimeMillis()
        }
    }
    val zone = remember { ZoneId.systemDefault() }
    val byKey = remember(tiles) { tiles.associateBy { HomeStageRules.entry(it, 0L, zone).key } }
    // The panel keeps an entry that is gone while the remote is on it: it still opens
    val known = remember(user) { HashMap<String, ResumeTile>() }
    known.putAll(byKey)
    val entries = remember(tiles, nowMs) { tiles.map { HomeStageRules.entry(it, nowMs, zone) }.distinctBy { it.key } }
    val pictures =
        remember(tiles) {
            known.mapValues { (_, t) ->
                when (t) {
                    is ResumeTile.Lib -> homeVm.backdropUrl(t.item)
                    is ResumeTile.Iptv -> t.r.backdrop ?: t.r.poster
                }
            }
        }
    val admin by rememberIsJellytipAdmin()
    val seen by produceState<HouseholdSeen?>(null, user, pick.key, admin) { value = homeVm.seen() }

    val openDetails = {
        JellytipTrailerControl.stop()
        JellytipDoubleBill.pair = null
        JellytipDoubleBill.then = null
        JellytipTrace.focus("stage details ${item?.name ?: iptv?.title}")
        if (item != null) {
            homeVm.navigationManager.navigateTo(item.destination(), "stage info")
        } else if (iptv != null) {
            homeVm.navigationManager.navigateTo(JellytipTitleOpen.detailsFor(iptv), "stage info (iptv)")
        }
    }
    var menuFor by remember { mutableStateOf<IptvResume?>(null) }
    menuFor?.let { r ->
        // Its entry goes: focus steps to Play first, never to nowhere
        JellytipResumeMenu(r, iptvVm, onClose = { menuFor = null }, onGone = { playRequester.tryRequestFocus("stage entry gone") })
    }

    JellytipHomeStage(
        model =
            HomeStageModel(
                pick = text,
                seen = HomeStageRules.seenLine(seen, homeVm.personId, homeVm.personName, pick),
                playLabel = if (item != null) JellytipStageRules.playLabel(item.type.playable, item.resumeMs) else "Play",
                myListOn = if (item != null) myListOn.takeIf { onToggleMyList != null } else iptv?.let { IptvMyList.isOn(it) },
                // OK = sound for the muted trailer behind the text. Found once for the pick, it stays
                hasTrailer = item != null && JellytipTrailerControl.stageHasTrailer(item.id),
                person = homeVm.personName,
                entries = entries.takeIf { counted || it.isNotEmpty() },
                counted = counted,
                pictures = pictures,
            ),
        actions =
            HomeStageActions(
                onPlay = {
                    if (item == null) {
                        // Internet TV only: its details page, as the old pick card did
                        openDetails()
                    } else {
                        // Plays (resumes) a film; a series opens its page
                        JellytipTrailerControl.stop()
                        JellytipDoubleBill.pair = null
                        JellytipDoubleBill.then = null
                        JellytipTrace.focus("stage play ${item.name}")
                        if (item.type.playable) onPlayItem(item) else onOpenItem(item)
                    }
                },
                onDetails = openDetails,
                onMyList = {
                    if (item != null) {
                        onToggleMyList?.invoke(item, !(myListOn ?: item.favorite))
                    } else if (iptv != null) {
                        IptvMyList.toggle(iptv.id, !IptvMyList.isOn(iptv)) { }
                    }
                },
                onMore = {
                    JellytipTrailerControl.stop()
                    homeVm.navigationManager.navigateTo(Destination.JellytipTonight, "stage more picks")
                },
                onTrailer = { item?.let { JellytipTrailerControl.heroTrailerOk(it.id) } },
                onMovieNight = {
                    JellytipTrailerControl.stop()
                    homeVm.navigationManager.navigateTo(Destination.JellytipMovieNight, "stage movie night")
                },
                onSwitch = { homeVm.switchProfile() },
                onEntry = { key ->
                    JellytipTrace.focus("stage continue $key")
                    when (val t = known[key]) {
                        is ResumeTile.Lib -> onPlayItem(t.item)
                        is ResumeTile.Iptv -> {
                            JellytipTrailerControl.stop()
                            iptvVm.openResume(t.r) { IptvFilmStart.sayUnreadable(ctx) }
                        }
                        null -> Unit
                    }
                },
                onEntryLong = { key ->
                    when (val t = known[key]) {
                        // Gone from the row: the menu without a place in it
                        is ResumeTile.Lib -> onLongClickRowItem(if (key in byKey) RowColumn(rowIndex, t.index) else RowColumn(-1, -1), t.item)
                        is ResumeTile.Iptv -> menuFor = t.r
                        null -> Unit
                    }
                },
            ),
        backRequester = backRequester,
        playRequester = playRequester,
        lastButton = lastButton,
        onButtonFocused = onButtonFocused,
        mayFocus = mayFocus,
        rowsDown = rowsDown,
        // The header starts on the rows' box: its 8 dp more is the page's left line
        start = JellytipLayout.RowInset,
        end = JellytipLayout.PageEnd,
        modifier = modifier,
    )
}
