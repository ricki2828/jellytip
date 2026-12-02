package com.github.damontecres.wholphin.jellytip.tonighttl

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.github.damontecres.wholphin.ui.tryRequestFocus
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.github.damontecres.wholphin.jellytip.JellytipApi
import com.github.damontecres.wholphin.jellytip.JellytipSurfaceFocus
import com.github.damontecres.wholphin.jellytip.home.JellytipPalette
import com.github.damontecres.wholphin.jellytip.jellytipRowBleed
import com.github.damontecres.wholphin.jellytip.kids.JellytipKids
import com.github.damontecres.wholphin.jellytip.kids.KidsRules
import com.github.damontecres.wholphin.jellytip.tonighttl.JellytipTonightTimelineRules as R
import com.github.damontecres.wholphin.services.NavigationManager
import com.github.damontecres.wholphin.ui.cards.ItemRowTitle
import com.github.damontecres.wholphin.ui.nav.Destination
import com.github.damontecres.wholphin.ui.theme.JellytipFontFamily
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.serializer.toUUID
import java.time.ZoneId
import javax.inject.Inject

/**
 * Home: whether the "Tonight" row shows. Adults only (an unknown rule asks nothing and shows nothing). One request per return
 * to Home, and none while the last answer is under 10 minutes old. The ONE timer sleeps until the next chip ends or a game
 * starts (no polling); a chip past its end is never shown (R.live), even when a refresh failed.
 */
@Composable
fun rememberHomeTonightTimeline(): Boolean {
    val svc = JellytipTonightTimelineService.shared
    val rules by JellytipKids.rulesFlow.collectAsState()
    val user = JellytipApi.shared?.currentUserKey().orEmpty()
    val adult = rules == KidsRules.Adult
    // Every return to Home (copied from JellytipHome.kt:219)
    var resumes by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        resumes++
        onPauseOrDispose { }
    }
    LaunchedEffect(user, adult, resumes) {
        if (svc != null && adult && user.isNotEmpty()) {
            svc.touch()
            svc.visit()
        }
    }
    val heldFlow = remember(svc) { svc?.row ?: MutableStateFlow<JellytipTonightTimelineService.Held?>(null) }
    val tickFlow = remember(svc) { svc?.tick ?: MutableStateFlow(0L) }
    val held by heldFlow.collectAsState()
    val tick by tickFlow.collectAsState()
    val t = held?.takeIf { it.user == user }?.timeline
    // The single timer: until the next change, capped; it moves the tick, which re-keys this effect for the next one
    LaunchedEffect(t, tick) {
        val wait = t?.let { R.nextChangeMs(it, System.currentTimeMillis()) } ?: return@LaunchedEffect
        delay(wait)
        svc?.touch()
    }
    return R.visible(adult, t, tick)
}

@HiltViewModel
class JellytipTonightTimelineViewModel
    @Inject
    constructor(
        val navigationManager: NavigationManager,
    ) : ViewModel() {
        /** A game: the Game Centre, the page the other upcoming-sport entries open (JellytipReminders.kt:254). Never a player. */
        fun openGame() {
            navigationManager.navigateToChecked(Destination.JellytipUpcomingSport, "tonight timeline game")
        }

        /** A film: its details page (navigate only; nothing plays). */
        fun openFilm(itemId: String) {
            val id = runCatching { itemId.toUUID() }.getOrNull() ?: return
            navigationManager.navigateToChecked(Destination.MediaItem(itemId = id, type = BaseItemKind.MOVIE), "tonight timeline film")
        }
    }

/**
 * "Tonight": the game chip(s), then "Then: <film> ..." for each alternative with "or" between. Own Home entry (its own LazyRow
 * of chips); it does not use the Pick-for-tonight page's layout (JellytipTonight.kt), so the clipped-third-card bug there is not touched.
 *
 * Focus rules: Back returns to the chip that was pressed (focusRestorer, the pressed key survives a recreated Home); a chip about
 * to expire while focused first hands focus to the nearest chip that stays; if none stays the row waits (it is shown unchanged)
 * until focus leaves. A focused chip is never removed without first moving focus.
 */
