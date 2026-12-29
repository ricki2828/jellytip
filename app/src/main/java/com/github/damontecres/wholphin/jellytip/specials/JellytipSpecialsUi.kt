package com.github.damontecres.wholphin.jellytip.specials

import com.github.damontecres.wholphin.jellytip.cards.JellytipTitleOpen
import com.github.damontecres.wholphin.jellytip.cards.JellytipTileBadges
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.media3.common.VideoSize
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.media3.common.Player
import androidx.media3.ui.compose.PlayerSurface
import androidx.media3.ui.compose.SURFACE_TYPE_TEXTURE_VIEW
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.jellytip.JellytipFocus
import com.github.damontecres.wholphin.jellytip.JellytipSettings
import com.github.damontecres.wholphin.jellytip.cache.focalAlignment
import com.github.damontecres.wholphin.jellytip.cards.JellytipTitledImage
import com.github.damontecres.wholphin.jellytip.debug.JellytipTrace
import com.github.damontecres.wholphin.jellytip.discover.DiscoverTitle
import com.github.damontecres.wholphin.jellytip.home.JellytipHomeTokens
import com.github.damontecres.wholphin.jellytip.home.JellytipHomeViewModel
import com.github.damontecres.wholphin.jellytip.home.JellytipPalette
import com.github.damontecres.wholphin.jellytip.home.JellytipTrailerControl
import com.github.damontecres.wholphin.jellytip.home.TrailerOk
import com.github.damontecres.wholphin.jellytip.jellytipSiblingDim
import com.github.damontecres.wholphin.jellytip.rememberIsJellytipAdmin
import com.github.damontecres.wholphin.jellytip.rememberJellytipSizes
import com.github.damontecres.wholphin.ui.LocalImageUrlService
import com.github.damontecres.wholphin.ui.cards.ItemRow
import com.github.damontecres.wholphin.ui.components.rememberLogoUrl
import com.github.damontecres.wholphin.ui.nav.Destination
import com.github.damontecres.wholphin.ui.theme.JellytipFontFamily
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.ImageType
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

/**
 * "Play both" hand-off from a Double Feature half to that film's details page: it adds "Play both" (this film, then the
 * other) and "Double feature with <other>". Set when a half is opened, cleared when Home opens anything else.
 */
object JellytipDoubleBill {
    /** One half of a double feature: a library film or an IPTV film. */
    sealed interface Half {
        val title: String
    }

    data class LibHalf(
        val id: UUID,
        override val title: String,
    ) : Half

    data class IptvHalf(
        val item: com.github.damontecres.wholphin.jellytip.iptv.IptvVodItem,
    ) : Half {
        override val title get() = item.title
    }

    data class Bill(
        val first: Half,
        val second: Half,
    )

    @Volatile
    var pair: Bill? = null

    /**
     * "Play both" with an IPTV half (the library-only case queues in the player instead): when [after] finishes
     * playing, [next] starts. Consumed once; ignored for any other title.
     */
    data class Then(
        val after: Half,
        val next: Half,
    )

    @Volatile
    var then: Then? = null

    private fun Half.isLib(id: UUID) = this is LibHalf && this.id == id

    private fun Half.isIptv(vodId: String) = this is IptvHalf && item.id == vodId

    /** The other film, when [first] was opened from a double feature and the other is in the library. */
    fun nextAfter(first: UUID): UUID? = (pair?.takeIf { it.first.isLib(first) }?.second as? LibHalf)?.id

    /** Title of the other film, when [first] was opened from a double feature. */
    fun partnerTitle(first: UUID): String? = pair?.takeIf { it.first.isLib(first) }?.second?.title

    /** The other half (library or IPTV) when library film [first] was opened from a double feature. */
    fun partnerAfterLib(first: UUID): Half? = pair?.takeIf { it.first.isLib(first) }?.second

    /** The other half when IPTV film [vodId] was opened from a double feature. */
    fun partnerAfterIptv(vodId: String): Half? = pair?.takeIf { it.first.isIptv(vodId) }?.second

    fun takeThenAfterLib(id: UUID): Half? = then?.takeIf { it.after.isLib(id) }?.next?.also { then = null }

    fun takeThenAfterIptv(vodId: String): Half? = then?.takeIf { it.after.isIptv(vodId) }?.next?.also { then = null }

    /** The second film while [first] plays, not taken. */
    fun secondAfterLib(first: UUID): Half? = then?.takeIf { it.after.isLib(first) }?.next

    fun secondAfterIptv(vodId: String): Half? = then?.takeIf { it.after.isIptv(vodId) }?.next

    /** An IPTV film's saved place, and when it was asked for. */
    private data class Ready(
        val vodId: String,
        val ms: Long,
        val askedAt: Long,
    )

    @Volatile
    private var ready: Ready? = null

    /** Replaced in tests. */
    internal var clock: () -> Long = { android.os.SystemClock.elapsedRealtime() }

    const val READ_WHEN_LEFT_MS = 60_000L
    const val READ_EVERY_MS = 15_000L

    /** An older answer is not used: he may have moved his place on another screen since. */
    const val READY_FOR_MS = 20_000L

    /**
     * Runs on the first film's page: in its last minute the IPTV half's saved place is read, and again every 15 s, so the second
     * film starts without a wait and at the newest place. Forgotten when the page goes.
     *
     * @param leftMs what is left of the first film; null = not playing or not known (the place is then asked for at the end)
     */
    suspend fun keepPlaceReady(
        second: () -> Half?,
        leftMs: () -> Long?,
    ) {
        try {
            while (true) {
                val id = (second() as? IptvHalf)?.item?.id
                val left = leftMs()
                if (id != null && left != null && left <= READ_WHEN_LEFT_MS) {
                    val at = clock()
                    com.github.damontecres.wholphin.jellytip.iptv.IptvFilmStart
                        .placeOf(id)
                        ?.let { ready = Ready(id, it.ms, at) }
                }
                kotlinx.coroutines.delay(READ_EVERY_MS)
            }
        } finally {
            ready = null
        }
    }

    /**
     * The first film ended: leave its player, then start [next]. An IPTV half starts at its saved place (the player saves its
     * position over it): the one read just now ([keepPlaceReady]), else it is asked for from the page under the player, and
     * nothing starts if the person moves on from there meanwhile. When it can't be read the film's page opens instead.
     */
    fun startSecond(
        next: Half,
        nav: com.github.damontecres.wholphin.services.NavigationManager,
        reason: String,
    ) {
        // Taken before the page goes, which forgets it
        val known = ready?.takeIf { next.isIptv(it.vodId) && clock() - it.askedAt <= READY_FOR_MS }
        com.github.damontecres.wholphin.jellytip.sleep.JellytipSleepTimer
            .handOver()
        nav.goBack()
        when (next) {
            is LibHalf ->
                nav.navigateTo(
                    com.github.damontecres.wholphin.ui.nav.Destination
                        .Playback(next.id, 0L, placeOf = org.jellyfin.sdk.model.api.BaseItemKind.MOVIE),
                    reason,
                )

            is IptvHalf ->
                if (known != null) {
                    com.github.damontecres.wholphin.jellytip.debug.JellytipNavGate
                        .markOk()
                    nav.navigateTo(
                        com.github.damontecres.wholphin.ui.nav.Destination
                            .JellytipIptvPlay(title = next.item.title, vodId = next.item.id, resumeMs = known.ms),
                        reason,
                    )
                } else {
                    com.github.damontecres.wholphin.jellytip.iptv.IptvFilmStart
                        .play(next.item.title, next.item.id, go = { nav.navigateTo(it, reason) })
                }
        }
    }
}

