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
import androidx.compose.ui.input.key.nativeKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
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
import kotlinx.coroutines.flow.StateFlow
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
        val navigationManager: NavigationManager,
        @param:AuthOkHttpClient val httpClient: OkHttpClient,
    ) : ViewModel() {
        private val _state = MutableStateFlow(ReelState())
        val state: StateFlow<ReelState> = _state
        private var cands: List<R.Cand> = emptyList()

        /** Trailers that failed once this session (not remembered beyond it). */
        private val failed = HashSet<String>()
        private val added = HashSet<String>()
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
            cands = emptyList()
            _state.value = ReelState(owner = user)
            job =
                viewModelScope.launch {
                    val userId = serverRepository.currentUser?.id
                    val items =
                        if (userId == null) {
                            emptyList()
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
                                emptyList()
                            }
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

        private suspend fun trailerUrl(item: BaseItem): String? =
            try {
                val trailer = api.userLibraryApi.getLocalTrailers(item.id).content.firstOrNull()
                trailer
                    ?.let { api.videosApi.getVideoStreamUrl(itemId = it.id, static = true) }
                    // One connection: a library clip, never an IPTV provider stream
                    ?.takeIf { JellytipHeroRest.trailerUrlAllowed(it) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "Trailer reel lookup failed")
                null
            }

        /** The next playable film from [from] going [dir]; one without a usable trailer is skipped (and not tried again this session). */
        private fun go(
            from: Int,
            dir: Int,
        ) {
            job?.cancel()
            job =
                viewModelScope.launch {
                    var f = from
                    while (true) {
                        val i = R.step(cands, f, dir, failed)
                        val item = i?.let { _state.value.queue.getOrNull(it) }
                        if (i == null || item == null) {
                            _state.update { it.copy(url = null, empty = true, loading = false) }
                            return@launch
                        }
                        val url = trailerUrl(item)
                        if (url == null) {
                            failed += item.id.toString()
                            f = i
                            continue
                        }
                        _state.update { it.copy(index = i, url = url, loading = false, empty = false) }
                        return@launch
                    }
                }
        }

        fun next() = go(_state.value.index, 1)

        fun previous() = go(_state.value.index, -1)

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
            navigationManager.navigateToChecked(Destination.MediaItem(item), "trailer reel")
        }

        /** Long OK: add to My list (a favourite, as JellytipLibraryMenuHost.kt:48-52). */
        fun addToMyList() {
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

                            KeyEventType.KeyUp -> if (!longDone[0]) viewModel.openDetails()
                            else -> Unit
                        }
                        true
                    }

                    else -> false
                }
            },
    ) {
        if (mine) {
            HeroTrailer(
                url = state.url,
                sound = true,
                httpClient = viewModel.httpClient,
                onEnded = { viewModel.next() },
                onError = { viewModel.trailerFailed() },
            )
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
