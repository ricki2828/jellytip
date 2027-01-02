@file:OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])

package com.github.damontecres.wholphin.jellytip.iptv

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.ui.compose.PlayerSurface
import androidx.media3.ui.compose.SURFACE_TYPE_TEXTURE_VIEW
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.github.damontecres.wholphin.jellytip.JellytipClock
import com.github.damontecres.wholphin.jellytip.JellytipLayout
import com.github.damontecres.wholphin.jellytip.debug.JellytipTrace
import com.github.damontecres.wholphin.jellytip.home.JellytipPalette
import com.github.damontecres.wholphin.services.NavigationManager
import com.github.damontecres.wholphin.ui.components.ConfirmDeleteDialog
import com.github.damontecres.wholphin.ui.components.DialogItem
import com.github.damontecres.wholphin.ui.nav.Destination
import com.github.damontecres.wholphin.ui.theme.JellytipFontFamily
import com.github.damontecres.wholphin.ui.tryRequestFocus
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject

data class LiveTvTab(
    val id: String,
    val name: String,
)

data class LiveTvState(
    /** null = still loading the tabs. */
    val tabs: List<LiveTvTab>? = null,
    val tab: String? = null,
    /** Channels shown for [tab] (dark event channels left out unless [showDark]); null = loading. */
    val channels: List<IptvChannel>? = null,
    val darkCount: Int = 0,
    val showDark: Boolean = false,
    /** Guide window start (epoch s, on a half hour); the window is [IptvRules.WINDOW_SECS] wide. */
    val windowStart: Long = IptvRules.windowStart(nowSec()),
    val message: String? = null,
    /** Set after a successful record: the "Recording scheduled" confirmation with View. */
    val recordConfirm: String? = null,
    /** Recordings tab: null = loading. */
    val recordings: List<IptvRecording>? = null,
    val space: IptvSpace? = null,
)

internal fun nowSec() = System.currentTimeMillis() / 1000

