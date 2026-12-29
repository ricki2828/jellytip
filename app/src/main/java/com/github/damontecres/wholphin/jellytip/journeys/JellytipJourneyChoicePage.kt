@file:OptIn(ExperimentalFoundationApi::class)

package com.github.damontecres.wholphin.jellytip.journeys

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.LongState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.github.damontecres.wholphin.jellytip.JellytipSurfaceFocus
import com.github.damontecres.wholphin.jellytip.household.JellytipWatchingAs
import com.github.damontecres.wholphin.jellytip.kit.JtIcon
import com.github.damontecres.wholphin.jellytip.kit.JtIconData
import com.github.damontecres.wholphin.jellytip.kit.JtIcons
import com.github.damontecres.wholphin.jellytip.rememberReducedMotion
import com.github.damontecres.wholphin.ui.theme.JellytipFontFamily
import com.github.damontecres.wholphin.ui.tryRequestFocus
import kotlinx.coroutines.delay
import java.time.ZoneId

/*
 * One journey, "pick any unseen film" (design version B, 26-Dec): the ready films in one row, the one in focus large with its
 * picture, facts and buttons; below it the watched films and the ones not in the library; Journey options at the end.
 *
 * Focus: Left / Right on the films makes another one large, Down goes to its buttons, Up from them back to the film. OK on a film
 * opens its details. Holding OK on a film (or Journey options > Reorder films) takes it along: Left / Right move it, OK puts it
 * down, Back cancels. A film's tile never leaves the screen because it became large, so focus is never lost on the way.
 */

internal object ChoiceTokens {
    val Void = Color(0xFF08080A)
    val Ivory = Color(0xFFF2F0EC)
    val Ink2 = Ivory.copy(alpha = 0.84f)
    val Quiet = Ivory.copy(alpha = 0.7f)
    val Jelly = Color(0xFFE2264D)
    val Gold = Color(0xFFE8B838)
    val Ready = Ivory.copy(alpha = 0.6f)
    val Amber = Color(0xFFF59E0B)
    val Hairline = Color(0x24FFFFFF)
    val Panel = Color(0xFF111114)
    val Panel2 = Color(0xFF18181D)

    val GAP = 12.dp
    val POSTER_W = 160.dp
    val CARD_H = 54.dp
    val WATCHED_W = 230.dp
    val MISSING_W = 332.dp
    val BUTTON_H = 30.dp

    /** Room around a row so a focused tile's rim is not cut. */
    val ROOM = 4.dp
    val SECTION_TITLE_H = 22.dp
    val SECTION_GAP = 10.dp

    /** The app's clock (18 sp, top-right) sits on the heading's line: the heading keeps this much clear at its end. */
    val CLOCK_ROOM = 88.dp
    const val TICK_MS = 30_000L

    /** Frames a wanted focus is tried for while its tile is being drawn. */
    const val FOCUS_FRAMES = 40
}

/** The page's callbacks (the view model; no-ops in the shots). Every index is the film's place in the server's journey. */
internal class JvFilmActions(
    val play: (JvJourney, Int) -> Unit,
    /** Ask for the film (the /get body checks index + tmdbId). */
    val get: (JvJourney, Int) -> Unit,
    /** Both return the film the journey offers then ([JourneyOrder] key), as Home and the Journeys list show it. */
    val skip: (JvJourney, Int) -> String?,
    val markWatched: (JvJourney, Int) -> String?,
    /** start | pause | drop */
    val action: (JvJourney, String) -> Unit,
    /** A library / IPTV film's own details page. */
    val details: (JvStep) -> Unit,
    /** His order ([JourneyOrder.keys]); null = back to the journey's own order. */
    val saveOrder: (List<String>?) -> Unit,
    /** The film focus is on: Back from another page lands on it. */
    val focused: (String) -> Unit,
)

/** Everything on the page that can be focused by name; a film's own token is [film]. */
private object Spot {
    const val PLAY = "play"
    const val DETAILS = "details"
    const val SKIP = "skip"
    const val OPTIONS = "options"
    const val FIRST_OPTION = "first-option"
    const val DROP = "drop"
    const val KEEP = "keep"

    fun film(key: String) = "film:$key"
}

/**
 * Where the focus is, and the requesters of what is drawn now (a lazy row drops tiles off the screen; asking one of those would throw).
 * Plain fields: read in handlers and effects, they never redraw anything.
 */
private class FocusBook {
    private val requesters = HashMap<String, FocusRequester>()
    private val drawn = HashMap<String, Int>()
    var at: String? = null

    /** The film the focus is on its way to: one it only passes is not made the large one. */
    var heading: String? = null

    /** The film whose tile, button or card has the focus. */
    var film: String? = null

    fun requester(spot: String) = requesters.getOrPut(spot) { FocusRequester() }

    /** Counted: the next large film draws its buttons before the last one takes the same names away. */
    fun draw(spot: String) {
        drawn[spot] = (drawn[spot] ?: 0) + 1
    }

    fun gone(spot: String) {
        val n = (drawn[spot] ?: 0) - 1
        if (n > 0) drawn[spot] = n else drawn.remove(spot)
    }

    fun has(spot: String) = spot in drawn

    fun go(spot: String): Boolean = has(spot) && requester(spot).tryRequestFocus()
}

@Composable
private fun FocusBook.spot(spot: String): Modifier {
    DisposableEffect(spot) {
        draw(spot)
        onDispose { gone(spot) }
    }
    return Modifier.focusRequester(requester(spot)).onFocusChanged {
        if (it.isFocused) at = spot else if (at == spot) at = null
    }
}

