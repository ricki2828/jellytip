package com.github.damontecres.wholphin.jellytip.channels

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.github.damontecres.wholphin.jellytip.JellytipClock
import com.github.damontecres.wholphin.jellytip.JellytipLayout
import com.github.damontecres.wholphin.jellytip.JellytipSurfaceFocus
import com.github.damontecres.wholphin.jellytip.debug.JellytipTrace
import com.github.damontecres.wholphin.jellytip.home.JellytipPalette
import com.github.damontecres.wholphin.jellytip.home.JellytipTrailerControl
import com.github.damontecres.wholphin.jellytip.household.JellytipWatchingAs
import com.github.damontecres.wholphin.jellytip.jellytipBottomFade
import com.github.damontecres.wholphin.jellytip.kit.JtIcon
import com.github.damontecres.wholphin.jellytip.kit.JtIconData
import com.github.damontecres.wholphin.jellytip.kit.JtIcons
import com.github.damontecres.wholphin.jellytip.stage.JellytipStageRules
import com.github.damontecres.wholphin.services.ImageUrlService
import com.github.damontecres.wholphin.services.NavigationManager
import com.github.damontecres.wholphin.ui.nav.Destination
import com.github.damontecres.wholphin.ui.theme.JellytipFontFamily
import com.github.damontecres.wholphin.ui.tryRequestFocus
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.ZoneId
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.jellyfin.sdk.model.api.ImageType
import timber.log.Timber

/*
 * My Channels on the TV (design "channels", 26-Dec; web screens/Channels.tsx). Left: the always-on channels, numbered from
 * 101, with what the clock says is on. Right: the focused channel with its three buttons and what comes next. Up / Down moves
 * between channels without opening anything (one IPTV connection: nothing streams until OK).
 *
 * OK on a channel joins mid-programme at the clock's offset, except on a channel with a saved place: there it goes to the
 * buttons, so the place is never lost by accident. Hold OK starts the programme from the beginning. The saved place is where
 * this person last was on the channel (ChannelPlaces, this TV only). A library item is opened with the channel's next item
 * queued after it (the existing "Play both" queue); IPTV items open in the IPTV player at the offset.
 *
 * Not ported: zapping channels with Up/Down inside the player (it would collide with live-TV zapping) and chaining past the
 * queued next item.
 */

data class ChannelRow(
    val def: ChannelDef,
    val number: Int,
    val sched: Sched,
)

