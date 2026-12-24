package com.github.damontecres.wholphin.jellytip.search

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.jellytip.JellytipAdmin
import com.github.damontecres.wholphin.jellytip.JellytipInputGuard
import com.github.damontecres.wholphin.jellytip.JellytipSurfaceFocus
import com.github.damontecres.wholphin.jellytip.askchat.AskChat
import com.github.damontecres.wholphin.jellytip.askchat.AskChatUi
import com.github.damontecres.wholphin.jellytip.askchat.ChatError
import com.github.damontecres.wholphin.jellytip.askchat.ChatTitle
import com.github.damontecres.wholphin.jellytip.askchat.JellytipAskChatPage
import com.github.damontecres.wholphin.jellytip.askchat.JellytipAskChatViewModel
import com.github.damontecres.wholphin.jellytip.cards.JellytipTitleOpen
import com.github.damontecres.wholphin.jellytip.debug.JellytipTrace
import com.github.damontecres.wholphin.jellytip.details.resolveIptvSeriesPlay
import com.github.damontecres.wholphin.jellytip.discover.DiscoverTitle
import com.github.damontecres.wholphin.jellytip.discover.JellytipDiscoverService
import com.github.damontecres.wholphin.jellytip.discover.RequestState
import com.github.damontecres.wholphin.jellytip.home.JellytipPalette
import com.github.damontecres.wholphin.jellytip.home.JellytipTrailerControl
import com.github.damontecres.wholphin.jellytip.iptv.IptvChannel
import com.github.damontecres.wholphin.jellytip.iptv.IptvOnNow
import com.github.damontecres.wholphin.jellytip.iptv.IptvStreamFail
import com.github.damontecres.wholphin.jellytip.iptv.IptvTarget
import com.github.damontecres.wholphin.jellytip.iptv.IptvVodItem
import com.github.damontecres.wholphin.jellytip.iptv.JellytipIptvPlayback
import com.github.damontecres.wholphin.jellytip.iptv.JellytipIptvService
import com.github.damontecres.wholphin.jellytip.iptv.JellytipIptvState
import com.github.damontecres.wholphin.jellytip.iptv.JellytipIptvVodService
import com.github.damontecres.wholphin.jellytip.iptv.JellytipReminders
import com.github.damontecres.wholphin.jellytip.iptv.nowSec
import com.github.damontecres.wholphin.jellytip.kids.JellytipKids
import com.github.damontecres.wholphin.jellytip.kids.KidsLibraryService
import com.github.damontecres.wholphin.jellytip.kids.KidsRules
import com.github.damontecres.wholphin.jellytip.rows.JellytipRowsService
import com.github.damontecres.wholphin.services.NavigationManager
import com.github.damontecres.wholphin.ui.components.VoiceInputManager
import com.github.damontecres.wholphin.ui.components.VoiceInputState
import com.github.damontecres.wholphin.ui.components.VoiceSearchButton
import com.github.damontecres.wholphin.ui.nav.Destination
import com.github.damontecres.wholphin.ui.theme.JellytipFontFamily
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.userLibraryApi
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.serializer.toUUIDOrNull
import timber.log.Timber

/**
 * The Search page: one box, one route (/v1/search, asked by [SearchRun]), the groups of [SearchPages]. The chat is asked only when the
 * person presses OK on the helper row. Everything here survives Back, so a title's page returns to the same card and results.
 */
