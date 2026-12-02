package com.github.damontecres.wholphin.jellytip.trailers

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.Text
import com.github.damontecres.wholphin.data.ServerRepository
import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.jellytip.JellytipApi
import com.github.damontecres.wholphin.jellytip.home.HeroTrailer
import com.github.damontecres.wholphin.jellytip.home.JellytipHeroRest
import com.github.damontecres.wholphin.jellytip.home.JellytipPalette
import com.github.damontecres.wholphin.jellytip.kids.JellytipKids
import com.github.damontecres.wholphin.jellytip.kids.KidsRules
import com.github.damontecres.wholphin.jellytip.trailers.JellytipTrailerReelRules as R
import com.github.damontecres.wholphin.services.FavoriteWatchManager
import com.github.damontecres.wholphin.services.NavigationManager
import com.github.damontecres.wholphin.services.hilt.AuthOkHttpClient
import com.github.damontecres.wholphin.ui.SlimItemFields
import com.github.damontecres.wholphin.ui.nav.Destination
import com.github.damontecres.wholphin.ui.theme.JellytipFontFamily
import com.github.damontecres.wholphin.ui.toBaseItems
import com.github.damontecres.wholphin.ui.tryRequestFocus
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.itemsApi
import org.jellyfin.sdk.api.client.extensions.userLibraryApi
import org.jellyfin.sdk.api.client.extensions.videosApi
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.ItemFields
import org.jellyfin.sdk.model.api.ItemSortBy
import org.jellyfin.sdk.model.api.request.GetItemsRequest
import timber.log.Timber
import java.time.LocalDate
import javax.inject.Inject

data class ReelState(
    /** The person this reel is for (currentUserKey); another person's state is dropped on open. */
    val owner: String = "",
    val loading: Boolean = true,
    val queue: List<BaseItem> = emptyList(),
    val index: Int = 0,
    /** The library trailer playing now (a Jellyfin stream of the hero's kind); null while finding one. */
    val url: String? = null,
    val empty: Boolean = false,
    /** The brief line ("Added to My list"). */
    val flash: String? = null,
    /** The list could not be fetched (not the same as "no trailers"): "Couldn't load trailers. Try again." */
    val error: Boolean = false,
    /** Changes with every start, so the same film again (one-film reel) still restarts its player. */
    val playId: Int = 0,
    /** The reel paused on "Still watching?" (a full pass, or 30 minutes without a key). */
    val paused: Boolean = false,
)

/**
 * The reel's trailers come from exactly where the hero's do: a library film's local trailer (`getLocalTrailers`, as
 * JellytipHomeViewModel.localTrailer) streamed from the Jellyfin server (`getVideoStreamUrl(static = true)`), refused if it
 * looks like an IPTV route (JellytipHeroRest.trailerUrlAllowed). No companion call, no IPTV provider, no sleep-timer or
 * stream-lease code is touched.
 */
