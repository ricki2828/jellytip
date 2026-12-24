@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.github.damontecres.wholphin.jellytip.search

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.github.damontecres.wholphin.jellytip.JellytipLayout
import com.github.damontecres.wholphin.jellytip.JellytipSurfaceFocus
import com.github.damontecres.wholphin.jellytip.home.JellytipPalette
import com.github.damontecres.wholphin.jellytip.iptv.BoardColours
import com.github.damontecres.wholphin.jellytip.iptv.IptvOnNow
import com.github.damontecres.wholphin.jellytip.iptv.nowSec
import com.github.damontecres.wholphin.jellytip.jellytipTileBorder
import com.github.damontecres.wholphin.jellytip.jellytipTileScale
import com.github.damontecres.wholphin.ui.LocalImageUrlService
import com.github.damontecres.wholphin.ui.components.SearchEditTextBox
import com.github.damontecres.wholphin.ui.theme.JellytipFontFamily
import com.github.damontecres.wholphin.ui.tryRequestFocus
import kotlinx.coroutines.launch
import org.jellyfin.sdk.model.api.ImageType
import java.util.UUID

/*
 * The Search page as it is drawn (state in, actions out; the remote-control tests and the shots use exactly this). The remote's rules:
 * - Down from the box goes to the first result, Up from the first row to the box (or to Try again while that is shown);
 * - a held key stops at the first and last card; a single Left on the first card still opens the side menu;
 * - what is on screen keeps its place when more arrives; when the focused card itself goes, the focus goes to the box.
 */

internal class SearchActions(
    val onText: (String) -> Unit = {},
    /** Enter on the keyboard. */
    val onSubmit: () -> Unit = {},
    val onRetry: () -> Unit = {},
    /** OK on a card; the key is what Back returns to. */
    val onOpen: (PageItem, String) -> Unit = { _, _ -> },
    val onHold: (PageItem) -> Unit = {},
    val onPlay: (PageItem.Title, String) -> Unit = { _, _ -> },
    val onWord: (WordAct) -> Unit = {},
    val onHelp: () -> Unit = {},
    /** Something under the box was reached: these words were a real search. */
    val onTouched: () -> Unit = {},
    val onHelpFocused: (Boolean) -> Unit = {},
)

private val POSTER_W = 104.dp
private val POSTER_H = 156.dp
private const val QUIET_ALPHA = 0.55f
private val WIDE_W = 236.dp

/** With a button in it. */
private val LIVE_W = 324.dp
private val LIVE_BUTTON_W = 100.dp
private val WIDE_H = 58.dp
private val STATUS_H = 32.dp