@HiltViewModel
class JellytipLiveTvViewModel
    @Inject
    constructor(
        val service: JellytipIptvService,
        val playback: JellytipIptvPlayback,
        val navigationManager: NavigationManager,
    ) : ViewModel() {
        private val _state = MutableStateFlow(LiveTvState())
        val state: StateFlow<LiveTvState> = _state

        /** Programmes per channel id, filled for the rows on screen only (plus now/next for the whole tab). */
        val epg = mutableStateMapOf<String, List<IptvProg>>()
        private val loaded = HashMap<String, LongRange>()
        private val inFlight = HashSet<String>()
        private var all: List<IptvChannel> = emptyList()
        private var nowNext: Map<String, IptvNowNext> = emptyMap()
        private var recent: List<IptvChannel> = emptyList()
        private var tabJob: Job? = null

        /** Last focused cell key, restored when the page comes back. */
        var lastFocusKey: String? = null

        /**
         * "Refresh guide" (plan "Refresh guide on demand"): null = not offered (no own provider, or an older server
         * without guide status); else the newest guide run (epoch s, null = never) and whether a run is going.
         */
        data class GuideRefresh(
            val lastRun: Long?,
            val running: Boolean,
            val message: String? = null,
        )

        private val _refresh = MutableStateFlow<GuideRefresh?>(null)
        val refresh: StateFlow<GuideRefresh?> = _refresh
        private var providerIds: List<String> = emptyList()
        private var refreshJob: Job? = null

        fun loadGuideRefresh() {
            if (refreshJob?.isActive == true) return
            refreshJob =
                viewModelScope.launch {
                    val ids = service.ownProviderIds().orEmpty()
                    providerIds = ids
                    if (ids.isEmpty()) return@launch
                    val st = ids.mapNotNull { service.guideStatus(it) }
                    if (st.isEmpty()) return@launch
                    _refresh.value = GuideRefresh(st.mapNotNull { it.first }.maxOrNull(), st.any { it.second })
                    if (st.any { it.second }) pollUntilDone()
                }
        }

        fun startGuideRefresh() {
            if (providerIds.isEmpty() || _refresh.value?.running == true) return
            refreshJob?.cancel()
            refreshJob =
                viewModelScope.launch {
                    val results = providerIds.map { service.refreshGuide(it) }
                    val started = results.any { it.first == 202 || it.first == 200 }
                    val retry = results.mapNotNull { it.second }.maxOrNull()
                    _refresh.value =
                        _refresh.value?.copy(
                            running = started,
                            message =
                                when {
                                    started -> null
                                    retry != null -> "Refreshed recently. Try again in ${(retry + 59) / 60} min."
                                    else -> "Couldn't start a refresh."
                                },
                        )
                    if (started) pollUntilDone()
                }
        }

        /** Every 10 s while a run is going; when it ends, the guide is fetched again. */
        private suspend fun pollUntilDone() {
            while (true) {
                delay(REFRESH_POLL_MS)
                val st = providerIds.mapNotNull { service.guideStatus(it) }
                if (st.isEmpty()) continue
                val running = st.any { it.second }
                _refresh.value = GuideRefresh(st.mapNotNull { it.first }.maxOrNull(), running)
                if (!running) {
                    reloadGuide()
                    return
                }
            }
        }

        /** Forget the loaded programmes and channels and fetch the current tab again. */
        fun reloadGuide() {
            val tab = _state.value.tab ?: return
            JellytipTrace.log("iptv", "guide refreshed: reload tab $tab")
            loaded.clear()
            epg.clear()
            _state.update { it.copy(channels = null) }
            selectTab(tab, "guide refreshed")
        }

        /** Tab to open instead of the default once the tabs are known (sidebar "Recordings"). */
        private var wantedTab: String? = null

        fun openTab(id: String) {
            if (_state.value.tabs?.any { it.id == id } == true) selectTab(id, "requested") else wantedTab = id
        }

        fun dismissRecordConfirm() = _state.update { it.copy(recordConfirm = null) }

        init {
            viewModelScope.launch {
                val groups = service.groups()
                if (groups == null) {
                    _state.update { it.copy(tabs = emptyList(), channels = emptyList(), message = "Live TV isn't available right now.") }
                    return@launch
                }
                recent = service.recent()
                // The server's "Guide" (all opted channels) first, then Favourites / Recent, the groups in the
                // server's order, and Recordings last
                val default = groups.firstOrNull { it.isDefault }
                val tabs =
                    buildList {
                        default?.let { add(LiveTvTab(it.id, it.name.ifBlank { "Guide" })) }
                        groups.firstOrNull { it.id == JellytipIptvService.FAV }?.let { add(LiveTvTab(it.id, "Favourites")) }
                        if (recent.isNotEmpty()) add(LiveTvTab(JellytipIptvService.RECENT, "Recent"))
                        groups
                            .filter { it.id != JellytipIptvService.FAV && !it.isDefault && it.count > 0 }
                            .forEach { add(LiveTvTab(it.id, cleanGroupName(it.name))) }
                        add(LiveTvTab(RECORDINGS, "Recordings"))
                        add(LiveTvTab(UPCOMING, SportBoardName.page("Game Centre")))
                    }
                _state.update { it.copy(tabs = tabs) }
                loadRecordings()
                (wantedTab ?: default?.id ?: tabs.firstOrNull { it.id != RECORDINGS && it.id != UPCOMING }?.id)?.let { selectTab(it, if (it == wantedTab) "requested" else "first tab") }
                    ?: _state.update { it.copy(channels = emptyList(), message = "No channels are opted in yet (Settings › Live TV on the web).") }
            }
        }

        fun selectTab(
            id: String,
            reason: String,
        ) {
            if (id == UPCOMING) {
                // Not a guide tab: its own screen, grouped by day
                navigationManager.navigateTo(Destination.JellytipUpcomingSport, "live tv upcoming tab")
                return
            }
            if (id == _state.value.tab && _state.value.channels != null) return
            JellytipTrace.log("iptv", "guide tab $id ($reason)")
            tabJob?.cancel()
            _state.update { it.copy(tab = id, channels = null, darkCount = 0, showDark = false, message = null) }
            if (id == RECORDINGS) {
                _state.update { it.copy(channels = emptyList()) }
                loadRecordings()
                return
            }
            tabJob =
                viewModelScope.launch {
                    val list = if (id == JellytipIptvService.RECENT) recent else service.channels(id)
                    if (list == null) {
                        _state.update { it.copy(channels = emptyList(), message = "Couldn't load these channels.") }
                        return@launch
                    }
                    nowNext = if (id == JellytipIptvService.RECENT) service.epgNowFor(list.map { it.id }) else service.epgNow(id)
                    // Seed the guide with now/next so rows show something before the full window arrives
                    nowNext.forEach { (cid, nn) -> if (cid !in epg) epg[cid] = listOfNotNull(nn.now, nn.next) }
                    all = list
                    publish()
                }
        }

        private fun publish() {
            val s = _state.value
            val dark = all.filter { IptvRules.isDark(it.name, it.group, nowNext[it.id], it.event) }.map { it.id }.toSet()
            val shown = if (s.showDark) all else all.filter { it.id !in dark }
            _state.update {
                it.copy(
                    channels = shown,
                    darkCount = dark.size,
                    message = if (all.isEmpty()) "No channels in this group." else null,
                )
            }
        }

        fun toggleDark() {
            _state.update { it.copy(showDark = !it.showDark) }
            publish()
        }

        /** Window bounds: back a little (catch-up comes with recordings), ahead 3 days (what the server keeps). */
        fun minWindowStart(): Long {
            val days = all.maxOfOrNull { it.catchupDays }?.coerceAtMost(MAX_CATCHUP_DAYS) ?: 0
            return IptvRules.windowStart(nowSec()) - maxOf(BACK_SECS, days * 86_400L)
        }

        /** A past programme can be watched again when the channel keeps catch-up that far back. */
        fun canCatchUp(
            ch: IptvChannel,
            p: IptvProg,
        ): Boolean {
            val now = nowSec()
            if (p.title.isEmpty() || p.start >= now) return false
            return p.catchup || (ch.catchupDays > 0 && now - p.start <= ch.catchupDays * 86_400L)
        }

        fun loadRecordings() {
            viewModelScope.launch {
                val got = service.recordings()
                if (got == null) {
                    _state.update { it.copy(recordings = it.recordings ?: emptyList(), message = if (it.tab == RECORDINGS) "Couldn't load recordings." else it.message) }
                    return@launch
                }
                val (space, list) = got
                _state.update { it.copy(recordings = list, space = space) }
            }
        }

        /** True when a recording covers [p] on [ch] (the server pads start/stop around the programme). */
        fun isRecorded(
            ch: IptvChannel,
            p: IptvProg,
        ): Boolean =
            _state.value.recordings.orEmpty().any {
                it.channelId == ch.id && it.state != "cancelled" && it.state != "failed" && it.start <= p.start && it.stop >= p.stop
            }

        fun record(
            ch: IptvChannel,
            p: IptvProg,
        ) {
            viewModelScope.launch {
                val r = service.record(ch.id, p.start)
                _state.update {
                    if (r.ok) {
                        // A server warning (e.g. space) stays on the info line; the confirmation says where it will be
                        it.copy(message = r.message ?: "Recording “${p.title}” scheduled.", recordConfirm = p.title)
                    } else {
                        it.copy(message = r.message)
                    }
                }
                if (r.ok) loadRecordings()
            }
        }

        /** Starts at the place the server has now; [unreadable] runs when that can't be read. */
        fun playRecording(
            r: IptvRecording,
            unreadable: () -> Unit,
        ) = IptvFilmStart.playRecording(r.title, r.id, go = { navigationManager.navigateTo(it, "recording OK ${r.id}") }, unreadable = unreadable)

        fun cancelRecording(r: IptvRecording) {
            viewModelScope.launch {
                val ok = service.cancelRecording(r.id)
                JellytipTrace.log("iptv", "cancel recording ${r.id} ok=$ok")
                _state.update {
                    it.copy(
                        message =
                            when {
                                !ok -> "Couldn't cancel it."
                                r.state == "recording" -> "Stopped “${r.title}”; what's recorded is kept."
                                else -> "Cancelled “${r.title}”."
                            },
                    )
                }
                loadRecordings()
            }
        }

        fun deleteRecording(r: IptvRecording) {
            viewModelScope.launch {
                val ok = service.deleteRecording(r.id)
                JellytipTrace.log("iptv", "delete recording ${r.id} ok=$ok")
                _state.update { it.copy(message = if (ok) "Deleted “${r.title}”." else "Couldn't delete it.") }
                loadRecordings()
            }
        }

        fun maxWindowStart(): Long = IptvRules.windowStart(nowSec()) + AHEAD_SECS

        fun setWindowStart(ws: Long) {
            val clamped = ws.coerceIn(minWindowStart(), maxWindowStart())
            if (clamped != _state.value.windowStart) {
                JellytipTrace.log("iptv", "guide window ${clamped - nowSec()}s from now")
                _state.update { it.copy(windowStart = clamped) }
            }
        }

        /** Programmes for the rows on screen (and a few around) covering the window; only what is missing is asked. */
        fun ensureEpg(ids: List<String>) {
            val ws = _state.value.windowStart
            val need = ws..(ws + IptvRules.WINDOW_SECS)
            val missing =
                ids.filter { id ->
                    id !in inFlight && loaded[id]?.let { it.first <= need.first && it.last >= need.last } != true
                }
            if (missing.isEmpty()) return
            val from = ws - FETCH_BEFORE_SECS
            val to = ws + IptvRules.WINDOW_SECS + FETCH_AFTER_SECS
            inFlight += missing
            viewModelScope.launch {
                val got = service.epg(missing, from, to)
                inFlight -= missing.toSet()
                got ?: return@launch
                got.forEach { (id, progs) ->
                    epg[id] = IptvRules.tidy((epg[id].orEmpty() + progs).distinctBy { it.start })
                    val prev = loaded[id]
                    loaded[id] = if (prev == null) from..to else minOf(prev.first, from)..maxOf(prev.last, to)
                }
            }
        }

        /** Providers this person owns (Hide this channel is offered only for those); null = not known yet. */
        private val _owned = MutableStateFlow<Set<String>?>(null)
        val owned: StateFlow<Set<String>?> = _owned

        fun loadOwned() {
            if (_owned.value != null) return
            viewModelScope.launch { service.directPrefs()?.let { l -> _owned.value = l.map { it.id }.toSet() } }
        }

        /** The channel just hidden, while its Undo shows. */
        private val _hidden = MutableStateFlow<HiddenChannel?>(null)
        val hidden: StateFlow<HiddenChannel?> = _hidden

        /** A channel Undo brought back (its id), for the page to focus once; null = none. */
        private val _restored = MutableStateFlow<String?>(null)
        val restored: StateFlow<String?> = _restored
        private var hideBusy = false

        /** Bumped when the guide page goes away: a hide answering later shows no Undo. */
        private var pageGen = 0

        fun guideGone() {
            pageGen++
            _hidden.value = null
            _restored.value = null
        }

        fun hide(ch: IptvChannel) {
            val t = HideChannelLogic.target(ch, _owned.value) ?: return
            if (hideBusy) return
            hideBusy = true
            val tab = _state.value.tab
            val gen = pageGen
            viewModelScope.launch {
                try {
                    val code = service.hideChannel(t, true)
                    JellytipTrace.log("iptv", "hide channel ${ch.id} -> $code")
                    if (code != 200) {
                        _state.update { it.copy(message = "Couldn't hide ${ChannelName.clean(ch.name)} (${if (code == 0) "no answer" else code}).") }
                        return@launch
                    }
                    // Left the guide or changed tab meanwhile: hidden on the server; the next load leaves it out. No Undo.
                    if (gen != pageGen || _state.value.tab != tab) return@launch
                    val idx = all.indexOfFirst { it.id == ch.id }
                    all = all.filter { it.id != ch.id }
                    publish()
                    _hidden.value = HiddenChannel(ch, if (idx < 0) all.size else idx, tab)
                } finally {
                    hideBusy = false
                }
            }
        }

        fun dismissHidden(h: HiddenChannel) {
            if (_hidden.value == h) _hidden.value = null
        }

        fun consumeRestored(id: String) {
            if (_restored.value == id) _restored.value = null
        }

        fun undoHide(h: HiddenChannel) {
            dismissHidden(h)
            val t = HideChannelLogic.target(h.ch, _owned.value) ?: return
            val gen = pageGen
            viewModelScope.launch {
                val code = service.hideChannel(t, false)
                JellytipTrace.log("iptv", "unhide channel ${h.ch.id} -> $code")
                if (code != 200) {
                    _state.update { it.copy(message = "Couldn't bring back ${ChannelName.clean(h.ch.name)}. Show it again in IPTV settings on the web.") }
                    return@launch
                }
                // Only into the tab it came from, while the guide is open (a later load shows it again anyway)
                if (gen != pageGen || _state.value.tab != h.tab) return@launch
                all = HideChannelLogic.restore(all, h)
                publish()
                _state.update { it.copy(message = "${ChannelName.clean(h.ch.name)} is back in the guide.") }
                _restored.value = h.ch.id
            }
        }

        fun toggleFavourite(ch: IptvChannel) {
            viewModelScope.launch {
                val ok = service.setFavourite(ch.id, !ch.favourite)
                if (!ok) {
                    _state.update { it.copy(message = "Couldn't change favourites.") }
                    return@launch
                }
                all = all.map { if (it.id == ch.id) it.copy(favourite = !it.favourite) else it }
                publish()
                _state.update { it.copy(message = if (!ch.favourite) "Added ${ChannelName.clean(ch.name)} to Favourites." else "Removed ${ChannelName.clean(ch.name)} from Favourites.") }
            }
        }

        companion object {
            const val RECORDINGS = "recordings"
            const val UPCOMING = "upcoming-sport"
            private const val BACK_SECS = 2 * 60 * 60L
            private const val MAX_CATCHUP_DAYS = 7
            private const val AHEAD_SECS = 3 * 24 * 60 * 60L - IptvRules.WINDOW_SECS
            private const val FETCH_BEFORE_SECS = 60 * 60L
            private const val FETCH_AFTER_SECS = 3 * 60 * 60L

            /** "|NZ| ORB SPORTS ✪" → "NZ Orb Sports"-ish: provider tags and stars out, the name kept readable. */
            fun cleanGroupName(raw: String): String {
                val tag = Regex("""^\s*\|([A-Z]{2,3})\|\s*""").find(raw)?.groupValues?.get(1)
                val body = raw.replace(Regex("""^\s*\|[A-Z]{2,3}\|\s*"""), "").replace("✪", "").trim()
                return listOfNotNull(tag, body.ifBlank { null }).joinToString(" ")
            }
        }
    }

