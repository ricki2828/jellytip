package com.github.damontecres.wholphin.jellytip.journeys

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.github.damontecres.wholphin.jellytip.JellytipFocus
import com.github.damontecres.wholphin.jellytip.JellytipSurfaceFocus
import com.github.damontecres.wholphin.ui.theme.JellytipFontFamily
import com.github.damontecres.wholphin.ui.tryRequestFocus

/*
 * Journeys Monograph (System 2030, card D2 "ship with tweaks"; target ~/ai/state/jellytip-tv-2030/ref/s-7a3141c8f9c62c38.jpg).
 * Header line, a cinema frame (the SELECTED step's backdrop, chapter eyebrow, title, why, Play Step N / Details / ⋯) over a
 * filmstrip. Focus moving along the strip scrubs the frame (no OK). OK on a tile opens its details (library / IPTV page; a
 * gettable step opens in-page). Long-press (or ⋯ > Reorder) holds a tile: Left / Right move it, OK drops, Back cancels.
 * Missing steps never show as tiles: one quiet "n not available" at the end of the strip lists them. Pure: state comes in.
 */

internal object MonoTokens {
    val Void = Color(0xFF08080A)
    val Ivory = Color(0xFFF2F0EC)
    val InkSecondary = Color(0xA3F2F0EC)
    val Muted = Color(0x8CF2F0EC)
    val Jelly = Color(0xFFE2264D)
    val Hairline = Color(0x24FFFFFF)
    val Panel = Color(0xFF111114)
    val Thumb = Color(0xFF18181D)

    /** The frame's own aspect (2.39:1); on a 16:9 screen the height cap can make it a little wider. */
    const val ASPECT = 2.39f
    val STRIP_H = 142.dp
    val TILE_W = 110.dp
    val THUMB_H = 60.dp
    val BUTTON_H = 40.dp

    /**
     * The app's clock (TimeDisplay: 18 sp, top-right, its right edge at the page's right edge) sits on the header's line:
     * "12:48 am" is about 72 dp wide on the TV (840-912 dp). The header keeps this much clear at its end.
     */
    val CLOCK_ROOM = 88.dp
}

/** An admin on a gettable step that hasn't been asked for (the old path page's line). */
internal const val GET_HINT = "Not here yet. OK to get it."

/** What sits in the frame instead of the chosen step (Ricki: "click in for more detail"). */
internal enum class JvPanel { NONE, STEP, MISSING }

/** The page's callbacks (the view model; no-ops in the shots). */
internal class JvMonoActions(
    /** Play strip tile [pos] of the journey as the strip orders it ([JourneyOrder.asPlayed]). */
    val play: (JvJourney, Int) -> Unit,
    /** Get it for step [orig] of the server's journey (the /get body checks index + tmdbId). */
    val get: (JvJourney, Int) -> Unit,
    /** Skip step [orig] of the server's journey; returns the key of the film the journey offers now. */
    val skip: (JvJourney, Int) -> String?,
    val action: (JvJourney, String) -> Unit,
    /** A library / IPTV step's own details page. */
    val details: (JvStep) -> Unit,
    /** His order of the strip keys; null = back to the journey's own order. */
    val saveOrder: (List<String>?) -> Unit,
    val focused: (String) -> Unit,
)

