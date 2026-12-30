package com.github.damontecres.wholphin.jellytip.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.shape.RoundedCornerShape
import com.github.damontecres.wholphin.jellytip.rememberJellytipSizes
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.compose.PlayerSurface
import androidx.media3.ui.compose.SURFACE_TYPE_TEXTURE_VIEW
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.data.model.HomeRowViewOptions
import com.github.damontecres.wholphin.jellytip.JellytipApi
import com.github.damontecres.wholphin.jellytip.JellytipLogoTint
import com.github.damontecres.wholphin.jellytip.JellytipScrim
import com.github.damontecres.wholphin.jellytip.JellytipFocal
import com.github.damontecres.wholphin.jellytip.cache.focalAlignment
import com.github.damontecres.wholphin.jellytip.cache.focalOrigin
import com.github.damontecres.wholphin.jellytip.JellytipExtras
import com.github.damontecres.wholphin.jellytip.JellytipQuote
import com.github.damontecres.wholphin.jellytip.JellytipSettings
import com.github.damontecres.wholphin.jellytip.cache.jellytipHeroItemId
import com.github.damontecres.wholphin.jellytip.specials.Kicker
import com.github.damontecres.wholphin.jellytip.fillFullBleed
import com.github.damontecres.wholphin.jellytip.appendQuoteSource
import com.github.damontecres.wholphin.jellytip.scoreLine as jellytipScoreLine
import com.github.damontecres.wholphin.preferences.PrefContentScale
import com.github.damontecres.wholphin.ui.AspectRatio
import com.github.damontecres.wholphin.ui.components.QuickDetails
import com.github.damontecres.wholphin.ui.components.ViewOptionImageType
import com.github.damontecres.wholphin.ui.components.rememberLogoUrl
import kotlinx.coroutines.delay
import org.jellyfin.sdk.model.api.BaseItemKind
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt

/** System 2030 Obsidian Editorial palette (mirrors web/src/styles/tokens.css). */
object JellytipPalette {
    val Night = Color(0xFF08080A)
    val Jelly = Color(0xFFE2264D)
    val Vanilla = Color(0xFFF2F0EC)
}

/** True inside the Jellytip home page; other screens that reuse the shared row/card code stay stock. */
val LocalJellytipHome = compositionLocalOf { false }

@Composable
fun JellytipHomeTheme(content: @Composable () -> Unit) {
    val base = MaterialTheme.colorScheme
    MaterialTheme(
        colorScheme =
            base.copy(
                border = Color.White,
                onSurface = JellytipPalette.Vanilla,
                onBackground = JellytipPalette.Vanilla,
            ),
        typography = MaterialTheme.typography,
    ) {
        CompositionLocalProvider(LocalJellytipHome provides true, content = content)
    }
}

/** Design tokens for the home hero. Sizes are in physical px at 1080p; edit here only. */
object JellytipHomeTokens {
    // 12 sp floor (design audit 22-Nov, approved): px tokens render at px / 2 sp on the 2x TVs
    const val TEXT_PX = 24
    const val QUOTE_PX = 24 // hero pull-quote (was a touch smaller; now at the 12 sp floor like the other lines)
    const val TITLE_PX = 34
    const val LOGO_MAX_W_PX = 380
    const val LOGO_MAX_H_PX = 150
    // 868 since 22-Nov (was 900): the Home content moved 16 dp right onto the 96 dp line; the hero text must still end before the buttons
    const val TEXT_BLOCK_W_PX = 868
    const val START_PAD_PX = 16
    const val BOTTOM_PAD_PX = 28

    /** The hero button row sits on its own line under the text block: the text block ends this far above its box bottom (the button row 36 dp + at least 12 dp clear at focus scale; the 14 dp bottom pad is shared). */
    const val HERO_BUTTONS_LIFT_DP = 60
    const val HEADER_HEIGHT_FRACTION = 0.56f // rows start here; text block sits at its bottom, above the first row
    const val HERO_HEIGHT_FRACTION = 0.70f

