package com.github.damontecres.wholphin.jellytip.splash

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.em
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.ui.compose.PlayerSurface
import androidx.media3.ui.compose.SURFACE_TYPE_SURFACE_VIEW
import androidx.media3.ui.compose.state.rememberPresentationState
import com.github.damontecres.wholphin.R
import com.github.damontecres.wholphin.jellytip.debug.FrameGapCounter
import com.github.damontecres.wholphin.jellytip.debug.JellytipPerf
import com.github.damontecres.wholphin.jellytip.debug.JellytipTrace
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

private val CardBackground = Color(0xFF0A0A0A)
private val InstrumentSans = FontFamily(Font(R.font.instrument_sans))

/** Where [com.github.damontecres.wholphin.jellytip.JellytipApi.refreshIntro] keeps the downloaded intro. */
object JellytipIntroCache {
    fun dir(context: Context): File = File(context.filesDir, "jellytip-intro")

    /** The cached intro video, or null on first run / after a failed download. Do the disk check off the main thread. */
    fun cached(context: Context): File? {
        val f = File(dir(context), "intro.mp4").takeIf { it.isFile && it.length() > 100_000 }
        val version = File(dir(context), "intro.version").takeIf { it.isFile }?.readText()
        Log.i("JellytipIntro", if (f != null) "cache hit version=$version bytes=${f.length()}" else "cache miss (dir=${dir(context)})")
        return f
    }
}

/** The video's own end card starts fading in at about 5.2 s and is fully up by 5.8 s; the chord lands as it settles. */
internal const val CARD_SOUND_AT_MS = 5300L
private const val HOLD_AFTER_END_MS = 400L
internal const val START_TIMEOUT_MS = 2500L
private const val TAG = "JellytipIntro"

/**
 * True only when [elapsedMs] exceeded [timeoutMs] and playback never rendered a first frame or advanced its clock.
 * Prevents cutting a working intro mid-play if the main thread observed [Player.STATE_READY] late.
 */
internal fun shouldTimeoutIntroStart(
    firstFrameRendered: Boolean,
    everReady: Boolean,
    currentPositionMs: Long,
    elapsedMs: Long,
    timeoutMs: Long = START_TIMEOUT_MS,
): Boolean = !firstFrameRendered && !everReady && currentPositionMs <= 0L && elapsedMs > timeoutMs

/** Signed millisecond drift between elapsed video time since first frame and [targetMs], or null before first frame. */
internal fun introAudioDriftMs(
    firstFrameUptimeMs: Long,
    soundStartUptimeMs: Long,
    targetMs: Long = CARD_SOUND_AT_MS,
): Long? =
    if (firstFrameUptimeMs > 0L && soundStartUptimeMs >= firstFrameUptimeMs) {
        (soundStartUptimeMs - firstFrameUptimeMs) - targetMs
    } else {
        null
    }

/**
 * Cold-start intro: the nightly film-snippet montage from the companion (cached by the previous launch), ending on
 * the Jellytip card. Without a cached video (first run, failed download, reduced motion, decoder trouble) the end card
 * alone is shown for about 1.5 s. Video is muted; the soft Rhodes chord is the app's own asset.
 */
@Composable
fun JellytipIntroClassy(
    file: File?,
    soundEnabled: Boolean,
    onFinished: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var useVideo by remember { mutableStateOf(file != null) }
    CardSurface(modifier) {
        if (useVideo && file != null) {
            IntroVideo(file, soundEnabled, onFailed = { useVideo = false }, onFinished = onFinished)
        } else {
            IntroEndCard(soundEnabled, onFinished)
        }
    }
}

@Composable
private fun CardSurface(
    modifier: Modifier,
    content: @Composable () -> Unit,
) = Box(modifier.fillMaxSize().background(CardBackground)) { content() }

