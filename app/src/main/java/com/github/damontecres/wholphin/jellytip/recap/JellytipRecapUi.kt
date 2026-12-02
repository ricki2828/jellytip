package com.github.damontecres.wholphin.jellytip.recap

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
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
import com.github.damontecres.wholphin.jellytip.JellytipApi
import com.github.damontecres.wholphin.jellytip.JellytipLayout
import com.github.damontecres.wholphin.jellytip.JellytipSurfaceFocus
import com.github.damontecres.wholphin.jellytip.home.JellytipPalette
import com.github.damontecres.wholphin.jellytip.jellytipRowBleed
import com.github.damontecres.wholphin.jellytip.kids.JellytipKids
import com.github.damontecres.wholphin.jellytip.kids.KidsRules
import com.github.damontecres.wholphin.jellytip.recap.JellytipRecapRules as R
import com.github.damontecres.wholphin.services.NavigationManager
import com.github.damontecres.wholphin.ui.cards.ItemRowTitle
import com.github.damontecres.wholphin.ui.nav.Destination
import com.github.damontecres.wholphin.ui.theme.JellytipFontFamily
import com.github.damontecres.wholphin.ui.tryRequestFocus
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.serializer.toUUID
import java.time.LocalDate
import java.time.YearMonth
import javax.inject.Inject

/** Home: whether the recap card shows (first days of a month, last complete month, enough watched). One request, never in the kids shell. */
@Composable
fun rememberHomeRecap(): Boolean {
    val svc = JellytipRecapService.shared
    val rules by JellytipKids.rulesFlow.collectAsState()
    val user = JellytipApi.shared?.currentUserKey().orEmpty()
    LaunchedEffect(user, rules) {
        if (svc != null && rules == KidsRules.Adult && user.isNotEmpty()) svc.loadHome()
    }
    val flow = remember(svc) { svc?.card ?: MutableStateFlow<Pair<String, R.Recap>?>(null) }
    val card by flow.collectAsState()
    val recap = card?.takeIf { it.first == user }?.second
    return rules == KidsRules.Adult && R.homeCardVisible(LocalDate.now(), recap)
}

/** The Settings / Personalise "Your month" line: adults only; shown unless this server answered 404 for this person. */
@Composable
fun rememberRecapAvailable(): Boolean {
    val svc = JellytipRecapService.shared
    val rules by JellytipKids.rulesFlow.collectAsState()
    val user = JellytipApi.shared?.currentUserKey().orEmpty()
    val adult = rules == KidsRules.Adult
    LaunchedEffect(user, adult) {
        // One request per open of the page; the answer only decides whether the line shows
        if (svc != null && adult && user.isNotEmpty()) svc.fetch(R.lastCompleteMonth(LocalDate.now()))
    }
    val flow = remember(svc) { svc?.available ?: MutableStateFlow<Pair<String, Boolean>?>(null) }
    val a by flow.collectAsState()
    // Shown once the server has answered with anything but a 404 (no line while unknown, so nothing pops in and out)
    return adult && a?.let { it.first == user && it.second } == true
}