/** Marks everything inside as film [key]'s. */
private fun Modifier.filmFocus(
    book: FocusBook,
    key: String,
    onFocus: () -> Unit,
): Modifier =
    onFocusChanged {
        if (it.hasFocus) {
            book.film = key
            onFocus()
        } else if (book.film == key) {
            book.film = null
        }
    }

/** The page scrolls by itself, a whole part at a time; a focused button must not move it. */
private object NoScroll : BringIntoViewSpec {
    override fun calculateScrollDistance(
        offset: Float,
        size: Float,
        containerSize: Float,
    ): Float = 0f
}

/** As little as possible, with [margin] px of the neighbour showing (the TV's own rule parks a tile at a third of the row). */
private class LittleScroll(
    private val margin: Float,
) : BringIntoViewSpec {
    override fun calculateScrollDistance(
        offset: Float,
        size: Float,
        containerSize: Float,
    ): Float {
        val m = margin.coerceAtMost((containerSize - size) / 2).coerceAtLeast(0f)
        return when {
            offset < m -> offset - m
            offset + size > containerSize - m -> offset + size + m - containerSize
            else -> 0f
        }
    }
}

@Composable
internal fun JourneyChoicePage(
    j: JvJourney,
    order: List<String>?,
    asks: Map<Int, JvAsk>,
    people: JvPeople?,
    isAdmin: Boolean,
    restoreKey: String?,
    actions: JvFilmActions,
    now: () -> Long,
    zone: ZoneId,
    confirmingDropAtStart: Boolean = false,
    /** The shots: start with this film held (move mode). */
    movingAtStart: String? = null,
) {
    val s = j.summary
    val groups = remember(j.steps, order) { JourneyChoice.groups(j.steps, order) }
    val book = remember(s.id) { FocusBook() }

    // Move mode: a working order and the held film; saved on OK, dropped on Back
    var moving by remember(s.id) { mutableStateOf(movingAtStart) }
    var draft by remember(s.id) { mutableStateOf(movingAtStart?.let { groups.ready.map { e -> e.key } }) }
    // As it was when he took the film: only what he moved himself is his order
    val taken = remember(s.id) { arrayOf(draft) }
    val ready = draft?.let { JourneyOrder.apply(groups.ready, it) } ?: groups.ready

    var selected by remember(s.id) { mutableStateOf(movingAtStart ?: JourneyChoice.startKey(j, groups, restoreKey)) }
    var menu by remember(s.id) { mutableStateOf(confirmingDropAtStart) }
    var confirming by remember(s.id) { mutableStateOf(confirmingDropAtStart) }

    // The large film; when it left the ready ones, whatever stands in its place until the focus is placed again
    val lastAt = remember(s.id) { intArrayOf(0) }
    val at = ready.indexOfFirst { it.key == selected }.let { if (it >= 0) it else lastAt[0].coerceAtMost(ready.lastIndex) }
    SideEffect { lastAt[0] = at.coerceAtLeast(0) }
    val large = ready.getOrNull(at)

    /** Where the focus should go, once that is drawn. */
    var want by remember(s.id) {
        mutableStateOf<String?>(
            when {
                confirmingDropAtStart -> Spot.KEEP
                movingAtStart != null -> Spot.film(movingAtStart)
                restoreKey != null && groups.where(restoreKey) != null -> Spot.film(restoreKey)
                ready.isNotEmpty() -> Spot.PLAY
                // Nothing to play: what he can ask for, else the films he can see again
                else ->
                    (groups.missing.firstOrNull { JourneysV1.stepAction(it.step, isAdmin) == JvStepAction.GET } ?: groups.watched.firstOrNull() ?: groups.missing.firstOrNull())
                        ?.let { Spot.film(it.key) } ?: Spot.OPTIONS
            },
        )
    }

    // The films changed (a mark, an answer from the server, a save that failed) while the focus was on one that moved: decided here,
    // while its tile is still drawn, and placed once the new films are
    val before = remember(s.id) { arrayOf(groups) }
    val moved =
        remember(groups) {
            val old = before[0]
            before[0] = groups
            book.film?.takeIf { old.where(it) != groups.where(it) }?.let { it to JourneyChoice.landing(old, groups, it) }
        }
    LaunchedEffect(groups) {
        if (moved == null) return@LaunchedEffect
        val (_, to) = moved
        if (to != null && groups.where(to) == JvGroup.READY) selected = to
        want = to?.let { Spot.film(it) } ?: Spot.OPTIONS
    }

    fun select(key: String) {
        if (moving != null || book.heading.let { it != null && it != key }) return
        selected = key
        actions.focused(key)
    }

    /** Leaves a film that is about to lose its place: the neighbour is focused while both are still drawn. */
    fun goOnFrom(e: JvEntry): JvEntry? {
        val next = JourneyChoice.after(ready, e.key) ?: return null
        selected = next
        actions.focused(next)
        book.go(Spot.film(next))
        return ready.firstOrNull { it.key == next }
    }

    /**
     * [act] takes [e] from its place. Was it the offered film, the page goes on to the one offered now, which Home and the Journeys
     * list show too; else to its neighbour.
     */
    fun goOn(
        e: JvEntry,
        act: () -> String?,
    ): JvEntry? {
        val neighbour = goOnFrom(e)
        val offered = act()
        val to = if (j.pick == e.key) ready.firstOrNull { it.key == offered && it.key != e.key } else null
        if (to == null || to.key == neighbour?.key) return neighbour
        book.heading = to.key
        selected = to.key
        actions.focused(to.key)
        return to
    }

    fun cancelMove() {
        val held = moving
        draft = null
        moving = null
        want = held?.let { Spot.film(it) }
    }

    fun putDown() {
        val keys = draft
        val held = moving
        draft = null
        moving = null
        if (keys != null && keys != taken[0]) actions.saveOrder(JourneyChoice.orderAfterMove(j.steps, order, keys))
        want = held?.let { Spot.film(it) }
    }

    fun hold(key: String) {
        if (ready.size < 2) return
        menu = false
        confirming = false
        selected = key
        draft = ready.map { it.key }
        taken[0] = draft
        moving = key
        want = Spot.film(key)
    }

    fun closeMenu() {
        menu = false
        confirming = false
        want = Spot.OPTIONS
    }

    BackHandler(enabled = moving != null || menu) {
        when {
            moving != null -> cancelMove()
            confirming -> {
                confirming = false
                want = Spot.DROP
            }
            else -> closeMenu()
        }
    }

    // "Ends at" moves on by itself; only the lines that say it read this
    val clock = remember { mutableLongStateOf(now()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(ChoiceTokens.TICK_MS)
            clock.longValue = now()
        }
    }

    val watchedRow = rememberLazyListState(restoreKey?.let { k -> groups.watched.indexOfFirst { it.key == k } }?.coerceAtLeast(0) ?: 0)
    val missingRow = rememberLazyListState(restoreKey?.let { k -> groups.missing.indexOfFirst { it.key == k } }?.coerceAtLeast(0) ?: 0)
    LaunchedEffect(want) {
        val w = want ?: return@LaunchedEffect
        withFrameNanos { }
        if (!book.has(w)) {
            groups.watched.indexOfFirst { Spot.film(it.key) == w }.takeIf { it >= 0 }?.let { watchedRow.scrollToItem(it) }
            groups.missing.indexOfFirst { Spot.film(it.key) == w }.takeIf { it >= 0 }?.let { missingRow.scrollToItem(it) }
        }
        var tries = 0
        while (book.at != w && tries++ < ChoiceTokens.FOCUS_FRAMES) {
            book.go(w)
            withFrameNanos { }
        }
        // Only when nothing has the focus: a button can go by two names, and it is there already
        if (book.at == null) listOf(Spot.PLAY, Spot.OPTIONS, Spot.FIRST_OPTION).any { book.go(it) }
        book.heading = null
        want = null
    }

    Column(Modifier.fillMaxSize()) {
        ChoiceHeading(j, groups, people?.name)
        Spacer(Modifier.height(6.dp))
        CountsLine(groups)
        JourneyChoice.orderNote(j)?.let {
            Text(it, color = ChoiceTokens.Gold, fontFamily = JellytipFontFamily, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 3.dp).testTag("jv-order-note"))
        }
        Spacer(Modifier.height(6.dp))
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val pageW = maxWidth
            val viewport = with(LocalDensity.current) { maxHeight.roundToPx() }
            val side = JourneyChoice.sideBySide(groups)
            val sections = (if (groups.watched.isNotEmpty()) 1 else 0) + (if (groups.missing.isNotEmpty() && !side) 1 else 0)
            // The films take what one line of the others and the options button leave: that much is on screen without scrolling
            val sectionH = ChoiceTokens.SECTION_TITLE_H + ChoiceTokens.CARD_H + ChoiceTokens.ROOM * 2
            val rest = (if (sections > 0) sectionH + ChoiceTokens.SECTION_GAP else 0.dp) + ChoiceTokens.SECTION_GAP + ChoiceTokens.BUTTON_H + ChoiceTokens.ROOM * 4
            val readyH = (maxHeight - rest).coerceIn(200.dp, 340.dp)

            var section by remember(s.id) { mutableIntStateOf(0) }
            val tops = remember(s.id) { IntArray(PARTS) }
            val heights = remember(s.id) { IntArray(PARTS) }
            val scroll = rememberScrollState()
            val reduced = rememberReducedMotion()

            fun Modifier.part(i: Int) =
                onPlaced {
                    tops[i] = it.positionInParent().y.toInt()
                    heights[i] = it.size.height
                }.onFocusChanged { if (it.hasFocus) section = i }

            LaunchedEffect(section, menu, confirming, viewport) {
                withFrameNanos { }
                val to = if (section == PART_READY) 0 else JourneyChoice.scrollFor(tops[section], heights[section], scroll.value, viewport)
                if (to != scroll.value) {
                    if (reduced) scroll.scrollTo(to) else scroll.animateScrollTo(to, tween(220))
                }
            }

            /** Leaving the options closes them: he never comes back to a "Yes, drop it" he had left. */
            fun Modifier.closesMenu() =
                onFocusChanged {
                    if (it.hasFocus && menu) {
                        menu = false
                        confirming = false
                    }
                }

            val card: @Composable (JvEntry, Modifier, @Composable () -> Unit) -> Unit = { e, m, content ->
                FilmCard(
                    book = book,
                    e = e,
                    modifier = m.filmFocus(book, e.key) { actions.focused(e.key) },
                    onClick = {
                        when {
                            e.step.source.playable -> actions.details(e.step)
                            JourneysV1.stepAction(e.step, isAdmin) == JvStepAction.GET -> actions.get(j, e.orig)
                        }
                    },
                    content = content,
                )
            }
            val watched: @Composable (Modifier, Dp, Boolean) -> Unit = { m, w, toPlay ->
                FilmSection("Watched", groups.watched, null, watchedRow, w, m) { e ->
                    card(e, upToPlay(book, toPlay).width(ChoiceTokens.WATCHED_W).testTag("jv-watched-${e.orig}")) { WatchedText(e.step, asks[e.orig], isAdmin) }
                }
            }
            val missing: @Composable (Modifier, Dp, Boolean) -> Unit = { m, w, toPlay ->
                FilmSection("Not in library", groups.missing, ChoiceTokens.Amber, missingRow, w, m) { e ->
                    card(e, upToPlay(book, toPlay).width(ChoiceTokens.MISSING_W).testTag("jv-missing-${e.orig}")) { MissingText(e.step, asks[e.orig], isAdmin) }
                }
            }

            CompositionLocalProvider(LocalBringIntoViewSpec provides NoScroll) {
                Column(Modifier.fillMaxSize().verticalScroll(scroll).testTag("jv-page")) {
                    if (ready.isEmpty()) {
                        NothingReady(j, groups, isAdmin, Modifier.part(PART_READY).fillMaxWidth().height(readyH))
                    } else {
                        ReadyRow(
                            ready = ready,
                            at = at,
                            book = book,
                            pageW = pageW,
                            height = readyH,
                            moving = moving,
                            people = people,
                            clock = clock,
                            zone = zone,
                            reduced = reduced,
                            modifier = Modifier.part(PART_READY).closesMenu(),
                            onSelect = ::select,
                            onOpen = { e -> if (moving != null) putDown() else actions.details(e.step) },
                            onHold = { e -> if (moving == null) hold(e.key) },
                            onMove = { delta ->
                                val d = draft
                                val k = moving
                                if (d != null && k != null) JourneyOrder.move(d, d.indexOf(k), delta)?.takeIf { JourneyChoice.skippedStayLast(it, groups.ready) }?.let { draft = it }
                            },
                            onLeave = {
                                if (moving != null) {
                                    // He went elsewhere: the focus stays where he took it
                                    draft = null
                                    moving = null
                                }
                            },
                            onPlay = { e ->
                                actions.focused(e.key)
                                actions.play(j, e.orig)
                            },
                            onMark = { e ->
                                // To the next film's tile, not its buttons: a second OK there marks and starts nothing
                                want = Spot.film((goOn(e) { actions.markWatched(j, e.orig) } ?: e).key)
                            },
                            onSkip = { e ->
                                val next = goOn(e) { actions.skip(j, e.orig) }
                                // Skip again skips the next one too; never on Play, where a second OK would start a film
                                want = if (next != null && JourneysV1.canSkip(next.step)) Spot.SKIP else Spot.DETAILS
                            },
                        )
                    }
                    if (sections > 0) Spacer(Modifier.height(ChoiceTokens.SECTION_GAP))
                    if (side) {
                        Row(horizontalArrangement = Arrangement.spacedBy(ChoiceTokens.GAP), modifier = Modifier.part(PART_FIRST).closesMenu()) {
                            val left = pageW - ChoiceTokens.MISSING_W - ChoiceTokens.GAP
                            watched(Modifier.width(left), left, true)
                            missing(Modifier.width(ChoiceTokens.MISSING_W), ChoiceTokens.MISSING_W, true)
                        }
                    } else {
                        if (groups.watched.isNotEmpty()) watched(Modifier.part(PART_FIRST).closesMenu(), pageW, true)
                        if (groups.missing.isNotEmpty()) {
                            val first = groups.watched.isEmpty()
                            if (!first) Spacer(Modifier.height(ChoiceTokens.SECTION_GAP))
                            missing(Modifier.part(if (first) PART_FIRST else PART_SECOND).closesMenu(), pageW, first)
                        }
                    }
                    Spacer(Modifier.height(ChoiceTokens.SECTION_GAP))
                    JourneyOptions(
                        j = j,
                        book = book,
                        menu = menu,
                        confirming = confirming,
                        canReorder = ready.size > 1,
                        hasOrder = order != null,
                        modifier = Modifier.part(PART_OPTIONS).fillMaxWidth().padding(vertical = ChoiceTokens.ROOM),
                        onOpen = {
                            menu = true
                            want = Spot.FIRST_OPTION
                        },
                        onClose = ::closeMenu,
                        onReorder = { large?.let { hold(it.key) } },
                        onReset = {
                            actions.saveOrder(null)
                            closeMenu()
                        },
                        onStatus = { b ->
                            when (b) {
                                JvBtn.REMOVE -> actions.action(j, "pause")
                                JvBtn.ADD_BACK -> actions.action(j, "start")
                                JvBtn.DROP -> {
                                    confirming = true
                                    want = Spot.KEEP
                                }
                                JvBtn.DROP_CONFIRM -> {
                                    actions.action(j, "drop")
                                    closeMenu()
                                }
                                JvBtn.DROP_CANCEL -> {
                                    confirming = false
                                    want = Spot.DROP
                                }
                                JvBtn.PLAY -> Unit
                            }
                        },
                    )
                }
            }
        }
    }
}

