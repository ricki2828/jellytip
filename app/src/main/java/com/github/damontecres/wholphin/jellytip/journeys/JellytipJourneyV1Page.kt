package com.github.damontecres.wholphin.jellytip.journeys

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.Text
import com.github.damontecres.wholphin.data.ServerRepository
import com.github.damontecres.wholphin.jellytip.JellytipAdmin
import com.github.damontecres.wholphin.jellytip.JellytipApi
import com.github.damontecres.wholphin.jellytip.JellytipLayout
import com.github.damontecres.wholphin.jellytip.cards.JellytipTitleOpen
import com.github.damontecres.wholphin.jellytip.debug.JellytipTrace
import com.github.damontecres.wholphin.jellytip.home.JellytipPalette
import com.github.damontecres.wholphin.jellytip.rememberIsJellytipAdmin
import com.github.damontecres.wholphin.services.NavigationManager
import com.github.damontecres.wholphin.ui.nav.Destination
import com.github.damontecres.wholphin.ui.theme.JellytipFontFamily
import com.github.damontecres.wholphin.ui.tryRequestFocus
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.jellyfin.sdk.model.api.BaseItemKind
import javax.inject.Inject

/*
 * One journey: the System 2030 "Journeys Monograph" (JellytipJourneyMonograph.kt). Play Step N plays the chosen tile (a later one
 * than tonight's, in HIS order, counts as a skip of tonight's), Get it for an admin on a gettable step, Details opens the step's
 * page, ⋯ holds Reorder / Reset order / Remove / Add back / Drop. His order is kept on this device, per person and journey.
 * Back from the player or a details page lands on the same tile.
 */

data class JvJourneyState(
    val load: JvLoad<JvJourney>? = null,
    val retrying: Boolean = false,
    val note: String? = null,
    /** "Get it" per step index (Ricki 23-Nov: any gettable step can be asked for, not only the next one). */
    val asks: Map<Int, JvAsk> = emptyMap(),
    /** His order of the strip ([JourneyOrder] keys); null = the journey's own. */
    val order: List<String>? = null,
)

@HiltViewModel
class JellytipJourneyV1ViewModel
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
        private val service: JellytipJourneysV1Service,
        private val api: JellytipApi,
        private val navigationManager: NavigationManager,
        private val serverRepository: ServerRepository,
    ) : ViewModel() {
        private val _state = MutableStateFlow(JvJourneyState())
        val state: StateFlow<JvJourneyState> = _state
        private var job: Job? = null
        private var id: String? = null

        /** The tile last focused ([JourneyOrder] key): Back lands on it. */
        var lastKey: String? = null

        private val prefs by lazy { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }

        /** Per person (the Jellyfin user id, stable across re-logins) and per journey. */
        private fun orderKey(journeyId: String) = JourneyOrder.storeKey(serverRepository.currentUser?.id?.toString() ?: "none", journeyId)

        private fun readOrder(journeyId: String): List<String>? = runCatching { JourneyOrder.decode(prefs.getString(orderKey(journeyId), null)) }.getOrNull()

        /** Save his order of the strip (null = back to the journey's own order). */
        fun saveOrder(keys: List<String>?) {
            val jid = id ?: return
            _state.update { it.copy(order = keys) }
            prefs.edit().apply { if (keys.isNullOrEmpty()) remove(orderKey(jid)) else putString(orderKey(jid), JourneyOrder.encode(keys)) }.apply()
            JellytipTrace.log("journeys", "order $jid ${if (keys == null) "reset" else "${keys.size} steps"}")
        }

        fun load(id: String) {
            if (this.id != id) {
                this.id = id
                lastKey = null
                _state.value = JvJourneyState(order = readOrder(id))
            }
            if (job?.isActive == true) return
            job =
                viewModelScope.launch {
                    var attempt = 0
                    while (true) {
                        val r = service.journey(id)
                        val had = _state.value.load is JvLoad.Ok
                        if (r is JvLoad.Failed && had) return@launch // a page already up keeps its steps
                        _state.update { it.copy(load = r, retrying = false) }
                        if (r !is JvLoad.Failed) return@launch
                        delay(JourneysV1.backoffMs(attempt++))
                    }
                }
        }

        /** Hidden: no retries until it shows again. */
        fun pause() {
            job?.cancel()
        }

        fun retry() {
            job?.cancel()
            _state.update { it.copy(retrying = true) }
            id?.let { load(it) }
        }

        /** Play step [i] of [j] as the strip orders it ([JourneyOrder.asPlayed]): signals follow HIS order. */
        fun play(
            j: JvJourney,
            i: Int,
        ) {
            jvPlay(viewModelScope, service, api, navigationManager, j, i)
        }

        /** A library / IPTV step's own page (library films open as films; an IPTV copy with a library twin opens the library page). */
        fun details(st: JvStep) {
            val dest =
                when (st.source) {
                    JvSource.LIBRARY -> JellytipTitleOpen.libraryUuid(st.itemId)?.let { Destination.MediaItem(it, BaseItemKind.MOVIE) }
                    // The step's own title: a journey's IPTV object can be just {id, kind}
                    JvSource.IPTV -> st.iptv?.let { JellytipTitleOpen.detailsFor(it.id, st.title, it.kind, it.libraryId, it.sources) }
                    else -> null
                } ?: return
            navigationManager.navigateTo(dest, "journey step details ${id.orEmpty()} #${st.n}")
        }

        /** Get it for step [index] (null = the next missing one, as the header button). One ask per step at a time. */
        fun getIt(
            j: JvJourney,
            index: Int?,
        ) {
            if (!JellytipAdmin.isAdmin) return
            val i = index ?: JourneysV1.getIndex(j.steps) ?: return
            if (!JourneysV1.canAsk(_state.value.asks[i])) return
            val asking = JvAsk(JvAskState.ASKING)
            _state.update { it.copy(note = JourneysV1.askText(asking), asks = it.asks + (i to asking)) }
            viewModelScope.launch {
                val a = JourneysV1.ask(service.get(j.summary.id, JourneysV1.getBody(j.steps, i)))
                if (id != j.summary.id) return@launch // another journey opened meanwhile
                _state.update { it.copy(note = JourneysV1.askText(a), asks = it.asks + (i to a)) }
            }
        }

        fun action(
            j: JvJourney,
            what: String,
        ) {
            val before = j.summary.status
            setStatus(JourneysV1.statusAfter(what))
            viewModelScope.launch {
                val ok = service.act(j.summary.id, what)
                if (id != j.summary.id) return@launch // another journey opened meanwhile
                if (ok) {
                    service.toast(
                        when (what) {
                            "start" -> JourneysV1.TOAST_ADDED
                            "pause" -> JourneysV1.TOAST_REMOVED
                            else -> JourneysV1.TOAST_DROPPED
                        },
                    )
                } else {
                    setStatus(before)
                    service.toast(JourneysV1.TOAST_NOT_SAVED)
                }
                // Refetch either way: done / skips / tonight come from the server (a rollback also shows what really is)
                job?.cancel()
                job = null
                load(j.summary.id)
            }
        }

        companion object {
            const val PREFS = "jellytip_journeys"
        }

        private fun setStatus(status: String) {
            _state.update { s -> (s.load as? JvLoad.Ok)?.let { s.copy(load = JvLoad.Ok(it.value.copy(summary = it.value.summary.copy(status = status)))) } ?: s }
        }
    }

