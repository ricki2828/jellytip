package com.github.damontecres.wholphin.jellytip.askchat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.jellytip.JellytipFocus
import com.github.damontecres.wholphin.jellytip.JellytipLayout
import com.github.damontecres.wholphin.jellytip.cards.JellytipTech
import com.github.damontecres.wholphin.jellytip.cards.JellytipTileBadges
import com.github.damontecres.wholphin.jellytip.home.JellytipPalette
import com.github.damontecres.wholphin.jellytip.iptv.IptvVodItem
import com.github.damontecres.wholphin.jellytip.iptv.IptvVodTile
import com.github.damontecres.wholphin.jellytip.jellytipTileBorder
import com.github.damontecres.wholphin.jellytip.jellytipTileScale
import com.github.damontecres.wholphin.jellytip.specials.Caption
import com.github.damontecres.wholphin.jellytip.specials.PosterCard
import com.github.damontecres.wholphin.jellytip.specials.SpecialCard
import com.github.damontecres.wholphin.jellytip.specials.SpecialTokens
import com.github.damontecres.wholphin.ui.theme.JellytipFontFamily
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.ImageType

/**
 * THE one call site for a chat result tile (100 x 150 poster).
 * Phase 1b (spec-1b.md §4.3): renders Library, IPTV, and admin-only Discover cards (OK -> Destination.JellytipDiscover,
 * never one-tap request) with at most ONE badge slot (priority: Get it / Requested > language > IPTV > 4K).
 */
@Composable
internal fun ChatCard(
    placed: AskChat.Placed<BaseItem>,
    onOpenLibrary: (BaseItem) -> Unit,
    onOpenTv: (ChatTitle.Iptv) -> Unit,
    onLongClickLibrary: (BaseItem) -> Unit,
    modifier: Modifier = Modifier,
    onOpenDiscover: (ChatTitle.Discover) -> Unit = {},
    onFocused: (AskChat.Placed<BaseItem>) -> Unit = {},
) {
    val item = placed.item
    val card = placed.card
    val tech = if (item != null) JellytipTech.of(item.id) else emptySet()
    val badge = AskChat.cardBadge(card, tech)
    var tileFocused by remember { mutableStateOf(false) }
    val tileMod =
        modifier.onFocusChanged {
            tileFocused = it.isFocused
            if (it.isFocused) onFocused(placed)
        }
    Box(Modifier.size(SpecialTokens.POSTER_W, SpecialTokens.POSTER_H)) {
        when {
            item != null ->
                if (hasPrimaryPoster(item)) {
                    PosterCard(
                        item,
                        onClick = { onOpenLibrary(item) },
                        onLongClick = { onLongClickLibrary(item) },
                        modifier = tileMod,
                    )
                } else {
                    LibraryPlaceholderTile(
                        item = item,
                        fallbackTitle = (card as? ChatTitle.Library)?.title,
                        onClick = { onOpenLibrary(item) },
                        onLongClick = { onLongClickLibrary(item) },
                        modifier = tileMod,
                    )
                }

            card is ChatTitle.Iptv ->
                IptvVodTile(
                    item = card.toVodItem(),
                    width = SpecialTokens.POSTER_W,
                    height = SpecialTokens.POSTER_H,
                    poster = true,
                    onClick = { onOpenTv(card) },
                    modifier = tileMod,
                )

            card is ChatTitle.Discover ->
                DiscoverPosterTile(
                    card = card,
                    badge = badge,
                    onClick = { onOpenDiscover(card) },
                    modifier = tileMod,
                )
        }
        if (badge != null && card !is ChatTitle.Discover) {
            // Scale overlay around the same tile center as jellytipTileScale so the pill tracks the focused poster corner
            Box(
                Modifier.fillMaxSize().graphicsLayer {
                    val s = if (tileFocused) JellytipFocus.SCALE else 1f
                    scaleX = s
                    scaleY = s
                },
            ) {
                ChatBadgePill(
                    badge = badge,
                    modifier = Modifier.align(Alignment.TopEnd).padding(5.dp),
                )
            }
        }
    }
}