    /** Landscape tile height in dp (~20% smaller than the previous 132) and the gap between tiles; card image requests derive from these. */
    const val LANDSCAPE_CARD_HEIGHT_DP = 106
    const val LANDSCAPE_CARD_SPACING_DP = 12 // 4 dp grid (design audit G3; was 10)
    /** Hero/details clearlogo drawn as a solid off-white silhouette so it never repeats the coloured logo on the tile. Flip to false to restore. */
    const val WHITE_LOGO = true
    val LOGO_TINT = Color(0xFFF2F2F0)
    const val VIGNETTE_ALPHA = 0.78f
    const val RAIL_SCRIM_ALPHA = 0.55f

    /**
     * Home hero Ken Burns drift (graphicsLayer scale/translate only, no re-layout). ON for now: Ricki decides later whether
     * to drop it. Flip [KEN_BURNS_ENABLED] to false to hold the still; [KEN_BURNS_MS] is the drift duration.
     */
    const val KEN_BURNS_ENABLED = true
    const val KEN_BURNS_MS = 24_000

    /** Cross-fade between two hero stills (was 700 ms; two full-screen bitmaps are live during it). */
    const val HERO_CROSSFADE_MS = 300

    /** Rest time before a muted trailer replaces the still (home hero and details). */
    const val TRAILER_DELAY_MS = 6_000L

    /** Rest time before the home hero starts its muted trailer (details keeps [TRAILER_DELAY_MS]). */
    const val HOME_TRAILER_DELAY_MS = 2_500L

    // Details page (shares TEXT_PX / TITLE-less logo box above)
    const val BADGE_PX = 24
    const val CARD_SUBTITLE_PX = 24
    const val DETAILS_TITLE_PX = 64
    const val DETAILS_GAP_PX = 14
    const val DETAILS_LEFT_PX = 96
    const val DETAILS_BOTTOM_PX = 84
    const val DETAILS_WIDTH_PX = 820
}

private const val BACKDROP_DEBOUNCE_MS = 250L
private const val SETTLE_EXTRAS_MS = 600L
private const val QUOTE_MAX_CHARS = 120
/** Slow zoom about the focal point; capped at 5% so the hero is never heavily enlarged. */
const val KEN_BURNS_MAX_ZOOM = 0.05f
private const val KEN_BURNS_MS = JellytipHomeTokens.KEN_BURNS_MS

/**
 * Rows still on the stock defaults become landscape stills with titles; anything the user customised is untouched.
 */
fun jellytipRowOptions(options: HomeRowViewOptions): HomeRowViewOptions =
    if (options == HomeRowViewOptions()) {
        options.copy(
            heightDp = JellytipHomeTokens.LANDSCAPE_CARD_HEIGHT_DP,
            spacing = JellytipHomeTokens.LANDSCAPE_CARD_SPACING_DP,
            aspectRatio = AspectRatio.WIDE,
            contentScale = PrefContentScale.CROP,
            imageType = ViewOptionImageType.THUMB, // swapped for the backdrop in the card
            showTitles = true,
            useSeries = false,
            episodeAspectRatio = AspectRatio.WIDE,
            episodeContentScale = PrefContentScale.CROP,
        )
    } else {
        options
    }