@Composable
fun JellytipJourneyV1Page(
    id: String,
    modifier: Modifier = Modifier,
    viewModel: JellytipJourneyV1ViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsState()
    LifecycleResumeEffect(id) {
        viewModel.load(id)
        onPauseOrDispose { viewModel.pause() }
    }
    val isAdmin by rememberIsJellytipAdmin()
    val actions =
        remember(viewModel) {
            JvMonoActions(
                play = viewModel::play,
                get = { j, i -> viewModel.getIt(j, i) },
                action = viewModel::action,
                details = viewModel::details,
                saveOrder = viewModel::saveOrder,
                focused = { viewModel.lastKey = it },
            )
        }
    JourneyV1Content(
        state = state,
        isAdmin = isAdmin,
        restoreKey = viewModel.lastKey,
        actions = actions,
        onRetry = viewModel::retry,
        modifier = modifier,
    )
}

@Composable
internal fun JourneyV1Content(
    state: JvJourneyState,
    isAdmin: Boolean,
    restoreKey: String?,
    actions: JvMonoActions,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    /** The shots: start with the ⋯ drop confirm showing. */
    confirmingDrop: Boolean = false,
    /** The shots: start with this tile held (move mode). */
    movingAtStart: String? = null,
    /** The shots: start with this step's in-page detail open. */
    panelAtStart: String? = null,
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier =
            modifier
                .fillMaxSize()
                .background(JellytipPalette.Night)
                .padding(start = JellytipLayout.PageStart, top = JellytipLayout.PageTop, end = JellytipLayout.PageEnd, bottom = JellytipLayout.PageBottom),
    ) {
        when (val l = state.load) {
            null -> {
                Text("Journeys", color = JellytipPalette.Vanilla, fontFamily = JellytipFontFamily, fontWeight = FontWeight.Medium, fontSize = 17.sp)
                com.github.damontecres.wholphin.jellytip.JellytipSkeleton(tileW = 124.dp, tileH = 110.dp, rows = 1, perRow = 6)
            }

            JvLoad.NotFound, JvLoad.NoRoute -> {
                Text("This journey isn't here any more.", color = JvColors.Dim, fontFamily = JellytipFontFamily, fontSize = 16.sp)
            }

            is JvLoad.Failed -> {
                Text("Couldn't load this journey. Trying again…", color = JvColors.Dim, fontFamily = JellytipFontFamily, fontSize = 16.sp)
                val retry = remember { FocusRequester() }
                JvButton(if (state.retrying) "Retrying…" else "Retry", Modifier.focusRequester(retry)) { onRetry() }
                LaunchedEffect(Unit) { retry.tryRequestFocus() }
            }

            is JvLoad.Ok ->
                JourneyMonograph(
                    j = l.value,
                    order = state.order,
                    note = state.note,
                    asks = state.asks,
                    isAdmin = isAdmin,
                    restoreKey = restoreKey,
                    actions = actions,
                    confirmingDropAtStart = confirmingDrop,
                    movingAtStart = movingAtStart,
                    panelAtStart = panelAtStart,
                )
        }
    }
}
