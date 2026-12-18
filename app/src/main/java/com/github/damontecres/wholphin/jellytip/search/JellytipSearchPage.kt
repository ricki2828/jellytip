package com.github.damontecres.wholphin.jellytip.search

import com.github.damontecres.wholphin.jellytip.cards.JellytipTitleOpen
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.github.damontecres.wholphin.jellytip.JellytipLayout
import com.github.damontecres.wholphin.jellytip.JellytipSurfaceFocus
import com.github.damontecres.wholphin.jellytip.cards.JellytipTech
import com.github.damontecres.wholphin.jellytip.debug.JellytipTrace
import com.github.damontecres.wholphin.jellytip.discover.DiscoverTitle
import com.github.damontecres.wholphin.jellytip.home.JellytipPalette
import com.github.damontecres.wholphin.jellytip.jellytipTileBorder
import com.github.damontecres.wholphin.jellytip.jellytipTileGlow
import com.github.damontecres.wholphin.jellytip.jellytipTileScale
import com.github.damontecres.wholphin.jellytip.rows.JellytipServerRow
import com.github.damontecres.wholphin.jellytip.rows.JellytipServerRowView
import com.github.damontecres.wholphin.services.NavigationManager
import com.github.damontecres.wholphin.ui.LocalImageUrlService
import com.github.damontecres.wholphin.ui.cards.ItemRowTitle
import com.github.damontecres.wholphin.ui.components.SearchEditTextBox
import com.github.damontecres.wholphin.ui.components.VoiceInputManager
import com.github.damontecres.wholphin.ui.components.VoiceSearchButton
import com.github.damontecres.wholphin.ui.nav.Destination
import com.github.damontecres.wholphin.ui.theme.JellytipFontFamily
import com.github.damontecres.wholphin.ui.tryRequestFocus
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.ImageType
import java.util.Locale
import javax.inject.Inject

data class JellytipSearchState(
    val query: String = "",
    val answer: SearchAnswer? = null,
    val searching: Boolean = false,
    val suggest: SearchSuggest? = null,
    /** null = asking the server; false = no 10x search (404): the app's own page is used. */
    val available: Boolean? = null,
    val failed: Boolean = false,
)