/** Full-bleed hero behind the top of the home page; draws its own night fill so the stock backdrop never shows. */
@Composable
fun JellytipHomeHero(
    item: BaseItem?,
    hasFocus: Boolean,
    modifier: Modifier = Modifier,
    viewModel: JellytipHomeViewModel = hiltViewModel(),
) {
    val settings by viewModel.settings.collectAsState(JellytipSettings())
    // One source for the hero Sound button's label and the next trailer: ui.heroSound or the trailer-sound setting
    val heroPrefSound = com.github.damontecres.wholphin.jellytip.me.JellytipMe.prefs.collectAsState().value?.heroSound == true
    androidx.compose.runtime.SideEffect { JellytipTrailerControl.heroSoundSetting = heroPrefSound || settings.trailerSound }
    val appContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
    LaunchedEffect(Unit) {
        delay(15_000) // home browsing settles first; the ~3 MB download is for tomorrow's launch
        viewModel.refreshIntro(com.github.damontecres.wholphin.jellytip.splash.JellytipIntroCache.dir(appContext))
    }

    var resumed by remember { mutableStateOf(true) }
    LifecycleResumeEffect(Unit) {
        resumed = true
        onPauseOrDispose { resumed = false }
    }

    // Backdrop follows focus with a short debounce; keep the last image when the new item has none
    var shown by remember { mutableStateOf<BaseItem?>(null) }
    LaunchedEffect(item?.id) {
        if (item != null) {
            if (shown != null) delay(BACKDROP_DEBOUNCE_MS)
            shown = item
        }
    }
    var lastUrl by remember { mutableStateOf<String?>(null) }
    var lastFocal by remember { mutableStateOf<JellytipFocal?>(null) }
    // Hero photo comes from the companion (differs from the tile art); until it answers, show a non-tile backdrop and upgrade
    val heroIndex by produceState<Int?>(null, shown?.id) {
        val target = shown
        value = null
        if (target != null) value = JellytipApi.shared?.peekHeroIndex(jellytipHeroItemId(target)) ?: viewModel.heroIndex(target)
    }
    val pick = remember(shown?.id, heroIndex) { shown?.let { viewModel.heroPick(it, heroIndex) } }
    val url = pick?.url
    if (url != null && (url != lastUrl || pick.focal != lastFocal)) {
        lastUrl = url
        lastFocal = pick.focal
    }

    // Trailer: only after focus has rested on the same card. State lives in JellytipTrailerControl so OK presses can drive it.
    // Owner 2-Dec: the carousel no longer blocks the hero trailer; it plays muted once Home has rested (see JellytipHeroRest).
    // That at-rest preview (carousel turning by itself) is skipped under system "reduce motion"; the autoplay setting still rules.
    val reducedMotion = remember { com.github.damontecres.wholphin.jellytip.JellytipSession.reducedMotion(appContext) }
    // The in-app screensaver covers Home: nothing plays behind it (and a playing trailer stops, see canKeep)
    val screensaverUp by viewModel.screensaverUp.collectAsState(false)
    val trailerWanted =
        hasFocus && resumed && !JellytipAmbient.covered && !screensaverUp && settings.trailerAutoplay && !JellytipTrailerControl.specialVideoFocused &&
            (!JellytipHeroCarousel.holdAutoplay || !reducedMotion)
    // Home hidden, focus off the page (drawer), a video special or the screensaver: the hero trailer stops, whatever else holds
    val canKeep = JellytipTrailerControl.heroMayPlay(hasFocus, resumed, JellytipTrailerControl.specialVideoFocused) && !screensaverUp
    LaunchedEffect(canKeep) { if (!canKeep) JellytipTrailerControl.stopIfOwner(null) }
    // A muted (autoplay) hero trailer stops under a cover; one with sound (Trailer button, Sound) was asked for and stays
    val covered = JellytipAmbient.covered
    LaunchedEffect(covered) {
        if (covered && JellytipTrailerControl.isHeroPlaying && !JellytipTrailerControl.sound) JellytipTrailerControl.stopIfOwner(null)
    }
    LaunchedEffect(item?.id, trailerWanted, canKeep) {
        // This item's trailer with sound (Trailer button, Sound) outlives only the carousel's autoplay hold
        val mine = item != null && JellytipTrailerControl.isHeroPlaying && JellytipTrailerControl.itemId == item.id
        if (JellytipTrailerControl.keepHeroTrailer(mine, JellytipTrailerControl.sound, canKeep)) return@LaunchedEffect
        // A special's video (Trailer Break, Closet Picks) is not the hero's to stop
        JellytipTrailerControl.stopIfOwner(null)
        if (item == null) return@LaunchedEffect
        delay(JellytipHomeTokens.HOME_TRAILER_DELAY_MS)
        // At rest = no key press for that same delay: a press restarts the wait (a key never stops a trailer already playing)
        suspend fun awaitRest() {
            while (true) {
                val left =
                    JellytipHeroRest.restRemainingMs(
                        android.os.SystemClock.uptimeMillis(),
                        JellytipHeroRest.lastKeyAt,
                        JellytipHomeTokens.HOME_TRAILER_DELAY_MS,
                    )
                if (left <= 0L) break
                delay(left)
            }
        }
        awaitRest()
        // Looked up after the rest either way: the hero's Trailer button shows only when there is one
        val found = viewModel.localTrailer(item) ?: return@LaunchedEffect
        JellytipTrailerControl.noteHeroTrailer(item.id)
        if (!trailerWanted || JellytipTrailerControl.isHeroPlaying) return@LaunchedEffect
        // One connection: a hero trailer is a library clip, never an IPTV provider stream
        if (!JellytipHeroRest.trailerUrlAllowed(found.first)) return@LaunchedEffect
        // Idle Home must not chain trailers all night: a few at rest, then nothing until the next key press
        if (!JellytipHeroRest.mayAutoplay(JellytipHeroRest.restTrailers, screensaverUp)) return@LaunchedEffect
        val window = viewModel.trailerWindow(item)
        // The lookup can wait a moment: a key press meanwhile restarts the rest, and the Trailer button may have started this trailer
        awaitRest()
        if (JellytipTrailerControl.isHeroPlaying) return@LaunchedEffect
        // The carousel is turning by itself (Home at rest on the top row): a MUTED preview, whatever the sound setting says (only
        // the Sound button's explicit choice turns it on). Otherwise as before: the ui.heroSound / trailer-sound settings.
        val sound =
            if (JellytipHeroCarousel.holdAutoplay) {
                JellytipTrailerControl.heroSoundChoice == true
            } else {
                JellytipTrailerControl.heroSoundChoice ?: JellytipTrailerControl.heroSoundSetting
            }
        JellytipHeroRest.noteRestTrailer()
        JellytipTrailerControl.start(item, found.first, found.second, sound = sound, autoplay = true, startMs = window?.first, endMs = window?.second)
    }
    // The Trailer button (an explicit OK): this item's trailer with sound, whatever the autoplay rule says
    val trailerRequest = JellytipTrailerControl.heroTrailerRequest
    LaunchedEffect(trailerRequest) {
        val wanted = trailerRequest ?: return@LaunchedEffect
        val target = item?.takeIf { it.id == wanted }
        val found = target?.let { viewModel.localTrailer(it) }
        if (target != null && found != null) JellytipTrailerControl.start(target, found.first, found.second, sound = true, autoplay = false)
        // Cleared last: clearing first would cancel this effect if the lookup suspended
        if (JellytipTrailerControl.heroTrailerRequest == wanted) JellytipTrailerControl.heroTrailerRequest = null
    }
    DisposableEffect(Unit) { onDispose { JellytipTrailerControl.stop() } }
    val trailerUrl = JellytipTrailerControl.url

    // System animations off (animator scale 0): no Ken Burns drift, no hero crossfade (reducedMotion is read above)
    // The scrim strength steps to each still's target (baked: an animated strength would re-bake every frame); the
    // 300 ms hero crossfade covers the step
    val scrimTarget = JellytipScrim.strength(lastUrl)
    Box(modifier = modifier.fillMaxSize().fillFullBleed().background(JellytipPalette.Night)) {
        // Clip: the Ken Burns zoom would otherwise bleed unfaded past the hero's bottom edge (the stray grey line)
        Box(Modifier.fillMaxWidth().fillMaxHeight(JellytipHomeTokens.HERO_HEIGHT_FRACTION).clipToBounds()) {
            // A live-game slide covers the hero: no still / Ken Burns drawn under it (weak TV GPUs)
            if (!JellytipHeroCarousel.matchCovers) {
                Crossfade(
                    targetState = lastUrl,
                    animationSpec = if (reducedMotion) snap<Float>() else tween<Float>(JellytipHomeTokens.HERO_CROSSFADE_MS),
                    modifier = Modifier.fillMaxSize(),
                    label = "jellytip-home-still",
                ) { u -> if (u != null) HomeKenBurns(u, lastFocal, running = trailerUrl == null && JellytipAmbient.allowed(resumed, reducedMotion) && JellytipHomeTokens.KEN_BURNS_ENABLED) }
            }

            var usedPlayer by remember { mutableStateOf(false) }
            if (trailerUrl != null) usedPlayer = true
            // Release the decoder after 2 min without a trailer
            LaunchedEffect(trailerUrl, usedPlayer) {
                if (trailerUrl == null && usedPlayer) {
                    delay(HERO_PLAYER_IDLE_MS)
                    usedPlayer = false
                }
            }
            if (usedPlayer) {
                HeroTrailer(
                    url = trailerUrl,
                    sound = JellytipTrailerControl.sound,
                    httpClient = viewModel.httpClient,
                    onEnded = { JellytipTrailerControl.stop() },
                    drawSurface = JellytipTrailerControl.owner == null,
                )
            }
            // One draw node for the rail strip, the corner vignette and the bottom fade (was three full-size boxes)
            HeroScrims(scrimTarget)
        }
    }
}

