package com.github.damontecres.wholphin.jellytip.inbox

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.github.damontecres.wholphin.jellytip.JellytipLayout
import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.jellytip.home.JellytipPalette
import com.github.damontecres.wholphin.jellytip.recommend.JellytipRecommendRules as RR
import com.github.damontecres.wholphin.services.NavigationManager
import com.github.damontecres.wholphin.ui.nav.Destination
import com.github.damontecres.wholphin.ui.theme.JellytipFontFamily
import com.github.damontecres.wholphin.ui.tryRequestFocus
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.userLibraryApi
import javax.inject.Inject

@HiltViewModel
class JellytipInboxViewModel
    @Inject
    constructor(
        val inbox: JellytipInboxService,
        private val api: ApiClient,
        val navigationManager: NavigationManager,
        val recommend: com.github.damontecres.wholphin.jellytip.recommend.JellytipRecommendService,
        private val companion: com.github.damontecres.wholphin.jellytip.JellytipApi,
        @dagger.hilt.android.qualifiers.ApplicationContext private val context: android.content.Context,
    ) : ViewModel() {
        var refreshing by mutableStateOf(true)
            private set

        init {
            viewModelScope.launch {
                inbox.current()
                loadRecommendations()
                loadSent()
                inbox.refresh(force = true)
                refreshing = false
            }
        }

        /** Friends' recommendations come from the server (not the local diff): refetched on open, retried with backoff on a failure. */
        private var recJob: kotlinx.coroutines.Job? = null

        /** Five tries, then it stops (a server that is down is not polled once a minute); the line then says OK tries again. */
        var recGaveUp by mutableStateOf(false)
            private set

        fun loadRecommendations() {
            if (recJob?.isActive == true) return
            recGaveUp = false
            recJob =
                viewModelScope.launch {
                    var attempt = 0
                    while (true) {
                        val r = recommend.refreshInbox() ?: return@launch // kids / unknown rules / another person: nothing to do
                        if (r !is RR.InboxLoad.Error) return@launch
                        attempt++
                        if (attempt >= REC_TRIES) {
                            recGaveUp = true
                            return@launch
                        }
                        kotlinx.coroutines.delay(com.github.damontecres.wholphin.jellytip.journeys.JourneysV1.backoffMs(attempt - 1))
                    }
                }
        }

        /** The Sent list: loaded once on open (a failure keeps an older good list; with none, the page shows a retry line). */
        private var sentJob: kotlinx.coroutines.Job? = null

        fun loadSent() {
            if (sentJob?.isActive == true) return // one read at a time
            sentJob = viewModelScope.launch { recommend.refreshOutbox() }
        }

        /** Sent ids whose "Take back" is in flight (a second press does nothing). */
        var sentBusy by mutableStateOf(setOf<String>())
            private set

        fun takeBack(
            s: RR.Sent,
            beforeRemove: () -> Unit,
        ) {
            if (s.id in sentBusy) return
            sentBusy = sentBusy + s.id
            viewModelScope.launch {
                try {
                    if (!recommend.retract(s.id, beforeRemove)) toast(RR.TAKE_BACK_FAILED)
                } finally {
                    sentBusy = sentBusy - s.id
                }
            }
        }

        /** OK on a recommendation: marked read on the server, then its library item or IPTV details opens. */
        private var openingRec = false

        fun openRecommendation(r: RR.Rec) {
            if (openingRec) return // a second OK while the first is still resolving does nothing
            openingRec = true
            viewModelScope.launch {
              try {
                if (!r.read) launch { recommend.act(r.id, "read") }
                when (val t = RR.openTarget(r)) {
                    is RR.OpenTarget.Library -> {
                        val id = runCatching { java.util.UUID.fromString(t.itemId) }.getOrNull()
                        // Only a 404 means "not in your library"; any other failure is "try again" (never cached)
                        var gone = id == null
                        val item =
                            id?.let {
                                try {
                                    BaseItem(api.userLibraryApi.getItem(itemId = it).content)
                                } catch (e: kotlinx.coroutines.CancellationException) {
                                    throw e
                                } catch (e: org.jellyfin.sdk.api.client.exception.InvalidStatusException) {
                                    if (e.status == 404) gone = true
                                    null
                                } catch (e: Exception) {
                                    null
                                }
                            }
                        if (item != null) {
                            navigationManager.navigateTo(item.destination(), "inbox recommendation")
                        } else {
                            toast(if (gone) RR.NOT_AVAILABLE else RR.COULDNT_OPEN)
                        }
                    }
                    RR.OpenTarget.Iptv -> {
                        // The companion's own catalogue (as the inbox's title check): no provider request, no stream
                        val kind = if (r.media == "series") "series" else "movie"
                        val res = runCatching { companion.userCall("v1/iptv/vod?kind=$kind&q=${java.net.URLEncoder.encode(r.title, "UTF-8")}&limit=50") }.getOrNull()
                        val base = companion.companionBase()
                        val hit =
                            res?.takeIf { it.first == 200 }?.let {
                                runCatching {
                                    com.github.damontecres.wholphin.jellytip.iptv.IptvVodParse
                                        .items(org.json.JSONObject(it.second).optJSONArray("items"), base)
                                }.getOrNull()
                            }?.firstOrNull { it.kind == kind && it.tmdbId == r.tmdbId }
                        if (hit != null) {
                            navigationManager.navigateTo(Destination.JellytipIptvDetails(hit.id, hit.title), "inbox recommendation IPTV")
                        } else {
                            toast(RR.COULDNT_OPEN)
                        }
                    }
                    RR.OpenTarget.None -> RR.availabilityText(r.available)?.let { toast(it) }
                }
              } finally {
                openingRec = false
              }
            }
        }

        /** [onDone] runs after the server took the dismiss (the row is gone by then): the page moves focus off the removed row. */
        fun dismissRecommendation(
            r: RR.Rec,
            onDone: () -> Unit = {},
        ) {
            viewModelScope.launch { if (recommend.act(r.id, "dismiss")) onDone() else toast("Couldn't dismiss that. Try again.") }
        }

        private suspend fun toast(text: String) {
            runCatching { com.github.damontecres.wholphin.ui.showToast(context, text) }
        }

        fun open(e: Inbox.Event) {
            when {
                e.link.startsWith("lib:") ->
                    viewModelScope.launch {
                        val id = runCatching { java.util.UUID.fromString(e.link.removePrefix("lib:")) }.getOrNull() ?: return@launch
                        val item = runCatching { BaseItem(api.userLibraryApi.getItem(itemId = id).content) }.getOrNull() ?: return@launch
                        navigationManager.navigateTo(item.destination(), "inbox")
                    }
                e.link.startsWith("iptv:") -> navigationManager.navigateTo(Destination.JellytipIptvDetails(e.link.removePrefix("iptv:"), e.title), "inbox IPTV")
                else -> navigationManager.goToHome()
            }
        }

        private companion object {
            const val REC_TRIES = 5
        }

        override fun onCleared() {
            // Seen once the page closes (the unread marks were shown while it was open)
            inbox.markRead()
        }
    }