private val CHANNEL_W = 176.dp
private val ROW_H = 46.dp
private val RULER_H = 22.dp
private val PREVIEW_W = 224.dp
private val PREVIEW_H = 126.dp
/** "just now", "12 min ago", "2 h ago", "3 days ago". */
private fun agoText(secs: Long): String =
    when {
        secs < 90 -> "just now"
        secs < 3600 -> "${secs / 60} min ago"
        secs < 48 * 3600 -> "${secs / 3600} h ago"
        else -> "${secs / 86400} days ago"
    }

/** "Back again to leave" shows once per app run. */
private var backHintShown = false

private const val PREVIEW_REST_MS = 800L
private const val REFRESH_POLL_MS = 10_000L
private const val ON_NOW_REFRESH_MS = 2 * 60_000L

/** A guide time ("7:40 pm"), for the screen only. */
internal fun hhmm(epoch: Long): String = JellytipClock.ofSec(epoch)

private fun cellKey(
    channelId: String,
    start: Long,
) = "$channelId|$start"

/** Programmes of a row inside [ws, ws + window); a row with none gets one placeholder spanning the window. */
private fun cellsFor(
    progs: List<IptvProg>,
    ws: Long,
): List<IptvProg> {
    val we = ws + IptvRules.WINDOW_SECS
    val inside = progs.filter { it.stop > ws && it.start < we }
    return inside.ifEmpty { listOf(IptvProg(ws, we, "", null, false)) }
}