@HiltViewModel
class JellytipSearchViewModel
    @Inject
    constructor(
        val service: JellytipSearchService,
        val voiceInputManager: VoiceInputManager,
        val navigationManager: NavigationManager,
    ) : ViewModel() {
        private val _state = MutableStateFlow(JellytipSearchState(available = service.available))
        val state: StateFlow<JellytipSearchState> = _state
        private var job: Job? = null
        private var findJob: Job? = null
        private val latest = LatestRequest()

        /** Search fix 2: a submitted search found nothing and the server said to ask Chat: the page sends these words to the chat. */
        private val _escalations = MutableSharedFlow<String>(extraBufferCapacity = 4)
        val escalations: SharedFlow<String> = _escalations
        private var started = false
        private var lastSubmitAnswerQ: String? = null

        fun start(initial: String) {
            if (started) return
            started = true
            viewModelScope.launch {
                val s = service.suggest()
                _state.update { it.copy(suggest = s ?: it.suggest, available = service.available ?: (s != null)) }
                if (initial.isNotBlank() && service.available == true) setQuery(initial, immediate = true)
            }
        }

        fun setQuery(
            q: String,
            immediate: Boolean = false,
            submit: Boolean = false,
        ) {
            _state.update { it.copy(query = q) }
            job?.cancel()
            if (!immediate && !submit) dropFindInFlight()
            val reqId = latest.next()
            if (q.trim().length < 2) {
                lastSubmitAnswerQ = null
                _state.update { it.copy(answer = null, searching = false, failed = false) }
                return
            }
            val qTrim = q.trim()
            if (!lastSubmitAnswerQ.equals(qTrim, ignoreCase = true)) lastSubmitAnswerQ = null
            job =
                viewModelScope.launch {
                    val wait = SearchFix.debounceMs(immediate, submit)
                    if (wait > 0) delay(wait)
                    _state.update { it.copy(searching = true) }
                    val a = service.search(qTrim, submit = submit)
                    // A newer query took over while this one was out: drop the stale answer
                    if (!latest.isCurrent(reqId) || _state.value.query.trim() != qTrim) return@launch
                    if (service.available == false) {
                        _state.update { it.copy(available = false) }
                        return@launch
                    }
                    if (a != null && submit) lastSubmitAnswerQ = qTrim
                    _state.update { it.copy(answer = a ?: it.answer, searching = false, failed = a == null) }
                    JellytipTrace.log("search", "q='$qTrim' submit=$submit groups=${a?.groups?.map { "${it.type}:${it.total}" }} pending=${a?.pending} qFixed=${a?.qFixed} escalate=${a?.escalate?.q}")
                    SearchFix.escalationFor(a, submit)?.let { _escalations.tryEmit(it) }
                    if (a != null && a.pending.isNotEmpty()) {
                        runPendingFollowup(qTrim, a, submit = submit)
                    }
                }
        }

        /** A typing edit: a /v1/find still out is stale (its decision must not switch the view or send the old words to Chat). */
        private fun dropFindInFlight() {
            if (findJob?.isActive != true) return
            findJob?.cancel()
            findJob = null
            _find.update { it.copy(deciding = false, seq = it.seq + 1) }
        }

        /** Apply the `submit=1` search answer embedded inside `/v1/find` (carries nonEnFallback / nearMiss / submit discover). */
        private fun applySubmitAnswer(
            q: String,
            a: SearchAnswer,
        ) {
            val qTrim = q.trim()
            val curQ = _state.value.query.trim()
            if (curQ.isNotEmpty() && !curQ.equals(qTrim, ignoreCase = true)) return
            job?.cancel()
            latest.invalidate() // the authoritative submit answer: an older typeahead answer must not land after it
            lastSubmitAnswerQ = qTrim
            _state.update { it.copy(query = if (it.query.isBlank()) qTrim else it.query, answer = a, searching = false, failed = false) }
            SearchFix.escalationFor(a, submit = true)?.let { _escalations.tryEmit(it) }
            if (a.pending.isNotEmpty()) {
                job = viewModelScope.launch { runPendingFollowup(qTrim, a, submit = true) }
            }
        }

        private suspend fun runPendingFollowup(
            qTrim: String,
            a: SearchAnswer,
            submit: Boolean,
        ) {
            // Discover (admins), live while the caller's index builds, or IPTV copies being verified come a moment later:
            // ask again for those. IPTV (search-api: 6/7 titles at +1 s, 7/7 at +2 s): at ~1 s, then once more at ~2.5 s
            // if still pending. The verified IPTV titles are appended (keys stable: focus stays where it is).
            var pending = a.pending
            var waited = 0L
            var tries = 0
            while (pending.isNotEmpty() && tries < 2) {
                val iptvAgain = "iptv" in pending
                if (tries == 1 && !iptvAgain) break
                val wait = if (iptvAgain) (if (tries == 0) PENDING_IPTV_MS else PENDING_IPTV_LAST_MS - waited) else PENDING_MS
                delay(wait)
                waited += wait
                tries++
                val types = (pending + if ("live" in pending) listOf("channels") else emptyList()).distinct()
                val more = service.search(qTrim, types = types.joinToString(","), submit = submit) ?: return
                if (_state.value.query.trim() != qTrim) return
                _state.update { st ->
                    val cur = st.answer ?: return@update st
                    if (cur.q != a.q) return@update st
                    // The IPTV group is replaced by the verified one; other groups only fill in what was missing
                    val known = cur.groups.map { it.type }.filter { !(iptvAgain && it == "iptv") }.toSet()
                    val mergedResults =
                        if (iptvAgain && cur.results != null && more.results != null) {
                            val have = cur.results.map { it.key }.toSet()
                            cur.results + more.results.filter { it.source == "iptv" && it.key !in have }
                        } else if ("discover" in pending && cur.results != null && more.results != null) {
                            val have = cur.results.map { it.key }.toSet()
                            cur.results + more.results.filter { it.source == "discover" && it.key !in have }
                        } else {
                            cur.results
                        }
                    st.copy(
                        answer =
                            cur.copy(
                                groups = cur.groups.filter { it.type in known } + more.groups.filter { it.type !in known },
                                results = mergedResults,
                                pending = emptyList(),
                                live = cur.live.ifEmpty { more.live },
                                channels = cur.channels.ifEmpty { more.channels },
                                liveFirst = cur.liveFirst || more.liveFirst,
                                nonEnFallback = cur.nonEnFallback || more.nonEnFallback,
                                nearMiss = if (mergedResults.isNullOrEmpty()) more.nearMiss.ifEmpty { cur.nearMiss } else emptyList(),
                            ),
                    )
                }
                JellytipTrace.log("search", "pending re-ask ${types.joinToString(",")} #$tries -> pending=${more.pending}")
                pending = more.pending.filter { it == "iptv" }
            }
        }

        fun removeChip(chip: SearchChip) {
            val a = _state.value.answer ?: return
            val q = SearchRules.removeChip(_state.value.query, a.text, chip, a.chips)
            JellytipTrace.log("search", "chip off ${chip.kind}:${chip.label} -> '$q'")
            setQuery(q, immediate = true)
        }

        /**
         * A ranked result was opened: log its 1-based position in `results` ([match] picks the entry). Nothing when
         * the answer has no `results` (older server) or the entry isn't in it.
         */
        fun clicked(match: (SearchResult) -> Boolean) {
            val a = _state.value.answer ?: return
            val results = a.results ?: return
            val i = results.indexOfFirst(match)
            if (i < 0) return
            service.logClick(a.q.ifBlank { _state.value.query.trim() }, results[i], i + 1)
        }

        /** By any id the rows know (library id with or without dashes, IPTV id, person id, collection or TMDB id). */
        fun clickedId(id: String) {
            val k = id.replace("-", "").lowercase()
            clicked { r ->
                listOfNotNull(r.id?.toString(), r.iptvId, r.personId?.toString(), r.collectionId?.toString(), r.tmdbId?.toString())
                    .any { it.replace("-", "").lowercase() == k }
            }
        }

        // ---- one box (FindFlow): a submit asks /v1/find whether the words are a search, a chat ask, or both ----

        /** What the one box needs from the chat it hosts (the chat view model). */
        interface ChatBridge {
            fun send(text: String)

            fun reset()

            fun hasTurns(): Boolean

            fun warm()
        }

        private val _find = MutableStateFlow(FindUi())
        val find: StateFlow<FindUi> = _find

        /** OK / Enter in the box, or a final voice result: a follow-up when the chat on screen has turns, else a new question. */
        fun submitFind(
            q: String,
            chat: ChatBridge,
        ) {
            val inChat = _find.value.view == FindMode.CHAT && chat.hasTurns()
            val (s, e) = FindFlow.submit(_find.value, q, System.currentTimeMillis(), inChat)
            _find.value = s
            applyFind(e, chat)
        }

        /** "Ask Chat about this" (BOTH, or a plain search answer). */
        fun askChip(chat: ChatBridge) {
            val (s, e) = FindFlow.askChip(_find.value, _state.value.query)
            _find.value = s
            applyFind(e, chat)
        }

        /** Search fix 2: the server said nothing was found and to ask Chat with [q]: do it by itself, results stay on screen. */
        fun escalate(
            q: String,
            chat: ChatBridge,
        ) {
            val (s, e) = FindFlow.escalate(_find.value, q)
            _find.value = s
            JellytipTrace.log("search", "escalate '$q' -> chat=${e.chat != null}")
            applyFind(e, chat)
        }

        /** Start over in the chat: an empty box, plain search. */
        fun findStartOver(chat: ChatBridge) {
            val (s, e) = FindFlow.startOver(_find.value)
            _find.value = s
            applyFind(e, chat)
            setQuery("")
        }

        /** Hold Search: the chat view with its mic (the words go through find when they land, see JellytipAskChatViewModel.voiceRoute). */
        fun enterChatForVoice(chat: ChatBridge) {
            val (s, e) = FindFlow.holdToTalk(_find.value)
            _find.value = s
            applyFind(e, chat)
        }

        /** The chat is off on this server: the results stay. */
        fun leaveChat() {
            _find.value = FindFlow.chatOff(_find.value).first
        }

        /** "Just search for this" / Back in the chat: the plain results for the words that were decided (or typed). */
        fun searchChip(
            chat: ChatBridge,
            viaBack: Boolean = false,
        ) {
            val q = _find.value.decidedQ ?: _state.value.query
            val (s, e) = FindFlow.searchChip(_find.value, q, viaBack)
            _find.value = s
            applyFind(e, chat)
        }

        fun findPlayed() {
            val (s, e) = FindFlow.played(_find.value)
            _find.value = s
            e.feedback?.let { service.findFeedback(it.first, it.second) }
        }

        private fun applyFind(
            e: FindEffects,
            chat: ChatBridge,
        ) {
            e.feedback?.let { service.findFeedback(it.first, it.second) }
            if (e.resetChat) chat.reset()
            e.chat?.let { chat.send(it) }
            // Submit fallback (/v1/find 404/failed or "Just search"): pass submit=1 only when not already loaded with submit=1
            e.search?.let { q ->
                val qTrim = q.trim()
                if (_state.value.query.trim() != qTrim || _state.value.answer == null || !lastSubmitAnswerQ.equals(qTrim, ignoreCase = true)) {
                    setQuery(q, immediate = true, submit = true)
                }
            }
            val q = e.find ?: return
            val seq = _find.value.seq
            // Preview results if not already loaded for these words (typing path, submit=0); /v1/find returns authoritative submit=1 search.
            if (_state.value.query.trim() != q || _state.value.failed) setQuery(q, immediate = true, submit = false)
            findJob?.cancel()
            findJob = viewModelScope.launch {
                val d = service.find(q)
                JellytipTrace.log("search", "find '$q' -> ${d?.mode} p=${d?.p} why=${d?.why}")
                val curSeq = _find.value.seq
                val (s2, e2) = FindFlow.decided(_find.value, seq, q, d, System.currentTimeMillis())
                _find.value = s2
                if (seq == curSeq && d?.search != null) {
                    // top-level qFixed / escalate on /v1/find win over (or fill in) the nested search body's
                    applySubmitAnswer(q, d.search.copy(qFixed = d.qFixed ?: d.search.qFixed, escalate = d.escalate ?: d.search.escalate))
                }
                applyFind(e2, chat)
            }
        }

        /** "Client calls on result open." */
        fun opened(
            reason: String,
            /** false: the page is leaving with results touched, not a result opened (no "played" for the find decision). */
            played: Boolean = true,
        ) {
            if (played) findPlayed()
            val q = _state.value.query.trim()
            if (q.length < 2) return
            viewModelScope.launch { service.recordRecent(q) }
            JellytipTrace.log("search", "open result ($reason) for '$q'")
        }

        fun clearRecent() {
            viewModelScope.launch {
                service.clearRecent()
                _state.update { it.copy(suggest = it.suggest?.copy(recent = emptyList())) }
            }
        }

        companion object {
            private const val PENDING_MS = 300L
            private const val PENDING_IPTV_MS = 1_000L
            private const val PENDING_IPTV_LAST_MS = 2_500L
        }
    }