/** The inbox: newest first, unread marked; OK opens the title or episode. */
@Composable
fun JellytipInboxPage(
    modifier: Modifier = Modifier,
    viewModel: JellytipInboxViewModel = hiltViewModel(),
) {
    val store by viewModel.inbox.store.collectAsState()
    val now = remember { System.currentTimeMillis() }
    val events = store?.events.orEmpty().filter { now - it.at <= Inbox.EXPIRY_MS }
    // Friends' recommendations (server): only the signed-in person's own answer; an error is never shown as "nothing"
    val recState by viewModel.recommend.inboxFlow.collectAsState()
    val me = com.github.damontecres.wholphin.jellytip.JellytipApi.shared?.currentUserKey().orEmpty()
    val recLoad = recState?.takeIf { it.user == me }?.value
    val recs = (recLoad as? RR.InboxLoad.Ok)?.inbox?.recs.orEmpty()
    val recError = recLoad is RR.InboxLoad.Error
    // An older good list is still shown but the last refresh failed: a quiet retry line, not an empty or hidden list
    val staleUser by viewModel.recommend.staleFlow.collectAsState()
    val recStale = staleUser == me && recLoad is RR.InboxLoad.Ok
    val showLine = recError || recStale
    var lineFocused by remember { mutableStateOf(false) }
    // The line is removed only after focus has moved off it (pressing it must not drop focus when the retry succeeds)
    var lineShown by remember { mutableStateOf(showLine) }
    val first = remember { FocusRequester() }
    // One focus requester per recommendation row (so a dismissed row can hand focus to its neighbour)
    val recFocus = remember { mutableMapOf<String, FocusRequester>() }
    var focusRecId by remember { mutableStateOf<String?>(null) }
    var focusEvents by remember { mutableStateOf(0) }
    // Sent (the person's own recommendations): only their own answer; a failure with no older list says so, it is never "nothing"
    val outState by viewModel.recommend.outboxFlow.collectAsState()
    val outLoad = outState?.takeIf { it.user == me }?.value
    val sent = (outLoad as? RR.OutboxLoad.Ok)?.sent.orEmpty()
    val sentError = outLoad is RR.OutboxLoad.Error
    val sentFocus = remember { mutableMapOf<String, FocusRequester>() }
    val sentLineReq = remember { FocusRequester() }
    var sentLineFocused by remember { mutableStateOf(false) }
    var sentLineShown by remember { mutableStateOf(sentError) }
    LaunchedEffect(sentError, sentLineFocused) {
        if (!sentError && sentLineFocused) {
            (sent.firstOrNull()?.let { sentFocus[it.id] } ?: recs.firstOrNull()?.let { recFocus[it.id] } ?: first).tryRequestFocus()
            withFrameNanos { }
        }
        sentLineShown = sentError
    }
    LaunchedEffect(events.isNotEmpty(), recs.isNotEmpty(), sent.isNotEmpty()) {
        if (events.isNotEmpty() || recs.isNotEmpty() || sent.isNotEmpty()) {
            withFrameNanos { }
            (recs.firstOrNull()?.let { recFocus[it.id] } ?: (if (events.isNotEmpty()) first else sent.firstOrNull()?.let { sentFocus[it.id] } ?: first)).tryRequestFocus()
        }
    }
    LaunchedEffect(focusRecId, focusEvents) {
        if (focusRecId != null || focusEvents > 0) {
            withFrameNanos { }
            (focusRecId?.let { recFocus[it] } ?: first).tryRequestFocus()
        }
    }
    LaunchedEffect(showLine, lineFocused) {
        if (!showLine && lineFocused) {
            (recs.firstOrNull()?.let { recFocus[it.id] } ?: first).tryRequestFocus()
            withFrameNanos { }
        }
        lineShown = showLine
    }
    Column(verticalArrangement = Arrangement.spacedBy(JellytipLayout.TitleGap), modifier = modifier.fillMaxSize().padding(start = JellytipLayout.PageStart, top = JellytipLayout.PageTop, end = JellytipLayout.PageEnd)) {
        Text("Inbox", color = JellytipPalette.Vanilla, fontFamily = JellytipFontFamily, fontWeight = FontWeight.Medium, fontSize = com.github.damontecres.wholphin.jellytip.JellytipLayout.PageTitle)
        if (lineShown) {
            // Pressing the line tries again (after five failed tries it has stopped)
            Surface(
                onClick = { viewModel.loadRecommendations() },
                modifier = Modifier.onFocusChanged { lineFocused = it.isFocused },
                shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(8.dp)),
                border = com.github.damontecres.wholphin.jellytip.JellytipSurfaceFocus.border(RoundedCornerShape(8.dp)),
                colors =
                    ClickableSurfaceDefaults.colors(
                        containerColor = Color.Transparent,
                        focusedContainerColor = com.github.damontecres.wholphin.jellytip.JellytipSurfaceFocus.Pastel,
                        contentColor = JellytipPalette.Vanilla.copy(alpha = 0.6f),
                        focusedContentColor = com.github.damontecres.wholphin.jellytip.JellytipSurfaceFocus.Ink,
                    ),
            ) {
                Text(
                    when {
                        !recError -> RR.REFRESH_FAILED
                        viewModel.recGaveUp -> "Couldn't check recommendations from friends. Press OK to try again."
                        else -> "Couldn't check recommendations from friends. Trying again\u2026"
                    },
                    fontFamily = JellytipFontFamily,
                    fontSize = 14.sp,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }
        when {
            events.isEmpty() && recs.isEmpty() && sent.isEmpty() && !sentError && viewModel.refreshing -> Text("Looking for anything new…", color = JellytipPalette.Vanilla.copy(alpha = 0.6f), fontFamily = JellytipFontFamily)
            events.isEmpty() && recs.isEmpty() && sent.isEmpty() && !sentError && recError -> Unit // the line above says what happened; "nothing new" would be untrue
            events.isEmpty() && recs.isEmpty() && sent.isEmpty() && !sentError ->
                Text(
                    "Nothing new yet. New episodes of your favourite and in-progress shows, and titles you asked for, show up here.",
                    color = JellytipPalette.Vanilla.copy(alpha = 0.6f),
                    fontFamily = JellytipFontFamily,
                )
            else ->
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 48.dp), modifier = Modifier.focusGroup()) {
                    itemsIndexed(recs, key = { _, r -> "rec:" + r.id }) { i, r ->
                        com.github.damontecres.wholphin.jellytip.recommend.JellytipRecommendRow(
                            rec = r,
                            onOpen = { viewModel.openRecommendation(r) },
                            onDismiss = {
                                // focus goes to the next row, else the one before, else the first event (never to the drawer)
                                val nextId = recs.getOrNull(i + 1)?.id ?: recs.getOrNull(i - 1)?.id
                                viewModel.dismissRecommendation(r) {
                                    if (nextId != null) focusRecId = nextId else focusEvents++
                                }
                            },
                            modifier = Modifier.focusRequester(recFocus.getOrPut(r.id) { FocusRequester() }),
                        )
                    }
                    itemsIndexed(events, key = { _, e -> e.id }) { i, e ->
                        Surface(
                            onClick = { viewModel.open(e) },
                            shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(8.dp)),
                            border = com.github.damontecres.wholphin.jellytip.JellytipSurfaceFocus.border(RoundedCornerShape(8.dp)),
                            scale = ClickableSurfaceDefaults.scale(focusedScale = 1.01f),
                            colors =
                                ClickableSurfaceDefaults.colors(
                                    containerColor = Color.White.copy(alpha = if (e.read) 0.04f else 0.09f),
                                    focusedContainerColor = com.github.damontecres.wholphin.jellytip.JellytipSurfaceFocus.Pastel,
                                    contentColor = JellytipPalette.Vanilla,
                                    focusedContentColor = com.github.damontecres.wholphin.jellytip.JellytipSurfaceFocus.Ink,
                                    pressedContainerColor = com.github.damontecres.wholphin.jellytip.JellytipSurfaceFocus.Pastel,
                                    pressedContentColor = com.github.damontecres.wholphin.jellytip.JellytipSurfaceFocus.Ink,
                                ),
                            modifier = Modifier.fillMaxWidth().let { if (i == 0 && recs.isEmpty()) it.focusRequester(first) else it },
                        ) {
                            Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text((if (!e.read) "● " else "") + Inbox.text(e), fontFamily = JellytipFontFamily, fontSize = 16.sp)
                                Text(ago(e.at, now), fontFamily = JellytipFontFamily, fontSize = 12.sp)
                            }
                        }
                    }
                    if (sent.isNotEmpty() || sentLineShown) {
                        item(key = "sent-head") {
                            if (sentLineShown) {
                                Surface(
                                    onClick = { viewModel.loadSent() },
                                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(8.dp)),
                                    border = com.github.damontecres.wholphin.jellytip.JellytipSurfaceFocus.border(RoundedCornerShape(8.dp)),
                                    colors =
                                        ClickableSurfaceDefaults.colors(
                                            containerColor = Color.Transparent,
                                            focusedContainerColor = com.github.damontecres.wholphin.jellytip.JellytipSurfaceFocus.Pastel,
                                            contentColor = JellytipPalette.Vanilla.copy(alpha = 0.6f),
                                            focusedContentColor = com.github.damontecres.wholphin.jellytip.JellytipSurfaceFocus.Ink,
                                        ),
                                    modifier = Modifier.focusRequester(sentLineReq).onFocusChanged { sentLineFocused = it.isFocused },
                                ) {
                                    Text(RR.SENT_LOAD_FAILED, fontFamily = JellytipFontFamily, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                                }
                            } else {
                                Text(RR.SENT_HEADING, color = JellytipPalette.Vanilla.copy(alpha = 0.7f), fontFamily = JellytipFontFamily, fontSize = 15.sp, modifier = Modifier.padding(top = 8.dp))
                            }
                        }
                    }
                    itemsIndexed(sent, key = { _, r -> "sent:" + r.id }) { i, r ->
                        com.github.damontecres.wholphin.jellytip.recommend.JellytipSentRow(
                            sent = r,
                            busy = r.id in viewModel.sentBusy,
                            onTakeBack = {
                                // focus goes to the next sent row, else the one before, else the first recommendation / event, BEFORE the row leaves
                                val target = sent.getOrNull(i + 1)?.id?.let { sentFocus[it] } ?: sent.getOrNull(i - 1)?.id?.let { sentFocus[it] }
                                viewModel.takeBack(r) {
                                    // the next Sent row, else the one before, else the first recommendation / event, else the Sent line: the first that takes focus
                                    val ok = target?.tryRequestFocus() == true ||
                                        recs.firstOrNull()?.let { recFocus[it.id] }?.tryRequestFocus() == true ||
                                        first.tryRequestFocus() ||
                                        sentLineReq.tryRequestFocus()
                                    if (!ok) focusEvents++ // last resort: the focus effect above retries the first row after the removal
                                }
                            },
                            modifier = Modifier.focusRequester(sentFocus.getOrPut(r.id) { FocusRequester() }),
                        )
                    }
                }
        }
    }
}

private fun ago(
    at: Long,
    now: Long,
): String {
    val m = (now - at) / 60_000
    return when {
        m < 60 -> "${maxOf(1, m)} min ago"
        m < 24 * 60 -> "${m / 60} h ago"
        else -> "${m / (24 * 60)} days ago"
    }
}