private const val PART_READY = 0
private const val PART_FIRST = 1
private const val PART_SECOND = 2
private const val PART_OPTIONS = 3
private const val PARTS = 4

/** Up from the first line below the films lands on the large film's Play, wherever it stands in the row. */
private fun upToPlay(
    book: FocusBook,
    on: Boolean,
): Modifier = if (!on) Modifier else Modifier.focusProperties { if (book.has(Spot.PLAY)) up = book.requester(Spot.PLAY) }

@Composable
private fun Line(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = ChoiceTokens.Ink2,
    size: TextUnit = 12.sp,
    weight: FontWeight = FontWeight.Normal,
    lines: Int = 1,
) {
    Text(text, color = color, fontFamily = JellytipFontFamily, fontWeight = weight, fontSize = size, lineHeight = size * 1.3f, maxLines = lines, overflow = TextOverflow.Ellipsis, modifier = modifier)
}

@Composable
private fun ChoiceHeading(
    j: JvJourney,
    g: JvGroups,
    name: String?,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth().height(24.dp).padding(end = ChoiceTokens.CLOCK_ROOM).testTag("jv-header"),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
            Line("Journeys · ", size = 14.sp, weight = FontWeight.Medium)
            Line(j.summary.title, Modifier.weight(1f, fill = false).testTag("jv-journey-title"), color = ChoiceTokens.Ivory, size = 15.sp, weight = FontWeight.Bold)
            JourneyChoice.subtitle(j, g)?.let { Line(" · $it") }
        }
        JellytipWatchingAs(name)
    }
}