/** The quiet Home card: "Your November on Jellytip", one line of numbers. OK opens the page. Never takes initial focus. */
@Composable
fun JellytipRecapHomeCard(
    onFocus: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: JellytipRecapViewModel = hiltViewModel(),
) {
    val svc = JellytipRecapService.shared
    val user = JellytipApi.shared?.currentUserKey().orEmpty()
    val flow = remember(svc) { svc?.card ?: MutableStateFlow<Pair<String, R.Recap>?>(null) }
    val card by flow.collectAsState()
    val recap = card?.takeIf { it.first == user }?.second ?: return
    val today = LocalDate.now()
    val ym = YearMonth.parse(recap.month)
    val shape = RoundedCornerShape(10.dp)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ItemRowTitle(R.cardTitle(ym, today))
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = com.github.damontecres.wholphin.jellytip.jellytipRowPadding(8.dp, 8.dp),
            modifier = modifier.jellytipRowBleed().fillMaxWidth(),
        ) {
            items(listOf(recap), key = { it.month }) { r ->
                Surface(
                    onClick = { viewModel.navigationManager.navigateTo(Destination.JellytipRecap, "home: your month") },
                    shape = ClickableSurfaceDefaults.shape(shape),
                    scale = JellytipSurfaceFocus.scale(row = true),
                    colors =
                        ClickableSurfaceDefaults.colors(
                            containerColor = Color(0xFF1B1B1B),
                            focusedContainerColor = Color(0xFF1B1B1B),
                            contentColor = JellytipPalette.Vanilla,
                            focusedContentColor = JellytipPalette.Vanilla,
                        ),
                    border = JellytipSurfaceFocus.border(shape),
                    modifier = Modifier.width(520.dp).height(96.dp).onFocusChanged { if (it.isFocused) onFocus() },
                ) {
                    Column(Modifier.padding(horizontal = 20.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(R.cardLine(r), fontFamily = JellytipFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("Open your recap", fontFamily = JellytipFontFamily, fontSize = 14.sp, color = JellytipPalette.Vanilla.copy(alpha = 0.65f))
                    }
                }
            }
        }
    }
}

data class RecapPageState(
    /** The month asked for (what the buttons and the "Loading" line show). */
    val month: YearMonth,
    /** The answer, with the month it is FOR: label and facts are drawn from these two only. null = none yet / cleared on a month change. */
    val load: R.Load? = null,
    val loadedMonth: YearMonth? = null,
    val loading: Boolean = false,
    /** The person this state belongs to (currentUserKey); another person's state is never drawn. */
    val owner: String = "",
)

@HiltViewModel
class JellytipRecapViewModel
    @Inject
    constructor(
        private val service: JellytipRecapService,
        val navigationManager: NavigationManager,
    ) : ViewModel() {
        private val today = LocalDate.now()
        private val _state = MutableStateFlow(RecapPageState(R.lastCompleteMonth(today)))
        val state: StateFlow<RecapPageState> = _state
        private var job: Job? = null

        /** Set by the page: hands focus from the status button to Earlier / Later (synchronously) just before an answer replaces it. */
        var beforeAnswer: (() -> Unit)? = null

        /**
         * Page open: another person's state is dropped; a request is made only when this person has no answer (Back from a title
         * shows the state as it was, with no new GET).
         */
        fun open(user: String) {
            if (_state.value.owner != user) {
                job?.cancel()
                _state.value = RecapPageState(R.lastCompleteMonth(today), owner = user)
            }
            val s = _state.value
            if (user.isNotEmpty() && s.load == null && !s.loading) load(s.month)
        }

        /** One request per asked month (and per Try again). A month change clears the old answer at once: label and numbers never disagree. */
        fun load(month: YearMonth = _state.value.month) {
            // Kids: no request at all; unknown rules fail closed
            if (JellytipKids.rulesFlow.value != KidsRules.Adult) return
            val owner = _state.value.owner
            job?.cancel()
            _state.update { it.copy(month = month, load = null, loadedMonth = null, loading = true) }
            job =
                viewModelScope.launch {
                    val answer: R.Load? =
                        try {
                            service.fetch(month)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            R.Load.Error
                        }
                    // no answer / the person changed: "Try again", never a stuck "Loading"
                    val r: R.Load = answer ?: R.Load.Error
                    // Focus leaves the status button BEFORE the snapshot that removes it (Earlier / Later are always composed), so there is no frame without focus
                    if (r !is R.Load.Error) beforeAnswer?.invoke()
                    _state.update { if (it.owner == owner && it.month == month) it.copy(load = r, loadedMonth = month, loading = false) else it }
                }
        }

        fun earlier() = R.earlier(_state.value.month, today)?.let { load(it) }

        fun later() = R.later(_state.value.month, today)?.let { load(it) }

        fun canEarlier() = R.earlier(_state.value.month, today) != null

        fun canLater() = R.later(_state.value.month, today) != null

        /** OK on a library title line: its details page (navigate only; nothing plays, no provider request). A title only the IPTV catalogue has is plain text. */
        fun openTitle(o: R.OpenRef) {
            val id = o.itemId?.let { runCatching { it.toUUID() }.getOrNull() } ?: return
            val type = if (o.media == "series") BaseItemKind.SERIES else BaseItemKind.MOVIE
            navigationManager.navigateToChecked(Destination.MediaItem(itemId = id, type = type), "recap title")
        }
    }

