package com.github.damontecres.wholphin.jellytip.iptv

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.github.damontecres.wholphin.jellytip.JellytipClock
import com.github.damontecres.wholphin.jellytip.JellytipSurfaceFocus
import com.github.damontecres.wholphin.jellytip.home.JellytipPalette
import com.github.damontecres.wholphin.jellytip.household.Household
import com.github.damontecres.wholphin.jellytip.household.JellytipWatchingAs
import com.github.damontecres.wholphin.jellytip.kit.JtIcon
import com.github.damontecres.wholphin.jellytip.kit.JtIconData
import com.github.damontecres.wholphin.jellytip.kit.JtIcons
import com.github.damontecres.wholphin.ui.theme.JellytipFontFamily
import com.github.damontecres.wholphin.ui.tryRequestFocus
import kotlinx.coroutines.delay
import java.time.ZoneId

private val Amber = Color(0xFFFFA726)
private val Ready = Color(0xFFF2F0EC).copy(alpha = 0.6f)
private val Panel = Color(0xFF111114)
private val Soft = JellytipPalette.Vanilla.copy(alpha = 0.66f)
private const val CLOCK_EVERY_MS = 30_000L

/**
 * A film or episode whose stream failed for good (design "recovery", 26-Dec): the library's own copy first, then another try
 * and Home, and up to three similar titles from the library. The first button has focus. The library's copy can be found a
 * moment later: it then takes the focus, unless a key was pressed meanwhile.
 */
@Composable
internal fun JellytipStreamHelpScreen(
    name: String,
    /** Year, genres. */
    facts: List<String>,
    failed: IptvPlayState.Failed,
    played: Boolean,
    offline: Boolean,
    found: JellytipStreamHelpModel.State,
    startMs: Long?,
    me: String?,
    myId: String?,
    art: String?,
    onPlayOwn: (HelpCopy, Long?) -> Unit,
    onRetry: () -> Unit,
    onHome: () -> Unit,
    /** The next episode's code ("S2 E6") when there is one. */
    next: String? = null,
    onNext: () -> Unit = {},
    onTitle: (HelpTitle) -> Unit,
    modifier: Modifier = Modifier,
    clock: () -> Long = System::currentTimeMillis,
    zone: ZoneId = ZoneId.systemDefault(),
) {
    // The library is on the same connection: with the TV offline it can't play either
    val own = found.own.takeIf { !offline }
    val titles = if (offline) emptyList() else found.titles
    val text = StreamHelp.text(name, failed.cause, failed.message, played, offline, ownCopy = own != null)
    var now by remember { mutableLongStateOf(clock()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(CLOCK_EVERY_MS)
            now = clock()
        }
    }
    val first = remember { FocusRequester() }
    var touched by remember(failed) { mutableStateOf(false) }
    val hasFocus = remember { booleanArrayOf(false) }
    LaunchedEffect(failed, own != null, next != null, titles.map { it.id }) {
        withFrameNanos { }
        // Also after a key press when what he stood on went away: a copy found late takes "Next", a lost network the copy and the films
        if (!touched || !hasFocus[0]) first.tryRequestFocus()
    }
    Column(
        modifier
            .onFocusChanged { hasFocus[0] = it.hasFocus }
            .fillMaxSize()
            .background(JellytipPalette.Night)
            .onPreviewKeyEvent {
                if (it.type == KeyEventType.KeyDown) touched = true
                false
            }.padding(horizontal = 48.dp, vertical = 27.dp)
            .testTag("stream-help"),
    ) {
        Row(Modifier.fillMaxWidth().height(28.dp), verticalAlignment = Alignment.CenterVertically) {
            Line(if (played) "Playback interrupted" else "Playback problem", 14, Soft)
            Spacer(Modifier.weight(1f))
            JellytipWatchingAs(me)
            Spacer(Modifier.width(16.dp))
            Line(JellytipClock.ofMs(now, zone), 14, JellytipPalette.Vanilla)
        }
        Spacer(Modifier.height(10.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(220.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(Panel)
                .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(12.dp)),
        ) {
            (own?.art ?: art)?.let {
                AsyncImage(
                    model = it,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(440.dp),
                )
                Box(
                    Modifier
                        .align(Alignment.CenterEnd)
                        .fillMaxHeight()
                        .width(441.dp)
                        .background(Brush.horizontalGradient(listOf(Panel, Panel.copy(alpha = 0.35f), Color.Transparent))),
                )
            }
            Column(Modifier.fillMaxHeight().width(640.dp).padding(start = 24.dp, top = 20.dp, bottom = 18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Dot(Amber)
                    Line(text.kicker, 14, Amber, FontWeight.Medium)
                    if (facts.isNotEmpty()) Line(" · " + facts.joinToString(" · "), 14, Soft)
                }
                Spacer(Modifier.height(5.dp))
                Line(text.title, if (text.title.length > 44) 20 else 25, JellytipPalette.Vanilla, FontWeight.Bold, lines = 2)
                Spacer(Modifier.height(5.dp))
                Line(text.why, 14, Soft, lines = 2)
                Spacer(Modifier.height(8.dp))
                if (own != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Dot(Ready)
                        Line("In your library", 14, JellytipPalette.Vanilla, FontWeight.Medium)
                        val more = StreamHelp.copyLine(own, startMs, now, zone)
                        if (more.isNotEmpty()) Line(" · $more", 14, Soft)
                    }
                } else if (!offline && (found.looking || found.ownKnown)) {
                    Line(if (found.looking) "Checking your library…" else "Your library has no copy of this.", 14, Soft)
                }
                Spacer(Modifier.weight(1f))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    val retry = failed.canRetry
                    if (own != null) Choice("Play from your library", JtIcons.Play, Modifier.focusRequester(first)) { onPlayOwn(own, startMs) }
                    if (retry) Choice("Try internet TV again", JtIcons.Refresh, if (own == null) Modifier.focusRequester(first) else Modifier, onRetry)
                    // With a library copy the player goes on to the next one by itself
                    if (own == null && next != null) Choice("Next: $next", JtIcons.Next, onClick = onNext)
                    Choice("Back to Home", JtIcons.Back, if (own == null && !retry) Modifier.focusRequester(first) else Modifier, onHome)
                }
            }
        }
        if (titles.isNotEmpty()) {
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Line("Or watch something similar", 16, JellytipPalette.Vanilla, FontWeight.SemiBold)
                Spacer(Modifier.weight(1f))
                Dot(Ready)
                Line(listOfNotNull("In your library", StreamHelp.allFinishBy(titles, now, zone)).joinToString(" · "), 14, Soft)
            }
            Spacer(Modifier.height(9.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(15.dp)) {
                titles.forEach { t ->
                    val others = found.seen?.others(myId, t.id.toString(), t.tmdbId).orEmpty()
                    TitleCard(t, StreamHelp.timeLine(t, now, zone), StreamHelp.factLine(t, me, others, watched = myId?.let { found.seen?.saw(Household.hex(it), t.id.toString(), t.tmdbId) } == true), Modifier.width(278.dp)) { onTitle(t) }
                }
            }
        }
    }
}

