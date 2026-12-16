package com.github.damontecres.wholphin.jellytip

import androidx.compose.ui.BiasAlignment
import com.github.damontecres.wholphin.jellytip.cache.ImagePick
import com.github.damontecres.wholphin.jellytip.cache.focalAlignment
import com.github.damontecres.wholphin.jellytip.cache.focalOrigin
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.unit.em
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.compose.PlayerSurface
import androidx.media3.ui.compose.SURFACE_TYPE_SURFACE_VIEW
import androidx.media3.ui.compose.SURFACE_TYPE_TEXTURE_VIEW
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.data.model.LocalTrailer
import com.github.damontecres.wholphin.data.model.Trailer
import com.github.damontecres.wholphin.jellytip.home.JellytipHomeTokens
import com.github.damontecres.wholphin.ui.components.HeaderUtils
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

private const val KEN_BURNS_MS = 20_000

/**
 * Full-bleed backdrop for movie & series details: slow Ken Burns stills which cross-fade,
 * replaced by a muted trailer when the button row has been focused for a few seconds.
 *
 * Draws nothing if there are no images at all, so the page looks like stock Wholphin.
 *
 * @param buttonRowFocused true while focus is somewhere in the play/buttons row
 */
/** Extends this node over the nav-drawer inset (64dp + 8dp) on the left and the 16dp end padding. */
internal fun Modifier.fillFullBleed(): Modifier =
    layout { measurable, constraints ->
        val start = 72.dp.roundToPx()
        val end = 16.dp.roundToPx()
        val w = constraints.maxWidth + start + end
        val p = measurable.measure(Constraints.fixed(w, constraints.maxHeight))
        layout(constraints.maxWidth, constraints.maxHeight) { p.place(-start, 0) }
    }

@Composable
fun JellytipDetailsBackground(
    item: BaseItem,
    trailers: List<Trailer>,
    buttonRowFocused: Boolean,
    modifier: Modifier = Modifier,
    dimmed: Boolean = false,
    viewModel: JellytipDetailsSource = LocalJellytipDetailsSource.current ?: hiltViewModel<JellytipDetailsViewModel>(),
) {
    val settings by viewModel.settings.collectAsState(JellytipSettings())
    val extras by produceState<JellytipExtras?>(null, item.id) {
        value = viewModel.getExtras(item)
    }
    val allStills = remember(item.id, extras) { viewModel.stillUrls(item, extras) }
    val choice by viewModel.stillChoice(item.id).collectAsState(0)
    // 0 = automatic slideshow, k = pinned to the k-th still ("Change still" cycles through these)
    val pinned = if (allStills.isEmpty()) 0 else choice % (allStills.size + 1)
    // Ranking cached from Home = the right still at once; otherwise wait (night background) for the ranking, at most
    // DETAILS_STILL_WAIT_MS, and keep the first still chosen, so a different image never shows first and then swaps
    val pick by produceState(remember(item.id) { viewModel.cachedDetailsPick(item) }, item.id) {
        if (value == null) value = viewModel.detailsPick(item)
    }
    var waited by remember(item.id) { mutableStateOf(false) }
    LaunchedEffect(item.id) {
        delay(DETAILS_STILL_WAIT_MS)
        waited = true
    }
    val ready = pick != null || waited || (item.type == org.jellyfin.sdk.model.api.BaseItemKind.EPISODE && extras != null)
    // Keyed on ready (false -> true once): later answers never swap the still that is already up
    val chosen = remember(item.id, ready) { if (ready) pick ?: ImagePick(detailsImageFor(allStills), null) else null }
    val stills =
        if (pinned > 0) {
            listOf(allStills[pinned - 1])
        } else {
            listOfNotNull(chosen?.url)
        }
    val focal = if (pinned > 0) null else chosen?.focal
    val trailer = remember(trailers) { trailers.filterIsInstance<LocalTrailer>().firstOrNull() }
    val trailerUrl = remember(trailer) { trailer?.let { viewModel.trailerUrl(it) } }

    var resumed by remember { mutableStateOf(true) }
    LifecycleResumeEffect(Unit) {
        resumed = true
        onPauseOrDispose { resumed = false }
    }

    var trailerPlaying by remember { mutableStateOf(false) }
    var trailerDone by remember(item.id) { mutableStateOf(false) }
    LaunchedEffect(buttonRowFocused) {
        if (!buttonRowFocused) trailerDone = false
    }
    LaunchedEffect(buttonRowFocused, trailerUrl, settings.trailerAutoplay, trailerDone, resumed) {
        if (buttonRowFocused && resumed && trailerUrl != null && settings.trailerAutoplay && !trailerDone) {
            delay(JellytipHomeTokens.TRAILER_DELAY_MS)
            trailerPlaying = true
        } else {
            trailerPlaying = false
        }
    }

    if (stills.isEmpty() && trailerUrl == null) return

    val showTrailer = trailerPlaying && trailerUrl != null
    val cover = rememberTrailerCover(showTrailer)
    JellytipDetailsStill(
        url = stills.firstOrNull(),
        focal = focal,
        dimmed = dimmed,
        modifier = modifier,
        cover = cover,
        behindStill = {
            if (showTrailer && trailerUrl != null) {
                TrailerLayer(
                    url = trailerUrl,
                    sound = settings.trailerSound,
                    httpClient = viewModel.httpClient,
                    onEnded = {
                        trailerDone = true
                        trailerPlaying = false
                    },
                    playing = trailerPlaying,
                    surfaceView = true,
                    onFirstFrame = cover.onFirstFrame,
                )
            }
        },
    )
}