@Composable
fun JellytipLiveTvPage(
    modifier: Modifier = Modifier,
    /** Open on this tab (e.g. [JellytipLiveTvViewModel.RECORDINGS]) instead of the guide. */
    initialTab: String? = null,
    viewModel: JellytipLiveTvViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsState()
    LaunchedEffect(initialTab) { initialTab?.let(viewModel::openTab) }
    if (state.recordConfirm != null) {
        com.github.damontecres.wholphin.jellytip.JellytipDialog(
            showDialog = true,
            title = "Recording scheduled. It'll appear on Home.",
            dialogItems =
                listOf(
                    DialogItem("View recordings", dismissOnClick = true) {
                        viewModel.dismissRecordConfirm()
                        viewModel.openTab(JellytipLiveTvViewModel.RECORDINGS)
                    },
                    DialogItem("OK", dismissOnClick = true) { viewModel.dismissRecordConfirm() },
                ),
            onDismissRequest = { viewModel.dismissRecordConfirm() },
        )
    }
    val playback = viewModel.playback
    val playState by playback.state.collectAsState()
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val requesters = remember { HashMap<String, FocusRequester>() }
    var pending by remember { mutableStateOf<String?>(null) }
    var focusedChannel by remember { mutableStateOf<IptvChannel?>(null) }
    var focusedProg by remember { mutableStateOf<IptvProg?>(null) }
    /** Row of the focused programme (-1 = focus is not in the grid). */
    var focusedRow by remember { mutableIntStateOf(-1) }
    var backHint by remember { mutableStateOf(false) }
    var gridFocused by remember { mutableStateOf(false) }
    var focusTime by remember { mutableStateOf(nowSec()) }
    // Focus key of the row that takes over when a channel is hidden (the next row, else the one above)
    var afterHideKey by remember { mutableStateOf<String?>(null) }
    val selectedTabReq = remember { FocusRequester() }
    val loginHealth = rememberLoginHealth()
    val loginBlocked = JellytipLoginHealth.blocked(loginHealth)
    // The card replaces the guide: focus must not be left on a cell that is gone
    LaunchedEffect(loginBlocked) { if (loginBlocked) selectedTabReq.tryRequestFocus() }
    // After the Undo toast: the neighbouring row, else (the tab's only channel was hidden) the selected tab chip
    val backToGuide = {
        val k = afterHideKey
        if (k != null) pending = k else selectedTabReq.tryRequestFocus()
        Unit
    }
    val keyForChannel = { id: String ->
        val w = viewModel.state.value.windowStart
        cellKey(id, IptvRules.progAt(cellsFor(viewModel.epg[id].orEmpty(), w), focusTime)?.start ?: w)
    }
    var placed by remember { mutableStateOf(false) }
    var tabsFocused by remember { mutableStateOf(false) }
    var onNowFocused by remember { mutableStateOf(false) }
    val headerFocused = tabsFocused || onNowFocused
    // null = first answer pending: its height is kept so the guide below never jumps when it arrives
    val onNow by produceState(viewModel.service.peekOnNow()) {
        while (true) {
            value = viewModel.service.onNow()
            delay(ON_NOW_REFRESH_MS)
        }
    }
    val now by produceState(nowSec()) {
        while (true) {
            delay(30_000)
            value = nowSec()
        }
    }

    LaunchedEffect(Unit) {
        viewModel.loadGuideRefresh()
        viewModel.loadOwned()
    }
    DisposableEffect(Unit) {
        playback.attach("guide")
        // The guide preview is muted (like home trailers); full screen has the sound
        playback.setVolume(0f)
        onDispose {
            playback.detach("guide")
            viewModel.guideGone()
        }
    }
    // No ON_STOP stop here: this is the nav entry's lifecycle, which also stops when the guide's scene is disposed after
    // OK opened full screen, i.e. after the full page asked for the stream (30-Oct P1, stuck on "Tuning"). The app being
    // hidden is handled by JellytipIptvPlayback's activity callback.

    // Only the rows on screen (and a few around) ask for programmes; re-asked when the window moves
    LaunchedEffect(state.channels) {
        val chans = state.channels ?: return@LaunchedEffect
        snapshotFlow {
            val info = listState.layoutInfo.visibleItemsInfo
            Triple(info.firstOrNull()?.index ?: 0, info.lastOrNull()?.index ?: 0, state.windowStart)
        }.distinctUntilChanged()
            .collectLatest { (first, last, _) ->
                delay(120) // settle while scrolling fast
                val from = (first - 4).coerceAtLeast(0)
                val to = (last + 6).coerceAtMost(chans.size - 1)
                if (to >= from) viewModel.ensureEpg(chans.subList(from, to + 1).map { it.id })
            }
    }

    // Focus is placed once per tab load: the channel full screen was on, else the last focused cell, else the first
    // channel's programme on now. Never while the tabs have focus, never again on reloads.
    LaunchedEffect(state.channels) {
        val chans = state.channels ?: return@LaunchedEffect
        if (chans.isEmpty() || placed || headerFocused || loginBlocked) return@LaunchedEffect
        placed = true
        val back = playback.lastFullScreenChannel
        playback.lastFullScreenChannel = null
        val ci = chans.indexOfFirst { it.id == back }.takeIf { it >= 0 } ?: 0
        val ch = chans[ci]
        // Ricki 31-Oct: opening the guide always starts at the top with the now column visible; only coming back from
        // full screen lands on that channel
        if (back == null) {
            viewModel.setWindowStart(IptvRules.windowStart(nowSec()))
            focusTime = nowSec()
            listState.scrollToItem(0)
        } else if (ci > 0) {
            listState.scrollToItem((ci - 2).coerceAtLeast(0))
        }
        withFrameNanos { }
        val ws0 = viewModel.state.value.windowStart
        val target = cellKey(ch.id, IptvRules.progAt(cellsFor(viewModel.epg[ch.id].orEmpty(), ws0), now)?.start ?: ws0)
        JellytipTrace.focus("guide: place ${if (back != null) "full-screen channel $back" else "first channel, now"}")
        pending = target
    }

    // Preview after the focus rests on a channel (never while scrolling: each stream is the one connection)
    LaunchedEffect(focusedChannel?.id) {
        val ch = focusedChannel ?: return@LaunchedEffect
        delay(PREVIEW_REST_MS)
        playback.setVolume(0f)
        playback.play(IptvTarget(ch.id, ch.name), "guide preview (rested ${PREVIEW_REST_MS} ms)")
    }

    var actions by remember { mutableStateOf<Pair<IptvChannel, IptvProg>?>(null) }

    fun openFullScreen(
        ch: IptvChannel,
        target: IptvTarget = IptvTarget(ch.id, ch.name),
    ) {
        // The page first: a blocked navigation starts nothing
        if (!viewModel.navigationManager.navigateToChecked(Destination.JellytipLiveTvPlayer(ch.id), "guide OK on ${ch.name}")) return
        val chans = state.channels.orEmpty()
        playback.lineup = chans
        // Same-event alternates the server named (plan §4); ones outside this tab get a minimal channel to tune
        val byId = chans.associateBy { it.id }
        playback.alternates =
            chans.filter { it.alternates.isNotEmpty() || it.alternateChannels.isNotEmpty() }.associate { c ->
                val ids = (c.alternates + c.alternateChannels.map { it.id }).distinct().filter { it != c.id }
                c.id to ids.map { id -> IptvParse.resolveAlternate(id, c, byId) }
            }
        playback.play(target, if (target.start != null) "guide OK (catch-up)" else "guide OK")
    }

    /** OK on a programme: on now = watch live; over = catch-up where the channel keeps it; later = what to do with it. */
    fun onCellOk(
        ch: IptvChannel,
        p: IptvProg,
    ) {
        when {
            p.title.isEmpty() || p.isOn(now) -> openFullScreen(ch)
            p.stop <= now ->
                if (viewModel.canCatchUp(ch, p)) {
                    openFullScreen(ch, IptvTarget(ch.id, p.title, p.start, p.stop))
                } else {
                    actions = ch to p
                }
            else -> actions = ch to p
        }
    }

    /** D-pad inside the grid: moves by programme (left/right) and by channel at the same time (up/down). */
    /** Rows that fit on screen (at least 1). */
    fun pageRows(): Int = (listState.layoutInfo.visibleItemsInfo.count { it.offset >= 0 && it.offset + it.size <= listState.layoutInfo.viewportEndOffset } - 1).coerceAtLeast(1)

    /** Move focus [by] rows (clamped), keeping the time column; at the first row a further Up goes to the tabs. */
    fun jumpRows(
        ci: Int,
        by: Int,
    ): Boolean {
        val chans = state.channels ?: return false
        if (chans.isEmpty()) return false
        if (by < 0 && ci == 0) return false
        val ti = (ci + by).coerceIn(0, chans.size - 1)
        val target = chans[ti]
        val ws = state.windowStart
        val c = IptvRules.progAt(cellsFor(viewModel.epg[target.id].orEmpty(), ws), focusTime)
        scope.launch { listState.scrollToItem(if (by < 0) ti else (ti - (pageRows() - 1)).coerceAtLeast(0)) }
        pending = cellKey(target.id, c?.start ?: ws)
        JellytipTrace.focus("guide: jump ${if (by < 0) "up" else "down"} to row $ti")
        return true
    }

    fun onGridKey(
        ci: Int,
        ch: IptvChannel,
        p: IptvProg,
        key: Key,
        repeat: Int = 0,
    ): Boolean {
        val chans = state.channels ?: return false
        val ws = state.windowStart
        val we = ws + IptvRules.WINDOW_SECS
        val progs = viewModel.epg[ch.id].orEmpty()
        when (key) {
            Key.DirectionRight -> {
                val next = progs.firstOrNull { it.start >= p.stop && it.title.isNotEmpty() }
                if (next != null) {
                    var nws = ws
                    while (next.start > nws + IptvRules.WINDOW_SECS - IptvRules.HALF_HOUR && nws < viewModel.maxWindowStart()) nws += IptvRules.HALF_HOUR
                    viewModel.setWindowStart(nws)
                    focusTime = maxOf(next.start, viewModel.state.value.windowStart)
                    pending = cellKey(ch.id, next.start)
                } else if (we < viewModel.maxWindowStart() + IptvRules.WINDOW_SECS) {
                    val nws = ws + IptvRules.HALF_HOUR
                    viewModel.setWindowStart(nws)
                    focusTime = maxOf(focusTime, nws)
                    val c = IptvRules.progAt(cellsFor(progs, nws), focusTime)
                    pending = cellKey(ch.id, c?.start ?: nws)
                }
                return true
            }

            Key.DirectionLeft -> {
                val prev = progs.lastOrNull { it.stop <= p.start && it.title.isNotEmpty() }
                val min = viewModel.minWindowStart()
                if (prev != null && prev.stop > min) {
                    var nws = ws
                    while (prev.start < nws && nws > min) nws -= IptvRules.HALF_HOUR
                    viewModel.setWindowStart(nws)
                    focusTime = maxOf(prev.start, viewModel.state.value.windowStart)
                    pending = cellKey(ch.id, prev.start)
                    return true
                }
                if (ws > min) {
                    val nws = ws - IptvRules.HALF_HOUR
                    viewModel.setWindowStart(nws)
                    focusTime = nws
                    val c = IptvRules.progAt(cellsFor(progs, nws), focusTime)
                    pending = cellKey(ch.id, c?.start ?: nws)
                    return true
                }
                return false // the edge of the guide: Left goes on to the sidebar, as everywhere
            }

            // A page of rows: Channel/Page Up/Down, or holding Up/Down (key repeat)
            Key.PageUp, Key.PageDown, Key.ChannelUp, Key.ChannelDown -> {
                val up = key == Key.PageUp || key == Key.ChannelUp
                return jumpRows(ci, if (up) -pageRows() else pageRows())
            }

            Key.DirectionUp, Key.DirectionDown -> {
                if (repeat > 0) return jumpRows(ci, if (key == Key.DirectionUp) -pageRows() else pageRows())
                val ti = ci + if (key == Key.DirectionUp) -1 else 1
                if (ti < 0) return false // up to the tabs
                if (ti >= chans.size) return state.darkCount == 0 // down to the "off-air event channels" chip
                val target = chans[ti]
                val c = IptvRules.progAt(cellsFor(viewModel.epg[target.id].orEmpty(), ws), focusTime)
                val visible = listState.layoutInfo.visibleItemsInfo
                val firstFull = visible.firstOrNull { it.offset >= 0 }?.index ?: 0
                val lastFull = visible.lastOrNull { it.offset + it.size <= listState.layoutInfo.viewportEndOffset }?.index ?: 0
                if (ti < firstFull || ti > lastFull) {
                    scope.launch { listState.scrollToItem(if (ti < firstFull) ti else (ti - (lastFull - firstFull)).coerceAtLeast(0)) }
                }
                pending = cellKey(target.id, c?.start ?: ws)
                return true
            }

            else -> return false
        }
    }

    Column(modifier.fillMaxSize().background(JellytipPalette.Night).padding(start = JellytipLayout.PageStart, top = JellytipLayout.PageTop, end = JellytipLayout.PageEnd)) {
        // Top: preview + what's focused
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp), modifier = Modifier.height(PREVIEW_H)) {
            // Nothing focused and nothing playing: LivePreview would draw an empty box, so FocusInfo takes the width (the row keeps its height)
            if (livePreviewShown(playState, focusedChannel)) {
                LivePreview({ playback.player }, playState, focusedChannel, Modifier.size(PREVIEW_W, PREVIEW_H))
            }
            FocusInfo(focusedChannel, focusedProg, now, state.message, Modifier.weight(1f))
            // Header action (Up from the group chips): refresh the guide now, with its last-updated status
            val refresh by viewModel.refresh.collectAsState()
            refresh?.let { r ->
                // (audit 22-Nov) the clock owns the top-right corner: the button sat under it. Start one clock line lower
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(top = JellytipLayout.ClockClear)) {
                    TabChip(if (r.running) "Refreshing guide…" else "⟳  Refresh guide", false) {
                        if (!r.running) viewModel.startGuideRefresh()
                    }
                    Text(
                        r.message ?: r.lastRun?.let { "Updated ${agoText(now - it)}" } ?: "Not updated yet",
                        color = JellytipPalette.Vanilla.copy(alpha = 0.6f),
                        fontFamily = JellytipFontFamily,
                        fontSize = 12.sp,
                        maxLines = 2,
                        modifier = Modifier.width(180.dp),
                    )
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        // On now: live sport first, then the server's order; OK = full screen with sound
        val onNowList = onNow
        if (onNowList == null) {
            Spacer(Modifier.height(64.dp))
        } else if (onNowList.isNotEmpty()) {
            OnNowStrip(
                items = onNowList,
                now = now,
                onOpen = { o, ch ->
                    if (viewModel.navigationManager.navigateToChecked(Destination.JellytipLiveTvPlayer(ch.id), "guide on-now OK ${ch.name}")) {
                        playback.openOnNow(o, onNowList, ch, "guide on-now OK")
                    }
                },
                modifier = Modifier.onFocusChanged { onNowFocused = it.hasFocus },
            )
        }
        // Tabs: Favourites / Recent first, then the opted groups in the server's order
        val tabs = state.tabs
        if (tabs != null && tabs.isNotEmpty()) {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(vertical = 4.dp),
                modifier = Modifier.fillMaxWidth().focusGroup().onFocusChanged { tabsFocused = it.hasFocus },
            ) {
                items(tabs, key = { it.id }) { t ->
                    TabChip(t.name, t.id == state.tab, if (t.id == state.tab) Modifier.focusRequester(selectedTabReq) else Modifier) {
                        placed = false
                        viewModel.selectTab(t.id, "tab OK")
                    }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        // IPTV login health (from the providers answer the app already read): a card instead of a guide whose streams will fail
        JellytipLoginNote(JellytipLoginHealth.downText(loginHealth))
        if (state.tab == JellytipLiveTvViewModel.RECORDINGS) {
            val recordingsContext = androidx.compose.ui.platform.LocalContext.current
            RecordingsList(
                state = state,
                onPlay = { r -> viewModel.playRecording(r) { IptvFilmStart.sayUnreadable(recordingsContext) } },
                onCancel = viewModel::cancelRecording,
                onDelete = viewModel::deleteRecording,
            )
        } else if (loginBlocked) {
            JellytipLoginCard(loginHealth)
        } else BoxWithConstraints(Modifier.fillMaxSize()) {
            val timelineW = maxWidth - CHANNEL_W
            val dpPerSec = timelineW / IptvRules.WINDOW_SECS.toFloat()
            val ws = state.windowStart
            Column(Modifier.fillMaxSize()) {
                TimeRuler(ws, dpPerSec, Modifier.padding(start = CHANNEL_W).height(RULER_H).fillMaxWidth())
                val chans = state.channels
                when {
                    chans == null -> Text("Loading the guide…", color = JellytipPalette.Vanilla.copy(alpha = 0.6f), fontFamily = JellytipFontFamily, modifier = Modifier.padding(12.dp))
                    chans.isEmpty() -> Text(state.message ?: "No channels here.", color = JellytipPalette.Vanilla.copy(alpha = 0.6f), fontFamily = JellytipFontFamily, modifier = Modifier.padding(12.dp))
                    else ->
                        Box(Modifier.fillMaxSize().onFocusChanged { gridFocused = it.hasFocus }) {
                            LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                                itemsIndexed(chans, key = { _, c -> c.id }) { ci, ch ->
                                    val cells = cellsFor(viewModel.epg[ch.id].orEmpty(), ws)
                                    Row(Modifier.height(ROW_H).fillMaxWidth()) {
                                        ChannelCell(ch, focusedChannel?.id == ch.id, Modifier.width(CHANNEL_W).fillMaxHeight())
                                        Box(Modifier.width(timelineW).fillMaxHeight().clip(RoundedCornerShape(0.dp))) {
                                            cells.forEach { p ->
                                                androidx.compose.runtime.key(ch.id, p.start) {
                                                val key = cellKey(ch.id, p.start)
                                                val req = requesters.getOrPut(key) { FocusRequester() }
                                                val x = ((maxOf(p.start, ws) - ws) * dpPerSec.value).dp
                                                val w = ((minOf(p.stop, ws + IptvRules.WINDOW_SECS) - maxOf(p.start, ws)) * dpPerSec.value).dp
                                                LaunchedEffect(pending == key) {
                                                    if (pending == key) {
                                                        withFrameNanos { }
                                                        if (req.tryRequestFocus()) pending = null
                                                    }
                                                }
                                                ProgCell(
                                                    prog = p,
                                                    now = now,
                                                    recorded = p.title.isNotEmpty() && viewModel.isRecorded(ch, p),
                                                    note = ch.guideNote,
                                                    catchUp = viewModel.canCatchUp(ch, p),
                                                    onClick = { onCellOk(ch, p) },
                                                    onLongClick = { actions = ch to p },
                                                    modifier =
                                                        Modifier
                                                            .offset(x = x)
                                                            .width((w - 2.dp).coerceAtLeast(2.dp))
                                                            .fillMaxHeight()
                                                            .padding(vertical = 2.dp)
                                                            .focusRequester(req)
                                                            .onFocusChanged {
                                                                if (it.isFocused) {
                                                                    focusedRow = ci
                                                                    focusedChannel = ch
                                                                    focusedProg = p.takeIf { pr -> pr.title.isNotEmpty() }
                                                                    viewModel.lastFocusKey = key
                                                                }
                                                            }.onPreviewKeyEvent { e ->
                                                                if (e.type != KeyEventType.KeyDown) {
                                                                    false
                                                                } else {
                                                                    onGridKey(ci, ch, p, e.key, e.nativeKeyEvent.repeatCount)
                                                                }
                                                            },
                                                )
                                                }
                                            }
                                        }
                                    }
                                }
                                if (state.darkCount > 0) {
                                    item(key = "dark") {
                                        TabChip(
                                            if (state.showDark) "Hide ${state.darkCount} off-air event channels" else "${state.darkCount} event channels are off air · Show",
                                            false,
                                            Modifier.padding(top = 8.dp, start = 4.dp),
                                        ) { viewModel.toggleDark() }
                                    }
                                }
                            }
                            if (backHint) {
                                Text(
                                    "Back again to leave",
                                    color = JellytipPalette.Vanilla,
                                    fontFamily = JellytipFontFamily,
                                    fontSize = 15.sp,
                                    modifier =
                                        Modifier
                                            .align(Alignment.BottomCenter)
                                            .padding(bottom = 24.dp)
                                            .background(Color.Black.copy(alpha = 0.8f), RoundedCornerShape(8.dp))
                                            .padding(horizontal = 16.dp, vertical = 8.dp),
                                )
                            }
                            // Now line across the rows
                            if (now in ws until ws + IptvRules.WINDOW_SECS) {
                                Box(
                                    Modifier
                                        .offset(x = CHANNEL_W + ((now - ws) * dpPerSec.value).dp)
                                        .width(2.dp)
                                        .fillMaxHeight()
                                        .background(JellytipPalette.Jelly),
                                )
                            }
                        }
                }
            }
            // Undo for a channel just hidden (over the guide, bottom right)
            val hidden by viewModel.hidden.collectAsState()
            hidden?.let { h ->
                HiddenUndo(
                    h = h,
                    // Focus goes to the neighbour now (never to nothing); to the restored row once the server agreed
                    onUndo = {
                        backToGuide()
                        viewModel.undoHide(h)
                    },
                    onLeave = {
                        viewModel.dismissHidden(h)
                        backToGuide()
                    },
                    onGone = { viewModel.dismissHidden(h) },
                )
            }
            // Hidden (the server agreed): the row is gone, nothing should keep showing it as focused
            LaunchedEffect(hidden) {
                val h = hidden ?: return@LaunchedEffect
                if (focusedChannel?.id == h.ch.id) {
                    focusedChannel = null
                    focusedProg = null
                    focusedRow = -1
                }
            }
            val restored by viewModel.restored.collectAsState()
            LaunchedEffect(restored) {
                val id = restored ?: return@LaunchedEffect
                viewModel.consumeRestored(id)
                pending = keyForChannel(id)
            }
        }
    }
    // Back below the first row: to the top of the guide (same time column); Back at the top leaves as before
    androidx.activity.compose.BackHandler(enabled = gridFocused && focusedRow > 0 && actions == null) {
        jumpRows(focusedRow, -focusedRow)
        if (!backHintShown) {
            backHintShown = true
            backHint = true
        }
    }
    LaunchedEffect(backHint) {
        if (backHint) {
            delay(2_000)
            backHint = false
        }
    }
    ProgrammeActions(
        viewModel = viewModel,
        target = actions,
        now = now,
        onWatch = { ch, t -> openFullScreen(ch, t) },
        onDismiss = { actions = null },
        onHide = { ch ->
            afterHideKey = HideChannelLogic.neighbour(state.channels.orEmpty().map { it.id }, ch.id)?.let(keyForChannel)
            viewModel.hide(ch)
        },
    )
}

/**
 * "Hidden <name>" with Undo for [HideChannelLogic.UNDO_MS] (the hidden row had focus, so Undo takes it): OK = Undo;
 * an arrow, Back or the timeout = back to the guide on the neighbouring row.
 */
@Composable
private fun HiddenUndo(
    h: HiddenChannel,
    onUndo: () -> Unit,
    onLeave: () -> Unit,
    onGone: () -> Unit,
) {
    val req = remember(h) { FocusRequester() }
    // Leaving the guide while it shows: it doesn't come back later
    DisposableEffect(h) { onDispose { onGone() } }
    LaunchedEffect(h) {
        withFrameNanos { }
        req.tryRequestFocus()
        delay(HideChannelLogic.UNDO_MS)
        onLeave()
    }
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.BottomEnd) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.background(Color.Black.copy(alpha = 0.88f), RoundedCornerShape(8.dp)).padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            Text(
                "Hid ${ChannelName.clean(h.ch.name)} from the guide (for everyone on this provider)",
                color = JellytipPalette.Vanilla,
                fontFamily = JellytipFontFamily,
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 520.dp),
            )
            Surface(
                onClick = onUndo,
                shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(6.dp)),
                colors =
                    ClickableSurfaceDefaults.colors(
                        containerColor = Color.White.copy(alpha = 0.12f),
                        focusedContainerColor = Color.White,
                        contentColor = JellytipPalette.Vanilla,
                        focusedContentColor = Color.Black,
                    ),
                modifier =
                    Modifier
                        .focusRequester(req)
                        .onPreviewKeyEvent { e ->
                            when (e.key) {
                                // Back: swallowed both ways and acted on at key-up, so the up never reaches the system
                                // (it would leave the guide or trigger its Back-to-top)
                                Key.Back -> {
                                    if (e.type == KeyEventType.KeyUp) onLeave()
                                    true
                                }
                                Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight -> {
                                    if (e.type == KeyEventType.KeyDown) onLeave()
                                    true
                                }
                                else -> false
                            }
                        },
            ) {
                Text("Undo", fontFamily = JellytipFontFamily, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp))
            }
        }
    }
}

