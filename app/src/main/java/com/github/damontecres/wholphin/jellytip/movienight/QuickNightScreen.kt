package com.github.damontecres.wholphin.jellytip.movienight

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.github.damontecres.wholphin.jellytip.JellytipClock
import com.github.damontecres.wholphin.jellytip.JellytipFocus
import com.github.damontecres.wholphin.jellytip.JellytipLayout
import com.github.damontecres.wholphin.jellytip.JellytipSurfaceFocus
import com.github.damontecres.wholphin.jellytip.home.JellytipPalette
import com.github.damontecres.wholphin.jellytip.kit.JtIcon
import com.github.damontecres.wholphin.jellytip.kit.JtIconData
import com.github.damontecres.wholphin.jellytip.kit.JtIcons
import com.github.damontecres.wholphin.ui.theme.JellytipFontFamily
import com.github.damontecres.wholphin.ui.tryRequestFocus
import kotlinx.coroutines.delay

/*
 * The quick version of Movie night (design sprint 26-Dec, "together"): who is watching, when it must finish, three films.
 * The cards belong to their PLACE, not to their film: Pass changes what a card shows while its button stays the same node,
 * so the focus never moves. A place without a film keeps that button too, with another word on it.
 */

/** Pass waits this long after an empty place got a film: the button under the finger had another word a moment ago. */
private const val SETTLE_MS = 500L

/** Where the focus is, for the repair below. Not a state: nothing is drawn from it. */
private class Held {
    var place = -1

    /** Play, not the button beside it. */
    var play = false

    /** The person whose chip has the focus. */
    var person: String? = null

    /** The place whose focus may just have been lost; -1 = none. */
    var repair = -1

    /** Called while the old buttons still stand. */
    fun note(): Int {
        if (place >= 0) repair = place
        return repair
    }

    fun change(
        i: Int,
        isPlay: Boolean,
        on: Boolean,
    ) {
        if (on) {
            place = i
            play = isPlay
        } else if (place == i && play == isPlay) {
            place = -1
        }
    }
}

private val Gold = Color(0xFFE8B838)
/** Critics' stars are ivory: gold is for the person's own stars, places and times. */
private val CriticStar = Color(0xFFF2F0EC).copy(alpha = 0.85f)
private val Ready = Color(0xFFF2F0EC).copy(alpha = 0.6f)
private val CardRest = Color(0xFF111114)
private val CardOn = Color(0xFF18181D)
private val Picked = Color(0xFF222229)
private val Hairline = Color.White.copy(alpha = 0.08f)
private val Edge = Color.White.copy(alpha = 0.16f)
private val Soft = JellytipPalette.Vanilla.copy(alpha = 0.72f)