/**
 * Search: the companion's 10x search when the server has it, else [fallback] (the app's own page). Voice: the mic
 * button, the remote's Search key, and Google TV's mic (ACTION_SEARCH arrives as [initialQuery]).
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
    val state by viewModel.state.collectAsState()
    LaunchedEffect(Unit) { viewModel.start(initialQuery) }
    // A hold that just asked to listen (the token is still unclaimed) on a server without the companion's search: the chat page
    // takes it, as before the one box, so Chat stays reachable
    val listenPending = JellytipSearchButton.listen.collectAsState().value != 0L
    var oldServerChat by remember { mutableStateOf(chatEntry) }
    if (listenPending && !oldServerChat) oldServerChat = true // latched: the chat page claims the token (it goes back to 0)
    when (state.available) {
        false -> if (oldServerChat) com.github.damontecres.wholphin.jellytip.askchat.JellytipAskChatPage(modifier = modifier) else fallback()
        null -> Box(modifier.fillMaxSize().background(JellytipPalette.Night))
        true -> FindHost(state, viewModel, modifier)
    }
}

/**
 * One box (Ricki 23-Nov): Search and Chat are one destination. The box searches as you type; a submit asks /v1/find, which picks the
 * plain results (SEARCH), the chat (CHAT) or the results with the chat answer under an "Ask Chat about this" chip (BOTH). Hold
 * Search = the chat's push-to-talk; the words go through /v1/find too while the chat is empty. Follow-ups continue the chat.
 */
@Composable
private fun FindHost(
    state: JellytipSearchState,
    viewModel: JellytipSearchViewModel,
    modifier: Modifier,
) {
    val chatVm: com.github.damontecres.wholphin.jellytip.askchat.JellytipAskChatViewModel = hiltViewModel()
    val find by viewModel.find.collectAsState()
    val chatUi by chatVm.ui.collectAsState()
    val bridge =
        remember(chatVm) {
            object : JellytipSearchViewModel.ChatBridge {
                override fun send(text: String) = chatVm.submit(text)

                override fun reset() = chatVm.startOver()

                override fun hasTurns() = chatVm.hasTurns()

                override fun warm() = chatVm.warmOnce()
            }
        }
    LaunchedEffect(viewModel, bridge) { viewModel.escalations.collect { q -> viewModel.escalate(q, bridge) } }
    DisposableEffect(chatVm, bridge) {
        chatVm.voiceRoute = { t ->
            if (chatVm.hasTurns()) {
                false
            } else {
                viewModel.submitFind(t, bridge)
                true
            }
        }
        chatVm.onPicked = { viewModel.findPlayed() }
        onDispose {
            chatVm.voiceRoute = null
            chatVm.onPicked = null
        }
    }
    // Hold Search (sidebar item or the remote's key): the chat view, listening (push-to-talk while OK is held), as on the old Chat page
    val micPermission =
        androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted) chatVm.micPermissionDenied() else chatVm.micTap()
        }
    val listenToken by JellytipSearchButton.listen.collectAsState()
    LaunchedEffect(listenToken) {
        if (!JellytipSearchButton.takeListen(listenToken)) return@LaunchedEffect
        viewModel.enterChatForVoice(bridge)
        when {
            !chatVm.chatVoice.isAvailable -> JellytipTrace.log("search", "hold: no recognizer, not listening")
            chatVm.chatVoice.hasPermission && com.github.damontecres.wholphin.jellytip.JellytipInputGuard.isHeld() -> {
                JellytipTrace.log("search", "hold: listening while OK is held")
                chatVm.micDown()
                com.github.damontecres.wholphin.jellytip.JellytipInputGuard.holdUntilRelease { chatVm.micUp() }
            }
            chatVm.ui.value.voice.listening -> JellytipTrace.log("search", "hold: already listening")
            chatVm.chatVoice.hasPermission -> chatVm.micTap()
            else -> micPermission.launch(android.Manifest.permission.RECORD_AUDIO)
        }
    }
    // A short press on the remote's Search key: listen with whichever voice the view on screen uses
    DisposableEffect(viewModel, chatVm, find.view) {
        val voice: () -> Unit =
            if (find.view == FindMode.CHAT) {
                {
                    when {
                        !chatVm.chatVoice.isAvailable || chatVm.ui.value.chat.pending != null -> Unit
                        chatVm.chatVoice.hasPermission -> chatVm.micTap()
                        else -> micPermission.launch(android.Manifest.permission.RECORD_AUDIO)
                    }
                }
            } else {
                { if (viewModel.voiceInputManager.isAvailable) viewModel.voiceInputManager.startListening() }
            }
        JellytipSearchButton.pageVoice = voice
        onDispose { if (JellytipSearchButton.pageVoice === voice) JellytipSearchButton.pageVoice = null }
    }
    androidx.activity.compose.BackHandler(enabled = find.view == FindMode.CHAT) { viewModel.searchChip(bridge, viaBack = true) }
    if (find.view == FindMode.CHAT) {
        val embed =
            remember(viewModel, bridge) {
                com.github.damontecres.wholphin.jellytip.askchat.ChatEmbed(
                    startOver = { viewModel.findStartOver(bridge) },
                    off = { viewModel.leaveChat() },
                    firstTurn = { t ->
                        if (chatVm.hasTurns() || t.isBlank()) {
                            false
                        } else {
                            chatVm.setText("")
                            viewModel.submitFind(t, bridge)
                            true
                        }
                    },
                    justSearch = { viewModel.searchChip(bridge) },
                )
            }
        Column(modifier.fillMaxSize().background(JellytipPalette.Night)) {
            // Over the chat: the way back to plain results for the same words, and "working out" while /v1/find decides a spoken question
            val q = find.decidedQ
            if (find.deciding || q != null) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(start = 24.dp, top = 8.dp),
                ) {
                    if (find.deciding) {
                        Text(FindText.DECIDING, color = JellytipPalette.Vanilla.copy(alpha = 0.6f), fontFamily = JellytipFontFamily, fontSize = 13.sp)
                    } else if (q != null) {
                        Chip(FindText.justSearch(q), modifier = Modifier.testTag("find-just-search")) { viewModel.searchChip(bridge) }
                    }
                }
            }
            com.github.damontecres.wholphin.jellytip.askchat.JellytipAskChatPage(modifier = Modifier.weight(1f), viewModel = chatVm, embedded = embed)
        }
    } else {
        SearchContent(
            state,
            viewModel,
            modifier,
            onSubmit = { q -> viewModel.submitFind(q, bridge) },
            onChat = { viewModel.askChip(bridge) },
            chatLine =
                if (find.view == FindMode.BOTH || find.deciding) {
                    { BothChatChip(find, chatUi.chat) { viewModel.askChip(bridge) } }
                } else {
                    null
                },
        )
    }
}