@HiltViewModel
class JellytipSearchViewModel
    @Inject
    constructor(
        private val service: JellytipSearchService,
        val voiceInputManager: VoiceInputManager,
        private val navigationManager: NavigationManager,
        private val iptv: JellytipIptvService,
        private val playback: JellytipIptvPlayback,
        private val vod: JellytipIptvVodService,
        private val library: KidsLibraryService,
        private val rows: JellytipRowsService,
        discover: JellytipDiscoverService,
        private val api: ApiClient,
        val reminders: JellytipReminders,
    ) : ViewModel() {
        val run = SearchRun(viewModelScope, { q, types, submit -> service.ask(q, types, submit) }, ::rights)
        val play = SearchPlay<Destination>(viewModelScope, { navigationManager.backStack.lastOrNull() }) { navigationManager.navigateTo(it, "search play") }
        val requests: StateFlow<Map<String, RequestState>> = discover.statuses

        private val _text = MutableStateFlow("")

        /** What the box shows, as typed. */
        val text: StateFlow<String> = _text.asStateFlow()

        private val _idle = MutableStateFlow(SearchIdle())
        val idle: StateFlow<SearchIdle> = _idle.asStateFlow()

        /** null = asking the server; false = it has no search of its own (404): the app's older page is used. */
        private val _available = MutableStateFlow(service.available)
        val available: StateFlow<Boolean?> = _available.asStateFlow()

        private val _help = MutableStateFlow(false)

        /** The suggestions are open, for the words in the box. */
        val help: StateFlow<Boolean> = _help.asStateFlow()

        /** The card a page was opened from: Back lands on it. */
        var returnTo: String? = null
            private set
        private var started = false
        private var idleLoaded = false
        private var recorded: String? = null

        fun rights() = SearchRights(limited = JellytipKids.rulesFlow.value != KidsRules.Adult, admin = JellytipAdmin.isAdmin)

        /** The page is on screen: the first time, or again after Back. */
        fun shown(initial: String) {
            viewModelScope.launch {
                val s = service.suggest()
                _available.value = service.available ?: (s != null)
                if (s != null) _idle.update { it.copy(recent = s.recent) }
            }
            if (started) return
            started = true
            if (initial.isNotBlank()) setText(initial, now = true)
            viewModelScope.launch { loadIdle() }
            viewModelScope.launch {
                combine(JellytipKids.rulesFlow, JellytipAdmin.isAdminFlow) { k, a -> k to a }.distinctUntilChanged().drop(1).collect {
                    play.cancel()
                    closeHelp()
                    run.rightsChanged()
                    loadIdle()
                }
            }
            viewModelScope.launch { run.state.collect { if (it.missing) _available.value = false } }
        }

        private suspend fun loadIdle() {
            val limited = rights().limited
            val fresh = guarded("New to watch") { newToWatch() }.orEmpty()
            _idle.update { it.copy(fresh = fresh, onNow = if (limited) emptyList() else it.onNow) }
            if (limited) return
            val on = guarded("On now") { iptv.peekOnNow() ?: iptv.onNow() }.orEmpty()
            if (rights().limited) return // changed while that was out
            _idle.update { it.copy(onNow = on.take(IDLE_CARDS).map { o -> PageItem.Programme(o) }) }
            idleLoaded = true
        }

        /**
         * The page is back on screen: what is on now may have changed while he was away. The card he is on ([focused], or the one he is
         * coming back to) keeps its place even when it is over, so the focus doesn't move. No answer: the cards there are stay.
         */
        fun refreshOnNow(focused: () -> String?) {
            if (!idleLoaded || rights().limited) return
            viewModelScope.launch {
                val on = guarded("On now") { iptv.peekOnNow() ?: iptv.onNow() }.orEmpty()
                if (on.isEmpty() || rights().limited) return@launch
                val key = focused() ?: returnTo
                _idle.update { s ->
                    val next = on.take(IDLE_CARDS).map { o -> PageItem.Programme(o) }.toMutableList<PageItem>()
                    val at = s.onNow.indexOfFirst { key == "idle|now/${it.key}" }
                    if (at >= 0 && next.none { it.key == s.onNow[at].key }) next.add(at.coerceAtMost(next.size), s.onNow[at])
                    s.copy(onNow = next)
                }
            }
        }

        /** Home's own row of new titles, in its order. */
        private suspend fun newToWatch(): List<PageItem> {
            val row = (rows.peek("home") ?: rows.load("home"))?.rows?.firstOrNull { it.family == "new" } ?: return emptyList()
            val here = (rows.peekItems(row) ?: rows.items(row)).orEmpty().mapNotNull { it.toResult() }
            val tv = row.iptvItems.map { it.toResult() }
            val order = row.order.map(::plainId)
            val all = here + tv
            val sorted = if (order.isEmpty()) all else all.sortedBy { r -> order.indexOf(plainId(r.id?.toString() ?: r.iptvId.orEmpty())).let { if (it < 0) Int.MAX_VALUE else it } }
            return sorted.take(IDLE_CARDS).map { PageItem.Title(it) }
        }

        private suspend fun <T> guarded(
            what: String,
            load: suspend () -> T,
        ): T? =
            try {
                load()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "Search: %s", what)
                null
            }

        /** [now]: said or picked, not typed. */
        fun setText(
            t: String,
            now: Boolean = false,
        ) {
            _text.value = t
            if (SearchRun.tidy(t) != run.state.value.words) {
                play.cancel()
                closeHelp()
                returnTo = null
            }
            run.setWords(t, now)
        }

        /** Enter: the words are complete. Typing has asked for them already; a failed search is asked again. */
        fun submit() {
            val s = run.state.value
            if (s.failed || s.partial) run.retry()
        }

        fun word(w: WordAct) {
            when (w) {
                is WordAct.Search -> setText(w.words, now = true)
                is WordAct.DropFilter -> {
                    val p = run.state.value.page ?: return
                    setText(SearchRules.removeChip(_text.value, p.text, w.chip, p.chips), now = true)
                }
                WordAct.ClearRecent -> {
                    _idle.update { it.copy(recent = emptyList()) }
                    viewModelScope.launch { service.clearRecent() }
                }
                WordAct.AskAgain -> Unit // the page's: it owns the chat
            }
        }

        fun openHelp() {
            _help.value = true
        }

        fun closeHelp() {
            _help.value = false
        }

        /** Results were reached or opened: these words go into Recent, once. */
        fun touched() {
            val q = run.state.value.shown
            if (q.length < SearchRun.MIN_LETTERS || q == recorded) return
            recorded = q
            viewModelScope.launch { service.recordRecent(q) }
        }

        /** The page is being left, or something opened over it: a Play still being looked up does not start any more. */
        fun left() = play.cancel()

        // ---- Remind me ----

        private val _reminding = MutableStateFlow<String?>(null)

        /** The programme card whose reminder is being set or removed. */
        val reminding: StateFlow<String?> = _reminding.asStateFlow()

        private val _notice = MutableStateFlow<String?>(null)

        /** What went wrong with it, for a few seconds. */
        val notice: StateFlow<String?> = _notice.asStateFlow()
        private var noticeJob: Job? = null

        private fun say(t: String?) {
            noticeJob?.cancel()
            _notice.value = t
            if (t != null) {
                noticeJob =
                    viewModelScope.launch {
                        delay(NOTICE_MS)
                        _notice.value = null
                    }
            }
        }

        /** Sets the reminder, or removes the one there is (wherever it was set). The card says "on" only once the server's list has it. */
        fun remind(item: PageItem.Programme) {
            if (_reminding.value != null) return
            val list = reminders.items.value ?: return
            play.cancel()
            touched()
            say(null)
            _reminding.value = item.key
            val mine = reminderOf(list, item.o)?.reminderId
            if (mine != null) {
                reminders.remove(mine) { ok ->
                    _reminding.value = null
                    if (!ok) say(RemindWords.NOT_REMOVED)
                }
            } else {
                reminders.addThenRead(upcomingOf(item.o)) { ok ->
                    _reminding.value = null
                    when {
                        ok == false -> say(RemindWords.REFUSED)
                        reminderOf(reminders.items.value, item.o) == null || ok == null -> say(RemindWords.NOT_SURE)
                    }
                }
            }
        }

        /** How long until a card on the page starts or ends (its button changes then); half a minute at most. */
        fun untilNextChange(): Long {
            val ms = System.currentTimeMillis()
            val cards = run.state.value.page?.groups?.flatMap { it.items } ?: _idle.value.onNow
            val next = cards.filterIsInstance<PageItem.Programme>().flatMap { listOf(it.o.start, it.o.stop) }.map { it * 1000 - ms }.filter { it > 0 }.minOrNull()
            return minOf(30_000L, (next ?: 30_000L) + 50)
        }

        fun open(
            item: PageItem,
            from: String,
        ) {
            opened(item, from)
            when (item) {
                is PageItem.Programme -> openLive(item.o)
                is PageItem.Channel -> openChannel(item.c)
                else -> pageOf(item)?.let { go(it, "search ${from.substringAfter('|')}") }
            }
        }

        private fun opened(
            item: PageItem,
            from: String,
        ) {
            returnTo = from
            play.cancel()
            touched()
            val s = run.state.value
            val page = s.page ?: return
            val r = (item as? PageItem.Title)?.r ?: (item as? PageItem.Person)?.r ?: (item as? PageItem.Collection)?.r ?: return
            val at = SearchPages.positionOf(page, item.key)
            if (at > 0) service.logClick(s.shown, r, at)
        }

        private fun go(
            to: Destination,
            why: String,
        ) {
            JellytipTrailerControl.stop()
            navigationManager.navigateTo(to, why)
        }

        private fun pageOf(item: PageItem): Destination? =
            when (item) {
                is PageItem.Title -> {
                    val r = item.r
                    when {
                        r.source == "library" && r.id != null -> Destination.MediaItem(r.id, if (r.kind == "series") BaseItemKind.SERIES else BaseItemKind.MOVIE)
                        r.source == "iptv" && r.iptvId != null -> JellytipTitleOpen.detailsFor(r.iptvId, r.title, if (r.kind == "film") "movie" else r.kind, r.libraryId, r.sources)
                        else -> r.getPage()
                    }
                }
                is PageItem.Episode -> Destination.JellytipIptvDetails(item.e.showId, item.e.show ?: item.e.title, season = item.e.season)
                is PageItem.Person -> item.r.personId?.let { Destination.MediaItem(it, BaseItemKind.PERSON) }
                is PageItem.Collection ->
                    when {
                        item.r.hubId != null -> Destination.JellytipHubCollection(item.r.hubId, item.r.title)
                        item.r.collectionId != null -> Destination.JellytipCollection(item.r.collectionId, item.r.title)
                        else -> null
                    }
                is PageItem.Listed -> Destination.JellytipList(item.l.slug, item.l.name)
                is PageItem.Programme, is PageItem.Channel -> null
            }

        // ---- Play ----

        fun playBest(
            item: PageItem.Title,
            from: String,
        ) {
            val page = pageOf(item) ?: return
            if (play.starting.value == item.key) return
            opened(item, from)
            JellytipTrailerControl.stop()
            play.play(item.key, page) { target(item.r) }
        }

        /** Where it starts: a film where it stopped, a series at the episode the person is up to. Null = not known, its page opens. */
        private suspend fun target(r: SearchResult): Destination? {
            if (r.source == "library") {
                val id = r.id ?: return null
                if (r.kind == "film") return library.resumeMsOrNull(id)?.let { Destination.Playback(id, it) }
                val t = library.seriesPlayTarget(id) ?: return null
                return t.itemId.toUUIDOrNull()?.let { Destination.Playback(it, t.resumeMs) }
            }
            val id = r.iptvId ?: return null
            val d = vod.detail(id) ?: return null
            if (r.kind == "film") {
                // This copy failed lately: its page knows the other copies
                if (IptvStreamFail.failedLately(IptvStreamFail.failOf(id, d.copies.firstOrNull { it.id == id }?.lastFail), nowSec())) return null
                val at = d.item.progress?.takeIf { it.resumable }?.let { (it.positionSecs * 1000).toLong() } ?: 0L
                return Destination.JellytipIptvPlay(title = d.item.title, vodId = id, resumeMs = at)
            }
            val e = resolveIptvSeriesPlay(d.seasons) ?: return null
            val at = e.episode.progress?.takeIf { e.resumable }?.let { (it.positionSecs * 1000).toLong() } ?: 0L
            return Destination.JellytipIptvPlay(title = "${d.item.title} · ${e.episode.title}", seriesId = id, episodeId = e.episode.id, resumeMs = at)
        }

        // ---- live TV ----

        /** Every programme on the page that is on now (Up and Down in the player go through them). */
        private fun airing(): List<IptvOnNow> {
            val now = nowSec()
            val cards = run.state.value.page?.groups?.flatMap { it.items } ?: _idle.value.onNow
            return cards.filterIsInstance<PageItem.Programme>().map { it.o }.filter { now in it.start until it.stop }
        }

        /** On screen first: a refused navigation must not leave a stream playing with no picture. */
        fun openLive(
            o: IptvOnNow,
            channel: IptvChannel = o.channel,
        ) {
            JellytipTrailerControl.stop()
            if (navigationManager.navigateToChecked(Destination.JellytipLiveTvPlayer(channel.id), "search live OK")) {
                playback.openOnNow(o, airing(), channel, "search live OK")
            }
        }

        private fun openChannel(c: SearchChannel) {
            JellytipTrailerControl.stop()
            if (!navigationManager.navigateToChecked(Destination.JellytipLiveTvPlayer(c.channel.id), "search channel OK")) return
            playback.lineup = run.state.value.page?.groups?.flatMap { it.items }.orEmpty().filterIsInstance<PageItem.Channel>().map { it.c.channel }
            playback.alternates = emptyMap()
            playback.play(IptvTarget(c.channel.id, c.channel.name), "search channel OK")
        }

        /** A library title's own menu needs the whole item. */
        suspend fun libraryItem(r: SearchResult): BaseItem? = r.id?.let { id -> guarded("menu") { BaseItem(api.userLibraryApi.getItem(id).content, false) } }

        private companion object {
            const val IDLE_CARDS = 20
            const val NOTICE_MS = 8_000L

            fun plainId(id: String) = id.replace("-", "").lowercase()
        }
    }