@Composable
internal fun JourneyMonograph(
    j: JvJourney,
    order: List<String>?,
    note: String?,
    asks: Map<Int, JvAsk>,
    isAdmin: Boolean,
    restoreKey: String?,
    actions: JvMonoActions,
    confirmingDropAtStart: Boolean = false,
    /** The shots: start with this tile held (move mode). */
    movingAtStart: String? = null,
    /** The shots: start with this step's in-page detail open. */
    panelAtStart: String? = null,
) {
    val s = j.summary
    val parts = remember(j.steps, order) { JourneyOrder.partition(j.steps, order) }
    val serverKeys = remember(j.steps) { JourneyOrder.partition(j.steps, null).strip.map { it.key } }
    // Move mode: a working order and the held tile; saved on OK, dropped on Back
    var draft by remember(s.id) { mutableStateOf(movingAtStart?.let { parts.strip.map { e -> e.key } }) }
    var moving by remember(s.id) { mutableStateOf(movingAtStart) }
    val strip = draft?.let { JourneyOrder.apply(parts.strip, it) } ?: parts.strip
    val tonight = JourneyOrder.tonight(strip, j.pick)
    var selectedKey by remember(s.id) {
        mutableStateOf(
            (panelAtStart ?: movingAtStart ?: restoreKey)?.takeIf { k -> parts.strip.any { it.key == k } }
                ?: JourneyOrder.tonight(parts.strip, j.pick)?.let { parts.strip[it].key }
                ?: parts.strip.firstOrNull()?.key,
        )
    }
    val pos = strip.indexOfFirst { it.key == selectedKey }.takeIf { it >= 0 } ?: (tonight ?: 0)
    val sel = strip.getOrNull(pos)
    var menu by remember(s.id) { mutableStateOf(confirmingDropAtStart) }
    var confirming by remember(s.id) { mutableStateOf(confirmingDropAtStart) }
    var panel by remember(s.id) { mutableStateOf(if (panelAtStart != null) JvPanel.STEP else JvPanel.NONE) }
    // One-shot focus moves: bumped, then a LaunchedEffect places focus after the frame that draws the target
    var toTile by remember { mutableIntStateOf(0) }
    var toFirstAction by remember { mutableIntStateOf(0) }
    var toMore by remember { mutableIntStateOf(0) }
    var toDrop by remember { mutableIntStateOf(0) }
    var toSkip by remember { mutableIntStateOf(0) }
    // The tile Skip was pressed on, until focus is placed again
    var skipPressed by remember(s.id) { mutableStateOf<String?>(null) }
    var toMissing by remember { mutableIntStateOf(0) }

    val reqs = remember(s.id) { HashMap<String, FocusRequester>() }

    fun req(k: String) = reqs.getOrPut(k) { FocusRequester() }

    // Tiles composed right now (a LazyRow drops off-screen ones): a focusProperties target must be attached, or focus search throws
    val attached = remember(s.id) { HashSet<String>() }
    val firstAction = remember { FocusRequester() }
    val playReq = remember { FocusRequester() }
    val skipReq = remember { FocusRequester() }
    val detailsReq = remember { FocusRequester() }
    val moreReq = remember { FocusRequester() }
    val dropReq = remember { FocusRequester() }
    val keepReq = remember { FocusRequester() }
    val missingReq = remember { FocusRequester() }

    fun cancelMove() {
        draft = null
        moving = null
        toTile++
    }

    fun drop() {
        val keys = draft
        draft = null
        moving = null
        if (keys != null) actions.saveOrder(keys.takeIf { it != serverKeys })
        toTile++
    }

    fun startMove(k: String) {
        if (strip.size < 2) return
        menu = false
        confirming = false
        selectedKey = k
        draft = strip.map { it.key }
        moving = k
        toTile++
    }

    fun openDetails(e: JvEntry) {
        selectedKey = e.key
        actions.focused(e.key)
        if (e.step.source.playable) {
            actions.details(e.step)
        } else {
            // The strip (and the focused tile / Details) leave composition: focus goes into the panel, never nowhere
            panel = JvPanel.STEP
            toFirstAction++
        }
    }

    androidx.activity.compose.BackHandler(enabled = moving != null || panel != JvPanel.NONE || menu) {
        when {
            moving != null -> cancelMove()
            panel == JvPanel.MISSING -> {
                panel = JvPanel.NONE
                toMissing++
            }
            panel != JvPanel.NONE -> {
                panel = JvPanel.NONE
                toTile++
            }
            confirming -> {
                confirming = false
                toDrop++
            }
            else -> {
                menu = false
                toMore++
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        MonoHeader(j)
        Spacer(Modifier.height(10.dp))
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val gap = 10.dp
            val stripShown = panel == JvPanel.NONE && (strip.isNotEmpty() || parts.notAvailable.isNotEmpty())
            val frameH: Dp = if (stripShown) min(maxWidth / MonoTokens.ASPECT, maxHeight - MonoTokens.STRIP_H - gap).coerceAtLeast(0.dp) else maxHeight
            Column {
                val panelStep = sel?.takeIf { panel == JvPanel.STEP }
                MonoFrame(
                    // The chosen film's, also behind ⋯: the journey's own picture is another film's
                    art = JourneysV1.heroArt(sel?.step, s),
                    modifier = Modifier.fillMaxWidth().height(frameH),
                ) {
                    when {
                        panel == JvPanel.MISSING -> MissingPanel(parts.notAvailable, firstAction)
                        panelStep != null -> StepPanel(j, panelStep, pos, strip.size, tonight, asks[panelStep.orig], isAdmin, firstAction, actions) {
                            panel = JvPanel.NONE
                            toTile++
                        }
                        else ->
                            FrameBody(
                                j = j,
                                sel = sel,
                                pos = pos,
                                total = strip.size,
                                tonight = tonight,
                                menu = menu,
                                confirming = confirming,
                                hasOrder = order != null,
                                ask = sel?.let { asks[it.orig] },
                                isAdmin = isAdmin,
                                reqs = MonoReqs(firstAction, playReq, skipReq, detailsReq, moreReq, dropReq, keepReq),
                                downTo = {
                                    when {
                                        !stripShown -> null
                                        sel != null -> sel.key.takeIf { it in attached }?.let { req(it) }
                                        strip.isEmpty() -> missingReq
                                        else -> null
                                    }
                                },
                                onPlay = {
                                    sel?.let {
                                        // Back from the player lands on the step he played, even if he never touched the strip
                                        actions.focused(it.key)
                                        actions.play(JourneyOrder.asPlayed(j, strip), pos)
                                    }
                                },
                                onGet = { sel?.let { actions.get(j, it.orig) } },
                                onDetails = { sel?.let { openDetails(it) } },
                                onSkip = {
                                    sel?.let {
                                        skipPressed = it.key
                                        val next = actions.skip(j, it.orig)
                                        // The offered film skipped: on to the one offered instead. Another tile: he stays on it
                                        if (pos == tonight && next != null) {
                                            selectedKey = next
                                            actions.focused(next)
                                        }
                                        toSkip++
                                    }
                                },
                                onMore = {
                                    menu = true
                                    toFirstAction++
                                },
                                onReorder = { sel?.let { startMove(it.key) } },
                                onReset = {
                                    actions.saveOrder(null)
                                    menu = false
                                    toMore++
                                },
                                onCloseMenu = {
                                    menu = false
                                    toMore++
                                },
                                onStatus = { b ->
                                    when (b) {
                                        JvBtn.REMOVE -> actions.action(j, "pause")
                                        JvBtn.ADD_BACK -> actions.action(j, "start")
                                        JvBtn.DROP -> {
                                            confirming = true
                                            toFirstAction++
                                        }
                                        JvBtn.DROP_CONFIRM -> {
                                            confirming = false
                                            menu = false
                                            actions.action(j, "drop")
                                            toMore++
                                        }
                                        JvBtn.DROP_CANCEL -> {
                                            confirming = false
                                            toDrop++
                                        }
                                        JvBtn.PLAY -> Unit
                                    }
                                },
                            )
                    }
                }
                if (stripShown) {
                    Spacer(Modifier.height(gap))
                    MonoStrip(
                        strip = strip,
                        notAvailable = parts.notAvailable.size,
                        selectedKey = sel?.key,
                        tonight = tonight,
                        moving = moving,
                        toView = toSkip,
                        asks = asks,
                        isAdmin = isAdmin,
                        req = ::req,
                        attached = attached,
                        missingReq = missingReq,
                        // Up during the drop confirm lands on the safe choice (Keep it), never on "Yes, drop it"
                        upTo = if (confirming) keepReq else firstAction,
                        onFocus = { e ->
                            skipPressed = null
                            if (moving == null) {
                                selectedKey = e.key
                                actions.focused(e.key)
                            }
                        },
                        onClick = { e -> if (moving != null) drop() else openDetails(e) },
                        onLongClick = { e -> if (moving == null) startMove(e.key) },
                        onMove = { delta ->
                            val d = draft
                            val k = moving
                            if (d != null && k != null) JourneyOrder.move(d, d.indexOf(k), delta)?.takeIf { JourneyOrder.seenStayLast(it, parts.strip) }?.let { draft = it }
                        },
                        onLeave = { if (moving != null) cancelMove() },
                        onMissing = {
                            panel = JvPanel.MISSING
                            toFirstAction++
                        },
                    )
                }
            }
        }
    }

    // First focus: Back from a page lands on the same tile; else Play Step; else tonight's (or the first) tile
    LaunchedEffect(s.id) {
        withFrameNanos { }
        val ok =
            when {
                confirmingDropAtStart -> keepReq.tryRequestFocus()
                panelAtStart != null -> firstAction.tryRequestFocus()
                movingAtStart != null -> req(movingAtStart).tryRequestFocus()
                restoreKey != null && parts.strip.any { it.key == restoreKey } -> req(restoreKey).tryRequestFocus()
                sel?.step?.source?.playable == true -> playReq.tryRequestFocus()
                sel != null -> req(sel.key).tryRequestFocus()
                else -> false
            }
        if (!ok) firstAction.tryRequestFocus()
    }
    if (toTile != 0) {
        LaunchedEffect(toTile) {
            withFrameNanos { }
            sel?.let { req(it.key).tryRequestFocus() } ?: firstAction.tryRequestFocus()
        }
    }
    if (toMissing > 0) {
        LaunchedEffect(toMissing) {
            withFrameNanos { }
            missingReq.tryRequestFocus()
        }
    }
    if (toFirstAction > 0) {
        LaunchedEffect(toFirstAction) {
            withFrameNanos { }
            if (confirming) keepReq.tryRequestFocus() else firstAction.tryRequestFocus()
        }
    }
    if (toMore > 0) {
        LaunchedEffect(toMore) {
            withFrameNanos { }
            moreReq.tryRequestFocus()
        }
    }
    // After a skip focus stays on Skip while the film now shown has one, else it goes to Details: never to Play, or a second OK
    // would start a film. Not before the skip shows: until then this tile still has its button.
    val canSkip = sel?.let { JourneysV1.canSkip(it.step) } == true
    LaunchedEffect(toSkip, sel?.key, canSkip) {
        val pressed = skipPressed ?: return@LaunchedEffect
        if (sel?.key == pressed && canSkip) return@LaunchedEffect
        withFrameNanos { }
        skipPressed = null
        (if (canSkip) skipReq else detailsReq).tryRequestFocus()
    }
    if (toDrop > 0) {
        LaunchedEffect(toDrop) {
            withFrameNanos { }
            dropReq.tryRequestFocus()
        }
    }
}

internal class MonoReqs(
    val first: FocusRequester,
    val play: FocusRequester,
    val skip: FocusRequester,
    val details: FocusRequester,
    val more: FocusRequester,
    val drop: FocusRequester,
    val keep: FocusRequester,
)

@Composable
private fun MonoHeader(j: JvJourney) {
    val s = j.summary
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth().padding(end = MonoTokens.CLOCK_ROOM).testTag("jv-header")) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.weight(1f)) {
            Text(
                "Journeys · ${s.title}",
                color = MonoTokens.Ivory,
                fontFamily = JellytipFontFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 17.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (s.curated) CuratedPill(Modifier.testTag("jv-curated"))
        }
        if (s.status == "active") {
            Text("In your journeys", color = MonoTokens.InkSecondary, fontFamily = JellytipFontFamily, fontSize = 12.sp, maxLines = 1, modifier = Modifier.testTag("jv-yours"))
            Text("·", color = MonoTokens.Muted, fontFamily = JellytipFontFamily, fontSize = 12.sp)
        }
        Text(JourneyOrder.counts(j.steps), color = MonoTokens.Muted, fontFamily = JellytipFontFamily, fontSize = 12.sp, maxLines = 1, modifier = Modifier.testTag("jv-counts"))
    }
}