private const val HERO_PLAYER_IDLE_MS = 120_000L

/**
 * The hero's three gradients (nav-rail strip, soft bottom-left vignette, bottom fade into the rows), same stops and order
 * as before, baked into bitmaps (perf: three full-screen gradient rects cost ~20 ms of GPU per frame on the TV; a bitmap
 * blit ~1 ms). Rail + fade never change: baked once per size. The vignette follows [scrim] (quantised to 1/20), baked at
 * half resolution (a smooth radial, upscaled with filtering) so a hero change re-bakes one small bitmap.
 */
@Composable
private fun HeroScrims(scrim: Float) {
    val step = (scrim * SCRIM_STEPS).roundToInt()
    val stepState = androidx.compose.runtime.rememberUpdatedState(step)
    val density = LocalDensity.current
    Box(
        Modifier
            .fillMaxSize()
            .jellytipBakedGradients(key = { stepState.value }, scale = 0.5f) { size, k ->
                val s = ((k as? Int) ?: 0) / SCRIM_STEPS.toFloat()
                listOf(
                    BakedGradient(
                        Brush.radialGradient(
                            0f to JellytipPalette.Night.copy(alpha = JellytipScrim.lerp(JellytipHomeTokens.VIGNETTE_ALPHA, 0.94f, s)),
                            0.55f to JellytipPalette.Night.copy(alpha = JellytipScrim.lerp(0.40f, 0.80f, s)),
                            1f to Color.Transparent,
                            center = androidx.compose.ui.geometry.Offset(0f, size.height),
                            radius = JellytipScrim.lerp(1400f, 2100f, s),
                        ),
                        size,
                    ),
                )
            },
    )
    Box(
        Modifier
            .fillMaxSize()
            .jellytipBakedGradients(key = { 0 }) { size, _ ->
                val railW = with(density) { 96.dp.toPx() }.coerceAtMost(size.width)
                listOf(
                    // The gradient must span the strip itself (startX..endX), else it is cut at 96 dp while still ~half opaque
                    BakedGradient(
                        Brush.horizontalGradient(
                            0f to JellytipPalette.Night.copy(alpha = JellytipHomeTokens.RAIL_SCRIM_ALPHA),
                            1f to Color.Transparent,
                            startX = 0f,
                            endX = railW,
                        ),
                        androidx.compose.ui.geometry.Size(railW, size.height),
                    ),
                    BakedGradient(
                        Brush.verticalGradient(
                            0f to JellytipPalette.Night.copy(alpha = 0.30f),
                            0.30f to Color.Transparent,
                            0.60f to JellytipPalette.Night.copy(alpha = 0.40f),
                            0.9f to JellytipPalette.Night,
                        ),
                        size,
                    ),
                )
            },
    )
}

