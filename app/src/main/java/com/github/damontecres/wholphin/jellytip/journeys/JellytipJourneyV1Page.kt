package com.github.damontecres.wholphin.jellytip.journeys

import android.os.SystemClock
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
import com.github.damontecres.wholphin.jellytip.JellytipAdmin
import com.github.damontecres.wholphin.jellytip.JellytipApi
import com.github.damontecres.wholphin.jellytip.JellytipLayout
import com.github.damontecres.wholphin.jellytip.cards.JellytipTitleOpen
import com.github.damontecres.wholphin.jellytip.debug.JellytipTrace
import com.github.damontecres.wholphin.jellytip.home.JellytipPalette
import com.github.damontecres.wholphin.jellytip.household.Household
import com.github.damontecres.wholphin.jellytip.household.JellytipHouseholdService
import com.github.damontecres.wholphin.jellytip.rememberIsJellytipAdmin
import com.github.damontecres.wholphin.services.NavigationManager
import com.github.damontecres.wholphin.ui.nav.Destination
import com.github.damontecres.wholphin.ui.theme.JellytipFontFamily
import com.github.damontecres.wholphin.ui.tryRequestFocus
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.jellyfin.sdk.model.api.BaseItemKind
import java.time.ZoneId
import javax.inject.Inject

/*
 * One journey: pick any unseen film (JellytipJourneyChoicePage.kt draws it, JourneyChoice.kt has its rules). Playing a film skips
 * nothing, only Skip does. Mark watched moves a film to the watched ones at once and puts it back when the save fails. An admin can
 * ask for a film that is not here. Journey options at the end hold Reorder / Reset order / Remove / Add back / Drop. His order is
 * kept on this device, per person and journey. Back from the player or a details page lands on the same film.
 */

data class JvJourneyState(
    val load: JvLoad<JvJourney>? = null,
    val retrying: Boolean = false,
    /** "Get it" per step index (Ricki 23-Nov: any gettable step can be asked for, not only the next one). */
    val asks: Map<Int, JvAsk> = emptyMap(),
    /** His order of the strip ([JourneyOrder] keys); null = the journey's own. */
    val order: List<String>? = null,
    /** Who is watching and who on this TV has seen what; null = not known (yet). */
    val people: JvPeople? = null,
)