/**
 * The drawing of the details backdrop from a plain still url (library items and IPTV titles both use it): a full-bleed
 * Ken Burns still, [underScrim] (a passive trailer layer), the bottom-left vignette scrim and the dim while focus is in
 * the rows below.
 *
 * @param url the still; null draws only the black base, [underScrim] and the scrim
 * @param underScrim drawn over the still and under the scrim, in the box's scope
 */
@Composable
fun JellytipDetailsStill(
    url: String?,
    focal: JellytipFocal?,
    dimmed: Boolean,
    modifier: Modifier = Modifier,
    cover: TrailerCover? = null,
    behindStill: @Composable BoxScope.() -> Unit = {},
    underScrim: @Composable BoxScope.() -> Unit = {},
) {
    val reducedMotion = rememberReducedMotion()
    // The page content is inset by the collapsed nav drawer (+ padding); bleed back out so the still covers
    // the whole screen behind the drawer, whose icons sit on top of the left scrim.
    Box(modifier = modifier.fillFullBleed().background(Color.Black)) {
        // A SurfaceView trailer goes BEHIND the still (its hole shows through once the still fades out over it)
        behindStill()
        url?.let { KenBurnsImage(it, focal, cover) }
        underScrim()
        // Soft vignette from the bottom-left corner only, behind the text block; denser on bright or busy art.
        // State is read in the draw phase so animating scrim strength never recomposes the backdrop.
        val scrimState =
            animateFloatAsState(
                JellytipScrim.strength(url),
                if (reducedMotion) snap<Float>() else tween<Float>(400),
                label = "jellytip-scrim",
            )
        Box(
            Modifier
                .fillMaxSize()
                .drawWithCache {
                    var cachedS = Float.NaN
                    var cachedK = 1f
                    var cachedBrush: Brush? = null
                    onDrawBehind {
                        if (size.width <= 0f || size.height <= 0f) return@onDrawBehind
                        val s = scrimState.value
                        val brush =
                            if (s == cachedS && cachedBrush != null) {
                                cachedBrush!!
                            } else {
                                val rx = size.width * JellytipScrim.lerp(1.2f, 1.6f, s)
                                val ry = size.height * JellytipScrim.lerp(0.95f, 1.2f, s)
                                cachedK = ry / rx
                                Brush
                                    .radialGradient(
                                        0f to NIGHT.copy(alpha = JellytipScrim.lerp(0.88f, 0.95f, s)),
                                        0.32f to NIGHT.copy(alpha = JellytipScrim.lerp(0.55f, 0.85f, s)),
                                        0.62f to Color.Transparent,
                                        center = Offset(0f, size.height),
                                        radius = rx,
                                    ).also {
                                        cachedS = s
                                        cachedBrush = it
                                    }
                            }
                        val k = cachedK
                        withTransform({ scale(1f, k, pivot = Offset(0f, size.height)) }) {
                            drawRect(
                                brush,
                                topLeft = Offset(0f, size.height - size.height / k),
                                size = Size(size.width, size.height / k),
                            )
                        }
                    }
                },
        )
        // One gradient band along the whole bottom (text block, scores and the review all sit in it), denser on bright art:
        // fades in from transparent, so no hard edge and nothing over the top half of the still
        Box(
            Modifier
                .fillMaxWidth()
                .fillMaxHeight(JellytipScrim.BAND_HEIGHT_FRACTION)
                .align(Alignment.BottomStart)
                .drawWithCache {
                    var cachedS = Float.NaN
                    var cachedBand: Brush? = null
                    onDrawBehind {
                        val s = scrimState.value
                        val band =
                            if (s == cachedS && cachedBand != null) {
                                cachedBand!!
                            } else {
                                Brush
                                    .verticalGradient(
                                        0f to NIGHT.copy(alpha = JellytipScrim.bandAlpha(0f, s)),
                                        0.5f to NIGHT.copy(alpha = JellytipScrim.bandAlpha(0.5f, s)),
                                        1f to NIGHT.copy(alpha = JellytipScrim.bandAlpha(1f, s)),
                                    ).also {
                                        cachedS = s
                                        cachedBand = it
                                    }
                            }
                        drawRect(band)
                    }
                },
        )
        // Focus is down in the rows below the header: calm the picture right down (draw-phase read, zero recompositions)
        val dimState =
            animateFloatAsState(
                if (dimmed) 0.75f else 0f,
                if (reducedMotion) snap<Float>() else tween<Float>(350),
                label = "jellytip-dim",
            )
        Box(
            Modifier
                .fillMaxSize()
                .drawBehind {
                    val a = dimState.value
                    if (a > 0f) drawRect(NIGHT.copy(alpha = a))
                },
        )
    }
}