@Composable
private fun ProgrammeActions(
    viewModel: JellytipLiveTvViewModel,
    target: Pair<IptvChannel, IptvProg>?,
    now: Long,
    onWatch: (IptvChannel, IptvTarget) -> Unit,
    onDismiss: () -> Unit,
    onHide: (IptvChannel) -> Unit,
) {
    val (ch, p) = target ?: return
    val owned by viewModel.owned.collectAsState()
    val items =
        buildList {
            add(DialogItem("Watch ${ChannelName.clean(ch.name)} live", dismissOnClick = true) { onWatch(ch, IptvTarget(ch.id, ch.name)) })
            if (viewModel.canCatchUp(ch, p)) {
                add(DialogItem(if (p.isOn(now)) "Watch from the start" else "Watch “${p.title}”", dismissOnClick = true) { onWatch(ch, IptvTarget(ch.id, p.title, p.start, p.stop)) })
            }
            if (p.title.isNotEmpty() && p.stop > now && !viewModel.isRecorded(ch, p)) {
                add(DialogItem("Record “${p.title}”", dismissOnClick = true) { viewModel.record(ch, p) })
            }
            add(DialogItem(if (ch.favourite) "Remove from Favourites" else "Add to Favourites", dismissOnClick = true) { viewModel.toggleFavourite(ch) })
            // Owner only: hides it in the provider for everyone on it (Undo for 8 s, or Show again on the web)
            if (HideChannelLogic.target(ch, owned) != null) {
                add(DialogItem("Hide ${ChannelName.clean(ch.name)} from the guide", dismissOnClick = true) { onHide(ch) })
            }
        }
    val subtitle = if (p.title.isNotEmpty()) "${p.title}  ·  ${hhmm(p.start)}–${hhmm(p.stop)}" else ChannelName.clean(ch.name)
    com.github.damontecres.wholphin.jellytip.JellytipDialog(
        showDialog = true,
        title = subtitle,
        dialogItems = items,
        onDismissRequest = onDismiss,
    )
}

