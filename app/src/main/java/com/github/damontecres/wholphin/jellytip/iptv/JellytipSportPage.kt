package com.github.damontecres.wholphin.jellytip.iptv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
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
import com.github.damontecres.wholphin.jellytip.JellytipLayout
import com.github.damontecres.wholphin.jellytip.JellytipSkeletonList
import com.github.damontecres.wholphin.jellytip.JellytipSurfaceFocus
import com.github.damontecres.wholphin.jellytip.home.JellytipPalette
import com.github.damontecres.wholphin.jellytip.jellytipTileBorder
import com.github.damontecres.wholphin.jellytip.tonighttl.JellytipTonightTimelineRules
import com.github.damontecres.wholphin.ui.nav.Destination
import com.github.damontecres.wholphin.ui.tryRequestFocus
import kotlinx.coroutines.launch
import java.time.ZoneId

/*
 * The one Sport page (~/ai/plans/jellytip-sport-board.md): Live now, Later today, This week, Replays. It takes Game Centre's
 * place when the server has a board; an older server (404) keeps Game Centre exactly as it is.
 *
 * Remote: OK on a game that is on = watch; on a later one = its sheet; Right = its button (Remind me toggles in place, More
 * opens the sheet); hold OK = the sheet. OK on a folded league opens its full list, Back closes it.
 */

/** What [com.github.damontecres.wholphin.ui.nav.Destination.JellytipUpcomingSport] shows. */
@Composable
fun JellytipSportPage(
    modifier: Modifier = Modifier,
    viewModel: JellytipSportBoardViewModel = hiltViewModel(),
) {
    val state by viewModel.store.state.collectAsState()
    val owner = remember { Any() }
    LifecycleResumeEffect(Unit) {
        viewModel.store.resume(owner, full = true)
        onPauseOrDispose { viewModel.store.pause(owner) }
    }
    if (state.mode == SportBoardMode.Legacy) {
        LaunchedEffect(Unit) { SportBoardLink.take() }
        JellytipGameCentrePage(modifier = modifier)
        return
    }
    val context = LocalContext.current
    val say = remember(context) { toaster(context) }
    val now = rememberBoardNow()
    val zone = ZoneId.systemDefault()
    val muted = rememberSportMuted()
    val reminderList by viewModel.reminders.items.collectAsState()
    LaunchedEffect(Unit) { viewModel.reminders.start() }
    var sheet by remember { mutableStateOf<BoardGame?>(null) }
    // A Home answer alone has no sections yet: that is still loading, not an empty page
    val board = state.board?.takeIf { it.sections != null }
    // The sections can be older than the row (Home's answers bring the row only): the page says their age
    val age = board?.let { SportBoardRules.age(it, state.fullAtMs, now * 1000) } ?: 0L
    val hidden: (BoardGame) -> Boolean = { !it.star && muted.mutes(it.league, it.sportName) }
    val sections = remember(board, now, muted) { board?.let { SportBoardRules.page(it, now, age, hidden) } }
    val open = state.open
    val openSections =
        remember(open, board, now, muted) {
            open?.let { o ->
                SportBoardRules.openGames(o, board, now, age, hidden)?.let { games -> listOf(BoardPageSection(o.section, games.map { BoardLine.Game(it) }, games.size)) }
            }
        }
    val anywhere = remember(board, open?.games) { board?.byKey.orEmpty() + open?.games.orEmpty().associateBy { it.key } }
    // The launcher card and a reminder without a stream name the game to open
    val link = remember { SportBoardLink.take() }
    LaunchedEffect(board != null) {
        if (board == null || link == null || viewModel.linkDone) return@LaunchedEffect
        viewModel.linkDone = true
        val g = viewModel.store.findFid(link)
        if (g != null) sheet = g else say("That game is no longer listed.")
    }
    val openSheet: (BoardGame) -> Unit = { g ->
        JellytipSportEvents.logFid(SportEventRules.OPENED, g.fid, SportEventRules.GAMECENTRE)
        sheet = g
    }
    val release = rememberBoardRelease(state.receivedAtMs)
    // An opened league and the page are two lists, each with its own focus and held order
    androidx.compose.runtime.key(open?.let { "${it.section.key}:${it.key}" }) {
        SportPageContent(
            sections = if (open != null) openSections else sections,
            anywhere = anywhere,
            left = { SportBoardRules.left(it, board, now) },
            now = now,
            zone = zone,
            title = open?.let { if (it.key == BOARD_REST) "More replays" else "${it.label}: ${SportBoardRules.sectionTitle(it.section, now, zone).lowercase()}" } ?: "Sport",
            freshness = board?.let { SportBoardRules.freshness(SportBoardRules.liveCount(it, now), age) },
            partial = board?.partial == true,
            emptyLive = board?.takeIf { open == null }?.let { SportBoardRules.emptyText(BoardSectionId.Live, it, now, zone) },
            failed = if (open != null) open.failed else board == null && state.failed,
            chips = open == null,
            release = release,
            startKey = if (open == null) viewModel.lastKey else null,
            reminderOn = { SportBoardRules.reminderId(it, reminderList) != null },
            onLine = { if (open == null) viewModel.lastKey = it },
            onGame = { g -> if (SportBoardRules.act(g, nowSec()) == BoardAct.Watch) viewModel.watch(g, SportEventRules.GAMECENTRE) else openSheet(g) },
            onSheet = openSheet,
            onRemind = { g -> viewModel.remind(g, SportEventRules.GAMECENTRE, say) },
            onShow = { viewModel.store.open(it) },
            onReminders = { viewModel.navigationManager.navigateTo(Destination.JellytipRemindersPage, "sport page reminders") },
            onRetry = { viewModel.store.retry() },
            onBack = { viewModel.store.closeOpen() },
            modifier = modifier,
        )
    }
    BackHandler(enabled = open != null) { viewModel.store.closeOpen() }
    sheet?.let { g -> SportGameSheet(anywhere[g.key] ?: g.copy(gone = SportBoardRules.left(g, board, now)), SportEventRules.GAMECENTRE, onDismiss = { sheet = null }, viewModel) }
    SportEventsFlushOnLeave()
}