/** BOTH: under the box, the way into the chat answer, with what it found so far (it never takes focus by itself). */
@Composable
private fun BothChatChip(
    find: FindUi,
    chat: com.github.damontecres.wholphin.jellytip.askchat.ChatState,
    onClick: () -> Unit,
) {
    // While /v1/find decides: plain text, never a focus target that could vanish under the person
    if (find.deciding) {
        Text(FindText.DECIDING, color = JellytipPalette.Vanilla.copy(alpha = 0.6f), fontFamily = JellytipFontFamily, fontSize = 13.sp, modifier = Modifier.padding(4.dp))
        return
    }
    val waiting = !find.chatSent
    val working = chat.pending != null || chat.refining != null
    Chip(
        if (waiting) FindText.bothChip(false, false, null, 0) else FindText.bothChip(find.deciding, working, chat.reply.takeIf { it.isNotBlank() }, chat.cards.size, busy = chat.error == com.github.damontecres.wholphin.jellytip.askchat.ChatError.Busy),
        onClick = onClick,
    )
}

@Composable
private fun SearchContent(
    state: JellytipSearchState,
    viewModel: JellytipSearchViewModel,
    modifier: Modifier,
    /** One box: OK / Enter / a voice result (asks /v1/find). */
    onSubmit: (String) -> Unit = { viewModel.setQuery(it, immediate = true) },
    /** One box BOTH: the chat answer's chip, under the box. */
    chatLine: (@Composable () -> Unit)? = null,
    /** The header's Chat button: into the chat with the words in the box. */
    onChat: () -> Unit = {},
) {
    val hasIptv = com.github.damontecres.wholphin.jellytip.iptv.JellytipIptvState.rememberHasIptv()
    val boxFocus = remember { FocusRequester() }
    var typing by remember { mutableStateOf(false) }
    var resultsTouched by remember { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) { boxFocus.tryRequestFocus() }
    DisposableEffect(Unit) {
        onDispose { if (resultsTouched) viewModel.opened("left page from results", played = false) }
    }
    // (The remote's Search key short press: FindHost registers the page voice for whichever view is on screen.)
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier =
            modifier
                .fillMaxSize()
                .background(JellytipPalette.Night)
                .padding(start = 24.dp, top = com.github.damontecres.wholphin.jellytip.JellytipLayout.PageTop, end = com.github.damontecres.wholphin.jellytip.JellytipLayout.PageEnd)
                .onPreviewKeyEvent { e ->
                    // The remote's Search / mic key: listen right away
                    if (e.type == KeyEventType.KeyUp && (e.key == Key.Search || e.key == Key.VoiceAssist) && viewModel.voiceInputManager.isAvailable) {
                        JellytipTrace.log("search", "voice key")
                        viewModel.voiceInputManager.startListening()
                        true
                    } else {
                        false
                    }
                },
    ) {
        SearchHeaderRow(
            query = state.query,
            searching = state.searching,
            voice = viewModel.voiceInputManager,
            onSpeech = { spoken ->
                JellytipTrace.log("search", "voice result '$spoken'")
                viewModel.setQuery(spoken, immediate = true)
                onSubmit(spoken)
            },
            onQueryChange = {
                typing = true
                viewModel.setQuery(it)
            },
            onSubmit = { onSubmit(state.query) },
            readOnly = !typing,
            boxModifier =
                Modifier
                    .focusRequester(boxFocus)
                    .onFocusChanged { if (!it.isFocused) typing = false }
                    .onPreviewKeyEvent { event ->
                        val ok = event.key == Key.DirectionCenter || event.key == Key.Enter
                        if (event.type == KeyEventType.KeyUp && ok && !typing) {
                            typing = true
                            keyboard?.show()
                            true
                        } else {
                            false
                        }
                    },
            onChat = onChat,
        )
        val answer = state.answer?.takeIf { state.query.trim().length >= 2 }
        val isRecovery = answer != null && SearchRules.isRecoveryAnswer(answer)
        // Search fix 2: the server normalised the words (voice garble, "20-26"): say what it searched for
        val fixed = answer?.let { SearchFix.fixedFor(state.query, it.qFixed) }
        if (fixed != null && answer != null && !isRecovery && !(answer.isEmpty && answer.pending.isNotEmpty())) {
            Box(Modifier.fillMaxWidth().height(24.dp), contentAlignment = Alignment.CenterStart) {
                Text(
                    SearchFix.statusLine(state.query, fixed),
                    color = JellytipPalette.Vanilla.copy(alpha = 0.8f),
                    fontFamily = JellytipFontFamily,
                    fontSize = JellytipLayout.Body,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("search-fixed-line"),
                )
            }
        }
        if (chatLine != null) {
            chatLine.invoke()
        } else if ((fixed == null || isRecovery || (answer?.isEmpty == true && answer.pending.isNotEmpty())) && answer != null && !isRecovery && !(answer.isEmpty && answer.pending.isNotEmpty())) {
            Box(Modifier.fillMaxWidth().height(24.dp), contentAlignment = Alignment.CenterStart) {
                Text(
                    "Showing matches for \"${state.query.trim()}\"",
                    color = JellytipPalette.Vanilla.copy(alpha = 0.8f),
                    fontFamily = JellytipFontFamily,
                    fontSize = JellytipLayout.Body,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("search-status-line"),
                )
            }
        }
        if (answer != null && answer.chips.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.focusGroup().focusRestorer()) {
                items(answer.chips, key = { "${it.kind}:${it.value}" }) { chip ->
                    Chip("${chip.label}  ✕") { viewModel.removeChip(chip) }
                }
            }
        }
        when {
            answer == null -> Suggestions(state, viewModel)
            isRecovery ->
                RecoveryRow(
                    query = state.query.trim(),
                    answer = answer,
                    onOpenIptv = { r ->
                        viewModel.opened("recovery iptv")
                        viewModel.clicked { it.key == r.key }
                        r.iptvId?.let { id ->
                            viewModel.navigationManager.navigateTo(
                                JellytipTitleOpen.detailsFor(id, r.title, if (r.kind == "film") "movie" else r.kind, r.libraryId, r.sources),
                                "search recovery iptv OK",
                            )
                        }
                    },
                    onAskChat = onChat,
                    onPickNearMiss = { title ->
                        viewModel.setQuery(title, immediate = true)
                        onSubmit(title)
                    },
                    onOpenDiscover = { title ->
                        viewModel.opened("recovery discover")
                        viewModel.clicked { it.source == "discover" && it.tmdbId == title.tmdbId }
                        viewModel.navigationManager.navigateTo(Destination.JellytipDiscover(title), "search recovery discover OK")
                    },
                    onClear = {
                        viewModel.setQuery("")
                        boxFocus.tryRequestFocus()
                    },
                )
            else ->
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    contentPadding = PaddingValues(bottom = 48.dp),
                    modifier = Modifier.fillMaxSize().focusRestorer().onFocusChanged { if (it.hasFocus) resultsTouched = true },
                ) {
                    // Live TV (plan "E"): "Live & upcoming" first for a sport / league / team query, else after the top hit and
                    // library rows; "Channels" right after it
                    fun liveRows() {
                        if (answer.live.isNotEmpty() && hasIptv) item(key = "${answer.q}:live") { SearchLiveRow(answer.live, onOpened = { viewModel.opened("live") }) }
                        if (answer.channels.isNotEmpty() && hasIptv) item(key = "${answer.q}:channels") { SearchChannelsRow(answer.channels, onOpened = { viewModel.opened("channel") }) }
                    }
                    if (answer.liveFirst) liveRows()
                    if (answer.results != null) {
                        // Newer server: the top hit (never a Discover "Get it" card), one ranked row of films and shows, then people, collections, not available
                        answer.top?.takeIf { it.source != "discover" }?.let { top -> item(key = "${answer.q}:top") { TopHit(top) { openResult(top, viewModel) } } }
                        val ranked = answer.rankedGroups
                        val libraryRows = ranked.takeWhile { it.type == "results" }
                        libraryRows.forEach { g -> item(key = "${answer.q}:r:${g.type}") { ResultGroup(answer.q, g, viewModel) } }
                        if (!answer.liveFirst) liveRows()
                        ranked.drop(libraryRows.size).forEach { g -> item(key = "${answer.q}:r:${g.type}") { ResultGroup(answer.q, g, viewModel) } }
                    } else {
                        SearchRules.displayOrder(answer.groups).forEach { g -> item(key = "${answer.q}:${g.type}") { ResultGroup(answer.q, g, viewModel) } }
                        if (!answer.liveFirst) liveRows()
                    }
                }
        }
    }
}