@OptIn(UnstableApi::class)
@Composable
private fun IntroVideo(
    file: File,
    soundEnabled: Boolean,
    onFailed: () -> Unit,
    onFinished: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val failed by rememberUpdatedState(onFailed)
    val finished by rememberUpdatedState(onFinished)
    val t0 = remember { SystemClock.uptimeMillis() }
    val firstFrameUptimeMs = remember { AtomicLong(0L) }
    val everReady = remember { AtomicBoolean(false) }
    val disposed = remember { AtomicBoolean(false) }
    val soundFired = remember { AtomicBoolean(false) }
    val soundGeneration = remember { JellytipSound.generation() }
    val preparedSound = remember { AtomicReference<android.media.MediaPlayer?>(null) }
    val player =
        remember {
            Log.i(TAG, "playing ${file.name} (${file.length()} bytes)")
            ExoPlayer.Builder(context).build().apply {
                volume = 0f
                repeatMode = Player.REPEAT_MODE_OFF
                setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
                playWhenReady = true
                prepare()
            }
        }
    // Smoothness trace: hardware decoder counters + UI vsync cadence while playing. Video presents directly via SurfaceView
    // to SurfaceFlinger (MainContent is deferred until the intro finishes, so there is no competing SurfaceView or Home tree).
    val refreshHz =
        remember {
            (context.getSystemService(Context.DISPLAY_SERVICE) as? android.hardware.display.DisplayManager)
                ?.getDisplay(android.view.Display.DEFAULT_DISPLAY)
                ?.refreshRate ?: 0f
        }
    val gaps = remember { FrameGapCounter(FrameGapCounter.periodNs(refreshHz)) }
    val traced = remember { AtomicBoolean(false) }
    val traceSummary: (String) -> Unit = { why ->
        if (traced.compareAndSet(false, true)) {
            val c = player.videoDecoderCounters?.also { it.ensureUpdated() }
            JellytipTrace.log(
                "intro",
                "frames $why surface=SurfaceView state=${player.playbackState} pos=${player.currentPosition}ms display=${refreshHz}Hz " +
                    (
                        c?.let {
                            "rendered=${it.renderedOutputBufferCount} dropped=${it.droppedBufferCount} maxRun=${it.maxConsecutiveDroppedBufferCount} skipped=${it.skippedOutputBufferCount} toKeyframe=${it.droppedToKeyframeCount}"
                        } ?: "counters=none"
                    ) +
                    " " + gaps.summary(),
            )
        }
    }
    DisposableEffect(player) {
        val analytics =
            object : AnalyticsListener {
                override fun onVideoDecoderInitialized(
                    eventTime: AnalyticsListener.EventTime,
                    decoderName: String,
                    initializedTimestampMs: Long,
                    initializationDurationMs: Long,
                ) {
                    JellytipTrace.log("intro", "decoder $decoderName init=${initializationDurationMs}ms")
                }

                override fun onDroppedVideoFrames(
                    eventTime: AnalyticsListener.EventTime,
                    droppedFrames: Int,
                    elapsedMs: Long,
                ) {
                    JellytipTrace.log("intro", "dropped $droppedFrames frames in ${elapsedMs}ms at pos=${eventTime.currentPlaybackPositionMs}ms")
                }
            }
        player.addAnalyticsListener(analytics)
        onDispose { player.removeAnalyticsListener(analytics) }
    }
    LaunchedEffect(player) {
        // Only while the video moves: the cold start's own jank before the first frame isn't the intro's
        while (isActive) withFrameNanos { if (player.isPlaying) gaps.onFrame(it) else gaps.pause() }
    }
    DisposableEffect(player, soundEnabled) {
        val soundMessage =
            if (soundEnabled) {
                player
                    .createMessage { _, _ ->
                        if (!disposed.get() && soundFired.compareAndSet(false, true)) {
                            val mp = preparedSound.getAndSet(null)
                            if (JellytipSound.start(mp, soundGeneration)) {
                                val now = SystemClock.uptimeMillis()
                                val drift = introAudioDriftMs(firstFrameUptimeMs.get(), now)
                                Log.i(TAG, "card sound started drift=${drift ?: 0L}ms")
                                JellytipTrace.log("intro", "sound started target=${CARD_SOUND_AT_MS}ms drift=${drift ?: 0L}ms")
                            }
                        }
                    }.setLooper(JellytipSound.looper)
                    .setPosition(CARD_SOUND_AT_MS)
                    .send()
            } else {
                null
            }
        val listener =
            object : Player.Listener {
                override fun onPlaybackStateChanged(state: Int) {
                    Log.i(TAG, "player state=$state pos=${player.currentPosition}")
                    if (state == Player.STATE_READY && everReady.compareAndSet(false, true)) {
                        Log.i(TAG, "video ready after ${SystemClock.uptimeMillis() - t0} ms")
                    }
                    if (state == Player.STATE_ENDED) {
                        traceSummary("ended")
                        scope.launch {
                            delay(HOLD_AFTER_END_MS)
                            finished()
                        }
                    }
                }

                override fun onRenderedFirstFrame() {
                    val now = SystemClock.uptimeMillis()
                    if (firstFrameUptimeMs.compareAndSet(0L, now)) {
                        val dt = now - t0
                        Log.i(TAG, "first frame after $dt ms (pos=${player.currentPosition})")
                        JellytipTrace.log("intro", "firstFrame +${dt}ms pos=${player.currentPosition}ms")
                        JellytipPerf.mark("intro")
                    }
                }

                override fun onPlayerError(error: PlaybackException) {
                    Log.i(TAG, "player error ${error.errorCodeName}: ${error.message}; falling back to end card")
                    failed()
                }
            }
        player.addListener(listener)
        onDispose {
            disposed.set(true)
            runCatching { soundMessage?.cancel() }
            JellytipSound.discard(preparedSound.getAndSet(null))
            traceSummary("disposed") // key skip (state=3) or failure/timeout (1/2); no-op after STATE_ENDED; before release nulls the counters
            player.removeListener(listener)
            player.release()
        }
    }
    LaunchedEffect(player, soundEnabled) {
        if (soundEnabled) {
            val mp = JellytipSound.prepare(context, R.raw.jellytip_intro_card)
            if (mp != null) {
                if (disposed.get()) {
                    JellytipSound.discard(mp)
                } else if (soundFired.get()) {
                    JellytipSound.start(mp, soundGeneration)
                } else if (!preparedSound.compareAndSet(null, mp)) {
                    JellytipSound.discard(mp)
                } else if (disposed.get()) {
                    JellytipSound.discard(preparedSound.getAndSet(null))
                }
            }
        }
    }
    LaunchedEffect(player) {
        delay(START_TIMEOUT_MS)
        val elapsed = SystemClock.uptimeMillis() - t0
        if (
            shouldTimeoutIntroStart(
                firstFrameRendered = firstFrameUptimeMs.get() > 0L,
                everReady = everReady.get() || player.playbackState == Player.STATE_READY,
                currentPositionMs = player.currentPosition,
                elapsedMs = elapsed,
            )
        ) {
            Log.i(TAG, "video not ready in $START_TIMEOUT_MS ms (state=${player.playbackState}); falling back to end card")
            failed() // never started: don't hold the user on a black screen
        }
    }
    val presentationState = rememberPresentationState(player)
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        PlayerSurface(
            player = player,
            surfaceType = SURFACE_TYPE_SURFACE_VIEW,
            modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
        )
        if (presentationState.coverSurface) {
            Box(Modifier.fillMaxSize().background(CardBackground))
        }
    }
}