@Composable
private fun CountsLine(g: JvGroups) {
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.fillMaxWidth()) {
        val line = JourneyChoice.readyLine(g.ready)
        Text(
            buildAnnotatedString {
                if (line != null) {
                    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(JourneyChoice.READY_LEAD) }
                    append(" · $line")
                }
            },
            color = ChoiceTokens.Ivory,
            fontFamily = JellytipFontFamily,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).testTag("jv-ready-line"),
        )
        Line(JourneyChoice.counts(g), Modifier.testTag("jv-counts"))
    }
}

/** The ready films: three on screen, the one at [at] large. */
@Composable
private fun ReadyRow(
    ready: List<JvEntry>,
    at: Int,
    book: FocusBook,
    pageW: Dp,
    height: Dp,
    moving: String?,
    people: JvPeople?,
    clock: LongState,
    zone: ZoneId,
    reduced: Boolean,
    modifier: Modifier,
    onSelect: (String) -> Unit,
    onOpen: (JvEntry) -> Unit,
    onHold: (JvEntry) -> Unit,
    onMove: (Int) -> Unit,
    onLeave: () -> Unit,
    onPlay: (JvEntry) -> Unit,
    onMark: (JvEntry) -> Unit,
    onSkip: (JvEntry) -> Unit,
) {
    val beside = (ready.size - 1).coerceIn(0, 2)
    val largeW = pageW - (ChoiceTokens.POSTER_W + ChoiceTokens.GAP) * beside
    val first = JourneyChoice.firstShown(at, ready.size)
    val row = rememberLazyListState(first)
    val keys = remember(ready) { ready.map { it.key } }
    val laidOut = remember { arrayOf(keys) }
    if (laidOut[0] != keys) {
        // Another film in a place (a skip, a mark, a move): the row stays where it is instead of following its first film away
        SideEffect {
            laidOut[0] = keys
            row.requestScrollToItem(first)
        }
    }
    LaunchedEffect(first) {
        if (row.firstVisibleItemIndex != first || row.firstVisibleItemScrollOffset != 0) {
            if (reduced) row.scrollToItem(first) else row.animateScrollToItem(first)
        }
    }
    // Leaving the row (Down while a film is held) cancels the move: no trap. Only a real had-focus -> lost change counts
    var had by remember { mutableStateOf(false) }
    Box(modifier.width(pageW)) {
        LazyRow(
            state = row,
            horizontalArrangement = Arrangement.spacedBy(ChoiceTokens.GAP),
            contentPadding = PaddingValues(ChoiceTokens.ROOM),
            modifier =
                Modifier
                    .requiredWidth(pageW + ChoiceTokens.ROOM * 2)
                    .onFocusChanged {
                        if (had && !it.hasFocus) onLeave()
                        had = it.hasFocus
                    }.onPreviewKeyEvent { ev ->
                        if (moving == null || ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (ev.key) {
                            Key.DirectionLeft -> {
                                onMove(-1)
                                true // also at the ends: a held film doesn't hand the focus to its neighbour
                            }
                            Key.DirectionRight -> {
                                onMove(1)
                                true
                            }
                            else -> false
                        }
                    }.testTag("jv-steps"),
        ) {
            itemsIndexed(ready, key = { _, e -> e.key }) { i, e ->
                val isLarge = i == at
                val w by animateDpAsState(if (isLarge) largeW else ChoiceTokens.POSTER_W, tween(if (reduced) 0 else 240), label = "jv-film-width")
                Box(Modifier.width(w).height(height).filmFocus(book, e.key) { onSelect(e.key) }) {
                    ReadyTile(
                        e = e,
                        isLarge = isLarge,
                        held = e.key == moving,
                        people = people,
                        clock = clock,
                        zone = zone,
                        modifier =
                            book
                                .spot(Spot.film(e.key))
                                .focusProperties { if (isLarge && moving == null && book.has(Spot.PLAY)) down = book.requester(Spot.PLAY) }
                                .testTag("jv-film-${e.orig}"),
                        onClick = { onOpen(e) },
                        onLongClick = { onHold(e) },
                    )
                    if (isLarge && moving == null) {
                        val toFilm = Modifier.focusProperties { up = book.requester(Spot.film(e.key)) }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            // Above the tile: a TV Surface raises itself while it has the focus, and would cover them
                            modifier = Modifier.zIndex(1f).align(Alignment.BottomStart).padding(start = 14.dp, end = 14.dp, bottom = 14.dp).testTag("jv-buttons"),
                        ) {
                            ChoiceButton(JourneyChoice.playLabel(e.step), Modifier.weight(1f, fill = false).then(book.spot(Spot.PLAY)).then(toFilm).testTag("jv-btn-play"), JtIcons.Play) { onPlay(e) }
                            ChoiceButton("Film details", book.spot(Spot.DETAILS).then(toFilm).testTag("jv-btn-details"), JtIcons.Info) { onOpen(e) }
                            if (JourneyChoice.canMarkWatched(e.step)) ChoiceButton("Mark watched", toFilm.testTag("jv-btn-watched"), JtIcons.Check) { onMark(e) }
                            if (JourneysV1.canSkip(e.step)) ChoiceButton("Skip", book.spot(Spot.SKIP).then(toFilm).testTag("jv-btn-skip")) { onSkip(e) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReadyTile(
    e: JvEntry,
    isLarge: Boolean,
    held: Boolean,
    people: JvPeople?,
    clock: LongState,
    zone: ZoneId,
    modifier: Modifier,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val st = e.step
    val shape = RoundedCornerShape(12.dp)
    Surface(
        onClick = onClick,
        onLongClick = onLongClick,
        shape = ClickableSurfaceDefaults.shape(shape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        border =
            ClickableSurfaceDefaults.border(
                border = Border(BorderStroke(1.dp, if (isLarge) ChoiceTokens.Ivory.copy(alpha = 0.32f) else ChoiceTokens.Hairline), shape = shape),
                focusedBorder = Border(BorderStroke(2.dp, if (held) ChoiceTokens.Jelly else ChoiceTokens.Ivory.copy(alpha = 0.92f)), shape = shape),
            ),
        colors = stillColors(ChoiceTokens.Panel, ChoiceTokens.Panel),
        modifier = modifier.fillMaxSize(),
    ) {
        Box(Modifier.fillMaxSize().clip(shape)) {
            // The poster stays under the wide picture until that is there, and for good when there is none
            val poster = remember(st) { listOfNotNull(st.poster, st.iptv?.poster, st.backdrop, st.iptv?.backdrop) }
            val wide = remember(st) { listOfNotNull(st.backdrop, st.iptv?.backdrop) }
            FilmPicture(poster, Modifier.fillMaxSize())
            if (isLarge) FilmPicture(wide, Modifier.fillMaxSize())
            val shade = if (isLarge) 0.30f else 0.40f
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to ChoiceTokens.Void.copy(alpha = 0.62f), 0.2f to Color.Transparent, shade to Color.Transparent, shade + 0.28f to ChoiceTokens.Void.copy(alpha = 0.82f), 1f to ChoiceTokens.Void.copy(alpha = 0.97f))))
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.align(Alignment.TopStart).padding(14.dp)) {
                Dot(ChoiceTokens.Ready)
                if (isLarge) {
                    Line(JourneyChoice.unseenFor(people), Modifier.testTag("jv-unseen"), color = ChoiceTokens.Ivory, weight = FontWeight.SemiBold)
                    JourneyChoice.others(st, people)?.let { Line(" · $it", Modifier.testTag("jv-others")) }
                } else {
                    Line("Ready", color = ChoiceTokens.Ivory, weight = FontWeight.SemiBold)
                }
            }
            if (held) {
                Text(
                    "◀  ▶",
                    color = ChoiceTokens.Ivory,
                    fontFamily = JellytipFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    modifier = Modifier.align(Alignment.Center).background(ChoiceTokens.Void.copy(alpha = 0.72f), RoundedCornerShape(6.dp)).padding(horizontal = 10.dp, vertical = 4.dp).testTag("jv-held"),
                )
            }
            if (isLarge) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier.align(Alignment.BottomStart).padding(start = 14.dp, end = 14.dp, bottom = 14.dp + ChoiceTokens.BUTTON_H + 10.dp).widthIn(max = 560.dp),
                ) {
                    Text(st.title, color = ChoiceTokens.Ivory, fontFamily = JellytipFontFamily, fontWeight = FontWeight.Bold, fontSize = 28.sp, lineHeight = 31.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("jv-title"))
                    LargeFacts(st, clock, zone)
                    (st.why ?: st.iptv?.overview?.takeIf { it.isNotBlank() })?.let { Line(it, Modifier.testTag("jv-step-why"), lines = 2) }
                }
                if (held) Line("Left and right move it · OK puts it down · Back cancels", Modifier.align(Alignment.BottomStart).padding(start = 14.dp, bottom = 21.dp), color = ChoiceTokens.Ivory)
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp), modifier = Modifier.align(Alignment.BottomStart).padding(14.dp)) {
                    Text(st.title, color = ChoiceTokens.Ivory, fontFamily = JellytipFontFamily, fontWeight = FontWeight.Bold, fontSize = 17.sp, lineHeight = 19.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    JourneyChoice.yearAndLength(st).takeIf { it.isNotEmpty() }?.let { Line(it) }
                    EndsLine(st, clock, zone)
                    val rating = JourneyChoice.rating(st)
                    val others = JourneyChoice.othersShort(st, people)
                    if (rating != null || others != null) FactsText(facts(null, null, rating, others), Modifier)
                }
            }
        }
    }
}

/** One line of facts with the time in gold and the star before the rating. */
private fun facts(
    yearAndLength: String?,
    ends: String?,
    rating: String?,
    last: String?,
): AnnotatedString =
    buildAnnotatedString {
        fun dot() {
            if (length > 0) append(" · ")
        }
        yearAndLength?.takeIf { it.isNotEmpty() }?.let { append(it) }
        ends?.let {
            dot()
            withStyle(SpanStyle(color = ChoiceTokens.Gold, fontWeight = FontWeight.SemiBold)) { append(it) }
        }
        rating?.let {
            dot()
            withStyle(SpanStyle(color = ChoiceTokens.Ink2)) { append("★ ") }
            withStyle(SpanStyle(color = ChoiceTokens.Ivory, fontWeight = FontWeight.SemiBold)) { append(it) }
        }
        last?.let {
            dot()
            append(it)
        }
    }

@Composable
private fun FactsText(
    text: AnnotatedString,
    modifier: Modifier,
    color: Color = ChoiceTokens.Ink2,
) {
    Text(text, color = color, fontFamily = JellytipFontFamily, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = modifier)
}

/** Reads the clock itself: only this line is drawn again when the time moves on. */
@Composable
private fun LargeFacts(
    st: JvStep,
    clock: LongState,
    zone: ZoneId,
) {
    FactsText(facts(JourneyChoice.yearAndLength(st), JourneyChoice.endsAt(st, clock.longValue, zone), JourneyChoice.rating(st), JourneyChoice.source(st)), Modifier.testTag("jv-facts"))
}

@Composable
private fun EndsLine(
    st: JvStep,
    clock: LongState,
    zone: ZoneId,
) {
    JourneyChoice.endsAt(st, clock.longValue, zone)?.let { Line(it, color = ChoiceTokens.Gold, weight = FontWeight.SemiBold) }
}

/** The first of [urls] that can be loaded; nothing when none can. */
@Composable
private fun FilmPicture(
    urls: List<String>,
    modifier: Modifier,
) {
    var failed by remember(urls) { mutableStateOf(emptySet<String>()) }
    val url = urls.firstOrNull { it !in failed } ?: return
    AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Crop, onError = { failed = failed + url }, modifier = modifier)
}

@Composable
private fun Dot(color: Color) {
    Box(Modifier.padding(end = 6.dp).size(6.dp).background(color, CircleShape))
}

@Composable
private fun NothingReady(
    j: JvJourney,
    g: JvGroups,
    isAdmin: Boolean,
    modifier: Modifier,
) {
    val shape = RoundedCornerShape(12.dp)
    val (title, line) = JourneyChoice.nothingReady(g, isAdmin)
    Box(modifier.padding(vertical = ChoiceTokens.ROOM).background(ChoiceTokens.Panel, shape).border(1.dp, ChoiceTokens.Hairline, shape).clip(shape).testTag("jv-nothing-ready")) {
        FilmPicture(remember(j.summary) { listOfNotNull(j.summary.backdrop) }, Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to ChoiceTokens.Void.copy(alpha = 0.3f), 1f to ChoiceTokens.Void.copy(alpha = 0.94f))))
        Column(verticalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.align(Alignment.BottomStart).padding(20.dp)) {
            Line(title, color = ChoiceTokens.Ivory, size = 24.sp, weight = FontWeight.Bold)
            Line(line, size = 14.sp)
        }
    }
}

