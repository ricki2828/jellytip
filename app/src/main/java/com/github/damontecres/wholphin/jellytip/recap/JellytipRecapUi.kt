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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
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

/** The Settings / Personalise "Your month" line is shown once this server has answered a recap for this person (404 = never). */
@Composable
fun rememberRecapAvailable(): Boolean {
    val svc = JellytipRecapService.shared
    val user = JellytipApi.shared?.currentUserKey().orEmpty()
    LaunchedEffect(user) {
        // One request per open of the page; the answer only decides whether the line shows
        if (svc != null && user.isNotEmpty()) svc.fetch(R.lastCompleteMonth(LocalDate.now()))
    }
    val flow = remember(svc) { svc?.available ?: MutableStateFlow<Pair<String, Boolean>?>(null) }
    val a by flow.collectAsState()
    return a?.let { it.first == user && it.second } == true
}

/** The quiet Home card: "Your November on Jellytip", one line of numbers. OK opens the page. Never takes initial focus. */
@Composable
fun JellytipRecapHomeCard(
    onFocus: () -> Unit,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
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
                    onClick = onOpen,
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
    val month: YearMonth,
    /** null = loading. */
    val load: R.Load? = null,
    val loading: Boolean = true,
)

@HiltViewModel
class JellytipRecapViewModel
    @Inject
    constructor(
        private val service: JellytipRecapService,
        private val companion: JellytipApi,
        val navigationManager: NavigationManager,
    ) : ViewModel() {
        private val today = LocalDate.now()
        private val _state = MutableStateFlow(RecapPageState(R.lastCompleteMonth(today)))
        val state: StateFlow<RecapPageState> = _state
        private var job: Job? = null

        /** One request per open of a month (and per Try again / Earlier / Later). The last answer stays on screen until the new one is here. */
        fun load(month: YearMonth = _state.value.month) {
            job?.cancel()
            _state.update { it.copy(month = month, loading = true) }
            job =
                viewModelScope.launch {
                    val r = try {
                        service.fetch(month)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        R.Load.Error
                    }
                    if (r == null) {
                        _state.update { it.copy(loading = false) } // the person changed: nothing to show
                        return@launch
                    }
                    _state.update { it.copy(load = r, loading = false) }
                }
        }

        fun earlier() = R.earlier(_state.value.month, today)?.let { load(it) }

        fun later() = R.later(_state.value.month, today)?.let { load(it) }

        fun canEarlier() = R.earlier(_state.value.month, today) != null

        fun canLater() = R.later(_state.value.month, today) != null

        /** OK on a title line: its details page (navigate only; nothing plays, no provider request). */
        fun open(o: R.OpenRef) {
            viewModelScope.launch {
                val id = o.itemId?.let { runCatching { it.toUUID() }.getOrNull() }
                if (id != null) {
                    val type = if (o.media == "series") BaseItemKind.SERIES else BaseItemKind.MOVIE
                    navigationManager.navigateToChecked(Destination.MediaItem(itemId = id, type = type), "recap title")
                    return@launch
                }
                // IPTV-only: the companion's own catalogue (as the inbox's recommendation open): no provider request, no stream
                val tmdb = o.tmdbId ?: return@launch
                val kind = if (o.media == "series") "series" else "movie"
                val res = runCatching { companion.userCall("v1/iptv/vod?kind=$kind&q=${java.net.URLEncoder.encode(o.title, "UTF-8")}&limit=50") }.getOrNull()
                val base = companion.companionBase()
                val hit =
                    res?.takeIf { it.first == 200 }?.let {
                        runCatching {
                            com.github.damontecres.wholphin.jellytip.iptv.IptvVodParse
                                .items(org.json.JSONObject(it.second).optJSONArray("items"), base)
                        }.getOrNull()
                    }?.firstOrNull { it.kind == kind && it.tmdbId == tmdb }
                if (hit != null) navigationManager.navigateToChecked(Destination.JellytipIptvDetails(hit.id, hit.title), "recap title IPTV")
            }
        }
    }

/** "Your month": the numbers, a favourite, and Earlier / Later. Back returns to where it was opened from. */
@Composable
fun JellytipRecapPage(
    modifier: Modifier = Modifier,
    viewModel: JellytipRecapViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsState()
    val today = remember { LocalDate.now() }
    LaunchedEffect(Unit) { viewModel.load() }
    val first = remember { FocusRequester() }
    val load = state.load
    LaunchedEffect(load, state.loading) {
        if (!state.loading) {
            withFrameNanos { }
            first.tryRequestFocus()
        }
    }
    Column(
        verticalArrangement = Arrangement.spacedBy(JellytipLayout.TitleGap),
        modifier = modifier.fillMaxSize().background(JellytipPalette.Night).padding(start = JellytipLayout.PageStart, top = JellytipLayout.PageTop, end = JellytipLayout.PageEnd),
    ) {
        val recap = (load as? R.Load.Ok)?.recap
        Text(
            if (recap != null) R.kicker(recap, state.month, today) else R.monthLabel(state.month, today),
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
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.focusGroup()) {
            if (viewModel.canEarlier()) RecapButton("‹ Earlier", Modifier.focusRequester(first)) { viewModel.earlier() }
            if (viewModel.canLater()) RecapButton("Later ›", if (!viewModel.canEarlier()) Modifier.focusRequester(first) else Modifier) { viewModel.later() }
        }
        when {
            state.loading && load == null -> Text("Loading…", color = JellytipPalette.Vanilla.copy(alpha = 0.6f), fontFamily = JellytipFontFamily)
            load is R.Load.Error ->
                RecapButton(R.LOAD_FAILED, Modifier) { viewModel.load() }
            load is R.Load.NotFound -> Text(R.NOT_ON_SERVER, color = JellytipPalette.Vanilla.copy(alpha = 0.7f), fontFamily = JellytipFontFamily)
            recap != null && !recap.enough ->
                Text(R.NOT_ENOUGH, color = JellytipPalette.Vanilla.copy(alpha = 0.7f), fontFamily = JellytipFontFamily)
            recap != null ->
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 48.dp), modifier = Modifier.focusGroup()) {
                    items(R.facts(recap), key = { it.label + it.value }) { f -> RecapFactRow(f, viewModel::open) }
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
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(8.dp)
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(shape),
        border = JellytipSurfaceFocus.border(shape),
        colors = recapSurfaceColors(true),
        modifier = modifier,
    ) {
        Text(label, fontFamily = JellytipFontFamily, fontSize = 15.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
    }
}

/** One fact. A line that can open a title is a button (OK opens its page); the others are plain text and never focus stops. */
@Composable
private fun RecapFactRow(
    f: R.Fact,
    onOpen: (R.OpenRef) -> Unit,
) {
    val shape = RoundedCornerShape(8.dp)
    val content: @Composable () -> Unit = {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(f.label, fontFamily = JellytipFontFamily, fontSize = 13.sp, color = JellytipPalette.Vanilla.copy(alpha = 0.6f))
            Text(f.value, fontFamily = JellytipFontFamily, fontSize = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
    val open = f.open
    if (open != null && (open.itemId != null || open.tmdbId != null)) {
        Surface(
            onClick = { onOpen(open) },
            shape = ClickableSurfaceDefaults.shape(shape),
            border = JellytipSurfaceFocus.border(shape),
            colors = recapSurfaceColors(true),
            modifier = Modifier.fillMaxWidth(),
        ) { content() }
    } else {
        Column(Modifier.fillMaxWidth()) { content() }
    }
}