/** "Your month": the numbers, a favourite, and Earlier / Later. Back returns to where it was opened from. */
@Composable
fun JellytipRecapPage(
    modifier: Modifier = Modifier,
    viewModel: JellytipRecapViewModel = hiltViewModel(),
) {
    val rules by JellytipKids.rulesFlow.collectAsState()
    val user = JellytipApi.shared?.currentUserKey().orEmpty()
    val adult = rules == KidsRules.Adult
    val state by viewModel.state.collectAsState()
    val today = remember { LocalDate.now() }
    LaunchedEffect(user, adult) { if (adult) viewModel.open(user) }
    // Last focused control, restored when coming back from a title's page (copied from JellytipDiscoverBrowse.kt:181-187)
    var lastFocused by rememberSaveable { mutableStateOf<String?>(null) }
    val requesters = remember { mutableMapOf<String, FocusRequester>() }
    var placed by remember { mutableStateOf(false) }
    fun requesterFor(key: String) = requesters.getOrPut(key) { FocusRequester() }
    val load = state.load.takeIf { state.owner == user }
    fun fallbackRequester() = requesterFor(if (viewModel.canEarlier()) "earlier" else "later")
    // Focus is placed ONCE on open (the buttons exist while loading). A saved fact waits for the facts (focus rests on a button
    // meanwhile); `placed` is set only when a request really took focus, and a missing target falls back to a button.
    LaunchedEffect(adult, load) {
        if (!adult || placed) return@LaunchedEffect
        withFrameNanos { }
        val saved = lastFocused
        if (saved != null && saved.startsWith("fact:") && load == null) {
            fallbackRequester().tryRequestFocus()
            return@LaunchedEffect
        }
        val ok = saved?.let { requesters[it] }?.tryRequestFocus() == true || fallbackRequester().tryRequestFocus()
        placed = ok
    }
    var statusFocused by remember { mutableStateOf(false) }
    DisposableEffect(viewModel) {
        viewModel.beforeAnswer = { if (statusFocused) fallbackRequester().tryRequestFocus() }
        onDispose { viewModel.beforeAnswer = null }
    }
    // Backup: the status button (Loading / Try again) is gone once facts or a message replace it: focus moves to a button, not the drawer
    LaunchedEffect(load) {
        if (placed && lastFocused == "status" && load != null && load !is R.Load.Error) {
            fallbackRequester().tryRequestFocus()
        }
    }
    if (!adult || state.owner != user) return
    Column(
        verticalArrangement = Arrangement.spacedBy(JellytipLayout.TitleGap),
        modifier = modifier.fillMaxSize().background(JellytipPalette.Night).padding(start = JellytipLayout.PageStart, top = JellytipLayout.PageTop, end = JellytipLayout.PageEnd),
    ) {
        val shown = state.loadedMonth
        val recap = (load as? R.Load.Ok)?.recap
        Text(
            if (recap != null && shown != null) R.kicker(recap, shown, today) else R.monthLabel(state.month, today),
            color = JellytipPalette.Vanilla.copy(alpha = 0.7f),
            fontFamily = JellytipFontFamily,
            fontSize = 16.sp,
        )
        Text(
            "Your month on Jellytip",
            color = JellytipPalette.Vanilla,
            fontFamily = JellytipFontFamily,
            fontWeight = FontWeight.Medium,
            fontSize = JellytipLayout.PageTitle,
        )
        // Both buttons are always there (a button removed under the finger drops focus to the drawer); the end one is dimmed and does nothing
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.focusGroup()) {
            RecapButton("\u2039 Earlier", viewModel.canEarlier(), Modifier.focusRequester(requesterFor("earlier")).onFocusChanged { if (it.isFocused) lastFocused = "earlier" }) { viewModel.earlier() }
            RecapButton("Later \u203A", viewModel.canLater(), Modifier.focusRequester(requesterFor("later")).onFocusChanged { if (it.isFocused) lastFocused = "later" }) { viewModel.later() }
        }
        when {
            // ONE status slot for Loading and Try again: a focused element is never removed in the frame of its own press
            load == null || load is R.Load.Error ->
                RecapButton(if (load == null) "Loading\u2026" else R.LOAD_FAILED, true, Modifier.focusRequester(requesterFor("status")).onFocusChanged {
                        statusFocused = it.isFocused
                        if (it.isFocused) lastFocused = "status"
                    }) {
                    if (load != null) viewModel.load()
                }
            load is R.Load.NotFound -> Text(R.NOT_ON_SERVER, color = JellytipPalette.Vanilla.copy(alpha = 0.7f), fontFamily = JellytipFontFamily)
            recap != null && !recap.enough ->
                Text(R.NOT_ENOUGH, color = JellytipPalette.Vanilla.copy(alpha = 0.7f), fontFamily = JellytipFontFamily)
            recap != null ->
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 48.dp), modifier = Modifier.focusGroup()) {
                    items(R.facts(recap), key = { it.label + it.value }) { f ->
                        val key = "fact:" + f.label + f.value
                        RecapFactRow(f, viewModel::openTitle, Modifier.focusRequester(requesterFor(key)).onFocusChanged { if (it.isFocused) lastFocused = key })
                    }
                    items(R.notes(recap), key = { it }) { n ->
                        Text(n, color = JellytipPalette.Vanilla.copy(alpha = 0.6f), fontFamily = JellytipFontFamily, fontSize = 14.sp)
                    }
                }
        }
    }
}