/** The page of a title that is not here, where it is requested; null = it is here, or it has no number to ask for. */
internal fun SearchResult.getPage(): Destination.JellytipDiscover? {
    if (source != "discover" || tmdbId == null) return null
    return Destination.JellytipDiscover(DiscoverTitle(tmdbId = tmdbId, mediaType = if (kind == "series") "tv" else "movie", title = title, year = year, rating = rating, posterUrl = posterUrl))
}

private fun BaseItem.toResult(): SearchResult? {
    val kind =
        when (type) {
            BaseItemKind.MOVIE -> "film"
            BaseItemKind.SERIES -> "series"
            else -> return null
        }
    return SearchResult(kind = kind, source = "library", title = name ?: return null, year = data.productionYear, id = id)
}

private fun IptvVodItem.toResult() =
    SearchResult(
        kind = if (isSeries) "series" else "film",
        source = "iptv",
        title = title,
        year = year,
        tmdbId = tmdbId,
        rating = rating,
        iptvId = id,
        poster = poster,
        backdrop = backdrop,
        quality = quality,
        tech = tech,
        audio = audio,
        libraryId = libraryId,
        sources = sources,
    )

/** What the chat found, as the page's own cards. Library titles only once Jellyfin has shown them to this person. */
internal fun helpOf(
    open: Boolean,
    ui: AskChatUi,
    canGet: Boolean,
): SearchHelp {
    if (!open) return SearchHelp()
    val c = ui.chat
    val here = ui.fetched?.items.orEmpty().associateBy { AskChat.normId(it.id.toString()) }
    val cards =
        c.cards.mapNotNull { t ->
            when (t) {
                is ChatTitle.Library -> here[AskChat.normId(t.id)]?.toResult()
                is ChatTitle.Iptv ->
                    SearchResult(
                        kind = if (t.kind == "series") "series" else "film",
                        source = "iptv",
                        title = t.title ?: return@mapNotNull null,
                        year = t.year,
                        tmdbId = t.tmdbId,
                        iptvId = t.iptvId,
                        poster = t.poster,
                        backdrop = t.backdrop,
                        libraryId = t.libraryId,
                        sources = t.sources,
                    )
                is ChatTitle.Discover ->
                    if (!canGet) {
                        null
                    } else {
                        SearchResult(kind = if (t.kind == "series") "series" else "film", source = "discover", title = t.title, year = t.year, tmdbId = t.tmdbId, posterUrl = t.posterUrl, requested = t.requested)
                    }
            }
        }
    val busy = c.pending != null || c.refining != null || (c.cards.isNotEmpty() && ui.fetched == null)
    return SearchHelp(
        open = true,
        busy = busy,
        reply = c.reply,
        cards = cards.map { PageItem.Title(it) },
        failed =
            when (c.error) {
                null, ChatError.Off -> null
                ChatError.SignedOut -> "You're signed out. Sign in again to get suggestions."
                ChatError.Busy -> "Suggestions are busy right now."
                ChatError.TooLong -> "That's too long. Use fewer words."
                ChatError.Unreachable -> "Suggestions aren't answering."
            }.takeIf { c.pending == null },
        off = c.error == ChatError.Off,
    )
}