@HiltViewModel
class JellytipMyChannelsViewModel
    @Inject
    constructor(
        private val service: JellytipChannelsService,
        private val images: ImageUrlService,
        val navigationManager: NavigationManager,
    ) : ViewModel() {
        data class State(
            val loading: Boolean = true,
            val failed: Boolean = false,
            val defs: List<ChannelDef> = emptyList(),
            val pools: Map<String, List<ChanItem>> = emptyMap(),
        )

        private val _state = MutableStateFlow(State())
        val state: StateFlow<State> = _state

        /** The channel last tuned: focus returns to it. */
        var lastId: String? = null

        fun load(fresh: Boolean = false) {
            viewModelScope.launch {
                val r = runCatching { service.all(fresh) }.onFailure { Timber.w(it, "my channels") }.getOrNull()
                _state.value =
                    if (r == null) {
                        _state.value.copy(loading = false, failed = _state.value.defs.isEmpty())
                    } else {
                        val pools = r.second.mapValues { (id, l) -> Channels.poolOf(l, Channels.channelById(id, r.first)) }
                        State(loading = false, defs = r.first.filter { Channels.channelViable(pools[it.id].orEmpty()) }, pools = pools)
                    }
            }
        }

        fun rows(nowMs: Long): List<ChannelRow> {
            val s = _state.value
            return s.defs.mapIndexed { i, d -> ChannelRow(d, 101 + i, Channels.schedule(s.pools[d.id].orEmpty(), d.id, nowMs, ChannelGuide.SLOTS)) }
        }

        fun art(it: ChanItem?): String? {
            if (it == null) return null
            if (Channels.isIptvId(it.id)) return it.art
            val uuid = uuid(it.id) ?: return null
            return images.getItemImageUrl(uuid, ImageType.BACKDROP, maxWidth = 1280)
        }

        fun tune(
            row: ChannelRow,
            fromStart: Boolean,
        ) {
            // The list redraws every 15 s: take the clock again so the join offset is exact
            val sched = Channels.schedule(_state.value.pools[row.def.id].orEmpty(), row.def.id, System.currentTimeMillis(), 3)
            val t = (if (fromStart) Channels.fromStartTarget(sched.slots) else Channels.tuneTarget(sched.slots, sched.offsetS)) ?: return
            open(row, t, "fromStart=$fromStart")
        }

        /** Home's row: a channel with a saved place opens the guide on it, where he chooses; the others join live. */
        fun okOnHome(row: ChannelRow) {
            if (saved(row) != null) navigationManager.navigateTo(Destination.JellytipMyChannels(row.def.id)) else tune(row, fromStart = false)
        }

        /** The channel's saved place; null when there is none. */
        fun saved(row: ChannelRow): SavedPlace? = ChannelGuide.saved(JellytipChannelPlaces.of(service.userId(), row.def.id), _state.value.pools[row.def.id].orEmpty())

        fun resume(row: ChannelRow) {
            val saved = saved(row) ?: return tune(row, fromStart = false)
            open(row, ChannelGuide.resumeTarget(saved, row.sched.slots), "saved place")
        }

        val me: String? get() = service.userName()

        private val _marks = MutableStateFlow<Map<String, ChannelMark>>(emptyMap())

        /** What this person has seen of the titles coming up. */
        val marks: StateFlow<Map<String, ChannelMark>> = _marks

        suspend fun loadMarks(ids: List<String>) {
            val got =
                try {
                    service.marks(ids)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Timber.w(e, "my channels: marks")
                    return
                }
            _marks.value = _marks.value + got
        }

        private fun open(
            row: ChannelRow,
            t: Target,
            how: String,
        ) {
            lastId = row.def.id
            JellytipChannelPlaces.tune(service.userId(), row.def.id, t.id)
            JellytipTrailerControl.stop()
            JellytipTrace.log("channels", "tune ${row.def.id} ${t.id} at ${t.startS}s $how")
            val dest =
                when {
                    Channels.isIptvEpisodeId(t.id) && t.seriesId != null ->
                        Destination.JellytipIptvPlay(title = t.title, seriesId = t.seriesId, episodeId = t.id, resumeMs = t.startS * 1000, channel = true)
                    Channels.isIptvId(t.id) -> Destination.JellytipIptvPlay(title = t.title, vodId = t.id, resumeMs = t.startS * 1000, channel = true)
                    else -> {
                        val id = uuid(t.id) ?: return
                        val then = t.thenId?.takeIf { !Channels.isIptvId(it) }?.let { uuid(it)?.toString() }
                        Destination.Playback(id, t.startS * 1000, jellytipThenItemId = then, channel = true)
                    }
                }
            navigationManager.navigateTo(dest, "my channels ${row.def.id}")
        }

        private fun uuid(hex: String): UUID? =
            runCatching {
                if (hex.length != 32) return null
                UUID.fromString("${hex.substring(0, 8)}-${hex.substring(8, 12)}-${hex.substring(12, 16)}-${hex.substring(16, 20)}-${hex.substring(20)}")
            }.getOrNull()
    }

internal fun leftText(
    slot: Slot?,
    nowMs: Long,
): String {
    slot ?: return ""
    val mins = ((slot.endMs - nowMs) / 60_000L).coerceAtLeast(0)
    return JellytipStageRules.runtime(mins.toInt())?.let { "$it left" } ?: "ending"
}

internal fun hm(ms: Long) = JellytipClock.ofMs(ms)

@Composable
fun JellytipMyChannelsPage(
    modifier: Modifier = Modifier,
    /** The channel to open on (from Home). */
    channelId: String? = null,
    viewModel: JellytipMyChannelsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsState()
    val marks by viewModel.marks.collectAsState()
    val placesVersion by JellytipChannelPlaces.version.collectAsState()
    LaunchedEffect(Unit) { viewModel.load() }
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(15_000)
            value = System.currentTimeMillis()
        }
    }
    val rows = remember(state.defs, state.pools, now) { viewModel.rows(now) }
    val saved = remember(rows, placesVersion) { rows.mapNotNull { r -> viewModel.saved(r)?.let { r.def.id to it } }.toMap() }
    MyChannelsGuide(
        rows = rows,
        nowMs = now,
        saved = saved,
        marks = marks,
        me = viewModel.me,
        lastId = viewModel.lastId ?: channelId,
        note =
            when {
                state.loading && rows.isEmpty() -> "Tuning your channels…"
                state.failed -> "Couldn't load your channels. Check the server and come back."
                rows.isEmpty() -> "Not enough in your library for any channel yet."
                else -> null
            },
        art = viewModel::art,
        onNext = { viewModel.loadMarks(it) },
        onResume = viewModel::resume,
        onTune = viewModel::tune,
        modifier = modifier,
    )
}