@Composable
internal fun SearchContent(
    view: SearchView,
    actions: SearchActions,
    modifier: Modifier = Modifier,
    focus: SearchFocus = remember { SearchFocus() },
    /** The card to land on when the page opens (Back from a title); null = the box. */
    returnTo: String? = null,
    now: Long = nowSec(),
    /** The microphone button, right of the box. */
    voice: @Composable () -> Unit = {},
) {
    val rows = remember(view) { SearchRows.of(view) }
    val live by rememberUpdatedState(rows)
    val scope = rememberCoroutineScope()
    val retry = SearchRows.canRetry(view)
    val first = rows.firstOrNull { it.keys.isNotEmpty() }?.key
    val last = rows.lastOrNull { it.keys.isNotEmpty() }?.key
    val keys = remember(rows, retry) { rows.flatMap { it.keys }.toSet() + (if (retry) setOf(SearchRows.RETRY) else emptySet()) }

    LaunchedEffect(Unit) {
        if (returnTo == null || !focus.go(live, returnTo)) focus.go(live, SearchRows.BOX)
    }

    fun firstResult(): String? = live.firstOrNull { it.keys.isNotEmpty() }?.keys?.first()

    // The focused card is going away with this change (asked before it goes): the focus must not fall into the side menu
    val had = remember(keys) { focus.current }
    LaunchedEffect(keys) {
        if (had == null || had in keys || had == SearchRows.BOX) return@LaunchedEffect
        if (had == SearchRows.CLEAR && view.text.isNotEmpty()) return@LaunchedEffect
        val next = if (had == SearchRows.RETRY) firstResult() else null
        focus.go(live, next ?: SearchRows.BOX)
    }
    // Rows that arrive above the focused one (the helper stays last) must not push it off the screen
    LaunchedEffect(keys) { focus.keepInView(live) }
    // New words: from the top again
    var shown by remember { mutableStateOf(view.run.shown) }
    LaunchedEffect(view.run.shown) {
        if (shown != view.run.shown) focus.list.scrollToItem(0)
        shown = view.run.shown
    }
    // The suggestions come under the row that asked for them: bring them up to where they can be read
    LaunchedEffect(view.help.open, view.help.cards.isEmpty()) {
        val i = live.indexOfFirst { it is SearchRow.Helper }
        if (view.help.open && i >= 0 && focus.current == SearchRows.HELPER) focus.list.animateScrollToItem(i)
    }

    val platformSpec = LocalBringIntoViewSpec.current
    val density = LocalDensity.current
    val pageSpec = remember(density) { with(density) { RowSpec(above = 44.dp.toPx(), below = 52.dp.toPx()) } }

    Column(
        modifier
            .fillMaxSize()
            .background(JellytipPalette.Night)
            .padding(start = JellytipLayout.RowPageStart, top = JellytipLayout.PageTop),
    ) {
        Column(
            Modifier
                .padding(start = JellytipLayout.RowInset, end = JellytipLayout.PageEnd)
                .onPreviewKeyEvent { e ->
                    if (e.key != Key.DirectionDown || e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    val to = if (retry && focus.current != SearchRows.RETRY) SearchRows.RETRY else firstResult()
                    if (to != null) scope.launch { focus.go(live, to) }
                    true
                },
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SearchBox(view.text, focus, actions, Modifier.weight(1f))
                voice()
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth().height(STATUS_H),
            ) {
                val status = SearchRows.status(view)
                if (status.isNotEmpty()) Line(status, Modifier.testTag("search-status"))
                if (retry) {
                    Chip(
                        SearchWords.RETRY,
                        modifier =
                            Modifier
                                .testTag("search-retry")
                                .focusProperties {
                                    up = focus.requester(SearchRows.BOX)
                                    right = FocusRequester.Cancel
                                }.focusRequester(focus.requester(SearchRows.RETRY))
                                .onFocusChanged { focus.changed(SearchRows.RETRY, it.isFocused) },
                        onClick = actions.onRetry,
                    )
                    SearchRows.olderWords(view)?.let { Line(it) }
                }
            }
        }
        CompositionLocalProvider(LocalBringIntoViewSpec provides pageSpec) {
            LazyColumn(
                state = focus.list,
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 48.dp),
                modifier = Modifier.fillMaxSize().onFocusChanged { if (it.hasFocus) actions.onTouched() }.testTag("search-rows"),
            ) {
                itemsIndexed(rows, key = { _, r -> r.key }) { _, row ->
                    CompositionLocalProvider(LocalBringIntoViewSpec provides platformSpec) {
                        val edges =
                            Edges(
                                owner = focus,
                                above = if (row.key == first) (if (retry) SearchRows.RETRY else SearchRows.BOX) else null,
                                isLast = row.key == last,
                            )
                        when (row) {
                            is SearchRow.Best -> BestBand(row, view, edges, actions)
                            is SearchRow.Cards -> CardsRow(row, view, edges, actions, now)
                            is SearchRow.Words -> WordsRow(row, edges, actions)
                            is SearchRow.Note -> Line(row.text, Modifier.padding(horizontal = JellytipLayout.RowInset, vertical = 4.dp).widthIn(max = 640.dp), lines = 3)
                            is SearchRow.Helper -> HelperRow(row, edges, actions)
                        }
                    }
                }
            }
        }
    }
}

/** A focused card comes to rest with its row's heading above it and its words below it. */
private class RowSpec(
    private val above: Float,
    private val below: Float,
) : BringIntoViewSpec {
    override fun calculateScrollDistance(
        offset: Float,
        size: Float,
        containerSize: Float,
    ): Float {
        val top = offset - above
        val bottom = offset + size + below - containerSize
        return when {
            top < 0f -> top
            bottom > 0f -> minOf(bottom, top)
            else -> 0f
        }
    }
}

/** What the keys do at the edges of the page and of a row. */
private class Edges(
    val owner: SearchFocus,
    private val above: String?,
    private val isLast: Boolean,
) {
    /** Up and Down come in on the row's first card, or on the one that had the focus last; never on whichever is nearest. */
    fun first(keys: List<String>): FocusRequester = owner.requester(keys.first())

    fun of(
        keys: List<String>,
        i: Int,
    ): Modifier {
        val key = keys[i]
        return Modifier
            .onPreviewKeyEvent { e ->
                // Held Left stops at the first card; a fresh press on it goes to the side menu as everywhere
                i == 0 && e.key == Key.DirectionLeft && e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount > 0
            }.focusProperties {
                if (above != null) up = owner.requester(above)
                if (isLast) down = FocusRequester.Cancel
                if (i == keys.lastIndex) right = FocusRequester.Cancel
            }.focusRequester(owner.requester(key))
            .onFocusChanged { owner.changed(key, it.isFocused) }
            .testTag(key)
    }
}