/** Sizes in dp; every special fits the ~230 dp the home leaves below the hero text. Shared with the image prefetcher. */
internal object SpecialTokens {
    val POSTER_H = 150.dp
    val POSTER_W = 100.dp
    val WIDE_H = JellytipHomeTokens.LANDSCAPE_CARD_HEIGHT_DP.dp
    val WIDE_W = (JellytipHomeTokens.LANDSCAPE_CARD_HEIGHT_DP * 16 / 9).dp
    /** Trailer Break band height (panel = this minus the inset): fits under the hero text with the row spacing. */
    val BAND_H = 176.dp
    val FEATURE_H = 170.dp
    val FEATURE_W = 480.dp
    val VIDEO_H = 150.dp
    val VIDEO_W = 267.dp
    val PORTRAIT_W = 120.dp
    val PAIR_H = 96.dp
    val PAIR_W = 171.dp
    val QUOTE_W = 300.dp
    val SPACING = JellytipHomeTokens.LANDSCAPE_CARD_SPACING_DP.dp
    const val VIDEO_DELAY_MS = 1_500L
    const val NUMERAL_PX = 250
    const val FADED_ALPHA = 0.35f
    const val NOT_YET_ALPHA = 0.55f
}

/**
 * One special as a home row. [focusModifier] carries the page's focus group + requester (like a normal row);
 * [onFocusItem] tells the page which film the hero should show and whether the hero's text block should show it too
 * (false for tiles that carry their own title, e.g. Trailer Break, Tonight's Pick, the Closet video).
 */
@Composable
fun JellytipSpecialRow(
    special: JellytipSpecial,
    page: JellytipSpecialsPage,
    onFocusItem: (item: BaseItem?, showHeader: Boolean) -> Unit,
    focusModifier: Modifier,
    modifier: Modifier = Modifier,
    viewModel: JellytipHomeViewModel = hiltViewModel(),
) {
    val actions =
        remember(viewModel) {
            SpecialActions(
                open = { item ->
                    // Free the hero player/decoder before the details page starts
                    JellytipTrailerControl.stop()
                    JellytipDoubleBill.pair = null
                    JellytipDoubleBill.then = null
                    viewModel.navigationManager.navigateTo(item.destination(), "special OK")
                },
                navigate = { destination ->
                    JellytipTrailerControl.stop()
                    viewModel.navigationManager.navigateTo(destination, "special OK")
                },
            )
        }
    val items = page.items
    Box(modifier = modifier.fillMaxWidth()) {
        when (special) {
            is JellytipSpecial.TrailerBreak -> TrailerBreakRow(special, items, onFocusItem, focusModifier, actions, viewModel)
            is JellytipSpecial.PersonSpotlight -> PersonSpotlightRow(special, items, onFocusItem, focusModifier, actions)
            is JellytipSpecial.TonightsPick -> TonightsPickRow(special, items, onFocusItem, focusModifier, actions, viewModel)
            is JellytipSpecial.Top10 -> Top10Row(special, items, onFocusItem, focusModifier, actions)
            is JellytipSpecial.DoubleFeature -> DoubleFeatureRow(special, items, onFocusItem, focusModifier, actions)
            is JellytipSpecial.BecauseLoved -> BecauseLovedRow(special, items, onFocusItem, focusModifier, actions)
            is JellytipSpecial.AroundHouse -> AroundHouseRow(special, items, onFocusItem, focusModifier, actions)
            is JellytipSpecial.ClosetPicks -> ClosetPicksRow(special, items, onFocusItem, focusModifier, actions, viewModel)
        }
    }
}

private class SpecialActions(
    val open: (BaseItem) -> Unit,
    val navigate: (Destination) -> Unit,
) {
    /** OK on a film tile opens it. */
    fun click(item: BaseItem) = open(item)
}

// ---------------------------------------------------------------------------------------------------------------------
// Trailer Break: full-width band, muted trailer on focus in the band (the one home player), OK = sound, OK again = details

@Composable
private fun TrailerBreakRow(
    special: JellytipSpecial.TrailerBreak,
    items: Map<UUID, BaseItem>,
    onFocusItem: (BaseItem?, Boolean) -> Unit,
    focusModifier: Modifier,
    actions: SpecialActions,
    viewModel: JellytipHomeViewModel,
) {
    val item = items[special.itemId] ?: return
    val owner = special.id
    val settings by viewModel.settings.collectAsState(JellytipSettings())
    var active by remember { mutableStateOf(false) }
    val resolve: suspend () -> String? = {
        special.trailerItemId?.let { viewModel.specials.trailerStreamUrl(it) } ?: viewModel.localTrailer(item)?.first
    }
    // By itself (focus) it opens past the rating card and stops before the end cards; OK starts it whole, from 0:00
    SpecialVideoDriver(owner, active, settings.trailerAutoplay, item.id, resolve, trailerWindow = { viewModel.trailerWindow(item) ?: (null to null) })
    val scope = rememberCoroutineScope()
    // Never the hero's image: the hero shows heroIndex for this film, so the panel takes the next-best still
    val pick = rememberDistinctStill(item)
    val heroItem = if (hasDistinctStill(item)) item else null
    val meta =
        remember(item.id) {
            listOfNotNull(
                item.data.productionYear?.toString(),
                item.data.officialRating?.takeIf { it.isNotBlank() },
                item.data.runTimeTicks?.let { ticks -> (ticks / 600_000_000L).toInt().takeIf { it > 0 }?.let { runtime(it) } },
                item.data.genres?.take(3)?.takeIf { it.isNotEmpty() }?.joinToString(", "),
            ).joinToString("  \u00B7  ")
        }
    // Focus preview: muted (unless the sound settings are on). OK = the trailer with sound (Ricki 22-Nov); OK again with
    // sound on = details; long press = details. No trailer to be found = details.
    val onOk: () -> Unit = {
        when (JellytipTrailerControl.specialOk(owner)) {
            TrailerOk.SOUND_ON -> {}
            TrailerOk.OPEN_DETAILS -> actions.open(item)
            TrailerOk.START_WITH_SOUND ->
                scope.launch {
                    val url = resolve()
                    if (url == null) {
                        actions.open(item)
                    } else if (JellytipTrailerControl.focusedSpecial == owner) {
                        // Still on the tile (focus may have moved while the link was fetched)
                        JellytipTrailerControl.startSpecial(owner, url, sound = true, itemId = item.id)
                    }
                }
        }
    }
    // As on the web: one framed near-black band, no row title above (the kicker is the title), info on the left and
    // a fixed 16:9 panel on the right (the still until the trailer has a picture, then the trailer, letterboxed).
    // Height fits under the hero text with the row spacing, so nothing is cut at the bottom of the screen.
    TrailerBreakBand(
        item = item,
        kicker = special.title,
        reason = special.reason,
        meta = meta,
        overview = item.data.overview,
        owner = owner,
        pick = pick,
        onOk = onOk,
        onLongClick = { actions.open(item) },
        onTileFocused = { onFocusItem(heroItem, false) },
        modifier = focusModifier.onFocusChanged { active = it.hasFocus },
    )
}