private const val SCRIM_STEPS = 20

/** Ramps [player]'s volume to [target] over [ms] (cancellable; the last value sticks). */
private suspend fun fadeVolume(
    player: androidx.media3.common.Player,
    target: Float,
    ms: Int,
) {
    val from = player.volume
    if (from == target) return
    val steps = (ms / 25).coerceAtLeast(1)
    for (i in 1..steps) {
        player.volume = from + (target - from) * i / steps
        delay(25)
    }
    player.volume = target
}

@Composable
private fun HomeKenBurns(
    url: String,
    focal: JellytipFocal?,
    running: Boolean = true,
) {
    val progress = remember(url) { Animatable(0f) }
    // Paused (not restarted) while a trailer plays or Home is not resumed: resume with the time left
    LaunchedEffect(url, running) {
        if (!running) return@LaunchedEffect
        val left = (KEN_BURNS_MS * (1f - progress.value)).toInt()
        if (left > 0) progress.animateTo(1f, tween(left, easing = LinearEasing))
    }
    val direction = if (abs(url.hashCode()) % 2 == 0) 1f else -1f
    // Same size and scale as HomeImagePrefetcher.loadHero, so the display hits the prefetched bitmap in memory
    val context = LocalContext.current
    val request =
        remember(url) {
            coil3.request.ImageRequest
                .Builder(context)
                .data(url)
                .size(
                    com.github.damontecres.wholphin.jellytip.cache.HERO_BACKDROP_MAX_WIDTH,
                    com.github.damontecres.wholphin.jellytip.cache.HERO_BACKDROP_MAX_HEIGHT,
                ).scale(coil3.size.Scale.FILL)
                .build()
        }
    AsyncImage(
        model = request,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        alignment = focalAlignment(focal),
        onSuccess = { JellytipScrim.inspect(url, it.result.image) },
        modifier =
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    transformOrigin = focalOrigin(focal)
                    val p = progress.value
                    val scale = 1f + KEN_BURNS_MAX_ZOOM * p
                    scaleX = scale
                    scaleY = scale
                    translationX = direction * size.width * 0.010f * (p - 0.5f)
                },
    )
}