private val NIGHT = Color(0xFF08070C)

/** Longest wait for the companion's details still before the first still is chosen (and kept). */
private const val DETAILS_STILL_WAIT_MS = 500L

/**
 * The single details-page image. [ranked] is best-first (companion stills, then Jellyfin backdrops; for episodes
 * just the episode still). The best one is reserved for the home hero, so details uses the second-best when
 * there is one. Single swap point for the hero agent's `JellytipImagePick.forDetails`.
 */
internal fun detailsImageFor(ranked: List<String>): String? = ranked.getOrNull(1) ?: ranked.firstOrNull()

@Composable
private fun KenBurnsImage(
    url: String,
    focal: JellytipFocal?,
    cover: TrailerCover? = null,
) {
    val reducedMotion = rememberReducedMotion()
    val progress = remember(url) { Animatable(0f) }
    // Paused (not restarted) while a trailer fully covers the still: no invisible full-screen redraws
    val covered = cover?.full == true
    LaunchedEffect(url, reducedMotion, covered) {
        if (!reducedMotion && !covered) {
            val total = KEN_BURNS_MS + 4_000
            val left = (total * (1f - progress.value)).toInt()
            if (left > 0) progress.animateTo(1f, tween(left, easing = LinearEasing))
        }
    }
    // Alternate pan direction per image, deterministically
    val direction = if (abs(url.hashCode()) % 2 == 0) 1f else -1f
    // Fade in once when decoded (no pop over the night background); read in graphicsLayer to avoid recomposition
    var shown by remember(url) { mutableStateOf(false) }
    val fadeState =
        animateFloatAsState(
            if (shown) 1f else 0f,
            if (reducedMotion) snap<Float>() else tween<Float>(450),
            label = "jellytip-details-still",
        )
    AsyncImage(
        model = url,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        alignment = focalAlignment(focal),
        onSuccess = {
            JellytipScrim.inspect(url, it.result.image)
            shown = true
        },
        modifier =
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    alpha = fadeState.value * (1f - (cover?.value?.invoke() ?: 0f))
                    val p = progress.value
                    val scale = 1f + com.github.damontecres.wholphin.jellytip.home.KEN_BURNS_MAX_ZOOM * p
                    transformOrigin = focalOrigin(focal)
                    scaleX = scale
                    scaleY = scale
                    translationX = if (reducedMotion) 0f else direction * size.width * 0.008f * (p - 0.5f)
                },
    )
}

