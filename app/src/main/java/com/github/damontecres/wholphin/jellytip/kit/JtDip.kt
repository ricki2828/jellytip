package com.github.damontecres.wholphin.jellytip.kit

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.LocalContentColor
import com.github.damontecres.wholphin.jellytip.home.JellytipPalette
import kotlinx.coroutines.withContext

/*
 * The dip (direction A, provisional): the coat's wave rises or falls inside the icon's outline. At rest an icon is its
 * static drawing; the wave exists only while it moves, and stops exactly where the drawing has it. Units are grid units.
 */

private const val COAT = "coat"
private const val COAT_REST = "coatrest"

/** The outline an icon's coat lives in, the wave's height at rest and dipped, and its shift sideways. */
@Immutable
internal class JtDipForm(
    val clip: String,
    val rest: Float,
    val dip: Float,
    val phase: Float,
) {
    fun still(on: Boolean): Float = if (on) dip else rest
}

/** One move: the wave goes [from] to [over], just past its line, then settles at [end]. [fade] has no wave (reduced motion). */
internal class JtDipMove(
    val from: Float,
    val over: Float,
    val end: Float,
    val millis: Int,
    val fade: Boolean = false,
) {
    /** 0 to 1 over [millis]. Each move has its own, so a new move and its start appear in the same frame. */
    val clock = Animatable(0f)

    /** The wave's height at [t], 0 to 1 of the time. */
    fun y(t: Float): Float {
        val split = JtDipSpec.SPLIT
        return if (t < split) {
            from + (over - from) * JtEase.Cinema.transform(t / split)
        } else {
            over + (end - over) * JtDipSpec.SetEasing.transform(((t - split) / (1f - split)).coerceAtMost(1f))
        }
    }
}

/** What a change plays, or null when it is instant. [y] is where the wave is now, moving or not. */
internal fun planDip(
    form: JtDipForm,
    iconChanged: Boolean,
    on: Boolean,
    offAtOnce: Boolean,
    reduced: Boolean,
    y: Float,
): JtDipMove? {
    if (!on && offAtOnce) return null
    val end = form.still(on)
    if (reduced) return if (on && !iconChanged) JtDipMove(end, end, end, JtDuration.REDUCED_OPACITY, fade = true) else null
    return JtDipMove(
        from = if (iconChanged) JtDipSpec.EMPTY else y,
        over = if (on || iconChanged) end - JtDipSpec.OVERSHOOT else end + JtDipSpec.OVERSHOOT,
        end = end,
        millis =
            when {
                !iconChanged -> JtDipSpec.DIP_MS
                on -> JtDipSpec.ARRIVE_MS
                else -> JtDipSpec.SURGE_MS
            },
    )
}

/** What the icon last finished changing to, and the move in flight. */
private class JtDipState(
    icon: JtIconData,
    on: Boolean,
) {
    var icon by mutableStateOf(icon)
    var on by mutableStateOf(on)
    var move by mutableStateOf<JtDipMove?>(null)

    fun y(form: JtDipForm): Float {
        val m = move
        return if (m == null || m.fade) form.still(on) else m.y(m.clock.value)
    }
}

/** Compose ends animations at once when the system scale is 0; the reduced-motion fade is meant to take its 120 ms. */
private object FullTime : MotionDurationScale {
    override val scaleFactor: Float = 1f
}

private class JtDipPaths(
    form: JtDipForm,
    small: Boolean,
) {
    val clip: Path = parseJtPath(form.clip)
    val wave: Path = parseJtPath(if (small) JtDipSpec.WAVE_SMALL else JtDipSpec.WAVE)
}

/**
 * JtIcon whose changes move (direction A, provisional). [on] dips the icon or lets the coat fall back; a new [icon] swaps
 * the drawing at once and its coat comes up from the bottom. The first composition is still. Set [offAtOnce] for tabs and
 * the rail, where turning off means another item took over; leave it off for a toggle. A change during a move starts from
 * where the wave is, never after it.
 */
@Composable
fun JtDipIcon(
    icon: JtIconData,
    on: Boolean,
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    size: Dp = 24.dp,
    offAtOnce: Boolean = false,
    accent: Color = JellytipPalette.Jelly,
) {
    val drawing = icon.at(size)
    val form = JtDipSpec.Forms[drawing.name] ?: JtDipSpec.Forms[icon.name]
    if (form == null) {
        JtIcon(icon, modifier, tint = tint, size = size, on = on, accent = accent)
        return
    }
    val reduced = rememberReducedMotion()
    val state = remember { JtDipState(icon, on) }
    val art = remember(drawing) { JtIconArt(drawing) }
    val paths = remember(drawing) { JtDipPaths(form, small = drawing !== icon) }

    LaunchedEffect(icon, on) {
        val iconChanged = state.icon !== icon
        if (!iconChanged && state.on == on) return@LaunchedEffect
        val move = planDip(form, iconChanged, on, offAtOnce, reduced, state.y(form))
        state.icon = icon
        state.on = on
        state.move = move
        if (move != null) {
            val spec = tween<Float>(durationMillis = move.millis, easing = LinearEasing)
            if (move.fade) withContext(FullTime) { move.clock.animateTo(1f, spec) } else move.clock.animateTo(1f, spec)
            state.move = null
        }
    }

    Canvas(modifier.size(size)) {
        // The effect above starts after this change is first drawn, so that one frame works out where the move begins:
        // drawing the finished look there would flash it before the move
        val iconChanged = state.icon !== icon
        val pending = iconChanged || state.on != on
        val move = state.move
        val instant = !on && offAtOnce
        val fade = if (pending) reduced && on && !iconChanged else move != null && move.fade
        val waving = if (pending) !reduced && !instant else move != null && !move.fade
        val y =
            when {
                !waving -> 0f
                pending && iconChanged -> JtDipSpec.EMPTY
                else -> state.y(form)
            }
        val scope = art.scope
        scope.reset()
        if (waving) {
            scope.find(COAT).alpha = 0f
            scope.find(COAT_REST).alpha = 0f
        } else if (fade) {
            scope.find(COAT_REST).alpha = 1f
            scope.find(COAT).alpha = if (pending || move == null) 0f else move.clock.value
        }
        inIconGrid(drawing) {
            if (waving) {
                withTransform({
                    clipPath(paths.clip)
                    translate(form.phase, y)
                }) {
                    drawPath(paths.wave, if (on) accent else tint)
                }
            }
            drawParts(art, tint, accent, on)
        }
    }
}