@Composable
private fun IntroEndCard(
    soundEnabled: Boolean,
    onFinished: () -> Unit,
) {
    val context = LocalContext.current
    val alpha = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        Log.i(TAG, "end card shown (no video)")
        JellytipPerf.mark("intro")
        val sound = if (soundEnabled) JellytipSound.prepare(context, R.raw.jellytip_intro_card) else null
        withFrameNanos { }
        JellytipSound.start(sound)
        alpha.animateTo(1f, tween(500))
        delay(1000)
        onFinished()
    }
    CardSurface(Modifier.graphicsLayer { this.alpha = alpha.value }) { EndCardContent() }
}

/** Matches assets/endcard.png of the server's intro (icon, wordmark, slogan on #0A0A0A), scaled to the screen height. */
@Composable
private fun EndCardContent() {
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val density = LocalDensity.current
        val h = maxHeight
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            JellyTipLogo(bites = 2, animate = false, modifier = Modifier.height(h * 0.231f), biteColor = CardBackground)
            Spacer(Modifier.height(h * 0.03f))
            BasicText(
                "jellytip",
                style =
                    TextStyle(
                        color = Color(0xFFF0ECE4),
                        fontFamily = InstrumentSans,
                        fontSize = with(density) { (h * 0.085f).toSp() },
                        letterSpacing = 0.065.em,
                        textAlign = TextAlign.Center,
                    ),
            )
            Spacer(Modifier.height(h * 0.012f))
            BasicText(
                "World famous in your lounge",
                style =
                    TextStyle(
                        color = Color(0xFF8C8882),
                        fontFamily = InstrumentSans,
                        fontSize = with(density) { (h * 0.028f).toSp() },
                        letterSpacing = 0.1.em,
                        textAlign = TextAlign.Center,
                    ),
            )
        }
    }
}