@Composable
private fun RecordingsList(
    state: LiveTvState,
    onPlay: (IptvRecording) -> Unit,
    onCancel: (IptvRecording) -> Unit,
    onDelete: (IptvRecording) -> Unit,
) {
    var menu by remember { mutableStateOf<IptvRecording?>(null) }
    var confirmDelete by remember { mutableStateOf<IptvRecording?>(null) }
    Column(Modifier.fillMaxSize()) {
        com.github.damontecres.wholphin.jellytip.iptv.JellytipRecordPausedBanner(state.space, Modifier.padding(bottom = 8.dp))
        state.space?.let { sp ->
            Text(
                text =
                    "Recordings use ${sp.usedGb.toInt()} of ${sp.capGb.toInt()} GB" +
                        (sp.freeGb?.let { " · ${it.toInt()} GB free on the server" } ?: ""),
                color = JellytipPalette.Vanilla.copy(alpha = 0.6f),
                fontFamily = JellytipFontFamily,
                fontSize = 12.sp,
                modifier = Modifier.padding(start = 4.dp, bottom = 6.dp),
            )
        }
        val list = state.recordings
        when {
            list == null -> Text("Loading recordings…", color = JellytipPalette.Vanilla.copy(alpha = 0.6f), fontFamily = JellytipFontFamily, modifier = Modifier.padding(12.dp))
            list.isEmpty() -> Text("Nothing recorded yet. Hold OK on a programme in the guide to record it.", color = JellytipPalette.Vanilla.copy(alpha = 0.6f), fontFamily = JellytipFontFamily, modifier = Modifier.padding(12.dp))
            else ->
                LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxSize()) {
                    items(list, key = { it.id }) { r ->
                        val day = SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(Date(r.start * 1000))
                        val stateText =
                            when (r.state) {
                                "scheduled" -> r.error ?: "Scheduled"
                                "recording" -> "Recording now"
                                "done" -> if (r.watched) "Watched" else "Ready"
                                "failed" -> "Failed" + (r.error?.let { ": $it" } ?: "")
                                else -> "Cancelled"
                            }
                        Surface(
                            onClick = { if (r.playable && r.state != "recording") onPlay(r) else menu = r },
                            onLongClick = { menu = r },
                            shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(4.dp)),
                            border = com.github.damontecres.wholphin.jellytip.JellytipSurfaceFocus.border(RoundedCornerShape(4.dp)),
                            scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
                            colors =
                                ClickableSurfaceDefaults.colors(
                                    containerColor = Color.White.copy(alpha = 0.06f),
                                    focusedContainerColor = com.github.damontecres.wholphin.jellytip.JellytipSurfaceFocus.Pastel,
                                    contentColor = JellytipPalette.Vanilla,
                                    focusedContentColor = com.github.damontecres.wholphin.jellytip.JellytipSurfaceFocus.Ink,
                                    pressedContainerColor = com.github.damontecres.wholphin.jellytip.JellytipSurfaceFocus.Pastel,
                                    pressedContentColor = com.github.damontecres.wholphin.jellytip.JellytipSurfaceFocus.Ink,
                                ),
                            modifier = Modifier.fillMaxWidth().height(ROW_H),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(16.dp),
                                modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
                            ) {
                                if (r.state == "recording") Box(Modifier.size(8.dp).clip(RoundedCornerShape(50)).background(JellytipPalette.Jelly))
                                Text(r.title, fontFamily = JellytipFontFamily, fontWeight = FontWeight.Medium, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                Text("${ChannelName.clean(r.channel)}  ·  $day ${hhmm(r.start)}–${hhmm(r.stop)}", fontFamily = JellytipFontFamily, fontSize = 12.sp, maxLines = 1)
                                Text(stateText, fontFamily = JellytipFontFamily, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(180.dp))
                            }
                        }
                    }
                }
        }
    }
    menu?.let { r ->
        val items =
            buildList {
                if (r.playable && r.state != "recording") add(DialogItem("Play", dismissOnClick = true) { onPlay(r) })
                addAll(recordingSheetItems(r, onPlay = { onPlay(r) }, onCancel = { onCancel(r) }))
                if (!r.upcoming) add(DialogItem("Delete", dismissOnClick = true) { confirmDelete = r })
            }
        com.github.damontecres.wholphin.jellytip.JellytipDialog(showDialog = true, title = recordingSheetTitle(r, r.title), dialogItems = items, onDismissRequest = { menu = null })
    }
    confirmDelete?.let { r ->
        ConfirmDeleteDialog(
            itemTitle = r.title,
            onCancel = { confirmDelete = null },
            onConfirm = {
                confirmDelete = null
                onDelete(r)
            },
        )
    }
}