/** The Trailer Break band itself (extract-only split of [TrailerBreakRow], audit3 shots: plain values, no view model). */
@Composable
internal fun TrailerBreakBand(
    item: BaseItem,
    kicker: String,
    reason: String,
    meta: String,
    owner: String,
    pick: com.github.damontecres.wholphin.jellytip.cache.ImagePick,
    onOk: () -> Unit,
    onLongClick: () -> Unit,
    onTileFocused: () -> Unit,
    modifier: Modifier = Modifier,
    overview: String? = null,
) {
    val sizes = rememberJellytipSizes()
    val panelHeight = SpecialTokens.BAND_H - BAND_INSET * 2
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier =
            modifier
                // (start on the row line: the same 8 dp inset as a row title, not the 10 dp tile gap)
                .padding(start = com.github.damontecres.wholphin.jellytip.JellytipLayout.RowInset, end = com.github.damontecres.wholphin.jellytip.JellytipLayout.PageEnd)
                .fillMaxWidth()
                .height(SpecialTokens.BAND_H)
                .testTag("trailer-break-band")
                .background(BAND_BG, RoundedCornerShape(8.dp))
                .border(1.dp, Color.White.copy(alpha = 0.06f), RoundedCornerShape(8.dp))
                .padding(BAND_INSET),
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(5.dp),
            modifier = Modifier.weight(1f).padding(start = sizes.px(20), end = sizes.px(40)),
        ) {
            Kicker(kicker.ifBlank { "Trailer break" })
            // Title area: 200-420 dp wide (a logo up to 260 dp), where it was only as wide as the title itself (~170 dp)
            Box(Modifier.testTag("trailer-break-title").widthIn(min = 200.dp, max = 420.dp)) {
                LogoOrTitle(item, maxWidthPx = 520, maxHeightPx = 100)
            }
            if (reason.isNotBlank()) Caption(reason, alpha = 0.9f, px = com.github.damontecres.wholphin.jellytip.JellytipLayout.MIN_TEXT_PX)
            if (meta.isNotBlank()) Caption(meta, alpha = 0.65f)
            if (!overview.isNullOrBlank()) {
                Caption(overview.trim(), alpha = 0.75f, px = com.github.damontecres.wholphin.jellytip.JellytipLayout.MIN_TEXT_PX, maxLines = 3, modifier = Modifier.widthIn(max = 420.dp).weight(1f, fill = false))  // (takes what height is left: never past the panel)
            }
        }
        SpecialCard(
            width = panelHeight * 16f / 9f,
            height = panelHeight,
            onClick = onOk,
            onLongClick = onLongClick,
            modifier = Modifier.onFocusChanged { if (it.isFocused) onTileFocused() },
            corner = 6.dp,
            focusScale = LARGE_CARD_SCALE,
        ) {
            Box(Modifier.fillMaxSize().background(Color.Black))
            // The panel is 16:9, so cropping the still to it is fine
            if (pick.url != null) {
                AsyncImage(
                    model = pick.url,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    alignment = focalAlignment(pick.focal),
                    modifier = Modifier.fillMaxSize(),
                )
            }
            SpecialVideoSurface(owner, Modifier.fillMaxSize())
        }
    }
}

private val BAND_BG = Color(0xFF0E0E0E)
private val BAND_INSET = 12.dp

// ---------------------------------------------------------------------------------------------------------------------
// Person spotlight: portrait tile (opens the person page = filmography) + their films as 2:3 posters

private sealed interface PersonEntry {
    data object Portrait : PersonEntry

    data class Film(
        val item: BaseItem,
    ) : PersonEntry

    /** On IPTV, not in the library (after the library films; the tile carries the IPTV cue). */
    data class Vod(
        val item: com.github.damontecres.wholphin.jellytip.iptv.IptvVodItem,
    ) : PersonEntry
}