private val Gold = Color(0xFFFFC145)
private val Panel = Color(0xFF121215)
private val PanelOn = Color(0xFF18181D)
private val Soft = JellytipPalette.Vanilla.copy(alpha = 0.66f)
private val ClockRoom = 88.dp

/** The page without its view model. [note] = nothing to list, and why. [onNext] gets the ids coming up on the shown channel. */
@Composable
internal fun MyChannelsGuide(
    rows: List<ChannelRow>,
    nowMs: Long,
    saved: Map<String, SavedPlace>,
    marks: Map<String, ChannelMark>,
    me: String?,
    lastId: String?,
    note: String?,
    art: (ChanItem?) -> String?,
    onNext: suspend (List<String>) -> Unit,
    onResume: (ChannelRow) -> Unit,
    onTune: (ChannelRow, Boolean) -> Unit,
    modifier: Modifier = Modifier,
    zone: ZoneId = ZoneId.systemDefault(),
) {
    // By id: the list can get another order when it loads again
    var shownId by remember { mutableStateOf(lastId) }
    val shown = rows.firstOrNull { it.def.id == shownId } ?: rows.firstOrNull()
    val firstRow = remember { FocusRequester() }
    val shownRow = remember { FocusRequester() }
    val buttons = remember { FocusRequester() }
    val listState = rememberLazyListState()
    LaunchedEffect(rows.isNotEmpty()) {
        if (rows.isEmpty()) return@LaunchedEffect
        val at = rows.indexOfFirst { it.def.id == lastId }
        // The tuned row may be off screen (not composed): bring it in first, else fall back to the first row
        if (at >= 0) listState.scrollToItem(at)
        withFrameNanos { }
        if (at < 0 || !shownRow.tryRequestFocus()) firstRow.tryRequestFocus()
    }
    val nextIds = shown?.sched?.slots?.drop(1)?.map { it.item.id }.orEmpty()
    LaunchedEffect(nextIds) {
        if (nextIds.isEmpty()) return@LaunchedEffect
        delay(300) // (Up / Down held through the list asks for nothing)
        onNext(nextIds)
    }
    Column(
        modifier
            .fillMaxSize()
            .background(JellytipPalette.Night)
            .padding(start = JellytipLayout.PageStart, top = JellytipLayout.PageTop, end = JellytipLayout.PageEnd),
    ) {
        Row(Modifier.fillMaxWidth().padding(end = ClockRoom), verticalAlignment = Alignment.CenterVertically) {
            Words("My channels", 20, JellytipPalette.Vanilla, FontWeight.SemiBold)
            if (rows.isNotEmpty()) Words("  ${rows.size} always-on channels", 14, Soft)
            Spacer(Modifier.weight(1f))
            JellytipWatchingAs(me)
        }
        Spacer(Modifier.height(12.dp))
        if (note != null || shown == null) {
            Words(note.orEmpty(), 16, JellytipPalette.Vanilla.copy(alpha = 0.8f))
            return@Column
        }
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            LazyColumn(
                state = listState,
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(top = 4.dp, bottom = 8.dp),
                // Ends above the TV's bottom 5%, softly while there are more channels below
                modifier = Modifier.width(272.dp).fillMaxHeight().padding(bottom = 28.dp).jellytipBottomFade(listState),
            ) {
                itemsIndexed(rows, key = { _, r -> r.def.id }) { i, r ->
                    ChannelTile(
                        r,
                        nowMs,
                        onClick = { if (saved[r.def.id] != null) buttons.tryRequestFocus() else onTune(r, false) },
                        onLongClick = { onTune(r, true) },
                        saved = saved[r.def.id],
                        shown = r.def.id == shown.def.id,
                        zone = zone,
                        modifier =
                            Modifier
                                .onFocusChanged { if (it.isFocused) shownId = r.def.id }
                                .focusProperties { right = buttons }
                                .then(if (i == 0) Modifier.focusRequester(firstRow) else Modifier)
                                .then(if (r.def.id == shown.def.id) Modifier.focusRequester(shownRow) else Modifier),
                    )
                }
            }
            Column(Modifier.weight(1f).fillMaxHeight().padding(top = 4.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OnNow(shown, nowMs, saved[shown.def.id], art(shown.sched.slots.firstOrNull()?.item), buttons, shownRow, onResume, onTune, zone)
                ComingUp(shown, marks, art, zone, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun OnNow(
    r: ChannelRow,
    nowMs: Long,
    saved: SavedPlace?,
    art: String?,
    first: FocusRequester,
    back: FocusRequester,
    onResume: (ChannelRow) -> Unit,
    onTune: (ChannelRow, Boolean) -> Unit,
    zone: ZoneId,
) {
    val slot = r.sched.slots.firstOrNull() ?: return
    Box(Modifier.fillMaxWidth().height(248.dp).clip(RoundedCornerShape(12.dp)).background(Panel)) {
        if (art != null) {
            AsyncImage(
                model = art,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(380.dp),
            )
            Box(
                Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
                    .width(381.dp)
                    .background(Brush.horizontalGradient(listOf(Panel, Panel.copy(alpha = 0.55f), Color.Transparent))),
            )
        }
        Column(Modifier.fillMaxHeight().fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Words("${r.number}", 20, JellytipPalette.Jelly, FontWeight.Bold)
                Words("  ${r.def.name}", 16, JellytipPalette.Vanilla, FontWeight.SemiBold)
                Words(" · ${r.def.blurb}", 14, Soft)
            }
            Spacer(Modifier.height(6.dp))
            Words("On now · ${ChannelGuide.span(slot, zone)}", 14, Soft)
            Words(Channels.itemTitle(slot.item), 26, JellytipPalette.Vanilla, FontWeight.Bold, Modifier.width(400.dp))
            Words(
                listOf(ChannelGuide.facts(slot.item), "${ChannelGuide.length(nowMs - slot.startMs)} in", ChannelGuide.left(slot, nowMs)).filter { it.isNotEmpty() }.joinToString(" · "),
                14,
                JellytipPalette.Vanilla.copy(alpha = 0.85f),
                modifier = Modifier.width(400.dp),
            )
            Spacer(Modifier.height(8.dp))
            Bar(ChannelGuide.progress(slot, nowMs), saved?.takeIf { it.item.id == slot.item.id }?.fraction, Modifier.width(300.dp))
            Spacer(Modifier.height(10.dp))
            if (saved != null) {
                Row(
                    Modifier
                        .height(32.dp)
                        .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(8.dp))
                        .border(1.dp, Gold.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Words("Your saved place on ${r.number}: ", 14, Gold, FontWeight.Medium)
                    Words(ChannelGuide.savedLine(saved, slot.item), 14, JellytipPalette.Vanilla, FontWeight.Medium)
                }
            }
            Spacer(Modifier.weight(1f))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                // Left of the first button is the list; there is nothing above or below to go to
                val stay =
                    Modifier.focusProperties {
                        up = FocusRequester.Cancel
                        down = FocusRequester.Cancel
                    }
                val lead = Modifier.focusRequester(first).focusProperties { left = back }
                if (saved != null) Choice("Resume saved place", JtIcons.Play, stay.then(lead)) { onResume(r) }
                Choice("Tune in live", JtIcons.Live, if (saved == null) stay.then(lead) else stay) { onTune(r, false) }
                Choice("From start", JtIcons.Restart, stay) { onTune(r, true) }
            }
        }
    }
}

@Composable
private fun ComingUp(
    r: ChannelRow,
    marks: Map<String, ChannelMark>,
    art: (ChanItem?) -> String?,
    zone: ZoneId,
    modifier: Modifier = Modifier,
) {
    val next = r.sched.slots.drop(1)
    if (next.isEmpty()) return
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Panel).padding(horizontal = 16.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Words("Coming up on ${r.number}", 15, JellytipPalette.Vanilla, FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            Words(ChannelGuide.comingUp(next, r.def.type, zone), 13, Soft)
        }
        next.forEach { s ->
            val mark = ChannelGuide.mark(s.item, marks[s.item.id])
            Row(Modifier.fillMaxWidth().weight(1f), verticalAlignment = Alignment.CenterVertically) {
                Words(ChannelGuide.span(s, zone), 13, JellytipPalette.Vanilla.copy(alpha = 0.85f), modifier = Modifier.width(142.dp))
                Box(Modifier.width(44.dp).height(25.dp).clip(RoundedCornerShape(4.dp)).background(Color(0xFF26262B))) {
                    art(s.item)?.let { AsyncImage(model = it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
                }
                Row(Modifier.weight(1f).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Words(Channels.itemTitle(s.item), 14, JellytipPalette.Vanilla, FontWeight.SemiBold, Modifier.weight(1f, fill = false))
                    // Beside "Resume · 1h 12m left" the length says nothing more, and the title needs the room
                    Words("  " + ChannelGuide.facts(s.item).let { if (mark?.startsWith("Resume") == true) it.substringBefore(" · ") else it }, 13, Soft)
                }
                mark?.let { Words(it, 13, if (it.startsWith("Resume")) Gold else Soft) }
            }
        }
        // Fewer than a full list stays at the top
        val room = ChannelGuide.SLOTS - 1 - next.size
        if (room > 0) Spacer(Modifier.weight(room.toFloat()))
    }
}

@Composable
private fun Words(
    text: String,
    size: Int,
    color: Color,
    weight: FontWeight = FontWeight.Normal,
    modifier: Modifier = Modifier,
) = Text(
    text,
    color = color,
    fontFamily = JellytipFontFamily,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = (size * 1.2f).sp,
    maxLines = 1,
    overflow = TextOverflow.Ellipsis,
    modifier = modifier,
)

/** How far the channel is; [mark] = the saved place in the same title. */
@Composable
private fun Bar(
    progress: Float,
    mark: Float?,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier.height(8.dp), contentAlignment = Alignment.CenterStart) {
        Box(Modifier.fillMaxWidth().height(3.dp).background(Color.Gray.copy(alpha = 0.45f), CircleShape))
        Box(Modifier.fillMaxWidth(progress).height(3.dp).background(JellytipPalette.Jelly, CircleShape))
        if (mark != null) Box(Modifier.offset(x = (maxWidth - 3.dp) * mark).width(3.dp).height(8.dp).background(Gold))
    }
}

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
        colors = JellytipSurfaceFocus.colors(container = Color(0xE6242428)),
        border = JellytipSurfaceFocus.border(shape),
        modifier = modifier.height(40.dp),
    ) {
        Row(Modifier.height(40.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            JtIcon(icon, size = 16.dp)
            Words(label, 15, Color.Unspecified, FontWeight.Medium)
        }
    }
}

@Composable
internal fun ChannelTile(
    r: ChannelRow,
    nowMs: Long,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
    saved: SavedPlace? = null,
    /** The channel on the right: a red bar and a lighter fill while a button there has focus. Only focus itself draws a rim. */
    shown: Boolean = false,
    zone: ZoneId = ZoneId.systemDefault(),
) {
    val slot = r.sched.slots.firstOrNull()
    val shape = RoundedCornerShape(10.dp)
    var focused by remember { mutableStateOf(false) }
    Surface(
        onClick = onClick,
        onLongClick = onLongClick,
        shape = ClickableSurfaceDefaults.shape(shape),
        scale = JellytipSurfaceFocus.scale(row = true),
        colors = JellytipSurfaceFocus.colors(container = if (shown) PanelOn else Panel),
        border = JellytipSurfaceFocus.border(shape),
        modifier =
            modifier
                .fillMaxWidth()
                .height(102.dp)
                .onFocusChanged { focused = it.isFocused },
    ) {
        if (shown && !focused) {
            Box(Modifier.align(Alignment.CenterStart).width(3.dp).fillMaxHeight().background(JellytipPalette.Jelly).testTag("channel-shown"))
        }
        Column(Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 9.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Words("${r.number}", 18, JellytipPalette.Jelly, FontWeight.Bold)
                Words("  ${r.def.name}", 15, Color.Unspecified, FontWeight.Medium, Modifier.weight(1f))
                if (saved != null) Words("Saved place", 13, if (focused) Color(0xFF7A4B00) else Gold, FontWeight.Medium)
            }
            if (slot != null) {
                val code = if (slot.item.season != null && slot.item.episode != null) " · S${slot.item.season} E${slot.item.episode}" else ""
                Words(Channels.itemTitle(slot.item) + code, 15, Color.Unspecified, FontWeight.SemiBold, Modifier.padding(top = 3.dp))
                Spacer(Modifier.weight(1f))
                Row {
                    Words(ChannelGuide.left(slot, nowMs), 13, Color.Unspecified, FontWeight.Medium)
                    Spacer(Modifier.weight(1f))
                    Words("Ends ${JellytipClock.ofMs(slot.endMs, zone)}", 13, Color.Unspecified)
                }
                Bar(ChannelGuide.progress(slot, nowMs), saved?.takeIf { it.item.id == slot.item.id }?.fraction, Modifier.fillMaxWidth())
            }
        }
    }
}