/**
 * Search's top row: mic, the box, then the way to Chat. 23-Nov: the "Not sure? Ask" chip became "Chat" (there is no Ask page any
 * more), with the hint that holding Search opens it too (hidden while "Searching…" needs the room). Internal for the shots.
 */
@Composable
internal fun SearchHeaderRow(
    query: String,
    searching: Boolean,
    voice: com.github.damontecres.wholphin.ui.components.VoiceInputManager?,
    onSpeech: (String) -> Unit,
    onQueryChange: (String) -> Unit,
    onSubmit: () -> Unit,
    readOnly: Boolean,
    boxModifier: Modifier,
    onChat: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        VoiceSearchButton(onSpeechResult = onSpeech, voiceInputManager = voice)
        SearchEditTextBox(
            value = query,
            onValueChange = onQueryChange,
            onSearchClick = onSubmit,
            readOnly = readOnly,
            modifier = Modifier.width(480.dp).testTag("search-input").then(boxModifier),
            placeholder = { Text(ONE_BOX_PLACEHOLDER, fontFamily = JellytipFontFamily, fontSize = 15.sp, color = JellytipPalette.Vanilla.copy(alpha = 0.5f), maxLines = 1) },
        )
        Chip("Chat", modifier = Modifier.testTag("search-chat")) { onChat() }
        if (searching) {
            Text("Searching…", color = JellytipPalette.Vanilla.copy(alpha = 0.5f), fontFamily = JellytipFontFamily, fontSize = 13.sp)
        } else {
            Text(
                SEARCH_CHAT_HINT,
                color = JellytipPalette.Vanilla.copy(alpha = com.github.damontecres.wholphin.jellytip.JellytipLayout.TEXT_ALPHA),
                fontFamily = JellytipFontFamily,
                fontSize = com.github.damontecres.wholphin.jellytip.JellytipLayout.MinText,
                maxLines = 1,
                modifier = Modifier.testTag("search-chat-hint"),
            )
        }
    }
}

/** The Search page's hint (and the shots' assert). */
internal const val SEARCH_CHAT_HINT = "Hold Search to talk"

/** One box (Ricki 23-Nov): the box says what it takes. */
internal const val ONE_BOX_PLACEHOLDER = "Search or describe what you want"

@Composable
private fun Suggestions(
    state: JellytipSearchState,
    viewModel: JellytipSearchViewModel,
) {
    val s = state.suggest ?: return
    SuggestionsContent(
        recent = s.recent,
        suggested = s.suggested,
        onPick = { q -> viewModel.setQuery(q, immediate = true) },
        onClearRecent = { viewModel.clearRecent() },
    )
}

/** The Recent / Try chip rows with their data and actions passed in (extract-only: [Suggestions] above keeps the page's wiring; shots draw this). */
@Composable
internal fun SuggestionsContent(
    recent: List<String>,
    suggested: List<String>,
    onPick: (String) -> Unit,
    onClearRecent: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (recent.isNotEmpty()) {
            ItemRowTitle("Recent")
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(horizontal = com.github.damontecres.wholphin.jellytip.JellytipLayout.RowInset), modifier = Modifier.focusGroup().focusRestorer()) {
                items(recent) { q -> Chip(q) { onPick(q) } }
                item { Chip("Clear") { onClearRecent() } }
            }
        }
        if (suggested.isNotEmpty()) {
            ItemRowTitle("Try")
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(horizontal = com.github.damontecres.wholphin.jellytip.JellytipLayout.RowInset), modifier = Modifier.focusGroup().focusRestorer()) {
                items(suggested) { q -> Chip(q) { onPick(q) } }
            }
        }
    }
}

private fun groupTitle(g: SearchGroup): String {
    val name =
        when (g.type) {
            "films" -> "Films"
            "shows" -> "Shows"
            "people" -> "People"
            "collections" -> "Collections"
            "iptv" -> "On your IPTV"
            "results" -> "Results"
            "discover" -> "Not in the library"
            "lists" -> "Letterboxd lists"
            else -> g.type
        }
    return name
}

