package com.github.damontecres.wholphin.jellytip.kit

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/*
 * The Play moment: a sheet of jelly rises over the whole surface with its wave edge leading, the play triangle grows from
 * the button to the middle, the content is swapped while the sheet covers everything, and the sheet leaves upwards.
 * Nothing here draws; JtPlayMoment.kt does. web/src/kit/play.ts has the same plan. Lengths are in px, y grows downwards.
 */

/** Where the triangle is: its middle, and its size as a share of [JtPlayShape.mark]. */
internal class JtPlayMark(
    val centre: Offset,
    val scale: Float,
)

/**
 * The sheet for one surface, and its positions. The wave keeps the logo's proportion on every screen: three and a half
 * waves from side to side, each eight times as long as it is high from its middle line. On a 960 x 540 dp television that
 * is a wave 274 dp long and 34 dp to each side of its line; on a 390 px phone 111 and 14.
 */
internal class JtPlayShape(
    val surface: Size,
    /** The play icon on the pressed button, or null to grow the triangle in the middle. */
    val button: Rect?,
    /** The triangle's full size. */
    val mark: Float,
) {
    private val play = JtMoves.Play
    val half: Float = surface.width / play.WAVES / 2f
    val rise: Float = half * 2f * play.AMPLITUDE

    /** The sheet has the wave on both edges, so it is taller than the surface: both must be outside for full cover. */
    val height: Float = surface.height + 4f * rise

    /** The sheet's top when it waits below, when it covers everything and when it has left. */
    val below: Float = surface.height + 2f
    val cover: Float = -2f * rise
    val gone: Float = -height - 2f

    fun coatUp(
        from: Float,
        t: Float,
    ): Float = from + (cover - from) * play.RiseEasing.transform(t)

    fun coatAway(t: Float): Float = cover + (gone - cover) * play.LeaveEasing.transform(t)

    /** The triangle [ms] into the rise. As in the drawing the owner picked, its easing runs over the whole of its move. */
    fun markAt(ms: Float): JtPlayMark {
        val middle = Offset(surface.width / 2f, surface.height / 2f)
        val from = button?.center ?: middle
        val small = (button?.height ?: 0f) / mark
        val p = play.RiseEasing.transform(((ms - play.MARK_DELAY_MS) / play.MARK_MS).coerceIn(0f, 1f))
        val q = (p / play.MARK_AT).coerceAtMost(1f)
        val scale =
            if (q < 1f) {
                small + (play.MARK_OVER - small) * q
            } else {
                play.MARK_OVER + (1f - play.MARK_OVER) * (p - play.MARK_AT) / (1f - play.MARK_AT)
            }
        return JtPlayMark(from + (middle - from) * q, scale)
    }

    /** The outline, its top left at 0, 0. The curve between a crest and a trough is the logo's. */
    fun sheet(): Path {
        val path = Path()
        path.moveTo(0f, 0f)
        val half = half
        val halves = (play.WAVES * 2f).roundToInt()
        val lean = half * play.HANDLE

        fun edge(
            middle: Float,
            fromLeft: Boolean,
        ) {
            for (i in 0 until halves) {
                val a = if (fromLeft) i else halves - i
                val b = if (fromLeft) i + 1 else a - 1
                val dir = if (fromLeft) 1f else -1f
                val ya = middle + if (a % 2 == 0) -rise else rise
                val yb = middle + if (b % 2 == 0) -rise else rise
                path.cubicTo(a * half + dir * lean, ya, b * half - dir * lean, yb, b * half, yb)
            }
        }
        edge(rise, fromLeft = true)
        path.lineTo(surface.width, height - rise + if (halves % 2 == 0) -rise else rise)
        edge(height - rise, fromLeft = false)
        path.close()
        return path
    }
}

