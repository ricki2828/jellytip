package com.github.damontecres.wholphin.jellytip.iptv

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import com.github.damontecres.wholphin.jellytip.JellytipSurfaceFocus
import com.github.damontecres.wholphin.jellytip.home.JellytipPalette
import com.github.damontecres.wholphin.jellytip.jellytipRowBleed
import com.github.damontecres.wholphin.jellytip.jellytipRowPadding
import com.github.damontecres.wholphin.jellytip.jellytipTileBorder
import com.github.damontecres.wholphin.jellytip.kids.JellytipKids
import com.github.damontecres.wholphin.jellytip.kids.KidsRules
import com.github.damontecres.wholphin.jellytip.tonighttl.JellytipTonightTimelineRules
import com.github.damontecres.wholphin.ui.cards.ItemRowTitle
import com.github.damontecres.wholphin.ui.nav.Destination
import com.github.damontecres.wholphin.ui.tryRequestFocus
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.time.ZoneId

/*
 * Home's one Sport row (~/ai/plans/jellytip-sport-board.md): it stands where "Your reminders", "Live sport on now" and
 * "Coming up in sport" did. Yours first, then what is on, then what is next; the server's order.
 */

private const val ALL_KEY = "all-sport"

/** Home's sport: null = today's rows (an older server, no live TV, kids); true = the Sport row; false = the board has no games. */
internal fun homeSport(
    s: SportBoardState,
    seen: Boolean,
): Boolean? =
    when (s.mode) {
        SportBoardMode.Legacy -> null
        // It worked last time: wait for it rather than draw the old rows and swap them a moment later
        SportBoardMode.Unknown -> if (seen) false else null
        // The first ask failed: the old rows, which have their own answers
        SportBoardMode.Board -> s.board?.let { it.row.isNotEmpty() }
    }

/** Polls the board while Home is resumed; see [homeSport]. Recomposes the caller only when the answer to that changes. */
@Composable
fun rememberHomeSportBoard(viewModel: JellytipSportBoardViewModel = hiltViewModel()): Boolean? {
    val hasIptv = JellytipIptvState.rememberHasIptv()
    val rules by JellytipKids.rulesFlow.collectAsState()
    val on = hasIptv && rules != KidsRules.Kids
    val owner = remember { Any() }
    LifecycleResumeEffect(on) {
        if (on) viewModel.store.resume(owner, full = false)
        onPauseOrDispose { viewModel.store.pause(owner) }
    }
    val flow = remember(viewModel) { viewModel.store.state.map { homeSport(it, viewModel.store.seen()) }.distinctUntilChanged() }
    val sport by flow.collectAsState(homeSport(viewModel.store.state.value, viewModel.store.seen()))
    return if (on) sport else null
}

@Composable
fun JellytipSportBoardRow(
    onFocus: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: JellytipSportBoardViewModel = hiltViewModel(),
) {
    val state by viewModel.store.state.collectAsState()
    val now = rememberBoardNow()
    val muted = rememberSportMuted()
    val reminderList by viewModel.reminders.items.collectAsState()
    val context = LocalContext.current
    var sheet by remember { mutableStateOf<BoardGame?>(null) }
    val board = state.board
    val age = board?.let { SportBoardRules.age(it, state.receivedAtMs, now * 1000) } ?: 0L
    val next =
        remember(board, now, muted) {
            board?.let { b -> SportBoardRules.row(b, now, age) { !it.star && muted.mutes(it.league, it.sportName) } }.orEmpty()
        }
    SportBoardRowContent(
        next = next,
        anywhere = board?.byKey.orEmpty(),
        left = { SportBoardRules.left(it, board, now) },
        now = now,
        zone = ZoneId.systemDefault(),
        freshness = board?.let { SportBoardRules.freshness(SportBoardRules.liveCount(it, now), age) },
        release = rememberBoardRelease(state.receivedAtMs),
        reminderOn = { SportBoardRules.reminderId(it, reminderList) != null },
        onOpen = { g, pos ->
            JellytipSportEvents.logFid(SportEventRules.OPENED, g.fid, SportEventRules.HOME_ROW, pos)
            if (SportBoardRules.act(g, nowSec()) == BoardAct.Watch) viewModel.watch(g, SportEventRules.HOME_ROW) else sheet = g
        },
        onMenu = { sheet = it },
        onAll = { viewModel.navigationManager.navigateTo(Destination.JellytipUpcomingSport, "home all sport") },
        onFocus = onFocus,
        modifier = modifier,
    )
    sheet?.let { g -> SportGameSheet(board?.byKey?.get(g.key) ?: g.copy(gone = SportBoardRules.left(g, board, now)), SportEventRules.HOME_ROW, onDismiss = { sheet = null }, viewModel) }
    SportEventsFlushOnLeave()
}

