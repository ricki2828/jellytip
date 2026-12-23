package com.github.damontecres.wholphin.jellytip.kit

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/*
 * The dip: the coat's wave rises or falls inside the icon's outline. At rest an icon is its static drawing; the wave exists
 * only while it moves, and stops exactly where the drawing has it. Units are grid units. What each move plays is in JtMovePlan.kt.
 */

private const val COAT = "coat"
private const val COAT_REST = "coatrest"

/** What the icon last changed to, and the move in flight. One move at a time: a new one takes over from the last. */
private class JtDipState(
    icon: JtIconData,
    on: Boolean,
    focused: Boolean,
    ticks: Int,
) {
    var icon by mutableStateOf(icon)
    var on by mutableStateOf(on)
    var focused by mutableStateOf(focused)
    var ticks by mutableStateOf(ticks)
    var move by mutableStateOf<JtDipMove?>(null)
    private var job: Job? = null

    /** The wave in flight, if there is one. */
    private fun wave(): JtDipMove? = move?.takeIf { it.waves }

    /** What the inputs ask for that has not started yet. A lost focus asks for nothing: a coat on its way up gets there. */
    fun ask(
        want: JtDipWant,
        reduced: Boolean,
    ): Boolean = icon !== want.icon || on != want.on || ticks != want.ticks || (want.focused && !focused && !reduced)

    /** Only when [ask] is true. Null: the change is instant. When several came at once, the change of icon or on wins. */
    fun plan(
        want: JtDipWant,
        form: JtDipForm,
        length: Float,
        reduced: Boolean,
    ): JtDipMove? {
        val m = wave()
        val t = m?.clock?.value ?: 0f
        val x = m?.x(t) ?: 0f
        val y = m?.y(t)
        val iconChanged = icon !== want.icon
        return when {
            iconChanged || on != want.on -> {
                planDip(form, iconChanged, want.on, want.offAtOnce, reduced, y ?: form.still(on), x, want.turnOn, length)
            }

            ticks != want.ticks -> {
                planTick(form, want.on, reduced, y ?: form.still(on), x, length)
            }

            else -> {
                planSurge(form, want.on, reduced, y, x, length)
            }
        }
    }

    fun follow(
        want: JtDipWant,
        form: JtDipForm,
        length: Float,
        reduced: Boolean,
        scope: CoroutineScope,
    ) {
        val asked = ask(want, reduced)
        val next = if (asked) plan(want, form, length, reduced) else move
        icon = want.icon
        on = want.on
        focused = want.focused
        ticks = want.ticks
        if (!asked) return
        job?.cancel()
        move = next
        if (next == null) return
        job =
            scope.launch {
                val spec = tween<Float>(durationMillis = next.millis, easing = LinearEasing)
                if (next.waves) next.clock.animateTo(1f, spec) else withContext(FullTime) { next.clock.animateTo(1f, spec) }
                if (move === next) move = null
            }
    }
}

/** The inputs of one composition. */
private class JtDipWant(
    val icon: JtIconData,
    val on: Boolean,
    val focused: Boolean,
    val ticks: Int,
    val offAtOnce: Boolean,
    val turnOn: JtTurnOn,
)

/** Compose ends animations at once when the system scale is 0; the reduced-motion fade and tick are meant to take their time. */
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
 * JtIcon whose changes move. [on] dips the icon or lets the coat fall back; a new [icon] swaps the drawing at once and its
 * coat comes up from the bottom. The first composition is still. A change during a move starts from where the wave is,
 * never after it, and every move ends exactly on the static drawing.
 *
 * - [offAtOnce]: for tabs and the rail, where turning off means another item took over; leave it off for a toggle.
 * - [focused]: the control this icon belongs to has TV focus. The coat follows when it arrives; nothing plays when it goes.
 * - [ticks]: add one for each press of "skip 10 seconds", and the coat goes up and comes back.
 * - [turnOn]: how off to on moves: the plain dip, "Get it" or listening.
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
    focused: Boolean = false,
    ticks: Int = 0,
    turnOn: JtTurnOn = JtTurnOn.Dip,
    reduced: Boolean = rememberReducedMotion(),
) {
    val drawing = icon.at(size)
    val form = JtDipSpec.Forms[drawing.name] ?: JtDipSpec.Forms[icon.name]
    if (form == null) {
        JtIcon(icon, modifier, tint = tint, size = size, on = on, accent = accent)
        return
    }
    val small = drawing !== icon
    val length = if (small) JtMoves.WAVE_LENGTH_SMALL else JtMoves.WAVE_LENGTH
    val state = remember { JtDipState(icon, on, focused, ticks) }
    val scope = rememberCoroutineScope()
    val art = remember(drawing) { JtIconArt(drawing) }
    val paths = remember(drawing) { JtDipPaths(form, small) }
    val want = JtDipWant(icon, on, focused, ticks, offAtOnce, turnOn)

    LaunchedEffect(icon, on, focused, ticks) { state.follow(want, form, length, reduced, scope) }

    Canvas(modifier.size(size)) {
        // The effect above starts after this change is first drawn, so that one frame works out where the move begins:
        // drawing the finished look there would flash it before the move
        val asked = state.ask(want, reduced)
        val move = if (asked) state.plan(want, form, length, reduced) else state.move
        val t = if (asked || move == null) 0f else move.clock.value
        val parts = art.scope
        parts.reset()
        if (move != null && move.waves) {
            parts.find(COAT).alpha = 0f
            parts.find(COAT_REST).alpha = 0f
        } else if (move != null && move.fade) {
            parts.find(COAT_REST).alpha = 1f
            parts.find(COAT).alpha = t
        }
        inIconGrid(drawing) {
            if (move != null && move.waves) {
                withTransform({
                    clipPath(paths.clip)
                    translate(form.phase + move.x(t), move.y(t))
                }) {
                    drawPath(paths.wave, if (move.dipped) accent else tint)
                }
            }
            drawParts(art, tint, accent, move?.dipped ?: on)
        }
    }
}