/** A title with its count over one scrolling line of films. */
@Composable
private fun FilmSection(
    title: String,
    films: List<JvEntry>,
    dot: Color?,
    state: LazyListState,
    width: Dp,
    modifier: Modifier,
    film: @Composable (JvEntry) -> Unit,
) {
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.height(ChoiceTokens.SECTION_TITLE_H)) {
            dot?.let { Dot(it) }
            Line(title, color = ChoiceTokens.Ivory, weight = FontWeight.SemiBold)
            Line(" · ${films.size}")
        }
        val little = with(LocalDensity.current) { remember(this) { LittleScroll(40.dp.toPx()) } }
        CompositionLocalProvider(LocalBringIntoViewSpec provides little) {
            LazyRow(
                state = state,
                horizontalArrangement = Arrangement.spacedBy(ChoiceTokens.GAP),
                contentPadding = PaddingValues(ChoiceTokens.ROOM),
                modifier = Modifier.requiredWidth(width + ChoiceTokens.ROOM * 2),
            ) {
                itemsIndexed(films, key = { _, e -> e.key }) { _, e -> film(e) }
            }
        }
    }
}

@Composable
private fun FilmCard(
    book: FocusBook,
    e: JvEntry,
    modifier: Modifier,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    val st = e.step
    val shape = RoundedCornerShape(9.dp)
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(shape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        border =
            ClickableSurfaceDefaults.border(
                border = Border(BorderStroke(1.dp, ChoiceTokens.Hairline), shape = shape),
                focusedBorder = Border(BorderStroke(2.dp, ChoiceTokens.Ivory.copy(alpha = 0.92f)), shape = shape),
            ),
        colors = stillColors(ChoiceTokens.Panel, ChoiceTokens.Panel2),
        modifier = modifier.height(ChoiceTokens.CARD_H).then(book.spot(Spot.film(e.key))),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp)) {
            Box(Modifier.size(width = 50.dp, height = 38.dp).clip(RoundedCornerShape(5.dp)).background(Color(0xFF222229))) {
                FilmPicture(remember(st) { listOfNotNull(st.backdrop, st.iptv?.backdrop, st.poster, st.iptv?.poster) }, Modifier.fillMaxSize())
            }
            content()
        }
    }
}

