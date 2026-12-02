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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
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

/** Home: whether the "Tonight" row shows. One request per Home visit; adults only (an unknown rule asks nothing and shows nothing). */
@Composable
fun rememberHomeTonightTimeline(): Boolean {
    val svc = JellytipTonightTimelineService.shared
    val rules by JellytipKids.rulesFlow.collectAsState()
    val user = JellytipApi.shared?.currentUserKey().orEmpty()
    val adult = rules == KidsRules.Adult
    LaunchedEffect(user, adult) {
        if (svc != null && adult && user.isNotEmpty()) svc.visit()
    }
    val flow = remember(svc) { svc?.row ?: MutableStateFlow<Pair<String, R.Timeline>?>(null) }
    val row by flow.collectAsState()
    return R.visible(adult, row?.takeIf { it.first == user }?.second)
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
 */
@Composable
fun JellytipTonightTimelineRow(
    onFocus: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: JellytipTonightTimelineViewModel = hiltViewModel(),
) {
    val svc = JellytipTonightTimelineService.shared
    val user = JellytipApi.shared?.currentUserKey().orEmpty()
    val flow = remember(svc) { svc?.row ?: MutableStateFlow<Pair<String, R.Timeline>?>(null) }
    val row by flow.collectAsState()
    val t = row?.takeIf { it.first == user }?.second ?: return
    val zone = remember { ZoneId.systemDefault() }
    val games = R.games(t)
    val films = R.films(t)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ItemRowTitle(R.HEADING)
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            contentPadding = com.github.damontecres.wholphin.jellytip.jellytipRowPadding(8.dp, 8.dp),
            modifier = modifier.jellytipRowBleed().fillMaxWidth(),
        ) {
            items(games.size, key = { "g$it" }) { i ->
                TimelineChip(R.gameText(games[i], zone), Modifier.onFocusChanged { if (it.isFocused) onFocus() }) { viewModel.openGame() }
            }
            items(films.size, key = { "f$it" }) { i ->
                if (i > 0) {
                    Text(R.OR, fontFamily = JellytipFontFamily, fontSize = 15.sp, color = JellytipPalette.Vanilla.copy(alpha = 0.6f), modifier = Modifier.padding(end = 12.dp))
                }
                TimelineChip(R.filmText(films[i], zone), Modifier.onFocusChanged { if (it.isFocused) onFocus() }) { viewModel.openFilm(films[i].itemId) }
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