@Composable
private fun PersonSpotlightRow(
    special: JellytipSpecial.PersonSpotlight,
    items: Map<UUID, BaseItem>,
    onFocusItem: (BaseItem?, Boolean) -> Unit,
    focusModifier: Modifier,
    actions: SpecialActions,
) {
    val entries =
        remember(special, items) {
            listOf(PersonEntry.Portrait) + special.films.mapNotNull { items[it] }.map { PersonEntry.Film(it) } + special.iptvItems.map { PersonEntry.Vod(it) }
        }
    val sizes = rememberJellytipSizes()
    val service = LocalImageUrlService.current
    val density = LocalDensity.current
    ItemRow(
        title = special.title,
        items = entries,
        onClickItem = { _, entry ->
            when (entry) {
                PersonEntry.Portrait -> actions.navigate(Destination.MediaItem(special.personId, BaseItemKind.PERSON))
                is PersonEntry.Film -> actions.click(entry.item)
                is PersonEntry.Vod -> actions.navigate(JellytipTitleOpen.detailsFor(entry.item))
            }
        },
        onLongClickItem = { _, entry -> if (entry is PersonEntry.Film) actions.open(entry.item) },
        horizontalPadding = SpecialTokens.SPACING,
        modifier = focusModifier,
        cardContent = { _, entry, cardModifier, onClick, onLongClick ->
            when (entry) {
                is PersonEntry.Film -> {
                    PosterCard(entry.item, onClick, onLongClick, cardModifier.onFocusChanged { if (it.isFocused) onFocusItem(entry.item, true) })
                }

                is PersonEntry.Vod -> {
                    com.github.damontecres.wholphin.jellytip.iptv.IptvVodTile(
                        item = entry.item,
                        width = SpecialTokens.POSTER_W,
                        height = SpecialTokens.POSTER_H,
                        poster = true,
                        onClick = onClick,
                        modifier = cardModifier.onFocusChanged { if (it.isFocused) onFocusItem(null, false) },
                    )
                }

                else -> {
                    val url =
                        remember(special.personId, density) {
                            with(density) {
                                service.getItemImageUrl(
                                    itemId = special.personId,
                                    imageType = ImageType.PRIMARY,
                                    fillWidth = SpecialTokens.PORTRAIT_W.roundToPx(),
                                    fillHeight = SpecialTokens.POSTER_H.roundToPx(),
                                    tag = special.imageTag,
                                )
                            }
                        }
                    var failed by remember(url) { mutableStateOf(false) }
                    SpecialCard(
                        width = SpecialTokens.PORTRAIT_W,
                        height = SpecialTokens.POSTER_H,
                        onClick = onClick,
                        onLongClick = onLongClick,
                        modifier = cardModifier.onFocusChanged { if (it.isFocused) onFocusItem(null, false) },
                    ) {
                        if (url != null && !failed) {
                            AsyncImage(
                                model = url,
                                contentDescription = special.name,
                                contentScale = ContentScale.Crop,
                                onError = { failed = true },
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                        BottomScrim(0.75f)
                        Column(Modifier.align(Alignment.BottomStart).padding(sizes.px(14))) {
                            Text(
                                text = special.name,
                                color = Color.White,
                                fontFamily = JellytipFontFamily,
                                fontWeight = FontWeight.Medium,
                                fontSize = sizes.sp(com.github.damontecres.wholphin.jellytip.JellytipLayout.MIN_TEXT_PX),
                                lineHeight = sizes.sp(com.github.damontecres.wholphin.jellytip.JellytipLayout.MIN_TEXT_PX) * 1.2f,
                                style = TextStyle(shadow = SoftShadow),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val films = if (special.filmCount == 1) "1 film" else "${special.filmCount} films"
                            val unwatched = if (special.unwatchedCount > 0) " · ${special.unwatchedCount} unseen" else ""
                            Caption(films + unwatched, alpha = 0.8f)
                        }
                    }
                }
            }
        },
    )
}

// ---------------------------------------------------------------------------------------------------------------------
// Tonight's pick: one large feature card, backdrop + logo + italic reason

@Composable
private fun TonightsPickRow(
    special: JellytipSpecial.TonightsPick,
    items: Map<UUID, BaseItem>,
    onFocusItem: (BaseItem?, Boolean) -> Unit,
    focusModifier: Modifier,
    actions: SpecialActions,
    viewModel: JellytipHomeViewModel,
) {
    val iptv = special.iptvItem
    if (special.itemId == null && iptv != null) {
        IptvTonightsPick(special, iptv, onFocusItem, focusModifier, actions)
        return
    }
    val item = special.itemId?.let { items[it] } ?: return
    val pick = rememberDistinctStill(item)
    val heroItem = if (hasDistinctStill(item)) item else null
    val sizes = rememberJellytipSizes()
    ItemRow(
        title = special.title,
        items = listOf(item),
        onClickItem = { _, it -> actions.click(it) },
        onLongClickItem = { _, it -> actions.open(it) },
        horizontalPadding = SpecialTokens.SPACING,
        modifier = focusModifier,
        // Jellytip: "More picks for tonight" opens the three-pick screen (web 7056c179)
        showViewMore = true,
        viewMoreCardContent = { mod ->
            SpecialCard(
                width = 200.dp,
                height = SpecialTokens.FEATURE_H,
                onClick = {
                    JellytipTrailerControl.stop()
                    actions.navigate(Destination.JellytipTonight)
                },
                onLongClick = {
                    JellytipTrailerControl.stop()
                    actions.navigate(Destination.JellytipTonight)
                },
                modifier = mod,
            ) {
                Caption("More picks for tonight ›", alpha = 0.95f, px = com.github.damontecres.wholphin.jellytip.JellytipLayout.MIN_TEXT_PX, maxLines = 3, modifier = Modifier.align(Alignment.Center).padding(12.dp))
            }
        },
        cardContent = { _, _, cardModifier, onClick, onLongClick ->
            SpecialCard(
                width = SpecialTokens.FEATURE_W,
                height = SpecialTokens.FEATURE_H,
                onClick = onClick,
                onLongClick = onLongClick,
                modifier = cardModifier.onFocusChanged { if (it.isFocused) onFocusItem(heroItem, false) },
                focusScale = LARGE_CARD_SCALE,
            ) {
                if (pick.url != null) {
                    AsyncImage(
                        model = pick.url,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        alignment = focalAlignment(pick.focal),
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                LeftScrim()
                Column(
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.align(Alignment.BottomStart).padding(sizes.px(26)).widthIn(max = SpecialTokens.FEATURE_W * 0.8f),
                ) {
                    KickerUnlessTitled(special.kicker, special.title)
                    LogoOrTitle(item, maxWidthPx = 340, maxHeightPx = 110)
                    if (special.reason.isNotBlank()) {
                        Caption(special.reason, alpha = 0.9f, italic = true, px = com.github.damontecres.wholphin.jellytip.JellytipLayout.MIN_TEXT_PX, maxLines = 2)
                    }
                }
            }
        },
    )
}

/** Tonight's pick that is on IPTV only: the same feature card with the IPTV film's art and the IPTV cue; OK = IPTV details. */
@Composable
private fun IptvTonightsPick(
    special: JellytipSpecial.TonightsPick,
    iptv: com.github.damontecres.wholphin.jellytip.iptv.IptvVodItem,
    onFocusItem: (BaseItem?, Boolean) -> Unit,
    focusModifier: Modifier,
    actions: SpecialActions,
) {
    val sizes = rememberJellytipSizes()
    val open = { actions.navigate(JellytipTitleOpen.detailsFor(iptv)) }
    ItemRow(
        title = special.title,
        items = listOf(iptv),
        onClickItem = { _, _ -> open() },
        onLongClickItem = { _, _ -> open() },
        horizontalPadding = SpecialTokens.SPACING,
        modifier = focusModifier,
        cardContent = { _, _, cardModifier, onClick, onLongClick ->
            SpecialCard(
                width = SpecialTokens.FEATURE_W,
                height = SpecialTokens.FEATURE_H,
                onClick = onClick,
                onLongClick = onLongClick,
                modifier = cardModifier.onFocusChanged { if (it.isFocused) onFocusItem(null, false) },
                focusScale = LARGE_CARD_SCALE,
            ) {
                IptvArt(iptv, showTitle = false)
                LeftScrim()
                Column(
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.align(Alignment.BottomStart).padding(sizes.px(26)).widthIn(max = SpecialTokens.FEATURE_W * 0.8f),
                ) {
                    KickerUnlessTitled(special.kicker, special.title)
                    Text(
                        text = iptv.title,
                        color = Color.White,
                        fontFamily = JellytipFontFamily,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = sizes.sp(JellytipHomeTokens.TITLE_PX),
                        style = TextStyle(shadow = SoftShadow),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (special.reason.isNotBlank()) {
                        Caption(special.reason, alpha = 0.9f, italic = true, px = com.github.damontecres.wholphin.jellytip.JellytipLayout.MIN_TEXT_PX, maxLines = 2)
                    }
                }
            }
        },
    )
}

// ---------------------------------------------------------------------------------------------------------------------
// Top 10: ranked posters with big outlined numerals behind

@Composable
private fun Top10Row(
    special: JellytipSpecial.Top10,
    items: Map<UUID, BaseItem>,
    onFocusItem: (BaseItem?, Boolean) -> Unit,
    focusModifier: Modifier,
    actions: SpecialActions,
) {
    val ranked = remember(special, items) { special.ranked.mapNotNull { items[it] } }
    ItemRow(
        title = special.title,
        items = ranked,
        onClickItem = { _, it -> actions.click(it) },
        onLongClickItem = { _, it -> actions.open(it) },
        horizontalPadding = SpecialTokens.SPACING,
        modifier = focusModifier,
        cardContent = { index, item, cardModifier, onClick, onLongClick ->
            if (item != null) {
                RankedPoster(index + 1) { boxModifier ->
                    PosterCard(
                        item,
                        onClick,
                        onLongClick,
                        cardModifier.then(boxModifier).onFocusChanged { if (it.isFocused) onFocusItem(item, true) },
                    )
                }
            }
        },
    )
}

/**
 * A Top 10 slot: the big outlined [rank] numeral behind, the poster at the right ([poster] gets the modifier that
 * aligns it). Shared by the Top 10 special and the trending Top 10 server rows.
 */
@Composable
internal fun RankedPoster(
    rank: Int,
    poster: @Composable BoxScope.(Modifier) -> Unit,
) {
    val sizes = rememberJellytipSizes()
    val numeral = rank.toString()
    val numeralWidth = if (numeral.length > 1) 104.dp else 58.dp
    Box(Modifier.width(numeralWidth + SpecialTokens.POSTER_W).height(SpecialTokens.POSTER_H)) {
        Text(
            text = numeral,
            color = JellytipPalette.Vanilla.copy(alpha = 0.85f),
            fontFamily = JellytipFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = sizes.sp(SpecialTokens.NUMERAL_PX),
            letterSpacing = (-0.06).em,
            maxLines = 1,
            softWrap = false,
            style = TextStyle(drawStyle = Stroke(width = 4f, join = StrokeJoin.Round)),
            modifier = Modifier.align(Alignment.BottomStart),
        )
        poster(Modifier.align(Alignment.CenterEnd))
    }
}

// ---------------------------------------------------------------------------------------------------------------------
// Double feature: two 16:9 thumbs joined + reason; OK = details of A with "Play both"

/** A double-feature half as drawn: a library film or an IPTV film. */
private sealed interface PairHalf {
    val bill: JellytipDoubleBill.Half

    data class Lib(
        val item: BaseItem,
    ) : PairHalf {
        override val bill get() = JellytipDoubleBill.LibHalf(item.id, item.title ?: item.name ?: "")
    }

    data class Vod(
        val item: com.github.damontecres.wholphin.jellytip.iptv.IptvVodItem,
    ) : PairHalf {
        override val bill get() = JellytipDoubleBill.IptvHalf(item)
    }
}

@Composable
private fun DoubleFeatureRow(
    special: JellytipSpecial.DoubleFeature,
    items: Map<UUID, BaseItem>,
    onFocusItem: (BaseItem?, Boolean) -> Unit,
    focusModifier: Modifier,
    actions: SpecialActions,
) {
    val sizes = rememberJellytipSizes()
    // Each half opens its own film (library details or IPTV details); that page then offers Play both
    val openHalf: (PairHalf, PairHalf) -> Unit = { film, other ->
        JellytipTrailerControl.stop()
        JellytipDoubleBill.then = null
        JellytipDoubleBill.pair = JellytipDoubleBill.Bill(film.bill, other.bill)
        when (film) {
            is PairHalf.Lib -> actions.navigate(film.item.destination())
            is PairHalf.Vod -> actions.navigate(JellytipTitleOpen.detailsFor(film.item))
        }
    }
    fun half(
        id: UUID?,
        iptv: com.github.damontecres.wholphin.jellytip.iptv.IptvVodItem?,
    ): PairHalf? = id?.let { items[it] }?.let { PairHalf.Lib(it) } ?: iptv?.let { PairHalf.Vod(it) }
    ItemRow(
        title = special.title,
        items = special.pairs,
        // Clicks are handled per half below; ItemRow's own callback only remembers the position
        onClickItem = { _, _ -> },
        onLongClickItem = { _, _ -> },
        horizontalPadding = SpecialTokens.SPACING,
        modifier = focusModifier,
        cardContent = { _, pair, cardModifier, onClick, onLongClick ->
            val a = pair?.let { half(it.a, it.aIptv) }
            val b = pair?.let { half(it.b, it.bIptv) }
            if (pair != null && a != null && b != null) {
                // One framed unit, two focusable halves (Right goes A -> B -> next pair's A)
                var unitFocused by remember { mutableStateOf(false) }
                val unitWidth = SpecialTokens.PAIR_W * 2 + PAIR_GAP + PAIR_FRAME * 2
                Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.width(unitWidth)) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(PAIR_GAP),
                        modifier =
                            Modifier
                                .onFocusChanged { unitFocused = it.hasFocus }
                                .border(1.dp, JellytipPalette.Vanilla.copy(alpha = if (unitFocused) 0.35f else 0.15f), RoundedCornerShape(8.dp))
                                .padding(PAIR_FRAME),
                    ) {
                        listOf(a to b, b to a).forEachIndexed { index, (film, other) ->
                            SpecialCard(
                                width = SpecialTokens.PAIR_W,
                                height = SpecialTokens.PAIR_H,
                                onClick = {
                                    onClick()
                                    openHalf(film, other)
                                },
                                onLongClick = {
                                    onLongClick()
                                    when (film) {
                                        is PairHalf.Lib -> actions.open(film.item)
                                        is PairHalf.Vod -> actions.navigate(JellytipTitleOpen.detailsFor(film.item))
                                    }
                                },
                                modifier =
                                    (if (index == 0) cardModifier else Modifier).onFocusChanged {
                                        if (it.isFocused) onFocusItem((film as? PairHalf.Lib)?.item, film is PairHalf.Lib)
                                    },
                                focusScale = PAIR_HALF_SCALE,
                                // The partner half stays at full brightness so the pair still reads as a pair
                                dimWhenRowFocused = !unitFocused,
                            ) {
                                when (film) {
                                    is PairHalf.Lib -> JellytipTitledImage(film.item, SpecialTokens.PAIR_W, SpecialTokens.PAIR_H, fetchRanking = false)
                                    is PairHalf.Vod -> IptvArt(film.item)
                                }
                                Text(
                                    text = (index + 1).toString(),
                                    color = Color.White,
                                    fontFamily = JellytipFontFamily,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = sizes.sp(com.github.damontecres.wholphin.jellytip.JellytipLayout.MIN_TEXT_PX),
                                    modifier =
                                        Modifier
                                            .align(Alignment.TopStart)
                                            .padding(5.dp)
                                            .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(4.dp))
                                            .padding(horizontal = 6.dp, vertical = 1.dp),
                                )
                            }
                        }
                    }
                    Column(Modifier.fillMaxWidth().padding(start = 2.dp)) {
                        if (pair.reason.isNotBlank()) Caption(pair.reason, alpha = 0.8f)
                        pair.totalRuntimeMin?.let { Caption("${runtime(it)} together", alpha = 0.55f) }
                    }
                }
            }
        },
    )
}

/**
 * An IPTV film inside a special's card: its backdrop (else poster), the title over a scrim, and the IPTV cue (jelly
 * dot + quality) in the top-right corner.
 */
@Composable
private fun BoxScope.IptvArt(
    item: com.github.damontecres.wholphin.jellytip.iptv.IptvVodItem,
    showTitle: Boolean = true,
) {
    val image = item.backdrop ?: item.poster
    var failed by remember(image) { mutableStateOf(false) }
    if (image != null && !failed) {
        AsyncImage(model = image, contentDescription = item.title, contentScale = ContentScale.Crop, onError = { failed = true }, modifier = Modifier.fillMaxSize())
    }
    // My list: the library cards' heart
    if (com.github.damontecres.wholphin.jellytip.iptv.IptvMyList.isOn(item)) {
        com.github.damontecres.wholphin.ui.cards.FavoriteIndicator(Modifier.align(Alignment.TopStart).padding(6.dp), fontSize = 16.sp)
    }
    if (showTitle) {
        BottomScrim(0.7f)
        Text(
            text = item.title,
            color = Color.White,
            fontFamily = JellytipFontFamily,
            fontWeight = FontWeight.Medium,
            fontSize = 13.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            style = TextStyle(shadow = SoftShadow),
            modifier = Modifier.align(Alignment.BottomStart).padding(8.dp),
        )
    }
    com.github.damontecres.wholphin.jellytip.iptv.IptvCornerMark(item.qualityLabel, Modifier.align(Alignment.TopEnd).padding(5.dp))
}

private val PAIR_GAP = 8.dp
private val PAIR_FRAME = 4.dp

/** 1.04x on a 171 dp half = ~3.5 dp per side: inside the 8 dp gap, so the halves never overlap. */
private const val PAIR_HALF_SCALE = 1.04f

// ---------------------------------------------------------------------------------------------------------------------
// Because you loved: Letterboxd quote card for the anchor film, then similar unwatched films

private sealed interface LovedEntry {
    data class Anchor(
        val item: BaseItem,
    ) : LovedEntry

    data class Film(
        val item: BaseItem,
    ) : LovedEntry
}

@Composable
private fun BecauseLovedRow(
    special: JellytipSpecial.BecauseLoved,
    items: Map<UUID, BaseItem>,
    onFocusItem: (BaseItem?, Boolean) -> Unit,
    focusModifier: Modifier,
    actions: SpecialActions,
) {
    val anchor = items[special.anchorItemId] ?: return
    val entries = remember(special, items) { listOf(LovedEntry.Anchor(anchor)) + special.similar.mapNotNull { items[it] }.map { LovedEntry.Film(it) } }
    val sizes = rememberJellytipSizes()
    ItemRow(
        title = special.title,
        items = entries,
        onClickItem = { _, entry ->
            when (entry) {
                is LovedEntry.Anchor -> actions.click(entry.item)
                is LovedEntry.Film -> actions.click(entry.item)
            }
        },
        onLongClickItem = { _, entry ->
            when (entry) {
                is LovedEntry.Anchor -> actions.open(entry.item)
                is LovedEntry.Film -> actions.open(entry.item)
            }
        },
        horizontalPadding = SpecialTokens.SPACING,
        modifier = focusModifier,
        cardContent = { _, entry, cardModifier, onClick, onLongClick ->
            when (entry) {
                is LovedEntry.Anchor -> {
                    SpecialCard(
                        width = SpecialTokens.QUOTE_W,
                        height = SpecialTokens.WIDE_H,
                        onClick = onClick,
                        onLongClick = onLongClick,
                        modifier = cardModifier.onFocusChanged { if (it.isFocused) onFocusItem(entry.item, true) },
                    ) {
                        Box(Modifier.fillMaxSize().alpha(0.28f)) {
                            JellytipTitledImage(entry.item, SpecialTokens.QUOTE_W, SpecialTokens.WIDE_H, fetchRanking = false)
                        }
                        Column(
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                            modifier = Modifier.align(Alignment.CenterStart).padding(horizontal = sizes.px(22)),
                        ) {
                            special.rating?.let {
                                Text(
                                    text = stars(it),
                                    color = JellytipPalette.Jelly,
                                    fontFamily = JellytipFontFamily,
                                    fontSize = sizes.sp(com.github.damontecres.wholphin.jellytip.JellytipLayout.MIN_TEXT_PX),
                                )
                            }
                            val quote = special.quote
                            if (!quote.isNullOrBlank()) {
                                Caption("“$quote”", alpha = 0.95f, italic = true, maxLines = 3)
                                Caption("— you on Letterboxd", alpha = 0.6f)
                            } else {
                                Caption("You loved ${entry.item.title ?: ""}", alpha = 0.95f, italic = true, maxLines = 2)
                            }
                        }
                    }
                }

                is LovedEntry.Film -> {
                    WideCard(entry.item, onClick, onLongClick, cardModifier.onFocusChanged { if (it.isFocused) onFocusItem(entry.item, true) })
                }

                null -> {}
            }
        },
    )
}

// ---------------------------------------------------------------------------------------------------------------------
// What friends are watching (admins only; the server sends it only to them): 16:9 tiles + who did what

@Composable
private fun AroundHouseRow(
    special: JellytipSpecial.AroundHouse,
    items: Map<UUID, BaseItem>,
    onFocusItem: (BaseItem?, Boolean) -> Unit,
    focusModifier: Modifier,
    actions: SpecialActions,
) {
    val isAdmin by rememberIsJellytipAdmin()
    if (!isAdmin) return
    ItemRow(
        title = special.title,
        items = special.entries,
        onClickItem = { _, entry -> items[entry.itemId]?.let(actions::click) },
        onLongClickItem = { _, entry -> items[entry.itemId]?.let(actions.open) },
        horizontalPadding = SpecialTokens.SPACING,
        modifier = focusModifier,
        cardContent = { _, entry, cardModifier, onClick, onLongClick ->
            val item = entry?.let { items[it.itemId] }
            if (entry != null && item != null) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    WideCard(item, onClick, onLongClick, cardModifier.onFocusChanged { if (it.isFocused) onFocusItem(item, true) })
                    Column(Modifier.width(SpecialTokens.WIDE_W).padding(start = 2.dp)) {
                        val verb =
                            when (entry.what) {
                                "finished" -> "finished"
                                "watching" -> "is watching"
                                "requested" -> "requested"
                                else -> entry.what
                            }
                        Caption("${entry.who} $verb", alpha = 0.8f)
                        ago(entry.whenText)?.let { Caption(it, alpha = 0.55f) }
                    }
                }
            }
        },
    )
}