@Composable
private fun WatchedText(
    st: JvStep,
    ask: JvAsk?,
    isAdmin: Boolean,
) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Line(st.title, Modifier.weight(1f, fill = false), color = ChoiceTokens.Ivory, weight = FontWeight.Bold)
            JtIcon(JtIcons.Check, tint = ChoiceTokens.Quiet, size = 12.dp)
        }
        when {
            st.source.playable -> FactsText(facts(JourneyChoice.yearAndLength(st), null, JourneyChoice.rating(st), null), Modifier)
            // Seen elsewhere, not here: OK asks for it, as on the films not in the library
            JourneysV1.stepAction(st, isAdmin) == JvStepAction.GET -> Line(if (ask == null) JourneyChoice.REQUEST else JourneysV1.askText(ask))
            else -> Line(listOfNotNull(st.year?.toString(), "Not in library").joinToString(" · "))
        }
    }
}

@Composable
private fun MissingText(
    st: JvStep,
    ask: JvAsk?,
    isAdmin: Boolean,
) {
    val canAsk = JourneysV1.stepAction(st, isAdmin) == JvStepAction.GET
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.weight(1f)) {
            Line(st.title, color = ChoiceTokens.Ivory, weight = FontWeight.Bold)
            if (canAsk && ask != null) {
                // Its own ask only: where it stands, or why it was refused
                Line(JourneysV1.askText(ask), Modifier.testTag("jv-ask"), lines = 2)
            } else {
                JourneyChoice.yearAndLength(st).takeIf { it.isNotEmpty() }?.let { Line(it) }
            }
        }
        if (canAsk) {
            val shape = RoundedCornerShape(7.dp)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                modifier = Modifier.height(25.dp).background(Color.White.copy(alpha = 0.09f), shape).border(1.dp, ChoiceTokens.Hairline, shape).padding(horizontal = 8.dp).testTag("jv-request"),
            ) {
                if (ask == null) JtIcon(JtIcons.Add, tint = ChoiceTokens.Ivory, size = 11.dp)
                Line(JourneyChoice.requestLabel(ask), color = ChoiceTokens.Ivory, weight = FontWeight.SemiBold)
            }
        } else {
            Line(JourneyChoice.noRequest(st, isAdmin), color = ChoiceTokens.Quiet)
        }
    }
}