/** One playing of the moment. [from] is where the sheet starts; one that starts from an earlier sheet keeps its triangle. */
@Stable
internal class JtPlayRun(
    shape: JtPlayShape,
    private val from: Float,
    val markDone: Boolean,
    private val onCovered: () -> Unit,
) {
    /** Another one when the surface changes size: the sheet and the triangle follow, at the same moment of their time. */
    var shape by mutableStateOf(shape)
        private set

    fun fit(surface: Size) {
        if (surface.width <= 0f || surface.height <= 0f || surface == shape.surface) return
        shape = JtPlayShape(surface, shape.button, shape.mark)
    }

    /** The rise is shorter when there is less of it to do. */
    val riseMillis: Int =
        (JtMoves.Play.RISE_MS * (abs(shape.cover - from) / (shape.below - shape.cover)).coerceAtMost(1f)).roundToInt()
    val clock = Animatable(0f)
    var swapped by mutableStateOf(false)
        private set

    /** Calls onCovered the first time and never again. */
    fun swap() {
        if (swapped) return
        swapped = true
        onCovered()
    }

    private val leaveAt = riseMillis + JtMoves.Play.HOLD_MS

    /** The top of the sheet. Read while drawing. */
    val coatY: Float
        get() {
            val ms = clock.value
            return when {
                ms < riseMillis -> shape.coatUp(if (markDone) from else shape.below, ms / riseMillis)
                ms <= leaveAt -> shape.cover
                else -> shape.coatAway(((ms - leaveAt) / JtMoves.Play.LEAVE_MS).coerceAtMost(1f))
            }
        }

    /** The triangle leaves with the sheet. */
    val mark: JtPlayMark
        get() {
            val m = shape.markAt(if (markDone) Float.MAX_VALUE else clock.value)
            return JtPlayMark(m.centre + Offset(0f, (coatY - shape.cover).coerceAtMost(0f)), m.scale)
        }

    /** The triangle is in ink while it is still on the cream button, and cream from the frame the sheet has passed it. */
    val markInk: Boolean
        get() {
            val m = mark
            return !markDone && coatY + 2f * shape.rise >= m.centre.y - shape.mark * m.scale / 2f
        }

    suspend fun play() {
        val covered = leaveAt.toFloat()
        val end = covered + JtMoves.Play.LEAVE_MS
        if (riseMillis > 0) clock.animateTo(riseMillis.toFloat(), tween(riseMillis, easing = LinearEasing))
        swap()
        // Two waits of their own: new content that takes long to appear uses up the hold, never the sheet's way out
        clock.animateTo(covered, tween(JtMoves.Play.HOLD_MS, easing = LinearEasing))
        clock.animateTo(end, tween(JtMoves.Play.LEAVE_MS, easing = LinearEasing))
    }
}

/**
 * Plays the moment; get one from [rememberJtPlayMoment] and put one JtPlayLayer over everything that changes. Main thread only.
 *
 * Whatever happens, each accepted [play] calls its onCovered exactly once and the sheet goes away: also when it is
 * cancelled, when its screen leaves the composition, and when onCovered throws.
 */
@Stable
class JtPlayMoment internal constructor(
    private val scope: CoroutineScope,
    /** Swap at once and draw nothing: reduced motion, or the plain cut. */
    private val cut: Boolean,
) {
    internal var run by mutableStateOf<JtPlayRun?>(null)
        private set
    private var job: Job? = null

    /** The layer's size and place in the root, set by it. Without a layer on screen the moment is a plain cut. */
    internal var surface: Size = Size.Zero
        set(value) {
            field = value
            run?.fit(value)
        }
    internal var origin: Offset = Offset.Zero
    internal var markSize: Float = 0f

    /** The sheet is on screen. Hide the button's own play icon meanwhile: the triangle has taken its place. */
    val running: Boolean
        get() = run != null

    /** The sheet is still on its way to cover the surface: what was pressed has not opened yet. */
    val rising: Boolean
        get() = run?.swapped == false

    /**
     * [button] is the play icon on the pressed button, from `boundsInRoot()`. [onCovered] swaps the content.
     *
     * While an earlier sheet is still on its way to cover the surface this returns false and does nothing: that one is
     * already going to play, and nothing queues. Once it has covered, a new one takes over from where the sheet is.
     */
    fun play(
        button: Rect? = null,
        onCovered: () -> Unit,
    ): Boolean {
        val old = run
        if (old != null && !old.swapped) return false
        job?.cancel()
        if (cut || surface.width <= 0f || surface.height <= 0f || markSize <= 0f) {
            run = null
            onCovered()
            return true
        }
        val shape = JtPlayShape(surface, button?.translate(-origin), markSize)
        val next = JtPlayRun(shape, from = old?.coatY ?: shape.below, markDone = old != null, onCovered = onCovered)
        run = next
        val started = scope.launch { next.play() }
        job = started
        // Also runs when the scope was already gone and the launch never began
        started.invokeOnCompletion {
            if (run === next) run = null
            next.swap()
        }
        return true
    }

    /** Stop now: the content is swapped if it has not been, and the sheet is gone. */
    fun cancel() {
        val old = run ?: return
        run = null
        job?.cancel()
        old.swap()
    }
}
