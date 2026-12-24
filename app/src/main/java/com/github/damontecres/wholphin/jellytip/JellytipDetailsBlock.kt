package com.github.damontecres.wholphin.jellytip

import androidx.tv.material3.Border
import androidx.tv.material3.Glow
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.sp
import com.github.damontecres.wholphin.ui.FontAwesome
import com.github.damontecres.wholphin.ui.tryRequestFocus
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.Surface
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.github.damontecres.wholphin.R
import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.data.model.LocalTrailer
import com.github.damontecres.wholphin.data.model.Trailer
import com.github.damontecres.wholphin.jellytip.details.JellytipDetailsHero
import com.github.damontecres.wholphin.jellytip.details.heroOf
import com.github.damontecres.wholphin.jellytip.home.JellytipHomeTokens
import com.github.damontecres.wholphin.ui.components.TrailerDialog
import com.github.damontecres.wholphin.ui.components.rememberLogoUrl
import com.github.damontecres.wholphin.ui.theme.JellytipFontFamily
import org.jellyfin.sdk.model.api.MediaStreamType
import org.jellyfin.sdk.model.api.PersonKind

/**
 * The details hero's actions (System 2030: Play + three round icons), the same model on every source. Everything else a
 * page offers lives in its CinemaSheet (opened by [onMore]).
 *
 * @param playLabel "Play" / "Resume" / "Resume S2 E4" as the page words it; [onPlay] null = no Play (nothing to play yet)
 * @param myListOn null = no My list button; true draws ✓, false +
 * @param onTrailer the page's own trailer action (IPTV); null = the library [Trailer] list decides
 * @param onMore opens the page's CinemaSheet; null = no ⋯ button
 */
data class JellytipHeroActions(
    val playLabel: String?,
    val onPlay: (() -> Unit)?,
    val myListOn: Boolean? = null,
    val onMyList: () -> Unit = {},
    val onTrailer: (() -> Unit)? = null,
    val onMore: (() -> Unit)? = null,
    /** The triangle on the first button; false when it does not play ("Try again"). */
    val playIcon: Boolean = true,
)

/**
 * The bottom-left text block of the details page for a library item: loads the companion extras (and, for admins, the
 * audience) through [JellytipDetailsSource], maps everything to a [JellytipDetailsHero] and draws it with
 * [JellytipDetailsBlockContent].
 *
 * @param buttonRowModifier applied to the hero action row (focus requester, focus tracking); focus group is added here
 * @param onOverview opens the full synopsis; the synopsis line is focusable (one press up from the buttons)
 */
@Composable
fun JellytipDetailsBlock(
    item: BaseItem,
    actions: JellytipHeroActions,
    trailers: List<Trailer>,
    onTrailer: (Trailer) -> Unit,
    onOverview: () -> Unit,
    buttonRowModifier: Modifier,
    modifier: Modifier = Modifier,
    onFocusWithin: (Boolean) -> Unit = {},
    subtitle: String? = null,
    /** One quiet line under the title / subtitle ("3 seasons  ·  Next: S2 E4"); null (film and episode pages) draws nothing. */
    statusLine: String? = null,
    /** A small pill at the end of the info line ("Library + IPTV" on a split series); null draws none. */
    sourceBadge: String? = null,
    bottomPadding: Dp? = null,
    below: @Composable () -> Unit = {},
    viewModel: JellytipDetailsSource = LocalJellytipDetailsSource.current ?: hiltViewModel<JellytipDetailsViewModel>(),
) {
    val extras by produceState<JellytipExtras?>(null, item.id) {
        value = viewModel.getExtras(item)
    }
    val logoUrl = rememberLogoUrl(item)
    // Premium formats (4K · Dolby Vision · Dolby Atmos) come from the companion's /backdrops answer.
    val premium =
        com.github.damontecres.wholphin.jellytip.cards.JellytipTech.fullNames(
            com.github.damontecres.wholphin.jellytip.cards.JellytipTech
                .of(item.id, item.data.seriesId),
        )
    // Admin only: who requested it and who has watched it, to help decide whether it can go
    val isAdmin by rememberIsJellytipAdmin()
    val audienceLine =
        if (isAdmin) {
            val audience by produceState<JellytipAudience?>(null, item.id) { value = viewModel.getAudience(item) }
            audience?.summary()?.takeIf { it.isNotEmpty() }
        } else {
            null
        }
    LocalConfiguration.current // a language change re-resolves the "Directed by" string below
    val resources = LocalContext.current.resources
    val hero =
        heroOf(
            item = item,
            extras = extras,
            premium = premium,
            directedBy = { resources.getString(R.string.directed_by, it) },
            logoUrl = logoUrl,
            subtitle = subtitle,
            statusLine = statusLine,
            audienceLine = audienceLine,
            sourceBadge = sourceBadge,
        )
    JellytipDetailsBlockContent(
        hero = hero,
        actions = actions,
        trailers = trailers,
        onTrailer = onTrailer,
        onOverview = onOverview,
        buttonRowModifier = buttonRowModifier,
        modifier = modifier,
        onFocusWithin = onFocusWithin,
        bottomPadding = bottomPadding,
        below = below,
    )
}