@Composable
private fun recapSurfaceColors(open: Boolean) =
    ClickableSurfaceDefaults.colors(
        containerColor = Color.White.copy(alpha = if (open) 0.09f else 0.04f),
        focusedContainerColor = JellytipSurfaceFocus.Pastel,
        contentColor = JellytipPalette.Vanilla,
        focusedContentColor = JellytipSurfaceFocus.Ink,
        pressedContainerColor = JellytipSurfaceFocus.Pastel,
        pressedContentColor = JellytipSurfaceFocus.Ink,
    )

@Composable
private fun RecapButton(
    label: String,
    enabled: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(8.dp)
    Surface(
        onClick = { if (enabled) onClick() },
        shape = ClickableSurfaceDefaults.shape(shape),
        border = JellytipSurfaceFocus.border(shape),
        colors = recapSurfaceColors(true),
        modifier = modifier.alpha(if (enabled) 1f else 0.35f),
    ) {
        Text(label, fontFamily = JellytipFontFamily, fontSize = 15.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
    }
}

/** One fact. A line that can open a title is a button (OK opens its page); the others are plain text and never focus stops. */
@Composable
private fun RecapFactRow(
    f: R.Fact,
    onOpen: (R.OpenRef) -> Unit,
    focusModifier: Modifier,
) {
    val shape = RoundedCornerShape(8.dp)
    val content: @Composable () -> Unit = {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(f.label, fontFamily = JellytipFontFamily, fontSize = 13.sp, color = JellytipPalette.Vanilla.copy(alpha = 0.6f))
            Text(f.value, fontFamily = JellytipFontFamily, fontSize = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
    val open = f.open
    if (open != null && open.itemId != null) {
        Surface(
            onClick = { onOpen(open) },
            shape = ClickableSurfaceDefaults.shape(shape),
            border = JellytipSurfaceFocus.border(shape),
            colors = recapSurfaceColors(true),
            modifier = Modifier.fillMaxWidth().then(focusModifier),
        ) { content() }
    } else {
        Column(Modifier.fillMaxWidth()) { content() }
    }
}