/** One ExoPlayer for the whole home page, created on first use and re-pointed at each trailer. */
@Composable
private fun HeroTrailer(
    url: String?,
    sound: Boolean,
    httpClient: okhttp3.OkHttpClient,
    onEnded: () -> Unit,
    drawSurface: Boolean = true,
) {
    val context = LocalContext.current
    var firstFrame by remember { mutableStateOf(false) }
    // The studio-logo skip happens once per trailer: reset when a new url is set below
    val skippedState = remember { booleanArrayOf(false) }
    val player =
        remember {
            ExoPlayer
                .Builder(context)
                .setMediaSourceFactory(DefaultMediaSourceFactory(OkHttpDataSource.Factory(httpClient)))
                .build()
                .apply { repeatMode = Player.REPEAT_MODE_OFF }
        }
    val currentOnEnded by rememberUpdatedState(onEnded)
    DisposableEffect(player) {
        val listener =
            object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    // No known start (or a wrong one): the fixed skip, once per trailer, when the duration is known. Never for a
                    // special's clip or a trailer an OK started (autoplay = false)
                    if (playbackState == Player.STATE_READY && !skippedState[0]) {
                        skippedState[0] = true
                        JellytipHeroRest
                            .correctionMs(JellytipTrailerControl.autoplay, JellytipTrailerControl.startMs, player.duration)
                            ?.let { player.seekTo(it) }
                    }
                    com.github.damontecres.wholphin.jellytip.debug.JellytipTrace.player(
                        JellytipTrailerControl.owner?.let { "special:$it" } ?: "hero",
                        "state=$playbackState item=${JellytipTrailerControl.itemId}",
                    )
                    if (playbackState == Player.STATE_ENDED) currentOnEnded()
                }

                override fun onRenderedFirstFrame() {
                    firstFrame = true
                }

                override fun onPlayerError(error: PlaybackException) {
                    currentOnEnded()
                }
            }
        player.addListener(listener)
        JellytipTrailerControl.player = player
        onDispose {
            if (JellytipTrailerControl.player === player) JellytipTrailerControl.player = null
            player.removeListener(listener)
            player.release()
            // The home player is gone: no trailer is playing any more, so Back on the next page is a plain Back
            // (a stale "playing with sound" state used to turn it into "mute")
            JellytipTrailerControl.stop()
        }
    }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    // The end cards: a stop at that point of THIS trailer, dropped as soon as another one loads. Not a clip: asking for the sound lifts it
    val endStop = remember { arrayOfNulls<androidx.media3.exoplayer.PlayerMessage>(1) }
    LaunchedEffect(url, JellytipTrailerControl.run) {
        firstFrame = false
        endStop[0]?.cancel()
        endStop[0] = null
        if (url != null) {
            skippedState[0] = false
            // Opens AT the start, so the first picture is footage and never the rating card
            val end = JellytipHeroRest.endAtMs(JellytipTrailerControl.autoplay, JellytipTrailerControl.startMs, JellytipTrailerControl.endMs)
            player.setMediaItem(MediaItem.fromUri(url), JellytipHeroRest.openAtMs(JellytipTrailerControl.autoplay, JellytipTrailerControl.startMs))
            player.playWhenReady = true
            player.prepare()
            if (end != null) {
                val mine = JellytipTrailerControl.run
                endStop[0] =
                    player
                        .createMessage { _, _ -> if (!JellytipTrailerControl.playWhole && JellytipTrailerControl.run == mine) currentOnEnded() }
                        .setLooper(android.os.Looper.getMainLooper())
                        .setPosition(end)
                        .send()
            }
        } else {
            // Focus left the hero or the item changed: fade the sound out (250 ms) before stopping. Never behind another
            // screen: when Home isn't resumed (app hidden, Google home) it stops at once.
            if (player.volume > 0f && lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) fadeVolume(player, 0f, 250)
            player.stop()
            player.clearMediaItems()
        }
    }
    // Sound on / off (OK on the trailer, the hero Sound button, Back) fades in 400 ms / out 250 ms
    LaunchedEffect(sound) { fadeVolume(player, if (sound) 1f else 0f, if (sound) 400 else 250) }
    val alphaState =
        animateFloatAsState(
            targetValue = if (url != null && firstFrame) 1f else 0f,
            animationSpec = tween(if (url != null) 800 else 150),
            label = "jellytip-home-trailer-alpha",
        )
    val showSurface by remember(url) { derivedStateOf { url != null || alphaState.value > 0f } }
    // A special that took the player over draws it in its own frame; two surfaces would fight over the decoder output
    if (drawSurface && showSurface) {
        PlayerSurface(
            player = player,
            surfaceType = SURFACE_TYPE_TEXTURE_VIEW,
            modifier = Modifier.fillMaxSize().graphicsLayer { alpha = alphaState.value },
        )
    }
}