// ---------------------------------------------------------------------------------------------------------------------
// Closet picks: the guest's video (muted on focus, same hand-off) + their picks, which light up as the video reaches them

private sealed interface ClosetEntry {
    data object Video : ClosetEntry

    data class Pick(
        val pick: JellytipSpecial.ClosetPicks.Pick,
        val item: BaseItem?,
    ) : ClosetEntry
}

@Composable
private fun ClosetPicksRow(
    special: JellytipSpecial.ClosetPicks,
    items: Map<UUID, BaseItem>,
    onFocusItem: (BaseItem?, Boolean) -> Unit,
    focusModifier: Modifier,
    actions: SpecialActions,
    viewModel: JellytipHomeViewModel,
) {
    val owner = special.id
    val settings by viewModel.settings.collectAsState(JellytipSettings())
    val isAdmin by rememberIsJellytipAdmin()
    val canRequest = special.canRequest && isAdmin
    var active by remember { mutableStateOf(false) }
    val resolve: suspend () -> String? = { viewModel.specials.companionUrl(special.videoUrl) }
    // The video keeps playing while focus moves along the picks, so they can light up as it reaches them
    // Autoplay starts as the hero would (its Sound button, else ui.heroSound / trailer sound); OK toggles sound, as on the web
    SpecialVideoDriver(owner, active, settings.trailerAutoplay, null, resolve, autoSound = JellytipTrailerControl::clipAutoSound)
    val scope = rememberCoroutineScope()
    val playing = JellytipTrailerControl.isPlayingForOwner(owner)
    val positionSec by produceState(-1, playing) {
        if (!playing) {
            value = -1
            return@produceState
        }
        while (true) {
            value = ((JellytipTrailerControl.player?.currentPosition ?: 0L) / 1000L).toInt()
            delay(500)
        }
    }
    // The pick being talked about now: the latest one whose moment has passed
    val nowIndex =
        remember(special.picks, positionSec) {
            if (positionSec < 0) -1 else special.picks.indices.filter { (special.picks[it].atSec ?: Int.MAX_VALUE) <= positionSec }.maxByOrNull { special.picks[it].atSec ?: 0 } ?: -1
        }
    val posterUrl by produceState<String?>(null, special.posterUrl) { value = special.posterUrl?.let { viewModel.specials.companionUrl(it) } }
    val entries = remember(special, items) { listOf(ClosetEntry.Video) + special.picks.map { ClosetEntry.Pick(it, it.itemId?.let(items::get)) } }
    val sizes = rememberJellytipSizes()
    ItemRow(
        title = special.title,
        items = entries,
        onClickItem = { _, entry ->
            when (entry) {
                // No details exist for the video itself: OK = sound on, OK again = mute (web Specials.tsx); not playing = start with sound
                ClosetEntry.Video -> {
                    val isPlaying = JellytipTrailerControl.isPlayingForOwner(owner)
                    val want = JellytipTrailerControl.clipOkSound(isPlaying, JellytipTrailerControl.sound)
                    if (isPlaying) {
                        JellytipTrailerControl.sound = want
                        JellytipTrace.player("special:$owner", "clip sound -> $want")
                    } else {
                        scope.launch {
                            val url = resolve() ?: return@launch
                            JellytipTrailerControl.startSpecial(owner, url, sound = want)
                        }
                    }
                }

                is ClosetEntry.Pick -> {
                    val item = entry.item
                    val tmdb = entry.pick.tmdbId
                    val iptv = entry.pick.iptv
                    if (item != null) {
                        actions.open(item)
                    } else if (iptv != null) {
                        // four_favourites: the IPTV copy of a film the library lacks
                        JellytipTrailerControl.stop()
                        actions.navigate(JellytipTitleOpen.detailsFor(iptv))
                    } else if (canRequest && tmdb != null) {
                        actions.navigate(
                            Destination.JellytipDiscover(
                                DiscoverTitle(
                                    tmdbId = tmdb,
                                    mediaType = entry.pick.mediaType,
                                    title = entry.pick.title,
                                    year = entry.pick.year,
                                    posterUrl = entry.pick.posterUrl,
                                ),
                            ),
                        )
                    }
                }
            }
        },
        onLongClickItem = { _, entry -> (entry as? ClosetEntry.Pick)?.item?.let(actions.open) },
        horizontalPadding = SpecialTokens.SPACING,
        modifier = focusModifier.onFocusChanged { active = it.hasFocus },
        cardContent = { index, entry, cardModifier, onClick, onLongClick ->
            when (entry) {
                ClosetEntry.Video -> {
                    SpecialCard(
                        width = SpecialTokens.VIDEO_W,
                        height = SpecialTokens.VIDEO_H,
                        onClick = onClick,
                        onLongClick = onLongClick,
                        modifier = cardModifier.onFocusChanged { if (it.isFocused) onFocusItem(null, false) },
                    ) {
                        Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFF2A2A2A), JellytipPalette.Night))))
                        posterUrl?.let {
                            AsyncImage(model = it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        }
                        SpecialVideoSurface(owner, Modifier.fillMaxSize())
                        BottomScrim(0.7f)
                        Column(Modifier.align(Alignment.BottomStart).padding(sizes.px(18))) {
                            KickerUnlessTitled(special.kicker, special.title)
                            Text(
                                text = special.guest,
                                color = Color.White,
                                fontFamily = JellytipFontFamily,
                                fontWeight = FontWeight.Medium,
                                fontSize = sizes.sp(com.github.damontecres.wholphin.jellytip.JellytipLayout.MIN_TEXT_PX),
                                style = TextStyle(shadow = SoftShadow),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Caption(
                                when {
                                    playing && JellytipTrailerControl.sound -> "Sound on · OK to mute"
                                    playing -> "OK for sound"
                                    special.picks.size == 1 -> "1 pick"
                                    else -> "${special.picks.size} picks"
                                },
                                alpha = 0.7f,
                            )
                        }
                    }
                }

                is ClosetEntry.Pick -> {
                    val pickIndex = index - 1
                    val reached = entry.pick.atSec != null && positionSec >= 0 && positionSec >= entry.pick.atSec
                    // While the video plays, picks it has not reached yet sit back; the one being discussed gets a dot
                    val lightAlpha by animateFloatAsState(
                        if (positionSec >= 0 && entry.pick.atSec != null && !reached) SpecialTokens.NOT_YET_ALPHA else 1f,
                        tween(400),
                        label = "jellytip-closet-light",
                    )
                    val item = entry.item
                    Box {
                        if (item != null) {
                            PosterCard(
                                item,
                                onClick,
                                onLongClick,
                                cardModifier.alpha(lightAlpha).onFocusChanged { if (it.isFocused) onFocusItem(item, true) },
                            )
                        } else if (entry.pick.iptv != null) {
                            com.github.damontecres.wholphin.jellytip.iptv.IptvVodTile(
                                item = entry.pick.iptv,
                                width = SpecialTokens.POSTER_W,
                                height = SpecialTokens.POSTER_H,
                                poster = true,
                                onClick = onClick,
                                modifier = cardModifier.alpha(lightAlpha).onFocusChanged { if (it.isFocused) onFocusItem(null, false) },
                            )
                        } else if (canRequest && entry.pick.tmdbId != null) {
                            SpecialCard(
                                width = SpecialTokens.POSTER_W,
                                height = SpecialTokens.POSTER_H,
                                onClick = onClick,
                                onLongClick = onLongClick,
                                modifier = cardModifier.alpha(lightAlpha).onFocusChanged { if (it.isFocused) onFocusItem(null, false) },
                            ) { FadedPick(entry.pick, showGetIt = true) }
                        } else {
                            // Not in the library and not requestable here: drawn, never focusable
                            Box(
                                Modifier
                                    .size(SpecialTokens.POSTER_W, SpecialTokens.POSTER_H)
                                    .alpha(lightAlpha)
                                    .background(Color(0xFF141414), RoundedCornerShape(8.dp)),
                            ) { FadedPick(entry.pick, showGetIt = false) }
                        }
                        if (pickIndex == nowIndex) {
                            Box(
                                Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(6.dp)
                                    .size(8.dp)
                                    .background(JellytipPalette.Jelly, CircleShape),
                            )
                        }
                    }
                }

                null -> {}
            }
        },
    )
}