/**
 * The details text block drawn from a source-neutral [JellytipDetailsHero] only (no view model, no BaseItem): studio
 * logo (or typeset title), subtitle, status line, a quiet info line with file-detail badges, a dim director/country
 * line, a one-line synopsis, a quiet scores line and the System 2030 action row (Play + My list / Trailer / More icons). Sizes come from [JellytipHomeTokens] so home
 * and details stay consistent.
 */
@Composable
fun JellytipDetailsBlockContent(
    hero: JellytipDetailsHero,
    actions: JellytipHeroActions,
    trailers: List<Trailer>,
    onTrailer: (Trailer) -> Unit,
    onOverview: () -> Unit,
    buttonRowModifier: Modifier,
    modifier: Modifier = Modifier,
    onFocusWithin: (Boolean) -> Unit = {},
    bottomPadding: Dp? = null,
    below: @Composable () -> Unit = {},
) {
    val sizes = rememberJellytipSizes()
    val body =
        MaterialTheme.typography.bodyMedium.copy(
            fontSize = sizes.sp(com.github.damontecres.wholphin.jellytip.JellytipLayout.MIN_TEXT_PX),
            lineHeight = sizes.sp(com.github.damontecres.wholphin.jellytip.JellytipLayout.MIN_TEXT_PX * 1.35f),
            shadow = TEXT_SHADOW,
        )
    val quiet = MaterialTheme.colorScheme.onSurface

    Box(modifier = modifier, contentAlignment = Alignment.BottomStart) {
        Column(
            verticalArrangement = Arrangement.spacedBy(sizes.px(JellytipHomeTokens.DETAILS_GAP_PX)),
            modifier =
                Modifier
                    .onFocusChanged { onFocusWithin(it.hasFocus) }
                    .padding(
                        start = (sizes.px(JellytipHomeTokens.DETAILS_LEFT_PX) - 72.dp).coerceAtLeast(0.dp) + 16.dp,
                        bottom = bottomPadding ?: sizes.px(JellytipHomeTokens.DETAILS_BOTTOM_PX),
                    ),
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(sizes.px(JellytipHomeTokens.DETAILS_GAP_PX)),
                modifier = Modifier.width(sizes.px(JellytipHomeTokens.DETAILS_WIDTH_PX)),
            ) {
                DetailsTitle(hero, sizes)
                hero.subtitle?.let {
                    Text(
                        text = it,
                        style = body,
                        fontWeight = FontWeight.SemiBold,
                        color = quiet,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                hero.statusLine?.let {
                    Text(
                        text = it,
                        style = body,
                        color = quiet.copy(alpha = 0.9f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                // Info line: year · rating · runtime · premium formats · genres, then quiet file-detail badges.
                val info = hero.infoText
                val badges = hero.badges
                if (info.isNotEmpty() || badges.isNotEmpty() || hero.sourceBadge != null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(sizes.px(8f)),
                    ) {
                        if (info.isNotEmpty()) {
                            Text(
                                text = info,
                                style = body,
                                color = quiet.copy(alpha = 0.9f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                        }
                        badges.forEach { Badge(it, sizes) }
                        hero.sourceBadge?.let { Badge(it, sizes) }
                    }
                }

                hero.note?.let {
                    Text(
                        text = it,
                        style = body,
                        color = quiet.copy(alpha = 0.9f),
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                // Second dim line: director and country
                hero.dimLine?.let { dim ->
                    Text(
                        text = dim,
                        style = body,
                        color = quiet.copy(alpha = 0.6f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                hero.audienceLine?.let {
                    Text(
                        text = it,
                        style = body,
                        color = quiet.copy(alpha = com.github.damontecres.wholphin.jellytip.JellytipLayout.TEXT_ALPHA),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                hero.overview?.let { overview ->
                    val source = remember { MutableInteractionSource() }
                    val focused by source.collectIsFocusedAsState()
                    Text(
                        text = overview.replace('\n', ' '),
                        style = body,
                        color = quiet.copy(alpha = if (focused) 1f else 0.85f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .background(
                                    if (focused) Color.White.copy(alpha = 0.12f) else Color.Transparent,
                                    RoundedCornerShape(sizes.px(4f)),
                                ).clickable(interactionSource = source, indication = null, onClick = onOverview),
                    )
                }

                hero.scores?.let {
                    MarkText(
                        text = it,
                        style = body,
                        color = quiet.copy(alpha = 0.85f),
                    )
                }

                HeroActionRow(actions, trailers, onTrailer, buttonRowModifier)
            }
            below()
        }
    }
}

@Composable
private fun DetailsTitle(
    hero: JellytipDetailsHero,
    sizes: JellytipSizes,
) {
    val logoUrl = hero.logoUrl
    var logoFailed by remember(logoUrl) { mutableStateOf(false) }
    if (logoUrl != null && !logoFailed) {
        AsyncImage(
            model = logoUrl,
            contentDescription = hero.title,
            contentScale = ContentScale.Fit,
            alignment = Alignment.BottomStart,
            colorFilter = JellytipLogoTint.filterForIds(logoUrl, hero.logoStyleIds),
            onError = { logoFailed = true },
            // Tall/narrow logos render tiny and unreadable; typeset the title instead
            onSuccess = { state ->
                val image = state.result.image
                if (image.height > image.width * 0.6f) {
                    logoFailed = true
                } else {
                    JellytipLogoTint.inspect(logoUrl, image)
                }
            },
            modifier =
                Modifier
                    .width(sizes.px(JellytipHomeTokens.LOGO_MAX_W_PX))
                    .heightIn(max = sizes.px(JellytipHomeTokens.LOGO_MAX_H_PX)),
        )
    } else {
        Text(
            text = hero.title ?: "",
            color = MaterialTheme.colorScheme.onSurface,
            fontFamily = JellytipFontFamily,
            fontWeight = FontWeight.Medium,
            fontSize = sizes.sp(JellytipHomeTokens.DETAILS_TITLE_PX),
            lineHeight = sizes.sp(JellytipHomeTokens.DETAILS_TITLE_PX * 1.05f),
            style = MaterialTheme.typography.headlineMedium.copy(shadow = TEXT_SHADOW),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun Badge(
    text: String,
    sizes: JellytipSizes,
) {
    Box(
        Modifier
            .background(Color.White.copy(alpha = 0.16f), RoundedCornerShape(sizes.px(6f)))
            .padding(horizontal = sizes.px(8f)),
    ) {
        Text(
            text = text,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f),
            fontSize = sizes.sp(com.github.damontecres.wholphin.jellytip.JellytipLayout.MIN_TEXT_PX),
            maxLines = 1,
        )
    }
}

/**
 * The System 2030 hero action row: the primary Play pill, then round icon buttons for My list (+ / ✓), Trailer (only when
 * one exists) and More (⋯, which opens the CinemaSheet). The same on every details page whatever the source.
 *
 * D-pad: first focus is Play (else the first button); Left / Right along the buttons; after the CinemaSheet closes (Back)
 * focus returns to ⋯.
 */
@Composable
private fun HeroActionRow(
    actions: JellytipHeroActions,
    trailers: List<Trailer>,
    onTrailer: (Trailer) -> Unit,
    rowModifier: Modifier,
) {
    // Trailer plays directly: the page's own trailer action, else the local one, else the first remote one. No chooser.
    val trailer = remember(trailers) { trailers.filterIsInstance<LocalTrailer>().firstOrNull() ?: trailers.firstOrNull() }
    val trailerAction: (() -> Unit)? = actions.onTrailer ?: trailer?.let { t -> { onTrailer(t) } }
    val playReq = remember { FocusRequester() }
    val myListReq = remember { FocusRequester() }
    val trailerReq = remember { FocusRequester() }
    val moreReq = remember { FocusRequester() }
    val shown =
        listOfNotNull(
            HERO_PLAY.takeIf { actions.onPlay != null },
            HERO_MYLIST.takeIf { actions.myListOn != null },
            HERO_TRAILER.takeIf { trailerAction != null },
            HERO_MORE.takeIf { actions.onMore != null },
        )
    var last by remember { mutableStateOf(HERO_PLAY) }
    val fallback =
        when (last.takeIf { it in shown } ?: shown.firstOrNull()) {
            HERO_MYLIST -> myListReq
            HERO_TRAILER -> trailerReq
            HERO_MORE -> moreReq
            else -> playReq
        }
    // ⋯ opened the CinemaSheet (its own window): when this window has focus again (Back / a line picked), focus goes back to ⋯
    var moreOpened by remember { mutableStateOf(false) }
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(windowFocused) {
        if (windowFocused && moreOpened) {
            moreOpened = false
            withFrameNanos { }
            moreReq.tryRequestFocus()
        }
    }
    fun Modifier.heroButton(id: String): Modifier =
        onFocusChanged {
            if (it.hasFocus) {
                last = id
                if (id != HERO_MORE) moreOpened = false
            }
        }
    Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier =
            rowModifier
                .focusGroup()
                .focusRestorer(fallback)
                .padding(top = 6.dp)
                .testTag("hero-actions"),
    ) {
        val onPlay = actions.onPlay
        if (onPlay != null) {
            PlayPill(
                label = actions.playLabel ?: stringResource(R.string.play),
                onClick = onPlay,
                icon = actions.playIcon,
                modifier = Modifier.focusRequester(playReq).heroButton(HERO_PLAY).testTag("hero-play"),
            )
        }
        val myListOn = actions.myListOn
        if (myListOn != null) {
            RoundActionButton(
                icon = if (myListOn) Icons.Filled.Check else Icons.Filled.Add,
                text = null,
                contentDescription = if (myListOn) "Remove from My list" else "Add to My list",
                onClick = actions.onMyList,
                modifier = Modifier.focusRequester(myListReq).heroButton(HERO_MYLIST).testTag("hero-mylist"),
            )
        }
        // A film-strip glyph, never a second play triangle next to Play. No trailer = no button.
        if (trailerAction != null) {
            RoundActionButton(
                icon = null,
                text = stringResource(R.string.fa_film),
                fontAwesome = true,
                contentDescription = stringResource(R.string.jellytip_trailer),
                onClick = trailerAction,
                modifier = Modifier.focusRequester(trailerReq).heroButton(HERO_TRAILER).testTag("hero-trailer"),
            )
        }
        val onMore = actions.onMore
        if (onMore != null) {
            RoundActionButton(
                icon = null,
                text = "⋯",
                contentDescription = stringResource(R.string.jellytip_more),
                onClick = {
                    moreOpened = true
                    onMore()
                },
                modifier = Modifier.focusRequester(moreReq).heroButton(HERO_MORE).testTag("hero-more"),
            )
        }
    }
}

private const val HERO_PLAY = "play"
private const val HERO_MYLIST = "mylist"
private const val HERO_TRAILER = "trailer"
private const val HERO_MORE = "more"

/** The 2030 hero tokens (as the Home stage's, ui/theme/colors/Jellytip2030ThemeColors.kt and the web tokens.css). */
private object HeroTokens {
    val Void = Color(0xFF08080A)
    val Ivory = Color(0xFFF2F0EC)
    /** The focused Play pill: a warmer ivory than the text, so focus reads at a glance. */
    val WarmIvory = Color(0xFFF7EAD2)
    val PillRest = Color(0x29F2F0EC)
    val Hairline = Color(0x24FFFFFF)
    val ROUND = 40.dp
}

/** The primary Play pill: glass + ivory text at rest, warm-ivory fill and a lift when focused. */
@Composable
private fun PlayPill(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: Boolean = true,
) {
    val pill = RoundedCornerShape(8.dp)
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(pill),
        scale = ClickableSurfaceDefaults.scale(focusedScale = JellytipFocus.SCALE),
        colors =
            ClickableSurfaceDefaults.colors(
                containerColor = HeroTokens.PillRest,
                contentColor = HeroTokens.Ivory,
                focusedContainerColor = HeroTokens.WarmIvory,
                focusedContentColor = HeroTokens.Void,
            ),
        border =
            ClickableSurfaceDefaults.border(
                border = Border(BorderStroke(1.dp, HeroTokens.Hairline), shape = pill),
                focusedBorder = Border(BorderStroke(2.dp, HeroTokens.Ivory), inset = (-3).dp, shape = pill),
            ),
        glow = ClickableSurfaceDefaults.glow(focusedGlow = Glow(HeroTokens.WarmIvory.copy(alpha = 0.45f), 12.dp)),
        modifier = modifier.height(HeroTokens.ROUND),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.align(Alignment.Center).padding(horizontal = 18.dp),
        ) {
            if (icon) Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
            Text(label, fontFamily = JellytipFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1)
        }
    }
}

@Composable
private fun RoundActionButton(
    icon: ImageVector?,
    text: String?,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    /** [text] is a Font Awesome glyph. */
    fontAwesome: Boolean = false,
) {
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(CircleShape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = JellytipFocus.SCALE),
        colors =
            ClickableSurfaceDefaults.colors(
                containerColor = Color.Black.copy(alpha = 0.35f),
                contentColor = HeroTokens.Ivory,
                focusedContainerColor = JellytipSurfaceFocus.Pastel,
                focusedContentColor = JellytipSurfaceFocus.Ink,
            ),
        border =
            ClickableSurfaceDefaults.border(
                border = Border(BorderStroke(1.dp, HeroTokens.Hairline), shape = CircleShape),
                focusedBorder = Border(BorderStroke(2.dp, HeroTokens.Ivory), inset = (-3).dp, shape = CircleShape),
            ),
        modifier = modifier.size(HeroTokens.ROUND).semantics { this.contentDescription = contentDescription },
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.align(Alignment.Center).size(20.dp))
        } else if (text != null) {
            Text(
                text,
                fontFamily = if (fontAwesome) FontAwesome else JellytipFontFamily,
                fontWeight = if (fontAwesome) null else FontWeight.SemiBold,
                fontSize = if (fontAwesome) 17.sp else 18.sp,
                modifier = Modifier.align(Alignment.Center),
            )
        }
    }
}

/** Soft shadow under every hero/details text line (about 0 1dp 6dp black at 60% at 1080p on a 2x TV). */
private val TEXT_SHADOW = androidx.compose.ui.graphics.Shadow(Color.Black.copy(alpha = 0.6f), androidx.compose.ui.geometry.Offset(0f, 2f), 12f)