private data class HeaderChips(
    val scores: List<String>,
    val mine: String?,
)

/** Small, quiet text block, bottom-left: logo or title, one metadata line, one-line overview, one score line. */
@Composable
fun JellytipHomeHeader(
    item: BaseItem?,
    showLogo: Boolean,
    modifier: Modifier = Modifier,
    viewModel: JellytipHomeViewModel = hiltViewModel(),
) {
    val screenHeight = LocalConfiguration.current.screenHeightDp
    val density = LocalDensity.current
    val isEpisodic = item?.type == BaseItemKind.EPISODE || item?.type == BaseItemKind.SEASON
    val title = if (isEpisodic) item?.data?.seriesName else item?.title
    val subtitle = if (isEpisodic) item?.name else null

    val extras by produceState<Pair<UUID, JellytipExtras?>?>(null, item?.id) {
        val target = item
        if (target == null || (target.type != BaseItemKind.MOVIE && target.type != BaseItemKind.SERIES)) {
            value = null
        } else {
            delay(SETTLE_EXTRAS_MS)
            value = target.id to viewModel.getExtras(target)
        }
    }
    val scoreLine =
        remember(extras, item?.id) { jellytipScoreLine(extras?.takeIf { it.first == item?.id }?.second) }
    // Pull-quote waits for the score line so the block grows once, not twice
    val quote by produceState<Pair<UUID, JellytipQuote?>?>(null, extras) {
        val (id, _) = extras ?: return@produceState
        val target = item?.takeIf { it.id == id } ?: return@produceState
        value = id to JellytipApi.shared?.getQuote(target)?.takeIf { it.text.length <= QUOTE_MAX_CHARS }
    }
    val heroQuote = quote?.takeIf { it.first == item?.id }?.second

    with(density) {
        val textSize = JellytipHomeTokens.TEXT_PX.toSp()
        val quiet = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f)
        // Soft shadow on every hero text line so it stays legible over bright art
        val shadow = Shadow(Color.Black.copy(alpha = 0.6f), Offset(0f, 1.dp.toPx()), 6.dp.toPx())
        Box(
            modifier = modifier.fillMaxWidth().height((screenHeight * JellytipHomeTokens.HEADER_HEIGHT_FRACTION).dp),
            contentAlignment = Alignment.BottomStart,
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier =
                    Modifier
                        .padding(
                            start = JellytipHomeTokens.START_PAD_PX.toDp(),
                            bottom = JellytipHomeTokens.BOTTOM_PAD_PX.toDp(),
                        ).width(JellytipHomeTokens.TEXT_BLOCK_W_PX.toDp()),
            ) {
                val logoUrl = rememberLogoUrl(item)
                var logoFailed by remember(logoUrl) { mutableStateOf(false) }
                if (showLogo && logoUrl != null && !logoFailed) {
                    AsyncImage(
                        model = logoUrl,
                        contentDescription = title,
                        contentScale = ContentScale.Fit,
                        alignment = Alignment.CenterStart,
                        colorFilter = JellytipLogoTint.filter(logoUrl, item),
                        onSuccess = { JellytipLogoTint.inspect(logoUrl, it.result.image) },
                        onError = { logoFailed = true },
                        modifier =
                            Modifier
                                .widthIn(max = JellytipHomeTokens.LOGO_MAX_W_PX.toDp())
                                .heightIn(max = JellytipHomeTokens.LOGO_MAX_H_PX.toDp())
                                .height(JellytipHomeTokens.LOGO_MAX_H_PX.toDp()),
                    )
                } else {
                    Text(
                        text = title ?: "",
                        style = MaterialTheme.typography.headlineMedium.copy(shadow = shadow),
                        fontSize = JellytipHomeTokens.TITLE_PX.toSp(),
                        fontWeight = FontWeight.Medium,
                        color = JellytipPalette.Vanilla,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodyMedium.copy(shadow = shadow),
                        fontSize = textSize,
                        color = JellytipPalette.Vanilla,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                QuickDetails(
                    item?.ui?.quickDetails,
                    item?.timeRemainingOrRuntime,
                    endsAt = item?.data?.endDate,
                    showRatings = scoreLine == null, // the companion's quiet score line replaces the stock star/tomato ratings
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontSize = textSize, shadow = shadow),
                )
                val overview = item?.data?.overview
                if (!overview.isNullOrBlank()) {
                    Text(
                        text = overview,
                        style = MaterialTheme.typography.bodyMedium.copy(shadow = shadow),
                        fontSize = textSize,
                        color = quiet,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (scoreLine != null) {
                    com.github.damontecres.wholphin.jellytip.MarkText(
                        text = scoreLine,
                        style = MaterialTheme.typography.bodyMedium.copy(shadow = shadow),
                        fontSize = textSize,
                        color = JellytipPalette.Vanilla.copy(alpha = 0.9f),
                    )
                }
                if (heroQuote != null) {
                    // Quote and attribution in one block (the RT mark for the Critics Consensus); clipped, never "…"
                    com.github.damontecres.wholphin.jellytip.MarkText(
                        text =
                            androidx.compose.ui.text.buildAnnotatedString {
                                append("\u201C${heroQuote.text}\u201D  ")
                                appendQuoteSource(heroQuote.source, heroQuote.author, heroQuote.mark)
                            },
                        style = MaterialTheme.typography.bodySmall.copy(shadow = shadow, fontStyle = FontStyle.Italic),
                        fontSize = JellytipHomeTokens.QUOTE_PX.toSp(),
                        color = quiet,
                        maxLines = 2, // 120 chars plus the attribution can exceed the 900 px block
                    )
                }
            }
        }
    }
}