/** What can be done with the journey itself: one quiet button, its choices in the same place once pressed. */
@Composable
private fun JourneyOptions(
    j: JvJourney,
    book: FocusBook,
    menu: Boolean,
    confirming: Boolean,
    canReorder: Boolean,
    hasOrder: Boolean,
    modifier: Modifier,
    onOpen: () -> Unit,
    onClose: () -> Unit,
    onReorder: () -> Unit,
    onReset: () -> Unit,
    onStatus: (JvBtn) -> Unit,
) {
    val s = j.summary
    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = modifier.testTag("jv-options")) {
        if (confirming) {
            Line("Drop this journey? It leaves your rows; you can still open it from here.", color = ChoiceTokens.Ivory)
        } else if (menu) {
            j.premise?.let { Line(it, Modifier.testTag("jv-premise"), lines = 2) }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            when {
                // The safe choice first
                confirming ->
                    for (b in JourneysV1.pathButtons(s.status, canPlay = false, confirmingDrop = true).reversed()) {
                        val keep = b == JvBtn.DROP_CANCEL
                        ChoiceButton(JourneysV1.btnLabel(b, null), (if (keep) book.spot(Spot.KEEP) else Modifier).testTag(if (keep) "jv-btn-keep" else "jv-btn-drop_confirm")) { onStatus(b) }
                    }
                menu -> {
                    val buttons = JourneysV1.pathButtons(s.status, canPlay = false, confirmingDrop = false)
                    if (canReorder) ChoiceButton("Reorder films", book.spot(Spot.FIRST_OPTION).testTag("jv-btn-reorder"), onClick = onReorder)
                    if (hasOrder) ChoiceButton("Reset order", (if (canReorder) Modifier else book.spot(Spot.FIRST_OPTION)).testTag("jv-btn-reset"), onClick = onReset)
                    buttons.forEachIndexed { i, b ->
                        val first = if (i == 0 && !canReorder && !hasOrder) book.spot(Spot.FIRST_OPTION) else Modifier
                        val drop = if (b == JvBtn.DROP) book.spot(Spot.DROP) else Modifier
                        ChoiceButton(JourneysV1.btnLabel(b, null), first.then(drop).testTag("jv-btn-${b.name.lowercase()}")) { onStatus(b) }
                    }
                    ChoiceButton("Close", (if (buttons.isEmpty() && !canReorder && !hasOrder) book.spot(Spot.FIRST_OPTION) else Modifier).testTag("jv-btn-close"), onClick = onClose)
                }
                else -> {
                    ChoiceButton("Journey options", book.spot(Spot.OPTIONS).testTag("jv-btn-options"), onClick = onOpen)
                    val about = listOfNotNull("In your journeys".takeIf { s.status == "active" }, "Curated".takeIf { s.curated }, j.maxRating?.let { "Rated up to $it" })
                    if (about.isNotEmpty()) Line(about.joinToString(" · "), Modifier.testTag("jv-about"), color = ChoiceTokens.Quiet)
                }
            }
        }
    }
}