@Composable
private fun BoxScope.FadedPick(
    pick: JellytipSpecial.ClosetPicks.Pick,
    showGetIt: Boolean,
) {
    val sizes = rememberJellytipSizes()
    var failed by remember(pick.posterUrl) { mutableStateOf(false) }
    Box(Modifier.fillMaxSize().alpha(SpecialTokens.FADED_ALPHA)) {
        if (pick.posterUrl != null && !failed) {
            AsyncImage(
                model = pick.posterUrl,
                contentDescription = pick.title,
                contentScale = ContentScale.Crop,
                onError = { failed = true },
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Caption(
                pick.title + (pick.year?.let { " ($it)" } ?: ""),
                alpha = 1f,
                maxLines = 4,
                modifier = Modifier.align(Alignment.Center).padding(8.dp),
            )
        }
    }
    if (showGetIt) {
        Text(
            text = "Get it",
            color = Color.White,
            fontFamily = JellytipFontFamily,
            fontWeight = FontWeight.Medium,
            fontSize = sizes.sp(com.github.damontecres.wholphin.jellytip.JellytipLayout.MIN_TEXT_PX),
            modifier =
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 8.dp)
                    .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(4.dp))
                    .padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}

// ---------------------------------------------------------------------------------------------------------------------
// Video hand-off: the hero owns the one home ExoPlayer; a focused video special borrows it and draws it in its own frame

@Composable
private fun SpecialVideoDriver(
    owner: String,
    active: Boolean,
    autoplay: Boolean,
    itemId: UUID?,
    resolve: suspend () -> String?,
    autoSound: () -> Boolean = { false },
    /** A film trailer's start / end when it plays by itself; null = the special's own clip, always whole. */
    trailerWindow: (suspend () -> Pair<Long?, Long?>)? = null,
) {
    val currentWindow by rememberUpdatedState(trailerWindow)
    val currentResolve by rememberUpdatedState(resolve)
    val currentAutoSound by rememberUpdatedState(autoSound)
    LaunchedEffect(owner, active) {
        if (!active) {
            if (JellytipTrailerControl.focusedSpecial == owner) JellytipTrailerControl.focusedSpecial = null
            JellytipTrailerControl.stopIfOwner(owner)
            return@LaunchedEffect
        }
        JellytipTrailerControl.focusedSpecial = owner
        if (!autoplay || JellytipTrailerControl.isPlayingForOwner(owner)) return@LaunchedEffect
        delay(SpecialTokens.VIDEO_DELAY_MS)
        val url = currentResolve() ?: return@LaunchedEffect
        val window = currentWindow?.invoke()
        // Focus may have moved on while the URL was resolved; an OK may have started it with sound meanwhile (keep that)
        if (JellytipTrailerControl.focusedSpecial == owner && !JellytipTrailerControl.isPlayingForOwner(owner)) {
            JellytipTrailerControl.startSpecial(owner, url, sound = currentAutoSound(), itemId = itemId, autoplay = window != null, startMs = window?.first, endMs = window?.second)
        }
    }
    DisposableEffect(owner) {
        onDispose {
            if (JellytipTrailerControl.focusedSpecial == owner) JellytipTrailerControl.focusedSpecial = null
            JellytipTrailerControl.stopIfOwner(owner)
        }
    }
}

/** Draws the shared home player while [owner] holds it; fades in on the first rendered frame. */
@Composable
private fun SpecialVideoSurface(
    owner: String,
    modifier: Modifier,
) {
    val mine = JellytipTrailerControl.isPlayingForOwner(owner)
    val player = JellytipTrailerControl.player
    var firstFrame by remember { mutableStateOf(false) }
    LaunchedEffect(mine) { if (!mine) firstFrame = false }
    DisposableEffect(player, mine) {
        val listener =
            object : Player.Listener {
                override fun onRenderedFirstFrame() {
                    firstFrame = true
                }
            }
        if (mine) player?.addListener(listener)
        onDispose { player?.removeListener(listener) }
    }
    // The TextureView stretches to whatever box it gets: size it to the video's own shape (black bars, never distorted)
    var videoRatio by remember { mutableStateOf(16f / 9f) }
    DisposableEffect(player) {
        val listener =
            object : Player.Listener {
                override fun onVideoSizeChanged(videoSize: VideoSize) {
                    if (videoSize.width > 0 && videoSize.height > 0) {
                        videoRatio = videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
                    }
                }
            }
        player?.addListener(listener)
        player?.videoSize?.takeIf { it.width > 0 && it.height > 0 }?.let { videoRatio = it.width * it.pixelWidthHeightRatio / it.height }
        onDispose { player?.removeListener(listener) }
    }
    val alpha by animateFloatAsState(if (mine && firstFrame) 1f else 0f, tween(if (mine) 600 else 150), label = "jellytip-special-video")
    if (mine && player != null) {
        Box(modifier.graphicsLayer { this.alpha = alpha }.background(Color.Black), contentAlignment = Alignment.Center) {
            PlayerSurface(
                player = player,
                surfaceType = SURFACE_TYPE_TEXTURE_VIEW,
                modifier = Modifier.aspectRatio(videoRatio.coerceIn(0.5f, 3f)),
            )
        }
    }
}

// ---------------------------------------------------------------------------------------------------------------------
// Shared pieces

/** 1.03x on 300-480 dp cards = under 8 dp per side: inside the 10 dp row padding (the 1.08x default would clip). */
private const val LARGE_CARD_SCALE = 1.03f
private const val WIDE_CARD_DP = 150

/** A backdrop other than the hero's for [item] (companion detailsIndex, else the first one that is not the hero's). */
@Composable
private fun rememberDistinctStill(item: BaseItem): com.github.damontecres.wholphin.jellytip.cache.ImagePick {
    val service = LocalImageUrlService.current
    return remember(item.id) { com.github.damontecres.wholphin.jellytip.cache.JellytipImagePick.forDetails(service, item) }
}

/**
 * With a single backdrop the panel and the hero would show the same picture: then the tile does not pass its film to
 * the hero (the hero keeps the previous image) rather than duplicating it.
 */
private fun hasDistinctStill(item: BaseItem): Boolean =
    (if (item.type == BaseItemKind.EPISODE || item.type == BaseItemKind.SEASON) item.data.parentBackdropImageTags else item.data.backdropImageTags)
        .orEmpty()
        .size > 1

internal val SoftShadow = Shadow(Color.Black.copy(alpha = 0.7f), Offset(0f, 2f), 8f)

@Composable
internal fun SpecialCard(
    width: Dp,
    height: Dp,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier,
    /** Corner radius; null = the theme's card shape. */
    corner: Dp? = null,
    /**
     * Focus zoom. Null = by width: cards wider than [WIDE_CARD_DP] zoom [LARGE_CARD_SCALE], because 1.08x on a 300+ dp
     * card grows past the 10 dp row gap and draws over its neighbours (double features) or is clipped at the row edge.
     */
    focusScale: Float? = null,
    /** False keeps the card at full brightness while another card in the row has focus. */
    dimWhenRowFocused: Boolean = true,
    content: @Composable BoxScope.() -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val shape = corner?.let { RoundedCornerShape(it) }
    Card(
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = modifier.size(width, height).jellytipSiblingDim(focused || !dimWhenRowFocused),
        interactionSource = source,
        shape = if (shape != null) CardDefaults.shape(shape) else CardDefaults.shape(),
        colors = CardDefaults.colors(containerColor = Color(0xFF141414)),
        scale = CardDefaults.scale(focusedScale = focusScale ?: if (width > WIDE_CARD_DP.dp) LARGE_CARD_SCALE else JellytipFocus.SCALE),
        border = if (shape != null) JellytipFocus.border(shape) else JellytipFocus.border(),
        glow = JellytipFocus.glow(),
    ) {
        Box(Modifier.fillMaxSize(), content = content)
    }
}

/** 2:3 Primary poster (posters carry their own title, so no overlay). */
@Composable
internal fun PosterCard(
    item: BaseItem,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier,
) {
    val service = LocalImageUrlService.current
    val density = LocalDensity.current
    val url =
        remember(item.id, density) {
            with(density) {
                service.getItemImageUrl(
                    item,
                    ImageType.PRIMARY,
                    fillWidth = SpecialTokens.POSTER_W.roundToPx(),
                    fillHeight = SpecialTokens.POSTER_H.roundToPx(),
                )
            }
        }
    var failed by remember(url) { mutableStateOf(false) }
    SpecialCard(SpecialTokens.POSTER_W, SpecialTokens.POSTER_H, onClick, onLongClick, modifier) {
        if (url != null && !failed) {
            AsyncImage(
                model = url,
                contentDescription = item.title,
                contentScale = ContentScale.Crop,
                onError = { failed = true },
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Caption(item.title ?: "", alpha = 0.9f, maxLines = 4, modifier = Modifier.align(Alignment.Center).padding(8.dp))
        }
        // The same badges as every tile: watched tick, heart, progress bar (no corner pill on posters)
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

/** 16:9 titled art (Thumb, or backdrop + logo/title), the same as the normal rows; never asks the companion per tile. */
@Composable
private fun WideCard(
    item: BaseItem,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier,
) {
    SpecialCard(SpecialTokens.WIDE_W, SpecialTokens.WIDE_H, onClick, onLongClick, modifier) {
        JellytipTitledImage(item, SpecialTokens.WIDE_W, SpecialTokens.WIDE_H, fetchRanking = false)
    }
}

@Composable
private fun LogoOrTitle(
    item: BaseItem,
    maxWidthPx: Int,
    maxHeightPx: Int,
) {
    val sizes = rememberJellytipSizes()
    val logoUrl = rememberLogoUrl(item)
    var failed by remember(logoUrl) { mutableStateOf(false) }
    if (logoUrl != null && !failed) {
        AsyncImage(
            model = logoUrl,
            contentDescription = item.title,
            contentScale = ContentScale.Fit,
            alignment = Alignment.CenterStart,
            onError = { failed = true },
            modifier = Modifier.widthIn(max = sizes.px(maxWidthPx)).heightIn(max = sizes.px(maxHeightPx)),
        )
    } else {
        Text(
            text = item.title ?: "",
            color = Color.White,
            fontFamily = JellytipFontFamily,
            fontWeight = FontWeight.Medium,
            fontSize = sizes.sp(JellytipHomeTokens.TITLE_PX),
            style = TextStyle(shadow = SoftShadow),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** A short category label, left out when the row title above already says it (never the title twice). */
@Composable
private fun KickerUnlessTitled(
    kicker: String,
    title: String,
) {
    if (kicker.isBlank()) return
    val k = kicker.trim().lowercase()
    val t = title.trim().lowercase()
    if (t.isNotEmpty() && (t.contains(k) || k.contains(t))) return
    Kicker(kicker)
}

@Composable
internal fun Kicker(text: String) {
    val sizes = rememberJellytipSizes()
    Text(
        text = text.uppercase(),
        color = JellytipPalette.Jelly,
        fontFamily = JellytipFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = sizes.sp(com.github.damontecres.wholphin.jellytip.JellytipLayout.MIN_TEXT_PX),
        letterSpacing = 0.12.em,
        maxLines = 1,
    )
}

@Composable
internal fun Caption(
    text: String,
    modifier: Modifier = Modifier,
    alpha: Float = 0.75f,
    italic: Boolean = false,
    px: Int = com.github.damontecres.wholphin.jellytip.JellytipLayout.MIN_TEXT_PX,
    maxLines: Int = 1,
) {
    val sizes = rememberJellytipSizes()
    Text(
        text = text,
        color = JellytipPalette.Vanilla.copy(alpha = alpha),
        fontFamily = JellytipFontFamily,
        fontStyle = if (italic) FontStyle.Italic else FontStyle.Normal,
        fontSize = sizes.sp(px),
        // A caption that can wrap (titled-image title, reason, quote) uses 1.2x; a one-line caption keeps its height
        lineHeight = if (maxLines > 1) sizes.sp(px) * 1.2f else androidx.compose.ui.unit.TextUnit.Unspecified,
        style = TextStyle(shadow = SoftShadow),
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}

@Composable
private fun BoxScope.LeftScrim() {
    Box(
        Modifier
            .matchParentSize()
            .background(
                Brush.horizontalGradient(
                    0f to JellytipPalette.Night.copy(alpha = 0.85f),
                    0.45f to JellytipPalette.Night.copy(alpha = 0.35f),
                    0.75f to Color.Transparent,
                ),
            ),
    )
    BottomScrim(0.5f)
}

@Composable
internal fun BoxScope.BottomScrim(strength: Float) {
    Box(
        Modifier
            .align(Alignment.BottomStart)
            .fillMaxWidth()
            .fillMaxHeight(0.6f)
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = strength)))),
    )
}

private fun runtime(minutes: Int): String = com.github.damontecres.wholphin.jellytip.stage.JellytipStageRules.runtime(minutes).orEmpty()

private fun stars(rating: Double): String {
    val full = rating.toInt().coerceIn(0, 5)
    return "★".repeat(full) + if (rating - full >= 0.5) "½" else ""
}

/** "2h ago", "yesterday", "3d ago" from an ISO timestamp; the raw text if it is not one; null if blank. */
private fun ago(text: String): String? {
    if (text.isBlank()) return null
    val instant =
        runCatching { Instant.parse(text) }.getOrNull()
            ?: runCatching { OffsetDateTime.parse(text).toInstant() }.getOrNull()
            ?: runCatching { LocalDateTime.parse(text).toInstant(ZoneOffset.UTC) }.getOrNull()
            ?: return text
    val d = Duration.between(instant, Instant.now())
    return when {
        d.toHours() < 1 -> "just now"
        d.toHours() < 24 -> "${d.toHours()}h ago"
        d.toDays() < 2 -> "yesterday"
        else -> "${d.toDays()}d ago"
    }
}