/** The rounded 2.39:1 frame: the art (cross-faded as focus scrubs), the scrims, and [content] bottom-left. */
@Composable
private fun MonoFrame(
    art: String?,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(14.dp)
    Box(modifier.background(MonoTokens.Panel, shape).border(1.dp, MonoTokens.Hairline, shape).clip(shape).testTag("jv-frame")) {
        Crossfade(targetState = art, animationSpec = tween(280), label = "jv-frame-art") { url ->
            if (url != null) {
                var failed by remember(url) { mutableStateOf(false) }
                if (!failed) AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Crop, alignment = Alignment.TopEnd, onError = { failed = true }, modifier = Modifier.fillMaxSize())
            }
        }
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to MonoTokens.Void.copy(alpha = 0.86f), 0.5f to MonoTokens.Void.copy(alpha = 0.42f), 0.85f to Color.Transparent)))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.35f to Color.Transparent, 1f to MonoTokens.Void.copy(alpha = 0.92f))))
        Box(Modifier.align(Alignment.BottomStart).padding(start = 28.dp, end = 28.dp, bottom = 20.dp)) { content() }
    }
}

@Composable
private fun Eyebrow(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(text, color = MonoTokens.InkSecondary, fontFamily = JellytipFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 11.sp, letterSpacing = 1.2.sp, maxLines = 1, modifier = modifier)
}