/** False when [LivePreview] would draw only an empty box: idle, and no channel focused (no text, no player). */
internal fun livePreviewShown(
    playState: IptvPlayState,
    focused: IptvChannel?,
): Boolean = playState !is IptvPlayState.Idle || focused != null

@Composable
internal fun LivePreview(
    playerOf: () -> androidx.media3.exoplayer.ExoPlayer?,
    playState: IptvPlayState,
    focused: IptvChannel?,
    modifier: Modifier,
) {
    val player = playerOf()
    Box(modifier.clip(RoundedCornerShape(6.dp)).background(Color(0xFF141414))) {
        if (player != null && (playState is IptvPlayState.Playing || playState is IptvPlayState.Opening)) {
            PlayerSurface(player = player, surfaceType = SURFACE_TYPE_TEXTURE_VIEW, modifier = Modifier.fillMaxSize())
        }
        val text =
            when (playState) {
                is IptvPlayState.Opening -> "Tuning ${playState.target.label}…"
                is IptvPlayState.Full -> playState.message
                is IptvPlayState.Failed -> playState.message
                is IptvPlayState.Playing -> null
                IptvPlayState.Idle -> focused?.let { "Preview starts when you stop on a channel" }
            }
        text?.let {
            Text(
                text = it,
                color = JellytipPalette.Vanilla.copy(alpha = 0.8f),
                fontFamily = JellytipFontFamily,
                fontSize = 12.sp,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.align(Alignment.Center).padding(10.dp),
            )
        }
    }
}