@HiltViewModel
class JellytipTrailerReelViewModel
    @Inject
    constructor(
        private val api: ApiClient,
        private val serverRepository: ServerRepository,
        private val favoriteWatchManager: FavoriteWatchManager,
        screensaverService: com.github.damontecres.wholphin.services.ScreensaverService,
        val navigationManager: NavigationManager,
        @param:AuthOkHttpClient val httpClient: OkHttpClient,
    ) : ViewModel() {
        /** The in-app screensaver (or its dim) is up: nothing plays behind it (copied from JellytipHomeViewModel.kt:54). */
        val screensaverUp: Flow<Boolean> = screensaverService.state.map { it.show || it.showDim }.distinctUntilChanged()

        private val _state = MutableStateFlow(ReelState())
        val state: StateFlow<ReelState> = _state
        private var cands: List<R.Cand> = emptyList()

        /** Trailers that failed once this session (not remembered beyond it). */
        private val failed = HashSet<String>()
        private val added = HashSet<String>()
        private val errors = HashMap<String, Int>()

        /** The film the person is stepping through (set the moment a step is chosen, so two quick presses count twice). */
        private var cursor = -1
        private var started = 0
        private var lastKeyAt = android.os.SystemClock.elapsedRealtime()
        private var job: Job? = null
        private var flashJob: Job? = null

        /** Page open: another person's reel is dropped; the same person's reel (Back from a film's page) stays as it was. */
        fun open(user: String) {
            val s = _state.value
            if (user.isEmpty()) return
            if (s.owner != user || (s.empty && !s.loading)) start(user)
        }

        private fun start(user: String) {
            job?.cancel()
            failed.clear()
            added.clear()
            errors.clear()
            cursor = -1
            started = 0
            lastKeyAt = android.os.SystemClock.elapsedRealtime()
            cands = emptyList()
            _state.value = ReelState(owner = user)
            job =
                viewModelScope.launch {
                    val userId = serverRepository.currentUser?.id
                    val items =
                        if (userId == null) {
                            null
                        } else {
                            try {
                                api.itemsApi
                                    .getItems(
                                        GetItemsRequest(
                                            userId = userId,
                                            includeItemTypes = listOf(BaseItemKind.MOVIE),
                                            recursive = true,
                                            isPlayed = false,
                                            sortBy = listOf(ItemSortBy.RANDOM),
                                            limit = 80,
                                            fields = SlimItemFields + ItemFields.OVERVIEW,
                                            enableUserData = true,
                                        ),
                                    ).toBaseItems()
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                Timber.w(e, "Trailer reel list failed")
                                null
                            }
                        }
                    if (items == null) {
                        // An error is not "no trailers": say so, and OK tries again
                        _state.update { if (it.owner == user) it.copy(loading = false, error = true) else it }
                        return@launch
                    }
                    val byId = items.associateBy { it.id.toString() }
                    val all =
                        items.map {
                            R.Cand(
                                id = it.id.toString(),
                                title = it.name.orEmpty(),
                                played = it.data.userData?.played == true,
                                year = it.data.productionYear,
                                runtimeMin = ((it.data.runTimeTicks ?: 0L) / 600_000_000L).toInt(),
                                overview = it.data.overview,
                            )
                        }
                    val picked = R.buildQueue(all, R.daySeed(LocalDate.now().toEpochDay(), user))
                    cands = picked
                    val queue = picked.mapNotNull { byId[it.id] }
                    _state.update { if (it.owner == user) it.copy(queue = queue, loading = false, empty = queue.isEmpty()) else it }
                    if (queue.isNotEmpty()) go(-1, 1)
                }
        }

        /** FOUND with the url, NONE (the film has no trailer: final), or ERROR (timeout / 5xx: not final). */
        private suspend fun lookup(item: BaseItem): Pair<R.Lookup, String?> =
            try {
                val trailer = api.userLibraryApi.getLocalTrailers(item.id).content.firstOrNull()
                val url =
                    trailer
                        ?.let { api.videosApi.getVideoStreamUrl(itemId = it.id, static = true) }
                        // One connection: a library clip, never an IPTV provider stream
                        ?.takeIf { JellytipHeroRest.trailerUrlAllowed(it) }
                if (url != null) R.Lookup.FOUND to url else R.Lookup.NONE to null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "Trailer reel lookup failed")
                R.Lookup.ERROR to null
            }

        /**
         * The next playable film from [from] going [dir]. A film with no trailer is dropped for the session; one whose lookup
         * errored is skipped for now and tried once more on a later step (a second error drops it).
         */
        private fun go(
            from: Int,
            dir: Int,
        ) {
            job?.cancel()
            // The step is chosen NOW (before any lookup), so a second quick press steps on from it
            val first = R.step(cands, from, dir, failed)
            if (first != null) cursor = first
            job =
                viewModelScope.launch {
                    val skipNow = HashSet<String>()
                    var f = from
                    var sawError = false
                    var i = first
                    while (true) {
                        val item = i?.let { _state.value.queue.getOrNull(it) }
                        if (i == null || item == null) {
                            _state.update {
                                if (sawError) it.copy(url = null, loading = false, error = true, paused = false) else it.copy(url = null, empty = true, loading = false, paused = false)
                            }
                            return@launch
                        }
                        cursor = i
                        val (result, url) = lookup(item)
                        val id = item.id.toString()
                        if (result == R.Lookup.FOUND && url != null) {
                            started++
                            _state.update { it.copy(index = i, url = url, loading = false, empty = false, error = false, paused = false, playId = it.playId + 1) }
                            return@launch
                        }
                        if (result == R.Lookup.ERROR) {
                            sawError = true
                            val n = (errors[id] ?: 0)
                            errors[id] = n + 1
                            if (R.dropAfter(result, n)) failed += id else skipNow += id
                        } else if (R.dropAfter(result, 0)) {
                            failed += id
                        }
                        f = i
                        i = R.step(cands, f, dir, failed + skipNow)
                    }
                }
        }

        fun next() = go(cursor.takeIf { it >= 0 } ?: _state.value.index, 1)

        fun previous() = go(cursor.takeIf { it >= 0 } ?: _state.value.index, -1)

        /** A trailer ended by itself: on to the next, unless nobody seems to be watching (a full pass, or 30 minutes without a key). */
        fun trailerEnded() {
            val s = _state.value
            val now = android.os.SystemClock.elapsedRealtime()
            if (R.needsConfirm(started, s.queue.size, lastKeyAt, now)) {
                job?.cancel()
                _state.update { it.copy(url = null, paused = true) }
                return
            }
            next()
        }

        /** Every key press: somebody is there. */
        fun keyPressed() {
            // A key press counts as watching: the pass and the 30-minute clock start again
            started = 0
            lastKeyAt = android.os.SystemClock.elapsedRealtime()
        }

        /** OK: resumes a paused reel, retries a failed list; otherwise it is the film page. */
        fun ok() {
            val s = _state.value
            when {
                s.paused -> {
                    started = 0
                    next()
                }
                s.error && s.queue.isEmpty() -> start(s.owner)
                s.error -> next()
                else -> openDetails()
            }
        }

        /** The playing clip failed: one try only, then on to the next. */
        fun trailerFailed() {
            val item = current() ?: return
            failed += item.id.toString()
            go(_state.value.index, 1)
        }

        fun current(): BaseItem? = _state.value.queue.getOrNull(_state.value.index)

        /** OK: the film's details page (navigate only; the reel never starts the film). */
        fun openDetails() {
            val item = current() ?: return
            // Navigate first; then stop this clip's audio at once (no overlap with a details page's own trailer while this page leaves)
            if (navigationManager.navigateToChecked(Destination.MediaItem(item), "trailer reel")) {
                leftForDetails = true
                _state.update { it.copy(url = null) }
            }
        }

        private var leftForDetails = false

        /** Back from the film's page: the same film plays again (from its start). */
        fun onReturn() {
            if (!leftForDetails) return
            leftForDetails = false
            val s = _state.value
            if (s.queue.isNotEmpty() && !s.paused && !s.error) go(s.index, 0)
        }

        /** Long OK: add to My list (a favourite, as JellytipLibraryMenuHost.kt:48-52). */
        fun addToMyList() {
            if (!R.canAdd(_state.value.paused, _state.value.error)) return
            val item = current() ?: return
            val id = item.id
            if (item.data.userData?.isFavorite == true || id.toString() in added) {
                flash(R.addMessage(true))
                return
            }
            viewModelScope.launch {
                try {
                    favoriteWatchManager.setFavorite(id, true)
                    added += id.toString()
                    flash(R.addMessage(false))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Timber.w(e, "Trailer reel My list failed")
                    flash(R.ADD_FAILED)
                }
            }
        }

        private fun flash(text: String) {
            flashJob?.cancel()
            _state.update { it.copy(flash = text) }
            flashJob =
                viewModelScope.launch {
                    delay(2_500)
                    _state.update { it.copy(flash = null) }
                }
        }
    }

