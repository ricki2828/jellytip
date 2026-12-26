@file:OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])

package com.github.damontecres.wholphin.jellytip.iptv

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Handler
import android.view.Display
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.video.VideoFrameMetadataListener
import com.github.damontecres.wholphin.MainActivity
import com.github.damontecres.wholphin.jellytip.debug.JellytipTrace
import com.github.damontecres.wholphin.services.DisplayMode
import kotlin.math.abs

/**
 * Frames per second, measured from the times of the frames themselves: a live transport stream mostly does not say its rate.
 * Keeps measuring, and answers only when the rate is new (a zap from a 50 to a 60 frames channel uses the same player) and two
 * measurements in a row agree: each change blanks the screen for a moment, so one bad second must not cause one.
 */
class FrameRateMeter {
    private val gaps = ArrayDeque<Long>()
    private var last: Long? = null
    private var before: Float? = null
    private var told: Float? = null

    fun add(timeUs: Long): Float? {
        val gap = last?.let { timeUs - it }
        if (gap == 0L) return null // the same moment twice (two fields of one picture)
        last = timeUs
        if (gap == null) return null
        // A jump (a zap, a reconnect): start again. A dropped frame or two is only a longer gap, and the median ignores it
        if (gap !in MIN_GAP_US..MAX_GAP_US) {
            gaps.clear()
            before = null
            return null
        }
        gaps.addLast(gap)
        if (gaps.size < WINDOW) return null
        val fps = 1_000_000f / gaps.sorted()[WINDOW / 2]
        gaps.clear()
        val agrees = before?.let { abs(it - fps) < SAME } == true
        before = fps
        if (!agrees || told?.let { abs(it - fps) < SAME } == true) return null
        told = fps
        return fps
    }

    companion object {
        /** Gaps in one measurement: 1.2 s of a 50 frames channel. */
        const val WINDOW = 60
        private const val MIN_GAP_US = 5_000L
        private const val MAX_GAP_US = 200_000L
        private const val SAME = 0.5f
    }
}

/**
 * The TV's screen rate while a live channel is full screen. A 50 frames channel on a 59.94 Hz screen shows one frame in five
 * twice: about ten small jerks a second (26-Dec). So the screen goes to 50 Hz for 50 (and 25) frames channels, at the
 * resolution it has, and back when the channel has another usual rate or the page goes. A rate no channel has is a struggling picture: nothing changes.
 */
class LiveScreenRate(
    /** The mode the screen is in, and all it can do. */
    private val screen: () -> Pair<DisplayMode, List<DisplayMode>>?,
    /** Asks for a mode by id; 0 = the screen's own choice. */
    private val ask: (Int) -> Unit,
) {
    private var owner: Any? = null

    fun enter(by: Any) {
        owner = by
    }

    fun measured(
        by: Any,
        fps: Float,
    ) {
        if (owner != by) return
        if (!isFifty(fps)) {
            if (OTHERS.any { abs(fps - it) < 0.5f }) ask(0)
            return
        }
        val (now, all) = screen() ?: return
        // Asked for even when the screen is at 50 Hz: it may be on its way back from the page before
        val fifty =
            now.takeIf { isFiftyHz(it) }
                ?: all.firstOrNull { it.physicalWidth == now.physicalWidth && it.physicalHeight == now.physicalHeight && isFiftyHz(it) }
        fifty?.let { ask(it.modeId) }
    }

    /** The page went. A page that took over (another game swapped in) keeps the rate. */
    fun leave(by: Any) {
        if (owner != by) return
        owner = null
        ask(0)
    }

    private fun isFifty(fps: Float) = abs(fps - 50f) < 0.5f || abs(fps - 25f) < 0.25f

    private fun isFiftyHz(m: DisplayMode) = abs(m.refreshRate - 50f) < 0.1f

    companion object {
        private val OTHERS = listOf(24f, 30f, 60f)

        val ofTheTv =
            LiveScreenRate(
                screen = {
                    val dm = MainActivity.instance.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
                    dm.getDisplay(Display.DEFAULT_DISPLAY)?.let { d -> DisplayMode(d.mode) to d.supportedModes.map { DisplayMode(it) } }
                },
                ask = {
                    JellytipTrace.player("iptv", "screen mode asked: $it")
                    MainActivity.instance.changeDisplayMode(it)
                },
            )
    }
}

/** Matches the screen to the live picture of [player] while this is on the page. */
@Composable
fun LiveScreenRateEffect(
    owner: String,
    player: ExoPlayer?,
) {
    DisposableEffect(owner) {
        LiveScreenRate.ofTheTv.enter(owner)
        onDispose { LiveScreenRate.ofTheTv.leave(owner) }
    }
    DisposableEffect(owner, player) {
        val p = player ?: return@DisposableEffect onDispose {}
        val meter = FrameRateMeter()
        val main = Handler(p.applicationLooper)
        // Called on the player's own thread for every frame
        val listener =
            VideoFrameMetadataListener { timeUs, _, _, _ ->
                meter.add(timeUs)?.let { fps ->
                    main.post {
                        JellytipTrace.player("iptv", "live picture: $fps frames/s")
                        LiveScreenRate.ofTheTv.measured(owner, fps)
                    }
                }
            }
        p.setVideoFrameMetadataListener(listener)
        onDispose { p.clearVideoFrameMetadataListener(listener) }
    }
}