@Composable
internal fun FocusInfo(
    ch: IptvChannel?,
    prog: IptvProg?,
    now: Long,
    message: String?,
    modifier: Modifier,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = modifier) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (prog?.kind != "live" || prog?.isOn(now) == true) KindPill(prog?.shownKind)
            if (ch?.sport == true || prog?.sport == true) SportMark(JellytipPalette.Vanilla.copy(alpha = 0.7f), 13.dp)
            Text(
                text = listOfNotNull(ch?.num?.toString(), ch?.name?.let(ChannelName::clean), ch?.let { alsoOnText((it.alternates + it.alternateChannels.map { a -> a.id }).distinct().size) }).joinToString("  "),
                color = JellytipPalette.Vanilla.copy(alpha = 0.7f),
                fontFamily = JellytipFontFamily,
                fontSize = 13.sp,
                maxLines = 1,
            )
            QualityChips(ch?.quality)
        }
        Text(
            text = prog?.title ?: ch?.let { it.guideNote ?: "No guide information" } ?: "",
            color = JellytipPalette.Vanilla,
            fontFamily = JellytipFontFamily,
            fontWeight = FontWeight.Medium,
            fontSize = 20.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        prog?.let { p ->
            val left = if (p.isOn(now)) "  ·  ${IptvContinueRules.leftText((p.stop - now).toDouble())}" else ""
            Text(
                text = "${hhmm(p.start)}–${hhmm(p.stop)}$left",
                color = JellytipPalette.Vanilla.copy(alpha = 0.7f),
                fontFamily = JellytipFontFamily,
                fontSize = 13.sp,
            )
            p.desc?.let {
                Text(it, color = JellytipPalette.Vanilla.copy(alpha = 0.75f), fontFamily = JellytipFontFamily, fontSize = 13.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
        }
        Text(
            text = message ?: "OK  watch full screen   ·   hold OK  favourite",
            color = JellytipPalette.Vanilla.copy(alpha = com.github.damontecres.wholphin.jellytip.JellytipLayout.TEXT_ALPHA),
            fontFamily = JellytipFontFamily,
            fontSize = 12.sp,
            maxLines = 1,
        )
    }
}

@Composable
internal fun TimeRuler(
    ws: Long,
    dpPerSec: Dp,
    modifier: Modifier,
) {
    Box(modifier) {
        var t = ws
        while (t < ws + IptvRules.WINDOW_SECS) {
            Text(
                text = hhmm(t),
                color = JellytipPalette.Vanilla.copy(alpha = 0.6f),
                fontFamily = JellytipFontFamily,
                fontSize = 12.sp,
                modifier = Modifier.offset(x = ((t - ws) * dpPerSec.value).dp + 4.dp),
            )
            t += IptvRules.HALF_HOUR
        }
    }
}

@Composable
private fun ChannelCell(
    ch: IptvChannel,
    focusedRow: Boolean,
    modifier: Modifier,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier.padding(end = 8.dp),
    ) {
        Box(Modifier.size(44.dp, 30.dp), contentAlignment = Alignment.Center) {
            var failed by remember(ch.logo) { mutableStateOf(false) }
            if (ch.logo != null && !failed) {
                AsyncImage(
                    // Small logo size (the server scales to fit 96 px)
                    model = if (ch.logo.contains('?')) ch.logo else "${ch.logo}?s=96",
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    onError = { failed = true },
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Text(
                    text = initials(ch.name),
                    color = JellytipPalette.Vanilla.copy(alpha = 0.7f),
                    fontFamily = JellytipFontFamily,
                    fontWeight = FontWeight.Medium,
                    fontSize = 12.sp,
                )
            }
        }
        val q = ch.quality
        val hasChips = q != null && (q.label != null || q.audioLabel != null || q.slow)
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (ch.sport == true) SportMark(JellytipPalette.Vanilla.copy(alpha = 0.7f), 11.dp)
                Text(
                    text = (if (ch.favourite) "★ " else "") + ChannelName.clean(ch.name),
                    color = JellytipPalette.Vanilla.copy(alpha = if (focusedRow) 1f else 0.75f),
                    fontFamily = JellytipFontFamily,
                    fontWeight = if (focusedRow) FontWeight.Medium else FontWeight.Normal,
                    fontSize = 13.sp,
                    // Room for the quality line below when the channel was probed
                    maxLines = if (hasChips) 1 else 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (hasChips) QualityChips(q)
        }
    }
}

internal fun initials(name: String): String =
    ChannelName
        .clean(name)
        .split(Regex("""\s+"""))
        .filter { it.isNotBlank() && it.first().isLetterOrDigit() }
        .take(2)
        .joinToString("") { it.first().uppercase() }

@Composable
private fun ProgCell(
    prog: IptvProg,
    now: Long,
    recorded: Boolean,
    catchUp: Boolean,
    note: String?,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier,
) {
    val onNow = prog.isOn(now)
    val past = prog.stop <= now
    Surface(
        onClick = onClick,
        onLongClick = onLongClick,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(4.dp)),
        border = com.github.damontecres.wholphin.jellytip.JellytipSurfaceFocus.border(RoundedCornerShape(4.dp)),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        colors =
            ClickableSurfaceDefaults.colors(
                containerColor = Color.White.copy(alpha = if (onNow) 0.12f else if (past) 0.03f else 0.07f),
                focusedContainerColor = com.github.damontecres.wholphin.jellytip.JellytipSurfaceFocus.Pastel,
                contentColor = JellytipPalette.Vanilla.copy(alpha = if (past) 0.5f else 0.9f),
                focusedContentColor = com.github.damontecres.wholphin.jellytip.JellytipSurfaceFocus.Ink,
                pressedContainerColor = com.github.damontecres.wholphin.jellytip.JellytipSurfaceFocus.Pastel,
                pressedContentColor = com.github.damontecres.wholphin.jellytip.JellytipSurfaceFocus.Ink,
            ),
        modifier = modifier,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            modifier = Modifier.align(Alignment.CenterStart).padding(horizontal = 8.dp),
        ) {
            if (recorded) Box(Modifier.size(7.dp).clip(RoundedCornerShape(50)).background(JellytipPalette.Jelly))
            // LIVE only while it is on; REPLAY whenever the server says so
            if (prog.kind != "live" || onNow) KindPill(prog.shownKind)
            Text(
                text = (if (catchUp) "↺ " else "") + prog.title.ifEmpty { note ?: "No guide information" },
                fontFamily = JellytipFontFamily,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun TabChip(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(16.dp)),
        border = com.github.damontecres.wholphin.jellytip.JellytipSurfaceFocus.border(RoundedCornerShape(16.dp)),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        colors =
            ClickableSurfaceDefaults.colors(
                containerColor = if (selected) JellytipPalette.Vanilla.copy(alpha = 0.18f) else Color.Transparent,
                focusedContainerColor = com.github.damontecres.wholphin.jellytip.JellytipSurfaceFocus.Pastel,
                contentColor = JellytipPalette.Vanilla,
                focusedContentColor = com.github.damontecres.wholphin.jellytip.JellytipSurfaceFocus.Ink,
                pressedContainerColor = com.github.damontecres.wholphin.jellytip.JellytipSurfaceFocus.Pastel,
                pressedContentColor = com.github.damontecres.wholphin.jellytip.JellytipSurfaceFocus.Ink,
            ),
        modifier = modifier,
    ) {
        Text(
            text = label,
            fontFamily = JellytipFontFamily,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            fontSize = 13.sp,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 5.dp),
        )
    }
}