@Composable
private fun SearchBox(
    text: String,
    focus: SearchFocus,
    actions: SearchActions,
    modifier: Modifier,
) {
    var typing by remember { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    Box(modifier) {
        SearchEditTextBox(
            value = text,
            onValueChange = {
                typing = true
                actions.onText(it)
            },
            onSearchClick = actions.onSubmit,
            readOnly = !typing,
            placeholder = {
                Text(ONE_BOX_PLACEHOLDER, fontFamily = JellytipFontFamily, fontSize = 15.sp, color = JellytipPalette.Vanilla.copy(alpha = JellytipLayout.TEXT_ALPHA), maxLines = 1)
            },
            modifier =
                Modifier
                    .fillMaxWidth()
                    .testTag("search-input")
                    .focusProperties { up = FocusRequester.Cancel }
                    .focusRequester(focus.requester(SearchRows.BOX))
                    .onFocusChanged {
                        focus.changed(SearchRows.BOX, it.isFocused)
                        if (!it.isFocused) typing = false
                    }.onPreviewKeyEvent { e ->
                        val ok = e.key == Key.DirectionCenter || e.key == Key.Enter
                        when {
                            e.type == KeyEventType.KeyUp && ok && !typing -> {
                                typing = true
                                keyboard?.show()
                                true
                            }
                            // The clear button lies on the box, so Right has to be told about it
                            e.type == KeyEventType.KeyDown && e.key == Key.DirectionRight && !typing && text.isNotEmpty() ->
                                focus.requester(SearchRows.CLEAR).tryRequestFocus()
                            else -> false
                        }
                    },
        )
        if (text.isNotEmpty()) {
            Surface(
                onClick = {
                    // The button goes with the words: the focus leaves first
                    focus.requester(SearchRows.BOX).tryRequestFocus()
                    actions.onText("")
                },
                shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(16.dp)),
                colors = JellytipSurfaceFocus.colors(container = Color.Transparent),
                scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
                modifier =
                    Modifier
                        .align(Alignment.CenterEnd)
                        .padding(end = 10.dp)
                        .size(32.dp)
                        .testTag("search-clear")
                        .semantics { contentDescription = "Clear" }
                        .focusProperties {
                            left = focus.requester(SearchRows.BOX)
                            up = FocusRequester.Cancel
                        }.focusRequester(focus.requester(SearchRows.CLEAR))
                        .onFocusChanged { focus.changed(SearchRows.CLEAR, it.isFocused) },
            ) {
                Text("✕", fontFamily = JellytipFontFamily, fontSize = 15.sp, modifier = Modifier.align(Alignment.Center))
            }
        }
    }
}

@Composable
private fun Line(
    text: String,
    modifier: Modifier = Modifier,
    lines: Int = 1,
) = Text(
    text,
    color = JellytipPalette.Vanilla.copy(alpha = 0.8f),
    fontFamily = JellytipFontFamily,
    fontSize = JellytipLayout.Body,
    maxLines = lines,
    overflow = TextOverflow.Ellipsis,
    modifier = modifier,
)

@Composable
private fun Heading(
    text: String,
    aside: String? = null,
) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(start = JellytipLayout.RowInset)) {
    Text(text, color = JellytipPalette.Vanilla, fontFamily = JellytipFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, maxLines = 1)
    if (aside != null) Text(aside, color = JellytipPalette.Vanilla.copy(alpha = JellytipLayout.TEXT_ALPHA), fontFamily = JellytipFontFamily, fontSize = 13.sp, maxLines = 1)
}