@Composable
private fun ResultGroup(
    q: String,
    g: SearchGroup,
    viewModel: JellytipSearchViewModel,
) {
    when (g.type) {
        "films", "shows" ->
            if (g.ids.isNotEmpty()) {
                // Library titles draw exactly like a server row (titled art, badges, OK = details)
                val row =
                    remember(q, g.type, g.ids) {
                        JellytipServerRow(
                            id = "search:${g.type}:${q.hashCode()}",
                            source = "search",
                            family = "search",
                            title = groupTitle(g),
                            layout = "standard",
                            mediaType = if (g.type == "shows") "tv" else "movie",
                            itemIds = g.ids,
                            collection = null,
                        )
                    }
                // Tiles only: LocalJellytipHome is what makes a library card the Jellytip tile (titled art, pills, the Jellytip bar) instead of the stock card
                androidx.compose.runtime.CompositionLocalProvider(com.github.damontecres.wholphin.jellytip.home.LocalJellytipHome provides true) {
                    JellytipServerRowView(
                        row = row,
                        onFocusItem = { _, _ -> },
                        onLongClickItem = null,
                        focusModifier = Modifier.focusGroup(),
                    )
                }
            }

        "people" -> PeopleRow(g, viewModel)

        "results" -> {
            // Films and shows in the server's rank order, library and IPTV tiles in ONE row (a title in both shows once)
            val row =
                remember(q, g.ids, g.iptv, g.order) {
                    JellytipServerRow(
                        id = "search:${g.type}:${q.hashCode()}",
                        source = "search",
                        family = "search",
                        title = groupTitle(g),
                        layout = "standard",
                        mediaType = "movie",
                        itemIds = g.ids,
                        collection = null,
                        iptvItems = g.iptv.map { it.toVodItem() },
                        order = g.order,
                    )
                }
            androidx.compose.runtime.CompositionLocalProvider(com.github.damontecres.wholphin.jellytip.home.LocalJellytipHome provides true) {
                JellytipServerRowView(
                    row = row,
                    onFocusItem = { _, _ -> },
                    onLongClickItem = null,
                    focusModifier = Modifier.focusGroup(),
                    onOpened = { id -> viewModel.clickedId(id) },
                )
            }
        }

        else ->
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                ItemRowTitle(groupTitle(g))
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                    modifier = Modifier.fillMaxWidth().focusGroup().focusRestorer(),
                ) {
                    items(g.collections, key = { it.hubId?.let { h -> "h$h" } ?: "c${it.tmdbId}" }) { c ->
                        TextCard(c.name, if (c.hubId != null) "${c.total} titles" else "${c.inLibrary} of ${c.total} in the library") {
                            viewModel.opened("collection")
                            viewModel.clicked { it.kind == "collection" && (if (c.hubId != null) it.hubId == c.hubId else it.collectionId == c.tmdbId) }
                            val hub = c.hubId
                            if (hub != null) {
                                viewModel.navigationManager.navigateTo(Destination.JellytipHubCollection(hub, c.name), "search hub collection OK")
                            } else {
                                viewModel.navigationManager.navigateTo(Destination.JellytipCollection(c.tmdbId, c.name), "search collection OK")
                            }
                        }
                    }
                    items(g.lists, key = { "l${it.slug}" }) { l ->
                        TextCard(l.name, "${l.count} films · Letterboxd") {
                            viewModel.opened("list")
                            viewModel.navigationManager.navigateTo(Destination.JellytipList(l.slug, l.name), "search list OK")
                        }
                    }
                    items(g.iptv, key = { "i${it.id}" }) { i ->
                        PosterCard(i.poster, listOfNotNull(i.name, i.year?.toString()).joinToString(" · ")) {
                            viewModel.opened("iptv")
                            viewModel.navigationManager.navigateTo(JellytipTitleOpen.detailsFor(i.id, i.name, i.kind, i.libraryId, i.sources), "search iptv OK")
                        }
                    }
                    items(g.discover, key = { "d${it.key}" }) { t ->
                        PosterCard(t.posterUrl, listOfNotNull(t.title, t.year?.toString()).joinToString(" · ")) {
                            viewModel.opened("discover")
                            viewModel.clicked { it.source == "discover" && it.tmdbId == t.tmdbId }
                            viewModel.navigationManager.navigateTo(Destination.JellytipDiscover(t), "search discover OK")
                        }
                    }
                }
            }
    }
}

@Composable
private fun PeopleRow(
    g: SearchGroup,
    viewModel: JellytipSearchViewModel,
) {
    val images = LocalImageUrlService.current
    val density = LocalDensity.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        ItemRowTitle(groupTitle(g))
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
            modifier = Modifier.fillMaxWidth().focusGroup().focusRestorer(),
        ) {
            items(g.people, key = { it.personId.toString() }) { p ->
                val url =
                    remember(p.personId, p.imageTag) {
                        with(density) {
                            images.getItemImageUrl(itemId = p.personId, imageType = ImageType.PRIMARY, fillWidth = 120.dp.roundToPx(), fillHeight = 180.dp.roundToPx(), tag = p.imageTag)
                        }
                    }
                PosterCard(url, "${p.name}" + if (p.filmCount > 0) " · ${p.filmCount}" else "") {
                    viewModel.opened("person")
                    viewModel.clicked { it.personId == p.personId }
                    viewModel.navigationManager.navigateTo(Destination.MediaItem(p.personId, BaseItemKind.PERSON), "search person OK")
                }
            }
        }
    }
}

@Composable
internal fun PosterCard(
    url: String?,
    caption: String,
    onClick: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.width(120.dp)) {
        Surface(
            onClick = onClick,
            shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(8.dp)),
            colors = ClickableSurfaceDefaults.colors(containerColor = Color(0xFF141414), focusedContainerColor = Color(0xFF141414)),
            border = com.github.damontecres.wholphin.jellytip.jellytipTileBorder(RoundedCornerShape(8.dp)),
            scale = com.github.damontecres.wholphin.jellytip.jellytipTileScale(120.dp),
            modifier = Modifier.size(120.dp, 180.dp),
        ) {
            var failed by remember(url) { mutableStateOf(false) }
            if (url != null && !failed) {
                AsyncImage(model = url, contentDescription = caption, contentScale = ContentScale.Crop, onError = { failed = true }, modifier = Modifier.fillMaxSize())
            } else {
                Text(caption, color = JellytipPalette.Vanilla, fontFamily = JellytipFontFamily, fontSize = 13.sp, maxLines = 4, modifier = Modifier.align(Alignment.Center).padding(8.dp))
            }
        }
        Text(caption, color = JellytipPalette.Vanilla.copy(alpha = 0.75f), fontFamily = JellytipFontFamily, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun TextCard(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(8.dp)),
        border = com.github.damontecres.wholphin.jellytip.JellytipSurfaceFocus.border(RoundedCornerShape(8.dp)),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        colors =
            ClickableSurfaceDefaults.colors(
                containerColor = Color.White.copy(alpha = 0.07f),
                focusedContainerColor = com.github.damontecres.wholphin.jellytip.JellytipSurfaceFocus.Pastel,
                contentColor = JellytipPalette.Vanilla,
                focusedContentColor = com.github.damontecres.wholphin.jellytip.JellytipSurfaceFocus.Ink,
                pressedContainerColor = com.github.damontecres.wholphin.jellytip.JellytipSurfaceFocus.Pastel,
                pressedContentColor = com.github.damontecres.wholphin.jellytip.JellytipSurfaceFocus.Ink,
            ),
        modifier = Modifier.size(240.dp, 135.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.align(Alignment.BottomStart).padding(12.dp)) {
            Text(title, fontFamily = JellytipFontFamily, fontWeight = FontWeight.Medium, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(subtitle, fontFamily = JellytipFontFamily, fontSize = 12.sp, maxLines = 1)
        }
    }
}

@Composable
internal fun Chip(
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(16.dp)),
        border = com.github.damontecres.wholphin.jellytip.JellytipSurfaceFocus.border(RoundedCornerShape(16.dp)),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        colors =
            ClickableSurfaceDefaults.colors(
                containerColor = JellytipPalette.Vanilla.copy(alpha = 0.12f),
                focusedContainerColor = com.github.damontecres.wholphin.jellytip.JellytipSurfaceFocus.Pastel,
                contentColor = JellytipPalette.Vanilla,
                focusedContentColor = com.github.damontecres.wholphin.jellytip.JellytipSurfaceFocus.Ink,
                pressedContainerColor = com.github.damontecres.wholphin.jellytip.JellytipSurfaceFocus.Pastel,
                pressedContentColor = com.github.damontecres.wholphin.jellytip.JellytipSurfaceFocus.Ink,
            ),
    ) {
        Text(label, fontFamily = JellytipFontFamily, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 5.dp))
    }
}