@Composable
private fun TitleLine(
    title: String,
    year: Int?,
) {
    Text(
        title + (year?.let { " ($it)" } ?: ""),
        color = MonoTokens.Ivory,
        fontFamily = JellytipFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 30.sp,
        lineHeight = 34.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.testTag("jv-title"),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FrameBody(
    j: JvJourney,
    sel: JvEntry?,
    pos: Int,
    total: Int,
    tonight: Int?,
    menu: Boolean,
    confirming: Boolean,
    hasOrder: Boolean,
    ask: JvAsk?,
    isAdmin: Boolean,
    reqs: MonoReqs,
    /** Down from the actions: the selected tile when it is composed (null = default search). Read at key time. */
    downTo: () -> FocusRequester?,
    onPlay: () -> Unit,
    onGet: () -> Unit,
    onDetails: () -> Unit,
    onSkip: () -> Unit,
    onMore: () -> Unit,
    onReorder: () -> Unit,
    onReset: () -> Unit,
    onCloseMenu: () -> Unit,
    onStatus: (JvBtn) -> Unit,
) {
    val s = j.summary
    val down = Modifier.focusProperties { downTo()?.let { down = it } }
    // The ⋯ actions get the frame's full width (up to six buttons with Reset order) and wrap rather than squeeze
    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.widthIn(max = if (menu) 760.dp else 540.dp)) {
        if (menu || sel == null) {
            // ⋯: the journey itself (premise, rating cap, whose it is) and what can be done with it
            Eyebrow(listOfNotNull(if (s.curated) "CURATED JOURNEY" else "JOURNEY", j.maxRating?.let { "RATED UP TO $it" }).joinToString(" · "), Modifier.testTag("jv-eyebrow"))
            TitleLine(s.title, null)
            j.premise?.let {
                Text(it, color = MonoTokens.Ivory.copy(alpha = 0.86f), fontFamily = JellytipFontFamily, fontSize = 14.sp, lineHeight = 19.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("jv-premise"))
            }
            if (sel == null && !menu) Text("None of these films are here yet.", color = MonoTokens.InkSecondary, fontFamily = JellytipFontFamily, fontSize = 13.sp)
            if (confirming) Text("Drop this journey? It leaves your rows; you can still open it from here.", color = MonoTokens.InkSecondary, fontFamily = JellytipFontFamily, fontSize = 13.sp)
        } else {
            val st = sel.step
            Eyebrow(JourneyOrder.eyebrow(pos, total, tonight, st.seen, st.skipped), Modifier.testTag("jv-eyebrow"))
            TitleLine(st.title, st.year)
            Text(JourneysV1.meta(st), color = MonoTokens.InkSecondary, fontFamily = JellytipFontFamily, fontSize = 12.sp, maxLines = 1, modifier = Modifier.testTag("jv-facts"))
            (st.why ?: st.iptv?.overview?.takeIf { it.isNotBlank() })?.let {
                Text(it, color = MonoTokens.Ivory.copy(alpha = 0.86f), fontFamily = JellytipFontFamily, fontSize = 14.sp, lineHeight = 19.sp, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("jv-step-why"))
            }
            // This step's own status only: its ask (asks[orig]), never the page-wide last-ask `note` (one step's ask must not show on
            // another). Every note comes from an ask, so each ask's text still shows, on its own step.
            val line =
                when {
                    // An admin is told what OK does (the old page's wording); "an admin can get it" is the non-admin's line
                    JourneysV1.stepAction(st, isAdmin) == JvStepAction.GET -> ask?.let { JourneysV1.askText(it) } ?: GET_HINT
                    !st.source.playable -> JourneysV1.missingReason(st)
                    else -> null
                }
            line?.let { Text(it, color = MonoTokens.InkSecondary, fontFamily = JellytipFontFamily, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("jv-step-get")) }
        }
        Spacer(Modifier.height(4.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.focusGroup().testTag("jv-path-buttons")) {
            if (menu || sel == null) {
                var first = true

                fun fm(tag: String): Modifier = (if (first) Modifier.focusRequester(reqs.first) else Modifier).also { first = false }.then(down).testTag(tag)
                if (!confirming && sel != null && total > 1) GhostButton("Reorder steps", fm("jv-btn-reorder"), onReorder)
                if (!confirming && hasOrder) GhostButton("Reset order", fm("jv-btn-reset"), onReset)
                for (b in JourneysV1.pathButtons(s.status, canPlay = false, confirmingDrop = confirming)) {
                    val tag =
                        when (b) {
                            JvBtn.DROP_CANCEL -> "jv-btn-keep"
                            else -> "jv-btn-${b.name.lowercase()}"
                        }
                    val m =
                        when (b) {
                            JvBtn.DROP -> fm(tag).focusRequester(reqs.drop)
                            JvBtn.DROP_CANCEL -> fm(tag).focusRequester(reqs.keep)
                            else -> fm(tag)
                        }
                    GhostButton(JourneysV1.btnLabel(b, null), m) { onStatus(b) }
                }
                if (menu && !confirming) GhostButton("Close", fm("jv-btn-close"), onCloseMenu)
                if (!menu) RoundMore(Modifier.focusRequester(reqs.more).then(if (first) Modifier.focusRequester(reqs.first) else Modifier).then(down).testTag("jv-btn-more"), onMore)
            } else {
                val st = sel.step
                val act = JourneysV1.stepAction(st, isAdmin)
                // The first action owns [reqs.first]: Up from the strip lands there
                when (act) {
                    JvStepAction.PLAY ->
                        PlayPill("Play Step ${pos + 1}", Modifier.focusRequester(reqs.first).focusRequester(reqs.play).then(down).testTag("jv-btn-play"), onPlay)
                    JvStepAction.GET ->
                        PlayPill(JourneyOrder.getPillLabel(ask), Modifier.focusRequester(reqs.first).then(down).testTag("jv-btn-get"), onGet, icon = false)
                    JvStepAction.NONE -> Unit
                }
                GhostButton("Details", (if (act == JvStepAction.NONE) Modifier.focusRequester(reqs.first) else Modifier).focusRequester(reqs.details).then(down).testTag("jv-btn-details"), onDetails)
                if (JourneysV1.canSkip(st)) GhostButton("Skip", Modifier.focusRequester(reqs.skip).then(down).testTag("jv-btn-skip"), onSkip)
                RoundMore(Modifier.focusRequester(reqs.more).then(down).testTag("jv-btn-more"), onMore)
            }
        }
    }
}

/** A gettable step opened in-page: everything known about it and, for an admin, Get it. */
@Composable
private fun StepPanel(
    j: JvJourney,
    e: JvEntry,
    pos: Int,
    total: Int,
    tonight: Int?,
    ask: JvAsk?,
    isAdmin: Boolean,
    first: FocusRequester,
    actions: JvMonoActions,
    onClose: () -> Unit,
) {
    val st = e.step
    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.widthIn(max = 560.dp).testTag("jv-step-panel")) {
        Eyebrow(JourneyOrder.eyebrow(pos, total, tonight, st.seen, st.skipped))
        TitleLine(st.title, st.year)
        Text(JourneysV1.meta(st), color = MonoTokens.InkSecondary, fontFamily = JellytipFontFamily, fontSize = 13.sp, maxLines = 1)
        st.why?.let { Text(it, color = MonoTokens.Ivory.copy(alpha = 0.88f), fontFamily = JellytipFontFamily, fontSize = 15.sp, lineHeight = 21.sp, maxLines = 4, overflow = TextOverflow.Ellipsis) }
        st.iptv?.overview?.takeIf { it.isNotBlank() && it != st.why }?.let {
            Text(it, color = MonoTokens.InkSecondary, fontFamily = JellytipFontFamily, fontSize = 13.sp, lineHeight = 18.sp, maxLines = 4, overflow = TextOverflow.Ellipsis)
        }
        val canGet = JourneysV1.stepAction(st, isAdmin) == JvStepAction.GET
        val status = if (canGet) ask?.let { JourneysV1.askText(it) } ?: GET_HINT else JourneysV1.missingReason(st)
        status?.let { Text(it, color = MonoTokens.Ivory, fontFamily = JellytipFontFamily, fontWeight = FontWeight.Medium, fontSize = 13.sp, maxLines = 2, modifier = Modifier.testTag("jv-panel-status")) }
        Spacer(Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (canGet) PlayPill(JourneyOrder.getPillLabel(ask), Modifier.focusRequester(first).testTag("jv-panel-get"), { actions.get(j, e.orig) }, icon = false)
            GhostButton("Back to the journey", (if (canGet) Modifier else Modifier.focusRequester(first)).testTag("jv-panel-close")) {
                actions.focused(e.key)
                onClose() // same as Back
            }
        }
    }
}

/** "n not available": the steps that are not in the library, not on TV and can't be fetched, with why. */
@Composable
private fun MissingPanel(
    entries: List<JvEntry>,
    first: FocusRequester,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.widthIn(max = 620.dp).testTag("jv-missing-panel")) {
        Eyebrow("NOT AVAILABLE · ${entries.size}")
        Text("Not here, and can't be fetched", color = MonoTokens.Ivory, fontFamily = JellytipFontFamily, fontWeight = FontWeight.Bold, fontSize = 22.sp)
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.height(min(220.dp, (entries.size * 52).dp))) {
            itemsIndexed(entries, key = { _, e -> e.key }) { i, e ->
                val shape = RoundedCornerShape(8.dp)
                Surface(
                    onClick = {},
                    shape = ClickableSurfaceDefaults.shape(shape),
                    scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
                    colors = JellytipSurfaceFocus.colors(container = Color.White.copy(alpha = 0.05f), content = MonoTokens.Ivory),
                    modifier = (if (i == 0) Modifier.focusRequester(first) else Modifier).fillMaxWidth(),
                ) {
                    Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                        Text(e.step.title + (e.step.year?.let { " ($it)" } ?: ""), fontFamily = JellytipFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        JourneysV1.missingReason(e.step)?.let { Text(it, fontFamily = JellytipFontFamily, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.graphicsLayer { alpha = 0.72f }) }
                    }
                }
            }
        }
    }
}