@Composable
internal fun TrailerLayer(
    url: String,
    sound: Boolean,
    httpClient: okhttp3.OkHttpClient,
    onEnded: () -> Unit,
    playing: Boolean = true,
    surfaceView: Boolean = false,
    onFirstFrame: () -> Unit = {},
) {
    // Release ExoPlayer and its hardware MediaCodec decoder immediately when playback stops
    // instead of holding the decoder open during AnimatedVisibility's 800 ms exit fade.
    if (!playing) return
    val context = LocalContext.current
    val currentOnEnded by rememberUpdatedState(onEnded)
    val currentOnFirstFrame by rememberUpdatedState(onFirstFrame)
    var firstFrame by remember(url) { mutableStateOf(false) }
    val player =
        remember(url) {
            ExoPlayer
                .Builder(context)
                .setMediaSourceFactory(
                    DefaultMediaSourceFactory(OkHttpDataSource.Factory(httpClient)),
                ).build()
                .apply {
                    volume = if (sound) 1f else 0f
                    repeatMode = Player.REPEAT_MODE_OFF
                    setMediaItem(MediaItem.fromUri(url))
                    playWhenReady = true
                    prepare()
                }
        }
    DisposableEffect(player) {
        val listener =
            object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_ENDED) currentOnEnded()
                }

                override fun onRenderedFirstFrame() {
                    firstFrame = true
                    currentOnFirstFrame()
                }

                override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                    currentOnEnded()
                }
            }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            player.stop()
            player.release()
        }
    }
    if (surfaceView) {
        // Under the still (JellytipDetailsStill.behindStill): video frames go straight to the display, the app doesn't
        // re-draw per frame. The fade is the still's alpha over it (TrailerCover), since a SurfaceView ignores alpha.
        PlayerSurface(player = player, surfaceType = SURFACE_TYPE_SURFACE_VIEW, modifier = Modifier.fillMaxSize())
    } else {
        // Texture view so that it layers correctly under the scrim and can fade
        PlayerSurface(
            player = player,
            surfaceType = SURFACE_TYPE_TEXTURE_VIEW,
            modifier =
                Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = if (firstFrame) 1f else 0f },
        )
    }
}

/**
 * How much a SurfaceView trailer under the still covers it: 0 = still fully drawn, 1 = trailer fully up (still not drawn
 * and its Ken Burns paused). [value] is read in the draw phase.
 */
class TrailerCover internal constructor(
    val value: () -> Float,
    val full: Boolean,
    val onFirstFrame: () -> Unit,
)

/** Fades in 800 ms once [showing]'s first frame is rendered; back to 0 at once when it stops (the surface goes with it). */
@Composable
fun rememberTrailerCover(showing: Boolean): TrailerCover {
    var frame by remember { mutableStateOf(false) }
    LaunchedEffect(showing) { if (!showing) frame = false }
    val anim =
        animateFloatAsState(
            targetValue = if (showing && frame) 1f else 0f,
            // Stop = snap: the surface is gone at once, so a fade would show the still rising from black
            animationSpec = if (showing) tween<Float>(800) else snap<Float>(),
            label = "jellytip-trailer-cover",
        )
    val onFirst = remember { { frame = true } }
    // Derived: flips once at the end of the fade, so the caller doesn't recompose on every animation frame
    val full by remember(showing) { derivedStateOf { showing && frame && anim.value >= 1f } }
    // Gate in the draw phase: the snap above lands a frame late, and the frame that drops the surface must already draw the full still
    val showingState = rememberUpdatedState(showing)
    return TrailerCover(value = { if (showingState.value) anim.value else 0f }, full = full, onFirstFrame = onFirst)
}

/**
 * Compact chips for each score source plus a warm chip for Ricki's own Letterboxd activity.
 * Renders nothing when there is no data.
 */