@HiltViewModel
class JellytipJourneyV1ViewModel
    @Inject
    constructor(
        private val service: JellytipJourneysV1Service,
        private val api: JellytipApi,
        private val navigationManager: NavigationManager,
        private val household: JellytipHouseholdService,
    ) : ViewModel() {
        private val _state = MutableStateFlow(JvJourneyState())
        val state: StateFlow<JvJourneyState> = _state
        private var job: Job? = null
        private var id: String? = null
        private var who: String? = null

        /** The last Play: it waits up to a few seconds for the saved place before the film opens. */
        private var playing: Job? = null

        /** The tile last focused ([JourneyOrder] key): Back lands on it. */
        var lastKey: String? = null

        /** Skips on their way (tmdbId): an answer asked for before one of them must not bring the film back. */
        private val skipping = java.util.concurrent.ConcurrentHashMap.newKeySet<Int>()

        /** Films marked watched here ([JourneyOrder] key) and until when that holds against an older answer; [Long.MAX_VALUE] = on its way. */
        private val marked = java.util.concurrent.ConcurrentHashMap<String, Long>()

        /** Per person (the Jellyfin user id, stable across re-logins) and per journey: the shared store. */
        private fun readOrder(journeyId: String): List<String>? = service.orders.read(journeyId)

        /** Save his order of the strip (null = back to the journey's own order). No user yet: on screen only, not saved. */
        fun saveOrder(keys: List<String>?) {
            val jid = id ?: return
            val saved = service.orders.write(jid, keys)
            val now = (_state.value.load as? JvLoad.Ok)?.value?.let { JvLoad.Ok(service.reordered(it, keys)) }
            _state.update { it.copy(order = keys, load = now ?: it.load) }
            JellytipTrace.log("journeys", "order $jid ${if (keys == null) "reset" else "${keys.size} steps"}${if (saved) "" else " (not saved: no user)"}")
        }

        fun load(id: String) {
            val u = api.currentUserKey()
            if (this.id != id || who != u) {
                // Another journey, or another person on this one: nothing of the last stays
                job?.cancel()
                job = null
                this.id = id
                who = u
                lastKey = null
                skipping.clear()
                marked.clear()
                _state.value = JvJourneyState(order = readOrder(id))
            }
            loadPeople(id, u)
            if (job?.isActive == true) return
            job =
                viewModelScope.launch {
                    var attempt = 0
                    while (true) {
                        val r = service.journey(id)
                        val had = _state.value.load is JvLoad.Ok
                        if (r is JvLoad.Failed && had) return@launch // a page already up keeps its steps
                        val now = if (r is JvLoad.Ok) JvLoad.Ok(withHisOwn(r.value)) else r
                        _state.update { it.copy(load = now, retrying = false) }
                        if (r !is JvLoad.Failed) return@launch
                        delay(JourneysV1.backoffMs(attempt++))
                    }
                }
        }

        /** His name for everybody; what the others have seen only for an administrator (else null, and the page says nothing of it). */
        private fun loadPeople(
            journeyId: String,
            user: String,
        ) {
            viewModelScope.launch {
                val me = service.picks.user()?.let { Household.hex(it) } ?: return@launch

                // The page works without either
                suspend fun <T> orNull(ask: suspend () -> T?): T? =
                    try {
                        ask()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        null
                    }

                fun show(p: JvPeople) {
                    if (id == journeyId && who == user) _state.update { it.copy(people = p) }
                }
                val name = orNull { household.people().firstOrNull { it.id == me }?.name }
                if (_state.value.people == null) show(JvPeople(me, name))
                orNull { household.seen() }?.let { show(JvPeople(me, name, it)) }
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

        /** Play step [i] of [j]. */
        fun play(
            j: JvJourney,
            i: Int,
        ) {
            // A second OK begins nothing: the first Play stays the one a Skip ends
            jvPlay(viewModelScope, service, api, navigationManager, j, i)?.let { playing = it }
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
            _state.update { it.copy(asks = it.asks + (i to asking)) }
            viewModelScope.launch {
                val a = JourneysV1.ask(service.get(j.summary.id, JourneysV1.getBody(j.steps, i)))
                if (id != j.summary.id) return@launch // another journey opened meanwhile
                _state.update { it.copy(asks = it.asks + (i to a)) }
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

        /**
         * A fresh answer with what he did here laid over it: skips still on their way, and films marked watched. The server keeps the
         * library's watched state for a minute, so its first answers after a mark can still call the film unseen.
         */
        private fun withHisOwn(j: JvJourney): JvJourney {
            val now = SystemClock.elapsedRealtime()
            val keys = JourneyOrder.keys(j.steps)
            keys.forEachIndexed { i, k -> if (j.steps[i].seen && marked[k] != Long.MAX_VALUE) marked.remove(k) }
            marked.entries.removeAll { it.value <= now }
            val out = if (skipping.isEmpty()) j else skippedIn(j, skipping.toSet(), true)
            return if (marked.isEmpty()) out else seenIn(out, marked.keys.toSet(), true)
        }

        /** [j] with the films [keys] seen or not, and the film it offers then (Home and the Journeys page read the same). */
        private fun seenIn(
            j: JvJourney,
            keys: Set<String>,
            seen: Boolean,
        ): JvJourney {
            val all = JourneyOrder.keys(j.steps)
            return service.reordered(j.copy(steps = j.steps.mapIndexed { i, st -> if (all[i] in keys) st.copy(seen = seen) else st }), readOrder(j.summary.id))
        }

        /**
         * Mark step [i] of [j] watched: it moves to the watched films at once. A save that did not go through puts it back and says so.
         * As with a skip, a Play still waiting to open its film ends.
         */
        fun markWatched(
            j: JvJourney,
            i: Int,
        ) {
            val jid = j.summary.id
            val step = j.steps.getOrNull(i) ?: return
            val key = JourneyOrder.keys(j.steps)[i]
            if (id != jid || !JourneyChoice.canMarkWatched(step) || marked.putIfAbsent(key, Long.MAX_VALUE) != null) return
            playing?.cancel()
            val u = who
            job?.cancel()
            job = null

            fun show(seen: Boolean) = _state.update { s -> (s.load as? JvLoad.Ok)?.let { s.copy(load = JvLoad.Ok(seenIn(it.value, setOf(key), seen))) } ?: s }
            show(true)
            viewModelScope.launch {
                val ok = service.markWatched(step)
                if (id != jid || who != u) return@launch // another journey or person meanwhile
                if (ok) {
                    marked[key] = SystemClock.elapsedRealtime() + MARK_HOLDS_MS
                } else {
                    marked.remove(key)
                    show(false)
                }
                service.toast(if (ok) JourneyChoice.markedToast(step.title) else JourneysV1.TOAST_NOT_SAVED)
                // What the server has now, once the last mark is through
                if (marked.values.none { it == Long.MAX_VALUE }) {
                    job?.cancel()
                    job = null
                    load(jid)
                }
            }
        }

        /** [j] with the films [tmdbIds] skipped or not, and the film it offers then. */
        private fun skippedIn(
            j: JvJourney,
            tmdbIds: Set<Int>,
            skipped: Boolean,
        ): JvJourney =
            service.reordered(
                j.copy(steps = j.steps.map { if (it.tmdbId != null && it.tmdbId in tmdbIds) it.copy(skipped = skipped) else it }),
                readOrder(j.summary.id),
            )

        private fun mark(
            tmdbId: Int,
            skipped: Boolean,
        ) = _state.update { s -> (s.load as? JvLoad.Ok)?.let { s.copy(load = JvLoad.Ok(skippedIn(it.value, setOf(tmdbId), skipped))) } ?: s }

        /**
         * Skip step [i] of [j]: shown at once, and the journey offers another film. A skip the server didn't take is put back.
         * A Play still waiting to open its film ends, whichever film it was: he went on choosing.
         * Returns the key of the film offered now.
         */
        fun skip(
            j: JvJourney,
            i: Int,
        ): String? {
            playing?.cancel()
            val jid = j.summary.id
            val step = j.steps.getOrNull(i) ?: return null
            val tmdbId = step.tmdbId ?: return null
            if (id != jid || !skipping.add(tmdbId)) return null
            val u = who
            job?.cancel()
            job = null
            mark(tmdbId, true)
            // Read before the request goes out: its answer may change both
            val now = (_state.value.load as? JvLoad.Ok)?.value
            val left = now?.steps.orEmpty().any { it.source.playable && !it.seen && !it.skipped }
            viewModelScope.launch {
                val ok = service.skip(jid, tmdbId)
                if (id != jid || who != u) return@launch // another journey or person meanwhile
                skipping -= tmdbId
                if (!ok) mark(tmdbId, false)
                service.toast(
                    when {
                        !ok -> JourneysV1.TOAST_NOT_SAVED
                        left -> JourneysV1.skippedToast(step.title)
                        else -> JourneysV1.TOAST_SKIPPED_LAST
                    },
                )
                // What the server has now, once the last skip is through
                if (skipping.isEmpty()) {
                    job?.cancel()
                    job = null
                    load(jid)
                }
            }
            return now?.pick
        }

        private fun setStatus(status: String) {
            _state.update { s -> (s.load as? JvLoad.Ok)?.let { s.copy(load = JvLoad.Ok(it.value.copy(summary = it.value.summary.copy(status = status)))) } ?: s }
        }

        companion object {
            /** Longer than the minute the server keeps the library's watched state. */
            const val MARK_HOLDS_MS = 90_000L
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
            JvFilmActions(
                play = viewModel::play,
                get = { j, i -> viewModel.getIt(j, i) },
                skip = { j, i -> viewModel.skip(j, i) },
                markWatched = viewModel::markWatched,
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
    actions: JvFilmActions,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    now: () -> Long = System::currentTimeMillis,
    zone: ZoneId = ZoneId.systemDefault(),
    /** The shots: start with the drop confirm showing. */
    confirmingDrop: Boolean = false,
    /** The shots: start with this film held (move mode). */
    movingAtStart: String? = null,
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
                JourneyChoicePage(
                    j = l.value,
                    order = state.order,
                    asks = state.asks,
                    people = state.people,
                    isAdmin = isAdmin,
                    restoreKey = restoreKey,
                    actions = actions,
                    now = now,
                    zone = zone,
                    confirmingDropAtStart = confirmingDrop,
                    movingAtStart = movingAtStart,
                )
        }
    }
}