@Composable
private fun Line(
    text: String,
    size: Int,
    color: Color,
    weight: FontWeight = FontWeight.Normal,
    modifier: Modifier = Modifier,
    lines: Int = 1,
) = Text(
    text,
    color = color,
    fontFamily = JellytipFontFamily,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = (size * 1.2f).sp,
    maxLines = lines,
    overflow = TextOverflow.Ellipsis,
    modifier = modifier,
)

@Composable
private fun Dot(color: Color) = Box(Modifier.padding(end = 7.dp).size(7.dp).background(color, CircleShape))

@Composable
private fun Choice(
    label: String,
    icon: JtIconData,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(8.dp)
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(shape),
        scale = JellytipSurfaceFocus.scale(),
        colors = JellytipSurfaceFocus.colors(container = Color(0xFF242428)),
        border = JellytipSurfaceFocus.border(shape),
        modifier = modifier.height(40.dp),
    ) {
        Row(
            Modifier.height(40.dp).padding(horizontal = 15.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            JtIcon(icon, size = 16.dp)
            Line(label, 15, Color.Unspecified, FontWeight.Medium)
        }
    }
}

@Composable
private fun TitleCard(
    t: HelpTitle,
    time: String,
    facts: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(10.dp)
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(shape),
        scale = JellytipSurfaceFocus.scale(),
        colors = JellytipSurfaceFocus.colors(container = Panel),
        border = JellytipSurfaceFocus.border(shape),
        modifier = modifier.testTag("stream-help-title"),
    ) {
        Column {
            Box(Modifier.fillMaxWidth().height(92.dp).background(Color(0xFF1E1E22))) {
                t.art?.let { AsyncImage(model = it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
                val run = t.runtimeMs
                if (run != null && t.placeMs > 0) {
                    Box(
                        Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth((t.placeMs.toFloat() / run).coerceIn(0f, 1f))
                            .height(3.dp)
                            .background(JellytipPalette.Jelly),
                    )
                }
            }
            Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Line(t.title, 16, Color.Unspecified, FontWeight.SemiBold, Modifier.weight(1f))
                    t.year?.let { Line("  $it", 13, Color.Unspecified) }
                }
                Line(time, 13, Color.Unspecified)
                Line(facts, 13, Color.Unspecified)
            }
        }
    }
}