/** Best match: its poster and facts, Play or Watch, and its page. */
@Composable
private fun BestBand(
    row: SearchRow.Best,
    view: SearchView,
    edges: Edges,
    actions: SearchActions,
) {
    val r = row.item.r
    val shape = RoundedCornerShape(8.dp)
    Row(
        horizontalArrangement = Arrangement.spacedBy(20.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(start = JellytipLayout.RowInset, top = 4.dp, bottom = 4.dp).testTag("search-best"),
    ) {
        Box(Modifier.size(POSTER_W, POSTER_H).background(Color(0xFF141414), shape), contentAlignment = Alignment.Center) { Poster(posterOf(row.item), r.title) }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.width(560.dp)) {
            Text(r.title, color = JellytipPalette.Vanilla, fontFamily = JellytipFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 26.sp, lineHeight = 30.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Line(SearchWords.titleLine(r))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 6.dp).focusGroup()) {
                BandButton(
                    if (view.starting == row.item.key) "Starting…" else SearchWords.playWord(r.source),
                    main = true,
                    modifier = edges.of(row.keys, 0),
                ) { actions.onPlay(row.item, row.keys[0]) }
                BandButton("Details", main = false, modifier = edges.of(row.keys, 1)) { actions.onOpen(row.item, row.keys[1]) }
            }
        }
    }
}

@Composable
private fun BandButton(
    label: String,
    main: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(20.dp)
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(shape),
        border = JellytipSurfaceFocus.border(shape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = JellytipSurfaceFocus.SCALE),
        colors = JellytipSurfaceFocus.colors(container = if (main) JellytipPalette.Jelly else JellytipSurfaceFocus.Rest),
        // One width for "Play" and "Starting…": nothing moves when it is pressed
        modifier = modifier.size(120.dp, 40.dp),
    ) {
        Text(label, fontFamily = JellytipFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1, modifier = Modifier.align(Alignment.Center))
    }
}

@Composable
private fun CardsRow(
    row: SearchRow.Cards,
    view: SearchView,
    edges: Edges,
    actions: SearchActions,
    now: Long,
) {
    val help = row.key == "help-cards"
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (row.heading != null) Heading(row.heading, row.aside)
        LazyRow(
            state = rowState(edges, row.key),
            horizontalArrangement = Arrangement.spacedBy(JellytipLayout.TileGap),
            contentPadding = PaddingValues(start = JellytipLayout.RowInset, end = JellytipLayout.PageEnd, top = JellytipLayout.FocusRoom, bottom = JellytipLayout.FocusRoom),
            modifier = Modifier.fillMaxWidth().onFocusChanged { if (help) actions.onHelpFocused(it.hasFocus) }.focusRestorer(edges.first(row.keys)).focusGroup(),
        ) {
            itemsIndexed(row.items, key = { _, it -> it.key }) { i, item ->
                val m = edges.of(row.keys, i)
                val open = { actions.onOpen(item, row.keys[i]) }
                val hold = { actions.onHold(item) }
                when (item) {
                    is PageItem.Title -> {
                        val get = item.r.source == "discover"
                        PosterTile(
                            posterOf(item),
                            item.r.title,
                            SearchWords.titleLine(item.r),
                            if (get) SearchWords.getWord(item.r, view.requests["${if (item.r.kind == "series") "tv" else "movie"}:${item.r.tmdbId}"]) else null,
                            m,
                            if (get) null else hold,
                            open,
                        )
                    }
                    is PageItem.Episode -> PosterTile(item.e.poster, item.e.title, SearchWords.episodeLine(item.e), null, m, null, open)
                    is PageItem.Person -> PosterTile(posterOf(item), item.r.title, SearchWords.personLine(item.r), null, m, null, open)
                    is PageItem.Programme -> {
                        val (line, isLive) = programmeLine(item.o, now)
                        WideTile(item.o.displayTitle, line, isLive, m, hold, open, liveButton(item, view, now))
                    }
                    is PageItem.Channel -> WideTile(channelName(item.c.channel.name), item.c.nowTitle?.let { "Now: $it" } ?: item.c.channel.group.ifBlank { "Channel" }, false, m, null, open, LiveButton(SearchWords.WATCH, LiveLook.MAIN))
                    is PageItem.Collection -> WideTile(item.r.title, SearchWords.collectionLine(item.r), false, m, null, open)
                    is PageItem.Listed -> WideTile(item.l.name, SearchWords.listLine(item.l), false, m, null, open)
                }
            }
        }
    }
}

@Composable
private fun rowState(
    edges: Edges,
    key: String,
) = remember(edges.owner, key) { edges.owner.row(key) }

private val providerPrefix = Regex("""^\s*\|[A-Z]{2,3}\|\s*""")

internal fun channelName(name: String): String = name.replace(providerPrefix, "")

private enum class LiveLook { MAIN, PLAIN, ON }

private data class LiveButton(
    val label: String,
    val look: LiveLook,
)