@Composable
internal fun QuickNightScreen(
    q: QuickState,
    art: (QuickFilm) -> String?,
    onToggle: (String) -> Unit,
    onFinish: (Long?) -> Unit,
    onShort: (Boolean) -> Unit,
    onPlay: (QuickFilm) -> Unit,
    onPass: (Int) -> Unit,
    onAct: (Int) -> Unit,
    onVote: () -> Unit,
    modifier: Modifier = Modifier,
    voteBusy: Boolean = false,
    notice: String? = null,
) {
    val play = remember { List(QuickNight.SLOTS) { FocusRequester() } }
    val side = remember { List(QuickNight.SLOTS) { FocusRequester() } }
    // A key was pressed: from then on the focus belongs to the person, arriving films do not move it
    var touched by remember { mutableStateOf(false) }
    var hasFocus by remember { mutableStateOf(false) }
    val held = remember { Held() }

    val none = q.shown.isEmpty()
    LaunchedEffect(q.load) {
        if (touched) return@LaunchedEffect
        withFrameNanos { }
        val i = (0 until QuickNight.SLOTS).firstOrNull { q.film(it) != null }
        if (i != null) play[i].tryRequestFocus() else side[q.anchor].tryRequestFocus()
    }
    // A late answer can take away the button that has the focus: Play, or the one beside it. It goes to what is left in that
    // place, else to the first place with a button; there always is one, a page without films keeps the anchor's
    val empty = QuickNight.action(q) != null
    val buttons = List(QuickNight.SLOTS) { !q.picking && (q.film(it) != null || (empty && (!none || it == q.anchor))) }
    // Somebody who had left the cards by then keeps their focus: nothing is noted
    remember(q.slots, buttons) { held.note() }
    // A chip goes when its profile turns out to be a kid's: the focus stays in the strip, on the signed-in person
    val mine = remember { FocusRequester() }
    val chips = QuickNight.chips(q)
    val gone = remember(chips) { held.person?.takeIf { p -> chips.none { it.id == p } } }
    LaunchedEffect(chips) {
        if (gone == null) return@LaunchedEffect
        withFrameNanos { }
        if (!hasFocus) (if (chips.any { it.id == q.me }) mine else side[q.anchor]).tryRequestFocus()
    }
    LaunchedEffect(q.slots, buttons) {
        val i = held.repair
        if (i < 0) return@LaunchedEffect
        withFrameNanos { }
        val to = if (buttons[i]) i else buttons.indexOf(true)
        if (!hasFocus) {
            when {
                to >= 0 -> (if (q.film(to) != null) play[to] else side[to]).tryRequestFocus()
                chips.any { it.id == q.me } -> mine.tryRequestFocus()
            }
        }
        held.repair = -1
    }

    Column(
        modifier
            .fillMaxSize()
            .onFocusChanged { hasFocus = it.hasFocus }
            .onPreviewKeyEvent {
                // A fresh press only: the release of the OK that opened this page arrives here too
                if (it.type == KeyEventType.KeyDown && it.nativeKeyEvent.repeatCount == 0) touched = true
                false
            }.padding(start = JellytipLayout.PageStart, top = JellytipLayout.PageTop, end = JellytipLayout.PageEnd, bottom = 22.dp),
    ) {
        // The app's own clock is at the right end of this line
        Line("Movie night", JellytipPalette.Vanilla, size = 22, weight = FontWeight.SemiBold)
        Row(
            Modifier.fillMaxWidth().padding(top = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(Modifier.weight(1f).padding(end = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                Line("Watching", Soft, modifier = Modifier.padding(end = 10.dp))
                Track(Modifier.weight(1f, fill = false)) {
                    chips.forEach { p ->
                        key(p.id) {
                            Chip(
                                p.name,
                                on = p.id in q.chosen,
                                many = true,
                                enabled = QuickNight.canChoose(q, p.id),
                                modifier =
                                    (if (p.id == q.me) Modifier.focusRequester(mine) else Modifier)
                                        .onFocusChanged {
                                            if (it.isFocused) {
                                                held.person = p.id
                                            } else if (held.person == p.id) {
                                                held.person = null
                                            }
                                        }.testTag("quick-person-${p.name}"),
                            ) { onToggle(p.id) }
                        }
                    }
                }
            }
            Track(Modifier.padding(end = 16.dp)) {
                Chip("Under ${QuickNight.SHORT_MIN}m", on = q.short, many = true, modifier = Modifier.testTag("quick-short")) { onShort(!q.short) }
            }
            Line("Finish by", Soft, modifier = Modifier.padding(end = 10.dp))
            Track {
                q.choices.forEachIndexed { i, t ->
                    key(i) { Chip(JellytipClock.ofMs(t, q.zone), on = q.finishBy == t, many = false) { onFinish(t) } }
                }
                Chip("Any time", on = q.finishBy == null, many = false) { onFinish(null) }
            }
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp).height(18.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                buildAnnotatedString {
                    QuickNight.countParts(q).forEach { (text, strong) ->
                        if (strong) withStyle(SpanStyle(color = JellytipPalette.Vanilla, fontWeight = FontWeight.SemiBold)) { append(text) } else append(text)
                    }
                },
                color = Soft,
                fontFamily = JellytipFontFamily,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(end = 16.dp).testTag("quick-counts"),
            )
            (notice ?: QuickNight.note(q))?.let {
                if (notice == null && it.startsWith("Own library")) Box(Modifier.padding(end = 6.dp).size(5.dp).background(Ready, CircleShape))
                Line(it, Soft, modifier = Modifier.testTag("quick-note"))
            }
        }
        if (q.picking) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    for (i in 0 until QuickNight.SLOTS) {
                        key(i) {
                            PickingPlace(Modifier.weight(1f).fillMaxHeight().testTag("quick-picking-$i"))
                        }
                    }
                }
                val pill = RoundedCornerShape(10.dp)
                Box(
                    Modifier
                        .clip(pill)
                        .background(CardOn.copy(alpha = 0.94f))
                        .border(1.dp, Edge, pill)
                        .padding(horizontal = 20.dp, vertical = 10.dp),
                ) {
                    Line(
                        QuickNight.pickingText(q),
                        JellytipPalette.Vanilla,
                        modifier = Modifier.testTag("quick-picking"),
                        size = 15,
                        weight = FontWeight.SemiBold,
                    )
                }
            }
        } else {
            Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                for (i in 0 until QuickNight.SLOTS) {
                    key(i) {
                        // Without any film one place takes the whole width: the one whose button has the focus
                        if (!none || i == q.anchor) {
                            Place(
                                q = q,
                                film = q.film(i),
                                art = art,
                                play = play[i],
                                side = side[i],
                                onFocus = { isPlay, on -> held.change(i, isPlay, on) },
                                onPlay = onPlay,
                                onPass = { onPass(i) },
                                onAct = { onAct(i) },
                                tag = "quick-$i",
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                            )
                        }
                    }
                }
            }
        }
        Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Act(if (voteBusy) "Getting the shortlist…" else "Vote on phones", null, Modifier.testTag("quick-vote"), height = 32, onClick = onVote)
            Line("Everybody votes with a join code; these films come first", Soft)
        }
    }
}