/** True only when [item] carries a Primary poster tag; avoids requesting a 404 image when artwork is absent. */
internal fun hasPrimaryPoster(item: BaseItem): Boolean {
    val d = item.data
    if (!d.imageTags?.get(ImageType.PRIMARY).isNullOrBlank()) return true
    val isChild = item.type == BaseItemKind.SEASON || item.type == BaseItemKind.EPISODE
    return isChild && !d.seriesPrimaryImageTag.isNullOrBlank()
}

/** Library poster fallback when no Primary artwork exists: matches the IPTV/Discover title placeholder treatment. */
@Composable
private fun LibraryPlaceholderTile(
    item: BaseItem,
    fallbackTitle: String?,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val title = item.title?.takeIf { it.isNotBlank() } ?: fallbackTitle.orEmpty()
    SpecialCard(SpecialTokens.POSTER_W, SpecialTokens.POSTER_H, onClick, onLongClick, modifier) {
        Caption(title, alpha = 0.9f, maxLines = 4, modifier = Modifier.align(Alignment.Center).padding(8.dp))
        val userData = item.data.userData
        JellytipTileBadges(
            played = userData?.played == true,
            favorite = item.favorite,
            playPercent = userData?.playedPercentage ?: 0.0,
            cornerText = null,
            titled = true,
        )
    }
}

@Composable
private fun DiscoverPosterTile(
    card: ChatTitle.Discover,
    badge: ChatCardBadge?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(6.dp)
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(containerColor = Color(0xFF141414), focusedContainerColor = Color(0xFF141414)),
        border = jellytipTileBorder(shape),
        scale = jellytipTileScale(SpecialTokens.POSTER_W),
        modifier = modifier.size(SpecialTokens.POSTER_W, SpecialTokens.POSTER_H),
    ) {
        Box(Modifier.fillMaxSize()) {
            var failed by remember(card.posterUrl) { mutableStateOf(false) }
            if (card.posterUrl != null && !failed) {
                AsyncImage(
                    model = card.posterUrl,
                    contentDescription = card.title,
                    contentScale = ContentScale.Crop,
                    onError = { failed = true },
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Box(Modifier.fillMaxSize().padding(8.dp), contentAlignment = Alignment.Center) {
                    Text(
                        card.title,
                        color = JellytipPalette.Vanilla,
                        fontFamily = JellytipFontFamily,
                        fontSize = JellytipLayout.MinText,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (badge != null) {
                ChatBadgePill(
                    badge = badge,
                    modifier = Modifier.align(Alignment.TopEnd).padding(5.dp),
                )
            }
        }
    }
}

/** Single-slot badge pill rendered at top-right of a ChatCard (10-ft legible, >= JellytipLayout.MinText). */
@Composable
internal fun ChatBadgePill(
    badge: ChatCardBadge,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(4.dp)
    val isGetIt = badge.kind == ChatBadgeKind.REQUEST && badge.text == "Get it"
    val bg = if (isGetIt) JellytipPalette.Jelly else Color(0xE0101014)
    val borderMod =
        if (isGetIt) {
            Modifier
        } else {
            Modifier.border(BorderStroke(1.dp, JellytipPalette.Vanilla.copy(alpha = 0.65f)), shape)
        }
    Box(
        modifier =
            modifier
                .testTag("chat-badge")
                .background(bg, shape)
                .then(borderMod)
                .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(
            text = badge.text,
            color = if (isGetIt) Color.White else JellytipPalette.Vanilla,
            fontFamily = JellytipFontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = JellytipLayout.MinText,
            maxLines = 1,
        )
    }
}

/** The IPTV tile's own item type, from a chat result's fields (the /v1/search IPTV entry). */
internal fun ChatTitle.Iptv.toVodItem(): IptvVodItem =
    IptvVodItem(
        id = iptvId,
        kind = if (kind == "film") "movie" else "series",
        tmdbId = tmdbId,
        title = title.orEmpty(),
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