@Composable
fun JellytipScoreRow(
    item: BaseItem,
    modifier: Modifier = Modifier,
    viewModel: JellytipDetailsSource = LocalJellytipDetailsSource.current ?: hiltViewModel<JellytipDetailsViewModel>(),
) {
    val extras by produceState<JellytipExtras?>(null, item.id) {
        value = viewModel.getExtras(item)
    }
    val e = extras ?: return
    val chips = e.scores.mapNotNull { scoreChip(it) }
    val mine = e.letterboxd?.let { myChip(it) }
    if (chips.isEmpty() && mine == null) return
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier.padding(start = HeaderUtils.startPadding, top = 6.dp, bottom = 6.dp),
    ) {
        chips.forEach { JellytipChip(it, Color.White.copy(alpha = 0.14f), Color.White) }
        mine?.let { JellytipChip(it, WARM.copy(alpha = 0.22f), WARM) }
    }
}

internal val WARM = Color(0xFFE8B838)

@Composable
internal fun JellytipChip(
    text: AnnotatedString,
    background: Color,
    content: Color,
) {
    Box(
        Modifier
            .background(background, RoundedCornerShape(6.dp))
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        MarkText(
            text = text,
            color = content,
            style = MaterialTheme.typography.labelLarge,
        )
    }
}

internal fun scoreChip(score: JellytipScore): AnnotatedString? {
    val v = score.value
    val whole = v.toLong().toDouble() == v
    val num = if (whole) v.toLong().toString() else String.format(Locale.ROOT, "%.1f", v)
    return buildAnnotatedString {
        when (score.source) {
            "imdb" -> {
                appendMark("imdb", "IMDb")
                append(num)
            }
            "rt_critic" -> {
                appendMark(if (v >= 60) "rt_fresh" else "rt_rotten", "RT")
                append("$num%")
            }
            "rt_audience" -> {
                appendMark(if (v >= 60) "aud_up" else "aud_tip", "Audience")
                append("$num%")
            }
            "metacritic" -> appendMark(mcId(v.toInt()), "MC $num") // the number sits inside the coloured square
            "letterboxd" -> {
                val outOfFive = score.max?.takeIf { it > 0 }?.let { v / it * 5.0 } ?: v
                appendLbMark()
                append(String.format(Locale.ROOT, "%.1f/5", outOfFive))
            }
            "trakt" -> {
                appendMark("trakt", "Trakt")
                append("$num%")
            }
            else -> append("${score.label} $num")
        }
    }
}

/** Ricki's own Letterboxd rating, e.g. "[LB] You \u26054\u00BD/5", plus liked heart and last watched date. */
internal fun myChip(
    lb: JellytipLetterboxd,
    withDate: Boolean = true,
): AnnotatedString? {
    val parts = mutableListOf<String>()
    lb.myRating?.let { parts += "You \u2605${starText(it)}/5" }
    if (lb.liked) parts += "\u2665"
    if (withDate) {
        lb.watchedDates.lastOrNull()?.let { raw ->
            val date =
                try {
                    LocalDate.parse(raw).format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH))
                } catch (e: Exception) {
                    null
                }
            if (date != null) parts += "watched $date"
        }
    }
    if (parts.isEmpty()) return null
    return buildAnnotatedString {
        if (lb.myRating != null) appendLbMark()
        append(parts.joinToString("  "))
    }
}

private fun starText(rating: Double): String {
    val whole = rating.toInt()
    val half = rating - whole >= 0.25
    return when {
        whole == 0 && half -> "½"
        half -> "$whole½"
        else -> "$whole"
    }
}

/** Quiet one-line scores, "IMDb 8.1 · RT 95% · [LB] 3.9/5 · [LB] You ★4½/5", with Ricki's own rating in the warm accent. */
internal fun scoreLine(extras: JellytipExtras?): AnnotatedString? {
    val scores = extras?.scores.orEmpty().mapNotNull { scoreChip(it) }.take(4)
    val mine = extras?.letterboxd?.let { myChip(it, withDate = false) }
    if (scores.isEmpty() && mine == null) return null
    return buildAnnotatedString {
        scores.forEachIndexed { i, c ->
            if (i > 0) append("  \u00B7  ")
            append(c)
        }
        if (mine != null) {
            if (scores.isNotEmpty()) append("  \u00B7  ")
            pushStyle(SpanStyle(color = WARM, fontWeight = FontWeight.SemiBold))
            append(mine)
            pop()
        }
    }
}