@Composable
private fun Line(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
    size: Int = 13,
    weight: FontWeight = FontWeight.Normal,
) = Text(
    text,
    color = color,
    fontFamily = JellytipFontFamily,
    fontWeight = weight,
    fontSize = size.sp,
    maxLines = 1,
    overflow = TextOverflow.Ellipsis,
    modifier = modifier,
)

/** The strip the chips sit in. More than fit scroll with the focus. */
@Composable
private fun Track(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(10.dp)
    Row(
        modifier
            .clip(shape)
            .background(CardRest)
            .border(1.dp, Hairline, shape)
            .padding(3.dp)
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) { content() }
}

/** A person ([many]: a red tick) or a time (one of them: a gold dot). */
@Composable
private fun Chip(
    label: String,
    on: Boolean,
    many: Boolean,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(7.dp)
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = ClickableSurfaceDefaults.shape(shape),
        // The strip clips: no growth here
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        colors =
            ClickableSurfaceDefaults.colors(
                containerColor = if (on) Picked else Color.Transparent,
                contentColor = if (on) JellytipPalette.Vanilla else Soft,
                focusedContainerColor = JellytipSurfaceFocus.Pastel,
                focusedContentColor = JellytipSurfaceFocus.Ink,
                pressedContainerColor = JellytipSurfaceFocus.Pastel,
                pressedContentColor = JellytipSurfaceFocus.Ink,
                disabledContainerColor = Color.Transparent,
                disabledContentColor = JellytipPalette.Vanilla.copy(alpha = 0.38f),
            ),
        border =
            ClickableSurfaceDefaults.border(
                border = if (on) Border(BorderStroke(1.dp, Edge), shape = shape) else Border.None,
                focusedBorder = Border(BorderStroke(1.5.dp, JellytipFocus.Cream), shape = shape),
            ),
        modifier = modifier.height(30.dp).semantics { selected = on },
    ) {
        val ink = LocalContentColor.current
        Row(
            Modifier.fillMaxHeight().padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val ring = if (on) (if (many) JellytipPalette.Jelly else Gold) else ink.copy(alpha = ink.alpha * 0.5f)
            Box(
                Modifier
                    .size(12.dp)
                    .background(if (on && many) JellytipPalette.Jelly else Color.Transparent, CircleShape)
                    .border(1.2.dp, ring, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                if (on && many) JtIcon(JtIcons.Check, tint = Color.White, size = 9.dp)
                if (on && !many) Box(Modifier.size(5.dp).background(Gold, CircleShape))
            }
            Text(
                label,
                color = ink,
                fontFamily = JellytipFontFamily,
                fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium,
                fontSize = 13.sp,
                maxLines = 1,
            )
        }
    }
}

/** Loading placeholder for one of the three places while picks for the chosen people are on their way. */
@Composable
private fun PickingPlace(modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(12.dp)
    val bar = RoundedCornerShape(4.dp)
    Column(
        modifier
            .clip(shape)
            .background(CardRest)
            .border(1.dp, Hairline, shape),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(1.55f).background(Picked.copy(alpha = 0.6f)))
        Column(
            Modifier.weight(1f).fillMaxWidth().padding(horizontal = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
        ) {
            Box(Modifier.fillMaxWidth(0.72f).height(16.dp).background(Picked, bar))
            Box(Modifier.fillMaxWidth(0.54f).height(11.dp).background(Picked.copy(alpha = 0.7f), bar))
            Box(Modifier.fillMaxWidth(0.42f).height(11.dp).background(Picked.copy(alpha = 0.55f), bar))
        }
        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(Modifier.weight(1f).height(36.dp).background(Picked.copy(alpha = 0.55f), RoundedCornerShape(9.dp)))
            Box(Modifier.size(width = 76.dp, height = 36.dp).background(Picked.copy(alpha = 0.45f), RoundedCornerShape(9.dp)))
        }
    }
}