/** The button on a programme's card. One card, one press: when the game starts the words change and the focus has nowhere to go. */
private fun liveButton(
    item: PageItem.Programme,
    view: SearchView,
    now: Long,
): LiveButton? =
    when (liveAct(item.o, now, has = view.reminders != null)) {
        LiveAct.WATCH -> LiveButton(SearchWords.WATCH, LiveLook.MAIN)
        LiveAct.NONE -> null
        LiveAct.REMIND ->
            when {
                view.reminding == item.key -> LiveButton(RemindWords.SAVING, LiveLook.PLAIN)
                reminderOf(view.reminders, item.o) != null -> LiveButton(RemindWords.ON, LiveLook.ON)
                else -> LiveButton(RemindWords.SET, LiveLook.PLAIN)
            }
    }

/** Under a programme: when and where; true = it is on now. */
internal fun programmeLine(
    o: IptvOnNow,
    now: Long,
): Pair<String, Boolean> {
    val on = now in o.start until o.stop
    val (time, live) =
        when {
            o.kind == "replay" || o.match?.replay == true -> "Replay" to false
            on && o.isPre(now) -> "Starting soon" to false
            on -> "Live now" to true
            else -> dayAndTime(o.startsAt ?: o.start, now) to false
        }
    return "$time · ${channelName(o.channel.name)}" to live
}

@Composable
private fun WordsRow(
    row: SearchRow.Words,
    edges: Edges,
    actions: SearchActions,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (row.heading != null) Heading(row.heading)
        LazyRow(
            state = rowState(edges, row.key),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(start = JellytipLayout.RowInset, end = JellytipLayout.PageEnd, top = JellytipLayout.FocusRoom, bottom = JellytipLayout.FocusRoom),
            modifier = Modifier.fillMaxWidth().focusRestorer(edges.first(row.keys)).focusGroup(),
        ) {
            itemsIndexed(row.words, key = { _, w -> w.key }) { i, w -> Chip(w.label, edges.of(row.keys, i)) { actions.onWord(w.act) } }
        }
    }
}

@Composable
private fun HelperRow(
    row: SearchRow.Helper,
    edges: Edges,
    actions: SearchActions,
) {
    val shape = RoundedCornerShape(12.dp)
    Surface(
        onClick = actions.onHelp,
        shape = ClickableSurfaceDefaults.shape(shape),
        border = JellytipSurfaceFocus.border(shape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        colors = JellytipSurfaceFocus.colors(),
        modifier = Modifier.padding(start = JellytipLayout.RowInset, end = JellytipLayout.PageEnd, top = 6.dp, bottom = 4.dp).then(edges.of(row.keys, 0)).fillMaxWidth().height(48.dp),
    ) {
        Text(
            SearchWords.HELPER,
            fontFamily = JellytipFontFamily,
            fontWeight = FontWeight.Medium,
            fontSize = 15.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.CenterStart).padding(horizontal = 16.dp),
        )
    }
}