@Composable
private fun MonoStrip(
    strip: List<JvEntry>,
    notAvailable: Int,
    selectedKey: String?,
    tonight: Int?,
    moving: String?,
    /** Bumped when the page chose another tile by itself: it is brought into view (Down from the buttons lands on it). */
    toView: Int,
    asks: Map<Int, JvAsk>,
    isAdmin: Boolean,
    req: (String) -> FocusRequester,
    attached: MutableSet<String>,
    missingReq: FocusRequester,
    upTo: FocusRequester,
    onFocus: (JvEntry) -> Unit,
    onClick: (JvEntry) -> Unit,
    onLongClick: (JvEntry) -> Unit,
    onMove: (Int) -> Unit,
    onLeave: () -> Unit,
    onMissing: () -> Unit,
) {
    val row = rememberLazyListState(initialFirstVisibleItemIndex = (strip.indexOfFirst { it.key == selectedKey } - 2).coerceAtLeast(0))
    // The held tile stays in view while it moves
    val heldAt = moving?.let { k -> strip.indexOfFirst { it.key == k } } ?: -1

    suspend fun bringIntoView(at: Int) {
        if (at < 0) return
        val visible = row.layoutInfo.visibleItemsInfo
        val v = visible.firstOrNull { it.index == at }
        val vp = row.layoutInfo.viewportEndOffset
        if (v == null || v.offset < 0 || v.offset + v.size > vp) row.animateScrollToItem((at - 1).coerceAtLeast(0))
    }
    LaunchedEffect(heldAt) { bringIntoView(heldAt) }
    LaunchedEffect(toView) { if (toView > 0) bringIntoView(strip.indexOfFirst { it.key == selectedKey }) }
    val up = Modifier.focusProperties { up = upTo }
    // Leaving the strip (Up / Down while a tile is held) cancels the move: no focus trap. Only a real had-focus -> lost change counts.
    var had by remember { mutableStateOf(false) }
    LazyRow(
        state = row,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp),
        modifier =
            Modifier
                .fillMaxWidth()
                .height(MonoTokens.STRIP_H)
                .focusGroup()
                .onFocusChanged {
                    if (had && !it.hasFocus) onLeave()
                    had = it.hasFocus
                }
                // Move mode: Left / Right move the held tile, at the row (an ancestor of every tile, ahead of the tile's own handling)
                .onPreviewKeyEvent { ev ->
                    if (moving == null || ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (ev.key) {
                        Key.DirectionLeft -> {
                            onMove(-1)
                            true // consumed at the ends too: a held tile doesn't hand focus to its neighbour
                        }
                        Key.DirectionRight -> {
                            onMove(1)
                            true
                        }
                        else -> false
                    }
                }.testTag("jv-steps"),
    ) {
        itemsIndexed(strip, key = { _, e -> e.key }) { i, e ->
            val held = e.key == moving
            androidx.compose.runtime.DisposableEffect(e.key) {
                attached += e.key
                onDispose { attached -= e.key }
            }
            StripTile(
                e = e,
                number = i + 1,
                mark = JourneyOrder.mark(e, i, tonight),
                askLabel = JourneyOrder.getMarkLabel(isAdmin, asks[e.orig]),
                selected = e.key == selectedKey,
                held = held,
                modifier =
                    Modifier
                        .focusRequester(req(e.key))
                        .then(up)
                        .onFocusChanged { if (it.isFocused) onFocus(e) }
                        .testTag("jv-tile-${e.orig}"),
                onClick = { onClick(e) },
                onLongClick = { onLongClick(e) },
            )
        }
        if (notAvailable > 0 && moving == null) {
            item(key = "jv-not-available") {
                val shape = RoundedCornerShape(10.dp)
                Surface(
                    onClick = onMissing,
                    shape = ClickableSurfaceDefaults.shape(shape),
                    scale = ClickableSurfaceDefaults.scale(focusedScale = JellytipFocus.SCALE),
                    border = JellytipSurfaceFocus.border(shape),
                    colors = JellytipSurfaceFocus.colors(container = Color.Transparent, content = MonoTokens.Muted),
                    modifier = Modifier.focusRequester(missingReq).then(up).width(80.dp).height(MonoTokens.STRIP_H - 12.dp).testTag("jv-not-available"),
                ) {
                    Text(
                        JourneyOrder.notAvailableLine(notAvailable).orEmpty(),
                        fontFamily = JellytipFontFamily,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        maxLines = 2,
                        modifier = Modifier.align(Alignment.Center).padding(horizontal = 10.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun StripTile(
    e: JvEntry,
    number: Int,
    mark: JvMark,
    askLabel: String?,
    selected: Boolean,
    held: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val st = e.step
    var focused by remember { mutableStateOf(false) }
    // Seen / skipped: only the picture dims (the words and the mark stay readable), full again under focus
    val artAlpha = if (mark == JvMark.SEEN) 0.45f else if (mark == JvMark.SKIPPED) 0.6f else 1f
    val shape = RoundedCornerShape(10.dp)
    // The next one when one can't be loaded: a library film's own backdrop is only known to be missing once it is asked for
    val stills = listOfNotNull(st.backdrop, st.iptv?.backdrop, st.poster, st.iptv?.poster)
    Surface(
        onClick = onClick,
        onLongClick = onLongClick,
        shape = ClickableSurfaceDefaults.shape(shape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = JellytipFocus.SCALE),
        border =
            ClickableSurfaceDefaults.border(
                border = Border(BorderStroke(1.dp, if (selected) MonoTokens.Ivory.copy(alpha = 0.5f) else MonoTokens.Hairline), shape = shape),
                focusedBorder = Border(BorderStroke(if (held) 2.dp else 1.5.dp, if (held) MonoTokens.Jelly else JellytipFocus.Cream.copy(alpha = 0.92f)), shape = shape),
            ),
        colors =
            ClickableSurfaceDefaults.colors(
                containerColor = Color.White.copy(alpha = 0.03f),
                focusedContainerColor = Color.White.copy(alpha = 0.08f),
                contentColor = MonoTokens.Ivory,
                focusedContentColor = MonoTokens.Ivory,
            ),
        modifier =
            modifier
                .onFocusChanged { focused = it.isFocused }
                .width(MonoTokens.TILE_W),
    ) {
        Column(Modifier.padding(6.dp)) {
            Box(Modifier.fillMaxWidth().height(MonoTokens.THUMB_H).background(MonoTokens.Thumb, RoundedCornerShape(6.dp)).clip(RoundedCornerShape(6.dp))) {
                var failed by remember(stills) { mutableStateOf(emptySet<String>()) }
                val still = stills.firstOrNull { it !in failed }
                if (still != null) {
                    AsyncImage(model = still, contentDescription = null, contentScale = ContentScale.Crop, onError = { failed = failed + still }, modifier = Modifier.fillMaxSize().graphicsLayer { alpha = if (focused) 1f else artAlpha })
                }
                Text(
                    JourneyOrder.two(number),
                    color = MonoTokens.Ivory,
                    fontFamily = JellytipFontFamily,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 10.sp,
                    modifier = Modifier.align(Alignment.TopStart).padding(5.dp).background(MonoTokens.Void.copy(alpha = 0.7f), RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 1.dp),
                )
                if (held) {
                    Text("◀  ▶", color = MonoTokens.Ivory, fontFamily = JellytipFontFamily, fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.align(Alignment.Center).background(MonoTokens.Void.copy(alpha = 0.7f), RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 2.dp).testTag("jv-held"))
                }
                MarkChip(mark, askLabel, Modifier.align(Alignment.BottomEnd).padding(5.dp))
            }
            Spacer(Modifier.height(6.dp))
            // two lines always reserved, so year and runtime line up across the strip
            Text(st.title, color = if (artAlpha < 1f && !focused) MonoTokens.InkSecondary else MonoTokens.Ivory, fontFamily = JellytipFontFamily, fontWeight = FontWeight.Medium, fontSize = 13.sp, lineHeight = 16.sp, letterSpacing = 0.sp, minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(JourneyOrder.tileMeta(st), color = MonoTokens.Muted, fontFamily = JellytipFontFamily, fontSize = 11.sp, maxLines = 1)
        }
    }
}

/** The one status mark: TONIGHT (red chip), Seen (tick), Skipped, + Get (or the ask's state); nothing for plain library / IPTV. */
@Composable
private fun MarkChip(
    mark: JvMark,
    askLabel: String?,
    modifier: Modifier,
) {
    when (mark) {
        JvMark.TONIGHT ->
            Text("TONIGHT", color = MonoTokens.Ivory, fontFamily = JellytipFontFamily, fontWeight = FontWeight.Bold, fontSize = 9.sp, letterSpacing = 0.8.sp, modifier = modifier.background(MonoTokens.Jelly, RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 2.dp).testTag("jv-mark-tonight"))
        JvMark.SEEN ->
            Text("✓", color = MonoTokens.Void, fontFamily = JellytipFontFamily, fontWeight = FontWeight.Bold, fontSize = 10.sp, modifier = modifier.size(18.dp).background(MonoTokens.Ivory, CircleShape).padding(top = 1.dp).testTag("jv-mark-seen"), textAlign = TextAlign.Center)
        JvMark.SKIPPED ->
            Text("Skipped", color = MonoTokens.Ivory, fontFamily = JellytipFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 10.sp, maxLines = 1, modifier = modifier.background(MonoTokens.Void.copy(alpha = 0.72f), RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 2.dp).testTag("jv-mark-skipped"))
        JvMark.GET ->
            Text(askLabel.orEmpty(), color = MonoTokens.Ivory, fontFamily = JellytipFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 10.sp, maxLines = 1, modifier = modifier.background(MonoTokens.Void.copy(alpha = 0.72f), RoundedCornerShape(4.dp)).border(1.dp, MonoTokens.Hairline, RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 2.dp).testTag("jv-mark-get"))
        JvMark.NONE -> Unit
    }
}

/** The warm ivory pill (as Tonight's Stage Play, slice 1). */
@Composable
private fun PlayPill(
    label: String,
    modifier: Modifier,
    onClick: () -> Unit,
    icon: Boolean = true,
) {
    val pill = RoundedCornerShape(8.dp)
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(pill),
        scale = ClickableSurfaceDefaults.scale(focusedScale = JellytipFocus.SCALE),
        colors =
            ClickableSurfaceDefaults.colors(
                containerColor = MonoTokens.Ivory.copy(alpha = 0.92f),
                contentColor = MonoTokens.Void,
                focusedContainerColor = MonoTokens.Ivory,
                focusedContentColor = MonoTokens.Void,
                pressedContainerColor = MonoTokens.Ivory,
                pressedContentColor = MonoTokens.Void,
            ),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(2.dp, MonoTokens.Ivory), inset = (-3).dp, shape = pill)),
        modifier = modifier.height(MonoTokens.BUTTON_H),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.align(Alignment.Center).padding(horizontal = 18.dp)) {
            if (icon) Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
            Text(label, fontFamily = JellytipFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 260.dp))
        }
    }
}

/** A ghost button: hairline at rest, warm ivory under focus. */
@Composable
private fun GhostButton(
    label: String,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val pill = RoundedCornerShape(8.dp)
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(pill),
        scale = ClickableSurfaceDefaults.scale(focusedScale = JellytipFocus.SCALE),
        colors = JellytipSurfaceFocus.colors(container = Color.Black.copy(alpha = 0.35f), content = MonoTokens.Ivory),
        border =
            ClickableSurfaceDefaults.border(
                border = Border(BorderStroke(1.dp, MonoTokens.Hairline), shape = pill),
                focusedBorder = Border(BorderStroke(2.dp, MonoTokens.Ivory), inset = (-3).dp, shape = pill),
            ),
        modifier = modifier.height(MonoTokens.BUTTON_H),
    ) {
        Text(label, fontFamily = JellytipFontFamily, fontWeight = FontWeight.Medium, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.align(Alignment.Center).widthIn(max = 240.dp).padding(horizontal = 16.dp))
    }
}

@Composable
private fun RoundMore(
    modifier: Modifier,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(CircleShape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = JellytipFocus.SCALE),
        colors = JellytipSurfaceFocus.colors(container = Color.Black.copy(alpha = 0.35f), content = MonoTokens.Ivory),
        border =
            ClickableSurfaceDefaults.border(
                border = Border(BorderStroke(1.dp, MonoTokens.Hairline), shape = CircleShape),
                focusedBorder = Border(BorderStroke(2.dp, MonoTokens.Ivory), inset = (-3).dp, shape = CircleShape),
            ),
        modifier = modifier.size(MonoTokens.BUTTON_H),
    ) {
        Text("⋯", fontFamily = JellytipFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 18.sp, modifier = Modifier.align(Alignment.Center))
    }
}