/** The row from plain values. It holds still while focus is in it ([SportBoardRules.hold]) and takes the new order after. */
@Composable
internal fun SportBoardRowContent(
    next: List<BoardGame>,
    anywhere: Map<String, BoardGame>,
    /** A held game that is in no list now has really left ([SportBoardRules.left]). */
    left: (BoardGame) -> Boolean,
    now: Long,
    zone: ZoneId,
    freshness: String?,
    release: Int,
    reminderOn: (BoardGame) -> Boolean,
    onOpen: (BoardGame, Int) -> Unit,
    onMenu: (BoardGame) -> Unit,
    onAll: () -> Unit,
    onFocus: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val requesters = remember { HashMap<String, FocusRequester>() }

    fun requester(key: String) = requesters.getOrPut(key) { FocusRequester() }
    var shown by remember { mutableStateOf(next) }
    var rowFocused by remember { mutableStateOf(false) }
    var lastKey by rememberSaveable { mutableStateOf<String?>(null) }
    val released = remember { intArrayOf(release) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    // Back on Home after the list changed: the saved scroll may not have the saved game composed, and focus is asked for by key
    LaunchedEffect(Unit) {
        val at = shown.indexOfFirst { it.key == lastKey }
        if (at >= 0 && listState.layoutInfo.visibleItemsInfo.none { it.key == lastKey }) listState.scrollToItem(at)
    }
    LaunchedEffect(next, anywhere, rowFocused, release) {
        val back = release != released[0]
        released[0] = release
        val key = lastKey
        if (!rowFocused || !back) {
            shown = SportBoardRules.hold(shown, next, rowFocused, anywhere, left)
            return@LaunchedEffect
        }
        // Nobody was looking: the new order now. Focus stays on the game, or goes to its nearest neighbour when it is gone
        val nextKeys = next.map { it.key }
        val to =
            when {
                key == null || key == ALL_KEY || key in nextKeys -> key
                else -> JellytipTonightTimelineRules.neighbour(shown.map { it.key }, key, nextKeys) ?: ALL_KEY
            }
        val at = if (to == ALL_KEY) next.size else nextKeys.indexOf(to)
        // Scrolled in the same pass, so the focused card is never out of the list between the two orders
        if (at >= 0) listState.requestScrollToItem((at - 1).coerceAtLeast(0))
        shown = next
        // Own scope: this effect restarts when the focus moves
        if (to != null) {
            scope.launch {
                // Two frames: the new order is composed in the first and laid out by the second
                repeat(2) { withFrameNanos { } }
                repeat(3) {
                    if (at >= 0 && listState.layoutInfo.visibleItemsInfo.none { it.key == to }) listState.scrollToItem((at - 1).coerceAtLeast(0))
                    if (requester(to).tryRequestFocus()) return@launch
                    withFrameNanos { }
                }
            }
        }
    }
    // The row has photos: every card has the place for one
    val photos = rememberOnce(shown.any { it.art != null })
    val restore = lastKey?.takeIf { k -> k == ALL_KEY || shown.any { it.key == k } } ?: shown.firstOrNull()?.key ?: ALL_KEY
    Column {
        ItemRowTitle("Sport", freshness)
        if (freshness == null) Spacer(Modifier.height(8.dp))
        LazyRow(
            state = listState,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = jellytipRowPadding(8.dp, 8.dp),
            modifier =
                modifier
                    .jellytipRowBleed()
                    .fillMaxWidth()
                    .onFocusChanged { rowFocused = it.hasFocus }
                    .focusRestorer(requester(restore))
                    .focusGroup()
                    .testTag("sport-row"),
        ) {
            itemsIndexed(shown, key = { _, g -> g.key }) { i, g ->
                SportBoardCard(
                    g,
                    now,
                    zone,
                    reminder = reminderOn(g),
                    photos = photos,
                    onClick = { onOpen(g, i + 1) },
                    onLongClick = { onMenu(g) },
                    modifier =
                        Modifier
                            .focusRequester(requester(g.key))
                            .onFocusChanged {
                                if (it.isFocused) {
                                    lastKey = g.key
                                    onFocus()
                                }
                            }.sportShownFid(g.fid, SportEventRules.HOME_ROW, i + 1)
                            .testTag("sport-card-${g.key}"),
                )
            }
            item(key = ALL_KEY) {
                AllSportCard(
                    onClick = onAll,
                    height = cardHeight(photos),
                    modifier =
                        Modifier
                            .focusRequester(requester(ALL_KEY))
                            .onFocusChanged {
                                if (it.isFocused) {
                                    lastKey = ALL_KEY
                                    onFocus()
                                }
                            }.testTag(ALL_KEY),
                )
            }
        }
    }
}

private val CARD_W = 232.dp
private val CARD_H = 140.dp
private val PHOTO_H = 64.dp

private fun cardHeight(photos: Boolean) = if (photos) 168.dp else CARD_H

/** The small dark ground that keeps a label readable on any photo. */
private val OnPhoto = Modifier.background(Color(0xFF0F0F14).copy(alpha = 0.8f), RoundedCornerShape(50)).padding(horizontal = 8.dp, vertical = 2.dp)

@Composable
private fun cardColours() =
    ClickableSurfaceDefaults.colors(
        containerColor = BoardColours.Card,
        focusedContainerColor = BoardColours.Card,
        pressedContainerColor = BoardColours.Card,
        contentColor = JellytipPalette.Vanilla,
        focusedContentColor = JellytipPalette.Vanilla,
        pressedContentColor = JellytipPalette.Vanilla,
    )

@Composable
private fun SportBoardCard(
    g: BoardGame,
    now: Long,
    zone: ZoneId,
    reminder: Boolean,
    photos: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(11.dp)
    val on = SportBoardRules.isOn(g, now)
    Surface(
        onClick = onClick,
        onLongClick = onLongClick,
        shape = ClickableSurfaceDefaults.shape(shape),
        scale = JellytipSurfaceFocus.scale(row = true),
        colors = cardColours(),
        border = jellytipTileBorder(shape, rest = Border(BorderStroke(1.dp, BoardColours.Line), shape = shape)),
        modifier = modifier.size(CARD_W, cardHeight(photos)),
    ) {
        Box(if (on) Modifier.fillMaxSize().background(BoardColours.Live) else Modifier.fillMaxSize()) {
            if (photos) {
                Box(Modifier.fillMaxWidth().height(PHOTO_H)) {
                    BoardPhoto(g.art, Modifier.fillMaxSize()) { Box(Modifier.padding(top = 26.dp)) { NoPhotoSign() } } // below the labels
                    Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        BoardTag(SportBoardRules.tag(g, now, zone), live = on && SportBoardRules.isSure(g), modifier = OnPhoto)
                        Spacer(Modifier.weight(1f))
                        if (g.star) BoardText("★ Yours", 12, color = BoardColours.Gold, weight = FontWeight.SemiBold, modifier = OnPhoto)
                    }
                }
            }
            Column(Modifier.fillMaxSize().padding(top = if (photos) PHOTO_H else 0.dp).padding(horizontal = 13.dp, vertical = if (photos) 9.dp else 11.dp)) {
                if (!photos) {
                    Row(Modifier.height(17.dp), verticalAlignment = Alignment.CenterVertically) {
                        BoardTag(SportBoardRules.tag(g, now, zone), live = on && SportBoardRules.isSure(g))
                        Spacer(Modifier.weight(1f))
                        if (g.star) BoardText("★ Yours", 12, color = BoardColours.Gold, weight = FontWeight.SemiBold)
                    }
                    Spacer(Modifier.height(9.dp))
                }
                val sides = SportBoardRules.sides(g)
                if (sides != null) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(sides.first, sides.second).forEach { t ->
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                                BoardCrest(t, 22.dp)
                                BoardText(SportBoardRules.teamLabel(t, g.leagueKey), 16, weight = FontWeight.SemiBold)
                            }
                        }
                    }
                } else {
                    BoardText(g.title, 16, weight = FontWeight.SemiBold, maxLines = 2)
                }
                Spacer(Modifier.weight(1f))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BoardText(SportBoardRules.meta(g), 12, color = BoardColours.Muted, modifier = Modifier.weight(1f))
                    if (reminder && !on) BoardText("Reminder on", 12, color = BoardColours.Gold)
                }
            }
            if (on && g.stop > g.start) {
                val part = ((now - g.start).toFloat() / (g.stop - g.start)).coerceIn(0.02f, 1f)
                Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(part).height(3.dp).background(JellytipPalette.Jelly))
            }
        }
    }
}

@Composable
private fun AllSportCard(
    onClick: () -> Unit,
    height: Dp,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(11.dp)
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(shape),
        scale = JellytipSurfaceFocus.scale(row = true),
        colors = cardColours(),
        border = jellytipTileBorder(shape, rest = Border(BorderStroke(1.dp, BoardColours.Line), shape = shape)),
        modifier = modifier.width(140.dp).height(height),
    ) {
        Box(Modifier.fillMaxSize().background(Color.Transparent), contentAlignment = Alignment.Center) {
            BoardText("All sport ›", 16, weight = FontWeight.SemiBold)
        }
    }
}