/** One of the three places: a film, or why there is none. The last button is the same one in both. */
@Composable
private fun Place(
    q: QuickState,
    film: QuickFilm?,
    art: (QuickFilm) -> String?,
    play: FocusRequester,
    side: FocusRequester,
    /** Play (true) or the button beside it, and whether it has the focus. */
    onFocus: (Boolean, Boolean) -> Unit,
    onPlay: (QuickFilm) -> Unit,
    onPass: () -> Unit,
    onAct: () -> Unit,
    tag: String,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(12.dp)
    var inside by remember { mutableStateOf(false) }
    var settled by remember { mutableStateOf(film != null) }
    LaunchedEffect(film != null) {
        if (film != null && !settled) delay(SETTLE_MS)
        settled = film != null
    }
    Column(
        modifier
            .onFocusChanged { inside = it.hasFocus }
            .clip(shape)
            .background(if (inside) CardOn else CardRest)
            .border(1.dp, if (inside) JellytipPalette.Vanilla.copy(alpha = 0.24f) else Hairline, shape),
    ) {
        if (film != null) {
            Film(q, film, art, tag, Modifier.weight(1f))
        } else {
            val (title, text) = QuickNight.emptyText(q)
            Column(
                Modifier.weight(1f).fillMaxWidth().padding(horizontal = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
            ) {
                Text(title, color = JellytipPalette.Vanilla, fontFamily = JellytipFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 18.sp, textAlign = TextAlign.Center)
                Text(text, color = Soft, fontFamily = JellytipFontFamily, fontSize = 13.sp, lineHeight = 18.sp, textAlign = TextAlign.Center)
            }
        }
        val action = if (film == null) QuickNight.action(q) else null
        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        ) {
            if (film != null) {
                Act(
                    "Play now",
                    JtIcons.Play,
                    Modifier
                        .weight(1f)
                        .focusRequester(play)
                        .onFocusChanged { onFocus(true, it.isFocused) }
                        .testTag("$tag-play"),
                    wide = true,
                ) { onPlay(film) }
            }
            val label = if (film != null) "Pass" else action?.let { QuickNight.actionLabel(q, it) }
            if (label != null) {
                Act(
                    label,
                    if (film != null) JtIcons.Close else null,
                    Modifier
                        .focusRequester(side)
                        .onFocusChanged { onFocus(false, it.isFocused) }
                        .testTag("$tag-side"),
                ) {
                    when {
                        film == null -> onAct()
                        settled -> onPass()
                    }
                }
            }
        }
    }
}

@Composable
private fun Film(
    q: QuickState,
    f: QuickFilm,
    art: (QuickFilm) -> String?,
    tag: String,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().aspectRatio(1.55f).background(Picked)) {
            val url = remember(f.id) { art(f) }
            // Keyed by film: the last film's picture never stands above another title
            key(f.id) { AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.74f to Color.Transparent, 1f to CardRest.copy(alpha = 0.9f))))
        }
        Column(Modifier.weight(1f).padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Line(f.name, JellytipPalette.Vanilla, Modifier.weight(1f).padding(end = 8.dp), size = 19, weight = FontWeight.Bold)
                QuickNight.rating(f.rating)?.let {
                    JtIcon(JtIcons.Star, tint = CriticStar, size = 12.dp, on = true, accent = CriticStar)
                    Line(it, JellytipPalette.Vanilla, Modifier.padding(start = 4.dp), weight = FontWeight.SemiBold)
                }
            }
            val facts = listOfNotNull(f.year?.toString(), QuickNight.runtime(f.runMs)).joinToString(" · ")
            val ends = QuickNight.ends(f, q)
            Text(
                buildAnnotatedString {
                    append(facts)
                    if (ends != null) {
                        if (facts.isNotEmpty()) append(" · ")
                        withStyle(SpanStyle(color = JellytipPalette.Vanilla, fontWeight = FontWeight.SemiBold)) { append(ends) }
                    }
                },
                color = Soft,
                fontFamily = JellytipFontFamily,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val late = QuickNight.late(f, q)
            val why = QuickNight.why(f, q)
            (late ?: QuickNight.genreLine(f.genres, why))?.let { Line(it, if (late != null) Gold else Soft) }
            why?.let {
                Line(it, JellytipPalette.Vanilla.copy(alpha = 0.88f), Modifier.testTag("$tag-why"), size = 12, weight = FontWeight.Medium)
            }
        }
    }
}

@Composable
private fun Act(
    label: String,
    icon: JtIconData?,
    modifier: Modifier = Modifier,
    height: Int = 36,
    /** The place it gets is wider than its word: the word sits in the middle. */
    wide: Boolean = false,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(10.dp)
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(shape),
        scale = JellytipSurfaceFocus.scale(),
        colors = JellytipSurfaceFocus.colors(container = Color.White.copy(alpha = 0.1f)),
        border =
            ClickableSurfaceDefaults.border(
                border = Border(BorderStroke(1.dp, Edge), shape = shape),
                focusedBorder = Border(BorderStroke(1.5.dp, JellytipFocus.Cream), shape = shape),
            ),
        modifier = modifier.height(height.dp),
    ) {
        val ink = LocalContentColor.current
        Row(
            (if (wide) Modifier.fillMaxWidth() else Modifier).fillMaxHeight().padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        ) {
            icon?.let { JtIcon(it, tint = ink, size = 14.dp) }
            Text(label, color = ink, fontFamily = JellytipFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 1)
        }
    }
}