/** "Trailers": full screen, sound on. Right / Left = next / previous, OK = the film's page, hold OK = My list, Back leaves. */
@Composable
fun JellytipTrailerReelPage(
    modifier: Modifier = Modifier,
    viewModel: JellytipTrailerReelViewModel = hiltViewModel(),
) {
    val rules by JellytipKids.rulesFlow.collectAsState()
    val allowed = R.allowed(rules == KidsRules.Adult)
    val user = JellytipApi.shared?.currentUserKey().orEmpty()
    val state by viewModel.state.collectAsState()
    LaunchedEffect(user, allowed) { if (allowed) viewModel.open(user) }
    val focus = remember { FocusRequester() }
    // The key surface is composed from the first frame to the last, so focus is never lost to a swap of content
    LaunchedEffect(Unit) {
        withFrameNanos { }
        focus.tryRequestFocus()
    }
    val longDone = remember { booleanArrayOf(false) }
    // Nothing plays behind the screensaver or when Home / the app is not resumed (the hero's rule, JellytipHome.kt:218-222, 251-257)
    var resumed by remember { mutableStateOf(true) }
    LifecycleResumeEffect(Unit) {
        resumed = true
        onPauseOrDispose { resumed = false }
    }
    val screensaverUp by viewModel.screensaverUp.collectAsState(false)
    LaunchedEffect(resumed) { if (resumed) viewModel.onReturn() }
    val mine = allowed && state.owner == user
    val item = if (mine) state.queue.getOrNull(state.index) else null
    Box(
        modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(focus)
            .focusable()
            .onPreviewKeyEvent { e ->
                if (!allowed) return@onPreviewKeyEvent false
                if (e.type == KeyEventType.KeyDown) viewModel.keyPressed()
                when (e.key) {
                    Key.DirectionRight, Key.DirectionLeft -> {
                        if (e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount == 0) {
                            if (e.key == Key.DirectionRight) viewModel.next() else viewModel.previous()
                        }
                        true
                    }

                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                        when (e.type) {
                            KeyEventType.KeyDown -> {
                                if (e.nativeKeyEvent.repeatCount == 0) longDone[0] = false
                                if (e.nativeKeyEvent.repeatCount >= 1 && !longDone[0]) {
                                    longDone[0] = true
                                    viewModel.addToMyList()
                                }
                            }

                            KeyEventType.KeyUp -> if (!longDone[0]) viewModel.ok()
                            else -> Unit
                        }
                        true
                    }

                    else -> false
                }
            },
    ) {
        if (mine) {
            // A new playId rebuilds the player, so the same film again (a one-film reel) restarts instead of staying black
            key(state.playId) {
                HeroTrailer(
                    url = state.url.takeIf { resumed && !screensaverUp },
                    sound = true,
                    httpClient = viewModel.httpClient,
                    onEnded = { viewModel.trailerEnded() },
                    onError = { viewModel.trailerFailed() },
                )
            }
        }
        Box(
            Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .background(Brush.verticalGradient(0f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.85f)))
                .padding(start = 64.dp, end = 64.dp, top = 80.dp, bottom = 40.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                when {
                    !mine -> Unit
                    state.paused -> Text(R.STILL_WATCHING, color = JellytipPalette.Vanilla, fontFamily = JellytipFontFamily, fontSize = 22.sp)
                    state.error -> Text(R.LOAD_FAILED, color = JellytipPalette.Vanilla, fontFamily = JellytipFontFamily, fontSize = 22.sp)
                    item != null -> {
                        Text(item.name.orEmpty(), color = JellytipPalette.Vanilla, fontFamily = JellytipFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 30.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val meta = R.metaLine(item.data.productionYear, ((item.data.runTimeTicks ?: 0L) / 600_000_000L).toInt())
                        if (meta.isNotEmpty()) Text(meta, color = JellytipPalette.Vanilla.copy(alpha = 0.8f), fontFamily = JellytipFontFamily, fontSize = 16.sp)
                        val line = R.oneLine(item.data.overview)
                        if (line.isNotEmpty()) Text(line, color = JellytipPalette.Vanilla.copy(alpha = 0.75f), fontFamily = JellytipFontFamily, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(
                            state.flash ?: "‹ ›  previous / next    OK  film page    hold OK  My list",
                            color = if (state.flash != null) JellytipPalette.Vanilla else JellytipPalette.Vanilla.copy(alpha = 0.5f),
                            fontFamily = JellytipFontFamily,
                            fontSize = 14.sp,
                        )
                    }
                    state.empty -> Text(R.EMPTY, color = JellytipPalette.Vanilla.copy(alpha = 0.8f), fontFamily = JellytipFontFamily, fontSize = 18.sp)
                    else -> Text(R.LOADING, color = JellytipPalette.Vanilla.copy(alpha = 0.6f), fontFamily = JellytipFontFamily, fontSize = 18.sp)
                }
            }
        }
    }
}