private fun SearchIptv.toVodItem() =
    com.github.damontecres.wholphin.jellytip.iptv.IptvVodItem(
        id = id,
        kind = kind,
        tmdbId = tmdbId,
        title = name,
        year = year,
        quality = quality,
        poster = poster,
        backdrop = backdrop,
        overview = "",
        rating = rating,
        providerName = null,
        progress = null,
        tech = tech,
        audio = audio,
        libraryId = libraryId,
        sources = sources,
    )

/** The best hit as a wide card: its art, title, facts (kind · year · seasons · rating · where), OK opens it. */
@Composable
internal fun TopHit(
    r: SearchResult,
    onOpen: () -> Unit,
) {
    val images = LocalImageUrlService.current
    val density = LocalDensity.current
    val image =
        remember(r.key, density) {
            with(density) {
                val w = TOP_W.roundToPx()
                val h = TOP_H.roundToPx()
                when {
                    r.kind == "person" && r.personId != null -> images.getItemImageUrl(itemId = r.personId, imageType = ImageType.PRIMARY, fillWidth = h * 2 / 3, fillHeight = h, tag = r.imageTag)
                    r.source == "library" && r.id != null -> images.getItemImageUrl(itemId = r.id, imageType = ImageType.BACKDROP, fillWidth = w, fillHeight = h)
                    r.source == "discover" -> r.posterUrl
                    else -> r.backdrop ?: r.poster
                }
            }
        }
    val facts =
        listOfNotNull(
            when (r.kind) {
                "series" -> "Series"
                "person" -> r.role?.replaceFirstChar { it.uppercase() } ?: "Person"
                "collection" -> "Collection"
                else -> "Film"
            },
            r.year?.toString(),
            r.seasons?.let { if (it == 1) "1 season" else "$it seasons" },
            r.filmCount.takeIf { r.kind == "person" && it > 0 }?.let { "$it films" },
            r.total.takeIf { r.kind == "collection" && it > 0 }?.let { if (r.hubId != null) "$it titles" else "${r.inLibrary} of $it in the library" },
            r.rating?.let { String.format(java.util.Locale.US, "★ %.1f", it) },
            when (r.source) {
                "iptv" -> "via IPTV"
                "discover" -> "Not in the library"
                else -> null
            },
        ).joinToString("  ·  ")
    val tech = if (r.source == "library" && r.id != null) JellytipTech.of(r.id) else emptySet()
    val badge = SearchRules.resultBadge(r, tech)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(start = 8.dp, top = 4.dp, bottom = 6.dp)) {
        ItemRowTitle("Top hit")
        Surface(
            onClick = onOpen,
            shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(8.dp)),
            scale = jellytipTileScale(TOP_W),
            colors = ClickableSurfaceDefaults.colors(containerColor = Color(0xFF141414), focusedContainerColor = Color(0xFF141414)),
            border = jellytipTileBorder(RoundedCornerShape(8.dp)),
            glow = jellytipTileGlow(),
            modifier = Modifier.size(TOP_W, TOP_H).testTag("top-hit-card"),
        ) {
            var failed by remember(image) { mutableStateOf(false) }
            if (image != null && !failed) {
                AsyncImage(
                    model = image,
                    contentDescription = r.title,
                    contentScale = ContentScale.Crop,
                    onError = { failed = true },
                    modifier = if (r.kind == "person") Modifier.align(Alignment.CenterEnd).size(TOP_H * 2f / 3f, TOP_H) else Modifier.fillMaxSize(),
                )
            }
            Box(
                Modifier
                    .fillMaxSize()
                    .background(
                        androidx.compose.ui.graphics.Brush.horizontalGradient(
                            0f to Color.Black.copy(alpha = 0.85f),
                            0.7f to Color.Black.copy(alpha = 0.2f),
                        ),
                    ),
            )
            if (badge != null) {
                SearchBadgePill(
                    text = badge,
                    accent = badge == "Get it",
                    modifier = Modifier.align(Alignment.TopEnd).padding(10.dp).testTag("top-hit-badge"),
                )
            }
            Column(
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.align(Alignment.BottomStart).padding(16.dp).width(TOP_W * 0.7f),
            ) {
                Text(r.title, color = Color.White, fontFamily = JellytipFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 22.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(facts, color = JellytipPalette.Vanilla.copy(alpha = 0.8f), fontFamily = JellytipFontFamily, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/**
 * Focusable zero-result / non-English IPTV / discover-only recovery row (spec-1b §3.2 & §4.3, design.md Screen C).
 * Order: non-EN IPTV -> Ask Chat -> nearMiss -> Get it -> Clear. First focus NEVER lands on Get it; no subtitle claims.
 */
@Composable
internal fun RecoveryRow(
    query: String,
    answer: SearchAnswer,
    onOpenIptv: (SearchResult) -> Unit,
    onAskChat: () -> Unit,
    onPickNearMiss: (String) -> Unit,
    onOpenDiscover: (DiscoverTitle) -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val q = query.trim().ifBlank { answer.q }
    val items = remember(answer, q) { SearchRules.recoveryItems(answer, q) }
    val firstEntryIndex = remember(items) { items.indexOfFirst { it !is SearchRecoveryItem.GetIt }.coerceAtLeast(0) }
    val firstEntryFocus = remember { FocusRequester() }
    val listState = rememberLazyListState()
    var rowFocused by remember { mutableStateOf(false) }
    LaunchedEffect(firstEntryIndex, rowFocused) {
        if (!rowFocused && firstEntryIndex in items.indices) listState.scrollToItem(firstEntryIndex)
    }
    val hasMediaRecovery = items.any { it is SearchRecoveryItem.NonEnIptv || it is SearchRecoveryItem.GetIt }
    val headerText =
        if (hasMediaRecovery) {
            "“$q” isn't in your library"
        } else {
            "Nothing for “$q”. Try fewer words or ask Chat."
        }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = modifier.fillMaxWidth().padding(top = 6.dp)) {
        Text(
            headerText,
            color = JellytipPalette.Vanilla.copy(alpha = 0.85f),
            fontFamily = JellytipFontFamily,
            fontSize = JellytipLayout.Body,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 4.dp).testTag("recovery-header"),
        )
        LazyRow(
            state = listState,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            contentPadding = PaddingValues(horizontal = JellytipLayout.FocusRoom, vertical = JellytipLayout.FocusRoom),
            modifier =
                Modifier
                    .fillMaxWidth()
                    .onFocusChanged { rowFocused = it.hasFocus }
                    .focusProperties {
                        onEnter = {
                            firstEntryFocus.tryRequestFocus()
                        }
                    }.focusGroup()
                    .testTag("recovery-row"),
        ) {
            itemsIndexed(items, key = { _, it -> it.key }) { index, item ->
                val entryMod = if (index == firstEntryIndex) Modifier.focusRequester(firstEntryFocus) else Modifier
                when (item) {
                    is SearchRecoveryItem.NonEnIptv -> {
                        val r = item.result
                        val badge = SearchRules.resultBadge(r)
                        val titleLine = listOfNotNull(r.title, r.year?.let { "($it)" }).joinToString(" ")
                        RecoveryCard(
                            width = 270.dp,
                            title = titleLine,
                            subtitle = SearchRules.nonEnIptvSubtitle(r),
                            actionLabel = "Play",
                            badge = badge,
                            accentBadge = false,
                            accentAction = true,
                            stateKey = item.key,
                            modifier = entryMod,
                            onClick = { onOpenIptv(r) },
                        )
                    }

                    is SearchRecoveryItem.AskChat ->
                        RecoveryCard(
                            width = 250.dp,
                            title = if (item.query.isNotBlank()) "Ask Chat about “${item.query}”" else "Ask Chat",
                            subtitle = "Describe it, or ask for similar",
                            actionLabel = null,
                            badge = null,
                            accentBadge = false,
                            accentAction = false,
                            stateKey = item.key,
                            modifier = entryMod,
                            onClick = onAskChat,
                        )

                    is SearchRecoveryItem.NearMiss -> {
                        val nm = item.item
                        val sub = listOfNotNull(nm.year?.toString(), if (nm.kind == "series") "Series" else "Film").joinToString(" · ")
                        RecoveryCard(
                            width = 230.dp,
                            title = "Try: ${nm.title}",
                            subtitle = sub,
                            actionLabel = null,
                            badge = null,
                            accentBadge = false,
                            accentAction = false,
                            stateKey = item.key,
                            modifier = entryMod,
                            onClick = { onPickNearMiss(nm.title) },
                        )
                    }

                    is SearchRecoveryItem.GetIt -> {
                        val badge =
                            when (item.requested) {
                                "requested" -> "Requested"
                                "downloading" -> "Downloading"
                                "in_library" -> "In library"
                                else -> "Get it"
                            }
                        val sub =
                            when (item.requested) {
                                "requested" -> "Already requested"
                                "downloading" -> "Downloading"
                                "in_library" -> "In your library"
                                else -> "Not in your library"
                            }
                        val titleLine = listOfNotNull(item.title.title, item.title.year?.let { "($it)" }).joinToString(" ")
                        RecoveryCard(
                            width = 250.dp,
                            title = titleLine,
                            subtitle = sub,
                            actionLabel = badge,
                            badge = badge,
                            accentBadge = badge == "Get it",
                            accentAction = false,
                            stateKey = item.key,
                            modifier = entryMod,
                            onClick = { onOpenDiscover(item.title) },
                        )
                    }

                    SearchRecoveryItem.Clear ->
                        RecoveryCard(
                            width = 160.dp,
                            title = "Clear",
                            subtitle = "Start a new search",
                            actionLabel = null,
                            badge = null,
                            accentBadge = false,
                            accentAction = false,
                            stateKey = item.key,
                            modifier = entryMod,
                            onClick = onClear,
                        )
                }
            }
        }
    }
}

@Composable
private fun RecoveryCard(
    width: androidx.compose.ui.unit.Dp,
    title: String,
    subtitle: String,
    actionLabel: String?,
    badge: String?,
    accentBadge: Boolean,
    accentAction: Boolean,
    stateKey: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(10.dp)
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(shape),
        border = jellytipTileBorder(shape),
        scale = jellytipTileScale(width),
        colors =
            ClickableSurfaceDefaults.colors(
                containerColor = Color.White.copy(alpha = 0.07f),
                focusedContainerColor = Color(0xFF1E1E24),
                contentColor = JellytipPalette.Vanilla,
                focusedContentColor = Color.White,
                pressedContainerColor = JellytipSurfaceFocus.Pastel,
                pressedContentColor = JellytipSurfaceFocus.Ink,
            ),
        modifier =
            modifier
                .size(width, 152.dp)
                .testTag(stateKey),
    ) {
        Box(Modifier.fillMaxSize().padding(14.dp)) {
            if (badge != null) {
                SearchBadgePill(
                    text = badge,
                    accent = accentBadge,
                    modifier = Modifier.align(Alignment.TopEnd).testTag("recovery-badge"),
                )
            }
            Column(
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth(),
            ) {
                Text(
                    title,
                    fontFamily = JellytipFontFamily,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 16.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle.isNotEmpty()) {
                    Text(
                        subtitle,
                        color = JellytipPalette.Vanilla.copy(alpha = 0.78f),
                        fontFamily = JellytipFontFamily,
                        fontSize = JellytipLayout.Body,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (actionLabel != null) {
                    Spacer(Modifier.height(2.dp))
                    Box(
                        modifier =
                            Modifier
                                .background(
                                    if (accentAction) JellytipPalette.Jelly else JellytipPalette.Vanilla.copy(alpha = 0.16f),
                                    RoundedCornerShape(14.dp),
                                ).padding(horizontal = 12.dp, vertical = 4.dp),
                    ) {
                        Text(
                            actionLabel,
                            color = if (accentAction) Color.White else JellytipPalette.Vanilla,
                            fontFamily = JellytipFontFamily,
                            fontWeight = FontWeight.Medium,
                            fontSize = JellytipLayout.MinText,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchBadgePill(
    text: String,
    accent: Boolean,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(4.dp)
    val bg = if (accent) JellytipPalette.Jelly else Color(0xE0101014)
    val borderMod =
        if (accent) {
            Modifier
        } else {
            Modifier.border(BorderStroke(1.dp, JellytipPalette.Vanilla.copy(alpha = 0.65f)), shape)
        }
    Box(
        modifier =
            modifier
                .background(bg, shape)
                .then(borderMod)
                .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(
            text = text,
            color = if (accent) Color.White else JellytipPalette.Vanilla,
            fontFamily = JellytipFontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = JellytipLayout.MinText,
            maxLines = 1,
        )
    }
}

private fun openResult(
    r: SearchResult,
    viewModel: JellytipSearchViewModel,
) {
    viewModel.opened("top ${r.kind}")
    viewModel.clicked { it.key == r.key }
    val nav = viewModel.navigationManager
    when {
        r.kind == "person" && r.personId != null -> nav.navigateTo(Destination.MediaItem(r.personId, BaseItemKind.PERSON), "search top person")
        r.kind == "collection" && r.hubId != null -> nav.navigateTo(Destination.JellytipHubCollection(r.hubId, r.title), "search hub collection")
        r.kind == "collection" && r.collectionId != null -> nav.navigateTo(Destination.JellytipCollection(r.collectionId, r.title), "search top collection")
        r.source == "library" && r.id != null ->
            nav.navigateTo(Destination.MediaItem(r.id, if (r.kind == "series") BaseItemKind.SERIES else BaseItemKind.MOVIE), "search top library")
        r.source == "iptv" && r.iptvId != null -> nav.navigateTo(JellytipTitleOpen.detailsFor(r.iptvId, r.title, if (r.kind == "film") "movie" else r.kind, r.libraryId, r.sources), "search top iptv")
        r.source == "discover" && r.tmdbId != null ->
            nav.navigateTo(
                Destination.JellytipDiscover(
                    com.github.damontecres.wholphin.jellytip.discover.DiscoverTitle(
                        tmdbId = r.tmdbId,
                        mediaType = if (r.kind == "series") "tv" else "movie",
                        title = r.title,
                        year = r.year,
                        posterUrl = r.posterUrl,
                    ),
                ),
                "search top discover",
            )
    }
}

private val TOP_W = 520.dp
private val TOP_H = 190.dp