/** Colours that stay under focus: a tile with a picture shows focus by its rim, and its text keeps its own colours. */
@Composable
private fun stillColors(
    rest: Color,
    focused: Color,
) = ClickableSurfaceDefaults.colors(
    containerColor = rest,
    contentColor = ChoiceTokens.Ivory,
    focusedContainerColor = focused,
    focusedContentColor = ChoiceTokens.Ivory,
    pressedContainerColor = focused,
    pressedContentColor = ChoiceTokens.Ivory,
)

/** Dark at rest, warm ivory under focus. */
@Composable
private fun ChoiceButton(
    label: String,
    modifier: Modifier = Modifier,
    icon: JtIconData? = null,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(8.dp)
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(shape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.02f),
        colors = JellytipSurfaceFocus.colors(container = ChoiceTokens.Panel2.copy(alpha = 0.92f), content = ChoiceTokens.Ivory),
        border = ClickableSurfaceDefaults.border(border = Border(BorderStroke(1.dp, ChoiceTokens.Hairline), shape = shape)),
        modifier = modifier.height(ChoiceTokens.BUTTON_H),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.align(Alignment.Center).padding(horizontal = 9.dp)) {
            icon?.let { JtIcon(it, size = 12.dp) }
            Text(label, fontFamily = JellytipFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