/**
 * Search: the companion's when the server has it, else [fallback] (the app's own page). Voice: the mic button, the remote's Search key,
 * holding Search in the side menu, and Google TV's mic (ACTION_SEARCH arrives as [initialQuery]); the words always go into the box.
 */
@Composable
fun JellytipSearchPage(
    initialQuery: String,
    modifier: Modifier = Modifier,
    viewModel: JellytipSearchViewModel = hiltViewModel(),
    /** An old Ask / Chat entry: on a server without the companion's search, it still shows the chat. */
    chatEntry: Boolean = false,
    fallback: @Composable () -> Unit,
) {
    val available by viewModel.available.collectAsState()
    LaunchedEffect(Unit) { viewModel.shown(initialQuery) }
    // A hold that just asked to listen (the token is still unclaimed) on a server without the companion's search: the chat page takes it
    val listenPending = JellytipSearchButton.listen.collectAsState().value != 0L
    var oldServerChat by remember { mutableStateOf(chatEntry) }
    if (listenPending && !oldServerChat) oldServerChat = true // latched: the chat page claims the token (it goes back to 0)
    when (available) {
        false -> if (oldServerChat) JellytipAskChatPage(modifier = modifier) else fallback()
        null -> Box(modifier.fillMaxSize().background(JellytipPalette.Night))
        true -> SearchHost(viewModel, hiltViewModel(), modifier)
    }
}