private val ROW_W = 600.dp
private val ROW_H = 58.dp
private val SIDE_W = 112.dp
private val PHOTO_W = 92.dp

/** The page from plain values. The order holds still under the focus ([SportBoardRules.holdPage]). [sections] null = loading. */
@Composable
internal fun SportPageContent(
    sections: List<BoardPageSection>?,
    anywhere: Map<String, BoardGame>,
    /** A held game that is in no list now has really left ([SportBoardRules.left]). */
    left: (BoardGame) -> Boolean,
    now: Long,
    zone: ZoneId,
    title: String,
    freshness: String?,
    partial: Boolean,
    /** Said under "Live now" when nothing is on. */
    emptyLive: String?,
    failed: Boolean,
    /** The section buttons and the reminders link (not in an opened league). */
    chips: Boolean,
    release: Int,
    /** The line to focus on arrival, when it is still there. */
    startKey: String?,
    reminderOn: (BoardGame) -> Boolean,
    onLine: (String) -> Unit,
    onGame: (BoardGame) -> Unit,
    onSheet: (BoardGame) -> Unit,
    onRemind: (BoardGame) -> Unit,
    onShow: (BoardLine.Group) -> Unit,
    onReminders: () -> Unit,
    onRetry: () -> Unit,
    /** Out of an opened league (its button when the league has no games left: something must hold the focus). */
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val requesters = remember { HashMap<String, FocusRequester>() }

    fun requester(key: String) = requesters.getOrPut(key) { FocusRequester() }
    var shown by remember { mutableStateOf(sections) }
    var listFocused by remember { mutableStateOf(false) }
    var focusedKey by remember { mutableStateOf(startKey) }
    var sideFocused by remember { mutableStateOf(false) }
    var section by remember { mutableStateOf(BoardSectionId.Live) }
    val released = remember { intArrayOf(release) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    /** Where a line stands in the lazy list: every drawn section has a heading, and an empty Live section one line of text. */
    fun indexOf(
        list: List<BoardPageSection>,
        key: String,
    ): Int {
        var i = 0
        for (s in list) {
            if (s.lines.isEmpty() && !(s.id == BoardSectionId.Live && emptyLive != null)) continue
            i++
            if (s.lines.isEmpty()) i++
            s.lines.forEach {
                if (it.key == key) return i
                i++
            }
        }
        return -1
    }

    suspend fun focusLine(key: String): Boolean {
        val list = shown ?: return false
        repeat(3) {
            if (listState.layoutInfo.visibleItemsInfo.none { it.key == key }) {
                val at = indexOf(list, key)
                if (at < 0) return false
                // One up, so the heading above it is in view too
                listState.scrollToItem((at - 1).coerceAtLeast(0))
            }
            withFrameNanos { }
            if (requester(key).tryRequestFocus()) return true
        }
        return false
    }
    LaunchedEffect(sections, anywhere, listFocused, focusedKey, release) {
        val next = sections
        val old = shown
        val back = release != released[0]
        released[0] = release
        if (next == null || old == null) {
            shown = next ?: old
            return@LaunchedEffect
        }
        val key = focusedKey
        if (!listFocused || key == null || !back) {
            shown = SportBoardRules.holdPage(old, next, key.takeIf { listFocused }, anywhere, left)
            return@LaunchedEffect
        }
        // Back on the page: the new order now; focus stays by key, or goes to the nearest line that stays
        val newKeys = next.flatMap { s -> s.lines.map { it.key } }
        val to = if (key in newKeys) key else JellytipTonightTimelineRules.neighbour(old.flatMap { s -> s.lines.map { it.key } }, key, newKeys)
        // Scrolled in the same pass, so the focused line is never out of the list between the two orders
        to?.let { indexOf(next, it) }?.takeIf { it >= 0 }?.let { listState.requestScrollToItem((it - 1).coerceAtLeast(0)) }
        val side = sideFocused && to == key
        shown = next
        // Own scope: this effect restarts when the focus moves
        scope.launch {
            // Two frames: the new order is composed in the first and laid out by the second
            repeat(2) { withFrameNanos { } }
            if (side && to != null && requester(SIDE + to).tryRequestFocus()) return@launch
            if (to == null || !focusLine(to)) requester(CHIP + BoardSectionId.Live.key).tryRequestFocus()
        }
    }
    // Arrival (and back from an opened league): the line left from, else the first one. Later answers never move focus
    LaunchedEffect(shown != null) {
        val list = shown ?: return@LaunchedEffect
        val keys = list.flatMap { s -> s.lines.map { it.key } }
        val want = startKey?.takeIf { it in keys } ?: keys.firstOrNull()
        withFrameNanos { }
        if (want == null || !focusLine(want)) requester(CHIP + BoardSectionId.Live.key).tryRequestFocus()
    }
    Column(modifier.fillMaxSize().padding(start = JellytipLayout.PageStart, top = JellytipLayout.PageTop)) {
        BoardText(title, 26, weight = FontWeight.Bold)
        val line = listOfNotNull(freshness, "Some games may be missing".takeIf { partial }).joinToString(" · ")
        BoardText(line, 13, color = BoardColours.Muted, modifier = Modifier.padding(top = 2.dp, bottom = 12.dp))
        val list = shown
        when {
            list == null && failed -> SportFailed(onRetry)
            list == null -> SportLoading()
            else -> {
                // The page has photos: every line starts with the place for one, so the titles stay in line
                val photos = rememberOnce(list.any { s -> s.lines.any { it is BoardLine.Game && it.game.art != null } })
                if (chips) {
                    val drawn = list.filter { it.lines.isNotEmpty() || it.id == BoardSectionId.Live }
                    val lit = section.takeIf { s -> drawn.any { it.id == s } } ?: BoardSectionId.Live
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(bottom = 8.dp).focusRestorer(requester(CHIP + lit.key)).focusGroup(),
                    ) {
                        drawn.forEach { s ->
                            androidx.compose.runtime.key(s.id) {
                                SportChip(
                                    SportBoardRules.sectionTitle(s.id, now, zone),
                                    selected = s.id == lit,
                                    onClick = {
                                        section = s.id
                                        val first = s.lines.firstOrNull()?.key
                                        scope.launch { if (first != null) focusLine(first) else listState.scrollToItem(0) }
                                    },
                                    modifier = Modifier.focusRequester(requester(CHIP + s.id.key)).testTag(CHIP + s.id.key),
                                )
                            }
                        }
                        Spacer(Modifier.width(14.dp))
                        SportChip("Your reminders", selected = false, onClick = onReminders, modifier = Modifier.testTag("sport-reminders"))
                    }
                }
                LazyColumn(
                    state = listState,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    // Room for the focus ring on the left and top; the page's left line stays
                    contentPadding = PaddingValues(start = 6.dp, end = JellytipLayout.PageEnd, top = 6.dp, bottom = 48.dp),
                    modifier =
                        Modifier
                            .offset(x = (-6).dp)
                            .fillMaxWidth()
                            .weight(1f)
                            .onFocusChanged { listFocused = it.hasFocus }
                            .testTag("sport-list"),
                ) {
                    list.forEach { s ->
                        val empty = s.lines.isEmpty()
                        if (empty && !(s.id == BoardSectionId.Live && emptyLive != null)) return@forEach
                        if (chips) {
                            item(key = "head:${s.id.key}") {
                                Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    BoardText(SportBoardRules.sectionTitle(s.id, now, zone), 18, weight = FontWeight.SemiBold)
                                    if (!empty) BoardText("${s.total}", 13, color = BoardColours.Muted)
                                }
                            }
                        } else {
                            item(key = "head:${s.id.key}") { Spacer(Modifier.height(1.dp)) }
                        }
                        if (empty) item(key = "empty:${s.id.key}") { BoardText(emptyLive.orEmpty(), 15, color = BoardColours.Muted, maxLines = 2) }
                        items(s.lines, key = { it.key }) { l ->
                            val focus: () -> Unit = {
                                focusedKey = l.key
                                section = s.id
                                onLine(l.key)
                            }
                            when (l) {
                                is BoardLine.Group -> SportGroupRow(l, photos, requester(l.key), onFocus = focus, onClick = { onShow(l) })
                                is BoardLine.Game ->
                                    SportGameRow(
                                        l.game,
                                        now,
                                        zone,
                                        reminder = reminderOn(l.game),
                                        photos = photos,
                                        main = requester(l.key),
                                        side = requester(SIDE + l.key),
                                        onFocus = { side ->
                                            sideFocused = side
                                            focus()
                                        },
                                        onClick = { onGame(l.game) },
                                        onSheet = { onSheet(l.game) },
                                        onRemind = { onRemind(l.game) },
                                    )
                            }
                        }
                    }
                    if (!chips && list.all { it.lines.isEmpty() }) {
                        item(key = "none") {
                            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                BoardText("No games here now.", 15, color = BoardColours.Muted)
                                SportChip(
                                    "All sport",
                                    selected = false,
                                    onClick = onBack,
                                    modifier = Modifier.focusRequester(requester(CHIP + BoardSectionId.Live.key)).testTag("sport-back"),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private const val CHIP = "sport-chip-"
private const val SIDE = "side:"

/** Holds the focus while the list loads, so it does not fall back to the menu. */
@Composable
private fun SportLoading() {
    val hold = remember { FocusRequester() }
    LaunchedEffect(Unit) { hold.tryRequestFocus() }
    Box(Modifier.focusRequester(hold).focusable().testTag("sport-loading")) { JellytipSkeletonList(width = ROW_W, lineHeight = ROW_H) }
}

@Composable
private fun SportFailed(onRetry: () -> Unit) {
    val retry = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        retry.tryRequestFocus()
    }
    Column(verticalArrangement = Arrangement.spacedBy(18.dp), modifier = Modifier.padding(top = 40.dp)) {
        BoardText("Could not load sport.", 20, weight = FontWeight.SemiBold)
        SportChip("Try again", selected = false, onClick = onRetry, modifier = Modifier.focusRequester(retry).testTag("sport-retry"))
    }
}

@Composable
private fun SportChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(50)
    val fill = if (selected) JellytipSurfaceFocus.Pastel else JellytipSurfaceFocus.Rest
    val ink = if (selected) JellytipSurfaceFocus.Ink else JellytipPalette.Vanilla
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(shape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        colors = sportPlain(fill),
        // The selected one is cream already: its ring stands off it, so focus shows on it too
        border =
            ClickableSurfaceDefaults.border(
                focusedBorder = Border(BorderStroke(3.dp, if (selected) JellytipPalette.Jelly else JellytipSurfaceFocus.Pastel), shape = shape),
            ),
        modifier = modifier,
    ) {
        BoardText(text, 14, color = ink, weight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
    }
}

@Composable
private fun sportPlain(fill: Color) =
    ClickableSurfaceDefaults.colors(
        containerColor = fill,
        focusedContainerColor = fill,
        pressedContainerColor = fill,
        contentColor = JellytipPalette.Vanilla,
        focusedContentColor = JellytipPalette.Vanilla,
        pressedContentColor = JellytipPalette.Vanilla,
    )

@Composable
private fun SportPill(
    text: String,
    fill: Color,
    ink: Color,
    modifier: Modifier = Modifier,
) = Box(modifier.width(SIDE_W).background(fill, RoundedCornerShape(50)).padding(vertical = 7.dp), contentAlignment = Alignment.Center) {
    BoardText(text, 13, color = ink, weight = FontWeight.SemiBold)
}

/** The body of a line: a wide card with the shared cream ring. */
@Composable
private fun LineSurface(
    live: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
    modifier: Modifier,
    content: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(11.dp)
    Surface(
        onClick = onClick,
        onLongClick = onLongClick,
        shape = ClickableSurfaceDefaults.shape(shape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        colors = sportPlain(BoardColours.Card),
        border = jellytipTileBorder(shape, rest = Border(BorderStroke(1.dp, BoardColours.Line), shape = shape)),
        modifier = modifier.width(ROW_W).height(ROW_H),
    ) {
        Box(if (live) Modifier.fillMaxSize().background(BoardColours.Live) else Modifier.fillMaxSize()) { content() }
    }
}

@Composable
private fun SportGameRow(
    g: BoardGame,
    now: Long,
    zone: ZoneId,
    reminder: Boolean,
    photos: Boolean,
    main: FocusRequester,
    side: FocusRequester,
    /** True = its button, false = the line. */
    onFocus: (Boolean) -> Unit,
    onClick: () -> Unit,
    onSheet: () -> Unit,
    onRemind: () -> Unit,
) {
    val act = SportBoardRules.act(g, now)
    var mainFocused by remember { mutableStateOf(false) }
    var sideFocused by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth()) {
        LineSurface(
            live = SportBoardRules.isOn(g, now),
            onClick = onClick,
            onLongClick = onSheet,
            modifier =
                Modifier
                    .focusRequester(main)
                    .focusProperties { right = side }
                    .onFocusChanged {
                        mainFocused = it.isFocused
                        if (it.isFocused) onFocus(false)
                    }.testTag("sport-line-${g.key}"),
        ) {
            Row(Modifier.fillMaxSize().padding(start = if (photos) 0.dp else 12.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                if (photos) {
                    BoardPhoto(g.art, Modifier.width(PHOTO_W).fillMaxHeight())
                    Spacer(Modifier.width(12.dp))
                }
                val sides = SportBoardRules.sides(g)
                if (sides != null) {
                    BoardCrest(sides.first, 26.dp)
                    Spacer(Modifier.width(4.dp))
                    BoardCrest(sides.second, 26.dp)
                    Spacer(Modifier.width(12.dp))
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (g.star) BoardText("★ ", 15, color = BoardColours.Gold)
                        BoardText(SportBoardRules.shortTitle(g), 16, weight = FontWeight.SemiBold)
                    }
                    BoardText(SportBoardRules.subLine(g, now, zone), 13, color = BoardColours.Muted)
                }
                Spacer(Modifier.width(12.dp))
                // Watch is what OK on the line does; the reminder button is its own (drawn over this space)
                if (act == BoardAct.Watch) SportPill("Watch", JellytipSurfaceFocus.Pastel, JellytipSurfaceFocus.Ink) else if (act == BoardAct.Remind) Spacer(Modifier.width(SIDE_W))
            }
        }
        // One button in one place in the tree whatever it says: a game that starts while it has focus must not drop the focus.
        // Remind me stands in the line; for the rest it is "More", beside the line, drawn while either has focus
        val remind = act == BoardAct.Remind
        val x: Dp = if (remind) ROW_W - SIDE_W - 12.dp else ROW_W + 12.dp
        val shape = RoundedCornerShape(50)
        val on = remind && reminder
        Surface(
            onClick = if (remind) onRemind else onSheet,
            onLongClick = onSheet,
            shape = ClickableSurfaceDefaults.shape(shape),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
            colors = sportPlain(if (on) BoardColours.Gold.copy(alpha = 0.18f) else Color.White.copy(alpha = 0.10f)),
            border = jellytipTileBorder(shape),
            modifier =
                Modifier
                    .align(Alignment.CenterStart)
                    .offset(x = x)
                    .graphicsLayer { alpha = if (remind || mainFocused || sideFocused) 1f else 0f }
                    .width(if (remind) SIDE_W else 76.dp)
                    .focusRequester(side)
                    .focusProperties { left = main }
                    .onFocusChanged {
                        sideFocused = it.isFocused
                        if (it.isFocused) onFocus(true)
                    }.testTag("sport-side-${g.key}"),
        ) {
            Box(Modifier.fillMaxWidth().padding(vertical = 7.dp), contentAlignment = Alignment.Center) {
                BoardText(
                    if (!remind) "More" else if (reminder) "Reminder on" else "Remind me",
                    13,
                    color = if (on) BoardColours.Gold else JellytipPalette.Vanilla,
                    weight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
private fun SportGroupRow(
    line: BoardLine.Group,
    photos: Boolean,
    main: FocusRequester,
    onFocus: () -> Unit,
    onClick: () -> Unit,
) {
    LineSurface(
        live = false,
        onClick = onClick,
        onLongClick = null,
        modifier =
            Modifier
                .focusRequester(main)
                .onFocusChanged { if (it.isFocused) onFocus() }
                .testTag("sport-line-${line.key}"),
    ) {
        Row(Modifier.fillMaxSize().padding(start = if (photos) 0.dp else 12.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (photos) {
                BoardPhoto(null, Modifier.width(PHOTO_W).fillMaxHeight()) {
                    if (line.group.label.length <= 6) BoardText(line.group.label, 13, color = BoardColours.Muted, weight = FontWeight.Bold) else NoPhotoSign()
                }
                Spacer(Modifier.width(12.dp))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                BoardText(SportBoardRules.groupText(line), 16, weight = FontWeight.SemiBold)
                BoardText("Open the list", 13, color = BoardColours.Muted)
            }
            SportPill("Show", Color.White.copy(alpha = 0.10f), JellytipPalette.Vanilla)
        }
    }
}