@Composable
internal fun PosterTile(
    url: String?,
    title: String,
    line: String,
    /** On the poster: how far a title that is not here has come, or what OK leads to. */
    word: String?,
    modifier: Modifier,
    onHold: (() -> Unit)?,
    onClick: () -> Unit,
    /** A person's titles that are not available: the picture is dimmed until it has the focus, and [line] may have two lines. */
    quiet: Boolean = false,
) {
    val shape = RoundedCornerShape(8.dp)
    var focused by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.width(POSTER_W)) {
        Surface(
            onClick = onClick,
            onLongClick = onHold,
            shape = ClickableSurfaceDefaults.shape(shape),
            colors = ClickableSurfaceDefaults.colors(containerColor = Color(0xFF141414), focusedContainerColor = Color(0xFF141414), pressedContainerColor = Color(0xFF141414)),
            border = jellytipTileBorder(shape),
            scale = jellytipTileScale(POSTER_W),
            modifier = modifier.then(if (quiet) Modifier.onFocusChanged { focused = it.isFocused } else Modifier).size(POSTER_W, POSTER_H).semantics { contentDescription = listOfNotNull(title, line, word).joinToString(", ") },
        ) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                if (quiet) {
                    Box(Modifier.fillMaxSize().graphicsLayer { alpha = if (focused) 1f else QUIET_ALPHA }, contentAlignment = Alignment.Center) { Poster(url, title) }
                } else {
                    Poster(url, title)
                }
                if (word != null) {
                    Text(
                        word,
                        color = JellytipSurfaceFocus.Ink,
                        fontFamily = JellytipFontFamily,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = JellytipLayout.MinText,
                        lineHeight = 15.sp,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        modifier =
                            Modifier
                                .align(Alignment.BottomCenter)
                                .padding(horizontal = 3.dp, vertical = 6.dp)
                                .background(JellytipSurfaceFocus.Pastel, RoundedCornerShape(6.dp))
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                    )
                }
            }
        }
        Column {
            Text(title, color = JellytipPalette.Vanilla, fontFamily = JellytipFontFamily, fontWeight = FontWeight.Medium, fontSize = 13.sp, lineHeight = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(line, color = JellytipPalette.Vanilla.copy(alpha = JellytipLayout.TEXT_ALPHA), fontFamily = JellytipFontFamily, fontSize = JellytipLayout.MinText, lineHeight = 15.sp, maxLines = if (quiet) 2 else 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** The picture, or the title in words when there is none. */
@Composable
private fun Poster(
    url: String?,
    title: String,
) {
    var failed by remember(url) { mutableStateOf(false) }
    if (url != null && !failed) {
        AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Crop, onError = { failed = true }, modifier = Modifier.fillMaxSize())
    } else {
        Text(title, color = JellytipPalette.Vanilla, fontFamily = JellytipFontFamily, fontSize = 13.sp, lineHeight = 17.sp, textAlign = TextAlign.Center, maxLines = 5, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(8.dp))
    }
}

@Composable
private fun WideTile(
    title: String,
    line: String,
    live: Boolean,
    modifier: Modifier,
    onHold: (() -> Unit)?,
    onClick: () -> Unit,
    button: LiveButton? = null,
) {
    val shape = RoundedCornerShape(10.dp)
    Surface(
        onClick = onClick,
        onLongClick = onHold,
        shape = ClickableSurfaceDefaults.shape(shape),
        border = JellytipSurfaceFocus.border(shape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        colors = JellytipSurfaceFocus.colors(),
        modifier = modifier.size(if (onHold != null || button != null) LIVE_W else WIDE_W, WIDE_H),
    ) {
        val onFocusFill = LocalContentColor.current == JellytipSurfaceFocus.Ink
        Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.align(Alignment.CenterStart).padding(start = 13.dp, end = if (button != null) LIVE_BUTTON_W + 20.dp else 13.dp)) {
            Text(title, fontFamily = JellytipFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                line,
                color =
                    when {
                        live && onFocusFill -> Color(0xFFB3123A)
                        live -> Color(0xFFFF6B8A)
                        else -> LocalContentColor.current.copy(alpha = JellytipLayout.TEXT_ALPHA)
                    },
                fontFamily = JellytipFontFamily,
                fontSize = JellytipLayout.MinText,
                lineHeight = 15.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (button != null) {
            val ink = JellytipSurfaceFocus.Ink
            val (fill, words) =
                when (button.look) {
                    LiveLook.MAIN -> if (onFocusFill) ink to JellytipSurfaceFocus.Pastel else JellytipSurfaceFocus.Pastel to ink
                    LiveLook.PLAIN -> if (onFocusFill) ink.copy(alpha = 0.10f) to ink else Color.White.copy(alpha = 0.10f) to JellytipPalette.Vanilla
                    LiveLook.ON -> if (onFocusFill) BoardColours.Gold to ink else BoardColours.Gold.copy(alpha = 0.18f) to BoardColours.Gold
                }
            Text(
                button.label,
                color = words,
                fontFamily = JellytipFontFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
                maxLines = 1,
                modifier = Modifier.align(Alignment.CenterEnd).padding(end = 10.dp).width(LIVE_BUTTON_W).background(fill, RoundedCornerShape(50)).padding(vertical = 6.dp),
            )
        }
    }
}

/** A title's or a person's picture: the library's own, or the link that came with the answer. */
@Composable
private fun posterOf(item: PageItem): String? {
    val r =
        when (item) {
            is PageItem.Title -> item.r
            is PageItem.Person -> item.r
            else -> return null
        }
    val id: UUID? = if (item is PageItem.Person) r.personId else r.id.takeIf { r.source == "library" }
    if (id == null) return r.posterUrl ?: r.poster
    val images = LocalImageUrlService.current
    val density = LocalDensity.current
    return remember(id, r.imageTag, density) {
        with(density) { images.getItemImageUrl(itemId = id, imageType = ImageType.PRIMARY, fillWidth = POSTER_W.roundToPx(), fillHeight = POSTER_H.roundToPx(), tag = r.imageTag) }
    }
}