/** The page with its view models: the search, and the chat that is asked from the helper row (and hears a held Search button). */
@Composable
internal fun SearchHost(
    viewModel: JellytipSearchViewModel,
    chat: JellytipAskChatViewModel,
    modifier: Modifier = Modifier,
    menus: @Composable (SearchMenus) -> Unit = { SearchMenusHost(it, viewModel) },
) {
    val text by viewModel.text.collectAsState()
    val run by viewModel.run.state.collectAsState()
    val idle by viewModel.idle.collectAsState()
    val help by viewModel.help.collectAsState()
    val requests by viewModel.requests.collectAsState()
    val starting by viewModel.play.starting.collectAsState()
    val rules by JellytipKids.rulesFlow.collectAsState()
    val admin by JellytipAdmin.isAdminFlow.collectAsState()
    val chatUi by chat.ui.collectAsState()
    val limited = rules != KidsRules.Adult
    val focus = remember { SearchFocus() }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { viewModel.refreshOnNow { focus.current } }
    val menu = remember { SearchMenus() }
    val now by produceState(nowSec(), run.page, idle) {
        while (true) {
            value = nowSec()
            delay(viewModel.untilNextChange())
        }
    }
    val hasIptv = JellytipIptvState.rememberHasIptv()
    val canRemind by viewModel.reminders.available.collectAsState()
    val reminderList by viewModel.reminders.items.collectAsState()
    val reminding by viewModel.reminding.collectAsState()
    val notice by viewModel.notice.collectAsState()
    LaunchedEffect(limited, hasIptv) { if (!limited && hasIptv) viewModel.reminders.start() }
    val reminders = reminderList.takeIf { canRemind == true && !limited && hasIptv }
    // A sheet or the microphone over the page: a Play still being looked up must not start under it
    val mic by viewModel.voiceInputManager.state.collectAsState()
    LaunchedEffect(menu.open, mic) { if (menu.open || mic is VoiceInputState.Starting || mic is VoiceInputState.Listening) viewModel.left() }

    // Closed, or other words: what was asked is dropped
    LaunchedEffect(help) { if (!help && chat.hasTurns()) chat.startOver() }

    fun said(words: String) {
        JellytipTrace.log("search", "voice result (${words.length} letters)")
        viewModel.setText(words, now = true)
        scope.launch { focus.go(emptyList(), SearchRows.BOX) }
    }

    HoldToTalk(chat, onStart = {
        viewModel.left()
        viewModel.closeHelp()
        if (chat.hasTurns()) chat.startOver()
        chat.setText("")
        scope.launch { focus.go(emptyList(), SearchRows.BOX) }
    }, onWords = ::said)

    DisposableEffect(viewModel) {
        val listen: () -> Unit = { if (viewModel.voiceInputManager.isAvailable) viewModel.voiceInputManager.startListening() }
        JellytipSearchButton.pageVoice = listen
        onDispose {
            if (JellytipSearchButton.pageVoice === listen) JellytipSearchButton.pageVoice = null
            viewModel.left()
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { viewModel.left() }

    val voice = chatUi.voice
    val canTalk = remember { chat.chatVoice.isAvailable }
    val view =
        SearchView(
            text = if (voice.listening) chatUi.text else text,
            run = run,
            idle = idle,
            help = helpOf(help, chatUi, canGet = run.page?.canGet ?: (admin && !limited)),
            limited = limited,
            hasIptv = hasIptv,
            reminders = reminders,
            reminding = reminding,
            notice = notice,
            requests = requests,
            starting = starting,
            voiceLine =
                when {
                    voice.listening -> if (voice.tap) "Listening…" else "Listening… let go when you're done"
                    voice.errorRes != null -> stringResource(voice.errorRes)
                    else -> null
                },
            canTalk = canTalk,
        )

    BackHandler(enabled = view.help.open && !limited) {
        viewModel.closeHelp()
        scope.launch { focus.go(SearchRows.of(view), SearchRows.HELPER) }
    }

    fun ask() {
        val words = run.words
        if (limited || words.length < SearchRun.MIN_LETTERS) return
        if (help && chat.hasTurns()) {
            if (view.help.failed != null) chat.retry()
            return
        }
        viewModel.left()
        viewModel.openHelp()
        chat.submit(words)
    }

    val actions =
        SearchActions(
            onText = {
                if (voice.errorRes != null) chat.setText("")
                viewModel.setText(it)
            },
            onSubmit = viewModel::submit,
            onRetry = viewModel.run::retry,
            onOpen = { item, from ->
                val act = (item as? PageItem.Programme)?.let { liveAct(it.o, nowSec(), has = reminders != null) }
                when {
                    item !is PageItem.Programme || act == LiveAct.WATCH -> viewModel.open(item, from)
                    act == LiveAct.REMIND -> viewModel.remind(item)
                    else -> {
                        viewModel.left()
                        menu.ahead(item.o, reminders)
                    }
                }
            },
            onHold = { item ->
                viewModel.left()
                when (item) {
                    is PageItem.Title ->
                        if (item.r.source == "library") {
                            scope.launch { viewModel.libraryItem(item.r)?.let { menu.library = it } }
                        } else {
                            menu.title = item.r
                        }
                    is PageItem.Programme -> if (nowSec() in item.o.start until item.o.stop) menu.live = item.o else menu.ahead(item.o, reminders)
                    else -> Unit
                }
            },
            onPlay = viewModel::playBest,
            onWord = { if (it == WordAct.AskAgain) ask() else viewModel.word(it) },
            onHelp = ::ask,
            onTouched = viewModel::touched,
            onHelpFocused = chat::setGridFocused,
        )

    SearchContent(
        view,
        actions,
        modifier.onPreviewKeyEvent { e ->
            // The remote's Search / mic key: listen right away
            if (e.type == KeyEventType.KeyUp && (e.key == Key.Search || e.key == Key.VoiceAssist) && viewModel.voiceInputManager.isAvailable) {
                viewModel.voiceInputManager.startListening()
                true
            } else {
                false
            }
        },
        focus = focus,
        returnTo = remember { viewModel.returnTo },
        now = now,
    ) {
        VoiceSearchButton(onSpeechResult = ::said, voiceInputManager = viewModel.voiceInputManager)
    }
    menus(menu)
}

/** Search held (side menu or remote): listen while OK is down, with the chat's recognizer; the words go to the search box. */
@Composable
private fun HoldToTalk(
    chat: JellytipAskChatViewModel,
    onStart: () -> Unit,
    onWords: (String) -> Unit,
) {
    val words by androidx.compose.runtime.rememberUpdatedState(onWords)
    DisposableEffect(chat) {
        // Always taken: nothing that is said reaches the chat by itself
        chat.voiceRoute = { t ->
            if (t.isNotBlank()) words(t)
            true
        }
        onDispose { chat.voiceRoute = null }
    }
    val permission =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) chat.micTap() else chat.micPermissionDenied()
        }
    val token by JellytipSearchButton.listen.collectAsState()
    LaunchedEffect(token) {
        if (!JellytipSearchButton.takeListen(token)) return@LaunchedEffect
        val v = chat.chatVoice
        if (!v.isAvailable) {
            JellytipTrace.log("search", "hold: no recognizer, not listening")
            return@LaunchedEffect
        }
        if (chat.ui.value.voice.listening && !JellytipInputGuard.isHeld()) return@LaunchedEffect
        onStart()
        when {
            !v.hasPermission -> permission.launch(android.Manifest.permission.RECORD_AUDIO)
            JellytipInputGuard.isHeld() -> {
                chat.micDown()
                JellytipInputGuard.holdUntilRelease { chat.micUp() }
            }
            else -> chat.micTap()
        }
    }
}

/** One box (23-Nov): the box says what it takes. */
internal const val ONE_BOX_PLACEHOLDER = "Films, shows, people, live TV"

@Composable
internal fun Chip(
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(16.dp)
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = ClickableSurfaceDefaults.shape(shape),
        border = JellytipSurfaceFocus.border(shape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        colors = JellytipSurfaceFocus.colors(container = JellytipPalette.Vanilla.copy(alpha = 0.12f)),
    ) {
        Text(label, fontFamily = JellytipFontFamily, fontSize = 13.sp, maxLines = 1, modifier = Modifier.padding(horizontal = 14.dp, vertical = 5.dp))
    }
}