@Composable
fun JellytipTonightTimelineRow(
    onFocus: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: JellytipTonightTimelineViewModel = hiltViewModel(),
) {
    val svc = JellytipTonightTimelineService.shared
    val user = JellytipApi.shared?.currentUserKey().orEmpty()
    val heldFlow = remember(svc) { svc?.row ?: MutableStateFlow<JellytipTonightTimelineService.Held?>(null) }
    val tickFlow = remember(svc) { svc?.tick ?: MutableStateFlow(0L) }
    val held by heldFlow.collectAsState()
    val tick by tickFlow.collectAsState()
    val cand = held?.takeIf { it.user == user }?.timeline
    val requesters = remember { mutableMapOf<String, FocusRequester>() }
    fun requesterFor(key: String) = requesters.getOrPut(key) { FocusRequester() }
    var focusedKey by remember { mutableStateOf<String?>(null) }
    var lastChip by rememberSaveable { mutableStateOf<String?>(null) }
    // What is drawn now: it only changes in step with focus (see the effect below)
    var shown by remember { mutableStateOf(cand) }
    var shownNow by remember { mutableLongStateOf(tick) }
    var shownUser by remember { mutableStateOf(user) }
    val focusManager = LocalFocusManager.current
    LaunchedEffect(cand, tick, focusedKey, user) {
        // Another person: the old row goes at once, whatever has focus (privacy before focus)
        if (shownUser != user) {
            shown = null
            shownUser = user
            return@LaunchedEffect
        }
        val newKeys = cand?.let { R.live(it, tick).slots.map(R::chipKey) }.orEmpty()
        val fk = focusedKey
        if (fk != null && fk !in newKeys) {
            val oldKeys = shown?.let { R.live(it, shownNow).slots.map(R::chipKey) }.orEmpty()
            val next = R.neighbour(oldKeys, fk, newKeys)
            if (next != null) {
                requesters[next]?.tryRequestFocus()
            } else {
                // Nothing stays (expired / emptied): focus goes up to the row above first (as PlaylistDetails.kt:487); an expired row is never kept for focus
                focusManager.moveFocus(FocusDirection.Up)
            }
            withFrameNanos { }
        }
        shown = cand
        shownNow = tick
    }
    val t = shown?.let { R.live(it, shownNow) } ?: return
    if (t.slots.isEmpty()) return
    val zone = remember { ZoneId.systemDefault() }
    val games = R.games(t)
    val films = R.films(t)
    val firstKey = (games.firstOrNull() ?: films.firstOrNull())?.let(R::chipKey)
    val restoreKey = lastChip?.takeIf { k -> t.slots.any { R.chipKey(it) == k } } ?: firstKey
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ItemRowTitle(R.HEADING)
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            contentPadding = com.github.damontecres.wholphin.jellytip.jellytipRowPadding(8.dp, 8.dp),
            modifier = modifier.jellytipRowBleed().fillMaxWidth().let { m -> if (restoreKey != null) m.focusRestorer(requesterFor(restoreKey)) else m },
        ) {
            items(games.size, key = { R.chipKey(games[it]) }) { i ->
                val key = R.chipKey(games[i])
                TimelineChip(
                    R.gameText(games[i], zone, shownNow),
                    Modifier
                        .focusRequester(requesterFor(key))
                        .onFocusChanged {
                            if (it.isFocused) {
                                focusedKey = key
                                lastChip = key
                                onFocus()
                            } else if (focusedKey == key) {
                                focusedKey = null
                            }
                        },
                ) { viewModel.openGame() }
            }
            items(films.size, key = { R.chipKey(films[it]) }) { i ->
                val key = R.chipKey(films[i])
                // "or" and the chip are ONE item (a Row), so they sit side by side instead of drawing over each other
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (i > 0) Text(R.OR, fontFamily = JellytipFontFamily, fontSize = 15.sp, color = JellytipPalette.Vanilla.copy(alpha = 0.6f))
                    TimelineChip(
                        R.filmText(films[i], zone),
                        Modifier
                            .focusRequester(requesterFor(key))
                            .onFocusChanged {
                                if (it.isFocused) {
                                    focusedKey = key
                                    lastChip = key
                                    onFocus()
                                } else if (focusedKey == key) {
                                    focusedKey = null
                                }
                            },
                    ) { viewModel.openFilm(films[i].itemId) }
                }
            }
        }
    }
}

@Composable
private fun TimelineChip(
    text: String,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(10.dp)
    Surface(
        onClick = onClick,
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
        modifier = modifier.widthIn(max = 560.dp).height(64.dp),
    ) {
        Text(
            text,
            fontFamily = JellytipFontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 16.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
        )
    }
}
